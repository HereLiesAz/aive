package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.withPlatformLock

/**
 * The stamp a new launch's ids are made of (`run-<stamp>`, `workflow-<stamp>`, `project-<stamp>`): the clock's
 * millisecond [now], with a counter added when a run, hive or project already holds an id made from it. Two
 * launches in the same millisecond, or a clock that stepped back, must not make the same id, because the
 * stores replace a record that has the id they are given: the second launch would overwrite the first.
 * [newProject] is false when the launch uses a project that exists.
 *
 * The check against the stores is not enough alone: nothing is stored until the launch has built its definition and run, so two launches
 * that ask in the same millisecond would both find the stamp free. Each stamp handed out is therefore also reserved in memory
 * ([LaunchStamps]), so the second asker moves on to the next counter.
 */
internal suspend fun WorkflowPersistence.uniqueLaunchStamp(now: Long, newProject: Boolean = true): String {
    var counter = 1
    while (true) {
        val stamp = if (counter == 1) "$now" else "$now-$counter"
        val taken = runs.get(WorkflowRunId("run-$stamp")) != null ||
            definitions.get(WorkflowDefinitionId("workflow-$stamp")) != null ||
            (newProject && projects.get(ProjectId("project-$stamp")) != null)
        if (!taken && LaunchStamps.reserve(stamp)) return stamp
        counter += 1
    }
}

/** The stamps handed out by this process lately, so two launches asking at once never share one. */
internal object LaunchStamps {
    private val reserved = LinkedHashSet<String>()

    /** True when [stamp] was free and is now held; false when another launch already holds it. The newest 256 are remembered. */
    fun reserve(stamp: String): Boolean = withPlatformLock(this) {
        if (!reserved.add(stamp)) return@withPlatformLock false
        while (reserved.size > 256) reserved.remove(reserved.first())
        true
    }
}
