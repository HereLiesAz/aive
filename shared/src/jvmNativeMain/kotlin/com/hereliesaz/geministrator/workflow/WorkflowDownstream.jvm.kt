package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import uniffi.aive_ffi.DownstreamTask
import uniffi.aive_ffi.tasksDownstreamOf

internal actual fun downstreamOf(definition: WorkflowDefinition, failed: TaskDefinitionId): Set<TaskDefinitionId> {
    NativeCore.require()
    val tasks = definition.tasks.map { DownstreamTask(id = it.id.value, dependsOn = it.dependsOn.map { d -> d.value }) }
    return tasksDownstreamOf(tasks, failed.value).mapTo(linkedSetOf()) { TaskDefinitionId(it) }
}
