package com.macrotrack.core

import kotlin.math.max

data class Suggestion(val food: Food, val fits: Boolean, val over: List<String>)

object MenuRanker {
    fun judge(food: Food, budget: Macros): Suggestion {
        val t = food.total
        val over = buildList {
            if (t.kcal > budget.kcal * 1.03) add("calories")
            if (t.carbs > budget.carbs * 1.05) add("carbs")
            if (t.fat > budget.fat * 1.05) add("fat")
        }
        return Suggestion(food, over.isEmpty(), over)
    }

    /** Best matches first. Whether something fits is worked out here, never taken from the data source. */
    fun rank(menu: List<Food>, budget: Macros, limit: Int = 12): List<Suggestion> = menu
        .filter { it.total.kcal >= 80 }
        // Drinks, butter and sauces have next to no protein. They fit nearly any goal, and aren't a meal.
        .let { all -> all.filter { it.total.protein >= 2.5 }.ifEmpty { all } }
        .distinctBy { it.name to it.serving }
        .map { judge(it, budget) to score(it.total, budget) }
        .sortedWith(compareByDescending<Pair<Suggestion, Double>> { it.first.fits }.thenByDescending { it.second })
        .take(limit).map { it.first }

    private fun score(t: Macros, b: Macros): Double {
        fun excess(v: Double, cap: Double) = max(0.0, v - cap) / max(cap, 1.0)
        val filling = (t.kcal / max(b.kcal, 1.0)).coerceAtMost(1.0)
        val protein = (t.protein / max(b.protein, 1.0)).coerceAtMost(1.0)
        return filling + 1.5 * protein - 3 * (excess(t.kcal, b.kcal) + excess(t.carbs, b.carbs) + excess(t.fat, b.fat))
    }
}
