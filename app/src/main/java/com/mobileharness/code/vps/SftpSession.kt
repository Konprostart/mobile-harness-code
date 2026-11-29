package com.mobileharness.code.vps

import java.io.File

/**
 * Transport abstraction for SFTP. [RemoteFileSystemHandle] is written against this interface only,
 * so the entire remote-workspace logic (root confinement, symlink checks, recursive deletes, large
 * transfers) is unit-testable with an in-memory fake and no SSH server.
 *
 * The real implementation is [com.mobileharness.code.network.ssh.SshjSftpSession] over sshj.
 * Every method takes an *absolute* path: callers must have resolved and confined it first.
 */
interface SftpSession : AutoCloseable {

    /**
     * Server-side `realpath`: resolves every symlink in [path] and returns the canonical absolute
     * path. Returns `null` when the path (or its parent chain) does not exist. This is the primary
     * defence against a symlink redirecting an operation outside the workspace root.
     */
    fun canonicalize(path: String): String?

    /** Metadata of [path] following symlinks, or `null` when missing. */
    fun stat(path: String): SftpEntry?

    /** Metadata of [path] without following a final symlink, or `null` when missing. */
    fun lstat(path: String): SftpEntry?

    /** Entries of the directory [path] (names only, no `.`/`..`). */
    fun list(path: String): List<SftpEntry>

    /** Read at most [maxBytes] starting at [offset]. */
    fun readChunk(path: String, offset: Long, maxBytes: Int): ByteArray

    /** Create or replace [path] with [bytes]; [append] appends instead of truncating. */
    fun writeAll(path: String, bytes: ByteArray, append: Boolean = false)

    /** Create [path] and all missing parents. */
    fun mkdirs(path: String)

    /** Remove a file (or symlink — the link itself, never its target). */
    fun remove(path: String)

    /** Remove an empty directory. */
    fun removeDir(path: String)

    /** Rename/move within the server. */
    fun rename(from: String, to: String)

    /** Stream [remotePath] into [target]; returns bytes written. */
    fun download(remotePath: String, target: File, maxBytes: Long): Long

    /** Stream [source] to [remotePath]; returns bytes written. */
    fun upload(source: File, remotePath: String): Long
}

/** One SFTP entry. [isSymlink] reflects the entry itself, not its target. */
data class SftpEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val permissions: String = "",
    val isSymlink: Boolean = false,
)

/**
 * Opens an isolated file-system view for one server + root. The Android implementation binds this
 * to the existing [com.mobileharness.code.network.ssh.SshController] (TOFU + Keystore auth); tests
 * bind it to an in-memory fake.
 */
fun interface RemoteFsOpener {
    /** Opens a session; the caller must close it. Throws [FsException] on failure (fail closed). */
    fun open(profileId: String, remoteRoot: String): RemoteFsSession
}

/** An open remote workspace view plus the transport that owns it. */
class RemoteFsSession(
    val handle: RemoteFileSystemHandle,
    private val closer: () -> Unit = {},
) : AutoCloseable {
    override fun close() {
        closer()
        handle.closeQuietly()
    }
}
