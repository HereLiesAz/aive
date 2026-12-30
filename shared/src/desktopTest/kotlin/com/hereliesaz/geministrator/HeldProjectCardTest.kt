package com.hereliesaz.geministrator

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.workflow.BundleTrust
import kotlin.test.Test
import kotlin.test.assertEquals

/** A saved file this device did not sign is named as such, and nothing happens to it until the keeper answers. */
@OptIn(ExperimentalTestApi::class)
class HeldProjectCardTest {
    private fun shows(trust: BundleTrust, words: String) = runComposeUiTest {
        val answers = mutableListOf<String>()
        val file = HeldProjectFile("Garden.ive", "Garden", trust, "content")
        setContent { HeldProjectCard(HeldProjectAsk(file, open = { answers += "open" }, leave = { answers += "leave" })) }

        onNodeWithText(words, substring = true).assertExists()
        assertEquals(emptyList<String>(), answers)
        onNodeWithTag("startup-file-leave").performClick()
        onNodeWithTag("startup-file-open").performClick()
        assertEquals(listOf("leave", "open"), answers)
    }

    @Test
    fun anUnsignedFileSaysSo() { shows(BundleTrust.Unsigned, "Garden.ive is not signed") }

    @Test
    fun aFileFromAnotherDeviceSaysSo() { shows(BundleTrust.UnknownSigner, "Garden.ive was signed on another device") }

    @Test
    fun aFileChangedAfterSigningSaysSo() { shows(BundleTrust.Altered, "Garden.ive was changed after it was signed") }
}
