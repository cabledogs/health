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
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Messages between the app and the home server. */
@Serializable data class MealRequest(val text: String)
@Serializable data class LabelRequest(val jpegBase64: String)
@Serializable data class RestaurantRequest(val name: String, val budget: Macros)
@Serializable data class FoodsReply(val foods: List<Food> = emptyList(), val error: String? = null)

/** The home server couldn't be reached at all, so the phone's own data should be used. */
class ServerDownException(cause: Throwable? = null) : Exception("Your server didn't answer.", cause)

/**
 * Reaches the server through a reverse proxy with an ordinary certificate, or directly on its own port.
 * Directly, it shows a certificate it made itself, which no public authority vouches for. Instead it proves that it knows
 * the access code: [pair] checks that proof before the code is ever sent, and [pin] then holds the one extra certificate accepted.
 */
class ServerClient(http: OkHttpClient, private val address: () -> String, private val code: () -> String, private val pin: () -> String) {
    private val base = http
    private val http = http.trusting { fingerprint(it) == pin() }.newBuilder().readTimeout(6, TimeUnit.MINUTES).build()

    /** Returns the fingerprint to pin, or nothing when the certificate is publicly trusted. Throws if the server can't prove itself. */
    fun pair(): String {
        var seen = ""
        val request = Request.Builder().url(endpoint("health")).build()
        try {
            base.newCall(request).execute().use { r -> if (r.isSuccessful && r.header(PROOF) != null) return "" else throw ServerDownException() }
        } catch (e: SSLException) { /* Not a public certificate, so check the server's own proof. */ }
        catch (e: IOException) { throw ServerDownException(e) }
        try {
            base.trusting { seen = fingerprint(it); true }.newCall(request).execute().use { r ->
                val proof = r.header(PROOF) ?: throw ServerDownException()
                if (!MessageDigest.isEqual(proof.toByteArray(), proof(code(), seen).toByteArray())) throw LookupException(WRONG_CODE)
                return seen
            }
        } catch (e: IOException) { throw ServerDownException(e) }
    }

    fun check() { call("v1/check", "{}") }
    fun describeMeal(text: String) = call("v1/meal", json.encodeToString(MealRequest.serializer(), MealRequest(text)))
    fun readLabel(jpegBase64: String) = call("v1/label", json.encodeToString(LabelRequest.serializer(), LabelRequest(jpegBase64))).firstOrNull()
    fun restaurant(name: String, budget: Macros) = call("v1/restaurant", json.encodeToString(RestaurantRequest.serializer(), RestaurantRequest(name, budget)))

    private fun call(path: String, body: String): List<Food> {
        val request = Request.Builder().url(endpoint(path)).header("Authorization", "Bearer ${code()}")
            .post(body.toRequestBody("application/json".toMediaType())).build()
        try {
            http.newCall(request).execute().use { r ->
                val reply = try { json.decodeFromString(FoodsReply.serializer(), r.body?.string().orEmpty()) } catch (e: SerializationException) { null }
                if (r.isSuccessful && reply != null) return reply.foods
                if (r.code == 401) throw LookupException(WRONG_CODE)
                // A proxy in front of the server answers with these, and no reply we understand, when it is stopped.
                if (reply?.error == null) throw ServerDownException()
                throw LookupException(reply.error)
            }
        } catch (e: IOException) { throw ServerDownException(e) }
    }

    private fun endpoint(path: String) =
        (parseAddress(address()) ?: throw LookupException("The server address in Goals isn't valid.")).newBuilder().addPathSegments(path).build()

    data class Connection(val address: String, val pin: String)

    companion object {
        /** Finds a working way to the server. With no port in the address, tries a proxy on 443 and then the server's own port. */
        fun connect(http: OkHttpClient, typed: String, code: String): Connection {
            val bare = typed.trim().removePrefix("https://").trimEnd('/')
            val options = if (Regex(""":\d+$""").containsMatchIn(bare)) listOf(bare) else listOf("$bare:443", "$bare:$DEFAULT_PORT")
            var problem: Exception? = null
            for (address in options) {
                try {
                    val pin = ServerClient(http, { address }, { code }, { "" }).pair()
                    ServerClient(http, { address }, { code }, { pin }).check()
                    return Connection(address, pin)
                } catch (e: ServerDownException) { problem = problem ?: e }
                catch (e: LookupException) { problem = e }
            }
            throw problem!!
        }

        const val DEFAULT_PORT = 1987
        const val PROOF = "X-MacroTrack-Proof"
        private const val WRONG_CODE = "The access code doesn't match your server's. Check it under Goals."

        fun fingerprint(c: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(c.encoded).hex()
        fun proof(code: String, fingerprint: String) =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(code.toByteArray(), "HmacSHA256")) }.doFinal(fingerprint.toByteArray()).hex()
        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        /** Accepts certificates the device already trusts, plus any that [also] approves. */
        private fun OkHttpClient.trusting(also: (X509Certificate) -> Boolean): OkHttpClient {
            val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
                .trustManagers.filterIsInstance<X509TrustManager>().first()
            val trust = object : X509TrustManager {
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                    if (!also(chain[0])) system.checkServerTrusted(chain, type)
                }
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = throw CertificateException()
                override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
            }
            val names = hostnameVerifier
            val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
            return newBuilder().sslSocketFactory(context.socketFactory, trust)
                .hostnameVerifier { host, session -> also(session.peerCertificates[0] as X509Certificate) || names.verify(host, session) }.build()
        }

        private val json = Json { ignoreUnknownKeys = true }
        /** Accepts "food.example.com" as well as a full address. The port is 1987 unless one is given. */
        fun parseAddress(s: String): HttpUrl? {
            val full = s.trim().let { if ("://" in it) it else "https://$it" }
            val hasPort = Regex("""^[a-z]+://[^/]*:\d+(/|$)""", RegexOption.IGNORE_CASE).containsMatchIn(full)
            return full.toHttpUrlOrNull()?.let { if (hasPort) it else it.newBuilder().port(DEFAULT_PORT).build() }
        }
    }
}
