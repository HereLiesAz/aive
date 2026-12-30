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
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.WebLink
import com.hereliesaz.geministrator.memory.WebNode
import com.hereliesaz.geministrator.memory.WebNote
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** A note is read in the HUD's glass, not in a split pane of its own. */
class NotePanelTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aRewordedNoteShowsItsEarlierWordings() = runComposeUiTest {
        val note = WebNote(WebNode("node:n", WebGroup.Summary, "Summary", "The door", "The door is blue.", 1f, 1L, emptyList()), emptyList(), emptyList())
        setContent { LoadAzphaltFonts(); NotePanel(note, {}, {}, earlier = listOf("The door was painted blue on Monday.")) }
        onNodeWithText("The door was painted blue on Monday.").assertExists()
    }

    @Test
    fun aNoteIsDrawnInTheHudLanguage() {
        val note = WebNote(
            WebNode("n", WebGroup.Summary, "Summary", "Where the goal is entered", "The goal goes in the field at the bottom of the swarm. " + "It is read once, then the queen splits it. ".repeat(12), 1f, 1L, listOf("episode-1 (run/2)")),
            outgoing = listOf(WebLink("a", "The feed button", "feeds", .6f)), backlinks = listOf(WebLink("b", "Hive pause", "about", .4f)),
        )
        val bytes = ImageComposeScene(width = 460, height = 640, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                NotePanel(note, {}, {}, Modifier.width(340.dp))
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("note panel", bytes, 460, 640)
        assertTrue(bytes.isNotEmpty())
        System.getenv("AIVE_SHOTS")?.let { File(it, "note-panel.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }
}
