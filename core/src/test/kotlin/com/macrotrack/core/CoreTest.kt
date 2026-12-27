package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.*

class CoreTest {
    private fun items(s: String) = MealParser.parse(s)
    private fun I(q: Double, u: String?, f: String) = SpokenItem(q, u, f)

    @Test fun meals() {
        assertEquals(listOf(I(2.0, null, "eggs"), I(1.0, "slice", "toast"), I(1.0, null, "butter")), items("I had two eggs and a slice of toast with butter"))
        assertEquals(listOf(I(2.5, "cup", "rice")), items("two and a half cups of rice"))
        assertEquals(listOf(I(0.5, "cup", "oatmeal"), I(1.0, null, "banana")), items("for breakfast I had half a cup of oatmeal and a banana"))
        assertEquals(listOf(I(8.0, "oz", "steak"), I(1.0, null, "large baked potato")), items("8 ounces of steak, a large baked potato"))
        assertEquals(listOf(I(1.0, "bowl", "mac and cheese")), items("a bowl of mac and cheese for dinner"))
        assertEquals(listOf(I(1.0, "glass", "milk")), items("a large glass of milk"))
        assertEquals(listOf(I(1.5, "cup", "yogurt")), items("1½ cups yogurt"))
        assertEquals(listOf(I(2.0, "tablespoon", "half and half")), items("2 tablespoons of half and half"))
        assertEquals(listOf(I(1.0, "can", "coke")), items("a can of coke please"))
        assertEquals(listOf(I(25.0, "g", "almonds")), items("twenty five grams of almonds"))
        assertEquals(emptyList(), items("um and with"))
    }

    @Test fun exercise() {
        fun p(s: String) = ExerciseParser.parse(s)
        assertEquals(ParsedExercise(Exercise.RUN, 30.0), p("I ran for thirty minutes"))
        assertEquals(ParsedExercise(Exercise.YOGA, 90.0), p("an hour and a half of yoga"))
        assertEquals(ParsedExercise(Exercise.WALK, 40.0), p("walked two miles"))
        assertEquals(ParsedExercise(Exercise.CYCLE, 75.0), p("biked 1 hour 15 minutes"))
        assertEquals(ParsedExercise(Exercise.SWIM, 30.0), p("half an hour swimming"))
        assertNull(p("ate a sandwich"))
        assertEquals(280.0, Exercise.HIIT.burned(30.0, 80.0), 0.01)
    }

    private val base = Profile(Sex.MALE, 40, 180.0, 90.0, 80.0, Activity.LIGHT, 0.5)

    @Test fun goals() {
        assertEquals(1830.0, GoalCalculator.restingKcal(base), 0.01)
        val p = GoalCalculator.plan(base)
        assertEquals(1830 * 1.375 - 550, p.target.kcal, 0.01)
        assertEquals(p.target.kcal, p.target.impliedKcal, 0.01)
        assertEquals(20, p.weeksToGoal)
        assertTrue(p.notes.isEmpty())
        assertTrue(GoalCalculator.plan(base.copy(goalWeightKg = 95.0)).target.kcal > p.maintenanceKcal)
        assertNull(GoalCalculator.plan(base.copy(goalWeightKg = 90.0)).weeksToGoal)
    }

    @Test fun goalSafety() {
        val teen = GoalCalculator.plan(base.copy(age = 15))
        assertEquals(teen.maintenanceKcal, teen.target.kcal, 0.01)
        assertEquals(1, teen.notes.size)
        val small = GoalCalculator.plan(Profile(Sex.FEMALE, 60, 155.0, 55.0, 50.0, Activity.SEDENTARY, 0.9))
        assertTrue(small.target.kcal >= minOf(1200.0, small.maintenanceKcal) - 0.01)
        assertTrue(small.notes.isNotEmpty())
        val thin = GoalCalculator.plan(Profile(Sex.FEMALE, 25, 165.0, 48.0, 42.0, Activity.LIGHT, 0.5))
        assertEquals(thin.maintenanceKcal, thin.target.kcal, 0.01)
        assertNotNull(GoalCalculator.validate(base.copy(age = 4)))
    }

    @Test fun labelInColumns() {
        fun row(y: Int, h: Int, vararg t: Pair<Int, String>) = t.map { OcrText(it.second, it.first, y, it.first + 100, y + h) }
        val pieces = row(0, 20, 0 to "Serving size", 300 to "2/3 cup (55g)") + row(40, 50, 0 to "Calories", 300 to "230") +
            row(100, 20, 0 to "Total Fat 8g", 300 to "10%") + row(125, 20, 20 to "Saturated Fat 1g", 300 to "5%") +
            row(150, 20, 0 to "Total Carbohydrate 37g", 300 to "13%") + row(175, 20, 0 to "Protein 3g")
        val r = LabelParser.parse(LabelParser.rows(pieces.shuffled(kotlin.random.Random(1))))
        assertEquals(Macros(230.0, 37.0, 8.0, 3.0), r.macros)
        assertEquals("2/3 cup (55g)", r.serving)
        assertTrue(r.missing.isEmpty()); assertNull(r.warning)
    }

    @Test fun labelMisreads() {
        // 8g -> 89, 0g -> Og, 3g -> 39
        assertEquals(Macros(230.0, 37.0, 8.0, 3.0), LabelParser.parse(listOf("Calories 230", "Total Fat 89 10%", "Trans Fat Og", "Total Carb. 379 13%", "Protein 39")).macros)
        assertEquals(0.0, LabelParser.parse(listOf("Calories 140", "Total Fat Og", "Total Carbohydrate 39g", "Protein Og")).macros.fat)
        assertEquals(230.0, LabelParser.parse(listOf("Amount per serving", "230", "Calories", "2,000 calories a day is used")).macros.kcal)
        assertEquals(listOf("carbs", "protein"), LabelParser.parse(listOf("Calories 90", "Total Fat 10g")).missing)
        assertNotNull(LabelParser.parse(listOf("Calories 500", "Total Fat 1g", "Total Carbohydrate 5g", "Protein 2g")).warning)
        val eu = LabelParser.parse(listOf("Nutrition per 100 g", "Energy 1046 kJ / 250 kcal", "Fat 9,5 g", "of which saturates 2 g", "Carbohydrate 31 g", "Protein 8,2 g"))
        assertEquals(Macros(250.0, 31.0, 9.5, 8.2), eu.macros); assertEquals("100 g", eu.serving)
    }

    private fun server(vararg bodies: String, code: Int = 200, block: (MockWebServer, String) -> Unit) = MockWebServer().use { s ->
        bodies.forEach { s.enqueue(MockResponse().setBody(it).setResponseCode(code)) }
        s.start(); block(s, s.url("/").toString().trimEnd('/'))
    }
    private fun nut(k: Int, c: Int, f: Int, p: Int) = """[{"nutrientId":1008,"value":$k},{"nutrientId":1005,"value":$c},{"nutrientId":1004,"value":$f},{"nutrientId":1003,"value":$p}]"""

    @Test fun barcode() {
        server("""{"product":{"product_name":"Bar","brands":"Acme,X","serving_size":"40 g","serving_quantity":"40","nutriments":{"energy-kcal_100g":400,"carbohydrates_100g":50,"fat_100g":"10","proteins_100g":20}}}""") { _, u ->
            val f = FoodDatabase(OkHttpClient(), u, u).barcode("0123456789012")!!
            assertEquals("Acme Bar", f.name); assertEquals(160.0, f.perServing.kcal, 0.01); assertEquals("40 g", f.serving)
        }
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
            s.enqueue(MockResponse().setBody("""{"foods":[{"gtinUpc":"999","description":"NO"},{"gtinUpc":"00123456789012","description":"CHIPS","brandName":"ACME","servingSize":28,"servingSizeUnit":"GRM","householdServingFullText":"15 CHIPS","foodNutrients":${nut(500, 50, 30, 5)}}]}"""))
            s.start(); val u = s.url("/").toString().trimEnd('/')
            val f = FoodDatabase(OkHttpClient(), u, u).barcode("0123456789012")!!
            assertEquals("Acme Chips", f.name); assertEquals("15 chips (28 g)", f.serving); assertEquals(140.0, f.perServing.kcal, 0.01)
        }
    }

    @Test fun spokenLookup() {
        // What is said, and the calories a sensible answer falls between.
        val cases = listOf(
            "two eggs" to 130..200, "a slice of toast" to 60..110, "two slices of bacon" to 60..110, "a banana" to 90..130, "an apple" to 80..130,
            "a cup of white rice" to 180..260, "a bowl of oatmeal" to 120..250, "a tablespoon of peanut butter" to 85..105, "2 tablespoons of butter" to 180..220,
            "8 ounces of steak" to 400..700, "a grilled chicken breast" to 150..350, "a glass of milk" to 100..160, "a cup of coffee" to 0..10, "a can of coke" to 130..170,
            "a diet coke" to 0..15, "a slice of pepperoni pizza" to 220..420, "a cheeseburger" to 250..600, "fries" to 150..500, "caesar salad" to 30..450,
            "a peanut butter and jelly sandwich" to 280..500, "a bowl of mac and cheese" to 250..550, "a hot dog" to 200..450, "greek yogurt" to 80..200, "a handful of almonds" to 150..200,
            "scrambled eggs" to 120..250, "a baked potato" to 180..350, "a cup of broccoli" to 40..110, "4 oz salmon" to 180..330, "a bagel" to 220..380, "a glass of orange juice" to 100..140,
            "a glass of red wine" to 100..220, "a beer" to 120..180, "ice cream" to 120..320, "an avocado" to 200..380, "spaghetti and meatballs" to 250..700, "a chicken burrito" to 300..800,
            "2 tacos" to 250..600, "a turkey sandwich" to 200..500, "a slice of cheddar cheese" to 75..125, "a chocolate chip cookie" to 40..250, "a donut" to 180..400, "half a cup of black beans" to 90..190,
            "a sweet potato" to 100..260, "a cup of strawberries" to 40..70, "a pancake" to 70..250, "a tablespoon of olive oil" to 110..130, "popcorn" to 60..300, "a cup of chicken noodle soup" to 50..150,
        )
        val wrong = cases.mapNotNull { (said, range) ->
            val f = MealParser.parse(said).singleOrNull()?.let(LocalFoods::lookup)
            val line = "$said -> ${f?.name} | ${f?.quantity} x ${f?.serving} | ${f?.total?.kcal?.toInt()} kcal"
            println(line)
            line.takeIf { f == null || f.total.kcal.toInt() !in range }
        }
        assertEquals(emptyList(), wrong)
        assertNull(LocalFoods.lookup(I(1.0, null, "zxqv")))
    }

    @Test fun restaurants() {
        val mc = LocalFoods.restaurant("mcdonalds")
        assertTrue(mc.size > 30)
        assertEquals(560.0, mc.first { it.name.endsWith("Big Mac") }.perServing.kcal, 15.0)
        for (n in listOf("Subway", "Taco Bell", "Wendy's", "KFC", "Burger King", "Chick-fil-A", "Denny's", "Olive Garden", "Applebees", "Popeyes", "Pizza Hut", "Dominos")) {
            val r = LocalFoods.restaurant(n); println("$n ${r.size}: ${r.take(3).map { "${it.name} / ${it.serving} / ${it.perServing.kcal.toInt()}" }}")
            assertTrue(r.isNotEmpty(), n)
        }
        assertTrue(LocalFoods.restaurant("Joe's Corner Cafe").isEmpty())
    }

    @Test fun ranking() {
        fun f(n: String, k: Double, c: Double, fat: Double, p: Double) = Food(n, "1", Macros(k, c, fat, p), source = "t")
        val r = MenuRanker.rank(listOf(f("Big burger", 1100.0, 80.0, 60.0, 45.0), f("Grilled chicken", 450.0, 30.0, 12.0, 45.0), f("Fries", 350.0, 45.0, 17.0, 4.0), f("Diet soda", 0.0, 0.0, 0.0, 0.0)),
            Macros(700.0, 70.0, 25.0, 50.0))
        assertEquals(listOf("Grilled chicken", "Fries", "Big burger"), r.map { it.food.name })
        assertEquals(listOf("calories", "carbs", "fat"), r.last().over)
    }

    private fun gemini(text: String, reason: String = "STOP") = buildJsonObject {
        putJsonArray("candidates") { addJsonObject {
            put("finishReason", reason)
            putJsonObject("content") { putJsonArray("parts") { addJsonObject { put("text", "{thinking}"); put("thought", true) }; addJsonObject { put("text", text) } } }
        } }
    }.toString()

    @Test fun geminiAnswers() {
        val foods = """{"foods":[{"name":"Bowl","serving":"1 bowl","note":"Published nutrition","quantity":1,"kcal":500,"carbs_g":40,"fat_g":15,"protein_g":45}]}"""
        server(gemini(foods)) { s, u ->
            assertEquals(500.0, GeminiClient(OkHttpClient(), "k", base = u).readLabel("QUJD")!!.perServing.kcal)
            val r = s.takeRequest(); val b = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
            assertEquals("/v1beta/models/gemini-3.8-flash:generateContent", r.path); assertEquals("k", r.getHeader("x-goog-api-key"))
            assertTrue("inlineData" in b["contents"].toString()); assertNull(b["tools"])
        }
        // A model that refuses schema plus search gets a second request without the schema, and its fenced JSON is understood.
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"unsupported"}}"""))
            s.enqueue(MockResponse().setBody(gemini("Here you go:\n```json\n$foods\n```")))
            s.start()
            assertEquals("Bowl", GeminiClient(OkHttpClient(), "k", base = s.url("/").toString().trimEnd('/')).restaurant("Chipotle", Macros(600.0, 50.0, 20.0, 50.0)).single().name)
            assertTrue("responseFormat" in s.takeRequest().body.readUtf8())
            val second = s.takeRequest().body.readUtf8()
            assertTrue("googleSearch" in second && "responseFormat" !in second)
        }
    }

    @Test fun geminiProblems() {
        fun error(body: String, code: Int = 200) = MockWebServer().use { s ->
            repeat(2) { s.enqueue(MockResponse().setResponseCode(code).setBody(body)) }; s.start()
            assertFailsWith<LookupException> { GeminiClient(OkHttpClient(), "k", base = s.url("/").toString().trimEnd('/')).describeMeal("x") }.message!!
        }
        assertTrue("reword" in error("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertTrue("reword" in error(gemini("", "SAFETY")))
        assertTrue("finish" in error(gemini("{\"foods\":[", "MAX_TOKENS")))
        assertTrue("read" in error(gemini("sorry")))
        assertTrue("API key" in error("""{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""", 400))
        assertTrue("limit" in error("{}", 429)); assertTrue("GEMINI_MODEL" in error("{}", 404)); assertTrue("trouble" in error("{}", 503))
    }
}
