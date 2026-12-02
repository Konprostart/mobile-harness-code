package com.mobileharness.code.runtime

import com.mobileharness.code.model.DeepSeekProvider
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The launch policy is what decides whether Claude Code can reach DeepSeek and Anthropic at all, so
 * every rule is pinned here rather than only exercised through the Android bridge.
 */
class ClaudeCodeLaunchPolicyTest {
    private val deepSeek = ProviderProfile(ProviderKind.DEEPSEEK)
    private val anthropic = ProviderProfile(ProviderKind.ANTHROPIC)

    @Test
    fun deepSeekIsRecognisedByKind() {
        assertTrue(ClaudeCodeLaunchPolicy.isDeepSeek(deepSeek))
    }

    @Test
    fun aCustomEndpointPointingAtDeepSeekIsAlsoDeepSeek() {
        val custom = ProviderProfile(ProviderKind.CUSTOM, "https://api.deepseek.com/anthropic", "deepseek-flash")
        assertTrue(ClaudeCodeLaunchPolicy.isDeepSeek(custom))
    }

    @Test
    fun otherProvidersAreNotTreatedAsDeepSeek() {
        assertFalse(ClaudeCodeLaunchPolicy.isDeepSeek(anthropic))
        assertFalse(ClaudeCodeLaunchPolicy.isDeepSeek(ProviderProfile(ProviderKind.KIMI)))
        assertFalse(ClaudeCodeLaunchPolicy.isDeepSeek(ProviderProfile(ProviderKind.LLM_ROUTER)))
        assertFalse(ClaudeCodeLaunchPolicy.isDeepSeek(ProviderProfile(ProviderKind.OPENCODE_GO)))
        // A Custom endpoint on another host keeps its previous behaviour.
        assertFalse(
            ClaudeCodeLaunchPolicy.isDeepSeek(
                ProviderProfile(ProviderKind.CUSTOM, "https://gateway.example/anthropic", "model-a"),
            ),
        )
    }

    @Test
    fun contextSuffixIsAddedExactlyOnce() {
        assertEquals("deepseek-flash[1m]", ClaudeCodeLaunchPolicy.withContextSuffix("deepseek-flash"))
        assertEquals("deepseek-flash[1m]", ClaudeCodeLaunchPolicy.withContextSuffix("deepseek-flash[1m]"))
        assertEquals("", ClaudeCodeLaunchPolicy.withContextSuffix(""))
        assertEquals("", ClaudeCodeLaunchPolicy.withContextSuffix("   "))
    }

    @Test
    fun contextSuffixIsStrippedForAppSideCalls() {
        assertEquals("deepseek-flash", ClaudeCodeLaunchPolicy.withoutContextSuffix("deepseek-flash[1m]"))
        assertEquals("deepseek-flash", ClaudeCodeLaunchPolicy.withoutContextSuffix("deepseek-flash"))
        assertEquals("deepseek-v4-pro", ClaudeCodeLaunchPolicy.withoutContextSuffix("deepseek-v4-pro[1m]"))
        assertEquals("", ClaudeCodeLaunchPolicy.withoutContextSuffix(""))
    }

    @Test
    fun suffixRoundTrips() {
        for (model in listOf("deepseek-flash", "deepseek-v4-pro", "custom/model")) {
            assertEquals(model, ClaudeCodeLaunchPolicy.withoutContextSuffix(ClaudeCodeLaunchPolicy.withContextSuffix(model)))
        }
    }

    @Test
    fun onlyDeepSeekGetsTheOneMillionMarker() {
        assertEquals("deepseek-flash[1m]", ClaudeCodeLaunchPolicy.cliModel(deepSeek, "deepseek-flash"))
        assertEquals("claude-sonnet-4-6", ClaudeCodeLaunchPolicy.cliModel(anthropic, "claude-sonnet-4-6"))
        assertEquals("kimi-k2.6", ClaudeCodeLaunchPolicy.cliModel(ProviderProfile(ProviderKind.KIMI), "kimi-k2.6"))
    }

    @Test
    fun backgroundAliasStaysOnThePlainId() {
        // The documented DeepSeek recipe marks only the main/opus/sonnet aliases.
        assertEquals("deepseek-flash", ClaudeCodeLaunchPolicy.backgroundModel(deepSeek, "deepseek-flash[1m]"))
        assertEquals("deepseek-flash", ClaudeCodeLaunchPolicy.backgroundModel(deepSeek, "deepseek-flash"))
        assertEquals("claude-sonnet-4-6", ClaudeCodeLaunchPolicy.backgroundModel(anthropic, "claude-sonnet-4-6"))
    }

    @Test
    fun effortFallsBackToTheDocumentedDefault() {
        assertEquals("max", ClaudeCodeLaunchPolicy.effortLevel("max"))
        assertEquals("low", ClaudeCodeLaunchPolicy.effortLevel("LOW"))
        assertEquals(DeepSeekProvider.DEFAULT_EFFORT, ClaudeCodeLaunchPolicy.effortLevel(""))
        assertEquals(DeepSeekProvider.DEFAULT_EFFORT, ClaudeCodeLaunchPolicy.effortLevel(null))
        // "medium" is not a DeepSeek level; it must not leak through as an unsupported value.
        assertEquals(DeepSeekProvider.DEFAULT_EFFORT, ClaudeCodeLaunchPolicy.effortLevel("medium"))
    }

    @Test
    fun gatewayDiscoveryIsSkippedForDirectAnthropic() {
        assertFalse(ClaudeCodeLaunchPolicy.gatewayModelDiscoveryEnabled(anthropic, usesLocalGateway = false))
    }

    @Test
    fun gatewayDiscoveryIsSkippedForTheLoopbackFormatGateway() {
        val nvidia = ProviderProfile(ProviderKind.NVIDIA_NIM)
        assertFalse(ClaudeCodeLaunchPolicy.gatewayModelDiscoveryEnabled(nvidia, usesLocalGateway = true))
    }

    @Test
    fun gatewayDiscoveryIsKeptForRealRemoteGateways() {
        assertTrue(ClaudeCodeLaunchPolicy.gatewayModelDiscoveryEnabled(deepSeek, usesLocalGateway = false))
        assertTrue(ClaudeCodeLaunchPolicy.gatewayModelDiscoveryEnabled(ProviderProfile(ProviderKind.KIMI), usesLocalGateway = false))
    }

    @Test
    fun gatewayDiscoveryNeedsABaseUrl() {
        assertFalse(
            ClaudeCodeLaunchPolicy.gatewayModelDiscoveryEnabled(
                ProviderProfile(ProviderKind.CUSTOM, "", "model-a"),
                usesLocalGateway = false,
            ),
        )
    }

    @Test
    fun noStallWhileOutputKeepsFlowing() {
        val start = 1_000L
        assertFalse(ClaudeCodeLaunchPolicy.hasStalled(start, start + 1))
        assertFalse(ClaudeCodeLaunchPolicy.hasStalled(start, start + ClaudeCodeLaunchPolicy.STALL_TIMEOUT_MS - 1))
    }

    @Test
    fun aCompletelySilentProcessIsDeclaredStalled() {
        val start = 5_000L
        assertTrue(ClaudeCodeLaunchPolicy.hasStalled(start, start + ClaudeCodeLaunchPolicy.STALL_TIMEOUT_MS))
        assertTrue(ClaudeCodeLaunchPolicy.hasStalled(start, start + ClaudeCodeLaunchPolicy.STALL_TIMEOUT_MS + 60_000))
    }

    @Test
    fun aDisabledTimeoutNeverStalls() {
        assertFalse(ClaudeCodeLaunchPolicy.hasStalled(0, 10_000_000, timeoutMillis = 0))
        assertFalse(ClaudeCodeLaunchPolicy.hasStalled(0, 10_000_000, timeoutMillis = -1))
    }

    @Test
    fun aClockThatGoesBackwardsDoesNotStall() {
        assertFalse(ClaudeCodeLaunchPolicy.hasStalled(10_000, 5_000))
    }

    @Test
    fun theWatchdogWindowIsLongEnoughForASlowStreamingTurn() {
        // Claude Code's own stream watchdogs fire at 180-300 s; ours must be strictly longer so a
        // healthy-but-slow turn is never the thing that ends the session.
        assertTrue(ClaudeCodeLaunchPolicy.STALL_TIMEOUT_MS > 300_000L)
    }

    @Test
    fun stallMessageNamesTheModelAndTheWait() {
        val message = ClaudeCodeLaunchPolicy.stallMessage("deepseek-flash[1m]")
        assertTrue(message.contains("deepseek-flash[1m]"))
        assertTrue(message.contains("15 minutes"))
        assertFalse(message.contains("API key"))
    }

    @Test
    fun exitMessagePrefersTheClisOwnDiagnostic() {
        assertEquals("Invalid API key", ClaudeCodeLaunchPolicy.exitMessage(1, "Invalid API key"))
        val blank = ClaudeCodeLaunchPolicy.exitMessage(2, "")
        assertTrue(blank.contains("exit code 2"))
    }

    @Test
    fun autoCompactWindowMatchesTheOfficialRecipe() {
        assertEquals(786_432, ClaudeCodeLaunchPolicy.DEEPSEEK_AUTO_COMPACT_WINDOW)
    }
}
