package com.hereliesaz.geministrator.intro

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.first_hive_feed
import com.hereliesaz.geministrator.resources.first_hive_objective
import com.hereliesaz.geministrator.resources.hive_pause_run
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.spatial_memory_view
import com.hereliesaz.geministrator.resources.tour_target_creatures
import com.hereliesaz.geministrator.resources.tour_target_prompts
import org.jetbrains.compose.resources.getString

/**
 * The visible name of every control the tutorial layer can point at, by string resource key, read from the app's own
 * resources in the keeper's language. Resource keys are compile-time, so this is the one place that lists them; a test
 * checks it has a row for every registered target.
 */
internal suspend fun tutorialLabels(): Map<String, String> = mapOf(
        "tour_target_prompts" to getString(Res.string.tour_target_prompts),
        "first_hive_objective" to getString(Res.string.first_hive_objective),
        "first_hive_feed" to getString(Res.string.first_hive_feed),
        "hive_pause_run" to getString(Res.string.hive_pause_run),
        "hive_stop_run" to getString(Res.string.hive_stop_run),
        "spatial_memory_view" to getString(Res.string.spatial_memory_view),
        "tour_target_creatures" to getString(Res.string.tour_target_creatures),
)
