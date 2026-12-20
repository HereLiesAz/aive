package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.procedural.ActionBody
import com.hereliesaz.geministrator.providers.AgentEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Cues from a session's events (docs/architecture/HABITS_AS_MEMORY.md, section 3; macro-capture design, section 5): the text that
 * recalls a memory may come from what happened (a CI report, a failed task, an action), not only from what an agent said.
 *
 * One generic function, [cueTextOf]: the event's type name split into words ("TaskFailed" is "task failed"), then every string
 * in its serialised form, depth first, bounded. Nothing is said about any kind of event: a new event type cues the moment it
 * has a string in it. Numbers, flags and nulls are not cues (a timestamp is not a topic). An event with no string says
 * nothing: its type alone is not a cue.
 */
object EventCues {
    const val MAX_CHARS: Int = 2_000
    private val json = Json { encodeDefaults = true }
    private val camel = Regex("(?<=[a-z0-9])(?=[A-Z])")
    private val word = Regex("[a-z][a-z0-9_-]{2,}")

    fun cueTextOf(event: WorkflowEvent): String =
        cueTextOf(event::class.simpleName, json.encodeToJsonElement(WorkflowEvent.serializer(), event))

    fun cueTextOf(event: AgentEvent): String = cueTextOf(event::class.simpleName, serialised(event))

    /** [cueTextOf] as the native core works it out (`event_cue_text`, [eventCueTextNatively]): what the app reads. [cueTextOf] is the oracle. */
    internal fun nativeCueTextOf(event: WorkflowEvent): String =
        com.hereliesaz.geministrator.memory.procedural.eventCueTextNatively(event::class.simpleName, json.encodeToJsonElement(WorkflowEvent.serializer(), event))

    /** [cueTextOf] for an agent event, worked out by the native core. */
    internal fun nativeCueTextOf(event: AgentEvent): String = com.hereliesaz.geministrator.memory.procedural.eventCueTextNatively(event::class.simpleName, serialised(event))

    /** [matches] over [cueWordsOf]'s words, both worked out by the native core ([eventCueWordsNatively], [eventCueMatchesNatively]). */
    internal fun nativeMatches(eventText: String, body: ActionBody): Boolean =
        com.hereliesaz.geministrator.memory.procedural.eventCueMatchesNatively(eventText, com.hereliesaz.geministrator.memory.procedural.eventCueWordsNatively(body.args))

    /** The cue text of an event of [typeName] whose serialised form is [element]. Empty when the element holds no string. */
    fun cueTextOf(typeName: String?, element: JsonElement): String {
        val leaves = ArrayList<String>()
        collect(element, leaves)
        if (leaves.isEmpty()) return ""
        val head = typeName?.split(camel)?.joinToString(" ") { it.lowercase() }.orEmpty()
        return (listOf(head) + leaves).filter { it.isNotBlank() }.joinToString("\n").take(MAX_CHARS)
    }

    /**
     * What [event] says, for filling a slot of a macro from it: its strings without the names the app made (any field whose name ends
     * in `Id` or `Ids`, and the type tag), so a run's or a task's id is not mistaken for a thing the event states.
     */
    fun fillTextOf(event: WorkflowEvent): String {
        val leaves = ArrayList<String>()
        collectSaid(json.encodeToJsonElement(WorkflowEvent.serializer(), event), leaves)
        return leaves.joinToString("\n").take(MAX_CHARS)
    }

    private fun collectSaid(element: JsonElement, out: MutableList<String>) {
        when (element) {
            is JsonObject -> element.entries.forEach { (key, value) ->
                if (key != "type" && !key.endsWith("Id") && !key.endsWith("Ids")) collectSaid(value, out)
            }
            is JsonArray -> element.forEach { collectSaid(it, out) }
            is JsonNull -> Unit
            is JsonPrimitive -> if (element.isString && element.content.isNotBlank()) out += element.content
        }
    }

    /** The first string under a key named [name] in the event's serialised form (for example `taskDefinitionId`), or null. */
    fun stringOf(event: WorkflowEvent, name: String): String? =
        find(json.encodeToJsonElement(WorkflowEvent.serializer(), event), name)

    /** The distinct lowercase content words of [text]. */
    fun wordsOf(text: String): Set<String> = word.findAll(text.lowercase()).map { it.value }.toSet()

    /**
     * The words an action's body can be recalled by: the words of its string arguments (the values a call was made with), the
     * same slot values a habit's cue is derived from. Empty when the call has no string argument: it has nothing to be cued by.
     */
    fun cueWordsOf(body: ActionBody): Set<String> {
        val leaves = ArrayList<String>()
        collect(body.args, leaves)
        return wordsOf(leaves.joinToString(" "))
    }

    /** True when every cue word of an action is in [eventText]: the event says what the call was about. */
    fun matches(eventText: String, cueWords: Set<String>): Boolean =
        cueWords.isNotEmpty() && wordsOf(eventText).containsAll(cueWords)

    private fun collect(element: JsonElement, out: MutableList<String>) {
        when (element) {
            is JsonObject -> element.values.forEach { collect(it, out) }
            is JsonArray -> element.forEach { collect(it, out) }
            is JsonNull -> Unit
            is JsonPrimitive -> if (element.isString && element.content.isNotBlank()) out += element.content
        }
    }

    /** A string, or an id object (`{"value": "..."}`, how the app's ids serialise) read as its string. */
    private fun leafOf(element: JsonElement?): String? = when (element) {
        is JsonNull, null -> null
        is JsonPrimitive -> element.takeIf { it.isString }?.content
        is JsonObject -> leafOf(element["value"])
        else -> null
    }

    private fun find(element: JsonElement, name: String): String? = when (element) {
        is JsonObject -> leafOf(element[name]) ?: element.values.firstNotNullOfOrNull { find(it, name) }
        is JsonArray -> element.firstNotNullOfOrNull { find(it, name) }
        else -> null
    }

    /**
     * An agent event's serialised form, written once here because [AgentEvent] is not serialisable: the strings it carries
     * (a message, a reason, an action's operation, arguments and the head of its result), under their field names.
     */
    private fun serialised(event: AgentEvent): JsonElement = buildJsonObject {
        when (event) {
            is AgentEvent.PlanGenerated -> put("summary", event.summary)
            is AgentEvent.Message -> put("content", event.content)
            is AgentEvent.Thinking -> put("content", event.content)
            is AgentEvent.Progress -> put("message", event.message)
            is AgentEvent.Failed -> put("reason", event.reason)
            is AgentEvent.ArtifactProduced -> {
                put("label", event.artifact.label)
                event.artifact.textContent?.let { put("text", it.take(MAX_CHARS)) }
            }
            is AgentEvent.ActionPerformed -> {
                put("operation", event.action.operation)
                put("args", event.action.args)
                put("result", event.action.resultText.take(MAX_CHARS))
            }
            is AgentEvent.PlanApproved, is AgentEvent.Completed, is AgentEvent.UsageReported -> Unit
        }
    }
}
