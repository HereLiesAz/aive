package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.orchestration.DeterministicLocalOrchestrationUtilities
import com.hereliesaz.geministrator.orchestration.LocalOrchestrationUtilityFamily
import com.hereliesaz.geministrator.orchestration.ReviewedPlanStore
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.queen.DisputeModelSource
import com.hereliesaz.geministrator.queen.QueenModel
import com.hereliesaz.geministrator.queen.disputeVoices
import com.hereliesaz.geministrator.queen.orchestratorPin
import com.hereliesaz.geministrator.retrieval.AiveDocsChunkSource
import com.hereliesaz.geministrator.retrieval.ArtifactChunkSource
import com.hereliesaz.geministrator.retrieval.ContextChunkSource
import com.hereliesaz.geministrator.retrieval.RepositoryFilesNarrowedSource
import com.hereliesaz.geministrator.retrieval.SimilarityContextRetriever
import com.hereliesaz.geministrator.telemetry.WorkflowTraceExport
import com.hereliesaz.geministrator.workflow.DeadlineHistory
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.improvement.SettingsImprovementStore
import com.hereliesaz.geministrator.workflow.improvement.SettingsQueenScoreStore
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * The runtime [App] would make, for a host that runs hives while no screen is open: the same stores, so the keeper's spend caps, the queen's
 * ledger and the time allowances hold here too. Two differences, both because nobody is looking: no approval habit answers a gate, so every
 * gate waits, and there is no research step to ask leave for. It uses the app's own store of runs, so it must never live beside [App]'s runtime.
 */
suspend fun createUnattendedRuntime(
    providers: Collection<AgentProvider>,
    scope: CoroutineScope,
    executorIntegrations: TaskExecutorIntegrationRegistry,
    roleSurfaceRuntime: RoleSurfaceRuntimeRegistry,
    contextChunkSources: List<ContextChunkSource>,
    memoryLayer: MemoryLayerController,
    queenModelFor: (pinnedProviderId: String?) -> QueenModel?,
    orchestrationUtilities: LocalOrchestrationUtilityFamily = DeterministicLocalOrchestrationUtilities,
): ApplicationRuntime {
    val spendCapStore = SpendCapStore(Settings())
    val queenLevelStore = QueenLevelStore(Settings())
    // Publishes the keeper's budget-class numbers for the roles that name a class.
    BudgetClassStore(Settings())
    val runtime = ApplicationRuntime.create(
        providers = providers.filter { ProviderEnablement.isEnabled(it.id.value) },
        scope = scope,
        executorIntegrations = executorIntegrations,
        roleSurfaceRuntime = roleSurfaceRuntime,
        orchestrationUtilities = orchestrationUtilities,
        contextRetriever = SimilarityContextRetriever(
            listOf(ArtifactChunkSource, AiveDocsChunkSource()) + contextChunkSources.map { RepositoryFilesNarrowedSource(it) },
        ),
        spendCaps = { spendCapStore.caps },
        queenLevel = { queenLevelStore.level },
        queenLedger = SettingsImprovementStore(),
        queenScoreStore = SettingsQueenScoreStore(),
        deadlineHistory = DeadlineHistory(Settings()),
        traceExport = WorkflowTraceExport.durable,
        habitReplay = HabitReplayHost.planner,
        habitLearningOn = { MemoryRuntimeBridge.habitLearningOn() },
        nativeHabitObservers = true,
        runtimeDispatcher = Dispatchers.Default,
    )
    runtime.attachRoleLessonBank(memoryLayer)
    runtime.collectiveModelFor = queenModelFor
    val guestScorerStore = GuestScorerStore(Settings())
    runtime.guestScorerOn = { guestScorerStore.enabled }
    runtime.disputeModelSource = DisputeModelSource { roles ->
        // A queen that runs as code is no teacher (keeper ruling), here as in the app.
        val base = if (queenRunsOnModel(roles)) queenModelFor(orchestratorPin(roles)) else null
        base?.let { DisputeModels(queen = it, voices = disputeVoices(it, roles)) }
    }
    return runtime
}

/** The app's own store of the reviewed plan that waits for the keeper: a plan left there comes up when the app is next opened. */
fun appPlanStore(): ReviewedPlanStore = ReviewedPlanStore(Settings())
