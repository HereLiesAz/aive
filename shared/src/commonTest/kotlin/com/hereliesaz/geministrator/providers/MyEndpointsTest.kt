package com.hereliesaz.geministrator.providers

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The keeper's own endpoint: plain http only on their own machine or network, everything else https, and a name, address and model. */
class MyEndpointsTest {
    @AfterTest
    fun clear() = MyEndpoints.all().forEach { MyEndpoints.remove(it.providerId) }

    @Test
    fun plainHttpIsForThisComputerAndThePrivateNetworkOnly() {
        assertEquals("http://localhost:11434/v1", MyEndpoints.normalize(" http://localhost:11434/v1/ "))
        assertEquals("http://192.168.1.20:1234/v1", MyEndpoints.normalize("http://192.168.1.20:1234/v1"))
        assertEquals("https://example.com/v1", MyEndpoints.normalize("https://example.com/v1"))
        assertFailsWith<IllegalArgumentException> { MyEndpoints.normalize("http://example.com/v1") }
        assertFailsWith<IllegalArgumentException> { MyEndpoints.normalize("ftp://localhost/v1") }
        assertFailsWith<IllegalArgumentException> { MyEndpoints.normalize("https://user:pw@example.com/v1") }
        assertFailsWith<IllegalArgumentException> { MyEndpoints.normalize("http://localhost@evil.example/v1") }
    }

    @Test
    fun anEndpointOnThisMachineIsLocalAndOneOnTheInternetIsNot() {
        assertTrue(MyEndpoints.isLocal("http://localhost:11434/v1"))
        assertTrue(MyEndpoints.isLocal("http://10.0.0.5:8000/v1"))
        assertFalse(MyEndpoints.isLocal("https://openrouter.ai/api/v1"))
        assertFalse(MyEndpoints.isLocal("https://localhost.example.com/v1"))
    }

    @Test
    fun addingKeepsItOnceAndRemovingForgetsIt() {
        val added = MyEndpoints.add("My Ollama", "http://localhost:11434/v1", "llama3.2")
        assertEquals("endpoint:my-ollama", added.providerId)
        assertTrue(added.local)
        assertEquals(added, MyEndpoints.add("Again", "http://localhost:11434/v1/", "llama3.2"), "the same address and model is the same endpoint")
        assertEquals(1, MyEndpoints.all().size)
        assertEquals("endpoint:my-ollama-2", MyEndpoints.add("My Ollama", "http://localhost:1234/v1", "qwen").providerId)
        MyEndpoints.remove(added.providerId)
        assertEquals(listOf("endpoint:my-ollama-2"), MyEndpoints.all().map { it.providerId })
    }

    @Test
    fun aNameAnAddressAndAModelAreAllNeeded() {
        assertFailsWith<IllegalArgumentException> { MyEndpoints.add(" ", "http://localhost:11434/v1", "m") }
        assertFailsWith<IllegalArgumentException> { MyEndpoints.add("n", "http://localhost:11434/v1", " ") }
        assertFailsWith<IllegalArgumentException> { MyEndpoints.add("n", "localhost:11434", "m") }
    }
}
