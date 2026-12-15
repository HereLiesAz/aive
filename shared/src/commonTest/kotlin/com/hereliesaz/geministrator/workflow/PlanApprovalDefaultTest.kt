package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import kotlin.test.Test
import kotlin.test.assertEquals

/** A step that can change the linked repository stops for a person's approval of its plan unless it names a policy of its own. */
class PlanApprovalDefaultTest {
    private val linked = Project(
        id = ProjectId("p"), name = "The Aive", repository = RepositoryRef("HereLiesAz", "aive", "main"),
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )
    private val unlinked = linked.copy(repository = null)
    private val task = StarterWorkflowFactory.create(WorkflowDefinitionId("w"), "Ship it")
        .copy(testDesignPolicy = TestDesignPolicy.None).tasks.first().copy(approvalPolicy = ApprovalPolicy.None)

    @Test
    fun aRepositoryWriterWithNoPolicyNeedsAPerson() {
        assertEquals(ApprovalPolicy.HumanApproval, planApprovalPolicyFor(task, BuiltInRoles.ImplementationEngineer, linked))
    }

    @Test
    fun withNoLinkedRepositoryThereIsNothingToWrite() {
        assertEquals(ApprovalPolicy.None, planApprovalPolicyFor(task, BuiltInRoles.ImplementationEngineer, unlinked))
    }

    @Test
    fun aRoleThatDoesNotWriteKeepsItsPolicy() {
        val reader = BuiltInRoles.ImplementationEngineer.copy(capabilitiesRequired = emptySet())
        assertEquals(ApprovalPolicy.None, planApprovalPolicyFor(task, reader, linked))
    }

    @Test
    fun aPolicyTheStepNamesIsKept() {
        val authority = ApprovalPolicy.RoleApproval(RoleAuthority.Implement)
        assertEquals(authority, planApprovalPolicyFor(task.copy(approvalPolicy = authority), BuiltInRoles.ImplementationEngineer, linked))
    }
}
