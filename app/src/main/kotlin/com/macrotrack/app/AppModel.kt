package com.macrotrack.app

import android.app.Application
import android.graphics.Bitmap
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class Tab(val label: String) { TODAY("Today"), EAT_OUT("Eat out"), EXERCISE("Exercise"), GOALS("Goals") }
enum class ScanMode { BARCODE, LABEL }

sealed interface Overlay {
    data class Scan(val mode: ScanMode) : Overlay
    data object Search : Overlay
    data object RecipeInput : Overlay
    /** [editing] is the id of an entry already in the diary. */
    data class Review(val editing: Long? = null) : Overlay
}

data class DayState(val foods: List<FoodEntry> = emptyList(), val exercises: List<ExerciseEntry> = emptyList(), val weekMinutes: Double = 0.0) {
    val eaten get() = foods.fold(Macros()) { a, f -> a + f.total }
    val burned get() = exercises.sumOf { it.kcal }
}

/** Common foods come from the phone; products from Open Food Facts or the server's web search. */
data class SearchState(val text: String, val past: List<Food>, val common: List<Food>, val products: List<Food>, val problem: String? = null, val webSearched: Boolean = false)

data class RestaurantState(val name: String, val budget: Macros, val results: List<Suggestion>, val fromWeb: Boolean)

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
    var plan by mutableStateOf(prefs.profile?.let { runCatching { GoalCalculator.plan(it) }.getOrNull() }); private set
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

    init { refresh() }

    val hasServer get() = serverAddress.isNotBlank() && serverToken.isNotBlank()

    /** Today's targets, raised in proportion when the user eats back exercise calories. */
    val target: Macros? get() = plan?.target?.let { if (eatBack && it.kcal > 0) it * ((it.kcal + state.burned) / it.kcal) else it }
    val remaining: Macros? get() = target?.let { it - state.eaten }

    fun refresh() {
        val shown = day
        viewModelScope.launch {
            val (s, w) = withContext(Dispatchers.IO) {
                val monday = shown.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                DayState(diary.foods(shown), diary.exercises(shown, shown), diary.exercises(monday, monday.plusDays(6)).sumOf { it.minutes }) to diary.firstWeight()
            }
            if (shown == day) { state = s; startWeight = w }
        }
    }

    /** Rolls over to the new day when the app is reopened after midnight. */
    fun onResume() {
        val now = LocalDate.now()
        if (now != today) { if (day == today) day = now; today = now; refresh() }
    }

    fun showDay(d: LocalDate) { if (!d.isAfter(LocalDate.now())) { day = d; refresh() } }

    // ---- Adding food ----

    fun lookUp(text: String) {
        if (text.isBlank()) return
        if (RecipeReader.findLink(text) != null) return addRecipe(text)
        run("Looking that up") {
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

    fun openSearch() {
        search = null; overlay = Overlay.Search
        viewModelScope.launch { val past = withContext(Dispatchers.IO) { diary.pastFoods("") }; if (search == null) search = SearchState("", past, emptyList(), emptyList()) }
    }

    fun searchFor(text: String) { if (text.isNotBlank()) run("Searching") { findByName(text.trim()) } }

    private suspend fun findByName(text: String) {
        val common = withContext(Dispatchers.Default) { LocalFoods.search(text) }
        val products = try { withContext(Dispatchers.IO) { Result.success(database.search(text)) } } catch (e: LookupException) { Result.failure(e) }
        val past = withContext(Dispatchers.IO) { diary.pastFoods(text) }
        search = SearchState(text, past, common, products.getOrDefault(emptyList()), products.exceptionOrNull()?.message)
        overlay = Overlay.Search
    }

    fun searchWeb() {
        val s = search ?: return
        run("Searching the web") {
            val found = viaServer { product(s.text) } ?: return@run
            if (found.isEmpty()) message = "The web search found no published nutrition for that."
            search = s.copy(products = found + s.products, webSearched = true)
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
            val recipe = if (page) withContext(Dispatchers.IO) { RecipeReader.fetch(http, link!!) } else null
            recipe?.published()?.let { return@run review(listOf(it), "") }
            if (recipe != null) busy = "Working out the recipe"
            if (!hasServer) {
                message = if (recipe != null) "That page doesn't list its nutrition. Sign in to your home server under Goals to have it worked out." else "Sign in to your home server under Goals to work out a pasted recipe."
                return@run
            }
            try { review(withContext(Dispatchers.IO) { server.recipe((recipe?.asText() ?: input).take(RecipeReader.MAX_TEXT)) }, "I couldn't find a recipe there. Copy its ingredients and paste them instead.") }
            catch (e: ServerDownException) { message = "Your server didn't answer, so the recipe couldn't be worked out." }
        }
    }

    fun onShared(text: String) { tab = Tab.TODAY; overlay = Overlay.RecipeInput; addRecipe(text) }

    fun onBarcode(code: String) {
        overlay = null
        run("Finding product") {
            val f = withContext(Dispatchers.IO) { database.barcode(code) }
            review(listOfNotNull(f), "That barcode isn't in the food databases. Take a photo of the label instead.")
        }
    }

    fun onLabelPhoto(photo: Bitmap) {
        overlay = null
        run("Reading label") {
            if (hasServer) {
                val jpeg = withContext(Dispatchers.Default) { photo.jpegBase64() }
                viaServer { listOfNotNull(readLabel(jpeg)) }?.let { return@run review(it, "I couldn't find a nutrition label in that photo. Try again, closer and flat on.") }
            }
            val r = LabelParser.parse(LabelParser.rows(readText(photo)))
            if (r.missing.size >= 3) { message = "I couldn't read that label. Try again with more light, closer and flat on."; return@run }
            val note = if (r.missing.isNotEmpty()) "Couldn't read ${r.missing.joinToString()}. Fill that in from the label." else r.warning
            review(listOf(Food("", r.serving, r.macros, source = "Label photo", note = note)), "")
        }
    }

    fun addByHand() = open(Food("", "1 serving", Macros(), source = "Added by hand"))
    fun edit(e: FoodEntry) = open(Food(e.name, e.serving, e.perServing, e.quantity, e.source), e.id)
    fun open(f: Food, id: Long? = null) { drafts.clear(); drafts += f; overlay = Overlay.Review(id) }

    private fun review(foods: List<Food>, ifEmpty: String) {
        if (foods.isEmpty()) { message = ifEmpty; return }
        drafts.clear(); drafts += foods; overlay = Overlay.Review()
    }

    fun saveDrafts() {
        val id = (overlay as? Overlay.Review)?.editing
        val foods = drafts.map { it.copy(name = it.name.trim().ifBlank { "Food" }) }
        val on = day
        overlay = null; tab = Tab.TODAY
        viewModelScope.launch { withContext(Dispatchers.IO) { foods.forEach { diary.saveFood(on, it, id) } }; refresh() }
    }

    fun deleteFood(id: Long) = change { diary.delete("food", id) }

    // ---- Exercise ----

    fun addExercise(name: String, minutes: Double, kcal: Double) { val on = day; change { diary.saveExercise(on, name, minutes, kcal) } }
    fun deleteExercise(id: Long) = change { diary.delete("exercise", id) }
    fun setActivityGoals(burn: Int, minutes: Int) { burnGoal = burn; prefs.burnGoal = burn; minutesGoal = minutes; prefs.minutesGoal = minutes }
    fun changeEatBack(v: Boolean) { eatBack = v; prefs.eatBack = v }

    // ---- Goals and settings ----

    fun saveProfile(p: Profile) {
        GoalCalculator.validate(p)?.let { message = it; return }
        profile = p; prefs.profile = p; plan = GoalCalculator.plan(p)
        change { diary.saveWeight(LocalDate.now(), p.weightKg) }
    }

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
    }.isSuccess

    // ---- Restaurants ----

    fun findMeals(name: String, share: Double, web: Boolean = false) {
        val left = remaining ?: run { message = "Set up your goals first."; tab = Tab.GOALS; return }
        val budget = left * share
        if (budget.kcal < 100) { message = "There's less than 100 calories left for that meal today."; return }
        val safe = Macros(budget.kcal, budget.carbs.coerceAtLeast(0.0), budget.fat.coerceAtLeast(0.0), budget.protein.coerceAtLeast(0.0))
        run(if (web) "Searching the web. This can take a minute or two" else "Checking the menu") {
            val online = viaServer { restaurant(name, safe, web) }
            if (web && online == null) return@run
            // The server may hold newer menus than the phone, but either can answer.
            val menu = online?.ifEmpty { null } ?: if (web) emptyList() else withContext(Dispatchers.Default) { LocalFoods.restaurant(name) }
            restaurant = RestaurantState(name.trim(), safe, MenuRanker.rank(menu, safe), web)
        }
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

    private suspend fun readText(photo: Bitmap): List<OcrText> = suspendCancellableCoroutine { c ->
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        reader.process(InputImage.fromBitmap(photo, 0))
            .addOnSuccessListener { t ->
                c.resume(t.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { b -> OcrText(l.text, b.left, b.top, b.right, b.bottom) } })
            }
            .addOnFailureListener { c.resumeWithException(it) }
            .addOnCompleteListener { reader.close() }
    }

    private fun Bitmap.jpegBase64(): String {
        val scale = 1568f / maxOf(width, height)
        val small = if (scale < 1) Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true) else this
        return Base64.encodeToString(ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray(), Base64.NO_WRAP)
    }

}
