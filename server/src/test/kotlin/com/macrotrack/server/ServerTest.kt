package com.macrotrack.server

import com.macrotrack.core.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** The app's client talking to the real server, with only Gemini faked. */
class ServerTest {
    private val google = MockWebServer().apply { start() }
    private val folder = createTempDirectory().toFile()
    private val identity = Identity(folder)
    private var now = 0L
    private val accounts = Accounts(folder) { now }.apply { save("Alex", "correct horse") }
    private val server = Server(GeminiClient(OkHttpClient(), "g-test", base = google.url("/").toString().trimEnd('/')), accounts, 4, identity, 0).apply { start() }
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

    @AfterTest fun close() { server.stop(); google.shutdown(); folder.deleteRecursively() }

    @Test fun answersEveryKindOfRequest() {
        listOf("Eggs", "Soup", "Bowl", "Wrap").forEach { google.enqueue(answer(it)) }
        val c = client(login().token)
        assertEquals("Eggs", c.describeMeal("eggs").single().name)
        assertEquals("Soup", c.readLabel("QUJD")!!.name)
        assertEquals(45.0, c.restaurant("Chipotle", Macros(600.0, 50.0, 20.0, 40.0), web = true).single().perServing.protein)
        assertEquals("Wrap", c.product("Olé Xtreme").single().name)
        google.takeRequest()
        val label = google.takeRequest()
        assertEquals("g-test", label.getHeader("x-goog-api-key"))
        assertTrue("QUJD" in label.body.readUtf8())
        assertTrue("googleSearch" in google.takeRequest().body.readUtf8())
        // The fifth request is over the limit of four.
        assertTrue("limit" in assertFailsWith<LookupException> { c.describeMeal("more") }.message!!)
        assertEquals(4, google.requestCount)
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
}
