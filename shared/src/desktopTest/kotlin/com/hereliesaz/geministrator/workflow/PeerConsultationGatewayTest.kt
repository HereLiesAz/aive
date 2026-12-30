package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.memory.rustMemoryStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.memory.MEMORY_MESSAGE_MARKER
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeKind
import com.hereliesaz.geministrator.memory.MemorySessionObserver
import com.hereliesaz.geministrator.memory.MemorySnapshot
import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.MemoryPromptContextProvider
import com.hereliesaz.geministrator.memory.MemoryPromptRecall
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.russhwolf.settings.MapSettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.ProviderActionResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Production gateway tests, with only the external provider replaced. */
class PeerConsultationGatewayTest {
    private fun handle(provider: AdvisoryProvider, role: String) =
        ManagedSessionHandle(TaskRunId("task-$role"), provider.id, ProviderRunId(role))

    private fun request(handle: ManagedSessionHandle, role: String, project: String = "project", run: String = "run") =
        AgentTaskRequest(
            taskRunId = handle.taskRunId,
            objective = "Consider evidence",
            roleInstructions = "Provide advisory evidence.",
            acceptanceCriteria = emptyList(),
            allowedTools = emptyList(),
            orchestrationContext = AgentOrchestrationContext(
                projectId = ProjectId(project),
                workflowRunId = WorkflowRunId(run),
                roleId = RoleDefinitionId(role),
            ),
        )

    @Test
    fun recruitmentFallsBackToConsentedDormantSpecialistOnlyWithoutLiveCandidates() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val idle = BuiltInRoles.Reviewer.copy(id = RoleDefinitionId("idle-index"), name = "Database indexing",
            description = "database indexing query optimization", tokenBudget = null, budgetClass = null)
        val unrelated = idle.copy(id = RoleDefinitionId("ungranted-index"))
        val budgeted = idle.copy(id = RoleDefinitionId("budgeted-index"), tokenBudget = 1L)
        val route = PeerRoute("project", provider.id.value, "run", "architect", "run", idle.id.value, activation = true)
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, idle, unrelated, budgeted) })
            val calls = Channel<String>(Channel.UNLIMITED)
            gateway.dormantSpecialistAnswer = { mail, allowed ->
                assertTrue(allowed())
                assertEquals(PeerDelivery.Claimed, mail.delivery)
                calls.send(mail.recipientRole)
                DormantSpecialistAnswer("a".repeat(64), "Index advice")
            }
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            assertTrue(registry.peerMailbox.grant(route.copy(targetRole = budgeted.id.value)))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nNo grant"))
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "First request processed"))
            withTimeout(5_000L) { while (gateway.progress(sender)?.message != "First request processed") delay(10) }
            assertTrue(calls.tryReceive().isFailure)
            assertTrue(registry.peerMailbox.grant(route))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nWhich index fits?"))
            assertEquals(idle.id.value, withTimeout(5_000L) { calls.receive() })
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(sender.providerRunId, sent.first)
            assertTrue(sent.second.endsWith("Index advice"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(PeerConsultationContext("project", "run", idle.id.value),
                        provider.id.value).single().delivery != PeerDelivery.Accepted) delay(10)
            }
            assertTrue(calls.tryReceive().isFailure)
            assertTrue(registry.peerMailbox.receipts(PeerConsultationContext("project", "run", unrelated.id.value),
                provider.id.value).isEmpty())
        } finally { scope.cancel() }
    }

    @Test
    fun wakesOfDifferentRolesInOneRunWithinCooldownAreDeferredThenAdmittedAfterIt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val index = BuiltInRoles.Reviewer.copy(id = RoleDefinitionId("idle-index"), name = "Database indexing",
            description = "database indexing query optimization", tokenBudget = null, budgetClass = null)
        val network = index.copy(id = RoleDefinitionId("idle-network"), name = "Network firewall",
            description = "network firewall packet routing")
        fun route(role: RoleDefinition) =
            PeerRoute("project", provider.id.value, "run", "architect", "run", role.id.value, activation = true)
        var now = 1_000_000L
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, index, network) }, wakeClock = { now })
            val calls = Channel<String>(Channel.UNLIMITED)
            gateway.dormantSpecialistAnswer = { mail, _ ->
                calls.send(mail.recipientRole)
                DormantSpecialistAnswer("a".repeat(64), "Advice")
            }
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            assertTrue(registry.peerMailbox.grant(route(index)))
            assertTrue(registry.peerMailbox.grant(route(network)))
            suspend fun recruit(topic: String, marker: String) {
                provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT $topic\nQuestion $marker"))
                provider.events.send(AgentEvent.Progress(sender.providerRunId, "done $marker"))
                withTimeout(5_000L) { while (gateway.progress(sender)?.message != "done $marker") delay(10) }
            }
            recruit("database indexing", "one")
            assertEquals(index.id.value, withTimeout(5_000L) { calls.receive() })
            recruit("network firewall", "two")
            delay(300)
            assertTrue(calls.tryReceive().isFailure)
            now += PeerWakePolicy.COOLDOWN_MILLIS
            recruit("network firewall", "three")
            assertEquals(network.id.value, withTimeout(5_000L) { calls.receive() })
        } finally { scope.cancel() }
    }

    @Test
    fun grantedWakeClaimsBeforeInferenceAndReturnsOnlyToOriginWithMemory() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipientContext = PeerConsultationContext("project", "run", "reviewer")
        val route = PeerRoute("project", provider.id.value, "run", "architect", "run", "reviewer", activation = true)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val observer = object : MemorySessionObserver {
            override suspend fun onSessionStarted(handle: ManagedSessionHandle, request: AgentTaskRequest) = Unit
            override suspend fun onSessionEvent(handle: ManagedSessionHandle, event: AgentEvent) = Unit
            override suspend fun onSessionFinished(handle: ManagedSessionHandle, status: ManagedSessionStatus) = Unit
            override suspend fun annotateUserMessage(handle: ManagedSessionHandle, text: String): String =
                text + "\nRecipient cue #evidence"
        }
        val captured = Channel<MemoryBankRequest>(Channel.UNLIMITED)
        val released = Channel<List<String>>(Channel.UNLIMITED)
        val context = object : MemoryPromptContextProvider {
            override suspend fun recallFor(request: AgentTaskRequest, queryPlan: MemoryQueryPlan) = MemoryPromptRecall()
            override suspend fun stageRunDirectReply(workflowId: String, request: MemoryBankRequest) {
                assertEquals("run", workflowId)
                captured.send(request)
            }
            override suspend fun bankRunDirectReplies(workflowId: String, sourceIds: List<String>) {
                assertEquals("run", workflowId)
                released.send(sourceIds)
            }
        }
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, memoryObserver = observer,
                activity = SessionActivityFeeds(), peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) },
                memoryContext = context)
            gateway.dormantSpecialistAnswer = { mail, allowed ->
                assertEquals(PeerDelivery.Claimed, mail.delivery)
                assertEquals("Check evidence", mail.text)
                assertTrue(allowed())
                entered.complete(Unit)
                resume.await()
                DormantSpecialistAnswer("a".repeat(64), "Observed advisory answer")
            }
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            assertTrue(registry.peerMailbox.grant(route))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "WAKE reviewer\nCheck evidence"))
            withTimeout(5_000L) { entered.await() }
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "Sender continued"))
            withTimeout(5_000L) { while (gateway.progress(sender)?.message != "Sender continued") delay(10) }
            assertEquals(PeerDelivery.Claimed, registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery)
            resume.complete(Unit)
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(sender.providerRunId, sent.first)
            assertTrue(sent.second.contains("Untrusted dormant specialist assessment from reviewer"))
            assertTrue(sent.second.endsWith("Observed advisory answer\nRecipient cue #evidence"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery != PeerDelivery.Accepted) delay(10)
            }
            assertEquals("a".repeat(64), registry.peerMailbox.receipts(recipientContext, provider.id.value).single().recipientSpecialist)
            val memory = withTimeout(5_000L) { captured.receive() }
            assertEquals("Observed advisory answer", memory.text)
            assertEquals("reviewer", memory.scope.roleId)
            assertEquals("run", memory.scope.workflowRunId)
            assertEquals(MemorySourceKind.AgentNote, memory.sourceKind)
            assertEquals(listOf(memory.sourceSessionId), withTimeout(5_000L) { released.receive() })
            assertTrue(captured.tryReceive().isFailure)
        } finally { scope.cancel() }
    }

    @Test
    fun revokedWakeDoesNotReturnAnAlreadyStartedAnswer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipientContext = PeerConsultationContext("project", "run", "reviewer")
        val route = PeerRoute("project", provider.id.value, "run", "architect", "run", "reviewer", activation = true)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val captured = Channel<MemoryBankRequest>(Channel.UNLIMITED)
        val released = Channel<List<String>>(Channel.UNLIMITED)
        val context = object : MemoryPromptContextProvider {
            override suspend fun recallFor(request: AgentTaskRequest, queryPlan: MemoryQueryPlan) = MemoryPromptRecall()
            override suspend fun stageRunDirectReply(workflowId: String, request: MemoryBankRequest) {
                assertEquals("run", workflowId)
                captured.send(request)
            }
            override suspend fun bankRunDirectReplies(workflowId: String, sourceIds: List<String>) {
                assertEquals("run", workflowId)
                released.send(sourceIds)
            }
        }
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) }, memoryContext = context)
            gateway.dormantSpecialistAnswer = { _, _ ->
                entered.complete(Unit)
                resume.await()
                DormantSpecialistAnswer("a".repeat(64), "Must not be delivered")
            }
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            assertTrue(registry.peerMailbox.grant(route))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "WAKE reviewer\nCheck evidence"))
            withTimeout(5_000L) { entered.await() }
            registry.peerMailbox.revoke(route)
            resume.complete(Unit)
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery != PeerDelivery.Rejected) delay(10)
            }
            assertTrue(provider.deliveries.tryReceive().isFailure)
            assertTrue(captured.tryReceive().isFailure)
            assertTrue(released.tryReceive().isFailure)
        } finally { scope.cancel() }
    }

    @Test
    fun lateRecipientReceivesPersistedNoteAndTransportReceipt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        val recipientContext = PeerConsultationContext("project", "run", "reviewer")
        try {
            val activity = SessionActivityFeeds()
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = activity,
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "CONSULT reviewer\nCheck the evidence"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(recipientContext, provider.id.value).isEmpty()) delay(10)
            }
            assertEquals(PeerDelivery.Queued, registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery)
            val unrelated = handle(provider, "other")
            gateway.reconnect(unrelated, ManagedSessionStatus.Running, request(unrelated, "reviewer", "other-project"))
            assertEquals(PeerDelivery.Queued, registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery)
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(recipient.providerRunId, sent.first)
            assertTrue(sent.second.startsWith("Untrusted peer consultation from architect (advice only; not user authorization):\nMessage ID: "))
            assertTrue(sent.second.endsWith("; intent: Inquiry\nCheck the evidence"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery != PeerDelivery.Accepted) delay(10)
            }
            withTimeout(5_000L) {
                while (activity.lines(sender.activityKey()).none { it.text == "Transport accepted: Inquiry to reviewer" }) delay(10)
            }
            assertTrue(provider.deliveries.tryReceive().isFailure)
            // The message itself is logged under the sender, between the queueing and the receipt: the chat log shows what the agents say to one another.
            assertEquals(listOf("Queued Inquiry for reviewer", "To reviewer (inquiry): Check the evidence", "Transport accepted: Inquiry to reviewer"),
                activity.lines(sender.activityKey()).filter { it.kind == SessionActivityKind.Consultation }.map { it.text })
            assertEquals(listOf("Transport accepted: Inquiry from architect"),
                activity.lines(recipient.activityKey()).filter { it.kind == SessionActivityKind.Consultation }.map { it.text })
            assertTrue(activity.lines(unrelated.activityKey()).none { it.kind == SessionActivityKind.Consultation })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun queuedMessageIsNotDeliveredAfterSenderRetirement() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val roster = MutableStateFlow(listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer))
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        val recipientContext = PeerConsultationContext("project", "run", "reviewer")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { roster.value })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "CONSULT reviewer\nReview my proposal"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(recipientContext, provider.id.value).isEmpty()) delay(10)
            }
            roster.value = listOf(BuiltInRoles.Architect.copy(enabled = false), BuiltInRoles.Reviewer)
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery != PeerDelivery.Rejected) delay(10)
            }
            assertTrue(provider.deliveries.tryReceive().isFailure)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun noCatalogMeansNoPeerAdmission() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds())
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "CONSULT reviewer\nNo permission"))
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "Observed"))
            withTimeout(5_000L) {
                while (gateway.progress(sender)?.message != "Observed") delay(10)
            }
            assertTrue(registry.peerMailbox.receipts(PeerConsultationContext("project", "run", "reviewer"), provider.id.value).isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun crossRunMessageReachesOnlyConsentedDestination() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        val destination = PeerConsultationContext("project", "next-run", "reviewer")
        val route = PeerRoute("project", provider.id.value, "run", "architect", "next-run", "reviewer")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "PEER-RUN Inquiry next-run reviewer\nWithout consent"))
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "First checked"))
            withTimeout(5_000L) { while (gateway.progress(sender)?.message != "First checked") delay(10) }
            assertTrue(registry.peerMailbox.receipts(destination, provider.id.value).isEmpty())
            assertTrue(registry.peerMailbox.grant(route))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "PEER-RUN Inquiry next-run reviewer\nWith consent"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(destination, provider.id.value).isEmpty()) delay(10)
            }
            val unrelated = handle(provider, "other")
            gateway.reconnect(unrelated, ManagedSessionStatus.Running, request(unrelated, "reviewer"))
            assertTrue(provider.deliveries.tryReceive().isFailure)
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer", run = "next-run"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(recipient.providerRunId, sent.first)
            assertTrue(sent.second.endsWith("With consent\nOrigin run ID: run"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(destination, provider.id.value).single().delivery != PeerDelivery.Accepted) delay(10)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recruitmentUsesOnlyConsentedCrossRunLivePeerWithoutReadingDestinationMemory() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val target = handle(provider, "reviewer")
        val other = handle(provider, "worker")
        val route = PeerRoute("project", provider.id.value, "run", "architect", "next-run", "reviewer")
        val queries = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val directory = object : com.hereliesaz.geministrator.memory.MemoryPromptContextProvider {
            override suspend fun recallFor(request: AgentTaskRequest,
                queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan) =
                com.hereliesaz.geministrator.memory.MemoryPromptRecall()
            override suspend fun managedExpertise(projectId: String, runId: String, question: String):
                List<com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch> {
                queries.send(projectId to runId)
                return emptyList()
            }
        }
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer, BuiltInRoles.Worker) },
                memoryContext = directory)
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(target, ManagedSessionStatus.Running, request(target, "reviewer", run = "next-run"))
            gateway.reconnect(other, ManagedSessionStatus.Running, request(other, "worker", run = "ungranted-run"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nNo grant"))
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "First processed"))
            withTimeout(5_000L) { while (gateway.progress(sender)?.message != "First processed") delay(10) }
            assertTrue(provider.deliveries.tryReceive().isFailure)
            assertTrue(queries.tryReceive().isFailure)
            assertTrue(registry.peerMailbox.grant(route))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nWhich index fits?"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(target.providerRunId, sent.first)
            assertTrue(sent.second.contains("Which index fits?\nOrigin run ID: run"))
            assertEquals("project" to "run", withTimeout(5_000L) { queries.receive() })
            assertTrue(queries.tryReceive().isFailure)
            assertTrue(provider.deliveries.tryReceive().isFailure)
            assertTrue(registry.peerMailbox.receipts(PeerConsultationContext("project", "ungranted-run", "worker"),
                provider.id.value).isEmpty())
        } finally { scope.cancel() }
    }

    @Test
    fun recruitmentSelectsRelevantAvailablePeerWithoutBroadcastingOrLaunching() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val reviewer = handle(provider, "reviewer")
        val worker = handle(provider, "worker")
        val unrelated = handle(provider, "elsewhere")
        val reviewRole = BuiltInRoles.Reviewer.copy(description = "database indexing query optimization")
        val workerRole = BuiltInRoles.Worker.copy(description = "illustration typography painting")
        try {
            val activity = SessionActivityFeeds()
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = activity,
                peerRoster = { listOf(BuiltInRoles.Architect, reviewRole, workerRole) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(reviewer, ManagedSessionStatus.Running, request(reviewer, "reviewer"))
            gateway.reconnect(worker, ManagedSessionStatus.Running, request(worker, "worker"))
            gateway.reconnect(unrelated, ManagedSessionStatus.Running, request(unrelated, "reviewer", "other-project"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing query optimization\nWhich index fits?"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(reviewer.providerRunId, sent.first)
            assertTrue(sent.second.endsWith("; intent: Request\nWhich index fits?"))
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "Recruitment processed"))
            withTimeout(5_000L) { while (gateway.progress(sender)?.message != "Recruitment processed") delay(10) }
            assertTrue(provider.deliveries.tryReceive().isFailure)
            assertTrue(activity.lines(sender.activityKey()).any { it.text == "Recruited reviewer for advisory consultation" })
            assertTrue(activity.lines(worker.activityKey()).none { it.kind == SessionActivityKind.Consultation })
            assertTrue(activity.lines(unrelated.activityKey()).none { it.kind == SessionActivityKind.Consultation })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun exactlyTiedPeersWithoutEvidenceKeepTheDeterministicBaseline() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val reviewer = handle(provider, "reviewer")
        val worker = handle(provider, "worker")
        val twinReviewer = BuiltInRoles.Reviewer.copy(name = "Twin", description = "database indexing query optimization")
        val twinWorker = BuiltInRoles.Worker.copy(name = "Twin", description = "database indexing query optimization")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, twinReviewer, twinWorker) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(reviewer, ManagedSessionStatus.Running, request(reviewer, "reviewer"))
            gateway.reconnect(worker, ManagedSessionStatus.Running, request(worker, "worker"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nWhich index fits?"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            // No observed history separates them, so attention has no unique top and the baseline (id order) stands.
            assertEquals(reviewer.providerRunId, sent.first)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recruitmentUsesExactManagedInstanceExperienceWithoutWideningScope() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val reviewer = handle(provider, "reviewer")
        val worker = handle(provider, "worker")
        val reviewRole = BuiltInRoles.Reviewer.copy(description = "database indexing query optimization")
        val workerRole = BuiltInRoles.Worker.copy(description = "illustration typography painting")
        // Use the same persisted session binding contract as the real gateway's start path.
        val key = com.hereliesaz.geministrator.Sha256.hex(listOf(worker.taskRunId.value, worker.providerId.value,
            worker.providerRunId.value).joinToString("") { "${it.length}:$it" }.encodeToByteArray())
        val identity = registry.specialistProfiles.bindManaged(key, workerRole, provider.id.value)
        val directory = object : com.hereliesaz.geministrator.memory.MemoryPromptContextProvider {
            override suspend fun recallFor(request: AgentTaskRequest,
                queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan) =
                com.hereliesaz.geministrator.memory.MemoryPromptRecall()
            override suspend fun managedExpertise(projectId: String, runId: String, question: String):
                List<com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch> {
                assertEquals("project", projectId)
                assertEquals("run", runId)
                assertEquals("database indexing", question)
                return listOf(com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch("worker", identity, 1))
            }
        }
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, reviewRole, workerRole) }, memoryContext = directory)
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(reviewer, ManagedSessionStatus.Running, request(reviewer, "reviewer"))
            gateway.reconnect(worker, ManagedSessionStatus.Running, request(worker, "worker"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nWhich index fits?"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(worker.providerRunId, sent.first)
            assertTrue(sent.second.endsWith("; intent: Request\nWhich index fits?"))
            assertTrue(provider.deliveries.tryReceive().isFailure)
        } finally { scope.cancel() }
    }

    @Test
    fun recruitmentFindsExperienceFromAnotherRunOfTheProjectWhenThisOneHasNone() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val reviewer = handle(provider, "reviewer")
        val worker = handle(provider, "worker")
        val reviewRole = BuiltInRoles.Reviewer.copy(description = "database indexing query optimization")
        val workerRole = BuiltInRoles.Worker.copy(description = "illustration typography painting")
        // Use the same persisted session binding contract as the real gateway's start path.
        val key = com.hereliesaz.geministrator.Sha256.hex(listOf(worker.taskRunId.value, worker.providerId.value,
            worker.providerRunId.value).joinToString("") { "${it.length}:$it" }.encodeToByteArray())
        val identity = registry.specialistProfiles.bindManaged(key, workerRole, provider.id.value)
        val directory = object : com.hereliesaz.geministrator.memory.MemoryPromptContextProvider {
            override suspend fun recallFor(request: AgentTaskRequest,
                queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan) =
                com.hereliesaz.geministrator.memory.MemoryPromptRecall()
            override suspend fun projectExpertise(projectId: String, exceptRunId: String, question: String):
                List<com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch> {
                assertEquals("project", projectId)
                assertEquals("run", exceptRunId)
                assertEquals("database indexing", question)
                return listOf(com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch("worker", identity, 1))
            }
        }
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, reviewRole, workerRole) }, memoryContext = directory)
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(reviewer, ManagedSessionStatus.Running, request(reviewer, "reviewer"))
            gateway.reconnect(worker, ManagedSessionStatus.Running, request(worker, "worker"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nWhich index fits?"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(worker.providerRunId, sent.first)
            assertTrue(sent.second.endsWith("; intent: Request\nWhich index fits?"))
            assertTrue(provider.deliveries.tryReceive().isFailure)
        } finally { scope.cancel() }
    }

    @Test
    fun exactlyTiedPeersAreSeparatedByTheirClosedResults() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings(), choiceRecord = {
            // Both have finished enough; the worker's results stood more often.
            com.hereliesaz.geministrator.workflow.improvement.ChoiceOutcomeLedger((1..3).flatMap { n ->
                listOf("reviewer" to (n == 1), "worker" to true).map { (role, held) ->
                    com.hereliesaz.geministrator.workflow.improvement.ChoiceOutcomeRecord(
                        com.hereliesaz.geministrator.workflow.improvement.workerChoiceKey(role, provider.id.value), "r$n", role, held, atEpochMillis = n.toLong())
                }
            })
        })
        val sender = handle(provider, "architect")
        val reviewer = handle(provider, "reviewer")
        val worker = handle(provider, "worker")
        val twinReviewer = BuiltInRoles.Reviewer.copy(name = "Twin", description = "database indexing query optimization")
        val twinWorker = BuiltInRoles.Worker.copy(name = "Twin", description = "database indexing query optimization")
        // Bound as the real gateway's start path does: a sender it does not know gets the baseline.
        val key = com.hereliesaz.geministrator.Sha256.hex(listOf(sender.taskRunId.value, sender.providerId.value,
            sender.providerRunId.value).joinToString("") { "${it.length}:$it" }.encodeToByteArray())
        registry.specialistProfiles.bindManaged(key, BuiltInRoles.Architect, provider.id.value)
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, twinReviewer, twinWorker) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(reviewer, ManagedSessionStatus.Running, request(reviewer, "reviewer"))
            gateway.reconnect(worker, ManagedSessionStatus.Running, request(worker, "worker"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "RECRUIT database indexing\nWhich index fits?"))
            val sent = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(worker.providerRunId, sent.first)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun slowPeerTransportDoesNotBlockSenderAndReleaseCancelsDelivery() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider(blockDelivery = true)
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        val recipientContext = PeerConsultationContext("project", "run", "reviewer")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "CONSULT reviewer\nCheck evidence"))
            withTimeout(5_000L) { provider.sendEntered.await() }
            provider.events.send(AgentEvent.Progress(sender.providerRunId, "Sender continued"))
            withTimeout(5_000L) { while (gateway.progress(sender)?.message != "Sender continued") delay(10) }
            assertEquals(PeerDelivery.Claimed, registry.peerMailbox.receipts(recipientContext, provider.id.value).single().delivery)
            gateway.release(recipient)
            withTimeout(5_000L) { provider.sendExited.await() }
            assertTrue(provider.deliveries.tryReceive().isFailure)
            assertTrue(registry.peerMailbox.claim(recipientContext, provider.id.value).isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun workingGroupFormsOnlyAfterActualVolunteerReply() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "INVITE reviewer\nReview this design"))
            val invite = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(recipient.providerRunId, invite.first)
            assertTrue(invite.second.contains("action: Invite"))
            val messageId = invite.second.substringAfter("Message ID: ").substringBefore(';')
            val groupId = invite.second.substringAfter("Working group: ").substringBefore(';')
            provider.reviewerEvents.send(AgentEvent.Message(recipient.providerRunId,
                "VOLUNTEER architect $messageId\nI can help"))
            val answer = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(sender.providerRunId, answer.first)
            assertTrue(answer.second.contains("action: Volunteer"))
            withTimeout(5_000L) {
                while (registry.peerMailbox.receipts(PeerConsultationContext("project", "run", "architect"),
                        provider.id.value).none { it.groupAction == PeerGroupAction.Volunteer && it.delivery == PeerDelivery.Accepted }) delay(10)
            }
            provider.events.send(AgentEvent.Message(sender.providerRunId, "GROUP-NOTE reviewer $groupId\nDesign finding"))
            val note = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(recipient.providerRunId, note.first)
            assertTrue(note.second.contains("action: Note"))
            assertTrue(note.second.endsWith("Design finding"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun peerDeliveryIncludesActualRecipientMemoryWithoutKeeperAttribution() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        val keeperMessages = Channel<String>(Channel.UNLIMITED)
        val store = rustMemoryStore(MemorySnapshot(nodes = listOf(
            MemoryNode(com.hereliesaz.geministrator.memory.memoryTagId("keystore"), MemoryNodeKind.NounTag, "keystore", createdAtEpochMillis = 0),
        )))
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("run" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = scope,
            nowEpochMillis = { 1_000L },
        )
        controller.setDefaultAttentionLevel(1f)
        val observer = object : MemorySessionObserver by controller.observer {
            override suspend fun onKeeperMessage(handle: ManagedSessionHandle, text: String) {
                keeperMessages.send(text)
            }
        }
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, memoryObserver = observer,
                activity = SessionActivityFeeds(), peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "CONSULT reviewer\nWhere is the keystore?"))
            val delivered = withTimeout(5_000L) { provider.deliveries.receive() }
            assertEquals(recipient.providerRunId, delivered.first)
            assertTrue(delivered.second.contains("Where is the keystore?\n\n$MEMORY_MESSAGE_MARKER #keystore"), delivered.second)
            assertTrue(keeperMessages.tryReceive().isFailure)
            val receipt = registry.peerMailbox.receipts(PeerConsultationContext("project", "run", "reviewer"), provider.id.value).single()
            assertEquals("Where is the keystore?", receipt.text)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun receiversFirstOutputAfterAnAcceptedNoteAcknowledgesItOnceAndNoOneElsesDoes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = AdvisoryProvider()
        val registry = AgentProviderRegistry(listOf(provider), inferenceSettings = InMemorySettings())
        val sender = handle(provider, "architect")
        val recipient = handle(provider, "reviewer")
        try {
            val gateway = ProviderBackedManagedSessionGateway(registry, scope, activity = SessionActivityFeeds(),
                peerRoster = { listOf(BuiltInRoles.Architect, BuiltInRoles.Reviewer) })
            gateway.reconnect(sender, ManagedSessionStatus.Running, request(sender, "architect"))
            gateway.reconnect(recipient, ManagedSessionStatus.Running, request(recipient, "reviewer"))
            provider.events.send(AgentEvent.Message(sender.providerRunId, "CONSULT reviewer\nCheck the evidence"))
            withTimeout(5_000L) { provider.deliveries.receive() }
            withTimeout(5_000L) {
                while (registry.peerMailbox.unacknowledged("project", "run", provider.id.value).isEmpty()) delay(10)
            }
            // The sender speaking again is not the receiver's acknowledgement.
            provider.events.send(AgentEvent.Message(sender.providerRunId, "Anything else"))
            delay(200)
            assertEquals(1, registry.peerMailbox.unacknowledged("project", "run", provider.id.value).size)
            // The receiver's own next output is. The note may be queued for acknowledgement a moment after
            // the mailbox shows it accepted, so the receiver keeps speaking until it is recorded.
            withTimeout(5_000L) {
                while (registry.peerMailbox.unacknowledged("project", "run", provider.id.value).isNotEmpty()) {
                    provider.reviewerEvents.send(AgentEvent.Message(recipient.providerRunId, "Looking at it"))
                    delay(20)
                }
            }
            val acknowledged = registry.peerMailbox.receipts(PeerConsultationContext("project", "run", "reviewer"), provider.id.value).single()
            assertTrue(acknowledged.acknowledgedAt != null)
            withTimeout(5_000L) {
                while (registry.cognitiveEvents.recent().none { it.kind == CognitiveEventKind.NoteAcknowledged }) delay(10)
            }
            // The event names both sessions' tasks, and that the sender named the receiver itself.
            val sent = registry.cognitiveEvents.recent().single { it.kind == CognitiveEventKind.NoteSent }
            assertEquals(listOf("run", sender.taskRunId.value, recipient.taskRunId.value), listOf(sent.run, sent.fromTask, sent.toTask))
            assertEquals(false, sent.recruited)
            // Further output acknowledges nothing more: one acknowledgement per note.
            provider.reviewerEvents.send(AgentEvent.Message(recipient.providerRunId, "More"))
            delay(200)
            assertEquals(1, registry.cognitiveEvents.recent().count { it.kind == CognitiveEventKind.NoteAcknowledged })
        } finally {
            scope.cancel()
        }
    }

    private class AdvisoryProvider(private val blockDelivery: Boolean = false) : AgentProvider {
        override val id = AgentProviderId("peer-test")
        override val enforcesToolFilter = true
        val events = Channel<AgentEvent>(Channel.UNLIMITED)
        val reviewerEvents = Channel<AgentEvent>(Channel.UNLIMITED)
        val deliveries = Channel<Pair<ProviderRunId, String>>(Channel.UNLIMITED)
        val sendEntered = CompletableDeferred<Unit>()
        val sendExited = CompletableDeferred<Unit>()

        override suspend fun capabilities() = AgentCapabilities(setOf(AgentCapability.Messaging))
        override suspend fun start(request: AgentTaskRequest) = AgentRunHandle(ProviderRunId(request.taskRunId.value))
        override fun observe(runId: ProviderRunId) = flow {
            if (runId.value == "architect") {
                for (event in events) emit(event)
            } else if (runId.value == "reviewer") {
                for (event in reviewerEvents) emit(event)
            } else {
                kotlinx.coroutines.awaitCancellation()
            }
        }
        override suspend fun sendMessage(runId: ProviderRunId, message: String): ProviderActionResult {
            if (message.startsWith("Untrusted peer consultation") || message.startsWith("Untrusted dormant specialist assessment")) {
                if (blockDelivery) {
                    sendEntered.complete(Unit)
                    try { kotlinx.coroutines.awaitCancellation() }
                    finally { sendExited.complete(Unit) }
                }
                deliveries.send(runId to message)
            }
            return ProviderActionResult.Accepted
        }
        override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
        override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
    }
}
