package com.mobileharness.code.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits until [isAlive] returns false, at most [timeoutMs].
 *
 * Returns true when the probed process finished in time, and false when it timed
 * out (after [onTimeout] released it). Coroutine cancellation is rethrown
 * instead of being reported as a failed probe: a user stopping the setup must
 * never be mistaken for a broken Linux environment, because that would trigger
 * a destructive rootfs rebuild.
 */
internal suspend fun awaitProbeResult(
    timeoutMs: Long,
    isAlive: () -> Boolean,
    onTimeout: () -> Unit,
): Boolean {
    val finished = try {
        withTimeoutOrNull(timeoutMs) {
            while (isAlive()) delay(50)
            true
        }
    } catch (cancellation: CancellationException) {
        onTimeout()
        throw cancellation
    }
    if (finished == true) return true
    onTimeout()
    return false
}

/**
 * Decides whether the Linux rootfs must be rebuilt.
 *
 * A stale `.pocket-rootfs-version` marker is repaired in place when the rest of
 * the layout is intact and [existingShellRuns] proved that the current
 * environment still works. Anything else (broken symlinks, missing bash, an
 * unresponsive shell) keeps the full rebuild path, so a genuinely corrupt
 * environment is never trusted just because its directory still exists.
 */
internal fun rootfsRebuildRequired(
    layoutBroken: Boolean,
    bashExists: Boolean,
    markerMatches: Boolean,
    existingShellRuns: Boolean,
): Boolean = layoutBroken || !bashExists || (!markerMatches && !existingShellRuns)
