package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.workflow.HALL_MONITOR_REPORT_ID_METADATA
import com.hereliesaz.geministrator.workflow.HALL_MONITOR_REVIEW_VERDICT_METADATA
import kotlinx.serialization.Serializable

/* What the queen's Nanny rules (`rust/crates/aive-queen`, module `nanny`) read of a swarm and a run. */

@Serializable
internal data class NannyStep(val id: String, val name: String, val roleId: String?, val templateId: String?)

/** An artifact without its text. */
@Serializable
internal data class NannyArtifact(val id: String, val kind: String, val createdAt: Long, val reportId: String?, val verdict: String?)

@Serializable
internal data class NannyTaskRun(
    val taskId: String,
    val role: String?,
    val status: String,
    val artifacts: List<NannyArtifact>,
    val attempt: Int,
    val blockingCode: String?,
    val tokens: Long,
)

@Serializable
internal data class NannyRun(val id: String, val status: String, val frozen: Boolean, val taskRuns: List<NannyTaskRun>)

@Serializable
internal data class NannyScene(val steps: List<NannyStep>, val run: NannyRun)

internal fun WorkflowDefinition.nannySteps(): List<NannyStep> =
    tasks.map { NannyStep(it.id.value, it.name, it.roleId?.value, it.contract?.template?.id) }

internal fun WorkflowRun.nannyRun(): NannyRun = NannyRun(
    id = id.value,
    status = status.name,
    frozen = globalPause != null,
    taskRuns = taskRuns.map { (taskId, taskRun) ->
        NannyTaskRun(
            taskId = taskId.value,
            role = taskRun.assignedRoleId?.value,
            status = taskRun.status.name,
            artifacts = taskRun.artifacts.map {
                NannyArtifact(
                    id = it.id.value,
                    kind = it.kind.name,
                    createdAt = it.createdAtEpochMillis,
                    reportId = it.metadata[HALL_MONITOR_REPORT_ID_METADATA],
                    verdict = it.metadata[HALL_MONITOR_REVIEW_VERDICT_METADATA],
                )
            },
            attempt = taskRun.attempt,
            blockingCode = taskRun.blockingReason?.code,
            tokens = taskRun.usage?.totalTokens ?: 0L,
        )
    },
)

internal fun nannyScene(definition: WorkflowDefinition, run: WorkflowRun): NannyScene =
    NannyScene(definition.nannySteps(), run.nannyRun())
