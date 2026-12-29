package com.macrotrack.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.macrotrack.core.*
import kotlinx.serialization.Serializable
import java.time.LocalDate

enum class PlanPage(val label: String) { WEEK("Week"), PREP("Meal prep"), GROCERIES("Groceries"), RECIPES("Recipes"), IDEAS("Use what I have") }

/** How the user likes their plans. [meals] are places in the diary's list of meals. With [whole], the meals planned share the whole day's calories. */
@Serializable data class PlanSetup(val days: Int = 7, val meals: Set<Int> = setOf(0, 1, 2, 3), val prep: Boolean = false, val people: Int = 1, val whole: Boolean = false)

/** The week plan, its groceries and the recipes. */
class Planner(private val m: AppModel, private val prefs: Prefs) {
    var page by mutableStateOf(PlanPage.WEEK)
    var setup by mutableStateOf(prefs.planSetup); private set
    var week by mutableStateOf(prefs.week); private set
    /** Whether the questions for a new plan are shown over the present one. */
    var starting by mutableStateOf(false)
    var avoided by mutableStateOf(prefs.avoided); private set
    private val seen = HashSet<String>()

    private val diet get() = m.profile?.diet ?: Diet.BALANCED
    /** What the planned meals of a day should add up to. */
    val goal: Macros? get() = m.plan?.target?.let { WeekPlanner.budget(it, setup.meals, setup.whole) }

    fun change(s: PlanSetup) { setup = s; prefs.planSetup = s }
    fun avoid(a: Avoided) { avoided = a; prefs.avoided = a }
    private fun keep(w: WeekPlan?) { week = w; prefs.week = w }

    fun build(start: LocalDate) {
        val g = goal ?: run { m.message = "Build your daily goal first, so the plan knows what to aim for."; m.go(Tab.GOALS); return }
        val made = WeekPlanner.build(start.toEpochDay(), setup.days, setup.meals, g, diet, avoided, setup.prep, setup.people, (System.nanoTime() % 100_000).toInt())
        val missing = setup.meals.filter { s -> made.meals.none { it.meal == s } }
        if (made.meals.isEmpty()) { m.message = "None of the recipes fit your diet and the foods you avoid. Try avoiding less, or ask for new ideas under Recipes."; return }
        seen.clear(); keep(made.copy(extras = week?.extras.orEmpty())); starting = false
        if (missing.isNotEmpty()) m.message = "No recipe fits for ${missing.joinToString { Cookbook.MEALS[it].lowercase() }}, so that's left open."
    }

    fun swap(p: PlannedMeal) {
        val w = week ?: return; val g = goal ?: return
        seen += p.idea.name
        val next = WeekPlanner.swap(w, p, g, diet, avoided, seen) ?: run { seen.clear(); seen += p.idea.name; WeekPlanner.swap(w, p, g, diet, avoided, seen) }
        if (next == null) m.message = "Nothing else fits there." else keep(next)
    }

    fun remove(p: PlannedMeal) { week?.let { w -> keep(w.copy(meals = w.meals - p)) } }

    /** Puts a recipe in the plan, in place of what was planned for that meal. */
    fun add(i: PlanIdea, day: LocalDate, meal: Int) {
        val d = day.toEpochDay()
        val old = week?.takeIf { d in it.start until it.start + it.days } ?: WeekPlan(minOf(d, LocalDate.now().toEpochDay()), 7, people = setup.people, extras = week?.extras.orEmpty())
        val r = Cookbook.all.firstOrNull { it.name == i.name }
        // Its own batch, so that swapping it leaves the rest alone.
        val p = PlannedMeal(d, meal, i, WeekPlanner.portion(i, meal, m.plan?.target), (old.meals.maxOfOrNull { it.batch } ?: -1) + 1, r?.keeps ?: 0, r?.freezes == true)
        keep(old.copy(meals = (old.meals.filterNot { it.day == d && it.meal == meal && !it.logged } + p).sortedWith(compareBy({ it.day }, { it.meal }))))
        m.message = "Added to ${Cookbook.MEALS[meal].lowercase()} on ${day.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}"
    }

    /** What's planned for [day] and [meal] but not eaten yet. */
    fun planned(day: LocalDate, meal: Meal) = week?.on(day.toEpochDay()).orEmpty().filter { it.meal == meal.ordinal && !it.logged }

    fun log(p: PlannedMeal) = m.logPlanned(p) { id -> week?.let { w -> keep(w.copy(meals = w.meals.map { if (it == p) it.copy(entry = id) else it })) } }
    /** A diary entry was deleted, so the meal is open again. */
    fun forget(ids: Collection<Long>) { week?.let { w -> if (w.meals.any { it.entry in ids }) keep(w.copy(meals = w.meals.map { if (it.entry in ids) it.copy(entry = null) else it })) } }

    fun tick(key: String) { week?.let { w -> keep(w.copy(ticked = if (key in w.ticked) w.ticked - key else w.ticked + key)) } }
    fun addExtra(text: String) { val t = text.trim().take(80); if (t.isNotEmpty()) (week ?: WeekPlan(LocalDate.now().toEpochDay(), 7)).let { w -> keep(w.copy(extras = (w.extras + t).distinct())) } }
    fun removeExtra(text: String) { week?.let { w -> keep(w.copy(extras = w.extras - text, ticked = w.ticked - "extra/$text")) } }
    fun changePeople(n: Int) { change(setup.copy(people = n.coerceIn(1, 8))); week?.let { keep(it.copy(people = setup.people)) } }

    fun has(g: Grocery) = MealPlan.has(m.planHave, g.name.lowercase())

    /** The list as text, for a message or a shopping app. What's ticked or at home is left out. */
    fun shareText(): String {
        val w = week ?: return ""
        val left = w.groceries.filter { it.key !in w.ticked && !has(it) }.groupBy { it.aisle }
        return (left.map { (aisle, l) -> aisle + "\n" + l.joinToString("\n") { if (it.amount.isEmpty()) "- ${it.name}" else "- ${it.name}: ${it.amount}" } } + listOfNotNull(w.extras.filter { "extra/$it" !in w.ticked }.ifEmpty { null }?.let { "Also\n" + it.joinToString("\n") { x -> "- $x" } })).joinToString("\n\n")
    }

    // ---- Recipes ----

    var text by mutableStateOf("")
    var meal by mutableStateOf<Int?>(null)
    var cuisine by mutableStateOf<String?>(null)
    var quick by mutableStateOf(false)
    /** What the AI came up with for this search. */
    var fresh by mutableStateOf(emptyList<PlanIdea>()); internal set

    /** Recipes from the web for this search, all rated 4.8 or higher. */
    var web by mutableStateOf(emptyList<PlanIdea>()); internal set
    var webBusy by mutableStateOf(false); internal set
    var webNote by mutableStateOf<String?>(null); internal set

    fun found() = Cookbook.find(text, diet, avoided, meal, cuisine, quick)
}
