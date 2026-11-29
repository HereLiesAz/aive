package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenTakeoverRef
import com.hereliesaz.geministrator.queen.QueenVoice
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Antagonist's plea the queen sent up shows in Messages with approve and decline, and counts toward the badge. */
class QueenTakeoverMessageTest {
    private val note = QueenNote(
        id = "queen|run-1|antagonist|takeover", voice = QueenVoice.AntagonistAsks, args = listOf("Implementation Engineer"),
        takeover = QueenTakeoverRef("run-1"),
    )

    @Test
    fun theNoteIsTheKeepersToDecideAndCountsToTheBadge() {
        assertTrue(note.countsToBadge)
        assertEquals("run-1", note.takeover?.runId)
        assertTrue(QueenNote("x", QueenVoice.StatusIdle).takeover == null && !QueenNote("x", QueenVoice.StatusIdle).countsToBadge)
    }

    @Test
    fun shootsTheKeepersPleaInMessages() {
        val out = File("build/hive-screens").apply { mkdirs() }
        ImageComposeScene(width = 640, height = 420, density = Density(2f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Azphalt.currentGround.page).padding(12.dp)) {
                QueenSays(listOf(note), MessageActions(), showLink = false, onSelect = {})
            }
        }.use { scene ->
            scene.render(0L)
            var image = scene.render(900_000_000L)
            for (ms in 1_000..2_000 step 100) image = scene.render(ms * 1_000_000L)
            val bytes = image.encodeToData()!!.bytes
            ScreenshotChecks.check("queen-takeover-plea", bytes, 640, 420)
            File(out, "queen-takeover-plea.png").writeBytes(bytes)
        }
    }
}
