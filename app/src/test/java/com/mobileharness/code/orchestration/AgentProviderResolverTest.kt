package com.mobileharness.code.orchestration

import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

/**
 * F1-7: every orchestrated agent is resolved against its OWN stored provider profile.
 *
 * The loader here stands in for `AppPreferences.loadProvider(vault, agent)`, which reads the
 * per-agent prefix and falls back to the shared profile when that agent was never configured.
 */
class AgentProviderResolverTest {

    private val claude = ProviderProfile(kind = ProviderKind.ANTHROPIC, model = "claude-sonnet-4-6", providerId = "ANTHROPIC")
    private val deepseek = ProviderProfile(kind = ProviderKind.DEEPSEEK, model = "deepseek-v4-pro", providerId = "DEEPSEEK")
    private val goose = ProviderProfile(kind = ProviderKind.LLM_ROUTER, model = "qwen3-coder", providerId = "LLM_ROUTER")
    private val shared = ProviderProfile(kind = ProviderKind.KIMI, model = "kimi-k2.6", providerId = "KIMI")

    private val perAgent = mapOf(
        AgentKind.CLAUDE_CODE to claude,
        AgentKind.DEEPSEEK_HARNESS to deepseek,
        AgentKind.GOOSE to goose,
    )

    private fun loader(kind: AgentKind): ProviderProfile = perAgent[kind] ?: shared

    @Test
    fun eachAgentGetsItsOwnProfile() {
        assertEquals(claude, AgentProviderResolver.resolve(AgentIds.CLAUDE_CODE, ::loader, shared))
        assertEquals(deepseek, AgentProviderResolver.resolve(AgentIds.DEEPSEEK_HARNESS, ::loader, shared))
        assertEquals(goose, AgentProviderResolver.resolve(AgentIds.GOOSE, ::loader, shared))
    }

    @Test
    fun profilesAreNotSharedBetweenAgents() {
        val resolved = listOf(AgentIds.CLAUDE_CODE, AgentIds.DEEPSEEK_HARNESS, AgentIds.GOOSE)
            .map { AgentProviderResolver.resolve(it, ::loader, shared) }

        assertEquals(3, resolved.map { it.model }.distinct().size)
        assertEquals(3, resolved.map { it.providerId }.distinct().size)
        assertNotSame(resolved[0], resolved[1])
    }

    /**
     * The failure mode this fix removes: the orchestrator used ONE chat-selected profile for every
     * agent. Resolving per agent must return something different for each of them.
     */
    @Test
    fun resolutionDiffersFromTheSingleSharedChatProfile() {
        val orchestratorAgents = listOf(AgentIds.CLAUDE_CODE, AgentIds.DEEPSEEK_HARNESS, AgentIds.GOOSE)
        orchestratorAgents.forEach { agentId ->
            val resolved = AgentProviderResolver.resolve(agentId, ::loader, shared)
            assertNotSame("$agentId must not inherit the shared chat profile", shared, resolved)
        }
    }

    @Test
    fun unknownAgentFallsBackToTheSharedProfile() {
        assertEquals(shared, AgentProviderResolver.resolve("not-an-agent", ::loader, shared))
        assertEquals(null, AgentProviderResolver.agentKindFor("not-an-agent"))
    }

    @Test
    fun agentKindMappingMatchesStableIds() {
        AgentKind.entries.forEach { kind ->
            assertEquals(kind, AgentProviderResolver.agentKindFor(kind.stableId))
        }
        // The orchestrator's agent ids and the app's AgentKind stable ids are the same vocabulary.
        assertEquals(AgentKind.CLAUDE_CODE, AgentProviderResolver.agentKindFor(AgentIds.CLAUDE_CODE))
        assertEquals(AgentKind.DEEPSEEK_HARNESS, AgentProviderResolver.agentKindFor(AgentIds.DEEPSEEK_HARNESS))
        assertEquals(AgentKind.GOOSE, AgentProviderResolver.agentKindFor(AgentIds.GOOSE))
        assertEquals(AgentKind.ANTIGRAVITY, AgentProviderResolver.agentKindFor(AgentIds.ANTIGRAVITY))
    }

    /** A provider profile carries only a key reference, never a secret. */
    @Test
    fun resolvedProfileCarriesNoSecret() {
        val resolved = AgentProviderResolver.resolve(AgentIds.CLAUDE_CODE, ::loader, shared)
        assertEquals("ANTHROPIC", resolved.providerId)
        // There is no field capable of holding the key material itself.
        assertEquals(
            setOf("kind", "baseUrl", "model", "hasSecret", "providerId", "dshApi", "openRouterProviderOrder", "openRouterAllowFallbacks"),
            ProviderProfile::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") }.toSet(),
        )
    }
}
