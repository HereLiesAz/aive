package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.spatial_unavailable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import org.jetbrains.compose.resources.getString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.memory.SleepState
import androidx.compose.runtime.collectAsState

/**
 * The hive as the keeper meets it: the spatial world and nothing around it. It computes what the world is drawn from (the creatures,
 * the tissue between them, who is born and who still an egg, who shares a creature, which strands are carrying something) from the
 * swarm and its run, and hands it to [SpatialHiveField]. Where the device cannot draw the world it says so in plain words.
 */
@Composable
internal fun SpatialHiveScreen(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    selectedTaskId: String?,
    onTaskSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    driver: SpatialCameraDriver? = null,
    onWidest: () -> Unit = {},
    settingUp: Boolean = false,
    /** The world could not be built because the native core is unavailable: the named reason, for the notice. */
    onNativeCoreUnavailable: (String) -> Unit = {},
) {
    // Bare ground lets the selection go; where the host offers a plain release, use it, else a re-tap.
    val releaseCreature = LocalReleaseCreature.current ?: onTaskSelected
    val layoutStore = remember { SettingsTerrariumLayoutStore.createDefault() }
    val positions = remember(run.workflowDefinitionId) { layoutStore.load(run.workflowDefinitionId) }
    val projection = remember(definition, run, roles, positions) {
        projectWorkflowTerrarium(definition = definition, run = run, roles = roles, persistedPositions = positions)
    }
    val modelReports = LocalModelUsageReports.current
    val cumulativeEcho = LocalCumulativeEcho.current
    val usualPace = LocalUsualPace.current
    val tissue = remember(projection, definition, run, roles, modelReports, cumulativeEcho, usualPace) {
        projectTissue(definition, run, projection.subjects.associate { it.node.id to it.position }, roles, modelReports, cumulativeEcho, usualPace)
    }
    val peerEvents = LocalPeerEvents.current
    val consultations = remember(run, peerEvents) { projectConsultations(run, peerEvents) }
    val synapses = LocalSynapseUse.current
    val sleep = LocalSpatialHiveMemory.current?.sleep?.collectAsState()?.value
    val asleep = sleep != null && sleep != SleepState.Awake
    val births = remember(definition, run) { projectBirths(definition, run) }
    val roaming = remember(definition, run) { projectRoaming(definition, run) }
    val relationships = remember(projection.relationships, run) {
        projection.relationships.map { relationship ->
            if (relationship.kind != H2g2TerrariumRelationshipKind.Dependency) {
                relationship
            } else {
                val upstream = run.taskRuns[TaskDefinitionId(relationship.from)]
                val downstream = run.taskRuns[TaskDefinitionId(relationship.to)]
                val isTransfer = upstream?.artifacts?.isNotEmpty() == true &&
                    downstream?.status in setOf(TaskRunStatus.Ready, TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying)
                if (isTransfer) relationship.copy(kind = H2g2TerrariumRelationshipKind.Transfer, active = true) else relationship
            }
        }
    }
    val lived = remember(tissue, births, roaming, consultations, synapses, asleep) {
        tissue.copy(births = births, roaming = roaming, consultations = consultations, synapses = synapses, asleep = asleep)
    }
    var failed by remember(run.id) { mutableStateOf(false) }
    if (spatialHiveSupported && !failed) {
        SpatialHiveField(
            projection, relationships, lived, run, selectedTaskId,
            onAgent = { id -> if (definition.tasks.any { it.id.value == id }) onTaskSelected(id) },
            onEmpty = { selectedTaskId?.let(releaseCreature) },
            onFailure = { failed = true }, modifier = modifier.fillMaxSize(),
            driver = driver, onWidest = onWidest, settingUp = settingUp,
            onNativeCoreUnavailable = onNativeCoreUnavailable,
        )
    } else {
        // The keeper's ruling: a plain message, never a planar alternative.
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(Res.string.spatial_unavailable), style = TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 17.sp, lineHeight = 24.sp, color = HudDim))
        }
    }
}
