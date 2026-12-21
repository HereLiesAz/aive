package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.events.UiEventRecorded
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.ReplayEventView
import uniffi.aive_ffi.ReplayRunStatus
import uniffi.aive_ffi.ReplayTaskStatus
import uniffi.aive_ffi.UiRecordView
import uniffi.aive_ffi.replayRunAt as replayRunAtNative
import uniffi.aive_ffi.runActivity as runActivityNative

private fun ReplayFacts.view() = ReplayEventView(
    kind = kind,
    task = task,
    role = role,
    attempt = attempt.toUInt(),
    artifact = artifact,
    reason = reason,
    tokens = tokens.toULong(),
    memory = memory,
)

internal actual fun replayCore(facts: List<ReplayFacts>, ui: List<UiEventRecorded>, tick: Long): ReplayCore {
    NativeCore.require()
    val views = ui.map { UiRecordView(it.seq.toULong(), it.tick.toULong(), it.kind, it.payloadJson, it.x, it.y) }
    val state = try {
        replayRunAtNative(facts.map { it.view() }, views, tick.toULong())
    } catch (refused: FfiException.Run) {
        throw IllegalArgumentException(refused.reason, refused)
    }
    return ReplayCore(
        tick = state.tick.toLong(),
        run = when (state.run) {
            ReplayRunStatus.RUNNING -> ReplayRunState.Running
            ReplayRunStatus.COMPLETED -> ReplayRunState.Completed
            ReplayRunStatus.FAILED -> ReplayRunState.Failed
            ReplayRunStatus.CANCELLED -> ReplayRunState.Cancelled
        },
        runReason = state.runReason,
        tasks = state.tasks.map {
            ReplayTask(it.task, it.status.state(), it.attempt.toInt(), it.role, it.artifacts, it.reason, it.tokens.toLong())
        },
        tokens = state.tokens.toLong(),
        memory = state.memory,
        uiSeqs = state.ui.map { it.seq.toLong() },
    )
}

internal actual fun activityCore(facts: List<ReplayFacts>, buckets: Int): List<Long> {
    NativeCore.require()
    return runActivityNative(facts.map { it.view() }, buckets.toUInt()).map { it.toLong() }
}

private fun ReplayTaskStatus.state(): ReplayTaskState = when (this) {
    ReplayTaskStatus.PENDING -> ReplayTaskState.Pending
    ReplayTaskStatus.READY -> ReplayTaskState.Ready
    ReplayTaskStatus.RUNNING -> ReplayTaskState.Running
    ReplayTaskStatus.RETRYING -> ReplayTaskState.Retrying
    ReplayTaskStatus.AWAITING_HUMAN -> ReplayTaskState.AwaitingHuman
    ReplayTaskStatus.COMPLETED -> ReplayTaskState.Completed
    ReplayTaskStatus.FAILED -> ReplayTaskState.Failed
    ReplayTaskStatus.CANCELLED -> ReplayTaskState.Cancelled
}
