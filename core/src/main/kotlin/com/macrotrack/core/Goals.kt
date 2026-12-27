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

        // Protein from the lighter of current and goal weight, fat at 30% of calories, carbs take the rest.
        val proteinG = min(1.6 * min(p.weightKg, max(goal, lowestHealthyKg)), kcal * 0.35 / 4)
        val fatG = kcal * 0.30 / 9
        val carbsG = max(0.0, (kcal - proteinG * 4 - fatG * 9) / 4)
        return Plan(Macros(kcal, carbsG, fatG, proteinG), maintenance, perWeek, weeks, notes)
    }
}
