package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.schedules_every_day_at
import com.hereliesaz.geministrator.resources.schedules_every_hour
import com.hereliesaz.geministrator.resources.schedules_every_n_hours
import com.hereliesaz.geministrator.resources.schedules_friday
import com.hereliesaz.geministrator.resources.schedules_hive_gone
import com.hereliesaz.geministrator.resources.schedules_monday
import com.hereliesaz.geministrator.resources.schedules_saturday
import com.hereliesaz.geministrator.resources.schedules_sunday
import com.hereliesaz.geministrator.resources.schedules_thursday
import com.hereliesaz.geministrator.resources.schedules_tuesday
import com.hereliesaz.geministrator.resources.schedules_wednesday
import com.hereliesaz.geministrator.resources.schedules_weekday_at
import com.hereliesaz.geministrator.resources.schedules_add_coding_suite
import com.hereliesaz.geministrator.resources.schedules_at
import com.hereliesaz.geministrator.resources.schedules_daily
import com.hereliesaz.geministrator.resources.schedules_every
import com.hereliesaz.geministrator.resources.schedules_hourly
import com.hereliesaz.geministrator.resources.schedules_on
import com.hereliesaz.geministrator.resources.schedules_weekly
import androidx.compose.ui.semantics.Role
import com.hereliesaz.geministrator.resources.schedules_objective_hint
import com.hereliesaz.geministrator.resources.schedules_objective_field
import com.hereliesaz.geministrator.resources.schedules_the_saved_schedules_could_no
import com.hereliesaz.geministrator.resources.schedules_discard_them
import com.hereliesaz.geministrator.resources.schedules_run_now
import com.hereliesaz.geministrator.resources.schedules_remove
import com.hereliesaz.geministrator.resources.schedules_nothing_is_scheduled
import com.hereliesaz.geministrator.resources.schedules_schedule_a_hive
import com.hereliesaz.geministrator.resources.schedules_new_schedule
import com.hereliesaz.geministrator.resources.schedules_make_it
import com.hereliesaz.geministrator.resources.schedules_not_now
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.workflow.CodingWorkflowSuite
import com.hereliesaz.geministrator.workflow.schedule.HiveVetting
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hives set to run by themselves (docs/Scheduled-Workflows.md). A new schedule is off; turning it on reads the hive again, and a hive that
 * spends money, or that changed since, is refused in words. The ticker that starts what is due runs in [App].
 */
internal class SchedulesActions(
    val store: WorkflowScheduleStore,
    /** The hives a schedule can be made for. */
    val hives: suspend () -> List<HiveChoice>,
    /** What the host says about a hive as it is now, or null when it is gone. */
    val vet: suspend (hiveId: String) -> HiveVetting?,
    val now: () -> Long = ::currentEpochMillis,
    /** Puts the coding suite on this device with its suggested schedules, all off (`WorkflowLibraryHost.installCodingSuite`); null where it cannot be. */
    val addCodingSuite: (suspend () -> Unit)? = null,
)

/**
 * Whether any schedule the coding suite suggests is missing from [schedules], so adding the suite would
 * list something new. A schedule the keeper removed counts as missing: adding the suite lists it again, off.
 */
internal fun codingSuiteSchedulesMissing(schedules: List<WorkflowSchedule>): Boolean {
    val present = schedules.mapTo(mutableSetOf()) { it.id }
    return CodingWorkflowSuite.all().any { it.schedule != null && "schedule-${it.definition.id.value}" !in present }
}

private val WEEKDAYS = listOf(
    Res.string.schedules_monday, Res.string.schedules_tuesday, Res.string.schedules_wednesday, Res.string.schedules_thursday,
    Res.string.schedules_friday, Res.string.schedules_saturday, Res.string.schedules_sunday,
)

/** A cadence as its parts (the hour is the one on this device's clock); said by [text] in the person's language. */
internal sealed interface CadenceWords {
    data object EveryHour : CadenceWords
    data class EveryHours(val hours: Int) : CadenceWords
    data class Daily(val at: String) : CadenceWords
    data class Weekly(val day: Int, val at: String) : CadenceWords
}

internal fun scheduleCadenceWords(cadence: ScheduleCadence): CadenceWords {
    fun hour(h: Int) = h.toString().padStart(2, '0') + ":00"
    return when (cadence.kind) {
        ScheduleCadence.Kind.EveryHours -> if (cadence.everyHours == 1) CadenceWords.EveryHour else CadenceWords.EveryHours(cadence.everyHours)
        ScheduleCadence.Kind.Daily -> CadenceWords.Daily(hour(cadence.hourUtc))
        ScheduleCadence.Kind.Weekly -> CadenceWords.Weekly(cadence.dayOfWeek, hour(cadence.hourUtc))
    }
}

@Composable
internal fun CadenceWords.text(): String = when (this) {
    CadenceWords.EveryHour -> stringResource(Res.string.schedules_every_hour)
    is CadenceWords.EveryHours -> stringResource(Res.string.schedules_every_n_hours, hours)
    is CadenceWords.Daily -> stringResource(Res.string.schedules_every_day_at, at)
    is CadenceWords.Weekly -> stringResource(Res.string.schedules_weekday_at, stringResource(WEEKDAYS[day - 1]), at)
}

@Composable
internal fun SchedulesSection(actions: SchedulesActions) {
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); reload++ } }
    val schedules by produceState<List<WorkflowSchedule>>(emptyList(), reload) { value = runCatching { actions.store.all() }.getOrDefault(emptyList()) }
    val unreadable by produceState(false, reload) { value = runCatching { actions.store.unreadable() }.getOrDefault(false) }
    val scope = rememberLoggedScope()
    var said by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (unreadable) {
            Text(stringResource(Res.string.schedules_the_saved_schedules_could_no), style = deviceDim)
            HudAction(stringResource(Res.string.schedules_discard_them), { scope.launch { actions.store.discardUnreadable(); reload++ } }, tag = "schedules-discard")
        }
        schedules.forEach { schedule ->
            SectionItem {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(schedule.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
                    HudSwitch(
                        schedule.enabled,
                        { on ->
                            scope.launch {
                                said = setScheduleOn(actions, schedule, on)
                                reload++
                            }
                        },
                        "${schedule.name} on", tag = "schedule-on-${schedule.id}",
                    )
                }
                Text(scheduleCadenceWords(schedule.cadence).text() + "  ·  " + schedule.objective, style = deviceDim, maxLines = 2)
                schedule.lastNote?.let { Text(scheduleNoteLine(it), style = deviceDim) }
                Row {
                    HudAction(stringResource(Res.string.schedules_run_now), { scope.launch { actions.store.update(schedule.id) { it.copy(runNowRequested = true) }; reload++ } }, tag = "schedule-run-${schedule.id}")
                    HudAction(stringResource(Res.string.schedules_remove), { scope.launch { actions.store.remove(schedule.id); reload++ } }, tag = "schedule-remove-${schedule.id}")
                }
            }
        }
        if (schedules.isEmpty() && !unreadable) Text(stringResource(Res.string.schedules_nothing_is_scheduled), style = deviceDim)
        said?.let { Text(it, style = deviceDim) }
        val add = actions.addCodingSuite
        if (add != null && !unreadable && codingSuiteSchedulesMissing(schedules)) {
            HudAction(stringResource(Res.string.schedules_add_coding_suite), { scope.launch { add(); reload++ } }, tag = "schedules-add-coding-suite")
        }
        NewSchedule(actions) { reload++ }
    }
}

/** Turns a schedule on or off. On re-reads the hive: refused in words if it may not be scheduled, and bound to the hive as it is now. */
internal suspend fun setScheduleOn(actions: SchedulesActions, schedule: WorkflowSchedule, on: Boolean): String? {
    if (!on) {
        actions.store.update(schedule.id) { it.copy(enabled = false) }
        return null
    }
    val vetting = actions.vet(schedule.workflowId) ?: return getString(Res.string.schedules_hive_gone)
    vetting.refusal?.let { return it }
    actions.store.update(schedule.id) { it.copy(enabled = true, definitionFingerprint = vetting.fingerprint, lastNote = null) }
    return null
}

/** Makes a schedule, off: a hive, what it should work on, and when. */
@Composable
private fun NewSchedule(actions: SchedulesActions, changed: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (!open) {
        HudAction(stringResource(Res.string.schedules_schedule_a_hive), { open = true }, tag = "schedule-new")
        return
    }
    val hives by produceState<List<HiveChoice>>(emptyList()) { value = runCatching { actions.hives() }.getOrDefault(emptyList()) }
    var hive by remember { mutableStateOf<HiveChoice?>(null) }
    var objective by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ScheduleCadence.Kind.Daily) }
    var hours by remember { mutableIntStateOf(6) }
    var hour by remember { mutableIntStateOf(7) }
    var day by remember { mutableIntStateOf(1) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HudCaption(stringResource(Res.string.schedules_new_schedule))
        hives.forEach { choice ->
            ChoiceItem(hive?.id == choice.id, { hive = choice }, choice.name, tag = "schedule-hive-${choice.id}") {
                Text(choice.name, style = TextStyle(fontFamily = hudSerif(if (hive?.id == choice.id) FontWeight.Bold else FontWeight.Medium), fontSize = 17.sp, color = HudInk))
            }
        }
        HudField(objective, { objective = it }, stringResource(Res.string.schedules_objective_hint), stringResource(Res.string.schedules_objective_field))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for ((k, label) in listOf(ScheduleCadence.Kind.EveryHours to stringResource(Res.string.schedules_hourly), ScheduleCadence.Kind.Daily to stringResource(Res.string.schedules_daily), ScheduleCadence.Kind.Weekly to stringResource(Res.string.schedules_weekly))) {
                ChoiceRow(label, kind == k, { kind = k }, tag = "schedule-kind-${k.name}")
            }
        }
        when (kind) {
            ScheduleCadence.Kind.EveryHours -> Stepper(stringResource(Res.string.schedules_every), "$hours h", { hours = (hours - 1).coerceAtLeast(1) }, { hours = (hours + 1).coerceAtMost(24 * 7) })
            ScheduleCadence.Kind.Daily -> Stepper(stringResource(Res.string.schedules_at), hour.toString().padStart(2, '0') + ":00", { hour = (hour + 23) % 24 }, { hour = (hour + 1) % 24 })
            ScheduleCadence.Kind.Weekly -> {
                Stepper(stringResource(Res.string.schedules_on), stringResource(WEEKDAYS[day - 1]), { day = (day + 5) % 7 + 1 }, { day = day % 7 + 1 })
                Stepper(stringResource(Res.string.schedules_at), hour.toString().padStart(2, '0') + ":00", { hour = (hour + 23) % 24 }, { hour = (hour + 1) % 24 })
            }
        }
        Row {
            HudAction(stringResource(Res.string.schedules_make_it), {
                    val chosen = hive ?: return@HudAction
                    scope.launch {
                        val vetting = actions.vet(chosen.id)
                        if (vetting == null) { said = getString(Res.string.schedules_hive_gone); return@launch }
                        val cadence = when (kind) {
                            ScheduleCadence.Kind.EveryHours -> ScheduleCadence.everyHours(hours)
                            ScheduleCadence.Kind.Daily -> ScheduleCadence.daily(hour)
                            ScheduleCadence.Kind.Weekly -> ScheduleCadence.weekly(day, hour)
                        }
                        val at = actions.now()
                        actions.store.put(
                            WorkflowSchedule(
                                id = "schedule-$at", workflowId = chosen.id, name = chosen.name, objective = objective.trim(),
                                cadence = cadence, enabled = false, createdAtEpochMillis = at, definitionFingerprint = vetting.fingerprint,
                            ),
                        )
                        open = false
                        changed()
                    }
                },
                enabled = hive != null && objective.isNotBlank(), tag = "schedule-make",
            )
            HudAction(stringResource(Res.string.schedules_not_now), { open = false }, tag = "schedule-cancel")
        }
        said?.let { Text(it, style = deviceDim) }
    }
}

@Composable
private fun Stepper(label: String, value: String, less: () -> Unit, more: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = deviceDim, modifier = Modifier.weight(1f))
        HudAction("−", less)
        Text(value, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
        HudAction("+", more, modifier = Modifier)
    }
}

/** The failure prefixes [com.hereliesaz.geministrator.workflow.schedule.ScheduleTicker] and the mail trigger write, followed by an exception's own text. */
private val failureNotePrefixes = listOf("Could not start: ", "Could not check mail: ")

/** The exception text behind a failure note, or null when [note] is one of the app's own sentences. */
internal fun scheduleFailureRaw(note: String): String? =
    failureNotePrefixes.firstOrNull(note::startsWith)?.let { note.removePrefix(it) }

/** A schedule's last note: the app's own sentences as they are, a failure said plainly (the exception's text never reaches the screen). */
@Composable
internal fun scheduleNoteLine(note: String): String = scheduleFailureRaw(note)?.let { plainFailureLine(it) } ?: note
