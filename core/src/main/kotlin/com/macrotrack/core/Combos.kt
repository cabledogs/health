package com.macrotrack.core

enum class Size(val label: String, internal val words: Set<String>, internal val fries: Double, internal val ounces: Int) {
    SMALL("Small", setOf("small", "sm", "value"), 110.0, 16),
    MEDIUM("Medium", setOf("medium", "med", "regular", "reg"), 145.0, 21),
    LARGE("Large", setOf("large", "lg", "big"), 180.0, 30);
}

/** What was said about a fast food meal. Whatever is null still has to be asked. */
data class ComboOrder(
    val place: String?, val number: Int? = null, val breakfast: Boolean = false, val main: String? = null,
    val side: String? = null, val sideSize: Size? = null, val drink: String? = null, val drinkSize: Size? = null,
    val quantity: Double = 1.0,
    /** Anything else that was eaten, to be worked out separately. */
    val rest: String = "",
) {
    /** Numbers differ between restaurants and times of day, so each is remembered by all three. */
    val key get() = number?.let { "${place.orEmpty().lowercase().filter { c -> c.isLetterOrDigit() }}|${if (breakfast) "breakfast" else "day"}|$it" }
}

/** Meals such as "a Big Mac meal" or "McDonald's breakfast number 2": a main dish, a side and a drink. */
object Combos {
    const val NONE = "None"
    /** A side and what it comes in. A side with one size has a single entry, under null. */
    class Side(val name: String, val sizes: Map<Size?, Food>)
    private class Drink(val name: String, val said: Regex, val per100: Macros, val hot: Boolean = false)

    private const val SOURCE = "USDA"
    private val diet = Macros(2.0, 0.29, 0.03, 0.11)
    private val cola = Macros(42.0, 10.36, 0.25, 0.0)
    // More exact names come first, so "diet coke" isn't taken for Coke.
    private val drinkList = listOf(
        Drink("Diet Dr Pepper", Regex("diet dr\\.? ?pepper"), diet), Drink("Diet Coke", Regex("diet (?:coke|pepsi|cola|soda|pop)"), diet),
        Drink("Coke Zero", Regex("(?:coke|pepsi) zero|zero (?:sugar )?(?:coke|pepsi)"), diet), Drink("Dr Pepper", Regex("dr\\.? ?pepper"), cola),
        Drink("Coke", Regex("coke|coca[ -]?cola|pepsi|cola|soda|\\bpop\\b"), cola), Drink("Sprite", Regex("sprite|7 ?up|sierra mist|starry"), Macros(41.0, 10.58, 0.0, 0.0)),
        Drink("Root beer", Regex("root beer"), Macros(41.0, 10.6, 0.0, 0.0)), Drink("Lemonade", Regex("lemonade"), Macros(46.0, 12.08, 0.0, 0.0)),
        Drink("Unsweet tea", Regex("un-?sweet(?:ened)? (?:iced )?tea"), Macros(1.0, 0.3, 0.0, 0.0)), Drink("Sweet tea", Regex("(?:sweet|iced?) (?:iced )?tea"), Macros(32.0, 7.94, 0.02, 0.0)),
        Drink("Black coffee", Regex("coffee"), Macros(1.0, 0.0, 0.02, 0.12), hot = true), Drink("Orange juice", Regex("orange juice|\\boj\\b"), Macros(47.0, 10.17, 0.34, 0.77), hot = true),
        Drink("Water", Regex("water"), Macros()),
    )
    /** Drinks to offer, the usual ones for [breakfast] first. */
    fun drinks(breakfast: Boolean): List<String> {
        val order = listOf("Coke", "Diet Coke", "Coke Zero", "Dr Pepper", "Diet Dr Pepper", "Sprite", "Root beer", "Lemonade", "Sweet tea", "Unsweet tea", "Water", "Black coffee", "Orange juice")
        return if (breakfast) listOf("Black coffee", "Orange juice") + (order - setOf("Black coffee", "Orange juice")) else order
    }

    fun drink(name: String, size: Size): Food? {
        val d = drinkList.firstOrNull { it.name == name } ?: return null
        // Ice takes up about a quarter of a cold drink.
        return Food("${size.label} ${d.name}", "about ${size.ounces} fl oz${if (d.hot) "" else " with ice"}", d.per100 * (size.ounces * (if (d.hot) 30 else 23) / 100.0), source = SOURCE)
    }

    private val kinds = listOf("Hash browns" to Regex("hash ?browns?"), "Tots" to Regex("(?:tater )?tots"), "Onion rings" to Regex("onion rings?"), "Fries" to Regex("(?:french |curly |waffle |crinkle )?(?:cut )?(?:fries|fry)"))
    private val plain = Regex("french|fry|fries|waffle|potato|crinkle|cut|cajun|natural|seasoned|hash|browns?|hashbrowns?|tater|tots|onion|rings?|crispy|battered|side|small|sm|value|medium|med|regular|reg|large|lg|\\d+|g|oz|ct|pc")
    private fun squash(s: String) = s.squash()
    private fun words(s: String) = s.lowercase().unaccented().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    private fun bySize(food: (Size) -> Food): Map<Size?, Food> = Size.entries.associate { it to food(it) }

    /** The sides on [menu], in its own numbers where it has them. Loaded fries aren't what comes in a combo. */
    fun sides(menu: List<Food>, breakfast: Boolean): List<Side> {
        val found = kinds.mapNotNull { (kind, said) ->
            val own = menu.filter { f -> f.perServing.kcal > 0 && said.containsMatchIn(f.name.lowercase()) && words(f.name).all(plain::matches) }
                .groupBy { f -> words(f.name).let { w -> Size.entries.firstOrNull { s -> w.any { it in s.words } } } }.mapValues { it.value.first() }
            when {
                kind == "Hash browns" -> own.values.firstOrNull()?.let { Side(kind, mapOf(null to it)) }
                // One size on file is taken to be medium only when the menu says so.
                own.keys.filterNotNull().isEmpty() -> own[null]?.let { Side(kind, mapOf(null to it)) }
                else -> {
                    val (known, food) = own.entries.first { it.key != null && (Size.MEDIUM !in own || it.key == Size.MEDIUM) }
                    Side(kind, bySize { s -> own[s] ?: food.copy(name = "${s.label} ${kind.lowercase()}", perServing = food.perServing * (s.fries / known!!.fries), serving = "1 ${s.label.lowercase()}",
                        note = "Worked out from the ${known.label.lowercase()} size on the menu") })
                }
            }
        }.toMutableList()
        if (found.none { it.name == "Fries" }) found += Side("Fries", bySize { s -> Food("${s.label} french fries", "about ${s.fries.toInt()} g", Macros(312.0, 41.44, 14.73, 3.43) * (s.fries / 100), source = SOURCE, note = "Typical fast food fries") })
        if (breakfast && found.none { it.name == "Hash browns" }) found += Side("Hash browns", mapOf(null to Food("Hash brown", "1 patty (55 g)", Macros(272.0, 28.88, 17.04, 2.58) * 0.55, source = SOURCE)))
        return found.sortedBy { if (it.name == (if (breakfast) "Hash browns" else "Fries")) 0 else 1 }
    }

    /** Dishes that can be the main part of a combo. */
    fun mains(menu: List<Food>): List<Food> = menu.filter { f -> f.perServing.kcal >= 150 && kinds.none { it.second.containsMatchIn(f.name.lowercase()) } && notMain.none { it in f.name.lowercase() } }
    private val notMain = listOf("shake", "frosty", "mcflurry", "sundae", "cookie", "cake", "pie", "latte", "frapp", "coffee", "cone", "sauce", "dressing", "lemonade", "coca", "smoothie", "ice cream", "blizzard", "malt")
    /** Whether a restaurant sells its food this way. */
    fun has(menu: List<Food>) = sides(menu, false).any { s -> s.name == "Fries" && s.sizes.values.none { it.source == SOURCE } }

    /** Mains from [menu] that still fit [budget] as a meal with a small side and a drink without sugar. */
    fun thatFit(menu: List<Food>, budget: Macros, limit: Int = 5): List<Suggestion> {
        if (!has(menu)) return emptyList()
        val side = sides(menu, false).first().sizes.let { it[Size.SMALL] ?: it[null] } ?: return emptyList()
        return MenuRanker.rank(mains(menu).filter { f -> f.name.lowercase().let { sandwich.containsMatchIn(it) && "salad" !in it && "bowl" !in it && "soup" !in it } }.map { it.copy(name = "${it.name} meal", serving = "with ${side.name.lowercase()} and a diet drink", perServing = it.perServing + side.perServing, note = null) }, budget, limit).filter { it.fits }
    }
    private val sandwich = Regex("burger|sandwich|\\bmac\\b|whopper|nugget|tender|finger|strips|filet|fillet|pounder|mcchicken|chicken|single|double|sub\\b|coney|roast beef|gyro|cheesesteak|baconator")

    // ---- Understanding what was said ----

    private val numbered = Regex("(?:\\b(?:combo )?(?:number|no\\.?)|\\bcombo|#) ?(\\d{1,2})\\b(?: (?:combo|meal)s?\\b)?")
    private val meal = Regex("\\b(?:(?:value |combo )?meals?|combos?)\\b")
    private val otherMeals = Regex("\\b(?:happy|kids?'?s?|child(?:ren)?'?s?|whole|protein|cheat|big|full|home ?cooked|tv|frozen|prepared|microwave|this|that|the|my|a|one) meals?\\b|meal (?:replacement|prep|deal|bar)|corn meal")
    private val nick = mapOf("mcd" to "McDonald's", "mcds" to "McDonald's", "mcdonald" to "McDonald's", "mickeyds" to "McDonald's", "bk" to "Burger King", "wendy" to "Wendy's", "canes" to "Raising Cane's", "canechicken" to "Raising Cane's",
        "popeye" to "Popeyes", "popeyes" to "Popeyes", "sonic" to "Sonic Drive-In", "innout" to "In-N-Out Burger", "culver" to "Culver's", "hardees" to "Hardee's", "arby" to "Arby's", "rallys" to "Checkers", "checkers" to "Checkers", "skyline" to "Skyline Chili", "goldstar" to "Gold Star Chili", "chickfila" to "Chick-fil-A", "frischs" to "Frisch's Big Boy")
    private val size = Regex("\\b(small|medium|large)\\b")
    private val newItem = Regex("^(?:(?:i|we) |had |ate |then |also |a |an |the |some |\\d|small\\b|medium\\b|large\\b)")
    private val empty = Regex("^(?:(?:for|from|at|to|a|an|the|and|i|we|just|went|go|stopped|was|ate|had|got|have|it|breakfast|lunch|dinner|today|this morning|by|of|my)\\b[ .]*)*$")

    private class Named(val name: String, val range: IntRange)
    /** A chain named anywhere in [text]. */
    private fun chain(text: String): Named? {
        val w = Regex("[a-z0-9'’&.-]+").findAll(text).toList()
        val names by lazy { LocalFoods.chains.keys.associateBy { it.substringBefore('/').squash() } }
        for (n in minOf(4, w.size) downTo 1) for (i in 0..w.size - n) {
            val k = squash(w.subList(i, i + n).joinToString("") { it.value })
            if (k.length < 2) continue
            val hit = nick[k] ?: names[k] ?: names[k + "s"] ?: continue
            return Named(hit, w[i].range.first..w[i + n - 1].range.last)
        }
        return null
    }
    private fun drinkIn(s: String) = drinkList.firstOrNull { it.said.containsMatchIn(s) }?.name
    private fun sideIn(s: String) = kinds.firstOrNull { it.second.containsMatchIn(s) }?.first
    private fun sizeIn(s: String) = size.find(s)?.value?.let { v -> Size.entries.first { v in it.words } }

    /** Null when [text] isn't about a combo. */
    fun find(text: String): ComboOrder? {
        val said = Numbers.normalize(text.lowercase().replace('’', '\'')).trim(' ', '.', '!')
        val n = numbered.find(said)
        val trigger = n ?: meal.find(said.replace(otherMeals) { "x".repeat(it.value.length) }) ?: return null
        val chain = chain(said)
        val cuts = Regex(" ?,(?: and)? ?|\\.(?: |$)| (?:and|with|plus|then) ").findAll(said).map { it.range }.toList()
        val starts = listOf(0) + cuts.map { it.last + 1 }
        val ends = cuts.map { it.first } + said.length
        val parts = starts.zip(ends).map { (a, b) -> said.substring(a, maxOf(a, b)).trim() }
        val at = starts.indexOfLast { it <= trigger.range.first }
        // "Bacon egg and cheese biscuit meal" is one thing, "two eggs and a Big Mac meal" isn't.
        var from = at
        while (from > 0 && !newItem.containsMatchIn(parts[from]) && drinkIn(parts[from - 1]) == null && !empty.matches(parts[from - 1])) from--
        val whole = parts.subList(from, at + 1).joinToString(" and ")
        var main = whole
        chain?.let { c -> main = main.replace(Regex("(?:\\b(?:from|at) )?" + Regex.escape(said.substring(c.range)) + "(?:'?s)?(?![a-z])"), " ") }
        val quantity = Regex("^(?:(?:i|we|had|ate|got|just|for|breakfast|lunch|dinner)\\b ?)*(\\d+)(?= (?!\\d))").find(whole.replace(numbered) { "x".repeat(it.value.length) })?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 1.0..10.0 } ?: 1.0
        main = main.replace(numbered, " ").replace(meal, " ").replace(size, " ").replace(Regex(" +"), " ").trim()
        main = main.replace(Regex("^(?:(?:i|we|had|ate|got|just|for|a|an|the|my|lunch|dinner|from|at)\\b ?|\\d+ )+"), "").replace(Regex("(?: (?:from|at|for|lunch|dinner|today|this morning))+$"), "").trim()
        val breakfast = "breakfast" in said || n == null && Regex("biscuit|mcmuffin|croissan|mcgriddle|hash ?brown").containsMatchIn(said)
        main = main.replace(Regex("\\b(?:for )?breakfast\\b"), "").replace(Regex(" +"), " ").trim()
        var place = chain?.name
        if (place == null && n != null) {
            // "Number 3 at Penn Station" or "Penn Station number 3".
            place = main.replace(Regex("^(?:from|at) "), "").takeIf { it.any(Char::isLetter) && !empty.matches(it) }?.split(' ')?.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        } else if (place == null) {
            if (main.isEmpty()) return null
            val key = squash(main)
            val hits = LocalFoods.chains.filterValues { menu -> menu.any { squash(it.name).startsWith(key) } }.keys
            if (hits.isEmpty() || key.length < 4) return null
            place = hits.singleOrNull()
        }
        if (n == null && main.isEmpty()) return null
        var side: String? = null; var sideSize: Size? = null; var drink: String? = null; var drinkSize: Size? = null
        val rest = ArrayList<String>()
        parts.forEachIndexed { i, p ->
            if (i in from..at) return@forEachIndexed
            val d = drinkIn(p); val s = sideIn(p)
            when {
                i > at && d != null && drink == null -> { drink = d; drinkSize = sizeIn(p) }
                i > at && s != null && side == null && words(p).none { it in setOf("chili", "cheese", "loaded", "bacon") } -> { side = s; sideSize = sizeIn(p) }
                !empty.matches(if (chain == null) p else p.replace(said.substring(chain.range), " ").replace(Regex(" +"), " ").trim()) -> rest += p
            }
        }
        val both = sizeIn(whole)
        return ComboOrder(place, n?.groupValues?.get(1)?.toInt(), breakfast, if (n != null) null else main, side, sideSize ?: both, drink, drinkSize ?: both, quantity, rest.joinToString(" and "))
    }

    /** The dish on [menu] that [main] names, when there's no doubt. */
    fun main(menu: List<Food>, main: String): List<Food> {
        val key = squash(main)
        val all = mains(menu)
        all.filter { squash(it.name) == key }.ifEmpty { null }?.let { return it.take(1) }
        return (LocalFoods.forgiving(all, main) + all.filter { key.length >= 4 && squash(it.name).startsWith(key) }).distinctBy { it.name.lowercase() }.sortedBy { it.name.length }
    }
}
