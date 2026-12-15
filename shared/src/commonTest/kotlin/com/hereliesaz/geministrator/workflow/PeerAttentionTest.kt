package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PeerAttentionTest {
    private val note = "review the sqlite migration schema for the memory store"

    @Test fun relevantExpertiseRanksFirst() {
        val r = PeerAttention.rank(note, listOf(
            PeerAttentionCandidate("art", "illustrator of creature sprites and colour palettes"),
            PeerAttentionCandidate("db", "database engineer for sqlite schema migration and memory store"),
        ))
        assertEquals("db", r.first().id)
    }

    @Test fun saturatedRecipientIsDropped() {
        val r = PeerAttention.rank(note, listOf(PeerAttentionCandidate("db", "sqlite schema", pendingNotes = 4)))
        assertTrue(r.isEmpty())
    }

    @Test fun historyAndCapacityBreakEqualRelevance() {
        val r = PeerAttention.rank(note, listOf(
            PeerAttentionCandidate("a", "same text", pendingNotes = 2),
            PeerAttentionCandidate("b", "same text", pendingNotes = 0, acknowledgedCount = 5),
        ))
        assertEquals(listOf("b", "a"), r.map { it.id })
    }

    @Test fun deterministicIdTieBreak() {
        val c = listOf(PeerAttentionCandidate("z", "x"), PeerAttentionCandidate("a", "x"))
        assertEquals(listOf("a", "z"), PeerAttention.rank(note, c).map { it.id })
    }

    @Test fun wakeCapAndCooldown() {
        assertTrue(PeerWakePolicy.mayWake(emptyList(), 1_000))
        assertFalse(PeerWakePolicy.mayWake(listOf(1_000L), 30_000))
        assertTrue(PeerWakePolicy.mayWake(listOf(1_000L), 61_000))
        val t = listOf(0L, 100_000L, 200_000L)
        assertFalse(PeerWakePolicy.mayWake(t, 300_000))
        assertTrue(PeerWakePolicy.mayWake(t, PeerWakePolicy.WINDOW_MILLIS + 1))
    }
}
