package com.macrotrack.core

import kotlin.math.abs

/** One day of the diary. [weightKg] is null on days without a weigh-in. Days are counted, such as since 1970. */
data class DayLog(val day: Long, val eaten: Macros = Macros(), val burned: Double = 0.0, val weightKg: Double? = null)

/** What someone really burns a day, worked out from what they ate and how their weight moved. */
data class Measured(val kcal: Double, val days: Int, val averageEaten: Double, val kgPerWeek: Double) {
    companion object {
        private const val KCAL_PER_KG = 7700.0
        const val MIN_DAYS = 14
        private const val WINDOW = 28

        /**
         * Null until there's enough to go on. [today] is left out because it isn't over. With [eatBack], exercise is added to the
         * goal separately, so it's taken out here to not count twice.
         */
        fun from(log: List<DayLog>, p: Profile, today: Long, eatBack: Boolean): Measured? {
            val recent = log.filter { it.day in today - WINDOW..today }
            val weighed = recent.filter { it.weightKg != null }.sortedBy { it.day }
            if (weighed.size < 5) return null
            val first = weighed.first().day; val last = weighed.last().day
            if (last - first < MIN_DAYS - 1 || today - last > 4) return null
            // A day with hardly any food on it was probably not written down.
            val full = recent.filter { it.day in first until minOf(today, last + 1) && it.eaten.kcal >= GoalCalculator.restingKcal(p) * 0.5 }
            val span = (minOf(today, last + 1) - first).toInt()
            if (full.size < span * 0.75) return null
            // A line through every weigh-in, so one salty dinner doesn't decide.
            val mx = weighed.map { it.day.toDouble() }.average(); val my = weighed.map { it.weightKg!! }.average()
            val slope = weighed.sumOf { (it.day - mx) * (it.weightKg!! - my) } / weighed.sumOf { (it.day - mx) * (it.day - mx) }
            val eaten = full.map { it.eaten.kcal }.average()
            val exercise = if (eatBack) recent.filter { it.day in first until minOf(today, last + 1) }.sumOf { it.burned } / span else 0.0
            val seen = eaten - slope * KCAL_PER_KG - exercise
            // Two weeks count half against the formula and four weeks count fully, and forgotten snacks can't move it far.
            val formula = GoalCalculator.restingKcal(p) * p.activity.factor
            val trust = (span / WINDOW.toDouble()).coerceIn(0.5, 1.0)
            return Measured((formula + (seen - formula) * trust).coerceIn(formula * 0.75, formula * 1.25), span, eaten, slope * 7)
        }
    }

    /** Whether it's far enough from [current] to be worth changing a goal over. */
    fun matters(current: Double) = abs(kcal - current) >= 75
}
