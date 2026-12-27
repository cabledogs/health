package com.macrotrack.core

import kotlinx.serialization.json.*
import kotlin.test.*

class PlanTest {
    private fun idea(name: String, vararg items: String) = """{"name":"$name","ingredients":[${items.joinToString(",") { val (a, u, f) = it.split(" ", limit = 3); """{"amount":$a,"unit":"$u","food":"$f"}""" }}],"steps":["1. Cook it.","Serve."]}"""
    private fun read(r: PlanRequest, vararg ideas: String) = MealPlan.read(Json.parseToJsonElement("""{"ideas":[${ideas.joinToString(",")}]}""").jsonObject, r)

    @Test fun ideas() {
        val r = PlanRequest("chicken", "Mexican", "rice, green beans, mozzarella cheese and salsa", "Dinner", Macros(600.0, 60.0, 20.0, 45.0))
        val bowl = idea("Chicken bowl", "5 oz chicken breast", "0.75 cup white rice", "0.5 cup black beans", "0.25 cup salsa", "0.25 cup cheddar cheese", "1 teaspoon olive oil", "1 teaspoon cumin", "0.5 teaspoon black pepper")
        val got = read(r, idea("Chicken feast", "12 oz chicken breast", "3 cup white rice"), bowl, idea("Beef tacos", "5 oz ground beef"), idea("Mystery", "5 oz chicken breast", "1 cup florbian", "1 cup zorb"), idea("Chicken bowl", "5 oz chicken breast"))
        // Other proteins, dishes without numbers and repeats are dropped, and what fits best is first.
        assertEquals(listOf("Chicken bowl", "Chicken feast"), got.map { it.name })
        val b = got[0]
        assertEquals(6, b.foods.size); assertEquals(listOf("black beans", "cheddar cheese"), b.buy); assertTrue(b.uncounted.isEmpty()); assertEquals("Cook it.", b.steps[0])
        assertTrue(b.total.kcal in 520.0..700.0, "${b.total}"); assertTrue(b.total.protein in 45.0..70.0)
        assertTrue("165" in MealPlan.safeTemperature(b)!!)
        assertEquals(listOf("Chicken feast"), read(r.copy(seen = listOf("chicken bowl")), idea("Chicken feast", "12 oz chicken breast"), bowl).map { it.name })
        assertTrue("600 calories" in MealPlan.prompt(r) && "Mexican" in MealPlan.prompt(r)); assertFalse("calories," in MealPlan.prompt(PlanRequest("beef")))
    }

    @Test fun diets() {
        val me = Profile(Sex.MALE, 40, 178.0, 90.0, 80.0)
        val plans = Diet.entries.associateWith { GoalCalculator.plan(me.copy(diet = it)).target }
        // Only the split changes, never the calories.
        for ((d, t) in plans) { assertEquals(plans[Diet.BALANCED]!!.kcal, t.kcal, 0.01); assertEquals(t.kcal, t.impliedKcal, 1.0, "$d"); assertTrue(t.fat * 9 / t.kcal >= 0.19 && t.carbs > 0, "$d $t") }
        assertTrue(plans[Diet.KETO]!!.carbs <= 50 && plans[Diet.LOW_CARB]!!.carbs in 80.0..130.0); assertTrue(plans[Diet.LOW_FAT]!!.fat < plans[Diet.BALANCED]!!.fat); assertTrue(plans[Diet.HIGH_PROTEIN]!!.protein > plans[Diet.BALANCED]!!.protein)
        assertTrue(GoalCalculator.plan(me.copy(diet = Diet.KETO)).notes.any { "doctor" in it }); assertTrue(GoalCalculator.plan(me.copy(age = 16, diet = Diet.KETO)).target.carbs > 100)
        // Profiles saved before diets existed still load.
        assertEquals(Diet.BALANCED, Json.decodeFromString(Profile.serializer(), """{"age":40,"heightCm":178.0,"weightKg":90.0,"goalWeightKg":80.0}""").diet)
        val rice = idea("Chicken and rice", "5 oz chicken breast", "1 cup white rice"); val greens = idea("Chicken and greens", "5 oz chicken breast", "1 cup cauliflower rice", "1 tablespoon butter")
        val keto = PlanRequest("chicken", diet = Diet.KETO)
        assertEquals(listOf("Chicken and greens"), read(keto, rice, greens).map { it.name }); assertTrue("ketogenic" in MealPlan.prompt(keto)); assertEquals(2, read(keto.copy(diet = Diet.LOW_FAT), rice, greens).size)
        assertTrue(Diet.VEGETARIAN.forbids(listOf("black beans", "bacon"))); assertFalse(Diet.VEGETARIAN.forbids(listOf("eggs", "cheddar cheese"))); assertTrue(Diet.VEGAN.forbids(listOf("butter"))); assertFalse(Diet.VEGAN.forbids(listOf("peanut butter", "almond milk", "eggplant")))
    }

    @Test fun ingredientNumbers() {
        // Calories for ordinary amounts, so a name never quietly turns into some other dish.
        val want = mapOf("5 oz ground beef" to 370, "5 oz pork loin" to 257, "4 oz pulled pork" to 282, "5 oz tofu" to 86, "5 oz shrimp" to 128, "1 cup macaroni" to 220, "0.5 cup bell pepper" to 20, "1 each bell pepper" to 32, "0.5 cup diced tomatoes" to 52, "1 tablespoon bbq sauce" to 29,
            "0.5 cup chicken broth" to 7, "1 cup collard greens" to 55, "1 each hamburger bun" to 120, "0.25 cup flour" to 114, "2 tablespoon parmesan cheese" to 51, "1 cup zucchini" to 38, "0.75 cup white rice" to 158, "1 cup broccoli" to 60, "1 each potato" to 158, "0.5 cup corn" to 70, "2 each corn tortillas" to 122, "2 each eggs" to 176)
        for ((what, kcal) in want) {
            val f = read(PlanRequest("chicken"), idea("x", "5 oz chicken breast", what.replace(" flour", " all-purpose flour"))).single().foods.last()
            assertTrue(f.total.kcal in kcal * 0.75 - 5..kcal * 1.25 + 5, "$what: ${f.name}, ${f.quantity} x ${f.serving}, ${f.total.kcal}")
        }
    }
}
