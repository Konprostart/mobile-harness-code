package com.mobileharness.code.vps

import com.mobileharness.code.runtime.GooseAcp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A long-lived, duplex channel to one process on the server (SSH `exec` with stdin/stdout kept open).
 *
 * This is deliberately *not* a PTY: agents speak newline-delimited JSON, and a PTY would inject echo
 * and carriage returns into the protocol. The real implementation is
 * [com.mobileharness.code.network.ssh.SshjProcessStream]; tests use an in-memory fake.
 */
interface RemoteProcessStream : AutoCloseable {
    /** Writes one line (newline appended, flushed). */
    fun send(line: String)

    /** Signals end-of-input (the agent finishes its turn). */
    fun closeInput()

    /** Returns the next line, or `null` when [timeoutMillis] elapses. */
    fun readLine(timeoutMillis: Long): String?

    fun isAlive(): Boolean

    val exitStatus: Int?
}

/** One decoded event from a remote agent's protocol stream. */
sealed interface RemoteAgentEvent {
    data class TextDelta(val text: String) : RemoteAgentEvent
    data class Thinking(val text: String) : RemoteAgentEvent
    data class ToolStarted(val name: String, val detail: String) : RemoteAgentEvent
    data class ToolCompleted(val name: String, val detail: String) : RemoteAgentEvent

    /** The agent asks for permission; the app must answer explicitly (never auto-approve). */
    data class PermissionRequested(
        val requestId: Long,
        val toolName: String,
        val options: List<String>,
        val raw: String,
    ) : RemoteAgentEvent

    data class Usage(val inputTokens: Long, val outputTokens: Long) : RemoteAgentEvent
    data class Completed(val stopReason: String) : RemoteAgentEvent
    data class Failed(val message: String) : RemoteAgentEvent
    data object Ignored : RemoteAgentEvent
}

/**
 * Drives one remote agent process through its wire protocol.
 *
 * Parsers are **reused from the app's existing agent bridges**, not re-implemented:
 *  - DeepSeek Harness → [com.mobileharness.code.runtime.DshSdkProtocolParser]
 *  - Goose → [GooseAcp]
 *  - Claude Code → stream-json mapping (the local bridge inlines this in a coroutine that emits
 *    directly to its event bus, so only the mapping is mirrored here; see the report)
 *  - Antigravity → [com.mobileharness.code.runtime.AntigravityEventParser] for decoding, but remote
 *    driving is reported as unsupported because its input contract is not verified remotely.
 *
 * Every permission request is surfaced as [RemoteAgentEvent.PermissionRequested] and nothing is ever
 * auto-approved: the caller must call [respondPermission] with the user's decision.
 */
class RemoteAgentSession(
    private val kind: RemoteAgentKind,
    private val stream: RemoteProcessStream,
    private val workingDirectory: String,
    private val model: String = "",
    private val provider: String = "deepseek",
    private val clientName: String = "mobile-harness-code",
    private val clientVersion: String = "1.0",
) : AutoCloseable {

    private var nextRequestId = 1L
    private var pendingPrompt: String = ""
    private var promptSent = false
    private var initialized = false
    private var finished = false

    /** Conversation/session id reported by the agent (or generated for DSH). */
    var sessionId: String = if (kind.protocol == RemoteAgentProtocol.DSH_JSON_RPC) {
        UUID.randomUUID().toString()
    } else {
        ""
    }
        private set

    private val dshParser by lazy { com.mobileharness.code.runtime.DshSdkProtocolParser(sessionId) }

    val isFinished: Boolean get() = finished

    /**
     * Sends the handshake and queues [prompt] for delivery once the agent is ready. Returns `false`
     * when the agent cannot be driven remotely at all on this build.
     */
    fun start(prompt: String): Boolean {
        if (!RemoteAgentCatalog.remoteDrivable(kind)) return false
        pendingPrompt = prompt
        when (kind.protocol) {
            RemoteAgentProtocol.DSH_JSON_RPC -> send(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", requestId())
                    .put("method", "initialize")
                    .put("params", JSONObject().put("cwd", workingDirectory).put("provider", provider).put("model", model))
                    .toString(),
            )
            RemoteAgentProtocol.GOOSE_ACP -> send(GooseAcp.buildInitialize(requestId(), clientName, clientVersion))
            RemoteAgentProtocol.CLAUDE_STREAM_JSON -> {
                // `claude -p` reads the prompt from stdin, so the turn is a single write + EOF.
                stream.send(prompt)
                stream.closeInput()
                promptSent = true
                initialized = true
            }
            RemoteAgentProtocol.ANTIGRAVITY_STREAM_JSON -> return false
        }
        return true
    }

    /** Reads and decodes whatever the agent has produced, advancing the handshake as needed. */
    fun pump(timeoutMillis: Long = 0L): List<RemoteAgentEvent> {
        val events = mutableListOf<RemoteAgentEvent>()
        while (true) {
            val line = stream.readLine(timeoutMillis) ?: break
            if (line.isBlank()) continue
            events += decode(line)
            if (finished) break
        }
        return events
    }

    /** Answers a permission request. Returns `false` for protocols without a response message. */
    fun respondPermission(requestId: Long, allow: Boolean, options: List<String> = emptyList()): Boolean {
        if (kind.protocol != RemoteAgentProtocol.GOOSE_ACP) return false
        val gooseOptions = options.mapNotNull { option ->
            val parts = option.split(":", limit = 2)
            if (parts.size == 2) GooseAcp.GoosePermissionOption(parts[0], parts[1]) else null
        }
        val optionId = GooseAcp.selectOption(gooseOptions, allow) ?: return false
        send(GooseAcp.buildPermissionResponse(requestId, allow, gooseOptions))
        return optionId.isNotBlank()
    }

    fun cancel() {
        if (finished) return
        when (kind.protocol) {
            RemoteAgentProtocol.GOOSE_ACP -> if (sessionId.isNotBlank()) {
                send(GooseAcp.buildCancel(sessionId))
            }
            RemoteAgentProtocol.DSH_JSON_RPC -> send(
                JSONObject().put("jsonrpc", "2.0").put("id", requestId()).put("method", "shutdown").toString(),
            )
            else -> Unit
        }
        finished = true
    }

    override fun close() {
        runCatching { stream.closeInput() }
        runCatching { stream.close() }
    }

    // ---- protocol decoding -----------------------------------------------------------------

    private fun decode(line: String): RemoteAgentEvent = when (kind.protocol) {
        RemoteAgentProtocol.DSH_JSON_RPC -> decodeDsh(line)
        RemoteAgentProtocol.GOOSE_ACP -> decodeGoose(line)
        RemoteAgentProtocol.CLAUDE_STREAM_JSON -> decodeClaude(line)
        RemoteAgentProtocol.ANTIGRAVITY_STREAM_JSON -> decodeAntigravity(line)
    }

    private fun decodeDsh(line: String): RemoteAgentEvent {
        val event = dshParser.parseLine(line)
        return when (event) {
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.Initialized -> {
                initialized = true
                sendPromptDsh()
                RemoteAgentEvent.Ignored
            }
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.PromptAccepted -> RemoteAgentEvent.Ignored
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.AssistantText -> RemoteAgentEvent.TextDelta(event.text)
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.Reasoning -> RemoteAgentEvent.Thinking(event.text)
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.ToolStarted ->
                RemoteAgentEvent.ToolStarted(event.name, event.detail)
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.ToolCompleted ->
                RemoteAgentEvent.ToolCompleted(event.name, event.summary)
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.TurnCompleted -> {
                finished = true
                RemoteAgentEvent.Completed("turn_completed")
            }
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.ShutdownAcknowledged -> RemoteAgentEvent.Ignored
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.Status -> RemoteAgentEvent.Ignored
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.NudgeAccepted -> RemoteAgentEvent.Ignored
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.NudgeRejected -> RemoteAgentEvent.Ignored
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.ContinuationRejected -> RemoteAgentEvent.Ignored
            is com.mobileharness.code.runtime.DshSdkProtocolEvent.Failed -> {
                finished = true
                RemoteAgentEvent.Failed(event.message)
            }
            com.mobileharness.code.runtime.DshSdkProtocolEvent.Ignored -> RemoteAgentEvent.Ignored
            else -> RemoteAgentEvent.Ignored
        }
    }

    private fun sendPromptDsh() {
        if (promptSent) return
        promptSent = true
        val frame = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", requestId())
            .put("method", "session/prompt")
            .put(
                "params",
                JSONObject()
                    .put("sessionId", sessionId)
                    .put(
                        "contentBlocks",
                        JSONArray().put(JSONObject().put("type", "text").put("text", pendingPrompt)),
                    ),
            )
        send(frame.toString())
    }

    private fun decodeGoose(line: String): RemoteAgentEvent {
        val message = runCatching { JSONObject(line) }.getOrNull() ?: return RemoteAgentEvent.Ignored
        if (GooseAcp.isResponse(message)) {
            val id = message.optLong("id", -1L)
            message.optJSONObject("error")?.let {
                finished = true
                return RemoteAgentEvent.Failed(it.optString("message", "Goose request failed"))
            }
            return when (id) {
                INITIALIZE_ID -> {
                    initialized = true
                    send(GooseAcp.buildSessionNew(requestId(), workingDirectory))
                    RemoteAgentEvent.Ignored
                }
                SESSION_NEW_ID -> {
                    sessionId = message.optJSONObject("result")?.optString("sessionId").orEmpty()
                    if (sessionId.isBlank()) {
                        finished = true
                        RemoteAgentEvent.Failed("Goose did not return a session id.")
                    } else {
                        send(GooseAcp.buildSessionPrompt(requestId(), sessionId, pendingPrompt))
                        promptSent = true
                        RemoteAgentEvent.Ignored
                    }
                }
                else -> {
                    val result = GooseAcp.promptResult(message)
                    if (result != null) {
                        finished = true
                        RemoteAgentEvent.Completed(result.stopReason.orEmpty().ifBlank { "end_turn" })
                    } else {
                        RemoteAgentEvent.Ignored
                    }
                }
            }
        }
        if (GooseAcp.isRequest(message)) {
            if (message.optString("method") != GooseAcp.REQUEST_SESSION_PERMISSION) return RemoteAgentEvent.Ignored
            val request = GooseAcp.permissionRequest(message)
            return RemoteAgentEvent.PermissionRequested(
                requestId = message.optLong("id", -1L),
                toolName = request?.toolName ?: "Tool",
                options = request?.options.orEmpty().map { "${it.kind}:${it.optionId}" },
                raw = line,
            )
        }
        if (GooseAcp.isNotification(message)) {
            val update = message.optJSONObject("params")?.optJSONObject("update") ?: return RemoteAgentEvent.Ignored
            return when (GooseAcp.sessionUpdateKind(message)) {
                GooseAcp.UPDATE_AGENT_MESSAGE_CHUNK ->
                    GooseAcp.chunkText(update).takeIf { it.isNotBlank() }
                        ?.let(RemoteAgentEvent::TextDelta) ?: RemoteAgentEvent.Ignored
                GooseAcp.UPDATE_TOOL_CALL, GooseAcp.UPDATE_TOOL_CALL_UPDATE -> {
                    val call = GooseAcp.toolCall(update)
                    if (call == null) RemoteAgentEvent.Ignored
                    else RemoteAgentEvent.ToolStarted(call.name, call.input.toString().take(400))
                }
                GooseAcp.UPDATE_USAGE -> {
                    val usage = GooseAcp.usage(update)
                    if (usage == null) RemoteAgentEvent.Ignored
                    else RemoteAgentEvent.Usage(usage.inputTokens ?: 0L, usage.outputTokens ?: 0L)
                }
                else -> RemoteAgentEvent.Ignored
            }
        }
        return RemoteAgentEvent.Ignored
    }

    private fun decodeClaude(line: String): RemoteAgentEvent {
        val json = runCatching { JSONObject(line) }.getOrNull() ?: return RemoteAgentEvent.Ignored
        return when (json.optString("type")) {
            "stream_event" -> json.optJSONObject("event")?.let { event ->
                when (event.optString("type")) {
                    "content_block_delta" -> {
                        val delta = event.optJSONObject("delta") ?: return RemoteAgentEvent.Ignored
                        when (delta.optString("type")) {
                            "thinking_delta" -> RemoteAgentEvent.Thinking(delta.optString("thinking"))
                            else -> delta.optString("text").takeIf { it.isNotEmpty() }
                                ?.let(RemoteAgentEvent::TextDelta) ?: RemoteAgentEvent.Ignored
                        }
                    }
                    "content_block_start" -> {
                        val block = event.optJSONObject("content_block")
                        if (block?.optString("type") == "tool_use") {
                            RemoteAgentEvent.ToolStarted(block.optString("name", "Tool"), "")
                        } else {
                            RemoteAgentEvent.Ignored
                        }
                    }
                    else -> RemoteAgentEvent.Ignored
                }
            } ?: RemoteAgentEvent.Ignored
            "assistant" -> {
                val content = json.optJSONObject("message")?.optJSONArray("content")
                    ?: return RemoteAgentEvent.Ignored
                val text = buildString {
                    for (index in 0 until content.length()) {
                        val block = content.optJSONObject(index) ?: continue
                        if (block.optString("type") == "text") append(block.optString("text"))
                    }
                }
                if (text.isBlank()) RemoteAgentEvent.Ignored else RemoteAgentEvent.TextDelta(text)
            }
            "result" -> {
                finished = true
                if (json.optBoolean("is_error", false)) {
                    RemoteAgentEvent.Failed(json.optString("result", "Claude reported an error."))
                } else {
                    RemoteAgentEvent.Completed(json.optString("subtype", "success"))
                }
            }
            "system" -> if (json.optString("subtype") == "error") {
                finished = true
                RemoteAgentEvent.Failed(json.optString("message", "Claude reported an error."))
            } else {
                RemoteAgentEvent.Ignored
            }
            else -> RemoteAgentEvent.Ignored
        }
    }

    private fun decodeAntigravity(line: String): RemoteAgentEvent {
        val event = com.mobileharness.code.runtime.AntigravityEventParser.parse(line)
            ?: return RemoteAgentEvent.Ignored
        return when (event) {
            is com.mobileharness.code.runtime.AntigravityParsedEvent.Initialized -> {
                sessionId = event.conversationId
                RemoteAgentEvent.Ignored
            }
            is com.mobileharness.code.runtime.AntigravityParsedEvent.Text -> RemoteAgentEvent.TextDelta(event.value)
            is com.mobileharness.code.runtime.AntigravityParsedEvent.ToolStarted ->
                RemoteAgentEvent.ToolStarted(event.name, event.detail)
            is com.mobileharness.code.runtime.AntigravityParsedEvent.ToolCompleted ->
                RemoteAgentEvent.ToolCompleted(event.name, event.detail)
            is com.mobileharness.code.runtime.AntigravityParsedEvent.Result -> {
                finished = true
                if (event.status == "SUCCESS") {
                    RemoteAgentEvent.Completed(event.status)
                } else {
                    RemoteAgentEvent.Failed(event.error ?: "Antigravity reported ${event.status}")
                }
            }
            else -> RemoteAgentEvent.Ignored
        }
    }

    private fun requestId(): Long = nextRequestId++

    private fun send(line: String) {
        stream.send(line)
    }

    private companion object {
        const val INITIALIZE_ID = 1L
        const val SESSION_NEW_ID = 2L
    }
}

/**
 * Opens remote agent sessions on a specific server.
 *
 * Probing uses ordinary short SSH commands ([RemoteCommandRunner]); the actual agent runs on a
 * long-lived duplex stream so a multi-turn conversation is not limited by the ~60 s exec timeout.
 * Nothing here bypasses approval: the session only *drives* the agent, and the agent's own permission
 * requests are handed back to the caller.
 */
class RemoteAgentRunner(
    private val exec: RemoteCommandRunner,
    private val streamOpener: (profileId: String, command: String) -> RemoteProcessStream?,
) {

    /** Checks whether [kind] can run on [profileId] inside [workingDirectory]. */
    fun probe(profileId: String, kind: RemoteAgentKind, workingDirectory: String): RemoteAgentProbe {
        if (!RemoteAgentCatalog.remoteDrivable(kind)) {
            return RemoteAgentProbe(
                kind = kind,
                installed = false,
                rawOutput = "${kind.displayName} cannot be driven remotely by this build yet.",
            )
        }
        val command = RemoteAgentCatalog.probeCommand(kind, workingDirectory)
        return when (val result = exec.exec(profileId, command)) {
            is RemoteExecResult.Success -> RemoteAgentCatalog.parseProbe(kind, result.stdout)
            is RemoteExecResult.Failure -> RemoteAgentProbe(
                kind = kind,
                installed = false,
                rawOutput = result.message,
            )
        }
    }

    /** Opens a session, or `null` when the agent is not remote-drivable or the stream failed. */
    fun openSession(
        profileId: String,
        kind: RemoteAgentKind,
        workingDirectory: String,
        model: String = "",
        provider: String = "deepseek",
        clientVersion: String = "1.0",
    ): RemoteAgentSession? {
        if (!RemoteAgentCatalog.remoteDrivable(kind)) return null
        val launch = RemoteAgentCatalog.launchCommand(kind, workingDirectory, model)
        if (RemoteAgentCatalog.FORBIDDEN_FLAGS.any { launch.contains(it) }) return null
        val stream = streamOpener(profileId, launch) ?: return null
        return RemoteAgentSession(
            kind = kind,
            stream = stream,
            workingDirectory = workingDirectory,
            model = model,
            provider = provider,
            clientVersion = clientVersion,
        )
    }
}
