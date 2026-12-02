package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Image
import java.awt.Taskbar
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * The app's icon as the window system wants it: every size the build generates from `branding/aive_logo.png` (`BrandAssets.windowIconSizes`,
 * on the classpath as `aive-icon-<size>.png`), so a title bar, a taskbar and an alt-tab list each take the size that suits them instead of
 * scaling one big picture down.
 */
internal object DesktopIcons {
    private val sizes = listOf(16, 24, 32, 48, 64, 128, 256, 512)

    /** Every size, for `Window.setIconImages`. */
    val images: List<Image> by lazy { sizes.mapNotNull { load(it) } }

    /** The largest, for Compose's `Window(icon = ...)`. */
    val painter: BitmapPainter? by lazy {
        (load(512) as? BufferedImage)?.let { BitmapPainter(it.toComposeImageBitmap()) }
    }

    /** The Dock (macOS) and the taskbar where the platform lets the app set it, for a run that is not an installed app. */
    fun applyToTaskbar() {
        runCatching {
            if (Taskbar.isTaskbarSupported()) {
                val taskbar = Taskbar.getTaskbar()
                if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                    images.lastOrNull()?.let { taskbar.iconImage = it }
                }
            }
        }
    }

    private fun resource(size: Int) =
        requireNotNull(Thread.currentThread().contextClassLoader.getResource("aive-icon-$size.png")) { "aive-icon-$size.png is not on the classpath" }

    private fun load(size: Int): Image? = runCatching { ImageIO.read(resource(size)) }.getOrNull()
}
