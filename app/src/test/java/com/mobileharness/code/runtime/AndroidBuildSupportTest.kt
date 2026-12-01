package com.mobileharness.code.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bounded Gradle flags are the difference between a build that finishes and a Gradle daemon
 * that outlives the session with a multi-gigabyte heap. Both the in-app build path and the agent
 * instructions derive from one constant, so these tests pin the flag set and make sure no call site
 * silently drops `--no-daemon`.
 */
class AndroidBuildSupportTest {

    @Test
    fun boundedFlagsForbidDaemonsAndCapWorkers() {
        assertTrue(ANDROID_GRADLE_BOUNDED_FLAGS.contains("--no-daemon"))
        assertTrue(ANDROID_GRADLE_BOUNDED_FLAGS.contains("--max-workers=2"))
        assertFalse(ANDROID_GRADLE_BOUNDED_FLAGS.contains("--daemon "))
    }

    @Test
    fun inAppBuildCommandUsesTheBoundedFlags() {
        val command = androidGradleCommand(File("/tmp/does-not-exist-project"), "assembleDebug")
        assertTrue(command.contains(ANDROID_GRADLE_BOUNDED_FLAGS))
        assertTrue(command.contains("assembleDebug"))
        // The daemon escape hatch must never appear.
        assertFalse(Regex("(?<!-)--daemon\\b").containsMatchIn(command))
    }

    @Test
    fun inAppBuildCommandKeepsTheMemoryProfileAndToolchainOverrides() {
        val command = androidGradleCommand(
            File("/tmp/does-not-exist-project"),
            "assembleDebug",
            jvmArgs = "-Xmx2048m -XX:MaxMetaspaceSize=1024m",
        )
        assertTrue(command.contains("-Dorg.gradle.jvmargs='-Xmx2048m -XX:MaxMetaspaceSize=1024m'"))
        assertTrue(command.contains("--init-script $ANDROID_GRADLE_INIT_SCRIPT"))
        assertTrue(command.contains("-Pandroid.aapt2FromMavenOverride=$ANDROID_GRADLE_AAPT2_OVERRIDE"))
    }

    @Test
    fun agentBuildCommandIsBoundedTimedAndConsistentWithTheInAppPath() {
        val command = androidAgentBuildCommand("assembleDebug")
        assertTrue(command.contains(ANDROID_GRADLE_BOUNDED_FLAGS))
        assertTrue(command.contains(ANDROID_GRADLE_INIT_SCRIPT))
        assertTrue(command.contains(ANDROID_GRADLE_AAPT2_OVERRIDE))
        // A wedged build must not be able to hold the whole session budget.
        assertTrue(command.startsWith("timeout 15m "))
        assertTrue(command.contains("assembleDebug"))
        assertFalse(Regex("(?<!-)--daemon\\b").containsMatchIn(command))
    }

    @Test
    fun agentBuildCommandAcceptsAShorterTimeoutForCachedBuilds() {
        val command = androidAgentBuildCommand("assembleDebug", timeout = "5m")
        assertTrue(command.startsWith("timeout 5m "))
        assertTrue(command.contains("--offline").not())
    }

    @Test
    fun agentBuildGuidanceForbidsDaemonsAndRequiresATimeout() {
        val guidance = boundedAgentBuildGuidance()
        assertTrue(guidance.contains(ANDROID_GRADLE_BOUNDED_FLAGS))
        assertTrue(guidance.contains("wall-clock timeout"))
        assertTrue(guidance.contains(ANDROID_GRADLE_STOP_DAEMONS))
        assertTrue(guidance.contains("Never use plain `gradle build`"))
        assertTrue(guidance.contains("never run two builds"))
        // The guidance must never hand the agent a way to start a daemon.
        assertFalse(Regex("(?<!-)--daemon\\b").containsMatchIn(guidance))
    }

    @Test
    fun daemonStopCommandOnlyStopsIdleDaemons() {
        assertEquals("gradle --stop", ANDROID_GRADLE_STOP_DAEMONS)
        // `--stop` never carries a task name, so it cannot interrupt a running build.
        assertFalse(ANDROID_GRADLE_STOP_DAEMONS.contains("assemble"))
    }
}
