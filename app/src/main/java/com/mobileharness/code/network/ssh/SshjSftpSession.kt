package com.mobileharness.code.network.ssh

import com.mobileharness.code.vps.SftpEntry
import com.mobileharness.code.vps.SftpSession
import java.io.File
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.xfer.FilePermission

/**
 * Real [SftpSession] over sshj's SFTP client, opened on an already authenticated [SSHClient].
 *
 * This is transport only: it performs no TOFU/permission decisions (the caller —
 * [SshController.openFileSession] and [com.mobileharness.code.vps.RemoteFileSystemHandle] — owns
 * those). Closing the session closes both the SFTP subsystem and the SSH transport, so a workspace
 * can never leak a connection.
 */
class SshjSftpSession(
    private val ssh: SSHClient,
    private val sftp: SFTPClient,
) : SftpSession {

    override fun canonicalize(path: String): String? =
        runCatching { sftp.canonicalize(path) }.getOrNull()

    override fun stat(path: String): SftpEntry? =
        runCatching { toEntry(path, sftp.stat(path)) }.getOrNull()

    override fun lstat(path: String): SftpEntry? =
        runCatching { toEntry(path, sftp.lstat(path)) }.getOrNull()

    override fun list(path: String): List<SftpEntry> =
        sftp.ls(path).asSequence()
            .filter { it.name != "." && it.name != ".." }
            .map { toEntry(it.path, it.attributes) }
            .toList()

    override fun readChunk(path: String, offset: Long, maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        val file = sftp.open(path, setOf(OpenMode.READ))
        try {
            val buffer = ByteArray(maxBytes)
            var read = 0
            while (read < maxBytes) {
                val count = file.read(offset + read, buffer, read, maxBytes - read)
                if (count <= 0) break
                read += count
            }
            return if (read == buffer.size) buffer else buffer.copyOf(read)
        } finally {
            runCatching { file.close() }
        }
    }

    override fun writeAll(path: String, bytes: ByteArray, append: Boolean) {
        val modes = if (append) {
            setOf(OpenMode.WRITE, OpenMode.CREAT, OpenMode.APPEND)
        } else {
            setOf(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)
        }
        val file = sftp.open(path, modes)
        try {
            file.write(if (append) file.length() else 0L, bytes, 0, bytes.size)
        } finally {
            runCatching { file.close() }
        }
    }

    override fun mkdirs(path: String) {
        sftp.mkdirs(path)
    }

    override fun remove(path: String) {
        sftp.rm(path)
    }

    override fun removeDir(path: String) {
        sftp.rmdir(path)
    }

    override fun rename(from: String, to: String) {
        sftp.rename(from, to)
    }

    override fun download(remotePath: String, target: File, maxBytes: Long): Long {
        val size = runCatching { sftp.size(remotePath) }.getOrNull()
        if (size != null && maxBytes > 0 && size > maxBytes) {
            throw java.io.IOException("File is too large to download.")
        }
        sftp.get(remotePath, target.absolutePath)
        return target.length()
    }

    override fun upload(source: File, remotePath: String): Long {
        sftp.put(source.absolutePath, remotePath)
        return source.length()
    }

    override fun close() {
        runCatching { sftp.close() }
        runCatching { ssh.disconnect() }
    }

    private fun toEntry(path: String, attributes: FileAttributes): SftpEntry {
        val type = attributes.type
        val name = path.trimEnd('/').substringAfterLast('/')
        return SftpEntry(
            name = name,
            isDirectory = type == FileMode.Type.DIRECTORY,
            sizeBytes = attributes.size,
            lastModifiedMillis = attributes.mtime * 1000L,
            permissions = permissionsOf(attributes),
            isSymlink = type == FileMode.Type.SYMLINK,
        )
    }

    private fun permissionsOf(attributes: FileAttributes): String {
        val permissions = runCatching { attributes.permissions }.getOrNull().orEmpty()
        if (permissions.isEmpty()) return ""
        return buildString {
            append(if (FilePermission.USR_R in permissions) 'r' else '-')
            append(if (FilePermission.USR_W in permissions) 'w' else '-')
            append(if (FilePermission.USR_X in permissions) 'x' else '-')
            append(if (FilePermission.GRP_R in permissions) 'r' else '-')
            append(if (FilePermission.GRP_W in permissions) 'w' else '-')
            append(if (FilePermission.GRP_X in permissions) 'x' else '-')
            append(if (FilePermission.OTH_R in permissions) 'r' else '-')
            append(if (FilePermission.OTH_W in permissions) 'w' else '-')
            append(if (FilePermission.OTH_X in permissions) 'x' else '-')
        }
    }

    private companion object {
        // Kept for symmetry with RemoteResourceInfo-based listings.
        fun nameOf(info: RemoteResourceInfo): String = info.name
    }
}
