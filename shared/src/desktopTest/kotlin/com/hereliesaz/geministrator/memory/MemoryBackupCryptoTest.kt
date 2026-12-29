@file:OptIn(dev.whyoleg.cryptography.DelicateCryptographyApi::class)

package com.hereliesaz.geministrator.memory

import kotlin.io.encoding.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/**
 * The sealed memory backup. Expected values are written out by hand from published vectors and from the envelope's own definition
 * (16-byte salt, 12-byte nonce, 16-byte tag), never recomputed with the code under test.
 */
class MemoryBackupCryptoTest {
    private val fast = 1_000
    private val at = 1_700_000_000_000L

    private fun ByteArray.hex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private suspend fun failureOf(block: suspend () -> Unit): MemoryBackupFailure {
        try {
            block()
        } catch (failure: MemoryBackupException) {
            return failure.failure
        }
        error("expected a MemoryBackupException")
    }

    /** RFC 7914 section 11: PBKDF2-HMAC-SHA-256, password "passwd", salt "salt", one round; the first 32 of its 64 bytes. */
    @Test
    fun theKeyDerivationMatchesTheRfc7914Vector() = runBlocking {
        val key = MemoryBackupCrypto.deriveKey("passwd", "salt".encodeToByteArray(), 1)
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", key.hex())
    }

    /** The GCM specification's test case 14: AES-256, key, nonce and 16-byte plaintext all zero, no associated data. */
    @Test
    fun theCipherMatchesTheGcmSpecificationVector() = runBlocking {
        val sealed = MemoryBackupCrypto.cipherFor(ByteArray(32)).encryptWithIv(ByteArray(12), ByteArray(16), ByteArray(0))
        assertEquals("cea7403d4d606b6e074ec5d3baf39d18" + "d0d1c8a799996bf0265b98b5d48ab919", sealed.hex())
    }

    @Test
    fun sealedMemoryOpensWithTheSamePassphraseAndKeepsItsTime() = runBlocking {
        val sealed = MemoryBackupCrypto.seal("The staging host is zebra-17.", "correct horse", at, fast)
        val opened = MemoryBackupCrypto.open(sealed, "correct horse")
        assertEquals("The staging host is zebra-17.", opened.plaintext)
        assertEquals(at, opened.createdAtEpochMillis)
    }

    @Test
    fun theEnvelopeHasTheDocumentedShape() = runBlocking {
        val sealed = MemoryBackupCrypto.seal("abc", "pass", at, fast)
        val envelope = Json.parseToJsonElement(sealed).jsonObject
        assertEquals("aive.memory-backup", envelope.getValue("format").jsonPrimitive.content)
        assertEquals(1, envelope.getValue("formatVersion").jsonPrimitive.int)
        assertEquals("PBKDF2-HMAC-SHA256", envelope.getValue("kdf").jsonPrimitive.content)
        assertEquals("AES-256-GCM", envelope.getValue("cipher").jsonPrimitive.content)
        assertEquals(fast, envelope.getValue("iterations").jsonPrimitive.int)
        assertEquals(16, Base64.decode(envelope.getValue("salt").jsonPrimitive.content).size)
        assertEquals(12, Base64.decode(envelope.getValue("iv").jsonPrimitive.content).size)
        // Three bytes of text and the sixteen-byte tag.
        assertEquals(19, Base64.decode(envelope.getValue("ciphertext").jsonPrimitive.content).size)
    }

    @Test
    fun aRealBackupUsesSixHundredThousandRounds() = runBlocking {
        assertEquals(600_000, MemoryBackupCrypto.ITERATIONS)
        val envelope = Json.parseToJsonElement(MemoryBackupCrypto.seal("x", "pass", at)).jsonObject
        assertEquals(600_000, envelope.getValue("iterations").jsonPrimitive.int)
    }

    @Test
    fun aWrongPassphraseIsRefused() = runBlocking {
        val sealed = MemoryBackupCrypto.seal("private notes", "right", at, fast)
        assertEquals(MemoryBackupFailure.WrongPassphrase, failureOf { MemoryBackupCrypto.open(sealed, "wrong") })
        assertEquals(MemoryBackupFailure.WrongPassphrase, failureOf { MemoryBackupCrypto.open(sealed, "Right") })
    }

    @Test
    fun aChangedHeaderOrCiphertextIsRefusedLikeAWrongPassphrase() = runBlocking {
        val sealed = MemoryBackupCrypto.seal("private notes", "right", at, fast)
        val later = sealed.replace("\"createdAtEpochMillis\":1700000000000", "\"createdAtEpochMillis\":1700000000001")
        assertNotEquals(sealed, later)
        assertEquals(MemoryBackupFailure.WrongPassphrase, failureOf { MemoryBackupCrypto.open(later, "right") })

        val envelope = Json.parseToJsonElement(sealed).jsonObject
        val bytes = Base64.decode(envelope.getValue("ciphertext").jsonPrimitive.content)
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        val flipped = JsonObject(envelope + ("ciphertext" to JsonPrimitive(Base64.encode(bytes)))).toString()
        assertEquals(MemoryBackupFailure.WrongPassphrase, failureOf { MemoryBackupCrypto.open(flipped, "right") })
    }

    @Test
    fun everySealUsesAFreshSaltAndNonce() = runBlocking {
        val first = Json.parseToJsonElement(MemoryBackupCrypto.seal("same", "pass", at, fast)).jsonObject
        val second = Json.parseToJsonElement(MemoryBackupCrypto.seal("same", "pass", at, fast)).jsonObject
        assertNotEquals(first.getValue("salt"), second.getValue("salt"))
        assertNotEquals(first.getValue("iv"), second.getValue("iv"))
        assertNotEquals(first.getValue("ciphertext"), second.getValue("ciphertext"))
    }

    @Test
    fun otherTextIsNotABackupAndANewerVersionIsNamed() = runBlocking {
        assertEquals(MemoryBackupFailure.NotABackup, failureOf { MemoryBackupCrypto.open("", "pass") })
        assertEquals(MemoryBackupFailure.NotABackup, failureOf { MemoryBackupCrypto.open("hello", "pass") })
        assertEquals(MemoryBackupFailure.NotABackup, failureOf { MemoryBackupCrypto.open("{\"format\":\"aive.setup\"}", "pass") })
        val sealed = MemoryBackupCrypto.seal("x", "pass", at, fast)
        val newer = sealed.replace("\"formatVersion\":1", "\"formatVersion\":2")
        assertNotEquals(sealed, newer)
        assertEquals(MemoryBackupFailure.UnsupportedVersion, failureOf { MemoryBackupCrypto.open(newer, "pass") })
    }

    @Test
    fun anEmptyPassphraseCannotSeal() = runBlocking<Unit> {
        assertFailsWith<IllegalArgumentException> { MemoryBackupCrypto.seal("x", "", at, fast) }
    }

    @Test
    fun aPassphraseOpensTheSameWhetherComposedOrDecomposed() = runBlocking {
        // "café" with the single character U+00E9, then with "e" and the combining acute U+0301.
        val sealed = MemoryBackupCrypto.seal("x", "café", at, fast)
        assertEquals("x", MemoryBackupCrypto.open(sealed, "café").plaintext)
    }

    @Test
    fun theFileNameKeepsOneExtensionAndLosesCharactersAFileCannotHold() {
        assertEquals("My memory.aive-memory", "My memory".asMemoryBackupFileName())
        assertEquals("My memory.aive-memory", "My memory.aive-memory".asMemoryBackupFileName())
        assertEquals("a-b-c.aive-memory", "a/b:c".asMemoryBackupFileName())
        assertEquals("a-b.aive-memory", "a\\b".asMemoryBackupFileName())
        assertEquals("The Aive memory.aive-memory", "  ".asMemoryBackupFileName())
    }
}
