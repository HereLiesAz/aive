package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.Sha256
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/*
 * Stand-ins for the JCA crypto, which commonTest cannot reach: they keep the shape of a sealed payload (subject, sender, recipients) so the
 * client's own checks can be tested. SealedLeaseCryptoTest covers the real cryptography.
 */

internal class FakeKeyAgreement(nodeId: String) : LeaseKeyAgreement {
    override val publicKey: String = "enc-$nodeId"
    override fun agree(peerPublicKey: String): ByteArray = peerPublicKey.encodeToByteArray()
}

internal object FakeSealedLeaseCrypto : SealedLeaseCrypto {
    override fun seal(
        plaintext: ByteArray,
        subject: String,
        senderNodeId: String,
        signer: ComputeNodeSigner,
        recipients: Map<String, String>,
    ): SealedPayload {
        require(recipients.isNotEmpty())
        return SealedPayload(
            subject = subject,
            senderNodeId = senderNodeId,
            nonce = "nonce",
            ciphertext = plaintext.decodeToString(),
            keys = recipients.keys.map { SealedKey(it, "ephemeral", "nonce", "wrapped") },
            signature = "signature",
        )
    }

    override fun open(payload: SealedPayload, nodeId: String, agreement: LeaseKeyAgreement, senderSigningPublicKey: String): ByteArray {
        if (payload.keys.none { it.recipientNodeId == nodeId }) throw SealedLeaseException("Not sealed for $nodeId")
        return payload.ciphertext.encodeToByteArray()
    }

    /** The fake "signature" names the key and hashes the message, as [FakeApprovalSigner] makes it. */
    override fun verify(signingPublicKey: String, message: ByteArray, signature: String): Boolean =
        signature == fakeSignature(signingPublicKey, message)
}

@OptIn(ExperimentalEncodingApi::class)
private fun fakeSignature(publicKey: String, message: ByteArray): String =
    Base64.Default.encode("$publicKey:${Sha256.hex(message)}".encodeToByteArray())

/** A signer whose signatures [FakeSealedLeaseCrypto] can check. */
internal class FakeApprovalSigner(override val publicKey: String) : ComputeNodeSigner {
    override fun sign(message: ByteArray): ByteArray = "$publicKey:${Sha256.hex(message)}".encodeToByteArray()
}

/** What a pool lists for [nodeId] when its keys are [signingKey] and [FakeKeyAgreement]'s. */
internal fun fakeEnrolled(nodeId: String, signingKey: String, encryptionKey: String = "enc-$nodeId") = EnrolledComputeNode(
    nodeId = nodeId,
    displayName = nodeId,
    publicKeyFingerprint = "fingerprint",
    enrolledAtEpochMillis = 1,
    publicKey = signingKey,
    encryptionPublicKey = encryptionKey,
)

/** Sealing for [nodeId], paired with each of [others] on their real (unswapped) keys. */
internal fun fakeSealing(nodeId: String, signingKey: String, vararg others: String) = LeaseSealing(
    agreement = FakeKeyAgreement(nodeId),
    crypto = FakeSealedLeaseCrypto,
    pairedNodes = { others.associateWith { pairingCode(signingKey, "enc-$it") } },
)
