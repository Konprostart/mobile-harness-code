package com.mobileharness.code.runtime

import java.io.File

/**
 * Containment rules for untrusted tar archives.
 *
 * The runtime installer unpacks rootfs, Node.js and stack overlays into
 * directories that live inside app-private storage. Entry *names* were already
 * validated, but symlink *targets* were passed to `Os.symlink` verbatim. Two
 * concrete escapes were possible:
 *
 *  1. An entry such as `foo -> ../../shared_prefs/x` created a link whose host
 *     resolution leaves the extraction root.
 *  2. A later regular-file entry named `foo` wrote **through** that link,
 *     because `FileOutputStream` follows the final component.
 *
 * Absolute targets are legitimate inside the guest: PRoot maps the rootfs to
 * `/`, so `/etc/alternatives/awk` must keep working. Created verbatim on the
 * host, however, that same link points at the *device* `/etc`. Absolute targets
 * are therefore rewritten to the equivalent root-relative link, which resolves
 * to the identical guest path while staying inside the extraction root on the
 * host. Relative targets are preserved byte-for-byte and only validated.
 *
 * Everything here fails closed: an unresolvable or escaping target is rejected
 * instead of being created.
 */
internal object ArchivePathGuard {

    /**
     * Returns the link target that should be written for a symlink entry, or
     * throws if the target cannot be fully contained inside [root].
     *
     * @param root extraction root that must contain the resulting link
     * @param link absolute path of the link itself (already validated)
     * @param target raw `linkName` from the archive
     */
    fun safeSymlinkTarget(root: File, link: File, target: String): String {
        require(target.isNotBlank()) { "Archive symlink has an empty target" }
        if (target.indexOf('\u0000') >= 0) {
            throw IllegalArgumentException("Archive symlink target contains a NUL byte")
        }
        val rootPath = root.canonicalFile.toPath()
        val linkParentPath = (link.parentFile ?: root).canonicalFile.toPath()
        require(linkParentPath.startsWith(rootPath)) { "Archive symlink escapes runtime" }

        if (!target.startsWith('/')) {
            // Relative links (including `../lib/node_modules/...`) must resolve
            // inside the root; they are stored unchanged so guest behaviour is
            // byte-identical to the archive.
            val resolved = File(linkParentPath.toFile(), target).canonicalFile.toPath()
            require(resolved.startsWith(rootPath)) { "Archive symlink escapes runtime" }
            return target
        }

        // Guest-absolute target: resolve it as the guest would (against the
        // rootfs root), then store the equivalent root-relative link.
        val guestPath = File(root, target.trimStart('/')).canonicalFile.toPath()
        require(guestPath.startsWith(rootPath)) { "Archive symlink escapes runtime" }
        val relative = linkParentPath.relativize(guestPath).toString()
        require(relative.isNotEmpty()) { "Archive symlink escapes runtime" }
        return relative
    }

    /**
     * Deletes a pre-existing symbolic link at [path] before a tar entry writes
     * to it, so an archive cannot redirect a regular-file write outside the
     * extraction root. Regular files and directories are left untouched so
     * ordinary overwrite semantics are preserved.
     *
     * @return true when a link was removed
     */
    fun clearSymlink(path: File): Boolean {
        if (!java.nio.file.Files.isSymbolicLink(path.toPath())) return false
        return path.delete()
    }
}
