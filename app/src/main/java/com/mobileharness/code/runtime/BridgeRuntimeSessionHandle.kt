package com.mobileharness.code.runtime

import com.mobileharness.code.model.ChatMessage
import com.mobileharness.code.model.Project
import com.mobileharness.code.model.ProviderProfile
import com.mobileharness.code.model.RuntimeEvent
import com.mobileharness.code.model.ToolRequest
import com.mobileharness.code.orchestration.RuntimeSessionHandle
import kotlinx.coroutines.flow.Flow

/**
 * Adapts the existing [RuntimeBridge] to the orchestrator's [RuntimeSessionHandle] seam.
 *
 * This is the only place where the pure orchestration package meets the Android runtime: it binds
 * one already-resolved project, provider and prompt to the bridge's own launch/stop/approval calls.
 * No permission, provider or workspace logic is duplicated here — every call is forwarded to the
 * existing bridge method.
 */
class BridgeRuntimeSessionHandle(
    private val runtime: RuntimeBridge,
    private val project: Project,
    private val provider: ProviderProfile,
    private val prompt: String,
    private val history: List<ChatMessage> = emptyList(),
) : RuntimeSessionHandle {
    override val events: Flow<RuntimeEvent> get() = runtime.events

    override suspend fun start() {
        runtime.startSession(project.id, project.slug, project.kind, prompt, history, provider)
    }

    override suspend fun stop() {
        runtime.stopActiveSession()
    }

    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {
        runtime.respondToApproval(request, approved)
    }
}
