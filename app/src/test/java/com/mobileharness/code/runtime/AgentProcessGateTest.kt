package com.mobileharness.code.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProcessGateTest {

    @Test
    fun defaultLimitIsTwoConcurrentHeavySessions() {
        assertEquals(2, AgentProcessGate.MAX_CONCURRENT)
        assertEquals(2, AgentProcessLimiter.DEFAULT_MAX_CONCURRENT)
    }

    @Test
    fun limiterAcceptsUpToItsLimitAndRefusesBeyond() {
        val limiter = AgentProcessLimiter(maxConcurrent = 2)
        assertTrue(limiter.tryAcquire("first"))
        assertEquals(1, limiter.activeCount())
        assertTrue(limiter.tryAcquire("second"))
        assertEquals(2, limiter.activeCount())
        assertTrue(limiter.isAtCapacity())

        assertFalse(limiter.tryAcquire("third"))
        assertEquals(2, limiter.activeCount())
        assertEquals(listOf("first", "second"), limiter.activeOwners())
    }

    @Test
    fun releasingOneSlotAdmitsTheNextSession() {
        val limiter = AgentProcessLimiter(maxConcurrent = 2)
        assertTrue(limiter.tryAcquire("first"))
        assertTrue(limiter.tryAcquire("second"))
        assertFalse(limiter.tryAcquire("third"))

        assertTrue(limiter.release("first"))
        assertFalse(limiter.isAtCapacity())
        assertTrue(limiter.tryAcquire("third"))
        assertEquals(listOf("second", "third"), limiter.activeOwners())
    }

    @Test
    fun reacquiringTheSameOwnerIsIdempotentAndDoesNotConsumeTwoSlots() {
        val limiter = AgentProcessLimiter(maxConcurrent = 2)
        assertTrue(limiter.tryAcquire("session-a"))
        assertTrue(limiter.tryAcquire("session-a"))
        assertEquals(1, limiter.activeCount())
        assertTrue(limiter.tryAcquire("session-b"))
        assertTrue(limiter.isAtCapacity())
    }

    @Test
    fun releaseIsSafeWhenNoSlotWasHeld() {
        val limiter = AgentProcessLimiter(maxConcurrent = 2)
        assertFalse(limiter.release("never-acquired"))
        assertEquals(0, limiter.activeCount())
    }

    @Test
    fun blankOwnerIsNeverAdmitted() {
        val limiter = AgentProcessLimiter(maxConcurrent = 2)
        assertFalse(limiter.tryAcquire(""))
        assertFalse(limiter.tryAcquire("   "))
        assertEquals(0, limiter.activeCount())
    }

    @Test
    fun clearDropsEveryReservation() {
        val limiter = AgentProcessLimiter(maxConcurrent = 1)
        assertTrue(limiter.tryAcquire("only"))
        assertTrue(limiter.isAtCapacity())
        limiter.clear()
        assertEquals(0, limiter.activeCount())
        assertTrue(limiter.tryAcquire("next"))
    }

    @Test
    fun capacityMessageExplainsTheLimitInsteadOfFailingSilently() {
        val message = AgentProcessGate.capacityMessage()
        assertTrue(message.contains("at most 2"))
        assertTrue(message.contains("memory"))
    }

    @Test
    fun appWideGateStartsWithRoomAndReleasesWhatItTook() {
        // The shared singleton must not start saturated, otherwise every fresh launch would refuse.
        val before = AgentProcessGate.activeCount()
        assertTrue(before < AgentProcessGate.MAX_CONCURRENT)
        val owner = "test-owner-${System.nanoTime()}"
        assertTrue(AgentProcessGate.tryAcquire(owner))
        assertEquals(before + 1, AgentProcessGate.activeCount())
        assertTrue(AgentProcessGate.release(owner))
        assertEquals(before, AgentProcessGate.activeCount())
    }

    @Test
    fun defaultRefusalMessageIsUserFacing() {
        assertTrue(RuntimeAdmission.DEFAULT_REFUSAL.isNotBlank())
        assertTrue(RuntimeAdmission.DEFAULT_REFUSAL.contains("heavy task"))
    }
}
