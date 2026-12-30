package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderConstraints
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.decideFailureEscalation
import com.hereliesaz.geministrator.launchOrchestratedWorkflow
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.workflow.AgentProviderRegistry
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowLaunchService
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.hereliesaz.geministrator.workflow.isHeldAtContextTaintGate
import com.hereliesaz.geministrator.workflow.isHeldAtEnginePlanGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Opt-in live acceptance test for the production runtime through the shared provider contract.
 *
 * Ordinary unit-test runs skip this test. Manual live verification opts in with
 * AIVE_LIVE_RUNTIME_VERIFICATION=1 and either AIVE_LIVE_PROVIDER, the first configured
 * OpenAI/Anthropic/Gemini/xAI credential, or a real local Ollama endpoint. Central acceptance
 * bootstraps Ollama automatically when no hosted-provider credential is configured.
 *
 * AIVE_LIVE_PROVIDER may also name any OpenAI-compatible hosted provider from
 * [HostedLlmProviders] (e.g. `groq`, `llm7`). Its credential comes from
 * AIVE_LIVE_HOSTED_CREDENTIAL; keyless providers (`llm7`, `kilo`, `ovhcloud`) need none.
 *
 * The test lives in the common test tree and runs on every target. Settings are read through
 * [liveEnv]: the process environment on desktop, instrumentation arguments on an Android device.
 * All waiting uses real time on
 * [Dispatchers.Default], never the virtual time of the test scheduler.
 */
class ProviderNeutralLiveRuntimeVerificationTest {
    @Test
    fun launchApproveExecuteEscalateRestartResumeAndComplete() = runTest(timeout = 30.minutes) {
        skipUnless(liveEnv(OPT_IN_ENV) == "1")
        withContext(Dispatchers.Default) { verifyLiveRuntime() }
    }

    /**
     * The app's own launch path: a project name and an objective go through the real planner (the
     * same provider as a text API), the planned DAG is materialized and persisted, and its first
     * provider task is dispatched to the real provider. Covers create project → define objective →
     * materialize workflow, which [launchApproveExecuteEscalateRestartResumeAndComplete] builds in code.
     */
    @Test
    fun launchFromObjectiveThroughTheLivePlanner() = runTest(timeout = 30.minutes) {
        skipUnless(liveEnv(OPT_IN_ENV) == "1")
        withContext(Dispatchers.Default) { verifyObjectiveLaunch() }
    }

    private suspend fun verifyObjectiveLaunch() {
        val providerConfig = liveProviderConfig()
        val persistence = SettingsWorkflowPersistence(MapSettings(), storageKey = "aive.live.objective.launch")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runtime = ApplicationRuntime.create(
            providers = listOf(liveProvider(providerConfig)),
            scope = scope,
            persistence = persistence,
        )
        val objective = "Write a one-paragraph summary of what a smoke test is. Do not access or modify a repository."
        try {
            runtime.launchOrchestratedWorkflow(
                projectName = "Live objective launch",
                objective = objective,
                orchestrationRuntime = TextGenerationOrchestrationAgentRuntime(plannerApi(providerConfig)),
            )
            val dispatched = awaitLive(runtime, "planned workflow dispatched to the provider") { live ->
                live.presentation.run.taskRuns.values.firstOrNull { it.status == TaskRunStatus.Failed }?.let { failed ->
                    error("Planned task ${failed.taskDefinitionId.value} failed: ${failed.progressMessage}")
                }
                live.presentation.run.taskRuns.values.any {
                    it.status == TaskRunStatus.AwaitingApproval || it.status == TaskRunStatus.Completed
                }
            }
            val presentation = dispatched.presentation
            assertEquals("Live objective launch", presentation.project.name)
            assertEquals(objective, presentation.run.objective)
            assertTrue(presentation.definition.tasks.isNotEmpty(), "The planner must produce at least one task")
            presentation.definition.tasks.forEach { println("[live] planned task ${it.id.value}: ${it.name}") }
            presentation.run.taskRuns.values
                .filter { it.status != TaskRunStatus.Completed }
                .forEach { assertEquals(null, it.progress, "No task may show a percentage its executor did not report") }
            assertEquals(presentation.project.id, persistence.projects.all().single().id, "The launched project is persisted")
        } finally {
            runtime.close()
            scope.cancel()
        }
    }

    /** The provider as a plain text API, the way the app hands a linked LLM to the planner. */
    private fun plannerApi(config: LiveProviderConfig): TextGenerationApi = when (config.providerId.value) {
        "ollama" -> OpenAiCompatibleChatApi(
            apiKeyProvider = LlmApiKeyProvider { config.apiKey },
            model = checkNotNull(config.model) { "Ollama model is not configured" },
            baseUrl = checkNotNull(config.baseUrl) { "Ollama base URL is not configured" },
        )
        else -> memoryTextApi(mapOf(config.providerId.value to config.apiKey), config.providerId.value, config.model)
            ?: error("No planner text API for ${config.providerId.value}")
    }

    private suspend fun verifyLiveRuntime() {
        val providerConfig = liveProviderConfig()

        val settings = MapSettings()
        val persistence = SettingsWorkflowPersistence(settings, storageKey = "aive.live.runtime.verification")
        val verifierIntegration = FailOnceVerificationIntegration()
        val executorIntegrations = TaskExecutorIntegrationRegistry(listOf(verifierIntegration))
        val firstProvider = liveProvider(providerConfig)
        val definition = verificationWorkflow(providerConfig.providerId)
        val project = Project(
            id = ProjectId("live-runtime-verification"),
            name = "Live runtime verification",
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        )

        WorkflowLaunchService(
            preparer = WorkflowDefinitionPreparer(
                providerRegistry = AgentProviderRegistry(listOf(firstProvider), inferenceSettings = InMemorySettings()),
                roles = BuiltInRoles.all,
            ),
            persistence = persistence,
            eventSink = RepositoryWorkflowEventSink(persistence.events),
            roles = BuiltInRoles.all,
        ).launch(
            project = project,
            definition = definition,
            workflowRunId = WorkflowRunId("live-runtime-verification-run"),
            objective = "Verify the real Aive runtime lifecycle through ${providerConfig.providerId.value}",
            nowEpochMillis = 1L,
            taskRunIdFactory = { TaskRunId("live-${it.value}") },
        )

        val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val firstRuntime = ApplicationRuntime.create(
            providers = listOf(firstProvider),
            scope = firstScope,
            persistence = persistence,
            executorIntegrations = executorIntegrations,
        )

        val providerTaskId = TaskDefinitionId("provider-live")
        val failOnceTaskId = TaskDefinitionId("fail-once")
        val verificationTaskId = TaskDefinitionId("verification")
        val reviewTaskId = TaskDefinitionId("review")
        val releaseTaskId = TaskDefinitionId("release-approval")

        val (heldPlan, exportedProject) = try {
            val awaitingApproval = awaitLive(firstRuntime, "initial provider plan approval", failFastTask = providerTaskId) { live ->
                live.presentation.run.taskRuns.getValue(providerTaskId).status == TaskRunStatus.AwaitingApproval
            }
            val taskRun = awaitingApproval.presentation.run.taskRuns.getValue(providerTaskId)
            assertEquals(WorkflowRunStatus.AwaitingHuman, awaitingApproval.presentation.run.status)
            assertEquals(null, taskRun.progress, "Provider plan/progress text must not fabricate a percentage")
            // Engine-owned plan gate: the provider drafted the plan, but no provider run exists before approval.
            assertTrue(taskRun.isHeldAtEnginePlanGate(), "The plan must be held by the engine, not a provider run")
            val plan = assertNotNull(taskRun.providerPlan)
            println("[live] provider ${providerConfig.providerId.value} plan: $plan")
            val projectExport = assertNotNull(firstRuntime.exportCurrentProjectFile())
            plan to projectExport.content
        } finally {
            firstRuntime.close()
            firstScope.cancel()
        }

        // The project file opens on a fresh store, where its unfinished run arrives stopped: a file never resumes work.
        val importedPersistence = SettingsWorkflowPersistence(MapSettings(), storageKey = "aive.live.runtime.imported")
        val importedProject = importedPersistence.importProjectFile(
            com.hereliesaz.geministrator.workflow.ExportedBundleSignature
                .open(exportedProject, com.hereliesaz.geministrator.workflow.BundleSigningKeyStore().keyBytes()).payload,
        )
        assertEquals(project.id, importedProject.id)
        assertEquals(
            WorkflowRunStatus.Cancelled,
            importedPersistence.runs.get(WorkflowRunId("live-runtime-verification-run"))?.status,
        )

        // A restart: a new runtime over what the first one stored, without relying on process memory.
        val resumedScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val resumedRuntime = ApplicationRuntime.create(
            providers = listOf(liveProvider(providerConfig)),
            scope = resumedScope,
            persistence = SettingsWorkflowPersistence(settings, storageKey = "aive.live.runtime.verification"),
            executorIntegrations = executorIntegrations,
        )

        try {
            val resumed = awaitLive(resumedRuntime, "resumed provider plan approval", failFastTask = providerTaskId) { live ->
                live.presentation.run.taskRuns.getValue(providerTaskId).status == TaskRunStatus.AwaitingApproval
            }
            val resumedTask = resumed.presentation.run.taskRuns.getValue(providerTaskId)
            assertEquals(heldPlan, resumedTask.providerPlan, "Restart must restore the held plan instead of drafting a new one")
            assertEquals(null, resumedTask.providerRunId, "No provider run may start before approval")

            resumedRuntime.approveTask(providerTaskId)

            val escalated = awaitLive(resumedRuntime, "failure escalation", failFastTask = providerTaskId) { live ->
                live.presentation.run.taskRuns.getValue(failOnceTaskId).status == TaskRunStatus.Escalated
            }
            assertEquals(TaskRunStatus.Completed, escalated.presentation.run.taskRuns.getValue(providerTaskId).status)
            escalated.presentation.run.taskRuns.getValue(providerTaskId).artifacts.forEach { artifact ->
                println("[live] provider artifact ${artifact.kind}: ${artifact.textContent?.take(400)}")
            }
            assertEquals(WorkflowRunStatus.AwaitingHuman, escalated.presentation.run.status)

            resumedRuntime.decideFailureEscalation(
                taskDefinitionId = failOnceTaskId,
                approved = true,
                note = "Live runtime verification: retry the deterministic failure",
            )

            // The verifier is an external service: what reads its output and can change something waits for a person
            // to let that content in (docs/THREAT_MODEL.md, "Context provenance"). Both steps here do.
            for ((taskId, label) in listOf(verificationTaskId to "verification", reviewTaskId to "review")) {
                awaitLive(resumedRuntime, "$label's external-input gate") { live ->
                    live.presentation.run.taskRuns.getValue(taskId).isHeldAtContextTaintGate()
                }
                resumedRuntime.approveTask(taskId)
            }

            val releaseGate = awaitLive(resumedRuntime, "release gate") { live ->
                live.presentation.run.taskRuns.getValue(releaseTaskId).status == TaskRunStatus.AwaitingApproval
            }
            assertEquals(TaskRunStatus.Completed, releaseGate.presentation.run.taskRuns.getValue(failOnceTaskId).status)
            val verificationRun = releaseGate.presentation.run.taskRuns.getValue(verificationTaskId)
            assertEquals(TaskRunStatus.Completed, verificationRun.status)
            assertTrue(verificationRun.artifacts.any { it.kind == ArtifactKind.Verification })
            val reviewRun = releaseGate.presentation.run.taskRuns.getValue(reviewTaskId)
            assertEquals(TaskRunStatus.Completed, reviewRun.status)
            assertTrue(reviewRun.artifacts.any { it.kind == ArtifactKind.Review })

            resumedRuntime.approveTask(releaseTaskId)

            val completed = awaitLive(resumedRuntime, "terminal completion") {
                it.presentation.run.status == WorkflowRunStatus.Completed
            }
            assertEquals(TaskRunStatus.Completed, completed.presentation.run.taskRuns.getValue(releaseTaskId).status)
        } finally {
            resumedRuntime.close()
            resumedScope.cancel()
        }

        // A terminal result must remain terminal after another runtime reconstruction.
        val terminalScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val terminalRuntime = ApplicationRuntime.create(
            providers = listOf(liveProvider(providerConfig)),
            scope = terminalScope,
            persistence = SettingsWorkflowPersistence(settings, storageKey = "aive.live.runtime.verification"),
            executorIntegrations = executorIntegrations,
        )
        try {
            val restored = awaitLive(terminalRuntime, "terminal state restoration") {
                it.presentation.run.status == WorkflowRunStatus.Completed
            }
            assertEquals(WorkflowRunStatus.Completed, restored.presentation.run.status)
        } finally {
            terminalRuntime.close()
            terminalScope.cancel()
        }
    }

    private data class LiveProviderConfig(
        val providerId: AgentProviderId,
        val apiKey: String,
        val baseUrl: String? = null,
        val model: String? = null,
    )

    private fun liveProviderConfig(): LiveProviderConfig {
        val requested = liveEnv("AIVE_LIVE_PROVIDER")?.trim()?.lowercase().orEmpty()
        if (requested == "ollama") return ollamaProviderConfig()
        HostedLlmProviders.entry(requested)?.let { spec ->
            return LiveProviderConfig(
                providerId = AgentProviderId(spec.id),
                apiKey = liveEnv("AIVE_LIVE_HOSTED_CREDENTIAL")?.trim()?.takeIf(String::isNotEmpty)
                    ?: com.hereliesaz.geministrator.ProviderCatalog.ANONYMOUS_CREDENTIAL,
                model = liveEnv("AIVE_LIVE_HOSTED_MODEL")?.trim()?.takeIf(String::isNotEmpty),
            )
        }

        val candidates = listOf(
            "openai" to "OPENAI_API_KEY",
            "anthropic" to "ANTHROPIC_API_KEY",
            "gemini" to "GEMINI_API_KEY",
            "xai" to "XAI_API_KEY",
        )
        val selected = if (requested.isNotEmpty()) {
            candidates.firstOrNull { it.first == requested }
                ?: error(
                    "AIVE_LIVE_PROVIDER must be one of: " +
                        (candidates.map { it.first } + "ollama" + HostedLlmProviders.entries.map { it.id }).joinToString(),
                )
        } else {
            candidates.firstOrNull { (_, envName) -> !liveEnv(envName).isNullOrBlank() }
                ?: return ollamaProviderConfig()
        }
        val apiKey = liveEnv(selected.second)?.trim().orEmpty()
        check(apiKey.isNotEmpty()) {
            "${selected.second} is required for AIVE_LIVE_PROVIDER=${selected.first}"
        }
        return LiveProviderConfig(
            providerId = AgentProviderId(selected.first),
            apiKey = apiKey,
        )
    }

    private fun ollamaProviderConfig(): LiveProviderConfig = LiveProviderConfig(
        providerId = AgentProviderId("ollama"),
        apiKey = "ollama",
        baseUrl = liveEnv("AIVE_LIVE_OLLAMA_BASE_URL")
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: "http://127.0.0.1:11434/v1",
        model = liveEnv("AIVE_LIVE_OLLAMA_MODEL")
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: "smollm2:135m-instruct-q2_K",
    )

    private fun liveProvider(config: LiveProviderConfig): AgentProvider {
        val keyProvider = LlmApiKeyProvider { config.apiKey }
        return when (config.providerId.value) {
            "openai" -> OpenAiProvider(keyProvider)
            "anthropic" -> AnthropicProvider(keyProvider)
            "gemini" -> GeminiProvider(keyProvider)
            "xai" -> XaiProvider(keyProvider)
            "ollama" -> TextLlmProvider(
                id = config.providerId,
                displayName = "Ollama / SmolLM2",
                api = OpenAiCompatibleChatApi(
                    apiKeyProvider = keyProvider,
                    model = checkNotNull(config.model) { "Ollama model is not configured" },
                    baseUrl = checkNotNull(config.baseUrl) { "Ollama base URL is not configured" },
                ),
            )
            else -> HostedLlmProviders.entry(config.providerId.value)?.let { spec ->
                HostedLlmProviders.create(spec, config.apiKey, config.model ?: spec.defaultModel)
            } ?: error("Unsupported live provider ${config.providerId.value}")
        }
    }

    private fun verificationWorkflow(providerId: AgentProviderId): WorkflowDefinition {
        val providerTask = TaskDefinitionId("provider-live")
        val failOnce = TaskDefinitionId("fail-once")
        val verification = TaskDefinitionId("verification")
        val review = TaskDefinitionId("review")
        val release = TaskDefinitionId("release-approval")
        return WorkflowDefinition(
            id = WorkflowDefinitionId("live-runtime-verification-definition"),
            name = "Live runtime verification",
            testDesignPolicy = TestDesignPolicy.None,
            tasks = listOf(
                TaskDefinition(
                    id = providerTask,
                    name = "Live provider execution",
                    objective = "Create a short two-step plan for this runtime smoke test. After approval, complete the task. Do not access or modify a repository.",
                    roleId = BuiltInRoles.Orchestrator.id,
                    executor = TaskExecutor.RoleAgent(BuiltInRoles.Orchestrator.id),
                    approvalPolicy = ApprovalPolicy.HumanApproval,
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                    escalationPolicy = EscalationPolicy.FailWorkflow,
                    providerConstraints = ProviderConstraints.RequireProvider(providerId),
                ),
                TaskDefinition(
                    id = failOnce,
                    name = "Exercise failure escalation",
                    objective = "Fail once, require a human escalation decision, then succeed on retry.",
                    roleId = null,
                    executor = TaskExecutor.ExternalService("runtime-verifier", "fail-once"),
                    dependsOn = setOf(providerTask),
                    retryPolicy = RetryPolicy(maxAttempts = 1),
                    escalationPolicy = EscalationPolicy.RequireHumanDecision,
                ),
                TaskDefinition(
                    id = verification,
                    name = "Verify recovered execution",
                    objective = "Emit durable verification evidence after the approved retry.",
                    roleId = null,
                    executor = TaskExecutor.ExternalService("runtime-verifier", "verify"),
                    dependsOn = setOf(failOnce),
                    requiredArtifacts = setOf(ArtifactKind.Verification),
                ),
                TaskDefinition(
                    id = review,
                    name = "Review verified evidence",
                    objective = "Produce explicit review evidence before terminal approval.",
                    roleId = null,
                    executor = TaskExecutor.ExternalService("runtime-verifier", "review"),
                    dependsOn = setOf(verification),
                    requiredArtifacts = setOf(ArtifactKind.Review),
                ),
                TaskDefinition(
                    id = release,
                    name = "Terminal approval",
                    objective = "Approve the verified and reviewed terminal outcome.",
                    roleId = null,
                    executor = TaskExecutor.HumanApproval("Approve live runtime verification"),
                    dependsOn = setOf(review),
                ),
            ),
        )
    }

    private suspend fun awaitLive(
        runtime: ApplicationRuntime,
        label: String,
        timeoutMillis: Long = 300_000L,
        /** Stop waiting as soon as this task fails, reporting the provider's reason instead of timing out. */
        failFastTask: TaskDefinitionId? = null,
        predicate: (ApplicationRuntimeState.Live) -> Boolean,
    ): ApplicationRuntimeState.Live {
        val startedAt = TimeSource.Monotonic.markNow()
        val result = withTimeoutOrNull(timeoutMillis) {
            while (true) {
                when (val state = runtime.state.value) {
                    is ApplicationRuntimeState.Live -> {
                        if (predicate(state)) return@withTimeoutOrNull state
                        if (failFastTask != null && state.presentation.run.taskRuns[failFastTask]?.status == TaskRunStatus.Failed) {
                            val reason = runtime.loadRunTimeline()
                                .filterIsInstance<TaskFailed>()
                                .lastOrNull { it.taskDefinitionId == failFastTask }
                                ?.reason
                            error("$label failed because ${failFastTask.value} failed: ${reason ?: "no reason recorded"}")
                        }
                    }
                    is ApplicationRuntimeState.Disconnected ->
                        error("$label failed because runtime disconnected: ${state.message}")
                    is ApplicationRuntimeState.ResumeFailed ->
                        error("$label failed during resume: ${state.message}")
                    else -> Unit
                }
                delay(250L)
            }
            error("unreachable")
        }
        // Printed evidence for the acceptance record (visible in the test report's system-out).
        result?.let { println("[live] $label reached after ${startedAt.elapsedNow().inWholeMilliseconds} ms") }
        return result ?: error(
            "$label timed out after ${timeoutMillis}ms; last runtime state=${runtime.state.value}",
        )
    }

    private class FailOnceVerificationIntegration : TaskExecutorIntegration {
        private val dispatches = mutableMapOf<TaskDefinitionId, Int>()

        override fun supports(executor: TaskExecutor): Boolean =
            executor is TaskExecutor.ExternalService && executor.service == "runtime-verifier"

        override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
            val count = (dispatches[context.task.id] ?: 0) + 1
            dispatches[context.task.id] = count
            return when (context.task.id.value) {
                "fail-once" -> if (count == 1) {
                    TaskExecutorExecution(
                        status = TaskRunStatus.Failed,
                        progressMessage = "Intentional first-attempt failure for escalation verification",
                    )
                } else {
                    TaskExecutorExecution(
                        status = TaskRunStatus.Completed,
                        artifacts = listOf(
                            ArtifactRef(
                                id = ArtifactId("${context.taskRun.id.value}:recovered:${context.taskRun.attempt}"),
                                kind = ArtifactKind.CommandOutput,
                                taskRunId = context.taskRun.id,
                                label = "Recovered execution",
                                textContent = "Approved escalation retry completed.",
                                mediaType = "text/plain",
                                createdAtEpochMillis = context.nowEpochMillis,
                            ),
                        ),
                        progress = 1f,
                        progressMessage = "Recovered after approved escalation",
                    )
                }
                "verification" -> TaskExecutorExecution(
                    status = TaskRunStatus.Completed,
                    artifacts = listOf(
                        ArtifactRef(
                            id = ArtifactId("${context.taskRun.id.value}:verification:${context.taskRun.attempt}"),
                            kind = ArtifactKind.Verification,
                            taskRunId = context.taskRun.id,
                            label = "Live runtime verification",
                            textContent = "Provider approval, execution, escalation recovery, restart/resume, artifact collection, and terminal persistence all completed.",
                            mediaType = "text/plain",
                            createdAtEpochMillis = context.nowEpochMillis,
                        ),
                    ),
                    progress = 1f,
                    progressMessage = "Runtime lifecycle verified",
                )
                "review" -> TaskExecutorExecution(
                    status = TaskRunStatus.Completed,
                    artifacts = listOf(
                        ArtifactRef(
                            id = ArtifactId("${context.taskRun.id.value}:review:${context.taskRun.attempt}"),
                            kind = ArtifactKind.Review,
                            taskRunId = context.taskRun.id,
                            label = "Live runtime review",
                            textContent = "Reviewed the durable verification evidence and found the acceptance path complete.",
                            mediaType = "text/plain",
                            createdAtEpochMillis = context.nowEpochMillis,
                        ),
                    ),
                    progress = 1f,
                    progressMessage = "Verification evidence reviewed",
                )
                else -> error("Unexpected runtime-verifier task ${context.task.id.value}")
            }
        }

        override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution =
            TaskExecutorExecution(
                status = context.taskRun.status,
                externalRunId = context.taskRun.externalRunId,
                artifacts = context.taskRun.artifacts,
                progress = context.taskRun.progress,
                progressMessage = context.taskRun.progressMessage,
            )
    }

    private companion object {
        const val OPT_IN_ENV = "AIVE_LIVE_RUNTIME_VERIFICATION"
    }
}
