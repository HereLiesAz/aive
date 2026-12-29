package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.NativeCore
import kotlinx.serialization.json.Json
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.NativeReplayLedger
import uniffi.aive_ffi.ReplayFormationRecord
import uniffi.aive_ffi.ReplayLedgerOp
import uniffi.aive_ffi.ReplayQueryRecord
import uniffi.aive_ffi.replayCatalogue
import uniffi.aive_ffi.replayEligibleHabits
import uniffi.aive_ffi.replayGeneralize
import uniffi.aive_ffi.replayInvokeRefs

/** The JSON the ledger's records cross as. */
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

/** Runs [block] on the ledger. What the file refuses is a [ReplayLedgerFailure], never an answer. */
private fun <T> ledgerCall(block: () -> T): T = try {
    block()
} catch (invalid: FfiException.ProcedureInvalid) {
    throw IllegalArgumentException(invalid.reason, invalid)
} catch (refused: FfiException.Memory) {
    throw ReplayLedgerFailure(refused.reason, refused)
}

internal class RustReplayLedger(val ledger: NativeReplayLedger) : NativeReplayLedgerHandle {
    override fun apply(op: NativeLedgerOp, formation: HabitFormationSettings): Boolean = ledgerCall {
        ledger.apply(
            when (op) {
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
            },
            formation.record(),
        )
    }

    override fun state(): ReplayLedgerState = ledgerCall { ledgerJson.decodeFromString(ReplayLedgerState.serializer(), ledger.state()) }

    override fun versions(id: String): List<ReplayVersionRecord> =
        ledgerCall { ledger.versions(id).map { ledgerJson.decodeFromString(ReplayVersionRecord.serializer(), it) } }

    override fun decide(query: ReplayQuery, allowed: Boolean, formation: HabitFormationSettings): ReplayDecision = ledgerCall {
        val answer = ledger.decide(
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
}

internal actual fun openReplayLedgerNatively(path: String?): NativeReplayLedgerHandle {
    NativeCore.require()
    return RustReplayLedger(ledgerCall { NativeReplayLedger.open(path) })
}

/** The ledger [this] as the text the pure calls read. */
internal fun ReplayLedgerState.body(): String = ledgerJson.encodeToString(ReplayLedgerState.serializer(), this)

private fun bodiesOf(traces: List<ProcedureTrace>): List<String> =
    traces.map { ledgerJson.encodeToString(ProcedureTrace.serializer(), it) }

internal actual fun eligibleHabitRefsNatively(traces: List<ProcedureTrace>, ledger: ReplayLedgerState, settings: HabitSettings): List<String> = native {
    replayEligibleHabits(bodiesOf(traces), settings.offerAtUses, ledger.body())
}

internal actual fun habitCatalogueNatively(traces: List<ProcedureTrace>, ledger: ReplayLedgerState, settings: HabitSettings): String? = native {
    replayCatalogue(bodiesOf(traces), settings.offerAtUses, ledger.body())
}

internal actual fun habitInvokeRefsNatively(text: String): List<String> = native { replayInvokeRefs(text) }
