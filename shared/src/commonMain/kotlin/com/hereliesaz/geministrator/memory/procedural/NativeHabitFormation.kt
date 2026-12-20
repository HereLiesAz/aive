package com.hereliesaz.geministrator.memory.procedural

/*
 * Slice 6 of docs/RUST-MEMORY-SWITCHOVER.md, second step: habit formation and the offer (rust/crates/aive-ffi/src/habits_formation.rs).
 * Each call is pure: the receipts go in, the answer comes out, nothing is recorded. On Android and the desktop a library that is missing or
 * from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback. The browser has no native
 * library, so each returns `null` there and the caller uses [HabitFormation], [HabitSequences] and [HabitOffers], which are also the oracle
 * (`NativeCoreParityTest`). Not yet handed to the app: `MemoryLayerController` still forms habits in Kotlin.
 *
 * A decline restarts the count (a reviewer turning a use back, or the keeper declining the habit's approval task): the native formation
 * keeps what was approved before it as history and never disqualifies a habit for good, exactly as [HabitFormation.form] does.
 */

/** The habits [traces] add up to ([HabitFormation.form]), or null in the browser. */
internal expect fun formHabitsNatively(traces: List<ProcedureTrace>, settings: HabitSettings = HabitSettings()): List<FormedHabit>?

/** The sequences [traces] repeat in ([HabitSequences.form]), or null in the browser. */
internal expect fun formSequencesNatively(traces: List<ProcedureTrace>, settings: HabitSettings = HabitSettings()): List<FormedSequence>?

/** The `Habits` block text an offer would write, which is absent when there is nothing to offer. */
internal data class NativeOfferText(val text: String?)

/**
 * What [HabitOffers.offerText] writes for [objective] over the habits and sequences [traces] form, or null in the browser (then there is no
 * native answer; a [NativeOfferText] with a null text is the native answer "nothing to offer").
 */
internal expect fun habitOfferTextNatively(
    traces: List<ProcedureTrace>,
    objective: String,
    nowEpochMillis: Long,
    settings: HabitSettings = HabitSettings(),
): NativeOfferText?

/** Each formed habit as the facts its offer states, in [HabitFormation.form]'s order ([HabitOffers.describe]), or null in the browser. */
internal expect fun describeHabitsNatively(
    traces: List<ProcedureTrace>,
    nowEpochMillis: Long,
    settings: HabitSettings = HabitSettings(),
): List<String>?
