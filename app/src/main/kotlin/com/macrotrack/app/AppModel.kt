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
import kotlinx.coroutines.delay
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
/** Foods the prompt just added, so they can be taken back. */
data class Added(val day: LocalDate, val foods: List<Food>, val ids: List<Long>)

enum class ScanMode { BARCODE, PHOTO }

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
data class SearchState(val text: String, val past: List<Food>, val common: List<Food>, val products: List<Food>, val problem: String? = null, val webSearched: Boolean = false,
    /** Whether products were asked for yet, and whether they're still on their way. */
    val asked: Boolean = false, val loading: Boolean = false)

/** With [dish] set, these are menu items the user looked up. Otherwise they're suggestions that fit. */
data class RestaurantState(val name: String, val results: List<Suggestion>, val fromWeb: Boolean = false, val dish: String? = null, val canJudge: Boolean = true)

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

    init { viewModelScope.launch(Dispatchers.Default) { LocalFoods.warmUp() } }

    fun showDay(d: LocalDate) { if (!d.isAfter(LocalDate.now())) { day = d; added = null; refresh() } }

    // ---- Adding food ----

    /** What's typed in the prompt. It stays there when something goes wrong, so it can be sent again. */
    var prompt by mutableStateOf("")
    var added by mutableStateOf<Added?>(null); private set
    /** Replaced in tests. */
    internal var askGemini: (suspend (String) -> List<Food>)? = null
    val canTell get() = hasServer || askGemini != null

    /** Adds whatever [text] says was eaten straight to the diary. Without a server it can't be trusted that far, so the foods are shown first. */
    fun tell(text: String) {
        if (text.isBlank()) return
        prompt = text
        if (!canTell || RecipeReader.findLink(text) != null) { prompt = ""; return lookUp(text) }
        val on = day
        added = null
        run("Adding what you ate") {
            // Meals made only of everyday foods don't have to wait for Gemini.
            val known = withContext(Dispatchers.Default) { MealParser.parse(text).map { LocalFoods.sure(it) } }
            val foods = if (known.isNotEmpty() && known.all { it != null }) known.filterNotNull()
                else try { askGemini?.invoke(text) ?: withContext(Dispatchers.IO) { server.describeMeal(text) } } catch (e: ServerDownException) { message = "Your server didn't answer. Try again shortly."; return@run }
            if (foods.isEmpty()) { message = "Gemini didn't find any food in that. Try saying it another way."; return@run }
            val named = foods.map { it.copy(name = it.name.trim().ifBlank { "Food" }) }
            added = Added(on, named, withContext(Dispatchers.IO) { named.map { diary.saveFood(on, it) } })
            prompt = ""
            refresh()
        }
    }

    fun undoAdded() { val a = added ?: return; added = null; change { a.ids.forEach { diary.delete("food", it) } } }

    fun lookUp(text: String) {
        if (text.isBlank()) return
        if (RecipeReader.findLink(text) != null) return addRecipe(text)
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

    fun onPhoto(photo: Bitmap) {
        overlay = null
        run("Reading the photo") {
            var problem: String? = null
            if (hasServer) {
                val jpeg = withContext(Dispatchers.Default) { photo.jpegBase64() }
                try {
                    val found = withContext(Dispatchers.IO) { server.readPhoto(jpeg) }
                    return@run review(found, "I couldn't see any food or nutrition label in that photo. Try again, closer and with more light.")
                } catch (e: ServerDownException) { problem = "Your server didn't answer." }
                catch (e: LookupException) { problem = e.message }
            }
            // The phone can still read a nutrition label by itself.
            val r = LabelParser.parse(LabelParser.rows(readText(photo)))
            if (r.missing.size >= 3) {
                message = if (problem != null) "$problem Without it, only nutrition labels can be read, and I couldn't find one in that photo."
                    else if (!hasServer) "I couldn't find a nutrition label in that photo. To get nutrition from pictures of food, sign in to your home server under Goals."
                    else "I couldn't read that label. Try again with more light, closer and flat on."
                return@run
            }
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
        added = null; overlay = null; tab = Tab.TODAY
        viewModelScope.launch { withContext(Dispatchers.IO) { foods.forEach { diary.saveFood(on, it, id) } }; refresh() }
    }

    fun deleteFood(id: Long) { added = null; change { diary.delete("food", id) } }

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
            restaurant = RestaurantState(name.trim(), MenuRanker.rank(menu, safe), web)
        }
    }

    /** Finds dishes on a menu whether or not they fit. A blank [dish] shows the whole menu. */
    fun findDishes(name: String, dish: String) = run("Checking the menu") {
        val online = viaServer { dishes(name, dish) }
        val menu = online?.ifEmpty { null } ?: withContext(Dispatchers.Default) { LocalFoods.restaurant(name) }
        show(name.trim(), withContext(Dispatchers.Default) { if (online.isNullOrEmpty()) LocalFoods.matching(menu, dish) else menu }, dish.trim())
    }

    private fun show(name: String, menu: List<Food>, dish: String) {
        val left = remaining
        restaurant = RestaurantState(name, menu.map { MenuRanker.judge(it, left ?: Macros()) }, dish = dish, canJudge = left != null)
    }

    /** The server finds the menu and nutrition on a restaurant's website, and checks it for changes from then on. */
    fun addWebsite(name: String, link: String) = run("Reading the website. This can take a few minutes") {
        try {
            val reply = withContext(Dispatchers.IO) { server.addWebsite(name.trim(), link.trim()) }
            show(reply.name ?: name.trim(), reply.foods, "")
            message = "Saved ${reply.foods.size} dishes from ${restaurant!!.name}. Your server checks its website for changes every day."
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
