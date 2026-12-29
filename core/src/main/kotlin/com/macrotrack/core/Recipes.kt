package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** What a recipe page says about itself. [perServing] is only set when the page publishes calories and all three macros. */
data class Recipe(val name: String, val servings: Double?, val ingredients: List<String>, val perServing: Macros?, val pageText: String,
    /** Stars out of 5, and how many people gave them. */
    val rating: Double? = null, val ratings: Int = 0, val image: String? = null, val minutes: Int? = null) {
    /** The published nutrition as a food, or null when it has to be worked out from the ingredients. */
    fun published(): Food? = perServing?.let { m ->
        val off = kotlin.math.abs(m.impliedKcal - m.kcal) > maxOf(60.0, m.kcal * .25)
        Food(name, serving(servings), m, source = "Recipe page", note = when {
            off -> "The page's calories and macros don't match each other, so check them."
            m.kcal > 1800 -> "That's a lot for one serving. The page may have listed the whole recipe."
            else -> null
        })
    }

    /** What to send for an estimate. */
    fun asText() = if (ingredients.isEmpty()) pageText else "$name\n" + (servings?.let { "Serves ${Numbers.trim(it)}\n" } ?: "") + ingredients.joinToString("\n")

    companion object {
        fun serving(servings: Double?) = if (servings == null) "1 serving" else "1 serving (recipe makes ${Numbers.trim(servings)})"
    }
}

/** Reads recipe pages. Most sites describe their recipes in schema.org's format, which needs no AI. */
object RecipeReader {
    internal const val AGENT = "Mozilla/5.0 (Linux; Android) MacroTrack"
    private const val MAX_BYTES = 6_000_000L
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    /** The first web address in shared or typed text. */
    fun findLink(text: String): String? = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(text)?.value?.trimEnd('.', ',', ')', '"', '\'', '>', ']')

    fun fetch(http: OkHttpClient, link: String): Recipe {
        val url = link.toHttpUrlOrNull()?.newBuilder()?.scheme("https")?.build() ?: throw LookupException("That link doesn't look right.")
        val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", "text/html").build()
        try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw LookupException(if (r.code == 404 || r.code == 410) "That page doesn't exist any more." else "That site wouldn't open for the app. Copy the recipe and paste it here instead.")
                val source = r.body!!.source()
                source.request(MAX_BYTES)
                val bytes = source.buffer.let { it.readByteArray(minOf(it.size, MAX_BYTES)) }
                return parse(bytes.toString(r.body!!.contentType()?.charset() ?: Charsets.UTF_8))
            }
        } catch (e: IOException) { throw LookupException("Couldn't open that link. Check your connection.", e) }
    }

    /** The words on a page, without menus and scripts. */
    fun text(html: String) = plain(html.replace(Regex("""<(script|style|nav|footer|noscript|svg)\b.*?</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ").replace(Regex("""</(li|p|div|h\d|tr)>|<br[^>]*>""", RegexOption.IGNORE_CASE), "\n"))

    fun parse(html: String): Recipe {
        val found = Regex("""<script[^>]*application/ld\+json[^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(html)
            .mapNotNull { m -> runCatching { json.parseToJsonElement(m.groupValues[1].replace(Regex("""^\s*(<!--|//<!\[CDATA\[)|(-->|//\]\]>)\s*$"""), "").replace(Regex("\\p{Cntrl}"), " ").trim().trimEnd(';')) }.getOrNull() }
            .flatMap { recipes(it) }.toList()
        val text = text(html)
        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)?.let { plain(it.groupValues[1]) }.orEmpty().ifBlank { "Recipe" }
        val r = found.firstOrNull { it.nutrition() != null } ?: found.maxByOrNull { strings(it["recipeIngredient"]).size }
        if (r != null) return Recipe(strings(r["name"]).firstOrNull() ?: title, servings(r["recipeYield"] ?: r["yield"]),
            strings(r["recipeIngredient"] ?: r["ingredients"]), r.nutrition(), text.take(MAX_TEXT), r.rating(), r.ratings(), r.image(), r.minutes())
        // Older sites mark the same facts on the page itself.
        fun marked(name: String) = Regex("""<[^>]*itemprop\s*=\s*["']?$name\b[^>]*>([^<]*)""", RegexOption.IGNORE_CASE).findAll(html)
            .map { m -> plain(Regex("""\bcontent\s*=\s*"([^"]*)"""").find(m.value)?.groupValues?.get(1) ?: m.groupValues[1]) }.filter { it.isNotBlank() }.toList()
        fun one(name: String) = marked(name).firstOrNull()
        return Recipe(title, one("recipeYield")?.let(::leadingNumber), marked("recipeIngredient").ifEmpty { marked("ingredients") },
            macros(one("calories"), one("carbohydrateContent"), one("fatContent"), one("proteinContent")), text.take(MAX_TEXT))
    }

    private fun recipes(e: JsonElement): List<JsonObject> = when (e) {
        is JsonArray -> e.flatMap { recipes(it) }
        is JsonObject -> if (strings(e["@type"]).any { it.substringAfterLast('/') == "Recipe" }) listOf(e) else e.values.flatMap { recipes(it) }
        else -> emptyList()
    }

    private fun JsonObject.stars() = this["aggregateRating"].let { if (it is JsonArray) it.firstOrNull() else it }.obj()
    private fun JsonObject.rating(): Double? = stars()?.let { s -> amount(strings(s["ratingValue"]).firstOrNull())?.times(5 / (amount(strings(s["bestRating"]).firstOrNull())?.takeIf { it > 0 } ?: 5.0)) }?.takeIf { it in 0.1..5.0 }
    private fun JsonObject.ratings() = stars()?.let { s -> amount(strings(s["ratingCount"]).firstOrNull() ?: strings(s["reviewCount"]).firstOrNull()) }?.toInt() ?: 0
    private fun JsonObject.image(): String? = this["image"].let { if (it is JsonArray) it.firstOrNull() else it }.let { it.obj()?.get("url") ?: it }.let { strings(it).firstOrNull() }?.takeIf { it.startsWith("https://") }
    /** Reads "PT1H30M". */
    private fun JsonObject.minutes(): Int? = strings(this["totalTime"]).firstOrNull()?.let { Regex("""P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?.*""").matchEntire(it) }?.destructured?.let { (d, h, m) -> (d.toIntOrNull() ?: 0) * 1440 + (h.toIntOrNull() ?: 0) * 60 + (m.toIntOrNull() ?: 0) }?.takeIf { it > 0 }

    private fun JsonObject.nutrition(): Macros? {
        val n = this["nutrition"].let { if (it is JsonArray) it.firstOrNull() else it }.obj() ?: return null
        fun s(k: String) = strings(n[k]).firstOrNull()
        return macros(s("calories"), s("carbohydrateContent"), s("fatContent"), s("proteinContent"))
    }

    /** Sites that don't know a value often publish 0 for all of them. */
    private fun macros(kcal: String?, carbs: String?, fat: String?, protein: String?): Macros? {
        val energy = amount(kcal)?.let { if (kcal!!.contains("kj", true) && !kcal.contains("cal", true)) it / 4.184 else it } ?: return null
        val all = listOf(carbs, fat, protein).map(::amount)
        if (all.count { it == null } > 1) return null
        val m = Macros(energy, all[0] ?: 0.0, all[1] ?: 0.0, all[2] ?: 0.0)
        // Some leave out what's zero. The calories show whether that's what happened.
        if (null in all && kotlin.math.abs(m.impliedKcal - energy) > maxOf(15.0, energy * .1)) return null
        return m.takeIf { it.kcal > 0 && it.impliedKcal > 0 }
    }

    /** Reads "1,024 kcal", "12,5 g" and "< 1 g". */
    private fun amount(s: String?): Double? = s?.let { Regex("""\d[\d.,]*""").find(it)?.value?.trimEnd('.', ',') }
        ?.let { n -> if (Regex("""\d{1,3}(,\d{3})+(\.\d+)?""").matches(n)) n.replace(",", "") else n.replace(',', '.') }?.toDoubleOrNull()

    private fun servings(e: JsonElement?): Double? = strings(e).let { all -> all.firstOrNull { Regex("serv|person|people|portion", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: all.firstOrNull() }?.let(::leadingNumber)
    private fun leadingNumber(s: String) = amount(s)?.takeIf { it in 0.5..200.0 }

    private fun strings(e: JsonElement?): List<String> = when (e) {
        is JsonArray -> e.flatMap { strings(it) }
        is JsonPrimitive -> listOfNotNull(e.contentOrNull?.let(::plain)?.ifBlank { null })
        else -> emptyList()
    }

    private val entities = mapOf("amp" to "&", "quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">", "nbsp" to " ", "frac12" to "½", "frac14" to "¼", "frac34" to "¾", "deg" to "°", "eacute" to "é", "egrave" to "è", "ntilde" to "ñ", "rsquo" to "’", "lsquo" to "‘", "ndash" to "–", "mdash" to "—", "hellip" to "…")
    private fun decode(s: String) = Regex("""&(#x?[0-9a-fA-F]+|\w+);""").replace(s) { m ->
        val k = m.groupValues[1]
        val code = if (k.startsWith("#x", true)) k.drop(2).toIntOrNull(16) else if (k.startsWith("#")) k.drop(1).toIntOrNull() else null
        if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else entities[k] ?: m.value
    }
    /** Decoded twice because many sites escape text that was already escaped. */
    private fun plain(s: String) = decode(decode(s.replace(Regex("<[^>]*>"), " "))).replace(Regex("[ \\t\\u00a0]+"), " ").replace(Regex("\\s*\\n\\s*"), "\n").trim()

    const val MAX_TEXT = 20_000
}
