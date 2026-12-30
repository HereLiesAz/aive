package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportedBundleSignatureTest {
    @Test
    fun matchesRfc4231TestCase2() {
        // RFC 4231 Test Case 2: Key = "Jefe", Data = "what do ya want for nothing?"
        val expected = "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        val actual = ExportedBundleSignature.hmacSha256Hex(
            "Jefe".encodeToByteArray(),
            "what do ya want for nothing?".encodeToByteArray(),
        )
        assertEquals(expected, actual)
    }

    @Test
    fun verifiesSignedBundleAndRejectsTamperingOrWrongKey() {
        val key = "bundle-signing-key".encodeToByteArray()
        val envelope = ExportedBundleSignature.sign("""{"run":"r1"}""", key)

        assertTrue(ExportedBundleSignature.verify(envelope, key))
        assertFalse(ExportedBundleSignature.verify(envelope, "wrong-key".encodeToByteArray()))
        assertFalse(ExportedBundleSignature.verify(envelope.copy(payload = """{"run":"r2"}"""), key))
        assertFalse(ExportedBundleSignature.verify(envelope.copy(signatureHex = "0".repeat(64)), key))
        assertFalse(ExportedBundleSignature.verify(envelope.copy(algorithm = "none"), key))
    }

    @Test
    fun anOpenedFileSaysWhoseItIsAndWhetherItChanged() {
        val mine = "export-key".encodeToByteArray()
        val payload = """{"project":"p1"}"""
        val sealed = ExportedBundleSignature.seal(payload, mine)

        assertEquals(OpenedBundle(payload, BundleTrust.ThisDevice), ExportedBundleSignature.open(sealed, mine))
        assertEquals(OpenedBundle(payload, BundleTrust.UnknownSigner), ExportedBundleSignature.open(sealed, "other".encodeToByteArray()))
        assertEquals(OpenedBundle(payload, BundleTrust.Unsigned), ExportedBundleSignature.open(payload, mine))
        assertEquals(BundleTrust.Altered, ExportedBundleSignature.open(sealed.replace("p1", "p2"), mine).trust)
    }

    @Test
    fun aForgedSignatureUnderThisDevicesKeyIdIsAltered() {
        val mine = "export-key".encodeToByteArray()
        val forged = ExportedBundleSignature.sign("""{"project":"p2"}""", "attacker".encodeToByteArray())
            .copy(keyId = ExportedBundleSignature.keyIdOf(mine))
        val content = kotlinx.serialization.json.Json.encodeToString(SignedBundleEnvelope.serializer(), forged)

        assertEquals(BundleTrust.Altered, ExportedBundleSignature.open(content, mine).trust)
    }

    @Test
    fun bundleSigningKeyStorePersistsAndRotatesKey() {
        val settings = com.russhwolf.settings.MapSettings()
        val store = BundleSigningKeyStore(settings)
        val first = store.keyHex()
        assertEquals(64, first.length)
        assertEquals(first, BundleSigningKeyStore(settings).keyHex())

        val rotated = store.rotateKey()
        assertEquals(64, rotated.length)
        assertTrue(rotated != first)
        assertEquals(rotated, BundleSigningKeyStore(settings).keyHex())
        assertEquals(32, store.keyBytes().size)
    }
}
