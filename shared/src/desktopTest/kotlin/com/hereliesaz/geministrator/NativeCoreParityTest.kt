package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.chat.CHAT_POST_SERVICE
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.StepEffect
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskContract
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TemplateRef
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.EventChain
import com.hereliesaz.geministrator.workflow.OPTIONAL_STEP_SKIPPED
import com.hereliesaz.geministrator.workflow.ROLE_BUDGET_SPENT
import com.hereliesaz.geministrator.workflow.SPEND_CAP_STOP
import com.hereliesaz.geministrator.workflow.TaskRunTransitions
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.hereliesaz.geministrator.workflow.isEffectfulStep
import com.hereliesaz.geministrator.workflow.cancelledRunView
import com.hereliesaz.geministrator.workflow.cancelledRunViewInKotlin
import com.hereliesaz.geministrator.workflow.deriveWorkflowStatus
import com.hereliesaz.geministrator.workflow.downstreamOf
import com.hereliesaz.geministrator.workflow.failureStep
import com.hereliesaz.geministrator.workflow.failureStepInKotlin
import com.hereliesaz.geministrator.workflow.downstreamOfInKotlin
import com.hereliesaz.geministrator.workflow.deriveWorkflowStatusInKotlin
import com.hereliesaz.geministrator.workflow.retryBackoffMillis
import com.hereliesaz.geministrator.workflow.retryBackoffMillisInKotlin
import com.hereliesaz.geministrator.workflow.nativeStatus
import com.hereliesaz.geministrator.workflow.settleDependencies
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.memory.MemoryLexicalAssociator
import com.hereliesaz.geministrator.memory.MemoryProgrammaticAssociator
import com.hereliesaz.geministrator.memory.RuleBasedMemoryLexicon
import com.hereliesaz.geministrator.memory.associateLexicallyNatively
import com.hereliesaz.geministrator.memory.associateProgrammaticallyNatively
import com.hereliesaz.geministrator.memory.lexicalAssociationCandidates
import com.hereliesaz.geministrator.memory.programmaticAssociationCandidates
import com.hereliesaz.geministrator.memory.webGraphNatively
import com.hereliesaz.geministrator.memory.webLayoutNatively
import com.hereliesaz.geministrator.memory.procedural.formSlottedSequencesNatively
import com.hereliesaz.geministrator.memory.GraphMemoryTool
import com.hereliesaz.geministrator.memory.LineageMemoryStore
import com.hereliesaz.geministrator.memory.MemoryEdge
import com.hereliesaz.geministrator.memory.MemoryEdgeId
import com.hereliesaz.geministrator.memory.MemoryEpisode
import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.MemoryNodeKind
import com.hereliesaz.geministrator.memory.MemoryQuery
import com.hereliesaz.geministrator.memory.MemoryQueueEntry
import com.hereliesaz.geministrator.memory.MemoryQueueId
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.MemoryRecallHit
import com.hereliesaz.geministrator.memory.MemoryTagQuery
import com.hereliesaz.geministrator.memory.MemoryVectorEmbedder
import com.hereliesaz.geministrator.memory.NativeBackedMemoryTool
import com.hereliesaz.geministrator.memory.NativeRecallOptions
import com.hereliesaz.geministrator.memory.readBankNatively
import com.hereliesaz.geministrator.memory.readBankSinceNatively
import com.hereliesaz.geministrator.memory.snapshotOfNativeRows
import com.hereliesaz.geministrator.memory.recallLineageNatively
import com.hereliesaz.geministrator.memory.MemoryRelationKind
import com.hereliesaz.geministrator.memory.MemoryResolution
import com.hereliesaz.geministrator.memory.MemorySnapshot
import com.hereliesaz.geministrator.memory.MemoryStoreMutation
import com.hereliesaz.geministrator.memory.MemoryTextEmbedder
import com.hereliesaz.geministrator.memory.SettingsMemoryStore
import com.hereliesaz.geministrator.memory.desktopMemoryBank
import com.hereliesaz.geministrator.memory.StoredVector
import com.hereliesaz.geministrator.memory.MemoryVectorStore
import com.hereliesaz.geministrator.memory.MemorySectionId
import com.hereliesaz.geministrator.memory.MemorySection
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitFormation
import com.hereliesaz.geministrator.memory.procedural.HabitOffers
import com.hereliesaz.geministrator.memory.procedural.HabitSequences
import com.hereliesaz.geministrator.memory.procedural.HabitSettings
import com.hereliesaz.geministrator.memory.procedural.NativeOfferText
import com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedureFlagSource
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceDeliberation
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceFlag
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSlot
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceVerification
import com.hereliesaz.geministrator.memory.procedural.describeHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.formHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.formSequencesNatively
import com.hereliesaz.geministrator.memory.procedural.habitOfferTextNatively
import com.hereliesaz.geministrator.memory.procedural.HabitCatalogue
import com.hereliesaz.geministrator.memory.procedural.HabitInvokeCommand
import com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner
import com.hereliesaz.geministrator.memory.procedural.HabitStepReplay
import com.hereliesaz.geministrator.memory.procedural.NativeLedgerOp
import com.hereliesaz.geministrator.memory.procedural.ProcedureSideEffect
import com.hereliesaz.geministrator.memory.procedural.ReplayContextItem
import com.hereliesaz.geministrator.memory.procedural.ReplayDecision
import com.hereliesaz.geministrator.memory.procedural.ReplayGeneralization
import com.hereliesaz.geministrator.memory.procedural.ReplayGeneralizer
import com.hereliesaz.geministrator.memory.procedural.ReplayInputs
import com.hereliesaz.geministrator.memory.procedural.ReplayPermissions
import com.hereliesaz.geministrator.memory.procedural.ReplayQuery
import com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun
import com.hereliesaz.geministrator.memory.procedural.applyReplayLedgerNatively
import com.hereliesaz.geministrator.memory.procedural.decideReplayNatively
import com.hereliesaz.geministrator.memory.procedural.eligibleHabitRefsNatively
import com.hereliesaz.geministrator.memory.procedural.habitRefsRecallNatively
import com.hereliesaz.geministrator.memory.procedural.generalizeReplayNatively
import com.hereliesaz.geministrator.memory.procedural.habitCatalogueNatively
import com.hereliesaz.geministrator.memory.procedural.habitInvokeRefsNatively
import com.hereliesaz.geministrator.memory.EventCues
import com.hereliesaz.geministrator.memory.procedural.ActionBody
import com.hereliesaz.geministrator.memory.procedural.HabitDecisions
import com.hereliesaz.geministrator.memory.procedural.SlottedActionBody
import com.hereliesaz.geministrator.memory.procedural.actionBodyOfNatively
import com.hereliesaz.geministrator.memory.procedural.actionBodyParseNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueMatchesNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueTextNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueWordsNatively
import com.hereliesaz.geministrator.memory.procedural.eventWordsNatively
import com.hereliesaz.geministrator.memory.procedural.foldActionsNatively
import com.hereliesaz.geministrator.memory.procedural.parseHabitDecisionsNatively
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedgerInKotlin
import com.hereliesaz.geministrator.memory.procedural.InMemoryProcedureStore
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition
import com.hereliesaz.geministrator.memory.procedural.ProcedureKind
import com.hereliesaz.geministrator.memory.procedural.ProcedureMutation
import com.hereliesaz.geministrator.memory.procedural.ProcedureParameter
import com.hereliesaz.geministrator.memory.procedural.ProcedureParameterType
import com.hereliesaz.geministrator.memory.procedural.ProcedureReference
import com.hereliesaz.geministrator.memory.procedural.ProcedureStep
import com.hereliesaz.geministrator.memory.procedural.ProcedureTrace
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink
import com.hereliesaz.geministrator.memory.procedural.nativeHabitObserver
import com.hereliesaz.geministrator.memory.procedural.openNativeProcedureStore
import com.hereliesaz.geministrator.workflow.HabitReplayObserver
import com.hereliesaz.geministrator.net.backoffMillis
import com.hereliesaz.geministrator.net.backoffMillisInKotlin
import com.hereliesaz.geministrator.net.parseRetryAfterMillis
import com.hereliesaz.geministrator.net.parseRetryAfterMillisInKotlin
import com.hereliesaz.geministrator.workflow.ProviderFailover
import com.hereliesaz.geministrator.memory.MemoryConsolidationPolicy
import com.hereliesaz.geministrator.memory.MemoryConsolidationStage
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import com.hereliesaz.geministrator.memory.MemoryMutationBatch
import com.hereliesaz.geministrator.memory.MemoryPairSummaries
import com.hereliesaz.geministrator.memory.MemoryRewrite
import com.hereliesaz.geministrator.memory.MemorySummarizerChain
import com.hereliesaz.geministrator.memory.MemoryVariantRegister
import com.hereliesaz.geministrator.memory.MemoryWorkItem
import com.hereliesaz.geministrator.memory.MemoryWorkPacket
import com.hereliesaz.geministrator.memory.NativeFoldKind
import com.hereliesaz.geministrator.memory.ProgrammaticMemoryClerks
import com.hereliesaz.geministrator.memory.SUMMARY_MILLIS
import com.hereliesaz.geministrator.memory.condensationClustersWhole
import com.hereliesaz.geministrator.memory.consolidateClerkNatively
import com.hereliesaz.geministrator.memory.consolidateCondensationClustersNatively
import com.hereliesaz.geministrator.memory.consolidateCondensationPlansNatively
import com.hereliesaz.geministrator.memory.consolidateContrastNatively
import com.hereliesaz.geministrator.memory.consolidateFitCondensationNatively
import com.hereliesaz.geministrator.memory.consolidatePairSummariesNatively
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.desktopSqlMemoryStore
import com.hereliesaz.geministrator.memory.pairSummaryTextsNatively
import com.hereliesaz.geministrator.memory.recallBankNatively
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The Rust Echo rule (`aive_core::hygiene::advance_echo`, reached through rust/crates/aive-ffi) must answer exactly as the
 * Kotlin rule it replaced on the JVM targets. [applyEchoStepsInKotlin] is that rule, unchanged, kept as the oracle. Each case
 * is run through both and the whole result maps are compared.
 */
class NativeCoreParityTest {
    private fun id(v: String) = RoleDefinitionId(v)
    private fun step(
        time: Long, a: String, b: String, role: String, delta: Int, kind: EchoStepKind, source: String? = null,
    ) = EchoStep(time, a, b, id(role), delta, kind, source?.let(::id))

    private fun same(balances: Map<RoleDefinitionId, Int>, steps: List<EchoStep>): Map<RoleDefinitionId, Int> {
        val kotlin = applyEchoStepsInKotlin(balances, steps)
        val rust = applyEchoSteps(balances, steps)
        assertEquals(kotlin, rust, "Rust and Kotlin disagree for balances=$balances steps=$steps")
        return rust
    }

    @Test
    fun theNativeCoreLoadsAndReportsTheExpectedAbi() {
        NativeCore.require()
        assertEquals(NativeCore.EXPECTED_ABI_VERSION, uniffi.aive_ffi.abiVersion())
    }

    @Test
    fun theNativeBiosphereLayoutMatchesTheKotlinOne() {
        // aive_core::mesh::substrate against substrateLayoutInKotlin: the same cells in the same order, within RUST-FLOAT-PARITY.md's tolerance.
        val bodies = listOf(SpatialPoint(0f, 0f, 0f), SpatialPoint(3f, 1f, -2f), SpatialPoint(-4f, .5f, 4f))
        fun near(a: Float, b: Float) = kotlin.math.abs(a - b) <= 2e-5f * maxOf(kotlin.math.abs(b), 1f)
        for (seed in listOf(0, 1, 7, 65_536, -1, 123_456_789)) for (exclusions in listOf(emptyList(), bodies)) {
            val kotlin = substrateLayoutInKotlin(exclusions, seed)
            val rust = substrateLayout(exclusions, seed)
            assertEquals(kotlin.size, rust.size, "cell count, seed $seed")
            for ((k, r) in kotlin.zip(rust)) {
                assertEquals(k.id, r.id)
                assertEquals(k.hue, r.hue)
                assertTrue(near(r.position.x, k.position.x) && near(r.position.y, k.position.y) && near(r.position.z, k.position.z) && near(r.size, k.size), "seed $seed cell ${k.id}: $r vs $k")
            }
        }
    }

    @Test
    fun theNativeDeepWaterAndBokehMatchTheKotlinOnes() {
        // aive_core::mesh::substrate against substrateDeepLayoutInKotlin and substrateBokehInKotlin: the same cells and discs in the same order, within RUST-FLOAT-PARITY.md's tolerance.
        val bodies = listOf(SpatialPoint(14f, 2f, 3f), SpatialPoint(-20f, 5f, 12f))
        fun near(a: Float, b: Float) = kotlin.math.abs(a - b) <= 2e-5f * maxOf(kotlin.math.abs(b), 1f)
        for (quality in SpatialQuality.entries) for (seed in listOf(0, 5, 65_536, -1, 123_456_789)) {
            for (exclusions in listOf(emptyList(), bodies)) {
                val kotlin = substrateDeepLayoutInKotlin(exclusions, seed, quality)
                val rust = substrateDeepLayout(exclusions, seed, quality)
                assertEquals(kotlin.size, rust.size, "deep cell count, seed $seed $quality")
                for ((k, r) in kotlin.zip(rust)) {
                    assertEquals(k.id, r.id)
                    assertEquals(k.hue, r.hue)
                    assertTrue(near(r.position.x, k.position.x) && near(r.position.y, k.position.y) && near(r.position.z, k.position.z) && near(r.size, k.size), "seed $seed cell ${k.id}: $r vs $k")
                }
            }
            val discs = substrateBokehInKotlin(quality, seed)
            val native = substrateBokeh(quality, seed)
            assertEquals(discs.size, native.size, "disc count, seed $seed $quality")
            for ((k, r) in discs.zip(native)) {
                assertEquals(k.hue, r.hue)
                assertTrue(near(r.position.x, k.position.x) && near(r.position.y, k.position.y) && near(r.position.z, k.position.z) && near(r.radius, k.radius) && near(r.glow, k.glow), "seed $seed disc: $r vs $k")
            }
        }
    }

    @Test
    fun theNativeTissueMatchesTheKotlinBuilder() {
        // aive_core::mesh::cords against SpatialMeshBuilder.cord, kind by kind and at each detail: the same vertex count, every float within RUST-FLOAT-PARITY.md's tolerance.
        val kinds = listOf("Neural", "Cord", "Dependency", "Transfer", "ConditionalFailure", "ConditionalAny", "Attacked", "Burrowed", "Unknown")
        val cords = kinds.mapIndexed { i, kind ->
            SpatialRenderCord(List(12) { k -> SpatialPoint(i * 3f + k * .3f, .2f * kotlin.math.sin(k * .7f + i), .1f * k) }, .04f + .005f * i, kind, 1f + i * .1f, startsAtTail = i % 2 == 0)
        }
        for (quality in listOf(SpatialQuality.Balanced, SpatialQuality.Lean)) for (crowded in listOf(false, true)) {
            val rust = SpatialMeshBuilder(quality, crowded).apply { tissueCords(cords) }.finish()
            val oracle = SpatialMeshBuilder(quality, crowded).apply { cords.forEach { cord(it) } }.finish()
            assertEquals(oracle.size, rust.size, "vertex floats, $quality crowded=$crowded")
            assertTrue(oracle.isNotEmpty())
            for (i in oracle.indices) assertTrue(kotlin.math.abs(rust[i] - oracle[i]) <= 2e-5f * maxOf(kotlin.math.abs(oracle[i]), 1f), "float $i: ${rust[i]} vs ${oracle[i]}")
        }
    }

    @Test
    fun noStepsLeavesBalancesAlone() {
        assertEquals(mapOf(id("a") to 7, id("b") to 0), same(mapOf(id("a") to 7, id("b") to 0), emptyList()))
        assertEquals(emptyMap(), same(emptyMap(), emptyList()))
    }

    @Test
    fun aSelfReadRaisesEchoAndAnUnseenRoleStartsAtZero() {
        // EchoEffectsTest / CreatureNeedsTest: own-role reads give +60 (0.6 of a point).
        val out = same(mapOf(id("engineer") to 1_000), listOf(step(2, "build", "plan", "engineer", 60, EchoStepKind.Read, "engineer")))
        assertEquals(1_060, out.getValue(id("engineer")))
        assertEquals(60, same(emptyMap(), listOf(step(2, "build", "plan", "qa", 60, EchoStepKind.Read, "qa"))).getValue(id("qa")))
    }

    @Test
    fun balancesClampAtBothEnds() {
        assertEquals(10_000, same(mapOf(id("r") to 9_990), listOf(step(1, "a", "b", "r", 60, EchoStepKind.Read))).getValue(id("r")))
        assertEquals(0, same(mapOf(id("r") to 100), listOf(step(1, "a", "b", "r", -360, EchoStepKind.Read))).getValue(id("r")))
    }

    @Test
    fun aFeveredCreatureIgnoresCriticismButNotAReadOrALaterSlip() {
        val fevered = mapOf(id("r") to 6_000)
        assertEquals(6_000, same(fevered, listOf(step(1, "a", "b", "r", -900, EchoStepKind.Criticism))).getValue(id("r")))
        assertEquals(5_100, same(mapOf(id("r") to 5_999), listOf(step(1, "a", "b", "r", -899, EchoStepKind.Criticism))).getValue(id("r")))
        assertEquals(4_000, same(fevered, listOf(step(1, "a", "b", "r", -2_000, EchoStepKind.Read))).getValue(id("r")))
        // Criticism that arrives after a read has taken it below fevered does count.
        val twice = same(fevered, listOf(
            step(1, "a", "b", "r", -100, EchoStepKind.Read), step(2, "a", "b", "r", -900, EchoStepKind.Criticism),
        ))
        assertEquals(5_000, twice.getValue(id("r")))
    }

    @Test
    fun aSepticProducerInfectsItsReaderOnlyOnAReadOfAnotherRole() {
        val start = mapOf(id("septic") to 8_500, id("reader") to 100, id("healthy") to 8_499, id("r2") to 100)
        val out = same(start, listOf(
            step(1, "t", "s", "reader", 40, EchoStepKind.Read, "septic"),
            step(2, "t", "s", "r2", 40, EchoStepKind.Read, "healthy"),
            step(3, "t", "s", "septic", 60, EchoStepKind.Read, "septic"),
            step(4, "t", "s", "reader", 40, EchoStepKind.Memory, "septic"),
        ))
        assertEquals(100 + 40 + 300 + 40, out.getValue(id("reader")))
        assertEquals(140, out.getValue(id("r2")))
        assertEquals(8_560, out.getValue(id("septic")))
    }

    @Test
    fun stepsApplyInTimeThenKeyThenKindOrderWhateverOrderTheyArriveIn() {
        val steps = listOf(
            step(5, "b", "x", "r", -4_000, EchoStepKind.Read),
            step(5, "a", "y", "r", -900, EchoStepKind.Criticism),
            step(5, "a", "x", "r", -300, EchoStepKind.Memory),
            step(5, "a", "x", "r", -200, EchoStepKind.Read),
            step(1, "z", "z", "r", 30, EchoStepKind.Read),
        )
        val start = mapOf(id("r") to 6_100)
        val forward = same(start, steps)
        assertEquals(forward, same(start, steps.reversed()))
        assertEquals(forward, same(start, steps.shuffled(Random(7))))
    }

    @Test
    fun idsOrderByUtf16LikeKotlinNotByCodePoint() {
        val wide = "\uFF5E"
        val emoji = "\uD83D\uDE00"
        val steps = listOf(
            step(1, wide, "b", "r", -2_000, EchoStepKind.Read),
            step(1, emoji, "b", "r", -900, EchoStepKind.Criticism),
        )
        // Kotlin orders the emoji (0xD83D...) before U+FF5E, so the criticism is ignored while fevered: 6500 - 2000.
        assertEquals(4_500, same(mapOf(id("r") to 6_500), steps).getValue(id("r")))
    }

    @Test
    fun negativeAndHugeTimesOrderAsSignedLongs() {
        val steps = listOf(
            step(Long.MAX_VALUE, "a", "b", "r", -2_000, EchoStepKind.Read),
            step(Long.MIN_VALUE, "a", "b", "r", -900, EchoStepKind.Criticism),
            step(0, "a", "b", "r", 10, EchoStepKind.Read),
        )
        same(mapOf(id("r") to 6_500), steps)
    }

    @Test
    fun randomRunsAgreeWithKotlin() {
        val roles = listOf("engineer", "qa", "antagonist", "ph\u00E9nix", "\uD83D\uDE00", "r5").map(::id)
        val ids = listOf("t1", "t2", "task-10", "\uFF5E", "\uD83D\uDE00", "", "memory")
        val deltas = listOf(60, 40, -360, -4 * (90 - 50), -15 * (90 - 10), 0, 300, -2_500, 2_500)
        val kinds = EchoStepKind.entries
        var cases = 0
        var totalSteps = 0
        for (seed in 1..1_500) {
            val rng = Random(seed)
            val start = roles.filter { rng.nextInt(3) > 0 }.associateWith { rng.nextInt(0, 10_001) }
            val steps = List(rng.nextInt(0, 41)) {
                step(
                    time = rng.nextLong(-3, 6), a = ids.random(rng), b = ids.random(rng), role = roles.random(rng).value,
                    delta = deltas.random(rng), kind = kinds.random(rng),
                    source = if (rng.nextBoolean()) roles.random(rng).value else null,
                )
            }
            same(start, steps)
            cases++
            totalSteps += steps.size
        }
        assertEquals(1_500, cases)
        assertTrue(totalSteps > 20_000, "the fuzz must exercise a lot of steps, got $totalSteps")
    }

    @Test
    fun theEchoHistoryTestsStillRunThroughTheNativeCall() {
        // EchoEffectsTest and CreatureNeedsTest call EchoHistory.advance, which now crosses into Rust; they pass in the same run.
        // Here: an advance over a settled-run-shaped batch matches the oracle.
        val steps = (1..60).map { n ->
            step(n.toLong(), "task-$n", "src", if (n % 2 == 0) "engineer" else "qa", if (n % 3 == 0) -15 * (90 - 40) else 60, EchoStepKind.entries[n % 3], "engineer")
        }
        same(mapOf(id("engineer") to 5_000, id("qa") to 100), steps)
    }

    @Test
    fun theFailureClassifierAgreesWithKotlinOnEveryBranchAndOnRandomMixes() {
        // classifyError crosses into aive_rules::classify_error (re-exported as aive_runtime::llm::errors). Fragments cover each branch
        // of the Kotlin rule (codes, words, the app's own sentences, digits glued to a code) and random joins of them test the branch order.
        val fragments = listOf(
            "", "   ", "HTTP 401 Unauthorized", "403 Forbidden", "402 Payment Required", "429 Too Many Requests", "400 Bad Request", "500", "502", "503", "504", "529",
            "4290", "x400y", "ab400cd1", "1402", "invalid api key", "invalid_api_key", "incorrect api key", "insufficient_quota", "quota_exceeded", "retry in 3600 seconds",
            "retry_after", "free token allowance", "resource_exhausted", "internal server error", "bad gateway", "service unavailable", "overloaded", "server error",
            "did not contain assistant text", "invalid_request", "missing required parameter", "insufficient balance", "insufficient credit", "credit balance",
            "out of credit", "requires credits", "add credits", "need credits", "billing", "billing_address", "authentication", "permission denied", "rate limit",
            "rate-limit", "ratelimit", "quota", "timeout", "timed out", "deadline exceeded", "did not finish in time", "timed out and was stopped",
            "Unable to resolve host \"api.openai.com\"", "unknownhost", "unknown host", "connection refused", "failed to connect", "network is unreachable",
            "no address associated", "offline", "ConnectException", "connection reset", "no route to host", "unreachable", "no agent provider satisfies",
            "only inside a linked repository", "runs against a linked", "cannot resume without its linked", "is not registered", "truncated at 4096 tokens",
            "takes at most 500 characters", "maximum context length", "context_length_exceeded", "prompt is too long", "input is too long", "İstanbul KEY", "ÀÉÎ",
            "\uD83D\uDE00 401 \uD83D\uDE00", "Project could not be loaded", "Task 14290 failed at step 4010",
        )
        for (fragment in fragments) {
            assertEquals(classifyErrorInKotlin(fragment), classifyError(fragment), "Rust and Kotlin disagree for \"$fragment\"")
        }
        assertEquals(classifyErrorInKotlin(null), classifyError(null))
        val seen = mutableSetOf<ErrorKind>()
        for (seed in 1..3000) {
            val rng = Random(seed)
            val text = (0 until rng.nextInt(1, 5)).joinToString(if (rng.nextBoolean()) " " else ": ") { fragments[rng.nextInt(fragments.size)] }
            val kotlin = classifyErrorInKotlin(text)
            assertEquals(kotlin, classifyError(text), "Rust and Kotlin disagree for seed $seed: \"$text\"")
            seen += kotlin
        }
        assertTrue(seen.size >= 10, "only ${seen.size} kinds seen: $seen")
    }

    @Test
    fun theFailoverRulesAgreeWithKotlinForEveryKind() {
        // ProviderFailover.shouldFailOver, isConclusive and the kind's own cooldown cross into aive_rules; every kind but NativeCore (decided in Kotlin).
        for (kind in ErrorKind.entries) {
            assertEquals(ProviderFailover.shouldFailOverInKotlin(kind), ProviderFailover.shouldFailOver(kind), "shouldFailOver $kind")
            assertEquals(ProviderFailover.isConclusiveInKotlin(kind), ProviderFailover.isConclusive(kind), "isConclusive $kind")
            assertEquals(ProviderFailover.cooldownMillisInKotlin(kind, null, 0.0), ProviderFailover.cooldownMillis(kind), "cooldown $kind")
        }
        assertEquals(false, ProviderFailover.shouldFailOver(ErrorKind.NativeCore))
        assertEquals(0L, ProviderFailover.cooldownMillis(ErrorKind.NativeCore, "retry in 90 seconds", 1.0))
    }

    @Test
    fun theCooldownAgreesWithKotlinOverFragmentsAndRandomMixes() {
        // The text the cooldown reads: Retry-After as the transport appends it, a retry_after field, a provider's own sentence, and the
        // shapes that must not match (a long gap, a missing unit, a glued word, an eighth digit, other scripts).
        val fragments = listOf(
            "", "   ", "429 Too Many Requests", "503 Service Unavailable", "retry-after 30s", "Retry-After: 120", "retry_after: 5", "retry after 7", "RETRY AFTER 9",
            "retryafter 11", "retry after \"\": 4", "retry after       5", "retry after ééé 5", "retry after İİİ 5", "retry after ٣", "retry after 12345678", "retry after 1234567",
            "retry in 3600 seconds", "retry in 3600 second", "retry in 12 secs", "retry in 12 sec", "retry in 5 s", "retry in 5s", "retry in 5 s5", "retry in 5 seconds5",
            "Please retry in 90 seconds.", "Retry In 90 Seconds", "retry in  5 s", "retry in 12345678 s", "retry in 5 minutes", "retry in 99999 seconds",
            "quota", "rate limit", "unable to resolve host", "timeout", "invalid api key",
        )
        val jitters = listOf(0.0, 0.25, 0.5, 1.0, -1.0, 2.0, Double.NaN)
        for (kind in ErrorKind.entries) for (fragment in fragments) for (jitter in jitters) {
            assertEquals(
                ProviderFailover.cooldownMillisInKotlin(kind, fragment, jitter), ProviderFailover.cooldownMillis(kind, fragment, jitter),
                "Rust and Kotlin disagree for $kind \"$fragment\" jitter $jitter",
            )
        }
        for (kind in ErrorKind.entries) assertEquals(ProviderFailover.cooldownMillisInKotlin(kind, null, 0.5), ProviderFailover.cooldownMillis(kind, null, 0.5))
        val seen = mutableSetOf<Long>()
        for (seed in 1..3000) {
            val rng = Random(seed)
            val kind = ErrorKind.entries[rng.nextInt(ErrorKind.entries.size)]
            val text = (0 until rng.nextInt(1, 4)).joinToString(if (rng.nextBoolean()) " " else ": ") { fragments[rng.nextInt(fragments.size)] }
            val jitter = rng.nextDouble()
            val kotlin = ProviderFailover.cooldownMillisInKotlin(kind, text, jitter)
            assertEquals(kotlin, ProviderFailover.cooldownMillis(kind, text, jitter), "Rust and Kotlin disagree for seed $seed: $kind \"$text\" jitter $jitter")
            seen += kotlin
        }
        assertTrue(seen.size >= 20, "only ${seen.size} distinct cooldowns seen")
        // The failover table end to end: the raw text, then the classified kind, as the registry reads it.
        for (fragment in fragments) {
            assertEquals(
                ProviderFailover.shouldFailOverInKotlin(classifyErrorInKotlin(fragment)), ProviderFailover.shouldFailOver(fragment),
                "shouldFailOver(raw) for \"$fragment\"",
            )
        }
    }

    @Test
    fun theRetryAfterHeaderAndTheBackoffAgreeWithKotlin() {
        val headers = listOf(
            null, "", " ", "0", "1", "30", " 30 ", "\t30\n", "+30", "-1", "-0", "299", "300", "301", "99999", "9223372036854775807", "9223372036854775808", "1.5", "1e3", "0x10",
            "1_0", "3 0", "Wed, 21 Oct 2026 07:28:00 GMT", "abc", "٣", "٣٠", "30\u001f", "\u001f30", "\u00a030", "３０",
        )
        for (header in headers) {
            assertEquals(parseRetryAfterMillisInKotlin(header), parseRetryAfterMillis(header), "parseRetryAfterMillis for ${header?.let { "\"$it\"" }}")
        }
        val hints = listOf<Long?>(null, -5L, 0L, 1L, 20_000L, 300_000L, 300_001L, 9_999_999L, Long.MAX_VALUE)
        val bases = listOf(0L, 1L, 250L, 1_000L, 5_000L, 1L shl 40, (1L shl 40) + 1, -1L)
        val caps = listOf(0L, 1L, 30_000L, 60_000L, 1_000_000L, Long.MAX_VALUE, -1L)
        for (failures in listOf(Int.MIN_VALUE, -3, 0, 1, 2, 3, 6, 21, 22, 40, Int.MAX_VALUE)) for (hint in hints) for (base in bases) for (cap in caps) {
            assertEquals(
                backoffMillisInKotlin(failures, hint, base, cap), backoffMillis(failures, hint, base, cap),
                "backoffMillis($failures, $hint, $base, $cap)",
            )
        }
        for (seed in 1..3000) {
            val rng = Random(seed)
            val failures = rng.nextInt(-2, 40)
            val hint = if (rng.nextBoolean()) null else rng.nextLong(-1_000L, 600_000L)
            val base = rng.nextLong(0L, 10_000L)
            val cap = rng.nextLong(0L, 3_600_000L)
            assertEquals(backoffMillisInKotlin(failures, hint, base, cap), backoffMillis(failures, hint, base, cap), "seed $seed")
        }
        assertEquals(backoffMillisInKotlin(3), backoffMillis(3))
    }

    @Test
    fun aMissingNativeCoreIsNamedForTheKeeper() {
        val message = NativeCoreUnavailable("the library 'aive_ffi' did not load (no such file)").message.orEmpty()
        assertEquals(ErrorKind.NativeCore, classifyError(message))
        assertFailsWith<NativeCoreUnavailable> { throw NativeCoreUnavailable("x") }
    }

    private fun spore(id: String, weight: Float, x: Float, y: Float = 0f, z: Float = 0f) =
        SpatialSpore(id, WebGroup.Phrase, "note", weight, SpatialPoint(x, y, z))

    private fun link(id: String, from: String, to: String, weight: Float) =
        SpatialAssociation(id, from, to, "near", weight, emptyList())

    private fun sameDrawn(
        spores: List<SpatialSpore>, links: List<SpatialAssociation>, focus: SpatialPoint?, maxSpores: Int, maxLinks: Int,
    ) {
        val kotlin = drawnMemoryInKotlin(spores, links, focus, maxSpores, maxLinks)
        val rust = drawnMemory(spores, links, focus, maxSpores, maxLinks)
        assertEquals(kotlin, rust, "Rust and Kotlin disagree for ${spores.size} spores, focus=$focus, budget=$maxSpores/$maxLinks")
    }

    @Test
    fun drawnMemoryChoosesLikeKotlinAtTheEdges() {
        val row = (0 until 10).map { spore("s$it", 1f + it, it.toFloat()) }
        val origin = SpatialPoint(0f, 0f, 0f)
        sameDrawn(emptyList(), emptyList(), origin, 5, 5)
        sameDrawn(row, emptyList(), null, 4, 10)
        sameDrawn(row, emptyList(), origin, 10, 10)
        sameDrawn(row, emptyList(), origin, 5, 10)
        sameDrawn(row, emptyList(), origin, 0, 0)
        // Equal weights and equal distances: only the id decides, UTF-16 order included.
        val tied = listOf("b", "a", "\uFF5E", "\uD83D\uDE00", "", "c").map { spore(it, 1f, 0f) }
        sameDrawn(tied, emptyList(), SpatialPoint(2f, 0f, 0f), 3, 10)
        sameDrawn(tied.reversed(), emptyList(), null, 3, 10)
        // Weights Kotlin orders unusually: negative zero below zero, NaN above everything.
        val odd = listOf(spore("z", 0f, 0f), spore("nz", -0f, 0f), spore("n", Float.NaN, 0f), spore("p", Float.POSITIVE_INFINITY, 0f))
        sameDrawn(odd, emptyList(), null, 4, 10)
        sameDrawn(odd, emptyList(), SpatialPoint(1f, 0f, 0f), 3, 10)
    }

    @Test
    fun drawnMemoryAgreesWithKotlinOnRandomMemories() {
        val glyphs = listOf("a", "b", "c", "\uFF5E", "\uD83D\uDE00", "x")
        var cases = 0
        for (seed in 1..400) {
            val rng = Random(seed)
            val n = rng.nextInt(0, 80)
            val spores = List(n) { i ->
                // Coarse weights and positions make ties common.
                spore(glyphs.random(rng) + i, rng.nextInt(0, 6) / 2f, rng.nextInt(-3, 4).toFloat(), rng.nextInt(-2, 3).toFloat(), rng.nextInt(-2, 3).toFloat())
            }
            val links = List(rng.nextInt(0, 120)) { k ->
                val from = if (n == 0) "none" else spores.random(rng).id
                val to = if (n == 0 || rng.nextInt(10) == 0) "gone" else spores.random(rng).id
                link(glyphs.random(rng) + k, from, to, rng.nextInt(0, 5) / 2f)
            }
            val focus = if (rng.nextBoolean()) null else SpatialPoint(rng.nextInt(-3, 4).toFloat(), 0f, 0f)
            sameDrawn(spores, links, focus, rng.nextInt(0, 40), rng.nextInt(0, 60))
            cases++
        }
        assertEquals(400, cases)
    }

    private fun definitionOf(tasks: List<TaskDefinition>) = WorkflowDefinition(WorkflowDefinitionId("wf"), "wf", tasks = tasks)

    @Test
    fun theGraphValidatorAgreesWithKotlinOnRandomDefinitions() {
        val ids = (0 until 10).map { TaskDefinitionId("t$it") }
        val operations = listOf("push", "status", "commit", "fetch")
        var cases = 0
        var withErrors = 0
        for (seed in 1..600) {
            val rng = Random(seed)
            val n = rng.nextInt(0, 12)
            val tasks = List(n) { i ->
                val repeated = rng.nextInt(25) == 0 && i > 0
                val id = if (repeated) ids[rng.nextInt(i)] else ids[i]
                val target = TaskDefinitionId("t${rng.nextInt(0, 13)}")
                val executor: TaskExecutor? = when (rng.nextInt(8)) {
                    0 -> TaskExecutor.HumanApproval()
                    1 -> TaskExecutor.RepositoryOperation(operations.random(rng))
                    2 -> TaskExecutor.ExternalService(CHAT_POST_SERVICE, "post")
                    3 -> TaskExecutor.TestRunner()
                    else -> null
                }
                TaskDefinition(
                    id = id,
                    name = "task $i",
                    objective = "do $i",
                    roleId = if (rng.nextInt(10) == 0) null else RoleDefinitionId("role"),
                    dependsOn = List(rng.nextInt(0, 4)) { ids[rng.nextInt(0, ids.size)] }.toSet(),
                    condition = when (rng.nextInt(10)) {
                        0, 1 -> TaskCondition.OnAnyOutcome(target)
                        2, 3 -> TaskCondition.OnFailure(target)
                        else -> TaskCondition.Always
                    },
                    approvalPolicy = if (rng.nextInt(4) == 0) ApprovalPolicy.HumanApproval else ApprovalPolicy.None,
                    executor = executor,
                    contract = if (rng.nextInt(3) != 0) null else TaskContract(
                        template = TemplateRef("t", 1),
                        inputs = (0 until rng.nextInt(0, 3)).associate { "p$it" to (if (rng.nextInt(3) == 0) "literal" else "@${ids.random(rng).value}.out") },
                        effects = if (rng.nextInt(2) == 0) setOf(StepEffect.WritesRepositoryBranch) else setOf(StepEffect.ReadsConnectedSource),
                    ),
                )
            }
            val definition = definitionOf(tasks)
            val kotlin = WorkflowGraphValidator.validateInKotlin(definition)
            val rust = WorkflowGraphValidator.validate(definition)
            assertEquals(kotlin, rust, "Rust and Kotlin disagree for seed $seed: $tasks")
            if (kotlin.isNotEmpty()) withErrors++
            cases++
        }
        assertEquals(600, cases)
        assertTrue(withErrors in 1 until cases, "the cases must include valid and invalid definitions ($withErrors of $cases)")
    }

    @Test
    fun aCycleAndItsMessageSurviveTheCrossing() {
        val a = TaskDefinition(TaskDefinitionId("a"), "a", "a", RoleDefinitionId("r"), dependsOn = setOf(TaskDefinitionId("b")))
        val b = TaskDefinition(TaskDefinitionId("b"), "b", "b", RoleDefinitionId("r"), dependsOn = setOf(TaskDefinitionId("a")))
        val errors = WorkflowGraphValidator.validate(definitionOf(listOf(a, b)))
        assertEquals(listOf(com.hereliesaz.geministrator.workflow.WorkflowValidationError.Cycle(setOf(TaskDefinitionId("a"), TaskDefinitionId("b")))), errors)
        assertEquals(WorkflowGraphValidator.validateInKotlin(definitionOf(listOf(a, b))), errors)
    }

    @Test
    fun theReadinessSettlingAgreesWithKotlinOnRandomRuns() {
        val codes = listOf(
            null, "CONTRACT_INPUT_MISSING", WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE, ROLE_BUDGET_SPENT, SPEND_CAP_STOP,
            WorkflowRunFactory.CONDITION_NOT_MET, WorkflowRunFactory.APPROVAL_NOT_GRANTED, OPTIONAL_STEP_SKIPPED,
        )
        val settled = listOf(TaskRunStatus.Completed, TaskRunStatus.Completed, TaskRunStatus.Completed, TaskRunStatus.Failed, TaskRunStatus.Cancelled, TaskRunStatus.Escalated)
        var cases = 0
        var met = 0
        var granted = 0
        var unreachable = 0
        var waiting = 0
        for (seed in 1..800) {
            val rng = Random(seed)
            val tame = seed % 2 == 1
            val n = rng.nextInt(1, 11)
            val ids = List(n + 4) { TaskDefinitionId("t$it") }
            val tasks = (0 until n).map { i ->
                val deps = (0 until rng.nextInt(0, 4)).mapNotNull {
                    if (tame) (if (i > 0) ids[rng.nextInt(i)] else null) else ids[rng.nextInt(if (rng.nextInt(8) == 0) ids.size else n + 2)]
                }.toSet()
                val target = if (tame) ids[if (i == 0) 0 else rng.nextInt(i)] else ids[rng.nextInt(n + 2)]
                TaskDefinition(
                    id = ids[i],
                    name = "task $i",
                    objective = "do $i",
                    roleId = RoleDefinitionId("role"),
                    dependsOn = deps,
                    condition = when (rng.nextInt(10)) {
                        0, 1 -> TaskCondition.OnAnyOutcome(target)
                        2, 3 -> TaskCondition.OnFailure(target)
                        else -> TaskCondition.Always
                    },
                    executor = if ((if (tame) rng.nextInt(3) else rng.nextInt(4)) == 0) TaskExecutor.HumanApproval() else null,
                )
            }
            val taskRuns = LinkedHashMap<TaskDefinitionId, TaskRun>()
            for (task in tasks) {
                if (rng.nextInt(if (tame) 25 else 10) == 0) continue
                val status = if (rng.nextInt(3) == 0) TaskRunStatus.Blocked else if (tame) settled[rng.nextInt(settled.size)] else TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)]
                val code = if (rng.nextInt(3) == 0) codes[rng.nextInt(codes.size)] else if (rng.nextInt(4) == 0) WorkflowRunFactory.CONDITION_NOT_MET else null
                taskRuns[task.id] = TaskRun(
                    id = TaskRunId("r-${task.id.value}"),
                    taskDefinitionId = task.id,
                    status = status,
                    assignedRoleId = null,
                    blockingReason = code?.let { BlockingReason(it, "m") },
                )
            }
            // A task the definition does not have but the run does.
            val withoutDefinition = tasks.filter { rng.nextInt(12) == 0 }.map { it.id }.toSet()
            val definition = definitionOf(tasks.filterNot { it.id in withoutDefinition })
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val undecided = tasks.filter { rng.nextInt(6) == 0 }.map { it.id }.toSet()
            val kotlin = WorkflowRunFactory.settleInKotlin(definition, run, undecided)
            val rust = settleDependencies(definition, run, undecided)
            assertEquals(kotlin, rust, "Rust and Kotlin disagree for seed $seed: $definition $run $undecided")
            for (settlement in kotlin.values) {
                when {
                    settlement.met -> met++
                    settlement.unreachable -> unreachable++
                    else -> waiting++
                }
                if (settlement.grantedApprovalAncestor) granted++
            }
            cases++
        }
        assertEquals(800, cases)
        assertTrue(met > 0 && granted > 0 && unreachable > 0 && waiting > 0, "the cases must cover every settlement (met $met, granted $granted, unreachable $unreachable, waiting $waiting)")
    }

    @Test
    fun theDerivedWorkflowStatusAgreesWithKotlinOnRandomRuns() {
        val codes = listOf(null, null, OPTIONAL_STEP_SKIPPED, WorkflowRunFactory.CONDITION_NOT_MET, SPEND_CAP_STOP)
        val seen = mutableSetOf<WorkflowRunStatus>()
        for (seed in 1..1500) {
            val rng = Random(seed)
            val bias = rng.nextInt(4)
            val taskRuns = (0 until rng.nextInt(0, 7)).associate { i ->
                val id = TaskDefinitionId("t$i")
                val status = when (bias) {
                    0 -> if (rng.nextInt(2) == 0) TaskRunStatus.Completed else TaskRunStatus.Cancelled
                    1 -> if (rng.nextInt(5) == 0) TaskRunStatus.Failed else TaskRunStatus.Completed
                    else -> TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)]
                }
                id to TaskRun(
                    id = TaskRunId("r$i"), taskDefinitionId = id, status = status, assignedRoleId = null,
                    blockingReason = codes[rng.nextInt(codes.size)]?.let { BlockingReason(it, "m") },
                )
            }
            val runStatus = if (seed % 3 == 0) WorkflowRunStatus.entries[rng.nextInt(WorkflowRunStatus.entries.size)] else WorkflowRunStatus.entries[rng.nextInt(3)]
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = runStatus, taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val kotlin = deriveWorkflowStatusInKotlin(run)
            assertEquals(kotlin, deriveWorkflowStatus(run), "Rust and Kotlin disagree for seed $seed: $run")
            seen += kotlin
        }
        assertTrue(seen.size >= 5, "the cases must derive every status: $seen")
    }

    @Test
    fun theTasksDownstreamOfAFailureAgreeWithKotlinInKotlinsOrder() {
        var found = 0
        for (seed in 1..1500) {
            val rng = Random(seed)
            val n = if (seed < 20) seed % 5 else rng.nextInt(0, 12)
            val dag = seed % 2 == 1
            val tasks = (0 until n).map { i ->
                val id = if (!dag && i > 0 && rng.nextInt(15) == 0) TaskDefinitionId("t${rng.nextInt(i)}") else TaskDefinitionId("t$i")
                val deps = if (dag && i == 0) emptySet() else (0 until rng.nextInt(0, 4)).map { TaskDefinitionId("t${if (dag) rng.nextInt(i) else rng.nextInt(n + 2)}") }.toSet()
                TaskDefinition(id = id, name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"), dependsOn = deps)
            }
            val definition = definitionOf(tasks)
            val failed = TaskDefinitionId("t${if (dag) rng.nextInt(maxOf(1, n)) else rng.nextInt(n + 2)}")
            val kotlin = downstreamOfInKotlin(definition, failed)
            val rust = downstreamOf(definition, failed)
            assertEquals(kotlin.toList(), rust.toList(), "Rust and Kotlin disagree for seed $seed: $tasks, failed $failed")
            if (kotlin.isNotEmpty()) found++
        }
        assertTrue(found > 300, "only $found cases had anything downstream")
    }

    @Test
    fun aCancelledRunViewAgreesWithKotlinOnRandomRuns() {
        var cancelledTasks = 0
        var leftAlone = 0
        for (seed in 1..1200) {
            val rng = Random(seed)
            val taskRuns = (0 until rng.nextInt(0, 8)).associate { i ->
                val id = TaskDefinitionId("t$i")
                id to TaskRun(id = TaskRunId("r$i"), taskDefinitionId = id, status = TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)], assignedRoleId = null)
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.entries[rng.nextInt(WorkflowRunStatus.entries.size)], taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val kotlin = cancelledRunViewInKotlin(run, 99L)
            val rust = cancelledRunView(run, 99L)
            assertEquals(kotlin, rust, "Rust and Kotlin disagree for seed $seed: $run")
            if (kotlin == run) leftAlone++ else cancelledTasks += kotlin.taskRuns.values.count { it.status == TaskRunStatus.Cancelled }
        }
        assertTrue(leftAlone > 100 && cancelledTasks > 500, "left alone $leftAlone, cancelled tasks $cancelledTasks")
    }

    @Test
    fun theRetryBackoffAgreesWithKotlinForAnyAttemptAndSeed() {
        val extremes = listOf(Int.MIN_VALUE, Int.MIN_VALUE + 1, -1000, -1, 0, 1, 2, 11, 12, 100, Int.MAX_VALUE - 1, Int.MAX_VALUE)
        val distinct = mutableSetOf<Long>()
        for (seed in 1..2000) {
            val rng = Random(seed)
            val attempt = if (seed <= extremes.size * 4) extremes[seed % extremes.size] else if (rng.nextInt(4) == 0) rng.nextInt() else rng.nextInt(1, 15)
            val text = buildString {
                repeat(if (rng.nextInt(5) == 0) 0 else rng.nextInt(1, 25)) {
                    val codePoint = when (rng.nextInt(4)) {
                        0 -> rng.nextInt(0x20, 0x7f)
                        1 -> rng.nextInt(0xA0, 0x20A0)
                        2 -> rng.nextInt(0x4E00, 0x9E00)
                        else -> rng.nextInt(0x1F300, 0x1F600) // a surrogate pair
                    }
                    appendCodePoint(codePoint)
                }
            }
            val kotlin = retryBackoffMillisInKotlin(attempt, text)
            assertEquals(kotlin, retryBackoffMillis(attempt, text), "Rust and Kotlin disagree for attempt $attempt, seed \"$text\"")
            distinct += kotlin
        }
        assertTrue(distinct.size > 500, "only ${distinct.size} distinct waits")
    }

    @Test
    fun theTaskTransitionTableAgreesWithKotlinForEveryPair() {
        var allowed = 0
        for (from in TaskRunStatus.entries) for (to in TaskRunStatus.entries) {
            val kotlin = TaskRunTransitions.canTransition(from, to)
            assertEquals(kotlin, uniffi.aive_ffi.taskTransitionAllowed(nativeStatus(from), nativeStatus(to)), "Rust and Kotlin disagree on $from -> $to")
            if (kotlin) allowed++
        }
        assertTrue(allowed in 20..100, "only $allowed transitions are allowed")
    }

    @Test
    fun aTaskFailureIsHandledTheWayKotlinHandlesIt() {
        var retries = 0
        var escalations = 0
        var reassignments = 0
        var failedRuns = 0
        var cancelled = 0
        var refused = 0
        for (seed in 1..2000) {
            val rng = Random(seed)
            val n = 1 + rng.nextInt(6)
            val reasonOf = { RetryReason.entries[rng.nextInt(RetryReason.entries.size)] }
            val tasks = (0 until n).map { i ->
                val deps = (0 until n).filter { it != i && rng.nextInt(4) == 0 }.map { TaskDefinitionId("t$it") }.toSet()
                TaskDefinition(
                    id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"), dependsOn = deps,
                    condition = if (rng.nextInt(5) == 0) TaskCondition.OnAnyOutcome(TaskDefinitionId("t0")) else TaskCondition.Always,
                    retryPolicy = RetryPolicy(maxAttempts = 1 + rng.nextInt(4), retryOn = RetryReason.entries.filter { rng.nextInt(2) == 0 }.toSet(), includeFailureContext = rng.nextInt(3) != 0),
                    escalationPolicy = when (rng.nextInt(3)) {
                        0 -> EscalationPolicy.FailWorkflow
                        1 -> EscalationPolicy.RequireHumanDecision
                        else -> EscalationPolicy.Reassign(RoleDefinitionId("role${rng.nextInt(3)}"))
                    },
                    optional = rng.nextInt(4) == 0,
                )
            }
            val definition = definitionOf(tasks)
            // A definition may have a task the run has no run for (it still carries the chain).
            val withRuns = tasks.filterIndexed { i, _ -> i == 0 || rng.nextInt(8) != 0 }
            val taskRuns = withRuns.associate { task ->
                val status = if (task.id.value == "t0" && rng.nextInt(4) != 0) listOf(TaskRunStatus.Running, TaskRunStatus.Verifying)[rng.nextInt(2)] else TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)]
                task.id to TaskRun(
                    id = TaskRunId("r${task.id.value}-$seed"), taskDefinitionId = task.id, status = status, attempt = 1 + rng.nextInt(5), assignedRoleId = null,
                    failedProviders = List(rng.nextInt(3)) { AgentProviderId("p$it") }, heldAttempts = rng.nextInt(3),
                )
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val reason = reasonOf()
            val allowRetry = rng.nextInt(5) != 0
            val allowReassign = rng.nextInt(5) != 0
            val now = rng.nextLong(0, 1_000_000)
            val failing = TaskDefinitionId("t0")
            val kotlin = runCatching { failureStepInKotlin(definition, run, failing, reason, now, allowRetry, allowReassign) }
            val rust = runCatching { failureStep(definition, run, failing, reason, now, allowRetry, allowReassign) }
            if (kotlin.isFailure) {
                assertEquals(kotlin.exceptionOrNull()!!::class, rust.exceptionOrNull()?.let { it::class }, "Rust and Kotlin disagree on the refusal for seed $seed")
                assertEquals(kotlin.exceptionOrNull()!!.message, rust.exceptionOrNull()?.message, "Rust and Kotlin refuse differently for seed $seed")
                refused++
                continue
            }
            val step = kotlin.getOrThrow()
            assertEquals(step, rust.getOrThrow(), "Rust and Kotlin disagree for seed $seed: $run")
            when (step.decision) {
                is com.hereliesaz.geministrator.workflow.FailureDecision.Retry -> retries++
                com.hereliesaz.geministrator.workflow.FailureDecision.RequireHumanDecision -> escalations++
                is com.hereliesaz.geministrator.workflow.FailureDecision.Reassign -> reassignments++
                com.hereliesaz.geministrator.workflow.FailureDecision.FailWorkflow -> if (step.runStatus != null) failedRuns++
            }
            cancelled += step.cancelled.size
        }
        assertTrue(retries > 100 && escalations > 50 && reassignments > 50 && failedRuns > 100 && cancelled > 50 && refused > 100,
            "the cases must cover every outcome (retries $retries, escalations $escalations, reassignments $reassignments, failed runs $failedRuns, cancelled $cancelled, refused $refused)")
    }

    @Test
    fun anOpenedRunMachineSnapshotsAsKotlinDoesAndAnIdleTickAsksNothing() {
        var withReasons = 0
        for (seed in 1..400) {
            val rng = Random(seed)
            val n = 1 + rng.nextInt(7)
            val tasks = (0 until n).map { i ->
                TaskDefinition(id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"))
            }
            val undecided = tasks.map { it.id }.filter { rng.nextInt(8) == 0 }.toSet()
            val taskRuns = tasks.associate { task ->
                val reason = if (rng.nextInt(3) == 0) BlockingReason(code = ROLE_BUDGET_SPENT, message = "reason ${task.id.value} given") else null
                if (reason != null) withReasons++
                task.id to TaskRun(
                    id = TaskRunId("r${task.id.value}-$seed"), taskDefinitionId = task.id, status = TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)],
                    attempt = 1 + rng.nextInt(4), assignedRoleId = null, blockingReason = reason,
                )
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.entries[rng.nextInt(WorkflowRunStatus.entries.size)], taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val before = com.hereliesaz.geministrator.workflow.RunMachineCrossings.count
            val machine = com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definitionOf(tasks), run, undecided)
            machine.use {
                assertEquals(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.runSnapshotInKotlin(run, undecided), it.snapshot(), "Rust and Kotlin snapshot seed $seed differently")
                val answer = it.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Tick(5_000L + seed)))
                assertTrue(!answer.persist && answer.changes.isEmpty() && answer.entries.isEmpty() && answer.effects.isEmpty() && answer.runStatus == null, "an idle tick answered something for seed $seed")
            }
            assertEquals(3L, com.hereliesaz.geministrator.workflow.RunMachineCrossings.count - before, "open, snapshot and step are three crossings")
        }
        assertTrue(withReasons > 100, "only $withReasons tasks had a blocking reason")
    }

    @Test
    fun aRunMachineSettlesBlockedTasksAsKotlinsReadinessRuleDoesToAFixedPoint() {
        var released = 0
        var skipped = 0
        for (seed in 1..600) {
            val rng = Random(seed)
            val n = 2 + rng.nextInt(7)
            val tasks = (0 until n).map { i ->
                TaskDefinition(
                    id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"),
                    dependsOn = (0 until i).filter { rng.nextInt(4) == 0 }.map { TaskDefinitionId("t$it") }.toSet(),
                    condition = when {
                        i > 0 && rng.nextInt(5) == 0 -> TaskCondition.OnAnyOutcome(TaskDefinitionId("t${rng.nextInt(i)}"))
                        i > 0 && rng.nextInt(5) == 0 -> TaskCondition.OnFailure(TaskDefinitionId("t${rng.nextInt(i)}"))
                        else -> TaskCondition.Always
                    },
                )
            }
            val definition = definitionOf(tasks)
            val undecided = tasks.map { it.id }.filter { rng.nextInt(10) == 0 }.toSet()
            val taskRuns = tasks.associate { task ->
                val status = if (task.id.value == "t0" || rng.nextInt(3) != 0) {
                    listOf(TaskRunStatus.Completed, TaskRunStatus.Failed, TaskRunStatus.Running, TaskRunStatus.Cancelled, TaskRunStatus.Blocked)[rng.nextInt(5)]
                } else {
                    TaskRunStatus.Blocked
                }
                task.id to TaskRun(id = TaskRunId("r${task.id.value}-$seed"), taskDefinitionId = task.id, status = status, assignedRoleId = null)
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            // The oracle: Kotlin's own settling rule, applied until nothing moves, then its status derivation.
            var expected = run
            while (true) {
                val settled = WorkflowRunFactory.settleInKotlin(definition, expected, undecided)
                var moved = false
                val next = expected.taskRuns.mapValues { (id, taskRun) ->
                    val settlement = settled[id] ?: return@mapValues taskRun
                    when {
                        settlement.met -> { moved = true; taskRun.copy(status = TaskRunStatus.Ready, blockingReason = null) }
                        settlement.unreachable -> {
                            moved = true
                            taskRun.copy(status = TaskRunStatus.Cancelled, blockingReason = BlockingReason(code = WorkflowRunFactory.CONDITION_NOT_MET, message = ""))
                        }
                        else -> taskRun
                    }
                }
                if (!moved) break
                expected = expected.copy(taskRuns = next)
            }
            expected = expected.copy(status = deriveWorkflowStatusInKotlin(expected))
            released += expected.taskRuns.count { (id, r) -> r.status == TaskRunStatus.Ready && run.taskRuns[id]?.status == TaskRunStatus.Blocked }
            skipped += expected.taskRuns.count { (id, r) -> r.status == TaskRunStatus.Cancelled && run.taskRuns[id]?.status == TaskRunStatus.Blocked }
            com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definition, run, undecided).use { machine ->
                val answer = machine.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Tick(2_000L + seed)))
                assertEquals(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.runSnapshotInKotlin(expected, undecided), machine.snapshot(), "Rust and Kotlin settle seed $seed differently")
                assertEquals(expected != run, answer.persist, "persist for seed $seed")
            }
        }
        assertTrue(released > 100 && skipped > 20, "released $released, skipped $skipped")
    }

    @Test
    fun aRunMachineReconcilesASessionWithKotlinsBlockingCodesAndTokenArithmetic() {
        val w = com.hereliesaz.geministrator.workflow.ManagedSessionStatus.Running
        val a = TaskDefinitionId("a")
        fun open(vararg tokens: Long) = run {
            val task = TaskDefinition(id = a, name = "a", objective = "a", roleId = RoleDefinitionId("role"))
            val taskRun = TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Running, assignedRoleId = RoleDefinitionId("role"))
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = mapOf(a to taskRun), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definitionOf(listOf(task)), run, roleBudgets = mapOf("role" to tokens[0]))
        }
        fun report(verdict: com.hereliesaz.geministrator.workflow.RunVerdict, usage: Long?, status: com.hereliesaz.geministrator.workflow.ManagedSessionStatus = w) =
            com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Reconcile(a, status, verdict, "words", usage, emptyList())
        // The codes a verdict maps to are Kotlin's own constants.
        for ((verdict, code) in listOf(
            com.hereliesaz.geministrator.workflow.RunVerdict.GateTurnedBack to com.hereliesaz.geministrator.workflow.GATE_VERDICT_BLOCKED,
            com.hereliesaz.geministrator.workflow.RunVerdict.ContractViolated to com.hereliesaz.geministrator.workflow.OUTPUT_CONTRACT_VIOLATION,
            com.hereliesaz.geministrator.workflow.RunVerdict.Rejected to com.hereliesaz.geministrator.workflow.TASK_OUTPUT_REJECTED,
        )) {
            open(1_000_000L).use { machine ->
                val answer = machine.step(listOf(report(verdict, null, com.hereliesaz.geministrator.workflow.ManagedSessionStatus.Completed)))
                assertEquals(TaskRunStatus.Failed, answer.changes.single().status)
                assertEquals(code, answer.changes.single().code)
                assertEquals("words", answer.changes.single().message)
            }
        }
        // A role that has spent its budget has its session cancelled and the task parked as a fresh attempt.
        open(100L).use { machine ->
            val answer = machine.step(listOf(report(com.hereliesaz.geministrator.workflow.RunVerdict.Pass, 150L)))
            assertEquals("CancelSession", answer.effects.single().kind)
            val change = answer.changes.single()
            assertEquals(TaskRunStatus.Blocked, change.status)
            assertEquals(com.hereliesaz.geministrator.workflow.ROLE_BUDGET_SPENT, change.code)
            assertEquals(2, change.attempt)
            assertEquals(1, change.heldAttempts)
            assertEquals(150L, change.tokens)
        }
    }

    @Test
    fun aRunMachineAppliesKeeperDecisionsAsTheEngineDoes() {
        // resolveEscalation never touches the gateway; any call into it is a failure.
        val unusedGateway = java.lang.reflect.Proxy.newProxyInstance(
            com.hereliesaz.geministrator.workflow.ManagedSessionGateway::class.java.classLoader,
            arrayOf(com.hereliesaz.geministrator.workflow.ManagedSessionGateway::class.java),
        ) { _, method, _ -> error("the gateway was called: ${method.name}") } as com.hereliesaz.geministrator.workflow.ManagedSessionGateway
        var applied = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val a = TaskDefinitionId("a")
            val statuses = TaskRunStatus.entries
            val status = statuses[rng.nextInt(statuses.size)]
            val task = TaskDefinition(id = a, name = "a", objective = "a", roleId = RoleDefinitionId("role"))
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
                taskRuns = mapOf(a to TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = status, assignedRoleId = null, timedOutAttempts = rng.nextInt(3), attempt = 1 + rng.nextInt(3))),
            )
            val definition = definitionOf(listOf(task))
            // resolveEscalation(approved = true): Kotlin's engine and the machine reach the same task state, or both refuse.
            val kotlin = runCatching {
                kotlinx.coroutines.runBlocking {
                    com.hereliesaz.geministrator.workflow.WorkflowEngine(unusedGateway, emptyList())
                        .resolveEscalation(run, a, approved = true, nowEpochMillis = 5L)
                }
            }
            val machine = com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definition, run)
            val rust = runCatching { machine.use { it.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Keeper(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunCommand.ResolveEscalation(a, true)))); it.snapshot() } }
            if (kotlin.isFailure) {
                assertTrue(rust.isFailure, "Kotlin refused a retry from $status and Rust did not (seed $seed)")
            } else {
                applied++
                assertEquals(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.runSnapshotInKotlin(kotlin.getOrThrow()).substringAfter(' '), rust.getOrThrow().substringAfter(' '), "retry from $status, seed $seed")
            }
        }
        assertTrue(applied in 5..299, "only $applied retries were legal")
    }

    @Test
    fun aRunMachineLiftsASpendStopAsKotlinsLiftDoes() {
        var lifted = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val ids = (0 until 2 + rng.nextInt(4)).map { TaskDefinitionId("t$it") }
            val tasks = ids.map { TaskDefinition(id = it, name = it.value, objective = it.value, roleId = RoleDefinitionId("role")) }
            // A parked task goes back to the state it was stopped in; a Blocked one would be settled by the machine as well.
            val statuses = listOf(TaskRunStatus.Ready, TaskRunStatus.Running, TaskRunStatus.Completed, TaskRunStatus.AwaitingApproval)
            val taskRuns = ids.associateWith { id ->
                TaskRun(id = TaskRunId("r${id.value}"), taskDefinitionId = id, status = statuses[rng.nextInt(statuses.size)], assignedRoleId = null)
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L, taskRuns = taskRuns,
            )
            val cancelled = ids.filter { taskRuns.getValue(it).status == TaskRunStatus.Running && rng.nextBoolean() }.toSet()
            val stopped = com.hereliesaz.geministrator.workflow.pauseRunForSpendCap(run, com.hereliesaz.geministrator.workflow.SpendCapTrip(com.hereliesaz.geministrator.domain.SpendCapKind.RunCost, 1.0, 2.0), cancelled, 5L)
            val expected = com.hereliesaz.geministrator.workflow.liftSpendPause(stopped, 9L)
            val restores = stopped.spendPause!!.taskSnapshots.map {
                com.hereliesaz.geministrator.workflow.RunRestoreTask(it.taskDefinitionId, it.status, it.blockingReason?.code.orEmpty(), it.blockingReason?.message.orEmpty(), it.resumeAsRetry)
            }
            com.hereliesaz.geministrator.workflow.openRunMachine(definitionOf(tasks), stopped, spendStopped = true).use { machine ->
                machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Keeper(com.hereliesaz.geministrator.workflow.RunCommand.LiftSpend(restores))))
                assertEquals(com.hereliesaz.geministrator.workflow.runSnapshotInKotlin(expected).substringAfter(' '), machine.snapshot().substringAfter(' '), "seed $seed")
            }
            lifted++
        }
        assertEquals(300, lifted)
    }

    @Test
    fun aRunMachineRewindsTheChosenTasksAsTheCoordinatorDoes() {
        val a = TaskDefinitionId("a")
        val b = TaskDefinitionId("b")
        val c = TaskDefinitionId("c")
        val role = RoleDefinitionId("role")
        val tasks = listOf(
            TaskDefinition(id = a, name = "a", objective = "a", roleId = role),
            TaskDefinition(id = b, name = "b", objective = "b", roleId = role, dependsOn = setOf(a)),
            TaskDefinition(id = c, name = "c", objective = "c", roleId = role, dependsOn = setOf(b)),
        )
        val definition = definitionOf(tasks)
        for (seed in 1..200) {
            val rng = Random(seed)
            fun status(options: List<TaskRunStatus>) = options[rng.nextInt(options.size)]
            val taskRuns = mapOf(
                a to TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Completed, assignedRoleId = role, attempt = 1 + rng.nextInt(2)),
                b to TaskRun(id = TaskRunId("rb"), taskDefinitionId = b, status = status(listOf(TaskRunStatus.Running, TaskRunStatus.Failed, TaskRunStatus.Completed, TaskRunStatus.Escalated)), assignedRoleId = role, attempt = 1 + rng.nextInt(3)),
                c to TaskRun(id = TaskRunId("rc"), taskDefinitionId = c, status = status(listOf(TaskRunStatus.Blocked, TaskRunStatus.Created, TaskRunStatus.Cancelled)), assignedRoleId = role, attempt = 1),
            )
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L, taskRuns = taskRuns,
            )
            // The coordinator's rewind, without its sessions and gates.
            val rewound = com.hereliesaz.geministrator.workflow.TaskRerunPlanner.rerunSet(definition, setOf(b)).filter { run.taskRuns[it]?.status != TaskRunStatus.Created }.toSet()
            val fresh = WorkflowRunFactory.create(
                definition = definition, workflowRunId = run.id, projectId = run.projectId, objective = run.objective, nowEpochMillis = 5L,
                taskRunIdFactory = { id -> TaskRunId("${run.id.value}-${id.value}-r${(run.taskRuns[id]?.attempt ?: 0) + 1}") },
            )
            val reset = rewound.associateWith { id ->
                val prior = run.taskRuns.getValue(id)
                fresh.taskRuns.getValue(id).copy(attempt = prior.attempt + 1, usage = prior.usage)
            }
            val expected = WorkflowRunFactory.refreshReadiness(
                definition, run.copy(taskRuns = run.taskRuns + reset, status = WorkflowRunStatus.Running), 5L,
            )
            val inputs = rewound.map { id ->
                val f = fresh.taskRuns.getValue(id)
                com.hereliesaz.geministrator.workflow.RunFreshTask(id, f.status, f.blockingReason?.code.orEmpty(), f.blockingReason?.message.orEmpty(), f.assignedRoleId?.value.orEmpty(), 0L)
            }
            com.hereliesaz.geministrator.workflow.openRunMachine(definition, run).use { machine ->
                machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(5L), com.hereliesaz.geministrator.workflow.RunInput.Keeper(com.hereliesaz.geministrator.workflow.RunCommand.Rewind(inputs))))
                assertEquals(com.hereliesaz.geministrator.workflow.runSnapshotInKotlin(expected).substringAfter(' '), machine.snapshot().substringAfter(' '), "seed $seed")
            }
        }
    }

    @Test
    fun aRunMachineAsksAboutAsManyReadyTasksAsTheConcurrencyPolicyHasSlotsFor() {
        var asked = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val limit = 1 + rng.nextInt(4)
            val n = 2 + rng.nextInt(6)
            val tasks = (0 until n).map { i ->
                TaskDefinition(
                    id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"),
                    executor = if (rng.nextInt(5) == 0) TaskExecutor.HumanApproval() else TaskExecutor.RoleAgent(RoleDefinitionId("role")),
                )
            }
            val taskRuns = tasks.associate { task ->
                val status = listOf(TaskRunStatus.Ready, TaskRunStatus.Ready, TaskRunStatus.Running, TaskRunStatus.Completed)[rng.nextInt(4)]
                task.id to TaskRun(id = TaskRunId("r${task.id.value}"), taskDefinitionId = task.id, status = status, assignedRoleId = RoleDefinitionId("role"))
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val definition = definitionOf(tasks).copy(concurrencyPolicy = com.hereliesaz.geministrator.domain.ConcurrencyPolicy(maxConcurrentTasks = limit))
            val active = taskRuns.values.count { it.status == TaskRunStatus.Running }
            com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definition, run).use { machine ->
                val answer = machine.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Tick(1_000L)))
                val prepares = answer.effects.count { it.kind == "Prepare" }
                assertTrue(prepares <= maxOf(0, limit - active), "asked about $prepares tasks with $limit slots and $active active (seed $seed)")
                asked += prepares
                // A human-approval task waits for a person at once, as dispatchReadyTasks does.
                for (change in answer.changes) {
                    if (change.status == TaskRunStatus.AwaitingApproval) {
                        assertTrue(tasks.first { it.id == change.taskId }.executor is TaskExecutor.HumanApproval, "seed $seed")
                    }
                }
            }
            val paused = com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definition, run, paused = true)
            paused.use { assertTrue(it.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Tick(1_000L))).effects.none { e -> e.kind == "Prepare" }, "a paused hive asked about a task (seed $seed)") }
        }
        assertTrue(asked > 100, "only $asked tasks were asked about")
    }

    @Test
    fun aRunMachineEscalatesAnEffectfulStepWhoseOutcomeIsUnknownInsteadOfDispatchingItAgain() {
        val a = TaskDefinitionId("a")
        val task = TaskDefinition(id = a, name = "deploy", objective = "deploy", roleId = null, executor = TaskExecutor.Deployment("prod"))
        val run = WorkflowRun(
            id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
            status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            taskRuns = mapOf(a to TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Running, assignedRoleId = null)),
        )
        val definition = definitionOf(listOf(task))
        com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definition, run, unavailableExecutors = setOf(a)).use { machine ->
            val answer = machine.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Tick(1L)))
            if (task.isEffectfulStep()) {
                assertEquals(TaskRunStatus.Escalated, answer.changes.single().status)
                assertEquals(WorkflowRunFactory.OUTCOME_UNCERTAIN, answer.changes.single().code)
            } else {
                assertEquals(TaskRunStatus.Blocked, answer.changes.single().status)
                assertEquals(WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE, answer.changes.single().code)
            }
        }
    }

    @Test
    fun aRunMachineStepsATaskClockAndDecidesItsDeadlineAsKotlinsReducerDoes() {
        var hardStops = 0
        var softs = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val a = TaskDefinitionId("a")
            val minutes = 1 + rng.nextInt(10)
            val task = TaskDefinition(id = a, name = "a", objective = "a", roleId = RoleDefinitionId("role"), timeLimit = com.hereliesaz.geministrator.domain.TimeLimit.Minutes(minutes))
            val taskRun = TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Running, assignedRoleId = null, attempt = 1)
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = mapOf(a to taskRun), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val definition = definitionOf(listOf(task))
            // Kotlin's reducer, stepped once a minute from the same start, is the oracle for when the machine stops the creature.
            var kotlinRun = run
            val machine = com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.openRunMachine(definition, run)
            machine.use {
                var now = 10_000L
                var stoppedAt: Long? = null
                var machineStoppedAt: Long? = null
                for (minute in 0..(3 * minutes + 6)) {
                    now = 10_000L + minute * 60_000L
                    val reduction = com.hereliesaz.geministrator.workflow.DeadlineReducer.reduce(
                        definition, kotlinRun, now, progressAt = { null },
                        autoFor = { _, _ -> com.hereliesaz.geministrator.workflow.Allowance.None },
                    )
                    kotlinRun = reduction.run
                    if (reduction.softened.isNotEmpty()) softs++
                    if (reduction.hardStops.isNotEmpty() && stoppedAt == null) stoppedAt = now
                    val answer = it.step(listOf(com.hereliesaz.geministrator.com.hereliesaz.geministrator.workflow.RunInput.Tick(now)))
                    if (answer.changes.any { c -> c.status == TaskRunStatus.Failed } && machineStoppedAt == null) machineStoppedAt = now
                }
                assertEquals(stoppedAt, machineStoppedAt, "the creature was stopped at different times (seed $seed, $minutes minutes)")
                if (stoppedAt != null) hardStops++
            }
        }
        assertTrue(hardStops > 100 && softs > 100, "hard stops $hardStops, soft marks $softs")
    }

    @Test
    fun theEventChainFoldAgreesWithKotlinsOwnSha256() {
        var longest = 0
        for (seed in 1..400) {
            val rng = Random(seed)
            val payloads = List(if (seed < 10) seed % 4 else rng.nextInt(0, 9)) {
                buildString {
                    repeat(if (rng.nextInt(6) == 0) 0 else if (rng.nextInt(5) == 0) rng.nextInt(40, 240) else rng.nextInt(1, 41)) {
                        val codePoint = when (rng.nextInt(5)) {
                            0 -> rng.nextInt(0x20, 0x7f)
                            1 -> "{}[]\":,\n"[rng.nextInt(8)].code
                            2 -> rng.nextInt(0xA0, 0x20A0)
                            3 -> rng.nextInt(0x4E00, 0x9E00)
                            else -> rng.nextInt(0x1F300, 0x1F600) // a surrogate pair
                        }
                        appendCodePoint(codePoint)
                    }
                }
            }
            val kotlin = EventChain.foldInKotlin(payloads)
            assertEquals(kotlin, EventChain.fold(payloads), "Rust and Kotlin disagree for seed $seed")
            longest = maxOf(longest, payloads.maxOfOrNull { it.length } ?: 0)
        }
        assertTrue(longest > 128, "no payload spanned more than two SHA-256 blocks ($longest chars)")
    }

    /**
     * Slice 1 of docs/RUST-MEMORY-SWITCHOVER.md. A bank file Kotlin wrote (the real [desktopSqlMemoryStore]) is recalled by the Kotlin
     * [GraphMemoryTool] (the oracle, no embedder) and by Rust through [recallBankNatively] on the same path: the same memories in the same
     * order, with the same scores, conflicts and valid-until. Not yet run: Gradle is not run for this change.
     */
    @Test
    fun recallOverABankFileAgreesWithTheKotlinTool() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-recall", ".db").apply { delete(); deleteOnExit() }
        val store = desktopSqlMemoryStore(file)
        val episode = MemoryEpisode(MemoryEpisodeId("ep-1"), "s", projectId = "p1", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1_000)
        val texts = listOf(
            "Gradle builds are slow because the daemon restarts on every change to the build script",
            "The Gradle daemon keeps compiled classes warm so a second build is faster",
            "Keeper preferences are stored per project and never leave the device",
            "Compile times fall when the build cache is shared between agents",
            "The old note said builds take an hour; it was wrong and is replaced",
            "Builds take ten minutes on the reference machine with a warm cache",
        )
        val nodes = texts.mapIndexed { i, text ->
            MemoryNode(
                id = MemoryNodeId("ctx-$i"), kind = MemoryNodeKind.Context, text = text, sourceEpisodeIds = setOf(episode.id),
                salience = 0.3f + 0.1f * i, confidence = 1f - 0.05f * i, createdAtEpochMillis = 2_000L + i,
            )
        }
        val edges = listOf(
            MemoryEdge(MemoryEdgeId("e-supersedes"), MemoryNodeId("ctx-5"), MemoryNodeId("ctx-4"), MemoryRelationKind.Supersedes, 1f, 3_000),
        )
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = nodes, edgesToAdd = edges)))
        val tool = GraphMemoryTool(store)
        var compared = 0
        for (query in listOf(
            MemoryQuery("gradle build slow", resolution = MemoryResolution.Context),
            MemoryQuery("build cache", resolution = MemoryResolution.Context, maxResults = 2),
            MemoryQuery("builds take", resolution = MemoryResolution.Context, includeConflicts = false),
            MemoryQuery("daemon", resolution = MemoryResolution.Context, projectId = "p1"),
            MemoryQuery("daemon", resolution = MemoryResolution.Context, projectId = "other"),
            MemoryQuery("nothing matches this at all", resolution = MemoryResolution.Context),
        )) {
            val kotlin = tool.grip(query).hits
            val rust = assertNotNull(recallBankNatively(file.absolutePath, query))
            assertEquals(kotlin.map { it.node.id.value }, rust.map { it.nodeId }, "Rust and Kotlin disagree on the hits for $query")
            kotlin.zip(rust).forEach { (k, r) ->
                assertEquals(k.score, r.score, 1e-6f, "score of ${r.nodeId} for $query")
                assertEquals(k.node.text, r.text)
                assertEquals(k.node.kind, r.kind)
                assertEquals(k.conflicts.map { it.id.value }, r.conflictIds)
                assertEquals(k.deliberations.map { it.id.value }, r.deliberationIds)
                assertEquals(k.pairSummaries.map { it.edgeId.value }, r.pairEdgeIds)
                assertEquals(k.validUntilEpochMillis, r.validUntilEpochMillis)
            }
            compared += kotlin.size
        }
        assertTrue(compared >= 4, "only $compared hits were compared")
        assertFailsWith<NativeCoreUnavailable> { recallBankNatively(java.io.File(file.parentFile, "no-such-bank.db").absolutePath, MemoryQuery("x")) }
        store.close()
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6 of docs/RUST-MEMORY-SWITCHOVER.md: the native procedure store and one call per workflow observer event. Not yet run: Gradle is
    // not run for this change.
    // ---------------------------------------------------------------------------------------------------------------------------------

    private fun procedureReceipt(workflow: String, run: String, at: Long) = ProcedureTrace(
        workflowId = workflow, projectId = "project", taskRunId = "tr-$run", taskDefinitionId = "build", attempt = 1,
        phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction", outcome = ProcedureTraceOutcome.Completed,
        recordedAtEpochMillis = at, operation = "github-action:ci.yml",
    )

    private fun procedureDefinition(workflow: String, version: Int) = ProcedureDefinition(
        ref = ProcedureReference(workflow, "android.verify-build", version),
        kind = ProcedureKind.Reflex,
        summary = "Verify an Android build",
        contentDigest = "sha256:" + "a".repeat(64),
        sourceEpisodeIds = setOf(MemoryEpisodeId("episode-1")),
        parameters = listOf(ProcedureParameter("module", ProcedureParameterType.Identifier)),
        steps = listOf(ProcedureStep("build", "TestRunner", "gradle-test", ProcedureSideEffect.ReadOnly, mapOf("module" to "module"))),
        verificationChecks = listOf("test-exit-zero"),
        createdAtEpochMillis = 42,
    )

    /**
     * The Rust-owned procedure bank in a file of its own, against [InMemoryProcedureStore] (the oracle: the SQL store runs the same
     * invariants): the same commits give the same snapshots, the same refusals are refused, and a revision conflict is `false`.
     */
    @Test
    fun theNativeProcedureStoreKeepsWhatTheKotlinStoreKeeps() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-procedures", ".db").apply { delete(); deleteOnExit() }
        val native = assertNotNull(openNativeProcedureStore("root", file.absolutePath))
        val oracle = InMemoryProcedureStore("root")
        val definition = procedureDefinition("root", 1)
        val first = ProcedureMutation(definitionsToAdd = listOf(definition), tracesToAdd = listOf(procedureReceipt("root", "a", 10)))
        val second = ProcedureMutation(tracesToAdd = listOf(procedureReceipt("root", "b", 20)))
        assertTrue(oracle.commit(0, first))
        assertTrue(native.commit(0, first))
        assertEquals(false, native.commit(0, second), "a stale revision is a conflict, not an error")
        assertTrue(oracle.commit(1, second))
        assertTrue(native.commit(1, second))
        assertEquals(oracle.read(), native.read())
        assertEquals(oracle.traceOperations(), native.traceOperations())
        assertEquals(oracle.tracesFor("github-action:ci.yml"), native.tracesFor("github-action:ci.yml"))
        assertTrue(native.tracesFor("nothing").isEmpty())
        // What the oracle refuses, the native store refuses, and neither changes.
        val refused = listOf(
            ProcedureMutation(definitionsToAdd = listOf(procedureDefinition("other", 1))),
            ProcedureMutation(definitionsToAdd = listOf(definition)),
            ProcedureMutation(tracesToAdd = listOf(procedureReceipt("root", "a", 10))),
            ProcedureMutation(),
        )
        for (bad in refused) {
            assertFailsWith<IllegalArgumentException> { oracle.commit(2, bad) }
            assertFailsWith<IllegalArgumentException> { native.commit(2, bad) }
        }
        assertEquals(oracle.read(), native.read())
        // A file: reopened, it is what was committed.
        assertEquals(oracle.read(), assertNotNull(openNativeProcedureStore("root", file.absolutePath)).read())
    }

    /**
     * A keeper declining a habit's approval task, then approving it, read through [nativeHabitObserver] and through the Kotlin
     * [HabitReplayObserver] (the oracle): the same receipt and the same replay ledger afterwards. The decline is read once per observer.
     */
    @Test
    fun theNativeHabitObserverReadsAnEventAsTheKotlinReplayObserverDoes() = runBlocking {
        NativeCore.require()
        val project = Project(ProjectId("project"), "p", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
        val gate = TaskDefinition(
            TaskDefinitionId("gate"), "Approve: Habit: github-action:ci.yml", "Approve the habit", null, executor = TaskExecutor.HumanApproval(),
        )
        val definition = WorkflowDefinition(WorkflowDefinitionId("wf"), "wf", tasks = listOf(gate))
        fun run(status: TaskRunStatus) = WorkflowRun(
            id = WorkflowRunId("run-1"), projectId = project.id, workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(gate.id to TaskRun(TaskRunId("tr-gate"), gate.id, status, assignedRoleId = null)),
            createdAtEpochMillis = 1L, updatedAtEpochMillis = 5_000L,
        )
        val kotlinReceipts = mutableListOf<ProcedureTrace>()
        var stored: String? = "{}"
        val ledger = HabitReplayLedgerInKotlin({ stored }, { stored = it })
        val events = object : WorkflowEventSink {
            override suspend fun append(event: WorkflowEvent) = Unit
        }
        val kotlin = HabitReplayObserver({ ledger }, { true }, events, proposable = { false }, sink = { ProcedureTraceSink { kotlinReceipts += it } })
        val native = assertNotNull(nativeHabitObserver())

        val declined = run(TaskRunStatus.Failed)
        kotlin.observe(project, definition, declined)
        val first = native.observe(project, definition, declined, "{}", true) { false }
        assertEquals(1, kotlinReceipts.size)
        assertEquals(kotlinReceipts, first.replay)
        kotlin.observe(project, definition, declined)
        assertTrue(native.observe(project, definition, declined, "{}", true) { false }.replay.isEmpty(), "the decline was read twice")
        assertEquals(1, kotlinReceipts.size)

        val approved = run(TaskRunStatus.Completed)
        kotlin.observe(project, definition, approved)
        val after = native.observe(project, definition, approved, "{}", true) { false }
        val nativeLedger = assertNotNull(after.ledger)
        assertEquals(ledger.state.value, HabitReplayLedger({ nativeLedger }, {}).state.value)
        assertTrue("github-action:ci.yml" in ledger.state.value.continuedUseOperations)
        // Without a ledger replay learns nothing.
        assertTrue(assertNotNull(nativeHabitObserver()).observe(project, definition, declined, null, true) { false }.replay.isEmpty())
    }

    /**
     * Slice 2 of docs/RUST-MEMORY-SWITCHOVER.md. A lineage of two bank files (a child with its ancestor, a link across them that supersedes one of the
     * ancestor's memories) is recalled by the Kotlin [GraphMemoryTool] (the oracle) and by the [NativeBackedMemoryTool] the app's layer is handed, over
     * the same store: free text (lexical, then with the hashing embedder), tag-addressed, expand and term frequency come back the same, memory for memory.
     * Not yet run: Gradle is not run for this change.
     */
    @Test
    fun theNativeToolAgreesWithTheKotlinToolOverALineageOfBankFiles() = runBlocking {
        NativeCore.require()
        fun bankFile() = java.io.File.createTempFile("aive-native-lineage", ".db").apply { delete(); deleteOnExit() }
        val parentStore = desktopSqlMemoryStore(bankFile(), allowExternalReferences = true)
        val childStore = desktopSqlMemoryStore(bankFile(), allowExternalReferences = true)
        val parentEpisode = MemoryEpisode(MemoryEpisodeId("ep-parent"), "s1", projectId = "p1", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1_000)
        val childEpisode = MemoryEpisode(MemoryEpisodeId("ep-child"), "s2", projectId = "p1", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 5_000)
        fun context(id: String, text: String, episode: MemoryEpisode, at: Long) = MemoryNode(
            id = MemoryNodeId(id), kind = MemoryNodeKind.Context, text = text, sourceEpisodeIds = setOf(episode.id),
            salience = 0.4f + (at % 5) * 0.1f, confidence = 0.9f, createdAtEpochMillis = at,
        )
        val parentNodes = listOf(
            context("p-0", "Gradle builds are slow because the daemon restarts on every change to the build script", parentEpisode, 2_000),
            context("p-1", "The Gradle daemon keeps compiled classes warm so a second build is faster", parentEpisode, 2_001),
            context("p-2", "Keeper preferences are stored per project and never leave the device", parentEpisode, 2_002),
            context("p-3", "Compile times fall when the build cache is shared between agents", parentEpisode, 2_003),
            context("p-4", "The old note said builds take an hour; it was wrong and is replaced", parentEpisode, 2_004),
            context("p-5", "gradleBuildCacheSharedBetweenAgents", parentEpisode, 2_005),
        )
        val parentTags = listOf("gradle", "daemon").map { word ->
            MemoryNode(MemoryNodeId("tag-$word"), MemoryNodeKind.NounTag, word, sourceEpisodeIds = setOf(parentEpisode.id), createdAtEpochMillis = 2_100)
        }
        val parentEdges = parentTags.flatMap { tag ->
            parentNodes.take(2).mapIndexed { i, node ->
                MemoryEdge(MemoryEdgeId("idx-${tag.id.value}-$i"), tag.id, node.id, MemoryRelationKind.Indexes, 1f, 2_200)
            }
        }
        check(parentStore.commit(0, MemoryStoreMutation(episodesToAdd = listOf(parentEpisode), nodesToAdd = parentNodes + parentTags, edgesToAdd = parentEdges)))
        val childNodes = listOf(
            context("c-0", "Builds take ten minutes on the reference machine with a warm cache", childEpisode, 6_000),
            context("c-1", "Gradle daemon reuse is the first thing to check when a build is slow", childEpisode, 6_001),
        )
        val supersedes = MemoryEdge(MemoryEdgeId("sup-p4"), MemoryNodeId("c-0"), MemoryNodeId("p-4"), MemoryRelationKind.Supersedes, 1f, 6_100)
        check(childStore.commit(0, MemoryStoreMutation(episodesToAdd = listOf(childEpisode), nodesToAdd = childNodes, edgesToAdd = listOf(supersedes))))
        val lineage = LineageMemoryStore("child", childStore) { listOf(parentStore) }

        fun assertSame(label: String, kotlin: List<MemoryRecallHit>, rust: List<MemoryRecallHit>) {
            assertEquals(kotlin.map { it.node.id }, rust.map { it.node.id }, "hits of $label")
            kotlin.zip(rust).forEach { (k, r) ->
                assertEquals(k.score, r.score, 1e-5f, "score of ${r.node.id.value} for $label")
                assertEquals(k.node, r.node)
                assertEquals(k.conflicts.map { it.id }, r.conflicts.map { it.id }, "conflicts of ${r.node.id.value} for $label")
                assertEquals(k.deliberations.map { it.id }, r.deliberations.map { it.id })
                assertEquals(k.outline.map { it.id }, r.outline.map { it.id })
                assertEquals(k.pairSummaries.map { it.edgeId to it.summary.id }, r.pairSummaries.map { it.edgeId to it.summary.id })
                assertEquals(k.validUntilEpochMillis, r.validUntilEpochMillis)
            }
        }
        var compared = 0
        for (embedder in listOf<com.hereliesaz.geministrator.vector.TextEmbedder?>(null, MemoryVectorEmbedder())) {
            val graph = GraphMemoryTool(lineage, embedder = embedder)
            val native = NativeBackedMemoryTool(graph, lineage, embedder = embedder)
            val tag = if (embedder == null) "lexical" else "hashing"
            for (query in listOf(
                MemoryQuery("gradle build slow", resolution = MemoryResolution.Context),
                MemoryQuery("build cache shared between agents", resolution = MemoryResolution.Context, maxResults = 3),
                MemoryQuery("builds take", resolution = MemoryResolution.Context, includeConflicts = false),
                MemoryQuery("daemon", resolution = MemoryResolution.Tag),
                MemoryQuery("daemon", resolution = MemoryResolution.Context, projectId = "other"),
                MemoryQuery("gradle build cache shared between agents", resolution = MemoryResolution.Context, validAtEpochMillis = 5_500),
                MemoryQuery("nothing matches this at all", resolution = MemoryResolution.Context),
            )) {
                val kotlin = graph.grip(query).hits
                val rust = native.grip(query).hits
                assertSame("$tag ${query.text}", kotlin, rust)
                compared += kotlin.size
            }
            val tagQuery = MemoryTagQuery(listOf("gradle", "daemon"), resolution = MemoryResolution.Tag)
            assertSame("$tag tags", graph.grip(tagQuery).hits, native.grip(tagQuery).hits)
            for (node in listOf("tag-gradle", "p-1")) {
                for (resolution in listOf(MemoryResolution.Context, MemoryResolution.Tag)) {
                    assertSame("$tag expand $node $resolution", graph.expand(MemoryNodeId(node), resolution), native.expand(MemoryNodeId(node), resolution))
                }
            }
            for (term in listOf("gradle", "daemon", "nothing")) {
                assertEquals(graph.termFrequency(term), native.termFrequency(term), "frequency of $term ($tag)")
            }
        }
        assertTrue(compared >= 8, "only $compared hits were compared")
        assertFailsWith<com.hereliesaz.geministrator.NativeCoreUnavailable> {
            recallLineageNatively(listOf(java.io.File(parentStore.bankFilePath!!).parentFile.resolve("no-such-bank.db").absolutePath), MemoryQuery("x"), NativeRecallOptions())
        }
        parentStore.close()
        childStore.close()
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 5 of docs/RUST-MEMORY-SWITCHOVER.md: the consolidation entry points. Each runs the Rust pass and its Kotlin oracle over the same
    // data and compares what they would add. Not yet run: Gradle is not run for this change.
    // ---------------------------------------------------------------------------------------------------------------------------------

    /** Two batches add the same records: the same sections, memories and links (order aside), floats within 1e-6. */
    private fun assertBatchesAgree(label: String, kotlin: MemoryMutationBatch, rust: MemoryMutationBatch) {
        assertEquals(kotlin.sectionsToAdd.sortedBy { it.id.value }, rust.sectionsToAdd.sortedBy { it.id.value }, "$label: sections")
        val kn = kotlin.nodesToAdd.sortedBy { it.id.value }
        val rn = rust.nodesToAdd.sortedBy { it.id.value }
        assertEquals(kn.map { it.copy(salience = 0f, confidence = 0f) }, rn.map { it.copy(salience = 0f, confidence = 0f) }, "$label: memories")
        kn.zip(rn).forEach { (k, r) ->
            assertEquals(k.salience, r.salience, 1e-6f, "$label: salience of ${k.id.value}")
            assertEquals(k.confidence, r.confidence, 1e-6f, "$label: confidence of ${k.id.value}")
        }
        val ke = kotlin.edgesToAdd.sortedBy { it.id.value }
        val re = rust.edgesToAdd.sortedBy { it.id.value }
        assertEquals(ke.map { it.copy(weight = 0f) }, re.map { it.copy(weight = 0f) }, "$label: links")
        ke.zip(re).forEach { (k, r) -> assertEquals(k.weight, r.weight, 1e-6f, "$label: weight of ${k.id.value}") }
    }

    private fun workItem(id: String, kind: String, text: String, extra: Map<String, String> = emptyMap()) = MemoryWorkItem(
        id = id,
        kind = kind,
        text = text,
        metadata = mapOf("salience" to "0.5", "confidence" to "1.0", "sourceEpisodeIds" to "e1", "sourceSectionIds" to "") + extra,
    )

    private fun workPacket(stage: MemoryConsolidationStage, items: List<MemoryWorkItem>) = MemoryWorkPacket(
        queueId = MemoryQueueId("q"),
        episodeId = MemoryEpisodeId("e1"),
        stage = stage,
        packetKey = "k",
        items = items,
        instruction = "",
    )

    /**
     * The deterministic clerks over the same packets: [consolidateClerkNatively] against `ProgrammaticMemoryClerks`. The taggers and the
     * salience filter are left out: Kotlin's read the language resources when they load and Rust's run without them.
     */
    @Test
    fun theNativeClerksWriteWhatTheKotlinClerksWrite() = runBlocking {
        NativeCore.require()
        val now = 9L
        val texts = listOf(
            "Gradle builds are slow because the daemon restarts on every change to the build script. Keeper preferences are stored per project.",
            "The Gradle daemon keeps compiled classes warm so a second build is faster. Compile times fall when the build cache is shared.",
        )
        val cases = listOf(
            MemoryMicroAgentRole.Sectioner to workPacket(
                MemoryConsolidationStage.Sectioning,
                texts.mapIndexed { i, t -> workItem("e1:chunk:$i", "source:Message", t, mapOf("ordinal" to "$i", "label" to "user")) },
            ),
            MemoryMicroAgentRole.PhraseSynthesizer to workPacket(
                MemoryConsolidationStage.Phrases,
                texts.mapIndexed { i, t -> workItem("sec-$i", "section", t) },
            ),
            MemoryMicroAgentRole.SummarySynthesizer to workPacket(
                MemoryConsolidationStage.Summaries,
                texts.mapIndexed { i, t -> workItem("ctx-$i", "node:Context", t) },
            ),
            MemoryMicroAgentRole.CategoryClassifier to workPacket(
                MemoryConsolidationStage.Categories,
                texts.mapIndexed { i, t -> workItem("sum-$i", "node:Summary", t) },
            ),
            MemoryMicroAgentRole.AssociationLinker to workPacket(
                MemoryConsolidationStage.Associations,
                texts.mapIndexed { i, t -> workItem("ctx-$i", "node:Context", t) },
            ),
            MemoryMicroAgentRole.CondensationRewriter to workPacket(
                MemoryConsolidationStage.Condensation,
                listOf(
                    workItem("ctx-a", "node:Context", "The build failed after the latest commit on the CI runner."),
                    workItem("ctx-b", "node:Context", "The build failed after the latest commit on the CI runner."),
                ),
            ),
        )
        var written = 0
        for ((role, packet) in cases) {
            val kotlin = ProgrammaticMemoryClerks.forRole(role) { now }.process(packet)
            val rust = assertNotNull(consolidateClerkNatively(role, packet, now))
            assertBatchesAgree("clerk $role", kotlin, rust)
            written += kotlin.size
        }
        assertTrue(written >= 6, "the clerks wrote only $written records between them")
    }

    /**
     * The chain's centroid engine: Kotlin embeds the paragraphs Rust names (a fixed stand-in embedder here, so both sides see the same floats) and
     * Rust ranks them as `MemorySummarizerChain` does with an embedder. The pair summary and the engine that wrote it are the Kotlin pass's.
     */
    @Test
    fun theNativePairSummariesRankWithTheVectorsKotlinEmbeds() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-pairs", ".db").apply { delete(); deleteOnExit() }
        val store = desktopSqlMemoryStore(file)
        fun body(topic: String) = (0 until 6).joinToString("\n\n") { i ->
            "The $topic stage $i reported that the runner finished step number $i after ${10 + i * 7} seconds and nothing else changed."
        }
        fun context(id: String, text: String, at: Long, salience: Float) = MemoryNode(
            id = MemoryNodeId(id), kind = MemoryNodeKind.Context, text = text, sourceEpisodeIds = setOf(MemoryEpisodeId("e1")),
            salience = salience, createdAtEpochMillis = at,
        )
        val episode = MemoryEpisode(MemoryEpisodeId("e1"), "s", projectId = "p", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1)
        val link = MemoryEdge(MemoryEdgeId("l"), MemoryNodeId("a"), MemoryNodeId("b"), MemoryRelationKind.SimilarTo, 0.9f, 20)
        assertTrue(
            store.commit(
                0,
                MemoryStoreMutation(
                    episodesToAdd = listOf(episode),
                    nodesToAdd = listOf(context("a", body("build"), 10, 0.8f), context("b", body("deploy"), 11, 0.5f)),
                    edgesToAdd = listOf(link),
                ),
            ),
        )
        val embed = MemoryTextEmbedder { texts -> texts.map { t -> List(4) { d -> (t.sumOf { it.code * (d + 3) } % 2001) / 1000f - 1f } } }
        val path = file.absolutePath
        val snapshot = store.read()
        val chain = MemorySummarizerChain(embedder = embed)
        val kotlin = MemoryPairSummaries.summaryFor(snapshot, MemoryPairSummaries.pending(snapshot).first(), 600, chain)
        val texts = assertNotNull(pairSummaryTextsNatively(path, 600, 8))
        assertTrue(texts.isNotEmpty(), "two long memories need an engine")
        assertEquals(texts.distinct(), texts, "each paragraph once")
        val rust = assertNotNull(consolidatePairSummariesNatively(path, 600, 8, texts, embed.embed(texts)))
        assertTrue("centroid" in chain.metrics.byEngine, "the Kotlin pass used the centroid engine: ${chain.metrics.byEngine}")
        fun MemoryNode.untimed() = copy(metadata = metadata - SUMMARY_MILLIS)
        assertBatchesAgree(
            "pair summary with the centroid engine",
            MemoryMutationBatch(nodesToAdd = listOf(kotlin.untimed())),
            MemoryMutationBatch(nodesToAdd = rust.nodesToAdd.map { it.untimed() }),
        )
        // Written through the layer's own entry point, the pass commits what Rust returned.
        assertEquals(1, MemoryPairSummaries.stepOnBank(store, 600, MemorySummarizerChain(embedder = embed)))
        assertEquals(0, MemoryPairSummaries.stepOnBank(store, 700, MemorySummarizerChain(embedder = embed)), "nothing is pending now")
    }

    private fun contrastBank(file: java.io.File) = runBlocking {
        val store = desktopSqlMemoryStore(file)
        val episodes = listOf(
            MemoryEpisode(MemoryEpisodeId("e1"), "s", projectId = "p", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 100),
            MemoryEpisode(MemoryEpisodeId("e2"), "s", projectId = "p", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 200),
        )
        fun context(id: String, text: String, episode: String, at: Long) = MemoryNode(
            id = MemoryNodeId(id), kind = MemoryNodeKind.Context, text = text, sourceEpisodeIds = setOf(MemoryEpisodeId(episode)), createdAtEpochMillis = at,
        )
        val remarks = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india")
        val nodes = listOf(
            context("c1", "The service port is 8080 on the staging server.", "e1", 10),
            context("c2", "The service port is 9090 on the staging server.", "e2", 11),
        ) + remarks.mapIndexed { i, r ->
            context("c${i + 3}", "Nightly builds run on the shared runner after midnight, remark $r.", if (i % 2 == 0) "e1" else "e2", 20L + i)
        }
        fun similar(id: String, a: String, b: String, at: Long) = MemoryEdge(MemoryEdgeId(id), MemoryNodeId(a), MemoryNodeId(b), MemoryRelationKind.SimilarTo, 0.9f, at)
        val edges = (3..10).map { similar("s$it", "c$it", "c${it + 1}", 30L + it) } + similar("s3-5", "c3", "c5", 50)
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes, edgesToAdd = edges)))
        store
    }

    /** The contrast step, pair summaries and condensation clusters over a bank file Kotlin wrote, against their Kotlin oracles. */
    @Test
    fun theNativeContrastPairSummaryAndCondensationPassesAgreeWithTheKotlinOnes() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-consolidate", ".db").apply { delete(); deleteOnExit() }
        val store = contrastBank(file)
        val snapshot = store.read()
        val path = file.absolutePath

        // Contrast and variants.
        val kotlinContrast = MemoryVariantRegister.mutationFor(snapshot, MemoryEpisodeId("e2"), 500)
        val rustContrast = assertNotNull(consolidateContrastNatively(path, MemoryEpisodeId("e2"), 500))
        assertTrue(kotlinContrast.nodesToAdd.isNotEmpty(), "the two ports should contrast")
        assertBatchesAgree(
            "contrast",
            MemoryMutationBatch(kotlinContrast.sectionsToAdd, kotlinContrast.nodesToAdd, kotlinContrast.edgesToAdd),
            rustContrast,
        )

        // Pair summaries: the oldest two links. Only the time the summarizer took is left out; it is a stopwatch.
        val chain = MemorySummarizerChain()
        val kotlinPairs = MemoryPairSummaries.pending(snapshot).take(2).map { MemoryPairSummaries.summaryFor(snapshot, it, 600, chain) }
        val rustPairs = assertNotNull(consolidatePairSummariesNatively(path, 600, 2, emptyList(), emptyList()))
        assertEquals(2, kotlinPairs.size)
        fun MemoryNode.untimed() = copy(metadata = metadata - SUMMARY_MILLIS)
        assertBatchesAgree(
            "pair summaries",
            MemoryMutationBatch(nodesToAdd = kotlinPairs.map { it.untimed() }),
            MemoryMutationBatch(nodesToAdd = rustPairs.nodesToAdd.map { it.untimed() }),
        )

        // Condensation: the ordinary cluster the Kotlin search offers is the one Rust offers.
        val policy = MemoryConsolidationPolicy()
        val kotlinClusters = snapshot.condensationClustersWhole(policy, emptySet(), "p").map { c -> c.map { it.id } }.toList()
        val plans = assertNotNull(consolidateCondensationPlansNatively(path, MemoryEpisodeId("e1"), emptySet(), "p", 700))
        val rustClusters = plans.filter { it.kind == NativeFoldKind.Cluster }.map { it.memberIds }
        assertTrue(kotlinClusters.isNotEmpty(), "nine similar memories should offer a cluster")
        assertEquals(kotlinClusters, rustClusters)
        assertEquals(kotlinClusters, assertNotNull(consolidateCondensationClustersNatively(path, emptySet(), "p", false)))
        assertEquals(
            snapshot.condensationClustersWhole(policy, emptySet(), "p", newestSettles = true).map { c -> c.map { it.id } }.toList(),
            assertNotNull(consolidateCondensationClustersNatively(path, emptySet(), "p", true)),
        )

        // The size-budget fold: a version too long for its sources is fitted by the same rule.
        val sources = rustClusters.first()
        val long = "Nightly builds run on the shared runner after midnight. ".repeat(12).trim()
        val version = MemoryNode(
            id = MemoryNodeId("v"), kind = MemoryNodeKind.Context, text = long, sourceEpisodeIds = setOf(MemoryEpisodeId("e1")), createdAtEpochMillis = 700,
        )
        val fitted = MemoryRewrite.fit(snapshot, long, sources)
        val rust = assertNotNull(consolidateFitCondensationNatively(path, sources, MemoryMutationBatch(nodesToAdd = listOf(version))))
        val fittedNode = rust.nodesToAdd.first { it.id == version.id }
        assertEquals(fitted.text, fittedNode.text)
        assertTrue(fittedNode.text.length < long.length, "the version did not shrink")
        val wantMetadata = MemoryRewrite.versionMetadata(snapshot, sources)
        wantMetadata.forEach { (key, value) -> assertEquals(value, fittedNode.metadata[key], "metadata $key") }
        val spill = MemoryRewrite.spillFor(version.copy(text = fitted.text), fitted.dropped)
        assertEquals(spill?.first?.id, rust.nodesToAdd.firstOrNull { it.id != version.id }?.id)
        assertEquals(
            sources.map { MemoryEdgeId("v:supersedes:${it.value}") }.toSet(),
            rust.edgesToAdd.filter { it.relation == MemoryRelationKind.Supersedes }.map { it.id }.toSet(),
        )
        assertFailsWith<NativeCoreUnavailable> { consolidateContrastNatively(java.io.File(file.parentFile, "no-such-bank.db").absolutePath, MemoryEpisodeId("e1"), 1) }
        store.close()
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6, second step: habit formation, sequences and the offer. Not yet run: Gradle is not run for this change.
    // ---------------------------------------------------------------------------------------------------------------------------------

    private fun habitReceipt(
        run: String,
        at: Long,
        operation: String = "github-action:ci.yml",
        phase: ProcedureTracePhase = ProcedureTracePhase.Reconcile,
        outcome: ProcedureTraceOutcome = ProcedureTraceOutcome.Completed,
        verification: ProcedureTraceVerification = ProcedureTraceVerification.Unknown,
        executorKind: String = "GitHubAction",
        slots: List<ProcedureTraceSlot> = emptyList(),
        environment: String? = null,
        taskRun: String = "tr-$run",
    ) = ProcedureTrace(
        workflowId = run, projectId = "project", taskRunId = taskRun, taskDefinitionId = "build", attempt = 1,
        phase = phase, executorKind = executorKind, outcome = outcome, recordedAtEpochMillis = at, operation = operation,
        slots = slots, verification = verification, environment = environment,
    )

    private fun judgement(run: String, at: Long, verdict: ProcedureTraceVerification, executorKind: String = "GitHubAction") =
        habitReceipt(run, at, phase = ProcedureTracePhase.Verification, verification = verdict, executorKind = executorKind)

    /**
     * A history that exercises most of what formation counts: slots that vary, a failure, a flag of each writer, a reviewer approving
     * and then turning a use back (a decline), the keeper declining the approval task, more uses after it, a deliberation, an
     * override, and a second repository.
     */
    private fun habitHistory(): List<ProcedureTrace> {
        val ci = "github-action:ci.yml"
        val traces = mutableListOf<ProcedureTrace>()
        for ((i, branch) in listOf("main", "main", "dev", "main", "release").withIndex()) {
            val run = "r$i"
            traces += habitReceipt(
                run, 10L * (i + 1),
                outcome = if (i == 2) ProcedureTraceOutcome.Failed else ProcedureTraceOutcome.Completed,
                slots = listOf(ProcedureTraceSlot("branch", ProcedureParameterType.Identifier, branch)),
                environment = if (i == 4) "acme/other" else "acme/app",
            )
        }
        traces += judgement("r0", 100, ProcedureTraceVerification.Verified)
        traces += judgement("r1", 101, ProcedureTraceVerification.Verified)
        traces += judgement("r3", 102, ProcedureTraceVerification.Rejected)
        traces += judgement("gate", 103, ProcedureTraceVerification.Rejected, executorKind = HabitFormation.KEEPER_DECLINE_KIND)
        traces += habitReceipt("r5", 110, slots = listOf(ProcedureTraceSlot("branch", ProcedureParameterType.Identifier, "main")))
        traces += judgement("r5", 111, ProcedureTraceVerification.Verified)
        for (source in ProcedureFlagSource.entries) {
            traces += ProcedureTrace(
                workflowId = "flag-${source.name}", projectId = "project", taskRunId = "flag-tr-${source.name}", taskDefinitionId = "habit-flag", attempt = 0,
                phase = ProcedureTracePhase.Flag, executorKind = "Flag", outcome = ProcedureTraceOutcome.Running, recordedAtEpochMillis = 120L + source.ordinal,
                operation = ci, flag = ProcedureTraceFlag(source, "keeper", "Watch the ${source.name} branch"),
            )
        }
        traces += ProcedureTrace(
            workflowId = "w-d", projectId = "project", taskRunId = "deliberation", taskDefinitionId = "habit-deliberation", attempt = 0,
            phase = ProcedureTracePhase.Deliberation, executorKind = "Deliberation", outcome = ProcedureTraceOutcome.Running, recordedAtEpochMillis = 130,
            operation = "github-action:deploy.yml",
            deliberation = ProcedureTraceDeliberation(
                ProcedureDeliberationOutcome.Overrides, "keeper", "It deploys to the wrong stage.", "Use the staged deploy", ci,
            ),
        )
        for ((i, run) in listOf("d0", "d1", "d2").withIndex()) {
            traces += habitReceipt(run, 140L + i, operation = "github-action:deploy.yml")
        }
        // Two steps done in the same order in three runs: a sequence.
        for ((i, run) in listOf("s0", "s1", "s2").withIndex()) {
            traces += habitReceipt(run, 200L + 10 * i, operation = "github-action:lint.yml", taskRun = "$run-a")
            traces += habitReceipt(run, 201L + 10 * i, operation = "github-action:package.yml", taskRun = "$run-b")
        }
        return traces
    }

    /** Rust and the Kotlin oracle form the same habits and sequences from the same receipts, at the default thresholds and at others. */
    @Test
    fun theNativeFormationFormsWhatTheKotlinFormationForms() {
        NativeCore.require()
        val traces = habitHistory()
        for (settings in listOf(HabitSettings(), HabitSettings(offerAtUses = 2, controlledPassesToConsolidate = 5), HabitSettings(1, 1))) {
            val kotlin = HabitFormation.form(traces, settings)
            assertTrue(kotlin.size >= 3, "the history should form several habits, got ${kotlin.size}")
            assertEquals(kotlin, assertNotNull(formHabitsNatively(traces, settings)), "habits at $settings")
            assertEquals(HabitSequences.form(traces, settings), assertNotNull(formSequencesNatively(traces, settings)), "sequences at $settings")
        }
        assertEquals(emptyList(), assertNotNull(formHabitsNatively(emptyList())))
        assertFailsWith<IllegalArgumentException> { HabitSettings(0, 3) }
    }

    /**
     * A decline restarts the count and never disqualifies for good: after a reviewer turns a use back, the earlier approvals are history,
     * the verified count is zero, and approvals after it count again. Rust and the Kotlin oracle agree at each step.
     */
    @Test
    fun aDeclineRestartsTheCountNatively() {
        NativeCore.require()
        val ci = "github-action:ci.yml"
        val traces = mutableListOf<ProcedureTrace>()
        for (i in 1..3) traces += habitReceipt("u$i", 10L * i)
        traces += judgement("u1", 40, ProcedureTraceVerification.Verified)
        traces += judgement("u2", 41, ProcedureTraceVerification.Verified)
        fun check(label: String): FormedHabit {
            val kotlin = HabitFormation.form(traces).single { it.operation == ci }
            assertEquals(kotlin, assertNotNull(formHabitsNatively(traces)).single { it.operation == ci }, label)
            return kotlin
        }
        assertEquals(2, check("approved").verifiedUses)
        traces += judgement("u3", 50, ProcedureTraceVerification.Rejected)
        val declined = check("declined")
        assertEquals(0, declined.verifiedUses)
        assertEquals(2, declined.verifiedUsesBeforeDecline)
        assertEquals(50L, declined.lastDeclineAtEpochMillis)
        assertTrue(declined.offered, "a decline never disqualifies for good")
        traces += habitReceipt("u4", 60)
        traces += judgement("u4", 61, ProcedureTraceVerification.Verified)
        assertEquals(1, check("approved again").verifiedUses)
        // The keeper declining the habit's approval task is a decline too.
        traces += judgement("gate", 70, ProcedureTraceVerification.Rejected, executorKind = HabitFormation.KEEPER_DECLINE_KIND)
        val keeper = check("keeper declined")
        assertEquals(0, keeper.verifiedUses)
        assertEquals(1, keeper.keeperDeclines)
    }

    /** The offer text, and each habit's description, are the same text from both, for tasks that match, do not match, and match a sequence. */
    @Test
    fun theNativeOfferWritesWhatTheKotlinOfferWrites() {
        NativeCore.require()
        val traces = habitHistory()
        val now = 10_000L
        val habits = HabitFormation.form(traces)
        val sequences = HabitSequences.form(traces)
        var offered = 0
        for (objective in listOf("run the ci checks", "deploy to production", "lint and package it", "paint a fence", "")) {
            val kotlin = HabitOffers.offerText(habits, sequences, objective, now)
            assertEquals(NativeOfferText(kotlin), assertNotNull(habitOfferTextNatively(traces, objective, now)), "offer for \"$objective\"")
            if (kotlin != null) offered++
        }
        assertTrue(offered >= 2, "only $offered objectives were offered anything")
        assertEquals(habits.map { HabitOffers.describe(it, now) }, assertNotNull(describeHabitsNatively(traces, now)))
        // A bad threshold is what Kotlin's HabitSettings refuses: an invalid argument, not an unavailable core.
        assertFailsWith<IllegalArgumentException> { HabitSettings(0, 1) }
    }

    /**
     * Slice 3 of docs/RUST-MEMORY-SWITCHOVER.md. A bank file Kotlin wrote (the real [desktopSqlMemoryStore]) is read whole and incrementally by Rust
     * ([readBankNatively], [readBankSinceNatively]) and by the store's own driver ([SqlMemoryStore.read], [SqlMemoryStore.readSince], the oracle): the same
     * snapshot, record for record, in every case: an empty bank, a bank that has not moved, one that has grown, and a snapshot of another bank (not a prefix, so read whole).
     * Not yet run: Gradle is not run for this change.
     */
    @Test
    fun wholeBankReadsAgreeWithTheKotlinRead() = runBlocking {
        NativeCore.require()
        fun bankFile() = java.io.File.createTempFile("aive-native-bank-read", ".db").apply { delete(); deleteOnExit() }
        val file = bankFile()
        val store = desktopSqlMemoryStore(file)
        val json = SettingsMemoryStore.defaultJson
        fun rust(path: java.io.File, previous: MemorySnapshot? = null) = snapshotOfNativeRows(
            json, checkNotNull(if (previous == null) readBankNatively(path.absolutePath) else readBankSinceNatively(path.absolutePath, previous)), previous,
        )
        assertEquals(store.read(), rust(file), "an empty bank")
        val episode = MemoryEpisode(MemoryEpisodeId("ep-1"), "s", projectId = "p1", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1_000)
        fun node(prefix: String, i: Int) = MemoryNode(
            id = MemoryNodeId("$prefix-$i"), kind = MemoryNodeKind.Context, text = "memory number $i about the daemon and the cache",
            sourceEpisodeIds = setOf(episode.id), salience = 0.3f + 0.01f * i, confidence = 0.9f, createdAtEpochMillis = 2_000L + i,
        )
        fun chain(prefix: String, from: Int, until: Int) = (from until until).map { i ->
            MemoryEdge(MemoryEdgeId("$prefix-e-$i"), MemoryNodeId("$prefix-$i"), MemoryNodeId("$prefix-${i - 1}"), MemoryRelationKind.AssociatedWith, 0.5f, 3_000L + i)
        }
        val queued = MemoryQueueEntry(MemoryQueueId("q-1"), 1, episode.id, createdAtEpochMillis = 1_500)
        assertTrue(
            store.commit(
                0,
                MemoryStoreMutation(
                    episodesToAdd = listOf(episode),
                    nodesToAdd = (0 until 30).map { node("n", it) },
                    edgesToAdd = chain("n", 1, 30),
                    queueUpserts = listOf(queued),
                    condensationDeclinesToAdd = listOf("n-1|n-2"),
                ),
            ),
        )
        val first = rust(file)
        assertEquals(store.read(), first, "a whole read")
        assertEquals(30, first.nodes.size)
        assertSame(first, rust(file, first), "a bank that has not moved is the earlier read itself")
        assertTrue(
            store.commit(
                first.revision,
                MemoryStoreMutation(
                    nodesToAdd = (30 until 35).map { node("n", it) },
                    edgesToAdd = chain("n", 30, 35),
                    queueUpserts = listOf(queued.copy(status = MemoryQueueStatus.Complete)),
                ),
            ),
        )
        val second = rust(file, first)
        assertEquals(store.read(), second, "an incremental read")
        assertEquals(store.readSince(first), second)
        assertEquals(35, second.nodes.size)
        assertSame(first.nodes[0], second.nodes[0], "the records the earlier read holds are shared, not decoded again")
        assertEquals(MemoryQueueStatus.Complete, second.queue.single().status, "the queue changes in place and is read fresh")
        // A snapshot of another bank is not a prefix of this one: it is read whole.
        val other = desktopSqlMemoryStore(bankFile())
        assertTrue(other.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode), nodesToAdd = (0 until 10).map { node("o", it) })))
        val foreign = other.read()
        assertEquals(store.read(), rust(file, foreign), "an earlier read of another bank")
        assertFailsWith<NativeCoreUnavailable> { readBankNatively(java.io.File(file.parentFile, "no-such-bank.db").absolutePath) }
        store.close()
        other.close()
    }

    /**
     * Slice 4 of docs/RUST-MEMORY-SWITCHOVER.md. The same commits go to the Kotlin [desktopSqlMemoryStore] (the oracle) and to the bank Rust owns
     * ([desktopMemoryBank]); every answer the store gives (whole and incremental reads, each keyed read, the vectors, the refusals) comes back the
     * same, and the file each wrote is opened by the other (the migration-free cut: nothing is converted). Not yet run: Gradle is not run for this change.
     */
    @Test
    fun theRustOwnedBankAgreesWithTheKotlinStoreAndOpensItsFile() = runBlocking {
        NativeCore.require()
        fun bankFile() = java.io.File.createTempFile("aive-native-owned", ".db").apply { delete(); deleteOnExit() }
        val kotlinFile = bankFile()
        val rustFile = bankFile()
        val kotlin = desktopSqlMemoryStore(kotlinFile, allowExternalReferences = true)
        val rust = desktopMemoryBank(rustFile, allowExternalReferences = true)
        val e1 = MemoryEpisode(MemoryEpisodeId("ep-1"), "session-a", projectId = "p1", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1_000)
        val e2 = MemoryEpisode(MemoryEpisodeId("ep-2"), "session-b", projectId = "p2", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 5_000)
        val section = MemorySection(MemorySectionId("sec-1"), e1.id, emptySet(), 0, "the first section of the first episode")
        fun node(id: String, kind: MemoryNodeKind, text: String, episode: MemoryEpisode, at: Long, metadata: Map<String, String> = emptyMap()) = MemoryNode(
            id = MemoryNodeId(id), kind = kind, text = text, sourceEpisodeIds = setOf(episode.id), sourceSectionIds = if (episode == e1 && kind == MemoryNodeKind.Context) setOf(section.id) else emptySet(),
            salience = 0.2f + (at % 7) * 0.1f, confidence = 0.8f, createdAtEpochMillis = at, metadata = metadata,
        )
        val first = MemoryStoreMutation(
            episodesToAdd = listOf(e1),
            sectionsToAdd = listOf(section),
            nodesToAdd = listOf(
                node("c-1", MemoryNodeKind.Context, "Gradle builds are slow because the daemon restarts on every change", e1, 2_000),
                node("c-2", MemoryNodeKind.Context, "The daemon keeps compiled classes warm so a second build is faster", e1, 2_001),
                node("c-3", MemoryNodeKind.Context, "Keeper preferences stay on the device and never leave it", e1, 2_002),
                node("t-gradle", MemoryNodeKind.NounTag, "gradle", e1, 2_100, mapOf("aliases" to "build tool")),
                node("t-daemon", MemoryNodeKind.NounTag, "daemon", e1, 2_101),
            ),
            edgesToAdd = listOf(
                MemoryEdge(MemoryEdgeId("i-1"), MemoryNodeId("t-gradle"), MemoryNodeId("c-1"), MemoryRelationKind.Indexes, 1f, 2_200),
                MemoryEdge(MemoryEdgeId("i-2"), MemoryNodeId("t-daemon"), MemoryNodeId("c-1"), MemoryRelationKind.Indexes, 0.9f, 2_201),
                MemoryEdge(MemoryEdgeId("i-3"), MemoryNodeId("t-daemon"), MemoryNodeId("c-2"), MemoryRelationKind.Indexes, 0.5f, 2_202),
            ),
            queueUpserts = listOf(MemoryQueueEntry(MemoryQueueId("q-1"), 1, e1.id, createdAtEpochMillis = 1_500)),
            condensationDeclinesToAdd = listOf("c-1|c-2"),
        )
        val second = MemoryStoreMutation(
            episodesToAdd = listOf(e2),
            nodesToAdd = listOf(node("c-4", MemoryNodeKind.Context, "Warm cache builds take ten minutes", e2, 6_000)),
            edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("s-1"), MemoryNodeId("c-4"), MemoryNodeId("c-1"), MemoryRelationKind.Supersedes, 1f, 6_100)),
            queueUpserts = listOf(
                MemoryQueueEntry(MemoryQueueId("q-1"), 1, e1.id, status = MemoryQueueStatus.Complete, createdAtEpochMillis = 1_500),
                MemoryQueueEntry(MemoryQueueId("q-2"), 2, e2.id, createdAtEpochMillis = 5_500),
            ),
        )
        assertEquals(kotlin.read(), rust.read(), "an empty bank")
        assertTrue(kotlin.commit(0, first))
        assertTrue(rust.commit(0, first))
        val afterFirst = rust.read()
        assertEquals(kotlin.read(), afterFirst)
        assertEquals(kotlin.commit(0, second), rust.commit(0, second), "a stale revision is false on both")
        assertTrue(kotlin.commit(1, second))
        assertTrue(rust.commit(1, second))
        val whole = rust.read()
        assertEquals(kotlin.read(), whole)
        assertEquals(kotlin.readSince(afterFirst), rust.readSince(afterFirst), "an incremental read")
        assertSame(whole, rust.readSince(whole), "a bank that has not moved is the earlier read itself")
        assertEquals(kotlin.revision(), rust.revision())
        // The refusals: a duplicate, a link to nowhere, and the rewrite rule are IllegalArgumentException, and nothing is written.
        val duplicate = MemoryStoreMutation(nodesToAdd = listOf(node("c-1", MemoryNodeKind.Context, "again", e1, 7_000)))
        assertFailsWith<IllegalArgumentException> { kotlin.commit(2, duplicate) }
        assertFailsWith<IllegalArgumentException> { rust.commit(2, duplicate) }
        val dangling = MemoryStoreMutation(edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("d-1"), MemoryNodeId("c-1"), MemoryNodeId("nowhere"), MemoryRelationKind.SimilarTo, 1f, 7_001)))
        val strict = desktopSqlMemoryStore(bankFile())
        assertFailsWith<IllegalArgumentException> { strict.commit(0, dangling) }
        assertFailsWith<IllegalArgumentException> { desktopMemoryBank(bankFile()).commit(0, dangling) }
        assertEquals(2, rust.revision())

        val ids = listOf(MemoryNodeId("c-1"), MemoryNodeId("c-3"), MemoryNodeId("missing"), MemoryNodeId("t-daemon"))
        assertEquals(kotlin.nodesByIds(ids).toSet(), rust.nodesByIds(ids).toSet())
        assertEquals(emptyList(), rust.nodesByIds(emptyList()))
        assertEquals(kotlin.edgesTouching(MemoryNodeId("c-1"), 10), rust.edgesTouching(MemoryNodeId("c-1"), 10))
        assertEquals(kotlin.edgesTouching(MemoryNodeId("c-1"), 1), rust.edgesTouching(MemoryNodeId("c-1"), 1))
        assertEquals(kotlin.candidatesByTerms(listOf("gradle", "daemon", "warm"), 5), rust.candidatesByTerms(listOf("gradle", "daemon", "warm"), 5))
        assertEquals(
            kotlin.relatedCandidates(listOf("keeper"), listOf(MemoryNodeId("c-2"))),
            rust.relatedCandidates(listOf("keeper"), listOf(MemoryNodeId("c-2"))),
        )
        val kinds = setOf(MemoryNodeKind.Context, MemoryNodeKind.NounTag)
        assertEquals(kotlin.nodesInEpisode(e1.id, kinds), rust.nodesInEpisode(e1.id, kinds))
        assertEquals(kotlin.edgesOfRelation(MemoryRelationKind.Indexes, 0f), rust.edgesOfRelation(MemoryRelationKind.Indexes, 0f))
        assertEquals(kotlin.edgesOfRelation(MemoryRelationKind.Indexes, 0.8f), rust.edgesOfRelation(MemoryRelationKind.Indexes, 0.8f))
        assertEquals(
            kotlin.edgesOfRelationTouching(MemoryRelationKind.Indexes, listOf(MemoryNodeId("c-2"))).toSet(),
            rust.edgesOfRelationTouching(MemoryRelationKind.Indexes, listOf(MemoryNodeId("c-2"))).toSet(),
        )
        assertEquals(kotlin.supersededAmong(ids), rust.supersededAmong(ids))
        assertEquals(setOf(MemoryNodeId("c-1")), rust.supersededAmong(ids))
        assertEquals(kotlin.sectionsByIds(listOf(section.id)), rust.sectionsByIds(listOf(section.id)))
        assertEquals(kotlin.episodesByIds(listOf(e1.id, e2.id)), rust.episodesByIds(listOf(e1.id, e2.id)))
        assertEquals(kotlin.episodesBySource("session-b"), rust.episodesBySource("session-b"))
        for (status in MemoryQueueStatus.values()) assertEquals(kotlin.queueEntries(status), rust.queueEntries(status), "queue $status")
        assertEquals(kotlin.firstNodeId(), rust.firstNodeId())
        assertEquals(kotlin.episodeIds(), rust.episodeIds())
        assertEquals(kotlin.episodeIdsAfter(1, e1.id), rust.episodeIdsAfter(1, e1.id))
        assertEquals(kotlin.episodeIdsAfter(1, e2.id), rust.episodeIdsAfter(1, e2.id))
        assertEquals(kotlin.episodeIdsAfter(0, null), rust.episodeIdsAfter(0, null))
        assertEquals(kotlin.memoryCount(), rust.memoryCount())
        for (term in listOf("gradle", "daemon", "nothing")) assertEquals(kotlin.termMemoryCount(term), rust.termMemoryCount(term), "term $term")
        assertEquals(kotlin.recentClerkNodes(3, 1), rust.recentClerkNodes(3, 1))
        assertEquals(kotlin.supportsKeyedRecall, rust.supportsKeyedRecall)

        // The vectors: saved, listed, fetched and counted as missing the same.
        val space = "toy@1/3"
        assertEquals(kotlin.clerkNodesWithoutVectors(space, 100), rust.clerkNodesWithoutVectors(space, 100))
        val saved = listOf("c-1", "c-2", "t-gradle").mapIndexed { i, id -> StoredVector(id, "text $id".hashCode(), floatArrayOf(i + 0.5f, -1f, 0.25f)) }
        kotlin.vectors!!.save(space, saved)
        rust.vectors!!.save(space, saved)
        suspend fun MemoryVectorStore.listed(): List<Triple<String, Int, List<Float>>> {
            val out = ArrayList<Triple<String, Int, List<Float>>>()
            load(space) { id, hash, v -> out.add(Triple(id, hash, v.toList())) }
            return out
        }
        assertEquals(kotlin.vectors!!.listed(), rust.vectors!!.listed())
        assertEquals(3, rust.vectors!!.listed().size)
        assertEquals(
            kotlin.vectors!!.fetchHashed(space, listOf("c-1", "t-gradle", "missing")).mapValues { it.value.textHash to it.value.vector.toList() },
            rust.vectors!!.fetchHashed(space, listOf("c-1", "t-gradle", "missing")).mapValues { it.value.textHash to it.value.vector.toList() },
        )
        assertEquals(kotlin.vectors!!.fetch(space, listOf("c-2")).mapValues { it.value.toList() }, rust.vectors!!.fetch(space, listOf("c-2")).mapValues { it.value.toList() })
        assertEquals(kotlin.clerkNodesWithoutVectors(space, 100), rust.clerkNodesWithoutVectors(space, 100))

        // The migration-free cut: each file is opened by the other, and what one wrote the other reads as it was.
        val kotlinSnapshot = kotlin.read()
        kotlin.close()
        rust.close()
        val rustOnKotlinFile = desktopMemoryBank(kotlinFile, allowExternalReferences = true)
        assertEquals(kotlinSnapshot, rustOnKotlinFile.read(), "Rust opens the file Kotlin wrote")
        val third = MemoryStoreMutation(nodesToAdd = listOf(node("c-5", MemoryNodeKind.Context, "written by Rust into a Kotlin file", e2, 8_000)))
        assertTrue(rustOnKotlinFile.commit(2, third))
        rustOnKotlinFile.close()
        val kotlinOnRustFile = desktopSqlMemoryStore(rustFile, allowExternalReferences = true)
        assertEquals(whole, kotlinOnRustFile.read(), "Kotlin opens the file Rust wrote")
        assertTrue(kotlinOnRustFile.commit(2, third))
        kotlinOnRustFile.close()
        val kotlinAgain = desktopSqlMemoryStore(kotlinFile, allowExternalReferences = true)
        assertEquals("c-5", kotlinAgain.read().nodes.last().id.value, "Kotlin reads what Rust added to its file")
        kotlinAgain.close()
        strict.close()
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6, third step: replay templates, the ledger's edits, the planner and ledger-driven eligibility. Not yet run: Gradle is not run for
    // this change.
    // ---------------------------------------------------------------------------------------------------------------------------------

    private fun replayRun(n: Int, issue: String, at: Long = 1000L + n) = ReplaySourceRun(
        workflowRunId = "w$n", taskRunId = "t$n", attempt = 1, roleId = "writer",
        inputs = ReplayInputs(
            objective = "Summarize ticket $issue for the weekly report",
            context = listOf(ReplayContextItem("ticket", "id: $issue")),
        ),
        artifactKind = "text",
        output = "Weekly report entry.\nTicket $issue was triaged by the on-call engineer, the fix was reviewed, and the customer was told on the " +
            "same day what had changed and what to watch for next week.\nThanks for reading.",
        promptTokens = 100, outputTokens = 60, atEpochMillis = at,
    )

    private val replayTickets = listOf(1 to "AB-1", 2 to "CD-22", 3 to "EF-333")

    /** The same runs make the same template (or the same rejection) in Rust and in [ReplayGeneralizer]. */
    @Test
    fun theNativeGeneralizerMakesWhatTheKotlinGeneralizerMakes() {
        NativeCore.require()
        val runs = replayTickets.map { (n, issue) -> replayRun(n, issue) }
        val kotlin = ReplayGeneralizer.generalize(runs, 3, 0.4)
        assertTrue(kotlin is ReplayGeneralization.Made, "the runs should make a template: $kotlin")
        assertEquals(kotlin, generalizeReplayNatively(runs, 3, 0.4))
        assertEquals(ReplayGeneralizer.generalize(runs.take(2), 3, 0.4), generalizeReplayNatively(runs.take(2), 3, 0.4))
        assertEquals(ReplayGeneralizer.generalize(runs, 3, 0.95), generalizeReplayNatively(runs, 3, 0.95))
    }

    /**
     * The same edits through [HabitReplayLedger] and through the native ledger call leave the same state at every step: sources and the
     * habit they make, a decline restarting the count, revoke and reinstate, a rollback (accepted or not), bounds that only narrow, a replay
     * and a miss recorded, and the keeper's continued-use approval and its revocation. The ledger text stays the host's.
     */
    @Test
    fun theNativeLedgerEditsAsTheKotlinLedgerDoes() {
        NativeCore.require()
        var kotlinText: String? = null
        val kotlin = HabitReplayLedgerInKotlin({ kotlinText }, { kotlinText = it })
        var nativeText: String? = null
        fun step(label: String, op: NativeLedgerOp, run: () -> Boolean = { true }) {
            val accepted = run()
            val update = applyReplayLedgerNatively(nativeText, op)
            update.ledger?.let { nativeText = it }
            assertEquals(accepted, update.accepted, "accepted: $label")
            assertEquals(kotlin.state.value, HabitReplayLedger({ nativeText }, {}).state.value, "state after $label")
        }
        for ((n, issue) in replayTickets) step("source $n", NativeLedgerOp.RecordSource(replayRun(n, issue))) { kotlin.recordSource(replayRun(n, issue)); true }
        val id = kotlin.state.value.habits.single().id
        step("seen", NativeLedgerOp.MarkSeen("t1")) { kotlin.markSeen("t1"); true }
        step("replay", NativeLedgerOp.RecordReplay(id, 50)) { kotlin.recordReplay(id, 50); true }
        step("miss", NativeLedgerOp.RecordMiss("proc:$id@1")) { kotlin.recordMiss("proc:$id@1"); true }
        step("decline", NativeLedgerOp.Decline(id, "turned back", 5_000)) { kotlin.decline(id, "turned back", 5_000); true }
        step("revoke", NativeLedgerOp.Revoke(id)) { kotlin.revoke(id); true }
        step("reinstate", NativeLedgerOp.Reinstate(id)) { kotlin.reinstate(id); true }
        step("rollback to nothing", NativeLedgerOp.Rollback(id, 7, 6_000)) { kotlin.rollback(id, 7, 6_000) }
        val narrow = ReplayPermissions(ProcedureSideEffect.Reversible, emptySet())
        val wide = ReplayPermissions(ProcedureSideEffect.Privileged, emptySet())
        step("bound", NativeLedgerOp.Bound(id, narrow)) { kotlin.bound(id, narrow) }
        step("bound wider", NativeLedgerOp.Bound(id, wide)) { kotlin.bound(id, wide) }
        step("approve", NativeLedgerOp.ApproveContinuedUse("github-action:ci.yml")) { kotlin.approveContinuedUse("github-action:ci.yml"); true }
        step("bound operation", NativeLedgerOp.BoundOperation("github-action:ci.yml", narrow)) { kotlin.boundOperation("github-action:ci.yml", narrow) }
        step("bound operation wider", NativeLedgerOp.BoundOperation("github-action:ci.yml", wide)) { kotlin.boundOperation("github-action:ci.yml", wide) }
        step("revoke approval", NativeLedgerOp.RevokeContinuedUse("github-action:ci.yml")) { kotlin.revokeContinuedUse("github-action:ci.yml"); true }
        // An unreadable ledger is handed back and not overwritten unseen.
        assertEquals("not json", applyReplayLedgerNatively("not json", NativeLedgerOp.MarkSeen("k")).unreadable)
    }

    /** The planner decides the same: replay, learning off, a named provider, a text turned back and not yet re-earned, another output kind. */
    @Test
    fun theNativePlannerDecidesAsTheKotlinPlannerDoes() {
        NativeCore.require()
        var text: String? = null
        val ledger = HabitReplayLedgerInKotlin({ text }, { text = it })
        for ((n, issue) in replayTickets) ledger.recordSource(replayRun(n, issue))
        val id = ledger.state.value.habits.single().id
        val inputs = replayRun(9, "GH-4444").inputs
        fun query(constrained: Boolean = false, kinds: Set<String> = setOf("text")) = ReplayQuery("writer", inputs, kinds, constrained)
        fun compare(label: String, query: ReplayQuery, allowed: Boolean = true): ReplayDecision {
            val kotlin = HabitReplayPlanner(ledger) { allowed }.decideInKotlin(query)
            assertEquals(kotlin, decideReplayNatively(text, query, allowed), label)
            return kotlin
        }
        assertTrue(compare("replays", query()) is ReplayDecision.Replay)
        assertTrue(compare("learning off", query(), allowed = false) is ReplayDecision.NotApplicable)
        assertTrue(compare("named provider", query(constrained = true)) is ReplayDecision.NotApplicable)
        assertTrue(compare("another kind", query(kinds = setOf("image"))) is ReplayDecision.NotApplicable)
        assertTrue(compare("another role", ReplayQuery("other", inputs, emptySet(), false)) is ReplayDecision.NotApplicable)
        ledger.decline(id, "turned back", 5_000)
        assertTrue(compare("declined", query()) is ReplayDecision.NotApplicable)
        for (n in 10..12) ledger.recordSource(replayRun(n, "ZZ-$n", at = 6_000L + n))
        assertTrue(compare("earned again", query()) is ReplayDecision.Replay)
        ledger.revoke(id)
        assertTrue(compare("revoked", query()) is ReplayDecision.NotApplicable)
    }

    /** Eligibility and the catalogue read the formed habits and the ledger the same way; a decline restarts the count. */
    @Test
    fun theNativeEligibilityAndCatalogueReadTheLedgerAsKotlinDoes() {
        NativeCore.require()
        val traces = mutableListOf<ProcedureTrace>()
        for ((i, run) in listOf("a", "b", "c").withIndex()) {
            traces += habitReceipt(run, 10L + i)
            traces += judgement(run, 20L + i, ProcedureTraceVerification.Verified)
        }
        val ledger = HabitReplayLedgerInKotlin({ null }, {})
        for ((n, issue) in replayTickets) ledger.recordSource(replayRun(n, issue))
        var text: String? = null
        val saved = HabitReplayLedgerInKotlin({ null }, { text = it })
        for ((n, issue) in replayTickets) saved.recordSource(replayRun(n, issue))
        fun compare(label: String, withLedger: HabitReplayLedger, stored: String?): List<String> {
            val habits = HabitFormation.form(traces)
            val want = habits.filter { HabitStepReplay.eligible(it, withLedger.state.value) }.map { "proc:${it.operation}@${it.version}" }
            assertEquals(want, eligibleHabitRefsNatively(traces, stored), "eligible: $label")
            assertEquals(HabitCatalogue.render(withLedger.state.value, habits), habitCatalogueNatively(traces, stored), "catalogue: $label")
            return want
        }
        assertEquals(1, compare("approved", saved, text).size)
        saved.boundOperation("github-action:ci.yml", ReplayPermissions(ProcedureSideEffect.Reversible, emptySet()))
        assertEquals(0, compare("bounded", saved, text).size)
        traces += judgement("c", 50, ProcedureTraceVerification.Rejected)
        assertEquals(0, compare("declined", saved, text).size, "a decline restarts the count")
        val commands = "hello\n/habit proc:github-action:ci.yml@2\n  /habit proc:x@1  \nnot /habit proc:y@1\n/habit proc:github-action:ci.yml@2"
        assertEquals(HabitInvokeCommand.refsIn(commands), habitInvokeRefsNatively(commands))
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6, fourth step: decisions and the macro maker's pure pieces. Not yet run: Gradle is not run for this change.
    // ---------------------------------------------------------------------------------------------------------------------------------

    /** The HABIT-DECISION lines read the same: every outcome, the cap of three, and the lines that do not parse. */
    @Test
    fun theNativeDecisionParserReadsWhatTheKotlinParserReads() {
        NativeCore.require()
        val texts = listOf(
            "Done.\nHABIT-DECISION: github-action:ci.yml | stands | The runner image changed.\n" +
                "* habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml\n" +
                "HABIT-DECISION: github-action:ci.yml | supersedes | It needs the integration job first.\n" +
                "HABIT-DECISION: github-action:ci.yml | stands | x | extra\n" +
                "HABIT-DECISION: not an op | stands | x\n" +
                "HABIT-DECISION: github-action:ci.yml | overrides | only a reason\n" +
                "HABIT-DECISION: github-action:ci.yml | stands | fourth",
            "no decisions here",
            "habit_decision : github-action:ci.yml | STAND | mixed case",
            "HABIT-DECISION: github-action:ci.yml | overrides | r | instead | bad name",
            "",
        )
        var read = 0
        for (text in texts) {
            val kotlin = HabitDecisions.parse(text)
            assertEquals(kotlin, parseHabitDecisionsNatively(text), "decisions in: $text")
            read += kotlin.size
        }
        assertTrue(read >= 4, "only $read decisions were compared")
    }

    private fun action(operation: String, args: JsonObject, gate: ActionGate = ActionGate.None, effectHint: Boolean = false) =
        ActionRecord(operation, args, "ok", false, gate, effectHint, 1, 2)

    private fun issueArgs(title: String, count: Long) = buildJsonObject {
        put("title", title)
        put("repo", "acme/app")
        put("count", count)
    }

    /** A body's canonical text, sidecar address, approval flag and description are the same, and the same calls are refused. */
    @Test
    fun theNativeBodyIsTheKotlinBody() = runBlocking {
        NativeCore.require()
        val calls = listOf(
            action("mcp:github/create_issue", issueArgs("Fix login", 3)),
            action("mcp:github/create_issue", issueArgs("Fix login", 3), ActionGate.McpConsentEach),
            action("mcp:github/delete_repo", issueArgs("x", 1), ActionGate.None, effectHint = true),
        )
        for (call in calls) {
            val body = assertNotNull(ActionBody.of(call))
            val native = assertNotNull(actionBodyOfNatively(call))
            assertEquals(body.source(), native.source)
            assertEquals(body.address(), native.address)
            assertEquals(body.needsApproval, native.needsApproval)
            assertEquals(body.describe(), native.description)
            assertEquals(native.source, assertNotNull(actionBodyParseNatively(body.source())).source)
        }
        // The same call is the same address whatever the order its arguments came in.
        val reordered = buildJsonObject { put("count", 3L); put("repo", "acme/app"); put("title", "Fix login") }
        assertEquals(actionBodyOfNatively(calls[0])?.address, actionBodyOfNatively(action("mcp:github/create_issue", reordered))?.address)
        // What must not become a body: a CLI agent's own call, the script sandbox, a secret-shaped argument.
        val refused = listOf(
            action("cli:claude/Bash", issueArgs("x", 1)),
            action("mcp:aive-script-sandbox/run_script", issueArgs("x", 1)),
            action("mcp:github/create_issue", buildJsonObject { put("api_key", "abc") }),
        )
        for (call in refused) {
            assertEquals(null, ActionBody.of(call))
            assertEquals(null, actionBodyOfNatively(call))
        }
        assertEquals(null, ActionBody.parse("{}"))
        assertEquals(null, actionBodyParseNatively("{}"))
    }

    /** Calls of one frame fold into the same slots and are filled the same from an event, in every case the oracle distinguishes. */
    @Test
    fun theNativeFoldFillsWhatTheKotlinFoldFills() {
        NativeCore.require()
        val bodies = listOf(
            ActionBody("mcp:github/create_issue", issueArgs("Fix login", 3), ActionGate.None, false),
            ActionBody("mcp:github/create_issue", issueArgs("Fix login", 7), ActionGate.McpConsentRun, true),
        )
        var filled = 0
        for (event in listOf("please fix login on acme/app for 12 users", "paint a fence 12", "fix login 12 or 13", "fix login with no number")) {
            val kotlin = SlottedActionBody.derive(bodies)
            val native = foldActionsNatively(bodies, event)
            assertEquals(kotlin != null, native.foldable)
            val fold = assertNotNull(kotlin)
            assertEquals(fold.operation, native.operation)
            assertEquals(fold.gate, native.gate)
            assertEquals(fold.effectHint, native.effectHint)
            assertEquals(fold.slots, native.slots)
            val want = fold.fill(event)
            assertEquals(want?.source(), native.filled?.source(), "filled from: $event")
            if (want != null) filled++
        }
        assertTrue(filled >= 1, "no event filled the fold")
        // One call, a different frame, and a fold that is not replayable are not folds.
        assertEquals(null, SlottedActionBody.derive(bodies.take(1)))
        assertEquals(false, foldActionsNatively(bodies.take(1), "x").foldable)
        val other = ActionBody("mcp:github/create_issue", buildJsonObject { put("repo", "acme/app") }, ActionGate.None, false)
        assertEquals(null, SlottedActionBody.derive(listOf(bodies[0], other)))
        assertEquals(false, foldActionsNatively(listOf(bodies[0], other), "x").foldable)
    }

    /** The cues that recall a body from an event: words, cue words, the match, and the cue text of a serialised event. */
    @Test
    fun theNativeCuesReadAnEventAsTheKotlinCuesDo() {
        NativeCore.require()
        for (text in listOf("Fix the Login bug, fix it!", "", "a bb ccc dddd_e-f 123abc")) {
            assertEquals(EventCues.wordsOf(text), eventWordsNatively(text), "words of: $text")
        }
        val args = issueArgs("Fix login", 3)
        val body = ActionBody("mcp:github/create_issue", args, ActionGate.None, false)
        val cue = EventCues.cueWordsOf(body)
        assertEquals(cue, eventCueWordsNatively(args))
        for (event in listOf("we should fix the login page on acme/app", "fix it", "anything")) {
            assertEquals(EventCues.matches(event, cue), eventCueMatchesNatively(event, cue), "match: $event")
        }
        assertEquals(EventCues.matches("anything", emptySet()), eventCueMatchesNatively("anything", emptySet()))
        val element = buildJsonObject { put("text", JsonPrimitive("hello there")); put("n", 1L) }
        assertEquals(EventCues.cueTextOf("ChatMessage", element), eventCueTextNatively("ChatMessage", element))
        assertEquals(EventCues.cueTextOf(null, buildJsonObject { put("n", 1L) }), eventCueTextNatively(null, buildJsonObject { put("n", 1L) }))
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // The bounded associators, the Memory Web and its layout, Codex calls and slotted sequences (assoc_web.rs, habits_macros.rs, habits_formation.rs).
    // ---------------------------------------------------------------------------------------------------------------------------------

    /** A bank file of three episodes (two projects) whose memories share code identifiers, categories, actions and a source episode. */
    private fun associationBank(file: java.io.File) = runBlocking {
        val store = desktopSqlMemoryStore(file)
        val episodes = listOf(
            MemoryEpisode(MemoryEpisodeId("e1"), "session-a", projectId = "p", userPrompt = "Fix the web layout", chunks = emptyList(), createdAtEpochMillis = 1_000),
            MemoryEpisode(MemoryEpisodeId("e2"), "session-a", projectId = "p", userPrompt = "Bound the associators", chunks = emptyList(), createdAtEpochMillis = 1_000 + 20 * 60_000L),
            MemoryEpisode(MemoryEpisodeId("e3"), "session-b", projectId = "q", userPrompt = "Release notes", chunks = emptyList(), createdAtEpochMillis = 90_000_000),
        )
        fun node(id: String, kind: MemoryNodeKind, text: String, episode: String, at: Long) = MemoryNode(
            id = MemoryNodeId(id), kind = kind, text = text, sourceEpisodeIds = setOf(MemoryEpisodeId(episode)), createdAtEpochMillis = at,
        )
        val nodes = listOf(
            node("c1", MemoryNodeKind.Context, "Edit MemoryWeb.kt so the layout stays bounded; run ./gradlew test afterwards.", "e1", 10),
            node("c2", MemoryNodeKind.Context, "MemoryWeb.kt was edited again; the layout now keeps only the largest nodes.", "e2", 20),
            node("c3", MemoryNodeKind.Context, "Release 1.4.2 of the app fixes issue #4821 in MemoryWebLayout.kt.", "e3", 30),
            node("c4", MemoryNodeKind.Context, "We deployed the build to staging and the build failed on the runner.", "e1", 40),
            node("c5", MemoryNodeKind.Context, "The deploy to staging passed after the runner was restarted.", "e2", 50),
            node("t1", MemoryNodeKind.NounTag, "layout", "e1", 60),
            node("t2", MemoryNodeKind.NounTag, "layout", "e2", 61),
            node("k1", MemoryNodeKind.Category, "build", "e1", 70),
            node("k2", MemoryNodeKind.Category, "build", "e3", 71),
        )
        val edges = listOf(
            MemoryEdge(MemoryEdgeId("s45"), MemoryNodeId("c4"), MemoryNodeId("c5"), MemoryRelationKind.SimilarTo, 0.9f, 80),
            MemoryEdge(MemoryEdgeId("r1"), MemoryNodeId("c1"), MemoryNodeId("c2"), MemoryRelationKind.Recalled, 0.5f, 81),
        )
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes, edgesToAdd = edges)))
        store
    }

    /** What an edge says, with its id: the comparison of one candidate list against another (order matters). */
    private fun MemoryEdge.said() = listOf(id.value, from.value, to.value, relation.name, weight.toString(), createdAtEpochMillis.toString(), metadata.toSortedMap().toString())

    /** The lexical and programmatic associators over a bank file make the edges the Kotlin rules make, in the same order, and the wired associators commit them. */
    @Test
    fun theNativeAssociatorsMakeTheEdgesTheKotlinRulesMake() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-assoc", ".db").apply { delete(); deleteOnExit() }
        val store = associationBank(file)
        val snapshot = store.read()
        val path = file.absolutePath
        val now = 5_000L

        val lexical = snapshot.lexicalAssociationCandidates(now, RuleBasedMemoryLexicon, Int.MAX_VALUE)
        assertTrue(lexical.isNotEmpty(), "the shared MemoryWeb.kt should be a lexical feature")
        assertEquals(lexical.map { it.said() }, associateLexicallyNatively(path, now, Int.MAX_VALUE).map { it.said() })
        assertEquals(lexical.take(1).map { it.said() }, associateLexicallyNatively(path, now, 1).map { it.said() }, "the limit")

        for (overlapOnly in listOf(false, true)) {
            val programmatic = snapshot.programmaticAssociationCandidates(now, Int.MAX_VALUE, overlapOnly = overlapOnly)
            assertEquals(programmatic.map { it.said() }, associateProgrammaticallyNatively(path, now, Int.MAX_VALUE, overlapOnly).map { it.said() }, "programmatic, overlapOnly=$overlapOnly")
            if (!overlapOnly) assertTrue(programmatic.isNotEmpty(), "the shared episodes and categories should associate")
        }
        assertEquals(snapshot.programmaticAssociationCandidates(now, 2).map { it.said() }, associateProgrammaticallyNatively(path, now, 2, false).map { it.said() }, "the limit")

        // The wired associators (a bank with a file runs the native rule) commit what the oracle would have: the same edge ids.
        val oracleFile = java.io.File.createTempFile("aive-native-assoc-oracle", ".db").apply { delete(); deleteOnExit() }
        val oracle = associationBank(oracleFile)
        val oracleSnapshot = oracle.read()
        val wantLexical = oracleSnapshot.lexicalAssociationCandidates(now, RuleBasedMemoryLexicon, Int.MAX_VALUE).map { it.id }.toSet()
        assertEquals(wantLexical.size, MemoryLexicalAssociator(store).refresh(now))
        val wantProgrammatic = oracleSnapshot.programmaticAssociationCandidates(now, Int.MAX_VALUE).map { it.id }.toSet()
        MemoryProgrammaticAssociator(store).refresh(now)
        val committed = store.read().edges.map { it.id }.toSet() - snapshot.edges.map { it.id }.toSet()
        assertTrue(committed.containsAll(wantLexical), "the lexical edges were not committed")
        assertTrue(committed.containsAll(wantProgrammatic), "the programmatic edges were not committed")

        // The comparison can fail: a different clock is a different edge time.
        assertTrue(lexical.map { it.said() } != associateLexicallyNatively(path, now + 1, Int.MAX_VALUE).map { it.said() })
        assertFailsWith<NativeCoreUnavailable> { associateLexicallyNatively(java.io.File(file.parentFile, "no-such-bank.db").absolutePath, 1, 1) }
        assertFailsWith<NativeCoreUnavailable> { associateProgrammaticallyNatively(java.io.File(file.parentFile, "no-such-bank.db").absolutePath, 1, 1, false) }
        store.close()
        oracle.close()
    }

    /** The Memory Web built in Rust over the bank's file (whole, and top-K) is the Kotlin web; its layout is Kotlin's, position for position. */
    @Test
    fun theNativeMemoryWebAndItsLayoutAreTheKotlinOnes() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-web", ".db").apply { delete(); deleteOnExit() }
        val store = associationBank(file)
        val snapshot = store.read()
        val path = file.absolutePath
        val source = com.hereliesaz.geministrator.memory.MemoryWebSource(snapshot)

        val whole = spatialMemoryGraph(com.hereliesaz.geministrator.memory.MemoryWeb.graph(source))
        val native = webGraphNatively(listOf(path), emptyList(), emptyList(), emptyList(), SPATIAL_MEMORY_NODE_LIMIT)
        assertTrue(whole.nodes.size > 10, "the bank should make a web of its own")
        assertEquals(whole, native)

        // Top-K: the largest K nodes (ties by id) and the edges among them. A limited web's titles are unique among its own nodes only, so ids and links are compared.
        val k = 6
        val keep = largestSpatialNodes(whole.nodes, k)
        val keptIds = keep.map { it.id }.toSet()
        val limited = webGraphNatively(listOf(path), emptyList(), emptyList(), emptyList(), k)
        assertEquals(keep.map { it.id to it.size }, limited.nodes.map { it.id to it.size })
        assertEquals(whole.edges.filter { it.from in keptIds && it.to in keptIds }, limited.edges)

        // The layout is bit for bit Kotlin's, for the whole graph and for the limited one, at the app's iteration counts and a short one.
        for (graph in listOf(whole, native, limited)) {
            for (iterations in listOf(5, spatialLayoutIterations(graph.nodes.size))) {
                val kotlin = com.hereliesaz.geministrator.memory.MemoryWebLayout.layout(graph, iterations)
                val rust = webLayoutNatively(graph, iterations)
                assertEquals(kotlin.positions, rust.positions, "positions after $iterations")
                assertEquals(kotlin.radius, rust.radius)
                assertEquals(kotlin.fitRadius, rust.fitRadius)
            }
        }
        val moved = webLayoutNatively(whole, 6)
        assertTrue(moved.positions != webLayoutNatively(whole, 7).positions, "a different iteration count should move the nodes")
        assertEquals(emptyMap(), webLayoutNatively(com.hereliesaz.geministrator.memory.WebGraph(emptyList(), emptyList()), 10).positions)
        assertFailsWith<NativeCoreUnavailable> {
            webGraphNatively(listOf(java.io.File(file.parentFile, "no-such-bank.db").absolutePath), emptyList(), emptyList(), emptyList(), null)
        }
        store.close()
    }

    /** A finished Codex call is an action with its exact input and answer; anything else is progress only, and the reader's flag is what turns it on. */
    @Test
    fun aCodexCallIsReadAsAnActionAndNothingElseIs() {
        NativeCore.require()
        val shell = """{"type":"item.completed","item":{"type":"command_execution","command":"ls -la","aggregated_output":"a.kt","exit_code":0,"status":"completed"}}"""
        val reader = com.hereliesaz.geministrator.providers.cli.CliOutputReader(com.hereliesaz.geministrator.providers.cli.CliOutputFormat.CodexJsonl, nativeCodexActions = true)
        val events = reader.read(shell)
        val action = events.filterIsInstance<com.hereliesaz.geministrator.providers.cli.CliEvent.Action>().single()
        assertEquals("shell", action.tool)
        assertEquals(buildJsonObject { put("command", JsonPrimitive("ls -la")) }, action.input)
        assertEquals("a.kt", action.result)
        assertEquals(false, action.isError)
        assertTrue(events.any { it is com.hereliesaz.geministrator.providers.cli.CliEvent.Progress }, "the progress line is still reported")
        val failed = reader.read(shell.replace("\"exit_code\":0", "\"exit_code\":2")).filterIsInstance<com.hereliesaz.geministrator.providers.cli.CliEvent.Action>().single()
        assertEquals(true, failed.isError)
        val mcp = """{"type":"item.completed","item":{"type":"mcp_tool_call","server":"github","tool":"create_issue","arguments":{"title":"x"},"result":{"content":[{"type":"text","text":"made #7"}]},"status":"completed"}}"""
        val call = assertNotNull(com.hereliesaz.geministrator.providers.cli.codexCallOfLineNatively(mcp))
        assertEquals("github__create_issue", call.tool)
        assertEquals("made #7", call.result)
        assertEquals(null, com.hereliesaz.geministrator.providers.cli.codexCallOfLineNatively(shell.replace("item.completed", "item.started")))
        assertEquals(null, com.hereliesaz.geministrator.providers.cli.codexCallOfLineNatively("not json"))
        // Off (the reader's default), Codex's calls are progress only.
        val off = com.hereliesaz.geministrator.providers.cli.CliOutputReader(com.hereliesaz.geministrator.providers.cli.CliOutputFormat.CodexJsonl)
        assertEquals(0, off.read(shell).count { it is com.hereliesaz.geministrator.providers.cli.CliEvent.Action })
    }

    /** Calls of one frame in one order across runs form a slotted sequence the plain rule cannot see; an unknown frame forms none. No Kotlin rule exists, so this pins the shape. */
    @Test
    fun theNativeFormationFormsSlottedSequencesFromFrames() {
        NativeCore.require()
        val traces = mutableListOf<ProcedureTrace>()
        val frames = mutableMapOf<String, String>()
        for ((i, run) in listOf("m0", "m1", "m2").withIndex()) {
            val find = "mcp:search/find@$i"
            val open = "mcp:issues/open@$i"
            traces += habitReceipt(run, 300L + 10 * i, operation = find, taskRun = "$run-a")
            traces += habitReceipt(run, 301L + 10 * i, operation = open, taskRun = "$run-b")
            frames[find] = "find"
            frames[open] = "open"
        }
        val slotted = formSlottedSequencesNatively(traces, frames)
        assertEquals(1, slotted.size)
        assertEquals(listOf("find", "open"), slotted.single().frames)
        assertEquals(3, slotted.single().runs)
        assertEquals(emptyList(), HabitSequences.form(traces), "no exact call repeated, so the plain rule forms nothing")
        assertEquals(emptyList(), formSlottedSequencesNatively(traces, emptyMap()))
        assertEquals(emptyList(), formSlottedSequencesNatively(traces.take(2), frames))
    }

    private fun recallBody(args: JsonObject, gate: ActionGate = ActionGate.None) =
        ActionBody(operation = "mcp:srv/close_issue", args = args, gate = gate, effectHint = false)

    private suspend fun recallReceipts(body: ActionBody, uses: Int, from: Long) = (0 until uses).map { u ->
        com.hereliesaz.geministrator.memory.procedural.ActionHabits.receipt(
            "wf", "p", "call-$from-$u", body.address(), failed = false, atEpochMillis = from + u, needsApproval = body.needsApproval,
        )
    }

    /** The recall answers what Kotlin's rules answer for an exact call (eligible by the ledger, every cue word said) and fills a fold as `SlottedActionBody.fill` does. */
    @Test
    fun theNativeRecallAnswersWhatKotlinsRulesAnswer(): Unit = kotlinx.coroutines.runBlocking {
        NativeCore.require()
        val exact = recallBody(buildJsonObject { put("query", "flaky test") })
        val traces = recallReceipts(exact, 3, 10)
        val eligible = eligibleHabitRefsNatively(traces, "{}")
        val said = "CI says the flaky test is back"
        assertTrue(EventCues.matches(said, EventCues.cueWordsOf(exact)))
        val found = habitRefsRecallNatively("wf", traces, listOf(exact), "{}", said, said)
        assertEquals(eligible, found.refs, "an exact call: the eligible habit whose cue words the event says")
        assertEquals(emptyList(), found.filled)
        assertEquals(emptyList(), habitRefsRecallNatively("wf", traces, listOf(exact), "{}", "a different failure", "a different failure").refs)
        assertEquals(emptyList(), habitRefsRecallNatively("wf", traces, listOf(exact), null, said, said).refs, "replay off answers nothing")
        assertEquals(emptyList(), habitRefsRecallNatively("wf", traces.take(2), listOf(exact), "{}", said, said).refs, "two uses are not a habit")

        val a = recallBody(buildJsonObject { put("issue", 101); put("repo", "acme/app") })
        val b = recallBody(buildJsonObject { put("issue", 202); put("repo", "acme/app") })
        val fold = checkNotNull(SlottedActionBody.derive(listOf(a, b)))
        val event = "close issue 303 in acme/app"
        val want = checkNotNull(fold.fill(event))
        val folded = habitRefsRecallNatively("wf", recallReceipts(a, 3, 10) + recallReceipts(b, 3, 100), listOf(a, b), "{}", "close issue 303", event)
        assertEquals(listOf(want), folded.filled, "the call the event fills is the Kotlin fold's")
        assertTrue(folded.refs.any { it.contains(want.address()) })
    }
}
