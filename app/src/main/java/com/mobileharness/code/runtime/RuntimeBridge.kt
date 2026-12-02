package com.mobileharness.code.runtime

import com.mobileharness.code.model.ChatMessage
import com.mobileharness.code.model.ChangeItem
import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.model.ProjectKind
import com.mobileharness.code.model.providerProtocolForAgent
import com.mobileharness.code.model.RecoveryDecision
import com.mobileharness.code.model.RuntimeEvent
import com.mobileharness.code.model.RuntimeRecoveryContext
import com.mobileharness.code.model.RuntimeRecoveryProfile
import com.mobileharness.code.model.ToolRequest
import kotlinx.coroutines.flow.Flow

data class RuntimeLaunchConfig(
    val executable: String,
    val arguments: List<String>,
    val environment: Map<String, String>,
)

interface RuntimeBridge {
    val events: Flow<RuntimeEvent>
    val recoveryProfile: RuntimeRecoveryProfile
    suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String
    fun recoveryContext(sessionId: String, projectId: String): RuntimeRecoveryContext?
    suspend fun recover(action: RecoveryAction, decision: RecoveryDecision): Boolean = false
    suspend fun respondToApproval(request: ToolRequest, approved: Boolean)
    suspend fun stopSession(sessionId: String)
    suspend fun stopActiveSession()
    suspend fun undoLastChanges(projectId: String): Boolean
    suspend fun acceptLastChanges(projectId: String)
    suspend fun loadPendingChanges(projectId: String): List<ChangeItem>
    suspend fun undoFileChange(projectId: String, path: String): Boolean
    suspend fun acceptFileChange(projectId: String, path: String): Boolean
}

/** Keeps recent context while preventing an old chat from becoming an unbounded prompt allocation. */
internal fun List<ChatMessage>.recentWithinCharacterBudget(maxCharacters: Int): List<ChatMessage> {
    if (maxCharacters <= 0 || isEmpty()) return emptyList()
    var remaining = maxCharacters
    val selected = ArrayDeque<ChatMessage>()
    for (message in asReversed()) {
        if (remaining <= 0) break
        val text = if (message.text.length <= remaining) message.text else message.text.takeLast(remaining)
        selected.addFirst(message.copy(text = text))
        remaining -= text.length
        if (text.length < message.text.length) break
    }
    return selected.toList()
}

/**
 * Self-hosted Custom API servers (llama.cpp, LM Studio, Strata…) often need no key, but the agent
 * CLIs refuse to start without one. Send a harmless placeholder that such servers ignore.
 */
internal fun localServerPlaceholderKey(profile: ProviderProfile): String =
    if (profile.kind == com.mobileharness.code.model.ProviderKind.CUSTOM) "no-key-required" else ""

object RuntimeLaunchConfigBuilder {
    /**
     * @param customHeaders headers to add to the CLI's own API requests. Passed in rather than read
     *   from [ProviderProfile] because a header value can carry a token, and a profile is handed to
     *   other agents by the orchestrator; the caller resolves them from the encrypted store.
     * @param sessionSeed project id used to derive the OpenCode Go session id. Go requires an
     *   `x-opencode-session` header on every inference call; deriving it from the project keeps it
     *   stable across turns so Go's routing and prompt cache stay warm.
     */
    fun build(
        profile: ProviderProfile,
        authToken: String? = null,
        localGatewayUrl: String? = null,
        customHeaders: Map<String, String> = emptyMap(),
        sessionSeed: String = "",
    ): RuntimeLaunchConfig {
        val environment = linkedMapOf(
            "DISABLE_AUTOUPDATER" to "1",
            // Skip telemetry, error reporting and other background network calls. Each one costs
            // noticeable startup time inside PRoot, and none are needed on device.
            "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC" to "1",
            "DISABLE_TELEMETRY" to "1",
            "DISABLE_ERROR_REPORTING" to "1",
        )
        when (providerProtocolForAgent(profile, AgentKind.CLAUDE_CODE)) {
            com.mobileharness.code.model.ProviderProtocol.CLAUDE_LOGIN -> {
                require(!authToken.isNullOrBlank()) { "Enter a Claude subscription token first" }
                environment["CLAUDE_CODE_OAUTH_TOKEN"] = authToken
                // Claude Code gives API-key variables precedence over OAuth. Explicitly
                // clear them so a previous API provider can never shadow this token.
                environment["ANTHROPIC_API_KEY"] = ""
                environment["ANTHROPIC_AUTH_TOKEN"] = ""
            }
            com.mobileharness.code.model.ProviderProtocol.ANTHROPIC -> {
                environment["ANTHROPIC_BASE_URL"] = profile.baseUrl.trimEnd('/')
                environment["ANTHROPIC_MODEL"] = profile.model
            }
            com.mobileharness.code.model.ProviderProtocol.ANTHROPIC_GATEWAY -> {
                // Claude Code appends /v1/messages itself; accept base URLs entered with or
                // without /v1 so the agent hits the same endpoint as Test connection.
                environment["ANTHROPIC_BASE_URL"] = profile.baseUrl.trim().trimEnd('/').removeSuffix("/v1")
                environment["ANTHROPIC_MODEL"] = profile.model
            }
            com.mobileharness.code.model.ProviderProtocol.OPENROUTER -> {
                environment["ANTHROPIC_BASE_URL"] = (localGatewayUrl ?: profile.resolvedBaseUrl).trimEnd('/')
                environment["ANTHROPIC_MODEL"] = profile.model
            }
            com.mobileharness.code.model.ProviderProtocol.OPENAI_RESPONSES,
            com.mobileharness.code.model.ProviderProtocol.OPENAI_CHAT,
            -> {
                require(!localGatewayUrl.isNullOrBlank()) { "A local format gateway is required for this provider" }
                environment["ANTHROPIC_BASE_URL"] = localGatewayUrl.trimEnd('/')
                environment["ANTHROPIC_MODEL"] = "claude-sonnet-4-6"
            }
        }
        val runtimeModel = environment["ANTHROPIC_MODEL"] ?: profile.model
        if (profile.kind.protocol != com.mobileharness.code.model.ProviderProtocol.CLAUDE_LOGIN) {
            environment["ANTHROPIC_DEFAULT_OPUS_MODEL"] = runtimeModel
            environment["ANTHROPIC_DEFAULT_SONNET_MODEL"] = runtimeModel
            environment["ANTHROPIC_DEFAULT_HAIKU_MODEL"] = runtimeModel
            environment["ANTHROPIC_SMALL_MODEL"] = runtimeModel
            environment["ANTHROPIC_FAST_MODEL"] = runtimeModel
            environment["CLAUDE_CODE_SUBAGENT_MODEL"] = runtimeModel
            environment["CLAUDE_CODE_ENABLE_GATEWAY_MODEL_DISCOVERY"] = "1"
            environment["CLAUDE_CODE_DISABLE_TOKEN_COUNTING"] = "1"
            environment["DISABLE_TELEMETRY"] = "1"
            if (!authToken.isNullOrBlank()) {
                environment["ANTHROPIC_AUTH_TOKEN"] = authToken
                if (profile.kind == com.mobileharness.code.model.ProviderKind.LLM_ROUTER) {
                    environment["ANTHROPIC_API_KEY"] = ""
                    environment["OPENROUTER_API_KEY"] = authToken
                } else {
                    environment["ANTHROPIC_API_KEY"] = authToken
                }
            }
        }
        // Custom headers travel with the CLI's own API requests, so they are attached only when the
        // endpoint the CLI will actually call is the one the user configured them for. A provider
        // routed through the local format gateway (different host) or a subscription login (no base
        // URL) therefore never receives a token it was not entered for.
        //
        // OpenCode Go's session header joins the same map: it is likewise an app-managed header for
        // the CLI's own API calls, and it goes through the identical origin gate below.
        val goHeaders = com.mobileharness.code.model.openCodeGoAgentHeaders(profile.kind, sessionSeed)
        val launchBaseUrl = environment["ANTHROPIC_BASE_URL"]
        val sameOrigin = launchBaseUrl != null &&
            com.mobileharness.code.model.baseUrlOrigin(launchBaseUrl) ==
            com.mobileharness.code.model.baseUrlOrigin(profile.resolvedBaseUrl)
        if (sameOrigin && (customHeaders.isNotEmpty() || goHeaders.isNotEmpty())) {
            environment[com.mobileharness.code.model.CUSTOM_HEADERS_ENV] =
                com.mobileharness.code.model.formatCustomHeaderLines(customHeaders + goHeaders)
        }
        return RuntimeLaunchConfig(
            executable = "/usr/local/bin/claude",
            arguments = listOf("-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose"),
            environment = environment,
        )
    }
}
