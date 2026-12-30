package com.hereliesaz.aive

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

class MainActivityManifestTest {
    private fun declared(tag: String): Map<String, Element> {
        val file = listOf("src/main/AndroidManifest.xml", "androidApp/src/main/AndroidManifest.xml").map(::File).first(File::isFile)
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }.associateBy { it.getAttribute("android:name") }
    }

    private val activities: Map<String, Element> = declared("activity")

    @Test
    fun onnxRuntimesReportingToMicrosoftIsTakenOutOfTheManifest() {
        assertEquals("remove", declared("provider").getValue("ai.onnxruntime.TelemetryInitializer").getAttribute("tools:node"))
    }

    @Test
    fun rotationDoesNotRecreateTheMainScreen() {
        val changes = activities.getValue(".MainActivity").getAttribute("android:configChanges").split('|')
        assertTrue(listOf("orientation", "screenSize", "uiMode").all { it in changes })
    }

    @Test
    fun packagesFromOtherAppsComeThroughTheForwardingActivity() {
        fun actions(name: String): Set<String> {
            val nodes = activities.getValue(name).getElementsByTagName("action")
            return (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }.toSet()
        }
        assertEquals(setOf("android.intent.action.MAIN"), actions(".MainActivity"))
        assertEquals(setOf("android.intent.action.VIEW", "android.intent.action.SEND"), actions(".OpenPackageActivity"))
    }
}
