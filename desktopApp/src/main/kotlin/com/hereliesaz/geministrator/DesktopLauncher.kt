package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.platform.LibraryTelemetry

/**
 * Desktop bootstrap. Started as `entire-agent <subcommand>`, it is Entire's `entire-agent-aive` plugin instead, with no window;
 * otherwise it runs the app. The app's windows take their icon from [DesktopIcons] (`Main.kt`).
 */
fun main(args: Array<String>) {
    LibraryTelemetry.switchOff()
    if (args.firstOrNull() == ENTIRE_AGENT_ARGUMENT) {
        kotlin.system.exitProcess(runEntireAgentPlugin(args.drop(1)))
    }
    Class.forName("com.hereliesaz.geministrator.MainKt")
        .getDeclaredMethod("main")
        .invoke(null)
}
