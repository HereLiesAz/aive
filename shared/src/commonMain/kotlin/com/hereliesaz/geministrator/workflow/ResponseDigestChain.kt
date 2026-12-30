package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.ChainStatus
import com.hereliesaz.geministrator.events.ProviderResponseRecorded
import com.hereliesaz.geministrator.events.ResponseRecordFault
import com.hereliesaz.geministrator.events.ResponseRecordMismatch
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.log.logText
import com.hereliesaz.geministrator.persistence.WorkflowEventRepository
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A provider session's responses, hash-chained (docs/THREAT_MODEL.md, "Provider response record"). Each link commits to
 * the link before it, the session, the response's number in it and the response's SHA-256.
 */
internal object ResponseDigestChain {
    val GENESIS_DIGEST: String = "0".repeat(64)

    fun link(previousChainSha256: String, sessionId: String, sequence: Long, payloadSha256: String): String =
        Sha256.hex("$previousChainSha256|$sessionId|$sequence|$payloadSha256".encodeToByteArray())

    /**
     * The numbers of the [entries] (one session's, in any order) that do not follow from the entry before them: one that was
     * edited, or the first after a missing one. Empty when the chain holds. An entry cut from the end leaves no trace here;
     * the run's own event chain covers that ([com.hereliesaz.geministrator.events.EventChain]).
     */
    fun breaks(entries: List<ProviderResponseRecorded>): List<Long> {
        var previous = GENESIS_DIGEST
        var expected = 1L
        val broken = mutableListOf<Long>()
        for (entry in entries.sortedBy { it.sequence }) {
            val link = link(previous, entry.providerRunId.value, entry.sequence, entry.payloadSha256)
            if (entry.sequence != expected || entry.chainSha256 != link) broken += entry.sequence
            previous = entry.chainSha256
            expected = entry.sequence + 1L
        }
        return broken
    }
}

/** What one response was, as its record keeps it: a digest of its text and, for an artifact, of the name it came under. */
internal data class ResponseDigest(val payloadSha256: String, val artifactKey: String? = null) {
    companion object {
        fun ofMessage(content: String) = ResponseDigest(Sha256.hex("msg|$content".encodeToByteArray()))

        fun of(artifact: ProviderArtifact) = ofArtifact(artifact.kind.name, artifact.label, artifact.uri, artifact.textContent)

        fun of(artifact: ArtifactRef) = ofArtifact(artifact.kind.name, artifact.label, artifact.uri, artifact.textContent)

        /** Each part is written with its length, so no text can be moved from one part to the next without a new digest. */
        private fun ofArtifact(kind: String, label: String, uri: String?, text: String?): ResponseDigest {
            val key = listOf(kind, label, uri.orEmpty()).joinToString("") { "${it.length}:$it" }
            return ResponseDigest(
                payloadSha256 = Sha256.hex("artifact|$key|${text.orEmpty()}".encodeToByteArray()),
                artifactKey = Sha256.hex("artifact-key|$key".encodeToByteArray()),
            )
        }
    }
}

/**
 * Keeps each session's response chain in its run's event journal and checks it when the session is resumed ([open]) and
 * when the run is read back ([checkRun]).
 *
 * A finding is written to the run's journal as [ResponseRecordMismatch], which the chat and the Log say, once for each
 * thing found. Nothing is refused, hidden or stopped: the same words twice are an ordinary answer, and a run whose record
 * does not match goes on.
 */
internal class ProviderResponseRecord(
    private val events: WorkflowEventRepository,
    private val now: () -> Long,
) {
    private class Session(
        val run: WorkflowRunId,
        val task: TaskDefinitionId,
        var head: String,
        var sequence: Long,
        /** What was recorded before this resume, for a provider that delivers its finished answers again; empty otherwise. */
        val earlier: List<ResponseDigest>,
    )

    private val mutex = Mutex()
    private val sessions = mutableMapOf<ManagedSessionHandle, Session>()

    /** Starts or resumes [handle]'s chain in [run]'s journal. [redelivers]: `AgentProvider.redeliversAnswers`. */
    suspend fun open(handle: ManagedSessionHandle, run: WorkflowRunId, task: TaskDefinitionId, resumed: Boolean, redelivers: Boolean) =
        mutex.withLock {
            if (handle in sessions) return@withLock
            val journal = if (resumed) events.forRun(run) else emptyList()
            val held = journal.filterIsInstance<ProviderResponseRecorded>()
                .filter { it.providerId == handle.providerId && it.providerRunId == handle.providerRunId }
                .sortedBy { it.sequence }
            reportBreaks(run, held, journal)
            sessions[handle] = Session(
                run = run,
                task = task,
                head = held.lastOrNull()?.chainSha256 ?: ResponseDigestChain.GENESIS_DIGEST,
                sequence = held.lastOrNull()?.sequence ?: 0L,
                earlier = if (redelivers) held.map { ResponseDigest(it.payloadSha256, it.artifactKey) } else emptyList(),
            )
        }

    /** Adds [response] to [handle]'s chain; one already recorded before the resume is the provider's own copy of it and is not added again. */
    suspend fun record(handle: ManagedSessionHandle, response: ResponseDigest, label: String?) = mutex.withLock {
        val session = sessions[handle] ?: return@withLock
        if (session.earlier.any { it.payloadSha256 == response.payloadSha256 }) return@withLock
        if (response.artifactKey != null && session.earlier.any { it.artifactKey == response.artifactKey }) {
            report(
                session.run, session.task, ResponseRecordFault.AnswerChanged,
                "${handle.providerRunId.value}:${response.artifactKey}", label, events.forRun(session.run),
            )
        }
        val sequence = session.sequence + 1L
        val link = ResponseDigestChain.link(session.head, handle.providerRunId.value, sequence, response.payloadSha256)
        events.append(
            ProviderResponseRecorded(
                workflowRunId = session.run,
                taskDefinitionId = session.task,
                providerId = handle.providerId,
                providerRunId = handle.providerRunId,
                sequence = sequence,
                payloadSha256 = response.payloadSha256,
                artifactKey = response.artifactKey,
                chainSha256 = link,
                occurredAtEpochMillis = now(),
            ),
        )
        session.head = link
        session.sequence = sequence
    }

    suspend fun forget(handle: ManagedSessionHandle) {
        mutex.withLock { sessions.remove(handle) }
    }

    /**
     * Checks everything [run] keeps of what its providers said: the run's own event chain ([journal]), each session's
     * chain, and the text of each artifact against the answers recorded under its name. An artifact whose name was never
     * recorded (the app or the keeper made it) is not judged.
     */
    suspend fun checkRun(run: WorkflowRun, journal: ChainStatus) = mutex.withLock {
        val held = events.forRun(run.id)
        if (journal is ChainStatus.Altered) {
            report(run.id, null, ResponseRecordFault.JournalAltered, run.id.value, null, held)
        }
        val recorded = held.filterIsInstance<ProviderResponseRecorded>()
        recorded.groupBy { it.providerId to it.providerRunId }.values.forEach { reportBreaks(run.id, it, held) }
        val byTask = recorded.filter { it.artifactKey != null }.groupBy { it.taskDefinitionId }
        // A session that is open now may have an answer in the run a moment before it is in the journal.
        val open = sessions.keys.mapTo(mutableSetOf()) { it.taskRunId }
        run.taskRuns.values.filter { it.id !in open }.forEach { taskRun ->
            val known = byTask[taskRun.taskDefinitionId] ?: return@forEach
            taskRun.artifacts.forEach { artifact ->
                val digest = ResponseDigest.of(artifact)
                val named = known.filter { it.artifactKey == digest.artifactKey }
                if (named.isNotEmpty() && named.none { it.payloadSha256 == digest.payloadSha256 }) {
                    report(run.id, taskRun.taskDefinitionId, ResponseRecordFault.ArtifactAltered, artifact.id.value, artifact.label, held)
                }
            }
        }
    }

    private suspend fun reportBreaks(run: WorkflowRunId, entries: List<ProviderResponseRecorded>, held: List<WorkflowEvent>) {
        val session = entries.firstOrNull() ?: return
        ResponseDigestChain.breaks(entries).forEach { sequence ->
            report(run, session.taskDefinitionId, ResponseRecordFault.ChainBroken, "${session.providerRunId.value}:$sequence", null, held)
        }
    }

    /** Writes one finding, unless [held] (the run's journal) already has it. */
    private suspend fun report(
        run: WorkflowRunId,
        task: TaskDefinitionId?,
        fault: ResponseRecordFault,
        subject: String,
        label: String?,
        held: List<WorkflowEvent>,
    ) {
        if (held.any { it is ResponseRecordMismatch && it.fault == fault && it.subject == subject }) return
        val finding = ResponseRecordMismatch(
            workflowRunId = run,
            taskDefinitionId = task,
            fault = fault,
            subject = subject,
            label = label,
            occurredAtEpochMillis = now(),
        )
        events.append(finding)
        AppLog.record("answers", finding.logText())
    }
}
