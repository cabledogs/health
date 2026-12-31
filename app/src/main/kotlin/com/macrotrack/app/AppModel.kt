package com.macrotrack.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.macrotrack.core.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/** The ones left out are opened from Today, so the bar has room for a big add button. */
enum class Tab(val label: String, val inBar: Boolean = true) { TODAY("Today"), QUICK("Quick add"), EAT_OUT("Eat out"), GOALS("Setup"), EXERCISE("Exercise", false), WEIGHT("Weight", false), PLAN("Meal planner", false), ROUTINES("Workouts", false), FASTING("Fasting", false), FRIENDS("Friends", false) }

/** A fast food meal being put together. [open] is what hasn't been answered yet. */
data class ComboState(
    val order: ComboOrder, val said: String, val menu: List<Food> = emptyList(), val options: List<Food> = emptyList(), val loading: Boolean = false,
    val main: Food? = null, val side: String? = order.side, val sideSize: Size? = order.sideSize, val drink: String? = order.drink, val drinkSize: Size? = order.drinkSize, val quantity: Double = order.quantity,
    /** Whether this becomes a quick add button instead of a diary entry. */
    val forButton: Boolean = false,
) {
    val sides = if (order.place == null) emptyList() else Combos.sides(menu, order.breakfast)
    private val chosenSide = sides.firstOrNull { it.name == side }
    val sideSizes = chosenSide?.sizes?.keys?.filterNotNull().orEmpty()
    val sideFood = chosenSide?.sizes?.let { it[sideSize] ?: it[null] }
    val drinkFood = drink?.let { d -> drinkSize?.let { Combos.drink(d, it) } }
    val foods = listOfNotNull(main, sideFood, drinkFood?.takeIf { it.perServing.kcal > 0 }).map { it.copy(quantity = quantity) }
    val open = listOfNotNull("dish".takeIf { main == null }, "side".takeIf { side == null || side != Combos.NONE && sideFood == null }, "drink".takeIf { drink == null }, "drink size".takeIf { drink != null && drink != Combos.NONE && drinkSize == null })
}
/** Real products that could be the [food] logged as entry [id]. */
data class BrandChoice(val id: Long, val day: LocalDate, val food: Food, val options: List<Food>)
data class Asking(val text: String, val day: LocalDate, val photos: List<Bitmap> = emptyList(), val meal: Meal = Meal.SNACKS)
/** Foods the prompt or a quick add button just added, so they can be taken back. [text] is what was said. */
data class Added(val day: LocalDate, val foods: List<Food>, val ids: List<Long>, val text: String? = null)

/** A quick add button that was tapped, and the diary entries it made. */
data class Picked(val item: QuickItem, val ids: List<Long>)

/** ATTACH takes a photo to send along with the prompt. */
enum class ScanMode { BARCODE, PHOTO, ATTACH }

sealed interface Overlay {
    data class Scan(val mode: ScanMode) : Overlay
    data object Search : Overlay
    /** Every way to add food, opened by the + button. */
    data object Add : Overlay
    data object Combo : Overlay
    data object RecipeInput : Overlay
    /** [editing] is the id of an entry already in the diary. */
    /** What a barcode turned out to be. [food] is null when it couldn't be found, and [problem] says why the lookup itself failed. */
    data class Scanned(val code: String, val food: Food?, val problem: String? = null) : Overlay
    data class Review(val editing: Long? = null) : Overlay
    /** Checks the drafts before they become a quick add button. [old] is the name of the button being changed. */
    data class QuickReview(val old: String? = null) : Overlay
}

data class DayState(val foods: List<FoodEntry> = emptyList(), val exercises: List<ExerciseEntry> = emptyList(), val weekMinutes: Double = 0.0) {
    val eaten get() = foods.fold(Macros()) { a, f -> a + f.total }
    val burned get() = exercises.sumOf { it.kcal }
}

/** Common foods come from the phone; products from Open Food Facts or the server's web search. */
data class SearchState(val text: String, val past: List<Food>, val common: List<Food>, val products: List<Food>, val problem: String? = null, val webSearched: Boolean = false,
    /** Whether products were asked for yet, and whether they're still on their way. */
    val asked: Boolean = false, val loading: Boolean = false)

/** With [dish] set, these are menu items the user looked up. Otherwise they're suggestions that fit. */
data class RestaurantState(val name: String, val results: List<Suggestion>, val fromWeb: Boolean = false, val dish: String? = null, val canJudge: Boolean = true,
    /** Main dishes that fit as a whole meal, and whether dishes here can be had as one. */
    val combos: List<Suggestion> = emptyList(), val hasCombos: Boolean = false,
    /** News about a menu that the server reads from the restaurant's website. */
    val menu: MenuInfo? = null, val budget: Macros? = null) {
    /** Nothing is known about this place, so the user is asked what they serve. */
    val unknown get() = menu == null && results.isEmpty() && !fromWeb && dish.isNullOrEmpty()
}

data class SiteToOpen(val name: String, val link: String)

const val MAX_PHOTOS = 4
private const val MAX_QUICK = 20

class AppModel(app: Application) : AndroidViewModel(app) {
    private val diary = Store(app)
    private val prefs = Prefs(app)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val database = FoodDatabase(http)
    private val server = ServerClient(http, { serverAddress }, { serverToken })

    var tab by mutableStateOf(Tab.TODAY)
    var overlay by mutableStateOf<Overlay?>(null)
    var day by mutableStateOf(LocalDate.now()); private set
    private var today = LocalDate.now()
    var state by mutableStateOf(DayState()); private set
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    val drafts = mutableStateListOf<Food>()
    var search by mutableStateOf<SearchState?>(null); private set
    var restaurant by mutableStateOf<RestaurantState?>(null); private set

    var profile by mutableStateOf(prefs.profile); private set
    var plan by mutableStateOf(prefs.profile?.let { runCatching { GoalCalculator.plan(it, prefs.measured) }.getOrNull() }); private set
    /** Food, exercise and weight by day, oldest first. */
    var days by mutableStateOf(emptyList<DayLog>()); private set
    var measured by mutableStateOf<Measured?>(null); private set
    var usesMeasured by mutableStateOf(prefs.measured != null); private set
    private var advised by mutableStateOf(prefs.advised)
    /** Every weigh-in, oldest first. */
    var weights by mutableStateOf(emptyList<WeightEntry>()); private set
    var startWeight by mutableStateOf<Double?>(null); private set
    var metric by mutableStateOf(prefs.metric); private set
    var accent by mutableStateOf(prefs.accent); private set
    var brightness by mutableStateOf(prefs.brightness); private set
    var burnGoal by mutableStateOf(prefs.burnGoal); private set
    var minutesGoal by mutableStateOf(prefs.minutesGoal); private set
    var eatBack by mutableStateOf(prefs.eatBack); private set
    var serverAddress by mutableStateOf(prefs.serverAddress); private set
    var serverUser by mutableStateOf(prefs.serverUser); private set
    private var serverToken by mutableStateOf(prefs.serverToken)

    private var job: Job? = null

    /** Buttons that add something in one tap: first the ones the user made, then what they log most. */
    var quick by mutableStateOf(emptyList<QuickItem>()); private set
    private var quickMade: List<QuickItem> get() = prefs.quick; set(v) { prefs.quick = v }
    var quickName by mutableStateOf("")

    val hasServer get() = serverAddress.isNotBlank() && serverToken.isNotBlank()

    val planner = Planner(this, prefs)
    val training = Training(this, prefs)
    val friends = Friends(this, prefs, viewModelScope) { server.friends(it) }

    /** Today's targets, raised in proportion when the user eats back exercise calories. */
    val target: Macros? get() = plan?.target?.let { if (eatBack && it.kcal > 0) it * ((it.kcal + state.burned) / it.kcal) else it }
    val remaining: Macros? get() = target?.let { it - state.eaten }

    fun refresh() {
        val shown = day
        viewModelScope.launch {
            val (kept, unwanted) = quickMade to prefs.notQuick
            val regular = withContext(Dispatchers.IO) { diary.regulars(LocalDate.now().minusDays(60), 30) }
                .filter { f -> f.name.lowercase() !in unwanted && kept.none { q -> q.name.equals(f.name, true) || q.foods.any { it.name.equals(f.name, true) } } }.map { QuickItem(it.name, listOf(it)) }
            quick = kept + regular.take((MAX_QUICK - kept.size).coerceAtLeast(0))
            val (s, w) = withContext(Dispatchers.IO) {
                val monday = shown.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                DayState(diary.foods(shown), diary.exercises(shown, shown), diary.exercises(monday, monday.plusDays(6)).sumOf { it.minutes }) to diary.firstWeight()
            }
            if (shown == day) { state = s; startWeight = w }
            fasts = withContext(Dispatchers.IO) { diary.fasts() }
            lastAte = withContext(Dispatchers.IO) { diary.lastAte() }
            training.last = withContext(Dispatchers.IO) { diary.workouts().asReversed().flatMap { it.sets }.associateBy { it.move } }
            weights = withContext(Dispatchers.IO) { diary.weights() }
            days = withContext(Dispatchers.IO) { diary.days(LocalDate.now().minusDays(60)) }
            measured = profile?.let { Measured.from(days, it, LocalDate.now().toEpochDay(), eatBack) }
        }
    }

    // ---- Backup ----

    /** A backup that was opened and waits for a yes. */
    var backupToRestore by mutableStateOf<BackupFile?>(null)

    fun saveBackup(open: () -> java.io.OutputStream?) { viewModelScope.launch {
        message = runCatching { withContext(Dispatchers.IO) { val data = Backup.write(diary, prefs); (open() ?: throw IOException()).use { it.write(data) } } }.fold({ "Backup saved" }, { "The backup couldn't be saved there. Try another folder." })
    } }

    fun openBackup(open: () -> java.io.InputStream?) { viewModelScope.launch {
        runCatching { withContext(Dispatchers.IO) { (open() ?: throw IOException("That file couldn't be opened.")).use(Backup::read) } }.onSuccess { backupToRestore = it }.onFailure { message = it.message ?: "That file couldn't be opened." }
    } }

    /** [done] starts the app's screens over, since nearly everything on them has changed. */
    fun restoreBackup(done: () -> Unit) {
        val file = backupToRestore ?: return
        backupToRestore = null
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { Backup.restore(file, diary, prefs) } }.onSuccess { done() }.onFailure { message = "That backup is damaged. Nothing was changed." }
        }
    }

    /** Rolls over to the new day when the app is reopened after midnight. */
    fun onResume() {
        val now = LocalDate.now()
        if (now != today) { if (day == today) day = now; today = now; refresh() }
        syncHealth(); friends.check()
    }

    init { viewModelScope.launch(Dispatchers.Default) { LocalFoods.warmUp() } }

    fun showDay(d: LocalDate) { if (!d.isAfter(LocalDate.now())) { day = d; picked = emptyList(); forgetAdded(); refresh() } }

    // ---- Adding food ----

    /** The meal picked for what's added next. Without one, the time of day decides. */
    var meal by mutableStateOf<Meal?>(null)
    val mealNow get() = meal ?: Meal.at(LocalTime.now())

    fun openAdd(m: Meal? = null) { meal = m; overlay = Overlay.Add }
    /** Moves between the tabs, forgetting half-made choices. */
    fun go(t: Tab) { meal = null; tab = t; picked = emptyList() }

    /** What's typed in the prompt. It comes back when something goes wrong, so it can be sent again. */
    var prompt by mutableStateOf("")
    /** Photos going along with the prompt, such as the label of "this wrap". */
    val photos = mutableStateListOf<Bitmap>()
    var added by mutableStateOf<Added?>(null); private set
    /** Meals still being worked out. The app stays usable meanwhile. */
    val asking = mutableStateListOf<Asking>()
    val brandChoices = mutableStateListOf<BrandChoice>()
    internal var findBarcode: (String) -> Food? = { database.barcode(it) }
    internal var findProducts: (String) -> List<Food> = { database.search(it) }
    private val askJobs = HashMap<Asking, Job>()
    /** Replaced in tests. */
    internal var askGemini: (suspend (String, List<Bitmap>) -> List<Food>)? = null
    val canTell get() = hasServer || askGemini != null

    /** Adds whatever [text] says was eaten straight to the diary. Without a server it can't be trusted that far, so the foods are shown first. */
    fun tell(text: String) {
        if (text.isBlank() && photos.isEmpty()) return
        prompt = text
        if (!canTell || photos.isEmpty() && RecipeReader.findLink(text) != null) { prompt = ""; return lookUp(text) }
        if (photos.isEmpty()) Combos.find(text)?.let { prompt = ""; return startCombo(it, text) }
        if (overlay == Overlay.Add) { overlay = null; tab = Tab.TODAY }
        val one = Asking(text.trim().ifEmpty { "One serving of what's in the photo" }, day, photos.toList(), Meal.saidIn(text) ?: mealNow)
        if (one in asking) return
        forgetAdded(); prompt = ""; photos.clear(); asking += one
        askJobs[one] = viewModelScope.launch {
            var problem: String? = null
            try {
                // Meals made only of everyday foods don't have to wait for the server.
                val known = if (one.photos.isNotEmpty()) emptyList() else withContext(Dispatchers.Default) { MealParser.parse(text).map { LocalFoods.sure(it) } }
                val foods = if (known.isNotEmpty() && known.all { it != null }) known.filterNotNull()
                    else askGemini?.invoke(one.text, one.photos) ?: askServer(one)
                if (foods.isEmpty()) problem = "I didn't find any food in that. Try saying it another way."
                else {
                    val named = foods.map { it.copy(name = it.name.trim().ifBlank { "Food" }) }
                    val ids = withContext(Dispatchers.IO) { named.map { diary.saveFood(one.day, it, meal = one.meal) } }
                    brandChoices.clear()
                    added = Added(one.day, named, ids, one.text); ate(one.day, named)
                    refresh()
                    named.zip(ids).filter { it.first.brandSearch != null }.take(4).forEach { (f, id) -> offerBrands(one.day, f, id) }
                }
            }
            catch (e: CancellationException) { throw e }
            catch (e: ServerDownException) { problem = "Your server didn't answer. Try again shortly." }
            catch (e: LookupException) { problem = e.message }
            catch (e: Exception) { problem = "Something went wrong. Try again." }
            finally { asking -= one; askJobs -= one }
            if (problem != null) { message = problem; putBack(one) }
        }
    }

    private fun forgetAdded() { added = null; brandChoices.clear() }

    fun stopAsking(a: Asking) { askJobs.remove(a)?.cancel(); asking -= a; putBack(a) }

    private fun putBack(a: Asking) { if (prompt.isBlank() && photos.isEmpty()) { prompt = a.text; photos += a.photos } }

    private suspend fun askServer(a: Asking): List<Food> {
        // Clear labels are read here first, because their small print is the hardest part for the AI.
        val labels = a.photos.mapIndexedNotNull { i, p -> runCatching { LabelParser.read(readText(p)) }.getOrNull()?.takeIf { it.sure }?.let { "Label in photo ${i + 1}: ${it.inWords()}." } }
        val jpegs = withContext(Dispatchers.Default) { a.photos.map { it.jpegBase64() } }
        return withContext(Dispatchers.IO) { server.describeMeal((listOf(a.text) + labels).joinToString("\n"), jpegs) }
    }

    fun attach(photo: Bitmap) { overlay = Overlay.Add; if (photos.size < MAX_PHOTOS) photos += photo }

    /** Pictures picked from the phone's gallery. */
    fun attach(picked: List<android.net.Uri>) {
        viewModelScope.launch {
            val opened = withContext(Dispatchers.IO) { picked.take(MAX_PHOTOS).mapNotNull { uri -> runCatching {
                val files = getApplication<Application>().contentResolver
                if (android.os.Build.VERSION.SDK_INT < 28) files.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 })!! }
                else ImageDecoder.decodeBitmap(ImageDecoder.createSource(files, uri)) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val scale = 2600f / maxOf(info.size.width, info.size.height)
                    if (scale < 1) d.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                }
            }.getOrNull() } }
            if (opened.size < picked.size.coerceAtMost(MAX_PHOTOS)) message = "One of those pictures couldn't be opened."
            photos += opened.take(MAX_PHOTOS - photos.size)
        }
    }

    /** The estimate is already logged, so this is only an offer: when it finds nothing, nothing is shown. */
    private fun offerBrands(on: LocalDate, food: Food, id: Long) {
        viewModelScope.launch {
            suspend fun find() = withContext(Dispatchers.IO) { runCatching { Brands.options(food, findProducts(food.brandSearch!!)) } }
            // The product database is often busy for a few seconds.
            val found = find().getOrElse { delay(4000); find().getOrDefault(emptyList()) }
            // The food may have been taken back or deleted meanwhile.
            if (found.isNotEmpty() && added?.ids?.contains(id) == true) brandChoices += BrandChoice(id, on, food, found)
        }
    }

    /** Replaces the estimate with [option], or keeps it when that's null. */
    fun chooseBrand(c: BrandChoice, option: Food?) {
        brandChoices -= c
        if (option == null) return
        added = added?.let { a -> a.copy(foods = a.foods.mapIndexed { i, f -> if (a.ids[i] == c.id) option else f }) }
        change { diary.saveFood(c.day, option, c.id) }
    }

    fun undoAdded() { val a = added ?: return; forgetAdded(); planner.forget(a.ids); change { a.ids.forEach { diary.delete("food", it) } } }

    // ---- Quick add ----

    fun quickAdd(q: QuickItem) {
        val on = day; val at = mealNow
        viewModelScope.launch {
            val ids = withContext(Dispatchers.IO) { q.foods.map { diary.saveFood(on, it, meal = at) } }
            picked = picked + Picked(q, ids); showPicked(on); ate(on, q.foods)
            refresh()
        }
    }

    /** What was tapped on the Quick add page since it was opened. It's already in the diary, so leaving without Finish loses nothing. */
    var picked by mutableStateOf(emptyList<Picked>()); private set
    private fun showPicked(on: LocalDate) { forgetAdded(); if (picked.isNotEmpty()) added = Added(on, picked.flatMap { it.item.foods }, picked.flatMap { it.ids }) }
    fun undoPicked() {
        val last = picked.lastOrNull() ?: return
        picked = picked.dropLast(1); showPicked(day); planner.forget(last.ids)
        change { last.ids.forEach { diary.delete("food", it) } }
    }
    /** Back to the day, where a card at the top shows what was added. */
    fun finishPicking() {
        val n = picked.size; val kcal = picked.sumOf { it.item.total.kcal }.roundToInt()
        go(Tab.TODAY); message = "Added $n ${if (n == 1) "item" else "items"}, $kcal cal"
    }

    fun isQuick(name: String) = quick.any { it.name.equals(name, true) }

    /** The star beside a food in the diary. */
    fun toggleQuick(e: FoodEntry) {
        val old = quick.firstOrNull { it.name.equals(e.name, true) }
        if (old != null) { removeQuick(old); message = "Removed from Quick add" }
        else { keepQuick(QuickItem(e.name, listOf(Food(e.name, e.serving, e.perServing, e.quantity, e.source))), null); message = "Added to Quick add" }
    }

    fun removeQuick(q: QuickItem) {
        quickMade = quickMade.filterNot { it.name.equals(q.name, true) }
        // Otherwise it would come straight back as something eaten often.
        prefs.notQuick += q.name.lowercase()
        refresh()
    }

    private fun keepQuick(q: QuickItem, old: String?) {
        val same = quickMade.indexOfFirst { it.name.equals(old ?: q.name, true) }
        val others = quickMade.filterIndexed { i, it -> i != same && !it.name.equals(q.name, true) }
        quickMade = others.toMutableList().apply { add(if (same < 0) size else minOf(same, size), q) }
        prefs.notQuick = prefs.notQuick - q.name.lowercase() + listOfNotNull(old?.lowercase()?.takeIf { it != q.name.lowercase() })
        refresh()
    }

    /** Works out [text], such as "coffee with a splash of half and half", and shows it before it becomes a button. */
    fun newQuick(text: String) {
        if (text.isBlank()) return
        Combos.find(text)?.let { return startCombo(it, text, forButton = true) }
        run("Working that out") {
            val items = MealParser.parse(text)
            val known = withContext(Dispatchers.Default) { items.map { LocalFoods.sure(it) } }
            val foods = if (known.isNotEmpty() && null !in known) known.filterNotNull()
                else askGemini?.invoke(text, emptyList()) ?: viaServer { describeMeal(text) } ?: withContext(Dispatchers.Default) { items.mapNotNull { LocalFoods.lookup(it) } }
            if (foods.isEmpty()) message = "I couldn't work that out. Try saying it another way, or log it once and tap its star."
            else reviewQuick(QuickItem(shortName(text), foods), null)
        }
    }

    fun editQuick(q: QuickItem) = reviewQuick(q, q.name)
    /** Makes one button from everything the prompt just added. */
    fun keepAdded() { added?.let { a -> reviewQuick(QuickItem(shortName(a.text ?: a.foods.joinToString { it.name }), a.foods), null) } }

    private fun reviewQuick(q: QuickItem, old: String?) { drafts.clear(); drafts += q.foods; quickName = q.name; overlay = Overlay.QuickReview(old) }

    fun saveQuick() {
        val old = (overlay as? Overlay.QuickReview ?: return).old
        val foods = drafts.map { it.copy(name = it.name.trim().ifBlank { "Food" }, note = null, brandSearch = null) }
        keepQuick(QuickItem(quickName.trim().ifBlank { foods.joinToString { it.name } }, foods), old)
        overlay = null; tab = Tab.QUICK; message = "Saved to Quick add"
    }

    private fun shortName(text: String) = text.trim().replace(Regex("^(?:for (?:breakfast|lunch|dinner)[, ]+)?(?:i (?:just )?(?:had|ate|drank)|i've had) (?:an? )?", RegexOption.IGNORE_CASE), "")
        .trimEnd('.', ' ').replaceFirstChar { it.uppercase() }.let { if (it.length > 45) it.take(44).trimEnd() + "…" else it }

    fun lookUp(text: String) {
        if (text.isBlank()) return
        if (RecipeReader.findLink(text) != null) return addRecipe(text)
        Meal.saidIn(text)?.let { meal = it }
        Combos.find(text)?.let { return startCombo(it, text) }
        run("Looking that up") {
            // Everyday foods are on the phone, so only meals with something unusual need the server.
            val known = withContext(Dispatchers.Default) { MealParser.parse(text).map { LocalFoods.sure(it) } }
            if (known.isNotEmpty() && known.all { it != null }) { review(known.filterNotNull(), ""); return@run }
            viaServer { describeMeal(text) }?.let { if (it.isEmpty()) findByName(text) else review(it, ""); return@run }
            val items = MealParser.parse(text)
            val found = withContext(Dispatchers.Default) { items.map { it to LocalFoods.lookup(it) } }
            val missed = found.filter { it.second == null }.map { it.first.food }
            // Brands aren't in the phone's own list, so a miss goes to the product search.
            if (missed.size == found.size) { findByName(missed.singleOrNull() ?: text); return@run }
            review(found.mapNotNull { it.second }, "")
            if (missed.isNotEmpty()) message = "Nothing found for ${missed.joinToString()}. Use Search to add it."
        }
    }

    // ---- Search by name ----

    var searchText by mutableStateOf(""); private set
    private var searchJob: Job? = null

    fun openSearch() { overlay = Overlay.Search; typeSearch("") }

    /** The phone's own foods, shown while typing. */
    fun typeSearch(text: String) {
        searchText = text
        searchJob?.cancel()
        searchJob = viewModelScope.launch { delay(80); search = onPhone(text.trim()) }
    }

    fun searchFor(text: String) { if (text.isNotBlank()) findByName(text.trim()) }

    private suspend fun onPhone(text: String): SearchState {
        val past = withContext(Dispatchers.IO) { diary.pastFoods(text) }
        return SearchState(text, past, if (text.isEmpty()) emptyList() else withContext(Dispatchers.Default) { LocalFoods.search(text) }, emptyList())
    }

    /** Shows what the phone has at once, and adds products when they arrive. */
    private fun findByName(text: String) {
        searchText = text
        searchJob?.cancel()
        // Opened now, not when results arrive, because by then a food may have been picked.
        if (overlay != Overlay.Search) { search = null; overlay = Overlay.Search }
        searchJob = viewModelScope.launch {
            val first = onPhone(text).copy(asked = true, loading = true)
            search = first
            val products = withContext(Dispatchers.IO) { runCatching { database.search(text) } }
            search = first.copy(products = products.getOrDefault(emptyList()), problem = products.exceptionOrNull()?.let { it.message ?: "Something went wrong. Try again." }, loading = false)
        }
    }

    fun searchWeb() {
        val s = search ?: return
        run("Searching the web") {
            val found = viaServer { product(s.text) } ?: return@run
            if (found.isEmpty()) message = "The web search found no published nutrition for that."
            if (search?.text == s.text) search = search!!.copy(products = found + search!!.products, webSearched = true)
        }
    }

    // ---- Recipes ----

    /** Takes a link, text shared from a browser, or a pasted recipe. */
    fun addRecipe(input: String) {
        if (input.isBlank()) return
        val link = RecipeReader.findLink(input)
        // A pasted recipe can mention a link, so only short text counts as sharing one.
        val page = link != null && input.length < link.length + 200
        run(if (page) "Opening the recipe" else "Working out the recipe") {
            workOut(if (page) withContext(Dispatchers.IO) { RecipeReader.fetch(http, link!!) } else null, input)
        }
    }

    /** Takes the page's own nutrition, or has the server estimate it. */
    fun useRecipe(r: Recipe) = run("Working out the recipe") { workOut(r, "") }
    private suspend fun workOut(recipe: Recipe?, input: String) {
            recipe?.published()?.let { return review(listOf(it), "") }
            if (recipe != null) busy = "Working out the recipe"
            if (!hasServer) {
                message = if (recipe != null) "That page doesn't list its nutrition. Sign in to your home server under Goals to have it worked out." else "Sign in to your home server under Goals to work out a pasted recipe."
                return
            }
            try { review(withContext(Dispatchers.IO) { server.recipe((recipe?.asText() ?: input).take(RecipeReader.MAX_TEXT)) }, "I couldn't find a recipe there. Copy its ingredients and paste them instead.") }
            catch (e: ServerDownException) { message = "Your server didn't answer, so the recipe couldn't be worked out." }
    }

    fun onShared(text: String) { tab = Tab.TODAY; overlay = Overlay.RecipeInput; addRecipe(text) }

    fun onBarcode(code: String) {
        overlay = null
        run("Finding product") {
            overlay = try { Overlay.Scanned(code, withContext(Dispatchers.IO) { findBarcode(code) }) } catch (e: LookupException) { Overlay.Scanned(code, null, e.message) }
        }
    }

    fun useScanned(f: Food) = review(listOf(f), "")

    /** A label the camera read by itself. */
    fun onLabel(r: LabelResult) { overlay = null; review(listOf(r.food()), "") }

    private fun LabelResult.food() = Food("", serving, macros, source = "Nutrition label", note = when {
        missing.isNotEmpty() -> "Couldn't read ${missing.joinToString()}. Fill that in from the label."
        warning != null -> warning
        else -> "Read from the label. Check the numbers and add a name."
    })

    fun onPhoto(photo: Bitmap) {
        overlay = null
        run("Reading the photo") {
            // A clear label is read on the phone in a moment. Anything else goes to the server.
            val label = runCatching { withContext(Dispatchers.Default) { LabelParser.read(readText(photo)) } }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (label?.sure == true) { review(listOf(label.food()), ""); return@run }
            val usable = label?.takeIf { it.missing.size <= 1 }
            var problem: String? = null
            if (hasServer) {
                busy = "Asking your server about the photo"
                val jpeg = withContext(Dispatchers.Default) { photo.jpegBase64() }
                try {
                    val found = withContext(Dispatchers.IO) { server.readPhoto(jpeg) }
                    if (found.isNotEmpty()) return@run review(found, "")
                } catch (e: ServerDownException) { problem = "Your server didn't answer." }
                catch (e: LookupException) { problem = e.message }
            }
            if (usable != null) { review(listOf(usable.food()), ""); return@run }
            message = if (problem != null) "$problem The phone couldn't find a clear nutrition label in that photo either."
                else if (!hasServer) "I couldn't find a clear nutrition label in that photo. To get nutrition from pictures of food, sign in to your home server under Goals."
                else "I couldn't see any food or a clear nutrition label in that photo. Try again, closer and with more light."
        }
    }

        /** When the food being checked was eaten. Null leaves it at now, or at what an entry already says. */
    var eatenAt by mutableStateOf<LocalTime?>(null)
    private fun moment(on: LocalDate) = eatenAt?.let { on.atTime(it).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli().let { t -> if (on == LocalDate.now()) minOf(t, System.currentTimeMillis()) else t } }

    fun addByHand() = open(Food("", "1 serving", Macros(), source = "Added by hand"))
    fun edit(e: FoodEntry) { meal = e.meal; open(Food(e.name, e.serving, e.perServing, e.quantity, e.source), e.id) }
    fun open(f: Food, id: Long? = null) { eatenAt = null; drafts.clear(); drafts += f; overlay = Overlay.Review(id) }

    private fun review(foods: List<Food>, ifEmpty: String) {
        if (foods.isEmpty()) { message = ifEmpty; return }
        eatenAt = null; drafts.clear(); drafts += foods; overlay = Overlay.Review()
    }

    fun saveDrafts() {
        val id = (overlay as? Overlay.Review)?.editing
        val foods = drafts.map { it.copy(name = it.name.trim().ifBlank { "Food" }) }
        val on = day; val at = if (id == null) mealNow else meal; val time = moment(on)
        forgetAdded(); overlay = null; tab = Tab.TODAY; meal = null
        if (id == null) ate(on, foods)
        viewModelScope.launch { withContext(Dispatchers.IO) { foods.forEach { if (time == null) diary.saveFood(on, it, id, at) else diary.saveFood(on, it, id, at, time) } }; refresh() }
    }

    fun deleteFood(id: Long) { forgetAdded(); planner.forget(listOf(id)); if (overlay is Overlay.Review) overlay = null; change { diary.delete("food", id) } }

    /** One tap logs a planned meal as one entry. */
    internal fun logPlanned(p: PlannedMeal, saved: (Long) -> Unit) {
        val on = LocalDate.ofEpochDay(p.day)
        if (on.isAfter(LocalDate.now())) { message = "That meal is planned for later."; return }
        val f = Food(p.idea.name, "1 serving", p.idea.total, p.servings, p.idea.page?.let { "Recipe from ${it.site}" } ?: "Meal plan, from USDA's numbers")
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) { diary.saveFood(on, f, meal = Meal.entries[p.meal]) }
            saved(id); forgetAdded(); added = Added(on, listOf(f), listOf(id)); ate(on, listOf(f))
            refresh()
        }
    }

    // ---- Exercise ----

    internal fun logWorkout(w: Workout, minutes: Double, kcal: Double) {
        message = "Logged ${w.routine.name}: ${minutes.toInt()} minutes, about ${kcal.toInt()} calories"
        val on = java.time.Instant.ofEpochMilli(w.start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        change { diary.saveExercise(on, w.routine.name, minutes, kcal, w.start); diary.saveWorkout(w, w.start + (minutes * 60_000).toLong()) }
    }

    // ---- Watches and scales ----

    /** Replaced in tests. */
    internal var health: HealthLink = HealthConnect(app)
    /** Explains how health data is used, which Android lets people ask for. */
    var showHealthUse by mutableStateOf(false)
    var healthOn by mutableStateOf(prefs.health); private set
    var steps by mutableStateOf<Long?>(null); private set
    /** When the watch and scale were last read. */
    var healthRead by mutableStateOf<Long?>(null); private set
    private var healthJob: Job? = null

    /** The user answered Android's question about what may be read. */
    fun healthAnswered(granted: Set<String>) {
        if (granted.isEmpty()) { message = "Nothing was allowed, so nothing is read. You can change that in Health Connect's settings."; return }
        healthOn = true; prefs.health = true; syncHealth(told = true)
    }
    fun stopHealth() { healthJob?.cancel(); healthOn = false; prefs.health = false; steps = null; healthRead = null }

    /** Reads the last two weeks, since watches often hand over their numbers late. */
    fun syncHealth(told: Boolean = false) {
        if (!healthOn || healthJob?.isActive == true) return
        healthJob = viewModelScope.launch {
            try {
                if (health.status != HealthLink.Status.READY || withContext(Dispatchers.IO) { health.allowed() }.isEmpty()) { if (told) message = "Health Connect isn't sharing anything. Tap Choose what's shared."; return@launch }
                val news = withContext(Dispatchers.IO) { health.read(LocalDate.now().minusDays(13).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()) }
                val kg = profile?.weightKg ?: 80.0; val skipped = prefs.healthSkipped
                val (moved, weighed) = withContext(Dispatchers.IO) { diary.addWorkouts(news.workouts, kg, skipped) to diary.addWeights(news.weights, skipped) }
                steps = news.steps; healthRead = System.currentTimeMillis()
                if (weighed) weightChange {} else if (moved) refresh()
                if (told) message = if (news.workouts.isEmpty() && news.weights.isEmpty()) "Connected, but there are no workouts or weigh-ins from the last two weeks. Check that your watch or scale app shares with Health Connect." else "Up to date"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (told) message = "Health Connect couldn't be read. Try again." }
        }
    }


    fun addExercise(name: String, minutes: Double, kcal: Double) { val on = day; change { diary.saveExercise(on, name, minutes, kcal) } }
    fun deleteExercise(e: ExerciseEntry) { e.source?.let { prefs.healthSkipped += it }; change { diary.delete("exercise", e.id) } }
    fun setActivityGoals(burn: Int, minutes: Int) { burnGoal = burn; prefs.burnGoal = burn; minutesGoal = minutes; prefs.minutesGoal = minutes }
    fun changeEatBack(v: Boolean) { eatBack = v; prefs.eatBack = v; refresh() }

    // ---- Goals and settings ----

    fun saveProfile(p: Profile) {
        GoalCalculator.validate(p)?.let { message = it; return }
        // Changing only an age or a goal isn't weighing in.
        val weighed = profile?.weightKg?.let { kotlin.math.abs(it - p.weightKg) > 0.05 } != false
        useProfile(p)
        change { if (weighed) diary.saveWeight(LocalDate.now(), p.weightKg) }
    }

    fun planFor(p: Profile) = runCatching { GoalCalculator.plan(p, prefs.measured) }.getOrNull()
    fun changeDiet(d: Diet) { profile?.let { useProfile(it.copy(diet = d)) } }

    private fun useProfile(p: Profile) { profile = p; prefs.profile = p; plan = GoalCalculator.plan(p, prefs.measured) }

    // ---- Weight ----

    /** Saves the weight for the day shown. The daily goal follows the newest one. */
    fun logWeight(kg: Double) {
        if (kg !in 30.0..320.0) { message = "Check that weight."; return }
        val on = day
        weightChange { diary.saveWeight(on, kg) }
    }

    fun deleteWeight(w: WeightEntry) { if (w.fromScale) prefs.healthSkipped += weightKey(w.day); weightChange { diary.deleteWeight(w.day) } }

    /** A better goal, once the diary shows the present one is off. Offered at most once a week. */
    val advice: Pair<Measured, Plan>? get() {
        val p = profile ?: return null; val now = plan ?: return null
        val seen = measured?.takeIf { it.matters(now.maintenanceKcal) && LocalDate.now().toEpochDay() - advised >= 7 } ?: return null
        return seen to GoalCalculator.plan(p, seen.kcal)
    }
    fun takeAdvice() { val a = advice ?: return; prefs.measured = a.first.kcal; usesMeasured = true; answered(); useProfile(profile!!); message = "Your goal is now ${a.second.target.kcal.toInt()} calories a day" }
    fun skipAdvice() = answered()
    private fun answered() { advised = LocalDate.now().toEpochDay(); prefs.advised = advised }
    /** Goes back to the formula. */
    fun forgetMeasured() { prefs.measured = null; usesMeasured = false; answered(); profile?.let(::useProfile) }

    private fun weightChange(block: () -> Unit) { viewModelScope.launch {
        val newest = withContext(Dispatchers.IO) { block(); diary.weights().lastOrNull() }
        val p = profile
        if (newest != null && p != null) p.copy(weightKg = newest.kg).let { if (GoalCalculator.validate(it) == null) useProfile(it) }
        refresh()
    } }

    fun changeAccent(v: Accent) { accent = v; prefs.accent = v }
    fun changeBrightness(v: Brightness) { brightness = v; prefs.brightness = v }
    fun changeMetric(v: Boolean) { metric = v; prefs.metric = v }

    fun signIn(typed: String, username: String, password: String) {
        if (ServerClient.parseAddress(typed)?.isHttps != true) { message = "Enter your server's DNS name, like health.hurm.cloud."; return }
        run("Signing in") {
            try {
                val s = withContext(Dispatchers.IO) { ServerClient.login(http, typed, username, password) }
                message = if (store(s.address, username.trim(), s.token)) "Signed in" else "This phone's secure storage isn't available, so the sign-in wasn't saved."
            } catch (e: ServerDownException) { message = "The server didn't answer. Check that it's running and that Nginx Proxy Manager points to port 1987." }
        }
    }

    fun signOut() {
        val old = ServerClient(http, serverAddress.let { a -> { a } }, serverToken.let { t -> { t } })
        store(serverAddress, serverUser, "")
        // Best effort: the phone forgets the sign-in either way.
        viewModelScope.launch(Dispatchers.IO) { runCatching { old.logout() } }
    }

    private fun store(address: String, user: String, token: String): Boolean = runCatching {
        prefs.serverToken = token; prefs.serverAddress = address; prefs.serverUser = user
        serverAddress = address; serverUser = user; serverToken = token
        friends.forget(); friends.check()
    }.isSuccess

    // ---- Combos ----

    var combo by mutableStateOf<ComboState?>(null); private set
    private var comboJob: Job? = null

    /** Asks for whatever [order] leaves open: the dish behind a number, the side, the drink and their sizes. */
    fun startCombo(order: ComboOrder, said: String = "", forButton: Boolean = false) {
        overlay = Overlay.Combo
        if (!forButton) Meal.saidIn(said)?.let { meal = it }
        combo = ComboState(order, said, forButton = forButton)
        if (order.place != null) loadCombo()
    }

    private fun String.squashed() = lowercase().filter { it.isLetterOrDigit() }

    private fun loadCombo() {
        val order = combo?.order ?: return; val place = order.place ?: return
        val known = order.key?.let { k -> prefs.combos.firstOrNull { it.name == k } }?.foods?.firstOrNull()
        combo = combo?.copy(loading = true)
        comboJob?.cancel()
        comboJob = viewModelScope.launch {
            val wanted = listOfNotNull("", "fries", order.main) + if (order.breakfast) listOf("egg", "biscuit", "hash") else emptyList()
            val menu = menuParts(place, wanted)
            val now = combo ?: return@launch
            val hits = order.main?.let { Combos.main(menu, it) }.orEmpty()
            val options = hits.ifEmpty { Combos.mains(menu).let { all -> all.filter { order.breakfast && early.containsMatchIn(it.name) }.ifEmpty { all } } }
            // "Large" without naming a side means large fries.
            val side = now.side ?: order.sideSize?.let { Combos.sides(menu, order.breakfast).first().name }
            combo = now.copy(menu = menu, loading = false, side = side, main = now.main ?: known ?: hits.singleOrNull(), options = options)
        }
    }
    private val early = Regex("biscuit|muffin|mcgriddle|croissan|burrito|egg|breakfast|bagel|pancake|hotcake", RegexOption.IGNORE_CASE)

    /** Server answers come first because its menus are newer. */
    private suspend fun menuParts(place: String, words: List<String>): List<Food> = withContext(Dispatchers.IO) {
        val live = if (!hasServer) emptyList() else words.map { w -> async { runCatching { server.dishes(place, w) }.getOrDefault(emptyList()) } }.awaitAll().flatten()
        // USDA writes "McDONALD'S, Sausage Burrito".
        (live + LocalFoods.restaurant(place)).map { f -> if (f.name.substringBefore(", ", "").squashed().let { it.length > 2 && place.squashed().startsWith(it) }) f.copy(name = f.name.substringAfter(", ")) else f }.distinctBy { it.name.squashed() }
    }

    fun comboPlace(name: String) { val c = combo ?: return; if (name.isNotBlank()) { combo = c.copy(order = c.order.copy(place = name.trim()), main = null, menu = emptyList()); loadCombo() } }
    fun comboFind(dish: String) {
        val place = combo?.order?.place ?: return
        if (dish.isBlank()) return
        combo = combo?.copy(loading = true)
        comboJob?.cancel()
        comboJob = viewModelScope.launch {
            val found = LocalFoods.forgiving(menuParts(place, listOf(dish)), dish)
            val now = combo ?: return@launch
            combo = now.copy(loading = false, options = found.ifEmpty { now.options }, menu = (now.menu + found).distinctBy { it.name.squashed() })
            if (found.isEmpty()) message = "Nothing called \"$dish\" is on that menu. Try one word."
        }
    }
    fun changeCombo(change: ComboState.() -> ComboState) {
        val before = combo ?: return
        val after = before.change(); combo = after
        // "A large Big Mac meal" leaves only the drink to ask, so the answer finishes it.
        if (before.open == listOf("drink") && after.open.isEmpty() && !after.loading) saveCombo()
    }

    fun saveCombo() {
        val c = combo ?: return
        if (c.open.isNotEmpty()) return
        c.order.copy(place = c.order.place).key?.let { k -> prefs.combos = prefs.combos.filter { it.name != k } + QuickItem(k, listOf(c.main!!.copy(quantity = 1.0))) }
        combo = null
        val name = c.order.number?.let { "${c.order.place}${if (c.order.breakfast) " breakfast" else ""} number $it" } ?: "${c.main!!.name} meal"
        if (c.forButton) return reviewQuick(QuickItem(name, c.foods), null)
        val on = day; val at = mealNow
        overlay = null; tab = Tab.TODAY; meal = null
        viewModelScope.launch {
            val ids = withContext(Dispatchers.IO) { c.foods.map { diary.saveFood(on, it, meal = at) } }
            forgetAdded(); added = Added(on, c.foods, ids, name); ate(on, c.foods)
            refresh()
            if (c.order.rest.isNotBlank()) { meal = at; tell(c.order.rest); if (overlay == null) meal = null }
        }
    }

    fun dropCombo() { comboJob?.cancel(); val c = combo; combo = null; overlay = null; if (c != null && !c.forButton && prompt.isBlank()) prompt = c.said }

    // ---- Meal planner ----

    var planProtein by mutableStateOf("")
    var planCuisine by mutableStateOf("")
    var planHave by mutableStateOf(prefs.pantry)
    fun changePantry(s: String) { planHave = s; prefs.pantry = s }
    var planMeal by mutableStateOf<Meal?>(null)
    var ideas by mutableStateOf(emptyList<PlanIdea>()); private set
    var keptIdeas by mutableStateOf(prefs.ideas); private set
    /** Replaced in tests. */
    internal var askPlan: (suspend (PlanRequest) -> List<PlanIdea>)? = null
    val canPlan get() = hasServer || askPlan != null

    /** What the meal should come to: its usual share of the day, but no more than is left today. Null without a goal. */
    fun planBudget(m: Meal): Macros? {
        val whole = target ?: return null
        val share = whole * when (m) { Meal.BREAKFAST -> 0.25; Meal.LUNCH -> 0.3; Meal.DINNER -> 0.35; Meal.SNACKS -> 0.1 }
        val left = remaining?.takeIf { day == LocalDate.now() && it.kcal in 150.0..share.kcal } ?: return share
        return Macros(left.kcal, left.carbs.coerceIn(0.0, share.carbs), left.fat.coerceIn(0.0, share.fat), left.protein.coerceAtLeast(0.0))
    }

    /** With [more], the ideas already shown aren't suggested again. */
    fun findIdeas(more: Boolean = false) {
        if (planProtein.isBlank()) { message = "Say what protein you have first."; return }
        prefs.pantry = planHave
        val meal = planMeal ?: mealNow
        val r = PlanRequest(planProtein.trim(), planCuisine.trim(), planHave.trim(), meal.label, planBudget(meal) ?: Macros(), if (more) ideas.map { it.name } else emptyList(), profile?.diet ?: Diet.BALANCED, planner.avoided)
        run("Thinking up meals. This can take a minute") {
            try {
                val found = askPlan?.invoke(r) ?: withContext(Dispatchers.IO) { server.plan(r) }
                if (found.isEmpty()) message = "No usable ideas came back. Try again, or name the ingredients more simply."
                else ideas = if (more) found + ideas else found
            } catch (e: ServerDownException) { message = "Your server didn't answer. Try again shortly." }
        }
    }

    /** Recipes from the web for what's in the kitchen, best match first. */
    var pantryWeb by mutableStateOf(emptyList<PlanIdea>()); private set
    var pantryBusy by mutableStateOf(false); private set
    var pantryNote by mutableStateOf<String?>(null); private set
    /** What was said to be there when [pantryWeb] was found. */
    var pantryItems by mutableStateOf(emptyList<String>()); private set
    private var pantryJob: Job? = null
    /** Replaced in tests. */
    internal var searchPantry: (PlanRequest, (List<PlanIdea>) -> Unit) -> WebRecipes.Found = { r, news -> webRecipes.fromPantry(r, news) }
    fun findPantry() {
        if (planProtein.isBlank()) { message = "Say what protein you have first."; return }
        prefs.pantry = planHave
        val meal = planMeal ?: mealNow
        val r = PlanRequest(planProtein.trim(), planCuisine.trim(), planHave.trim(), meal.label, planBudget(meal) ?: Macros(), emptyList(), profile?.diet ?: Diet.BALANCED, planner.avoided)
        pantryJob?.cancel(); pantryWeb = emptyList(); pantryNote = null; pantryItems = Pantry.read(r.have).items; pantryBusy = true
        pantryJob = viewModelScope.launch {
            val mine = coroutineContext[Job]
            try {
                val f = withContext(Dispatchers.IO) { runInterruptible { searchPantry(r) { l -> viewModelScope.launch { if (pantryJob === mine && pantryBusy) pantryWeb = l } } } }
                pantryWeb = f.recipes
                pantryNote = when {
                    f.missing.size == WebRecipes.SITES.size -> "The recipe sites didn't answer. Check your connection."
                    f.recipes.isEmpty() -> "Nothing rated ${WebRecipes.GOOD} or higher fits. Try a simpler protein, such as chicken, or another kind of food."
                    f.missing.isNotEmpty() -> "${f.missing.joinToString()} didn't answer."
                    else -> null
                }
                pantryBusy = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { pantryBusy = false; pantryNote = "The search didn't work. Try again." }
        }
    }

    /** Asks the AI for recipes that aren't in the cookbook. */
    fun findRecipes() {
        val p = planner; val meal = p.meal?.let { Meal.entries[it] } ?: mealNow
        val r = PlanRequest("", p.cuisine.orEmpty(), "", meal.label, planBudget(meal) ?: Macros(), p.fresh.map { it.name }, profile?.diet ?: Diet.BALANCED, p.avoided, p.text.trim())
        run("Thinking up recipes. This can take a minute") {
            try {
                val found = askPlan?.invoke(r) ?: withContext(Dispatchers.IO) { server.plan(r) }
                if (found.isEmpty()) message = "No usable recipes came back. Try other words. If this keeps happening, your server may need updating." else p.fresh = found + p.fresh
            } catch (e: ServerDownException) { message = "Your server didn't answer. Try again shortly." }
        }
    }

    // ---- Recipes on the web ----

    /** Replaced in tests. */
    internal var webRecipes = WebRecipes(http)
    private var webJob: Job? = null
    fun searchRecipes() {
        val p = planner; val text = p.text.trim().ifEmpty { p.cuisine?.let { "" } ?: p.meal?.let { Cookbook.MEALS[it].lowercase() } ?: "" }
        if (text.isEmpty() && p.cuisine == null) { message = "Type what you'd like first, such as chicken or soup."; return }
        val diet = profile?.diet ?: Diet.BALANCED
        // Meals are only a word to search for. Recipes seldom mention them.
        val typed = p.text.isNotBlank()
        webJob?.cancel(); p.web = emptyList(); p.webNote = null; p.webBusy = true
        webJob = viewModelScope.launch {
            val mine = coroutineContext[Job]
            try {
                val r = withContext(Dispatchers.IO) { runInterruptible { webRecipes.search(if (typed) text else "", diet, p.avoided, if (typed) p.cuisine else p.cuisine ?: text, p.quick) { l -> viewModelScope.launch { if (webJob === mine && p.webBusy) p.web = l } } } }
                p.web = r.recipes
                p.webNote = when {
                    r.missing.size == WebRecipes.SITES.size -> "The recipe sites didn't answer. Check your connection."
                    r.recipes.isEmpty() -> "Nothing rated ${WebRecipes.GOOD} or higher fits. Try fewer words, or search Google below."
                    r.missing.isNotEmpty() -> "${r.missing.joinToString()} didn't answer."
                    else -> null
                }
                p.webBusy = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { p.webBusy = false; p.webNote = "The search didn't work. Try again." }
        }
    }
    /** A website opened in the app to pick a recipe from. */
    var recipeSite by mutableStateOf<String?>(null)

    /** Opens the dish for checking before it's logged. */
    fun cookIdea(i: PlanIdea) { meal = planMeal ?: mealNow; review(i.foods, "") }
    /** Logs the higher-protein version of an order in place of what was being put together. */
    fun useSwap(s: OrderSwap) { comboJob?.cancel(); if (combo?.forButton != true) prompt = ""; combo = null; meal = null; review(s.better, "") }
    /** Something a friend sent, as if it was just picked. */
    fun useShared(i: PlanIdea) { meal = null; review(i.foods, "") }
    fun keepIdea(i: PlanIdea) { keptIdeas = if (keptIdeas.any { it.name == i.name }) keptIdeas.filter { it.name != i.name } else listOf(i) + keptIdeas; prefs.ideas = keptIdeas }

    // ---- Fasting ----

    /** Newest first. */
    var fasts by mutableStateOf(emptyList<FastEntry>()); private set
    var fastHours by mutableStateOf(prefs.fastHours); private set
    val fast get() = fasts.firstOrNull { it.end == null }
    /** When something was last eaten, so a fast can start from there. */
    var lastAte by mutableStateOf<Long?>(null); private set
    val fastFromMeal get() = lastAte?.takeIf { t -> fast == null && t <= now() && now() - t < 24 * 3_600_000L && fasts.none { (it.end ?: 0) > t } }
    /** Set when food is logged during a fast, so the user can say whether that ended it. */
    var brokeFast by mutableStateOf(false); private set
    internal var now: () -> Long = System::currentTimeMillis

    private fun ate(on: LocalDate, foods: List<Food>) { if (fast != null && on == LocalDate.now() && foods.sumOf { it.total.kcal } >= 10) brokeFast = true }
    fun keepFasting() { brokeFast = false }

    fun changeFastHours(h: Int) { fastHours = h; prefs.fastHours = h; fast?.let { f -> change { diary.saveFast(f.copy(goalHours = h)) } } }
    fun startFast(from: Long = now()) { if (fast == null) { brokeFast = false; val f = FastEntry(0, from, null, fastHours); change { diary.saveFast(f) } } }
    fun endFast() { val f = fast ?: return; brokeFast = false; val end = now(); change { diary.saveFast(f.copy(end = maxOf(end, f.start))) } }
    fun deleteFast(f: FastEntry) { brokeFast = false; change { diary.delete("fast", f.id) } }

    /** Moves the start, or the end when [end] is set, to the last time the clock showed [t]. */
    fun moveFast(f: FastEntry, t: LocalTime, end: Boolean) {
        val zone = java.time.ZoneId.systemDefault()
        fun last(before: Long) = java.time.Instant.ofEpochMilli(before).atZone(zone).let { b -> b.with(t).let { if (it.isAfter(b)) it.minusDays(1) else it } }.toInstant().toEpochMilli()
        val moved = if (end) f.copy(end = last(minOf(now(), f.start + 48 * 3_600_000L))) else f.copy(start = last(f.end ?: now()))
        val overlaps = fasts.any { o -> o.id != f.id && moved.start < (o.end ?: Long.MAX_VALUE) && (moved.end ?: Long.MAX_VALUE) > o.start }
        if (moved.end != null && moved.end <= moved.start || overlaps) { message = "That time doesn't fit with the rest of your fasts."; return }
        change { diary.saveFast(moved) }
    }

    // ---- Restaurants ----

    fun findMeals(name: String, share: Double, web: Boolean = false) {
        val left = remaining ?: run { message = "Set up your goals first."; tab = Tab.GOALS; return }
        val budget = left * share
        if (budget.kcal < 100) { message = "There's less than 100 calories left for that meal today."; return }
        val safe = Macros(budget.kcal, budget.carbs.coerceAtLeast(0.0), budget.fat.coerceAtLeast(0.0), budget.protein.coerceAtLeast(0.0))
        run(if (web) "Searching the web. This can take a minute or two" else "Checking the menu") {
            var info: MenuInfo? = null
            val online = if (web) viaServer { restaurant(name, safe, true) } else menuFrom(name, safe, null) { info = it }
            if (web && online == null) return@run
            // The server may hold newer menus than the phone, but either can answer.
            val menu = online?.ifEmpty { null } ?: if (web) emptyList() else withContext(Dispatchers.Default) { LocalFoods.restaurant(name) }
            // What the server sends is only what fits, so sides come from the phone's own menu too.
            val all = withContext(Dispatchers.Default) { (menu + LocalFoods.menu(name)).distinctBy { it.name.squashed() } }
            restaurant = RestaurantState(name.trim(), MenuRanker.rank(menu, safe), web, combos = if (web) emptyList() else Combos.thatFit(all, safe), menu = info, budget = safe)
            keepUp(name, safe, null)
        }
    }

    /** Finds dishes on a menu whether or not they fit. A blank [dish] shows the whole menu. */
    fun findDishes(name: String, dish: String) = run("Checking the menu") {
        var info: MenuInfo? = null
        val online = menuFrom(name, Macros(), dish) { info = it }
        val menu = online?.ifEmpty { null } ?: withContext(Dispatchers.Default) { LocalFoods.restaurant(name) }
        show(name.trim(), withContext(Dispatchers.Default) { if (online.isNullOrEmpty()) LocalFoods.forgiving(menu, dish) else menu }, dish.trim(), info)
        keepUp(name, Macros(), dish)
    }

    private fun show(name: String, menu: List<Food>, dish: String, info: MenuInfo? = null) {
        val left = remaining
        val combos = Combos.has(menu + LocalFoods.menu(name))
        restaurant = RestaurantState(name, menu.map { MenuRanker.judge(it, left ?: Macros()) }, dish = dish, canJudge = left != null, hasCombos = combos, menu = info)
    }

    private var watch: Job? = null
    /** Replaced in tests. */
    internal var askMenu: ((String, Macros, String?) -> ServerReply)? = null
    private suspend fun menuFrom(name: String, budget: Macros, dish: String?, news: (MenuInfo?) -> Unit): List<Food>? {
        askMenu?.let { a -> return a(name, budget, dish).also { news(it.menu) }.foods }
        return viaServer { menu(name, budget, dish).also { news(it.menu) }.foods }
    }

    /** While the server is reading a website, asks again now and then, so that new dishes show up by themselves. */
    private fun keepUp(name: String, budget: Macros, dish: String?) {
        watch?.cancel()
        if (restaurant?.menu?.checking != true) return
        watch = viewModelScope.launch {
            repeat(120) {
                delay(8_000)
                val before = restaurant?.takeIf { it.menu?.checking == true } ?: return@launch
                val reply = try { askMenu?.invoke(name, budget, dish) ?: withContext(Dispatchers.IO) { server.menu(name, budget, dish) } } catch (e: LookupException) { return@launch } catch (e: ServerDownException) { return@launch }
                // They may be looking at another place by now.
                if (restaurant !== before) return@launch
                val left = remaining ?: Macros()
                val results = if (reply.foods.isEmpty()) before.results else if (before.dish == null) MenuRanker.rank(reply.foods, before.budget ?: left) else reply.foods.map { MenuRanker.judge(it, left) }
                restaurant = before.copy(results = results, menu = reply.menu)
            }
        }
    }

    /** A website that only opens for people, shown in the app so its menu can be read from there. */
    var site by mutableStateOf<SiteToOpen?>(null)
    /** [html] is the page as this phone shows it. */
    fun readSite(html: String) { val s = site ?: return; site = null; addWebsite(s.name, s.link, html) }

    /** The server finds the menu and nutrition on a restaurant's website, and checks it for changes from then on. */
    fun addWebsite(name: String, link: String, page: String? = null) = run("Reading the website") {
        try {
            val reply = withContext(Dispatchers.IO) { server.addWebsite(name.trim(), link.trim(), page) }
            val saved = reply.name ?: name.trim()
            show(saved, reply.foods, "", reply.menu)
            keepUp(saved, Macros(), "")
            message = if (reply.menu?.checking == true) "Found the menu of $saved. Your server is reading it, and the dishes show up here as it goes."
                else "Saved ${reply.foods.size} dishes from $saved." + if (page == null) " Your server checks its website for changes." else ""
        } catch (e: LookupException) {
            if (page != null || "doesn't let servers" !in e.message.orEmpty()) throw e
            site = SiteToOpen(name.trim(), link.trim().let { if ("://" in it) it else "https://$it" })
        } catch (e: ServerDownException) { message = "Your server didn't answer in time. It may still be reading, so look the restaurant up in a few minutes." }
    }

    // ---- Plumbing ----

    fun cancel() { job?.cancel(); busy = null }

    /** Null means there is no server, or it is down, so the caller should use the phone's own data. */
    private suspend fun viaServer(block: ServerClient.() -> List<Food>): List<Food>? {
        if (!hasServer) return null
        return try { withContext(Dispatchers.IO) { server.block() } }
            catch (e: ServerDownException) { message = "Your server didn't answer, so this used the data on your phone."; null }
    }

    private fun change(block: () -> Unit) { viewModelScope.launch { withContext(Dispatchers.IO) { block() }; refresh() } }

    private fun run(label: String, block: suspend () -> Unit) {
        job?.cancel()
        busy = label
        job = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: LookupException) { message = e.message }
            catch (e: Exception) { message = "Something went wrong. Try again." }
            busy = null
        }
    }

    private suspend fun readText(photo: Bitmap): List<SlantedText> = suspendCancellableCoroutine { c ->
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        reader.process(InputImage.fromBitmap(photo, 0))
            .addOnSuccessListener { c.resume(it.slanted()) }
            .addOnFailureListener { c.resumeWithException(it) }
            .addOnCompleteListener { reader.close() }
    }

    private fun Bitmap.jpegBase64(): String {
        val scale = 1568f / maxOf(width, height)
        val small = if (scale < 1) Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true) else this
        return Base64.encodeToString(ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray(), Base64.NO_WRAP)
    }

    // Last, because loading can finish at once and everything it sets has to exist by then.
    init { refresh() }
}
