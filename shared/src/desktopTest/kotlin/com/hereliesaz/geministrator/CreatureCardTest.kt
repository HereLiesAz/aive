package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.card_measure_budget
import com.hereliesaz.geministrator.resources.card_measure_echo
import com.hereliesaz.geministrator.resources.card_measure_integrity
import com.hereliesaz.geministrator.resources.card_measure_resonance
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.card_artifact_many
import com.hereliesaz.geministrator.resources.card_fact_made
import com.hereliesaz.geministrator.resources.card_fact_attempt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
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
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The creature's card says what the run measured of it and what its role is made of, and nothing it did not measure. */
class CreatureCardTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("card"), name = "Card",
        tasks = listOf(TaskDefinition(TaskDefinitionId("build"), "build", "Build it", engineer.id, executor = TaskExecutor.RoleAgent(engineer.id))),
    )

    private fun run(attempt: Int = 1, artifacts: Int = 0) = WorkflowRun(
        id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
        status = WorkflowRunStatus.Running, definitionSnapshot = definition, roleSnapshot = listOf(engineer),
        taskRuns = mapOf(
            TaskDefinitionId("build") to TaskRun(
                TaskRunId("r"), TaskDefinitionId("build"), TaskRunStatus.Running, attempt = attempt, assignedRoleId = engineer.id,
                assignedProviderId = AgentProviderId("a"),
                artifacts = List(artifacts) { ArtifactRef(ArtifactId("x$it"), ArtifactKind.Research, TaskRunId("r"), "build", textContent = "w", createdAtEpochMillis = 1L) },
            ),
        ),
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    @Test
    fun aMeasureTheRunDidNotReportIsLeftOut() {
        val bare = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        // The built-in role carries a token budget, so that is real; the Echo and Resonance have no history, so they are not drawn (and are not zero).
        assertEquals(listOf(Res.string.card_measure_integrity, Res.string.card_measure_budget), bare.measures.map { it.label })
        val known = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), mapOf(engineer.id to 4_200), mapOf(engineer.id to 7_100), emptyMap())
        assertEquals(listOf(Res.string.card_measure_integrity, Res.string.card_measure_echo, Res.string.card_measure_resonance, Res.string.card_measure_budget), known.measures.map { it.label })
        assertEquals(42, known.measures.first { it.label == Res.string.card_measure_echo }.value)
        assertEquals(71, known.measures.first { it.label == Res.string.card_measure_resonance }.value)
        assertEquals("Resonant", known.measures.first { it.label == Res.string.card_measure_resonance }.word)
    }

    @Test
    fun aStepSaysOnlyWhatItDid() {
        assertEquals(emptyList(), creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap()).stepLines)
        val busy = creatureCardFacts(run(attempt = 3, artifacts = 2), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(listOf(CardFact(Res.string.card_fact_attempt, "3"), CardFact(Res.string.card_fact_made, "2", Res.string.card_artifact_many)), busy.stepLines)
        assertEquals(listOf(CardTab.Overview, CardTab.Steps), cardTabs(busy))
        assertEquals(listOf(CardTab.Overview), cardTabs(CreatureCardFacts()), "a tab with nothing in it is not offered")
    }

    @Test
    fun theCardSaysWhatDidNotFitAndThatTheSourceIsSlow() {
        val current = run().let { r -> r.copy(taskRuns = r.taskRuns.mapValues { (_, t) -> t.copy(providerRunId = ProviderRunId("s")) }) }
        val report = ProviderUsageRecorded(
            current.id, TaskDefinitionId("build"), AgentProviderId("a"), ProviderRunId("s"), latencyMillis = 900L, occurredAtEpochMillis = 1L,
            leftOut = mapOf(LeftOutKind.Files to 2),
        )
        fun facts(vararg reports: ProviderUsageRecorded) = creatureCardFacts(
            current, "build", listOf(engineer), reports.toList(), emptyMap(), emptyMap(), emptyMap(), usualPace = mapOf(AgentProviderId("a") to 300L),
        )
        assertEquals(null to emptyMap<LeftOutKind, Int>(), facts().let { it.sourceFever to it.leftOut })
        val slow = facts(report, report.copy(leftOut = emptyMap()))
        assertEquals(SourceFever.Slow, slow.sourceFever)
        assertEquals(mapOf(LeftOutKind.Files to 2), slow.leftOut)
    }

    @Test
    fun aRunWithNoDefinitionSaysNothingMore() {
        val none = creatureCardFacts(run().copy(definitionSnapshot = null), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(CreatureCardFacts(), none)
        assertNull(none.measures.firstOrNull())
    }

    @Test
    fun theCardIsDrawnInTheHudLanguage() {
        val facts = creatureCardFacts(run(attempt = 2, artifacts = 1), "build", listOf(engineer), emptyList(), mapOf(engineer.id to 4_200), mapOf(engineer.id to 7_100), emptyMap())
        val card = HudCard(
            id = "build", facts = facts, title = "Analyst", subtitle = "Build it", description = "Patterns, correlations, and insight across your data and work.",
            state = "Working", stateColor = Color(0xFF6FD3A5), focus = "Reading the notes", linked = 4, actions = listOf(CreatureAction.Approve),
        )
        val bytes = ImageComposeScene(width = 440, height = 760, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                androidx.compose.foundation.layout.Column(Modifier.width(320.dp).background(Color(0xD9061A1C)).padding(22.dp)) {
                    CreatureCardBody(card, HudCommands({}, {}, {}, {}, {}, {}, {}))
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("creature card", bytes, 440, 760)
        assertTrue(bytes.isNotEmpty())
        System.getenv("AIVE_SHOTS")?.let { File(it, "creature-card.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @Test
    fun theRoleTabIsOfferedOnlyWhereTheRoleCanBeEdited() {
        val facts = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(engineer.id.value, facts.edit?.roleId)
        assertEquals(listOf(CardTab.Overview), cardTabs(facts), "no editor, no tab")
        assertEquals(listOf(CardTab.Overview, CardTab.Role), cardTabs(facts, canEdit = true))
        assertEquals(listOf(CardTab.Overview), cardTabs(CreatureCardFacts(), canEdit = true), "a creature with no role of its own has nothing to edit")
    }

    @Test
    fun theRoleTabIsDrawnInTheHudLanguage() {
        val facts = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        val card = HudCard(id = "build", facts = facts, title = "Analyst", subtitle = "Build it", description = "", state = "Working", stateColor = Color(0xFF6FD3A5), focus = "", linked = 0, actions = emptyList())
        val editor = RoleEditActions(listOf("anthropic" to "Claude", "openai" to "OpenAI / Codex")) { _, _, _ -> true }
        val bytes = ImageComposeScene(width = 440, height = 640, density = Density(1f)) {
            LoadAzphaltFonts()
            androidx.compose.runtime.CompositionLocalProvider(LocalRoleEditor provides editor) {
                Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    androidx.compose.foundation.layout.Column(Modifier.width(320.dp).background(Color(0xD9061A1C)).padding(22.dp)) {
                        CreatureCardBody(card, HudCommands({}, {}, {}, {}, {}, {}, {}), startOn = CardTab.Role)
                    }
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("creature card role", bytes, 440, 640)
        System.getenv("AIVE_SHOTS")?.let { File(it, "creature-card-role.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @Test
    fun theWorkPanelSearchKeepsTheRunsThatHoldEveryWord() {
        val a = com.hereliesaz.geministrator.domain.Project(ProjectId("a"), "Mural plan", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L) to run().copy(objective = "Plan the wall")
        val b = com.hereliesaz.geministrator.domain.Project(ProjectId("b"), "Garden", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L) to run().copy(objective = "Water the beds")
        assertEquals(listOf(a, b), filterRuns(listOf(a, b), "  "))
        assertEquals(listOf(a), filterRuns(listOf(a, b), "mural wall"))
        assertEquals(emptyList(), filterRuns(listOf(a, b), "mural water"))
    }

    @Test
    fun theCardOffersToRunAgainOnlyWhereTheWorldCan() {
        val facts = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        val card = HudCard(id = "build", facts = facts, title = "Analyst", subtitle = "", description = "", state = "Done", stateColor = Color.Gray, focus = "", linked = 0, actions = emptyList(), canRerun = true)
        var ran = 0
        val c = HudCommands({}, {}, {}, {}, {}, {}, {}, rerun = { ran++ })
        assertTrue(card.canRerun && c.rerun != null)
        c.rerun?.invoke()
        assertEquals(1, ran)
        assertNull(HudCommands({}, {}, {}, {}, {}, {}, {}).rerun)
    }

    @Test
    fun theMemoryTabIsOfferedOnlyWithNotesAndListsThem() {
        val facts = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        assertEquals(listOf(CardTab.Overview), cardTabs(facts))
        assertEquals(listOf(CardTab.Overview, CardTab.Memory), cardTabs(facts, hasNotes = true))
        val card = HudCard(
            id = "build", facts = facts, title = "Analyst", subtitle = "", description = "", state = "Done", stateColor = Color.Gray, focus = "", linked = 0, actions = emptyList(),
            notes = listOf(MemoryNoteRef("episode:1", "What the wall needs before paint", wrote = true), MemoryNoteRef("node:2", "The queen asked for plain words", wrote = false)),
        )
        var opened: String? = null
        val c = HudCommands({}, {}, {}, {}, {}, {}, {}, openNote = { opened = it })
        val bytes = ImageComposeScene(width = 440, height = 420, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                androidx.compose.foundation.layout.Column(Modifier.width(320.dp).background(Color(0xD9061A1C)).padding(22.dp)) {
                    CreatureCardBody(card, c, startOn = CardTab.Memory)
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("creature card memory", bytes, 440, 420)
        c.openNote("node:2")
        assertEquals("node:2", opened)
        System.getenv("AIVE_SHOTS")?.let { File(it, "creature-card-memory.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @Test
    fun theSheetIsPlainContentWithNoHandle() {
        val facts = creatureCardFacts(run(), "build", listOf(engineer), emptyList(), emptyMap(), emptyMap(), emptyMap())
        fun shot(name: String, actions: List<CreatureAction>): ByteArray {
            val card = HudCard(
                id = "build-$name", facts = facts, title = "Analyst", subtitle = "Specialized", description = "Patterns, correlations, and insight across your data and work.",
                state = "Working", stateColor = Color(0xFF6FD3A5), focus = "", linked = 3, actions = actions,
            )
            return ImageComposeScene(width = 440, height = 560, density = Density(1f)) {
                LoadAzphaltFonts()
                Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(12.dp), contentAlignment = Alignment.BottomCenter) {
                    CreatureCardSheet(card, HudCommands({}, {}, {}, {}, {}, {}, {})) { CreatureCardBody(card, HudCommands({}, {}, {}, {}, {}, {}, {})) }
                }
            }.use { scene ->
                scene.render(0L); scene.render(100_000_000L)
                requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
            }.also { bytes ->
                ScreenshotChecks.check("creature sheet $name", bytes, 440, 560)
                System.getenv("AIVE_SHOTS")?.let { File(it, "creature-sheet-$name.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
            }
        }
        assertTrue(shot("peek", emptyList()).isNotEmpty())
        assertTrue(shot("open", listOf(CreatureAction.Approve)).isNotEmpty())
    }
}
