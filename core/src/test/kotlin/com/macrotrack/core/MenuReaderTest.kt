package com.macrotrack.core

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlinx.serialization.json.*
import kotlin.test.*

class MenuReaderTest {
    private val home = MockWebServer().apply { start() }
    private val reader = MenuReader(LocalAi(OkHttpClient(), home.url("/").toString()))
    @AfterTest fun close() = home.shutdown()
    private fun read(menu: String, answer: String): MenuReader.Result {
        home.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", """{"dishes":[$answer]}""") } } } }.toString()))
        return reader.read(menu)
    }
    private fun dish(name: String, vararg foods: String, kcal: Int = 0) = """{"name":"$name","kcal":$kcal,"foods":[${foods.joinToString { "\"$it\"" }}]}"""

    @Test fun plates() {
        // What a small AI really answered: a cup of bun, a wrap without its tortilla, and slices of everything.
        fun kcal(name: String, vararg foods: String) = read("$name 12", dish(name, *foods)).foods.single().perServing
        assertTrue(kcal("Pulled Pork", "8 oz hickory smoked pulled pork", "1.5 cup toasted bun", "0.5 cup bbq sauce").kcal in 600.0..900.0)
        assertTrue(kcal("Chicken Caesar Wrap", "1 cup hand pulled chicken", "1 cup romaine", "1 slice parmesan").kcal in 480.0..900.0)
        kcal("CAESAR SALAD", "1.5 cup romaine hearts", "1 tablespoon house made caesar dressing", "1 tablespoon croutons").let { assertTrue(it.protein < 12 && it.kcal > 120, "$it") }
        assertTrue(kcal("Grilled Salmon", "7 oz grilled salmon").kcal > 480); assertTrue(kcal("Jumbo Lump Crab Cake", "1 oz lump crab meat").kcal > 140)
        assertEquals("Chicken Caesar Wrap", read("CHICKEN CAESAR WRAP 12", dish("CHICKEN CAESAR WRAP", "5 oz grilled chicken")).foods.single().name)
    }

    @Test fun onlyWhatThePageSays() {
        val r = read("Burger 720 cal $12\nClub sandwich $11\nPie served with cream", listOf(dish("Burger", "6 oz ground beef", "1 each bun", kcal = 720), dish("Club sandwich", "5 oz turkey", "2 slice bread", kcal = 900), dish("Lobster", "6 oz lobster"), dish("Pie served with cream", "1 each apple pie"), dish("Chardonnay", "1 cup wine")).joinToString())
        assertEquals(listOf("Burger", "Club sandwich"), r.foods.map { it.name })
        assertEquals(720.0, r.foods[0].perServing.kcal); assertEquals("Calories published", r.foods[0].note); assertEquals("Home estimate", r.foods[1].note)
        // A printed table is copied, and a number that isn't in the row isn't believed.
        val table = "Item Calories Total Fat Carbs Protein\n" + listOf("Cheese Coney  350 20 28 14", "Three Way  690 36 58 34", "Chili Bowl  260 15 9 23").joinToString("\n") { "$it 5 6" }
        fun row(n: String, k: Int, f: Int, c: Int, p: Int) = """{"name":"$n","kcal":$k,"fat_g":$f,"carbs_g":$c,"protein_g":$p}"""
        read(table, row("Cheese Coney", 350, 20, 28, 14) + "," + row("Three Way", 700, 36, 58, 34) + "," + row("Chili Bowl", 260, 15, 9, 23)).foods.let { f -> assertEquals(listOf("Cheese Coney", "Chili Bowl"), f.map { it.name }); assertEquals("Published", f[0].note); assertEquals(14.0, f[0].perServing.protein) }
    }

    @Test fun pieces() {
        val menu = (1..60).joinToString("\n") { "Dish ${"abcdefgh"[it % 8]}${"abcdefgh"[it / 8]}\n$$it\nGrilled and served with a side of your liking, number ${"abcdefgh"[it % 8]}${"abcdefgh"[it / 8]}" }
        val all = MenuReader.parts(menu); assertTrue(all.size > 2 && all.all { it.length < 1700 }); assertEquals(all, MenuReader.parts("$menu\n$menu"))
        // A price change is nothing new, and a new dish is read with its surroundings only.
        assertEquals(emptyList(), MenuReader.parts(menu.replace("$12\n", "$99\n"), menu))
        MenuReader.parts("$menu\nCrab roll\n$20", menu).single().let { assertTrue("Crab roll" in it && it.length < 300) }
        val html = """<script type="application/ld+json">{"@type":"Menu","hasMenuSection":[{"@type":"MenuSection","name":"Mains","hasMenuItem":[${(1..8).joinToString { """{"@type":"MenuItem","name":"Dish $it","description":"Rice &amp; beans"}""" }}]},{"@type":"MenuSection","name":"Wines","hasMenuItem":[{"@type":"MenuItem","name":"Red"}]}]}</script>"""
        MenuReader.structured(html).let { assertEquals(8, it.size); assertEquals("Dish 1: Rice & beans [Mains]", it[0]) }
    }
}
