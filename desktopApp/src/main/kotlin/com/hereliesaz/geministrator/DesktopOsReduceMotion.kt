package com.hereliesaz.geministrator

import java.util.concurrent.TimeUnit

/**
 * The operating system's own "reduce motion" preference, asked of the system once at start, in the background (the JVM has no portable
 * call for it). macOS: Accessibility's Reduce motion. GNOME and others reading GSettings: animations turned off. Windows: the
 * "Animation effects" setting (`SystemParametersInfo` `SPI_GETCLIENTAREAANIMATION`). A system that cannot be asked, or does not
 * answer in time, counts as not asking for reduced motion; the `AIVE_REDUCE_MOTION` switch and the keeper's own switch still apply.
 */
internal object DesktopOsReduceMotion {
    /** What each system prints for its own preference, read as "reduce motion is on". */
    internal fun reducesMotion(osName: String, output: String): Boolean {
        val text = output.trim().lowercase()
        return when (kind(osName)) {
            Kind.Mac -> text == "1"
            Kind.Windows -> text == "false"
            Kind.Linux -> text == "false"
            Kind.Other -> false
        }
    }

    internal enum class Kind { Mac, Windows, Linux, Other }

    internal fun kind(osName: String): Kind {
        val os = osName.lowercase()
        return when {
            "mac" in os || "darwin" in os -> Kind.Mac
            "win" in os -> Kind.Windows
            "linux" in os -> Kind.Linux
            else -> Kind.Other
        }
    }

    /** The command that prints the preference on this system, or null where there is none. */
    internal fun command(osName: String): List<String>? = when (kind(osName)) {
        Kind.Mac -> listOf("defaults", "read", "com.apple.universalaccess", "reduceMotion")
        Kind.Linux -> listOf("gsettings", "get", "org.gnome.desktop.interface", "enable-animations")
        Kind.Windows -> listOf(
            "powershell", "-NoProfile", "-NonInteractive", "-Command",
            "Add-Type -Name N -Namespace W -MemberDefinition '[DllImport(\"user32.dll\")] public static extern bool SystemParametersInfo(uint a, uint b, ref bool c, uint d);'; " +
                "\$v = \$false; [void][W.N]::SystemParametersInfo(0x1042, 0, [ref]\$v, 0); \$v",
        )
        Kind.Other -> null
    }

    /** Asks the system on a daemon thread and turns [onReduced] on when it says so; never throws and never waits for the window. */
    fun askInBackground(osName: String = System.getProperty("os.name").orEmpty(), onReduced: () -> Unit) {
        val command = command(osName) ?: return
        Thread {
            val answer = runCatching {
                val process = ProcessBuilder(command).redirectErrorStream(true).start()
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    ""
                } else process.inputStream.bufferedReader().use { it.readText() }
            }.getOrDefault("")
            if (reducesMotion(osName, answer)) onReduced()
        }.apply { isDaemon = true; name = "aive-os-reduce-motion" }.start()
    }

    private const val TIMEOUT_SECONDS = 5L
}
