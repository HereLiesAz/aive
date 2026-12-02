package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The starter is chosen once from the breeds offered, and each agent wears a creature the keeper holds, drawn as its 2D body. */
class StableUiTest {
    private val catalog = BreedCatalog.parse(File("src/commonMain/composeResources/files/breeds.json").readText())

    @Test
    fun theKeeperChoosesAStarterOnceAndOnlyFromTheBreedsOffered() {
        val none = Stable()
        assertTrue(needsStarter(none, catalog))
        val choices = starterChoices(catalog)
        assertTrue(choices.isNotEmpty())
        assertTrue(choices.all { catalog[it.key]?.starter == true })
        assertFalse(needsStarter(none.copy(starter = choices.first().key), catalog))
        assertFalse(needsStarter(none, BreedCatalog()))
    }

    @Test
    fun aCreatureHeldOnceIsFreeForOneAgentAtATime() {
        val starter = starterChoices(catalog).first().key
        val other = catalog.breeds.first { it.id != starter && !it.starter }.id
        val role = RoleDefinitionId("builder")
        val held = Stable(starter = starter, owned = mapOf(other to 1)).assign(role, other)
        val forAnother = heldCreatures(held, catalog, RoleDefinitionId("tester")).first { it.key == other }
        assertEquals(0, forAnother.count)
        val forSame = heldCreatures(held, catalog, role).first { it.key == other }
        assertEquals(1, forSame.count)
        assertEquals(null, heldCreatures(held, catalog).first { it.key == starter }.count)
        assertEquals(other, held.creatureOf(role))
    }

    @Test
    fun aBodyIsDrawnInTheHudLanguage() {
        val choices = starterChoices(catalog).take(2)
        val bytes = ImageComposeScene(width = 440, height = 220, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                    choices.forEachIndexed { i, c -> StableCreatureRow(c, chosen = i == 0, enabled = true, tag = "t$i") {} }
                }
            }
        }.use { scene ->
            repeat(6) { scene.render(it * 200_000_000L) }
            requireNotNull(scene.render(1_500_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("stable rows", bytes, 440, 220)
        System.getenv("AIVE_SHOTS")?.let { File(it, "stable-rows.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }
}
