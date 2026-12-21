package com.hereliesaz.geministrator.memory.procedural

/*
 * Slice 6 of docs/RUST-MEMORY-SWITCHOVER.md, second step: habit formation and the offer (rust/crates/aive-ffi/src/habits_formation.rs).
 * Each call is pure: the receipts go in, the answer comes out, nothing is recorded. On Android and the desktop a library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback. The Kotlin formation and sequence rules were deleted with their oracle (the Rust side keeps the
 * frozen Java goldens, `scripts/gen-jvm-habits-fixture.java`); [HabitOffers]' text writer stays only for the training-data generator, which hands it values with no receipts. The app calls these: `ProcedureBankCatalog.formedHabits`, `MemoryLayerController.formedSequences`, `habitOfferText` and `habitDescriptions` (the Habits panel).
 *
 * A decline restarts the count (a reviewer turning a use back, or the keeper declining the habit's approval task): the native formation
 * keeps what was approved before it as history and never disqualifies a habit for good, as the Kotlin rule it replaced did.
 */

/** The habits [traces] add up to (most used first, then by name). */
internal expect fun formHabitsNatively(traces: List<ProcedureTrace>, settings: HabitSettings = HabitSettings()): List<FormedHabit>

/** The sequences [traces] repeat in. */
internal expect fun formSequencesNatively(traces: List<ProcedureTrace>, settings: HabitSettings = HabitSettings()): List<FormedSequence>

/**
 * A multi-step macro whose steps are frames, not exact calls (a tool and its argument names): the same [frames] in the same order in several [runs],
 * whatever the arguments were, at least one step taking more than one exact call. A chain of exactly repeated calls is a [FormedSequence]. The observed
 * order only; nothing says one step caused the next.
 */
internal data class FormedSlottedSequence(val frames: List<String>, val runs: Int, val cleanRuns: Int, val lastSeenAtEpochMillis: Long)

/**
 * The slotted sequences [traces] repeat in, given the frame of each action operation ([frames], each from the body in the sidecar,
 * [SlottedActionBody.frameOf]); an operation with no frame is a call whose body is not known, and no window holding it is formed. New capability: no
 * Kotlin rule forms these, so there is no oracle (the Rust tests and `NativeCoreParityTest` pin it).
 */
internal expect fun formSlottedSequencesNatively(
    traces: List<ProcedureTrace>,
    frames: Map<String, String>,
    settings: HabitSettings = HabitSettings(),
): List<FormedSlottedSequence>

/** The `Habits` block text an offer would write, which is absent when there is nothing to offer. */
internal data class NativeOfferText(val text: String?)

/**
 * What [HabitOffers.offerText] writes for [objective] over the habits and sequences [traces] form (a [NativeOfferText]
 * with a null text is the answer "nothing to offer").
 */
internal expect fun habitOfferTextNatively(
    traces: List<ProcedureTrace>,
    objective: String,
    nowEpochMillis: Long,
    settings: HabitSettings = HabitSettings(),
): NativeOfferText

/** Each formed habit as the facts its offer states, in the order the habits form. */
internal expect fun describeHabitsNatively(
    traces: List<ProcedureTrace>,
    nowEpochMillis: Long,
    settings: HabitSettings = HabitSettings(),
): List<String>
