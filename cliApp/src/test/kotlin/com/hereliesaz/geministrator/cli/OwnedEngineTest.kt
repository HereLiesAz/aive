package com.hereliesaz.geministrator.cli

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class OwnedEngineTest {
    @Test
    fun theServeArgumentsSayWhoRunsTheEngine() {
        assertNull(OwnedEngine.of(emptyList()))
        assertEquals(false, OwnedEngine.of(listOf("--owned"))?.lookOnly)
        assertEquals(true, OwnedEngine.of(listOf("--owned", "--look"))?.lookOnly)
        assertFailsWith<IllegalArgumentException> { OwnedEngine.of(listOf("--look")) }
    }

    @Test
    fun itSaysWhenItListensAndEndsWhenItsInputCloses() = runBlocking<Unit> {
        val said = ByteArrayOutputStream()
        val owned = OwnedEngine(lookOnly = false, input = "one\ntwo\n".reader().buffered(), output = PrintStream(said, true))
        owned.ready("http://127.0.0.1:1")
        val heard = mutableListOf<String>()
        owned.follow { line ->
            heard += line
            JsonObject(mapOf("heard" to JsonPrimitive(line))).takeIf { line == "two" }
        }
        assertEquals(listOf("one", "two"), heard)
        assertTrue(said.toString().startsWith("""@aive {"ready":"http://127.0.0.1:1"}"""), said.toString())
        assertTrue("""@aive {"heard":"two"}""" in said.toString(), said.toString())
    }
}
