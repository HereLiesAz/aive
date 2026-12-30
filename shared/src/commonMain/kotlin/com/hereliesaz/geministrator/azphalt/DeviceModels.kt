package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.providers.gguf.LocalGguf
import com.hereliesaz.geministrator.providers.lfm.LfmModelProfile
import kotlin.math.roundToLong

/** What runs a Store model on this device. */
enum class DeviceModelRuntime {
    /** A GGUF file, run by llama.cpp (docs/Local-GGUF.md). */
    LlamaCpp,

    /** A LiteRT-LM file, run inside the app (docs/Liquid-LFM3.md). */
    LiteRtLm,
}

/** A language model in the Store that can run on the keeper's own device, with what it takes. */
data class DeviceModel(
    val id: String,
    val name: String,
    val version: String,
    val description: String?,
    val runtime: DeviceModelRuntime,
    val downloadBytes: Long,
    /** The free memory it is started with. */
    val neededBytes: Long,
)

/** Whether a model fits in the memory that is free. */
enum class DeviceModelFit { Fits, TooBig, Unknown }

/** [availableBytes] is null where the device's free memory cannot be read. */
fun DeviceModel.fit(availableBytes: Long?): DeviceModelFit = when {
    availableBytes == null -> DeviceModelFit.Unknown
    availableBytes >= neededBytes -> DeviceModelFit.Fits
    else -> DeviceModelFit.TooBig
}

/** Those a [runtimes] here can run, the ones that fit first, and the smaller before the larger in each part. */
fun List<DeviceModel>.runnableHere(runtimes: Set<DeviceModelRuntime>, availableBytes: Long?): List<DeviceModel> =
    filter { it.runtime in runtimes }
        .sortedWith(compareBy({ it.fit(availableBytes) == DeviceModelFit.TooBig }, { it.neededBytes }, { it.name }))

/** What [detail]'s package takes to run here, or null when it holds no language model the app runs, or does not say how big it is. */
internal fun deviceModelOf(detail: AzphaltPackageDetail): DeviceModel? {
    val assets = detail.manifest?.assets.orEmpty().filter { it.isModelAsset() }
    if (assets.isEmpty()) return null
    val bytes = assets.sumOf { asset -> asset.byteSize ?: asset.files.sumOf { it.byteSize ?: 0L } }
    if (bytes <= 0L) return null
    val profile = assets.singleOrNull()?.let(LfmModelProfile::fromAsset)
    val (runtime, needed) = when {
        assets.all { it.type.equals("gguf", ignoreCase = true) } -> DeviceModelRuntime.LlamaCpp to LocalGguf.neededBytes(bytes)
        profile != null -> DeviceModelRuntime.LiteRtLm to profile.minRamMegabytes * 1_048_576L
        else -> return null
    }
    return DeviceModel(detail.id, detail.name, detail.latest ?: detail.version, detail.description, runtime, bytes, needed)
}

/** [bytes] to one decimal, in gigabytes: "2.5 GB". */
internal fun gigabytes(bytes: Long): String {
    val tenths = (bytes / 100_000_000.0).roundToLong()
    return "${tenths / 10}.${tenths % 10} GB"
}
