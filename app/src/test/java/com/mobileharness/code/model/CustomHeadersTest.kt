package com.mobileharness.code.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules for Claude Code custom HTTP headers.
 *
 * These decide whether a user's text can be handed to the CLI at all. The cases below are the ones
 * that would otherwise become a silent security bug: a value that smuggles a second header, a
 * token that follows a provider to a different host, or headers offered for an agent that never
 * sends them.
 */
class CustomHeadersTest {

    // ── Parsing ────────────────────────────────────────────────────────────────────────────

    @Test
    fun parsesOneHeaderLine() {
        assertEquals(mapOf("X-Org" to "team-1"), parseCustomHeaderLines("X-Org: team-1"))
    }

    @Test
    fun parsesMultipleHeadersPreservingOrder() {
        val parsed = parseCustomHeaderLines("Authorization: Bearer abc\nanthropic-beta: ctx-1")
        assertEquals(listOf("Authorization", "anthropic-beta"), parsed?.keys?.toList())
        assertEquals("Bearer abc", parsed?.get("Authorization"))
        assertEquals("ctx-1", parsed?.get("anthropic-beta"))
    }

    @Test
    fun ignoresBlankLinesAndSurroundingWhitespace() {
        val parsed = parseCustomHeaderLines("\n   X-A :  value with spaces  \n\n")
        assertEquals("value with spaces", parsed?.get("X-A"))
    }

    @Test
    fun blankTextIsNoHeadersRatherThanAnError() {
        assertEquals(emptyMap<String, String>(), parseCustomHeaderLines(""))
        assertEquals(emptyMap<String, String>(), parseCustomHeaderLines("   \n  \n"))
    }

    @Test
    fun windowsLineEndingsDoNotLeakIntoValues() {
        val parsed = parseCustomHeaderLines("X-A: one\r\nX-B: two\r\n")
        assertEquals("one", parsed?.get("X-A"))
        assertEquals("two", parsed?.get("X-B"))
        assertTrue(parsed.orEmpty().values.none { it.contains('\r') || it.contains('\n') })
    }

    @Test
    fun rejectsLineWithoutSeparator() {
        assertNull(parseCustomHeaderLines("X-Org team-1"))
    }

    @Test
    fun rejectsEmptyName() {
        assertNull(parseCustomHeaderLines(": value"))
    }

    @Test
    fun rejectsEmptyValue() {
        assertNull(parseCustomHeaderLines("X-Org:"))
        assertNull(parseCustomHeaderLines("X-Org:    "))
    }

    @Test
    fun rejectsNameWithIllegalCharacters() {
        assertNull(parseCustomHeaderLines("X Org: value"))
        assertNull(parseCustomHeaderLines("X(Org): value"))
        assertNull(parseCustomHeaderLines("X\u00e9: value"))
    }

    @Test
    fun rejectsNonPrintableValueCharacters() {
        assertNull(parseCustomHeaderLines("X-Org: val\u0000ue"))
        assertNull(parseCustomHeaderLines("X-Org: v\u00e4lue"))
        assertNull(parseCustomHeaderLines("X-Org: value\u007f"))
    }

    @Test
    fun rejectsDuplicateNamesCaseInsensitively() {
        assertNull(parseCustomHeaderLines("X-Org: a\nx-org: b"))
    }

    @Test
    fun rejectsHeadersThatRedirectOrReframeTheRequest() {
        assertNull(parseCustomHeaderLines("Host: evil.example"))
        assertNull(parseCustomHeaderLines("host: evil.example"))
        assertNull(parseCustomHeaderLines("Content-Length: 0"))
    }

    @Test
    fun allowsTheHeadersThisFeatureExistsFor() {
        val parsed = parseCustomHeaderLines(
            "Authorization: Bearer token\nx-api-key: sk-1\nanthropic-beta: beta-1\nX-Session-Id: ses_1",
        )
        assertEquals(4, parsed?.size)
    }

    @Test
    fun formatRoundTripsThroughTheParser() {
        val original = mapOf("Authorization" to "Bearer abc", "anthropic-beta" to "ctx-1")
        assertEquals(original, parseCustomHeaderLines(formatCustomHeaderLines(original)))
    }

    // ── Base URL binding ──────────────────────────────────────────────────────────────────

    @Test
    fun normalizesCaseDefaultPortsAndTrailingSlashes() {
        assertEquals("https://api.example.com/v1", normalizeBaseUrl("  https://API.Example.com/v1/  "))
        assertEquals("https://api.example.com/v1", normalizeBaseUrl("https://api.example.com:443/v1"))
        assertEquals("http://localhost:8080/v1", normalizeBaseUrl("http://localhost:8080/v1/"))
        assertEquals("https://api.example.com", normalizeBaseUrl("https://api.example.com/"))
    }

    @Test
    fun keepsPathCaseBecausePathsAreCaseSensitive() {
        assertEquals("https://api.example.com/V1", normalizeBaseUrl("https://api.example.com/V1"))
    }

    @Test
    fun originDropsThePath() {
        assertEquals("https://api.example.com", baseUrlOrigin("https://api.example.com/v1/messages"))
        assertEquals("http://10.0.0.2:8080", baseUrlOrigin("http://10.0.0.2:8080/v1"))
    }

    @Test
    fun headersApplyOnlyToTheExactConfiguredUrl() {
        assertTrue(customHeadersMatchBaseUrl("https://api.example.com/v1", "https://api.example.com/v1/"))
        assertTrue(customHeadersMatchBaseUrl("https://API.example.com:443/v1", "https://api.example.com/v1"))
        assertFalse(customHeadersMatchBaseUrl("https://api.example.com/v1", "https://other.example.com/v1"))
        assertFalse(customHeadersMatchBaseUrl("https://api.example.com/v1", "https://api.example.com/v2"))
        assertFalse(customHeadersMatchBaseUrl("", "https://api.example.com/v1"))
        assertFalse(customHeadersMatchBaseUrl("https://api.example.com/v1", ""))
    }

    // ── Which agents and providers may use them ──────────────────────────────────────────

    @Test
    fun claudeCodeOnDirectAnthropicEndpointsAcceptsHeaders() {
        assertTrue(agentAcceptsCustomHeaders(AgentKind.CLAUDE_CODE, ProviderKind.CUSTOM))
        assertTrue(agentAcceptsCustomHeaders(AgentKind.CLAUDE_CODE, ProviderKind.ANTHROPIC))
        assertTrue(agentAcceptsCustomHeaders(AgentKind.CLAUDE_CODE, ProviderKind.DEEPSEEK))
    }

    @Test
    fun subscriptionLoginHasNoBaseUrlSoNoHeaders() {
        assertFalse(agentAcceptsCustomHeaders(AgentKind.CLAUDE_CODE, ProviderKind.CLAUDE))
    }

    @Test
    fun providersRoutedThroughTheLocalGatewayAreExcluded() {
        assertFalse(agentAcceptsCustomHeaders(AgentKind.CLAUDE_CODE, ProviderKind.LLM_ROUTER))
        assertFalse(agentAcceptsCustomHeaders(AgentKind.CLAUDE_CODE, ProviderKind.OPENCODE_ZEN))
    }

    @Test
    fun otherAgentsNeverAcceptClaudeHeaders() {
        assertFalse(agentAcceptsCustomHeaders(AgentKind.DEEPSEEK_HARNESS, ProviderKind.CUSTOM))
        assertFalse(agentAcceptsCustomHeaders(AgentKind.ANTIGRAVITY, ProviderKind.CUSTOM))
        assertFalse(agentAcceptsCustomHeaders(AgentKind.GOOSE, ProviderKind.CUSTOM))
    }
}
