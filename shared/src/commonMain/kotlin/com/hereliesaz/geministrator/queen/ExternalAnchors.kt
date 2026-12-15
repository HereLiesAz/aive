package com.hereliesaz.geministrator.queen

/*
 * External corrective anchors (docs/roadmap.md, institutional adaptation): a ruling is checked against evidence that
 * did not come from the parties. Only two kinds of entry anchor anything: a host-observed local test result
 * ([EvidenceKind.Observation] carrying an [EvidenceLocalTest]) and a research citation whose excerpt the host checked
 * against the source text. Opinions, hypotheses, peer claims and Keeper notes never anchor. A match is by exact
 * normalized text of the listed fact, a correspondence and not a truth verdict, and a Keeper retraction removes it.
 * The report informs the Keeper; it never overturns or confirms a ruling, and nothing here calls a model.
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

internal object ExternalAnchors {
    private fun normal(text: String) = text.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    /** Whether this entry may anchor anything: host process observation, or a citation the host matched to its source. */
    private fun anchors(entry: EvidenceEntry): Boolean =
        (entry.kind == EvidenceKind.Observation && entry.localTest != null && entry.localTest.started) ||
            (entry.kind == EvidenceKind.CitedClaim && entry.researchCitation?.matchesSourceText == true)

    /** For each fact in [citedFactIds] (looked up in [dispute]), the anchoring evidence, if any. An unknown fact id is Unanchored. */
    fun check(dispute: Dispute, citedFactIds: List<String>, book: EvidenceBook): List<FactAnchor> {
        val retracted = book.reviews.filter { it.relation == EvidenceRelation.RetractedByKeeper }.map { it.targetId }.toSet()
        val usable = book.entries.filter { it.id !in retracted && anchors(it) }
        return citedFactIds.distinct().map { id ->
            val fact = dispute.facts[id]?.let(::normal)?.takeIf { it.isNotEmpty() }
            val hit = fact?.let { f -> usable.firstOrNull { normal(it.text).contains(f) || normal(it.researchCitation?.sourceExcerpt.orEmpty()).contains(f) } }
            if (hit == null) FactAnchor.Unanchored(id) else FactAnchor.Anchored(id, hit.id, hit.kind)
        }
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
