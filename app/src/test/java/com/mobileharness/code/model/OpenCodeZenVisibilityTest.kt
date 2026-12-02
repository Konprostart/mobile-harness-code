package com.mobileharness.code.model

import com.mobileharness.code.runtime.DshRouteMapper
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Regression guards for OpenCode Zen.
 *
 * Zen and OpenCode Go are different products — independent subscriptions, endpoints, model ids and
 * API keys — so each must stay individually selectable. Zen was previously removed from every
 * picker by a single `providersForAgent` filter while its route, models and saved keys stayed
 * intact, which left users unable to reach a provider they had already configured. These tests
 * pin both halves of the contract: Zen is offered wherever it can work, and nothing about Go is
 * allowed to absorb it.
 */
class OpenCodeZenVisibilityTest {

    private fun projectFile(relative: String): File? =
        listOf(File("."), File(".."), File("../.."))
            .map { File(it, relative) }
            .firstOrNull { it.isFile }

    private fun source(relative: String): String? = projectFile(relative)?.readText()

    private fun main(relative: String) = source("app/src/main/java/com/mobileharness/code/$relative")

    private fun slice(text: String, from: String, to: String): String {
        val start = text.indexOf(from)
        if (start < 0) return ""
        val end = text.indexOf(to, start + from.length)
        return if (end < 0) text.substring(start) else text.substring(start, end)
    }

    // ── Visibility ─────────────────────────────────────────────────────────────────────

    @Test
    fun zenIsOfferedForDeepSeekHarness() {
        assertTrue(
            "Zen must be selectable in the DeepSeek Harness picker",
            ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.DEEPSEEK_HARNESS),
        )
    }

    @Test
    fun zenIsOfferedForClaudeCode() {
        assertTrue(
            "Zen must be selectable in the Claude Code picker",
            ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.CLAUDE_CODE),
        )
    }

    @Test
    fun zenIsNotOfferedWhereItCannotWork() {
        // Goose has no channel for a custom OpenAI-Responses base URL and Antigravity is
        // Google-account only, so neither may advertise Zen.
        assertFalse(ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.GOOSE))
        assertFalse(ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.ANTIGRAVITY))
    }

    @Test
    fun noAgentPickerCanSilentlyDropZen() {
        // The original regression was a single filterNot in this function. Only the two agents
        // that genuinely cannot reach the gateway may omit Zen.
        assertTrue(ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.DEEPSEEK_HARNESS))
        assertTrue(ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.CLAUDE_CODE))
        val offering = AgentKind.entries.filter { ProviderKind.OPENCODE_ZEN in providersForAgent(it) }
        assertEquals(
            setOf(AgentKind.DEEPSEEK_HARNESS, AgentKind.CLAUDE_CODE),
            offering.toSet(),
        )
    }

    // ── Zen stays a separate provider ─────────────────────────────────────────────────

    @Test
    fun zenAndGoHaveSeparateIdentities() {
        val zen = ProviderKind.OPENCODE_ZEN
        val go = ProviderKind.OPENCODE_GO
        assertNotEquals(zen, go)
        assertNotEquals(zen.defaultBaseUrl, go.defaultBaseUrl)
        assertNotEquals(zen.defaultModel, go.defaultModel)
        assertNotEquals(zen.protocol, go.protocol)
    }

    @Test
    fun zenAndGoHaveSeparateKeysAndProfiles() {
        val zen = ProviderProfile(ProviderKind.OPENCODE_ZEN)
        val go = ProviderProfile(ProviderKind.OPENCODE_GO)
        // Saved API keys are addressed by keyId; a shared id would make one provider's key
        // silently authenticate the other.
        assertEquals("OPENCODE_ZEN", zen.keyId)
        assertEquals("OPENCODE_GO", go.keyId)
        assertNotEquals(zen.keyId, go.keyId)
        // OpenCode Go's session header belongs to Go alone.
        assertTrue(openCodeGoAgentHeaders(ProviderKind.OPENCODE_ZEN, "project-1").isEmpty())
        assertTrue(openCodeGoAgentHeaders(ProviderKind.OPENCODE_GO, "project-1").isNotEmpty())
    }

    @Test
    fun zenKeepsItsPinnedEndpoint() {
        val zen = ProviderKind.OPENCODE_ZEN
        assertEquals("https://opencode.ai/zen/v1", zen.defaultBaseUrl)
        assertTrue(zen.fixedBaseUrl)
        assertTrue(zen.fixedProtocol)
        assertEquals("openai-responses", defaultDshApiForProvider(zen))
        // Stored drift cannot redirect a saved Zen profile.
        val drifted = ProviderProfile(zen, baseUrl = "https://evil.example/", model = "x")
        assertEquals("https://opencode.ai/zen/v1", drifted.resolvedBaseUrl)
    }

    @Test
    fun zenKeepsItsDefaultModel() {
        assertEquals("deepseek-v4-flash", ProviderKind.OPENCODE_ZEN.defaultModel)
    }

    @Test
    fun zenModelsStayAttached() {
        val ids = ModelPresets.forKind(ProviderKind.OPENCODE_ZEN).map { it.id }
        assertTrue("Zen's default model must keep a preset", "deepseek-v4-flash" in ids)
        assertTrue("gpt-oss-120b" in ids)
        assertTrue("qwen3-coder" in ids)
        // Go's subscription models must not leak into Zen's list.
        assertFalse("deepseek-v4.1-flash" in ids)
    }

    @Test
    fun zenRoutesDistinctlyFromGoInDeepSeekHarness() {
        val zenRoute = DshRouteMapper.forProfile(ProviderProfile(ProviderKind.OPENCODE_ZEN))
        val goRoute = DshRouteMapper.forProfile(ProviderProfile(ProviderKind.OPENCODE_GO))
        assertEquals("opencode-zen", zenRoute.name)
        assertEquals("opencode-go", goRoute.name)
        assertNotEquals(zenRoute.name, goRoute.name)
        assertEquals("openai-responses", zenRoute.custom?.api)
        assertEquals("anthropic-messages", goRoute.custom?.api)
    }

    @Test
    fun zenReachesClaudeCodeThroughTheLocalGateway() {
        // The CLI only speaks Anthropic Messages, so a Responses/chat provider must be proxied by
        // the local format gateway. This is the mechanism that makes Zen usable there at all.
        assertEquals(
            ProviderProtocol.OPENAI_RESPONSES,
            providerProtocolForAgent(ProviderProfile(ProviderKind.OPENCODE_ZEN), AgentKind.CLAUDE_CODE),
        )
        val bridge = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue(bridge != null)
        val block = slice(bridge!!, "formatGateway = if (providerProtocolForAgent(", "LocalFormatGateway(")
        assumeTrue(block.isNotEmpty())
        assertTrue(
            "the gateway must start for Responses providers",
            block.contains("ProviderProtocol.OPENAI_RESPONSES"),
        )
    }

    // ── Saved profiles and keys ───────────────────────────────────────────────────────

    @Test
    fun storedZenProfileLoadsAsZen() {
        // loadProvider keeps a stored kind only when the agent offers it. Now that Zen is offered,
        // a previously saved Zen selection and its model are restored instead of being migrated to
        // DeepSeek/Anthropic.
        assertTrue(ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.DEEPSEEK_HARNESS))
        assertTrue(ProviderKind.OPENCODE_ZEN in providersForAgent(AgentKind.CLAUDE_CODE))
        val prefs = main("data/AppPreferences.kt")
        assumeTrue(prefs != null)
        assertTrue(
            "the stored kind must be restored when the agent offers it",
            prefs!!.contains("storedKind != null && storedKind in providersForAgent(agent) -> storedKind"),
        )
        assertFalse(
            "no Zen-specific migration may override a stored Zen selection",
            prefs.contains("storedKind == ProviderKind.OPENCODE_ZEN"),
        )
        assertFalse(
            "loadProvider must never delete the saved key",
            prefs.contains("vault.remove(ProviderKind.OPENCODE_ZEN"),
        )
    }

    // ── Picker wiring ────────────────────────────────────────────────────────────────

    @Test
    fun pickersRenderZenFromTheSharedList() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        assertTrue(
            "the agent screen must build its provider list from providersForAgent",
            screen!!.contains("providersForAgent(state.agentKind)"),
        )
        val fallback = slice(screen, "ProviderKind.OPENCODE_ZEN -> listOf(", "ProviderKind.OPENCODE_GO -> listOf(")
        assumeTrue(fallback.isNotEmpty())
        assertTrue(
            "the Zen model fallback must offer Zen's own default model",
            fallback.contains("ProviderKind.OPENCODE_ZEN.defaultModel"),
        )
        val app = main("ui/PocketDevApp.kt")
        assumeTrue(app != null)
        assertTrue(app!!.contains("providersForAgent(agentKind)"))
    }

    @Test
    fun zenLabelsStayTranslated() {
        val labels = main("ui/ModelLabels.kt")
        assumeTrue(labels != null)
        assertTrue(labels!!.contains("ProviderKind.OPENCODE_ZEN -> R.string.provider_title_opencode"))
        assertTrue(labels.contains("ProviderKind.OPENCODE_ZEN -> R.string.provider_subtitle_opencode"))
        // Both OpenCode labels must be distinct so the picker never shows two identical rows.
        assertFalse(labels.contains("ProviderKind.OPENCODE_ZEN -> R.string.provider_title_opencode_go"))
    }

    @Test
    fun zenTitleIsTranslatedInEveryLocale() {
        val locales = listOf("values", "values-ar", "values-el", "values-es", "values-hi", "values-ru", "values-zh")
        for (locale in locales) {
            val text = source("app/src/main/res/$locale/strings.xml")
            assumeTrue(text != null)
            assertTrue(
                "$locale must name the Zen provider",
                text!!.contains("name=\"provider_title_opencode\""),
            )
            assertTrue(
                "$locale must describe the Zen provider",
                text.contains("name=\"provider_subtitle_opencode\""),
            )
        }
    }
}
