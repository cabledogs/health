package com.macrotrack.core

/** Turns product search results into a short list of brands for something already eaten. */
object Brands {
    private val measures = setOf("g", "gram", "ml", "oz", "ounce", "cup", "tbsp", "tablespoon", "tsp", "teaspoon", "serving", "portion", "container", "package", "fl")

    /** [found] with the amount matched to [eaten], at most two per brand. */
    fun options(eaten: Food, found: List<Food>, limit: Int = 6): List<Food> {
        val perBrand = HashMap<String, Int>()
        return found.filter { it.perServing.kcal > 0 && it.serving != "100 g" }
            .map { it.copy(name = it.name.replace(Regex("\\s+"), " "), quantity = quantity(eaten, it)) }
            .distinctBy { it.name.squash().take(8) to it.total.kcal.toInt() }
            .filter { perBrand.merge(it.name.substringBefore(' ').squash(), 1, Int::plus)!! <= 2 }.take(limit)
    }

    /** How many of [option]'s servings make up what was eaten: three sausages are one serving of "3 links (59 g)". */
    fun quantity(eaten: Food, option: Food): Double {
        val a = amount(eaten.serving); val b = amount(option.serving)
        val pieces = a != null && b != null && (a.second == b.second || a.second !in measures && b.second !in measures)
        if (pieces) return eaten.quantity * a!!.first / b!!.first
        val x = grams(eaten.serving); val y = grams(option.serving)
        return if (x != null && y != null) eaten.quantity * x / y else eaten.quantity
    }

    /** Like [quantity], but null when the two servings can't be compared, so nothing gets multiplied by a wrong size. */
    fun measured(eaten: Food, option: Food): Double? {
        val a = amount(eaten.serving); val b = amount(option.serving)
        val comparable = a != null && b != null && (a.second == b.second || a.second !in measures && b.second !in measures) || grams(eaten.serving) != null && grams(option.serving) != null
        return if (comparable || eaten.quantity == 1.0 && a?.second !in measures - "serving") quantity(eaten, option) else null
    }

    private fun amount(serving: String): Pair<Double, String>? {
        val m = Regex("""^([\d.]+)\s*([a-z]+)""").find(Numbers.normalize(serving.lowercase())) ?: return null
        return (m.groupValues[1].toDoubleOrNull()?.takeIf { it > 0 } ?: return null) to m.groupValues[2].removeSuffix("s")
    }
    private fun grams(serving: String) = Regex("""([\d.]+)\s*g\b""").find(serving.lowercase())?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }
}
