package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowDefinition
import kotlinx.serialization.builtins.nullable

/** The durable keys the Workflows destination keeps its selection and working draft under. */
internal object WorkflowLibraryKeys {
    const val TAB = "workflows.tab"
    const val SELECTED_KEY = "workflows.selected-key"
    const val DRAFT = "workflows.draft"
    const val DRAFT_ORIGIN = "workflows.draft-origin"
    const val SELECTED_TASK_ID = "workflows.selected-task-id"
}
