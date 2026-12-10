package ai.antigem.ui.teams

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ai.antigem.data.teams.ChatKind
import ai.antigem.data.teams.Routine
import ai.antigem.data.teams.TeamCore
import ai.antigem.data.teams.timers.RoutineSchedule
import ai.antigem.data.teams.timers.Routines
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.i18n.L
import ai.antigem.ui.components.mergedIntoRow
import ai.antigem.ui.components.toggleRowSemantics
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Teams ⋮ → Routines (docs/teams/04-tasks.md § Recurring): the switch for all of them, what happens to a missed run, and
 * each routine as a sentence with Pause / Run now / Edit / Delete. Only routines the user added or accepted exist.
 */
@Composable
fun RoutinesPage(onBack: () -> Unit, onChat: (String) -> Unit) {
    val company by TeamCore.company.collectAsState()
    val version by TeamCore.version.collectAsState()
    val routines = androidx.compose.runtime.remember(version) { Routines.list() }
    var editing by remember { mutableStateOf<Routine?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            TeamsTopBar(title = L.teams.routinesUi.routines, onBack = onBack)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp)) {
                item {
                    SettingSwitch(L.teams.routinesUi.runRoutines, L.teams.routinesUi.routinesRunOnlyWhileAntigemIs, company.routinesOn) {
                        TeamCore.saveCompany(company.copy(routinesOn = it))
                        ai.antigem.data.teams.timers.RoutineAlarm.schedule(TeamCore.app)
                    }
                    SettingSwitch(L.teams.routinesUi.runAMissedRoutineLater, L.teams.routinesUi.offARunMissedWhileAntigem, company.catchUpMissed) {
                        TeamCore.saveCompany(company.copy(catchUpMissed = it))
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    if (routines.isEmpty()) Text(L.teams.routinesUi.noRoutinesYetARoutineIs, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
                }
                items(routines, key = { it.id }) { r ->
                    RoutineRow(r, onEdit = { editing = r }, onDelete = { deleting = r }, onChat = onChat)
                    HorizontalDivider()
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { creating = true },
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            text = { Text(L.teams.routinesUi.newRoutine) },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)
        )
    }
    if (creating || editing != null) RoutineDialog(editing) { creating = false; editing = null }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(L.teams.routinesUi.deleteTitle(r.title)) },
            text = { Text(L.teams.routinesUi.itStopsForGoodItsPast) },
            confirmButton = { TextButton(onClick = { Routines.delete(r.id); deleting = null }) { Text(L.teams.routinesUi.delete) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(L.teams.routinesUi.cancel) } }
        )
    }
}

@Composable
private fun SettingSwitch(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleRowSemantics(checked, onChange).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.mergedIntoRow())
    }
}

@Composable
private fun RoutineRow(r: Routine, onEdit: () -> Unit, onDelete: () -> Unit, onChat: (String) -> Unit) {
    val m = TeamCore.member(r.memberId)
    val st = remember(r) { Routines.stats(r) }
    var menu by remember { mutableStateOf(false) }
    // TalkBack: the routine's texts and its on/off switch are one item (the ⋮ menu stays its own)
    Row(Modifier.fillMaxWidth().toggleRowSemantics(!r.paused, { on -> Routines.setPaused(r.id, !on) }).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (m != null) { MemberFace(m, 36.dp); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(sentence(r.schedule), m?.name).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            val next = when {
                r.paused -> L.teams.routinesUi.paused
                r.nextRunAt <= 0 -> L.teams.routinesUi.doneItRanOnce
                else -> L.teams.routinesUi.nextTime(whenText(r.nextRunAt))
            }
            val last = st.optString("last").takeIf { it.isNotBlank() }?.let { L.teams.routinesUi.lastWhat(it) }
            Text(listOfNotNull(next, last).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = !r.paused, onCheckedChange = { on -> Routines.setPaused(r.id, !on) },
            modifier = Modifier.mergedIntoRow())
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = L.teams.routinesUi.more) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(L.teams.routinesUi.runNow) }, onClick = {
                    menu = false
                    Routines.runNow(r.id).fold(
                        { AppToastHelper.showToast(L.teams.routinesUi.nameIsOnIt(m?.name ?: ""), ChatToastType.SUCCESS) },
                        { AppToastHelper.showToast(L.teams.routinesUi.couldntRunItError(it.message ?: ""), ChatToastType.ERROR) })
                })
                DropdownMenuItem(text = { Text(L.teams.routinesUi.edit) }, onClick = { menu = false; onEdit() })
                r.postTo?.let { chat -> DropdownMenuItem(text = { Text(TeamCore.chat(chat)?.title ?: "") }, onClick = { menu = false; onChat(chat) }) }
                DropdownMenuItem(text = { Text(L.teams.routinesUi.delete) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** New / edit: member, name, what to do, when, where results go, notify, also at night. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineDialog(existing: Routine?, onDismiss: () -> Unit) {
    val members by TeamCore.members.collectAsState()
    val spec0 = existing?.let { RoutineSchedule.parse(it.schedule) }
    var memberId by remember { mutableStateOf(existing?.memberId ?: members.firstOrNull()?.id ?: "") }
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var instructions by remember { mutableStateOf(existing?.instructions ?: "") }
    var kind by remember {
        mutableStateOf(when (spec0) { is RoutineSchedule.Weekdays -> "weekdays"; is RoutineSchedule.Weekly -> "weekly"; is RoutineSchedule.EveryHours -> "every"; is RoutineSchedule.Once -> "once"; else -> "daily" })
    }
    var time by remember {
        mutableStateOf(when (spec0) {
            is RoutineSchedule.Daily -> RoutineSchedule.hhmm(spec0.minute); is RoutineSchedule.Weekdays -> RoutineSchedule.hhmm(spec0.minute)
            is RoutineSchedule.Weekly -> RoutineSchedule.hhmm(spec0.minute); is RoutineSchedule.Once -> RoutineSchedule.format(spec0).substringAfterLast(' ')
            else -> "09:00"
        })
    }
    var days by remember { mutableStateOf((spec0 as? RoutineSchedule.Weekly)?.days ?: setOf(Calendar.MONDAY)) }
    var hours by remember { mutableStateOf(((spec0 as? RoutineSchedule.EveryHours)?.hours ?: 3).toString()) }
    var date by remember {
        mutableStateOf((spec0 as? RoutineSchedule.Once)?.let { RoutineSchedule.format(it).split(' ')[1] }
            ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() + 86_400_000L)))
    }
    var postTo by remember { mutableStateOf(existing?.postTo) }
    var notify by remember { mutableStateOf(existing?.notify ?: false) }
    var night by remember { mutableStateOf(existing?.alsoAtNight ?: false) }
    val spec = when (kind) {
        "weekdays" -> "weekdays $time"
        "weekly" -> "weekly ${RoutineSchedule.DAY_KEYS.filter { it.second in days }.joinToString(",") { it.first }} $time"
        "every" -> "every ${hours}h"
        "once" -> "once $date $time"
        else -> "daily $time"
    }
    val valid = memberId.isNotBlank() && instructions.isNotBlank() && RoutineSchedule.parse(spec) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) L.teams.routinesUi.newRoutine else L.teams.routinesUi.editRoutine) },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(L.teams.routinesUi.member, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    members.forEach { m -> FilterChip(selected = memberId == m.id, onClick = { memberId = m.id; postTo = null }, label = { Text(m.name) }) }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(L.teams.routinesUi.name) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                OutlinedTextField(value = instructions, onValueChange = { instructions = it }, label = { Text(L.teams.routinesUi.whatToDoEachTime) },
                    minLines = 3, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                Text(L.teams.routinesUi.whenText, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("daily" to L.teams.routinesUi.everyDay, "weekdays" to L.teams.routinesUi.weekdays, "weekly" to L.teams.routinesUi.weekly,
                        "every" to L.teams.routinesUi.everyFewHours, "once" to L.teams.routinesUi.once).forEach { (k, label) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(label) })
                    }
                }
                if (kind == "weekly") FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    RoutineSchedule.DAY_KEYS.forEach { (_, d) ->
                        FilterChip(selected = d in days, onClick = { days = if (d in days && days.size > 1) days - d else days + d }, label = { Text(dayName(d)) })
                    }
                }
                if (kind == "every") OutlinedTextField(value = hours, onValueChange = { v -> hours = v.filter { it.isDigit() }.take(2) },
                    label = { Text(L.teams.routinesUi.everyHowManyHours) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                else Row {
                    if (kind == "once") OutlinedTextField(value = date, onValueChange = { date = it.take(10) }, label = { Text(L.teams.routinesUi.dateYyyyMmDd) },
                        singleLine = true, modifier = Modifier.weight(1f).padding(end = 6.dp))
                    OutlinedTextField(value = time, onValueChange = { time = it.take(5) }, label = { Text(L.teams.routinesUi.timeHhMm) }, singleLine = true,
                        modifier = Modifier.weight(1f))
                }
                Text(L.teams.routinesUi.postResultsIn, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                val m = members.firstOrNull { it.id == memberId }
                val chats = remember(memberId) { TeamCore.chats().filter { memberId in it.memberIds && it.kind != ChatKind.SIDE && !it.title.startsWith("⏰") } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = postTo == null || TeamCore.chat(postTo!!)?.title?.startsWith("⏰") == true, onClick = { postTo = null },
                        label = { Text(L.teams.routinesUi.nameSRoutinesChat(m?.name ?: "")) })
                    chats.forEach { ch -> FilterChip(selected = postTo == ch.id, onClick = { postTo = ch.id }, label = { Text(ch.title) }) }
                }
                SettingSwitch(L.teams.routinesUi.notifyMe, L.teams.routinesUi.resultsComeAsANotificationOtherwise, notify) { notify = it }
                Row(Modifier.fillMaxWidth().toggleRowSemantics(night, { night = it }), verticalAlignment = Alignment.CenterVertically) {
                    Text(L.teams.routinesUi.alsoDuringQuietHours, modifier = Modifier.weight(1f))
                    Switch(checked = night, onCheckedChange = { night = it }, modifier = Modifier.mergedIntoRow())
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val result = if (existing == null) Routines.create(Routines.Draft(memberId, title, spec, instructions, postTo, notify, night))
                else Routines.update(existing.copy(memberId = memberId, title = title.trim().ifBlank { existing.title }, schedule = spec,
                    instructions = instructions.trim(), postTo = postTo ?: TeamCore.member(memberId)?.let { Routines.routinesChatOf(it).id },
                    notify = notify, alsoAtNight = night))
                result.fold({ onDismiss() }, { AppToastHelper.showToast(it.message ?: "", ChatToastType.ERROR) })
            }) { Text(L.teams.routinesUi.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.teams.routinesUi.cancel) } }
    )
}

/** "Every weekday at 09:00" in the app's language. */
fun sentence(schedule: String): String = when (val s = RoutineSchedule.parse(schedule)) {
    is RoutineSchedule.Daily -> L.teams.routinesUi.everyDayAtTime(RoutineSchedule.hhmm(s.minute))
    is RoutineSchedule.Weekdays -> L.teams.routinesUi.everyWeekdayAtTime(RoutineSchedule.hhmm(s.minute))
    is RoutineSchedule.Weekly -> L.teams.routinesUi.everyDaysAtTime(RoutineSchedule.DAY_KEYS.filter { it.second in s.days }.joinToString(", ") { dayName(it.second) },
        RoutineSchedule.hhmm(s.minute))
    is RoutineSchedule.EveryHours -> L.teams.routinesUi.everyCountHours(s.hours)
    is RoutineSchedule.Once -> L.teams.routinesUi.onceDateAtTime(SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(s.at)),
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(s.at)))
    null -> schedule
}

private fun dayName(day: Int): String = DateFormatSymbols.getInstance().shortWeekdays[day]

private fun whenText(t: Long): String {
    val sameDay = SimpleDateFormat("yyyyMMdd", Locale.US).let { it.format(Date(t)) == it.format(Date()) }
    return SimpleDateFormat(if (sameDay) "HH:mm" else "EEE d MMM HH:mm", Locale.getDefault()).format(Date(t))
}
