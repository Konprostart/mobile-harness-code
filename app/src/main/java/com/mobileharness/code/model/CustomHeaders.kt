package com.mobileharness.code.model

import java.util.Locale

/**
 * Custom HTTP headers for Claude Code's own API requests.
 *
 * Custom API providers (and Anthropic-compatible gateways) sometimes need a header the CLI does
 * not send, such as an organisation token, a beta flag, or an auth scheme other than `x-api-key`.
 * The official CLI accepts those through the `ANTHROPIC_CUSTOM_HEADERS` environment variable, so
 * this app only has to collect and validate the text and hand it to the CLI.
 *
 * Everything here is pure so the rules can be unit tested without Android: what counts as a valid
 * header line, which names are refused, and when a set of headers may still be used.
 */
const val CUSTOM_HEADERS_ENV = "ANTHROPIC_CUSTOM_HEADERS"

/** RFC 7230 field-name token: the only characters Anthropic-compatible endpoints accept. */
private val HEADER_NAME = Regex("[!#\$%&'*+.^_`|~0-9A-Za-z-]+")

/**
 * Names refused on purpose. They do not identify the client; they redirect the request or change
 * how its body is framed, which is exactly the kind of tampering this feature must not allow.
 */
private val RESERVED_HEADER_NAMES = setOf("host", "content-length")

/**
 * Parses `Name: value` lines into headers, or returns null when anything is wrong.
 *
 * Failing closed matters: a value containing a line break would otherwise smuggle a second header
 * (or a whole request) through the environment variable. The printable-ASCII check below rejects
 * CR, LF, NUL and every non-ASCII character, so a parsed value can never break out of its line.
 * Duplicate names are rejected too, because header duplicates would be applied in an order the
 * user cannot see.
 */
fun parseCustomHeaderLines(text: String): Map<String, String>? {
    val headers = linkedMapOf<String, String>()
    val seen = mutableSetOf<String>()
    for (line in text.lineSequence()) {
        if (line.isBlank()) continue
        val separator = line.indexOf(':')
        if (separator <= 0) return null
        val name = line.substring(0, separator).trim()
        val value = line.substring(separator + 1).trim(' ', '\t')
        if (!HEADER_NAME.matches(name)) return null
        if (value.isEmpty()) return null
        if (value.any { it != '\t' && it !in ' '..'~' }) return null
        val lowerName = name.lowercase(Locale.ROOT)
        if (lowerName in RESERVED_HEADER_NAMES) return null
        if (!seen.add(lowerName)) return null
        headers[name] = value
    }
    return headers
}

/** Renders headers the way the CLI reads them: one `Name: value` line each. */
fun formatCustomHeaderLines(headers: Map<String, String>): String =
    headers.entries.joinToString("\n") { (name, value) -> "$name: $value" }

/**
 * Canonical form of a base URL, used only for comparisons.
 *
 * The scheme and authority are case-insensitive while the path is not, so only those parts are
 * lowercased. Default ports and trailing slashes are dropped so `https://Host/v1/` and
 * `https://host:443/v1` compare equal instead of silently dropping the user's headers.
 */
fun normalizeBaseUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return trimmed.trimEnd('/')
    val scheme = trimmed.substring(0, schemeEnd).lowercase(Locale.ROOT)
    val rest = trimmed.substring(schemeEnd + 3)
    val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val authority = (if (authorityEnd < 0) rest else rest.substring(0, authorityEnd))
        .substringAfterLast('@')
        .lowercase(Locale.ROOT)
    val path = if (authorityEnd < 0) "" else rest.substring(authorityEnd).trimEnd('/')
    val host = when {
        scheme == "https" && authority.endsWith(":443") -> authority.removeSuffix(":443")
        scheme == "http" && authority.endsWith(":80") -> authority.removeSuffix(":80")
        else -> authority
    }
    return "$scheme://$host$path"
}

/** Scheme plus authority of a URL, e.g. `https://api.example.com`. */
fun baseUrlOrigin(raw: String): String {
    val normalized = normalizeBaseUrl(raw)
    val schemeEnd = normalized.indexOf("://")
    if (schemeEnd <= 0) return normalized
    val start = schemeEnd + 3
    val authorityEnd = normalized.indexOf('/', start)
    return if (authorityEnd < 0) normalized else normalized.substring(0, authorityEnd)
}

/**
 * Whether stored headers may still be attached to [currentBaseUrl].
 *
 * The user's headers are bound to the exact endpoint they were entered for. Pointing the provider
 * at a different URL therefore silently stops sending them instead of forwarding a private token
 * to a host that never saw it.
 */
fun customHeadersMatchBaseUrl(storedBaseUrl: String, currentBaseUrl: String): Boolean {
    val stored = normalizeBaseUrl(storedBaseUrl)
    val current = normalizeBaseUrl(currentBaseUrl)
    return stored.isNotEmpty() && stored == current
}

/**
 * Claude Code talks to the configured base URL directly for these protocols, so the CLI is the
 * component that sends the headers. Everything else (routed through the local format gateway, or a
 * subscription login with no base URL at all) must never see them.
 */
fun agentAcceptsCustomHeaders(agent: AgentKind, kind: ProviderKind): Boolean =
    agent == AgentKind.CLAUDE_CODE &&
        (kind.protocol == ProviderProtocol.ANTHROPIC || kind.protocol == ProviderProtocol.ANTHROPIC_GATEWAY)
