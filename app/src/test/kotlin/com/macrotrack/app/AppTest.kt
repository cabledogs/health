package com.macrotrack.app

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.macrotrack.core.*
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Drives the real screens and database, and saves a picture of each to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h850dp-xhdpi")
class AppTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        File("build/screens").mkdirs()
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
            File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun waitFor(text: String) = rule.waitUntil(5000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun backups() {
        val app = RuntimeEnvironment.getApplication() as Application; val diary = Store(app); val prefs = Prefs(app); val day = LocalDate.of(2026, 12, 29)
        diary.saveFood(day, Food("Eggs \"over easy\" é", "2", Macros(140.5, 1.0, 10.0, 12.0), 1.5, "Me"), meal = Meal.BREAKFAST, at = 1_798_500_000_123); diary.saveFood(day, Food("Tea", "1 cup", Macros(2.0), source = "Me"))
        diary.saveExercise(day, "Walk", 30.0, 120.0, 5L, "watch-1"); diary.saveWeight(day, 90.0, "scale"); diary.saveFast(FastEntry(0, 1000, null, 16)); diary.saveFast(FastEntry(0, 500, 900, 14))
        prefs.profile = Profile(Sex.MALE, 40, 178.0, 90.0, 80.0, Activity.entries[1], 0.5, Diet.KETO); prefs.metric = true; prefs.burnGoal = 444; prefs.measured = 2345.0; prefs.advised = 9; prefs.notQuick = setOf("tea"); prefs.health = true; prefs.serverAddress = "server.example"; prefs.healthSkipped = setOf("w")
        fun seen() = listOf(diary.foods(day), diary.exercises(day, day), diary.weights(), diary.fasts(), prefs.profile, prefs.metric, prefs.burnGoal, prefs.measured, prefs.advised, prefs.notQuick, prefs.serverAddress, prefs.healthSkipped)
        val before = seen(); val data = Backup.write(diary, prefs)
        // Anything done since is replaced, and connections are asked for again.
        diary.saveFood(day, Food("Extra", "1", Macros(1.0), source = "Me")); diary.deleteWeight(day); prefs.profile = null; prefs.pantry = "rice"
        Backup.restore(Backup.read(data.inputStream()), diary, prefs)
        assertEquals(before, seen()); assertEquals("", prefs.pantry); assertEquals(false, prefs.health)
        // Other files, newer backups and damaged ones change nothing.
        for (bad in listOf("hello", "{}", """{"app":"Other","version":1,"made":"","tables":{},"settings":{}}""", data.decodeToString().replace("\"version\":4", "\"version\":99"))) assertTrue(runCatching { Backup.read(bad.byteInputStream()) }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { Backup.restore(Backup.read("""{"app":"MacroTrack","version":4,"made":"","tables":{"food":[{"id":1}]},"settings":{}}""".byteInputStream()), diary, prefs) }.isFailure); assertEquals(before, seen())

        val m = AppModel(app); rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }; rule.runOnIdle { m.tab = Tab.GOALS }
        rule.onNodeWithText("Save a backup").performScrollTo(); shot("59-backup")
        val out = java.io.ByteArrayOutputStream(); rule.runOnIdle { m.saveBackup { out } }; waitFor("Backup saved"); assertEquals(before.first(), run { Backup.restore(Backup.read(out.toByteArray().inputStream()), diary, prefs); diary.foods(day) })
        rule.runOnIdle { m.openBackup { "nope".byteInputStream() } }; rule.waitUntil(5000) { m.message?.contains("isn't a MacroTrack backup") == true || rule.onAllNodesWithText("That file isn't a MacroTrack backup.").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { m.openBackup { data.inputStream() } }; waitFor("2 foods in the diary"); shot("60-restore")
        var done = false; rule.runOnIdle { m.restoreBackup { done = true } }; rule.waitUntil(5000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); done }; assertNull(m.backupToRestore)
    }

    @Test fun mainFlow() {
        val m = AppModel(RuntimeEnvironment.getApplication() as Application)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        waitFor("Build my daily goal"); rule.onNodeWithText("Restore a backup").assertExists(); shot("0-first")
        rule.onNodeWithText("Build my daily goal").performClick()
        shot("1-setup")
        rule.onNodeWithText("Male").performClick()
        rule.onNodeWithText("Age").performTextInput("40")
        rule.onNodeWithText("Feet").performTextInput("5")
        rule.onNodeWithText("Inches").performTextInput("10")
        rule.onNodeWithText("Weight now").performTextInput("200")
        rule.onNodeWithText("Goal weight").performTextInput("180")
        rule.onNodeWithText("Build my goal").performScrollTo().performClick()
        waitFor("calories a day")
        waitFor("Started at 200 lb")
        shot("2-goals")

        val balanced = m.target!!
        rule.onNodeWithText("Change").performScrollTo().performClick(); rule.onNodeWithText("Vegan").assertExists(); rule.onNodeWithText("Keto").performScrollTo(); shot("2c-diets")
        rule.onNodeWithText("Keto").performClick(); rule.waitForIdle()
        assertTrue(m.target!!.carbs <= 50); assertEquals(balanced.kcal, m.target!!.kcal, 0.01); assertEquals(Diet.KETO, Prefs(RuntimeEnvironment.getApplication()).profile!!.diet); rule.onNodeWithText("Vegan").assertDoesNotExist()
        shot("2d-keto")
        rule.onNodeWithText("Update my goal").performScrollTo().performClick(); rule.waitForIdle(); assertEquals(Diet.KETO, m.profile!!.diet)
        rule.runOnIdle { m.changeDiet(Diet.BALANCED) }; rule.waitForIdle(); assertEquals(balanced, m.target)

        rule.onNodeWithText("Purple").performScrollTo().performClick()
        rule.onNodeWithText("Dark").performScrollTo().performClick()
        shot("2b-colors")
        Prefs(RuntimeEnvironment.getApplication()).let { assertEquals(Accent.PURPLE to Brightness.DARK, it.accent to it.brightness) }
        rule.runOnIdle { m.changeAccent(Accent.BLUE); m.changeBrightness(Brightness.PHONE) }

        rule.runOnIdle { m.tab = Tab.TODAY; m.addByHand() }
        rule.onNodeWithText("Food").performTextInput("Oatmeal")
        rule.onNodeWithText("Calories").performTextReplacement("150")
        rule.onNodeWithText("Carbs").performTextReplacement("27")
        rule.onNodeWithText("Fat").performTextReplacement("2.5")
        rule.onNodeWithText("Protein").performTextReplacement("5")
        rule.onNodeWithText("Servings").performTextReplacement("2")
        shot("3-review")
        rule.onNodeWithText("Add to diary").performClick()
        waitFor("Oatmeal")
        for (a in Accent.entries) for (b in listOf(Brightness.LIGHT, Brightness.DARK)) {
            rule.runOnIdle { m.changeAccent(a); m.changeBrightness(b) }
            shot("theme-${a.name.lowercase()}-${b.name.lowercase()}")
        }
        rule.runOnIdle { m.changeAccent(Accent.BLUE); m.changeBrightness(Brightness.PHONE) }
        assertEquals(300.0, m.state.eaten.kcal, 0.01)
        shot("4-today")

        rule.onNodeWithText("Oatmeal").performScrollTo().performClick()
        rule.onNodeWithText("Servings").performTextReplacement("1")
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.eaten.kcal == 150.0 }
        assertEquals(1, m.state.foods.size)

        rule.onNodeWithText("Exercise").performScrollTo().performClick()
        rule.onAllNodesWithText("Log exercise")[1].performScrollTo().performClick()
        waitFor("Logged")
        assertEquals(Exercise.WALK.burned(30.0, 200 * 0.45359237), m.state.burned, 0.01)
        shot("5-exercise")
        rule.onNodeWithContentDescription("Choose exercise").performScrollTo().performClick(); rule.onNodeWithText("Incline walking").performScrollTo().performClick()
        rule.onNodeWithText("Incline").performScrollTo().performTextReplacement("12"); shot("5b-incline")
        rule.onAllNodesWithText("Log exercise")[1].performScrollTo().performClick(); waitFor("Incline walking, 12% at 3 mph")
        assertEquals(Exercise.WALK.burned(30.0, 200 * 0.45359237) + Exercise.INCLINE_WALK.burned(30.0, 200 * 0.45359237, 3.0, 12.0), m.state.burned, 0.01)
        val before = m.target!!.kcal
        m.changeEatBack(true)
        assertEquals(before + m.state.burned, m.target!!.kcal, 0.01)

        rule.onNodeWithText("Eat out").performClick()
        rule.onNodeWithText("Restaurant").performTextInput("Wendys")
        rule.onNodeWithText("Find meals that fit").performClick()
        waitFor("Fits your budget")
        shot("6-eatout")
        rule.onNodeWithText("Restaurant").performScrollTo().performTextReplacement("Corner Spot")
        rule.onNodeWithText("Find meals that fit").performScrollTo().performClick()
        waitFor("That restaurant isn't on file. What kind of food do they serve?")
        shot("6b-unknown")
        rule.onNodeWithText("Mexican").performScrollTo().performClick()
        waitFor("Corner Spot Mexican"); rule.onNodeWithText("3 Cheese Enchiladas with Rice and Beans").assertExists()
        rule.onNodeWithText("Look up a dish").performScrollTo().performClick()
        rule.onNodeWithText("Restaurant").performScrollTo().performTextReplacement("Skyline")
        rule.onNodeWithText("Dish", substring = true).performTextInput("coney")
        rule.onNodeWithText("Look it up").performScrollTo().performClick()
        waitFor("Cheese Coney")
        assertTrue(m.restaurant!!.results.all { "coney" in it.food.name.lowercase() })
        shot("6c-dish")
        rule.runOnIdle { m.findDishes("McDonalds", "bigmac") }; waitFor("Big Mac"); assertEquals("Big Mac", m.restaurant!!.results.first().food.name)
        rule.runOnIdle { m.tab = Tab.TODAY; m.lookUp("two eggs and a slice of toast") }
        waitFor("Check and add")
        assertEquals(2, m.drafts.size)
        shot("7-spoken")
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Add food").performClick()
        shot("9b-add")
        // With no network here, everyday foods still show, along with the reason products don't.
        rule.onNodeWithText("Recipe").performScrollTo().performClick()
        rule.onNodeWithText("Get nutrition").assertExists()
        shot("9-recipe")
        rule.onNodeWithText("Back").performScrollTo().performClick()
        shot("10-today")
        rule.onNodeWithContentDescription("Add to Lunch").performScrollTo().performClick(); assertEquals(Meal.LUNCH, m.mealNow)
        rule.onNodeWithText("Search").performScrollTo().performClick()
        rule.onNodeWithText("Food or brand").performTextInput("banana")
        waitFor("Banana, raw") // Before search is tapped.
        rule.onNodeWithContentDescription("Search").performClick()
        rule.waitUntil(30000) { rule.onAllNodesWithText("Everyday foods").fetchSemanticsNodes().isNotEmpty() }
        shot("8-search")
        rule.onAllNodesWithText("Banana, raw", substring = true)[0].performScrollTo().performClick()
        waitFor("Check and add")
        rule.onNodeWithText("Add to diary").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.size == 2 }
        assertEquals(Meal.LUNCH, m.state.foods.last().meal)
        rule.onNodeWithText("Banana, raw").performScrollTo().performClick(); rule.onNodeWithText("Delete").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.size == 1 }
        rule.onNodeWithText("Oatmeal").performScrollTo().performClick()
        rule.onNodeWithText("Delete").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.isEmpty() }
    }

    @Test fun tellGemini() {
        val m = AppModel(RuntimeEnvironment.getApplication() as Application)
        val asked = mutableListOf<String>()
        var answer: () -> List<Food> = { listOf(Food("Chobani yogurt", "1 cup", Macros(120.0, 15.0, 0.0, 12.0), 2.0, "Gemini estimate"), Food("Skyline 3-way", "1 regular", Macros(700.0, 60.0, 38.0, 33.0), source = "Gemini estimate")) }
        m.askGemini = { t, _ -> asked += t; answer() }
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun say(text: String) {
            rule.runOnIdle { m.openAdd() }
            rule.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(text)
            rule.onNodeWithContentDescription("Add what I ate").performClick()
        }
        // Everything is added at once, without a screen to confirm, and can be taken back.
        say("I ate two chobani yogurts and a skyline 3-way")
        waitFor("Added Chobani yogurt, Skyline 3-way: 940 cal")
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.size == 2 }
        assertNull(m.overlay); assertEquals("", m.prompt); assertEquals(940.0, m.state.eaten.kcal, 0.01)
        shot("11-prompt")
        rule.onNodeWithText("Undo").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.isEmpty() }
        // Everyday foods don't wait for Gemini.
        say("two eggs and a slice of toast"); waitFor("Undo"); assertEquals(1, asked.size)
        rule.onNodeWithText("Undo").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.isEmpty() }
        // Nothing is blocked while Gemini thinks, and a slow one can be stopped.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        m.askGemini = { _, _ -> gate.await(); answer() }
        val real = "I had two scrambled eggs a zero carb tortilla and three Jones Dairy Farms chicken sausages"
        say(real); waitFor("Adding: I had two scrambled eggs"); assertNull(m.busy); assertEquals("", m.prompt)
        shot("12-adding")
        rule.onNodeWithText("Stop").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.asking.isEmpty() }
        assertEquals(real, m.prompt); gate.complete(Unit); rule.waitForIdle(); assertTrue(m.state.foods.isEmpty())
        m.askGemini = { t, _ -> asked += t; answer() }
        // A food that depends on the brand is logged as an estimate, with real products offered in its place.
        answer = { listOf(Food("Zero carb tortilla", "1 tortilla", Macros(50.0, 12.0, 2.0, 5.0), source = "Gemini estimate", brandSearch = "zero net carb tortilla")) }
        m.findProducts = { q -> assertEquals("zero net carb tortilla", q); listOf(
            Food("Mission Zero Net Carb Tortillas", "3 tortillas (54 g)", Macros(129.0, 19.0, 5.0, 5.0), source = "Open Food Facts"),
            Food("OLE Mexican Foods Xtreme Wellness! High Fiber Zero Net Carbs Tortilla Wraps", "1 tortilla (42 g)", Macros(60.0, 13.0, 2.0, 5.0), source = "Open Food Facts")) }
        say(real); waitFor("Which Zero carb tortilla?")
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.isNotEmpty() }
        assertEquals(50.0, m.state.eaten.kcal, 0.01)
        shot("13-brands")
        rule.onNodeWithText("Xtreme Wellness", substring = true).performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.eaten.kcal == 60.0 }
        assertEquals(1, m.state.foods.size); assertTrue(m.brandChoices.isEmpty())
        rule.onNodeWithText("Undo").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.state.foods.isEmpty() }
        // Photos go along with the words, and come back with them after a problem.
        var sent = emptyList<Bitmap>()
        val label = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFDDDDDD.toInt()) }
        rule.runOnIdle { m.attach(label); m.attach(label) }
        m.askGemini = { _, p -> sent = p; throw com.macrotrack.core.LookupException("Busy") }
        rule.onNodeWithContentDescription("Photo 2").assertExists()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("2 eggs this burrito wrap and 3 sausage links")
        shot("14-photos")
        rule.onNodeWithContentDescription("Add what I ate").performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.photos.size == 2 && m.prompt.isNotEmpty() }
        assertEquals(2, sent.size)
        rule.runOnIdle { m.openAdd() }
        rule.onNodeWithContentDescription("Remove photo 1").performScrollTo().performClick(); rule.onNodeWithContentDescription("Remove photo 1").performClick()
        m.askGemini = { t, _ -> asked += t; answer() }
        // When it fails, nothing is added and the words are kept.
        assertTrue(m.photos.isEmpty())
        for (a in listOf<() -> List<Food>>({ emptyList() }, { throw com.macrotrack.core.LookupException("Limit reached") }, { throw com.macrotrack.core.ServerDownException() })) {
            answer = a; val n = asked.size
            say("a skyline 3-way")
            rule.waitUntil(5000) { rule.waitForIdle(); asked.size == n + 1 && m.asking.isEmpty() && m.prompt.isNotEmpty() }
            assertEquals("a skyline 3-way", m.prompt); assertNull(m.added); assertTrue(m.state.foods.isEmpty())
        }
    }

    @Test fun quickAdd() {
        val app = RuntimeEnvironment.getApplication() as Application
        val m = AppModel(app)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun until(ok: () -> Boolean) = rule.waitUntil(5000) { rule.waitForIdle(); ok() }
        rule.runOnIdle { m.go(Tab.QUICK) }
        // Coffee and its half and half become one button.
        rule.onNodeWithText("New button").performScrollTo().performClick()
        rule.onNodeWithText("What do you have a lot?").performTextInput("I had a coffee with a splash of half and half")
        rule.onNodeWithText("Next").performClick()
        waitFor("Quick add button")
        assertEquals("Coffee with a splash of half and half", m.quickName); assertEquals(2, m.drafts.size)
        shot("15-quick-review")
        rule.onNodeWithText("Save button").performScrollTo().performClick()
        val name = "Coffee with a splash of half and half"
        waitFor(name)
        rule.onNodeWithText(name).performScrollTo().performClick()
        until { m.state.foods.size == 2 }
        assertEquals(m.quick.single().total.kcal, m.state.eaten.kcal, 0.01)
        // Each tap counts up, Undo takes back the last one, and Finish confirms on the main screen.
        waitFor("1 item added"); rule.onAllNodesWithText(name).onFirst().performClick(); waitFor("2 items added"); until { m.state.foods.size == 4 }; rule.onNodeWithText("added 2 times", substring = true).assertExists(); shot("16b-picked")
        rule.onNodeWithText("Undo").performClick(); waitFor("1 item added"); until { m.state.foods.size == 2 }
        rule.onNodeWithText("Finish").performClick(); waitFor("Added 1 item,"); assertEquals(Tab.TODAY, m.tab); assertTrue(m.picked.isEmpty()); shot("16c-finished")
        rule.onNodeWithText("Undo").performScrollTo().performClick(); until { m.state.foods.isEmpty() }; rule.runOnIdle { m.go(Tab.QUICK) }; rule.onNodeWithText("Finish").assertDoesNotExist()
        // Something eaten on two days shows up by itself, in the amount had last.
        val store = Store(app); val today = java.time.LocalDate.now()
        val egg = Food("Boiled egg", "1 egg", Macros(78.0, 0.6, 5.3, 6.3), 3.0, "USDA")
        store.saveFood(today.minusDays(2), egg); store.saveFood(today.minusDays(2), egg.copy(name = "Birthday cake")); rule.runOnIdle { m.refresh() }
        rule.waitForIdle(); assertEquals(1, m.quick.size)
        store.saveFood(today.minusDays(1), egg.copy(quantity = 2.0)); rule.runOnIdle { m.refresh() }
        waitFor("2 × Boiled egg"); assertEquals(listOf(name, "Boiled egg"), m.quick.map { it.name })
        // A star in the diary makes a button, and it survives a restart.
        rule.runOnIdle { m.quickAdd(m.quick[1]) }; until { m.state.foods.size == 1 }
        rule.runOnIdle { m.showDay(today.minusDays(2)) }; until { m.state.foods.size == 2 }
        rule.runOnIdle { m.go(Tab.TODAY) }
        rule.onNodeWithText("Restore a backup").assertDoesNotExist(); rule.onNodeWithText("Birthday cake").performScrollTo().performClick()
        rule.onNodeWithText("Add to Quick add").performScrollTo().performClick(); until { m.quick.size == 3 }
        rule.onNodeWithText("Cancel").performScrollTo().performClick(); rule.runOnIdle { m.go(Tab.QUICK) }
        rule.runOnIdle { m.showDay(today) }; until { m.state.foods.size == 1 }
        rule.runOnIdle { m.message = null }
        shot("16-quick")
        AppModel(app).let { again -> until { again.quick.map { it.name } == listOf(name, "Birthday cake", "Boiled egg") } }
        // Removed ones stay away, even when eaten often, and a changed one keeps its place.
        rule.onNodeWithText("Edit").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Remove Boiled egg").performScrollTo().performClick(); until { m.quick.size == 2 }
        shot("17-quick-edit")
        rule.onNodeWithText(name).performScrollTo().performClick()
        rule.onNodeWithText("Button name").performTextReplacement("Morning coffee")
        // The last message sits over the bottom button for a few seconds.
        rule.mainClock.advanceTimeBy(6000)
        rule.onNodeWithText("Save button").performScrollTo().performClick()
        until { m.quick.map { it.name } == listOf("Morning coffee", "Birthday cake") }
    }

    @Test fun combos() {
        val app = RuntimeEnvironment.getApplication() as Application
        val m = AppModel(app)
        m.askGemini = { t, _ -> listOf(Food(t, "1", Macros(10.0), source = "x")) }
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun until(ok: () -> Boolean) = rule.waitUntil(5000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); rule.waitForIdle(); ok() }
        fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()
        // Everything is asked, and nothing is logged until it's answered.
        rule.runOnIdle { m.openAdd(); m.tell("I had a bigmac meal for dinner") }
        until { m.combo?.main != null }
        assertEquals(listOf("side", "drink"), m.combo!!.open)
        tap("Fries"); rule.onAllNodesWithText("Medium")[0].performScrollTo().performClick()
        rule.onNodeWithText("Pick the drink").assertExists()
        shot("18-combo")
        tap("Coke"); rule.onNodeWithText("Pick the drink size").assertExists()
        rule.onAllNodesWithText("Small")[1].performScrollTo().performClick()
        tap("Add to diary"); until { m.state.foods.size == 3 }
        assertEquals(listOf("Big Mac", "Medium French Fries", "Small Coke"), m.state.foods.map { it.name }); assertTrue(m.state.foods.all { it.meal == Meal.DINNER })
        assertEquals(550.0 + 320 + 154.6, m.state.eaten.kcal, 0.5)
        shot("19-after-combo")
        assertTrue(Combos.thatFit(LocalFoods.restaurant("Wendy's"), Macros(2000.0, 200.0, 80.0, 100.0)).none { "Salad" in it.food.name })
        tap("Undo"); until { m.state.foods.isEmpty() }
        // "Large" covers the fries and the drink, so only the drink is asked, and the answer finishes it.
        rule.runOnIdle { m.openAdd(); m.tell("a large big mac meal") }
        until { m.combo?.main != null }; assertEquals(listOf("drink"), m.combo!!.open)
        tap("Diet Coke"); until { m.state.foods.size == 3 }; assertNull(m.overlay)
        assertEquals(listOf("Large fries", "Large Diet Coke"), m.state.foods.drop(1).map { it.name })
        tap("Undo"); until { m.state.foods.isEmpty() }
        // A number is asked once and then remembered.
        rule.runOnIdle { m.openAdd(); m.tell("mcdonalds breakfast number 2 with a small coffee and an apple") }
        until { m.combo?.loading == false }; assertNull(m.combo!!.main)
        shot("20-number")
        rule.onNodeWithText("Egg McMuffin").performScrollTo().performClick(); tap("Hash browns"); tap("Add to diary")
        until { m.state.foods.size == 4 }
        assertTrue(m.state.foods.any { it.name == "Egg McMuffin" }); assertTrue(m.state.foods.any { "Apple" in it.name })
        rule.runOnIdle { m.openAdd(); m.tell("McDonald's breakfast #2") }
        until { m.combo?.main != null }; assertEquals("Egg McMuffin", m.combo!!.main!!.name)
        tap("Cancel"); assertNull(m.combo)
    }

    @Test fun weighIn() {
        val app = RuntimeEnvironment.getApplication() as Application
        val store = Store(app); val today = java.time.LocalDate.now()
        for (i in 1..40) if (i % 4 != 0) store.saveWeight(today.minusDays(i.toLong()), (190 + i * 0.25 + (i % 3) * 0.6) * 0.45359237)
        val m = AppModel(app)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun until(ok: () -> Boolean) = rule.waitUntil(5000) { rule.waitForIdle(); ok() }
        rule.runOnIdle { m.saveProfile(Profile(Sex.MALE, 40, 178.0, 200 * 0.45359237, 180 * 0.45359237, com.macrotrack.core.Activity.LIGHT, 0.45)) }
        until { m.weights.any { it.day == today } }
        val before = m.target!!.kcal
        rule.onNodeWithText("Weight").performScrollTo().performClick()
        rule.onNodeWithText("Weight today").performTextReplacement("189.6"); rule.onNodeWithText("Update").performClick()
        until { kotlin.math.abs(m.profile!!.weightKg - 189.6 * 0.45359237) < 0.001 }
        assertTrue(m.target!!.kcal < before)
        until { m.weights.last().kg < 87 }
        shot("21-weight")
        rule.onNodeWithContentDescription("Delete weight on $today").performScrollTo().performClick()
        until { m.weights.last().day == today.minusDays(1) }
        assertEquals(m.weights.last().kg, m.profile!!.weightKg, 0.001)
        // Changing an age isn't a weigh-in.
        val n = m.weights.size; rule.runOnIdle { m.saveProfile(m.profile!!.copy(age = 41)) }; until { m.profile!!.age == 41 }; assertEquals(n, m.weights.size)
    }

    @Test fun mealPlanner() {
        val app = RuntimeEnvironment.getApplication() as Application
        val m = AppModel(app)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun until(ok: () -> Boolean) = rule.waitUntil(5000) { rule.waitForIdle(); ok() }
        fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()
        tap("Meal planner"); tap("Use what I have"); rule.onNodeWithText("Find recipes").assertExists(); rule.onNodeWithText("Have the AI make up a meal").assertDoesNotExist(); rule.runOnIdle { m.go(Tab.TODAY) }
        val asked = mutableListOf<PlanRequest>()
        fun f(n: String, s: String, k: Double, p: Double) = Food(n, s, Macros(k, 20.0, 8.0, p), source = "USDA")
        m.askPlan = { r -> asked += r; listOf(PlanIdea(if (r.seen.isEmpty()) "Chicken burrito bowl" else "Chicken tacos", listOf(f("Chicken breast", "5 oz", 228.0, 42.0), f("Rice, white, cooked", "1 cup", 210.0, 4.0)), listOf("Season and cook the chicken.", "Serve it over the rice."), listOf("salsa"))) }
        rule.runOnIdle { m.saveProfile(Profile(Sex.MALE, 40, 178.0, 90.0, 82.0, com.macrotrack.core.Activity.LIGHT, 0.45)) }; until { m.target != null }
        tap("Meal planner"); tap("Chicken"); tap("Mexican"); tap("Dinner")
        rule.onNodeWithText("Ingredients").performScrollTo().performTextInput("rice, black beans")
        shot("22-planner")
        // Recipes from real sites come first, and the ones using what's there say so.
        fun web(n: String, vararg food: String) = PlanIdea(n, listOf(f(n, "1 serving", 620.0, 48.0)), page = WebPage("https://x.example/$n", "Skinnytaste", null, 4.9, 310, 35, 4.0, food.toList()))
        var wanted: PlanRequest? = null
        m.searchPantry = { r, news -> wanted = r; val l = listOf(web("One Pot Mexican Chicken", "1 lb chicken breast", "1 cup long grain rice", "1 can black beans")) + (1..7).map { web("Chicken dish $it", "chicken") }; news(l.take(1)); WebRecipes.Found(l, listOf("Well Plated")) }
        tap("Find recipes"); waitFor("One Pot Mexican Chicken"); waitFor("Uses your rice, black beans"); waitFor("Well Plated didn't answer."); assertEquals(listOf("Chicken", "Mexican", "rice, black beans", "Dinner"), wanted!!.let { listOf(it.protein, it.cuisine, it.have, it.meal) }); assertTrue(asked.isEmpty())
        rule.onNodeWithText("One Pot Mexican Chicken").performScrollTo(); shot("22b-pantry")
        rule.onNodeWithText("Chicken dish 7").assertDoesNotExist(); tap("More recipes"); rule.onNodeWithText("Chicken dish 7").assertExists()
        m.searchPantry = { _, _ -> WebRecipes.Found(emptyList(), WebRecipes.SITES.keys.toList()) }; tap("Find recipes"); waitFor("The recipe sites didn't answer. Check your connection.")
        tap("Have the AI make up a meal"); waitFor("Chicken burrito bowl")
        asked.single().let { assertEquals(listOf("Chicken", "Mexican", "rice, black beans", "Dinner"), listOf(it.protein, it.cuisine, it.have, it.meal)); assertEquals(m.target!!.kcal * 0.35, it.budget.kcal, 0.1) }
        tap("Show recipe"); rule.onNodeWithText("Cook poultry to 165°F inside.").performScrollTo().assertExists()
        shot("23-ideas")
        rule.onNodeWithContentDescription("Save Chicken burrito bowl").performScrollTo().performClick()
        tap("More made-up meals"); waitFor("Chicken tacos"); assertEquals(listOf("Chicken burrito bowl"), asked[1].seen)
        rule.onAllNodesWithText("Log it")[1].performScrollTo().performClick(); waitFor("Check and add"); tap("Add to diary")
        until { m.state.foods.size == 2 }; assertEquals(438.0, m.state.eaten.kcal, 0.01); assertTrue(m.state.foods.all { it.meal == Meal.DINNER })
        AppModel(app).let { assertEquals("Chicken burrito bowl", it.keptIdeas.single().name); assertEquals("rice, black beans", it.planHave) }
    }

    @Test fun websiteMenus() {
        val m = AppModel(RuntimeEnvironment.getApplication() as Application)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun f(n: String) = Food(n, "1 order: 6 oz grilled salmon, 1 tablespoon butter", Macros(560.0, 3.0, 38.0, 48.0), source = "Restaurant menu", note = "Estimated by your own AI from what the menu says is in it. The restaurant doesn't publish nutrition.")
        val site = "https://cafe.example/"; val hourAgo = System.currentTimeMillis() - 3 * 3_600_000
        var asked = 0
        m.askMenu = { _, _, _ -> if (++asked == 1) ServerReply(listOf(f("Grilled Salmon")), menu = MenuInfo("Square Cafe", site, hourAgo, true)) else ServerReply(listOf(f("Grilled Salmon"), f("Apple Walnut")), menu = MenuInfo("Square Cafe", site, System.currentTimeMillis())) }
        rule.runOnIdle { m.go(Tab.EAT_OUT) }
        rule.onNodeWithText("Look up a dish").performClick(); rule.onNodeWithText("Restaurant").performTextInput("Square Cafe")
        rule.onNodeWithText("Look it up").performScrollTo().performClick()
        waitFor("Your server is looking for changes now."); shot("26-menu-checking")
        assertEquals(1, m.restaurant!!.results.size)
        // New dishes show up without asking again.
        org.robolectric.shadows.ShadowLooper.idleMainLooper(9, java.util.concurrent.TimeUnit.SECONDS); rule.waitUntil(5000) { rule.waitForIdle(); m.restaurant!!.results.size == 2 }
        waitFor("Menu saved from the restaurant's website"); assertEquals(2, asked)
        // When the site shuts the server out, the phone can open it.
        m.askMenu = { _, _, _ -> ServerReply(menu = MenuInfo("Giulietta's", site, 0, false, "cafe.example doesn't let servers read its pages (403)")) }
        rule.onNodeWithText("Look it up").performScrollTo().performClick(); waitFor("Open its website and read it here"); shot("27-menu-refused")
        rule.onNodeWithText("Open its website and read it here").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("Giulietta's", m.site!!.name); rule.onNodeWithText("Read this menu").assertExists(); rule.onNodeWithText("Close").performClick(); assertNull(m.site)
    }

    private fun ready(): AppModel {
        val m = AppModel(RuntimeEnvironment.getApplication() as Application)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        rule.runOnIdle { m.saveProfile(Profile(Sex.MALE, 40, 178.0, 90.0, 82.0, com.macrotrack.core.Activity.LIGHT, 0.45)) }; rule.waitUntil(5000) { rule.waitForIdle(); m.target != null && m.weights.isNotEmpty() }
        return m
    }
    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()
    private fun until(ok: () -> Boolean) = rule.waitUntil(5000) { rule.waitForIdle(); ok() }

    @Test fun weekPlan() {
        val m = ready(); val p = m.planner; val today = java.time.LocalDate.now()
        rule.runOnIdle { m.go(Tab.GOALS) }; tap("Shellfish"); rule.onNodeWithText("Anything else").performScrollTo().performTextInput("mushrooms"); shot("30-avoid")
        rule.runOnIdle { m.go(Tab.TODAY) }; tap("Meal planner"); waitFor("Which meals?")
        rule.onNode(isToggleable() and hasAnySibling(hasText("Meal prep")), true).let { rule.runOnIdle { p.change(p.setup.copy(prep = true)) } }
        rule.onNodeWithContentDescription("More").performScrollTo().performClick(); shot("31-new-plan"); tap("Build my plan"); until { p.week != null }
        shot("32-week")
        val w = p.week!!; assertEquals(28, w.meals.size); assertEquals(2, w.people)
        assertTrue(w.meals.none { x -> x.items.any { "shrimp" in it.food || "mushroom" in it.food } })
        for (d in w.start until w.start + 7) assertEquals(m.target!!.kcal, w.total(d).kcal, m.target!!.kcal * 0.1)
        // Swapping changes the whole batch.
        val lunch = w.on(w.start)[1]; rule.onAllNodesWithContentDescription("Swap ${lunch.idea.name}")[0].performScrollTo().performClick(); until { p.week != w }
        assertTrue(p.week!!.on(w.start)[1].idea.name != lunch.idea.name)
        tap("Meal prep"); waitFor("Start at the top"); val dish = p.week!!.batches.getValue(w.start).maxBy { b -> Cookbook.all.first { it.name == b.idea.name }.minutes }
        rule.onAllNodesWithText(dish.idea.name)[0].performScrollTo().performClick(); waitFor("For all of it"); shot("33-prep")
        tap("Groceries"); waitFor("things to buy"); val first = p.week!!.groceries.first()
        rule.onNodeWithText(first.name).performScrollTo().performClick(); assertTrue(first.key in p.week!!.ticked)
        rule.onNodeWithText("Add something").performScrollTo().performTextInput("Paper towels"); rule.onNodeWithContentDescription("Add to the list").performClick(); until { "Paper towels" in p.week!!.extras }; shot("34-groceries")
        p.shareText().let { assertTrue("- Paper towels" in it && "- ${first.name}:" !in it) }
        val second = p.week!!.groceries[1]; rule.runOnIdle { m.changePantry(second.name) }; waitFor("You already have"); assertTrue("- ${second.name}:" !in p.shareText())
        // Recipes go into the plan, and Today logs what's planned in one tap.
        tap("Recipes"); rule.onNodeWithText("Search recipes").performTextInput("turkey chili"); waitFor("1 built-in recipe"); tap("Turkey chili"); waitFor("Add to plan"); shot("35-recipes"); tap("Add to plan"); rule.onNodeWithText("Add").performClick(); rule.waitForIdle()
        assertEquals("Turkey chili", p.planned(today, Meal.DINNER).single().idea.name)
        rule.runOnIdle { m.go(Tab.TODAY) }; waitFor("Turkey chili"); rule.onNodeWithText("Turkey chili").performScrollTo(); shot("36-today-planned")
        val planned = p.planned(today, Meal.DINNER).single(); rule.runOnIdle { p.log(planned) }; until { m.state.foods.size == 1 }
        assertEquals(planned.total.kcal, m.state.eaten.kcal, 0.01); assertEquals(Meal.DINNER, m.state.foods[0].meal); assertTrue(p.planned(today, Meal.DINNER).isEmpty())
        // The plan outlives the app, and undoing opens the meal again.
        assertEquals(p.week, Prefs(RuntimeEnvironment.getApplication()).week)
        tap("Undo"); until { m.state.foods.isEmpty() }; assertEquals("Turkey chili", p.planned(today, Meal.DINNER).single().idea.name)
        // The AI can add to the cookbook.
        var asked: PlanRequest? = null; m.askPlan = { asked = it; listOf(PlanIdea("Noodle soup", listOf(Food("Noodles", "1 cup", Macros(400.0, 60.0, 8.0, 20.0), source = "USDA")))) }
        rule.runOnIdle { p.text = "noodle soup"; m.findRecipes() }; until { p.fresh.isNotEmpty() }; assertEquals("noodle soup", asked!!.wish); assertEquals(setOf(Avoid.SHELLFISH), asked!!.avoid.kinds)
    }

    @Test fun webRecipes() {
        val m = ready(); val p = m.planner; val web = okhttp3.mockwebserver.MockWebServer()
        val body = { n: String, stars: String -> """<script type="application/ld+json">{"@type":"Recipe","name":"$n","recipeYield":"4","totalTime":"PT30M","recipeIngredient":["1 lb chicken","4 strips bacon"],"nutrition":{"calories":"506","proteinContent":"30","carbohydrateContent":"4","fatContent":"41"},"aggregateRating":{"ratingValue":$stars,"ratingCount":285}}</script>""" }
        web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() { override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = okhttp3.mockwebserver.MockResponse().setBody(
            if (request.path!!.startsWith("/wp-json")) """[{"link":"${web.url("/a")}"},{"link":"${web.url("/b")}"}]""" else if (request.path == "/a") body("Creamy Bacon Chicken", "4.93") else body("Dry Bacon Chicken", "4.3")) }
        m.webRecipes = WebRecipes(okhttp3.OkHttpClient.Builder().addInterceptor { c -> c.proceed(c.request().let { it.newBuilder().url(it.url.newBuilder().scheme("http").build()).build() }) }.build(), mapOf("Salt & Lavender" to web.url("/").toString().trimEnd('/')))
        rule.runOnIdle { m.go(Tab.PLAN); p.page = PlanPage.RECIPES; p.text = "bacon chicken" }; waitFor("Search the web for 4.8"); tap("Search the web for 4.8 stars and up"); until { !p.webBusy && p.web.isNotEmpty() }
        assertEquals(listOf("Creamy Bacon Chicken"), p.web.map { it.name }); rule.onNodeWithText("Allrecipes").assertExists(); shot("44-web-recipes")
        tap("Creamy Bacon Chicken"); waitFor("4 strips bacon"); rule.onNodeWithText("Directions at Salt & Lavender").assertExists(); shot("45-web-recipe-open")
        rule.runOnIdle { p.add(p.web[0], java.time.LocalDate.now(), 2) }; rule.runOnIdle { p.page = PlanPage.GROCERIES }; waitFor("Creamy Bacon Chicken, makes 4"); shot("46-web-groceries"); assertTrue("- 1 lb chicken" in p.shareText().lines())
        rule.runOnIdle { m.keepIdea(p.web[0]) }; assertEquals(4.93, Prefs(RuntimeEnvironment.getApplication()).ideas[0].page!!.rating!!, 1e-9); web.shutdown()
        // A recipe opened on a website says whether it makes the cut.
        assertEquals("4.7", stars(4.79)); assertEquals("4.8", stars(4.8))
    }

    @Test fun messagesStay() {
        val m = ready(); rule.runOnIdle { m.message = "Hello there" }; waitFor("Hello there")
        rule.mainClock.advanceTimeBy(3000); rule.onNodeWithText("Hello there").assertExists()
    }

    @Test fun scannedBarcode() {
        val m = ready(); val f = Food("Olé Xtreme Wellness tortilla", "1 tortilla (45 g)", Macros(50.0, 15.0, 2.0, 5.0), source = "Open Food Facts")
        m.findBarcode = { if (it == "027331320522") f else if (it == "1") throw LookupException("Couldn't reach the food database. Check your connection.") else null }
        rule.runOnIdle { m.onBarcode("099999999999") }; waitFor("Item not found"); rule.onNodeWithText("Barcode 099999999999").assertExists(); rule.onNodeWithText("Take a photo of the label").assertExists(); rule.onNodeWithText("Search by name").assertExists(); shot("47-barcode-missing")
        rule.runOnIdle { m.onBarcode("1") }; waitFor("Couldn't look it up"); rule.onNodeWithText("Try again").assertExists()
        rule.runOnIdle { m.onBarcode("027331320522") }; waitFor("Is this it?"); rule.onNodeWithText(f.name).assertExists(); assertTrue(m.drafts.isEmpty()); shot("48-barcode-found")
        tap("Yes, use this"); until { m.overlay is Overlay.Review }; assertEquals(f.name, m.drafts.single().name)
    }

    @Test fun orderGuides() {
        val m = ready(); rule.runOnIdle { m.go(Tab.EAT_OUT) }; waitFor("Compare fast food by protein and calories")
        rule.onNodeWithText("Restaurant").performTextInput("Taco Bell"); tap("More ideas for Taco Bell"); shot("53-order-guide")
        assertEquals("https://cheatdaydesign.com/taco-bell-nutrition-guide/", org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivity.dataString)
        rule.onNodeWithText("Taco Bell").performTextReplacement("Skyline Chili"); rule.onAllNodesWithText("More ideas for", substring = true).assertCountEquals(0)
        assertEquals("https://cheatdaydesign.com/mcdonalds-nutrition-guide/", OrderGuides.find("mcdonald's")); assertEquals("https://cheatdaydesign.com/kfc-nutrition-guide/", OrderGuides.find("KFC")); assertEquals(null, OrderGuides.find("Subs")); assertEquals(null, OrderGuides.find(""))
    }

    @Test fun swaps() {
        val m = ready(); rule.runOnIdle { m.go(Tab.EAT_OUT) }; waitFor("Restaurant"); rule.onNodeWithText("Restaurant").performTextInput("taco bell")
        tap("Chicken Quesadilla Combo"); rule.onNodeWithText("Double grilled chicken in the quesadilla").performScrollTo().assertIsDisplayed(); shot("54-order-swap")
        tap("Log it"); until { m.overlay is Overlay.Review }; assertEquals(4, m.drafts.size); assertEquals(54.0, m.drafts.sumOf { it.total.protein }, 1.5); rule.runOnIdle { m.saveDrafts() }; until { m.state.foods.size == 4 }
        // A dish that comes with fries offers this menu's own vegetables, and the swap comes off the total.
        rule.mainClock.advanceTimeBy(6000); rule.runOnIdle { m.go(Tab.EAT_OUT); m.findDishes("TGI Fridays", "cheeseburger") }; waitFor("Cheeseburger with Seasoned Fries"); until { rule.onAllNodesWithText("Comes with", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Comes with", substring = true)[0].performScrollTo(); shot("55-side-swap"); rule.onAllNodesWithText(", saves ", substring = true)[0].performScrollTo().performClick(); until { m.overlay is Overlay.Review }; assertTrue("instead of" in m.drafts.single().name)
        // The combo builder offers it too.
        rule.runOnIdle { m.overlay = null; m.startCombo(ComboOrder("McDonald's", main = "Big Mac")) }; waitFor("More protein, fewer calories"); shot("56-combo-swap"); tap("Big Mac Meal"); tap("Log it"); until { m.overlay is Overlay.Review }; assertEquals("McCrispy Strips (4 pc), no sauce", m.drafts[0].name); assertEquals(null, m.combo)
    }

    @Test fun sitDownSwaps() {
        val m = ready(); rule.runOnIdle { m.go(Tab.EAT_OUT) }; waitFor("Restaurant"); rule.onNodeWithText("Restaurant").performTextInput("applebees")
        rule.onNodeWithText("Show 1 more").performScrollTo(); shot("57-sit-down"); tap("Show 1 more"); tap("Oriental Chicken Salad")
        // A place with no numbers of its own gets the usual swaps for its kind of food, and the kind can be picked.
        rule.onNodeWithText("applebees").performScrollTo().performTextReplacement("El Nopal"); tap("3 Cheese Enchiladas with Rice and Beans"); rule.onNodeWithText("How to order").performScrollTo(); shot("58-local-swap")
        rule.onNodeWithText("El Nopal").performScrollTo().performTextReplacement("Tousey House"); rule.onNodeWithText("What kind of food do they serve?").performScrollTo(); tap("American"); tap("Cheeseburger and Fries"); tap("Log it")
        until { m.overlay is Overlay.Review }; assertEquals(listOf("Grilled chicken", "Broccoli"), m.drafts.map { it.name })
    }

    @Test fun friends() {
        val m = ready(); val f = m.friends; val asked = java.util.concurrent.CopyOnWriteArrayList<FriendsRequest>()
        val pasta = Cookbook.all.first { it.name == "Spaghetti with meat sauce" }.idea; val steak = Food("Ribeye steak", "6 oz", Macros(460.0, 0.0, 34.0, 38.0), source = "USDA")
        var s = FriendsState(requests = listOf("jordan"), inbox = listOf(Shared(pasta, note = "Made this last night", id = 9, from = "sam", at = m.now()), Shared(PlanIdea("Dinner", listOf(steak)), recipe = false, id = 8, from = "sam", at = m.now())), friends = listOf("sam"))
        rule.onNodeWithText("Friends").performScrollTo().performClick(); waitFor("Sign in with your username there first"); rule.runOnIdle { m.go(Tab.TODAY) }
        f.askForTest = { r -> asked += r
            r.add?.let { w -> s = if (w in s.requests) s.copy(friends = (s.friends + w).sorted(), requests = s.requests - w) else s.copy(asked = s.asked + w) }
            r.delete?.let { id -> s = s.copy(inbox = s.inbox.filter { it.id != id }) }; if (r.send?.note == "fail") throw LookupException("You and sam aren't friends yet.")
            s.copy(found = if (r.find != null) listOf("casey", "sam") else emptyList()) }
        rule.runOnIdle { m.onResume() }; waitFor("sam sent you Spaghetti with meat sauce"); rule.onNodeWithText("jordan wants to be friends").assertExists(); rule.onNodeWithText("sam sent you a meal: dinner").assertExists(); shot("50-friend-news")
        tap("Open"); waitFor("Made this last night"); tap("Accept"); until { f.state!!.friends == listOf("jordan", "sam") }; assertEquals("jordan", asked.last().add)
        rule.onNodeWithText("Find someone by username").performScrollTo().performTextInput("sey"); rule.onNodeWithContentDescription("Search for people").performClick(); waitFor("casey"); until { !f.busy }; rule.mainClock.advanceTimeBy(6000); shot("51-friends")
        tap("Add"); until { "casey" in f.state!!.asked }; until { !f.busy }; assertEquals("casey", asked.last().add)
        // A meal keeps whose it was when it's saved, and logging goes through the usual check.
        rule.mainClock.advanceTimeBy(6000)
        rule.onAllNodesWithText("Save")[1].performScrollTo().performClick(); until { m.keptIdeas.isNotEmpty() }; assertEquals("Dinner from sam", m.keptIdeas[0].name)
        rule.onAllNodesWithText("Log it")[1].performScrollTo().performClick(); until { m.overlay is Overlay.Review }; assertEquals("Ribeye steak", m.drafts.single().name); rule.runOnIdle { m.saveDrafts() }; until { m.state.foods.size == 1 }
        // Seen things don't come up again, and what's eaten can be sent on.
        rule.runOnIdle { m.go(Tab.TODAY) }; assertTrue(f.news.isEmpty()); rule.onAllNodesWithText("sam sent you", substring = true).assertCountEquals(0)
        val meal = m.state.foods[0].meal!!.label; rule.onNodeWithContentDescription("Send $meal to a friend").performScrollTo().performClick(); waitFor("Message, if you like"); shot("52-send"); rule.onNodeWithText("Send").assertIsNotEnabled()
        rule.onNodeWithText("sam").performClick(); rule.onNodeWithText("Message, if you like").performTextInput("fail"); rule.onNodeWithText("Send").performClick(); until { f.problem != null }; rule.onNodeWithText("aren't friends yet", substring = true).assertExists(); assertTrue(f.sending != null)
        rule.onNodeWithText("fail").performTextReplacement("Try it"); rule.onNodeWithText("Send").performClick(); until { f.sending == null }
        asked.last().let { r -> assertEquals(listOf("sam"), r.to); assertEquals("Try it", r.send!!.note); assertTrue(!r.send!!.recipe); assertEquals(460.0, r.send!!.idea.total.kcal, 0.01) }
        // Recipes have the same button.
        rule.mainClock.advanceTimeBy(6000); rule.runOnIdle { m.go(Tab.PLAN); m.planner.page = PlanPage.RECIPES; m.planner.text = "spaghetti" }; waitFor("Spaghetti with meat sauce"); tap("Spaghetti with meat sauce"); tap("Send"); until { f.sending != null }; assertTrue(f.sending!!.recipe)
        rule.runOnIdle { f.sending = null; f.askForTest = { throw LookupException(ServerClient.OLD_SERVER) }; m.go(Tab.FRIENDS) }; waitFor("needs its update")
    }

    @Test fun foodTimes() {
        val m = ready(); val zone = java.time.ZoneId.systemDefault()
        rule.runOnIdle { m.open(Food("Toast", "1 slice", Macros(80.0), source = "x")) }; rule.onNodeWithText("Eaten: now").assertExists(); tap("Add to diary"); until { m.state.foods.size == 1 }
        val at = m.state.foods[0].at!!; assertTrue(System.currentTimeMillis() - at < 60_000)
        // Changing the time of an entry keeps everything else, and a later edit keeps the time.
        rule.runOnIdle { m.edit(m.state.foods[0]); m.eatenAt = java.time.LocalTime.MIDNIGHT }; rule.onNodeWithText("Eaten: 12:00 AM").assertExists(); shot("37-time"); tap("Save"); until { m.state.foods[0].at != at }
        val midnight = java.time.LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli(); assertEquals(midnight, m.state.foods[0].at)
        rule.runOnIdle { m.edit(m.state.foods[0]) }; tap("Save"); rule.waitForIdle(); until { m.state.foods.size == 1 }; assertEquals(midnight, m.state.foods[0].at); assertEquals(midnight, m.lastAte)
        // Days filled in later get no made-up time.
        rule.runOnIdle { m.showDay(java.time.LocalDate.now().minusDays(1)); m.open(Food("Soup", "1 cup", Macros(100.0), source = "x")) }; tap("Add to diary"); until { m.state.foods.singleOrNull()?.name == "Soup" }; assertNull(m.state.foods[0].at)
        rule.runOnIdle { m.showDay(java.time.LocalDate.now()) }
        m.now = { midnight + 3_600_000 }; rule.runOnIdle { m.startFast(m.fastFromMeal!!) }; until { m.fast != null }; assertEquals(midnight, m.fast!!.start); assertNull(m.fastFromMeal)
    }

    @Test fun workouts() {
        val m = ready(); val t = m.training
        val noon = java.time.LocalDate.now().atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(); var clock = noon; m.now = { clock }
        rule.runOnIdle { m.go(Tab.ROUTINES) }; waitFor("Push day"); shot("38-routines")
        tap("Make my own routine"); rule.onNodeWithText("Name").performTextInput("My lift"); rule.onNodeWithText("Exercise").performTextInput("Deadlift"); rule.onNodeWithText("Sets").performScrollTo().performTextReplacement("2"); shot("39-editor"); tap("Save"); waitFor("My lift")
        assertEquals(listOf(Move("Deadlift", 2)), t.routines[0].moves)
        rule.runOnIdle { t.plan(t.routines[0], java.time.LocalDate.now().dayOfWeek.value); t.start(t.routines[0]) }; waitFor("Set 1 of 2")
        rule.onNodeWithText("Weight").performTextInput("200"); shot("40-workout"); tap("Set done"); waitFor("Skip the rest"); shot("41-rest")
        assertEquals(200 * LB, t.active!!.sets[0].weight, 0.01); assertEquals(t.active, Prefs(RuntimeEnvironment.getApplication()).workout)
        clock += 61_000; waitFor("Set 2 of 2"); rule.onNodeWithText("Last time: 10 reps with 200 lb").assertExists(); tap("Set done"); waitFor("All done")
        clock += 5 * 60_000; tap("Log workout"); until { m.state.exercises.size == 1 }
        m.state.exercises[0].let { assertEquals("My lift", it.name); assertEquals(6.0, it.minutes, 0.1); assertEquals(noon, it.at); assertEquals(Exercise.WEIGHTS.burned(it.minutes, 90.0), it.kcal, 0.1) }
        assertNull(t.active); assertEquals(2, Store(RuntimeEnvironment.getApplication()).workouts().single().sets.size)
        // A workout that was left open doesn't count the whole night.
        rule.runOnIdle { t.start(Workouts.starters[0]); t.doneSet(10, 0.0); clock += 9 * 3_600_000L; assertEquals(10.0, t.minutes(t.active!!), 0.1); t.drop() }
    }

    @Test fun watchAndScale() {
        val m = ready(); val today = java.time.LocalDate.now(); val zone = java.time.ZoneId.systemDefault()
        fun ms(d: java.time.LocalDate, h: Int, min: Int = 0) = d.atTime(h, min).atZone(zone).toInstant().toEpochMilli()
        val yesterday = today.minusDays(1)
        val run = WatchWorkout("a", ms(today, 7), ms(today, 7, 30), "Morning run", Exercise.RUN, 310.0)
        var news = HealthNews(listOf(run, run.copy(id = "b", kcal = null, start = run.start + 60_000), WatchWorkout("c", ms(today, 9), ms(today, 9, 40), "Weight training", Exercise.WEIGHTS, 150.0), WatchWorkout("d", ms(today, 18), ms(today, 18, 31), "Walking", Exercise.WALK, null)),
            listOf(ScaleWeight(ms(yesterday, 7), 89.0), ScaleWeight(ms(yesterday, 8), 88.6), ScaleWeight(ms(today, 6), 70.0)), 8412)
        m.health = object : HealthLink { override val status = HealthLink.Status.READY; override suspend fun allowed() = HealthConnect.PERMISSIONS; override suspend fun read(from: java.time.Instant) = news }
        // One was done with the app's own timer, and one typed in by hand.
        Store(RuntimeEnvironment.getApplication()).let { it.saveExercise(today, "Push day", 38.0, 120.0, ms(today, 9, 1)); it.saveExercise(today, "Walking", 30.0, 100.0) }
        rule.runOnIdle { m.healthAnswered(HealthConnect.PERMISSIONS) }; until { m.state.exercises.size == 3 && m.steps == 8412L }
        val got = m.state.exercises.associateBy { it.name }; assertEquals(310.0, got.getValue("Morning run").kcal, 0.01); assertEquals(150.0, got.getValue("Push day").kcal, 0.01); assertEquals("d", got.getValue("Walking").source)
        // The weight typed in today stays, and yesterday's last weigh-in is added.
        until { m.weights.size == 2 }; assertEquals(listOf(88.6, 90.0), m.weights.map { it.kg }); assertEquals(90.0, m.profile!!.weightKg, 0.01)
        rule.runOnIdle { m.go(Tab.EXERCISE) }; waitFor("8,412 steps"); shot("42-exercise"); rule.onNodeWithText("Read now").performScrollTo(); shot("43-devices")
        // Reading again adds nothing, and what was deleted stays gone.
        rule.runOnIdle { m.deleteExercise(m.state.exercises.first { it.name == "Morning run" }); m.deleteWeight(m.weights[0]) }; until { m.state.exercises.size == 2 && m.weights.size == 1 }
        news = news.copy(steps = 9000); rule.runOnIdle { m.syncHealth() }; until { m.steps == 9000L }; rule.waitForIdle(); assertEquals(2, m.state.exercises.size); assertEquals(1, m.weights.size)
        rule.runOnIdle { m.showHealthUse = true }; waitFor("never writes"); rule.onAllNodesWithText("Privacy policy").onLast().assertExists()
    }

    @Test fun fasting() {
        val app = RuntimeEnvironment.getApplication() as Application
        val zone = java.time.ZoneId.systemDefault(); val hour = 3_600_000L
        val m = AppModel(app)
        var now = java.time.LocalDate.now().atTime(20, 0).atZone(zone).toInstant().toEpochMilli(); m.now = { now }
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        fun until(ok: () -> Boolean) = rule.waitUntil(5000) { rule.waitForIdle(); ok() }
        fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()
        tap("Fasting"); tap("18:6"); assertEquals(18, m.fastHours); tap("16:8")
        shot("24-fasting-off")
        tap("Start fasting"); until { m.fast != null }
        // Forgot to start it: the time is moved back, and a clock time later than now means yesterday.
        rule.runOnIdle { m.moveFast(m.fast!!, java.time.LocalTime.of(19, 30), false) }; until { m.fast!!.start == now - hour / 2 }
        rule.runOnIdle { m.moveFast(m.fast!!, java.time.LocalTime.of(21, 0), false) }; until { m.fast!!.start == now - 23 * hour }
        rule.runOnIdle { m.moveFast(m.fast!!, java.time.LocalTime.of(19, 0), false) }; until { m.fast!!.start == now - hour }
        now += 10 * hour; rule.runOnIdle { m.refresh() }; rule.runOnIdle { m.go(Tab.QUICK) }; rule.waitForIdle(); rule.runOnIdle { m.go(Tab.FASTING) }
        rule.waitForIdle(); rule.onNodeWithText("11 h 0 min").assertExists(); rule.onNodeWithText("5 h 0 min to go").assertExists()
        rule.onNodeWithText("Change").performScrollTo().performClick(); rule.onNodeWithText("When did it start?").assertExists(); shot("25-fasting-time"); rule.onNodeWithText("Cancel").performClick()
        shot("25-fasting")
        // Black coffee doesn't end it, and food asks.
        rule.runOnIdle { m.quickAdd(QuickItem("Coffee", listOf(Food("Coffee", "1 cup", Macros(2.0), source = "x")))) }; until { m.added != null }; assertEquals(false, m.brokeFast)
        rule.runOnIdle { m.go(Tab.TODAY); m.quickAdd(QuickItem("Egg", listOf(Food("Egg", "1 egg", Macros(78.0), source = "x")))) }
        waitFor("Did that end your fast?"); shot("26-broke-fast")
        tap("End my fast"); until { m.fast == null && m.fasts.size == 1 }; assertEquals(11.0, m.fasts[0].hours(now), 0.01)
        rule.runOnIdle { m.go(Tab.FASTING) }; rule.onNodeWithText("Eating until", substring = true).assertExists()
        shot("27-fasts")
        // Fasts can't overlap, and they survive a restart.
        rule.runOnIdle { now += 9 * hour; m.startFast() }; until { m.fast != null }; val start = m.fast!!.start
        rule.runOnIdle { m.moveFast(m.fast!!, java.time.LocalTime.of(5, 0), false) }; rule.waitForIdle(); assertEquals(start, m.fast!!.start)
        AppModel(app).let { again -> until { again.fasts.size == 2 && again.fast != null } }
        rule.runOnIdle { m.deleteFast(m.fast!!) }; until { m.fast == null }
    }

    @Test fun goalFollowsTheLog() {
        val app = RuntimeEnvironment.getApplication() as Application
        val store = Store(app); val today = java.time.LocalDate.now()
        val me = Profile(Sex.MALE, 40, 178.0, 90.0, 80.0, com.macrotrack.core.Activity.LIGHT, 0.45)
        Prefs(app).profile = me
        val formula = GoalCalculator.plan(me)
        // Eating what should lose weight, but not losing any.
        for (i in 0..28) { store.saveWeight(today.minusDays(i.toLong()), 90.0 + if (i % 2 == 0) 0.3 else -0.3); if (i > 0) store.saveFood(today.minusDays(i.toLong()), Food("Food", "1", Macros(2150.0, 200.0, 70.0, 130.0), source = "x")) }
        store.saveExercise(today.minusDays(1), "Walking", 30.0, 150.0)
        val m = AppModel(app)
        rule.setContent { MacroTheme(m.accent, m.brightness) { App(m) } }
        waitFor("A better calorie goal for you")
        shot("22-advice")
        val offered = m.advice!!.second.target.kcal
        assertTrue(offered < formula.target.kcal - 150); assertEquals(formula.target.kcal, m.target!!.kcal, 1.0)
        rule.onNodeWithText("Use ", substring = true).performScrollTo().performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); m.usesMeasured }
        assertEquals(offered, m.target!!.kcal, 1.0); assertNull(m.advice)
        rule.runOnIdle { m.message = null; m.go(Tab.WEIGHT) }
        rule.onNodeWithText("2150 cal eaten, 150 burned").performScrollTo()
        shot("23-days")
        assertEquals(offered, AppModel(app).target!!.kcal, 1.0)
        rule.runOnIdle { m.forgetMeasured() }; assertEquals(formula.target.kcal, m.target!!.kcal, 1.0)
    }

    @Test fun oldDiaryIsKept() {
        val app = RuntimeEnvironment.getApplication() as Application
        val today = java.time.LocalDate.now()
        app.openOrCreateDatabase("macrotrack.db", 0, null).use { db ->
            db.execSQL("CREATE TABLE food(id INTEGER PRIMARY KEY, day INTEGER NOT NULL, name TEXT NOT NULL, serving TEXT NOT NULL, quantity REAL NOT NULL, kcal REAL NOT NULL, carbs REAL NOT NULL, fat REAL NOT NULL, protein REAL NOT NULL, source TEXT NOT NULL)")
            db.execSQL("CREATE TABLE exercise(id INTEGER PRIMARY KEY, day INTEGER NOT NULL, name TEXT NOT NULL, minutes REAL NOT NULL, kcal REAL NOT NULL)")
            db.execSQL("CREATE TABLE weight(day INTEGER PRIMARY KEY, kg REAL NOT NULL)")
            db.execSQL("INSERT INTO food VALUES(1,${today.toEpochDay()},'Old toast','1 slice',1,80,15,1,3,'USDA')"); db.version = 1
        }
        val store = Store(app)
        store.saveExercise(today, "Walk", 10.0, 50.0, 5L, "x"); assertEquals(5L, store.exercises(today, today).single().at); assertNull(store.foods(today).single().at)
        assertEquals("Old toast" to null, store.foods(today).single().let { it.name to it.meal })
        store.saveFood(today, Food("New", "1", Macros(1.0), source = "x"), meal = Meal.LUNCH); assertEquals(Meal.LUNCH, store.foods(today).last().meal)
        store.saveFood(today, Food("New 2", "1", Macros(1.0), source = "x"), store.foods(today).last().id); assertEquals(Meal.LUNCH, store.foods(today).last().meal)
    }

    @Test fun colorsAreReadable() {
        fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Float {
            val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (hi + .05f) / (lo + .05f)
        }
        for (a in Accent.entries) for (dark in listOf(false, true)) scheme(a, dark).run {
            val pairs = listOf(primary to surface, primary to surfaceContainerHigh, onPrimary to primary, onPrimaryContainer to primaryContainer, onSurface to surface,
                onSurfaceVariant to surface, onSurfaceVariant to surfaceContainer, onSurfaceVariant to surfaceContainerHighest, error to surface, inversePrimary to inverseSurface)
            pairs.forEachIndexed { i, (x, y) -> assertTrue("$a dark=$dark pair $i is ${contrast(x, y)}", contrast(x, y) >= 4.5f) }
            for (n in listOf(NutrientColors.carbs, NutrientColors.fat, NutrientColors.protein)) assertTrue("$a $dark $n", contrast(n, surface) >= 2f)
        }
    }

    @Test fun shortBarcodes() {
        assertEquals("042100005264", expandUpcE("04252614"))
        assertEquals("012345678905", expandUpcE("012345678905"))
    }
}
