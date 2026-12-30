package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.a2a.A2aProviderInfo
import com.hereliesaz.geministrator.a2a.A2aWorkflowHost
import com.hereliesaz.geministrator.a2a.a2aProviderInfos
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import java.security.SecureRandom
import java.util.Base64

/**
 * What the A2A server reads of The Aive: the desktop app's, the headless engine's or the Android app's. [runtime] is null while there is
 * none; what is stored is read from [persistence], which on Android is there without a runtime.
 */
class RuntimeA2aHost(
    private val persistence: (() -> WorkflowPersistence)? = null,
    private val runtime: () -> ApplicationRuntime?,
) : A2aWorkflowHost {
    private fun stored(): WorkflowPersistence? = runtime()?.persistence ?: persistence?.invoke()

    override suspend fun run(runId: String): Pair<WorkflowRun, WorkflowDefinition?>? {
        val store = stored() ?: return null
        val run = store.runs.get(WorkflowRunId(runId)) ?: return null
        return run to store.definitions.get(run.workflowDefinitionId)
    }

    // Without a runtime nothing can launch yet; the queue waits for it, so not busy.
    override suspend fun busy(): Boolean = runtime()?.hasUnfinishedActiveRun() ?: false

    override suspend fun cancel(runId: String): Boolean = runtime()?.cancelActiveRun(WorkflowRunId(runId)) ?: false

    override suspend fun roles(): List<RoleDefinition> = stored()?.let { activeRoles(resolveRoleCollection(it.roles.all())) }.orEmpty()

    // The registry holds only the providers linked here. Id, name and capabilities, nothing else.
    override suspend fun providers(): List<A2aProviderInfo> = runtime()?.providerRegistry?.a2aProviderInfos().orEmpty()
}

private val tokenRandom = SecureRandom()

/** A bearer token for a server of The Aive: 32 random bytes, base64url without padding. */
fun newBearerToken(): String {
    val bytes = ByteArray(32).also(tokenRandom::nextBytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
