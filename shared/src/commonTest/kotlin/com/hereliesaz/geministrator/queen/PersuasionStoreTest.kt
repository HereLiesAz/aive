package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.InMemorySettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PersuasionStoreTest {
    @Test
    fun keepsTheParticipantsOwnWordsRedactedAndBounded() = runBlocking {
        val settings = InMemorySettings()
        val key = "sk-" + "a".repeat(40)
        PersuasionStore(settings).record(PersuasionReport("case-1", "nanny", "The cost argument. $key " + "x".repeat(400), 2))
        PersuasionStore(settings).record(PersuasionReport("case-2", "antagonist", "   ", 2))
        val all = PersuasionStore(settings).reports()
        assertEquals(1, all.size)
        assertFalse(all.single().argument.contains(key))
        assertTrue(all.single().argument.length <= 300)
        assertEquals(1, PersuasionStore(settings).reports("case-1").size)
        assertTrue(PersuasionStore(settings).reports("case-2").isEmpty())
    }

    @Test
    fun isBoundedAndClearErasesIt() = runBlocking {
        val store = PersuasionStore(InMemorySettings())
        repeat(150) { store.record(PersuasionReport("c$it", "p", "argument $it", 2)) }
        assertEquals(128, store.reports().size)
        assertEquals("argument 149", store.reports().last().argument)
        store.clear()
        assertTrue(store.reports().isEmpty())
    }
}
