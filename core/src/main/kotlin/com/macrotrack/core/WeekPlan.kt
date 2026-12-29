package com.macrotrack.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.random.Random

/**
 * One meal of a plan. [day] counts days since 1970 and [meal] is its place in [Cookbook.MEALS]. Everything with the same [batch] and dish is cooked together.
 * [keeps] is how many days the dish keeps in the fridge.
 */
@Serializable data class PlannedMeal(val day: Long, val meal: Int, val idea: PlanIdea, val servings: Double = 1.0, val batch: Int = 0, val keeps: Int = 0, val freezes: Boolean = false, 
    /** The diary entry it became once eaten. */
    val entry: Long? = null) {
    val logged get() = entry != null
    val total get() = idea.total * servings
    val foods get() = idea.foods.map { it.copy(quantity = it.quantity * servings) }
    val items get() = idea.items.ifEmpty { idea.foods.map { SpokenItem(it.quantity, it.serving, it.name) } }.map { it.copy(quantity = it.quantity * servings) }
}

/** [ticked] are the groceries and prep steps already done, and [extras] what the user added to the grocery list. */
@Serializable data class WeekPlan(val start: Long, val days: Int, val prep: Boolean = false, val people: Int = 1, val meals: List<PlannedMeal> = emptyList(), val ticked: Set<String> = emptySet(), val extras: List<String> = emptyList()) {
    fun on(day: Long) = meals.filter { it.day == day }.sortedBy { it.meal }
    fun total(day: Long) = on(day).fold(Macros()) { a, m -> a + m.total }
    /** What's cooked together, by the day it's cooked. */
    val batches: Map<Long, List<Batch>> get() = meals.groupBy { it.batch to it.idea.name }.values.map(::Batch).sortedBy { it.first }.groupBy { b -> meals.filter { it.batch == b.meals[0].batch }.minOf { it.day } }
    val groceries get() = Groceries.of(meals, people)
}

/** One dish cooked for several days. */
class Batch(val meals: List<PlannedMeal>) {
    val idea = meals[0].idea
    val first = meals.minOf { it.day }; val last = meals.maxOf { it.day }
    val key = "${meals[0].batch}/${idea.name}"
    /** Whether the last helping is still good when cooked on [day]. */
    fun lasts(day: Long) = last - day <= meals[0].keeps
    fun ingredients(people: Int) = Groceries.of(meals, people)
}

/** Picks dishes from the cookbook and sizes them so that each day comes close to its target. */
object WeekPlanner {
    private val share = listOf(0.25, 0.3, 0.35, 0.1)
    private val sizes = (2..8).map { it / 4.0 }
    /** Sizes that don't ask for a quarter of an egg. Whole pieces of fruit stay whole. */
    private fun sizes(items: List<SpokenItem>) = items.filter { it.unit == null }.let { pieces -> sizes.filter { x -> pieces.all { (it.quantity * x * 2) % 1 == 0.0 } && (pieces.size < items.size || pieces.isEmpty() || pieces.all { it.quantity * x % 1 == 0.0 }) } }.ifEmpty { listOf(1.0) }
    /** Leftovers are good for three to four days by USDA's advice, so nothing cooked is planned past its fourth day. */
    private const val SESSION = 4

    /** A day's target for only [meals]. With [whole], they share all of it. */
    fun budget(target: Macros, meals: Set<Int>, whole: Boolean) = if (whole) target else target * meals.sumOf { share[it] }

    /** How far [t] is from [goal]; lower is better. Protein matters most when it's short, and carbs when they're strict. */
    private fun off(t: Macros, goal: Macros): Double {
        fun gap(v: Double, g: Double, under: Double, over: Double) = ((v - g) / g.coerceAtLeast(20.0)).let { if (it < 0) -it * under else it * over }
        return gap(t.kcal, goal.kcal, 4.0, 5.0) + gap(t.protein, goal.protein, 2.5, 0.3) + gap(t.carbs, goal.carbs, 0.4, if (goal.carbs * 4 < goal.kcal * 0.27) 2.0 else 1.0) + gap(t.fat, goal.fat, 0.3, 1.0)
    }

    /** [goal] is for one day of [meals]. Meals that nothing in the cookbook suits are left out. */
    fun build(start: Long, days: Int, meals: Set<Int>, goal: Macros, diet: Diet, avoid: Avoided, prep: Boolean, people: Int = 1, seed: Int = 0): WeekPlan {
        val luck = Random(seed)
        val fits = Cookbook.all.filter { Cookbook.allowed(it, diet, avoid) }
        val used = HashMap<String, Int>()
        val planned = ArrayList<PlannedMeal>()
        val sessions = if (prep) split(days) else List(days) { 1 }
        var day = start
        sessions.forEachIndexed { n, length ->
            // Dinner changes every other day when cooking ahead. Everything else stays the same until the next cooking day.
            val slots = meals.sorted().flatMap { m -> if (m == 2 && length > 2) listOf(m to 0, m to 1) else listOf(m to null) }
            val pools = slots.map { (m, _) -> fits.filter { m in it.meals }.let { all -> if (length == 1) all else all.filter { it.keeps >= length - 1 }.ifEmpty { all } } }
            val usable = slots.indices.filter { pools[it].isNotEmpty() }
            fun eaten(slot: Int, d: Int) = slots[slot].second.let { it == null || it == d % 2 }
            var best: Pair<Double, Map<Int, Pair<BookRecipe, Double>>>? = null
            repeat(if (length == 1) 260 else 420) {
                val pick = usable.associateWith { pools[it].random(luck) }
                if (pick.values.distinct().size < pick.size) return@repeat
                val choices = pick.mapValues { sizes(it.value.items) }
                val size = usable.associateWith { s -> nearest(goal.kcal * share[slots[s].first] / meals.sumOf { share[it] } / pick[s]!!.idea.total.kcal.coerceAtLeast(1.0), choices[s]!!) }.toMutableMap()
                val totals = pick.mapValues { it.value.idea.total }
                val kinds = (0 until minOf(length, 2))
                fun cost() = kinds.sumOf { d -> off(usable.filter { eaten(it, d) }.fold(Macros()) { a, s -> a + totals[s]!! * size[s]!! }, goal) } / kinds.count() + size.values.sumOf { abs(it - 1) } * 0.06
                repeat(2) { for (s in usable) size[s] = choices[s]!!.minBy { x -> size[s] = x; cost() } }
                val again = pick.values.sumOf { (used[it.name] ?: 0) * 0.35 }
                val same = pick.filterKeys { slots[it].first in 1..2 }.values.map { it.items[0].food }.let { it.size - it.distinct().size } * 0.25
                val c = cost() + again + same
                if (best == null || c < best!!.first) best = c to pick.mapValues { (s, r) -> r to size[s]!! }
            }
            best?.second?.forEach { (s, choice) ->
                val (r, x) = choice
                used.merge(r.name, 1, Int::plus)
                for (d in 0 until length) if (eaten(s, d)) planned += PlannedMeal(day + d, slots[s].first, r.idea, x, n, r.keeps, r.freezes)
            }
            day += length
        }
        return WeekPlan(start, days, prep, people, planned.sortedWith(compareBy({ it.day }, { it.meal })))
    }

    private fun nearest(x: Double, from: List<Double>) = from.minBy { abs(it - x) }

    /** Seven days are four and three. */
    private fun split(days: Int): List<Int> { val n = (days + SESSION - 1) / SESSION; return List(n) { days / n + if (it < days % n) 1 else 0 } }

    /** A portion of [idea] that fits [m]'s part of the day. */
    fun portion(idea: PlanIdea, m: Int, goal: Macros?) = if (goal == null || idea.total.kcal < 1) 1.0 else nearest(goal.kcal * share[m] / idea.total.kcal, sizes(idea.items))

    /** Puts another dish in place of [old], and of everything cooked along with it. [seen] won't come back. Null when nothing else suits. */
    fun swap(plan: WeekPlan, old: PlannedMeal, goal: Macros, diet: Diet, avoid: Avoided, seen: Set<String>): WeekPlan? {
        val group = plan.meals.filter { it.batch == old.batch && it.idea.name == old.idea.name && it.meal == old.meal && !it.logged }
        if (group.isEmpty()) return null
        val span = (group.maxOf { it.day } - plan.meals.filter { it.batch == old.batch }.minOf { it.day }).toInt()
        val near = plan.meals.filter { m -> group.any { it.day == m.day } }.map { it.idea.name }.toSet()
        val days = group.map { it.day }.distinct()
        val (r, x) = Cookbook.all.filter { old.meal in it.meals && (!plan.prep || it.keeps >= span) && it.name !in seen && it.name !in near && Cookbook.allowed(it, diet, avoid) }
            .flatMap { r -> sizes(r.items).map { r to it } }
            .minByOrNull { (r, x) -> days.sumOf { d -> off(plan.meals.filter { it.day == d && it !in group }.fold(r.idea.total * x) { a, m -> a + m.total }, goal) } + abs(x - 1) * 0.06 + plan.meals.count { it.idea.name == r.name } * 0.2 } ?: return null
        return plan.copy(meals = plan.meals.map { if (it in group) it.copy(idea = r.idea, servings = x, keeps = r.keeps, freezes = r.freezes) else it })
    }
}

/** One line of a grocery list. */
data class Grocery(val name: String, val amount: String, val aisle: String) { val key get() = "$aisle/$name" }

/** Turns recipe amounts into what a store sells: cooked meat into raw, cooked rice into dry, and cups of vegetables into pounds. */
object Groceries {
    private const val PRODUCE = "Produce"; private const val MEAT = "Meat and fish"; private const val DAIRY = "Dairy and eggs"; private const val GRAIN = "Bread and grains"
    private const val CANS = "Cans and jars"; private const val BASICS = "Oils, sauces and basics"; private const val OTHER = "Other"
    val AISLES = listOf(PRODUCE, MEAT, DAIRY, GRAIN, CANS, BASICS, OTHER)

    /** How something is sold. [ounces] is the weight to buy for one cup, or for one piece. For [each], pieces are counted. For [can], it's cups in one. */
    private class Shop(words: String, val name: String?, val aisle: String, val ounces: Double? = null, val each: String? = null, val pieces: Double = 1.0, val cooked: Double = 1.0, val can: Double? = null, val pack: String = "", val piece: Double? = null, val note: String = "") { val food = Regex("\\b(?:$words)\\b") }
    private val shops = listOf(
        Shop("canned tuna|tuna, canned|tuna fish", "canned tuna", CANS, can = 5.0 / 8, pack = "5 oz can"),
        Shop("coconut milk", "canned coconut milk", CANS, can = 1.66, pack = "13.5 oz can"),
        Shop("diced tomatoes|canned tomatoes|crushed tomatoes|tomatoes, canned", "diced tomatoes", CANS, can = 1.75, pack = "14.5 oz can"),
        Shop("marinara|spaghetti sauce|pasta sauce", "marinara sauce", CANS, can = 2.75, pack = "24 oz jar"),
        Shop("baked beans", "baked beans", CANS, can = 1.6, pack = "15 oz can"), Shop("refried beans", "refried beans", CANS, can = 1.6, pack = "15 oz can"),
        Shop("black beans?", "black beans", CANS, can = 1.5, pack = "15 oz can"), Shop("kidney beans?|red beans?", "kidney beans", CANS, can = 1.5, pack = "15 oz can"), Shop("white beans?|cannellini|navy beans?|great northern", "white beans", CANS, can = 1.5, pack = "15 oz can"),
        Shop("pinto beans?", "pinto beans", CANS, can = 1.5, pack = "15 oz can"), Shop("chickpeas?|garbanzo", "chickpeas", CANS, can = 1.5, pack = "15 oz can"),
        Shop("chicken broth|chicken stock", "chicken broth", CANS, can = 4.0, pack = "32 oz carton"), Shop("beef broth|beef stock", "beef broth", CANS, can = 4.0, pack = "32 oz carton"), Shop("vegetable broth|vegetable stock|broth", "vegetable broth", CANS, can = 4.0, pack = "32 oz carton"),
        Shop("peanut butter", "peanut butter", BASICS), Shop("almond butter", "almond butter", BASICS),
        Shop("turkey breast|deli turkey", "cooked or deli turkey breast", MEAT, 5.0), Shop("smoked salmon", "smoked salmon", MEAT, 5.0), Shop("turkey sausage", "turkey sausage", MEAT, 5.0, cooked = 1.3), Shop("smoked sausage|kielbasa", "smoked sausage", MEAT, 5.0), Shop("sausages?|chorizo", "sausage", MEAT, 5.0, cooked = 1.3),
        Shop("pulled pork|shredded pork|carnitas", "pork shoulder", MEAT, 5.0, cooked = 1.7, note = "raw"), Shop("bacon", "bacon", MEAT, each = "slice"),
        Shop("chicken breasts?", "chicken breast", MEAT, 5.0, cooked = 1.34, note = "raw"), Shop("chicken thighs?", "boneless chicken thighs", MEAT, 5.0, cooked = 1.34, note = "raw"), Shop("veggie burgers?", "veggie burgers", OTHER, each = "patty"),
        Shop("(?:ground|minced) (?:beef|chuck|sirloin)|beef, ground", "ground beef", MEAT, 5.0, cooked = 1.34, note = "raw"), Shop("ground turkey|turkey, ground", "ground turkey", MEAT, 5.0, cooked = 1.34, note = "raw"), Shop("ground pork|pork, ground", "ground pork", MEAT, 5.0, cooked = 1.34, note = "raw"), Shop("ground chicken", "ground chicken", MEAT, 5.0, cooked = 1.34, note = "raw"),
        Shop("steak", "beef steak", MEAT, 5.0, cooked = 1.34, note = "raw"), Shop("pork chops?", "pork chops", MEAT, 5.0, cooked = 1.34, note = "raw, boneless"),
        Shop("chicken|turkey|beef|pork|ham|lamb|salmon|tilapia|cod|fish|catfish|trout|tuna|shrimp|scallops|crab|lobster", null, MEAT, 5.0, cooked = 1.34, note = "raw"),
        Shop("egg whites?", "eggs", DAIRY, each = "egg"), Shop("eggs?", "eggs", DAIRY, each = "egg"), Shop("tofu", "firm tofu", PRODUCE, 9.0), Shop("edamame", "frozen edamame", OTHER, 5.5),
        Shop("cottage cheese|ricotta(?: cheese)?|cream cheese", null, DAIRY, 8.0), Shop("[a-z]+ cheese|cheese", null, DAIRY, 4.0), Shop("(?:greek )?yogurt|sour cream", null, DAIRY, 8.5), Shop("(?:soy|almond|oat|low fat|whole|skim)? ?milk|heavy cream|half and half", null, DAIRY), Shop("butter", "butter", DAIRY),
        Shop("cauliflower rice", "frozen cauliflower rice", OTHER, 5.0), Shop("white rice|rice, white", "white rice", GRAIN, 7.0 / 3, note = "dry"), Shop("brown rice", "brown rice", GRAIN, 7.0 / 3, note = "dry"), Shop("quinoa", "quinoa", GRAIN, 2.0, note = "dry"), Shop("grits", "grits", GRAIN, 1.5, note = "dry"), Shop("lentils?", "lentils", GRAIN, 2.8, note = "dry"),
        Shop("spaghetti", "spaghetti", GRAIN, 2.0, note = "dry"), Shop("penne(?: pasta)?|pasta|macaroni|noodles", "pasta", GRAIN, 2.0, note = "dry"), Shop("oats|oatmeal", "rolled oats", GRAIN, 3.0),
        Shop("corn tortillas?", "corn tortillas", GRAIN, each = "tortilla"), Shop("(?:flour )?tortillas?|wraps?", "flour tortillas", GRAIN, each = "tortilla"), Shop("bread ?crumbs", "bread crumbs", GRAIN), Shop("(?:whole wheat )?bread|toast", "whole wheat bread", GRAIN, each = "slice"), Shop("buns?|rolls?", null, GRAIN, each = "bun"), Shop("granola", "granola", GRAIN, 4.3),
        Shop("sweet potato(?:es)?", "sweet potatoes", PRODUCE, 9.0, piece = 7.0), Shop("mashed potatoes", "potatoes", PRODUCE, 8.0), Shop("potato(?:es)?", "potatoes", PRODUCE, 5.5, piece = 6.0), Shop("spinach", "fresh spinach", PRODUCE, 7.0), Shop("collards?(?: greens)?|kale|mustard greens|turnip greens", "greens", PRODUCE, 8.0),
        Shop("broccoli", "broccoli", PRODUCE, 6.5), Shop("cauliflower", "cauliflower", PRODUCE, 6.0), Shop("green beans?", "green beans", PRODUCE, 5.0), Shop("asparagus", "asparagus", PRODUCE, 8.0), Shop("mushrooms?", "mushrooms", PRODUCE, 8.0), Shop("zucchini|squash", "zucchini", PRODUCE, 7.5, piece = 7.0),
        Shop("cabbage", "cabbage", PRODUCE, 3.2), Shop("lettuce|romaine|salad greens", "lettuce", PRODUCE, 1.3), Shop("tomato(?:es)?", "tomatoes", PRODUCE, 6.5, piece = 4.5), Shop("cucumbers?", "cucumbers", PRODUCE, 4.5, piece = 10.0), Shop("celery", "celery", PRODUCE, 4.0), Shop("carrots?", "carrots", PRODUCE, 5.5, piece = 2.5), Shop("eggplant", "eggplant", PRODUCE, 4.0),
        Shop("(?:bell )?peppers?", "bell peppers", PRODUCE, each = "", pieces = 1.0), Shop("onions?", "onions", PRODUCE, each = "", pieces = 1.0), Shop("avocados?", "avocados", PRODUCE, each = "", pieces = 1.3), Shop("bananas?", "bananas", PRODUCE, each = ""), Shop("apples?", "apples", PRODUCE, each = ""), Shop("oranges?", "oranges", PRODUCE, each = ""), Shop("peach(?:es)?", "peaches", PRODUCE, each = ""),
        Shop("strawberries|blueberries|raspberries|blackberries|berries", null, PRODUCE, 5.3), Shop("grapes", "grapes", PRODUCE, 5.5), Shop("corn", "frozen corn", OTHER, 5.5), Shop("peas", "frozen peas", OTHER, 5.0), Shop("hummus", "hummus", OTHER, 8.5), Shop("salsa", "salsa", CANS, can = 2.0, pack = "16 oz jar"),
        Shop("almonds|walnuts|pecans|cashews|peanuts|nuts|chia seeds", null, BASICS, 5.0), Shop("oil|sauce|dressing|mayonnaise|mustard|honey|syrup|vinegar|flour|cornstarch|sugar", null, BASICS),
    )

    private fun cups(q: Double, unit: String?): Double? = when (unit) { "cup" -> q; "tablespoon" -> q / 16; "teaspoon" -> q / 48; else -> null }
    private fun oz(q: Double, unit: String?): Double? = when (unit) { "oz" -> q; "g" -> q / 28.35; "pound" -> q * 16; else -> null }

    /** Recipes from the web are bought for as they're written, whole, under their own name. */
    fun of(meals: List<PlannedMeal>, people: Int): List<Grocery> {
        val (web, own) = meals.partition { it.idea.page?.ingredients?.isNotEmpty() == true }
        return list(own.flatMap { it.items }, people) + web.groupBy { it.idea.page!!.link }.values.flatMap { l ->
            val page = l[0].idea.page!!; val times = page.makes?.let { up(l.sumOf { it.servings } * people / it) } ?: 1
            val title = l[0].idea.name + (page.makes?.let { ", makes ${Numbers.trim(it)}" } ?: "") + if (times > 1) ", needed $times times" else ""
            page.ingredients.distinct().map { Grocery(it, "", title) }
        }
    }

    /** Only the servings of one person are in [items]. */
    fun list(items: List<SpokenItem>, people: Int = 1): List<Grocery> {
        class Sum(val shop: Shop?, val name: String) { var oz = 0.0; var cups = 0.0; var count = 0.0; var units = HashMap<String, Double>() }
        val sums = LinkedHashMap<String, Sum>()
        for (i in items) {
            val food = i.food.lowercase(); val q = i.quantity * people
            val shop = shops.firstOrNull { it.food.containsMatchIn(food) }
            val s = sums.getOrPut(shop?.name ?: food) { Sum(shop, shop?.name ?: food) }
            val c = cups(q, i.unit); val w = oz(q, i.unit)
            when {
                shop?.can != null -> s.cups += c ?: w?.div(8) ?: q
                shop?.each != null -> s.count += (c?.times(shop.pieces) ?: w?.div(5) ?: q)
                w != null -> s.oz += w * shop.let { it?.cooked ?: 1.0 }
                c != null && shop?.ounces != null -> s.oz += c * shop.ounces * shop.cooked
                c != null -> s.cups += c
                shop?.piece != null -> s.oz += q * shop.piece
                else -> s.units.merge(i.unit.orEmpty(), q, Double::plus)
            }
        }
        return sums.values.map { s ->
            val shop = s.shop
            val amounts = listOfNotNull(
                shop?.can?.takeIf { s.cups > 0 }?.let { up(s.cups / it - 0.1).coerceAtLeast(1).let { n -> "$n × ${shop.pack}" } },
                shop?.each?.takeIf { s.count > 0 }?.let { u -> up(s.count).let { n -> if (u.isEmpty() || u == "egg") "$n" else "$n ${if (n == 1) u else if (u == "patty") "patties" else u + "s"}" } },
                s.oz.takeIf { it > 0 }?.let(::weight), s.cups.takeIf { it > 0 && shop?.can == null }?.let(::volume),
            ) + s.units.map { (u, q) -> (fraction(q) + " " + u).trim() }
            Grocery(s.name.replaceFirstChar { it.uppercase() }.replace("Bbq", "BBQ"), amounts.joinToString(" and ") + shop?.note.orEmpty().let { if (it.isEmpty()) "" else ", $it" }, shop?.aisle ?: OTHER)
        }.sortedWith(compareBy({ AISLES.indexOf(it.aisle) }, { it.name }))
    }

    private fun up(x: Double) = Math.ceil(x - 0.01).toInt()
    private fun fraction(x: Double): String { val q = Math.ceil(x * 4 - 0.01) / 4; val whole = q.toInt(); val part = when (q - whole) { 0.25 -> "¼"; 0.5 -> "½"; 0.75 -> "¾"; else -> "" }; return if (whole == 0 && part.isNotEmpty()) part else "$whole$part" }
    private fun weight(oz: Double) = if (oz >= 15.5) "${fraction(oz / 16)} lb" else "${up(oz)} oz"
    private fun volume(cups: Double) = when { cups >= 0.24 -> fraction(cups).let { "$it cup${if (cups > 1) "s" else ""}" }; cups * 16 >= 1 -> "${fraction(cups * 16)} tbsp"; else -> "${fraction(cups * 48)} tsp" }
}
