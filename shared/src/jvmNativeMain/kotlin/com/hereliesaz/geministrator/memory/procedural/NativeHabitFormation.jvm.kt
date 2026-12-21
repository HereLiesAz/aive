package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.json.Json
import uniffi.aive_ffi.FormedHabitRecord
import uniffi.aive_ffi.FormedSequenceRecord
import uniffi.aive_ffi.HabitContrastRecord
import uniffi.aive_ffi.habitDescriptions
import uniffi.aive_ffi.habitOfferText
import uniffi.aive_ffi.OperationFrame
import uniffi.aive_ffi.habitSequencesForm
import uniffi.aive_ffi.habitSlottedSequencesForm
import uniffi.aive_ffi.habitsForm

/** The JSON the receipts are stored with: the codec the Rust store reads and writes with, which Rust's receipt bodies are proved equal to. */
private val receiptBodies = Json { encodeDefaults = true; ignoreUnknownKeys = false }

private fun bodiesOf(traces: List<ProcedureTrace>): List<String> =
    traces.map { receiptBodies.encodeToString(ProcedureTrace.serializer(), it) }

private fun HabitContrastRecord.contrast() = HabitContrast(signature = signature, completed = completed, turnedBack = turnedBack)

internal fun FormedHabitRecord.habit() = FormedHabit(
    executorKind = executorKind,
    operation = operation,
    uses = uses,
    completedUses = completedUses,
    failedUses = failedUses,
    verifiedUses = verifiedUses,
    rejectedUses = rejectedUses,
    slots = slots.map { slot ->
        HabitSlot(
            name = slot.name,
            type = ProcedureParameterType.valueOf(slot.kind),
            values = slot.values.map {
                HabitSlotValue(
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
    strength = HabitStrength.valueOf(strength),
    recentUses = recentUses,
    recentFailedUses = recentFailedUses,
    flags = HabitFlags(
        used = flags.used,
        handled = flags.handled,
        keeper = flags.keeper,
        newest = flags.newest.map { receiptBodies.decodeFromString(ProcedureTraceFlag.serializer(), it) },
    ),
    version = version,
    earlierUses = earlierUses,
    openContrasts = openContrasts.map { it.contrast() },
    contrastsBeforeDecline = contrastsBeforeDecline.map { it.contrast() },
    lastDeliberation = lastDeliberation?.let { receiptBodies.decodeFromString(ProcedureTraceDeliberation.serializer(), it) },
    habitOverride = habitOverride?.let {
        HabitOverride(
            author = it.author,
            text = it.text,
            alternative = it.alternative,
            alternativeOperation = it.alternativeOperation,
            atEpochMillis = it.atEpochMillis,
            usesSince = it.usesSince,
            alternativeUses = it.alternativeUses,
            retired = it.retired,
        )
    },
    environments = environments.map { HabitEnvironment(it.name, it.uses) },
    verifiedUsesBeforeDecline = verifiedUsesBeforeDecline,
    lastDeclineAtEpochMillis = lastDeclineAtEpochMillis,
    keeperDeclines = keeperDeclines,
    usesSinceDecline = usesSinceDecline,
)

private fun FormedSequenceRecord.sequence() = FormedSequence(
    operations = operations,
    runs = runs,
    cleanRuns = cleanRuns,
    lastSeenAtEpochMillis = lastSeenAtEpochMillis,
    offered = offered,
)

internal actual fun formHabitsNatively(traces: List<ProcedureTrace>, settings: HabitSettings): List<FormedHabit> = native {
    habitsForm(bodiesOf(traces), settings.offerAtUses, settings.controlledPassesToConsolidate).map { it.habit() }
}

internal actual fun formSequencesNatively(traces: List<ProcedureTrace>, settings: HabitSettings): List<FormedSequence> = native {
    habitSequencesForm(bodiesOf(traces), settings.offerAtUses, settings.controlledPassesToConsolidate).map { it.sequence() }
}

internal actual fun formSlottedSequencesNatively(
    traces: List<ProcedureTrace>,
    frames: Map<String, String>,
    settings: HabitSettings,
): List<FormedSlottedSequence> = native {
    habitSlottedSequencesForm(
        bodiesOf(traces),
        frames.map { (operation, frame) -> OperationFrame(operation, frame) },
        settings.offerAtUses,
        settings.controlledPassesToConsolidate,
    ).map { FormedSlottedSequence(it.frames, it.runs, it.cleanRuns, it.lastSeenAt) }
}

internal actual fun habitOfferTextNatively(
    traces: List<ProcedureTrace>,
    objective: String,
    nowEpochMillis: Long,
    settings: HabitSettings,
): NativeOfferText = native {
    NativeOfferText(
        habitOfferText(bodiesOf(traces), settings.offerAtUses, settings.controlledPassesToConsolidate, objective, nowEpochMillis),
    )
}

internal actual fun describeHabitsNatively(traces: List<ProcedureTrace>, nowEpochMillis: Long, settings: HabitSettings): List<String> = native {
    habitDescriptions(bodiesOf(traces), settings.offerAtUses, settings.controlledPassesToConsolidate, nowEpochMillis)
}
