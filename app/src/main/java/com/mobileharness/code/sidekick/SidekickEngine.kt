package com.mobileharness.code.sidekick

import android.content.Context
import com.mobileharness.code.R
import com.mobileharness.code.data.ApiKeyVault
import com.mobileharness.code.data.AppPreferences
import com.mobileharness.code.mcp.McpCallResult
import com.mobileharness.code.mcp.McpClient
import com.mobileharness.code.mcp.McpPolicy
import com.mobileharness.code.mcp.McpServerConfig
import com.mobileharness.code.mcp.McpTool
import com.mobileharness.code.mcp.McpToolCallParser
import com.mobileharness.code.mcp.McpToolGuard
import com.mobileharness.code.mcp.McpToolLog
import com.mobileharness.code.mcp.McpToolLogEntry
import com.mobileharness.code.mcp.McpToolRegistry
import com.mobileharness.code.mcp.McpToolStage
import com.mobileharness.code.model.DeepSeekProvider
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.model.AiProviderCatalog
import com.mobileharness.code.network.ChatCompletion
import com.mobileharness.code.network.CompletionFailureKind
import com.mobileharness.code.network.CompletionImage
import com.mobileharness.code.network.FallbackChain
import com.mobileharness.code.network.ProviderApiClient
import com.mobileharness.code.network.RouteAttempt
import com.mobileharness.code.network.RouteBudget
import com.mobileharness.code.network.RouteLog
import com.mobileharness.code.network.RouteLogEntry
import com.mobileharness.code.network.RouteOutcome
import com.mobileharness.code.runtime.EcoMode
import com.mobileharness.code.skills.SkillPolicy
import com.mobileharness.code.tools.BuiltinTools
import com.mobileharness.code.token.BudgetPolicy
import com.mobileharness.code.token.BudgetReachedAction
import com.mobileharness.code.token.ModelPricing
import com.mobileharness.code.token.OptimizationConfig
import com.mobileharness.code.token.TokenCalculator
import com.mobileharness.code.token.TokenOptimizer
import com.mobileharness.code.token.TokenSavings
import com.mobileharness.code.token.TokenUsage
import com.mobileharness.code.token.TokenUsageEntry
import com.mobileharness.code.token.TokenUsageEstimator
import com.mobileharness.code.token.TokenUsageStore
import com.mobileharness.code.ui.AppStrings
import com.mobileharness.code.vps.RemoteHostResult
import com.mobileharness.code.vps.RemotePlan
import com.mobileharness.code.vps.RemoteToolHost
import com.mobileharness.code.voice.LiveExchange
import com.mobileharness.code.voice.LiveMode
import com.mobileharness.code.voice.LiveModeAccess
import org.json.JSONObject
import java.io.File

/** Answer from the assistant: final text plus an optional chain-of-thought excerpt and pending plan. */
data class SidekickResult(
    val text: String,
    val reasoning: String? = null,
    /** Set when the assistant submitted a remote plan that now needs the user's approval. */
    val pendingRemotePlan: RemotePlan? = null,
)

/**
 * Backend for the in-app "Sidekick" assistant. It answers questions, helps optimize prompts and
 * runs bounded background research using the provider the user already configured for their
 * coding agent — or an independent, more powerful model when the user opted into one.
 *
 * The engine never stores a key: it reads the same encrypted [ApiKeyVault] entry for the selected
 * provider kind, and it falls back to a short guidance message when the configured provider is
 * OAuth-only (Claude subscription) or has no API key.
 */
class SidekickEngine(
    context: Context,
    /** When present, the assistant can inspect and (via approved plans) administer remote VPS servers. */
    private val remoteHost: RemoteToolHost? = null,
) {
    private val appContext = context.applicationContext
    private val preferences = AppPreferences(appContext)
    private val vault = ApiKeyVault(appContext)
    private val client = ProviderApiClient(appContext)
    private val mcpClient = McpClient()
    private val usageStore = TokenUsageStore(File(appContext.filesDir, "token"))

    /** Resolves the profile the assistant should use, honoring the independent-model opt-in. */
    fun resolveProfile(): ProviderProfile {
        val fallback = preferences.loadProvider(vault)
        return if (preferences.sidekickUseCustomProvider) {
            preferences.loadSidekickProvider(vault, fallback)
        } else {
            fallback
        }
    }

    suspend fun ask(
        question: String,
        images: List<SidekickImage> = emptyList(),
        files: List<SidekickFile> = emptyList(),
    ): SidekickResult {
        val userMessage = SidekickInput.buildUserMessage(question, files)
        val basePrompt = withSkillsInstruction(withLanguageInstruction(augmentedSystemPrompt(question), question))
        val mcpServers = preferences.loadMcpServers().filter { it.enabled }
        val vpsTools = remoteAgentTools()
        val tools = enabledTools(mcpServers) + builtinTools() + vpsTools
        val systemPrompt = if (vpsTools.isEmpty()) basePrompt else withVpsInstruction(basePrompt)
        return if (tools.isEmpty()) {
            complete(
                systemPrompt = systemPrompt,
                userMessage = userMessage,
                images = images,
            )
        } else {
            askWithTools(systemPrompt, userMessage, images, tools, mcpServers)
        }
    }

    /**
     * The assistant's base system prompt, optionally augmented with the most relevant passages
     * from the user's document base (Faza 4 RAG). Retrieval is local, keyword-based and fail-closed:
     * an empty or disabled document base leaves the prompt unchanged.
     */
    private fun augmentedSystemPrompt(question: String): String {
        val context = ragContext(question)
        return if (context.isBlank()) SYSTEM_PROMPT else "$SYSTEM_PROMPT\n\n$context"
    }

    /**
     * Appends the persisted language choice as a system-prompt instruction. The assistant then
     * replies in the selected language (or, in Auto mode, follows the detected user language).
     * Fail-closed: an unknown/corrupt stored value normalizes to Auto, so it can never produce a
     * malformed instruction.
     */
    private fun withLanguageInstruction(prompt: String, userText: String? = null): String {
        val instruction = SidekickLanguage.responseInstruction(preferences.sidekickLanguage, userText)
        return if (instruction.isBlank()) prompt else "$prompt\n\n$instruction"
    }

    /**
     * Appends the opt-in skill instructions when the skill system is enabled — both the legacy
     * curated skills and the installed SKILL.md skills, which previously never reached any prompt.
     * Fail-closed: every block is blank unless the feature is on and at least one valid skill is on.
     */
    private fun withSkillsInstruction(prompt: String): String {
        if (!preferences.skillsEnabled) return prompt
        val legacy = SkillPolicy.buildInstructionBlock(preferences.loadSkills())
        val installed = runCatching {
            SkillPolicy.buildInstalledInstructionBlock(preferences.loadInstalledSkills(), featureEnabled = true)
        }.getOrDefault("")
        val block = legacy + installed
        return if (block.isBlank()) prompt else prompt + block
    }

    /** Retrieves a bounded, relevance-ranked context string from the saved document base. */
    private fun ragContext(question: String): String {
        if (!preferences.ragEnabled) return ""
        val documents = preferences.loadRagDocuments()
        if (documents.isEmpty()) return ""
        val eco = preferences.ecoModeEnabled
        val chunks = RagIndex.retrieve(
            query = question,
            documents = documents,
            topK = if (eco) 2 else RagIndex.DEFAULT_TOP_K,
            maxChars = if (eco) 2_000 else RagIndex.MAX_RETRIEVED_CHARS,
        )
        return RagIndex.buildContext(chunks)
    }

    /**
     * Hands-free Live Mode turn: answers with the Live Mode planning prompt for the chosen access
     * level, carrying the rolling conversation transcript as context. Reuses [complete] so provider
     * resolution, fallback, budgets and token recording all behave exactly like a normal ask.
     */
    suspend fun liveAsk(
        access: LiveModeAccess,
        history: List<LiveExchange>,
        question: String,
    ): SidekickResult = complete(
        systemPrompt = withLanguageInstruction(LiveMode.systemPrompt(access), question),
        userMessage = LiveMode.requestFor(access, history, question),
    )

    suspend fun optimizePrompt(draft: String): SidekickResult =
        complete(
            systemPrompt = withLanguageInstruction(PROMPT_ADVISOR_PROMPT, draft),
            userMessage = draft.trim(),
        )

    suspend fun research(question: String): SidekickResult {
        val rawSources = preferences.sidekickResearchSources
        if (!preferences.sidekickBackgroundResearch) {
            return SidekickResult(AppStrings.get(appContext, R.string.sidekick_research_disabled))
        }
        val sources = SidekickResearch.parseSources(rawSources)
        if (sources.isEmpty()) {
            return SidekickResult(AppStrings.get(appContext, R.string.sidekick_research_no_sources))
        }
        val eco = preferences.ecoModeEnabled
        val context = SidekickResearch.gatherContext(
            sources,
            maxFiles = EcoMode.researchFileLimit(eco),
            maxTotalBytes = EcoMode.researchByteLimit(eco),
        )
        val userMessage = buildString {
            append("Question: ").append(question.trim()).append('\n')
            append("Allowed sources: ").append(
                sources.joinToString(", ") { it.value },
            ).append('\n')
            append("Context found:\n").append(context.ifBlank { "(nothing readable was found)" })
        }
        return complete(systemPrompt = withLanguageInstruction(RESEARCH_PROMPT, question), userMessage = userMessage)
    }

    /** Resolves the local model config from preferences, applying the default model name when blank. */
    private fun localModelConfig(): LocalModelConfig =
        LocalModelConfig(
            enabled = preferences.localModelEnabled,
            baseUrl = preferences.localModelBaseUrl.ifBlank { LocalModelConfig.DEFAULT_BASE_URL },
            model = preferences.localModelName.ifBlank { LocalModelConfig.DEFAULT_MODEL },
        )

    /** Tools discovered (and cached by "Test & List Tools") for the enabled MCP servers. */
    private fun enabledTools(servers: List<McpServerConfig>): List<McpTool> =
        servers.flatMap { McpToolRegistry.get(it.id) }.distinctBy { it.name }

    /** The built-in read-only workspace tools, offered only when the user opted in. */
    private fun builtinTools(): List<McpTool> =
        if (preferences.workspaceToolsEnabled) BuiltinTools.catalog() else emptyList()

    /** Remote VPS tools, exposed only when a host is present and at least one server is configured. */
    private fun remoteAgentTools(): List<McpTool> {
        val host = remoteHost ?: return emptyList()
        if (host.servers().isEmpty()) return emptyList()
        return host.agentTools().map { McpTool(it.name, it.description, it.inputSchema) }
    }

    /** Appends the VPS-admin instruction (server registry + plan-first rule) when servers exist. */
    private fun withVpsInstruction(prompt: String): String {
        val host = remoteHost ?: return prompt
        val servers = host.servers()
        if (servers.isEmpty()) return prompt
        val serverLines = servers.joinToString("\n") { "- ${it.name} (id: ${it.profileId}, ${it.host})" }
        return "$prompt\n\nYou can administer the user's Linux VPS servers. Available servers:\n" +
            "$serverLines\nUse the read-only tools (ssh_inventory, ssh_read, ssh_logs) to inspect a server " +
            "before acting. To make any change, submit a plan with vps_submit_plan; the user approves it " +
            "before anything runs. Never invent server facts — inspect first."
    }

    /** Sandbox root for the built-in workspace tools: the app-private workspaces directory. */
    private fun workspaceRoot(): File = File(appContext.filesDir, "workspaces")

    /** Finds the enabled server that owns [tool], or null. */
    private fun serverForTool(
        servers: List<McpServerConfig>,
        tool: McpTool,
    ): McpServerConfig? = servers.firstOrNull { server ->
        McpToolRegistry.get(server.id).any { it.name == tool.name }
    }

    /**
     * Bounded tool loop for the Sidekick assistant. The model may emit a fenced ```tool request;
     * results are fed back so it can run several read-only inspections before answering. Remote VPS
     * tools may loop over multiple read-only probes and end by submitting a plan (returned as
     * [SidekickResult.pendingRemotePlan]) or by writing a final answer. Built-in workspace tools and
     * MCP tools keep their single-shot behavior; mutating tools are held for confirmation (fail-closed).
     */
    private suspend fun askWithTools(
        baseSystemPrompt: String,
        userMessage: String,
        images: List<SidekickImage>,
        tools: List<McpTool>,
        servers: List<McpServerConfig>,
    ): SidekickResult {
        val ecoEnabled = preferences.ecoModeEnabled
        val systemPrompt = toolAwareSystemPrompt(baseSystemPrompt, tools)
        val hasVps = remoteHost?.servers()?.isNotEmpty() == true
        val maxRounds = if (hasVps) REMOTE_MAX_TOOL_ROUNDS else McpPolicy.MAX_TOOL_ROUNDS

        var conversation = userMessage
        repeat(maxRounds) {
            val result = complete(systemPrompt, conversation, images)
            val request = McpToolCallParser.parse(result.text) ?: return result
            val tool = tools.firstOrNull { it.name == request.toolName }
            if (tool == null) {
                val unknown = "Tool \"${request.toolName}\" is not available. Available tools: " +
                    tools.joinToString(", ") { it.name } + "."
                return complete(systemPrompt, unknown)
            }

            // Remote VPS tools: read-only tools loop, a submitted plan stops the turn for approval.
            if (remoteHost != null && remoteHost.agentTools().any { it.name == request.toolName }) {
                when (val outcome = remoteHost.run(request.toolName, request.arguments)) {
                    is RemoteHostResult.PlanPending -> {
                        return SidekickResult(
                            text = outcome.summary,
                            pendingRemotePlan = outcome.plan,
                        )
                    }
                    is RemoteHostResult.ToolOutput -> {
                        conversation = appendToolResult(conversation, request.toolName, outcome.text)
                        return@repeat
                    }
                }
            }

            if (BuiltinTools.isBuiltin(tool.name)) {
                return runBuiltinTool(systemPrompt, conversation, images, tool, request.arguments, ecoEnabled)
            }
            val server = serverForTool(servers, tool)
                ?: return SidekickResult("Tool \"${tool.name}\" is not available from any enabled MCP server.")
            val argumentsJson = request.arguments.toString()
            when (val decision = McpToolGuard.decide(tool, server, argumentsJson, McpPolicy.maxInputChars(ecoEnabled))) {
                is McpToolGuard.Decision.Blocked -> {
                    McpToolLog.record(McpToolLogEntry(now(), server.name, tool.name, McpToolStage.BLOCKED, decision.reason))
                    return SidekickResult("Tool \"${tool.name}\" was blocked: ${decision.reason}")
                }
                is McpToolGuard.Decision.NeedsConfirmation -> {
                    McpToolLog.record(McpToolLogEntry(now(), server.name, tool.name, McpToolStage.NEEDS_CONFIRMATION, decision.reason))
                    return SidekickResult(
                        "Tool \"${tool.name}\" needs your approval before it can run (${decision.reason}). " +
                            "Adjust the confirmation mode in Settings → Assistant → MCP Servers, or use a read-only tool.",
                    )
                }
                McpToolGuard.Decision.Approved -> Unit
            }
            McpToolLog.record(McpToolLogEntry(now(), server.name, tool.name, McpToolStage.CALL, null))
            when (val callResult = mcpClient.callTool(server, tool, request.arguments, ecoEnabled)) {
                is McpCallResult.Success -> {
                    McpToolLog.record(McpToolLogEntry(now(), server.name, tool.name, McpToolStage.SUCCESS, "${callResult.text.length} chars"))
                    val followUp = buildString {
                        append("Tool result for ").append(tool.name).append(":\n")
                        append(callResult.text.ifBlank { "(empty result)" })
                        append("\n\nAnswer the user's request using the tool result above.\nOriginal request:\n")
                        append(conversation)
                    }
                    return complete(systemPrompt, followUp, images)
                }
                is McpCallResult.Failure -> {
                    McpToolLog.record(McpToolLogEntry(now(), server.name, tool.name, McpToolStage.ERROR, callResult.message))
                    return SidekickResult("Tool \"${tool.name}\" failed: ${callResult.message}")
                }
            }
        }
        return SidekickResult(AppStrings.get(appContext, R.string.sidekick_mcp_tool_limit))
    }

    /** Appends a tool result to the running conversation so the model can continue from it. */
    private fun appendToolResult(conversation: String, toolName: String, resultText: String): String = buildString {
        append(conversation)
        append("\n\nTool result for ").append(toolName).append(":\n")
        append(resultText.ifBlank { "(empty result)" })
        append("\n\nContinue. If you need more information, call another tool; otherwise write your final answer to the user's original request.")
    }

    /**
     * Executes a built-in, read-only workspace tool in-process. Input is size-capped; the tool is
     * always read-only and confined to the workspace root by the path guard. Results feed back to
     * the model exactly like an MCP tool result.
     */
    private suspend fun runBuiltinTool(
        systemPrompt: String,
        userMessage: String,
        images: List<SidekickImage>,
        tool: McpTool,
        arguments: JSONObject,
        ecoEnabled: Boolean,
    ): SidekickResult {
        val argumentsJson = arguments.toString()
        if (argumentsJson.length > McpPolicy.maxInputChars(ecoEnabled)) {
            McpToolLog.record(McpToolLogEntry(now(), BuiltinTools.SERVER_ID, tool.name, McpToolStage.BLOCKED, "input over size limit"))
            return SidekickResult("Tool \"${tool.name}\" was blocked: input over the size limit.")
        }
        McpToolLog.record(McpToolLogEntry(now(), BuiltinTools.SERVER_ID, tool.name, McpToolStage.CALL, null))
        return when (val outcome = BuiltinTools.execute(tool.name, workspaceRoot(), arguments, ecoEnabled)) {
            is BuiltinTools.Result.Success -> {
                McpToolLog.record(McpToolLogEntry(now(), BuiltinTools.SERVER_ID, tool.name, McpToolStage.SUCCESS, "${outcome.text.length} chars"))
                val followUp = buildString {
                    append("Tool result for ").append(tool.name).append(":\n")
                    append(outcome.text.ifBlank { "(empty result)" })
                    append("\n\nAnswer the user's request using the tool result above.\nOriginal request:\n")
                    append(userMessage)
                }
                complete(systemPrompt, followUp, images)
            }
            is BuiltinTools.Result.Failure -> {
                McpToolLog.record(McpToolLogEntry(now(), BuiltinTools.SERVER_ID, tool.name, McpToolStage.ERROR, outcome.message))
                SidekickResult("Tool \"${tool.name}\" failed: ${outcome.message}")
            }
        }
    }

    private fun toolAwareSystemPrompt(baseSystemPrompt: String, tools: List<McpTool>): String = buildString {
        append(baseSystemPrompt)
        append("\n\nYou may optionally use one of these tools. To invoke a tool, reply with ONLY a fenced block:\n")
        append("```tool\n{\"tool\":\"<name>\",\"arguments\":{...}}\n```\n")
        append("You will receive the tool result and then write the final answer.\n")
        tools.forEach { tool ->
            append("- ").append(tool.name).append(": ")
                .append(tool.description.ifBlank { "no description" }.take(200))
                .append('\n')
        }
    }

    private fun now(): Long = System.currentTimeMillis()

    private suspend fun complete(
        systemPrompt: String,
        userMessage: String,
        images: List<SidekickImage> = emptyList(),
    ): SidekickResult {
        val profile = resolveProfile()
        if (profile.kind == ProviderKind.CLAUDE) {
            return SidekickResult(AppStrings.get(appContext, R.string.sidekick_requires_key))
        }
        val key = vault.get(profile.keyId)
        if (key.isNullOrBlank()) {
            return SidekickResult(AppStrings.get(appContext, R.string.sidekick_requires_key))
        }

        budgetGuardBlocked(profile.providerId, profile.model)?.let { return SidekickResult(it) }

        val ecoEnabled = preferences.ecoModeEnabled
        val maxTokensPerCall = EcoMode.recommendedMaxTokens(ecoEnabled)
        val authType = AiProviderCatalog.authTypeFor(profile.providerId)
        val local = localModelConfig()
        val optimizerConfig = preferences.tokenOptimizationConfig
        val primaryProvider = AiProviderCatalog.byId(profile.providerId)
        val cacheEnabled = primaryProvider != null &&
            TokenOptimizer.mayCache(optimizerConfig, primaryProvider, profile.model)
        val routes = buildSidekickRoutes(
            primaryModel = profile.model,
            fallbackEnabled = preferences.sidekickFallbackEnabled,
            fallbackModel = preferences.sidekickFallbackModel,
            local = local,
        )
        // A small, self-documenting cap bounds the fallback loop: up to 4 attempts and a token
        // ceiling of four times the per-call budget. On exhaustion the chain halts fail-closed.
        val budget = RouteBudget(maxRequests = 4, maxTokens = maxTokensPerCall.toLong() * 4L)
        val chain = FallbackChain(
            routes = routes,
            budget = budget,
            mutating = false,
            ecoEnabled = ecoEnabled,
            onEvent = { event ->
                RouteLog.record(
                    RouteLogEntry(
                        timestampMillis = System.currentTimeMillis(),
                        routeId = event.routeId,
                        model = event.model,
                        stage = event.stage,
                        detail = event.detail,
                    ),
                )
            },
        ).also { it.tokensPerAttempt = maxTokensPerCall.toLong() }

        var finalUsage = TokenUsage.ZERO
        var finalModel = profile.model
        val startMs = System.currentTimeMillis()
        return when (val outcome = chain.run { route ->
            val target = resolveSidekickRoute(route, profile, key, local)
            // Prompt caching applies to the Anthropic-family primary provider only; the local and
            // OpenAI-compatible routes ignore the flag inside the client.
            val routeCache = cacheEnabled && route.id == "primary"
            // DeepSeek thinking effort applies to the user's own DeepSeek provider only. Fallback
            // and local routes belong to other providers, so they must never receive it.
            val routeEffort = if (route.id == "primary" && profile.kind == ProviderKind.DEEPSEEK) {
                DeepSeekProvider.normalizeEffort(preferences.deepSeekReasoningEffort)
            } else {
                null
            }
            when (val result = client.complete(
                baseUrl = target.baseUrl,
                model = route.model,
                apiKey = target.apiKey,
                protocol = target.protocol,
                systemPrompt = systemPrompt,
                userMessage = userMessage,
                maxTokens = maxTokensPerCall,
                images = images.map { CompletionImage(it.mimeType, it.base64) },
                authType = authType,
                cacheEnabled = routeCache,
                reasoningEffort = routeEffort,
            )) {
                is ChatCompletion.Success -> {
                    finalUsage = result.usage
                    finalModel = route.model
                    RouteAttempt.Success(result.text, result.reasoning)
                }
                is ChatCompletion.Failure -> RouteAttempt.Failure(result.kind, result.message)
            }
        }) {
            is RouteOutcome.Success -> {
                recordUsage(
                    providerId = profile.providerId,
                    model = finalModel,
                    usage = finalUsage,
                    systemPrompt = systemPrompt,
                    userMessage = userMessage,
                    outputText = outcome.text,
                    latencyMillis = System.currentTimeMillis() - startMs,
                )
                SidekickResult(outcome.text, outcome.reasoning)
            }
            is RouteOutcome.Failure -> when (outcome.kind) {
                CompletionFailureKind.AUTH -> SidekickResult(outcome.message)
                else -> SidekickResult(
                    if (routes.size > 1 && outcome.routeId == routes.last().id) {
                        AppStrings.get(appContext, R.string.sidekick_fallback_exhausted, outcome.message)
                    } else {
                        outcome.message
                    },
                )
            }
        }
    }

    /**
     * Records one Sidekick completion into the Token & Cost Manager store. When the provider did
     * not meter usage ([usage] is empty), the entry is stored with a conservative char/4 estimate
     * and marked estimated so the UI never presents an estimate as a real meter reading.
     */
    private fun recordUsage(
        providerId: String,
        model: String,
        usage: TokenUsage,
        systemPrompt: String,
        userMessage: String,
        outputText: String,
        latencyMillis: Long? = null,
    ) {
        val estimated = usage.isEmpty
        val effectiveUsage = if (estimated) {
            TokenUsageEstimator.estimate(systemPrompt + "\n" + userMessage, outputText)
        } else usage
        usageStore.record(
            TokenUsageEntry(
                timestampMillis = System.currentTimeMillis(),
                providerId = providerId,
                model = model,
                agent = "sidekick",
                usage = effectiveUsage,
                tokensEstimated = estimated,
                latencyMillis = latencyMillis,
            ),
        )
    }

    /**
     * Returns an error message when the user explicitly opted into STOP_NEW_REQUESTS and a configured
     * budget window (daily/weekly/monthly) is reached, otherwise null. It is fail-safe: without the
     * opt-in it never blocks, and it only ever considers metered/estimated spend already recorded
     * locally — never a fabricated figure.
     */
    private fun budgetGuardBlocked(providerId: String, model: String): String? {
        val config = preferences.tokenBudget
        if (config.reachedAction != BudgetReachedAction.STOP_NEW_REQUESTS) return null
        val overrides = preferences.tokenPricingOverrides
        val pricingFor: (String, String) -> ModelPricing? = { pid, m -> TokenCalculator.resolvePricing(pid, m, overrides) }
        val entries = usageStore.load()
        val now = System.currentTimeMillis()
        val daily = TokenSavings.totals(entries.filter { it.timestampMillis >= now - 86_400_000L }, pricingFor).totalCost ?: 0.0
        val weekly = TokenSavings.totals(entries.filter { it.timestampMillis >= now - 7 * 86_400_000L }, pricingFor).totalCost ?: 0.0
        val monthly = TokenSavings.totals(entries.filter { it.timestampMillis >= now - 30 * 86_400_000L }, pricingFor).totalCost ?: 0.0
        val perProviderSpend = TokenSavings.totals(entries.filter { it.providerId == providerId }, pricingFor).totalCost ?: 0.0
        val perModelSpend = TokenSavings.totals(entries.filter { it.model == model }, pricingFor).totalCost ?: 0.0
        val perAgentSpend = TokenSavings.totals(entries.filter { it.agent == "sidekick" }, pricingFor).totalCost ?: 0.0
        val status = BudgetPolicy.evaluate(
            config = config,
            dailySpend = daily,
            weeklySpend = weekly,
            monthlySpend = monthly,
            perProviderSpend = perProviderSpend,
            perModelSpend = perModelSpend,
            perAgentSpend = perAgentSpend,
            providerId = providerId,
            model = model,
            agent = "sidekick",
        )
        return if (BudgetPolicy.shouldBlock(status, config.reachedAction)) {
            "Budget limit reached: new cost-bearing requests are paused. Adjust or reset your budget in Token & Cost Manager."
        } else null
    }

    private companion object {
        /** More generous round budget when VPS tools are in play (inspect → analyze → plan). */
        const val REMOTE_MAX_TOOL_ROUNDS = 6

        val SYSTEM_PROMPT = """
            You are the Mobile Harness Code assistant, a concise helper for an Android app that
            builds Android apps directly on the phone, runs coding agents (Claude Code, DeepSeek
            Harness, Antigravity), provides a Linux terminal (PRoot/Ubuntu), and encrypted backup.
            Answer the user's question briefly and accurately. Do not invent features. Keep
            answers under ~120 words unless asked for detail.
        """.trimIndent()

        val PROMPT_ADVISOR_PROMPT = """
            You are a prompt-engineering advisor for coding agents (Claude Code, DeepSeek Harness,
            Antigravity) that build software on an Android phone. The user will paste a prompt they
            intend to send to their coding agent. Rewrite it to be clearer, more specific and more
            effective: state the goal, constraints, desired output and acceptance criteria, and
            split ambiguous parts into smaller steps. Keep the same language as the input. Reply
            with the improved prompt only, followed by a short (2-3 bullet) list of what you changed
            and why.
        """.trimIndent()

        val RESEARCH_PROMPT = """
            You are a research assistant for a user building apps with an on-device coding agent.
            The user provides a question plus text gathered from directories and URLs they explicitly
            allowed. Answer using ONLY the provided context and your own general knowledge; clearly
            say when the provided context is insufficient. Do not fabricate citations. Keep the
            answer focused and under ~250 words unless detail is requested.
        """.trimIndent()
    }
}
