package com.macrotrack.core

import kotlinx.serialization.Serializable

/** One exercise of a routine: [sets] of [reps], or of [seconds] when it's timed. [rest] is in seconds. */
@Serializable data class Move(val name: String, val sets: Int = 3, val reps: Int = 10, val seconds: Int = 0, val rest: Int = 60, val tip: String = "") {
    val inWords get() = "$sets × " + if (seconds > 0) (if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds s") else "$reps"
}

/** [days] are the weekdays it's planned for, with Monday as 1. */
@Serializable data class Routine(val name: String, val about: String = "", val kind: Exercise = Exercise.WEIGHTS, val moves: List<Move> = emptyList(), val days: Set<Int> = emptySet()) {
    /** Rough length: about three seconds a rep, plus the rests and getting set up. */
    val minutes get() = (moves.sumOf { m -> m.sets * ((if (m.seconds > 0) m.seconds else m.reps * 3 + 10) + m.rest) } / 60).coerceAtLeast(1)
}

/** One set as it was done. [weight] is in kilograms, zero without any. */
@Serializable data class DoneSet(val move: String, val reps: Int, val weight: Double = 0.0, val seconds: Int = 0)

/** A workout that's going on, or has ended. Times are in milliseconds since 1970. */
@Serializable data class Workout(val routine: Routine, val start: Long, val sets: List<DoneSet> = emptyList(), val restUntil: Long = 0, val last: Long = start) {
    /** The exercise and the number of the set that come next, or null when all of it is done. */
    val next: Pair<Int, Int>? get() = routine.moves.withIndex().firstNotNullOfOrNull { (i, m) -> done(i).takeIf { it < m.sets }?.let { i to it + 1 } }
    /** The same exercise can be in a routine twice. */
    fun done(move: Int): Int { val name = routine.moves[move].name; val before = routine.moves.take(move).filter { it.name == name }.sumOf { it.sets }; return (sets.count { it.move == name } - before).coerceIn(0, routine.moves[move].sets) }
}

object Workouts {
    private fun s(name: String, sets: Int, reps: Int, rest: Int = 60, tip: String = "") = Move(name, sets, reps, 0, rest, tip)
    private fun t(name: String, sets: Int, seconds: Int, rest: Int = 30, tip: String = "") = Move(name, sets, 0, seconds, rest, tip)

    val starters = listOf(
        Routine("Beginner full body", "No equipment. Two or three days a week.", moves = listOf(s("Bodyweight squat", 3, 10, tip = "Sit back and keep your heels down."), s("Incline push-up", 3, 8, tip = "Hands on a counter or bench. Go lower as it gets easier."), s("Glute bridge", 3, 12, tip = "Squeeze at the top for a second."), s("Reverse lunge", 2, 8, tip = "Per leg. Hold on to something if you need to."), t("Plank", 3, 20, 45, "Keep a straight line from head to heels."))),
        Routine("Dumbbell full body", "One pair of dumbbells. Two or three days a week.", moves = listOf(s("Goblet squat", 3, 10, 75, "Hold one dumbbell against your chest."), s("Dumbbell bench press", 3, 10, 75, "On the floor works too."), s("One-arm dumbbell row", 3, 10, 60, "Per side. Pull your elbow toward your hip."), s("Dumbbell Romanian deadlift", 3, 10, 75, "Push your hips back and keep your back flat."), s("Dumbbell shoulder press", 2, 10, 75), t("Plank", 3, 30, 45))),
        Routine("Push day", "Gym. Chest, shoulders and triceps.", moves = listOf(s("Bench press", 4, 8, 120, "Use a spotter or safety bars."), s("Overhead press", 3, 8, 90), s("Incline dumbbell press", 3, 10, 90), s("Lateral raise", 3, 12, 60), s("Triceps pushdown", 3, 12, 60))),
        Routine("Pull day", "Gym. Back and biceps.", moves = listOf(s("Lat pulldown", 4, 10, 90), s("Seated cable row", 3, 10, 90), s("Dumbbell row", 3, 10, 75, "Per side."), s("Face pull", 3, 15, 60), s("Dumbbell curl", 3, 12, 60))),
        Routine("Leg day", "Gym. Legs and glutes.", moves = listOf(s("Squat", 4, 8, 120, "Set the safety bars just below your lowest point."), s("Romanian deadlift", 3, 10, 90, "Keep your back flat and the bar close."), s("Leg press", 3, 12, 90), s("Leg curl", 3, 12, 60), s("Calf raise", 3, 15, 45))),
        Routine("Core", "No equipment, about 10 minutes.", moves = listOf(t("Plank", 3, 30, 30), s("Dead bug", 3, 10, 30, "Per side. Keep your lower back on the floor."), t("Side plank", 2, 20, 30, "Per side."), s("Bird dog", 3, 10, 30, "Per side, slowly."))),
        Routine("20-minute intervals", "No equipment. Work hard, then catch your breath.", Exercise.HIIT, listOf(t("March or jog in place", 1, 120, 15, "Warm up."), t("Squat to reach", 4, 40, 20), t("Mountain climber", 4, 40, 20, "Hands on a bench is easier."), t("Step jack or jumping jack", 4, 40, 20), t("Fast feet", 4, 40, 20), t("Easy walk", 1, 120, 0, "Cool down."))),
        Routine("12-3-30 treadmill walk", "12% incline at 3 mph for 30 minutes. Start with less incline if you're new to it.", Exercise.INCLINE_WALK, listOf(t("Incline walk", 1, 1800, 0, "Don't hold the rails."))),
        Routine("Stretch and mobility", "Slow and easy, on rest days or after a workout.", Exercise.YOGA, listOf(t("Hamstring stretch", 2, 30, 10, "Per side."), t("Hip flexor stretch", 2, 30, 10, "Per side."), t("Chest doorway stretch", 2, 30, 10), s("Cat-cow", 2, 10, 15), t("Child's pose", 2, 45, 10))),
    )

    /** Calories above resting for a workout of [minutes], with its rests. */
    fun burned(r: Routine, minutes: Double, weightKg: Double) = if (r.kind == Exercise.INCLINE_WALK && r.name.startsWith("12-3-30")) r.kind.burned(minutes, weightKg, 3.0, 12.0) else if (r.kind.hilly) r.kind.burned(minutes, weightKg, r.kind.usualMph, r.kind.usualIncline) else r.kind.burned(minutes, weightKg)
}
