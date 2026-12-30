package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.confirm_erase_training
import com.hereliesaz.geministrator.resources.training_erase
import com.hereliesaz.geministrator.resources.training_held
import com.hereliesaz.geministrator.resources.training_keep
import com.hereliesaz.geministrator.resources.training_keep_detail
import com.hereliesaz.geministrator.resources.training_level
import com.hereliesaz.geministrator.resources.training_not_saved
import com.hereliesaz.geministrator.resources.training_save
import com.hereliesaz.geministrator.resources.training_saved
import com.hereliesaz.geministrator.resources.training_steps
import com.hereliesaz.geministrator.workflow.refinement.LadderDatasetCapture
import com.hereliesaz.geministrator.workflow.refinement.LadderDatasetSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The training examples kept from checked steps and refinement levels, and where the platform lets the keeper save them ([ProjectFileService.saveTrainingExamplesAs]). */
internal class TrainingExamplesActions(val capture: LadderDatasetCapture, val save: suspend (fileName: String, content: String) -> ProjectFileDescriptor?)

/**
 * Settings > This device > Diagnostics and sharing: the switch that keeps training examples (off until turned on), how many there are, and the
 * two things that can be done with them. Saving a file the keeper chooses is the only way they leave the device.
 */
@Composable
internal fun TrainingExamplesRows(training: TrainingExamplesActions) {
    val capture = training.capture
    var revision by remember { mutableStateOf(0) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    val on = remember(capture, revision) { capture.enabled }
    val held by produceState<LadderDatasetSummary?>(null, capture, revision) { value = capture.summary() }
    Column(Modifier.fillMaxWidth()) {
        DeviceSwitch(stringResource(Res.string.training_keep), on, "device-training", detail = stringResource(Res.string.training_keep_detail)) { next ->
            capture.enabled = next
            revision++
        }
        val summary = held?.takeIf { it.records > 0 }
        if (summary != null) {
            Text(stringResource(Res.string.training_held, summary.records), style = deviceDim, modifier = Modifier.testTag("device-training-held"))
            if (summary.stepsAccepted + summary.stepsTurnedBack > 0) {
                Text(
                    stringResource(Res.string.training_steps, summary.stepsAccepted, summary.stepsTurnedBack, LadderDatasetSummary.ROWS_NEEDED),
                    style = deviceDim, modifier = Modifier.testTag("device-training-steps"),
                )
            }
            summary.usablePerLevel.forEach { (level, count) ->
                Text(stringResource(Res.string.training_level, level, count, LadderDatasetSummary.ROWS_NEEDED), style = deviceDim)
            }
            Row {
                HudAction(stringResource(Res.string.training_save), {
                    scope.launch {
                        said = null
                        said = try {
                            training.save(TRAINING_EXAMPLES_FILE_NAME, capture.exportJsonl())?.let { getString(Res.string.training_saved, it.displayName) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            getString(Res.string.training_not_saved, failure.message ?: failure::class.simpleName.orEmpty())
                        }
                    }
                }, tag = "device-training-save")
                ConfirmAction(stringResource(Res.string.training_erase), stringResource(Res.string.confirm_erase_training), "device-training-erase") {
                    scope.launch {
                        capture.clear()
                        said = null
                        revision++
                    }
                }
            }
        }
        said?.let { Text(it, style = deviceDim, modifier = Modifier.testTag("device-training-said")) }
    }
}
