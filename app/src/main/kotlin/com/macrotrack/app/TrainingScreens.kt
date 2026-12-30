package com.macrotrack.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.macrotrack.core.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private fun timer(ms: Long) = ((ms + 999) / 1000).coerceAtLeast(0).let { "${it / 60}:${"%02d".format(it % 60)}" }

@Composable
fun RoutinesScreen(m: AppModel) {
    val t = m.training
    t.active?.let { return WorkoutScreen(m, it) }
    t.editing?.let { (r, old) -> return RoutineEditor(m, r, old) }
    Page("Workouts") {
        BackToToday(m)
        Button({ t.editing = Routine("", moves = listOf(Move(""))) to null }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Make my own routine") }
        t.routines.forEach { RoutineCard(m, it) }
        Muted("Stop if something hurts. If you have a heart condition, an injury or haven't exercised in a long time, ask your doctor first.")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineCard(m: AppModel, r: Routine) = key(r.name) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide exercises" else "Show exercises") { open = !open }) {
            Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Muted("About ${r.minutes} min, ${r.moves.size} ${if (r.moves.size == 1) "exercise" else "exercises"}" + if (r.days.isEmpty()) "" else ". " + r.days.sorted().joinToString { weekdays[it - 1] })
            if (r.about.isNotEmpty()) Text(r.about)
        }
        if (open) {
            r.moves.forEach { x -> Column { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(x.name, Modifier.weight(1f), fontWeight = FontWeight.Medium); Muted(x.inWords) }; if (x.tip.isNotEmpty()) Muted(x.tip) } }
            Text("Which days?", fontWeight = FontWeight.Medium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { weekdays.forEachIndexed { i, d -> FilterChip(i + 1 in r.days, { m.training.plan(r, i + 1) }, { Text(d) }) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ m.training.start(r) }) { Text("Start") }; TextButton({ m.training.editing = r to r.name }) { Text("Change") } }
    }
}

@Composable
private fun RoutineEditor(m: AppModel, r: Routine, old: String?) {
    val t = m.training
    fun set(n: Routine) { t.editing = n to old }
    fun set(i: Int, x: Move) = set(r.copy(moves = r.moves.mapIndexed { n, y -> if (n == i) x else y }))
    Page(if (old == null) "New routine" else "Change routine") {
        OutlinedTextField(r.name, { set(r.copy(name = it)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        r.moves.forEachIndexed { i, x -> key(i, r.moves.size) {
            var sets by remember { mutableStateOf("${x.sets}") }; var amount by remember(x.seconds > 0) { mutableStateOf("${if (x.seconds > 0) x.seconds else x.reps}") }; var rest by remember { mutableStateOf("${x.rest}") }
            Panel {
                OutlinedTextField(x.name, { set(i, x.copy(name = it)) }, Modifier.fillMaxWidth(), label = { Text("Exercise") }, singleLine = true, trailingIcon = { if (r.moves.size > 1) IconButton({ set(r.copy(moves = r.moves.filterIndexed { n, _ -> n != i })) }) { Icon(Icons.Default.Close, "Remove ${x.name.ifBlank { "exercise" }}") } })
                Choices(listOf(false, true), x.seconds > 0, { if (it) "By time" else "By reps" }) { timed -> set(i, if (timed) x.copy(reps = 0, seconds = 30) else x.copy(reps = 10, seconds = 0)) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Sets", sets, { sets = it; it.toIntOrNull()?.let { n -> set(i, x.copy(sets = n)) } }, Modifier.weight(1f), whole = true)
                    NumberField(if (x.seconds > 0) "Time" else "Reps", amount, { amount = it; it.toIntOrNull()?.takeIf { n -> n > 0 }?.let { n -> set(i, if (x.seconds > 0) x.copy(seconds = n) else x.copy(reps = n)) } }, Modifier.weight(1f), if (x.seconds > 0) "s" else null, whole = true)
                    NumberField("Rest", rest, { rest = it; it.toIntOrNull()?.let { n -> set(i, x.copy(rest = n.coerceAtMost(900))) } }, Modifier.weight(1f), "s", whole = true)
                }
            }
        } }
        OutlinedButton({ set(r.copy(moves = r.moves + Move(""))) }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add exercise") }
        Text("What kind is it?", fontWeight = FontWeight.Medium); Muted("This decides the calorie estimate.")
        Choices(listOf(Exercise.WEIGHTS, Exercise.HIIT, Exercise.INCLINE_WALK, Exercise.WALK, Exercise.RUN, Exercise.CYCLE, Exercise.YOGA), r.kind, { it.label }) { set(r.copy(kind = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { OutlinedButton({ t.editing = null }, Modifier.weight(1f)) { Text("Cancel") }; Button({ t.save(r, old) }, Modifier.weight(1f)) { Text("Save") } }
        val starter = Workouts.starters.any { it.name == old }
        if (old != null && t.isOwn(Routine(old))) TextButton({ t.delete(Routine(old)) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(if (starter) "Go back to the original" else "Delete this routine") }
    }
}

@Composable
private fun WorkoutScreen(m: AppModel, w: Workout) = Page(w.routine.name) {
    val t = m.training; val view = LocalView.current; val buzz = LocalHapticFeedback.current
    // The timer is no use on a dark screen.
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    var now by remember { mutableLongStateOf(m.now()) }
    LaunchedEffect(Unit) { while (true) { now = m.now(); delay(250) } }
    var quitting by remember { mutableStateOf(false) }
    val total = w.routine.moves.sumOf { it.sets }; val next = w.next
    LinearProgressIndicator({ if (total == 0) 1f else w.sets.size.toFloat() / total }, Modifier.fillMaxWidth())
    Muted("${w.sets.size} of $total sets, ${((now - w.start) / 60_000).coerceAtLeast(0)} min")
    val resting = w.restUntil > now
    var rested by remember { mutableStateOf(false) }
    LaunchedEffect(resting) { if (resting) rested = true else if (rested) { rested = false; buzz.performHapticFeedback(HapticFeedbackType.LongPress) } }
    if (next == null) Panel {
        Text("All done", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        val min = t.minutes(w)
        Text("${min.roundToInt()} minutes, about ${Workouts.burned(w.routine, min, m.profile?.weightKg ?: 80.0).roundToInt()} calories above resting")
        Button(t::finish, Modifier.fillMaxWidth()) { Text("Log workout") }
    } else {
        val (i, n) = next; val move = w.routine.moves[i]
        if (resting) Panel {
            Text("Rest", fontWeight = FontWeight.Medium); Text(timer(w.restUntil - now), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
            Muted("Next: ${move.name}, set $n of ${move.sets}"); OutlinedButton(t::skipRest) { Text("Skip the rest") }
        } else key(i, n) { SetPanel(m, move, n, now) }
    }
    Heading("Exercises")
    w.routine.moves.forEachIndexed { i, x ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val done = w.done(i)
            Icon(if (done >= x.sets) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, if (done >= x.sets) "Done" else null, tint = if (i == next?.first || done >= x.sets) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            Text(x.name, Modifier.weight(1f), fontWeight = if (i == next?.first) FontWeight.SemiBold else null); Muted("$done of ${x.inWords}")
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (w.sets.isNotEmpty()) TextButton(t::undoSet) { Text("Undo last set") }
        if (next != null) TextButton(t::skipMove) { Text("Skip exercise") }
    }
    if (next != null) OutlinedButton({ quitting = true }, Modifier.fillMaxWidth()) { Text("Finish early") }
    if (quitting) AlertDialog({ quitting = false }, title = { Text("Finish now?") }, text = { Text(if (w.sets.isEmpty()) "Nothing is done yet, so nothing will be logged." else "Log what you've done so far, or throw it away.") },
        confirmButton = { TextButton({ quitting = false; t.finish() }) { Text(if (w.sets.isEmpty()) "Finish" else "Log it") } },
        dismissButton = { Row { if (w.sets.isNotEmpty()) TextButton({ quitting = false; t.drop() }) { Text("Throw away") }; TextButton({ quitting = false }) { Text("Keep going") } } })
}

@Composable
private fun SetPanel(m: AppModel, move: Move, n: Int, now: Long) = Panel {
    val t = m.training; val last = t.last[move.name]; val scale = if (m.metric) 1.0 else LB
    Text(move.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text("Set $n of ${move.sets}: " + if (move.seconds > 0) timer(move.seconds * 1000L) else "${move.reps} reps")
    if (move.tip.isNotEmpty()) Muted(move.tip)
    if (move.seconds > 0) {
        var end by rememberSaveable { mutableLongStateOf(0L) }
        if (end == 0L) Button({ end = m.now() + move.seconds * 1000L }, Modifier.fillMaxWidth()) { Text("Start the timer") }
        else {
            Text(timer(end - now), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
            LaunchedEffect(now >= end) { if (now >= end) t.doneSet(move.seconds, 0.0) }
        }
        TextButton({ t.doneSet(if (end == 0L) move.seconds else (move.seconds - ((end - m.now()) / 1000).toInt()).coerceIn(1, move.seconds), 0.0) }) { Text("Mark it done") }
    } else {
        var reps by rememberSaveable { mutableStateOf("${move.reps}") }
        var weight by rememberSaveable { mutableStateOf(last?.weight?.takeIf { it > 0 }?.let { (it / scale).show() }.orEmpty()) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Reps", reps, { reps = it }, Modifier.weight(1f), whole = true); NumberField("Weight", weight, { weight = it }, Modifier.weight(1f), if (m.metric) "kg" else "lb")
        }
        if (last != null) Muted("Last time: ${last.reps} reps" + if (last.weight > 0) " with ${(last.weight / scale).show()} ${if (m.metric) "kg" else "lb"}" else "") else Muted("Leave the weight empty if you don't use one.")
        Button({ t.doneSet(reps.toInt(), (weight.toDoubleOrNull() ?: 0.0) * scale) }, Modifier.fillMaxWidth(), enabled = (reps.toIntOrNull() ?: 0) in 1..500) { Text("Set done") }
    }
}

// ---- Watches and scales ----

private const val HEALTH_APP = "com.google.android.apps.healthdata"

@Composable
internal fun Devices(m: AppModel) {
    val context = LocalContext.current
    val status = remember(m.healthOn, m.healthRead) { runCatching { m.health.status }.getOrDefault(HealthLink.Status.NONE) }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { m.healthAnswered(it) }
    fun open(i: Intent) { runCatching { context.startActivity(i) }.onFailure { m.message = "That couldn't be opened on this phone." } }
    Heading("Watch and scale")
    when {
        status == HealthLink.Status.NONE -> Muted("This phone doesn't have Health Connect, which is how watches and scales share their numbers.")
        status == HealthLink.Status.NEEDS_APP -> { Muted("Watches and scales share their numbers through Google's Health Connect app. Install or update it first."); Button({ open(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$HEALTH_APP"))) }) { Text("Get Health Connect") } }
        !m.healthOn -> {
            Muted("Bring in workouts and steps from your watch and weigh-ins from a smart scale. It works with any watch or scale whose own app shares with Health Connect. Look for that in its settings and turn it on first.")
            Button({ runCatching { ask.launch(HealthConnect.PERMISSIONS) }.onFailure { m.message = "Health Connect couldn't be opened." } }) { Text("Connect") }
        }
        else -> {
            Text(m.healthRead?.let { "Connected. Last read at ${clock(it)}." } ?: "Connected")
            Muted("Read each time you open the app. If you also timed a workout here, it's counted once, with the watch's numbers. If one you typed in shows up twice, delete either. A weight you type in goes before the scale's.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ m.syncHealth(told = true) }) { Text("Read now") }; TextButton({ runCatching { ask.launch(HealthConnect.PERMISSIONS) } }) { Text("Choose what's shared") } }
            Row { TextButton({ open(HealthConnectClient.getHealthConnectManageDataIntent(context)) }) { Text("Health Connect") }; TextButton(m::stopHealth) { Text("Disconnect") } }
        }
    }
    TextButton({ m.showHealthUse = true }, contentPadding = PaddingValues(0.dp)) { Text("How this is used") }
}

@Composable
internal fun HealthUse(m: AppModel) = AlertDialog({ m.showHealthUse = false }, title = { Text("Your health data") }, dismissButton = { PrivacyLink() }, confirmButton = { TextButton({ m.showHealthUse = false }) { Text("OK") } },
    text = { Text("MacroTrack reads workouts, active calories, steps and weight from Health Connect to fill in your exercise and weight log. It stays on this phone and in the phone's own backup, and isn't sent to your home server or anyone else. Looking for meals that fit does send your server the calories and macros you have left, which exercise and weight affect. MacroTrack never writes to Health Connect.") })
