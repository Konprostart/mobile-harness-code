package com.mobileharness.code.vps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerRunnerScriptTest {
    @Test
    fun scriptIsNonEmptyAndSelfContained() {
        assertTrue(ServerRunnerScript.SCRIPT.isNotBlank())
        assertTrue(ServerRunnerScript.SCRIPT.contains("manifest"))
        assertTrue(ServerRunnerScript.SCRIPT.contains("cancel"))
        assertTrue(ServerRunnerScript.SCRIPT.contains("state"))
    }

    @Test
    fun deployCommandWritesAndChmodsRunner() {
        val cmd = ServerRunnerScript.deployCommand()
        assertTrue(cmd.contains("base64 -d"))
        assertTrue(cmd.contains("chmod +x"))
        assertTrue(cmd.contains(ServerRunnerScript.RUNNER_PATH))
    }

    @Test
    fun writeManifestCommandBase64Encodes() {
        val cmd = ServerRunnerScript.writeManifestCommand("task-1", listOf("echo a", "echo b"))
        assertTrue(cmd.contains("base64 -d"))
        assertTrue(cmd.contains("task-1"))
    }

    @Test
    fun taskIdSanitizationRejectsUnsafeIds() {
        assertNotNull(ServerRunnerScript.sanitizeTaskId("task-1_2.3"))
        assertNull(ServerRunnerScript.sanitizeTaskId("../etc"))
        assertNull(ServerRunnerScript.sanitizeTaskId("a b"))
        assertNull(ServerRunnerScript.sanitizeTaskId("a;rm"))
        assertNull(ServerRunnerScript.sanitizeTaskId(""))
    }

    @Test
    fun statusAndCancelCommandsAreBounded() {
        assertTrue(ServerRunnerScript.statusCommand("task-1").contains("run.log"))
        assertTrue(ServerRunnerScript.cancelCommand("task-1").contains("cancel"))
        assertTrue(ServerRunnerScript.logCommand("task-1", 9999).contains("tail -n 500"))
        assertTrue(ServerRunnerScript.logCommand("task-1", 0).contains("tail -n 1"))
    }
}
