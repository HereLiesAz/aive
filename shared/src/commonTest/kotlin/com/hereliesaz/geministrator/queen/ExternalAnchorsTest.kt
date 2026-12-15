package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalAnchorsTest {
    private val dispute = Dispute(
        "Which option?", emptyList(),
        mapOf("f1" to "The unit tests pass", "f2" to "The cache is warm", "f3" to "Latency is under 50ms"),
    )

    private fun entry(id: String, kind: EvidenceKind, text: String, test: EvidenceLocalTest? = null, cite: EvidenceResearchCitation? = null) =
        EvidenceEntry(id, "i", "q", kind, text, "src", 1L, localTest = test, researchCitation = cite)

    private val book = EvidenceBook(
        entries = listOf(
            entry("e1", EvidenceKind.Observation, "the unit  tests pass, exit 0", EvidenceLocalTest(0, timedOut = false, started = true)),
            entry("e2", EvidenceKind.Opinion, "The cache is warm"),
            entry("e3", EvidenceKind.CitedClaim, "claim", cite = EvidenceResearchCitation(1, "doc", "spec", "Latency is under 50ms in the benchmark", true)),
        ),
    )

    @Test
    fun onlyHostObservationsAndSourceCheckedCitationsAnchor() {
        val result = ExternalAnchors.check(dispute, listOf("f1", "f2", "f3", "nope"), book)
        assertEquals("e1", assertIs<FactAnchor.Anchored>(result[0]).evidenceId)
        assertIs<FactAnchor.Unanchored>(result[1])
        assertEquals("e3", assertIs<FactAnchor.Anchored>(result[2]).evidenceId)
        assertIs<FactAnchor.Unanchored>(result[3])
    }

    @Test
    fun aKeeperRetractionRemovesTheAnchorAndTheSummaryNamesWhatIsUnanchored() {
        val retracted = book.copy(reviews = listOf(EvidenceReview("r1", "e1", null, EvidenceRelation.RetractedByKeeper, "wrong checkout", 2L)))
        val result = ExternalAnchors.check(dispute, listOf("f1"), retracted)
        assertIs<FactAnchor.Unanchored>(result.single())
        assertTrue("unanchored: f1" in ExternalAnchors.summary(result)!!)
        assertNull(ExternalAnchors.summary(emptyList()))
    }

    @Test
    fun aTestThatNeverStartedAndAMismatchedCitationDoNotAnchor() {
        val weak = EvidenceBook(
            entries = listOf(
                entry("e1", EvidenceKind.Observation, "The unit tests pass", EvidenceLocalTest(1, timedOut = false, started = false)),
                entry("e3", EvidenceKind.CitedClaim, "x", cite = EvidenceResearchCitation(1, "doc", "spec", "Latency is under 50ms", false)),
            ),
        )
        assertTrue(ExternalAnchors.check(dispute, listOf("f1", "f3"), weak).all { it is FactAnchor.Unanchored })
    }

    @Test
    fun theAdvisoryNoteIsStableAdvisoryAndCarriesTheSummary() {
        val summary = ExternalAnchors.summary(ExternalAnchors.check(dispute, listOf("f1", "f2"), book))!!
        val note = anchorAdvisoryNote("r1", "case-1", summary)
        assertEquals(QueenVoice.AnchorsAdvisory, note.voice)
        assertTrue(note.suggestion == null && note.takeover == null)
        assertEquals(note.id, anchorAdvisoryNote("r1", "case-1", "another text").id)
        assertTrue(note.args.single().contains("1 of 2"))
    }

    @Test
    fun theDisputePathNoteIsMadeOnlyForAnAgreedRulingThatCitedFacts() {
        fun agreed(ids: List<String>) = DisputeResolution.Agreed(
            DisputeOutcome.Ruled("a", "r", byModel = true), Approach(ApproachKind.Rule, "line", ids),
        )
        val note = anchorNoteFor("r1", "case-1", dispute, agreed(listOf("f1", "f2")), book)!!
        assertTrue(note.args.single().contains("1 of 2") && note.args.single().contains("f2"))
        assertNull(anchorNoteFor("r1", "case-1", dispute, agreed(emptyList()), book))
        val escalated = DisputeResolution.Escalated(Escalation(EscalationReason.NotAgreed, null, emptyList(), null))
        assertNull(anchorNoteFor("r1", "case-1", dispute, escalated, book))
    }
}
