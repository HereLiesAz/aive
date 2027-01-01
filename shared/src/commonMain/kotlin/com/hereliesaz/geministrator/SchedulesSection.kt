package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_discard_schedules
import com.hereliesaz.geministrator.resources.confirm_remove_schedule
import com.hereliesaz.geministrator.resources.schedules_change_start
import com.hereliesaz.geministrator.resources.schedules_less
import com.hereliesaz.geministrator.resources.schedules_minutes
import com.hereliesaz.geministrator.resources.schedules_most_a_day
import com.hereliesaz.geministrator.resources.schedules_save_start
import com.hereliesaz.geministrator.resources.schedules_smallest_gap
import com.hereliesaz.geministrator.resources.schedules_more
import com.hereliesaz.geministrator.resources.schedules_run_requested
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
import com.hereliesaz.geministrator.resources.places_loading
import com.hereliesaz.geministrator.resources.places_no_hives_to_start
import com.hereliesaz.geministrator.resources.schedules_trigger_time
import com.hereliesaz.geministrator.resources.schedules_trigger_web_call
import com.hereliesaz.geministrator.resources.schedules_trigger_mail
import com.hereliesaz.geministrator.resources.schedules_web_call_unsupported
import com.hereliesaz.geministrator.resources.schedules_web_call_problem
import com.hereliesaz.geministrator.resources.schedules_web_call_off
import com.hereliesaz.geministrator.resources.schedules_web_call_address
import com.hereliesaz.geministrator.resources.schedules_web_call_temporary
import com.hereliesaz.geministrator.resources.schedules_copy_address
import com.hereliesaz.geministrator.resources.schedules_copy_token
import com.hereliesaz.geministrator.resources.schedules_new_token
import com.hereliesaz.geministrator.resources.schedules_mail_filter_hint
import com.hereliesaz.geministrator.resources.schedules_mail_filter_field
import com.hereliesaz.geministrator.resources.schedules_mail_needs
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.StringResource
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.workflow.CodingWorkflowSuite
import com.hereliesaz.geministrator.workflow.schedule.HiveVetting
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.ScheduleTrigger
import com.hereliesaz.geministrator.workflow.schedule.WebCallSetting
import com.hereliesaz.geministrator.workflow.schedule.webCallAddress
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hereliesaz.geministrator.resources.schedules_switch
import com.hereliesaz.geministrator.resources.schedules_hours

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
    /** The listener for web-call schedules; null where this device cannot listen. */
    val webCall: WebCallSetting? = null,
    /** Whether there is an MCP host to see new mail through. */
    val mailAvailable: Boolean = false,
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
    // Null while they are first being read.
    val read by produceState<List<WorkflowSchedule>?>(null, reload) { value = runCatching { actions.store.all() }.getOrDefault(emptyList()) }
    val schedules = read.orEmpty()
    val unreadable by produceState(false, reload) { value = runCatching { actions.store.unreadable() }.getOrDefault(false) }
    val scope = rememberLoggedScope()
    // What a switch was refused for, and by which schedule: said under that one.
    var said by remember { mutableStateOf<Pair<String, String>?>(null) }
    var making by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf<WorkflowSchedule?>(null) }
    changing?.let { schedule ->
        PageHeader(schedule.name, tag = "schedule-start-back") { changing = null }
        ChangeStart(actions, schedule) { changing = null; reload++ }
        return
    }
    // A new schedule has a screen of its own.
    if (making) {
        PageHeader(stringResource(Res.string.schedules_new_schedule), tag = "schedule-back") { making = false }
        NewSchedule(actions) { making = false; reload++ }
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (unreadable) {
            Text(stringResource(Res.string.schedules_the_saved_schedules_could_no), style = deviceDim)
            ConfirmAction(stringResource(Res.string.schedules_discard_them), stringResource(Res.string.confirm_discard_schedules), "schedules-discard") { scope.launch { actions.store.discardUnreadable(); reload++ } }
        }
        schedules.forEach { schedule ->
            SectionItem {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(schedule.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
                    HudSwitch(
                        schedule.enabled,
                        { on ->
                            scope.launch {
                                said = setScheduleOn(actions, schedule, on)?.let { schedule.id to it }
                                reload++
                            }
                        },
                        stringResource(Res.string.schedules_switch, schedule.name), tag = "schedule-on-${schedule.id}",
                    )
                }
                val starts = when (schedule.trigger.kind) {
                    ScheduleTrigger.Kind.Time -> scheduleCadenceWords(schedule.cadence).text()
                    else -> stringResource(triggerLabel(schedule.trigger.kind))
                }
                Text(starts + "  ·  " + schedule.objective, style = deviceDim, maxLines = 2)
                if (schedule.trigger.kind == ScheduleTrigger.Kind.Webhook) WebCallRows(actions.webCall, schedule)
                said?.takeIf { it.first == schedule.id }?.let { Text(it.second, style = deviceDim) }
                if (schedule.runNowRequested) Text(stringResource(Res.string.schedules_run_requested), style = deviceDim)
                schedule.lastNote?.let { Text(scheduleNoteLine(it), style = deviceDim) }
                Row {
                    HudAction(stringResource(Res.string.schedules_run_now), { scope.launch { actions.store.update(schedule.id) { it.copy(runNowRequested = true) }; reload++ } }, tag = "schedule-run-${schedule.id}")
                    HudAction(stringResource(Res.string.schedules_change_start), { changing = schedule }, tag = "schedule-start-${schedule.id}")
                    ConfirmAction(stringResource(Res.string.schedules_remove), stringResource(Res.string.confirm_remove_schedule, schedule.name), "schedule-remove-${schedule.id}") { scope.launch { actions.store.remove(schedule.id); reload++ } }
                }
            }
        }
        if (read == null) Text(stringResource(Res.string.places_loading), style = deviceDim)
        else if (schedules.isEmpty() && !unreadable) Text(stringResource(Res.string.schedules_nothing_is_scheduled), style = deviceDim)
        val add = actions.addCodingSuite
        if (add != null && !unreadable && codingSuiteSchedulesMissing(schedules)) {
            HudAction(stringResource(Res.string.schedules_add_coding_suite), { scope.launch { add(); reload++ } }, tag = "schedules-add-coding-suite")
        }
        HudAction(stringResource(Res.string.schedules_schedule_a_hive), { making = true }, tag = "schedule-new")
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

private fun triggerLabel(kind: ScheduleTrigger.Kind): StringResource = when (kind) {
    ScheduleTrigger.Kind.Time -> Res.string.schedules_trigger_time
    ScheduleTrigger.Kind.Webhook -> Res.string.schedules_trigger_web_call
    ScheduleTrigger.Kind.EmailArrival -> Res.string.schedules_trigger_mail
}

/** Where a web-call schedule is called, with its address and the listener's secret to copy. */
@Composable
private fun WebCallRows(webCall: WebCallSetting?, schedule: WorkflowSchedule) {
    if (webCall == null) {
        Text(stringResource(Res.string.schedules_web_call_unsupported), style = deviceDim)
        return
    }
    webCall.problem?.let { Text(stringResource(Res.string.schedules_web_call_problem, it), style = deviceDim) }
    val base = webCall.baseUrl
    if (!schedule.enabled || base == null) {
        Text(stringResource(Res.string.schedules_web_call_off), style = deviceDim)
        return
    }
    val clipboard = LocalClipboardManager.current
    val address = webCallAddress(base, schedule.id)
    Text(stringResource(Res.string.schedules_web_call_address, address), style = deviceDim)
    if (webCall.tokenIsTemporary) Text(stringResource(Res.string.schedules_web_call_temporary), style = deviceDim)
    Row {
        HudAction(stringResource(Res.string.schedules_copy_address), { clipboard.setText(AnnotatedString(address)) }, tag = "schedule-address-${schedule.id}")
        HudAction(stringResource(Res.string.schedules_copy_token), webCall.onCopyToken, tag = "schedule-token-${schedule.id}")
        HudAction(stringResource(Res.string.schedules_new_token), webCall.onResetToken, tag = "schedule-token-reset-${schedule.id}")
    }
}

/** What starts a schedule while the keeper is choosing it: [from] as it is, or the defaults of a new one. */
private class StartChoice(from: WorkflowSchedule?) {
    private val was = from?.trigger ?: ScheduleTrigger()
    var trigger by mutableStateOf(was.kind)
    var cadenceKind by mutableStateOf(from?.cadence?.kind ?: ScheduleCadence.Kind.Daily)
    var hours by mutableIntStateOf(from?.cadence?.takeIf { it.kind == ScheduleCadence.Kind.EveryHours }?.everyHours ?: 6)
    var hour by mutableIntStateOf(from?.cadence?.hourUtc ?: 7)
    var day by mutableIntStateOf(from?.cadence?.dayOfWeek ?: 1)
    var mailFilter by mutableStateOf(was.mailFilter)
    var gapMinutes by mutableIntStateOf(was.minIntervalMinutes)
    var dailyCap by mutableIntStateOf(was.dailyCap)

    fun cadence(): ScheduleCadence = when (cadenceKind) {
        ScheduleCadence.Kind.EveryHours -> ScheduleCadence.everyHours(hours)
        ScheduleCadence.Kind.Daily -> ScheduleCadence.daily(hour)
        ScheduleCadence.Kind.Weekly -> ScheduleCadence.weekly(day, hour)
    }

    fun trigger(): ScheduleTrigger = was.copy(kind = trigger, mailFilter = mailFilter.trim(), minIntervalMinutes = gapMinutes, dailyCap = dailyCap)
}

/** The gaps between triggered starts the keeper steps through, in minutes. */
internal val TRIGGER_GAP_STEPS = listOf(1, 5, 10, 15, 30, 60, 120, 240, 480, ScheduleTrigger.MAX_MINUTES)

/** The daily caps on triggered starts the keeper steps through. */
internal val TRIGGER_CAP_STEPS = listOf(1, 2, 3, 5, 10, 20, 50, 100, 200, ScheduleTrigger.MAX_DAILY_CAP)

/** The next of [steps] above or below [value], or the last one that way. */
internal fun nextStep(steps: List<Int>, value: Int, up: Boolean): Int =
    if (up) steps.firstOrNull { it > value } ?: steps.last() else steps.lastOrNull { it < value } ?: steps.first()

/** The choice of what starts a schedule: the clock, a web call or new mail, and the limits on the last two. */
@Composable
private fun StartFields(actions: SchedulesActions, choice: StartChoice) {
    // Only the starts this device can make are offered, and the one the schedule already has.
    val held = remember(choice) { choice.trigger }
    val triggers = listOfNotNull(
        ScheduleTrigger.Kind.Time,
        ScheduleTrigger.Kind.Webhook.takeIf { actions.webCall != null || held == it },
        ScheduleTrigger.Kind.EmailArrival.takeIf { actions.mailAvailable || held == it },
    )
    if (triggers.size > 1) {
        Column {
            triggers.forEach { ChoiceRow(stringResource(triggerLabel(it)), choice.trigger == it, { choice.trigger = it }, tag = "schedule-trigger-${it.name}") }
        }
    }
    if (choice.trigger == ScheduleTrigger.Kind.EmailArrival) {
        HudField(choice.mailFilter, { choice.mailFilter = it }, stringResource(Res.string.schedules_mail_filter_hint), stringResource(Res.string.schedules_mail_filter_field))
        Text(stringResource(Res.string.schedules_mail_needs), style = deviceDim)
    }
    if (choice.trigger != ScheduleTrigger.Kind.Time) {
        Stepper(
            stringResource(Res.string.schedules_smallest_gap), stringResource(Res.string.schedules_minutes, choice.gapMinutes),
            { choice.gapMinutes = nextStep(TRIGGER_GAP_STEPS, choice.gapMinutes, up = false) },
            { choice.gapMinutes = nextStep(TRIGGER_GAP_STEPS, choice.gapMinutes, up = true) },
            tag = "schedule-gap",
        )
        Stepper(
            stringResource(Res.string.schedules_most_a_day), choice.dailyCap.toString(),
            { choice.dailyCap = nextStep(TRIGGER_CAP_STEPS, choice.dailyCap, up = false) },
            { choice.dailyCap = nextStep(TRIGGER_CAP_STEPS, choice.dailyCap, up = true) },
            tag = "schedule-cap",
        )
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for ((k, label) in listOf(ScheduleCadence.Kind.EveryHours to stringResource(Res.string.schedules_hourly), ScheduleCadence.Kind.Daily to stringResource(Res.string.schedules_daily), ScheduleCadence.Kind.Weekly to stringResource(Res.string.schedules_weekly))) {
            ChoiceRow(label, choice.cadenceKind == k, { choice.cadenceKind = k }, tag = "schedule-kind-${k.name}")
        }
    }
    val atHour: @Composable () -> Unit = {
        Stepper(stringResource(Res.string.schedules_at), choice.hour.toString().padStart(2, '0') + ":00", { choice.hour = (choice.hour + 23) % 24 }, { choice.hour = (choice.hour + 1) % 24 })
    }
    when (choice.cadenceKind) {
        ScheduleCadence.Kind.EveryHours -> Stepper(stringResource(Res.string.schedules_every), stringResource(Res.string.schedules_hours, choice.hours.toString()), { choice.hours = (choice.hours - 1).coerceAtLeast(1) }, { choice.hours = (choice.hours + 1).coerceAtMost(24 * 31) })
        ScheduleCadence.Kind.Daily -> atHour()
        ScheduleCadence.Kind.Weekly -> {
            Stepper(stringResource(Res.string.schedules_on), stringResource(WEEKDAYS[choice.day - 1]), { choice.day = (choice.day + 5) % 7 + 1 }, { choice.day = choice.day % 7 + 1 })
            atHour()
        }
    }
}

/** Changes what starts [schedule]; whether it is on, its hive and its objective stay as they are. */
@Composable
private fun ChangeStart(actions: SchedulesActions, schedule: WorkflowSchedule, done: () -> Unit) {
    val choice = remember(schedule.id) { StartChoice(schedule) }
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(schedule.objective, style = deviceDim, maxLines = 2)
        StartFields(actions, choice)
        HudAction(stringResource(Res.string.schedules_save_start), {
            scope.launch {
                actions.store.update(schedule.id) { it.startedBy(choice.cadence(), choice.trigger(), actions.now()) }
                done()
            }
        }, tag = "schedule-start-save")
    }
}

/** Makes a schedule, off: a hive, what it should work on, and what starts it. */
@Composable
private fun NewSchedule(actions: SchedulesActions, made: () -> Unit) {
    val hives by produceState<List<HiveChoice>?>(null) { value = runCatching { actions.hives() }.getOrDefault(emptyList()) }
    var hive by remember { mutableStateOf<HiveChoice?>(null) }
    var objective by remember { mutableStateOf("") }
    val start = remember { StartChoice(null) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hives == null) Text(stringResource(Res.string.places_loading), style = deviceDim)
        else if (hives.orEmpty().isEmpty()) Text(stringResource(Res.string.places_no_hives_to_start), style = deviceDim)
        hives.orEmpty().forEach { choice ->
            ChoiceItem(hive?.id == choice.id, { hive = choice }, choice.name, tag = "schedule-hive-${choice.id}") {
                Text(choice.name, style = TextStyle(fontFamily = hudSerif(if (hive?.id == choice.id) FontWeight.Bold else FontWeight.Medium), fontSize = 17.sp, color = HudInk))
            }
        }
        HudField(objective, { objective = it }, stringResource(Res.string.schedules_objective_hint), stringResource(Res.string.schedules_objective_field))
        StartFields(actions, start)
        HudAction(stringResource(Res.string.schedules_make_it), {
                val chosen = hive ?: return@HudAction
                scope.launch {
                    val vetting = actions.vet(chosen.id)
                    if (vetting == null) { said = getString(Res.string.schedules_hive_gone); return@launch }
                    val at = actions.now()
                    actions.store.put(
                        WorkflowSchedule(
                            id = "schedule-$at", workflowId = chosen.id, name = chosen.name, objective = objective.trim(),
                            cadence = start.cadence(), enabled = false, createdAtEpochMillis = at, definitionFingerprint = vetting.fingerprint,
                            trigger = start.trigger(),
                        ),
                    )
                    made()
                }
            },
            enabled = hive != null && objective.isNotBlank(), tag = "schedule-make",
        )
        said?.let { Text(it, style = deviceDim) }
    }
}

/** A number or a choice stepped down and up, under [label]. */
@Composable
internal fun Stepper(label: String, value: String, less: () -> Unit, more: () -> Unit, tag: String? = null) {
    val lessTag = tag?.let { "$it-less" }
    val moreTag = tag?.let { "$it-more" }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = deviceDim, modifier = Modifier.weight(1f))
        HudIconButton(HudGlyph.Minus, stringResource(Res.string.schedules_less, label), less, tag = lessTag)
        Text(value, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
        HudIconButton(HudGlyph.Plus, stringResource(Res.string.schedules_more, label), more, tag = moreTag)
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
