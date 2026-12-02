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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.domain.RepositorySource
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A goal can carry a repository only from a source the platform and the keeper's connections allow. */
class RepositoryPickerTest {
    private val all = setOf(RepositorySource.GitHub, RepositorySource.GitLab, RepositorySource.Local)

    @Test
    fun onlyConnectedServicesAndAFolderPickerAreOffered() {
        assertEquals(emptyList(), pickableRepositorySources(all, emptySet(), canPickLocal = false))
        assertEquals(listOf(RepositorySource.GitHub), pickableRepositorySources(all, setOf(RepositoryServiceCatalog.GITHUB_ID), canPickLocal = false))
        assertEquals(
            listOf(RepositorySource.GitHub, RepositorySource.Local),
            pickableRepositorySources(all, setOf(RepositoryServiceCatalog.GITHUB_ID), canPickLocal = true),
        )
        // A source the platform does not offer is not offered even when connected.
        assertEquals(emptyList(), pickableRepositorySources(setOf(RepositorySource.GitLab), setOf(RepositoryServiceCatalog.GITHUB_ID), canPickLocal = false))
    }

    @Test
    fun aSearchResultBecomesTheRepositoryTheGoalCarries() {
        val ref = RepositorySuggestion(RepositorySource.GitHub, " HereLiesAz ", "aive.git", "main", "https://github.com/HereLiesAz/aive", ownedByCurrentUser = true).asRepositoryRef()
        assertEquals("HereLiesAz/aive", ref.label())
        assertEquals("main", ref.defaultBranch)
    }

    @Test
    fun theChooserIsDrawnInTheHudLanguage() {
        val picker = RepositoryPicker(listOf(RepositorySource.GitHub, RepositorySource.Local), { _, _ -> emptyList() }, { null })
        val bytes = ImageComposeScene(width = 440, height = 140, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                androidx.compose.foundation.layout.Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                    RepositoryChooser(picker, null) {}
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("repository chooser", bytes, 440, 140)
        assertTrue(bytes.isNotEmpty())
        System.getenv("AIVE_SHOTS")?.let { File(it, "repository-chooser.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }
}
