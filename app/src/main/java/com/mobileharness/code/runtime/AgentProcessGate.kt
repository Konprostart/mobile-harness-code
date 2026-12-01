package com.mobileharness.code.runtime

import android.content.Context

/**
 * Process-wide cap on how many heavy guest processes (PRoot agent sessions) may run at once.
 *
 * Every agent bridge runs a full Linux guest: PRoot plus a Node/Python CLI plus whatever the agent
 * spawns. On a phone with ~7.6 GB of physical RAM, three concurrent sessions already exceed what
 * Android can keep resident, so the low-memory killer starts evicting the launcher and the terminal
 * itself. Two is the largest number that still leaves room for a Gradle build inside one session.
 *
 * This is intentionally *cooperative*: it does not signal or kill anything. A session that cannot
 * acquire a slot is refused before its process is created, and the slot is released on every exit
 * path of the bridge that holds it.
 */
class AgentProcessLimiter(val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT) {
    init {
        require(maxConcurrent > 0) { "maxConcurrent must be positive" }
    }

    private val owners = LinkedHashSet<String>()

    /** Reserves a slot for [owner]. Re-acquiring for the same owner is idempotent and always true. */
    @Synchronized
    fun tryAcquire(owner: String): Boolean {
        if (owner.isBlank()) return false
        if (owner in owners) return true
        if (owners.size >= maxConcurrent) return false
        owners += owner
        return true
    }

    /** Frees [owner]'s slot. Returns whether a slot was actually held; safe to call repeatedly. */
    @Synchronized
    fun release(owner: String): Boolean = owners.remove(owner)

    @Synchronized
    fun activeCount(): Int = owners.size

    @Synchronized
    fun isAtCapacity(): Boolean = owners.size >= maxConcurrent

    @Synchronized
    fun activeOwners(): List<String> = owners.toList()

    /** Drops every reservation. Only used by tests and by full app-data resets. */
    @Synchronized
    fun clear() {
        owners.clear()
    }

    companion object {
        /** Two concurrent guest sessions: one interactive agent plus one build. */
        const val DEFAULT_MAX_CONCURRENT = 2
    }
}

/**
 * The single app-wide limiter. Agent bridges acquire a slot keyed by their session id so a retry or
 * a duplicate start cannot consume two slots, and release it when the session reaches any terminal
 * state.
 */
object AgentProcessGate {
    const val MAX_CONCURRENT = AgentProcessLimiter.DEFAULT_MAX_CONCURRENT

    private val limiter = AgentProcessLimiter(MAX_CONCURRENT)

    fun tryAcquire(owner: String): Boolean = limiter.tryAcquire(owner)

    fun release(owner: String): Boolean = limiter.release(owner)

    fun activeCount(): Int = limiter.activeCount()

    fun isAtCapacity(): Boolean = limiter.isAtCapacity()

    fun activeOwners(): List<String> = limiter.activeOwners()

    /** Message shown when a new session cannot start because the cap is already reached. */
    fun capacityMessage(): String =
        "Another agent session is already running. Mobile Harness Code allows at most " +
            "$MAX_CONCURRENT heavy sessions at once so Android does not run out of memory. " +
            "Wait for the running session to finish, or stop it first."
}

/**
 * The single admission point every agent bridge uses before it creates a guest process.
 *
 * It answers two questions that must be asked together: is there room for another session, and is
 * the phone cool enough / awake enough to take one. A refusal message is returned instead of an
 * exception so a bridge can report it through its normal failure path and offer a retry.
 */
object RuntimeAdmission {
    data class Result(
        val allowed: Boolean,
        /** Set when [allowed] is false: why the session was refused. */
        val refusal: String? = null,
        /** Set when [allowed] is true but the phone is under strain: warn the user. */
        val warning: String? = null,
    )

    const val DEFAULT_REFUSAL =
        "The phone is too hot, low on battery, or low on memory to start another heavy task."

    /**
     * Reserves the global process slot for [sessionId] and inspects the device. On refusal no slot
     * is held; on success the caller owns the slot and must call [release] on every exit path.
     */
    fun check(context: Context, sessionId: String): Result {
        if (!AgentProcessGate.tryAcquire(sessionId)) {
            return Result(allowed = false, refusal = AgentProcessGate.capacityMessage())
        }
        val verdict = runCatching { DeviceLoadGuard.inspect(context) }.getOrNull()
        if (verdict != null && verdict.isBlocked) {
            AgentProcessGate.release(sessionId)
            return Result(allowed = false, refusal = verdict.reason ?: DEFAULT_REFUSAL)
        }
        return Result(
            allowed = true,
            warning = verdict?.takeIf { it.isWarning }?.reason,
        )
    }

    /** Frees the slot held for [sessionId]; safe to call when no slot was held. */
    fun release(sessionId: String) {
        AgentProcessGate.release(sessionId)
    }
}
