package com.hereliesaz.geministrator.memory.procedural

/**
 * The replayable body of a slotted fold (docs/architecture/HABITS_AS_MEMORY.md, section 10): calls of one frame (the same tool and
 * the same argument names) that differ in some arguments. The arguments that are the same in every call are **constants**; the ones
 * that differ are **slots**, filled at replay from the event that recalled the macro. The native core derives it ([foldActionsNatively]) from the exact bodies in the
 * sidecar, never stored: the exact bodies are the evidence, and a new call of the frame changes what is derived.
 *
 * What an event can fill, deterministically and no more (a stated default, overrulable; a slot that cannot be filled safely makes
 * the whole fold unreplayable, and the agent does the work as before):
 * - **Number**: every value the slot has taken is an integer. It is filled from the one whole number the event states.
 * - **Identifier**: every value is one token that looks like an identifier (it has a digit, or a `_ . / # -`, or a lowercase
 *   letter followed by a capital: `LoginSpec`, `PR-123`, `src/Main.kt`; not `CI`) and is not a plain number. It is filled from the one such token the event states.
 * - Anything else (free text, a flag, a list, an object) has no safe reading from an event, so the fold is not replayable.
 * - **At most one slot of each kind**, so no two slots compete for one token; and the event must state **every word of the constant
 *   text arguments** (the same rule an exact call's cue follows), so an event that merely has a number in it recalls nothing. A
 *   fold with no constant text argument has no cue and is never recalled.
 * - **Exactly one candidate** per slot: two different numbers in the event are ambiguous and fill nothing.
 * - The filled call must not look like it carries a secret (the native core refuses it).
 *
 */
 * The gate and the declared effect are the strictest of the calls, so a fold never asks for less consent than any of them did.
 * The filled call is an ordinary [ActionBody]: it is written to the sidecar like any other and replayed by the same executor, so it
 * goes through the same approval task and the MCP host's consent gate; a different fill is a different body, with its own address.
 *
 * Only the kinds of slot and a call's frame are Kotlin's now; the fold and the fill are the native core's.
 */
object SlottedActionBody {
    enum class Kind { Number, Identifier }

    data class Slot(val name: String, val kind: Kind)

    /** What a body is a call of: the tool and the argument names. Bodies of one frame can be folded. */
    fun frameOf(body: ActionBody): String = body.operation + "\u001f" + body.args.keys.sorted().joinToString("\u001e")
}
