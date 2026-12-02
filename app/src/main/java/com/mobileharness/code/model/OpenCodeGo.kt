package com.mobileharness.code.model

import java.util.Locale

/**
 * OpenCode Go request contract.
 *
 * OpenCode Go is a separate product from OpenCode Zen: it is an Anthropic Messages endpoint at
 * `opencode.ai/inference/go/anthropic` with its own subscription and its own API keys (`oc_sk_…`).
 * A Zen key does not open Go and vice versa, which is why the two are distinct provider kinds
 * rather than one provider with a second URL.
 *
 * Go additionally requires an `x-opencode-session` header on every inference call. It is not an
 * authentication token — the API key still authenticates the request — but a routing hint Go uses
 * to keep a project's traffic on the same backend and its prompt cache warm. It is therefore
 * derived from the project, so it stays stable across turns and across app restarts.
 *
 * Everything here is pure so the endpoint match, the id format and the headers can be tested
 * without Android or a network.
 */
const val OPENCODE_GO_BASE_URL = "https://opencode.ai/inference/go/anthropic"

/** Header Go requires on every inference call. */
const val OPENCODE_GO_SESSION_HEADER = "x-opencode-session"

/** Prefixes the session id the way OpenCode's own clients do. */
private const val SESSION_PREFIX = "ses_"

/** Longest id kept, so a pathological project id cannot produce an oversized header. */
private const val SESSION_SEED_LIMIT = 48

/** Fallback used only when no project id is available at all. */
private const val SESSION_FALLBACK = "mobileharness"

/**
 * Whether [url] points at OpenCode Go.
 *
 * Go lives under `/inference/go/` while Zen shares the same host under `/zen/`, so the path (not
 * just the host) decides. The comparison is case-insensitive on the scheme and host because a
 * user can type either.
 */
fun isOpenCodeGoEndpoint(url: String): Boolean {
    val normalized = url.trim().lowercase(Locale.ROOT)
    return normalized.startsWith("https://opencode.ai/inference/go/")
}

/**
 * Builds the session id from a project id.
 *
 * Go accepts alphanumerics after the `ses_` prefix, so everything else is dropped. The result is
 * deterministic: the same project always produces the same id, which is what keeps routing and
 * prompt caching warm between turns.
 */
fun openCodeGoSessionId(seed: String): String {
    val cleaned = seed.filter { it.isLetterOrDigit() }.take(SESSION_SEED_LIMIT)
    return SESSION_PREFIX + cleaned.ifBlank { SESSION_FALLBACK }
}

/**
 * Headers for an app-side request (model discovery, connection test, sidekick).
 *
 * Only a Go endpoint receives them. The session header is added unconditionally for Go because it
 * is mandatory there, and a missing one would turn a working key into a failed request.
 */
fun openCodeGoHeaders(
    endpoint: String,
    sessionId: String,
    userAgent: String = "MobileHarness",
): Map<String, String> {
    if (!isOpenCodeGoEndpoint(endpoint)) return emptyMap()
    return linkedMapOf(
        "User-Agent" to userAgent,
        OPENCODE_GO_SESSION_HEADER to openCodeGoSessionId(sessionId),
    )
}

/**
 * Headers for a coding agent's own requests. The CLIs set their own `User-Agent`, so only the
 * mandatory session header is added here.
 */
fun openCodeGoAgentHeaders(kind: ProviderKind, sessionId: String): Map<String, String> =
    if (kind == ProviderKind.OPENCODE_GO) {
        mapOf(OPENCODE_GO_SESSION_HEADER to openCodeGoSessionId(sessionId))
    } else {
        emptyMap()
    }
