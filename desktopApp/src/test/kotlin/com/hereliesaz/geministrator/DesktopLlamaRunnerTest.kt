package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.OnDeviceResourceProbe
import com.hereliesaz.geministrator.providers.OnDeviceResourceSnapshot
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

class DesktopLlamaRunnerTest {
    @Test
    fun aComputerWithoutLlamaCppSaysHowToInstallItAndIsLookedAtAgain() {
        val root = Files.createTempDirectory("aive-llama").toFile()
        try {
            var found: File? = null
            val runner = DesktopLlamaRunner(root, CoroutineScope(Dispatchers.Default), OnDeviceResourceProbe { OnDeviceResourceSnapshot(availableMemoryBytes = 42L) }, locate = { found })
            assertTrue("brew install llama.cpp" in runner.unavailableReason().orEmpty())
            assertEquals(42L, runner.availableMemoryBytes())
            found = File(root, "llama-server")
            assertNull(runner.unavailableReason())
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
        val client = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { error("nothing is fetched") })
        val installer = DesktopStore.modelInstaller(client, Files.createTempDirectory("aive-store").toFile())
        assertEquals(setOf("gguf", "model"), installer.supportedAssetTypes)
        client.close()
    }
}
