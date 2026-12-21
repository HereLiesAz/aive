package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

class DialogWidthsTest {
    @Test
    fun everyDialogWidthIsDistinct() {
        val values = DialogWidths.all.map { it.value }
        assertEquals(values.size, values.toSet().size, "two dialogs share a width: $values")
    }

    @Test
    fun everyDockedDialogHasAWidthInTheList() {
        for (id in DialogId.values()) assertEquals(true, DialogWidths.of(id) in DialogWidths.all, "$id")
    }
}
