package com.hereliesaz.geministrator.memory

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/** The sealing of memory banks and chats that go into git commits. */
class MemoryBankSealTest {
    private val seed = MemoryBankSeed.generate()

    private suspend fun seal(bytes: ByteArray, name: String = "banks/a", with: MemoryBankSeed = seed): ByteArray =
        ByteArrayOutputStream().also { MemoryBankSealer.of(with).seal(ByteArrayInputStream(bytes), it, name) }.toByteArray()

    private suspend fun open(sealed: ByteArray, name: String = "banks/a", with: MemoryBankSeed = seed): ByteArray =
        ByteArrayOutputStream().also { MemoryBankSealer.of(with).open(ByteArrayInputStream(sealed), it, name) }.toByteArray()

    private fun bytes(size: Int) = ByteArray(size) { (it * 31 + it / 257).toByte() }

    @Test
    fun aFileOfAnySizeOpensAsItWas() = runBlocking {
        val chunk = MemoryBankSealer.CHUNK_BYTES
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk)) assertContentEquals(bytes(size), open(seal(bytes(size))), "$size bytes")
    }

    @Test
    fun theSealedFileShowsNothingOfThePlainOneAndIsNewEachTime() = runBlocking {
        val plain = "the pelican keeps the lighthouse ledger".toByteArray()
        val sealed = seal(plain)
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("pelican"))
        assertNotEquals(sealed.toList(), seal(plain).toList())
    }

    @Test
    fun anotherSeedAnotherNameAChangeOrACutIsRefused() = runBlocking {
        val chunk = MemoryBankSealer.CHUNK_BYTES
        val sealed = seal(bytes(chunk + 10))
        // Magic, file id, then a four byte length and the chunk with its 16 byte tag: the first chunk alone is cut exactly at a chunk's end.
        val firstChunkOnly = sealed.copyOf(10 + 16 + 4 + chunk + 16)
        assertFailsWith<MemoryBankSealException> { open(sealed, with = MemoryBankSeed.generate()) }
        assertFailsWith<MemoryBankSealException> { open(sealed, name = "banks/b") }
        assertFailsWith<MemoryBankSealException> { open(sealed.clone().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
        assertFailsWith<MemoryBankSealException> { open(firstChunkOnly) }
        assertFailsWith<MemoryBankSealException> { open(sealed.copyOf(sealed.size - 3)) }
        assertFailsWith<MemoryBankSealException> { open("SQLite format 3".toByteArray()) }
        Unit
    }

    @Test
    fun aSeedReadsBackIsNeverPrintedAndIsNeverAPhrase() {
        assertEquals(seed, MemoryBankSeed.parse(seed.secretText() + "\n"))
        assertFalse(seed.toString().contains(seed.secretText().takeLast(20)))
        assertNull(MemoryBankSeed.parse("correct horse battery staple"))
        assertNull(MemoryBankSeed.parse(seed.secretText().dropLast(4)))
    }

    @Test
    fun namesAreTheSameForOneSeedAndDifferForAnother() = runBlocking {
        val here = MemoryBankSealer.of(seed)
        val there = MemoryBankSealer.of(checkNotNull(MemoryBankSeed.parse(seed.secretText())))
        assertEquals(here.opaqueName("run-1"), there.opaqueName("run-1"))
        assertEquals(here.fingerprint, there.fingerprint)
        assertNotEquals(here.opaqueName("run-1"), here.opaqueName("run-2"))
        assertNotEquals(here.opaqueName("run-1"), MemoryBankSealer.of(MemoryBankSeed.generate()).opaqueName("run-1"))
    }
}
