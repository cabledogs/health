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

// ---- Today ----

@Composable
fun TodayScreen(m: AppModel) {
    val today = LocalDate.now()
    val speak = rememberSpeech("What did you have?", { m.message = it }) { m.tell(it) }

    Page("MacroTrack") {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton({ m.showDay(m.day.minusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
            Text(when (m.day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> m.day.format(DateTimeFormatter.ofPattern("EEE, MMM d")) },
                style = MaterialTheme.typography.titleMedium)
            IconButton({ m.showDay(m.day.plusDays(1)) }, enabled = m.day < today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
        }

        val target = m.target
        val eaten = m.state.eaten
        if (target == null) {
            Text("${eaten.kcal.toInt()} calories so far", style = MaterialTheme.typography.headlineSmall)
            Muted("${eaten.carbs.toInt()} g carbs, ${eaten.fat.toInt()} g fat, ${eaten.protein.toInt()} g protein")
            Button({ m.tab = Tab.GOALS }) { Text("Build my daily goal") }
        } else {
            val left = target.kcal - eaten.kcal
            Column {
                Text("${abs(left).roundToInt()}", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.SemiBold,
                    color = if (left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Text(if (left < 0) "calories over your goal" else "calories left", style = MaterialTheme.typography.titleMedium)
                Muted("${eaten.kcal.roundToInt()} eaten of ${target.kcal.roundToInt()}" + if (m.state.burned > 0) ", ${m.state.burned.roundToInt()} burned exercising" else "")
            }
            GoalBar("Carbs", eaten.carbs, target.carbs, "g", NutrientColors.carbs)
            GoalBar("Fat", eaten.fat, target.fat, "g", NutrientColors.fat)
            GoalBar("Protein", eaten.protein, target.protein, "g", NutrientColors.protein, overIsBad = false)
        }

        QuickAdd(m)

        Heading(if (m.canTell) "Tell Gemini what you ate" else "Add food")
        OutlinedTextField(m.prompt, { m.prompt = it }, Modifier.fillMaxWidth(), minLines = if (m.canTell) 3 else 1, maxLines = 8,
            placeholder = { Text(if (m.canTell) "I had two scrambled eggs, toast with butter and a large coffee with cream" else "Two eggs and toast") },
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
        }
        m.asking.forEach { a ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Muted("Adding: ${a.text}", Modifier.weight(1f))
                TextButton({ m.stopAsking(a) }) { Text("Stop") }
            }
        }
        m.added?.let { a ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                val total = a.foods.fold(Macros()) { t, f -> t + f.total }
                Text("Added ${a.foods.joinToString { it.name }}: ${total.kcal.roundToInt()} cal", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                TextButton(m::undoAdded) { Text("Undo") }
            }
            if (a.text != null) TextButton(m::keepAdded) { Text("Make this a quick add button") }
            m.brandChoices.forEach { c ->
                Heading("Which ${c.food.name}?")
                Muted("An estimate is logged. Tap the one you had to use its label instead.")
                c.options.forEachIndexed { i, o ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    FoodRow(o.name, "${o.quantity.show()} × ${o.serving}", o.total, Modifier.clickable(onClickLabel = "Use this") { m.chooseBrand(c, o) })
                }
                TextButton({ m.chooseBrand(c, null) }) { Text("Keep the estimate") }
            }
        } ?: Muted(if (m.canTell) "Add photos of labels and say what you had, like \"this wrap and 3 of these\". It goes straight into your diary. Tap a food under Eaten to change it." else "Sign in to your home server under Goals to tell Gemini about whole meals in your own words.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AddButton("Search", Icons.Default.Search, Modifier.weight(1f)) { m.openSearch() }
            AddButton("Barcode", Icons.Default.QrCodeScanner, Modifier.weight(1f)) { m.overlay = Overlay.Scan(ScanMode.BARCODE) }
            AddButton("Photo", Icons.Default.PhotoCamera, Modifier.weight(1f)) { m.overlay = Overlay.Scan(ScanMode.PHOTO) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AddButton("Recipe", Icons.AutoMirrored.Filled.MenuBook, Modifier.weight(1f)) { m.overlay = Overlay.RecipeInput }
            AddButton("Manual", Icons.Default.Edit, Modifier.weight(1f)) { m.addByHand() }
        }

        Heading("Eaten")
        if (m.state.foods.isEmpty()) Muted("Nothing logged yet. Tap the microphone and say what you had.")
        m.state.foods.forEachIndexed { i, f ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FoodRow(f.name, "${f.quantity.show()} × ${f.serving}", f.total, Modifier.clickable(onClickLabel = "Edit") { m.edit(f) }) {
                val quick = m.isQuick(f.name)
                IconButton({ m.toggleQuick(f) }) { Icon(if (quick) Icons.Default.Star else Icons.Default.StarBorder, if (quick) "Remove ${f.name} from Quick add" else "Add ${f.name} to Quick add",
                    tint = if (quick) MaterialTheme.colorScheme.primary else LocalContentColor.current) }
                IconButton({ m.deleteFood(f.id) }) { Icon(Icons.Default.DeleteOutline, "Delete ${f.name}") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickAdd(m: AppModel) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var making by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Heading("Quick add")
        if (m.quick.isNotEmpty()) TextButton({ editing = !editing }) { Text(if (editing) "Done" else "Edit") }
    }
    if (editing && m.quick.isNotEmpty()) m.quick.forEach { q ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "Change") { m.editQuick(q) }.padding(vertical = 8.dp)) { Text(q.name); Muted("${q.total.kcal.roundToInt()} cal. Tap to change.") }
            IconButton({ m.removeQuick(q) }) { Icon(Icons.Default.Close, "Remove ${q.name}") }
        }
    } else {
        if (m.quick.isEmpty()) Muted("Make a button for anything you have a lot. Foods you log on two or more days show up here by themselves.")
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            m.quick.forEach { q ->
                FilledTonalButton({ m.quickAdd(q) }, shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(14.dp, 8.dp)) {
                    Column {
                        val one = q.foods.singleOrNull()
                        Text(if (one != null && one.quantity != 1.0) "${one.quantity.show2()} × ${q.name}" else q.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${q.total.kcal.roundToInt()} cal", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (!making) OutlinedButton({ making = true }, shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(14.dp, 8.dp)) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text("New button") }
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
    }
}

@Composable
private fun AddButton(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier, contentPadding = PaddingValues(4.dp, 14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null); Text(label, maxLines = 1) }
    }

@Composable
private fun FoodRow(name: String, detail: String, t: Macros, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Muted(detail)
            Muted("${t.carbs.roundToInt()} g carbs, ${t.fat.roundToInt()} g fat, ${t.protein.roundToInt()} g protein")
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
        val total = m.drafts.fold(Macros()) { a, f -> a + f.total }
        Text("Total: ${total.kcal.roundToInt()} cal, ${total.carbs.roundToInt()} g carbs, ${total.fat.roundToInt()} g fat, ${total.protein.roundToInt()} g protein",
            style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ m.overlay = null }, Modifier.weight(1f)) { Text("Cancel") }
            Button(m::saveDrafts, Modifier.weight(1f), enabled = m.drafts.isNotEmpty() && m.drafts.all { it.quantity > 0 }) { Text(if (editing) "Save" else "Add to diary") }
        }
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

private fun Double.show2() = if (this == Math.rint(this)) toLong().toString() else String.format(java.util.Locale.US, "%.2f", this).trimEnd('0')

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

        m.restaurant?.let { r ->
            Heading(r.name)
            val unknown = r.results.isEmpty() && !r.fromWeb && r.dish.isNullOrEmpty()
            when {
                unknown -> Text("That restaurant isn't on file. What kind of food do they serve?")
                r.results.isEmpty() && r.fromWeb -> Text("No menu found. Check the spelling or add the city.")
                r.results.isEmpty() -> Text("Nothing called \"${r.dish}\" was found there. Try one word, or leave the dish empty for the whole menu.")
                r.dish == null && r.results.none { it.fits } -> Text("Nothing here fits that budget. These are the closest.")
            }
            if (unknown) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                for (kind in listOf("Mexican", "Chinese", "Italian", "American")) AssistChip({ "${r.name} $kind".let { if (r.dish != null) m.findDishes(it, "") else m.findMeals(it, share) } }, { Text(kind) })
            }
            val links = LocalUriHandler.current
            if (r.results.any { it.food.source == "HealthyFastFood" }) TextButton({ links.openUri("https://healthyfastfood.org") }) { Text("Nutrition data: HealthyFastFood") }
            if (r.results.size > MOST_DISHES) Muted("Showing $MOST_DISHES of ${r.results.size} dishes. Type a dish above to find others.")
            else if (r.dish == "" && r.results.any { it.food.source == "HealthyFastFood" }) Muted("This is only part of the menu. Type a dish above to search all of it.")
            r.results.take(MOST_DISHES).forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column {
                    FoodRow(s.food.name, s.food.serving, s.food.total)
                    s.food.note?.let { Muted(it) }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(when { !r.canJudge -> ""; s.fits && r.dish != null -> "Fits what's left today"; s.fits -> "Fits your budget"; else -> "Over on ${s.over.joinToString(" and ")}" }, style = MaterialTheme.typography.labelLarge,
                            color = if (s.fits) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        TextButton({ m.open(s.food) }) { Text("Add") }
                    }
                }
            }
            if (m.hasServer && !r.fromWeb && r.dish == null) {
                OutlinedButton({ m.findMeals(r.name, share, web = true) }, Modifier.fillMaxWidth()) { Text("Search the web with Gemini") }
                Muted("Works for any restaurant, but probably needs billing turned on for your Gemini key.")
            }
        }
        HorizontalDivider()
        AddWebsite(m, name)
    }
}

private const val MOST_DISHES = 60

@Composable
private fun AddWebsite(m: AppModel, name: String) {
    var site by rememberSaveable { mutableStateOf("") }
    Heading("Add a restaurant's website")
    if (!m.hasServer) { Muted("Your home server reads the website, so sign in to it under Goals first."); return }
    Muted("Your server finds the menu and nutrition on it. Where the restaurant doesn't publish nutrition, Gemini estimates it.")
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
    val estimate = kg?.let { type.burned(minutes.toDoubleOrNull() ?: 0.0, it) } ?: 0.0
    val speak = rememberSpeech("What exercise did you do?", { m.message = it }) { said ->
        val p = ExerciseParser.parse(said)
        if (p == null) m.message = "I didn't catch an exercise in \"$said\". Pick one below."
        else { type = p.exercise; custom = null; minutes = p.minutes?.show().orEmpty(); if (p.minutes == null) m.message = "How many minutes of ${p.exercise.label.lowercase()}?" }
    }

    Page("Exercise") {
        GoalBar("Burned " + if (m.day == LocalDate.now()) "today" else m.day.format(DateTimeFormatter.ofPattern("MMM d")),
            m.state.burned, m.burnGoal.toDouble(), "cal", MaterialTheme.colorScheme.primary, overIsBad = false)
        GoalBar("Active this week", m.state.weekMinutes, m.minutesGoal.toDouble(), "min", NutrientColors.protein, overIsBad = false)

        Heading("Log exercise")
        FilledTonalButton(speak, Modifier.fillMaxWidth()) { Icon(Icons.Default.Mic, null); Spacer(Modifier.width(8.dp)); Text("Say it, like \"ran for 30 minutes\"") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1.5f).padding(top = 8.dp)) {
                OutlinedButton({ menu = true }, Modifier.fillMaxWidth().height(56.dp), shape = MaterialTheme.shapes.extraSmall) {
                    Text(type.label, Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown, "Choose exercise")
                }
                DropdownMenu(menu, { menu = false }) {
                    Exercise.entries.forEach { e -> DropdownMenuItem({ Text(e.label) }, { type = e; custom = null; menu = false }) }
                }
            }
            NumberField("Minutes", minutes, { minutes = it; custom = null }, Modifier.weight(1f))
        }
        NumberField("Calories burned", custom ?: if (kg == null) "" else "${estimate.roundToInt()}", { custom = it }, Modifier.fillMaxWidth())
        Muted(if (kg == null) "Add your weight under Goals to get an estimate, or enter calories from your watch or machine."
            else "Estimated from your weight, on top of what your body burns at rest. Change it if your watch gives a better number.")
        val kcal = custom?.toDoubleOrNull() ?: estimate
        val mins = minutes.toDoubleOrNull() ?: 0.0
        Button({ m.addExercise(type.label, mins, kcal); custom = null }, Modifier.fillMaxWidth(), enabled = mins > 0 && mins <= 1440 && kcal > 0) { Text("Log exercise") }

        if (m.state.exercises.isNotEmpty()) Heading("Logged")
        m.state.exercises.forEach { e ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(e.name, fontWeight = FontWeight.Medium); Muted("${e.minutes.show()} min") }
                Text("${e.kcal.roundToInt()} cal"); IconButton({ m.deleteExercise(e.id) }) { Icon(Icons.Default.DeleteOutline, "Delete ${e.name}") }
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
    }
}

// ---- Goals ----

private const val LB = 0.45359237

@Composable
fun GoalsScreen(m: AppModel) = Page("Goals") {
    val old = m.profile
    fun w(kg: Double?) = kg?.let { (if (m.metric) it else it / LB).show() }.orEmpty()
    // Reload the fields when units change.
    key(m.metric) {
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
        val unit = if (m.metric) "kg" else "lb"

        m.plan?.let { p -> PlanSummary(m, p, old!!) }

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
            m.saveProfile(Profile(sex ?: Sex.UNSPECIFIED, age.toIntOrNull() ?: 0, height, kg(weight), kg(goal), activity, pace))
        }, Modifier.fillMaxWidth(), enabled = listOf(age, weight, goal).all { it.isNotBlank() } && (if (m.metric) cm else feet).isNotBlank()) {
            Text(if (old == null) "Build my goal" else "Update my goal")
        }
        Muted("These are estimates for healthy adults, not medical advice. If you're pregnant, breastfeeding or have a health condition, check with your doctor first.")
    }
    HorizontalDivider()
    Colors(m)
    HorizontalDivider()
    HomeServer(m)
}

@Composable
private fun PlanSummary(m: AppModel, p: Plan, who: Profile) {
    fun wt(kg: Double) = if (m.metric) "${kg.show()} kg" else "${(kg / LB).show()} lb"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${p.target.kcal.roundToInt()} calories a day", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text("${p.target.carbs.roundToInt()} g carbs, ${p.target.fat.roundToInt()} g fat, ${p.target.protein.roundToInt()} g protein", style = MaterialTheme.typography.titleMedium)
        Muted("You'd stay the same weight at about ${p.maintenanceKcal.roundToInt()} calories.")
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
        Muted("Your server sends what you say, photos of food and labels, and restaurant searches to Google Gemini using your key.")
        OutlinedButton(m::signOut) { Text("Sign out") }
        return
    }
    var address by remember { mutableStateOf(m.serverAddress.removeSuffix(":443").ifBlank { "health.hurm.cloud" }) }
    var user by remember { mutableStateOf(m.serverUser) }
    var password by remember { mutableStateOf("") }
    Muted("Your server works out nutrition from photos of food and labels, understands free-form descriptions and searches the web for foods and restaurant menus. It sends those to Google Gemini using your key. Without it, the app uses the data on your phone and Open Food Facts.")
    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Server address") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false))
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    Button({ m.signIn(address, user, password) }, enabled = address.isNotBlank() && user.isNotBlank() && password.isNotBlank()) { Text("Sign in") }
}
