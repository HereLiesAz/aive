package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.keeperName
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Evolve offers the children no one has adopted, and nothing else. */
class EvolvePanelTest {
    private val parentA = BuiltInRoles.all[0]
    private val parentB = BuiltInRoles.all[1]
    private val child = parentA.copy(
        id = RoleDefinitionId("hatch-run-7"), name = "Analyst child", description = "Patterns across your work.", enabled = false,
        parents = listOf(parentA.id, parentB.id), hatchedFromRunId = "run-7",
    )

    @Test
    fun onlyDisabledRolesWithParentsAreChildrenWaitingToBeAdopted() {
        val adopted = child.copy(id = RoleDefinitionId("hatch-run-8"), enabled = true)
        val founder = parentA.copy(id = RoleDefinitionId("founder-off"), enabled = false, parents = emptyList())
        val found = evolveChildrenOf(listOf(parentA, parentB, child, adopted, founder))
        assertEquals(listOf("hatch-run-7"), found.map { it.roleId })
        assertEquals(listOf(parentA.keeperName2(), parentB.keeperName2()), found.single().parents)
    }

    @Test
    fun aChildOfASwarmJudgedPoorSaysSoAndIsStillOffered() {
        assertEquals(listOf(true), evolveChildrenOf(listOf(parentA, parentB, child), setOf("run-7")).map { it.ofPoor })
        assertEquals(listOf(false), evolveChildrenOf(listOf(parentA, parentB, child), setOf("run-8")).map { it.ofPoor })
    }

    @Test
    fun theEvolvePanelIsDrawnInTheHudLanguage() {
        val actions = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> false }, children = { evolveChildrenOf(listOf(parentA, parentB, child)) })
        val bytes = ImageComposeScene(width = 460, height = 360, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}, modifier = Modifier.width(400.dp))
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("evolve panel", bytes, 460, 360)
        assertTrue(bytes.isNotEmpty())
        System.getenv("AIVE_SHOTS")?.let { File(it, "evolve-panel.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theHatchedChildrenAreDrawnOnTheDecisionsScreen() = androidx.compose.ui.test.runComposeUiTest {
        val actions = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> false }, children = { evolveChildrenOf(listOf(parentA, parentB, child)) })
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}) }
        onNodeWithText("Analyst child").assertDoesNotExist()
        // The only tab there is: no rail, its screen is the window.
        onNodeWithTag("evolve-open-decisions").assertDoesNotExist()
        onNodeWithText("Analyst child").assertDoesNotExist()
        onNodeWithTag("evolve-open-waiting").performClick()
        onNodeWithText("Analyst child").assertIsDisplayed()
        onNodeWithText("Patterns across your work.").assertIsDisplayed()
        onNodeWithTag("evolve-adopt-hatch-run-7").assertIsDisplayed()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theKeeperSwitchesStarvedRolesOffFromDecisions() = androidx.compose.ui.test.runComposeUiTest {
        val prune = androidx.compose.runtime.mutableStateOf(false)
        val actions = WorldPlaceActions(runs = { emptyList() }, openRun = {}, train = { _, _ -> false }, pruneStarved = prune)
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}) }
        onNodeWithTag("evolve-prune-starved").assertDoesNotExist()
        onNodeWithTag("evolve-open-starved").performClick()
        onNodeWithTag("evolve-prune-starved").performClick()
        assertTrue(prune.value)
    }

    @Test
    fun anAdoptionSaysWhyOnlyWhenItDidNotGo() {
        kotlinx.coroutines.runBlocking {
            assertEquals(null, AdoptionResult.Done.keeperWords())
            assertTrue(AdoptionResult.Stale.keeperWords()!!.contains("not as it was"))
            assertTrue(AdoptionResult.Cannot("no such hive").keeperWords()!!.contains("no such hive"))
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun decisionsHaveTheirOwnScreen() = androidx.compose.ui.test.runComposeUiTest {
        val actions = WorldPlaceActions(
            runs = { emptyList() }, openRun = {}, train = { _, _ -> false },
            proposals = {
                listOf(
                    ProposalRow("p1", "role-instruction", "Quote the line", "", adopted = false),
                    ProposalRow("p2", "hive-shape", "Run the checks first", "", adopted = true),
                    ProposalRow("p3", "hive-shape", "Name the file", "", adopted = false, shelved = true),
                )
            },
        )
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, SettingsActions(localAgents = true), null, null, onClose = {}) }
        onNodeWithTag("evolve-adopt-p1").assertDoesNotExist()
        onNodeWithTag("settings-open-localagents").performClick()
        onNodeWithTag("evolve-adopt-p1").assertDoesNotExist()
        onNodeWithTag("evolve-open-decisions").performClick()
        onNodeWithTag("evolve-adopt-p1").assertDoesNotExist()
        onNodeWithTag("evolve-open-waiting").performClick()
        for (tag in listOf("evolve-adopt-p1", "evolve-dismiss-p1")) onNodeWithTag(tag).assertExists()
        onNodeWithTag("evolve-revert-p2").assertDoesNotExist()
        onNodeWithTag("evolve-tab-available").performClick()
        onNodeWithTag("evolve-adopt-p3").assertExists()
        onNodeWithTag("evolve-dismiss-p3").assertDoesNotExist()
        onNodeWithTag("evolve-tab-adopted").performClick()
        onNodeWithTag("evolve-revert-p2").assertExists()
        onNodeWithTag("evolve-adopt-p1").assertDoesNotExist()
        onNodeWithTag("settings-open-localagents").assertDoesNotExist()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun anAdoptedCandidateStillWaitsToBeUsed() = androidx.compose.ui.test.runComposeUiTest {
        val actions = WorldPlaceActions(
            runs = { emptyList() }, openRun = {}, train = { _, _ -> false },
            proposals = { listOf(ProposalRow("p1", "hive-shape", "A new generation", "", adopted = true, candidate = true)) },
        )
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}) }
        onNodeWithText("1 waiting", useUnmergedTree = true).assertExists()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aChildThatCouldNotBeAdoptedSaysSoAndTheWordsGoWithTheScreen() = androidx.compose.ui.test.runComposeUiTest {
        val actions = WorldPlaceActions(
            runs = { emptyList() }, openRun = {}, train = { _, _ -> false },
            children = { evolveChildrenOf(listOf(parentA, parentB, child)) }, queenScoreSummary = { "Score 3" },
        )
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}) }
        // The only tab there is: no rail, its screen is the window.
        onNodeWithTag("evolve-open-decisions").assertDoesNotExist()
        onNodeWithText("Score 3").assertDoesNotExist()
        onNodeWithTag("evolve-open-score").performClick()
        onNodeWithText("Score 3").assertIsDisplayed()
        onNodeWithTag("settings-back").performClick()
        onNodeWithTag("evolve-open-waiting").performClick()
        onNodeWithTag("evolve-adopt-hatch-run-7").performClick()
        onNodeWithText("It could not be adopted.").assertIsDisplayed()
        onNodeWithTag("settings-back").performClick()
        onNodeWithTag("evolve-open-waiting").performClick()
        onNodeWithText("It could not be adopted.").assertDoesNotExist()
    }
}

private fun com.hereliesaz.geministrator.domain.RoleDefinition.keeperName2(): String = keeperName()
