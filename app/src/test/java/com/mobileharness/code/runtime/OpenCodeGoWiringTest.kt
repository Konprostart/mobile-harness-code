package com.mobileharness.code.runtime

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Structural guards for the OpenCode Go wiring.
 *
 * The agents and the HTTP client need a live runtime or Android context, so the parts that matter
 * most to the user are pinned structurally: Go's endpoint and session header reach every agent that
 * talks to it, and no other provider is touched.
 */
class OpenCodeGoWiringTest {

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

    // ── DeepSeek Harness ───────────────────────────────────────────────────────────────

    @Test
    fun dshHasADedicatedGoRoute() {
        val bridge = main("runtime/DshRuntimeBridge.kt")
        assumeTrue(bridge != null)
        val block = slice(bridge!!, "ProviderKind.OPENCODE_GO -> DshRoute(", "ProviderKind.NVIDIA_NIM ->")
        assumeTrue(block.isNotEmpty())
        assertTrue("Go must route as its own dsh provider", block.contains("\"opencode-go\""))
        assertTrue(
            "Go speaks Anthropic Messages",
            block.contains("DshCustomRoute(\"anthropic-messages\""),
        )
        assertTrue("The route must use the pinned Go endpoint", block.contains("profile.resolvedBaseUrl"))
    }

    @Test
    fun dshSettingsForwardTheSessionHeader() {
        val bridge = main("runtime/DshRuntimeBridge.kt")
        assumeTrue(bridge != null)
        // dsh cannot infer Go's session id, so it has to be written into settings.yaml.
        assertTrue(
            "settings.yaml must be able to carry provider headers",
            bridge!!.contains("appendLine(\"      headers:\")"),
        )
        assertTrue(bridge.contains("route.headers.toSortedMap()"))
    }

    @Test
    fun dshLaunchScopesTheSessionHeaderToTheProject() {
        val bridge = main("runtime/DshRuntimeBridge.kt")
        assumeTrue(bridge != null)
        assertTrue(
            "the Go route must be built with the project id",
            bridge!!.contains("withOpenCodeGoSession(it, provider, projectId)"),
        )
        val helper = slice(bridge, "internal fun withOpenCodeGoSession(", "/** Pure settings.yaml body")
        assumeTrue(helper.isNotEmpty())
        assertTrue(helper.contains("openCodeGoAgentHeaders"))
        // A Go-less provider must come out of the helper unchanged.
        assertTrue(helper.contains("if (headers.isEmpty()) return route"))
    }

    // ── Claude Code ────────────────────────────────────────────────────────────────────

    @Test
    fun claudeLaunchEnvironmentCarriesTheSessionHeader() {
        val bridge = main("runtime/RuntimeBridge.kt")
        assumeTrue(bridge != null)
        assertTrue(
            "RuntimeLaunchConfigBuilder must merge the Go session header",
            bridge!!.contains("openCodeGoAgentHeaders(profile.kind, sessionSeed)"),
        )
    }

    @Test
    fun claudeBridgeScopesTheHeaderToTheProject() {
        val bridge = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue(bridge != null)
        assertTrue(
            "the Claude launch must derive the session id from the project",
            bridge!!.contains("sessionSeed = projectId"),
        )
    }

    @Test
    fun goHeadersStillPassTheBaseUrlOriginGate() {
        val bridge = main("runtime/RuntimeBridge.kt")
        assumeTrue(bridge != null)
        // Go's header must not become a way around the Phase 4 origin check.
        assertTrue(bridge!!.contains("val sameOrigin = launchBaseUrl != null"))
        assertTrue(bridge.contains("customHeaders.isNotEmpty() || goHeaders.isNotEmpty()"))
    }

    // ── App-side requests ─────────────────────────────────────────────────────────────

    @Test
    fun apiClientSendsTheSessionHeaderOnGoRequests() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        assertTrue(
            "model discovery and the connection test must identify the project too",
            client!!.contains("openCodeGoHeaders("),
        )
        assertTrue(
            "the Go header must be applied inside the shared request builder",
            client.contains("openCodeSessionSeed()"),
        )
    }

    @Test
    fun apiClientKeepsTheZenPathUntouched() {
        val client = main("network/ProviderApiClient.kt")
        assumeTrue(client != null)
        // Go was added beside Zen's existing special case, not on top of it.
        assertTrue(client!!.contains("endpoint.startsWith(\"https://opencode.ai/zen/\")"))
        assertTrue(client.contains("setRequestProperty(\"x-session-id\""))
    }

    // ── UI and localization ───────────────────────────────────────────────────────────

    @Test
    fun providerLabelsExistInEveryLocale() {
        val locales = listOf("values", "values-ar", "values-el", "values-es", "values-hi", "values-ru", "values-zh")
        for (locale in locales) {
            val strings = source("app/src/main/res/$locale/strings.xml")
            assumeTrue(strings != null)
            assertTrue(
                "$locale is missing provider_title_opencode_go",
                strings!!.contains("name=\"provider_title_opencode_go\""),
            )
            assertTrue(
                "$locale is missing provider_subtitle_opencode_go",
                strings.contains("name=\"provider_subtitle_opencode_go\""),
            )
            // Zen's strings must survive the addition.
            assertTrue("$locale dropped Zen's title", strings.contains("name=\"provider_title_opencode\""))
        }
    }

    @Test
    fun modelLabelExistsInEveryLocale() {
        val locales = listOf("values", "values-ar", "values-el", "values-es", "values-hi", "values-ru", "values-zh")
        for (locale in locales) {
            val strings = source("app/src/main/res/$locale/strings_models.xml")
            assumeTrue(strings != null)
            assertTrue(
                "$locale is missing md_model_opencode_go_default",
                strings!!.contains("name=\"md_model_opencode_go_default\""),
            )
        }
    }

    @Test
    fun providerPickerShowsGoAlongsideZen() {
        val labels = main("ui/ModelLabels.kt")
        assumeTrue(labels != null)
        assertTrue(labels!!.contains("ProviderKind.OPENCODE_GO -> R.string.provider_title_opencode_go"))
        assertTrue(labels.contains("ProviderKind.OPENCODE_GO -> R.string.provider_subtitle_opencode_go"))
        assertTrue("Zen's label must stay", labels.contains("ProviderKind.OPENCODE_ZEN -> R.string.provider_title_opencode"))

        val app = main("ui/PocketDevApp.kt")
        assumeTrue(app != null)
        assertTrue(app!!.contains("ProviderKind.OPENCODE_GO -> R.string.provider_title_opencode_go"))
        assertTrue(app.contains("ProviderKind.OPENCODE_GO -> \"GO\""))
        assertTrue("Zen's badge must stay", app.contains("ProviderKind.OPENCODE_ZEN -> \"Z\""))
    }

    @Test
    fun modelDiscoveryIsPublicLikeZen() {
        val screen = main("ui/AgentScreen.kt")
        assumeTrue(screen != null)
        val block = slice(screen!!, "val supportsPublicDiscovery =", "if (effectiveKey.isBlank()")
        assumeTrue(block.isNotEmpty())
        assertTrue(block.contains("ProviderKind.OPENCODE_GO"))
        assertTrue("Zen's discovery must stay", block.contains("ProviderKind.OPENCODE_ZEN"))
    }
}
