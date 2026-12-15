package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.InMemorySettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DissentStoreTest {
    @Test
    fun roundTripsThroughSettings() = runBlocking {
        val settings = InMemorySettings()
        val log = DissentLog()
        val d = log.file("nanny", "Unsafe.", material = true)
        log.file("antagonist", "Style.", material = false)
        log.resolve(d.id, byKeeper = true)
        DissentStore(settings).save("case-1", log)
        val back = DissentStore(settings).load("case-1")
        assertEquals(log.all, back.all)
        assertTrue(DissentStore(settings).load("other").all.isEmpty())
    }

    @Test
    fun boundsDisputesEntriesAndText() = runBlocking {
        val store = DissentStore(InMemorySettings())
        repeat(70) { n -> store.save("c$n", DissentLog().also { it.file("a", "x", true) }) }
        assertTrue(store.load("c0").all.isEmpty())
        assertEquals(1, store.load("c69").all.size)
        assertEquals(1, store.load("c6").all.size)
        val big = DissentLog().also { l -> repeat(40) { l.file("a", "y".repeat(500), true) } }
        store.save("big", big)
        val back = store.load("big").all
        assertEquals(32, back.size)
        assertTrue(back.all { it.objection.length == 400 })
    }

    @Test
    fun clearErasesEverything() = runBlocking {
        val store = DissentStore(InMemorySettings())
        store.save("k", DissentLog().also { it.file("a", "x", true) })
        store.clear()
        assertTrue(store.load("k").all.isEmpty())
    }
}
