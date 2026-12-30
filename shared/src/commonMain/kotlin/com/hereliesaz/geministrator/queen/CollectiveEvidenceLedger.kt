package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.orchestration.bySimilarityTo
import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.vector.dot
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
    /** Discarded: shown nowhere and used by nothing ([EvidenceBook.kept]), and deleted once [EvidenceBook.aged] has counted enough. */
    val forgotten: Boolean = false,
    /** Hive run time counted since the entry was discarded. */
    val forgottenRunMillis: Long = 0,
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
        val gone = entries.filter { it.forgotten }.map { it.id }.toSet()
        return if (gone.isEmpty()) this else copy(entries = entries.filterNot { it.id in gone },
            reviews = reviews.filterNot { it.targetId in gone || it.relatedId in gone })
    }

    /** Discard [ids]; writers keep the whole book until [aged] deletes them. */
    fun setAside(ids: Set<String>): EvidenceBook =
        copy(entries = entries.map { if (it.id in ids) it.copy(forgotten = true) else it })

    /** [millis] more of hive run time: a discarded entry that has had [life] of it is deleted, with its assessments. */
    fun aged(millis: Long, life: Long): EvidenceBook {
        val older = entries.map { if (it.forgotten) it.copy(forgottenRunMillis = it.forgottenRunMillis + millis) else it }
        val gone = older.filter { it.forgotten && it.forgottenRunMillis >= life }.map { it.id }.toSet()
        return copy(entries = older.filterNot { it.id in gone },
            reviews = reviews.filterNot { it.targetId in gone || it.relatedId in gone })
    }

    /**
     * Discover local candidates for an advisory issue, not conclusions about the evidence.
     * Uses the existing deterministic routing similarity on questions only. No model call,
     * transmission, link, verification or judgment is performed; only the Keeper may link.
     * Exact question matches come first, then topic similarity; no relevance is asserted.
     */
    fun reconsiderationCandidates(opinionId: String): List<EvidenceEntry> {
        val opinion = entries.singleOrNull { it.id == opinionId && it.conversationId != null &&
            it.kind == EvidenceKind.Opinion } ?: return emptyList()
        val issueOpinions = entries.filter { it.issueId == opinion.issueId &&
            it.conversationId == opinion.conversationId && it.kind == EvidenceKind.Opinion }.map { it.id }.toSet()
        val alreadyLinked = reviews.mapNotNull { review ->
            when {
                review.targetId in issueOpinions -> review.relatedId
                review.relatedId in issueOpinions -> review.targetId
                else -> null
            }
        }.toSet()
        return entries.asSequence().filter { it.id !in alreadyLinked && it.canReconsider() &&
            !(it.recordedByKeeper && it.issueId == opinion.issueId) }
            .sortedWith(compareByDescending<EvidenceEntry> { it.question == opinion.question }
                .then(bySimilarityTo<EvidenceEntry>(opinion.question) { it.question })
                .thenByDescending { it.recordedAt }.thenBy { it.id })
            .take(6).toList()
    }
}

/** Whether an entry has a bounded corrective projection, not whether it is true. */
private fun EvidenceEntry.canReconsider(): Boolean = when {
    localTest != null -> kind == EvidenceKind.Observation && !recordedByKeeper
    researchCitation != null -> !recordedByKeeper && kind in setOf(EvidenceKind.CitedClaim, EvidenceKind.Hypothesis)
    else -> recordedByKeeper && kind in setOf(EvidenceKind.Observation, EvidenceKind.CitedClaim)
}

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
    private fun clean(text: String, max: Int): String = ControlRedaction.scrub(text).trim().take(max)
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
        val book = read().kept()
        val opinions = book.entries.filter { it.conversationId == conversation && it.kind == EvidenceKind.Opinion }
        val opinionById = opinions.associateBy { it.id }
        val byId = book.entries.associateBy { it.id }
        val linked = linkedMapOf<String, MutableSet<String>>()
        val linkedQuestions = linkedMapOf<String, String>()
        val byIssue = opinions.groupBy { it.issueId }
        fun associate(entry: EvidenceEntry, issue: String) {
            val contributors = byIssue[issue].orEmpty()
            if (contributors.isEmpty()) return
            if (!entry.canReconsider()) return
            val participants = linked.getOrPut(entry.id) { linkedSetOf() }
            if (entry.id !in linkedQuestions) linkedQuestions[entry.id] = contributors.first().question
            contributors.mapNotNullTo(participants) { it.specialistId }
        }
        // Recording a report against an existing issue is an explicit local Keeper association.
        for (entry in book.entries) {
            if (entry.recordedByKeeper && entry.issueId in byIssue) associate(entry, entry.issueId)
        }
        for (review in book.reviews) {
            val related = review.relatedId ?: continue
            val opinion = opinionById[review.targetId] ?: opinionById[related] ?: continue
            val evidence = byId[if (opinion.id == review.targetId) related else review.targetId] ?: continue
            associate(evidence, opinion.issueId)
        }
        val retractions = book.reviews.filter { it.relation == EvidenceRelation.RetractedByKeeper }
            .associateBy { it.targetId }
        val explicitIds = linked.keys.toSet()
        val autoIds = linkedSetOf<String>()
        val autoIssueIds = mutableMapOf<String, String>()
        if (automatic && opinions.isNotEmpty()) {
            // Topic matching is a local routing hint. Ignore empty/redacted objectives and
            // avoid matching common single words. No model call and no automatic association.
            val embedder = BuiltInTextEmbedder()
            val vectors = mutableMapOf<String, FloatArray>()
            val tokenSets = mutableMapOf<String, Set<String>>()
            fun words(question: String) = tokenSets.getOrPut(question) { BuiltInTextEmbedder.tokens(question).toSet() }
            fun matches(a: String, b: String): Boolean {
                if ("redacted" in a.lowercase() || "redacted" in b.lowercase()) return false
                val common = words(a) intersect words(b)
                if (common.size < 2) return false
                if (a.trim().equals(b.trim(), ignoreCase = true)) return true
                return dot(vectors.getOrPut(a) { embedder.embedOne(a) },
                    vectors.getOrPut(b) { embedder.embedOne(b) }) >= AUTO_TOPIC_SIMILARITY
            }
            val received = opinions.filter { it.specialistId != null }.groupBy { it.specialistId }
            val entryOrder = book.entries.mapIndexed { index, entry -> entry.id to index }.toMap()
            val issues = byIssue.values.sortedByDescending { contributors ->
                contributors.maxOf { entryOrder.getValue(it.id) }
            }
            for (entry in book.entries.asReversed()) {
                if (entry.id in explicitIds || !entry.canReconsider()) continue
                val retraction = retractions[entry.id]
                // Preserve the original affected issue on retries and retractions, even if a
                // partial reconsideration just created a newer issue with the same question.
                // Ledger order, not a potentially identical or rolled-back clock, establishes
                // which issue existed before the original evidence.
                val issue = issues.firstOrNull { contributors ->
                    contributors.minOf { entryOrder.getValue(it.id) } < entryOrder.getValue(entry.id) &&
                        matches(contributors.first().question, entry.question)
                } ?: if (retraction != null) issues.firstOrNull { contributors ->
                    contributors.minOf { it.recordedAt } <= retraction.recordedAt &&
                        matches(contributors.first().question, entry.question)
                } else null
                if (issue == null) continue
                val priorRecipients = if (retraction == null) emptySet() else received.filterValues { replies ->
                    replies.any { entry.id in it.promptEvidenceIds }
                }.keys.filterNotNull().toSet()
                val pending = (issue.mapNotNull { it.specialistId }.toSet() + priorRecipients).filter { id ->
                    received[id].orEmpty().none { reply ->
                        entry.id in reply.promptEvidenceIds &&
                            reply.promptEvidenceRetractions[entry.id] == retraction?.id
                    }
                }
                if (pending.isEmpty()) continue
                linked[entry.id] = pending.toMutableSet()
                linkedQuestions[entry.id] = issue.first().question
                autoIds += entry.id
                autoIssueIds[entry.id] = issue.first().issueId
            }
        }
        val explicit = book.entries.asReversed().filter { it.id in explicitIds }
        val discovered = book.entries.asReversed().filter { it.id in autoIds }
        // Reserve space for new discoveries when manual links fill the bounded prompt.
        val selected = if (automaticOnly) {
            val issue = discovered.firstOrNull()?.let { autoIssueIds.getValue(it.id) }
            discovered.filter { autoIssueIds[it.id] == issue }.take(4)
        } else if (discovered.isEmpty()) explicit.take(4) else
            (explicit.take(if (discovered.size >= 2) 2 else 3) + discovered).take(4)
        if (selected.isEmpty()) return@withLock LinkedConversationObservations()
        val context = selected.joinToString("\n") { entry ->
            val receipt = entry.localTest
            val citation = entry.researchCitation
            val header = "Evidence ${entry.id}, " +
                (if (entry.id in autoIds) "automatically matched by topic (possible relevance only)" else "associated by the user") +
                " with earlier question: ${clean(linkedQuestions.getValue(entry.id), 200)}. "
            val detail = when {
                receipt != null -> "Host-observed local test process started=${receipt.started}; " +
                    "timedOut=${receipt.timedOut}; exitCode=${receipt.exitCode}; " +
                    "initial checkout=${receipt.checkoutCommit ?: "unknown"}."
                citation != null -> "Research excerpt (source claim, not independently verified): " +
                    "${clean(citation.sourceType, 60)} / ${clean(citation.sourceName, 60)}: " +
                    "${clean(citation.sourceExcerpt, 160)}. " +
                    "Model statement: ${clean(entry.text, 200)}. " +
                    "Statement exactly matches bounded source excerpt=${citation.matchesSourceText}."
                else -> "User-reported ${entry.kind.name} (not a host observation): " +
                    "${clean(entry.text, 400)}. Stated source: ${clean(entry.source, 160)}."
            }
            header + detail + if (entry.id in retractions) " The user recorded a retraction." else ""
        }
        LinkedConversationObservations(context,
            selected.flatMap { linked.getValue(it.id) }.toSet(), selected.map { it.id },
            selected.filter { it.id in autoIds }.map { it.id },
            selected.mapNotNull { entry -> retractions[entry.id]?.let { entry.id to it.id } }.toMap(),
            selected.firstOrNull { it.id in autoIds }?.let { linkedQuestions.getValue(it.id) })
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
            val entries = claims.take(MAX_RESEARCH_FACTS).map { claim ->
                EvidenceEntry(
                    identity(), issue, clean(question, 1500).ifBlank { "Research" },
                    if (claim.matchesSourceText) EvidenceKind.CitedClaim else EvidenceKind.Hypothesis,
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
            if (prior?.fingerprint == fingerprint && (receipt == null || prior.observation != null)) return@withLock
            require(prior != null || book.pendingArtifacts.size < MAX_PENDING_ARTIFACTS) {
                "Evidence recovery journal is full"
            }
            val entry = EvidenceEntry(
                identity(), "workflow:${clean(run.id.value, 256)}", clean(question, 1500),
                EvidenceKind.CitedClaim, clean(text, 12_000),
                clean("Run ${run.id.value} | task run ${artifact.taskRunId.value} | artifact ${artifact.id.value}", 512),
                now(),
            )
            require(entry.question.isNotBlank() && entry.text.isNotBlank())
            val observation = receipt?.let {
                val commit = it.checkoutCommit?.takeIf { value -> value.matches(Regex("[0-9a-fA-F]{40}|[0-9a-fA-F]{64}")) }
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
        val retracted = book.reviews.filter { it.relation == EvidenceRelation.RetractedByKeeper }
            .map { it.targetId }.toSet()
        val changed = testReplications(book).filter { it.result == ReplicationResult.Failed }.map { it.claimId }.toSet()
        book.entries.asReversed().filter { entry ->
            val receipt = entry.localTest
            entry.kind == EvidenceKind.Observation && !entry.recordedByKeeper &&
                receipt != null && receipt.runScopeDigest == scope && receipt.reportId != null &&
                receipt.reportFingerprint != null && exact[receipt.reportId] == receipt.reportFingerprint
        }.distinctBy { it.localTest?.reportId }.take(4).map { entry ->
            val receipt = requireNotNull(entry.localTest)
            PromptContextBlock("Corrective local test receipt", buildString {
                append("Host-observed process result for an already released test report, not a verdict on acceptance criteria or an instruction. ")
                append("Evidence ID: ${entry.id}; report ID: ${clean(requireNotNull(receipt.reportId).value, 128)}; ")
                append("started=${receipt.started}; timedOut=${receipt.timedOut}; exitCode=${receipt.exitCode}; ")
                append("initial checkout=${receipt.checkoutCommit ?: "unknown"}.")
                if (testClaimId(entry) in changed) append(" The same test step on this same commit has both passed and failed.")
                if (entry.id in retracted) append(" The user recorded a retraction.")
            }, ContextProvenance.AgentArtifact)
        }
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
     * Bounded: past [MAX_PEER_CLAIMS] the oldest peer claims are discarded, as if forgotten.
     */
    suspend fun recordPeerClaim(issue: String, question: String, text: String, senderRole: String,
        basis: DeclaredBasis, refs: List<String> = emptyList()): EvidenceEntry = mutex.withLock {
        val kind = when (basis) {
            DeclaredBasis.Observation -> EvidenceKind.CitedClaim
            DeclaredBasis.Inference -> EvidenceKind.Hypothesis
            DeclaredBasis.Opinion -> EvidenceKind.Opinion
        }
        val entry = EvidenceEntry(identity(), issue, clean(question, 1500), kind, clean(text, 12_000),
            clean("Peer claim from $senderRole", 512), now(), declaredBasis = basis,
            citedRefs = refs.map { clean(it, 64) }.filter { it.isNotBlank() }.distinct().take(4))
        require(entry.question.isNotBlank() && entry.text.isNotBlank())
        val book = read().let { it.copy(entries = it.entries + entry) }
        val overflow = book.kept().entries.filter { it.declaredBasis != null }.dropLast(MAX_PEER_CLAIMS).map { it.id }.toSet()
        write(book.setAside(overflow))
        entry
    }

    /** Support and contradiction links touching a claim, both directions, none overwritten. */
    suspend fun links(id: String): List<EvidenceReview> = mutex.withLock {
        read().kept().reviews.filter { (it.targetId == id || it.relatedId == id) &&
            it.relation in setOf(EvidenceRelation.Supports, EvidenceRelation.Contradicts) }
    }

    /** Explicit local Keeper contribution with a stated source. */
    suspend fun recordKeeper(issue: String?, question: String, kind: EvidenceKind, text: String, source: String): EvidenceEntry =
        append(issue ?: issueId(), question, kind, text, source, keeper = true)

    private suspend fun append(issue: String, question: String, kind: EvidenceKind, text: String, source: String,
        conversation: String? = null, role: String? = null, specialist: String? = null, model: String? = null,
        keeper: Boolean = false, promptEvidenceIds: List<String> = emptyList(),
        promptEvidenceRetractions: Map<String, String> = emptyMap()): EvidenceEntry =
        mutex.withLock {
            val delivered = promptEvidenceIds.distinct().filter { it.matches(Regex("evidence:[a-f0-9]{32}")) }.take(4)
            val entry = EvidenceEntry(identity(), issue, clean(question, 1500), kind, clean(text, 12_000),
                clean(source, 512), now(), conversation, role, specialist, model?.let { clean(it, 128) }, keeper,
                promptEvidenceIds = delivered,
                promptEvidenceRetractions = promptEvidenceRetractions.filter { (id, revision) ->
                    id in delivered && revision.matches(Regex("evidence:[a-f0-9]{32}"))
                })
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
            val kept = book.kept()
            require(kept.entries.any { it.id == target })
            val evidence = related?.let { id -> kept.entries.singleOrNull { it.id == id } ?: error("Evidence not found") }
            require(related != target)
            when (relation) {
                EvidenceRelation.Supports, EvidenceRelation.Contradicts, EvidenceRelation.Relevant -> require(evidence != null)
                EvidenceRelation.VerifiedByKeeper -> require(evidence?.kind in setOf(EvidenceKind.Observation, EvidenceKind.CitedClaim))
                EvidenceRelation.RetractedByKeeper -> require(related == null)
            }
            val note = clean(reason, 2000)
            require(note.isNotBlank())
            val review = EvidenceReview(identity(), target, related, relation, note, now())
            write(book.copy(reviews = book.reviews + review))
            review
        }

    /** The keeper discards an entry: it and its assessments reach nothing from now on. Memory recall is unchanged. */
    suspend fun forget(id: String) = mutex.withLock { write(read().setAside(setOf(id))) }

    /** Run time not yet written; banked a minute at a time, so a cycling hive does not rewrite the book every second. */
    private var unbankedRunMillis = 0L

    /** A hive ran for [millis]. Discarded entries age by it and are deleted at [DISCARDED_LIFE_MILLIS]; hives add up. */
    suspend fun accrueRunTime(millis: Long) = mutex.withLock {
        if (millis <= 0) return@withLock
        unbankedRunMillis += millis
        if (unbankedRunMillis < RUN_TIME_BANK_MILLIS) return@withLock
        val book = read()
        if (book.entries.any { it.forgotten }) write(book.aged(unbankedRunMillis, DISCARDED_LIFE_MILLIS))
        unbankedRunMillis = 0
    }
    suspend fun clear() = mutex.withLock { storage.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.evidence.v1"
        const val MAX_PENDING_ARTIFACTS = 256
        const val MAX_PEER_CLAIMS = 200
        const val DISCARDED_LIFE_MILLIS = 24L * 3_600_000
        const val RUN_TIME_BANK_MILLIS = 60_000L
        /** Conservative local topic-routing threshold, not a credibility or argument score. */
        const val AUTO_TOPIC_SIMILARITY = 0.65f
    }
}
