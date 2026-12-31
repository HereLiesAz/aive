package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.CHECKPOINT_COMMIT_METADATA_KEY
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.leftOutBeyond
import com.hereliesaz.geministrator.domain.leftOutOf
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.InterruptibleGeneration
import com.hereliesaz.geministrator.providers.llm.TextGenerationResult
import com.hereliesaz.geministrator.providers.situation
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import com.hereliesaz.geministrator.workflow.approvedEnginePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible

/**
 * Desktop-only coding provider for linked Local Git projects.
 *
 * The model never receives shell access. It receives a bounded repository snapshot and returns a
 * unified diff. Aive checks every path Git would touch, validates the diff with `git apply --check`,
 * applies it inside an isolated Git worktree, and commits the result as this task's checkpoint, on the
 * workflow run's `aive/run-...` branch when that branch can fast-forward to it. Every Git command
 * runs with repository hooks and the fsmonitor disabled, so Aive itself never runs repository code;
 * Git still honours the user's own configured filters (for example LFS) when it checks files out.
 * Verification must use a genuinely sandboxed test-capable provider.
 */
internal class LocalWorkspaceAgentProvider(
    override val id: AgentProviderId,
    private val displayName: String,
    private val api: TextGenerationApi,
    /** Entire: checkpoints read as context, and each run recorded as one (docs/Entire.md). */
    private val entire: EntireRecorder? = null,
) : AgentProvider {
    override val configuredModelId: String? get() = api.modelId
    override val choosableModels: List<String> get() = api.choosableModels

    private enum class Phase { AwaitingApproval, Ready, Cancelled }
    private enum class TaskMode { Specification, Mutate }

    private data class Session(
        val request: AgentTaskRequest,
        val phase: MutableStateFlow<Phase>,
        var plan: WorkspacePlan? = null,
        var planUsage: TextGenerationResult? = null,
        var observationJob: Job? = null,
        /** Streams the run's generations; memory can interrupt one mid-thought (see [sendMessage]). */
        val generation: InterruptibleGeneration,
        /** The API held to the model chosen when the run began ([TextGenerationApi.pinned]): its plan and its work use the one. */
        val api: TextGenerationApi,
    )

    private data class WorkspacePlan(
        val text: String,
        val requestedFiles: List<String>,
    )

    private data class ProcessResult(
        val exitCode: Int,
        val output: String,
        val timedOut: Boolean = false,
        /** Diagnostics, kept apart only when the caller parses [output] as machine-readable data. */
        val errorOutput: String = "",
    )

    private data class WorkspaceOutcome(
        val artifacts: List<ProviderArtifact>,
        val generationUsage: TextGenerationResult? = null,
        val failureReason: String? = null,
        /** Files chosen for the task that were cut, or not shown at all because the snapshot was full. */
        val filesCut: Int = 0,
    )

    /** The run's branch moved from [previous] (null: it did not exist) to [head], to undo if the task fails. */
    private data class RunBranchMove(
        val ref: String,
        val previous: String?,
        val head: String,
    )

    private companion object {
        const val MAX_TREE_PATHS = 700
        const val MAX_SELECTED_FILES = 28
        const val MAX_FILE_CHARS = 32_000
        const val MAX_SNAPSHOT_CHARS = 180_000
        const val MAX_CONTEXT_ARTIFACT_CHARS = 30_000
        const val PROCESS_TIMEOUT_SECONDS = 120L

        /** Files whose content makes Git run commands (filters, drivers) or fetch other repositories. */
        val GIT_CONTROL_FILES = setOf(".gitattributes", ".gitmodules")
    }

    private val sessionsMutex = Mutex()
    private val sessions = mutableMapOf<ProviderRunId, Session>()

    override suspend fun capabilities(): AgentCapabilities = AgentCapabilities(
        supported = setOfNotNull(
            AgentCapability.RepositoryRead,
            AgentCapability.RepositoryWrite.takeUnless { WorkspaceAgentMode.readOnly.value },
            AgentCapability.PlanGeneration,
            AgentCapability.PlanApproval,
            AgentCapability.TestAuthoring,
        ),
    )

    /**
     * A step that can commit to the linked repository is held at the plan gate whatever the role asks for, as every other workspace agent
     * holds it (THREAT_MODEL invariant 4). A specification step writes text only, so its own policy decides.
     */
    override suspend fun requiresApprovedPlanFor(request: AgentTaskRequest): Boolean =
        request.repository != null && taskMode(request) == TaskMode.Mutate

    override suspend fun supportsRepository(repository: RepositoryRef?): Boolean =
        repository?.source == RepositorySource.Local && !repository.localPath.isNullOrBlank()

    /**
     * The engine-owned plan gate's draft: the same plan [observe] would show, generated before any run
     * so nothing starts until it is approved. After approval the run executes that plan text.
     */
    override suspend fun draftPlan(request: AgentTaskRequest): String {
        require(supportsRepository(request.repository)) {
            "$displayName workspace agent requires a linked Local Git repository"
        }
        if (taskMode(request) == TaskMode.Specification) {
            return "Design a pre-code verification contract for: ${request.objective.trim()}".take(8_000)
        }
        val root = repositoryRoot(request)
        val trackedFiles = trackedFiles(root)
        require(trackedFiles.isNotEmpty()) { "Local Git repository has no tracked files" }
        return generatePlan(api, request, root, trackedFiles).first.text.take(8_000)
    }

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        require(supportsRepository(request.repository)) {
            "$displayName workspace agent requires a linked Local Git repository"
        }
        val runId = ProviderRunId(
            "${id.value}/${request.taskRunId.value}/${UUID.randomUUID()}",
        )
        val pinned = api.pinned(request.model)
        val session = Session(
            request = request,
            phase = MutableStateFlow(if (request.requirePlanApproval) Phase.AwaitingApproval else Phase.Ready),
            generation = InterruptibleGeneration(pinned),
            api = pinned,
        )
        sessionsMutex.withLock {
            sessions[runId] = session
        }
        return AgentRunHandle(runId, request.contextArtifacts.leftOutBeyond(MAX_CONTEXT_ARTIFACT_CHARS))
    }

    override suspend fun reconnect(
        runId: ProviderRunId,
        request: AgentTaskRequest,
        planGenerated: Boolean,
        planApproved: Boolean,
        planPreview: String?,
    ): ProviderActionResult {
        if (!supportsRepository(request.repository)) {
            return ProviderActionResult.Rejected(
                "$displayName workspace agent cannot resume without its linked Local Git repository",
            )
        }
        if (request.requirePlanApproval && planGenerated && planPreview.isNullOrBlank()) {
            return ProviderActionResult.Rejected(
                "$displayName cannot safely resume provider run ${runId.value}: the approved plan was not persisted",
            )
        }

        val restoredPlan = if (planGenerated && !planPreview.isNullOrBlank() && taskMode(request) != TaskMode.Specification) {
            val root = repositoryRoot(request)
            val tracked = trackedFiles(root)
            WorkspacePlan(
                text = planPreview,
                requestedFiles = parseRequestedFiles(planPreview, tracked),
            )
        } else {
            null
        }
        val pinned = api.pinned()
        sessionsMutex.withLock {
            sessions.putIfAbsent(
                runId,
                Session(
                    request = request,
                    phase = MutableStateFlow(
                        if (request.requirePlanApproval && !planApproved) Phase.AwaitingApproval else Phase.Ready,
                    ),
                    plan = restoredPlan,
                    generation = InterruptibleGeneration(pinned),
                    api = pinned,
                ),
            )
        }
        return ProviderActionResult.Accepted
    }

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = flow {
        val session = session(runId)
        val observationJob = currentCoroutineContext().job
        session.observationJob = observationJob
        try {
            if (taskMode(session.request) == TaskMode.Specification) {
                if (session.request.requirePlanApproval) {
                    if (session.phase.value == Phase.AwaitingApproval) {
                        emit(
                            AgentEvent.PlanGenerated(
                                runId,
                                "Design a pre-code verification contract for: ${session.request.objective.trim()}".take(8_000),
                            ),
                        )
                        val phase = session.phase.filter { it != Phase.AwaitingApproval }.first()
                        if (phase == Phase.Cancelled) {
                            emit(AgentEvent.Failed(runId, "$displayName workspace session cancelled"))
                            return@flow
                        }
                    }
                    emit(AgentEvent.PlanApproved(runId))
                }
                if (session.phase.value == Phase.Cancelled) {
                    emit(AgentEvent.Failed(runId, "$displayName workspace session cancelled"))
                    return@flow
                }
                emit(AgentEvent.Progress(runId, "Designing the pre-code verification contract"))
                val generated = session.generation.run(specificationPrompt(session.request)) { emit(AgentEvent.Thinking(runId, it)) }
                val artifactKinds = session.request.requiredArtifacts.ifEmpty {
                    setOf(
                        ArtifactKind.AcceptanceTestPlan,
                        ArtifactKind.BehavioralTest,
                        ArtifactKind.ContractTest,
                        ArtifactKind.FailureScenario,
                    )
                }
                artifactKinds.forEach { kind ->
                    emit(
                        AgentEvent.ArtifactProduced(
                            runId,
                            ProviderArtifact(
                                kind = kind,
                                label = kind.name.replace(Regex("([a-z])([A-Z])"), "\$1 \$2"),
                                textContent = generated.text.trim(),
                                mediaType = "text/markdown",
                                metadata = mapOf(
                                    "provider" to id.value,
                                    "mode" to "pre-code-specification",
                                ),
                            ),
                        ),
                    )
                }
                if (generated.inputTokens != null || generated.outputTokens != null) {
                    emit(
                        AgentEvent.UsageReported(
                            runId,
                            inputTokens = generated.inputTokens,
                            outputTokens = generated.outputTokens,
                            model = session.api.modelId,
                        ),
                    )
                }
                emit(AgentEvent.Completed(runId))
                return@flow
            }

            val root = repositoryRoot(session.request)
            requireCleanWorkingTree(root)
            val baseCommit = resolveBaseCommit(session.request, root)
            val trackedFiles = trackedFiles(root)
            require(trackedFiles.isNotEmpty()) { "Local Git repository has no tracked files" }

            var plan = session.plan
            val enginePlan = session.request.approvedEnginePlan()
            if (plan == null && enginePlan != null) {
                // The plan a person approved at the engine's gate is the plan this run executes.
                plan = WorkspacePlan(text = enginePlan, requestedFiles = parseRequestedFiles(enginePlan, trackedFiles))
                session.plan = plan
            }
            if (plan == null) {
                val generated = generatePlan(session.api, session.request, root, trackedFiles)
                plan = generated.first
                session.plan = plan
                session.planUsage = generated.second
            }
            val approvedPlan = requireNotNull(plan)

            if (session.request.requirePlanApproval && session.phase.value == Phase.AwaitingApproval) {
                emit(AgentEvent.PlanGenerated(runId, approvedPlan.text.take(8_000)))
                val phase = session.phase.filter { it != Phase.AwaitingApproval }.first()
                if (phase == Phase.Cancelled) {
                    emit(AgentEvent.Failed(runId, "$displayName workspace session cancelled"))
                    return@flow
                }
                emit(AgentEvent.PlanApproved(runId))
            }

            if (session.phase.value == Phase.Cancelled) {
                emit(AgentEvent.Failed(runId, "$displayName workspace session cancelled"))
                return@flow
            }

            if (WorkspaceAgentMode.readOnly.value) {
                // Read-only: the repository was read and the plan made; nothing is written or committed.
                emit(AgentEvent.Progress(runId, "Read-only: the repository was read and no change was made"))
                emit(
                    AgentEvent.ArtifactProduced(
                        runId,
                        ProviderArtifact(
                            kind = ArtifactKind.TaskPlan,
                            label = "Plan (read-only, nothing changed)",
                            textContent = approvedPlan.text,
                            mediaType = "text/markdown",
                            metadata = mapOf("provider" to id.value, "mode" to "read-only"),
                        ),
                    ),
                )
                emit(
                    AgentEvent.Failed(
                        runId,
                        "$displayName workspace agent is read-only, so it made no change. " +
                            "Turn read-only off under Evolve › Local agents › Agent for a local folder to let it write.",
                    ),
                )
                return@flow
            }

            emit(AgentEvent.Progress(runId, "Preparing isolated Local Git workspace"))
            val outcome = executeInWorktree(
                request = session.request,
                root = root,
                baseCommit = baseCommit,
                trackedFiles = trackedFiles,
                plan = approvedPlan,
                generation = session.generation,
                onThinking = { emit(AgentEvent.Thinking(runId, it)) },
                planUsage = session.planUsage,
            )

            outcome.artifacts.forEach { artifact -> emit(AgentEvent.ArtifactProduced(runId, artifact)) }
            val inputTokens = listOfNotNull(
                session.planUsage?.inputTokens,
                outcome.generationUsage?.inputTokens,
            ).sumOrNull()
            val outputTokens = listOfNotNull(
                session.planUsage?.outputTokens,
                outcome.generationUsage?.outputTokens,
            ).sumOrNull()
            if (inputTokens != null || outputTokens != null || outcome.filesCut > 0) {
                emit(AgentEvent.UsageReported(runId, inputTokens = inputTokens, outputTokens = outputTokens, model = session.api.modelId, leftOut = leftOutOf(LeftOutKind.Files, outcome.filesCut)))
            }

            if (outcome.failureReason != null) {
                emit(AgentEvent.Failed(runId, outcome.failureReason))
            } else {
                emit(AgentEvent.Completed(runId))
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            emit(
                AgentEvent.Failed(
                    runId,
                    failure.message?.takeIf(String::isNotBlank)
                        ?: failure::class.simpleName.orEmpty().ifBlank { "Local workspace execution failed" },
                ),
            )
        } finally {
            if (session.observationJob === observationJob) {
                session.observationJob = null
            }
        }
    }

    /** Memory's `⟦memory⟧` messages interrupt a streaming generation; anything else is declined. */
    override suspend fun sendMessage(runId: ProviderRunId, message: String): ProviderActionResult {
        if (sessionOrNull(runId)?.generation?.offer(message) == true) return ProviderActionResult.Accepted
        return ProviderActionResult.Rejected(
            "$displayName local workspace sessions are one-shot governed tasks; start a new task for follow-up work.",
        )
    }

    override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult {
        val session = sessionOrNull(runId)
            ?: return ProviderActionResult.Rejected("Workspace session ${runId.value} is not available")
        if (session.phase.value == Phase.Cancelled) {
            return ProviderActionResult.Rejected("Workspace session ${runId.value} is cancelled")
        }
        session.phase.value = Phase.Ready
        return ProviderActionResult.Accepted
    }

    override suspend fun cancel(runId: ProviderRunId): ProviderActionResult {
        val session = sessionOrNull(runId) ?: return ProviderActionResult.Accepted
        session.phase.value = Phase.Cancelled
        session.observationJob?.cancel(CancellationException("$displayName workspace session cancelled"))
        return ProviderActionResult.Accepted
    }

    private fun taskMode(request: AgentTaskRequest): TaskMode {
        val specificationArtifacts = setOf(
            ArtifactKind.AcceptanceTestPlan,
            ArtifactKind.BehavioralTest,
            ArtifactKind.ContractTest,
            ArtifactKind.FailureScenario,
        )
        return if (
            request.requiredArtifacts.isNotEmpty() &&
            request.requiredArtifacts.all(specificationArtifacts::contains)
        ) {
            TaskMode.Specification
        } else {
            TaskMode.Mutate
        }
    }

    private fun specificationPrompt(request: AgentTaskRequest): String = buildString {
        appendLine("Design a pre-code verification contract. Do not inspect or infer implementation code.")
        appendLine("Task: ${request.objective.trim()}")
        appendLine("Role instructions: ${request.roleInstructions.trim()}")
        request.situation()?.let { appendLine(it) }
        if (request.acceptanceCriteria.isNotEmpty()) {
            appendLine("Acceptance criteria:")
            request.acceptanceCriteria.forEach { appendLine("- ${it.description.trim()}") }
        }
        val upstream = request.contextArtifacts
            .asSequence()
            .filter { it.kind != ArtifactKind.CodeChange && !it.textContent.isNullOrBlank() }
            .joinToString("\n\n") { "${it.kind}: ${it.label}\n${it.textContent}" }
            .take(MAX_CONTEXT_ARTIFACT_CHARS)
        if (upstream.isNotBlank()) {
            appendLine()
            appendLine("APPROVED UPSTREAM SPECIFICATION EVIDENCE")
            appendLine(upstream)
        }
        appendLine()
        appendLine(
            "Return concrete acceptance tests, behavioral tests, contract tests, invariants, edge cases, " +
                "and failure scenarios. Do not claim execution or implementation inspection.",
        )
    }

    private suspend fun executeInWorktree(
        request: AgentTaskRequest,
        root: File,
        baseCommit: String,
        trackedFiles: List<String>,
        plan: WorkspacePlan,
        generation: InterruptibleGeneration,
        onThinking: suspend (String) -> Unit,
        /** The planning request's usage, when this run planned for itself: recorded as its own call. */
        planUsage: TextGenerationResult? = null,
    ): WorkspaceOutcome {
        val branch = workspaceBranch(request)
        val runBranch = runBranch(request)
        val workspace = withContext(Dispatchers.IO) {
            Files.createTempDirectory("aive-${safeSegment(request.taskRunId.value)}-").toFile()
        }
        // Hooks run on `worktree add` (post-checkout) and `commit`; an empty hooks directory disables them.
        val hooksDir = withContext(Dispatchers.IO) {
            Files.createTempDirectory("aive-empty-hooks-").toFile()
        }
        val noHooks = arrayOf("-c", "core.hooksPath=${hooksDir.absolutePath}")
        // Set before `worktree add` starts: a cancellation mid-command can leave its branch behind.
        var worktreeStarted = false
        var delivered = false
        // Set just before the run's branch may move to this task's commit, so a task that then fails
        // (or is cancelled) moves it back; and whether the checkpoint was delivered on it.
        var runBranchMove: RunBranchMove? = null
        var deliveredOnRunBranch = false
        return try {
            worktreeStarted = true
            git(
                root,
                *noHooks,
                "worktree",
                "add",
                "-b",
                branch,
                workspace.absolutePath,
                baseCommit,
            ).requireSuccess("create isolated Git worktree")

            val selectedFiles = selectFiles(plan, trackedFiles, request)
            val (snapshot, filesCut) = buildSnapshot(workspace, selectedFiles)
            require(snapshot.isNotBlank()) { "No readable tracked source files were selected for the workspace task" }
            val recording = entire?.recordingCli()
            val sessionId = "aive-${safeSegment(request.taskRunId.value)}-${UUID.randomUUID().toString().take(8)}"
            if (recording != null) {
                runCatching {
                    entire?.sessions?.begin(sessionId, root.absolutePath, displayName)
                    entire?.sessions?.prompt(sessionId, request.objective.trim())
                    entire?.sessions?.response(sessionId, plan.text)
                    // Two requests, two usage records, so Entire's totals and call count match the app's.
                    planUsage?.let { entire?.sessions?.usage(sessionId, it.inputTokens, it.outputTokens) }
                }
            }
            val generated = generation.run(patchPrompt(request, plan, trackedFiles, snapshot), onThinking)
            val patch = extractUnifiedDiff(generated.text)
            require(patch.isNotBlank()) { "$displayName did not return a unified Git diff" }
            validatePatchPaths(workspace, patch)

            applyPatch(workspace, patch)
            val changed = git(workspace, "status", "--porcelain").requireSuccess("inspect workspace changes").output
            if (changed.isBlank()) {
                // The task left the repository as it found it: no commit, so no checkpoint and no branch.
                // Later tasks continue from the same commit.
                return WorkspaceOutcome(
                    artifacts = listOf(
                        ProviderArtifact(
                            kind = ArtifactKind.CommandOutput,
                            label = "No checkpoint: nothing changed",
                            textContent = "$displayName's patch left the repository unchanged, so no commit was made.",
                            mediaType = "text/plain",
                            metadata = mapOf(
                                "provider" to id.value,
                                "source" to RepositorySource.Local.name,
                                "baseCommitId" to baseCommit,
                                "headCommit" to baseCommit,
                            ),
                        ),
                    ),
                    generationUsage = generated,
                    filesCut = filesCut,
                )
            }

            val firstObjectiveLine = request.objective.trim().lineSequence().firstOrNull().orEmpty()
            val commitMessage = "Aive: ${firstObjectiveLine.take(68)}".trimEnd()

            git(workspace, "add", "--all").requireSuccess("stage workspace changes")
            val commit = git(
                workspace,
                *noHooks,
                "-c",
                "user.name=Aive",
                "-c",
                "user.email=aive@local.invalid",
                "commit",
                "-m",
                commitMessage,
                "-m",
                checkpointTrailers(request),
            ).requireSuccess("commit workspace changes")
            val checkpoint = recording?.let { cli ->
                recordCheckpoint(cli, root, workspace, baseCommit, sessionId, generated)
            }
            val headCommit = git(workspace, "rev-parse", "HEAD").requireSuccess("read workspace commit").output.trim()
            val committedPatch = git(workspace, "show", "--format=", "--binary", headCommit)
                .requireSuccess("capture committed patch")
                .output

            // Last fallible step: the checkpoint joins the run's branch, else stays on its own task branch.
            val deliveredBranch = runBranch?.takeIf { target ->
                advanceRunBranch(root, noHooks, target, baseCommit, headCommit) { runBranchMove = it }
            } ?: branch
            deliveredOnRunBranch = deliveredBranch != branch
            delivered = true

            val context = request.orchestrationContext
            val artifacts = buildList {
                add(
                    ProviderArtifact(
                        kind = ArtifactKind.CodeChange,
                        label = commitMessage,
                        textContent = committedPatch,
                        mediaType = "text/x-diff",
                        metadata = buildMap {
                            put("provider", id.value)
                            put("source", RepositorySource.Local.name)
                            put("branch", deliveredBranch)
                            put("baseCommitId", baseCommit)
                            put("headCommit", headCommit)
                            put(CHECKPOINT_COMMIT_METADATA_KEY, headCommit)
                            put("suggestedCommitMessage", commitMessage)
                            put("commitOutput", commit.output.take(2_000))
                            context.workflowRunId?.let { put("workflowRunId", it.value) }
                            context.taskName?.let { put("taskName", it) }
                        },
                    ),
                )
                checkpoint?.let { result ->
                    add(
                        ProviderArtifact(
                            kind = ArtifactKind.CommandOutput,
                            label = if (result.ok) "Entire checkpoint" else "Entire checkpoint not recorded",
                            textContent = result.message.take(4_000).ifBlank { "entire session attach exited ${result.exitCode}" },
                            mediaType = "text/plain",
                            metadata = mapOf(
                                "branch" to deliveredBranch,
                                "headCommit" to headCommit,
                                "entireSession" to sessionId,
                                "exitCode" to result.exitCode.toString(),
                            ),
                        ),
                    )
                }
                add(
                    ProviderArtifact(
                        kind = ArtifactKind.CommandOutput,
                        label = "Host execution withheld",
                        textContent =
                            "Changes were committed on $deliveredBranch. Repository code was not executed on the desktop host; " +
                                "verification requires a sandboxed test-capable provider.",
                        mediaType = "text/plain",
                        metadata = mapOf(
                            "branch" to deliveredBranch,
                            "baseCommitId" to baseCommit,
                            "headCommit" to headCommit,
                            "executionPolicy" to "no-host-repository-code",
                        ),
                    ),
                )
            }
            WorkspaceOutcome(
                artifacts = artifacts,
                generationUsage = generated,
                filesCut = filesCut,
            )
        } finally {
            // Cleanup must outlive cancellation: a cancelled coroutine cannot otherwise even start the
            // process that removes the worktree.
            withContext(NonCancellable) {
                if (worktreeStarted) {
                    // Best-effort cleanup only; each step runs even when an earlier one fails.
                    runCatching { git(root, "worktree", "remove", "--force", workspace.absolutePath) }
                    // A checkpoint nobody will hear about (failure or cancellation) leaves the run's branch
                    // where it was; compare-and-swap, so a branch that has moved on since is left alone.
                    if (!delivered) runBranchMove?.let { move ->
                        runCatching {
                            if (move.previous == null) {
                                git(root, *noHooks, "update-ref", "-d", move.ref, move.head)
                            } else {
                                git(root, *noHooks, "update-ref", move.ref, move.previous, move.head)
                            }
                        }
                    }
                    // A delivered task branch stays durable in the source repository; one nobody will hear
                    // about, or whose commit now lives on the run's branch, is removed with its worktree.
                    if (!delivered || deliveredOnRunBranch) runCatching { git(root, *noHooks, "branch", "-D", branch) }
                }
                withContext(Dispatchers.IO) {
                    runCatching { workspace.deleteRecursively() }
                    runCatching { hooksDir.deleteRecursively() }
                }
            }
        }
    }

    /**
     * Finishes the run's Entire transcript and attaches it to the commit just made, which gains an
     * `Entire-Checkpoint` trailer. Null when Entire isn't set up in [root].
     */
    private suspend fun recordCheckpoint(
        cli: EntireCli,
        root: File,
        workspace: File,
        baseCommit: String,
        sessionId: String,
        generated: TextGenerationResult,
    ): EntireCli.Result? {
        val recorder = entire ?: return null
        return try {
            val changes = git(workspace, "diff", "--name-status", "--no-renames", baseCommit, "HEAD").output
                .lineSequence()
                .mapNotNull { line -> line.split('\t').takeIf { it.size >= 2 }?.let { it[0].take(1) to it[1] } }
                .toList()
            recorder.sessions.response(sessionId, generated.text)
            recorder.sessions.files(
                sessionId,
                modified = changes.filter { it.first == "M" }.map { it.second },
                new = changes.filter { it.first == "A" }.map { it.second },
                deleted = changes.filter { it.first == "D" }.map { it.second },
            )
            recorder.sessions.usage(sessionId, generated.inputTokens, generated.outputTokens)
            recorder.attach(cli, root, workspace, sessionId)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            EntireCli.Result(-1, "", failure.message ?: "Entire checkpoint failed")
        }
    }

    private suspend fun generatePlan(
        api: TextGenerationApi,
        request: AgentTaskRequest,
        root: File,
        trackedFiles: List<String>,
    ): Pair<WorkspacePlan, TextGenerationResult> {
        val history = runCatching { entire?.checkpointContext(root) }.getOrNull()
        val result = api.generate(planPrompt(request, root, trackedFiles, history))
        val fullText = result.text.trim()
        val approvedText = fullText.take(8_000)
        return WorkspacePlan(
            text = approvedText,
            requestedFiles = parseRequestedFiles(approvedText, trackedFiles),
        ) to result
    }

    private fun planPrompt(
        request: AgentTaskRequest,
        root: File,
        trackedFiles: List<String>,
        checkpointHistory: String? = null,
    ): String = buildString {
        appendLine("You are planning a real code change in a Local Git repository. Do not invent files or claim changes yet.")
        appendLine("Repository root: ${root.name}")
        appendLine("Task: ${request.objective.trim()}")
        appendLine("Role instructions: ${request.roleInstructions.trim()}")
        request.situation()?.let { appendLine(it) }
        if (request.acceptanceCriteria.isNotEmpty()) {
            appendLine("Acceptance criteria:")
            request.acceptanceCriteria.forEach { appendLine("- ${it.description.trim()}") }
        }
        if (!checkpointHistory.isNullOrBlank()) {
            appendLine()
            appendLine("Recent Entire checkpoints on this branch (earlier agent sessions, newest first):")
            appendLine(checkpointHistory.take(MAX_CONTEXT_ARTIFACT_CHARS / 4))
        }
        appendLine()
        appendLine("Tracked files:")
        trackedFiles.take(MAX_TREE_PATHS).forEach { appendLine(it) }
        if (trackedFiles.size > MAX_TREE_PATHS) appendLine("... ${trackedFiles.size - MAX_TREE_PATHS} more tracked files")
        appendLine()
        appendLine("Return a concise implementation plan, then a line containing exactly FILES:, followed by up to $MAX_SELECTED_FILES tracked file paths to inspect, one per line. Do not use Markdown code fences.")
    }

    private fun patchPrompt(
        request: AgentTaskRequest,
        plan: WorkspacePlan,
        trackedFiles: List<String>,
        snapshot: String,
    ): String = buildString {
        appendLine("You are editing a real isolated Git worktree. Produce only a unified Git diff that can be applied with `git apply`.")
        appendLine("Do not wrap the diff in Markdown fences. Do not describe the change outside the diff.")
        appendLine("Use paths relative to the repository root and standard `diff --git a/... b/...` headers.")
        appendLine()
        appendLine("TASK")
        appendLine(request.objective.trim())
        appendLine()
        appendLine("ROLE INSTRUCTIONS")
        appendLine(request.roleInstructions.trim())
        request.situation()?.let {
            appendLine()
            appendLine("SITUATION")
            appendLine(it)
        }
        if (request.acceptanceCriteria.isNotEmpty()) {
            appendLine()
            appendLine("ACCEPTANCE CRITERIA")
            request.acceptanceCriteria.forEach { appendLine("- ${it.description.trim()}") }
        }
        appendLine()
        appendLine("APPROVED PLAN")
        appendLine(plan.text)
        val artifactContext = request.contextArtifacts
            .asSequence()
            .filter { !it.textContent.isNullOrBlank() }
            .joinToString("\n\n") { "${it.label}\n${it.textContent}" }
            .take(MAX_CONTEXT_ARTIFACT_CHARS)
        if (artifactContext.isNotBlank()) {
            appendLine()
            appendLine("UPSTREAM EVIDENCE")
            appendLine(artifactContext)
        }
        appendLine()
        appendLine("REPOSITORY TREE")
        trackedFiles.take(MAX_TREE_PATHS).forEach { appendLine(it) }
        appendLine()
        appendLine("SELECTED FILE CONTENT")
        append(snapshot)
    }

    private fun selectFiles(
        plan: WorkspacePlan,
        trackedFiles: List<String>,
        request: AgentTaskRequest,
    ): List<String> {
        val tracked = trackedFiles.toSet()
        val requested = plan.requestedFiles.filter { it in tracked }.distinct().take(MAX_SELECTED_FILES)
        if (requested.isNotEmpty()) return requested

        val tokens = (request.objective + " " + request.roleInstructions)
            .lowercase()
            .split(Regex("[^a-z0-9_.-]+"))
            .filter { it.length >= 3 }
            .toSet()
        val preferredNames = setOf(
            "README.md", "build.gradle.kts", "build.gradle", "settings.gradle.kts", "settings.gradle",
            "gradle.properties", "package.json", "pyproject.toml", "Cargo.toml", "pom.xml",
        )
        return trackedFiles
            .sortedByDescending { path ->
                val lower = path.lowercase()
                tokens.count(lower::contains) * 10 + if (path.substringAfterLast('/') in preferredNames) 4 else 0
            }
            .take(MAX_SELECTED_FILES)
    }

    private fun parseRequestedFiles(plan: String, trackedFiles: List<String>): List<String> {
        val tracked = trackedFiles.toSet()
        val lines = plan.lines()
        val marker = lines.indexOfFirst { it.trim().equals("FILES:", ignoreCase = true) }
        if (marker < 0) return emptyList()
        return lines.drop(marker + 1)
            .map { it.trim().removePrefix("-").trim().trim('`') }
            .filter { it.isNotBlank() && it in tracked }
            .distinct()
            .take(MAX_SELECTED_FILES)
    }

    /** The text of [paths] as far as it fits, and how many of them were cut or found no room. */
    private suspend fun buildSnapshot(root: File, paths: List<String>): Pair<String, Int> = withContext(Dispatchers.IO) {
        val canonicalRoot = root.canonicalFile
        var remaining = MAX_SNAPSHOT_CHARS
        var cut = 0
        val shown = buildString {
            for ((at, path) in paths.withIndex()) {
                if (remaining <= 0) {
                    cut += paths.size - at
                    break
                }
                val file = File(canonicalRoot, path).canonicalFile
                if (!file.path.startsWith(canonicalRoot.path + File.separator) || !file.isFile) continue
                val bytes = runCatching { Files.readAllBytes(file.toPath()) }.getOrNull() ?: continue
                if (bytes.any { it == 0.toByte() }) continue
                val text = runCatching { bytes.decodeToString() }.getOrNull() ?: continue
                val content = text.take(minOf(MAX_FILE_CHARS, remaining))
                if (content.length < text.length) cut++
                appendLine("===== FILE: $path =====")
                appendLine(content)
                appendLine("===== END FILE =====")
                remaining -= content.length
            }
        }
        shown to cut
    }

    private suspend fun trackedFiles(root: File): List<String> {
        val output = git(root, "ls-files", "-z").requireSuccess("list tracked files").output
        return output.split('\u0000').filter(String::isNotBlank)
    }

    private suspend fun resolveBaseCommit(request: AgentTaskRequest, root: File): String {
        val upstreamCommit = request.upstreamCommit
        if (upstreamCommit != null) {
            git(root, "cat-file", "-e", "$upstreamCommit^{commit}")
                .requireSuccess("resolve upstream dependency commit $upstreamCommit")
            return upstreamCommit
        }
        return git(root, "rev-parse", "HEAD")
            .requireSuccess("read repository HEAD")
            .output
            .trim()
    }

    private suspend fun requireCleanWorkingTree(root: File) {
        val status = git(root, "status", "--porcelain").requireSuccess("inspect Local Git working tree")
        require(status.output.isBlank()) {
            "Local Git working tree has uncommitted changes. Commit or stash them before starting repository-writing agent work."
        }
    }

    private fun repositoryRoot(request: AgentTaskRequest): File {
        val repository = requireNotNull(request.repository) { "Local workspace task has no linked repository" }
        require(repository.source == RepositorySource.Local) { "Local workspace provider only supports Local Git" }
        val path = requireNotNull(repository.localPath).trim()
        require(path.isNotEmpty()) { "Local Git path is missing" }
        val root = File(path)
        require(root.isDirectory) { "Local Git path is not accessible: $path" }
        return root
    }

    private suspend fun applyPatch(workspace: File, patch: String) {
        gitWithInput(workspace, patch, "apply", "--check", "--whitespace=nowarn", "-")
            .requireSuccess("validate generated patch")
        gitWithInput(workspace, patch, "apply", "--whitespace=nowarn", "-")
            .requireSuccess("apply generated patch")
    }

    private fun extractUnifiedDiff(raw: String): String {
        val lines = raw.trim().lines().toMutableList()
        if (lines.firstOrNull()?.trim()?.startsWith("```") == true) lines.removeAt(0)
        if (lines.lastOrNull()?.trim()?.startsWith("```") == true) lines.removeAt(lines.lastIndex)
        val text = lines.joinToString("\n").trim()
        val start = text.indexOf("diff --git ")
        val diff = if (start >= 0) text.substring(start) else ""
        return if (diff.isBlank()) "" else diff.trimEnd() + "\n"
    }

    /**
     * Checks every path the patch would touch, as Git itself parses it, so rename/copy headers,
     * quoted (octal-escaped) names and traditional `---`/`+++` patches cannot hide a path.
     * `git apply --numstat` names each file's post-image (or the deleted file); the same listing of
     * the reversed patch names each pre-image, so together they cover both sides of every rename
     * and copy. A patch Git cannot parse is rejected.
     */
    private suspend fun validatePatchPaths(workspace: File, patch: String) {
        val paths = listOf(
            arrayOf("apply", "--numstat", "-z", "-"),
            arrayOf("apply", "--numstat", "-z", "-R", "-"),
        ).flatMapTo(linkedSetOf()) { args ->
            // stderr apart: git's whitespace warnings must never be read as part of a path.
            val listing = runProcess(
                listOf("git", "-C", workspace.absolutePath, "-c", "core.fsmonitor=false") + args,
                stdin = patch,
                separateErrors = true,
            ).requireSuccess("parse generated patch")
            parseNumstatPaths(listing.output)
        }
        require(paths.isNotEmpty()) { "Generated diff names no files" }
        paths.forEach(::requireAllowedPatchPath)
    }

    private fun parseNumstatPaths(output: String): List<String> = output
        .split('\u0000')
        .filter(String::isNotEmpty)
        .map { record ->
            // `<added>\t<deleted>\t<path>`; the path is raw (unquoted) with -z and may itself hold tabs.
            val fields = record.split('\t', limit = 3)
            require(
                fields.size == 3 && fields[2].isNotEmpty() && fields[0].isNumstatCount() && fields[1].isNumstatCount(),
            ) { "Generated diff contains an unparseable file entry" }
            fields[2]
        }

    // A line count, or "-" for a binary file: anything else means the record is not what git wrote.
    private fun String.isNumstatCount(): Boolean = this == "-" || (isNotEmpty() && all(Char::isDigit))

    private fun requireAllowedPatchPath(path: String) {
        require(path.isNotBlank()) { "Generated diff contains an empty path" }
        val segments = path.split('/', '\\')
        require(
            !path.startsWith('/') && !path.startsWith('\\') &&
                segments.none { it == ".." || it.equals(".git", ignoreCase = true) },
        ) {
            "Generated diff attempts to write outside the repository: $path"
        }
        require(!com.hereliesaz.geministrator.workflow.RepositoryFileProposal.isAutomationPath(path.replace('\\', '/'))) {
            "Generated diff may not modify a CI or automation file: $path"
        }
        require(segments.last().lowercase() !in GIT_CONTROL_FILES) {
            "Generated diff may not modify Git execution-control file: $path"
        }
    }

    private fun workspaceBranch(request: AgentTaskRequest): String =
        "aive/${safeSegment(request.taskRunId.value).take(40)}-${UUID.randomUUID().toString().take(12)}"

    /** The workflow run's branch, which each of its tasks' checkpoints extends; null outside a run. */
    private fun runBranch(request: AgentTaskRequest): String? =
        request.orchestrationContext.workflowRunId?.value?.let { runId ->
            "aive/run-" + safeSegment(runId).take(48).trimEnd('-', '.', '_').removeSuffix(".lock").ifBlank { "run" }
        }

    /**
     * The commit message's body: which task made this checkpoint, in which run. Values are single
     * lines, so each stays one Git trailer.
     */
    private fun checkpointTrailers(request: AgentTaskRequest): String {
        fun line(value: String?): String? =
            value?.lineSequence()?.firstOrNull()?.trim()?.take(120)?.takeIf(String::isNotEmpty)
        val context = request.orchestrationContext
        val name = line(context.taskName)
        val definition = line(context.taskDefinitionId?.value)
        return buildList {
            when {
                name != null && definition != null && name != definition -> add("Aive-Task: $name ($definition)")
                name != null -> add("Aive-Task: $name")
                definition != null -> add("Aive-Task: $definition")
            }
            line(context.workflowRunId?.value)?.let { add("Aive-Run: $it") }
            line(request.taskRunId.value)?.let { add("Aive-Task-Run: $it") }
        }.joinToString("\n").ifEmpty { "Aive-Task-Run: unknown" }
    }

    /**
     * Moves the run's branch [runBranch] to [headCommit] when it does not exist yet or still points at
     * [baseCommit], the commit this task started from; [onMove] hears of the move before it is made so a
     * later failure can undo it. False, leaving the checkpoint on its own task branch, when the run's
     * branch has moved on (a parallel task got there first) or is checked out anywhere: a branch someone
     * has checked out never moves under them.
     */
    private suspend fun advanceRunBranch(
        root: File,
        noHooks: Array<String>,
        runBranch: String,
        baseCommit: String,
        headCommit: String,
        onMove: (RunBranchMove) -> Unit,
    ): Boolean {
        val ref = "refs/heads/$runBranch"
        val worktrees = git(root, "worktree", "list", "--porcelain").requireSuccess("list worktrees").output
        if (worktrees.lineSequence().any { it.trim() == "branch $ref" }) return false
        val base = git(root, "rev-parse", "--verify", "--quiet", "$baseCommit^{commit}")
            .requireSuccess("resolve base commit")
            .output
            .trim()
        val current = git(root, "rev-parse", "--verify", "--quiet", "$ref^{commit}")
        require(!current.timedOut) { "Unable to read $runBranch: command timed out" }
        val previous = when {
            current.exitCode != 0 -> null
            current.output.trim() == base -> base
            else -> return false
        }
        onMove(RunBranchMove(ref = ref, previous = previous, head = headCommit))
        // The expected old value makes this a compare-and-swap; empty means "must not exist yet".
        val moved = git(root, *noHooks, "update-ref", "-m", "Aive checkpoint", ref, headCommit, previous.orEmpty())
        return moved.exitCode == 0 && !moved.timedOut
    }

    private fun safeSegment(value: String): String = value
        .lowercase()
        .replace(Regex("[^a-z0-9._-]+"), "-")
        .replace(Regex("\\.{2,}"), ".")
        .trim('-', '.', '_')
        .ifBlank { "task" }

    private suspend fun git(root: File, vararg args: String): ProcessResult = gitWithInput(root, null, *args)

    /** Every Git command runs with the repository's fsmonitor command disabled; it is host code. */
    private suspend fun gitWithInput(root: File, stdin: String?, vararg args: String): ProcessResult =
        runProcess(listOf("git", "-C", root.absolutePath, "-c", "core.fsmonitor=false") + args, stdin = stdin)

    private suspend fun runProcess(
        command: List<String>,
        directory: File? = null,
        stdin: String? = null,
        timeoutMinutes: Long? = null,
        /** Keep stderr out of [ProcessResult.output], verbatim and untrimmed, for output that is parsed. */
        separateErrors: Boolean = false,
    ): ProcessResult = coroutineScope {
        // Held outside the start's suspension, so a cancellation as it resumes still stops the process.
        val started = AtomicReference<Process?>()
        val process = try {
            withContext(Dispatchers.IO) {
                ProcessBuilder(command)
                    .apply { if (directory != null) this.directory(directory) }
                    .apply { sanitizeGitEnvironment(this) }
                    .redirectErrorStream(!separateErrors)
                    .start()
                    .also(started::set)
            }
        } catch (failure: CancellationException) {
            started.get()?.let(::destroyProcessTree)
            throw failure
        }
        val errors = if (separateErrors) {
            async(Dispatchers.IO) { process.errorStream.bufferedReader().use { it.readText() } }
        } else {
            null
        }
        if (stdin != null) {
            withContext(Dispatchers.IO) {
                process.outputStream.bufferedWriter().use { writer -> writer.write(stdin) }
            }
        } else {
            runCatching { process.outputStream.close() }
        }
        val output = async(Dispatchers.IO) { process.inputStream.bufferedReader().use { it.readText() } }
        val timeoutSeconds = timeoutMinutes?.let(TimeUnit.MINUTES::toSeconds) ?: PROCESS_TIMEOUT_SECONDS
        val finished = try {
            runInterruptible(Dispatchers.IO) {
                process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            }
        } catch (failure: CancellationException) {
            destroyProcessTree(process)
            throw failure
        }
        if (!finished) {
            destroyProcessTree(process)
        }
        val stdout = output.await()
        ProcessResult(
            exitCode = if (finished) process.exitValue() else -1,
            output = if (separateErrors) stdout else stdout.trim(),
            timedOut = !finished,
            errorOutput = errors?.await()?.trim().orEmpty(),
        )
    }

    private fun destroyProcessTree(process: Process) {
        runCatching {
            process.toHandle().descendants().forEach { child ->
                runCatching { child.destroyForcibly() }
            }
        }
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(10, TimeUnit.SECONDS) }
    }

    private fun ProcessResult.requireSuccess(operation: String): ProcessResult {
        require(!timedOut) { "Unable to $operation: command timed out" }
        require(exitCode == 0) {
            "Unable to $operation: ${(errorOutput.ifBlank { output }).take(4_000).ifBlank { "exit code $exitCode" }}"
        }
        return this
    }

    private suspend fun session(runId: ProviderRunId): Session =
        sessionOrNull(runId) ?: error("$displayName workspace session ${runId.value} is not available")

    private suspend fun sessionOrNull(runId: ProviderRunId): Session? = sessionsMutex.withLock {
        sessions[runId]
    }

    private fun List<Long>.sumOrNull(): Long? = if (isEmpty()) null else sum()
}
