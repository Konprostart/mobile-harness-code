package com.mobileharness.code.sidekick

import android.content.Context
import com.mobileharness.code.data.AppPreferences
import com.mobileharness.code.network.ssh.SshController
import com.mobileharness.code.network.ssh.SshExecResult
import com.mobileharness.code.network.ssh.SshProfile
import com.mobileharness.code.network.ssh.sshSecretStore
import com.mobileharness.code.permission.PermissionController
import com.mobileharness.code.vps.RemoteAgentTools
import com.mobileharness.code.vps.RemoteAuthorization
import com.mobileharness.code.vps.RemoteCommandRunner
import com.mobileharness.code.vps.RemoteExecResult
import com.mobileharness.code.vps.RemoteHostResult
import com.mobileharness.code.vps.RemotePlan
import com.mobileharness.code.vps.RemotePlanBuilder
import com.mobileharness.code.vps.RemotePlanExecutor
import com.mobileharness.code.vps.RemotePlanGrants
import com.mobileharness.code.vps.RemotePlanStore
import com.mobileharness.code.vps.RemotePermission
import com.mobileharness.code.vps.RemoteServerRef
import com.mobileharness.code.vps.RemoteTool
import com.mobileharness.code.vps.RemoteToolHost
import com.mobileharness.code.vps.RemoteToolResult
import com.mobileharness.code.vps.RemoteTaskStore
import com.mobileharness.code.vps.RemoteTools
import com.mobileharness.code.vps.ServerTaskRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Android implementation of [RemoteToolHost] for the Sidekick assistant.
 *
 * It is self-contained (built from a [Context], like [SidekickEngine]) so the interactive assistant
 * screen can use it without threading the ViewModel through every composable layer. It owns its own
 * [SshController] (stateless per command) and file-backed [RemotePlanStore]; secrets stay in the
 * shared, Keystore-backed [com.mobileharness.code.network.ssh.SshSecretStore] and permissions route
 * through the singleton [PermissionController], so every server keeps its own isolated credentials,
 * grants and checkpoints.
 */
class VpsRemoteToolHost private constructor(
    context: Context,
    private val preferences: AppPreferences,
    private val sshController: SshController,
    private val planStore: RemotePlanStore,
    private val taskStore: RemoteTaskStore,
) : RemoteToolHost {

    init {
        // Idempotent: arms the central permission store before any tool or plan runs.
        PermissionController.initialize(context)
    }

    private val runner = RemoteCommandRunner { profileId, command ->
        val profile = profiles().firstOrNull { it.id == profileId }
            ?: return@RemoteCommandRunner RemoteExecResult.Failure("Unknown server.")
        when (val result = sshController.runCommand(profile, command)) {
            is SshExecResult.Success -> RemoteExecResult.Success(result.stdout, result.stderr, result.exitStatus)
            is SshExecResult.Failure -> RemoteExecResult.Failure(result.message)
        }
    }

    private fun profiles(): List<SshProfile> = preferences.loadSshProfiles()

    override fun servers(): List<RemoteServerRef> = profiles().map {
        RemoteServerRef(profileId = it.id, name = it.name, host = it.endpointLabel())
    }

    override fun agentTools(): List<RemoteTool> = RemoteAgentTools.catalog()

    override suspend fun run(toolName: String, arguments: JSONObject): RemoteHostResult {
        if (toolName == RemotePlanBuilder.SUBMIT_PLAN_TOOL) return submitPlan(arguments)

        val profileId = resolveProfileId(arguments.optString("server").trim())
            ?: return RemoteHostResult.ToolOutput(serverHint())

        val result = withContext(Dispatchers.IO) {
            RemoteTools.execute(profileId, toolName, arguments, runner, readOnlyAuthorize)
        }
        val text = when (result) {
            is RemoteToolResult.Success -> result.text
            is RemoteToolResult.Denied -> "Denied: ${result.reason}"
            is RemoteToolResult.Failure -> "Failed: ${result.message}"
        }
        return RemoteHostResult.ToolOutput(text)
    }

    override suspend fun executeApproved(
        plan: RemotePlan,
        approvedDestructiveStepIds: Set<String>,
    ): RemotePlan {
        val grants = RemotePlanGrants.planRules(plan)
        grants.forEach { PermissionController.upsert(it) }
        try {
            val executor = RemotePlanExecutor(
                runner = runner,
                authorize = RemotePermission.authorize(),
                // Long steps (installs, builds, migrations) are handed to the server-side runner so
                // they survive a dropped phone connection.
                taskRunner = ServerTaskRunner(
                    runner = runner,
                    authorize = RemotePermission.authorize(),
                    store = taskStore,
                ),
                // Only the exact steps the user ticked may run destructively.
                destructiveApproval = { step -> step.id in approvedDestructiveStepIds },
            )
            val result = withContext(Dispatchers.IO) {
                executor.execute(plan) { checkpoint -> planStore.save(checkpoint) }
            }
            planStore.save(result)
            return result
        } finally {
            grants.forEach { PermissionController.remove(it.id) }
        }
    }

    private fun submitPlan(arguments: JSONObject): RemoteHostResult {
        val goal = arguments.optString("goal").trim()
        val stepsJson = arguments.optJSONArray("steps")
        if (stepsJson == null) {
            return RemoteHostResult.ToolOutput("The plan is missing its \"steps\" array.")
        }
        val built = RemotePlanBuilder.build(goal, stepsJson) { ref -> resolveProfile(ref) }
        return built.fold(
            onSuccess = { plan ->
                planStore.save(plan)
                RemoteHostResult.PlanPending(plan, summarize(plan))
            },
            onFailure = { RemoteHostResult.ToolOutput("Invalid plan: ${it.message}") },
        )
    }

    private fun summarize(plan: RemotePlan): String = buildString {
        append("Plan needs approval: ").append(plan.goal).append('\n')
        val byServer = plan.steps.groupBy { it.profileId }
        byServer.forEach { (profileId, steps) ->
            val ref = servers().firstOrNull { it.profileId == profileId }
            append("• ").append(ref?.name ?: profileId)
                .append(" (").append(ref?.host ?: profileId).append(")\n")
            steps.forEachIndexed { index, step ->
                val danger = if (step.destructive) " ⚠️ DESTRUCTIVE" else ""
                append("   ${index + 1}. ").append(step.title).append(danger).append('\n')
            }
        }
        append("\nNon-destructive steps run automatically once approved. Destructive steps require your manual action.")
    }

    private fun resolveProfileId(raw: String): String? {
        if (raw.isBlank()) return null
        val profiles = profiles()
        return profiles.firstOrNull { it.id == raw }?.id
            ?: profiles.firstOrNull { it.name.trim() == raw.trim() }?.id
    }

    private fun resolveProfile(raw: String): RemoteServerRef? {
        val id = resolveProfileId(raw) ?: return null
        return servers().firstOrNull { it.profileId == id }
    }

    private fun serverHint(): String = buildString {
        append("A server name or id is required. Available servers:")
        if (servers().isEmpty()) append(" (none — add one in Settings → SSH first)")
        servers().forEach { append("\n• ").append(it.name).append(" (id ").append(it.profileId).append(") — ").append(it.host) }
    }

    companion object {
        fun create(context: Context): VpsRemoteToolHost {
            val appContext = context.applicationContext
            val preferences = AppPreferences(appContext)
            val controller = SshController(sshSecretStore(appContext)) { preferences.ecoModeEnabled }
            return VpsRemoteToolHost(
                context = appContext,
                preferences = preferences,
                sshController = controller,
                planStore = RemotePlanStore(appContext.filesDir),
                taskStore = RemoteTaskStore(appContext.filesDir),
            )
        }

        /** Read-only discovery tools run immediately; anything mutating or destructive is refused here. */
        private val readOnlyAuthorize: (com.mobileharness.code.vps.RemoteAuthorizationRequest) -> RemoteAuthorization =
            { request ->
                if (!request.mutating && !request.destructive) RemoteAuthorization.Allowed
                else RemoteAuthorization.Denied("This tool requires an approved plan.")
            }
    }
}
