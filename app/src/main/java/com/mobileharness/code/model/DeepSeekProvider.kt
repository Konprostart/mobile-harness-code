package com.mobileharness.code.model

import java.util.Locale
import org.json.JSONObject

/**
 * The official DeepSeek API contract, kept pure so it is unit-testable without Android.
 *
 * Two facts drive everything here (source: <https://api-docs.deepseek.com>):
 *
 *  1. **Model ids.** The official catalogue has exactly two models — `deepseek-flash`
 *     (DeepSeek-V4.1-Flash) and `deepseek-v4-pro` (DeepSeek-V4-Pro). The older names
 *     `deepseek-chat` and `deepseek-reasoner` were discontinued on 2026-07-24, and
 *     `deepseek-v4-flash` is only a legacy alias that is *temporarily* routed to V4.1-Flash.
 *     None of those three belongs in the DeepSeek picker any more. They stay available for other
 *     providers that still serve them under the same name (`deepseek-chat` on NVIDIA NIM, for
 *     example), which is why the presets — not this object — decide visibility.
 *  2. **Thinking effort.** DeepSeek accepts `low`, `high` and `max`. On the Anthropic-format
 *     endpoint (the one this app talks to, `/anthropic/v1/messages`) the parameter is
 *     `output_config: {"effort": ...}`; on the OpenAI-format endpoint it would be
 *     `reasoning_effort`. Effort is *not* a credential — it only shapes how much the model
 *     reasons — so it is safe to store next to the provider settings.
 */
object DeepSeekProvider {
    /** Host of the official DeepSeek API. Sub-domains and routers are deliberately not included. */
    const val API_HOST = "api.deepseek.com"

    /** The two documented, currently supported model ids. */
    const val FLASH_MODEL = "deepseek-flash"
    const val PRO_MODEL = "deepseek-v4-pro"

    /** Documented display names, used where the API's own `name` field is unavailable. */
    const val FLASH_LABEL = "DeepSeek-V4.1-Flash"
    const val PRO_LABEL = "DeepSeek-V4-Pro"

    /** Documented context window (1M tokens) shared by both current models. */
    const val CONTEXT_WINDOW = 1_048_576L

    /** Documented maximum output (384K tokens) shared by both current models. */
    const val MAX_OUTPUT_TOKENS = 393_216L

    /** Documented effort levels, lowest to highest. `medium` is not a DeepSeek level. */
    val EFFORTS: List<String> = listOf("low", "high", "max")

    /** The effort DeepSeek applies when the request omits the parameter. */
    const val DEFAULT_EFFORT: String = "high"

    val canonicalModels: List<Pair<String, String>> = listOf(
        FLASH_MODEL to FLASH_LABEL,
        PRO_MODEL to PRO_LABEL,
    )

    /** True when [baseUrl] points at the official DeepSeek API (any path, e.g. `/anthropic`). */
    fun isDeepSeekEndpoint(baseUrl: String): Boolean = runCatching {
        val host = java.net.URI(baseUrl.trim()).host ?: return false
        host.equals(API_HOST, ignoreCase = true) || host.endsWith(".$API_HOST", ignoreCase = true)
    }.getOrDefault(false)

    /**
     * Model-list endpoints for the official DeepSeek API, or null when [baseUrl] is not DeepSeek.
     *
     * DeepSeek documents a single `GET https://api.deepseek.com/models` and serves the same
     * catalogue under `/v1/models`. It does **not** document (and does not serve) `/anthropic/models`
     * or `/anthropic/v1/models`, so those candidates are skipped for this host instead of spending
     * two guaranteed 404/401 round-trips on every refresh.
     */
    fun modelDiscoveryEndpoints(baseUrl: String): List<String>? {
        if (!isDeepSeekEndpoint(baseUrl)) return null
        val trimmed = baseUrl.trim().trimEnd('/')
        val origin = runCatching {
            val uri = java.net.URI(trimmed)
            val scheme = uri.scheme ?: return null
            val host = uri.host ?: return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            "$scheme://$host$port"
        }.getOrNull() ?: return null
        return listOf("$origin/models", "$origin/v1/models")
    }

    /** Normalizes user/API input to a documented effort, or null when it is not one. */
    fun normalizeEffort(raw: String?): String? {
        val value = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (value.isEmpty()) return null
        return EFFORTS.firstOrNull { it == value }
    }

    /**
     * The `output_config` block for an Anthropic-format request, or null when [effort] is unset or
     * not a documented DeepSeek level. Callers must only apply this for the DeepSeek provider.
     */
    fun outputConfig(effort: String?): JSONObject? {
        val value = normalizeEffort(effort) ?: return null
        return JSONObject().put("effort", value)
    }

    /**
     * True when [model] is a model the official API still lists. Legacy aliases and the two
     * discontinued names are intentionally excluded; an unknown id is treated as "not canonical"
     * rather than rejected, because DeepSeek may add models that this build has never heard of.
     */
    fun isCanonicalModel(model: String): Boolean =
        canonicalModels.any { (id, _) -> id.equals(model.trim(), ignoreCase = true) }

    /** Human label for [model] when the id is one this build knows; otherwise null. */
    fun labelFor(model: String): String? =
        canonicalModels.firstOrNull { (id, _) -> id.equals(model.trim(), ignoreCase = true) }?.second
}
