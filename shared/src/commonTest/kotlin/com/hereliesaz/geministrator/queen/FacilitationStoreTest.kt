package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.InMemorySettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FacilitationStoreTest {
    @Test
    fun countsSurviveAndDriveTheRotation() = runBlocking {
        val settings = InMemorySettings()
        val parties = listOf("nanny", "antagonist")
        val seen = mutableListOf<String>()
        repeat(4) {
            val pick = chooseFacilitator(parties, FacilitationStore(settings).counts())!!.facilitator
            seen += pick
            FacilitationStore(settings).record(pick)
        }
        assertEquals(listOf("nanny", "antagonist", "nanny", "antagonist"), seen)
        assertEquals(mapOf("nanny" to 2, "antagonist" to 2), FacilitationStore(settings).counts())
    }

    @Test
    fun isBoundedAndClearErasesIt() = runBlocking {
        val store = FacilitationStore(InMemorySettings())
        repeat(300) { store.record("p$it") }
        assertTrue(store.counts().size <= 256)
        store.clear()
        assertTrue(store.counts().isEmpty())
    }
}
