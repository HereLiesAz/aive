package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every on-device model the app downloads is a file attached to a GitHub release. A rename of the files in the code that the published release
 * did not follow made every download a 404 (`aive-...` asked for, `haive-...` published), and nothing said why. This keeps the names the code asks
 * for equal to a checked-in list of what the release holds (`shared/release-assets/<tag>.txt`, from
 * `gh api repos/HereLiesAz/aive/releases --jq '.[]|select(.tag_name=="<tag>")|.assets[].name'`).
 */
class ModelReleaseAssetsTest {
    private fun published(tag: String): Set<String> {
        val file = File("release-assets/$tag.txt")
        assertTrue(file.isFile, "the list of ${tag}'s assets is missing: ${file.absolutePath}")
        return file.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    @Test
    fun theMemoryModelTheCodeDownloadsIsInTheRelease() {
        val asked = MemoryEmbeddingModel.artifact.assetName
        assertTrue(asked in published(MemoryEmbeddingModel.RELEASE_TAG), "$asked is not attached to the release ${MemoryEmbeddingModel.RELEASE_TAG}")
    }
}
