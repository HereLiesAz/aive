package com.hereliesaz.geministrator

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class MenuPagesTest {
    @Test
    fun aScreenOpenedInAFrameTakesItsHeaderAndGivesItBack() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            DialogFrame("Menu", actions = { Text("An action") }) {
                SubScreens(listOf(MenuScreen("Inner", "what it holds", "open-inner") { Text("The inside") }))
            }
        }
        onNodeWithTag("open-inner").performClick()
        onNodeWithText("The inside").assertExists()
        onNodeWithText("Inner").assertExists()
        onNodeWithText("Menu").assertDoesNotExist()
        onNodeWithText("An action").assertDoesNotExist()
        onNodeWithTag("settings-back").performClick()
        onNodeWithText("Menu").assertExists()
        onNodeWithText("The inside").assertDoesNotExist()
    }
}
