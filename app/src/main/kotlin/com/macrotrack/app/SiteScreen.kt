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
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.resume

/** Some websites only open for people. Here the user finds the menu themselves, and the app sends what's on screen to the server. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteScreen(m: AppModel, site: SiteToOpen) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var reading by remember { mutableStateOf(false) }
    if (reading) LaunchedEffect(Unit) {
        val w = web ?: return@LaunchedEffect
        val from = w.url ?: site.link
        w.evaluateJavascript(COLLECT, null)
        var html: String? = null
        for (i in 1..40) { delay(400); html = w.ask("window.macrotrack"); if (html != null) break }
        // A page that blocks this can still be read by itself.
        if (html == null) html = w.ask("document.documentElement.outerHTML.slice(0,3000000)")
        reading = false
        html?.takeIf { it.length > 100 }?.let { m.site = site.copy(link = from); m.readSite(it) }
    }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: run { m.site = null } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Column(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
                Text("This website only opens for people. Once it has opened, go to its menu page and tap the button. Other menu pages it links to, such as lunch and dinner, are read along with it.")
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    TextButton({ m.site = null }) { Text("Close") }
                    Button({ reading = true }, enabled = !reading) { Text(if (reading) "Reading" else "Read this menu") }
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

internal suspend fun WebView.ask(script: String): String? = suspendCancellableCoroutine { c -> evaluateJavascript(script) { r -> c.resume(runCatching { Json.parseToJsonElement(r).jsonPrimitive.contentOrNull }.getOrNull()) } }

/**
 * Collects this page and the menu pages of the same site that it links to, as the visitor's own browser sees them, and leaves them in window.macrotrack.
 * Scripts and styles are left out, but not the data for search engines.
 */
internal const val COLLECT = """(function(){
  window.macrotrack = null;
  function clean(d){ d.querySelectorAll('script:not([type="application/ld+json"]),style,svg,noscript,iframe').forEach(function(e){ e.remove() }); return d.outerHTML.slice(0, 1500000) }
  var yes = /menu|nutrition|breakfast|brunch|lunch|dinner|dessert|kids/i, no = /drink|wine|beer|cocktail|beverage|catering|gift|career|order|reserv|\.(pdf|jpe?g|png|webp)$/i, here = location.href.split('#')[0], links = [];
  document.querySelectorAll('a[href]').forEach(function(a){
    var u = a.href.split('#')[0], path = a.pathname + ' ' + (a.textContent || '').trim().slice(0, 40);
    if (a.origin === location.origin && u !== here && links.indexOf(u) < 0 && yes.test(path) && !no.test(path)) links.push(u)
  });
  var pages = [clean(document.documentElement.cloneNode(true))];
  Promise.all(links.slice(0, 6).map(function(u){
    var stop = new AbortController(); setTimeout(function(){ stop.abort() }, 12000);
    return fetch(u, {credentials: 'same-origin', signal: stop.signal}).then(function(r){ return r.ok ? r.text() : '' }).then(function(t){ return t && clean(new DOMParser().parseFromString(t, 'text/html').documentElement) }).catch(function(){ return '' })
  })).then(function(more){ window.macrotrack = pages.concat(more.filter(Boolean)).join('\n').slice(0, 5000000) });
})()"""
