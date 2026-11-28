package com.mobileharness.code.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobileharness.code.network.ssh.SshProfile
import com.mobileharness.code.vps.VpsConnectionStatus
import com.mobileharness.code.vps.VpsRecord

/**
 * Multi-VPS Dashboard: one row per configured server (merged from the SSH profile list and the
 * persisted [VpsRecord] administrative state), with connection status, the last discovered
 * OS/hardware/Docker summary and a "Discover" action that runs the full inventory. Adding/editing
 * or removing servers happens in Settings → SSH; this screen is the read/act surface for the
 * AI administrator.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VpsDashboardScreen(
    state: AppUiState,
    onClose: () -> Unit,
    onDiscover: (String) -> Unit,
) {
    val servers = mergeServers(state.sshProfiles, state.vpsRecords)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VPS Dashboard") },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (servers.isEmpty()) {
                item {
                    Text(
                        "No servers configured yet. Add a server in Settings → SSH, then come back here to discover and manage it.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            } else {
                items(servers, key = { it.profile.id }) { entry ->
                    VpsServerCard(entry, busy = state.vpsBusy, onDiscover = onDiscover)
                }
            }
            state.vpsLastResult?.let { text ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
            item {
                Text(
                    "The AI administrator works over the same verified SSH connection. Sensitive actions always ask for approval first.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

private data class ServerEntry(val profile: SshProfile, val record: VpsRecord?)

private fun mergeServers(profiles: List<SshProfile>, records: List<VpsRecord>): List<ServerEntry> {
    val byId = records.associateBy { it.profileId }
    return profiles.map { profile -> ServerEntry(profile, byId[profile.id]) }
}

@Composable
private fun VpsServerCard(entry: ServerEntry, busy: Boolean, onDiscover: (String) -> Unit) {
    val profile = entry.profile
    val record = entry.record
    val inv = record?.inventory?.system
    var expanded by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            ) {
                Icon(Icons.Default.Cloud, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile.name.ifBlank { "Unnamed server" }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(profile.endpointLabel(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    statusLabel(record?.status),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor(record?.status),
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    null,
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val details = buildList {
                inv?.osName?.takeIf { it.isNotBlank() }?.let { add("$it ${inv.osVersion}".trim()) }
                inv?.let { add("${it.cpuCores} cores · ${mb(it.totalRamMb)} RAM") }
                inv?.let { add("${mb(it.freeDiskMb)} free disk") }
                record?.inventory?.docker?.takeIf { it.installed }?.let { add("Docker ${it.engineVersion} · ${it.runningCount}/${it.containerCount} running") }
                record?.lastError?.takeIf { it.isNotBlank() }?.let { add("Error: $it") }
            }
            if (details.isNotEmpty()) {
                Text(details.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (expanded) {
                VpsDetailSection(record)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onDiscover(profile.id) },
                    enabled = !busy,
                    modifier = Modifier.height(36.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Discover", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun VpsDetailSection(record: VpsRecord?) {
    val inventory = record?.inventory
    if (inventory == null) {
        Text(
            "No inventory yet — tap Discover to inspect this server.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val sys = inventory.system
    val docker = inventory.docker
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DetailLine("OS", listOf(sys.osName, sys.osVersion, "kernel ${sys.kernel}", sys.arch).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "—" })
        DetailLine("CPU", "${sys.cpuModel.ifBlank { "—" }} (${sys.cpuCores} cores, load ${sys.loadAvg.ifBlank { "?" }})")
        DetailLine("RAM", "${mb(sys.totalRamMb)} total · ${mb(sys.freeRamMb)} free")
        DetailLine("Disk", "${mb(sys.totalDiskMb)} total · ${mb(sys.freeDiskMb)} free")
        DetailLine("Packages", "${inventory.packageCount} (${sys.packageManager.ifBlank { "unknown pkg manager" }})")
        DetailLine("Docker", if (docker.installed) {
            "engine ${docker.engineVersion.ifBlank { "?" }} · compose ${docker.composeVersion.ifBlank { "?" }} · " +
                "${docker.runningCount}/${docker.containerCount} containers · ${docker.imageCount} images · ${docker.volumeCount} volumes · ${docker.networkCount} networks"
        } else "not installed")
        if (inventory.services.isNotEmpty()) {
            DetailLine("Services", inventory.services.take(12).joinToString(", "))
        }
        if (inventory.listeningPorts.isNotEmpty()) {
            DetailLine("Listening", inventory.listeningPorts.take(12).joinToString(", "))
        }
        if (inventory.securityFindings.isNotEmpty()) {
            DetailLine("Security", inventory.securityFindings.take(8).joinToString(", "))
        }
        if (record.lastCheckedMillis > 0) {
            DetailLine("Last check", java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(record.lastCheckedMillis)))
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(88.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun statusLabel(status: VpsConnectionStatus?): String = when (status) {
    VpsConnectionStatus.ONLINE -> "Online"
    VpsConnectionStatus.OFFLINE -> "Offline"
    VpsConnectionStatus.NEEDS_FINGERPRINT -> "Needs trust"
    null, VpsConnectionStatus.UNVERIFIED -> "Unverified"
}

@Composable
private fun statusColor(status: VpsConnectionStatus?) = when (status) {
    VpsConnectionStatus.ONLINE -> MaterialTheme.colorScheme.primary
    VpsConnectionStatus.OFFLINE -> MaterialTheme.colorScheme.error
    VpsConnectionStatus.NEEDS_FINGERPRINT -> MaterialTheme.colorScheme.tertiary
    null, VpsConnectionStatus.UNVERIFIED -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun mb(value: Long): String = if (value <= 0) "? MB" else "$value MB"
