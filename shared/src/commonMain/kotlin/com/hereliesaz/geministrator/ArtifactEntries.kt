package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.artifact_copied
import com.hereliesaz.geministrator.resources.artifact_copy
import com.hereliesaz.geministrator.resources.artifact_copy_failed
import com.hereliesaz.geministrator.resources.artifact_copy_link
import com.hereliesaz.geministrator.resources.artifact_media_type
import com.hereliesaz.geministrator.resources.artifact_open
import com.hereliesaz.geministrator.resources.artifact_open_change
import com.hereliesaz.geministrator.resources.artifact_open_failed
import com.hereliesaz.geministrator.resources.artifact_open_media
import com.hereliesaz.geministrator.resources.artifact_open_pull_request
import com.hereliesaz.geministrator.resources.artifact_open_release
import com.hereliesaz.geministrator.resources.artifact_save
import com.hereliesaz.geministrator.resources.hive_made_count
import com.hereliesaz.geministrator.resources.hive_made_filter
import com.hereliesaz.geministrator.resources.hive_made_none_match
import com.hereliesaz.geministrator.resources.hive_made_show_all
import com.hereliesaz.geministrator.resources.hive_made_show_less
import com.hereliesaz.geministrator.resources.hive_what_it_made
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One artifact with the creature that made it, for the hive's "What it made" (docs/Keepers-Room.md): the
 * retired Artifacts screen's capabilities (browse a whole run, filter it) folded into the hive, not a place.
 * [isFinal] is true for a creature nothing else feeds on, whose work is the hive's result.
 */
internal data class ArtifactEntry(
    val taskId: String,
    val creature: String,
    val isFinal: Boolean,
    val artifact: ArtifactRef,
)

/** Every artifact of [run], in the definition's task order, each with its creature. Pure; any run status. */
internal fun artifactEntries(definition: WorkflowDefinition, run: WorkflowRun): List<ArtifactEntry> {
    val tasks = definition.tasks
    return tasks.flatMap { task ->
        val isFinal = tasks.none { other -> task.id in other.dependsOn }
        run.taskRuns[task.id]?.artifacts.orEmpty().map { artifact ->
            ArtifactEntry(task.id.value, task.name, isFinal, artifact)
        }
    }
}
