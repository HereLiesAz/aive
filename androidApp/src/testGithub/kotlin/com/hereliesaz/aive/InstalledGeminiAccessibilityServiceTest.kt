package com.hereliesaz.aive

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityNodeInfo
import org.robolectric.shadows.ShadowAccessibilityService

/** The hand-off to the installed Gemini app, against a made-up screen of it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InstalledGeminiAccessibilityServiceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val clipboard get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var service: InstalledGeminiAccessibilityService

    /** What the made-up app shows. */
    private var typed = ""
    private var sent = false
    private var answer: String? = null

    @BeforeTest
    fun start() {
        runBlocking { InstalledGeminiBridge.reset() }
        InstalledGeminiPreference.setEnabled(context, true)
        service = Robolectric.buildService(InstalledGeminiAccessibilityService::class.java).create().get()
    }

    @AfterTest
    fun finish() {
        runBlocking { InstalledGeminiBridge.reset() }
    }

    private fun ask(prompt: String) {
        InstalledGeminiBridge.pendingPrompt = prompt
        InstalledGeminiBridge.targetPackage = GEMINI
        InstalledGeminiBridge.phase = InstalledGeminiBridge.Phase.Input
        InstalledGeminiBridge.waiting = true
    }

    private fun node(text: String? = null, hint: String? = null, clickable: Boolean = false, editable: Boolean = false, act: (Int, android.os.Bundle?) -> Boolean = { _, _ -> false }): AccessibilityNodeInfo {
        val node = AccessibilityNodeInfo.obtain()
        node.packageName = GEMINI
        node.text = text
        node.contentDescription = hint
        node.isClickable = clickable
        node.isEditable = editable
        node.isEnabled = true
        Shadow.extract<ShadowAccessibilityNodeInfo>(node).setOnPerformActionListener { action, arguments -> act(action, arguments) }
        return node
    }

    private fun screen(): AccessibilityNodeInfo {
        val root = node()
        val children = Shadow.extract<ShadowAccessibilityNodeInfo>(root)
        children.addChild(node(text = typed, hint = "Ask Gemini", editable = true) { action, arguments ->
            if (action == AccessibilityNodeInfo.ACTION_SET_TEXT) {
                typed = arguments?.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString()
                true
            } else false
        })
        children.addChild(node(hint = "Send", clickable = true) { action, _ ->
            if (action == AccessibilityNodeInfo.ACTION_CLICK) { sent = true; typed = ""; true } else false
        })
        answer?.let { text ->
            children.addChild(node(text = text))
            children.addChild(node(hint = "Copy", clickable = true) { action, _ ->
                if (action == AccessibilityNodeInfo.ACTION_CLICK) { clipboard.setPrimaryClip(ClipData.newPlainText("answer", text)); true } else false
            })
        }
        return root
    }

    /** The app's screen changed; [app] is whose. Then every wait of the service passes. */
    private fun changed(app: String = GEMINI) {
        Shadow.extract<ShadowAccessibilityService>(service).setRootInActiveWindow(screen())
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        event.packageName = app
        service.onAccessibilityEvent(event)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
    }

    @Test
    fun aPromptIsTypedSentAndItsAnswerCopied() {
        ask("Name a bean")
        changed()
        assertEquals("Name a bean", typed)
        assertFalse(sent)
        changed()
        assertTrue(sent)
        assertEquals(InstalledGeminiBridge.Phase.AwaitResponse, InstalledGeminiBridge.phase)

        answer = "Borlotti"
        changed()
        assertEquals("Borlotti", InstalledGeminiBridge.responses.tryReceive().getOrNull())
        assertFalse(InstalledGeminiBridge.waiting)
    }

    @Test
    fun nothingIsTouchedWhileTheAppAsksForNothing() {
        changed()
        assertEquals("", typed)
        assertFalse(sent)
    }

    @Test
    fun anotherAppsScreenIsLeftAlone() {
        ask("Name a bean")
        changed(app = "com.example.bank")
        assertEquals("", typed)
    }

    @Test
    fun theAndroidSettingAloneIsNotEnough() {
        InstalledGeminiPreference.setEnabled(context, false)
        ask("Name a bean")
        changed()
        assertEquals("", typed)
        assertNull(InstalledGeminiBridge.responses.tryReceive().getOrNull())
    }

    private companion object {
        const val GEMINI = "com.google.android.apps.bard"
    }
}
