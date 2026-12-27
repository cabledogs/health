package com.macrotrack.server

import com.macrotrack.core.*
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.LocalDate
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.system.exitProcess

private const val MAX_BODY = 8 * 1024 * 1024

/** Every AI request costs money, so callers need the access code and there is a daily cap. */
class Server(private val gemini: GeminiClient, private val code: String, private val dailyLimit: Int, identity: Identity, port: Int) {
    private val json = Json { ignoreUnknownKeys = true }
    private var day = LocalDate.now()
    private var used = 0
    private val proof = ServerClient.proof(code, identity.fingerprint)
    private val http = HttpsServer.create(InetSocketAddress(port), 0).apply {
        httpsConfigurator = HttpsConfigurator(identity.tls)
        executor = Executors.newFixedThreadPool(8)
        createContext("/") { x -> try { handle(x) } finally { x.close() } }
    }
    val port get() = http.address.port

    fun start() = http.start()
    fun stop() = http.stop(0)

    private fun handle(x: HttpExchange) {
        val path = x.requestURI.path
        if (path == "/health") { x.responseHeaders.add(ServerClient.PROOF, proof); return reply(x, 200, FoodsReply()) }
        val sent = x.requestHeaders.getFirst("Authorization").orEmpty().removePrefix("Bearer ")
        if (!MessageDigest.isEqual(sent.toByteArray(), code.toByteArray())) return reply(x, 401, FoodsReply(error = "Wrong access code."))
        if (x.requestMethod != "POST") return reply(x, 405, FoodsReply(error = "Use POST."))
        val bytes = x.requestBody.readNBytes(MAX_BODY + 1)
        if (bytes.size > MAX_BODY) return reply(x, 413, FoodsReply(error = "That photo is too large."))
        val body = bytes.decodeToString()
        try {
            val work: () -> List<Food> = when (path) {
                "/v1/check" -> return reply(x, 200, FoodsReply())
                "/v1/meal" -> json.decodeFromString(MealRequest.serializer(), body).let { r -> { gemini.describeMeal(r.text.take(2000)) } }
                "/v1/label" -> json.decodeFromString(LabelRequest.serializer(), body).let { r -> { listOfNotNull(gemini.readLabel(r.jpegBase64)) } }
                "/v1/restaurant" -> json.decodeFromString(RestaurantRequest.serializer(), body).let { r -> { gemini.restaurant(r.name.take(200), r.budget) } }
                else -> return reply(x, 404, FoodsReply(error = "The app and server versions don't match."))
            }
            if (!allow()) return reply(x, 429, FoodsReply(error = "Your server reached its limit of $dailyLimit AI requests for today."))
            val started = System.nanoTime()
            val foods = work()
            println("$path ok, ${foods.size} foods, ${(System.nanoTime() - started) / 1_000_000} ms")
            reply(x, 200, FoodsReply(foods))
        } catch (e: SerializationException) {
            reply(x, 400, FoodsReply(error = "The app and server versions don't match."))
        } catch (e: LookupException) {
            println("$path failed: ${e.message}")
            reply(x, 502, FoodsReply(error = e.message))
        } catch (e: Exception) {
            e.printStackTrace()
            reply(x, 500, FoodsReply(error = "Your server had a problem. Its log has the details."))
        }
    }

    @Synchronized private fun allow(): Boolean {
        val now = LocalDate.now()
        if (now != day) { day = now; used = 0 }
        return used++ < dailyLimit
    }

    private fun reply(x: HttpExchange, status: Int, r: FoodsReply) {
        val out = json.encodeToString(FoodsReply.serializer(), r).toByteArray()
        x.responseHeaders.add("Content-Type", "application/json")
        x.sendResponseHeaders(status, out.size.toLong())
        x.responseBody.write(out)
    }
}

/** The server's own certificate, made once and kept so the app keeps recognizing it. */
class Identity(folder: File) {
    private val password = "macrotrack".toCharArray() // The file's protection is the folder, not this.
    private val store: KeyStore
    init {
        val file = File(folder, "certificate.p12")
        if (!file.exists()) {
            val p = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-keystore", file.path, "-storetype", "PKCS12",
                "-storepass", String(password), "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "9000", "-dname", "CN=MacroTrack home server")
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "Couldn't make a certificate: $out" }
        }
        store = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, password) } }
    }
    val fingerprint = ServerClient.fingerprint(store.getCertificate("server") as X509Certificate)
    val tls: SSLContext = SSLContext.getInstance("TLS").apply {
        init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }.keyManagers, null, null)
    }
}

/** Made on first start and easy to type on a phone: no 0, 1, l or o. */
fun accessCode(folder: File): String {
    val file = File(folder, "access-code.txt")
    if (!file.exists()) {
        val letters = "abcdefghijkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        file.writeText(List(4) { List(5) { letters[random.nextInt(letters.length)] }.joinToString("") }.joinToString("-"))
    }
    return file.readText().trim()
}

fun main() {
    val key = System.getenv("GEMINI_API_KEY")?.trim()?.ifEmpty { null } ?: run { System.err.println("Set GEMINI_API_KEY in key.env or .env."); exitProcess(1) }
    val folder = File(System.getenv("DATA_DIR") ?: "/data").apply { mkdirs() }
    val limit = System.getenv("DAILY_LIMIT")?.toIntOrNull() ?: 100
    val model = System.getenv("GEMINI_MODEL")?.trim()?.ifEmpty { null } ?: GeminiClient.DEFAULT_MODEL
    val code = accessCode(folder)
    val server = Server(GeminiClient(OkHttpClient(), key, model), code, limit, Identity(folder), ServerClient.DEFAULT_PORT)
    server.start()
    println("MacroTrack server is running on port ${server.port} with $model, up to $limit AI requests a day.")
    println("Access code for the app: $code")
}
