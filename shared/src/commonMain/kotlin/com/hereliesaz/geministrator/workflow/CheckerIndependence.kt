package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun

/**
 * The providers a checker should not run on: the ones that made the work it checks. A step that must hand back a Review or Verification
 * artifact is a checker; the work it checks is what its dependencies produced. A model that marks its own work agrees with itself, so
 * the router prefers another provider for it (a soft preference: with only one eligible, the checker still runs, as before).
 */
internal fun checkerAvoidedProviders(task: TaskDefinition, run: WorkflowRun): Set<AgentProviderId> {
    val isChecker = ArtifactKind.Verification in task.requiredArtifacts || ArtifactKind.Review in task.requiredArtifacts
    if (!isChecker) return emptySet()
    return task.dependsOn.mapNotNull { run.taskRuns[it]?.assignedProviderId }.toSet()
}
