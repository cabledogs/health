package com.macrotrack.server

import com.macrotrack.core.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.io.path.createTempDirectory
import kotlin.test.*

/** The app's client talking to the real server, with only Anthropic faked. */
class ServerTest {
    private val anthropic = MockWebServer().apply { start() }
    private val folder = createTempDirectory().toFile()
    private val identity = Identity(folder)
    private val server = Server(ClaudeClient(OkHttpClient(), { "sk-test" }, anthropic.url("/").toString().trimEnd('/')), "right-code-123456", 3, identity, 0).apply { start() }
    private fun client(code: String = "right-code-123456", pin: String = identity.fingerprint) = ServerClient(OkHttpClient(), { "localhost:${server.port}" }, { code }, { pin })
    private fun answer(name: String) = MockResponse().setBody(buildJsonObject {
        put("stop_reason", "end_turn")
        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", """{"foods":[{"name":"$name","serving":"1","note":"","quantity":1,"kcal":500,"carbs_g":40,"fat_g":15,"protein_g":45}]}""") } }
    }.toString())

    @AfterTest fun close() { server.stop(); anthropic.shutdown(); folder.deleteRecursively() }

    @Test fun answersEveryKindOfRequest() {
        listOf("Eggs", "Soup", "Bowl").forEach { anthropic.enqueue(answer(it)) }
        val c = client()
        c.check()
        assertEquals("Eggs", c.describeMeal("eggs").single().name)
        assertEquals("Soup", c.readLabel("QUJD")!!.name)
        assertEquals(45.0, c.restaurant("Chipotle", Macros(600.0, 50.0, 20.0, 40.0)).single().perServing.protein)
        anthropic.takeRequest()
        val label = anthropic.takeRequest()
        assertEquals("sk-test", label.getHeader("x-api-key"))
        assertTrue("QUJD" in label.body.readUtf8())
        assertTrue("web_search_20260318" in anthropic.takeRequest().body.readUtf8())
        // The fourth paid request is over the limit of three.
        assertTrue("limit" in assertFailsWith<LookupException> { c.describeMeal("more") }.message!!)
        assertEquals(3, anthropic.requestCount)
    }

    @Test fun refusesStrangers() {
        assertFailsWith<LookupException> { client("wrong").describeMeal("eggs") }
        assertFailsWith<LookupException> { client("").check() }
        assertEquals(0, anthropic.requestCount)
    }

    @Test fun pairing() {
        assertEquals(identity.fingerprint, client(pin = "").pair())
        // A wrong code is noticed before the code is sent anywhere.
        assertFailsWith<LookupException> { client("wrong").pair() }
        // An unpinned or different certificate is refused.
        assertFailsWith<ServerDownException> { client(pin = "").check() }
        assertFailsWith<ServerDownException> { client(pin = "00").check() }
        // Restarting keeps the same certificate and code.
        assertEquals(identity.fingerprint, Identity(folder).fingerprint)
        assertEquals(accessCode(folder), accessCode(folder))
        assertEquals(23, accessCode(folder).length)
    }

    @Test fun reportsProblems() {
        anthropic.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        assertTrue("Anthropic API key" in assertFailsWith<LookupException> { client().describeMeal("eggs") }.message!!)
        server.stop()
        assertFailsWith<ServerDownException> { client().check() }
        assertEquals("https://food.example.com:1987/", ServerClient.parseAddress("food.example.com").toString())
        assertEquals(443, ServerClient.parseAddress("https://food.example.com:443")!!.port)
    }
}
