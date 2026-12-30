package com.hereliesaz.geministrator.azphalt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

class DeviceModelsTest {
    private fun model(id: String, needed: Long, runtime: DeviceModelRuntime = DeviceModelRuntime.LlamaCpp) =
        DeviceModel(id, id, "1.0.0", null, runtime, needed, needed)

    private fun detail(vararg assets: AzphaltAssetEntry) = AzphaltPackageDetail(
        id = "p", name = "P", version = "1.0.0", latest = "1.1.0", kind = "asset",
        manifest = AzphaltManifest(azphalt = "0.1", id = "p", name = "P", version = "1.1.0", kind = "asset", license = "MIT", compat = ">=0.1", assets = assets.toList()),
    )

    @Test
    fun aModelFitsWhenTheFreeMemoryHoldsWhatItNeeds() {
        assertEquals(DeviceModelFit.Fits, model("a", 10).fit(10))
        assertEquals(DeviceModelFit.TooBig, model("a", 10).fit(9))
        assertEquals(DeviceModelFit.Unknown, model("a", 10).fit(null))
    }

    @Test
    fun whatFitsComesFirstAndWhatNothingHereRunsIsLeftOut() {
        val all = listOf(model("large", 30), model("small", 5), model("other", 1, DeviceModelRuntime.LiteRtLm), model("middle", 10))
        assertEquals(listOf("small", "middle", "large"), all.runnableHere(setOf(DeviceModelRuntime.LlamaCpp), 12).map { it.id })
        assertEquals(emptyList(), all.runnableHere(emptySet(), 12))
    }

    @Test
    fun aPackageSaysWhatItTakes() {
        val gguf = deviceModelOf(detail(AzphaltAssetEntry(type = "gguf", byteSize = 3_000)))!!
        assertEquals(DeviceModelRuntime.LlamaCpp, gguf.runtime)
        assertEquals(3_000L, gguf.downloadBytes)
        assertEquals(4_000 + 256L * 1024 * 1024, gguf.neededBytes)
        assertEquals("1.1.0", gguf.version)

        val liteRtLm = deviceModelOf(
            detail(
                AzphaltAssetEntry(
                    type = "model", byteSize = 7,
                    params = Json.parseToJsonElement("""{"chatFormat":"qwen3","toolFormat":"hermes-json"}"""),
                    requirements = Json.parseToJsonElement("""{"minRamMB":2048}"""),
                ),
            ),
        )!!
        assertEquals(DeviceModelRuntime.LiteRtLm, liteRtLm.runtime)
        assertEquals(2_147_483_648L, liteRtLm.neededBytes)
    }

    @Test
    fun aModelThatIsNoLanguageModelOrHasNoSizeIsNotListed() {
        assertNull(deviceModelOf(detail(AzphaltAssetEntry(type = "onnx", byteSize = 7))))
        assertNull(deviceModelOf(detail(AzphaltAssetEntry(type = "gguf"))))
        assertNull(deviceModelOf(detail()))
    }

    @Test
    fun aSizeIsSaidToOneDecimal() {
        assertEquals("0.3 GB", gigabytes(343_490_560))
        assertEquals("12.1 GB", gigabytes(12_109_566_624))
    }
}
