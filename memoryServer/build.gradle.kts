plugins {
    alias(libs.plugins.kotlinJvm)
    application
}

// `aive-memory`: the memory layers as a standalone local MCP server and hook command (docs/Memory-Plugin.md).
// It reuses the shared memory engine (SqlMemoryStore, GraphMemoryTool, the programmatic clerks) and the
// mcpBridge control transport for the optional second bank; it holds no second engine and opens no network
// connection of its own (the optional app bank is loopback only, through the bridge's transport).
dependencies {
    implementation(projects.mcpBridge)
    implementation(projects.shared)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("com.hereliesaz.geministrator.memoryserver.MainKt")
    applicationName = "aive-memory"
    // A hook starts a new JVM each time: favour start-up over peak speed.
    applicationDefaultJvmArgs = listOf("-Xshare:auto", "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", "-Xss512k", "-Xmx512m")
}
