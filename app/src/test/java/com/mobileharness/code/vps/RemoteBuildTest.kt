package com.mobileharness.code.vps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteBuildTest {

    @Test
    fun environmentDetectionIsAPosixScript() {
        val command = RemoteBuildCommands.detectEnvironmentCommand()
        assertTrue(command.startsWith("sh <<'MHC_EOF'"))
        assertTrue(command.contains("MHC_JAVA:"))
        assertTrue(command.contains("MHC_GRADLE:"))
        assertTrue(command.contains("MHC_SDK_DIR:"))
        assertTrue(command.contains("MHC_END"))
        assertShSyntax(command.substringAfter("MHC_EOF\n").substringBefore("\nMHC_EOF"))
    }

    @Test
    fun gradleCommandPrefersTheWrapperAndDisablesTheDaemon() {
        val command = RemoteBuildCommands.gradleCommand("/srv/app", "assembleRelease")!!
        assertTrue(command.contains("./gradlew --no-daemon assembleRelease"))
        assertTrue(command.contains("gradle --no-daemon assembleRelease"))
        assertTrue(command.contains("MHC_BUILD:gradle-unavailable"))
        // working directory is quoted, never interpolated raw
        assertTrue(command.startsWith("cd '/srv/app' && "))
    }

    @Test
    fun gradleCommandRejectsInjection() {
        assertNull(RemoteBuildCommands.gradleCommand("/srv/app", "assembleRelease; rm -rf /"))
        assertNull(RemoteBuildCommands.gradleCommand("/srv/app", "$(id)"))
        assertNull(RemoteBuildCommands.gradleCommand("relative/dir", "build"))
        assertNull(RemoteBuildCommands.gradleCommand("/", "build"))
    }

    @Test
    fun genericBuildCommandValidatesTheCommand() {
        assertNotNull(RemoteBuildCommands.genericBuildCommand("/srv/app", "npm ci && npm run build"))
        assertNull(RemoteBuildCommands.genericBuildCommand("/srv/app", "line1\nline2"))
        assertNull(RemoteBuildCommands.genericBuildCommand("/srv/app", ""))
        assertNull(RemoteBuildCommands.genericBuildCommand("/srv/app", "x".repeat(500)))
    }

    @Test
    fun artifactSearchIsBoundedAndQuoted() {
        val command = RemoteBuildCommands.findArtifactsCommand("/srv/app", "apk")!!
        assertTrue(command.contains("-name '*.apk'"))
        assertTrue(command.contains("head -n 20"))
        assertNull(RemoteBuildCommands.findArtifactsCommand("/srv/app", "apk; rm -rf /"))
        assertNull(RemoteBuildCommands.findArtifactsCommand("/srv/app", ""))
    }

    @Test
    fun artifactInspectionUsesChecksumsAndOptionalAapt() {
        val command = RemoteBuildCommands.inspectArtifactCommand("/srv/app/build/app.apk")!!
        assertTrue(command.contains("sha256sum"))
        assertTrue(command.contains("stat -c %s"))
        assertTrue(command.contains("aapt2 dump badging"))
        assertTrue(command.contains("MHC_ARTIFACT:aapt-unavailable"))
        assertNull(RemoteBuildCommands.inspectArtifactCommand("relative/app.apk"))
        assertNull(RemoteBuildCommands.inspectArtifactCommand("/"))
    }

    @Test
    fun artifactParserReadsSizeChecksumAndBadging() {
        val output = """
            MHC_SECTION:artifact
            MHC_ARTIFACT:path=/srv/app/build/app.apk
            MHC_ARTIFACT:size=111326737
            MHC_ARTIFACT:sha256=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
            package: name='com.example.app' versionCode='61' versionName='1.25.3' platformBuildVersionName='14'
            MHC_END
        """.trimIndent()
        val artifact = RemoteArtifactParser.parse(output)
        assertEquals("/srv/app/build/app.apk", artifact.path)
        assertEquals(111326737L, artifact.sizeBytes)
        assertEquals("com.example.app", artifact.packageName)
        assertEquals("61", artifact.versionCode)
        assertEquals("1.25.3", artifact.versionName)
        assertTrue(artifact.aaptAvailable)
        assertTrue(artifact.looksComplete)
    }

    @Test
    fun incompleteArtifactsAreNotAccepted() {
        assertFalse(RemoteArtifactParser.parse("").looksComplete)
        assertFalse(
            RemoteArtifactParser.parse("MHC_ARTIFACT:path=/a.apk\nMHC_ARTIFACT:size=0").looksComplete,
        )
        assertFalse(
            RemoteArtifactParser.parse("MHC_ARTIFACT:size=10\nMHC_ARTIFACT:sha256=zzz").looksComplete,
        )
    }

    @Test
    fun artifactListParsingIsNewestFirstAndSafe() {
        val output = """
            1700000000.5 111326737 ./app/build/outputs/apk/release/app.apk
            1690000000.0 500 ./app/build/outputs/apk/release/output-metadata.json
            garbage line
        """.trimIndent()
        val list = RemoteArtifactParser.parseArtifactList(output)
        assertEquals(2, list.size)
        assertEquals("./app/build/outputs/apk/release/app.apk", list[0].first)
        assertEquals(111326737L, list[0].second)
    }

    private fun assertShSyntax(script: String) {
        val file = File.createTempFile("mhc-build", ".sh")
        try {
            file.writeText(script)
            val process = ProcessBuilder("sh", "-n", file.absolutePath).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals("invalid POSIX sh: $output", 0, process.waitFor())
        } finally {
            file.delete()
        }
    }
}

class RemoteDeployPlannerTest {

    private fun request(
        mode: RemoteDeployMode = RemoteDeployMode.SYSTEMD,
        app: String = "myapp",
        dir: String = "/srv/myapp",
        start: String = "/usr/bin/java -jar app.jar",
        port: Int = 8080,
        health: String = "https://example.com/health",
        previous: String = "",
    ) = RemoteDeployRequest(
        appName = app,
        workingDirectory = dir,
        mode = mode,
        startCommand = start,
        port = port,
        healthUrl = health,
        previousReleasePath = previous,
    )

    @Test
    fun systemdPlanSnapshotsWritesUnitAndVerifiesHealth() {
        val plan = RemoteDeployPlanner.plan(request()).getOrThrow()
        assertEquals(RemoteDeployMode.SYSTEMD, plan.mode)
        assertTrue(plan.steps.first().title.contains("Snapshot"))
        assertTrue(plan.steps.any { it.title.contains("systemd unit") })
        val writeUnit = plan.steps.first { it.title.contains("systemd unit") }
        assertTrue(writeUnit.command.contains("base64 -d"))
        assertTrue(plan.steps.any { it.command.contains("systemctl daemon-reload") })
        assertTrue(plan.steps.any { it.command.contains("systemctl restart myapp") })
        val health = plan.steps.last()
        assertFalse(health.mutating)
        assertTrue(health.command.contains("curl -fsS"))
        assertTrue(plan.rollback.isNotEmpty())
        assertTrue(plan.notes.any { it.contains("snapshot") })
    }

    @Test
    fun composePlanUsesDockerComposeWithAFallbackBinary() {
        val plan = RemoteDeployPlanner.plan(request(mode = RemoteDeployMode.DOCKER_COMPOSE)).getOrThrow()
        val start = plan.steps.first { it.title.contains("containers") }
        assertTrue(start.command.contains("docker compose up -d --build"))
        assertTrue(start.command.contains("docker-compose up -d --build"))
        assertTrue(plan.rollback.any { it.command.contains("down") })
    }

    @Test
    fun plainProcessPlanDetachesAndChecksThePid() {
        val plan = RemoteDeployPlanner.plan(request(mode = RemoteDeployMode.PLAIN_COMMAND)).getOrThrow()
        val start = plan.steps.first { it.title.startsWith("Start") }
        assertTrue(start.command.contains("setsid nohup"))
        assertTrue(start.command.contains(".pid"))
        val verify = plan.steps.last()
        assertTrue(verify.command.contains("kill -0"))
    }

    @Test
    fun invalidRequestsFailClosed() {
        assertTrue(RemoteDeployPlanner.plan(request(app = "Bad Name")).isFailure)
        assertTrue(RemoteDeployPlanner.plan(request(app = "x")).isFailure)
        assertTrue(RemoteDeployPlanner.plan(request(dir = "relative")).isFailure)
        assertTrue(RemoteDeployPlanner.plan(request(dir = "/")).isFailure)
        assertTrue(RemoteDeployPlanner.plan(request(port = 99999)).isFailure)
        assertTrue(RemoteDeployPlanner.plan(request(health = "ftp://x")).isFailure)
        assertTrue(RemoteDeployPlanner.plan(request(mode = RemoteDeployMode.SYSTEMD, start = "")).isFailure)
        assertTrue(
            RemoteDeployPlanner.plan(request(mode = RemoteDeployMode.SYSTEMD, start = "a\nb")).isFailure,
        )
        assertTrue(RemoteDeployPlanner.plan(request(previous = "relative/path")).isFailure)
    }

    @Test
    fun rollbackRestoresThePreviousReleaseOnlyWhenGiven() {
        val without = RemoteDeployPlanner.plan(request()).getOrThrow()
        assertFalse(without.rollback.any { it.title.contains("Restore the previous release") })

        val with = RemoteDeployPlanner.plan(request(previous = "/srv/myapp/backup.tar.gz")).getOrThrow()
        val restore = with.rollback.first { it.title.contains("Restore") }
        assertTrue(restore.destructive)
        assertTrue(restore.command.contains("/srv/myapp/backup.tar.gz"))
    }

    @Test
    fun everyDestructiveRollbackStepIsMarkedDestructive() {
        for (mode in RemoteDeployMode.entries) {
            val plan = RemoteDeployPlanner.plan(request(mode = mode)).getOrThrow()
            assertTrue("$mode must offer a rollback", plan.rollback.isNotEmpty())
            assertTrue(
                "$mode rollback must be flagged destructive",
                plan.rollback.any { it.destructive },
            )
        }
    }

    @Test
    fun healthCheckFallsBackWhenNoUrlIsGiven() {
        val systemd = RemoteDeployPlanner.plan(request(health = "")).getOrThrow()
        assertTrue(systemd.steps.last().command.contains("systemctl is-active myapp"))

        val compose = RemoteDeployPlanner.plan(request(mode = RemoteDeployMode.DOCKER_COMPOSE, health = "")).getOrThrow()
        assertTrue(compose.steps.last().command.contains("docker compose ps"))
    }

    @Test
    fun planStepsAreShellSafeAndNonEmpty() {
        for (mode in RemoteDeployMode.entries) {
            val plan = RemoteDeployPlanner.plan(request(mode = mode)).getOrThrow()
            for (step in plan.steps + plan.rollback) {
                assertTrue("${step.title} is empty", step.command.isNotBlank())
                assertFalse("${step.title} contains a NUL", step.command.contains('\u0000'))
            }
        }
    }
}
