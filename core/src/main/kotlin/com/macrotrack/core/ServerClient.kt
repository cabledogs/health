package com.macrotrack.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** Messages between the app and the home server. */
@Serializable data class LoginRequest(val username: String, val password: String)
@Serializable data class MealRequest(val text: String, val photos: List<String> = emptyList())
@Serializable data class ProductRequest(val name: String)
@Serializable data class RecipeRequest(val text: String)
@Serializable data class LabelRequest(val jpegBase64: String)
@Serializable data class RestaurantRequest(val name: String, val budget: Macros, val web: Boolean = false, val find: String? = null)
@Serializable data class WebsiteRequest(val name: String, val link: String, val page: String? = null)
/** Where a menu came from: when its website was last checked, in milliseconds, and whether the server is looking at it right now. */
@Serializable data class MenuInfo(val place: String, val site: String, val checked: Long = 0, val checking: Boolean = false, val problem: String? = null)
@Serializable data class ServerReply(val foods: List<Food> = emptyList(), val error: String? = null, val token: String? = null, val name: String? = null, val ideas: List<PlanIdea> = emptyList(), val menu: MenuInfo? = null, val friends: FriendsState? = null)

/** The home server couldn't be reached at all, so the phone's own data should be used. */
class ServerDownException(cause: Throwable? = null) : Exception("Your server didn't answer.", cause)

/** [token] comes from [login]. The password itself is never kept. */
class ServerClient(http: OkHttpClient, private val address: () -> String, private val token: () -> String) {
    private val http = http.newBuilder().readTimeout(6, TimeUnit.MINUTES).build()
    private val quickHttp = http.newBuilder().writeTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS).build()

    fun logout() { call("v1/logout", "{}") }
    /** [photos] are JPEGs in base64 that the words can point at, as in "this wrap". */
    fun describeMeal(text: String, photos: List<String> = emptyList()) = call("v1/meal", json.encodeToString(MealRequest.serializer(), MealRequest(text, photos)), quickHttp).foods
    fun product(name: String) = call("v1/product", json.encodeToString(ProductRequest.serializer(), ProductRequest(name))).foods
    fun plan(r: PlanRequest) = call("v1/plan", json.encodeToString(PlanRequest.serializer(), r)).ideas
    fun recipe(text: String) = call("v1/recipe", json.encodeToString(RecipeRequest.serializer(), RecipeRequest(text))).foods
    /** Falls back to the phone sooner than slow requests, since it can read labels itself. */
    fun readPhoto(jpegBase64: String) = call("v1/label", json.encodeToString(LabelRequest.serializer(), LabelRequest(jpegBase64)), quickHttp).foods
    /** Uses the menus saved on the server, or searches the web when [web] is set. */
    fun restaurant(name: String, budget: Macros, web: Boolean) = call("v1/restaurant", json.encodeToString(RestaurantRequest.serializer(), RestaurantRequest(name, budget, web))).foods
    /** The same with news about the menu itself. With [dish], what matches it whether or not it fits. */
    fun menu(name: String, budget: Macros, dish: String? = null) = call("v1/restaurant", json.encodeToString(RestaurantRequest.serializer(), RestaurantRequest(name, budget, find = dish)))

    /** Dishes on a restaurant's menu that match [dish], whether or not they fit. A blank one asks for the whole menu. */
    fun dishes(name: String, dish: String) = call("v1/restaurant", json.encodeToString(RestaurantRequest.serializer(), RestaurantRequest(name, Macros(), find = dish))).foods
    /** Has the server read a restaurant's website and keep following it. The reply has the name it was saved under. [page] is its HTML when the phone had to open it. */
    fun addWebsite(name: String, link: String, page: String? = null) = call("v1/restaurant/add", json.encodeToString(WebsiteRequest.serializer(), WebsiteRequest(name, link, page)))

    fun friends(r: FriendsRequest) = call("v1/friends", json.encodeToString(FriendsRequest.serializer(), r), quickHttp).friends ?: throw LookupException(OLD_SERVER)

    private fun call(path: String, body: String, http: OkHttpClient = this.http): ServerReply {
        val url = parseAddress(address()) ?: throw LookupException("The server address in Goals isn't valid.")
        val request = Request.Builder().url(url.newBuilder().addPathSegments(path).build())
            .header("Authorization", "Bearer ${token()}").post(body.toRequestBody("application/json".toMediaType())).build()
        try {
            http.newCall(request).execute().use { r ->
                val reply = try { json.decodeFromString(ServerReply.serializer(), r.body?.string().orEmpty()) } catch (e: SerializationException) { null }
                if (r.isSuccessful && reply != null) return reply
                // A proxy in front of the server answers with something else when the server is stopped.
                throw reply?.error?.let { LookupException(it) } ?: ServerDownException()
            }
        } catch (e: IOException) { throw ServerDownException(e) }
    }

    data class Session(val address: String, val token: String)

    companion object {
        const val DEFAULT_PORT = 1987
        /** What the server says to a request it doesn't know. */
        const val OLD_SERVER = "The app and server versions don't match."
        private val json = Json { ignoreUnknownKeys = true }

        /** Signs in. With no port in the address, tries the usual HTTPS port and then the server's own. */
        fun login(http: OkHttpClient, typed: String, username: String, password: String): Session {
            val bare = typed.trim().removePrefix("https://").trimEnd('/')
            val options = if (Regex(""":\d+$""").containsMatchIn(bare)) listOf(bare) else listOf("$bare:443", "$bare:$DEFAULT_PORT")
            var down: ServerDownException? = null
            for (address in options) {
                try {
                    val reply = ServerClient(http, { address }, { "" }).call("v1/login", json.encodeToString(LoginRequest.serializer(), LoginRequest(username.trim(), password)))
                    return Session(address, reply.token ?: throw LookupException("Your server needs updating before the app can sign in."))
                } catch (e: ServerDownException) { if (down?.cause !is SSLException) down = e }
            }
            if (down?.cause is SSLException) throw LookupException("That address doesn't have a trusted HTTPS certificate. Check the SSL tab in Nginx Proxy Manager.")
            throw down!!
        }

        /** Accepts "food.example.com" as well as a full address. */
        fun parseAddress(s: String): HttpUrl? = s.trim().let { if ("://" in it) it else "https://$it" }.toHttpUrlOrNull()
    }
}
