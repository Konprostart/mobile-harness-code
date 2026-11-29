package com.mobileharness.code.network.ssh

import com.mobileharness.code.vps.RemoteProcessStream
import com.mobileharness.code.vps.SftpSession
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrates the SSH lifecycle end-to-end and enforces TOFU before any credential is sent:
 *
 *  1. connect the transport and capture the server fingerprint (no auth yet),
 *  2. compare against the pinned fingerprint ([HostKeyStore.decide]):
 *     - first use → surface the fingerprint for explicit user confirmation,
 *     - match → authenticate,
 *     - mismatch → fail closed,
 *  3. then authenticate (password or private key) and run a command / start a tunnel.
 *
 * The controller is the only component that reads the [SshSecretStore]; credentials never travel
 * through the UI layer or into logs. Live tunnels are tracked per profile so a toggle can stop
 * them deterministically.
 */
class SshController(
    private val secretStore: SshSecretStore,
    private val client: SshClient = SshClient(),
    private val ecoEnabled: () -> Boolean = { false },
) {
    private val tunnels = ConcurrentHashMap<String, SshTunnel>()

    sealed interface TestOutcome {
        data class Connected(val fingerprint: String) : TestOutcome
        data class NeedsConfirmation(val fingerprint: String) : TestOutcome
        data class Failed(val message: String) : TestOutcome
    }

    sealed interface ShellOpenOutcome {
        data class Connected(val session: SshShellSession) : ShellOpenOutcome
        data class Failed(val message: String) : ShellOpenOutcome
    }

    sealed interface FileSessionOutcome {
        data class Opened(val session: SftpSession, val fingerprint: String) : FileSessionOutcome
        data class Failed(val message: String) : FileSessionOutcome
    }

    sealed interface ProcessStreamOutcome {
        data class Opened(val stream: RemoteProcessStream, val fingerprint: String) : ProcessStreamOutcome
        data class Failed(val message: String) : ProcessStreamOutcome
    }

    /** Captures the server fingerprint without authenticating. Returns null on transport failure. */
    fun captureFingerprint(profile: SshProfile): String? {
        val result = client.connectTransport(profile)
        return when (result) {
            is SshConnectResult.Failure -> {
                log(profile, SshStage.ERROR, result.message)
                null
            }
            is SshConnectResult.Success -> {
                result.connection.close()
                result.fingerprint
            }
        }
    }

    /**
     * Full TOFU-gated connection test. On first use it returns [TestOutcome.NeedsConfirmation]
     * WITHOUT authenticating; after [confirmFingerprint] the next call proceeds to authentication.
     */
    fun testConnection(profile: SshProfile): TestOutcome {
        val pinned = secretStore.get(profile.id, SshSecretStore.Slot.HOST_KEY)
        return when (val result = client.connectTransport(profile)) {
            is SshConnectResult.Failure -> {
                log(profile, SshStage.ERROR, result.message)
                TestOutcome.Failed(result.message)
            }
            is SshConnectResult.Success -> {
                val connection = result.connection
                val fingerprint = result.fingerprint
                when (val decision = HostKeyStore.decide(pinned, fingerprint)) {
                    is TofuDecision.AcceptFirst -> {
                        connection.close()
                        log(profile, SshStage.CONNECT, "new server fingerprint $fingerprint")
                        TestOutcome.NeedsConfirmation(fingerprint)
                    }
                    is TofuDecision.Mismatch -> {
                        connection.close()
                        log(profile, SshStage.TOFU_MISMATCH, "pinned=${decision.pinned} presented=${decision.presented}")
                        TestOutcome.Failed("Server host key changed (possible MITM). Reset the pinned key to reconnect.")
                    }
                    is TofuDecision.Match -> authenticateAndProbe(profile, connection)
                }
            }
        }
    }

    /** Pins a fingerprint after explicit user confirmation on first use. */
    fun confirmFingerprint(profile: SshProfile, fingerprint: String) {
        secretStore.put(profile.id, SshSecretStore.Slot.HOST_KEY, fingerprint)
        log(profile, SshStage.TOFU_ACCEPT, fingerprint)
    }

    /** Clears a pinned fingerprint (manual reset after a key change warning). */
    fun resetFingerprint(profile: SshProfile) {
        secretStore.put(profile.id, SshSecretStore.Slot.HOST_KEY, "")
    }

    /** Runs one sanitized remote command, fail-closed on TOFU/auth errors. */
    fun runCommand(profile: SshProfile, command: String): SshExecResult {
        val sanitized = SshCommand.sanitize(command)
            ?: return SshExecResult.Failure("Invalid command.")
        val connection = connectVerified(profile)
            ?: return SshExecResult.Failure("Server not verified. Run \"Test connection\" first.")
        return authenticate(profile, connection).let { auth ->
            if (auth is SshAuthResult.Failure) {
                connection.close()
                log(profile, SshStage.AUTH, auth.message)
                SshExecResult.Failure(auth.message)
            } else {
                log(profile, SshStage.EXEC, sanitized.take(120))
                val exec = connection.exec(sanitized, ecoEnabled())
                connection.close()
                exec
            }
        }
    }

    /** Starts the configured tunnel for [profile], enforcing TOFU and authentication first. */
    fun startTunnel(profile: SshProfile): SshTunnelStartResult {
        if (isTunnelRunning(profile.id)) return SshTunnelStartResult.Failure("Tunnel is already running.")
        val connection = connectVerified(profile)
            ?: return SshTunnelStartResult.Failure("Server not verified. Run \"Test connection\" first.")
        return authenticate(profile, connection).let { auth ->
            if (auth is SshAuthResult.Failure) {
                connection.close()
                log(profile, SshStage.AUTH, auth.message)
                SshTunnelStartResult.Failure(auth.message)
            } else {
                when (val started = connection.startTunnel(profile.tunnelLocalPort, profile.tunnelRemoteHost, profile.tunnelRemotePort)) {
                    is SshTunnelStartResult.Success -> {
                        tunnels[profile.id] = started.tunnel
                        log(profile, SshStage.TUNNEL_START, "127.0.0.1:${started.localPort} → ${profile.tunnelRemoteHost}:${profile.tunnelRemotePort}")
                        started
                    }
                    is SshTunnelStartResult.Failure -> {
                        connection.close()
                        log(profile, SshStage.ERROR, started.message)
                        started
                    }
                }
            }
        }
    }

    fun stopTunnel(profile: SshProfile) {
        tunnels.remove(profile.id)?.let { tunnel ->
            tunnel.close()
            log(profile, SshStage.TUNNEL_STOP, "127.0.0.1:${tunnel.localPort}")
        }
    }

    /**
     * Idempotently closes every live tunnel and clears the registry. Called on ViewModel
     * teardown so a finished Activity can never leave a loopback listener or SSH transport
     * behind while the process is still alive (backgrounding / swipe-away / rotation on some
     * devices recreates the ViewModel without killing the process).
     */
    fun closeAll() {
        val ids = tunnels.keys.toList()
        for (id in ids) {
            tunnels.remove(id)?.close()
        }
    }

    /**
     * Opens an interactive PTY shell for [profile] at [cols]×[rows]. Enforces the exact same
     * TOFU gate as every other SSH operation: an unknown or changed fingerprint fails closed
     * before any password/key is sent, and only then does authentication and the shell start.
     */
    fun openShell(profile: SshProfile, cols: Int, rows: Int): ShellOpenOutcome {
        val connection = connectVerified(profile)
            ?: return ShellOpenOutcome.Failed("Server not verified. Run \"Test connection\" first.")
        return authenticate(profile, connection).let { auth ->
            if (auth is SshAuthResult.Failure) {
                connection.close()
                log(profile, SshStage.AUTH, auth.message)
                ShellOpenOutcome.Failed(auth.message)
            } else {
                when (val started = connection.startShell(cols, rows, ecoEnabled())) {
                    is SshShellStartResult.Success -> {
                        log(profile, SshStage.SHELL_OPEN, "${cols}x$rows")
                        ShellOpenOutcome.Connected(started.session)
                    }
                    is SshShellStartResult.Failure -> {
                        connection.close()
                        log(profile, SshStage.ERROR, started.message)
                        ShellOpenOutcome.Failed(started.message)
                    }
                }
            }
        }
    }

    fun isTunnelRunning(profileId: String): Boolean = tunnels[profileId]?.isRunning() == true

    /**
     * Opens the SFTP subsystem for [profile] behind the exact same TOFU gate as every other SSH
     * operation: an unknown or changed host key fails closed *before* any credential is sent, and
     * only then is the client authenticated and SFTP started. The returned session owns its SSH
     * transport and must be closed by the caller.
     */
    fun openFileSession(profile: SshProfile): FileSessionOutcome {
        val connection = connectVerified(profile)
            ?: return FileSessionOutcome.Failed("Server not verified. Run \"Test connection\" first.")
        return authenticate(profile, connection).let { auth ->
            if (auth is SshAuthResult.Failure) {
                connection.close()
                log(profile, SshStage.AUTH, auth.message)
                FileSessionOutcome.Failed(auth.message)
            } else {
                when (val opened = connection.openSftp()) {
                    is SftpStartResult.Success -> {
                        log(profile, SshStage.EXEC, "sftp opened")
                        FileSessionOutcome.Opened(opened.session, connection.fingerprint)
                    }
                    is SftpStartResult.Failure -> {
                        connection.close()
                        log(profile, SshStage.ERROR, opened.message)
                        FileSessionOutcome.Failed(opened.message)
                    }
                }
            }
        }
    }

    /**
     * Starts a long-lived duplex process (stdin/stdout kept open) for [profile], behind the same
     * TOFU gate as every other SSH operation. Used for remote AI agents, whose JSON-RPC sessions run
     * far longer than a single `exec` allows. The returned stream owns its SSH transport.
     */
    fun openProcessStream(profile: SshProfile, command: String): ProcessStreamOutcome {
        if (command.isBlank()) return ProcessStreamOutcome.Failed("Empty command.")
        val connection = connectVerified(profile)
            ?: return ProcessStreamOutcome.Failed("Server not verified. Run \"Test connection\" first.")
        return authenticate(profile, connection).let { auth ->
            if (auth is SshAuthResult.Failure) {
                connection.close()
                log(profile, SshStage.AUTH, auth.message)
                ProcessStreamOutcome.Failed(auth.message)
            } else {
                when (val started = connection.openProcessStream(command)) {
                    is ProcessStreamStartResult.Success -> {
                        log(profile, SshStage.EXEC, "process stream started")
                        ProcessStreamOutcome.Opened(started.stream, connection.fingerprint)
                    }
                    is ProcessStreamStartResult.Failure -> {
                        connection.close()
                        log(profile, SshStage.ERROR, started.message)
                        ProcessStreamOutcome.Failed(started.message)
                    }
                }
            }
        }
    }

    /** Connects and verifies TOFU; returns a live connection on Match, or null (fail-closed). */
    private fun connectVerified(profile: SshProfile): SshConnection? {
        val pinned = secretStore.get(profile.id, SshSecretStore.Slot.HOST_KEY)
        return when (val result = client.connectTransport(profile)) {
            is SshConnectResult.Failure -> {
                log(profile, SshStage.ERROR, result.message)
                null
            }
            is SshConnectResult.Success -> {
                val connection = result.connection
                when (val decision = HostKeyStore.decide(pinned, result.fingerprint)) {
                    is TofuDecision.AcceptFirst -> {
                        connection.close()
                        log(profile, SshStage.CONNECT, "fingerprint not yet confirmed")
                        null
                    }
                    is TofuDecision.Mismatch -> {
                        connection.close()
                        log(profile, SshStage.TOFU_MISMATCH, "pinned=${decision.pinned} presented=${decision.presented}")
                        null
                    }
                    is TofuDecision.Match -> connection
                }
            }
        }
    }

    private fun authenticateAndProbe(profile: SshProfile, connection: SshConnection): TestOutcome {
        return authenticate(profile, connection).let { auth ->
            if (auth is SshAuthResult.Failure) {
                connection.close()
                log(profile, SshStage.AUTH, auth.message)
                TestOutcome.Failed(auth.message)
            } else {
                log(profile, SshStage.AUTH, "authenticated as ${profile.username}")
                val probe = connection.exec("true", ecoEnabled())
                connection.close()
                when (probe) {
                    is SshExecResult.Success -> {
                        log(profile, SshStage.SUCCESS, "connection OK")
                        TestOutcome.Connected(connection.fingerprint)
                    }
                    is SshExecResult.Failure -> {
                        log(profile, SshStage.ERROR, probe.message)
                        TestOutcome.Failed(probe.message)
                    }
                }
            }
        }
    }

    private fun authenticate(profile: SshProfile, connection: SshConnection): SshAuthResult = when (profile.authType) {
        SshAuthType.PASSWORD -> {
            val password = secretStore.get(profile.id, SshSecretStore.Slot.PASSWORD)
                ?: return SshAuthResult.Failure("No password stored for this server.")
            connection.authenticatePassword(profile.username, password)
        }
        SshAuthType.PRIVATE_KEY -> {
            val pem = secretStore.get(profile.id, SshSecretStore.Slot.PRIVATE_KEY)
                ?: return SshAuthResult.Failure("No private key stored for this server.")
            val passphrase = secretStore.get(profile.id, SshSecretStore.Slot.PASSPHRASE)
            when (val key = SshKeyLoader.load(pem, passphrase)) {
                is SshKeyLoader.Result.Failure -> SshAuthResult.Failure(key.message)
                is SshKeyLoader.Result.Success -> connection.authenticatePublicKey(profile.username, key.provider)
            }
        }
    }

    private fun log(profile: SshProfile, stage: SshStage, detail: String? = null) {
        SshLog.record(
            SshLogEntry(
                timestampMillis = System.currentTimeMillis(),
                profileName = profile.name.ifBlank { profile.endpointLabel() },
                stage = stage,
                detail = detail,
            ),
        )
    }
}
