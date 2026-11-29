package com.mobileharness.code.vps

import java.io.File
import java.io.IOException

/**
 * In-memory [SftpSession] used by the remote-workspace tests.
 *
 * It models a tiny POSIX tree (`/` root, directories, files, symlinks) and — importantly —
 * implements `canonicalize` the way a real SFTP server does (resolving every symlink in the path, or
 * returning `null` when a component is missing). That lets the tests exercise the *server-side*
 * containment checks in [RemoteFileSystemHandle] without an SSH server.
 */
class FakeSftpSession : SftpSession {

    private class Node(
        var isDirectory: Boolean,
        var bytes: ByteArray = ByteArray(0),
        var symlinkTarget: String? = null,
        var mtime: Long = 1_000L,
        var permissions: String = if (isDirectory) "rwxr-xr-x" else "rw-r--r--",
    )

    private val nodes = LinkedHashMap<String, Node>().apply {
        put("/", Node(isDirectory = true))
    }

    var closed = false
        private set
    var failNextWrite = false
    var operations = 0
        private set

    fun addDirectory(path: String) {
        mkdirs(path)
    }

    fun addFile(path: String, content: ByteArray) {
        val parent = RemotePaths.parent(path)
        mkdirs(parent)
        nodes[path] = Node(isDirectory = false, bytes = content)
    }

    fun addSymlink(path: String, target: String) {
        val parent = RemotePaths.parent(path)
        mkdirs(parent)
        nodes[path] = Node(isDirectory = false, symlinkTarget = target)
    }

    fun readFile(path: String): ByteArray? = nodes[path]?.bytes

    override fun canonicalize(path: String): String? {
        val normalized = RemotePaths.normalizeAbsolute(path) ?: return null
        val resolved = resolveSymlinks(normalized) ?: return null
        return if (nodes.containsKey(resolved)) resolved else null
    }

    override fun stat(path: String): SftpEntry? {
        operations++
        val resolved = resolveSymlinks(RemotePaths.normalizeAbsolute(path) ?: return null) ?: return null
        return entryOf(resolved)
    }

    override fun lstat(path: String): SftpEntry? {
        operations++
        val normalized = RemotePaths.normalizeAbsolute(path) ?: return null
        return entryOf(normalized)
    }

    override fun list(path: String): List<SftpEntry> {
        operations++
        val normalized = RemotePaths.normalizeAbsolute(path) ?: return emptyList()
        val resolved = resolveSymlinks(normalized) ?: return emptyList()
        val node = nodes[resolved] ?: return emptyList()
        if (!node.isDirectory) return emptyList()
        val prefix = if (resolved == "/") "/" else "$resolved/"
        return nodes.keys.asSequence()
            .filter { it.startsWith(prefix) && it != resolved }
            .filter { it.removePrefix(prefix).contains('/').not() }
            .sorted()
            .mapNotNull { entryOf(it) }
            .toList()
    }

    override fun readChunk(path: String, offset: Long, maxBytes: Int): ByteArray {
        operations++
        val resolved = resolveSymlinks(RemotePaths.normalizeAbsolute(path) ?: throw IOException("bad path"))
            ?: throw IOException("no such file")
        val node = nodes[resolved] ?: throw IOException("no such file")
        if (node.isDirectory) throw IOException("is a directory")
        val from = offset.toInt().coerceAtLeast(0)
        if (from >= node.bytes.size) return ByteArray(0)
        val to = minOf(node.bytes.size, from + maxOf(0, maxBytes))
        return node.bytes.copyOfRange(from, to)
    }

    override fun writeAll(path: String, bytes: ByteArray, append: Boolean) {
        operations++
        if (failNextWrite) {
            failNextWrite = false
            throw IOException("connection reset")
        }
        val normalized = RemotePaths.normalizeAbsolute(path) ?: throw IOException("bad path")
        val parent = RemotePaths.parent(normalized)
        // The server resolves symlinks in the parent chain before writing, exactly like a real SFTP
        // server does; without this, writing through a symlinked directory would be misjudged.
        val resolvedParent = resolveSymlinks(parent) ?: parent
        val parentNode = nodes[resolvedParent] ?: throw IOException("missing parent")
        if (!parentNode.isDirectory) throw IOException("parent is not a directory")
        val target = "$resolvedParent/${RemotePaths.name(normalized)}"
        val existing = nodes[target]
        if (existing != null && existing.isDirectory) throw IOException("is a directory")
        val merged = if (append && existing != null) existing.bytes + bytes else bytes
        nodes[target] = Node(isDirectory = false, bytes = merged)
    }

    override fun mkdirs(path: String) {
        operations++
        val normalized = RemotePaths.normalizeAbsolute(path) ?: throw IOException("bad path")
        var current = ""
        for (segment in normalized.split('/').filter { it.isNotEmpty() }) {
            current = "$current/$segment"
            val node = nodes[current]
            if (node == null) {
                nodes[current] = Node(isDirectory = true)
            } else if (!node.isDirectory) {
                throw IOException("$current is a file")
            }
        }
    }

    override fun remove(path: String) {
        operations++
        val normalized = RemotePaths.normalizeAbsolute(path) ?: throw IOException("bad path")
        val node = nodes[normalized] ?: throw IOException("no such file")
        if (node.isDirectory) throw IOException("is a directory")
        nodes.remove(normalized)
    }

    override fun removeDir(path: String) {
        operations++
        val normalized = RemotePaths.normalizeAbsolute(path) ?: throw IOException("bad path")
        val node = nodes[normalized] ?: throw IOException("no such directory")
        if (!node.isDirectory) throw IOException("not a directory")
        val prefix = if (normalized == "/") "/" else "$normalized/"
        if (nodes.keys.any { it.startsWith(prefix) && it != normalized }) {
            throw IOException("directory not empty")
        }
        nodes.remove(normalized)
    }

    override fun rename(from: String, to: String) {
        operations++
        val source = RemotePaths.normalizeAbsolute(from) ?: throw IOException("bad path")
        val target = RemotePaths.normalizeAbsolute(to) ?: throw IOException("bad path")
        val node = nodes[source] ?: throw IOException("no such file")
        if (nodes.containsKey(target)) throw IOException("target exists")
        nodes[target] = node
        nodes.remove(source)
        val prefix = "$source/"
        val moved = nodes.keys.filter { it.startsWith(prefix) }
        for (old in moved) {
            val content = nodes.remove(old) ?: continue
            nodes[target + old.removePrefix(source)] = content
        }
    }

    override fun download(remotePath: String, target: File, maxBytes: Long): Long {
        operations++
        val resolved = resolveSymlinks(RemotePaths.normalizeAbsolute(remotePath) ?: throw IOException("bad path"))
            ?: throw IOException("no such file")
        val node = nodes[resolved] ?: throw IOException("no such file")
        if (node.isDirectory) throw IOException("is a directory")
        if (maxBytes > 0 && node.bytes.size > maxBytes) throw IOException("too large")
        target.parentFile?.mkdirs()
        target.writeBytes(node.bytes)
        return target.length()
    }

    override fun upload(source: File, remotePath: String): Long {
        operations++
        val normalized = RemotePaths.normalizeAbsolute(remotePath) ?: throw IOException("bad path")
        val resolvedParent = resolveSymlinks(RemotePaths.parent(normalized)) ?: RemotePaths.parent(normalized)
        val parent = nodes[resolvedParent] ?: throw IOException("missing parent")
        if (!parent.isDirectory) throw IOException("parent is not a directory")
        nodes["$resolvedParent/${RemotePaths.name(normalized)}"] = Node(isDirectory = false, bytes = source.readBytes())
        return source.length()
    }

    override fun close() {
        closed = true
    }

    // ---- internals -------------------------------------------------------------------------

    private fun entryOf(path: String): SftpEntry? {
        val node = nodes[path] ?: return null
        val name = RemotePaths.name(path)
        return SftpEntry(
            name = name,
            isDirectory = node.isDirectory,
            sizeBytes = node.bytes.size.toLong(),
            lastModifiedMillis = node.mtime,
            permissions = node.permissions,
            isSymlink = node.symlinkTarget != null,
        )
    }

    private fun resolveSymlinks(absolute: String): String? {
        var current = absolute
        var hops = 0
        while (hops++ < 40) {
            val parts = current.split('/').filter { it.isNotEmpty() }
            var built = ""
            var replaced = false
            for ((index, segment) in parts.withIndex()) {
                val candidate = "$built/$segment"
                val node = nodes[candidate]
                if (node == null) {
                    // A missing component: this path does not resolve to anything.
                    return if (replaced) null else current
                }
                val target = node.symlinkTarget
                if (target != null) {
                    val base = if (target.startsWith("/")) target else "$built/$target"
                    val resolvedTarget = RemotePaths.normalizeAbsolute(base) ?: return null
                    val rest = parts.drop(index + 1)
                    current = if (rest.isEmpty()) resolvedTarget else "$resolvedTarget/" + rest.joinToString("/")
                    replaced = true
                    break
                }
                built = candidate
            }
            if (!replaced) return current
        }
        return null
    }
}
