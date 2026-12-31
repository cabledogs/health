package com.macrotrack.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.macrotrack.core.*
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
internal fun BackToToday(m: AppModel) = TextButton({ m.go(Tab.TODAY) }, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null); Text("Today") }

// ---- Meal planner ----

private val proteins = listOf("Chicken", "Ground beef", "Steak", "Pork", "Ground turkey", "Sausage", "Fish", "Shrimp", "Eggs", "Beans")
private val meatless = listOf("Eggs", "Beans", "Lentils", "Chickpeas", "Tofu", "Cheese")
private val cuisines = listOf("American", "Southern", "Mexican", "Italian", "Asian", "Mediterranean", "BBQ")

@Composable
internal fun ColumnScope.IdeasPage(m: AppModel) {
    Heading("What protein do you have?")
    OutlinedTextField(m.planProtein, { m.planProtein = it }, Modifier.fillMaxWidth(), label = { Text("Protein") }, placeholder = { Text("Chicken thighs") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
    val diet = m.profile?.diet ?: Diet.BALANCED
    val offered = when (diet) { Diet.VEGETARIAN -> meatless; Diet.VEGAN -> meatless - setOf("Eggs", "Cheese"); Diet.KETO, Diet.PALEO -> proteins - "Beans"; else -> proteins }
    Choices(offered, offered.firstOrNull { it.equals(m.planProtein.trim(), true) }, { it }) { m.planProtein = it }
    Heading("What kind of food?")
    Choices(listOf("") + cuisines, m.planCuisine, { it.ifEmpty { "Anything" } }) { m.planCuisine = it }
    Heading("What else do you have?")
    val speak = rememberSpeech("What ingredients do you have?", { m.message = it }) { m.planHave = listOf(m.planHave.trim().trimEnd(','), it).filter { s -> s.isNotBlank() }.joinToString(", ") }
    OutlinedTextField(m.planHave, { m.planHave = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 6, label = { Text("Ingredients") }, placeholder = { Text("Rice, black beans, cheddar cheese, onions, no mushrooms") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), trailingIcon = { IconButton(speak) { Icon(Icons.Default.Mic, "Say your ingredients") } })
    val meal = m.planMeal ?: m.mealNow
    Heading("Which meal?")
    Choices(Meal.entries, meal, { it.label }) { m.planMeal = it }
    val budget = m.planBudget(meal)
    if (budget != null) Muted("Aiming for about ${budget.kcal.roundToInt()} calories, ${budget.protein.roundToInt()} g protein, ${budget.carbs.roundToInt()} g carbs and ${budget.fat.roundToInt()} g fat" + if (diet == Diet.BALANCED) "." else ", for your ${diet.label} diet.")
    var shown by remember(m.pantryItems, m.pantryBusy) { mutableIntStateOf(6) }
    Button(m::findPantry, Modifier.fillMaxWidth(), enabled = m.planProtein.isNotBlank() && !m.pantryBusy) { Text(if (m.pantryBusy) "Searching recipe sites" else "Find recipes") }
    if (m.pantryBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    m.pantryWeb.take(shown).forEach { i -> val used = Pantry.uses(i.page!!, m.pantryItems); RecipeCard(m, i, null, if (used.isEmpty()) null else "Uses your ${used.joinToString()}") }
    if (m.pantryWeb.size > shown) OutlinedButton({ shown += 6 }, Modifier.fillMaxWidth()) { Text("More recipes") }
    m.pantryNote?.let { Muted(it) }
    if (m.canPlan && m.ideas.isEmpty()) OutlinedButton({ m.findIdeas() }, Modifier.fillMaxWidth(), enabled = m.planProtein.isNotBlank()) { Text("Have the AI make up a meal") }
    if (m.ideas.isNotEmpty()) Heading("Made up by the AI")
    m.ideas.forEach { IdeaCard(m, it, budget) }
    if (m.ideas.isNotEmpty()) {
        OutlinedButton({ m.findIdeas(more = true) }, Modifier.fillMaxWidth(), enabled = m.planProtein.isNotBlank()) { Text("More made-up meals") }
        Muted("Amounts are for one serving. Nutrition is estimated from USDA's numbers for each ingredient. Check the ingredients yourself if you have an allergy.")
    }
    val kept = m.keptIdeas.filter { k -> m.ideas.none { it.name == k.name } }
    if (kept.isNotEmpty()) { Heading("Saved meals"); kept.forEach { if (it.page != null) RecipeCard(m, it, null) else IdeaCard(m, it, budget) } }
}

@Composable
private fun IdeaCard(m: AppModel, i: PlanIdea, budget: Macros?) = key(i.name) {
    var open by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val kept = m.keptIdeas.any { it.name == i.name }
    if (adding) AddToPlan(m, i, null) { adding = false }
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Thumb(i)
            Column(Modifier.weight(1f)) {
                Text(i.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val t = i.total
                Text("${t.kcal.roundToInt()} cal, ${t.protein.roundToInt()} g protein, ${t.carbs.roundToInt()} g carbs, ${t.fat.roundToInt()} g fat")
                if (budget != null) MealPlan.over(i, budget).let { o -> Muted(if (o.isEmpty()) "Fits your target for this meal" else "Over your target for this meal: ${o.joinToString(" and ")}") }
            }
            IconButton({ m.keepIdea(i) }) { Icon(if (kept) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (kept) "Remove ${i.name} from saved" else "Save ${i.name}", tint = MaterialTheme.colorScheme.primary) }
        }
        Muted(if (i.buy.isEmpty()) "You have everything" else "Also needs: ${i.buy.joinToString()}")
        if (i.uncounted.isNotEmpty()) Muted("Not counted: ${i.uncounted.joinToString()}")
        if (open) {
            Column { i.foods.forEach { f -> Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("${f.name}, ${f.quantity.show2()} × ${f.serving}", Modifier.weight(1f)); Muted("${f.total.kcal.roundToInt()} cal", Modifier.padding(start = 12.dp)) } } }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { i.steps.forEachIndexed { n, s -> Text("${n + 1}. $s") } }
            MealPlan.safeTemperature(i)?.let { Muted(it) }
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ open = !open }) { Text(if (open) "Hide recipe" else "Show recipe") }
            TextButton({ m.cookIdea(i) }) { Text("Log it") }
            TextButton({ adding = true }) { Text("Add to plan") }
            SendButton(m, i)
        }
    }
}

// ---- Fasting ----

private class FastPlan(val hours: Int, val about: String)
private val fastPlans = listOf(FastPlan(12, "A gentle start, mostly overnight"), FastPlan(14, "A later breakfast"), FastPlan(16, "The most common one: skip breakfast, or eat dinner early"), FastPlan(18, "Two meals close together"), FastPlan(20, "One big meal and a snack"))

internal fun span(hours: Double) = (hours * 60).toLong().let { "${it / 60} h ${it % 60} min" }
private fun at(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
internal fun clock(ms: Long): String = at(ms).format(DateTimeFormatter.ofPattern("h:mm a"))
private fun dayAndClock(ms: Long): String = at(ms).format(DateTimeFormatter.ofPattern("EEE h:mm a"))

/** The time, kept current while [ticking]. */
@Composable
internal fun rememberNow(m: AppModel, ticking: Boolean): Long {
    var now by remember { mutableLongStateOf(m.now()) }
    LaunchedEffect(ticking, m.fasts) { now = m.now(); while (ticking) { delay(20_000); now = m.now() } }
    return now
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FastingScreen(m: AppModel) = Page("Fasting") {
    val f = m.fast
    val now = rememberNow(m, true)
    var moving by remember { mutableStateOf<Pair<FastEntry, Boolean>?>(null) }
    BackToToday(m)
    val last = m.fasts.firstOrNull { it.end != null }
    Panel {
        if (f != null) {
            val done = f.hours(now); val over = done >= f.goalHours
            val ink = MaterialTheme.colorScheme.primary; val track = MaterialTheme.colorScheme.surfaceVariant
            Box(Modifier.size(220.dp).align(Alignment.CenterHorizontally), Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                    val line = Stroke(14.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(track, 0f, 360f, false, style = line)
                    val part = (done / f.goalHours).coerceIn(0.0, 1.0).toFloat()
                    if (part > 0.005f) drawArc(ink, -90f, 360 * part, false, style = line)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(span(done), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Muted(if (over) "Goal reached" else "${span(f.goalHours - done)} to go")
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Started ${dayAndClock(f.start)}"); TextButton({ moving = f to false }) { Text("Change") } }
            Text(if (over) "Reached ${f.goalHours} hours at ${dayAndClock(f.goalAt)}" else "You can eat at ${dayAndClock(f.goalAt)}")
            Button(m::endFast, Modifier.fillMaxWidth()) { Text("End fast") }
        } else {
            val closes = last?.let { it.end!! + (24 - it.goalHours) * 3_600_000L }
            Text(if (closes != null && now < closes) "Eating until ${clock(closes)}" else "Not fasting", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Muted("Start when you finish your last meal. You can change the time afterward if you forget.")
            Button({ m.startFast() }, Modifier.fillMaxWidth()) { Text("Start fasting") }
            m.fastFromMeal?.let { t -> OutlinedButton({ m.startFast(t) }, Modifier.fillMaxWidth()) { Text("Start from my last meal, ${dayAndClock(t)}") } }
        }
    }
    Heading("Plan")
    val chosen = f?.goalHours ?: m.fastHours
    Choices(fastPlans.map { it.hours }, chosen, { "$it:${24 - it}" }) { m.changeFastHours(it) }
    Muted("Fast $chosen hours, eat within ${24 - chosen}. ${fastPlans.firstOrNull { it.hours == chosen }?.about.orEmpty()}.")
    val ended = m.fasts.filter { it.end != null }
    if (ended.isNotEmpty()) {
        Heading("Past fasts")
        val week = ended.filter { now - it.end!! < 7 * 86_400_000L }
        if (week.isNotEmpty()) Muted("Last 7 days: ${week.count { it.hours(now) >= it.goalHours }} of ${week.size} reached the goal, ${span(week.sumOf { it.hours(now) } / week.size)} on average.")
        ended.take(14).forEach { e ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("${span(e.hours(now))}${if (e.hours(now) >= e.goalHours) ", goal reached" else " of ${e.goalHours} h"}", fontWeight = FontWeight.Medium); Muted("${dayAndClock(e.start)} to ${dayAndClock(e.end!!)}") }
                IconButton({ moving = e to true }) { Icon(Icons.Default.Edit, "Change when this fast ended") }
                IconButton({ m.deleteFast(e) }) { Icon(Icons.Default.DeleteOutline, "Delete fast from ${dayAndClock(e.start)}") }
            }
        }
    }
    Muted("Water, black coffee and plain tea are fine while fasting. Fasting doesn't change your calorie goal. Talk to a doctor first if you take diabetes or blood pressure medicine, are pregnant or breastfeeding, are under 18, or have had an eating disorder.")
    moving?.let { (e, end) ->
        val t = at(if (end) e.end!! else e.start)
        val picked = rememberTimePickerState(t.hour, t.minute, is24Hour = false)
        AlertDialog({ moving = null }, title = { Text(if (end) "When did it end?" else "When did it start?") }, text = { TimeInput(picked) },
            confirmButton = { TextButton({ m.moveFast(e, LocalTime.of(picked.hour, picked.minute), end); moving = null }) { Text("Save") } }, dismissButton = { TextButton({ moving = null }) { Text("Cancel") } })
    }
}
