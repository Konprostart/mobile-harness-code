package com.mobileharness.code.vps

/**
 * Pure, transport-independent path confinement for remote workspaces.
 *
 * Every remote file operation is expressed as a path *relative to a workspace root*. This object is
 * the single place that turns such a relative path into an absolute POSIX path and decides whether
 * it is still inside the root. It never touches the network and never touches the file system, so
 * it is exhaustively unit-testable and is used identically by every transport.
 *
 * The rules are deliberately strict and fail closed:
 *  - a root must be an absolute, already-normalised POSIX path that is not `/` itself,
 *  - a relative path must not be absolute, must not contain control characters and is normalised
 *    (`//`, `.` and `..` segments are resolved) before being joined to the root,
 *  - the joined result must stay under the root ([isWithin]) — anything else is denied.
 *
 * Normalising `a/../b` to `b` is intentional: the result is re-checked against the root, so a
 * caller cannot use `..` to escape, while harmless relative segments keep working.
 */
object RemotePaths {

    /** Maximum accepted length of either a root or a relative path. */
    const val MAX_PATH_CHARS = 1024

    /** Maximum number of segments in a normalised relative path. */
    const val MAX_DEPTH = 64

    /** Result of resolving a relative path against a root. */
    sealed interface Verdict {
        /** [relative] is the normalised relative path (possibly empty = the root itself). */
        data class Ok(val absolute: String, val relative: String) : Verdict

        data class Denied(val reason: String) : Verdict
    }

    /**
     * Normalises an absolute workspace root, returning `null` when it is unusable.
     * `"/"` is rejected: a workspace that is the whole server would defeat the isolation.
     */
    fun normalizeRoot(raw: String): String? {
        val root = raw.trim()
        if (root.isEmpty() || root.length > MAX_PATH_CHARS) return null
        if (!root.startsWith("/")) return null
        if (root.any { it.code < 0x20 || it.code == 0x7f }) return null
        val parts = root.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) return null
        if (parts.any { it == ".." }) return null
        if (parts.size > MAX_DEPTH) return null
        return "/" + parts.joinToString("/")
    }

    /**
     * Normalises a relative path to `a/b/c` form, or `""` for the root itself. Returns `null` when
     * the path is absolute, blank, too long, or escapes above the root.
     */
    fun normalizeRelative(raw: String): String? {
        val rel = raw.trim()
        // An empty relative path denotes the workspace root itself.
        if (rel.isEmpty()) return ""
        if (rel.length > MAX_PATH_CHARS) return null
        if (rel.startsWith('/')) return null
        if (rel.any { it.code < 0x20 || it.code == 0x7f }) return null
        val out = ArrayList<String>()
        for (part in rel.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> {
                    if (out.isEmpty()) return null // would escape the root
                    out.removeAt(out.size - 1)
                }
                else -> out.add(part)
            }
        }
        if (out.size > MAX_DEPTH) return null
        return out.joinToString("/")
    }

    /** Resolves [relative] against [root], enforcing containment. */
    fun resolve(root: String, relative: String): Verdict {
        val normalizedRoot = normalizeRoot(root)
            ?: return Verdict.Denied("Invalid workspace root.")
        val normalizedRelative = normalizeRelative(relative)
            ?: return Verdict.Denied("Path is not allowed.")
        val absolute = if (normalizedRelative.isEmpty()) normalizedRoot else "$normalizedRoot/$normalizedRelative"
        if (!isWithin(normalizedRoot, absolute)) {
            return Verdict.Denied("Path escapes the workspace root.")
        }
        return Verdict.Ok(absolute, normalizedRelative)
    }

    /** `true` when [candidate] is [root] or lies below it. Both are normalised and absolute. */
    fun isWithin(root: String, candidate: String): Boolean {
        val normalizedRoot = normalizeRoot(root) ?: return false
        val normalizedCandidate = normalizeAbsolute(candidate) ?: return false
        return normalizedCandidate == normalizedRoot || normalizedCandidate.startsWith("$normalizedRoot/")
    }

    /**
     * Normalises an absolute path that is already assumed to be inside the tree (for example a
     * `realpath` result from the server). Unlike [normalizeRoot] a single segment is allowed, and
     * `..` is *resolved* rather than rejected, because resolving is what `realpath` performs.
     */
    fun normalizeAbsolute(raw: String): String? {
        val path = raw.trim()
        if (path.isEmpty() || path.length > MAX_PATH_CHARS) return null
        if (!path.startsWith("/")) return null
        if (path.any { it.code < 0x20 || it.code == 0x7f }) return null
        val out = ArrayList<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(part)
            }
        }
        return "/" + out.joinToString("/")
    }

    /** Parent directory of an absolute path; `"/"` for a single-segment path. */
    fun parent(path: String): String {
        val normalized = normalizeAbsolute(path) ?: return "/"
        val index = normalized.lastIndexOf('/')
        return if (index <= 0) "/" else normalized.substring(0, index)
    }

    /** Last segment of an absolute path, or `""` for the file-system root. */
    fun name(path: String): String {
        val normalized = normalizeAbsolute(path) ?: return ""
        val index = normalized.lastIndexOf('/')
        return if (index < 0) normalized else normalized.substring(index + 1)
    }
}
