package com.hereliesaz.geministrator.orchestration

/**
 * The planner and reviewer a run was launched with, kept in memory per run id so the keeper's Re-plan can use them. Pure
 * bookkeeping: an entry is dropped the first time it is looked up for a run that is no longer live. Never stored.
 */
class RunPlanningContexts<P : Any, R : Any> {
    private val byRun = mutableMapOf<String, Pair<P, R>>()

    fun retain(runId: String, planner: P, reviewer: R) {
        byRun[runId] = planner to reviewer
    }

    /** The pair kept for [runId], or null when none was kept or [isLive] says the run has ended (the entry is then dropped). */
    fun lookup(runId: String, isLive: (String) -> Boolean): Pair<P, R>? {
        val kept = byRun[runId] ?: return null
        if (!isLive(runId)) {
            byRun.remove(runId)
            return null
        }
        return kept
    }
}
