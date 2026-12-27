package com.macrotrack.core

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Runs on the home server, which holds the Anthropic API key. Calls the Messages API over plain HTTP.
 */
class ClaudeClient(http: OkHttpClient, private val apiKey: () -> String, private val base: String = "https://api.anthropic.com") {
    // Searching a restaurant's menu can take a few minutes.
    private val http = http.newBuilder().readTimeout(5, TimeUnit.MINUTES).callTimeout(8, TimeUnit.MINUTES).build()

    fun describeMeal(text: String): List<Food> = foods(ask(
        "Work out the foods in this spoken meal log and estimate nutrition for each. Speech recognition may have misheard words. " +
            "Give nutrition per serving, and set quantity to the number of servings eaten. Use label or published values for named brands " +
            "and restaurants, and typical US portions when no amount is given. Return an empty list if no food is mentioned.\n\n" +
            "<spoken_log>\n$text\n</spoken_log>", foodSchema, "low"), "Claude estimate")

    fun readLabel(jpegBase64: String): Food? = foods(ask(
        "Read this nutrition label. Return one food with the values for one serving exactly as printed, quantity 1. If the product name " +
            "isn't visible, use an empty name. Return an empty list if there is no readable nutrition label.",
        foodSchema, "low", jpegBase64), "Label photo").firstOrNull()

    fun restaurant(name: String, budget: Macros): List<Food> = foods(ask(
        "Find what someone can order at the restaurant below within this budget for one meal: ${budget.kcal.toInt()} kcal, " +
            "${budget.carbs.toInt()} g carbs, ${budget.fat.toInt()} g fat, and up to ${budget.protein.toInt()} g protein.\n" +
            "Search the web for its current menu and nutrition, preferring the restaurant's own nutrition page. Suggest up to 8 varied meals; " +
            "each can combine items or include changes such as no mayo, written in the name. Give totals for the whole meal, quantity 1. " +
            "In note, say 'Published nutrition' if the numbers come from the restaurant, or 'Estimate' plus the reason if they don't. " +
            "Return an empty list if you can't identify the restaurant.\n\n<restaurant>\n$name\n</restaurant>",
        foodSchema, "medium", search = true), "Claude web search")

    private fun foods(result: JsonObject, source: String) = result["foods"].arr().mapNotNull { e ->
        val o = e.obj() ?: return@mapNotNull null
        fun n(k: String) = (o[k].num() ?: 0.0).coerceAtLeast(0.0)
        Food(o["name"].str().orEmpty(), o["serving"].str()?.ifBlank { null } ?: "1 serving", Macros(n("kcal"), n("carbs_g"), n("fat_g"), n("protein_g")),
            n("quantity").takeIf { it > 0 } ?: 1.0, source, o["note"].str()?.ifBlank { null })
    }

    private fun ask(prompt: String, schema: JsonObject, effort: String, image: String? = null, search: Boolean = false): JsonObject {
        val messages = mutableListOf<JsonElement>(buildJsonObject {
            put("role", "user")
            putJsonArray("content") {
                if (image != null) addJsonObject {
                    put("type", "image")
                    putJsonObject("source") { put("type", "base64"); put("media_type", "image/jpeg"); put("data", image) }
                }
                addJsonObject { put("type", "text"); put("text", prompt) }
            }
        })
        var container: String? = null
        repeat(5) {
            val response = post(buildJsonObject {
                put("model", MODEL)
                put("max_tokens", 16000)
                put("fallbacks", "default")
                putJsonObject("output_config") {
                    put("effort", effort)
                    putJsonObject("format") { put("type", "json_schema"); put("schema", schema) }
                }
                if (search) putJsonArray("tools") {
                    addJsonObject { put("type", "web_search_20260318"); put("name", "web_search"); put("max_uses", 5) }
                }
                container?.let { put("container", it) }
                put("messages", JsonArray(messages.toList()))
            })
            container = response["container"].obj()?.get("id").str() ?: container
            val content = response["content"].arr()
            when (val stop = response["stop_reason"].str()) {
                // A long search pauses; sending the turn back unchanged resumes it.
                "pause_turn" -> messages += buildJsonObject { put("role", "assistant"); put("content", JsonArray(content)) }
                "end_turn" -> {
                    val text = content.mapNotNull { it.obj() }.lastOrNull { it["type"].str() == "text" }?.get("text").str()
                    return runCatching { Json.parseToJsonElement(text.orEmpty()).jsonObject }
                        .getOrElse { throw LookupException("Claude's answer couldn't be read. Try again.") }
                }
                "refusal" -> throw LookupException("Claude couldn't help with that one. Try rewording it.")
                else -> throw LookupException("Claude didn't finish its answer ($stop). Try again.")
            }
        }
        throw LookupException("The search took too long. Try again.")
    }

    private fun post(body: JsonObject): JsonObject {
        val request = Request.Builder().url("$base/v1/messages")
            .header("x-api-key", apiKey()).header("anthropic-version", "2023-06-01")
            .header("anthropic-beta", "server-side-fallback-2026-07-01")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        try {
            http.newCall(request).execute().use { r ->
                val parsed = runCatching { Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject }.getOrNull()
                if (r.isSuccessful && parsed != null) return parsed
                throw LookupException(when (r.code) {
                    401 -> "The server's Anthropic API key was not accepted. Check the .env file."
                    429 -> "The server's Anthropic account hit its rate limit. Wait a minute and try again."
                    in 500..599 -> "Claude is busy right now. Try again shortly."
                    else -> "Claude returned an error: " + (parsed?.get("error").obj()?.get("message").str() ?: "code ${r.code}")
                })
            }
        } catch (e: IOException) {
            throw LookupException("Couldn't reach Claude. Check your connection.", e)
        }
    }

    companion object {
        const val MODEL = "claude-opus-5-6"
        private val foodSchema = buildJsonObject {
            put("type", "object"); put("additionalProperties", false)
            putJsonArray("required") { add("foods") }
            putJsonObject("properties") {
                putJsonObject("foods") {
                    put("type", "array")
                    putJsonObject("items") {
                        put("type", "object"); put("additionalProperties", false)
                        val text = listOf("name", "serving", "note")
                        val numbers = listOf("quantity", "kcal", "carbs_g", "fat_g", "protein_g")
                        putJsonArray("required") { (text + numbers).forEach { add(it) } }
                        putJsonObject("properties") {
                            text.forEach { putJsonObject(it) { put("type", "string") } }
                            numbers.forEach { putJsonObject(it) { put("type", "number") } }
                        }
                    }
                }
            }
        }
    }
}
