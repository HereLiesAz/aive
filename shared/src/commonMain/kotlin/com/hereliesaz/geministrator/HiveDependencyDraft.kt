package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.workflow.WorkflowValidationError

/** Structural changes belong to a detached definition. No run or role is edited here. */
internal class HiveDependencyDraft(val original: WorkflowDefinition) {
    var definition by mutableStateOf(original)
        private set
    private val undoStack = mutableListOf<WorkflowDefinition>()
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    fun preview(dependent: TaskDefinitionId, prerequisite: TaskDefinitionId, add: Boolean): HiveStrandChange {
        val tasks = definition.tasks.associateBy { it.id }
        val downstream = tasks[dependent] ?: return HiveStrandChange.Unavailable
        val upstream = tasks[prerequisite] ?: return HiveStrandChange.Unavailable
        if (!downstream.effectiveExecutor().isTerrariumCreature() || !upstream.effectiveExecutor().isTerrariumCreature()) {
            return HiveStrandChange.Unavailable
        }
        if ((prerequisite in downstream.dependsOn) == add) return HiveStrandChange.Unavailable
        val dependencies = if (add) downstream.dependsOn + prerequisite else downstream.dependsOn - prerequisite
        val candidate = definition.copy(tasks = definition.tasks.map {
            if (it.id == dependent) it.copy(dependsOn = dependencies) else it
        })
        val errors = WorkflowGraphValidator.validate(candidate)
        return if (errors.isEmpty()) HiveStrandChange.Valid(candidate) else HiveStrandChange.Invalid(errors.first())
    }

    fun apply(dependent: TaskDefinitionId, prerequisite: TaskDefinitionId, add: Boolean): HiveStrandChange {
        val change = preview(dependent, prerequisite, add)
        if (change is HiveStrandChange.Valid) {
            undoStack += definition
            definition = change.definition
        }
        return change
    }

    /** Applies a structural edit ([HiveStructureEdits]) to the copy; refused edits change nothing and are not undoable steps. */
    fun edit(change: (WorkflowDefinition) -> HiveEdit): HiveEdit {
        val result = change(definition)
        if (result is HiveEdit.Valid && result.definition != definition) {
            undoStack += definition
            definition = result.definition
        }
        return result
    }

    fun undo() {
        if (undoStack.isNotEmpty()) definition = undoStack.removeAt(undoStack.lastIndex)
    }
}

internal sealed interface HiveStrandChange {
    data class Valid(val definition: WorkflowDefinition) : HiveStrandChange
    data class Invalid(val error: WorkflowValidationError) : HiveStrandChange
    data object Unavailable : HiveStrandChange
}
