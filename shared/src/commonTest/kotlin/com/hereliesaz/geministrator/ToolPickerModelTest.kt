package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.IdentityRestriction
import com.hereliesaz.geministrator.queen.narrowAllowedTools
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToolPickerModelTest {
    private val id = "d".repeat(64)
    private val role = listOf("write", "read", "search")

    @Test
    fun noLimitMeansEveryToolOfTheRoleIsAllowedAndOnlyTheRolesToolsAreOffered() {
        assertEquals(listOf("read", "search", "write"), toolChoices(role, null).map { it.tool })
        assertTrue(toolChoices(role, null).all { it.allowed })
        assertTrue(toolChoices(emptyList(), null).isEmpty())
    }

    @Test
    fun uncheckedToolsBecomeTheLimitAndRoundTripThroughTheChoices() {
        val (noTools, tools) = limitFromChoices(role, setOf("read", "search"))
        assertEquals(false, noTools)
        assertEquals(listOf("read", "search"), tools)
        val choices = toolChoices(role, IdentityRestriction(id, noTools, tools))
        assertEquals(mapOf("read" to true, "search" to true, "write" to false), choices.associate { it.tool to it.allowed })
    }

    @Test
    fun allCheckedIsNoLimitNoneCheckedIsNoToolsAndForeignToolsAreDropped() {
        assertEquals(false to emptyList(), limitFromChoices(role, role.toSet()))
        assertEquals(true to emptyList(), limitFromChoices(role, emptySet()))
        assertEquals(false to listOf("read"), limitFromChoices(role, setOf("read", "shell")))
        assertEquals(false to emptyList(), limitFromChoices(emptyList(), setOf("read")))
        assertTrue(toolChoices(role, IdentityRestriction(id, noTools = true)).none { it.allowed })
    }

    @Test
    fun thePickersLimitCannotExceedTheRole() {
        val (noTools, tools) = limitFromChoices(role, setOf("read"))
        val effective = narrowAllowedTools(role, IdentityRestriction(id, noTools, tools))
        assertEquals(listOf("read"), effective)
    }
}
