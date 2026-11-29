package com.mobileharness.code.vps

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTaskTest {

    @Test
    fun parserRecognisesSuccessfulRun() {
        val output = """
            done
            ---
            1
            2
            ---
            [mhc] step 1 start
            [mhc] step 1 ok
            [mhc] step 2 start
            [mhc] step 2 ok
            [mhc] done
        """.trimIndent()
        val parsed = RemoteTaskStateParser.parse(output, totalSteps = 2)
        assertEquals(RemoteTaskStatus.SUCCEEDED, parsed.status)
        assertEquals(listOf(1, 2), parsed.completedSteps)
        assertEquals(2, parsed.startedSteps)
    }

    @Test
    fun parserRecognisesRunningTask() {
        val output = """
            ---
            1
            ---
            [mhc] step 1 start
            [mhc] step 1 ok
            [mhc] step 2 start
        """.trimIndent()
        val parsed = RemoteTaskStateParser.parse(output, totalSteps = 3)
        assertEquals(RemoteTaskStatus.RUNNING, parsed.status)
        assertEquals(listOf(1), parsed.completedSteps)
        assertEquals(2, parsed.startedSteps)
    }

    @Test
    fun parserRecognisesFailureWithDetail() {
        val output = """
            failed
            ---
            1
            ---
            [mhc] step 1 start
            [mhc] step 1 ok
            [mhc] step 2 start
            [mhc] step 2 failed rc=100
        """.trimIndent()
        val parsed = RemoteTaskStateParser.parse(output, totalSteps = 3)
        assertEquals(RemoteTaskStatus.FAILED, parsed.status)
        assertTrue(parsed.failureDetail.contains("failed rc=100"))
    }

    @Test
    fun parserRecognisesCancellation() {
        val output = """
            cancelled
            ---
            1
            ---
            [mhc] step 1 start
            [mhc] step 1 ok
            [mhc] cancelled at step 2
        """.trimIndent()
        val parsed = RemoteTaskStateParser.parse(output, totalSteps = 3)
        assertEquals(RemoteTaskStatus.CANCELLED, parsed.status)
    }

    @Test
    fun parserNeverInventsSuccessFromNoise() {
        val parsed = RemoteTaskStateParser.parse("", totalSteps = 2)
        assertEquals(RemoteTaskStatus.UNKNOWN, parsed.status)
        assertTrue(parsed.completedSteps.isEmpty())
    }

    @Test
    fun parserToleratesTruncatedOutput() {
        val parsed = RemoteTaskStateParser.parse("garbage\ntail: cannot open", totalSteps = 2)
        assertTrue(parsed.status in setOf(RemoteTaskStatus.UNKNOWN, RemoteTaskStatus.RUNNING))
        assertFalse(parsed.status == RemoteTaskStatus.SUCCEEDED)
    }

    @Test
    fun jsonRoundTripKeepsTaskState() {
        val task = RemoteTask(
            taskId = "tabc",
            profileId = "p1",
            title = "install docker",
            steps = listOf("apt-get update", "apt-get install -y docker.io"),
            status = RemoteTaskStatus.RUNNING,
            completedSteps = listOf(1),
            startedSteps = 2,
            logTail = "log",
        )
        val restored = RemoteTask.fromJson(task.toJson())
        assertEquals(task.taskId, restored.taskId)
        assertEquals(task.profileId, restored.profileId)
        assertEquals(task.steps, restored.steps)
        assertEquals(task.status, restored.status)
        assertEquals(task.completedSteps, restored.completedSteps)
        assertEquals(2, restored.startedSteps)
        assertTrue(restored.runsOnServer)
        assertFalse(restored.isTerminal())
    }

    @Test
    fun terminalStatesAreRecognised() {
        assertTrue(RemoteTask(profileId = "p", title = "t", status = RemoteTaskStatus.SUCCEEDED).isTerminal())
        assertTrue(RemoteTask(profileId = "p", title = "t", status = RemoteTaskStatus.FAILED).isTerminal())
        assertTrue(RemoteTask(profileId = "p", title = "t", status = RemoteTaskStatus.CANCELLED).isTerminal())
        assertFalse(RemoteTask(profileId = "p", title = "t", status = RemoteTaskStatus.RUNNING).isTerminal())
    }

    @Test
    fun taskIdsAreFilesystemSafe() {
        val id = RemoteTask.newTaskId()
        assertTrue(Regex("[A-Za-z0-9._-]+").matches(id))
        assertEquals(id, ServerRunnerScript.sanitizeTaskId(id))
    }

    @Test
    fun storePersistsAndRemovesTasks() {
        val dir = createTempDir()
        try {
            val store = RemoteTaskStore(dir)
            val task = RemoteTask(profileId = "p1", title = "t", steps = listOf("true"))
            store.save(task)
            assertNotNull(store.load(task.taskId))
            assertEquals(1, store.recent().size)
            store.save(task.copy(status = RemoteTaskStatus.SUCCEEDED))
            assertEquals(RemoteTaskStatus.SUCCEEDED, store.load(task.taskId)!!.status)
            store.remove(task.taskId)
            assertNull(store.load(task.taskId))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun storeIgnoresUnsafeTaskIdsForTheFileName() {
        val dir = createTempDir()
        try {
            val store = RemoteTaskStore(dir)
            store.save(RemoteTask(taskId = "../../escape", profileId = "p", title = "t"))
            val files = java.io.File(dir, "vps/tasks").listFiles().orEmpty().map { it.name }
            assertTrue(files.all { !it.contains("..") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun manifestIsBase64PerLineSoMultilineCommandsSurvive() {
        val multi = "cat <<'EOF' > /tmp/x\nhello\nEOF"
        val command = ServerRunnerScript.writeManifestCommand("tabc", listOf("echo a", multi))
        val encoded = Regex("""printf '%s' "([A-Za-z0-9+/=]+)" \| base64 -d > /root/.mhc-runner/tasks/tabc/manifest""")
            .find(command)!!.groupValues[1]
        val decoded = String(Base64.getDecoder().decode(encoded))
        val lines = decoded.lines()
        assertEquals(2, lines.size)
        assertEquals("echo a", String(Base64.getDecoder().decode(lines[0])))
        assertEquals(multi, String(Base64.getDecoder().decode(lines[1])))
    }

    @Test
    fun deployCommandFailsLoudlyInsteadOfPrintingDeployed() {
        val command = ServerRunnerScript.deployCommand()
        assertTrue(command.contains("&& chmod +x"))
        assertTrue(command.contains("&& echo deployed"))
        assertFalse(command.contains("--self-test"))
    }

    @Test
    fun cleanupRefusesToDeleteUnfinishedTasks() {
        val command = ServerRunnerScript.cleanupCommand("tabc")
        assertTrue(command.contains("test -f") || command.contains("[ -f"))
        assertTrue(command.contains("not-finished"))
        assertTrue(ServerRunnerScript.cleanupCommand("tabc", force = true).contains("rm -rf"))
    }

    @Test
    fun longRunningHeuristicsClassifyRealWork() {
        assertTrue(LongRunningHeuristics.isLikelyLong("apt-get install -y docker.io"))
        assertTrue(LongRunningHeuristics.isLikelyLong("./gradlew assembleRelease"))
        assertTrue(LongRunningHeuristics.isLikelyLong("docker compose up -d --build"))
        assertTrue(LongRunningHeuristics.isLikelyLong("multi\nline"))
        assertFalse(LongRunningHeuristics.isLikelyLong("uptime"))
        assertFalse(LongRunningHeuristics.isLikelyLong("ls -la /srv"))
    }

    private fun createTempDir(): java.io.File {
        val dir = java.io.File.createTempFile("mhc-task", "")
        dir.delete()
        dir.mkdirs()
        return dir
    }
}
