package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.russhwolf.settings.Settings

/** The text sizes the keeper can pick, as percent of the platform's own text size. The steps are defined here and nowhere else. */
internal object TextScaleSteps {
    val steps: List<Int> = listOf(85, 100, 115, 130, 150)
    const val DEFAULT: Int = 100

    /** The step nearest [percent]; a value in between (a stale or hand-edited setting) lands on the closer step, the lower on a tie. */
    fun nearest(percent: Int): Int = steps.minWith(compareBy({ kotlin.math.abs(it - percent) }, { it }))

    /** The multiplier for [percent] (after snapping to a step). */
    fun factor(percent: Int): Float = nearest(percent) / 100f

    /** The next larger step, or the same one at the top. */
    fun larger(percent: Int): Int = steps.getOrElse(steps.indexOf(nearest(percent)) + 1) { steps.last() }

    /** The next smaller step, or the same one at the bottom. */
    fun smaller(percent: Int): Int = steps.getOrElse(steps.indexOf(nearest(percent)) - 1) { steps.first() }

    /** The font scale to give the root: the platform's own times the keeper's. Layout in dp is untouched. */
    fun fontScale(systemFontScale: Float, percent: Int): Float = systemFontScale * factor(percent)
}

/** The keeper's overall text size, kept on this device; read once at the root of each window (App.kt) so every sp in the app follows it. */
internal object TextScale {
    private val settings by lazy { Settings() }
    private const val KEY = "aive.appearance.textScalePercent.v1"

    var percent: Int by mutableStateOf(TextScaleSteps.nearest(Settings().getInt(KEY, TextScaleSteps.DEFAULT)))
        private set

    fun update(next: Int) {
        val step = TextScaleSteps.nearest(next)
        percent = step
        settings.putInt(KEY, step)
    }
}
