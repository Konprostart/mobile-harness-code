package com.mobileharness.code.orchestration

import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.ProviderProfile

/**
 * Resolves the provider profile for one orchestrator agent.
 *
 * Each CLI agent stores its own provider/model/API-key reference through the existing
 * `AppPreferences.saveProvider(profile, agent)` / `loadProvider(vault, agent)` pair, which is what
 * the chat UI already uses when switching agents. The orchestrator previously ignored all of that
 * and launched *every* agent with the single chat-selected profile, which could hand one agent's
 * model and key reference to another.
 *
 * This helper is the pure part of the fix: it maps an orchestrator agent id to its [AgentKind] and
 * delegates resolution to the caller-supplied loader (the Android layer passes
 * `preferences.loadProvider(vault, kind)`). A `ProviderProfile` never carries the secret itself —
 * only `providerId`/`hasSecret` — so nothing here can leak a key; the bridge resolves the actual
 * token for its own profile at launch time.
 *
 * An unknown agent id falls back to the caller's default profile, preserving the previous
 * behaviour for ids this app does not model.
 */
object AgentProviderResolver {
    fun agentKindFor(agentId: String): AgentKind? =
        AgentKind.entries.firstOrNull { it.stableId == agentId }

    fun resolve(
        agentId: String,
        load: (AgentKind) -> ProviderProfile,
        fallback: ProviderProfile,
    ): ProviderProfile {
        val kind = agentKindFor(agentId) ?: return fallback
        return load(kind)
    }
}
