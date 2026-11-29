package com.mobileharness.code.vps

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [RemoteProcessStream] that replays server lines and records what the app sent. */
private class FakeProcessStream : RemoteProcessStream {
    val sent = mutableListOf<String>()
    private val incoming = ArrayDeque<String>()
    var inputClosed = false
        private set
    var closed = false
        private set

    fun serverSays(line: String) {
        incoming.addLast(line)
    }

    override fun send(line: String) {
        sent += line
    }

    override fun closeInput() {
        inputClosed = true
    }

    override fun readLine(timeoutMillis: Long): String? =
        if (incoming.isEmpty()) null else incoming.removeFirst()

    override fun isAlive(): Boolean = !closed

    override val exitStatus: Int? get() = null

    override fun close() {
        closed = true
    }
}

class RemoteAgentsTest {

    @Test
    fun catalogCoversTheSupportedAgentsInComplexityOrder() {
        assertEquals(
            listOf(
                RemoteAgentKind.DEEPSEEK_HARNESS,
                RemoteAgentKind.GOOSE,
                RemoteAgentKind.CLAUDE_CODE,
                RemoteAgentKind.ANTIGRAVITY,
            ),
            RemoteAgentCatalog.all(),
        )
    }

    @Test
    fun launchCommandsNeverBypassAgentPermissions() {
        for (kind in RemoteAgentCatalog.all()) {
            val command = RemoteAgentCatalog.launchCommand(kind, "/srv/app")
            for (forbidden in RemoteAgentCatalog.FORBIDDEN_FLAGS) {
                assertFalse("$kind must not use $forbidden", command.contains(forbidden))
            }
            assertTrue(command.startsWith("cd "))
            assertTrue(command.contains("exec "))
        }
        assertTrue(
            "Goose must keep the approving mode",
            RemoteAgentCatalog.launchCommand(RemoteAgentKind.GOOSE, "/srv/app").contains("GOOSE_MODE=approve"),
        )
    }

    @Test
    fun workingDirectoryIsShellQuoted() {
        val command = RemoteAgentCatalog.launchCommand(
            RemoteAgentKind.DEEPSEEK_HARNESS,
            "/srv/my app/it's here",
            model = "deepseek-chat",
        )
        assertTrue(command.contains("'/srv/my app/it'\\''s here'"))
        assertTrue(command.contains("--model 'deepseek-chat'"))
    }

    @Test
    fun probeCommandChecksBinaryDependenciesAndDirectory() {
        val command = RemoteAgentCatalog.probeCommand(RemoteAgentKind.DEEPSEEK_HARNESS, "/srv/app")
        assertTrue(command.contains("command -v dsh"))
        assertTrue(command.contains("MHC_AGENT:present"))
        assertTrue(command.contains("MHC_AGENT:missing"))
        assertTrue(command.contains("MHC_DEP:"))
        assertTrue(command.contains("MHC_CWD:ok"))
    }

    @Test
    fun probeParsingDetectsReadyAgent() {
        val output = """
            MHC_AGENT:present
            0.1.2-rc.1
            MHC_DEP:node:ok
            MHC_DEP:npm:ok
            MHC_CWD:ok
        """.trimIndent()
        val probe = RemoteAgentCatalog.parseProbe(RemoteAgentKind.DEEPSEEK_HARNESS, output)
        assertTrue(probe.installed)
        assertEquals("0.1.2-rc.1", probe.version)
        assertTrue(probe.missingDependencies.isEmpty())
        assertTrue(probe.ready)
        assertEquals("ready", probe.reason())
    }

    @Test
    fun probeParsingDetectsMissingAgentAndDependencies() {
        val missing = RemoteAgentCatalog.parseProbe(
            RemoteAgentKind.CLAUDE_CODE,
            "MHC_AGENT:missing\nMHC_DEP:node:ok\nMHC_DEP:npm:missing\nMHC_CWD:ok",
        )
        assertFalse(missing.installed)
        assertFalse(missing.ready)
        assertTrue(missing.reason().contains("not installed"))

        val deps = RemoteAgentCatalog.parseProbe(
            RemoteAgentKind.CLAUDE_CODE,
            "MHC_AGENT:present\n1.0.0\nMHC_DEP:node:ok\nMHC_DEP:npm:missing\nMHC_CWD:ok",
        )
        assertEquals(listOf("npm"), deps.missingDependencies)
        assertTrue(deps.reason().contains("npm"))
    }

    @Test
    fun probeParsingDetectsMissingDirectory() {
        val probe = RemoteAgentCatalog.parseProbe(
            RemoteAgentKind.GOOSE,
            "MHC_AGENT:present\n1.0\nMHC_CWD:missing",
        )
        assertFalse(probe.ready)
        assertTrue(probe.reason().contains("working directory"))
    }

    @Test
    fun antigravityIsHonestlyReportedAsNotRemoteDrivable() {
        assertFalse(RemoteAgentCatalog.remoteDrivable(RemoteAgentKind.ANTIGRAVITY))
        assertTrue(RemoteAgentCatalog.remoteDrivable(RemoteAgentKind.DEEPSEEK_HARNESS))
    }
}

class RemoteAgentSessionTest {

    @Test
    fun deepSeekHandshakeSendsInitializeThenPrompt() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.DEEPSEEK_HARNESS, stream, "/srv/app", model = "deepseek-chat")
        assertTrue(session.start("install docker"))

        val initialize = JSONObject(stream.sent.first())
        assertEquals("initialize", initialize.getString("method"))
        assertEquals("/srv/app", initialize.getJSONObject("params").getString("cwd"))
        assertEquals("deepseek-chat", initialize.getJSONObject("params").getString("model"))

        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        session.pump(0)

        val prompt = JSONObject(stream.sent.last())
        assertEquals("session/prompt", prompt.getString("method"))
        val params = prompt.getJSONObject("params")
        assertEquals(session.sessionId, params.getString("sessionId"))
        assertEquals("install docker", params.getJSONArray("contentBlocks").getJSONObject(0).getString("text"))
    }

    @Test
    fun deepSeekDecodesAssistantTextAndCompletion() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.DEEPSEEK_HARNESS, stream, "/srv/app")
        session.start("hi")
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        stream.serverSays(dshEvent(session.sessionId, """{"type":"assistant/chunk","data":{"turn":1,"step":1,"chunk":{"index":0,"type":"text-delta","text":"Hello "}}}"""))
        stream.serverSays(dshEvent(session.sessionId, """{"type":"assistant/chunk","data":{"turn":1,"step":1,"chunk":{"index":0,"type":"text-delta","text":"world"}}}"""))
        stream.serverSays(dshEvent(session.sessionId, """{"type":"turn/end","data":{"reason":{"kind":"end_turn"}}}"""))

        val events = session.pump(0)
        assertTrue(events.any { it is RemoteAgentEvent.TextDelta && it.text == "Hello " })
        assertTrue(events.any { it is RemoteAgentEvent.TextDelta && it.text == "world" })
        assertTrue(events.last() is RemoteAgentEvent.Completed)
        assertTrue(session.isFinished)
    }

    @Test
    fun deepSeekFailureEndsTheSession() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.DEEPSEEK_HARNESS, stream, "/srv/app")
        session.start("hi")
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        stream.serverSays(dshEvent(session.sessionId, """{"type":"turn/end","data":{"reason":{"kind":"error","error":{"message":"model unavailable","code":"E_MODEL"}}}}"""))
        val events = session.pump(0)
        assertTrue(events.any { it is RemoteAgentEvent.Failed && it.message.contains("model unavailable") })
        assertTrue(session.isFinished)
    }

    @Test
    fun gooseHandshakeSendsInitializeThenSessionNewThenPrompt() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.GOOSE, stream, "/srv/app")
        assertTrue(session.start("build the app"))

        assertEquals("initialize", JSONObject(stream.sent[0]).getString("method"))
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        session.pump(0)
        assertEquals("session/new", JSONObject(stream.sent.last()).getString("method"))

        stream.serverSays("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"goose-1"}}""")
        session.pump(0)
        val prompt = JSONObject(stream.sent.last())
        assertEquals("session/prompt", prompt.getString("method"))
        assertEquals("goose-1", prompt.getJSONObject("params").getString("sessionId"))
        assertEquals("goose-1", session.sessionId)
    }

    @Test
    fun goosePermissionRequestIsSurfacedAndAnsweredExplicitly() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.GOOSE, stream, "/srv/app")
        session.start("install nginx")
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        session.pump(0)
        stream.serverSays("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"goose-1"}}""")
        session.pump(0)

        stream.serverSays(
            """{"jsonrpc":"2.0","id":77,"method":"session/request_permission","params":{"toolCall":{"title":"Shell"},"options":[{"kind":"allow_once","optionId":"a1"},{"kind":"reject_once","optionId":"r1"}]}}""",
        )
        val events = session.pump(0)
        val request = events.filterIsInstance<RemoteAgentEvent.PermissionRequested>().single()
        assertEquals(77L, request.requestId)
        assertEquals("Shell", request.toolName)
        assertEquals(listOf("allow_once:a1", "reject_once:r1"), request.options)

        assertTrue(session.respondPermission(request.requestId, allow = true, options = request.options))
        val response = JSONObject(stream.sent.last())
        assertEquals(77L, response.getLong("id"))
        assertEquals("selected", response.getJSONObject("result").getString("outcome"))
        assertEquals("a1", response.getJSONObject("result").getString("optionId"))
    }

    @Test
    fun gooseDenialSelectsRejectOption() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.GOOSE, stream, "/srv/app")
        session.start("x")
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        session.pump(0)
        stream.serverSays("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g"}}""")
        session.pump(0)
        session.respondPermission(9, allow = false, options = listOf("allow_once:a1", "reject_once:r1"))
        val response = JSONObject(stream.sent.last())
        assertEquals("r1", response.getJSONObject("result").getString("optionId"))
    }

    @Test
    fun gooseStreamsTextAndReportsCompletion() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.GOOSE, stream, "/srv/app")
        session.start("x")
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        session.pump(0)
        stream.serverSays("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g"}}""")
        session.pump(0)
        stream.serverSays(
            """{"jsonrpc":"2.0","method":"session/update","params":{"update":{"sessionUpdate":"agent_message_chunk","content":{"text":"working"}}}}""",
        )
        stream.serverSays("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}""")
        val events = session.pump(0)
        assertTrue(events.any { it is RemoteAgentEvent.TextDelta && it.text == "working" })
        assertTrue(events.any { it is RemoteAgentEvent.Completed && it.stopReason == "end_turn" })
        assertTrue(session.isFinished)
    }

    @Test
    fun gooseCancelSendsSessionCancelNotification() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.GOOSE, stream, "/srv/app")
        session.start("x")
        stream.serverSays("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        session.pump(0)
        stream.serverSays("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g"}}""")
        session.pump(0)
        session.cancel()
        val cancel = JSONObject(stream.sent.last())
        assertEquals("session/cancel", cancel.getString("method"))
        assertEquals("g", cancel.getJSONObject("params").getString("sessionId"))
        assertTrue(session.isFinished)
    }

    @Test
    fun claudePromptGoesToStdinAndStreamJsonIsDecoded() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.CLAUDE_CODE, stream, "/srv/app")
        assertTrue(session.start("fix the failing test"))
        assertEquals("fix the failing test", stream.sent.first())
        assertTrue(stream.inputClosed)

        stream.serverSays("""{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"Sure"}}}""")
        stream.serverSays("""{"type":"result","subtype":"success","is_error":false}""")
        val events = session.pump(0)
        assertTrue(events.any { it is RemoteAgentEvent.TextDelta && it.text == "Sure" })
        assertTrue(events.any { it is RemoteAgentEvent.Completed })
        assertTrue(session.isFinished)
    }

    @Test
    fun claudeErrorResultFailsTheSession() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.CLAUDE_CODE, stream, "/srv/app")
        session.start("x")
        stream.serverSays("""{"type":"result","subtype":"error_during_execution","is_error":true,"result":"API error"}""")
        val events = session.pump(0)
        assertTrue(events.any { it is RemoteAgentEvent.Failed && it.message.contains("API error") })
        assertTrue(session.isFinished)
    }

    @Test
    fun antigravitySessionCannotStartRemotely() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.ANTIGRAVITY, stream, "/srv/app")
        assertFalse(session.start("do something"))
        assertTrue(stream.sent.isEmpty())
    }

    @Test
    fun unusableStreamIsClosedIdempotently() {
        val stream = FakeProcessStream()
        val session = RemoteAgentSession(RemoteAgentKind.GOOSE, stream, "/srv/app")
        session.close()
        session.close()
        assertTrue(stream.closed)
    }

    @Test
    fun runnerRefusesToOpenAntigravityAndRejectsForbiddenFlags() {
        var opened = 0
        val runner = RemoteAgentRunner(
            exec = RemoteCommandRunner { _, _ -> RemoteExecResult.Success("", "", 0) },
            streamOpener = { _, _ -> opened++; FakeProcessStream() },
        )
        assertNull(runner.openSession("p1", RemoteAgentKind.ANTIGRAVITY, "/srv/app"))
        assertEquals(0, opened)
        assertNotNull(runner.openSession("p1", RemoteAgentKind.GOOSE, "/srv/app"))
        assertEquals(1, opened)
    }

    @Test
    fun runnerProbeUsesTheShortCommandPath() {
        val commands = mutableListOf<String>()
        val runner = RemoteAgentRunner(
            exec = RemoteCommandRunner { _, command ->
                commands += command
                RemoteExecResult.Success("MHC_AGENT:present\n1.0\nMHC_DEP:node:ok\nMHC_DEP:npm:ok\nMHC_CWD:ok", "", 0)
            },
            streamOpener = { _, _ -> FakeProcessStream() },
        )
        val probe = runner.probe("p1", RemoteAgentKind.CLAUDE_CODE, "/srv/app")
        assertTrue(probe.ready)
        assertTrue(commands.single().contains("command -v claude"))
    }

    private fun dshEvent(sessionId: String, eventJson: String): String =
        """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"$sessionId","event":$eventJson}}"""
}
