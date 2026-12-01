package com.mobileharness.code.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobileharness.code.R
import com.mobileharness.code.mcp.McpServerConfig
import com.mobileharness.code.mcp.McpTool
import com.mobileharness.code.mcp.McpToolConfirmMode
import com.mobileharness.code.mcp.McpTransport
import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.network.ServerSyncConfig
import com.mobileharness.code.network.ServerSyncMode
import com.mobileharness.code.network.ssh.SshAuthType
import com.mobileharness.code.network.ssh.SshProfile
import com.mobileharness.code.runtime.ProviderRotation
import com.mobileharness.code.runtime.ReleasePipelineStage
import com.mobileharness.code.signing.KeyRecord
import com.mobileharness.code.sidekick.RagDocument
import com.mobileharness.code.sidekick.RagIndex
import com.mobileharness.code.skills.Skill

@Composable
internal fun releaseStageLabel(stage: ReleasePipelineStage): String = when (stage) {
    ReleasePipelineStage.BUILD -> stringResource(R.string.release_stage_build)
    ReleasePipelineStage.ZIPALIGN -> stringResource(R.string.release_stage_zipalign)
    ReleasePipelineStage.SIGN -> stringResource(R.string.release_stage_sign)
    ReleasePipelineStage.VERIFY -> stringResource(R.string.release_stage_verify)
    ReleasePipelineStage.CHECKSUM -> stringResource(R.string.release_stage_checksum)
    ReleasePipelineStage.COMPLETE -> stringResource(R.string.release_stage_complete)
    ReleasePipelineStage.FAILED -> stringResource(R.string.release_stage_failed)
}

/**
 * Release & Signing: choose a keystore, enter an alias and passwords (in-memory only, passed
 * through `env:`), run the local Build → Sign → Verify → Checksum pipeline, then save or
 * SAF-export the signed APK for manual Signiffia signing. Passwords are never stored or logged.
 */
@Composable
fun ReleaseSigningSettings(
    state: AppUiState,
    onPickKeystore: (Uri) -> Unit,
    onSetAlias: (String) -> Unit,
    onClearKeystore: () -> Unit,
    onRunPipeline: (storePassword: String, keyPassword: String) -> Unit,
    onSaveDownloads: () -> Unit,
    onExport: (Uri) -> Unit,
) {
    val ui = state.releaseUi
    // B7: secrets must not be persisted into the saved-state Bundle.
    var storePassword by remember { mutableStateOf("") }
    var keyPassword by remember { mutableStateOf("") }

    val keystoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onPickKeystore)
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
    ) { uri -> uri?.let(onExport) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.release_signing_password_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.release_signing_vault_hint),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.primary,
        )

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { keystoreLauncher.launch(arrayOf("*/*")) },
                enabled = !ui.running,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Folder, null, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.release_signing_keystore_choose),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ui.keystoreDisplayName.isNotBlank()) {
                IconButton(onClick = onClearKeystore) {
                    Icon(Icons.Default.Close, stringResource(R.string.action_remove))
                }
            }
        }
        Text(
            if (ui.keystoreDisplayName.isBlank()) stringResource(R.string.release_signing_keystore_none)
            else stringResource(R.string.release_signing_keystore_label) + ": " + ui.keystoreDisplayName,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = ui.keyAlias,
            onValueChange = onSetAlias,
            label = { Text(stringResource(R.string.release_signing_alias_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = storePassword,
            onValueChange = { storePassword = it },
            label = { Text(stringResource(R.string.release_signing_store_password_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = keyPassword,
            onValueChange = { keyPassword = it },
            label = { Text(stringResource(R.string.release_signing_key_password_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = { onRunPipeline(storePassword, keyPassword) },
            enabled = !ui.running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (ui.running) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.Build, null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(7.dp))
            Text(
                if (ui.running) stringResource(R.string.release_signing_running)
                else stringResource(R.string.release_signing_run),
            )
        }

        ui.message?.let { message ->
            Text(
                message,
                fontSize = 12.sp,
                color = if (ui.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }

        if (ui.stages.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ui.stages.forEach { stage ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (stage.success) Icons.Default.Check else Icons.Default.Close,
                                null,
                                Modifier.size(15.dp),
                                tint = if (stage.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(releaseStageLabel(stage.stage), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        ui.sha256?.let { sha ->
            val clipboard = LocalClipboardManager.current
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable { clipboard.setText(AnnotatedString(sha)) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.release_signing_sha256_label), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(sha, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        if (ui.signedApkPath != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onSaveDownloads, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.release_signing_save_downloads), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { exportLauncher.launch("mobile-harness-signed.apk") },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.release_signing_export_signiffia), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Callbacks for the Signing Key Vault + in-process sign/verify UI. */
data class SigningVaultActions(
    val refresh: () -> Unit,
    val createKey: (displayName: String, alias: String, password: String, algorithm: String, keySize: Int, validityDays: Int, commonName: String, organization: String, organizationalUnit: String, city: String, state: String, countryCode: String) -> Unit,
    val importKey: (Uri, displayName: String, storePassword: String, keyPasswords: Map<String, String>) -> Unit,
    val deleteKey: (String) -> Unit,
    /** B3: re-enter passwords for an existing keystore whose stored passwords cannot be decrypted. */
    val unlockKey: (id: String, storePassword: String, keyPasswords: Map<String, String>) -> Unit = { _, _, _ -> },
    /** B3: replace the stored file of an existing key with a verified copy of the same key. */
    val reimportKey: (id: String, uri: Uri, storePassword: String, keyPasswords: Map<String, String>) -> Unit = { _, _, _, _ -> },
    val exportKey: (String, Uri) -> Unit,
    val backup: (Uri, passphrase: String) -> Unit,
    val restore: (Uri, passphrase: String) -> Unit,
    val sign: (inputUri: Uri, keyId: String, alias: String?, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, outputUri: Uri) -> Unit,
    val verify: (Uri) -> Unit,
    val compare: (Uri, Uri) -> Unit,
    val useForRelease: (String) -> Unit,
)

/**
 * Signing Key Vault (ported from Signiffia): manage signing keys (create/import/export/
 * backup/restore/delete) and sign or verify arbitrary APK/AAB/split files on-device.
 */
@Composable
fun SigningVaultSettings(
    state: SigningVaultUiState,
    actions: SigningVaultActions,
    /** How many projects currently bind each vault key, so deleting one can warn about them. */
    boundProjectsByKeyId: Map<String, Int> = emptyMap(),
) {
    // B2/B10: deleting a key is irreversible, so it always goes through a confirmation dialog.
    var deleteTarget by remember { mutableStateOf<KeyRecord?>(null) }
    // B3: recovery dialog for a key whose stored passwords no longer decrypt.
    var unlockTarget by remember { mutableStateOf<KeyRecord?>(null) }
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var showBackup by rememberSaveable { mutableStateOf(false) }
    var showRestore by rememberSaveable { mutableStateOf(false) }
    var showSign by rememberSaveable { mutableStateOf(false) }
    var exportKeyId by rememberSaveable { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> if (uri != null && exportKeyId.isNotBlank()) actions.exportKey(exportKeyId, uri) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = actions.refresh, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.signing_vault_refresh), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { showCreate = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.signing_vault_create), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showImport = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.signing_vault_import), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { showBackup = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.signing_vault_backup), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showRestore = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.signing_vault_restore), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { showSign = true }, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.signing_vault_sign), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (state.keys.isEmpty() && !state.loading) {
            Text(stringResource(R.string.signing_vault_empty), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        state.keys.forEach { key ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(key.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${key.aliasCount} alias(es) · ${key.storeType} · ${key.source}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "${stringResource(R.string.signing_vault_fingerprint)}: ${key.fingerprintSha256}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { actions.useForRelease(key.id) }) {
                            Icon(Icons.Default.Build, stringResource(R.string.signing_vault_use_for_release), Modifier.size(17.dp))
                        }
                        IconButton(onClick = { exportKeyId = key.id; exportLauncher.launch("${key.displayName}.p12") }) {
                            Icon(Icons.Default.Description, stringResource(R.string.signing_vault_export), Modifier.size(17.dp))
                        }
                        IconButton(onClick = { unlockTarget = key }) {
                            Icon(Icons.Default.Lock, stringResource(R.string.signing_vault_unlock), Modifier.size(17.dp))
                        }
                        IconButton(onClick = { deleteTarget = key }) {
                            Icon(Icons.Default.Delete, stringResource(R.string.signing_vault_delete), Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        state.message?.let {
            Text(
                it,
                fontSize = 12.sp,
                color = when {
                    state.busy -> MaterialTheme.colorScheme.onSurfaceVariant
                    state.messageIsError -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.primary
                },
            )
        }
        state.report?.let {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(R.string.signing_vault_report), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    if (showCreate) CreateKeyDialog(
        onDismiss = { showCreate = false },
        onCreate = { displayName, alias, password, algorithm, keySize, validityDays, cn, org, ou, city, state, country ->
            actions.createKey(displayName, alias, password, algorithm, keySize, validityDays, cn, org, ou, city, state, country)
            showCreate = false
        },
    )
    if (showImport) ImportKeyDialog(
        onDismiss = { showImport = false },
        onImport = { uri, displayName, storePassword, keyPasswords ->
            actions.importKey(uri, displayName, storePassword, keyPasswords)
            showImport = false
        },
    )
    if (showBackup) BackupDialog(
        onDismiss = { showBackup = false },
        onConfirm = { uri, passphrase -> actions.backup(uri, passphrase); showBackup = false },
    )
    if (showRestore) RestoreDialog(
        onDismiss = { showRestore = false },
        onConfirm = { uri, passphrase -> actions.restore(uri, passphrase); showRestore = false },
    )
    if (showSign) SignDialog(
        keys = state.keys,
        onDismiss = { showSign = false },
        onSign = { inputUri, keyId, alias, v1, v2, v3, v4, outputUri ->
            actions.sign(inputUri, keyId, alias, v1, v2, v3, v4, outputUri)
            showSign = false
        },
    )
    VerifyCompareActions(actions)
    deleteTarget?.let { key ->
        DeleteKeyDialog(
            key = key,
            boundProjects = boundProjectsByKeyId[key.id] ?: 0,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                actions.deleteKey(key.id)
                deleteTarget = null
            },
        )
    }
    unlockTarget?.let { key ->
        UnlockKeyDialog(
            key = key,
            onDismiss = { unlockTarget = null },
            onUnlock = { storePassword, keyPasswords ->
                actions.unlockKey(key.id, storePassword, keyPasswords)
                unlockTarget = null
            },
            onReimport = { uri, storePassword, keyPasswords ->
                actions.reimportKey(key.id, uri, storePassword, keyPasswords)
                unlockTarget = null
            },
        )
    }
}

/** B2/B10: explicit confirmation; cancel leaves the key untouched. */
@Composable
private fun DeleteKeyDialog(
    key: KeyRecord,
    boundProjects: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.signing_vault_delete_confirm_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_delete_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.signing_vault_delete_confirm_message, key.displayName))
                Text(
                    key.fingerprintSha256,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (boundProjects > 0) {
                    Text(
                        stringResource(R.string.signing_vault_delete_confirm_bound, boundProjects),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
    )
}

/**
 * B3: recovery for an existing key. Re-entering the passwords re-encrypts them with this device's
 * key; replacing the file repairs a lost/damaged keystore. Both refuse silently-bad input.
 */
@Composable
private fun UnlockKeyDialog(
    key: KeyRecord,
    onDismiss: () -> Unit,
    onUnlock: (String, Map<String, String>) -> Unit,
    onReimport: (Uri, String, Map<String, String>) -> Unit,
) {
    // B7: secrets must never be put in the saved-state Bundle.
    var storePassword by remember { mutableStateOf("") }
    var keyPasswordsText by remember { mutableStateOf("") }
    fun parsedKeyPasswords(): Map<String, String> = keyPasswordsText.lines()
        .mapNotNull { line ->
            line.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
        }
        .filter { it.first.isNotEmpty() }
        .toMap()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onReimport(uri, storePassword, parsedKeyPasswords())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = { onUnlock(storePassword, parsedKeyPasswords()) }) {
                Text(stringResource(R.string.signing_vault_unlock))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_unlock_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(key.displayName, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    stringResource(R.string.signing_vault_unlock_desc),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    storePassword,
                    { storePassword = it },
                    label = { Text(stringResource(R.string.signing_vault_store_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                OutlinedTextField(
                    keyPasswordsText,
                    { keyPasswordsText = it },
                    label = { Text(stringResource(R.string.signing_vault_key_passwords_label)) },
                    minLines = 2,
                )
                OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.signing_vault_repair_from_file), fontSize = 12.sp)
                }
            }
        },
    )
}

/** Two-step picker for comparing two signed files. */
@Composable
private fun VerifyCompareActions(actions: SigningVaultActions) {
    var compareFirst by remember { mutableStateOf<Uri?>(null) }
    val verifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(actions.verify)
    }
    val compareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            compareFirst = null
        } else {
            val first = compareFirst
            if (first == null) {
                compareFirst = uri
            } else {
                actions.compare(first, uri)
                compareFirst = null
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { verifyLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.signing_vault_verify), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = { compareLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
            Text(
                if (compareFirst == null) stringResource(R.string.signing_vault_compare)
                else stringResource(R.string.signing_vault_compare) + " (2/2)",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CreateKeyDialog(
    onDismiss: () -> Unit,
    onCreate: (displayName: String, alias: String, password: String, algorithm: String, keySize: Int, validityDays: Int, cn: String, org: String, ou: String, city: String, state: String, country: String) -> Unit,
) {
    var displayName by rememberSaveable { mutableStateOf("") }
    var alias by rememberSaveable { mutableStateOf("") }
    // B7: the key password is a secret; keep it out of the saved-state Bundle.
    var password by remember { mutableStateOf("") }
    var algorithm by rememberSaveable { mutableStateOf("RSA") }
    var keySize by rememberSaveable { mutableStateOf("2048") }
    var validityDays by rememberSaveable { mutableStateOf("10950") }
    var cn by rememberSaveable { mutableStateOf("") }
    var org by rememberSaveable { mutableStateOf("") }
    var ou by rememberSaveable { mutableStateOf("") }
    var city by rememberSaveable { mutableStateOf("") }
    var state by rememberSaveable { mutableStateOf("") }
    var country by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = {
                onCreate(displayName, alias, password, algorithm, keySize.toIntOrNull() ?: 2048, validityDays.toIntOrNull() ?: 10950, cn, org, ou, city, state, country)
            }) { Text(stringResource(R.string.signing_vault_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(max = 480.dp)) {
                OutlinedTextField(displayName, { displayName = it }, label = { Text(stringResource(R.string.signing_vault_display_name)) }, singleLine = true)
                OutlinedTextField(alias, { alias = it }, label = { Text(stringResource(R.string.signing_vault_alias)) }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.signing_vault_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Text(
                    stringResource(R.string.signing_vault_password_hint),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { algorithm = "RSA"; keySize = "2048" }, modifier = Modifier.weight(1f)) { Text("RSA", maxLines = 1) }
                    OutlinedButton(onClick = { algorithm = "EC"; keySize = "256" }, modifier = Modifier.weight(1f)) { Text("EC", maxLines = 1) }
                }
                OutlinedTextField(keySize, { keySize = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.signing_vault_key_size)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(validityDays, { validityDays = it.filter(Char::isDigit) }, label = { Text(stringResource(R.string.signing_vault_validity)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(cn, { cn = it }, label = { Text(stringResource(R.string.signing_vault_common_name)) }, singleLine = true)
                OutlinedTextField(org, { org = it }, label = { Text(stringResource(R.string.signing_vault_organization)) }, singleLine = true)
                OutlinedTextField(ou, { ou = it }, label = { Text(stringResource(R.string.signing_vault_org_unit)) }, singleLine = true)
                OutlinedTextField(city, { city = it }, label = { Text(stringResource(R.string.signing_vault_city)) }, singleLine = true)
                OutlinedTextField(state, { state = it }, label = { Text(stringResource(R.string.signing_vault_state)) }, singleLine = true)
                OutlinedTextField(country, { country = it }, label = { Text(stringResource(R.string.signing_vault_country)) }, singleLine = true)
            }
        },
    )
}

@Composable
private fun ImportKeyDialog(
    onDismiss: () -> Unit,
    onImport: (Uri, String, String, Map<String, String>) -> Unit,
) {
    var displayName by rememberSaveable { mutableStateOf("") }
    // B7: keystore passwords are secrets; keep them out of the saved-state Bundle.
    var storePassword by remember { mutableStateOf("") }
    var keyPasswordsText by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val keyPasswords = keyPasswordsText.lines()
                .mapNotNull { line -> line.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }
                .filter { it.first.isNotEmpty() }.toMap()
            onImport(uri, displayName, storePassword, keyPasswords)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.signing_vault_import)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_import)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(displayName, { displayName = it }, label = { Text(stringResource(R.string.signing_vault_display_name)) }, singleLine = true)
                OutlinedTextField(storePassword, { storePassword = it }, label = { Text(stringResource(R.string.signing_vault_store_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(keyPasswordsText, { keyPasswordsText = it }, label = { Text(stringResource(R.string.signing_vault_key_passwords_hint)) }, minLines = 2)
            }
        },
    )
}

@Composable
private fun BackupDialog(onDismiss: () -> Unit, onConfirm: (Uri, String) -> Unit) {
    // B7: backup passphrase is a secret.
    var passphrase by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) onConfirm(uri, passphrase)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { Button(onClick = { picker.launch("mobile-harness-keys.sgnbak") }) { Text(stringResource(R.string.signing_vault_backup)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_backup)) },
        text = {
            OutlinedTextField(passphrase, { passphrase = it }, label = { Text(stringResource(R.string.signing_vault_backup_passphrase)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        },
    )
}

@Composable
private fun RestoreDialog(onDismiss: () -> Unit, onConfirm: (Uri, String) -> Unit) {
    // B7: backup passphrase is a secret.
    var passphrase by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onConfirm(uri, passphrase)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.signing_vault_restore)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_restore)) },
        text = {
            OutlinedTextField(passphrase, { passphrase = it }, label = { Text(stringResource(R.string.signing_vault_backup_passphrase)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        },
    )
}

@Composable
private fun SignDialog(
    keys: List<KeyRecord>,
    onDismiss: () -> Unit,
    onSign: (Uri, String, String, Boolean, Boolean, Boolean, Boolean, Uri) -> Unit,
) {
    var selectedKeyId by rememberSaveable { mutableStateOf("") }
    var alias by rememberSaveable { mutableStateOf("") }
    var v1 by rememberSaveable { mutableStateOf(true) }
    var v2 by rememberSaveable { mutableStateOf(true) }
    var v3 by rememberSaveable { mutableStateOf(true) }
    var v4 by rememberSaveable { mutableStateOf(false) }
    var inputUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val inputPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        inputUri = uri
    }
    val outputPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null && inputUri != null && selectedKeyId.isNotBlank()) {
            onSign(inputUri!!, selectedKeyId, alias, v1, v2, v3, v4, uri)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = { outputPicker.launch("signed.apk") }, enabled = inputUri != null && selectedKeyId.isNotBlank()) {
                Text(stringResource(R.string.signing_vault_sign))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        title = { Text(stringResource(R.string.signing_vault_sign)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(max = 480.dp)) {
                OutlinedButton(onClick = { inputPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (inputUri == null) stringResource(R.string.signing_vault_sign) else "Input: ${inputUri!!.lastPathSegment}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                keySelector(keys, selectedKeyId) { selectedKeyId = it }
                OutlinedTextField(alias, { alias = it }, label = { Text(stringResource(R.string.signing_vault_alias) + " (optional)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("v1 (JAR)", fontSize = 12.sp, modifier = Modifier.weight(1f)); Switch(v1, { v1 = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("v2", fontSize = 12.sp, modifier = Modifier.weight(1f)); Switch(v2, { v2 = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("v3", fontSize = 12.sp, modifier = Modifier.weight(1f)); Switch(v3, { v3 = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("v4", fontSize = 12.sp, modifier = Modifier.weight(1f)); Switch(v4, { v4 = it })
                }
            }
        },
    )
}

@Composable
private fun keySelector(keys: List<KeyRecord>, selected: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(keys.firstOrNull { it.id == selected }?.displayName ?: stringResource(R.string.signing_vault_choose_key), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            keys.forEach { key ->
                DropdownMenuItem(
                    text = { Text("${key.displayName} · ${key.primaryAlias}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onSelect(key.id); expanded = false },
                )
            }
        }
    }
}

/**
 * Optional, opt-in server sync settings. The user chooses between their own SSH server and a
 * local/Android `dukoi.com` server; the dukoi token is stored encrypted in the ApiKeyVault and
 * is never shown back in the UI. Sync is off by default and contains no telemetry.
 */
@Composable
fun ServerSyncSettings(
    config: ServerSyncConfig,
    dukoiTokenConfigured: Boolean,
    onSave: (ServerSyncConfig) -> Unit,
    onClearToken: () -> Unit,
) {
    var enabled by rememberSaveable { mutableStateOf(config.enabled) }
    var modeName by rememberSaveable { mutableStateOf(config.mode.name) }
    var sshHost by rememberSaveable { mutableStateOf(config.sshHost) }
    var sshPort by rememberSaveable { mutableStateOf(config.sshPort.toString()) }
    var sshUser by rememberSaveable { mutableStateOf(config.sshUser) }
    var sshKeyPath by rememberSaveable { mutableStateOf(config.sshKeyPath) }
    var sshRemoteDir by rememberSaveable { mutableStateOf(config.sshRemoteDir) }
    var dukoiBaseUrl by rememberSaveable { mutableStateOf(config.dukoiBaseUrl) }
    // Secret: must not enter the saved-state Bundle.
    var dukoiToken by remember { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.server_sync_enabled), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.server_sync_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }

        if (enabled) {
            Text(stringResource(R.string.server_sync_mode_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { modeName = ServerSyncMode.SSH.name }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.server_sync_mode_ssh), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { modeName = ServerSyncMode.DUKOI.name }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.server_sync_mode_dukoi), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (modeName == ServerSyncMode.SSH.name) {
                OutlinedTextField(sshHost, { sshHost = it }, label = { Text(stringResource(R.string.server_sync_ssh_host)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    sshPort,
                    { sshPort = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.server_sync_ssh_port)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(sshUser, { sshUser = it }, label = { Text(stringResource(R.string.server_sync_ssh_user)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(sshKeyPath, { sshKeyPath = it }, label = { Text(stringResource(R.string.server_sync_ssh_key_path)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(sshRemoteDir, { sshRemoteDir = it }, label = { Text(stringResource(R.string.server_sync_ssh_remote_dir)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedTextField(dukoiBaseUrl, { dukoiBaseUrl = it }, label = { Text(stringResource(R.string.server_sync_dukoi_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = dukoiToken,
                    onValueChange = { dukoiToken = it },
                    label = {
                        Text(
                            if (dukoiTokenConfigured) stringResource(R.string.server_sync_dukoi_token_saved)
                            else stringResource(R.string.server_sync_dukoi_token),
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (dukoiTokenConfigured) {
                    TextButton(onClick = onClearToken) {
                        Text(stringResource(R.string.server_sync_clear_token), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        Button(
            onClick = {
                onSave(
                    ServerSyncConfig(
                        enabled = enabled,
                        mode = runCatching { ServerSyncMode.valueOf(modeName) }.getOrDefault(ServerSyncMode.SSH),
                        sshHost = sshHost.trim(),
                        sshPort = sshPort.toIntOrNull() ?: 22,
                        sshUser = sshUser.trim(),
                        sshKeyPath = sshKeyPath.trim(),
                        sshRemoteDir = sshRemoteDir.trim(),
                        dukoiBaseUrl = dukoiBaseUrl.trim(),
                        dukoiToken = dukoiToken.trim(),
                    ),
                )
                saved = true
                dukoiToken = ""
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.server_sync_save)) }

        if (saved) {
            Text(stringResource(R.string.server_sync_saved), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
        }

        Text(
            stringResource(R.string.server_sync_opt_in_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(R.string.server_sync_config_only),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Sidekick assistant settings: the global floating button, an optional independent (more
 * powerful) provider/model, and bounded background research over the user's allowed sources.
 * Everything is opt-in and off by default; the provider's API key is reused from the vault.
 */
@Composable
fun SidekickSettings(
    floatingButton: Boolean,
    useCustomProvider: Boolean,
    backgroundResearch: Boolean,
    researchSources: String,
    provider: ProviderProfile,
    fallbackEnabled: Boolean,
    fallbackModel: String,
    localModelEnabled: Boolean,
    localModelBaseUrl: String,
    localModelName: String,
    workspaceToolsEnabled: Boolean,
    skillsEnabled: Boolean,
    skills: List<Skill>,
    onSetFloatingButton: (Boolean) -> Unit,
    onSetUseCustomProvider: (Boolean) -> Unit,
    onSetBackgroundResearch: (Boolean) -> Unit,
    onSetResearchSources: (String) -> Unit,
    onSaveProvider: (ProviderProfile) -> Unit,
    onSetFallbackEnabled: (Boolean) -> Unit,
    onSetFallbackModel: (String) -> Unit,
    onSetLocalModelEnabled: (Boolean) -> Unit,
    onSetLocalModelBaseUrl: (String) -> Unit,
    onSetLocalModelName: (String) -> Unit,
    onSetWorkspaceToolsEnabled: (Boolean) -> Unit,
    onSetSkillsEnabled: (Boolean) -> Unit,
    onSetSkillEnabled: (String, Boolean) -> Unit,
    onLaunch: () -> Unit,
) {
    var selectedKind by rememberSaveable { mutableStateOf(provider.kind.name) }
    var model by rememberSaveable { mutableStateOf(provider.model) }
    var baseUrl by rememberSaveable { mutableStateOf(provider.baseUrl) }
    var kindMenuOpen by rememberSaveable { mutableStateOf(false) }
    var saved by rememberSaveable { mutableStateOf(false) }

    val providerChoices = ProviderKind.entries.filterNot { it == ProviderKind.CLAUDE }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = onLaunch, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Build, null)
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.sidekick_launch))
        }

        Text(
            stringResource(R.string.sidekick_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sidekick_floating_button), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.sidekick_floating_button_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = floatingButton, onCheckedChange = onSetFloatingButton)
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sidekick_use_custom_provider), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.sidekick_use_custom_provider_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = useCustomProvider, onCheckedChange = onSetUseCustomProvider)
        }

        if (useCustomProvider) {
            Text(stringResource(R.string.sidekick_provider_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Box {
                OutlinedButton(onClick = { kindMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        providerChoices.firstOrNull { it.name == selectedKind }?.title ?: selectedKind,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(expanded = kindMenuOpen, onDismissRequest = { kindMenuOpen = false }) {
                    providerChoices.forEach { kind ->
                        DropdownMenuItem(
                            text = { Text(kind.title) },
                            onClick = {
                                selectedKind = kind.name
                                model = kind.defaultModel
                                baseUrl = kind.defaultBaseUrl
                                kindMenuOpen = false
                            },
                        )
                    }
                }
            }
            OutlinedTextField(model, { model = it }, label = { Text(stringResource(R.string.sidekick_model_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text(stringResource(R.string.sidekick_base_url_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = {
                    val kind = runCatching { ProviderKind.valueOf(selectedKind) }.getOrNull() ?: ProviderKind.ANTHROPIC
                    onSaveProvider(
                        ProviderProfile(
                            kind = kind,
                            baseUrl = baseUrl.trim(),
                            model = model.trim().ifBlank { kind.defaultModel },
                        ),
                    )
                    saved = true
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.sidekick_save)) }
            if (saved) {
                Text(stringResource(R.string.sidekick_saved), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sidekick_fallback_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.sidekick_fallback_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = fallbackEnabled, onCheckedChange = onSetFallbackEnabled)
        }

        if (fallbackEnabled) {
            OutlinedTextField(
                value = fallbackModel,
                onValueChange = onSetFallbackModel,
                label = { Text(stringResource(R.string.sidekick_fallback_model_label)) },
                placeholder = { Text(stringResource(R.string.sidekick_fallback_model_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.sidekick_fallback_note),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.local_model_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.local_model_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = localModelEnabled, onCheckedChange = onSetLocalModelEnabled)
        }

        if (localModelEnabled) {
            OutlinedTextField(
                value = localModelBaseUrl,
                onValueChange = onSetLocalModelBaseUrl,
                label = { Text(stringResource(R.string.local_model_base_url_label)) },
                placeholder = { Text(stringResource(R.string.local_model_base_url_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = localModelName,
                onValueChange = onSetLocalModelName,
                label = { Text(stringResource(R.string.local_model_name_label)) },
                placeholder = { Text(stringResource(R.string.local_model_name_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.local_model_note),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sidekick_background_research), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.sidekick_background_research_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = backgroundResearch, onCheckedChange = onSetBackgroundResearch)
        }

        if (backgroundResearch) {
            OutlinedTextField(
                value = researchSources,
                onValueChange = onSetResearchSources,
                label = { Text(stringResource(R.string.sidekick_research_sources)) },
                placeholder = { Text(stringResource(R.string.sidekick_research_sources_hint), fontSize = 12.sp) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.sidekick_research_note),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.workspace_tools_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.workspace_tools_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = workspaceToolsEnabled, onCheckedChange = onSetWorkspaceToolsEnabled)
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.skills_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.skills_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = skillsEnabled, onCheckedChange = onSetSkillsEnabled)
        }

        if (skillsEnabled) {
            skills.forEach { skill ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(skill.name, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        Text(
                            skill.description,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = skill.enabled, onCheckedChange = { onSetSkillEnabled(skill.id, it) })
                }
            }
        }
    }
}

/**
 * Eco Mode (Token Saver) toggle. Opt-in and off by default; it only reduces costs that scale
 * with verbosity and polling, never disables a feature the user explicitly started.
 */
@Composable
fun EcoModeSettings(
    enabled: Boolean,
    onSetEnabled: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.eco_mode_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.eco_mode_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = onSetEnabled)
        }

        Text(
            stringResource(R.string.eco_mode_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Auto Prompt Engine on/off. Off by default (fail-closed): when off, coding agents send their
 * existing prompts unchanged. When on, the runtime reads AGENTS.md/CLAUDE.md from the workspace as
 * data and merges it into prompts.
 */
@Composable
fun AutoPromptSettings(
    enabled: Boolean,
    onSetEnabled: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.auto_prompt_title), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.auto_prompt_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = onSetEnabled)
        }

        Text(
            stringResource(R.string.auto_prompt_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Model / provider rotation for coding agents. Off by default (fail-closed): when off the coding
 * agents keep their exact reconnect-only behaviour. When on, a transient failure rotates to the
 * next compatible model/provider in the chain. The chain is read-only here and derived from
 * [ProviderRotation.defaultCandidates], filtered to providers with a saved key at launch time.
 */
@Composable
fun ModelRotationSettings(
    enabled: Boolean,
    maxAttempts: Int,
    agent: AgentKind,
    provider: ProviderProfile,
    onSetEnabled: (Boolean) -> Unit,
    onSetMaxAttempts: (Int) -> Unit,
) {
    val chain = remember(agent, provider.kind, provider.model) {
        ProviderRotation.defaultCandidates(agent, provider)
            .map { "${it.kind.title} · ${it.model}" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.model_rotation_enable_label), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.model_rotation_enable_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = onSetEnabled)
        }

        if (enabled) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.model_rotation_max_attempts_label), fontWeight = FontWeight.SemiBold)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { onSetMaxAttempts((maxAttempts - 1).coerceAtLeast(1)) },
                        enabled = maxAttempts > 1,
                        modifier = Modifier.size(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("−", fontWeight = FontWeight.Bold) }
                    Text(
                        text = maxAttempts.toString(),
                        modifier = Modifier.padding(horizontal = 12.dp),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    OutlinedButton(
                        onClick = { onSetMaxAttempts((maxAttempts + 1).coerceAtMost(8)) },
                        enabled = maxAttempts < 8,
                        modifier = Modifier.size(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) { Text("+", fontWeight = FontWeight.Bold) }
                }
            }

            if (chain.isNotEmpty()) {
                Text(
                    stringResource(R.string.model_rotation_order_label),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        chain.forEachIndexed { index, entry ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${index + 1}.",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(24.dp),
                                )
                                Text(entry, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }

        Text(
            stringResource(R.string.model_rotation_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * MCP Servers management: add, edit, test ("Test & List Tools"), enable/disable and delete
 * servers that the Sidekick assistant may use for tool calls. Everything is opt-in; a server is
 * only contacted when the user presses "Test" or when the assistant actually invokes a tool.
 */
@Composable
fun McpServersSettings(
    servers: List<McpServerConfig>,
    toolCatalog: Map<String, List<McpTool>>,
    testingServerId: String?,
    onSave: (McpServerConfig) -> Unit,
    onDelete: (String) -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onTest: (String) -> Unit,
) {
    var editingServerId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingServer = servers.firstOrNull { it.id == editingServerId }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (servers.isEmpty()) {
            Text(
                stringResource(R.string.mcp_servers_empty),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            servers.forEach { server ->
                McpServerRow(
                    server = server,
                    tools = toolCatalog[server.id].orEmpty(),
                    testing = testingServerId == server.id,
                    onToggle = { onSetEnabled(server.id, it) },
                    onEdit = { editingServerId = server.id },
                    onDelete = { onDelete(server.id) },
                    onTest = { onTest(server.id) },
                )
            }
        }

        OutlinedButton(
            onClick = { editingServerId = "__new__" },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Build, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.mcp_add_server))
        }

        Text(
            stringResource(R.string.mcp_servers_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (editingServerId != null) {
        McpServerEditor(
            server = editingServer,
            onDismiss = { editingServerId = null },
            onSave = { config ->
                onSave(config)
                editingServerId = null
            },
            onDelete = editingServer?.let { existing ->
                {
                    onDelete(existing.id)
                    editingServerId = null
                }
            },
        )
    }
}

@Composable
private fun McpServerRow(
    server: McpServerConfig,
    tools: List<McpTool>,
    testing: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(server.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        if (server.transport == McpTransport.HTTP) server.url else server.command,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = server.enabled, onCheckedChange = onToggle)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onTest, enabled = server.enabled && !testing) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.mcp_test_list_tools), fontSize = 12.sp)
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Edit, stringResource(R.string.mcp_edit_server), Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, stringResource(R.string.mcp_delete_server), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                }
            }
            if (tools.isNotEmpty()) {
                Text(
                    tools.joinToString(" · ") { it.name },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun McpServerEditor(
    server: McpServerConfig?,
    onDismiss: () -> Unit,
    onSave: (McpServerConfig) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by rememberSaveable { mutableStateOf(server?.name.orEmpty()) }
    var transport by rememberSaveable { mutableStateOf((server?.transport ?: McpTransport.HTTP).name) }
    var url by rememberSaveable { mutableStateOf(server?.url.orEmpty()) }
    var command by rememberSaveable { mutableStateOf(server?.command.orEmpty()) }
    // Secret: must not enter the saved-state Bundle (parcelled out of app-private storage).
    var token by remember { mutableStateOf(server?.bearerToken.orEmpty()) }
    var confirmMode by rememberSaveable { mutableStateOf((server?.confirmMode ?: McpToolConfirmMode.MUTATING_ONLY).name) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (server == null) R.string.mcp_add_server else R.string.mcp_edit_server)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.mcp_name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.mcp_transport_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { transport = McpTransport.HTTP.name }, modifier = Modifier.weight(1f)) {
                        Text("HTTP", color = if (transport == McpTransport.HTTP.name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { transport = McpTransport.STDIO.name }, modifier = Modifier.weight(1f)) {
                        Text("Stdio", color = if (transport == McpTransport.STDIO.name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (transport == McpTransport.HTTP.name) {
                    OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.mcp_url_label)) }, placeholder = { Text("https://…", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(command, { command = it }, label = { Text(stringResource(R.string.mcp_command_label)) }, placeholder = { Text(stringResource(R.string.mcp_command_hint), fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(
                    token,
                    { token = it },
                    label = { Text(stringResource(R.string.mcp_token_label)) },
                    placeholder = { Text(stringResource(R.string.mcp_token_hint), fontSize = 12.sp) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.mcp_confirm_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    McpToolConfirmMode.entries.forEach { mode ->
                        TextButton(
                            onClick = { confirmMode = mode.name },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                when (mode) {
                                    McpToolConfirmMode.ALWAYS_CONFIRM -> stringResource(R.string.mcp_confirm_always)
                                    McpToolConfirmMode.MUTATING_ONLY -> stringResource(R.string.mcp_confirm_mutating)
                                    McpToolConfirmMode.NEVER -> stringResource(R.string.mcp_confirm_never)
                                },
                                fontSize = 11.sp,
                                color = if (confirmMode == mode.name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    stringResource(R.string.mcp_token_note),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val existingId = server?.id ?: java.util.UUID.randomUUID().toString()
                    onSave(
                        McpServerConfig(
                            id = existingId,
                            name = name.trim(),
                            transport = runCatching { McpTransport.valueOf(transport) }.getOrDefault(McpTransport.HTTP),
                            url = url.trim(),
                            command = command.trim(),
                            bearerToken = token.trim(),
                            confirmMode = runCatching { McpToolConfirmMode.valueOf(confirmMode) }.getOrDefault(McpToolConfirmMode.MUTATING_ONLY),
                            enabled = server?.enabled ?: true,
                        ),
                    )
                },
                enabled = name.isNotBlank() && (if (transport == McpTransport.HTTP.name) url.isNotBlank() else command.isNotBlank()),
            ) {
                Text(stringResource(R.string.mcp_save))
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.mcp_delete_server), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.mcp_cancel)) }
            }
        },
    )
}

/**
 * Document base (RAG) management: the user saves small text documents and the Sidekick assistant
 * retrieves the most relevant passages at question time. Everything is on-device and opt-in; the
 * store is a keyword index (no embedding service, no external call) and is never sent anywhere
 * except the relevant passages injected into the user's own configured provider.
 */
@Composable
fun RagSettings(
    enabled: Boolean,
    documents: List<RagDocument>,
    onSetEnabled: (Boolean) -> Unit,
    onSaveDocument: (RagDocument) -> Unit,
    onDeleteDocument: (String) -> Unit,
) {
    var editingDocumentId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingDocument = documents.firstOrNull { it.id == editingDocumentId }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.rag_enabled), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.rag_enabled_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = onSetEnabled)
        }

        if (documents.isEmpty()) {
            Text(
                stringResource(R.string.rag_empty),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            documents.forEach { document ->
                RagDocumentRow(
                    document = document,
                    onEdit = { editingDocumentId = document.id },
                    onDelete = { onDeleteDocument(document.id) },
                )
            }
        }

        OutlinedButton(
            onClick = { editingDocumentId = "__new__" },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Add, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.rag_add_document))
        }

        Text(
            stringResource(R.string.rag_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (editingDocumentId != null) {
        RagDocumentEditor(
            document = editingDocument,
            onDismiss = { editingDocumentId = null },
            onSave = { document ->
                onSaveDocument(document)
                editingDocumentId = null
            },
        )
    }
}

@Composable
private fun RagDocumentRow(
    document: RagDocument,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Description, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    document.title.ifBlank { stringResource(R.string.rag_untitled) },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val charCount = stringResource(R.string.rag_char_count, document.text.length)
                Text(
                    if (document.source.isNotBlank()) "$charCount · ${document.source}" else charCount,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Edit, stringResource(R.string.rag_edit_document), Modifier.size(17.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Delete, stringResource(R.string.rag_delete_document), Modifier.size(17.dp), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun RagDocumentEditor(
    document: RagDocument?,
    onDismiss: () -> Unit,
    onSave: (RagDocument) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(document?.title.orEmpty()) }
    var source by rememberSaveable { mutableStateOf(document?.source.orEmpty()) }
    var text by rememberSaveable { mutableStateOf(document?.text.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (document == null) R.string.rag_add_document else R.string.rag_edit_document)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    title,
                    { title = it },
                    label = { Text(stringResource(R.string.rag_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    source,
                    { source = it },
                    label = { Text(stringResource(R.string.rag_source_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    text,
                    { text = it.take(RagIndex.MAX_DOC_TEXT_CHARS) },
                    label = { Text(stringResource(R.string.rag_text_label)) },
                    placeholder = { Text(stringResource(R.string.rag_text_hint), fontSize = 12.sp) },
                    minLines = 4,
                    maxLines = 9,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.rag_char_count, text.length),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        RagDocument(
                            id = document?.id ?: java.util.UUID.randomUUID().toString(),
                            title = title.trim().ifBlank { text.trim().take(42).ifBlank { "Document" } },
                            text = text.trim(),
                            source = source.trim(),
                        ),
                    )
                },
                enabled = text.isNotBlank(),
            ) {
                Text(stringResource(R.string.rag_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.rag_cancel)) }
        },
    )
}


/**
 * SSH Servers management: add/edit/delete profiles, choose password or private-key auth, run a
 * TOFU-gated "Test connection", toggle the SSH tunnel, and run a single remote command. Secrets
 * are passed up through [onSave] and never displayed after entry; the pinned host-key fingerprint
 * is confirmed through a dedicated trust dialog on first use.
 */
@Composable
fun SshSettings(
    profiles: List<SshProfile>,
    testingProfileId: String?,
    runningTunnelIds: Set<String>,
    activeShellProfileId: String?,
    pendingTofu: SshTofuPrompt?,
    commandResult: SshCommandResult?,
    onSave: (SshProfile, String?, String?, String?) -> Unit,
    onDelete: (String) -> Unit,
    onTest: (String) -> Unit,
    onToggleTunnel: (String, Boolean) -> Unit,
    onDisconnect: (String) -> Unit,
    onConfirmTofu: () -> Unit,
    onDismissTofu: () -> Unit,
    onResetFingerprint: (String) -> Unit,
    onRunCommand: (String, String) -> Unit,
    onDismissCommandResult: () -> Unit,
    onOpenTerminal: (String) -> Unit,
    onOpenVpsDashboard: () -> Unit = {},
    onClearHistory: () -> Unit = {},
) {
    var editingProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingProfile = profiles.firstOrNull { it.id == editingProfileId }
    var runningCommandFor by rememberSaveable { mutableStateOf<String?>(null) }
    var commandText by rememberSaveable { mutableStateOf("") }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val deletingProfile = profiles.firstOrNull { it.id == pendingDelete }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (profiles.isEmpty()) {
            Text(
                stringResource(R.string.ssh_empty),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            profiles.forEach { profile ->
                SshProfileRow(
                    profile = profile,
                    testing = testingProfileId == profile.id,
                    tunnelRunning = profile.id in runningTunnelIds,
                    shellActive = profile.id == activeShellProfileId,
                    onToggleTunnel = { onToggleTunnel(profile.id, it) },
                    onDisconnect = { onDisconnect(profile.id) },
                    onEdit = { editingProfileId = profile.id },
                    onDelete = { pendingDelete = profile.id },
                    onTest = { onTest(profile.id) },
                    onRunCommand = { runningCommandFor = profile.id },
                    onOpenTerminal = { onOpenTerminal(profile.id) },
                )
            }
        }

        OutlinedButton(
            onClick = { editingProfileId = "__new__" },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.Add, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.ssh_add_server))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onOpenVpsDashboard,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Build, null, Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text(stringResource(R.string.vps_dashboard_open), fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onClearHistory,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.DeleteSweep, null, Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text(stringResource(R.string.ssh_clear_history), fontSize = 12.sp)
            }
        }

        Text(
            stringResource(R.string.ssh_note),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    deletingProfile?.let { profile ->
        SshDeleteConfirmDialog(
            profile = profile,
            onConfirm = {
                onDelete(profile.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }

    if (editingProfileId != null) {
        SshProfileEditor(
            profile = editingProfile,
            onDismiss = { editingProfileId = null },
            onSave = { profile, password, key, passphrase ->
                onSave(profile, password, key, passphrase)
                editingProfileId = null
            },
            onDelete = editingProfile?.let { existing ->
                {
                    onDelete(existing.id)
                    editingProfileId = null
                }
            },
            onResetFingerprint = editingProfile?.let { existing ->
                { onResetFingerprint(existing.id) }
            },
        )
    }

    pendingTofu?.let { prompt ->
        SshTofuDialog(prompt = prompt, onConfirm = onConfirmTofu, onDismiss = onDismissTofu)
    }

    runningCommandFor?.let { profileId ->
        val profile = profiles.firstOrNull { it.id == profileId }
        if (profile != null) {
            SshRunCommandDialog(
                profile = profile,
                command = commandText,
                onCommandChange = { commandText = it },
                result = commandResult?.takeIf { it.profileId == profile.id },
                onRun = { onRunCommand(profile.id, commandText) },
                onDismiss = {
                    runningCommandFor = null
                    commandText = ""
                    onDismissCommandResult()
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SshProfileRow(
    profile: SshProfile,
    testing: Boolean,
    tunnelRunning: Boolean,
    shellActive: Boolean,
    onToggleTunnel: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
    onRunCommand: () -> Unit,
    onOpenTerminal: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Title row: name/address on the left, always-visible Edit + Delete on the right.
            // Keeping them here (instead of at the end of the action row) guarantees they are never
            // pushed off-screen on narrow displays.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profile.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "${profile.username}@${profile.endpointLabel()} · " +
                            stringResource(if (profile.authType == SshAuthType.PASSWORD) R.string.ssh_auth_password else R.string.ssh_auth_key),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.Edit,
                        stringResource(R.string.ssh_edit_server),
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.errorContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Default.Delete,
                            stringResource(R.string.ssh_delete_server),
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (profile.tunnelEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (tunnelRunning) {
                            stringResource(R.string.ssh_tunnel_running) + ":${profile.tunnelLocalPort}"
                        } else {
                            "127.0.0.1:${profile.tunnelLocalPort} → ${profile.tunnelRemoteHost}:${profile.tunnelRemotePort}"
                        },
                        fontSize = 11.sp,
                        color = if (tunnelRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Switch(checked = tunnelRunning, onCheckedChange = onToggleTunnel)
                }
            }
            // Action buttons wrap onto multiple lines on narrow screens so nothing is clipped.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(onClick = onTest, enabled = !testing) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ssh_test_connection), fontSize = 12.sp)
                }
                OutlinedButton(onClick = onRunCommand) {
                    Icon(Icons.Default.Build, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ssh_run_command), fontSize = 12.sp)
                }
                OutlinedButton(onClick = onOpenTerminal) {
                    Icon(Icons.Default.Terminal, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ssh_open_terminal), fontSize = 12.sp)
                }
                if (tunnelRunning || shellActive) {
                    OutlinedButton(onClick = onDisconnect) {
                        Icon(Icons.Default.LinkOff, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.ssh_disconnect), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SshProfileEditor(
    profile: SshProfile?,
    onDismiss: () -> Unit,
    onSave: (SshProfile, String?, String?, String?) -> Unit,
    onDelete: (() -> Unit)?,
    onResetFingerprint: (() -> Unit)?,
) {
    var name by rememberSaveable { mutableStateOf(profile?.name.orEmpty()) }
    var host by rememberSaveable { mutableStateOf(profile?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((profile?.port ?: 22).toString()) }
    var username by rememberSaveable { mutableStateOf(profile?.username ?: "root") }
    var authType by rememberSaveable { mutableStateOf((profile?.authType ?: SshAuthType.PASSWORD).name) }
    // Secrets: must not enter the saved-state Bundle (parcelled out of app-private storage).
    var password by remember { mutableStateOf("") }
    var privateKey by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var passphraseRequired by rememberSaveable { mutableStateOf(profile?.passphraseRequired ?: false) }
    var tunnelEnabled by rememberSaveable { mutableStateOf(profile?.tunnelEnabled ?: false) }
    var localPort by rememberSaveable { mutableStateOf((profile?.tunnelLocalPort ?: 11434).toString()) }
    var remoteHost by rememberSaveable { mutableStateOf(profile?.tunnelRemoteHost ?: "127.0.0.1") }
    var remotePort by rememberSaveable { mutableStateOf((profile?.tunnelRemotePort ?: 11434).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (profile == null) R.string.ssh_add_server else R.string.ssh_edit_server)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.ssh_name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(host, { host = it }, label = { Text(stringResource(R.string.ssh_host_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    port,
                    { port = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.ssh_port_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(username, { username = it }, label = { Text(stringResource(R.string.ssh_username_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Text(stringResource(R.string.ssh_auth_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { authType = SshAuthType.PASSWORD.name }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.ssh_auth_password), color = if (authType == SshAuthType.PASSWORD.name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { authType = SshAuthType.PRIVATE_KEY.name }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.ssh_auth_key), color = if (authType == SshAuthType.PRIVATE_KEY.name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (authType == SshAuthType.PASSWORD.name) {
                    OutlinedTextField(
                        password,
                        { password = it },
                        label = { Text(stringResource(R.string.ssh_password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        privateKey,
                        { privateKey = it },
                        label = { Text(stringResource(R.string.ssh_private_key_label)) },
                        placeholder = { Text(stringResource(R.string.ssh_private_key_hint), fontSize = 12.sp) },
                        minLines = 4,
                        maxLines = 9,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = passphraseRequired, onCheckedChange = { passphraseRequired = it })
                        Text(stringResource(R.string.ssh_passphrase_required), fontSize = 12.sp)
                    }
                    if (passphraseRequired) {
                        OutlinedTextField(
                            passphrase,
                            { passphrase = it },
                            label = { Text(stringResource(R.string.ssh_passphrase_label)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.ssh_tunnel_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Switch(checked = tunnelEnabled, onCheckedChange = { tunnelEnabled = it })
                }
                if (tunnelEnabled) {
                    OutlinedTextField(
                        localPort,
                        { localPort = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.ssh_tunnel_local_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(remoteHost, { remoteHost = it }, label = { Text(stringResource(R.string.ssh_tunnel_remote_host)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        remotePort,
                        { remotePort = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.ssh_tunnel_remote_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val existingId = profile?.id ?: java.util.UUID.randomUUID().toString()
                    val auth = runCatching { SshAuthType.valueOf(authType) }.getOrDefault(SshAuthType.PASSWORD)
                    onSave(
                        SshProfile(
                            id = existingId,
                            name = name.trim(),
                            host = host.trim(),
                            port = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 22,
                            username = username.trim().ifBlank { "root" },
                            authType = auth,
                            passphraseRequired = passphraseRequired,
                            tunnelEnabled = tunnelEnabled,
                            tunnelLocalPort = localPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: 11434,
                            tunnelRemoteHost = remoteHost.trim().ifBlank { "127.0.0.1" },
                            tunnelRemotePort = remotePort.toIntOrNull()?.takeIf { it in 1..65535 } ?: 11434,
                        ),
                        password?.trim()?.takeIf(String::isNotEmpty),
                        privateKey?.trim()?.takeIf(String::isNotEmpty),
                        passphrase?.trim()?.takeIf(String::isNotEmpty),
                    )
                },
                enabled = name.isNotBlank() && host.isNotBlank() && username.isNotBlank(),
            ) {
                Text(stringResource(R.string.ssh_save))
            }
        },
        dismissButton = {
            Row {
                if (onResetFingerprint != null) {
                    TextButton(onClick = onResetFingerprint) {
                        Text(stringResource(R.string.ssh_reset_pin))
                    }
                }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.ssh_delete_server), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ssh_cancel)) }
            }
        },
    )
}

@Composable
private fun SshTofuDialog(
    prompt: SshTofuPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ssh_tofu_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ssh_tofu_message, prompt.profileName, prompt.fingerprint), fontSize = 13.sp)
                Text(
                    prompt.fingerprint,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.ssh_tofu_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ssh_tofu_cancel)) }
        },
    )
}

@Composable
private fun SshDeleteConfirmDialog(
    profile: SshProfile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ssh_delete_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.ssh_delete_confirm_message, profile.name, profile.endpointLabel()),
                    fontSize = 13.sp,
                )
                Text(
                    profile.endpointLabel(),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.ssh_delete_confirm_button), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ssh_cancel)) }
        },
    )
}

@Composable
private fun SshRunCommandDialog(
    profile: SshProfile,
    command: String,
    onCommandChange: (String) -> Unit,
    result: SshCommandResult?,
    onRun: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ssh_run_command) + " · ${profile.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    command,
                    onCommandChange,
                    label = { Text(stringResource(R.string.ssh_run_command)) },
                    placeholder = { Text(stringResource(R.string.ssh_command_hint), fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (result != null) {
                    Text(stringResource(R.string.ssh_command_result), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        result.exitStatus?.let { stringResource(R.string.ssh_command_exit, it) } ?: "",
                        fontSize = 11.sp,
                        color = if (result.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        result.output.ifBlank { stringResource(R.string.ssh_command_no_output) },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRun, enabled = command.isNotBlank()) { Text(stringResource(R.string.ssh_run_command)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ssh_cancel)) }
        },
    )
}
