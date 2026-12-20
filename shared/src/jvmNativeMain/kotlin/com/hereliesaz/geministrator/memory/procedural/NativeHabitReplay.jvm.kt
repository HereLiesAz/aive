package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.json.Json
import uniffi.aive_ffi.ReplayFormationRecord
import uniffi.aive_ffi.ReplayLedgerOp
import uniffi.aive_ffi.ReplayQueryRecord
import uniffi.aive_ffi.replayCatalogue
import uniffi.aive_ffi.replayDecide
import uniffi.aive_ffi.replayEligibleHabits
import uniffi.aive_ffi.replayGeneralize
import uniffi.aive_ffi.replayInvokeRefs
import uniffi.aive_ffi.replayLedgerApply

/** The JSON the ledger stores with: [HabitReplayLedger]'s codec, which Rust's bodies are proved equal to. */
private val ledgerJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun HabitFormationSettings.record() = ReplayFormationRecord(minRuns, minSkeletonShare, runsPerClass)

private fun runBody(run: ReplaySourceRun) = ledgerJson.encodeToString(ReplaySourceRun.serializer(), run)

private fun boundsBody(bounds: ReplayPermissions) = ledgerJson.encodeToString(ReplayPermissions.serializer(), bounds)

internal actual fun generalizeReplayNatively(runs: List<ReplaySourceRun>, minRuns: Int, minSkeletonShare: Double): ReplayGeneralization = native {
    val made = replayGeneralize(runs.map(::runBody), minRuns, minSkeletonShare)
    val template = made.template
    if (template != null) {
        ReplayGeneralization.Made(ledgerJson.decodeFromString(ReplayTemplate.serializer(), template))
    } else {
        ReplayGeneralization.Rejected(ReplayRejectionReason.valueOf(checkNotNull(made.reason)), made.detail)
    }
}

internal actual fun applyReplayLedgerNatively(ledger: String?, op: NativeLedgerOp, formation: HabitFormationSettings): NativeLedgerUpdate = native {
    val native = when (op) {
        is NativeLedgerOp.MarkSeen -> ReplayLedgerOp.MarkSeen(op.key)
        is NativeLedgerOp.RecordSource -> ReplayLedgerOp.RecordSource(runBody(op.run))
        is NativeLedgerOp.Revoke -> ReplayLedgerOp.Revoke(op.id)
        is NativeLedgerOp.Reinstate -> ReplayLedgerOp.Reinstate(op.id)
        is NativeLedgerOp.Rollback -> ReplayLedgerOp.Rollback(op.id, op.toVersion, op.atEpochMillis)
        is NativeLedgerOp.Decline -> ReplayLedgerOp.Decline(op.id, op.reason, op.atEpochMillis)
        is NativeLedgerOp.Bound -> ReplayLedgerOp.Bound(op.id, boundsBody(op.bounds))
        is NativeLedgerOp.RecordReplay -> ReplayLedgerOp.RecordReplay(op.id, op.tokensAvoided)
        is NativeLedgerOp.RecordMiss -> ReplayLedgerOp.RecordMiss(op.reference)
        is NativeLedgerOp.ApproveContinuedUse -> ReplayLedgerOp.ApproveContinuedUse(op.operation)
        is NativeLedgerOp.RevokeContinuedUse -> ReplayLedgerOp.RevokeContinuedUse(op.operation)
        is NativeLedgerOp.BoundOperation -> ReplayLedgerOp.BoundOperation(op.operation, boundsBody(op.bounds))
    }
    val update = replayLedgerApply(ledger, native, formation.record())
    NativeLedgerUpdate(update.ledger, update.unreadable, update.accepted)
}

internal actual fun decideReplayNatively(ledger: String?, query: ReplayQuery, allowed: Boolean, formation: HabitFormationSettings): ReplayDecision = native {
    val answer = replayDecide(
        ledger,
        formation.record(),
        allowed,
        ReplayQueryRecord(
            roleId = query.roleId,
            inputs = ledgerJson.encodeToString(ReplayInputs.serializer(), query.inputs),
            requiredArtifactKinds = query.requiredArtifactKinds.toList(),
            constrained = query.constrained,
        ),
    )
    if (answer.replay) {
        ReplayDecision.Replay(
            ledgerJson.decodeFromString(ReplayHabit.serializer(), checkNotNull(answer.habit)),
            checkNotNull(answer.text),
        )
    } else {
        ReplayDecision.NotApplicable(checkNotNull(answer.reason))
    }
}

private fun bodiesOf(traces: List<ProcedureTrace>): List<String> =
    traces.map { ledgerJson.encodeToString(ProcedureTrace.serializer(), it) }

internal actual fun eligibleHabitRefsNatively(traces: List<ProcedureTrace>, ledger: String?, settings: HabitSettings): List<String> = native {
    replayEligibleHabits(bodiesOf(traces), settings.offerAtUses, settings.controlledPassesToConsolidate, ledger)
}

internal actual fun habitCatalogueNatively(traces: List<ProcedureTrace>, ledger: String?, settings: HabitSettings): String? = native {
    replayCatalogue(bodiesOf(traces), settings.offerAtUses, settings.controlledPassesToConsolidate, ledger)
}

internal actual fun habitInvokeRefsNatively(text: String): List<String> = native { replayInvokeRefs(text) }
