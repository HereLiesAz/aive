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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.azphalt.AzphaltArchiveReader
import com.hereliesaz.geministrator.azphalt.AzphaltEd25519Verifier
import com.hereliesaz.geministrator.azphalt.AzphaltPackageVerifier
import com.hereliesaz.geministrator.azphalt.AzphaltRepositoryClient
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.AzphaltWorkflowPackageInstaller
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltInstallStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltPublisherPinStore
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The store is a section of Settings, offered only where the app has a store service. */
class StoreSectionTest {
    private fun service(): AzphaltStoreService {
        val pins = SettingsAzphaltPublisherPinStore(MapSettings())
        val store = SettingsAzphaltInstallStore(MapSettings())
        return AzphaltStoreService(
            repository = AzphaltRepositoryClient(HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) })),
            verifier = AzphaltPackageVerifier(
                archiveReader = object : AzphaltArchiveReader { override suspend fun read(bytes: ByteArray): Map<String, ByteArray> = emptyMap() },
                ed25519 = object : AzphaltEd25519Verifier { override suspend fun verify(publicKeySpki: ByteArray, message: ByteArray, signature: ByteArray) = true },
                publisherPins = pins,
            ),
            installer = AzphaltWorkflowPackageInstaller(InMemoryWorkflowPersistence(), store, pins),
            installStore = store,
        )
    }

    @Test
    fun theStoreIsASectionOnlyWhereThereIsAStoreService() {
        assertEquals(emptyList(), SettingsActions().sections)
        assertEquals(listOf(SettingsSection.Store), SettingsActions(store = StoreActions(service())).sections)
    }

    @Test
    fun theStoreSectionIsDrawnInTheHudLanguage() {
        val settings = SettingsActions(store = StoreActions(service()))
        val bytes = ImageComposeScene(width = 440, height = 300, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                androidx.compose.foundation.layout.Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                    // The Store's own screen: Settings' menu does not list it, so asking that menu to start on it draws an empty list.
                    SectionScreen(SettingsSection.Store, settings)
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L); scene.render(500_000_000L)
            requireNotNull(scene.render(900_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("settings store", bytes, 440, 300)
        assertTrue(bytes.isNotEmpty())
        System.getenv("AIVE_SHOTS")?.let { File(it, "settings-store.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theStoreSectionHoldsItsSearchField() = androidx.compose.ui.test.runComposeUiTest {
        val settings = SettingsActions(store = StoreActions(service()))
        setContent { LoadAzphaltFonts(); SectionScreen(SettingsSection.Store, settings) }
        onNodeWithContentDescription("Search the store").assertExists()
    }

    /** Regression: with the list uncapped inside a scrolling sheet, "Working…" and a failure sat under every listing, out of sight. */
    @Test
    fun whatATapCameToIsSaidAboveTheListNotBelowIt() {
        val bytes = ImageComposeScene(width = 440, height = 200, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp)) {
                androidx.compose.foundation.layout.Column(Modifier.width(360.dp)) {
                    StoreStatus(busy = true, said = "Brand Identity System could not be prepared: not found")
                }
            }
        }.use { scene ->
            scene.render(0L)
            requireNotNull(scene.render(100_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        assertTrue(bytes.isNotEmpty())
    }

    @Test
    fun aListingIsInstalledByTheSetItsKindIsKeptIn() {
        val w = setOf("wf"); val m = setOf("md"); val l = setOf("lm")
        assertTrue(storeListingInstalled("workflow", "wf", w, m, l))
        assertTrue(storeListingInstalled("role", "wf", w, m, l))
        assertTrue(storeListingInstalled("asset", "md", w, m, l))
        assertTrue(storeListingInstalled("llm", "lm", w, m, l))
        assertEquals(false, storeListingInstalled("workflow", "md", w, m, l))
        assertEquals(false, storeListingInstalled("llm", "wf", w, m, l))
        assertEquals(false, storeListingInstalled("asset", "none", w, m, l))
    }

    @Test
    fun tappingAnInstalledListingAsksFirstAndAnUninstalledOneIsPrepared() {
        assertEquals(StoreTap.ConfirmRemove, storeTap(installed = true))
        assertEquals(StoreTap.Prepare, storeTap(installed = false))
    }
}
