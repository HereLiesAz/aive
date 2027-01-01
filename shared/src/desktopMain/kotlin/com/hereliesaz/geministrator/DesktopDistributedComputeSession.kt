package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.distributed.ComputeNodeDescriptor
import com.hereliesaz.geministrator.distributed.ComputeNodeEnrolmentLedger
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.DistributedComputeExecutorIntegration
import com.hereliesaz.geministrator.distributed.DistributedComputeWorker
import com.hereliesaz.geministrator.distributed.RelayDistributedComputeClient
import com.hereliesaz.geministrator.distributed.RelayDistributedComputeGateway
import com.hereliesaz.geministrator.distributed.SettingsComputeNodeEnrolmentLedger
import com.hereliesaz.geministrator.distributed.SystemExecutorDistributedWorkloadRunner
import com.hereliesaz.geministrator.distributed.computeWorkDecision
import com.hereliesaz.geministrator.domain.ComputeAccelerator
import com.hereliesaz.geministrator.domain.ComputePlatform
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One desktop-JVM node in a compute pool: the desktop app's, or `aive serve`'s when the keeper switched it on (docs/CLI.md, "Compute pool").
 * The caller supplies [httpClient] (with the WebSockets plugin), which [close] closes.
 */
class DesktopDistributedComputeSession(
    private val configuration: DistributedComputeConfiguration,
    token: String,
    baseIntegrations: TaskExecutorIntegrationRegistry,
    private val supportedExecutorKinds: Set<String>,
    /** This device's identity; the pool token only enrols it. */
    signer: DesktopComputeNodeSigner,
    private val httpClient: HttpClient,
    /** The repositories of this device's own projects: pool leases may use its repository credentials for these only. */
    trustedRepositories: suspend () -> Collection<RepositoryRef>,
    /** The pool owner's token, when the keeper set one: lets this device revoke others and re-enrol itself. */
    ownerToken: String? = null,
    enrolmentLedger: ComputeNodeEnrolmentLedger = SettingsComputeNodeEnrolmentLedger(),
    /** The sharing switch as it changes: a window hidden in the tray builds no new session when it is turned. */
    private val sharing: Flow<Boolean>? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + loggingExceptionHandler("DesktopCompute"))

    @Volatile
    private var currentNode: ComputeNodeDescriptor = desktopComputeNode(configuration, supportedExecutorKinds)

    val node: ComputeNodeDescriptor get() = currentNode

    @Volatile
    private var shared: Boolean = configuration.sharingEnabled

    private val refreshing = Mutex()

    /** [DesktopComputeNodeSigner.loadOrCreate] always supplies the key; without it there is no session, never a plaintext one. */
    private val encryption = checkNotNull(signer.encryption) { "This compute identity has no encryption key" }

    /** What another device's user compares before pairing with this one, computed from this device's own keys. */
    val ownPairingCode: String = com.hereliesaz.geministrator.distributed.pairingCode(signer.publicKey, encryption.publicKey)

    val client = RelayDistributedComputeClient(
        httpClient = httpClient,
        relayBaseUrl = configuration.relayUrl,
        poolId = configuration.poolId,
        bearerToken = token,
        initialNode = currentNode,
        signer = signer,
        enrolmentLedger = enrolmentLedger,
        ownerToken = ownerToken,
        invite = configuration.invite.ifBlank { null },
        // Everything between devices is sealed for the paired ones (docs/architecture/COMPUTE_RELAY_E2E.md).
        sealing = com.hereliesaz.geministrator.distributed.LeaseSealing(
            agreement = encryption,
            crypto = com.hereliesaz.geministrator.distributed.JcaSealedLeaseCrypto,
            pairedNodes = { configuration.pairedNodes },
        ),
    )

    private val gateway = RelayDistributedComputeGateway(client, currentNode.nodeId)

    val executorIntegrations: TaskExecutorIntegrationRegistry =
        baseIntegrations.withIntegration(
            DistributedComputeExecutorIntegration(
                gateway = gateway,
                localIntegrations = baseIntegrations,
                approvals = com.hereliesaz.geministrator.distributed.LeaseApprovals(currentNode.nodeId, signer),
                localNode = { currentNode },
            ),
        )

    private val worker = DistributedComputeWorker(
        client = client,
        nodeProvider = { currentNode },
        runners = listOf(
            SystemExecutorDistributedWorkloadRunner(
                integrations = baseIntegrations,
                nowEpochMillis = System::currentTimeMillis,
                // Pool leases may use this device's repository credentials only for its own projects.
                trustedRepositories = trustedRepositories,
                approvalRefusal = client::approvalRefusal,
            ),
        ),
        scope = scope,
        // Kept across restarts, so a relay cannot replay a lease after one.
        finished = com.hereliesaz.geministrator.distributed.SettingsFinishedLeaseLedger(),
    )

    fun start() {
        client.start(scope)
        // The worker stays subscribed even while this computer holds work back; each offer is checked
        // against [currentNode], so plugging in later needs no new session.
        worker.start()
        sharing?.let { switch ->
            scope.launch {
                switch.distinctUntilChanged().collect { on ->
                    shared = on
                    refreshNode()
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(POWER_RECHECK_MILLIS)
                refreshNode()
            }
        }
    }

    private suspend fun refreshNode() = refreshing.withLock {
        val updated = desktopComputeNode(configuration.copy(sharingEnabled = shared), supportedExecutorKinds)
        if (updated != currentNode) {
            currentNode = updated
            runCatching { client.updateNode(updated) }
        }
    }

    fun close() {
        scope.cancel()
        httpClient.close()
    }
}

/** How often a computer that needs external power looks at its power source again. */
private const val POWER_RECHECK_MILLIS = 60_000L

fun desktopComputeNode(
    configuration: DistributedComputeConfiguration,
    supportedExecutorKinds: Set<String>,
    /** Null when the computer cannot tell (or the keeper does not require external power, so nobody asked). */
    onExternalPower: Boolean? = if (configuration.requireExternalPower) DesktopPowerSource.probe() else null,
): ComputeNodeDescriptor {
    val runtime = Runtime.getRuntime()
    val memoryMiB = runtime.maxMemory().coerceAtLeast(0L) / (1024L * 1024L)
    val architecture = System.getProperty("os.arch", "desktop")
    // A desktop cannot see whether its network is metered, so that check never holds it back.
    val decision = computeWorkDecision(configuration, meteredNetwork = null, onExternalPower = onExternalPower)

    return ComputeNodeDescriptor(
        nodeId = configuration.nodeId,
        displayName = configuration.displayName,
        platform = ComputePlatform.Desktop,
        architecture = architecture,
        logicalProcessors = runtime.availableProcessors().coerceAtLeast(1),
        memoryMiB = memoryMiB,
        accelerators = setOf(ComputeAccelerator.Cpu),
        capabilities = buildSet {
            add("workflow-executor")
            add("desktop")
            add("local-workspace")
            if (onExternalPower == true) add("external-power")
            decision.hold?.let { add(it.capability) }
        },
        supportedExecutorKinds = supportedExecutorKinds,
        maxParallelLeases = configuration.maxParallelLeases,
        acceptsWork = decision.accepts,
        meteredNetwork = false,
        onExternalPower = onExternalPower,
    )
}

/** Whether a relay address is one the pool token may be sent to: wss/https, or ws/http to this computer only. */
fun isUsableRelayUrl(url: String): Boolean = com.hereliesaz.geministrator.distributed.isSecureRelayUrl(url)
