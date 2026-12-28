package com.macrotrack.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.macrotrack.core.*

/** Workout routines, and the workout going on now. */
class Training(private val m: AppModel, private val prefs: Prefs) {
    /** Routines the user made or changed. One with a starter's name takes its place. */
    private var own by mutableStateOf(prefs.routines)
    val routines get() = own + Workouts.starters.filter { s -> own.none { it.name == s.name } }
    fun isOwn(r: Routine) = own.any { it.name == r.name }
    var active by mutableStateOf(prefs.workout); private set
    /** The last thing done for each exercise, by name. */
    var last by mutableStateOf(emptyMap<String, DoneSet>()); internal set
    /** The routine being made or changed, with its old name. */
    var editing by mutableStateOf<Pair<Routine, String?>?>(null)

    private fun keepOwn(l: List<Routine>) { own = l; prefs.routines = l }
    private fun keep(w: Workout?) { active = w; prefs.workout = w }

    fun today(weekday: Int) = routines.filter { weekday in it.days }

    fun save(r: Routine, old: String?): Boolean {
        val name = r.name.trim().take(60)
        if (name.isEmpty()) { m.message = "Give it a name first."; return false }
        if (r.moves.none { it.name.isNotBlank() }) { m.message = "Add at least one exercise."; return false }
        if (name != old && routines.any { it.name.equals(name, true) }) { m.message = "There's already a routine called $name."; return false }
        val clean = r.copy(name = name, moves = r.moves.filter { it.name.isNotBlank() }.map { it.copy(name = it.name.trim().take(60), sets = it.sets.coerceIn(1, 20), reps = it.reps.coerceIn(0, 200), seconds = it.seconds.coerceIn(0, 7200)).let { x -> if (x.reps == 0 && x.seconds == 0) x.copy(reps = 10) else x } })
        keepOwn(own.filter { it.name != old && it.name != name } + clean); editing = null
        return true
    }
    /** A changed starter goes back to how it was. */
    fun delete(r: Routine) { keepOwn(own.filter { it.name != r.name }); editing = null }
    fun plan(r: Routine, weekday: Int) { val n = r.copy(days = if (weekday in r.days) r.days - weekday else r.days + weekday); keepOwn(if (isOwn(r)) own.map { if (it.name == r.name) n else it } else own + n) }

    fun start(r: Routine) { keep(Workout(r, m.now(), last = m.now())) }

    fun doneSet(amount: Int, kg: Double) {
        val w = active ?: return; val (i, n) = w.next ?: return; val move = w.routine.moves[i]; val now = m.now()
        val set = if (move.seconds > 0) DoneSet(move.name, 0, kg, amount) else DoneSet(move.name, amount, kg)
        val after = w.copy(sets = w.sets + set, last = now)
        // No rest once everything is done.
        keep(after.copy(restUntil = if (after.next == null || move.rest == 0) 0 else now + move.rest * 1000L))
        last = last + (move.name to set)
    }
    fun undoSet() { active?.let { w -> keep(w.copy(sets = w.sets.dropLast(1), restUntil = 0, last = m.now())) } }
    fun skipRest() { active?.let { keep(it.copy(restUntil = 0)) } }
    /** Goes on to the next exercise without doing the sets that are left. */
    fun skipMove() { active?.let { w -> val i = w.next?.first ?: return; val r = w.routine; keep(w.copy(routine = r.copy(moves = r.moves.mapIndexedNotNull { n, x -> if (n != i) x else x.copy(sets = w.done(i)).takeIf { it.sets > 0 } }), restUntil = 0, last = m.now())) } }
    fun drop() = keep(null)

    /** How long it went on. One that was forgotten ends ten minutes after its last set. */
    fun minutes(w: Workout): Double = ((minOf(m.now(), w.last + maxOf(600_000L, (w.next?.let { (i, _) -> w.routine.moves[i].seconds } ?: 0) * 1000L + 600_000L)) - w.start) / 60_000.0).coerceAtLeast(1.0)
    fun finish() {
        val w = active ?: return
        if (w.sets.isEmpty()) { drop(); m.message = "Nothing was done, so nothing was logged."; return }
        val min = minutes(w)
        m.logWorkout(w, min, Workouts.burned(w.routine, min, m.profile?.weightKg ?: 80.0))
        keep(null)
    }
}
