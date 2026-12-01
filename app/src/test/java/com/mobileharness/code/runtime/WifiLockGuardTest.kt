package com.mobileharness.code.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the Wi-Fi lock lifecycle that keeps the radio awake for a running task.
 *
 * The lock exists because phones power Wi-Fi down when the screen turns off, which cuts long agent
 * streams mid-response. The Android calls are injected here, so every transition that matters —
 * activation, release, refusal, task cancellation and a later task — is proven on a plain JVM
 * instead of on a device with the screen locked.
 */
class WifiLockGuardTest {

    /** Records what the guard asks the platform to do. */
    private class Platform(val acquireResult: Boolean = true) {
        var acquireCalls = 0
        var releaseCalls = 0
        var held = false
        var acquireThrows = false
        var releaseThrows = false

        fun guard() = WifiLockGuard(
            acquireLock = {
                acquireCalls++
                if (acquireThrows) throw IllegalStateException("no radio")
                if (acquireResult) held = true
                acquireResult
            },
            releaseLock = {
                releaseCalls++
                if (releaseThrows) throw IllegalStateException("release failed")
                held = false
            },
        )
    }

    // --- activation -------------------------------------------------------------------------

    @Test
    fun aStartingTaskAcquiresTheLock() {
        val platform = Platform()
        val guard = platform.guard()

        assertEquals(WifiLockGuard.Result.ACQUIRED, guard.acquire())
        assertTrue(guard.isHeld)
        assertTrue(platform.held)
        assertEquals(1, platform.acquireCalls)
        assertEquals(1, guard.acquisitions)
    }

    @Test
    fun aSecondAcquireWhileHeldDoesNotTouchThePlatform() {
        val platform = Platform()
        val guard = platform.guard()

        guard.acquire()
        // A superseded task sends ACTION_START again; the radio must not be dropped and retaken.
        assertEquals(WifiLockGuard.Result.ALREADY_HELD, guard.acquire())
        assertEquals(1, platform.acquireCalls)
        assertTrue(guard.isHeld)
    }

    // --- release ----------------------------------------------------------------------------

    @Test
    fun releaseLetsTheRadioSleepAgain() {
        val platform = Platform()
        val guard = platform.guard()

        guard.acquire()
        guard.release()

        assertFalse(guard.isHeld)
        assertFalse(platform.held)
        assertEquals(1, platform.releaseCalls)
        assertEquals(1, guard.releases)
    }

    @Test
    fun releaseIsSafeToCallTwice() {
        val platform = Platform()
        val guard = platform.guard()

        guard.acquire()
        guard.release()
        // Terminal paths can overlap (finishTask followed by onDestroy); the second call is a no-op.
        guard.release()

        assertEquals(1, platform.releaseCalls)
        assertEquals(1, guard.releases)
        assertFalse(guard.isHeld)
    }

    @Test
    fun releaseWithoutAcquireNeverTouchesThePlatform() {
        val platform = Platform()
        val guard = platform.guard()

        // A task that never acquired (no Wi-Fi radio) still reaches every terminal path.
        guard.release()

        assertEquals(0, platform.releaseCalls)
        assertFalse(guard.isHeld)
    }

    // --- failure handling -------------------------------------------------------------------

    @Test
    fun aDeviceWithoutWifiDegradesQuietly() {
        val platform = Platform(acquireResult = false)
        val guard = platform.guard()

        assertEquals(WifiLockGuard.Result.UNAVAILABLE, guard.acquire())
        assertFalse(guard.isHeld)
        assertTrue(guard.isUnavailable)
        assertEquals(1, guard.failures)
    }

    @Test
    fun aRefusedLockIsNotRetriedForTheSameTask() {
        val platform = Platform(acquireResult = false)
        val guard = platform.guard()

        guard.acquire()
        guard.acquire()

        // One attempt per task: a platform that says no is believed, not hammered.
        assertEquals(1, platform.acquireCalls)
        assertEquals(1, guard.failures)
    }

    @Test
    fun aPlatformExceptionDoesNotEscape() {
        val platform = Platform().apply { acquireThrows = true }
        val guard = platform.guard()

        // Must not throw: a thrown SecurityException here would kill the foreground service and
        // with it the task.
        assertEquals(WifiLockGuard.Result.UNAVAILABLE, guard.acquire())
        assertFalse(guard.isHeld)
        assertTrue(guard.isUnavailable)
    }

    @Test
    fun aThrowingReleaseDoesNotTrapTheGuardAsHeld() {
        val platform = Platform().apply { releaseThrows = true }
        val guard = platform.guard()

        guard.acquire()
        guard.release()

        // Even if the platform call fails, the guard must stop believing it holds the lock, otherwise
        // the next task would never acquire it again.
        assertFalse(guard.isHeld)
        assertEquals(1, guard.releases)
    }

    // --- task interruption and re-execution -------------------------------------------------

    @Test
    fun cancellingATaskReleasesTheLockAndAllowsReacquisition() {
        val platform = Platform()
        val guard = platform.guard()

        guard.acquire()
        guard.release() // task cancelled
        assertEquals(WifiLockGuard.Result.ACQUIRED, guard.acquire()) // user retries
        assertTrue(guard.isHeld)
        assertEquals(2, platform.acquireCalls)
        assertEquals(2, guard.acquisitions)
    }

    @Test
    fun theNextTaskRetriesAfterARefusal() {
        val platform = Platform(acquireResult = false)
        val guard = platform.guard()

        guard.acquire()
        assertTrue(guard.isUnavailable)
        guard.release() // the task that saw the refusal ends
        guard.acquire() // Wi-Fi may exist by now — try again

        assertEquals(2, platform.acquireCalls)
        assertEquals(2, guard.failures)
    }

    @Test
    fun repeatedTaskCyclesAcquireAndReleaseExactlyOncePerTask() {
        val platform = Platform()
        val guard = platform.guard()

        repeat(3) {
            guard.acquire()
            guard.release()
        }

        assertEquals(3, platform.acquireCalls)
        assertEquals(3, platform.releaseCalls)
        assertEquals(3, guard.acquisitions)
        assertEquals(3, guard.releases)
        assertFalse(guard.isHeld)
        assertFalse(platform.held)
    }

    // --- platform compatibility -------------------------------------------------------------

    @Test
    fun modesMatchTheValuesDeclaredByThePlatform() {
        // Verified against android.jar (WifiManager): FULL=1, FULL_HIGH_PERF=3, FULL_LOW_LATENCY=4.
        assertEquals(1, WifiLockMode.FULL)
        assertEquals(3, WifiLockMode.FULL_HIGH_PERF)
        assertEquals(4, WifiLockMode.FULL_LOW_LATENCY)
    }

    @Test
    fun api28UsesTheHighestModeAvailableBelowAndroid10() {
        // WIFI_MODE_FULL_LOW_LATENCY does not exist before API 29, so it must never be requested.
        assertEquals(WifiLockMode.FULL_HIGH_PERF, WifiLockPolicy.modeForSdk(28))
    }

    @Test
    fun android10AndLaterUseTheNonDeprecatedLowLatencyMode() {
        listOf(29, 30, 33, 34, 35, 36).forEach { sdk ->
            assertEquals(
                "API $sdk must use the low-latency mode",
                WifiLockMode.FULL_LOW_LATENCY,
                WifiLockPolicy.modeForSdk(sdk),
            )
        }
    }

    @Test
    fun theDeprecatedOlderModesAreNeverSelected() {
        // WIFI_MODE_FULL (1) scans and WIFI_MODE_FULL_HIGH_PERF (3) is deprecated from API 29 on.
        (28..40).forEach { sdk ->
            assertTrue(
                "API $sdk must not use the deprecated WIFI_MODE_FULL",
                WifiLockPolicy.modeForSdk(sdk) != WifiLockMode.FULL,
            )
        }
    }

    @Test
    fun theLockCarriesADiagnosticTag() {
        // Must be findable in `dumpsys wifi` next to the CPU wake lock of the same task.
        assertTrue(WifiLockPolicy.TAG.contains("mobileharness"))
        assertTrue(WifiLockPolicy.TAG.contains("active-coding-task"))
    }
}
