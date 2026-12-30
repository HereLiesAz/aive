package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.persistence.ArtifactRepository
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.workflow.LocalTestReceipt
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.research.ResearchBudget
import com.hereliesaz.geministrator.research.ResearchClaim
import com.hereliesaz.geministrator.research.MAX_RESEARCH_FACTS
import com.hereliesaz.geministrator.research.ResearchOutcome
import com.hereliesaz.geministrator.research.toAvailableTools
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Nature of a contribution, not memory eligibility or a trust classification. */
@Serializable
internal enum class EvidenceKind { Observation, CitedClaim, Hypothesis, Opinion, KeeperDecision }

@Serializable
internal data class EvidenceEntry(
    val id: String, val issueId: String, val question: String, val kind: EvidenceKind,
    val text: String, val source: String, val recordedAt: Long,
    val conversationId: String? = null, val roleId: String? = null,
    val specialistId: String? = null, val modelId: String? = null,
    /** Host-recorded author category, distinct from the source supplied by the author. */
    val recordedByKeeper: Boolean = false,
    /** Host-computed correspondence to the exact bounded research source, not a truth verdict. */
    val researchCitation: EvidenceResearchCitation? = null,
    /** Only the actual local executor result can populate this observation. */
    val localTest: EvidenceLocalTest? = null,
    /** Evidence IDs included in the prompt of this actual returned advisory contribution. */
    val promptEvidenceIds: List<String> = emptyList(),
    /** Latest retraction IDs present when the actual reply was obtained, if any. */
    val promptEvidenceRetractions: Map<String, String> = emptyMap(),
    /** The sender's declared basis for a peer claim; null for entries not from a peer claim. */
    val declaredBasis: DeclaredBasis? = null,
    /** Unverified reference IDs the sender cited (as on a peer note). */
    val citedRefs: List<String> = emptyList(),
    /** Inert: shown nowhere and used by nothing ([EvidenceBook.kept]), and kept. Evidence is not deleted. */
    val forgotten: Boolean = false,
)

/**
 * What a SENDER says a cited claim rests on. It is the sender's own label, never a host finding,
 * and no value (nor agreement among senders) means verified. Host observations use
 * [EvidenceKind.Observation] with [EvidenceLocalTest], which a peer claim can never carry.
 */
@Serializable
internal enum class DeclaredBasis { Observation, Inference, Opinion }

/** Process result independent of report content, not an acceptance-criteria verdict. */
@Serializable
internal data class EvidenceLocalTest(
    val exitCode: Int, val timedOut: Boolean, val started: Boolean,
    val checkoutCommit: String? = null,
    /** Host-recorded binding to the exact durable report and run/project; without it a receipt is local-only here. */
    val runScopeDigest: String? = null,
    val reportId: ArtifactId? = null,
    val reportFingerprint: String? = null,
)

/** Local citation evidence with source position and the actual redacted excerpt shown to the model. */
@Serializable
internal data class EvidenceResearchCitation(
    val sourceNumber: Int, val sourceType: String, val sourceName: String,
    val sourceExcerpt: String, val matchesSourceText: Boolean,
)

/** A separate Keeper-recorded assessment; neither support nor verification rewrites the original. */
@Serializable
internal enum class EvidenceRelation { Supports, Contradicts, VerifiedByKeeper, RetractedByKeeper, Relevant }

@Serializable
internal data class EvidenceReview(
    val id: String, val targetId: String, val relatedId: String?, val relation: EvidenceRelation,
    val reason: String, val recordedAt: Long,
)

/**
 * Bounded evidence references explicitly associated with a prior conversation: host process
 * observations, Keeper-reported observations/claims, and typed research excerpts.
 * Association is a routing hint, not a truth verdict. No raw test output or command is included.
 * Participant IDs refer to previously recorded contributors, not inferred competence.
 */
internal data class LinkedConversationObservations(
    val text: String = "",
    val participantIds: Set<String> = emptySet(),
    val evidenceIds: List<String> = emptyList(),
    /** Locally discovered matches, distinct from Keeper-established associations. */
    val automaticEvidenceIds: List<String> = emptyList(),
    /** Latest retraction IDs included in the projected evidence. */
    val retractionIds: Map<String, String> = emptyMap(),
    /** An actual earlier question selected from the newly matched issue, for a host wake. */
    val reconsiderationQuestion: String? = null,
)

/** A redacted projection awaiting confirmation of the exact durable artifact version. */
@Serializable
internal data class PendingArtifactEvidence(
    val artifactId: ArtifactId, val fingerprint: String, val entry: EvidenceEntry,
    val observation: EvidenceEntry? = null,
)

@Serializable
internal data class EvidenceBook(
    val entries: List<EvidenceEntry> = emptyList(), val reviews: List<EvidenceReview> = emptyList(),
    /** Journal entries are not visible evidence and never enter the Keeper's snapshot. */
    val pendingArtifacts: List<PendingArtifactEvidence> = emptyList(),
) {
    /** The book every reader sees: without the forgotten entries and the assessments that touch them. */
    fun kept(): EvidenceBook {
        val seen = askQueenRules<LedgerBookFacts, LedgerSeenPositions>("evidence.kept",
            LedgerBookFacts(entries.map { LedgerKeptFacts(it.id, it.forgotten) }, reviews))
        return if (seen.entries.size == entries.size && seen.reviews.size == reviews.size) this
        else copy(entries = seen.entries.map(entries::get), reviews = seen.reviews.map(reviews::get))
    }

    /** Make [ids] inert; writers keep the whole book. */
    fun setAside(ids: Set<String>): EvidenceBook =
        copy(entries = entries.map { if (it.id in ids) it.copy(forgotten = true) else it })

    /**
     * Discover local candidates for an advisory issue, not conclusions about the evidence.
     * Uses the existing deterministic routing similarity on questions only. No model call,
     * transmission, link, verification or judgment is performed; only the Keeper may link.
     * Exact question matches come first, then topic similarity; no relevance is asserted.
     */
    fun reconsiderationCandidates(opinionId: String): List<EvidenceEntry> =
        askQueenRules<LedgerReconsiderRequest, List<Int>>("evidence.reconsider",
            LedgerReconsiderRequest(entries.map { it.facts() }, reviews, opinionId)).map(entries::get)
}

/** An entry as the queen's rules read it: everything but its text. */
@Serializable
private data class LedgerEntryFacts(
    val id: String, val issueId: String, val question: String, val kind: EvidenceKind,
    val conversationId: String?, val specialistId: String?, val recordedByKeeper: Boolean,
    val localTest: Boolean, val researchCitation: Boolean, val recordedAt: Long,
    val promptEvidenceIds: List<String>, val promptEvidenceRetractions: Map<String, String>,
    val forgotten: Boolean,
)

private fun EvidenceEntry.facts(): LedgerEntryFacts = LedgerEntryFacts(id, issueId, question, kind, conversationId, specialistId,
    recordedByKeeper, localTest != null, researchCitation != null, recordedAt, promptEvidenceIds, promptEvidenceRetractions,
    forgotten)

@Serializable
private data class LedgerKeptFacts(val id: String, val forgotten: Boolean)

@Serializable
private data class LedgerBookFacts(val entries: List<LedgerKeptFacts>, val reviews: List<EvidenceReview>)

@Serializable
private data class LedgerSeenPositions(val entries: List<Int>, val reviews: List<Int>)

@Serializable
private data class LedgerReconsiderRequest(val entries: List<LedgerEntryFacts>, val reviews: List<EvidenceReview>, val opinionId: String)

@Serializable
private data class LedgerLinkRequest(val entries: List<LedgerEntryFacts>, val reviews: List<EvidenceReview>, val conversation: String,
    val automatic: Boolean, val automaticOnly: Boolean)

@Serializable
private data class LedgerSelectedEvidence(val id: String, val question: String, val automatic: Boolean, val retraction: String?)

@Serializable
private data class LedgerLinkedReply(val selected: List<LedgerSelectedEvidence>, val participantIds: List<String>,
    val reconsiderationQuestion: String?)

/** A selected entry as a prompt may show it: every text already redacted. */
@Serializable
private data class LedgerShownEvidence(val id: String, val question: String, val automatic: Boolean, val retracted: Boolean,
    val kind: EvidenceKind, val text: String, val source: String, val localTest: EvidenceLocalTest?,
    val researchCitation: EvidenceResearchCitation?)

@Serializable
private data class LedgerDeliveredRequest(val promptEvidenceIds: List<String>, val promptEvidenceRetractions: Map<String, String>)

@Serializable
private data class LedgerDeliveredReply(val ids: List<String>, val retractedIds: List<String>)

@Serializable
private data class LedgerHeldEntry(val id: String, val kind: EvidenceKind)

@Serializable
private data class LedgerAssessmentRequest(val target: String, val related: String?, val relation: EvidenceRelation,
    val entries: List<LedgerHeldEntry>)

@Serializable
private enum class LedgerAssessmentVerdict { Ok, Invalid, NotFound }

@Serializable
private data class LedgerPeerFacts(val id: String, val peer: Boolean, val forgotten: Boolean)

@Serializable
private data class LedgerLinksRequest(val entries: List<LedgerKeptFacts>, val reviews: List<EvidenceReview>, val id: String)

@Serializable
private data class LedgerStageRequest(val fingerprint: String, val priorFingerprint: String?, val priorObserved: Boolean,
    val hasReceipt: Boolean, val pending: Int, val checkoutCommit: String?)

@Serializable
private enum class LedgerStageAction { Skip, Full, Write }

@Serializable
private data class LedgerStageReply(val action: LedgerStageAction, val checkoutCommit: String?)

@Serializable
private data class LedgerReceiptFacts(val id: String, val kind: EvidenceKind, val recordedByKeeper: Boolean,
    val runScopeDigest: String?, val reportId: String?, val shownReportId: String, val reportFingerprint: String?,
    val test: EvidenceLocalTest, val changed: Boolean)

@Serializable
private data class LedgerReleaseRequest(val receipts: List<LedgerReceiptFacts>, val reviews: List<EvidenceReview>, val scope: String,
    val exact: Map<String, String>)

@Serializable
private data class LedgerReceiptBlock(val title: String, val text: String)

/**
 * Durable deliberation record, not an associative memory store. Records actual contributions
 * and explicit Keeper assessments. Neither agreement nor recording grants execution permission.
 * Original entries and contradictory assessments remain independently inspectable.
 */
internal class CollectiveEvidenceLedger(settings: Settings, private val now: () -> Long) {
    private val storage = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private fun read(): EvidenceBook = storage.getStringOrNull(KEY)?.let {
        Json.decodeFromString(EvidenceBook.serializer(), it)
    } ?: EvidenceBook()
    private fun write(book: EvidenceBook) = storage.putString(KEY, Json.encodeToString(EvidenceBook.serializer(), book))
    private fun redacted(text: String): String = ControlRedaction.scrub(text).trim()
    private fun clean(text: String, max: Int): String = redacted(text).take(max)
    private fun identity(): String = "evidence:" + (1..2).joinToString("") {
        Random.nextLong().toULong().toString(16).padStart(16, '0')
    }

    /** One issue per host turn, not per specialist. */
    fun issueId(): String = identity()
    suspend fun snapshot(): EvidenceBook = mutex.withLock { read().kept().copy(pendingArtifacts = emptyList()) }

    /**
     * Return durable, bounded evidence explicitly associated with this conversation, plus
     * newly relevant evidence discovered locally when the Keeper enabled automatic delivery.
     * Direct links and same-issue Keeper reports do not need automatic-delivery permission.
     * Automatic matches never create an evidence relation or a judgment of truth.
     * Host process results, Keeper reports and research excerpts remain distinct. A research
     * text mismatch does not exclude the source excerpt; it is provenance, not a merit test.
     * Never include raw artifact reports, commands, private review rationales or unrelated issues.
     * Both link directions are accepted. A retraction is reported, not an order to change belief.
     * No call, memory write, change of belief or authorization occurs here.
     */
    suspend fun linkedObservations(
        conversation: String, automatic: Boolean = false, automaticOnly: Boolean = false,
    ): LinkedConversationObservations = mutex.withLock {
        require(!automaticOnly || automatic)
        val book = read()
        val linked = askQueenRules<LedgerLinkRequest, LedgerLinkedReply>("evidence.linked",
            LedgerLinkRequest(book.entries.map { it.facts() }, book.reviews, conversation, automatic, automaticOnly))
        val selected = linked.selected
        if (selected.isEmpty()) return@withLock LinkedConversationObservations()
        val byId = book.entries.associateBy { it.id }
        val context = askQueenRules<List<LedgerShownEvidence>, String>("evidence.linkedText", selected.map { chosen ->
            val entry = byId.getValue(chosen.id)
            LedgerShownEvidence(entry.id, redacted(chosen.question), chosen.automatic, chosen.retraction != null, entry.kind,
                redacted(entry.text), redacted(entry.source), entry.localTest,
                entry.researchCitation?.let {
                    it.copy(sourceType = redacted(it.sourceType), sourceName = redacted(it.sourceName),
                        sourceExcerpt = redacted(it.sourceExcerpt))
                })
        })
        LinkedConversationObservations(context,
            linked.participantIds.toSet(), selected.map { it.id },
            selected.filter { it.automatic }.map { it.id },
            selected.mapNotNull { chosen -> chosen.retraction?.let { chosen.id to it } }.toMap(),
            linked.reconsiderationQuestion)
    }

    /** Actual advisory text stays an opinion regardless of its author or the number agreeing. */
    suspend fun recordAdvisory(issue: String, conversation: String, question: String, voice: CollectiveVoice, reply: String,
        promptEvidenceIds: List<String> = emptyList(), promptEvidenceRetractions: Map<String, String> = emptyMap()) {
        val source = voice.model.uses.singleOrNull()
        append(issue, question, EvidenceKind.Opinion, reply, source?.sourceId ?: "Configured Source not recorded",
            conversation, voice.role, voice.specialistId, source?.modelId, promptEvidenceIds = promptEvidenceIds, promptEvidenceRetractions = promptEvidenceRetractions)
    }

    /**
     * Retain the redacted, bounded lead projection and bundled excerpts returned by the research step.
     * Source text remains a cited claim, not an observation proving its contents or a Keeper decision.
     * The lookup key identifies the originating operation; it grants no memory or execution permission.
     * Empty results (including declined or failed lookups with no returned content) create no entry.
     */
    suspend fun recordResearch(question: String, runKey: String, outcome: ResearchOutcome, budget: ResearchBudget) {
        val leads = outcome.leads.map {
            it.copy(name = ControlRedaction.scrub(it.name), trust = ControlRedaction.scrub(it.trust),
                why = ControlRedaction.scrub(it.why))
        }
        val lines = (leads.toAvailableTools(budget) + outcome.docs).distinct()
        if (lines.isEmpty()) return
        val issue = issueId()
        mutex.withLock {
            val entries = lines.mapNotNull { line ->
                val statement = clean(line, 12_000)
                if (statement.isBlank()) null else EvidenceEntry(
                    identity(), issue, clean(question, 1500).ifBlank { "Research" },
                    EvidenceKind.CitedClaim, statement, clean("Research operation: $runKey", 512),
                    now(),
                )
            }
            if (entries.isNotEmpty()) {
                val book = read()
                write(book.copy(entries = book.entries + entries))
            }
        }
    }

    /**
     * Store model claims and their deterministic citation checks. A mismatched claim is a hypothesis,
     * not a source claim, and never becomes a verification or approval. The exact source excerpt
     * remains inspectable even when the model quoted it incorrectly.
     */
    suspend fun recordResearchClaims(question: String, runKey: String, claims: List<ResearchClaim>) {
        if (claims.isEmpty()) return
        val issue = issueId()
        mutex.withLock {
            val book = read()
            val taken = claims.take(MAX_RESEARCH_FACTS)
            val kinds = askQueenRules<List<Boolean>, List<EvidenceKind>>("evidence.researchKinds",
                taken.map { it.matchesSourceText })
            val entries = taken.zip(kinds) { claim, kind ->
                EvidenceEntry(
                    identity(), issue, clean(question, 1500).ifBlank { "Research" },
                    kind,
                    clean(claim.statement, 12_000), clean("Research operation: $runKey", 512), now(),
                    researchCitation = EvidenceResearchCitation(
                        claim.sourceNumber, claim.source.label, clean(claim.sourceName, 60),
                        clean(claim.sourceExcerpt, 160), claim.matchesSourceText,
                    ),
                )
            }
            write(book.copy(entries = book.entries + entries))
        }
    }

    /**
     * Journal a redacted projection before the coordinator writes a new artifact version. It is not
     * visible until [recoverArtifactEvidence] confirms that exact version in the artifact repository.
     * Even a test result can contain an unsupported assertion: receipt does not verify the payload.
     * URI-only artifacts are recorded by reference; nothing is fetched or executed. Pending versions
     * are replaced only by a newly staged version of the same artifact and are erased on clear.
     */
    suspend fun stageArtifactEvidence(run: WorkflowRun, artifact: ArtifactRef) = stageArtifact(run, artifact, null)

    /** Stage an executor observation alongside, never instead of, the artifact's untrusted claim. */
    suspend fun stageLocalTestEvidence(run: WorkflowRun, artifact: ArtifactRef, receipt: LocalTestReceipt) {
        require(receipt.artifactId == artifact.id)
        stageArtifact(run, artifact, receipt)
    }

    private suspend fun stageArtifact(run: WorkflowRun, artifact: ArtifactRef, receipt: LocalTestReceipt?) {
        val question = run.objective.ifBlank { "Workflow ${run.id.value}" }
        val text = buildString {
            append(artifact.kind.name).append(": ").append(clean(artifact.label, 512))
            artifact.textContent?.let { append("\n").append(clean(it, 12_000)) }
            if (artifact.textContent == null) append("\nArtifact content not read (reference only).")
        }
        // Raw artifact IDs are needed only to read the authoritative repository; reject IDs that
        // look like credentials rather than writing them unredacted into the recovery journal.
        require(ControlRedaction.scrub(artifact.id.value) == artifact.id.value)
        val fingerprint = artifactFingerprint(artifact)
        mutex.withLock {
            val book = read()
            val prior = book.pendingArtifacts.singleOrNull { it.artifactId == artifact.id }
            val staged = askQueenRules<LedgerStageRequest, LedgerStageReply>("evidence.stage",
                LedgerStageRequest(fingerprint, prior?.fingerprint, prior?.observation != null, receipt != null,
                    book.pendingArtifacts.size, receipt?.checkoutCommit))
            if (staged.action == LedgerStageAction.Skip) return@withLock
            require(staged.action != LedgerStageAction.Full) { "Evidence recovery journal is full" }
            val entry = EvidenceEntry(
                identity(), "workflow:${clean(run.id.value, 256)}", clean(question, 1500),
                EvidenceKind.CitedClaim, clean(text, 12_000),
                clean("Run ${run.id.value} | task run ${artifact.taskRunId.value} | artifact ${artifact.id.value}", 512),
                now(),
            )
            require(entry.question.isNotBlank() && entry.text.isNotBlank())
            val observation = receipt?.let {
                val commit = staged.checkoutCommit
                val outcome = when {
                    !it.started -> "Local test command could not start."
                    it.timedOut -> "Local test command timed out."
                    it.passed -> "Local test command exited successfully (exit 0)."
                    else -> "Local test command failed (exit ${it.exitCode})."
                }
                EvidenceEntry(
                    identity(), entry.issueId, entry.question, EvidenceKind.Observation,
                    outcome, entry.source, now(),
                    localTest = EvidenceLocalTest(it.exitCode, it.timedOut, it.started, commit,
                        workflowEvidenceScope(run), artifact.id, fingerprint),
                )
            }
            write(book.copy(pendingArtifacts = book.pendingArtifacts.filterNot { it.artifactId == artifact.id } +
                PendingArtifactEvidence(artifact.id, fingerprint, entry, observation)))
        }
    }

    /** Exact project/run binding, not a semantic match or cross-run sharing permission. */
    private fun workflowEvidenceScope(run: WorkflowRun): String = Sha256.hex(
        "${run.projectId.value.length}:${run.projectId.value}${run.id.value}".encodeToByteArray(),
    )

    /**
     * Project host process receipts only for current, durable test reports already authorized as
     * the receiving task's released inputs. The caller applies role/effect and redaction policy.
     * No lookup by report text, no arbitrary artifact metadata, no raw report, no historical
     * or cross-run fallback and no inference. Retractions remain attributed, not instructions.
     */
    suspend fun dependencyProcessObservations(
        run: WorkflowRun, allowedReports: List<ArtifactRef>, artifacts: ArtifactRepository,
    ): List<PromptContextBlock> = mutex.withLock {
        val book = read().kept()
        val scope = workflowEvidenceScope(run)
        val current = run.taskRuns.values.flatMap { it.artifacts }.toSet()
        val reports = allowedReports.filter { it.kind == ArtifactKind.TestResult && it in current }
            .distinctBy { it.id }
        if (reports.isEmpty()) return@withLock emptyList()
        val exact = mutableMapOf<ArtifactId, String>()
        for (report in reports) {
            if (artifacts.get(report.id) == report) exact[report.id] = artifactFingerprint(report)
        }
        val changed = testReplications(book).filter { it.result == ReplicationResult.Failed }.map { it.claimId }.toSet()
        val receipts = book.entries.mapNotNull { entry ->
            entry.localTest?.let { test ->
                LedgerReceiptFacts(entry.id, entry.kind, entry.recordedByKeeper, test.runScopeDigest, test.reportId?.value,
                    test.reportId?.let { redacted(it.value) }.orEmpty(), test.reportFingerprint, test,
                    testClaimId(entry) in changed)
            }
        }
        askQueenRules<LedgerReleaseRequest, List<LedgerReceiptBlock>>("evidence.receipts",
            LedgerReleaseRequest(receipts, book.reviews, scope, exact.mapKeys { it.key.value }))
            .map { PromptContextBlock(it.title, it.text, ContextProvenance.AgentArtifact) }
    }

    /** Canonicalize metadata ordering; retain only the digest, not the raw artifact or its URI. */
    private fun artifactFingerprint(artifact: ArtifactRef): String = Sha256.hex(
        Json.encodeToString(ArtifactRef.serializer(),
            artifact.copy(metadata = artifact.metadata.entries.sortedBy { it.key }.associate { it.key to it.value }),
        ).encodeToByteArray(),
    )

    /**
     * Finalize matching durable receipts in a single ledger write. Called after coordinator writes
     * and during bootstrap; an interrupted commit is replayed only from the existing journal.
     * Missing or changed artifacts stay pending, never become evidence on their own, and an erased
     * journal cannot be reconstructed from historical artifacts. No provider or verifier is called.
     */
    suspend fun recoverArtifactEvidence(artifacts: ArtifactRepository) = mutex.withLock {
        val book = read()
        if (book.pendingArtifacts.isEmpty()) return@withLock
        val confirmed = mutableListOf<PendingArtifactEvidence>()
        for (pending in book.pendingArtifacts) {
            val artifact = artifacts.get(pending.artifactId) ?: continue
            if (artifactFingerprint(artifact) == pending.fingerprint) confirmed += pending
        }
        if (confirmed.isNotEmpty()) write(book.copy(
            entries = book.entries + confirmed.flatMap { listOfNotNull(it.entry, it.observation) },
            pendingArtifacts = book.pendingArtifacts.filterNot { it in confirmed },
        ))
    }

    /**
     * Retain a peer's claim with its declared basis. The stored kind never exceeds the label:
     * Observation is a cited claim (not a host Observation), Inference a hypothesis, Opinion an opinion.
     * Bounded: past her limit of live peer claims (200), the oldest become inert, as if forgotten.
     */
    suspend fun recordPeerClaim(issue: String, question: String, text: String, senderRole: String,
        basis: DeclaredBasis, refs: List<String> = emptyList()): EvidenceEntry = mutex.withLock {
        val kind = askQueenRules<DeclaredBasis, EvidenceKind>("evidence.peerKind", basis)
        val entry = EvidenceEntry(identity(), issue, clean(question, 1500), kind, clean(text, 12_000),
            clean("Peer claim from $senderRole", 512), now(), declaredBasis = basis,
            citedRefs = refs.map { clean(it, 64) }.filter { it.isNotBlank() }.distinct().take(4))
        require(entry.question.isNotBlank() && entry.text.isNotBlank())
        val book = read().let { it.copy(entries = it.entries + entry) }
        val overflow = askQueenRules<List<LedgerPeerFacts>, List<String>>("evidence.peerOverflow",
            book.entries.map { LedgerPeerFacts(it.id, it.declaredBasis != null, it.forgotten) }).toSet()
        write(book.setAside(overflow))
        entry
    }

    /** Support and contradiction links touching a claim, both directions, none overwritten. */
    suspend fun links(id: String): List<EvidenceReview> = mutex.withLock {
        val book = read()
        askQueenRules<LedgerLinksRequest, List<Int>>("evidence.links",
            LedgerLinksRequest(book.entries.map { LedgerKeptFacts(it.id, it.forgotten) }, book.reviews, id)).map(book.reviews::get)
    }

    /** Explicit local Keeper contribution with a stated source. */
    suspend fun recordKeeper(issue: String?, question: String, kind: EvidenceKind, text: String, source: String): EvidenceEntry =
        append(issue ?: issueId(), question, kind, text, source, keeper = true)

    private suspend fun append(issue: String, question: String, kind: EvidenceKind, text: String, source: String,
        conversation: String? = null, role: String? = null, specialist: String? = null, model: String? = null,
        keeper: Boolean = false, promptEvidenceIds: List<String> = emptyList(),
        promptEvidenceRetractions: Map<String, String> = emptyMap()): EvidenceEntry =
        mutex.withLock {
            val delivered = askQueenRules<LedgerDeliveredRequest, LedgerDeliveredReply>("evidence.delivered",
                LedgerDeliveredRequest(promptEvidenceIds, promptEvidenceRetractions))
            val entry = EvidenceEntry(identity(), issue, clean(question, 1500), kind, clean(text, 12_000),
                clean(source, 512), now(), conversation, role, specialist, model?.let { clean(it, 128) }, keeper,
                promptEvidenceIds = delivered.ids,
                promptEvidenceRetractions = promptEvidenceRetractions.filterKeys { it in delivered.retractedIds })
            require(entry.question.isNotBlank() && entry.text.isNotBlank() && entry.source.isNotBlank())
            val book = read()
            write(book.copy(entries = book.entries + entry))
            entry
        }

    /**
     * Record a Keeper assessment and rationale. Verification references a separate observation
     * or cited claim. It records the Keeper's assessment, not an automatic proof of truth.
     * Retraction leaves the original and earlier assessments visible.
     */
    suspend fun review(target: String, related: String?, relation: EvidenceRelation, reason: String): EvidenceReview =
        mutex.withLock {
            val book = read()
            val verdict = askQueenRules<LedgerAssessmentRequest, LedgerAssessmentVerdict>("evidence.review",
                LedgerAssessmentRequest(target, related, relation, book.kept().entries.map { LedgerHeldEntry(it.id, it.kind) }))
            check(verdict != LedgerAssessmentVerdict.NotFound) { "Evidence not found" }
            require(verdict != LedgerAssessmentVerdict.Invalid)
            val note = clean(reason, 2000)
            require(note.isNotBlank())
            val review = EvidenceReview(identity(), target, related, relation, note, now())
            write(book.copy(reviews = book.reviews + review))
            review
        }

    /** The keeper forgets an entry: it and its assessments stay stored and reach nothing from now on. Memory recall is unchanged. */
    suspend fun forget(id: String) = mutex.withLock { write(read().setAside(setOf(id))) }

    suspend fun clear() = mutex.withLock { storage.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.evidence.v1"
    }
}
