package com.macrotrack.app

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.macrotrack.core.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

private fun dayLabel(d: LocalDate) = when (d) { LocalDate.now() -> "Today"; LocalDate.now().plusDays(1) -> "Tomorrow"; else -> d.format(DateTimeFormatter.ofPattern("EEEE, MMM d")) }
private fun short(d: Long) = LocalDate.ofEpochDay(d).format(DateTimeFormatter.ofPattern("EEE"))
internal fun Macros.inWords() = "${kcal.roundToInt()} cal, ${protein.roundToInt()} g protein, ${carbs.roundToInt()} g carbs, ${fat.roundToInt()} g fat"

/** The parts of the meal planner. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanScreen(m: AppModel) = Page("Meal planner") {
    BackToToday(m)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlanPage.entries.forEach { p -> FilterChip(m.planner.page == p, { m.planner.page = p }, { Text(p.label) }) }
    }
    when (m.planner.page) {
        PlanPage.WEEK -> WeekPage(m)
        PlanPage.PREP -> PrepPage(m)
        PlanPage.GROCERIES -> GroceryPage(m)
        PlanPage.RECIPES -> RecipesPage(m)
        PlanPage.IDEAS -> IdeasPage(m)
    }
}

@Composable
private fun Stepper(label: String, value: Int, onChange: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
    IconButton({ onChange(value - 1) }, enabled = value > 1) { Icon(Icons.Default.Remove, "Fewer") }
    Text("$value", style = MaterialTheme.typography.titleMedium)
    IconButton({ onChange(value + 1) }, enabled = value < 8) { Icon(Icons.Default.Add, "More") }
}

@Composable
private fun Toggle(title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Medium); Muted(about) }
    Switch(on, onChange)
}

// ---- Week ----

@Composable
private fun ColumnScope.WeekPage(m: AppModel) {
    val p = m.planner; val w = p.week
    val today = LocalDate.now().toEpochDay()
    if (m.plan == null) { Muted("The plan aims for your daily calories and macros, so build your goal first."); Button({ m.go(Tab.GOALS) }) { Text("Build my daily goal") }; return }
    if (w == null || w.meals.isEmpty() || p.starting) { NewPlan(m); return }
    val over = w.start + w.days <= today
    if (over) Panel { Text("This plan has ended.", fontWeight = FontWeight.Medium); Button({ p.starting = true }) { Text("Plan the next one") } }
    (w.start until w.start + w.days).filter { over || it >= today }.forEach { d -> DayPanel(m, w, d) }
    if (!over) OutlinedButton({ p.starting = true }, Modifier.fillMaxWidth()) { Text("Make a new plan") }
    Muted("Numbers come from USDA for each ingredient. Check labels yourself if you have an allergy.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewPlan(m: AppModel) {
    val p = m.planner; val s = p.setup; val now = LocalDate.now()
    val starts = listOf(now, now.plusDays(1), now.with(TemporalAdjusters.next(DayOfWeek.MONDAY))).distinct()
    var start by remember { mutableStateOf(starts[0]) }
    Heading("How many days?"); Choices(listOf(3, 5, 7), s.days, { "$it days" }) { p.change(s.copy(days = it)) }
    Heading("Starting"); Choices(starts, start, { if (it == starts[0]) "Today" else if (it == starts[1]) "Tomorrow" else "Monday" }) { start = it }
    Heading("Which meals?")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Cookbook.MEALS.forEachIndexed { i, name -> FilterChip(i in s.meals, { (if (i in s.meals) s.meals - i else s.meals + i).let { if (it.isNotEmpty()) p.change(s.copy(meals = it)) } }, { Text(name) }) }
    }
    if (s.meals.size < 4) Toggle("Fit the whole day into these meals", "Turn this on if you skip the others, as when fasting. Off leaves their calories free.", s.whole) { p.change(s.copy(whole = it)) }
    Toggle("Meal prep", "Cook once or twice and eat it for up to four days. Off gives you something different every day.", s.prep) { p.change(s.copy(prep = it)) }
    Stepper("People eating", s.people) { p.changePeople(it) }
    if (s.people > 1) Muted("Groceries and prep are for everyone, with your portion size. Your diary only counts yours.")
    val diet = m.profile?.diet ?: Diet.BALANCED
    p.goal?.let { Muted("Aiming for ${it.inWords()} a day. Diet: ${diet.label}." + if (p.avoided.isEmpty) "" else " Leaving out: ${p.avoided.inWords()}.") }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ m.go(Tab.GOALS) }, Modifier.weight(1f)) { Text("Diet and foods") }
        Button({ p.build(start) }, Modifier.weight(1f)) { Text("Build my plan") }
    }
    if (p.starting && p.week != null) { Muted("A new plan replaces the one you have. What you already logged stays in your diary."); TextButton({ p.starting = false }) { Text("Keep my plan") } }
}

@Composable
private fun DayPanel(m: AppModel, w: WeekPlan, d: Long) = key(d) {
    Panel {
        val t = w.total(d)
        Column {
            Text(dayLabel(LocalDate.ofEpochDay(d)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Muted(t.inWords())
        }
        w.on(d).forEachIndexed { i, x ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PlannedRow(m, x)
        }
        if (w.on(d).isEmpty()) Muted("Nothing planned. Add something from Recipes.")
    }
}

@Composable
private fun PlannedRow(m: AppModel, x: PlannedMeal) = key(x.day, x.meal, x.idea.name) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide recipe" else "Show recipe") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            if (!open) Thumb(x.idea, 56)
            Column(Modifier.weight(1f)) {
                Muted(Cookbook.MEALS[x.meal]); Text(x.idea.name, fontWeight = FontWeight.Medium)
                Muted("${x.total.kcal.roundToInt()} cal, ${x.total.protein.roundToInt()} g protein" + if (x.servings == 1.0) "" else ", ${x.servings.show2()} × the recipe")
            }
            if (x.logged) { Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary); Text("Logged", color = MaterialTheme.colorScheme.primary) }
            else {
                IconButton({ m.planner.swap(x) }) { Icon(Icons.Default.Autorenew, "Swap ${x.idea.name}") }
                if (x.day <= LocalDate.now().toEpochDay()) TextButton({ m.planner.log(x) }) { Text("Log it") }
            }
        }
        if (open) {
            BigPicture(x.idea)
            RecipeBody(x.idea, x.servings)
            SendButton(m, x.idea)
            if (!x.logged) TextButton({ m.planner.remove(x) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Take it off the plan") }
        }
    }
}

/** Ingredients and steps. [times] sizes the amounts. */
@Composable
internal fun RecipeBody(i: PlanIdea, times: Double = 1.0) = Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
    if (i.page != null) {
        val context = LocalContext.current
        Text("The whole recipe" + (i.page!!.makes?.let { ", makes ${it.show2()}" } ?: ""), fontWeight = FontWeight.Medium)
        Column { i.page!!.ingredients.forEach { Text(it) } }
        OutlinedButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(i.page!!.link))) } }) { Text("Directions at ${i.page!!.site}") }
    } else if (i.items.isNotEmpty()) {
        Column { i.items.forEach { x -> Text("${(x.quantity * times).show2()} ${x.unit?.let { "$it " }.orEmpty()}${x.food}") } }
        Muted("For one person. Meat, rice and pasta are weighed cooked.")
    } else i.foods.forEach { f -> Text("${(f.quantity * times).show2()} × ${f.serving} ${f.name}") }
    Steps(i)
}

@Composable
private fun Steps(i: PlanIdea) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { i.steps.forEachIndexed { n, s -> Text("${n + 1}. $s") } }
    MealPlan.safeTemperature(i)?.let { Muted(it) }
}

// ---- Meal prep ----

@Composable
private fun ColumnScope.PrepPage(m: AppModel) {
    val p = m.planner; val w = p.week
    if (w == null || w.meals.isEmpty()) { Muted("Make a plan under Week with Meal prep turned on. This page then tells you what to cook on which day."); Button({ p.change(p.setup.copy(prep = true)); p.page = PlanPage.WEEK }) { Text("Plan a prep week") }; return }
    if (!w.prep) { Muted("Your plan cooks something fresh each day. A meal prep plan has you cook once or twice instead."); Button({ p.change(p.setup.copy(prep = true)); p.starting = true; p.page = PlanPage.WEEK }) { Text("Make a prep plan") } }
    w.batches.forEach { (day, batches) -> key(day) {
        val order = batches.sortedByDescending { b -> Cookbook.all.firstOrNull { it.name == b.idea.name }?.minutes ?: 0 }
        val done = order.count { "prep/${it.key}" in w.ticked }
        Column { Heading("Cook " + dayLabel(LocalDate.ofEpochDay(day)).let { if (it.startsWith("To")) it.lowercase() else "on $it" }); Muted("$done of ${order.size} done. Start at the top: those take the longest.") }
        order.forEach { BatchPanel(m, w, day, it) }
    } }
    Muted("Cool food quickly in shallow containers and refrigerate it within 2 hours. Reheat leftovers to 165°F. Buy meat for a later cooking day close to that day, or freeze it and thaw it in the fridge.")
}

@Composable
private fun BatchPanel(m: AppModel, w: WeekPlan, day: Long, b: Batch) = key(b.key) {
    val tick = "prep/${b.key}"; val done = tick in w.ticked
    var open by rememberSaveable { mutableStateOf(false) }
    Panel(vertical = 8) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide" else "Show how") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(done, { m.planner.tick(tick) })
            Thumb(b.idea, 56)
            Column(Modifier.weight(1f)) {
                Text(b.idea.name, fontWeight = FontWeight.Medium, textDecoration = if (done) TextDecoration.LineThrough else null)
                val n = b.meals.size * w.people
                val when_ = if (b.first == b.last) short(b.first) else b.meals.map { it.day }.distinct().joinToString { short(it) }
                Muted("$n ${if (n == 1) "container" else "containers"}: ${Cookbook.MEALS[b.meals[0].meal].lowercase()}, $when_. ${b.meals[0].total.kcal.roundToInt()} cal each.")
            }
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
        if (open) Column(Modifier.padding(start = 12.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            if (b.idea.page != null) RecipeBody(b.idea) else {
                Text("For all of it", fontWeight = FontWeight.Medium)
                Column { b.ingredients(w.people).forEach { Text("${it.name}: ${it.amount}") } }
                Steps(b.idea)
            }
            Muted("Divide it evenly into the containers. " + if (Cookbook.all.none { it.name == b.idea.name }) "Most cooked dishes keep 3 to 4 days in the fridge." else if (!b.lasts(day)) "This one doesn't keep, so make it fresh each day." else if (b.meals[0].freezes) "Keeps ${b.meals[0].keeps} days in the fridge, or freeze some." else "Keeps ${b.meals[0].keeps} days in the fridge. Doesn't freeze well.")
        }
    }
}

// ---- Groceries ----

@Composable
private fun ColumnScope.GroceryPage(m: AppModel) {
    val p = m.planner; val w = p.week
    val context = LocalContext.current
    var extra by rememberSaveable { mutableStateOf("") }
    fun addExtra() { p.addExtra(extra); extra = "" }
    val all = remember(w?.meals, w?.people) { w?.groceries.orEmpty() }
    if (all.isEmpty()) Muted("Your list fills itself in from the plan under Week. You can add your own things too.")
    val (have, buy) = all.partition { p.has(it) }
    if (w != null && all.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("${buy.count { it.key !in w.ticked }} things to buy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); Muted("For ${w.people} ${if (w.people == 1) "person" else "people"}, ${short(w.start)} to ${short(w.start + w.days - 1)}") }
            OutlinedButton({ context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, p.shareText()), "Send the list")) }) { Icon(Icons.Default.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Send") }
        }
    }
    OutlinedTextField(extra, { extra = it }, Modifier.fillMaxWidth(), label = { Text("Add something") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { addExtra() },
        trailingIcon = { IconButton(::addExtra, enabled = extra.isNotBlank()) { Icon(Icons.Default.Add, "Add to the list") } })
    w?.extras?.forEach { x -> Tick(x, "", "extra/$x" in w.ticked, { p.tick("extra/$x") }) { IconButton({ p.removeExtra(x) }) { Icon(Icons.Default.Close, "Remove $x") } } }
    buy.groupBy { it.aisle }.forEach { (aisle, l) -> Heading(aisle); Column { l.forEach { g -> Tick(g.name, g.amount, g.key in w!!.ticked, { p.tick(g.key) }) } } }
    if (have.isNotEmpty()) { Heading("You already have"); have.forEach { Muted("${it.name}: ${it.amount}") } }
    if (all.isNotEmpty()) {
        OutlinedTextField(m.planHave, m::changePantry, Modifier.fillMaxWidth(), label = { Text("What I have at home") }, placeholder = { Text("Rice, olive oil, eggs") }, maxLines = 5)
        Muted("These come off the list. Check that you have enough. Salt and spices aren't listed, so look at the recipes for those.")
    }
}

@Composable
private fun Tick(name: String, amount: String, done: Boolean, onTick: () -> Unit, more: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (done) "Put back" else "Tick off", onClick = onTick), verticalAlignment = Alignment.CenterVertically) {
    Checkbox(done, { onTick() })
    Text(name, Modifier.weight(1f), textDecoration = if (done) TextDecoration.LineThrough else null)
    if (amount.isNotEmpty()) Muted(amount, Modifier.padding(start = 12.dp))
    more()
}

// ---- Recipes ----

@Composable
private fun ColumnScope.RecipesPage(m: AppModel) {
    val p = m.planner
    var shown by rememberSaveable(p.text, p.meal, p.cuisine, p.quick) { mutableIntStateOf(12) }
    OutlinedTextField(p.text, { p.text = it; p.fresh = emptyList() }, Modifier.fillMaxWidth(), label = { Text("Search recipes") }, placeholder = { Text("Chicken, tacos, soup") }, singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { m.searchRecipes() })
    @Composable fun row(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), content = content)
    row { Cookbook.MEALS.forEachIndexed { i, n -> FilterChip(p.meal == i, { p.meal = if (p.meal == i) null else i }, { Text(n) }) }; FilterChip(p.quick, { p.quick = !p.quick }, { Text("20 min or less") }) }
    row { Cookbook.cuisines.forEach { c -> FilterChip(p.cuisine == c, { p.cuisine = if (p.cuisine == c) null else c }, { Text(c) }) } }
    val found = remember(p.text, p.meal, p.cuisine, p.quick, p.avoided, m.profile?.diet) { p.found() }
    val diet = m.profile?.diet ?: Diet.BALANCED
    if (diet != Diet.BALANCED || !p.avoided.isEmpty) Muted("Showing recipes" + (if (diet == Diet.BALANCED) "" else " for your ${diet.label} diet") + (if (p.avoided.isEmpty) "" else " without ${p.avoided.inWords()}") + ".")
    Button(m::searchRecipes, Modifier.fillMaxWidth(), enabled = !p.webBusy) { Text(if (p.webBusy) "Searching the web" else "Search the web for 4.8 stars and up") }
    if (p.webBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Muted("Or look on these yourself. Open a recipe there and its rating and macros show at the top.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { RecipeSites.forEach { (name, link) -> OutlinedButton({ m.recipeSite = link(p.text.trim().ifEmpty { p.cuisine ?: "dinner" }) }, Modifier.weight(1f)) { Text(name) } } }
    if (p.web.isNotEmpty()) {
        var webShown by remember(p.webBusy) { mutableIntStateOf(8) }
        Heading("Rated 4.8 or higher"); p.web.take(webShown).forEach { RecipeCard(m, it, null) }
        if (p.web.size > webShown) OutlinedButton({ webShown += 8 }, Modifier.fillMaxWidth()) { Text("Show more from the web") }
    }
    p.webNote?.let { Muted(it) }
    if (m.canPlan) OutlinedButton(m::findRecipes, Modifier.fillMaxWidth()) { Text(if (p.text.isBlank()) "Think up something new" else "Think up \"${p.text.trim().take(30)}\"") }
    if (p.fresh.isNotEmpty()) { Heading("New ideas"); p.fresh.forEach { RecipeCard(m, it, null) } }
    val saved = m.keptIdeas.filter { k -> p.fresh.none { it.name == k.name } && p.text.lowercase().trim() in k.name.lowercase() }
    if (saved.isNotEmpty() && p.meal == null && p.cuisine == null && !p.quick) { Heading("Saved"); saved.forEach { RecipeCard(m, it, Cookbook.all.firstOrNull { r -> r.name == it.name }.takeIf { _ -> it.page == null }) } }
    Heading("${found.size} built-in ${if (found.size == 1) "recipe" else "recipes"}")
    if (found.isEmpty()) Muted("None match. Try fewer words or filters" + if (m.canPlan) ", or have your server think something up." else ".")
    found.take(shown).forEach { r -> RecipeCard(m, r.idea, r) }
    if (found.size > shown) OutlinedButton({ shown += 20 }, Modifier.fillMaxWidth()) { Text("Show more") }
}

@Composable
internal fun RecipeCard(m: AppModel, i: PlanIdea, r: BookRecipe?, note: String? = null) = key(i.page?.link ?: i.name) {
    var open by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val kept = m.keptIdeas.any { it.name == i.name }
    Panel {
        if (open) BigPicture(i)
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide recipe" else "Show recipe") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            if (!open) Thumb(i)
            Column(Modifier.weight(1f)) {
                Text(i.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                i.page?.let { Stars(it) }
                Text(i.total.inWords())
                i.page?.let { p -> Muted(listOfNotNull(p.site, p.minutes?.let { "$it min" }, "${p.ingredients.size} ingredients").joinToString()) }
                if (note != null) Text(note, color = MaterialTheme.colorScheme.primary)
                if (r != null) Muted("${r.minutes} min, ${r.cuisine}" + if (r.keeps >= 3) ", good for meal prep" else "")
            }
            IconButton({ m.keepIdea(i) }) { Icon(if (kept) Icons.Default.Bookmark else Icons.Default.BookmarkBorder, if (kept) "Remove ${i.name} from saved" else "Save ${i.name}", tint = MaterialTheme.colorScheme.primary) }
        }
        if (open) RecipeBody(i)
        if (open && i.uncounted.isNotEmpty()) Muted("Not counted: ${i.uncounted.joinToString()}")
        if (open) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ adding = true }) { Text("Add to plan") }; TextButton({ m.cookIdea(i) }) { Text("Log it") }; SendButton(m, i) }
    }
    if (adding) AddToPlan(m, i, r) { adding = false }
}

@Composable
internal fun SendButton(m: AppModel, i: PlanIdea) { if (m.friends.ready) TextButton({ m.friends.send(i) }) { Text("Send") } }

@Composable
internal fun AddToPlan(m: AppModel, i: PlanIdea, r: BookRecipe?, onDone: () -> Unit) {
    val now = LocalDate.now()
    var day by remember { mutableStateOf(now) }
    var meal by remember { mutableIntStateOf(r?.meals?.let { if (2 in it) 2 else it.first() } ?: 2) }
    AlertDialog(onDone, title = { Text("Add to plan") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Choices((0L..6L).map { now.plusDays(it) }, day, { if (it == now) "Today" else short(it.toEpochDay()) }) { day = it }
            Choices(Cookbook.MEALS.indices.toList(), meal, { Cookbook.MEALS[it] }) { meal = it }
            m.planner.planned(day, Meal.entries[meal]).firstOrNull()?.let { Muted("This replaces ${it.idea.name}.") }
        }
    }, confirmButton = { TextButton({ m.planner.add(i, day, meal); onDone() }) { Text("Add") } }, dismissButton = { TextButton(onDone) { Text("Cancel") } })
}

// ---- Foods to avoid ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AvoidPicker(m: AppModel) {
    val p = m.planner; val a = p.avoided
    Heading("Foods to avoid")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Avoid.entries.forEach { k -> FilterChip(k in a.kinds, { p.avoid(a.copy(kinds = if (k in a.kinds) a.kinds - k else a.kinds + k)) }, { Text(k.label) }) } }
    OutlinedTextField(a.words, { p.avoid(a.copy(words = it.take(300))) }, Modifier.fillMaxWidth(), label = { Text("Anything else") }, placeholder = { Text("Mushrooms, cilantro") }, singleLine = true)
    Muted("Meal plans, recipes and meal ideas leave these out, going by the ingredient names. With an allergy, always check the labels too. Restaurant suggestions don't use this.")
}
