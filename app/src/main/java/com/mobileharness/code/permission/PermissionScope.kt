package com.mobileharness.code.permission

import java.io.File

/**
 * Pure helpers that turn plain values (filesystem paths and URL-ish strings) into the runtime
 * scope consumed by [PermissionPolicy.Context].
 *
 * This exists so the *wiring* of the permission system — not just the policy itself — is
 * unit-testable on a plain JVM. The Android-facing [PermissionController] only publishes what these
 * functions compute; all containment/trust decisions still happen in [PermissionPolicy].
 *
 * Every function is fail-closed: anything that cannot be resolved into a safe value returns `null`
 * or is dropped, never widened.
 */
object PermissionScope {

    /**
     * Resolves the project workspace root that [PermissionPolicy] should treat as in-scope.
     *
     * [baseDir] is the app-private directory for one project (`filesDir/workspaces/<projectId>`);
     * [rootPath] is the user-selected sub-directory inside it (often blank). A [rootPath] that
     * escapes [baseDir] (`..`, absolute paths, symlink-free canonical escapes) yields `null`, so the
     * caller clears the scope instead of granting a broader one.
     */
    fun workspaceRoot(baseDir: String, rootPath: String): String? {
        if (baseDir.isBlank()) return null
        val base = runCatching { File(baseDir).canonicalFile }.getOrNull() ?: return null
        val raw = rootPath.trim()
        // An absolute selection is never a sub-directory of the project: refuse it instead of
        // silently re-interpreting "/etc" as "<base>/etc".
        if (raw.startsWith('/')) return null
        val trimmed = raw.trim('/')
        if (trimmed.isEmpty()) return base.path
        if (trimmed.split('/').any { it == ".." }) return null
        val selected = runCatching { File(base, trimmed).canonicalFile }.getOrNull() ?: return null
        return if (isInside(base, selected)) selected.path else null
    }

    /**
     * Extracts bare, lowercase hostnames from URL-ish strings (`https://api.example.com:8443/x`,
     * `user@host.example.org:22`, bare `example.com`). Entries that do not produce a plausible host
     * are dropped rather than guessed.
     */
    fun hostsFrom(entries: Iterable<String>): Set<String> {
        val hosts = linkedSetOf<String>()
        for (entry in entries) {
            val raw = entry.trim()
            if (raw.isEmpty()) continue
            val withoutScheme = raw.substringAfter("://", raw)
            val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            val hostAndPort = authority.substringAfterLast('@')
            val host = when {
                hostAndPort.startsWith('[') -> hostAndPort.substringBefore(']') + "]"
                else -> hostAndPort.substringBefore(':')
            }
            val normalized = host.trim().lowercase().removeSuffix(".")
            if (isPlausibleHost(normalized)) hosts.add(normalized)
        }
        return hosts
    }

    /** Convenience builder so callers cannot accidentally drop one dimension of the scope. */
    fun context(workspaceRoots: Set<String>, trustedHosts: Set<String>): PermissionPolicy.Context =
        PermissionPolicy.Context(workspaceRoots = workspaceRoots, trustedHosts = trustedHosts)

    /**
     * Maps a tool target reported by an agent running inside the PRoot guest onto the value the
     * policy can actually evaluate:
     *
     * - a path under [guestRoot] (the agent's own `/workspace/<slug>`) maps onto [hostWorkspace];
     * - any other `/workspace/...` path belongs to a different project, so it is returned verbatim
     *   and [PermissionPolicy] rejects it as [DenialReason.OUTSIDE_WORKSPACE];
     * - anything else (guest-internal state such as `/root/.claude`, `/tmp`) returns `null` and is
     *   deliberately *not* evaluated: those paths never map onto project files, and treating guest
     *   paths as host paths would produce false denials.
     */
    fun hostTargetFor(hostWorkspace: String?, guestRoot: String, raw: String): String? {
        val target = raw.trim()
        if (target.isEmpty()) return null
        val guest = guestRoot.trim().trimEnd('/')
        if (guest.isNotEmpty() && (target == guest || target.startsWith("$guest/"))) {
            val workspace = hostWorkspace?.takeIf { it.isNotBlank() }
                ?.let { runCatching { File(it).canonicalFile }.getOrNull() }
                ?: return target
            val relative = target.removePrefix(guest).trimStart('/')
            if (relative.isEmpty()) return workspace.path
            val resolved = runCatching { File(workspace, relative).canonicalFile }.getOrNull() ?: return target
            return if (isInside(workspace, resolved)) resolved.path else target
        }
        return if (target.startsWith("/workspace/")) target else null
    }

    private fun isInside(base: File, candidate: File): Boolean {
        val basePath = base.toPath()
        val candidatePath = candidate.toPath()
        return candidatePath == basePath || candidatePath.startsWith(basePath)
    }

    private fun isPlausibleHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (host.any { it.isWhitespace() || it == '/' || it == '\\' }) return false
        // Require at least one letter or digit so stray punctuation never becomes a "trusted" host.
        return host.any { it.isLetterOrDigit() }
    }
}
