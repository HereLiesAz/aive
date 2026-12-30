package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.keeperDescription
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.workflow.nestedDecision
import kotlinx.coroutines.flow.MutableSharedFlow
import com.hereliesaz.geministrator.domain.effectiveExecutor

/** What the hive controls bar asks of the spatial camera: the same three buttons it has always had. */
internal enum class SpatialCameraCommand { Centre, ZoomIn, ZoomOut }

/** The widest the camera can be; a Zoom out at this distance goes on to the district, as it always did. */
internal const val SPATIAL_WIDEST_DISTANCE = 80f

/**
 * Carries the controls bar's camera buttons to the spatial field's own camera, which the old terrarium camera never reached.
 * Created by the terrarium and handed to both the bar and the field, so one organism has one set of controls.
 */
internal class SpatialCameraDriver {
    val commands = MutableSharedFlow<SpatialCameraCommand>(extraBufferCapacity = 8)
    fun send(command: SpatialCameraCommand) { commands.tryEmit(command) }
}

/** Centre: back to the swarm's composition around the nucleus, releasing any selection's focus. */
internal fun SpatialCameraState.centred(): SpatialCameraState =
    swarm().copy(target = SpatialCameraPose(), manual = false, selected = false)

/** The camera after [command]; [onWidest] runs instead of a zoom when it is already as wide as it goes (to the district). */
internal fun SpatialCameraState.applying(command: SpatialCameraCommand, onWidest: () -> Unit): SpatialCameraState = when (command) {
    SpatialCameraCommand.Centre -> centred()
    SpatialCameraCommand.ZoomIn -> zoom(.8f)
    SpatialCameraCommand.ZoomOut -> if (pose.distance >= SPATIAL_WIDEST_DISTANCE - .01f) { onWidest(); this } else zoom(1.25f)
}

/** Where a point is on the surface, as fractions of its width and height (0,0 is the top left); null behind the camera or well off it. */
internal fun SpatialRenderCamera.screenOf(point: SpatialPoint, aspect: Float): Pair<Float, Float>? {
    if (!point.finite() || !aspect.isFinite() || aspect <= 0f) return null
    val view = basis()
    val d = point - view.eye
    val z = d.x * view.forward.x + d.y * view.forward.y + d.z * view.forward.z
    if (z < .1f) return null
    val x = (d.x * view.right.x + d.y * view.right.y + d.z * view.right.z) / (tanHalf * aspect) / z
    val y = (d.x * view.up.x + d.y * view.up.y + d.z * view.up.z) / tanHalf / z
    val fx = x * .5f + .5f
    val fy = 1f - (y * .5f + .5f)
    return if (fx in -.15f..1.15f && fy in -.15f..1.15f) fx to fy else null
}

/** What the keeper can do to a selected creature without leaving the world. Each is an existing, explicit keeper decision. */
internal enum class CreatureAction { Approve, RejectPlan, Retry, Stop }

/** The actions the creature waits on the keeper for, from its own run record: none when it is waiting on no one. */
internal fun creatureActionsFor(task: TaskRun?): List<CreatureAction> = when (task?.nestedDecision() ?: task?.status) {
    TaskRunStatus.AwaitingApproval -> listOf(CreatureAction.Approve, CreatureAction.RejectPlan)
    TaskRunStatus.Escalated -> listOf(CreatureAction.Retry, CreatureAction.Stop)
    else -> emptyList()
}

/** The keeper's decisions on a creature, from the control room; the field calls these and decides nothing itself. */
internal class SpatialCreatureActions(
    val approve: (taskId: String) -> Unit,
    val rejectPlan: (taskId: String) -> Unit,
    val resolveEscalation: (taskId: String, retry: Boolean) -> Unit,
    /** Runs the finished run again from this step ([ApplicationRuntime.rerunFromTask]): a new run that keeps the others' results. Null where there is no way to. */
    val rerunFrom: ((taskId: String) -> Unit)? = null,
    /** Sends the keeper's words to the live session behind this step ([ApplicationRuntime.messageTask]). Null where there is no way to. */
    val message: ((taskId: String, text: String) -> Unit)? = null,
    /** Holds this step's output from the steps after it, or releases it ([ApplicationRuntime.setOutputHold]). Null where there is no way to. */
    val hold: ((taskId: String, hold: Boolean) -> Unit)? = null,
    /** Opens the fork form at the moment before this step started. Null where there is no way to. */
    val fork: ((taskId: String) -> Unit)? = null,
    /** Whether there is such a moment for this step yet. */
    val canFork: (taskId: String) -> Boolean = { false },
    /** Opens a copy of the shown hive with what was asked of this step done in it ([HiveEditorStart]). Null where hives are not edited. */
    val reshape: ((taskId: String, verb: HiveVerb) -> Unit)? = null,
)

/** A step the run has not started: what it is given is still to be read. */
private val NOT_STARTED = setOf(TaskRunStatus.Created, TaskRunStatus.Ready, TaskRunStatus.Blocked, TaskRunStatus.Retrying)

/**
 * Whether the keeper holds [taskId]'s output, or null where holding it would change nothing: the run is over, the step is no agent's,
 * or no step that builds on it is still to start (a held one can always be released while the run goes on).
 */
internal fun keeperHoldOf(run: WorkflowRun, taskId: String): Boolean? {
    if (run.status.isFinished()) return null
    val tasks = run.definitionSnapshot?.tasks ?: return null
    val task = tasks.firstOrNull { it.id.value == taskId } ?: return null
    if (task.holdOutput) return true
    val waiting = tasks.any { task.id in it.dependsOn && run.taskRuns[it.id]?.status in NOT_STARTED }
    return if (waiting && task.effectiveExecutor().isAgent) false else null
}

/** What a creature's card offers of its place in the hive: nothing for one that is not a step of it, and Open only for a hive that runs as one step. */
internal fun hiveVerbs(run: com.hereliesaz.geministrator.domain.WorkflowRun, taskId: String): List<HiveVerb> {
    val step = run.definitionSnapshot?.tasks?.firstOrNull { it.id.value == taskId } ?: return emptyList()
    return listOfNotNull(HiveVerb.Open.takeIf { step.nestedHive() != null }, HiveVerb.Connect, HiveVerb.Bud, HiveVerb.Release)
}

/** A step's session can be spoken to while the run is going and the step has a session: it is running, planning, verifying or retrying. */
internal fun canMessageTask(task: TaskRun?, runFinished: Boolean): Boolean =
    !runFinished && task != null && task.assignedProviderId != null && task.providerRunId != null &&
        task.status in setOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying, TaskRunStatus.Retrying)

internal val LocalSpatialCreatureActions = androidx.compose.runtime.staticCompositionLocalOf<SpatialCreatureActions?> { null }

/**
 * How far back the camera must be for [frame]'s whole world to fit a surface of this [aspect] (width over height): the shader's field
 * is [tanHalf] of the distance tall and that times the aspect wide, so a narrow surface needs more distance than a wide one. Zero for an
 * empty world or an unusable aspect. A little air is left around the edge.
 */
internal fun fitDistance(frame: SpatialRenderFrame, aspect: Float, includeSpores: Boolean = true, tanHalf: Float = SPATIAL_FOCAL_SCALE): Float {
    if (!aspect.isFinite() || aspect <= 0f) return 0f
    val all = if (includeSpores) frame.bodies + frame.spores else frame.bodies
    if (all.isEmpty()) return 0f
    // The Antagonist's coil reaches well past its radius; every other body is round.
    fun reach(b: SpatialRenderBody) = if (b.form == "Antagonist") b.radius * SPATIAL_ANTAGONIST_REACH else b.radius
    val across = all.maxOf { kotlin.math.max(kotlin.math.abs(it.position.x), kotlin.math.abs(it.position.z)) + reach(it) }
    val tall = all.maxOf { kotlin.math.abs(it.position.y) + reach(it) }
    return 1.0f * kotlin.math.max(across / (tanHalf * aspect), tall / tanHalf)
}

/**
 * Where a creature is on a surface [width] by [height] pixels, as the box the tour rings: centred on its projected position, sized by
 * its projected radius (never smaller than a finger's width, so a far creature can still be ringed). Null when it is not on the surface.
 */
internal fun SpatialRenderCamera.spotRect(point: SpatialPoint, radius: Float, width: Float, height: Float): androidx.compose.ui.geometry.Rect? {
    if (width <= 0f || height <= 0f) return null
    val centre = screenOf(point, width / height) ?: return null
    val view = basis()
    val d = point - view.eye
    val z = d.x * view.forward.x + d.y * view.forward.y + d.z * view.forward.z
    val half = kotlin.math.max(radius / (tanHalf * z) * (height / 2f) * 1.25f, 28f)
    val cx = centre.first * width
    val cy = centre.second * height
    return androidx.compose.ui.geometry.Rect(cx - half, cy - half, cx + half, cy + half)
}

/** What the inspector says about a creature, from the run's own record: never a word of its own. */
internal data class CreatureFacts(
    /** What the creature's role is for (its description), or blank when it has no role (a programmatic step). */
    val about: String,
    /** What it is doing now, in its own words (its last progress message), or blank. */
    val focus: String,
    /** Where its task stands, or null when the run holds no record of it. */
    val status: TaskRunStatus?,
)

/** The creature [taskId]'s role description, current focus and status, read from [run] (its role snapshot first, then the built-in roles). */
internal fun creatureFacts(run: WorkflowRun, taskId: String): CreatureFacts {
    val taskRun = run.taskRuns.entries.firstOrNull { it.key.value == taskId }?.value
    val roleId = taskRun?.assignedRoleId ?: run.definitionSnapshot?.tasks?.firstOrNull { it.id.value == taskId }?.roleId
    val role = roleId?.let { id -> run.roleSnapshot.firstOrNull { it.id == id } ?: BuiltInRoles.all.firstOrNull { it.id == id } }
    return CreatureFacts(
        about = role?.keeperDescription().orEmpty().trim(),
        focus = taskRun?.progressMessage.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim(),
        status = taskRun?.status,
    )
}
