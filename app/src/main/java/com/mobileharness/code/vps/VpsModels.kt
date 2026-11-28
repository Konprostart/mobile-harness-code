package com.mobileharness.code.vps

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure data model for the Multi-VPS Administrator.
 *
 * The existing [com.mobileharness.code.network.ssh.SshProfile] already owns the connection
 * identity (host, port, username, auth type, tunnel) and the secrets live in the opaque
 * [com.mobileharness.code.network.ssh.SshSecretStore]. This package adds the *administrative*
 * state that the SSH layer deliberately does not carry: connection status, the last discovered
 * system/inventory snapshot, and per-server isolation of tasks, logs and checkpoints.
 *
 * Everything here is plain JVM and JSON-serializable, so the entire layer is unit-testable
 * without Android or a live network.
 */

/** Coarse connection status shown on the dashboard; never inferred from credentials. */
enum class VpsConnectionStatus {
    /** Never tested yet. */
    UNVERIFIED,

    /** Transport + authentication succeeded on the last check. */
    ONLINE,

    /** Last check failed (network, auth or TOFU mismatch). */
    OFFLINE,

    /** Transport reached the server but the fingerprint is not yet confirmed (TOFU first use). */
    NEEDS_FINGERPRINT,
}

/** Discovered operating-system / hardware facts. */
data class VpsSystemInfo(
    val osName: String = "",
    val osVersion: String = "",
    val kernel: String = "",
    val arch: String = "",
    val hostname: String = "",
    val cpuModel: String = "",
    val cpuCores: Int = 0,
    val totalRamMb: Long = 0,
    val freeRamMb: Long = 0,
    val totalDiskMb: Long = 0,
    val freeDiskMb: Long = 0,
    val loadAvg: String = "",
    val packageManager: String = "",
)

/** Discovered Docker facts. */
data class DockerInfo(
    val installed: Boolean = false,
    val engineVersion: String = "",
    val composeVersion: String = "",
    val containerCount: Int = 0,
    val runningCount: Int = 0,
    val imageCount: Int = 0,
    val volumeCount: Int = 0,
    val networkCount: Int = 0,
)

/**
 * A single inventory snapshot, bound to one server at one point in time. `collectedAtMillis` is
 * the phone-side timestamp so the dashboard can show staleness honestly.
 */
data class VpsInventory(
    val system: VpsSystemInfo = VpsSystemInfo(),
    val docker: DockerInfo = DockerInfo(),
    val packageCount: Int = 0,
    val services: List<String> = emptyList(),
    val listeningPorts: List<String> = emptyList(),
    val securityFindings: List<String> = emptyList(),
    val collectedAtMillis: Long = System.currentTimeMillis(),
)

/** Persisted administrative state for one server, keyed by the SSH profile id. */
data class VpsRecord(
    val profileId: String,
    val name: String = "",
    val host: String = "",
    val status: VpsConnectionStatus = VpsConnectionStatus.UNVERIFIED,
    val lastCheckedMillis: Long = 0,
    val lastError: String = "",
    val inventory: VpsInventory? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("profileId", profileId)
        .put("name", name)
        .put("host", host)
        .put("status", status.name)
        .put("lastCheckedMillis", lastCheckedMillis)
        .put("lastError", lastError)
        .put("inventory", inventory?.let { VpsCodec.inventoryToJson(it) } ?: JSONObject.NULL)

    companion object {
        fun fromJson(json: JSONObject): VpsRecord = VpsRecord(
            profileId = json.optString("profileId").ifBlank { return VpsRecord("") },
            name = json.optString("name"),
            host = json.optString("host"),
            status = runCatching { VpsConnectionStatus.valueOf(json.optString("status")) }
                .getOrDefault(VpsConnectionStatus.UNVERIFIED),
            lastCheckedMillis = json.optLong("lastCheckedMillis"),
            lastError = json.optString("lastError"),
            inventory = if (json.isNull("inventory")) null else VpsCodec.inventoryFromJson(json.optJSONObject("inventory")),
        )
    }
}

/** Pure JSON codecs so the store and every consumer round-trip identically. */
object VpsCodec {
    fun inventoryToJson(inv: VpsInventory): JSONObject {
        val sys = inv.system
        val docker = inv.docker
        return JSONObject()
            .put("system", JSONObject()
                .put("osName", sys.osName)
                .put("osVersion", sys.osVersion)
                .put("kernel", sys.kernel)
                .put("arch", sys.arch)
                .put("hostname", sys.hostname)
                .put("cpuModel", sys.cpuModel)
                .put("cpuCores", sys.cpuCores)
                .put("totalRamMb", sys.totalRamMb)
                .put("freeRamMb", sys.freeRamMb)
                .put("totalDiskMb", sys.totalDiskMb)
                .put("freeDiskMb", sys.freeDiskMb)
                .put("loadAvg", sys.loadAvg)
                .put("packageManager", sys.packageManager))
            .put("docker", JSONObject()
                .put("installed", docker.installed)
                .put("engineVersion", docker.engineVersion)
                .put("composeVersion", docker.composeVersion)
                .put("containerCount", docker.containerCount)
                .put("runningCount", docker.runningCount)
                .put("imageCount", docker.imageCount)
                .put("volumeCount", docker.volumeCount)
                .put("networkCount", docker.networkCount))
            .put("packageCount", inv.packageCount)
            .put("services", JSONArray(inv.services))
            .put("listeningPorts", JSONArray(inv.listeningPorts))
            .put("securityFindings", JSONArray(inv.securityFindings))
            .put("collectedAtMillis", inv.collectedAtMillis)
    }

    fun inventoryFromJson(obj: JSONObject?): VpsInventory? {
        if (obj == null) return null
        val sysObj = obj.optJSONObject("system") ?: JSONObject()
        val dockerObj = obj.optJSONObject("docker") ?: JSONObject()
        val system = VpsSystemInfo(
            osName = sysObj.optString("osName"),
            osVersion = sysObj.optString("osVersion"),
            kernel = sysObj.optString("kernel"),
            arch = sysObj.optString("arch"),
            hostname = sysObj.optString("hostname"),
            cpuModel = sysObj.optString("cpuModel"),
            cpuCores = sysObj.optInt("cpuCores"),
            totalRamMb = sysObj.optLong("totalRamMb"),
            freeRamMb = sysObj.optLong("freeRamMb"),
            totalDiskMb = sysObj.optLong("totalDiskMb"),
            freeDiskMb = sysObj.optLong("freeDiskMb"),
            loadAvg = sysObj.optString("loadAvg"),
            packageManager = sysObj.optString("packageManager"),
        )
        val docker = DockerInfo(
            installed = dockerObj.optBoolean("installed"),
            engineVersion = dockerObj.optString("engineVersion"),
            composeVersion = dockerObj.optString("composeVersion"),
            containerCount = dockerObj.optInt("containerCount"),
            runningCount = dockerObj.optInt("runningCount"),
            imageCount = dockerObj.optInt("imageCount"),
            volumeCount = dockerObj.optInt("volumeCount"),
            networkCount = dockerObj.optInt("networkCount"),
        )
        return VpsInventory(
            system = system,
            docker = docker,
            packageCount = obj.optInt("packageCount"),
            services = jsonStringList(obj.optJSONArray("services")),
            listeningPorts = jsonStringList(obj.optJSONArray("listeningPorts")),
            securityFindings = jsonStringList(obj.optJSONArray("securityFindings")),
            collectedAtMillis = obj.optLong("collectedAtMillis"),
        )
    }

    private fun jsonStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList { for (i in 0 until arr.length()) add(arr.optString(i)) }
    }
}
