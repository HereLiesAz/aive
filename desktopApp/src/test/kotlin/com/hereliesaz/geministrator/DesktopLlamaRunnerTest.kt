package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.OnDeviceResourceProbe
import com.hereliesaz.geministrator.providers.OnDeviceResourceSnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream

class DesktopLlamaRunnerTest {
    @Test
    fun aComputerLlamaCppHasNoBuildForSaysHowToInstallItAndIsLookedAtAgain() {
        val root = Files.createTempDirectory("aive-llama").toFile()
        val client = HttpClient(MockEngine { error("nothing is fetched") })
        try {
            var found: File? = null
            val runner = DesktopLlamaRunner(root, CoroutineScope(Dispatchers.Default), OnDeviceResourceProbe { OnDeviceResourceSnapshot(availableMemoryBytes = 42L) }, DesktopLlamaInstaller(DesktopResumableFileDownloader(client), root, build = null), locate = { found })
            assertTrue("brew install llama.cpp" in runner.unavailableReason().orEmpty())
            assertEquals(42L, runner.availableMemoryBytes())
            found = File(root, "llama-server")
            assertNull(runner.unavailableReason())
        } finally {
            client.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun everyBuildIsPinnedAndAnIntelMacHasNone() {
        assertNull(LlamaBuild.of("Mac OS X", "x86_64"))
        assertNull(LlamaBuild.of("FreeBSD", "amd64"))
        assertNull(LlamaBuild.of("Linux", "riscv64"))
        val builds = listOf("Mac OS X" to "aarch64", "Linux" to "amd64", "Linux" to "aarch64", "Windows 11" to "amd64", "Windows 11" to "aarch64")
            .map { (os, architecture) -> assertNotNull(LlamaBuild.of(os, architecture)) }
        assertEquals(builds.size, builds.map { it.sha256 }.toSet().size)
        builds.forEach { build ->
            assertTrue(Regex("[0-9a-f]{64}").matches(build.sha256), build.file)
            assertTrue(build.url.startsWith("https://github.com/ggml-org/llama.cpp/releases/download/${LlamaBuild.TAG}/llama-${LlamaBuild.TAG}-bin-"), build.url)
        }
    }

    @Test
    fun theFetchedBuildIsInstalledOnceAndAnOlderOneGoes() = runBlocking {
        val root = Files.createTempDirectory("aive-llama").toFile()
        val archive = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("llama-server.exe"))
                zip.write("server".encodeToByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }
        var fetched = 0
        val client = HttpClient(MockEngine { fetched++; respond(archive) })
        try {
            File(root, "b1").apply { mkdirs() }.resolve("llama-server.exe").writeText("old")
            val downloader = DesktopResumableFileDownloader(client, maxAttempts = 1)
            assertFails { DesktopLlamaInstaller(downloader, root, LlamaBuild("llama.zip", "0".repeat(64), 1)).install {} }
            val installer = DesktopLlamaInstaller(downloader, root, LlamaBuild("llama.zip", sha, 1))
            assertNull(installer.server())
            val said = mutableListOf<String>()
            assertEquals("server", installer.install(said::add).readText())
            installer.install(said::add)
            assertEquals(listOf("Downloading llama.cpp (1 MB)", "Installing llama.cpp"), said)
            assertEquals(2, fetched)
            assertEquals(listOf(LlamaBuild.TAG), root.list().orEmpty().toList())
        } finally {
            client.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun anArchiveKeepsItsLinksAndProgramsAndNothingLeavesItsFolder() {
        val root = Files.createTempDirectory("aive-tar").toFile()
        fun tar(vararg entries: TarArchiveEntry): File = File.createTempFile("aive", ".tar.gz", root).also { file ->
            TarArchiveOutputStream(GzipCompressorOutputStream(file.outputStream())).use { out ->
                entries.forEach { entry ->
                    if (!entry.isSymbolicLink) entry.size = 1
                    out.putArchiveEntry(entry)
                    if (!entry.isSymbolicLink) out.write(65)
                    out.closeArchiveEntry()
                }
            }
        }
        fun link(name: String, target: String) = TarArchiveEntry(name, TarConstants.LF_SYMLINK).apply { linkName = target }
        try {
            assertFails { extractTarGzSafely(tar(TarArchiveEntry("../out")), File(root, "a").apply { mkdirs() }) }
            assertFails { extractTarGzSafely(tar(link("lib/l.so", "../../out")), File(root, "b").apply { mkdirs() }) }
            // Windows makes links only for an administrator, and its builds come as a .zip.
            if (!System.getProperty("os.name", "").startsWith("Windows")) {
                val out = File(root, "c").apply { mkdirs() }
                extractTarGzSafely(tar(TarArchiveEntry("lib/l.so.1").apply { mode = 493 }, link("lib/l.so", "l.so.1")), out)
                assertTrue(File(out, "lib/l.so.1").canExecute())
                assertEquals("A", File(out, "lib/l.so").readText())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theServerGetsItsOwnKeyAndNoneOfTheAppsSecrets() {
        val environment = mutableMapOf("PATH" to "/bin", "OPENAI_API_KEY" to "x", "github_token" to "x", "LLAMA_ARG_HOST" to "0.0.0.0", "CUDA_VISIBLE_DEVICES" to "0")
        DesktopLlamaRunner.serverEnvironment(environment, "run-key")
        assertEquals(mapOf("PATH" to "/bin", "CUDA_VISIBLE_DEVICES" to "0", "LLAMA_API_KEY" to "run-key"), environment.toMap())
    }

    @Test
    fun aMacsFreeMemoryCountsWhatItWouldGiveBack() {
        val vmStat = "Mach Virtual Memory Statistics: (page size of 16384 bytes)\nPages free:                               100.\nPages active:                             900.\n" +
            "Pages inactive:                            50.\nPages speculative:                         10.\nPages purgeable:                            5.\n"
        assertEquals(165L * 16_384, parseVmStatAvailableBytes(vmStat))
        assertNull(parseVmStatAvailableBytes("not vm_stat"))
    }

    @Test
    fun aComputersStoreInstallsWhatItCanRun() {
        val client = HttpClient(MockEngine { error("nothing is fetched") })
        val installer = DesktopStore.modelInstaller(client, Files.createTempDirectory("aive-store").toFile())
        assertEquals(setOf("gguf", "model"), installer.supportedAssetTypes)
        client.close()
    }
}
