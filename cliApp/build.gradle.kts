plugins {
    alias(libs.plugins.kotlinJvm)
    application
}

// A headless client of the existing control API and MCP tool descriptors, not a second engine.
dependencies {
    implementation(projects.mcpBridge)
    implementation(projects.shared)
    implementation(projects.providers.llm)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    // The memory layer persists its lineage and bank registry through this Settings contract; the headless engine backs it with a file.
    implementation(libs.multiplatform.settings.no.arg)
    implementation(libs.ktor.client.cio)
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("com.hereliesaz.geministrator.cli.MainKt")
    applicationName = "aive"
}

// The distributions carry the licences and third-party notices at their root.
distributions.main {
    contents {
        from(rootProject.layout.projectDirectory) { include("LICENSE", "NOTICE", "LICENSING", "THIRD_PARTY_NOTICES.md") }
    }
}

// Compose publishes a small redirect stub under the same file name as the real jar (org.jetbrains.compose.runtime and androidx.compose.runtime
// both give runtime-desktop-<version>.jar, and so on for the other compose modules), which made installDist and the distributions fail on a
// duplicate entry. Of the runtime classpath files that share a name, only the largest (the real one) is distributed.
val lowerDuplicates: Provider<Set<String>> = provider {
    configurations.runtimeClasspath.get().files.groupBy { it.name }.values.filter { it.size > 1 }
        .flatMap { copies -> copies.sortedByDescending { it.length() }.drop(1) }.map { it.absolutePath }.toSet()
}
tasks.matching { it.name in setOf("installDist", "distZip", "distTar") }.configureEach {
    (this as org.gradle.api.tasks.AbstractCopyTask).exclude { it.file.absolutePath in lowerDuplicates.get() }
}
