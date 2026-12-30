package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.providers.gguf.LocalGguf
import com.hereliesaz.geministrator.providers.lfm.LfmModelProfile
import com.hereliesaz.geministrator.providers.lfm.LocalChatFormat
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The openly licensed models of the Store that run on the keeper's own device: each pinned to a commit by https URL, SHA-256 and exact size, its
 * licence shipped, and of a kind the app can run.
 */
class DeviceModelPackagesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "docs/azphalt-packages") }.first { it.isDirectory }

    private class Pin(val path: String, val bytes: Long, val sha256: String)

    private val gguf = mapOf(
        "qwen3-0-6b-gguf-q8" to Pin("Qwen/Qwen3-0.6B-GGUF/Qwen3-0.6B-Q8_0.gguf", 639_446_688L, "9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031"),
        "qwen3-1-7b-gguf-q8" to Pin("Qwen/Qwen3-1.7B-GGUF/Qwen3-1.7B-Q8_0.gguf", 1_834_426_016L, "061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a"),
        "qwen3-4b-gguf-q4km" to Pin("Qwen/Qwen3-4B-GGUF/Qwen3-4B-Q4_K_M.gguf", 2_497_280_256L, "7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5"),
        "qwen3-8b-gguf-q4km" to Pin("Qwen/Qwen3-8B-GGUF/Qwen3-8B-Q4_K_M.gguf", 5_027_783_488L, "d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785"),
        "gpt-oss-20b-gguf-mxfp4" to Pin("ggml-org/gpt-oss-20b-GGUF/gpt-oss-20b-MXFP4.gguf", 12_109_566_624L, "27cd6c432c7672cb812a92f611cf3ba7bbc35928262bb1e1253ff4ee6ae35901"),
    )
    private val liteRtLm = mapOf(
        "qwen3-0-6b" to Pin("litert-community/Qwen3-0.6B/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm", 343_490_560L, "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0"),
        "qwen3-1-7b" to Pin("litert-community/Qwen3-1.7B/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm", 977_184_032L, "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8"),
        "qwen3-4b" to Pin("litert-community/Qwen3-4B/qwen3_4b_mixed_int4.litertlm", 2_272_935_936L, "4877b236f09c0b519958612afeb3c6fc6575c7ce56080d0d3a5406150e0ff9ce"),
    )

    private fun manifest(slug: String): AzphaltManifest = json.decodeFromString(File(root, "$slug/manifest.json").readText())

    private fun detail(slug: String): AzphaltPackageDetail =
        manifest(slug).let { AzphaltPackageDetail(id = it.id, name = it.name, version = it.version, kind = it.kind, manifest = it) }

    @Test
    fun eachIsPinnedLicensedAndListed() {
        for ((slug, pin) in gguf + liteRtLm) {
            val manifest = manifest(slug)
            assertEquals("com.hereliesaz.aive.model.$slug", manifest.id)
            assertTrue("com.hereliesaz.aive" in manifest.targetApps, slug)
            val asset = manifest.assets.orEmpty().single()
            assertTrue(asset.isModelAsset(), slug)
            val url = assertNotNull(asset.remoteUrl)
            assertTrue(Regex("^https://huggingface\\.co/.+/resolve/[0-9a-f]{40}/[^/]+$").matches(url), url)
            assertEquals("https://huggingface.co/" + pin.path, url.replace(Regex("/resolve/[0-9a-f]{40}/"), "/"))
            assertEquals(pin.bytes, asset.byteSize)
            assertEquals(pin.sha256, azphaltSha256Hex(asset.checksum))

            val license = assertNotNull(asset.license(), slug)
            assertEquals("Apache-2.0", license.spdx)
            assertFalse(license.needsAcceptance, slug)
            val digest = MessageDigest.getInstance("SHA-256").digest(File(root, "$slug/LICENSE").readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals("sha256-$digest", manifest.files.getValue("LICENSE"), slug)

            val summary = json.decodeFromString<AzphaltPackageSummary>(
                """{"id":"${manifest.id}","name":"${manifest.name}","version":"${manifest.version}","kind":"asset","types":["${asset.type}"]}""",
            )
            assertTrue(summary.isModelAssetPackage() && summary.isShownInShop(), slug)
        }
    }

    @Test
    fun aGgufPackageSaysTheMemoryTheAppStartsItWith() {
        for ((slug, pin) in gguf) {
            val model = assertNotNull(deviceModelOf(detail(slug)), slug)
            assertEquals(DeviceModelRuntime.LlamaCpp, model.runtime)
            assertEquals(LocalGguf.neededBytes(pin.bytes), model.neededBytes)
            val said = manifest(slug).assets.orEmpty().single().requirements!!.jsonObject.getValue("minRamMB").jsonPrimitive.int
            assertEquals((model.neededBytes + 1_048_575) / 1_048_576, said.toLong(), slug)
        }
    }

    @Test
    fun aLiteRtLmPackageIsInAFormatTheAppWrites() {
        for (slug in liteRtLm.keys) {
            val profile = assertNotNull(LfmModelProfile.fromAsset(manifest(slug).assets.orEmpty().single()), slug)
            assertEquals(LocalChatFormat.Qwen3, profile.format)
            assertEquals(4096, profile.contextTokens)
            assertEquals(DeviceModelRuntime.LiteRtLm, assertNotNull(deviceModelOf(detail(slug))).runtime)
        }
    }
}
