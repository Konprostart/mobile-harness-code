package com.mobileharness.code.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLoadGuardTest {

    private fun snapshot(
        thermalStatus: Int = DeviceLoadGuard.THERMAL_STATUS_NONE,
        batteryTemperatureC: Float? = 32.0f,
        charging: Boolean = false,
        batteryPercent: Int? = 80,
        availableMemoryMb: Long = 2_500,
        totalMemoryMb: Long = 7_600,
        lowMemory: Boolean = false,
    ) = DeviceLoadSnapshot(
        thermalStatus = thermalStatus,
        batteryTemperatureC = batteryTemperatureC,
        charging = charging,
        batteryPercent = batteryPercent,
        availableMemoryMb = availableMemoryMb,
        totalMemoryMb = totalMemoryMb,
        lowMemory = lowMemory,
    )

    @Test
    fun healthyPhoneIsAdmittedWithoutWarning() {
        val verdict = DeviceLoadGuard.evaluate(snapshot())
        assertEquals(DeviceLoadSeverity.OK, verdict.severity)
        assertFalse(verdict.isBlocked)
        assertFalse(verdict.isWarning)
        assertNull(verdict.reason)
    }

    @Test
    fun moderateThermalStatusOnlyWarns() {
        val verdict = DeviceLoadGuard.evaluate(snapshot(thermalStatus = DeviceLoadGuard.THERMAL_STATUS_MODERATE))
        assertEquals(DeviceHeat.WARNING, verdict.heat)
        assertEquals(DeviceLoadSeverity.WARNING, verdict.severity)
        assertFalse(verdict.isBlocked)
        assertNotNull(verdict.reason)
    }

    @Test
    fun criticalThermalStatusBlocksNewHeavyTask() {
        listOf(
            DeviceLoadGuard.THERMAL_STATUS_CRITICAL,
            DeviceLoadGuard.THERMAL_STATUS_EMERGENCY,
            DeviceLoadGuard.THERMAL_STATUS_SHUTDOWN,
        ).forEach { status ->
            val verdict = DeviceLoadGuard.evaluate(snapshot(thermalStatus = status))
            assertEquals(DeviceHeat.CRITICAL, verdict.heat)
            assertEquals(DeviceLoadSeverity.BLOCKED, verdict.severity)
            assertTrue(verdict.reason!!.contains("cool down"))
        }
    }

    @Test
    fun batteryTemperatureActsAsSecondaryHeatSignal() {
        assertEquals(
            DeviceHeat.WARNING,
            DeviceLoadGuard.evaluate(snapshot(batteryTemperatureC = DeviceLoadGuard.WARN_TEMPERATURE_C))
                .heat,
        )
        assertEquals(
            DeviceHeat.CRITICAL,
            DeviceLoadGuard.evaluate(snapshot(batteryTemperatureC = DeviceLoadGuard.CRITICAL_TEMPERATURE_C))
                .heat,
        )
        // Below the warning threshold nothing is reported.
        assertEquals(DeviceHeat.NOMINAL, DeviceLoadGuard.evaluate(snapshot(batteryTemperatureC = 35f)).heat)
    }

    @Test
    fun heatLevelIsTheWorstOfThermalStatusAndBattery() {
        // The framework reports a moderate thermal state, but the battery is already critical.
        val verdict = DeviceLoadGuard.evaluate(
            snapshot(
                thermalStatus = DeviceLoadGuard.THERMAL_STATUS_MODERATE,
                batteryTemperatureC = DeviceLoadGuard.CRITICAL_TEMPERATURE_C,
            ),
        )
        assertEquals(DeviceHeat.CRITICAL, verdict.heat)
        assertEquals(DeviceLoadSeverity.BLOCKED, verdict.severity)
    }

    @Test
    fun lowBatteryWarnsOnlyWhenNotCharging() {
        assertEquals(DevicePower.LOW, DeviceLoadGuard.evaluate(snapshot(batteryPercent = 15)).power)
        assertEquals(DevicePower.OK, DeviceLoadGuard.evaluate(snapshot(batteryPercent = 15, charging = true)).power)
        assertEquals(DevicePower.CRITICAL, DeviceLoadGuard.evaluate(snapshot(batteryPercent = 5)).power)
        assertTrue(
            DeviceLoadGuard.evaluate(snapshot(batteryPercent = 5)).severity == DeviceLoadSeverity.BLOCKED,
        )
        // A charging phone at 5% still runs, because the charger is delivering power.
        assertEquals(DevicePower.OK, DeviceLoadGuard.evaluate(snapshot(batteryPercent = 5, charging = true)).power)
    }

    @Test
    fun memoryThresholdsScaleWithPhysicalRam() {
        val smallPhone = snapshot(availableMemoryMb = 300, totalMemoryMb = 2_000)
        assertEquals(DeviceMemory.TIGHT, DeviceLoadGuard.memoryOf(smallPhone))
        val smallPhoneExhausted = snapshot(availableMemoryMb = 100, totalMemoryMb = 2_000)
        assertEquals(DeviceMemory.EXHAUSTED, DeviceLoadGuard.memoryOf(smallPhoneExhausted))

        val largePhone = snapshot(availableMemoryMb = 2_500, totalMemoryMb = 7_600)
        assertEquals(DeviceMemory.OK, DeviceLoadGuard.memoryOf(largePhone))
        val largePhoneTight = snapshot(availableMemoryMb = 900, totalMemoryMb = 7_600)
        assertEquals(DeviceMemory.TIGHT, DeviceLoadGuard.memoryOf(largePhoneTight))
        val largePhoneExhausted = snapshot(availableMemoryMb = 400, totalMemoryMb = 7_600)
        assertEquals(DeviceMemory.EXHAUSTED, DeviceLoadGuard.memoryOf(largePhoneExhausted))
    }

    @Test
    fun platformLowMemoryFlagAlwaysBlocks() {
        // A phone that is not yet below the fraction but is flagged low-memory by Android.
        val verdict = DeviceLoadGuard.evaluate(
            snapshot(availableMemoryMb = 3_000, totalMemoryMb = 7_600, lowMemory = true),
        )
        assertEquals(DeviceMemory.EXHAUSTED, verdict.memory)
        assertEquals(DeviceLoadSeverity.BLOCKED, verdict.severity)
        assertTrue(verdict.reason!!.contains("memory"))
    }

    @Test
    fun unknownReadingsNeverBlock() {
        // Android 9 has no thermal status and some devices expose no battery extras at all.
        val verdict = DeviceLoadGuard.evaluate(
            DeviceLoadSnapshot(
                thermalStatus = DeviceLoadGuard.THERMAL_STATUS_UNAVAILABLE,
                batteryTemperatureC = null,
                batteryPercent = null,
                availableMemoryMb = 0,
                totalMemoryMb = 0,
            ),
        )
        assertEquals(DeviceLoadSeverity.OK, verdict.severity)
        assertNull(verdict.reason)
    }

    @Test
    fun blockedVerdictWinsOverWarningFromAnotherSignal() {
        val verdict = DeviceLoadGuard.evaluate(
            snapshot(
                thermalStatus = DeviceLoadGuard.THERMAL_STATUS_MODERATE,
                availableMemoryMb = 100,
            ),
        )
        assertEquals(DeviceLoadSeverity.BLOCKED, verdict.severity)
        assertEquals(DeviceMemory.EXHAUSTED, verdict.memory)
    }
}
