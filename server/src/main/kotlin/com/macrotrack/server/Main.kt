package com.macrotrack.server

import com.macrotrack.core.*
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.system.exitProcess

private const val MAX_PHOTOS = 4
private const val MAX_BODY = 8 * 1024 * 1024

/** AI requests can cost money, so callers have to sign in and there is a daily cap. */
class Server(private val gemini: GeminiClient, private val accounts: Accounts, private val dailyLimit: Int, identity: Identity, port: Int, private val menus: Menus, private val friends: Friends) {
    private val json = Json { ignoreUnknownKeys = true }
    private var day = LocalDate.now()
    private var used = 0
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
        if (path == "/health") return reply(x, 200, ServerReply())
        if (x.requestMethod != "POST") return reply(x, 405, ServerReply(error = "Use POST."))
        val bytes = x.requestBody.readNBytes(MAX_BODY + 1)
        if (bytes.size > MAX_BODY) return reply(x, 413, ServerReply(error = "That photo is too large."))
        val body = bytes.decodeToString()
        try {
            if (path == "/v1/login") return login(x, json.decodeFromString(LoginRequest.serializer(), body))
            val token = x.requestHeaders.getFirst("Authorization").orEmpty().removePrefix("Bearer ")
            val user = accounts.userFor(token) ?: return reply(x, 401, ServerReply(error = "Sign in to your server again under Goals."))
            var savedAs: String? = null
            var about: MenuInfo? = null
            var ideas = emptyList<PlanIdea>()
            val work: () -> List<Food> = when (path) {
                "/v1/friends" -> return reply(x, 200, ServerReply(friends = friends.handle(user, json.decodeFromString(FriendsRequest.serializer(), body))))
                "/v1/logout" -> { accounts.logout(token); return reply(x, 200, ServerReply()) }
                "/v1/product" -> json.decodeFromString(ProductRequest.serializer(), body).let { r -> { gemini.product(r.name.take(200)) } }
                "/v1/meal" -> json.decodeFromString(MealRequest.serializer(), body).let { r -> { gemini.describeMeal(r.text.take(4000), r.photos.take(MAX_PHOTOS)) } }
                "/v1/recipe" -> json.decodeFromString(RecipeRequest.serializer(), body).let { r -> { listOfNotNull(gemini.recipe(r.text.take(RecipeReader.MAX_TEXT))) } }
                "/v1/plan" -> json.decodeFromString(PlanRequest.serializer(), body).let { r -> {
                    ideas = gemini.plan(r.copy(protein = r.protein.take(200), cuisine = r.cuisine.take(60), have = r.have.take(1000), meal = r.meal.take(20), wish = r.wish.take(200), avoid = r.avoid.copy(words = r.avoid.words.take(300)), seen = r.seen.takeLast(12).map { it.take(80) }))
                    emptyList()
                } }
                "/v1/label" -> json.decodeFromString(LabelRequest.serializer(), body).let { r -> { gemini.readPhoto(r.jpegBase64) } }
                "/v1/restaurant" -> json.decodeFromString(RestaurantRequest.serializer(), body).let { r ->
                    // Saved menus need no AI, so they don't count toward the daily limit.
                    if (!r.web) return reply(x, 200, menus.restaurant(r.name.take(200), r.budget, r.find?.take(80)).let { ServerReply(it, menu = menus.lookedUp(r.name.take(200), it)) }).also { println("$path answered without Gemini") }
                    ({ gemini.restaurant(r.name.take(200), r.budget) })
                }
                "/v1/restaurant/add" -> json.decodeFromString(WebsiteRequest.serializer(), body).let { r -> { menus.follow(r.name.take(200), r.link.take(1000), r.page).let { savedAs = it.first; about = menus.lookedUp(it.first, it.second); it.second } } }
                else -> return reply(x, 404, ServerReply(error = ServerClient.OLD_SERVER))
            }
            if (!allow()) return reply(x, 429, ServerReply(error = "Your server reached its limit of $dailyLimit AI requests for today."))
            val started = System.nanoTime()
            val foods = work()
            println("$path ok, ${if (ideas.isEmpty()) "${foods.size} foods" else "${ideas.size} ideas"}, ${(System.nanoTime() - started) / 1_000_000} ms")
            reply(x, 200, ServerReply(foods, name = savedAs, ideas = ideas, menu = about))
        } catch (e: SerializationException) {
            reply(x, 400, ServerReply(error = ServerClient.OLD_SERVER))
        } catch (e: LookupException) {
            println("$path failed: ${e.message}")
            reply(x, 502, ServerReply(error = e.message))
        } catch (e: Exception) {
            e.printStackTrace()
            reply(x, 500, ServerReply(error = "Your server had a problem. Its log has the details."))
        }
    }

    private fun login(x: HttpExchange, r: LoginRequest) {
        val token = try { accounts.login(r.username, r.password) }
            catch (e: Accounts.TooManyTries) { return reply(x, 429, ServerReply(error = "Too many wrong passwords. Wait 15 minutes and try again.")) }
        println(if (token == null) "Failed sign-in" else "Signed in")
        if (token == null) reply(x, 401, ServerReply(error = "That username or password isn't right.")) else reply(x, 200, ServerReply(token = token))
    }

    @Synchronized private fun allow(): Boolean {
        val now = LocalDate.now()
        if (now != day) { day = now; used = 0 }
        return used++ < dailyLimit
    }

    private fun reply(x: HttpExchange, status: Int, r: ServerReply) {
        val out = json.encodeToString(ServerReply.serializer(), r).toByteArray()
        x.responseHeaders.add("Content-Type", "application/json")
        x.sendResponseHeaders(status, out.size.toLong())
        x.responseBody.write(out)
    }
}

/** The server's own certificate, which encrypts traffic between the reverse proxy and this container. */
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
    val certificate = store.getCertificate("server") as X509Certificate
    val tls: SSLContext = SSLContext.getInstance("TLS").apply {
        init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }.keyManagers, null, null)
    }
}

fun main(args: Array<String>) {
    val folder = File(System.getenv("DATA_DIR") ?: "/data").apply { mkdirs() }
    if (args.firstOrNull() == "account") exitProcess(accountCommand(args.drop(1), folder))
    if (args.firstOrNull() == "admin") exitProcess(adminCommand(args.drop(1), folder))
    if (args.firstOrNull() == "menu") exitProcess(menuCommand(args.drop(1), folder))
    val limit = System.getenv("DAILY_LIMIT")?.toIntOrNull() ?: 100
    val model = System.getenv("GEMINI_MODEL")?.trim()?.ifEmpty { null } ?: GeminiClient.DEFAULT_MODEL
    val accounts = Accounts(folder)
    val fast = System.getenv("GEMINI_FAST_MODEL")?.trim()?.ifEmpty { null } ?: GeminiClient.FAST_MODEL
    val local = System.getenv("LOCAL_AI_URL")?.trim()?.ifEmpty { null }?.let {
        if (it.toHttpUrlOrNull() == null) { System.err.println("LOCAL_AI_URL should look like http://192.168.1.10:8081"); exitProcess(1) }
        LocalAi(OkHttpClient(), it)
    }
    val key = System.getenv("GEMINI_API_KEY")?.trim().orEmpty()
    if (key.isEmpty() && local == null) { System.err.println("Set GEMINI_API_KEY or LOCAL_AI_URL in key.env or .env."); exitProcess(1) }
    val products = FoodDatabase(OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build())
    val gemini = GeminiClient(OkHttpClient(), key, model, fastModel = fast, local = local, products = products::search)
    if (args.firstOrNull() == "homeai") {
        val before = local?.loaded()
        val (ok, line) = gemini.checkLocal() ?: (false to "LOCAL_AI_URL isn't set, so everything goes to Gemini.")
        println(line)
        // The server only unloads the AI after questions of its own.
        if (before == false) local.unload()
        exitProcess(if (ok) 0 else 1)
    }
    if (args.firstOrNull() == "gemini") {
        val results = gemini.check()
        results.forEach { println(it.second) }
        println(when { results.all { it.first } -> "Your Gemini key is working."; results.any { it.first } -> "Your Gemini key is working, but one model isn't answering. The app uses the other one meanwhile."; else -> "Gemini isn't working yet. The lines above say why." })
        exitProcess(if (results.any { it.first }) 0 else 1)
    }
    val menus = Menus(folder, OkHttpClient(), gemini.takeIf { key.isNotEmpty() }, System.getenv("HFF_API_KEY")?.trim()?.ifEmpty { null }, reader = local?.let(::MenuReader))
    gemini.dishes = { place, dish -> menus.restaurant(place, Macros(), dish) }
    val server = Server(gemini, accounts, limit, Identity(folder), ServerClient.DEFAULT_PORT, menus, Friends(folder, { accounts.users().keys }))
    server.start()
    menus.start()
    // The app keeps working even if this page can't start.
    try { Admin(folder, accounts, Admin.PORT).start() } catch (e: java.io.IOException) { println("The account page couldn't start: ${e.message}") }
    local?.unloadAfter(10, TimeUnit.MINUTES)
    println("MacroTrack server is running on port ${server.port} with ${if (local == null) model else "your own AI" + if (key.isEmpty()) "" else " first and $model as the fallback"}, up to $limit AI requests a day.")
    if (accounts.users().isEmpty()) println("No accounts yet. Create one on the account page or with: docker exec -it macrotrack-server account add NAME")
}
