package com.hereliesaz.geministrator

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopWebCallListenerTest {
    private class MemoryTokenStore : DesktopA2aServerTokenStore() {
        var stored: String? = null
        override fun read(): String? = stored
        override fun write(token: String): Boolean {
            stored = token
            return true
        }
    }

    private val store = MemoryTokenStore()
    private val listener = DesktopWebCallListener(tokenStore = store, port = 0, intake = { null })

    @AfterTest
    fun close() = listener.stop()

    @Test
    fun itListensOnlyWhileWantedAndOnlyOnLoopback() {
        assertNull(listener.listeningAddress)
        listener.apply(true)
        assertTrue(listener.listeningAddress!!.address.isLoopbackAddress)
        assertTrue(listener.baseUrl!!.startsWith("http://127.0.0.1:"))
        listener.apply(false)
        assertNull(listener.listeningAddress)
        assertNull(listener.baseUrl)
    }

    @Test
    fun theSecretIsKeptAndCanBeReplaced() {
        val first = listener.currentToken()
        assertEquals(first, store.stored)
        listener.resetToken()
        assertNotEquals(first, listener.currentToken())
        assertEquals(listener.currentToken(), store.stored)
    }
}
