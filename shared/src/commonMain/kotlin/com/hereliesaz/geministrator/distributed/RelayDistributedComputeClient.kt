package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.net.CleartextPolicy
import com.hereliesaz.geministrator.runCatchingCancellable
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/** The lease id a relay message reports on, or null for messages that are not about one of our leases. */
internal fun leaseMessageId(message: ComputeRelayServerMessage): String? = when (message) {
    is ComputeRelayServerMessage.LeaseAccepted -> message.leaseId
    is ComputeRelayServerMessage.LeaseClaimed -> message.leaseId
    is ComputeRelayServerMessage.LeaseRequeued -> message.leaseId
    is ComputeRelayServerMessage.LeaseCancelled -> message.leaseId
    is ComputeRelayServerMessage.SealedLeaseProgress -> message.leaseId
    is ComputeRelayServerMessage.SealedLeaseCompleted -> message.leaseId
    else -> null
}

/** A code that lets one new device enrol, until [expiresAtEpochMillis] by the relay's clock. */
data class ComputeInvite(val code: String, val expiresAtEpochMillis: Long)

/**
 * One node's session with a compute relay.
 *
 * [bearerToken] is the shared pool token and is used, with [invite] or [ownerToken], only to enrol [signer]'s public key with the
 * pool, once (remembered in [enrolmentLedger]). Every connection is then opened with a short-lived
 * request signed by [signer], and the relay binds the session to the node ID that signed it.
 */
class RelayDistributedComputeClient(
    private val httpClient: HttpClient,
    private val relayBaseUrl: String,
    private val poolId: String,
    private val bearerToken: String,
    initialNode: ComputeNodeDescriptor,
    private val signer: ComputeNodeSigner,
    /** Every lease, progress report and result is sealed with it (docs/architecture/COMPUTE_RELAY_E2E.md). */
    private val sealing: LeaseSealing,
    private val enrolmentLedger: ComputeNodeEnrolmentLedger = InMemoryComputeNodeEnrolmentLedger(),
    private val nowEpochMillis: () -> Long = ::currentEpochMillis,
    private val json: Json = defaultJson,
    /** The pool owner's token when the keeper set one; sent only with enrolment. */
    private val ownerToken: String? = null,
    /** The invite code the keeper typed for this device; needed once, to enrol. */
    private val invite: String? = null,
) {
    private val sessionMutex = Mutex()
    private var session: DefaultClientWebSocketSession? = null
    private var loopJob: Job? = null
    private var node = initialNode

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _onlineNodes = MutableStateFlow<Map<String, ComputeNodeDescriptor>>(emptyMap())
    val onlineNodes: StateFlow<Map<String, ComputeNodeDescriptor>> = _onlineNodes

    private val _leaseStates = MutableStateFlow<Map<String, DistributedLeaseState>>(emptyMap())
    val leaseStates: StateFlow<Map<String, DistributedLeaseState>> = _leaseStates

    private val _replayComplete = MutableStateFlow(false)

    /**
     * True once this session's replay of this node's leases has ended. From then on, a lease with no record in
     * [leaseStates] is one the relay does not hold; before it, it may only not have been replayed yet.
     */
    val replayComplete: StateFlow<Boolean> = _replayComplete

    /** Leases this node is the origin of, as published here or replayed to it. */
    private val ownLeases = MutableStateFlow<Set<String>>(emptySet())

    /** Own unfinished leases from before this session that its replay has not named yet. */
    private val unreplayed = MutableStateFlow<Set<String>>(emptySet())

    private val _offers = MutableSharedFlow<DistributedTaskEnvelope>(extraBufferCapacity = 32)
    val offers: SharedFlow<DistributedTaskEnvelope> = _offers

    private val _errors = MutableSharedFlow<ComputeRelayServerMessage.Error>(extraBufferCapacity = 16)
    val errors: SharedFlow<ComputeRelayServerMessage.Error> = _errors

    private val _enrolledNodes = MutableStateFlow<List<EnrolledComputeNode>>(emptyList())

    /** The pool's enrolled nodes as the relay last reported them, revoked ones included. */
    val enrolledNodes: StateFlow<List<EnrolledComputeNode>> = _enrolledNodes

    private val _revoked = MutableStateFlow(false)

    /** True once the relay has said this node's identity is revoked; the client then stops reconnecting. */
    val revoked: StateFlow<Boolean> = _revoked

    private val _needsInvite = MutableStateFlow(false)

    /** True once the relay refused to enrol this device without an invite; the client then stops until it is started with one. */
    val needsInvite: StateFlow<Boolean> = _needsInvite

    private val _createdInvite = MutableStateFlow<ComputeInvite?>(null)

    /** The invite this device last made, once the relay has taken it. */
    val createdInvite: StateFlow<ComputeInvite?> = _createdInvite

    /** The code of an invite the relay has not answered for yet. */
    private var requestedInvite: String? = null

    private val enroller = ComputeNodeEnroller(
        httpClient = httpClient,
        relayBaseUrl = relayBaseUrl,
        poolId = poolId,
        poolToken = bearerToken,
        signer = signer,
        nowEpochMillis = nowEpochMillis,
        json = json,
        ownerToken = ownerToken,
        invite = invite,
        encryption = sealing.agreement,
    )

    /** Leases offered to this node: who sent each, for sealing its progress and result back to the sender alone. */
    private val sealedOrigins = HashMap<String, String>()
    private val sealedOriginsMutex = Mutex()

    fun start(scope: CoroutineScope) {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            var backoffMillis = 1_000L
            while (isActive) {
                val connectedAt = TimeSource.Monotonic.markNow()
                try {
                    connectOnce(this)
                } catch (_: Throwable) {
                    _connected.value = false
                } finally {
                    sessionMutex.withLock {
                        session?.close()
                        session = null
                    }
                    _connected.value = false
                    _replayComplete.value = false
                }
                // A revoked identity cannot come back by retrying; the keeper has to set it up afresh.
                if (_revoked.value) break
                // Neither can one that has no invite: asking again with nothing new gets the same answer.
                if (_needsInvite.value) break
                // Only a connection that held for a while resets the backoff: a relay that accepts the
                // socket and then drops it must not be hammered once a second forever.
                backoffMillis = if (connectedAt.elapsedNow() >= STABLE_CONNECTION) 1_000L
                else (backoffMillis * 2).coerceAtMost(15_000L)
                delay(backoffMillis + Random.nextLong(backoffMillis / 4 + 1))
            }
        }
    }

    suspend fun stop() {
        loopJob?.cancel()
        loopJob = null
        sessionMutex.withLock {
            session?.close()
            session = null
        }
        _connected.value = false
        _replayComplete.value = false
    }

    suspend fun updateNode(updated: ComputeNodeDescriptor) {
        require(updated.nodeId == node.nodeId) { "nodeId cannot change while connected" }
        node = updated
        if (_connected.value) {
            send(ComputeRelayClientMessage.UpdateNode(updated))
        }
    }

    /** Seals [envelope] for the paired devices that have enrolled, and publishes it. The relay sees only [DistributedLeaseRouting]. */
    suspend fun publish(envelope: DistributedTaskEnvelope) {
        require(envelope.originNodeId == node.nodeId) { "lease origin must be this node" }
        val recipients = pairedNodeIds()
            .mapNotNull(::pairedNode)
            .associate { it.nodeId to it.encryptionPublicKey }
        if (recipients.isEmpty()) throw ComputeNodeEnrolmentException("no-paired-nodes", "No paired device can receive this task")
        ownLeases.update { it + envelope.leaseId }
        updateLease(DistributedLeaseState(leaseId = envelope.leaseId, phase = DistributedLeasePhase.Publishing))
        val sealed = sealing.crypto.seal(
            plaintext = json.encodeToString(DistributedTaskEnvelope.serializer(), envelope).encodeToByteArray(),
            subject = envelope.leaseId,
            senderNodeId = node.nodeId,
            signer = signer,
            recipients = recipients,
        )
        send(ComputeRelayClientMessage.PublishSealedLease(envelope.routing(), sealed))
        // Sent on the current session, so that session's replay (already sent, or without it) does not speak for it.
        unreplayed.update { it - envelope.leaseId }
    }

    /** The other enrolled devices whose keys still match the code the user confirmed. */
    internal fun pairedNodeIds(): Set<String> =
        _enrolledNodes.value.map { it.nodeId }.filter { it != node.nodeId && pairedNode(it) != null }.toSet()

    /**
     * [nodeId] as the pool lists it, only when it is not revoked and the keys listed are the ones the user paired with. Every key this client
     * seals to or checks a signature with comes from here.
     */
    private fun pairedNode(nodeId: String): EnrolledComputeNode? {
        val code = sealing.pairedNodes()[nodeId] ?: return null
        return _enrolledNodes.value.firstOrNull {
            it.nodeId == nodeId && !it.revoked && pairingCode(it.publicKey, it.encryptionPublicKey) == code
        }
    }

    /**
     * Opens a payload sealed to this node by [senderNodeId] for [subject]; null (and an error reported) when it cannot be trusted or opened.
     * [subject] is signed, so a relay cannot pass one lease's payload off as another's, or progress off as a result.
     */
    private suspend fun openSealed(sealed: SealedPayload, senderNodeId: String, leaseId: String, subject: String): ByteArray? {
        val sender = pairedNode(senderNodeId)
        if (sender == null || sealed.senderNodeId != senderNodeId || sealed.subject != subject) {
            _errors.emit(ComputeRelayServerMessage.Error("unpaired-sender", "A message came from a device that is not paired with this one", leaseId))
            return null
        }
        return try {
            sealing.crypto.open(sealed, node.nodeId, sealing.agreement, sender.publicKey)
        } catch (failure: SealedLeaseException) {
            _errors.emit(ComputeRelayServerMessage.Error("sealed-refused", failure.message ?: "A sealed message could not be opened", leaseId))
            null
        }
    }

    private suspend fun sealToOrigin(leaseId: String, purpose: String, body: ByteArray): SealedPayload? {
        val origin = sealedOriginsMutex.withLock { sealedOrigins[leaseId] } ?: return null
        val key = pairedNode(origin)?.encryptionPublicKey ?: return null
        return sealing.crypto.seal(body, "$leaseId#$purpose", node.nodeId, signer, mapOf(origin to key))
    }

    /**
     * Asks the relay for a lease offered to this node. The lease is recorded locally first: [handle] drops every
     * lease message for an id it does not know, so without the record the relay's own LeaseClaimed reply would be
     * discarded and the worker would never see its claim confirmed.
     */
    suspend fun claim(leaseId: String) {
        val recorded = recordClaimAttempt(leaseId)
        try {
            send(ComputeRelayClientMessage.ClaimLease(leaseId))
        } catch (failure: Throwable) {
            if (recorded) forgetUnclaimed(leaseId)
            throw failure
        }
    }

    /** Notes a lease this node is about to claim, unless it is already known. True when a record was added. */
    private fun recordClaimAttempt(leaseId: String): Boolean {
        if (leaseId in _leaseStates.value) return false
        updateLease(DistributedLeaseState(leaseId = leaseId, phase = DistributedLeasePhase.Pending))
        return true
    }

    /** Drops the record of a claim that was never confirmed for any worker, so a lost claim leaves nothing behind. */
    internal fun forgetUnclaimed(leaseId: String) {
        val state = _leaseStates.value[leaseId] ?: return
        if (state.phase == DistributedLeasePhase.Pending && state.workerNodeId == null) {
            _leaseStates.value = _leaseStates.value - leaseId
        }
    }

    suspend fun heartbeatLease(leaseId: String) {
        send(ComputeRelayClientMessage.LeaseHeartbeat(leaseId))
    }

    suspend fun progress(leaseId: String, progress: DistributedExecutionProgress) {
        // With no paired origin key there is nobody to tell; progress is dropped, never sent in the clear.
        val sealed = sealToOrigin(leaseId, "progress", json.encodeToString(DistributedExecutionProgress.serializer(), progress).encodeToByteArray())
            ?: return
        send(ComputeRelayClientMessage.SealedLeaseProgress(leaseId, sealed))
    }

    suspend fun complete(leaseId: String, result: DistributedExecutionResult) {
        val sealed = checkNotNull(
            sealToOrigin(leaseId, "result", json.encodeToString(DistributedExecutionResult.serializer(), result).encodeToByteArray()),
        ) { "The origin is not a paired device; a result is never sent in the clear" }
        send(ComputeRelayClientMessage.CompleteSealedLease(leaseId, result.status, sealed))
        sealedOriginsMutex.withLock { sealedOrigins.remove(leaseId) }
    }

    suspend fun cancel(leaseId: String, reason: String? = null) {
        send(ComputeRelayClientMessage.CancelLease(leaseId, reason))
    }

    suspend fun requestEnrolledNodes() {
        send(ComputeRelayClientMessage.ListEnrolledNodes)
    }

    /**
     * Revokes another node of the pool. The relay accepts this only with the pool owner's token;
     * without it a node can revoke only itself.
     */
    suspend fun revokeNode(nodeId: String, ownerToken: String? = null) {
        require(nodeId != node.nodeId) { "A node cannot revoke itself" }
        send(ComputeRelayClientMessage.RevokeNode(nodeId, ownerToken))
    }

    /** Asks the relay to let one new device enrol. The code appears in [createdInvite] once the relay has taken it. */
    suspend fun createInvite() {
        val code = checkNotNull(ComputeNodeAuth.newInviteCode()) { "This device cannot make a safe invite code" }
        requestedInvite = code
        send(ComputeRelayClientMessage.CreateInvite(ComputeNodeAuth.inviteHash(poolId, code)))
    }

    /**
     * Why the repository change [envelope] asks for has no approval this device can check, or null when it has one: signed, for exactly
     * this work, by the paired device that sent it.
     */
    fun approvalRefusal(envelope: DistributedTaskEnvelope): String? {
        val origin = pairedNode(envelope.originNodeId) ?: return "the device that sent it is not paired with this one"
        return leaseApprovalRefusal(envelope) { message, signature -> sealing.crypto.verify(origin.publicKey, message, signature) }
    }

    /**
     * A lease's progress and result are taken only from the worker that claimed it, where this client saw the
     * claim. A lease whose claim this client never saw (it connected after the claim) has no worker to compare
     * with and is taken as the relay reports it.
     */
    private fun fromClaimedWorker(leaseId: String, workerNodeId: String): Boolean {
        val claimed = _leaseStates.value[leaseId]?.workerNodeId ?: return true
        return claimed == workerNodeId
    }

    private fun workerMismatch(leaseId: String) = ComputeRelayServerMessage.Error(
        code = "worker-mismatch",
        message = "A lease report came from a node other than the one that claimed it and was ignored",
        leaseId = leaseId,
    )

    /** Enrols this node's key unless the ledger says it already is. Uses the pool token. */
    internal suspend fun ensureEnrolled() {
        val fingerprint = ComputeNodeEnrolmentLedger.fingerprint(
            relayBaseUrl, poolId, node.nodeId, signer.publicKey,
            ownerTokenHeld = !ownerToken.isNullOrBlank(), encryptionPublicKey = sealing.agreement.publicKey,
        )
        if (enrolmentLedger.isEnrolled(fingerprint)) return
        try {
            enroller.enrol(node.nodeId, node.displayName)
        } catch (refused: ComputeNodeEnrolmentException) {
            if (refused.code == ComputeNodeAuth.ERROR_NODE_REVOKED) _revoked.value = true
            if (refused.code == ComputeNodeAuth.ERROR_INVITE_REQUIRED) _needsInvite.value = true
            _errors.emit(ComputeRelayServerMessage.Error(code = refused.code, message = refused.message ?: refused.code))
            throw refused
        }
        enrolmentLedger.recordEnrolled(fingerprint)
    }

    private suspend fun connectOnce(scope: CoroutineScope) {
        require(relayBaseUrl.isNotBlank()) { "relayBaseUrl must not be blank" }
        require(poolId.isNotBlank()) { "poolId must not be blank" }
        require(bearerToken.isNotBlank()) { "bearerToken must not be blank" }
        require(isSecureRelayUrl(relayBaseUrl)) {
            "The relay is only reached over wss:// or https:// (plain ws:// and http:// are allowed for localhost only)"
        }

        ensureEnrolled()
        val signedHeaders = ComputeNodeAuth.signedConnectHeaders(
            signer = signer,
            poolId = poolId,
            nodeId = node.nodeId,
            timestampEpochMillis = nowEpochMillis(),
        )
        val socket = httpClient.webSocketSession(
            urlString = relayBaseUrl.trimEnd('/') + "/v1/compute/" + poolId,
        ) {
            signedHeaders.forEach { (name, value) -> header(name, value) }
        }
        sessionMutex.withLock { session = socket }
        socket.sendSerialized(
            ComputeRelayClientMessage.Register(
                protocolVersion = DISTRIBUTED_COMPUTE_PROTOCOL_VERSION,
                node = node,
            ),
        )

        val heartbeat = scope.launch {
            while (isActive) {
                delay(15_000)
                runCatchingCancellable { send(ComputeRelayClientMessage.NodeHeartbeat) }
            }
        }
        try {
            for (frame in socket.incoming) {
                if (frame !is Frame.Text) continue
                handle(json.decodeFromString<ComputeRelayServerMessage>(frame.readText()))
            }
        } finally {
            heartbeat.cancel()
        }
    }

    internal suspend fun handle(message: ComputeRelayServerMessage) {
        // Lease messages are taken only for leases this client knows: ones it published or claimed. LeaseAccepted is the
        // exception. The relay sends it only to a lease's origin, and first when it replays that origin's leases, so it is
        // how a restarted app, which remembers none of them, gets its record back. It carries no result: one is still taken
        // only if a paired device sealed and signed it for that very lease ID.
        if (message !is ComputeRelayServerMessage.LeaseAccepted) {
            leaseMessageId(message)?.let { if (it !in _leaseStates.value) return }
        }
        when (message) {
            is ComputeRelayServerMessage.Registered -> {
                require(message.protocolVersion == DISTRIBUTED_COMPUTE_PROTOCOL_VERSION) {
                    "Relay protocol " + message.protocolVersion +
                        " is incompatible with client " + DISTRIBUTED_COMPUTE_PROTOCOL_VERSION
                }
                _onlineNodes.value = message.onlineNodes.associateBy(ComputeNodeDescriptor::nodeId)
                _replayComplete.value = false
                unreplayed.value = ownLeases.value.filter(::isUnfinished).toSet()
                _connected.value = true
            }
            is ComputeRelayServerMessage.NodeJoined -> {
                _onlineNodes.value = _onlineNodes.value + (message.node.nodeId to message.node)
            }
            is ComputeRelayServerMessage.NodeUpdated -> {
                _onlineNodes.value = _onlineNodes.value + (message.node.nodeId to message.node)
            }
            is ComputeRelayServerMessage.NodeLeft -> {
                _onlineNodes.value = _onlineNodes.value - message.nodeId
            }
            is ComputeRelayServerMessage.LeaseAccepted -> {
                ownLeases.update { it + message.leaseId }
                unreplayed.update { it - message.leaseId }
                updateLease(DistributedLeaseState(message.leaseId, DistributedLeasePhase.Pending))
            }
            is ComputeRelayServerMessage.LeaseClaimed -> {
                val previous = _leaseStates.value[message.leaseId]
                updateLease(
                    DistributedLeaseState(
                        leaseId = message.leaseId,
                        phase = DistributedLeasePhase.Claimed,
                        workerNodeId = message.workerNodeId,
                        expiresAtEpochMillis = message.expiresAtEpochMillis,
                        progress = previous?.progress,
                        progressMessage = previous?.progressMessage,
                    ),
                )
            }
            is ComputeRelayServerMessage.LeaseRequeued -> {
                updateLease(
                    DistributedLeaseState(
                        leaseId = message.leaseId,
                        phase = DistributedLeasePhase.Pending,
                        progressMessage = message.reason,
                    ),
                )
            }
            ComputeRelayServerMessage.ReplayComplete -> {
                // The relay dropped these while this node was away (too old, or a restart without saved state). Their
                // records go, so they read as not held. A result or cancellation that did arrive is kept.
                val dropped = unreplayed.value.filter(::isUnfinished).toSet()
                _leaseStates.value = _leaseStates.value - dropped
                ownLeases.update { it - dropped }
                unreplayed.value = emptySet()
                _replayComplete.value = true
            }
            is ComputeRelayServerMessage.SealedLeaseOffered -> {
                val body = openSealed(message.sealed, message.routing.originNodeId, message.routing.leaseId, message.routing.leaseId)
                val envelope = body?.let { runCatching { json.decodeFromString(DistributedTaskEnvelope.serializer(), it.decodeToString()) }.getOrNull() }
                if (envelope == null) return
                // What the relay routed by must be what was sealed: a relay cannot attach one lease's routing to another's payload.
                if (envelope.leaseId != message.routing.leaseId || envelope.originNodeId != message.routing.originNodeId) {
                    _errors.emit(ComputeRelayServerMessage.Error("sealed-mismatch", "A sealed lease did not match its routing", message.routing.leaseId))
                    return
                }
                // The origin's own stamp, inside the seal: a relay cannot make an old lease look new.
                if (nowEpochMillis() - envelope.submittedAtEpochMillis > MAX_LEASE_OFFER_AGE_MILLIS) {
                    _errors.emit(ComputeRelayServerMessage.Error("stale-lease", "A lease too old to be genuine was offered and ignored", message.routing.leaseId))
                    return
                }
                sealedOriginsMutex.withLock { sealedOrigins[envelope.leaseId] = envelope.originNodeId }
                _offers.emit(envelope)
            }
            is ComputeRelayServerMessage.SealedLeaseProgress -> {
                val body = openSealed(message.sealed, message.workerNodeId, message.leaseId, "${message.leaseId}#progress")
                val progress = body?.let { runCatching { json.decodeFromString(DistributedExecutionProgress.serializer(), it.decodeToString()) }.getOrNull() }
                if (progress != null) onProgress(message.leaseId, message.workerNodeId, progress)
            }
            is ComputeRelayServerMessage.SealedLeaseCompleted -> {
                // The relay echoes the completion to the worker too; it is sealed for the origin only.
                if (message.workerNodeId == node.nodeId) return
                val body = openSealed(message.sealed, message.workerNodeId, message.leaseId, "${message.leaseId}#result")
                val result = body?.let { runCatching { json.decodeFromString(DistributedExecutionResult.serializer(), it.decodeToString()) }.getOrNull() }
                if (result != null) onCompleted(message.leaseId, message.workerNodeId, result)
            }
            is ComputeRelayServerMessage.LeaseCancelled -> {
                val previous = _leaseStates.value[message.leaseId]
                updateLease(
                    DistributedLeaseState(
                        leaseId = message.leaseId,
                        phase = DistributedLeasePhase.Cancelled,
                        workerNodeId = previous?.workerNodeId,
                        progressMessage = message.reason,
                    ),
                )
            }
            is ComputeRelayServerMessage.EnrolledNodes -> {
                _enrolledNodes.value = message.nodes
            }
            is ComputeRelayServerMessage.InviteCreated -> {
                val code = requestedInvite
                if (code != null && ComputeNodeAuth.inviteHash(poolId, code) == message.codeHash) {
                    requestedInvite = null
                    _createdInvite.value = ComputeInvite(code, message.expiresAtEpochMillis)
                }
            }
            is ComputeRelayServerMessage.Error -> {
                when (message.code) {
                    // The relay lost its record (for example it restarted without saved state): enrol again.
                    ComputeNodeAuth.ERROR_NODE_NOT_ENROLLED -> enrolmentLedger.forget()
                    ComputeNodeAuth.ERROR_NODE_REVOKED -> _revoked.value = true
                    else -> Unit
                }
                _errors.emit(message)
            }
        }
    }

    /** True while [leaseId] has a record that still awaits an outcome. */
    private fun isUnfinished(leaseId: String): Boolean = when (_leaseStates.value[leaseId]?.phase) {
        DistributedLeasePhase.Publishing,
        DistributedLeasePhase.Pending,
        DistributedLeasePhase.Claimed,
        DistributedLeasePhase.Running,
        DistributedLeasePhase.Verifying,
        -> true
        DistributedLeasePhase.Completed,
        DistributedLeasePhase.Failed,
        DistributedLeasePhase.Cancelled,
        null,
        -> false
    }

    private suspend fun onProgress(leaseId: String, workerNodeId: String, progress: DistributedExecutionProgress) {
        if (!fromClaimedWorker(leaseId, workerNodeId)) {
            _errors.emit(workerMismatch(leaseId))
            return
        }
        val phase = when (progress.status) {
            com.hereliesaz.geministrator.domain.TaskRunStatus.Verifying -> DistributedLeasePhase.Verifying
            else -> DistributedLeasePhase.Running
        }
        val previous = _leaseStates.value[leaseId]
        // The state is replaced in place: one entry per lease that updates, not a line per report.
        updateLease(
            DistributedLeaseState(
                leaseId = leaseId,
                phase = phase,
                workerNodeId = workerNodeId,
                expiresAtEpochMillis = previous?.expiresAtEpochMillis,
                progress = progress.progress,
                progressMessage = progress.message,
            ),
        )
    }

    private suspend fun onCompleted(leaseId: String, workerNodeId: String, result: DistributedExecutionResult) {
        if (!fromClaimedWorker(leaseId, workerNodeId)) {
            _errors.emit(workerMismatch(leaseId))
            return
        }
        val phase = if (result.status == com.hereliesaz.geministrator.domain.TaskRunStatus.Completed) {
            DistributedLeasePhase.Completed
        } else {
            DistributedLeasePhase.Failed
        }
        updateLease(
            DistributedLeaseState(
                leaseId = leaseId,
                phase = phase,
                workerNodeId = workerNodeId,
                progress = if (phase == DistributedLeasePhase.Completed) 1f else null,
                progressMessage = result.progressMessage,
                artifacts = result.artifacts,
                failureMessage = result.failureMessage,
            ),
        )
    }

    /** Test seam: when set, messages go here instead of the socket (an in-memory relay). */
    internal var outbound: (suspend (ComputeRelayClientMessage) -> Unit)? = null

    private suspend fun send(message: ComputeRelayClientMessage) {
        outbound?.let { it(message); return }
        val socket = sessionMutex.withLock { session }
            ?: error("Distributed compute relay is not connected")
        socket.sendSerialized(message)
    }

    private suspend fun DefaultClientWebSocketSession.sendSerialized(message: ComputeRelayClientMessage) {
        send(Frame.Text(json.encodeToString(ComputeRelayClientMessage.serializer(), message)))
    }

    private fun updateLease(state: DistributedLeaseState) {
        _leaseStates.value = _leaseStates.value + (state.leaseId to state)
    }

    companion object {
        val defaultJson: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            classDiscriminator = "type"
            // A sealed envelope carries a WorkflowRun, whose taskRuns are keyed by TaskDefinitionId (not a JSON primitive).
            allowStructuredMapKeys = true
        }

        private val STABLE_CONNECTION = 30.seconds
    }
}

interface DistributedComputeGateway {
    val localNodeId: String
    fun isAvailable(): Boolean
    fun leaseState(leaseId: String): DistributedLeaseState?

    /** True when the relay is known not to hold [leaseId]; false while that cannot be told yet. */
    fun isLeaseGone(leaseId: String): Boolean = false
    suspend fun submit(envelope: DistributedTaskEnvelope)
    suspend fun cancel(leaseId: String, reason: String? = null)

    /** Paired devices online now that could run such a lease, best first: who a slice of a split task can go to. */
    fun eligiblePeers(requirements: DistributedComputeRequirements, executorKind: String): List<String> = emptyList()
}

class RelayDistributedComputeGateway(
    private val client: RelayDistributedComputeClient,
    override val localNodeId: String,
) : DistributedComputeGateway {
    override fun isAvailable(): Boolean = client.connected.value

    override fun leaseState(leaseId: String): DistributedLeaseState? = client.leaseStates.value[leaseId]

    override fun isLeaseGone(leaseId: String): Boolean = client.replayComplete.value && leaseId !in client.leaseStates.value

    override suspend fun submit(envelope: DistributedTaskEnvelope) = client.publish(envelope)

    override suspend fun cancel(leaseId: String, reason: String?) = client.cancel(leaseId, reason)

    override fun eligiblePeers(requirements: DistributedComputeRequirements, executorKind: String): List<String> {
        val paired = client.pairedNodeIds()
        return client.onlineNodes.value.values
            .filter { it.nodeId != localNodeId && it.nodeId in paired && it.canRun(requirements, executorKind) }
            .sortedWith(compareByDescending<ComputeNodeDescriptor> { it.preferenceScore(requirements) }.thenBy { it.nodeId })
            .map { it.nodeId }
    }
}

@OptIn(ExperimentalTime::class)
internal fun currentEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** True for wss/https, or ws/http to a loopback host, where the bearer token cannot cross a network in clear. */
internal fun isSecureRelayUrl(url: String): Boolean {
    val trimmed = url.trim()
    val scheme = trimmed.substringBefore("://", missingDelimiterValue = "").lowercase()
    if (scheme == "wss" || scheme == "https") return true
    if (scheme != "ws" && scheme != "http") return false
    val host = CleartextPolicy.hostOf("http://" + trimmed.substringAfter("://").lowercase())
    return host in setOf("localhost", "127.0.0.1", "::1")
}
