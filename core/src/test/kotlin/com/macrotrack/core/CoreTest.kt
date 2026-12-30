package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.*

class CoreTest {
    private fun items(s: String) = MealParser.parse(s)
    private fun I(q: Double, u: String?, f: String) = SpokenItem(q, u, f)

    @Test fun localMenus() {
        for (n in listOf("Giulietta's", "giuliettas", "Giulietta's Italian Steakhouse")) assertEquals(80, LocalFoods.restaurant(n).size, n)
        LocalFoods.restaurant("Giulietta's").let { r ->
            assertTrue(LocalFoods.forgiving(r, "marsala").isNotEmpty()); assertTrue(LocalFoods.forgiving(r, "negroni").isNotEmpty()); assertEquals(4, Swaps.at("Giulietta's Italian Steakhouse").size)
            // Drinks and butter aren't meals.
            MenuRanker.rank(r, Macros(300.0, 30.0, 25.0, 40.0)).map { it.food.name }.let { n -> assertEquals(12, n.size); assertTrue(n.none { "glass" in it || "Butter" in it || it in listOf("Peroni", "Juliet", "Amalfi", "Rhinegeist Truth") }, "$n") }
        }
        val menu = LocalFoods.restaurant("valle escondido harrison"); assertTrue(menu.size > 240); assertTrue(menu.all { it.perServing.kcal in 5.0..2000.0 && "Estimated" in it.note!! && it.serving.startsWith("1 order: ") })
        assertTrue(LocalFoods.forgiving(menu, "chimichanga").size >= 8); assertEquals(4, menu.count { it.name.startsWith("Warm") && it.name.endsWith("Fajita Salad") }); assertTrue(LocalFoods.forgiving(menu, "burito mojado").isNotEmpty()); assertFalse(Combos.has(menu))
        // Dishes that come with fries offer this menu's lighter sides.
        assertTrue(Swaps.sides(menu.first { it.name == "Cheeseburger with French Fries" }, menu, true).isNotEmpty())
    }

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
        assertEquals(ParsedExercise(Exercise.INCLINE_WALK, 45.0, 3.5, 10.0), p("walked 45 minutes at 3.5 mph on a 10% incline"))
        assertEquals(ParsedExercise(Exercise.INCLINE_WALK, 30.0, 3.0, 12.0), p("I did the 12-3-30")); assertEquals(ParsedExercise(Exercise.INCLINE_WALK, 20.0), p("walked uphill for twenty minutes"))
        assertEquals(ParsedExercise(Exercise.INCLINE_RUN, 20.0, null, 4.0), p("ran on an incline of 4 for 20 minutes")); assertEquals(ParsedExercise(Exercise.INCLINE_WALK, 40.0), p("walked 2 miles uphill"))
        // 3 mph at 12% is about 8.5 METs, over twice a flat walk.
        assertEquals(290.0, Exercise.INCLINE_WALK.burned(30.0, 80.0, 3.0, 12.0), 5.0); assertTrue(Exercise.INCLINE_RUN.burned(30.0, 80.0, 6.0, 5.0) > Exercise.RUN.burned(30.0, 80.0))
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

    /** Things real packages did to the reader. */
    @Test fun realLabels() {
        fun read(vararg rows: String) = LabelParser.parse(rows.toList())
        read("Serving size", "1 tortilla (43g)", "Amount per serving", "Calories 70 MISS", "Total Fat 3.5g", "8% CARB BAL", "Total Carbohydrate 19g a great tasting soft tortill", "TOTAL CARBS FIBER", "Dietary Fiber 17g you can feel",
            "Total Sugars Og 2g NET CARBS PER TO", "Protein 6g HIGH FIBER").let { assertEquals(Macros(70.0, 19.0, 3.5, 6.0), it.macros); assertTrue(it.sure); assertEquals("1 tortilla (43g)", it.serving) }
        read("Amount per serving 130", "Calories", "% Daily Value*", "8%", "Total Fat 6g", "Total Carbohydrate 16g", "Dietary Fiber 2g", "Protein 29").let { assertEquals(Macros(130.0, 16.0, 6.0, 2.0), it.macros); assertTrue(it.sure) }
        assertEquals(Macros(160.0, 1.0, 9.0, 16.0), read("Calories 160 Calories from Fat 80", "Total Fat 90 14%", "Total Carbohydrate less than 1g 1%", "Protein 16g", "Total Fat Less than 65g 80g").macros)
        assertEquals(Macros(160.0, 4.0, 11.0, 12.0), read("Calories 160", "Total Fat 11g", "Total Carbohydrate 4g 1%", "Protein 12g 24%", "Fat 9 Carbohydrate 4 Protein 4").macros)
        assertEquals(Macros(150.0, 21.0, 2.0, 13.0), read("Calories 150", "Fat/Lipides 2g", "Carbohydrate/Glucides 21 g", "Protein/Protéines 13 g").macros)
        for (r in listOf(read("LOW CARB", "Protein bar 20g protein"), read("Calories 500", "Total Fat 1g", "Total Carbohydrate 5g", "Protein 2g"), read())) assertFalse(r.sure)
        // Two columns, for 3 links and for 1: the first is the one the serving size describes.
        read("Serving size 3 links (59g)", "3 Links 1 Link", "Calories 90 30", "% DV* % DV*", "Total Fat 5g 6% 1.5g 2%", "Saturated Fat 1.5g 8% 0.5g 3%", "Trans Fat 0g 0g", "Sodium 350mg 15% 120mg 5%", "Total Carb. 0g 0% 0g 0%", "Protein 10g 20% 3g 6%",
            "LESS FAT COMPARISON INFORMATION", "FULLY COOKED CHICKEN SAUSAGE 5g FAT; FULLY").let { assertEquals(Macros(90.0, 0.0, 5.0, 10.0), it.macros); assertTrue(it.sure); assertTrue("3 links (59g): 90 calories" in it.inWords()) }
        // The same label, held crooked or sideways.
        val rows = listOf("Nutrition Facts" to null, "Calories" to "230", "Total Fat" to "8g", "Total Carbohydrate" to "37g", "Protein" to "3g")
        for (degrees in listOf(0.0, 12.0, -20.0, 90.0, 180.0)) {
            val a = Math.toRadians(degrees)
            fun piece(t: String, x: Double, y: Double) = (t.length * 12.0).let { w -> SlantedText(t, listOf(x to y, x + w to y, x + w to y + 20, x to y + 20).map { (p, q) -> p * Math.cos(a) - q * Math.sin(a) to p * Math.sin(a) + q * Math.cos(a) }) }
            val r = LabelParser.read(rows.flatMapIndexed { i, (n, v) -> listOfNotNull(piece(n, 0.0, i * 26.0), v?.let { piece(it, 420.0, i * 26.0) }) }.shuffled(kotlin.random.Random(2)))
            assertEquals(Macros(230.0, 37.0, 8.0, 3.0), r.macros, "$degrees")
        }
        assertTrue(LabelParser.read(emptyList()).missing.size == 4)
    }

    @Test fun splash() {
        val foods = MealParser.parse("coffee with a splash of half and half").map { LocalFoods.sure(it)!! }
        assertEquals(listOf("Coffee", "Cream, half and half"), foods.map { it.name })
        assertEquals(20.0, foods[1].total.kcal, 1.0)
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

    @Test fun searchByName() {
        val n = """"nutriments":{"energy-kcal_serving":60,"energy-kcal_100g":143,"carbohydrates_serving":17,"fat_serving":2,"proteins_serving":5}"""
        server("""{"products":[{"brands":"OLE Mexican Foods","product_name":"Xtreme Wellness! Wraps","serving_size":"1 tortilla (42 g)",$n},{"brands":"Olé","product_name":"Ole Xtreme Nacho",$n},{"brands":"Ole","product_name":"No data","nutriments":{}},{"product_name":"",$n}]}""") { s, u ->
            val r = FoodDatabase(OkHttpClient(), u, u).search("Olé Xtreme")
            assertEquals(listOf("OLE Mexican Foods Xtreme Wellness! Wraps", "Ole Xtreme Nacho"), r.map { it.name })
            assertEquals(60.0, r[0].perServing.kcal); assertEquals("1 tortilla (42 g)", r[0].serving)
            assertEquals("Olé Xtreme", s.takeRequest().requestUrl!!.queryParameter("search_terms"))
        }
        val product = """{"products":[{"product_name":"Wrap",$n}]}"""
        val usda = """{"foods":[{"description":"WRAP, HIGH FIBER","brandName":"XTREME","servingSize":45,"servingSizeUnit":"g","foodNutrients":[{"nutrientId":1008,"value":133}]}]}"""
        var usdaAsked = 0
        fun answers(other: Pair<Int, String>, vararg off: Pair<Int, String>, slow: Long = 0) = MockWebServer().use { s ->
            val left = off.toMutableList(); usdaAsked = 0
            s.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = synchronized(left) { if ("fdc" in request.path!!) { usdaAsked++; other } else left.removeAt(0) }
                    .let { MockResponse().setResponseCode(it.first).setBody(it.second).apply { if ("fdc" !in request.path!!) setHeadersDelay(slow, java.util.concurrent.TimeUnit.MILLISECONDS) } }
            }
            s.start(); val u = s.url("/").toString().trimEnd('/')
            val d = FoodDatabase(OkHttpClient(), u, u, retryMillis = 0, patienceMillis = 400)
            runCatching { d.search("Olé wrap").also { if (it.isNotEmpty()) { val n = s.requestCount; assertEquals(it, d.search(" olé WRAP")); if (slow == 0L && off.size == 1) assertEquals(n, s.requestCount) } } }
        }
        // USDA isn't asked while Open Food Facts answers. A brief 503 is retried; when it lasts, is slow, or nothing matches, USDA fills in.
        assertEquals("Wrap", answers(200 to usda, 200 to product).getOrThrow().single().name); assertEquals(0, usdaAsked)
        assertEquals("Wrap", answers(429 to "", 503 to "", 200 to product).getOrThrow().single().name)
        assertEquals("USDA", answers(200 to usda, 503 to "", 503 to "", 503 to "").getOrThrow().single().source)
        assertEquals("USDA", answers(200 to usda, 200 to """{"products":[]}""").getOrThrow().single().source)
        assertEquals("USDA", answers(200 to usda, 200 to product, slow = 3000).getOrThrow().single().source)
        assertTrue("busy" in answers(429 to "", 503 to "", 503 to "", 503 to "").exceptionOrNull()!!.message!!)
        assertEquals(0, answers(429 to "", 200 to """{"products":[]}""").getOrThrow().size)
        fun sure(s: String) = MealParser.parse(s).map { LocalFoods.sure(it) }
        assertTrue(sure("two eggs and a slice of toast").let { it.size == 2 && it.all { f -> f != null } })
        assertTrue(null in sure("a chobani yogurt")); assertTrue(null in sure("skyline coney"))
        // Spelling and spacing are forgiven on menus, but numbers and other foods aren't.
        fun near(place: String, typed: String) = LocalFoods.forgiving(LocalFoods.restaurant(place), typed).map { it.name.lowercase() }
        for ((place, typed, want) in listOf(Triple("McDonald's", "bigmac", "big mac"), Triple("McDonald's", "big mack", "big mac"), Triple("McDonald's", "mc nuggets", "mcnuggets"), Triple("McDonald's", "macmuffin", "mcmuffin"),
            Triple("Burger King", "wopper", "whopper"), Triple("Wendy's", "baconater", "baconator"), Triple("Wendy's", "frostee", "frosty"), Triple("Skyline", "3way", "way"), Triple("Skyline", "chese coney", "cheese coney"), Triple("Taco Bell", "crunch wrap", "crunchwrap")))
            near(place, typed).let { assertTrue(it.isNotEmpty() && it.all { n -> want in n }, "$typed: $it") }
        for ((place, typed) in listOf("McDonald's" to "sushi", "McDonald's" to "lasagna", "Skyline" to "9 way", "Wendy's" to "taco")) assertEquals(emptyList(), near(place, typed), typed)
        assertEquals("big mac", LocalFoods.spelling(LocalFoods.restaurant("McDonald's"), "bigmac"))
        assertEquals(2, LocalFoods.matching(listOf("Cheese Coney", "Coneys, plain", "3-Way").map { Food(it, "1", Macros(), source = "t") }, "coney").size)
        assertTrue(LocalFoods.search("Olé Xtreme").isEmpty())
        assertTrue(LocalFoods.search("banana").first().name.startsWith("Banana"))
        assertTrue(LocalFoods.search("chicken soup").let { r -> r.isNotEmpty() && r.all { "chicken" in it.name.lowercase() } })
        assertTrue(LocalFoods.search("sautéed jalapeño").size + LocalFoods.search("jalapeño").size > 0)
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
            assertEquals(500.0, GeminiClient(OkHttpClient(), "k", base = u).readPhoto("QUJD").single().perServing.kcal)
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

    @Test fun mealsUseTheFastModel() {
        val ok = 200 to gemini("""{"foods":[{"name":"Egg","serving":"1","note":"","brand_search":"large egg","quantity":2,"kcal":90,"carbs_g":1,"fat_g":7,"protein_g":6}]}""")
        val meal = "I had two scrambled eggs a zero carb tortilla and three Jones Dairy Farms chicken sausages"
        // The phone leaves this one to Gemini.
        assertTrue(MealParser.parse(meal).map { LocalFoods.sure(it) }.any { it == null })
        fun ask(vararg a: Pair<Int, String>, work: (GeminiClient) -> List<Food>) = MockWebServer().use { s ->
            a.forEach { s.enqueue(MockResponse().setResponseCode(it.first).setBody(it.second)) }; s.start()
            val r = runCatching { work(GeminiClient(OkHttpClient(), "k", base = s.url("/").toString().trimEnd('/'))) }
            r to List(s.requestCount) { s.takeRequest().let { q -> q.path!!.substringAfterLast('/').substringBefore(':') to q.body.readUtf8() } }
        }
        ask(ok) { it.describeMeal(meal) }.let { (r, sent) ->
            assertEquals(180.0, r.getOrThrow().single().total.kcal); assertEquals("large egg", r.getOrThrow()[0].brandSearch); assertEquals("gemini-3.5-flash-lite", sent.single().first)
            assertTrue("MINIMAL" in sent[0].second && "googleSearch" !in sent[0].second && "Jones Dairy" in sent[0].second)
        }
        ask(ok) { it.describeMeal("2 eggs this burrito wrap and 3 sausage links", listOf("QUJD", "REVG")) }.let { (r, sent) ->
            assertTrue(r.isSuccess); assertTrue("QUJD" in sent[0].second && "REVG" in sent[0].second && "this wrap" in sent[0].second)
        }
        for (code in listOf(400, 404, 429, 503)) ask(code to "{}", ok) { it.describeMeal(meal) }.let { (r, sent) ->
            assertEquals(1, r.getOrThrow().size); assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), sent.map { it.first }); assertTrue("LOW" in sent[1].second)
        }
        // Photos start with the better model and use the other one when it's busy.
        ask(503 to "{}", ok) { it.readPhoto("QUJD") }.let { (r, sent) -> assertTrue(r.isSuccess); assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"), sent.map { it.first }) }
        ask(429 to "{}", 429 to "{}") { it.describeMeal(meal) }.let { (r, _) -> assertTrue("usage limit" in r.exceptionOrNull()!!.message!!) }
        ask(ok, 429 to "{}") { g -> g.check().let { c -> assertEquals(listOf(true, false), c.map { it.first }); assertTrue("working" in c[0].second && "usage limit" in c[1].second) }; emptyList() }.let { (r, _) -> r.getOrThrow() }
        ask(403 to "{}") { it.describeMeal(meal) }.let { (r, sent) -> assertTrue("API key" in r.exceptionOrNull()!!.message!!); assertEquals(1, sent.size) }
    }

    @Test fun brandOptions() {
        fun f(name: String, serving: String, kcal: Double, q: Double = 1.0) = Food(name, serving, Macros(kcal, 1.0, 1.0, 1.0), q, "Open Food Facts")
        val wrap = f("Zero carb tortilla", "1 tortilla", 50.0)
        val o = Brands.options(wrap, listOf(f("Mission Zero Net Carb Tortillas", "3 tortillas (54 g)", 129.0), f("OLE Mexican Foods Xtreme Wellness! High Fiber Zero Net Carbs Tortilla Wraps", "1 tortilla (42 g)", 60.0),
            f("Ole Mexican foods High fiber zero net carbs tortilla wraps", "1 tortilla (42 g)", 60.0), f("Mission B", "100 g", 200.0), f("Mission Zero", "1 tortilla (18 g)", 25.0), f("Mission Big", "1 tortilla (40 g)", 80.0), f("Unknown", "1 tortilla", 0.0)))
        assertEquals(listOf("Mission", "OLE", "Mission"), o.map { it.name.substringBefore(' ') }); assertEquals(listOf(43.0, 60.0, 25.0), o.map { it.total.kcal })
        val sausages = f("Chicken sausage", "1 link", 40.0, 3.0)
        assertEquals(1.0, Brands.quantity(sausages, f("Jones", "3 links (59 g)", 90.0)), 1e-9); assertEquals(0.75, Brands.quantity(sausages, f("Jones", "4 LINKS (56 g)", 110.0)), 1e-9)
        assertEquals(3.0, Brands.quantity(sausages, f("Jones", "56 g", 110.0)), 1e-9); assertEquals(1.5, Brands.quantity(f("Yogurt", "1 cup (240 g)", 100.0), f("Y", "160 g", 90.0)), 1e-9)
    }

    @Test fun recipePages() {
        val r = RecipeReader.parse("""<title>x</title><script type="application/ld+json">{"@graph":[{"@type":"WebPage"},{"@type":["Recipe"],"name":"Mum&#39;s Chili","recipeYield":["6","6 servings"],
            "recipeIngredient":["1 lb beef","2 cans beans"],"nutrition":{"@type":"NutritionInformation","calories":"1,024 kcal","carbohydrateContent":"80,5 g","fatContent":"40 g","proteinContent":"85 grams"}}]}</script>""")
        assertEquals("Mum's Chili", r.name); assertEquals(6.0, r.servings); assertEquals(Macros(1024.0, 80.5, 40.0, 85.0), r.perServing)
        assertEquals("1 serving (recipe makes 6)", r.published()!!.serving); assertNull(r.published()!!.note)
        val bare = RecipeReader.parse("<title>Soup</title><script>var x</script><li>1 onion</li><li>2 carrots</li>")
        assertNull(bare.published()); assertTrue("1 onion\n2 carrots" in bare.asText() && "var x" !in bare.asText())
        assertNull(RecipeReader.parse("""<script type="application/ld+json">{"@type":"Recipe","name":"A","nutrition":{"calories":"0","carbohydrateContent":"0","fatContent":"0","proteinContent":"0"}}</script>""").published())
        assertEquals("https://a.com/b?c=1", RecipeReader.findLink("Great chili (https://a.com/b?c=1)."))
        assertNull(RecipeReader.findLink("two eggs"))
    }

    @Test fun geminiRecipe() {
        server(gemini("""{"name":"Chili","servings":4,"servings_stated":false,"ingredients":[{"name":"beef","kcal":1000,"carbs_g":0,"fat_g":80,"protein_g":70},{"name":"beans","kcal":600,"carbs_g":100,"fat_g":4,"protein_g":40}]}""")) { s, u ->
            val f = GeminiClient(OkHttpClient(), "k", base = u).recipe("1 lb beef, 2 cans beans")!!
            assertEquals(Macros(400.0, 25.0, 21.0, 27.5), f.perServing); assertTrue("guess" in f.note!!)
            val b = s.takeRequest().body.readUtf8(); assertTrue("servings_stated" in b && "googleSearch" !in b)
        }
        server(gemini("""{"name":"","servings":0,"servings_stated":false,"ingredients":[]}""")) { _, u -> assertNull(GeminiClient(OkHttpClient(), "k", base = u).recipe("hello")) }
    }

    @Test fun savedMenus() {
        for (n in listOf("Chipotle", "mcdonald's", "McDonalds on Main St", "chick fil a", "Chick-fil-A", "The Cheesecake Factory", "cheesecake factory", "carls jr", "Rally's", "in n out", "Kentucky Fried Chicken", "TGI Fridays", "T.G.I. Friday's", "Chili's", "Cava", "jimmy johns", "popeyes", "Domino's", "pizza hut", "Buffalo Wild Wings"))
            assertTrue(LocalFoods.restaurant(n).size >= 4, "$n ${LocalFoods.restaurant(n).size}")
        for (n in listOf("Joe's Corner Cafe", "Cavalier Grill", "Pizza Palace", "Family Diner", "", "the", "Mod Bistro")) assertTrue(LocalFoods.restaurant(n).isEmpty(), "$n ${LocalFoods.restaurant(n).take(3)}")
        LocalFoods.restaurant("mcdonalds").let { r -> assertEquals(550.0, r.single { it.name == "Big Mac" }.perServing.kcal); assertTrue("Not checked" in r.first().note!!) }
        assertTrue(LocalFoods.restaurant("Golden Dragon Chinese").let { r -> r.size >= 4 && r.all { "typical" in it.note!! } })
        for (n in listOf("Skyline", "Gold Star", "Frisch's", "Big Boy", "Goldstar Chili")) assertTrue(LocalFoods.restaurant(n).size > 100, n)
        assertTrue("2018" in LocalFoods.restaurant("Frischs").first().note!! || "2017" in LocalFoods.restaurant("Frischs").first().note!!)
        for (n in listOf("El Napal", "Joe's Mexican", "Corner Cafe American")) assertTrue(LocalFoods.restaurant(n).let { r -> r.size >= 4 && r.all { "typical" in it.note!! } }, n)
        assertTrue(LocalFoods.restaurant("Chipotel").isEmpty()); assertTrue(LocalFoods.restaurant("Chipotl").size > 40); assertTrue(LocalFoods.restaurant("Skylane Chili").size > 100)
        val b = Macros(600.0, 50.0, 22.0, 45.0)
        for (n in listOf("Chipotle", "mcdonalds", "Cheesecake Factory", "Subway", "Golden Dragon Chinese", "Mario's Italian")) println("$n: " + MenuRanker.rank(LocalFoods.restaurant(n), b).take(4).map { "${it.food.name} ${it.food.total.kcal.toInt()} ${it.fits}" })
    }

    @Test fun geminiWithoutWebSearch() {
        for (refusals in listOf(listOf(429), listOf(400, 400), listOf(400, 429))) MockWebServer().use { s ->
            refusals.forEach { s.enqueue(MockResponse().setResponseCode(it).setBody("{}")) }
            s.start()
            val g = GeminiClient(OkHttpClient(), "k", base = s.url("/").toString().trimEnd('/'))
            assertTrue("billing" in assertFailsWith<LookupException> { g.product("soup") }.message!!)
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
