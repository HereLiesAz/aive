package com.hereliesaz.geministrator

import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Attached pictures on the desktop, kept in [folder]. Skia (which draws the app) reads JPEG, PNG, GIF, WebP and BMP; TIFF goes
 * through ImageIO, and HEIC or AVIF through a converter the machine already has (sips on macOS, ImageMagick elsewhere).
 */
internal class DesktopPromptImages(private val folder: File) : PromptImageStore {
    override fun save(id: String, bytes: ByteArray) {
        folder.mkdirs()
        File(folder, id).writeBytes(bytes)
    }

    override fun load(id: String): ByteArray? = File(folder, id).takeIf { it.isFile }?.readBytes()

    override fun convert(bytes: ByteArray, maxBytes: Int): ByteArray? {
        return runCatching {
        val source = decode(bytes) ?: error("not a picture this machine reads")
        var scale = minOf(1f, PromptImages.LONG_EDGE.toFloat() / maxOf(source.width, source.height))
        var quality = 85
        var jpeg: ByteArray
        while (true) {
            val width = (source.width * scale).toInt().coerceAtLeast(1)
            val height = (source.height * scale).toInt().coerceAtLeast(1)
            val surface = Surface.makeRasterN32Premul(width, height)
            // JPEG has no transparency: what was see-through is white.
            surface.canvas.clear(Color.WHITE)
            surface.canvas.drawImageRect(
                source,
                Rect.makeWH(source.width.toFloat(), source.height.toFloat()),
                Rect.makeWH(width.toFloat(), height.toFloat()),
                SamplingMode.MITCHELL,
                null,
                true,
            )
            jpeg = surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, quality)?.bytes ?: error("could not encode")
            if (jpeg.size <= maxBytes || maxOf(width, height) <= 64) break
            scale *= 0.75f
            quality = 75
        }
        jpeg
        }.getOrNull()
    }

    private fun decode(bytes: ByteArray): Image? =
        runCatching { Image.makeFromEncoded(bytes) }.getOrNull()
            ?: viaImageIo(bytes)
            ?: viaConverter(bytes)

    private fun viaImageIo(bytes: ByteArray): Image? = runCatching {
        val read = ImageIO.read(bytes.inputStream()) ?: error("unknown to ImageIO")
        val png = ByteArrayOutputStream().also { ImageIO.write(read, "png", it) }.toByteArray()
        Image.makeFromEncoded(png)
    }.getOrNull()

    private fun viaConverter(bytes: ByteArray): Image? {
        val input = File.createTempFile("aive-picture", ".heic")
        val output = File.createTempFile("aive-picture", ".jpg")
        return try {
            input.writeBytes(bytes)
            val commands = listOf(
                listOf("sips", "-s", "format", "jpeg", input.path, "--out", output.path),
                listOf("magick", input.path, output.path),
                listOf("heif-convert", input.path, output.path),
            )
            commands.firstNotNullOfOrNull { command ->
                runCatching {
                    output.delete()
                    val process = ProcessBuilder(command)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                    if (!process.waitFor(30, TimeUnit.SECONDS)) process.destroyForcibly()
                    Image.makeFromEncoded(output.readBytes())
                }.getOrNull()
            }
        } finally {
            input.delete()
            output.delete()
        }
    }
}
