package com.macrotrack.core

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlin.test.*

class WebRecipesTest {
    private fun page(name: String, rating: String, count: Int, vararg food: String, kcal: Int = 500, macros: String = """"proteinContent":"40 g","carbohydrateContent":"25 g","fatContent":"26 g",""", time: String = "PT1H5M") =
        """<html><head><script type="application/ld+json">{"@graph":[{"@type":"Recipe","name":"$name","image":["https://x.example/a.jpg"],"recipeYield":["4","4 servings"],"totalTime":"$time","recipeIngredient":[${food.joinToString { "\"$it\"" }}],"nutrition":{$macros"calories":"$kcal kcal"},"aggregateRating":{"ratingValue":"$rating","ratingCount":"$count"}}]}</script></head><body></body></html>"""

    @Test fun rating() {
        val r = RecipeReader.parse(page("Pie", "4.93", 285, "flour"))
        assertEquals(4.93, r.rating!!, 1e-9); assertEquals(285, r.ratings); assertEquals("https://x.example/a.jpg", r.image); assertEquals(65, r.minutes); assertEquals(4.0, r.servings)
        assertEquals(4.5, RecipeReader.parse("""<script type="application/ld+json">{"@type":"Recipe","name":"a","image":{"url":"https://x/b.png"},"aggregateRating":{"ratingValue":9,"bestRating":10,"reviewCount":3}}</script>""").rating)
        assertNull(RecipeReader.parse("""<script type="application/ld+json">{"@type":"Recipe","name":"a"}</script>""").rating)
        // Carbs left out because there are none, and left out because nobody knows.
        val none = """"proteinContent":"56 g","fatContent":"10.5 g","""
        assertEquals(0.0, RecipeReader.parse(page("a", "5", 1, "chicken", kcal = 332, macros = none)).perServing!!.carbs); assertNull(RecipeReader.parse(page("a", "5", 1, "chicken", kcal = 500, macros = none)).perServing)
    }

    @Test fun bookPictures() {
        assertTrue(BookPicture.all.keys.all { n -> Cookbook.all.any { it.name == n } }); assertTrue(BookPicture.all.size >= 78)
        assertTrue(BookPicture.all.values.all { it.link.startsWith("https://") && it.image.startsWith("https://") && it.site in WebRecipes.SITES })
    }

    @Test fun search() {
        val pages = mapOf(
            "good" to page("Creamy Bacon Chicken", "4.93", 285, "1 lb chicken", "4 strips bacon", "1 cup heavy cream"), "few" to page("Bacon Chicken Bites", "5", 2, "1 lb chicken", "bacon"),
            "hidden" to page("Hidden Chicken", "5", 5000, "chicken", "bacon"), "low" to page("Bacon Chicken Pie", "4.79", 900, "chicken", "bacon"), "other" to page("Roast Chicken", "5", 900, "chicken"), "shrimp" to page("Chicken, Bacon and Shrimp", "4.9", 90, "chicken", "bacon", "1 lb shrimp"),
            "plain" to page("Bacon Chicken Mystery", "5", 90, "chicken", "bacon", macros = ""), "fast" to page("Quick Bacon Chicken", "4.8", 10, "chicken", "bacon", time = "PT20M"))
        val web = MockWebServer()
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!
                if (path.encodedPath.startsWith("/wp-json")) { assertEquals("bacon chicken", path.queryParameter("search")); return MockResponse().setBody("[" + (pages.keys + "gone").joinToString { """{"link":"${web.url("/$it")}"}""" } + "]") }
                return pages[path.encodedPath.drop(1)]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        val blocked = MockWebServer().apply { repeat(3) { enqueue(MockResponse().setResponseCode(403).setBody("<html>Just a moment")) } }
        // Recipe pages are only ever opened over https, which a test server here isn't.
        val http = OkHttpClient.Builder().addInterceptor { c -> c.proceed(c.request().let { it.newBuilder().url(it.url.newBuilder().scheme("http").build()).build() }) }.build()
        val s = WebRecipes(http, mapOf("Site" to web.url("/").toString().trimEnd('/'), "Shut" to blocked.url("/").toString().trimEnd('/')))
        val news = ArrayList<Int>()
        val r = s.search("bacon chicken", Diet.BALANCED, Avoided(setOf(Avoid.SHELLFISH))) { news += it.size }
        assertEquals(listOf("Creamy Bacon Chicken", "Quick Bacon Chicken", "Bacon Chicken Bites", "Hidden Chicken"), r.recipes.map { it.name }); assertEquals(listOf("Shut"), r.missing); assertEquals(listOf(1, 2, 3, 4), news)
        assertEquals(500.0, r.recipes[0].total.kcal); assertEquals("Site", r.recipes[0].page!!.site)
        assertEquals(listOf("Quick Bacon Chicken"), s.search("bacon chicken", Diet.BALANCED, Avoided(), quick = true).recipes.map { it.name })
        assertTrue(s.search("bacon chicken", Diet.VEGETARIAN, Avoided()).recipes.isEmpty())

        // Groceries take the recipe as it's written.
        fun plan(servings: Double) = WeekPlan(0, 1, people = 2, meals = listOf(PlannedMeal(0, 2, r.recipes[0], servings), PlannedMeal(0, 0, Cookbook.all[0].idea)))
        val list = plan(1.5).groceries; assertEquals(listOf("1 lb chicken", "4 strips bacon", "1 cup heavy cream"), list.filter { it.aisle == "Creamy Bacon Chicken, makes 4" }.map { it.name }); assertTrue(list.size > 3 && list[0].aisle in Groceries.AISLES)
        assertTrue(plan(3.0).groceries.last().aisle.endsWith("needed 2 times"))
        web.shutdown(); blocked.shutdown()
    }

    @Test fun pantry() {
        val h = Pantry.read("Rice, black beans and onions, no mushrooms"); assertEquals(listOf("rice", "black beans", "onions"), h.items); assertEquals(listOf("mushrooms"), h.no)
        fun p(vararg food: String) = WebPage("https://x", "Site", rating = 4.9, ratings = 100, ingredients = food.toList())
        assertEquals(listOf("onions"), Pantry.uses(p("1 yellow onion", "2 tbsp rice vinegar", "1/2 lb green beans"), h.items)); assertEquals(emptyList(), Pantry.uses(p("1 tbsp olive oil"), listOf("olive oil")))
        assertFalse(Pantry.main("Chicken", "Beef stew", listOf("2 lb beef", "1 cup chicken broth"))); assertTrue(Pantry.main("chicken thighs", "Dinner", listOf("8 boneless chicken thighs")))
        assertTrue(Pantry.main("Fish", "Salmon bowls", listOf("1 lb salmon"))); assertFalse(Pantry.main("Fish", "Pad Thai", listOf("2 tbsp fish sauce")))
        assertFalse(Pantry.main("Eggs", "Meatloaf", listOf("1 egg"))); assertTrue(Pantry.main("Eggs", "Spinach Frittata", listOf("8 eggs")))
        assertFalse(Pantry.main("Beans", "Roasted Green Beans", listOf("1 lb green beans"))); assertFalse(Pantry.main("Steak", "Pork Steak", listOf("4 pork steaks"))); assertTrue(Pantry.main("Steak", "Garlic Steak Bites", listOf("1 lb sirloin")))
        assertEquals(listOf("chicken mexican", "chicken rice", "chicken black beans", "chicken onions", "chicken"), Pantry.searches(PlanRequest("Chicken", "Mexican", "Rice, black beans and onions, no mushrooms", "Dinner")))

        val pages = mapOf("plain" to page("Roast Chicken", "5", 900, "1 chicken"), "rice" to page("Chicken and Rice", "4.8", 90, "1 lb chicken", "1 cup rice", "1 onion"), "shroom" to page("Mushroom Chicken", "5", 900, "chicken", "8 oz mushrooms", "rice"),
            "soup" to page("Beef Soup", "5", 900, "beef", "chicken stock", "rice"), "low" to page("Bad Chicken Rice", "4.1", 900, "chicken", "rice"), "seen" to page("Seen Chicken", "5", 900, "chicken", "rice"))
        val web = MockWebServer()
        web.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { val u = request.requestUrl!!
            return if (u.encodedPath.startsWith("/wp-json")) MockResponse().setBody("[" + pages.keys.joinToString { """{"link":"${web.url("/$it").newBuilder().scheme("https").build()}"}""" } + "]") else MockResponse().setBody(pages.getValue(u.encodedPath.drop(1))) } }
        val http = OkHttpClient.Builder().addInterceptor { c -> c.proceed(c.request().let { it.newBuilder().url(it.url.newBuilder().scheme("http").build()).build() }) }.build()
        val r = WebRecipes(http, mapOf("Site" to web.url("/").toString().trimEnd('/'))).fromPantry(PlanRequest("Chicken", "", "rice, onions, no mushrooms", "Dinner", Macros(500.0, 40.0, 20.0, 40.0), listOf("Seen Chicken")))
        assertEquals(listOf("Chicken and Rice", "Roast Chicken"), r.recipes.map { it.name }); assertTrue(r.missing.isEmpty()); web.shutdown()
    }
}
