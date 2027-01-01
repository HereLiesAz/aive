package com.hereliesaz.geministrator.cli

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnedEngineTest {
    @Test
    fun theServeArgumentsSayWhoRunsTheEngine() {
        assertNull(OwnedEngine.of(emptyList()))
        assertEquals(false, OwnedEngine.of(listOf("--owned"))?.lookOnly)
        assertEquals(true, OwnedEngine.of(listOf("--owned", "--look"))?.lookOnly)
        assertFailsWith<IllegalArgumentException> { OwnedEngine.of(listOf("--look")) }
    }

    @Test
    fun itSaysWhenItListensAndEndsWhenItsInputCloses() {
        val said = ByteArrayOutputStream()
        val owned = OwnedEngine(lookOnly = false, input = "one\n".reader().buffered(), output = PrintStream(said, true))
        owned.ready("http://127.0.0.1:1")
        owned.follow()
        assertTrue(said.toString().startsWith("""@aive {"ready":"http://127.0.0.1:1"}"""), said.toString())
    }
}
