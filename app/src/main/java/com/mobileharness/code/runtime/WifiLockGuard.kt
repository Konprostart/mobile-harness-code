package com.mobileharness.code.runtime

/**
 * Numeric mirrors of `android.net.wifi.WifiManager.WIFI_MODE_*`.
 *
 * Kept local, exactly like the thermal-status mirrors in [DeviceLoadGuard], so the mode choice stays
 * a pure function that a plain JVM test can prove. The values are the ones declared by the platform
 * (`WIFI_MODE_FULL = 1`, `WIFI_MODE_FULL_HIGH_PERF = 3`, `WIFI_MODE_FULL_LOW_LATENCY = 4`).
 */
internal object WifiLockMode {
    /** `WIFI_MODE_FULL`: the radio stays awake but may still scan. Deprecated in API 29. */
    const val FULL = 1

    /** `WIFI_MODE_FULL_HIGH_PERF`: highest throughput, highest battery cost. Deprecated in API 29. */
    const val FULL_HIGH_PERF = 3

    /** `WIFI_MODE_FULL_LOW_LATENCY`: the API 29+ replacement for high-performance mode. */
    const val FULL_LOW_LATENCY = 4
}

/** Chooses a Wi-Fi lock mode that is current for the given platform level. */
internal object WifiLockPolicy {
    /**
     * Android 10 (API 29) deprecated both older full-power modes and introduced the low-latency mode
     * that replaces them. Below that level the high-performance mode is the strongest one available.
     */
    const val LOW_LATENCY_MIN_SDK = 29

    /**
     * Lock mode for [sdkInt]. On API 29+ the low-latency mode is preferred: the task runs inside a
     * foreground service, which is the exact condition under which the platform honours it, and it
     * avoids the deprecated high-performance mode that modern Android no longer recommends.
     */
    fun modeForSdk(sdkInt: Int): Int =
        if (sdkInt >= LOW_LATENCY_MIN_SDK) WifiLockMode.FULL_LOW_LATENCY else WifiLockMode.FULL_HIGH_PERF

    /** Diagnostic tag reported by `dumpsys wifi`; matches the CPU wake lock so both are easy to find. */
    const val TAG = "com.mobileharness.code:active-coding-task"
}

/**
 * Owns the Wi-Fi lock that is held for as long as one runtime task is executing.
 *
 * Many phones power the Wi-Fi radio down shortly after the screen turns off. That is harmless for a
 * chat message but fatal for a long agent turn: the model stream stalls mid-response and the user
 * comes back to a half-finished task and a connection error. Holding a Wi-Fi lock together with the
 * CPU wake lock keeps the transport alive while the task runs.
 *
 * The lock is deliberately scoped to a *task*, not to the CPU wake-lock refresh: the platform has no
 * timeout on `WifiLock.acquire()`, so it never needs renewing, and re-acquiring it every refresh
 * would drop the radio for a moment each time — exactly the interruption this guard exists to
 * prevent.
 *
 * The Android calls are injected so the whole lifecycle (acquire, release, failure, task cancel,
 * restart) can be unit-tested without a device. Nothing here ever throws: a phone without Wi-Fi, or
 * a platform that refuses the lock, degrades to "no lock" and the task continues unchanged.
 *
 * @param acquireLock requests the platform lock and returns whether it is now held.
 * @param releaseLock releases the platform lock; must tolerate being called on a held lock only.
 */
internal class WifiLockGuard(
    private val acquireLock: () -> Boolean,
    private val releaseLock: () -> Unit,
) {
    /** Outcome of a single acquisition attempt. */
    enum class Result {
        /** The lock is now held and was acquired by this call. */
        ACQUIRED,

        /** A lock was already held; nothing was requested. */
        ALREADY_HELD,

        /** No lock is held: the device has no usable Wi-Fi radio or the platform refused it. */
        UNAVAILABLE,
    }

    /** True while this guard believes a platform lock is held. */
    var isHeld: Boolean = false
        private set

    /**
     * True when this task's attempt was refused. Prevents retrying the platform on every call for
     * the rest of the task; cleared by [release] so the next task gets a fresh attempt.
     */
    var isUnavailable: Boolean = false
        private set

    /** Number of successful platform acquisitions, for diagnostics. */
    var acquisitions: Int = 0
        private set

    /** Number of successful platform releases, for diagnostics. */
    var releases: Int = 0
        private set

    /** Number of refused acquisitions, for diagnostics. */
    var failures: Int = 0
        private set

    /**
     * Requests the lock for a starting (or already running) task. Idempotent: a second call while the
     * lock is held reports [Result.ALREADY_HELD] and does not touch the platform.
     */
    fun acquire(): Result {
        if (isHeld) return Result.ALREADY_HELD
        if (isUnavailable) return Result.UNAVAILABLE
        val acquired = runCatching { acquireLock() }.getOrDefault(false)
        if (!acquired) {
            failures++
            isUnavailable = true
            return Result.UNAVAILABLE
        }
        isHeld = true
        acquisitions++
        return Result.ACQUIRED
    }

    /**
     * Releases the lock if this guard holds it. Safe to call on every terminal path (completed,
     * failed, cancelled, service destroyed) and safe to call more than once: a release that throws
     * still leaves the guard in the released state rather than trapping it as permanently held.
     */
    fun release() {
        if (isHeld) {
            runCatching { releaseLock() }
            isHeld = false
            releases++
        }
        // A refusal belongs to the task that saw it; the next task deserves a fresh attempt.
        isUnavailable = false
    }
}
