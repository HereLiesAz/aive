package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.confirm_cancel
import org.jetbrains.compose.resources.stringResource

/*
 * Nothing is removed or erased on one tap: the control asks its question under itself, with the word for yes and a way out.
 */

/** The question of a removal, under the control that asked for it. [tag] names the control; its answers are `$tag-confirm` and `$tag-cancel`. */
@Composable
internal fun ConfirmPrompt(question: String, yes: String, tag: String, onNo: () -> Unit, onYes: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(question, style = deviceDim)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            HudAction(yes, onYes, tag = "$tag-confirm")
            HudAction(stringResource(Res.string.confirm_cancel), onNo, tag = "$tag-cancel")
        }
    }
}

/** A removal said in a word: tapped, it asks [question]; [onConfirm] runs only on the yes. */
@Composable
internal fun ConfirmAction(label: String, question: String, tag: String, glyph: HudGlyph? = null, yes: String = label, onConfirm: () -> Unit) {
    // Keyed by the target: when a row above goes, an open question must not pass to the row that takes its place.
    var asking by remember(tag) { mutableStateOf(false) }
    Column {
        HudAction(label, { asking = true }, glyph = glyph, tag = tag)
        if (asking) ConfirmPrompt(question, yes, tag, onNo = { asking = false }) { asking = false; onConfirm() }
    }
}
