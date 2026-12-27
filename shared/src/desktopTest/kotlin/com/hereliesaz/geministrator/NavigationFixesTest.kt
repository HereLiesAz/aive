package com.hereliesaz.geministrator

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.flow.MutableStateFlow
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Moving between a dialog's pages: links, Back, and what is kept on the way. */
@OptIn(ExperimentalTestApi::class)
class NavigationFixesTest {
    private val localAgents = SettingsActions(localAgents = true)
    private val noRuns = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> false })

    @Test
    fun aPageOpenedForAPackageStaysWhenThePackageHasBeenTakenUp() = runComposeUiTest {
        var start by mutableStateOf<SettingsSection?>(SettingsSection.LocalAgents)
        setContent { LoadAzphaltFonts(); SectionMenu("Ways in", localAgents, SettingsGroup.Evolve, null, startOn = start) }
        onNodeWithTag("settings-back").assertExists()
        runOnIdle { start = null }
        waitForIdle()
        onNodeWithTag("settings-back").assertExists()
    }

    @Test
    fun aSecondLinkToTheSamePageOpensItAgain() = runComposeUiTest {
        val place = WorldPlaceState().apply { openEvolve(SettingsSection.LocalAgents) }
        setContent {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalWorldPlace provides place) { WorldPlacePanel(HudPlace.Evolve, null, localAgents, null, null, onClose = {}) }
        }
        assertEquals(HudPlace.Evolve, place.open)
        onNodeWithTag("settings-back").performClick()
        onNodeWithTag("settings-back").assertDoesNotExist()
        runOnIdle { place.openEvolve(SettingsSection.LocalAgents) }
        waitForIdle()
        onNodeWithTag("settings-back").assertExists()
    }

    @Test
    fun backStepsOutOfAPageInAPlaceBeforeItCanCloseThePlace() = runComposeUiTest {
        val dialogs = DialogManager()
        setContent {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalDialogs provides dialogs) { WorldPlacePanel(HudPlace.Evolve, noRuns, localAgents, null, null, onClose = {}) }
        }
        for (row in listOf("settings-open-localagents", "evolve-open-decisions")) {
            onNodeWithTag(row).performClick()
            waitForIdle()
            assertTrue(runOnIdle { dialogs.back(BackSurface.Place) }, row)
            waitForIdle()
            onNodeWithTag(row).assertExists()
        }
        assertEquals(false, runOnIdle { dialogs.back(BackSurface.Place) }, "on the list, Back is the place's own to close")
    }

    @Test
    fun backStepsOutOfASettingsPageBeforeItCanCloseSettings() = runComposeUiTest {
        val dialogs = DialogManager()
        val settings = SettingsActions(device = DeviceActions(motion = true))
        setContent { LoadAzphaltFonts(); CompositionLocalProvider(LocalDialogs provides dialogs) { SettingsPanel(settings, onClose = {}) } }
        onNodeWithTag("settings-open-device").performClick()
        waitForIdle()
        assertTrue(runOnIdle { dialogs.back(BackSurface.Settings) })
        waitForIdle()
        onNodeWithTag("settings-open-device").assertExists()
    }

    @Test
    fun aSourcesTabIsKeptThroughASourcesPage() = runComposeUiTest {
        val entry = ProviderCatalog.entries.first { vendorOf(it.id) == null }
        ProviderEnablement.useStore(DurableUiStateStore(MapSettings()))
        ProviderEnablement.set(entry.id, false)
        try {
            val sources = SourcesActions(setOf(entry.id), emptyMap(), problem = false, saveKey = { _, _ -> true }, connectFree = null, disconnect = {})
            setContent { LoadAzphaltFonts(); SourcesList(sources) }
            val disabled = isSelectable() and hasText("DISABLED", substring = true)
            onNode(disabled).performClick()
            onNodeWithText(entry.displayName).performClick()
            onNodeWithTag("source-back").performClick()
            onNode(disabled).assertIsSelected()
        } finally {
            ProviderEnablement.useStore(null)
        }
    }

    @Test
    fun decisionsSaysWhenNothingWaits() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, noRuns, null, null, null, onClose = {}) }
        onNodeWithTag("evolve-open-decisions").performClick()
        onNodeWithText("Nothing is waiting on you.").assertExists()
    }

    @Test
    fun theRailSaysHowManyThingsWaitInEvolve() = runComposeUiTest {
        var waiting by mutableStateOf(0)
        setContent {
            LoadAzphaltFonts()
            CompositionLocalProvider(LocalDecisionsWaiting provides waiting) { HudRail(listOf(HudPlace.Swarm, HudPlace.Evolve), HudPlace.Swarm, {}) }
        }
        onNodeWithTag("rail-evolve-waiting", useUnmergedTree = true).assertDoesNotExist()
        runOnIdle { waiting = 3 }
        waitForIdle()
        onNodeWithText("3", useUnmergedTree = true).assertExists()
    }

    @Test
    fun whatWaitsIsWhatIsLeftToDecide() {
        val open = ProposalRow("a", "hive-shape", "A", "", adopted = false)
        val settled = ProposalRow("b", "hive-shape", "B", "", adopted = true)
        val unused = ProposalRow("c", "hive-shape", "C", "", adopted = true, candidate = true)
        assertEquals(0, decisionsWaiting(0, listOf(settled), choosingStarter = false, hatched = false))
        assertEquals(5, decisionsWaiting(1, listOf(open, settled, unused), choosingStarter = true, hatched = true))
    }

    @Test
    fun backInTheHiveEditorStepsUpOneLevelAndAsksBeforeDroppingAChangedCopy() {
        assertEquals(HiveEditorBack.Up, hiveEditorBack(HiveEditorScreen.Prerequisite, saving = false, changed = true))
        assertEquals(HiveEditorBack.Up, hiveEditorBack(HiveEditorScreen.Discard, saving = false, changed = true))
        assertEquals(HiveEditorBack.Confirm, hiveEditorBack(HiveEditorScreen.Root, saving = false, changed = true))
        assertEquals(HiveEditorBack.Cancel, hiveEditorBack(HiveEditorScreen.Root, saving = false, changed = false))
        assertEquals(HiveEditorBack.Stay, hiveEditorBack(HiveEditorScreen.Root, saving = true, changed = true))
    }

    @Test
    fun aSecondSendWhileTrainingIsStartingDoesNotStartAnother() = runComposeUiTest {
        var starts = 0
        val pending = CompletableDeferred<Boolean>()
        val actions = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> starts++; pending.await() })
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Train, actions, null, null, TrainTarget("qa", "Vesta"), {}) }
        onNode(hasSetTextAction()).performTextInput("regression tests")
        onNodeWithTag("world-train-send").performClick()
        onNodeWithTag("world-train-send").performClick()
        runOnIdle { assertEquals(1, starts) }
        pending.complete(true)
    }

    @Test
    fun aProposalMadeWhileEvolveIsOpenShowsOnIt() = runComposeUiTest {
        var rows = emptyList<ProposalRow>()
        val changes = MutableStateFlow(0)
        val actions = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> false }, proposals = { rows }, proposalChanges = changes)
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, {}) }
        onNodeWithTag("evolve-open-decisions").performClick()
        onNodeWithText("Quote the failure").assertDoesNotExist()
        rows = listOf(ProposalRow("p", "Role", "Quote the failure", "Fewer retries", adopted = false))
        changes.value++
        waitUntil { onAllNodesWithTag("evolve-open-waiting").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("evolve-open-waiting").performClick()
        onNodeWithText("Quote the failure").assertExists()
    }
}
