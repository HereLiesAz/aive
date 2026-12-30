package com.hereliesaz.geministrator.memory.procedural

/*
 * The habit logic that reads formed values rather than receipts
 * (rust/crates/aive-ffi/src/habits_values.rs). Every call is pure. On Android and the desktop a library that is missing or from
 * another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable] and there is no fallback.
 */

/** For each of [habits], whether [ledger] lets a task propose it as a step. */
internal expect fun habitValuesEligibleNatively(habits: List<FormedHabit>, ledger: ReplayLedgerState): List<Boolean>

/** The habit that stands for a slotted fold: [members] added up under [operation]. */
internal expect fun habitValuesAggregateNatively(members: List<FormedHabit>, operation: String): FormedHabit

/** The offered habits whose cue appears in [objective], most matched first then most used. */
internal expect fun habitValuesSelectNatively(habits: List<FormedHabit>, objective: String): List<HabitOffer>

/** The sequences whose first step [objective] names. */
internal expect fun habitValuesSelectSequencesNatively(sequences: List<FormedSequence>, objective: String): List<FormedSequence>

/** The plain words of [operation]: what a task would name. */
internal expect fun habitCuesOfNatively(operation: String): List<String>

/** What [habits] and [sequences] add up to, as counts only. */
internal expect fun habitStatsNatively(habits: List<FormedHabit>, sequences: List<FormedSequence>): HabitOffers.Stats

/** The sentences of [text] that warn about the work the words [cues] name, word for word ([CautionRecognizer.recognize]). */
internal expect fun recognizeCautionsNatively(text: String, cues: List<String>): List<String>

/** The sentences about that work [recognizeCautionsNatively] did not keep ([CautionRecognizer.candidates]). */
internal expect fun cautionCandidatesNatively(text: String, cues: List<String>): List<String>

/** The reference of a sequence of action habits (`seq:<op>><op>...`). */
internal expect fun sequenceRefNatively(operations: List<String>): String

/** The operations a sequence reference names, in order, or null when [reference] is not one. */
internal expect fun sequenceOperationsNatively(reference: String): List<String>?

/** An action body read back from the sidecar: the value, its canonical text, its address (null over one artifact), its frame, and whether its arguments look like a credential. */
internal data class NativeBodyRead(val body: ActionBody, val source: String, val address: String?, val frame: String, val sensitive: Boolean)

/** The body stored as [source], or null when it is not exactly one. */
internal expect fun actionBodyReadNatively(source: String): NativeBodyRead?
