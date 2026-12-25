package com.hereliesaz.geministrator

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopProjectFileServiceTest {
    @Test
    fun aSavedProjectIsDetectedAndReadBackAsItWasLastWritten() = runBlocking<Unit> {
        val home = Files.createTempDirectory("aive-project-files").toFile()
        val node = Preferences.userRoot().node("com/hereliesaz/aive/test-project-files-${System.nanoTime()}")
        try {
            val service = DesktopProjectFileService(node, home.path)
            service.saveDefault("plan", "first")
            val saved = service.saveDefault("plan", "second ✓")

            assertEquals(listOf(saved.id), service.detected().map { it.id })
            assertEquals("second ✓", assertNotNull(service.read(saved)).content)
            assertEquals(listOf(saved.displayName), home.walkTopDown().filter { it.isFile }.map { it.name }.toList(), "no temporary file is left")

            java.io.File(saved.id).delete()
            assertNull(service.read(saved))
            assertEquals(emptyList(), service.detected())
        } finally {
            node.removeNode()
            home.deleteRecursively()
        }
    }
}
