package com.mobileharness.code.runtime

import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import org.json.JSONObject
import java.util.Locale

/**
 * Pure Agent Client Protocol (ACP) helpers for Goose, with no Android dependencies.
 *
 * Goose speaks ACP as JSON-RPC 2.0 over newline-delimited JSON on stdin/stdout when launched as
 * `goose acp`. This file owns the wire format (request building + event parsing) so the bridge
 * stays small and the protocol is unit-testable without a device.
 *
 * Flow (verified against Goose's ACP client contract):
 *   initialize → session/new → session/prompt, consuming `session/update` notifications
 *   (`agent_message_chunk`, `tool_call`, `usage_update`) and answering server-initiated
 *   `session/request_permission` requests; the terminal `session/prompt` response carries
 *   `stopReason` + `usage`. `session/cancel` is a fire-and-forget notification.
 */
object GooseAcp {
    const val METHOD_INITIALIZE = "initialize"
    const val METHOD_SESSION_NEW = "session/new"
    const val METHOD_SESSION_PROMPT = "session/prompt"
    const val METHOD_SESSION_CANCEL = "session/cancel"

    const val NOTIFICATION_SESSION_UPDATE = "session/update"
    const val REQUEST_SESSION_PERMISSION = "session/request_permission"

    const val UPDATE_AGENT_MESSAGE_CHUNK = "agent_message_chunk"
    const val UPDATE_TOOL_CALL = "tool_call"
    const val UPDATE_TOOL_CALL_UPDATE = "tool_call_update"
    const val UPDATE_USAGE = "usage_update"

    /** Tool-name keys Goose may place in a permission request's `toolCall` payload. */
    private val TOOL_NAME_KEYS = listOf("toolName", "title", "kind")

    // ------------------------------------------------------------------ requests

    fun buildRequest(id: Long, method: String, params: JSONObject): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
            .toString()

    fun buildNotification(method: String, params: JSONObject): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", method)
            .put("params", params)
            .toString()

    fun buildInitialize(id: Long, clientName: String, clientVersion: String): String = buildRequest(
        id,
        METHOD_INITIALIZE,
        JSONObject()
            .put("protocolVersion", 1)
            .put("clientInfo", JSONObject().put("name", clientName).put("version", clientVersion))
            // Do not advertise client-side filesystem/terminal delegation: Goose runs its own
            // developer tools against the bind-mounted workspace, and every mutating tool call is
            // surfaced to the app's unified approval system through session/request_permission.
            .put(
                "clientCapabilities",
                JSONObject()
                    .put("fs", JSONObject().put("readTextFile", false).put("writeTextFile", false))
                    .put("terminal", false),
            ),
    )

    fun buildSessionNew(id: Long, cwd: String): String = buildRequest(
        id,
        METHOD_SESSION_NEW,
        JSONObject().put("cwd", cwd).put("mcpServers", org.json.JSONArray()),
    )

    fun buildSessionPrompt(id: Long, sessionId: String, text: String): String = buildRequest(
        id,
        METHOD_SESSION_PROMPT,
        JSONObject()
            .put("sessionId", sessionId)
            .put(
                "prompt",
                org.json.JSONArray().put(JSONObject().put("type", "text").put("text", text)),
            ),
    )

    fun buildCancel(sessionId: String): String = buildNotification(
        METHOD_SESSION_CANCEL,
        JSONObject().put("sessionId", sessionId),
    )

    /** Client answer to a server-initiated `session/request_permission`. */
    fun buildPermissionResponse(id: Long, allow: Boolean, options: List<GoosePermissionOption>): String {
        val optionId = selectOption(options, allow)
        val result = if (optionId == null) {
            JSONObject().put("outcome", "cancelled")
        } else {
            JSONObject().put("outcome", "selected").put("optionId", optionId)
        }
        return JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString()
    }

    // ------------------------------------------------------------------ parsing

    /** True when the line is a JSON-RPC response (has an id and no method). */
    fun isResponse(message: JSONObject): Boolean =
        message.has("id") && !message.has("method")

    /** True when the line is a server-initiated request (has both an id and a method). */
    fun isRequest(message: JSONObject): Boolean =
        message.has("id") && message.has("method")

    fun isNotification(message: JSONObject): Boolean =
        !message.has("id") && message.has("method")

    /** Returns the `session/update` notification's `sessionUpdate` kind, or null. */
    fun sessionUpdateKind(message: JSONObject): String? {
        if (message.optString("method") != NOTIFICATION_SESSION_UPDATE) return null
        val update = message.optJSONObject("params")?.optJSONObject("update") ?: return null
        return update.optString("sessionUpdate").ifBlank { null }
    }

    /** Streaming assistant text from an `agent_message_chunk` update. */
    fun chunkText(update: JSONObject): String {
        val content = update.optJSONObject("content") ?: return ""
        return content.optString("text")
    }

    data class GooseToolCall(val name: String, val input: JSONObject)

    /** Tool name + raw input from a `tool_call` update. */
    fun toolCall(update: JSONObject): GooseToolCall? {
        val meta = update.optJSONObject("_meta")?.optJSONObject("goose")?.optJSONObject("toolCall")
        val name = TOOL_NAME_KEYS.mapNotNull { key ->
            meta?.optString(key).takeUnless { it.isNullOrBlank() }
                ?: update.optString(key).takeUnless { it.isBlank() }
        }.firstOrNull() ?: return null
        val input = update.optJSONObject("rawInput")
            ?: update.optJSONObject("input")
            ?: JSONObject()
        return GooseToolCall(name, input)
    }

    data class GooseUsage(
        val totalTokens: Long?,
        val inputTokens: Long?,
        val outputTokens: Long?,
        val contextWindow: Long?,
    )

    fun usage(update: JSONObject): GooseUsage? {
        val hasAny = listOf("totalTokens", "inputTokens", "outputTokens", "used", "size").any(update::has)
        if (!hasAny) return null
        fun long(name: String): Long? = if (update.has(name) && !update.isNull(name)) update.optLong(name) else null
        return GooseUsage(
            totalTokens = long("totalTokens"),
            inputTokens = long("inputTokens"),
            outputTokens = long("outputTokens"),
            contextWindow = long("size").takeIf { it != null && it > 0 },
        )
    }

    data class GoosePermissionRequest(val toolName: String, val input: JSONObject, val options: List<GoosePermissionOption>)

    /** Server-initiated `session/request_permission` payload (tool name, input and options). */
    fun permissionRequest(message: JSONObject): GoosePermissionRequest? {
        if (message.optString("method") != REQUEST_SESSION_PERMISSION) return null
        val params = message.optJSONObject("params") ?: return null
        val toolCall = params.optJSONObject("toolCall") ?: return null
        val tool = toolCall(toolCall) ?: GooseToolCall("tool", JSONObject())
        val optionsArray = params.optJSONArray("options")
        val options = buildList {
            if (optionsArray == null) return@buildList
            for (index in 0 until optionsArray.length()) {
                optionsArray.optJSONObject(index)?.let { add(it) }
            }
        }.map { GoosePermissionOption(it.optString("kind"), it.optString("optionId")) }
        return GoosePermissionRequest(tool.name, tool.input, options)
    }

    data class GoosePromptResult(val stopReason: String?, val usage: JSONObject?)

    /** Terminal `session/prompt` response's `result` (stopReason + usage). */
    fun promptResult(message: JSONObject): GoosePromptResult? {
        val result = message.optJSONObject("result") ?: return null
        val usage = result.optJSONObject("usage")
        return GoosePromptResult(
            stopReason = result.optString("stopReason").ifBlank { null },
            usage = usage,
        )
    }

    /** Non-blank JSON-RPC error message, or null. */
    fun errorMessage(message: JSONObject): String? =
        message.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------------------ approval

    data class GoosePermissionOption(val kind: String, val optionId: String)

    /**
     * Picks the safest option id for an allow/deny decision. On allow it prefers `allow_once`
     * (never a blanket "always allow"); on deny it prefers `reject_once`. Returns null when no
     * matching option exists (the bridge then answers `outcome: cancelled`).
     */
    fun selectOption(options: List<GoosePermissionOption>, allow: Boolean): String? {
        if (allow) {
            return options.firstOrNull { it.kind == "allow_once" }?.optionId
                ?: options.firstOrNull { "allow" in it.kind }?.optionId
        }
        return options.firstOrNull { it.kind == "reject_once" }?.optionId
            ?: options.firstOrNull { "reject" in it.kind }?.optionId
    }
}

/** Goose's built-in OpenRouter host. Goose appends `api/v1/chat/completions` to it. */
internal const val GOOSE_OPENROUTER_HOST = "https://openrouter.ai"

/** Goose's built-in Anthropic host. */
internal const val GOOSE_ANTHROPIC_HOST = "https://api.anthropic.com"

/** International Moonshot (Kimi) host; Goose's shipped default points at the China Mainland one. */
internal const val GOOSE_MOONSHOT_INTERNATIONAL_HOST = "https://api.moonshot.ai"

/**
 * Provider-registry key Goose resolves `GOOSE_PROVIDER` against.
 *
 * These are the exact identifiers Goose registers, verified against the provider definitions
 * shipped in Goose v1.61.1 (the version this app pins): the declarative providers register the
 * JSON `name` field verbatim (`provider_registry.rs`, `entries.insert(config.name.clone(), …)`),
 * and the built-in providers use their lowercase engine names. DeepSeek is registered as
 * `custom_deepseek`, *not* `deepseek` (`deepseek.json` → `"name": "custom_deepseek"`).
 */
fun gooseProviderName(kind: ProviderKind): String = when (kind) {
    ProviderKind.ANTHROPIC -> "anthropic"
    ProviderKind.LLM_ROUTER -> "openrouter"
    ProviderKind.DEEPSEEK -> "custom_deepseek"
    ProviderKind.KIMI -> "moonshot"
    ProviderKind.NVIDIA_NIM -> "nvidia"
    ProviderKind.CUSTOM -> "openai"
    else -> "anthropic"
}

/**
 * Environment variable Goose reads this provider's credential from.
 *
 * Goose resolves a credential by looking up the key name the provider declares and reading the
 * environment variable of that name (`Config::get_secret` → `env::var(key.to_uppercase())`). There
 * is no generic `GOOSE_PROVIDER__API_KEY` lookup anywhere in Goose, so a key stored there is never
 * seen and every provider fails with "Required API key … is not set".
 */
fun gooseApiKeyVariable(kind: ProviderKind): String = when (kind) {
    ProviderKind.ANTHROPIC -> "ANTHROPIC_API_KEY"
    ProviderKind.LLM_ROUTER -> "OPENROUTER_API_KEY"
    ProviderKind.DEEPSEEK -> "DEEPSEEK_API_KEY"
    ProviderKind.KIMI -> "MOONSHOT_API_KEY"
    ProviderKind.NVIDIA_NIM -> "NVIDIA_API_KEY"
    ProviderKind.CUSTOM -> "OPENAI_API_KEY"
    else -> "ANTHROPIC_API_KEY"
}

/**
 * Endpoint overrides, keyed by the variable Goose actually reads for each provider.
 *
 * Base URLs are converted to Goose's own convention rather than passed through:
 *  - OpenRouter: Goose appends `api/v1/chat/completions` to the host, so our `/api` suffix is
 *    stripped (otherwise the request would go to `/api/api/v1/...`).
 *  - Kimi: Goose's moonshot definition points at `https://api.moonshot.cn/v1/chat/completions`;
 *    `MOONSHOT_BASE_URL` moves it to the matching international `…/v1` endpoint.
 *  - DeepSeek and NVIDIA ship a fixed base URL in their Goose definition and expose no override,
 *    so no endpoint variable is emitted for them.
 */
fun gooseEndpointEnvironment(profile: ProviderProfile): Map<String, String> = when (profile.kind) {
    ProviderKind.ANTHROPIC ->
        mapOf("ANTHROPIC_HOST" to profile.resolvedBaseUrl.trim().trimEnd('/').ifBlank { GOOSE_ANTHROPIC_HOST })
    ProviderKind.LLM_ROUTER ->
        mapOf("OPENROUTER_HOST" to gooseOpenRouterHost(profile.resolvedBaseUrl))
    ProviderKind.KIMI ->
        mapOf("MOONSHOT_BASE_URL" to gooseKimiBaseUrl(profile.resolvedBaseUrl))
    ProviderKind.CUSTOM -> {
        val baseUrl = profile.resolvedBaseUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) emptyMap() else mapOf("OPENAI_BASE_URL" to baseUrl)
    }
    ProviderKind.DEEPSEEK, ProviderKind.NVIDIA_NIM -> emptyMap()
    else -> emptyMap()
}

/** Strips the app-side `/api` suffix so Goose builds `<host>/api/v1/chat/completions`. */
internal fun gooseOpenRouterHost(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/')
    val host = if (trimmed.endsWith("/api")) trimmed.removeSuffix("/api").trimEnd('/') else trimmed
    return host.ifBlank { GOOSE_OPENROUTER_HOST }
}

/**
 * OpenAI-style Kimi endpoint for `MOONSHOT_BASE_URL`. The app stores Kimi as an Anthropic-compatible
 * `…/anthropic` URL; Goose's moonshot provider is OpenAI-engine, so the `/anthropic` segment is
 * dropped and a `/v1` base path is used (Goose appends `chat/completions` to a version segment).
 */
internal fun gooseKimiBaseUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/')
    val withoutAnthropic = trimmed.removeSuffix("/anthropic").trimEnd('/')
    val host = withoutAnthropic.ifBlank { GOOSE_MOONSHOT_INTERNATIONAL_HOST }
    return if (host.endsWith("/v1")) host else "$host/v1"
}

/**
 * Provider environment for a Goose session: `GOOSE_PROVIDER`/`GOOSE_MODEL` select the provider and
 * model, the credential goes into the provider-specific variable Goose reads, and endpoint
 * overrides use the matching Goose variable. The secret is never written to a plaintext config file.
 */
fun gooseProviderEnvironment(profile: ProviderProfile, secret: String): Map<String, String> {
    val environment = linkedMapOf(
        "GOOSE_PROVIDER" to gooseProviderName(profile.kind),
        "GOOSE_MODEL" to profile.model,
        gooseApiKeyVariable(profile.kind) to secret,
        // Fail-closed approvals: route every tool call through the app's unified permission system.
        "GOOSE_MODE" to "approve",
        // Bound the autonomous loop the same way the other CLIs do (Claude Code uses --max-turns 25).
        "GOOSE_MAX_TURNS" to "25",
        "GOOSE_TELEMETRY_ENABLED" to "false",
        "GOOSE_DISABLE_KEYRING" to "1",
        "GOOSE_DISABLE_SESSION_NAMING" to "true",
    )
    environment.putAll(gooseEndpointEnvironment(profile))
    return environment
}

/** Why Goose refused a session, as far as credentials are concerned. */
enum class GooseCredentialFailure {
    /** No credential reached Goose: the provider was never given a key. */
    MISSING_KEY,

    /** A credential was supplied and the provider rejected it. */
    REJECTED_KEY,

    /** The failure is not credential-related. */
    NONE,
}

/**
 * Classifies Goose's credential diagnostics so the two failure modes are never conflated.
 *
 * Goose reports a missing credential as "Required API key … is not set" (or, for declarative
 * providers, "missing required key …"). Blaming the saved key for that would be wrong — the key
 * simply never arrived. Missing-key markers are therefore checked *before* rejection markers,
 * because a rejection message may also contain the words "api key".
 */
fun gooseCredentialFailure(message: String): GooseCredentialFailure {
    val text = message.lowercase(Locale.ROOT)
    if (text.isBlank()) return GooseCredentialFailure.NONE
    val missingMarkers = listOf(
        "is not set",
        "not configured",
        "missing required key",
        "required api key",
        "no api key",
        "api key is required",
    )
    if (missingMarkers.any(text::contains)) return GooseCredentialFailure.MISSING_KEY
    val rejectedMarkers = listOf(
        "user not found",
        "authentication",
        "invalid api key",
        "incorrect api key",
        "unauthorized",
        "api key",
        "http 401",
        "http 403",
    )
    if (rejectedMarkers.any(text::contains)) return GooseCredentialFailure.REJECTED_KEY
    return GooseCredentialFailure.NONE
}
