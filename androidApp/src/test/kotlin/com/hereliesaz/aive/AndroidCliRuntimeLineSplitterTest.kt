package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidCliRuntimeLineSplitterTest {
    @Test
    fun linesSplitAcrossReadsAreJoinedAndRedrawsCountSeparately() {
        val lines = mutableListOf<String>()
        val splitter = LineSplitter(lines::add)
        listOf("Get:1 pack", "age\r 50%\r\n\n100%\nlast").forEach { chunk ->
            val bytes = chunk.toByteArray()
            splitter.feed(bytes, bytes.size)
        }
        assertEquals(listOf("Get:1 package", "50%", "100%"), lines)
        splitter.finish()
        assertEquals("last", lines.last())
    }

    @Test
    fun anEndlessLineIsHeldToItsBound() {
        val lines = mutableListOf<String>()
        val splitter = LineSplitter(lines::add)
        val bytes = ByteArray(10_000) { 'x'.code.toByte() }
        splitter.feed(bytes, bytes.size)
        splitter.finish()
        assertEquals(listOf(300), lines.map { it.length })
    }
}
