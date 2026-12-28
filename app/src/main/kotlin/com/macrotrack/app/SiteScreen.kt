package com.macrotrack.app

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

/** Some websites only open for people. Here the user finds the menu themselves, and the app sends what's on screen to the server. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteScreen(m: AppModel, site: SiteToOpen) {
    var web by remember { mutableStateOf<WebView?>(null) }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: run { m.site = null } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Column(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
                Text("This website only opens for people. Go to the page with the menu, then tap the button. Repeat for each page of it, such as lunch and dinner.")
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    TextButton({ m.site = null }) { Text("Close") }
                    Button({
                        web?.let { w -> w.evaluateJavascript(PAGE) { r -> runCatching { Json.parseToJsonElement(r).jsonPrimitive.content }.getOrNull()?.takeIf { it.length > 100 }?.let { m.site = site.copy(link = w.url ?: site.link); m.readSite(it) } } }
                    }) { Text("Read this menu") }
                }
            }
            AndroidView({ c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    settings.allowFileAccess = false; settings.allowContentAccess = false
                    // Without this, links open in the browser.
                    webViewClient = WebViewClient(); loadUrl(site.link); web = this
                }
            }, Modifier.fillMaxWidth().weight(1f), onRelease = { it.destroy() })
        }
    }
}

/** The page without its scripts and styles, but with the data it has for search engines. */
private const val PAGE = "(function(){var d=document.documentElement.cloneNode(true);d.querySelectorAll('script:not([type=\"application/ld+json\"]),style,svg,noscript,iframe').forEach(function(e){e.remove()});return d.outerHTML.slice(0,3000000)})()"
