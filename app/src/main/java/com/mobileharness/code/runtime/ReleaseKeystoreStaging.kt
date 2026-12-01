package com.mobileharness.code.runtime

import java.io.File
import java.util.UUID

/**
 * Where a release keystore may live while `apksigner` runs.
 *
 * The guest `apksigner` needs a real file, so the user's keystore has to exist somewhere the guest
 * can read. It must **never** be inside the project workspace: that directory is a Git repository,
 * is pushed to GitHub and is copied wholesale into the encrypted project backup. A private signing
 * key in there is one `git add -A` away from being published.
 *
 * The staging area therefore lives in the private Linux rootfs (`<rootfs>/root/.mh-release-keys`,
 * visible in the guest as `/root/.mh-release-keys`), outside the workspace, with owner-only file
 * permissions, and is removed again as soon as the pipeline finishes — including on failure,
 * cancellation and exceptions.
 *
 * This object is plain JVM so the staging rules are unit testable without Android.
 */
object ReleaseKeystoreStaging {

    const val BASE_DIR = ".mh-release-keys"
    const val FILE_NAME = "upload-keystore.jks"

    /** Guest path of the staging base directory. */
    const val GUEST_BASE = "/root/$BASE_DIR"

    /** Host directory used for staging inside [rootfs]. */
    fun baseDir(rootfs: File): File = File(File(rootfs, "root"), BASE_DIR)

    /**
     * Copies [source] into a fresh, owner-only staging directory under [rootfs].
     *
     * @return the staged keystore; always call [StagedKeystore.close] (ideally from `finally`).
     */
    fun stage(rootfs: File, source: File): StagedKeystore {
        require(source.isFile) { "Keystore file does not exist: ${source.name}" }
        val base = baseDir(rootfs).apply { mkdirs() }
        restrictToOwner(base, directory = true)
        val dir = File(base, UUID.randomUUID().toString().replace("-", "").take(16))
        dir.mkdirs()
        restrictToOwner(dir, directory = true)
        val target = File(dir, FILE_NAME)
        try {
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            restrictToOwner(target, directory = false)
        } catch (t: Throwable) {
            target.delete()
            dir.delete()
            throw t
        }
        return StagedKeystore(
            hostFile = target,
            guestPath = "$GUEST_BASE/${dir.name}/$FILE_NAME",
            stagingDir = dir,
        )
    }

    /**
     * Removes staged keystores left behind by a killed process. Safe to call at the start of every
     * release: only one release can run at a time, so nothing here can belong to a live run.
     *
     * @return how many staged directories were removed.
     */
    fun purgeStale(rootfs: File): Int {
        val base = baseDir(rootfs)
        if (!base.isDirectory) return 0
        val children = base.listFiles().orEmpty()
        var removed = 0
        children.forEach { child ->
            val gone = runCatching {
                if (child.isDirectory) child.deleteRecursively() else child.delete()
            }.getOrDefault(false)
            if (gone) removed++
        }
        return removed
    }

    private fun restrictToOwner(file: File, directory: Boolean) {
        // Owner-only access; group/other get nothing. java.io cannot express this exactly, so all
        // broader bits are cleared first and only the owner bits are restored.
        runCatching {
            file.setReadable(false, false)
            file.setWritable(false, false)
            if (directory) file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
            if (directory) file.setExecutable(true, true)
        }
    }
}

/**
 * How a configured release keystore reaches the guest.
 *
 * An Android **host** path (`/data/user/0/<pkg>/files/release/key.jks`) and a PRoot **guest** path
 * (`/workspace/...`, `/root/...`) are different namespaces: the guest only sees what is under the
 * rootfs or explicitly bind-mounted. Deciding by `startsWith("/")` is therefore always true for
 * host paths and silently skips staging, which hands `apksigner` a path that does not exist in the
 * guest. The decision is made on observable facts instead: a path that exists as a host file is a
 * host path and must be staged; a path that only looks like a guest root is passed through.
 */
sealed interface KeystorePlacement {
    /** The guest can already read this path (pre-staged or inside a bind mount); use it as-is. */
    data object AlreadyGuest : KeystorePlacement

    /** A host file the guest cannot see; it must be copied into the private staging area. */
    data class Stage(val hostFile: File) : KeystorePlacement

    /** Neither an existing host file nor a known guest location; the pipeline fails closed. */
    data object Unresolved : KeystorePlacement
}

/** Decides [KeystorePlacement] for a configured `signing.keystorePath`. */
object ReleaseKeystorePlacement {

    /** Guest roots that are bind mounts or rootfs paths the pipeline may be given directly. */
    private val GUEST_ROOTS = listOf("/workspace/", "/root/", "/tmp/", "/home/")

    fun resolve(configuredPath: String): KeystorePlacement {
        if (configuredPath.isBlank()) return KeystorePlacement.Unresolved
        // A file the app can stat is a host path, whatever it looks like. This is checked first
        // because only the host side can answer it.
        val hostFile = File(configuredPath)
        if (runCatching { hostFile.isFile }.getOrDefault(false)) return KeystorePlacement.Stage(hostFile)
        if (GUEST_ROOTS.any { configuredPath.startsWith(it) }) return KeystorePlacement.AlreadyGuest
        return KeystorePlacement.Unresolved
    }
}

/** A staged keystore that deletes itself when closed. */
class StagedKeystore(
    val hostFile: File,
    val guestPath: String,
    /** Directory that holds [hostFile]; removed by [cleanup]. */
    val stagingDir: File,
) : AutoCloseable {

    @Volatile
    private var cleaned = false

    /** Deletes the staged keystore and its directory. Safe to call more than once. */
    fun cleanup(): Boolean {
        if (cleaned) return true
        cleaned = true
        val fileGone = runCatching { !hostFile.exists() || hostFile.delete() }.getOrDefault(false)
        val dirGone = runCatching { !stagingDir.exists() || stagingDir.deleteRecursively() }.getOrDefault(false)
        // Keep the base directory itself: it holds no secret and is reused by the next run.
        return fileGone && dirGone
    }

    override fun close() {
        cleanup()
    }
}

/**
 * Defence in depth so a private keystore can never reach Git, a push or a project backup.
 *
 * This is deliberately independent of `.gitignore`: ignore rules are advisory (they can be
 * overridden with `git add -f`, are absent in imported projects and do not apply to the in-app
 * project backup at all), whereas this guard is enforced in code.
 */
object ReleaseWorkspaceGuard {

    /** Directories that used to hold the staged keystore before it moved out of the workspace. */
    private val LEGACY_STAGED_DIRS = listOf(".release")

    private val KEYSTORE_EXTENSIONS = listOf(".jks", ".keystore", ".p12", ".pfx", ".bks")

    /**
     * True when [relativePath] inside a workspace is a private keystore or a release staging
     * artefact that must never be committed, pushed or backed up.
     */
    fun isPrivateKeystorePath(relativePath: String): Boolean {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return false
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return false
        if (segments.any { it.equals(ReleaseKeystoreStaging.BASE_DIR, ignoreCase = true) }) return true
        if (segments.any { segment -> LEGACY_STAGED_DIRS.any { it.equals(segment, ignoreCase = true) } }) return true
        val name = segments.last().lowercase()
        if (name == ReleaseKeystoreStaging.FILE_NAME) return true
        return KEYSTORE_EXTENSIONS.any { name.endsWith(it) }
    }

    /**
     * Deletes keystores that an older app version left inside [workspace]. Called before a release
     * so previously exposed files do not stay in the Git working tree.
     *
     * @return how many files were removed.
     */
    fun purgeLegacyStagedKeystores(workspace: File): Int {
        if (!workspace.isDirectory) return 0
        var removed = 0
        LEGACY_STAGED_DIRS.forEach { dirName ->
            val dir = File(workspace, dirName)
            if (!dir.isDirectory) return@forEach
            dir.listFiles().orEmpty().forEach { candidate ->
                val relative = candidate.relativeTo(workspace).invariantSeparatorsPath
                if (isPrivateKeystorePath(relative)) {
                    val gone = runCatching {
                        if (candidate.isDirectory) candidate.deleteRecursively() else candidate.delete()
                    }.getOrDefault(false)
                    if (gone) removed++
                }
            }
        }
        return removed
    }

    /** Added to every generated project so accidental `git add` of a keystore is refused. */
    val GITIGNORE_ENTRIES: String = """
        ${ReleaseKeystoreStaging.BASE_DIR}/
        .release/
        .release-output/
        *.jks
        *.keystore
        *.p12
        *.pfx
    """.trimIndent()
}
