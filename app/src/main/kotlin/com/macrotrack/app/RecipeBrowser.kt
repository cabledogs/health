package com.macrotrack.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.macrotrack.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Sites that apps can't search, so the user looks around on them. */
internal val RecipeSites: List<Pair<String, (String) -> String>> = listOf(
    "Google" to { "https://www.google.com/search?q=" + Uri.encode("$it recipe") },
    "Allrecipes" to { "https://www.allrecipes.com/search?q=" + Uri.encode(it) },
)

/** Rounded down, so that 4.79 doesn't look like it passes. */
internal fun stars(r: Double) = String.format(Locale.US, "%.1f", Math.floor(r * 10 + 1e-6) / 10)

@Composable
internal fun Stars(p: WebPage) = Row(verticalAlignment = Alignment.CenterVertically) {
    val r = p.rating
    if (r == null) Muted("No rating on this page")
    else {
        Icon(Icons.Default.Star, null, Modifier.size(18.dp), tint = if (p.good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Text(" ${stars(r)} (${"%,d".format(p.ratings)})" + if (p.good) "" else ", below ${WebRecipes.GOOD}", fontWeight = FontWeight.Medium, color = if (p.good) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
    }
}

/** A website for finding a recipe on. When a recipe is open, its rating and nutrition show above it, ready to use. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RecipeBrowser(m: AppModel, start: String) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var recipe by remember { mutableStateOf<Pair<String, Recipe>?>(null) }
    LaunchedEffect(web) {
        val w = web ?: return@LaunchedEffect
        var seen = ""
        while (true) {
            val link = w.url.orEmpty(); val facts = w.ask(FACTS).orEmpty()
            if (link + facts.length != seen) { seen = link + facts.length; recipe = withContext(Dispatchers.Default) { if ("Recipe" in facts) runCatching { RecipeReader.parse(facts) }.getOrNull()?.takeIf { it.ingredients.isNotEmpty() }?.let { link to it } else null } }
            delay(1000)
        }
    }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: run { m.recipeSite = null } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(4.dp)) {
                TextButton({ m.recipeSite = null }, contentPadding = PaddingValues(0.dp)) { Text("Close") }
                val r = recipe
                if (r == null) Muted("Open a recipe to see its rating and macros here.") else FoundRecipe(m, r.first, r.second)
            }
            AndroidView({ c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    settings.allowFileAccess = false; settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        // Links that open other apps do nothing.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme !in setOf("http", "https")
                    }
                    loadUrl(start); web = this
                }
            }, Modifier.fillMaxWidth().weight(1f), onRelease = { it.destroy() })
        }
    }
}

@Composable
internal fun FoundRecipe(m: AppModel, link: String, r: Recipe) {
    val site = Uri.parse(link).host.orEmpty().removePrefix("www.")
    val idea = remember(link, r) { WebRecipes.idea(r, link, site) }
    var adding by remember(link) { mutableStateOf(false) }
    Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 2)
    Stars(WebPage(link, site, rating = r.rating, ratings = r.ratings))
    if (m.planner.avoided.forbids(r.ingredients)) Text("Has something you avoid", color = MaterialTheme.colorScheme.error)
    if (idea == null) {
        Muted("This page doesn't list its nutrition.")
        Button({ m.recipeSite = null; m.useRecipe(r) }) { Text("Work it out") }
    } else {
        val t = idea.total
        Text("${t.kcal.roundToInt()} cal, ${t.protein.roundToInt()} g protein, ${t.carbs.roundToInt()} g carbs, ${t.fat.roundToInt()} g fat")
        val kept = m.keptIdeas.any { it.name == idea.name }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button({ adding = true }) { Text("Add to plan") }
            TextButton({ m.keepIdea(idea) }) { Text(if (kept) "Saved" else "Save") }
            TextButton({ m.recipeSite = null; m.cookIdea(idea) }) { Text("Log it") }
        }
        if (adding) AddToPlan(m, idea, null) { adding = false }
    }
}

/** What the page tells search engines, which is where recipes put their rating and nutrition. */
private const val FACTS = """Array.from(document.querySelectorAll('script[type="application/ld+json"]')).map(function(e){ return e.outerHTML }).join('').slice(0, 2000000)"""

// ---- Pictures ----

private val pictures = object : LruCache<String, Bitmap>(24_000_000) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
private var pictureHttp: OkHttpClient? = null
/** Keeps pictures on the phone, so each is downloaded once. */
@Synchronized private fun pictureHttp(cache: File) = pictureHttp ?: OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).cache(Cache(File(cache, "pictures"), 60_000_000)).build().also { pictureHttp = it }

/** Null until it has loaded, and for good when it can't be had. */
@Composable
private fun webPicture(url: String): Bitmap? {
    val cache = LocalContext.current.cacheDir
    var picture by remember(url) { mutableStateOf(pictures.get(url)) }
    LaunchedEffect(url) {
        if (picture == null) picture = withContext(Dispatchers.IO) { runCatching {
            pictureHttp(cache).newCall(Request.Builder().url(url).cacheControl(CacheControl.Builder().maxStale(90, TimeUnit.DAYS).build()).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val source = r.body!!.source(); if (source.request(12_000_001)) return@use null
                val bytes = source.readByteArray()
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
                var step = 1; while (size.outWidth / (step * 2) >= 600) step *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = step })
            }
        }.getOrNull() }?.also { pictures.put(url, it) }
    }
    return picture
}

@Composable
private fun picture(i: PlanIdea): Bitmap? { val url = if (i.page != null) i.page!!.image else BookPicture.of(i.name)?.image; return if (url != null) webPicture(url) else null }

/** A small picture beside a recipe's name. Takes no room when there isn't one. */
@Composable
internal fun Thumb(i: PlanIdea, size: Int = 72) {
    picture(i)?.let { Image(it.asImageBitmap(), null, Modifier.padding(end = 12.dp).size(size.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) }
}

/** The same picture across the card of an opened recipe. */
@Composable
internal fun BigPicture(i: PlanIdea) {
    val open = LocalUriHandler.current
    picture(i)?.let {
        Image(it.asImageBitmap(), null, Modifier.padding(top = 8.dp).fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        if (i.page == null) BookPicture.of(i.name)?.let { p -> Text("Photo of a similar dish: ${p.title}, ${p.site}", Modifier.fillMaxWidth().clickable(onClickLabel = "Open that recipe") { runCatching { open.openUri(p.link) } }.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
    }
}
