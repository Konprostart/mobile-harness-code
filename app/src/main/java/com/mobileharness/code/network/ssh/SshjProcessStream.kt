package com.mobileharness.code.network.ssh

import com.mobileharness.code.vps.RemoteProcessStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.channel.direct.Session

/**
 * A long-lived duplex channel to one remote process, over an SSH `exec` channel.
 *
 * Unlike [SshConnection.exec] (which waits for the command to finish under the shared 60 s / 256 KB
 * limits), this keeps stdin open so an agent can speak multi-turn JSON-RPC with the app for as long as
 * needed. stdout is drained by a dasiychain reader thread into a queue, so a slow consumer never
 * blocks the SSH transport and a closed channel terminates reads deterministically.
 *
 * The class owns both the SSH session and the SSH transport: closing it disconnects the connection.
 */
class SshjProcessStream(
    private val ssh: SSHClient,
    private val session: Session,
    private val command: Session.Command,
) : RemoteProcessStream {

    private val writer: BufferedWriter = BufferedWriter(OutputStreamWriter(command.outputStream, Charsets.UTF_8))
    private val lines = LinkedBlockingQueue<String>()
    private val closed = AtomicBoolean(false)
    private val writerLock = Any()
    private val readerThread = Thread({ readLoop() }, "ssh-process-stream").apply {
        isDaemon = true
        start()
    }

    @Volatile
    private var lastExitStatus: Int? = null

    override fun send(line: String) {
        if (closed.get()) throw IllegalStateException("The remote process stream is closed.")
        synchronized(writerLock) {
            writer.write(line)
            writer.newLine()
            writer.flush()
        }
    }

    override fun closeInput() {
        if (!closed.get()) runCatching { synchronized(writerLock) { writer.close() } }
    }

    override fun readLine(timeoutMillis: Long): String? =
        if (closed.get() && lines.isEmpty()) null else lines.poll(timeoutMillis.coerceAtLeast(0), TimeUnit.MILLISECONDS)

    override fun isAlive(): Boolean = !closed.get() && command.isOpen

    override val exitStatus: Int? get() = lastExitStatus ?: runCatching { command.exitStatus }.getOrNull()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { synchronized(writerLock) { writer.close() } }
        runCatching { command.close() }
        runCatching { session.close() }
        runCatching { ssh.disconnect() }
        readerThread.interrupt()
    }

    private fun readLoop() {
        try {
            BufferedReader(InputStreamReader(command.inputStream, Charsets.UTF_8)).use { reader ->
                while (!closed.get()) {
                    val line = reader.readLine() ?: break
                    lines.offer(line)
                }
                lastExitStatus = runCatching { command.exitStatus }.getOrNull()
            }
        } catch (_: Throwable) {
            // A broken pipe on teardown is expected; the reader simply stops.
        } finally {
            lastExitStatus = runCatching { command.exitStatus }.getOrNull()
            closed.set(true)
        }
    }
}
