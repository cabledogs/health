package com.macrotrack.core

import kotlin.test.*

class ComboTest {
    @Test fun combos() {
        fun f(s: String) = assertNotNull(Combos.find(s), s)
        for (s in listOf("I had a big mac meal", "bigmac meal", "a Big Mac combo from McDonald's", "for lunch I had a big mac meal")) f(s).let { assertEquals("McDonald's", it.place, s); assertTrue(Combos.main(LocalFoods.restaurant("McDonald's"), it.main!!).first().name == "Big Mac", "$s: $it"); assertNull(it.drink); assertNull(it.sideSize); assertEquals("", it.rest, s) }
        for (s in listOf("mcdonalds breakfast number 2", "McDonald's breakfast #2", "I had a number two for breakfast at mcdonalds", "a number 2 breakfast meal from McDonalds")) f(s).let { assertEquals(Triple("McDonald's", 2, true), Triple(it.place, it.number, it.breakfast), s); assertEquals(1.0, it.quantity, s); assertEquals("mcdonalds|breakfast|2", it.key) }
        f("two big mac meals with large fries and a medium diet coke and an apple pie").let { assertEquals(ComboOrder("McDonald's", main = "big mac", side = "Fries", sideSize = Size.LARGE, drink = "Diet Coke", drinkSize = Size.MEDIUM, quantity = 2.0, rest = "an apple pie"), it) }
        f("large bigmac meal").let { assertEquals(listOf(Size.LARGE, Size.LARGE, null), listOf(it.sideSize, it.drinkSize, it.drink)); assertEquals("bigmac", it.main) }
        f("large number 1 from wendys with a coke").let { assertEquals("Wendy's" to 1, it.place to it.number); assertEquals(Size.LARGE to Size.LARGE, it.sideSize to it.drinkSize); assertEquals("Coke", it.drink) }
        f("number 3 at penn station").let { assertEquals("Penn Station" to 3, it.place to it.number) }
        f("mcdonalds bacon egg and cheese biscuit meal").let { assertEquals("bacon egg and cheese biscuit", it.main); assertTrue(it.breakfast) }
        f("two eggs and a big mac meal").let { assertEquals("big mac", it.main); assertEquals("2 eggs", it.rest); assertEquals(1.0, it.quantity) }
        for (s in listOf("a big mac", "I had a happy meal", "a big meal of steak and potatoes", "two eggs and toast", "oatmeal with milk", "frozen meal", "a meal replacement shake", "chicken and rice meal")) assertNull(Combos.find(s), s)
        val menu = LocalFoods.restaurant("McDonald's")
        val fries = Combos.sides(menu, false).first()
        assertEquals(320.0, fries.sizes[Size.MEDIUM]!!.perServing.kcal, 0.1); assertTrue(fries.sizes[Size.SMALL]!!.perServing.kcal in 200.0..260.0); assertTrue(fries.sizes[Size.LARGE]!!.perServing.kcal in 380.0..490.0)
        assertEquals(550.0, Combos.sides(LocalFoods.restaurant("Arby's"), false).first { it.name == "Fries" }.sizes[Size.LARGE]!!.perServing.kcal, 30.0)
        assertEquals("Hash browns", Combos.sides(menu, true).first().name)
        assertEquals(203.0, Combos.drink("Coke", Size.MEDIUM)!!.perServing.kcal, 1.0)
        assertTrue(Combos.drinks(true).all { Combos.drink(it, Size.SMALL) != null })
        Combos.thatFit(menu, Macros(900.0, 120.0, 45.0, 40.0)).let { r -> assertTrue(r.isNotEmpty() && r.all { it.fits && it.food.total.kcal <= 930 }); println(r.map { it.food.name }) }
    }
}
