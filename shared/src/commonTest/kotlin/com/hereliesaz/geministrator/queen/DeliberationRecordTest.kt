package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeliberationRecordTest {
    @Test fun ledgerRefusesRewriteAndEarlyReveal() {
        val l = AssessmentLedger()
        assertTrue(l.record("a", "x"))
        assertFalse(l.record("a", "y"))
        assertNull(l.view())
        assertNull(l.reveal(setOf("a", "b")))
        assertEquals(setOf("b"), l.missing(setOf("a", "b")))
        assertTrue(l.record("b", "z"))
        assertEquals(mapOf("a" to "x", "b" to "z"), l.reveal(setOf("a", "b")))
        assertFalse(l.record("c", "late"))
    }

    @Test fun dissentCannotBeDroppedByConsensus() {
        val d = DissentLog()
        val m = d.file("a", "unsafe", material = true)
        d.file("b", "style", material = false)
        assertTrue(d.mustEscalateToKeeper())
        assertFalse(d.withdraw(m.id, "b"))
        assertFalse(d.resolve(m.id, byKeeper = false))
        assertEquals("unsafe", d.all[0].objection)
        assertTrue(d.resolve(m.id, byKeeper = true))
        assertFalse(d.mustEscalateToKeeper())
        assertFalse(d.withdraw(m.id, "a"))
    }

    @Test fun rotationIsDeterministicAndAccountable() {
        val r = chooseFacilitator(listOf("a", "b", "c"), mapOf("a" to 2, "b" to 1, "c" to 1), excluded = setOf("a"))!!
        assertEquals("b", r.facilitator)
        assertTrue("1 prior" in r.reason)
        assertNull(chooseFacilitator(listOf("a"), emptyMap(), setOf("a")))
    }
}
