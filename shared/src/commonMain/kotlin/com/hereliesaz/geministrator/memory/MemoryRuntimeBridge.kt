package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.memory.procedural.NoOpProcedureTraceReader
import com.hereliesaz.geministrator.memory.procedural.NoOpProcedureTraceSink
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceReader
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContextBlock

data class MemoryPromptRecall(
    val blocks: List<PromptContextBlock> = emptyList(),
    val memoryAddresses: Set<String> = emptySet(),
    /**
     * Per block, at the same index as [blocks], the stored memory nodes whose text that block carries after its own
     * trimming; empty for a block that carries no node's text. An empty list means the recall does not say, which is
     * unknown, not "read nothing".
     */
    val blockAddresses: List<Set<String>> = emptyList(),
    /** Optional provider-context budget used by the local Context Packer. */
    val maxContextTokens: Int? = null,
    /** Memories there was no room for, or that were cut to fit. */
    val leftOut: Int = 0,
) {
    init {
        require(blockAddresses.isEmpty() || blockAddresses.size == blocks.size) { "Block addresses must align with blocks" }
        require(blockAddresses.all { set -> set.none(String::isBlank) }) { "Memory recall addresses must not be blank" }
        require(memoryAddresses.none(String::isBlank)) { "Memory recall addresses must not be blank" }
    }
}

/** What the Memory Query Composer is given beyond the objective: the request's terms and their rarity. */
data class MemoryQueryHints(
    val entities: List<String> = emptyList(),
    val actions: List<String> = emptyList(),
    val codeSymbols: List<String> = emptyList(),
    /** Stored memories per lowercase word, for the words above and the objective's. */
    val documentFrequency: Map<String, Int> = emptyMap(),
)

/**
 * One recipient's cue state within one direct conversation. No messages or recalled passages are
 * persisted by this interface; implementations may retain bounded attention/novelty state.
 */
fun interface DirectChatCueSession {
    suspend fun tags(text: String): List<String>

    /** Advance attention from the recipient's own reply without banking it. */
    suspend fun observeReply(text: String) {}
}

/**
 * Query-local transactive directory pointer. Counts distinct retained agent episodes associated
 * with the query, not verified facts, competence, consensus or collaboration quality.
 */
data class CollectiveExpertiseMatch(
    val roleId: String,
    val specialistId: String,
    val matchedEpisodes: Int,
    /** When the newest matching retained episode was recorded; null when unknown. Used only to age a pointer, never to discard it. */
    val lastEpisodeAtEpochMillis: Long? = null,
) {
    /** A pointer whose newest matching episode is older than [horizonMillis]. Unknown age is not stale. */
    fun isStale(nowEpochMillis: Long, horizonMillis: Long): Boolean =
        lastEpisodeAtEpochMillis?.let { nowEpochMillis - it > horizonMillis } ?: false
}

fun interface MemoryPromptContextProvider {
    suspend fun recallFor(request: AgentTaskRequest, queryPlan: MemoryQueryPlan): MemoryPromptRecall

    /** Starting a new provider invocation must not reuse a previous session's pending recall or attention. */
    suspend fun recallForNewSession(request: AgentTaskRequest, queryPlan: MemoryQueryPlan): MemoryPromptRecall =
        recallFor(request, queryPlan)

    /**
     * Recall for a plan drafted before any session exists. What is supplied is banked once, as a recollection naming
     * what it recalled, because there is no session to carry it.
     */
    suspend fun recallForPlanDraft(request: AgentTaskRequest, queryPlan: MemoryQueryPlan): MemoryPromptRecall =
        recallFor(request, queryPlan)

    /**
     * Cue-only recall before a prompt, from the heredity of [workflowIds] (their lineages, projects and repositories) and no
     * other bank; with no ids there is nothing to inherit. Explicit message and execution gates are separate.
     */
    suspend fun directChatTags(workflowIds: List<String>, roleId: String, text: String): List<String> = emptyList()

    /** Each participant opens its own attention session, even when participants share a role. */
    fun openDirectChat(workflowIds: List<String>, roleId: String): DirectChatCueSession =
        DirectChatCueSession { text -> directChatTags(workflowIds, roleId, text) }

    /** Resume a host-assigned participant in a stable conversation. The identity is not a memory grant. */
    fun resumeDirectChat(workflowIds: List<String>, roleId: String, conversationId: String,
        participantId: String): DirectChatCueSession = openDirectChat(workflowIds, roleId)

    /**
     * Host-captured actual collective dialogue, deposited only into its own conversation bank.
     * Implementations must honor disabled memory and never promote agent replies to Keeper speech.
     * Ordinary direct-chat observation remains cue-only, not an implicit banking authority.
     */
    suspend fun bankCollectiveContributions(conversationId: String, requests: List<MemoryBankRequest>) {}

    /**
     * Persist actual returned collective replies before the next inference, without exposing them
     * to recall. The subsequent bank call releases them; startup recovers interrupted turns.
     */
    suspend fun stageCollectiveContributions(conversationId: String, requests: List<MemoryBankRequest>) {}

    /** Stage one actual direct agent reply in its host-selected existing workflow, not a recall grant. */
    suspend fun stageRunDirectReply(workflowId: String, request: MemoryBankRequest) {}

    /** Release staged replies only when the exchange exits; never recreate cleared journal entries. */
    suspend fun bankRunDirectReplies(workflowId: String, sourceIds: List<String>) {}

    /**
     * Records that the standalone exchange kept in [chatBank] was about [projectId]: from then on the project's collective holds it, and
     * its runs recall it by heredity. Does nothing for a bank that is not a standalone exchange's or holds nothing.
     */
    suspend fun placeDirectChat(chatBank: String, projectId: String) {}

    /**
     * Explicit Keeper import of retained historical utterances into a never-before-registered
     * conversation bank. Null means refused/unavailable; the count is actual queued utterances.
     */
    suspend fun importCollectiveHistory(conversationId: String, requests: List<MemoryBankRequest>): Int? = null

    /**
     * Discover prior contributors from retained collective conversation provenance. No raw memory
     * or new permissions are returned; implementations must honor disabled memory.
     */
    suspend fun collectiveExpertise(workflowIds: List<String>, question: String): List<CollectiveExpertiseMatch> = emptyList()

    /**
     * Host-local directory for an exact managed project/run. Only retained provider messages with
     * attributable matching sections contribute. No cross-run/project or role-bank discovery.
     */
    suspend fun managedExpertise(projectId: String, runId: String, question: String): List<CollectiveExpertiseMatch> = emptyList()

    /**
     * The same directory over the project's other retained runs: who has spoken of [question] and how often, never what was said. It is for
     * choosing whom to ask; it is not recall, and nothing from those runs reaches a prompt through it.
     */
    suspend fun projectExpertise(projectId: String, exceptRunId: String, question: String): List<CollectiveExpertiseMatch> = emptyList()

    /** Entities, actions and code symbols in the request, with how many memories hold each word. */
    suspend fun queryHints(request: AgentTaskRequest): MemoryQueryHints = MemoryQueryHints()

    /**
     * A side-effect-free first pass: the uncommon words of the top results for [queryPlan], each with
     * its memory count, for a second-pass query. Empty when there are none.
     */
    suspend fun feedbackTerms(request: AgentTaskRequest, queryPlan: MemoryQueryPlan): Map<String, Int> = emptyMap()
}

private object NoOpMemoryPromptContextProvider : MemoryPromptContextProvider {
    override suspend fun recallFor(
        request: AgentTaskRequest,
        queryPlan: MemoryQueryPlan,
    ): MemoryPromptRecall = MemoryPromptRecall()
}

/**
 * Process-local bridge used by platform bootstraps to attach the live Memory layer to provider
 * sessions before ApplicationRuntime is created. Tests and platforms that do not install a memory
 * runtime retain fail-safe no-op observer/recall providers.
 */
object MemoryRuntimeBridge {
    var observer: MemorySessionObserver = NoOpMemorySessionObserver
    var promptContextProvider: MemoryPromptContextProvider = NoOpMemoryPromptContextProvider
    /** Optional system-executor observer, enabled only by MemoryLayerSettings. */
    var procedureTraceSink: ProcedureTraceSink = NoOpProcedureTraceSink
    /** Read-only receipts for role-instruction proposals; never an execution path. */
    var procedureTraceReader: ProcedureTraceReader = NoOpProcedureTraceReader
    /** Optional clerk that adds recall to the caution recognizer; null leaves the recognizer alone. */
    var cautionClerk: com.hereliesaz.geministrator.memory.procedural.CautionClerk? = null
    /** The habit replay state (docs/architecture/PROCEDURAL_MEMORY.md, section 11); switching learning off keeps it. */
    var replayLedger: com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger? = null
    /** Tasks an approved executor habit proposes for an objective; each is gated when added. Null while memory is not attached. */
    /** True while memory is attached and habit learning is switched on; replay learns and replays only then. */
    var habitLearningOn: () -> Boolean = { false }
    /** The keeper's text-habit formation settings; the defaults while memory is not attached. */
    var habitFormationSettings: () -> com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings = { com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings() }
    /** Changes the formation settings in the memory settings; a no-op while memory is not attached. */
    var updateHabitFormation: ((com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings) -> Unit) = {}
    var habitStepProposer: (suspend (String) -> List<com.hereliesaz.geministrator.domain.TaskDefinition>)? = null
    /** The memory settings an agent queen may set; null while memory is not attached. */
    internal var values: MemoryValuePort? = null
    /** What became of the habits and procedures the app chose, as believed now; null while there is no record. The app sets it, not memory. */
    var choiceRecord: (suspend () -> com.hereliesaz.geministrator.workflow.improvement.ChoiceOutcomeLedger?)? = null
    /** The one task an approved executor habit an agent chose (`proc:<operation>@<version>`) proposes, or why not; null while memory is not attached. */
    var habitRefProposer: (suspend (ref: String, idPrefix: String) -> com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result)? = null

    /**
     * The one task the habit [ref] proposes for the lineage of [workflowId] (a run that may not be on screen or even unfinished), or why
     * not. For a launch an event made with no run to add the step to ([com.hereliesaz.geministrator.workflow.HabitLaunching]).
     */
    var habitLaunchProposer: (suspend (workflowId: String, ref: String, idPrefix: String) -> com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result)? = null

    /**
     * The chained tasks the sequence reference [ref] (`seq:<op>><op>...`) proposes for the lineage of [workflowId], or why not. For an event's
     * recall of a multi-step macro ([com.hereliesaz.geministrator.workflow.HabitLaunching], [com.hereliesaz.geministrator.workflow.HabitLiveFiring]).
     */
    var habitSequenceProposer: (suspend (workflowId: String, ref: String, idPrefix: String) -> com.hereliesaz.geministrator.memory.procedural.HabitInvocation.SequenceResult)? = null

    /** The body of an action habit by its sidecar address, for the run's workflow; null while memory is not attached or there is none. */
    var actionBodyReader: (suspend (workflowId: String, address: String) -> com.hereliesaz.geministrator.memory.procedural.ActionBody?)? = null
    /** The bank ids of the runs that continue [workflowId], then of its project and repository ([projectId] when planning a new run); empty while memory is not attached. */
    var heredityBanks: suspend (workflowId: String, projectId: String?) -> List<String> = { _, _ -> emptyList() }
    /**
     * What the uses of the action habit [operation] were: whether it asks before it replays, and whether it only reads. Null while
     * memory is not attached or there is no such habit; [com.hereliesaz.geministrator.workflow.HabitApproval] then asks.
     */
    var actionHabitUse: (suspend (operation: String) -> com.hereliesaz.geministrator.memory.procedural.ActionHabitUse?)? = null
    /**
     * Told of every workflow event as it is appended, so the cue that recalls a memory can come from the session's events (a CI
     * report, a failed task) and not only from what an agent says ([EventCues]). Answers the references (`proc:<operation>@<version>`)
     * of the action habits the event's cue recalls; never affects the run. Null does nothing.
     */
    var eventCueSink: (suspend (com.hereliesaz.geministrator.events.WorkflowEvent) -> List<String>)? = null

    /**
     * The same read for text that is no event: a message the keeper sent to an agent of [workflowId]. Answers the action habits its words recall.
     * Null does nothing.
     */
    var textCueSink: (suspend (workflowId: String, text: String) -> List<String>)? = null

    /**
     * Told of every workflow event as it is appended, so the live agents of its run can be cued by it as they are by what they and the
     * keeper say ([EventCues]). Hands the event on and returns at once: it never delays the append. Null does nothing.
     */
    var workflowEventCue: ((com.hereliesaz.geministrator.events.WorkflowEvent) -> Unit)? = null

    /**
     * Of these `memory-node:<id>` addresses, each to the roles that wrote it, from the memory bank of one workflow run (Echo reads who wrote
     * what a creature read). Empty when no memory layer is attached or the run has no bank: unknown, not "self".
     */
    var memoryAuthors: suspend (workflowRunId: String, addresses: Set<String>) -> Map<String, Set<com.hereliesaz.geministrator.domain.RoleDefinitionId>> =
        { _, _ -> emptyMap() }

    /**
     * Unlinked memory pairs for a goal, one plain line each (`anchor × remote via hub`; see [BisociationSource]), read from the heredity of the
     * plan: the banks of the runs it continues and of its project and repository. Empty when memory is not attached or there are none.
     */
    var bisociationCandidates: suspend (goal: String, runIds: List<String>, projectId: String?) -> List<String> = { _, _, _ -> emptyList() }

    fun reset() {
        bisociationCandidates = { _, _, _ -> emptyList() }
        memoryAuthors = { _, _ -> emptyMap() }
        observer = NoOpMemorySessionObserver
        promptContextProvider = NoOpMemoryPromptContextProvider
        procedureTraceSink = NoOpProcedureTraceSink
        procedureTraceReader = NoOpProcedureTraceReader
        cautionClerk = null
        habitStepProposer = null
        habitRefProposer = null
        habitLaunchProposer = null
        habitSequenceProposer = null
        actionBodyReader = null
        actionHabitUse = null
        eventCueSink = null
        textCueSink = null
        workflowEventCue = null
        habitLearningOn = { false }
        habitFormationSettings = { com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings() }
        updateHabitFormation = {}
        values = null
    }
}
