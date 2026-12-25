package com.hereliesaz.geministrator.relay

import com.hereliesaz.geministrator.distributed.DistributedExecutionProgress
import com.hereliesaz.geministrator.distributed.DistributedExecutionResult
import com.hereliesaz.geministrator.distributed.DistributedTaskEnvelope
import com.hereliesaz.geministrator.distributed.SealedKey
import com.hereliesaz.geministrator.distributed.SealedPayload
import com.hereliesaz.geministrator.distributed.routing

/*
 * The relay never opens a payload, so these tests hand it payloads that only look sealed. The client's sealing is covered in :shared.
 */

/** Every worker name the relay tests use: a lease is offered only to the nodes its keys name. */
private val testRecipients = arrayOf("keeper", "origin", "eligible", "ineligible", "worker", "worker-2", "other")

internal fun sealedFor(subject: String, sender: String, vararg recipients: String, body: String = "c") = SealedPayload(
    subject = subject, senderNodeId = sender, nonce = "n", ciphertext = body,
    keys = recipients.map { SealedKey(it, "e", "n", "w") }, signature = "s",
)

internal suspend fun RelayPool.publish(originNodeId: String, envelope: DistributedTaskEnvelope) =
    publishSealed(originNodeId, envelope.routing(), sealedFor(envelope.leaseId, originNodeId, *testRecipients))

internal suspend fun RelayPool.progress(workerNodeId: String, leaseId: String, progress: DistributedExecutionProgress) =
    progressSealed(workerNodeId, leaseId, sealedFor("$leaseId#progress", workerNodeId, "origin", body = progress.message ?: "c"))

internal suspend fun RelayPool.complete(workerNodeId: String, leaseId: String, result: DistributedExecutionResult) =
    completeSealed(workerNodeId, leaseId, result.status, sealedFor("$leaseId#result", workerNodeId, "origin", body = result.progressMessage ?: "c"))
