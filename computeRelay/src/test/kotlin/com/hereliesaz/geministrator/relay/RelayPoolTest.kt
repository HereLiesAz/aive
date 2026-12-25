package com.hereliesaz.geministrator.relay

import com.hereliesaz.geministrator.distributed.ComputeNodeDescriptor
import com.hereliesaz.geministrator.distributed.ComputeRelayServerMessage
import com.hereliesaz.geministrator.distributed.DistributedExecutionProgress
import com.hereliesaz.geministrator.distributed.DistributedExecutionResult
import com.hereliesaz.geministrator.distributed.DistributedTaskEnvelope
import com.hereliesaz.geministrator.distributed.JcaSealedLeaseCrypto
import com.hereliesaz.geministrator.distributed.SoftwareLeaseKeyAgreement
import com.hereliesaz.geministrator.distributed.routing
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
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class RelayPoolTest {
    private val testJson = com.hereliesaz.geministrator.distributed.RelayDistributedComputeClient.defaultJson

    @Test
    fun aPoolWithUnreadableSavedStateStartsEmptyInsteadOfFailing() {
        val store = UnreadableRelayStateStore()
        // State sealed under another token (a rotation), or damaged, must not make the pool unusable.
        RelayPool("pool", stateStore = store, nowEpochMillis = { 1_000L })
        assertTrue(store.deleted, "the unreadable file is dropped")
    }

    @Test
    fun onlyEligibleWorkersReceiveOffersAndFirstClaimWins() = runBlocking {
        var now = 1_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        val eligible = RecordingPeer()
        val ineligible = RecordingPeer()

        pool.register(node("origin", setOf("origin")), origin)
        pool.register(node("eligible", setOf("tests")), eligible)
        pool.register(node("ineligible", setOf("gpu")), ineligible)

        val envelope = envelope()
        pool.publish("origin", envelope)

        assertTrue(origin.messages.any { it is ComputeRelayServerMessage.LeaseAccepted })
        assertTrue(eligible.messages.any { it is ComputeRelayServerMessage.SealedLeaseOffered })
        assertTrue(ineligible.messages.none { it is ComputeRelayServerMessage.SealedLeaseOffered })

        pool.claim("eligible", envelope.leaseId)
        pool.claim("ineligible", envelope.leaseId)

        val claimed = origin.messages.filterIsInstance<ComputeRelayServerMessage.LeaseClaimed>().single()
        assertEquals("eligible", claimed.workerNodeId)
        assertTrue(
            ineligible.messages.filterIsInstance<ComputeRelayServerMessage.Error>()
                .any { it.code == "lease-already-claimed" || it.code == "worker-ineligible" },
        )
    }

    @Test
    fun aSealedLeaseIsOfferedOnlyToItsRecipientsAndTheRelayNeverHoldsItsContents(): Unit = runBlocking {
        val pool = RelayPool("pool", nowEpochMillis = { 1_000L })
        val origin = RecordingPeer()
        val named = RecordingPeer()
        val notNamed = RecordingPeer()
        pool.register(node("origin", setOf("origin")), origin)
        pool.register(node("named", setOf("tests")), named)
        pool.register(node("other", setOf("tests")), notNamed)

        val routing = envelope().routing()
        val sealed = sealedFor(routing.leaseId, "origin", "named")
        pool.publishSealed("origin", routing, sealed)

        assertTrue(origin.messages.any { it is ComputeRelayServerMessage.LeaseAccepted })
        val offered = named.messages.filterIsInstance<ComputeRelayServerMessage.SealedLeaseOffered>().single()
        assertEquals(sealed, offered.sealed)
        assertTrue(notNamed.messages.none { it is ComputeRelayServerMessage.SealedLeaseOffered })

        // a node that was not named cannot claim it
        pool.claim("other", routing.leaseId)
        assertTrue(notNamed.messages.filterIsInstance<ComputeRelayServerMessage.Error>().any { it.code == "worker-ineligible" })

        pool.claim("named", routing.leaseId)
        val result = sealedFor("${routing.leaseId}#result", "named", "origin")
        pool.completeSealed("named", routing.leaseId, TaskRunStatus.Completed, result)
        val done = origin.messages.filterIsInstance<ComputeRelayServerMessage.SealedLeaseCompleted>().single()
        assertEquals(TaskRunStatus.Completed, done.status)
        assertEquals(result, done.sealed)
    }

    @Test
    fun aSealedLeaseMustBeSealedByItsPublisherForItsOwnLeaseId(): Unit = runBlocking {
        val pool = RelayPool("pool", nowEpochMillis = { 1_000L })
        pool.register(node("origin", setOf("origin")), RecordingPeer())
        val routing = envelope().routing()
        assertFailsWith<IllegalArgumentException> { pool.publishSealed("origin", routing, sealedFor("another", "origin", "x")) }
        assertFailsWith<IllegalArgumentException> { pool.publishSealed("origin", routing, sealedFor(routing.leaseId, "someone-else", "x")) }
    }

    @Test
    fun whatTheRelayForwardsAndStoresHoldsNothingOfTheTaskAndTheNamedWorkerOpensIt(): Unit = runBlocking {
        val directory = Files.createTempDirectory("aive-relay-sealed")
        val store = EncryptedFileRelayStateStore(directory, "relay-secret")
        val pool = RelayPool("pool", nowEpochMillis = { 1_000L }, stateStore = store)
        val origin = RecordingPeer()
        val worker = RecordingPeer()
        pool.register(node("origin", setOf("origin")), origin)
        pool.register(node("worker", setOf("tests")), worker)

        val signer = TestSigner()
        val agreement = SoftwareLeaseKeyAgreement()
        val envelope = envelope()
        val plaintext = testJson.encodeToString(DistributedTaskEnvelope.serializer(), envelope)
        val sealed = JcaSealedLeaseCrypto.seal(
            plaintext.encodeToByteArray(), envelope.leaseId, "origin", signer, mapOf("worker" to agreement.publicKey),
        )
        pool.publishSealed("origin", envelope.routing(), sealed)

        val offered = worker.messages.filterIsInstance<ComputeRelayServerMessage.SealedLeaseOffered>().single()
        val onTheWire = testJson.encodeToString(ComputeRelayServerMessage.serializer(), offered)
        val atRest = testJson.encodeToString(PersistedRelayLease.serializer(), store.load("pool").single())
        for (seen in listOf(onTheWire, atRest)) {
            assertFalse("Run the test suite" in seen)
            assertFalse("Project" in seen)
            assertFalse("gradlew" in seen)
        }
        assertEquals(plaintext, JcaSealedLeaseCrypto.open(offered.sealed, "worker", agreement, signer.publicKey).decodeToString())
    }

    @Test
    fun expiredWorkerLeaseIsRequeuedAndOfferedAgain() = runBlocking {
        var now = 10_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        val worker = RecordingPeer()

        pool.register(node("origin", setOf("origin")), origin)
        pool.register(node("worker", setOf("tests")), worker)
        val envelope = envelope(leaseDurationMillis = 5_000)
        pool.publish("origin", envelope)
        pool.claim("worker", envelope.leaseId)

        now += 5_001
        val offersBefore = worker.messages.count { it is ComputeRelayServerMessage.SealedLeaseOffered }
        pool.sweepExpired()

        assertTrue(origin.messages.any { it is ComputeRelayServerMessage.LeaseRequeued })
        assertTrue(worker.messages.any {
            it is ComputeRelayServerMessage.LeaseCancelled &&
                it.reason?.contains("requeued") == true
        })
        assertTrue(worker.messages.count { it is ComputeRelayServerMessage.SealedLeaseOffered } > offersBefore)
    }

    @Test
    fun originDisconnectKeepsWorkerRunningAndReplaysCompletionOnReconnect() = runBlocking {
        var now = 20_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        val worker = RecordingPeer()

        pool.register(node("origin", setOf("origin")), origin)
        pool.register(node("worker", setOf("tests")), worker)
        val envelope = envelope()
        pool.publish("origin", envelope)
        pool.claim("worker", envelope.leaseId)
        pool.progress(
            "worker",
            envelope.leaseId,
            DistributedExecutionProgress(
                status = TaskRunStatus.Running,
                progress = 0.5f,
                message = "Halfway",
            ),
        )

        pool.unregister("origin", origin)

        assertEquals(1, pool.pendingLeaseCount())
        assertTrue(worker.messages.none {
            it is ComputeRelayServerMessage.LeaseCancelled &&
                it.reason == "Origin node disconnected"
        })

        now += 1_000
        pool.complete(
            "worker",
            envelope.leaseId,
            DistributedExecutionResult(
                status = TaskRunStatus.Completed,
                progressMessage = "Done",
            ),
        )
        assertEquals(0, pool.pendingLeaseCount())

        val resumedOrigin = RecordingPeer()
        pool.register(node("origin", setOf("origin")), resumedOrigin)
        pool.replayOriginLeases("origin", resumedOrigin)

        assertTrue(resumedOrigin.messages.any {
            it is ComputeRelayServerMessage.SealedLeaseCompleted &&
                it.leaseId == envelope.leaseId &&
                it.status == TaskRunStatus.Completed
        })
    }

    @Test
    fun pendingLeaseSurvivesOriginDisconnectAndIsOfferedToLaterWorker() = runBlocking {
        val pool = RelayPool("pool", nowEpochMillis = { 22_000L })
        val origin = RecordingPeer()

        pool.register(node("origin", setOf("origin")), origin)
        val envelope = envelope()
        pool.publish("origin", envelope)
        pool.unregister("origin", origin)

        val lateWorker = RecordingPeer()
        pool.register(node("worker", setOf("tests")), lateWorker)

        assertEquals(1, pool.pendingLeaseCount())
        assertTrue(lateWorker.messages.any {
            it is ComputeRelayServerMessage.SealedLeaseOffered && it.routing.leaseId == envelope.leaseId
        })
    }

    @Test
    fun retainedTerminalLeaseExpiresAfterResumeWindow() = runBlocking {
        var now = 40_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        val worker = RecordingPeer()

        pool.register(node("origin", setOf("origin")), origin)
        pool.register(node("worker", setOf("tests")), worker)
        val envelope = envelope()
        pool.publish("origin", envelope)
        pool.claim("worker", envelope.leaseId)
        pool.unregister("origin", origin)
        pool.complete(
            "worker",
            envelope.leaseId,
            DistributedExecutionResult(status = TaskRunStatus.Completed),
        )
        pool.unregister("worker", worker)

        assertTrue(!pool.isEmpty())
        now += 24L * 60L * 60L * 1_000L + 1L
        pool.sweepExpired()
        assertTrue(pool.isEmpty())
    }

    @Test
    fun unfinishedLeaseRequeuesAfterRelayProcessRestart() = runBlocking {
        val directory = Files.createTempDirectory("aive-relay-test")
        val store = EncryptedFileRelayStateStore(directory, "relay-secret")
        val first = RelayPool("pool", nowEpochMillis = { 50_000L }, stateStore = store)
        val origin = RecordingPeer()
        val worker = RecordingPeer()

        first.register(node("origin", setOf("origin")), origin)
        first.register(node("worker", setOf("tests")), worker)
        val envelope = envelope("restart-pending")
        first.publish("origin", envelope)
        first.claim("worker", envelope.leaseId)
        assertNull(
            store.load("pool").single().workerNodeId,
            "Live worker ownership must never be persisted for unfinished work",
        )

        val restarted = RelayPool("pool", nowEpochMillis = { 51_000L }, stateStore = store)
        val resumedOrigin = RecordingPeer()
        val replacementWorker = RecordingPeer()
        restarted.register(node("origin", setOf("origin")), resumedOrigin)
        restarted.replayOriginLeases("origin", resumedOrigin)
        restarted.register(node("worker-2", setOf("tests")), replacementWorker)

        assertEquals(1, restarted.pendingLeaseCount())
        assertTrue(resumedOrigin.messages.any {
            it is ComputeRelayServerMessage.LeaseAccepted && it.leaseId == envelope.leaseId
        })
        assertTrue(resumedOrigin.messages.none {
            it is ComputeRelayServerMessage.LeaseClaimed && it.leaseId == envelope.leaseId
        })
        assertTrue(replacementWorker.messages.any {
            it is ComputeRelayServerMessage.SealedLeaseOffered && it.routing.leaseId == envelope.leaseId
        })
    }

    @Test
    fun completedLeaseReplaysAfterRelayProcessRestart() = runBlocking {
        val directory = Files.createTempDirectory("aive-relay-test")
        val store = EncryptedFileRelayStateStore(directory, "relay-secret")
        val first = RelayPool("pool", nowEpochMillis = { 60_000L }, stateStore = store)
        val origin = RecordingPeer()
        val worker = RecordingPeer()

        first.register(node("origin", setOf("origin")), origin)
        first.register(node("worker", setOf("tests")), worker)
        val envelope = envelope("restart-complete")
        first.publish("origin", envelope)
        first.claim("worker", envelope.leaseId)
        first.complete(
            "worker",
            envelope.leaseId,
            DistributedExecutionResult(
                status = TaskRunStatus.Completed,
                progressMessage = "Finished before restart",
            ),
        )

        val restarted = RelayPool("pool", nowEpochMillis = { 61_000L }, stateStore = store)
        val resumedOrigin = RecordingPeer()
        restarted.register(node("origin", setOf("origin")), resumedOrigin)
        restarted.replayOriginLeases("origin", resumedOrigin)

        assertEquals(0, restarted.pendingLeaseCount())
        val completed = resumedOrigin.messages
            .filterIsInstance<ComputeRelayServerMessage.SealedLeaseCompleted>()
            .single { it.leaseId == envelope.leaseId }
        assertEquals(TaskRunStatus.Completed, completed.status)
        assertEquals("Finished before restart", completed.sealed.ciphertext)
        assertEquals(ComputeRelayServerMessage.ReplayComplete, resumedOrigin.messages.last())
    }

    @Test
    fun aLeaseDroppedWhileItsOriginWasAwayIsMissingFromAReplayThatStillEnds() = runBlocking {
        var now = 28_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        pool.register(node("origin", setOf("origin")), origin)
        pool.publish("origin", envelope("dropped-offline"))
        pool.unregister("origin", origin)
        now += RelayPool.MAX_UNFINISHED_LEASE_AGE_MILLIS
        pool.sweepExpired()

        // The same for a relay restarted without saved state: a new, empty pool.
        listOf(pool, RelayPool("pool", nowEpochMillis = { now })).forEach { relay ->
            val resumed = RecordingPeer()
            relay.register(node("origin", setOf("origin")), resumed)
            relay.replayOriginLeases("origin", resumed)

            assertEquals(ComputeRelayServerMessage.ReplayComplete, resumed.messages.last())
            assertTrue(resumed.messages.none { it is ComputeRelayServerMessage.LeaseAccepted })
        }
    }

    @Test
    fun persistenceFailureRollsBackNewLeaseAcceptance() = runBlocking {
        val pool = RelayPool(
            poolId = "pool",
            nowEpochMillis = { 55_000L },
            stateStore = FailingRelayStateStore(),
        )
        val origin = RecordingPeer()
        pool.register(node("origin", setOf("origin")), origin)

        assertFailsWith<IllegalStateException> {
            pool.publish("origin", envelope("not-committed"))
        }

        assertEquals(0, pool.pendingLeaseCount())
        assertTrue(origin.messages.none {
            it is ComputeRelayServerMessage.LeaseAccepted && it.leaseId == "not-committed"
        })
    }

    @Test
    fun liveNodeIdCannotBeTakenOverAndStalePeerCannotUnregisterIt() = runBlocking {
        val pool = RelayPool("pool", nowEpochMillis = { 25_000L })
        val original = RecordingPeer()
        val impostor = RecordingPeer()
        val worker = RecordingPeer()

        pool.register(node("origin", setOf("origin")), original)
        pool.register(node("worker", setOf("tests")), worker)
        assertFailsWith<NodeIdInUseException> { pool.register(node("origin", setOf("origin")), impostor) }

        assertTrue(pool.isCurrentPeer("origin", original))
        assertFalse(pool.isCurrentPeer("origin", impostor))
        pool.unregister("origin", impostor)
        assertTrue(pool.isCurrentPeer("origin", original))
        assertTrue(worker.messages.none { it is ComputeRelayServerMessage.NodeLeft && it.nodeId == "origin" })

        // Once the original connection is gone, the node may reconnect.
        pool.unregister("origin", original)
        val reconnected = RecordingPeer()
        pool.register(node("origin", setOf("origin")), reconnected)
        val envelope = envelope()
        pool.publish("origin", envelope)
        assertTrue(reconnected.messages.any {
            it is ComputeRelayServerMessage.LeaseAccepted && it.leaseId == envelope.leaseId
        })
    }

    @Test
    fun leaseDurationAndCountAreCapped() = runBlocking {
        val pool = RelayPool("pool", nowEpochMillis = { 26_000L })
        pool.register(node("origin", setOf("origin")), RecordingPeer())

        assertFailsWith<IllegalArgumentException> {
            pool.publish("origin", envelope("too-long", leaseDurationMillis = RelayPool.MAX_LEASE_DURATION_MILLIS + 1))
        }
        repeat(RelayPool.MAX_UNFINISHED_LEASES_PER_ORIGIN) { pool.publish("origin", envelope("lease-$it")) }
        assertFailsWith<IllegalStateException> { pool.publish("origin", envelope("one-too-many")) }
        assertEquals(RelayPool.MAX_UNFINISHED_LEASES_PER_ORIGIN, pool.pendingLeaseCount())
    }

    @Test
    fun unfinishedLeaseIsDroppedAfterMaximumAge() = runBlocking {
        var now = 27_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        pool.register(node("origin", setOf("origin")), origin)
        val envelope = envelope("nobody-can-run-this")
        pool.publish("origin", envelope)

        now += RelayPool.MAX_UNFINISHED_LEASE_AGE_MILLIS - 1
        pool.sweepExpired()
        assertEquals(1, pool.pendingLeaseCount())

        now += 1
        pool.sweepExpired()
        assertEquals(0, pool.pendingLeaseCount())
        assertTrue(origin.messages.any {
            it is ComputeRelayServerMessage.LeaseCancelled && it.leaseId == envelope.leaseId
        })
        pool.unregister("origin", origin)
        assertTrue(pool.isEmpty())
    }

    @Test
    fun tokenComparisonRequiresTheExactBearerToken() {
        assertTrue(isAuthorized("Bearer secret-token", "secret-token"))
        assertFalse(isAuthorized("Bearer secret-tokeN", "secret-token"))
        assertFalse(isAuthorized("secret-token", "secret-token"))
        assertFalse(isAuthorized(null, "secret-token"))
    }

    @Test
    fun completingLeaseImmediatelyReoffersPendingWorkWhenCapacityFrees() = runBlocking {
        var now = 30_000L
        val pool = RelayPool("pool", nowEpochMillis = { now })
        val origin = RecordingPeer()
        val worker = RecordingPeer()

        pool.register(node("origin", setOf("origin")), origin)
        pool.register(
            node("worker", setOf("tests")).copy(maxParallelLeases = 1),
            worker,
        )

        val first = envelope("lease-1")
        val second = envelope("lease-2")
        pool.publish("origin", first)
        pool.claim("worker", first.leaseId)

        val offersBeforeSecond = worker.messages.count {
            it is ComputeRelayServerMessage.SealedLeaseOffered && it.routing.leaseId == second.leaseId
        }
        pool.publish("origin", second)
        assertEquals(
            offersBeforeSecond,
            worker.messages.count {
                it is ComputeRelayServerMessage.SealedLeaseOffered && it.routing.leaseId == second.leaseId
            },
        )

        now += 1_000
        pool.complete(
            "worker",
            first.leaseId,
            DistributedExecutionResult(status = TaskRunStatus.Completed),
        )

        assertTrue(worker.messages.any {
            it is ComputeRelayServerMessage.SealedLeaseOffered && it.routing.leaseId == second.leaseId
        })
    }

    private fun node(id: String, capabilities: Set<String>) = ComputeNodeDescriptor(
        nodeId = id,
        displayName = id,
        platform = ComputePlatform.Desktop,
        architecture = "x86_64",
        logicalProcessors = 8,
        memoryMiB = 16_384,
        capabilities = capabilities,
        supportedExecutorKinds = setOf("test-runner"),
        maxParallelLeases = 2,
    )

    private fun envelope(
        leaseId: String = "lease",
        leaseDurationMillis: Long = 30_000,
    ): DistributedTaskEnvelope {
        val projectId = ProjectId("project")
        val workflowId = WorkflowDefinitionId("workflow")
        val taskId = TaskDefinitionId("test")
        val taskRunId = TaskRunId("test-run")
        val executor = TaskExecutor.TestRunner("./gradlew test")
        val task = TaskDefinition(
            id = taskId,
            name = "Run tests",
            objective = "Run the test suite",
            roleId = null,
            executor = TaskExecutor.Distributed(
                delegate = executor,
                requirements = DistributedComputeRequirements(
                    requiredCapabilities = setOf("tests"),
                ),
            ),
        )
        val definition = WorkflowDefinition(
            id = workflowId,
            name = "Workflow",
            tasks = listOf(task),
        )
        val taskRun = TaskRun(
            id = taskRunId,
            taskDefinitionId = taskId,
            status = TaskRunStatus.Ready,
            assignedRoleId = null,
            executor = task.executor,
        )
        val run = WorkflowRun(
            id = WorkflowRunId("run"),
            projectId = projectId,
            workflowDefinitionId = workflowId,
            objective = "Test",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(taskId to taskRun),
            createdAtEpochMillis = 1,
            updatedAtEpochMillis = 1,
        )
        return DistributedTaskEnvelope(
            leaseId = leaseId,
            originNodeId = "origin",
            project = Project(
                id = projectId,
                name = "Project",
                createdAtEpochMillis = 1,
                updatedAtEpochMillis = 1,
            ),
            definition = definition,
            run = run,
            task = task,
            taskRun = taskRun,
            delegatedExecutor = executor,
            requirements = DistributedComputeRequirements(requiredCapabilities = setOf("tests")),
            submittedAtEpochMillis = 1,
            leaseDurationMillis = leaseDurationMillis,
        )
    }

    private class UnreadableRelayStateStore : RelayStateStore {
        var deleted = false
        override fun load(poolId: String): List<PersistedRelayLease> =
            throw javax.crypto.AEADBadTagException("sealed under another token")
        override fun save(poolId: String, leases: List<PersistedRelayLease>) = Unit
        override fun delete(poolId: String) {
            deleted = true
        }
    }

    private class FailingRelayStateStore : RelayStateStore {
        override fun load(poolId: String): List<PersistedRelayLease> = emptyList()
        override fun save(poolId: String, leases: List<PersistedRelayLease>) {
            throw IllegalStateException("simulated storage failure")
        }
        override fun delete(poolId: String) {
            throw IllegalStateException("simulated storage failure")
        }
    }

    private class RecordingPeer : RelayPeer {
        val messages = mutableListOf<ComputeRelayServerMessage>()
        override suspend fun send(message: ComputeRelayServerMessage) {
            messages += message
        }
    }
}
