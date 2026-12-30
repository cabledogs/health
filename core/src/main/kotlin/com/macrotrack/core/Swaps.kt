package com.macrotrack.core

/** A usual order at [place], and a way to order it with more protein and fewer calories. */
data class OrderSwap(val place: String, val name: String, val usual: List<Food>, val better: List<Food>, val say: List<String>, val source: String) {
    val before get() = usual.fold(Macros()) { a, f -> a + f.total }
    val after get() = better.fold(Macros()) { a, f -> a + f.total }
    val estimated get() = better.any { it.note == "Estimated" }
    /** Usual portions for a type of food, not one restaurant's own numbers. */
    val typical get() = place.startsWith("*")
}

/** [dish] with its [side] replaced by [other]. */
data class SideSwap(val dish: Food, val side: Food, val other: Food) {
    val saves get() = side.total.kcal - other.total.kcal
    /** The dish's numbers count its side, so that comes off. */
    val swapped get() = (dish.total - side.total + other.total).let { m ->
        Food("${dish.name}, ${other.name.lowercase()} instead of ${side.name.lowercase()}", "1 order", Macros(maxOf(m.kcal, 0.0), maxOf(m.carbs, 0.0), maxOf(m.fat, 0.0), maxOf(m.protein, 0.0)), source = dish.source, note = "Worked out from the side's usual numbers")
    }
}

object Swaps {
    private val all: List<OrderSwap> by lazy { Swaps::class.java.getResourceAsStream("/swaps.txt")!!.bufferedReader().useLines { read(it) } }
    val places get() = all.map { it.place }.distinct().filterNot { it.startsWith("*") }
    /** Types of food with swaps for places that don't publish numbers. */
    val kinds get() = all.filter { it.typical }.map { it.place.drop(1) }.distinct()
    fun ofKind(kind: String) = all.filter { it.place == "*$kind" }

    /** What a restaurant serves, when its name says or it's known. */
    fun kindOf(restaurant: String): String? = LocalFoods.kindOf(restaurant)?.let { k -> kinds.firstOrNull { it.equals(k, true) } }
        ?: names.firstOrNull { it.second.containsMatchIn(restaurant.lowercase().unaccented()) }?.first
    private val names = listOf(
        "Barbecue" to "\\b(bbq|b-b-q|barbe[cq]ue|smokehouse|ribs?|rib city|city barbeque)\\b", "Steakhouse" to "steak|roadhouse|chophouse|\\bchop house\\b",
        "Mexican" to "mexican|mexico|cantina|taqueria|\\btacos?\\b|tequila|burrito|\\b(el|los|las) [a-z]+", "Chinese" to "chinese|china|\\bwok\\b|szechuan|hunan|dragon|mandarin|peking",
        "Italian" to "ital|trattoria|ristorante|osteria|\\bpasta|carrabba|maggiano|buca di beppo", "Seafood" to "seafood|\\bfish|oyster|\\bcrab|lobster|shrimp|bonefish|\\bclam",
        "Breakfast" to "breakfast|pancake|waffle|\\beggs?\\b|brunch|first watch|bob evans|perkins", "American" to "\\bamerican\\b|tavern|\\bpubs?\\b|\\bbar\\b|\\bgrille?\\b|sports|brew|ale ?house|diner|burger|ruby tuesday|red robin",
    ).map { it.first to Regex(it.second) }

    fun at(restaurant: String): List<OrderSwap> {
        val place = LocalFoods.find(restaurant, places) ?: LocalFoods.find(restaurant, places, true) ?: return emptyList()
        return all.filter { it.place == place }
    }

    /** The swap for a combo with [main], such as "Big Mac". */
    fun forMain(place: String, main: String): OrderSwap? = main.squash().let { k -> at(place).firstOrNull { s -> s.usual.first().name.squash().let { it == k || k.length > 5 && (it.startsWith(k) || k.startsWith(it)) } } }

    internal fun read(lines: Sequence<String>): List<OrderSwap> {
        val out = ArrayList<OrderSwap>()
        var menu = emptyList<Food>(); var place = ""; var source = ""
        fun food(quantity: String, what: String): Food {
            if (what.startsWith("@")) return menu.first { it.name == what.drop(1) }.let { it.copy(quantity = quantity.toDouble(), note = if (it.note.orEmpty().startsWith("Estimated")) "Estimated" else null) }
            if (what.startsWith("%")) what.drop(1).split(';').let { (g, usda, name) -> return Food(name, "about $g g", LocalFoods.weighed(usda, g.toDouble()) ?: error(usda), 1.0, source, "Typical numbers") }
            val (name, kcal, carbs, fat, protein) = what.split(';')
            return Food(name.removePrefix("~"), "1 item", Macros(kcal.toDouble(), carbs.toDouble(), fat.toDouble(), protein.toDouble()), quantity.toDouble(), source, if (name.startsWith("~")) "Estimated" else null)
        }
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.split('|', limit = 3)
            fun change(f: OrderSwap.() -> OrderSwap) { out += out.removeAt(out.lastIndex).f() }
            when (c[0]) {
                "place" -> { place = c[1]; source = c[2]; menu = LocalFoods.chains[place].orEmpty() }
                "swap" -> out += OrderSwap(place, c[1], emptyList(), emptyList(), emptyList(), source)
                "usual" -> change { copy(usual = usual + food(c[1], c[2])) }
                "better" -> change { copy(better = better + food(c[1], c[2])) }
                "drink" -> Size.valueOf(c[1]).let { s -> change { copy(usual = usual + Combos.drink("Coke", s)!!, better = better + Combos.drink("Diet Coke", s)!!, say = listOf("Diet or zero sugar soda, unsweet tea or water to drink")) } }
                "say" -> change { copy(say = say.filterNot { it == DRINK } + c[1] + say.filter { it == DRINK }) }
                else -> error(line)
            }
        }
        return out
    }
    private const val DRINK = "Diet or zero sugar soda, unsweet tea or water to drink"

    // ---- Sides, at any restaurant ----

    private class Kind(val name: String, val said: Regex, val typical: SpokenItem)
    private fun kind(name: String, said: String, quantity: Double, unit: String?, food: String) = Kind(name, Regex("\\b(?:$said)\\b"), SpokenItem(quantity, unit, food))
    private val heavy = listOf(
        kind("Fries", "(?:french |steak |waffle |curly |sweet potato |seasoned |house |shoestring )?(?:fries|frites)", 145.0, "g", "french fries"),
        kind("Tots", "(?:tater )?tots", 1.0, "cup", "tater tots"), kind("Onion rings", "onion rings?", 1.0, "cup", "onion rings"),
        kind("Mac and cheese", "mac(?:aroni)? (?:and|&|n) cheese|mac n' cheese", 1.0, "cup", "macaroni and cheese"),
        kind("Loaded baked potato", "loaded (?:baked )?potato", 1.0, null, "loaded baked potato"),
        kind("Mashed potatoes", "mashed potato(?:es)?|whipped potatoes|smashed potatoes", 1.0, "cup", "mashed potatoes"),
        kind("Hash browns", "hash ?browns?(?: casserole)?|home fries", 1.0, "cup", "hash browns"), kind("Potato salad", "potato salad", 0.75, "cup", "potato salad"),
        kind("Potato chips", "(?:potato |kettle |house |saratoga )chips", 1.0, "oz", "potato chips"), kind("Coleslaw", "cole ?slaw|slaw", 0.75, "cup", "coleslaw"),
    )
    private val light = listOf(
        kind("Steamed broccoli", "broccoli|broccolini", 1.0, "cup", "steamed broccoli"), kind("Green beans", "green beans|haricots? verts?", 1.0, "cup", "green beans"),
        kind("Side salad, dressing on the side", "(?:side|house|garden) salad|garden side salad", 1.5, "cup", "garden salad no dressing"), kind("Fresh fruit", "fruit(?: cup| bowl)?", 1.0, "cup", "fruit salad"),
        kind("Asparagus", "asparagus", 1.0, "cup", "asparagus"), kind("Vegetables", "(?:mixed |steamed |seasonal |grilled |roasted )?(?:vegetables|veggies)|vegetable medley", 1.0, "cup", "mixed vegetables"),
        kind("Beans", "(?:pinto|black) beans", 0.5, "cup", "pinto beans"), kind("Greens", "(?:turnip|collard) greens", 1.0, "cup", "collard greens"), kind("Cottage cheese", "cottage cheese", 0.5, "cup", "cottage cheese"),
    )
    /** Words that may surround a side's name on a menu without making it a dish of its own. */
    private val around = Regex("\\b(?:side|of|the|a|an|small|medium|large|regular|reg|sm|md|lg|cup|bowl|fresh|steamed|sauteed|seasoned|southern|house|homemade|style|cut|crinkle|classic|creamy|garlic|cheddar|buttered|butter|no dressing|without dressing|crispy|battered|natural|and|with|full|half|aussie|jr)\\b")
    private fun plain(s: String) = s.lowercase().unaccented().replace(Regex("[^a-z0-9'& ]"), " ").replace(Regex(" +"), " ").trim()

    /** A side sold by itself on [menu]. */
    private fun own(k: Kind, menu: List<Food>): Food? = menu.filter { f ->
        val n = plain(f.name)
        "per 100" !in n && f.perServing.kcal in 5.0..750.0 && k.said.containsMatchIn(n) && around.replace(k.said.replace(n, " "), " ").none { it.isLetter() }
    }.minByOrNull { f -> plain(f.name).let { n -> if (Regex("\\b(?:kids|large|lg|jr)\\b").containsMatchIn(n)) 1 else 0 } }?.copy(quantity = 1.0)

    private val typicals = HashMap<String, Food?>()
    private fun typical(k: Kind): Food? = synchronized(typicals) { typicals.getOrPut(k.name) { if (k.name.startsWith("Side salad")) sideSalad else usda(k, k.typical) } }
    /** USDA's lettuce salad with assorted vegetables. Looking it up by name finds ones with meat in them. */
    private val sideSalad = Food("Side salad, dressing on the side", "about 120 g", Macros(24.0, 4.58, 0.2, 1.07) * 1.2, source = "USDA", note = "Typical numbers")
    private fun usda(k: Kind, i: SpokenItem) = MealPlan.onPlate(i)?.let { Food(k.name, it.serving, it.total, source = "USDA", note = "Typical numbers") }

    /** The heavy side that comes with [dish], going by its name or what's listed on the plate. */
    fun sideOf(dish: Food, menu: List<Food>): Food? {
        val plate = dish.serving.substringAfter("1 order: ", "").split(", ").filter { it.isNotBlank() }
        for (k in heavy) {
            plate.firstOrNull { k.said.containsMatchIn(plain(it)) }?.let { p ->
                val m = Regex("^([\\d.]+) (?:(cup|oz|tablespoon|slice) )?(.+)$").find(p.trim())
                return m?.let { usda(k, SpokenItem(it.groupValues[1].toDouble(), it.groupValues[2].ifEmpty { null }, it.groupValues[3])) } ?: typical(k)
            }
            val with = plain(dish.name).split(Regex(" (?:with|w) | & | and (?!cheese)"), 2).getOrNull(1) ?: continue
            if (k.said.containsMatchIn(with)) return own(k, menu) ?: typical(k)
        }
        return null
    }

    /** Lighter sides at a restaurant with [menu]. Usual ones fill in at a [sitDown] place, which will nearly always have some vegetable. */
    fun lighter(menu: List<Food>, sitDown: Boolean): List<Food> {
        val own = light.mapNotNull { own(it, menu) }.filter { it.perServing.kcal <= 220 }.distinctBy { it.name }.sortedByDescending { it.perServing.protein * 10 - it.perServing.kcal * 0.5 }
        return if (own.isNotEmpty() || !sitDown) own.take(4) else light.take(3).mapNotNull(::typical)
    }

    /** Heavy sides that a restaurant sells, for a dish that doesn't say what it comes with. */
    fun heavier(menu: List<Food>): Food? = heavy.firstNotNullOfOrNull { own(it, menu) }

    fun sides(dish: Food, menu: List<Food>, sitDown: Boolean): List<SideSwap> {
        val side = sideOf(dish, menu)?.takeIf { it.total.kcal < dish.total.kcal } ?: return emptyList()
        return lighter(menu, sitDown).map { SideSwap(dish, side, it) }.filter { it.saves >= 50 }
    }
}
