package com.mobileharness.code.vps

import com.mobileharness.code.workspace.WorkspaceAuditEntry
import com.mobileharness.code.workspace.WorkspaceAuditLog
import com.mobileharness.code.workspace.WorkspaceLockManager
import com.mobileharness.code.workspace.WorkspacePermission
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * A workspace that lives on a VPS instead of on the phone.
 *
 * It is deliberately a *separate* type from the local
 * [com.mobileharness.code.workspace.WorkspaceRef]: an id can never be mistaken for a local path, the
 * root is an absolute POSIX path on a specific server, and every operation is bound to one
 * `profileId`. There is no automatic switching between local and remote — a remote workspace is only
 * ever used when the user explicitly chose it.
 */
data class RemoteWorkspaceRef(
    val id: String = UUID.randomUUID().toString(),
    val profileId: String,
    val name: String,
    /** Human-readable `user@host:port` of the server, for display only (never a credential). */
    val serverLabel: String = "",
    /** Absolute POSIX root on the server; must be an existing directory. */
    val remoteRoot: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    /** Always `true`; mirrors [com.mobileharness.code.workspace.WorkspaceRef] shape for UI lists. */
    val isRemote: Boolean get() = true

    /** Stable identity used for locks/audit: it can never collide with a local path. */
    val identityKey: String get() = "remote:$profileId:$remoteRoot"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("profileId", profileId)
        .put("name", name)
        .put("serverLabel", serverLabel)
        .put("remoteRoot", remoteRoot)
        .put("createdAtMillis", createdAtMillis)

    companion object {
        fun fromJson(json: JSONObject): RemoteWorkspaceRef = RemoteWorkspaceRef(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            profileId = json.optString("profileId"),
            name = json.optString("name"),
            serverLabel = json.optString("serverLabel"),
            remoteRoot = json.optString("remoteRoot"),
            createdAtMillis = json.optLong("createdAtMillis", System.currentTimeMillis()),
        )
    }
}

/** File-backed registry of remote workspaces; one JSON document under `filesDir/vps/workspaces.json`. */
class RemoteWorkspaceStore(filesDir: File) {
    private val file: File = File(filesDir, "vps/workspaces.json")
    private val monitor = Any()

    fun load(): List<RemoteWorkspaceRef> = synchronized(monitor) {
        if (!file.isFile) return@synchronized emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return@synchronized emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return@synchronized emptyList()
        buildList {
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { add(RemoteWorkspaceRef.fromJson(it)) }
            }
        }
    }

    fun save(refs: List<RemoteWorkspaceRef>) = synchronized(monitor) {
        file.parentFile?.mkdirs()
        val array = JSONArray().apply { refs.forEach { put(it.toJson()) } }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(array.toString())
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    fun upsert(ref: RemoteWorkspaceRef): List<RemoteWorkspaceRef> = synchronized(monitor) {
        val current = load().filterNot { it.id == ref.id } + ref
        save(current)
        current
    }

    fun remove(id: String): List<RemoteWorkspaceRef> = synchronized(monitor) {
        val current = load().filterNot { it.id == id }
        save(current)
        current
    }

    fun get(id: String): RemoteWorkspaceRef? = load().firstOrNull { it.id == id }

    fun clear() = synchronized(monitor) { file.delete() }
}

/** Outcome of opening a remote workspace. */
sealed interface RemoteWorkspaceOpen {
    data class Opened(val workspace: RemoteWorkspaceRef, val session: RemoteFsSession) : RemoteWorkspaceOpen
    data class Failed(val reason: String) : RemoteWorkspaceOpen
}

/**
 * Manages remote workspaces on top of the app's existing workspace primitives.
 *
 * It reuses [WorkspaceLockManager] (one writer per workspace at a time) and [WorkspaceAuditLog]
 * (every open/close is audited with the same entry shape the local workspace uses), so remote
 * isolation does not invent a second locking/audit system. The actual transport is injected as a
 * [RemoteFsOpener]; the Android layer binds it to [com.mobileharness.code.network.ssh.SshController]
 * and tests bind it to an in-memory fake.
 */
class RemoteWorkspaceManager(
    private val store: RemoteWorkspaceStore,
    private val opener: RemoteFsOpener,
    private val locks: WorkspaceLockManager = WorkspaceLockManager(),
    private val audit: WorkspaceAuditLog = WorkspaceAuditLog(),
) {
    fun list(): List<RemoteWorkspaceRef> = store.load()

    fun get(id: String): RemoteWorkspaceRef? = store.get(id)

    /** Validates and registers a remote workspace. The root must be an absolute POSIX path. */
    fun add(
        profileId: String,
        name: String,
        remoteRoot: String,
        serverLabel: String = "",
    ): Result<RemoteWorkspaceRef> {
        if (profileId.isBlank()) return Result.failure(IllegalArgumentException("An SSH profile is required."))
        val normalizedRoot = RemotePaths.normalizeRoot(remoteRoot)
            ?: return Result.failure(IllegalArgumentException("Invalid remote root (absolute POSIX path required)."))
        if (name.isBlank()) return Result.failure(IllegalArgumentException("A name is required."))
        val duplicate = store.load().firstOrNull { it.profileId == profileId && it.remoteRoot == normalizedRoot }
        if (duplicate != null) {
            return Result.failure(IllegalArgumentException("That folder is already a workspace."))
        }
        val ref = RemoteWorkspaceRef(
            profileId = profileId.trim(),
            name = name.trim(),
            serverLabel = serverLabel.trim(),
            remoteRoot = normalizedRoot,
        )
        store.upsert(ref)
        return Result.success(ref)
    }

    fun remove(id: String): Boolean {
        if (locks.isLocked(id)) return false
        store.remove(id)
        return true
    }

    /**
     * Opens [workspaceId] for [ownerId]. The workspace is locked while the session is open, and the
     * lock is released on [RemoteFsSession.close]. A different owner cannot open a locked workspace.
     */
    fun open(workspaceId: String, ownerId: String): RemoteWorkspaceOpen {
        val ref = store.get(workspaceId)
            ?: return RemoteWorkspaceOpen.Failed("Unknown remote workspace.")
        if (!locks.acquire(ref.id, ownerId)) {
            val owner = locks.owner(ref.id)
            audited(ref, ownerId, WorkspacePermission.WRITE, null, false, "locked by ${owner ?: "another agent"}")
            return RemoteWorkspaceOpen.Failed("This workspace is open for editing by another agent.")
        }
        return try {
            val inner = opener.open(ref.profileId, ref.remoteRoot)
            audited(ref, ownerId, WorkspacePermission.READ, ref.remoteRoot, true, "opened remote workspace")
            // Closing the session releases the lock, so a crashed/closed editor can never leave a
            // remote workspace permanently locked.
            val session = RemoteFsSession(inner.handle) {
                locks.release(ref.id, ownerId)
                inner.close()
            }
            RemoteWorkspaceOpen.Opened(ref, session)
        } catch (t: Throwable) {
            locks.release(ref.id, ownerId)
            val reason = t.message ?: "Could not open the remote workspace."
            audited(ref, ownerId, WorkspacePermission.READ, ref.remoteRoot, false, reason)
            RemoteWorkspaceOpen.Failed(reason)
        }
    }

    /** Releases the lock for [workspaceId] held by [ownerId]. */
    fun release(workspaceId: String, ownerId: String) {
        locks.release(workspaceId, ownerId)
        store.get(workspaceId)?.let {
            audited(it, ownerId, WorkspacePermission.READ, it.remoteRoot, true, "released remote workspace")
        }
    }

    fun isLocked(workspaceId: String): Boolean = locks.isLocked(workspaceId)

    fun lockOwner(workspaceId: String): String? = locks.owner(workspaceId)

    fun auditSnapshot(): List<WorkspaceAuditEntry> = audit.snapshot()

    private fun audited(
        ref: RemoteWorkspaceRef,
        ownerId: String,
        permission: WorkspacePermission,
        path: String?,
        allowed: Boolean,
        detail: String,
    ) {
        audit.record(
            WorkspaceAuditEntry(
                timestampMillis = System.currentTimeMillis(),
                agentId = ownerId,
                workspaceId = ref.id,
                permission = permission,
                path = path,
                allowed = allowed,
                detail = detail,
            ),
        )
    }
}
