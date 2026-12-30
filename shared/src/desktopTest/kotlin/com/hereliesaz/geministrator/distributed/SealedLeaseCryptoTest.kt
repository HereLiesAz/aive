package com.hereliesaz.geministrator.distributed

import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SealedLeaseCryptoTest {
    private class SoftSigner : ComputeNodeSigner {
        private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        override val publicKey: String = Base64.getEncoder().encodeToString(pair.public.encoded)
        override fun sign(message: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(message)
            sign()
        }
    }

    private val crypto = JcaSealedLeaseCrypto
    private val origin = SoftSigner()
    private val worker = SoftwareLeaseKeyAgreement()
    private val other = SoftwareLeaseKeyAgreement()
    private val plain = "the task, the project and the role".encodeToByteArray()

    private fun seal(subject: String = "lease-1") =
        crypto.seal(plain, subject, "origin", origin, mapOf("worker" to worker.publicKey))

    @Test
    fun theNamedWorkerOpensWhatTheOriginSealed() {
        assertContentEquals(plain, crypto.open(seal(), "worker", worker, origin.publicKey))
    }

    @Test
    fun theStoredFormHoldsNoPlaintext() {
        val stored = Base64.getDecoder().decode(seal().ciphertext).decodeToString(throwOnInvalidSequence = false)
        assertFalse("project" in stored)
        assertFalse("task" in stored)
    }

    @Test
    fun aNodeThatWasNotNamedCannotOpenIt() {
        assertFailsWith<SealedLeaseException> { crypto.open(seal(), "intruder", other, origin.publicKey) }
        // even claiming to be the worker, the wrong key cannot unwrap
        assertFailsWith<SealedLeaseException> { crypto.open(seal(), "worker", other, origin.publicKey) }
    }

    @Test
    fun aPayloadMovedToAnotherSubjectOrAlteredIsRefused() {
        val sealed = seal()
        assertFailsWith<SealedLeaseException> { crypto.open(sealed.copy(subject = "lease-2"), "worker", worker, origin.publicKey) }
        val flipped = sealed.copy(ciphertext = sealed.ciphertext.reversed())
        assertFailsWith<SealedLeaseException> { crypto.open(flipped, "worker", worker, origin.publicKey) }
    }

    @Test
    fun aPayloadNotSignedByTheClaimedSenderIsRefused() {
        val forger = SoftSigner()
        val forged = crypto.seal(plain, "lease-1", "origin", forger, mapOf("worker" to worker.publicKey))
        assertFailsWith<SealedLeaseException> { crypto.open(forged, "worker", worker, origin.publicKey) }
    }

    @Test
    fun aSignatureHoldsOnlyForItsMessageAndKey() {
        val message = "approved".encodeToByteArray()
        val signature = Base64.getEncoder().encodeToString(origin.sign(message))
        assertTrue(crypto.verify(origin.publicKey, message, signature))
        assertFalse(crypto.verify(origin.publicKey, "changed".encodeToByteArray(), signature))
        assertFalse(crypto.verify(SoftSigner().publicKey, message, signature))
        assertFalse(crypto.verify(origin.publicKey, message, "not a signature"))
    }

    @Test
    fun everyNamedRecipientCanOpenIt() {
        val sealed = crypto.seal(plain, "lease-1", "origin", origin, mapOf("a" to worker.publicKey, "b" to other.publicKey))
        assertContentEquals(plain, crypto.open(sealed, "a", worker, origin.publicKey))
        assertContentEquals(plain, crypto.open(sealed, "b", other, origin.publicKey))
        assertEquals(2, sealed.keys.size)
    }
}
