package aive.build

import java.awt.AlphaComposite
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import javax.imageio.ImageIO
import kotlin.math.roundToInt

object BrandAssets {
    private val icoSizes = listOf(16, 24, 32, 48, 64, 128, 256)
    private val icnsSizes = listOf(
        "icp4" to 16,
        "icp5" to 32,
        "icp6" to 64,
        "ic07" to 128,
        "ic08" to 256,
        "ic09" to 512,
        "ic10" to 1024,
    )

    /** The window and taskbar sizes the desktop app hands the OS, so none has to scale one big picture down. */
    val windowIconSizes = listOf(16, 24, 32, 48, 64, 128, 256, 512)

    /**
     * The creature on its black plate (the same black the Android launcher icons sit on), as a rounded square: [inset] of the
     * canvas is left clear on every side (macOS icons keep about a tenth), and [rounded] is false for a full-bleed square.
     */
    fun plate(source: BufferedImage, size: Int, inset: Double = 0.0, rounded: Boolean = true): BufferedImage {
        val output = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val graphics = output.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            val edge = size * (1.0 - 2 * inset)
            val origin = size * inset
            val radius = if (rounded) edge * 0.2237 else 0.0
            val shape = java.awt.geom.RoundRectangle2D.Double(origin, origin, edge, edge, radius * 2, radius * 2)
            graphics.color = java.awt.Color.BLACK
            graphics.fill(shape)
            graphics.clip = shape
            val art = scaleSmooth(source, edge.roundToInt().coerceAtLeast(1))
            graphics.drawImage(art, origin.roundToInt(), origin.roundToInt(), null)
        } finally {
            graphics.dispose()
        }
        return output
    }

    fun generateDesktop(source: File, outputDir: File) {
        val image = readSource(source)
        outputDir.mkdirs()
        writePng(plate(image, 512), outputDir.resolve("aive-icon-color.png"))
        windowIconSizes.forEach { size -> writePng(plate(image, size), outputDir.resolve("aive-icon-$size.png")) }
        writeIco(image, outputDir.resolve("aive-icon.ico"))
        writeIcns(image, outputDir.resolve("aive-icon.icns"))
    }

    fun generateWeb(source: File, outputDir: File) {
        val image = readSource(source)
        outputDir.mkdirs()
        // The tab's icon is a rounded plate; the installed app's icons are full-bleed squares the launcher masks (manifest purpose "maskable").
        writePng(plate(image, 64), outputDir.resolve("aive-icon-64.png"))
        listOf(192, 512).forEach { size ->
            writePng(plate(image, size, rounded = false), outputDir.resolve("aive-icon-$size.png"))
        }
    }

    /** The static logo shown while the app starts, fitted within [maxDimension] square. */
    fun generateSplashLogo(
        logoSource: File,
        outputDir: File,
        maxDimension: Int = 320,
    ) {
        require(maxDimension > 0)
        val logo = readSource(logoSource)
        val scale = minOf(1.0, maxDimension.toDouble() / maxOf(logo.width, logo.height).toDouble())
        val width = (logo.width * scale).roundToInt().coerceAtLeast(1)
        val height = (logo.height * scale).roundToInt().coerceAtLeast(1)
        outputDir.mkdirs()
        writePng(fitIntoCanvas(logo, width, height), outputDir.resolve(SPLASH_LOGO_FILE))
    }

    const val SPLASH_LOGO_FILE: String = "aive_splash_logo.png"

    private fun readSource(source: File): BufferedImage {
        require(source.isFile) { "Brand source does not exist: ${source.absolutePath}" }
        return requireNotNull(ImageIO.read(source)) { "Brand source is not a readable image: ${source.absolutePath}" }
    }

    private fun fitIntoCanvas(source: BufferedImage, width: Int, height: Int): BufferedImage {
        val output = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = output.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val scale = minOf(width.toDouble() / source.width, height.toDouble() / source.height)
            val drawWidth = (source.width * scale).roundToInt().coerceAtLeast(1)
            val drawHeight = (source.height * scale).roundToInt().coerceAtLeast(1)
            val x = (width - drawWidth) / 2
            val y = (height - drawHeight) / 2
            graphics.drawImage(source, x, y, drawWidth, drawHeight, null)
        } finally {
            graphics.dispose()
        }
        return output
    }

    private fun resize(source: BufferedImage, size: Int): BufferedImage = fitIntoCanvas(source, size, size)

    /** Halves the picture until one step from [size], then fits it: a big source scaled to 16 px in one go aliases. */
    private fun scaleSmooth(source: BufferedImage, size: Int): BufferedImage {
        var current = source
        while (current.width / 2 >= size && current.height / 2 >= size) {
            current = resize(current, current.width / 2, current.height / 2)
        }
        return fitIntoCanvas(current, size, size)
    }

    private fun resize(source: BufferedImage, width: Int, height: Int): BufferedImage {
        val output = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = output.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.drawImage(source, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return output
    }

    private fun writePng(image: BufferedImage, output: File) {
        output.parentFile?.mkdirs()
        check(ImageIO.write(image, "png", output)) { "No PNG writer available" }
    }

    private fun pngBytes(image: BufferedImage): ByteArray = ByteArrayOutputStream().use { bytes ->
        check(ImageIO.write(image, "png", bytes)) { "No PNG writer available" }
        bytes.toByteArray()
    }

    private fun writeIco(source: BufferedImage, output: File) {
        val images = icoSizes.map { size -> size to pngBytes(plate(source, size)) }
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { stream ->
            stream.writeLe16(0)
            stream.writeLe16(1)
            stream.writeLe16(images.size)

            var offset = 6 + images.size * 16
            images.forEach { (size, bytes) ->
                stream.write(if (size >= 256) 0 else size)
                stream.write(if (size >= 256) 0 else size)
                stream.write(0)
                stream.write(0)
                stream.writeLe16(1)
                stream.writeLe16(32)
                stream.writeLe32(bytes.size)
                stream.writeLe32(offset)
                offset += bytes.size
            }
            images.forEach { (_, bytes) -> stream.write(bytes) }
        }
    }

    private fun writeIcns(source: BufferedImage, output: File) {
        val entries = icnsSizes.map { (type, size) -> type to pngBytes(plate(source, size, inset = 0.098)) }
        val totalLength = 8 + entries.sumOf { (_, bytes) -> 8 + bytes.size }
        output.parentFile?.mkdirs()
        DataOutputStream(FileOutputStream(output)).use { stream ->
            stream.writeBytes("icns")
            stream.writeInt(totalLength)
            entries.forEach { (type, bytes) ->
                stream.writeBytes(type)
                stream.writeInt(8 + bytes.size)
                stream.write(bytes)
            }
        }
    }

    private fun OutputStream.writeLe16(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun OutputStream.writeLe32(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }
}
