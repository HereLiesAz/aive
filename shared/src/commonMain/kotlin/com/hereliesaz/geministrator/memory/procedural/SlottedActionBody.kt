package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.EventCues
import com.hereliesaz.geministrator.providers.ActionGate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The replayable body of a slotted fold (docs/architecture/HABITS_AS_MEMORY.md, section 10): calls of one frame (the same tool and
 * the same argument names) that differ in some arguments. The arguments that are the same in every call are **constants**; the ones
 * that differ are **slots**, filled at replay from the event that recalled the macro. It is derived from the exact bodies in the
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
 * - The filled call must not look like it carries a secret ([ActionBody.secretShaped]).
 *
 * The gate and the declared effect are the strictest of the calls, so a fold never asks for less consent than any of them did.
 * The filled call is an ordinary [ActionBody]: it is written to the sidecar like any other and replayed by the same executor, so it
 * goes through the same approval task and the MCP host's consent gate; a different fill is a different body, with its own address.
 */
class SlottedActionBody private constructor(
    val operation: String,
    val gate: ActionGate,
    val effectHint: Boolean,
    private val constants: JsonObject,
    val slots: List<Slot>,
) {
    enum class Kind { Number, Identifier }

    data class Slot(val name: String, val kind: Kind)

    /** Words the event must say: those of the constant text arguments. */
    private val cueWords: Set<String> = EventCues.cueWordsOf(ActionBody(operation, constants, gate, effectHint))

    /**
     * The call [eventText] fills this fold into, or null when it does not recall the fold (it lacks a constant's words), a slot has no
     * single candidate, or the filled call looks secret-bearing.
     */
    fun fill(eventText: String): ActionBody? {
        if (!EventCues.matches(eventText, cueWords)) return null
        val tokens = tokensOf(eventText)
        val args = LinkedHashMap<String, JsonElement>(constants)
        for (slot in slots) {
            val candidates = tokens.filter { candidate(slot.kind, it) }.distinct()
            val only = candidates.singleOrNull() ?: return null
            args[slot.name] = when (slot.kind) {
                Kind.Number -> JsonPrimitive(only.toLongOrNull() ?: return null)
                Kind.Identifier -> JsonPrimitive(only)
            }
        }
        val filled = JsonObject(args)
        if (ActionBody.secretShaped(filled)) return null
        return ActionBody(operation, filled, gate, effectHint)
    }

    companion object {
        private const val EDGE = ".,;:!?()[]{}<>\"'`*#"
        private val WHOLE_NUMBER = Regex("-?\\d{1,15}")
        private val CAMEL = Regex("[a-z][A-Z]")
        private val IDENTIFIER = Regex("[A-Za-z0-9][A-Za-z0-9_./#-]{0,63}")

        /** What a body is a call of: the tool and the argument names. Bodies of one frame can be folded. */
        fun frameOf(body: ActionBody): String = body.operation + "\u001f" + body.args.keys.sorted().joinToString("\u001e")

        private fun tokensOf(text: String): List<String> =
            text.split(Regex("\\s+")).map { it.trim { c -> c in EDGE } }.filter { it.isNotEmpty() }

        private fun looksLikeIdentifier(value: String): Boolean =
            IDENTIFIER.matches(value) && !WHOLE_NUMBER.matches(value) &&
                (value.any { it.isDigit() } || value.drop(1).any { it in "_./#-" } || CAMEL.containsMatchIn(value))

        private fun candidate(kind: Kind, token: String): Boolean = when (kind) {
            Kind.Number -> WHOLE_NUMBER.matches(token) && token.toLongOrNull() != null
            Kind.Identifier -> looksLikeIdentifier(token)
        }

        private fun kindOf(values: List<JsonElement>): Kind? {
            val primitives = values.map { it as? JsonPrimitive ?: return null }
            return when {
                primitives.all { !it.isString && WHOLE_NUMBER.matches(it.content) } -> Kind.Number
                primitives.all { it.isString && looksLikeIdentifier(it.content) } -> Kind.Identifier
                else -> null
            }
        }

        /**
         * The fold of [bodies] (all of one frame, at least two different calls), or null when they are not of one frame, are all the same
         * call, or a differing argument is not one an event can fill (see the class).
         */
        fun derive(bodies: List<ActionBody>): SlottedActionBody? {
            val first = bodies.firstOrNull() ?: return null
            if (bodies.any { frameOf(it) != frameOf(first) }) return null
            if (bodies.map { it.args }.distinct().size < 2) return null
            val constants = LinkedHashMap<String, JsonElement>()
            val slots = mutableListOf<Slot>()
            for (name in first.args.keys.sorted()) {
                val values = bodies.map { it.args.getValue(name) }
                if (values.distinct().size == 1) {
                    constants[name] = values.first()
                } else {
                    slots += Slot(name, kindOf(values.distinct()) ?: return null)
                }
            }
            if (slots.map { it.kind }.distinct().size != slots.size) return null
            return SlottedActionBody(
                operation = first.operation,
                gate = bodies.maxOf { it.gate },
                effectHint = bodies.any { it.effectHint },
                constants = JsonObject(constants),
                slots = slots,
            )
        }
    }
}
