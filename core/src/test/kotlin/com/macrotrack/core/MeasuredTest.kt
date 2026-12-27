package com.macrotrack.core

import kotlin.test.*

class MeasuredTest {
    private val me = Profile(Sex.MALE, 40, 178.0, 90.0, 80.0, Activity.LIGHT, 0.45)
    private val formula = GoalCalculator.plan(me).maintenanceKcal
    private fun log(days: Int, eaten: Double, kgPerDay: Double, burned: Double = 0.0) = (0..days).map { DayLog(1000L - it, if (it == 0) Macros() else Macros(eaten), burned, 90 - kgPerDay * it) }

    @Test fun measures() {
        // Losing a tenth of a kilo a day means burning 770 more than was eaten.
        assertEquals(1800 + 770.0, Measured.from(log(28, 1800.0, -0.1), me, 1000, false)!!.kcal, 1.0)
        assertEquals(2300.0, Measured.from(log(28, 2300.0, 0.0), me, 1000, false)!!.kcal, 1.0)
        // Exercise that's added to the goal separately isn't counted twice.
        assertEquals(2300.0 - 200, Measured.from(log(28, 2300.0, 0.0, 200.0), me, 1000, true)!!.kcal, 10.0)
        // Two weeks count half.
        assertEquals((formula + 2300) / 2, Measured.from(log(14, 2300.0, 0.0), me, 1000, false)!!.kcal, 1.0)
        // Logs that can't be right only move it so far.
        assertEquals(formula * 0.75, Measured.from(log(28, 1000.0, 0.0), me, 1000, false)!!.kcal, 1.0)
        // Too short, too many gaps, too few weigh-ins, or out of date.
        assertNull(Measured.from(log(10, 2300.0, 0.0), me, 1000, false))
        assertNull(Measured.from(log(28, 2300.0, 0.0).map { if (it.day % 2 == 0L) it.copy(eaten = Macros(300.0)) else it }, me, 1000, false))
        assertNull(Measured.from(log(28, 2300.0, 0.0).map { if (it.day % 9 != 0L) it.copy(weightKg = null) else it }, me, 1000, false))
        assertNull(Measured.from(log(28, 2300.0, 0.0), me, 1010, false))
        // The safe minimum still holds.
        assertTrue(GoalCalculator.plan(me, 1700.0).target.kcal >= 1500)
    }
}
