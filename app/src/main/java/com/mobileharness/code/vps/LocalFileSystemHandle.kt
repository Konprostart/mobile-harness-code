package com.mobileharness.code.vps

import com.mobileharness.code.workspace.WorkspaceIsolation
import java.io.File

/**
 * [FileSystemHandle] over a local directory.
 *
 * Containment reuses the app's existing [WorkspaceIsolation.resolve], so the local transport keeps
 * exactly the canonical-path guarantees the local workspace already has (symlinks resolved, `..`
 * rejected, absolute paths rejected). Nothing about the local workspace/terminal/build behaviour is
 * changed by this class — it is a read/write view over an existing directory.
 */
class LocalFileSystemHandle(private val rootDir: File) : FileSystemHandle {

    private val root: File = rootDir.canonicalFile.also {
        if (!it.exists()) it.mkdirs()
        if (!it.isDirectory) throw FsException("Workspace root is not a directory.")
    }

    override val isRemote: Boolean get() = false
    override val label: String get() = root.name.ifBlank { "local" }

    override fun list(relativePath: String): List<FsEntry> {
        val dir = resolve(relativePath)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles().orEmpty()
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map { entry ->
                FsEntry(
                    name = entry.name,
                    isDirectory = entry.isDirectory,
                    sizeBytes = if (entry.isFile) entry.length() else 0L,
                    lastModifiedMillis = entry.lastModified(),
                    isSymlink = isSymlink(entry),
                )
            }
    }

    override fun readBytes(relativePath: String): ByteArray {
        val file = resolve(relativePath)
        if (!file.isFile) throw FsException("\"$relativePath\" is not a file.")
        if (file.length() > maxReadBytes) {
            return file.inputStream().use { input ->
                val buffer = ByteArray(maxReadBytes)
                var read = 0
                while (read < maxReadBytes) {
                    val count = input.read(buffer, read, maxReadBytes - read)
                    if (count <= 0) break
                    read += count
                }
                buffer.copyOf(read)
            }
        }
        return file.readBytes()
    }

    override fun writeBytes(relativePath: String, bytes: ByteArray) {
        if (bytes.size > FileSystemHandle.MAX_WRITE_BYTES) {
            throw FsException("Payload is too large (max ${FileSystemHandle.MAX_WRITE_BYTES} bytes).")
        }
        val file = resolve(relativePath)
        if (file.isDirectory) throw FsException("\"$relativePath\" is a directory.")
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    override fun delete(relativePath: String): Boolean {
        val file = resolve(relativePath)
        if (!file.exists()) return false
        if (file.isDirectory) return file.delete() // only succeeds when empty
        return file.delete()
    }

    override fun deleteRecursive(relativePath: String): Boolean {
        val file = resolve(relativePath)
        if (!file.exists()) return false
        // Never follow a symlink out of the workspace: delete the link itself.
        if (isSymlink(file) || !file.isDirectory) return file.delete()
        return file.deleteRecursively()
    }

    override fun mkdir(relativePath: String) {
        val dir = resolve(relativePath)
        if (dir.exists() && !dir.isDirectory) throw FsException("\"$relativePath\" is a file.")
        if (!dir.mkdirs() && !dir.isDirectory) throw FsException("Could not create directory.")
    }

    override fun stat(relativePath: String): FsStat? {
        val file = runCatching { resolve(relativePath) }.getOrNull() ?: return null
        if (!file.exists()) return null
        return FsStat(
            name = file.name,
            isDirectory = file.isDirectory,
            sizeBytes = if (file.isFile) file.length() else 0L,
            lastModifiedMillis = file.lastModified(),
            permissions = if (file.canExecute()) "x" else "",
            isSymlink = isSymlink(file),
        )
    }

    override fun rename(fromRelative: String, toRelative: String) {
        val source = resolve(fromRelative)
        if (!source.exists()) throw FsException("\"$fromRelative\" does not exist.")
        val target = resolve(toRelative)
        target.parentFile?.mkdirs()
        if (target.exists()) throw FsException("Target already exists.")
        if (!source.renameTo(target)) throw FsException("Could not rename.")
    }

    override fun downloadTo(relativePath: String, target: File): Long {
        val file = resolve(relativePath)
        if (!file.isFile) throw FsException("\"$relativePath\" is not a file.")
        target.parentFile?.mkdirs()
        file.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target.length()
    }

    override fun uploadFrom(relativePath: String, source: File): Long {
        if (!source.isFile) throw FsException("Source file does not exist.")
        val target = resolve(relativePath)
        if (target.isDirectory) throw FsException("\"$relativePath\" is a directory.")
        target.parentFile?.mkdirs()
        source.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target.length()
    }

    private fun resolve(relativePath: String): File {
        // An empty path is the workspace root itself (used to list the top level).
        if (relativePath.trim().isEmpty()) return root
        return when (val verdict = WorkspaceIsolation.resolve(root, relativePath)) {
            is WorkspaceIsolation.Verdict.Ok -> verdict.file
            is WorkspaceIsolation.Verdict.Denied -> throw FsException(verdict.reason)
        }
    }

    private fun isSymlink(file: File): Boolean =
        runCatching { file.canonicalFile != file.absoluteFile }.getOrDefault(false)
}
