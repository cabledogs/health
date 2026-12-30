package com.macrotrack.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.macrotrack.core.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun AddButton(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier, contentPadding = PaddingValues(4.dp, 14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null); Text(label, maxLines = 1) }
    }

@Composable
internal fun FoodRow(name: String, detail: String, t: Macros, modifier: Modifier = Modifier, macros: Boolean = true, action: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Muted(detail)
            if (macros) Muted("${t.carbs.roundToInt()} g carbs, ${t.fat.roundToInt()} g fat, ${t.protein.roundToInt()} g protein")
        }
        Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
            Text("${t.kcal.roundToInt()}", style = MaterialTheme.typography.titleMedium); Muted("cal")
        }
        action()
    }

// ---- Recipes ----

@Composable
fun RecipeScreen(m: AppModel) {
    var text by rememberSaveable { mutableStateOf("") }
    Page("Add a recipe") {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Link or recipe") }, minLines = 6, maxLines = 14)
        Muted("Paste a link, or the ingredients with how many it serves. You can also tap Share in your browser and choose MacroTrack.")
        Button({ m.addRecipe(text) }, Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { Text("Get nutrition") }
        TextButton({ m.overlay = null }) { Text("Back") }
    }
}

// ---- Search by name ----

@Composable
fun SearchScreen(m: AppModel) {
    val s = m.search
    val text = m.searchText
    Page("Search foods") {
        OutlinedTextField(text, m::typeSearch, Modifier.fillMaxWidth(), label = { Text("Food or brand") }, placeholder = { Text("Olé Xtreme Wellness") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { m.searchFor(text) }),
            trailingIcon = { IconButton({ m.searchFor(text) }, enabled = text.isNotBlank()) { Icon(Icons.Default.Search, "Search") } })
        if (s == null || s.text.isEmpty()) {
            Muted("Everyday foods show as you type. Tap search for packaged products.")
            Results("Logged before", s?.past.orEmpty(), m)
        } else {
            if (s.asked && !s.loading && s.past.isEmpty() && s.common.isEmpty() && s.products.isEmpty() && s.problem == null) Text("Nothing found for \"${s.text}\". Try fewer words, or scan the barcode.")
            s.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Results("Logged before", s.past, m)
            // Products go below while loading, so nothing moves under a finger when they arrive.
            Results("Everyday foods", s.common, m)
            if (s.loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Muted("Looking for products") }
            Results("Products", s.products, m)
            if (!s.asked) OutlinedButton({ m.searchFor(text) }, Modifier.fillMaxWidth()) { Text("Search packaged products") }
            if (m.hasServer && s.asked && !s.loading && !s.webSearched) OutlinedButton(m::searchWeb, Modifier.fillMaxWidth()) { Text("Not here? Search the web") }
        }
        TextButton({ m.overlay = null }) { Text("Back") }
    }
}

@Composable
private fun Results(title: String, foods: List<Food>, m: AppModel) {
    if (foods.isEmpty()) return
    Heading(title)
    foods.forEachIndexed { i, f ->
        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FoodRow(f.name, f.serving, f.total, Modifier.clickable(onClickLabel = "Choose") { m.open(f) })
    }
}

// ---- Confirm and edit ----

@Composable
fun QuickReviewScreen(m: AppModel) = Page("Quick add button") {
    OutlinedTextField(m.quickName, { m.quickName = it }, Modifier.fillMaxWidth(), label = { Text("Button name") }, singleLine = true)
    Muted("One tap will add everything below.")
    m.drafts.forEachIndexed { i, f -> key(i, m.drafts.size) { DraftEditor(f, m.drafts.size > 1, { m.drafts[i] = it }) { m.drafts.removeAt(i) } } }
    Text("Total: ${m.drafts.fold(Macros()) { a, f -> a + f.total }.kcal.roundToInt()} cal", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ m.overlay = null }, Modifier.weight(1f)) { Text("Cancel") }
        Button(m::saveQuick, Modifier.weight(1f), enabled = m.drafts.isNotEmpty() && m.drafts.all { it.quantity > 0 }) { Text("Save button") }
    }
}

@Composable
fun ReviewScreen(m: AppModel) {
    val editing = (m.overlay as? Overlay.Review)?.editing != null
    Page(if (editing) "Edit food" else "Check and add") {
        m.drafts.forEachIndexed { i, f -> key(i, m.drafts.size) { DraftEditor(f, m.drafts.size > 1, { m.drafts[i] = it }) { m.drafts.removeAt(i) } } }
        MealPicker(m, if (editing) m.meal else m.mealNow)
        EatenAt(m, m.state.foods.firstOrNull { it.id == (m.overlay as? Overlay.Review)?.editing }?.at, editing)
        val total = m.drafts.fold(Macros()) { a, f -> a + f.total }
        Text("Total: ${total.kcal.roundToInt()} cal, ${total.carbs.roundToInt()} g carbs, ${total.fat.roundToInt()} g fat, ${total.protein.roundToInt()} g protein",
            style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ m.overlay = null }, Modifier.weight(1f)) { Text("Cancel") }
            Button(m::saveDrafts, Modifier.weight(1f), enabled = m.drafts.isNotEmpty() && m.drafts.all { it.quantity > 0 }) { Text(if (editing) "Save" else "Add to diary") }
        }
        m.state.foods.firstOrNull { it.id == (m.overlay as? Overlay.Review)?.editing }?.let { e ->
            HorizontalDivider()
            val quick = m.isQuick(e.name)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                TextButton({ m.toggleQuick(e) }) { Icon(if (quick) Icons.Default.Star else Icons.Default.StarBorder, null); Spacer(Modifier.width(8.dp)); Text(if (quick) "Remove from Quick add" else "Add to Quick add") }
                TextButton({ m.deleteFood(e.id) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Icon(Icons.Default.DeleteOutline, null); Spacer(Modifier.width(8.dp)); Text("Delete") }
            }
        }
    }
}

/** When the food was eaten. [saved] is what the entry being changed says. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EatenAt(m: AppModel, saved: Long?, editing: Boolean) {
    var asking by remember { mutableStateOf(false) }
    val zone = java.time.ZoneId.systemDefault()
    val old = saved?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalTime() }
    val time = m.eatenAt ?: old
    val words = time?.format(DateTimeFormatter.ofPattern("h:mm a")) ?: if (editing || m.day != LocalDate.now()) "no time set" else "now"
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Eaten: $words"); TextButton({ asking = true }) { Text("Change time") } }
    if (asking) {
        val start = time ?: java.time.LocalTime.now()
        val picked = rememberTimePickerState(start.hour, start.minute, is24Hour = false)
        AlertDialog({ asking = false }, title = { Text("When did you eat it?") }, text = { TimeInput(picked) },
            confirmButton = { TextButton({ m.eatenAt = java.time.LocalTime.of(picked.hour, picked.minute); asking = false }) { Text("Set") } }, dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
    }
}

@Composable
private fun DraftEditor(f: Food, removable: Boolean, onChange: (Food) -> Unit, onRemove: () -> Unit) {
    // The text is kept separately so a half-typed "1." isn't rewritten under the user's fingers.
    var qty by remember { mutableStateOf(f.quantity.show2()) }
    var kcal by remember { mutableStateOf(f.perServing.kcal.show()) }
    var carbs by remember { mutableStateOf(f.perServing.carbs.show()) }
    var fat by remember { mutableStateOf(f.perServing.fat.show()) }
    var protein by remember { mutableStateOf(f.perServing.protein.show()) }
    fun num(s: String) = s.toDoubleOrNull() ?: 0.0
    val half = Modifier.fillMaxWidth()

    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(f.name, { onChange(f.copy(name = it)) }, half, label = { Text("Food") }, trailingIcon = if (removable) {
                { IconButton(onRemove) { Icon(Icons.Default.Close, "Remove ${f.name}") } }
            } else null)
            f.note?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NumberField("Servings", qty, { qty = it; onChange(f.copy(quantity = num(it))) }, Modifier.weight(1f))
                Text("× ${f.serving}", Modifier.weight(1.4f))
            }
            Muted("Per serving, from: ${f.source}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Calories", kcal, { kcal = it; onChange(f.copy(perServing = f.perServing.copy(kcal = num(it)))) }, Modifier.weight(1f))
                NumberField("Carbs", carbs, { carbs = it; onChange(f.copy(perServing = f.perServing.copy(carbs = num(it)))) }, Modifier.weight(1f), "g")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Fat", fat, { fat = it; onChange(f.copy(perServing = f.perServing.copy(fat = num(it)))) }, Modifier.weight(1f), "g")
                NumberField("Protein", protein, { protein = it; onChange(f.copy(perServing = f.perServing.copy(protein = num(it)))) }, Modifier.weight(1f), "g")
            }
        }
    }
}

internal fun Double.show2() = if (this == Math.rint(this)) toLong().toString() else String.format(java.util.Locale.US, "%.2f", this).trimEnd('0')

// ---- Eat out ----

@Composable
fun EatOutScreen(m: AppModel) {
    var name by rememberSaveable { mutableStateOf(m.restaurant?.name.orEmpty()) }
    var dish by rememberSaveable { mutableStateOf(m.restaurant?.dish.orEmpty()) }
    var lookUp by rememberSaveable { mutableStateOf(m.restaurant?.dish != null) }
    var share by rememberSaveable { mutableStateOf(1.0) }
    val go = { if (name.isNotBlank()) { if (lookUp) m.findDishes(name, dish) else m.findMeals(name, share) } }
    Page("Eat out") {
        Muted(if (m.hasServer) "Your server looks up over 300 chains and the restaurants it follows." else "Knows over 50 US chains. Your home server knows over 300.")
        Choices(listOf(false, true), lookUp, { if (it) "Look up a dish" else "Meals that fit" }) { lookUp = it }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Restaurant") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = if (lookUp) ImeAction.Next else ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
        if (lookUp) {
            OutlinedTextField(dish, { dish = it }, Modifier.fillMaxWidth(), label = { Text("Dish (leave empty for the whole menu)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
        } else {
            Text("How much of today's calories can this meal use?")
            Choices(listOf(1.0, 0.5, 1.0 / 3), share, { when (it) { 1.0 -> "All that's left"; 0.5 -> "Half"; else -> "A third" } }) { share = it }
            m.remaining?.let { r ->
                val b = r * share
                Muted("Budget: ${b.kcal.coerceAtLeast(0.0).toInt()} cal, ${b.carbs.coerceAtLeast(0.0).toInt()} g carbs, ${b.fat.coerceAtLeast(0.0).toInt()} g fat")
            }
        }
        Button({ go() }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text(if (lookUp) "Look it up" else "Find meals that fit") }

        OrderSwaps(m, name)
        val web = LocalUriHandler.current
        val guide = OrderGuides.find(name)
        if (guide != null) {
            OutlinedButton({ web.openUri(guide) }, Modifier.fillMaxWidth()) { Text("More ideas for ${name.trim()}") }
            Muted("A guide to more swaps, on ${OrderGuides.SITE}'s website")
        } else if (name.isBlank()) TextButton({ web.openUri(OrderGuides.COMPARE) }) { Text("Compare fast food by protein and calories") }

        m.restaurant?.let { r ->
            Heading(r.name)
            when {
                r.unknown -> Text("That restaurant isn't on file. What kind of food do they serve?")
                r.results.isEmpty() && r.fromWeb -> Text("No menu found. Check the spelling or add the city.")
                r.results.isEmpty() && r.dish.isNullOrEmpty() -> {}
                r.results.isEmpty() -> Text("Nothing called \"${r.dish}\" was found there. Try one word, or leave the dish empty for the whole menu.")
                r.dish == null && r.results.none { it.fits } -> Text("Nothing here fits that budget. These are the closest.")
            }
            if (r.unknown) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                for (kind in listOf("Mexican", "Chinese", "Italian", "American")) AssistChip({ "${r.name} $kind".let { if (r.dish != null) m.findDishes(it, "") else m.findMeals(it, share) } }, { Text(kind) })
            }
            r.menu?.let { MenuNews(m, it, r.results.isEmpty()) }
            val links = LocalUriHandler.current
            if (r.results.any { it.food.source == "HealthyFastFood" }) TextButton({ links.openUri("https://healthyfastfood.org") }) { Text("Nutrition data: HealthyFastFood") }
            if (r.results.size > MOST_DISHES) Muted("Showing $MOST_DISHES of ${r.results.size} dishes. Type a dish above to find others.")
            else if (r.dish == "" && r.results.any { it.food.source == "HealthyFastFood" }) Muted("This is only part of the menu. Type a dish above to search all of it.")
            if (r.combos.isNotEmpty()) {
                Heading("Combos that fit")
                r.combos.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    FoodRow(s.food.name, s.food.serving, s.food.total) { TextButton({ m.startCombo(ComboOrder(r.name, main = s.food.name.removeSuffix(" meal"), side = "Fries", sideSize = Size.SMALL)) }) { Text("Choose") } }
                }
                if (r.results.isNotEmpty()) Heading("Dishes")
            }
            val sides = sideHelp(r)
            r.results.take(MOST_DISHES).forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column {
                    FoodRow(s.food.name, s.food.serving, s.food.total)
                    s.food.note?.let { Muted(it) }
                    sides.byDish[s.food]?.let { SideSwaps(m, it) }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(when { !r.canJudge -> ""; s.fits && r.dish != null -> "Fits what's left today"; s.fits -> "Fits your budget"; else -> "Over on ${s.over.joinToString(" and ")}" }, style = MaterialTheme.typography.labelLarge,
                            color = if (s.fits) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        Row {
                            if (r.hasCombos && Combos.mains(listOf(s.food)).isNotEmpty()) TextButton({ m.startCombo(ComboOrder(r.name, main = s.food.name)) }) { Text("Make it a meal") }
                            TextButton({ m.open(s.food) }) { Text("Add") }
                        }
                    }
                }
            }
            LighterSides(m, sides)
            if (m.hasServer && !r.fromWeb && r.dish == null) {
                OutlinedButton({ m.findMeals(r.name, share, web = true) }, Modifier.fillMaxWidth()) { Text("Search the web with Gemini") }
                Muted("Works for any restaurant, but probably needs billing turned on for your Gemini key.")
            }
        }
        OutlinedButton({ m.startCombo(ComboOrder(name.trim().ifEmpty { null })) }, Modifier.fillMaxWidth()) { Text("Put together a combo") }
        HorizontalDivider()
        AddWebsite(m, name)
    }
}

private const val MOST_DISHES = 60

/** Says how fresh a website's menu is, and that a new check is under way. */
@Composable
private fun MenuNews(m: AppModel, i: MenuInfo, empty: Boolean) {
    val checked = if (i.checked == 0L) null else android.text.format.DateUtils.getRelativeTimeSpanString(i.checked, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()
    when {
        i.checking -> {
            Muted(if (empty) "Your server is reading this menu for the first time. Dishes show up here as it goes, and you can keep using the app." else "This is the saved menu" + (checked?.let { ", last checked $it" } ?: "") + ". Your server is looking for changes now.")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        i.problem != null -> {
            Muted((if (empty) "This menu couldn't be read: " else "This is the saved menu. The last check failed: ") + i.problem + ".")
            OutlinedButton({ m.site = SiteToOpen(i.place, i.site) }, Modifier.fillMaxWidth()) { Text("Open its website and read it here") }
            Muted("Your phone can open sites that refuse servers. That gets the newest menu.")
        }
        checked != null -> Muted("Menu saved from the restaurant's website, checked $checked.")
    }
}

@Composable
private fun AddWebsite(m: AppModel, name: String) {
    var site by rememberSaveable { mutableStateOf("") }
    Heading("Add a restaurant's website")
    if (!m.hasServer) { Muted("Your home server reads the website, so sign in to it under Goals first."); return }
    Muted("Your server finds the menu, saves it, and checks for changes when you look it up again. Where the restaurant doesn't publish nutrition, your server estimates it.")
    OutlinedTextField(site, { site = it }, Modifier.fillMaxWidth(), label = { Text("Website") }, placeholder = { Text("pinchersusa.com") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done))
    Muted(if (name.isBlank()) "It's saved under the website's own name, or the one you type in Restaurant above." else "It's saved as \"${name.trim()}\", from Restaurant above.")
    Button({ m.addWebsite(name, site) }, Modifier.fillMaxWidth(), enabled = site.isNotBlank()) { Text("Get its menu") }
}

// ---- Exercise ----

@Composable
fun ExerciseScreen(m: AppModel) {
    var type by rememberSaveable { mutableStateOf(Exercise.WALK) }
    var minutes by rememberSaveable { mutableStateOf("30") }
    var custom by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val kg = m.profile?.weightKg
    var speed by rememberSaveable { mutableStateOf("") }
    var incline by rememberSaveable { mutableStateOf("") }
    val perMile = if (m.metric) 1.609344 else 1.0
    fun choose(e: Exercise, mph: Double? = null, slope: Double? = null) { type = e; custom = null; speed = ((mph ?: e.usualMph) * perMile).show(); incline = (slope ?: e.usualIncline).show() }
    val mph = (speed.toDoubleOrNull() ?: 0.0) / perMile; val slope = incline.toDoubleOrNull() ?: 0.0
    val estimate = kg?.let { val min = minutes.toDoubleOrNull() ?: 0.0; if (type.hilly) type.burned(min, it, mph, slope) else type.burned(min, it) } ?: 0.0
    val speak = rememberSpeech("What exercise did you do?", { m.message = it }) { said ->
        val p = ExerciseParser.parse(said)
        if (p == null) m.message = "I didn't catch an exercise in \"$said\". Pick one below."
        else { choose(p.exercise, p.mph, p.incline); minutes = p.minutes?.show().orEmpty(); if (p.minutes == null) m.message = "How many minutes of ${p.exercise.label.lowercase()}?" }
    }

    Page("Exercise") {
        TextButton({ m.go(Tab.TODAY) }, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null); Text("Today") }
        GoalBar("Burned " + if (m.day == LocalDate.now()) "today" else m.day.format(DateTimeFormatter.ofPattern("MMM d")),
            m.state.burned, m.burnGoal.toDouble(), "cal", MaterialTheme.colorScheme.primary, overIsBad = false)
        GoalBar("Active this week", m.state.weekMinutes, m.minutesGoal.toDouble(), "min", NutrientColors.protein, overIsBad = false)

        m.steps?.let { if (m.day == LocalDate.now()) Muted("${"%,d".format(it)} steps today, from your watch or phone") }
        val today = m.training.today(m.day.dayOfWeek.value)
        FilledTonalButton({ m.go(Tab.ROUTINES) }, Modifier.fillMaxWidth()) { Icon(Icons.Default.FitnessCenter, null); Spacer(Modifier.width(8.dp)); Text(m.training.active?.let { "Go on with ${it.routine.name}" } ?: today.firstOrNull()?.let { "Workouts. Today: ${it.name}" } ?: "Workout routines") }

        Heading("Log exercise")
        FilledTonalButton(speak, Modifier.fillMaxWidth()) { Icon(Icons.Default.Mic, null); Spacer(Modifier.width(8.dp)); Text("Say it, like \"ran for 30 minutes\"") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1.5f).padding(top = 8.dp)) {
                OutlinedButton({ menu = true }, Modifier.fillMaxWidth().height(56.dp), shape = MaterialTheme.shapes.extraSmall) {
                    Text(type.label, Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown, "Choose exercise")
                }
                DropdownMenu(menu, { menu = false }) {
                    Exercise.entries.forEach { e -> DropdownMenuItem({ Text(e.label) }, { choose(e); menu = false }) }
                }
            }
            NumberField("Minutes", minutes, { minutes = it; custom = null }, Modifier.weight(1f))
        }
        if (type.hilly) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Speed", speed, { speed = it; custom = null }, Modifier.weight(1f), if (m.metric) "km/h" else "mph")
                NumberField("Incline", incline, { incline = it; custom = null }, Modifier.weight(1f), "%")
            }
            Muted("Holding the treadmill's rails burns less than this shows.")
        }
        NumberField("Calories burned", custom ?: if (kg == null) "" else "${estimate.roundToInt()}", { custom = it }, Modifier.fillMaxWidth())
        Muted(if (kg == null) "Add your weight under Goals to get an estimate, or enter calories from your watch or machine."
            else "Estimated from your weight, on top of what your body burns at rest. Change it if your watch gives a better number.")
        val kcal = custom?.toDoubleOrNull() ?: estimate
        val mins = minutes.toDoubleOrNull() ?: 0.0
        Button({ m.addExercise(if (type.hilly) "${type.label}, ${slope.show()}% at ${speed.ifBlank { "0" }} ${if (m.metric) "km/h" else "mph"}" else type.label, mins, kcal); custom = null }, Modifier.fillMaxWidth(), enabled = mins > 0 && mins <= 1440 && kcal > 0 && (!type.hilly || custom != null || mph in 0.5..15.0 && slope in 0.0..40.0)) { Text("Log exercise") }

        if (m.state.exercises.isNotEmpty()) Heading("Logged")
        m.state.exercises.forEach { e ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(e.name, fontWeight = FontWeight.Medium); Muted((e.at?.let { clock(it) + ", " } ?: "") + "${e.minutes.roundToInt()} min" + if (e.source != null) ", from your watch" else "") }
                Text("${e.kcal.roundToInt()} cal"); IconButton({ m.deleteExercise(e) }) { Icon(Icons.Default.DeleteOutline, "Delete ${e.name}") }
            }
        }

        Heading("Activity goals")
        var burn by remember { mutableStateOf("${m.burnGoal}") }
        var week by remember { mutableStateOf("${m.minutesGoal}") }
        fun save() = m.setActivityGoals(burn.toIntOrNull() ?: m.burnGoal, week.toIntOrNull() ?: m.minutesGoal)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Daily burn", burn, { burn = it; save() }, Modifier.weight(1f), "cal", whole = true)
            NumberField("Weekly active", week, { week = it; save() }, Modifier.weight(1f), "min", whole = true)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Add burned calories to my food goal", fontWeight = FontWeight.Medium)
                Muted("Best left off if the activity level under Goals already counts your workouts.")
            }
            Switch(m.eatBack, m::changeEatBack)
        }
        Devices(m)
    }
}

// ---- Goals ----

internal const val LB = 0.45359237

@Composable
fun GoalsScreen(m: AppModel) = Page("Goals") {
    val old = m.profile
    fun w(kg: Double?) = kg?.let { (if (m.metric) it else it / LB).show() }.orEmpty()
    // Reload the fields when units change.
    key(m.metric, old?.weightKg) {
        var sex by remember { mutableStateOf(old?.sex) }
        var age by remember { mutableStateOf(old?.age?.toString().orEmpty()) }
        val inches = old?.let { it.heightCm / 2.54 }
        val totalIn = inches?.roundToInt()
        var feet by remember { mutableStateOf(totalIn?.let { "${it / 12}" }.orEmpty()) }
        var inch by remember { mutableStateOf(totalIn?.let { "${it % 12}" }.orEmpty()) }
        var cm by remember { mutableStateOf(old?.heightCm?.roundToInt()?.toString().orEmpty()) }
        var weight by remember { mutableStateOf(w(old?.weightKg)) }
        var goal by remember { mutableStateOf(w(old?.goalWeightKg)) }
        var activity by remember { mutableStateOf(old?.activity ?: Activity.LIGHT) }
        var pace by remember { mutableStateOf(old?.paceKgPerWeek ?: (1 * LB)) }
        var diet by remember { mutableStateOf(Diet.BALANCED) }
        val unit = if (m.metric) "kg" else "lb"

        m.plan?.let { p -> PlanSummary(m, p, old!!) }

        DietPicker(m, old?.diet ?: diet) { diet = it; m.changeDiet(it) }
        AvoidPicker(m)

        if (old == null) { Muted("Used MacroTrack before? Bring your diary and goals with you."); RestoreButton(m) }
        Heading(if (old == null) "About you" else "Update your details")
        Choices(listOf(false, true), m.metric, { if (it) "cm and kg" else "ft and lb" }, m::changeMetric)
        Choices(Sex.entries, sex, { it.label }) { sex = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Age", age, { age = it }, Modifier.weight(1f), whole = true)
            if (m.metric) NumberField("Height", cm, { cm = it }, Modifier.weight(2f), "cm")
            else {
                NumberField("Feet", feet, { feet = it }, Modifier.weight(1f), whole = true)
                NumberField("Inches", inch, { inch = it }, Modifier.weight(1f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Weight now", weight, { weight = it }, Modifier.weight(1f), unit)
            NumberField("Goal weight", goal, { goal = it }, Modifier.weight(1f), unit)
        }
        Text("Activity on a normal day")
        Choices(Activity.entries, activity, { it.label }) { activity = it }
        val scale = if (m.metric) 1.0 else LB
        fun kg(s: String) = (s.toDoubleOrNull() ?: 0.0) * scale
        if (abs(kg(weight) - kg(goal)) > 0.5 && goal.isNotBlank()) {
            Text("How fast?")
            val rates = if (m.metric) listOf(0.25, 0.5, 0.75) else listOf(0.5 * LB, LB, 1.5 * LB)
            Choices(rates, rates.minBy { abs(it - pace) }, { "${if (m.metric) it.show2() else (it / LB).show()} $unit a week" }) { pace = it }
        }
        Button({
            val height = if (m.metric) cm.toDoubleOrNull() ?: 0.0 else ((feet.toIntOrNull() ?: 0) * 12 + (inch.toDoubleOrNull() ?: 0.0)) * 2.54
            m.saveProfile(Profile(sex ?: Sex.UNSPECIFIED, age.toIntOrNull() ?: 0, height, kg(weight), kg(goal), activity, pace, old?.diet ?: diet))
        }, Modifier.fillMaxWidth(), enabled = listOf(age, weight, goal).all { it.isNotBlank() } && (if (m.metric) cm else feet).isNotBlank()) {
            Text(if (old == null) "Build my goal" else "Update my goal")
        }
        Muted("These are estimates for healthy adults, not medical advice. If you're pregnant, breastfeeding or have a health condition, check with your doctor first.")
    }
    HorizontalDivider()
    Colors(m)
    HorizontalDivider()
    Devices(m)
    HorizontalDivider()
    HomeServer(m)
    HorizontalDivider()
    BackupSection(m)
    HorizontalDivider()
    PrivacyLink()
}

/** Google Play asks for the same policy here, in its listing and where Android shows how health data is used. */
@Composable
internal fun PrivacyLink() { val links = LocalUriHandler.current; TextButton({ runCatching { links.openUri(PRIVACY_POLICY) } }) { Text("Privacy policy") } }
internal const val PRIVACY_POLICY = "https://github.com/cabledogs/health/blob/main/PRIVACY.md"

/** Shows the diet in use, and the whole list when it's tapped. */
@Composable
private fun DietPicker(m: AppModel, chosen: Diet, onPick: (Diet) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Heading("Diet")
    Column {
        (if (open) Diet.entries else listOf(chosen)).forEach { d ->
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Choose" else "Show all diets") { if (open) onPick(d); open = !open }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (open) { RadioButton(d == chosen, null); Spacer(Modifier.width(12.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(d.label, fontWeight = FontWeight.Medium); Muted(d.about)
                    if (open) m.profile?.let { m.planFor(it.copy(diet = d)) }?.target?.let { Text("${it.carbs.roundToInt()} g carbs, ${it.fat.roundToInt()} g fat, ${it.protein.roundToInt()} g protein", style = MaterialTheme.typography.bodySmall) }
                }
                if (!open) Text("Change", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (open) Muted("The calories stay the same for every diet. What changes is where they come from, and what the meal planner suggests.")
}

@Composable
private fun PlanSummary(m: AppModel, p: Plan, who: Profile) {
    fun wt(kg: Double) = if (m.metric) "${kg.show()} kg" else "${(kg / LB).show()} lb"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${p.target.kcal.roundToInt()} calories a day", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text("${p.target.carbs.roundToInt()} g carbs, ${p.target.fat.roundToInt()} g fat, ${p.target.protein.roundToInt()} g protein", style = MaterialTheme.typography.titleMedium)
        Muted("You'd stay the same weight at about ${p.maintenanceKcal.roundToInt()} calories${if (m.usesMeasured) ", going by your own food and weight log" else ""}.")
        if (m.usesMeasured) TextButton(m::forgetMeasured, contentPadding = PaddingValues(0.dp)) { Text("Go back to the standard estimate") }
        p.weeksToGoal?.let { w ->
            Text("At ${wt(abs(p.kgPerWeek))} a week, you'd finish around ${LocalDate.now().plusWeeks(w.toLong()).format(DateTimeFormatter.ofPattern("MMMM yyyy"))}.")
        }
        val start = m.startWeight
        if (start != null && abs(start - who.goalWeightKg) > 0.5) {
            val done = ((start - who.weightKg) / (start - who.goalWeightKg)).coerceIn(0.0, 1.0)
            LinearProgressIndicator({ done.toFloat() }, Modifier.fillMaxWidth())
            Muted("Started at ${wt(start)}, now ${wt(who.weightKg)}, goal ${wt(who.goalWeightKg)}")
        }
        p.notes.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Colors(m: AppModel) {
    Heading("Colors")
    val dark = isDark(m.brightness)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Accent.entries.forEach { a ->
            FilterChip(m.accent == a, { m.changeAccent(a) }, { Text(a.label) },
                leadingIcon = { Box(Modifier.size(16.dp).background(if (dark) a.darkStrong else a.strong, CircleShape)) })
        }
    }
    Choices(Brightness.entries, m.brightness, { it.label }, m::changeBrightness)
}

@Composable
private fun HomeServer(m: AppModel) {
    Heading("Home server")
    if (m.hasServer) {
        Text("Signed in as ${m.serverUser} at ${m.serverAddress.removeSuffix(":443")}")
        Muted("Your server works out what you say and photograph. If it has its own AI, that goes first, and Google Gemini only gets what it can't do. Without one, everything goes to Gemini, using your key.")
        OutlinedButton(m::signOut) { Text("Sign out") }
        return
    }
    var address by remember { mutableStateOf(m.serverAddress.removeSuffix(":443").ifBlank { "health.hurm.cloud" }) }
    var user by remember { mutableStateOf(m.serverUser) }
    var password by remember { mutableStateOf("") }
    Muted("Your server works out nutrition from photos of food and labels, understands free-form descriptions and looks up restaurant menus. It uses its own AI if you've set one up, and Google Gemini for the rest. Without it, the app uses the data on your phone and Open Food Facts.")
    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Server address") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false))
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    Button({ m.signIn(address, user, password) }, enabled = address.isNotBlank() && user.isNotBlank() && password.isNotBlank()) { Text("Sign in") }
}
