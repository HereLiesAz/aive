package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import kotlinx.serialization.Serializable

/** What happened to a hive that the keeper is told in words, with why. The spend stop, the review hold and a finished hive have their own notes already. */
@Serializable
internal enum class HiveTransition { Rested, Blocked, Stopped, Failed }

/** Which transition [run] is in now, or null when it is in none of them (pure: the same state gives the same answer). */
internal fun hiveTransition(definition: WorkflowDefinition, run: WorkflowRun): HiveTransition? =
    askQueenRules("lifecycle.hiveTransition", lifecycleSwarm(definition, run))

/** The one note for the hive's transition, with its reason, or null. Its id is stable for the hive and the transition, so it is said once. */
internal fun hiveLifecycleNote(definition: WorkflowDefinition, run: WorkflowRun): QueenNote? =
    askQueenRules<LifecycleSwarm, LifecycleNote?>("lifecycle.hiveLifecycleNote", lifecycleSwarm(definition, run))?.note()
