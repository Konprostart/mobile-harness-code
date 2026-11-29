package com.mobileharness.code.network.ssh

import com.mobileharness.code.vps.FsException
import com.mobileharness.code.vps.RemoteFileSystemHandle
import com.mobileharness.code.vps.RemoteFsOpener
import com.mobileharness.code.vps.RemoteFsSession

/**
 * Android binding of [RemoteFsOpener] onto the existing [SshController].
 *
 * Security is entirely inherited from the SSH stack: the controller verifies the pinned host key
 * (TOFU, fail-closed) and authenticates from the Keystore-backed [SshSecretStore] before SFTP is
 * opened, and the returned [RemoteFileSystemHandle] confines every path to the workspace root. The
 * resolver only ever returns a profile the app already stores — no credential is ever passed to this
 * class or to the caller.
 */
class SshRemoteFsOpener(
    private val controller: SshController,
    private val profileResolver: (String) -> SshProfile?,
) : RemoteFsOpener {

    override fun open(profileId: String, remoteRoot: String): RemoteFsSession {
        val profile = profileResolver(profileId)
            ?: throw FsException("Unknown SSH server.")
        return when (val outcome = controller.openFileSession(profile)) {
            is SshController.FileSessionOutcome.Failed -> throw FsException(outcome.message)
            is SshController.FileSessionOutcome.Opened -> {
                val handle = try {
                    RemoteFileSystemHandle(outcome.session, remoteRoot, profile.id)
                } catch (t: Throwable) {
                    runCatching { outcome.session.close() }
                    throw t
                }
                RemoteFsSession(handle) { outcome.session.close() }
            }
        }
    }
}
