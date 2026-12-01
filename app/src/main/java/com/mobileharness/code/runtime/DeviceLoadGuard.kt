package com.mobileharness.code.runtime

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/**
 * Read-only snapshot of the phone's thermal, power and memory state.
 *
 * Deliberately made of plain numbers so every decision below is a pure function that can be
 * unit-tested without an Android device: an agent session must be admitted or refused by a
 * deterministic rule, not by an untested call into a framework API.
 */
data class DeviceLoadSnapshot(
    /** Raw `PowerManager.THERMAL_STATUS_*` value, or [DeviceLoadGuard.THERMAL_STATUS_UNAVAILABLE]. */
    val thermalStatus: Int = DeviceLoadGuard.THERMAL_STATUS_UNAVAILABLE,
    val batteryTemperatureC: Float? = null,
    val charging: Boolean = false,
    val batteryPercent: Int? = null,
    val availableMemoryMb: Long = 0L,
    val totalMemoryMb: Long = 0L,
    val lowMemory: Boolean = false,
)

enum class DeviceHeat { NOMINAL, WARNING, CRITICAL }

enum class DevicePower { OK, LOW, CRITICAL }

enum class DeviceMemory { OK, TIGHT, EXHAUSTED }

/** How a new heavy task should be treated given the current device load. */
enum class DeviceLoadSeverity { OK, WARNING, BLOCKED }

data class DeviceLoadVerdict(
    val severity: DeviceLoadSeverity = DeviceLoadSeverity.OK,
    val heat: DeviceHeat = DeviceHeat.NOMINAL,
    val power: DevicePower = DevicePower.OK,
    val memory: DeviceMemory = DeviceMemory.OK,
    /** One short, user-facing sentence; null when nothing is wrong. */
    val reason: String? = null,
) {
    val isBlocked: Boolean get() = severity == DeviceLoadSeverity.BLOCKED
    val isWarning: Boolean get() = severity == DeviceLoadSeverity.WARNING
}

/**
 * Guard that keeps a long agent session (Claude Code, Antigravity, Gradle) from pushing the
 * phone into thermal shutdown or an out-of-memory kill.
 *
 * This is a *read-only* advisory: it never changes system settings, never tries to influence the
 * Android low-memory killer and never force-stops an agent that is already working. It only
 * decides whether a *new* heavy session may start, and how loudly the user should be warned.
 *
 * The thermal status reported by [PowerManager] is the authoritative OS signal (the platform has
 * already folded in skin/CPU/battery sensors). The battery temperature is used as a secondary
 * signal and as the only signal on Android 9, where thermal status does not exist.
 */
object DeviceLoadGuard {
    // Numeric mirrors of PowerManager.THERMAL_STATUS_*, kept local so the policy stays free of
    // framework constants and remains unit-testable.
    const val THERMAL_STATUS_NONE = 0
    const val THERMAL_STATUS_LIGHT = 1
    const val THERMAL_STATUS_MODERATE = 2
    const val THERMAL_STATUS_SEVERE = 3
    const val THERMAL_STATUS_CRITICAL = 4
    const val THERMAL_STATUS_EMERGENCY = 5
    const val THERMAL_STATUS_SHUTDOWN = 6
    const val THERMAL_STATUS_UNAVAILABLE = -1

    /** Battery temperature at which a new heavy task deserves a warning. */
    const val WARN_TEMPERATURE_C = 42.0f

    /** Battery temperature at which a new heavy task should not be started. */
    const val CRITICAL_TEMPERATURE_C = 46.0f

    /** Battery percentage at which a long task deserves a warning (when not charging). */
    const val LOW_BATTERY_PERCENT = 20

    /** Battery percentage below which a new heavy task should not be started. */
    const val CRITICAL_BATTERY_PERCENT = 10

    /** Free RAM, as a fraction of physical RAM, below which a build is likely to be OOM-killed. */
    const val TIGHT_FREE_FRACTION = 0.15

    /** Free RAM, as a fraction of physical RAM, below which a new heavy task must not start. */
    const val EXHAUSTED_FREE_FRACTION = 0.08

    fun heatOf(snapshot: DeviceLoadSnapshot): DeviceHeat {
        val byThermal = when (snapshot.thermalStatus) {
            THERMAL_STATUS_CRITICAL, THERMAL_STATUS_EMERGENCY, THERMAL_STATUS_SHUTDOWN -> DeviceHeat.CRITICAL
            THERMAL_STATUS_MODERATE, THERMAL_STATUS_SEVERE -> DeviceHeat.WARNING
            else -> DeviceHeat.NOMINAL
        }
        if (byThermal == DeviceHeat.CRITICAL) return byThermal
        val temperature = snapshot.batteryTemperatureC ?: return byThermal
        val byBattery = when {
            temperature >= CRITICAL_TEMPERATURE_C -> DeviceHeat.CRITICAL
            temperature >= WARN_TEMPERATURE_C -> DeviceHeat.WARNING
            else -> DeviceHeat.NOMINAL
        }
        return if (byBattery.ordinal > byThermal.ordinal) byBattery else byThermal
    }

    fun powerOf(snapshot: DeviceLoadSnapshot): DevicePower {
        // Charging is not a hazard by itself, but a phone on the charger already runs warmer and
        // reaching a low percentage while plugged in means the cable is not delivering power.
        val percent = snapshot.batteryPercent ?: return DevicePower.OK
        return when {
            percent <= CRITICAL_BATTERY_PERCENT && !snapshot.charging -> DevicePower.CRITICAL
            percent <= LOW_BATTERY_PERCENT && !snapshot.charging -> DevicePower.LOW
            else -> DevicePower.OK
        }
    }

    fun memoryOf(snapshot: DeviceLoadSnapshot): DeviceMemory {
        // The platform's own low-memory flag wins: it is what the low-memory killer acts on.
        if (snapshot.lowMemory) return DeviceMemory.EXHAUSTED
        val total = snapshot.totalMemoryMb.takeIf { it > 0 } ?: return DeviceMemory.OK
        val free = snapshot.availableMemoryMb.coerceAtLeast(0)
        val fraction = free.toDouble() / total.toDouble()
        return when {
            fraction <= EXHAUSTED_FREE_FRACTION -> DeviceMemory.EXHAUSTED
            fraction <= TIGHT_FREE_FRACTION -> DeviceMemory.TIGHT
            else -> DeviceMemory.OK
        }
    }

    /**
     * Combines the three independent readings into a single admission decision.
     *
     * A critical reading from any source blocks a *new* heavy session; a moderate reading only
     * warns. Nothing here stops work that is already running.
     */
    fun evaluate(snapshot: DeviceLoadSnapshot): DeviceLoadVerdict {
        val heat = heatOf(snapshot)
        val power = powerOf(snapshot)
        val memory = memoryOf(snapshot)
        val severity = when {
            heat == DeviceHeat.CRITICAL || memory == DeviceMemory.EXHAUSTED ||
                power == DevicePower.CRITICAL -> DeviceLoadSeverity.BLOCKED
            heat == DeviceHeat.WARNING || memory == DeviceMemory.TIGHT ||
                power == DevicePower.LOW -> DeviceLoadSeverity.WARNING
            else -> DeviceLoadSeverity.OK
        }
        val reason = when (severity) {
            DeviceLoadSeverity.OK -> null
            DeviceLoadSeverity.BLOCKED -> when {
                heat == DeviceHeat.CRITICAL -> heatReason(snapshot, blocking = true)
                memory == DeviceMemory.EXHAUSTED -> memoryReason(snapshot, blocking = true)
                else -> powerReason(snapshot, blocking = true)
            }
            DeviceLoadSeverity.WARNING -> when {
                heat == DeviceHeat.WARNING -> heatReason(snapshot, blocking = false)
                memory == DeviceMemory.TIGHT -> memoryReason(snapshot, blocking = false)
                else -> powerReason(snapshot, blocking = false)
            }
        }
        return DeviceLoadVerdict(severity, heat, power, memory, reason)
    }

    private fun heatReason(snapshot: DeviceLoadSnapshot, blocking: Boolean): String {
        val temperature = snapshot.batteryTemperatureC
            ?.let { "${it.toInt()} °C" }
        val measured = when {
            temperature != null -> "The phone is at $temperature"
            snapshot.thermalStatus != THERMAL_STATUS_UNAVAILABLE -> "Android reports a high thermal state"
            else -> "The phone is running hot"
        }
        return if (blocking) {
            "$measured. Let it cool down before starting another heavy task."
        } else {
            "$measured. Long builds may slow down or trigger thermal protection."
        }
    }

    private fun memoryReason(snapshot: DeviceLoadSnapshot, blocking: Boolean): String {
        val free = snapshot.availableMemoryMb
        val detail = if (free > 0) "${free} MB of memory are free" else "memory is critically low"
        return if (blocking) {
            "Only $detail. Close other apps before starting another heavy task."
        } else {
            "Only $detail. A Gradle build may be killed by Android."
        }
    }

    private fun powerReason(snapshot: DeviceLoadSnapshot, blocking: Boolean): String {
        val percent = snapshot.batteryPercent
        val detail = if (percent != null) "Battery is at $percent%" else "Battery is low"
        return if (blocking) {
            "$detail and the phone is not charging. Charge it before starting another heavy task."
        } else {
            "$detail. Connect the charger for a long build."
        }
    }

    /**
     * Reads the live device state. Registration with a null receiver only retrieves the sticky
     * battery broadcast, so this observes the phone and never modifies anything.
     */
    fun read(context: Context): DeviceLoadSnapshot {
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.getSystemService(PowerManager::class.java)?.currentThermalStatus
                    ?: THERMAL_STATUS_UNAVAILABLE
            }.getOrDefault(THERMAL_STATUS_UNAVAILABLE)
        } else {
            THERMAL_STATUS_UNAVAILABLE
        }

        val battery = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val rawTemperature = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val batteryTemperatureC = if (rawTemperature == Int.MIN_VALUE) null else rawTemperature / 10f
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) (level * 100) / scale else null

        val memoryInfo = ActivityManager.MemoryInfo()
        val lowMemory = runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            manager?.getMemoryInfo(memoryInfo)
        }.isSuccess && memoryInfo.lowMemory

        return DeviceLoadSnapshot(
            thermalStatus = thermalStatus,
            batteryTemperatureC = batteryTemperatureC,
            charging = charging,
            batteryPercent = batteryPercent,
            availableMemoryMb = (memoryInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L),
            totalMemoryMb = (memoryInfo.totalMem / (1024L * 1024L)).coerceAtLeast(0L),
            lowMemory = lowMemory,
        )
    }

    /** Convenience: read the phone and decide in one call. */
    fun inspect(context: Context): DeviceLoadVerdict = evaluate(read(context))
}
