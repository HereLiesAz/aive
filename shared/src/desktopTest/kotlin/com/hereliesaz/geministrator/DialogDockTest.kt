package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DialogDockTest {
    /** A window dropped by a BoxWithConstraints is dismissed during layout, after the dock composed it; measuring it must not throw. */
    @Test
    fun aWindowClosedDuringLayoutDoesNotCrashTheDock() = runComposeUiTest {
        var narrow by mutableStateOf(false)
        val manager = DialogManager()
        setContent {
            CompositionLocalProvider(LocalDialogs provides remember { manager }) {
                Box(Modifier.size(if (narrow) 200.dp else 400.dp, 600.dp)) {
                    BoxWithConstraints(Modifier.fillMaxSize()) { if (maxWidth > 300.dp) PresentDialog(DialogId.Note, {}) { Text("note") } }
                    DialogDock(manager, Modifier.fillMaxSize())
                }
            }
        }
        waitForIdle()
        assertEquals(listOf(DialogId.Note), manager.open)
        narrow = true
        waitForIdle()
        assertEquals(emptyList(), manager.open)
    }
}
