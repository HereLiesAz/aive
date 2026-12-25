package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.ComputePlatform
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout

/** Two clients and a worker joined by an in-memory relay: a lease the worker claims must run on the worker. */
class DistributedLeaseClaimTest {
    private companion object {
        const val SIGNING_KEY = "UFVCTElDLUtFWQ=="
    }

    private val opened = mutableListOf<HttpClient>()

    @AfterTest
    fun closeOpenedClients() {
        opened.forEach { it.close() }
        opened.clear()
    }

    private fun client(nodeId: String, vararg paired: String = arrayOf("origin", "worker")): RelayDistributedComputeClient {
        val http = HttpClient(MockEngine { respond("") }).also { opened += it }
        return RelayDistributedComputeClient(
            httpClient = http,
            relayBaseUrl = "wss://relay.example",
            poolId = "pool",
            bearerToken = "pool-token",
            initialNode = node(nodeId),
            signer = object : ComputeNodeSigner {
                override val publicKey: String = SIGNING_KEY
                override fun sign(message: ByteArray): ByteArray = message
            },
            sealing = fakeSealing(nodeId, SIGNING_KEY, *paired),
            nowEpochMillis = { 1_000L },
        )
    }

    private fun node(nodeId: String) = ComputeNodeDescriptor(
        nodeId = nodeId,
        displayName = nodeId,
        platform = ComputePlatform.Desktop,
        architecture = "x86_64",
        logicalProcessors = 4,
        memoryMiB = 8_192,
    )

    /** Routes each client's outgoing messages the way the relay does, to both ends. */
    private class InMemoryRelay(val origin: RelayDistributedComputeClient, val worker: RelayDistributedComputeClient) {
        var claimedBy: String? = "worker"
        val claims = mutableListOf<String>()

        suspend fun join() {
            origin.handle(ComputeRelayServerMessage.Registered(nodeId = "origin", onlineNodes = emptyList()))
            worker.handle(ComputeRelayServerMessage.Registered(nodeId = "worker", onlineNodes = emptyList()))
            val enrolled = ComputeRelayServerMessage.EnrolledNodes(listOf(fakeEnrolled("origin", SIGNING_KEY), fakeEnrolled("worker", SIGNING_KEY)))
            origin.handle(enrolled)
            worker.handle(enrolled)
            origin.outbound = { message ->
                if (message is ComputeRelayClientMessage.PublishSealedLease) {
                    origin.handle(ComputeRelayServerMessage.LeaseAccepted(message.routing.leaseId))
                    worker.handle(ComputeRelayServerMessage.SealedLeaseOffered(message.routing, message.sealed))
                }
            }
            worker.outbound = { message ->
                when (message) {
                    is ComputeRelayClientMessage.ClaimLease -> {
                        claims += message.leaseId
                        val winner = claimedBy
                        if (winner != null) {
                            val claimed = ComputeRelayServerMessage.LeaseClaimed(message.leaseId, winner, 31_000L)
                            origin.handle(claimed)
                            worker.handle(claimed)
                        }
                    }
                    is ComputeRelayClientMessage.SealedLeaseProgress -> {
                        origin.handle(ComputeRelayServerMessage.SealedLeaseProgress(message.leaseId, "worker", message.sealed))
                    }
                    is ComputeRelayClientMessage.CompleteSealedLease -> {
                        val done = ComputeRelayServerMessage.SealedLeaseCompleted(message.leaseId, "worker", message.status, message.sealed)
                        origin.handle(done)
                        worker.handle(done)
                    }
                    else -> Unit
                }
            }
        }
    }

    private class RecordingRunner : DistributedWorkloadRunner {
        val ran = mutableListOf<String>()
        override suspend fun run(
            envelope: DistributedTaskEnvelope,
            onProgress: suspend (DistributedExecutionProgress) -> Unit,
        ): DistributedExecutionResult {
            ran += envelope.leaseId
            return DistributedExecutionResult(status = TaskRunStatus.Completed, progressMessage = "ran here")
        }
    }

    @Test
    fun aLeaseTheWorkerClaimsRunsOnTheWorkerAndTheOriginSeesItComplete() = runTest {
        val origin = client("origin")
        val workerClient = client("worker")
        val relay = InMemoryRelay(origin, workerClient)
        relay.join()
        val runner = RecordingRunner()
        val worker = DistributedComputeWorker(workerClient, { node("worker") }, listOf(runner), backgroundScope)
        worker.startOffers()
        runCurrent() // let the offer collector subscribe before anything is published

        origin.publish(envelope("lease-1"))

        val finished = withTimeout(60_000) {
            origin.leaseStates.first { it["lease-1"]?.phase == DistributedLeasePhase.Completed }
        }.getValue("lease-1")
        assertEquals(listOf("lease-1"), relay.claims)
        assertEquals(listOf("lease-1"), runner.ran)
        assertEquals("worker", finished.workerNodeId)
        assertEquals("ran here", finished.progressMessage)
    }

    @Test
    fun aRelayThatOffersAFinishedLeaseAgainDoesNotGetItRunTwice() = runTest {
        val origin = client("origin")
        val workerClient = client("worker")
        InMemoryRelay(origin, workerClient).join()
        val runner = RecordingRunner()
        val worker = DistributedComputeWorker(workerClient, { node("worker") }, listOf(runner), backgroundScope, nowEpochMillis = { 1_000L })
        worker.startOffers()
        runCurrent()
        var offer: ComputeRelayClientMessage.PublishSealedLease? = null
        val relayed = origin.outbound!!
        origin.outbound = { offer = it as ComputeRelayClientMessage.PublishSealedLease; relayed(it) }

        origin.publish(envelope("lease-replay"))
        withTimeout(60_000) { origin.leaseStates.first { it["lease-replay"]?.phase == DistributedLeasePhase.Completed } }
        runCurrent()
        val again = checkNotNull(offer)
        workerClient.handle(ComputeRelayServerMessage.SealedLeaseOffered(again.routing, again.sealed))
        runCurrent()

        assertEquals(listOf("lease-replay"), runner.ran)
    }

    @Test
    fun aClaimTheRelayAnswersForAnotherWorkerDoesNotRunHereAndLeavesNoRecordOfAnUnconfirmedClaim() = runTest {
        val origin = client("origin")
        val workerClient = client("worker")
        val relay = InMemoryRelay(origin, workerClient)
        relay.join()
        relay.claimedBy = null // the relay never confirms this claim
        val runner = RecordingRunner()
        val worker = DistributedComputeWorker(workerClient, { node("worker") }, listOf(runner), backgroundScope)
        worker.startOffers()
        runCurrent() // let the offer collector subscribe before anything is published

        origin.publish(envelope("lease-2"))
        // The worker waits 5 s (virtual) for the confirmation, then lets go.
        withTimeout(60_000) { workerClient.leaseStates.first { "lease-2" in it } }
        withTimeout(60_000) { workerClient.leaseStates.first { "lease-2" !in it } }

        assertEquals(listOf("lease-2"), relay.claims)
        assertTrue(runner.ran.isEmpty())
        assertNull(workerClient.leaseStates.value["lease-2"])
        assertFalse(origin.leaseStates.value["lease-2"]?.phase == DistributedLeasePhase.Completed)
    }

    @Test
    fun aLeaseMessageForAnIdNobodyClaimedOrPublishedIsStillDropped() = runTest {
        val workerClient = client("worker")
        workerClient.handle(ComputeRelayServerMessage.LeaseClaimed("stranger", "worker", 1L))
        assertNull(workerClient.leaseStates.value["stranger"])
    }

    @Test
    fun aRestartedOriginTakesTheReplayOfALeaseItNoLongerRemembers() = runTest {
        val origin = client("origin")
        val workerClient = client("worker")
        InMemoryRelay(origin, workerClient).join()
        var offer: ComputeRelayClientMessage.PublishSealedLease? = null
        origin.outbound = { offer = it as ComputeRelayClientMessage.PublishSealedLease }
        var completion: ComputeRelayClientMessage.CompleteSealedLease? = null
        workerClient.outbound = { completion = it as ComputeRelayClientMessage.CompleteSealedLease }
        origin.publish(envelope("lease-restart"))
        val published = checkNotNull(offer)
        workerClient.handle(ComputeRelayServerMessage.SealedLeaseOffered(published.routing, published.sealed))
        workerClient.complete("lease-restart", DistributedExecutionResult(status = TaskRunStatus.Completed, progressMessage = "ran here"))
        val done = checkNotNull(completion)

        // The same node after an app restart: same keys, no lease records. The relay replays to it.
        val restarted = client("origin")
        InMemoryRelay(restarted, client("worker")).join()
        fun replayed(leaseId: String) = ComputeRelayServerMessage.SealedLeaseCompleted(leaseId, "worker", done.status, done.sealed)
        restarted.handle(ComputeRelayServerMessage.LeaseAccepted("lease-restart"))
        restarted.handle(replayed("lease-restart"))

        val state = restarted.leaseStates.value.getValue("lease-restart")
        assertEquals(DistributedLeasePhase.Completed, state.phase)
        assertEquals("worker", state.workerNodeId)
        assertEquals("ran here", state.progressMessage)

        // A relay that reports that result under another lease ID gets nowhere: it is sealed for the first one.
        restarted.handle(ComputeRelayServerMessage.LeaseAccepted("lease-other"))
        restarted.handle(replayed("lease-other"))
        assertEquals(DistributedLeasePhase.Pending, restarted.leaseStates.value.getValue("lease-other").phase)
    }

    @Test
    fun aLeaseTheReplayDoesNotNameReadsAsGoneOnlyOnceTheReplayHasEnded() = runTest {
        val origin = client("origin")
        InMemoryRelay(origin, client("worker")).join()
        val gateway = RelayDistributedComputeGateway(origin, "origin")
        val registered = ComputeRelayServerMessage.Registered(nodeId = "origin", onlineNodes = emptyList())
        origin.publish(envelope("lease-kept"))
        origin.publish(envelope("lease-dropped"))

        // Reconnected: the relay still holds one of the two.
        origin.handle(registered)
        origin.publish(envelope("lease-new")) // published on this session, after its replay was taken
        origin.handle(ComputeRelayServerMessage.LeaseAccepted("lease-kept"))
        assertFalse(gateway.isLeaseGone("lease-dropped"))
        assertFalse(gateway.isLeaseGone("lease-never-known"))
        origin.handle(ComputeRelayServerMessage.ReplayComplete)

        assertTrue(gateway.isLeaseGone("lease-dropped"))
        assertTrue(gateway.isLeaseGone("lease-never-known"))
        assertFalse(gateway.isLeaseGone("lease-kept"))
        assertFalse(gateway.isLeaseGone("lease-new"))
    }

    @Test
    fun nothingIsPublishedUntilADeviceIsPaired() = runTest {
        val origin = client("origin", paired = emptyArray())
        val relay = InMemoryRelay(origin, client("worker"))
        relay.join()

        val refused = assertFailsWith<ComputeNodeEnrolmentException> { origin.publish(envelope("lease-unpaired")) }
        assertEquals("no-paired-nodes", refused.code)
    }

    @Test
    fun aKeyTheRelaySwappedIsNeverSealedTo() = runTest {
        val origin = client("origin")
        origin.handle(ComputeRelayServerMessage.EnrolledNodes(listOf(fakeEnrolled("worker", SIGNING_KEY, encryptionKey = "enc-relay"))))
        var sent = 0
        origin.outbound = { sent++ }

        assertFailsWith<ComputeNodeEnrolmentException> { origin.publish(envelope("lease-swapped")) }
        assertEquals(0, sent)
    }

    @Test
    fun aWorkerTakesNoOfferFromADeviceItHasNotPairedWith() = runTest {
        val origin = client("origin")
        val workerClient = client("worker", paired = emptyArray())
        InMemoryRelay(origin, workerClient).join()
        val runner = RecordingRunner()
        val worker = DistributedComputeWorker(workerClient, { node("worker") }, listOf(runner), backgroundScope)
        worker.startOffers()
        runCurrent()

        origin.publish(envelope("lease-stranger"))
        runCurrent()

        assertTrue(runner.ran.isEmpty())
    }

    private fun envelope(leaseId: String): DistributedTaskEnvelope {
        val projectId = ProjectId("project")
        val workflowId = WorkflowDefinitionId("workflow")
        val taskId = TaskDefinitionId("test")
        val delegate = TaskExecutor.TestRunner("./gradlew test")
        val executor = TaskExecutor.Distributed(delegate = delegate, requirements = DistributedComputeRequirements())
        val task = TaskDefinition(id = taskId, name = "Run tests", objective = "Run the tests", roleId = null, executor = executor)
        val taskRun = TaskRun(
            id = TaskRunId("test-run"),
            taskDefinitionId = taskId,
            status = TaskRunStatus.Running,
            assignedRoleId = null,
            executor = executor,
        )
        return DistributedTaskEnvelope(
            leaseId = leaseId,
            originNodeId = "origin",
            project = Project(id = projectId, name = "Project", createdAtEpochMillis = 1, updatedAtEpochMillis = 1),
            definition = WorkflowDefinition(id = workflowId, name = "Workflow", tasks = listOf(task)),
            run = WorkflowRun(
                id = WorkflowRunId("run"),
                projectId = projectId,
                workflowDefinitionId = workflowId,
                objective = "Test",
                status = WorkflowRunStatus.Running,
                taskRuns = mapOf(taskId to taskRun),
                createdAtEpochMillis = 1,
                updatedAtEpochMillis = 1,
            ),
            task = task,
            taskRun = taskRun,
            delegatedExecutor = delegate,
            requirements = DistributedComputeRequirements(),
            submittedAtEpochMillis = 1,
        )
    }
}
