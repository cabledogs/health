package com.macrotrack.core

import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Picks recipes from the web by what's in the kitchen. */
object Pantry {
    /** What they have, and what they said they don't want: "rice, onions, no mushrooms". */
    class Have(val items: List<String>, val no: List<String>)

    fun read(text: String): Have {
        val parts = text.lowercase().split(Regex("[,;.\\n]+|\\band\\b")).map { it.trim().removePrefix("some ").removePrefix("a ").trim() }.filter { it.isNotBlank() }
        val (no, yes) = parts.partition { Regex("^(?:no|not|without|don't|nothing with)\\b").containsMatchIn(it) }
        return Have(yes.distinct().take(20), no.map { it.replace(Regex("^(?:no|not|without|don't (?:want|like|have|use)|nothing with|don't)\\s+(?:any )?"), "") }.filter { it.isNotBlank() })
    }

    private fun words(s: String) = Cookbook.words(s).filter { it !in FILLER }
    private val FILLER = setOf("fresh", "frozen", "canned", "can", "of", "cooked", "raw", "leftover", "boneless", "skinless", "lean", "extra", "white")
    private fun names(line: String, food: String): Boolean {
        val w = words(food); if (w.isEmpty()) return false
        val l = line.lowercase()
        return w.all { Regex("\\b${Regex.escape(it)}(?:e?s)?\\b").containsMatchIn(l) } && !(NOT_IT[w.last()]?.containsMatchIn(l) ?: false)
    }
    /** Things named after a food that aren't it. */
    private val NOT_IT = mapOf("chicken" to Regex("chicken (?:broth|stock|bouillon)"), "beef" to Regex("beef (?:broth|stock|bouillon)"), "rice" to Regex("rice (?:vinegar|wine|noodle)|cauliflower rice"), "tomato" to Regex("tomato (?:paste|sauce)"),
        "onion" to Regex("onion powder"), "garlic" to Regex("garlic (?:powder|salt)"), "potato" to Regex("potato starch"), "corn" to Regex("corn ?starch"), "milk" to Regex("coconut milk|almond milk"), "butter" to Regex("peanut butter|butter lettuce"), "bean" to Regex("green bean|vanilla bean"), "fish" to Regex("fish sauce"))

    /** Which of [have] a recipe uses, leaving out what every kitchen has. */
    fun uses(p: WebPage, have: List<String>) = have.filter { h -> h !in COMMON && p.ingredients.any { names(it, h) } }

    private val KINDS = mapOf(
        "fish" to Regex("\\b(?:salmon|cod|tilapia|halibut|mahi|trout|snapper|haddock|tuna|catfish|fish)\\b"), "steak" to Regex("\\b(?:steaks?|sirloin|rib-?eye|flank|new york strip|filet mignon)\\b"),
        "egg" to Regex("\\b(?:eggs?|omelet(?:te)?|frittata|quiche|shakshuka|huevos)\\b"), "bean" to Regex("\\b(?:beans?|chili)\\b"), "cheese" to Regex("\\b(?:cheese|cheesy|mozzarella|halloumi|feta|parmesan)\\b"),
        "pork" to Regex("\\b(?:pork|ham|carnitas)\\b"), "sausage" to Regex("\\b(?:sausages?|chorizo|kielbasa|andouille|bratwurst)\\b"))
    /** Eggs, beans and cheese go into nearly everything, so for those the dish has to be named after them. */
    private val IN_NAME = setOf("egg", "bean", "cheese", "steak")

    /** Dishes called a steak or beans that are something else. */
    private val OTHERS = mapOf("steak" to Regex("\\b(?:pork|tuna|chicken|fish|salmon|swordfish|cauliflower|cabbage|ham|turkey) steaks?\\b"), "bean" to Regex("\\b(?:green|string|french) beans?\\b"))

    /** Whether [protein] is what the dish is made of, not a splash of its broth. */
    fun main(protein: String, name: String, ingredients: List<String>): Boolean {
        val w = words(protein); val last = w.lastOrNull() ?: return true
        val kind = KINDS[last]?.takeIf { w.size == 1 } ?: return ingredients.any { names(it, protein) } && (w.last() !in IN_NAME || name.contains(last, true))
        return if (last in IN_NAME) kind.containsMatchIn(OTHERS[last]?.let { name.lowercase().replace(it, "") } ?: name.lowercase()) else ingredients.any { kind.containsMatchIn(it.lowercase()) && !(NOT_IT[last]?.containsMatchIn(it.lowercase()) ?: false) }
    }

    /** Searches to make, the most telling first. */
    fun searches(r: PlanRequest): List<String> {
        val p = r.protein.trim().lowercase(); val have = read(r.have).items.filter { words(it).isNotEmpty() && it !in COMMON }
        val meal = if (r.meal.equals("Breakfast", true)) "breakfast" else null
        return (listOfNotNull(meal?.let { "$p $it" }, r.cuisine.takeIf { it.isNotBlank() }?.let { "$p ${it.lowercase()}" }) + have.take(3).map { "$p $it" } + p).distinct().take(5)
    }
    private val COMMON = setOf("salt", "pepper", "oil", "olive oil", "butter", "garlic", "flour", "sugar", "water", "milk", "eggs", "egg")

    /** Better matches score higher: what they have, then closeness to the meal's target, then the rating. */
    fun score(i: PlanIdea, r: PlanRequest, hits: Int): Double {
        val have = read(r.have).items; val p = i.page!!
        val near = if (r.budget.kcal <= 0) 0.0 else Math.abs(i.total.kcal - r.budget.kcal).div(r.budget.kcal).coerceAtMost(1.0) + (1 - i.total.protein / r.budget.protein.coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
        return uses(p, have).size * 1.6 + hits * 0.4 - near * 1.2 + ((p.rating ?: 4.5) - 4.5) * p.ratings / (p.ratings + 30.0)
    }
}

/** Recipes made mostly from [r]'s protein, those that use more of what they have first. */
fun WebRecipes.fromPantry(r: PlanRequest, onNews: (List<PlanIdea>) -> Unit = {}): WebRecipes.Found {
    val pool = Executors.newFixedThreadPool(8)
    try {
        val no = Pantry.read(r.have).no; val avoid = r.avoid.copy(words = (listOf(r.avoid.words) + no).joinToString())
        val asked = Pantry.searches(r).flatMap { q -> sites.map { (site, base) -> site to pool.submit(Callable { links(base, q) }) } }
        val answered = HashSet<String>(); val hits = LinkedHashMap<String, Pair<String, Int>>()
        for ((site, f) in asked) { val l = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { continue }; answered += site; l.forEach { hits[it] = site to (hits[it]?.second ?: 0) + 1 } }
        val pages = hits.entries.sortedByDescending { it.value.second }.take(40).map { (link, v) -> v.second to pool.submit(Callable { runCatching { WebRecipes.idea(RecipeReader.fetch(http, link), link, v.first) }.getOrNull() }) }
        val found = ArrayList<Pair<PlanIdea, Double>>()
        for ((n, f) in pages) {
            val i = f.get() ?: continue; val p = i.page!!
            if (!p.good || i.name in r.seen || found.any { it.first.name == i.name } || !Pantry.main(r.protein, i.name, p.ingredients) || !Cookbook.allowed(p.ingredients, i.total, r.diet, avoid)) continue
            found += i to Pantry.score(i, r, n); found.sortByDescending { it.second }; onNews(found.map { it.first })
        }
        return WebRecipes.Found(found.map { it.first }, sites.keys.filter { it !in answered })
    } finally { pool.shutdownNow() }
}
