package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Slice 6 of docs/RUST-MEMORY-SWITCHOVER.md, fourth step: decisions and the macro maker's pure pieces (rust/crates/aive-ffi/src/habits_macros.rs):
 * the HABIT-DECISION lines, an action's replayable body and its sidecar address, the fold of several calls into one slotted body an event
 * fills, and the cues that recall a body from an event. Every call is pure. Executable bodies stay in the sidecar and only the address is in
 * memory: these calls parse, canonicalize and address a body and never store one. On Android and the desktop a library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback; [HabitDecisions],
 * [ActionBody], [SlottedActionBody] and [com.hereliesaz.geministrator.memory.EventCues] stay as the oracle (`NativeCoreParityTest`). The app calls these:
 * the native decision observer parses with [parseHabitDecisionsNatively], `MemoryLayerController.recordAction` asks [actionBodyOfNatively], the
 * slotted fold is [foldActionsNatively], and the event cues are [eventCueTextNatively], [eventCueWordsNatively] and [eventCueMatchesNatively]
 * (`EventCues.nativeCueTextOf`, `nativeMatches`). The macro planner's recall is [habitRefsRecallNatively] (`habit_refs_recall`: the references an event recalls, with the
 * calls it filled for Kotlin to write to the sidecar). The stateful event-cue matcher and the task builders stay Kotlin.
 */

/** [HabitDecisions.parse]. */
internal expect fun parseHabitDecisionsNatively(text: String): List<HabitDecisions.Decision>

/** A body as the native side canonicalizes it: its one canonical [source], its sidecar [address] (null when over one artifact), what an approval shows. */
internal data class NativeActionBody(val source: String, val address: String?, val needsApproval: Boolean, val description: String)

/** [ActionBody.of] for [action]: null when it must not become a body (a CLI call, the script sandbox, secret-shaped or too large). */
internal expect fun actionBodyOfNatively(action: ActionRecord): NativeActionBody?

/** The body stored as [source], or null when it is not exactly one. */
internal expect fun actionBodyParseNatively(source: String): NativeActionBody?

/** [SlottedActionBody.derive] over [bodies] and, when it folds, [SlottedActionBody.fill] of [eventText]. */
internal data class NativeActionFold(
    val foldable: Boolean,
    val operation: String,
    val gate: ActionGate,
    val effectHint: Boolean,
    val slots: List<SlottedActionBody.Slot>,
    val filled: ActionBody?,
)

internal expect fun foldActionsNatively(bodies: List<ActionBody>, eventText: String): NativeActionFold

/** [com.hereliesaz.geministrator.memory.EventCues.cueTextOf] for an event of [typeName] serialised as [element]. */
internal expect fun eventCueTextNatively(typeName: String?, element: JsonElement): String

/** [com.hereliesaz.geministrator.memory.EventCues.wordsOf]. */
internal expect fun eventWordsNatively(text: String): Set<String>

/** [com.hereliesaz.geministrator.memory.EventCues.cueWordsOf] for a body with arguments [args]. */
internal expect fun eventCueWordsNatively(args: JsonObject): Set<String>

/** [com.hereliesaz.geministrator.memory.EventCues.matches]. */
internal expect fun eventCueMatchesNatively(eventText: String, cueWords: Set<String>): Boolean

/** What an event recalls: the references, and the calls it filled (each a body the caller writes to the workflow's own sidecar if it is not there). */
internal data class NativeHabitRefs(val refs: List<String>, val filled: List<ActionBody>)

/**
 * `MemoryLayerController.habitRefsFor`'s recall over the receipts [traces], the sidecar [bodies] of the action habits in reach and the replay
 * [ledger] text (null: replay is off, nothing is answered). Exact calls, multi-step chains (exact and slotted) and slotted folds filled from
 * [fillText]. A text habit replays with no approval and an effect habit needs the keeper's continued-use approval where it is added; a decline
 * restarts the count. [ActionBody] is the oracle for a single call; nothing here runs one.
 */
internal expect fun habitRefsRecallNatively(
    workflowId: String,
    traces: List<ProcedureTrace>,
    bodies: List<ActionBody>,
    ledger: String?,
    text: String,
    fillText: String,
    settings: HabitSettings = HabitSettings(),
): NativeHabitRefs
