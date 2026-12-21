package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.template.BuiltInTemplates
import com.hereliesaz.geministrator.template.PortTypes
import com.hereliesaz.geministrator.template.StepInstantiation

/**
 * Inputs bound to an output of a kind their port does not take ([PortTypes.accepts]). The port types live in the Kotlin template
 * catalog, so this is decided here and added to what the graph validator (Rust) reports.
 *
 * Only steps made from a template are judged, on both ends: a step that merely started from one is not held to what it declares. A
 * binding names a step, and its part after the dot need not name an output; where it does not, the binding is refused only if the port
 * takes none of that step's outputs. A step the reader does not wait for is [WorkflowValidationError.UnboundContractInput] instead.
 */
internal fun portTypeMismatches(definition: WorkflowDefinition): List<WorkflowValidationError> {
    val byId = definition.tasks.associateBy { it.id }
    if (byId.size != definition.tasks.size) return emptyList()
    return definition.tasks.flatMap { task ->
        val contract = task.contract?.takeUnless { it.startingPoint } ?: return@flatMap emptyList()
        val ports = BuiltInTemplates.byId[contract.template.id]?.inputs.orEmpty().associateBy { it.name }
        contract.inputs.mapNotNull { (name, value) ->
            val port = ports[name] ?: return@mapNotNull null
            val from = StepInstantiation.boundTask(value)?.takeIf { it in task.dependsOn } ?: return@mapNotNull null
            val outputs = byId[from]?.contract?.takeUnless { it.startingPoint }?.outputs.orEmpty()
            val named = outputs.filter { it.name == value.substringAfter('.', "") }
            val candidates = named.ifEmpty { outputs }
            if (candidates.isEmpty() || candidates.any { PortTypes.accepts(port.type, PortTypes.of(it)) }) {
                null
            } else {
                WorkflowValidationError.MismatchedContractInput(task.id, name, from, port.type, PortTypes.of(candidates.first()))
            }
        }
    }
}
