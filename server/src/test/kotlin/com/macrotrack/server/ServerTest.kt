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
    private val server = Server(GeminiClient(OkHttpClient(), "g-test", base = google.url("/").toString().trimEnd('/')), "right-code-123456", 3, identity, 0).apply { start() }
    private fun client(code: String = "right-code-123456", pin: String = identity.fingerprint) = ServerClient(OkHttpClient(), { "localhost:${server.port}" }, { code }, { pin })
    private fun answer(name: String) = MockResponse().setBody(buildJsonObject {
        putJsonArray("candidates") { addJsonObject { put("finishReason", "STOP"); putJsonObject("content") { putJsonArray("parts") { addJsonObject {
            put("text", """{"foods":[{"name":"$name","serving":"1","note":"","quantity":1,"kcal":500,"carbs_g":40,"fat_g":15,"protein_g":45}]}""") } } } } }
    }.toString())

    @AfterTest fun close() { server.stop(); google.shutdown(); folder.deleteRecursively() }

    @Test fun answersEveryKindOfRequest() {
        listOf("Eggs", "Soup", "Bowl").forEach { google.enqueue(answer(it)) }
        val c = client()
        c.check()
        assertEquals("Eggs", c.describeMeal("eggs").single().name)
        assertEquals("Soup", c.readLabel("QUJD")!!.name)
        assertEquals(45.0, c.restaurant("Chipotle", Macros(600.0, 50.0, 20.0, 40.0)).single().perServing.protein)
        google.takeRequest()
        val label = google.takeRequest()
        assertEquals("g-test", label.getHeader("x-goog-api-key"))
        assertTrue("QUJD" in label.body.readUtf8())
        assertTrue("googleSearch" in google.takeRequest().body.readUtf8())
        // The fourth paid request is over the limit of three.
        assertTrue("limit" in assertFailsWith<LookupException> { c.describeMeal("more") }.message!!)
        assertEquals(3, google.requestCount)
    }

    @Test fun refusesStrangers() {
        assertFailsWith<LookupException> { client("wrong").describeMeal("eggs") }
        assertFailsWith<LookupException> { client("").check() }
        assertEquals(0, google.requestCount)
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

    /** A stand-in for Nginx Proxy Manager: a trusted certificate in front, the server's own behind it. */
    @Test fun behindProxy() {
        val file = java.io.File(folder, "proxy.p12"); val pass = "changeit"
        ProcessBuilder(System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-keystore", file.path, "-storetype", "PKCS12", "-storepass", pass,
            "-alias", "p", "-keyalg", "EC", "-dname", "CN=localhost", "-ext", "san=dns:localhost", "-ext", "bc=ca:true").start().waitFor()
        val keys = java.security.KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, pass.toCharArray()) } }
        val trusted = java.security.KeyStore.getInstance("PKCS12").apply { load(null); setCertificateEntry("p", keys.getCertificate("p")) }
        val trustFile = java.io.File(folder, "trust.p12").apply { outputStream().use { trusted.store(it, pass.toCharArray()) } }
        val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(javax.net.ssl.KeyManagerFactory.getInstance("PKIX").apply { init(keys, pass.toCharArray()) }.keyManagers, null, null) }
        val proxy = MockWebServer().apply { useHttps(tls.socketFactory, false) }
        proxy.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            // Forwards the health check with the real server's proof, as nginx would.
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) =
                if (request.path == "/health") MockResponse().setHeader(ServerClient.PROOF, ServerClient.proof("right-code-123456", identity.fingerprint)).setBody("{}")
                else if (request.getHeader("Authorization") == "Bearer right-code-123456") MockResponse().setBody("{}")
                else MockResponse().setResponseCode(401).setBody("""{"error":"Wrong access code."}""")
        }
        proxy.start()
        val old = listOf("javax.net.ssl.trustStore", "javax.net.ssl.trustStorePassword", "javax.net.ssl.trustStoreType").associateWith { System.getProperty(it) }
        try {
            // Without trust, the proxy's certificate doesn't match the proof, so it is refused.
            assertFailsWith<LookupException> { ServerClient.connect(OkHttpClient(), "localhost:${proxy.port}", "right-code-123456") }
            System.setProperty("javax.net.ssl.trustStore", trustFile.path); System.setProperty("javax.net.ssl.trustStorePassword", pass); System.setProperty("javax.net.ssl.trustStoreType", "PKCS12")
            assertEquals(ServerClient.Connection("localhost:${proxy.port}", ""), ServerClient.connect(OkHttpClient(), "https://localhost:${proxy.port}/", "right-code-123456"))
            assertFailsWith<LookupException> { ServerClient.connect(OkHttpClient(), "localhost:${proxy.port}", "wrong") }
            assertEquals(identity.fingerprint, ServerClient.connect(OkHttpClient(), "localhost:${server.port}", "right-code-123456").pin)
        } finally { old.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }; proxy.shutdown() }
    }

    @Test fun reportsProblems() {
        google.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        assertTrue("Gemini API key" in assertFailsWith<LookupException> { client().describeMeal("eggs") }.message!!)
        server.stop()
        assertFailsWith<ServerDownException> { client().check() }
        assertEquals("https://food.example.com:1987/", ServerClient.parseAddress("food.example.com").toString())
        assertEquals(443, ServerClient.parseAddress("https://food.example.com:443")!!.port)
    }
}
