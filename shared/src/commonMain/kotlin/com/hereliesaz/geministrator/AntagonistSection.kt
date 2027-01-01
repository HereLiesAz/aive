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
import com.hereliesaz.geministrator.queen.AntagonistAttempts
import com.hereliesaz.geministrator.queen.AntagonistChoices
import com.hereliesaz.geministrator.queen.AntagonistFrequency
import com.hereliesaz.geministrator.queen.antagonistCasesNatively
import com.hereliesaz.geministrator.queen.antagonistCreaturesPerNatively
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.antagonist_attempts
import com.hereliesaz.geministrator.resources.antagonist_attempts_aggressive
import com.hereliesaz.geministrator.resources.antagonist_attempts_standard
import com.hereliesaz.geministrator.resources.antagonist_attempts_what
import com.hereliesaz.geministrator.resources.antagonist_frequency
import com.hereliesaz.geministrator.resources.antagonist_frequency_high
import com.hereliesaz.geministrator.resources.antagonist_frequency_low
import com.hereliesaz.geministrator.resources.antagonist_frequency_medium
import com.hereliesaz.geministrator.resources.antagonist_frequency_what
import com.hereliesaz.geministrator.resources.antagonist_when
import org.jetbrains.compose.resources.stringResource

/** The user's choices for the Antagonists, kept on this device ([AntagonistSettingsStore]). */
internal class AntagonistActions(val chosen: () -> AntagonistChoices, val set: (AntagonistChoices) -> Unit)

@Composable
internal fun AntagonistSection(antagonist: AntagonistActions) {
    var chosen by remember { mutableStateOf(antagonist.chosen()) }
    fun choose(next: AntagonistChoices) {
        antagonist.set(next)
        chosen = next
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SectionItem {
            Text(stringResource(Res.string.antagonist_frequency), style = deviceDim)
            for (frequency in AntagonistFrequency.entries) {
                val label = when (frequency) {
                    AntagonistFrequency.High -> Res.string.antagonist_frequency_high
                    AntagonistFrequency.Medium -> Res.string.antagonist_frequency_medium
                    AntagonistFrequency.Low -> Res.string.antagonist_frequency_low
                }
                ChoiceRow(
                    stringResource(label, antagonistCreaturesPerNatively(frequency).toString()), chosen.frequency == frequency,
                    { choose(chosen.copy(frequency = frequency)) }, tag = "antagonist-frequency-${frequency.name}",
                )
            }
            Text(stringResource(Res.string.antagonist_frequency_what), style = deviceDim)
        }
        SectionItem {
            Text(stringResource(Res.string.antagonist_attempts), style = deviceDim)
            for (attempts in AntagonistAttempts.entries) {
                val label = when (attempts) {
                    AntagonistAttempts.Standard -> Res.string.antagonist_attempts_standard
                    AntagonistAttempts.Aggressive -> Res.string.antagonist_attempts_aggressive
                }
                ChoiceRow(
                    stringResource(label, antagonistCasesNatively(attempts).toString()), chosen.attempts == attempts,
                    { choose(chosen.copy(attempts = attempts)) }, tag = "antagonist-attempts-${attempts.name}",
                )
            }
            Text(stringResource(Res.string.antagonist_attempts_what), style = deviceDim)
        }
        Text(stringResource(Res.string.antagonist_when), style = deviceDim)
    }
}
