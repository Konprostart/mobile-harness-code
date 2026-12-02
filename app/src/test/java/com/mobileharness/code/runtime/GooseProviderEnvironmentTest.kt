package com.mobileharness.code.runtime

import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract tests for the environment handed to the Goose process.
 *
 * Goose does not read a single generic credential variable: it resolves the key name each provider
 * declares and reads the environment variable of that exact name. The values pinned here are taken
 * from the provider definitions shipped in Goose v1.61.1 (the version this app pins), so a rename on
 * either side fails this test instead of silently producing a session where Goose sees no key.
 */
class GooseProviderEnvironmentTest {

    /** Every provider the app offers for Goose. */
    private val gooseKinds = listOf(
        ProviderKind.ANTHROPIC,
        ProviderKind.LLM_ROUTER,
        ProviderKind.DEEPSEEK,
        ProviderKind.KIMI,
        ProviderKind.NVIDIA_NIM,
        ProviderKind.CUSTOM,
    )

    private fun environment(
        kind: ProviderKind,
        baseUrl: String = kind.defaultBaseUrl,
        model: String = kind.defaultModel,
        secret: String = "sk-test-secret",
    ): Map<String, String> =
        gooseProviderEnvironment(ProviderProfile(kind = kind, baseUrl = baseUrl, model = model), secret)

    // --- provider names ----------------------------------------------------------------------

    @Test
    fun deepSeekUsesTheNameGooseRegisters() {
        // deepseek.json declares "name": "custom_deepseek"; "deepseek" is not in the registry and
        // makes Goose fail with an unknown-provider error before any request is made.
        assertEquals("custom_deepseek", gooseProviderName(ProviderKind.DEEPSEEK))
        assertEquals("custom_deepseek", environment(ProviderKind.DEEPSEEK)["GOOSE_PROVIDER"])
    }

    @Test
    fun everyProviderMapsToItsRegisteredName() {
        val expected = mapOf(
            ProviderKind.ANTHROPIC to "anthropic",
            ProviderKind.LLM_ROUTER to "openrouter",
            ProviderKind.DEEPSEEK to "custom_deepseek",
            ProviderKind.KIMI to "moonshot",
            ProviderKind.NVIDIA_NIM to "nvidia",
            ProviderKind.CUSTOM to "openai",
        )
        assertEquals(gooseKinds.toSet(), expected.keys)
        expected.forEach { (kind, name) -> assertEquals(name, gooseProviderName(kind)) }
    }

    // --- credentials -------------------------------------------------------------------------

    @Test
    fun everyProviderCredentialGoesToTheVariableGooseReads() {
        val expected = mapOf(
            ProviderKind.ANTHROPIC to "ANTHROPIC_API_KEY",
            ProviderKind.LLM_ROUTER to "OPENROUTER_API_KEY",
            ProviderKind.DEEPSEEK to "DEEPSEEK_API_KEY",
            ProviderKind.KIMI to "MOONSHOT_API_KEY",
            ProviderKind.NVIDIA_NIM to "NVIDIA_API_KEY",
            ProviderKind.CUSTOM to "OPENAI_API_KEY",
        )
        expected.forEach { (kind, variable) ->
            val env = environment(kind, secret = "secret-for-${kind.name}")
            assertEquals(variable, gooseApiKeyVariable(kind))
            assertEquals("secret-for-${kind.name}", env[variable])
            // Exactly one credential variable per session: no cross-provider key sharing.
            val keyVariables = env.filterKeys { it.endsWith("_API_KEY") }
            assertEquals("${kind.name} must expose exactly one credential", setOf(variable), keyVariables.keys)
        }
    }

    @Test
    fun theLegacyCredentialVariableIsNeverUsed() {
        // GOOSE_PROVIDER__API_KEY is not read anywhere in Goose; a key stored there is invisible.
        gooseKinds.forEach { kind ->
            val env = environment(kind)
            assertNull("${kind.name} must not write the legacy variable", env["GOOSE_PROVIDER__API_KEY"])
            assertFalse(env.containsKey("GOOSE_PROVIDER__API_KEY"))
        }
    }

    @Test
    fun theLegacyHostVariableIsNeverUsed() {
        gooseKinds.forEach { kind ->
            val env = environment(kind)
            assertFalse("${kind.name} must not write GOOSE_PROVIDER__HOST", env.containsKey("GOOSE_PROVIDER__HOST"))
        }
    }

    // --- endpoints ---------------------------------------------------------------------------

    @Test
    fun anthropicHostIsExplicit() {
        assertEquals(
            "https://api.anthropic.com",
            environment(ProviderKind.ANTHROPIC)["ANTHROPIC_HOST"],
        )
        assertEquals(
            "https://anthropic-proxy.example.com",
            environment(ProviderKind.ANTHROPIC, baseUrl = "https://anthropic-proxy.example.com/")["ANTHROPIC_HOST"],
        )
    }

    @Test
    fun openRouterHostDropsTheAppSideApiSuffix() {
        // Goose appends `api/v1/chat/completions`; passing our `/api` base would double it.
        assertEquals("https://openrouter.ai", gooseOpenRouterHost("https://openrouter.ai/api"))
        assertEquals("https://openrouter.ai", gooseOpenRouterHost("https://openrouter.ai/api/"))
        assertEquals("https://openrouter.ai", gooseOpenRouterHost("https://openrouter.ai"))
        assertEquals(
            "https://router.example.com/edge",
            gooseOpenRouterHost("https://router.example.com/edge"),
        )
        assertEquals(
            "https://openrouter.ai",
            environment(ProviderKind.LLM_ROUTER)["OPENROUTER_HOST"],
        )
    }

    @Test
    fun customEndpointUsesTheVariableGooseReads() {
        val env = environment(ProviderKind.CUSTOM, baseUrl = "https://api.example.com/v1")
        assertEquals("https://api.example.com/v1", env["OPENAI_BASE_URL"])
        assertNull(env["OPENAI_HOST"])
        // A blank custom URL must not emit an empty host, which Goose would use verbatim.
        val blank = environment(ProviderKind.CUSTOM, baseUrl = "   ")
        assertFalse(blank.containsKey("OPENAI_BASE_URL"))
    }

    @Test
    fun kimiUsesTheInternationalOpenAiBaseUrl() {
        // Goose's shipped moonshot default is the China Mainland endpoint.
        assertEquals("https://api.moonshot.ai/v1", gooseKimiBaseUrl("https://api.moonshot.ai/anthropic"))
        assertEquals("https://api.moonshot.ai/v1", gooseKimiBaseUrl("https://api.moonshot.ai/anthropic/"))
        assertEquals("https://api.moonshot.ai/v1", gooseKimiBaseUrl("https://api.moonshot.ai/v1"))
        assertEquals("https://api.moonshot.cn/v1", gooseKimiBaseUrl("https://api.moonshot.cn/anthropic"))
        assertEquals(
            "https://api.moonshot.ai/v1",
            environment(ProviderKind.KIMI)["MOONSHOT_BASE_URL"],
        )
    }

    @Test
    fun providersWithFixedGooseEndpointsEmitNoOverride() {
        // DeepSeek and NVIDIA carry a literal base URL in their Goose definition and expose no
        // override variable, so inventing one would be dead configuration.
        assertEquals(emptyMap<String, String>(), gooseEndpointEnvironment(ProviderProfile(ProviderKind.DEEPSEEK)))
        assertEquals(emptyMap<String, String>(), gooseEndpointEnvironment(ProviderProfile(ProviderKind.NVIDIA_NIM)))
    }

    // --- model and session settings ----------------------------------------------------------

    @Test
    fun modelIsForwardedVerbatim() {
        assertEquals("deepseek-flash", environment(ProviderKind.DEEPSEEK)["GOOSE_MODEL"])
        assertEquals("kimi-k2.6", environment(ProviderKind.KIMI)["GOOSE_MODEL"])
        assertEquals(
            "qwen/qwen2.5-coder-32b-instruct",
            environment(ProviderKind.NVIDIA_NIM)["GOOSE_MODEL"],
        )
        assertEquals(
            "gpt-4o-mini",
            environment(ProviderKind.CUSTOM, baseUrl = "https://api.example.com/v1", model = "gpt-4o-mini")["GOOSE_MODEL"],
        )
    }

    @Test
    fun approvalAndLoopBoundsAreUnchanged() {
        val env = environment(ProviderKind.ANTHROPIC)
        assertEquals("approve", env["GOOSE_MODE"])
        assertEquals("25", env["GOOSE_MAX_TURNS"])
        assertEquals("false", env["GOOSE_TELEMETRY_ENABLED"])
        assertEquals("1", env["GOOSE_DISABLE_KEYRING"])
        assertEquals("true", env["GOOSE_DISABLE_SESSION_NAMING"])
    }

    @Test
    fun providersOutsideTheGooseSetFallBackToAnthropicSafely() {
        // Goose is never offered these kinds; a fallback must still produce a coherent session
        // rather than a half-populated environment.
        listOf(ProviderKind.CLAUDE, ProviderKind.FREE_LLM_API, ProviderKind.OPENCODE_ZEN).forEach { kind ->
            val env = environment(kind)
            assertEquals("anthropic", env["GOOSE_PROVIDER"])
            assertEquals("sk-test-secret", env["ANTHROPIC_API_KEY"])
            assertNull(env["GOOSE_PROVIDER__API_KEY"])
        }
    }

    // --- credential failure classification ---------------------------------------------------

    @Test
    fun missingKeyIsNotReportedAsARejectedKey() {
        // The exact shape Goose emits when no credential reached the process.
        val message = "Required API key DEEPSEEK_API_KEY is not set. " +
            "Configure it via `goose configure` or set the DEEPSEEK_API_KEY environment variable."
        assertEquals(GooseCredentialFailure.MISSING_KEY, gooseCredentialFailure(message))
    }

    @Test
    fun declarativeProviderMissingKeyIsMissing() {
        assertEquals(
            GooseCredentialFailure.MISSING_KEY,
            gooseCredentialFailure("missing required key OPENAI_API_KEY: not found"),
        )
    }

    @Test
    fun rejectedKeyIsRecognised() {
        listOf(
            "Authentication failed: invalid api key",
            "Provider returned HTTP 401",
            "Provider returned HTTP 403",
            "user not found",
            "Incorrect API key provided",
        ).forEach { message ->
            assertEquals(message, GooseCredentialFailure.REJECTED_KEY, gooseCredentialFailure(message))
        }
    }

    @Test
    fun missingKeyWinsWhenTheMessageAlsoMentionsApiKeys() {
        // Goose's missing-key text contains "API key"; classification must not stop at that word.
        assertEquals(
            GooseCredentialFailure.MISSING_KEY,
            gooseCredentialFailure("API key is not configured for provider custom_deepseek"),
        )
    }

    @Test
    fun unrelatedFailuresAreNotCredentialFailures() {
        listOf(
            "Session not found",
            "Goose is not installed. Open Settings → Coding agent to install it.",
            "Goose runtime exited with code 1",
            "Stopped by user",
            "",
        ).forEach { message ->
            assertEquals(message, GooseCredentialFailure.NONE, gooseCredentialFailure(message))
        }
    }

    @Test
    fun theTwoCredentialFailureModesAreDistinct() {
        val missing = gooseCredentialFailure("Required API key ANTHROPIC_API_KEY is not set")
        val rejected = gooseCredentialFailure("Authentication failed: invalid api key")
        assertTrue(missing != rejected)
        assertEquals(GooseCredentialFailure.MISSING_KEY, missing)
        assertEquals(GooseCredentialFailure.REJECTED_KEY, rejected)
    }
}
