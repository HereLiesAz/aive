package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Decisions and the macro maker's pure pieces (rust/crates/aive-ffi/src/habits_macros.rs):
 * the HABIT-DECISION lines, an action's replayable body and its sidecar address, the fold of several calls into one slotted body an event
 * fills, and the cues that recall a body from an event. Every call is pure. Executable bodies stay in the sidecar and only the address is in
 * memory: these calls parse, canonicalize and address a body and never store one. On Android and the desktop a library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback. The Kotlin parser, body builder, fold and cue functions were deleted with their oracle
 * (the Rust side keeps the frozen Java goldens, `rust/crates/aive-memory/tests/jvm_habits_parity.rs`). The app calls these:
 * the native decision observer parses with [parseHabitDecisionsNatively], `MemoryLayerController.recordAction` asks [actionBodyOfNatively], the
 * slotted fold is [foldActionsNatively], and the event cues are [eventCueTextNatively], [eventCueWordsNatively] and [eventCueMatchesNatively]
 * (`EventCues.nativeCueTextOf`). The macro planner's recall is [habitRefsRecallNatively] (`habit_refs_recall`: the references an event recalls, with the
 * calls it filled for Kotlin to write to the sidecar). The stateful event-cue matcher and the task builders stay Kotlin.
 */

/** The decisions written as `HABIT-DECISION:` lines in [text] ([HabitDecisions]). */
internal expect fun parseHabitDecisionsNatively(text: String): List<HabitDecisions.Decision>

/**
 * A body as the native side canonicalizes it: its one canonical [source], its sidecar [address] (null when over one artifact), whether the call was
 * [gated], whether it handled something that looks like a credential ([sensitive]: its arguments, and its result when built from the call), and what
 * an approval shows.
 */
internal data class NativeActionBody(val source: String, val address: String?, val gated: Boolean, val sensitive: Boolean, val description: String)

/** The body of [action]: null when it must not become a body (a CLI call, the script sandbox, or too large). */
internal expect fun actionBodyOfNatively(action: ActionRecord): NativeActionBody?

/** The body stored as [source], or null when it is not exactly one. */
internal expect fun actionBodyParseNatively(source: String): NativeActionBody?

/** The fold of [bodies] and, when it folds, the call [eventText] fills it into. */
internal data class NativeActionFold(
    val foldable: Boolean,
    val operation: String,
    val gate: ActionGate,
    val effectHint: Boolean,
    val slots: List<SlottedActionBody.Slot>,
    val filled: ActionBody?,
)

internal expect fun foldActionsNatively(bodies: List<ActionBody>, eventText: String): NativeActionFold

/** The cue text of an event of [typeName] serialised as [element]: its type words, then every string in it, bounded. */
internal expect fun eventCueTextNatively(typeName: String?, element: JsonElement): String

/** The distinct lowercase content words of [text]. */
internal expect fun eventWordsNatively(text: String): Set<String>

/** The words a body with arguments [args] can be recalled by. */
internal expect fun eventCueWordsNatively(args: JsonObject): Set<String>

/** True when every one of [cueWords] is in [eventText]. */
internal expect fun eventCueMatchesNatively(eventText: String, cueWords: Set<String>): Boolean

/** What an event recalls: the references, and the calls it filled (each a body the caller writes to the workflow's own sidecar if it is not there). */
internal data class NativeHabitRefs(val refs: List<String>, val filled: List<ActionBody>)

/**
 * `MemoryLayerController.habitRefsFor`'s recall over the receipts [traces], the sidecar [bodies] of the action habits in reach and the replay
 * [ledger]. Exact calls, multi-step chains (exact and slotted) and slotted folds filled from
 * [fillText]. A text habit replays with no approval and an effect habit needs the keeper's continued-use approval where it is added; a decline
 * restarts the count. Nothing here runs a call.
 */
internal expect fun habitRefsRecallNatively(
    workflowId: String,
    traces: List<ProcedureTrace>,
    bodies: List<ActionBody>,
    ledger: ReplayLedgerState,
    text: String,
    fillText: String,
    settings: HabitSettings = HabitSettings(),
): NativeHabitRefs
