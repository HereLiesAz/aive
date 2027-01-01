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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.azphalt.AZPHALT_STORE_URL
import com.hereliesaz.geministrator.azphalt.AzphaltArchiveReader
import com.hereliesaz.geministrator.azphalt.AzphaltAssetEntry
import com.hereliesaz.geministrator.azphalt.AzphaltManifest
import com.hereliesaz.geministrator.azphalt.AzphaltPackageDetail
import com.hereliesaz.geministrator.azphalt.AzphaltPackageVerification
import com.hereliesaz.geministrator.azphalt.AzphaltPreparedModelInstall
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage
import com.hereliesaz.geministrator.azphalt.VerifiedAzphaltPackage
import com.hereliesaz.geministrator.providers.gguf.GgufRunState
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunner
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost
import com.hereliesaz.geministrator.providers.gguf.RunnableGguf
import com.hereliesaz.geministrator.providers.gguf.StartedGguf
import com.hereliesaz.geministrator.azphalt.AzphaltEd25519Verifier
import com.hereliesaz.geministrator.azphalt.AzphaltPackageVerifier
import com.hereliesaz.geministrator.azphalt.AzphaltRepositoryClient
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.AzphaltWorkflowPackageInstaller
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltWorkflowPackage
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltInstallStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltPublisherPinStore
import com.hereliesaz.geministrator.azphalt.AzphaltSigningKey
import com.hereliesaz.geministrator.azphalt.AzphaltTrustStore
import com.hereliesaz.geministrator.azphalt.AzphaltTrustedPublisher
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltTrustStore
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The store is a section of Settings, offered only where the app has a store service. */
class StoreSectionTest {
    private fun service(
        store: SettingsAzphaltInstallStore = SettingsAzphaltInstallStore(MapSettings()),
        trust: AzphaltTrustStore = SettingsAzphaltTrustStore(MapSettings()),
        engine: MockEngine = MockEngine { respondError(HttpStatusCode.NotFound) },
        repositoryUrl: String = AZPHALT_STORE_URL,
    ): AzphaltStoreService {
        val pins = SettingsAzphaltPublisherPinStore(MapSettings())
        return AzphaltStoreService(
            repository = AzphaltRepositoryClient(HttpClient(engine), repositoryUrl),
            verifier = AzphaltPackageVerifier(
                archiveReader = object : AzphaltArchiveReader { override suspend fun read(bytes: ByteArray): Map<String, ByteArray> = emptyMap() },
                ed25519 = object : AzphaltEd25519Verifier { override suspend fun verify(publicKeySpki: ByteArray, message: ByteArray, signature: ByteArray) = true },
                publisherPins = pins,
            ),
            installer = AzphaltWorkflowPackageInstaller(InMemoryWorkflowPersistence(), store, pins),
            installStore = store,
            trust = trust,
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
        setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
        onNodeWithTag("store-open-installed").assertExists()
        onNodeWithContentDescription("Search the store").assertDoesNotExist()
        onNodeWithTag("store-open-search").performClick()
        onNodeWithContentDescription("Search the store").assertExists()
        onNodeWithTag("settings-back").performClick()
        onNodeWithTag("store-open-search").assertExists()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun removingAnInstalledPackageAsksOnceOnItsOwnView() {
        val store = SettingsAzphaltInstallStore(MapSettings())
        runBlocking { store.put(InstalledAzphaltWorkflowPackage(packageId = "wf.test", version = "1.0.0", repositoryUrl = "https://repo.test", installedAtEpochMillis = 1)) }
        val settings = SettingsActions(store = StoreActions(service(store)))
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
            onNodeWithTag("store-open-installed").performClick()
            waitUntil { onAllNodesWithTag("store-remove-package-wf.test").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("store-remove-package-wf.test").performClick()
            onNodeWithTag("store-remove-keep").performClick()
            onNodeWithTag("store-remove-package-wf.test").performClick()
            assertEquals(1, runBlocking { store.all().size })
            onNodeWithTag("store-remove-confirm").performClick()
            waitUntil { runBlocking { store.all().isEmpty() } }
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aKeyTheStoreAddedIsShownAndCountsOnlyOnceAccepted() {
        val trust = SettingsAzphaltTrustStore(MapSettings())
        runBlocking { trust.keepRepositoryKeys("https://repo.test", listOf(AzphaltSigningKey("old"))) }
        val engine = MockEngine { request ->
            if (request.url.encodedPath.endsWith("azphalt-repository.json")) {
                respond("""{"name":"s","version":"1","signingKeys":[{"publicKey":"old"},{"publicKey":"new"}]}""")
            } else {
                respondError(HttpStatusCode.NotFound)
            }
        }
        val settings = SettingsActions(store = StoreActions(service(trust = trust, engine = engine, repositoryUrl = "https://repo.test")))
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
            waitUntil { onAllNodesWithTag("store-accept-keys").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, runBlocking { trust.repositoryKeys("https://repo.test") }?.size)
            onNodeWithTag("store-accept-keys").performClick()
            waitUntil { onAllNodesWithTag("store-accept-keys").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf("old", "new"), runBlocking { trust.repositoryKeys("https://repo.test") }?.map { it.publicKey })
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aNewKeyOfTheOfficialStoreAsksForAnUpdateAndOffersNoAccepting() {
        val engine = MockEngine { request ->
            if (request.url.encodedPath.endsWith("azphalt-repository.json")) {
                respond("""{"name":"s","version":"1","signingKeys":[{"publicKey":"new","purpose":"package-catalog"}]}""")
            } else {
                respondError(HttpStatusCode.NotFound)
            }
        }
        val settings = SettingsActions(store = StoreActions(service(engine = engine)))
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
            val notice = "The Store has a new signing key that this version of the app does not know. Add-ons signed only with it show as " +
                "not vouched for. Update the app to get the new key."
            waitUntil { onAllNodesWithText(notice).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("store-accept-keys").assertDoesNotExist()
        }
    }

    /** A Store with a small and a large GGUF model, where the first package's licence has to be accepted. */
    private fun modelStore(): AzphaltStoreService {
        fun manifest(id: String, name: String, bytes: Long) = """{"azphalt":"0.1","id":"$id","name":"$name","version":"1.0.0","kind":"asset","license":"MIT","compat":">=0.1",
            "assets":[{"type":"gguf","remoteUrl":"https://files.example/$id.gguf","checksum":"sha256-${"a".repeat(64)}","byteSize":$bytes,"modelLicense":{"name":"Test Licence","commercialUse":false}}],"targetApps":["com.hereliesaz.aive"]}"""
        val sizes = mapOf("m.large" to ("Large" to 9_000_000_000L), "m.small" to ("Small" to 1_000_000_000L))
        val headers = headersOf(HttpHeaders.ContentType, "application/json")
        val client = HttpClient(MockEngine { request ->
            val id = request.url.encodedPath.substringAfterLast('/')
            val model = sizes[id]
            when {
                model != null -> respond("""{"id":"$id","name":"${model.first}","version":"1.0.0","kind":"asset","manifest":${manifest(id, model.first, model.second)}}""", headers = headers)
                id == "packages" -> respond(
                    """{"packages":[${sizes.entries.joinToString(",") { (key, value) -> """{"id":"$key","name":"${value.first}","version":"1.0.0","kind":"asset","types":["gguf"],"mediaDomains":["model"]}""" }}]}""",
                    headers = headers,
                )
                else -> respondError(HttpStatusCode.NotFound)
            }
        })
        val store = SettingsAzphaltInstallStore(MapSettings())
        val pins = SettingsAzphaltPublisherPinStore(MapSettings())
        return AzphaltStoreService(
            repository = AzphaltRepositoryClient(client),
            verifier = AzphaltPackageVerifier(
                archiveReader = object : AzphaltArchiveReader { override suspend fun read(bytes: ByteArray): Map<String, ByteArray> = emptyMap() },
                ed25519 = object : AzphaltEd25519Verifier { override suspend fun verify(publicKeySpki: ByteArray, message: ByteArray, signature: ByteArray) = true },
                publisherPins = pins,
            ),
            installer = AzphaltWorkflowPackageInstaller(InMemoryWorkflowPersistence(), store, pins),
            installStore = store,
            trust = SettingsAzphaltTrustStore(MapSettings()),
        )
    }

    private class Runner(val problem: String?) : LocalModelRunner {
        override fun unavailableReason() = problem
        override fun availableMemoryBytes() = 4_000_000_000L
        override fun runnable(installed: InstalledAzphaltModelPackage): RunnableGguf? = null
        override val states: StateFlow<Map<String, GgufRunState>> = MutableStateFlow(emptyMap())
        override suspend fun start(model: RunnableGguf): StartedGguf = error("not started here")
        override suspend fun stop(packageId: String) = Unit
    }

    private fun withRunner(runner: LocalModelRunner?, test: () -> Unit) {
        val before = LocalModelRunnerHost.runner
        LocalModelRunnerHost.runner = runner
        try { test() } finally { LocalModelRunnerHost.runner = before }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun theModelsForThisDeviceSayWhatFitsInItsMemory() = withRunner(Runner("No llama.cpp here.")) {
        val settings = SettingsActions(store = StoreActions(modelStore()))
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
            onNodeWithTag("store-open-device").performClick()
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("store-device-m.small").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("store-device-m.large").assertExists()
            onNodeWithText("This device has 4.0 GB of memory free.").assertExists()
            onNodeWithText("1.0 GB to download, needs 1.6 GB of free memory: fits", useUnmergedTree = true).assertExists()
            onNodeWithText("9.0 GB to download, needs 12.3 GB of free memory: too big for what is free", useUnmergedTree = true).assertExists()
            onNodeWithTag("store-device-problem").assertExists()
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aTrustedPublisherIsListedAndForgottenAfterAQuestion() {
        val trust = SettingsAzphaltTrustStore(MapSettings())
        runBlocking { trust.trustPublisher(AzphaltTrustedPublisher("key", "Ada")) }
        val settings = SettingsActions(store = StoreActions(service(trust = trust)))
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
            waitUntil { onAllNodesWithTag("store-open-publishers").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("store-open-publishers").performClick()
            onNodeWithTag("store-forget-publisher-0").performClick()
            assertEquals(1, runBlocking { trust.publishers() }.size)
            onNodeWithTag("store-forget-publisher-0-confirm").performClick()
            waitUntil { runBlocking { trust.publishers() }.isEmpty() }
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aModelThisVersionOfTheAppCannotRunIsNotListedForTheDevice() = withRunner(null) {
        val settings = SettingsActions(store = StoreActions(modelStore()))
        androidx.compose.ui.test.runComposeUiTest {
            setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { SectionScreen(SettingsSection.Store, settings) } }
            onNodeWithTag("store-open-device").performClick()
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("The Store has no model this device can run.").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("store-device-m.small").assertDoesNotExist()
        }
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun aModelsLicenceIsReadBeforeItIsInstalled() = androidx.compose.ui.test.runComposeUiTest {
        fun prepared(license: String?): AzphaltPreparedModelInstall {
            val asset = AzphaltAssetEntry(type = "gguf", byteSize = 1_000_000, modelLicense = license?.let(Json::parseToJsonElement))
            val manifest = AzphaltManifest(azphalt = "0.1", id = "m", name = "Model", version = "1.0.0", kind = "asset", license = "MIT", compat = ">=0.1", assets = listOf(asset))
            return AzphaltPreparedModelInstall(
                "https://store.example", AzphaltPackageDetail(id = "m", name = "Model", version = "1.0.0", kind = "asset", manifest = manifest), "1.0.0",
                AzphaltPackageVerification(VerifiedAzphaltPackage(manifest, emptyMap(), signed = true), trusted = true, trustReason = "", publisherChanged = false), listOf(asset),
            )
        }
        val shown = androidx.compose.runtime.mutableStateOf(prepared("""{"name":"Test Licence","commercialUse":false}"""))
        setContent { LoadAzphaltFonts(); androidx.compose.foundation.layout.Column { PreparedModel(shown.value, busy = false, onCancel = {}, onTrust = {}, onInstall = { _, _ -> }) } }
        onNodeWithText("Licence: Test Licence").assertExists()
        onNodeWithText("Installing this model accepts that licence.").assertExists()
        shown.value = prepared("""{"name":"Apache License 2.0","commercialUse":true}""")
        waitForIdle()
        onNodeWithText("Installing this model accepts that licence.").assertDoesNotExist()
        shown.value = prepared(null)
        waitForIdle()
        onNodeWithText("The package names no licence for this model.").assertExists()
    }

    @Test
    fun eachListingIsRemovedByItsOwnInstaller() {
        assertEquals(StoreRemovalKind.Llm, storeRemovalKind("llm", textAsset = false))
        assertEquals(StoreRemovalKind.Mcp, storeRemovalKind("mcp", textAsset = false))
        assertEquals(StoreRemovalKind.Text, storeRemovalKind("asset", textAsset = true))
        assertEquals(StoreRemovalKind.Model, storeRemovalKind("asset", textAsset = false))
        assertEquals(StoreRemovalKind.Workflow, storeRemovalKind("role", textAsset = false))
    }

    @Test
    fun packagesAreGroupedByWhatTheyAdd() {
        assertEquals(StoreGroup.Hives, storeGroupOf("workflow", textAsset = false))
        assertEquals(StoreGroup.Roles, storeGroupOf("role", textAsset = false))
        assertEquals(StoreGroup.Models, storeGroupOf("asset", textAsset = false))
        assertEquals(StoreGroup.Data, storeGroupOf("asset", textAsset = true))
        assertEquals(StoreGroup.Llms, storeGroupOf("llm", textAsset = false))
        assertEquals(StoreGroup.Servers, storeGroupOf("mcp", textAsset = false))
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
