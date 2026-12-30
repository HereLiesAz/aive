package com.hereliesaz.geministrator.distributed

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** [SealedLeaseCrypto] on the platform's own crypto: ECDH P-256, HKDF-SHA-256 over HMAC, AES-256-GCM, ES256. */
object JcaSealedLeaseCrypto : SealedLeaseCrypto {
    private val random = SecureRandom()
    private const val GCM_TAG_BITS = 128
    private const val NONCE_BYTES = 12

    override fun seal(
        plaintext: ByteArray,
        subject: String,
        senderNodeId: String,
        signer: ComputeNodeSigner,
        recipients: Map<String, String>,
    ): SealedPayload {
        require(recipients.isNotEmpty()) { "A sealed payload needs at least one recipient" }
        val contentKey = ByteArray(32).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val ciphertext = aes(Cipher.ENCRYPT_MODE, contentKey, nonce, contentAad(subject, senderNodeId), plaintext)
        val keys = recipients.toSortedMap().map { (nodeId, recipientPublicKey) ->
            val ephemeral = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val shared = KeyAgreement.getInstance("ECDH").apply {
                init(ephemeral.private)
                doPhase(decodePublic(recipientPublicKey), true)
            }.generateSecret()
            val ephemeralPublic = Base64.getEncoder().encodeToString(ephemeral.public.encoded)
            val wrapKey = hkdf(shared, salt = (ephemeralPublic + recipientPublicKey).encodeToByteArray(), info = "$subject|$nodeId")
            val wrapNonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val wrapped = aes(Cipher.ENCRYPT_MODE, wrapKey, wrapNonce, wrapAad(subject, senderNodeId, nodeId), contentKey)
            SealedKey(nodeId, ephemeralPublic, b64(wrapNonce), b64(wrapped))
        }
        val unsigned = SealedPayload(subject, senderNodeId, b64(nonce), b64(ciphertext), keys, signature = "")
        return unsigned.copy(signature = b64(signer.sign(SealedLeaseCrypto.signedMessage(unsigned))))
    }

    override fun open(
        payload: SealedPayload,
        nodeId: String,
        agreement: LeaseKeyAgreement,
        senderSigningPublicKey: String,
    ): ByteArray {
        if (!verify(senderSigningPublicKey, SealedLeaseCrypto.signedMessage(payload), payload.signature)) {
            throw SealedLeaseException("The sender's signature does not match")
        }
        val key = payload.keys.firstOrNull { it.recipientNodeId == nodeId }
            ?: throw SealedLeaseException("This payload was not sealed for $nodeId")
        try {
            val shared = agreement.agree(key.ephemeralPublicKey)
            val wrapKey = hkdf(shared, salt = (key.ephemeralPublicKey + agreement.publicKey).encodeToByteArray(), info = "${payload.subject}|$nodeId")
            val contentKey = aes(
                Cipher.DECRYPT_MODE, wrapKey, unb64(key.nonce), wrapAad(payload.subject, payload.senderNodeId, nodeId), unb64(key.wrappedKey),
            )
            return aes(
                Cipher.DECRYPT_MODE, contentKey, unb64(payload.nonce), contentAad(payload.subject, payload.senderNodeId), unb64(payload.ciphertext),
            )
        } catch (e: SealedLeaseException) {
            throw e
        } catch (e: Exception) {
            throw SealedLeaseException("The payload could not be opened: ${e.message}")
        }
    }

    private fun contentAad(subject: String, sender: String) = "content|$subject|$sender".encodeToByteArray()

    private fun wrapAad(subject: String, sender: String, recipient: String) = "wrap|$subject|$sender|$recipient".encodeToByteArray()

    private fun aes(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            updateAAD(aad)
            doFinal(input)
        }

    /** HKDF-SHA-256 (RFC 5869), one 32-byte block. */
    private fun hkdf(shared: ByteArray, salt: ByteArray, info: String): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt, "HmacSHA256")) }
        val prk = extract.doFinal(shared)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        expand.update(("aive-lease-wrap-v1|$info").encodeToByteArray())
        expand.update(1.toByte())
        return expand.doFinal()
    }

    private fun decodePublic(encoded: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(encoded)))

    override fun verify(signingPublicKey: String, message: ByteArray, signature: String): Boolean = runCatching {
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(decodePublic(signingPublicKey))
            update(message)
            verify(unb64(signature))
        }
    }.getOrDefault(false)

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}

/** A [LeaseKeyAgreement] held in software, for tests and for platforms without a hardware-backed key (not the Android Keystore path). */
class SoftwareLeaseKeyAgreement : LeaseKeyAgreement {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    override val publicKey: String = Base64.getEncoder().encodeToString(pair.public.encoded)

    override fun agree(peerPublicKey: String): ByteArray = KeyAgreement.getInstance("ECDH").apply {
        init(pair.private)
        doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(peerPublicKey))), true)
    }.generateSecret()
}
