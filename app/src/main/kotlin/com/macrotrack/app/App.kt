package com.macrotrack.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.roundToInt

@Composable
fun App(m: AppModel) {
    val snack = remember { SnackbarHostState() }
    // Clearing the message mustn't restart this, or it would take the message off the screen again.
    LaunchedEffect(m) { snapshotFlow { m.message }.filterNotNull().collectLatest { m.message = null; val long = it.length >= 50; snack.showSnackbar(it, withDismissAction = long, duration = if (long) SnackbarDuration.Long else SnackbarDuration.Short) } }

    when (val o = m.overlay) {
        is Overlay.Scan -> {
            BackHandler { m.overlay = Overlay.Add }
            ScanScreen(o.mode, m::onBarcode, if (o.mode == ScanMode.ATTACH) m::attach else m::onPhoto, m::onLabel, { m.overlay = Overlay.Add })
            return
        }
        else -> Unit
    }
    BackHandler(m.overlay != null || m.tab != Tab.TODAY) { if (m.overlay is Overlay.Combo) m.dropCombo() else if (m.overlay != null) m.overlay = null else if (m.tab == Tab.ROUTINES && m.training.editing != null && m.training.active == null) m.training.editing = null else m.go(Tab.TODAY) }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (m.overlay == null) Column {
                if (m.tab == Tab.QUICK && m.picked.isNotEmpty()) FinishBar(m)
                NavigationBar {
                    Tab.entries.filter { it.inBar }.forEach { t ->
                        if (t == Tab.EAT_OUT) Box(Modifier.weight(1f).align(Alignment.CenterVertically), Alignment.Center) {
                            FloatingActionButton({ m.openAdd() }, shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                                elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp)) { Icon(Icons.Default.Add, "Add food") }
                        }
                        NavigationBarItem(m.tab == t || t == Tab.TODAY && !m.tab.inBar, { m.go(t) }, label = { Text(t.label, maxLines = 1) }, icon = {
                            Icon(when (t) { Tab.TODAY -> Icons.Default.Today; Tab.QUICK -> Icons.Default.Star; Tab.EAT_OUT -> Icons.Default.Restaurant; else -> Icons.Default.Flag }, null)
                        })
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
            when {
                m.overlay is Overlay.Review -> ReviewScreen(m)
                m.overlay is Overlay.QuickReview -> QuickReviewScreen(m)
                m.overlay is Overlay.Scanned -> ScannedScreen(m, m.overlay as Overlay.Scanned)
                m.overlay is Overlay.Search -> SearchScreen(m)
                m.overlay is Overlay.RecipeInput -> RecipeScreen(m)
                m.overlay is Overlay.Add -> AddScreen(m)
                m.overlay is Overlay.Combo -> ComboScreen(m)
                m.tab == Tab.TODAY -> TodayScreen(m)
                m.tab == Tab.QUICK -> QuickScreen(m)
                m.tab == Tab.WEIGHT -> WeightScreen(m)
                m.tab == Tab.ROUTINES -> RoutinesScreen(m)
                m.tab == Tab.PLAN -> PlanScreen(m)
                m.tab == Tab.FASTING -> FastingScreen(m)
                m.tab == Tab.EAT_OUT -> EatOutScreen(m)
                m.tab == Tab.FRIENDS -> FriendsScreen(m)
                m.tab == Tab.EXERCISE -> ExerciseScreen(m)
                else -> GoalsScreen(m)
            }
        }
    }
    if (m.showHealthUse) HealthUse(m)
    RestoreQuestion(m)
    m.recipeSite?.let { RecipeBrowser(m, it) }
    m.site?.let { SiteScreen(m, it) }
    SendToFriend(m)
    m.busy?.let { label ->
        AlertDialog({}, confirmButton = { TextButton(m::cancel) { Text("Cancel") } }, text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp)); Text(label)
            }
        })
    }
}

// ---- Shared pieces ----

@Composable
fun Page(title: String?, gap: Int = 16, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(gap.dp),
) {
    if (title != null) Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    content()
}

@Composable
fun Heading(text: String) = Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Going over is shown in words as well as color. */
@Composable
fun GoalBar(label: String, value: Double, goal: Double, unit: String, color: Color, overIsBad: Boolean = true) {
    val left = goal - value
    val status = when { left >= 0 -> "${left.roundToInt()} $unit left"; overIsBad -> "${(-left).roundToInt()} $unit over"; else -> "Goal met" }
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label: ${value.roundToInt()} of ${goal.roundToInt()} $unit, $status" },
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text("${value.roundToInt()} / ${goal.roundToInt()} $unit", style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            val f = if (goal > 0) (value / goal).coerceIn(0.0, 1.0).toFloat() else 0f
            Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(color))
        }
        Text(status, style = MaterialTheme.typography.bodySmall,
            color = if (left < -0.5 && overIsBad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, suffix: String? = null, whole: Boolean = false) = OutlinedTextField(
    value, { s -> val t = s.replace(',', '.'); if (t.count { it == '.' } <= (if (whole) 0 else 1) && t.all { it.isDigit() || it == '.' } && t.length <= 7) onChange(t) },
    modifier, label = { Text(label, maxLines = 1) }, suffix = suffix?.let { { Text(it) } }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal))

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(it == selected, { onPick(it) }, { Text(label(it)) }) }
    }

/** Uses the phone's own speech recognizer, which needs no microphone permission here. */
@Composable
fun rememberSpeech(prompt: String, onError: (String) -> Unit, onText: (String) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK)
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
    }
    return {
        try {
            launcher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt))
        } catch (e: ActivityNotFoundException) { onError("This phone has no speech recognition. Type it instead.") }
    }
}

fun Double.show(): String = if (this == Math.rint(this)) toLong().toString() else String.format(java.util.Locale.US, "%.1f", this)
