package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.PortType
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.template.BuiltInTemplates
import com.hereliesaz.geministrator.template.StepInstantiation
import kotlin.test.Test
import kotlin.test.assertEquals

class PortTypeCheckTest {
    private fun step(templateId: String, id: String, inputs: Map<String, String>): TaskDefinition {
        val template = BuiltInTemplates.byId.getValue(templateId)
        return StepInstantiation.task(template, template.base(), TaskDefinitionId(id), id, inputs)
    }

    private fun mismatches(vararg tasks: TaskDefinition) =
        WorkflowGraphValidator.validate(WorkflowDefinition(WorkflowDefinitionId("w"), "w", tasks = tasks.toList()))
            .filterIsInstance<WorkflowValidationError.MismatchedContractInput>()

    private val dashboard = step("dashboard-page", "page", mapOf("data" to "@src.table"))

    @Test
    fun aPortTakesAnOutputOfItsKind() {
        val table = step("text-to-table", "src", mapOf("text" to "a, b"))
        assertEquals(emptyList(), mismatches(table, dashboard))
    }

    @Test
    fun aPortRefusesAnOutputOfAnotherKind() {
        val document = step("write-document", "src", mapOf("brief" to "x"))
        assertEquals(
            listOf(
                WorkflowValidationError.MismatchedContractInput(
                    TaskDefinitionId("page"), "data", TaskDefinitionId("src"), PortType.Table, PortType.Markdown,
                ),
            ),
            mismatches(document, dashboard),
        )
    }

    @Test
    fun aStepThatOnlyStartedFromATemplateIsNotHeldToIt() {
        val document = step("write-document", "src", mapOf("brief" to "x"))
        val loose = document.copy(contract = document.contract!!.copy(startingPoint = true))
        assertEquals(emptyList(), mismatches(loose, dashboard))
    }
}
