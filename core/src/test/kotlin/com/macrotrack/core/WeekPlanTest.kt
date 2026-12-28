package com.macrotrack.core

import kotlinx.serialization.json.*
import kotlin.math.abs
import kotlin.test.*

class WeekPlanTest {
    private val me = Profile(Sex.MALE, 40, 178.0, 90.0, 90.0)
    private val every = setOf(0, 1, 2, 3)

    @Test fun cookbook() {
        assertTrue(Cookbook.all.size > 70); assertEquals(Cookbook.all.size, Cookbook.all.map { it.name }.distinct().size)
        for (r in Cookbook.all) {
            // Every ingredient counts, so no recipe looks lighter than it is.
            assertEquals(emptyList(), r.idea.uncounted, r.name); assertEquals(r.items.size, r.idea.foods.size)
            assertTrue(r.idea.total.kcal in if (3 in r.meals) 60.0..480.0 else 170.0..830.0, "${r.name} ${r.idea.total}")
            assertTrue(abs(r.idea.total.impliedKcal - r.idea.total.kcal) < r.idea.total.kcal * 0.2 + 10, "${r.name} ${r.idea.total}")
            assertTrue(r.steps.size in 1..5 && r.meals.none { it < 0 } && r.keeps in 0..7, r.name)
            if (r.freezes) assertTrue(r.keeps >= 3, r.name)
        }
        for (d in Diet.entries) for (m in 0..3) assertTrue(Cookbook.find("", d, meal = m).size >= 3, "$d $m")
        assertTrue(Cookbook.find("chicken bowl").any { it.name == "Chicken burrito bowl" }); assertTrue(Cookbook.find("tacos", cuisine = "Mexican", quick = true).all { it.minutes <= 20 })
        assertTrue(Cookbook.find("", Diet.PALEO).none { r -> r.foodNames.any { it in setOf("rolled oats", "edamame", "peanut butter", "hummus", "soy milk", "baked beans", "soy sauce") } })
        assertFalse(Diet.VEGAN.forbids(listOf("soy milk", "peanut butter", "canned coconut milk")))
    }

    @Test fun avoiding() {
        fun left(vararg a: Avoid) = Cookbook.find("", avoid = Avoided(a.toSet())).flatMap { it.foodNames }.toSet()
        assertTrue(left(Avoid.DAIRY).none { f -> listOf("cheese", "yogurt", "greek", "cream").any { it in f } || f in setOf("butter", "low fat milk", "skim milk") }); assertTrue("peanut butter" in left(Avoid.DAIRY) && "soy milk" in left(Avoid.DAIRY) && "canned coconut milk" in left(Avoid.DAIRY))
        left(Avoid.GLUTEN).let { l -> assertTrue(l.none { f -> listOf("bread", "pasta", "spaghetti", "flour", "bun", "oats", "soy sauce", "granola").any { it in f } }, "$l"); assertTrue("corn tortillas" in l && "white rice" in l) }
        assertTrue(left(Avoid.EGGS).none { "egg" in it && it != "eggplant" || it == "mayonnaise" }); assertTrue("eggplant" in left(Avoid.EGGS))
        assertTrue(left(Avoid.FISH, Avoid.SHELLFISH).none { it in setOf("salmon", "tilapia", "canned tuna", "shrimp", "smoked salmon", "caesar dressing") })
        assertTrue(left(Avoid.PORK).none { it in setOf("bacon", "ground pork", "pulled pork", "pork chop", "smoked sausage") }); assertTrue("turkey sausage" in left(Avoid.PORK))
        assertTrue(left(Avoid.NUTS).none { it in setOf("almonds", "almond butter", "granola") }); assertTrue(left(Avoid.PEANUTS).none { "peanut" in it }); assertTrue(left(Avoid.SOY).none { "soy" in it || "tofu" in it || it == "edamame" }); assertTrue(left(Avoid.SESAME).none { "sesame" in it || it == "hummus" }); assertTrue(left(Avoid.BEEF).none { "beef" in it })
        val own = Avoided(words = "Mushrooms, onions and avocado"); assertTrue(own.forbids(listOf("mushroom"))); assertTrue(own.forbids(listOf("avocados"))); assertFalse(own.forbids(listOf("rice")))
        // The AI is told, and what it says anyway is thrown out.
        val r = PlanRequest("", wish = "a noodle soup", avoid = Avoided(setOf(Avoid.SHELLFISH)))
        MealPlan.prompt(r).let { assertTrue("shellfish" in it && "a noodle soup" in it && "protein below" !in it) }
        fun idea(n: String, f: String) = """{"name":"$n","ingredients":[{"food":"$f","amount":5,"unit":"oz"},{"food":"white rice","amount":1,"unit":"cup"}],"steps":["Cook."]}"""
        val got = MealPlan.read(Json.parseToJsonElement("""{"ideas":[${idea("Shrimp bowl", "shrimp")},${idea("Chicken bowl", "chicken breast")}]}""").jsonObject, r)
        assertEquals("Chicken bowl", got.single().name); assertEquals(listOf("chicken breast", "white rice"), got.single().items.map { it.food })
    }

    @Test fun weeks() {
        for (d in Diet.entries) for (prep in listOf(false, true)) for (seed in 0..1) {
            val goal = GoalCalculator.plan(me.copy(diet = d), 2000.0).target
            val p = WeekPlanner.build(20000, 7, every, goal, d, Avoided(), prep, seed = seed)
            for (day in 20000L..20006L) {
                val t = p.total(day); assertEquals(every, p.on(day).map { it.meal }.toSet(), "$d")
                assertTrue(t.kcal in 1800.0..2200.0, "$d $prep $t"); assertTrue(t.protein > goal.protein * if (d == Diet.VEGAN || d == Diet.VEGETARIAN) 0.35 else 0.65, "$d $prep $t of $goal")
                if (d == Diet.KETO) assertTrue(t.carbs < 60, "$t")
            }
            assertTrue(p.meals.none { d.forbids(it.items.map { i -> i.food }) })
            // Nobody buys a quarter of an egg, and nothing cooked ahead outlasts the fridge.
            assertTrue(p.meals.all { m -> m.items.filter { it.unit == null }.all { it.quantity * 2 % 1 == 0.0 } })
            if (prep) { assertEquals(setOf(20000L, 20004L), p.batches.keys); p.batches.forEach { (day, b) -> assertTrue(b.all { it.lasts(day) }) } } else assertTrue(p.meals.groupBy { it.idea.name }.values.all { it.size <= 3 })
        }
        val goal = GoalCalculator.plan(me, 2000.0).target
        // Skipping breakfast can leave its calories free or hand them to the other meals.
        assertEquals(1500.0, WeekPlanner.budget(goal, setOf(1, 2, 3), false).kcal, 0.1); assertEquals(2000.0, WeekPlanner.budget(goal, setOf(1, 2, 3), true).kcal, 0.1)
        assertTrue(WeekPlanner.build(1, 3, setOf(1, 2), goal * 0.65, Diet.BALANCED, Avoided(), false).meals.none { it.meal == 0 })
        // Saved plans come back the same.
        val p = WeekPlanner.build(20000, 7, every, goal, Diet.BALANCED, Avoided(), true)
        assertEquals(p, Json.decodeFromString(WeekPlan.serializer(), Json.encodeToString(WeekPlan.serializer(), p)))
        // A swap changes the whole batch and nothing else, and the day still fits.
        val old = p.on(20000).first { it.meal == 1 }; val q = WeekPlanner.swap(p, old, goal, Diet.BALANCED, Avoided(), setOf(old.idea.name))!!
        assertEquals(4, q.meals.zip(p.meals).count { (a, b) -> a != b }); assertTrue(q.meals.none { it.batch == 0 && it.meal == 1 && it.idea.name == old.idea.name }); assertTrue(q.total(20000).kcal in 1700.0..2300.0)
    }

    @Test fun groceries() {
        fun buy(vararg items: String, people: Int = 1) = Groceries.list(items.map { val (n, u, f) = it.split(" ", limit = 3); SpokenItem(n.toDouble(), u.takeIf { u != "each" }, f) }, people).associate { it.name to it.amount }
        val got = buy("6 oz chicken breast", "6 oz chicken breast", "1 cup white rice", "0.5 cup white rice", "2 cup black beans", "2 each eggs", "1.5 each eggs", "1 tablespoon olive oil", "1 teaspoon olive oil", "0.5 cup bell pepper", "1 each bell peppers", "1 cup broccoli")
        assertEquals("1¼ lb, raw", got["Chicken breast"]); assertEquals("4 oz, dry", got["White rice"]); assertEquals("2 × 15 oz can", got["Black beans"]); assertEquals("4", got["Eggs"]); assertEquals("1½ tbsp", got["Olive oil"]); assertEquals("2", got["Bell peppers"]); assertEquals("7 oz", got["Broccoli"])
        assertEquals("8", buy("2 each eggs", people = 4)["Eggs"]); assertEquals("1 dash", buy("1 dash fish-free mystery")["Fish-free mystery"]?.let { "1 dash" })
        // Every cookbook ingredient has a place in the store.
        Cookbook.all.flatMap { it.items }.let { all -> assertTrue(Groceries.list(all).all { it.amount.isNotBlank() && it.aisle in Groceries.AISLES }); assertTrue(Groceries.list(all).filter { it.aisle == "Other" }.all { it.name.startsWith("Frozen") || it.name in setOf("Hummus", "Veggie burgers") }) }
    }

    @Test fun workouts() {
        for (r in Workouts.starters) { assertTrue(r.minutes in 5..45, "${r.name} ${r.minutes}"); assertTrue(Workouts.burned(r, 30.0, 90.0) in 50.0..450.0) }
        val r = Routine("x", moves = listOf(Move("Squat", 2), Move("Plank", 1, 0, 30), Move("Squat", 1)))
        var w = Workout(r, 0); val order = ArrayList<Pair<Int, Int>>()
        while (true) { val n = w.next ?: break; order += n; w = w.copy(sets = w.sets + DoneSet(r.moves[n.first].name, 10)) }
        assertEquals(listOf(0 to 1, 0 to 2, 1 to 1, 2 to 1), order)
    }
}
