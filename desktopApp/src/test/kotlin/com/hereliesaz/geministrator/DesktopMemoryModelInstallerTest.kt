package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class DesktopMemoryModelInstallerTest {
    @Test
    fun whatEarlierVersionsLeftIsRemovedAndThePresentModelStays() = runBlocking<Unit> {
        val root = java.nio.file.Files.createTempDirectory("aive-models").toFile()
        try {
            val role = MemoryEmbeddingModel.ROLE.name.lowercase()
            val present = listOf("${MemoryEmbeddingModel.RELEASE_TAG}/$role/model.onnx", ".staging/$role/model.tar.gz.download")
            val old = listOf(
                "older-release/$role/model.onnx", "${MemoryEmbeddingModel.RELEASE_TAG}/gone_clerk/model.onnx",
                ".staging/${MemoryEmbeddingModel.RELEASE_TAG}/shared-base/model.tar.gz",
            )
            (present + old).forEach { File(root, it).apply { parentFile.mkdirs(); writeText("x") } }
            HttpClient(CIO).use { desktopMemoryModelInstaller(it, root).removeOutdated() }
            assertEquals(present.toSet(), root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet())
        } finally {
            root.deleteRecursively()
        }
    }
}
