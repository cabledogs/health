package com.macrotrack.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Where a recipe from the web came from. [ingredients] are the page's own lines for the whole recipe, which [makes] this many servings. The directions stay on the site. */
@Serializable data class WebPage(val link: String, val site: String, val image: String? = null, val rating: Double? = null, val ratings: Int = 0, val minutes: Int? = null, val makes: Double? = null, val ingredients: List<String> = emptyList()) {
    val good get() = rating != null && rating >= WebRecipes.GOOD
}

/** Searches recipe sites that let apps search them and publish their ratings and nutrition. */
class WebRecipes(http: OkHttpClient, internal val sites: Map<String, String> = SITES) {
    internal val http: OkHttpClient = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    /** [missing] are the sites that didn't answer. */
    class Found(val recipes: List<PlanIdea>, val missing: List<String>)

    /** Only recipes rated [GOOD] or better that suit the user. [onNews] gets what there is so far, best first. */
    fun search(text: String, diet: Diet, avoid: Avoided, cuisine: String? = null, quick: Boolean = false, onNews: (List<PlanIdea>) -> Unit = {}): Found {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val words = Cookbook.words(text)
            val lists = sites.map { (site, base) -> site to pool.submit(Callable { links(base, "$text ${cuisine.orEmpty()}".trim()) }) }
            val missing = ArrayList<String>(); val found = LinkedHashMap<String, PlanIdea>()
            val pages = lists.flatMap { (site, f) ->
                val links = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { missing += site; emptyList() }
                links.map { l -> pool.submit(Callable { runCatching { idea(RecipeReader.fetch(this.http, l), l, site) }.getOrNull() }) }
            }
            for (f in pages) {
                val i = f.get() ?: continue; val p = i.page!!
                val inIt = (p.ingredients + i.name).joinToString(" ").lowercase()
                if (!p.good || quick && (p.minutes ?: 99) > 20 || words.any { it !in inIt } || !Cookbook.allowed(p.ingredients, i.total, diet, avoid)) continue
                if (found.putIfAbsent(p.link, i) == null) onNews(sorted(found.values, words))
            }
            return Found(sorted(found.values, words), missing)
        } finally { pool.shutdownNow() }
    }

    internal fun links(base: String, text: String): List<String> {
        val url = "$base/wp-json/wp/v2/posts".toHttpUrl().newBuilder().addQueryParameter("search", text).addQueryParameter("orderby", "relevance").addQueryParameter("per_page", "8").addQueryParameter("_fields", "link").build()
        http.newCall(Request.Builder().url(url).header("User-Agent", RecipeReader.AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("$url said ${r.code}")
            return try { Json.parseToJsonElement(r.body!!.string()).jsonArray.mapNotNull { it.jsonObject["link"]?.jsonPrimitive?.contentOrNull } } catch (e: IllegalArgumentException) { throw IOException("$url didn't send a list", e) }
        }
    }

    companion object {
        const val GOOD = 4.8
        val SITES = mapOf("Salt & Lavender" to "https://www.saltandlavender.com", "Skinnytaste" to "https://www.skinnytaste.com", "Well Plated" to "https://www.wellplated.com",
            "RecipeTin Eats" to "https://www.recipetineats.com", "Natasha's Kitchen" to "https://natashaskitchen.com")

        /** What's named after the search comes first. After that, ten people's 4.9 says more than one person's 5. */
        private fun sorted(l: Collection<PlanIdea>, words: List<String>) = l.sortedWith(compareByDescending<PlanIdea> { i -> words.all { it in i.name.lowercase() } }.thenByDescending { it.page!!.let { p -> (p.rating!! * p.ratings + 4.5 * 10) / (p.ratings + 10) } })

        /** Null when the page doesn't publish nutrition for a serving. */
        fun idea(r: Recipe, link: String, site: String): PlanIdea? {
            val food = r.published() ?: return null
            return PlanIdea(r.name, listOf(food.copy(source = site)), page = WebPage(link, site, r.image, r.rating, r.ratings, r.minutes, r.servings, r.ingredients))
        }
    }
}
