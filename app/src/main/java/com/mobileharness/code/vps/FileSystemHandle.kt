package com.mobileharness.code.vps

import java.io.File

/**
 * Unified, transport-agnostic interface for file-system operations.
 *
 * Both local ([LocalFileSystemHandle]) and remote ([RemoteFileSystemHandle] over SFTP) implement
 * this interface so the rest of the VPS subsystem can work with either without knowing the
 * transport. All paths are *relative to a workspace root* resolved by the implementation; absolute
 * paths are rejected and `..` can never escape the root.
 *
 * Bounds: [readBytes] returns at most [maxReadBytes] and [writeBytes] refuses payloads larger than
 * [MAX_WRITE_BYTES]. Larger transfers must go through [downloadTo] / [uploadFrom], which stream.
 *
 * Error model: a *missing* target is not an error for [delete]/[deleteRecursive]/[stat] (they
 * signal it with `false`/`null`); everything else that goes wrong (path violation, network, auth,
 * permission) throws [FsException].
 */
interface FileSystemHandle {
    /** Maximum bytes returned by a single [readBytes] call. */
    val maxReadBytes: Int get() = MAX_READ_BYTES

    /** `true` when this handle operates over the network instead of local storage. */
    val isRemote: Boolean get() = false

    /** A short, human-readable label of the backing store (never contains credentials). */
    val label: String get() = "local"

    /** List the entries of a directory. Returns an empty list for a file or an empty directory. */
    fun list(relativePath: String): List<FsEntry>

    /** Read a file's raw bytes; truncated to [maxReadBytes] when larger. */
    fun readBytes(relativePath: String): ByteArray

    /** Read a text file; decoded as UTF-8 after [readBytes]. */
    fun readText(relativePath: String): String = readBytes(relativePath).toString(Charsets.UTF_8)

    /** Write [bytes] to a file, creating parent directories. */
    fun writeBytes(relativePath: String, bytes: ByteArray)

    /** Convenience: write a UTF-8 string. */
    fun writeText(relativePath: String, text: String) =
        writeBytes(relativePath, text.toByteArray(Charsets.UTF_8))

    /** Delete a file or an *empty* directory. Returns `false` when the path does not exist. */
    fun delete(relativePath: String): Boolean

    /** Delete a directory and all its contents recursively. Returns `false` when not found. */
    fun deleteRecursive(relativePath: String): Boolean

    /** Create a directory (and all missing parents). */
    fun mkdir(relativePath: String)

    /** Return file/directory metadata, or `null` when the path does not exist. */
    fun stat(relativePath: String): FsStat?

    /** Returns `true` when [relativePath] exists (file or directory). */
    fun exists(relativePath: String): Boolean = stat(relativePath) != null

    /** Rename (or move) a path within the same workspace root. */
    fun rename(fromRelative: String, toRelative: String)

    /** Copy the file at [relativePath] into [target] on the device. Returns the bytes written. */
    fun downloadTo(relativePath: String, target: File): Long {
        val bytes = readBytes(relativePath)
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
        return bytes.size.toLong()
    }

    /** Copy [source] from the device into the workspace at [relativePath]. Returns the bytes sent. */
    fun uploadFrom(relativePath: String, source: File): Long {
        if (!source.isFile) throw FsException("Source file does not exist.")
        val bytes = source.readBytes()
        writeBytes(relativePath, bytes)
        return bytes.size.toLong()
    }

    companion object {
        const val MAX_READ_BYTES = 2 * 1024 * 1024        // 2 MB
        const val MAX_WRITE_BYTES = 10 * 1024 * 1024       // 10 MB
        const val MAX_TRANSFER_BYTES = 4L * 1024 * 1024 * 1024 // 4 GB per streamed transfer
    }
}

/** Metadata for one file-system entry. */
data class FsStat(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val permissions: String = "",   // e.g. "rwxr-xr-x"; empty when unknown
    val isSymlink: Boolean = false,
)

/** One entry returned by [FileSystemHandle.list]. */
data class FsEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isSymlink: Boolean = false,
)

/** Thrown for hard errors (path violation, network failure, auth error). */
class FsException(message: String, cause: Throwable? = null) : Exception(message, cause)
