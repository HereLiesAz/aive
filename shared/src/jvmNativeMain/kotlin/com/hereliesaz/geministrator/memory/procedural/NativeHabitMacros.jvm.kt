package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import uniffi.aive_ffi.ActionBodyRecord
import uniffi.aive_ffi.actionBodyOf
import uniffi.aive_ffi.actionBodyParse
import uniffi.aive_ffi.actionFold
import uniffi.aive_ffi.eventCueMatches
import uniffi.aive_ffi.eventCueText
import uniffi.aive_ffi.eventCueWords
import uniffi.aive_ffi.eventWords
import uniffi.aive_ffi.habitDecisionsParse
import uniffi.aive_ffi.habitRefsRecall

private val macroJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

private fun ActionBodyRecord.native() = NativeActionBody(source, address, gated, sensitive, description)

internal actual fun parseHabitDecisionsNatively(text: String): List<HabitDecisions.Decision> = native {
    habitDecisionsParse(text).map {
        HabitDecisions.Decision(
            operation = it.operation,
            outcome = ProcedureDeliberationOutcome.valueOf(it.outcome),
            text = it.text,
            alternative = it.alternative,
            alternativeOperation = it.alternativeOperation,
        )
    }
}

internal actual fun actionBodyOfNatively(action: ActionRecord): NativeActionBody? = native {
    actionBodyOf(
        action.operation, macroJson.encodeToString(JsonObject.serializer(), action.args), action.resultText, action.gate.name, action.effectHint,
    )?.native()
}

internal actual fun actionBodyParseNatively(source: String): NativeActionBody? = native { actionBodyParse(source)?.native() }

internal actual fun foldActionsNatively(bodies: List<ActionBody>, eventText: String): NativeActionFold = native {
    val fold = actionFold(bodies.map { macroJson.encodeToString(ActionBody.serializer(), it) }, eventText)
    NativeActionFold(
        foldable = fold.foldable,
        operation = fold.operation,
        gate = com.hereliesaz.geministrator.providers.ActionGate.valueOf(fold.gate),
        effectHint = fold.effectHint,
        slots = fold.slots.map { SlottedActionBody.Slot(it.name, SlottedActionBody.Kind.valueOf(it.kind)) },
        filled = fold.filled?.let { macroJson.decodeFromString(ActionBody.serializer(), it) },
    )
}

internal actual fun eventCueTextNatively(typeName: String?, element: JsonElement): String =
    native { eventCueText(typeName, macroJson.encodeToString(JsonElement.serializer(), element)) }

internal actual fun eventWordsNatively(text: String): Set<String> = native { eventWords(text).toSet() }

internal actual fun eventCueWordsNatively(args: JsonObject): Set<String> =
    native { eventCueWords(macroJson.encodeToString(JsonObject.serializer(), args)).toSet() }

internal actual fun eventCueMatchesNatively(eventText: String, cueWords: Set<String>): Boolean = native { eventCueMatches(eventText, cueWords.toList()) }

internal actual fun habitRefsRecallNatively(
    workflowId: String,
    traces: List<ProcedureTrace>,
    bodies: List<ActionBody>,
    ledger: ReplayLedgerState,
    text: String,
    fillText: String,
    settings: HabitSettings,
): NativeHabitRefs = native {
    val found = habitRefsRecall(
        workflowId,
        traces.map { macroJson.encodeToString(ProcedureTrace.serializer(), it) },
        bodies.map { macroJson.encodeToString(ActionBody.serializer(), it) },
        settings.offerAtUses,
        ledger.body(),
        text,
        fillText,
    )
    NativeHabitRefs(found.refs, found.filledSources.map { macroJson.decodeFromString(ActionBody.serializer(), it) })
}
