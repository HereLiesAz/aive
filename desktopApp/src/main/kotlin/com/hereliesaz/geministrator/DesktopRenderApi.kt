package com.hereliesaz.geministrator

/**
 * What Skiko should draw the window with, or null to leave it its own choice. Its choice on Windows, Direct3D, tore a band across the window on a
 * laptop with Intel and NVIDIA graphics; OpenGL did not. A renderer already asked for by name ([asked]) is kept.
 */
internal fun preferredRenderApi(osName: String, asked: String?): String? = "OPENGL".takeIf { asked == null && osName.startsWith("Windows") }

/** Sets [preferredRenderApi]; only before the first window, which is when Skiko reads it. */
internal fun chooseRenderApi() {
    val asked = System.getProperty("skiko.renderApi") ?: System.getenv("SKIKO_RENDER_API")
    preferredRenderApi(System.getProperty("os.name").orEmpty(), asked)?.let { System.setProperty("skiko.renderApi", it) }
}
