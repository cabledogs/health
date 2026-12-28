package com.macrotrack.core

/** One food from a spoken sentence. [unit] is null for countable things ("2 eggs"). */
@kotlinx.serialization.Serializable data class SpokenItem(val quantity: Double, val unit: String?, val food: String)

object MealParser {
    private val unitWords = mapOf(
        "cup" to "cup", "cups" to "cup", "tablespoon" to "tablespoon", "tablespoons" to "tablespoon", "tbsp" to "tablespoon",
        "teaspoon" to "teaspoon", "teaspoons" to "teaspoon", "tsp" to "teaspoon",
        "ounce" to "oz", "ounces" to "oz", "oz" to "oz", "gram" to "g", "grams" to "g", "g" to "g",
        "pound" to "lb", "pounds" to "lb", "lb" to "lb", "lbs" to "lb", "kilo" to "kg", "kilos" to "kg", "kg" to "kg",
        "ml" to "ml", "milliliters" to "ml", "slice" to "slice", "slices" to "slice", "piece" to "piece", "pieces" to "piece",
        "bowl" to "bowl", "bowls" to "bowl", "glass" to "glass", "glasses" to "glass", "can" to "can", "cans" to "can",
        "bottle" to "bottle", "bottles" to "bottle", "strip" to "strip", "strips" to "strip", "scoop" to "scoop", "scoops" to "scoop",
        "splash" to "splash", "splashes" to "splash", "handful" to "handful", "handfuls" to "handful", "serving" to "serving", "servings" to "serving",
    )
    private val sizes = setOf("small", "medium", "large")
    private val compounds = listOf("mac and cheese", "macaroni and cheese", "peanut butter and jelly", "ham and cheese",
        "fish and chips", "biscuits and gravy", "half and half", "rice and beans", "franks and beans",
        "spaghetti and meatballs", "cookies and cream", "chicken and waffles", "surf and turf", "salt and vinegar chips",
        "bacon and cheese", "chicken and rice", "beef and broccoli", "bread and butter pickles")

    private val lead = Regex(
        """^(?:(?:ok|okay|so|um|uh|hey|today|just|then|also|plus|and|with|for (?:breakfast|lunch|dinner|(?:a )?snack)|""" +
            """i|i've|we|had|have|having|ate|eaten|drank|got|i'm|eating|drinking|log|add|some|of|the|my|about|around|maybe|like)\b[ ,]*)+""")
    private val tail = Regex("""[ ,]*\b(?:for (?:breakfast|lunch|dinner|(?:a )?snack)|today|this morning|tonight|just now|please|on the side)\b[ ,.]*$""")

    fun parse(text: String): List<SpokenItem> {
        var t = text.lowercase()
        compounds.forEach { t = t.replace(it, it.replace(" and ", " \u0001 ")) }
        t = Numbers.normalize(t)
        // Split only on separators, never on the decimal point.
        return t.split(Regex("""\s*(?:[,;]|\.(?!\d)|\band\b|\bwith\b|\bplus\b|\balso\b|\bthen\b)\s*"""))
            .mapNotNull { item(it.replace("\u0001", "and")) }
    }

    private fun item(raw: String): SpokenItem? {
        var s = tail.replace(raw.trim(), "")
        s = lead.replace(s, "").trim()
        // "half and half" is a food, though its words also look like numbers.
        if (s.contains("0.5 and 0.5")) s = s.replace("0.5 and 0.5", "half and half")
        if (s.isBlank()) return null

        var qty = 1.0
        val num = Regex("""^([\d.]+)\s*(?=[a-z])""").find(s)
        if (num != null) {
            qty = num.groupValues[1].toDoubleOrNull() ?: 1.0
            s = s.substring(num.range.last + 1).trim()
        } else {
            s = s.replace(Regex("""^an? """), "")
        }
        val words = s.split(" ").filter { it.isNotEmpty() }.toMutableList()
        // "a large glass of milk": the size belongs to the unit, so it is dropped.
        if (words.size > 2 && words[0] in sizes && words[1] in unitWords) words.removeAt(0)
        var unit: String? = null
        if (words.size > 1 && words[0] in unitWords) {
            unit = unitWords[words.removeAt(0)]
            if (words.first() == "of") words.removeAt(0)
        } else if (words.size > 2 && words[0] == "fl" && words[1] in setOf("oz", "ounces")) {
            unit = "oz"; repeat(2) { words.removeAt(0) }
        }
        while (words.isNotEmpty() && words[0] in setOf("of", "a", "an", "the", "some")) words.removeAt(0)
        val food = words.joinToString(" ").trim(' ', '.', '!', '?')
        return if (food.isBlank() || food.all { !it.isLetter() } || qty <= 0) null else SpokenItem(qty, unit, food)
    }
}
