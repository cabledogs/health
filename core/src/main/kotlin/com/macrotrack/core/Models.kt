package com.macrotrack.core

import kotlinx.serialization.Serializable

@Serializable
data class Macros(val kcal: Double = 0.0, val carbs: Double = 0.0, val fat: Double = 0.0, val protein: Double = 0.0) {
    operator fun plus(o: Macros) = Macros(kcal + o.kcal, carbs + o.carbs, fat + o.fat, protein + o.protein)
    operator fun minus(o: Macros) = Macros(kcal - o.kcal, carbs - o.carbs, fat - o.fat, protein - o.protein)
    operator fun times(x: Double) = Macros(kcal * x, carbs * x, fat * x, protein * x)

    /** Calories implied by the macros; used to spot misread labels. */
    val impliedKcal get() = 4 * carbs + 4 * protein + 9 * fat
}

@Serializable
/** A food with nutrition for one serving. The user confirms or edits it before it is logged. */
data class Food(
    val name: String,
    val serving: String,
    val perServing: Macros,
    val quantity: Double = 1.0,
    val source: String,
    /** Something the user should check, shown on the confirm screen. */
    val note: String? = null,
    /** For a packaged food whose numbers depend on the brand: what to look for in the product databases. */
    val brandSearch: String? = null,
) {
    val total get() = perServing * quantity
}

/** One tap adds all of [foods], such as coffee and its half and half. */
@Serializable
data class QuickItem(val name: String, val foods: List<Food>) {
    val total get() = foods.fold(Macros()) { a, f -> a + f.total }
}

open class LookupException(message: String, cause: Throwable? = null) : Exception(message, cause)
