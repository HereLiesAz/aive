package com.hereliesaz.geministrator.memory.procedural

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app's replay ledger is edited by the native core; the text it stores is what a reopened ledger reads back (docs/RUST-MEMORY-SWITCHOVER.md, slice 6). */
class HabitReplayLedgerNativeTest {
    @Test
    fun editsGoThroughTheNativeCoreAndSurviveAReopen() {
        var stored: String? = null
        val ledger = HabitReplayLedger({ stored }, { stored = it })
        assertNull(ledger.storedText())
        ledger.approveContinuedUse("github-action:ci.yml")
        ledger.markSeen("t1")
        assertTrue(ledger.isContinuedUseApproved("github-action:ci.yml"))
        assertTrue(ledger.hasSeen("t1"))
        assertEquals(stored, ledger.storedText())
        val reopened = HabitReplayLedger({ stored }, {})
        assertEquals(ledger.state.value, reopened.state.value)
        reopened.revokeContinuedUse("github-action:ci.yml")
        assertTrue(!reopened.isContinuedUseApproved("github-action:ci.yml"))
    }

    @Test
    fun aLedgerThatCannotBeReadIsKeptAsideAndTheEditStillLands() {
        var stored: String? = "not json"
        val kept = mutableListOf<String>()
        val ledger = HabitReplayLedger({ stored }, { stored = it }, { kept += it })
        ledger.markSeen("t1")
        assertTrue(kept.all { it == "not json" } && kept.isNotEmpty())
        assertTrue(ledger.hasSeen("t1"))
    }
}
