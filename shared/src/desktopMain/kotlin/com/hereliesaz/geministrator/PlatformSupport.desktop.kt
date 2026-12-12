package com.hereliesaz.geministrator

internal actual fun <T> withPlatformLock(lock: Any, block: () -> T): T = synchronized(lock) { block() }

internal actual fun normalizeNfc(text: String): String = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)

internal actual fun deviceUtcOffsetMinutes(): Int = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000

internal actual fun spatialSurfaceIsBehindCompose(): Boolean = false

/** `-Daive.hud=immersive` shows the phone layout on the desktop, to look at it. */
internal actual fun isDesktopApp(): Boolean = System.getProperty("aive.hud") != "immersive"

internal actual fun isDesktopClassDevice(): Boolean = true

internal actual fun freeHeapBytes(): Long? = Runtime.getRuntime().let { it.maxMemory() - (it.totalMemory() - it.freeMemory()) }
