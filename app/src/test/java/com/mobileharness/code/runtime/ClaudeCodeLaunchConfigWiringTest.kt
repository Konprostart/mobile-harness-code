package com.mobileharness.code.runtime

import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Pins the Claude Code environment that is actually handed to the CLI, plus the structural
 * guarantees around it: the three variables that never existed must stay gone, the watchdog must
 * stay wired, and the Goose fix from v1.26.10 must remain untouched.
 */
class ClaudeCodeLaunchConfigWiringTest {

    private val deepSeek = ProviderProfile(ProviderKind.DEEPSEEK)
    private val anthropic = ProviderProfile(ProviderKind.ANTHROPIC)

    private fun build(
        profile: ProviderProfile,
        token: String? = "test-token",
        localGatewayUrl: String? = null,
        effort: String = "",
    ) = RuntimeLaunchConfigBuilder.build(
        profile,
        authToken = token,
        localGatewayUrl = localGatewayUrl,
        reasoningEffort = effort,
    )

    private fun projectFile(relative: String): File? =
        listOf(File("."), File(".."), File("../.."))
            .map { File(it, relative) }
            .firstOrNull { it.isFile }

    private fun main(relative: String): String? =
        projectFile("app/src/main/java/com/mobileharness/code/$relative")?.readText()

    // ── DeepSeek ───────────────────────────────────────────────────────────────────────

    @Test
    fun deepSeekReceivesTheDocumentedRecipe() {
        val env = build(deepSeek, effort = "max").environment

        assertEquals("https://api.deepseek.com/anthropic", env["ANTHROPIC_BASE_URL"])
        assertEquals("deepseek-flash[1m]", env["ANTHROPIC_MODEL"])
        assertEquals("deepseek-flash[1m]", env["ANTHROPIC_DEFAULT_OPUS_MODEL"])
        assertEquals("deepseek-flash[1m]", env["ANTHROPIC_DEFAULT_SONNET_MODEL"])
        assertEquals("deepseek-flash", env["ANTHROPIC_DEFAULT_HAIKU_MODEL"])
        assertEquals("deepseek-flash", env["CLAUDE_CODE_SUBAGENT_MODEL"])
        assertEquals("max", env["CLAUDE_CODE_EFFORT_LEVEL"])
        assertEquals("786432", env["CLAUDE_CODE_AUTO_COMPACT_WINDOW"])
        assertEquals("test-token", env["ANTHROPIC_AUTH_TOKEN"])
        assertEquals("test-token", env["ANTHROPIC_API_KEY"])
    }

    @Test
    fun deepSeekEffortHonoursTheUserButNeverSendsAnUnsupportedLevel() {
        assertEquals("low", build(deepSeek, effort = "low").environment["CLAUDE_CODE_EFFORT_LEVEL"])
        assertEquals("high", build(deepSeek, effort = "").environment["CLAUDE_CODE_EFFORT_LEVEL"])
        // "medium" is a Claude Code level, not a DeepSeek one; it must not reach the API.
        assertEquals("high", build(deepSeek, effort = "medium").environment["CLAUDE_CODE_EFFORT_LEVEL"])
    }

    @Test
    fun theModelFlagAndTheEnvironmentAgree() {
        // `--model` wins over ANTHROPIC_MODEL, so both have to carry the same value or the 1M
        // marker silently stops applying.
        val env = build(deepSeek).environment
        assertEquals(env["ANTHROPIC_MODEL"], env["ANTHROPIC_DEFAULT_OPUS_MODEL"])
        assertTrue(env["ANTHROPIC_MODEL"]!!.endsWith("[1m]"))
    }

    // ── Anthropic ─────────────────────────────────────────────────────────────────────

    @Test
    fun officialAnthropicUsesTheApiKeyHeaderOnly() {
        val env = build(anthropic).environment

        assertEquals("https://api.anthropic.com", env["ANTHROPIC_BASE_URL"])
        assertEquals("claude-sonnet-4-6", env["ANTHROPIC_MODEL"])
        assertEquals("test-token", env["ANTHROPIC_API_KEY"])
        // The documented API-key path is X-Api-Key. Setting the auth token too would turn the
        // credential into an Authorization: Bearer value, which is the OAuth path.
        assertNull(env["ANTHROPIC_AUTH_TOKEN"])
    }

    @Test
    fun officialAnthropicKeepsItsModelVerbatim() {
        val env = build(anthropic).environment
        assertFalse(env["ANTHROPIC_MODEL"]!!.contains("[1m]"))
        assertFalse(env["ANTHROPIC_DEFAULT_HAIKU_MODEL"]!!.contains("[1m]"))
        assertEquals("claude-sonnet-4-6", env["ANTHROPIC_DEFAULT_HAIKU_MODEL"])
    }

    @Test
    fun officialAnthropicSkipsGatewayModelDiscovery() {
        // There is no gateway in front of the Anthropic API, so discovery would only be a request.
        assertNull(build(anthropic).environment["CLAUDE_CODE_ENABLE_GATEWAY_MODEL_DISCOVERY"])
    }

    // ── Variables that do not exist ───────────────────────────────────────────────────

    @Test
    fun variablesClaudeCodeDoesNotReadAreNeverSet() {
        val profiles = listOf(
            deepSeek,
            anthropic,
            ProviderProfile(ProviderKind.KIMI),
            ProviderProfile(ProviderKind.LLM_ROUTER),
            ProviderProfile(ProviderKind.OPENCODE_GO),
            ProviderProfile(ProviderKind.CUSTOM, "https://example.test/anthropic", "model-a"),
        )
        for (profile in profiles) {
            val env = build(profile).environment
            assertNull("ANTHROPIC_SMALL_MODEL must not be set for $profile", env["ANTHROPIC_SMALL_MODEL"])
            assertNull("ANTHROPIC_FAST_MODEL must not be set for $profile", env["ANTHROPIC_FAST_MODEL"])
            assertNull(
                "CLAUDE_CODE_DISABLE_TOKEN_COUNTING must not be set for $profile",
                env["CLAUDE_CODE_DISABLE_TOKEN_COUNTING"],
            )
        }
    }

    // ── Other providers are untouched ─────────────────────────────────────────────────

    @Test
    fun kimiKeepsItsEndpointAndBothCredentialHeaders() {
        val env = build(ProviderProfile(ProviderKind.KIMI)).environment
        assertEquals("https://api.moonshot.ai/anthropic", env["ANTHROPIC_BASE_URL"])
        assertEquals("kimi-k2.6", env["ANTHROPIC_MODEL"])
        assertEquals("test-token", env["ANTHROPIC_AUTH_TOKEN"])
        assertEquals("test-token", env["ANTHROPIC_API_KEY"])
    }

    @Test
    fun openCodeGoKeepsItsEndpointAndSessionHeader() {
        val env = build(ProviderProfile(ProviderKind.OPENCODE_GO)).environment
        assertEquals("https://opencode.ai/inference/go/anthropic", env["ANTHROPIC_BASE_URL"])
        assertEquals("deepseek-v4.1-flash", env["ANTHROPIC_MODEL"])
    }

    @Test
    fun openRouterStillUsesItsOwnKeyAndNoDuplicatedApiKey() {
        val env = build(ProviderProfile(ProviderKind.LLM_ROUTER), token = "router-token").environment
        assertEquals("router-token", env["ANTHROPIC_AUTH_TOKEN"])
        assertEquals("", env["ANTHROPIC_API_KEY"])
        assertEquals("router-token", env["OPENROUTER_API_KEY"])
    }

    @Test
    fun theClaudeSubscriptionPathIsUnchanged() {
        val env = build(ProviderProfile(ProviderKind.CLAUDE), token = "sub-token").environment
        assertEquals("sub-token", env["CLAUDE_CODE_OAUTH_TOKEN"])
        assertEquals("", env["ANTHROPIC_API_KEY"])
        assertEquals("", env["ANTHROPIC_AUTH_TOKEN"])
        assertNull(env["ANTHROPIC_BASE_URL"])
        // No API-key model aliases for a subscription login.
        assertNull(env["ANTHROPIC_MODEL"])
    }

    @Test
    fun noProviderOtherThanDeepSeekEverSeesTheOneMillionMarker() {
        val others = listOf(
            ProviderProfile(ProviderKind.ANTHROPIC),
            ProviderProfile(ProviderKind.KIMI),
            ProviderProfile(ProviderKind.OPENCODE_GO),
            ProviderProfile(ProviderKind.CUSTOM, "https://example.test/anthropic", "model-a"),
        )
        for (profile in others) {
            val env = build(profile).environment
            env.forEach { (key, value) ->
                assertFalse("$key must not carry [1m] for ${profile.kind}", value.contains("[1m]"))
            }
        }
    }

    // ── Structural guarantees ─────────────────────────────────────────────────────────

    @Test
    fun theLaunchBuilderNeverSetsTheRetiredVariables() {
        val source = main("runtime/RuntimeBridge.kt")
        assumeTrue(source != null)
        // Match the assignment form so the explanatory comment that names them does not trip this.
        assertFalse(source!!.contains("environment[\"ANTHROPIC_SMALL_MODEL\"]"))
        assertFalse(source!!.contains("environment[\"ANTHROPIC_FAST_MODEL\"]"))
        assertFalse(source!!.contains("environment[\"CLAUDE_CODE_DISABLE_TOKEN_COUNTING\"]"))
    }

    @Test
    fun theBridgeStillRunsAStallWatchdog() {
        val source = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue(source != null)
        assertTrue(source!!.contains("ClaudeCodeLaunchPolicy.hasStalled"))
        // The stalled process must actually be stopped, not merely reported.
        assertTrue(source!!.contains("throw ProviderSessionException(ClaudeCodeLaunchPolicy.stallMessage"))
    }

    @Test
    fun theBridgePassesTheSavedEffortIntoTheLaunch() {
        val source = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue(source != null)
        assertTrue(source!!.contains("deepSeekReasoningEffort"))
        assertTrue(source!!.contains("reasoningEffort ="))
    }

    @Test
    fun theModelIdSentToTheCliIsTheAliasedOne() {
        val source = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue(source != null)
        // The `--model` argument must come from the launch environment, not the raw profile.
        assertTrue(source!!.contains("launch.environment[\"ANTHROPIC_MODEL\"]"))
    }

    @Test
    fun theGooseFixFromThePreviousReleaseIsUntouched() {
        val goose = main("runtime/GooseAcp.kt")
        assumeTrue(goose != null)
        // Regression guard: the v1.26.10 Goose credential fix must survive this change.
        assertTrue(goose!!.contains("custom_deepseek"))
        assertTrue(goose!!.contains("gooseApiKeyVariable"))
        assertFalse(goose!!.contains("\"GOOSE_PROVIDER__API_KEY\" to"))
        assertFalse(goose!!.contains("\"GOOSE_PROVIDER__HOST\" to"))
    }

    @Test
    fun thePolicyIsIndependentOfAndroid() {
        val source = main("runtime/ClaudeCodeLaunchPolicy.kt")
        assumeTrue(source != null)
        assertFalse(source!!.contains("import android."))
        assertFalse(source!!.contains("android.content"))
        assertFalse(source!!.contains("SharedPreferences"))
    }
}
