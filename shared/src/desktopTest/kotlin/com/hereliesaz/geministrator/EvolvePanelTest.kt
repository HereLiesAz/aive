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
import androidx.compose.ui.test.onNodeWithTag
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

    @Test
    fun anAdoptionSaysWhyOnlyWhenItDidNotGo() {
        kotlinx.coroutines.runBlocking {
            assertEquals(null, AdoptionResult.Done.keeperWords())
            assertTrue(AdoptionResult.Stale.keeperWords()!!.contains("changed"))
            assertTrue(AdoptionResult.Cannot("no such hive").keeperWords()!!.contains("no such hive"))
        }
    }

    @Test
    fun proposalsAreListedWithTheVerbsThatFitThem() {
        val actions = WorldPlaceActions(
            runs = { emptyList() }, openRun = {}, train = { _, _ -> false },
            proposals = {
                listOf(
                    ProposalRow("p1", "role-instruction", "Ask the reviewer to quote the line it objects to", "Fewer vague reviews.", adopted = false),
                    ProposalRow("p2", "hive-shape", "Run the checks before the review", "", adopted = true),
                )
            },
        )
        val bytes = ImageComposeScene(width = 460, height = 460, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                WorldPlacePanel(HudPlace.Evolve, actions, null, null, null, onClose = {}, modifier = Modifier.width(400.dp))
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("evolve proposals", bytes, 460, 460)
        System.getenv("AIVE_SHOTS")?.let { File(it, "evolve-proposals.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theDecisionsStayOnEvolvesFirstScreen() = androidx.compose.ui.test.runComposeUiTest {
        val actions = WorldPlaceActions(
            runs = { emptyList() }, openRun = {}, train = { _, _ -> false },
            proposals = { listOf(ProposalRow("p1", "role-instruction", "Quote the line", "", adopted = false)) },
        )
        setContent { LoadAzphaltFonts(); WorldPlacePanel(HudPlace.Evolve, actions, SettingsActions(localAgents = true), null, null, onClose = {}) }
        onNodeWithTag("evolve-adopt-p1").assertExists()
        onNodeWithTag("settings-open-localagents").performClick()
        onNodeWithTag("evolve-adopt-p1").assertDoesNotExist()
        onNodeWithTag("settings-back").performClick()
        onNodeWithTag("evolve-adopt-p1").assertExists()
    }

    @Test
    fun aHatchingIsBrokenIntoItsParts() {
        val catalog = BreedCatalog(listOf(Breed("sentinel", "Sentinel", "orb", "common"), Breed("weaver", "Weaver", "web", "common"), Breed("kraken", "Kraken", "deep", "mythic")))
        assertEquals(
            HatchingParts(3, listOf("Sentinel", "Weaver"), HatchedChild.Breed("Weaver"), null),
            hatchingParts(Hatching(3, listOf("sentinel", "weaver"), "weaver"), catalog),
        )
        assertEquals(
            HatchingParts(1, listOf("Sentinel"), HatchedChild.NewKind, "Kraken"),
            hatchingParts(Hatching(1, listOf("sentinel"), "bred-1", stranger = "kraken"), catalog),
        )
        assertEquals(HatchingParts(2, emptyList(), HatchedChild.Nothing, null), hatchingParts(Hatching(2, emptyList(), null), catalog))
    }
}

private fun com.hereliesaz.geministrator.domain.RoleDefinition.keeperName2(): String = keeperName()
