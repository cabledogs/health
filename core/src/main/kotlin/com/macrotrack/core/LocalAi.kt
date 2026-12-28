package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read

/** An AI on the same machine or network, run by llama.cpp or anything else that speaks the OpenAI chat format. */
class LocalAi(http: OkHttpClient, base: String, private val seconds: Long = 30) {
    private val http = http.newBuilder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES).build()
    private val root = base.trimEnd('/').removeSuffix("/v1")
    private val url = "$root/v1/chat/completions"

    // ---- Letting go of the memory ----

    /** Questions share it, and unloading needs it alone. */
    private val inUse = ReentrantReadWriteLock()
    private val timer by lazy { Executors.newSingleThreadScheduledExecutor { Thread(it, "ai idle").apply { isDaemon = true } } }
    private var idleMillis = 0L
    private var next: ScheduledFuture<*>? = null

    /** From now on, unloads the AI once nobody has needed it for this long. It loads again by itself with the next question. */
    fun unloadAfter(time: Long, unit: TimeUnit) { idleMillis = unit.toMillis(time); used() }

    @Synchronized private fun used() { if (idleMillis > 0) { next?.cancel(false); next = timer.schedule(::unload, idleMillis, TimeUnit.MILLISECONDS) } }

    /** Does nothing while a question is being answered, or with an AI that can't unload. */
    fun unload() {
        if (!inUse.writeLock().tryLock()) return
        try {
            val body = buildJsonObject { put("model", MODEL) }.toString().toRequestBody("application/json".toMediaType())
            http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build().newCall(Request.Builder().url("$root/models/unload?wait=1").post(body).build()).execute().close()
        } catch (_: IOException) { } finally { inUse.writeLock().unlock() }
    }

    /** Whether it takes up memory now. Null when the AI doesn't say. */
    fun loaded(): Boolean? = try {
        http.newBuilder().callTimeout(5, TimeUnit.SECONDS).build().newCall(Request.Builder().url("$root/models").build()).execute().use { r ->
            val it = Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["data"].arr().mapNotNull { it.obj() }.firstOrNull { it["id"].str() == MODEL }
            it?.get("status").obj()?.get("value").str()?.let { it != "unloaded" }
        }
    } catch (_: Exception) { null }

    /** How many people are waiting for an answer, and the menu reading that has to make way for them. */
    private val waiting = AtomicInteger()
    @Volatile private var menu: Call? = null

    /** The answer as JSON in the shape of [schema]. The AI does one thing at a time, so work nobody is [waiting] for stops when someone asks something, and starts over afterwards. */
    fun ask(prompt: String, photos: List<Attachment>, schema: JsonObject, seconds: Long = this.seconds, maxTokens: Int = 1500, waiting: Boolean = true): JsonObject {
        if (waiting) {
            this.waiting.incrementAndGet(); menu?.cancel()
            try { return send(prompt, photos, schema, seconds, maxTokens) } finally { this.waiting.decrementAndGet() }
        }
        while (true) {
            while (this.waiting.get() > 0) Thread.sleep(300)
            try { return send(prompt, photos, schema, seconds, maxTokens, background = true) } catch (e: MadeWay) { Thread.sleep(300) }
        }
    }

    private class MadeWay : Exception()

    private fun send(prompt: String, photos: List<Attachment>, schema: JsonObject, seconds: Long, maxTokens: Int, background: Boolean = false): JsonObject = try { inUse.read { answer(prompt, photos, schema, seconds, maxTokens, background) } } finally { used() }

    private fun answer(prompt: String, photos: List<Attachment>, schema: JsonObject, seconds: Long, maxTokens: Int, background: Boolean): JsonObject {
        val body = buildJsonObject {
            put("model", MODEL); put("temperature", 0); put("max_tokens", maxTokens)
            putJsonArray("messages") { addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    photos.forEach { p -> addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:${p.type};base64,${p.base64}") } } }
                    addJsonObject { put("type", "text"); put("text", prompt) }
                }
            } }
            putJsonObject("response_format") { put("type", "json_schema"); putJsonObject("json_schema") { put("name", "answer"); put("strict", true); put("schema", schema) } }
        }
        val request = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (true) try {
            http.newBuilder().callTimeout(maxOf(1, until - System.nanoTime()), TimeUnit.NANOSECONDS).build().newCall(request).also { c -> if (background) { menu = c; if (waiting.get() > 0) throw MadeWay() } }.execute().use { r ->
                val text = r.body?.string().orEmpty()
                // It has just started, so waiting beats giving up.
                if (r.code == 503 && "Loading model" in text && System.nanoTime() < until) { Thread.sleep(1000); return@use }
                if (!r.isSuccessful) throw LookupException("Your own AI had a problem (${r.code}): ${text.take(200)}")
                return runCatching {
                    val choice = Json.parseToJsonElement(text).jsonObject["choices"].arr().first().jsonObject
                    Json.parseToJsonElement(choice["message"].obj()!!["content"].str()!!).jsonObject
                }.getOrElse { throw LookupException("Your own AI's answer couldn't be read.") }
            }
        } catch (e: IOException) {
            if (background && menu?.isCanceled() == true && e !is java.io.InterruptedIOException || background && waiting.get() > 0) throw MadeWay()
            throw LookupException(if (e is java.io.InterruptedIOException) "Your own AI took too long to answer." else "Your own AI didn't answer at $url.", e)
        }
    }

    companion object {
        /** What server/ai.ini calls it. An AI that runs only one model ignores the name. */
        const val MODEL = "macrotrack"

        /** Whether the calories fit the carbs, fat and protein. Fiber counts as carbs but hardly adds calories, so they may be lower. */
        fun addsUp(m: Macros): Boolean {
            val fixed = m.fat * 9 + m.protein * 4
            return m.kcal <= (fixed + m.carbs * 4) * 1.15 + 15 && m.kcal >= fixed * 0.85 - 15
        }
    }
}
