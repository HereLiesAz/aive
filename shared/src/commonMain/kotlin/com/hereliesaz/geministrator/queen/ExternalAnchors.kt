package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * External corrective anchors: a ruling is checked against evidence that
 * did not come from the parties. Only two kinds of entry anchor anything: a host-observed local test result
 * ([EvidenceKind.Observation] carrying an [EvidenceLocalTest]) and a research citation whose excerpt the host checked
 * against the source text. Opinions, hypotheses, peer claims and Keeper notes never anchor. A match is by exact
 * normalized text of the listed fact, a correspondence and not a truth verdict, and a Keeper retraction removes it.
 * The report informs the Keeper; it never overturns or confirms a ruling, and nothing here calls a model.
 * The matching itself is the queen's, in Rust (`aive-queen`, `evidence`).
 */

internal sealed interface FactAnchor {
    val factId: String

    data class Anchored(override val factId: String, val evidenceId: String, val kind: EvidenceKind) : FactAnchor
    data class Unanchored(override val factId: String) : FactAnchor
}

/** The advisory Messages note for a ruling's anchor summary; a stable id per run and case, the summary a bounded slot. */
internal fun anchorAdvisoryNote(runId: String, caseKey: String, summary: String): QueenNote = QueenNote(
    id = queenNoteId(runId, "anchors", caseKey),
    voice = QueenVoice.AnchorsAdvisory,
    args = listOf(queenSlot(summary, 240)),
)

/** The note for an agreed ruling that cited facts, from [book]; null when nothing was agreed, cited or checkable. Pure, so the runtime only supplies the book. */
internal fun anchorNoteFor(runId: String, caseKey: String, dispute: Dispute, resolution: DisputeResolution, book: EvidenceBook): QueenNote? {
    val cited = (resolution as? DisputeResolution.Agreed)?.approach?.factIds?.takeIf { it.isNotEmpty() } ?: return null
    val summary = ExternalAnchors.summary(ExternalAnchors.check(dispute, cited, book)) ?: return null
    return anchorAdvisoryNote(runId, caseKey, summary)
}

@Serializable
private data class AnchorEntryFacts(val id: String, val kind: EvidenceKind, val text: String,
    /** Whether the local test behind the entry started; null when there is none. */
    val started: Boolean?, val citation: EvidenceResearchCitation?)

@Serializable
private data class AnchorCheckRequest(val citedFactIds: List<String>, val facts: Map<String, String>,
    val entries: List<AnchorEntryFacts>, val reviews: List<EvidenceReview>)

@Serializable
private data class AnchorCheckReply(val factId: String, val evidenceId: String?, val kind: EvidenceKind?)

internal object ExternalAnchors {
    /** For each fact in [citedFactIds] (looked up in [dispute]), the anchoring evidence, if any. An unknown fact id is Unanchored. */
    fun check(dispute: Dispute, citedFactIds: List<String>, book: EvidenceBook): List<FactAnchor> =
        askQueenRules<AnchorCheckRequest, List<AnchorCheckReply>>("evidence.anchors", AnchorCheckRequest(citedFactIds, dispute.facts,
            book.entries.map { AnchorEntryFacts(it.id, it.kind, it.text, it.localTest?.started, it.researchCitation) }, book.reviews))
            .map {
                if (it.evidenceId == null || it.kind == null) FactAnchor.Unanchored(it.factId)
                else FactAnchor.Anchored(it.factId, it.evidenceId, it.kind)
            }

    /** One line for the Keeper, or null when the ruling cited no facts. */
    fun summary(anchors: List<FactAnchor>): String? {
        if (anchors.isEmpty()) return null
        val ok = anchors.count { it is FactAnchor.Anchored }
        return "External anchors: $ok of ${anchors.size} cited facts match host-observed or source-checked evidence" +
            (anchors.filterIsInstance<FactAnchor.Unanchored>().takeIf { it.isNotEmpty() }
                ?.joinToString(prefix = "; unanchored: ") { it.factId } ?: "") + "."
    }
}
