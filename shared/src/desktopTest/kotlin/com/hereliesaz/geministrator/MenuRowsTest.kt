package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.queen.QueenLevel
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.card_fact_attempt
import com.hereliesaz.geministrator.workflow.schedule.InMemoryWorkflowScheduleStore
import kotlin.test.Test
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.ScheduleTrigger
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import com.hereliesaz.geministrator.a2a.A2aHiveCard
import com.hereliesaz.geministrator.a2a.HiveCardExport

/** A destination is side tabs; a menu inside one is rows, and what they lead to is on a screen of its own. */
@OptIn(ExperimentalTestApi::class)
class MenuRowsTest {
    private val role = BuiltInRoles.ImplementationEngineer
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("menu"), name = "Menu",
        tasks = listOf(TaskDefinition(TaskDefinitionId("build"), "build", "Build it", role.id, executor = TaskExecutor.RoleAgent(role.id))),
    )
    private val schedules = SchedulesActions(InMemoryWorkflowScheduleStore(), hives = { emptyList() }, vet = { null })

    private fun pastRun(id: String) = Project(ProjectId(id), "Hive $id", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L) to listOf(
        WorkflowRun(
            id = WorkflowRunId(id), projectId = ProjectId(id), workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Completed, definitionSnapshot = definition, roleSnapshot = listOf(role), taskRuns = emptyMap(),
            createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
        ),
    )

    @Test
    fun theSwarmWindowIsSideTabs() = runComposeUiTest {
        val actions = WorldPlaceActions(
            runs = { listOf(pastRun("a"), pastRun("b")) }, openRun = {}, train = { _, _ -> false }, replan = { null },
        )
        setContent {
            LoadAzphaltFonts()
            WorldPlacePanel(HudPlace.Swarm, actions, SettingsActions(schedules = schedules), WorkflowRunId("a"), null, onClose = {})
        }
        waitForIdle()
        val rows = listOf("work-orchestrate", "work-merge", "work-past", "work-files", "work-missing", "settings-open-schedules")
        rows.forEach { onNodeWithTag(it).assertExists() }
        onNodeWithTag("work-run-a").assertDoesNotExist()
        onNodeWithTag("replan").assertDoesNotExist()
        onNodeWithTag("work-past").performClick()
        onNodeWithTag("work-run-a").assertExists()
        // The rail stays beside what a tab shows.
        onNodeWithTag("work-missing").performClick()
        onNodeWithTag("replan").assertExists()
        onNodeWithTag("work-run-a").assertDoesNotExist()
        onNodeWithTag("work-past").assertExists()
    }

    @Test
    fun aPastHiveTakesAVerdictAndLetsItBeChanged() = runComposeUiTest {
        val given = mutableListOf<Pair<String, Boolean>>()
        // "b" has not ended as far as a verdict is concerned, so nothing is offered on it.
        val standing = mutableMapOf("a" to RunStanding(null))
        val actions = WorldPlaceActions(
            runs = { listOf(pastRun("a"), pastRun("b")) }, openRun = {}, train = { _, _ -> false },
            verdict = RunVerdictActions(
                standing = { standing[it.value] },
                give = { id, good -> given += id.value to good; standing[id.value] = RunStanding(good); true },
            ),
        )
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Swarm, actions, null, null, null, onClose = {}) }
        waitForIdle()
        onNodeWithTag("work-past").performClick()
        waitForIdle()
        onNodeWithTag("work-judge-b").assertDoesNotExist()
        onNodeWithTag("work-judge-a").performClick()
        onNodeWithTag("work-verdict-a-poor").performClick()
        waitForIdle()
        onNodeWithTag("work-judge-a").performClick()
        onNodeWithTag("work-verdict-a-good").performClick()
        waitForIdle()
        assertEquals(listOf("a" to false, "a" to true), given.toList())
        onNodeWithTag("work-judge-a").assertExists()
    }

    @Test
    fun aConfidenceWrittenLaterReachesPastHivesWhileOpen() = runComposeUiTest {
        val scored = MutableStateFlow(0)
        var standing = RunStanding(null)
        val actions = WorldPlaceActions(
            runs = { listOf(pastRun("a")) }, openRun = {}, train = { _, _ -> false },
            verdict = RunVerdictActions(standing = { standing }, give = { _, _ -> false }, scored = scored),
        )
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Swarm, actions, null, null, null, onClose = {}) }
        waitForIdle()
        onNodeWithTag("work-past").performClick()
        waitForIdle()
        onNodeWithText("Confidence 60 of 100").assertDoesNotExist()
        standing = RunStanding(null, confidence = 60)
        scored.value = 1
        waitForIdle()
        onNodeWithText("Confidence 60 of 100").assertExists()
    }

    @Test
    fun aNewScheduleHasAScreenOfItsOwn() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); DialogFrame("Schedules") { SchedulesSection(schedules) } }
        onNodeWithTag("schedule-make").assertDoesNotExist()
        onNodeWithTag("schedule-new").performClick()
        onNodeWithTag("schedule-make").assertExists()
        onNodeWithTag("schedule-new").assertDoesNotExist()
        onNodeWithTag("schedule-back").performClick()
        onNodeWithTag("schedule-new").assertExists()
    }

    @Test
    fun whatStartsAScheduleIsChangedOnAScreenOfItsOwn() = runComposeUiTest {
        val mail = ScheduleTrigger(ScheduleTrigger.Kind.EmailArrival)
        val store = InMemoryWorkflowScheduleStore()
        runBlocking { store.put(WorkflowSchedule("s", "hive", "Mail", "Read it", ScheduleCadence.daily(7), enabled = true, createdAtEpochMillis = 1, trigger = mail)) }
        setContent { LoadAzphaltFonts(); DialogFrame("Schedules") { SchedulesSection(SchedulesActions(store, hives = { emptyList() }, vet = { null })) } }
        waitForIdle()
        onNodeWithTag("schedule-start-s").performClick()
        onNodeWithTag("schedule-gap-more").performClick()
        onNodeWithTag("schedule-cap-less").performClick()
        onNodeWithTag("schedule-start-save").performClick()
        waitForIdle()
        val saved = runBlocking { store.all().single() }
        assertEquals(mail.copy(minIntervalMinutes = 10, dailyCap = 10), saved.trigger)
        assertEquals(true, saved.enabled)
        onNodeWithTag("schedule-new").assertExists()
    }

    @Test
    fun theHiveEditorOpensOnRowsAndStepsBackOneLevelAtATime() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            HiveDependencyEditor(HiveEditorSeed(definition, listOf(role)), HiveEditorActions({ null }, { _, _ -> }), onCancel = {}, onSaved = {}, world = false)
        }
        listOf("hive-edit-steps", "hive-edit-add-step", "hive-edit-keep").forEach { onNodeWithTag(it).assertExists() }
        onNodeWithTag("hive-edit-save").assertDoesNotExist()
        onNodeWithTag("hive-edit-keep").performScrollTo().performClick()
        onNodeWithTag("hive-edit-save").assertExists()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-steps").performClick()
        onNodeWithTag("hive-edit-pick-build").performClick()
        onNodeWithTag("hive-edit-rename").assertExists()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-selected").assertExists()
    }

    @Test
    fun aCopiedStepsJobAndRoleHaveTheirOwnScreens() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            HiveDependencyEditor(HiveEditorSeed(definition, listOf(role)), HiveEditorActions({ null }, { _, _ -> }), onCancel = {}, onSaved = {}, world = false)
        }
        onNodeWithTag("hive-edit-steps").performClick()
        onNodeWithTag("hive-edit-pick-build").performClick()
        onNodeWithTag("hive-edit-role").performClick()
        onNodeWithTag("hive-edit-role-${role.id.value}").assertExists()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-job").performClick()
        onNodeWithTag("hive-edit-undo").assertDoesNotExist()
        onNodeWithContentDescription("Acceptance criteria").performTextInput("It builds")
        onNodeWithTag("hive-edit-job-apply").performClick()
        onNodeWithTag("hive-edit-rename").assertExists()
        onNodeWithTag("hive-edit-undo").assertExists()
    }

    @Test
    fun aHivesCardGoesToTheShareSheetOnlyWhereThereIsOne() = runComposeUiTest {
        var shared by mutableStateOf<String?>(null)
        var sheet by mutableStateOf<((String) -> Unit)?>(null)
        setContent {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalShareText provides sheet) {
                HiveDependencyEditor(HiveEditorSeed(definition, listOf(role)), HiveEditorActions({ null }, { _, _ -> }), onCancel = {}, onSaved = {}, world = false)
            }
        }
        onNodeWithTag("hive-edit-keep").performScrollTo().performClick()
        onNodeWithTag("hive-edit-copy-card").assertExists()
        onNodeWithTag("hive-edit-share-card").assertDoesNotExist()
        sheet = { shared = it }
        waitForIdle()
        onNodeWithTag("hive-edit-share-card").performScrollTo().performClick()
        assertEquals((A2aHiveCard.export(definition, listOf(role)) as HiveCardExport.Ready).text, shared)
    }

    @Test
    fun damagedDataIsSavedBesideStartFresh() = runComposeUiTest {
        val damaged = ApplicationRuntimeState.ResumeFailed("bad row", isCorrupted = true)
        setContent { LoadAzphaltFonts(); StartupNoticeCard(damaged, onRetry = {}, onStartFresh = {}, onSaveDamaged = { "Saved to copy.json." }) }
        onNodeWithTag("startup-reset").assertExists()
        onNodeWithTag("startup-save-damaged").performClick()
        waitForIdle()
        onNodeWithText("Saved to copy.json.").assertExists()
        onNodeWithTag("startup-reset").assertExists()
    }

    @Test
    fun aCopyFoldsTwoStepsOpensTheHiveInsideAndSavesItWithTheCopy() = runComposeUiTest {
        fun step(id: String, vararg deps: String) = definition.tasks.single().copy(id = TaskDefinitionId(id), name = id, dependsOn = deps.map(::TaskDefinitionId).toSet())
        val three = definition.copy(tasks = listOf(step("a"), step("b", "a"), step("c", "b")))
        var kept: List<WorkflowDefinition> = emptyList()
        val library = HiveLibrary(components = { emptyList() }, find = { null }, save = { _, _, inside -> kept = inside })
        setContent {
            LoadAzphaltFonts()
            HiveDependencyEditor(HiveEditorSeed(three, listOf(role)), HiveEditorActions({ null }, { _, _ -> }, library), onCancel = {}, onSaved = {}, world = false)
        }
        onNodeWithTag("hive-edit-several").performClick()
        onNodeWithTag("hive-edit-fold").assertDoesNotExist()
        onNodeWithTag("hive-edit-several-a").performClick()
        onNodeWithTag("hive-edit-several-b").performClick()
        onNodeWithTag("hive-edit-fold").performScrollTo().performClick()
        onNodeWithTag("hive-edit-several-a").assertDoesNotExist()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-steps").performClick()
        onNodeWithTag("hive-edit-pick-circuit-1").performClick()
        onNodeWithTag("hive-edit-open").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("hive-edit-unfold").assertExists()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-rename").assertExists()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-keep").performScrollTo().performClick()
        onNodeWithTag("hive-edit-save").performClick()
        waitForIdle()
        assertEquals(listOf("a", "b"), kept.single().tasks.map { it.id.value })
    }

    @Test
    fun aCopyOpenedFromACreatureStartsWithWhatWasAsked() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            HiveDependencyEditor(
                HiveEditorSeed(definition, listOf(role), HiveEditorStart(TaskDefinitionId("build"), HiveVerb.Bud)),
                HiveEditorActions({ null }, { _, _ -> }), onCancel = {}, onSaved = {}, world = false,
            )
        }
        waitForIdle()
        onNodeWithTag("hive-edit-undo").assertExists()
        onNodeWithTag("hive-edit-back").performClick()
        onNodeWithTag("hive-edit-steps").performClick()
        onNodeWithTag("hive-edit-pick-build-2").assertExists()
    }

    @Test
    fun aRehearsalPlaysToTheEndAndCanBePlayedAgain() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            HiveDependencyEditor(HiveEditorSeed(definition, listOf(role)), HiveEditorActions({ null }, { _, _ -> }), onCancel = {}, onSaved = {}, world = false)
        }
        onNodeWithTag("hive-edit-rehearse").performScrollTo().performClick()
        mainClock.advanceTimeBy(20_000L)
        onNodeWithTag("hive-edit-rehearse-again").assertExists()
    }

    @Test
    fun theCardOffersACreaturesPlaceInTheHiveAndTheForkOnlyWhereTheWorldCan() = runComposeUiTest {
        val card = HudCard(
            id = "build", title = "Analyst", subtitle = "", description = "", state = "Done", stateColor = Color.Gray, focus = "",
            linked = 0, actions = emptyList(), canFork = true, verbs = listOf(HiveVerb.Connect, HiveVerb.Bud, HiveVerb.Release),
        )
        val asked = mutableListOf<HiveVerb>()
        var forked = 0
        setContent {
            LoadAzphaltFonts()
            Column {
                CreatureCardBody(card, HudCommands({}, {}, {}, {}, {}, {}, {}, fork = { forked++ }, reshape = { asked += it }))
            }
        }
        onNodeWithTag("card-fork").performClick()
        onNodeWithTag("card-hive-connect").performClick()
        onNodeWithTag("card-hive-bud").performClick()
        onNodeWithTag("card-hive-release").performClick()
        onNodeWithTag("card-hive-open").assertDoesNotExist()
        assertEquals(1, forked)
        assertEquals(listOf(HiveVerb.Connect, HiveVerb.Bud, HiveVerb.Release), asked)
    }

    @Test
    fun runningAgainStandsOnOverviewAlone() = runComposeUiTest {
        val facts = CreatureCardFacts(stepLines = listOf(CardFact(Res.string.card_fact_attempt, "2")))
        val card = HudCard(
            id = "build", facts = facts, title = "Analyst", subtitle = "", description = "", state = "Done", stateColor = Color.Gray, focus = "",
            linked = 0, actions = emptyList(), canRerun = true,
        )
        setContent { LoadAzphaltFonts(); Column { CreatureCardBody(card, HudCommands({}, {}, {}, {}, {}, {}, {}, rerun = {})) } }
        onNodeWithTag("card-rerun").assertExists()
        onNodeWithText("STEPS").performClick()
        onNodeWithTag("card-rerun").assertDoesNotExist()
    }

    @Test
    fun theQueenCardIsRows() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); QueenCard(QueenActions({ QueenLevel.Helpful }, {}), onClose = {}) }
        onNodeWithTag("queen-page-about").assertExists()
        onNodeWithTag("queen-page-how-much").performClick()
        onNodeWithTag("queen-page-about").assertDoesNotExist()
        onNodeWithTag("settings-back").performClick()
        onNodeWithTag("queen-page-about").assertExists()
    }
}
