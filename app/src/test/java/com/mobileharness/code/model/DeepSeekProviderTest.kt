package com.mobileharness.code.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The official DeepSeek contract, tested without Android.
 *
 * Everything asserted here comes from https://api-docs.deepseek.com: the documented model list,
 * the documented window/output limits, and the documented thinking-effort levels. The point of
 * these tests is to keep the app from re-introducing names that the API has retired, or from
 * offering a level (`medium`) that DeepSeek would reject.
 */
class DeepSeekProviderTest {

    // ── Model catalogue ───────────────────────────────────────────────────────────────

    @Test
    fun catalogueHasExactlyTheTwoDocumentedModels() {
        assertEquals(
            listOf("deepseek-flash", "deepseek-v4-pro"),
            DeepSeekProvider.canonicalModels.map { it.first },
        )
        assertEquals("DeepSeek-V4.1-Flash", DeepSeekProvider.FLASH_LABEL)
        assertEquals("DeepSeek-V4-Pro", DeepSeekProvider.PRO_LABEL)
    }

    @Test
    fun theModelTheUserAskedForIsTheCanonicalFlash() {
        // "DeepSeek V4.1 Flash" is what the API calls `deepseek-flash`. Its own name is the label.
        assertTrue(DeepSeekProvider.isCanonicalModel("deepseek-flash"))
        assertEquals("DeepSeek-V4.1-Flash", DeepSeekProvider.labelFor("deepseek-flash"))
    }

    @Test
    fun discontinuedModelsAreNotCanonical() {
        // deepseek-chat / deepseek-reasoner were discontinued on 2026-07-24.
        assertFalse(DeepSeekProvider.isCanonicalModel("deepseek-chat"))
        assertFalse(DeepSeekProvider.isCanonicalModel("deepseek-reasoner"))
        assertNull(DeepSeekProvider.labelFor("deepseek-chat"))
    }

    @Test
    fun legacyAliasIsNotOfferedAsItsOwnModel() {
        // deepseek-v4-flash is only a temporary alias routed to V4.1-Flash, so it is not a
        // catalogue entry even though it is still accepted.
        assertFalse(DeepSeekProvider.isCanonicalModel("deepseek-v4-flash"))
    }

    @Test
    fun openCodeGoModelIdIsNotADeepSeekModel() {
        // `deepseek-v4.1-flash` is the OpenCode Go spelling. The official API rejects it, so the
        // DeepSeek picker must never offer it.
        assertFalse(DeepSeekProvider.isCanonicalModel("deepseek-v4.1-flash"))
        assertNull(DeepSeekProvider.labelFor("deepseek-v4.1-flash"))
    }

    @Test
    fun canonicalLookupIgnoresCaseAndSurroundingSpace() {
        assertTrue(DeepSeekProvider.isCanonicalModel("  DeepSeek-Flash "))
        assertEquals("DeepSeek-V4-Pro", DeepSeekProvider.labelFor(" deepseek-v4-pro "))
    }

    @Test
    fun documentedLimitsAreTheOnesTheDocsState() {
        assertEquals(1_048_576L, DeepSeekProvider.CONTEXT_WINDOW)
        assertEquals(393_216L, DeepSeekProvider.MAX_OUTPUT_TOKENS)
    }

    // ── Endpoint recognition ──────────────────────────────────────────────────────────

    @Test
    fun recognisesTheOfficialHostIncludingItsGatewayPath() {
        assertTrue(DeepSeekProvider.isDeepSeekEndpoint("https://api.deepseek.com"))
        assertTrue(DeepSeekProvider.isDeepSeekEndpoint("https://api.deepseek.com/anthropic"))
        assertTrue(DeepSeekProvider.isDeepSeekEndpoint("https://API.DeepSeek.com/v1"))
        assertTrue(DeepSeekProvider.isDeepSeekEndpoint("  https://api.deepseek.com/  "))
    }

    @Test
    fun doesNotTreatRoutersAsTheOfficialApi() {
        // OpenRouter, OpenCode and a look-alike host must not be mistaken for DeepSeek.
        assertFalse(DeepSeekProvider.isDeepSeekEndpoint("https://openrouter.ai/api/v1"))
        assertFalse(DeepSeekProvider.isDeepSeekEndpoint("https://opencode.ai/inference/go/anthropic"))
        assertFalse(DeepSeekProvider.isDeepSeekEndpoint("https://api.deepseek.com.evil.test/anthropic"))
        assertFalse(DeepSeekProvider.isDeepSeekEndpoint("https://notdeepseek.com"))
        assertFalse(DeepSeekProvider.isDeepSeekEndpoint(""))
        assertFalse(DeepSeekProvider.isDeepSeekEndpoint("not a url"))
    }

    // ── Discovery endpoints (Priority 4: no wasted /anthropic probes) ─────────────────

    @Test
    fun discoveryUsesOnlyDocumentedEndpoints() {
        val endpoints = DeepSeekProvider.modelDiscoveryEndpoints("https://api.deepseek.com/anthropic")
        assertNotNull(endpoints)
        assertEquals(
            listOf("https://api.deepseek.com/models", "https://api.deepseek.com/v1/models"),
            endpoints,
        )
    }

    @Test
    fun discoveryNeverProbesTheAnthropicPath() {
        // `/anthropic/models` and `/anthropic/v1/models` are not served, so they used to cost two
        // guaranteed round-trips on every refresh.
        val endpoints = DeepSeekProvider.modelDiscoveryEndpoints("https://api.deepseek.com/anthropic")!!
        assertTrue(endpoints.none { it.contains("/anthropic") })
    }

    @Test
    fun discoveryDropsTheGatewayPathButKeepsAnExplicitPort() {
        assertEquals(
            listOf("https://api.deepseek.com:8443/models", "https://api.deepseek.com:8443/v1/models"),
            DeepSeekProvider.modelDiscoveryEndpoints("https://api.deepseek.com:8443/anthropic"),
        )
    }

    @Test
    fun discoveryIsUnchangedForOtherProviders() {
        assertNull(DeepSeekProvider.modelDiscoveryEndpoints("https://openrouter.ai/api/v1"))
        assertNull(DeepSeekProvider.modelDiscoveryEndpoints("https://opencode.ai/zen/v1"))
    }

    // ── Thinking effort ───────────────────────────────────────────────────────────────

    @Test
    fun effortLevelsAreTheDocumentedThree() {
        assertEquals(listOf("low", "high", "max"), DeepSeekProvider.EFFORTS)
        // DeepSeek's own default when the parameter is omitted.
        assertEquals("high", DeepSeekProvider.DEFAULT_EFFORT)
    }

    @Test
    fun mediumIsNotADeepSeekLevel() {
        // `medium` exists in other providers' vocabularies; DeepSeek would reject it.
        assertNull(DeepSeekProvider.normalizeEffort("medium"))
    }

    @Test
    fun effortNormalisationAcceptsTheDocumentedLevels() {
        assertEquals("low", DeepSeekProvider.normalizeEffort("low"))
        assertEquals("high", DeepSeekProvider.normalizeEffort("HIGH"))
        assertEquals("max", DeepSeekProvider.normalizeEffort("  Max  "))
    }

    @Test
    fun effortNormalisationRejectsUnsetAndUnknownValues() {
        assertNull(DeepSeekProvider.normalizeEffort(null))
        assertNull(DeepSeekProvider.normalizeEffort(""))
        assertNull(DeepSeekProvider.normalizeEffort("   "))
        assertNull(DeepSeekProvider.normalizeEffort("ultra"))
        assertNull(DeepSeekProvider.normalizeEffort("low;rm -rf /"))
    }

    @Test
    fun outputConfigCarriesTheNormalisedEffort() {
        val config = DeepSeekProvider.outputConfig("max")
        assertNotNull(config)
        assertEquals("max", config!!.optString("effort"))
        assertEquals(1, config.length())
    }

    @Test
    fun outputConfigIsAbsentWhenNoEffortWasChosen() {
        // "Default" must leave the request body byte-identical to what other providers send.
        assertNull(DeepSeekProvider.outputConfig(null))
        assertNull(DeepSeekProvider.outputConfig(""))
        assertNull(DeepSeekProvider.outputConfig("medium"))
    }

    @Test
    fun outputConfigIsExactlyTheBlockDeepSeekDocuments() {
        val config = DeepSeekProvider.outputConfig("low") as JSONObject
        assertEquals(setOf("effort"), config.keys().asSequence().toSet())
    }
}
