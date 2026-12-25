package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.stringResource

/**
 * A button press (Approve, Stop, Pause...) that did not go through. It is a notice about that press,
 * not a change to the hive: the hive keeps whatever state it had.
 */
internal data class ActionFailure(val what: String, val raw: String) {
    /** What is said: what did not happen, then why in the failure's own words, secrets masked. The log keeps the whole behind its tap. */
    val notice: String
        get() = packFailureText(what, com.hereliesaz.geministrator.control.ControlRedaction.scrub(raw))
}

internal fun actionFailureOf(what: String, failure: Throwable): ActionFailure = ActionFailure(
    what = what,
    raw = failure.message?.trim().takeUnless { it.isNullOrEmpty() } ?: failure::class.simpleName.orEmpty(),
)
