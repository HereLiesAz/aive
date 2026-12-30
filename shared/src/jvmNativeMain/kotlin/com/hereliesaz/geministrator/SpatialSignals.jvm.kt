package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.WorkflowEvent
import uniffi.aive_ffi.RunFactsRecord
import uniffi.aive_ffi.SignalArtifactRecord
import uniffi.aive_ffi.SignalEpisodeRecord
import uniffi.aive_ffi.SignalFinishRecord
import uniffi.aive_ffi.SignalMemoryRecord
import uniffi.aive_ffi.SignalNoteRecord
import uniffi.aive_ffi.SignalReportRecord
import uniffi.aive_ffi.SignalTaskRecord
import uniffi.aive_ffi.SignalTaskState
import uniffi.aive_ffi.SwarmParse
import uniffi.aive_ffi.readRunSignals

/** Ids, times and flags only: no artifact's text and no note's title crosses. */
private fun runFacts(run: WorkflowRun, reports: List<ProviderUsageRecorded>, events: List<WorkflowEvent>, memory: RunMemory?): RunFactsRecord {
    val inputs = run.definitionSnapshot?.tasks.orEmpty().associate { it.id to it.dependsOn }
    return RunFactsRecord(
        tasks = run.taskRuns.map { (id, task) ->
            SignalTaskRecord(
                id = id.value, taskRun = task.id.value,
                state = when (task.status) {
                    TaskRunStatus.Ready -> SignalTaskState.READY
                    TaskRunStatus.Completed -> SignalTaskState.COMPLETED
                    else -> SignalTaskState.OTHER
                },
                provider = task.assignedProviderId?.value, session = task.providerRunId?.value,
                dependsOn = inputs[id].orEmpty().map { it.value },
                artifacts = task.artifacts.map { SignalArtifactRecord(it.id.value, it.taskRunId == task.id && !it.textContent.isNullOrBlank()) },
            )
        },
        reports = reports.filter { it.workflowRunId == run.id }.map {
            SignalReportRecord(
                task = it.taskDefinitionId.value, provider = it.providerId.value, session = it.providerRunId.value,
                atMillis = it.occurredAtEpochMillis, replayed = it.tokensAvoided != 0L,
                artifacts = it.deliveredArtifactIds.orEmpty().toList(), memory = it.deliveredMemoryAddresses.orEmpty().toList(),
            )
        },
        finishes = events.filterIsInstance<TaskCompleted>().filter { it.workflowRunId == run.id }
            .map { SignalFinishRecord(it.taskDefinitionId.value, it.occurredAtEpochMillis) },
        memory = memory?.let { read ->
            SignalMemoryRecord(
                read.episodes.map { SignalEpisodeRecord(it.id, it.taskRunId, it.queued) },
                read.made.map { SignalNoteRecord(it.id, it.createdAtEpochMillis, it.sources) },
            )
        },
    )
}

internal actual fun runSignals(
    run: WorkflowRun, reports: List<ProviderUsageRecorded>, events: List<WorkflowEvent>, memory: RunMemory?,
): RunSignals {
    NativeCore.require()
    val read = readRunSignals(runFacts(run, reports, events, memory))
    val released = read.memory.associate { TaskDefinitionId(it.task) to it.released.toSet() }
    return RunSignals(
        uses = read.uses.map { SporeUse(TaskDefinitionId(it.task), it.spore, it.atMillis) },
        pulses = read.pulses.map { TransferPulse(TaskDefinitionId(it.from), TaskDefinitionId(it.to), it.atMillis) },
        bursts = read.bursts.map { burst ->
            val task = TaskDefinitionId(burst.task)
            CompletionBurst(task, burst.atMillis, released[task].orEmpty())
        },
        parses = read.memory.associate {
            TaskDefinitionId(it.task) to when (it.parse) {
                SwarmParse.UNBANKED -> ContextParse.Unbanked
                SwarmParse.PARSING -> ContextParse.Parsing
                SwarmParse.PARSED -> ContextParse.Parsed
            }
        },
        released = released,
    )
}
