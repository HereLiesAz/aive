package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.Dissent
import com.hereliesaz.geministrator.queen.DissentLog
import com.hereliesaz.geministrator.queen.DissentStatus
import com.hereliesaz.geministrator.queen.DissentStore
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DissentPanelModelTest {
    @Test
    fun groupsKeepOnlyOpenEntriesMaterialFirstInFilingOrder() {
        val groups = openDissentGroups(listOf(
            "d1" to listOf(Dissent(0, "a", "minor", false), Dissent(1, "b", "big", true), Dissent(2, "c", "done", true, DissentStatus.Resolved)),
            "d2" to listOf(Dissent(0, "a", "gone", true, DissentStatus.Withdrawn)),
        ))
        assertEquals(listOf("d1"), groups.map { it.disputeKey })
        assertEquals(listOf("b", "a"), groups.single().rows.map { it.partyId })
        assertEquals(listOf(2, 1), groups.single().rows.map { it.filedOrder })
        assertEquals(listOf(true, false), groups.single().rows.map { it.keeperMustDecide })
    }

    @Test
    fun theHistoryKeepsEverySettledObjectionAndSaysHowItEnded() {
        val groups = settledDissentGroups(listOf(
            "d1" to listOf(Dissent(0, "a", "open", true), Dissent(1, "b", "closed", true, DissentStatus.Resolved)),
            "d2" to listOf(Dissent(0, "a", "gone", false, DissentStatus.Withdrawn)),
            "d3" to listOf(Dissent(0, "a", "open", false)),
        ))
        assertEquals(listOf("d1", "d2"), groups.map { it.disputeKey })
        assertEquals(listOf(2 to false, 1 to true), groups.flatMap { it.rows }.map { it.filedOrder to it.withdrawn })
    }

    @Test
    fun keeperResolutionPersistsAndOnlyClosesThatEntry() = runTest {
        val settings = MapSettings()
        val store = DissentStore(settings)
        val log = DissentLog()
        log.file("a", "first", true); log.file("b", "second", true)
        store.save("case", log)
        assertTrue(store.resolveByKeeper("case", 0))
        assertFalse(store.resolveByKeeper("case", 0))
        assertFalse(store.resolveByKeeper("missing", 0))
        val reloaded = DissentStore(settings).disputes().single().second
        assertEquals(listOf(DissentStatus.Resolved, DissentStatus.Open), reloaded.map { it.status })
        assertEquals(listOf("first", "second"), reloaded.map { it.objection })
        store.clear()
        assertTrue(store.disputes().isEmpty())
    }
}
