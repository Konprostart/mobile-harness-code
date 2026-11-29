package com.mobileharness.code.vps

/**
 * The AI coding agents the app already knows, prepared for **remote** execution on a VPS.
 *
 * This is a catalog, not a runner: it owns the *facts* about each agent (binary, wire protocol,
 * dependencies, resume support) and the exact POSIX commands used to detect and launch it. All of the
 * protocol/parsing work happens in [RemoteAgentSession], which reuses the app's existing parsers.
 *
 * Safety rules encoded here:
 *  - no agent is ever launched with an auto-approval/permission-bypass flag (`--dangerously-*`,
 *    `--yolo`, `--skip-permissions`, `GOOSE_MODE=auto`): the remote agent must ask, and every ask is
 *    surfaced to the user as a [RemoteAgentEvent.PermissionRequested];
 *  - an agent is only considered usable when its binary *and* its declared dependencies are present
 *    on that specific server — a locally installed agent proves nothing about a VPS.
 */
enum class RemoteAgentProtocol {
    /** DeepSeek Harness: newline-delimited JSON-RPC 2.0 (`initialize` → `session/prompt`). */
    DSH_JSON_RPC,

    /** Goose: Agent Client Protocol over stdin/stdout (`initialize` → `session/new` → `session/prompt`). */
    GOOSE_ACP,

    /** Claude Code: `stream-json` output, one JSON object per line. */
    CLAUDE_STREAM_JSON,

    /** Antigravity: `stream-json` in/out, one-shot per conversation id. */
    ANTIGRAVITY_STREAM_JSON,
}

enum class RemoteAgentKind(
    val displayName: String,
    val binary: String,
    val protocol: RemoteAgentProtocol,
    /** Whether a new process can continue an earlier conversation. */
    val supportsResume: Boolean,
    /** Binaries that must also exist on the server for the agent to work. */
    val dependencies: List<String>,
    val installHint: String,
) {
    DEEPSEEK_HARNESS(
        displayName = "DeepSeek Harness",
        binary = "dsh",
        protocol = RemoteAgentProtocol.DSH_JSON_RPC,
        supportsResume = true,
        dependencies = listOf("node", "npm"),
        installHint = "npm install -g @deepseek/harness (Node.js required)",
    ),
    GOOSE(
        displayName = "Goose",
        binary = "goose",
        protocol = RemoteAgentProtocol.GOOSE_ACP,
        supportsResume = true,
        dependencies = emptyList(),
        installHint = "install the Goose CLI release for the server architecture",
    ),
    CLAUDE_CODE(
        displayName = "Claude Code",
        binary = "claude",
        protocol = RemoteAgentProtocol.CLAUDE_STREAM_JSON,
        supportsResume = true,
        dependencies = listOf("node", "npm"),
        installHint = "npm install -g @anthropic-ai/claude-code (Node.js required)",
    ),
    ANTIGRAVITY(
        displayName = "Antigravity",
        binary = "agy",
        protocol = RemoteAgentProtocol.ANTIGRAVITY_STREAM_JSON,
        supportsResume = false,
        dependencies = emptyList(),
        installHint = "Antigravity CLI is installed through its own onboarding flow",
    ),
}

/** Result of checking whether [kind] can run on a server. */
data class RemoteAgentProbe(
    val kind: RemoteAgentKind,
    val installed: Boolean,
    val version: String = "",
    val missingDependencies: List<String> = emptyList(),
    val workingDirectoryExists: Boolean = false,
    val rawOutput: String = "",
) {
    /** `true` only when the binary, every dependency and the working directory are present. */
    val ready: Boolean get() = installed && missingDependencies.isEmpty() && workingDirectoryExists

    /** Human-readable reason when [ready] is false. */
    fun reason(): String = when {
        ready -> "ready"
        !installed -> "${kind.displayName} is not installed (${kind.installHint})."
        missingDependencies.isNotEmpty() ->
            "Missing dependencies: ${missingDependencies.joinToString(", ")}."
        else -> "The working directory does not exist on the server."
    }
}

object RemoteAgentCatalog {

    /** Agents ordered by integration simplicity (as implemented/tested). */
    fun all(): List<RemoteAgentKind> = listOf(
        RemoteAgentKind.DEEPSEEK_HARNESS,
        RemoteAgentKind.GOOSE,
        RemoteAgentKind.CLAUDE_CODE,
        RemoteAgentKind.ANTIGRAVITY,
    )

    fun spec(kind: RemoteAgentKind): RemoteAgentKind = kind

    /**
     * Whether the app can drive this agent remotely *today*. Antigravity's input contract is not
     * verified for remote, non-interactive driving, so it is reported as not supported rather than
     * being faked.
     */
    fun remoteDrivable(kind: RemoteAgentKind): Boolean =
        kind.protocol != RemoteAgentProtocol.ANTIGRAVITY_STREAM_JSON

    /** POSIX probe emitting `MHC_*` markers; parsed by [parseProbe]. */
    fun probeCommand(kind: RemoteAgentKind, workingDirectory: String): String {
        val dir = ShellQuote.single(RemotePaths.normalizeRoot(workingDirectory) ?: workingDirectory)
        val deps = kind.dependencies.joinToString(" ") { ShellQuote.single(it) }
        return buildString {
            append("if command -v ").append(kind.binary).append(" >/dev/null 2>&1; then ")
            append("echo MHC_AGENT:present; ")
            append(kind.binary).append(" --version 2>&1 | head -n 2; ")
            append("else echo MHC_AGENT:missing; fi; ")
            if (deps.isNotEmpty()) {
                append("for d in ").append(deps).append("; do ")
                append("if command -v \"\$d\" >/dev/null 2>&1; then echo \"MHC_DEP:\$d:ok\"; ")
                append("else echo \"MHC_DEP:\$d:missing\"; fi; done; ")
            }
            append("if [ -d ").append(dir).append(" ]; then echo MHC_CWD:ok; else echo MHC_CWD:missing; fi")
        }
    }

    /** Parses [probeCommand]'s output into a [RemoteAgentProbe]. Never throws. */
    fun parseProbe(kind: RemoteAgentKind, output: String): RemoteAgentProbe {
        val lines = output.lines().map { it.trim() }
        val installed = lines.any { it == "MHC_AGENT:present" }
        val missing = lines.mapNotNull { line ->
            val match = Regex("""^MHC_DEP:(.+):missing$""").find(line) ?: return@mapNotNull null
            match.groupValues[1]
        }
        val cwdOk = lines.any { it == "MHC_CWD:ok" }
        val version = lines
            .filterNot { it.startsWith("MHC_") }
            .filter { it.isNotBlank() }
            .firstOrNull()
            .orEmpty()
        return RemoteAgentProbe(
            kind = kind,
            installed = installed,
            version = version,
            missingDependencies = missing,
            workingDirectoryExists = cwdOk,
            rawOutput = output,
        )
    }

    /**
     * The command that starts the agent as a long-lived duplex process in [workingDirectory].
     *
     * Only agent-approved flags are used; the remote agent keeps its own permission prompts, which
     * the app answers explicitly through [RemoteAgentSession]. The agent is never granted implicit
     * permission to modify the server.
     */
    fun launchCommand(
        kind: RemoteAgentKind,
        workingDirectory: String,
        model: String = "",
    ): String {
        val dir = ShellQuote.single(RemotePaths.normalizeRoot(workingDirectory) ?: workingDirectory)
        val modelFlag = if (model.isNotBlank()) " --model ${ShellQuote.single(model)}" else ""
        val invocation = when (kind.protocol) {
            RemoteAgentProtocol.DSH_JSON_RPC -> "dsh --profile sdk$modelFlag"
            RemoteAgentProtocol.GOOSE_ACP -> "goose acp --with-builtin developer"
            RemoteAgentProtocol.CLAUDE_STREAM_JSON ->
                "claude -p --output-format stream-json --verbose --include-partial-messages$modelFlag"
            RemoteAgentProtocol.ANTIGRAVITY_STREAM_JSON ->
                "agy --input-format stream-json --output-format stream-json --print-timeout 60m$modelFlag"
        }
        // GOOSE_MODE=approve is the safe mode: Goose asks before each tool call. This is explicitly
        // NOT the local `auto` mode, and never `--skip-permissions`.
        val prefix = if (kind.protocol == RemoteAgentProtocol.GOOSE_ACP) "GOOSE_MODE=approve " else ""
        return "cd $dir && exec $prefix$invocation"
    }

    /** Launch flags that must never appear in a remote agent command. */
    val FORBIDDEN_FLAGS = listOf(
        "--dangerously-skip-permissions",
        "--dangerously-bypass-approvals-and-sandbox",
        "--skip-permissions",
        "--yolo",
        "GOOSE_MODE=auto",
        "DANGER_FULL_ACCESS",
    )
}
