package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An AI on the same machine or network, run by llama.cpp or anything else that speaks the OpenAI chat format. */
class LocalAi(http: OkHttpClient, base: String, private val seconds: Long = 30) {
    private val http = http.newBuilder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES).build()
    private val url = base.trimEnd('/').removeSuffix("/v1") + "/v1/chat/completions"

    /** The answer as JSON in the shape of [schema]. */
    fun ask(prompt: String, photos: List<Attachment>, schema: JsonObject, seconds: Long = this.seconds): JsonObject {
        val body = buildJsonObject {
            put("temperature", 0); put("max_tokens", 1500)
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
            http.newBuilder().callTimeout(maxOf(1, until - System.nanoTime()), TimeUnit.NANOSECONDS).build().newCall(request).execute().use { r ->
                val text = r.body?.string().orEmpty()
                // It has just started, so waiting beats giving up.
                if (r.code == 503 && "Loading model" in text && System.nanoTime() < until) { Thread.sleep(1000); return@use }
                if (!r.isSuccessful) throw LookupException("Your own AI had a problem (${r.code}): ${text.take(200)}")
                return runCatching {
                    val choice = Json.parseToJsonElement(text).jsonObject["choices"].arr().first().jsonObject
                    Json.parseToJsonElement(choice["message"].obj()!!["content"].str()!!).jsonObject
                }.getOrElse { throw LookupException("Your own AI's answer couldn't be read.") }
            }
        } catch (e: IOException) { throw LookupException(if (e is java.io.InterruptedIOException) "Your own AI took too long to answer." else "Your own AI didn't answer at $url.", e) }
    }

    companion object {
        /** Whether the calories fit the carbs, fat and protein. Fiber counts as carbs but hardly adds calories, so they may be lower. */
        fun addsUp(m: Macros): Boolean {
            val fixed = m.fat * 9 + m.protein * 4
            return m.kcal <= (fixed + m.carbs * 4) * 1.15 + 15 && m.kcal >= fixed * 0.85 - 15
        }
    }
}
