package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.inference.LiteRtLmContainer
import com.hereliesaz.geministrator.inference.SettingsInferenceStateStore
import com.hereliesaz.geministrator.providers.lfm.InstalledLocalLlms
import com.russhwolf.settings.MapSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/** The Store's model installer, as a computer sets it up. */
class LocalModelPackageInstallerTest {
    private val root = Files.createTempDirectory("aive-store-models").toFile()
    private val state = SettingsInferenceStateStore(MapSettings())
    private val served = mutableMapOf<String, ByteArray>()
    private val asked = mutableListOf<String>()
    private val released = mutableListOf<String>()

    private val installer = LocalModelPackageInstaller(
        root = root,
        records = FileInstalledModelRecords(File(root, "installed.v1.json")),
        download = { url, output, _, _ ->
            asked += url
            output.apply { writeBytes(served.getValue(url)) }
        },
        platform = "desktop",
        supportedAssetTypes = setOf("gguf", "model"),
        hasRuntime = LiteRtLmContainer::isRuntime,
        release = { released += it },
        inferenceState = state,
    )

    @BeforeTest
    fun start() = InstalledLocalLlms.useSettings(MapSettings())

    @AfterTest
    fun end() {
        InstalledLocalLlms.useSettings(MapSettings())
        root.deleteRecursively()
    }

    private fun prepared(version: String, asset: AzphaltAssetEntry): AzphaltPreparedModelInstall {
        val manifest = AzphaltManifest(azphalt = "0.1", id = ID, name = "Test model", version = version, kind = "asset", license = "MIT", compat = ">=0.1", assets = listOf(asset))
        return AzphaltPreparedModelInstall(
            repositoryUrl = "https://store.example",
            detail = AzphaltPackageDetail(id = ID, name = "Test model", version = version, kind = "asset", manifest = manifest),
            version = version,
            verification = AzphaltPackageVerification(VerifiedAzphaltPackage(manifest, emptyMap(), signed = false), trusted = true, trustReason = "", publisherChanged = false),
            assets = listOf(asset),
        )
    }

    private fun gguf(url: String, content: String, bytes: Long? = null): AzphaltAssetEntry {
        served[url] = content.encodeToByteArray()
        return AzphaltAssetEntry(type = "gguf", role = "on-device-llm", remoteUrl = url, checksum = "sha256-" + "a".repeat(64), byteSize = bytes)
    }

    private fun liteRtLm(url: String, runtime: String): AzphaltAssetEntry {
        served[url] = "LITERTLM model".encodeToByteArray()
        return AzphaltAssetEntry(
            type = "model", remoteUrl = url, checksum = "sha256-" + "b".repeat(64),
            params = Json.parseToJsonElement("""{"chatFormat":"qwen3","toolFormat":"hermes-json"}"""),
            requirements = Json.parseToJsonElement("""{"runtime":"$runtime"}"""),
        )
    }

    private fun file(installed: InstalledAzphaltModelPackage) = File(root, installed.files.single().relativePath)

    @Test
    fun aGgufModelIsKeptWhereItCanBeRunAndRemovedWhole() = runBlocking<Unit> {
        val done = installer.install(prepared("1.0.0", gguf("https://files.example/model.gguf", "GGUF one")), 1L)
        assertContentEquals("GGUF one".encodeToByteArray(), file(done).readBytes())
        assertEquals(listOf(done), installer.installed())
        assertNotNull(state.model(done.files.single().logicalModelId))
        // It is started from the Store, not chosen as a LiteRT-LM model.
        assertTrue(InstalledLocalLlms.all().isEmpty())

        released.clear()
        installer.remove(ID)
        assertEquals(listOf(ID), released)
        assertFalse(file(done).exists())
        assertTrue(installer.installed().isEmpty())
        assertNull(state.model(done.files.single().logicalModelId))
    }

    @Test
    fun aFileThatIsNotWhatItsTypeSaysIsRefusedAndTheVersionBeforeStays() = runBlocking<Unit> {
        val first = installer.install(prepared("1.0.0", gguf("https://files.example/model.gguf", "GGUF one")), 1L)
        assertFailsWith<IllegalArgumentException> {
            installer.install(prepared("1.1.0", gguf("https://files.example/next.gguf", "<html>")), 2L)
        }
        assertEquals(listOf(first), installer.installed())
        assertTrue(file(first).isFile)
        assertNotNull(state.model(first.files.single().logicalModelId))
    }

    @Test
    fun aNewVersionTakesThePlaceOfTheOneBefore() = runBlocking<Unit> {
        val first = installer.install(prepared("1.0.0", gguf("https://files.example/model.gguf", "GGUF one")), 1L)
        val second = installer.install(prepared("1.1.0", gguf("https://files.example/model.gguf", "GGUF two")), 2L)
        assertEquals("GGUF two", file(second).readText())
        assertFalse(file(first).exists())
        assertEquals(listOf(second), installer.installed())
    }

    @Test
    fun aLiteRtLmModelIsListedAsAMind() = runBlocking<Unit> {
        val done = installer.install(prepared("1.0.0", liteRtLm("https://files.example/model.litertlm", "litert-lm")), 1L)
        assertEquals(file(done).absolutePath, InstalledLocalLlms.all().single().artifactPath)
        installer.remove(ID)
        assertTrue(InstalledLocalLlms.all().isEmpty())
    }

    @Test
    fun aModelNothingHereRunsIsRefusedBeforeItIsDownloaded() = runBlocking<Unit> {
        assertFailsWith<IllegalArgumentException> { installer.install(prepared("1.0.0", liteRtLm("https://files.example/model.onnx", "onnxruntime")), 1L) }
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aModelTheDiskCannotHoldIsRefusedBeforeItIsDownloaded() = runBlocking<Unit> {
        val failure = assertFailsWith<IllegalStateException> {
            installer.install(prepared("1.0.0", gguf("https://files.example/model.gguf", "GGUF", bytes = Long.MAX_VALUE / 4)), 1L)
        }
        assertTrue("free storage" in failure.message.orEmpty(), failure.message)
        assertTrue(asked.isEmpty())
        assertNull(LocalModelPackageInstaller.roomProblem(1_000, 1_000_000_000))
    }

    @Test
    fun aListThatCannotBeReadIsKeptAndNotWrittenOver() = runBlocking<Unit> {
        val list = File(root, "installed.v1.json")
        list.writeText("not a list")
        assertTrue(installer.installed().isEmpty())
        assertEquals("not a list", File(root, "installed.v1.json.corrupt").readText())
        assertFailsWith<IllegalStateException> { installer.install(prepared("1.0.0", gguf("https://files.example/model.gguf", "GGUF one")), 1L) }
        assertEquals("not a list", list.readText())
    }

    private companion object {
        const val ID = "com.example.model"
    }
}
