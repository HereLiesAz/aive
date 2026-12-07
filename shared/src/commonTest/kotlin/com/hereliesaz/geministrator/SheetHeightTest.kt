package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class SheetHeightTest {
    @Test
    fun aSheetKeepsClearOfTheHudsTopWhenThereIsRoom() {
        assertEquals(500.dp, sheetMaxHeight(604.dp))
    }

    @Test
    fun aSheetShrinksWithTheRoomTheKeyboardAndPromptsLeaveIt() {
        assertEquals(196.dp, sheetMaxHeight(300.dp))
        assertEquals(HUD_SHEET_FLOOR, sheetMaxHeight(HUD_TOP_RESERVE + 20.dp))
    }

    @Test
    fun aSheetIsNeverGivenMoreThanThereIs() {
        assertEquals(120.dp, sheetMaxHeight(120.dp))
    }
}
