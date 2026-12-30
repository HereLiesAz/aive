package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltWorkflowPackage
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltWorkflowScreen
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A package's screens were stored on install and nothing drew them. */
@OptIn(ExperimentalTestApi::class)
class AddonScreensTest {
    private val entry = InstalledAzphaltWorkflowScreen(
        id = "report", name = "Report", path = "screens/report.json",
        payloadText = """
            {"title":"Weekly report","sections":[{"type":"group","title":"Cover","items":[
              {"type":"text","content":"Fill this in."},
              {"type":"record","key":"Kind","value":"Report"},
              {"type":"status","label":"State","status":"Ready"},
              {"type":"text-input","label":"Topic","bindingId":"topic"},
              {"type":"select","label":"Length","options":["Short","Long"],"bindingId":"length"},
              {"type":"toggle","label":"Charts","bindingId":"charts"},
              {"type":"action","label":"Write it","actionId":"weekly-report"},
              {"type":"action","label":"Erase the disk","actionId":"erase"}
            ]}]}
        """.trimIndent(),
    )

    private fun pkg(vararg permissions: String) = InstalledAzphaltWorkflowPackage(
        packageId = "wf.report", version = "1.0.0", repositoryUrl = "https://repo.test", workflowDefinitionIds = listOf("weekly-report"),
        screens = listOf(entry), approvedHostPermissions = permissions.toList(), installedAtEpochMillis = 1,
    )

    @Test
    fun aScreenIsFilledInAndStartsThePackagesHive() = runComposeUiTest {
        val store = AddonValueStore(MapSettings())
        val host = AddonScreenHost(pkg("UiScreen", "ScopedSettings", "WorkflowLaunch"), store)
        val started = mutableListOf<Pair<String, String?>>()
        setContent { LoadAzphaltFonts(); Column { AddonScreenPage(host, entry, onBack = {}) { id, filled -> started += id to filled; true } } }
        onNode(hasSetTextAction() and hasContentDescription("Topic")).performTextReplacement("Bees")
        onNodeWithTag("addon-option-length-Long").performClick()
        waitForIdle()
        onNodeWithTag("addon-action-erase").assertDoesNotExist()
        onNodeWithTag("addon-action-weekly-report").performClick()
        waitForIdle()
        assertEquals(listOf<Pair<String, String?>>("weekly-report" to "Topic: Bees\nLength: Long"), started)
        assertEquals(mapOf("topic" to "Bees", "length" to "Long"), store.read("wf.report"))
        store.forget("wf.report")
        assertEquals(emptyMap(), store.read("wf.report"))
    }

    @Test
    fun aPackageHasOnlyWhatItsKeeperApproved() {
        val store = AddonValueStore(MapSettings())
        assertEquals(emptyList(), AddonScreenHost(pkg(), store).screens)
        val shown = AddonScreenHost(pkg("UiScreen"), store)
        assertEquals(listOf(entry), shown.screens)
        assertEquals(AddonActionStanding.NotPermitted, shown.standing("weekly-report"))
        shown.keep(mapOf("topic" to "Bees"))
        assertEquals(emptyMap(), store.read("wf.report"))
        assertEquals(AddonActionStanding.Unknown, AddonScreenHost(pkg("UiScreen", "WorkflowLaunch"), store).standing("someone-elses-hive"))
    }

    @Test
    fun aScreenThisAppDoesNotKnowIsNotDrawnInPart() {
        assertNotNull(entry.read())
        assertNull(entry.copy(payloadText = "title: Weekly report").read())
        assertNull(entry.copy(payloadText = """{"title":"x","sections":[{"type":"group","title":"y","items":[{"type":"web-page"}]}]}""").read())
    }
}
