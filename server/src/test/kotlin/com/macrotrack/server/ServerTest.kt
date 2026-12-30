package com.macrotrack.server

import com.macrotrack.core.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import java.io.File
import java.time.LocalDate
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** The app's client talking to the real server, with only Gemini faked. */
class ServerTest {
    /** The AI is unloaded once it's idle, never during a question, and the next question works as usual. */
    @Test fun idleAi() {
        val paths = java.util.concurrent.CopyOnWriteArrayList<String>(); val answering = java.util.concurrent.atomic.AtomicBoolean()
        val home = MockWebServer().apply {
            dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    if (request.method == "GET") return MockResponse().setBody("""{"data":[{"id":"macrotrack","status":{"value":"unloaded"}}]}""")
                    assertTrue("\"model\":\"macrotrack\"" in body)
                    if (request.path!!.startsWith("/models/unload")) { assertFalse(answering.get()); paths += "unload" }
                    else { answering.set(true); paths += "ask"; Thread.sleep(700); answering.set(false) }
                    return MockResponse().setBody("""{"choices":[{"message":{"content":"{}"}}]}""")
                }
            }; start()
        }
        val ai = LocalAi(OkHttpClient(), home.url("/v1/").toString()); assertEquals(false, ai.loaded())
        ai.unloadAfter(300, java.util.concurrent.TimeUnit.MILLISECONDS)
        ai.ask("a", emptyList(), kotlinx.serialization.json.JsonObject(emptyMap())); Thread.sleep(900); ai.ask("b", emptyList(), kotlinx.serialization.json.JsonObject(emptyMap())); Thread.sleep(900)
        assertEquals(listOf("ask", "unload", "ask", "unload"), paths.toList()); home.shutdown()
    }

    private val google = MockWebServer().apply { start() }
    private val folder = createTempDirectory().toFile()
    private val identity = Identity(folder)
    private var now = 0L
    private val accounts = Accounts(folder) { now }.apply { save("Alex", "correct horse") }
    private val gemini = GeminiClient(OkHttpClient(), "g-test", base = google.url("/").toString().trimEnd('/'))
    private val web = MockWebServer().apply { start() }
    private val site = web.url("/").toString().trimEnd('/')
    private var day = LocalDate.of(2027, 1, 1)
    private val menus = Menus(folder, OkHttpClient(), gemini, null, site, "$site/list.csv", { day }, 0, homeNetwork = true)
    private val server = Server(gemini, accounts, 4, identity, 0, menus, Friends(folder, { accounts.users().keys }) { now }).apply { start() }
    private val at = "localhost:${server.port}"

    /** Stands in for the trusted certificate that the reverse proxy provides. */
    private val trusting = run {
        val store = java.security.KeyStore.getInstance("PKCS12").apply { load(null); setCertificateEntry("s", identity.certificate) }
        val trust = javax.net.ssl.TrustManagerFactory.getInstance("PKIX").apply { init(store) }.trustManagers.first() as javax.net.ssl.X509TrustManager
        val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        OkHttpClient.Builder().sslSocketFactory(tls.socketFactory, trust).hostnameVerifier { _, _ -> true }.build()
    }
    private fun login(password: String = "correct horse", user: String = "alex") = ServerClient.login(trusting, "https://$at/", user, password)
    private fun client(token: String) = ServerClient(trusting, { at }, { token })
    private fun answer(name: String) = MockResponse().setBody(buildJsonObject {
        putJsonArray("candidates") { addJsonObject { put("finishReason", "STOP"); putJsonObject("content") { putJsonArray("parts") { addJsonObject {
            put("text", """{"foods":[{"name":"$name","serving":"1","note":"","quantity":1,"kcal":500,"carbs_g":40,"fat_g":15,"protein_g":45}]}""") } } } } }
    }.toString())

    @AfterTest fun close() { server.stop(); google.shutdown(); web.shutdown(); folder.deleteRecursively() }

    @Test fun answersEveryKindOfRequest() {
        listOf("Eggs", "Soup", "Bowl", "Wrap").forEach { google.enqueue(answer(it)) }
        val c = client(login().token)
        assertEquals("Eggs", c.describeMeal("eggs", listOf("UEhPVE8=")).single().name)
        assertEquals("Soup", c.readPhoto("QUJD").single().name)
        assertEquals(45.0, c.restaurant("Chipotle", Macros(600.0, 50.0, 20.0, 40.0), web = true).single().perServing.protein)
        assertEquals("Wrap", c.product("Olé Xtreme").single().name)
        assertTrue("UEhPVE8=" in google.takeRequest().body.readUtf8())
        val label = google.takeRequest()
        assertEquals("g-test", label.getHeader("x-goog-api-key"))
        assertTrue("QUJD" in label.body.readUtf8())
        assertTrue("googleSearch" in google.takeRequest().body.readUtf8())
        // The fifth request is over the limit of four.
        assertTrue("limit" in assertFailsWith<LookupException> { c.describeMeal("more") }.message!!)
        assertEquals(4, google.requestCount)
    }

    @Test fun friends() {
        accounts.save("sam", "battery staple"); accounts.save("samantha", "battery staple")
        val alex = client(login().token); val sam = client(login("battery staple", "sam").token); val third = client(login("battery staple", "samantha").token)
        assertEquals(FriendsState(), alex.friends(FriendsRequest()))
        assertEquals(listOf("sam", "samantha"), alex.friends(FriendsRequest(find = " SAM")).found); assertTrue(alex.friends(FriendsRequest(find = "s")).found.isEmpty()); assertTrue(sam.friends(FriendsRequest(find = "sam")).found == listOf("samantha"))
        val dinner = Shared(PlanIdea("Dinner", listOf(Food("Steak", "6 oz", Macros(400.0, 0.0, 25.0, 45.0), 1.5, "USDA"))), recipe = false, note = "Try this", from = "somebody else", id = 7)

        // Nothing goes to someone who hasn't said yes, and asking twice doesn't say yes for them.
        alex.friends(FriendsRequest(add = "Sam")); assertEquals(listOf("sam"), alex.friends(FriendsRequest(add = "sam")).asked)
        assertTrue("aren't friends" in assertFailsWith<LookupException> { alex.friends(FriendsRequest(send = dinner, to = listOf("sam"))) }.message!!)
        assertEquals(listOf("alex"), sam.friends(FriendsRequest()).requests)
        assertEquals(listOf("alex"), sam.friends(FriendsRequest(add = "alex")).friends); assertEquals(listOf("sam"), alex.friends(FriendsRequest()).friends)

        now = 5000; alex.friends(FriendsRequest(send = dinner, to = listOf("sam")))
        val got = sam.friends(FriendsRequest()).inbox.single(); assertEquals("alex", got.from); assertEquals(5000, got.at); assertNotEquals(7, got.id); assertEquals("Dinner from alex", got.title); assertEquals(600.0, got.idea.total.kcal); assertEquals("Try this", got.note)
        assertTrue(alex.friends(FriendsRequest()).inbox.isEmpty()); assertTrue(third.friends(FriendsRequest()).inbox.isEmpty())
        // One person can't delete what another was sent, and all or none of the people get it.
        third.friends(FriendsRequest(delete = got.id)); assertEquals(1, sam.friends(FriendsRequest()).inbox.size)
        assertFailsWith<LookupException> { alex.friends(FriendsRequest(send = dinner, to = listOf("sam", "samantha"))) }; assertEquals(1, sam.friends(FriendsRequest()).inbox.size)
        // Links that aren't web pages are left out, and long texts are cut.
        fun page(link: String, image: String) = PlanIdea("Pie", dinner.idea.foods, page = WebPage(link, "Site", image, ingredients = listOf("flour")))
        alex.friends(FriendsRequest(send = Shared(page("https://a.example/pie", "file:///etc/passwd"), note = "x".repeat(900)), to = listOf("sam"))); alex.friends(FriendsRequest(send = Shared(page("javascript:alert(1)", "")), to = listOf("sam")))
        sam.friends(FriendsRequest()).inbox.let { l -> assertEquals(3, l.size); assertNull(l[0].idea.page); assertEquals("https://a.example/pie", l[1].idea.page!!.link); assertNull(l[1].idea.page!!.image); assertEquals(300, l[1].note.length); assertEquals(3, l.map { it.id }.toSet().size) }
        assertEquals(2, sam.friends(FriendsRequest(delete = got.id)).inbox.size)
        repeat(60) { alex.friends(FriendsRequest(send = dinner, to = listOf("sam"))) }; assertEquals(Friends.MAX_INBOX, sam.friends(FriendsRequest()).inbox.size)

        // Either one can end it. A deleted account takes its friends and messages along.
        assertTrue(sam.friends(FriendsRequest(remove = "alex")).friends.isEmpty()); assertFailsWith<LookupException> { alex.friends(FriendsRequest(send = dinner, to = listOf("sam"))) }
        sam.friends(FriendsRequest(add = "alex")); alex.friends(FriendsRequest(add = "sam")); accounts.remove("sam"); assertTrue(alex.friends(FriendsRequest()).friends.isEmpty())
        accounts.save("sam", "someone new here"); assertEquals(FriendsState(), client(login("someone new here", "sam").token).friends(FriendsRequest()))
        assertFailsWith<LookupException> { alex.friends(FriendsRequest(add = "nobody")) }; assertFailsWith<LookupException> { alex.friends(FriendsRequest(add = "alex")) }; assertFailsWith<LookupException> { client("wrong").friends(FriendsRequest()) }
        assertEquals(0, google.requestCount)
    }

    @Test fun ownAiGoesFirst() {
        val home = MockWebServer().apply { start() }
        val g = GeminiClient(OkHttpClient(), "g-test", base = google.url("/").toString().trimEnd('/'), local = LocalAi(OkHttpClient(), home.url("/v1/").toString()))
        fun local(foods: String) = home.enqueue(MockResponse().setBody(buildJsonObject {
            putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", """{"foods":[$foods]}""") } } }
        }.toString()))
        fun food(said: String, label: Boolean, kcal: Int, c: Int, f: Double, p: Int) =
            """{"said":"$said","name":"$said","has_label":$label,"serving":"1","quantity":1,"kcal":$kcal,"carbs_g":$c,"fat_g":$f,"protein_g":$p}"""
        // A high-fiber wrap has fewer calories than its carbs suggest, and is still right. Eggs come from the food list, and photos stay at home.
        val wrap = food("this wrap", true, 60, 13, 1.5, 4)
        local(food("2 eggs", false, 0, 0, 0.0, 0) + "," + wrap + "," + food("3 links", true, 90, 0, 5.0, 10))
        g.describeMeal("2 eggs this wrap and 3 links", listOf("QUJD")).let { r ->
            assertEquals(listOf("this wrap", "3 links"), r.take(2).map { it.name }); assertEquals(3, r.size)
            assertEquals(2.0, r[2].quantity); assertTrue(r[2].perServing.protein in 5.0..8.0)
        }
        home.takeRequest().let { r -> assertEquals("/v1/chat/completions", r.path); val b = r.body.readUtf8(); assertTrue("data:image/jpeg;base64,QUJD" in b && "json_schema" in b) }
        assertEquals(0, google.requestCount)
        // Gemini only hears about the food without a label.
        local(wrap + "," + food("a Skyline cheese coney", false, 0, 0, 0.0, 0)); local(""); google.enqueue(answer("Coney"))
        assertEquals(listOf("this wrap", "Coney"), g.describeMeal("this wrap and a Skyline cheese coney", listOf("QUJD")).map { it.name })
        assertTrue("QUJD" !in google.takeRequest().body.readUtf8())
        // Misread numbers, no label or an error: Gemini looks at the photo.
        local(food("Misread", true, 310, 24, 15.0, 2)); google.enqueue(answer("Label")); assertEquals("Label", g.readPhoto("QUJD").single().name)
        repeat(2) { local("") }; google.enqueue(answer("Eggs")); assertEquals("Eggs", g.readPhoto("QUJD").single().name)
        home.enqueue(MockResponse().setResponseCode(503)); google.enqueue(answer("Soup")); assertEquals("Soup", g.readPhoto("QUJD").single().name)
        // Gemini gets a typed meal the home AI makes nothing of. When it fails too, the home AI's estimate is better than nothing.
        local(""); google.enqueue(answer("Bowl")); assertEquals("Bowl", g.describeMeal("a bowl").single().name)
        repeat(2) { google.enqueue(MockResponse().setResponseCode(429)) }; local(""); local(wrap); assertTrue("Rough" in g.describeMeal("a wrap").single().note!!)
        assertTrue(!g.checkLocalWith(home))
        google.enqueue(answer("Toast")); assertEquals("Toast", g.readPhoto("QUJD").single().name)
    }
    @Test fun mealsStayAtHome() {
        val home = MockWebServer().apply { start() }
        fun local(vararg items: String) = home.enqueue(MockResponse().setBody(buildJsonObject {
            putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", """{"foods":[${items.joinToString()}]}""") } } }
        }.toString()))
        fun item(kind: String, brand: String, food: String, amount: Double = 1.0, unit: String = "each") = """{"kind":"$kind","brand":"$brand","food":"$food","amount":$amount,"unit":"$unit"}"""
        fun sausage(n: String, kcal: Double) = Food(n, "3 links (59 g)", Macros(kcal, 0.0, 5.0, 10.0), source = "Open Food Facts")
        fun client(key: String) = GeminiClient(OkHttpClient(), key, base = google.url("/").toString().trimEnd('/'), local = LocalAi(OkHttpClient(), home.url("/").toString()), products = { q ->
            when { "Jones" in q || "jone" in q -> listOf(sausage("Jones Dairy Farm Chicken Sausage", 90.0)); "beer" in q -> listOf(Food("Bud Light Lime Beer", "100 g", Macros(), source = "Open Food Facts")); "Bud" in q -> listOf(Food("Bud Light", "1 portion (12 fl oz)", Macros(110.0, 7.0, 0.0, 1.0), source = "Open Food Facts"))
                "argarita" in q -> listOf(Food("Pizza Margarita", "1 pizza (274 g)", Macros(740.0, 84.0, 27.0, 35.0), source = "Open Food Facts")); else -> emptyList() }
        }).apply { dishes = { place, dish -> if ("Skyline" in place) LocalFoods.matching(LocalFoods.restaurant("Skyline"), dish) else emptyList() } }
        val g = client("g-test")
        // Numbers come from the lists, whatever the model may think it knows. A lost brand is put back.
        local(item("everyday", "", "scrambled eggs", 2.0), item("everyday", "", "chicken sausages", 3.0))
        g.describeMeal("I had two scrambled eggs and three Jones Dairy Farms chicken sausages").let { r -> assertEquals(2, r.size); assertEquals(90.0, r[1].total.kcal, 0.1); assertEquals("Jones Dairy Farm Chicken Sausage", r[1].name) }
        // Sizes nobody asked for aren't picked, and butter isn't forgotten.
        local(item("restaurant", "Skyline", "3-way"), item("restaurant", "Skyline", "cheese coney", 2.0)); assertEquals(listOf("3-Way-regular", "Cheese Coney"), g.describeMeal("Skyline 3-way and two cheese coneys").map { it.name })
        local(item("everyday", "", "baked potato")); assertEquals(2, g.describeMeal("a baked potato with butter").size)
        // One food's brand doesn't rub off on another, and a margarita isn't a pizza.
        local(item("restaurant", "Bud Light", "pepperoni pizza", 2.0, "slice"), item("restaurant", "Bud Light", "beer")); g.describeMeal("two slices of pepperoni pizza and a bud light").let { r -> assertTrue("Pizza" in r[0].name); assertEquals("Bud Light", r[1].name) }
        local(item("packaged", "Margarita", "margaritas", 2.0)); assertEquals("Margarita", g.describeMeal("two margaritas").single().name)
        assertEquals(0, google.requestCount)
        // Gemini gets only what nothing else knows, or everything when a claim went missing.
        local(item("everyday", "", "egg", 2.0), item("restaurant", "Nowhere Grill", "house special")); google.enqueue(answer("Special"))
        assertEquals(2, g.describeMeal("two eggs and the house special at Nowhere Grill").size); google.takeRequest().body.readUtf8().let { assertTrue("house special" in it && "2 egg" !in it) }
        local(item("everyday", "", "tortilla")); google.enqueue(answer("Zero")); assertEquals("Zero", g.describeMeal("a zero carb tortilla").single().name)
        assertEquals(2, google.requestCount)
        // It works without a Gemini key, and says so when that's a problem.
        local(item("everyday", "", "banana")); assertEquals(1, client("").describeMeal("a banana").size)
        local(""); home.enqueue(MockResponse().setResponseCode(500)); assertTrue("no Gemini key" in assertFailsWith<LookupException> { client("").describeMeal("mystery") }.message!!)
        // Just started: it waits rather than giving up.
        home.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Loading model"}}""")); local(item("everyday", "", "banana")); assertEquals(1, g.describeMeal("a banana").size)
        assertEquals(2, google.requestCount); home.shutdown()
    }
    private fun GeminiClient.checkLocalWith(home: MockWebServer): Boolean { home.shutdown(); return checkLocal()!!.first }

    @Test fun mealIdeas() {
        val answer = """{"ideas":[{"name":"Chicken bowl","ingredients":[{"food":"chicken breast","amount":5,"unit":"oz"},{"food":"white rice","amount":1,"unit":"cup"}],"steps":["Cook."]}]}"""
        fun gemini(text: String) = google.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("candidates") { addJsonObject { put("finishReason", "STOP"); putJsonObject("content") { putJsonArray("parts") { addJsonObject { put("text", text) } } } } } }.toString()))
        gemini(answer)
        client(login().token).plan(PlanRequest("chicken", "southern", "rice")).single().let { assertEquals("Chicken bowl", it.name); assertEquals(2, it.foods.size); assertTrue(it.total.kcal in 350.0..550.0) }
        assertTrue("southern" in google.takeRequest().body.readUtf8())
        // An AI at home goes first, and Gemini steps in when its ideas are unusable.
        val home = MockWebServer().apply { start() }
        val g = GeminiClient(OkHttpClient(), "g-test", base = google.url("/").toString().trimEnd('/'), local = LocalAi(OkHttpClient(), home.url("/v1/").toString()))
        fun local(text: String) = home.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", text) } } } }.toString()))
        val before = google.requestCount
        local(answer); assertEquals(1, g.plan(PlanRequest("chicken")).size); assertEquals(before, google.requestCount)
        local("""{"ideas":[]}"""); gemini(answer); assertEquals(1, g.plan(PlanRequest("chicken")).size); assertEquals(before + 1, google.requestCount)
        home.shutdown()
    }

    @Test fun savedMenusNeedNoGemini() {
        val c = client(login().token)
        repeat(6) { assertTrue(c.restaurant("Chipotle", Macros(), web = false).size > 40) }
        assertEquals(0, c.restaurant("Joe's Corner Cafe", Macros(), web = false).size)
        assertEquals(0, google.requestCount)
    }

    @Test fun recipes() {
        google.enqueue(answer("not a recipe"))
        assertEquals(0, client(login().token).recipe("hello").size)
        assertTrue("servings_stated" in google.takeRequest().body.readUtf8())
    }

    @Test fun refusesStrangers() {
        assertTrue("isn't right" in assertFailsWith<LookupException> { login("wrong password") }.message!!)
        assertFailsWith<LookupException> { login(user = "nobody") }
        for (t in listOf("", "made-up")) assertFailsWith<LookupException> { client(t).describeMeal("eggs") }
        assertEquals(0, google.requestCount)
        // Without a trusted certificate the password is never sent.
        assertTrue("certificate" in assertFailsWith<LookupException> { ServerClient.login(OkHttpClient(), at, "alex", "correct horse") }.message!!)
    }

    @Test fun signInsEnd() {
        repeat(4) { google.enqueue(answer("Eggs")) }
        val a = login().token; val b = login().token
        client(a).logout()
        assertFailsWith<LookupException> { client(a).describeMeal("eggs") }
        assertEquals(1, client(b).describeMeal("eggs").size)
        // Signing in survives a restart, but not a new password.
        assertEquals("alex", Accounts(folder).userFor(b))
        Accounts(folder).save("alex", "another password")
        assertFailsWith<LookupException> { client(b).describeMeal("eggs") }
        assertFailsWith<LookupException> { login() }
        val c = login("another password").token
        assertTrue(Accounts(folder).remove("ALEX"))
        assertFailsWith<LookupException> { client(c).describeMeal("eggs") }
    }

    @Test fun slowsGuessing() {
        repeat(Accounts.MAX_FAILURES) { assertNull(accounts.login("alex", "guess $it")) }
        assertTrue("15 minutes" in assertFailsWith<LookupException> { login() }.message!!)
        now += Accounts.WINDOW + 1
        assertNotNull(login().token)
    }

    @Test fun storesNoSecrets() {
        val token = login().token
        val files = folder.listFiles()!!.filter { it.name.endsWith(".json") }.joinToString { it.readText() }
        assertTrue("alex" in files && "correct horse" !in files && token !in files)
        assertFailsWith<IllegalArgumentException> { accounts.save("sam", "short") }
        assertFailsWith<IllegalArgumentException> { accounts.save("not ok!", "long enough password") }
    }

    @Test fun reportsProblems() {
        google.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val c = client(login().token)
        assertTrue("Gemini API key" in assertFailsWith<LookupException> { c.describeMeal("eggs") }.message!!)
        server.stop()
        assertFailsWith<ServerDownException> { c.describeMeal("eggs") }
        assertFailsWith<ServerDownException> { login() }
    }

    private fun menuAnswer(vararg names: String, kcal: Int = 500) = MockResponse().setBody(buildJsonObject {
        putJsonArray("candidates") { addJsonObject { put("finishReason", "STOP"); putJsonObject("content") { putJsonArray("parts") { addJsonObject {
            put("text", names.joinToString(",", "{\"foods\":[", "]}") { """{"name":"$it","serving":"1 plate","note":"Estimate","quantity":1,"kcal":$kcal,"carbs_g":40,"fat_g":15,"protein_g":45}""" }) } } } } }
    }.toString())
    private fun page(vararg dishes: String) = dishes.joinToString("") { "<li>$it \$12.95</li>" } + "<li>Soda $2</li>".repeat(10)

    /** The web as the daily check sees it. A path that isn't here answers 403. */
    private val pages = HashMap<String, Any>()
    private fun serve() { web.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = when (val p = request.requestUrl!!.let { u -> pages["${u.encodedPath}?${u.queryParameter("q")}"] ?: pages[u.encodedPath] }) {
            is String -> MockResponse().setBody(p); is ByteArray -> MockResponse().setHeader("Content-Type", "image/jpeg").setBody(okio.Buffer().write(p)); else -> MockResponse().setResponseCode(403)
        }
    } }
    private fun follow(vararg links: Pair<String, String>) = File(folder, "menu-links.json").writeText(links.joinToString(",", "{", "}") { "\"${it.first}\":\"$site${it.second}\"" })
    private fun rows(vararg extra: String) = "chain,item,calories,protein_g,carbs_g,fat_g,source\n" + (1..1200).joinToString("\n") { "Test Grill,\"Dish $it, large\",500,45,40,15,official" } + extra.joinToString("") { "\n$it" }

    @Test fun localMenus() {
        serve(); follow("Pinchers" to "/menu", "Shut Cafe" to "/none")
        pages["/menu"] = page("Grouper", "Shrimp", "Crab cakes")
        google.enqueue(menuAnswer("Grouper", "Shrimp", "Crab cakes"))
        menus.check()
        val c = client(login().token)
        assertEquals(listOf("Grouper", "Shrimp", "Crab cakes"), c.restaurant("pinchers bonita springs", Macros(), false).map { it.name })
        assertEquals(3, c.restaurant("Pitchers", Macros(), false).size)
        assertTrue("estimate" in c.restaurant("Pinchers", Macros(), false).first().note!!)
        assertTrue("403" in menus.state.places["Shut Cafe"]!!.problem!!)
        // What failed is tried again, and nothing else.
        pages["/none"] = page("Soup", "Pie", "Stew"); google.enqueue(menuAnswer("Soup", "Pie", "Stew")); val asked = web.requestCount; menus.retry()
        assertNull(menus.state.places["Shut Cafe"]!!.problem); assertTrue(web.requestCount <= asked + 2)
        menus.retry(); assertEquals(2, google.requestCount); follow("Pinchers" to "/menu")
        // A new price or an unchanged page isn't read again.
        day = day.plusDays(1); pages["/menu"] = (pages["/menu"] as String).replace("12.95", "13.95"); menus.check()
        assertEquals(2, google.requestCount)
        // A new dish is, and the old ones keep their numbers.
        day = day.plusDays(1); pages["/menu"] = page("Grouper", "Shrimp", "Crab cakes", "Snapper"); google.enqueue(menuAnswer("Grouper", "Shrimp", "Crab cakes", "Snapper", kcal = 480)); menus.check()
        val now = c.restaurant("Pinchers", Macros(), false)
        assertEquals(listOf(500.0, 500.0, 500.0, 480.0), now.map { it.perServing.kcal })
        assertEquals(listOf("Snapper"), now.filter { "New on the menu" in it.note!! }.map { it.name })
        // A bad reading, a broken page and a restart all keep the last menu.
        day = day.plusDays(1); pages["/menu"] = page("Something", "Else"); google.enqueue(menuAnswer("Else")); menus.check()
        day = day.plusDays(1); pages.remove("/menu"); menus.check()
        assertEquals(4, Menus(folder, OkHttpClient(), gemini).restaurant("Pinchers", Macros()).size)
        day = day.plusDays(60)
        assertTrue(menus.restaurant("Pinchers", Macros()).none { "New" in it.note!! })
    }

    @Test fun pictureMenus() {
        serve(); follow("El Nopal" to "/full")
        pages["/full"] = """<img src="/logo.png"><img class="a" src="/a.jpg"><img src="/small.jpg">"""
        pages["/a.jpg"] = ByteArray(50_000) { 1 }; pages["/small.jpg"] = ByteArray(500)
        File(folder, "menus/Valle Escondido").mkdirs(); File(folder, "menus/Valle Escondido/1.jpg").writeBytes(ByteArray(900) { 2 })
        repeat(2) { google.enqueue(menuAnswer("Pollo", "Tacos", "Birria")) }
        menus.check()
        assertEquals(3, menus.restaurant("el napal", Macros()).size)
        // What was read comes first, and the bundled menu fills in the rest.
        menus.restaurant("Valle Escondido Harrison", Macros()).let { r -> assertEquals(listOf("Pollo", "Tacos", "Birria"), r.take(3).map { it.name }); assertTrue(r.size > 200) }
        repeat(2) { assertEquals(1, Regex("inlineData").findAll(google.takeRequest().body.readUtf8()).count()) }
        menus.check(); assertEquals(2, google.requestCount)
    }

    @Test fun refusedSites() {
        serve(); follow("Corner Trattoria" to "/refused", "Valle Escondido" to "/refused")
        fun items(vararg n: String) = """<a href="/oh/cincinnati/9-seafood-shack/menu/">food</a><script type="application/ld+json">{"@type":"Menu","hasMenuItem":[${n.joinToString(",") { "{\"@type\":\"MenuItem\",\"name\":\"$it\",\"description\":\"with rice\"}" }}]}</script>"""
        pages["/oh/cincinnati/-/"] = """<a href="/oh/cincinnati/7-corner/menu/">Corner</a><a href="/oh/cincinnati/8-corner-trattoria-italian/menu/">Corner Trattoria</a>"""
        pages["/oh/cincinnati/8-corner-trattoria-italian/menu/"] = items("Lasagna", "Ziti", "Piccata", "Ravioli", "Gnocchi", "Risotto", "Tiramisu", "Calamari")
        google.enqueue(menuAnswer("Lasagna", "Ziti", "Piccata"))
        val m = Menus(folder, OkHttpClient(), gemini, null, site, "$site/list.csv", { day }, 0, homeNetwork = true, listingsAt = site)
        m.check(); assertEquals(1, google.requestCount)
        val found = m.restaurant("corner trattoria", Macros()); assertEquals(3, found.size)
        assertTrue("so this is the copy on" in m.lookedUp("corner trattoria", found)!!.problem!!)
        // The next check reads the same copy without asking an AI again. A menu that comes with the app isn't replaced.
        m.retry(); assertEquals(1, google.requestCount); assertEquals(3, m.restaurant("corner trattoria", Macros()).size)
        val valle = m.restaurant("valle escondido", Macros()); assertTrue(valle.size > 240); assertTrue("403" in m.lookedUp("valle escondido", valle)!!.problem!!)
    }

    @Test fun accountPage() {
        val admin = Admin(folder, accounts, 0) { now }.apply { start() }; val home = "http://127.0.0.1:${admin.port}"
        val http = OkHttpClient.Builder().followRedirects(false).build(); var cookie = ""
        fun call(path: String, form: Map<String, String>? = null, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
            val r = okhttp3.Request.Builder().url(home + path).header("Cookie", cookie)
            if (form != null) r.header("Origin", home).post(okhttp3.FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build())
            headers.forEach { (k, v) -> r.header(k, v) }
            return http.newCall(r.build()).execute().use { a -> a.header("Set-Cookie")?.let { cookie = it.substringBefore(';'); assertTrue("HttpOnly" in it && "SameSite=Strict" in it) }; a.code to a.body!!.string() }
        }
        val code = File(folder, "admin-code").readText(); assertEquals(10, code.length)
        call("/").let { (s, t) -> assertEquals(200, s); assertTrue("Setup code" in t); assertFalse(code in t); assertFalse("alex" in t) }
        // Not without the code, a real password, or from outside.
        assertEquals(400, call("/setup", mapOf("code" to "WRONG", "password" to "owner password", "again" to "owner password")).first)
        assertEquals(400, call("/setup", mapOf("code" to code, "password" to "short", "again" to "short")).first)
        for (h in listOf("X-Forwarded-For" to "1.2.3.4", "Host" to "health.hurm.cloud", "Host" to "evil.example:1988")) assertEquals(403, call("/", headers = mapOf(h)).first, h.toString())
        assertEquals(303, call("/setup", mapOf("code" to code.lowercase(), "password" to "owner password", "again" to "owner password")).first); assertFalse(File(folder, "admin-code").exists())
        val signedIn = cookie; assertTrue("alex" in call("/").second)
        // Signed out, nothing shows or changes.
        cookie = ""; assertFalse("alex" in call("/").second); call("/add", mapOf("name" to "eve", "password" to "long enough pw")); assertFalse("eve" in accounts.users())
        assertEquals(401, call("/signin", mapOf("password" to "not this one")).first); cookie = signedIn
        assertEquals(403, call("/add", mapOf("name" to "eve", "password" to "long enough pw"), mapOf("Origin" to "http://evil.example")).first); assertFalse("eve" in accounts.users())
        assertEquals(303, call("/add", mapOf("name" to " Sam ", "password" to "long & enough+pw")).first); assertEquals("sam" , accounts.userFor(login("long & enough+pw", "sam").token)); assertTrue("sam" in call("/?done=added").second)
        call("/add", mapOf("name" to "alex", "password" to "stolen password")).let { (s, t) -> assertEquals(400, s); assertTrue("already" in t) }; login()
        call("/add", mapOf("name" to "<b>x", "password" to "long enough pw")).let { (s, t) -> assertEquals(400, s); assertFalse("<b>x" in t) }
        val phone = login().token; assertEquals(303, call("/password", mapOf("name" to "alex", "password" to "another password")).first); assertNull(accounts.userFor(phone)); login("another password")
        assertEquals(303, call("/remove", mapOf("name" to "sam")).first); assertEquals(setOf("alex"), accounts.users().keys)
        call("/signout", emptyMap()); assertFalse("alex" in call("/").second)
        // The page's password isn't an app account, and wrong ones are limited.
        repeat(9) { call("/signin", mapOf("password" to "wrong wrong")) }; assertTrue("Wait 15 minutes" in call("/signin", mapOf("password" to "owner password")).second)
        AdminAccount(folder).reset(); assertTrue("Setup code" in call("/").second); cookie = signedIn; assertFalse("alex" in call("/").second)
        admin.stop()
    }

    @Test fun chainMenus() {
        serve()
        follow()
        fun item(n: Int) = """{"name":"Fajitas $n","calories":480,"protein":62,"carbs":22,"fat":17,"serving_size":null,"verification":{"verified":true,"last_verified_at":"2026-12-01T00:00:00Z"}}"""
        pages["/api/v1/restaurants"] = """{"restaurants":[{"name":"Chili's Grill & Bar","slug":"chilis-grill-bar","item_count":198},{"name":"Applebee's","slug":"applebees","item_count":219}]}"""
        pages["/api/v1/search"] = """{"results":[${(1..5).joinToString(",") { item(it) }}]}"""
        pages["/list.csv"] = rows("Test Grill,Typo,5000,1,1,1,official", "Test Grill,\"Pint, \"\"big\"\"\",100,1,20,1,user")
        menus.check()
        assertEquals(1201, menus.restaurant("test grill", Macros()).size)
        assertTrue(menus.restaurant("test grill", Macros()).any { it.name == "Pint, \"big\"" })
        val budget = Macros(612.0, 51.0, 22.0, 40.0)
        val asked = web.requestCount
        repeat(3) { val r = menus.restaurant("Chilis", budget); assertEquals(5, r.size); assertEquals("HealthyFastFood", r[0].source); assertTrue("2026-12-01" in r[0].note!!) }
        assertEquals(asked + 1, web.requestCount)
        // When the service refuses, the saved menu answers, and a broken list changes nothing.
        pages.remove("/api/v1/search"); pages["/list.csv"] = rows().take(3000); pages["/api/v1/restaurants"] = "{}"
        day = day.plusDays(1); menus.check()
        assertTrue(menus.restaurant("Chilis", budget).let { r -> r.size > 5 && r.none { it.source == "HealthyFastFood" } })
        assertEquals(2, menus.state.chains.size); assertEquals(1201, menus.restaurant("test grill", Macros()).size)
        assertEquals(0, google.requestCount)
    }

    @Test fun followingPlaces() {
        assertFailsWith<IllegalArgumentException> { menus.add("Cafe", "http://192.168.1.1/") }
        menus.add("Cafe", "https://cafe.example/menu"); menus.add("cafe", "https://cafe.example/new")
        assertEquals("https://cafe.example/new", menus.sources()["cafe"]); assertNull(menus.sources()["Cafe"]); assertTrue("Pinchers" in menus.sources())
        assertTrue(menus.remove("PINCHERS")); assertFalse("Pinchers" in menus.sources()); assertFalse(menus.remove("Pinchers"))
        // Pages on the home network are refused.
        follow("Router" to "/"); serve(); pages["/"] = page("a", "b", "c")
        Menus(folder, OkHttpClient(), gemini, null, site, "$site/list.csv", { day }, 0).run { check(); assertTrue("home network" in state.places["Router"]!!.problem!!) }
        assertEquals(0, web.requestCount); assertEquals(0, google.requestCount)
    }

    @Test fun websites() {
        serve(); follow()
        pages["/"] = """<html><head><meta property="og:site_name" content="Joe&#39;s Shack"></head><a href="/about">About</a><a href="/our-menu"><b>Menu</b></a><a href="/wine-menu">Wine</a><a href="/files/facts.jpg">Nutrition</a></html>"""
        pages["/our-menu"] = page("Grouper", "Shrimp", "Crab cakes"); pages["/files/facts.jpg"] = ByteArray(100) { 7 }; pages["/wine-menu"] = page("Merlot")
        google.enqueue(menuAnswer("Grouper", "Shrimp", "Crab cakes"))
        val c = client(login().token)
        val r = c.addWebsite("", "$site/")
        assertEquals("Joe's Shack", r.name); assertEquals(3, r.foods.size)
        val sent = google.takeRequest().body.readUtf8()
        assertTrue("Crab cakes" in sent && "image/jpeg" in sent && "Merlot" !in sent)
        // It answers lookups, is followed from then on, and isn't read again while nothing changes.
        assertEquals(listOf("Crab cakes"), c.dishes("joes shack", "crab").map { it.name }); assertEquals(3, c.dishes("Joe's Shack", "").size); assertEquals(0, c.dishes("Joe's Shack", "pizza").size)
        assertEquals("$site/", menus.sources()["Joe's Shack"])
        menus.check(); c.addWebsite("JOE'S SHACK", "$site/"); assertEquals(1, google.requestCount); assertEquals(1, menus.state.places.size)
        // Specials on the home page don't hide the menu behind a link.
        val joes = pages.getValue("/")
        pages["/"] = "<title>Trattoria</title><a href='/our-menu/'>Our Menu</a>" + page("Lasagna", "Gnocchi", "Tiramisu"); pages["/our-menu/"] = page("Bone-in ribeye", "Chicken parm", "Veal piccata")
        google.enqueue(menuAnswer("Lasagna", "Gnocchi", "Tiramisu", "Bone-in ribeye", "Chicken parm", "Veal piccata"))
        assertEquals(6, menus.follow("Trattoria", "$site/").second.size); google.takeRequest().body.readUtf8().let { assertTrue("Veal piccata" in it && "Lasagna" in it) }
        pages["/"] = joes; menus.remove("Trattoria"); menus.check()
        // Failures say why and save nothing.
        pages["/empty"] = "<p>Hello</p>"
        for ((link, why) in listOf("$site/none" to "403", "$site/empty" to "no menu")) assertTrue(why in assertFailsWith<LookupException> { c.addWebsite("Other", link) }.message!!, link)
        assertEquals(setOf("Joe's Shack"), menus.state.places.keys)
        assertFailsWith<LookupException> { client("made-up").addWebsite("X", "$site/") }
        val guarded = Menus(folder, OkHttpClient(), gemini)
        for (l in listOf("nonsense", "", "ftp://a.com")) assertTrue("doesn't look right" in assertFailsWith<LookupException> { guarded.follow("X", l) }.message!!)
        for (l in listOf("https://127.0.0.1:${server.port}/health", "https://192.168.1.1/", "https://[::1]/", "https://100.64.0.1/", "http://10.0.0.1/")) assertTrue("home network" in assertFailsWith<LookupException> { guarded.follow("X", l) }.message!!, l)
    }

    @Test fun menusReadAtHome() {
        serve(); follow()
        val home = MockWebServer().apply { start() }; val asked = ArrayList<String>()
        // Lists the dishes of the part it's shown, each with a plate of food.
        home.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            val part = Json.parseToJsonElement(request.body.readUtf8()).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray.last().jsonObject["text"]!!.jsonPrimitive.content.substringAfterLast("<menu>").substringBefore("</menu>")
            synchronized(asked) { asked += part }
            val dishes = Regex("([A-Z][a-z]+ [a-z]+) \\d+").findAll(part).map { it.groupValues[1] }.distinct().joinToString { """{"name":"$it","kcal":0,"foods":[${if ("mystery" in it) "\"9 oz zzyzx\"" else "\"6 oz grilled chicken breast\",\"3 cup toasted bun\""}]}""" }
            return MockResponse().setBody(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", """{"dishes":[$dishes,{"name":"Made up","kcal":0,"foods":["6 oz steak"]}]}""") } } } }.toString())
        } }
        var now = 10_000_000_000L
        val reader = MenuReader(LocalAi(OkHttpClient(), home.url("/").toString()))
        val m = Menus(folder, OkHttpClient(), null, null, site, "$site/list.csv", { day }, 0, homeNetwork = true, reader = reader, clock = { now })
        // Bare prices count as a menu, and breakfast has a page of its own.
        fun menu(vararg extra: String) = "<h2>Sandwiches</h2>" + (listOf("Chicken melt", "Turkey club", "House burger", "Patty melt", "Fish sandwich", "Pork sandwich", "Steak sandwich", "Veggie wrap", "Tuna melt", "Garden burger") + extra).joinToString("") { "<p>$it 12</p>" }
        pages["/"] = "<title>Square Cafe</title><a href='/breakfast'>BREAKFAST</a>" + menu()
        pages["/breakfast"] = "<h2>Sides</h2>" + (1..10).joinToString("") { "<p>Egg plate${"abcdefghij"[it - 1]} 9</p>" }
        val (name, foods) = m.follow("", "$site/")
        assertEquals("Square Cafe", name); assertEquals(20, foods.size); assertTrue(foods.none { it.name == "Made up" })
        foods.first().let { assertTrue(it.perServing.kcal in 430.0..560.0, "${it.perServing}"); assertTrue("your own AI" in it.note!! && "1 toasted bun" in it.serving, it.serving) }
        // Looked up again: the saved menu, at once, and only a stale one is checked.
        fun lookUp() = m.restaurant("square cafe", Macros(), "").let { it to m.lookedUp("square cafe", it)!! }
        fun settled(): Pair<List<Food>, MenuInfo> { repeat(200) { if (!lookUp().second.checking) return lookUp(); Thread.sleep(20) }; error("still checking") }
        val visits = web.requestCount; val questions = asked.size
        lookUp().let { (f, i) -> assertEquals(20, f.size); assertFalse(i.checking); assertEquals(now, i.checked) }; assertEquals(visits, web.requestCount)
        now += 2 * 3_600_000; assertTrue(lookUp().second.checking); settled().let { assertEquals(now, it.second.checked) }
        assertTrue(web.requestCount > visits); assertEquals(questions, asked.size)
        // Only what's new is read, and what's gone goes.
        pages["/"] = "<title>Square Cafe</title><a href='/breakfast'>BREAKFAST</a>" + menu("Lobster roll").replace("<p>Tuna melt 12</p>", ""); now += 2 * 3_600_000
        assertTrue(lookUp().second.checking)
        settled().first.let { f -> assertEquals(20, f.size); assertTrue("New" in f.single { it.name == "Lobster roll" }.note!!); assertTrue(f.none { it.name == "Tuna melt" }) }
        asked.drop(questions).let { new -> assertEquals(1, new.size); assertTrue("Lobster" in new[0] && "Turkey club" !in new[0], new[0]) }
        // A site that shuts servers out keeps its menu, and a page from the phone adds to it.
        pages.remove("/"); now += 2 * 3_600_000; lookUp(); settled().let { (f, i) -> assertEquals(20, f.size); assertTrue("doesn't let servers" in i.problem!!) }
        assertEquals(21, m.follow("Square Cafe", "$site/", "<h2>Desserts</h2><p>Apple pie 7</p>" + menu()).second.count { it.name != "Tuna melt" })
        assertNull(m.lookedUp("Chipotle", m.restaurant("Chipotle", Macros())))
        // Gemini only gets the dishes without numbers.
        val both = Menus(folder, OkHttpClient(), gemini, null, site, "$site/list.csv", { day }, 0, homeNetwork = true, reader = reader)
        pages["/two"] = menu("House mystery"); google.enqueue(menuAnswer("House mystery"))
        assertEquals(11, both.follow("Two", "$site/two").second.size)
        google.takeRequest().body.readUtf8().let { assertTrue("House mystery" in it && "Turkey club" !in it) }
        // A slow AI doesn't hold anyone up.
        home.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500).setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS) }
        val slow = Menus(folder, OkHttpClient(), null, null, site, "$site/list.csv", { day }, 0, homeNetwork = true, reader = reader, wait = 1)
        pages["/slow"] = menu(); assertEquals(0, slow.follow("Slow", "$site/slow").second.size); assertTrue(slow.lookedUp("Slow", emptyList())!!.checking); assertTrue("Slow" in slow.sources())
        home.shutdown()
    }

    @Test fun peopleGoBeforeMenus() {
        val home = MockWebServer().apply { start() }; val ai = LocalAi(OkHttpClient(), home.url("/").toString())
        fun say(t: String) = MockResponse().setBody("""{"choices":[{"message":{"content":"{\"a\":\"$t\"}"}}]}""")
        home.enqueue(say("menu").setHeadersDelay(8, java.util.concurrent.TimeUnit.SECONDS)); home.enqueue(say("person")); home.enqueue(say("menu"))
        val menu = java.util.concurrent.CompletableFuture.supplyAsync { ai.ask("menu", emptyList(), JsonObject(emptyMap()), 60, waiting = false).toString() }
        home.takeRequest(); val from = System.nanoTime()
        assertTrue("person" in ai.ask("person", emptyList(), JsonObject(emptyMap())).toString()); assertTrue(System.nanoTime() - from < 5e9)
        assertTrue("menu" in menu.get()); runCatching { home.shutdown() }
    }

    @Test fun lookups() {
        serve(); follow()
        pages["/api/v1/restaurants"] = """{"restaurants":[{"name":"Chili's Grill & Bar","slug":"chilis-grill-bar","item_count":198}]}"""
        pages["/list.csv"] = rows(); menus.check()
        pages["/api/v1/search"] = """{"results":[{"name":"Big Fajitas","calories":1480,"protein":62,"carbs":122,"fat":77}]}"""
        assertEquals("Big Fajitas", menus.restaurant("Chilis", Macros(), "Fajitas").single().name)
        web.takeRequest(); web.takeRequest(); val u = web.takeRequest().requestUrl!!
        assertEquals("fajitas", u.queryParameter("q")); assertNull(u.queryParameter("max_calories"))
        // A chain's whole menu starts with the live one and adds saved dishes. A dish nobody has isn't replaced by something else.
        assertTrue(menus.restaurant("Chilis", Macros(), "").let { it.size > 8 && it[0].name == "Big Fajitas" })
        pages["/api/v1/search"] = """{"results":[]}"""
        assertEquals(0, menus.restaurant("Chilis", Macros(), "sushi").size)
        assertTrue(menus.restaurant("Skyline", Macros(), "3 way").size > 3)
        // A misspelled dish is looked up live under its real name, or by how it starts when no saved menu has it.
        fun searched() = generateSequence { web.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS) }.map { it.requestUrl!!.queryParameter("q") }.toList()
        fun live(q: String, vararg names: String) { pages["/api/v1/search?$q"] = """{"results":[${names.joinToString { """{"name":"$it","calories":480,"protein":62,"carbs":22,"fat":17}""" }}]}""" }
        live("fajitas", "Shrimp Fajitas"); live("que", "Quesadilla Explosion Salad", "Queso Dip")
        day = day.plusDays(1); searched(); assertEquals("Shrimp Fajitas", menus.restaurant("Chilis", Macros(), "fajitaz").single().name); assertEquals(listOf<String?>("fajitaz", "fajitas"), searched())
        assertEquals("Quesadilla Explosion Salad", menus.restaurant("Chilis", Macros(), "quesadila").single().name); assertEquals(listOf<String?>("quesadila", "que"), searched())
        assertTrue(menus.restaurant("Skyline", Macros(), "3way").first().name.lowercase().startsWith("3-way")); assertTrue(menus.restaurant("McDonalds", Macros(), "bigmac").any { it.name == "Big Mac" })
        assertTrue(menus.restaurant("El Nopal", Macros(), "").isNotEmpty())
    }
}
