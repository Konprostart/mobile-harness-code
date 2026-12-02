package com.mobileharness.code.network

import android.content.Context
import com.mobileharness.code.BuildConfig
import com.mobileharness.code.R
import com.mobileharness.code.data.AppPreferences
import com.mobileharness.code.model.AiAuthType
import com.mobileharness.code.model.DeepSeekProvider
import com.mobileharness.code.model.ProviderProtocol
import com.mobileharness.code.model.openCodeGoHeaders
import com.mobileharness.code.token.TokenUsage
import com.mobileharness.code.token.TokenUsageParser
import com.mobileharness.code.ui.AppStrings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One model advertised by a provider's model list.
 *
 * [contextWindow], [maxOutputTokens] and [supportsVision] are whatever the provider chose to
 * publish (DeepSeek sends `context_window` / `max_output_tokens` / `input_modalities`, OpenRouter
 * sends `context_length` / `architecture`). A null means "the provider did not say", never
 * "unsupported": the app must not invent a number, and it must not claim a model lacks vision
 * merely because the list omitted the field.
 */
data class DiscoveredModel(
    val id: String,
    val displayName: String = id,
    val isFree: Boolean = false,
    val contextWindow: Long? = null,
    val maxOutputTokens: Long? = null,
    val supportsVision: Boolean? = null,
)

sealed interface ModelDiscoveryResult {
    data class Success(val models: List<DiscoveredModel>, val endpoint: String) : ModelDiscoveryResult
    data class Failure(val message: String, val providerMessage: String? = null) : ModelDiscoveryResult
}

sealed interface ConnectionValidation {
    data class Success(val message: String) : ConnectionValidation
    data class Failure(
        val message: String,
        val providerMessage: String? = null,
        val label: String = "Failed",
    ) : ConnectionValidation
}

/** One-shot chat completion result used by the in-app Sidekick assistant. */
sealed interface ChatCompletion {
    data class Success(
        val text: String,
        val reasoning: String? = null,
        /** Metered token usage from the provider response; [TokenUsage.ZERO] when it was not reported. */
        val usage: TokenUsage = TokenUsage.ZERO,
    ) : ChatCompletion
    data class Failure(
        val message: String,
        val kind: CompletionFailureKind = CompletionFailureKind.OTHER,
    ) : ChatCompletion
}

/** A base64-encoded image block for a multimodal completion (no data-URL prefix). */
data class CompletionImage(val mimeType: String, val base64: String)

/** Parsed completion payload: final answer text plus an optional chain-of-thought excerpt. */
internal data class CompletionPayload(val text: String, val reasoning: String?)

/** Anthropic API version header required by the native Messages API and its gateways. */
internal const val ANTHROPIC_VERSION = "2023-06-01"

/**
 * Authentication headers for a provider request. Kept pure and testable so the per-provider
 * contract is explicit: OpenAI-compatible endpoints and OpenRouter take a Bearer token, while
 * Anthropic-family endpoints additionally send `x-api-key` and `anthropic-version` (the headers
 * the native Anthropic Messages API requires).
 */
internal fun buildAuthHeaders(protocol: ProviderProtocol, apiKey: String): List<Pair<String, String>> {
    if (apiKey.isBlank()) return emptyList()
    val headers = mutableListOf("Authorization" to "Bearer $apiKey")
    val anthropicFamily = protocol != ProviderProtocol.OPENROUTER &&
        protocol != ProviderProtocol.OPENAI_CHAT &&
        protocol != ProviderProtocol.OPENAI_RESPONSES
    if (anthropicFamily) {
        headers += "x-api-key" to apiKey
        headers += "anthropic-version" to ANTHROPIC_VERSION
    }
    return headers
}

/**
 * [context] is optional so existing call sites keep compiling; pass the application
 * context to return user-facing messages in the language picked inside the app.
 *
 * [openCodeSessionSeed] supplies the project id OpenCode Go's mandatory `x-opencode-session`
 * header is derived from. It is a lambda rather than a value because the current project changes
 * at runtime; the default reads the last opened project so every call site gets a stable id
 * without threading one through. Tests pass a fixed seed.
 */
class ProviderApiClient(
    private val context: Context? = null,
    private val openCodeSessionSeed: () -> String = {
        context?.let { runCatching { AppPreferences(it).lastProjectId }.getOrNull() }.orEmpty()
    },
) {
    private fun text(@androidx.annotation.StringRes id: Int, fallback: String, vararg args: Any): String =
        context?.let { AppStrings.get(it, id, *args) } ?: fallback

    suspend fun discoverModels(
        baseUrl: String,
        apiKey: String,
        protocol: ProviderProtocol,
        authType: AiAuthType = AiAuthType.API_KEY,
        customHeaders: Map<String, String> = emptyMap(),
    ): ModelDiscoveryResult = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) {
            return@withContext ModelDiscoveryResult.Failure(text(R.string.rt_api_enter_base_url, "Enter a base URL first."))
        }

        var authError = false
        var lastMessage = text(
            R.string.rt_api_no_model_list,
            "This provider did not expose a model list. You can enter a custom model name.",
        )
        var lastProviderMessage: String? = null
        for (endpoint in modelEndpoints(baseUrl, protocol)) {
            // OpenRouter's complete catalog is public. Fetch it anonymously even when
            // OpenRouter is configured through Custom API so an account-scoped key does
            // not reduce discovery to the models allowed by that key's preferences.
            // The saved key is still used for validation and all inference requests.
            val discoveryKey = if (isOpenRouterCatalogEndpoint(endpoint)) "" else apiKey
            val response = request(
                endpoint,
                "GET",
                discoveryKey,
                protocol = protocol,
                authType = authType,
                customHeaders = customHeaders,
            )
            when {
                response.code == 401 || response.code == 403 -> {
                    authError = true
                    lastProviderMessage = providerErrorMessage(response.body)
                }
                response.code in 200..299 -> {
                    val models = chatCapableModels(ModelResponseParser.parse(response.body), endpoint)
                    if (models.isNotEmpty()) return@withContext ModelDiscoveryResult.Success(models, endpoint)
                    lastMessage = text(
                        R.string.rt_api_empty_model_list,
                        "The provider replied, but its model list was empty or unsupported.",
                    )
                }
                response.code > 0 && response.code != 404 -> {
                    lastMessage = friendlyHttpError(response.code)
                    lastProviderMessage = providerErrorMessage(response.body)
                }
                response.error != null -> lastMessage = response.error
            }
        }
        ModelDiscoveryResult.Failure(
            if (authError) {
                text(R.string.rt_api_check_saved_key, "Check the saved API key, then try refreshing again.")
            } else {
                lastMessage
            },
            lastProviderMessage,
        )
    }

    /**
     * NVIDIA's /models lists embedding, reranking, image, speech and safety models alongside chat
     * models, but the coding agents can only use /chat/completions. Hide the ones that cannot work.
     */
    private fun chatCapableModels(models: List<DiscoveredModel>, endpoint: String): List<DiscoveredModel> {
        if (!endpoint.contains("integrate.api.nvidia.com")) return models
        val chat = models.filterNot { model ->
            val id = model.id.lowercase()
            NON_CHAT_NVIDIA_MODEL_MARKERS.any { it in id }
        }
        return chat.ifEmpty { models }
    }

    suspend fun validate(
        baseUrl: String,
        model: String,
        apiKey: String,
        protocol: ProviderProtocol,
        discoveredModels: List<DiscoveredModel>,
        openRouterProviderOrder: String = "",
        openRouterAllowFallbacks: Boolean = true,
        authType: AiAuthType = AiAuthType.API_KEY,
        customHeaders: Map<String, String> = emptyMap(),
        /** DeepSeek thinking effort (`low`/`high`/`max`); ignored for every other provider. */
        reasoningEffort: String? = null,
    ): ConnectionValidation = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || model.isBlank()) {
            return@withContext ConnectionValidation.Failure(text(R.string.rt_api_required_fields, "Base URL, model, and API key are required."))
        }
        val endpoint = messagesEndpoint(baseUrl, protocol)
        val body = validationBody(model, protocol, openRouterProviderOrder, openRouterAllowFallbacks, reasoningEffort)
        // Gateways may need to cold-start a model before returning the first token.
        // A ten-second validation timeout produced false "network" failures even
        // though discovery and the endpoint itself were healthy.
        val response = request(
            endpoint,
            "POST",
            apiKey,
            body,
            protocol,
            connectTimeoutMs = 12_000,
            readTimeoutMs = 45_000,
            authType = authType,
            customHeaders = customHeaders,
        )
        when {
            response.code in 200..299 -> ConnectionValidation.Success(text(R.string.rt_api_connection_verified, "Connection verified."))
            response.code == 401 || response.code == 403 -> ConnectionValidation.Failure(
                text(R.string.rt_api_check_key, "Check this API key or select another saved key."),
                providerErrorMessage(response.body),
                text(R.string.rt_api_label_rejected, "Rejected"),
            )
            response.code == 404 -> ConnectionValidation.Failure(
                text(R.string.rt_api_check_base_url, "Check the Base URL and selected gateway protocol."),
                providerErrorMessage(response.body),
                text(R.string.rt_api_label_endpoint_error, "Endpoint error"),
            )
            response.code == 400 && response.body.contains("model", ignoreCase = true) ->
                ConnectionValidation.Failure(
                    text(R.string.rt_api_refresh_models, "Refresh the model list or select a different model."),
                    providerErrorMessage(response.body),
                    text(R.string.rt_api_label_model_error, "Model error"),
                )
            response.code == 429 -> ConnectionValidation.Failure(
                text(R.string.rt_api_rate_limited_retry, "Wait a moment, then retry or use another API key."),
                providerErrorMessage(response.body),
                text(R.string.rt_api_label_rate_limited, "Rate limited"),
            )
            response.code in 500..599 -> ConnectionValidation.Failure(
                text(R.string.rt_api_provider_unavailable, "The provider is temporarily unavailable. Try again shortly."),
                providerErrorMessage(response.body),
                text(R.string.rt_api_label_provider_error, "Provider error"),
            )
            response.code > 0 -> ConnectionValidation.Failure(
                text(R.string.rt_api_review_settings, "Review the model, protocol, and endpoint settings."),
                providerErrorMessage(response.body),
                text(R.string.rt_api_label_request_failed, "Request failed"),
            )
            response.error?.contains("timeout", ignoreCase = true) == true ||
                response.error?.contains("timed out", ignoreCase = true) == true ->
                ConnectionValidation.Failure(
                    text(R.string.rt_api_check_connection, "Check your connection and try again."),
                    response.error,
                    text(R.string.rt_api_label_timed_out, "Timed out"),
                )
            else -> ConnectionValidation.Failure(
                text(R.string.rt_api_check_internet, "Check your internet connection and provider settings."),
                response.error,
                text(R.string.rt_api_label_network_error, "Network error"),
            )
        }
    }

    /**
     * One-shot chat completion for the Sidekick assistant. Reuses the same wire formats as the
     * coding agents: Anthropic Messages for ANTHROPIC/ANTHROPIC_GATEWAY/OPENROUTER, chat
     * completions for OPENAI_CHAT, and the Responses API for OPENAI_RESPONSES.
     */
    suspend fun complete(
        baseUrl: String,
        model: String,
        apiKey: String,
        protocol: ProviderProtocol,
        systemPrompt: String,
        userMessage: String,
        maxTokens: Int = COMPLETION_MAX_TOKENS,
        images: List<CompletionImage> = emptyList(),
        authType: AiAuthType = AiAuthType.API_KEY,
        cacheEnabled: Boolean = false,
        /** DeepSeek thinking effort (`low`/`high`/`max`); ignored for every other provider. */
        reasoningEffort: String? = null,
    ): ChatCompletion = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || model.isBlank()) {
            return@withContext ChatCompletion.Failure(
                text(R.string.rt_api_required_fields, "Base URL, model, and API key are required."),
            )
        }
        val endpoint = messagesEndpoint(baseUrl, protocol)
        val body = completionBody(model, protocol, systemPrompt, userMessage, maxTokens, images, cacheEnabled, reasoningEffort)
        val response = request(endpoint, "POST", apiKey, body, protocol, connectTimeoutMs = 12_000, readTimeoutMs = 60_000, authType = authType)
        when {
            response.code in 200..299 -> {
                val payload = extractCompletion(response.body, protocol)
                val usage = TokenUsageParser.parse(response.body, protocol)
                ChatCompletion.Success(payload.text, payload.reasoning, usage)
            }
            response.code == 401 || response.code == 403 -> ChatCompletion.Failure(
                text(R.string.rt_api_check_key, "Check this API key or select another saved key."),
                CompletionFailureKind.AUTH,
            )
            response.code == 429 -> ChatCompletion.Failure(
                text(R.string.rt_api_rate_limited_retry, "Wait a moment, then retry or use another API key."),
                CompletionFailureKind.RATE_LIMITED,
            )
            response.code in 500..599 -> ChatCompletion.Failure(
                text(R.string.rt_api_provider_unavailable, "The provider is temporarily unavailable. Try again shortly."),
                CompletionFailureKind.SERVER_ERROR,
            )
            response.code > 0 -> ChatCompletion.Failure(
                text(R.string.rt_api_http_error, "The provider returned HTTP ${response.code}. Check the URL and account access.", response.code),
                classifyCompletionFailure(response.code, response.error),
            )
            else -> ChatCompletion.Failure(
                response.error ?: text(R.string.rt_api_check_internet, "Check your internet connection and provider settings."),
                classifyCompletionFailure(response.code, response.error),
            )
        }
    }

    internal fun completionBody(
        model: String,
        protocol: ProviderProtocol,
        systemPrompt: String,
        userMessage: String,
        maxTokens: Int = COMPLETION_MAX_TOKENS,
        images: List<CompletionImage> = emptyList(),
        cacheEnabled: Boolean = false,
        reasoningEffort: String? = null,
    ): String {
        val safeImages = images.filter { it.mimeType.isNotBlank() && it.base64.isNotBlank() }
        return when (protocol) {
            ProviderProtocol.OPENAI_CHAT -> chatCompletionBody(model, systemPrompt, userMessage, maxTokens, safeImages)
            ProviderProtocol.OPENAI_RESPONSES -> responsesBody(model, systemPrompt, userMessage, safeImages)
            else -> anthropicMessagesBody(model, systemPrompt, userMessage, maxTokens, safeImages, cacheEnabled, reasoningEffort)
        }
    }

    /** Anthropic Messages: image blocks precede a trailing text block inside `content`. */
    private fun anthropicMessagesBody(
        model: String,
        systemPrompt: String,
        userMessage: String,
        maxTokens: Int,
        images: List<CompletionImage>,
        cacheEnabled: Boolean,
        reasoningEffort: String? = null,
    ): String {
        val content: Any = if (images.isEmpty()) {
            userMessage
        } else {
            val blocks = JSONArray()
            for (image in images) {
                blocks.put(
                    JSONObject()
                        .put("type", "image")
                        .put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", image.mimeType)
                                .put("data", image.base64),
                        ),
                )
            }
            blocks.put(JSONObject().put("type", "text").put("text", userMessage))
            blocks
        }
        // Prompt caching (Anthropic): mark the stable system prompt as cacheable so repeat turns
        // reuse it. Only applied when the caller enabled it for a caching-capable provider; a
        // plain string system prompt is otherwise unchanged.
        val system: Any = if (cacheEnabled && systemPrompt.isNotBlank()) {
            JSONArray().put(
                JSONObject()
                    .put("type", "text")
                    .put("text", systemPrompt)
                    .put("cache_control", JSONObject().put("type", "ephemeral")),
            )
        } else {
            systemPrompt
        }
        return JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            // DeepSeek's Anthropic-format thinking-effort control. It is omitted entirely when the
            // caller passes nothing, so Anthropic itself and the other gateways see the exact same
            // body they saw before this parameter existed.
            .apply { DeepSeekProvider.outputConfig(reasoningEffort)?.let { put("output_config", it) } }
            .toString()
    }

    /** OpenAI chat completions: text block plus `image_url` blocks carrying data URLs. */
    private fun chatCompletionBody(
        model: String,
        systemPrompt: String,
        userMessage: String,
        maxTokens: Int,
        images: List<CompletionImage>,
    ): String {
        val content: Any = if (images.isEmpty()) {
            userMessage
        } else {
            val blocks = JSONArray()
            blocks.put(JSONObject().put("type", "text").put("text", userMessage))
            for (image in images) {
                blocks.put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:${image.mimeType};base64,${image.base64}")),
                )
            }
            blocks
        }
        return JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", content)),
            )
            .toString()
    }

    /** OpenAI Responses: `input_text` plus `input_image` blocks; kept a plain string without images. */
    private fun responsesBody(
        model: String,
        systemPrompt: String,
        userMessage: String,
        images: List<CompletionImage>,
    ): String {
        if (images.isEmpty()) {
            return JSONObject()
                .put("model", model)
                .put("instructions", systemPrompt)
                .put("input", userMessage)
                .toString()
        }
        val input = JSONArray()
        input.put(JSONObject().put("type", "input_text").put("text", userMessage))
        for (image in images) {
            input.put(
                JSONObject()
                    .put("type", "input_image")
                    .put("image_url", "data:${image.mimeType};base64,${image.base64}"),
            )
        }
        return JSONObject()
            .put("model", model)
            .put("instructions", systemPrompt)
            .put("input", input)
            .toString()
    }

    /**
     * Parses a completion response into final text plus an optional reasoning excerpt.
     *
     * - OpenAI chat: `choices[0].message.content` and DeepSeek-style
     *   `choices[0].message.reasoning_content` (falling back to `reasoning`).
     * - OpenAI Responses: text blocks and `reasoning` summary blocks.
     * - Anthropic Messages: `text` blocks and extended `thinking` blocks.
     */
    internal fun extractCompletion(body: String, protocol: ProviderProtocol): CompletionPayload {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return CompletionPayload(body.take(2000), null)
        val payload = when (protocol) {
            ProviderProtocol.OPENAI_CHAT -> extractOpenAiChat(root)
            ProviderProtocol.OPENAI_RESPONSES -> extractOpenAiResponses(root)
            else -> extractAnthropicMessages(root)
        }
        return CompletionPayload(payload.text.ifBlank { body.take(2000) }, payload.reasoning)
    }

    private fun extractOpenAiChat(root: JSONObject): CompletionPayload {
        val message = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        val text = message?.optString("content").orEmpty()
        val reasoning = message?.optString("reasoning_content").orEmpty()
            .ifBlank { message?.optString("reasoning").orEmpty() }
        return CompletionPayload(text, reasoning.ifBlank { null })
    }

    private fun extractOpenAiResponses(root: JSONObject): CompletionPayload {
        val output = root.optJSONArray("output") ?: return CompletionPayload("", null)
        val text = StringBuilder()
        val reasoning = StringBuilder()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            when (item.optString("type")) {
                "reasoning" -> {
                    val summary = item.optJSONArray("summary")
                    if (summary != null) {
                        for (j in 0 until summary.length()) {
                            val part = summary.optJSONObject(j) ?: continue
                            if (part.optString("type") == "summary_text") reasoning.append(part.optString("text"))
                        }
                    }
                    if (reasoning.isEmpty()) reasoning.append(item.optString("summary_text"))
                }
                "message" -> {
                    val content = item.optJSONArray("content")
                    if (content != null) {
                        for (j in 0 until content.length()) {
                            val part = content.optJSONObject(j) ?: continue
                            if (part.optString("type") == "output_text") text.append(part.optString("text"))
                        }
                    }
                }
                "output_text" -> text.append(item.optString("text"))
            }
        }
        return CompletionPayload(text.toString(), reasoning.toString().ifBlank { null })
    }

    private fun extractAnthropicMessages(root: JSONObject): CompletionPayload {
        val content = root.optJSONArray("content") ?: return CompletionPayload("", null)
        val text = StringBuilder()
        val reasoning = StringBuilder()
        for (i in 0 until content.length()) {
            val block = content.optJSONObject(i) ?: continue
            when (block.optString("type")) {
                "text" -> text.append(block.optString("text"))
                "thinking" -> reasoning.append(block.optString("thinking").ifBlank { block.optString("text") })
                "redacted_thinking" -> reasoning.append(block.optString("data"))
            }
        }
        return CompletionPayload(text.toString(), reasoning.toString().ifBlank { null })
    }

    private fun request(
        endpoint: String,
        method: String,
        apiKey: String,
        body: String? = null,
        protocol: ProviderProtocol,
        connectTimeoutMs: Int = 12_000,
        readTimeoutMs: Int = 20_000,
        authType: AiAuthType = AiAuthType.API_KEY,
        customHeaders: Map<String, String> = emptyMap(),
    ): HttpResult {
        if (!LocalNetwork.isPlainHttpAllowed(endpoint)) {
            return HttpResult(0, "", text(R.string.rt_api_http_public, "Plain http:// is only allowed for local network addresses. Use https:// for this server."))
        }
        return runCatching {
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json")
                for ((name, value) in buildAuthHeadersFor(protocol, authType, apiKey)) {
                    setRequestProperty(name, value)
                }
                if (endpoint.startsWith("https://opencode.ai/zen/")) {
                    // OpenCode Zen expects requests to identify the OpenCode client and session.
                    setRequestProperty("User-Agent", "opencode/1.18.20")
                    setRequestProperty("x-session-id", "session-${UUID.randomUUID()}")
                }
                // OpenCode Go rejects inference calls without a session id, so the header is
                // derived from the current project instead of a throwaway per-request value.
                for ((name, value) in openCodeGoHeaders(
                    endpoint,
                    openCodeSessionSeed(),
                    userAgent = "MobileHarness/${BuildConfig.VERSION_NAME}",
                )) {
                    setRequestProperty(name, value)
                }
                if (customHeaders.isNotEmpty()) {
                    // A redirect must never carry the user's headers to another host. Returning the
                    // 3xx to the caller instead of following it keeps the configured endpoint as
                    // the only host that ever sees them.
                    instanceFollowRedirects = false
                    customHeaders.forEach { (name, value) -> setRequestProperty(name, value) }
                }
                if (body != null) doOutput = true
            }
            if (body != null) connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader()?.use { reader ->
                buildString {
                    val buffer = CharArray(8 * 1024)
                    while (length < MAX_PROVIDER_RESPONSE_CHARS) {
                        val count = reader.read(buffer, 0, minOf(buffer.size, MAX_PROVIDER_RESPONSE_CHARS - length))
                        if (count <= 0) break
                        append(buffer, 0, count)
                    }
                }
            }.orEmpty()
            connection.disconnect()
            HttpResult(code, responseBody)
        }.getOrElse { HttpResult(0, "", it.message ?: text(R.string.rt_api_network_failed, "Network connection failed")) }
    }

    private fun modelEndpoints(baseUrl: String, protocol: ProviderProtocol): List<String> {
        // The official DeepSeek API documents one catalogue endpoint at the API root and does not
        // serve `/anthropic/models` or `/anthropic/v1/models` at all. Probing them spent two
        // guaranteed failures on every refresh before reaching the endpoint that works, so the
        // DeepSeek host short-circuits to its documented candidates.
        DeepSeekProvider.modelDiscoveryEndpoints(baseUrl)?.let { return it }
        val base = baseUrl.trim().trimEnd('/')
        val withoutAnthropic = base.removeSuffix("/anthropic")
        val candidates = when (protocol) {
            ProviderProtocol.OPENROUTER -> listOf("$base/v1/models")
            ProviderProtocol.OPENAI_CHAT, ProviderProtocol.OPENAI_RESPONSES -> listOf("$base/models")
            else -> listOf("$base/v1/models", "$base/models", "$withoutAnthropic/models", "$withoutAnthropic/v1/models")
        }
        return candidates.distinct()
    }

    private fun messagesEndpoint(baseUrl: String, protocol: ProviderProtocol): String {
        val base = baseUrl.trim().trimEnd('/')
        return when (protocol) {
            ProviderProtocol.OPENROUTER -> "$base/v1/messages"
            ProviderProtocol.OPENAI_CHAT -> "$base/chat/completions"
            ProviderProtocol.OPENAI_RESPONSES -> "$base/responses"
            else -> if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages"
        }
    }

    private fun isOpenRouterCatalogEndpoint(endpoint: String): Boolean = runCatching {
        val url = URL(endpoint)
        url.host.equals("openrouter.ai", ignoreCase = true) &&
            url.path.trimEnd('/').endsWith("/models")
    }.getOrDefault(false)

    internal fun validationBody(
        model: String,
        protocol: ProviderProtocol,
        openRouterProviderOrder: String = "",
        openRouterAllowFallbacks: Boolean = true,
        reasoningEffort: String? = null,
    ): String = when (protocol) {
        ProviderProtocol.OPENAI_RESPONSES -> JSONObject()
            .put("model", model)
            .put(
                "input",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put(
                            "content",
                            JSONArray().put(
                                JSONObject()
                                    .put("type", "input_text")
                                    .put("text", "Hello, reply with 1 word."),
                            ),
                        ),
                ),
            )
            .toString()
        ProviderProtocol.OPENAI_CHAT -> JSONObject()
            .put("model", model)
            .put("max_tokens", VALIDATION_MAX_TOKENS)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK")))
            .toString()
        else -> JSONObject()
            .put("model", model)
            .put("max_tokens", VALIDATION_MAX_TOKENS)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK")))
            .also { body ->
                val providers = openRouterProviderOrder.split(',')
                    .map(String::trim)
                    .filter(String::isNotBlank)
                    .distinct()
                if (protocol == ProviderProtocol.OPENROUTER && providers.isNotEmpty()) {
                    body.put(
                        "provider",
                        JSONObject()
                            .put("order", JSONArray(providers))
                            .put("allow_fallbacks", openRouterAllowFallbacks),
                    )
                }
                DeepSeekProvider.outputConfig(reasoningEffort)?.let { body.put("output_config", it) }
            }
            .toString()
    }

    private fun friendlyHttpError(code: Int): String = when (code) {
        429 -> text(R.string.rt_api_rate_limit_reached, "The provider rate limit was reached. Wait a moment and try again.")
        in 500..599 -> text(R.string.rt_api_unavailable_http, "The provider is temporarily unavailable (HTTP $code).", code)
        else -> text(R.string.rt_api_http_error, "The provider returned HTTP $code. Check the URL and account access.", code)
    }

    private fun providerErrorMessage(body: String): String? {
        if (body.isBlank()) return null
        val extracted = runCatching {
            val root = JSONObject(body)
            when (val error = root.opt("error")) {
                is JSONObject -> error.optString("message").ifBlank { error.optString("detail") }
                is String -> error
                else -> root.optString("message").ifBlank { root.optString("detail") }
            }
        }.getOrNull().orEmpty()
        if (extracted.isBlank()) return null
        return extracted
            .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer ••••")
            .replace(Regex("(?i)sk-[a-z0-9_-]{8,}"), "sk-••••")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(280)
    }

    private data class HttpResult(val code: Int, val body: String, val error: String? = null)

    private companion object {
        // Some OpenAI-compatible providers reject values below three. Eight remains
        // small while working across OpenAI chat, Anthropic-compatible and router APIs.
        const val VALIDATION_MAX_TOKENS = 8
        const val COMPLETION_MAX_TOKENS = 2048
        const val MAX_PROVIDER_RESPONSE_CHARS = 2 * 1024 * 1024
        val NON_CHAT_NVIDIA_MODEL_MARKERS = listOf(
            "embed", "rerank", "retriever", "flux", "sdxl", "stable-diffusion",
            "parakeet", "whisper", "canary", "riva", "tts", "asr", "ocdrnet", "paddleocr",
            "nemoretriever", "clip", "deplot", "kosmos", "cosmos-predict", "guard",
            "reward", "video-detector", "nemotron-parse",
        )
    }
}

/**
 * Parses a provider's model list into [DiscoveredModel]s.
 *
 * Only ids that the provider actually publishes come out of here — nothing is added from a bundled
 * table — so a model DeepSeek (or any other provider) adds tomorrow appears on the next refresh
 * without an app update. The metadata fields are read defensively because every provider spells
 * them differently and all of them are optional.
 */
object ModelResponseParser {
    fun parse(json: String): List<DiscoveredModel> = runCatching {
        val trimmed = json.trim()
        val array = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> {
                val root = JSONObject(trimmed)
                root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
            }
        }
        buildList {
            for (index in 0 until array.length()) {
                when (val item = array.opt(index)) {
                    is String -> add(DiscoveredModel(item))
                    is JSONObject -> {
                        val id = item.optString("id").ifBlank { item.optString("name") }
                        if (id.isNotBlank()) {
                            add(
                                DiscoveredModel(
                                    id = id,
                                    displayName = displayName(item, id),
                                    isFree = isFree(item, id),
                                    contextWindow = contextWindow(item),
                                    maxOutputTokens = maxOutputTokens(item),
                                    supportsVision = supportsVision(item),
                                ),
                            )
                        }
                    }
                }
            }
        }.distinctBy { it.id }.sortedWith(compareByDescending<DiscoveredModel> { it.isFree }.thenBy { it.displayName.lowercase() })
    }.getOrDefault(emptyList())

    /**
     * Human label. `display_name`/`displayName` are the common explicit spellings; DeepSeek and
     * several gateways use `name`. A `name` identical to the id is ignored, otherwise the label
     * would only repeat the id.
     */
    private fun displayName(item: JSONObject, id: String): String {
        val explicit = item.optString("display_name").ifBlank { item.optString("displayName") }
        if (explicit.isNotBlank()) return explicit
        val name = item.optString("name")
        return if (name.isNotBlank() && !name.equals(id, ignoreCase = true)) name else id
    }

    private fun isFree(item: JSONObject, id: String): Boolean {
        if (id.endsWith(":free", ignoreCase = true)) return true
        val pricing = item.optJSONObject("pricing") ?: return false
        val fields = listOf("prompt", "completion", "request").filter { pricing.has(it) }
        if (fields.isEmpty()) return false
        return fields.all { pricing.optString(it, "0").toDoubleOrNull() == 0.0 }
    }

    /** DeepSeek: `context_window`; OpenRouter: `top_provider.context_length`/`context_length`. */
    private fun contextWindow(item: JSONObject): Long? =
        positive(item, "context_window")
            ?: positive(item, "context_length")
            ?: positive(item, "max_input_tokens")
            ?: item.optJSONObject("top_provider")?.let { positive(it, "context_length") }

    private fun maxOutputTokens(item: JSONObject): Long? =
        positive(item, "max_output_tokens")
            ?: positive(item, "max_completion_tokens")
            ?: item.optJSONObject("top_provider")?.let { positive(it, "max_completion_tokens") }

    /**
     * Vision support, read from the input-modality lists providers actually publish. A boolean
     * `supports_vision` flag is honoured when present. Anything else is null = "not stated".
     */
    private fun supportsVision(item: JSONObject): Boolean? {
        if (item.has("supports_vision") && item.opt("supports_vision") is Boolean) {
            return item.optBoolean("supports_vision")
        }
        val modalities = item.optJSONArray("input_modalities")
            ?: item.optJSONObject("architecture")?.optJSONArray("input_modalities")
            ?: item.optJSONObject("architecture")?.optJSONArray("modality")
        if (modalities != null) {
            for (index in 0 until modalities.length()) {
                if (modalities.optString(index).contains("image", ignoreCase = true)) return true
            }
            return false
        }
        return null
    }

    private fun positive(item: JSONObject, field: String): Long? {
        if (!item.has(field) || item.opt(field) == JSONObject.NULL) return null
        val value = item.optLong(field, 0L)
        return value.takeIf { it > 0L }
    }
}
