package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings

/**
 * Which runs are live, the one on show first, kept in the workflow persistence's own settings: after a restart exactly these go on.
 * A run that is unfinished in the store and not named here (an imported one, for example) is not started by itself.
 */
internal class LiveRunBook(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)

    fun load(): List<WorkflowRunId> =
        store.getStringOrNull(KEY).orEmpty().lines().filter(String::isNotBlank).map(::WorkflowRunId)

    fun save(runs: List<WorkflowRunId>) = store.putString(KEY, runs.joinToString("\n") { it.value })

    private companion object {
        const val KEY = "runtime.live-runs"
    }
}
