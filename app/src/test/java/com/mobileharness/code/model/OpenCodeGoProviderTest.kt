package com.mobileharness.code.model

import com.mobileharness.code.network.buildAuthHeaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenCode Go contract tests.
 *
 * Go is a separate product from Zen — different endpoint, different subscription, different keys —
 * and it refuses inference calls that lack its `x-opencode-session` header. These tests pin the
 * endpoint match, the id format, the headers and the provider wiring so none of that can silently
 * regress, and they pin that Zen is left untouched next to it.
 */
class OpenCodeGoProviderTest {

    // ── Endpoint ────────────────────────────────────────────────────────────────────────

    @Test
    fun goEndpointIsRecognised() {
        assertTrue(isOpenCodeGoEndpoint(OPENCODE_GO_BASE_URL))
        assertTrue(isOpenCodeGoEndpoint("https://opencode.ai/inference/go/anthropic/"))
    }

    @Test
    fun zenIsNotMistakenForGo() {
        // Zen shares the host but not the path, so a host-only match would send Go headers to it.
        assertFalse(isOpenCodeGoEndpoint(ProviderKind.OPENCODE_ZEN.defaultBaseUrl))
        assertFalse(isOpenCodeGoEndpoint("https://opencode.ai/zen/v1"))
    }

    @Test
    fun unrelatedEndpointsAreNotGo() {
        assertFalse(isOpenCodeGoEndpoint(""))
        assertFalse(isOpenCodeGoEndpoint("https://api.anthropic.com"))
        assertFalse(isOpenCodeGoEndpoint("https://opencode.ai"))
        // A plain-http lookalike must not qualify either.
        assertFalse(isOpenCodeGoEndpoint("http://opencode.ai/inference/go/anthropic"))
    }

    @Test
    fun endpointMatchIgnoresCase() {
        assertTrue(isOpenCodeGoEndpoint("HTTPS://OpenCode.AI/inference/go/anthropic"))
        assertTrue(isOpenCodeGoEndpoint("  https://opencode.ai/inference/go/anthropic  "))
    }

    // ── Session id ─────────────────────────────────────────────────────────────────────

    @Test
    fun sessionIdUsesTheOpencodePrefix() {
        assertTrue(openCodeGoSessionId("proj_123").startsWith("ses_"))
    }

    @Test
    fun sessionIdKeepsOnlyAlphanumerics() {
        // Go accepts alphanumerics after the prefix; separators from a project id must not leak.
        assertEquals("ses_proj123abc", openCodeGoSessionId("proj_123-abc"))
        assertEquals("ses_proj123abc", openCodeGoSessionId("proj 123.abc"))
    }

    @Test
    fun sessionIdIsStableForTheSameProject() {
        // Stability is the whole point: Go routes by this id and keeps its prompt cache warm.
        assertEquals(openCodeGoSessionId("project-42"), openCodeGoSessionId("project-42"))
        assertNotEquals(openCodeGoSessionId("project-42"), openCodeGoSessionId("project-43"))
    }

    @Test
    fun sessionIdIsBoundedAndNeverEmpty() {
        val long = openCodeGoSessionId("p".repeat(500))
        assertTrue(long.length <= 48 + "ses_".length)
        // An empty seed still yields a usable id instead of a blank header value.
        assertEquals("ses_mobileharness", openCodeGoSessionId(""))
        assertEquals("ses_mobileharness", openCodeGoSessionId("___---"))
    }

    // ── Headers ────────────────────────────────────────────────────────────────────────

    @Test
    fun goRequestsCarryTheSessionHeader() {
        val headers = openCodeGoHeaders(OPENCODE_GO_BASE_URL, "project-42")
        assertEquals(openCodeGoSessionId("project-42"), headers[OPENCODE_GO_SESSION_HEADER])
    }

    @Test
    fun goRequestsIdentifyTheClient() {
        val headers = openCodeGoHeaders(OPENCODE_GO_BASE_URL, "p", userAgent = "MobileHarness/1.2.3")
        assertEquals("MobileHarness/1.2.3", headers["User-Agent"])
    }

    @Test
    fun nonGoEndpointsReceiveNoGoHeaders() {
        assertTrue(openCodeGoHeaders("https://api.anthropic.com", "p").isEmpty())
        assertTrue(openCodeGoHeaders(ProviderKind.OPENCODE_ZEN.defaultBaseUrl, "p").isEmpty())
    }

    @Test
    fun agentHeadersAreGoOnly() {
        val go = openCodeGoAgentHeaders(ProviderKind.OPENCODE_GO, "project-42")
        assertEquals(openCodeGoSessionId("project-42"), go[OPENCODE_GO_SESSION_HEADER])

        // No other provider may receive a header it never asked for.
        for (kind in ProviderKind.entries.filterNot { it == ProviderKind.OPENCODE_GO }) {
            assertTrue("${kind.name} must not get Go headers", openCodeGoAgentHeaders(kind, "p").isEmpty())
        }
    }

    // ── Provider kind ──────────────────────────────────────────────────────────────────

    @Test
    fun goIsAnAnthropicGatewayAtTheDocumentedEndpoint() {
        val kind = ProviderKind.OPENCODE_GO
        assertEquals(ProviderProtocol.ANTHROPIC_GATEWAY, kind.protocol)
        assertEquals(OPENCODE_GO_BASE_URL, kind.defaultBaseUrl)
        assertEquals("https://opencode.ai/inference/go/anthropic", kind.defaultBaseUrl)
    }

    @Test
    fun goDefaultsToDeepSeekV41Flash() {
        assertEquals("deepseek-v4.1-flash", ProviderKind.OPENCODE_GO.defaultModel)
    }

    @Test
    fun goEndpointCannotBeRedirectedByAStoredProfile() {
        val kind = ProviderKind.OPENCODE_GO
        assertTrue("Go must pin its endpoint", kind.fixedBaseUrl)
        assertTrue("Go must keep its wire protocol", kind.fixedProtocol)
        val drifted = ProviderProfile(kind, baseUrl = "https://evil.example/")
        assertEquals(OPENCODE_GO_BASE_URL, drifted.resolvedBaseUrl)
    }

    @Test
    fun goUsesAnthropicMessagesOverDsh() {
        assertEquals("anthropic-messages", defaultDshApiForProvider(ProviderKind.OPENCODE_GO))
        assertEquals(
            ProviderProtocol.ANTHROPIC_GATEWAY,
            providerProtocolForAgent(ProviderProfile(ProviderKind.OPENCODE_GO), AgentKind.DEEPSEEK_HARNESS),
        )
    }

    // ── Where Go is offered ────────────────────────────────────────────────────────────

    @Test
    fun goIsOfferedToDeepSeekHarnessAndClaudeCode() {
        assertTrue(ProviderKind.OPENCODE_GO in DEEPSEEK_HARNESS_PROVIDERS)
        assertTrue(ProviderKind.OPENCODE_GO in providersForAgent(AgentKind.DEEPSEEK_HARNESS))
        assertTrue(ProviderKind.OPENCODE_GO in providersForAgent(AgentKind.CLAUDE_CODE))
    }

    @Test
    fun goIsNotOfferedWhereItsSessionHeaderCannotBeSent() {
        // Antigravity uses a Google account, and Goose has no channel for custom HTTP headers —
        // offering Go there would produce a provider that always fails.
        assertFalse(ProviderKind.OPENCODE_GO in providersForAgent(AgentKind.ANTIGRAVITY))
        assertFalse(ProviderKind.OPENCODE_GO in GOOSE_PROVIDERS)
        assertFalse(ProviderKind.OPENCODE_GO in providersForAgent(AgentKind.GOOSE))
    }

    // ── Authentication ────────────────────────────────────────────────────────────────

    @Test
    fun goAuthenticatesWithABearerTokenAndAnthropicStyleKey() {
        // The task allows either `oc_sk_…` in x-api-key or a Bearer token, so both travel.
        val headers = buildAuthHeaders(ProviderProtocol.ANTHROPIC_GATEWAY, "oc_sk_abc123").toMap()
        assertEquals("Bearer oc_sk_abc123", headers["Authorization"])
        assertEquals("oc_sk_abc123", headers["x-api-key"])
        assertEquals("2023-06-01", headers["anthropic-version"])
    }

    // ── Zen is untouched ──────────────────────────────────────────────────────────────

    @Test
    fun zenKeepsItsOwnConfiguration() {
        val zen = ProviderKind.OPENCODE_ZEN
        assertEquals("OpenCode Zen", zen.title)
        assertEquals("https://opencode.ai/zen/v1", zen.defaultBaseUrl)
        assertEquals("deepseek-v4-flash", zen.defaultModel)
        assertEquals(ProviderProtocol.OPENAI_RESPONSES, zen.protocol)
        assertTrue(zen.fixedBaseUrl)
        assertTrue(zen.fixedProtocol)
    }

    @Test
    fun zenAndGoAreDistinctKinds() {
        assertNotEquals(ProviderKind.OPENCODE_ZEN, ProviderKind.OPENCODE_GO)
        assertNotEquals(ProviderKind.OPENCODE_ZEN.defaultBaseUrl, ProviderKind.OPENCODE_GO.defaultBaseUrl)
        // A Zen profile must not produce Go headers and vice versa.
        assertTrue(openCodeGoAgentHeaders(ProviderKind.OPENCODE_ZEN, "p").isEmpty())
        assertTrue(openCodeGoAgentHeaders(ProviderKind.OPENCODE_GO, "p").isNotEmpty())
    }

    @Test
    fun goProfilesKeepTheirOwnKeyAndModelSlots() {
        // Distinct key ids keep a Go key from overwriting the Zen key in the vault.
        val go = ProviderProfile(ProviderKind.OPENCODE_GO)
        val zen = ProviderProfile(ProviderKind.OPENCODE_ZEN)
        assertNotEquals(zen.keyId, go.keyId)
        assertEquals("OPENCODE_GO", go.keyId)
        assertEquals("deepseek-v4.1-flash", go.model)
    }
}
