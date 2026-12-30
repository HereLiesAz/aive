package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How a planner's places are made sound. */
class PlacesTest {
    private val role = BuiltInRoles.Worker
    private val roles = mapOf(role.id.value to role)

    private fun task(id: String, place: String? = null, vararg deps: String) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = "Do $id", roleId = role.id, place = place,
        dependsOn = deps.map(::TaskDefinitionId).toSet(), executor = TaskExecutor.RoleAgent(role.id),
    )

    private fun deps(tasks: List<TaskDefinition>, id: String) = tasks.first { it.id.value == id }.dependsOn.map { it.value }.toSet()

    @Test
    fun whatWaitsOnOneLineWaitsOnAll() {
        val made = withPlaces(listOf(task("a", "p"), task("b", "p"), task("use", null, "a")), roles)
        assertEquals(setOf("a", "b"), deps(made, "use"))
    }

    @Test
    fun aLineThatWouldMakeACircleIsLeftOut() {
        val made = withPlaces(listOf(task("a", "p"), task("use", null, "a"), task("b", "p", "use")), roles)
        assertEquals(setOf("a"), deps(made, "use"))
    }

    @Test
    fun aStepThatNeedsApprovalIsNotALine() {
        val made = withPlaces(listOf(task("a", "p").copy(approvalPolicy = ApprovalPolicy.HumanApproval), task("b", "p")), roles)
        assertNull(made.first().place)
        assertEquals("p", made.last().place)
    }
}
