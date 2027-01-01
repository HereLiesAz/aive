package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.queen.AntagonistChoices
import com.hereliesaz.geministrator.queen.AntagonistNumber
import com.hereliesaz.geministrator.queen.antagonistNumbersNatively
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.antagonist_attempts
import com.hereliesaz.geministrator.resources.antagonist_attempts_what
import com.hereliesaz.geministrator.resources.antagonist_creatures_per
import com.hereliesaz.geministrator.resources.antagonist_creatures_per_what
import com.hereliesaz.geministrator.resources.antagonist_takeovers
import com.hereliesaz.geministrator.resources.antagonist_takeovers_what
import com.hereliesaz.geministrator.resources.antagonist_when
import com.hereliesaz.geministrator.resources.antagonist_words_unchanged
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The user's numbers for the Antagonists, kept on this device ([AntagonistSettingsStore]). */
internal class AntagonistActions(val chosen: () -> AntagonistChoices, val set: (AntagonistChoices) -> Unit)

/** [next] held within what [number] may be, as it is kept: null for the usual number. */
internal fun antagonistChoice(number: AntagonistNumber, next: Int): Int? =
    next.coerceIn(number.least, number.most).takeIf { it != number.usual }

@Composable
internal fun AntagonistSection(antagonist: AntagonistActions) {
    var chosen by remember { mutableStateOf(antagonist.chosen()) }
    val numbers = remember(chosen) { antagonistNumbersNatively(chosen) }
    fun choose(next: AntagonistChoices) {
        antagonist.set(next)
        chosen = next
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NumberSetting(
            Res.string.antagonist_creatures_per, Res.string.antagonist_creatures_per_what, numbers.creaturesPer, "antagonist-creatures",
        ) { choose(chosen.copy(creaturesPer = it)) }
        NumberSetting(
            Res.string.antagonist_takeovers, Res.string.antagonist_takeovers_what, numbers.takeovers, "antagonist-takeovers",
        ) { choose(chosen.copy(takeovers = it)) }
        NumberSetting(
            Res.string.antagonist_attempts, Res.string.antagonist_attempts_what, numbers.attempts, "antagonist-attempts",
        ) { choose(chosen.copy(attempts = it)) }
        // The Antagonist's instructions are the owner's words and are sent as written, whatever these are set to.
        if (numbers.takeovers.value != numbers.takeovers.usual || numbers.attempts.value != numbers.attempts.usual) {
            Text(stringResource(Res.string.antagonist_words_unchanged), style = deviceDim)
        }
        Text(stringResource(Res.string.antagonist_when), style = deviceDim)
    }
}

@Composable
private fun NumberSetting(label: StringResource, what: StringResource, number: AntagonistNumber, tag: String, set: (Int?) -> Unit) {
    val name = stringResource(label)
    SectionItem {
        Stepper(
            name, number.value.toString(),
            { set(antagonistChoice(number, number.value - 1)) }, { set(antagonistChoice(number, number.value + 1)) }, tag,
        )
        Text(stringResource(what), style = deviceDim)
    }
}
