package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.memory.procedural.ActionHabitUse
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which habit steps are added without asking: every one but those that handled something sensitive, or may have. */
class HabitApprovalTest {
    private val action = ActionHabits.operationOf("sha256:" + "a".repeat(64))

    private fun step(name: String) =
        TaskDefinition(TaskDefinitionId("t"), name, "o", roleId = null, executor = TaskExecutor.GitHubAction("ci.yml"))

    private fun approval(needsApproval: Boolean, onlyReads: Boolean) = HabitApproval { ActionHabitUse(needsApproval, onlyReads) }

    @Test
    fun anActionAsksOnlyWhenItHandledSomethingSensitiveOrThatIsUnknown() = runBlocking {
        val steps = listOf(step("Habit: $action"))
        assertEquals(setOf(action), approval(needsApproval = false, onlyReads = false).unasked(steps))
        assertEquals(emptySet(), approval(needsApproval = true, onlyReads = true).unasked(steps))
        assertEquals(emptySet(), HabitApproval { null }.unasked(steps))
    }

    @Test
    fun aHabitThatIsNoToolCallNeverAsksAndATaskThatIsNoHabitIsNotNamed() = runBlocking {
        val none = HabitApproval { null }
        assertEquals(setOf("github-action:ci.yml"), none.unasked(listOf(step("Habit: github-action:ci.yml"), step("Build"))))
        assertEquals(setOf("deployment:production"), none.unasked(listOf(step("Habit step 1 of 2: deployment:production"))))
        assertNull(HabitApproval.operationOf("Build: it"))
    }

    @Test
    fun onlyAnActionThatReadAndHandledNothingSensitiveOnlyReads() = runBlocking {
        val steps = listOf(step("Habit: $action"))
        assertTrue(approval(needsApproval = false, onlyReads = true).onlyReads(steps))
        assertFalse(approval(needsApproval = false, onlyReads = false).onlyReads(steps))
        assertFalse(approval(needsApproval = true, onlyReads = true).onlyReads(steps))
        assertFalse(approval(needsApproval = false, onlyReads = true).onlyReads(listOf(step("Habit: github-action:ci.yml"))))
    }
}
