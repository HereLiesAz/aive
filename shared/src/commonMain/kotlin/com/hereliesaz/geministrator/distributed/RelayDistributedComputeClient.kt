package com.hereliesaz.geministrator.distributed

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
    is ComputeRelayServerMessage.LeaseProgress -> message.leaseId
    is ComputeRelayServerMessage.LeaseCompleted -> message.leaseId
    is ComputeRelayServerMessage.LeaseCancelled -> message.leaseId
    is ComputeRelayServerMessage.SealedLeaseProgress -> message.leaseId
    is ComputeRelayServerMessage.SealedLeaseCompleted -> message.leaseId
    else -> null
}

/**
 * One node's session with a compute relay.
 *
 * [bearerToken] is the shared pool token and is used only to enrol [signer]'s public key with the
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
    private val enrolmentLedger: ComputeNodeEnrolmentLedger = InMemoryComputeNodeEnrolmentLedger(),
    private val nowEpochMillis: () -> Long = ::currentEpochMillis,
    private val json: Json = defaultJson,
    /** The pool owner's token when the keeper set one; sent only with enrolment. */
    private val ownerToken: String? = null,
    /** Sealed leases (docs/architecture/COMPUTE_RELAY_E2E.md): without it, leases travel in the clear as they always did. */
    private val sealing: LeaseSealing? = null,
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

    private val enroller = ComputeNodeEnroller(
        httpClient = httpClient,
        relayBaseUrl = relayBaseUrl,
        poolId = poolId,
        poolToken = bearerToken,
        signer = signer,
        nowEpochMillis = nowEpochMillis,
        json = json,
        ownerToken = ownerToken,
        encryption = sealing?.agreement,
    )

    /** Leases this node took as a sealed offer: who sent each, for sealing its progress and result back to the sender alone. */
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
                }
                // A revoked identity cannot come back by retrying; the keeper has to set it up afresh.
                if (_revoked.value) break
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
    }

    suspend fun updateNode(updated: ComputeNodeDescriptor) {
        require(updated.nodeId == node.nodeId) { "nodeId cannot change while connected" }
        node = updated
        if (_connected.value) {
            send(ComputeRelayClientMessage.UpdateNode(updated))
        }
    }

    suspend fun publish(envelope: DistributedTaskEnvelope) {
        require(envelope.originNodeId == node.nodeId) { "lease origin must be this node" }
        sealing?.let { return publishSealed(envelope, it) }
        updateLease(
            DistributedLeaseState(
                leaseId = envelope.leaseId,
                phase = DistributedLeasePhase.Publishing,
            ),
        )
        send(ComputeRelayClientMessage.PublishLease(envelope))
    }

    /** Seals [envelope] for the nodes the keeper allowed that can run it and have enrolled an encryption key, and publishes it. */
    private suspend fun publishSealed(envelope: DistributedTaskEnvelope, sealing: LeaseSealing) {
        val routing = envelope.routing()
        val allowed = sealing.allowedNodeIds()
        val recipients = _enrolledNodes.value
            .filter { !it.revoked && it.nodeId != node.nodeId && it.nodeId in allowed && !it.encryptionPublicKey.isNullOrBlank() }
            .associate { it.nodeId to checkNotNull(it.encryptionPublicKey) }
        if (recipients.isEmpty()) throw ComputeNodeEnrolmentException("no-allowed-nodes", "No node you allowed to take work can receive sealed tasks")
        updateLease(DistributedLeaseState(leaseId = envelope.leaseId, phase = DistributedLeasePhase.Publishing))
        val sealed = sealing.crypto.seal(
            plaintext = json.encodeToString(DistributedTaskEnvelope.serializer(), envelope).encodeToByteArray(),
            subject = envelope.leaseId,
            senderNodeId = node.nodeId,
            signer = signer,
            recipients = recipients,
        )
        send(ComputeRelayClientMessage.PublishSealedLease(routing, sealed))
    }

    /** The signing key the pool recorded for [nodeId], for checking what it sealed. */
    private fun signingKeyOf(nodeId: String): String? = _enrolledNodes.value.firstOrNull { it.nodeId == nodeId && !it.revoked }?.publicKey?.takeIf(String::isNotBlank)

    private fun encryptionKeyOf(nodeId: String): String? = _enrolledNodes.value.firstOrNull { it.nodeId == nodeId && !it.revoked }?.encryptionPublicKey?.takeIf(String::isNotBlank)

    /** Opens a payload sealed to this node by [senderNodeId]; null (and an error reported) when it cannot be opened. */
    private suspend fun openSealed(sealed: SealedPayload, senderNodeId: String, leaseId: String): ByteArray? {
        val sealing = sealing ?: return null
        val signingKey = signingKeyOf(senderNodeId)
        if (signingKey == null || sealed.senderNodeId != senderNodeId) {
            _errors.emit(ComputeRelayServerMessage.Error("unknown-sender", "A sealed message came from a node this pool does not list", leaseId))
            return null
        }
        return try {
            sealing.crypto.open(sealed, node.nodeId, sealing.agreement, signingKey)
        } catch (failure: SealedLeaseException) {
            _errors.emit(ComputeRelayServerMessage.Error("sealed-refused", failure.message ?: "A sealed message could not be opened", leaseId))
            null
        }
    }

    private suspend fun sealToOrigin(leaseId: String, purpose: String, body: ByteArray): SealedPayload? {
        val sealing = sealing ?: return null
        val origin = sealedOriginsMutex.withLock { sealedOrigins[leaseId] } ?: return null
        val key = encryptionKeyOf(origin) ?: return null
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
        val sealed = sealToOrigin(leaseId, "progress", json.encodeToString(DistributedExecutionProgress.serializer(), progress).encodeToByteArray())
        if (sealed != null) send(ComputeRelayClientMessage.SealedLeaseProgress(leaseId, sealed))
        else if (!isSealedLease(leaseId)) send(ComputeRelayClientMessage.LeaseProgress(leaseId, progress))
        // A sealed lease never falls back to plaintext: with no origin key the progress is dropped.
    }

    suspend fun complete(leaseId: String, result: DistributedExecutionResult) {
        val sealed = sealToOrigin(leaseId, "result", json.encodeToString(DistributedExecutionResult.serializer(), result).encodeToByteArray())
        if (sealed != null) {
            send(ComputeRelayClientMessage.CompleteSealedLease(leaseId, result.status, sealed))
            sealedOriginsMutex.withLock { sealedOrigins.remove(leaseId) }
        } else {
            check(!isSealedLease(leaseId)) { "The origin's encryption key is unknown; a sealed result is never sent in the clear" }
            send(ComputeRelayClientMessage.CompleteLease(leaseId, result))
        }
    }

    private suspend fun isSealedLease(leaseId: String): Boolean = sealedOriginsMutex.withLock { leaseId in sealedOrigins }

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
            ownerTokenHeld = !ownerToken.isNullOrBlank(), encryptionPublicKey = sealing?.agreement?.publicKey,
        )
        if (enrolmentLedger.isEnrolled(fingerprint)) return
        try {
            enroller.enrol(node.nodeId, node.displayName)
        } catch (refused: ComputeNodeEnrolmentException) {
            if (refused.code == ComputeNodeAuth.ERROR_NODE_REVOKED) _revoked.value = true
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
        // Lease messages are accepted only for leases this client published; a relay cannot
        // introduce results for ids it was never given.
        leaseMessageId(message)?.let { if (it !in _leaseStates.value) return }
        when (message) {
            is ComputeRelayServerMessage.Registered -> {
                require(message.protocolVersion == DISTRIBUTED_COMPUTE_PROTOCOL_VERSION) {
                    "Relay protocol " + message.protocolVersion +
                        " is incompatible with client " + DISTRIBUTED_COMPUTE_PROTOCOL_VERSION
                }
                _onlineNodes.value = message.onlineNodes.associateBy(ComputeNodeDescriptor::nodeId)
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
                updateLease(DistributedLeaseState(message.leaseId, DistributedLeasePhase.Pending))
            }
            is ComputeRelayServerMessage.LeaseOffered -> {
                _offers.emit(message.envelope)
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
            is ComputeRelayServerMessage.LeaseProgress -> onProgress(message.leaseId, message.workerNodeId, message.progress)
            is ComputeRelayServerMessage.LeaseCompleted -> onCompleted(message.leaseId, message.workerNodeId, message.result)
            is ComputeRelayServerMessage.SealedLeaseOffered -> {
                val body = openSealed(message.sealed, message.routing.originNodeId, message.routing.leaseId)
                val envelope = body?.let { runCatching { json.decodeFromString(DistributedTaskEnvelope.serializer(), it.decodeToString()) }.getOrNull() }
                if (envelope == null) return
                // What the relay routed by must be what was sealed: a relay cannot attach one lease's routing to another's payload.
                if (envelope.leaseId != message.routing.leaseId || envelope.originNodeId != message.routing.originNodeId) {
                    _errors.emit(ComputeRelayServerMessage.Error("sealed-mismatch", "A sealed lease did not match its routing", message.routing.leaseId))
                    return
                }
                sealedOriginsMutex.withLock { sealedOrigins[envelope.leaseId] = envelope.originNodeId }
                _offers.emit(envelope)
            }
            is ComputeRelayServerMessage.SealedLeaseProgress -> {
                val body = openSealed(message.sealed, message.workerNodeId, message.leaseId)
                val progress = body?.let { runCatching { json.decodeFromString(DistributedExecutionProgress.serializer(), it.decodeToString()) }.getOrNull() }
                if (progress != null) onProgress(message.leaseId, message.workerNodeId, progress)
            }
            is ComputeRelayServerMessage.SealedLeaseCompleted -> {
                // The relay echoes the completion to the worker too; it is sealed for the origin only.
                if (message.workerNodeId == node.nodeId) return
                val body = openSealed(message.sealed, message.workerNodeId, message.leaseId)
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
        }

        private val STABLE_CONNECTION = 30.seconds
    }
}

interface DistributedComputeGateway {
    val localNodeId: String
    fun isAvailable(): Boolean
    fun leaseState(leaseId: String): DistributedLeaseState?
    suspend fun submit(envelope: DistributedTaskEnvelope)
    suspend fun cancel(leaseId: String, reason: String? = null)
}

class RelayDistributedComputeGateway(
    private val client: RelayDistributedComputeClient,
    override val localNodeId: String,
) : DistributedComputeGateway {
    override fun isAvailable(): Boolean = client.connected.value

    override fun leaseState(leaseId: String): DistributedLeaseState? = client.leaseStates.value[leaseId]

    override suspend fun submit(envelope: DistributedTaskEnvelope) = client.publish(envelope)

    override suspend fun cancel(leaseId: String, reason: String?) = client.cancel(leaseId, reason)
}

@OptIn(ExperimentalTime::class)
private fun currentEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** True for wss/https, or ws/http to a loopback host, where the bearer token cannot cross a network in clear. */
internal fun isSecureRelayUrl(url: String): Boolean {
    val trimmed = url.trim()
    val scheme = trimmed.substringBefore("://", missingDelimiterValue = "").lowercase()
    if (scheme == "wss" || scheme == "https") return true
    if (scheme != "ws" && scheme != "http") return false
    val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@')
    val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.lowercase() in setOf("localhost", "127.0.0.1", "[::1]")
}
