package com.macrotrack.core

import kotlin.test.*

class SwapsTest {
    @Test fun everySwapIsBetter() {
        val all = Swaps.places.flatMap(Swaps::at) + Swaps.kinds.flatMap(Swaps::ofKind); assertEquals(all.size, all.map { it.place + it.name }.toSet().size); assertEquals(8, Swaps.kinds.size); assertTrue(Swaps.places.size >= 25, "${Swaps.places.size}")
        for (s in all) {
            println("${s.place}: ${s.name}: ${s.before.kcal.toInt()}/${s.before.protein.toInt()} -> ${s.after.kcal.toInt()}/${s.after.protein.toInt()}")
            assertTrue(s.after.kcal <= s.before.kcal * 0.9 && s.after.protein >= s.before.protein && s.say.isNotEmpty(), "${s.place} ${s.name}: ${s.before} -> ${s.after}")
            for (f in s.usual + s.better) f.perServing.let { assertTrue(kotlin.math.abs(it.impliedKcal - it.kcal) <= maxOf(35.0, it.kcal * 0.15), "${s.place} ${f.name}: ${it.impliedKcal} for ${it.kcal}") }
        }
    }

    @Test fun findsThePlace() {
        assertEquals("Taco Bell", Swaps.at("taco bell")[0].place); assertEquals("McDonald's", Swaps.at("mcdonalds")[0].place); assertEquals("Popeyes Louisiana Kitchen", Swaps.at("popeyes")[0].place)
        assertTrue(Swaps.at("The Square").isEmpty()); assertEquals("Big Mac Meal", Swaps.forMain("McDonald's", "Big Mac")?.name); assertNull(Swaps.forMain("McDonald's", "McChicken"))
    }

    @Test fun knowsTheKindOfFood() {
        for ((n, k) in listOf("El Nopal" to "Mexican", "valle escondido" to "Mexican", "Giulietta's Italian Steakhouse" to "Steakhouse", "Texas Roadhouse" to "Steakhouse", "LongHorn Steakhouse" to "Steakhouse", "Zozo's Tavern" to "American",
            "Bonefish Grill" to "Seafood", "Carrabba's Italian Grill" to "Italian", "City Barbeque" to "Barbecue", "Third and Main" to null, "Tousey House" to null, "The Square" to null, "Eli's" to null)) assertEquals(k, Swaps.kindOf(n), n)
        for (n in listOf("El Nopal", "Texas Roadhouse", "Third and Main", "Tousey House")) assertTrue(Swaps.at(n).isEmpty(), n)
        for (n in listOf("Applebee's", "chilis", "olive garden", "Outback", "IHOP", "Dennys", "TGI Fridays", "Cheesecake Factory", "Frisch's", "Red Lobster", "Cracker Barrel", "Buffalo Wild Wings")) assertTrue(Swaps.at(n).size >= 2, n)
    }

    @Test fun sides() {
        fun food(name: String, kcal: Double, serving: String = "1 order", p: Double = 5.0) = Food(name, serving, Macros(kcal, kcal / 10, kcal / 20, p), source = "Restaurant menu")
        // A plate the server read from a website lists what's on it.
        val steak = food("Hanger Steak", 1100.0, "1 order: 8 oz steak, 1.5 cup french fries, 1 tablespoon butter", 60.0)
        val found = Swaps.sides(steak, listOf(steak), true); println(found.map { "${it.side.name} ${it.side.total.kcal} -> ${it.other.name} ${it.other.total}" })
        assertTrue(found.size >= 3); assertTrue(found.all { it.other.total.protein < 6 && it.other.total.kcal in 20.0..120.0 }); assertTrue(found.all { it.side.name == "Fries" && it.saves > 100 && it.swapped.total.kcal < 1000 && it.swapped.total.protein > 45 })
        // The menu's own sides come before typical ones.
        val menu = listOf(steak, food("Steamed Broccoli", 60.0), food("Broccoli Cheddar Soup", 200.0), food("Truffle Fries", 500.0), food("French Fries", 440.0)); assertEquals(listOf("Steamed Broccoli"), Swaps.lighter(menu, true).map { it.name }); assertEquals("French Fries", Swaps.heavier(menu)?.name)
        assertEquals("French Fries", Swaps.sideOf(food("Cheeseburger with Fries", 900.0), menu)?.name); assertEquals("Mac and cheese", Swaps.sideOf(food("Ribs with Mac and Cheese", 900.0), emptyList())?.name)
        // Dishes made of these aren't sides, and a light side is left alone.
        for (n in listOf("Chili Cheese Fries", "Loaded Fries", "Salmon with Broccoli", "Mac and Cheese")) assertNull(Swaps.sideOf(food(n, 700.0), menu), n)
        for (p in listOf("Denny's", "Frisch's Big Boy", "TGI Friday's", "Outback Steakhouse", "Red Lobster", "Cracker Barrel", "Olive Garden", "Applebee's")) LocalFoods.menu(p).let { m -> println("$p: ${Swaps.heavier(m)?.name} -> ${Swaps.lighter(m, true).map { "${it.name} ${it.total.kcal.toInt()}/${it.total.protein.toInt()}" }}; ${m.count { Swaps.sides(it, m, true).isNotEmpty() }} of ${m.size}") }
    }
}
