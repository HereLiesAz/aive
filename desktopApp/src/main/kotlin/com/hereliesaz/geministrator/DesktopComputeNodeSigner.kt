package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.distributed.ComputeNodeSigner
import com.hereliesaz.geministrator.distributed.LeaseKeyAgreement
import javax.crypto.KeyAgreement
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** The system store could not be read right now; the node identity was left untouched. */
internal class IdentityUnreadableException :
    IllegalStateException("The system store could not be read, so this device's compute identity was left unchanged. Unlock it and try again.")

/**
 * This desktop's compute node identity: a P-256 key pair (JCA). The private key is kept in the OS
 * credential store through [DesktopDistributedComputeCredentialStore.forNodeIdentity], with the same
 * plaintext-preferences fallback as the relay token when no store works.
 */
internal class DesktopComputeNodeSigner(
    private val keyPair: KeyPair,
    /** The ECDH key pair for sealed leases, kept beside the signing key; null in an identity written before sealed leases. */
    private val encryptionKeyPair: KeyPair? = null,
) : ComputeNodeSigner {
    override val publicKey: String = Base64.getEncoder().encodeToString(keyPair.public.encoded)

    /** This node's ECDH key for sealed leases, or null for an older identity ([withEncryption] adds one). */
    val encryption: LeaseKeyAgreement? = encryptionKeyPair?.let { pair ->
        object : LeaseKeyAgreement {
            override val publicKey: String = Base64.getEncoder().encodeToString(pair.public.encoded)

            override fun agree(peerPublicKey: String): ByteArray = KeyAgreement.getInstance("ECDH").apply {
                init(pair.private)
                doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(peerPublicKey))), true)
            }.generateSecret()
        }
    }

    /** The same identity with a fresh ECDH key pair added. */
    fun withEncryption(): DesktopComputeNodeSigner = DesktopComputeNodeSigner(keyPair, newKeyPair())

    override fun sign(message: ByteArray): ByteArray =
        Signature.getInstance(SIGNATURE_ALGORITHM).run {
            initSign(keyPair.private)
            update(message)
            sign()
        }

    /** `<SPKI>.<PKCS#8>` of the signing key, then the same two parts of the ECDH key when there is one; all Base64; the form the credential store keeps. */
    fun encoded(): String {
        val signing = publicKey + SEPARATOR + Base64.getEncoder().encodeToString(keyPair.private.encoded)
        val encryption = encryptionKeyPair ?: return signing
        return signing + SEPARATOR + Base64.getEncoder().encodeToString(encryption.public.encoded) + SEPARATOR +
            Base64.getEncoder().encodeToString(encryption.private.encoded)
    }

    companion object {
        private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
        private const val SEPARATOR = "."

        private fun newKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        fun generate(): DesktopComputeNodeSigner = DesktopComputeNodeSigner(newKeyPair(), newKeyPair())

        /** The signer in [encoded], or null when it is not a key pair this class wrote. */
        fun decode(encoded: String): DesktopComputeNodeSigner? = runCatching {
            val parts = encoded.trim().split(SEPARATOR).takeIf { it.size == 2 || it.size == 4 } ?: return null
            val factory = KeyFactory.getInstance("EC")
            fun pair(publicPart: String, privatePart: String) = KeyPair(
                factory.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicPart))),
                factory.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(privatePart))),
            )
            DesktopComputeNodeSigner(pair(parts[0], parts[1]), if (parts.size == 4) pair(parts[2], parts[3]) else null)
        }.getOrNull()

        /**
         * The stored identity, or a new one handed to [write] when there is none (or the stored
         * value is not a key pair). An unreadable store (locked, timed out) never creates or
         * overwrites an identity: it throws [IdentityUnreadableException] so the caller retries later.
         */
        fun loadOrCreate(
            read: () -> StoredSecret,
            write: (String) -> Unit,
        ): DesktopComputeNodeSigner {
            when (val stored = read()) {
                is StoredSecret.Found -> decode(stored.value)?.let { found ->
                    if (found.encryption != null) return found
                    // An identity from before sealed leases: add the ECDH key and keep it.
                    return found.withEncryption().also { write(it.encoded()) }
                }
                StoredSecret.Unreadable -> throw IdentityUnreadableException()
                StoredSecret.Absent -> Unit
            }
            return generate().also { write(it.encoded()) }
        }

        fun loadOrCreate(store: DesktopDistributedComputeCredentialStore): DesktopComputeNodeSigner =
            loadOrCreate(read = store::readSecret, write = store::writeToken)
    }
}
