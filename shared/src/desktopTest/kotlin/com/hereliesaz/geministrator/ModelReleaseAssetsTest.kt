package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryEpoch8LocalModelLibrary
import com.hereliesaz.geministrator.memory.MemoryEpoch8ModelCatalog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun everyMemoryModelTheCodeDownloadsIsInTheRelease() {
        val tag = MemoryEpoch8LocalModelLibrary.RELEASE_TAG
        val release = published(tag)
        val asked = MemoryEpoch8ModelCatalog.all.filter { it.releaseTag == tag }.flatMap { listOfNotNull(it.releaseAssetName, it.adapter?.assetName) }.toSet()
        assertTrue(asked.isNotEmpty())
        assertEquals(emptyList<String>(), asked.filter { it !in release }.sorted(), "asked for, but not attached to the release $tag")
    }
}
