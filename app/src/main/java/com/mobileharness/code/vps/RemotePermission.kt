package com.mobileharness.code.vps

import com.mobileharness.code.permission.PermissionController
import com.mobileharness.code.permission.PermissionDecision
import com.mobileharness.code.permission.PermissionRequest
import com.mobileharness.code.permission.PermissionSubject

/**
 * Bridges the remote-tool authorization model onto the app's central
 * [com.mobileharness.code.permission.PermissionController].
 *
 * A remote action is normalized to a [PermissionRequest] with subject [PermissionSubject.REMOTE]
 * and subjectId = the server's profile id, so grants/denies are isolated per server. Destructive
 * and secret-touching actions are classified by the central policy (fail-closed); the plan/tool
 * layer simply forwards the decision.
 */
object RemotePermission {

    fun toRequest(request: RemoteAuthorizationRequest): PermissionRequest = PermissionRequest(
        subject = PermissionSubject.REMOTE,
        subjectId = request.profileId,
        operation = request.toolName,
        mutating = request.mutating,
        destructive = request.destructive,
        destinationHost = null,
    )

    /**
     * Produces the [RemoteTools.execute] authorize callback bound to the singleton controller.
     * When the controller has not been initialized (tests / edge cases) it fails closed.
     */
    fun authorize(): (RemoteAuthorizationRequest) -> RemoteAuthorization = { request ->
        if (!PermissionController.isInitialized()) {
            RemoteAuthorization.Denied("Permission system is not ready.")
        } else {
            when (val decision = PermissionController.decide(toRequest(request))) {
                is PermissionDecision.Allowed -> RemoteAuthorization.Allowed
                is PermissionDecision.Denied -> RemoteAuthorization.Denied(decision.reason.name)
                is PermissionDecision.NeedsApproval -> RemoteAuthorization.Denied(decision.reason)
            }
        }
    }
}
