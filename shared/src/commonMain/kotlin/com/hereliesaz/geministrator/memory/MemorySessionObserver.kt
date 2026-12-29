package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

interface MemorySessionObserver {
    suspend fun onSessionStarted(handle: ManagedSessionHandle, request: AgentTaskRequest)

    /** Reconstructed session, not a new provider invocation. Legacy observers retain their start behavior. */
    suspend fun onSessionReconnected(handle: ManagedSessionHandle, request: AgentTaskRequest) =
        onSessionStarted(handle, request)

    suspend fun onSessionEvent(handle: ManagedSessionHandle, event: AgentEvent)

    /**
     * [onSessionEvent] with a way to answer the running session: [reply] sends a message into it
     * (memory cues and recalls) and reports whether the provider accepted it.
     */
    suspend fun onSessionEvent(
        handle: ManagedSessionHandle,
        event: AgentEvent,
        reply: suspend (String) -> ProviderActionResult,
    ) = onSessionEvent(handle, event)

    suspend fun onSessionFinished(handle: ManagedSessionHandle, status: ManagedSessionStatus)

    /**
     * The agent wrote `/remindme`: send the session so far to memory now. Only the parts not yet
     * sent go; the capture stays, and the end of the session sends what comes after. Nothing is
     * answered back.
     */
    suspend fun onRemindMe(handle: ManagedSessionHandle) = Unit

    /**
     * Incoming conversational text on its way into a running session, whether from the Keeper or
     * a peer. Returns the original text with the recipient's authorized cue cloud appended as
     * reference data. This hook does not bank the message or assign it Keeper provenance.
     * Observers without recall return it unchanged.
     */
    suspend fun annotateUserMessage(handle: ManagedSessionHandle, text: String): String = text

    /**
     * Memory is about to send [message] into a session. An echo of exactly that text is memory's own
     * and is not banked again; any other message, whatever it starts with, is the agent's.
     */
    suspend fun noteIssued(message: String) = Unit

    /**
     * Memory delivered [message] into the session of [handle], recalling the memories [recalled] (their ids). Remembering is part of the
     * memory (`docs/architecture/RECONSOLIDATION.md`): the recollection is saved with the session, with the ids, so the engine can link what
     * the session produced to what was recalled. An echo of the same text is still not banked twice (see [noteIssued]).
     */
    suspend fun noteRecollection(handle: ManagedSessionHandle, message: String, recalled: List<String>) = Unit

    /** The keeper sent [text] into the running session; the whole session is experience, so it is banked. */
    suspend fun onKeeperMessage(handle: ManagedSessionHandle, text: String) = Unit
}

/** First line of every message memory sends into a session, so it is never banked or re-read as the agent's own. */
const val MEMORY_MESSAGE_MARKER: String = "⟦memory⟧"

data object NoOpMemorySessionObserver : MemorySessionObserver {
    override suspend fun onSessionStarted(handle: ManagedSessionHandle, request: AgentTaskRequest) = Unit
    override suspend fun onSessionEvent(handle: ManagedSessionHandle, event: AgentEvent) = Unit
    override suspend fun onSessionFinished(handle: ManagedSessionHandle, status: ManagedSessionStatus) = Unit
}

/**
 * Collects the useful episodic trace while a spawn is alive, then hands one immutable envelope to
 * the serialized consolidation queue. Everything the session says is banked, whole (progress, approvals, completion and usage as
 * labelled parts), and once: memory's own injected cues (see [noteIssued]) are not banked again as their echo, and prompt text the request
 * repeats is one part. A long session is held in shards.
 */
class QueuedMemorySessionObserver(
    private val queue: MemoryConsolidationQueue,
    private val nowEpochMillis: () -> Long = ::systemNowEpochMillis,
    /** At most one crash-journal write per capture in this many milliseconds (0 journals every part). */
    private val journalIntervalMillis: Long = DEFAULT_JOURNAL_INTERVAL_MILLIS,
) : MemorySessionObserver {
    /**
     * Where what has not yet reached memory is kept, so a crash loses nothing and nothing is sent twice
     * after a restart. Set by the controller; absent, captures live in memory only.
     */
    var journal: MemoryCaptureJournal? = null

    /**
     * Where a trailing journal write runs: a part that arrives inside the journal interval is written once the
     * interval ends, so a session that then goes quiet still has it on disk. Absent, only the next part writes.
     */
    var flushScope: CoroutineScope? = null

    private data class Capture(
        val request: AgentTaskRequest,
        val userPrompt: String,
        val parts: MutableList<MemorySessionPart>,
        /** Host-bound identity from the initial or reconstructed session, never event text. */
        val specialistId: String?,
        /** How many of [parts] have already been sent to the queue (the cursor). */
        var sentParts: Int = 0,
        /** How many closed shards of the current send cycle are stored in the journal (`<session>#shard#<n>`), in order. */
        var shards: Int = 0,
        /** How many envelopes this capture has sent; keeps episode ids unique per envelope. */
        var sends: Int = 0,
        /** When the journal was last written for this capture; null until the first write. */
        var journaledAt: Long? = null,
        /** The time the envelope being built carries; fixed until it is sent so a journaled copy and the sent one share an episode id. */
        var closedAt: Long? = null,
        /** The write waiting for the journal interval to end, if any. */
        var trailingFlush: Job? = null,
        /** Held for a whole send (snapshot, enqueue, cursor move) so envelopes of one capture reach the queue in order. */
        val sendLock: Mutex = Mutex(),
    ) {
        /** Adds [part]; streamed thinking joins the unsent thinking before it so a streamed thought stays one part. */
        fun add(part: MemorySessionPart) {
            val last = parts.lastOrNull()
            if (part.label == THINKING_LABEL && parts.size > sentParts && last != null && last.label == part.label) {
                parts[parts.size - 1] = last.copy(text = last.text + part.text)
            } else {
                parts.add(part)
            }
        }
    }

    private val mutex = Mutex()
    private val captures = mutableMapOf<ManagedSessionHandle, Capture>()
    private val issued = ArrayDeque<String>()

    override suspend fun noteIssued(message: String) {
        mutex.withLock {
            issued.addLast(message.trim())
            while (issued.size > MAX_ISSUED_MESSAGES) issued.removeFirst()
        }
    }

    override suspend fun noteRecollection(handle: ManagedSessionHandle, message: String, recalled: List<String>) {
        if (message.isBlank() || recalled.isEmpty()) return
        val part = MemorySessionPart(
            MemorySourceKind.Message, RECOLLECTION_LABEL, message,
            recalled = recalled.distinct().take(MAX_RECALLED_PER_PART),
        )
        val capture = mutex.withLock { captures[handle]?.also { it.add(part) } } ?: return
        shardIfLarge(handle, capture)
        journalUnsent(handle, capture)
    }

    override suspend fun onSessionStarted(handle: ManagedSessionHandle, request: AgentTaskRequest) {
        val userPrompt = userPromptOf(request)
        val initialParts = mutableListOf<MemorySessionPart>()
        // The request says the same text in more than one place (the objective is also the "Task" block, the role is also the end of the
        // role instructions). Text the session's prompt or an earlier part already ends with is that text again, not more of it.
        fun addPrompt(kind: MemorySourceKind, label: String, text: String) {
            val said = text.trim()
            if (said.isEmpty()) return
            val held = initialParts.map { it.text.trim() } + userPrompt
            if (held.none { it == said || it.endsWith("\n\n$said") }) initialParts += MemorySessionPart(kind, label, text)
        }
        // A session reconnected after its task or role was removed supplies no prompt text, so there is none to bank.
        addPrompt(MemorySourceKind.Objective, "Task objective", request.objective)
        addPrompt(MemorySourceKind.Role, "Role instructions", request.roleInstructions)
        request.acceptanceCriteria.forEachIndexed { index, criterion ->
            initialParts += MemorySessionPart(
                MemorySourceKind.PromptContext,
                "Acceptance criterion ${index + 1}",
                criterion.description,
            )
        }
        request.promptContext.stablePrefix.forEach { block -> addPrompt(MemorySourceKind.PromptContext, block.label, block.content) }
        // The memories the prompt's recall blocks carried (the request names them); what memory recalled into the prompt is saved with the
        // session as a recollection, with those ids, not dropped (docs/architecture/RECONSOLIDATION.md).
        val promptRecalled = request.recalledMemoryAddresses
            .mapNotNull { address -> address.removePrefix(MEMORY_NODE_ADDRESS_PREFIX).takeIf { it != address && it.isNotBlank() } }
            .distinct().take(MAX_RECALLED_PER_PART)
        request.promptContext.dynamicContext.forEach { block ->
            val recollection = block.label.equals(MEMORY_RECALL_PROMPT_LABEL, ignoreCase = true) ||
                block.label.equals(MEMORY_TIMELINE_PROMPT_LABEL, ignoreCase = true)
            if (recollection) {
                initialParts += MemorySessionPart(MemorySourceKind.Message, RECOLLECTION_LABEL, block.content, recalled = promptRecalled)
            } else {
                addPrompt(MemorySourceKind.PromptContext, block.label, block.content)
            }
        }
        request.contextArtifacts.forEach { artifact ->
            val evidence = buildString {
                append(artifact.label)
                artifact.uri?.takeIf(String::isNotBlank)?.let { append("\nURI: ").append(it) }
                artifact.textContent?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
                if (artifact.metadata.isNotEmpty()) {
                    append("\nMetadata: ")
                    append(artifact.metadata.entries.joinToString { "${it.key}=${it.value}" })
                }
            }
            initialParts += MemorySessionPart(MemorySourceKind.Artifact, "Input artifact", evidence)
        }

        beginCapture(handle, Capture(request, userPrompt, initialParts, specialistOf(handle)))
    }

    /**
     * The start already kept the session's prompt (in the queue, or in the journal the next start sends on), so only what the session says
     * from here on is new. Counting from the second envelope keeps the prompt from being banked again.
     */
    override suspend fun onSessionReconnected(handle: ManagedSessionHandle, request: AgentTaskRequest) =
        beginCapture(handle, Capture(request, userPromptOf(request), mutableListOf(), specialistOf(handle), sends = 1))

    private suspend fun beginCapture(handle: ManagedSessionHandle, fresh: Capture) {
        val capture = mutex.withLock { captures.getOrPut(handle) { fresh } }
        journalUnsent(handle, capture, force = true)
    }

    private fun userPromptOf(request: AgentTaskRequest): String = request.promptContext.stablePrefix
        .firstOrNull { it.label.equals("Workflow objective", ignoreCase = true) }
        ?.content
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: request.objective.trim().ifEmpty { CONTEXTLESS_SESSION_PROMPT }

    private fun specialistOf(handle: ManagedSessionHandle): String? = handle.specialistId?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }

    override suspend fun onSessionEvent(handle: ManagedSessionHandle, event: AgentEvent) {
        val part = when (event) {
            is AgentEvent.PlanGenerated -> MemorySessionPart(
                MemorySourceKind.Plan,
                "Agent plan",
                event.summary,
            )
            // Memory's own injected cues and recalls (the exact text it sent, noted by noteIssued) are not
            // experience to bank again. A marker at the start of an agent's own message proves nothing:
            // the agent writes its text, so that cannot be a way to keep a message out of memory.
            is AgentEvent.Message -> if (MemoryRemindMeCommand.isOnly(event.content) || mutex.withLock { event.content.trim() in issued }) null else MemorySessionPart(
                MemorySourceKind.Message,
                "Agent message",
                event.content,
            )
            is AgentEvent.ArtifactProduced -> {
                val artifact = event.artifact
                val content = buildString {
                    append(artifact.label)
                    artifact.uri?.takeIf(String::isNotBlank)?.let { append("\nURI: ").append(it) }
                    artifact.textContent?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
                    if (artifact.metadata.isNotEmpty()) {
                        append("\nMetadata: ")
                        append(artifact.metadata.entries.joinToString { "${it.key}=${it.value}" })
                    }
                }
                MemorySessionPart(MemorySourceKind.Artifact, "Produced artifact", content)
            }
            is AgentEvent.Failed -> MemorySessionPart(
                MemorySourceKind.Failure,
                "Agent failure",
                event.reason,
            )
            // The whole session is context: reasoning is banked as well as watched for recall triggers.
            is AgentEvent.Thinking -> MemorySessionPart(
                MemorySourceKind.AgentNote,
                THINKING_LABEL,
                event.content,
            )
            // Progress, approvals, completion and usage are banked too, labelled by what they are.
            is AgentEvent.PlanApproved -> MemorySessionPart(MemorySourceKind.Plan, "Plan approved", "The plan was approved.")
            is AgentEvent.Progress -> MemorySessionPart(
                MemorySourceKind.Other,
                "Agent progress",
                event.message + (event.fraction?.let { " (fraction=$it)" } ?: ""),
            )
            // The action as the app saw it, whole: exact arguments and the server's raw result, in the one text the memory layer
            // can read back (ActionFrameText). Banked like everything else; the frame is trusted by this part's kind alone.
            is AgentEvent.ActionPerformed -> MemorySessionPart(MemorySourceKind.Action, ACTION_LABEL, ActionFrameText.render(event.action))
            is AgentEvent.Completed -> MemorySessionPart(MemorySourceKind.Other, "Agent completed", "The agent reported completion.")
            is AgentEvent.UsageReported -> MemorySessionPart(MemorySourceKind.Other, "Usage reported", usageText(event))
        } ?: return

        if (part.text.isBlank()) return
        val capture = mutex.withLock { captures[handle]?.also { it.add(part) } } ?: return
        shardIfLarge(handle, capture)
        journalUnsent(handle, capture)
    }

    override suspend fun onKeeperMessage(handle: ManagedSessionHandle, text: String) {
        if (text.isBlank()) return
        val part = MemorySessionPart(MemorySourceKind.Message, "Keeper message", text)
        val capture = mutex.withLock { captures[handle]?.also { it.add(part) } } ?: return
        shardIfLarge(handle, capture)
        journalUnsent(handle, capture)
    }

    override suspend fun onSessionFinished(handle: ManagedSessionHandle, status: ManagedSessionStatus) {
        // Unknown is an ending too (the provider dropped the session): without it the capture would stay forever.
        if (status != ManagedSessionStatus.Completed && status != ManagedSessionStatus.Failed &&
            status != ManagedSessionStatus.Unknown
        ) {
            return
        }
        val capture = mutex.withLock { captures[handle] } ?: return
        capture.sendLock.withLock {
            sendLocked(
                handle,
                capture,
                MemorySessionPart(
                    kind = if (status == ManagedSessionStatus.Failed) MemorySourceKind.Failure else MemorySourceKind.Other,
                    label = "Terminal status",
                    text = status.name,
                ),
            )
            // A keeper message can land while the terminal envelope is being sent: send what came in, then let go.
            while (true) {
                val finished = mutex.withLock {
                    val done = capture.sentParts >= capture.parts.size
                    if (done && captures[handle] === capture) captures.remove(handle)
                    done
                }
                if (finished) break
                sendLocked(handle, capture, terminal = null)
            }
        }
    }

    override suspend fun onRemindMe(handle: ManagedSessionHandle) {
        val capture = mutex.withLock { captures[handle] } ?: return
        send(handle, capture, terminal = null)
    }

    /**
     * Closes a shard once the unsent text passes [SESSION_SHARD_THRESHOLD_CHARS]: the unsent parts so far (a contiguous
     * slice that starts where the previous shard ended) are stored in the journal as `<session>#shard#<n>` and leave
     * memory. Nothing is enqueued and nothing is consolidated: the whole chat is processed once, at the end of the
     * session, from all shards in order plus the tail ([sendLocked]). Without a journal, or if its write fails, the
     * slice simply stays in memory; nothing is ever cut.
     */
    private suspend fun shardIfLarge(handle: ManagedSessionHandle, capture: Capture) {
        val target = journal ?: return
        capture.sendLock.withLock {
            val snapshot = mutex.withLock {
                val slice = capture.parts.subList(capture.sentParts, capture.parts.size).toList()
                if (slice.sumOf { it.text.length.toLong() } < SESSION_SHARD_THRESHOLD_CHARS) return
                Triple(slice, capture.shards, capture.closedAt ?: nowEpochMillis().also { capture.closedAt = it })
            }
            val (slice, index, closedAt) = snapshot
            val run = handle.providerRunId.value
            val shard = envelopeOf(handle, capture, slice, capture.sends, closedAt)
            // One atomic journal write: the shard exists and the live record no longer holds the same parts.
            val ok = runCatchingCancellable { target.recordAll(mapOf(shardKey(run, index) to shard, run to null)) }
                .onFailure { AppLog.record("memory", "A memory shard could not be stored and stays in memory: ${it.message ?: it::class.simpleName}") }
                .isSuccess
            if (!ok) return
            mutex.withLock {
                // The slice is the front of the unsent parts (later parts only append), so drop exactly that many.
                capture.parts.subList(capture.sentParts, capture.sentParts + slice.size).clear()
                capture.shards++
                capture.journaledAt = null
            }
            journalUnsent(handle, capture, force = true)
        }
    }

    /**
     * Sends the parts after the capture's cursor (plus [terminal], if any) as one envelope and moves
     * the cursor past them only once the queue has them, so each part reaches memory exactly once and a
     * failed send is retried with the same parts. Nothing new and no terminal part: nothing is sent.
     * The capture itself is kept.
     */
    private suspend fun send(handle: ManagedSessionHandle, capture: Capture, terminal: MemorySessionPart?) {
        capture.sendLock.withLock { sendLocked(handle, capture, terminal) }
    }

    /** [send] for a caller that already holds the capture's send lock. */
    private suspend fun sendLocked(handle: ManagedSessionHandle, capture: Capture, terminal: MemorySessionPart?) {
        val run = handle.providerRunId.value
        // Shards already closed hold the earlier, contiguous slices of this chat: they go first, in order, in the one envelope.
        val shardKeys = (0 until capture.shards).map { shardKey(run, it) }
        val storedShards = readShards(handle, capture, shardKeys)
        val (fresh, sequence, closedAt) = mutex.withLock {
            val fresh = capture.parts.subList(capture.sentParts, capture.parts.size).toList()
            if (fresh.isEmpty() && terminal == null && shardKeys.isEmpty()) return
            Triple(fresh, capture.sends, capture.closedAt ?: nowEpochMillis().also { capture.closedAt = it })
        }
        val tail = envelopeOf(handle, capture, fresh + listOfNotNull(terminal), sequence, closedAt)
        queue.enqueueSession(tail.copy(parts = storedShards.flatMap { it.parts } + tail.parts))
        val more = mutex.withLock {
            capture.shards = 0
            capture.sentParts += fresh.size
            // The sent parts are in the queue: drop them so a long session holds only what is still unsent.
            if (capture.sentParts > 0) {
                capture.parts.subList(0, capture.sentParts).clear()
                capture.sentParts = 0
            }
            capture.sends++
            capture.closedAt = null
            capture.journaledAt = null
            capture.sentParts < capture.parts.size
        }
        // Only once it is in the queue does the journal let go of it: a failure above keeps it for the restart.
        // Parts that arrived while it was being sent stay journaled.
        if (more) {
            runCatchingCancellable { journal?.recordAll(shardKeys.associateWith { null }) }
            journalUnsent(handle, capture, force = true)
        } else {
            runCatchingCancellable { journal?.recordAll(shardKeys.associateWith { null } + (run to null)) }
        }
    }

    /**
     * The closed shards at [shardKeys], in order. If the journal cannot be read now the send fails with it, so the shards and the tail stay
     * journaled and the next start sends them all. A shard the journal reads but no longer holds whole is logged and the rest is sent.
     */
    private suspend fun readShards(handle: ManagedSessionHandle, capture: Capture, shardKeys: List<String>): List<MemorySessionEnvelope> {
        if (shardKeys.isEmpty()) return emptyList()
        val held = checkNotNull(journal) { "The journal that holds this session's shards is gone" }
        val shards = try {
            shardKeys.map { held.get(it) }
        } catch (failure: Exception) {
            journalUnsent(handle, capture, force = true)
            throw failure
        }
        val lost = shardKeys.filterIndexed { index, _ -> shards[index] == null }
        if (lost.isNotEmpty()) AppLog.record("memory", "Part of a session could not be read back and is missing from its memory: ${lost.joinToString()}")
        return shards.filterNotNull()
    }

    private fun envelopeOf(
        handle: ManagedSessionHandle,
        capture: Capture,
        parts: List<MemorySessionPart>,
        sequence: Int,
        closedAt: Long,
    ): MemorySessionEnvelope {
        val request = capture.request
        val context = request.orchestrationContext
        val cacheNamespace = request.promptContext.cacheNamespace
        val fallbackRoleId = cacheNamespace
            ?.substringAfter(':', missingDelimiterValue = "")
            ?.takeIf(String::isNotBlank)
        return MemorySessionEnvelope(
            sourceSessionId = handle.providerRunId.value,
            projectId = context.projectId?.value,
            // The workflow whose bank this session's memory goes to (a session outside any workflow is its own).
            workflowRunId = memoryWorkflowOf(request, handle.providerRunId.value),
            workflowDefinitionId = context.workflowDefinitionId?.value,
            taskRunId = request.taskRunId.value,
            taskDefinitionId = context.taskDefinitionId?.value,
            roleId = context.roleId?.value ?: fallbackRoleId,
            // Banked as supplied: the memory layer makes no judgment about what goes in, so nothing is scrubbed or cut here.
            userPrompt = capture.userPrompt,
            parts = parts.map { part ->
                // Only actual provider Message events receive the host identity. Prompt context,
                // Keeper messages, thoughts and artifacts cannot manufacture this attribution.
                val label = if (part.kind == MemorySourceKind.Message && part.label == "Agent message" &&
                    capture.specialistId != null) "Agent message; managed specialist=${capture.specialistId}" else part.label
                part.copy(label = label)
            },
            closedAtEpochMillis = closedAt,
            sequence = sequence,
        )
    }

    /**
     * Keeps what [capture] holds past its cursor in the crash journal (at most once per
     * [journalIntervalMillis] unless [force]d), so the parts survive a crash and, once sent, are not sent again.
     */
    private suspend fun journalUnsent(handle: ManagedSessionHandle, capture: Capture, force: Boolean = false) {
        val target = journal ?: return
        val now = nowEpochMillis()
        val snapshot = mutex.withLock {
            val last = capture.journaledAt
            if (!force && last != null && now - last < journalIntervalMillis) {
                scheduleTrailingFlush(handle, capture, journalIntervalMillis - (now - last))
                return
            }
            capture.journaledAt = now
            Triple(
                capture.parts.subList(capture.sentParts, capture.parts.size).toList(),
                capture.sends,
                capture.closedAt ?: now.also { capture.closedAt = it },
            )
        }
        val (fresh, sequence, closedAt) = snapshot
        // A session that has said nothing yet still has its prompt, which only its first envelope carries.
        if (fresh.isEmpty() && (sequence > 0 || capture.shards > 0)) return
        // A journal write that fails (a full disk, a store limit) must not be silent: the crash copy is then stale.
        runCatchingCancellable {
            target.record(handle.providerRunId.value, envelopeOf(handle, capture, fresh, sequence, closedAt))
        }.onFailure { AppLog.record("memory", "The memory crash journal could not be written: ${it.message ?: it::class.simpleName}") }
    }

    /** Called with the mutex held: one write after [delayMillis], so a part skipped by the interval is not left for the next one. */
    private fun scheduleTrailingFlush(handle: ManagedSessionHandle, capture: Capture, delayMillis: Long) {
        val scope = flushScope ?: return
        if (capture.trailingFlush?.isActive == true) return
        capture.trailingFlush = scope.launch {
            delay(delayMillis.coerceAtLeast(1L))
            journalUnsent(handle, capture, force = true)
        }
    }
}

/**
 * How much unsent captured text (in characters) a session holds in memory before that slice is closed and stored in the
 * journal as a shard. This decides only when a slice is closed and stored (to keep memory and the live journal record
 * bounded); nothing is consolidated until the session ends.
 */
const val SESSION_SHARD_THRESHOLD_CHARS: Int = 200_000

private fun usageText(event: AgentEvent.UsageReported): String = buildList {
    event.inputTokens?.let { add("inputTokens=$it") }
    event.outputTokens?.let { add("outputTokens=$it") }
    event.costUsd?.let { add("costUsd=$it") }
    event.cacheHitFraction?.let { add("cacheHitFraction=$it") }
    event.latencyMillis?.let { add("latencyMillis=$it") }
    if (event.costUnknown) add("costUnknown=true")
    if (event.tokensAvoided != 0L) add("tokensAvoided=${event.tokensAvoided}")
}.joinToString(", ").ifBlank { "Usage reported with no figures." }

private const val THINKING_LABEL = "Agent thinking"

/** The label of a part that is an action. */
internal const val ACTION_LABEL = "Action"

/** The label of a part that is a recollection: what memory delivered, saved again with the session. */
internal const val RECOLLECTION_LABEL = "Recollection"

/** Most memories one recollection names; a cue cloud or a deep recall is bounded already, this keeps a stored chunk bounded too. */
internal const val MAX_RECALLED_PER_PART = 32

/**
 * The workflow a session's memory belongs to: its workflow run (from the orchestration context, else
 * the prompt cache namespace), or, outside any workflow, the session itself as a root workflow.
 */
fun memoryWorkflowOf(request: AgentTaskRequest, sessionId: String? = null): String = memoryWorkflowOf(
    request.orchestrationContext.workflowRunId?.value
        ?: request.promptContext.cacheNamespace?.substringBefore(':')?.takeIf(String::isNotBlank),
    request.taskRunId.value,
    sessionId,
)

private const val MAX_ISSUED_MESSAGES = 128

/** The session prompt of an envelope (which may not be blank) for a session reconnected without its task or role. */
private const val CONTEXTLESS_SESSION_PROMPT = "Reconnected session whose task or role is no longer defined."

private const val DEFAULT_JOURNAL_INTERVAL_MILLIS = 2_000L

internal const val MEMORY_RECALL_PROMPT_LABEL: String = "Relevant memory"

/** The label of the prompt block that carries recalled memories read in time order. */
internal const val MEMORY_TIMELINE_PROMPT_LABEL: String = "Memory timeline"

/** How a recall block names a memory it carries (`memory-node:<id>`). */
internal const val MEMORY_NODE_ADDRESS_PREFIX: String = "memory-node:"

@OptIn(ExperimentalTime::class)
private fun systemNowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
