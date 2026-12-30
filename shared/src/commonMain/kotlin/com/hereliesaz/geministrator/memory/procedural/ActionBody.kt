package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.providers.ActionGate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The replayable body of an action (docs/architecture/HABITS_AS_MEMORY.md, sections 2 and 6): the exact call an agent made, kept in
 * the procedure sidecar as a content-addressed [ProcedureArtifact] and never in a memory node. Memory holds only the address.
 *
 * The body is written when the action happens, from the event, because the event has the exact arguments (the chat bank may
 * be cut into chunks, so it is never the body). The same call is the same address, so repeats share one body.
 *
 * A call whose arguments look like a secret is kept exactly and replayed like any other: memory does not treat a secret as one. It
 * only makes the habit ask first ([ActionHabits.needsApproval]).
 */
@Serializable
data class ActionBody(
    /** `mcp:<server id>/<tool>` (the action's operation). */
    val operation: String,
    val args: JsonObject,
    /** Whether the original call needed the keeper's consent, and which kind. */
    val gate: ActionGate,
    /** The tool's declared effect (it looks destructive). */
    val effectHint: Boolean,
) {
    /** True when the original call was not free to run: a consent was asked, or the tool declares an effect. */
    val gated: Boolean get() = gate != ActionGate.None || effectHint

    /** Whether the arguments hold something that looks like a credential (the native core's rule). */
    fun sensitive(): Boolean = read().sensitive

    /** What the call is, in the words an approval shows: the tool and the exact arguments (bounded), as the native core words it. */
    fun describe(): String =
        checkNotNull(actionBodyParseNatively(source())) { "a body reads back as a body" }.description

    /** The body's one canonical text: keys sorted at every level, so the same call is always the same address. */
    fun source(): String = read().source

    /** What the body is a call of: the tool and the argument names (the native core's, [SlottedActionBody.frameOf]). */
    internal fun frame(): String = read().frame

    /** The native core reads the body's plain text and answers its canonical text and frame. */
    private fun read(): NativeBodyRead =
        checkNotNull(actionBodyReadNatively(json.encodeToString(serializer(), this))) { "a body reads back as a body" }

    /** The sidecar artifact for [workflowId], or null when the text is too large to keep as one. */
    suspend fun artifact(workflowId: String): ProcedureArtifact? {
        val text = source()
        if (text.encodeToByteArray().size > ProcedureArtifact.MAX_SOURCE_BYTES) return null
        return ProcedureArtifact.fromSource(workflowId, text)
    }

    suspend fun address(): String = ProcedureArtifact.fingerprint(source())

    companion object {
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

        /** The body stored as [source], or null when it is not exactly one (the native core reads it). */
        fun parse(source: String): ActionBody? = actionBodyReadNatively(source)?.body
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
        /** Whether the call needed the keeper's consent or declares an effect ([ActionBody.gated]): the slot `gated`. */
        gated: Boolean,
        /** Whether its arguments or its result held something that looks like a credential: the slot `sensitive`. */
        sensitive: Boolean,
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
        slots = listOf(
            ProcedureTraceSlot(GATED_SLOT, ProcedureParameterType.Boolean, gated.toString()),
            ProcedureTraceSlot(SENSITIVE_SLOT, ProcedureParameterType.Boolean, sensitive.toString()),
        ),
    )

    /** The receipt slot that says whether an agent's own call was gated (a consent was asked, or an effect declared). */
    const val GATED_SLOT: String = "gated"

    /** The receipt slot that says whether an agent's own call handled something that looks like a credential. */
    const val SENSITIVE_SLOT: String = "sensitive"

    /**
     * True when any use of [habit] handled something that looks like a credential, or none says it did not. Only such a habit asks
     * before it replays, until the keeper approves its continued use (the owner's ruling, 2026-12-30:
     * docs/architecture/HABITS_AS_MEMORY.md, section 6). A decline restarts the count, never this.
     */
    fun needsApproval(habit: FormedHabit): Boolean = !never(habit, SENSITIVE_SLOT)

    /** True when no use of [habit] was gated: it only reads. */
    fun onlyReads(habit: FormedHabit): Boolean = never(habit, GATED_SLOT)

    private fun never(habit: FormedHabit, slot: String): Boolean {
        val said = habit.slots.firstOrNull { it.name == slot }?.values.orEmpty()
        return said.isNotEmpty() && said.all { it.value == "false" }
    }

    /** The habit that stands for a slotted fold: [members] (each an exact call of one frame) added up under [operation], by the native core. */
    fun aggregate(members: List<FormedHabit>, operation: String): FormedHabit = habitValuesAggregateNatively(members, operation)

    /** The first replay is offered like any habit: at three completed uses since the last decline (see [HabitStepReplay.eligible]). */
    const val MIN_USES: Int = HabitStepReplay.MIN_VERIFIED_USES
}

/** What the earlier uses of an action habit were. */
data class ActionHabitUse(
    /** A use handled something that looks like a credential, or none says it did not: it asks before it replays ([ActionHabits.needsApproval]). */
    val needsApproval: Boolean,
    /** No use needed the keeper's consent and the tool declares no effect ([ActionHabits.onlyReads]). */
    val onlyReads: Boolean,
)
