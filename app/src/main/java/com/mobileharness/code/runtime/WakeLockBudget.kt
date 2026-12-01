package com.mobileharness.code.runtime

/**
 * Pure accounting for how long a single background task may keep the CPU awake.
 *
 * The service used to re-acquire the same 90-minute `PARTIAL_WAKE_LOCK` forever, so an unattended
 * agent session or Gradle build could hold all eight cores busy for hours — the fastest known route
 * to thermal shutdown on a phone. This class makes the budget explicit and keeps it free of Android
 * APIs so the arithmetic (and therefore the guarantee) can be unit-tested.
 *
 * The budget never forces the task to stop: when it is spent the caller releases the lock, lets the
 * CPU doze and tells the user, while the task keeps running under Android's own throttling.
 *
 * @param maxTaskMs total wall-clock time one task may hold the CPU awake.
 * @param maxHoldMs longest single acquisition; Android drops a wake lock after its timeout.
 * @param minRefreshMs floor for the refresh delay so a nearly spent budget cannot spin a handler.
 */
internal class WakeLockBudget(
    private val maxTaskMs: Long = DEFAULT_MAX_TASK_MS,
    private val maxHoldMs: Long = DEFAULT_MAX_HOLD_MS,
    private val minRefreshMs: Long = DEFAULT_MIN_REFRESH_MS,
) {
    init {
        require(maxTaskMs > 0L) { "maxTaskMs must be positive" }
        require(maxHoldMs > 0L) { "maxHoldMs must be positive" }
        require(minRefreshMs > 0L) { "minRefreshMs must be positive" }
    }

    /** Total time already held awake by this task, never more than [maxTaskMs]. */
    var totalHeldMs: Long = 0L
        private set

    /** True once no further wakefulness may be requested for this task. */
    val isExhausted: Boolean get() = totalHeldMs >= maxTaskMs

    /**
     * How long the next acquisition should last, clamped to whatever is left of the task budget.
     * Returns 0 when nothing may be acquired, which the caller must treat as "release and stop".
     */
    fun nextHoldMs(): Long {
        val remaining = maxTaskMs - totalHeldMs
        return if (remaining <= 0L) 0L else minOf(maxHoldMs, remaining)
    }

    /** Records time actually held. Negative or overflowing values are clamped, never distrusted. */
    fun recordHeld(heldMs: Long) {
        if (heldMs <= 0L) return
        totalHeldMs = (totalHeldMs + heldMs).coerceAtMost(maxTaskMs)
    }

    /** Delay before refreshing a hold, so the lock is renewed well before Android drops it. */
    fun refreshDelayMs(holdMs: Long): Long = (holdMs / 2).coerceAtLeast(minRefreshMs)

    /** Marks the whole budget as spent, e.g. after a failed acquisition. */
    fun spendAll() {
        totalHeldMs = maxTaskMs
    }

    /** Starts a fresh task: previous accounting is discarded. */
    fun reset() {
        totalHeldMs = 0L
    }

    companion object {
        /** Three hours is generous for an on-device build and still bounded. */
        const val DEFAULT_MAX_TASK_MS = 180L * 60L * 1_000L

        /** One hold of the PARTIAL_WAKE_LOCK; refreshed at half of this while a task is active. */
        const val DEFAULT_MAX_HOLD_MS = 90L * 60L * 1_000L

        /** Floor for the refresh delay, so a tiny remaining budget cannot spin the handler. */
        const val DEFAULT_MIN_REFRESH_MS = 60L * 1_000L
    }
}
