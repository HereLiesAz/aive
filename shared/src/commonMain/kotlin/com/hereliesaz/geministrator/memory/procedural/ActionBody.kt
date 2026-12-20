package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The replayable body of an action (docs/architecture/HABITS_AS_MEMORY.md, sections 2 and 6): the exact call an agent made, kept in
 * the procedure sidecar as a content-addressed [ProcedureArtifact] and never in a memory node. Memory holds only the address.
 *
 * The body is written when the action happens, from the event, because the event has the exact arguments (the chat bank may
 * be cut into chunks, so it is never the body). The same call is the same address, so repeats share one body.
 *
 * **Secret-shaped arguments (a default the keeper can overrule).** A call whose argument names suggest a credential, or whose string
 * values look like a key, makes no body: it stays a banked memory, whole, but it can never be run again by the app. The owner's
 * rule that nothing is scrubbed on the way into memory is about the chat; a body is runnable text, so it is refused, never trimmed.
 */
@Serializable
data class ActionBody(
    /** `mcp:<server id>/<tool>` ([ActionRecord.operation]). */
    val operation: String,
    val args: JsonObject,
    /** Whether the original call needed the keeper's consent, and which kind. A fact the rerun's approval reads. */
    val gate: ActionGate,
    /** The tool's declared effect (it looks destructive). */
    val effectHint: Boolean,
) {
    /** True when the original call was not free to run: a consent was asked, or the tool declares an effect. */
    val needsApproval: Boolean get() = gate != ActionGate.None || effectHint

    /** What the call is, in the words an approval shows: the tool and the exact arguments (bounded). */
    fun describe(): String = "Call $operation with ${args.toString().take(MAX_DESCRIBED_CHARS)}"

    /** The body's one canonical text: keys sorted at every level, so the same call is always the same address. */
    fun source(): String = json.encodeToString(serializer(), copy(args = canonical(args) as JsonObject))

    /** The sidecar artifact for [workflowId], or null when the text is too large to keep as one. */
    suspend fun artifact(workflowId: String): ProcedureArtifact? {
        val text = source()
        if (text.encodeToByteArray().size > ProcedureArtifact.MAX_SOURCE_BYTES) return null
        return ProcedureArtifact.fromSource(workflowId, text)
    }

    suspend fun address(): String = ProcedureArtifact.fingerprint(source())

    companion object {
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        private const val MAX_DESCRIBED_CHARS = 600
        private val sensitiveName = Regex("(?i)(token|secret|password|passwd|credential|auth|bearer|key|private|cert)")

        /** The body of [action], or null when it must not become one (secret-shaped, or larger than one artifact). */
        fun of(action: ActionRecord): ActionBody? {
            // The script sandbox's own `run_script` is not a tool any server offers: replay could never find it, and the script it ran
            // is arbitrary code, not a call to repeat. It stays banked whole as memory and forms no habit (default, derived from the design).
            if (action.operation.startsWith("mcp:" + com.hereliesaz.geministrator.mcp.CodeExecutionToolSource.SERVER_ID + "/")) return null
            // A CLI agent's own tool call (`cli:`) is banked as memory like any action, but the app's executor can only carry out an MCP call again.
            if (!ActionRecord.isMcp(action.operation)) return null
            if (!action.replayable || secretShaped(action.args)) return null
            val body = ActionBody(action.operation, action.args, action.gate, action.effectHint)
            return body.takeIf { it.source().encodeToByteArray().size <= ProcedureArtifact.MAX_SOURCE_BYTES }
        }

        /** The body stored as [source], or null when it is not exactly one. */
        fun parse(source: String): ActionBody? = try {
            json.decodeFromString(serializer(), source)
        } catch (_: Exception) {
            null
        }

        /** True when an argument is named like a credential, or a string value (at any depth) has the shape of a key. */
        fun secretShaped(element: JsonElement): Boolean = when (element) {
            is JsonObject -> element.entries.any { (name, value) -> sensitiveName.containsMatchIn(name) || secretShaped(value) }
            is JsonArray -> element.any(::secretShaped)
            is JsonPrimitive -> element.isString && ControlRedaction.scrub(element.content) != element.content
        }

        private fun canonical(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to canonical(it.value) })
            is JsonArray -> JsonArray(element.map(::canonical))
            else -> element
        }
    }
}

/**
 * Habits made of an agent's own tool calls. A habit's operation is `service:mcp-action:<address>`: the sidecar address of its
 * body. That is the name the executor receipt of a replay carries too (an [TaskExecutor.ExternalService] named [SERVICE]), so
 * the agent's own uses and the app's replays are uses of one habit and every existing rule (offers, approval of continued
 * use, declines restarting the count, contrasts, flags) reads them with no new code.
 */
object ActionHabits {
    /** The external service name the replay executor answers to. */
    const val SERVICE: String = "mcp-action"

    /** The executor kind of the receipt an agent's own call leaves. */
    const val EXECUTOR_KIND: String = "McpAction"

    private const val PREFIX = "service:$SERVICE:"
    private val ADDRESS = Regex("sha256:[0-9a-f]{64}")

    fun operationOf(address: String): String = PREFIX + address

    fun isAction(operation: String): Boolean = addressOf(operation) != null

    /** The body address a habit operation names, or null when it is not an action habit. */
    fun addressOf(operation: String): String? =
        operation.removePrefix(PREFIX).takeIf { operation.startsWith(PREFIX) && ADDRESS.matches(it) }

    /** The step that replays the body at [address]. The body is read at dispatch, from the sidecar, by digest. */
    fun executorOf(address: String): TaskExecutor = TaskExecutor.ExternalService(service = SERVICE, operation = address)

    /** The receipt of one call an agent made: one use of the habit, completed or failed. */
    fun receipt(
        workflowId: String,
        projectId: String,
        taskRunId: String,
        address: String,
        failed: Boolean,
        atEpochMillis: Long,
        /** Whether the call needed the keeper's consent or declares an effect ([ActionBody.needsApproval]): kept as the one slot `gated`. */
        needsApproval: Boolean,
    ): ProcedureTrace = ProcedureTrace(
        workflowId = workflowId,
        projectId = projectId,
        taskRunId = taskRunId,
        taskDefinitionId = "agent-action",
        attempt = 1,
        phase = ProcedureTracePhase.Reconcile,
        executorKind = EXECUTOR_KIND,
        outcome = if (failed) ProcedureTraceOutcome.Failed else ProcedureTraceOutcome.Completed,
        recordedAtEpochMillis = atEpochMillis,
        operation = operationOf(address),
        slots = listOf(ProcedureTraceSlot(GATED_SLOT, ProcedureParameterType.Boolean, needsApproval.toString())),
    )

    /** The receipt slot that says whether an agent's own call needed approval. */
    const val GATED_SLOT: String = "gated"

    /**
     * True when any use of [habit] needed approval, or none says it did not: a habit whose every use ran ungated (no consent was
     * asked, no effect declared) is added without an approval task, and anything else asks until the keeper approves its continued
     * use (the existing gate in `WorkflowCompositionService.addProposedTasks`). A decline restarts the count, never this.
     */
    fun needsApproval(habit: FormedHabit): Boolean {
        val gated = habit.slots.firstOrNull { it.name == GATED_SLOT } ?: return true
        return gated.values.isEmpty() || gated.values.any { it.value == "true" }
    }

    /**
     * The habit that stands for a slotted fold: the habits [members] (each an exact call of one frame) added up, under [operation].
     * Uses, failures and contrasts are summed and an override on any member stands, so the fold is eligible only when the calls
     * together would be (three completed uses since each decline, no recent failure, no open contrast, no override), and never
     * on less than every member's record.
     */
    fun aggregate(members: List<FormedHabit>, operation: String): FormedHabit {
        val usesSinceDecline = members.sumOf { it.usesSinceDecline }
        return FormedHabit(
            executorKind = EXECUTOR_KIND,
            operation = operation,
            uses = members.sumOf { it.uses },
            completedUses = members.sumOf { it.completedUses },
            failedUses = members.sumOf { it.failedUses },
            verifiedUses = members.sumOf { it.verifiedUses },
            rejectedUses = members.sumOf { it.rejectedUses },
            slots = emptyList(),
            firstUsedAtEpochMillis = members.minOf { it.firstUsedAtEpochMillis },
            lastUsedAtEpochMillis = members.maxOf { it.lastUsedAtEpochMillis },
            strength = if (usesSinceDecline >= MIN_USES) HabitStrength.Low else HabitStrength.Forming,
            recentUses = members.sumOf { it.recentUses },
            recentFailedUses = members.sumOf { it.recentFailedUses },
            openContrasts = members.flatMap { it.openContrasts },
            habitOverride = members.firstNotNullOfOrNull { it.activeOverride },
            lastDeclineAtEpochMillis = members.mapNotNull { it.lastDeclineAtEpochMillis }.maxOrNull(),
            keeperDeclines = members.sumOf { it.keeperDeclines },
            usesSinceDecline = usesSinceDecline,
        )
    }

    /** The first replay is offered like any habit: at three completed uses since the last decline (see [HabitStepReplay.eligible]). */
    const val MIN_USES: Int = HabitStepReplay.MIN_VERIFIED_USES
}
