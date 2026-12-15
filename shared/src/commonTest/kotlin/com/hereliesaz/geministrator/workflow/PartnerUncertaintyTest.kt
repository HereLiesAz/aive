package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PartnerUncertaintyTest {
    private fun ev(kind: CognitiveEventKind, from: String, to: String, n: Int = 0) =
        CognitiveEvent(n.toLong(), kind, from, to, "n$n")

    @Test
    fun anUnseenPartnerIsFullyUncertainAndEachObservationShrinksIt() {
        assertEquals(1.0, PartnerEstimate("b", 0, 0).uncertainty, 1e-9)
        val few = PartnerEstimate("b", 2, 1).uncertainty
        val many = PartnerEstimate("b", 20, 10).uncertainty
        assertTrue(few < 1.0 && many < few)
        assertEquals(0.5, PartnerEstimate("b", 2, 1).meanAcknowledged, 1e-9)
    }

    @Test
    fun estimatesCountOnlyTheSendersSentAndAcknowledgedNotesAndNeverPenaliseSilence() {
        val events = listOf(
            ev(CognitiveEventKind.NoteSent, "a", "b", 1), ev(CognitiveEventKind.NoteAcknowledged, "b", "a", 2),
            ev(CognitiveEventKind.NoteSent, "a", "b", 3), ev(CognitiveEventKind.NoteSent, "a", "c", 4),
            ev(CognitiveEventKind.NoteSent, "x", "b", 5),
        )
        val est = PartnerUncertainty.estimates(events, "a")
        assertEquals(PartnerEstimate("b", 2, 1), est["b"])
        assertEquals(PartnerEstimate("c", 1, 0), est["c"])
        assertEquals(setOf("b", "c"), est.keys)
        val u = PartnerUncertainty.uncertaintyFor(est, listOf("b", "c", "d"))
        assertEquals(1.0, u.getValue("d"), 1e-9)
    }

    @Test
    fun theWindowBoundsHowManyEventsPerPartnerAreRead() {
        val events = (1..200).map { ev(CognitiveEventKind.NoteSent, "a", "b", it) }
        assertEquals(PartnerUncertainty.WINDOW, PartnerUncertainty.estimates(events, "a").getValue("b").sent)
    }

    @Test
    fun explorationEdgesAnEquallyRelevantUnknownPartnerAheadButNeverBeatsRelevance() {
        val same = "indexing of search documents"
        val known = PeerAttentionCandidate("known", same, acknowledgedCount = 0)
        val unknown = PeerAttentionCandidate("unknown", same)
        val tie = PeerAttention.rank("indexing search documents", listOf(known, unknown))
        assertEquals("known", tie.first().id)
        val explored = PeerAttention.rank("indexing search documents", listOf(known, unknown),
            uncertainty = mapOf("known" to 0.1, "unknown" to 1.0), explorationBudget = PeerAttention.EXPLORATION_BUDGET)
        assertEquals("unknown", explored.first().id)
        assertTrue(explored.first().exploration > 0.0)
        // A candidate irrelevant to the note gains nothing from being unknown.
        val irrelevant = PeerAttentionCandidate("irrelevant", "gardening and watering plants")
        val ranked = PeerAttention.rank("indexing search documents", listOf(known, irrelevant),
            uncertainty = mapOf("known" to 0.1, "irrelevant" to 1.0), explorationBudget = 0.5)
        assertEquals("known", ranked.first().id)
        assertEquals(0.0, PeerAttention.rank("x", listOf(known)).single().exploration)
    }
}
