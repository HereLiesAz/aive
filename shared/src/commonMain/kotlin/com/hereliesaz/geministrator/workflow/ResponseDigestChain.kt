package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.Sha256
import kotlinx.serialization.Serializable

/**
 * One hashed entry in a session's provider-response chain (docs/THREAT_MODEL.md).
 * Each entry commits to the previous digest, session id, sequence number and response payload.
 * The app records these and checks none of them (docs/roadmap.md, group 6).
 */
@Serializable
data class ResponseDigestEntry(
    val sessionId: String,
    val sequence: Long,
    val payloadSha256: String,
    val previousChainSha256: String,
    val chainSha256: String,
)

/**
 * A per-session hash chain of provider responses. [verify] can tell an edited or reordered list of entries from the
 * one recorded; no caller in the app keeps a list to verify.
 */
class ResponseDigestChain(
    val sessionId: String,
    initialHead: String = GENESIS_DIGEST,
    initialSequence: Long = 0L,
) {
    private var currentHead: String = initialHead
    private var currentSequence: Long = initialSequence
    private val seenPayloads = linkedSetOf<String>()

    val headDigest: String get() = currentHead
    val sequence: Long get() = currentSequence

    /**
     * Appends [payload] to the session chain and returns its digest entry.
     * Throws [IllegalStateException] if the exact payload digest has already been recorded in this chain
     * when [rejectExactReplay] is true.
     */
    fun record(payload: String, rejectExactReplay: Boolean = false): ResponseDigestEntry {
        val payloadHash = Sha256.hex(payload.encodeToByteArray())
        if (rejectExactReplay && payloadHash in seenPayloads) {
            throw IllegalStateException("Replayed provider response detected in session $sessionId at sequence ${currentSequence + 1}")
        }
        val nextSeq = currentSequence + 1L
        val chainHash = computeChainDigest(
            previousChainSha256 = currentHead,
            sessionId = sessionId,
            sequence = nextSeq,
            payloadSha256 = payloadHash,
        )
        val entry = ResponseDigestEntry(
            sessionId = sessionId,
            sequence = nextSeq,
            payloadSha256 = payloadHash,
            previousChainSha256 = currentHead,
            chainSha256 = chainHash,
        )
        currentHead = chainHash
        currentSequence = nextSeq
        seenPayloads += payloadHash
        return entry
    }

    companion object {
        val GENESIS_DIGEST: String = "0".repeat(64)

        fun computeChainDigest(
            previousChainSha256: String,
            sessionId: String,
            sequence: Long,
            payloadSha256: String,
        ): String = Sha256.hex("$previousChainSha256|$sessionId|$sequence|$payloadSha256".encodeToByteArray())

        /** Returns true iff [entries] form an unbroken chain for [sessionId] starting from [GENESIS_DIGEST]. */
        fun verify(sessionId: String, entries: List<ResponseDigestEntry>): Boolean {
            var expectedPrev = GENESIS_DIGEST
            var expectedSeq = 1L
            for (entry in entries) {
                if (entry.sessionId != sessionId) return false
                if (entry.sequence != expectedSeq) return false
                if (entry.previousChainSha256 != expectedPrev) return false
                val expected = computeChainDigest(expectedPrev, sessionId, expectedSeq, entry.payloadSha256)
                if (entry.chainSha256 != expected) return false
                expectedPrev = entry.chainSha256
                expectedSeq += 1L
            }
            return true
        }
    }
}
