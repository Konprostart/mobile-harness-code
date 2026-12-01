package com.mobileharness.code.grom

import com.mobileharness.code.network.LocalNetwork
import java.net.URI

/**
 * Cleartext policy for the GROM server URL.
 *
 * The platform network-security config permits cleartext so that self-hosted model servers on the
 * LAN or Tailscale keep working (Android cannot express private IP ranges in that file). Every
 * other HTTP entry point in the app therefore enforces [LocalNetwork] in code — providers, MCP,
 * voice, research, plugins, the local format gateway and the browser guard all do.
 *
 * GROM was the one flow that accepted `http://` for any host, which meant credentials and prompts
 * could be sent unencrypted to an arbitrary server. The local default (`http://127.0.0.1:47002`)
 * and any private/LAN/Tailscale address keep working; a remote host must use HTTPS.
 *
 * This is a pure function so it can be unit-tested without Android.
 */
internal object GromUrlPolicy {

    /**
     * Returns a user-readable reason when [raw] would send traffic in clear text to a non-local
     * host, or null when the URL is acceptable.
     */
    fun rejectionMessage(raw: String): String? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull()
            ?: return "The GROM server URL is not a valid URL."
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: return "The GROM server URL is missing a host."
        if (LocalNetwork.isLocalHost(host)) return null
        return "Plain HTTP is only allowed for local or private network addresses. " +
            "Use https:// for $host."
    }
}
