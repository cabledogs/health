package com.macrotrack.core

import kotlin.math.abs

/**
 * USDA's survey foods and chain-restaurant items, bundled with the app (tools/build_foods.py).
 * Lookups work offline and need no key.
 */
object LocalFoods {
    private class Portion(val label: String, val grams: Double)
    private class Entry(val name: String, val per100: Macros, rawPortions: String) {
        val portions by lazy { rawPortions.split('|').mapNotNull { p -> p.substringAfterLast('=').toDoubleOrNull()?.let { Portion(p.substringBeforeLast('='), it) } } }
        /** Words before the first comma name the food; the rest describe it. */
        val head = tokens(name.substringBefore(','))
        val all = tokens(name)
        val generic = Regex("""\b(NFS|NS as to)\b""").containsMatchIn(name)
    }

    private val data: Pair<List<Entry>, List<Entry>> by lazy {
        val foods = ArrayList<Entry>(6000); val menu = ArrayList<Entry>(500)
        LocalFoods::class.java.getResourceAsStream("/foods.tsv")!!.bufferedReader().useLines { lines ->
            for (l in lines) {
                val c = l.split('\t')
                (if (c[0] == "F") foods else menu) += Entry(c[1], Macros(c[2].toDouble(), c[3].toDouble(), c[4].toDouble(), c[5].toDouble()), c[6])
            }
        }
        foods to menu
    }

    private val ignore = setOf("a", "an", "the", "of", "with", "and", "or", "as", "to", "in", "on", "from", "for", "made", "ns", "nfs", "my", "some", "type")

    private fun tokens(s: String) = s.lowercase().unaccented().replace("'", "").split(Regex("[^a-z0-9%]+")).filter { it.isNotEmpty() && it !in ignore }.map(::singular)
    private fun singular(w: String) = when {
        w.length <= 3 || w.endsWith("ss") || w.endsWith("us") -> w
        w.endsWith("ies") && w.length > 4 -> w.dropLast(3) + "y"
        w.endsWith("oes") || w.endsWith("ches") || w.endsWith("shes") -> w.dropLast(2)
        w.endsWith("s") -> w.dropLast(1)
        else -> w
    }

    /** Everyday words for things USDA files under another name. Longer phrases come first. */
    private val aliases = listOf(
        "donut" to "doughnut", "donuts" to "doughnut", "diet coke" to "soft drink cola diet", "coke zero" to "soft drink cola diet", "diet pepsi" to "soft drink cola diet", "diet soda" to "soft drink diet",
        "coca cola" to "soft drink cola", "coke" to "soft drink cola", "pepsi" to "soft drink cola", "sprite" to "soft drink fruit flavored caffeine free", "soda" to "soft drink", "pop" to "soft drink",
        "hot dogs" to "hot dog sandwich white bun", "hot dog" to "hot dog sandwich white bun", "oj" to "orange juice", "pb and j" to "peanut butter jelly sandwich", "peanut butter and jelly" to "peanut butter jelly sandwich", "pbj" to "peanut butter jelly sandwich",
        "grilled cheese" to "cheese sandwich grilled", "mac and cheese" to "macaroni cheese", "cheeseburger" to "cheeseburger", "burger" to "hamburger",
        "fries" to "potato french fries", "french french fries" to "french fries", "hash browns" to "potato hash brown",
        "scrambled eggs" to "egg omelet scrambled", "scrambled egg" to "egg omelet scrambled", "hard boiled" to "boiled", "sunny side up" to "fried",
        "wheat toast" to "bread whole wheat toasted", "white toast" to "bread white toasted", "toast" to "bread toasted",
        "skim milk" to "milk fat free skim", "2% milk" to "milk reduced fat 2%", "1% milk" to "milk low fat 1%", "whole milk" to "milk whole",
        "ground beef" to "ground beef cooked", "steak" to "steak", "grilled chicken" to "chicken baked broiled", "chicken breast" to "chicken breast baked broiled",
        "grilled" to "broiled", "brown rice" to "rice brown cooked", "white rice" to "rice white cooked", "rice" to "rice cooked",
        "mayo" to "mayonnaise", "avocado" to "avocado raw", "pasta" to "pasta cooked", "spaghetti" to "spaghetti", "salmon" to "salmon baked broiled", "tuna salad" to "tuna salad",
        "broccoli" to "broccoli cooked", "coffee" to "coffee brewed", "beer" to "beer", "wine" to "wine table", "ice cream" to "ice cream", "lettuce" to "lettuce raw",
    )
    /** Variants nobody means unless they say so. */
    private val unusual = setOf("reduced", "light", "lite", "free", "low", "diet", "baby", "toddler", "infant", "meatless", "imitation", "substitute", "replacement", "dried", "rican",
        "chip", "creamer", "decaffeinated", "canned", "fat", "sugar", "sodium", "dehydrated", "powder", "organ", "bean", "lettuce", "sauce", "gravy", "pudding", "stuffed", "breaded", "coated", "frozen", "cheese", "sandwich", "wheat", "grain")
    private val plain = setOf("raw", "whole", "cooked", "regular", "plain", "brewed")

    private fun expand(food: String): String {
        var t = " " + food.lowercase().unaccented().replace("-", " ") + " "
        for ((k, v) in aliases) if (" $k " in t) { t = t.replaceFirst(" $k ", " $v "); break }
        return t
    }

    private fun best(food: String) = ranked(food, all = false).firstOrNull()

    /** Common foods that match every word, best first. */
    fun search(text: String, limit: Int = 8): List<Food> = ranked(text, all = true).take(limit).map { food(it, SpokenItem(1.0, null, text.trim())) }

    private fun ranked(food: String, all: Boolean): List<Entry> {
        val q = tokens(expand(food)).distinct()
        if (q.isEmpty()) return emptyList()
        val known = q.filter { w -> data.first.any { w in it.all } }
        // A brand or an odd word may be unknown, but most of the request has to match.
        if (known.size * 2 <= q.size && q.size > 1 || known.isEmpty() || (all && known.size < q.size)) return emptyList()
        return data.first.mapNotNull { e ->
            val hit = known.count { it in e.all }
            if (hit * 2 <= known.size && known.size > 1 || hit == 0 || (all && hit < known.size)) return@mapNotNull null
            var s = 6.0 * hit / known.size
            if (e.all.first() in known) s += 1.0
            if (e.head.isNotEmpty() && e.head.last() in known) s += 0.5
            s -= 0.8 * e.head.count { it !in known }
            s -= 0.12 * e.all.count { it !in known && it !in plain }
            s -= 0.7 * e.all.toSet().count { it in unusual && it !in known }
            if ("skin eaten" in e.name && "skin" !in known) s -= 0.6
            if (e.generic) s += 0.5
            if (e.all.any { it in plain && it !in known }) s += 0.25
            (e to s).takeIf { s > 2.0 }
        }.sortedByDescending { it.second }.map { it.first }
    }

    /** Like [lookup], but only when every word is understood, so a brand or restaurant is left to a better source. */
    fun sure(item: SpokenItem): Food? = ranked(item.food, all = true).firstOrNull()?.let { food(it, item) }

    /** The food called exactly [name] on USDA's list. */
    fun exact(name: String, item: SpokenItem): Food? = data.first.firstOrNull { it.name == name }?.let { food(it, item) }

    /** What [grams] of a food has, going by its exact name on either of USDA's lists. */
    internal fun weighed(name: String, grams: Double): Macros? = (data.first.firstOrNull { it.name == name } ?: data.second.firstOrNull { it.name == name })?.let { it.per100 * (grams / 100) }

    /** Loads the food list ahead of the first search. */
    fun warmUp() { data }

    /** The [foods] whose name has every word of [text], or all of them when it's blank. */
    fun matching(foods: List<Food>, text: String): List<Food> {
        val wanted = tokens(text)
        return if (wanted.isEmpty()) foods else foods.filter { f -> val name = tokens(f.name); wanted.all { w -> name.any { it.startsWith(w) } } }
    }

    /** Like [matching], but when nothing matches it forgives spelling and spacing, so "bigmac" and "wopper" are found. For menus, where a near miss is easy to see. */
    fun forgiving(foods: List<Food>, text: String): List<Food> = matching(foods, text).ifEmpty { closest(foods, text).map { it.first } }

    /** How the nearest dish in [foods] spells [text], or null when nothing is near. */
    fun spelling(foods: List<Food>, text: String): String? = closest(foods, text).firstOrNull()?.second

    /** The nearest dishes, each with its own spelling of what was typed. */
    private fun closest(foods: List<Food>, text: String): List<Pair<Food, String>> {
        val typed = tokens(text)
        val whole = typed.joinToString("")
        if (whole.length < 4) return emptyList()
        val near = foods.mapNotNull { f ->
            val name = f.name.lowercase().unaccented().replace("'", "").split(Regex("[^a-z0-9%]+")).filter { it.isNotEmpty() && it !in ignore }
            /** The closest run of up to [most] words in the name. */
            fun find(word: String, most: Int): Pair<Int, String>? = name.indices.flatMap { i -> (1..most).filter { i + it <= name.size }.map { name.subList(i, i + it) } }
                .mapNotNull { run -> misspelled(word, run.joinToString("") { singular(it) })?.let { it to run.joinToString(" ") } }.minByOrNull { it.first }
            val together = find(whole, typed.size + 2)
            val apart = typed.map { find(it, 2) }.takeIf { null !in it }?.filterNotNull()?.let { w -> w.sumOf { it.first } to w.joinToString(" ") { it.second } }
            listOfNotNull(together, apart).minByOrNull { it.first }?.let { Triple(f, it.first, it.second) }
        }
        val best = near.minOfOrNull { it.second } ?: return emptyList()
        return near.filter { it.second == best }.sortedBy { n -> tokens(n.first.name).count { it !in setOf("small", "regular", "medium", "large") } }.map { it.first to it.third }
    }

    /** How many letters of [typed] are wrong for [word], or null when it's likely another word. Numbers are never guessed. */
    private fun misspelled(typed: String, word: String): Int? {
        if (word == typed || typed.length >= 3 && word.startsWith(typed)) return 0
        val most = when (typed.length) { in 0..3 -> return null; in 4..6 -> 1; else -> 2 }
        if (abs(typed.length - word.length) > most || typed.filter { it.isDigit() } != word.filter { it.isDigit() } || most == 1 && typed[0] != word[0]) return null
        // Wrong, missing, extra and swapped letters each count as one.
        val d = Array(typed.length + 1) { i -> IntArray(word.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..typed.length) for (j in 1..word.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (typed[i - 1] == word[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && typed[i - 1] == word[j - 2] && typed[i - 2] == word[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[typed.length][word.length].takeIf { it <= most }
    }

    fun lookup(item: SpokenItem): Food? = best(item.food)?.let { food(it, item) }

    private fun food(e: Entry, item: SpokenItem): Food {
        fun make(label: String, grams: Double, qty: Double, note: String? = null) = Food(e.name.nice(), label, e.per100 * (grams / 100), qty, "USDA", note)
        fun Portion.food(qty: Double = item.quantity) = make(label.nice(), grams, qty)

        val typical = e.portions.firstOrNull { "not specified" in it.label }
        val named = e.portions.filter { "not specified" !in it.label && !it.label.startsWith("Guideline") }
        val ounceIsVolume = named.any { "fl oz" in it.label } && named.none { Regex("""^1 oz""").containsMatchIn(it.label) }
        val fluid = named.firstOrNull { it.label.startsWith("1 fl oz (no ice)") } ?: named.firstOrNull { it.label.startsWith("1 fl oz") }
        when (item.unit) {
            "g", "ml", "lb", "kg", "oz" -> {
                val each = when (item.unit) { "oz" -> if (ounceIsVolume && fluid != null) fluid.grams else 28.35; "lb" -> 453.6; "kg" -> 1000.0; else -> 1.0 }
                // The amount said becomes the serving, so it can be scaled as a whole.
                return make("${Numbers.trim(item.quantity)} ${item.unit}", each * item.quantity, 1.0)
            }
            null, "serving", "piece" -> Unit
            else -> {
                val word = if (item.unit == "strip") "slice" else item.unit
                val matches = named.filter { Regex("""^1 (?:[\w/ ]+ )?$word\b""").containsMatchIn(it.label) && "yields" !in it.label }
                (matches.firstOrNull { "medium" in it.label || "NFS" in it.label } ?: matches.firstOrNull { it.label.startsWith("1 $word") } ?: matches.firstOrNull()
                    ?: named.firstOrNull { word == "slice" && it.label.startsWith("1 piece") })?.let { return it.food() }
                val cup = named.firstOrNull { it.label.startsWith("1 cup") }?.grams ?: 240.0
                val grams = when (item.unit) {
                    "cup", "glass", "bowl" -> if (fluid != null) fluid.grams * 8 else cup
                    "tablespoon", "splash" -> cup / 16; "teaspoon" -> named.firstOrNull { it.label.startsWith("1 tablespoon") }?.let { it.grams / 3 } ?: (cup / 48)
                    "handful" -> 30.0; "can" -> if (fluid != null) fluid.grams * 12 else null; "bottle" -> if (fluid != null) fluid.grams * 16.9 else null
                    else -> null
                }
                if (grams != null) return make("1 ${item.unit} (about ${grams.toInt()} g)", grams, item.quantity, "The amount is an estimate. Adjust it if you know the weight.")
            }
        }
        val said = tokens(item.food)
        val size = said.firstOrNull { it in listOf("small", "medium", "large") }
        if (size != null) named.firstOrNull { it.label.startsWith("1 $size") }?.let { return it.food() }
        // "2 eggs" or "a cookie": a portion named after the food itself, unless the word was a plural with no count ("peanuts").
        val last = item.food.lowercase().split(' ').last()
        val counted = item.quantity > 1 || singular(last) == last
        val own = named.filter { p -> tokens(p.label.substringBefore('(')).let { t -> t.firstOrNull() == "1" && t.drop(1).any { it in e.head || it == "fruit" } && t.last() !in setOf("cup", "cone") } }
        if (counted) (own.firstOrNull { typical != null && abs(it.grams - typical.grams) < 0.5 } ?: own.firstOrNull { Regex("medium|regular|NFS").containsMatchIn(it.label) }
            ?: own.firstOrNull { !Regex("mini|thin|small|baby", RegexOption.IGNORE_CASE).containsMatchIn(it.label) })?.let { return it.food() }
        if (item.quantity > 1 || typical == null) listOf("1 medium", "1 regular", "1 piece", "1 slice", "1 nut")
            .firstNotNullOfOrNull { k -> named.firstOrNull { it.label.startsWith(k) } }?.let { return it.food() }
        if (typical != null) {
            val label = named.firstOrNull { abs(it.grams - typical.grams) < 0.5 }?.label ?: "1 typical serving"
            return make("${label.nice()} (${Numbers.trim(typical.grams)} g)", typical.grams, item.quantity)
        }
        return named.firstOrNull()?.food() ?: make("100 g", 100.0, item.quantity, "No usual portion on file, so amounts are per 100 g.")
    }

    /** Chain name to items, from published nutrition guides and collected menus (tools/build_restaurants.py). */
    val chains: Map<String, List<Food>> by lazy { read("/restaurants.tsv") + local }
    /** Menus of nearby places that publish no numbers, estimated by tools/build_local_menus.py from what the menu says is on the plate. */
    val local: Map<String, List<Food>> by lazy { read("/local_menus.tsv") }
    private fun read(file: String) = LocalFoods::class.java.getResourceAsStream(file)!!.bufferedReader().useLines { readChains(it) }

    /** Reads lines laid out as in tools/build_restaurants.py. */
    fun readChains(lines: Sequence<String>): Map<String, List<Food>> = lines.filter { it.isNotBlank() }.map { it.split('\t') }.groupBy({ it[0] }) { c ->
        Food(c[1], c.getOrNull(7)?.let { "1 order: $it" } ?: "1 item", Macros(c[2].toDouble(), c[3].toDouble(), c[4].toDouble(), c[5].toDouble()), source = if (c[6] == "E") MenuReader.SOURCE else "Saved menu", note = when (c[6]) {
            "E" -> "Estimated from what the menu says is on the plate. The restaurant doesn't publish nutrition."
            "0" -> "Not checked against the restaurant's guide"; "1" -> "From the restaurant's nutrition guide"; else -> "From the restaurant's ${c[6]} nutrition guide"
        })
    }

    private val otherNames = mapOf("kentucky fried chicken" to "kfc", "mickey ds" to "mcdonalds", "fridays" to "tgi fridays", "bww" to "buffalo wild wings", "rallys" to "checkers", "international house of pancakes" to "ihop", "big boy" to "frischs big boy")
    /** What nearby places serve when their name doesn't say. */
    private val kinds = mapOf("El Nopal" to "mexican", "Valle Escondido" to "mexican")
    internal fun kindOf(name: String): String? = kinds[find(name, kinds.keys) ?: find(name, kinds.keys, true)]
    private fun words(s: String) = s.lowercase().unaccented().replace(Regex("['’.-]"), "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it != "the" && it != "and" && it != "restaurant" }

    private val notChains = setOf("restaurant", "fast food", "fast foods", "pizza", "school lunch", "light ice cream", "yogurt parfait", "digiorno pizza")

    /** True for "chipotle" and "McDonald's on Main St", but not "Cavalier Grill" for CAVA. */
    private fun isChain(query: List<String>, chain: String): Boolean {
        val key = words(chain.substringBefore('/')).joinToString("")
        val typed = query.joinToString("")
        if (typed == key || (typed.length >= 4 && key.startsWith(typed))) return true
        return key.length >= 3 && query.indices.any { query.take(it + 1).joinToString("") == key }
    }

    /** The one of [names] that someone typing [typed] means. With [typos], one wrong, missing or extra letter is forgiven in longer names. */
    fun find(typed: String, names: Collection<String>, typos: Boolean = false): String? {
        val query = asked(typed)
        if (query.isEmpty()) return null
        val whole = query.joinToString("")
        fun key(n: String) = words(n.substringBefore('/')).joinToString("")
        if (typos) return names.firstOrNull { n -> key(n).let { k -> k.length >= 7 && query.indices.any { oneOff(query.take(it + 1).joinToString(""), k) } } }
        val hits = names.filter { isChain(query, it) }
        return hits.firstOrNull { key(it) == whole } ?: hits.filter { whole.startsWith(key(it)) }.maxByOrNull { key(it).length } ?: hits.minByOrNull { key(it).length }
    }

    private fun oneOff(a: String, b: String): Boolean {
        val start = a.commonPrefixWith(b).length
        val x = a.drop(start); val y = b.drop(start)
        return x.drop(1) == y.drop(1) || x.drop(1) == y || x == y.drop(1)
    }

    private fun asked(name: String): List<String> {
        val plain = words(name)
        return otherNames.entries.firstOrNull { (k, _) -> plain.joinToString(" ").let { it == k || it.startsWith("$k ") } }?.let { words(it.value) } ?: plain
    }

    /** Menu items on file for a chain, or an empty list. Chains in [newer] replace the bundled ones. */
    fun menu(name: String, newer: Map<String, List<Food>> = emptyMap(), typos: Boolean = false): List<Food> {
        val all = chains + newer
        val query = if (typos) words(find(name, all.keys, true) ?: return emptyList()) else asked(name)
        if (query.isEmpty()) return emptyList()
        val saved = all.filterKeys { isChain(query, it) }.values.flatten()
        val names = saved.map { it.name.squash() }.toSet()
        return saved + data.second.filter { "meat only" !in it.name && it.name.substringBefore(',').lowercase() !in notChains && isChain(query, it.name.substringBefore(',').replace(Regex("""\d+" .*"""), "")) }
            .filter { it.name.substringAfter(',').squash() !in names }.mapNotNull { menuItem(it) }
    }

    /** Typical dishes for a place whose name says what it serves, such as "Golden Dragon Chinese". */
    fun typical(name: String): List<Food> {
        val known = find(name, kinds.keys) ?: find(name, kinds.keys, true)
        val query = words(name).map { if (it == "american") "family" else it } + listOfNotNull(kinds[known])
        val family = "american" in words(name)
        return data.second.filter { it.name.startsWith("Restaurant,") && words(it.name.split(',')[1]).any { w -> w in query && w != "style" && (w != "family" || family) } }
            .mapNotNull { menuItem(it) }.map { it.copy(name = it.name.substringAfter(',').substringAfter(',').trim().replaceFirstChar(Char::uppercase), note = "A typical dish, not this restaurant's own menu") }
    }

    fun restaurant(name: String): List<Food> = menu(name).ifEmpty { menu(name, typos = true) }.ifEmpty { typical(name) }

    private fun menuItem(e: Entry): Food? {
        val small = Regex("""^[\d.]+ (oz|g|fl oz|serving 100 g)$""")
        val p = e.portions.filterNot { small.matches(it.label) }.let { ps -> ps.firstOrNull { it.grams >= 90 } ?: ps.maxByOrNull { it.grams } } ?: return null
        val name = e.name.replace(", analyzed 2006", "").nice()
        val note = "USDA data from 2018 or earlier"
        return if (p.label == "1 pizza") Food(name, "1 slice, an eighth (${(p.grams / 8).toInt()} g)", e.per100 * (p.grams / 800), source = "USDA", note = note)
        else Food(name, "${p.label} (${p.grams.toInt()} g)", e.per100 * (p.grams / 100), source = "USDA", note = note)
    }

    /** Drops survey shorthand: "Bread, NS as to major flour, toasted" becomes "Bread, toasted". */
    private fun String.nice() = replace(Regex(""",? (?:NS as to [^,]*|NFS)"""), "").replace("(NFS)", "").trim().tidy()
}
