package com.mobileharness.code.vps

import java.io.File

/**
 * [FileSystemHandle] over a remote directory, reached through SFTP.
 *
 * Isolation is enforced in two independent layers:
 *
 *  1. **Path normalisation** — every relative path is resolved by [RemotePaths], which rejects
 *     absolute paths and `..` escapes before a single byte is sent.
 *  2. **Server-side canonicalisation** — before acting on a path the handle asks the server for its
 *     `realpath` ([SftpSession.canonicalize]) and requires the result to stay under the *canonical*
 *     root. This is what actually stops a symlink (`/srv/app` → `/etc`) from being used to read or
 *     overwrite something outside the workspace: the phone-side string check alone cannot see
 *     symlinks that only exist on the server.
 *
 * When the target does not exist yet (a create), the deepest existing ancestor is canonicalised
 * instead, so writing through a symlinked parent directory is caught too.
 *
 * Destructive operations never follow a final symlink: deleting a link removes the link, not the
 * directory it points at.
 */
class RemoteFileSystemHandle(
    private val session: SftpSession,
    remoteRoot: String,
    val profileId: String = "",
) : FileSystemHandle {

    private val rootAbs: String = RemotePaths.normalizeRoot(remoteRoot)
        ?: throw FsException("Invalid remote workspace root.")

    private val canonicalRoot: String by lazy {
        session.canonicalize(rootAbs)
            ?: throw FsException("Remote workspace root is not accessible.")
    }

    private var closed = false

    override val isRemote: Boolean get() = true
    override val label: String get() = "remote:$rootAbs"

    /** The configured root, exactly as validated. */
    val root: String get() = rootAbs

    override fun list(relativePath: String): List<FsEntry> {
        val entry = statEntry(relativePath) ?: return emptyList()
        if (!entry.isDirectory) return emptyList()
        val absolute = absoluteOf(relativePath)
        return session.list(absolute)
            .sortedWith(compareByDescending<SftpEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map {
                FsEntry(
                    name = it.name,
                    isDirectory = it.isDirectory,
                    sizeBytes = it.sizeBytes,
                    lastModifiedMillis = it.lastModifiedMillis,
                    isSymlink = it.isSymlink,
                )
            }
    }

    override fun readBytes(relativePath: String): ByteArray {
        val absolute = absoluteOf(relativePath)
        val entry = session.stat(absolute) ?: throw FsException("\"$relativePath\" does not exist.")
        if (entry.isDirectory) throw FsException("\"$relativePath\" is a directory.")
        val size = entry.sizeBytes
        val toRead = if (size in 0 until maxReadBytes) size.toInt() else maxReadBytes
        if (toRead == 0) return ByteArray(0)
        return session.readChunk(absolute, 0L, toRead)
    }

    override fun writeBytes(relativePath: String, bytes: ByteArray) {
        if (bytes.size > FileSystemHandle.MAX_WRITE_BYTES) {
            throw FsException("Payload is too large (max ${FileSystemHandle.MAX_WRITE_BYTES} bytes). Use upload for big files.")
        }
        val absolute = absoluteOf(relativePath)
        val existing = session.lstat(absolute)
        if (existing != null && existing.isDirectory) throw FsException("\"$relativePath\" is a directory.")
        ensureParentDirectory(absolute)
        session.writeAll(absolute, bytes)
    }

    override fun delete(relativePath: String): Boolean {
        val absolute = absoluteOf(relativePath, followFinalComponent = false)
        val entry = session.lstat(absolute) ?: return false
        return runCatching {
            if (entry.isDirectory && !entry.isSymlink) session.removeDir(absolute) else session.remove(absolute)
            true
        }.getOrDefault(false)
    }

    override fun deleteRecursive(relativePath: String): Boolean {
        val absolute = absoluteOf(relativePath, followFinalComponent = false)
        val entry = session.lstat(absolute) ?: return false
        if (entry.isSymlink || !entry.isDirectory) {
            return runCatching { session.remove(absolute); true }.getOrDefault(false)
        }
        return runCatching {
            for (child in session.list(absolute)) {
                val childPath = joinAbsolute(absolute, child.name)
                if (child.isDirectory && !child.isSymlink) deleteTree(childPath) else session.remove(childPath)
            }
            session.removeDir(absolute)
            true
        }.getOrDefault(false)
    }

    override fun mkdir(relativePath: String) {
        val absolute = absoluteOf(relativePath)
        val existing = session.lstat(absolute)
        if (existing != null && !existing.isDirectory) throw FsException("\"$relativePath\" is a file.")
        session.mkdirs(absolute)
    }

    override fun stat(relativePath: String): FsStat? {
        val entry = statEntry(relativePath) ?: return null
        return FsStat(
            name = entry.name,
            isDirectory = entry.isDirectory,
            sizeBytes = entry.sizeBytes,
            lastModifiedMillis = entry.lastModifiedMillis,
            permissions = entry.permissions,
            isSymlink = entry.isSymlink,
        )
    }

    override fun rename(fromRelative: String, toRelative: String) {
        val from = absoluteOf(fromRelative, followFinalComponent = false)
        val to = absoluteOf(toRelative)
        if (session.lstat(from) == null) throw FsException("\"$fromRelative\" does not exist.")
        if (session.lstat(to) != null) throw FsException("Target already exists.")
        ensureParentDirectory(to)
        session.rename(from, to)
    }

    override fun downloadTo(relativePath: String, target: File): Long {
        val absolute = absoluteOf(relativePath)
        val entry = session.stat(absolute) ?: throw FsException("\"$relativePath\" does not exist.")
        if (entry.isDirectory) throw FsException("\"$relativePath\" is a directory.")
        target.parentFile?.mkdirs()
        return session.download(absolute, target, FileSystemHandle.MAX_TRANSFER_BYTES)
    }

    override fun uploadFrom(relativePath: String, source: File): Long {
        if (!source.isFile) throw FsException("Source file does not exist.")
        if (source.length() > FileSystemHandle.MAX_TRANSFER_BYTES) throw FsException("Source file is too large.")
        val absolute = absoluteOf(relativePath)
        val existing = session.lstat(absolute)
        if (existing != null && existing.isDirectory) throw FsException("\"$relativePath\" is a directory.")
        ensureParentDirectory(absolute)
        return session.upload(source, absolute)
    }

    /** Releases the underlying transport. Idempotent. */
    fun closeQuietly() {
        if (closed) return
        closed = true
        runCatching { session.close() }
    }

    // ---- internals -------------------------------------------------------------------------

    private fun statEntry(relativePath: String): SftpEntry? {
        val absolute = absoluteOf(relativePath)
        return session.lstat(absolute)
    }

    /**
     * Resolves, confines and canonicalises [relativePath], returning a safe absolute path.
     *
     * [followFinalComponent] must be `false` for operations that act on a link *itself* (delete,
     * rename source). In that case the parent directory is what has to be contained: following the
     * link would wrongly reject deleting a symlink that points outside the workspace, even though
     * deleting the link does not touch its target.
     */
    private fun absoluteOf(relativePath: String, followFinalComponent: Boolean = true): String {
        if (closed) throw FsException("Remote session is closed.")
        val verdict = RemotePaths.resolve(rootAbs, relativePath)
        val absolute = when (verdict) {
            is RemotePaths.Verdict.Ok -> verdict.absolute
            is RemotePaths.Verdict.Denied -> throw FsException(verdict.reason)
        }
        verifyContained(absolute, followFinalComponent)
        return absolute
    }

    /**
     * Requires the *server-resolved* form of [absolute] to stay inside the canonical root. For a
     * path that does not exist yet, the deepest existing ancestor is canonicalised and the missing
     * tail re-appended.
     */
    private fun verifyContained(absolute: String, followFinalComponent: Boolean) {
        val target = if (followFinalComponent || absolute == canonicalRoot) absolute else RemotePaths.parent(absolute)
        if (target == "/") {
            // Only reachable for a single-segment root, which RemotePaths already rejects.
            throw FsException("Path escapes the workspace root.")
        }
        val real = session.canonicalize(target) ?: canonicalizedAncestor(target)
        if (real == null || !RemotePaths.isWithin(canonicalRoot, real)) {
            throw FsException("Path escapes the workspace root.")
        }
    }

    private fun canonicalizedAncestor(absolute: String): String? {
        var current = absolute
        val tail = ArrayDeque<String>()
        while (true) {
            val real = session.canonicalize(current)
            if (real != null) {
                if (tail.isEmpty()) return real
                return RemotePaths.normalizeAbsolute(real + "/" + tail.joinToString("/"))
            }
            val parent = RemotePaths.parent(current)
            if (parent == "/" || parent == current) return null
            tail.addFirst(RemotePaths.name(current))
            current = parent
        }
    }

    private fun ensureParentDirectory(absolute: String) {
        val parent = RemotePaths.parent(absolute)
        if (parent == "/" || parent == canonicalRoot) return
        // Follow symlinks here: a symlinked directory that resolves inside the root is a valid
        // parent. Its containment was already verified by [verifyContained].
        val existing = session.stat(parent)
        if (existing?.isDirectory == true) return
        if (existing != null) throw FsException("Parent is not a directory.")
        session.mkdirs(parent)
    }

    private fun deleteTree(absolute: String) {
        for (child in session.list(absolute)) {
            val childPath = joinAbsolute(absolute, child.name)
            if (child.isDirectory && !child.isSymlink) deleteTree(childPath) else session.remove(childPath)
        }
        session.removeDir(absolute)
    }

    private fun joinAbsolute(parent: String, name: String): String =
        if (parent == "/") "/$name" else "$parent/$name"
}
