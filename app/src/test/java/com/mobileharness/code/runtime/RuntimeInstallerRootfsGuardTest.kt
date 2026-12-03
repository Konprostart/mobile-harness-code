package com.mobileharness.code.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the rule that a missing or stale `.pocket-rootfs-version` marker must
 * not cause a working Linux environment (and its installed tools) to be rebuilt.
 */
class RuntimeInstallerRootfsGuardTest {

    @Test
    fun healthyEnvironmentWithStaleMarkerIsRepairedInPlace() {
        assertFalse(
            rootfsRebuildRequired(
                layoutBroken = false,
                bashExists = true,
                markerMatches = false,
                existingShellRuns = true,
            ),
        )
    }

    @Test
    fun staleMarkerWithUnusableShellFallsBackToRebuild() {
        assertTrue(
            rootfsRebuildRequired(
                layoutBroken = false,
                bashExists = true,
                markerMatches = false,
                existingShellRuns = false,
            ),
        )
    }

    @Test
    fun brokenLayoutAlwaysRebuildsEvenWithMatchingMarker() {
        assertTrue(
            rootfsRebuildRequired(
                layoutBroken = true,
                bashExists = true,
                markerMatches = true,
                existingShellRuns = true,
            ),
        )
    }

    @Test
    fun missingShellAlwaysRebuilds() {
        assertTrue(
            rootfsRebuildRequired(
                layoutBroken = false,
                bashExists = false,
                markerMatches = true,
                existingShellRuns = true,
            ),
        )
    }

    @Test
    fun matchingMarkerNeverRebuilds() {
        assertFalse(
            rootfsRebuildRequired(
                layoutBroken = false,
                bashExists = true,
                markerMatches = true,
                existingShellRuns = false,
            ),
        )
    }

    @Test
    fun probeTimeoutDoesNotCancelTheCaller() = runBlocking {
        var released = false

        val finished = awaitProbeResult(
            timeoutMs = 100L,
            isAlive = { true },
            onTimeout = { released = true },
        )

        assertFalse("A probe that never finishes must be reported as a failure", finished)
        assertTrue("A timed-out probe must be released", released)
    }

    @Test
    fun probeCompletionIsReportedWithoutReleasingAFinishedProcess() = runBlocking {
        var released = false

        val finished = awaitProbeResult(
            timeoutMs = 5_000L,
            isAlive = { false },
            onTimeout = { released = true },
        )

        assertTrue(finished)
        assertFalse(released)
    }

    @Test
    fun probeCancellationIsPropagatedInsteadOfLookingLikeAFailure() = runBlocking {
        var released = false
        var cancellation: CancellationException? = null
        val probe = async {
            awaitProbeResult(
                timeoutMs = 60_000L,
                isAlive = { true },
                onTimeout = { released = true },
            )
        }
        delay(100)
        probe.cancel()
        try {
            probe.await()
        } catch (error: CancellationException) {
            cancellation = error
        }

        assertNotNull("Cancellation must not be swallowed by the probe", cancellation)
        assertTrue("A cancelled probe must be released", released)
    }
}
