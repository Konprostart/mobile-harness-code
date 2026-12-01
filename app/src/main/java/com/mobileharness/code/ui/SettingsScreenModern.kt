package com.mobileharness.code.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.FilterChip
import com.mobileharness.code.research.ResearchDepth
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobileharness.code.BuildConfig
import com.mobileharness.code.data.ApiKeyInfo
import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.DEEPSEEK_HARNESS_PROVIDERS
import com.mobileharness.code.model.DSH_PROTOCOL_PROVIDERS
import com.mobileharness.code.model.DevStack
import com.mobileharness.code.model.ModelPresets
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.model.providersForAgent
import com.mobileharness.code.device.PrivilegeRoute
import com.mobileharness.code.mcp.McpServerConfig
import com.mobileharness.code.sidekick.RagDocument
import com.mobileharness.code.network.ConnectionValidation
import com.mobileharness.code.network.DiscoveredModel
import com.mobileharness.code.network.ModelDiscoveryResult
import com.mobileharness.code.network.ServerSyncConfig
import com.mobileharness.code.network.ssh.SshProfile
import androidx.compose.material.icons.filled.Language
import androidx.compose.ui.res.stringResource
import com.mobileharness.code.R
import com.mobileharness.code.runtime.AntigravityAuthStatus
import com.mobileharness.code.ui.theme.AppLanguage
import com.mobileharness.code.ui.theme.AppThemeMode
import com.mobileharness.code.ui.theme.PocketOrange
import kotlinx.coroutines.launch

private enum class SettingsSection { APPEARANCE, LANGUAGE, TOOLS, RUNTIME, DIAGNOSTICS, DEVELOPER_TOOLS, ACCOUNT, BACKUP, UPDATES, GRADLE_MEMORY, RELEASE_SIGNING, SIGNING_VAULT, CLOUD_BACKUP, SERVER_SYNC, TELEGRAM, SIDEKICK, MCP_SERVERS, ECO_MODE, AUTO_PROMPT, AUTO_PROMPT_LIBRARY, TOKEN_COST_MANAGER, SKILLS_PLUGINS, VOICE, DEVICE_CONTROL, MULTI_AGENT, RESEARCH, MODEL_ROTATION, RAG, SSH, SHARE_INVITE, GROM }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: AppUiState,
    onSaveProvider: (ProviderProfile, String) -> Unit,
    onDiscoverModels: suspend (ProviderProfile, String) -> ModelDiscoveryResult,
    onValidateProvider: suspend (ProviderProfile, String, List<DiscoveredModel>) -> ConnectionValidation,
    onSetThemeMode: (AppThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit = {},
    onSetLanguage: (String) -> Unit = {},
    onPing: () -> Unit,
    onClearTerminal: () -> Unit,
    getSavedApiKey: (String) -> String,
    getSavedApiKeys: (String) -> List<ApiKeyInfo>,
    onAddApiKey: (String, String, String) -> List<ApiKeyInfo>,
    onActivateApiKey: (String, String) -> List<ApiKeyInfo>,
    onRemoveApiKey: (String, String) -> List<ApiKeyInfo>,
    onInstallDevStack: (DevStack) -> Unit = {},
    onRemoveDevStack: (DevStack) -> Unit = {},
    onEnableDeno: () -> Unit = {},
    onDisableDeno: () -> Unit = {},
    onClearDenoCache: () -> Unit = {},
    onInstallAgent: (AgentKind) -> Unit = {},
    onCheckAgentUpdates: () -> Unit = {},
    onUpdateAgent: (AgentKind) -> Unit = {},
    onStartAntigravityLogin: () -> Unit = {},
    onSubmitAntigravityCode: (String) -> Unit = {},
    onLogoutAntigravity: () -> Unit = {},
    onRefreshAntigravityModels: () -> Unit = {},
    onSetAntigravityModel: (String) -> Unit = {},
    onSetAntigravityEffort: (String) -> Unit = {},
    initialDebugUpdateManifestUrl: String = "",
    onSetDebugUpdateManifestUrl: (String) -> Unit = {},
    onClearDebugUpdateManifestUrl: () -> Unit = {},
    onRefreshDiagnostics: () -> Unit = {},
    onStopInactiveProcesses: () -> Unit = {},
    onClearRuntimeCache: () -> Unit = {},
    showBackupDot: Boolean = false,
    onBackupOpened: () -> Unit = {},
    openBackup: Boolean = false,
    onCreateAccount: (String, String) -> Unit = { _, _ -> },
    onSignOutAccount: () -> Unit = {},
    onClearAccountMessage: () -> Unit = {},
    onAccountBackedUp: () -> Unit = {},
    onSetGradleMemoryAuto: (Boolean) -> Unit = {},
    onSetGradleMemoryOverride: (Int, Int) -> Unit = { _, _ -> },
    onPickReleaseKeystore: (Uri) -> Unit = {},
    onSetReleaseKeyAlias: (String) -> Unit = {},
    onClearReleaseKeystore: () -> Unit = {},
    onRunReleasePipeline: (String, String) -> Unit = { _, _ -> },
    onSaveReleaseToDownloads: () -> Unit = {},
    onExportReleaseArtifact: (Uri) -> Unit = {},
    onSaveServerSyncConfig: (ServerSyncConfig) -> Unit = {},
    onClearServerSyncToken: () -> Unit = {},
    onSetSidekickFloatingButton: (Boolean) -> Unit = {},
    onSetSidekickUseCustomProvider: (Boolean) -> Unit = {},
    onSetSidekickBackgroundResearch: (Boolean) -> Unit = {},
    onSetSidekickResearchSources: (String) -> Unit = {},
    onSaveSidekickProvider: (ProviderProfile) -> Unit = {},
    onSetSidekickFallbackEnabled: (Boolean) -> Unit = {},
    onSetSidekickFallbackModel: (String) -> Unit = {},
    onSetLocalModelEnabled: (Boolean) -> Unit = {},
    onSetLocalModelBaseUrl: (String) -> Unit = {},
    onSetLocalModelName: (String) -> Unit = {},
    onSetWorkspaceToolsEnabled: (Boolean) -> Unit = {},
    onSetSkillsEnabled: (Boolean) -> Unit = {},
    onSetSkillEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onSetEcoMode: (Boolean) -> Unit = {},
    onSetAutoPromptEnabled: (Boolean) -> Unit = {},
    onSetAutoPromptSystemEnabled: (Boolean) -> Unit = {},
    onOpenAutoPrompt: () -> Unit = {},
    onOpenTokenCostManager: () -> Unit = {},
    onOpenSkillsPlugins: () -> Unit = {},
    onOpenVoiceSettings: () -> Unit = {},
    onOpenDeviceControl: () -> Unit = {},
    onOpenMultiAgentDashboard: () -> Unit = {},
    onRunDeepResearch: (String, ResearchDepth) -> Unit = { _, _ -> },
    onSetAgentRotationEnabled: (Boolean) -> Unit = {},
    onSetAgentRotationMaxAttempts: (Int) -> Unit = {},
    onCheckForAppUpdate: () -> Unit = {},
    onInstallAppUpdate: () -> Unit = {},
    onRefreshDevTools: () -> Unit = {},
    onClearDevToolsCrashLogs: () -> Unit = {},
    onClearDevToolsRoutingLog: () -> Unit = {},
    onClearDevToolsMcpToolLog: () -> Unit = {},
    onSaveMcpServer: (McpServerConfig) -> Unit = {},
    onDeleteMcpServer: (String) -> Unit = {},
    onSetMcpServerEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onTestMcpServer: (String) -> Unit = {},
    onSetRagEnabled: (Boolean) -> Unit = {},
    onSaveRagDocument: (RagDocument) -> Unit = {},
    onDeleteRagDocument: (String) -> Unit = {},
    onSaveSshProfile: (SshProfile, String?, String?, String?) -> Unit = { _, _, _, _ -> },
    onDeleteSshProfile: (String) -> Unit = {},
    onTestSshProfile: (String) -> Unit = {},
    onSetSshTunnel: (String, Boolean) -> Unit = { _, _ -> },
    onDisconnectSshProfile: (String) -> Unit = {},
    onConfirmSshTofu: () -> Unit = {},
    onDismissSshTofu: () -> Unit = {},
    onResetSshFingerprint: (String) -> Unit = {},
    onRunSshCommand: (String, String) -> Unit = { _, _ -> },
    onDismissSshCommandResult: () -> Unit = {},
    onClearDevToolsSshLog: () -> Unit = {},
    onOpenSshTerminal: (String) -> Unit = {},
    onOpenVpsDashboard: () -> Unit = {},
    onTogglePrivilegeRoute: (PrivilegeRoute, Boolean) -> Unit = { _, _ -> },
    onRequestShizukuPermission: () -> Unit = {},
    onRunPrivilegeTest: () -> Unit = {},
    onClearPrivilegedLog: () -> Unit = {},
    onRecordInviteShare: () -> Unit = {},
    onRedeemInvite: (String) -> Unit = {},
    onClearInviteRedeemMessage: () -> Unit = {},
    signingVaultActions: SigningVaultActions? = null,
    signingCloudBackupActions: SigningCloudBackupActions? = null,
) {
    val context = LocalContext.current
    val installPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onInstallAppUpdate()
    }
    var expanded by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    LaunchedEffect(openBackup) {
        if (openBackup) {
            expanded = SettingsSection.BACKUP
            onBackupOpened()
        }
    }
    var terminalCleared by remember { mutableStateOf(false) }
    var showReliabilityHelp by rememberSaveable { mutableStateOf(false) }
    var stackPendingRemoval by remember { mutableStateOf<DevStack?>(null) }
    var denoCachePendingClear by remember { mutableStateOf(false) }
    var showSidekick by rememberSaveable { mutableStateOf(false) }

    if (showSidekick) {
        Dialog(
            onDismissRequest = { showSidekick = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                SidekickScreen(onClose = { showSidekick = false })
            }
        }
    }

    stackPendingRemoval?.let { stack ->
        AlertDialog(
            onDismissRequest = { stackPendingRemoval = null },
            title = { Text(stringResource(R.string.tools_remove_dialog_title, stack.localizedLabel())) },
            text = {
                Text(stringResource(R.string.tools_remove_dialog_desc))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        stackPendingRemoval = null
                        onRemoveDevStack(stack)
                    },
                ) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { stackPendingRemoval = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    if (denoCachePendingClear) {
        AlertDialog(
            onDismissRequest = { denoCachePendingClear = false },
            title = { Text(stringResource(R.string.deno_clear_cache_title)) },
            text = {
                Text(stringResource(R.string.deno_clear_cache_desc))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        denoCachePendingClear = false
                        onClearDenoCache()
                    },
                ) { Text(stringResource(R.string.deno_clear_cache), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { denoCachePendingClear = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    fun toggle(section: SettingsSection) {
        expanded = if (expanded == section) null else section
    }

    Scaffold(
        topBar = {
            TopAppBar(
                modifier = Modifier.padding(top = 8.dp),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(9.dp),
                                )
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                                    shape = RoundedCornerShape(9.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.settings_subtitle), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).imePadding(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            item {
                SettingsAccordion(
                    title = stringResource(R.string.settings_appearance),
                    subtitle = when (state.themeMode) {
                        AppThemeMode.DARK -> stringResource(R.string.theme_dark_subtitle)
                        AppThemeMode.LIGHT -> stringResource(R.string.theme_light_subtitle)
                        AppThemeMode.SYSTEM -> stringResource(R.string.theme_system_subtitle)
                    },
                    icon = Icons.Default.Tune,
                    expanded = expanded == SettingsSection.APPEARANCE,
                    onClick = { toggle(SettingsSection.APPEARANCE) },
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModernThemeChoice(stringResource(R.string.theme_dark), Icons.Default.DarkMode, state.themeMode == AppThemeMode.DARK, { onSetThemeMode(AppThemeMode.DARK) }, Modifier.weight(1f))
                        ModernThemeChoice(stringResource(R.string.theme_light), Icons.Default.LightMode, state.themeMode == AppThemeMode.LIGHT, { onSetThemeMode(AppThemeMode.LIGHT) }, Modifier.weight(1f))
                        ModernThemeChoice(stringResource(R.string.theme_system), Icons.Default.PhoneAndroid, state.themeMode == AppThemeMode.SYSTEM, { onSetThemeMode(AppThemeMode.SYSTEM) }, Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.theme_dynamic_color), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                stringResource(R.string.theme_dynamic_color_subtitle),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = state.dynamicColorEnabled, onCheckedChange = onSetDynamicColor)
                    }
                }
            }

            item {
                val update = state.appUpdate
                val status = state.appUpdateStatus
                SettingsAccordion(
                    title = stringResource(R.string.settings_updates),
                    subtitle = stringResource(R.string.settings_updates_subtitle),
                    icon = Icons.Default.Download,
                    expanded = expanded == SettingsSection.UPDATES,
                    onClick = { toggle(SettingsSection.UPDATES) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            stringResource(R.string.whats_new_version, BuildConfig.VERSION_NAME),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onCheckForAppUpdate,
                            enabled = status != AppUpdateStatus.DOWNLOADING,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.ws_check_for_updates))
                        }
                        when {
                            update == null -> Text(
                                stringResource(R.string.ws_up_to_date),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            status == AppUpdateStatus.DOWNLOADING -> {
                                val total = state.appUpdateTotalBytes
                                val downloaded = state.appUpdateDownloadedBytes
                                val progress = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                                if (total > 0) {
                                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                                Text(
                                    if (total > 0) {
                                        stringResource(
                                            R.string.ws_update_downloading_progress,
                                            formatTransferMb(downloaded),
                                            formatTransferMb(total),
                                            (progress * 100).toInt(),
                                        )
                                    } else {
                                        stringResource(R.string.ws_update_downloading, formatTransferMb(downloaded))
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            status == AppUpdateStatus.INSTALLING -> Text(
                                stringResource(R.string.ws_update_verified_installing),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            else -> {
                                Text(stringResource(R.string.ws_update_ready), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(
                                    stringResource(R.string.ws_update_to, update.versionName),
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (update.sizeBytes > 0) {
                                    Text(
                                        stringResource(R.string.ws_update_download_size, formatTransferMb(update.sizeBytes)),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                update.notes.takeIf { it.isNotBlank() }?.let {
                                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
                                Button(
                                    onClick = {
                                        if (!canInstall) {
                                            installPermissionLauncher.launch(
                                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                                            )
                                        } else {
                                            onInstallAppUpdate()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (!canInstall) stringResource(R.string.ws_grant_permission) else stringResource(R.string.ws_download_and_install))
                                }
                            }
                        }
                        state.appUpdateError?.let {
                            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.account_title),
                    subtitle = stringResource(R.string.account_subtitle),
                    icon = Icons.Default.AccountCircle,
                    expanded = expanded == SettingsSection.ACCOUNT,
                    onClick = { toggle(SettingsSection.ACCOUNT) },
                ) {
                    AccountSection(
                        state = state,
                        busy = state.isRunning || state.projectTerminalRunning || state.androidBuildRunning ||
                            state.projectExportRunning || state.agentInstalling != null || state.devStackInstalling != null,
                        onCreateAccount = onCreateAccount,
                        onSignOut = onSignOutAccount,
                        onClearMessage = onClearAccountMessage,
                        onBackedUp = onAccountBackedUp,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.backup_title),
                    subtitle = stringResource(R.string.backup_subtitle),
                    icon = Icons.Default.Backup,
                    expanded = expanded == SettingsSection.BACKUP,
                    onClick = {
                        toggle(SettingsSection.BACKUP)
                        onBackupOpened()
                    },
                    showDot = showBackupDot,
                ) {
                    BackupRestoreSection(
                        busy = state.isRunning || state.projectTerminalRunning || state.androidBuildRunning ||
                            state.projectExportRunning || state.agentInstalling != null || state.devStackInstalling != null,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.diagnostics_title),
                    subtitle = stringResource(R.string.diagnostics_subtitle),
                    icon = Icons.Default.Memory,
                    expanded = expanded == SettingsSection.DIAGNOSTICS,
                    onClick = {
                        val opening = expanded != SettingsSection.DIAGNOSTICS
                        toggle(SettingsSection.DIAGNOSTICS)
                        if (opening) onRefreshDiagnostics()
                    },
                ) {
                    DeveloperDiagnosticsContent(
                        state = state,
                        onRefresh = onRefreshDiagnostics,
                        onStopInactiveProcesses = onStopInactiveProcesses,
                        onClearRuntimeCache = onClearRuntimeCache,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.devtools_title),
                    subtitle = stringResource(R.string.devtools_subtitle),
                    icon = Icons.Default.Code,
                    expanded = expanded == SettingsSection.DEVELOPER_TOOLS,
                    onClick = {
                        val opening = expanded != SettingsSection.DEVELOPER_TOOLS
                        toggle(SettingsSection.DEVELOPER_TOOLS)
                        if (opening) onRefreshDevTools()
                    },
                ) {
                    DeveloperToolsContent(
                        state = state.devTools,
                        onRefresh = onRefreshDevTools,
                        onClearCrashLogs = onClearDevToolsCrashLogs,
                        onClearRoutingLog = onClearDevToolsRoutingLog,
                        onClearMcpToolLog = onClearDevToolsMcpToolLog,
                        onClearSshLog = onClearDevToolsSshLog,
                        onTogglePrivilegeRoute = onTogglePrivilegeRoute,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        onRunPrivilegeTest = onRunPrivilegeTest,
                        onClearPrivilegedLog = onClearPrivilegedLog,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.gradle_memory_title),
                    subtitle = stringResource(R.string.gradle_memory_subtitle),
                    icon = Icons.Default.Memory,
                    expanded = expanded == SettingsSection.GRADLE_MEMORY,
                    onClick = { toggle(SettingsSection.GRADLE_MEMORY) },
                ) {
                    GradleMemorySettings(
                        state = state,
                        onSetAuto = onSetGradleMemoryAuto,
                        onSaveOverride = onSetGradleMemoryOverride,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.release_signing_title),
                    subtitle = stringResource(R.string.release_signing_subtitle),
                    icon = Icons.Default.Build,
                    expanded = expanded == SettingsSection.RELEASE_SIGNING,
                    onClick = { toggle(SettingsSection.RELEASE_SIGNING) },
                ) {
                    ReleaseSigningSettings(
                        state = state,
                        onPickKeystore = onPickReleaseKeystore,
                        onSetAlias = onSetReleaseKeyAlias,
                        onClearKeystore = onClearReleaseKeystore,
                        onRunPipeline = onRunReleasePipeline,
                        onSaveDownloads = onSaveReleaseToDownloads,
                        onExport = onExportReleaseArtifact,
                    )
                }
            }

            if (signingVaultActions != null) {
                item {
                    SettingsAccordion(
                        title = stringResource(R.string.signing_vault_title),
                        subtitle = stringResource(R.string.signing_vault_subtitle),
                        icon = Icons.Default.Add,
                        expanded = expanded == SettingsSection.SIGNING_VAULT,
                        onClick = { toggle(SettingsSection.SIGNING_VAULT) },
                    ) {
                        // B10: deleting a key can break project bindings, so pass the reference
                        // counts down so the confirmation dialog can list them.
                        SigningVaultSettings(
                            state = state.signingVault,
                            actions = signingVaultActions,
                            boundProjectsByKeyId = state.projects
                                .flatMap { project -> project.signingKeyIds }
                                .groupingBy { it }
                                .eachCount(),
                        )
                    }
                }
            }

            if (signingCloudBackupActions != null) {
                item {
                    SettingsAccordion(
                        title = stringResource(R.string.signing_cloud_title),
                        subtitle = stringResource(R.string.signing_cloud_subtitle),
                        icon = Icons.Default.Cloud,
                        expanded = expanded == SettingsSection.CLOUD_BACKUP,
                        onClick = { toggle(SettingsSection.CLOUD_BACKUP) },
                    ) {
                        SigningCloudBackupSettings(
                            state = state.signingCloud,
                            actions = signingCloudBackupActions,
                            vaultKeyCount = state.signingVault.keys.size,
                        )
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.server_sync_title),
                    subtitle = stringResource(R.string.server_sync_subtitle),
                    icon = Icons.Default.Dns,
                    expanded = expanded == SettingsSection.SERVER_SYNC,
                    onClick = { toggle(SettingsSection.SERVER_SYNC) },
                ) {
                    ServerSyncSettings(
                        config = state.serverSyncConfig,
                        dukoiTokenConfigured = state.serverSyncDukoiTokenConfigured,
                        onSave = onSaveServerSyncConfig,
                        onClearToken = onClearServerSyncToken,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.grom_connect_title),
                    subtitle = stringResource(R.string.grom_connect_subtitle),
                    icon = Icons.Default.Dns,
                    expanded = expanded == SettingsSection.GROM,
                    onClick = { toggle(SettingsSection.GROM) },
                ) {
                    GromConnectSettings()
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.telegram_title),
                    subtitle = stringResource(R.string.telegram_subtitle),
                    icon = Icons.AutoMirrored.Filled.Chat,
                    expanded = expanded == SettingsSection.TELEGRAM,
                    onClick = { toggle(SettingsSection.TELEGRAM) },
                ) {
                    TelegramSettingsSection()
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.sidekick_title),
                    subtitle = stringResource(R.string.sidekick_subtitle),
                    icon = Icons.Default.AutoAwesome,
                    expanded = expanded == SettingsSection.SIDEKICK,
                    onClick = { toggle(SettingsSection.SIDEKICK) },
                ) {
                    SidekickSettings(
                        floatingButton = state.sidekickFloatingButton,
                        useCustomProvider = state.sidekickUseCustomProvider,
                        backgroundResearch = state.sidekickBackgroundResearch,
                        researchSources = state.sidekickResearchSources,
                        provider = state.sidekickProvider,
                        fallbackEnabled = state.sidekickFallbackEnabled,
                        fallbackModel = state.sidekickFallbackModel,
                        localModelEnabled = state.localModelEnabled,
                        localModelBaseUrl = state.localModelBaseUrl,
                        localModelName = state.localModelName,
                        workspaceToolsEnabled = state.workspaceToolsEnabled,
                        skillsEnabled = state.skillsEnabled,
                        skills = state.skills,
                        onSetFloatingButton = onSetSidekickFloatingButton,
                        onSetUseCustomProvider = onSetSidekickUseCustomProvider,
                        onSetBackgroundResearch = onSetSidekickBackgroundResearch,
                        onSetResearchSources = onSetSidekickResearchSources,
                        onSaveProvider = onSaveSidekickProvider,
                        onSetFallbackEnabled = onSetSidekickFallbackEnabled,
                        onSetFallbackModel = onSetSidekickFallbackModel,
                        onSetLocalModelEnabled = onSetLocalModelEnabled,
                        onSetLocalModelBaseUrl = onSetLocalModelBaseUrl,
                        onSetLocalModelName = onSetLocalModelName,
                        onSetWorkspaceToolsEnabled = onSetWorkspaceToolsEnabled,
                        onSetSkillsEnabled = onSetSkillsEnabled,
                        onSetSkillEnabled = onSetSkillEnabled,
                        onLaunch = { showSidekick = true },
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.eco_mode_title),
                    subtitle = if (state.ecoModeEnabled) {
                        stringResource(R.string.eco_mode_on)
                    } else {
                        stringResource(R.string.eco_mode_off)
                    },
                    icon = Icons.Default.Bolt,
                    expanded = expanded == SettingsSection.ECO_MODE,
                    onClick = { toggle(SettingsSection.ECO_MODE) },
                ) {
                    EcoModeSettings(
                        enabled = state.ecoModeEnabled,
                        onSetEnabled = onSetEcoMode,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.auto_prompt_title),
                    subtitle = if (state.autoPromptEnabled) {
                        stringResource(R.string.auto_prompt_on)
                    } else {
                        stringResource(R.string.auto_prompt_off)
                    },
                    icon = Icons.Default.AutoAwesome,
                    expanded = expanded == SettingsSection.AUTO_PROMPT,
                    onClick = { toggle(SettingsSection.AUTO_PROMPT) },
                ) {
                    AutoPromptSettings(
                        enabled = state.autoPromptEnabled,
                        onSetEnabled = onSetAutoPromptEnabled,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.autoprompt_library_title),
                    subtitle = if (state.autoPromptSystemEnabled) {
                        stringResource(R.string.autoprompt_master_on)
                    } else {
                        stringResource(R.string.autoprompt_master_off)
                    },
                    icon = Icons.Default.PlayArrow,
                    expanded = expanded == SettingsSection.AUTO_PROMPT_LIBRARY,
                    onClick = { toggle(SettingsSection.AUTO_PROMPT_LIBRARY) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.autoprompt_library_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    stringResource(R.string.autoprompt_count, state.autoPromptTasks.size),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = state.autoPromptSystemEnabled, onCheckedChange = onSetAutoPromptSystemEnabled)
                        }
                        Text(
                            stringResource(R.string.autoprompt_master_note),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenAutoPrompt) {
                            Icon(Icons.Default.PlayArrow, null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.autoprompt_open))
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.skills_plugins_title),
                    subtitle = stringResource(
                        R.string.skills_plugins_subtitle,
                    ),
                    icon = Icons.Default.Extension,
                    expanded = expanded == SettingsSection.SKILLS_PLUGINS,
                    onClick = { toggle(SettingsSection.SKILLS_PLUGINS) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "${state.installedSkills.size} skills · ${state.installedPlugins.size} plugins installed.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenSkillsPlugins) {
                            Icon(Icons.Default.Extension, null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.skills_plugins_open))
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = "Token & Cost Manager",
                    subtitle = if (state.tokenOptimizationConfig.enabled) {
                        "Optimization: ${state.tokenOptimizationConfig.level.label}"
                    } else {
                        "Tracking active · optimization off"
                    },
                    icon = Icons.Default.AutoAwesome,
                    expanded = expanded == SettingsSection.TOKEN_COST_MANAGER,
                    onClick = { toggle(SettingsSection.TOKEN_COST_MANAGER) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Track token usage and cost, set budgets and control automatic token optimization.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenTokenCostManager) {
                            Icon(Icons.Default.AutoAwesome, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Open Token & Cost Manager")
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = "Voice & Speech",
                    subtitle = if (state.voiceSettings.liveModeEnabled) {
                        "STT: ${state.voiceSettings.sttKind.name} · TTS: ${state.voiceSettings.ttsKind.name} · Live Mode on"
                    } else {
                        "STT: ${state.voiceSettings.sttKind.name} · TTS: ${state.voiceSettings.ttsKind.name}"
                    },
                    icon = Icons.Default.Mic,
                    expanded = expanded == SettingsSection.VOICE,
                    onClick = { toggle(SettingsSection.VOICE) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Speech-to-text, text-to-speech, read-aloud and hands-free Live Mode.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenVoiceSettings) {
                            Icon(Icons.Default.Mic, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Open voice settings")
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = "Device Control",
                    subtitle = "Shizuku / Root / Wireless ADB commands with READ·CONTROL·DESTRUCTIVE risk labels.",
                    icon = Icons.Default.Security,
                    expanded = expanded == SettingsSection.DEVICE_CONTROL,
                    onClick = { toggle(SettingsSection.DEVICE_CONTROL) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Run device commands with risk classification, confirmation and an audit trail.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenDeviceControl) {
                            Icon(Icons.Default.Security, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Open Device Control")
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = "Multi-Agent Dashboard",
                    subtitle = "Orchestrate agents, manage workspaces, LSP servers, hooks and testing.",
                    icon = Icons.Default.SmartToy,
                    expanded = expanded == SettingsSection.MULTI_AGENT,
                    onClick = { toggle(SettingsSection.MULTI_AGENT) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Plan and run a goal across Claude Code, DeepSeek Harness, Antigravity and Sidekick.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenMultiAgentDashboard) {
                            Icon(Icons.Default.SmartToy, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Open Multi-Agent Dashboard")
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = "Deep Research",
                    subtitle = "Multi-source web research with fallback, ranking and claim checks.",
                    icon = Icons.Default.Search,
                    expanded = expanded == SettingsSection.RESEARCH,
                    onClick = { toggle(SettingsSection.RESEARCH) },
                ) {
                    var query by remember { mutableStateOf("") }
                    var depth by remember { mutableStateOf(ResearchDepth.STANDARD) }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Research query") },
                            singleLine = true,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResearchDepth.entries.forEach { d ->
                                FilterChip(selected = depth == d, onClick = { depth = d }, label = { Text(d.label) })
                            }
                        }
                        Button(
                            onClick = { if (query.isNotBlank()) onRunDeepResearch(query, depth) },
                            enabled = query.isNotBlank() && !state.researchRunning,
                        ) {
                            if (state.researchRunning) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Search, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Run research")
                            }
                        }
                        state.researchReport?.let { report ->
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Text(
                                    report,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.model_rotation_title),
                    subtitle = if (state.agentRotationEnabled) {
                        stringResource(R.string.model_rotation_subtitle_on)
                    } else {
                        stringResource(R.string.model_rotation_subtitle_off)
                    },
                    icon = Icons.Default.Refresh,
                    expanded = expanded == SettingsSection.MODEL_ROTATION,
                    onClick = { toggle(SettingsSection.MODEL_ROTATION) },
                ) {
                    ModelRotationSettings(
                        enabled = state.agentRotationEnabled,
                        maxAttempts = state.agentRotationMaxAttempts,
                        agent = state.agentKind,
                        provider = state.provider,
                        onSetEnabled = onSetAgentRotationEnabled,
                        onSetMaxAttempts = onSetAgentRotationMaxAttempts,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.mcp_servers_title),
                    subtitle = stringResource(R.string.mcp_servers_subtitle),
                    icon = Icons.Default.Extension,
                    expanded = expanded == SettingsSection.MCP_SERVERS,
                    onClick = { toggle(SettingsSection.MCP_SERVERS) },
                ) {
                    McpServersSettings(
                        servers = state.mcpServers,
                        toolCatalog = state.mcpToolCatalog,
                        testingServerId = state.mcpTestingServerId,
                        onSave = onSaveMcpServer,
                        onDelete = onDeleteMcpServer,
                        onSetEnabled = onSetMcpServerEnabled,
                        onTest = onTestMcpServer,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.rag_title),
                    subtitle = if (state.ragEnabled) {
                        stringResource(R.string.rag_subtitle_on, state.ragDocuments.size)
                    } else {
                        stringResource(R.string.rag_subtitle)
                    },
                    icon = Icons.Default.Description,
                    expanded = expanded == SettingsSection.RAG,
                    onClick = { toggle(SettingsSection.RAG) },
                ) {
                    RagSettings(
                        enabled = state.ragEnabled,
                        documents = state.ragDocuments,
                        onSetEnabled = onSetRagEnabled,
                        onSaveDocument = onSaveRagDocument,
                        onDeleteDocument = onDeleteRagDocument,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.ssh_title),
                    subtitle = stringResource(R.string.ssh_subtitle),
                    icon = Icons.Default.Terminal,
                    expanded = expanded == SettingsSection.SSH,
                    onClick = { toggle(SettingsSection.SSH) },
                ) {
                    SshSettings(
                        profiles = state.sshProfiles,
                        testingProfileId = state.sshTestingProfileId,
                        runningTunnelIds = state.sshRunningTunnelIds,
                        activeShellProfileId = state.sshShellProfileId,
                        pendingTofu = state.sshPendingTofu,
                        commandResult = state.sshCommandResult,
                        onSave = onSaveSshProfile,
                        onDelete = onDeleteSshProfile,
                        onTest = onTestSshProfile,
                        onToggleTunnel = onSetSshTunnel,
                        onDisconnect = onDisconnectSshProfile,
                        onConfirmTofu = onConfirmSshTofu,
                        onDismissTofu = onDismissSshTofu,
                        onResetFingerprint = onResetSshFingerprint,
                        onRunCommand = onRunSshCommand,
                        onDismissCommandResult = onDismissSshCommandResult,
                        onOpenTerminal = onOpenSshTerminal,
                        onOpenVpsDashboard = onOpenVpsDashboard,
                        onClearHistory = onClearDevToolsSshLog,
                    )
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.share_invite_title),
                    subtitle = stringResource(R.string.share_invite_subtitle),
                    icon = Icons.Default.Share,
                    expanded = expanded == SettingsSection.SHARE_INVITE,
                    onClick = { toggle(SettingsSection.SHARE_INVITE) },
                ) {
                    ShareInviteSettings(
                        inviteCode = state.inviteCode,
                        redeemedInviteCode = state.redeemedInviteCode,
                        inviteShareCount = state.inviteShareCount,
                        inviteRedeemMessage = state.inviteRedeemMessage,
                        onRecordShare = onRecordInviteShare,
                        onRedeemInvite = onRedeemInvite,
                        onClearRedeemMessage = onClearInviteRedeemMessage,
                    )
                }
            }

            item {
                val currentLang = AppLanguage.fromCode(state.languageCode)
                val langSubtitle = if (currentLang == AppLanguage.SYSTEM) {
                    stringResource(R.string.language_system_default)
                } else {
                    "${currentLang.displayName} (${currentLang.nativeName})"
                }
                SettingsAccordion(
                    title = stringResource(R.string.settings_language),
                    subtitle = langSubtitle,
                    icon = Icons.Default.Language,
                    expanded = expanded == SettingsSection.LANGUAGE,
                    onClick = { toggle(SettingsSection.LANGUAGE) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AppLanguage.entries.forEachIndexed { index, lang ->
                            val isSelected = (state.languageCode == lang.code) ||
                                (state.languageCode.isBlank() && lang == AppLanguage.SYSTEM)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSetLanguage(lang.code) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (lang == AppLanguage.SYSTEM) {
                                            stringResource(R.string.language_system_default)
                                        } else {
                                            lang.nativeName
                                        },
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 14.sp,
                                    )
                                    if (lang != AppLanguage.SYSTEM) {
                                        Text(
                                            text = lang.displayName,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                SelectionDot(isSelected)
                            }
                            if (index != AppLanguage.entries.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            }
                        }
                    }
                }
            }

            item {
                val installedCount = state.installedDevStacks.count { it != DevStack.WEB }
                SettingsAccordion(
                    title = stringResource(R.string.settings_tools),
                    subtitle = stringResource(R.string.tools_subtitle, installedCount),
                    icon = Icons.Default.Code,
                    expanded = expanded == SettingsSection.TOOLS,
                    onClick = { toggle(SettingsSection.TOOLS) },
                ) {
                    Text(stringResource(R.string.st_tools_included_note), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    DevStack.entries.forEachIndexed { index, stack ->
                        val installed = stack in state.installedDevStacks
                        val installing = state.devStackInstalling == stack
                        val removing = installing && state.devStackRemoving
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stack.localizedLabel(), fontWeight = FontWeight.SemiBold)
                                Text(
                                    when {
                                        installed && stack == DevStack.DENO && state.denoEnabled ->
                                            "${state.denoVersion.orEmpty()} · ${stringResource(R.string.tools_enabled)}"
                                        installed && stack == DevStack.DENO ->
                                            "${state.denoVersion.orEmpty()} · ${stringResource(R.string.tools_disabled)}"
                                        else -> stack.localizedInstallsSummary()
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            when {
                                removing -> Text(stringResource(R.string.tools_removing), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                installing -> Text("${(state.devStackProgress * 100).toInt()}%", color = PocketOrange, fontWeight = FontWeight.Bold)
                                installed && stack == DevStack.WEB -> Text(stringResource(R.string.tools_included), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                installed && stack == DevStack.DENO -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (state.denoEnabled) {
                                        TextButton(onClick = onDisableDeno, enabled = state.devStackInstalling == null) {
                                            Text(stringResource(R.string.action_disable))
                                        }
                                    } else {
                                        OutlinedButton(onClick = onEnableDeno, enabled = state.devStackInstalling == null) {
                                            Text(stringResource(R.string.action_enable))
                                        }
                                    }
                                    TextButton(
                                        onClick = { stackPendingRemoval = stack },
                                        enabled = state.devStackInstalling == null,
                                    ) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
                                    TextButton(
                                        onClick = { denoCachePendingClear = true },
                                        enabled = state.devStackInstalling == null,
                                    ) { Text(stringResource(R.string.deno_clear_cache), fontSize = 12.sp) }
                                }
                                installed -> TextButton(
                                    onClick = { stackPendingRemoval = stack },
                                    enabled = state.devStackInstalling == null,
                                ) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
                                else -> OutlinedButton(onClick = { onInstallDevStack(stack) }, enabled = state.devStackInstalling == null) { Text(stringResource(R.string.action_add)) }
                            }
                        }
                        if (installing) {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { state.devStackProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(7.dp),
                                color = PocketOrange,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                            Spacer(Modifier.height(9.dp))
                            state.devStackBytes?.let { (downloaded, total) ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                ) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                stringResource(R.string.st_transfer_progress, formatTransferMb(downloaded), formatTransferMb(total)),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                            state.devStackBytesPerSecond?.takeIf { it > 0L }?.let { speed ->
                                                Text(
                                                    stringResource(R.string.st_transfer_speed_eta, formatTransferSpeed(speed), formatTransferEta(downloaded, total, speed)),
                                                    fontSize = 11.sp,
                                                    color = PocketOrange,
                                                    fontFamily = FontFamily.Monospace,
                                                )
                                            }
                                        }
                                        Text(
                                            state.devStackMessage ?: stringResource(R.string.st_downloading),
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            } ?: Text(
                                state.devStackMessage ?: stringResource(R.string.st_processing),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (index != DevStack.entries.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }

            item {
                SettingsAccordion(
                    title = stringResource(R.string.settings_runtime),
                    subtitle = "Ubuntu 20.04 PRoot · ARM64",
                    icon = Icons.Default.Terminal,
                    expanded = expanded == SettingsSection.RUNTIME,
                    onClick = { toggle(SettingsSection.RUNTIME) },
                ) {
                    RuntimeInfoRow(stringResource(R.string.runtime_architecture), "ARM64 (aarch64)")
                    RuntimeInfoRow(stringResource(R.string.runtime_environment), "Ubuntu 20.04 PRoot")
                    RuntimeInfoRow(
                        stringResource(R.string.runtime_active_agent),
                        state.agentKind.localizedTitle() + if (state.installedAgentVersions.containsKey(state.agentKind)) "" else " · " + stringResource(R.string.st_not_installed),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Text(
                        stringResource(R.string.runtime_installed_agents),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.installedAgentVersions.isEmpty()) {
                        RuntimeInfoRow(stringResource(R.string.st_status), stringResource(R.string.st_no_verified_agent))
                    } else {
                        AgentKind.entries.forEach { agent ->
                            state.installedAgentVersions[agent]?.let { version ->
                                RuntimeInfoRow(agent.localizedTitle(), "v$version")
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { onClearTerminal(); terminalCleared = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.DeleteSweep, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(if (terminalCleared) stringResource(R.string.runtime_history_cleared) else stringResource(R.string.runtime_clear_history))
                    }
                    OutlinedButton(
                        onClick = { showReliabilityHelp = !showReliabilityHelp },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.runtime_advanced_reliability))
                    }
                    AnimatedVisibility(showReliabilityHelp) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.st_reliability_help),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                        .onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.st_open_developer_options)) }
                        }
                    }
                }
            }

            if (BuildConfig.DEBUG) {
                item {
                    DebugUpdateChannelSection(
                        initialUrl = initialDebugUpdateManifestUrl,
                        onSave = onSetDebugUpdateManifestUrl,
                        onClear = onClearDebugUpdateManifestUrl,
                    )
                }
            }

            item {
                Surface(
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Settings, null, Modifier.size(20.dp), tint = PocketOrange)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Mobile Harness Code", fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.settings_app_desc), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("v${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_POLICY_URL)),
                                )
                            }
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.PrivacyTip,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_privacy), fontWeight = FontWeight.Medium)
                        Text(
                            stringResource(R.string.settings_privacy_desc),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = stringResource(R.string.settings_privacy),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun DeveloperDiagnosticsContent(
    state: AppUiState,
    onRefresh: () -> Unit,
    onStopInactiveProcesses: () -> Unit,
    onClearRuntimeCache: () -> Unit,
) {
    val diagnostics = state.diagnostics
    val busy = state.isRunning || state.projectTerminalRunning || state.androidBuildRunning
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onRefresh, enabled = !diagnostics.loading) {
            if (diagnostics.loading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.Refresh, null, Modifier.size(17.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.diagnostics_refresh))
        }
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_memory)) {
        RuntimeInfoRow(stringResource(R.string.diagnostics_app_memory), formatDiagnosticBytes(diagnostics.appPssBytes))
        RuntimeInfoRow(
            stringResource(R.string.diagnostics_java_heap),
            "${formatDiagnosticBytes(diagnostics.javaHeapBytes)} / ${formatDiagnosticBytes(diagnostics.javaHeapMaxBytes)}",
        )
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_processes)) {
        Text(
            if (diagnostics.activeProcesses.isEmpty()) stringResource(R.string.diagnostics_no_processes)
            else diagnostics.activeProcesses.joinToString(" · "),
            fontSize = 13.sp,
            color = if (diagnostics.activeProcesses.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onStopInactiveProcesses, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.diagnostics_stop_inactive))
        }
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_buffers)) {
        RuntimeInfoRow(stringResource(R.string.diagnostics_messages), diagnostics.messageCount.toString())
        RuntimeInfoRow(stringResource(R.string.diagnostics_live_activity), diagnostics.liveActivityCount.toString())
        RuntimeInfoRow(stringResource(R.string.diagnostics_terminal_buffer), formatDiagnosticBytes(diagnostics.terminalBufferBytes))
        RuntimeInfoRow(stringResource(R.string.diagnostics_build_log), formatDiagnosticBytes(diagnostics.buildLogBytes))
        RuntimeInfoRow(stringResource(R.string.diagnostics_logcat_lines), diagnostics.logcatLines.toString())
        RuntimeInfoRow(stringResource(R.string.diagnostics_file_entries), diagnostics.fileEntries.toString())
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_runtime_cache)) {
        RuntimeInfoRow(stringResource(R.string.diagnostics_cached_output), formatDiagnosticBytes(diagnostics.runtimeCacheBytes))
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onClearRuntimeCache,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.DeleteSweep, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.diagnostics_clear_cache))
        }
        if (busy) {
            Text(
                stringResource(R.string.diagnostics_cache_disabled),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    DiagnosticsCard(stringResource(R.string.diagnostics_recent_exit)) {
        Text(
            diagnostics.recentExit ?: stringResource(R.string.diagnostics_no_recent_exit),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DiagnosticsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

private fun formatDiagnosticBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024L -> "%.1f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}

private fun formatTransferMb(bytes: Long): String = "%.1f MB".format(bytes.coerceAtLeast(0L) / 1_048_576.0)

private fun formatTransferSpeed(bytesPerSecond: Long): String = when {
    bytesPerSecond >= 1_048_576L -> "%.1f MB/s".format(bytesPerSecond / 1_048_576.0)
    else -> "%.0f KB/s".format(bytesPerSecond / 1_024.0)
}

private fun formatTransferEta(downloaded: Long, total: Long, bytesPerSecond: Long): String {
    val seconds = ((total - downloaded).coerceAtLeast(0L) / bytesPerSecond.coerceAtLeast(1L)).coerceAtLeast(1L)
    return if (seconds >= 60L) "${seconds / 60}m ${seconds % 60}s" else "${seconds}s"
}

@Composable
private fun SettingsAccordion(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onClick: () -> Unit,
    showDot: Boolean = false,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(shape = RoundedCornerShape(11.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        if (showDot) {
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                        }
                    }
                    Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if (expanded) stringResource(R.string.st_collapse) else stringResource(R.string.st_expand),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(expanded) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
                }
            }
        }
    }
}

@Composable
private fun GradleMemorySettings(
    state: AppUiState,
    onSetAuto: (Boolean) -> Unit,
    onSaveOverride: (Int, Int) -> Unit,
) {
    var heapText by rememberSaveable { mutableStateOf("") }
    var metaspaceText by rememberSaveable { mutableStateOf("") }
    val effective = "-Xmx${state.gradleEffectiveHeapMb}m -XX:MaxMetaspaceSize=${state.gradleEffectiveMetaspaceMb}m"

    fun seedManualFields() {
        val heap = state.gradleMaxHeapMb.takeIf { it > 0 } ?: state.gradleEffectiveHeapMb
        val meta = state.gradleMaxMetaspaceMb.takeIf { it > 0 } ?: state.gradleEffectiveMetaspaceMb
        if (heapText.isBlank()) heapText = heap.toString()
        if (metaspaceText.isBlank()) metaspaceText = meta.toString()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onSetAuto(true) },
                modifier = Modifier.weight(1f),
                border = if (state.gradleMemoryAuto) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
            ) { Text(stringResource(R.string.gradle_memory_auto_label), maxLines = 1) }
            OutlinedButton(
                onClick = {
                    seedManualFields()
                    onSetAuto(false)
                },
                modifier = Modifier.weight(1f),
                border = if (!state.gradleMemoryAuto) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
            ) { Text(stringResource(R.string.gradle_memory_manual_label), maxLines = 1) }
        }

        if (state.gradleMemoryAuto) {
            Text(
                stringResource(R.string.gradle_memory_auto_desc, state.gradleDeviceRamMb),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            OutlinedTextField(
                value = heapText,
                onValueChange = { heapText = it.filter(Char::isDigit).take(4) },
                label = { Text(stringResource(R.string.gradle_memory_heap_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = metaspaceText,
                onValueChange = { metaspaceText = it.filter(Char::isDigit).take(4) },
                label = { Text(stringResource(R.string.gradle_memory_metaspace_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    val heap = heapText.toIntOrNull()
                    val metaspace = metaspaceText.toIntOrNull()
                    if (heap != null && metaspace != null) onSaveOverride(heap, metaspace)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.gradle_memory_save_override)) }
        }

        Text(
            stringResource(R.string.gradle_memory_effective, effective),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AntigravityConnectionSettings(
    state: AppUiState,
    code: String,
    onCode: (String) -> Unit,
    onStartLogin: () -> Unit,
    onSubmitCode: () -> Unit,
    onLogout: () -> Unit,
    onRefreshModels: () -> Unit,
    onSetModel: (String) -> Unit,
    onSetEffort: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val auth = state.antigravityAuth
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.st_official_antigravity_cli), fontWeight = FontWeight.SemiBold)
            Text(
                auth.message ?: if (auth.status == AntigravityAuthStatus.SIGNED_IN) {
                    auth.accountEmail?.let { stringResource(R.string.st_connected_as, it) } ?: stringResource(R.string.st_google_account_connected)
                } else stringResource(R.string.st_sign_in_google_flow),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (auth.status) {
                AntigravityAuthStatus.SIGNED_IN -> OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.st_log_out_antigravity))
                }
                AntigravityAuthStatus.STARTING, AntigravityAuthStatus.COMPLETING -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                AntigravityAuthStatus.AWAITING_CODE -> {
                    auth.authorizationUrl?.let { url ->
                        OutlinedButton(
                            onClick = { clipboard.setText(AnnotatedString(url)) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.st_copy_google_signin_url)) }
                    }
                    OutlinedTextField(
                        value = code,
                        onValueChange = onCode,
                        label = { Text(stringResource(R.string.st_one_time_auth_code)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = onSubmitCode, enabled = code.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.st_complete_signin))
                    }
                }
                AntigravityAuthStatus.SIGNED_OUT, AntigravityAuthStatus.ERROR -> Button(
                    onClick = onStartLogin,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (auth.status == AntigravityAuthStatus.ERROR) stringResource(R.string.st_reconnect_google) else stringResource(R.string.agent_google_signin)) }
            }
        }
    }

    if (auth.status == AntigravityAuthStatus.SIGNED_IN) {
        Text(stringResource(R.string.st_model), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = state.antigravityModel,
            onValueChange = onSetModel,
            label = { Text(stringResource(R.string.st_antigravity_model_id)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = onRefreshModels,
            enabled = !state.antigravityModelsLoading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.antigravityModelsLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.provider_refresh_models))
        }
        state.antigravityModels.forEach { model ->
            Row(
                Modifier.fillMaxWidth().clickable { onSetModel(model) }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(model, Modifier.weight(1f), fontSize = 12.sp)
                SelectionDot(state.antigravityModel == model)
            }
        }
        Text(stringResource(R.string.st_reasoning_effort), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("low", "medium", "high").forEach { effort ->
                OutlinedButton(onClick = { onSetEffort(effort) }, modifier = Modifier.weight(1f)) {
                    Text(
                        when (effort) {
                            "low" -> stringResource(R.string.st_effort_low)
                            "medium" -> stringResource(R.string.st_effort_medium)
                            "high" -> stringResource(R.string.st_effort_high)
                            else -> effort
                        },
                    )
                }
            }
        }
    }

    Surface(color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f), shape = RoundedCornerShape(12.dp)) {
        Text(
            stringResource(R.string.st_antigravity_approval_warning),
            Modifier.fillMaxWidth().padding(12.dp),
            color = MaterialTheme.colorScheme.onErrorContainer,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun ConnectionSettings(
    state: AppUiState,
    selectedKind: ProviderKind,
    baseUrl: String,
    model: String,
    dshApi: String,
    apiKey: String,
    models: List<DiscoveredModel>,
    isDiscovering: Boolean,
    isValidating: Boolean,
    status: String?,
    statusOk: Boolean,
    savedKeys: List<ApiKeyInfo>,
    newKeyName: String,
    newApiKey: String,
    newKeyVisible: Boolean,
    onPing: () -> Unit,
    onProvider: (ProviderKind) -> Unit,
    onBaseUrl: (String) -> Unit,
    onModel: (String) -> Unit,
    onDshApi: (String) -> Unit,
    onNewKeyName: (String) -> Unit,
    onNewApiKey: (String) -> Unit,
    onToggleNewKey: () -> Unit,
    onAddKey: () -> Unit,
    onActivateKey: (String) -> Unit,
    onRemoveKey: (String) -> Unit,
    onModels: () -> Unit,
    onValidate: () -> Unit,
) {
    val visibleKinds = remember(state.agentKind) { providersForAgent(state.agentKind) }
    var providerExpanded by rememberSaveable { mutableStateOf(false) }
    var addKeyExpanded by rememberSaveable(savedKeys.isEmpty()) { mutableStateOf(savedKeys.isEmpty()) }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(
                when (state.apiPingStatus) {
                    ApiPingStatus.OK -> Color(0xFF58C9A3)
                    ApiPingStatus.FAILED -> MaterialTheme.colorScheme.error
                    ApiPingStatus.PINGING -> PocketOrange
                    ApiPingStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
                }, CircleShape,
            ))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.provider_active_connection), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(state.provider.model.ifBlank { stringResource(R.string.st_not_configured) }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.activeApiKeyName?.let { name ->
                    Text(stringResource(R.string.st_key_label, name), fontSize = 11.sp, color = PocketOrange, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                state.apiPingMessage?.let {
                    Text(it, fontSize = 11.sp, color = if (state.apiPingStatus == ApiPingStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            OutlinedButton(onClick = onPing, enabled = state.apiPingStatus != ApiPingStatus.PINGING, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                Text(if (state.apiPingStatus == ApiPingStatus.PINGING) stringResource(R.string.provider_testing) else stringResource(R.string.action_test))
            }
        }
    }

    Text(stringResource(R.string.provider_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { providerExpanded = !providerExpanded },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, if (providerExpanded) PocketOrange else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(selectedKind.localizedTitle(), fontWeight = FontWeight.SemiBold)
                Text(selectedKind.localizedSubtitle(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(if (providerExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, stringResource(R.string.st_choose_provider))
        }
    }
    AnimatedVisibility(providerExpanded) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)) {
            Column {
                visibleKinds.forEachIndexed { index, kind ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onProvider(kind)
                        providerExpanded = false
                    }.padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(kind.localizedTitle(), fontWeight = FontWeight.Medium)
                        Text(kind.localizedSubtitle(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    SelectionDot(selectedKind == kind)
                }
                if (index != visibleKinds.lastIndex) HorizontalDivider(Modifier.padding(start = 13.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            }
            }
        }
    }

    if (selectedKind.fixedBaseUrl) {
        Text(
            selectedKind.defaultBaseUrl,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        OutlinedTextField(baseUrl, onBaseUrl, label = { Text(stringResource(R.string.provider_base_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    if (state.agentKind == AgentKind.DEEPSEEK_HARNESS && selectedKind in DSH_PROTOCOL_PROVIDERS) {
        Text(stringResource(R.string.provider_gateway_protocol), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)) {
            Column {
                listOf("anthropic-messages", "openai-completions", "openai-responses").forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onDshApi(option) }.padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(option, Modifier.weight(1f), fontSize = 13.sp)
                        SelectionDot(dshApi == option)
                    }
                }
            }
        }
    }
    Text(stringResource(R.string.st_model), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(model, onModel, label = { Text(stringResource(R.string.provider_model_id)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val presets = remember(selectedKind) { ModelPresets.forKind(selectedKind) }
    if (presets.isNotEmpty()) {
        Text(stringResource(R.string.model_presets_title), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { preset ->
                val selected = model == preset.id
                OutlinedButton(
                    onClick = { onModel(preset.id) },
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        preset.label,
                        maxLines = 1,
                        fontSize = 12.sp,
                        color = if (selected) PocketOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
    OutlinedButton(onClick = onModels, enabled = baseUrl.isNotBlank() && apiKey.isNotBlank() && !isDiscovering, modifier = Modifier.fillMaxWidth().height(50.dp)) {
        if (isDiscovering) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else Icon(if (models.isEmpty()) Icons.Default.Search else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(if (models.isEmpty()) stringResource(R.string.provider_find_models) else stringResource(R.string.provider_available_models_count, models.size))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.provider_api_keys), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.st_saved_keys_failover, savedKeys.size), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = { addKeyExpanded = !addKeyExpanded }) {
            Text(if (addKeyExpanded) stringResource(R.string.action_cancel) else stringResource(R.string.provider_add_key))
        }
    }
    if (savedKeys.isNotEmpty()) {
        Text(stringResource(R.string.st_saved_api_keys), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)) {
            Column {
                savedKeys.forEachIndexed { index, key ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onActivateKey(key.id) }.padding(start = 13.dp, top = 9.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(key.name, fontWeight = FontWeight.Medium)
                            Text(
                                if (key.isActive) stringResource(R.string.st_active_now_switch) else stringResource(R.string.st_tap_to_make_active),
                                fontSize = 11.sp,
                                color = if (key.isActive) PocketOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        SelectionDot(key.isActive)
                        IconButton(onClick = { onRemoveKey(key.id) }) {
                            Icon(Icons.Default.DeleteSweep, stringResource(R.string.st_remove_named, key.name), Modifier.size(18.dp))
                        }
                    }
                    if (index != savedKeys.lastIndex) HorizontalDivider(Modifier.padding(start = 13.dp))
                }
            }
        }
    }
    AnimatedVisibility(addKeyExpanded) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                newKeyName,
                onNewKeyName,
                label = { Text(stringResource(R.string.provider_key_name)) },
                placeholder = { Text(stringResource(R.string.st_key_name_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                newApiKey,
                onNewApiKey,
                label = { Text(stringResource(R.string.provider_api_key)) },
                singleLine = true,
                visualTransformation = if (newKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = onToggleNewKey) {
                        Icon(if (newKeyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility, stringResource(R.string.st_show_hide_new_key))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    onAddKey()
                    addKeyExpanded = false
                },
                enabled = newKeyName.isNotBlank() && newApiKey.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Text(stringResource(R.string.st_save_api_key))
            }
        }
    }
    if (status != null) {
        Text(status, fontSize = 12.sp, color = if (statusOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    }
    Button(
        onClick = onValidate,
        enabled = baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank() && !isDiscovering && !isValidating,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        if (isValidating) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(if (isValidating) stringResource(R.string.st_checking_connection_plain) else stringResource(R.string.st_test_connection_and_save))
    }
}

@Composable
private fun SelectionDot(selected: Boolean) {
    Box(
        Modifier.size(20.dp).border(if (selected) 2.dp else 1.dp, if (selected) PocketOrange else MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(9.dp).background(PocketOrange, CircleShape))
    }
}

@Composable
private fun ModernThemeChoice(title: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) PocketOrange.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) PocketOrange else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(vertical = 13.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, title, Modifier.size(20.dp), tint = if (selected) PocketOrange else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(5.dp))
            Text(title, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

@Composable
private fun RuntimeInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Text(value, fontWeight = FontWeight.Medium, fontSize = 13.sp)
    }
}

@Composable
private fun DebugUpdateChannelSection(
    initialUrl: String,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    val isOverridden = initialUrl.isNotBlank()
    SettingsAccordion(
        title = stringResource(R.string.st_update_channel),
        subtitle = if (isOverridden) stringResource(R.string.st_update_channel_overridden) else stringResource(R.string.st_update_channel_default),
        icon = Icons.Default.Tune,
        expanded = expanded,
        onClick = { expanded = !expanded },
    ) {
        Text(
            stringResource(R.string.st_update_channel_help),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text(stringResource(R.string.st_manifest_url)) },
            placeholder = { Text("https://your-tunnel.example/mobile-harness-update.json") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { onSave(url) },
                enabled = url.startsWith("https://"),
                modifier = Modifier.weight(1f),
            ) {
                Text(if (isOverridden) stringResource(R.string.st_replace) else stringResource(R.string.st_use_and_check))
            }
            OutlinedButton(
                onClick = onClear,
                enabled = isOverridden,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.st_reset))
            }
        }
        if (isOverridden) {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.st_current_url, initialUrl),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
