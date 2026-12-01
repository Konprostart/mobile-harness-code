package com.mobileharness.code.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wake-lock budget is the guarantee that a long unattended task cannot keep the CPU awake
 * forever. These tests pin that guarantee without needing an Android device: the accounting is a
 * pure object, so the bound can be proven here instead of after a multi-hour thermal event.
 */
class WakeLockBudgetTest {

    @Test
    fun aFreshBudgetAllowsOneFullHold() {
        val budget = WakeLockBudget()
        assertFalse(budget.isExhausted)
        assertEquals(WakeLockBudget.DEFAULT_MAX_HOLD_MS, budget.nextHoldMs())
    }

    @Test
    fun totalWakeTimeIsCappedAtThreeHours() {
        val budget = WakeLockBudget()
        assertEquals(90L * 60L * 1_000L, budget.nextHoldMs())
        budget.recordHeld(budget.nextHoldMs())
        // The second hold is the same length until the total budget runs out.
        assertEquals(90L * 60L * 1_000L, budget.nextHoldMs())
        budget.recordHeld(budget.nextHoldMs())
        assertEquals(180L * 60L * 1_000L, budget.totalHeldMs)
        assertTrue(budget.isExhausted)
        assertEquals(0L, budget.nextHoldMs())
    }

    @Test
    fun theLastHoldIsClampedToWhatIsLeftOfTheBudget() {
        val budget = WakeLockBudget()
        budget.recordHeld(budget.nextHoldMs())
        // A short first hold leaves a remainder smaller than one full hold.
        budget.recordHeld(70L * 60L * 1_000L)
        val remaining = 180L * 60L * 1_000L - 160L * 60L * 1_000L
        assertEquals(remaining, budget.nextHoldMs())
        assertFalse(budget.isExhausted)
    }

    @Test
    fun recordedTimeIsNeverNegativeAndNeverOverflowsTheCap() {
        val budget = WakeLockBudget()
        budget.recordHeld(-5_000L)
        assertEquals(0L, budget.totalHeldMs)
        budget.recordHeld(Long.MAX_VALUE)
        assertEquals(WakeLockBudget.DEFAULT_MAX_TASK_MS, budget.totalHeldMs)
        assertTrue(budget.isExhausted)
    }

    @Test
    fun refreshHappensBeforeTheHoldExpires() {
        val budget = WakeLockBudget()
        val hold = budget.nextHoldMs()
        assertTrue(budget.refreshDelayMs(hold) < hold)
    }

    @Test
    fun refreshDelayHasAFloorSoATinyBudgetCannotSpin() {
        val budget = WakeLockBudget()
        assertEquals(WakeLockBudget.DEFAULT_MIN_REFRESH_MS, budget.refreshDelayMs(1_000L))
    }

    @Test
    fun spendingTheBudgetIsIdempotent() {
        val budget = WakeLockBudget()
        budget.spendAll()
        budget.spendAll()
        assertTrue(budget.isExhausted)
        assertEquals(0L, budget.nextHoldMs())
    }

    @Test
    fun resetGivesANewTaskAFreshBudget() {
        val budget = WakeLockBudget()
        budget.spendAll()
        assertTrue(budget.isExhausted)
        budget.reset()
        assertFalse(budget.isExhausted)
        assertEquals(0L, budget.totalHeldMs)
        assertEquals(WakeLockBudget.DEFAULT_MAX_HOLD_MS, budget.nextHoldMs())
    }

    @Test
    fun aShorterConfiguredBudgetIsRespected() {
        val budget = WakeLockBudget(
            maxTaskMs = 10L * 60L * 1_000L,
            maxHoldMs = 4L * 60L * 1_000L,
            minRefreshMs = 1_000L,
        )
        budget.recordHeld(budget.nextHoldMs())
        budget.recordHeld(budget.nextHoldMs())
        // 8 minutes spent of a 10-minute budget: only 2 minutes may be requested.
        assertEquals(2L * 60L * 1_000L, budget.nextHoldMs())
        budget.recordHeld(budget.nextHoldMs())
        assertTrue(budget.isExhausted)
    }

    @Test
    fun invalidConfigurationIsRejected() {
        listOf(
            { WakeLockBudget(maxTaskMs = 0L) },
            { WakeLockBudget(maxHoldMs = 0L) },
            { WakeLockBudget(minRefreshMs = 0L) },
        ).forEach { build ->
            var threw = false
            try {
                build()
            } catch (expected: IllegalArgumentException) {
                threw = true
            }
            assertTrue(threw)
        }
    }
}
