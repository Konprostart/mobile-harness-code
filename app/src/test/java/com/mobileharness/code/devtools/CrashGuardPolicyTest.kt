package com.mobileharness.code.devtools

import com.mobileharness.code.ui.StartupStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules that decide whether a launch opens the recovery screen.
 *
 * All times are supplied explicitly so the tests are deterministic and describe the behaviour in
 * plain minutes rather than in sleeps.
 */
class CrashGuardPolicyTest {

    private val minute = 60_000L
    private val t0 = 1_700_000_000_000L

    /** Simulates a cold launch. */
    private fun launch(state: CrashGuardState, at: Long) = CrashGuardPolicy.onLaunch(state, at)

    // ---------------------------------------------------------------- crashes

    @Test
    fun singleCrashIsNotALoop() {
        val state = CrashGuardPolicy.onCrash(CrashGuardState(), t0)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(state, t0 + minute))
    }

    @Test
    fun twoCrashesWithinTenMinutesAreALoop() {
        var state = CrashGuardPolicy.onCrash(CrashGuardState(), t0)
        state = CrashGuardPolicy.onCrash(state, t0 + 9 * minute)
        assertTrue(CrashGuardPolicy.shouldShowRecovery(state, t0 + 9 * minute))
    }

    @Test
    fun twoCrashesOutsideTheWindowAreNotALoop() {
        var state = CrashGuardPolicy.onCrash(CrashGuardState(), t0)
        state = CrashGuardPolicy.onCrash(state, t0 + 11 * minute)
        // The first timestamp aged out of the ten-minute window, so only one crash is counted.
        assertEquals(1, state.crashTimes.size)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(state, t0 + 11 * minute))
    }

    @Test
    fun crashHistoryIsBounded() {
        var state = CrashGuardState()
        repeat(40) { index ->
            state = CrashGuardPolicy.onCrash(state, t0 + index)
        }
        assertTrue(state.crashTimes.size <= CrashGuardPolicy.MAX_CRASH_TIMES)
    }

    // ------------------------------------------------------------ launch count

    @Test
    fun threeFailedLaunchesWithinThirtyMinutesTriggerRecovery() {
        var state = CrashGuardState()
        state = launch(state, t0)
        state = launch(state, t0 + minute)
        assertEquals(1, state.failedLaunches)
        state = launch(state, t0 + 2 * minute)
        assertEquals(2, state.failedLaunches)
        // Two failures alone must not be enough: that would punish a single bad start.
        assertFalse(CrashGuardPolicy.shouldShowRecovery(state, t0 + 2 * minute))
        state = launch(state, t0 + 3 * minute)
        assertEquals(CrashGuardPolicy.FAILED_LAUNCHES_BEFORE_RECOVERY, state.failedLaunches)
        assertTrue(CrashGuardPolicy.shouldShowRecovery(state, t0 + 3 * minute))
    }

    @Test
    fun normalCloseIsNotAFailedLaunch() {
        var state = CrashGuardState()
        // Open and close the app five times in a row: every launch reaches onStop.
        repeat(5) { index ->
            val start = t0 + index * minute
            state = launch(state, start)
            state = CrashGuardPolicy.onGracefulStop(state, start + 3_000)
        }
        assertEquals(0, state.failedLaunches)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(state, t0 + 5 * minute))
    }

    @Test
    fun failedLaunchesFromLongAgoAreDiscarded() {
        var state = CrashGuardState()
        state = launch(state, t0)
        state = launch(state, t0 + minute)
        state = launch(state, t0 + 2 * minute)
        assertEquals(2, state.failedLaunches)
        // 32 minutes after the first failure (recorded one minute in) is past the 30-minute window,
        // so the stale evidence is dropped and this failure starts a fresh count of one instead of
        // being added to failures that belong to an unrelated incident.
        state = launch(state, t0 + 32 * minute)
        assertEquals(1, state.failedLaunches)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(state, t0 + 32 * minute))
    }

    @Test
    fun staleFailuresAreClearedByAGracefulLaunch() {
        var state = launch(CrashGuardState(), t0)
        state = launch(state, t0 + minute)
        assertEquals(1, state.failedLaunches)
        // That launch finished normally, and the evidence is now over half an hour old.
        state = CrashGuardPolicy.onGracefulStop(state, t0 + 2 * minute)
        state = launch(state, t0 + 60 * minute)
        assertEquals(0, state.failedLaunches)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(state, t0 + 60 * minute))
    }

    @Test
    fun launchAfterPhoneRestartIsNotBlamedOnTheOldSession() {
        // A launch that never finished because the phone was powered off is not a crash loop.
        val pending = launch(CrashGuardState(), t0)
        // Simulate process death + reboot: only decoded state survives.
        val reloaded = CrashGuardState.fromJson(pending.toJson().toString())
        val next = launch(reloaded, t0 + 3 * 24 * 60 * minute)
        assertEquals(0, next.failedLaunches)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(next, t0 + 3 * 24 * 60 * minute))
    }

    // ---------------------------------------------------------------- healthy

    @Test
    fun markHealthyClearsFailedLaunchEvidence() {
        var state = CrashGuardState()
        state = launch(state, t0)
        state = launch(state, t0 + minute)
        state = launch(state, t0 + 2 * minute)
        assertEquals(2, state.failedLaunches)
        state = CrashGuardPolicy.onHealthy(state, t0 + 3 * minute)
        assertEquals(0, state.failedLaunches)
        assertEquals(0L, state.pendingLaunchAt)
        // The launch that proved itself must not be counted as failed next time.
        val next = launch(state, t0 + 4 * minute)
        assertEquals(0, next.failedLaunches)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(next, t0 + 4 * minute))
    }

    @Test
    fun healthyLaunchDoesNotEraseRecentCrashEvidence() {
        // A crash, a successful restart, then a second crash is still two crashes in ten minutes.
        var state = CrashGuardPolicy.onCrash(CrashGuardState(), t0)
        state = launch(state, t0 + 2 * minute)
        state = CrashGuardPolicy.onHealthy(state, t0 + 2 * minute)
        state = CrashGuardPolicy.onCrash(state, t0 + 5 * minute)
        assertTrue(CrashGuardPolicy.shouldShowRecovery(state, t0 + 5 * minute))
    }

    @Test
    fun normalLaunchProducesNoFalsePositive() {
        // Cold start, healthy UI, normal close — repeated many times over days.
        var state = CrashGuardState()
        var now = t0
        repeat(20) {
            state = launch(state, now)
            state = CrashGuardPolicy.onHealthy(state, now + 2_000)
            state = CrashGuardPolicy.onGracefulStop(state, now + 30_000)
            now += 6 * 60 * minute
            assertFalse(CrashGuardPolicy.shouldShowRecovery(state, now))
        }
    }

    @Test
    fun recoveryStateRecoversAfterAHealthyLaunch() {
        // Already in recovery: user taps "Try again", the app starts fine.
        var state = CrashGuardPolicy.onCrash(CrashGuardState(), t0)
        state = CrashGuardPolicy.onCrash(state, t0 + minute)
        assertTrue(CrashGuardPolicy.shouldShowRecovery(state, t0 + minute))
        val cleared = CrashGuardPolicy.onHealthy(CrashGuardState.fromJson(null), t0 + 2 * minute)
        assertFalse(CrashGuardPolicy.shouldShowRecovery(cleared, t0 + 2 * minute))
    }

    @Test
    fun gracefulStopIsIgnoredWhenTheLaunchAlreadyProvedHealthy() {
        val healthy = CrashGuardPolicy.onHealthy(launch(CrashGuardState(), t0), t0 + 1_000)
        val stopped = CrashGuardPolicy.onGracefulStop(healthy, t0 + 2_000)
        assertEquals(0L, stopped.pendingLaunchAt)
        assertEquals(healthy, stopped)
    }

    // ------------------------------------------------------- corrupt / legacy

    @Test
    fun corruptGuardFileDegradesToNoEvidence() {
        listOf("", "   ", "not json", "{}", "[]", "null", """{"crashTimes":"nope"}""").forEach { raw ->
            val state = CrashGuardState.fromJson(raw)
            assertFalse(
                "corrupt guard payload must never trigger recovery: $raw",
                CrashGuardPolicy.shouldShowRecovery(state, t0),
            )
        }
    }

    @Test
    fun stateSurvivesEncodingRoundTrip() {
        var state = CrashGuardState()
        state = launch(state, t0)
        state = CrashGuardPolicy.onCrash(state, t0 + 1_000)
        val decoded = CrashGuardState.fromJson(state.toJson().toString())
        assertEquals(state, decoded)
    }

    // ------------------------------------------------------- usable stage gate

    @Test
    fun onlyRealStagesCountAsUsable() {
        assertTrue(CrashGuardPolicy.isUsableStage(StartupStage.READY))
        assertTrue(CrashGuardPolicy.isUsableStage(StartupStage.SETUP_REQUIRED))
        assertTrue(CrashGuardPolicy.isUsableStage(StartupStage.ERROR))
        // Transitional stages must never mark the app healthy: a hang or crash inside them is
        // exactly what the guard has to catch.
        assertFalse(CrashGuardPolicy.isUsableStage(StartupStage.CHECKING))
        assertFalse(CrashGuardPolicy.isUsableStage(StartupStage.INSTALLING))
        assertFalse(CrashGuardPolicy.isUsableStage(StartupStage.INITIALIZING))
        assertFalse(CrashGuardPolicy.isUsableStage(StartupStage.MODEL_SETUP))
    }
}
