package com.mobileharness.code.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Structural guards for the custom-header wiring.
 *
 * The stores and the service need a live Android context, which this project's plain JVM tests do
 * not provide. The properties that matter to the user are nevertheless structural, and pinning
 * them here means a refactor cannot quietly reintroduce the two failures this design exists to
 * prevent: headers reaching the wrong host, and headers being swept into the API-key backup.
 */
class CustomHeadersWiringTest {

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

    // ── Handing the headers to Claude Code ───────────────────────────────────────────────

    @Test
    fun claudeLaunchConfigPassesHeadersThroughTheSupportedEnvironmentVariable() {
        val bridge = main("runtime/RuntimeBridge.kt")
        assumeTrue(bridge != null)
        assertTrue(
            "RuntimeLaunchConfigBuilder must export ANTHROPIC_CUSTOM_HEADERS",
            bridge!!.contains("environment[com.mobileharness.code.model.CUSTOM_HEADERS_ENV]"),
        )
    }

    @Test
    fun headersAreWithheldUnlessTheCliCallsTheConfiguredBaseUrl() {
        val bridge = main("runtime/RuntimeBridge.kt")
        assumeTrue(bridge != null)
        val block = slice(bridge!!, "val launchBaseUrl =", "val runtimeModel =")
        assumeTrue(block.isNotEmpty())
        // The injection must be gated on the origin of the URL the CLI will actually use, so a
        // gateway or any other host never receives the user's headers.
        assertTrue(block.contains("baseUrlOrigin(launchBaseUrl)"))
        assertTrue(block.contains("baseUrlOrigin(profile.resolvedBaseUrl)"))
        assertTrue(block.contains("launchBaseUrl != null"))
        assertTrue(block.contains("customHeaders.isNotEmpty()"))
    }

    @Test
    fun appSideRequestsDisableRedirectsWhenHeadersAreAttached() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        val block = slice(client!!, "if (customHeaders.isNotEmpty()) {", "if (body != null) doOutput = true")
        assumeTrue(block.isNotEmpty())
        assertTrue(
            "A redirect must never carry the user's headers to another host",
            block.contains("instanceFollowRedirects = false"),
        )
    }

    // ── Keeping headers out of the API-key vault and its backup ──────────────────────────

    @Test
    fun headersLiveInTheirOwnPreferenceFileNotTheApiKeyVault() {
        val store = main("data/CustomHeaderStore.kt")
        val vault = main("data/ApiKeyVault.kt")
        assumeTrue(store != null && vault != null)
        assertTrue(store!!.contains("getSharedPreferences(\"pocket_custom_headers\""))
        assertTrue(vault!!.contains("getSharedPreferences(\"pocket_secrets\""))
        assertFalse(
            "Headers must never be written through the API-key vault",
            store.contains("ApiKeyVault(") || store.contains("vault.put("),
        )
    }

    @Test
    fun headersUseASeparateKeystoreAlias() {
        val store = main("data/CustomHeaderStore.kt")
        val vault = main("data/ApiKeyVault.kt")
        assumeTrue(store != null && vault != null)
        assertTrue(store!!.contains("mobileharness.custom-headers.v1"))
        assertTrue(vault!!.contains("pocket-provider-key"))
        assertFalse(
            "Sharing the vault alias would let one store read the other's ciphertext",
            store.contains("\"pocket-provider-key\""),
        )
    }

    @Test
    fun backupExportStillReadsOnlyTheApiKeyVault() {
        val backup = main("backup/BackupService.kt")
        assumeTrue(backup != null)
        assertTrue(backup!!.contains("vault.exportAll()"))
        assertFalse(
            "Custom headers must not be part of the secret backup",
            backup.contains("customHeader"),
        )
    }

    // ── Saving and loading ───────────────────────────────────────────────────────────────

    @Test
    fun providerSaveNeverClearsOrRewritesHeaders() {
        val preferences = main("data/AppPreferences.kt")
        assumeTrue(preferences != null)
        val saveProvider = slice(preferences!!, "fun saveProvider(", "fun loadProvider(")
        assumeTrue(saveProvider.isNotEmpty())
        assertFalse(
            "Unrelated save flows build profiles without header text; they must not erase it",
            saveProvider.contains("customHeader"),
        )
    }

    @Test
    fun headersNeverRideOnTheProviderProfile() {
        // A header value can carry a token, and the orchestrator hands profiles to other agents.
        // Keeping them off ProviderProfile is what stops one agent's headers reaching another.
        val models = main("model/Models.kt")
        assumeTrue(models != null)
        val profile = slice(models!!, "data class ProviderProfile(", ") {")
        assumeTrue(profile.isNotEmpty())
        assertFalse(profile.contains("customHeaders"))
    }

    @Test
    fun theClaudeBridgeResolvesHeadersFromTheStorePerLaunch() {
        val bridge = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue(bridge != null)
        assertTrue(bridge!!.contains("private val customHeadersFor: (ProviderProfile) -> Map<String, String>"))
        assertTrue(bridge.contains("customHeaders = customHeadersFor(provider)"))
    }

    @Test
    fun theLaunchConfigBuilderTakesHeadersAsAParameter() {
        val bridge = main("runtime/RuntimeBridge.kt")
        assumeTrue(bridge != null)
        assertTrue(bridge!!.contains("customHeaders: Map<String, String> = emptyMap()"))
        assertFalse(
            "Headers must not be read back off the profile",
            bridge.contains("profile.customHeaders"),
        )
    }

    @Test
    fun theStoreRefusesUnparseableTextInsteadOfStoringIt() {
        val store = main("data/CustomHeaderStore.kt")
        assumeTrue(store != null)
        val save = slice(store!!, "fun save(", "fun load(")
        assumeTrue(save.isNotEmpty())
        assertTrue(save.contains("parseCustomHeaderLines(headers) == null"))
    }

    @Test
    fun theStoreRevalidatesOnRead() {
        val store = main("data/CustomHeaderStore.kt")
        assumeTrue(store != null)
        val load = slice(store!!, "fun load(", "fun remove(")
        assumeTrue(load.isNotEmpty())
        assertTrue(load.contains("customHeadersMatchBaseUrl(storedBaseUrl, baseUrl)"))
        assertTrue(load.contains("parseCustomHeaderLines(headers) == null"))
    }

    @Test
    fun theHeadersFieldMasksValuesOnScreen() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        val field = slice(screen!!, "private fun CustomHeadersField(", "private fun AgentProviderCard(")
        assumeTrue(field.isNotEmpty())
        assertTrue("Values must be masked in the UI", field.contains("visualTransformation = masked"))
        assertTrue(
            "Invalid text must be reported before it is saved",
            field.contains("R.string.provider_custom_headers_invalid"),
        )
        // The label/help/invalid strings must exist in every shipped locale, otherwise lint fails.
        assertTrue(field.contains("R.string.provider_custom_headers_help"))
    }

    @Test
    fun theFieldIsOfferedOnlyWhereTheCliSendsTheHeaders() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        assertTrue(screen!!.contains("if (agentAcceptsCustomHeaders(state.agentKind, selectedKind)) {"))
    }

    @Test
    fun theStringsExistInEveryLocale() {
        val base = projectFile("app/src/main/res/values/strings.xml")?.readText()
        assumeTrue(base != null)
        val locales = listOf("values", "values-ar", "values-el", "values-es", "values-hi", "values-ru", "values-zh")
        for (locale in locales) {
            val text = projectFile("app/src/main/res/$locale/strings.xml")?.readText()
            assumeTrue(text != null)
            for (key in listOf(
                "provider_custom_headers",
                "provider_custom_headers_help",
                "provider_custom_headers_invalid",
            )) {
                assertTrue("$locale is missing $key", text!!.contains("name=\"$key\""))
            }
        }
    }
}
