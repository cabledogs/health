package com.macrotrack.app

import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.macrotrack.core.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun dayName(d: LocalDate) = when (d) { LocalDate.now() -> "Today"; LocalDate.now().minusDays(1) -> "Yesterday"; else -> d.format(DateTimeFormatter.ofPattern("EEE, MMM d")) }

// ---- Today ----

@Composable
fun TodayScreen(m: AppModel) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconButton({ m.showDay(m.day.minusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
        Text(dayName(m.day), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        IconButton({ m.showDay(m.day.plusDays(1)) }, enabled = m.day < LocalDate.now()) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
    }
    Page(null, gap = 12) {
        Summary(m)
        FriendNews(m)
        JustAdded(m)
        Advice(m)
        if ((m.prompt.isNotBlank() || m.photos.isNotEmpty()) && m.asking.isEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Muted("Not added yet: ${m.prompt.ifBlank { "your photos" }}", Modifier.weight(1f))
            TextButton({ m.openAdd(m.meal) }) { Text("Open") }
        }
        val meals = Meal.entries.map { it to m.state.foods.filter { f -> f.meal == it } }
        meals.forEach { (meal, foods) -> MealCard(m, meal.label, foods, m.planner.planned(m.day, meal)) { m.openAdd(meal) } }
        m.state.foods.filter { it.meal == null }.ifEmpty { null }?.let { MealCard(m, "Other", it, emptyList(), null) }
        val times = m.state.foods.filter { it.total.kcal >= 10 }.mapNotNull { it.at }
        if (times.size > 1 && times.max() - times.min() >= 60_000) Muted("Ate from ${clock(times.min())} to ${clock(times.max())}, a window of ${span((times.max() - times.min()) / 3_600_000.0)}")
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val lb = m.weights.lastOrNull { it.day <= m.day }
            Tile("Exercise", "${m.state.burned.roundToInt()} cal", m.training.active?.let { "Workout going on" } ?: m.training.today(m.day.dayOfWeek.value).firstOrNull { r -> m.state.exercises.none { it.name == r.name } }?.let { "Planned: ${it.name}" } ?: "Goal ${m.burnGoal} cal", Icons.AutoMirrored.Filled.DirectionsRun, Modifier.weight(1f).fillMaxHeight()) { m.go(Tab.EXERCISE) }
            Tile("Weight", lb?.let { weight(it.kg, m.metric) } ?: "Log it", when { lb == null -> "No weigh-ins yet"; lb.day == m.day -> dayName(lb.day); else -> "Last on ${lb.day.format(DateTimeFormatter.ofPattern("MMM d"))}" },
                Icons.Default.MonitorWeight, Modifier.weight(1f).fillMaxHeight()) { m.go(Tab.WEIGHT) }
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val f = m.fast; val now = rememberNow(m, f != null)
            Tile("Fasting", if (f == null) "Start" else span(f.hours(now)), if (f == null) "${m.fastHours}:${24 - m.fastHours} plan" else if (now >= f.goalAt) "Goal reached" else "Until ${clock(f.goalAt)}", Icons.Default.Timer, Modifier.weight(1f).fillMaxHeight()) { m.go(Tab.FASTING) }
            Tile("Meal planner", if (m.planner.week?.meals.isNullOrEmpty()) "Plan" else "My plan", "Prep, groceries, recipes", Icons.Default.SoupKitchen, Modifier.weight(1f).fillMaxHeight()) { m.go(Tab.PLAN) }
        }
        Tile("Friends", m.friends.state?.friends?.size?.let { if (it == 0) "Find friends" else if (it == 1) "1 friend" else "$it friends" } ?: "Find friends", "Send recipes and meals to each other", Icons.Default.Group, Modifier.fillMaxWidth()) { m.go(Tab.FRIENDS) }
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, vertical: Int = 16, content: @Composable ColumnScope.() -> Unit) =
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)) { Column(Modifier.padding(16.dp, vertical.dp), Arrangement.spacedBy(if (vertical < 16) 4.dp else 12.dp), content = content) }

@Composable
private fun Tile(title: String, value: String, detail: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) =
    Card(onClick, modifier, shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)); Text(title, fontWeight = FontWeight.Medium) }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold); Muted(detail)
        }
    }

@Composable
private fun Summary(m: AppModel) = Panel {
    val target = m.target; val eaten = m.state.eaten
    if (target == null) {
        Text("${eaten.kcal.toInt()} calories so far", style = MaterialTheme.typography.headlineSmall)
        Muted("${eaten.carbs.toInt()} g carbs, ${eaten.fat.toInt()} g fat, ${eaten.protein.toInt()} g protein")
        Button({ m.go(Tab.GOALS) }) { Text("Build my daily goal") }
        // Only in an empty app, since a backup replaces what's there.
        if (m.days.isEmpty() && m.state.foods.isEmpty()) { Muted("Used MacroTrack before? Bring your diary and goals with you."); RestoreButton(m) }
        return@Panel
    }
    val left = target.kcal - eaten.kcal
    val ink = if (left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Box(Modifier.size(148.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                val line = Stroke(12.dp.toPx(), cap = StrokeCap.Round)
                drawArc(track, 0f, 360f, false, style = line)
                val part = (eaten.kcal / target.kcal).coerceIn(0.0, 1.0).toFloat()
                if (part > 0.005f) drawArc(ink, -90f, 360 * part, false, style = line)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${abs(left).roundToInt()}", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold, color = if (left < 0) ink else MaterialTheme.colorScheme.onSurface)
                Muted(if (left < 0) "calories over" else "calories left")
            }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            @Composable fun line(label: String, v: Double) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Muted(label); Text("${v.roundToInt()}", fontWeight = FontWeight.Medium) }
            line("Goal", target.kcal); line("Eaten", eaten.kcal); line("Burned", m.state.burned)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        MacroBar("Carbs", eaten.carbs, target.carbs, NutrientColors.carbs, Modifier.weight(1f))
        MacroBar("Fat", eaten.fat, target.fat, NutrientColors.fat, Modifier.weight(1f))
        MacroBar("Protein", eaten.protein, target.protein, NutrientColors.protein, Modifier.weight(1f), overIsBad = false)
    }
}

@Composable
private fun MacroBar(label: String, value: Double, goal: Double, color: Color, modifier: Modifier, overIsBad: Boolean = true) {
    val left = (goal - value).roundToInt()
    val status = when { left >= 0 -> "$left g left"; overIsBad -> "${-left} g over"; else -> "Goal met" }
    Column(modifier.clearAndSetSemantics { contentDescription = "$label: ${value.roundToInt()} of ${goal.roundToInt()} g, $status" }, Arrangement.spacedBy(4.dp)) {
        Text(label, fontWeight = FontWeight.Medium)
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(if (goal > 0) (value / goal).coerceIn(0.0, 1.0).toFloat() else 0f).fillMaxHeight().background(color))
        }
        Text("${value.roundToInt()} / ${goal.roundToInt()} g", style = MaterialTheme.typography.bodySmall)
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (left < 0 && overIsBad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MealCard(m: AppModel, title: String, foods: List<FoodEntry>, planned: List<PlannedMeal>, onAdd: (() -> Unit)?) = Panel(vertical = 6) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (foods.isNotEmpty()) Text("${foods.sumOf { it.total.kcal }.roundToInt()} cal", fontWeight = FontWeight.Medium)
        if (foods.isNotEmpty() && m.friends.ready) IconButton({ m.friends.send(PlanIdea(title, foods.map { Food(it.name, it.serving, it.perServing, it.quantity, it.source) }), recipe = false) }) { Icon(Icons.AutoMirrored.Filled.Send, "Send $title to a friend", tint = MaterialTheme.colorScheme.primary) }
        if (onAdd != null) IconButton(onAdd) { Icon(Icons.Default.AddCircleOutline, "Add to $title", tint = MaterialTheme.colorScheme.primary) }
    }
    foods.forEachIndexed { i, f ->
        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FoodRow(f.name, (f.at?.let { clock(it) + ", " } ?: "") + "${f.quantity.show()} × ${f.serving}", f.total, Modifier.clickable(onClickLabel = "Edit") { m.edit(f) }, macros = false)
    }
    if (m.day <= LocalDate.now()) planned.forEach { p ->
        if (foods.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Muted("Planned"); Text(p.idea.name); Muted("${p.total.kcal.roundToInt()} cal, ${p.total.protein.roundToInt()} g protein") }
            TextButton({ m.planner.log(p) }) { Text("Log it") }
        }
    }
}

/** What's still being worked out and what was just added, with a way back. */
@Composable
private fun JustAdded(m: AppModel) {
    m.asking.forEach { a ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Muted("Adding: ${a.text}", Modifier.weight(1f))
            TextButton({ m.stopAsking(a) }) { Text("Stop") }
        }
    }
    if (m.brokeFast && m.fast != null) Panel {
        Text("You're fasting. Did that end your fast?", fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(m::endFast) { Text("End my fast") }; TextButton(m::keepFasting) { Text("Keep it going") } }
    }
    val a = m.added ?: return
    Panel {
        val total = a.foods.fold(Macros()) { t, f -> t + f.total }
        Text("Added ${a.foods.joinToString { it.name }}: ${total.kcal.roundToInt()} cal", color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(m::undoAdded) { Text("Undo") }
            if (a.text != null) TextButton(m::keepAdded) { Text("Make this a quick add button") }
        }
        m.brandChoices.forEach { c ->
            Heading("Which ${c.food.name}?")
            Muted("An estimate is logged. Tap the one you had to use its label instead.")
            c.options.forEachIndexed { i, o ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FoodRow(o.name, "${o.quantity.show()} × ${o.serving}", o.total, Modifier.clickable(onClickLabel = "Use this") { m.chooseBrand(c, o) })
            }
            TextButton({ m.chooseBrand(c, null) }) { Text("Keep the estimate") }
        }
    }
}

@Composable
fun MealPicker(m: AppModel, chosen: Meal?) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    Meal.entries.forEach { FilterChip(it == chosen, { m.meal = it }, { Text(it.label) }) }
}

// ---- The + button ----

@Composable
fun AddScreen(m: AppModel) = Page(if (m.day == LocalDate.now()) "Add food" else "Add food to ${dayName(m.day)}") {
    val speak = rememberSpeech("What did you have?", { m.message = it }) { m.tell(it) }
    MealPicker(m, m.mealNow)
    OutlinedTextField(m.prompt, { m.prompt = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 8, label = { Text("What did you have?") },
        placeholder = { Text("Two scrambled eggs, toast with butter and a coffee, or a large Big Mac meal") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { m.tell(m.prompt) }),
        trailingIcon = {
            if (m.prompt.isBlank() && m.photos.isEmpty()) IconButton(speak) { Icon(Icons.Default.Mic, "Say what you had") }
            else IconButton({ m.tell(m.prompt) }) { Icon(Icons.AutoMirrored.Filled.Send, "Add what I ate") }
        })
    if (m.canTell) {
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { m.attach(it) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            m.photos.forEachIndexed { i, p ->
                Box {
                    Image(p.asImageBitmap(), "Photo ${i + 1}", Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    FilledTonalIconButton({ m.photos.removeAt(i) }, Modifier.align(Alignment.TopEnd).size(28.dp)) { Icon(Icons.Default.Close, "Remove photo ${i + 1}", Modifier.size(16.dp)) }
                }
            }
            if (m.photos.size < MAX_PHOTOS) {
                AssistChip({ m.overlay = Overlay.Scan(ScanMode.ATTACH) }, { Text("Add a photo") }, leadingIcon = { Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp)) })
                AssistChip({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, { Text("From gallery") }, leadingIcon = { Icon(Icons.Default.PhotoLibrary, null, Modifier.size(18.dp)) })
            }
        }
        Muted("Photos of labels can go along, like \"this wrap and 3 of these\".")
    } else Muted("Sign in to your home server under Goals to describe whole meals in your own words.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AddButton("Search", Icons.Default.Search, Modifier.weight(1f)) { m.openSearch() }
        AddButton("Barcode", Icons.Default.QrCodeScanner, Modifier.weight(1f)) { m.overlay = Overlay.Scan(ScanMode.BARCODE) }
        AddButton("Photo", Icons.Default.PhotoCamera, Modifier.weight(1f)) { m.overlay = Overlay.Scan(ScanMode.PHOTO) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AddButton("Combo", Icons.Default.Fastfood, Modifier.weight(1f)) { m.startCombo(ComboOrder(null)) }
        AddButton("Recipe", Icons.AutoMirrored.Filled.MenuBook, Modifier.weight(1f)) { m.overlay = Overlay.RecipeInput }
        AddButton("Manual", Icons.Default.Edit, Modifier.weight(1f)) { m.addByHand() }
    }
    TextButton({ m.overlay = null }) { Text("Back") }
}

// ---- Quick add ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickScreen(m: AppModel) = Page("Quick add") {
    var editing by rememberSaveable { mutableStateOf(false) }
    var making by rememberSaveable { mutableStateOf(false) }
    if (m.day != LocalDate.now()) Muted("Adding to ${dayName(m.day)}")
    MealPicker(m, m.mealNow)
    if (editing && m.quick.isNotEmpty()) m.quick.forEach { q ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "Change") { m.editQuick(q) }.padding(vertical = 8.dp)) { Text(q.name); Muted("${q.total.kcal.roundToInt()} cal. Tap to change.") }
            IconButton({ m.removeQuick(q) }) { Icon(Icons.Default.Close, "Remove ${q.name}") }
        }
    } else {
        if (m.quick.isEmpty()) Muted("Make a button for anything you have a lot. Foods you log on two or more days show up here by themselves.")
        // Two even columns, so a button stays easy to find.
        m.quick.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                pair.forEach { q ->
                    val times = m.picked.count { it.item == q }
                    FilledTonalButton({ m.quickAdd(q) }, Modifier.weight(1f).fillMaxHeight(), border = if (times > 0) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null, shape = RoundedCornerShape(20.dp), contentPadding = PaddingValues(16.dp, 14.dp)) {
                        Column(Modifier.fillMaxWidth()) {
                            val one = q.foods.singleOrNull()
                            Text(if (one != null && one.quantity != 1.0) "${one.quantity.show2()} × ${q.name}" else q.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text("${q.total.kcal.roundToInt()} cal" + when (times) { 0 -> ""; 1 -> ", added"; else -> ", added $times times" }, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    if (making) {
        var text by rememberSaveable { mutableStateOf("") }
        val go = { if (text.isNotBlank()) { making = false; m.newQuick(text) } }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("What do you have a lot?") }, placeholder = { Text("Coffee with a splash of half and half") }, maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { go() }))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ making = false }, Modifier.weight(1f)) { Text("Cancel") }
            Button(go, Modifier.weight(1f), enabled = text.isNotBlank()) { Text("Next") }
        }
    } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ making = true }) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New button") }
        if (m.quick.isNotEmpty()) TextButton({ editing = !editing }) { Text(if (editing) "Done" else "Edit") }
    }
}

/** Stays above the tabs while things are being picked, so it's always clear what has been added. */
@Composable
fun FinishBar(m: AppModel) {
    val n = m.picked.size
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$n ${if (n == 1) "item" else "items"} added", fontWeight = FontWeight.SemiBold)
                Muted("${m.picked.sumOf { it.item.total.kcal }.roundToInt()} cal")
            }
            TextButton(m::undoPicked) { Text("Undo") }
            Button(m::finishPicking) { Text("Finish") }
        }
    }
}

// ---- Combos ----

@Composable
fun ComboScreen(m: AppModel) {
    val c = m.combo ?: return
    val place = c.order.place
    val number = c.order.number
    Page(when { place == null -> "Combo"; number != null -> "$place${if (c.order.breakfast) " breakfast" else ""} number $number"; else -> "$place combo" }) {
        if (place == null) {
            var typed by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Which restaurant?") }, singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), keyboardActions = KeyboardActions(onNext = { m.comboPlace(typed) }))
            Button({ m.comboPlace(typed) }, Modifier.fillMaxWidth(), enabled = typed.isNotBlank()) { Text("Next") }
        } else {
            if (c.main != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FoodRow(c.main.name, c.main.serving, c.main.total, Modifier.weight(1f)) { TextButton({ m.changeCombo { copy(main = null) } }) { Text("Change") } }
            } else {
                Heading(if (number != null) "What comes in number $number?" else if (c.order.main != null) "Which ${c.order.main}?" else "Which main dish?")
                if (number != null) Muted("Numbers aren't the same at every restaurant. Pick it once and it's remembered.")
                if (c.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                var typed by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Find a dish") }, singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { m.comboFind(typed) }),
                    trailingIcon = { IconButton({ m.comboFind(typed) }, enabled = typed.isNotBlank()) { Icon(Icons.Default.Search, "Find") } })
                if (!c.loading && c.options.isEmpty()) Muted("No menu on file for $place. Try Eat out to add its website, or cancel and describe the meal instead.")
                c.options.take(25).forEachIndexed { i, f ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    FoodRow(f.name, f.serving, f.total, Modifier.clickable(onClickLabel = "Choose") { m.changeCombo { copy(main = f) } }, macros = false)
                }
            }
            if (c.main != null) {
                remember(place, c.main.name) { Swaps.forMain(place, c.main.name) }?.let { s -> Heading("More protein, fewer calories"); SwapCard(s) { m.useSwap(s) } }
                Heading("Side")
                Choices(c.sides.map { it.name } + Combos.NONE, c.side, { if (it == Combos.NONE) "No side" else it }) { m.changeCombo { copy(side = it) } }
                if (c.sideSizes.isNotEmpty()) { Text("What size ${c.side!!.lowercase()}?"); Choices(c.sideSizes, c.sideSize, { it.label }) { m.changeCombo { copy(sideSize = it) } } }
                c.sideFood?.let { Muted("${it.perServing.kcal.roundToInt()} cal" + (it.note?.let { n -> ". $n" } ?: "")) }
                Heading("What did you have to drink?")
                Choices(Combos.drinks(c.order.breakfast) + Combos.NONE, c.drink, { if (it == Combos.NONE) "No drink" else it }) { m.changeCombo { copy(drink = it) } }
                if (c.drink != Combos.NONE) { Text("What size drink?"); Choices(Size.entries, c.drinkSize, { it.label }) { m.changeCombo { copy(drinkSize = it) } } }
                c.drinkFood?.let { Muted("${it.perServing.kcal.roundToInt()} cal, ${it.serving}") }
                val total = c.foods.fold(Macros()) { a, f -> a + f.total }
                Text((if (c.quantity != 1.0) "${c.quantity.show()} meals: " else "Total: ") + "${total.kcal.roundToInt()} cal, ${total.carbs.roundToInt()} g carbs, ${total.fat.roundToInt()} g fat, ${total.protein.roundToInt()} g protein", style = MaterialTheme.typography.titleMedium)
                Button(m::saveCombo, Modifier.fillMaxWidth(), enabled = c.open.isEmpty()) { Text(if (c.open.isNotEmpty()) "Pick the ${c.open.joinToString(" and ")}" else if (c.forButton) "Next" else "Add to diary") }
            }
        }
        TextButton(m::dropCombo) { Text("Cancel") }
    }
}

// ---- Weight ----

private fun shown(kg: Double, metric: Boolean) = String.format(java.util.Locale.US, "%.1f", if (metric) kg else kg / LB)
private fun weight(kg: Double, metric: Boolean) = "${shown(kg, metric)} ${if (metric) "kg" else "lb"}"

@Composable
fun WeightScreen(m: AppModel) = Page("Progress") {
    TextButton({ m.go(Tab.TODAY) }, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null); Text("Today") }
    val unit = if (m.metric) "kg" else "lb"
    val logged = m.weights.firstOrNull { it.day == m.day }
    key(m.day, logged, m.metric) {
        var typed by rememberSaveable { mutableStateOf(logged?.let { shown(it.kg, m.metric) }.orEmpty()) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberField("Weight ${dayName(m.day).let { if (it == "Today" || it == "Yesterday") it.lowercase() else "on $it" }}", typed, { typed = it }, Modifier.weight(1f), unit)
            Button({ typed.toDoubleOrNull()?.let { m.logWeight(if (m.metric) it else it * LB) } }, enabled = typed.toDoubleOrNull() != null) { Text(if (logged == null) "Log" else "Update") }
        }
    }
    Advice(m)
    val all = m.weights
    if (all.isEmpty()) { Muted("Weigh yourself at the same time each day, such as in the morning. Your chart starts with the first one."); return@Page }
    val goal = m.profile?.goalWeightKg
    val last = all.last()
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        @Composable fun stat(label: String, value: String) = Column(Modifier.weight(1f)) { Muted(label); Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
        fun change(from: Double) = (last.kg - from).let { (if (it > 0.02) "+" else "") + weight(it, m.metric) }
        stat("Latest", weight(last.kg, m.metric))
        stat("Since start", change(all.first().kg))
        if (goal != null) stat("To goal", weight(abs(last.kg - goal), m.metric))
    }
    var days by rememberSaveable { mutableStateOf(30) }
    Choices(listOf(30, 90, 365, 0), days, { when (it) { 30 -> "Month"; 90 -> "3 months"; 365 -> "Year"; else -> "All" } }) { days = it }
    val seen = if (days == 0) all else all.filter { it.day > last.day.minusDays(days.toLong()) }
    if (seen.size > 1) WeightChart(seen, goal, m.metric) else Muted("Your chart appears after a second weigh-in.")
    if (m.profile != null) Muted("Your daily calorie goal follows your newest weight. A pound or two up or down from day to day is normal, so watch the line, not one day.")
    if (m.advice == null && m.profile != null) m.measured.let { d ->
        if (d == null) Muted("Log your food and weigh in most days for two weeks, and MacroTrack works out how much you really burn and suggests a better goal.")
        else Muted("Over the last ${d.days} days you ate about ${d.averageEaten.roundToInt()} calories a day and burned about ${d.kcal.roundToInt()}.")
    }
    Heading("Day by day")
    m.days.asReversed().forEachIndexed { i, d ->
        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val day = LocalDate.ofEpochDay(d.day)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "Open this day") { m.showDay(day); m.go(Tab.TODAY) }.padding(vertical = 8.dp)) {
                Text(dayName(day), fontWeight = FontWeight.Medium)
                Muted(listOfNotNull(if (d.eaten.kcal > 0) "${d.eaten.kcal.roundToInt()} cal eaten" else "No food logged", "${d.burned.roundToInt()} burned".takeIf { d.burned > 0 }).joinToString(", "))
            }
            if (d.weightKg != null) {
                Text(weight(d.weightKg!!, m.metric), fontWeight = FontWeight.Medium)
                IconButton({ m.deleteWeight(WeightEntry(day, d.weightKg!!)) }) { Icon(Icons.Default.DeleteOutline, "Delete weight on $day") }
            }
        }
    }
}

/** Offers a goal that fits what the diary shows, and says why. */
@Composable
private fun Advice(m: AppModel) {
    val (seen, plan) = m.advice ?: return
    Panel {
        Text("A better calorie goal for you: ${plan.target.kcal.roundToInt()}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val moved = when { abs(seen.kgPerWeek) < 0.05 -> "your weight held steady"; else -> "you ${if (seen.kgPerWeek < 0) "lost" else "gained"} about ${weight(abs(seen.kgPerWeek), m.metric)} a week" }
        Muted("Over ${seen.days} days you logged about ${seen.averageEaten.roundToInt()} calories a day and $moved. That means you burn about ${seen.kcal.roundToInt()} a day, not ${m.plan!!.maintenanceKcal.roundToInt()}. Your goal now is ${m.plan!!.target.kcal.roundToInt()}.")
        Muted("This is only as good as the log, so skip it if meals are missing.")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Button(m::takeAdvice) { Text("Use ${plan.target.kcal.roundToInt()}") }; TextButton(m::skipAdvice) { Text("Not now") } }
    }
}

/** Touch or drag to read a day. The days below have the same numbers as text. */
@Composable
private fun WeightChart(points: List<WeightEntry>, goalKg: Double?, metric: Boolean) {
    val c = MaterialTheme.colorScheme
    val text = rememberTextMeasurer(); val small = MaterialTheme.typography.bodySmall
    fun v(kg: Double) = if (metric) kg else kg / LB
    var picked by remember(points) { mutableStateOf<Int?>(null) }
    val low = points.minOf { v(it.kg) }; val high = points.maxOf { v(it.kg) }
    // A goal far away would flatten the line, so it's drawn only when it's near.
    val goal = goalKg?.let(::v)?.takeIf { it > low - maxOf(high - low, 4.0) * 2 && it < high + maxOf(high - low, 4.0) * 2 }
    val min = minOf(low, goal ?: low); val max = maxOf(high, goal ?: high)
    val step = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0).first { (max - min) / it <= 4 || it == 100.0 }
    val bottom = kotlin.math.floor((min - 0.3) / step) * step; val top = kotlin.math.ceil((max + 0.3) / step) * step
    val from = points.first().day.toEpochDay(); val span = (points.last().day.toEpochDay() - from).coerceAtLeast(1)
    val shown = points[picked ?: points.lastIndex]
    Text("${shown.day.format(DateTimeFormatter.ofPattern("EEE, MMM d"))}: ${weight(shown.kg, metric)}", fontWeight = FontWeight.Medium)
    val left = 40.dp
    fun nearest(x: Float, width: Float, inset: Float) = points.indices.minBy { abs((points[it].day.toEpochDay() - from).toFloat() / span * (width - inset * 1.3f) + inset - x) }
    Canvas(Modifier.fillMaxWidth().height(220.dp).clearAndSetSemantics { contentDescription = "Weight from ${weight(points.first().kg, metric)} to ${weight(points.last().kg, metric)} over $span days" }
        .pointerInput(points) { detectTapGestures { picked = nearest(it.x, size.width.toFloat(), left.toPx()) } }
        .pointerInput(points) { detectHorizontalDragGestures { p, _ -> picked = nearest(p.position.x, size.width.toFloat(), left.toPx()) } }) {
        val inset = left.toPx(); val base = size.height - 24.dp.toPx(); val head = 8.dp.toPx(); val right = size.width - inset * 0.3f
        fun x(w: WeightEntry) = inset + (w.day.toEpochDay() - from).toFloat() / span * (right - inset)
        fun y(value: Double) = (base - (value - bottom) / (top - bottom) * (base - head)).toFloat()
        var t = bottom
        while (t <= top + 0.001) {
            drawLine(c.outlineVariant, Offset(inset, y(t)), Offset(size.width, y(t)), 1.dp.toPx())
            val l = text.measure(t.show(), small); drawText(l, c.onSurfaceVariant, Offset(inset - l.size.width - 8.dp.toPx(), y(t) - l.size.height / 2)); t += step
        }
        val format = DateTimeFormatter.ofPattern(if (span > 300) "MMM yyyy" else "MMM d")
        listOf(points.first(), points.last()).forEachIndexed { i, w -> val l = text.measure(w.day.format(format), small); drawText(l, c.onSurfaceVariant, Offset(if (i == 0) inset else size.width - l.size.width, base + 6.dp.toPx())) }
        if (goal != null) {
            drawLine(c.outline, Offset(inset, y(goal)), Offset(size.width, y(goal)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            val l = text.measure("Goal", small); drawText(l, c.onSurfaceVariant, Offset(inset + 4.dp.toPx(), y(goal) - l.size.height - 2.dp.toPx()))
        }
        val line = Path().apply { points.forEachIndexed { i, w -> if (i == 0) moveTo(x(w), y(v(w.kg))) else lineTo(x(w), y(v(w.kg))) } }
        drawPath(line, c.primary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val at = Offset(x(shown), y(v(shown.kg)))
        if (picked != null) drawLine(c.outline, Offset(at.x, head), Offset(at.x, base), 1.dp.toPx())
        drawCircle(c.surface, 7.dp.toPx(), at); drawCircle(c.primary, 5.dp.toPx(), at)
    }
}

/** Shows what a barcode was read as before anything is added. */
@Composable
internal fun ScannedScreen(m: AppModel, s: Overlay.Scanned) = Page(when { s.food != null -> "Is this it?"; s.problem != null -> "Couldn't look it up"; else -> "Item not found" }) {
    TextButton({ m.overlay = Overlay.Add }, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null); Text("Add food") }
    s.food?.let { f -> Panel {
        Text(f.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(f.perServing.inWords()); Muted("Per ${f.serving}")
    } } ?: Text(s.problem ?: "This barcode isn't in the food databases, or they have no nutrition for it. A photo of the nutrition label works too.")
    Muted("Barcode ${s.code}")
    val wide = Modifier.fillMaxWidth()
    if (s.food != null) Button({ m.useScanned(s.food) }, wide) { Text("Yes, use this") }
    else if (s.problem != null) Button({ m.onBarcode(s.code) }, wide) { Text("Try again") }
    else Button({ m.overlay = Overlay.Scan(ScanMode.PHOTO) }, wide) { Text("Take a photo of the label") }
    OutlinedButton({ m.overlay = Overlay.Scan(ScanMode.BARCODE) }, wide) { Text("Scan again") }
    if (s.food == null) OutlinedButton({ m.openSearch() }, wide) { Text("Search by name") }
}
