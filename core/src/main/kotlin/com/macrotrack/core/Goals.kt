package com.macrotrack.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class Sex(val label: String) { FEMALE("Female"), MALE("Male"), UNSPECIFIED("Prefer not to say") }

enum class Activity(val label: String, val factor: Double) {
    SEDENTARY("Mostly sitting", 1.2),
    LIGHT("Lightly active", 1.375),
    MODERATE("Moderately active", 1.55),
    HIGH("Very active", 1.725),
}

/** [about] is for the list to choose from, [rule] for whoever thinks up meals, and [caution] for anyone who should ask a doctor first. */
enum class Diet(val label: String, val about: String, val rule: String = "", val caution: String? = null) {
    BALANCED("Balanced", "A bit of everything. No food is off the list."),
    HIGH_PROTEIN("High protein", "More protein to stay full and keep muscle while losing weight.", "high in protein and moderate in fat", "Ask your doctor first if you have kidney disease."),
    LOW_CARB("Low carb", "Up to 130 g of carbs a day. Less bread, pasta, rice and sugar.", "low in carbs: little or no bread, pasta, rice, potatoes or sugar"),
    KETO("Keto", "Up to 50 g of total carbs a day and mostly fat. Counts all carbs, not net carbs.", "ketogenic: high in fat and very low in carbs, without bread, pasta, rice, corn, potatoes, beans or sugar",
        "Ask your doctor before keto if you take diabetes or blood pressure medicine, are pregnant or breastfeeding, or have kidney, liver or pancreas problems."),
    LOW_FAT("Low fat", "A fifth of calories from fat. Lean meat, and less frying, butter and cheese.", "low in fat: lean meat, little oil, butter or cheese, and nothing fried"),
    MEDITERRANEAN("Mediterranean", "Fish, beans, vegetables, whole grains and olive oil. Less red meat.", "Mediterranean diet: vegetables, beans, whole grains and olive oil, with fish or poultry more than red meat"),
    DASH("DASH (heart healthy)", "Made for blood pressure: vegetables, fruit, whole grains and lean protein. Go easy on salt, which this app doesn't track.", "DASH diet: vegetables, whole grains, lean protein and low-fat dairy, with little salt and saturated fat"),
    PALEO("Paleo", "Meat, fish, eggs, vegetables, fruit and nuts. No grains, beans or dairy.", "paleo: no grains, bread, pasta, rice, corn, beans, dairy or added sugar"),
    VEGETARIAN("Vegetarian", "No meat or fish. Eggs and dairy are fine.", "vegetarian: no meat, poultry, fish or seafood"),
    VEGAN("Vegan", "Nothing from animals. Ask about vitamin B12, which plants don't have.", "vegan: no meat, poultry, fish, eggs, dairy or honey");

    /** Whether a dish with [foods] in it breaks this diet's rules. Amounts of carbs and fat are judged by the numbers instead. */
    fun forbids(foods: List<String>): Boolean {
        val no = when (this) {
            VEGETARIAN -> meat; VEGAN -> "$meat|eggs?|milk|cheese|butter|cream|yogurt|honey|mayonnaise|mayo"
            PALEO -> "bread|pasta|macaroni|spaghetti|noodles?|rice|corn|tortillas?|buns?|grits|(?:black|pinto|kidney|refried|white|navy|baked) beans?|lentils?|chickpeas?|hummus|tofu|edamame|soy|peanuts?|oats|oatmeal|granola|quinoa|crackers?|milk|cheese|yogurt|sour cream"
            KETO -> "oats|oatmeal|granola|quinoa|bread|pasta|macaroni|spaghetti|noodles?|rice|corn|potato(?:es)?|(?:black|pinto|kidney|refried|white|navy) beans?|sugar"
            else -> return false
        }
        return foods.any { f -> Regex("\\b(?:$no)\\b").containsMatchIn(f.lowercase().replace("peanut butter", "peanut").replace(Regex("(?:almond|cashew) butter|butter (?:beans?|lettuce)|(?:almond|oat|coconut) (?:milk|cream)|(?<=soy) milk|cauliflower rice|vegan \\w+"), "")) }
    }
}
private const val meat = "chicken|turkey|duck|beef|steak|pork|ham|bacon|sausages?|lamb|veal|hot dogs?|pepperoni|fish|salmon|tuna|cod|tilapia|shrimp|crab|lobster|grouper|trout|catfish|anchov(?:y|ies)|chorizo|carnitas|venison"

@Serializable
data class Profile(
    val sex: Sex = Sex.UNSPECIFIED,
    val age: Int,
    val heightCm: Double,
    val weightKg: Double,
    val goalWeightKg: Double,
    val activity: Activity = Activity.LIGHT,
    /** Requested rate of change; direction comes from the goal weight. */
    val paceKgPerWeek: Double = 0.45,
    val diet: Diet = Diet.BALANCED,
)

@Serializable
data class Plan(
    val target: Macros,
    val maintenanceKcal: Double,
    /** Signed: negative is losing. */
    val kgPerWeek: Double,
    val weeksToGoal: Int?,
    val notes: List<String> = emptyList(),
)

object GoalCalculator {
    private const val KCAL_PER_KG = 7700.0
    private const val MIN_HEALTHY_BMI = 18.5

    fun validate(p: Profile): String? = when {
        p.age !in 13..110 -> "Enter an age from 13 to 110."
        p.heightCm !in 120.0..230.0 -> "Check your height."
        p.weightKg !in 30.0..320.0 -> "Check your weight."
        p.goalWeightKg !in 30.0..320.0 -> "Check your goal weight."
        else -> null
    }

    /** Mifflin-St Jeor resting energy. */
    fun restingKcal(p: Profile): Double {
        val base = 10 * p.weightKg + 6.25 * p.heightCm - 5 * p.age
        return base + when (p.sex) { Sex.MALE -> 5.0; Sex.FEMALE -> -161.0; Sex.UNSPECIFIED -> -78.0 }
    }

    /** [measured] is what someone really burns a day, used in place of the formula. */
    fun plan(p: Profile, measured: Double? = null): Plan {
        validate(p)?.let { throw IllegalArgumentException(it) }
        val notes = mutableListOf<String>()
        val maintenance = measured ?: (restingKcal(p) * p.activity.factor)
        val lowestHealthyKg = MIN_HEALTHY_BMI * (p.heightCm / 100).pow(2)

        var goal = p.goalWeightKg
        if (p.age < 18 && abs(goal - p.weightKg) > 0.5) {
            notes += "You're under 18, so this plan keeps your weight steady. Talk to a doctor before trying to change it."
            goal = p.weightKg
        } else if (goal < p.weightKg && goal < lowestHealthyKg) {
            goal = min(p.weightKg, lowestHealthyKg)
            notes += "That goal weight is below the healthy range for your height, so the plan stops at the lowest healthy weight."
        }

        val diff = goal - p.weightKg
        var kcal = maintenance
        if (abs(diff) > 0.5) {
            var pace = p.paceKgPerWeek
            val maxPace = if (diff < 0) min(1.0, p.weightKg * 0.01) else 0.5
            if (pace > maxPace + 1e-6) {
                pace = maxPace
                notes += "Pace was slowed to a safer weekly rate."
            }
            kcal += (if (diff < 0) -1 else 1) * pace * KCAL_PER_KG / 7
            val floor = if (p.sex == Sex.MALE) 1500.0 else 1200.0
            if (diff < 0 && kcal < floor) {
                kcal = min(floor, maintenance)
                notes += "Calories are held at ${floor.toInt()} a day, the usual minimum without medical supervision, so this will be slower than you asked for."
            }
        }
        val perWeek = (kcal - maintenance) * 7 / KCAL_PER_KG
        val weeks = if (abs(diff) > 0.5 && abs(perWeek) > 0.01) ceil(diff / perWeek).toInt() else null

        // Protein goes by the lighter of current and goal weight. The diet fixes fat or carbs, and the other takes the rest.
        var diet = p.diet
        if (p.age < 18 && diet in setOf(Diet.KETO, Diet.LOW_CARB, Diet.LOW_FAT, Diet.HIGH_PROTEIN)) { diet = Diet.BALANCED; notes += "You're under 18, so this uses balanced numbers. Talk to a doctor before a strict diet." }
        val leanKg = min(p.weightKg, max(goal, lowestHealthyKg))
        val proteinG = if (diet == Diet.HIGH_PROTEIN) min(2.2 * leanKg, kcal * 0.40 / 4) else min(1.6 * leanKg, kcal * 0.35 / 4)
        val mostCarbs = when (diet) { Diet.KETO -> min(50.0, kcal * 0.10 / 4); Diet.LOW_CARB -> min(130.0, kcal * 0.25 / 4); Diet.PALEO -> kcal * 0.30 / 4; else -> null }
        val fatShare = when (diet) { Diet.LOW_FAT -> 0.20; Diet.HIGH_PROTEIN, Diet.DASH -> 0.27; Diet.MEDITERRANEAN -> 0.35; else -> 0.30 }
        val fatG = if (mostCarbs != null) (kcal - proteinG * 4 - mostCarbs * 4) / 9 else kcal * fatShare / 9
        val carbsG = mostCarbs ?: max(0.0, (kcal - proteinG * 4 - fatG * 9) / 4)
        if (diet == p.diet) diet.caution?.let { notes += it }
        return Plan(Macros(kcal, carbsG, fatG, proteinG), maintenance, perWeek, weeks, notes)
    }
}
