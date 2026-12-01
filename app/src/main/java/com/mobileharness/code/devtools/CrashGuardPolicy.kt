package com.mobileharness.code.devtools

import com.mobileharness.code.ui.StartupStage
import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable evidence used to decide whether the next launch should open in recovery mode.
 *
 * The record is intentionally tiny and free of user content: only timestamps and counters. It is
 * persisted in its own `SharedPreferences` file (see [CrashGuard]) so a corrupt application
 * preference file can never disable the guard itself.
 *
 * Two independent failure signals are tracked, because they catch different problems:
 *
 *  * [crashTimes] — real uncaught exceptions, written by [CrashHandler].
 *  * [failedLaunches] — launches that never reached a usable UI *and* never stopped gracefully,
 *    which is what a white screen, a hang or a crash during `MainViewModel` construction look like
 *    when no exception is ever thrown.
 */
data class CrashGuardState(
    val crashTimes: List<Long> = emptyList(),
    val failedLaunches: Int = 0,
    val firstFailedLaunchAt: Long = 0L,
    /** When the current process launch began; `0` once the launch was proven healthy. */
    val pendingLaunchAt: Long = 0L,
    /** Last time the activity reported `onStop` for the pending launch. */
    val lastGracefulStopAt: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put(KEY_VERSION, SCHEMA_VERSION)
        .put(KEY_CRASH_TIMES, JSONArray(crashTimes))
        .put(KEY_FAILED_LAUNCHES, failedLaunches)
        .put(KEY_FIRST_FAILED_AT, firstFailedLaunchAt)
        .put(KEY_PENDING_LAUNCH_AT, pendingLaunchAt)
        .put(KEY_GRACEFUL_STOP_AT, lastGracefulStopAt)

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val KEY_VERSION = "version"
        private const val KEY_CRASH_TIMES = "crashTimes"
        private const val KEY_FAILED_LAUNCHES = "failedLaunches"
        private const val KEY_FIRST_FAILED_AT = "firstFailedLaunchAt"
        private const val KEY_PENDING_LAUNCH_AT = "pendingLaunchAt"
        private const val KEY_GRACEFUL_STOP_AT = "lastGracefulStopAt"

        /**
         * Decodes a stored state. Corrupt or foreign data yields [CrashGuardState] defaults rather
         * than throwing: a broken guard file must degrade to "no evidence of failure", never to a
         * crash on the startup path that the guard exists to protect.
         */
        fun fromJson(raw: String?): CrashGuardState {
            if (raw.isNullOrBlank()) return CrashGuardState()
            return runCatching {
                val json = JSONObject(raw)
                val crashes = json.optJSONArray(KEY_CRASH_TIMES)
                val times = buildList {
                    if (crashes != null) {
                        for (index in 0 until crashes.length()) {
                            val value = crashes.optLong(index, 0L)
                            if (value > 0L) add(value)
                        }
                    }
                }
                CrashGuardState(
                    crashTimes = times,
                    failedLaunches = json.optInt(KEY_FAILED_LAUNCHES, 0).coerceAtLeast(0),
                    firstFailedLaunchAt = json.optLong(KEY_FIRST_FAILED_AT, 0L).coerceAtLeast(0L),
                    pendingLaunchAt = json.optLong(KEY_PENDING_LAUNCH_AT, 0L).coerceAtLeast(0L),
                    lastGracefulStopAt = json.optLong(KEY_GRACEFUL_STOP_AT, 0L).coerceAtLeast(0L),
                )
            }.getOrDefault(CrashGuardState())
        }
    }
}

/**
 * Pure, clock-injected decision logic behind [CrashGuard].
 *
 * Keeping it free of Android types is what makes the crash-loop rules testable on a plain JVM, and
 * it keeps the persistence layer in [CrashGuard] reduced to "load, delegate, save".
 *
 * The rules (mirroring the upstream Mobile Harness v1.0.11 guard):
 *  * [CRASHES_BEFORE_RECOVERY] uncaught exceptions within [CRASH_WINDOW_MILLIS] ⇒ recovery.
 *  * [FAILED_LAUNCHES_BEFORE_RECOVERY] launches that neither became usable nor ended gracefully
 *    within [UNHEALTHY_WINDOW_MILLIS] ⇒ recovery.
 *
 * The second rule was tightened relative to upstream: a launch is only counted as failed when the
 * previous process ended *without* a graceful `onStop`. Upstream counted every launch upfront and
 * only cleared it after a fixed timer, so opening the app and closing it again within that timer
 * could push a perfectly healthy install into the recovery screen. Here a normal open/close is
 * proven healthy by `onStop`, and a real startup failure — where `onStop` never runs — still counts.
 */
object CrashGuardPolicy {
    /** Two crashes closer together than this are a loop, not two unlucky sessions. */
    const val CRASH_WINDOW_MILLIS: Long = 10L * 60_000

    /** Failed-launch evidence older than this is stale and is discarded. */
    const val UNHEALTHY_WINDOW_MILLIS: Long = 30L * 60_000

    const val CRASHES_BEFORE_RECOVERY: Int = 2
    const val FAILED_LAUNCHES_BEFORE_RECOVERY: Int = 3

    /** Bounded so a pathological loop cannot grow the guard record without limit. */
    const val MAX_CRASH_TIMES: Int = 10

    private fun recentCrashCount(state: CrashGuardState, now: Long): Int =
        state.crashTimes.count { now - it < CRASH_WINDOW_MILLIS }

    /**
     * Records the start of a process launch and folds the *previous* launch into the evidence.
     *
     * A previous launch counts as failed only when it neither called [onHealthy] (which clears
     * [CrashGuardState.pendingLaunchAt]) nor reached [onGracefulStop] after it started, and when it
     * is recent enough to belong to the same incident. A launch from days ago — the app was opened,
     * the phone was rebooted, the app was opened again — therefore cannot be mistaken for a loop.
     */
    fun onLaunch(state: CrashGuardState, now: Long): CrashGuardState {
        val previousPending = state.pendingLaunchAt
        var failed = state.failedLaunches
        var firstFailed = state.firstFailedLaunchAt

        // Drop stale evidence first, so a failure that started a new incident is counted from one
        // instead of being added to an unrelated failure from over half an hour ago.
        if (failed > 0 && now - firstFailed > UNHEALTHY_WINDOW_MILLIS) {
            failed = 0
            firstFailed = 0L
        }

        if (previousPending > 0L) {
            val endedGracefully = state.lastGracefulStopAt >= previousPending
            val stillRelevant = now - previousPending <= UNHEALTHY_WINDOW_MILLIS
            if (!endedGracefully && stillRelevant) {
                if (failed == 0) {
                    failed = 1
                    firstFailed = now
                } else {
                    failed += 1
                }
            }
        }

        return state.copy(
            crashTimes = state.crashTimes.filter { now - it < CRASH_WINDOW_MILLIS },
            failedLaunches = failed,
            firstFailedLaunchAt = firstFailed,
            pendingLaunchAt = now,
            lastGracefulStopAt = 0L,
        )
    }

    /** Adds one uncaught exception to the rolling window. */
    fun onCrash(state: CrashGuardState, now: Long): CrashGuardState = state.copy(
        crashTimes = (state.crashTimes + now)
            .filter { now - it < CRASH_WINDOW_MILLIS }
            .sorted()
            .takeLast(MAX_CRASH_TIMES),
    )

    /**
     * Records that this launch really became usable, which proves the *launch* worked: the
     * failed-launch counter and the pending marker are cleared so the next cold start is judged on
     * its own merits.
     *
     * Crash timestamps are **not** cleared here. Upstream cleared them, which meant an app that
     * crashed twice within ten minutes — once, then again right after a successful restart — could
     * never be reported, because the successful launch erased the evidence in between. Keeping the
     * timestamps makes the stated rule ("two crashes within ten minutes is a loop") true regardless
     * of a good start in the middle, and stale timestamps still age out of the window on their own.
     */
    fun onHealthy(state: CrashGuardState, now: Long): CrashGuardState = state.copy(
        crashTimes = state.crashTimes.filter { now - it < CRASH_WINDOW_MILLIS },
        failedLaunches = 0,
        firstFailedLaunchAt = 0L,
        pendingLaunchAt = 0L,
        lastGracefulStopAt = 0L,
    )

    /** A launch that reached `onStop` finished on its own terms, so it is not a failed launch. */
    fun onGracefulStop(state: CrashGuardState, now: Long): CrashGuardState =
        if (state.pendingLaunchAt > 0L) state.copy(lastGracefulStopAt = now) else state

    fun shouldShowRecovery(state: CrashGuardState, now: Long): Boolean =
        recentCrashCount(state, now) >= CRASHES_BEFORE_RECOVERY ||
            state.failedLaunches >= FAILED_LAUNCHES_BEFORE_RECOVERY

    /**
     * Startup stages in which the app is genuinely on screen. `CHECKING`, `INSTALLING`,
     * `INITIALIZING` and `MODEL_SETUP` are transitional, and an exception thrown while reaching them
     * must not be masked by an early "healthy" signal. `ERROR` counts as usable: the app did start
     * and is showing its own diagnostics, which is a state the user can act on.
     */
    fun isUsableStage(stage: StartupStage): Boolean = when (stage) {
        StartupStage.READY, StartupStage.SETUP_REQUIRED, StartupStage.ERROR -> true
        StartupStage.CHECKING, StartupStage.INSTALLING, StartupStage.INITIALIZING,
        StartupStage.MODEL_SETUP -> false
    }
}
