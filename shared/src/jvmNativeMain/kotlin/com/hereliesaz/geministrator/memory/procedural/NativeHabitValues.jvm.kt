package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.providers.ActionGate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import uniffi.aive_ffi.FormedHabitRecord
import uniffi.aive_ffi.FormedSequenceRecord
import uniffi.aive_ffi.HabitContrastRecord
import uniffi.aive_ffi.HabitEnvironmentRecord
import uniffi.aive_ffi.HabitFlagsRecord
import uniffi.aive_ffi.HabitOverrideRecord
import uniffi.aive_ffi.HabitSlotRecord
import uniffi.aive_ffi.HabitSlotValueRecord
import uniffi.aive_ffi.actionBodyFields
import uniffi.aive_ffi.cautionCandidates
import uniffi.aive_ffi.cautionRecognize
import uniffi.aive_ffi.habitValuesAggregate
import uniffi.aive_ffi.habitValuesCuesOf
import uniffi.aive_ffi.habitValuesEligible
import uniffi.aive_ffi.habitValuesSelect
import uniffi.aive_ffi.habitValuesSelectSequences
import uniffi.aive_ffi.habitValuesSequenceOperations
import uniffi.aive_ffi.habitValuesSequenceRef
import uniffi.aive_ffi.habitValuesStats

private val valueBodies = Json { encodeDefaults = true; ignoreUnknownKeys = false }

private fun HabitContrast.record() = HabitContrastRecord(signature = signature, completed = completed, turnedBack = turnedBack)

internal fun FormedHabit.record() = FormedHabitRecord(
    executorKind = executorKind,
    operation = operation,
    uses = uses,
    completedUses = completedUses,
    failedUses = failedUses,
    verifiedUses = verifiedUses,
    rejectedUses = rejectedUses,
    slots = slots.map { slot ->
        HabitSlotRecord(
            name = slot.name,
            kind = slot.type.name,
            values = slot.values.map {
                HabitSlotValueRecord(
                    value = it.value,
                    count = it.count,
                    firstSeenAtEpochMillis = it.firstSeenAtEpochMillis,
                    lastSeenAtEpochMillis = it.lastSeenAtEpochMillis,
                )
            },
        )
    },
    firstUsedAtEpochMillis = firstUsedAtEpochMillis,
    lastUsedAtEpochMillis = lastUsedAtEpochMillis,
    strength = strength.name,
    recentUses = recentUses,
    recentFailedUses = recentFailedUses,
    flags = HabitFlagsRecord(
        used = flags.used,
        handled = flags.handled,
        keeper = flags.keeper,
        newest = flags.newest.map { valueBodies.encodeToString(ProcedureTraceFlag.serializer(), it) },
    ),
    openContrasts = openContrasts.map { it.record() },
    contrastsBeforeDecline = contrastsBeforeDecline.map { it.record() },
    lastDeliberation = lastDeliberation?.let { valueBodies.encodeToString(ProcedureTraceDeliberation.serializer(), it) },
    habitOverride = habitOverride?.let {
        HabitOverrideRecord(
            author = it.author,
            text = it.text,
            alternative = it.alternative,
            alternativeOperation = it.alternativeOperation,
            atEpochMillis = it.atEpochMillis,
            usesSince = it.usesSince,
            alternativeUses = it.alternativeUses,
            alternativeCompletedUses = it.alternativeCompletedUses,
        )
    },
    environments = environments.map { HabitEnvironmentRecord(name = it.name, uses = it.uses) },
    verifiedUsesBeforeDecline = verifiedUsesBeforeDecline,
    lastDeclineAtEpochMillis = lastDeclineAtEpochMillis,
    keeperDeclines = keeperDeclines,
    usesSinceDecline = usesSinceDecline,
)

private fun FormedSequence.record() = FormedSequenceRecord(
    operations = operations,
    runs = runs,
    cleanRuns = cleanRuns,
    lastSeenAtEpochMillis = lastSeenAtEpochMillis,
    offered = offered,
)

internal actual fun habitValuesEligibleNatively(habits: List<FormedHabit>, ledger: ReplayLedgerState): List<Boolean> = native {
    habitValuesEligible(habits.map { it.record() }, ledger.body())
}

internal actual fun habitValuesAggregateNatively(members: List<FormedHabit>, operation: String): FormedHabit = native {
    habitValuesAggregate(members.map { it.record() }, operation).habit()
}

internal actual fun habitValuesSelectNatively(habits: List<FormedHabit>, objective: String): List<HabitOffer> = native {
    habitValuesSelect(habits.map { it.record() }, objective).map { HabitOffer(habits[it.index], it.matchedCues) }
}

internal actual fun habitValuesSelectSequencesNatively(sequences: List<FormedSequence>, objective: String): List<FormedSequence> = native {
    habitValuesSelectSequences(sequences.map { it.record() }, objective).map { sequences[it] }
}

internal actual fun habitCuesOfNatively(operation: String): List<String> = native { habitValuesCuesOf(operation) }

internal actual fun habitStatsNatively(habits: List<FormedHabit>, sequences: List<FormedSequence>): HabitOffers.Stats = native {
    val s = habitValuesStats(habits.map { it.record() }, sequences.map { it.record() })
    HabitOffers.Stats(
        habits = s.habits, offered = s.offered, uses = s.uses, failedUses = s.failedUses, flagsUsed = s.flagsUsed,
        flagsHandled = s.flagsHandled, flagsKeeper = s.flagsKeeper, openContrastsUnanswered = s.openContrastsUnanswered,
        overrides = s.overrides, sequences = s.sequences,
    )
}

internal actual fun recognizeCautionsNatively(text: String, cues: List<String>): List<String> = native { cautionRecognize(text, cues) }

internal actual fun cautionCandidatesNatively(text: String, cues: List<String>): List<String> = native { cautionCandidates(text, cues) }

internal actual fun sequenceRefNatively(operations: List<String>): String = native { habitValuesSequenceRef(operations) }

internal actual fun sequenceOperationsNatively(reference: String): List<String>? = native { habitValuesSequenceOperations(reference) }

internal actual fun actionBodyReadNatively(source: String): NativeBodyRead? = native {
    actionBodyFields(source)?.let {
        NativeBodyRead(
            body = ActionBody(
                operation = it.operation,
                args = valueBodies.decodeFromString(JsonObject.serializer(), it.args),
                gate = ActionGate.valueOf(it.gate),
                effectHint = it.effectHint,
            ),
            source = it.source,
            address = it.address,
            frame = it.frame,
            sensitive = it.sensitive,
        )
    }
}
