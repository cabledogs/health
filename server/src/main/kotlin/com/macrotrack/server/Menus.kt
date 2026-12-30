package com.macrotrack.server

import com.macrotrack.core.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import javax.imageio.ImageIO
import javax.net.SocketFactory
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.ceil

/** A dish, and the day it first showed up if that was after the menu was first read. */
@Serializable data class Dish(val name: String, val serving: String, val kcal: Double, val carbs: Double, val fat: Double, val protein: Double, val origin: String, val since: String? = null)
/** What is known about one place. [seen] identifies the page last read, so an unchanged menu isn't read again. */
@Serializable data class Place(val source: String, val seen: String = "", val checked: String = "", val problem: String? = null, val dishes: List<Dish> = emptyList(), val at: Long = 0,
    /** Where the menu was copied from when the restaurant's own site refuses servers. */
    val copy: String? = null)
@Serializable data class Chain(val name: String, val slug: String, val items: Int = 0)
@Serializable data class MenuState(val day: String = "", val places: Map<String, Place> = emptyMap(), val chains: List<Chain> = emptyList())

/**
 * Restaurant menus. National chains are looked up live, at most once a day per question. Once a day the server also checks the pages of
 * local places and the open list of chain menus for changes. Links come from this file, the owner's menu command and people signed in to the app; none may lead to the home network.
 */
class Menus(
    private val folder: File,
    http: OkHttpClient,
    private val gemini: GeminiClient?,
    private val key: String? = null,
    private val chainsAt: String = "https://healthyfastfood.org",
    private val listAt: String = "https://raw.githubusercontent.com/liadeliyahu11/us-restaurant-nutrition-dataset/main/coach-score-items.csv",
    private val today: () -> LocalDate = LocalDate::now,
    private val pause: Long = 15_000,
    private val homeNetwork: Boolean = false,
    /** The AI at home, which goes before Gemini. */
    private val reader: MenuReader? = null,
    /** How long someone adding a website waits for its first dishes, in seconds. */
    private val wait: Long = 25,
    private val clock: () -> Long = System::currentTimeMillis,
    private val listingsAt: String = "https://www.allmenus.com",
) {
    private val http = http.newBuilder().callTimeout(90, TimeUnit.SECONDS).apply { if (!homeNetwork) proxy(Proxy.NO_PROXY).socketFactory(OutsideOnly) }.build()
    private val quick = this.http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
    private val photos = File(folder, "menus").apply { mkdirs() }
    private val stateFile = File(folder, "menu-state.json")
    /** The menus as last read, so that only what changed has to be read again. */
    private val pagesFolder = File(folder, "menu-pages").apply { mkdirs() }
    private val linksFile = File(folder, "menu-links.json")
    private val listFile = File(folder, "menu-chains.tsv")
    private val nowFile = File(folder, "menu-check-now")

    @Volatile var state: MenuState = readJson(stateFile, MenuState())
        private set
    @Volatile private var newer: Map<String, List<Food>> = runCatching { listFile.useLines { LocalFoods.readChains(it) } }.getOrDefault(emptyMap())
    private var answers = HashMap<String, List<Food>>()
    private var answersDay = today()

    // ---- Answering the app ----

    /** What fits [budget], or with [find] the dishes of that name, or the whole menu when it's blank. */
    fun restaurant(name: String, budget: Macros, find: String? = null): List<Food> {
        fun pick(foods: List<Food>) = LocalFoods.matching(foods, find.orEmpty())
        fun near(foods: List<Food>) = LocalFoods.forgiving(foods, find.orEmpty())
        for (typos in listOf(false, true)) {
            val places = state.places.filterValues { it.dishes.isNotEmpty() }
            val place = LocalFoods.find(name, places.keys, typos)
            val own = place?.let { places.getValue(it).dishes }.orEmpty()
            // A chain's published numbers beat estimates from its website.
            if (place != null && (own.count { it.origin == "Published" } * 2 >= own.size || !isKnownChain(place))) return near(own.map(::food).let { read ->
                // What was read from the website goes first, and the saved menu fills in what it left out.
                val have = read.map { MenuReader.key(it.name) }.toSet()
                read + LocalFoods.menu(place, LocalFoods.local).takeIf { LocalFoods.find(place, LocalFoods.local.keys) != null }.orEmpty().filter { MenuReader.key(it.name) !in have }
            })
            val chain = LocalFoods.find(name, state.chains.map { it.name }, typos)?.let { n -> state.chains.first { it.name == n } }
            val menu = LocalFoods.menu(name, newer, typos)
            val saved = pick(menu)
            if (find != null && find.isBlank() && saved.isNotEmpty() && saved.size * 2 >= (chain?.items ?: 0)) return saved
            val live = chain?.let { live(it, budget, find) }.orEmpty()
            // The live list holds only what fits, so a short one is topped up with the saved menu.
            if (live.size >= 4 && find == null || !find.isNullOrBlank() && live.isNotEmpty()) return live
            if (live.isNotEmpty() || saved.isNotEmpty()) return live.map { it.name.lowercase() }.toSet().let { have -> live + saved.filter { it.name.lowercase() !in have } }
            if (!find.isNullOrBlank()) respelled(chain, menu + own.map(::food), find).let { if (it.isNotEmpty()) return it }
            if (own.isNotEmpty()) return pick(own.map(::food))
            if (find != null && (chain != null || menu.isNotEmpty())) return emptyList()
        }
        return near(LocalFoods.typical(name))
    }

    /** Dishes for a misspelled [find]. The live list only finds exact letters, so it's asked for the saved menu's spelling, or else for everything that starts the same. */
    private fun respelled(chain: Chain?, saved: List<Food>, find: String): List<Food> {
        val near = LocalFoods.forgiving(saved, find)
        if (chain == null) return near
        LocalFoods.spelling(saved, find)?.let { right -> live(chain, Macros(), right).let { if (it.isNotEmpty()) return it }; return near }
        val start = find.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim().take(3).trim()
        return if (start.length < 3) near else LocalFoods.forgiving(live(chain, Macros(), start), find)
    }

    private fun isKnownChain(place: String): Boolean {
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        return LocalFoods.find(place, state.chains.map { it.name } + ((LocalFoods.chains + newer).keys - LocalFoods.local.keys))?.let { key(it).startsWith(key(place)) } == true
    }

    private fun food(d: Dish) = Food(d.name, d.serving, Macros(d.kcal, d.carbs, d.fat, d.protein), source = "Restaurant menu", note = listOfNotNull(
        d.since?.takeIf { ChronoUnit.DAYS.between(LocalDate.parse(it), today()) < NEW_DAYS }?.let { "New on the menu." },
        when (d.origin) { "Published" -> "From the restaurant's own numbers"; "Calories published" -> "Calories are the restaurant's. The rest is an estimate."; HOME -> "Estimated by your own AI from what the menu says is in it. The restaurant doesn't publish nutrition."; else -> "Gemini's estimate from the menu. The restaurant doesn't publish nutrition." }).joinToString(" "))

    /** HealthyFastFood allows lookups like this but not copying its menus, so answers are kept only for the day. */
    private fun live(chain: Chain, budget: Macros, find: String?): List<Food> {
        fun up(v: Double, step: Int) = (ceil(v.coerceAtLeast(1.0) / step) * step).toInt()
        val url = "$chainsAt/api/v1/search".toHttpUrl().newBuilder().addQueryParameter("restaurant", chain.slug).addQueryParameter("limit", "25").apply {
            if (find != null) { if (find.isNotBlank()) addQueryParameter("q", find.trim().lowercase()) }
            else addQueryParameter("max_calories", "${up(budget.kcal, 50)}").addQueryParameter("max_carbs", "${up(budget.carbs, 5)}").addQueryParameter("max_fat", "${up(budget.fat, 5)}").addQueryParameter("sort", "protein")
        }.build()
        synchronized(answers) {
            if (answersDay != today()) { answers.clear(); answersDay = today() }
            answers[url.toString()]?.let { return it }
        }
        return try {
            val found = Json.parseToJsonElement(text(quick, url, key)).jsonObject.let { it["results"] ?: it["items"] }!!.jsonArray.mapNotNull { e ->
                val o = e.jsonObject
                fun n(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
                val m = Macros(n("calories") ?: return@mapNotNull null, n("carbs") ?: return@mapNotNull null, n("fat") ?: return@mapNotNull null, n("protein") ?: return@mapNotNull null)
                val check = o["verification"] as? JsonObject
                val on = check?.string("last_verified_at")?.take(10)
                val dish = o.string("name")?.takeIf { "catering" !in it.lowercase() } ?: return@mapNotNull null
                Food(dish, o.string("serving_size") ?: "1 item", m, source = LIVE_SOURCE,
                    note = if (check?.string("verified") == "true") "Checked against the restaurant's own numbers" + (on?.let { " on $it" } ?: "") else "Not checked against the restaurant's guide")
            }
            synchronized(answers) { answers[url.toString()] = found }
            found
        } catch (e: Exception) { println("Live menu for ${chain.name} failed, using saved menus: ${e.message}"); emptyList() }
    }

    /**
     * News about the menu someone just looked up, or null when [found] isn't from a website the server follows. They get the saved menu right away,
     * and if it hasn't been checked in the last hour, the server looks at the website again meanwhile.
     */
    fun lookedUp(name: String, found: List<Food>): MenuInfo? {
        val sources = sources()
        val place = LocalFoods.find(name, sources.keys) ?: LocalFoods.find(name, sources.keys, typos = true) ?: return null
        if (found.isNotEmpty() && found.none { it.source == MenuReader.SOURCE }) return null
        val source = sources.getValue(place); val p = state.places[place]
        if (source != PHOTOS && clock() - (p?.at ?: 0) > FRESH) soon(place, source)
        return MenuInfo(place, source, state.places[place]?.at ?: 0, place in busy, p?.problem)
    }

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "menu reader").apply { isDaemon = true } }
    /** Places being checked or waiting for it. */
    private val busy = ConcurrentHashMap.newKeySet<String>()

    private fun soon(name: String, source: String) { if (busy.add(name)) worker.execute { try { checkPlace(name, source) } finally { busy -= name } } }

    // ---- The daily check ----

    /** Checks once a minute whether today's check is still to be done, or the owner asked for one. */
    fun start() = Thread {
        var minutes = 0; var retries = 0
        while (true) {
            try {
                if (nowFile.delete() || state.day != today().toString()) { check(); minutes = 0; retries = 0 }
                else if (++minutes >= 60 && retries < 4) { minutes = 0; retries++; retry() }
            } catch (e: Exception) { println("Menu check failed: $e") }
            Thread.sleep(60_000)
        }
    }.apply { isDaemon = true; name = "menus" }.start()

    /** Tries again what failed, since websites and Gemini are often only briefly unavailable. */
    fun retry() {
        if (state.chains.isEmpty()) attempt("list of live menus") { checkChains() }
        checkPlaces(sources().filterKeys { state.places[it]?.problem != null })
    }

    fun check() {
        println("Checking menus.")
        // Saved first, so a problem further down can't make this run every minute.
        change { copy(day = today().toString()) }
        attempt("list of live menus") { checkChains() }
        attempt("saved chain menus") { checkList() }
        val sources = sources()
        change { copy(places = places.filterKeys { it in sources }) }
        checkPlaces(sources)
        println("Menus checked: ${state.chains.size} chains live, ${(LocalFoods.chains + newer).size} saved, ${state.places.count { it.value.dishes.isNotEmpty() }} of ${sources.size} local places.")
    }

    private fun checkPlaces(sources: Map<String, String>) { for ((name, source) in sources) checkPlace(name, source) }

    private var askedGemini = false

    private fun checkPlace(name: String, source: String) = reading.withLock {
        val old = state.places[name]?.takeIf { it.source == source } ?: Place(source)
        val new = try {
            val page = open(name, source)
            (if (page.id == old.seen) old.copy(checked = today().toString(), problem = null) else update(name, old, page)).copy(copy = null)
        } catch (e: Refused) {
            println("$name: ${e.message}")
            try { copied(name, old, e) } catch (x: Exception) { println("$name: ${x.message}"); null } ?: (state.places[name]?.takeIf { it.source == source } ?: old).copy(problem = e.message, seen = old.seen)
        } catch (e: Exception) { println("$name: ${e.message}"); (state.places[name]?.takeIf { it.source == source } ?: old).copy(problem = e.message ?: "$e", seen = old.seen) }
        change { copy(places = places + (name to new.copy(at = clock()))) }
    }

    /** The menu as a listing site has it, or null if there's none or a better one is already here. */
    private fun copied(name: String, old: Place, why: Refused): Place? {
        // A menu read on someone's phone is the restaurant's own, and some places come with the app.
        if (old.dishes.isNotEmpty() && old.copy == null || LocalFoods.find(name, LocalFoods.local.keys) != null) return null
        val link = old.copy ?: listing(name) ?: return null
        val page = open(name, link, get(link.toHttpUrl()).bytes.decodeToString())
        val new = if (page.id == old.seen) old.copy(checked = today().toString()) else update(name, old, page)
        return new.copy(copy = link, problem = "${why.message}, so this is the copy on ${link.toHttpUrl().host}, which may be out of date")
    }

    private var listings: Map<String, String> = emptyMap()
    private var listingsDay: LocalDate? = null
    /** A nearby restaurant's page there. The city pages are read at most once a day, and only when some site refuses. */
    private fun listing(name: String): String? {
        if (listingsDay != today()) {
            listingsDay = today()
            listings = CITIES.flatMap { city ->
                if (pause > 0) Thread.sleep(500)
                val html = runCatching { get("$listingsAt/$city/-/".toHttpUrl()).bytes.decodeToString() }.getOrDefault("")
                Regex("""href="(/$city/\d+-([a-z0-9-]+)/menu/)"""").findAll(html).map { it.groupValues[2] to listingsAt + it.groupValues[1] }
            }.toMap()
        }
        val key = MenuReader.key(name.replace(Regex("^the ", RegexOption.IGNORE_CASE), ""))
        fun k(slug: String) = slug.removePrefix("the-").replace("-", "")
        // "Valle Escondido" is "Valle Escondido Mexican Grill", but a short name could be the start of anything.
        return (listings.entries.firstOrNull { k(it.key) == key } ?: listings.entries.firstOrNull { e -> k(e.key).let { minOf(it.length, key.length) >= 9 && (it.startsWith(key) || key.startsWith(it)) } })?.value
    }

    private fun attempt(what: String, work: () -> Unit) = try { work() } catch (e: Exception) { println("Couldn't update the $what: ${e.message}") }

    /** Only names and item counts, which show when a chain adds something. */
    private fun checkChains() {
        val found = Json.parseToJsonElement(text(http, "$chainsAt/api/v1/restaurants".toHttpUrl(), key)).jsonObject["restaurants"]!!.jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            Chain(o.string("name") ?: return@mapNotNull null, o.string("slug") ?: return@mapNotNull null, o.string("item_count")?.toIntOrNull() ?: 0)
        }
        if (found.size < state.chains.size / 2 || found.isEmpty()) throw IOException("the list came back too short")
        val before = state.chains.associate { it.slug to it.items }
        if (before.isNotEmpty()) for (c in found) {
            val was = before[c.slug]
            if (was == null) println("New chain: ${c.name}, ${c.items} items") else if (c.items > was) println("${c.name}: ${c.items - was} new items")
        }
        change { copy(chains = found) }
    }

    /** The open dataset behind the saved menus, filtered as in tools/build_restaurants.py. */
    private fun checkList() {
        val rows = csv(text(http, listAt.toHttpUrl(), null))
        val at = rows.first().withIndex().associate { it.value to it.index }
        val seen = HashSet<String>()
        val lines = rows.drop(1).mapNotNull { r ->
            fun s(k: String) = r.getOrNull(at[k] ?: throw IOException("the list has a new layout")).orEmpty().replace(Regex("\\s+"), " ").trim()
            val v = listOf("calories", "carbs_g", "fat_g", "protein_g").map { s(it).toDoubleOrNull()?.takeIf { n -> n.isFinite() && n >= 0 } ?: return@mapNotNull null }
            val off = abs(4 * v[1] + 9 * v[2] + 4 * v[3] - v[0]) > maxOf(60.0, .25 * v[0])
            if (off || v[0] < 5 || s("chain").isEmpty() || s("item").isEmpty() || Regex("""\((HI|PR|UT|NC)\)|bottle|crate""", RegexOption.IGNORE_CASE).containsMatchIn(s("item")) || !seen.add("${s("chain")}\t${s("item").lowercase()}")) return@mapNotNull null
            (listOf(s("chain"), s("item")) + v.map { if (it % 1.0 == 0.0) "${it.toLong()}" else "$it" } + if (s("source") == "official") "1" else "0").joinToString("\t")
        }
        val found = LocalFoods.readChains(lines.asSequence())
        val before = LocalFoods.chains + newer
        if (lines.size < 1000 || lines.size < newer.values.sumOf { it.size } * .7) throw IOException("the list came back too short")
        for ((chain, items) in found) {
            val had = before[chain]?.map { it.name.lowercase() }?.toSet() ?: emptySet()
            report(chain, items.map { it.name }.filter { it.lowercase() !in had })
        }
        replace(listFile, lines.joinToString("\n"))
        newer = found
    }

    private fun report(name: String, new: List<String>) { if (new.isNotEmpty()) println("New at $name: ${new.take(10).joinToString(", ")}" + if (new.size > 10) " and ${new.size - 10} more" else "") }

    private fun update(name: String, old: Place, page: Page, more: Boolean = false): Place {
        val new = reader?.let { r ->
            try { atHome(r, name, old, page, more) } catch (e: LookupException) {
                if (gemini == null) throw IOException(e.message)
                println("$name: ${e.message} Gemini is asked instead"); null
            }
        } ?: byGemini(name, old, page, more).let { new -> if (more) new.copy(dishes = (new.dishes + old.dishes).distinctBy { it.name.lowercase() }) else new }
        if (!more) page.home?.let { replace(savedPage(name), it) } ?: savedPage(name).delete()
        val had = old.dishes.map { it.name.lowercase() }.toSet()
        if (had.isEmpty()) println("$name: read ${new.dishes.size} dishes") else report(name, new.dishes.filter { it.name.lowercase() !in had }.map { it.name })
        return new
    }

    private fun savedPage(name: String) = File(pagesFolder, digest(name.lowercase().toByteArray()).take(20) + ".txt")

    private fun dish(f: Food, old: Place) = f.perServing.let { m ->
        val origin = f.note?.takeIf { it in listOf("Published", "Calories published", HOME) } ?: "Estimate"
        Dish(f.name, f.serving, m.kcal, m.carbs, m.fat, m.protein, origin, if (old.dishes.isEmpty()) null else today().toString())
    }
    /** Estimates vary from one reading to the next, so a dish keeps its first one. */
    private fun Dish.after(was: Dish?) = when { was == null -> this; origin == "Estimate" || origin == HOME -> was; else -> copy(since = was.since) }

    private fun byGemini(name: String, old: Place, page: Page, more: Boolean): Place {
        val g = gemini ?: throw IOException("reading a menu needs your own AI or Gemini")
        // The free Gemini plan allows only a few requests a minute.
        if (askedGemini) Thread.sleep(pause)
        askedGemini = true
        val had = old.dishes.associateBy { it.name.lowercase() }
        val found = g.menu(name, page.text, page.files).filter { it.name.isNotBlank() && it.perServing.kcal > 0 }.distinctBy { it.name.lowercase() }.map { dish(it, old).after(had[it.name.lowercase()]) }
        if (found.size < 3 || !more && found.size < old.dishes.size / 2) throw IOException("only ${found.size} dishes could be read, so the last menu was kept")
        return Place(old.source, page.id, today().toString(), null, found)
    }

    /** Piece by piece, because a small AI can't take in a whole menu. What it has so far can be looked up meanwhile. */
    private fun atHome(r: MenuReader, name: String, old: Place, page: Page, more: Boolean): Place {
        val before = savedPage(name).takeIf { it.exists() && old.dishes.isNotEmpty() && !more }?.readText()
        val text = page.home.orEmpty(); val said = MenuReader.key(text)
        val pieces = MenuReader.parts(text, before)
        val pictures = page.pictures.flatMap { tiles(it) ?: throw LookupException("Your own AI can't open that kind of picture.") }
        if (pieces.isEmpty() && pictures.isEmpty() && before == null) throw LookupException("Your own AI found no menu text.")
        // What's no longer on the menu goes, except that a photo can't be searched for it.
        val had = old.dishes.associateBy { it.name.lowercase() }
        val dishes = LinkedHashMap<String, Dish>()
        if (more) dishes += had else if (page.pictures.isEmpty()) had.filterTo(dishes) { MenuReader.key(it.value.name) in said }
        val kept = dishes.size
        fun soFar(p: Place) = p.copy(source = old.source, dishes = dishes.values.toList())
        val unknown = ArrayList<String>(); var failed = 0
        val work = pieces.map { p -> { r.read(p) } } + pictures.map { p -> { r.read(p) } }
        val started = System.nanoTime()
        for ((i, read) in work.withIndex()) {
            val got = try { read() } catch (e: LookupException) { if (++failed > 1 + work.size / 4) throw e; println("$name: part ${i + 1} skipped: ${e.message}"); continue }
            for (f in got.foods) f.name.lowercase().let { k -> dish(f, old).after(had[k]).let { d -> val now = dishes[k]; if (now == null || rank(d) > rank(now)) dishes[k] = d } }
            unknown += got.unknown
            // Kept from the old menu until the new one is complete.
            if (old.dishes.isEmpty()) change { copy(places = places + (name to soFar(Place(old.source)))) }
        }
        unknown.removeAll { it.substringBefore(": ").lowercase() in dishes }
        if (unknown.isNotEmpty() && gemini != null) try {
            println("$name: Gemini is asked about ${unknown.size} dishes your own AI has no numbers for")
            gemini.menu(name, unknown.joinToString("\n"), emptyList()).filter { it.name.isNotBlank() && it.perServing.kcal > 0 }.forEach { f -> dishes.putIfAbsent(f.name.lowercase(), dish(f, old).after(had[f.name.lowercase()])) }
        } catch (e: LookupException) { println("$name: ${e.message}") }
        if (dishes.size < 3 || dishes.size < old.dishes.size / 2) throw LookupException("Your own AI could read only ${dishes.size} dishes.")
        println("$name: your own AI read ${work.size} parts in ${(System.nanoTime() - started) / 1_000_000_000} seconds: $kept dishes kept, ${dishes.size - kept} new")
        return Place(old.source, page.id, today().toString(), null, dishes.values.toList())
    }

    private fun rank(d: Dish) = when (d.origin) { "Published" -> 2; "Calories published" -> 1; else -> 0 }

    /** Pieces of a picture in which small print stays readable, or null when Java can't open it. */
    private fun tiles(a: Attachment): List<Attachment>? {
        val image = runCatching { ImageIO.read(Base64.getDecoder().decode(a.base64).inputStream()) }.getOrNull() ?: return null
        fun cuts(length: Int): List<IntRange> { val n = ceil(length / 1200.0).toInt().coerceIn(1, 4); val step = length / n; return (0 until n).map { maxOf(0, it * step - 60) until minOf(length, (it + 1) * step + 60) } }
        return cuts(image.height).flatMap { y -> cuts(image.width).map { x ->
            val w = x.last - x.first + 1; val h = y.last - y.first + 1
            val piece = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply { createGraphics().run { drawImage(image, -x.first, -y.first, java.awt.Color.WHITE, null); dispose() } }
            Attachment("image/jpeg", Base64.getEncoder().encodeToString(ByteArrayOutputStream().also { ImageIO.write(piece, "jpg", it) }.toByteArray()))
        } }
    }

    // ---- Reading menus ----

    /** [text] and [files] are for Gemini. [home] and [pictures] are the same menu for the AI at home, which can't open PDFs. */
    private class Refused(message: String) : IOException(message)
    private class Page(val id: String, val text: String?, val files: List<Attachment>, val home: String?, val pictures: List<Attachment>)
    private class Download(val type: String, val bytes: ByteArray, val url: HttpUrl)

    private class Link(val url: HttpUrl, val label: String, val depth: Int) {
        val nutrition = NUTRITION.containsMatchIn(url.encodedPath) || NUTRITION.containsMatchIn(label)
        val menu = (url.encodedPath.contains("menu", true) || label.length <= 25 && MENU.containsMatchIn(label)) && !NOT_MENU.containsMatchIn(url.encodedPath) && !NOT_MENU.containsMatchIn(label)
        val page = url.newBuilder().fragment(null).build().toString().trimEnd('/')
    }

    /** Reads a menu page, or starts at any page of a restaurant's site and follows its links to nutrition and menus. */
    private fun open(name: String, source: String, given: String? = null): Page {
        if (source == PHOTOS) return files(File(photos, name).listFiles().orEmpty().sortedBy { it.name }.mapNotNull { f -> kind(f.name)?.let { it to f.readBytes() } })
        val texts = ArrayList<String>(); val ids = ArrayList<String>(); val files = ArrayList<Pair<String, ByteArray>>(); val pictures = ArrayList<HttpUrl>()
        val todo = ArrayList<Link>(); val seen = HashSet<String>()

        fun read(d: Download, nutrition: Boolean, depth: Int) {
            seen += Link(d.url, "", 0).page
            kind(d.type)?.let { if (files.sumOf { f -> f.second.size } + d.bytes.size <= MAX_BYTES) files += it to d.bytes; return }
            val html = d.bytes.decodeToString()
            val seenText = RecipeReader.text(html); val listed = MenuReader.structured(html)
            // The list for search engines is the cleanest, unless only the page itself has the calories.
            fun calories(t: String) = Regex("""\d\s*(k?cal\b|calories)""", RegexOption.IGNORE_CASE).findAll(t).count()
            // The phone sends all of its pages at once.
            val most = if (given == null) MAX_TEXT else MAX_TEXT * 3
            val text = (if (listed.isEmpty() || calories(seenText) > 7 && calories(listed.joinToString("\n")) == 0) seenText else listed.joinToString("\n")).take(most)
            val found = (listed.isNotEmpty() || isMenu(text)) && texts.sumOf { it.length } < MAX_TEXT * 3
            if (found) {
                texts += text
                // Without its numbers, so that a price or date change alone doesn't mean reading it again.
                ids += digest((if (nutrition) text else text.lowercase().replace(Regex("[^a-z]+"), " ")).toByteArray())
            }
            val links = if (depth >= 2) emptyList() else Regex("""<a\b[^>]*?\shref\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(html)
                .mapNotNull { m -> d.url.resolve(m.groupValues[1].replace("&amp;", "&"))?.let { Link(secure(it), m.groupValues[2].replace(Regex("<[^>]*>"), " ").trim().take(60), depth + 1) } }
                .filter { l ->
                    val same = site(l.url.host) == site(d.url.host)
                    same || OTHER_SITES.none { site(l.url.host) == it } && (l.nutrition || l.url.encodedPath.endsWith(".pdf", true))
                }.toList()
            val menus = links.filter { it.menu }
            todo += links.filter { it.nutrition } + // A home page with a few specials isn't the menu, so its links to one still count.
                if (found && (depth > 0 || d.url.encodedPath.contains("menu", true))) menus.filter { MEALS.containsMatchIn(it.label) || MEALS.containsMatchIn(it.url.encodedPath) } else menus
            // Some places only post pictures of their menu.
            if (!found && (depth > 0 || menus.all { it.page in seen })) for (attribute in listOf("data-src", "src"))
                Regex("""<img\b[^>]*?\s$attribute\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(html).mapNotNullTo(pictures) { d.url.resolve(it.groupValues[1].replace("&amp;", "&"))?.let(::secure) }
        }

        read(given?.let { Download("text/html", it.toByteArray(), source.toHttpUrl()) } ?: get(source.toHttpUrl()), false, 0)
        if (given != null) todo.clear()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        var opened = 0
        while (opened < MAX_PAGES && System.nanoTime() < end) {
            todo.removeAll { it.page in seen }
            val next = todo.firstOrNull { it.nutrition } ?: todo.firstOrNull() ?: break
            seen += next.page; opened++
            runCatching { get(next.url) }.getOrNull()?.let { read(it, next.nutrition, next.depth) }
        }
        if (texts.isEmpty() && files.isEmpty()) pictures.distinct().filter { kind(it.encodedPath) != null && !Regex("logo|icon", RegexOption.IGNORE_CASE).containsMatchIn(it.encodedPath) }.take(40)
            .mapNotNull { u -> runCatching { get(u) }.getOrNull()?.let { d -> kind(d.type)?.let { it to d.bytes } } }.filter { it.second.size > 40_000 }.take(20).let { files += it }
        if (texts.isEmpty()) return files(files)
        val attached = if (files.isEmpty()) null else files(files)
        return Page(digest((ids + listOfNotNull(attached?.id)).sorted().joinToString().toByteArray()), texts.joinToString("\n\n"), attached?.files.orEmpty(),
            (texts + listOfNotNull(attached?.home)).joinToString("\n"), attached?.pictures.orEmpty())
    }

    private fun site(host: String) = host.split('.').takeLast(2).joinToString(".")
    private fun secure(u: HttpUrl) = if (homeNetwork || u.isHttps) u else u.newBuilder().scheme("https").build()

    /** Prices, calories, or a nutrition table. Pages left over from a website template don't count. */
    private fun isMenu(text: String) = !text.contains("lorem ipsum", true) && (Regex("""\$ ?\d|\b\d+\.\d\d\b""").findAll(text).count() >= 10 ||
        Regex("""\d\s*(k?cal\b|calories)""", RegexOption.IGNORE_CASE).findAll(text).count() >= 8 ||
        // Some print a bare "13" or "Pickle chips 10".
        Regex("appetizers|starters|entr[eé]es|sandwiches|salads|sides|desserts", RegexOption.IGNORE_CASE).containsMatchIn(text) && text.lines().count { Regex("""^(?:.*[a-zA-Z)] )?\d{1,2}(?:\.\d{1,2})?$""").matches(it.trim()) } >= 10 ||
        text.contains("calories", true) && Regex("protein|carb", RegexOption.IGNORE_CASE).containsMatchIn(text) && Regex("\\d+").findAll(text).count() >= 60)

    private fun files(found: List<Pair<String, ByteArray>>): Page {
        if (found.isEmpty()) throw IOException("no menu was found there. Try the address of its menu or nutrition page")
        if (found.sumOf { it.second.size } > MAX_BYTES) throw IOException("the menu files are over 14 MB together, so use smaller photos")
        fun attach(type: String, bytes: ByteArray) = Attachment(type, Base64.getEncoder().encodeToString(bytes))
        val texts = ArrayList<String>(); val pictures = ArrayList<Attachment>()
        for ((type, bytes) in found) if (type != "application/pdf") pictures += attach(type, bytes) else if (reader != null) {
            // Printed menus are often just pictures inside a PDF.
            val text = Pdf.text(bytes)
            if (text.count { it.isLetter() } > 200) texts += text else pictures += Pdf.pictures(bytes).map { attach("image/jpeg", it) }
        }
        return Page(digest(found.map { digest(it.second) }.sorted().joinToString().toByteArray()), null, found.map { attach(it.first, it.second) }, texts.joinToString("\n").ifEmpty { null }, pictures)
    }

    private fun kind(name: String) = name.lowercase().substringBefore(';').let { n -> when {
        n.endsWith("pdf") -> "application/pdf"; n.endsWith("jpg") || n.endsWith("jpeg") -> "image/jpeg"; n.endsWith("png") -> "image/png"; n.endsWith("webp") -> "image/webp"; else -> null
    } }

    private fun get(url: HttpUrl, client: OkHttpClient = http, key: String? = null): Download {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).apply { if (key != null) header("Authorization", "Bearer $key") }.build()
        try {
            client.newCall(request).execute().use { r ->
                if (r.code == 403) throw Refused("${url.host} doesn't let servers read its pages (403)")
                if (!r.isSuccessful) throw IOException(when (r.code) { 429 -> "${url.host} has had enough requests for now (429)"; else -> "${url.host} answered with error ${r.code}" })
                val source = r.body!!.source()
                if (source.request(MAX_BYTES + 1L)) throw IOException("that file is too large")
                return Download(r.header("Content-Type").orEmpty(), source.readByteArray(), r.request.url)
            }
        } catch (e: java.net.UnknownHostException) { throw IOException("${url.host} couldn't be found") }
    }
    private fun text(client: OkHttpClient, url: HttpUrl, key: String?) = get(url, client, key).bytes.decodeToString()

    // ---- What to follow ----

    private fun links(): Map<String, String> = readJson(linksFile, DEFAULTS)
    /** Place name to its link, or to [PHOTOS] when there is a folder of photos for it. */
    fun sources(): Map<String, String> = links() + photos.listFiles().orEmpty().filter { f -> f.isDirectory && f.list().orEmpty().any { kind(it) != null } }.associate { it.name to PHOTOS }

    fun add(name: String, link: String) {
        val url = link.trim().toHttpUrlOrNull()?.takeIf { it.isHttps }
        require(name.trim().length in 2..60 && name.none { it.isISOControl() }) { "Use 2 to 60 characters for the name." }
        requireNotNull(url) { "The link has to start with https://" }
        replace(linksFile, json.encodeToString(links().filterKeys { !it.equals(name.trim(), true) } + (name.trim() to url.toString())))
        checkSoon()
    }

    private val reading = ReentrantLock()

    /**
     * Reads a restaurant's website for someone using the app, and follows it from then on. Nothing is saved when that fails.
     * [given] is the page as their phone shows it, for sites that don't let servers in. Those can have several, so each adds to the menu.
     */
    fun follow(typed: String, link: String, given: String? = null): Pair<String, List<Food>> {
        val address = link.trim().let { if ("://" in it) it else "https://$it" }
        val url = address.toHttpUrlOrNull()?.takeIf { (homeNetwork || it.host.any { c -> c == '.' || c == ':' }) && it.toString().length < 500 }?.let(::secure) ?: throw LookupException("That website address doesn't look right.")
        val source = url.toString()
        try {
            val name = typed.filterNot { it.isISOControl() }.trim().take(60).ifEmpty { siteName(url, given) }
            val key = state.places.keys.firstOrNull { it.equals(name, true) } ?: name
            val page = open(key, source, given)
            val was = state.places[key]
            fun link() = replace(linksFile, json.encodeToString(links().filterKeys { !it.equals(key, true) } + (key to source)))
            // Whoever sees it finished second, this or the wait below, says what becomes of it.
            val left = AtomicBoolean()
            busy += key
            val job = worker.submit<Unit> {
                try {
                    reading.withLock {
                        val old = state.places[key]?.let { if (it.source == source) it else if (given != null) it.copy(source = source) else null } ?: Place(source)
                        val new = try { if (page.id == old.seen && old.dishes.isNotEmpty()) old.copy(checked = today().toString(), problem = null) else update(key, old, page, given != null) }
                            catch (e: Exception) {
                                if (left.getAndSet(true)) { println("$key: ${e.message}"); (state.places[key] ?: old).copy(problem = e.message ?: "$e", seen = old.seen) }
                                else { change { copy(places = if (was == null) places - key else places + (key to was)) }; throw e }
                            }
                        link(); change { copy(places = places + (key to new.copy(at = clock()))) }
                    }
                } finally { busy -= key }
            }
            try { job.get(wait, TimeUnit.SECONDS) }
            catch (e: TimeoutException) { if (left.getAndSet(true)) job.get() else { link(); println("$key: still reading its menu") } }
            return key to state.places[key]?.takeIf { it.source == source }?.dishes.orEmpty().map(::food)
        } catch (e: java.util.concurrent.ExecutionException) { val c = e.cause!!; println("${url.host}: ${c.message}"); if (c is LookupException) throw c; throw LookupException("Couldn't read that website: ${c.message}.") }
        catch (e: IOException) { println("${url.host}: ${e.message}"); throw LookupException("Couldn't read that website: ${e.message}.") }
    }

    /** "Pinchers" from the page's own label or its title. */
    private fun siteName(url: HttpUrl, given: String?): String {
        val html = given ?: get(url).takeIf { kind(it.type) == null }?.bytes?.decodeToString().orEmpty()
        val label = Regex("""<meta[^>]*og:site_name[^>]*>""", RegexOption.IGNORE_CASE).find(html)?.let { Regex("""content\s*=\s*("([^"]*)"|'([^']*)')""").find(it.value)?.groupValues?.let { g -> g[2] + g[3] } }
        val titles = Regex("""<title[^>]*>([^<]*)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1).orEmpty().split(Regex(" ([|–—-]|&[mn]dash;|&#821[12];) ")).filter { it.isNotBlank() }
        // "Gold Star | Cincinnati Chili" on goldstarchili.com is Gold Star.
        val title = titles.firstOrNull { t -> t.lowercase().filter { it.isLetterOrDigit() }.let { it.length >= 3 && it.take(8) in url.host.replace("-", "") } } ?: titles.lastOrNull()
        return RecipeReader.text(label?.ifBlank { null } ?: title ?: "").filterNot { it.isISOControl() }.trim().take(60).ifEmpty { url.host.removePrefix("www.").substringBefore('.').replaceFirstChar(Char::uppercase) }
    }

    fun remove(name: String): Boolean {
        val had = links().keys.firstOrNull { it.equals(name.trim(), true) } ?: return false
        replace(linksFile, json.encodeToString(links() - had)); checkSoon()
        return true
    }

    fun checkSoon() { nowFile.createNewFile() }

    // ---- Files ----

    @Synchronized private fun change(new: MenuState.() -> MenuState) { val s = state.new(); replace(stateFile, json.encodeToString(s)); state = s }
    private inline fun <reified T> readJson(file: File, otherwise: T): T = if (!file.exists()) otherwise else
        try { json.decodeFromString<T>(file.readText()) } catch (e: IllegalArgumentException) { println("${file.name} can't be read, so it was ignored."); otherwise }
    private fun replace(file: File, text: String) {
        val temp = File(file.path + ".tmp").apply { writeText(text) }
        Files.setPosixFilePermissions(temp.toPath(), PosixFilePermissions.fromString("rw-r--r--"))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        const val PHOTOS = "photos"
        private const val HOME = "Home estimate"
        private const val FRESH = 3_600_000L
        const val LIVE_SOURCE = "HealthyFastFood"
        private const val NEW_DAYS = 30
        private const val AGENT = "MacroTrack-homeserver/1.7"
        private const val MAX_BYTES = 14_000_000
        private const val MAX_TEXT = 60_000
        private const val MAX_PAGES = 8
        private val NUTRITION = Regex("nutrition|calorie", RegexOption.IGNORE_CASE)
        private val MENU = Regex("menu|\\b(food|dinner|lunch|breakfast|brunch|entrees)\\b", RegexOption.IGNORE_CASE)
        private val MEALS = Regex("breakfast|brunch|lunch|dinner|dessert|appetizer|kids|food", RegexOption.IGNORE_CASE)
        private val NOT_MENU = Regex("drink|wine|beer|cocktail|beverage|catering|gift|career|gluten|\\bgf\\b|wp-json|\\.(jpg|png|webp)$", RegexOption.IGNORE_CASE)
        /** Ordering and social sites, which don't let servers read them. */
        private val OTHER_SITES = listOf("doordash.com", "ubereats.com", "grubhub.com", "toasttab.com", "facebook.com", "instagram.com", "google.com", "opentable.com", "yelp.com", "postmates.com", "twitter.com", "x.com", "tiktok.com", "youtube.com")
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
        /** Where to look for a listing of a place that refuses servers. */
        private val CITIES = listOf("oh/cincinnati", "oh/harrison", "in/lawrenceburg", "ky/newport", "ky/covington", "ky/florence", "ky/fort-thomas", "ky/burlington", "ky/union", "ky/hebron", "fl/bonita-springs", "fl/estero", "fl/naples", "fl/fort-myers")

        /** Local places around Cincinnati and Bonita Springs that aren't in the chain lists. */
        val DEFAULTS = mapOf(
            "Pinchers" to "https://www.pinchersusa.com/menu/",
            "Doc Ford's" to "https://docfords.com/menu/",
            "El Nopal" to "https://www.elnopalmex.com/full-menu/",
            "Valle Escondido" to "https://www.valleescondidomexicangrill.com/menu",
            "Montgomery Inn" to "https://www.montgomeryinn.com/the-original-menus/",
        )

        private fun isPrivate(a: InetAddress): Boolean {
            val b = a.address.map { it.toInt() and 255 }
            return a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || a.isMulticastAddress ||
                (if (b.size == 16) b[0] and 254 == 252 else b[0] == 0 || b[0] == 100 && b[1] in 64..127)
        }
        /** A web page must not be able to point the server at devices on the home network, so those are refused before connecting. */
        private object OutsideOnly : SocketFactory() {
            override fun createSocket() = object : Socket() {
                override fun connect(to: SocketAddress, timeout: Int) {
                    if (isPrivate((to as InetSocketAddress).address)) throw IOException("that address is on the home network")
                    super.connect(to, timeout)
                }
            }
            override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: String, port: Int, from: InetAddress, fromPort: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: InetAddress, port: Int, from: InetAddress, fromPort: Int) = throw UnsupportedOperationException()
        }
        private fun digest(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        private fun JsonObject.string(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

        fun csv(text: String): List<List<String>> {
            val rows = ArrayList<List<String>>(); var row = ArrayList<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
            fun endRow() { row += cell.toString(); cell.clear(); if (row.size > 1) rows += row; row = ArrayList() }
            val t = text.removePrefix("\uFEFF")
            while (i < t.length) {
                val c = t[i++]
                when {
                    quoted && c == '"' && t.getOrNull(i) == '"' -> { cell.append('"'); i++ }
                    c == '"' -> quoted = !quoted
                    quoted -> cell.append(c)
                    c == ',' -> { row += cell.toString(); cell.clear() }
                    c == '\n' -> endRow()
                    c != '\r' -> cell.append(c)
                }
            }
            endRow()
            return rows
        }
    }
}

/** PDFs for the AI at home, by way of poppler's tools. Without them it's as if the PDF were empty. */
private object Pdf {
    fun text(bytes: ByteArray) = run(bytes) { folder, pdf -> listOf("pdftotext", "-layout", "-l", "12", pdf, "$folder/out.txt") }.singleOrNull()?.decodeToString()?.replace('\u000c', '\n').orEmpty()
    fun pictures(bytes: ByteArray) = run(bytes) { folder, pdf -> listOf("pdftoppm", "-jpeg", "-r", "130", "-scale-to", "2200", "-l", "6", pdf, "$folder/out") }

    private fun run(bytes: ByteArray, command: (File, String) -> List<String>): List<ByteArray> {
        val folder = Files.createTempDirectory("pdf").toFile()
        try {
            val pdf = File(folder, "in.pdf").apply { writeBytes(bytes) }
            val p = ProcessBuilder(command(folder, pdf.path)).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); return emptyList() }
            return folder.listFiles().orEmpty().filter { it.name.startsWith("out") }.sortedBy { it.name }.map { it.readBytes() }
        } catch (e: IOException) { println("PDF tools are missing: ${e.message}"); return emptyList() }
        finally { folder.deleteRecursively() }
    }
}

/** menu list | menu add NAME LINK | menu remove NAME | menu check */
fun menuCommand(args: List<String>, folder: File): Int {
    val menus = Menus(folder, OkHttpClient(), null)
    val name = args.getOrNull(1)
    when {
        args.firstOrNull() == "list" -> {
            val s = menus.state
            println("Last check: ${s.day.ifEmpty { "not yet" }}. ${s.chains.size} chains are looked up live.")
            for ((n, source) in menus.sources()) {
                val p = s.places[n]
                println("$n: " + (if (p == null) "waiting for the next check" else "${p.dishes.size} dishes" + (if (p.checked.isEmpty()) "" else ", checked ${p.checked}") + (p.problem?.let { ", problem: $it" } ?: "")) + "\n    $source")
            }
        }
        args.firstOrNull() == "add" && args.size == 3 -> {
            try { menus.add(name!!, args[2]) } catch (e: IllegalArgumentException) { System.err.println(e.message); return 1 }
            println("Added. The server reads it within a few minutes. See the result with: menu list")
        }
        args.firstOrNull() == "remove" && name != null -> println(if (menus.remove(name)) "Removed $name." else "There is no link for $name.")
        args.firstOrNull() == "check" -> { menus.checkSoon(); println("The server starts checking within a minute.") }
        else -> { println("menu list              show local places and any problems\nmenu add \"NAME\" LINK    follow a restaurant's menu page\nmenu remove \"NAME\"      stop following it\nmenu check             check now instead of waiting for tomorrow"); return 1 }
    }
    return 0
}
