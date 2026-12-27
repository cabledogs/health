package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private val json = Json { ignoreUnknownKeys = true }

internal fun JsonElement?.obj() = this as? JsonObject
internal fun JsonElement?.arr() = (this as? JsonArray).orEmpty()
internal fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull
/** Open Food Facts sends some numbers as strings. */
internal fun JsonElement?.num() = (this as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

/** Packaged products by barcode or name from Open Food Facts, with USDA's branded foods as a second source for barcodes. */
class FoodDatabase(
    private val http: OkHttpClient,
    private val offBase: String = "https://world.openfoodfacts.org",
    private val usdaBase: String = "https://api.nal.usda.gov",
    private val retryMillis: Long = 700,
    private val patienceMillis: Long = 1500,
) {
    // ---- Barcodes ----

    /** Returns null when neither database knows the product. */
    fun barcode(code: String): Food? {
        val digits = code.filter { it.isDigit() }
        if (digits.length < 6) return null
        // If one service is down, the other may still have it.
        val off = runCatching { openFoodFacts(digits) }
        off.getOrNull()?.let { return it }
        val usda = runCatching { usdaBarcode(digits) }
        usda.getOrNull()?.let { return it }
        (off.exceptionOrNull() ?: usda.exceptionOrNull())?.let { throw it }
        return null
    }

    private fun openFoodFacts(code: String): Food? {
        val url = "$offBase/api/v2/product/$code".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "product_name,brands,serving_size,serving_quantity,nutriments").build()
        val body = get(Request.Builder().url(url), notFoundIsNull = true) ?: return null
        return body["product"].obj()?.let { product(it, "Product $code") }
    }

    private val recent = object : LinkedHashMap<String, List<Food>>(16, .75f, true) { override fun removeEldestEntry(eldest: Map.Entry<String, List<Food>>) = size > 50 }

    /**
     * Products whose name or brand matches, in the database's order. Open Food Facts is asked first and can be slow or answer with
     * a brief 503, so USDA is asked as well as soon as it falters, and the first one with an answer wins.
     */
    fun search(text: String): List<Food> {
        val key = text.trim().lowercase()
        synchronized(recent) { recent[key] }?.let { return it }
        val events = LinkedBlockingQueue<Event>()
        background {
            for (attempt in 0..2) {
                try { events += Event(true, searchOpenFoodFacts(text)); return@background }
                catch (e: BusyException) { if (attempt == 2) events += Event(true, problem = e) else { events += Event(false); Thread.sleep(retryMillis) } }
                catch (e: Exception) { events += Event(true, problem = e); return@background }
            }
        }
        var running = 1; var asked = false; var problem: Exception? = null
        while (running > 0) {
            val e = if (asked) events.take() else events.poll(patienceMillis, TimeUnit.MILLISECONDS)
            if (e != null && e.last) { running--; if (e.problem != null) problem = problem ?: e.problem }
            if (e != null && e.foods.isNotEmpty()) { synchronized(recent) { recent[key] = e.foods }; return e.foods }
            if (!asked) {
                asked = true; running++
                background {
                    // USDA only adds to the first answer, so its own problems aren't reported.
                    events += Event(true, runCatching { search(text.trim().unaccented(), "Branded", 25, allWords = true).map(::branded).distinctBy { Triple(it.name.squash(), it.serving, it.perServing) } }.getOrDefault(emptyList()))
                }
            }
        }
        problem?.let { throw it as? LookupException ?: LookupException("The food database had a problem. Try again shortly.", it) }
        return emptyList()
    }

    private class Event(val last: Boolean, val foods: List<Food> = emptyList(), val problem: Exception? = null)
    private fun background(work: () -> Unit) { Thread(work).apply { isDaemon = true }.start() }

    private class BusyException(message: String) : LookupException(message)

    private fun searchOpenFoodFacts(text: String): List<Food> {
        val url = "$offBase/cgi/search.pl".toHttpUrl().newBuilder()
            .addQueryParameter("search_terms", text.trim()).addQueryParameter("search_simple", "1").addQueryParameter("action", "process")
            .addQueryParameter("json", "1").addQueryParameter("page_size", "30")
            .addQueryParameter("fields", "product_name,brands,serving_size,serving_quantity,nutriments").build()
        return get(Request.Builder().url(url))?.get("products").arr().mapNotNull { it.obj()?.let { p -> product(p, null) } }
            .distinctBy { Triple(it.name.squash(), it.serving, it.perServing) }
    }

    private fun product(p: JsonObject, unnamed: String?): Food? {
        val n = p["nutriments"].obj() ?: return null
        fun macros(suffix: String): Macros? {
            val kcal = n["energy-kcal_$suffix"].num() ?: n["energy_$suffix"].num()?.let { it / 4.184 } ?: return null
            return Macros(kcal, n["carbohydrates_$suffix"].num() ?: 0.0, n["fat_$suffix"].num() ?: 0.0, n["proteins_$suffix"].num() ?: 0.0)
        }
        val per100 = macros("100g")
        val grams = p["serving_quantity"].num()?.takeIf { it > 0 }
        val serving = macros("serving") ?: if (per100 != null && grams != null) per100 * (grams / 100) else null
        val brand = p["brands"].str()?.substringBefore(',')?.trim().orEmpty()
        val title = p["product_name"].str()?.trim().orEmpty()
        val name = (if (title.squash().startsWith(brand.squash())) title else "$brand $title").trim().ifBlank { unnamed } ?: return null
        return when {
            serving != null -> Food(name, p["serving_size"].str()?.ifBlank { null } ?: grams?.let { "${Numbers.trim(it)} g" } ?: "1 serving",
                serving, source = "Open Food Facts")
            per100 != null -> Food(name, "100 g", per100, source = "Open Food Facts",
                note = "This product has no serving size on file, so amounts are per 100 g.")
            else -> null
        }
    }

    private fun usdaBarcode(code: String): Food? {
        val key = code.trimStart('0')
        return search(code, "Branded", 10).firstOrNull { it["gtinUpc"].str()?.trimStart('0') == key }?.let(::branded)
    }

    private fun branded(f: JsonObject): Food {
        val per100 = nutrients(f)
        val size = f["servingSize"].num()
        val unit = f["servingSizeUnit"].str()?.lowercase().orEmpty()
        val metric = unit in setOf("g", "grm", "ml", "mlt")
        val name = listOfNotNull(f["brandName"].str() ?: f["brandOwner"].str(), f["description"].str()).joinToString(" ").tidy()
        if (size == null || !metric) return Food(name, "100 g", per100, source = "USDA")
        val shortUnit = if (unit.startsWith("m")) "ml" else "g"
        val house = f["householdServingFullText"].str()?.ifBlank { null }
        val label = if (house != null) "${house.lowercase()} (${Numbers.trim(size)} $shortUnit)" else "${Numbers.trim(size)} $shortUnit"
        return Food(name, label, per100 * (size / 100), source = "USDA")
    }

    // ---- Plumbing ----

    private fun search(query: String, types: String, size: Int, allWords: Boolean = false): List<JsonObject> {
        val url = "$usdaBase/fdc/v1/foods/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", query).addQueryParameter("dataType", types)
            .addQueryParameter("pageSize", "$size").addQueryParameter("requireAllWords", "$allWords").build()
        return get(usda(url.toString()))?.get("foods").arr().mapNotNull { it.obj() }
    }

    private fun usda(url: String) = Request.Builder().url(url).header("X-Api-Key", "DEMO_KEY")

    private fun nutrients(f: JsonObject): Macros {
        val by = f["foodNutrients"].arr().mapNotNull { it.obj() }.associate { it["nutrientId"].num()?.toInt() to (it["value"].num() ?: 0.0) }
        val m = Macros(0.0, by[1005] ?: 0.0, by[1004] ?: 0.0, by[1003] ?: 0.0)
        // Foundation foods list energy under the Atwater ids instead of 1008.
        return m.copy(kcal = by[1008] ?: by[2048] ?: by[2047] ?: m.impliedKcal)
    }

    private fun get(b: Request.Builder, notFoundIsNull: Boolean = false) = fetch(b, notFoundIsNull)?.obj()

    private fun fetch(b: Request.Builder, notFoundIsNull: Boolean): JsonElement? {
        val request = b.header("User-Agent", "MacroTrack/1.0 (Android)").build()
        try {
            http.newCall(request).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.code == 404 && notFoundIsNull) return null
                if (r.code == 429) throw LookupException("The food database is busy. Try again later, or take a photo of the label.")
                if (r.code >= 500) throw BusyException("The food database is busy. Try again shortly.")
                if (!r.isSuccessful) throw LookupException("The food database had a problem (${r.code}). Try again shortly.")
                return json.parseToJsonElement(text)
            }
        } catch (e: IOException) {
            throw LookupException("Couldn't reach the food database. Check your connection.", e)
        } catch (e: kotlinx.serialization.SerializationException) {
            throw LookupException("The food database sent something unreadable. Try again shortly.", e)
        }
    }
}

internal fun String.unaccented() = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
internal fun String.squash() = lowercase().unaccented().filter { it.isLetterOrDigit() }

/** USDA shouts brand names in capitals. */
internal fun String.tidy(): String = split(" ").filter { it.isNotEmpty() }.joinToString(" ") { w ->
    if (w.trim(',') in setOf("KFC", "BLT")) w
    else if (Regex("Mc[A-Z']{2,}").matches(w)) "Mc" + w[2] + w.substring(3).lowercase()
    else if (w.length > 2 && w == w.uppercase() && w.any { it.isLetter() }) w.lowercase().replaceFirstChar { it.uppercase() } else w
}
