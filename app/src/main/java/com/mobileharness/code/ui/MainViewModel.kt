package com.mobileharness.code.ui

import android.app.Application
import android.app.ActivityManager
import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.SystemClock
import android.os.Build
import android.os.StatFs
import android.os.Debug
import android.system.Os
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mobileharness.code.BuildConfig
import com.mobileharness.code.R
import com.mobileharness.code.data.ApiKeyVault
import com.mobileharness.code.data.ApiKeyInfo
import com.mobileharness.code.data.AccountManager
import com.mobileharness.code.data.AppPreferences
import com.mobileharness.code.data.AiCatalogRefreshResult
import com.mobileharness.code.data.AiCatalogStore
import com.mobileharness.code.data.AiToolTarget
import com.mobileharness.code.data.ModelDiscoveryStore
import com.mobileharness.code.data.ProviderConfigStore
import com.mobileharness.code.data.SavedProviderConfig
import com.mobileharness.code.devtools.CpuUsageReader
import com.mobileharness.code.devtools.CrashGuard
import com.mobileharness.code.devtools.CrashLogStore
import com.mobileharness.code.devtools.DebugLog
import com.mobileharness.code.devtools.DeviceInfo
import com.mobileharness.code.model.ActivityItem
import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.ChangeItem
import com.mobileharness.code.model.ChatMessage
import com.mobileharness.code.model.ChatAttachment
import com.mobileharness.code.model.DevStack
import com.mobileharness.code.model.DeepSeekProvider
import com.mobileharness.code.model.Project
import com.mobileharness.code.model.ProjectKind
import com.mobileharness.code.model.ProjectType
import com.mobileharness.code.model.AndroidTemplate
import com.mobileharness.code.model.ProjectChat
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.model.agentAcceptsCustomHeaders
import com.mobileharness.code.model.parseCustomHeaderLines
import com.mobileharness.code.model.RecoveryDecision
import com.mobileharness.code.model.RecoveryFailureInfo
import com.mobileharness.code.model.RuntimeEvent
import com.mobileharness.code.model.RuntimeRecoveryContext
import com.mobileharness.code.model.ToolRequest
import com.mobileharness.code.model.WorkspaceEntry
import com.mobileharness.code.model.AiProviderCatalog
import com.mobileharness.code.model.projectSlug
import com.mobileharness.code.model.generateQuickChatIdentity
import com.mobileharness.code.model.providerProtocolForAgent
import com.mobileharness.code.mcp.McpClient
import com.mobileharness.code.mcp.McpListResult
import com.mobileharness.code.mcp.McpServerConfig
import com.mobileharness.code.mcp.McpTool
import com.mobileharness.code.mcp.McpToolLog
import com.mobileharness.code.mcp.McpToolLogEntry
import com.mobileharness.code.mcp.McpToolRegistry
import com.mobileharness.code.mcp.McpToolStage
import com.mobileharness.code.network.ssh.SshController
import com.mobileharness.code.network.ssh.SshControlKey
import com.mobileharness.code.network.ssh.SshExecResult
import com.mobileharness.code.network.ssh.SshLog
import com.mobileharness.code.network.ssh.SshLogEntry
import com.mobileharness.code.network.ssh.SshProfile
import com.mobileharness.code.network.ssh.SshSecretStore
import com.mobileharness.code.network.ssh.SshShellSession
import com.mobileharness.code.network.ssh.SshStage
import com.mobileharness.code.network.ssh.sshSecretStore
import com.mobileharness.code.permission.PermissionController
import com.mobileharness.code.permission.PermissionScope
import com.mobileharness.code.vps.RemoteAuthorization
import com.mobileharness.code.vps.RemoteCommandRunner
import com.mobileharness.code.vps.RemoteExecResult
import com.mobileharness.code.vps.RemotePlan
import com.mobileharness.code.vps.RemotePlanExecutor
import com.mobileharness.code.vps.RemotePlanStep
import com.mobileharness.code.vps.RemotePlanStore
import com.mobileharness.code.vps.RemotePermission
import com.mobileharness.code.vps.RemoteTools
import com.mobileharness.code.vps.RemoteToolResult
import com.mobileharness.code.vps.ServerRunnerScript
import com.mobileharness.code.vps.VpsConnectionStatus
import com.mobileharness.code.vps.VpsInventory
import com.mobileharness.code.vps.VpsInventoryCommands
import com.mobileharness.code.vps.VpsRecord
import com.mobileharness.code.vps.VpsStore
import com.mobileharness.code.sidekick.RagDocument
import com.mobileharness.code.sidekick.SidekickEngine
import com.mobileharness.code.automation.AutoPromptHistoryStore
import com.mobileharness.code.automation.AutoPromptPolicy
import com.mobileharness.code.automation.PromptRun
import com.mobileharness.code.automation.PromptRunStatus
import com.mobileharness.code.automation.Recurrence
import com.mobileharness.code.automation.RunMode
import com.mobileharness.code.automation.ScheduledTask
import com.mobileharness.code.automation.SchedulerStore
import com.mobileharness.code.token.BudgetConfig
import com.mobileharness.code.token.ContextLimitLearner
import com.mobileharness.code.token.ContextWindowCatalog
import com.mobileharness.code.token.ModelPricing
import com.mobileharness.code.token.OptimizationConfig
import com.mobileharness.code.token.Reliability
import com.mobileharness.code.token.TokenUsageEntry
import com.mobileharness.code.token.TokenUsageStore
import com.mobileharness.code.token.SpendSnapshot
import com.mobileharness.code.token.TokenCalculator
import com.mobileharness.code.token.TokenOptimizationService
import com.mobileharness.code.token.TokenOptimizationServiceConfig
import com.mobileharness.code.token.TokenSavings
import com.mobileharness.code.token.SavingsLedger
import com.mobileharness.code.voice.VoiceProviderKind
import com.mobileharness.code.voice.VoiceSettings
import com.mobileharness.code.skills.Skill
import com.mobileharness.code.skills.InstalledSkill
import com.mobileharness.code.skills.AdvancedSkillStore
import com.mobileharness.code.plugins.Plugin
import com.mobileharness.code.plugins.PluginCodec
import com.mobileharness.code.plugins.PluginRegistry
import com.mobileharness.code.share.InviteCode
import com.mobileharness.code.device.PrivilegeController
import com.mobileharness.code.device.PrivilegeEventLog
import com.mobileharness.code.device.PrivilegeOutcome
import com.mobileharness.code.device.PrivilegeRequest
import com.mobileharness.code.device.PrivilegeRoute
import com.mobileharness.code.device.DeviceCommandCatalog
import com.mobileharness.code.device.DeviceCommandRisk
import com.mobileharness.code.device.DeviceControlSecurity
import com.mobileharness.code.device.DeviceAuditLog
import com.mobileharness.code.device.DeviceAuditEntry
import com.mobileharness.code.device.DeviceApprovalState
import com.mobileharness.code.device.DeviceCommandOutcome
import com.mobileharness.code.research.DeepResearchEngine
import com.mobileharness.code.research.ResearchDepth
import com.mobileharness.code.research.ResearchRegistryFactory
import com.mobileharness.code.research.ResearchProviderRegistry
import com.mobileharness.code.research.ResearchSource
import com.mobileharness.code.research.ResearchPolicy
import com.mobileharness.code.terminal.TerminalCell
import com.mobileharness.code.network.ConnectionValidation
import com.mobileharness.code.network.ModelDiscoveryResult
import com.mobileharness.code.network.ProviderApiClient
import com.mobileharness.code.network.RouteLog
import com.mobileharness.code.network.GitHubRepository
import com.mobileharness.code.network.GitHubRepositoryParser
import com.mobileharness.code.network.GitAuthEnvironment
import com.mobileharness.code.network.GitProviderAuthStatus
import com.mobileharness.code.network.GitProviderConfig
import com.mobileharness.code.network.GitProviderId
import com.mobileharness.code.network.GitProviderManager
import com.mobileharness.code.network.GitProviderRepo
import com.mobileharness.code.network.isRotatableProviderFailure
import com.mobileharness.code.network.classifyFailureKindFromReason
import com.mobileharness.code.data.ApiKeyRotator
import com.mobileharness.code.data.KeyRotationDecision
import com.mobileharness.code.network.ServerSyncConfig
import com.mobileharness.code.network.ServerSyncMode
import com.mobileharness.code.runtime.ClaudeRuntimeBridge
import com.mobileharness.code.runtime.DshRuntimeBridge
import com.mobileharness.code.runtime.GooseRuntimeBridge
import com.mobileharness.code.runtime.DSH_CONTINUATION_INSTRUCTION
import com.mobileharness.code.runtime.RecoveryAction
import com.mobileharness.code.runtime.RuntimeRecoveryPolicy
import com.mobileharness.code.runtime.canAutoRestartWithoutTools
import com.mobileharness.code.runtime.DeviceLoadGuard
import com.mobileharness.code.runtime.DeviceLoadVerdict
import com.mobileharness.code.runtime.RuntimeAdmission
import com.mobileharness.code.runtime.AgentRegistry
import com.mobileharness.code.runtime.AgentUpdateInfo
import com.mobileharness.code.runtime.AntigravityAuthController
import com.mobileharness.code.runtime.AntigravityAuthState
import com.mobileharness.code.runtime.AntigravityAuthStatus
import com.mobileharness.code.runtime.AntigravityRuntimeBridge
import com.mobileharness.code.runtime.ANTIGRAVITY_SIGN_IN_MESSAGE
import com.mobileharness.code.runtime.NativeSpawnProcess
import com.mobileharness.code.runtime.RuntimeInstallProgress
import com.mobileharness.code.runtime.RuntimeInstaller
import com.mobileharness.code.runtime.RuntimeSetupController
import com.mobileharness.code.runtime.RuntimeSetupService
import com.mobileharness.code.runtime.RuntimeSetupSnapshot
import com.mobileharness.code.runtime.RuntimeSetupStatus
import com.mobileharness.code.runtime.RuntimeSessionRecord
import com.mobileharness.code.runtime.RuntimeSessionStore
import com.mobileharness.code.runtime.readHeadBytes
import com.mobileharness.code.runtime.readTailText
import com.mobileharness.code.runtime.supportsArm64Runtime
import com.mobileharness.code.runtime.AndroidAppInstaller
import com.mobileharness.code.runtime.AndroidBuildPhase
import com.mobileharness.code.runtime.AndroidBuildRecord
import com.mobileharness.code.runtime.AndroidAction
import com.mobileharness.code.runtime.AndroidApkInfo
import com.mobileharness.code.runtime.AndroidBuildIssue
import com.mobileharness.code.runtime.AndroidBuildStage
import com.mobileharness.code.runtime.AndroidHealthCheck
import com.mobileharness.code.runtime.AndroidHealthFix
import com.mobileharness.code.runtime.AndroidHealthStatus
import com.mobileharness.code.runtime.AndroidLogLevel
import com.mobileharness.code.runtime.AndroidLogLine
import com.mobileharness.code.runtime.AndroidLogcatState
import com.mobileharness.code.runtime.AndroidProjectTemplateGenerator
import com.mobileharness.code.runtime.TemplateCategory
import com.mobileharness.code.runtime.WebAppKind
import com.mobileharness.code.runtime.WebAppProjectConfig
import com.mobileharness.code.runtime.WebAppScanResult
import com.mobileharness.code.runtime.WebAppZipScanner
import com.mobileharness.code.runtime.WebTemplate
import com.mobileharness.code.runtime.WebTemplateCatalog
import com.mobileharness.code.runtime.WebTemplateStore
import com.mobileharness.code.runtime.GradleMemory
import com.mobileharness.code.runtime.GradleMemoryProfile
import com.mobileharness.code.runtime.ReleasePipelineOutcome
import com.mobileharness.code.runtime.ReleasePipelineRunner
import com.mobileharness.code.runtime.ReleasePipelineStage
import com.mobileharness.code.runtime.ReleaseSigningConfig
import com.mobileharness.code.runtime.ReleaseStageResult
import com.mobileharness.code.runtime.RuntimeExecutionService
import com.mobileharness.code.runtime.RuntimeTaskController
import com.mobileharness.code.runtime.androidGradleCommand
import com.mobileharness.code.runtime.diagnoseAndroidBuildFailure
import com.mobileharness.code.runtime.findAndroidProjectRoot
import com.mobileharness.code.runtime.findDebugApk
import com.mobileharness.code.runtime.findReusableDebugApk
import com.mobileharness.code.runtime.inferAndroidBuildStage
import com.mobileharness.code.runtime.isDebugApkStale
import com.mobileharness.code.runtime.parseAndroidBuildIssues
import com.mobileharness.code.runtime.ProviderRotation
import com.mobileharness.code.runtime.ProviderRotationCandidate
import com.mobileharness.code.runtime.ProviderRotationPlan
import com.mobileharness.code.runtime.ContinuationPack
import com.mobileharness.code.runtime.ContinuationPackBuilder
import com.mobileharness.code.runtime.toInstruction
import com.mobileharness.code.signing.AndroidSecretCipher
import com.mobileharness.code.signing.BackupException
import com.mobileharness.code.signing.BackupExceptionCodes
import com.mobileharness.code.signing.BackupManager
import com.mobileharness.code.signing.KeyImportRequest
import com.mobileharness.code.signing.KeyRecord
import com.mobileharness.code.signing.KeyRepository
import com.mobileharness.code.signing.KeystoreTools
import com.mobileharness.code.signing.SchemeOptions
import com.mobileharness.code.signing.SecretCipher
import com.mobileharness.code.signing.SignatureComparison
import com.mobileharness.code.signing.SigningEngine
import com.mobileharness.code.signing.SigningIdentity
import com.mobileharness.code.signing.SplitArchive
import com.mobileharness.code.signing.UnavailableSecretCipher
import com.mobileharness.code.signing.VaultLockedException
import com.mobileharness.code.signing.VerificationReport
import com.mobileharness.code.cloud.CloudProviderSpec
import com.mobileharness.code.cloud.CloudStorageRegistry
import com.mobileharness.code.cloud.ConnectionKind
import com.mobileharness.code.cloud.GitStatusInspector
import com.mobileharness.code.cloud.LocalDirectoryStorageProvider
import com.mobileharness.code.cloud.ProjectBackupManager
import com.mobileharness.code.cloud.ProjectBackupOutcome
import com.mobileharness.code.cloud.ProjectCloudBackup
import com.mobileharness.code.cloud.ProjectCloudBackupStore
import com.mobileharness.code.cloud.ProjectStatusEngine
import com.mobileharness.code.cloud.ProjectStatuses
import com.mobileharness.code.cloud.SafDirectoryStorageProvider
import com.mobileharness.code.cloud.SigningCloudBackupManager
import com.mobileharness.code.cloud.SigningCloudConfig
import com.mobileharness.code.update.AppUpdateInfo
import com.mobileharness.code.update.AppUpdater
import com.mobileharness.code.hooks.HookRule
import com.mobileharness.code.lsp.LspServerDefinition
import com.mobileharness.code.orchestration.AgentExecution
import com.mobileharness.code.orchestration.AgentExecutor
import com.mobileharness.code.orchestration.AgentIds
import com.mobileharness.code.orchestration.AgentMessage
import com.mobileharness.code.orchestration.AgentMessageBus
import com.mobileharness.code.orchestration.AgentProfile
import com.mobileharness.code.orchestration.AgentProviderResolver
import com.mobileharness.code.orchestration.DefaultAgentProfiles
import com.mobileharness.code.orchestration.ExecutionContext
import com.mobileharness.code.orchestration.OrchestrationResume
import com.mobileharness.code.orchestration.OrchestrationTask
import com.mobileharness.code.orchestration.OrchestratorEngine
import com.mobileharness.code.orchestration.OrchestratorRunner
import com.mobileharness.code.orchestration.RuntimeBridgeExecutor
import com.mobileharness.code.orchestration.RuntimeSessionRunner
import com.mobileharness.code.orchestration.SessionBudgets
import com.mobileharness.code.orchestration.SidekickExecutor
import com.mobileharness.code.orchestration.TaskPlanner
import com.mobileharness.code.orchestration.TaskStatus
import com.mobileharness.code.orchestration.toAgentExecution
import com.mobileharness.code.testing.BuildSystem
import com.mobileharness.code.testing.TestDiscovery
import com.mobileharness.code.testing.TestHistoryEntry
import com.mobileharness.code.testing.TestPlanner
import com.mobileharness.code.workspace.WorkspaceGrant
import com.mobileharness.code.workspace.WorkspaceGroup
import com.mobileharness.code.workspace.WorkspaceManager
import com.mobileharness.code.workspace.WorkspacePermission
import com.mobileharness.code.workspace.WorkspaceRef
import com.mobileharness.code.workspace.WorkspaceRole
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.net.UnknownHostException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

enum class StartupStage { CHECKING, SETUP_REQUIRED, INSTALLING, MODEL_SETUP, INITIALIZING, READY, ERROR }

enum class ApiPingStatus { IDLE, PINGING, OK, FAILED }
enum class AppUpdateStatus { AVAILABLE, PERMISSION_REQUIRED, DOWNLOADING, INSTALLING, ERROR }
enum class GitHubAuthStatus { DISCONNECTED, STARTING, AWAITING_USER, CONNECTED, ERROR }

/** Connection + repository state for a single self-host Git provider (Gitea/OneDev). */
data class GitProviderState(
    val authStatus: GitProviderAuthStatus = GitProviderAuthStatus.DISCONNECTED,
    val host: String = "",
    val login: String? = null,
    val message: String? = null,
    val repositories: List<GitProviderRepo> = emptyList(),
    val loading: Boolean = false,
)

data class ExportSelection(
    val defaultIncluded: Boolean = true,
    val overrides: Map<String, Boolean> = emptyMap(),
) {
    fun includes(path: String): Boolean {
        val normalized = path.trim('/')
        return overrides.entries
            .asSequence()
            .filter { (rule, _) -> normalized == rule || normalized.startsWith("$rule/") }
            .maxByOrNull { it.key.length }
            ?.value ?: defaultIncluded
    }

    fun canContainIncluded(path: String): Boolean {
        val normalized = path.trim('/')
        return includes(normalized) || overrides.any { (rule, included) ->
            included && rule.startsWith("$normalized/")
        }
    }

    fun toggled(path: String, directory: Boolean): ExportSelection {
        val normalized = path.trim('/')
        val nextValue = !includes(normalized)
        val next = overrides.toMutableMap()
        if (directory) next.keys.filter { it.startsWith("$normalized/") }.forEach(next::remove)
        next[normalized] = nextValue
        return copy(overrides = next)
    }
}

data class DeveloperDiagnostics(
    val loading: Boolean = false,
    val appPssBytes: Long = 0L,
    val javaHeapBytes: Long = 0L,
    val javaHeapMaxBytes: Long = 0L,
    val activeProcesses: List<String> = emptyList(),
    val messageCount: Int = 0,
    val liveActivityCount: Int = 0,
    val terminalBufferBytes: Long = 0L,
    val buildLogBytes: Long = 0L,
    val logcatLines: Int = 0,
    val fileEntries: Int = 0,
    val runtimeCacheBytes: Long = 0L,
    val recentExit: String? = null,
    val refreshedAtMillis: Long? = null,
)

/** Counts UTF-8 storage without allocating a second byte array for large logs. */
internal fun utf8SizeInBytes(value: String): Long {
    var bytes = 0L
    var index = 0
    while (index < value.length) {
        val char = value[index]
        when {
            char.code < 0x80 -> bytes += 1
            char.code < 0x800 -> bytes += 2
            char.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate() -> {
                bytes += 4
                index += 1
            }
            else -> bytes += 3
        }
        index += 1
    }
    return bytes
}

enum class FileReadOnlyReason { TOO_LARGE, BINARY, INVALID_UTF8, UNSAFE, READ_ERROR }

data class OpenedFileState(
    val path: String,
    val content: String? = null,
    val draft: String = "",
    val loading: Boolean = true,
    val editing: Boolean = false,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val conflict: Boolean = false,
    val readOnlyReason: FileReadOnlyReason? = null,
    val originalFingerprint: String? = null,
    val lineEnding: String = "\n",
    val hadTrailingNewline: Boolean = false,
    val targetLine: Int? = null,
    val targetColumn: Int? = null,
)

data class TerminalOutputLine(
    val id: String = java.util.UUID.randomUUID().toString(),
    val command: String,
    val output: String,
    val exitCode: Int = 0,
)

private val ANSI_TERMINAL_SEQUENCE = Regex("\\u001B(?:\\][^\\u0007]*(?:\\u0007|\\u001B\\\\)|\\[[0-?]*[ -/]*[@-~]|[()][A-Z0-9])")

internal fun sanitizeTerminalOutput(text: String): String = text
    .replace(ANSI_TERMINAL_SEQUENCE, "")
    .filter { it == '\n' || it == '\r' || it == '\t' || it.code >= 0x20 }

/**
 * True when a DSH turn failed because the transport dropped, as opposed to an auth/quota/
 * rate-limit rejection. The DSH parser keeps only the error message ("Connection error."),
 * so `code` (TRANSPORT) is no longer present; both spellings are matched case-insensitively.
 */
internal fun isTransportFailure(reason: String): Boolean {
    val value = reason.lowercase()
    val transport = "connection error" in value || "transport" in value
    if (!transport) return false
    val authish = listOf("api key", "authentication", "401", "403", "429", "quota", "rate limit", "expired")
    return authish.none { it in value }
}

/**
 * True only for genuine authentication failures that justify rotating to another saved key.
 * Transient conditions — rate limit (429), quota exhaustion and "expired" windows — are
 * deliberately excluded: rotating a key there would burn through every saved key while the
 * real cause (usage limits) persists, which is the "every key gets rejected" symptom.
 */
internal fun isApiKeyFailureReason(reason: String): Boolean {
    val value = reason.lowercase()
    return "api key" in value || "authentication" in value || "user not found" in value ||
        "http 401" in value || "http 403" in value
}

/**
 * Backoff budget for automatic transport retries. Attempt 0 waits 5 s, attempt 1 waits 15 s;
 * attempt 2 and beyond return null to signal the budget is exhausted.
 */
internal fun transportRetryDelayMillis(attempt: Int): Long? = when (attempt) {
    0 -> 5_000L
    1 -> 15_000L
    else -> null
}

/**
 * Backoff for a rotation attempt. Mirrors the legacy [transportRetryDelayMillis] for the first two
 * attempts (5s then 15s) and caps any extension at 30s so a longer chain never stalls forever.
 */
internal fun rotationDelayMillis(attempt: Int, maxAttempts: Int): Long? =
    if (attempt < 0 || attempt >= maxAttempts) null else transportRetryDelayMillis(attempt) ?: 30_000L

/**
 * True when `stopTask` must finalize the stopped state locally instead of delegating to the
 * bridge. Only the transport reconnect gap triggers this: there the bridge has already ended
 * its session (`stopActiveSession` would no-op) and no terminal event is coming, so the view
 * model has to flip `isRunning` itself. A null `activeSessionId` alone (e.g. between
 * `startPrompt` and the first `SessionStarted`) must still delegate to `stopActiveSession`,
 * because the bridge sets its own session id synchronously and the real agent is still running.
 */
internal fun shouldFinalizeStopLocally(retryGapActive: Boolean): Boolean =
    retryGapActive

/**
 * True when a transport failure should be handed to the runtime recovery policy. Automatic
 * recovery is fail-closed: the failure must be a transport drop-out AND the bridge must have
 * supplied recovery evidence. The view model must not branch on harness type; any bridge that
 * reports recovery is treated alike. A null [RecoveryFailureInfo] preserves the request for
 * manual retry instead of starting a new session.
 */
internal fun shouldHandleTransportFailure(reason: String, recovery: RecoveryFailureInfo?): Boolean =
    isTransportFailure(reason) && recovery != null

/** True when a manual retry should be offered: the failed turn says so and nothing is running. */
internal fun shouldOfferRetry(recovery: RecoveryFailureInfo?, isRunning: Boolean): Boolean =
    recovery?.retryAvailable == true && !isRunning

/** True when the recovery UI offers retry and no session is currently running. */
internal fun shouldOfferRetry(recovery: RecoveryUiState?, isRunning: Boolean): Boolean =
    recovery?.retryAvailable == true && !isRunning

/** True when the failed turn ran mutating tools, so repeating it may duplicate side effects. */
internal fun shouldWarnSideEffects(recovery: RecoveryFailureInfo?): Boolean =
    recovery?.sideEffectsPossible == true

/** True when the failed turn ran any tools, so retry confirmation is required. */
internal fun shouldWarnSideEffects(recovery: RecoveryUiState?): Boolean =
    recovery?.toolsExecuted == true

/**
 * Effective recovery facts for a terminal `SessionFailed`. A resolved user stop returns null,
 * so a stop (which already cleared recovery/retry state) never recreates it. Otherwise the
 * bridge's own facts win verbatim; when they are absent they are derived from the structured
 * session context (mutating/tool facts) with the conservative `retryAvailable = true` default
 * for a non-stop failure.
 */
internal fun terminalFailureRecoveryInfo(
    recovery: RecoveryFailureInfo?,
    context: RuntimeRecoveryContext?,
    userStopped: Boolean,
): RecoveryFailureInfo? =
    if (userStopped) null
    else recovery ?: RecoveryFailureInfo(
        retryAvailable = true,
        sideEffectsPossible = context?.mutatingToolsExecuted == true,
        toolsExecuted = context?.toolsExecuted == true,
    )

/**
 * Effective recovery facts for a transport failure. When the bridge supplied its own facts,
 * they win verbatim; otherwise derive them from the structured session context (user stop,
 * mutating tools, any tools). Used when a `recover` attempt returns false so the manual retry
 * card still carries the correct side-effect warning.
 */
internal fun effectiveRecoveryInfo(
    eventRecovery: RecoveryFailureInfo?,
    context: RuntimeRecoveryContext?,
): RecoveryFailureInfo = eventRecovery ?: RecoveryFailureInfo(
    retryAvailable = context?.userStopped != true,
    sideEffectsPossible = context?.mutatingToolsExecuted == true,
    toolsExecuted = context?.toolsExecuted == true,
)

private val ANTIGRAVITY_MODEL_EFFORT = Regex("^(.*)-(low|medium|high)$")

private fun antigravityEffortFromModel(model: String): String? =
    ANTIGRAVITY_MODEL_EFFORT.matchEntire(model)?.groupValues?.get(2)

private fun antigravityModelWithEffort(model: String, effort: String): String? {
    val match = ANTIGRAVITY_MODEL_EFFORT.matchEntire(model) ?: return null
    return "${match.groupValues[1]}-$effort"
}

private data class ProjectTerminalSnapshot(
    val lines: List<TerminalOutputLine> = emptyList(),
    val cwd: String = "/workspace",
)

private data class ProjectTerminalResult(
    val output: String,
    val exitCode: Int,
    val cwd: String,
)

data class RuntimeRetryRequest(
    val runtime: com.mobileharness.code.runtime.RuntimeBridge,
    val project: Project,
    val prompt: String,
    val history: List<ChatMessage>,
    val provider: ProviderProfile,
    /** Rotation chain resolved at the start of the turn; null/disabled means "keep the primary". */
    val rotation: ProviderRotationPlan? = null,
)

data class QueuedFollowUp(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    val prompt: String,
    val attachments: List<ChatAttachment>,
)

private data class TranscriptWrite(
    val projectId: String,
    val chatId: String,
    val messages: List<ChatMessage>,
)

private data class ImportedZipProject(
    val project: Project,
    val sourceAttachment: ChatAttachment,
)

/**
 * User-facing recovery state painted after a transport failure. During an in-place retry the
 * decision/attempt/reason come from [RuntimeEvent.RecoveryStateChanged]; once the session
 * fails terminally, [retryAvailable]/[sideEffectsPossible]/[toolsExecuted] come from the
 * bridge's [RecoveryFailureInfo] and drive the retry card and its side-effect warning.
 */
data class RecoveryUiState(
    val decision: RecoveryDecision?,
    val attempt: Int,
    val maxAttempts: Int,
    val reason: String,
    val retryAvailable: Boolean,
    val sideEffectsPossible: Boolean,
    val toolsExecuted: Boolean,
)

internal enum class RecoveryBannerMode {
    RECONNECTING,
    EXHAUSTED,
}

internal fun recoveryBannerMode(recovery: RecoveryUiState?): RecoveryBannerMode? = when {
    recovery == null -> null
    recovery.retryAvailable -> RecoveryBannerMode.EXHAUSTED
    recovery.decision == RecoveryDecision.CONTINUE_IN_PLACE ||
        recovery.decision == RecoveryDecision.RESUME_PERSISTED ||
        recovery.decision == RecoveryDecision.RETRY_NEW_SESSION_SAFE -> RecoveryBannerMode.RECONNECTING
    else -> null
}

internal fun recoveryBannerLabel(
    recovery: RecoveryUiState?,
    reconnectingText: String,
    attemptTemplate: String,
    bannerTemplate: String,
    exhaustedText: String,
    failedText: String,
): String? {
    val state = recovery ?: return null
    return when (recoveryBannerMode(state)) {
        RecoveryBannerMode.RECONNECTING -> {
            val attempt = attemptTemplate.format(state.attempt, state.maxAttempts)
            // The bracket/parenthesis composition lives in the resource so translators
            // can flip it for RTL or restyle it for CJK.
            bannerTemplate.format(reconnectingText, attempt)
        }
        // Only a transport failure can honestly say "could not reconnect"; a credential,
        // installer, or agent error keeps the generic title.
        RecoveryBannerMode.EXHAUSTED ->
            if (isTransportFailure(state.reason)) exhaustedText else failedText
        null -> null
    }
}

internal fun recoveryWarningText(recovery: RecoveryUiState?, warningText: String): String? =
    if (shouldWarnSideEffects(recovery)) warningText else null

internal const val TRANSPORT_RETRY_MAX_ATTEMPTS = 2

internal fun recoveryUiStateForFallbackAttempt(
    decision: RecoveryDecision,
    attempt: Int,
    maxAttempts: Int = TRANSPORT_RETRY_MAX_ATTEMPTS,
    reason: String,
    recovery: RecoveryFailureInfo,
): RecoveryUiState = RecoveryUiState(
    decision = decision,
    attempt = attempt,
    maxAttempts = maxAttempts,
    reason = reason,
    retryAvailable = false,
    sideEffectsPossible = recovery.sideEffectsPossible,
    toolsExecuted = recovery.toolsExecuted,
)

internal fun recoveryUiStateFromEvent(event: RuntimeEvent.RecoveryStateChanged): RecoveryUiState =
    RecoveryUiState(
        decision = event.decision,
        attempt = event.attempt,
        maxAttempts = event.maxAttempts,
        reason = event.reason,
        retryAvailable = false,
        sideEffectsPossible = false,
        toolsExecuted = false,
    )

internal fun recoveryUiStateFromFailure(recovery: RecoveryFailureInfo, reason: String): RecoveryUiState =
    RecoveryUiState(
        decision = null,
        attempt = 0,
        maxAttempts = 0,
        reason = reason,
        retryAvailable = recovery.retryAvailable,
        sideEffectsPossible = recovery.sideEffectsPossible,
        toolsExecuted = recovery.toolsExecuted,
    )

/** User-facing release pipeline state (Build → Sign → Verify → Checksum). */
data class ReleaseUiState(
    val running: Boolean = false,
    val keystoreDisplayName: String = "",
    val keyAlias: String = "",
    val message: String? = null,
    val stages: List<ReleaseStageResult> = emptyList(),
    val success: Boolean = false,
    val signedApkPath: String? = null,
    val sha256: String? = null,
    val savedToDownloads: Boolean = false,
    val exportedViaSaf: Boolean = false,
)

/**
 * State for the Signing Key Vault (ported from Signiffia) and for in-process
 * signing/verification of arbitrary APK/AAB/split files chosen on-device.
 */
data class SigningVaultUiState(
    val keys: List<KeyRecord> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    /** True when [message] describes a failure, so the UI can show it as an error, not a success. */
    val messageIsError: Boolean = false,
    val report: String? = null,
)

/** State for the optional automatic signing-key cloud backup (Phase 6.4). */
data class SigningCloudUiState(
    val config: SigningCloudConfig = SigningCloudConfig(),
    val providers: List<CloudProviderSpec> = emptyList(),
    val connected: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    /** True when [message] describes a failure, so the UI can show it as an error, not a success. */
    val messageIsError: Boolean = false,
)

/** State for the per-project cloud backup / restore / load-existing flows. */
data class ProjectBackupUiState(
    val busy: Boolean = false,
    val message: String? = null,
    /** True when [message] describes a failure, so the UI can show it as an error, not a success. */
    val messageIsError: Boolean = false,
    val loadingSlugs: Boolean = false,
    val availableSlugs: List<String> = emptyList(),
)

data class AppUiState(
    val startupStage: StartupStage = StartupStage.CHECKING,
    val startupProgress: Float = 0f,
    val startupMessage: String = "Checking this device…",
    val startupBytes: Pair<Long, Long>? = null,
    val startupLogs: List<String> = emptyList(),
    val startupIndeterminate: Boolean = false,
    val startupError: String? = null,
    val startupErrorIsOffline: Boolean = false,
    val showDetailedSetupProgress: Boolean = false,
    val onboardingComplete: Boolean = false,
    val backgroundSetupComplete: Boolean = false,
    val initialLanguageSelected: Boolean = false,
    val provider: ProviderProfile = ProviderProfile(ProviderKind.ANTHROPIC),
    val activeApiKeyName: String? = null,
    val themeMode: com.mobileharness.code.ui.theme.AppThemeMode = com.mobileharness.code.ui.theme.AppThemeMode.DARK,
    val dynamicColorEnabled: Boolean = false,
    val languageCode: String = "system",
    val apiPingStatus: ApiPingStatus = ApiPingStatus.IDLE,
    val apiPingMessage: String? = null,
    val projects: List<Project> = emptyList(),
    val projectStatuses: Map<String, ProjectStatuses> = emptyMap(),
    val projectImporting: Boolean = false,
    val projectImportMessage: String? = null,
    val gitCloneRunning: Boolean = false,
    val gitCloneMessage: String? = null,
    val githubAuthStatus: GitHubAuthStatus = GitHubAuthStatus.DISCONNECTED,
    val githubLogin: String? = null,
    val githubUserCode: String? = null,
    val githubVerificationUri: String? = null,
    val githubMessage: String? = null,
    val githubRepositories: List<GitHubRepository> = emptyList(),
    val githubRepositoriesLoading: Boolean = false,
    val gitProviders: Map<GitProviderId, GitProviderState> = emptyMap(),
    val activeProject: Project? = null,
    val workspaceVisible: Boolean = false,
    val readOnlyProject: Project? = null,
    val readOnlyProjectChats: List<ProjectChat> = emptyList(),
    val readOnlyChatId: String? = null,
    val readOnlyMessages: List<ChatMessage> = emptyList(),
    val projectChats: List<ProjectChat> = emptyList(),
    val activeChatId: String? = null,
    val workspaceFiles: List<WorkspaceEntry> = emptyList(),
    val androidProjectDetected: Boolean = false,
    val filesLoading: Boolean = false,
    val diagnostics: DeveloperDiagnostics = DeveloperDiagnostics(),
    val devTools: DevToolsState = DevToolsState(),
    val openedFile: OpenedFileState? = null,
    val projectExportRunning: Boolean = false,
    val projectExportSucceededAtMillis: Long? = null,
    val messages: List<ChatMessage> = listOf(
        ChatMessage(fromUser = false, text = "Hi! Tell me what you want to build or change."),
    ),
    val pendingAttachments: List<ChatAttachment> = emptyList(),
    val pendingApproval: ToolRequest? = null,
    val changes: List<ChangeItem> = emptyList(),
    val activity: List<ActivityItem> = emptyList(),
    val liveProcess: List<ActivityItem> = emptyList(),
    val liveThinking: Boolean = false,
    val activeThinkingBlockId: Long? = null,
    val taskStartedAtMillis: Long? = null,
    val taskFinishedAtMillis: Long? = null,
    val workSegmentStartedAtMillis: Long? = null,
    val currentTaskRequest: String? = null,
    val previewReady: Boolean = false,
    val previewUrl: String? = null,
    val isRunning: Boolean = false,
    val queuedFollowUps: List<QueuedFollowUp> = emptyList(),
    val activeSessionId: String? = null,
    val toastMessage: String? = null,
    val recovery: RecoveryUiState? = null,
    val pendingRetryRequest: RuntimeRetryRequest? = null,
    val projectTerminalLines: List<TerminalOutputLine> = emptyList(),
    val projectTerminalLiveOutput: String = "",
    val projectTerminalRunning: Boolean = false,
    val projectTerminalCwd: String = "/workspace",
    val projectTerminalCommand: String? = null,
    val projectTerminalDraft: String? = null,
    val pendingTerminalCommand: String? = null,
    val suggestedProjectRoot: String? = null,
    val selectedDevStacks: Set<DevStack> = emptySet(),
    val installedDevStacks: Set<DevStack> = emptySet(),
    val devStackInstalling: DevStack? = null,
    val devStackRemoving: Boolean = false,
    val devStackMessage: String? = null,
    val devStackProgress: Float = 0f,
    val devStackBytes: Pair<Long, Long>? = null,
    val devStackBytesPerSecond: Long? = null,
    val denoEnabled: Boolean = false,
    val denoVersion: String? = null,
    val agentKind: AgentKind = AgentKind.CLAUDE_CODE,
    val primaryAgentKind: AgentKind = AgentKind.CLAUDE_CODE,
    val installedAgentVersions: Map<AgentKind, String> = emptyMap(),
    val agentInstalling: AgentKind? = null,
    val agentMessage: String? = null,
    val agentProgress: Float = 0f,
    val agentDownloadedBytes: Long? = null,
    val agentTotalBytes: Long? = null,
    val agentBytesPerSecond: Long? = null,
    val agentUpdates: Map<AgentKind, AgentUpdateInfo> = emptyMap(),
    val agentUpdatesChecking: Boolean = false,
    val agentUpdating: AgentKind? = null,
    val agentUpdateMessage: String? = null,
    val agentUpdateProgress: Float = 0f,
    val agentUpdateIndeterminate: Boolean = false,
    val agentUpdateDownloadedBytes: Long? = null,
    val agentUpdateTotalBytes: Long? = null,
    val agentUpdateBytesPerSecond: Long? = null,
    val antigravityAuth: AntigravityAuthState = AntigravityAuthState(),
    val antigravityModel: String = "",
    val antigravityEffort: String = "high",
    val antigravityModels: List<String> = emptyList(),
    val antigravityModelsLoading: Boolean = false,
    val aiCatalogVersion: Long = 0L,
    val aiCatalogUpdatedAtMillis: Long = 0L,
    val aiCatalogRefreshing: Boolean = false,
    val aiCatalogMessage: String? = null,
    val androidBuildRunning: Boolean = false,
    val androidBuildMessage: String? = null,
    val androidBuildPhase: AndroidBuildPhase = AndroidBuildPhase.IDLE,
    val androidBuildAction: AndroidAction = AndroidAction.NONE,
    val androidBuildStage: AndroidBuildStage = AndroidBuildStage.IDLE,
    val androidBuildIssues: List<AndroidBuildIssue> = emptyList(),
    val androidBuildLog: String = "",
    val androidBuildStartedAtMillis: Long? = null,
    val androidBuildFinishedAtMillis: Long? = null,
    val androidBuildApkPath: String? = null,
    val androidBuildApkSizeBytes: Long? = null,
    val androidBuildRecentDurationsMillis: List<Long> = emptyList(),
    val androidApkInfo: AndroidApkInfo? = null,
    val androidHealthChecks: List<AndroidHealthCheck> = emptyList(),
    val androidHealthRunning: Boolean = false,
    val androidLogcat: AndroidLogcatState = AndroidLogcatState(),
    val appUpdate: AppUpdateInfo? = null,
    val appUpdateStatus: AppUpdateStatus? = null,
    val appUpdateDownloadedBytes: Long = 0L,
    val appUpdateTotalBytes: Long = -1L,
    val appUpdateError: String? = null,
    val showWhatsNew: Boolean = false,
    val backupFeatureSeen: Boolean = true,
    val accountUsername: String = "",
    val accountCreatedAtMillis: Long = 0L,
    val accountLastBackupMillis: Long = 0L,
    val accountMessage: String? = null,
    val templateCatalog: List<WebTemplate> = emptyList(),
    val templateCatalogLoading: Boolean = false,
    val templateCacheBytes: Long = 0L,
    val templateCachedIds: Set<String> = emptySet(),
    val gradleMemoryAuto: Boolean = true,
    val gradleMaxHeapMb: Int = 0,
    val gradleMaxMetaspaceMb: Int = 0,
    val gradleDeviceRamMb: Long = 0,
    val gradleEffectiveHeapMb: Int = 1536,
    val gradleEffectiveMetaspaceMb: Int = 768,
    val releaseUi: ReleaseUiState = ReleaseUiState(),
    val signingVault: SigningVaultUiState = SigningVaultUiState(),
    val signingCloud: SigningCloudUiState = SigningCloudUiState(),
    val projectBackup: ProjectBackupUiState = ProjectBackupUiState(),
    val serverSyncConfig: ServerSyncConfig = ServerSyncConfig(),
    val serverSyncDukoiTokenConfigured: Boolean = false,
    val sidekickFloatingButton: Boolean = false,
    val sidekickFabOffset: Float = 0.5f,
    val sidekickUseCustomProvider: Boolean = false,
    val sidekickBackgroundResearch: Boolean = false,
    val sidekickResearchSources: String = "",
    val sidekickProvider: ProviderProfile = ProviderProfile(ProviderKind.ANTHROPIC),
    val sidekickFallbackEnabled: Boolean = false,
    val sidekickFallbackModel: String = "",
    val localModelEnabled: Boolean = false,
    val localModelBaseUrl: String = "",
    val localModelName: String = "",
    val agentRotationEnabled: Boolean = false,
    val agentRotationMaxAttempts: Int = 2,
    val ecoModeEnabled: Boolean = false,
    val autoPromptEnabled: Boolean = false,
    val autoPromptSystemEnabled: Boolean = false,
    val autoPromptTasks: List<ScheduledTask> = emptyList(),
    val autoPromptHistory: List<PromptRun> = emptyList(),
    val autoPromptRunningIds: Set<String> = emptySet(),
    val tokenOptimizationConfig: OptimizationConfig = OptimizationConfig.DEFAULT,
    val tokenBudget: BudgetConfig = BudgetConfig.DEFAULT,
    val tokenPricingOverrides: Map<String, ModelPricing> = emptyMap(),
    val tokenUsageEntries: List<TokenUsageEntry> = emptyList(),
    val tokenCompactionSaved: Long = 0L,
    val tokenModelChoiceSaved: Long = 0L,
    val tokenPricingUpdatedAtMillis: Long = 0L,
    val contextWindowOverrides: Map<String, Long> = emptyMap(),
    val contextWindowLearned: Map<String, Long> = emptyMap(),
    val mcpServers: List<McpServerConfig> = emptyList(),
    val mcpToolCatalog: Map<String, List<McpTool>> = emptyMap(),
    val mcpTestingServerId: String? = null,
    val ragEnabled: Boolean = false,
    val ragDocuments: List<RagDocument> = emptyList(),
    val workspaceToolsEnabled: Boolean = false,
    val skillsEnabled: Boolean = false,
    val skills: List<Skill> = emptyList(),
    val installedSkills: List<InstalledSkill> = emptyList(),
    val installedPlugins: List<Plugin> = emptyList(),
    val skillsPluginsMessage: String? = null,
    val voiceSettings: VoiceSettings = VoiceSettings(),
    val deviceControl: DeviceControlUiState = DeviceControlUiState(),
    val researchReport: String? = null,
    val researchRunning: Boolean = false,
    val sshProfiles: List<SshProfile> = emptyList(),
    val sshTestingProfileId: String? = null,
    val sshRunningTunnelIds: Set<String> = emptySet(),
    val sshShellProfileId: String? = null,
    val sshPendingTofu: SshTofuPrompt? = null,
    val sshCommandResult: SshCommandResult? = null,
    val vpsRecords: List<VpsRecord> = emptyList(),
    val vpsLastResult: String? = null,
    val vpsBusy: Boolean = false,
    val inviteCode: String = "",
    val redeemedInviteCode: String = "",
    val inviteShareCount: Int = 0,
    val inviteRedeemMessage: String? = null,
    val hookRules: List<HookRule> = emptyList(),
    val workspaceGroups: List<WorkspaceGroup> = emptyList(),
    val workspaceGrants: List<WorkspaceGrant> = emptyList(),
    val lspServers: List<LspServerDefinition> = emptyList(),
    val testingHistory: List<TestHistoryEntry> = emptyList(),
    val orchestration: OrchestrationUiState = OrchestrationUiState(),
    val interruptedSessions: List<RuntimeSessionRecord> = emptyList(),
)

/** Multi-Agent Orchestration UI state: the active plan/snapshot and a status message. */
data class OrchestrationUiState(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val goal: String = "",
    val tasks: List<OrchestrationTask> = emptyList(),
    val runningAgentIds: Set<String> = emptySet(),
    val message: String? = null,
    val lastResult: String? = null,
    val lastError: String? = null,
    val tokenOptimization: TokenOptimizationServiceConfig = TokenOptimizationServiceConfig.DEFAULT,
    val taskSpendUsd: Double = 0.0,
    val optimizationNote: String? = null,
    /**
     * Interactive tool-approval prompt raised by an orchestrated agent. Deliberately separate from
     * the chat's `pendingApproval`: orchestration owns its own approval channel so a delegated agent
     * can never surface a prompt into (or clear a prompt from) the main chat screen.
     */
    val pendingApproval: OrchestrationApproval? = null,
    /** Task currently being executed, so an approval can be attributed to it. */
    val activeTaskId: String? = null,
    /** True while the global emergency stop is engaged (all agent execution is refused). */
    val emergencyStopped: Boolean = false,
) {
    val done: Boolean get() = tasks.isNotEmpty() && tasks.all { it.status in setOf(TaskStatus.SUCCEEDED, TaskStatus.FAILED, TaskStatus.CANCELLED) }
}

/** One interactive tool request raised by an orchestrated agent, awaiting the user's decision. */
data class OrchestrationApproval(
    val taskId: String?,
    val agentId: String,
    val request: ToolRequest,
    val requestedAtMillis: Long = System.currentTimeMillis(),
)

/** Device-control session UI state: command runner, risk label, approval + audit trail. */
data class DeviceControlUiState(
    val auditEntries: List<DeviceAuditEntry> = emptyList(),
    val controlApproved: Boolean = false,
    val lastRisk: DeviceCommandRisk? = null,
    val lastResult: String? = null,
    val pendingConfirmationCommand: String? = null,
    val running: Boolean = false,
)

/** A first-use server fingerprint awaiting explicit user confirmation (TOFU). */
data class SshTofuPrompt(val profileId: String, val profileName: String, val fingerprint: String)

private data class RuntimeToolsSnapshot(
    val installedStacks: Set<DevStack>,
    val installedAgents: Map<AgentKind, String>,
    val denoEnabled: Boolean,
    val denoVersion: String?,
)

/** Result of a quick remote command, shown in the SSH settings section. */
data class SshCommandResult(
    val profileId: String,
    val profileName: String,
    val exitStatus: Int?,
    val output: String,
    val isError: Boolean,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    /** Resolves a user-visible string in the language selected in the app. */
    private fun str(@StringRes id: Int, vararg args: Any): String = AppStrings.get(getApplication(), id, *args)

    private fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String =
        AppStrings.context(getApplication()).resources.getQuantityString(id, count, *args)
    private data class FolderMetadata(val modifiedAtMillis: Long, val childCount: Int)

    private val vault = ApiKeyVault(application)
    private val preferences = AppPreferences(application)
    private val deviceApproval = DeviceApprovalState()
    private val deviceAudit = DeviceAuditLog()
    private val accountManager = AccountManager(application)
    private val sshSecrets = sshSecretStore(application)
    private val sshController = SshController(sshSecrets) { preferences.ecoModeEnabled }
    private val vpsStore = VpsStore(application.filesDir)
    private val vpsPlanStore = RemotePlanStore(application.filesDir)
    private val remoteRunner = RemoteCommandRunner { profileId, command ->
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId }
            ?: return@RemoteCommandRunner RemoteExecResult.Failure("Unknown server.")
        when (val result = sshController.runCommand(profile, command)) {
            is SshExecResult.Success -> RemoteExecResult.Success(result.stdout, result.stderr, result.exitStatus)
            is SshExecResult.Failure -> RemoteExecResult.Failure(result.message)
        }
    }
    private val resumePolicy = SessionResumePolicy()
    private val claudeRuntime = ClaudeRuntimeBridge(
        application,
        secretFor = { profile -> vault.get(profile.keyId) },
        // Only this agent sends these headers, and only to the endpoint they were entered for.
        customHeadersFor = { profile -> customHeadersFor(profile, AgentKind.CLAUDE_CODE) },
    )
    private val dshRuntime = DshRuntimeBridge(application) { profile -> vault.get(profile.keyId) }
    private val gooseRuntime = GooseRuntimeBridge(application) { profile -> vault.get(profile.keyId) }
    private val installer = RuntimeInstaller(application)
    private val gitProviderManager = GitProviderManager()
    private val templateStore = WebTemplateStore(application)
    // B6: constructing this touches the Android Keystore, which can fail on a broken device.
    // Lazily created so a keystore problem degrades only the vault, never the whole ViewModel.
    private val signingCipher: SecretCipher by lazy {
        runCatching { AndroidSecretCipher.create(getApplication()) }
            .getOrElse { UnavailableSecretCipher(it) }
    }
    private val signingKeys by lazy {
        KeyRepository(File(getApplication<Application>().filesDir, "signing-vault"), signingCipher)
    }
    private val signingCloudManager by lazy { SigningCloudBackupManager(signingKeys) }
    private val projectBackupManager by lazy { ProjectBackupManager() }
    private val advancedSkills by lazy {
        AdvancedSkillStore(
            File(getApplication<Application>().filesDir, "skills-vault").apply { mkdirs() },
            persist = { preferences.saveInstalledSkills(it) },
        ).apply { load(preferences.installedSkillsRaw()) }
    }
    private val pluginRegistry by lazy {
        PluginRegistry(
            persist = { preferences.saveInstalledPluginsRaw(it) },
        ).apply { load(preferences.installedPluginsRaw()) }
    }
    private val antigravityRuntime = AntigravityRuntimeBridge(
        application,
        model = { _state.value.antigravityModel },
        effort = { _state.value.antigravityEffort },
        conversationId = { projectId ->
            _state.value.activeChatId?.let { preferences.loadAgentConversation(AgentKind.ANTIGRAVITY, projectId, it) }
        },
        saveConversationId = { projectId, id ->
            _state.value.activeChatId?.let { preferences.saveAgentConversation(AgentKind.ANTIGRAVITY, projectId, it, id) }
        },
    )
    private val agentRegistry = AgentRegistry.builtIns(claudeRuntime, dshRuntime, antigravityRuntime, gooseRuntime)
    private fun activeRuntime(): com.mobileharness.code.runtime.RuntimeBridge = agentRegistry.require(_state.value.agentKind).runtime
    private val providerApi = ProviderApiClient(application)
    private val aiCatalogStore = AiCatalogStore(File(getApplication<Application>().filesDir, "ai-catalog"))
    private val modelDiscoveryStore = ModelDiscoveryStore(File(getApplication<Application>().filesDir, "ai-models"))
    private val providerConfigStore = ProviderConfigStore(File(getApplication<Application>().filesDir, "ai-configs"))
    private val sidekickEngine by lazy { SidekickEngine(getApplication()) }
    private val schedulerStore = SchedulerStore { json -> preferences.autoPromptTasksJson = json }
    private val autoPromptHistory = AutoPromptHistoryStore { json -> preferences.autoPromptHistoryJson = json }
    private val tokenUsageStore = TokenUsageStore(File(getApplication<Application>().filesDir, "token"))
    private val sessionStore = RuntimeSessionStore(getApplication<Application>().filesDir)
    private var interruptedSessionsAtStart: List<RuntimeSessionRecord> = emptyList()

    init {
        PermissionController.initialize(application)
        // Safe mode is a one-launch escape hatch chosen from the recovery screen. It skips the
        // *optional* start-up work that touches persisted user state — the scheduled-prompt store,
        // the run history and the interrupted-session sweep — so a corrupt or unreadable file in
        // any of them can no longer keep the app from starting. Nothing is read destructively and
        // nothing is deleted: skipping the sweep leaves session records exactly as they are.
        if (CrashGuard.safeModeActive) {
            registerCloudStorageProviders()
        } else {
            schedulerStore.load(preferences.autoPromptTasksJson)
            autoPromptHistory.load(preferences.autoPromptHistoryJson)
            registerCloudStorageProviders()
            startAutoPromptTicker()
            // Any session still journaled RUNNING when the app process starts was killed with it:
            // flag it INTERRUPTED so the user can see what was lost and choose a safe manual resume.
            interruptedSessionsAtStart = sessionStore.markAllInterrupted()
        }
    }

    /**
     * In-app scheduler: polls due scheduled prompts once a minute and runs them while the app is
     * active. This honors the master switch, per-prompt switch, run mode and the Eco Mode quiet-hour
     * gate via [AutoPromptPolicy]. It never runs in the OS background (no WorkManager/AlarmManager),
     * so scheduled prompts fire while the app is the active orchestrator; a full OS-level scheduler
     * is intentionally out of scope to avoid silent background agent runs.
     */
    private fun startAutoPromptTicker() {
        if (autoPromptTickerJob != null) return
        autoPromptTickerJob = viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(60_000L)
                pollDueAutoPrompts()
            }
        }
    }

    private fun pollDueAutoPrompts() {
        val state = _state.value
        if (!state.autoPromptSystemEnabled) return
        if (state.isRunning || state.projectTerminalRunning || state.androidBuildRunning) return
        val now = System.currentTimeMillis()
        val due = schedulerStore.snapshot().firstOrNull { task ->
            task.runMode == RunMode.SCHEDULED &&
                task.enabled &&
                task.nextRunMillis in 1..now &&
                task.id !in state.autoPromptRunningIds &&
                AutoPromptPolicy.shouldSchedule(task, masterEnabled = true, ecoEnabled = preferences.ecoModeEnabled, hourOfDay = hourOfDay())
        } ?: return
        // Consume the occurrence before running so the same slot can never fire twice.
        val advanced = if (due.recurrence == Recurrence.INTERVAL) {
            due.copy(nextRunMillis = AutoPromptPolicy.nextRunAfter(due, now))
        } else {
            due.copy(enabled = false)
        }
        schedulerStore.upsert(advanced)
        _state.update { it.copy(autoPromptTasks = schedulerStore.snapshot()) }
        launchAutoPrompt(due)
    }
    private fun appUpdater(): AppUpdater = AppUpdater(
        getApplication(),
        if (BuildConfig.DEBUG) preferences.debugUpdateManifestUrl else "",
    )
    @Volatile private var projectTerminalProcess: Process? = null
    @Volatile private var terminalProcess: Process? = null
    @Volatile private var projectTerminalProjectId: String? = null
    @Volatile private var projectTerminalStopRequested: Boolean = false
    @Volatile private var androidBuildProcess: Process? = null
    @Volatile private var androidBuildStopRequested: Boolean = false
    @Volatile private var androidLogcatProcess: Process? = null
    private var androidLogcatJob: kotlinx.coroutines.Job? = null
    private var diagnosticsJob: kotlinx.coroutines.Job? = null
    private var lastDiagnosticsRefreshAtElapsedMillis = 0L
    private var devToolsJob: kotlinx.coroutines.Job? = null
    private var lastDevToolsRefreshAtElapsedMillis = 0L
    private var cachedRecentExitSummary: String? = null
    private var recentExitLoadedAtElapsedMillis = 0L
    private var pendingAndroidInstallId: String? = null
    private var pendingAndroidInstallLaunch = false
    private var androidLaunchAtMillis: Long? = null
    @Volatile private var setupCompletionHandled: Boolean = false
    @Volatile private var githubAuthProcess: Process? = null
    private var githubAuthJob: kotlinx.coroutines.Job? = null
    @Volatile private var lastOpenedAntigravityAuthUrl: String? = null
    private var activeRuntimeRequest: RuntimeRetryRequest? = null
    private var transportRetryAttempts: Int = 0
    private var transportRetryGeneration: Long = 0
    private var transportRetryJob: kotlinx.coroutines.Job? = null
    private var autoPromptTickerJob: kotlinx.coroutines.Job? = null
    private var orchestrationJob: kotlinx.coroutines.Job? = null
    /**
     * The engine that owns the CURRENT plan. Reusing one instance is what makes the file-lock
     * registry and the agent message bus live for the whole plan instead of one step; it is replaced
     * only when a new plan is built, never per step.
     */
    private var orchestrationEngine: OrchestratorEngine? = null
    private var orchestrationEngineKey: String? = null
    /** Agent/task currently owned by the orchestration (used to stop exactly that bridge). */
    @Volatile private var orchestrationActiveAgentId: String? = null
    @Volatile private var orchestrationActiveTaskId: String? = null
    /** Oneshot waiter for the orchestration approval card. */
    @Volatile private var orchestrationApprovalWaiter: CompletableDeferred<Boolean>? = null
    private var transportRetryWaiting: Boolean = false
    private var transportRetryingFromSessionId: String? = null
    private val pendingFollowUps = java.util.ArrayDeque<QueuedFollowUp>()
    @Volatile private var steeringToFollowUp: Boolean = false
    // Tracks a coding-agent auto-prompt run so the shared session-completion path can finalize its
    // history entry without introducing a parallel session manager.
    private var activeAutoPromptRunId: String? = null
    private var activeAutoPromptStartedAt: Long = 0L
    private val failedApiKeyIds = mutableSetOf<String>()
    private val folderMetadataCache = java.util.concurrent.ConcurrentHashMap<String, FolderMetadata>()
    private val folderCountsInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    // Writes are drained into a per-chat batch below so rapid activity frames do not
    // serialize hundreds of obsolete snapshots.
    private val transcriptWrites = Channel<TranscriptWrite>(Channel.UNLIMITED)
    private val initialAgentKind = AgentKind.fromStored(preferences.agentKind)
    private val initialPrimaryAgentKind = preferences.primaryAgentKind
        .takeIf(String::isNotBlank)
        ?.let(AgentKind::fromStored)
        ?: initialAgentKind
    private val antigravityAuthController = AntigravityAuthController(
        application,
        preferences.antigravitySignedIn,
        preferences.antigravityAccountEmail,
    ) { signedIn, email ->
        preferences.antigravitySignedIn = signedIn
        preferences.antigravityAccountEmail = email.orEmpty()
        if (!signedIn) preferences.clearAgentConversations(AgentKind.ANTIGRAVITY)
    }
    private val _state = MutableStateFlow(
        AppUiState(
            startupMessage = str(R.string.vm_checking_device),
            onboardingComplete = preferences.onboardingComplete,
            backgroundSetupComplete = preferences.backgroundSetupComplete,
            initialLanguageSelected = preferences.initialLanguageSelected,
            signingCloud = SigningCloudUiState(config = cloudConfig(), providers = CloudStorageRegistry.list()),
            agentKind = initialAgentKind,
            primaryAgentKind = initialPrimaryAgentKind,
            provider = preferences.loadProvider(vault, initialAgentKind),
            activeApiKeyName = vault.list(preferences.loadProvider(vault, initialAgentKind).keyId)
                .firstOrNull(ApiKeyInfo::isActive)?.name,
            antigravityAuth = AntigravityAuthState(
                status = if (preferences.antigravitySignedIn) AntigravityAuthStatus.SIGNED_IN else AntigravityAuthStatus.SIGNED_OUT,
                message = preferences.antigravityAccountEmail.takeIf(String::isNotBlank)?.let { str(R.string.vm_connected_as, it) },
                accountEmail = preferences.antigravityAccountEmail.takeIf(String::isNotBlank),
            ),
            antigravityModel = preferences.antigravityModel,
            antigravityEffort = preferences.antigravityEffort,
            // Cached list so the picker is usable immediately after a restart.
            antigravityModels = preferences.antigravityModels,
            themeMode = runCatching { com.mobileharness.code.ui.theme.AppThemeMode.valueOf(preferences.themeMode.uppercase()) }
                .getOrDefault(com.mobileharness.code.ui.theme.AppThemeMode.DARK),
            dynamicColorEnabled = preferences.dynamicColorEnabled,
            languageCode = preferences.languageCode,
            projects = preferences.loadProjects(),
            githubAuthStatus = GitHubAuthStatus.DISCONNECTED,
            githubLogin = preferences.githubLogin.takeIf(String::isNotBlank),
            gitProviders = listOf(GitProviderId.GITEA, GitProviderId.ONEDEV).associate { id ->
                val config = preferences.loadGitProviderConfig(id)
                id to GitProviderState(
                    authStatus = if (vault.contains(id.stableId)) GitProviderAuthStatus.CONNECTED else GitProviderAuthStatus.DISCONNECTED,
                    host = config.host,
                    login = config.login.takeIf(String::isNotBlank),
                )
            },
            selectedDevStacks = preferences.selectedDevStacks.mapNotNull { name ->
                runCatching { DevStack.valueOf(name) }.getOrNull()
            }.toSet() + DevStack.WEB,
            // Only people updating from an earlier version get the dialog; a new install has nothing "new".
            showWhatsNew = preferences.onboardingComplete && preferences.whatsNewSeenVersionCode < BuildConfig.VERSION_CODE,
            backupFeatureSeen = preferences.backupFeatureSeen,
            accountUsername = accountManager.username,
            accountCreatedAtMillis = accountManager.createdAtMillis,
            accountLastBackupMillis = accountManager.lastBackupMillis,
            gradleMemoryAuto = preferences.gradleMemoryAuto,
            gradleMaxHeapMb = preferences.gradleMaxHeapMb,
            gradleMaxMetaspaceMb = preferences.gradleMaxMetaspaceMb,
            gradleDeviceRamMb = GradleMemory.deviceRamMb(application),
            gradleEffectiveHeapMb = GradleMemory.resolve(application, preferences).maxHeapMb,
            gradleEffectiveMetaspaceMb = GradleMemory.resolve(application, preferences).maxMetaspaceMb,
            serverSyncConfig = loadServerSyncConfig().copy(dukoiToken = ""),
            serverSyncDukoiTokenConfigured = loadServerSyncConfig().dukoiToken.isNotBlank(),
            sidekickFloatingButton = preferences.sidekickFloatingButton,
            sidekickFabOffset = preferences.sidekickFabOffset,
            sidekickUseCustomProvider = preferences.sidekickUseCustomProvider,
            sidekickBackgroundResearch = preferences.sidekickBackgroundResearch,
            sidekickResearchSources = preferences.sidekickResearchSources,
            sidekickProvider = loadSidekickProvider(),
            sidekickFallbackEnabled = preferences.sidekickFallbackEnabled,
            sidekickFallbackModel = preferences.sidekickFallbackModel,
            localModelEnabled = preferences.localModelEnabled,
            localModelBaseUrl = preferences.localModelBaseUrl,
            localModelName = preferences.localModelName,
            agentRotationEnabled = preferences.agentRotationEnabled,
            agentRotationMaxAttempts = preferences.agentRotationMaxAttempts,
            ecoModeEnabled = preferences.ecoModeEnabled,
            autoPromptEnabled = preferences.autoPromptEnabled,
            autoPromptSystemEnabled = preferences.autoPromptSystemEnabled,
            autoPromptTasks = schedulerStore.snapshot(),
            autoPromptHistory = autoPromptHistory.snapshot(),
            tokenOptimizationConfig = preferences.tokenOptimizationConfig,
            tokenBudget = preferences.tokenBudget,
            tokenPricingOverrides = preferences.tokenPricingOverrides,
            tokenUsageEntries = tokenUsageStore.load(),
            tokenCompactionSaved = preferences.tokenCompactionSaved,
            tokenModelChoiceSaved = preferences.tokenModelChoiceSaved,
            tokenPricingUpdatedAtMillis = preferences.tokenPricingUpdatedAtMillis,
            contextWindowOverrides = preferences.contextWindowOverrides,
            contextWindowLearned = preferences.contextWindowLearned,
            mcpServers = preferences.loadMcpServers(),
            ragEnabled = preferences.ragEnabled,
            ragDocuments = preferences.loadRagDocuments(),
            workspaceToolsEnabled = preferences.workspaceToolsEnabled,
            skillsEnabled = preferences.skillsEnabled,
            skills = preferences.loadSkills(),
            installedSkills = preferences.loadInstalledSkills(),
            installedPlugins = preferences.loadInstalledPlugins(),
            voiceSettings = preferences.voiceSettings,
            sshProfiles = preferences.loadSshProfiles(),
            vpsRecords = vpsStore.all(),
            inviteCode = preferences.inviteCode.ifBlank {
                InviteCode.generate().also { preferences.inviteCode = it }
            },
            redeemedInviteCode = preferences.redeemedInviteCode,
            inviteShareCount = preferences.inviteShareCount,
            hookRules = preferences.loadHookRules(),
            workspaceGroups = preferences.loadWorkspaceGroups(),
            workspaceGrants = preferences.loadWorkspaceGrants(),
            lspServers = preferences.loadLspServers(),
            testingHistory = preferences.loadTestingHistory(),
            orchestration = run {
                val (goal, loadedTasks) = preferences.loadOrchestrationPlan()
                // A task persisted as RUNNING can never still be running after a restart: nothing
                // survived to drive it. Reclassify it fail-closed (FAILED + reason) and persist the
                // corrected plan, otherwise it would stay RUNNING forever and wedge the plan.
                val tasks = OrchestrationResume.reclassifyInterrupted(loadedTasks)
                if (OrchestrationResume.hasInterrupted(loadedTasks)) {
                    runCatching { preferences.saveOrchestrationPlan(goal, tasks) }
                }
                OrchestrationUiState(
                    enabled = preferences.orchestratorEnabled,
                    goal = goal,
                    tasks = tasks,
                    tokenOptimization = preferences.tokenOptimizationServiceConfig,
                    taskSpendUsd = preferences.orchestrationTaskSpendUsd,
                    emergencyStopped = PermissionController.emergencyStop.engaged,
                )
            },
            interruptedSessions = interruptedSessionsAtStart,
        ),
    ).also {
        if (!preferences.onboardingComplete) preferences.whatsNewSeenVersionCode = BuildConfig.VERSION_CODE
    }

    fun dismissWhatsNew() {
        preferences.whatsNewSeenVersionCode = BuildConfig.VERSION_CODE
        _state.update { it.copy(showWhatsNew = false) }
    }

    /**
     * Acknowledges an interrupted-session banner. The journal entry itself is preserved (it is
     * already INTERRUPTED, not RUNNING, so it will not be re-flagged on the next launch), only the
     * in-memory banner list shrinks. Resuming the work is always a manual, fail-closed choice made
     * through the normal retry flow — never an automatic re-run of a possibly side-effecting task.
     */
    fun dismissInterruptedSession(sessionId: String) {
        _state.update { current ->
            current.copy(interruptedSessions = current.interruptedSessions.filterNot { it.sessionId == sessionId })
        }
    }

    fun markBackupFeatureSeen() {
        if (_state.value.backupFeatureSeen) return
        preferences.backupFeatureSeen = true
        _state.update { it.copy(backupFeatureSeen = true) }
    }

    /**
     * Loads the Template Library catalog: the bundled fallback first (so the UI is never empty),
     * then the remote catalog when reachable, then the last cached remote catalog. Entries are
     * validated fail-closed by [WebTemplateCatalog]. Called once at startup.
     */
    fun loadTemplateCatalog() {
        if (_state.value.templateCatalogLoading) return
        _state.update { it.copy(templateCatalogLoading = true) }
        viewModelScope.launch {
            val bundled = withContext(Dispatchers.IO) { templateStore.loadCatalog() }
            _state.update { it.copy(templateCatalog = bundled) }
            val remote = withContext(Dispatchers.IO) {
                templateStore.loadRemoteCatalog() ?: templateStore.loadCachedCatalog()
            }
            if (remote != null && remote.isNotEmpty()) {
                _state.update { it.copy(templateCatalog = WebTemplateCatalog.merge(bundled, remote)) }
            }
            val final = _state.value.templateCatalog
            val (bytes, cachedIds) = computeTemplateCacheState(final)
            _state.update { it.copy(templateCatalogLoading = false, templateCacheBytes = bytes, templateCachedIds = cachedIds) }
        }
    }

    /** Re-fetches the remote catalog (user-triggered); keeps the bundled fallback on failure. */
    fun refreshTemplateCatalog() {
        if (_state.value.templateCatalogLoading) return
        _state.update { it.copy(templateCatalogLoading = true) }
        viewModelScope.launch {
            val bundled = withContext(Dispatchers.IO) { templateStore.loadCatalog() }
            val remote = withContext(Dispatchers.IO) {
                templateStore.loadRemoteCatalog() ?: templateStore.loadCachedCatalog()
            }
            if (remote != null && remote.isNotEmpty()) {
                _state.update { it.copy(templateCatalog = WebTemplateCatalog.merge(bundled, remote)) }
            } else {
                _state.update { it.copy(templateCatalog = bundled) }
            }
            val final = _state.value.templateCatalog
            val (bytes, cachedIds) = computeTemplateCacheState(final)
            _state.update { it.copy(templateCatalogLoading = false, templateCacheBytes = bytes, templateCachedIds = cachedIds) }
        }
    }

    /** Deletes a cached remote template from persistent storage and updates the reported size. */
    fun deleteCachedTemplate(template: WebTemplate) {
        viewModelScope.launch {
            val reclaimed = withContext(Dispatchers.IO) { templateStore.deleteCached(template) }
            _state.update {
                it.copy(
                    templateCacheBytes = (it.templateCacheBytes - reclaimed).coerceAtLeast(0L),
                    templateCachedIds = it.templateCachedIds - template.id,
                )
            }
        }
    }

    /** Loads (and caches) a template thumbnail image; returns the local file or null on failure. */
    suspend fun templateThumbnail(url: String): File? = withContext(Dispatchers.IO) {
        templateStore.thumbnail(url)
    }

    /** Recomputes the on-disk size of the cached template archives and which templates are cached. */
    fun refreshTemplateCacheSize() {
        viewModelScope.launch {
            val (bytes, cachedIds) = computeTemplateCacheState(_state.value.templateCatalog)
            _state.update { it.copy(templateCacheBytes = bytes, templateCachedIds = cachedIds) }
        }
    }

    private suspend fun computeTemplateCacheState(catalog: List<WebTemplate>): Pair<Long, Set<String>> {
        val cachedIds = withContext(Dispatchers.IO) {
            catalog.filter { it.isRemote && templateStore.isCached(it) }.map { it.id }.toSet()
        }
        val bytes = withContext(Dispatchers.IO) { templateStore.cachedBytes() }
        return bytes to cachedIds
    }

    /** Creates the local, password-based account. The password is used only to derive a verifier. */
    fun createAccount(username: String, password: String) {
        when (val result = accountManager.create(username, password.toCharArray())) {
            is AccountManager.Result.Success -> _state.update {
                it.copy(
                    accountUsername = result.username,
                    accountCreatedAtMillis = accountManager.createdAtMillis,
                    accountLastBackupMillis = accountManager.lastBackupMillis,
                    accountMessage = null,
                )
            }
            is AccountManager.Result.Error -> _state.update { it.copy(accountMessage = result.message) }
        }
    }

    /** Removes the local account identity. Encrypted backups elsewhere are unaffected. */
    fun signOutAccount() {
        accountManager.signOut()
        _state.update {
            it.copy(accountUsername = "", accountCreatedAtMillis = 0L, accountLastBackupMillis = 0L, accountMessage = null)
        }
    }

    /** Records a completed password-protected backup so the account screen can show the last-backup time. */
    fun markAccountBackedUp() {
        if (!accountManager.hasAccount) return
        accountManager.lastBackupMillis = System.currentTimeMillis()
        _state.update { it.copy(accountLastBackupMillis = accountManager.lastBackupMillis) }
    }

    fun clearAccountMessage() {
        _state.update { it.copy(accountMessage = null) }
    }

    private fun resolveGradleMemoryProfile(): GradleMemoryProfile =
        GradleMemory.resolve(getApplication(), preferences)

    /** Switches the on-device Gradle heap between RAM-derived and a manual override. */
    fun setGradleMemoryAuto(auto: Boolean) {
        preferences.gradleMemoryAuto = auto
        refreshGradleMemoryState()
    }

    /** Applies a manual on-device Gradle heap/metaspace override (MiB). */
    fun setGradleMemoryOverride(heapMb: Int, metaspaceMb: Int) {
        preferences.gradleMemoryAuto = false
        preferences.gradleMaxHeapMb = heapMb.coerceIn(256, 8192)
        preferences.gradleMaxMetaspaceMb = metaspaceMb.coerceIn(64, 2048)
        refreshGradleMemoryState()
    }

    private fun refreshGradleMemoryState() {
        val profile = resolveGradleMemoryProfile()
        _state.update {
            it.copy(
                gradleMemoryAuto = preferences.gradleMemoryAuto,
                gradleMaxHeapMb = preferences.gradleMaxHeapMb,
                gradleMaxMetaspaceMb = preferences.gradleMaxMetaspaceMb,
                gradleEffectiveHeapMb = profile.maxHeapMb,
                gradleEffectiveMetaspaceMb = profile.maxMetaspaceMb,
            )
        }
    }

    /** Loads the opt-in server sync destination. The dukoi token lives in the encrypted vault. */
    fun loadServerSyncConfig(): ServerSyncConfig = ServerSyncConfig(
        enabled = preferences.serverSyncEnabled,
        mode = runCatching { ServerSyncMode.valueOf(preferences.serverSyncMode) }.getOrDefault(ServerSyncMode.SSH),
        sshHost = preferences.serverSyncSshHost,
        sshPort = preferences.serverSyncSshPort,
        sshUser = preferences.serverSyncSshUser,
        sshKeyPath = preferences.serverSyncSshKeyPath,
        sshRemoteDir = preferences.serverSyncSshRemoteDir,
        dukoiBaseUrl = preferences.serverSyncDukoiBaseUrl,
        dukoiToken = vault.get(SYNC_DUKOI_TOKEN_ID) ?: "",
    )

    /** Persists the opt-in server sync destination; an empty dukoi token keeps the stored one. */
    fun saveServerSyncConfig(config: ServerSyncConfig) {
        val storedToken = vault.get(SYNC_DUKOI_TOKEN_ID).orEmpty()
        // The UI never sends a decrypted secret back, so a blank token means "leave the stored
        // token unchanged". Clearing is an explicit action via [clearServerSyncToken].
        val effectiveToken = if (config.dukoiToken.isNotBlank()) config.dukoiToken else storedToken
        preferences.serverSyncEnabled = config.enabled
        preferences.serverSyncMode = config.mode.name
        preferences.serverSyncSshHost = config.sshHost
        preferences.serverSyncSshPort = config.sshPort
        preferences.serverSyncSshUser = config.sshUser
        preferences.serverSyncSshKeyPath = config.sshKeyPath
        preferences.serverSyncSshRemoteDir = config.sshRemoteDir
        preferences.serverSyncDukoiBaseUrl = config.dukoiBaseUrl
        if (effectiveToken.isBlank()) vault.remove(SYNC_DUKOI_TOKEN_ID) else vault.put(SYNC_DUKOI_TOKEN_ID, effectiveToken)
        refreshServerSyncState()
    }

    /** Explicitly removes the stored dukoi.com access token. */
    fun clearServerSyncToken() {
        vault.remove(SYNC_DUKOI_TOKEN_ID)
        refreshServerSyncState()
    }

    private fun refreshServerSyncState() {
        val full = loadServerSyncConfig()
        _state.update {
            it.copy(
                serverSyncConfig = full.copy(dukoiToken = ""),
                serverSyncDukoiTokenConfigured = full.dukoiToken.isNotBlank(),
            )
        }
    }

    // --- Sidekick assistant ---------------------------------------------------------------

    /** Resolves the provider the Sidekick assistant should use (custom override or the agent's). */
    fun loadSidekickProvider(): ProviderProfile {
        val fallback = preferences.loadProvider(vault, initialAgentKind)
        return if (preferences.sidekickUseCustomProvider) {
            preferences.loadSidekickProvider(vault, fallback)
        } else {
            fallback
        }
    }

    fun setSidekickFloatingButton(enabled: Boolean) {
        preferences.sidekickFloatingButton = enabled
        _state.update { it.copy(sidekickFloatingButton = enabled) }
    }

    fun setSidekickUseCustomProvider(enabled: Boolean) {
        preferences.sidekickUseCustomProvider = enabled
        _state.update {
            it.copy(
                sidekickUseCustomProvider = enabled,
                sidekickProvider = loadSidekickProvider(),
            )
        }
    }

    fun setSidekickBackgroundResearch(enabled: Boolean) {
        preferences.sidekickBackgroundResearch = enabled
        _state.update { it.copy(sidekickBackgroundResearch = enabled) }
    }

    fun setSidekickResearchSources(sources: String) {
        preferences.sidekickResearchSources = sources
        _state.update { it.copy(sidekickResearchSources = sources) }
    }

    /** Persists the assistant's independent provider; the API key is reused from the vault. */
    fun saveSidekickProvider(profile: ProviderProfile) {
        preferences.saveSidekickProvider(profile)
        _state.update { it.copy(sidekickProvider = profile) }
    }

    fun setSidekickFallbackEnabled(enabled: Boolean) {
        preferences.sidekickFallbackEnabled = enabled
        _state.update { it.copy(sidekickFallbackEnabled = enabled) }
    }

    fun setSidekickFallbackModel(model: String) {
        preferences.sidekickFallbackModel = model
        _state.update { it.copy(sidekickFallbackModel = model.trim()) }
    }

    fun setLocalModelEnabled(enabled: Boolean) {
        preferences.localModelEnabled = enabled
        _state.update { it.copy(localModelEnabled = enabled) }
    }

    fun setLocalModelBaseUrl(baseUrl: String) {
        preferences.localModelBaseUrl = baseUrl
        _state.update { it.copy(localModelBaseUrl = baseUrl.trim()) }
    }

    fun setLocalModelName(model: String) {
        preferences.localModelName = model
        _state.update { it.copy(localModelName = model.trim()) }
    }

    fun setAgentRotationEnabled(enabled: Boolean) {
        preferences.agentRotationEnabled = enabled
        _state.update { it.copy(agentRotationEnabled = enabled) }
    }

    fun setAgentRotationMaxAttempts(attempts: Int) {
        preferences.agentRotationMaxAttempts = attempts
        _state.update { it.copy(agentRotationMaxAttempts = attempts.coerceIn(1, 8)) }
    }

    fun setEcoMode(enabled: Boolean) {
        preferences.ecoModeEnabled = enabled
        _state.update { it.copy(ecoModeEnabled = enabled) }
    }

    fun setAutoPromptEnabled(enabled: Boolean) {
        preferences.autoPromptEnabled = enabled
        _state.update { it.copy(autoPromptEnabled = enabled) }
    }

    // --- Token & Cost Manager ------------------------------------------------------------

    fun setTokenOptimizationConfig(config: OptimizationConfig) {
        preferences.tokenOptimizationConfig = config
        _state.update { it.copy(tokenOptimizationConfig = config) }
    }

    fun setTokenBudget(budget: BudgetConfig) {
        preferences.tokenBudget = budget
        _state.update { it.copy(tokenBudget = budget) }
    }

    fun setTokenPricingOverrides(overrides: Map<String, ModelPricing>) {
        preferences.tokenPricingOverrides = overrides
        preferences.tokenPricingUpdatedAtMillis = System.currentTimeMillis()
        _state.update {
            it.copy(
                tokenPricingOverrides = overrides,
                tokenPricingUpdatedAtMillis = preferences.tokenPricingUpdatedAtMillis,
            )
        }
    }

    /** Re-reads the usage store (e.g. after a Sidekick completion wrote a new entry). */
    fun reloadTokenUsage() {
        _state.update { it.copy(tokenUsageEntries = tokenUsageStore.load()) }
    }

    fun clearTokenUsage() {
        tokenUsageStore.clear()
        _state.update { it.copy(tokenUsageEntries = emptyList()) }
    }

    /** Records one usage entry (used by direct API calls; Sidekick writes its own store). */
    fun recordTokenUsage(entry: TokenUsageEntry) {
        tokenUsageStore.record(entry)
        _state.update { it.copy(tokenUsageEntries = tokenUsageStore.load()) }
    }

    /**
     * Persists usage reported by an external CLI agent's terminal event (Claude Code `result`,
     * etc.) into the shared Token & Cost Manager store. Relies on the reliability flag carried by
     * the event: ACTUAL when metered, NOT_TRACKED when the CLI does not expose usage. The usage
     * state list is refreshed on the next dashboard open (the screen reloads on entry).
     */
    private fun recordSessionUsage(event: RuntimeEvent.SessionUsage) {
        tokenUsageStore.record(
            TokenUsageEntry(
                timestampMillis = System.currentTimeMillis(),
                providerId = event.providerId,
                model = event.model,
                agent = event.agent,
                usage = event.usage,
                tokensEstimated = event.reliability == Reliability.ESTIMATED,
                latencyMillis = event.durationMillis,
                projectId = event.projectId,
                sessionId = event.sessionId,
                task = event.task,
                source = event.source,
                reportedCostUsd = event.reportedCostUsd,
                reliability = event.reliability,
            ),
        )
    }

    /** Credits optimizer savings into the persisted running counters. */
    fun addTokenSavings(compactionTokens: Long = 0L, modelChoiceTokens: Long = 0L) {
        if (compactionTokens > 0L) preferences.tokenCompactionSaved = preferences.tokenCompactionSaved + compactionTokens
        if (modelChoiceTokens > 0L) preferences.tokenModelChoiceSaved = preferences.tokenModelChoiceSaved + modelChoiceTokens
        _state.update {
            it.copy(
                tokenCompactionSaved = preferences.tokenCompactionSaved,
                tokenModelChoiceSaved = preferences.tokenModelChoiceSaved,
            )
        }
    }

    fun resetTokenSavings() {
        preferences.tokenCompactionSaved = 0L
        preferences.tokenModelChoiceSaved = 0L
        _state.update { it.copy(tokenCompactionSaved = 0L, tokenModelChoiceSaved = 0L) }
    }

    /** Sets (or clears, when maxTokens <= 0) a user override for a model's context window. */
    fun setContextWindowOverride(providerId: String, model: String, maxTokens: Long) {
        val key = ContextWindowCatalog.key(providerId, model)
        val overrides = preferences.contextWindowOverrides.toMutableMap()
        if (maxTokens > 0L) overrides[key] = maxTokens else overrides.remove(key)
        preferences.contextWindowOverrides = overrides
        _state.update { it.copy(contextWindowOverrides = overrides) }
    }

    fun resetContextWindowOverrides() {
        preferences.contextWindowOverrides = emptyMap()
        _state.update { it.copy(contextWindowOverrides = emptyMap()) }
    }

    /**
     * Learns a model's context limit from an explicit provider overflow error. Only confident,
     * numeric "maximum is N tokens" messages update the learned map; ambiguous errors are ignored
     * and never mutate state.
     */
    fun learnContextLimit(providerId: String, model: String, errorText: String) {
        val evidence = ContextLimitLearner.parseOverflow(errorText) ?: return
        if (!evidence.confident || evidence.observedMaxTokens == null) return
        val key = ContextWindowCatalog.key(providerId, model)
        val learned = preferences.contextWindowLearned
        val existing = learned[key]
        if (!ContextLimitLearner.shouldUpdateLearned(evidence, existing)) return
        val updated = learned.toMutableMap().also { it[key] = evidence.observedMaxTokens }
        preferences.contextWindowLearned = updated
        _state.update { it.copy(contextWindowLearned = updated) }
    }

    // --- Auto Prompt Library (scheduled/manual prompt library) ----------------------------

    fun setAutoPromptSystemEnabled(enabled: Boolean) {
        preferences.autoPromptSystemEnabled = enabled
        _state.update { it.copy(autoPromptSystemEnabled = enabled) }
    }

    // --- Voice (STT/TTS + Live Mode) ---------------------------------------------------

    fun setVoiceSettings(settings: VoiceSettings) {
        preferences.voiceSettings = settings
        _state.update { it.copy(voiceSettings = settings) }
    }

    /** Reads a voice API key from the encrypted vault under a per-provider slot. */
    fun getVoiceApiKey(kind: VoiceProviderKind): String? = vault.get(voiceKeyId(kind))

    /** Stores a voice API key in the encrypted vault under a per-provider slot. */
    fun setVoiceApiKey(kind: VoiceProviderKind, key: String) {
        if (key.isBlank()) vault.remove(voiceKeyId(kind)) else vault.put(voiceKeyId(kind), key.trim())
    }

    private fun voiceKeyId(kind: VoiceProviderKind): String = "voice-" + kind.name.lowercase()

    /** Hands a Live Mode task brief to the coding agent in the active project. */
    fun runLiveModeTask(brief: String) {
        val project = _state.value.activeProject ?: _state.value.projects.firstOrNull()
        if (project == null) {
            _state.update { it.copy(toastMessage = str(R.string.autoprompt_no_project)) }
            return
        }
        openProject(project)
        sendPrompt(brief)
    }

    /** Creates or updates an auto prompt. Returns false (and does not persist) when it fails policy. */
    fun saveAutoPromptTask(task: ScheduledTask): Boolean {
        val ok = schedulerStore.upsert(task)
        if (ok) _state.update { it.copy(autoPromptTasks = schedulerStore.snapshot()) }
        return ok
    }

    fun deleteAutoPromptTask(id: String) {
        schedulerStore.remove(id)
        autoPromptHistory.clearFor(id)
        _state.update { it.copy(autoPromptTasks = schedulerStore.snapshot(), autoPromptHistory = autoPromptHistory.snapshot()) }
    }

    fun duplicateAutoPromptTask(id: String) {
        schedulerStore.duplicate(id)
        _state.update { it.copy(autoPromptTasks = schedulerStore.snapshot()) }
    }

    fun setAutoPromptTaskEnabled(id: String, enabled: Boolean) {
        schedulerStore.setEnabled(id, enabled)
        _state.update { it.copy(autoPromptTasks = schedulerStore.snapshot()) }
    }

    fun reorderAutoPromptTasks(ids: List<String>) {
        schedulerStore.reorder(ids)
        _state.update { it.copy(autoPromptTasks = schedulerStore.snapshot()) }
    }

    fun clearAutoPromptHistory(id: String) {
        autoPromptHistory.clearFor(id)
        _state.update { it.copy(autoPromptHistory = autoPromptHistory.snapshot()) }
    }

    /**
     * Manual RUN: an explicit user action. It always runs the prompt regardless of the master or
     * per-prompt switch, but refuses while another task is already running (double-run guard) or
     * when the same prompt is already in flight.
     */
    fun runAutoPromptNow(id: String) {
        val task = schedulerStore.get(id) ?: return
        val state = _state.value
        if (state.isRunning || state.projectTerminalRunning || state.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.autoprompt_busy)) }
            return
        }
        if (task.id in state.autoPromptRunningIds) {
            _state.update { it.copy(toastMessage = str(R.string.autoprompt_already_running)) }
            return
        }
        launchAutoPrompt(task)
    }

    /**
     * Scheduler entry point (called only by the Android scheduling layer). Honors the master and
     * per-prompt switches and the Eco Mode quiet-hour gate before running.
     */
    fun runScheduledAutoPrompt(id: String) {
        val task = schedulerStore.get(id) ?: return
        if (!AutoPromptPolicy.shouldSchedule(task, _state.value.autoPromptSystemEnabled, preferences.ecoModeEnabled, hourOfDay())) return
        val state = _state.value
        if (state.isRunning || state.projectTerminalRunning || state.androidBuildRunning) return
        if (task.id in state.autoPromptRunningIds) return
        launchAutoPrompt(task)
    }

    private fun hourOfDay(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)

    private fun launchAutoPrompt(task: ScheduledTask) {
        when (task.agentKind) {
            "sidekick" -> launchSidekickAutoPrompt(task)
            "claude", "deepseek", "antigravity" -> launchCodingAgentAutoPrompt(task)
            else -> Unit // reminder/timer are not runnable here
        }
    }

    private fun launchSidekickAutoPrompt(task: ScheduledTask) {
        val run = PromptRun(
            id = java.util.UUID.randomUUID().toString(),
            promptId = task.id,
            startedAtMillis = System.currentTimeMillis(),
            agentKind = task.agentKind,
            providerId = task.providerId,
            model = task.model,
            status = PromptRunStatus.RUNNING,
        )
        autoPromptHistory.record(run)
        schedulerStore.touchLastRun(task.id, run.startedAtMillis, PromptRunStatus.RUNNING)
        _state.update {
            it.copy(
                autoPromptTasks = schedulerStore.snapshot(),
                autoPromptHistory = autoPromptHistory.snapshot(),
                autoPromptRunningIds = it.autoPromptRunningIds + task.id,
            )
        }
        viewModelScope.launch {
            val finishedAt = System.currentTimeMillis()
            try {
                val result = sidekickEngine.ask(task.prompt)
                finalizeAutoPromptRun(task.id, run.id, finishedAt, PromptRunStatus.SUCCESS, result.text, "")
            } catch (t: Throwable) {
                finalizeAutoPromptRun(task.id, run.id, finishedAt, PromptRunStatus.FAILED, "", safeError(t))
            }
        }
    }

    private fun launchCodingAgentAutoPrompt(task: ScheduledTask) {
        val kind = when (task.agentKind) {
            "claude" -> AgentKind.CLAUDE_CODE
            "deepseek" -> AgentKind.DEEPSEEK_HARNESS
            "antigravity" -> AgentKind.ANTIGRAVITY
            else -> return
        }
        val project = _state.value.projects.firstOrNull { it.id == task.projectId }
            ?: _state.value.activeProject
        if (project == null) {
            _state.update { it.copy(toastMessage = str(R.string.autoprompt_no_project)) }
            return
        }
        val run = PromptRun(
            id = java.util.UUID.randomUUID().toString(),
            promptId = task.id,
            startedAtMillis = System.currentTimeMillis(),
            agentKind = task.agentKind,
            providerId = task.providerId,
            model = task.model,
            status = PromptRunStatus.RUNNING,
        )
        autoPromptHistory.record(run)
        schedulerStore.touchLastRun(task.id, run.startedAtMillis, PromptRunStatus.RUNNING)
        _state.update {
            it.copy(
                autoPromptTasks = schedulerStore.snapshot(),
                autoPromptHistory = autoPromptHistory.snapshot(),
                autoPromptRunningIds = it.autoPromptRunningIds + task.id,
            )
        }
        activeAutoPromptRunId = run.id
        activeAutoPromptStartedAt = run.startedAtMillis
        selectAgent(kind)
        applyAutoPromptProvider(task)
        openProject(project)
        sendPrompt(task.prompt)
    }

    private fun finalizeAutoPromptRun(promptId: String, runId: String, finishedAt: Long, status: PromptRunStatus, result: String, error: String) {
        autoPromptHistory.update(runId) { run ->
            run.copy(finishedAtMillis = finishedAt, status = status, resultText = result, errorText = error)
        }
        schedulerStore.touchLastRun(promptId, finishedAt, status)
        _state.update {
            it.copy(
                autoPromptTasks = schedulerStore.snapshot(),
                autoPromptHistory = autoPromptHistory.snapshot(),
                autoPromptRunningIds = it.autoPromptRunningIds - promptId,
            )
        }
    }

    private fun safeError(t: Throwable): String = (t.message ?: t.javaClass.simpleName).take(4_000)

    /** Finalizes the coding-agent auto-prompt run whose session just completed or failed. */
    private fun finalizeActiveAutoPromptRun(event: RuntimeEvent) {
        val runId = activeAutoPromptRunId ?: return
        activeAutoPromptRunId = null
        val promptId = autoPromptHistory.snapshot().firstOrNull { it.id == runId }?.promptId ?: return
        val finishedAt = System.currentTimeMillis()
        val status = if (event is RuntimeEvent.SessionCompleted) PromptRunStatus.SUCCESS else PromptRunStatus.FAILED
        val result = if (event is RuntimeEvent.SessionCompleted) {
            _state.value.messages.lastOrNull { !it.fromUser }?.text.orEmpty()
        } else {
            ""
        }
        val error = if (event is RuntimeEvent.SessionFailed) event.reason else ""
        autoPromptHistory.update(runId) { run ->
            run.copy(finishedAtMillis = finishedAt, status = status, resultText = result.take(8_000), errorText = error.take(4_000))
        }
        schedulerStore.touchLastRun(promptId, activeAutoPromptStartedAt, status)
        _state.update {
            it.copy(
                autoPromptTasks = schedulerStore.snapshot(),
                autoPromptHistory = autoPromptHistory.snapshot(),
                autoPromptRunningIds = it.autoPromptRunningIds - promptId,
            )
        }
    }

    /**
     * Applies a per-task provider/model override to the active agent in-memory only (never
     * persisted), so the run uses the chosen provider without permanently changing the agent's
     * saved configuration.
     */
    private fun applyAutoPromptProvider(task: ScheduledTask) {
        val providerId = task.providerId.trim()
        if (providerId.isBlank() && task.model.isBlank()) return
        val catalog = AiProviderCatalog.byId(providerId)
        val profile = if (catalog != null) {
            ProviderProfile(
                kind = ProviderKind.CUSTOM,
                baseUrl = catalog.baseUrl,
                model = task.model.trim().ifBlank { catalog.defaultModel },
                providerId = catalog.id,
                dshApi = catalog.dshApi ?: "anthropic-messages",
            )
        } else {
            _state.value.provider.copy(model = task.model.trim().ifBlank { _state.value.provider.model })
        }
        val effective = profile.copy(hasSecret = vault.contains(profile.keyId))
        _state.update { it.copy(provider = effective) }
        refreshActiveApiKey(profile.keyId)
    }

    // --- Share & Invite (local scaffolding for the "soon" crypto rewards) ----------------
    /** Records a share/copy action in the local referral counter. */
    fun recordInviteShare() {
        val next = preferences.inviteShareCount + 1
        preferences.inviteShareCount = next
        _state.update { it.copy(inviteShareCount = next) }
    }

    /** Validates and binds a friend's invite code (one-time, local-only). */
    fun redeemInviteCode(raw: String) {
        if (_state.value.redeemedInviteCode.isNotBlank()) {
            _state.update { it.copy(inviteRedeemMessage = str(R.string.invite_redeem_already)) }
            return
        }
        if (!InviteCode.isValid(raw)) {
            _state.update { it.copy(inviteRedeemMessage = str(R.string.invite_redeem_invalid)) }
            return
        }
        if (InviteCode.isSelfReferral(raw, _state.value.inviteCode)) {
            _state.update { it.copy(inviteRedeemMessage = str(R.string.invite_redeem_self)) }
            return
        }
        val normalized = InviteCode.normalize(raw)
        preferences.redeemedInviteCode = normalized
        _state.update {
            it.copy(
                redeemedInviteCode = normalized,
                inviteRedeemMessage = str(R.string.invite_redeem_success),
            )
        }
    }

    fun clearInviteRedeemMessage() {
        _state.update { it.copy(inviteRedeemMessage = null) }
    }

    // --- Document base (RAG, Faza 4) -------------------------------------------------------
    fun setRagEnabled(enabled: Boolean) {
        preferences.ragEnabled = enabled
        _state.update { it.copy(ragEnabled = enabled) }
    }

    /** Adds or replaces a document in the assistant's document base, then reloads the list. */
    fun saveRagDocument(document: RagDocument) {
        val updated = _state.value.ragDocuments
            .filterNot { it.id == document.id }
            .plus(document)
        preferences.saveRagDocuments(updated)
        _state.update { it.copy(ragDocuments = preferences.loadRagDocuments()) }
    }

    fun deleteRagDocument(id: String) {
        val updated = _state.value.ragDocuments.filterNot { it.id == id }
        preferences.saveRagDocuments(updated)
        _state.update { it.copy(ragDocuments = updated) }
    }

    // --- Workspace tools & skills (Faza C) -------------------------------------------------
    fun setWorkspaceToolsEnabled(enabled: Boolean) {
        preferences.workspaceToolsEnabled = enabled
        _state.update { it.copy(workspaceToolsEnabled = enabled) }
    }

    fun setSkillsEnabled(enabled: Boolean) {
        preferences.skillsEnabled = enabled
        _state.update { it.copy(skillsEnabled = enabled) }
    }

    /** Toggles a single skill without changing the other stored skills. */
    fun setSkillEnabled(id: String, enabled: Boolean) {
        val updated = _state.value.skills.map { if (it.id == id) it.copy(enabled = enabled) else it }
        preferences.saveSkills(updated)
        _state.update { it.copy(skills = updated) }
    }

    // --- Advanced SKILL.md skills + plugins (Faza 2) ----------------------------------------
    private fun reloadInstalled() {
        _state.update { it.copy(installedSkills = advancedSkills.list(), installedPlugins = pluginRegistry.snapshot()) }
    }

    /** Installs a skill from a local directory (with a SKILL.md). */
    fun installSkillFromDirectory(sourceDir: java.io.File, sourceRef: String = "local") {
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching { advancedSkills.installFromDir(sourceDir, sourceRef) }
                    .fold(
                        onSuccess = { str(R.string.skills_installed, it.name) },
                        onFailure = { str(R.string.skills_install_failed, it.message ?: "unknown") },
                    )
            }
            _state.update { it.copy(skillsPluginsMessage = message) }
            reloadInstalled()
        }
    }

    /** Installs skills from a ZIP archive. */
    fun installSkillFromZip(zip: java.io.File, sourceRef: String = "zip") {
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching { advancedSkills.installFromZip(zip, sourceRef) }
                    .fold(
                        onSuccess = { str(R.string.skills_zip_installed, it.size) },
                        onFailure = { str(R.string.skills_install_failed, it.message ?: "unknown") },
                    )
            }
            _state.update { it.copy(skillsPluginsMessage = message) }
            reloadInstalled()
        }
    }

    fun setInstalledSkillEnabled(id: String, enabled: Boolean) {
        advancedSkills.setEnabled(id, enabled)
        reloadInstalled()
    }

    fun updateInstalledSkillTags(id: String, tags: List<String>) {
        advancedSkills.updateTags(id, tags)
        reloadInstalled()
    }

    fun deleteInstalledSkill(id: String) {
        advancedSkills.remove(id)
        reloadInstalled()
    }

    /** Installs (or replaces) a plugin into the in-memory registry. */
    fun installPlugin(plugin: Plugin): Boolean {
        val ok = pluginRegistry.install(plugin)
        if (ok) reloadInstalled()
        return ok
    }

    /** Installs a plugin from a raw plugin.json manifest string. */
    fun installPluginFromJson(json: String): Boolean {
        val manifest = PluginCodec.decodeManifest(json) ?: run {
            _state.update { it.copy(skillsPluginsMessage = str(R.string.skills_install_failed, "invalid manifest")) }
            return false
        }
        val plugin = Plugin(
            manifest = manifest,
            source = com.mobileharness.code.plugins.PluginSource.ZIP,
            sourceRef = "inline-json",
            installPath = manifest.id,
        )
        val ok = pluginRegistry.install(plugin)
        if (ok) reloadInstalled()
        return ok
    }

    /** Adapts a foreign plugin directory (Claude Code/Codex/Cursor/Gemini/generic) into the internal format. */
    fun adaptPluginFromDirectory(path: String) {
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching {
                    val adapted = com.mobileharness.code.plugins.PluginFormats.adapt(java.io.File(path))
                    val ok = pluginRegistry.install(
                        Plugin(adapted.manifest, com.mobileharness.code.plugins.PluginSource.GITHUB, path, adapted.manifest.id),
                    )
                    if (ok) {
                        str(R.string.skills_installed, adapted.manifest.name) +
                            if (adapted.warnings.isNotEmpty()) " · ${adapted.warnings.first()}" else ""
                    } else {
                        str(R.string.skills_install_failed, "manifest rejected")
                    }
                }.fold(
                    onSuccess = { it },
                    onFailure = { str(R.string.skills_install_failed, it.message ?: "unknown") },
                )
            }
            _state.update { it.copy(skillsPluginsMessage = message) }
            reloadInstalled()
        }
    }

    fun setPluginEnabled(id: String, enabled: Boolean) {
        pluginRegistry.setEnabled(id, enabled)
        reloadInstalled()
    }

    fun deletePlugin(id: String) {
        pluginRegistry.remove(id)
        reloadInstalled()
    }

    fun clearSkillsPluginsMessage() {
        _state.update { it.copy(skillsPluginsMessage = null) }
    }

    // --- Phase 6: hooks, workspace management, LSP, testing, orchestration -----------------

    fun saveHookRule(rule: HookRule) {
        val current = _state.value.hookRules
        val updated = if (current.any { it.id == rule.id }) current.map { if (it.id == rule.id) rule else it } else current + rule
        preferences.saveHookRules(updated)
        _state.update { it.copy(hookRules = updated) }
    }

    fun deleteHookRule(id: String) {
        val updated = _state.value.hookRules.filterNot { it.id == id }
        preferences.saveHookRules(updated)
        _state.update { it.copy(hookRules = updated) }
    }

    fun setHookRuleEnabled(id: String, enabled: Boolean) {
        val updated = _state.value.hookRules.map { if (it.id == id) it.copy(enabled = enabled) else it }
        preferences.saveHookRules(updated)
        _state.update { it.copy(hookRules = updated) }
    }

    fun addWorkspaceGroup(group: WorkspaceGroup) {
        val current = _state.value.workspaceGroups
        val updated = if (current.any { it.id == group.id }) current.map { if (it.id == group.id) group else it } else current + group
        preferences.saveWorkspaceGroups(updated)
        _state.update { it.copy(workspaceGroups = updated) }
    }

    fun deleteWorkspaceGroup(id: String) {
        val updated = _state.value.workspaceGroups.filterNot { it.id == id }
        preferences.saveWorkspaceGroups(updated)
        _state.update { it.copy(workspaceGroups = updated) }
    }

    fun addWorkspaceGrant(grant: WorkspaceGrant) {
        val current = _state.value.workspaceGrants
        val updated = if (current.any { it.id == grant.id }) current.map { if (it.id == grant.id) grant else it } else current + grant
        preferences.saveWorkspaceGrants(updated)
        _state.update { it.copy(workspaceGrants = updated) }
    }

    fun deleteWorkspaceGrant(id: String) {
        val updated = _state.value.workspaceGrants.filterNot { it.id == id }
        preferences.saveWorkspaceGrants(updated)
        _state.update { it.copy(workspaceGrants = updated) }
    }

    fun saveLspServer(server: LspServerDefinition) {
        val current = _state.value.lspServers
        val updated = if (current.any { it.name == server.name }) current.map { if (it.name == server.name) server else it } else current + server
        preferences.saveLspServers(updated)
        _state.update { it.copy(lspServers = updated) }
    }

    fun deleteLspServer(name: String) {
        val updated = _state.value.lspServers.filterNot { it.name == name }
        preferences.saveLspServers(updated)
        _state.update { it.copy(lspServers = updated) }
    }

    fun setLspServerEnabled(name: String, enabled: Boolean) {
        val updated = _state.value.lspServers.map { if (it.name == name) it.copy(enabled = enabled) else it }
        preferences.saveLspServers(updated)
        _state.update { it.copy(lspServers = updated) }
    }

    fun clearTestingHistory() {
        preferences.saveTestingHistory(emptyList())
        _state.update { it.copy(testingHistory = emptyList()) }
    }

    /** Toggles the optional Orchestrator Mode (default OFF; Standard Mode is never routed through it). */
    fun setOrchestratorEnabled(enabled: Boolean) {
        preferences.orchestratorEnabled = enabled
        _state.update { it.copy(orchestration = it.orchestration.copy(enabled = enabled)) }
    }

    /** Updates the optional central Token Optimization service config (master + sub-switches). */
    fun updateTokenOptimization(transform: (TokenOptimizationServiceConfig) -> TokenOptimizationServiceConfig) {
        val updated = transform(_state.value.orchestration.tokenOptimization)
        preferences.tokenOptimizationServiceConfig = updated
        _state.update { it.copy(orchestration = it.orchestration.copy(tokenOptimization = updated)) }
    }

    /** Decomposes a goal into a plan and persists it (no agent is launched yet). */
    fun planOrchestration(goal: String) {
        stopOrchestrationRun()
        val plan = TaskPlanner.decompose(goal)
        if (plan.validationError != null) {
            _state.update {
                it.copy(orchestration = it.orchestration.copy(goal = goal, tasks = emptyList(), message = plan.validationError, lastResult = null, lastError = null))
            }
            return
        }
        preferences.saveOrchestrationPlan(goal, plan.tasks)
        // A new plan starts a fresh per-task spend window and a fresh engine (new locks/bus).
        orchestrationEngine = null
        orchestrationEngineKey = null
        preferences.orchestrationTaskSpendUsd = 0.0
        _state.update {
            it.copy(
                orchestration = OrchestrationUiState(
                    enabled = it.orchestration.enabled,
                    goal = goal,
                    tasks = plan.tasks,
                    message = null,
                    tokenOptimization = it.orchestration.tokenOptimization,
                    taskSpendUsd = 0.0,
                ),
            )
        }
    }

    /**
     * Runs the next ready orchestration step with a *real* agent: assigns it, marks it running,
     * acquires its file locks, launches the actual executor (Sidekick in-process, or the existing
     * RuntimeBridge for CLI agents) and records the real result/failure. This replaces the previous
     * simulation. The plan is persisted after each step so it can be resumed across restarts.
     */
    fun advanceOrchestration() {
        val current = _state.value.orchestration
        if (!current.enabled) {
            _state.update { it.copy(orchestration = it.orchestration.copy(message = "Orchestrator is OFF. Enable it to run tasks.")) }
            return
        }
        if (current.tasks.isEmpty() || current.done) return
        if (orchestrationJob?.isActive == true) return
        if (PermissionController.emergencyStop.engaged) {
            _state.update {
                it.copy(
                    orchestration = it.orchestration.copy(
                        emergencyStopped = true,
                        message = "Emergency stop is engaged. Release it before running any agent.",
                    ),
                )
            }
            return
        }
        // One engine per plan: the file-lock registry and the agent message bus must live for the
        // whole plan, not for a single step (a per-step engine silently dropped both).
        val engine = engineFor(current.goal, current.tasks)
        val executors = buildOrchestrationExecutors() ?: run {
            _state.update { it.copy(orchestration = it.orchestration.copy(message = "Open a project to run orchestration tasks.")) }
            return
        }
        // The optional central Token Optimization service is built per step from the current
        // preferences and a fresh ledger. When its master switch is OFF every operation is a no-op,
        // so the orchestrator behaves exactly as before.
        val optimization = TokenOptimizationService(
            config = preferences.tokenOptimizationServiceConfig,
            ledger = SavingsLedger(),
        )
        val budgetConfig = preferences.tokenBudget
        val spendProvider = { computeOrchestrationSpendSnapshot() }
        val runner = OrchestratorRunner(
            engine, executors, DefaultAgentProfiles.PROFILES,
            optimization = optimization,
            budgetConfig = budgetConfig,
            spendProvider = spendProvider,
            onAgentActivity = { taskId, agentId, active ->
                if (active) {
                    orchestrationActiveTaskId = taskId
                    orchestrationActiveAgentId = agentId
                } else {
                    orchestrationActiveTaskId = null
                    orchestrationActiveAgentId = null
                }
                _state.update { ui ->
                    val running = if (active) {
                        ui.orchestration.runningAgentIds + agentId
                    } else {
                        ui.orchestration.runningAgentIds - agentId
                    }
                    ui.copy(
                        orchestration = ui.orchestration.copy(
                            runningAgentIds = running,
                            activeTaskId = taskId.takeIf { active },
                        ),
                    )
                }
            },
        )
        orchestrationJob = viewModelScope.launch {
            _state.update { it.copy(orchestration = it.orchestration.copy(running = true, message = null)) }
            try {
                val spendBefore = totalSpendUsd()
                val result = runner.step(ExecutionContext(goal = current.goal))
                persistOrchestration(engine)
                // Attribute this step's real (metered/estimated) spend delta to the per-task budget.
                val spendAfter = totalSpendUsd()
                val stepDelta = (spendAfter - spendBefore).coerceAtLeast(0.0)
                val newTaskSpend = (current.taskSpendUsd + stepDelta).coerceAtLeast(0.0)
                preferences.orchestrationTaskSpendUsd = newTaskSpend
                // Flush the ledger's estimated savings into the persisted running counters.
                val (compactionTokens, modelChoiceTokens) = optimization.ledger.drain()
                if (compactionTokens > 0L || modelChoiceTokens > 0L) {
                    addTokenSavings(compactionTokens, modelChoiceTokens)
                }
                val note = buildString {
                    if (result.budgetBlocked) {
                        append(result.error.ifBlank { "Budget limit reached." })
                    } else if (result.compactionApplied) {
                        append("Context compaction removed ${result.compactionRemovedChars} characters (~${compactionTokens} tokens, estimated).")
                    }
                }.takeIf { it.isNotBlank() }
                _state.update { ui ->
                    ui.copy(
                        // copy() (not a fresh OrchestrationUiState) so the approval card, the
                        // emergency-stop flag and the optimization config survive the step.
                        orchestration = ui.orchestration.copy(
                            running = false,
                            goal = current.goal,
                            tasks = engine.tasks(),
                            runningAgentIds = engine.snapshot().runningAgentIds,
                            activeTaskId = null,
                            pendingApproval = null,
                            message = result.message ?: if (result.done) engine.aggregateResult() else null,
                            lastResult = result.output.takeIf { result.success && it.isNotBlank() },
                            lastError = result.error.takeIf { !result.success && it.isNotBlank() },
                            taskSpendUsd = newTaskSpend,
                            optimizationNote = note,
                        ),
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                // Stop/Reset/emergency-stop: propagate so the job really ends, and never report the
                // cancellation as an agent failure.
                throw cancelled
            } catch (error: Exception) {
                _state.update { ui ->
                    ui.copy(
                        orchestration = ui.orchestration.copy(
                            running = false,
                            message = error.message ?: "Orchestration step failed.",
                            lastError = error.message,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Resets the plan: stops any in-flight step AND clears the persisted plan + its engine.
     * This is the "Reset" control — it is only honest because [stopOrchestrationRun] really stops
     * the agent process first; the UI no longer offers a reset that leaves a CLI running.
     */
    fun cancelOrchestration() {
        stopOrchestrationRun()
        orchestrationEngine = null
        orchestrationEngineKey = null
        preferences.saveOrchestrationPlan("", emptyList())
        preferences.orchestrationTaskSpendUsd = 0.0
        _state.update {
            it.copy(
                orchestration = OrchestrationUiState(
                    enabled = it.orchestration.enabled,
                    tokenOptimization = it.orchestration.tokenOptimization,
                    emergencyStopped = PermissionController.emergencyStop.engaged,
                ),
            )
        }
    }

    /**
     * Stops the current orchestration step but KEEPS the plan, so it can be inspected or continued.
     * Distinct from [cancelOrchestration] (Reset), which discards the plan.
     */
    fun stopOrchestration() {
        val engine = orchestrationEngine
        val job = orchestrationJob
        val wasRunning = job != null
        stopOrchestrationRun()
        _state.update { ui ->
            ui.copy(
                orchestration = ui.orchestration.copy(
                    running = false,
                    runningAgentIds = emptySet(),
                    pendingApproval = null,
                    activeTaskId = null,
                    message = if (wasRunning) {
                        "Stopped. The running agent session was cancelled."
                    } else {
                        ui.orchestration.message
                    },
                ),
            )
        }
        if (engine != null) {
            viewModelScope.launch {
                // Once the cancelled step has unwound, publish the post-stop plan so an interrupted
                // task is shown as failed instead of lingering as RUNNING.
                job?.join()
                val tasks = engine.tasks()
                runCatching { preferences.saveOrchestrationPlan(_state.value.orchestration.goal, tasks) }
                _state.update { ui ->
                    ui.copy(
                        orchestration = ui.orchestration.copy(
                            tasks = tasks,
                            running = false,
                            runningAgentIds = emptySet(),
                            activeTaskId = null,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Cancels the orchestration job, denies any pending approval (fail-closed) and stops exactly the
     * bridge that the orchestration was using — never an unrelated chat session.
     */
    private fun stopOrchestrationRun() {
        val job = orchestrationJob
        orchestrationJob = null
        val agentId = orchestrationActiveAgentId
        orchestrationActiveAgentId = null
        orchestrationActiveTaskId = null
        // An unanswered approval must resolve as DENIED, never as an implicit approval.
        orchestrationApprovalWaiter?.complete(false)
        orchestrationApprovalWaiter = null
        job?.cancel()
        val bridge = agentId?.let(::bridgeFor)
        if (bridge != null) {
            viewModelScope.launch {
                // Let the runner's own finally clean up first, then make certain the child process
                // is gone even if the bridge needed an explicit stop.
                job?.join()
                runCatching { bridge.stopActiveSession() }
            }
        }
    }

    /** The bridge that owns [agentId]; approval/stop decisions must target this, not activeRuntime(). */
    private fun bridgeFor(agentId: String): com.mobileharness.code.runtime.RuntimeBridge? = when (agentId) {
        AgentIds.CLAUDE_CODE -> claudeRuntime
        AgentIds.DEEPSEEK_HARNESS -> dshRuntime
        AgentIds.ANTIGRAVITY -> antigravityRuntime
        AgentIds.GOOSE -> gooseRuntime
        else -> null
    }

    /**
     * Returns the plan-scoped engine, creating it only when the plan actually changed. Keeping one
     * instance is what makes [FileLockRegistry] and [AgentMessageBus] survive across steps.
     */
    private fun engineFor(goal: String, tasks: List<OrchestrationTask>): OrchestratorEngine {
        val key = goal + "\u0000" + tasks.joinToString("|") { it.id }
        val existing = orchestrationEngine
        if (existing != null && orchestrationEngineKey == key) return existing
        return OrchestratorEngine(tasks).also {
            orchestrationEngine = it
            orchestrationEngineKey = key
        }
    }

    /**
     * Engages the global emergency stop: blocks every new agent run through
     * [PermissionController] (which already denies everything while engaged) and really stops the
     * sessions that are live right now. Purely additive — the chat's own state machine is untouched;
     * each bridge reports its own terminal event as usual.
     */
    fun engageEmergencyStop() {
        PermissionController.emergencyStop.engage()
        stopOrchestrationRun()
        viewModelScope.launch {
            listOf(claudeRuntime, dshRuntime, antigravityRuntime, gooseRuntime).forEach { bridge ->
                runCatching { bridge.stopActiveSession() }
            }
        }
        _state.update { ui ->
            ui.copy(
                pendingApproval = null,
                orchestration = ui.orchestration.copy(
                    running = false,
                    runningAgentIds = emptySet(),
                    pendingApproval = null,
                    activeTaskId = null,
                    emergencyStopped = true,
                    message = "Emergency stop engaged. All agents were stopped and new runs are blocked.",
                ),
            )
        }
    }

    /** Releases the emergency stop so agents may run again. */
    fun releaseEmergencyStop() {
        PermissionController.emergencyStop.disengage()
        _state.update { it.copy(orchestration = it.orchestration.copy(emergencyStopped = false)) }
    }

    /**
     * Answers an orchestration tool-approval prompt. The decision is completed to the runner, which
     * forwards it to the exact bridge that asked — never to [activeRuntime] (that is the chat-selected
     * agent and could be a different process). No auto-approval path exists here.
     */
    fun answerOrchestrationApproval(approved: Boolean) {
        val waiter = orchestrationApprovalWaiter ?: return
        waiter.complete(approved)
    }

    /**
     * Publishes an orchestration approval prompt and suspends until the user decides. The wait is
     * bounded by the dedicated approval window; expiry is reported as TIMED_OUT (fail-closed).
     */
    private suspend fun awaitOrchestrationApproval(agentId: String, request: ToolRequest): com.mobileharness.code.orchestration.ApprovalOutcome {
        val waiter = CompletableDeferred<Boolean>()
        orchestrationApprovalWaiter = waiter
        val pending = OrchestrationApproval(
            taskId = orchestrationActiveTaskId,
            agentId = agentId,
            request = request,
        )
        _state.update { it.copy(orchestration = it.orchestration.copy(pendingApproval = pending)) }
        val decision = try {
            withTimeoutOrNull(SessionBudgets.APPROVAL_MILLIS) { waiter.await() }
        } finally {
            orchestrationApprovalWaiter = null
            _state.update { it.copy(orchestration = it.orchestration.copy(pendingApproval = null)) }
        }
        return when (decision) {
            true -> com.mobileharness.code.orchestration.ApprovalOutcome.APPROVED
            false -> com.mobileharness.code.orchestration.ApprovalOutcome.REJECTED
            null -> com.mobileharness.code.orchestration.ApprovalOutcome.TIMED_OUT
        }
    }

    private fun persistOrchestration(engine: OrchestratorEngine) {
        preferences.saveOrchestrationPlan(_state.value.orchestration.goal, engine.tasks())
    }

    /** Total metered/estimated spend across every recorded usage entry (USD, or 0 when unpriced). */
    private fun totalSpendUsd(): Double {
        val overrides = preferences.tokenPricingOverrides
        val pricingFor: (String, String) -> ModelPricing? = { pid, m -> TokenCalculator.resolvePricing(pid, m, overrides) }
        return TokenSavings.totals(tokenUsageStore.load(), pricingFor).totalCost ?: 0.0
    }

    /**
     * Spend snapshot for the orchestrator budget gate, derived from the real Token & Cost store.
     * Global windows are rolling totals; per-agent spend is the cumulative cost per recorded agent.
     * Agents with no metered usage (NOT_TRACKED) contribute $0, so they never block on their own.
     */
    private fun computeOrchestrationSpendSnapshot(): SpendSnapshot {
        val overrides = preferences.tokenPricingOverrides
        val pricingFor: (String, String) -> ModelPricing? = { pid, m -> TokenCalculator.resolvePricing(pid, m, overrides) }
        val entries = tokenUsageStore.load()
        val now = System.currentTimeMillis()
        val daily = TokenSavings.totals(entries.filter { it.timestampMillis >= now - 86_400_000L }, pricingFor).totalCost ?: 0.0
        val weekly = TokenSavings.totals(entries.filter { it.timestampMillis >= now - 7 * 86_400_000L }, pricingFor).totalCost ?: 0.0
        val monthly = TokenSavings.totals(entries.filter { it.timestampMillis >= now - 30 * 86_400_000L }, pricingFor).totalCost ?: 0.0
        val perAgent = entries.groupBy { it.agent }.mapValues { (_, list) ->
            TokenSavings.totals(list, pricingFor).totalCost ?: 0.0
        }
        return SpendSnapshot(
            dailyUsd = daily,
            weeklyUsd = weekly,
            monthlyUsd = monthly,
            perAgentUsd = perAgent,
            taskUsd = preferences.orchestrationTaskSpendUsd,
        )
    }

    /**
     * Builds the real executor for each orchestrator agent id from the existing launch paths.
     * Sidekick runs in-process via [SidekickEngine.ask]; the CLI agents reuse their existing
     * [com.mobileharness.code.runtime.RuntimeBridge.startSession] with the current project/provider
     * and capture the streamed result from the bridge's event flow. Returns null when there is no
     * active project to run against.
     */
    private fun buildOrchestrationExecutors(): Map<String, AgentExecutor>? {
        val project = _state.value.activeProject ?: _state.value.projects.firstOrNull() ?: return null
        // Resolved per agent, at execution time, from that agent's OWN stored profile
        // (AppPreferences.loadProvider falls back to the shared profile when an agent has none).
        // Previously every agent was launched with the single chat-selected profile, which meant the
        // wrong model/endpoint — and the wrong key reference — for any other agent.
        return mapOf(
            AgentIds.SIDEKICK to SidekickExecutor(ask = { prompt ->
                sidekickEngine.ask(prompt).text
            }),
            AgentIds.CLAUDE_CODE to RuntimeBridgeExecutor(AgentIds.CLAUDE_CODE) { prompt ->
                runRuntimeSession(AgentIds.CLAUDE_CODE, claudeRuntime, project, providerForAgent(AgentIds.CLAUDE_CODE), prompt)
            },
            AgentIds.DEEPSEEK_HARNESS to RuntimeBridgeExecutor(AgentIds.DEEPSEEK_HARNESS) { prompt ->
                runRuntimeSession(AgentIds.DEEPSEEK_HARNESS, dshRuntime, project, providerForAgent(AgentIds.DEEPSEEK_HARNESS), prompt)
            },
            AgentIds.ANTIGRAVITY to RuntimeBridgeExecutor(AgentIds.ANTIGRAVITY) { prompt ->
                runRuntimeSession(AgentIds.ANTIGRAVITY, antigravityRuntime, project, providerForAgent(AgentIds.ANTIGRAVITY), prompt)
            },
            AgentIds.GOOSE to RuntimeBridgeExecutor(AgentIds.GOOSE) { prompt ->
                runRuntimeSession(AgentIds.GOOSE, gooseRuntime, project, providerForAgent(AgentIds.GOOSE), prompt)
            },
        )
    }

    /**
     * The provider profile owned by [agentId] (per-agent settings, falling back to the shared profile
     * when that agent was never configured). Reads preferences only; the chat's selection is not
     * modified, and the profile carries no secret — just the provider/model and a key reference.
     */
    private fun providerForAgent(agentId: String): ProviderProfile =
        AgentProviderResolver.resolve(
            agentId = agentId,
            load = { kind -> preferences.loadProvider(vault, kind) },
            fallback = _state.value.provider,
        )

    /**
     * Runs one real CLI-agent session and returns the normalized result.
     *
     * The session mechanics live in the pure, JVM-testable [RuntimeSessionRunner]; this method only
     * binds the already-resolved project/provider/prompt to the bridge. This path does NOT set
     * `isRunning`, so the shared runtime-event handler only records token/cost usage without
     * mutating the main chat UI.
     */
    private suspend fun runRuntimeSession(
        agentId: String,
        runtime: com.mobileharness.code.runtime.RuntimeBridge,
        project: Project,
        provider: ProviderProfile,
        prompt: String,
    ): AgentExecution {
        val runner = RuntimeSessionRunner(
            agentId = agentId,
            budget = SessionBudgets.forAgent(AgentProviderResolver.agentKindFor(agentId)),
            // Interactive approvals are surfaced to the user and answered on this exact bridge.
            requestApproval = { request -> awaitOrchestrationApproval(agentId, request) },
            // The global kill switch is honoured cooperatively inside the run loop.
            shouldCancel = { PermissionController.emergencyStop.engaged },
        )
        val outcome = runner.run(
            com.mobileharness.code.runtime.BridgeRuntimeSessionHandle(runtime, project, provider, prompt),
        )
        return outcome.toAgentExecution(agentId)
    }

    // --- MCP servers (Faza 3) --------------------------------------------------------------

    /** Adds or replaces a registered MCP server, then persists the full list. */
    fun saveMcpServer(server: McpServerConfig) {
        val current = _state.value.mcpServers
        val updated = if (current.any { it.id == server.id }) {
            current.map { if (it.id == server.id) server else it }
        } else {
            current + server
        }
        preferences.saveMcpServers(updated)
        _state.update { it.copy(mcpServers = updated) }
    }

    /** Removes an MCP server and its cached tool list. */
    fun deleteMcpServer(serverId: String) {
        val updated = _state.value.mcpServers.filterNot { it.id == serverId }
        preferences.saveMcpServers(updated)
        McpToolRegistry.remove(serverId)
        _state.update {
            it.copy(mcpServers = updated, mcpToolCatalog = McpToolRegistry.all())
        }
    }

    /** Toggles an MCP server without changing its stored configuration. */
    fun setMcpServerEnabled(serverId: String, enabled: Boolean) {
        val updated = _state.value.mcpServers.map { if (it.id == serverId) it.copy(enabled = enabled) else it }
        preferences.saveMcpServers(updated)
        if (!enabled) McpToolRegistry.remove(serverId)
        _state.update { it.copy(mcpServers = updated, mcpToolCatalog = McpToolRegistry.all()) }
    }

    /** Runs initialize → tools/list for one server, caching the discovered tools. */
    fun testMcpServer(serverId: String) {
        val server = _state.value.mcpServers.firstOrNull { it.id == serverId } ?: return
        _state.update { it.copy(mcpTestingServerId = serverId) }
        viewModelScope.launch {
            val client = McpClient(BuildConfig.VERSION_NAME)
            val result = withContext(Dispatchers.IO) {
                client.initializeAndListTools(server, preferences.ecoModeEnabled)
            }
            when (result) {
                is McpListResult.Success -> {
                    McpToolRegistry.put(serverId, result.tools)
                    McpToolLog.record(
                        McpToolLogEntry(
                            timestampMillis = System.currentTimeMillis(),
                            serverName = server.name,
                            toolName = "",
                            stage = McpToolStage.LIST,
                            detail = "${result.tools.size} tools discovered",
                        ),
                    )
                    _state.update {
                        it.copy(
                            mcpTestingServerId = null,
                            mcpToolCatalog = McpToolRegistry.all(),
                            toastMessage = str(R.string.mcp_test_success, result.tools.size),
                        )
                    }
                }
                is McpListResult.Failure -> {
                    McpToolLog.record(
                        McpToolLogEntry(
                            timestampMillis = System.currentTimeMillis(),
                            serverName = server.name,
                            toolName = "",
                            stage = McpToolStage.ERROR,
                            detail = result.message,
                        ),
                    )
                    _state.update {
                        it.copy(
                            mcpTestingServerId = null,
                            toastMessage = str(R.string.mcp_test_failed, result.message),
                        )
                    }
                }
            }
        }
    }

    // --- SSH servers (Faza 1: sshj client + tunnel) ----------------------------------------

    /** Adds or replaces an SSH profile, storing any newly-entered secrets in the opaque store. */
    fun saveSshProfile(profile: SshProfile, password: String?, privateKey: String?, passphrase: String?) {
        val current = _state.value.sshProfiles
        val updated = if (current.any { it.id == profile.id }) {
            current.map { if (it.id == profile.id) profile else it }
        } else {
            current + profile
        }
        preferences.saveSshProfiles(updated)
        if (!password.isNullOrEmpty()) {
            sshSecrets.put(profile.id, SshSecretStore.Slot.PASSWORD, password)
        }
        if (!privateKey.isNullOrEmpty()) {
            sshSecrets.put(profile.id, SshSecretStore.Slot.PRIVATE_KEY, privateKey)
        }
        if (!passphrase.isNullOrEmpty()) {
            sshSecrets.put(profile.id, SshSecretStore.Slot.PASSPHRASE, passphrase)
        }
        _state.update { it.copy(sshProfiles = updated) }
    }

    /**
     * Removes an SSH profile together with everything that belongs to it: its encrypted secrets,
     * its pinned host fingerprint, any live tunnel, its open terminal shell, and its VPS
     * administrative record. Nothing from another server is touched.
     */
    fun deleteSshProfile(profileId: String) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId }
        if (profile != null) {
            sshController.stopTunnel(profile)
            if (_state.value.sshShellProfileId == profileId) closeSshTerminal()
        }
        sshSecrets.remove(profileId)
        vpsStore.remove(profileId)
        val updated = _state.value.sshProfiles.filterNot { it.id == profileId }
        preferences.saveSshProfiles(updated)
        _state.update {
            it.copy(
                sshProfiles = updated,
                vpsRecords = vpsStore.all(),
                sshRunningTunnelIds = it.sshRunningTunnelIds - profileId,
            )
        }
    }

    /**
     * Disconnects a single server without deleting it: stops its tunnel and closes its terminal
     * shell (if that server owns it). The profile and its securely stored credentials are kept.
     */
    fun disconnectSshProfile(profileId: String) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId }
        if (profile != null) sshController.stopTunnel(profile)
        if (_state.value.sshShellProfileId == profileId) closeSshTerminal()
        _state.update { it.copy(sshRunningTunnelIds = it.sshRunningTunnelIds - profileId) }
    }

    /** Runs the TOFU-gated connection test; on first use it surfaces the fingerprint for confirmation. */
    fun testSshProfile(profileId: String) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId } ?: return
        _state.update { it.copy(sshTestingProfileId = profileId, sshCommandResult = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { sshController.testConnection(profile) }
            when (outcome) {
                is SshController.TestOutcome.Connected -> _state.update {
                    it.copy(
                        sshTestingProfileId = null,
                        toastMessage = str(R.string.ssh_test_success, outcome.fingerprint),
                    )
                }
                is SshController.TestOutcome.NeedsConfirmation -> _state.update {
                    it.copy(
                        sshTestingProfileId = null,
                        sshPendingTofu = SshTofuPrompt(profile.id, profile.name, outcome.fingerprint),
                    )
                }
                is SshController.TestOutcome.Failed -> _state.update {
                    it.copy(
                        sshTestingProfileId = null,
                        toastMessage = str(R.string.ssh_test_failed, outcome.message),
                    )
                }
            }
        }
    }

    /** Stores the confirmed fingerprint and re-runs the test so it can authenticate. */
    fun confirmSshTofu() {
        val prompt = _state.value.sshPendingTofu ?: return
        val profile = _state.value.sshProfiles.firstOrNull { it.id == prompt.profileId }
        _state.update { it.copy(sshPendingTofu = null) }
        if (profile == null) return
        sshController.confirmFingerprint(profile, prompt.fingerprint)
        testSshProfile(profile.id)
    }

    fun dismissSshTofu() {
        _state.update { it.copy(sshPendingTofu = null) }
    }

    /** Manually clears a pinned fingerprint after a key-change warning (re-pins on next test). */
    fun resetSshFingerprint(profileId: String) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId } ?: return
        sshController.resetFingerprint(profile)
        _state.update { it.copy(toastMessage = str(R.string.ssh_tofu_reset)) }
    }

    /** Starts or stops the configured tunnel for a profile. */
    fun setSshTunnel(profileId: String, enabled: Boolean) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId } ?: return
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                if (enabled) sshController.startTunnel(profile) else {
                    sshController.stopTunnel(profile)
                    null
                }
            }
            val running = sshController.isTunnelRunning(profileId)
            _state.update { state ->
                val ids = if (running) state.sshRunningTunnelIds + profileId else state.sshRunningTunnelIds - profileId
                state.copy(sshRunningTunnelIds = ids)
            }
            if (enabled && outcome is com.mobileharness.code.network.ssh.SshTunnelStartResult.Failure) {
                _state.update { it.copy(toastMessage = str(R.string.ssh_tunnel_failed, outcome.message)) }
            } else if (!enabled) {
                _state.update { it.copy(toastMessage = str(R.string.ssh_tunnel_stopped)) }
            }
        }
    }

    /**
     * Re-reads the live tunnel registry and reconciles [AppState.sshRunningTunnelIds] with
     * reality. A tunnel that died while the app was backgrounded (Doze / network drop) surfaces
     * as "stopped" here instead of silently lying as "running" in the UI. Fail-closed: it never
     * reconnects — the user re-enables the toggle explicitly.
     */
    fun refreshSshTunnelStatus() {
        val profiles = _state.value.sshProfiles
        if (profiles.isEmpty()) return
        val running = profiles.filter { sshController.isTunnelRunning(it.id) }.map { it.id }.toSet()
        _state.update { state ->
            if (state.sshRunningTunnelIds == running) state else state.copy(sshRunningTunnelIds = running)
        }
    }

    /** Records the app entering the background (collapses repeated edges). */
    fun onAppBackground() {
        resumePolicy.onBackground()
    }

    /**
     * App returned to the foreground. Refreshes SSH status after any background and diagnostics
     * after a long absence, without ever reconnecting or re-sending credentials.
     */
    fun onAppForeground() {
        val decision = resumePolicy.onForeground()
        if (decision.refreshSshStatus) {
            refreshSshTunnelStatus()
            refreshSshShellStatus()
        }
        if (decision.refreshDiagnostics) refreshDeveloperDiagnostics()
    }

    /** Executes a single sanitized remote command and surfaces the bounded result. */
    fun runSshCommand(profileId: String, command: String) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId } ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { sshController.runCommand(profile, command) }
            _state.update { state ->
                when (result) {
                    is SshExecResult.Success -> state.copy(
                        sshCommandResult = SshCommandResult(
                            profileId = profile.id,
                            profileName = profile.name,
                            exitStatus = result.exitStatus,
                            output = (result.stdout + if (result.stderr.isNotBlank()) "\n[stderr]\n" + result.stderr else "").trim(),
                            isError = result.exitStatus != 0,
                        ),
                    )
                    is SshExecResult.Failure -> state.copy(
                        sshCommandResult = SshCommandResult(profile.id, profile.name, null, result.message, isError = true),
                    )
                }
            }
        }
    }

    fun clearSshCommandResult() {
        _state.update { it.copy(sshCommandResult = null) }
    }

    // --- Multi-VPS Administrator --------------------------------------------------------------

    /** Re-reads the VPS administrative store into UI state (statuses, inventories). */
    fun refreshVpsRecords() {
        _state.update { it.copy(vpsRecords = vpsStore.all()) }
    }

    /** Removes a server's administrative record (its SSH profile/secrets are removed separately). */
    fun removeVpsRecord(profileId: String) {
        vpsStore.remove(profileId)
        refreshVpsRecords()
    }

    /**
     * Runs the full discovery script on one server and stores the parsed [VpsInventory]. Failures
     * are recorded as [VpsConnectionStatus.OFFLINE] with the reason, never thrown.
     */
    fun runVpsInventory(profileId: String) {
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId } ?: return
        _state.update { it.copy(vpsBusy = true, vpsLastResult = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                sshController.runCommand(profile, VpsInventoryCommands.buildInventoryCommand())
            }
            when (outcome) {
                is SshExecResult.Success -> {
                    val inventory = VpsInventoryCommands.parseInventory(outcome.stdout + "\n" + outcome.stderr)
                    vpsStore.saveInventory(profile.id, profile.name, profile.host, inventory)
                    _state.update {
                        it.copy(
                            vpsBusy = false,
                            vpsRecords = vpsStore.all(),
                            vpsLastResult = summaryOf(inventory),
                        )
                    }
                }
                is SshExecResult.Failure -> {
                    vpsStore.markStatus(profile.id, profile.name, profile.host, VpsConnectionStatus.OFFLINE, outcome.message)
                    _state.update {
                        it.copy(
                            vpsBusy = false,
                            vpsRecords = vpsStore.all(),
                            vpsLastResult = outcome.message,
                        )
                    }
                }
            }
        }
    }

    /**
     * Executes one remote tool on one server through the permission gate. The raw result text is
     * surfaced to the user; secrets are never included because the gate runs before the command.
     */
    fun executeRemoteTool(profileId: String, toolName: String, arguments: JSONObject) {
        _state.update { it.copy(vpsBusy = true, vpsLastResult = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                RemoteTools.execute(profileId, toolName, arguments, remoteRunner, RemotePermission.authorize())
            }
            val text = when (result) {
                is RemoteToolResult.Success -> result.text
                is RemoteToolResult.Denied -> "Denied: ${result.reason}"
                is RemoteToolResult.Failure -> "Failed: ${result.message}"
            }
            _state.update { it.copy(vpsBusy = false, vpsLastResult = text) }
        }
    }

    /** Executes an approved [RemotePlan] step-by-step, checkpointing after every step. */
    fun executeRemotePlan(plan: RemotePlan) {
        _state.update { it.copy(vpsBusy = true, vpsLastResult = null) }
        viewModelScope.launch {
            val executor = RemotePlanExecutor(remoteRunner, RemotePermission.authorize())
            val result = withContext(Dispatchers.IO) {
                executor.execute(plan) { checkpoint -> vpsPlanStore.save(checkpoint) }
            }
            vpsPlanStore.save(result)
            _state.update { it.copy(vpsBusy = false, vpsLastResult = planSummary(result)) }
        }
    }

    private fun summaryOf(inventory: VpsInventory): String {
        val sys = inventory.system
        return buildString {
            append("${sys.hostname.ifBlank { "unknown" }} — ")
            append("${sys.osName.ifBlank { "unknown OS" }} ${sys.osVersion}".trim())
            append(" · ${sys.cpuCores} cores · ${mb(sys.totalRamMb)} RAM · ${mb(sys.freeDiskMb)} free")
            if (inventory.docker.installed) append(" · Docker ${inventory.docker.engineVersion}".trim())
        }
    }

    private fun planSummary(plan: RemotePlan): String = buildString {
        append(plan.status.name)
        val ok = plan.steps.count { it.status.name == "SUCCEEDED" }
        append(" · $ok/${plan.steps.size} steps")
        val failed = plan.steps.firstOrNull { it.status.name == "FAILED" || it.status.name == "DENIED" }
        if (failed != null) append(" · ${failed.title}: ${failed.error.ifBlank { "blocked" }}")
    }

    private fun mb(value: Long): String = if (value <= 0) "? MB" else "${value} MB"

    fun clearDevToolsSshLog() {
        SshLog.clear()
        _state.update {
            it.copy(
                devTools = it.devTools.copy(sshLog = emptyList()),
                toastMessage = str(R.string.devtools_ssh_log_cleared),
            )
        }
    }

    // --- Interactive SSH terminal (Faza 2: PTY + VT100) --------------------------------------

    /** Opens a TOFU-gated interactive shell for [profileId] at [cols]×[rows]. */
    fun openSshTerminal(profileId: String, cols: Int, rows: Int) {
        if (_sshTerminalConnecting.value || _sshTerminalConnected.value) return
        val profile = _state.value.sshProfiles.firstOrNull { it.id == profileId } ?: return
        closeSshTerminal()
        sshTerminalCols = cols.coerceAtLeast(1)
        sshTerminalRows = rows.coerceAtLeast(1)
        _sshTerminalConnecting.value = true
        _sshTerminalError.value = null
        _sshTerminalLines.value = emptyList()
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { sshController.openShell(profile, sshTerminalCols, sshTerminalRows) }
            when (outcome) {
                is SshController.ShellOpenOutcome.Failed -> {
                    _sshTerminalConnecting.value = false
                    _sshTerminalError.value = outcome.message
                    _state.update { it.copy(toastMessage = str(R.string.ssh_terminal_failed, outcome.message)) }
                }
                is SshController.ShellOpenOutcome.Connected -> {
                    val session = outcome.session
                    sshShellSession = session
                    _state.update { it.copy(sshShellProfileId = profile.id) }
                    // Apply the latest measured size if the UI measured after the connect started.
                    session.resize(sshTerminalCols, sshTerminalRows)
                    session.onOutput = { _sshTerminalLines.value = session.screen.visibleLines() }
                    session.onClosed = { reason ->
                        viewModelScope.launch {
                            sshShellSession = null
                            _state.update { it.copy(sshShellProfileId = null) }
                            _sshTerminalConnected.value = false
                            _sshTerminalConnecting.value = false
                            SshLog.record(
                                SshLogEntry(
                                    timestampMillis = System.currentTimeMillis(),
                                    profileName = profile.name.ifBlank { profile.endpointLabel() },
                                    stage = SshStage.SHELL_CLOSE,
                                    detail = reason,
                                ),
                            )
                            if (!reason.isNullOrBlank()) {
                                _sshTerminalError.value = reason
                            }
                        }
                    }
                    if (session.state == SshShellSession.State.CLOSED) {
                        // The remote ended before we finished wiring callbacks (fail-closed).
                        sshShellSession = null
                        _sshTerminalConnecting.value = false
                        _sshTerminalError.value = "Shell closed immediately"
                    } else {
                        _sshTerminalLines.value = session.screen.visibleLines()
                        _sshTerminalConnecting.value = false
                        _sshTerminalConnected.value = true
                    }
                }
            }
        }
    }

    /** Closes the interactive shell and resets the terminal state (idempotent). */
    fun closeSshTerminal() {
        val session = sshShellSession
        sshShellSession = null
        session?.close()
        _sshTerminalConnected.value = false
        _sshTerminalConnecting.value = false
        _sshTerminalError.value = null
        _sshTerminalLines.value = emptyList()
        _state.update { it.copy(sshShellProfileId = null) }
    }

    /**
     * Reconciles the interactive shell with reality after a background → foreground cycle. A PTY
     * whose SSH link silently died while the app was backgrounded (Doze / network drop) is closed
     * here and surfaced as "disconnected" instead of lying as "connected" — the same fail-closed
     * rule the tunnel registry already applies. It never reconnects: the user reopens the terminal
     * explicitly.
     */
    fun refreshSshShellStatus() {
        val session = sshShellSession ?: return
        if (session.isAlive()) return
        sshShellSession = null
        session.close()
        _sshTerminalConnected.value = false
        _sshTerminalConnecting.value = false
        _sshTerminalError.value = str(R.string.ssh_terminal_connection_lost)
        _state.update { it.copy(sshShellProfileId = null) }
    }

    /** Sends a typed line (the shell echoes it) to the remote PTY. */
    fun sendSshTerminalInput(text: String) {
        sshShellSession?.sendInput(text)
    }

    /** Sends a terminal control key/sequence (Enter, Ctrl+C, arrows, …). */
    fun sendSshTerminalControl(key: SshControlKey) {
        sshShellSession?.sendControl(key)
    }

    /** Resizes the remote PTY and the local emulator to the measured grid. */
    fun resizeSshTerminal(cols: Int, rows: Int) {
        sshTerminalCols = cols.coerceAtLeast(1)
        sshTerminalRows = rows.coerceAtLeast(1)
        sshShellSession?.resize(sshTerminalCols, sshTerminalRows)
    }

    /** Pastes the current clipboard text directly into the remote shell (no newline appended). */
    fun pasteSshTerminal() {
        val app = getApplication<Application>()
        val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(app)
            ?.toString()
            .orEmpty()
        if (text.isEmpty()) return
        sshShellSession?.sendInput(text)
    }

    /** Copies the current visible terminal screen to the clipboard (rows joined with newlines). */
    fun copySshTerminal() {
        val text = _sshTerminalLines.value.joinToString("\n") { row ->
            row.map { it.char }.joinToString("").trimEnd()
        }
        copyToClipboard("Terminal", text)
        _state.update { it.copy(toastMessage = str(R.string.ssh_terminal_copied)) }
    }

    // --- Release pipeline (Build → Sign → Verify → Checksum) -------------------------------

    private fun releaseKeystoreDir(): File =
        File(getApplication<Application>().filesDir, "release").apply { mkdirs() }

    /** Copies a SAF-chosen signing keystore into app-private storage (passwords are never stored). */
    fun setReleaseKeystore(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            var displayName = "upload-keystore.jks"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { index ->
                        displayName = cursor.getString(index) ?: displayName
                    }
                }
            }
            val target = File(releaseKeystoreDir(), "upload-keystore.jks")
            val copied = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)
            _state.update {
                it.copy(
                    releaseUi = it.releaseUi.copy(
                        keystoreDisplayName = if (copied) displayName else "",
                        message = if (copied) null else str(R.string.release_signing_keystore_error),
                    ),
                )
            }
        }
    }

    fun setReleaseKeyAlias(alias: String) {
        _state.update { it.copy(releaseUi = it.releaseUi.copy(keyAlias = alias.trim())) }
    }

    fun clearReleaseKeystore() {
        releaseKeystoreDir().deleteRecursively()
        _state.update { it.copy(releaseUi = it.releaseUi.copy(keystoreDisplayName = "", keyAlias = "", signedApkPath = null, sha256 = null)) }
    }

    /** Runs the full release pipeline for the active project. Passwords are held in memory only. */
    fun runReleasePipeline(storePassword: String, keyPassword: String) {
        val project = _state.value.activeProject
        if (project == null) {
            _state.update { it.copy(releaseUi = it.releaseUi.copy(message = str(R.string.release_signing_requires_project))) }
            return
        }
        if (_state.value.releaseUi.running) return
        val keystore = File(releaseKeystoreDir(), "upload-keystore.jks")
        val alias = _state.value.releaseUi.keyAlias
        if (!keystore.isFile || alias.isBlank()) {
            _state.update { it.copy(releaseUi = it.releaseUi.copy(message = str(R.string.release_signing_requires_keystore))) }
            return
        }
        // A release build runs the same Gradle work as a debug build, so the same read-only device
        // pre-flight applies: refuse on a critical thermal/memory reading, never interrupt anything.
        heavyBuildBlockedMessage()?.let { message ->
            _state.update { it.copy(releaseUi = it.releaseUi.copy(message = message)) }
            return
        }
        _state.update {
            it.copy(
                releaseUi = it.releaseUi.copy(
                    running = true, message = null, stages = emptyList(), success = false,
                    signedApkPath = null, sha256 = null, savedToDownloads = false, exportedViaSaf = false,
                ),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val runner = ReleasePipelineRunner(getApplication())
            val outputDir = File(releaseKeystoreDir(), "output").apply { mkdirs() }
            val signing = ReleaseSigningConfig(
                keystorePath = keystore.absolutePath,
                keyAlias = alias,
                storePassword = storePassword,
                keyPassword = keyPassword,
            )
            val outcome = runCatching {
                runner.runProjectRelease(
                    installer = installer,
                    projectRoot = projectWorkspaceRoot(project),
                    signing = signing,
                    outputDir = outputDir,
                    jvmArgs = resolveGradleMemoryProfile().jvmArgs,
                )
            }.getOrElse { error ->
                ReleasePipelineOutcome(
                    success = false,
                    stages = listOf(ReleaseStageResult(ReleasePipelineStage.FAILED, false, error.message ?: error::class.java.simpleName)),
                )
            }
            _state.update { state ->
                state.copy(
                    releaseUi = state.releaseUi.copy(
                        running = false,
                        success = outcome.success,
                        // The engine returns a guest path; the runner copied the signed APK
                        // back to the host output dir, so resolve the host path for the UI.
                        signedApkPath = if (outcome.success) File(outputDir, "signed.apk").takeIf { it.isFile }?.absolutePath else null,
                        sha256 = outcome.sha256,
                        stages = outcome.stages,
                        message = if (outcome.success) str(R.string.release_signing_success) else str(R.string.release_signing_failed),
                    ),
                )
            }
        }
    }

    /** Saves the signed APK to the shared Downloads collection. */
    fun saveReleaseArtifactToDownloads() {
        val apkPath = _state.value.releaseUi.signedApkPath ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val saved = ReleasePipelineRunner(getApplication()).saveToDownloads(File(apkPath)) != null
            _state.update {
                it.copy(
                    releaseUi = it.releaseUi.copy(
                        savedToDownloads = saved,
                        message = if (saved) str(R.string.release_signing_saved_downloads) else str(R.string.release_signing_failed),
                    ),
                )
            }
        }
    }

    /** Exports the signed APK to a SAF document (e.g. for manual Signiffia signing). */
    fun exportReleaseArtifactToUri(uri: Uri) {
        val apkPath = _state.value.releaseUi.signedApkPath ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val source = File(apkPath)
            val exported = runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } != null
            }.getOrDefault(false)
            _state.update {
                it.copy(
                    releaseUi = it.releaseUi.copy(
                        exportedViaSaf = exported,
                        message = if (exported) str(R.string.release_signing_exported) else str(R.string.release_signing_failed),
                    ),
                )
            }
        }
    }

    // --- Signing Key Vault (ported from Signiffia) + in-process APK/AAB signing ---------

    private fun copyUriToTemp(uri: Uri, suffix: String): File {
        val resolver = getApplication<Application>().contentResolver
        val base = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) } else null
        } ?: null
        val file = File(getApplication<Application>().cacheDir, "signing-" + UUID.randomUUID().toString().take(8) + "-" + (base ?: "input") + suffix)
        resolver.openInputStream(uri)?.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            ?: throw UserFacingException(str(R.string.signing_vault_open_failed))
        return file
    }

    private fun writeTempToUri(uri: Uri, file: File) {
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use { output ->
            file.inputStream().use { input -> input.copyTo(output) }
        } ?: throw UserFacingException(str(R.string.signing_vault_open_failed))
    }

    /**
     * Turns a signing/backup failure into a short, actionable message.
     *
     * B15: the text always comes from a string resource keyed by a stable error code. The raw
     * [Throwable.message] is internal diagnostics (and in Serbian) and is never shown to the user.
     */
    private fun signingErrorText(e: Throwable): String {
        // The UI only ever shows copy that a stable code or a UserFacingException provides. The
        // original throwable is still recorded for diagnosis; DebugLog compiles to a no-op in
        // release builds, so nothing is written to logcat on a user's device.
        DebugLog.w("Signing", "Signing/backup failure: ${e.javaClass.simpleName}", e)
        return SigningErrorText.of(e) { str(it) }
    }

    fun refreshSigningKeys() {
        viewModelScope.launch(Dispatchers.IO) {
            val keys = runCatching { signingKeys.list() }.getOrDefault(emptyList())
            _state.update { it.copy(signingVault = it.signingVault.copy(keys = keys, loading = false)) }
            refreshProjectStatuses()
        }
    }

    fun createSigningKey(
        displayName: String,
        alias: String,
        password: String,
        algorithm: String,
        keySize: Int,
        validityDays: Int,
        commonName: String,
        organization: String,
        organizationalUnit: String,
        city: String,
        state: String,
        countryCode: String,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val trimmedAlias = alias.trim()
            if (trimmedAlias.isEmpty()) {
                _state.update {
                    it.copy(signingVault = it.signingVault.copy(busy = false, messageIsError = true, message = str(R.string.signing_vault_alias_required)))
                }
                return@launch
            }
            if (password.length < MIN_KEY_PASSWORD_LENGTH) {
                _state.update {
                    it.copy(signingVault = it.signingVault.copy(busy = false, messageIsError = true, message = str(R.string.signing_vault_password_too_short)))
                }
                return@launch
            }
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null)) }
            val spec = KeystoreTools.KeyGenSpec(
                alias = trimmedAlias,
                password = password.toCharArray(),
                keyAlgorithm = algorithm,
                keySize = keySize,
                validityDays = validityDays,
                commonName = commonName.ifBlank { "Mobile Harness Code" },
                organization = organization.trim(),
                organizationalUnit = organizationalUnit.trim(),
                city = city.trim(),
                state = state.trim(),
                countryCode = countryCode.trim(),
            )
            val result = runCatching { signingKeys.createGenerated(spec, displayName.trim()) }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        keys = runCatching { signingKeys.list() }.getOrDefault(emptyList()),
                        message = result.fold(
                            onSuccess = { str(R.string.signing_vault_created) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
            if (result.isSuccess) maybeAutoBackupSigning()
        }
    }

    fun importSigningKey(uri: Uri, displayName: String, storePassword: String, keyPasswords: Map<String, String>) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null)) }
            val result = runCatching {
                val source = copyUriToTemp(uri, ".keystore")
                try {
                    signingKeys.importKeystore(
                        KeyImportRequest(
                            sourceFile = source,
                            displayName = displayName.trim(),
                            storePassword = storePassword.toCharArray(),
                            keyPasswords = keyPasswords.mapValues { it.value.toCharArray() },
                        ),
                    )
                } finally {
                    source.delete()
                }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        keys = runCatching { signingKeys.list() }.getOrDefault(emptyList()),
                        message = result.fold(
                            onSuccess = { str(R.string.signing_vault_imported) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
            if (result.isSuccess) maybeAutoBackupSigning()
        }
    }

    /**
     * B3: recovers a vault entry whose stored passwords can no longer be decrypted (for example
     * after the Android Keystore key was lost).
     *
     * Only possible when the user knows the keystore passwords and the keystore file is still on
     * the device — the file itself is never regenerated, and a wrong password changes nothing.
     */
    fun unlockSigningKey(id: String, storePassword: String, keyPasswords: Map<String, String>) {
        viewModelScope.launch(Dispatchers.IO) {
            if (storePassword.isEmpty()) {
                _state.update {
                    it.copy(signingVault = it.signingVault.copy(
                        busy = false,
                        message = str(R.string.signing_vault_password_required),
                        messageIsError = true,
                    ))
                }
                return@launch
            }
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null)) }
            val result = runCatching {
                signingKeys.setPasswords(
                    id = id,
                    storePassword = storePassword.toCharArray(),
                    keyPasswords = keyPasswords.mapValues { it.value.toCharArray() },
                )
            }
            _state.update {
                it.copy(signingVault = it.signingVault.copy(
                    busy = false,
                    keys = runCatching { signingKeys.list() }.getOrDefault(emptyList()),
                    message = result.fold(
                        onSuccess = { str(R.string.signing_vault_unlocked) },
                        onFailure = { e -> signingErrorText(e) },
                    ),
                    messageIsError = result.isFailure,
                ))
            }
            if (result.isSuccess) maybeAutoBackupSigning()
        }
    }

    /**
     * B3: replaces the stored file of an existing key with a fresh copy of the *same* key.
     *
     * Keeps the record id (so project bindings survive) and refuses a keystore that contains a
     * different key, so no duplicate entry and no orphan file can be created.
     */
    fun reimportSigningKey(id: String, uri: Uri, storePassword: String, keyPasswords: Map<String, String>) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null)) }
            val result = runCatching {
                val source = copyUriToTemp(uri, ".keystore")
                try {
                    signingKeys.reimportKeystore(
                        id = id,
                        request = KeyImportRequest(
                            sourceFile = source,
                            displayName = "",
                            storePassword = storePassword.toCharArray(),
                            keyPasswords = keyPasswords.mapValues { it.value.toCharArray() },
                        ),
                    )
                } finally {
                    source.delete()
                }
            }
            _state.update {
                it.copy(signingVault = it.signingVault.copy(
                    busy = false,
                    keys = runCatching { signingKeys.list() }.getOrDefault(emptyList()),
                    message = result.fold(
                        onSuccess = { str(R.string.signing_vault_repaired) },
                        onFailure = { e -> signingErrorText(e) },
                    ),
                    messageIsError = result.isFailure,
                ))
            }
            if (result.isSuccess) maybeAutoBackupSigning()
        }
    }

    fun deleteSigningKey(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { signingKeys.delete(id) }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        keys = runCatching { signingKeys.list() }.getOrDefault(emptyList()),
                        message = result.fold(
                            onSuccess = { str(R.string.signing_vault_deleted) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
            if (result.isSuccess) maybeAutoBackupSigning()
        }
    }

    fun exportSigningKey(id: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val record = signingKeys.get(id) ?: throw UserFacingException(str(R.string.signing_vault_missing))
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { output ->
                    signingKeys.exportKeystore(record, output)
                } ?: throw UserFacingException(str(R.string.signing_vault_open_failed))
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        message = result.fold(
                            onSuccess = { str(R.string.signing_vault_exported) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
        }
    }

    fun backupSigningKeys(uri: Uri, passphrase: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null)) }
            val result = runCatching {
                val file = File(getApplication<Application>().cacheDir, "backup-" + UUID.randomUUID().toString().take(8) + ".sgnbak")
                val checkFile = File(getApplication<Application>().cacheDir, "backup-check-" + UUID.randomUUID().toString().take(8) + ".sgnbak")
                try {
                    val entries = signingKeys.backupEntries(signingKeys.list())
                    BackupManager.write(file, passphrase.toCharArray(), entries)
                    writeTempToUri(uri, file)
                    // B8: the write above only proves the cache copy. Read the bytes back from the
                    // SAF destination and decrypt them with the same passphrase, so a provider that
                    // truncated or dropped the upload cannot be reported as a successful backup.
                    checkFile.delete()
                    val resolver = getApplication<Application>().contentResolver
                    resolver.openInputStream(uri)?.use { input ->
                        checkFile.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw UserFacingException(str(R.string.signing_vault_open_failed))
                    if (!BackupManager.isBackupFile(checkFile)) {
                        throw BackupException(
                            "Napisani backup se ne može pročitati sa izabrane lokacije.",
                            code = BackupExceptionCodes.INVALID_BACKUP,
                        )
                    }
                    val reread = BackupManager.read(
                        checkFile,
                        passphrase.toCharArray(),
                        verifyKeys = true,
                        tempDir = getApplication<Application>().cacheDir,
                    )
                    if (reread.keys.size != entries.size) {
                        throw BackupException(
                            "Napisani backup se ne može pročitati sa izabrane lokacije.",
                            code = BackupExceptionCodes.INVALID_BACKUP,
                        )
                    }
                } finally {
                    file.delete()
                    checkFile.delete()
                }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        message = result.fold(
                            onSuccess = { str(R.string.signing_vault_backed_up) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
        }
    }

    fun restoreSigningKeys(uri: Uri, passphrase: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null)) }
            val result = runCatching {
                val source = copyUriToTemp(uri, ".sgnbak")
                try {
                    val summary = BackupManager.read(source, passphrase.toCharArray(), tempDir = getApplication<Application>().cacheDir)
                    signingKeys.restore(summary.keys)
                } finally {
                    source.delete()
                }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        keys = runCatching { signingKeys.list() }.getOrDefault(emptyList()),
                        message = result.fold(
                            onSuccess = { str(R.string.signing_vault_restored) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
        }
    }

    // --- Signing Key Cloud Backup (Phase 6.4) ---------------------------------------------

    private fun cloudConfig(): SigningCloudConfig =
        SigningCloudConfig.fromJson(preferences.signingCloudConfigJson)

    private fun saveCloudConfig(config: SigningCloudConfig) {
        preferences.signingCloudConfigJson = SigningCloudConfig.toJson(config)
    }

    private fun cloudTempDir(): File =
        File(getApplication<Application>().cacheDir, "cloud-backup").apply { mkdirs() }

    private fun registerCloudStorageProviders() {
        val app = getApplication<Application>()
        CloudStorageRegistry.register(
            CloudProviderSpec(
                LocalDirectoryStorageProvider.PROVIDER_LOCAL,
                str(R.string.signing_cloud_provider_local),
                ConnectionKind.NONE,
            ),
        ) { connection ->
            val dir = if (connection.isBlank()) File(app.filesDir, "cloud-signing-backup") else File(connection)
            LocalDirectoryStorageProvider(dir, LocalDirectoryStorageProvider.PROVIDER_LOCAL, str(R.string.signing_cloud_provider_local))
        }
        CloudStorageRegistry.register(
            CloudProviderSpec(
                SafDirectoryStorageProvider.PROVIDER_SAF,
                str(R.string.signing_cloud_provider_saf),
                ConnectionKind.PICK_FOLDER,
            ),
        ) { connection ->
            SafDirectoryStorageProvider(app, android.net.Uri.parse(connection))
        }
    }

    fun refreshSigningCloudState() {
        val config = cloudConfig()
        _state.update {
            it.copy(signingCloud = it.signingCloud.copy(config = config, providers = CloudStorageRegistry.list()))
        }
    }

    fun setSigningCloudEnabled(enabled: Boolean) {
        saveCloudConfig(cloudConfig().copy(enabled = enabled))
        refreshSigningCloudState()
        if (enabled) maybeAutoBackupSigning()
    }

    fun setSigningCloudProvider(providerId: String) {
        saveCloudConfig(cloudConfig().copy(providerId = providerId, connection = ""))
        refreshSigningCloudState()
    }

    fun setSigningCloudConnection(connection: String) {
        saveCloudConfig(cloudConfig().copy(connection = connection))
        refreshSigningCloudState()
    }

    fun setSigningCloudKeepVersions(keepVersions: Int) {
        val clamped = keepVersions.coerceIn(SigningCloudConfig.MIN_KEEP_VERSIONS, SigningCloudConfig.MAX_KEEP_VERSIONS)
        saveCloudConfig(cloudConfig().copy(keepVersions = clamped))
        refreshSigningCloudState()
    }

    fun setSigningCloudPassphrase(passphrase: String) {
        // B5: the Android Keystore can fail; report it instead of crashing from a Compose onClick.
        val enc = runCatching { if (passphrase.isBlank()) "" else signingCipher.encrypt(passphrase) }
        if (enc.isFailure) {
            saveCloudConfig(cloudConfig().copy(passphraseEnc = ""))
            refreshSigningCloudState()
            _state.update {
                it.copy(signingCloud = it.signingCloud.copy(
                    message = signingErrorText(enc.exceptionOrNull() ?: VaultLockedException("")),
                    messageIsError = true,
                ))
            }
            return
        }
        saveCloudConfig(cloudConfig().copy(passphraseEnc = enc.getOrDefault("")))
        refreshSigningCloudState()
    }

    /** Validates the selected storage (connect + list) and reports the result. */
    fun connectSigningCloud() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingCloud = it.signingCloud.copy(busy = true, message = null)) }
            val config = cloudConfig()
            val result = runCatching {
                val provider = CloudStorageRegistry.create(config.providerId, config.connection)
                provider.connect()
                provider.list("")
                provider.disconnect()
            }
            _state.update {
                it.copy(signingCloud = it.signingCloud.copy(
                    busy = false,
                    connected = result.isSuccess,
                    message = result.fold(
                        onSuccess = { str(R.string.signing_cloud_connected) },
                        onFailure = { e -> signingErrorText(e) },
                    ),
                    messageIsError = result.isFailure,
                ))
            }
        }
    }

    fun backupSigningCloudNow() {
        viewModelScope.launch(Dispatchers.IO) { runCloudBackup() }
    }

    fun restoreSigningCloud() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingCloud = it.signingCloud.copy(busy = true, message = null)) }
            val config = cloudConfig()
            val result = runCatching {
                val provider = CloudStorageRegistry.create(config.providerId, config.connection)
                if (!provider.isConnected) provider.connect()
                val passphrase = signingCipher.decrypt(config.passphraseEnc)?.toCharArray()
                    ?: throw UserFacingException(str(R.string.signing_cloud_passphrase_missing))
                try {
                    signingCloudManager.restore(provider, passphrase, cloudTempDir())
                } finally {
                    passphrase.fill('\u0000')
                }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(keys = runCatching { signingKeys.list() }.getOrDefault(emptyList())),
                    signingCloud = it.signingCloud.copy(
                        busy = false,
                        message = result.fold(
                            onSuccess = { outcome -> str(R.string.signing_cloud_restored, outcome.restored) },
                            onFailure = { e -> signingErrorText(e) },
                        ),
                        messageIsError = result.isFailure,
                    ),
                )
            }
            result.onSuccess { saveCloudConfig(cloudConfig().copy(lastRestoreAt = System.currentTimeMillis())) }
        }
    }

    /**
     * Backs up every vault key to the configured storage when auto-backup is on. Called after a key
     * is added/removed and (periodically) while the app is active; it never runs in the OS background.
     */
    fun maybeAutoBackupSigning() {
        val config = cloudConfig()
        if (!config.enabled || !config.passphraseConfigured || config.connection.isBlank()) return
        // B13: reading the vault index is disk I/O; never do it on the caller's (main) thread.
        viewModelScope.launch(Dispatchers.IO) {
            if (runCatching { signingKeys.list() }.getOrDefault(emptyList()).isEmpty()) return@launch
            runCloudBackup()
        }
    }

    private fun runCloudBackup() {
        if (_state.value.signingCloud.busy) return
        val vaultKeys = runCatching { signingKeys.list() }.getOrDefault(emptyList())
        if (vaultKeys.isEmpty()) {
            // Nothing to encrypt/upload: say exactly what is missing instead of a provider error.
            _state.update {
                it.copy(signingCloud = it.signingCloud.copy(
                    busy = false,
                    message = str(R.string.signing_cloud_no_keys),
                    messageIsError = true,
                ))
            }
            return
        }
        _state.update { it.copy(signingCloud = it.signingCloud.copy(busy = true, message = null)) }
        val config = cloudConfig()
        val result = runCatching {
            val provider = CloudStorageRegistry.create(config.providerId, config.connection)
            if (!provider.isConnected) provider.connect()
            val passphrase = signingCipher.decrypt(config.passphraseEnc)?.toCharArray()
                ?: throw UserFacingException(str(R.string.signing_cloud_passphrase_missing))
            try {
                signingCloudManager.backup(provider, passphrase, config.keepVersions, cloudTempDir())
            } finally {
                passphrase.fill('\u0000')
            }
        }
        result.fold(
            onSuccess = { outcome ->
                saveCloudConfig(config.copy(
                    lastBackupAt = outcome.timestamp,
                    lastBackupKeyCount = outcome.keyCount,
                    lastBackupFingerprints = outcome.fingerprints,
                    lastBackupError = "",
                ))
            },
            onFailure = { e ->
                saveCloudConfig(config.copy(lastBackupError = signingErrorText(e)))
            },
        )
        _state.update {
            it.copy(signingCloud = it.signingCloud.copy(
                busy = false,
                message = result.fold(
                    onSuccess = { outcome ->
                        // B14: the upload succeeded; only cleanup of old versions failed.
                        if (outcome.pruneError != null) {
                            str(R.string.signing_cloud_backed_up_prune_warning, outcome.keyCount)
                        } else {
                            str(R.string.signing_cloud_backed_up, outcome.keyCount)
                        }
                    },
                    onFailure = { e -> signingErrorText(e) },
                ),
                messageIsError = result.isFailure,
            ))
        }
    }

    // --- Per-project status, Signiffia binding & cloud backup (Phase 6.5) -------------------

    private fun projectCloudConfig(projectId: String): ProjectCloudBackup =
        ProjectCloudBackupStore.get(preferences.projectCloudBackupsJson, projectId)

    private fun saveProjectCloudConfig(projectId: String, config: ProjectCloudBackup) {
        preferences.projectCloudBackupsJson =
            ProjectCloudBackupStore.put(preferences.projectCloudBackupsJson, projectId, config)
    }

    private fun replaceProject(project: Project) {
        _state.update { state ->
            state.copy(
                projects = state.projects.map { if (it.id == project.id) project else it },
                activeProject = state.activeProject?.let { if (it.id == project.id) project else it },
            )
        }
        preferences.saveProjects(_state.value.projects)
    }

    /** Recomputes the three honest status lamps for every project (runs git per workspace on IO). */
    fun refreshProjectStatuses() {
        viewModelScope.launch(Dispatchers.IO) {
            val vaultIds = runCatching { signingKeys.list().map { it.id }.toSet() }.getOrDefault(emptySet())
            val projects = _state.value.projects
            val filesDir = getApplication<Application>().filesDir
            val statuses = projects.associate { project ->
                val workspace = File(filesDir, "workspaces/${project.id}")
                val git = GitStatusInspector.inspect(workspace, runGit = true)
                val cloud = ProjectCloudBackupStore.get(preferences.projectCloudBackupsJson, project.id)
                project.id to ProjectStatusEngine.compute(project, git, vaultIds, cloud)
            }
            _state.update { it.copy(projectStatuses = statuses) }
        }
    }

    fun setProjectCloudEnabled(projectId: String, enabled: Boolean) {
        saveProjectCloudConfig(projectId, projectCloudConfig(projectId).copy(enabled = enabled))
        refreshProjectStatuses()
        if (enabled) maybeAutoBackupProject(projectId)
    }

    fun setProjectCloudProvider(projectId: String, providerId: String) {
        saveProjectCloudConfig(projectId, projectCloudConfig(projectId).copy(providerId = providerId, connection = ""))
        refreshProjectStatuses()
    }

    fun setProjectCloudConnection(projectId: String, connection: String) {
        saveProjectCloudConfig(projectId, projectCloudConfig(projectId).copy(connection = connection))
        refreshProjectStatuses()
    }

    fun setProjectCloudAutoBackup(projectId: String, autoBackup: Boolean) {
        saveProjectCloudConfig(projectId, projectCloudConfig(projectId).copy(autoBackup = autoBackup))
    }

    fun setProjectCloudKeepVersions(projectId: String, keepVersions: Int) {
        val clamped = keepVersions.coerceIn(SigningCloudConfig.MIN_KEEP_VERSIONS, SigningCloudConfig.MAX_KEEP_VERSIONS)
        saveProjectCloudConfig(projectId, projectCloudConfig(projectId).copy(keepVersions = clamped))
    }

    fun setProjectCloudPassphrase(projectId: String, passphrase: String) {
        // B5: same as the vault passphrase - a keystore failure must not take the app down.
        val enc = runCatching { if (passphrase.isBlank()) "" else signingCipher.encrypt(passphrase) }
            .getOrElse { error ->
                _state.update {
                    it.copy(projectBackup = it.projectBackup.copy(
                        message = signingErrorText(error),
                        messageIsError = true,
                    ))
                }
                return
            }
        saveProjectCloudConfig(projectId, projectCloudConfig(projectId).copy(passphraseEnc = enc))
    }

    fun bindSigningKeyToProject(projectId: String, keyId: String) {
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        // B9: only ever bind a key that is actually in the vault, never an arbitrary id.
        viewModelScope.launch(Dispatchers.IO) {
            val record = runCatching { signingKeys.get(keyId) }.getOrNull()
            if (record == null) {
                _state.update {
                    it.copy(projectBackup = it.projectBackup.copy(
                        message = str(R.string.project_signing_key_missing),
                        messageIsError = true,
                    ))
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                val current = _state.value.projects.firstOrNull { it.id == projectId } ?: return@withContext
                replaceProject(
                    current.copy(signingKeyIds = (current.signingKeyIds + record.id).distinct()),
                )
                refreshProjectStatuses()
            }
        }
    }

    fun unbindSigningKeyFromProject(projectId: String, keyId: String) {
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        replaceProject(project.copy(signingKeyIds = project.signingKeyIds - keyId))
        refreshProjectStatuses()
    }

    fun connectProjectCloud(projectId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(busy = true, message = null)) }
            val config = projectCloudConfig(projectId)
            val result = runCatching {
                val provider = CloudStorageRegistry.create(config.providerId, config.connection)
                provider.connect()
                provider.list("")
                provider.disconnect()
            }
            _state.update {
                it.copy(projectBackup = it.projectBackup.copy(
                    busy = false,
                    message = result.fold(
                        onSuccess = { str(R.string.project_cloud_connected) },
                        onFailure = { e -> signingErrorText(e) },
                    ),
                ))
            }
        }
    }

    fun backupProjectNow(projectId: String) {
        viewModelScope.launch(Dispatchers.IO) { runProjectBackup(projectId) }
    }

    private fun maybeAutoBackupProject(projectId: String) {
        val config = projectCloudConfig(projectId)
        if (!config.enabled || !config.autoBackup || !config.passphraseConfigured || config.connection.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) { runProjectBackup(projectId) }
    }

    private fun runProjectBackup(projectId: String) {
        if (_state.value.projectBackup.busy) return
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        if (project.signingKeyIds.isEmpty()) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(message = str(R.string.project_backup_no_key))) }
            return
        }
        val config = projectCloudConfig(projectId)
        _state.update { it.copy(projectBackup = it.projectBackup.copy(busy = true, message = null)) }
        val result = runCatching {
            val records = project.signingKeyIds.mapNotNull { signingKeys.get(it) }
            val entries = signingKeys.backupEntries(records)
            val provider = CloudStorageRegistry.create(config.providerId, config.connection)
            if (!provider.isConnected) provider.connect()
            val passphrase = signingCipher.decrypt(config.passphraseEnc)?.toCharArray()
                ?: throw UserFacingException(str(R.string.signing_cloud_passphrase_missing))
            try {
                projectBackupManager.backup(
                    provider, project, projectWorkspaceRoot(project), entries,
                    passphrase, config.keepVersions, cloudTempDir(),
                )
            } finally {
                passphrase.fill('\u0000')
            }
        }
        result.fold(
            onSuccess = { outcome ->
                saveProjectCloudConfig(projectId, config.copy(
                    lastBackupAt = outcome.timestamp,
                    lastBackupFingerprints = outcome.fingerprints,
                    lastBackupError = "",
                ))
            },
            onFailure = { e ->
                saveProjectCloudConfig(projectId, config.copy(lastBackupError = signingErrorText(e)))
            },
        )
        refreshProjectStatuses()
        _state.update {
            it.copy(projectBackup = it.projectBackup.copy(
                busy = false,
                message = result.fold(
                    onSuccess = { outcome -> projectBackupMessage(outcome) },
                    onFailure = { e -> signingErrorText(e) },
                ),
            ))
        }
    }

    /**
     * Builds the backup confirmation. A backup is never described as complete when it silently
     * dropped files: private signing keys and symlinks are excluded on purpose, so the user is
     * told exactly how many items were left out and which ones.
     */
    private fun projectBackupMessage(outcome: ProjectBackupOutcome): String {
        val done = str(R.string.project_backup_done)
        if (outcome.omittedCount <= 0) return done
        val shown = outcome.omittedSamples.take(PROJECT_BACKUP_OMISSION_SAMPLES)
        val remaining = outcome.omittedCount - shown.size
        val detail = if (remaining > 0) {
            shown.joinToString(", ") + " " + str(R.string.project_backup_omitted_more, remaining)
        } else {
            shown.joinToString(", ")
        }
        return str(R.string.project_backup_omitted, outcome.omittedCount, detail)
    }

    /** Restores the newest backup for a project: source + `.git` + bound keys (fingerprints verified). */
    fun restoreProjectFromCloud(projectId: String) {
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        val config = projectCloudConfig(projectId)
        if (!config.passphraseConfigured || config.connection.isBlank()) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(message = str(R.string.signing_cloud_passphrase_missing))) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(busy = true, message = null)) }
            val result = runCatching {
                val provider = CloudStorageRegistry.create(config.providerId, config.connection)
                if (!provider.isConnected) provider.connect()
                val passphrase = signingCipher.decrypt(config.passphraseEnc)?.toCharArray()
                    ?: throw UserFacingException(str(R.string.signing_cloud_passphrase_missing))
                try {
                    val outcome = projectBackupManager.restore(
                        provider, project.slug, passphrase, projectWorkspaceRoot(project), cloudTempDir(),
                    )
                    remapBoundKeys(outcome.project.signingKeyIds, outcome.keys)
                } finally {
                    passphrase.fill('\u0000')
                }
            }
            result.fold(
                onSuccess = { replaceProject(project.copy(signingKeyIds = it)) },
                onFailure = { },
            )
            refreshProjectStatuses()
            _state.update {
                it.copy(projectBackup = it.projectBackup.copy(
                    busy = false,
                    message = result.fold(
                        onSuccess = { str(R.string.project_restore_done) },
                        onFailure = { e -> signingErrorText(e) },
                    ),
                ))
            }
        }
    }

    /** Restores only the bound signing keys for a project (fingerprints verified), leaving source intact. */
    fun restoreProjectKeysOnlyFromCloud(projectId: String) {
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        val config = projectCloudConfig(projectId)
        if (!config.passphraseConfigured || config.connection.isBlank()) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(message = str(R.string.signing_cloud_passphrase_missing))) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(busy = true, message = null)) }
            val result = runCatching {
                val provider = CloudStorageRegistry.create(config.providerId, config.connection)
                if (!provider.isConnected) provider.connect()
                val passphrase = signingCipher.decrypt(config.passphraseEnc)?.toCharArray()
                    ?: throw UserFacingException(str(R.string.signing_cloud_passphrase_missing))
                try {
                    val keys = projectBackupManager.restoreKeysOnly(provider, project.slug, passphrase, cloudTempDir())
                    remapBoundKeys(project.signingKeyIds, keys)
                } finally {
                    passphrase.fill('\u0000')
                }
            }
            result.fold(
                onSuccess = { replaceProject(project.copy(signingKeyIds = it)) },
                onFailure = { },
            )
            refreshProjectStatuses()
            _state.update {
                it.copy(projectBackup = it.projectBackup.copy(
                    busy = false,
                    message = result.fold(
                        onSuccess = { str(R.string.project_restored_keys) },
                        onFailure = { e -> signingErrorText(e) },
                    ),
                ))
            }
        }
    }

    /** Restores keys into the vault and remaps the project's bound ids to the (possibly new) records. */
    private fun remapBoundKeys(boundIds: List<String>, keys: List<com.mobileharness.code.signing.BackupEntry>): List<String> {
        if (keys.isEmpty()) return boundIds
        val restoredRecords = signingKeys.restore(keys)
        val idMap = keys.zip(restoredRecords).associate { (entry, record) -> entry.id to record.id }
        return boundIds.map { idMap[it] ?: it }
    }

    fun listProjectSlugsFromCloud(providerId: String, connection: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(loadingSlugs = true, message = null)) }
            val result = runCatching {
                val provider = CloudStorageRegistry.create(providerId, connection)
                if (!provider.isConnected) provider.connect()
                projectBackupManager.listProjectSlugs(provider)
            }
            _state.update {
                it.copy(projectBackup = it.projectBackup.copy(
                    loadingSlugs = false,
                    availableSlugs = result.getOrDefault(emptyList()),
                    message = result.exceptionOrNull()?.let { e -> signingErrorText(e) },
                ))
            }
        }
    }

    fun clearProjectBackupSlugs() {
        _state.update { it.copy(projectBackup = it.projectBackup.copy(availableSlugs = emptyList())) }
    }

    /** Loads an existing project backup from cloud into a fresh workspace and vault entry. */
    fun loadExistingProjectFromCloud(slug: String, providerId: String, connection: String, passphrase: String) {
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(projectBackup = it.projectBackup.copy(busy = true, message = null)) }
            val result = runCatching {
                val provider = CloudStorageRegistry.create(providerId, connection)
                if (!provider.isConnected) provider.connect()
                val pass = passphrase.toCharArray()
                try {
                    val projectId = java.util.UUID.randomUUID().toString()
                    val target = File(getApplication<Application>().filesDir, "workspaces/$projectId")
                    val outcome = projectBackupManager.restore(provider, slug, pass, target, cloudTempDir())
                    val restoredRecords = signingKeys.restore(outcome.keys)
                    val idMap = outcome.keys.zip(restoredRecords).associate { (entry, record) -> entry.id to record.id }
                    val boundIds = outcome.project.signingKeyIds.map { idMap[it] ?: it }
                    outcome.project.copy(id = projectId, signingKeyIds = boundIds)
                } finally {
                    pass.fill('\u0000')
                }
            }
            result.onSuccess { project ->
                val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
                preferences.saveProjectChats(project.id, listOf(firstChat))
                _state.update { current ->
                    current.copy(
                        projects = listOf(project) + current.projects,
                        projectBackup = current.projectBackup.copy(busy = false, message = str(R.string.project_restore_done)),
                    )
                }
                preferences.saveProjects(_state.value.projects)
                openProject(project)
                refreshProjectStatuses()
            }.onFailure { e ->
                _state.update {
                    it.copy(projectBackup = it.projectBackup.copy(busy = false, message = signingErrorText(e)))
                }
            }
        }
    }

    /** Resolves a vault key and runs the existing guest release pipeline with it. */
    fun runReleasePipelineWithVaultKey(keyId: String, alias: String?) {
        val project = _state.value.activeProject
        if (project == null) {
            _state.update { it.copy(releaseUi = it.releaseUi.copy(message = str(R.string.release_signing_requires_project))) }
            return
        }
        if (_state.value.releaseUi.running) return
        viewModelScope.launch(Dispatchers.IO) {
            val resolved = runCatching {
                val record = signingKeys.get(keyId) ?: throw UserFacingException(str(R.string.signing_vault_missing))
                val effectiveAlias = alias?.takeIf { it.isNotBlank() } ?: record.primaryAlias
                val (store, keys) = signingKeys.passwords(record)
                val file = signingKeys.keystoreFile(record)
                val keyPassword = keys[effectiveAlias] ?: store
                ReleaseSigningConfig(
                    keystorePath = file.absolutePath,
                    keyAlias = effectiveAlias,
                    storePassword = String(store),
                    keyPassword = String(keyPassword),
                )
            }
            val config = resolved.getOrElse { e ->
                _state.update { it.copy(releaseUi = it.releaseUi.copy(message = signingErrorText(e))) }
                return@launch
            }
            // Same read-only pre-flight as the other Gradle entry points: critical thermal state or
            // exhausted memory refuses the release build; nothing already running is disturbed.
            heavyBuildBlockedMessage()?.let { message ->
                _state.update { it.copy(releaseUi = it.releaseUi.copy(message = message)) }
                return@launch
            }
            _state.update {
                it.copy(releaseUi = it.releaseUi.copy(running = true, message = null, stages = emptyList(), success = false, signedApkPath = null, sha256 = null))
            }
            val runner = ReleasePipelineRunner(getApplication())
            val outputDir = File(releaseKeystoreDir(), "output").apply { mkdirs() }
            val outcome = runCatching {
                runner.runProjectRelease(
                    installer = installer,
                    projectRoot = projectWorkspaceRoot(project),
                    signing = config,
                    outputDir = outputDir,
                    jvmArgs = resolveGradleMemoryProfile().jvmArgs,
                )
            }.getOrElse { error ->
                ReleasePipelineOutcome(success = false, stages = listOf(ReleaseStageResult(ReleasePipelineStage.FAILED, false, error.message ?: error::class.java.simpleName)))
            }
            _state.update { state ->
                state.copy(
                    releaseUi = state.releaseUi.copy(
                        running = false,
                        success = outcome.success,
                        signedApkPath = if (outcome.success) File(outputDir, "signed.apk").takeIf { it.isFile }?.absolutePath else null,
                        sha256 = outcome.sha256,
                        stages = outcome.stages,
                        message = if (outcome.success) str(R.string.release_signing_success) else str(R.string.release_signing_failed),
                    ),
                )
            }
        }
    }

    /** Signs an arbitrary APK/AAB/split file selected on-device, in-process via apksig. */
    fun signExternalArtifact(inputUri: Uri, keyId: String, alias: String?, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, outputUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null, report = null)) }
            val result = runCatching {
                val input = copyUriToTemp(inputUri, ".artifact")
                try {
                    val record = signingKeys.get(keyId) ?: throw UserFacingException(str(R.string.signing_vault_missing))
                    val effectiveAlias = alias?.takeIf { it.isNotBlank() } ?: record.primaryAlias
                    val identity = signingKeys.resolveIdentity(record, effectiveAlias)
                    val schemes = SchemeOptions(v1 = v1, v2 = v2, v3 = v3, v4 = v4)
                    val output = File(getApplication<Application>().cacheDir, "signed-" + UUID.randomUUID().toString().take(8) + ".apk")
                    try {
                        val outcome = when {
                            SplitArchive.isSplitArchive(input) ->
                                SplitArchive.sign(input, output, identity, schemes, workDir = File(getApplication<Application>().cacheDir, "split-work").apply { mkdirs() }).let { split ->
                                    formatSplitReport(split.parts.map { it.name }, split.warnings)
                                }
                            input.name.endsWith(".aab", ignoreCase = true) ->
                                SigningEngine.signBundle(input, output, identity).let { formatVerificationReport(it.report) }
                            else ->
                                SigningEngine.signApk(input, output, identity, schemes).let { formatVerificationReport(it.report) }
                        }
                        writeTempToUri(outputUri, output)
                        outcome
                    } finally {
                        output.delete()
                    }
                } finally {
                    input.delete()
                }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        report = result.getOrNull(),
                        message = result.exceptionOrNull()?.let { e -> signingErrorText(e) } ?: str(R.string.signing_vault_signed),
                        messageIsError = result.isFailure,
                    ),
                )
            }
        }
    }

    fun verifyExternalArtifact(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null, report = null)) }
            val result = runCatching {
                val input = copyUriToTemp(uri, ".artifact")
                try {
                    when {
                        SplitArchive.isSplitArchive(input) -> SplitArchive.verify(input, workDir = File(getApplication<Application>().cacheDir, "verify-work").apply { mkdirs() }).let { split ->
                            split.parts.joinToString("\n\n") { (name, report) -> "$name\n" + formatVerificationReport(report) }
                        }
                        input.name.endsWith(".aab", ignoreCase = true) -> formatVerificationReport(SigningEngine.verifyJar(input))
                        else -> formatVerificationReport(SigningEngine.verify(input))
                    }
                } finally {
                    input.delete()
                }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        report = result.getOrNull(),
                        message = if (result.isSuccess) null else signingErrorText(result.exceptionOrNull() ?: IllegalStateException()),
                        messageIsError = result.isFailure,
                    ),
                )
            }
        }
    }

    fun compareExternalSignatures(uriA: Uri, uriB: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(signingVault = it.signingVault.copy(busy = true, message = null, report = null)) }
            val result = runCatching {
                val a = copyUriToTemp(uriA, ".a"); val b = copyUriToTemp(uriB, ".b")
                try {
                    val ra = SigningEngine.verify(a); val rb = SigningEngine.verify(b)
                    val cmp: SignatureComparison = SigningEngine.compareSigners(ra, rb)
                    buildString {
                        appendLine("Old signers: " + cmp.oldFingerprints.joinToString())
                        appendLine("New signers: " + cmp.newFingerprints.joinToString())
                        appendLine("Same signer: " + cmp.sameSigner)
                        appendLine("Upgrade compatible: " + cmp.upgradeCompatible)
                        appendLine("Signer changed: " + cmp.signerChanged)
                    }
                } finally { a.delete(); b.delete() }
            }
            _state.update {
                it.copy(
                    signingVault = it.signingVault.copy(
                        busy = false,
                        report = result.getOrNull(),
                        message = if (result.isSuccess) null else signingErrorText(result.exceptionOrNull() ?: IllegalStateException()),
                        messageIsError = result.isFailure,
                    ),
                )
            }
        }
    }

    private fun formatVerificationReport(r: VerificationReport): String = buildString {
        appendLine("Verified: " + r.verified)
        appendLine("Schemes — v1: " + r.v1 + ", v2: " + r.v2 + ", v3: " + r.v3 + ", v31: " + r.v31 + ", v4: " + r.v4)
        if (r.signers.isNotEmpty()) {
            appendLine("Signers:")
            r.signers.forEach { s -> appendLine("  " + s.sha256 + "  " + s.subject) }
        }
        if (r.errors.isNotEmpty()) { appendLine("Errors:"); r.errors.forEach { appendLine("  " + it) } }
        if (r.warnings.isNotEmpty()) { appendLine("Warnings:"); r.warnings.forEach { appendLine("  " + it) } }
        if (r.notes.isNotEmpty()) { appendLine("Notes:"); r.notes.forEach { appendLine("  " + it) } }
    }

    private fun formatSplitReport(parts: List<String>, warnings: List<String>): String = buildString {
        appendLine("Signed split parts:")
        parts.forEach { appendLine("  " + it) }
        if (warnings.isNotEmpty()) { appendLine("Warnings:"); warnings.forEach { appendLine("  " + it) } }
    }

    init {
        loadTemplateCatalog()
        refreshSigningKeys()
        viewModelScope.launch {
            AndroidAppInstaller.events.collect { event ->
                if (event.operationId != pendingAndroidInstallId) return@collect
                val project = _state.value.activeProject
                val launchRequested = pendingAndroidInstallLaunch
                pendingAndroidInstallId = null
                pendingAndroidInstallLaunch = false
                if (event.success) {
                    if (event.launched) androidLaunchAtMillis = System.currentTimeMillis()
                    val message = when {
                        event.launched -> str(R.string.an_app_installed_launched)
                        launchRequested -> str(R.string.an_app_installed_no_launcher)
                        else -> str(R.string.an_apk_installed)
                    }
                    _state.update {
                        it.copy(
                            androidBuildRunning = false,
                            androidBuildPhase = AndroidBuildPhase.SUCCEEDED,
                            androidBuildStage = AndroidBuildStage.COMPLETE,
                            androidBuildMessage = message,
                            androidBuildFinishedAtMillis = System.currentTimeMillis(),
                            toastMessage = message,
                        )
                    }
                    project?.let { saveAndroidBuildRecord(it.id) }
                    refreshAndroidApkInfo()
                } else {
                    val message = event.message ?: str(R.string.an_apk_install_failed)
                    _state.update {
                        it.copy(
                            androidBuildRunning = false,
                            androidBuildPhase = AndroidBuildPhase.FAILED,
                            androidBuildStage = AndroidBuildStage.FAILED,
                            androidBuildMessage = message,
                            androidBuildIssues = listOf(AndroidBuildIssue(title = str(R.string.rt_apk_install_failed), detail = message)),
                            androidBuildFinishedAtMillis = System.currentTimeMillis(),
                            toastMessage = message,
                        )
                    }
                    project?.let { saveAndroidBuildRecord(it.id) }
                }
            }
        }
        // GitHub's official CLI owns its OAuth credential. Remove credentials from
        // the retired custom OAuth implementation and discover the real CLI status.
        vault.remove(LEGACY_GITHUB_TOKEN_KEY)
        viewModelScope.launch { refreshGitHubConnection() }
        RuntimeSetupController.restore(application)
        viewModelScope.launch(Dispatchers.IO) {
            for (pending in transcriptWrites) {
                delay(TRANSCRIPT_WRITE_DEBOUNCE_MS)
                val latestByChat = linkedMapOf((pending.projectId to pending.chatId) to pending)
                while (true) {
                    val next = transcriptWrites.tryReceive().getOrNull() ?: break
                    latestByChat[next.projectId to next.chatId] = next
                }
                latestByChat.values.forEach { latest ->
                    preferences.saveMessages(latest.projectId, latest.chatId, latest.messages)
                }
            }
        }
        viewModelScope.launch { dshRuntime.events.collect(::onRuntimeEvent) }
        viewModelScope.launch { antigravityRuntime.events.collect(::onRuntimeEvent) }
        // Goose was the only built-in bridge whose event flow had no collector, so its streamed
        // replies and interactive approval prompts never reached the UI (in chat or orchestration).
        // Registered exactly once, here, alongside the other three bridges.
        viewModelScope.launch { gooseRuntime.events.collect(::onRuntimeEvent) }
        viewModelScope.launch {
            // A model list belongs to one signed-in account, so remember whose it is and drop
            // it when that account goes away or changes. Otherwise a stale list from a previous
            // Google account stays selectable and every task fails on an unknown model.
            var previousAccount = preferences.antigravityAccountEmail.takeIf(String::isNotBlank)
            var previousStatus: AntigravityAuthStatus? = null
            antigravityAuthController.state.collect { auth ->
                val account = auth.accountEmail?.takeIf { it.isNotBlank() }
                val accountChanged = account != null && previousAccount != null && account != previousAccount
                if (auth.status == AntigravityAuthStatus.SIGNED_OUT || accountChanged) {
                    clearAntigravityModelCache()
                }
                val justSignedIn = auth.status == AntigravityAuthStatus.SIGNED_IN &&
                    previousStatus != AntigravityAuthStatus.SIGNED_IN
                if (account != null) previousAccount = account
                previousStatus = auth.status
                _state.update { it.copy(antigravityAuth = auth) }
                // Populate the picker for the account that just connected.
                if (justSignedIn && _state.value.antigravityModels.isEmpty()) {
                    refreshAntigravityModels(quiet = true)
                }
                auth.authorizationUrl?.takeIf { it != lastOpenedAntigravityAuthUrl }?.let { url ->
                    lastOpenedAntigravityAuthUrl = url
                    runCatching {
                        getApplication<Application>().startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure {
                        _state.update { state -> state.copy(toastMessage = str(R.string.vm_browser_open_failed_signin)) }
                    }
                }
            }
        }
        if (antigravityAuthController.hasOfficialCredential() &&
            (!preferences.antigravitySignedIn || preferences.antigravityAccountEmail.isBlank())
        ) {
            viewModelScope.launch { antigravityAuthController.beginLogin() }
        }
        if (!preferences.legacySeededCredentialRemoved) {
            vault.remove(ProviderKind.CUSTOM.name)
            preferences.legacySeededCredentialRemoved = true
            _state.update { current ->
                if (current.provider.kind == ProviderKind.CUSTOM) {
                    current.copy(provider = current.provider.copy(hasSecret = false))
                } else current
            }
        }
        if (
            BuildConfig.TEST_OPENROUTER_API_KEY.isNotBlank() &&
            preferences.testProviderDefaultsVersion < TEST_PROVIDER_DEFAULTS_VERSION
        ) {
            val testProvider = ProviderProfile(
                kind = ProviderKind.CUSTOM,
                baseUrl = TEST_OPENROUTER_BASE_URL,
                model = TEST_OPENROUTER_MODEL,
                hasSecret = true,
            )
            vault.put(ProviderKind.CUSTOM.name, BuildConfig.TEST_OPENROUTER_API_KEY)
            preferences.saveProvider(testProvider, _state.value.agentKind)
            preferences.testProviderDefaultsVersion = TEST_PROVIDER_DEFAULTS_VERSION
            _state.update { it.copy(provider = testProvider) }
        }

        val loadedProjects = preferences.loadProjects()
        val cleanedProjects = loadedProjects.filter { project ->
            if (project.kind == ProjectKind.QUICK_PROJECT) {
                val chats = preferences.loadProjectChats(project.id)
                val userMessages = chats.sumOf { preferences.loadMessages(project.id, it.id).count { m -> m.fromUser } }
                val workspaceDir = File(application.filesDir, "workspaces/${project.id}")
                val userFiles = if (workspaceDir.isDirectory) {
                    workspaceDir.walkTopDown().filter { file ->
                        file.isFile && !file.name.startsWith(".claude") && file.name != ".pocket-dev-stacks.json"
                    }.count()
                } else 0
                val keep = userMessages > 0 || userFiles > 0
                if (!keep) {
                    workspaceDir.deleteRecursively()
                    terminalHistoryFile(project.id).delete()
                    preferences.deleteProjectChats(project.id)
                }
                keep
            } else true
        }
        if (cleanedProjects.size != loadedProjects.size) {
            preferences.saveProjects(cleanedProjects)
            _state.update { it.copy(projects = cleanedProjects) }
        }
    }

    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val _terminalLines = MutableStateFlow<List<TerminalOutputLine>>(emptyList())
    val terminalLines: StateFlow<List<TerminalOutputLine>> = _terminalLines.asStateFlow()

    private val _isTerminalRunning = MutableStateFlow(false)
    val isTerminalRunning: StateFlow<Boolean> = _isTerminalRunning.asStateFlow()

    private val _terminalLiveOutput = MutableStateFlow("")
    val terminalLiveOutput: StateFlow<String> = _terminalLiveOutput.asStateFlow()

    private val _terminalCurrentCommand = MutableStateFlow<String?>(null)
    val terminalCurrentCommand: StateFlow<String?> = _terminalCurrentCommand.asStateFlow()

    // --- Interactive SSH terminal (Faza 2: PTY + VT100) --------------------------------------
    private var sshShellSession: SshShellSession? = null
    private var sshTerminalCols = 80
    private var sshTerminalRows = 24

    private val _sshTerminalLines = MutableStateFlow<List<List<TerminalCell>>>(emptyList())
    val sshTerminalLines: StateFlow<List<List<TerminalCell>>> = _sshTerminalLines.asStateFlow()

    private val _sshTerminalConnected = MutableStateFlow(false)
    val sshTerminalConnected: StateFlow<Boolean> = _sshTerminalConnected.asStateFlow()

    private val _sshTerminalConnecting = MutableStateFlow(false)
    val sshTerminalConnecting: StateFlow<Boolean> = _sshTerminalConnecting.asStateFlow()

    private val _sshTerminalError = MutableStateFlow<String?>(null)
    val sshTerminalError: StateFlow<String?> = _sshTerminalError.asStateFlow()

    fun runTerminalCommand(cmd: String) {
        val command = cmd.trim()
        if (command.isBlank() || _isTerminalRunning.value) return
        if (command == "clear") {
            _terminalLines.value = emptyList()
            return
        }
        _isTerminalRunning.value = true
        _terminalCurrentCommand.value = command
        _terminalLiveOutput.value = ""
        viewModelScope.launch {
            val (output, exitCode) = withContext(Dispatchers.IO) {
                runCatching {
                    if (!installer.isInstalled()) {
                        return@runCatching str(R.string.vm_linux_not_ready) to 1
                    }
                    val runtime = installer.installedRuntime()
                    val workspace = File(getApplication<Application>().filesDir, "workspaces/terminal").apply { mkdirs() }
                    val preparedCommand = prepareInteractiveShellCommand(command)
                    val proc = installer.process(
                        proot = runtime.proot,
                        rootfs = runtime.rootfs,
                        workspace = workspace,
                        environment = emptyMap(),
                        guestCommand = listOf("/usr/bin/bash", "-c", preparedCommand),
                    )
                    terminalProcess = proc
                    val native = proc as? NativeSpawnProcess
                    var offset = 0L
                    val streamed = StringBuilder()
                    var autoConfirmed = false
                    while (proc.isAlive || (native?.outputFile?.length() ?: 0L) > offset) {
                        val file = native?.outputFile
                        val available = (file?.length() ?: 0L) - offset
                        if (file == null || available <= 0) {
                            Thread.sleep(50)
                            continue
                        }
                        val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                        val count = RandomAccessFile(file, "r").use { input ->
                            input.seek(offset)
                            input.read(bytes)
                        }
                        if (count > 0) {
                            offset += count
                            streamed.append(bytes.decodeToString(0, count))
                            _terminalLiveOutput.value = sanitizeTerminalOutput(streamed.toString())
                                .trimEnd()
                                .takeLast(MAX_PROJECT_TERMINAL_OUTPUT)
                            if (!autoConfirmed && shouldAutoConfirmPackageCommand(command, streamed.toString())) {
                                proc.outputStream.write("y\n".toByteArray())
                                proc.outputStream.flush()
                                autoConfirmed = true
                            }
                        }
                    }
                    val exit = proc.waitFor()
                    runCatching { proc.outputStream.close() }
                    val out = sanitizeTerminalOutput(streamed.toString()).trim()
                    val finalOut = if (out.isNotEmpty() || exit == 0) out else str(R.string.vm_process_exited_code, exit)
                    finalOut to exit
                }.getOrElse { str(R.string.vm_error_with_message, it.message.orEmpty()) to 1 }
            }
            _terminalLines.update { it + TerminalOutputLine(command = command, output = output, exitCode = exitCode) }
            _terminalLiveOutput.value = ""
            _terminalCurrentCommand.value = null
            _isTerminalRunning.value = false
            terminalProcess = null
        }
    }

    fun sendTerminalInput(text: String) {
        sendProcessInput(terminalProcess, text)
    }

    fun interruptTerminalCommand() {
        interruptProcess(terminalProcess)
    }

    fun clearTerminal() {
        _terminalLines.value = emptyList()
    }

    fun requestProjectTerminalCommand(command: String) {
        val normalized = command.trim()
        if (normalized.isBlank() || _state.value.projectTerminalRunning || _state.value.androidBuildRunning || projectTerminalProcess?.isAlive == true) return
        if (requiresAndroidToolchain(normalized) && !installer.isStackInstalled(DevStack.ANDROID)) {
            _state.update {
                it.copy(toastMessage = str(R.string.vm_android_tools_missing))
            }
            return
        }
        if (isDestructiveTerminalCommand(normalized)) {
            _state.update { it.copy(pendingTerminalCommand = normalized) }
        } else {
            runProjectTerminalCommand(normalized)
        }
    }

    fun prepareProjectTerminalCommand(command: String) {
        val project = _state.value.activeProject ?: return
        if (command.isBlank() || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update {
            it.copy(
                projectTerminalCwd = projectGuestRoot(project),
                projectTerminalDraft = command.trim(),
            )
        }
    }

    fun consumeProjectTerminalDraft() {
        _state.update { it.copy(projectTerminalDraft = null) }
    }

    fun openProjectTerminal() {
        val project = _state.value.activeProject ?: return
        if (_state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { it.copy(projectTerminalCwd = projectGuestRoot(project)) }
    }

    fun confirmProjectTerminalCommand() {
        val command = _state.value.pendingTerminalCommand ?: return
        _state.update { it.copy(pendingTerminalCommand = null) }
        runProjectTerminalCommand(command)
    }

    fun cancelProjectTerminalCommand() {
        _state.update { it.copy(pendingTerminalCommand = null) }
    }

    private fun runProjectTerminalCommand(command: String) {
        val project = _state.value.activeProject ?: return
        if (_state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        val startingCwd = _state.value.projectTerminalCwd
        val existingLines = _state.value.projectTerminalLines
        // The interactive terminal is a PRoot guest process too, so it shares the app-wide cap of
        // two heavy guest processes. Admission is cooperative: on refusal nothing is started and no
        // running session is touched; the slot is released on every exit path below.
        val terminalOwner = "terminal:${project.id}"
        val admission = RuntimeAdmission.check(getApplication(), terminalOwner)
        if (!admission.allowed) {
            _state.update { it.copy(toastMessage = admission.refusal ?: RuntimeAdmission.DEFAULT_REFUSAL) }
            return
        }
        projectTerminalStopRequested = false
        val requestedPreviewUrl = detectServerUrl(command)
        _state.update {
            it.copy(
                projectTerminalRunning = true,
                projectTerminalLiveOutput = "",
                projectTerminalCommand = command,
                pendingTerminalCommand = null,
                previewReady = it.previewReady || requestedPreviewUrl != null,
                previewUrl = requestedPreviewUrl ?: it.previewUrl,
            )
        }
        // A long terminal command (gradle/npm/python/…) must keep the app process perceptible so
        // Android does not kill it the moment the user leaves Appbuilder. This mirrors the agent
        // bridges, which already hold the same foreground service for the whole run.
        viewModelScope.launch {
            try {
                startTerminalForegroundService(project)
                admission.warning?.let { warning -> _state.update { it.copy(toastMessage = warning) } }
                val result = withContext(Dispatchers.IO) {
                    runCatching { runProjectTerminalProcess(project.id, command, startingCwd) }
                        .getOrElse { error ->
                            ProjectTerminalResult(
                                output = str(R.string.vm_terminal_error, error.message ?: error::class.java.simpleName),
                                exitCode = 1,
                                cwd = startingCwd,
                            )
                        }
                }
                finishTerminalForegroundService(project, result.exitCode)
                val completedLine = TerminalOutputLine(
                    command = command,
                    output = result.output.ifBlank {
                        if (result.exitCode == 0) "" else str(R.string.vm_process_exited_code, result.exitCode)
                    },
                    exitCode = result.exitCode,
                )
                val updatedLines = (existingLines + completedLine).takeLast(MAX_PROJECT_TERMINAL_HISTORY)
                saveProjectTerminal(project.id, result.cwd, updatedLines)
                if (_state.value.activeProject?.id == project.id) {
                    _state.update {
                        it.copy(
                            projectTerminalLines = updatedLines,
                            projectTerminalLiveOutput = "",
                            projectTerminalRunning = false,
                            projectTerminalCwd = result.cwd,
                            projectTerminalCommand = null,
                        )
                    }
                    refreshProjectFiles()
                }
                projectTerminalProcess = null
                projectTerminalProjectId = null
                projectTerminalStopRequested = false
            } finally {
                RuntimeAdmission.release(terminalOwner)
            }
        }
    }

    fun stopProjectTerminalCommand() {
        if (!_state.value.projectTerminalRunning) return
        projectTerminalStopRequested = true
        viewModelScope.launch(Dispatchers.IO) {
            projectTerminalProcess?.destroy()
            delay(400)
            if (projectTerminalProcess?.isAlive == true) projectTerminalProcess?.destroyForcibly()
        }
    }

    fun sendProjectTerminalInput(text: String) {
        sendProcessInput(projectTerminalProcess, text)
    }

    fun interruptProjectTerminalCommand() {
        interruptProcess(projectTerminalProcess)
    }

    fun clearProjectTerminal() {
        val project = _state.value.activeProject ?: return
        if (_state.value.projectTerminalRunning) return
        _state.update { it.copy(projectTerminalLines = emptyList(), projectTerminalLiveOutput = "") }
        saveProjectTerminal(project.id, _state.value.projectTerminalCwd, emptyList())
    }

    fun refreshDeveloperDiagnostics() {
        if (diagnosticsJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastDiagnosticsRefreshAtElapsedMillis < DIAGNOSTICS_REFRESH_COOLDOWN_MS) return
        _state.update { it.copy(diagnostics = it.diagnostics.copy(loading = true)) }
        diagnosticsJob = viewModelScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { collectDeveloperDiagnostics() }
                lastDiagnosticsRefreshAtElapsedMillis = SystemClock.elapsedRealtime()
                _state.update { it.copy(diagnostics = snapshot) }
            } finally {
                diagnosticsJob = null
            }
        }
    }

    fun refreshDevTools() {
        if (devToolsJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastDevToolsRefreshAtElapsedMillis < DIAGNOSTICS_REFRESH_COOLDOWN_MS) return
        _state.update { it.copy(devTools = it.devTools.copy(loading = true)) }
        devToolsJob = viewModelScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { collectDevTools() }
                lastDevToolsRefreshAtElapsedMillis = SystemClock.elapsedRealtime()
                _state.update { it.copy(devTools = snapshot) }
            } finally {
                devToolsJob = null
            }
        }
    }

    private fun collectDevTools(): DevToolsState {
        val memory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        val runtime = Runtime.getRuntime()
        val deviceInfo = DeviceInfo.collect(getApplication())
        val cpuUsage = CpuUsageReader.readUsageNow()
        val crashLogs = CrashLogStore.read(getApplication())
        // Keep the wireless-ADB executor armed with the configured endpoint + paired key so route
        // detection reflects whether execution is actually possible (fail-closed otherwise).
        com.mobileharness.code.device.WirelessAdbStore.load(getApplication(), preferences.wirelessAdbEndpoint)
        val privilegedRoutes = PrivilegeController.detect(getApplication())
        val privilegedOptIns = PrivilegeRoute.entries.associateWith { preferences.privilegedOptIn(it) }
        return DevToolsState(
            loading = false,
            deviceInfo = deviceInfo,
            appPssBytes = memory.totalPss.toLong() * 1_024L,
            javaHeapBytes = runtime.totalMemory() - runtime.freeMemory(),
            javaHeapMaxBytes = runtime.maxMemory(),
            cpuUsage = cpuUsage,
            crashLogs = crashLogs,
            routingLog = RouteLog.snapshot(),
            mcpToolLog = McpToolLog.snapshot(),
            sshLog = SshLog.snapshot(),
            privilegedRoutes = privilegedRoutes,
            privilegedOptIns = privilegedOptIns,
            privilegedLog = PrivilegeEventLog.snapshot(),
            refreshedAtMillis = System.currentTimeMillis(),
        )
    }

    fun clearDevToolsRoutingLog() {
        RouteLog.clear()
        _state.update {
            it.copy(
                devTools = it.devTools.copy(routingLog = emptyList()),
                toastMessage = str(R.string.devtools_routing_log_cleared),
            )
        }
    }

    fun clearDevToolsMcpToolLog() {
        McpToolLog.clear()
        _state.update {
            it.copy(
                devTools = it.devTools.copy(mcpToolLog = emptyList()),
                toastMessage = str(R.string.devtools_mcp_tool_log_cleared),
            )
        }
    }

    fun togglePrivilegeRoute(route: PrivilegeRoute, enabled: Boolean) {
        preferences.setPrivilegedOptIn(route, enabled)
        PrivilegeController.recordOptInChange(route, enabled)
        val optIns = PrivilegeRoute.entries.associateWith { preferences.privilegedOptIn(it) }
        _state.update {
            it.copy(
                devTools = it.devTools.copy(
                    privilegedOptIns = optIns,
                    privilegedLog = PrivilegeEventLog.snapshot(),
                ),
            )
        }
    }

    fun setWirelessAdbEndpoint(endpoint: String) {
        preferences.wirelessAdbEndpoint = endpoint
        com.mobileharness.code.device.WirelessAdbStore.load(getApplication(), endpoint)
        val routes = PrivilegeController.detect(getApplication())
        _state.update {
            it.copy(
                devTools = it.devTools.copy(
                    privilegedRoutes = routes,
                    privilegedLog = PrivilegeEventLog.snapshot(),
                ),
            )
        }
    }

    /** Generates (or loads) the app's wireless-ADB key and returns its public-key line for pairing. */
    fun wirelessAdbPublicKey(): String? {
        val store = com.mobileharness.code.device.WirelessAdbStore
        store.ensureKey(getApplication())
        return store.publicKeyLine(getApplication())
    }

    fun requestShizukuPermission() {
        PrivilegeController.requestShizukuPermission { granted ->
            val routes = PrivilegeController.detect(getApplication())
            val optIns = PrivilegeRoute.entries.associateWith { preferences.privilegedOptIn(it) }
            _state.update {
                it.copy(
                    devTools = it.devTools.copy(
                        privilegedRoutes = routes,
                        privilegedOptIns = optIns,
                        privilegedLog = PrivilegeEventLog.snapshot(),
                    ),
                    toastMessage = str(
                        if (granted) R.string.devtools_privilege_stage_permission_granted
                        else R.string.devtools_privilege_stage_permission_denied,
                    ),
                )
            }
        }
    }

    fun runPrivilegeTest() {
        val devTools = _state.value.devTools
        val route = devTools.privilegedRoutes.firstOrNull { rs ->
            devTools.privilegedOptIns[rs.route] == true && rs.usable
        }
        if (route == null) {
            _state.update { it.copy(toastMessage = str(R.string.devtools_privilege_unavailable)) }
            return
        }
        _state.update { it.copy(devTools = it.devTools.copy(privilegedRunning = true, privilegedTestResult = null)) }
        viewModelScope.launch(Dispatchers.IO) {
            val request = when (route.route) {
                PrivilegeRoute.ROOT -> PrivilegeRequest(route.route, route.level, command = "id")
                else -> PrivilegeRequest(route.route, route.level, argv = listOf("id"))
            }
            val result = PrivilegeController.execute(request, route, devTools.privilegedOptIns[route.route] == true)
            val text = when (result.outcome) {
                PrivilegeOutcome.SUCCESS -> result.stdout.trim().ifBlank { "exit 0" }
                PrivilegeOutcome.TIMEOUT -> result.error ?: "timeout"
                PrivilegeOutcome.DENIED -> result.error ?: "denied"
                PrivilegeOutcome.ERROR -> {
                    val base = result.error ?: "error"
                    if (result.stderr.isNotBlank()) "$base: ${result.stderr.trim()}" else base
                }
            }
            withContext(Dispatchers.Main) {
                _state.update {
                    it.copy(
                        devTools = it.devTools.copy(
                            privilegedRunning = false,
                            privilegedTestResult = text,
                            privilegedLog = PrivilegeEventLog.snapshot(),
                        ),
                    )
                }
            }
        }
    }

    fun clearPrivilegedLog() {
        PrivilegeEventLog.clear()
        _state.update {
            it.copy(
                devTools = it.devTools.copy(privilegedLog = emptyList()),
                toastMessage = str(R.string.devtools_privilege_log_cleared),
            )
        }
    }

    /** Catalog of known device commands, grouped by READ/CONTROL/DESTRUCTIVE risk. */
    fun deviceCommandCatalog(): List<com.mobileharness.code.device.DeviceCommand> = DeviceCommandCatalog.all()

    /** Classifies a raw command into READ / CONTROL / DESTRUCTIVE (fail-closed). */
    fun classifyDeviceCommand(command: String): DeviceCommandRisk = DeviceCommandRisk.of(command)

    /**
     * Requests a device command. READ runs immediately; CONTROL asks once per session; DESTRUCTIVE
     * always asks. The command must pass [com.mobileharness.code.device.PrivilegeCommand] sanitization
     * and the existing [PrivilegePolicy]/route gate before anything runs.
     */
    fun requestDeviceCommand(command: String) {
        val sanitized = com.mobileharness.code.device.PrivilegeCommand.sanitizeCommand(command)
        if (sanitized == null) {
            _state.update { it.copy(toastMessage = "Invalid or empty command.") }
            return
        }
        val risk = DeviceCommandRisk.of(sanitized)
        _state.update { it.copy(deviceControl = it.deviceControl.copy(lastRisk = risk)) }
        when (DeviceControlSecurity.evaluate(sanitized, deviceApproval)) {
            is DeviceControlSecurity.Decision.Confirm -> {
                _state.update {
                    it.copy(
                        deviceControl = it.deviceControl.copy(
                            pendingConfirmationCommand = sanitized,
                            lastRisk = risk,
                        ),
                    )
                }
            }
            is DeviceControlSecurity.Decision.Run -> executeDeviceCommand(sanitized)
        }
    }

    fun confirmDeviceCommand() {
        val command = _state.value.deviceControl.pendingConfirmationCommand ?: return
        deviceApproval.approve(DeviceCommandRisk.of(command))
        _state.update {
            it.copy(
                deviceControl = it.deviceControl.copy(
                    pendingConfirmationCommand = null,
                    controlApproved = deviceApproval.controlApproved(),
                ),
            )
        }
        executeDeviceCommand(command)
    }

    fun cancelDeviceCommand() {
        _state.update { it.copy(deviceControl = it.deviceControl.copy(pendingConfirmationCommand = null)) }
    }

    fun clearDeviceAudit() {
        deviceAudit.clear()
        _state.update { it.copy(deviceControl = it.deviceControl.copy(auditEntries = emptyList())) }
    }

    /**
     * Runs a deep-research pass (QUICK/STANDARD/DEEP/EXTREME) through the central provider registry
     * with priority + fallback. Providers that require an API key are attempted when a key is
     * available; the keyless DuckDuckGo connector always works offline-of-keys. The report renders
     * sources, ranked by relevance, plus claim checks and confidence — never fabricating sources.
     */
    fun runDeepResearch(query: String, depth: ResearchDepth) {
        if (query.isBlank()) return
        _state.update { it.copy(researchRunning = true, researchReport = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val registry = ResearchRegistryFactory.build()
            val providerRegistry = ResearchProviderRegistry(registry)
            val priority = listOf(
                ResearchSource.DUCKDUCKGO, ResearchSource.MARGINALIA, ResearchSource.JINA,
                ResearchSource.FIRECRAWL, ResearchSource.LINKUP, ResearchSource.LANGSEARCH,
                ResearchSource.TAVILY, ResearchSource.BRAVE, ResearchSource.SERPER, ResearchSource.SERPAPI,
            )
            val eco = _state.value.ecoModeEnabled
            // There is no research-key store yet, so no keyed connector can be attempted. Rather
            // than pretending this is a full multi-provider pass, the report says so explicitly.
            val keys = emptyMap<ResearchSource, String>()
            val keyedUsable = priority.filter { source ->
                val connector = registry.get(source) ?: return@filter false
                connector.requiresKey() && !keys[source].isNullOrBlank()
            }
            val engine = DeepResearchEngine(search = { q ->
                providerRegistry.search(q, keys, priority, ResearchPolicy.maxResults(eco))
            })
            val report = engine.research(query, depth)
            val disclosure = if (keyedUsable.isEmpty()) "\n\n" + str(R.string.research_keyless_only) else ""
            withContext(Dispatchers.Main) {
                _state.update { it.copy(researchRunning = false, researchReport = report.render() + disclosure) }
            }
        }
    }

    private fun executeDeviceCommand(command: String) {
        val devTools = _state.value.devTools
        val route = devTools.privilegedRoutes.firstOrNull { rs -> devTools.privilegedOptIns[rs.route] == true && rs.usable }
        val risk = DeviceCommandRisk.of(command)
        if (route == null) {
            DeviceControlSecurity.audit(deviceAudit, command, "none", DeviceCommandOutcome.DENIED, "no usable privileged route")
            _state.update {
                it.copy(
                    deviceControl = it.deviceControl.copy(auditEntries = deviceAudit.entries()),
                    toastMessage = str(R.string.devtools_privilege_unavailable),
                )
            }
            return
        }
        _state.update { it.copy(deviceControl = it.deviceControl.copy(running = true, lastResult = null)) }
        viewModelScope.launch(Dispatchers.IO) {
            val request = when (route.route) {
                PrivilegeRoute.ROOT -> PrivilegeRequest(route.route, route.level, command = command)
                else -> PrivilegeRequest(route.route, route.level, argv = command.trim().split(Regex("\\s+")).filter(String::isNotBlank))
            }
            val result = PrivilegeController.execute(request, route, devTools.privilegedOptIns[route.route] == true)
            val text = when (result.outcome) {
                PrivilegeOutcome.SUCCESS -> result.stdout.trim().ifBlank { "exit 0" }
                PrivilegeOutcome.TIMEOUT -> result.error ?: "timeout"
                PrivilegeOutcome.DENIED -> result.error ?: "denied"
                PrivilegeOutcome.ERROR -> if (result.stderr.isNotBlank()) "${result.error ?: "error"}: ${result.stderr.trim()}" else (result.error ?: "error")
            }
            val outcome = when (result.outcome) {
                PrivilegeOutcome.SUCCESS -> DeviceCommandOutcome.SUCCESS
                PrivilegeOutcome.TIMEOUT -> DeviceCommandOutcome.TIMEOUT
                PrivilegeOutcome.DENIED -> DeviceCommandOutcome.DENIED
                PrivilegeOutcome.ERROR -> DeviceCommandOutcome.ERROR
            }
            DeviceControlSecurity.audit(deviceAudit, command, route.route.stableId, outcome, result.error.orEmpty())
            withContext(Dispatchers.Main) {
                _state.update {
                    it.copy(
                        deviceControl = it.deviceControl.copy(
                            running = false,
                            lastResult = text,
                            lastRisk = risk,
                            auditEntries = deviceAudit.entries(),
                        ),
                    )
                }
            }
        }
    }

    fun clearDevToolsCrashLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            CrashLogStore.clear(getApplication())
            val remaining = CrashLogStore.read(getApplication())
            withContext(Dispatchers.Main) {
                _state.update {
                    it.copy(
                        devTools = it.devTools.copy(crashLogs = remaining),
                        toastMessage = str(R.string.devtools_crashes_cleared),
                    )
                }
            }
        }
    }

    fun stopInactiveDeveloperProcesses() {
        viewModelScope.launch(Dispatchers.IO) {
            val current = _state.value
            if (!current.isRunning) {
                runCatching { claudeRuntime.stopActiveSession() }
                runCatching { dshRuntime.stopActiveSession() }
                runCatching { antigravityRuntime.stopActiveSession() }
            }
            if (!current.projectTerminalRunning) {
                projectTerminalProcess?.takeIf(Process::isAlive)?.destroyForcibly()
                projectTerminalProcess = null
            }
            if (!current.androidBuildRunning) {
                androidBuildProcess?.takeIf(Process::isAlive)?.destroyForcibly()
                androidBuildProcess = null
            }
            withContext(Dispatchers.Main) {
                _state.update { it.copy(toastMessage = str(R.string.diagnostics_inactive_stopped)) }
                lastDiagnosticsRefreshAtElapsedMillis = 0L
                refreshDeveloperDiagnostics()
            }
        }
    }

    fun clearDeveloperRuntimeCache() {
        val current = _state.value
        if (current.isRunning || current.projectTerminalRunning || current.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.diagnostics_cache_busy)) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            getApplication<Application>().cacheDir.listFiles().orEmpty()
                .filter { it.isFile && it.name.startsWith("runtime-output-") }
                .forEach { runCatching { it.delete() } }
            withContext(Dispatchers.Main) {
                _state.update { it.copy(toastMessage = str(R.string.diagnostics_cache_cleared)) }
                lastDiagnosticsRefreshAtElapsedMillis = 0L
                refreshDeveloperDiagnostics()
            }
        }
    }

    /** Drops only rebuildable or already-persisted data when Android reports memory pressure. */
    fun releaseMemoryCaches() {
        folderMetadataCache.clear()
        cachedRecentExitSummary = null
        _state.update { current ->
            current.copy(
                projectTerminalLines = current.projectTerminalLines.takeLast(MEMORY_PRESSURE_TERMINAL_LINES),
                projectTerminalLiveOutput = current.projectTerminalLiveOutput.takeLast(MEMORY_PRESSURE_TEXT_CHARS),
                androidBuildLog = current.androidBuildLog.takeLast(MEMORY_PRESSURE_TEXT_CHARS),
                androidLogcat = current.androidLogcat.copy(
                    lines = current.androidLogcat.lines.takeLast(MEMORY_PRESSURE_LOGCAT_LINES),
                ),
            )
        }
    }

    private fun collectDeveloperDiagnostics(): DeveloperDiagnostics {
        val current = _state.value
        val memory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        val runtime = Runtime.getRuntime()
        val active = buildList {
            if (current.isRunning) add(current.agentKind.title)
            if (current.projectTerminalRunning || projectTerminalProcess?.isAlive == true) add(str(R.string.an_process_project_terminal))
            if (terminalProcess?.isAlive == true) add(str(R.string.an_process_quick_terminal))
            if (current.androidBuildRunning || androidBuildProcess?.isAlive == true) add(str(R.string.an_android_build))
            if (current.androidLogcat.running || androidLogcatProcess?.isAlive == true) add(str(R.string.android_logcat_tab))
        }
        val runtimeCache = getApplication<Application>().cacheDir.listFiles().orEmpty()
            .asSequence()
            .filter { it.isFile && it.name.startsWith("runtime-output-") }
            .sumOf(File::length)
        return DeveloperDiagnostics(
            appPssBytes = memory.totalPss.toLong() * 1_024L,
            javaHeapBytes = runtime.totalMemory() - runtime.freeMemory(),
            javaHeapMaxBytes = runtime.maxMemory(),
            activeProcesses = active,
            messageCount = current.messages.size,
            liveActivityCount = current.liveProcess.size,
            terminalBufferBytes = utf8SizeInBytes(current.projectTerminalLiveOutput) +
                current.projectTerminalLines.sumOf { utf8SizeInBytes(it.output) },
            buildLogBytes = utf8SizeInBytes(current.androidBuildLog),
            logcatLines = current.androidLogcat.lines.size,
            fileEntries = current.workspaceFiles.size,
            runtimeCacheBytes = runtimeCache,
            recentExit = recentAppExitSummary(),
            refreshedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun recentAppExitSummary(): String? {
        val now = SystemClock.elapsedRealtime()
        if (now - recentExitLoadedAtElapsedMillis < RECENT_EXIT_CACHE_MS) return cachedRecentExitSummary
        recentExitLoadedAtElapsedMillis = now
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val manager = getApplication<Application>().getSystemService(ActivityManager::class.java)
        val exit = manager.getHistoricalProcessExitReasons(getApplication<Application>().packageName, 0, 8)
            .firstOrNull { info ->
                info.reason == android.app.ApplicationExitInfo.REASON_ANR ||
                    info.reason == android.app.ApplicationExitInfo.REASON_CRASH ||
                    info.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    info.reason == android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ||
                    info.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY
            } ?: run {
                cachedRecentExitSummary = null
                return null
            }
        val reason = when (exit.reason) {
            android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
            android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> str(R.string.an_exit_low_memory)
            android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> str(R.string.an_exit_excessive_resources)
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> str(R.string.an_exit_native_crash)
            else -> str(R.string.an_exit_crash)
        }
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(exit.timestamp))
        return ("$reason · $time" + exit.description?.takeIf(String::isNotBlank)?.let { " · ${it.take(160)}" }.orEmpty())
            .also { cachedRecentExitSummary = it }
    }

    private fun runProjectTerminalProcess(projectId: String, command: String, cwd: String): ProjectTerminalResult {
        if (!installer.isInstalled()) return ProjectTerminalResult(str(R.string.vm_linux_not_ready), 1, cwd)
        val installed = installer.installedRuntime()
        val project = _state.value.projects.firstOrNull { it.id == projectId }
            ?: _state.value.activeProject?.takeIf { it.id == projectId }
            ?: return ProjectTerminalResult(str(R.string.vm_project_unavailable), 1, cwd)
        val workspace = projectWorkspaceRoot(project)
        val guestWorkspacePath = projectGuestRoot(project)
        val marker = "__POCKETDEV_CWD_${UUID.randomUUID()}__"
        val preparedCommand = prepareInteractiveShellCommand(command)
        val script = """
            cd -- ${shellQuote(cwd)} || exit 1
            $preparedCommand
            pocket_status=${'$'}?
            printf '\n$marker%s\n' "${'$'}PWD"
            exit ${'$'}pocket_status
        """.trimIndent()
        val process = installer.process(
            proot = installed.proot,
            rootfs = installed.rootfs,
            workspace = workspace,
            environment = emptyMap(),
            guestCommand = listOf("/usr/bin/bash", "-lc", script),
            guestWorkspacePath = guestWorkspacePath,
        )
        projectTerminalProcess = process
        projectTerminalProjectId = projectId
        if (projectTerminalStopRequested) process.destroy()
        val native = process as? NativeSpawnProcess
            ?: return ProjectTerminalResult(str(R.string.vm_unsupported_terminal_process), 1, cwd)
        var offset = 0L
        val output = StringBuilder()
        var autoConfirmed = false
        while (process.isAlive || native.outputFile.length() > offset) {
            val available = native.outputFile.length() - offset
            if (available <= 0) {
                Thread.sleep(50)
                continue
            }
            val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
            val count = RandomAccessFile(native.outputFile, "r").use { file ->
                file.seek(offset)
                file.read(bytes)
            }
            if (count > 0) {
                offset += count
                output.append(bytes.decodeToString(0, count))
                val visible = sanitizeTerminalOutput(output.toString().substringBefore(marker))
                    .takeLast(MAX_PROJECT_TERMINAL_OUTPUT)
                if (!autoConfirmed && shouldAutoConfirmPackageCommand(command, visible)) {
                    process.outputStream.write("y\n".toByteArray())
                    process.outputStream.flush()
                    autoConfirmed = true
                }
                val detectedPreviewUrl = detectPreviewUrl(visible)
                _state.update { current ->
                    if (current.activeProject?.id == projectId) {
                        current.copy(
                            projectTerminalLiveOutput = visible,
                            previewReady = current.previewReady || detectedPreviewUrl != null,
                            previewUrl = detectedPreviewUrl ?: current.previewUrl,
                        )
                    } else current
                }
            }
        }
        val exitCode = process.waitFor()
        runCatching { process.outputStream.close() }
        val raw = output.toString()
        val cwdAfter = raw.substringAfter(marker, "")
            .lineSequence()
            .firstOrNull()
            ?.trim()
            ?.takeIf { it == guestWorkspacePath || it.startsWith("$guestWorkspacePath/") }
            ?: cwd
        val cleanOutput = sanitizeTerminalOutput(raw.substringBefore(marker))
            .trim()
            .takeLast(MAX_PROJECT_TERMINAL_OUTPUT)
        return ProjectTerminalResult(cleanOutput, exitCode, cwdAfter)
    }

    private fun sendProcessInput(process: Process?, text: String) {
        if (process?.isAlive != true || text.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                process.outputStream.write((text + "\n").toByteArray())
                process.outputStream.flush()
            }.onFailure {
                _state.update { current -> current.copy(toastMessage = str(R.string.vm_process_not_accepting_input)) }
            }
        }
    }

    private fun interruptProcess(process: Process?) {
        if (process?.isAlive != true) return
        viewModelScope.launch(Dispatchers.IO) {
            (process as? NativeSpawnProcess)?.interrupt() ?: process.destroy()
        }
    }

    /**
     * Package management must never block on Y/N, locale, timezone, service-restart,
     * or config-file dialogs in the phone UI. Other commands remain interactive and
     * can receive input through [sendProcessInput].
     */
    private fun prepareInteractiveShellCommand(command: String): String {
        val normalizedApt = command
            .replace(Regex("(?<![\\w-])sudo\\s+apt(?:-get)?\\s+"), "apt-get ")
            .replace(Regex("(?<![\\w-])apt\\s+"), "apt-get ")
            .replace(
                Regex("(?<![\\w-])apt-get\\s+(install|upgrade|full-upgrade|dist-upgrade|remove|autoremove|fix-broken)\\b"),
                "apt-get -y -o Dpkg::Options::=--force-confold $1",
            )
        return "export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none UCF_FORCE_CONFFOLD=1 NEEDRESTART_MODE=a TZ=Etc/UTC LC_ALL=C.UTF-8; $normalizedApt"
    }

    private fun shouldAutoConfirmPackageCommand(command: String, output: String): Boolean {
        val packageCommand = Regex("(?i)(^|[;&|]\\s*)(sudo\\s+)?(apt|apt-get|dpkg)\\b").containsMatchIn(command)
        if (!packageCommand) return false
        val tail = output.takeLast(500)
        return Regex("(?i)(do you want to continue|continue\\?)\\s*\\[[Yy]/[Nn]\\]").containsMatchIn(tail)
    }

    private fun isDestructiveTerminalCommand(command: String): Boolean {
        val normalized = command.lowercase().replace(Regex("\\s+"), " ")
        return listOf(
            "rm -rf", "rm -fr", "git reset --hard", "git clean -f", "git push --force",
            "mkfs", "dd if=", "chmod -r 777", "shutdown", "reboot", ":(){", "kill \$(pgrep", "pkill -f",
        ).any(normalized::contains) || Regex("(curl|wget).*(\\||>)\\s*(sh|bash)").containsMatchIn(normalized)
    }

    private fun detectPreviewUrl(output: String): String? {
        val match = Regex("https?://(?:localhost|127\\.0\\.0\\.1|0\\.0\\.0\\.0):(\\d{2,5})(?:/[^\\s]*)?")
            .findAll(output)
            .lastOrNull()
            ?: return null
        val port = match.groupValues[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return "http://127.0.0.1:$port/"
    }

    private fun detectServerUrl(command: String): String? {
        val match = Regex("""python(?:3)?\s+-m\s+http\.server(?:\s+(\d{2,5}))?""")
            .find(command)
            ?: return null
        val port = match.groupValues.getOrNull(1)?.toIntOrNull() ?: 8000
        return port.takeIf { it in 1..65535 }?.let { "http://127.0.0.1:$it/" }
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

    private fun terminalHistoryFile(projectId: String): File =
        File(getApplication<Application>().filesDir, "terminal-history/$projectId.json")

    private fun loadProjectTerminal(project: Project): ProjectTerminalSnapshot {
        val file = terminalHistoryFile(project.id)
        val guestRoot = projectGuestRoot(project)
        if (!file.isFile) return ProjectTerminalSnapshot(cwd = guestRoot)
        return runCatching {
            val root = JSONObject(file.readText())
            val array = root.optJSONArray("lines") ?: JSONArray()
            val lines = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                TerminalOutputLine(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    command = item.optString("command"),
                    output = item.optString("output"),
                    exitCode = item.optInt("exitCode"),
                )
            }
            ProjectTerminalSnapshot(
                lines = lines.takeLast(MAX_PROJECT_TERMINAL_HISTORY),
                cwd = root.optString("cwd", guestRoot).takeIf {
                    it == guestRoot || it.startsWith("$guestRoot/")
                } ?: guestRoot,
            )
        }.getOrDefault(ProjectTerminalSnapshot(cwd = guestRoot))
    }

    private fun saveProjectTerminal(projectId: String, cwd: String, lines: List<TerminalOutputLine>) {
        runCatching {
            val file = terminalHistoryFile(projectId)
            file.parentFile?.mkdirs()
            val array = JSONArray()
            lines.takeLast(MAX_PROJECT_TERMINAL_HISTORY).forEach { line ->
                array.put(
                    JSONObject()
                        .put("id", line.id)
                        .put("command", line.command)
                        .put("output", line.output.takeLast(MAX_PROJECT_TERMINAL_OUTPUT))
                        .put("exitCode", line.exitCode),
                )
            }
            file.writeText(JSONObject().put("cwd", cwd).put("lines", array).toString())
        }
    }

    private fun projectGuestRoot(project: Project): String = "/workspace/${project.slug}"

    private fun projectWorkspaceRoot(project: Project): File {
        val base = File(getApplication<Application>().filesDir, "workspaces/${project.id}")
            .apply { mkdirs() }
            .canonicalFile
        if (project.rootPath.isBlank()) return base
        val selected = File(base, project.rootPath).canonicalFile
        require(selected.toPath().startsWith(base.toPath())) { str(R.string.vm_unsafe_project_root) }
        return selected.apply { mkdirs() }
    }

    fun buildAndRunAndroidApp() {
        performAndroidAction(AndroidAction.BUILD_AND_RUN)
    }

    fun performAndroidAction(action: AndroidAction) {
        when (action) {
            AndroidAction.BUILD -> {
                if (!completeFromReusableApk(action, launch = false)) startAndroidGradleTask("assembleDebug", action)
            }
            AndroidAction.FORCE_BUILD -> startAndroidGradleTask("assembleDebug", action)
            AndroidAction.INSTALL -> installLatestAndroidApk(launch = false, action = action)
            AndroidAction.RUN -> runLatestAndroidApk()
            AndroidAction.BUILD_AND_RUN -> {
                if (!completeFromReusableApk(action, launch = true)) startAndroidGradleTask("assembleDebug", action)
            }
            AndroidAction.CLEAN -> startAndroidGradleTask("clean", action)
            AndroidAction.NONE -> Unit
        }
    }

    private fun completeFromReusableApk(action: AndroidAction, launch: Boolean): Boolean {
        val current = _state.value
        val project = current.activeProject ?: return false
        if (current.isRunning || current.projectTerminalRunning || current.androidBuildRunning) return false
        val workspace = findAndroidProjectRoot(projectWorkspaceRoot(project)) ?: return false
        val apk = findReusableDebugApk(workspace) ?: return false
        if (launch) {
            if (AndroidAppInstaller.openIfAlreadyInstalled(getApplication(), apk)) {
                androidLaunchAtMillis = System.currentTimeMillis()
            } else {
                beginAndroidInstall(apk, launch = true, action = action)
                return true
            }
        }
        val now = System.currentTimeMillis()
        val message = if (launch) str(R.string.an_no_changes_opened_app) else str(R.string.an_apk_already_current)
        _state.update {
            it.copy(
                androidBuildRunning = false,
                androidBuildPhase = AndroidBuildPhase.SUCCEEDED,
                androidBuildAction = action,
                androidBuildStage = AndroidBuildStage.COMPLETE,
                androidBuildIssues = emptyList(),
                androidBuildMessage = message,
                androidBuildLog = "Gradle skipped: project files have not changed since the last successful build.\n",
                androidBuildStartedAtMillis = now,
                androidBuildFinishedAtMillis = now,
                androidBuildApkPath = apk.absolutePath,
                androidBuildApkSizeBytes = apk.length(),
                toastMessage = message,
            )
        }
        saveAndroidBuildRecord(project.id)
        refreshAndroidApkInfo()
        return true
    }

    fun cleanAndroidProject() {
        performAndroidAction(AndroidAction.CLEAN)
    }

    private fun runLatestAndroidApk() {
        val project = _state.value.activeProject ?: return
        val root = findAndroidProjectRoot(projectWorkspaceRoot(project))
        val apk = root?.let(::findDebugApk)
        if (apk == null) {
            _state.update { it.copy(toastMessage = str(R.string.an_build_apk_before_run)) }
            return
        }
        if (AndroidAppInstaller.openIfAlreadyInstalled(getApplication(), apk)) {
            androidLaunchAtMillis = System.currentTimeMillis()
            val now = System.currentTimeMillis()
            _state.update {
                it.copy(
                    androidBuildAction = AndroidAction.RUN,
                    androidBuildStage = AndroidBuildStage.COMPLETE,
                    androidBuildPhase = AndroidBuildPhase.SUCCEEDED,
                    androidBuildMessage = str(R.string.an_app_launched_without_rebuild),
                    androidBuildStartedAtMillis = now,
                    androidBuildFinishedAtMillis = now,
                    toastMessage = str(R.string.an_app_launched),
                )
            }
        } else {
            beginAndroidInstall(apk, launch = true, action = AndroidAction.RUN)
        }
    }

    private fun installLatestAndroidApk(launch: Boolean, action: AndroidAction) {
        val project = _state.value.activeProject ?: return
        val root = findAndroidProjectRoot(projectWorkspaceRoot(project))
        val apk = root?.let(::findDebugApk)
        if (apk == null) {
            _state.update { it.copy(toastMessage = str(R.string.an_build_apk_before_install)) }
            return
        }
        beginAndroidInstall(apk, launch, action)
    }

    private fun beginAndroidInstall(apk: File, launch: Boolean, action: AndroidAction) {
        if (_state.value.androidBuildRunning && pendingAndroidInstallId != null) return
        val operationId = UUID.randomUUID().toString()
        pendingAndroidInstallId = operationId
        pendingAndroidInstallLaunch = launch
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                androidBuildRunning = true,
                androidBuildAction = action,
                androidBuildStage = AndroidBuildStage.INSTALLING,
                androidBuildPhase = AndroidBuildPhase.BUILDING,
                androidBuildMessage = if (launch) str(R.string.an_installing_apk_before_launch) else str(R.string.an_installing_apk),
                androidBuildIssues = emptyList(),
                androidBuildStartedAtMillis = it.androidBuildStartedAtMillis ?: now,
                androidBuildFinishedAtMillis = null,
                androidBuildApkPath = apk.absolutePath,
                androidBuildApkSizeBytes = apk.length(),
            )
        }
        runCatching {
            AndroidAppInstaller.install(getApplication(), apk, launchAfterInstall = launch, operationId = operationId)
        }.onFailure { error ->
            pendingAndroidInstallId = null
            pendingAndroidInstallLaunch = false
            _state.update {
                it.copy(
                    androidBuildRunning = false,
                    androidBuildPhase = AndroidBuildPhase.FAILED,
                    androidBuildStage = AndroidBuildStage.FAILED,
                    androidBuildMessage = error.message ?: str(R.string.an_could_not_start_install),
                    androidBuildIssues = listOf(AndroidBuildIssue(title = str(R.string.rt_apk_install_failed), detail = error.message ?: str(R.string.an_could_not_start_installer))),
                )
            }
        }
    }

    fun cancelAndroidBuild() {
        if (!_state.value.androidBuildRunning) return
        androidBuildStopRequested = true
        _state.update {
            it.copy(
                androidBuildPhase = AndroidBuildPhase.CANCELLING,
                androidBuildStage = AndroidBuildStage.CANCELLING,
                androidBuildMessage = str(R.string.an_stopping_gradle),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            androidBuildProcess?.destroy()
            delay(500)
            if (androidBuildProcess?.isAlive == true) androidBuildProcess?.destroyForcibly()
        }
    }

    /**
     * Reads the phone's thermal, battery and memory state for a build pre-flight.
     *
     * A failed read returns null, which every caller treats as "no objection": a safety check must
     * never make builds impossible on a device whose sensors cannot be read. The guard is strictly
     * read-only — it never changes a system setting or influences the low-memory killer.
     */
    private fun heavyBuildLoad(): DeviceLoadVerdict? =
        runCatching { DeviceLoadGuard.inspect(getApplication()) }.getOrNull()

    /** Blocking message for a heavy Gradle entry point, or null when the work may start. */
    private fun heavyBuildBlockedMessage(): String? {
        val load = heavyBuildLoad() ?: return null
        if (!load.isBlocked) return null
        return load.reason ?: str(R.string.an_build_device_blocked)
    }

    private fun startAndroidGradleTask(task: String, action: AndroidAction) {
        val project = _state.value.activeProject ?: return
        if (_state.value.androidBuildRunning) return
        if (!installer.isStackInstalled(DevStack.ANDROID)) {
            _state.update {
                it.copy(toastMessage = str(R.string.vm_android_tools_missing))
            }
            return
        }
        if (_state.value.isRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_wait_agent_before_build)) }
            return
        }
        if (_state.value.projectTerminalRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_wait_terminal_before_build)) }
            return
        }
        // Read-only device pre-flight. A Gradle build is the heaviest thing the app can start, so it
        // is refused while Android reports a critical thermal state or the phone is already out of
        // memory. Nothing on the device is modified and a build that is already running is never
        // interrupted; a milder reading only warns and lets the build proceed.
        val load = heavyBuildLoad()
        if (load?.isBlocked == true) {
            _state.update {
                it.copy(toastMessage = load.reason ?: str(R.string.an_build_device_blocked))
            }
            return
        }
        val loadWarning = load?.takeIf { it.isWarning }?.reason
        val startedAt = System.currentTimeMillis()
        androidBuildStopRequested = false
        _state.update {
            it.copy(
                androidBuildRunning = true,
                androidBuildPhase = AndroidBuildPhase.PREPARING,
                androidBuildAction = action,
                androidBuildStage = AndroidBuildStage.PREPARING,
                androidBuildIssues = emptyList(),
                androidBuildMessage = if (task == "clean") str(R.string.an_preparing_clean) else str(R.string.an_preparing_build),
                androidBuildLog = "",
                androidBuildStartedAtMillis = startedAt,
                androidBuildFinishedAtMillis = null,
                androidBuildApkPath = null,
                androidBuildApkSizeBytes = null,
                toastMessage = null,
            )
        }
        // The warning must survive the state reset above; it is advisory, not a refusal.
        loadWarning?.let { warning -> _state.update { it.copy(toastMessage = warning) } }
        saveAndroidBuildRecord(project.id)
        startAndroidBuildForegroundService(project, task)
        viewModelScope.launch(Dispatchers.IO) {
            var buildWorkspace: File? = null
            var finalOutput = ""
            var finalExitCode = -1
            runCatching {
                val installed = installer.installedRuntime()
                val workspace = findAndroidProjectRoot(projectWorkspaceRoot(project))
                    ?: error(str(R.string.vm_no_android_project))
                buildWorkspace = workspace
                val command = androidGradleCommand(workspace, task, resolveGradleMemoryProfile().jvmArgs)
                _state.update {
                    it.copy(
                        androidBuildPhase = AndroidBuildPhase.BUILDING,
                        androidBuildStage = AndroidBuildStage.RESOLVING,
                        androidBuildMessage = if (task == "clean") str(R.string.an_cleaning_project) else str(R.string.an_running_assemble),
                        androidBuildLog = "$ $command\n",
                    )
                }
                val process = installer.process(
                    installed.proot, installed.rootfs, workspace, emptyMap(),
                    listOf("/usr/bin/bash", "-lc", command),
                    projectGuestRoot(project),
                )
                androidBuildProcess = process
                RuntimeTaskController.stopAction = ::cancelAndroidBuild
                val native = process as? NativeSpawnProcess ?: error(str(R.string.an_unsupported_build_process))
                var offset = 0L
                while (process.isAlive || native.outputFile.length() > offset) {
                    val available = native.outputFile.length() - offset
                    if (available <= 0L) {
                        Thread.sleep(75)
                        continue
                    }
                    val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                    val count = RandomAccessFile(native.outputFile, "r").use { file ->
                        file.seek(offset)
                        file.read(bytes)
                    }
                    if (count > 0) {
                        offset += count
                        val chunk = sanitizeTerminalOutput(bytes.decodeToString(0, count))
                        _state.update { current ->
                            val nextStage = inferAndroidBuildStage(chunk, current.androidBuildStage)
                            current.copy(
                                androidBuildLog = (current.androidBuildLog + chunk).takeLast(MAX_ANDROID_BUILD_LOG),
                                androidBuildStage = nextStage,
                                androidBuildMessage = androidStageMessage(nextStage),
                            )
                        }
                    }
                }
                val exitCode = process.waitFor()
                val buildOutput = sanitizeTerminalOutput(native.outputFile.readTailText(MAX_PROCESS_OUTPUT_BYTES))
                finalExitCode = exitCode
                finalOutput = buildOutput
                if (androidBuildStopRequested) throw java.util.concurrent.CancellationException("Build cancelled")
                check(exitCode == 0) {
                    diagnoseAndroidBuildFailure(buildOutput, exitCode)
                }
                if (task == "clean") null else {
                    _state.update { it.copy(androidBuildStage = AndroidBuildStage.FINDING_APK, androidBuildMessage = str(R.string.an_finding_apk)) }
                    findDebugApk(workspace) ?: error(str(R.string.an_no_debug_apk_found))
                }
            }.onSuccess { apk ->
                val shouldInstallAndRun = apk != null && action == AndroidAction.BUILD_AND_RUN
                val message = if (apk == null) str(R.string.an_project_cleaned) else str(R.string.an_debug_apk_built)
                val buildCompletedAt = System.currentTimeMillis()
                withContext(Dispatchers.Main) {
                    _state.update { current ->
                        val duration = (buildCompletedAt - startedAt).coerceAtLeast(1L)
                        val recentDurations = if (apk != null) {
                            (current.androidBuildRecentDurationsMillis + duration).takeLast(5)
                        } else current.androidBuildRecentDurationsMillis
                        current.copy(
                            androidBuildRunning = shouldInstallAndRun,
                            androidBuildPhase = AndroidBuildPhase.SUCCEEDED,
                            androidBuildStage = if (shouldInstallAndRun) AndroidBuildStage.INSTALLING else AndroidBuildStage.COMPLETE,
                            androidBuildMessage = message,
                            androidBuildIssues = emptyList(),
                            androidBuildFinishedAtMillis = buildCompletedAt,
                            androidBuildApkPath = apk?.absolutePath,
                            androidBuildApkSizeBytes = apk?.length(),
                            androidBuildRecentDurationsMillis = recentDurations,
                            toastMessage = message,
                        )
                    }
                    saveAndroidBuildRecord(project.id)
                    refreshAndroidApkInfo()
                }
                finishAndroidBuildForegroundService(project, message, failed = false)
                if (shouldInstallAndRun) beginAndroidInstall(apk!!, launch = true, action = action)
            }.onFailure { error ->
                val cancelled = error is java.util.concurrent.CancellationException || androidBuildStopRequested
                val message = if (cancelled) str(R.string.an_build_cancelled) else error.message?.let { localizedAndroidBuildText(AppStrings.context(getApplication()), it) } ?: str(R.string.an_could_not_build_apk)
                val issues = if (cancelled) emptyList() else buildWorkspace?.let {
                    parseAndroidBuildIssues(finalOutput.ifBlank { message }, it, finalExitCode)
                }.orEmpty().ifEmpty { listOf(AndroidBuildIssue(title = str(R.string.android_build_failed_title), detail = message)) }
                withContext(Dispatchers.Main) {
                    _state.update {
                        it.copy(
                            androidBuildRunning = false,
                            androidBuildPhase = if (cancelled) AndroidBuildPhase.CANCELLED else AndroidBuildPhase.FAILED,
                            androidBuildStage = if (cancelled) AndroidBuildStage.CANCELLED else AndroidBuildStage.FAILED,
                            androidBuildMessage = message,
                            androidBuildIssues = issues,
                            androidBuildFinishedAtMillis = System.currentTimeMillis(),
                            toastMessage = message,
                        )
                    }
                    saveAndroidBuildRecord(project.id)
                }
                finishAndroidBuildForegroundService(project, message, failed = !cancelled, cancelled = cancelled)
            }.also {
                androidBuildProcess = null
                androidBuildStopRequested = false
                RuntimeTaskController.stopAction = null
                steeringToFollowUp = false
                if (pendingFollowUps.isNotEmpty()) {
                    viewModelScope.launch {
                        delay(150)
                        if (!_state.value.isRunning && !_state.value.androidBuildRunning && !_state.value.projectTerminalRunning) {
                            startNextFollowUp()
                        }
                    }
                }
            }
        }
    }

    private fun requiresAndroidToolchain(command: String): Boolean =
        Regex("(?m)(^|[;&|]\\s*)(?:\\./)?gradle(?:w)?(?:\\s|$)", RegexOption.IGNORE_CASE).containsMatchIn(command)

    private fun androidStageMessage(stage: AndroidBuildStage): String = when (stage) {
        AndroidBuildStage.PREPARING -> str(R.string.an_preparing_build)
        AndroidBuildStage.RESOLVING -> str(R.string.an_resolving_dependencies)
        AndroidBuildStage.COMPILING -> str(R.string.an_compiling_source)
        AndroidBuildStage.RESOURCES -> str(R.string.an_processing_resources)
        AndroidBuildStage.PACKAGING -> str(R.string.an_packaging_apk)
        AndroidBuildStage.FINDING_APK -> str(R.string.an_finding_apk)
        AndroidBuildStage.INSTALLING -> str(R.string.an_installing_apk)
        AndroidBuildStage.LAUNCHING -> str(R.string.an_launching_app)
        AndroidBuildStage.COMPLETE -> str(R.string.android_stage_complete)
        AndroidBuildStage.CANCELLING -> str(R.string.an_stopping_gradle)
        AndroidBuildStage.CANCELLED -> str(R.string.an_build_cancelled)
        AndroidBuildStage.FAILED -> str(R.string.an_operation_failed)
        AndroidBuildStage.IDLE -> str(R.string.android_stage_idle)
    }

    private fun startTerminalForegroundService(project: Project) {
        ContextCompat.startForegroundService(
            getApplication(),
            Intent(getApplication(), RuntimeExecutionService::class.java)
                .setAction(RuntimeExecutionService.ACTION_START)
                .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, project.name)
                .putExtra(RuntimeExecutionService.EXTRA_TITLE, str(R.string.rt_exec_terminal_title))
                .putExtra(RuntimeExecutionService.EXTRA_CAN_STOP, true),
        )
    }

    private fun finishTerminalForegroundService(project: Project, exitCode: Int) {
        val cancelled = projectTerminalStopRequested
        runCatching {
            getApplication<Application>().startService(
                Intent(getApplication(), RuntimeExecutionService::class.java)
                    .setAction(
                        when {
                            cancelled -> RuntimeExecutionService.ACTION_CANCELLED
                            exitCode == 0 -> RuntimeExecutionService.ACTION_COMPLETE
                            else -> RuntimeExecutionService.ACTION_FAILED
                        },
                    )
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, project.name)
                    .putExtra(
                        RuntimeExecutionService.EXTRA_DETAIL,
                        when {
                            cancelled -> str(R.string.rt_exec_stopping)
                            exitCode == 0 -> str(R.string.rt_exec_task_completed)
                            else -> str(R.string.vm_process_exited_code, exitCode)
                        },
                    ),
            )
        }.onFailure {
            getApplication<Application>().stopService(Intent(getApplication(), RuntimeExecutionService::class.java))
        }
    }

    private fun startAndroidBuildForegroundService(project: Project, task: String) {
        ContextCompat.startForegroundService(
            getApplication(),
            Intent(getApplication(), RuntimeExecutionService::class.java)
                .setAction(RuntimeExecutionService.ACTION_START)
                .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, project.name)
                .putExtra(RuntimeExecutionService.EXTRA_TITLE, if (task == "clean") str(R.string.an_notif_cleaning_title) else str(R.string.an_notif_building_title))
                .putExtra(RuntimeExecutionService.EXTRA_DETAIL, if (task == "clean") str(R.string.an_notif_cleaning_detail) else str(R.string.an_notif_building_detail))
                .putExtra(RuntimeExecutionService.EXTRA_CAN_STOP, true),
        )
    }

    private fun finishAndroidBuildForegroundService(
        project: Project,
        detail: String,
        failed: Boolean,
        cancelled: Boolean = false,
    ) {
        runCatching {
            getApplication<Application>().startService(
                Intent(getApplication(), RuntimeExecutionService::class.java)
                    .setAction(
                        when {
                            cancelled -> RuntimeExecutionService.ACTION_CANCELLED
                            failed -> RuntimeExecutionService.ACTION_FAILED
                            else -> RuntimeExecutionService.ACTION_COMPLETE
                        },
                    )
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, project.name)
                    .putExtra(RuntimeExecutionService.EXTRA_DETAIL, detail),
            )
        }
    }

    private fun androidBuildRecordFile(projectId: String): File =
        File(getApplication<Application>().filesDir, "android-builds/$projectId.json")

    private fun saveAndroidBuildRecord(projectId: String) {
        val state = _state.value
        runCatching {
            androidBuildRecordFile(projectId).apply {
                parentFile?.mkdirs()
                writeText(
                    JSONObject()
                        .put("phase", state.androidBuildPhase.name)
                        .put("message", state.androidBuildMessage)
                        .put("log", state.androidBuildLog.takeLast(MAX_ANDROID_BUILD_LOG))
                        .put("startedAtMillis", state.androidBuildStartedAtMillis)
                        .put("finishedAtMillis", state.androidBuildFinishedAtMillis)
                        .put("apkPath", state.androidBuildApkPath)
                        .put("apkSizeBytes", state.androidBuildApkSizeBytes)
                        .put("action", state.androidBuildAction.name)
                        .put("stage", state.androidBuildStage.name)
                        .put("recentDurationsMillis", JSONArray(state.androidBuildRecentDurationsMillis))
                        .put("issues", JSONArray().apply {
                            state.androidBuildIssues.forEach { issue ->
                                put(JSONObject()
                                    .put("severity", issue.severity.name)
                                    .put("title", issue.title)
                                    .put("detail", issue.detail)
                                    .put("suggestion", issue.suggestion)
                                    .put("filePath", issue.filePath)
                                    .put("line", issue.line)
                                    .put("column", issue.column))
                            }
                        })
                        .toString(),
                )
            }
        }
    }

    private fun loadAndroidBuildRecord(projectId: String): AndroidBuildRecord {
        val file = androidBuildRecordFile(projectId)
        if (!file.isFile) return AndroidBuildRecord()
        return runCatching {
            val json = JSONObject(file.readText())
            val phase = runCatching { AndroidBuildPhase.valueOf(json.optString("phase")) }
                .getOrDefault(AndroidBuildPhase.IDLE)
                .let { if (it in setOf(AndroidBuildPhase.PREPARING, AndroidBuildPhase.BUILDING, AndroidBuildPhase.CANCELLING)) AndroidBuildPhase.CANCELLED else it }
            AndroidBuildRecord(
                phase = phase,
                message = if (phase == AndroidBuildPhase.CANCELLED) str(R.string.an_previous_build_interrupted) else json.optString("message").takeIf(String::isNotBlank),
                log = json.optString("log"),
                startedAtMillis = json.optLong("startedAtMillis").takeIf { it > 0L },
                finishedAtMillis = json.optLong("finishedAtMillis").takeIf { it > 0L },
                apkPath = json.optString("apkPath").takeIf { it.isNotBlank() && File(it).isFile },
                apkSizeBytes = json.optLong("apkSizeBytes").takeIf { it > 0L },
                action = runCatching { AndroidAction.valueOf(json.optString("action")) }.getOrDefault(AndroidAction.NONE),
                recentDurationsMillis = json.optJSONArray("recentDurationsMillis")?.let { array ->
                    (0 until array.length()).mapNotNull { index -> array.optLong(index).takeIf { it > 0L } }
                }.orEmpty(),
                stage = runCatching { AndroidBuildStage.valueOf(json.optString("stage")) }.getOrDefault(
                    when (phase) {
                        AndroidBuildPhase.SUCCEEDED -> AndroidBuildStage.COMPLETE
                        AndroidBuildPhase.FAILED -> AndroidBuildStage.FAILED
                        AndroidBuildPhase.CANCELLED -> AndroidBuildStage.CANCELLED
                        else -> AndroidBuildStage.IDLE
                    },
                ),
                issues = json.optJSONArray("issues")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.let { item ->
                            AndroidBuildIssue(
                                severity = runCatching { com.mobileharness.code.runtime.AndroidIssueSeverity.valueOf(item.optString("severity")) }
                                    .getOrDefault(com.mobileharness.code.runtime.AndroidIssueSeverity.ERROR),
                                title = item.optString("title"),
                                detail = item.optString("detail"),
                                suggestion = item.optString("suggestion").takeIf(String::isNotBlank),
                                filePath = item.optString("filePath").takeIf(String::isNotBlank),
                                line = item.optInt("line").takeIf { it > 0 },
                                column = item.optInt("column").takeIf { it > 0 },
                            )
                        }
                    }
                }.orEmpty(),
            )
        }.getOrDefault(AndroidBuildRecord())
    }

    fun refreshAndroidDashboard() {
        refreshAndroidApkInfo()
        refreshAndroidHealth()
    }

    fun refreshAndroidApkInfo() {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val info = runCatching {
                val projectRoot = findAndroidProjectRoot(projectWorkspaceRoot(project)) ?: return@runCatching null
                val apk = findDebugApk(projectRoot) ?: return@runCatching null
                val app = getApplication<Application>()
                @Suppress("DEPRECATION")
                val archive = app.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
                val packageName = archive?.packageName ?: AndroidAppInstaller.packageName(app, apk)
                AndroidApkInfo(
                    path = apk.absolutePath,
                    fileName = apk.name,
                    sizeBytes = apk.length(),
                    builtAtMillis = apk.lastModified(),
                    packageName = packageName,
                    versionName = archive?.versionName,
                    versionCode = archive?.let {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
                    },
                    minSdk = archive?.applicationInfo?.minSdkVersion,
                    targetSdk = archive?.applicationInfo?.targetSdkVersion,
                    stale = isDebugApkStale(projectRoot, apk),
                    installed = packageName?.let { AndroidAppInstaller.isInstalled(app, it) } == true,
                    installedMatches = AndroidAppInstaller.installedMatches(app, apk),
                )
            }.getOrNull()
            _state.update { it.copy(androidApkInfo = info) }
        }
    }

    fun shareAndroidApk() {
        val info = _state.value.androidApkInfo ?: return
        val file = File(info.path).takeIf(File::isFile) ?: return
        runCatching {
            val app = getApplication<Application>()
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            app.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }, str(R.string.an_share_apk)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { error -> _state.update { it.copy(toastMessage = error.message ?: str(R.string.an_could_not_share_apk)) } }
    }

    fun saveAndroidApk(uri: Uri) {
        val info = _state.value.androidApkInfo ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val source = File(info.path).takeIf(File::isFile) ?: error(str(R.string.an_apk_unavailable))
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().buffered().use { it.copyTo(output) }
                } ?: error(str(R.string.an_location_unavailable))
            }
            _state.update { it.copy(toastMessage = if (result.isSuccess) str(R.string.an_apk_saved) else result.exceptionOrNull()?.message ?: str(R.string.an_could_not_save_apk)) }
        }
    }

    fun openInstalledAndroidAppDetails() {
        val packageName = _state.value.androidApkInfo?.packageName ?: return
        getApplication<Application>().startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun uninstallAndroidApp() {
        val packageName = _state.value.androidApkInfo?.packageName ?: return
        getApplication<Application>().startActivity(
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun openAndroidIssue(issue: AndroidBuildIssue) {
        val project = _state.value.activeProject ?: return
        val path = issue.filePath ?: return
        val root = projectWorkspaceRoot(project)
        val candidate = File(root, path)
        val resolved = when {
            candidate.isFile -> candidate
            else -> root.walkTopDown().firstOrNull { it.isFile && it.name == File(path).name }
        } ?: return
        val relative = resolved.relativeTo(root).invariantSeparatorsPath
        _state.update { it.copy(openedFile = OpenedFileState(path = relative, targetLine = issue.line, targetColumn = issue.column)) }
        loadOpenedFile(project, relative, issue.line, issue.column)
    }

    fun refreshAndroidHealth() {
        val project = _state.value.activeProject ?: return
        if (_state.value.androidHealthRunning) return
        _state.update { it.copy(androidHealthRunning = true, androidHealthChecks = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val checks = mutableListOf<AndroidHealthCheck>()
            val toolsInstalled = installer.isStackInstalled(DevStack.ANDROID)
            checks += AndroidHealthCheck(
                "tools", str(R.string.an_health_tools_title),
                if (toolsInstalled) str(R.string.an_health_tools_ok) else str(R.string.an_health_tools_missing),
                if (toolsInstalled) AndroidHealthStatus.PASSED else AndroidHealthStatus.FAILED,
                if (toolsInstalled) AndroidHealthFix.NONE else AndroidHealthFix.INSTALL_TOOLS,
            )
            val root = findAndroidProjectRoot(projectWorkspaceRoot(project))
            checks += AndroidHealthCheck(
                "project", str(R.string.an_health_project_title),
                root?.let { str(R.string.an_health_project_ok, it.name) } ?: str(R.string.an_health_project_missing),
                if (root != null) AndroidHealthStatus.PASSED else AndroidHealthStatus.FAILED,
            )
            val launcher = root?.let { File(it, "gradlew").isFile || File(it, "build.gradle").isFile || File(it, "build.gradle.kts").isFile } == true
            checks += AndroidHealthCheck(
                "gradle", str(R.string.an_health_gradle_title),
                if (launcher) str(R.string.an_health_gradle_ok) else str(R.string.an_health_gradle_missing),
                if (launcher) AndroidHealthStatus.PASSED else AndroidHealthStatus.FAILED,
            )
            if (toolsInstalled && root != null) {
                val (toolchainExit, output) = runAndroidGuestCommand(
                    project,
                    "java -version 2>&1 | grep -E '\"17\\.|version 17' >/dev/null && " +
                        "gradle --version >/dev/null && " +
                        "/root/android-sdk/build-tools/35.0.0/aapt2 version >/dev/null && " +
                        "printf POCKETDEV_TOOLCHAIN_OK",
                )
                val ok = toolchainExit == 0 && "POCKETDEV_TOOLCHAIN_OK" in output
                checks += AndroidHealthCheck(
                    "toolchain", str(R.string.an_health_toolchain_title),
                    if (ok) str(R.string.an_health_toolchain_ok) else str(R.string.an_health_toolchain_failed),
                    if (ok) AndroidHealthStatus.PASSED else AndroidHealthStatus.FAILED,
                    if (ok) AndroidHealthFix.NONE else AndroidHealthFix.INSTALL_TOOLS,
                )
                val compileSdk = root.walkTopDown().maxDepth(3).filter { it.isFile && it.name in setOf("build.gradle", "build.gradle.kts") }
                    .mapNotNull { Regex("compileSdk(?:Version)?\\s*(?:=|\\s)\\s*(\\d+)").find(it.readText())?.groupValues?.get(1)?.toIntOrNull() }
                    .maxOrNull()
                val platformAvailable = compileSdk == null || File(installer.installedRuntime().rootfs, "root/android-sdk/platforms/android-$compileSdk/android.jar").isFile
                checks += AndroidHealthCheck(
                    "sdk", str(R.string.an_health_sdk_title),
                    when { compileSdk == null -> str(R.string.an_health_sdk_unknown); platformAvailable -> str(R.string.an_health_sdk_ok, compileSdk); else -> str(R.string.an_health_sdk_missing, compileSdk) },
                    when { compileSdk == null -> AndroidHealthStatus.WARNING; platformAvailable -> AndroidHealthStatus.PASSED; else -> AndroidHealthStatus.FAILED },
                    if (!platformAvailable) AndroidHealthFix.INSTALL_TOOLS else AndroidHealthFix.NONE,
                )
            }
            val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
            val online = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            checks += AndroidHealthCheck(
                "network", str(R.string.an_health_network_title),
                if (online) str(R.string.an_health_network_ok) else str(R.string.an_health_network_offline),
                if (online) AndroidHealthStatus.PASSED else AndroidHealthStatus.WARNING,
                if (online) AndroidHealthFix.NONE else AndroidHealthFix.OPEN_NETWORK_SETTINGS,
            )
            val freeBytes = StatFs(app.filesDir.absolutePath).availableBytes
            val enoughStorage = freeBytes >= 1_500L * 1024L * 1024L
            checks += AndroidHealthCheck(
                "storage", str(R.string.an_health_storage_title),
                str(R.string.an_health_storage_detail, freeBytes / 1024 / 1024),
                if (enoughStorage) AndroidHealthStatus.PASSED else AndroidHealthStatus.WARNING,
                if (enoughStorage) AndroidHealthFix.NONE else AndroidHealthFix.OPEN_STORAGE_SETTINGS,
            )
            val installAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || app.packageManager.canRequestPackageInstalls()
            checks += AndroidHealthCheck(
                "install", str(R.string.an_health_install_title),
                if (installAllowed) str(R.string.an_health_install_ok) else str(R.string.an_health_install_missing),
                if (installAllowed) AndroidHealthStatus.PASSED else AndroidHealthStatus.FAILED,
                if (installAllowed) AndroidHealthFix.NONE else AndroidHealthFix.OPEN_INSTALL_SETTINGS,
            )
            val apk = root?.let(::findDebugApk)
            checks += AndroidHealthCheck(
                "apk", str(R.string.an_health_apk_title),
                when { apk == null -> str(R.string.an_health_apk_missing); isDebugApkStale(root, apk) -> str(R.string.an_health_apk_stale); else -> str(R.string.an_health_apk_ok) },
                when { apk == null -> AndroidHealthStatus.WARNING; isDebugApkStale(root, apk) -> AndroidHealthStatus.WARNING; else -> AndroidHealthStatus.PASSED },
            )
            _state.update { it.copy(androidHealthRunning = false, androidHealthChecks = checks) }
        }
    }

    fun performAndroidHealthFix(fix: AndroidHealthFix) {
        val app = getApplication<Application>()
        when (fix) {
            AndroidHealthFix.INSTALL_TOOLS -> {
                _state.update { current ->
                    current.copy(
                        androidHealthRunning = true,
                        androidHealthChecks = current.androidHealthChecks.map { check ->
                            if (check.fix == AndroidHealthFix.INSTALL_TOOLS) {
                                check.copy(
                                    detail = str(R.string.an_repairing_tools),
                                    status = AndroidHealthStatus.RUNNING,
                                    fix = AndroidHealthFix.NONE,
                                )
                            } else check
                        },
                    )
                }
                installDevStack(DevStack.ANDROID, refreshAndroidHealthAfter = true)
            }
            AndroidHealthFix.OPEN_INSTALL_SETTINGS -> app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AndroidHealthFix.OPEN_NETWORK_SETTINGS -> app.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AndroidHealthFix.OPEN_STORAGE_SETTINGS -> app.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AndroidHealthFix.CLEAN -> cleanAndroidProject()
            AndroidHealthFix.REFRESH -> refreshAndroidHealth()
            AndroidHealthFix.COPY_LOGCAT_COMMAND, AndroidHealthFix.NONE -> Unit
        }
    }

    private fun runAndroidGuestCommand(project: Project, command: String): Pair<Int, String> {
        return runCatching {
            val runtime = installer.installedRuntime()
            val workspace = projectWorkspaceRoot(project)
            val outputFile = File(getApplication<Application>().cacheDir, "android-health-${System.nanoTime()}.log")
            try {
                val process = installer.process(
                    runtime.proot, runtime.rootfs, workspace, emptyMap(),
                    listOf("/usr/bin/bash", "-lc", command), projectGuestRoot(project), outputFile = outputFile,
                )
                val exit = process.waitFor()
                exit to sanitizeTerminalOutput(outputFile.readTailText(64 * 1024)).trim()
            } finally { outputFile.delete() }
        }.getOrElse { -1 to (it.message ?: "Command failed") }
    }

    private fun hasLogcatAccess(): Boolean {
        val app = getApplication<Application>()
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED) return true
        return runCatching {
            val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val finished = process.waitFor(800, TimeUnit.MILLISECONDS)
            if (!finished) process.destroyForcibly()
            finished && process.exitValue() == 0
        }.getOrDefault(false)
    }

    fun startAndroidLogcat() {
        if (androidLogcatJob?.isActive == true) return
        val info = _state.value.androidApkInfo
        val packageName = info?.packageName
        if (packageName.isNullOrBlank() || info.installed.not()) {
            _state.update { it.copy(androidLogcat = it.androidLogcat.copy(available = false, message = str(R.string.an_install_apk_before_logcat))) }
            return
        }
        if (!hasLogcatAccess()) {
            _state.update { it.copy(androidLogcat = it.androidLogcat.copy(available = false, message = LOGCAT_GRANT_COMMAND, packageName = packageName)) }
            return
        }
        val app = getApplication<Application>()
        val uid = runCatching { app.packageManager.getApplicationInfo(packageName, 0).uid }.getOrNull()
        if (uid == null) {
            _state.update { it.copy(androidLogcat = it.androidLogcat.copy(available = false, message = str(R.string.an_installed_app_not_found))) }
            return
        }
        androidLogcatJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val root = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_LOGS) != PackageManager.PERMISSION_GRANTED
                val since = androidLaunchAtMillis?.let {
                    SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(it))
                } ?: "1"
                val logCommand = "/system/bin/logcat --uid=$uid -v threadtime -T '$since'"
                val process = if (root) ProcessBuilder("su", "-c", logCommand).redirectErrorStream(true).start()
                    else ProcessBuilder("/system/bin/logcat", "--uid=$uid", "-v", "threadtime", "-T", since).redirectErrorStream(true).start()
                androidLogcatProcess = process
                _state.update { it.copy(androidLogcat = it.androidLogcat.copy(available = true, running = true, paused = false, message = null, packageName = packageName)) }
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { raw ->
                        if (!_state.value.androidLogcat.paused) appendAndroidLogLine(raw)
                    }
                }
            }.onFailure { error ->
                _state.update { it.copy(androidLogcat = it.androidLogcat.copy(running = false, message = error.message ?: str(R.string.an_logcat_stopped))) }
            }
            androidLogcatProcess = null
            _state.update { it.copy(androidLogcat = it.androidLogcat.copy(running = false)) }
        }
    }

    private fun appendAndroidLogLine(raw: String) {
        val levelChar = Regex("\\s([VDIWEF])\\s").find(raw)?.groupValues?.getOrNull(1)
        val level = when (levelChar) {
            "D" -> AndroidLogLevel.DEBUG; "I" -> AndroidLogLevel.INFO; "W" -> AndroidLogLevel.WARNING
            "E" -> AndroidLogLevel.ERROR; "F" -> AndroidLogLevel.FATAL; else -> AndroidLogLevel.VERBOSE
        }
        val location = Regex("([A-Za-z0-9_]+\\.(?:kt|java)):(\\d+)").find(raw)
        _state.update { current ->
            val line = AndroidLogLine(
                id = System.nanoTime(), text = raw, level = level,
                filePath = location?.groupValues?.getOrNull(1), line = location?.groupValues?.getOrNull(2)?.toIntOrNull(),
            )
            current.copy(androidLogcat = current.androidLogcat.copy(lines = (current.androidLogcat.lines + line).takeLast(MAX_LOGCAT_LINES)))
        }
    }

    fun stopAndroidLogcat() {
        androidLogcatProcess?.destroy()
        androidLogcatJob?.cancel()
        androidLogcatJob = null
        _state.update { it.copy(androidLogcat = it.androidLogcat.copy(running = false)) }
    }

    fun toggleAndroidLogcatPause() = _state.update { it.copy(androidLogcat = it.androidLogcat.copy(paused = !it.androidLogcat.paused)) }
    fun clearAndroidLogcat() = _state.update { it.copy(androidLogcat = it.androidLogcat.copy(lines = emptyList())) }
    fun setAndroidLogcatQuery(value: String) = _state.update { it.copy(androidLogcat = it.androidLogcat.copy(query = value)) }
    fun setAndroidLogcatLevel(value: AndroidLogLevel) = _state.update { it.copy(androidLogcat = it.androidLogcat.copy(minimumLevel = value)) }

    fun openAndroidLogLine(line: AndroidLogLine) {
        val fileName = line.filePath ?: return
        openAndroidIssue(AndroidBuildIssue(title = "Logcat", detail = line.text, filePath = fileName, line = line.line))
    }


    fun toggleTheme() {
        val next = if (_state.value.themeMode == com.mobileharness.code.ui.theme.AppThemeMode.DARK) {
            com.mobileharness.code.ui.theme.AppThemeMode.LIGHT
        } else {
            com.mobileharness.code.ui.theme.AppThemeMode.DARK
        }
        setThemeMode(next)
    }

    fun setThemeMode(mode: com.mobileharness.code.ui.theme.AppThemeMode) {
        preferences.themeMode = mode.name.lowercase()
        _state.update { it.copy(themeMode = mode) }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        preferences.dynamicColorEnabled = enabled
        _state.update { it.copy(dynamicColorEnabled = enabled) }
    }

    fun setSidekickFabOffset(offset: Float) {
        preferences.sidekickFabOffset = offset
        _state.update { it.copy(sidekickFabOffset = offset.coerceIn(0f, 1f)) }
    }

    fun setLanguage(code: String) {
        preferences.languageCode = code
        _state.update { it.copy(languageCode = code) }
    }

    fun finishInitialLanguageSetup() {
        preferences.initialLanguageSelected = true
        _state.update { it.copy(initialLanguageSelected = true) }
    }

    fun reopenInitialLanguageSetup() {
        preferences.initialLanguageSelected = false
        _state.update { it.copy(initialLanguageSelected = false) }
    }

    fun getSavedApiKey(providerId: String): String = vault.get(providerId).orEmpty()

    fun getSavedApiKeys(providerId: String): List<ApiKeyInfo> = vault.list(providerId)

    fun addApiKey(providerId: String, name: String, secret: String): List<ApiKeyInfo> {
        vault.add(providerId, name, secret)
        val keys = vault.list(providerId)
        refreshActiveApiKey(providerId)
        return keys
    }

    fun activateApiKey(providerId: String, keyId: String): List<ApiKeyInfo> {
        vault.activate(providerId, keyId)
        refreshActiveApiKey(providerId)
        return vault.list(providerId)
    }

    fun removeApiKey(providerId: String, keyId: String): List<ApiKeyInfo> {
        vault.remove(providerId, keyId)
        refreshActiveApiKey(providerId)
        return vault.list(providerId)
    }

    fun setApiKeyEnabled(providerId: String, keyId: String, enabled: Boolean): List<ApiKeyInfo> {
        vault.setEnabled(providerId, keyId, enabled)
        refreshActiveApiKey(providerId)
        return vault.list(providerId)
    }

    // ── Central AI provider library: remote catalog + configs + defaults ────────────────────

    /** Fetches, verifies and merges the remote AI catalog; keeps the cached/bundled catalog on failure. */
    fun refreshAiCatalog() {
        if (_state.value.aiCatalogRefreshing) return
        _state.update { it.copy(aiCatalogRefreshing = true, aiCatalogMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { aiCatalogStore.refresh() }
            val cached = aiCatalogStore.cached()
            when (result) {
                is AiCatalogRefreshResult.Updated -> {
                    AiProviderCatalog.applyRemote(aiCatalogStore.mergedProviders())
                    _state.update {
                        it.copy(
                            aiCatalogRefreshing = false,
                            aiCatalogVersion = result.version,
                            aiCatalogUpdatedAtMillis = cached?.fetchedAtMillis ?: System.currentTimeMillis(),
                            aiCatalogMessage = str(R.string.ai_catalog_updated, result.providerCount),
                        )
                    }
                }
                is AiCatalogRefreshResult.UpToDate -> _state.update {
                    it.copy(
                        aiCatalogRefreshing = false,
                        aiCatalogVersion = cached?.version ?: 0L,
                        aiCatalogUpdatedAtMillis = cached?.fetchedAtMillis ?: 0L,
                        aiCatalogMessage = str(R.string.ai_catalog_uptodate),
                    )
                }
                is AiCatalogRefreshResult.Unavailable -> _state.update {
                    it.copy(
                        aiCatalogRefreshing = false,
                        aiCatalogVersion = cached?.version ?: 0L,
                        aiCatalogUpdatedAtMillis = cached?.fetchedAtMillis ?: 0L,
                        aiCatalogMessage = result.reason,
                    )
                }
            }
        }
    }

    /** Hydrates the in-memory catalog overlay from the last cached remote merge (offline-friendly). */
    fun loadCachedAiCatalog() {
        AiProviderCatalog.applyRemote(aiCatalogStore.mergedProviders())
        val cached = aiCatalogStore.cached()
        _state.update {
            it.copy(
                aiCatalogVersion = cached?.version ?: 0L,
                aiCatalogUpdatedAtMillis = cached?.fetchedAtMillis ?: 0L,
            )
        }
    }

    // ── Per-provider named configs + per-tool default models ───────────────────────────────

    fun saveProviderConfig(providerId: String, config: SavedProviderConfig): List<SavedProviderConfig> =
        providerConfigStore.addConfig(providerId, config)

    fun listProviderConfigs(providerId: String): List<SavedProviderConfig> =
        providerConfigStore.load(providerId).configs

    fun deleteProviderConfig(providerId: String, configId: String): List<SavedProviderConfig> =
        providerConfigStore.deleteConfig(providerId, configId)

    fun setProviderDefaultModel(providerId: String, tool: AiToolTarget, model: String) =
        providerConfigStore.setDefaultModel(providerId, tool, model)

    fun providerDefaultModel(providerId: String, tool: AiToolTarget): String? =
        providerConfigStore.defaultModel(providerId, tool)

    private fun refreshActiveApiKey(providerId: String) {
        if (_state.value.provider.keyId != providerId) return
        val keys = vault.list(providerId)
        _state.update { current ->
            current.copy(
                activeApiKeyName = keys.firstOrNull(ApiKeyInfo::isActive)?.name,
                provider = current.provider.copy(hasSecret = keys.isNotEmpty()),
            )
        }
    }

    /** Ids of central AI provider library entries the user starred. */
    fun providerFavorites(): Set<String> = preferences.aiProviderFavorites

    /** Most-recently used central AI provider library ids, newest first. */
    fun providerRecents(): List<String> = preferences.aiProviderRecents

    fun toggleProviderFavorite(id: String) = preferences.toggleAiProviderFavorite(id)

    fun recordProviderRecent(id: String) = preferences.recordAiProviderRecent(id)

    /** Keeps both agent bridges mapped to the same workspace root; the active one is used. */
    private fun configureBridgeRoots(projectId: String, rootPath: String) {
        claudeRuntime.configureProjectRoot(projectId, rootPath)
        dshRuntime.configureProjectRoot(projectId, rootPath)
        antigravityRuntime.configureProjectRoot(projectId, rootPath)
        publishPermissionScope(projectId, rootPath)
    }

    /**
     * Publishes the REAL runtime scope to [PermissionController]: the canonical workspace root of
     * the active project plus the hosts the app is allowed to reach.
     *
     * Without this the policy's out-of-workspace / untrusted-destination hard blocks could never
     * fire, because [PermissionController.decide] would always see an empty scope. Publishing it
     * here (the same place the bridges learn their root) keeps a single source of truth; closing
     * the project withdraws it again via [clearPermissionScope].
     */
    private fun publishPermissionScope(projectId: String, rootPath: String) {
        runCatching {
            PermissionController.initialize(getApplication())
            val base = File(getApplication<Application>().filesDir, "workspaces/$projectId").canonicalPath
            val root = PermissionScope.workspaceRoot(base, rootPath)
            if (root == null) {
                PermissionController.clearRuntimeScope()
                return@runCatching
            }
            val state = _state.value
            PermissionController.setRuntimeScope(
                workspaceRoots = setOf(root),
                trustedHosts = PermissionScope.hostsFrom(
                    state.mcpServers.map { it.url } + state.sshProfiles.map { it.host },
                ),
            )
        }
    }

    /** Withdraws the published workspace scope (project closed / deleted). */
    private fun clearPermissionScope() {
        runCatching { PermissionController.clearRuntimeScope() }
    }

    init {
        runCatching { loadCachedAiCatalog() }
        viewModelScope.launch { RuntimeSetupController.snapshot.collect(::onSetupSnapshot) }
        viewModelScope.launch { claudeRuntime.events.collect(::onRuntimeEvent) }
        viewModelScope.launch { bootstrap() }
    }

    private suspend fun bootstrap() {
        if (!supportsArm64Runtime(android.os.Build.SUPPORTED_ABIS, System.getProperty("os.arch"))) {
            _state.update {
                it.copy(
                    startupStage = StartupStage.SETUP_REQUIRED,
                    startupMessage = str(R.string.vm_arm64_required),
                    startupError = null,
                    startupErrorIsOffline = false,
                )
            }
            return
        }
        val setupSnapshot = RuntimeSetupController.snapshot.value
        if (setupSnapshot.status == RuntimeSetupStatus.RUNNING) {
            onSetupSnapshot(setupSnapshot)
            resumeRuntimeSetupService()
            return
        }
        val installed = withContext(Dispatchers.IO) {
            // Upgrades from the old single-bundle layout keep every already-installed tool.
            installer.migrateLegacyToolMarkers()
            installer.isInstalled().also { ready ->
                if (ready) {
                    installer.cleanupLegacyWorkspaceScaffolding()
                    runCatching { com.mobileharness.code.backup.BackupManager.applyPendingHome(getApplication<Application>().filesDir) }
                }
            }
        }
        _state.update { current ->
            current.copy(
                installedDevStacks = if (installed) installer.installedStacks() else current.installedDevStacks,
                installedAgentVersions = if (installed) installer.installedAgentVersions() else emptyMap(),
                denoEnabled = if (installed) installer.isDenoEnabled() else current.denoEnabled,
                denoVersion = if (installed) installer.denoInstalledVersion() else current.denoVersion,
            )
        }
        when {
            !installed && setupSnapshot.status == RuntimeSetupStatus.ERROR -> onSetupSnapshot(setupSnapshot)
            !installed -> _state.update { it.copy(startupStage = StartupStage.SETUP_REQUIRED, startupProgress = 0f) }
            !preferences.onboardingComplete -> {
                preferences.runtimeSetupComplete = true
                _state.update { it.copy(startupStage = StartupStage.MODEL_SETUP, startupProgress = 1f) }
            }
            else -> initializeRuntime()
        }
    }

    fun startRuntimeSetup() {
        if (state.value.startupStage == StartupStage.INSTALLING) return
        setupCompletionHandled = false
        _state.update {
            it.copy(
                startupStage = StartupStage.INSTALLING,
                startupProgress = 0.01f,
                startupMessage = str(R.string.vm_preparing_workspace),
                startupBytes = null,
                startupLogs = listOf("\$ " + str(R.string.vm_preparing_workspace)),
                startupIndeterminate = false,
                startupError = null,
                startupErrorIsOffline = false,
                showDetailedSetupProgress = true,
            )
        }
        resumeRuntimeSetupService()
    }

    fun retryStartup() {
        if (installer.isInstalled()) viewModelScope.launch { initializeRuntime() } else {
            _state.update { it.copy(startupStage = StartupStage.SETUP_REQUIRED, startupError = null) }
            startRuntimeSetup()
        }
    }

    private fun resumeRuntimeSetupService() {
        val stacks = _state.value.selectedDevStacks.joinToString(",") { it.name }
        ContextCompat.startForegroundService(
            getApplication(),
            Intent(getApplication(), RuntimeSetupService::class.java)
                .setAction(RuntimeSetupService.ACTION_START)
                .putExtra(RuntimeSetupService.EXTRA_STACKS, stacks)
                .putExtra(RuntimeSetupService.EXTRA_AGENT, _state.value.agentKind.name),
        )
    }

    private fun onSetupSnapshot(snapshot: RuntimeSetupSnapshot) {
        when (snapshot.status) {
            RuntimeSetupStatus.RUNNING -> _state.update {
                it.copy(
                    startupStage = StartupStage.INSTALLING,
                    startupProgress = snapshot.progress,
                    startupMessage = snapshot.message,
                    startupBytes = snapshot.totalBytes?.let { total -> (snapshot.downloadedBytes ?: 0L) to total },
                    startupLogs = snapshot.logs,
                    startupIndeterminate = snapshot.indeterminate,
                    startupError = null,
                    startupErrorIsOffline = false,
                )
            }
            RuntimeSetupStatus.COMPLETE -> {
                if (setupCompletionHandled) return
                setupCompletionHandled = true
                preferences.runtimeSetupComplete = true
                viewModelScope.launch {
                    val snapshot = withContext(Dispatchers.IO) {
                        RuntimeToolsSnapshot(
                            installedStacks = installer.installedStacks(),
                            installedAgents = installer.installedAgentVersions(),
                            denoEnabled = installer.isDenoEnabled(),
                            denoVersion = installer.denoInstalledVersion(),
                        )
                    }
                    _state.update {
                        it.copy(
                            installedDevStacks = snapshot.installedStacks,
                            installedAgentVersions = snapshot.installedAgents,
                            denoEnabled = snapshot.denoEnabled,
                            denoVersion = snapshot.denoVersion,
                        )
                    }
                    if (preferences.onboardingComplete) {
                        initializeRuntime()
                    } else {
                        _state.update {
                            it.copy(
                                startupStage = StartupStage.MODEL_SETUP,
                                startupProgress = 1f,
                                startupBytes = null,
                                startupIndeterminate = false,
                            )
                        }
                    }
                }
            }
            RuntimeSetupStatus.ERROR -> _state.update {
                it.copy(
                    startupStage = StartupStage.ERROR,
                    startupMessage = snapshot.message,
                    startupProgress = snapshot.progress,
                    startupLogs = snapshot.logs,
                    startupIndeterminate = false,
                    startupError = snapshot.errorMessage,
                    startupErrorIsOffline = snapshot.offline,
                )
            }
            RuntimeSetupStatus.CANCELLED -> _state.update {
                it.copy(
                    startupStage = StartupStage.SETUP_REQUIRED,
                    startupMessage = str(R.string.vm_setup_paused),
                    startupProgress = snapshot.progress,
                    startupLogs = snapshot.logs,
                    startupIndeterminate = false,
                )
            }
            RuntimeSetupStatus.IDLE -> Unit
        }
    }

    private suspend fun initializeRuntime() {
        val startedAt = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                startupStage = StartupStage.INITIALIZING,
                startupProgress = 0.05f,
                startupMessage = str(R.string.vm_opening_workspace),
                startupBytes = null,
                startupLogs = listOf("\$ " + str(R.string.vm_opening_workspace)),
                startupIndeterminate = false,
                startupError = null,
                startupErrorIsOffline = false,
            )
        }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                installer.initializeExisting { progress ->
                    _state.update { current ->
                        current.copy(
                            startupProgress = 0.05f + progress.fraction * 0.95f,
                            startupMessage = progress.message,
                            startupBytes = null,
                            startupLogs = mergeStartupLog(current.startupLogs, progress),
                        )
                    }
                }
            }
        }
        if (result.isSuccess) {
            // The real version probe can finish in a fraction of a second on fast phones.
            // Keep the successful loading state visible long enough to be understandable.
            val remaining = MINIMUM_INITIALIZATION_SCREEN_MS - (SystemClock.elapsedRealtime() - startedAt)
            if (remaining > 0) delay(remaining)
            _state.update {
                it.copy(
                    startupStage = StartupStage.READY,
                    startupProgress = 1f,
                    installedDevStacks = installer.installedStacks(),
                    installedAgentVersions = installer.installedAgentVersions(),
                    agentUpdates = requiredAgentUpdates(),
                    denoEnabled = installer.isDenoEnabled(),
                    denoVersion = installer.denoInstalledVersion(),
                )
            }
            restoreLastSession()
            autoPingApi()
            checkForAppUpdate()
        } else {
            showStartupError(result.exceptionOrNull() ?: UserFacingException(str(R.string.vm_initialization_failed)))
        }
    }

    fun checkForAppUpdate(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - preferences.lastAppUpdateCheckMillis < 24L * 60L * 60L * 1000L) return
        viewModelScope.launch(Dispatchers.IO) {
            val update = runCatching { appUpdater().check() }.getOrNull()
            preferences.lastAppUpdateCheckMillis = System.currentTimeMillis()
            if (update != null) {
                _state.update {
                    it.copy(appUpdate = update, appUpdateStatus = AppUpdateStatus.AVAILABLE, appUpdateError = null)
                }
            }
        }
    }

    /** Debug builds only: persist a manifest URL override and re-check immediately. */
    fun setDebugUpdateManifestUrl(url: String) {
        if (!BuildConfig.DEBUG) return
        preferences.debugUpdateManifestUrl = url.trim()
        preferences.lastAppUpdateCheckMillis = 0L
        checkForAppUpdate(force = true)
    }

    /** Debug builds only: clear the manifest URL override and re-check the default channel. */
    fun clearDebugUpdateManifestUrl() {
        if (!BuildConfig.DEBUG) return
        preferences.debugUpdateManifestUrl = ""
        preferences.lastAppUpdateCheckMillis = 0L
        checkForAppUpdate(force = true)
    }

    /** Debug builds only: the currently-active manifest URL override (empty = default). */
    fun debugUpdateManifestUrl(): String = if (BuildConfig.DEBUG) preferences.debugUpdateManifestUrl else ""

    fun installAppUpdate() {
        val info = _state.value.appUpdate ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getApplication<Application>().packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(appUpdateStatus = AppUpdateStatus.PERMISSION_REQUIRED) }
            return
        }
        if (_state.value.appUpdateStatus == AppUpdateStatus.DOWNLOADING) return
        _state.update {
            it.copy(appUpdateStatus = AppUpdateStatus.DOWNLOADING, appUpdateDownloadedBytes = 0L, appUpdateTotalBytes = info.sizeBytes, appUpdateError = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                appUpdater().download(info) { downloaded, total ->
                    _state.update { current -> current.copy(appUpdateDownloadedBytes = downloaded, appUpdateTotalBytes = total) }
                }
            }.onSuccess { apk ->
                _state.update { it.copy(appUpdateStatus = AppUpdateStatus.INSTALLING) }
                runCatching { AndroidAppInstaller.install(getApplication(), apk) }.onFailure { error ->
                    _state.update { it.copy(appUpdateStatus = AppUpdateStatus.ERROR, appUpdateError = error.message ?: str(R.string.vm_installer_start_failed)) }
                }
            }.onFailure { error ->
                _state.update { it.copy(appUpdateStatus = AppUpdateStatus.ERROR, appUpdateError = error.message ?: str(R.string.vm_update_download_failed)) }
            }
        }
    }

    fun dismissAppUpdateError() {
        _state.update { it.copy(appUpdateStatus = AppUpdateStatus.AVAILABLE, appUpdateError = null) }
    }

    private fun mergeStartupLog(
        existing: List<String>,
        progress: RuntimeInstallProgress,
    ): List<String> {
        val prefix = "\$ ${progress.message}"
        val bytes = progress.totalBytes?.let { total ->
            val downloaded = progress.downloadedBytes ?: 0L
            " — %.1f / %.1f MB".format(downloaded / 1_048_576.0, total / 1_048_576.0)
        }.orEmpty()
        val nextLine = prefix + bytes
        val updated = if (existing.lastOrNull()?.startsWith(prefix) == true) {
            existing.dropLast(1) + nextLine
        } else {
            existing + nextLine
        }
        return updated.takeLast(80)
    }

    private fun showStartupError(error: Throwable) {
        val isOffline = generateSequence(error as Throwable?) { it.cause }
            .any { cause ->
                cause is UnknownHostException ||
                    cause.message.orEmpty().contains("unable to resolve host", ignoreCase = true) ||
                    cause.message.orEmpty().contains("no address associated with hostname", ignoreCase = true)
            }
        val message = if (isOffline) {
            str(R.string.vm_setup_offline)
        } else {
            error.message?.take(300) ?: str(R.string.vm_setup_generic_error)
        }
        _state.update {
            it.copy(
                startupStage = StartupStage.ERROR,
                startupError = message,
                startupErrorIsOffline = isOffline,
            )
        }
    }

    fun finishOnboarding(profile: ProviderProfile, secret: String) {
        vault.put(profile.keyId, secret)
        val saved = profile.copy(
            hasSecret = secret.isNotBlank() || vault.contains(profile.keyId),
        )
        preferences.saveProvider(saved, _state.value.agentKind)
        preferences.onboardingComplete = true
        _state.update { it.copy(onboardingComplete = true, provider = saved, startupStage = StartupStage.READY) }
        refreshActiveApiKey(profile.keyId)
        autoPingApi()
    }

    /**
     * Persists Claude Code custom headers for one provider, bound to [baseUrl].
     *
     * Called as the field changes rather than from [finishOnboarding], so the text is stored even
     * if the user never taps "Test connection". Blank text clears the entry; invalid text is
     * rejected by the store and leaves the previous value in place.
     */
    fun saveClaudeCustomHeaders(providerId: String, baseUrl: String, headers: String) {
        preferences.saveClaudeCustomHeaders(providerId, baseUrl, headers)
    }

    /** Stored headers for one provider, bound to [baseUrl]; used to prefill the settings field. */
    fun getClaudeCustomHeaders(providerId: String, baseUrl: String): String =
        preferences.claudeCustomHeaders(providerId, baseUrl)

    /**
     * Current DeepSeek thinking effort: `low`, `high`, `max`, or empty for DeepSeek's own default.
     * An unrecognized stored value is reported as empty rather than echoed back to the UI.
     */
    fun deepSeekReasoningEffort(): String =
        DeepSeekProvider.normalizeEffort(preferences.deepSeekReasoningEffort).orEmpty()

    /**
     * Stores the DeepSeek thinking effort. Only the documented levels (and the empty "default")
     * are accepted; anything else is ignored so a hand-edited preference cannot inject a value
     * DeepSeek would reject on every request.
     */
    fun setDeepSeekReasoningEffort(effort: String) {
        val normalized = if (effort.isBlank()) "" else DeepSeekProvider.normalizeEffort(effort) ?: return
        preferences.deepSeekReasoningEffort = normalized
    }

    /**
     * Effort to attach to an app-side request for [profile], or null when the provider is not
     * DeepSeek. Kept next to [customHeadersFor] so every request path resolves it the same way.
     */
    private fun deepSeekEffortFor(profile: ProviderProfile): String? =
        if (profile.kind == ProviderKind.DEEPSEEK) DeepSeekProvider.normalizeEffort(preferences.deepSeekReasoningEffort) else null

    /**
     * Headers to attach to a request for [profile], resolved from the encrypted store.
     *
     * The store holds the base-URL binding, so a profile whose URL has since changed resolves to
     * no headers instead of carrying a token to the new host.
     */
    private fun customHeadersFor(profile: ProviderProfile, agent: AgentKind): Map<String, String> {
        if (!agentAcceptsCustomHeaders(agent, profile.kind)) return emptyMap()
        val stored = preferences.claudeCustomHeaders(profile.providerId, profile.resolvedBaseUrl)
        return parseCustomHeaderLines(stored).orEmpty()
    }

    fun finishAntigravityOnboarding() {
        check(_state.value.antigravityAuth.status == AntigravityAuthStatus.SIGNED_IN) {
            str(R.string.vm_antigravity_sign_in_first)
        }
        preferences.onboardingComplete = true
        _state.update { it.copy(onboardingComplete = true, startupStage = StartupStage.READY) }
    }

    /** Finishes first run without a provider so it can be configured later from Settings. */
    fun skipOnboarding() {
        preferences.onboardingComplete = true
        _state.update { it.copy(onboardingComplete = true, startupStage = StartupStage.READY) }
    }

    /** Lets first-run users escape a provider/login failure without losing saved credentials. */
    fun chooseOnboardingAgent(kind: AgentKind) {
        selectAgent(kind)
        _state.update {
            it.copy(
                startupStage = if (installer.isAgentInstalled(kind)) {
                    StartupStage.MODEL_SETUP
                } else {
                    StartupStage.SETUP_REQUIRED
                },
                startupError = null,
                startupErrorIsOffline = false,
            )
        }
    }

    fun updateProvider(profile: ProviderProfile, secret: String) = finishOnboarding(profile, secret)

    fun finishBackgroundSetup() {
        preferences.backgroundSetupComplete = true
        _state.update { it.copy(backgroundSetupComplete = true) }
    }

    /** Called from the first-launch setup screen; persists the agent choice for setup and Settings. */
    fun selectAgent(kind: AgentKind) {
        if (_state.value.agentKind == kind) return
        if (_state.value.isRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_agent_before_switching)) }
            return
        }
        val selectingInitialAgent = !preferences.runtimeSetupComplete
        preferences.agentKind = kind.stableId
        if (selectingInitialAgent) preferences.primaryAgentKind = kind.stableId
        _state.update { current ->
            preferences.saveProvider(current.provider, current.agentKind)
            val provider = preferences.loadProvider(vault, kind)
            current.copy(
                agentKind = kind,
                primaryAgentKind = if (selectingInitialAgent) kind else current.primaryAgentKind,
                provider = provider,
                activeApiKeyName = vault.list(provider.keyId).firstOrNull(ApiKeyInfo::isActive)?.name,
                // Ping results belong to the previous agent; never leak them across.
                apiPingStatus = ApiPingStatus.IDLE,
                apiPingMessage = null,
            )
        }
    }

    /** Installs the other agent on demand (Settings) with live progress, then switches to it. */
    fun installAgent(kind: AgentKind) {
        if (_state.value.agentInstalling != null) return
        if (_state.value.isRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_agent_before_switching)) }
            return
        }
        if (installer.isAgentInstalled(kind)) {
            selectAgent(kind)
            return
        }
        _state.update {
            it.copy(
                agentInstalling = kind,
                agentMessage = str(R.string.vm_preparing_named, kind.localizedTitle(getApplication())),
                agentProgress = 0f,
                agentDownloadedBytes = null,
                agentTotalBytes = null,
                agentBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            var sampleBytes = 0L
            var sampleAt = SystemClock.elapsedRealtime()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    agentRegistry.require(kind).install(installer) { progress ->
                        val now = SystemClock.elapsedRealtime()
                        val bytes = progress.downloadedBytes
                        val elapsed = now - sampleAt
                        val speed = if (bytes != null && elapsed >= 500L) {
                            ((bytes - sampleBytes).coerceAtLeast(0L) * 1_000L / elapsed.coerceAtLeast(1L)).also {
                                sampleBytes = bytes
                                sampleAt = now
                            }
                        } else _state.value.agentBytesPerSecond
                        _state.update { current ->
                            current.copy(
                                agentMessage = progress.message,
                                agentProgress = progress.fraction.coerceIn(0f, 1f),
                                agentDownloadedBytes = bytes ?: current.agentDownloadedBytes,
                                agentTotalBytes = progress.totalBytes ?: current.agentTotalBytes,
                                agentBytesPerSecond = speed,
                            )
                        }
                    }
                }
            }
            result.onSuccess {
                if (kind == AgentKind.DEEPSEEK_HARNESS) preferences.dshVersion = installer.dshVersion
                selectAgent(kind)
            }
            _state.update { current ->
                current.copy(
                    installedAgentVersions = installer.installedAgentVersions(),
                    agentUpdates = requiredAgentUpdates(),
                    agentInstalling = null,
                    agentProgress = 0f,
                    agentDownloadedBytes = null,
                    agentTotalBytes = null,
                    agentBytesPerSecond = null,
                    agentMessage = result.fold(
                        onSuccess = { str(R.string.vm_agent_ready, kind.localizedTitle(getApplication())) },
                        onFailure = { _ -> result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_install_failed_named, kind.localizedTitle(getApplication())) },
                    ),
                )
            }
        }
    }

    /**
     * Updates that this build requires regardless of what the network says. Antigravity CLI
     * builds below the supported minimum cannot keep a usable Google sign-in, so they are
     * offered even when the release manifest is unreachable (offline installs included).
     */
    private fun requiredAgentUpdates(): Map<AgentKind, AgentUpdateInfo> =
        runCatching { installer.requiredAntigravityUpdate() }.getOrNull()
            ?.let { mapOf(AgentKind.ANTIGRAVITY to it) }
            .orEmpty()

    fun checkAgentUpdates() {
        if (_state.value.agentUpdatesChecking || _state.value.agentUpdating != null || _state.value.isRunning) return
        _state.update { it.copy(agentUpdatesChecking = true, agentUpdateMessage = str(R.string.vm_checking_agent_releases)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { installer.checkAgentUpdates() } }
            _state.update {
                it.copy(
                    // Keep required upgrades visible even if the release check missed them.
                    agentUpdates = result.getOrDefault(emptyMap()) + requiredAgentUpdates(),
                    agentUpdatesChecking = false,
                    agentUpdateMessage = result.fold(
                        onSuccess = { updates -> if (updates.isEmpty()) str(R.string.vm_agents_up_to_date) else plural(R.plurals.vm_agent_updates_available, updates.size, updates.size) },
                        onFailure = { error -> error.message?.take(200) ?: str(R.string.vm_agent_update_check_failed) },
                    ),
                )
            }
        }
    }

    fun updateAgent(kind: AgentKind) {
        val update = _state.value.agentUpdates[kind] ?: return
        if (_state.value.agentUpdating != null || _state.value.agentInstalling != null || _state.value.isRunning) return
        _state.update {
            it.copy(
                agentUpdating = kind,
                agentUpdateMessage = str(R.string.vm_preparing_version, kind.localizedTitle(getApplication()), update.latestVersion),
                agentUpdateProgress = 0f,
                agentUpdateIndeterminate = false,
                agentUpdateDownloadedBytes = null,
                agentUpdateTotalBytes = null,
                agentUpdateBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            var sampleBytes = 0L
            var sampleAt = SystemClock.elapsedRealtime()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    installer.updateAgent(kind, update.latestVersion) { progress ->
                        val now = SystemClock.elapsedRealtime()
                        val bytes = progress.downloadedBytes
                        val elapsed = now - sampleAt
                        val speed = if (bytes != null && elapsed >= 500L) {
                            ((bytes - sampleBytes).coerceAtLeast(0L) * 1_000L / elapsed.coerceAtLeast(1L)).also {
                                sampleBytes = bytes
                                sampleAt = now
                            }
                        } else _state.value.agentUpdateBytesPerSecond
                        _state.update {
                            it.copy(
                                agentUpdateMessage = progress.message,
                                agentUpdateProgress = progress.fraction.coerceIn(0f, 1f),
                                agentUpdateIndeterminate = progress.indeterminate,
                                agentUpdateDownloadedBytes = bytes ?: it.agentUpdateDownloadedBytes,
                                agentUpdateTotalBytes = progress.totalBytes ?: it.agentUpdateTotalBytes,
                                agentUpdateBytesPerSecond = speed,
                            )
                        }
                    }
                }
            }
            _state.update { current ->
                current.copy(
                    installedAgentVersions = installer.installedAgentVersions(),
                    agentUpdates = (if (result.isSuccess) current.agentUpdates - kind else current.agentUpdates) +
                        requiredAgentUpdates(),
                    agentUpdating = null,
                    agentUpdateMessage = result.fold(
                        onSuccess = { str(R.string.vm_agent_updated_to, kind.localizedTitle(getApplication()), update.latestVersion) },
                        onFailure = { error -> error.message?.take(220) ?: str(R.string.vm_update_failed_named, kind.localizedTitle(getApplication())) },
                    ),
                    agentUpdateProgress = if (result.isSuccess) 1f else 0f,
                    agentUpdateIndeterminate = false,
                    agentUpdateDownloadedBytes = null,
                    agentUpdateTotalBytes = null,
                    agentUpdateBytesPerSecond = null,
                )
            }
            // A newer CLI can offer model families the cached list never saw, so reload it
            // as soon as an Antigravity upgrade succeeds (the account is still signed in).
            if (result.isSuccess && kind == AgentKind.ANTIGRAVITY) {
                refreshAntigravityModels(quiet = true)
            }
        }
    }

    fun startAntigravityLogin() {
        if (_state.value.agentInstalling != null || _state.value.isRunning) return
        lastOpenedAntigravityAuthUrl = null
        viewModelScope.launch { antigravityAuthController.beginLogin() }
    }

    fun submitAntigravityCode(code: String) {
        runCatching { antigravityAuthController.submitCode(code) }
            .onFailure { error -> _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_submit_code_failed)) } }
    }

    fun logoutAntigravity() {
        viewModelScope.launch {
            runCatching { antigravityAuthController.logout() }
                .onFailure { error -> _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_sign_out_failed)) } }
        }
    }

    fun setAntigravityModel(model: String) {
        preferences.antigravityModel = model
        val modelEffort = antigravityEffortFromModel(model)
        if (modelEffort != null) preferences.antigravityEffort = modelEffort
        _state.update {
            it.copy(
                antigravityModel = model,
                antigravityEffort = modelEffort ?: it.antigravityEffort,
            )
        }
    }

    fun setAntigravityEffort(effort: String) {
        if (effort !in setOf("low", "medium", "high")) return
        val current = _state.value
        val matchingModel = antigravityModelWithEffort(current.antigravityModel, effort)
            ?.takeIf { candidate -> current.antigravityModels.isEmpty() || candidate in current.antigravityModels }
        if (current.antigravityModel.isNotBlank() &&
            antigravityEffortFromModel(current.antigravityModel) != null &&
            matchingModel == null
        ) {
            _state.update { it.copy(toastMessage = str(
                R.string.vm_model_no_effort,
                str(
                    when (effort) {
                        "low" -> R.string.vm_effort_low
                        "medium" -> R.string.vm_effort_medium
                        else -> R.string.vm_effort_high
                    },
                ),
            )) }
            return
        }
        preferences.antigravityEffort = effort
        matchingModel?.let { preferences.antigravityModel = it }
        _state.update {
            it.copy(
                antigravityEffort = effort,
                antigravityModel = matchingModel ?: it.antigravityModel,
            )
        }
    }

    /** Drops the cached model list; the next refresh repopulates it for the current account. */
    private fun clearAntigravityModelCache() {
        if (preferences.antigravityModels.isEmpty() && _state.value.antigravityModels.isEmpty()) return
        preferences.antigravityModels = emptyList()
        preferences.antigravityModelsRefreshedMillis = 0L
        _state.update { it.copy(antigravityModels = emptyList()) }
    }

    /**
     * Reloads the models the signed-in account can use. [quiet] keeps failures out of the UI
     * for refreshes the user did not ask for, such as the one after a CLI upgrade.
     */
    fun refreshAntigravityModels(quiet: Boolean = false) {
        if (_state.value.antigravityModelsLoading || !installer.isAgentInstalled(AgentKind.ANTIGRAVITY)) return
        _state.update { it.copy(antigravityModelsLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val runtime = installer.installedRuntime()
                val workspace = File(getApplication<Application>().filesDir, "workspaces/antigravity-models").apply { mkdirs() }
                val process = installer.process(
                    runtime.proot,
                    runtime.rootfs,
                    workspace,
                    emptyMap(),
                    listOf(com.mobileharness.code.runtime.RuntimeInstaller.AGY_GUEST_PATH, "models"),
                    guestWorkspacePath = "/workspace/antigravity-models",
                    emulateHardLinks = false,
                )
                while (process.isAlive) delay(50)
                check(process.waitFor() == 0) { str(R.string.vm_antigravity_list_models_failed) }
                val output = (process as? NativeSpawnProcess)?.outputFile?.readTailText(MAX_PROCESS_OUTPUT_BYTES).orEmpty()
                output.lineSequence()
                    .map { sanitizeTerminalOutput(it).trim() }
                    .mapNotNull { line -> line.split(Regex("\\s+"), limit = 2).firstOrNull() }
                    .filter { it.matches(Regex("[a-z0-9][a-z0-9._-]+")) }
                    .distinct()
                    .toList()
                    .also { check(it.isNotEmpty()) { str(R.string.vm_antigravity_no_models) } }
            }
            withContext(Dispatchers.Main) {
                _state.update { current ->
                    result.fold(
                        onSuccess = { models ->
                            val preferred = antigravityModelWithEffort(
                                current.antigravityModel,
                                current.antigravityEffort,
                            )?.takeIf(models::contains)
                            val selected = preferred
                                ?: current.antigravityModel.takeIf(models::contains)
                                ?: models.first()
                            val selectedEffort = antigravityEffortFromModel(selected) ?: current.antigravityEffort
                            preferences.antigravityModel = selected
                            preferences.antigravityEffort = selectedEffort
                            // Cache the list: it belongs to this signed-in account and CLI version.
                            preferences.antigravityModels = models
                            preferences.antigravityModelsRefreshedMillis = System.currentTimeMillis()
                            current.copy(
                                antigravityModelsLoading = false,
                                antigravityModels = models,
                                antigravityModel = selected,
                                antigravityEffort = selectedEffort,
                            )
                        },
                        onFailure = { error -> current.copy(
                            antigravityModelsLoading = false,
                            toastMessage = if (quiet) current.toastMessage
                            else error.message ?: str(R.string.vm_antigravity_models_load_failed),
                        ) },
                    )
                }
            }
        }
    }

    /** Called from the first-launch tool picker; persists the choice for setup and Settings. */
    fun toggleDevStack(stack: DevStack) {
        if (stack == DevStack.WEB) return
        val updated = _state.value.selectedDevStacks.toMutableSet().apply {
            if (!add(stack)) remove(stack)
        }
        preferences.selectedDevStacks = updated.map { it.name }.toSet()
        _state.update { it.copy(selectedDevStacks = updated) }
    }

    /** Installs one development stack on demand (Settings) with live progress. */
    fun installDevStack(stack: DevStack, refreshAndroidHealthAfter: Boolean = false) {
        if (_state.value.devStackInstalling != null) return
        _state.update {
            it.copy(
                devStackInstalling = stack,
                devStackRemoving = false,
                devStackMessage = str(R.string.vm_preparing_named, stack.localizedLabel(getApplication())),
                devStackProgress = 0f,
                devStackBytes = null,
                devStackBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            var sampleBytes = 0L
            var sampleTime = android.os.SystemClock.elapsedRealtime()
            var latestSpeed: Long? = null
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    installer.ensureStackInstalled(stack) { progress ->
                        val transfer = progress.totalBytes?.let { total ->
                            (progress.downloadedBytes ?: 0L) to total
                        }
                        if (transfer != null) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            val elapsed = now - sampleTime
                            val delta = transfer.first - sampleBytes
                            if (delta < 0L) {
                                sampleBytes = transfer.first
                                sampleTime = now
                                latestSpeed = null
                            } else if (elapsed >= 500L) {
                                latestSpeed = (delta * 1_000L / elapsed).coerceAtLeast(0L)
                                sampleBytes = transfer.first
                                sampleTime = now
                            }
                        } else {
                            sampleBytes = 0L
                            sampleTime = android.os.SystemClock.elapsedRealtime()
                            latestSpeed = null
                        }
                        _state.update { current ->
                            current.copy(
                                devStackMessage = progress.message,
                                devStackProgress = progress.fraction.coerceIn(0f, 1f),
                                devStackBytes = transfer,
                                devStackBytesPerSecond = latestSpeed,
                            )
                        }
                    }
                }
            }
            _state.update { current ->
                current.copy(
                    devStackInstalling = null,
                    devStackRemoving = false,
                    installedDevStacks = if (result.isSuccess) current.installedDevStacks + stack else current.installedDevStacks,
                    devStackProgress = 0f,
                    devStackBytes = null,
                    devStackBytesPerSecond = null,
                    devStackMessage = result.fold(
                        onSuccess = { str(R.string.vm_stack_tools_ready, stack.localizedLabel(getApplication())) },
                        onFailure = { _ -> result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_install_failed_named, stack.localizedLabel(getApplication())) },
                    ),
                    denoEnabled = installer.isDenoEnabled(),
                    denoVersion = installer.denoInstalledVersion(),
                    androidHealthRunning = if (refreshAndroidHealthAfter) false else current.androidHealthRunning,
                )
            }
            if (refreshAndroidHealthAfter) refreshAndroidHealth()
        }
    }

    /** Removes an optional toolchain after the Settings confirmation dialog. */
    fun removeDevStack(stack: DevStack) {
        if (_state.value.devStackInstalling != null || stack == DevStack.WEB) return
        if (_state.value.isRunning || _state.value.projectTerminalRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_removing_tools)) }
            return
        }
        _state.update {
            it.copy(
                devStackInstalling = stack,
                devStackRemoving = true,
                devStackMessage = str(R.string.vm_removing_named, stack.localizedLabel(getApplication())),
                devStackProgress = 0.1f,
                devStackBytes = null,
                devStackBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    installer.removeStack(stack) { progress ->
                        _state.update { current ->
                            current.copy(
                                devStackMessage = progress.message,
                                devStackProgress = progress.fraction.coerceIn(0f, 1f),
                            )
                        }
                    }
                }
            }
            if (result.isSuccess) {
                val selected = _state.value.selectedDevStacks - stack
                preferences.selectedDevStacks = selected.map { it.name }.toSet()
            }
            _state.update { current ->
                current.copy(
                    selectedDevStacks = if (result.isSuccess) current.selectedDevStacks - stack else current.selectedDevStacks,
                    installedDevStacks = if (result.isSuccess) current.installedDevStacks - stack else current.installedDevStacks,
                    devStackInstalling = null,
                    devStackRemoving = false,
                    devStackProgress = 0f,
                    devStackMessage = result.fold(
                        onSuccess = { str(R.string.vm_removed_named, stack.localizedLabel(getApplication())) },
                        onFailure = { result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_remove_failed_named, stack.localizedLabel(getApplication())) },
                    ),
                    denoEnabled = installer.isDenoEnabled(),
                    denoVersion = installer.denoInstalledVersion(),
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.vm_removed_named, stack.localizedLabel(getApplication())) },
                        onFailure = { str(R.string.vm_remove_failed_named, stack.localizedLabel(getApplication())) },
                    ),
                )
            }
        }
    }

    /** Enables Deno for new terminal/agent sessions by creating the PATH symlink. */
    fun enableDeno() {
        if (_state.value.devStackInstalling != null) return
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { installer.enableDeno() } }
            _state.update { current ->
                current.copy(
                    denoEnabled = installer.isDenoEnabled(),
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.vm_deno_enabled) },
                        onFailure = { result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_deno_enable_failed) },
                    ),
                )
            }
        }
    }

    /** Disables Deno (removes only the PATH symlink, keeps the binary and cache). */
    fun disableDeno() {
        if (_state.value.devStackInstalling != null) return
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { installer.disableDeno() } }
            _state.update { current ->
                current.copy(
                    denoEnabled = installer.isDenoEnabled(),
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.vm_deno_disabled) },
                        onFailure = { result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_deno_disable_failed) },
                    ),
                )
            }
        }
    }

    /** Removes the Deno module cache (never invoked automatically on Disable). */
    fun clearDenoCache() {
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { installer.clearDenoCache() } }
            _state.update { current ->
                current.copy(
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.vm_deno_cache_cleared) },
                        onFailure = { result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_deno_cache_clear_failed) },
                    ),
                )
            }
        }
    }

    suspend fun discoverModels(profile: ProviderProfile, secret: String): ModelDiscoveryResult {
        val key = secret.ifBlank { vault.get(profile.keyId).orEmpty() }
        val authType = AiProviderCatalog.authTypeFor(profile.providerId)
        val result = providerApi.discoverModels(
            profile.baseUrl,
            key,
            providerProtocolForAgent(profile, _state.value.agentKind),
            authType,
            customHeaders = customHeadersFor(profile, _state.value.agentKind),
        )
        if (result is ModelDiscoveryResult.Success) {
            modelDiscoveryStore.save(profile.providerId, result.models, result.endpoint)
        }
        return result
    }

    /** Last successfully discovered model list for offline display (null when none cached). */
    fun loadCachedModels(providerId: String): com.mobileharness.code.data.CachedModels? =
        modelDiscoveryStore.load(providerId)

    suspend fun validateProvider(
        profile: ProviderProfile,
        secret: String,
        models: List<com.mobileharness.code.network.DiscoveredModel>,
    ): ConnectionValidation {
        val key = secret.ifBlank { vault.get(profile.keyId).orEmpty() }
        return providerApi.validate(
            profile.baseUrl,
            profile.model,
            key,
            providerProtocolForAgent(profile, _state.value.agentKind),
            models,
            profile.openRouterProviderOrder,
            profile.openRouterAllowFallbacks,
            authType = AiProviderCatalog.authTypeFor(profile.providerId),
            customHeaders = customHeadersFor(profile, _state.value.agentKind),
            reasoningEffort = deepSeekEffortFor(profile),
        )
    }

    /**
     * Background check at startup/after setup. Skips Claude subscriptions: their test boots Claude
     * Code (about a minute of heavy work on older phones), so it only runs when the user taps Test.
     */
    private fun autoPingApi() {
        val profile = _state.value.provider
        if (_state.value.agentKind == AgentKind.CLAUDE_CODE && profile.kind == ProviderKind.CLAUDE) return
        pingApi()
    }

    fun pingApi() {
        if (_state.value.agentKind == AgentKind.ANTIGRAVITY) {
            testAntigravityConnection()
            return
        }
        val profile = _state.value.provider
        if (_state.value.agentKind == AgentKind.CLAUDE_CODE && profile.kind == ProviderKind.CLAUDE) {
            testClaudeSubscription(profile)
            return
        }
        if (profile.baseUrl.isBlank() || profile.model.isBlank()) return
        if (_state.value.apiPingStatus == ApiPingStatus.PINGING) return
        _state.update { it.copy(apiPingStatus = ApiPingStatus.PINGING, apiPingMessage = str(R.string.vm_ping_sending)) }
        viewModelScope.launch {
            val key = vault.get(profile.keyId).orEmpty()
            val result = providerApi.validate(
                profile.baseUrl,
                profile.model,
                key,
                providerProtocolForAgent(profile, _state.value.agentKind),
                emptyList(),
                profile.openRouterProviderOrder,
                profile.openRouterAllowFallbacks,
                authType = AiProviderCatalog.authTypeFor(profile.providerId),
                reasoningEffort = deepSeekEffortFor(profile),
            )
            when (result) {
                is ConnectionValidation.Success -> _state.update {
                    it.copy(apiPingStatus = ApiPingStatus.OK, apiPingMessage = str(R.string.vm_ping_success))
                }
                is ConnectionValidation.Failure -> _state.update {
                    it.copy(apiPingStatus = ApiPingStatus.FAILED, apiPingMessage = result.message)
                }
            }
        }
    }

    /** Claude subscriptions have no HTTP endpoint to ping, so ask Claude Code itself for a one-word reply. */
    private fun testClaudeSubscription(profile: ProviderProfile) {
        if (_state.value.apiPingStatus == ApiPingStatus.PINGING) return
        _state.update { it.copy(apiPingStatus = ApiPingStatus.PINGING, apiPingMessage = str(R.string.vm_claude_hello)) }
        viewModelScope.launch {
            runCatching { claudeRuntime.hello(profile) }
                .onSuccess {
                    _state.update { it.copy(apiPingStatus = ApiPingStatus.OK, apiPingMessage = str(R.string.vm_claude_working)) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            apiPingStatus = ApiPingStatus.FAILED,
                            apiPingMessage = error.message?.replace(Regex("\\s+"), " ")?.trim()?.take(240)
                                ?: str(R.string.vm_unknown_error),
                        )
                    }
                }
        }
    }

    /** Sends a tiny hello to the agy CLI to prove it actually answers. Silent timeout inside. */
    fun testAntigravityConnection() {
        if (_state.value.agentKind != AgentKind.ANTIGRAVITY) return
        if (_state.value.apiPingStatus == ApiPingStatus.PINGING) return
        if (_state.value.antigravityAuth.status != AntigravityAuthStatus.SIGNED_IN) {
            _state.update {
                it.copy(
                    apiPingStatus = ApiPingStatus.FAILED,
                    apiPingMessage = str(R.string.vm_antigravity_needs_signin),
                )
            }
            return
        }
        _state.update { it.copy(apiPingStatus = ApiPingStatus.PINGING, apiPingMessage = str(R.string.vm_antigravity_hello)) }
        viewModelScope.launch {
            val result = runCatching { antigravityRuntime.hello() }
            result.onSuccess {
                _state.update {
                    it.copy(
                        apiPingStatus = ApiPingStatus.OK,
                        apiPingMessage = str(R.string.vm_antigravity_working),
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(apiPingStatus = ApiPingStatus.FAILED, apiPingMessage = helloFailureMessage(error.message.orEmpty()))
                }
            }
        }
    }

    private fun helloFailureMessage(raw: String): String {
        val value = raw.replace(Regex("\\s+"), " ").trim()
        return when {
            value.contains("not installed", true) -> str(R.string.vm_antigravity_cli_missing)
            value.contains("sign-in", true) || value.contains("not signed in", true) ||
                value.contains("authentication", true) -> str(R.string.vm_antigravity_reconnect)
            value.contains("did not answer", true) -> str(R.string.vm_antigravity_no_answer)
            value.isBlank() -> str(R.string.vm_antigravity_no_answer)
            else -> value.take(200)
        }
    }

    /**
     * Reopens the workspace the user last had open before the process was killed in the
     * background (Doze / low-memory reclaim). Fail-closed and silent: if the project or chat no
     * longer exists, or something is already running, nothing is restored and the user simply
     * lands on the project list. Called once, after startup reaches READY.
     */
    private fun restoreLastSession() {
        if (_state.value.activeProject != null) return
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        val projectId = preferences.lastProjectId ?: return
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        openProject(project)
        val chatId = preferences.lastChatId
        if (chatId != null && _state.value.projectChats.any { it.id == chatId } && _state.value.activeChatId != chatId) {
            switchChat(chatId)
        }
    }

    fun openProject(project: Project) {
        val current = _state.value
        if (current.activeProject?.id == project.id) {
            _state.update {
                it.copy(
                    workspaceVisible = true,
                    readOnlyProject = null,
                    readOnlyProjectChats = emptyList(),
                    readOnlyChatId = null,
                    readOnlyMessages = emptyList(),
                )
            }
            return
        }
        if (current.isRunning || current.projectTerminalRunning || current.androidBuildRunning) {
            val chats = preferences.loadProjectChats(project.id).ifEmpty {
                listOf(ProjectChat(title = str(R.string.vm_main_chat)))
            }
            val chat = chats.first()
            _state.update {
                it.copy(
                    readOnlyProject = project,
                    readOnlyProjectChats = chats,
                    readOnlyChatId = chat.id,
                    readOnlyMessages = preferences.loadMessages(project.id, chat.id),
                )
            }
            return
        }
        configureBridgeRoots(project.id, project.rootPath)
        val terminal = loadProjectTerminal(project)
        val suggestedRoot = if (project.rootPath.isBlank()) detectNestedProjectRoot(project) else null
        val chats = preferences.loadProjectChats(project.id).ifEmpty {
            listOf(ProjectChat(title = str(R.string.vm_main_chat))).also { preferences.saveProjectChats(project.id, it) }
        }
        val activeChat = chats.first()
        val saved = preferences.loadMessages(project.id, activeChat.id)
        val msgs = saved.ifEmpty { listOf(ChatMessage(fromUser = false, text = "Hi! Tell me what you want to build or change.")) }
        val androidBuild = loadAndroidBuildRecord(project.id)
        _state.update {
            it.copy(
                activeProject = project,
                workspaceVisible = true,
                readOnlyProject = null,
                readOnlyProjectChats = emptyList(),
                readOnlyChatId = null,
                readOnlyMessages = emptyList(),
                projectChats = chats,
                activeChatId = activeChat.id,
                messages = msgs,
                liveProcess = emptyList(),
                liveThinking = false,
                taskStartedAtMillis = null,
                taskFinishedAtMillis = null,
                changes = emptyList(),
                workspaceFiles = emptyList(),
                androidProjectDetected = false,
                filesLoading = true,
                projectTerminalLines = terminal.lines,
                projectTerminalLiveOutput = "",
                projectTerminalRunning = false,
                projectTerminalCwd = terminal.cwd,
                projectTerminalCommand = null,
                projectTerminalDraft = null,
                pendingTerminalCommand = null,
                suggestedProjectRoot = suggestedRoot,
                previewReady = false,
                previewUrl = null,
                pendingAttachments = emptyList(),
                androidBuildRunning = false,
                androidBuildPhase = androidBuild.phase,
                androidBuildAction = androidBuild.action,
                androidBuildStage = androidBuild.stage,
                androidBuildIssues = androidBuild.issues,
                androidBuildMessage = androidBuild.message,
                androidBuildLog = androidBuild.log,
                androidBuildStartedAtMillis = androidBuild.startedAtMillis,
                androidBuildFinishedAtMillis = androidBuild.finishedAtMillis,
                androidBuildApkPath = androidBuild.apkPath,
                androidBuildApkSizeBytes = androidBuild.apkSizeBytes,
                androidBuildRecentDurationsMillis = androidBuild.recentDurationsMillis,
            )
        }
        // Remember the open project/chat so a process killed in the background can restore the
        // same workspace on the next cold start instead of dropping back to the project list.
        preferences.lastProjectId = project.id
        preferences.lastChatId = activeChat.id
        refreshProjectFiles()
        viewModelScope.launch {
            val pending = activeRuntime().loadPendingChanges(project.id)
            if (_state.value.activeProject?.id == project.id) _state.update { it.copy(changes = pending) }
        }
    }

    fun closeProject() {
        val active = _state.value.activeProject
        persistMessages()
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update {
                it.copy(
                    workspaceVisible = false,
                    toastMessage = when {
                        it.isRunning -> str(R.string.vm_task_continues_background)
                        it.androidBuildRunning -> str(R.string.an_build_continues_background)
                        projectTerminalStopRequested -> null
                        else -> str(R.string.vm_terminal_continues_background)
                    },
                )
            }
            return
        }

        // The project is genuinely closing (not merely continuing in the background), so the
        // next cold start should land on the project list instead of reopening a closed workspace.
        preferences.lastProjectId = null
        preferences.lastChatId = null

        if (active != null) {
            val chats = preferences.loadProjectChats(active.id)
            val userMessages = chats.sumOf { preferences.loadMessages(active.id, it.id).count { m -> m.fromUser } }
            val workspaceDir = File(getApplication<Application>().filesDir, "workspaces/${active.id}")
            val userFiles = if (workspaceDir.isDirectory) {
                workspaceDir.walkTopDown().filter { file ->
                    file.isFile && !file.name.startsWith(".claude") && file.name != ".pocket-dev-stacks.json"
                }.count()
            } else 0

            if (userMessages == 0 && userFiles == 0 && !_state.value.isRunning && !_state.value.projectTerminalRunning) {
                // Unused empty project; delete immediately so it does not clutter the project list.
                _state.update { current -> current.copy(projects = current.projects.filterNot { it.id == active.id }) }
                preferences.saveProjects(_state.value.projects)
                viewModelScope.launch(Dispatchers.IO) {
                    workspaceDir.deleteRecursively()
                    terminalHistoryFile(active.id).delete()
                    preferences.deleteProjectChats(active.id)
                }
            }
        }

        // No project is active any more, so no workspace path may be treated as in-scope.
        clearPermissionScope()

        _state.update {
            it.copy(
                activeProject = null,
                workspaceVisible = false,
                projectChats = emptyList(),
                activeChatId = null,
                changes = emptyList(),
                workspaceFiles = emptyList(),
                androidProjectDetected = false,
                filesLoading = false,
                isRunning = false,
                activeSessionId = null,
                pendingApproval = null,
                projectTerminalLines = emptyList(),
                projectTerminalLiveOutput = "",
                projectTerminalRunning = false,
                projectTerminalCwd = "/workspace",
                projectTerminalCommand = null,
                projectTerminalDraft = null,
                pendingTerminalCommand = null,
                suggestedProjectRoot = null,
                previewReady = false,
                previewUrl = null,
                pendingAttachments = emptyList(),
            )
        }
    }

    fun closeReadOnlyProject() {
        _state.update {
            it.copy(
                readOnlyProject = null,
                readOnlyProjectChats = emptyList(),
                readOnlyChatId = null,
                readOnlyMessages = emptyList(),
            )
        }
    }

    fun switchReadOnlyChat(chatId: String) {
        val project = _state.value.readOnlyProject ?: return
        if (_state.value.readOnlyProjectChats.none { it.id == chatId }) return
        _state.update {
            it.copy(
                readOnlyChatId = chatId,
                readOnlyMessages = preferences.loadMessages(project.id, chatId),
            )
        }
    }

    fun activateReadOnlyProject() {
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        val project = _state.value.readOnlyProject ?: return
        closeReadOnlyProject()
        openProject(project)
    }

    fun consumeToast() = _state.update { it.copy(toastMessage = null) }

    fun createProject(name: String, signingKeyIds: List<String> = emptyList(), cloudEnabled: Boolean = false) {
        if (name.isBlank()) return
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_new_project)) }
            return
        }
        val baseSlug = projectSlug(name)
        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
        val slug = generateSequence(1) { it + 1 }
            .map { number -> if (number == 1) baseSlug else "$baseSlug-$number" }
            .first { it !in usedSlugs }
        val project = Project(
            name = name.trim(),
            description = str(R.string.vm_starter_web_project),
            language = "TypeScript",
            slug = slug,
            signingKeyIds = signingKeyIds,
        )
        configureBridgeRoots(project.id, project.rootPath)
        val guestRoot = projectGuestRoot(project)
        _state.update {
            it.copy(
                projects = listOf(project) + it.projects,
                activeProject = project,
                workspaceVisible = true,
                messages = listOf(ChatMessage(fromUser = false, text = "Hi! Tell me what you want to build or change.")),
                liveProcess = emptyList(),
                liveThinking = false,
                taskStartedAtMillis = null,
                taskFinishedAtMillis = null,
                changes = emptyList(),
                workspaceFiles = emptyList(),
                androidProjectDetected = false,
                filesLoading = true,
                projectTerminalLines = emptyList(),
                projectTerminalLiveOutput = "",
                projectTerminalRunning = false,
                projectTerminalCwd = guestRoot,
                projectTerminalCommand = null,
                projectTerminalDraft = null,
                pendingTerminalCommand = null,
                suggestedProjectRoot = null,
                previewReady = false,
                previewUrl = null,
            )
        }
        preferences.saveProjects(_state.value.projects)
        File(getApplication<Application>().filesDir, "workspaces/${project.id}").mkdirs()
        if (cloudEnabled) saveProjectCloudConfig(project.id, projectCloudConfig(project.id).copy(enabled = true, autoBackup = true))
        val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
        preferences.saveProjectChats(project.id, listOf(firstChat))
        _state.update { it.copy(projectChats = listOf(firstChat), activeChatId = firstChat.id) }
        refreshProjectFiles()
        refreshProjectStatuses()
    }

    fun createAndroidProject(name: String, template: AndroidTemplate, signingKeyIds: List<String> = emptyList(), cloudEnabled: Boolean = false) {
        if (name.isBlank()) return
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.an_stop_before_new_project)) }
            return
        }
        val cleanName = name.replace(Regex("\\s+"), " ").trim().take(60)
        val baseSlug = projectSlug(cleanName)
        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
        val slug = generateSequence(1) { it + 1 }
            .map { number -> if (number == 1) baseSlug else "$baseSlug-$number" }
            .first { it !in usedSlugs }
        val project = Project(
            name = cleanName,
            description = when (template) {
                AndroidTemplate.COMPOSE -> "Android · Jetpack Compose"
                AndroidTemplate.XML -> "Android · Kotlin + XML"
                AndroidTemplate.WEB -> "Android · Web App (HTML/CSS/JS)"
            },
            language = "Kotlin",
            slug = slug,
            type = ProjectType.ANDROID,
            androidTemplate = template,
            signingKeyIds = signingKeyIds,
        )
        val workspace = File(getApplication<Application>().filesDir, "workspaces/${project.id}")
        runCatching { AndroidProjectTemplateGenerator.generate(workspace, cleanName, template, resolveGradleMemoryProfile()) }
            .onFailure { error ->
                _state.update { it.copy(toastMessage = str(R.string.an_could_not_create_android_project)) }
                return
            }
        val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
        preferences.saveProjectChats(project.id, listOf(firstChat))
        _state.update { it.copy(projects = listOf(project) + it.projects) }
        preferences.saveProjects(_state.value.projects)
        if (cloudEnabled) saveProjectCloudConfig(project.id, projectCloudConfig(project.id).copy(enabled = true, autoBackup = true))
        openProject(project)
        if (!installer.isStackInstalled(DevStack.ANDROID)) {
            _state.update { it.copy(toastMessage = str(R.string.an_android_project_created_install_tools)) }
        }
        refreshProjectStatuses()
    }

    /** Creates a new signing key and immediately binds it to a newly created project. */
    fun createProjectWithNewKey(
        name: String,
        template: AndroidTemplate?,
        keyDisplayName: String,
        alias: String,
        password: String,
        cloudEnabled: Boolean,
    ) {
        if (name.isBlank()) return
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            val spec = KeystoreTools.KeyGenSpec(
                alias = alias.trim().ifBlank { "signing" },
                password = password.toCharArray(),
                keyAlgorithm = "RSA",
                keySize = 4096,
                validityDays = 10950,
                commonName = name.trim().take(60).ifBlank { "Mobile Harness Code" },
                organization = "",
                countryCode = "",
            )
            val result = runCatching { signingKeys.createGenerated(spec, keyDisplayName.trim()) }
            withContext(Dispatchers.Main) {
                result.onSuccess { record ->
                    refreshSigningKeys()
                    if (template != null) {
                        createAndroidProject(name, template, listOf(record.id), cloudEnabled)
                    } else {
                        createProject(name, listOf(record.id), cloudEnabled)
                    }
                }.onFailure { error ->
                    _state.update { it.copy(toastMessage = signingErrorText(error)) }
                }
            }
        }
    }

    fun createQuickProject() {
        if (_state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_new_project)) }
            return
        }
        val identity = generateQuickChatIdentity(_state.value.projects.mapTo(mutableSetOf()) { it.slug })
        val project = Project(
            name = identity.displayName,
            description = "Quick project workspace",
            language = str(R.string.vm_language_general),
            slug = identity.slug,
            kind = ProjectKind.QUICK_PROJECT,
        )
        val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
        File(getApplication<Application>().filesDir, "workspaces/${project.id}").mkdirs()
        preferences.saveProjectChats(project.id, listOf(firstChat))
        _state.update { it.copy(projects = listOf(project) + it.projects) }
        preferences.saveProjects(_state.value.projects)
        openProject(project)
        refreshProjectStatuses()
    }

    fun importZipProject(uri: Uri) {
        if (_state.value.projectImporting || _state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { it.copy(projectImporting = true, projectImportMessage = str(R.string.vm_reading_archive)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { extractImportedProject(uri) } }
            result.onSuccess { imported ->
                val project = imported.project
                val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
                preferences.saveProjectChats(project.id, listOf(firstChat))
                _state.update { current ->
                    current.copy(
                        projects = listOf(project) + current.projects,
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.vm_project_imported, project.name),
                    )
                }
                preferences.saveProjects(_state.value.projects)
                openProject(project)
                _state.update { it.copy(pendingAttachments = listOf(imported.sourceAttachment)) }
                refreshProjectStatuses()
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.vm_import_failed, error.message?.take(180) ?: str(R.string.vm_invalid_zip)),
                    )
                }
            }
        }
    }

    fun importWebAppZip(uri: Uri) {
        if (_state.value.projectImporting || _state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { it.copy(projectImporting = true, projectImportMessage = str(R.string.webapp_importing)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { buildWebAppFromZip(uri) } }
            result.onSuccess { project ->
                val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
                preferences.saveProjectChats(project.id, listOf(firstChat))
                _state.update { current ->
                    current.copy(
                        projects = listOf(project) + current.projects,
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.webapp_imported, project.name),
                    )
                }
                preferences.saveProjects(_state.value.projects)
                openProject(project)
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.webapp_import_failed, error.message?.take(180) ?: str(R.string.vm_invalid_zip)),
                    )
                }
            }
        }
    }

    private fun buildWebAppFromZip(uri: Uri): Project {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        var archiveName = "Web App.zip"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { index ->
                    archiveName = cursor.getString(index) ?: archiveName
                }
            }
        }
        val projectId = UUID.randomUUID().toString()
        val staging = File(app.cacheDir, "web-import/$projectId")
        staging.mkdirs()
        val destination = File(app.filesDir, "workspaces/$projectId")
        try {
            safeExtractZip(uri, staging)
            val scan = WebAppZipScanner.scan(staging)
            require(scan.isReady) { scanNotReadyMessage(scan) }
            return finishWebAppProject(scan, archiveName, projectId, destination)
        } catch (error: Throwable) {
            if (destination.exists()) destination.deleteRecursively()
            throw error
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Turns a downloaded/selected library template into a WEB project through the same pipeline as ZIP import. */
    fun createProjectFromTemplate(template: WebTemplate) {
        if (_state.value.projectImporting || _state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        if (!template.isReady) {
            _state.update {
                it.copy(
                    toastMessage = when {
                        template.backendRequired -> str(R.string.template_needs_backend)
                        template.buildRequired -> str(R.string.template_needs_build)
                        else -> str(R.string.template_not_ready)
                    },
                )
            }
            return
        }
        _state.update { it.copy(projectImporting = true, projectImportMessage = str(R.string.template_importing, template.name)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { buildWebAppFromTemplate(template) } }
            result.onSuccess { project ->
                val firstChat = ProjectChat(title = str(R.string.vm_new_chat))
                preferences.saveProjectChats(project.id, listOf(firstChat))
                _state.update { current ->
                    current.copy(
                        projects = listOf(project) + current.projects,
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.template_created, project.name),
                    )
                }
                preferences.saveProjects(_state.value.projects)
                // A remote import may have populated the persistent cache; refresh its reported size.
                refreshTemplateCacheSize()
                openProject(project)
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        projectImporting = false,
                        projectImportMessage = null,
                        toastMessage = str(R.string.template_import_failed, error.message?.take(180) ?: str(R.string.vm_invalid_zip)),
                    )
                }
            }
        }
    }

    private fun buildWebAppFromTemplate(template: WebTemplate): Project {
        val app = getApplication<Application>()
        val projectId = UUID.randomUUID().toString()
        val destination = File(app.filesDir, "workspaces/$projectId")
        // Remote templates materialize into the persistent cache (reused on later imports);
        // bundled templates use a short-lived staging directory the caller deletes afterward.
        val materialized = templateStore.materialize(template)
        try {
            val scan = WebAppZipScanner.scan(materialized.dir)
            require(scan.isReady) { scanNotReadyMessage(scan) }
            return finishWebAppProject(scan, template.name, projectId, destination)
        } catch (error: Throwable) {
            if (destination.exists()) destination.deleteRecursively()
            throw error
        } finally {
            if (materialized.temporary) materialized.dir.deleteRecursively()
        }
    }

    private fun scanNotReadyMessage(scan: WebAppScanResult): String = when (scan.kind) {
        WebAppKind.NPM_REQUIRED -> str(R.string.webapp_needs_build)
        WebAppKind.BACKEND_REQUIRED -> str(R.string.webapp_backend)
        else -> str(R.string.webapp_no_entry)
    }

    /** Shared tail: turns a scanned asset tree into a generated WEB project and returns its record. */
    private fun finishWebAppProject(
        scan: WebAppScanResult,
        fallbackName: String,
        projectId: String,
        destination: File,
    ): Project {
        val manifest = scan.manifest
        val appName = manifest?.name?.takeIf { it.isNotBlank() }
            ?: fallbackName.removeSuffix(".zip").take(60).ifBlank { "Web App" }
        val cleanName = appName.replace(Regex("\\s+"), " ").trim().take(60)
        val baseSlug = projectSlug(cleanName)
        val usedSlugs = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
        val slug = generateSequence(1) { it + 1 }
            .map { number -> if (number == 1) baseSlug else "$baseSlug-$number" }
            .first { it !in usedSlugs }
        val project = Project(
            name = cleanName,
            description = manifest?.description?.take(160)?.takeIf { it.isNotBlank() }
                ?: "Android · Web App (HTML/CSS/JS)",
            language = "HTML/CSS/JS",
            slug = slug,
            type = ProjectType.ANDROID,
            androidTemplate = AndroidTemplate.WEB,
        )
        AndroidProjectTemplateGenerator.generate(
            destination = destination,
            appName = cleanName,
            template = AndroidTemplate.WEB,
            gradleMemoryProfile = resolveGradleMemoryProfile(),
            web = WebAppProjectConfig(
                sourceDir = scan.assetRoot,
                entryPoint = scan.entryPoint,
                manifest = manifest,
            ),
        )
        return project
    }

    /** Extracts a ZIP into [destination] using the same path-traversal/size/entry guards as the coding-project import. */
    private fun safeExtractZip(uri: Uri, destination: File) {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        val destinationPath = destination.canonicalFile.toPath()
        val availableLimit = (destination.usableSpace * 8L / 10L).coerceAtMost(MAX_IMPORTED_PROJECT_BYTES)
        var extractedBytes = 0L
        var entries = 0
        val source = resolver.openInputStream(uri) ?: error(str(R.string.vm_zip_open_failed))
        source.buffered().use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= MAX_IMPORTED_ZIP_ENTRIES) { str(R.string.vm_zip_too_many_files) }
                    val entryName = entry.name.replace('\\', '/').trimStart('/')
                    require(entryName.isNotBlank() && '\u0000' !in entryName) { str(R.string.vm_zip_invalid_path) }
                    if (entryName.startsWith("__MACOSX/") || entryName.endsWith("/.DS_Store") || entryName == ".DS_Store") {
                        zip.closeEntry()
                        continue
                    }
                    val target = File(destination, entryName).canonicalFile
                    require(target.toPath().startsWith(destinationPath)) { str(R.string.vm_zip_unsafe_path) }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        target.outputStream().buffered().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                extractedBytes += count
                                require(extractedBytes <= availableLimit) { str(R.string.vm_zip_too_large) }
                                output.write(buffer, 0, count)
                            }
                        }
                        if (entry.time > 0) target.setLastModified(entry.time)
                    }
                    zip.closeEntry()
                }
            }
        }
        require(entries > 0 && destination.walkTopDown().any { it.isFile }) { str(R.string.vm_zip_no_files) }
    }

    private fun extractImportedProject(uri: Uri): ImportedZipProject {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        var archiveName = "Imported project.zip"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { index ->
                    archiveName = cursor.getString(index) ?: archiveName
                }
            }
        }
        val identity = generateQuickChatIdentity(_state.value.projects.mapTo(mutableSetOf()) { it.slug })
        val projectId = UUID.randomUUID().toString()
        val destination = File(app.filesDir, "workspaces/$projectId")
        destination.mkdirs()
        val destinationPath = destination.canonicalFile.toPath()
        val availableLimit = (destination.usableSpace * 8L / 10L).coerceAtMost(MAX_IMPORTED_PROJECT_BYTES)
        var extractedBytes = 0L
        var entries = 0
        try {
            val source = resolver.openInputStream(uri) ?: error(str(R.string.vm_zip_open_failed))
            source.buffered().use { input ->
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        entries++
                        require(entries <= MAX_IMPORTED_ZIP_ENTRIES) { str(R.string.vm_zip_too_many_files) }
                        val entryName = entry.name.replace('\\', '/').trimStart('/')
                        require(entryName.isNotBlank() && '\u0000' !in entryName) { str(R.string.vm_zip_invalid_path) }
                        if (entryName.startsWith("__MACOSX/") || entryName.endsWith("/.DS_Store") || entryName == ".DS_Store") {
                            zip.closeEntry()
                            continue
                        }
                        val target = File(destination, entryName).canonicalFile
                        require(target.toPath().startsWith(destinationPath)) { str(R.string.vm_zip_unsafe_path) }
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            target.outputStream().buffered().use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    extractedBytes += count
                                    require(extractedBytes <= availableLimit) { str(R.string.vm_zip_too_large) }
                                    output.write(buffer, 0, count)
                                }
                            }
                            if (entry.time > 0) target.setLastModified(entry.time)
                        }
                        zip.closeEntry()
                    }
                }
            }
            require(entries > 0 && destination.walkTopDown().any { it.isFile }) { str(R.string.vm_zip_no_files) }
            val preliminary = Project(
                id = projectId,
                name = identity.displayName,
                description = "Imported project workspace",
                language = str(R.string.vm_language_general),
                slug = identity.slug,
                kind = ProjectKind.QUICK_PROJECT,
            )
            val nestedRoot = detectNestedProjectRoot(preliminary)
            val projectRoot = nestedRoot?.let { File(destination, it) } ?: destination
            val metadata = detectImportedProjectMetadata(projectRoot)
            val safeArchiveName = sanitizeAttachmentName(archiveName).let { name ->
                if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"
            }
            val archiveFolder = File(projectRoot, ".pocketdev/imports").apply { mkdirs() }
            val archivedSource = File(archiveFolder, safeArchiveName)
            var sourceBytes = 0L
            resolver.openInputStream(uri)?.buffered()?.use { input ->
                archivedSource.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        sourceBytes += count
                        require(extractedBytes + sourceBytes <= availableLimit) { str(R.string.vm_import_too_large) }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error(str(R.string.vm_zip_preserve_failed))
            val project = preliminary.copy(
                description = metadata.first,
                language = metadata.second,
                rootPath = nestedRoot.orEmpty(),
            )
            return ImportedZipProject(
                project = project,
                sourceAttachment = ChatAttachment(
                    displayName = archiveName.take(120),
                    relativePath = archivedSource.relativeTo(projectRoot).invariantSeparatorsPath,
                    mimeType = "application/zip",
                    sizeBytes = sourceBytes,
                ),
            )
        } catch (error: Throwable) {
            destination.deleteRecursively()
            throw error
        }
    }

    private fun detectImportedProjectMetadata(root: File): Pair<String, String> {
        val names = root.walkTopDown().maxDepth(3).filter(File::isFile).map { it.name.lowercase() }.toSet()
        return when {
            names.any { it == "settings.gradle.kts" || it == "build.gradle.kts" } -> "Imported Gradle project" to "Kotlin"
            names.any { it == "settings.gradle" || it == "build.gradle" } -> "Imported Gradle project" to "Java"
            "package.json" in names && names.any { it == "tsconfig.json" || it.endsWith(".ts") || it.endsWith(".tsx") } -> "Imported web project" to "TypeScript"
            "package.json" in names -> "Imported web project" to "JavaScript"
            names.any { it == "pyproject.toml" || it == "requirements.txt" || it.endsWith(".py") } -> "Imported Python project" to "Python"
            names.any { it == "cargo.toml" || it.endsWith(".rs") } -> "Imported Rust project" to "Rust"
            names.any { it == "go.mod" || it.endsWith(".go") } -> "Imported Go project" to "Go"
            else -> "Imported ZIP project" to str(R.string.vm_language_general)
        }
    }

    fun clonePublicGitRepository(url: String) {
        cloneGitRepository(url = url, repositoryName = null, branch = null, useGitHubCli = false)
    }

    fun cloneGitHubRepository(repository: GitHubRepository) {
        if (_state.value.githubAuthStatus != GitHubAuthStatus.CONNECTED) {
            _state.update { it.copy(githubAuthStatus = GitHubAuthStatus.DISCONNECTED, githubMessage = str(R.string.vm_github_connect_again)) }
            return
        }
        cloneGitRepository(repository.cloneUrl, repository.fullName, repository.defaultBranch, useGitHubCli = true)
    }

    private fun cloneGitRepository(
        url: String,
        repositoryName: String?,
        branch: String?,
        useGitHubCli: Boolean,
        providerLabel: String? = null,
        authHeader: String? = null,
    ) {
        if (_state.value.gitCloneRunning || _state.value.projectImporting || _state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        val normalized = runCatching { validateGitUrl(url) }.getOrElse { error ->
            _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_invalid_git_url)) }
            return
        }
        _state.update { it.copy(gitCloneRunning = true, gitCloneMessage = str(R.string.vm_connecting_git)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val identity = generateQuickChatIdentity(_state.value.projects.mapTo(mutableSetOf()) { it.slug })
                    val projectId = UUID.randomUUID().toString()
                    val workspace = File(getApplication<Application>().filesDir, "workspaces/$projectId").apply { mkdirs() }
                    val output = File(getApplication<Application>().cacheDir, "git-clone-${System.nanoTime()}.log")
                    try {
                        val environment = mutableMapOf(
                            "GIT_TERMINAL_PROMPT" to "0",
                            "GIT_LFS_SKIP_SMUDGE" to "1",
                            "GH_PROMPT_DISABLED" to "1",
                            "GH_NO_UPDATE_NOTIFIER" to "1",
                        )
                        if (authHeader != null) {
                            // Authenticated git-over-HTTPS: the header travels via git config env vars,
                            // so the token never appears on the process command line.
                            environment.putAll(GitAuthEnvironment.forExtraHeader(authHeader))
                        }
                        val installed = installer.installedRuntime()
                        val command = if (useGitHubCli && repositoryName != null) {
                            buildList {
                                addAll(listOf(RuntimeInstaller.GITHUB_CLI_GUEST_PATH, "repo", "clone", repositoryName, ".", "--", "--progress", "--single-branch"))
                                branch?.takeIf(String::isNotBlank)?.let { addAll(listOf("--branch", it)) }
                            }
                        } else {
                            buildList {
                                addAll(listOf("git", "clone", "--progress", "--single-branch"))
                                branch?.takeIf(String::isNotBlank)?.let { addAll(listOf("--branch", it)) }
                                add(normalized)
                                add(".")
                            }
                        }
                        _state.update { it.copy(gitCloneMessage = str(R.string.vm_cloning_named, repositoryName ?: normalized.substringAfterLast('/').removeSuffix(".git"))) }
                        val process = installer.process(
                            installed.proot,
                            installed.rootfs,
                            workspace,
                            environment,
                            command,
                            guestWorkspacePath = "/workspace/${identity.slug}",
                            outputFile = output,
                        )
                        val exit = process.waitFor()
                        val details = output.readTailText(MAX_PROCESS_OUTPUT_BYTES).trim()
                        check(exit == 0) { details.takeLast(600).ifBlank { str(R.string.vm_git_clone_failed_exit, exit) } }
                        val metadata = detectImportedProjectMetadata(workspace)
                        Project(
                            id = projectId,
                            name = identity.displayName,
                            description = providerLabel ?: repositoryName?.let { "GitHub · $it" } ?: "Imported Git repository",
                            language = metadata.second,
                            slug = identity.slug,
                            kind = ProjectKind.QUICK_PROJECT,
                            gitRemoteUrl = normalized,
                        )
                    } catch (error: Throwable) {
                        workspace.deleteRecursively()
                        throw error
                    } finally {
                        output.delete()
                    }
                }
            }
            result.onSuccess { project ->
                val chat = ProjectChat(title = str(R.string.vm_new_chat))
                preferences.saveProjectChats(project.id, listOf(chat))
                _state.update { current -> current.copy(projects = listOf(project) + current.projects) }
                preferences.saveProjects(_state.value.projects)
                openProject(project)
                _state.update { it.copy(gitCloneRunning = false, gitCloneMessage = null, toastMessage = str(R.string.vm_repository_cloned)) }
                refreshProjectStatuses()
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        gitCloneRunning = false,
                        gitCloneMessage = null,
                        toastMessage = str(R.string.vm_clone_failed, error.message?.lineSequence()?.lastOrNull()?.take(180) ?: str(R.string.vm_unknown_error)),
                    )
                }
            }
        }
    }

    private fun validateGitUrl(value: String): String {
        val clean = value.trim()
        val uri = URI(clean)
        require(uri.scheme.equals("https", ignoreCase = true)) { str(R.string.vm_git_https_only) }
        require(uri.userInfo == null && uri.fragment == null && uri.host?.isNotBlank() == true) { str(R.string.vm_git_no_credentials) }
        require(uri.host != "localhost" && uri.host != "127.0.0.1" && uri.host != "::1") { str(R.string.vm_git_local_unsupported) }
        require(uri.path.count { it == '/' } >= 2) { str(R.string.vm_git_url_not_repo) }
        return uri.toASCIIString()
    }

    fun startGitHubLogin() {
        if (_state.value.githubAuthStatus == GitHubAuthStatus.STARTING || _state.value.githubAuthStatus == GitHubAuthStatus.AWAITING_USER) return
        _state.update { it.copy(githubAuthStatus = GitHubAuthStatus.STARTING, githubMessage = str(R.string.vm_github_preparing_signin)) }
        startGitHubForegroundOperation()
        githubAuthJob = viewModelScope.launch {
            try {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    installer.ensureGitHubCliInstalled { progress ->
                        _state.update { it.copy(githubMessage = progress.message) }
                    }
                    val runtime = installer.installedRuntime()
                    val outputFile = File(getApplication<Application>().cacheDir, "github-auth-${System.nanoTime()}.log")
                    val workspace = File(getApplication<Application>().filesDir, "workspaces/github-auth").apply { mkdirs() }
                    val process = installer.process(
                        runtime.proot,
                        runtime.rootfs,
                        workspace,
                        githubCliEnvironment(),
                        listOf(
                            RuntimeInstaller.GITHUB_CLI_GUEST_PATH,
                            "auth", "login",
                            "--hostname", "github.com",
                            "--git-protocol", "https",
                            "--web",
                            "--insecure-storage",
                        ),
                        guestWorkspacePath = "/workspace/github-auth",
                        outputFile = outputFile,
                    )
                    githubAuthProcess = process
                    var offset = 0L
                    val captured = StringBuilder()
                    var browserOpened = false
                    try {
                        while (process.isAlive || outputFile.length() > offset) {
                            if (outputFile.length() > offset) {
                                val count = (outputFile.length() - offset).coerceAtMost(16L * 1024).toInt()
                                val bytes = ByteArray(count)
                                RandomAccessFile(outputFile, "r").use { file -> file.seek(offset); file.readFully(bytes) }
                                offset += count
                                captured.append(bytes.toString(Charsets.UTF_8))
                                val clean = sanitizeTerminalOutput(captured.toString()).takeLast(20_000)
                                val code = GITHUB_DEVICE_CODE.find(clean)?.value
                                if (code != null && !browserOpened) {
                                    browserOpened = true
                                    _state.update {
                                        it.copy(
                                            githubAuthStatus = GitHubAuthStatus.AWAITING_USER,
                                            githubUserCode = code,
                                            githubVerificationUri = GITHUB_DEVICE_URL,
                                            githubMessage = str(R.string.vm_github_enter_code),
                                            toastMessage = str(R.string.vm_github_code_copied, code),
                                        )
                                    }
                                    // The browser covers the dialog, so put the code on the clipboard
                                    // and give the user a moment to see it before GitHub asks for it.
                                    copyToClipboard("GitHub code", code)
                                    delay(1_500)
                                    openExternalUrl(GITHUB_DEVICE_URL)
                                }
                            } else {
                                delay(100)
                            }
                        }
                        val exit = process.waitFor()
                        check(exit == 0) {
                            sanitizeTerminalOutput(captured.toString()).lineSequence().lastOrNull { it.isNotBlank() }
                                ?: str(R.string.vm_github_signin_failed_exit, exit)
                        }
                    } finally {
                        githubAuthProcess = null
                        outputFile.delete()
                    }
                    githubAccountLogin() ?: error(str(R.string.vm_github_account_unknown))
                }
            }
            result.onSuccess { login ->
                preferences.githubLogin = login
                _state.update {
                    it.copy(
                        githubAuthStatus = GitHubAuthStatus.CONNECTED,
                        githubLogin = login,
                        githubUserCode = null,
                        githubVerificationUri = null,
                        githubMessage = str(R.string.vm_github_connected_as, login),
                    )
                }
                refreshGitHubRepositories()
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        githubAuthStatus = GitHubAuthStatus.ERROR,
                        githubUserCode = null,
                        githubVerificationUri = null,
                        githubMessage = error.message?.take(240) ?: str(R.string.vm_github_signin_failed),
                    )
                }
            }
            } finally {
                stopGitHubForegroundOperation()
                githubAuthJob = null
            }
        }
    }

    fun generateNewGitHubCode() {
        githubAuthProcess?.destroy()
        githubAuthJob?.cancel()
        githubAuthProcess = null
        githubAuthJob = null
        stopGitHubForegroundOperation()
        _state.update {
            it.copy(
                githubAuthStatus = GitHubAuthStatus.DISCONNECTED,
                githubUserCode = null,
                githubVerificationUri = null,
                githubMessage = str(R.string.vm_github_new_code),
            )
        }
        startGitHubLogin()
    }

    fun refreshGitHubRepositories() {
        if (_state.value.githubAuthStatus != GitHubAuthStatus.CONNECTED) return
        if (_state.value.githubRepositoriesLoading) return
        _state.update { it.copy(githubRepositoriesLoading = true, githubMessage = str(R.string.vm_loading_repositories)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { githubRepositoriesFromCli() } }
            result.onSuccess { repositories ->
                _state.update {
                    it.copy(
                        githubRepositories = repositories,
                        githubRepositoriesLoading = false,
                        githubMessage = plural(R.plurals.vm_repositories_available, repositories.size, repositories.size),
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        githubRepositoriesLoading = false,
                        githubMessage = error.message ?: str(R.string.vm_github_repos_failed),
                    )
                }
            }
        }
    }

    fun disconnectGitHub() {
        if (_state.value.githubAuthStatus == GitHubAuthStatus.STARTING) return
        val login = _state.value.githubLogin
        _state.update { it.copy(githubAuthStatus = GitHubAuthStatus.STARTING, githubMessage = str(R.string.vm_github_signing_out)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val command = buildList {
                        addAll(listOf("auth", "logout", "--hostname", "github.com"))
                        login?.takeIf(String::isNotBlank)?.let { addAll(listOf("--user", it)) }
                    }
                    val output = runGitHubCli(command)
                    check(output.first == 0) { output.second.lineSequence().lastOrNull { it.isNotBlank() } ?: str(R.string.vm_github_logout_failed) }
                }
            }
            result.onSuccess {
                preferences.githubLogin = ""
                _state.update {
                    it.copy(
                        githubAuthStatus = GitHubAuthStatus.DISCONNECTED,
                        githubLogin = null,
                        githubUserCode = null,
                        githubVerificationUri = null,
                        githubRepositories = emptyList(),
                        githubMessage = str(R.string.vm_signed_out),
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(githubAuthStatus = GitHubAuthStatus.ERROR, githubMessage = error.message ?: str(R.string.vm_sign_out_failed)) }
            }
        }
    }

    // --- Self-host Git providers (Gitea / OneDev / future own server) ----------------------

    fun connectGitProvider(id: GitProviderId, host: String, token: String) {
        val current = _state.value.gitProviders[id] ?: return
        if (current.authStatus == GitProviderAuthStatus.CONNECTING) return
        val normalizedHost = normalizeGitHost(host)
        if (normalizedHost.isBlank() || token.isBlank()) {
            _state.update {
                it.copy(gitProviders = it.gitProviders + (id to current.copy(authStatus = GitProviderAuthStatus.ERROR, message = str(R.string.gp_host_token_required))))
            }
            return
        }
        _state.update {
            it.copy(gitProviders = it.gitProviders + (id to current.copy(authStatus = GitProviderAuthStatus.CONNECTING, host = normalizedHost, message = str(R.string.gp_connecting))))
        }
        viewModelScope.launch {
            val adapter = gitProviderManager.adapterFor(id)
            val config = GitProviderConfig(host = normalizedHost, login = "")
            val result = withContext(Dispatchers.IO) { runCatching { adapter.account(config, token) } }
            result.onSuccess { account ->
                vault.put(id.stableId, token)
                preferences.saveGitProviderConfig(id, GitProviderConfig(host = normalizedHost, login = account.login))
                _state.update {
                    it.copy(gitProviders = it.gitProviders + (id to it.gitProviders.getValue(id).copy(
                        authStatus = GitProviderAuthStatus.CONNECTED,
                        host = normalizedHost,
                        login = account.login,
                        message = str(R.string.gp_connected_as, account.login),
                    )))
                }
                refreshGitProviderRepositories(id)
            }.onFailure { error ->
                _state.update {
                    it.copy(gitProviders = it.gitProviders + (id to it.gitProviders.getValue(id).copy(
                        authStatus = GitProviderAuthStatus.ERROR,
                        host = normalizedHost,
                        message = error.message ?: str(R.string.gp_connect_failed),
                    )))
                }
            }
        }
    }

    fun refreshGitProviderRepositories(id: GitProviderId) {
        val state = _state.value.gitProviders[id] ?: return
        val token = vault.get(id.stableId)
        if (token == null) {
            _state.update {
                it.copy(gitProviders = it.gitProviders + (id to state.copy(authStatus = GitProviderAuthStatus.DISCONNECTED, message = str(R.string.gp_token_missing))))
            }
            return
        }
        if (state.loading) return
        _state.update {
            it.copy(gitProviders = it.gitProviders + (id to state.copy(loading = true, message = str(R.string.gp_loading_repos))))
        }
        viewModelScope.launch {
            val adapter = gitProviderManager.adapterFor(id)
            val config = preferences.loadGitProviderConfig(id)
            val result = withContext(Dispatchers.IO) { runCatching { adapter.repositories(config, token) } }
            result.onSuccess { repositories ->
                _state.update {
                    it.copy(gitProviders = it.gitProviders + (id to it.gitProviders.getValue(id).copy(
                        loading = false,
                        repositories = repositories,
                        authStatus = GitProviderAuthStatus.CONNECTED,
                        message = plural(R.plurals.vm_repositories_available, repositories.size, repositories.size),
                    )))
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(gitProviders = it.gitProviders + (id to it.gitProviders.getValue(id).copy(
                        loading = false,
                        message = error.message ?: str(R.string.gp_repos_failed),
                    )))
                }
            }
        }
    }

    fun createGitProviderRepository(id: GitProviderId, name: String, isPrivate: Boolean, description: String) {
        val clean = name.replace(Regex("\\s+"), "-").trim().take(100)
        if (clean.isBlank()) return
        val state = _state.value.gitProviders[id] ?: return
        val token = vault.get(id.stableId) ?: return
        viewModelScope.launch {
            val adapter = gitProviderManager.adapterFor(id)
            val config = preferences.loadGitProviderConfig(id)
            val result = withContext(Dispatchers.IO) { runCatching { adapter.createRepository(config, token, clean, isPrivate, description) } }
            result.onSuccess { repository ->
                _state.update { current ->
                    val existing = current.gitProviders.getValue(id)
                    current.copy(
                        gitProviders = current.gitProviders + (id to existing.copy(
                            repositories = listOf(repository) + existing.repositories.filterNot { it.fullName == repository.fullName },
                        )),
                        toastMessage = str(R.string.gp_repo_created),
                    )
                }
            }.onFailure { error ->
                _state.update { current ->
                    current.copy(
                        gitProviders = current.gitProviders + (id to current.gitProviders.getValue(id).copy(message = error.message ?: str(R.string.gp_create_failed))),
                        toastMessage = error.message ?: str(R.string.gp_create_failed),
                    )
                }
            }
        }
    }

    fun cloneGitProviderRepository(id: GitProviderId, repository: GitProviderRepo) {
        val adapter = gitProviderManager.adapterFor(id)
        val config = preferences.loadGitProviderConfig(id)
        val token = vault.get(id.stableId)
        val authHeader = token?.let { adapter.gitAuthorizationHeader(config, it) }
        cloneGitRepository(
            url = repository.cloneUrl,
            repositoryName = repository.fullName,
            branch = repository.defaultBranch,
            useGitHubCli = false,
            providerLabel = "${adapter.displayName} · ${repository.fullName}",
            authHeader = authHeader,
        )
    }

    fun disconnectGitProvider(id: GitProviderId) {
        vault.remove(id.stableId)
        val config = preferences.loadGitProviderConfig(id)
        preferences.saveGitProviderConfig(id, GitProviderConfig(host = config.host, login = ""))
        _state.update {
            it.copy(gitProviders = it.gitProviders + (id to it.gitProviders.getValue(id).copy(
                authStatus = GitProviderAuthStatus.DISCONNECTED,
                login = null,
                repositories = emptyList(),
                message = str(R.string.gp_signed_out),
            )))
        }
    }

    private fun normalizeGitHost(host: String): String {
        var value = host.trim().trimEnd('/')
        if (value.isBlank()) return ""
        if (!value.startsWith("http://") && !value.startsWith("https://")) value = "https://$value"
        return value
    }

    private suspend fun refreshGitHubConnection() = withContext(Dispatchers.IO) {
        if (!installer.isGitHubCliInstalled()) return@withContext
        val login = runCatching { githubAccountLogin() }.getOrNull()
        if (login.isNullOrBlank()) {
            preferences.githubLogin = ""
            _state.update { it.copy(githubAuthStatus = GitHubAuthStatus.DISCONNECTED, githubLogin = null) }
        } else {
            preferences.githubLogin = login
            _state.update {
                it.copy(
                    githubAuthStatus = GitHubAuthStatus.CONNECTED,
                    githubLogin = login,
                    githubMessage = str(R.string.vm_github_connected_as, login),
                )
            }
        }
    }

    private fun githubCliEnvironment(): Map<String, String> = mapOf(
        "GH_PROMPT_DISABLED" to "1",
        "GH_NO_UPDATE_NOTIFIER" to "1",
        // Android PRoot has no Secret Service. This keeps the official gh-owned
        // credential in PocketDev's private Linux home instead of exporting it.
        "BROWSER" to "/bin/false",
    )

    private fun runGitHubCli(arguments: List<String>): Pair<Int, String> {
        check(installer.isGitHubCliInstalled()) { str(R.string.vm_github_cli_missing) }
        val runtime = installer.installedRuntime()
        val outputFile = File(getApplication<Application>().cacheDir, "github-cli-${System.nanoTime()}.log")
        val workspace = File(getApplication<Application>().filesDir, "workspaces/github-auth").apply { mkdirs() }
        return try {
            val process = installer.process(
                runtime.proot,
                runtime.rootfs,
                workspace,
                githubCliEnvironment(),
                listOf(RuntimeInstaller.GITHUB_CLI_GUEST_PATH) + arguments,
                guestWorkspacePath = "/workspace/github-auth",
                outputFile = outputFile,
            )
            val exit = process.waitFor()
            exit to sanitizeTerminalOutput(outputFile.readTailText(MAX_PROCESS_OUTPUT_BYTES)).trim()
        } finally {
            outputFile.delete()
        }
    }

    private fun githubAccountLogin(): String? {
        val (exit, output) = runGitHubCli(listOf("api", "user", "--jq", ".login"))
        return output.lineSequence().lastOrNull { it.isNotBlank() }?.trim().takeIf { exit == 0 && !it.isNullOrBlank() }
    }

    private fun githubRepositoriesFromCli(): List<GitHubRepository> {
        val endpoint = "user/repos?visibility=all&affiliation=owner,collaborator,organization_member&sort=updated&per_page=100"
        val (exit, output) = runGitHubCli(listOf("api", "--paginate", "--slurp", endpoint))
        check(exit == 0) { output.lineSequence().lastOrNull { it.isNotBlank() } ?: str(R.string.vm_github_repos_failed) }
        return GitHubRepositoryParser.parseSlurped(output)
    }

    private fun copyToClipboard(label: String, text: String) {
        runCatching {
            val clipboard = getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        }
    }

    private fun openExternalUrl(url: String) {
        runCatching {
            getApplication<Application>().startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            _state.update { state -> state.copy(toastMessage = str(R.string.vm_browser_open_failed_url)) }
        }
    }

    private fun startGitHubForegroundOperation() {
        ContextCompat.startForegroundService(
            getApplication(),
            Intent(getApplication(), com.mobileharness.code.runtime.RuntimeExecutionService::class.java)
                .setAction(com.mobileharness.code.runtime.RuntimeExecutionService.ACTION_START)
                .putExtra(com.mobileharness.code.runtime.RuntimeExecutionService.EXTRA_PROJECT_NAME, str(R.string.vm_notif_github_signin))
                .putExtra(com.mobileharness.code.runtime.RuntimeExecutionService.EXTRA_TITLE, str(R.string.vm_notif_connecting_github))
                .putExtra(com.mobileharness.code.runtime.RuntimeExecutionService.EXTRA_CAN_STOP, false),
        )
    }

    private fun stopGitHubForegroundOperation() {
        runCatching {
            getApplication<Application>().startService(
                Intent(getApplication(), com.mobileharness.code.runtime.RuntimeExecutionService::class.java)
                    .setAction(com.mobileharness.code.runtime.RuntimeExecutionService.ACTION_CANCELLED),
            )
        }.onFailure {
            getApplication<Application>().stopService(
                Intent(getApplication(), com.mobileharness.code.runtime.RuntimeExecutionService::class.java),
            )
        }
    }

    fun renameProject(projectId: String, newName: String) {
        val clean = newName.replace(Regex("\\s+"), " ").trim().take(60)
        if (clean.isBlank()) return
        _state.update { current ->
            val projects = current.projects.map { project ->
                if (project.id == projectId) project.copy(name = clean) else project
            }
            val active = current.activeProject?.let { project ->
                if (project.id == projectId) project.copy(name = clean) else project
            }
            current.copy(projects = projects, activeProject = active)
        }
        preferences.saveProjects(_state.value.projects)
    }

    fun deleteProject(projectId: String) {
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        if (_state.value.activeProject?.id == projectId || _state.value.isRunning || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { current -> current.copy(projects = current.projects.filterNot { it.id == projectId }) }
        preferences.saveProjects(_state.value.projects)
        preferences.projectCloudBackupsJson = ProjectCloudBackupStore.remove(preferences.projectCloudBackupsJson, projectId)
        folderMetadataCache.keys.removeAll { it.startsWith("$projectId:") }
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            File(filesDir, "workspaces/${project.id}").deleteRecursively()
            terminalHistoryFile(project.id).delete()
            androidBuildRecordFile(project.id).delete()
            preferences.deleteProjectChats(project.id)
        }
        refreshProjectStatuses()
    }

    private fun detectNestedProjectRoot(project: Project): String? {
        val base = File(getApplication<Application>().filesDir, "workspaces/${project.id}")
        if (!base.isDirectory) return null
        val visible = base.listFiles().orEmpty().filterNot { file ->
            file.name == ".claude" || file.name == ".claude.json"
        }
        val onlyDirectory = visible.singleOrNull()?.takeIf(File::isDirectory) ?: return null
        val containsProjectFiles = onlyDirectory.walkTopDown()
            .maxDepth(2)
            .any { it.isFile && it.name !in setOf(".DS_Store", ".claude.json") }
        return onlyDirectory.name.takeIf { containsProjectFiles && !it.contains("..") }
    }

    fun useSuggestedProjectRoot() {
        val current = _state.value
        val project = current.activeProject ?: return
        val root = current.suggestedProjectRoot ?: return
        if (current.isRunning || current.projectTerminalRunning) return
        val updated = project.copy(rootPath = root)
        configureBridgeRoots(updated.id, updated.rootPath)
        val projects = current.projects.map { if (it.id == updated.id) updated else it }
        val guestRoot = projectGuestRoot(updated)
        preferences.saveProjects(projects)
        saveProjectTerminal(updated.id, guestRoot, current.projectTerminalLines)
        _state.update {
            it.copy(
                projects = projects,
                activeProject = updated,
                suggestedProjectRoot = null,
                projectTerminalCwd = guestRoot,
                changes = emptyList(),
                toastMessage = str(R.string.vm_project_root_set, root),
            )
        }
        refreshProjectFiles()
    }

    fun exportActiveProject(uri: Uri, selection: ExportSelection) {
        val current = _state.value
        val project = current.activeProject ?: return
        if (current.isRunning || current.projectTerminalRunning || current.androidBuildRunning ||
            current.projectExportRunning || current.openedFile?.saving == true
        ) {
            _state.update { it.copy(toastMessage = str(R.string.export_busy)) }
            return
        }
        _state.update { it.copy(projectExportRunning = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val root = projectWorkspaceRoot(project)
                    val rootPath = root.canonicalFile.toPath()
                    val output = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: error(str(R.string.vm_export_location_failed))
                    output.buffered().use { stream ->
                        ZipOutputStream(stream).use { zip ->
                            zip.putNextEntry(ZipEntry("${project.slug}/"))
                            zip.closeEntry()
                            root.walkTopDown()
                                .onEnter { directory ->
                                    if (directory == root) {
                                        true
                                    } else {
                                        val relative = directory.relativeTo(root).invariantSeparatorsPath
                                        selection.canContainIncluded(relative) &&
                                            !isClaudeRuntimeMetadata(relative) &&
                                            !Files.isSymbolicLink(directory.toPath()) &&
                                            runCatching { directory.canonicalFile.toPath().startsWith(rootPath) }.getOrDefault(false)
                                    }
                                }
                                .drop(1)
                                .filter { file ->
                                    !Files.isSymbolicLink(file.toPath()) &&
                                        runCatching { file.canonicalFile.toPath().startsWith(rootPath) }.getOrDefault(false) &&
                                        !isClaudeRuntimeMetadata(file.relativeTo(root).invariantSeparatorsPath) &&
                                        if (file.isDirectory) {
                                            selection.canContainIncluded(file.relativeTo(root).invariantSeparatorsPath)
                                        } else {
                                            selection.includes(file.relativeTo(root).invariantSeparatorsPath)
                                        }
                                }
                                .forEach { file ->
                                    val relative = file.relativeTo(root).invariantSeparatorsPath
                                    val entryName = "${project.slug}/$relative" + if (file.isDirectory) "/" else ""
                                    zip.putNextEntry(ZipEntry(entryName).apply { time = file.lastModified() })
                                    if (file.isFile) file.inputStream().buffered().use { it.copyTo(zip) }
                                    zip.closeEntry()
                                }
                        }
                    }
                }
            }
            _state.update {
                it.copy(
                    projectExportRunning = false,
                    projectExportSucceededAtMillis = result.getOrNull()?.let { System.currentTimeMillis() },
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.export_success, "${project.slug}.zip") },
                        onFailure = { error -> str(R.string.export_failed, error.message ?: str(R.string.unknown_error)) },
                    ),
                )
            }
        }
    }

    fun createChat() {
        val project = _state.value.activeProject ?: return
        if (_state.value.isRunning) return
        persistMessages()
        val chat = ProjectChat(title = str(R.string.vm_new_chat))
        val chats = listOf(chat) + _state.value.projectChats
        preferences.saveProjectChats(project.id, chats)
        preferences.lastChatId = chat.id
        _state.update {
            it.copy(
                projectChats = chats,
                activeChatId = chat.id,
                messages = listOf(ChatMessage(fromUser = false, text = "Hi! Tell me what you want to build or change.")),
                liveProcess = emptyList(),
                liveThinking = false,
                taskStartedAtMillis = null,
                taskFinishedAtMillis = null,
                pendingApproval = null,
                pendingAttachments = emptyList(),
            )
        }
    }

    fun switchChat(chatId: String) {
        val current = _state.value
        val project = current.activeProject ?: return
        if (current.isRunning || current.activeChatId == chatId) return
        val chat = current.projectChats.firstOrNull { it.id == chatId } ?: return
        persistMessages()
        preferences.lastChatId = chat.id
        val saved = preferences.loadMessages(project.id, chat.id)
        _state.update {
            it.copy(
                activeChatId = chat.id,
                messages = saved.ifEmpty { listOf(ChatMessage(fromUser = false, text = "Hi! Tell me what you want to build or change.")) },
                liveProcess = emptyList(),
                liveThinking = false,
                taskStartedAtMillis = null,
                taskFinishedAtMillis = null,
                pendingApproval = null,
                pendingAttachments = emptyList(),
            )
        }
    }

    fun refreshProjectFiles() {
        val project = _state.value.activeProject ?: return
        _state.update { it.copy(filesLoading = true) }
        viewModelScope.launch {
            val (entries, suggestedRoot, androidProjectDetected) = withContext(Dispatchers.IO) {
                Triple(
                    readWorkspaceDirectory(project, ""),
                    if (project.rootPath.isBlank()) detectNestedProjectRoot(project) else null,
                    findAndroidProjectRoot(projectWorkspaceRoot(project)) != null,
                )
            }
            if (_state.value.activeProject?.id == project.id) {
                _state.update {
                    it.copy(
                        workspaceFiles = entries,
                        filesLoading = false,
                        suggestedProjectRoot = suggestedRoot,
                        androidProjectDetected = androidProjectDetected,
                    )
                }
                loadMissingFolderCounts(project, entries)
            }
        }
    }

    fun loadProjectDirectory(relativePath: String) {
        val project = _state.value.activeProject ?: return
        val existingEntries = _state.value.workspaceFiles
        viewModelScope.launch {
            val (children, updatedEntries) = withContext(Dispatchers.IO) {
                val loadedChildren = readWorkspaceDirectory(project, relativePath)
                val prefix = relativePath.trim('/').let { if (it.isBlank()) "" else "$it/" }
                val retained = existingEntries.filterNot { entry ->
                    entry.path.startsWith(prefix) && entry.path.removePrefix(prefix).let { !it.contains('/') }
                }
                val sorted = sortWorkspaceEntries((retained + loadedChildren).distinctBy { it.path }).map { entry ->
                    if (entry.path == relativePath) entry.copy(childCount = loadedChildren.size) else entry
                }
                loadedChildren to sorted
            }
            if (_state.value.activeProject?.id != project.id) return@launch
            _state.update { current -> current.copy(workspaceFiles = updatedEntries) }
            updateFolderMetadata(project, relativePath, children.size)
            loadMissingFolderCounts(project, children)
        }
    }

    fun openFile(entry: WorkspaceEntry) {
        if (entry.isDirectory) return
        val project = _state.value.activeProject ?: return
        _state.update { it.copy(openedFile = OpenedFileState(path = entry.path)) }
        loadOpenedFile(project, entry.path)
    }

    private fun loadOpenedFile(project: Project, path: String, targetLine: Int? = null, targetColumn: Int? = null) {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val file = safeWorkspaceFile(project, path)
                    ?: return@withContext OpenedFileState(path = path, loading = false, readOnlyReason = FileReadOnlyReason.UNSAFE)
                runCatching {
                    val tooLarge = file.length() > MAX_EDITABLE_FILE_BYTES
                    val bytes = if (tooLarge) file.readHeadBytes(MAX_EDITABLE_FILE_BYTES.toInt()) else file.readBytes()
                    if (bytes.any { it == 0.toByte() }) {
                        OpenedFileState(path = path, loading = false, readOnlyReason = FileReadOnlyReason.BINARY)
                    } else {
                        val decoder = Charsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                        val decoded = runCatching { decoder.decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()
                        if (decoded == null) {
                            OpenedFileState(path = path, loading = false, readOnlyReason = FileReadOnlyReason.INVALID_UTF8)
                        } else {
                            val content = if (tooLarge) decoded + "\n\n…" else decoded
                            OpenedFileState(
                                path = path,
                                content = content,
                                draft = content,
                                loading = false,
                                readOnlyReason = FileReadOnlyReason.TOO_LARGE.takeIf { tooLarge },
                                originalFingerprint = if (tooLarge) null else fingerprint(file),
                                lineEnding = if (decoded.contains("\r\n")) "\r\n" else "\n",
                                hadTrailingNewline = decoded.endsWith("\n") || decoded.endsWith("\r"),
                            )
                        }
                    }
                }.getOrElse {
                    OpenedFileState(path = path, loading = false, readOnlyReason = FileReadOnlyReason.READ_ERROR)
                }
            }
            if (_state.value.openedFile?.path == path) {
                _state.update { it.copy(openedFile = loaded.copy(targetLine = targetLine, targetColumn = targetColumn)) }
            }
        }
    }

    fun closeFile() {
        _state.update { it.copy(openedFile = null) }
    }

    fun beginFileEdit() {
        val current = _state.value
        val opened = current.openedFile ?: return
        if (opened.loading || opened.readOnlyReason != null || opened.content == null ||
            current.isRunning || current.projectTerminalRunning || current.androidBuildRunning
        ) return
        _state.update { it.copy(openedFile = opened.copy(editing = true, draft = opened.content, dirty = false, conflict = false)) }
    }

    fun updateFileDraft(value: String) {
        val opened = _state.value.openedFile ?: return
        if (!opened.editing || opened.saving) return
        _state.update { it.copy(openedFile = opened.copy(draft = value, dirty = value != opened.content, conflict = false)) }
    }

    fun cancelFileEdit() {
        val opened = _state.value.openedFile ?: return
        _state.update { it.copy(openedFile = opened.copy(editing = false, draft = opened.content.orEmpty(), dirty = false, conflict = false)) }
    }

    fun reloadOpenedFile() {
        val project = _state.value.activeProject ?: return
        val path = _state.value.openedFile?.path ?: return
        _state.update { it.copy(openedFile = OpenedFileState(path = path)) }
        loadOpenedFile(project, path)
    }

    fun dismissFileConflict() {
        val opened = _state.value.openedFile ?: return
        _state.update { it.copy(openedFile = opened.copy(conflict = false, saving = false)) }
    }

    fun saveOpenedFile() {
        val current = _state.value
        val project = current.activeProject ?: return
        val opened = current.openedFile ?: return
        if (!opened.editing || opened.saving || !opened.dirty || current.isRunning ||
            current.projectTerminalRunning || current.androidBuildRunning
        ) return
        _state.update { it.copy(openedFile = opened.copy(saving = true, conflict = false)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = safeWorkspaceFile(project, opened.path) ?: error("unsafe_path")
                    if (opened.originalFingerprint == null || fingerprint(file) != opened.originalFingerprint) {
                        return@runCatching false
                    }
                    var normalized = opened.draft.replace("\r\n", "\n").replace('\r', '\n')
                    normalized = normalized.trimEnd('\n') + if (opened.hadTrailingNewline) "\n" else ""
                    if (opened.lineEnding == "\r\n") normalized = normalized.replace("\n", "\r\n")
                    val temporary = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
                    try {
                        temporary.writeText(normalized, Charsets.UTF_8)
                        if (file.canExecute()) temporary.setExecutable(true, false)
                        runCatching {
                            Files.move(
                                temporary.toPath(), file.toPath(),
                                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                            )
                        }.getOrElse {
                            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        }
                    } finally {
                        temporary.delete()
                    }
                    true
                }
            }
            when {
                result.getOrNull() == false -> _state.update {
                    it.copy(openedFile = it.openedFile?.copy(saving = false, conflict = true))
                }
                result.isSuccess -> {
                    _state.update { it.copy(toastMessage = str(R.string.file_saved)) }
                    invalidateFolderMetadata(project.id, listOf(opened.path))
                    refreshProjectFiles()
                    loadOpenedFile(project, opened.path)
                }
                else -> _state.update {
                    it.copy(
                        openedFile = it.openedFile?.copy(saving = false),
                        toastMessage = str(R.string.file_save_failed),
                    )
                }
            }
        }
    }


    private fun readWorkspaceDirectory(project: Project, relativePath: String): List<WorkspaceEntry> {
        val root = projectWorkspaceRoot(project)
        if (!root.isDirectory) return emptyList()
        val rootPath = root.canonicalFile.toPath()
        val directory = if (relativePath.isBlank()) root else File(root, relativePath)
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath()) ||
            !runCatching { directory.canonicalFile.toPath().startsWith(rootPath) }.getOrDefault(false)
        ) return emptyList()
        fun isVisibleSafeEntry(file: File): Boolean {
            val relative = file.relativeTo(root).invariantSeparatorsPath
            return !isClaudeRuntimeMetadata(relative) &&
                !Files.isSymbolicLink(file.toPath()) &&
                runCatching { file.canonicalFile.toPath().startsWith(rootPath) }.getOrDefault(false)
        }
        return directory.listFiles().orEmpty()
            .asSequence()
            .filter(::isVisibleSafeEntry)
            .map { file ->
                val relative = file.relativeTo(root).invariantSeparatorsPath
                WorkspaceEntry(
                    path = relative,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    depth = relative.count { it == '/' },
                    sizeBytes = if (file.isFile) file.length() else 0,
                    childCount = if (file.isDirectory) {
                        folderMetadataCache[folderMetadataKey(project.id, relative)]
                            ?.takeIf { it.modifiedAtMillis == file.lastModified() }
                            ?.childCount
                    } else {
                        null
                    },
                )
            }
            .sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            .toList()
    }

    private fun loadMissingFolderCounts(project: Project, entries: List<WorkspaceEntry>) {
        entries.asSequence()
            .filter { it.isDirectory && it.childCount == null && !isDeferredMetadataPath(it.path) }
            .forEach { entry ->
                val key = folderMetadataKey(project.id, entry.path)
                if (!folderCountsInFlight.add(key)) return@forEach
                viewModelScope.launch {
                    val metadata = withContext(Dispatchers.IO) {
                        val directory = safeWorkspaceDirectory(project, entry.path)
                        directory?.let {
                            FolderMetadata(
                                modifiedAtMillis = it.lastModified(),
                                childCount = countVisibleChildren(project, it),
                            )
                        }
                    }
                    folderCountsInFlight.remove(key)
                    if (metadata == null || _state.value.activeProject?.id != project.id) return@launch
                    folderMetadataCache[key] = metadata
                    _state.update { current ->
                        current.copy(
                            workspaceFiles = current.workspaceFiles.map { item ->
                                if (item.path == entry.path) item.copy(childCount = metadata.childCount) else item
                            },
                        )
                    }
                }
            }
    }

    private fun updateFolderMetadata(project: Project, relativePath: String, count: Int) {
        val directory = safeWorkspaceDirectory(project, relativePath) ?: return
        folderMetadataCache[folderMetadataKey(project.id, relativePath)] = FolderMetadata(
            modifiedAtMillis = directory.lastModified(),
            childCount = count,
        )
    }

    private fun countVisibleChildren(project: Project, directory: File): Int {
        val root = projectWorkspaceRoot(project).canonicalFile.toPath()
        return directory.listFiles().orEmpty().count { file ->
            val relative = runCatching { file.relativeTo(projectWorkspaceRoot(project)).invariantSeparatorsPath }
                .getOrNull() ?: return@count false
            !isClaudeRuntimeMetadata(relative) &&
                !Files.isSymbolicLink(file.toPath()) &&
                runCatching { file.canonicalFile.toPath().startsWith(root) }.getOrDefault(false)
        }
    }

    private fun safeWorkspaceDirectory(project: Project, relativePath: String): File? {
        val root = projectWorkspaceRoot(project).canonicalFile
        if (relativePath.isBlank()) return root.takeIf(File::isDirectory)
        return safeWorkspacePath(project, relativePath)?.takeIf(File::isDirectory)
    }

    private fun folderMetadataKey(projectId: String, path: String): String = "$projectId:${path.trim('/')}"

    private fun invalidateFolderMetadata(projectId: String, paths: List<String>) {
        paths.forEach { changedPath ->
            val normalized = changedPath.trim('/')
            val parent = normalized.substringBeforeLast('/', "")
            folderMetadataCache.remove(folderMetadataKey(projectId, parent))
            folderMetadataCache.remove(folderMetadataKey(projectId, normalized))
        }
    }

    private fun isDeferredMetadataPath(path: String): Boolean {
        val segments = path.split('/')
        return segments.any { it in DEFERRED_FOLDER_METADATA_NAMES }
    }

    private fun sortWorkspaceEntries(entries: List<WorkspaceEntry>): List<WorkspaceEntry> {
        val childrenByParent = entries.groupBy { entry -> entry.path.substringBeforeLast('/', "") }
        val siblingOrder = compareByDescending<WorkspaceEntry> { it.isDirectory }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            .thenBy { it.name }
        return buildList(entries.size) {
            fun appendChildren(parentPath: String) {
                childrenByParent[parentPath].orEmpty().sortedWith(siblingOrder).forEach { entry ->
                    add(entry)
                    appendChildren(entry.path)
                }
            }
            appendChildren("")
        }
    }

    private fun isClaudeRuntimeMetadata(relativePath: String): Boolean {
        return relativePath == ".claude" ||
            relativePath == ".claude.json" ||
            relativePath.startsWith(".claude/")
    }

    private fun safeWorkspaceFile(project: Project, relativePath: String): File? {
        if (relativePath.isBlank() || isClaudeRuntimeMetadata(relativePath)) return null
        val root = projectWorkspaceRoot(project).canonicalFile
        var cursor = root
        for (segment in relativePath.replace('\\', '/').split('/')) {
            if (segment.isBlank() || segment == "." || segment == "..") return null
            cursor = File(cursor, segment)
            if (Files.isSymbolicLink(cursor.toPath())) return null
        }
        val canonical = runCatching { cursor.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.toPath().startsWith(root.toPath()) && it.isFile }
    }

    private fun fingerprint(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---- Manual file management (Files tab) ----

    /** Resolves a workspace path (file or folder) inside the project root, rejecting symlinks and traversal. */
    private fun safeWorkspacePath(project: Project, relativePath: String): File? {
        val root = projectWorkspaceRoot(project).canonicalFile
        val clean = relativePath.replace('\\', '/').trim('/')
        if (clean.isBlank()) return root
        if (isClaudeRuntimeMetadata(clean)) return null
        var cursor = root
        for (segment in clean.split('/')) {
            if (segment.isBlank() || segment == "." || segment == "..") return null
            cursor = File(cursor, segment)
            if (Files.isSymbolicLink(cursor.toPath())) return null
        }
        val canonical = runCatching { cursor.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.toPath().startsWith(root.toPath()) }
    }

    private fun isValidEntryName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && name.length <= 255 &&
            name.none { it == '/' || it == '\\' || it == '\u0000' } &&
            !isClaudeRuntimeMetadata(name)

    private fun fileOpsBlocked(): Boolean {
        val current = _state.value
        val busy = current.isRunning || current.projectTerminalRunning || current.androidBuildRunning ||
            current.projectExportRunning
        if (busy) _state.update { it.copy(toastMessage = str(R.string.fm_busy)) }
        return busy
    }

    private fun parentPathOf(path: String): String = path.trim('/').substringBeforeLast('/', "")

    private fun childPath(parent: String, name: String): String =
        parent.trim('/').let { if (it.isBlank()) name else "$it/$name" }

    /** Reloads one folder after a change; drops stale entries under a removed path first. */
    private fun reloadWorkspaceFolder(project: Project, parent: String, removedPath: String? = null) {
        invalidateFolderMetadata(project.id, listOfNotNull(parent, removedPath))
        if (removedPath != null) {
            _state.update { current ->
                current.copy(
                    workspaceFiles = current.workspaceFiles.filterNot {
                        it.path == removedPath || it.path.startsWith("$removedPath/")
                    },
                )
            }
        }
        loadProjectDirectory(parent)
        if (parent.isNotBlank()) {
            val grandParent = parentPathOf(parent)
            invalidateFolderMetadata(project.id, listOf(grandParent))
            loadProjectDirectory(grandParent)
        }
    }

    private fun runFileOperation(
        project: Project,
        reloadParent: String,
        removedPath: String? = null,
        operation: () -> String,
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(operation) }
            if (_state.value.activeProject?.id != project.id) return@launch
            result
                .onSuccess { message -> _state.update { it.copy(toastMessage = message) } }
                .onFailure { error ->
                    _state.update {
                        it.copy(toastMessage = str(R.string.fm_failed, error.message ?: str(R.string.vm_unknown_error)))
                    }
                }
            reloadWorkspaceFolder(project, reloadParent, removedPath.takeIf { result.isSuccess })
        }
    }

    fun createWorkspaceEntry(parentPath: String, name: String, isDirectory: Boolean) {
        val project = _state.value.activeProject ?: return
        val trimmed = name.trim()
        if (!isValidEntryName(trimmed)) {
            _state.update { it.copy(toastMessage = str(R.string.fm_invalid_name)) }
            return
        }
        if (fileOpsBlocked()) return
        runFileOperation(project, parentPath) {
            val parent = safeWorkspacePath(project, parentPath)?.takeIf(File::isDirectory)
                ?: error(str(R.string.fm_protected))
            val target = File(parent, trimmed)
            check(!target.exists()) { str(R.string.fm_exists, trimmed) }
            val created = if (isDirectory) target.mkdir() else target.createNewFile()
            check(created) { str(R.string.fm_protected) }
            str(R.string.fm_created, trimmed)
        }
    }

    fun renameWorkspaceEntry(path: String, newName: String) {
        val project = _state.value.activeProject ?: return
        val trimmed = newName.trim()
        if (!isValidEntryName(trimmed)) {
            _state.update { it.copy(toastMessage = str(R.string.fm_invalid_name)) }
            return
        }
        if (trimmed == path.substringAfterLast('/')) return
        if (fileOpsBlocked()) return
        val parentPath = parentPathOf(path)
        runFileOperation(project, parentPath, removedPath = path) {
            val source = safeWorkspacePath(project, path)?.takeIf { it.exists() && path.isNotBlank() }
                ?: error(str(R.string.fm_protected))
            val target = File(source.parentFile, trimmed)
            // Allow case-only renames on case-insensitive storage.
            check(!target.exists() || target.canonicalPath.equals(source.canonicalPath, ignoreCase = true)) {
                str(R.string.fm_exists, trimmed)
            }
            Files.move(source.toPath(), target.toPath())
            str(R.string.fm_renamed, trimmed)
        }
    }

    fun deleteWorkspaceEntry(path: String) {
        val project = _state.value.activeProject ?: return
        if (path.isBlank() || fileOpsBlocked()) return
        val name = path.substringAfterLast('/')
        runFileOperation(project, parentPathOf(path), removedPath = path) {
            val target = safeWorkspacePath(project, path)?.takeIf(File::exists) ?: error(str(R.string.fm_protected))
            check(target != projectWorkspaceRoot(project).canonicalFile) { str(R.string.fm_protected) }
            // deleteRecursively does not follow symlinks out of the folder; it deletes the link itself.
            check(target.deleteRecursively()) { str(R.string.fm_protected) }
            str(R.string.fm_deleted, name)
        }
    }

    fun uploadToWorkspace(parentPath: String, uris: List<Uri>) {
        val project = _state.value.activeProject ?: return
        if (uris.isEmpty() || fileOpsBlocked()) return
        val resolver = getApplication<Application>().contentResolver
        runFileOperation(project, parentPath) {
            val parent = safeWorkspacePath(project, parentPath)?.takeIf(File::isDirectory)
                ?: error(str(R.string.fm_protected))
            var uploaded = 0
            uris.forEach { uri ->
                var displayName = "upload"
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                            ?.let { displayName = cursor.getString(it) ?: displayName }
                    }
                }
                val safeName = sanitizeAttachmentName(displayName)
                val stem = safeName.substringBeforeLast('.', safeName)
                val extension = safeName.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
                var destination = File(parent, safeName)
                var suffix = 2
                while (destination.exists()) destination = File(parent, "$stem-${suffix++}$extension")
                var copied = 0L
                // Uploads stream straight to disk, so the only real limit is free storage.
                val uploadLimit = (parent.usableSpace * 8L / 10L).coerceAtMost(MAX_UPLOAD_BYTES)
                val uploadLimitText = android.text.format.Formatter.formatShortFileSize(getApplication(), uploadLimit)
                try {
                    resolver.openInputStream(uri)?.buffered()?.use { input ->
                        destination.outputStream().buffered().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                check(copied <= uploadLimit) { str(R.string.fm_too_large, displayName, uploadLimitText) }
                                output.write(buffer, 0, count)
                            }
                        }
                    } ?: error(str(R.string.vm_read_named_failed, displayName))
                } catch (error: Throwable) {
                    destination.delete()
                    throw error
                }
                uploaded++
            }
            AppStrings.context(getApplication()).resources.getQuantityString(R.plurals.fm_uploaded, uploaded, uploaded)
        }
    }

    fun shareWorkspaceFile(path: String) {
        val project = _state.value.activeProject ?: return
        runCatching {
            val file = safeWorkspaceFile(project, path) ?: error(str(R.string.fm_protected))
            val app = getApplication<Application>()
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            val mimeType = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase())
                ?: "application/octet-stream"
            app.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }, str(R.string.fm_share_title, file.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { error ->
            _state.update { it.copy(toastMessage = str(R.string.fm_failed, error.message ?: str(R.string.vm_unknown_error))) }
        }
    }

    fun saveWorkspaceFileCopy(path: String, destination: Uri) {
        val project = _state.value.activeProject ?: return
        val resolver = getApplication<Application>().contentResolver
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = safeWorkspaceFile(project, path) ?: error(str(R.string.fm_protected))
                    resolver.openOutputStream(destination, "wt")?.use { output ->
                        file.inputStream().buffered().use { it.copyTo(output) }
                    } ?: error(str(R.string.fm_protected))
                    file.name
                }
            }
            _state.update {
                it.copy(
                    toastMessage = result.fold(
                        onSuccess = { name -> str(R.string.fm_saved_copy, name) },
                        onFailure = { error -> str(R.string.fm_failed, error.message ?: str(R.string.vm_unknown_error)) },
                    ),
                )
            }
        }
    }

    fun addChatAttachments(uris: List<Uri>) {
        val current = _state.value
        val project = current.activeProject ?: return
        val chatId = current.activeChatId ?: return
        if (uris.isEmpty()) return
        val remaining = (MAX_ATTACHMENTS_PER_MESSAGE - current.pendingAttachments.size).coerceAtLeast(0)
        if (remaining == 0) {
            _state.update { it.copy(toastMessage = str(R.string.vm_max_attachments, MAX_ATTACHMENTS_PER_MESSAGE)) }
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val added = mutableListOf<ChatAttachment>()
                val errors = mutableListOf<String>()
                uris.take(remaining).forEach { uri ->
                    runCatching { copyChatAttachment(project, chatId, uri) }
                        .onSuccess(added::add)
                        .onFailure { errors += (it.message ?: str(R.string.vm_attach_failed)) }
                }
                added to errors
            }
            val (added, errors) = result
            _state.update { state ->
                state.copy(
                    pendingAttachments = state.pendingAttachments + added,
                    toastMessage = errors.firstOrNull() ?: if (uris.size > remaining) plural(R.plurals.vm_more_files_can_be_added, remaining, remaining) else null,
                )
            }
            if (added.isNotEmpty()) refreshProjectFiles()
        }
    }

    fun removePendingAttachment(attachmentId: String) {
        val current = _state.value
        val project = current.activeProject ?: return
        val attachment = current.pendingAttachments.firstOrNull { it.id == attachmentId } ?: return
        _state.update { it.copy(pendingAttachments = it.pendingAttachments.filterNot { item -> item.id == attachmentId }) }
        viewModelScope.launch(Dispatchers.IO) {
            val root = projectWorkspaceRoot(project)
            val file = File(root, attachment.relativePath).canonicalFile
            if (file.toPath().startsWith(root.canonicalFile.toPath())) file.delete()
        }
    }

    fun openChatAttachment(attachment: ChatAttachment) {
        val project = _state.value.activeProject ?: return
        runCatching {
            val root = projectWorkspaceRoot(project).canonicalFile
            val file = File(root, attachment.relativePath).canonicalFile
            require(file.isFile && file.toPath().startsWith(root.toPath())) { str(R.string.vm_attachment_unavailable) }
            val app = getApplication<Application>()
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, attachment.mimeType.ifBlank { "application/octet-stream" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        }.onFailure { error ->
            _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_no_app_for_attachment)) }
        }
    }

    private fun copyChatAttachment(project: Project, chatId: String, uri: Uri): ChatAttachment {
        val resolver = getApplication<Application>().contentResolver
        var displayName = "attachment"
        var declaredSize = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { displayName = cursor.getString(it) ?: displayName }
                cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { declaredSize = cursor.getLong(it) }
            }
        }
        val mimeType = resolver.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
        val extension = displayName.substringAfterLast('.', "").lowercase()
        val supportedTextExtensions = setOf(
            "txt", "md", "markdown", "json", "jsonl", "csv", "tsv", "xml", "yaml", "yml", "log",
            "kt", "kts", "java", "py", "js", "mjs", "cjs", "ts", "tsx", "jsx", "html", "htm",
            "css", "scss", "sass", "less", "c", "cc", "cpp", "h", "hpp", "sh", "bash", "zsh",
            "gradle", "properties", "toml", "ini", "conf", "sql",
        )
        val supported = mimeType.startsWith("image/") ||
            mimeType.startsWith("text/") || mimeType == "application/json" || mimeType == "application/xml" ||
            mimeType.endsWith("+json") || mimeType.endsWith("+xml") || extension in supportedTextExtensions
        require(supported) { str(R.string.vm_attachment_unsupported_type) }
        require(declaredSize <= MAX_ATTACHMENT_BYTES || declaredSize < 0) { str(R.string.vm_attachment_too_large, displayName) }
        val safeName = sanitizeAttachmentName(displayName)
        val root = projectWorkspaceRoot(project).canonicalFile
        val folder = File(root, "attachments/$chatId").apply { mkdirs() }.canonicalFile
        require(folder.toPath().startsWith(root.toPath())) { str(R.string.vm_unsafe_attachment_folder) }
        val stem = safeName.substringBeforeLast('.', safeName)
        val safeExtension = safeName.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
        var destination = File(folder, safeName)
        var suffix = 2
        while (destination.exists()) destination = File(folder, "$stem-${suffix++}$safeExtension")
        var copied = 0L
        try {
            resolver.openInputStream(uri)?.buffered()?.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        require(copied <= MAX_ATTACHMENT_BYTES) { str(R.string.vm_attachment_too_large, displayName) }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error(str(R.string.vm_read_named_failed, displayName))
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
        return ChatAttachment(
            displayName = displayName.take(120),
            relativePath = destination.relativeTo(root).invariantSeparatorsPath,
            mimeType = mimeType,
            sizeBytes = copied,
        )
    }

    private fun sanitizeAttachmentName(name: String): String {
        val clean = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().trim('.').take(100)
        return clean.ifBlank { "attachment-${UUID.randomUUID().toString().take(8)}" }
    }

    fun sendPrompt(prompt: String) {
        val project = state.value.activeProject ?: return
        if (_state.value.agentKind == AgentKind.ANTIGRAVITY &&
            _state.value.antigravityAuth.status != AntigravityAuthStatus.SIGNED_IN) {
            _state.update { it.copy(toastMessage = str(R.string.vm_antigravity_signin_before_task)) }
            return
        }
        if (_state.value.agentKind == AgentKind.DEEPSEEK_HARNESS && _state.value.provider.kind == ProviderKind.CLAUDE) {
            _state.update { it.copy(toastMessage = str(R.string.vm_dsh_claude_unsupported)) }
            return
        }
        val attachments = state.value.pendingAttachments
        if (prompt.isBlank() && attachments.isEmpty()) return
        if (state.value.isRunning || state.value.androidBuildRunning) {
            queueFollowUp(project, prompt, attachments)
            return
        }
        if (state.value.projectTerminalRunning) {
            _state.update { it.copy(toastMessage = str(R.string.an_wait_terminal_then_send)) }
            return
        }
        startPrompt(project, prompt, attachments)
    }

    private fun queueFollowUp(project: Project, prompt: String, attachments: List<ChatAttachment>) {
        val requestText = prompt.trim().ifBlank { "Please review the attached files." }
        pendingFollowUps.addLast(QueuedFollowUp(projectId = project.id, prompt = requestText, attachments = attachments))
        _state.update {
            it.copy(
                pendingAttachments = emptyList(),
                queuedFollowUps = pendingFollowUps.toList(),
                toastMessage = str(R.string.an_follow_up_queued),
            )
        }
    }

    fun steerQueuedFollowUp(id: String) {
        if (steeringToFollowUp) return
        val selected = pendingFollowUps.firstOrNull { it.id == id } ?: return
        pendingFollowUps.remove(selected)
        pendingFollowUps.addFirst(selected)
        _state.update {
            it.copy(
                queuedFollowUps = pendingFollowUps.toList(),
                toastMessage = str(R.string.an_steering_to_follow_up),
            )
        }
        when {
            _state.value.isRunning -> {
                steeringToFollowUp = true
                viewModelScope.launch { activeRuntime().stopActiveSession() }
            }
            _state.value.androidBuildRunning -> {
                steeringToFollowUp = true
                cancelAndroidBuild()
            }
            else -> startNextFollowUp()
        }
    }

    fun removeQueuedFollowUp(id: String) {
        val selected = pendingFollowUps.firstOrNull { it.id == id } ?: return
        pendingFollowUps.remove(selected)
        _state.update { it.copy(queuedFollowUps = pendingFollowUps.toList()) }
    }

    private fun startPrompt(project: Project, prompt: String, attachments: List<ChatAttachment>) {
        // requestText is sent to the agent, so it stays English; the chat title is user-facing.
        val requestText = prompt.trim().ifBlank { "Please review the attached files." }
        updateActiveChatTitle(prompt.trim().ifBlank { str(R.string.md_chat_title_attachments) })
        _state.update {
            val startedAt = System.currentTimeMillis()
            it.copy(
                messages = it.messages + ChatMessage(fromUser = true, text = prompt.trim(), attachments = attachments),
                pendingAttachments = emptyList(),
                isRunning = true,
                activity = listOf(ActivityItem(str(R.string.vm_understanding_request), str(R.string.vm_preparing_safe_plan), false)) + it.activity,
                liveProcess = listOf(ActivityItem("Think", requestPlanningSummary(requestText, it.agentKind), false)),
                liveThinking = true,
                activeThinkingBlockId = null,
                taskStartedAtMillis = startedAt,
                taskFinishedAtMillis = null,
                workSegmentStartedAtMillis = startedAt,
                currentTaskRequest = requestText,
                recovery = null,
                pendingRetryRequest = null,
            )
        }
        touchProject(project.id)
        persistMessages()
        val history = state.value.messages // includes all messages up to now
        val runtimePrompt = if (attachments.isEmpty()) requestText else buildString {
            appendLine(requestText)
            appendLine()
            appendLine("<attached_files>")
            attachments.forEach { attachment ->
                appendLine("- ${attachment.displayName}: ${projectGuestRoot(project)}/${attachment.relativePath} (${attachment.mimeType})")
            }
            appendLine("These files were explicitly attached by the user. Inspect them only as needed for the request.")
            appendLine("</attached_files>")
        }
        failedApiKeyIds.clear()
        transportRetryAttempts = 0
        cancelTransportRetry()
        activeRuntimeRequest = RuntimeRetryRequest(
            runtime = activeRuntime(),
            project = project,
            prompt = runtimePrompt,
            history = history,
            provider = state.value.provider,
            rotation = resolveRotationPlan(state.value.agentKind, state.value.provider),
        )
        viewModelScope.launch {
            activeRuntimeRequest?.let { request ->
                request.runtime.startSession(
                    request.project.id,
                    request.project.slug,
                    request.project.kind,
                    request.prompt,
                    request.history,
                    request.provider,
                )
            }
        }
    }

    fun answerApproval(approved: Boolean) {
        val request = state.value.pendingApproval ?: return
        viewModelScope.launch { activeRuntime().respondToApproval(request, approved) }
    }

    /**
     * Manual retry of the last failed turn. Reuses the preserved request (project, prompt,
     * history, provider) and starts a fresh session. Explicit user consent, so it may always
     * start a new session; the side-effect warning is shown before this is called.
     */
    fun retryLastTurn() {
        val request = _state.value.pendingRetryRequest ?: return
        if (_state.value.isRunning) return
        _state.update { it.copy(recovery = null, pendingRetryRequest = null, isRunning = true) }
        transportRetryAttempts = 0
        cancelTransportRetry()
        activeRuntimeRequest = request
        viewModelScope.launch {
            request.runtime.startSession(
                request.project.id,
                request.project.slug,
                request.project.kind,
                request.prompt,
                request.history,
                request.provider,
            )
        }
    }

    fun stopTask() {
        if (!_state.value.isRunning) return
        steeringToFollowUp = false
        pendingFollowUps.clear()
        transportRetryAttempts = 0
        val retryGapActive = transportRetryWaiting
        val finalizeLocally = shouldFinalizeStopLocally(retryGapActive)
        cancelTransportRetry()
        _state.update { it.copy(queuedFollowUps = emptyList(), recovery = null, pendingRetryRequest = null) }
        if (finalizeLocally) {
            finalizeStoppedByUser()
        } else {
            viewModelScope.launch { activeRuntime().stopActiveSession() }
        }
    }

    /**
     * Paints the stopped state without waiting on a bridge terminal event. Used when the bridge
     * has no live session to stop (transport reconnect gap), so `stopActiveSession` would no-op.
     */
    private fun finalizeStoppedByUser() {
        val finishedAt = System.currentTimeMillis()
        val displayReason = str(R.string.md_reason_stopped_by_user)
        _state.update { current ->
            attachTaskDuration(
                finishWorkSegment(
                    appendWorkItem(current, ActivityItem("Task stopped", displayReason)),
                    finishedAt,
                ),
                finishedAt,
            ).copy(
                isRunning = false,
                activeSessionId = null,
                pendingApproval = null,
                activity = listOf(ActivityItem("Task stopped", displayReason)) + current.activity,
                taskFinishedAtMillis = finishedAt,
                currentTaskRequest = null,
                recovery = null,
                pendingRetryRequest = null,
            )
        }
        activeRuntimeRequest = null
        failedApiKeyIds.clear()
        steeringToFollowUp = false
        persistMessages(includeLiveProcess = true)
    }

    private fun startNextFollowUp() {
        val next = if (pendingFollowUps.isEmpty()) null else pendingFollowUps.removeFirst()
        if (next == null) {
            _state.update { it.copy(queuedFollowUps = emptyList()) }
            return
        }
        val project = _state.value.activeProject
        if (project == null || project.id != next.projectId) {
            pendingFollowUps.clear()
            _state.update { it.copy(queuedFollowUps = emptyList()) }
            return
        }
        _state.update { it.copy(queuedFollowUps = pendingFollowUps.toList()) }
        startPrompt(project, next.prompt, next.attachments)
    }

    fun undoLastChanges() {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch {
            val restored = activeRuntime().undoLastChanges(project.id)
            _state.update { current ->
                current.copy(
                    changes = if (restored) emptyList() else current.changes,
                    activity = listOf(
                        ActivityItem(
                            if (restored) str(R.string.vm_changes_undone) else str(R.string.vm_undo_unavailable),
                            if (restored) str(R.string.vm_files_restored) else str(R.string.vm_no_checkpoint),
                        ),
                    ) + current.activity,
                )
            }
            if (restored) refreshProjectFiles()
        }
    }

    fun keepLastChanges() {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch {
            activeRuntime().acceptLastChanges(project.id)
            _state.update {
                it.copy(
                    changes = emptyList(),
                    activity = listOf(ActivityItem(str(R.string.vm_changes_kept), str(R.string.vm_changes_kept_detail))) + it.activity,
                )
            }
        }
    }

    fun undoFileChange(path: String) {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch {
            if (activeRuntime().undoFileChange(project.id, path)) {
                _state.update { current -> current.copy(changes = current.changes.filterNot { it.path == path }) }
                refreshProjectFiles()
            }
        }
    }

    fun keepFileChange(path: String) {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch {
            if (activeRuntime().acceptFileChange(project.id, path)) {
                _state.update { current -> current.copy(changes = current.changes.filterNot { it.path == path }) }
            }
        }
    }

    private fun isNoisyRuntimeItem(item: ActivityItem): Boolean {
        // Never allocate or scan an entire command/result just to classify the row.
        val combined = "${item.title} ${item.detail.take(NOISY_ITEM_SCAN_CHARS)}"
        return combined.contains("Starting Claude Code", true) ||
            combined.contains("Agent process started", true) ||
            combined.contains("Claude Code connected", true) ||
            combined.contains("Runtime warning", true) ||
            combined.contains("unrecognized_model", true) ||
            combined.contains("Writing response", true) ||
            combined.contains("Claude Code finished", true) ||
            combined.contains("Task completed", true) ||
            combined.contains(str(R.string.vm_task_completed), true)
    }

    private fun toolPlanSummary(toolName: String, detail: String): String {
        val clean = detail.replace(Regex("\\s+"), " ").trim()
        val short = clean.take(90).ifBlank { str(R.string.vm_plan_current_project) }
        return when (toolName) {
            "Write" -> str(R.string.vm_plan_create, clean.substringAfterLast('/').ifBlank { str(R.string.vm_plan_a_project_file) })
            "Edit", "NotebookEdit" -> str(R.string.vm_plan_update, clean.substringAfterLast('/').ifBlank { str(R.string.vm_plan_a_project_file) })
            "Read" -> str(R.string.vm_plan_inspect, clean.substringAfterLast('/').ifBlank { str(R.string.vm_plan_a_project_file) })
            "Glob" -> str(R.string.vm_plan_find)
            "Grep" -> str(R.string.vm_plan_search, short)
            "Bash" -> if (clean.contains("cat ", true) || clean.contains("printf ", true) || clean.contains(" >")) {
                str(R.string.vm_plan_bash_files)
            } else {
                str(R.string.vm_plan_run, short)
            }
            else -> str(R.string.vm_plan_use_tool, toolName)
        }
    }

    private fun requestPlanningSummary(
        request: String,
        agentKind: AgentKind,
        toolName: String? = null,
        detail: String = "",
    ): String {
        val agentName = agentKind.localizedTitle(getApplication())
        val cleanRequest = request.replace(Regex("\\s+"), " ").trim().take(110)
        val requestPart = if (cleanRequest.isBlank()) {
            str(R.string.vm_plan_agent_reviewing, agentName)
        } else {
            str(R.string.vm_plan_user_asking, cleanRequest)
        }
        return if (toolName == null) {
            str(R.string.vm_plan_deciding, requestPart, agentName)
        } else {
            str(R.string.vm_plan_with_tool, requestPart, toolPlanSummary(toolName, detail))
        }
    }

    private fun finishWorkSegment(current: AppUiState, finishedAt: Long = System.currentTimeMillis()): AppUiState {
        val meaningfulItems = current.liveProcess.filterNot(::isNoisyRuntimeItem)
            .map(::boundedActivityItem)
            .map { if (it.isComplete) it else it.copy(isComplete = true) }
            .takeLast(MAX_VISIBLE_WORK_ITEMS)
        if (!current.liveThinking && meaningfulItems.isEmpty()) {
            return current.copy(liveProcess = emptyList(), workSegmentStartedAtMillis = null)
        }
        val startedAt = current.workSegmentStartedAtMillis ?: current.taskStartedAtMillis ?: finishedAt
        val block = ChatMessage(
            fromUser = false,
            text = "",
            workItems = meaningfulItems,
            workedMillis = (finishedAt - startedAt).coerceAtLeast(0L),
        )
        return current.copy(
            messages = current.messages + block,
            liveProcess = emptyList(),
            liveThinking = false,
            activeThinkingBlockId = null,
            workSegmentStartedAtMillis = null,
        )
    }

    /** Adds the complete request duration to the response produced after the latest user message. */
    private fun attachTaskDuration(current: AppUiState, finishedAt: Long): AppUiState {
        val startedAt = current.taskStartedAtMillis ?: return current
        val lastUserIndex = current.messages.indexOfLast { it.fromUser }
        val responseIndex = current.messages.indices.lastOrNull { index ->
            index > lastUserIndex && !current.messages[index].fromUser && current.messages[index].text.isNotBlank()
        } ?: return current
        val updated = current.messages.toMutableList()
        updated[responseIndex] = updated[responseIndex].copy(
            workedMillis = (finishedAt - startedAt).coerceAtLeast(1L),
        )
        return current.copy(messages = updated)
    }

    private fun appendWorkItem(current: AppUiState, item: ActivityItem): AppUiState {
        val boundedItem = boundedActivityItem(item)
        if (isNoisyRuntimeItem(boundedItem)) return current
        return current.copy(
            liveProcess = (current.liveProcess
                .map { if (!it.isComplete) it.copy(isComplete = true) else it } + boundedItem)
                .takeLast(MAX_VISIBLE_WORK_ITEMS),
            liveThinking = false,
            workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: System.currentTimeMillis(),
        )
    }

    private fun onRuntimeEvent(event: RuntimeEvent) {
        val terminalEventForActiveSession =
            (event is RuntimeEvent.SessionCompleted || event is RuntimeEvent.SessionFailed) &&
                _state.value.isRunning &&
                (_state.value.activeSessionId == null || _state.value.activeSessionId == event.sessionId) &&
                !isStaleTransportRetryEvent(event)
        // Only the exact "needs sign-in" message clears the saved account. Matching loose
        // words like "authentication" used to sign Google AI Pro users out whenever a stale
        // auth line sat in agy's log tail, which caused the sign-in loop.
        if (event is RuntimeEvent.SessionFailed && _state.value.agentKind == AgentKind.ANTIGRAVITY &&
            event.reason.contains(ANTIGRAVITY_SIGN_IN_MESSAGE, ignoreCase = true)) {
            antigravityAuthController.invalidateSession(event.reason)
        }
        if (event is RuntimeEvent.SessionFailed && retryWithNextApiKey(event)) return
        if (event is RuntimeEvent.SessionFailed && retryOnTransportFailure(event)) return
        if (event is RuntimeEvent.SessionFailed) {
            // Learn a context limit from an explicit provider overflow error (no-op unless confident).
            activeRuntimeRequest?.let { learnContextLimit(it.provider.providerId, it.provider.model, event.reason) }
        }
        if (event is RuntimeEvent.SessionUsage) recordSessionUsage(event)
        _state.update { current ->
            if (!current.isRunning) {
                current
            } else if (current.activeSessionId != null && current.activeSessionId != event.sessionId) {
                current
            } else if (isStaleTransportRetryEvent(event)) {
                current
            } else when (event) {
                is RuntimeEvent.SessionStarted -> current.copy(
                    activeSessionId = event.sessionId,
                    activity = current.activity.mapIndexed { index, item -> if (index == 0) item.copy(isComplete = true) else item },
                )
                // Usage is recorded separately (see recordSessionUsage); no UI state change here.
                is RuntimeEvent.SessionUsage -> current
                is RuntimeEvent.AssistantDelta -> {
                    val timeline = if (current.liveThinking || current.liveProcess.any { !isNoisyRuntimeItem(it) }) {
                        finishWorkSegment(current)
                    } else {
                        current
                    }
                    val lastMessage = timeline.messages.lastOrNull()
                    if (lastMessage != null && !lastMessage.fromUser && lastMessage.workItems.isEmpty() && lastMessage.workedMillis == 0L) {
                        timeline.copy(messages = timeline.messages.dropLast(1) + lastMessage.copy(text = lastMessage.text + event.text))
                    } else {
                        timeline.copy(messages = timeline.messages + ChatMessage(fromUser = false, text = event.text))
                    }
                }
                is RuntimeEvent.ReasoningProgress -> {
                    val existingIndex = current.liveProcess.indexOfLast { it.title == "Think" }
                    // The request-level Think summary is seeded once in sendPrompt.
                    // After that segment has been committed to the timeline, later
                    // agent turns must not repeat the same request summary.
                    if (existingIndex < 0) return@update current
                    val reasoning = ActivityItem(
                        title = "Think",
                        detail = current.liveProcess.getOrNull(existingIndex)?.detail
                            ?: requestPlanningSummary(current.currentTaskRequest.orEmpty(), current.agentKind),
                        isComplete = false,
                    )
                    val process = if (existingIndex >= 0) {
                        current.liveProcess.toMutableList().also { it[existingIndex] = reasoning }
                    } else {
                        current.liveProcess + reasoning
                    }
                    current.copy(
                        liveProcess = process,
                        liveThinking = true,
                        workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: System.currentTimeMillis(),
                    )
                }
                is RuntimeEvent.ReasoningSummary -> {
                    val summary = event.summary.trim()
                    val process = current.liveProcess.toMutableList()
                    val existingIndex = process.indexOfLast { !it.isComplete && it.title == "Think" }
                    if (event.startsNewBlock) {
                        process.indices.forEach { index ->
                            if (!process[index].isComplete) process[index] = process[index].copy(isComplete = true)
                        }
                        val initial = summary.ifBlank { str(R.string.vm_thinking) }
                        val replaceFallback = current.activeThinkingBlockId == null &&
                            process.size == 1 && process.first().title == "Think"
                        if (replaceFallback) {
                            process[0] = ActivityItem("Think", initial, event.isFinal)
                        } else {
                            process += ActivityItem("Think", initial, event.isFinal)
                        }
                    } else if (current.activeThinkingBlockId == event.blockId && existingIndex >= 0 && summary.isNotBlank()) {
                        process[existingIndex] = process[existingIndex].copy(
                            detail = summary,
                            isComplete = event.isFinal,
                        )
                    } else {
                        return@update current
                    }
                    current.copy(
                        liveProcess = process,
                        liveThinking = !event.isFinal,
                        activeThinkingBlockId = if (event.isFinal) null else event.blockId,
                        workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: System.currentTimeMillis(),
                    )
                }
                is RuntimeEvent.ToolStarted -> {
                    val planned = current.copy(
                        liveProcess = current.liveProcess.map { item ->
                            if (!item.isComplete) item.copy(isComplete = true) else item
                        },
                        liveThinking = false,
                        activeThinkingBlockId = null,
                        activity = (listOf(
                            ActivityItem("Running ${event.toolName}", event.detail, false, isCommand = event.toolName == "Bash"),
                        ) + current.activity.map { if (!it.isComplete) it.copy(isComplete = true) else it })
                            .take(MAX_VISIBLE_WORK_ITEMS),
                    )
                    appendWorkItem(
                        planned,
                        ActivityItem("Running ${event.toolName}", event.detail, false, isCommand = event.toolName == "Bash"),
                    )
                }
                is RuntimeEvent.ToolProgress -> {
                    val runningIndex = current.liveProcess.indexOfLast {
                        !it.isComplete && it.title == "Running ${event.toolName}"
                    }
                    if (runningIndex < 0) current else current.copy(
                        liveProcess = current.liveProcess.toMutableList().also { items ->
                            items[runningIndex] = boundedActivityItem(
                                items[runningIndex].copy(detail = event.detail),
                            )
                        },
                    )
                }
                is RuntimeEvent.RuntimeLog -> appendWorkItem(
                    current.copy(activity = listOf(ActivityItem(event.title, event.detail)) + current.activity),
                    ActivityItem(event.title, event.detail),
                )
                is RuntimeEvent.ToolRequested -> appendWorkItem(current.copy(
                    pendingApproval = event.request,
                    activity = listOf(ActivityItem(str(R.string.vm_waiting_approval), event.request.explanation, false)) + current.activity,
                ), ActivityItem(str(R.string.vm_waiting_approval), event.request.explanation, false))
                is RuntimeEvent.ToolApproved -> appendWorkItem(current.copy(
                    pendingApproval = null,
                    activity = listOf(ActivityItem(str(R.string.vm_applying_approved), str(R.string.vm_editing_project_files), false)) + current.activity,
                ), ActivityItem(str(R.string.vm_action_approved), str(R.string.vm_agent_continuing, current.agentKind.localizedTitle(getApplication())), false))
                is RuntimeEvent.ToolRejected -> appendWorkItem(current.copy(
                    pendingApproval = null,
                ), ActivityItem(str(R.string.vm_action_rejected), str(R.string.vm_agent_continue_without, current.agentKind.localizedTitle(getApplication()))))
                is RuntimeEvent.ToolCompleted -> {
                    // Bridges fill empty tool results with English placeholders; translate for display.
                    val summary = when (event.summary) {
                        "Tool failed" -> str(R.string.md_tool_failed)
                        "Completed successfully" -> str(R.string.md_tool_completed_successfully)
                        else -> event.summary
                    }
                    val runningIndex = current.liveProcess.indexOfLast {
                        !it.isComplete && it.title == "Running ${event.toolName}"
                    }
                    val process = if (runningIndex >= 0) {
                        current.liveProcess.toMutableList().also { items ->
                            val runningItem = items[runningIndex]
                            items[runningIndex] = ActivityItem(
                                "${event.toolName} completed",
                                runningItem.detail.ifBlank { summary },
                                isCommand = event.toolName == "Bash",
                            ).let(::boundedActivityItem)
                        }
                    } else {
                        current.liveProcess + boundedActivityItem(ActivityItem(
                            "${event.toolName} completed",
                            summary,
                            isCommand = event.toolName == "Bash",
                        ))
                    }
                    current.copy(
                        activity = (listOf(ActivityItem(summary, event.toolName)) + current.activity)
                            .take(MAX_VISIBLE_WORK_ITEMS),
                        liveProcess = process.takeLast(MAX_VISIBLE_WORK_ITEMS),
                        liveThinking = false,
                        workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: System.currentTimeMillis(),
                    )
                }
                is RuntimeEvent.FilesChanged -> current.copy(
                    changes = event.changes,
                    liveThinking = false,
                    liveProcess = if (event.paths.isEmpty()) current.liveProcess else current.liveProcess +
                        ActivityItem(
                            str(R.string.vm_files_changed),
                            event.paths.take(4).joinToString(", ") + if (event.paths.size > 4) " " + str(R.string.vm_files_more, event.paths.size - 4) else "",
                        ),
                    workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: System.currentTimeMillis(),
                )
                is RuntimeEvent.PreviewStarted -> current.copy(
                    previewReady = true,
                    previewUrl = event.url,
                    activity = listOf(ActivityItem(str(R.string.vm_preview_ready), event.url)) + current.activity,
                    liveProcess = current.liveProcess + ActivityItem(str(R.string.vm_preview_ready), event.url),
                    liveThinking = false,
                    workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: System.currentTimeMillis(),
                )
                is RuntimeEvent.SessionCompleted -> {
                    val finishedAt = System.currentTimeMillis()
                    attachTaskDuration(finishWorkSegment(current, finishedAt), finishedAt).copy(
                        isRunning = false,
                        activeSessionId = null,
                        recovery = null,
                        pendingRetryRequest = null,
                        activity = listOf(ActivityItem(str(R.string.vm_task_completed), str(R.string.vm_agent_finished, current.agentKind.localizedTitle(getApplication())))) +
                            current.activity.map { if (!it.isComplete) it.copy(isComplete = true) else it },
                        taskFinishedAtMillis = finishedAt,
                        currentTaskRequest = null,
                    )
                }
                is RuntimeEvent.SessionFailed -> {
                    val finishedAt = System.currentTimeMillis()
                    val displayReason = localizedFailureReason(event.reason)
                    // Capture the request BEFORE the terminal cleanup below clears
                    // activeRuntimeRequest; the retry card reuses it for manual retry.
                    val request = activeRuntimeRequest
                    val context = request?.let { req ->
                        req.runtime.recoveryContext(event.sessionId, req.project.id)
                    }
                    // Prefer the bridge's structured userStopped flag over the exact reason
                    // string; fall back to the string when the session context is gone.
                    val userStopped = context?.userStopped ?: (event.reason == "Stopped by user")
                    // A user stop returns null (M3): the stop already cleared recovery/retry
                    // state, so nothing is recreated. Otherwise derive side-effect facts from
                    // the bridge recovery (verbatim) or the structured context (I2).
                    val recoveryInfo = terminalFailureRecoveryInfo(event.recovery, context, userStopped)
                    val pendingRetry = if (recoveryInfo?.retryAvailable == true) request else null
                    attachTaskDuration(
                        finishWorkSegment(
                            appendWorkItem(current, ActivityItem("Task stopped", displayReason)),
                            finishedAt,
                        ),
                        finishedAt,
                    ).copy(
                        isRunning = false,
                        activeSessionId = null,
                        pendingApproval = null,
                        toastMessage = displayReason.takeIf {
                            event.reason.contains("user not found", true) ||
                                event.reason.contains("API key", true) ||
                                event.reason.contains("authentication", true)
                        },
                        activity = listOf(ActivityItem("Task stopped", displayReason)) + current.activity,
                        taskFinishedAtMillis = finishedAt,
                        currentTaskRequest = null,
                        recovery = recoveryInfo?.let { recoveryUiStateFromFailure(it, displayReason) },
                        pendingRetryRequest = pendingRetry,
                    )
                }
                // In-place retry progress: show the reconnecting state without painting a
                // failure. isRunning is intentionally left untouched here — during a normal
                // retry it is already true, and the outer `!current.isRunning` guard above is
                // what keeps a late recovery event from resurrecting a stopped session.
                is RuntimeEvent.RecoveryStateChanged -> current.copy(
                    recovery = recoveryUiStateFromEvent(event),
                )
            }
        }
        if (terminalEventForActiveSession) {
            finalizeActiveAutoPromptRun(event)
            activeRuntimeRequest = null
            failedApiKeyIds.clear()
            steeringToFollowUp = false
            transportRetryAttempts = 0
            cancelTransportRetry()
            if (pendingFollowUps.isNotEmpty()) {
                viewModelScope.launch {
                    delay(150)
                    if (!_state.value.isRunning) startNextFollowUp()
                }
            }
        }
        if (event is RuntimeEvent.FilesChanged || event is RuntimeEvent.SessionCompleted) {
            _state.value.activeProject?.id?.let { projectId ->
                if (event is RuntimeEvent.FilesChanged) invalidateFolderMetadata(projectId, event.paths)
                touchProject(projectId)
            }
            refreshProjectFiles()
        }
        // Save every visible reasoning/tool transition, not only assistant text and
        // final results. If Android kills the process, the last displayed timeline
        // is restored as an interrupted work block rather than disappearing.
        persistMessages(includeLiveProcess = true)
    }

    /** Provider kinds that actually have a secret saved (subscription token or API key). */
    private fun availableProviderKinds(): Set<ProviderKind> =
        ProviderKind.entries.filterTo(mutableSetOf()) { vault.contains(it.name) }

    /** Resolves the rotation chain for a turn; null when rotation is disabled or inert. */
    private fun resolveRotationPlan(agent: AgentKind, primary: ProviderProfile): ProviderRotationPlan? {
        if (!preferences.agentRotationEnabled) return null
        val plan = ProviderRotation.plan(
            agent = agent,
            primary = primary,
            availableKinds = availableProviderKinds(),
            enabled = true,
            maxAttempts = preferences.agentRotationMaxAttempts,
        )
        return if (plan.isActive) plan else null
    }

    /**
     * Provider for a zero-based rotation attempt; keeps the primary when the chain is exhausted.
     * [preferDifferentProvider] is set for a provider rejection (429/5xx/quota): same-provider
     * models are then skipped because the whole provider account/infra is the failing part.
     */
    private fun rotationProviderFor(request: RuntimeRetryRequest, attemptIndex: Int, preferDifferentProvider: Boolean = false): ProviderProfile {
        val plan = request.rotation ?: return request.provider
        val pool = if (preferDifferentProvider) {
            plan.candidates.filter { it.kind != request.provider.kind }
        } else {
            plan.candidates
        }
        val candidate = pool.getOrNull(attemptIndex) ?: return request.provider
        return ProviderRotation.profileFor(request.provider, candidate)
    }

    /** Folds the provider-agnostic continuation instruction into the resumed prompt. */
    private fun continuationPrompt(task: String, toolsExecuted: Boolean): String =
        ContinuationPackBuilder.forInterruptedTask(task = task, toolsExecuted = toolsExecuted).toInstruction() + "\n\n" + task

    private fun retryWithNextApiKey(event: RuntimeEvent.SessionFailed): Boolean {
        val current = _state.value
        if (current.agentKind == AgentKind.ANTIGRAVITY) return false
        if (!current.isRunning || current.activeSessionId != event.sessionId) return false
        if (!isApiKeyFailure(event.reason)) return false
        val request = activeRuntimeRequest ?: return false
        val keys = vault.list(request.provider.keyId)
        val active = keys.firstOrNull { it.isActive } ?: return false
        val decision = ApiKeyRotator.decide(active.id, classifyFailureKindFromReason(event.reason), keys)
        val nextId = when (decision) {
            is KeyRotationDecision.DisableAndRetry -> {
                // An invalid key is disabled so the chain can never loop back onto it.
                vault.setEnabled(request.provider.keyId, active.id, false)
                decision.nextKeyId
            }
            is KeyRotationDecision.RetryOtherKey -> decision.nextKeyId
            is KeyRotationDecision.DisableAndStop -> return false
            KeyRotationDecision.KeepKey -> return false
        }
        val next = keys.firstOrNull { it.id == nextId } ?: return false
        if (!vault.activate(request.provider.keyId, next.id)) return false
        _state.update {
            it.copy(
                activeSessionId = null,
                activeApiKeyName = next.name,
                toastMessage = str(R.string.vm_key_switched_toast, active.name, next.name),
                liveProcess = it.liveProcess + ActivityItem(str(R.string.vm_api_key_switched), str(R.string.vm_using_key, next.name), true),
            )
        }
        // Fail-closed, same rule as transport recovery: a turn that already ran tools
        // must not be replayed in a fresh session without the user's consent. The
        // rotated key stays active so a manual retry uses it.
        val context = request.runtime.recoveryContext(event.sessionId, request.project.id)
        if (!canAutoRestartWithoutTools(context)) return false
        viewModelScope.launch {
            kotlinx.coroutines.delay(300)
            request.runtime.startSession(
                request.project.id,
                request.project.slug,
                request.project.kind,
                request.prompt,
                request.history,
                request.provider,
            )
        }
        return true
    }

    /**
     * Transport-drop-out recovery. The runtime policy decides between continuing in place and
     * starting a fresh session; the view model keeps its 5 s/15 s budget only for the fallback
     * new-session path. The DSH bridge owns its in-place 5 s/15 s retries, so this must not add
     * another in-place retry. Recovery is fail-closed: without bridge recovery evidence (or a
     * live in-place continuation) the failed request is preserved for manual retry.
     */
    private fun retryOnTransportFailure(event: RuntimeEvent.SessionFailed): Boolean {
        val current = _state.value
        if (!current.isRunning || current.activeSessionId != event.sessionId) return false
        val request = activeRuntimeRequest ?: return false
        val isTransport = isTransportFailure(event.reason)
        val isRotatableProvider = request.rotation?.isActive == true && isRotatableProviderFailure(event.reason)
        if (!isTransport && !isRotatableProvider) return false
        val sessionId = current.activeSessionId ?: return false

        val context = request.runtime.recoveryContext(sessionId, request.project.id) ?: return false

        // Fail-closed gate: a transport dropout needs recovery evidence OR a live in-place
        // continuation; a provider rejection (429/5xx/quota) rotates only when the session can
        // prove no tool ran, so a mutating turn is never replayed across a provider change.
        if (isTransport && !shouldHandleTransportFailure(event.reason, event.recovery) &&
            !context.inPlaceContinuationAvailable
        ) return false
        if (isRotatableProvider && context.toolsExecuted) return false

        // Effective facts for the fallback terminal state: event recovery wins verbatim,
        // otherwise derive from the structured context so side-effect warnings survive.
        val effectiveInfo = effectiveRecoveryInfo(event.recovery, context)

        val decision = RuntimeRecoveryPolicy.decide(request.runtime.recoveryProfile, context)
        if (decision == RecoveryDecision.MANUAL_RETRY_REQUIRED || decision == RecoveryDecision.NO_RETRY) return false

        val action = RecoveryAction(
            sessionId = sessionId,
            projectId = request.project.id,
            projectSlug = request.project.slug,
            projectKind = request.project.kind,
            originalPrompt = request.prompt,
            instruction = DSH_CONTINUATION_INSTRUCTION,
            history = request.history,
            provider = request.provider,
        )

        if (decision == RecoveryDecision.CONTINUE_IN_PLACE) {
            // The bridge's live session continues in place; no new session, no budget.
            viewModelScope.launch {
                val recovered = request.runtime.recover(action, decision)
                // A failed in-place continuation must not leave a running phantom: fall back
                // to manual retry unless a terminal event already arrived.
                if (!recovered && _state.value.isRunning && activeRuntimeRequest === request) {
                    preserveForManualRetry(request, event.reason, effectiveInfo)
                }
            }
            return true
        }

        // Fallback path (RETRY_NEW_SESSION_SAFE and future RESUME_PERSISTED): budget the
        // new-session retries. With rotation disabled the budget stays at the legacy 2 attempts
        // (5s then 15s); an enabled chain may extend up to its configured maxAttempts with a
        // capped 30s tail.
        val rotationMaxAttempts = request.rotation?.takeIf { it.isActive }?.maxAttempts ?: TRANSPORT_RETRY_MAX_ATTEMPTS
        val delayMillis = rotationDelayMillis(transportRetryAttempts, rotationMaxAttempts) ?: return false
        transportRetryAttempts += 1
        val attempt = transportRetryAttempts
        val generation = ++transportRetryGeneration
        transportRetryWaiting = true
        transportRetryingFromSessionId = event.sessionId
        val abortedAt = System.currentTimeMillis()
        _state.update { current ->
            // Commit the aborted attempt's incomplete Think/Running items into their
            // own block so they cannot merge into the retry's final answer block.
            val committed = finishWorkSegment(current, abortedAt)
            committed.copy(
                activeSessionId = null,
                pendingApproval = null,
                recovery = recoveryUiStateForFallbackAttempt(decision, attempt, rotationMaxAttempts, event.reason, effectiveInfo),
                activity = listOf(ActivityItem(str(R.string.vm_transport_reconnecting), "", isComplete = false)) + committed.activity,
                liveProcess = listOf(ActivityItem(str(R.string.vm_transport_reconnecting), "", isComplete = false)),
            )
        }
        transportRetryJob = viewModelScope.launch {
            delay(delayMillis)
            if (generation != transportRetryGeneration) return@launch
            if (!_state.value.isRunning) return@launch
            if (activeRuntimeRequest !== request) return@launch
            transportRetryWaiting = false
            transportRetryingFromSessionId = null
            // Rotate the provider/model for this attempt (first attempt stays on the primary,
            // later attempts walk the ordered fallback chain). Only an active rotation chain folds
            // in the continuation instruction: with rotation disabled the resumed prompt stays
            // bit-identical to the legacy reconnect so default behaviour is unchanged.
            val rotationActive = request.rotation?.isActive == true
            val rotatedProvider = rotationProviderFor(request, attempt - 1, preferDifferentProvider = isRotatableProvider)
            val resumedPrompt = if (rotationActive) continuationPrompt(request.prompt, toolsExecuted = false) else request.prompt
            val rotatedAction = action.copy(provider = rotatedProvider, originalPrompt = resumedPrompt)
            val recovered = request.runtime.recover(rotatedAction, decision)
            if (!recovered) {
                // The bridge declined to restart; preserve the request for manual retry.
                preserveForManualRetry(request, event.reason, effectiveInfo)
            }
        }
        return true
    }

    /**
     * Paints a terminal transport failure after an automatic recover attempt returned false
     * (no new session started), preserving the request so the user can retry manually. Uses the
     * effective recovery facts (bridge recovery verbatim, or derived from session context) so
     * the side-effect warning is not lost.
     */
    private fun preserveForManualRetry(request: RuntimeRetryRequest, reason: String, recoveryInfo: RecoveryFailureInfo) {
        val finishedAt = System.currentTimeMillis()
        val displayReason = localizedFailureReason(reason)
        _state.update { current ->
            attachTaskDuration(
                finishWorkSegment(
                    appendWorkItem(current, ActivityItem("Task stopped", displayReason)),
                    finishedAt,
                ),
                finishedAt,
            ).copy(
                isRunning = false,
                activeSessionId = null,
                pendingApproval = null,
                activity = listOf(ActivityItem("Task stopped", displayReason)) + current.activity,
                taskFinishedAtMillis = finishedAt,
                currentTaskRequest = null,
                recovery = recoveryUiStateFromFailure(recoveryInfo, displayReason),
                pendingRetryRequest = request,
            )
        }
        activeRuntimeRequest = null
        failedApiKeyIds.clear()
        steeringToFollowUp = false
        transportRetryAttempts = 0
        cancelTransportRetry()
        // Mirror the normal terminal path: drain any queued follow-ups now that the
        // session is no longer running, then persist the timeline including the
        // interrupted work block.
        if (pendingFollowUps.isNotEmpty()) {
            viewModelScope.launch {
                delay(150)
                if (!_state.value.isRunning) startNextFollowUp()
            }
        }
        persistMessages(includeLiveProcess = true)
    }

    /** True while a terminal event belongs to the failed session we are retrying away from. */
    private fun isStaleTransportRetryEvent(event: RuntimeEvent): Boolean {
        val retryingFrom = transportRetryingFromSessionId ?: return false
        if (event.sessionId != retryingFrom) return false
        return event is RuntimeEvent.SessionCompleted || event is RuntimeEvent.SessionFailed
    }

    private fun cancelTransportRetry() {
        transportRetryGeneration++
        transportRetryJob?.cancel()
        transportRetryJob = null
        transportRetryWaiting = false
        transportRetryingFromSessionId = null
    }

    /**
     * Runtime bridges report failures in English (matched by [isApiKeyFailure] and the toast
     * check), so known reasons are translated only for display.
     */
    private fun localizedFailureReason(reason: String): String {
        val trimmed = reason.trim()
        Regex("^No API key is saved for (.+)\\.$").matchEntire(trimmed)?.let { match ->
            val name = match.groupValues[1]
            val kind = ProviderKind.entries.firstOrNull { it.title == name }
            return str(R.string.md_reason_no_api_key, kind?.localizedTitle(getApplication()) ?: name)
        }
        Regex("^(Claude Code|DeepSeek Harness) stopped with exit code (-?\\d+)$").matchEntire(trimmed)?.let { match ->
            return str(R.string.md_reason_agent_exit_code, match.groupValues[1], match.groupValues[2].toInt())
        }
        Regex("^Antigravity exited with code (-?\\d+)$").matchEntire(trimmed)?.let { match ->
            return str(R.string.md_reason_antigravity_exit_code, match.groupValues[1].toInt())
        }
        return when (trimmed) {
            "Stopped by user" -> str(R.string.md_reason_stopped_by_user)
            "User not found. Check the API key and provider account." -> str(R.string.md_reason_user_not_found)
            "The provider rejected the saved API key." -> str(R.string.md_reason_key_rejected)
            "Runtime verification failed. Nothing unverified was executed." -> str(R.string.md_reason_verification_failed)
            "The real Claude Code runtime could not start." -> str(R.string.md_reason_claude_could_not_start)
            "Claude Code reported an error" -> str(R.string.md_reason_claude_reported_error)
            "Antigravity CLI is not installed." -> str(R.string.md_reason_antigravity_cli_missing_short)
            "Antigravity needs Google sign-in. Open Settings → Coding agent." -> str(R.string.md_reason_antigravity_signin)
            "Your Antigravity account is out of credits. Check the account plan or wait for credits to reset." -> str(R.string.md_reason_antigravity_no_credits)
            "Antigravity reached the 60-minute task limit. Your files were kept." -> str(R.string.md_reason_antigravity_time_limit)
            "The selected Antigravity model is unavailable. Refresh models in Settings." -> str(R.string.md_reason_antigravity_model_unavailable)
            "Google says this account can't use Antigravity CLI yet. Check the account's Google AI plan, or sign in with another account." ->
                str(R.string.md_reason_antigravity_ineligible)
            "Antigravity could not complete the task." -> str(R.string.md_reason_antigravity_failed)
            "Claude subscription login is not supported by DeepSeek Harness. Pick a key-based provider in Settings." -> str(R.string.vm_dsh_claude_unsupported)
            "DeepSeek Harness stopped before processing the prompt" -> str(R.string.md_reason_dsh_stopped_before_prompt)
            "No API key reached DeepSeek Harness. Re-save the provider key in Settings." -> str(R.string.md_reason_dsh_no_key)
            "DeepSeek Harness could not start." -> str(R.string.md_reason_dsh_could_not_start)
            "DeepSeek Harness reported an unspecified error" -> str(R.string.md_reason_dsh_unspecified)
            "DeepSeek Harness turn failed" -> str(R.string.md_reason_dsh_turn_failed)
            "DeepSeek Harness was blocked from completing the task" -> str(R.string.md_reason_dsh_blocked)
            "No Claude subscription token is saved. Add one from Agent → AI provider." -> str(R.string.md_reason_no_claude_token)
            "DeepSeek Harness is not installed. Open Settings → Coding agent to install it." -> str(R.string.md_reason_dsh_not_installed)
            "Antigravity CLI is not installed. Open Settings → Coding agent to install it." -> str(R.string.md_reason_antigravity_not_installed)
            "Antigravity did not answer. Try again." -> str(R.string.vm_antigravity_no_answer)
            else -> reason
        }
    }

    private fun isApiKeyFailure(reason: String): Boolean = isApiKeyFailureReason(reason)

    private fun touchProject(projectId: String) {
        val now = System.currentTimeMillis()
        _state.update { current ->
            val updatedProjects = current.projects.map { p ->
                if (p.id == projectId) p.copy(updatedAtMillis = now) else p
            }
            val active = if (current.activeProject?.id == projectId) current.activeProject?.copy(updatedAtMillis = now) else current.activeProject
            current.copy(projects = updatedProjects, activeProject = active)
        }
        preferences.saveProjects(_state.value.projects)
    }

    private fun persistMessages(includeLiveProcess: Boolean = true) {
        val current = _state.value
        val project = current.activeProject ?: return
        val chatId = current.activeChatId ?: return
        val liveItems = if (includeLiveProcess) {
            current.liveProcess.takeLast(MAX_VISIBLE_WORK_ITEMS)
                .map(::boundedActivityItem)
                .filterNot(::isNoisyRuntimeItem)
        } else {
            emptyList()
        }
        val messages = if (liveItems.isEmpty() && !current.liveThinking) {
            current.messages
        } else {
            val startedAt = current.workSegmentStartedAtMillis ?: current.taskStartedAtMillis ?: System.currentTimeMillis()
            current.messages + ChatMessage(
                id = "interrupted-${current.activeSessionId ?: chatId}",
                fromUser = false,
                text = "",
                workItems = liveItems.map { it.copy(isComplete = true) } + ActivityItem(
                    str(R.string.vm_task_interrupted),
                    str(R.string.vm_task_interrupted_detail),
                ),
                workedMillis = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
            )
        }
        transcriptWrites.trySend(TranscriptWrite(project.id, chatId, messages))
    }

    private fun boundedActivityItem(item: ActivityItem): ActivityItem {
        if (item.detail.length <= MAX_ACTIVITY_DETAIL_CHARS) return item
        return item.copy(
            detail = "… Earlier output omitted …\n" + item.detail.takeLast(MAX_ACTIVITY_DETAIL_CHARS),
        )
    }

    private fun updateActiveChatTitle(prompt: String) {
        val project = _state.value.activeProject ?: return
        val chatId = _state.value.activeChatId ?: return
        val now = System.currentTimeMillis()
        val newChatTitle = str(R.string.vm_new_chat)
        val title = prompt.replace(Regex("\\s+"), " ").trim().let {
            if (it.length <= 42) it else it.take(39).trimEnd() + "…"
        }
        _state.update { current ->
            val chats = current.projectChats.map { chat ->
                if (chat.id == chatId) {
                    chat.copy(
                        title = if (chat.title == "New chat" || chat.title == newChatTitle) title else chat.title,
                        updatedAtMillis = now,
                    )
                } else chat
            }.sortedByDescending { it.updatedAtMillis }
            current.copy(projectChats = chats)
        }
        preferences.saveProjectChats(project.id, _state.value.projectChats)
    }

    override fun onCleared() {
        stopAndroidLogcat()
        // Tear down long-lived SSH resources so a finished/backgrounded Activity cannot leave a
        // loopback listener, PTY channel or SSH transport behind while the process stays alive.
        sshShellSession?.close()
        sshShellSession = null
        sshController.closeAll()
        super.onCleared()
    }

    companion object {
        /** KeystoreTools rejects shorter key passwords; validate early with a localised message. */
        private const val MIN_KEY_PASSWORD_LENGTH = 6
        /** How many omitted project-backup paths are shown before the message is truncated. */
        private const val PROJECT_BACKUP_OMISSION_SAMPLES = 5
        /** A long-running agent can poll a managed command hundreds of times. Keep the chat
         * responsive by retaining the latest useful steps instead of composing an unbounded list. */
        private const val MAX_VISIBLE_WORK_ITEMS = 32
        private val DEFERRED_FOLDER_METADATA_NAMES = setOf(".git", ".gradle", "build", "node_modules")
        private const val MAX_ACTIVITY_DETAIL_CHARS = 8_000
        private const val NOISY_ITEM_SCAN_CHARS = 320
        private const val TRANSCRIPT_WRITE_DEBOUNCE_MS = 500L
        private const val DIAGNOSTICS_REFRESH_COOLDOWN_MS = 1_000L
        private const val RECENT_EXIT_CACHE_MS = 60_000L
        private const val MINIMUM_INITIALIZATION_SCREEN_MS = 3_000L
        private const val MAX_EDITABLE_FILE_BYTES = 512_000L
        private const val MAX_PROJECT_TERMINAL_HISTORY = 100
        private const val MAX_PROJECT_TERMINAL_OUTPUT = 200_000
        private const val MAX_ANDROID_BUILD_LOG = 300_000
        private const val MAX_LOGCAT_LINES = 5_000
        private const val MEMORY_PRESSURE_TERMINAL_LINES = 20
        private const val MEMORY_PRESSURE_LOGCAT_LINES = 500
        private const val MEMORY_PRESSURE_TEXT_CHARS = 64 * 1024
        const val LOGCAT_GRANT_COMMAND = "adb shell pm grant com.mobileharness.code android.permission.READ_LOGS"
        private const val MAX_ATTACHMENTS_PER_MESSAGE = 5
        private const val MAX_PROCESS_OUTPUT_BYTES = 512 * 1024
        private const val MAX_ATTACHMENT_BYTES = 25L * 1024L * 1024L
        private const val MAX_UPLOAD_BYTES = 8L * 1024L * 1024L * 1024L
        private const val MAX_IMPORTED_PROJECT_BYTES = 8L * 1024L * 1024L * 1024L
        private const val MAX_IMPORTED_ZIP_ENTRIES = 100_000
        private const val LEGACY_GITHUB_TOKEN_KEY = "GITHUB_APP"
        private const val GITHUB_DEVICE_URL = "https://github.com/login/device"
        private val GITHUB_DEVICE_CODE = Regex("\\b[A-Z0-9]{4}-[A-Z0-9]{4}\\b")
        private const val TEST_PROVIDER_DEFAULTS_VERSION = 1
        private const val SYNC_DUKOI_TOKEN_ID = "dukoi_sync_token"
        private const val TEST_OPENROUTER_BASE_URL = "https://openrouter.ai/api"
        private const val TEST_OPENROUTER_MODEL = "stealth/ox-alpha"
    }
}
