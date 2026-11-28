package com.mobileharness.code.vps

import java.io.File
import org.json.JSONObject

/**
 * File-backed store of [VpsRecord] administrative state, one JSON file per server under
 * `filesDir/vps/`. This is deliberately separate from the SSH profile list and the
 * [com.mobileharness.code.network.ssh.SshSecretStore]: profiles/credentials stay in the existing
 * SSH layer, while this store only journals status, last-check time and the last inventory.
 *
 * Write-then-rename keeps a torn write from corrupting a record, and a single monitor guards all
 * read-modify-write cycles so concurrent inventory refreshes never clobber one another.
 */
class VpsStore(private val filesDir: File) {
    private val directory: File = File(filesDir, "vps").apply { mkdirs() }
    private val monitor = Any()

    fun upsert(record: VpsRecord) = synchronized(monitor) { write(record) }

    fun load(profileId: String): VpsRecord? = synchronized(monitor) {
        val file = fileFor(profileId)
        if (!file.isFile) return@synchronized null
        runCatching { VpsRecord.fromJson(JSONObject(file.readText())) }
            .getOrNull()
            ?.takeIf { it.profileId.isNotBlank() }
    }

    fun all(): List<VpsRecord> = synchronized(monitor) {
        directory.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { f -> runCatching { VpsRecord.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .filter { it.profileId.isNotBlank() }
    }

    fun remove(profileId: String) = synchronized(monitor) {
        fileFor(profileId).delete()
    }

    /**
     * Records a connection-test outcome. [status] is stored verbatim; a non-null [error] is kept
     * as the last failure reason (cleared on success).
     */
    fun markStatus(
        profileId: String,
        name: String,
        host: String,
        status: VpsConnectionStatus,
        error: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) = synchronized(monitor) {
        val current = load(profileId) ?: VpsRecord(profileId = profileId, name = name, host = host)
        write(
            current.copy(
                name = name.ifBlank { current.name },
                host = host.ifBlank { current.host },
                status = status,
                lastCheckedMillis = nowMillis,
                lastError = error ?: if (status == VpsConnectionStatus.ONLINE) "" else current.lastError,
            ),
        )
    }

    /** Stores a freshly collected inventory snapshot and flips the server ONLINE. */
    fun saveInventory(
        profileId: String,
        name: String,
        host: String,
        inventory: VpsInventory,
        nowMillis: Long = System.currentTimeMillis(),
    ) = synchronized(monitor) {
        val current = load(profileId) ?: VpsRecord(profileId = profileId, name = name, host = host)
        write(
            current.copy(
                name = name.ifBlank { current.name },
                host = host.ifBlank { current.host },
                status = VpsConnectionStatus.ONLINE,
                lastCheckedMillis = nowMillis,
                lastError = "",
                inventory = inventory,
            ),
        )
    }

    fun clear() = synchronized(monitor) {
        directory.listFiles()?.forEach { it.delete() }
    }

    private fun write(record: VpsRecord) {
        val target = fileFor(record.profileId)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(record.toJson().toString())
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    private fun fileFor(profileId: String): File = File(directory, "$profileId.json")
}
