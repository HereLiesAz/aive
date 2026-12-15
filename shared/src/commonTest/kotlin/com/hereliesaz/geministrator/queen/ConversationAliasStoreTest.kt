package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.InMemorySettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationAliasStoreTest {
    @Test
    fun aTransportLabelKeepsItsConversationAndTransportsStayApart() = runBlocking {
        val settings = InMemorySettings()
        ConversationAliasStore(settings).bind("api", "me", "collective:1:1")
        assertEquals("collective:1:1", ConversationAliasStore(settings).resolve("api", "me"))
        assertNull(ConversationAliasStore(settings).resolve("chat", "me"))
        ConversationAliasStore(settings).bind("api", "me", "collective:2:2")
        assertEquals("collective:2:2", ConversationAliasStore(settings).resolve("api", "me"))
    }

    @Test
    fun isBoundedAndClearErasesIt() = runBlocking {
        val store = ConversationAliasStore(InMemorySettings())
        repeat(300) { store.bind("api", "u$it", "c$it") }
        assertNull(store.resolve("api", "u0"))
        assertEquals("c299", store.resolve("api", "u299"))
        store.clear()
        assertTrue(store.resolve("api", "u299") == null)
    }
}
