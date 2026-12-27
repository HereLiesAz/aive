package com.hereliesaz.geministrator

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.workflow.schedule.InMemoryWorkflowScheduleStore
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** A removal asks before it happens, and a jump to a failed Source lands on the Sources, not on their menu. */
@OptIn(ExperimentalTestApi::class)
class RemovalsAskFirstTest {
    @Test
    fun removingAScheduleAsksAndOnlyAYesRemovesIt() = runComposeUiTest {
        val store = InMemoryWorkflowScheduleStore()
        runBlocking {
            store.put(WorkflowSchedule(id = "one", workflowId = "hive", name = "Nightly", objective = "o", cadence = ScheduleCadence.daily(3), createdAtEpochMillis = 1L))
        }
        val actions = SchedulesActions(store, hives = { emptyList() }, vet = { null })
        setContent { LoadAzphaltFonts(); DialogFrame("Schedules") { SchedulesSection(actions) } }
        waitForIdle()
        onNodeWithTag("schedule-remove-one").performClick()
        onNodeWithTag("schedule-remove-one-cancel").performClick()
        waitForIdle()
        assertEquals(1, runBlocking { store.all() }.size)
        onNodeWithTag("schedule-remove-one").performClick()
        onNodeWithTag("schedule-remove-one-confirm").performClick()
        waitForIdle()
        assertEquals(0, runBlocking { store.all() }.size)
    }

    private val failed = SourcesActions(
        linked = emptySet(), failed = mapOf("openai" to ErrorKind.KeyRejected), problem = true,
        saveKey = { _, _ -> true }, connectFree = {}, disconnect = {},
    )

    @Test
    fun aJumpToAFailedSourceOpensTheListItself() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            DialogFrame("Evolve") { SectionMenu("Ways in", SettingsActions(sources = failed), SettingsGroup.Evolve, null, startOn = SettingsSection.Sources) }
        }
        waitForIdle()
        // Past the menu of rows: the list is on show, so its row is not.
        onNodeWithTag("sources-open-list").assertDoesNotExist()
        onNodeWithTag("sources-open-endpoint").assertDoesNotExist()
    }

    @Test
    fun tappingTheSourcesRowStillOpensTheirMenu() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            DialogFrame("Evolve") { SectionMenu("Ways in", SettingsActions(sources = failed), SettingsGroup.Evolve, null) }
        }
        onNodeWithTag("settings-open-sources").performClick()
        waitForIdle()
        onNodeWithTag("sources-open-list").assertExists()
    }

    @Test
    fun anOpenQuestionDoesNotPassToTheRowThatTakesItsPlace() = runComposeUiTest {
        val rows = mutableStateListOf("a", "b", "c")
        setContent { LoadAzphaltFonts(); Column { rows.forEach { id -> ConfirmAction("Remove $id", "Remove $id?", "row-$id") { rows.remove(id) } } } }
        onNodeWithTag("row-a").performClick()
        onNodeWithTag("row-b").performClick()
        onNodeWithTag("row-a-confirm").performClick()
        onNodeWithTag("row-c-confirm").assertDoesNotExist()
    }
}
