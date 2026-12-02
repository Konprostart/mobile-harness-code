package com.mobileharness.code.runtime

import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.DeepSeekProvider
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.model.ProviderProtocol
import com.mobileharness.code.model.providerProtocolForAgent
import java.util.Locale

/**
 * Pure rules for how the Claude Code CLI is configured, kept free of Android types so every
 * decision can be unit-tested without a device.
 *
 * The rules encode the official DeepSeek recipe
 * (<https://api-docs.deepseek.com/quick_start/agent_integrations/claude_code/>) and the Claude Code
 * environment-variable reference (<https://code.claude.com/docs/en/env-vars>).
 */
object ClaudeCodeLaunchPolicy {
    /** Claude Code's marker for a 1M-token context window. Only meaningful on Anthropic-format APIs. */
    const val CONTEXT_SUFFIX = "[1m]"

    /**
     * DeepSeek's documented auto-compact window for Claude Code. Without it Claude Code sizes the
     * conversation by its own Claude-shaped assumptions and compacts far earlier than the model's
     * 1M window allows.
     */
    const val DEEPSEEK_AUTO_COMPACT_WINDOW = 786_432

    /**
     * How long the CLI may produce no output at all before the bridge declares a stall.
     *
     * Claude Code already runs its own stream watchdogs (180 s byte-level on the direct Anthropic
     * API, 300 s elsewhere, 300 s event-level on every provider) and retries up to its own limit,
     * so a completely silent process for this long is genuinely stuck. The window is deliberately
     * generous: a long model turn that is still streaming must never be interrupted.
     */
    const val STALL_TIMEOUT_MS = 15 * 60 * 1000L

    /** Name of the Anthropic-format host that accepts the 1M marker and the effort variables. */
    fun effectiveProtocol(profile: ProviderProfile): ProviderProtocol =
        providerProtocolForAgent(profile, AgentKind.CLAUDE_CODE)

    /**
     * True when the CLI is talking to DeepSeek's Anthropic-format endpoint, whichever provider kind
     * the user picked to get there (the built-in DeepSeek entry, or a Custom endpoint that points
     * at `api.deepseek.com`). Every other provider keeps its previous behaviour.
     */
    fun isDeepSeek(profile: ProviderProfile): Boolean {
        if (profile.kind == ProviderKind.DEEPSEEK) return true
        if (effectiveProtocol(profile) != ProviderProtocol.ANTHROPIC_GATEWAY) return false
        return DeepSeekProvider.isDeepSeekEndpoint(profile.baseUrl)
    }

    /** Adds the 1M marker once; an already-marked or blank id is returned unchanged. */
    fun withContextSuffix(model: String): String {
        val trimmed = model.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.lowercase(Locale.ROOT).endsWith(CONTEXT_SUFFIX)) return trimmed
        return trimmed + CONTEXT_SUFFIX
    }

    /**
     * Removes the 1M marker. App-side API calls (model discovery, connection test, sidekick) send a
     * plain model id: `[1m]` is a Claude Code CLI convention and a provider would answer `400` for
     * an id it does not recognise.
     */
    fun withoutContextSuffix(model: String): String {
        val trimmed = model.trim()
        if (!trimmed.lowercase(Locale.ROOT).endsWith(CONTEXT_SUFFIX)) return trimmed
        return trimmed.dropLast(CONTEXT_SUFFIX.length).trim()
    }

    /**
     * The `--model` / `ANTHROPIC_MODEL` value the CLI should use. DeepSeek needs the 1M marker so
     * Claude Code sizes the window correctly; every other provider gets its id verbatim.
     */
    fun cliModel(profile: ProviderProfile, model: String): String =
        if (isDeepSeek(profile)) withContextSuffix(model) else model

    /**
     * The value for background/subagent aliases. The documented DeepSeek recipe keeps these on the
     * plain id — only the main, opus and sonnet aliases carry `[1m]`.
     */
    fun backgroundModel(profile: ProviderProfile, model: String): String =
        if (isDeepSeek(profile)) withoutContextSuffix(model) else model

    /** Documented effort level for DeepSeek, honouring the user's saved choice when it is valid. */
    fun effortLevel(saved: String?): String =
        DeepSeekProvider.normalizeEffort(saved) ?: DeepSeekProvider.DEFAULT_EFFORT

    /**
     * Gateway model discovery only populates the interactive `/model` picker, which a headless
     * `-p` run never shows. It is therefore enabled only where it can matter — a real remote
     * Anthropic-format or OpenRouter gateway — and never for the direct Anthropic API or for the
     * local loopback format gateway, where it would just cost a round-trip.
     */
    fun gatewayModelDiscoveryEnabled(
        profile: ProviderProfile,
        usesLocalGateway: Boolean,
    ): Boolean {
        if (usesLocalGateway) return false
        if (profile.baseUrl.isBlank()) return false
        return when (effectiveProtocol(profile)) {
            ProviderProtocol.ANTHROPIC_GATEWAY, ProviderProtocol.OPENROUTER -> true
            ProviderProtocol.CLAUDE_LOGIN,
            ProviderProtocol.ANTHROPIC,
            ProviderProtocol.OPENAI_CHAT,
            ProviderProtocol.OPENAI_RESPONSES,
            -> false
        }
    }

    /**
     * True when the CLI has produced nothing for longer than [timeoutMillis]. A long turn that is
     * still streaming keeps refreshing its timestamp, so it is never cut off by this check.
     */
    fun hasStalled(
        lastOutputElapsedRealtime: Long,
        nowElapsedRealtime: Long,
        timeoutMillis: Long = STALL_TIMEOUT_MS,
    ): Boolean {
        if (timeoutMillis <= 0) return false
        if (nowElapsedRealtime < lastOutputElapsedRealtime) return false
        return nowElapsedRealtime - lastOutputElapsedRealtime >= timeoutMillis
    }

    /** User-facing reason for a stalled CLI; names the real condition instead of a generic failure. */
    fun stallMessage(model: String, timeoutMillis: Long = STALL_TIMEOUT_MS): String {
        val minutes = (timeoutMillis / 60_000L).coerceAtLeast(1L)
        val target = model.trim().ifBlank { "the selected model" }
        return "The provider stopped responding: $target sent nothing for $minutes minutes. " +
            "Check your connection or switch provider and try again."
    }

    /** User-facing reason when the CLI exits without ever explaining why. */
    fun exitMessage(exitCode: Int, lastDiagnostic: String): String {
        if (lastDiagnostic.isNotBlank()) return lastDiagnostic
        return "Claude Code stopped with exit code $exitCode without reporting a reason. " +
            "Run Test connection to check the saved API key."
    }
}
