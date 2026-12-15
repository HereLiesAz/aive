package com.hereliesaz.geministrator.distributed

import kotlinx.serialization.Serializable

/**
 * A payload sealed for named nodes (docs/architecture/COMPUTE_RELAY_E2E.md): encrypted once with a random content key, the key wrapped for each
 * recipient, the whole signed by the sender. The relay stores and forwards it and cannot read it. Every binary field is standard padded Base64.
 */
@Serializable
data class SealedPayload(
    /** Names the payload (a lease id, or a lease id and a purpose); bound into every encryption as associated data, so it cannot be moved. */
    val subject: String,
    val senderNodeId: String,
    /** AES-256-GCM nonce of [ciphertext]. */
    val nonce: String,
    val ciphertext: String,
    val keys: List<SealedKey>,
    /** The sender's ES256 signature over [SealedLeaseCrypto.signedMessage]. */
    val signature: String,
)

/** The content key wrapped for one recipient. */
@Serializable
data class SealedKey(
    val recipientNodeId: String,
    /** The ephemeral ECDH P-256 public key the wrapping key came from (X.509 SubjectPublicKeyInfo). */
    val ephemeralPublicKey: String,
    val nonce: String,
    val wrappedKey: String,
)

/**
 * A node's ECDH P-256 key, beside its signing key. The private key never leaves the implementation (the Android Keystore from API 31, the desktop
 * OS store).
 */
interface LeaseKeyAgreement {
    /** Base64 X.509 SubjectPublicKeyInfo of the node's ECDH public key; enrolled with the pool beside the signing key. */
    val publicKey: String

    /** The raw ECDH shared value with [peerPublicKey] (Base64 SPKI). */
    fun agree(peerPublicKey: String): ByteArray
}

/** Thrown when a sealed payload is not for this node, was altered, or was not signed by the sender. */
class SealedLeaseException(message: String) : IllegalStateException(message)

interface SealedLeaseCrypto {
    /**
     * Seals [plaintext] for [recipients] (node id to ECDH public key), signed by [signer] as [senderNodeId]. Throws when there are no
     * recipients.
     */
    fun seal(
        plaintext: ByteArray,
        subject: String,
        senderNodeId: String,
        signer: ComputeNodeSigner,
        recipients: Map<String, String>,
    ): SealedPayload

    /**
     * Opens [payload] as [nodeId] with [agreement], after checking [senderSigningPublicKey] (the sender's enrolled ES256 key) signed it. Throws
     * [SealedLeaseException] when it was not sealed for [nodeId], the signature is wrong, or anything was changed.
     */
    fun open(
        payload: SealedPayload,
        nodeId: String,
        agreement: LeaseKeyAgreement,
        senderSigningPublicKey: String,
    ): ByteArray

    companion object {
        const val VERSION: String = "aive-sealed-lease-v1"

        /** What the sender signs: every field, in order, one per line, so no field can be moved into another. */
        fun signedMessage(payload: SealedPayload): ByteArray = buildString {
            append(VERSION).append('\n')
            append(payload.subject).append('\n')
            append(payload.senderNodeId).append('\n')
            append(payload.nonce).append('\n')
            append(payload.ciphertext).append('\n')
            payload.keys.sortedBy { it.recipientNodeId }.forEach { key ->
                append(key.recipientNodeId).append('\n')
                append(key.ephemeralPublicKey).append('\n')
                append(key.nonce).append('\n')
                append(key.wrappedKey).append('\n')
            }
        }.encodeToByteArray()
    }
}

/** What a client needs to seal and open leases: its ECDH key, the crypto, and the nodes the keeper allowed to take work. */
class LeaseSealing(
    val agreement: LeaseKeyAgreement,
    val crypto: SealedLeaseCrypto,
    /** The ids of the nodes the keeper allowed to receive sealed work; read at each publish, so a change takes effect at once. */
    val allowedNodeIds: () -> Set<String>,
)
