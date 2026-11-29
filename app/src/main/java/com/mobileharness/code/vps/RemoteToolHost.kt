package com.mobileharness.code.vps

import com.mobileharness.code.permission.DestructiveOpClassifier
import org.json.JSONArray
import org.json.JSONObject

/**
 * The agent-facing surface of the Multi-VPS Administrator.
 *
 * The pure [RemoteToolHost] interface is what an AI agent (Sidekick) talks to. It is deliberately
 * smaller than the internal [RemoteTools] execution catalog: an agent gets a handful of *read-only*
 * discovery tools it may run immediately, plus a single `vps_submit_plan` tool through which every
 * mutation flows. That keeps the safety model simple and honest — a mutating operation is never
 * executed from a free-form tool call, only from a concrete plan the user has approved.
 */

/** A server as the agent sees it: a stable id plus human-readable name and endpoint. */
data class RemoteServerRef(val profileId: String, val name: String, val host: String)

/** Outcome of one [RemoteToolHost.run] call. */
sealed interface RemoteHostResult {
    /** A normal tool output, fed back to the model so it can continue. */
    data class ToolOutput(val text: String) : RemoteHostResult

    /** The agent submitted a plan that now needs explicit user approval. */
    data class PlanPending(val plan: RemotePlan, val summary: String) : RemoteHostResult
}

/**
 * The bridge an agent uses to inspect and (through approved plans) act on remote servers. The
 * Android layer implements it over [com.mobileharness.code.network.ssh.SshController]; tests use a
 * fake, so the whole conversation/plan flow is unit-testable without a network or a device.
 */
interface RemoteToolHost {
    fun servers(): List<RemoteServerRef>

    /** The tools exposed to the agent: read-only discovery + `vps_submit_plan`. */
    fun agentTools(): List<RemoteTool>

    /** Runs one agent-visible tool. Read-only tools run; the plan tool returns [RemoteHostResult.PlanPending]. */
    suspend fun run(toolName: String, arguments: JSONObject): RemoteHostResult

    /**
     * Executes a user-approved plan (installs session grants, runs, cleans up) and returns the final
     * plan.
     *
     * [approvedDestructiveStepIds] carries the user's *explicit, per-step* confirmation for
     * destructive steps. Destructive steps whose id is not listed are denied, so a plan-level
     * approval alone can never authorize a destructive action.
     */
    suspend fun executeApproved(
        plan: RemotePlan,
        approvedDestructiveStepIds: Set<String> = emptySet(),
    ): RemotePlan
}

/** The agent-facing tool catalog, distinct from the internal execution catalog. */
object RemoteAgentTools {
    fun catalog(): List<RemoteTool> = listOf(
        RemoteToolCatalog.find(RemoteToolCatalog.SSH_INVENTORY)!!,
        RemoteToolCatalog.find(RemoteToolCatalog.SSH_READ)!!,
        RemoteToolCatalog.find(RemoteToolCatalog.SSH_LOGS)!!,
        // Generic, read-only server discovery: the agent can see what the VPS actually has before
        // proposing any change.
        RemoteToolCatalog.find(RemoteSystemCommands.HOST_RESOURCES)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.HOST_PORTS)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.SERVICES)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.NETWORK)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.DATABASES)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.TOOLCHAIN)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.DNS)!!,
        RemoteToolCatalog.find(RemoteSystemCommands.TLS)!!,
        RemotePlanBuilder.planTool(),
    )
}

/**
 * Builds a validated [RemotePlan] from the JSON an agent emits through `vps_submit_plan`.
 *
 * Every step must resolve to a real server (by name or id) and carry a non-blank, size-bounded
 * command. Destructiveness is classified both from the agent's own flag and from
 * [DestructiveOpClassifier] on the command text, so a dangerous command is never silently treated
 * as safe even if the agent omits the flag.
 */
object RemotePlanBuilder {
    const val SUBMIT_PLAN_TOOL = "vps_submit_plan"
    const val MAX_STEPS = 24
    const val MAX_STEP_COMMAND = 8 * 1024

    fun planTool(): RemoteTool = RemoteTool(
        name = SUBMIT_PLAN_TOOL,
        description = "Submit a step-by-step plan for approval before any change is made on a server. " +
            "Use this for installs, package changes, service management and any mutating or diagnostic command. " +
            "The plan is shown to the user and only non-destructive steps are executed automatically once approved.",
        inputSchema = """{"type":"object","properties":{"goal":{"type":"string","description":"One-line goal"},"steps":{"type":"array","items":{"type":"object","properties":{"profile":{"type":"string","description":"Server name or id"},"title":{"type":"string"},"command":{"type":"string"},"description":{"type":"string"},"mutating":{"type":"boolean"},"destructive":{"type":"boolean"}},"required":["profile","title","command"]}}},"required":["goal","steps"]}""",
        mutating = true,
    )

    fun build(
        goal: String,
        stepsJson: JSONArray,
        resolve: (String) -> RemoteServerRef?,
    ): Result<RemotePlan> {
        if (goal.isBlank()) return Result.failure(IllegalArgumentException("A goal is required."))
        if (stepsJson.length() == 0) return Result.failure(IllegalArgumentException("The plan has no steps."))
        if (stepsJson.length() > MAX_STEPS) {
            return Result.failure(IllegalArgumentException("The plan has too many steps (max $MAX_STEPS)."))
        }
        val steps = mutableListOf<RemotePlanStep>()
        for (i in 0 until stepsJson.length()) {
            val obj = stepsJson.optJSONObject(i)
                ?: return Result.failure(IllegalArgumentException("Step ${i + 1} is not an object."))
            val profileRef = obj.optString("profile").trim()
            val ref = resolve(profileRef)
                ?: return Result.failure(IllegalArgumentException("Unknown server \"$profileRef\"."))
            val title = obj.optString("title").trim()
            if (title.isBlank()) return Result.failure(IllegalArgumentException("Step ${i + 1} has no title."))
            val command = obj.optString("command").trim()
            if (command.isBlank()) return Result.failure(IllegalArgumentException("Step ${i + 1} has no command."))
            if (command.length > MAX_STEP_COMMAND) {
                return Result.failure(IllegalArgumentException("Step ${i + 1} command is too long."))
            }
            val destructive = obj.optBoolean("destructive", false) ||
                DestructiveOpClassifier.isDestructive(null, command)
            steps += RemotePlanStep(
                profileId = ref.profileId,
                title = title,
                command = command,
                description = obj.optString("description", "").trim(),
                mutating = obj.optBoolean("mutating", true),
                destructive = destructive,
                // Steps that cannot finish inside one SSH exec are routed to the server runner even
                // when the agent forgot to flag them.
                longRunning = obj.optBoolean("longRunning", false) || LongRunningHeuristics.isLikelyLong(command),
            )
        }
        return Result.success(RemotePlan(goal = goal, steps = steps, status = RemotePlanStatus.DRAFT))
    }
}

/**
 * Builds the plan-scoped, session-only grants that authorize a user-approved plan's non-destructive
 * steps. One [PermissionRule] per target server (subject REMOTE, level ALLOW_SESSION); destructive
 * steps are still blocked by the central policy's hard destructive gate regardless of these grants.
 */
object RemotePlanGrants {
    fun planRules(plan: RemotePlan, nonce: String = java.util.UUID.randomUUID().toString()): List<com.mobileharness.code.permission.PermissionRule> =
        plan.targetProfileIds().map { profileId ->
            com.mobileharness.code.permission.PermissionRule(
                id = "plan-$nonce-$profileId",
                subject = com.mobileharness.code.permission.PermissionSubject.REMOTE,
                subjectId = profileId,
                level = com.mobileharness.code.permission.PermissionLevel.ALLOW_SESSION,
            )
        }
}
