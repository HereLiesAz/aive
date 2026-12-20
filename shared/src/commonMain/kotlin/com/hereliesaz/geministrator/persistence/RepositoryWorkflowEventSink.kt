package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowEventSink

class RepositoryWorkflowEventSink(
    private val repository: WorkflowEventRepository,
) : WorkflowEventSink {
    override suspend fun append(event: WorkflowEvent) {
        repository.append(event)
        // The event may recall an action habit (EventHabitCues); that never fails or delays the append.
        try {
            com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.onEvent(event)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }
}
