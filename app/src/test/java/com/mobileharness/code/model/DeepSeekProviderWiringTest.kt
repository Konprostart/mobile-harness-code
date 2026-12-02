package com.mobileharness.code.model

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Structural guards for the DeepSeek improvements.
 *
 * The pieces that talk to the network or to Android cannot run in a JVM unit test, so what matters
 * — canonical ids everywhere, the metadata actually being parsed, the effort reaching only DeepSeek
 * — is pinned here against the real sources.
 */
class DeepSeekProviderWiringTest {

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

    private val locales = listOf("values", "values-ar", "values-el", "values-es", "values-hi", "values-ru", "values-zh")

    // ── Priority 1: canonical ids ─────────────────────────────────────────────────────

    @Test
    fun defaultModelIsTheCanonicalFlash() {
        val models = main("model/Models.kt")
        assumeTrue(models != null)
        val block = slice(models!!, "DEEPSEEK(", ")")
        assumeTrue(block.isNotEmpty())
        assertTrue("DeepSeek must default to the canonical Flash id", block.contains("DeepSeekProvider.FLASH_MODEL"))
        assertTrue("the retired alias must not be the default", !block.contains("deepseek-v4-flash"))
    }

    @Test
    fun providerPresetsOfferOnlyTheLiveModels() {
        val presets = main("model/ModelPresets.kt")
        assumeTrue(presets != null)
        // The DeepSeek provider sees exactly the two documented models.
        assertTrue(presets!!.contains("DeepSeekProvider.FLASH_MODEL"))
        assertTrue(presets.contains("DeepSeekProvider.PRO_MODEL"))
        // The discontinued ids stay for providers that still serve them, but not for DeepSeek.
        val chat = presets.lines().firstOrNull { it.contains("ModelPreset(\"deepseek-chat\"") }
        val reasoner = presets.lines().firstOrNull { it.contains("ModelPreset(\"deepseek-reasoner\"") }
        assertTrue("deepseek-chat preset must survive for other providers", chat != null)
        assertTrue("deepseek-reasoner preset must survive for other providers", reasoner != null)
        assertTrue("deepseek-chat must not target the official DeepSeek API", !chat!!.contains("ProviderKind.DEEPSEEK"))
        assertTrue("deepseek-reasoner must not target the official DeepSeek API", !reasoner!!.contains("ProviderKind.DEEPSEEK"))
    }

    @Test
    fun providerLibraryDefaultIsCanonical() {
        val library = main("model/AiProviderLibrary.kt")
        assumeTrue(library != null)
        val block = slice(library!!, "id = \"deepseek\"", "docsUrl")
        assumeTrue(block.isNotEmpty())
        assertTrue(block.contains("defaultModel = DeepSeekProvider.FLASH_MODEL"))
        // The library advertises vision because V4.1-Flash reads images.
        assertTrue(block.contains("AiCapability.VISION"))
    }

    @Test
    fun providerRotationUsesCanonicalIds() {
        val rotation = main("runtime/ProviderRotation.kt")
        assumeTrue(rotation != null)
        assertTrue(rotation!!.contains("DeepSeekProvider.FLASH_MODEL"))
        assertTrue(rotation.contains("DeepSeekProvider.PRO_MODEL"))
        assertTrue("rotation must not offer the retired reasoner", !rotation.contains("\"deepseek-reasoner\""))
    }

    @Test
    fun recommendedModelsInThePickerAreCanonical() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        val block = slice(screen!!, "private fun defaultModelsForProvider", "ProviderKind.OPENCODE_ZEN ->")
        assumeTrue(block.isNotEmpty())
        assertTrue(block.contains("DeepSeekProvider.FLASH_MODEL"))
        assertTrue(block.contains("DeepSeekProvider.PRO_MODEL"))
        assertTrue("the retired alias must be gone", !block.contains("deepseek-v4-flash"))
        // The fallback carries real documented metadata, not a bare id.
        assertTrue(block.contains("contextWindow = DeepSeekProvider.CONTEXT_WINDOW"))
        assertTrue(block.contains("supportsVision = true"))
        assertTrue(block.contains("supportsVision = false"))
    }

    // ── Priority 2: live discovery and metadata ──────────────────────────────────────

    @Test
    fun discoveryParsesNameContextOutputAndVision() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        assertTrue("the `name` field must be read as a label", client!!.contains("item.optString(\"name\")"))
        assertTrue(client.contains("positive(item, \"context_window\")"))
        assertTrue(client.contains("positive(item, \"max_output_tokens\")"))
        assertTrue(client.contains("\"input_modalities\""))
    }

    @Test
    fun discoveredMetadataDeclaresOptionalFields() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        val block = slice(client!!, "data class DiscoveredModel(", "sealed interface ModelDiscoveryResult")
        assumeTrue(block.isNotEmpty())
        // Defaults keep every existing construction site compiling and keep "unknown" distinct
        // from "zero".
        assertTrue(block.contains("val contextWindow: Long? = null"))
        assertTrue(block.contains("val maxOutputTokens: Long? = null"))
        assertTrue(block.contains("val supportsVision: Boolean? = null"))
    }

    @Test
    fun theOfflineCacheKeepsTheNewMetadata() {
        val store = main("data/ModelDiscoveryStore.kt")
        assumeTrue(store != null)
        assertTrue(store!!.contains("\"contextWindow\""))
        assertTrue(store.contains("\"maxOutputTokens\""))
        assertTrue(store.contains("\"supportsVision\""))
        // Nulls must round-trip as absent, not as 0.
        assertTrue(store.contains("JSONObject.NULL"))
    }

    @Test
    fun thePickerStillShowsWhateverTheProviderReturns() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        // No whitelist anywhere in the discovery result handling: a new model appears on refresh.
        val block = slice(screen!!, "is ModelDiscoveryResult.Success ->", "is ModelDiscoveryResult")
        assumeTrue(block.isNotEmpty())
        assertTrue("discovery must not filter by a bundled list", !block.contains("DeepSeekProvider.isCanonicalModel"))
    }

    // ── Priority 3: model knowledge ──────────────────────────────────────────────────

    @Test
    fun contextWindowsMatchTheDocumentedValue() {
        val context = main("token/ContextManager.kt")
        assumeTrue(context != null)
        assertTrue(context!!.contains("\"deepseek/deepseek-flash\" to 1_048_576L"))
        assertTrue(context.contains("\"deepseek/deepseek-v4-pro\" to 1_048_576L"))
        assertTrue("the legacy alias keeps its window", context.contains("\"deepseek/deepseek-v4-flash\" to 1_048_576L"))
        assertTrue("retired ids must not carry an invented window", !context.contains("\"deepseek/deepseek-chat\""))
        assertTrue(!context.contains("\"deepseek/deepseek-reasoner\""))
    }

    @Test
    fun pricingCoversBothCurrentModels() {
        val pricing = main("token/TokenPricing.kt")
        assumeTrue(pricing != null)
        assertTrue(pricing!!.contains("\"deepseek/deepseek-flash\""))
        assertTrue(pricing.contains("\"deepseek/deepseek-v4-pro\""))
        assertTrue("the discontinued model must not be priced", !pricing.contains("\"deepseek/deepseek-chat\""))
    }

    @Test
    fun visionIsModelSpecificNotProviderWide() {
        val compat = main("model/AiCompatibility.kt")
        assumeTrue(compat != null)
        val flash = compat!!.lines().firstOrNull { it.contains("\"deepseek-flash\" to") }
        val pro = compat.lines().firstOrNull { it.contains("\"deepseek-v4-pro\" to") }
        assertTrue("deepseek-flash must be listed", flash != null)
        assertTrue("deepseek-v4-pro must be listed", pro != null)
        assertTrue("V4.1-Flash reads images", flash!!.contains("AiCapability.VISION"))
        assertTrue("V4-Pro does not", !pro!!.contains("AiCapability.VISION"))
    }

    // ── Priority 4a: no wasted /anthropic probes ────────────────────────────────────

    @Test
    fun deepSeekDiscoverySkipsTheAnthropicProbes() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        val block = slice(client!!, "private fun modelEndpoints(", "val base = baseUrl.trim()")
        assumeTrue(block.isNotEmpty())
        assertTrue(
            "the DeepSeek host must short-circuit before the generic candidate list",
            block.contains("DeepSeekProvider.modelDiscoveryEndpoints(baseUrl)?.let { return it }"),
        )
    }

    // ── Priority 4b: reasoning effort through the request chain ─────────────────────

    @Test
    fun effortReachesTheAnthropicRequestBody() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        val body = slice(client!!, "private fun anthropicMessagesBody(", "private fun ")
        assumeTrue(body.isNotEmpty())
        assertTrue(
            "the effort must be emitted as output_config",
            body.contains("DeepSeekProvider.outputConfig(reasoningEffort)?.let { put(\"output_config\", it) }"),
        )
    }

    @Test
    fun effortIsOmittedWhenNothingWasChosen() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        val body = slice(client!!, "private fun anthropicMessagesBody(", "private fun ")
        assumeTrue(body.isNotEmpty())
        // Only the safe-call form is allowed: no unconditional put("output_config", ...).
        assertTrue(!body.contains("put(\"output_config\", JSONObject"))
    }

    @Test
    fun effortReachesTheConnectionTest() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        assertTrue(client!!.contains("validationBody(model, protocol, openRouterProviderOrder, openRouterAllowFallbacks, reasoningEffort)"))
        val body = slice(client, "internal fun validationBody(", "private fun friendlyHttpError")
        assumeTrue(body.isNotEmpty())
        assertTrue(body.contains("DeepSeekProvider.outputConfig(reasoningEffort)"))
    }

    @Test
    fun effortIsResolvedOnlyForTheDeepSeekProvider() {
        val viewModel = main("ui/MainViewModel.kt")
        assumeTrue(viewModel != null)
        val block = slice(viewModel!!, "private fun deepSeekEffortFor(", "/**")
        assumeTrue(block.isNotEmpty())
        assertTrue("only DeepSeek may receive an effort", block.contains("if (profile.kind == ProviderKind.DEEPSEEK)"))
        assertTrue("the resolver must return null otherwise", block.contains("else null"))
    }

    @Test
    fun effortIsSentOnEveryAppSideRequest() {
        val viewModel = main("ui/MainViewModel.kt")
        assumeTrue(viewModel != null)
        // validate() and complete() both have to carry it, or the picker and the chat disagree.
        val count = Regex("reasoningEffort = deepSeekEffortFor\\(profile\\)").findAll(viewModel!!).count()
        assertTrue("expected both validate and complete to pass the effort, found $count", count >= 2)
    }

    @Test
    fun effortIsStoredAsAPreferenceNeverAsASecret() {
        val prefs = main("data/AppPreferences.kt")
        assumeTrue(prefs != null)
        val block = slice(prefs!!, "var deepSeekReasoningEffort", "var ")
        assumeTrue(block.isNotEmpty())
        assertTrue(block.contains("agent_deepseek_effort"))
        // A plain preference: no vault, no encryption, nothing to export as a credential.
        assertTrue(!block.contains("vault"))
        assertTrue(!block.contains("encrypt"))
    }

    @Test
    fun effortIsValidatedBeforeBeingStored() {
        val viewModel = main("ui/MainViewModel.kt")
        assumeTrue(viewModel != null)
        val block = slice(viewModel!!, "fun setDeepSeekReasoningEffort(", "/**")
        assumeTrue(block.isNotEmpty())
        assertTrue("an unknown level must be rejected", block.contains("DeepSeekProvider.normalizeEffort(effort) ?: return"))
    }

    @Test
    fun sidekickAppliesTheEffortToThePrimaryRouteOnly() {
        val sidekick = main("sidekick/SidekickEngine.kt")
        assumeTrue(sidekick != null)
        val block = slice(sidekick!!, "val routeEffort =", "when (val result = client.complete(")
        assumeTrue(block.isNotEmpty())
        assertTrue("only the primary route may carry it", block.contains("route.id == \"primary\""))
        assertTrue("and only when the provider is DeepSeek", block.contains("profile.kind == ProviderKind.DEEPSEEK"))
    }

    @Test
    fun effortControlIsShownOnlyForDeepSeek() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        assertTrue(
            "the picker must be gated on the provider",
            screen!!.contains("if (selectedKind == ProviderKind.DEEPSEEK) {"),
        )
        assertTrue(screen.contains("DeepSeekEffortField(deepSeekEffort, onDeepSeekEffort)"))
    }

    // ── Localization ────────────────────────────────────────────────────────────────

    @Test
    fun effortStringsExistInEveryLocale() {
        for (locale in locales) {
            val strings = source("app/src/main/res/$locale/strings.xml")
            assumeTrue(strings != null)
            for (key in listOf("provider_deepseek_effort", "provider_deepseek_effort_help", "provider_deepseek_effort_default")) {
                assertTrue("$locale is missing $key", strings!!.contains("name=\"$key\""))
            }
            val settings = source("app/src/main/res/$locale/strings_settings.xml")
            assumeTrue(settings != null)
            assertTrue("$locale is missing st_effort_max", settings!!.contains("name=\"st_effort_max\""))
        }
    }

    @Test
    fun effortControlUsesLocalizedLabels() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        val block = slice(screen!!, "private fun DeepSeekEffortField(", "private fun AgentProviderCard(")
        assumeTrue(block.isNotEmpty())
        // No hardcoded English in the control.
        assertTrue(block.contains("R.string.provider_deepseek_effort_default"))
        assertTrue(block.contains("R.string.st_effort_low"))
        assertTrue(block.contains("R.string.st_effort_high"))
        assertTrue(block.contains("R.string.st_effort_max"))
    }
}
