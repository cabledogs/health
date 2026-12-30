package com.macrotrack.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * A web page for managing accounts from home. It has a port of its own, which isn't meant to be forwarded, and also refuses requests that came through a
 * reverse proxy or used a domain name. It has its own password, chosen once with a code that only the server's owner can see.
 */
class Admin(folder: File, private val accounts: Accounts, port: Int, clock: () -> Long = System::currentTimeMillis) {
    private val owner = AdminAccount(folder, clock)
    private val http = HttpServer.create(InetSocketAddress(port), 0).apply {
        executor = Executors.newFixedThreadPool(3) { Thread(it, "admin").apply { isDaemon = true } }
        createContext("/") { x -> try { handle(x) } catch (e: Exception) { println("The account page had a problem: $e"); runCatching { page(x, 500, "Problem", "<p>That didn't work. The server's log has the details.</p>") } } finally { x.close() } }
    }
    val port get() = http.address.port
    fun start() { http.start(); owner.code()?.let { println("The account page is at http://<this server's address>:$port. Its setup code is $it") } }
    fun stop() = http.stop(0)

    private fun handle(x: HttpExchange) {
        val h = x.responseHeaders
        h["Content-Security-Policy"] = "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"
        h["X-Content-Type-Options"] = "nosniff"; h["Cache-Control"] = "no-store"; h["Referrer-Policy"] = "same-origin"
        val host = x.requestHeaders.getFirst("Host").orEmpty()
        if (!isHome(x, host)) return page(x, 403, "Only at home", "<p>This page opens only on your home network, by the server's own address, such as http://192.168.1.10:1988.</p>")
        val path = x.requestURI.path
        val post = x.requestMethod == "POST"
        if (x.requestMethod != "GET" && !post) return page(x, 405, "Not possible", "")
        // Another website open in the same browser can't send these forms.
        if (post && x.requestHeaders.getFirst("Origin") != "http://$host") return page(x, 403, "Not possible", "<p>Go back and reload the page.</p>")
        val form = if (post) form(x.requestBody.readNBytes(5000).decodeToString()) else emptyMap()
        fun f(k: String) = form[k].orEmpty()

        if (!owner.exists) {
            owner.code()
            if (!post) return setup(x)
            if (f("password") != f("again")) return setup(x, "Those passwords don't match.")
            try { if (!owner.create(f("code"), f("password"))) return setup(x, "That code isn't right.") }
            catch (e: IllegalArgumentException) { return setup(x, e.message) }
            catch (e: Accounts.TooManyTries) { return setup(x, TOO_MANY) }
            return signIn(x, f("password"))
        }
        val cookie = x.requestHeaders.getFirst("Cookie").orEmpty().split(';').map { it.trim() }.firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=')
        if (cookie == null || !owner.signedIn(cookie)) return if (post && path == "/signin") signIn(x, f("password")) else signInPage(x)

        if (!post) return users(x, DONE[x.requestURI.query.orEmpty().substringAfter("done=", "")])
        when (path) {
            "/add", "/password" -> {
                val name = f("name").trim().lowercase(); val exists = name in accounts.users()
                // Adding someone must never quietly change another person's password.
                if (path == "/add" && exists) return users(x, problem = "There's already an account called $name.", typed = name)
                if (path == "/password" && !exists) return users(x, problem = "There's no account called $name.")
                try { accounts.save(name, f("password")) } catch (e: IllegalArgumentException) { return users(x, problem = e.message, typed = if (path == "/add") name else "") }
                to(x, if (exists) "changed" else "added")
            }
            "/remove" -> if (accounts.remove(f("name"))) to(x, "removed") else users(x, problem = "There's no account called ${f("name")}.")
            "/signout" -> { owner.signOut(cookie); to(x, "") }
            else -> to(x, "")
        }
    }

    private fun isHome(x: HttpExchange, host: String): Boolean {
        val from = x.remoteAddress.address
        val near = from.isLoopbackAddress || from.isSiteLocalAddress || from.isLinkLocalAddress || from.address.let { it.size == 16 && it[0].toInt() and 254 == 252 || it.size == 4 && it[0].toInt() == 100 && it[1].toInt() and 192 == 64 }
        val name = host.replace(Regex(":\\d+$"), "").lowercase()
        // A web address of someone else's that points here would carry its own name.
        val direct = Regex("\\d{1,3}(\\.\\d{1,3}){3}|\\[[0-9a-f:]+]|[a-z0-9-]+|[a-z0-9-]+\\.(local|lan|home|internal)").matches(name)
        return near && direct && PROXIED.none { x.requestHeaders.containsKey(it) }
    }

    private fun signIn(x: HttpExchange, password: String) {
        val token = try { owner.signIn(password) } catch (e: Accounts.TooManyTries) { return signInPage(x, TOO_MANY) }
        println(if (token == null) "Failed sign-in to the account page" else "Signed in to the account page")
        if (token == null) return signInPage(x, "That password isn't right.")
        x.responseHeaders.add("Set-Cookie", "$COOKIE=$token; HttpOnly; SameSite=Strict; Path=/")
        to(x, "")
    }

    private fun to(x: HttpExchange, done: String) { x.responseHeaders["Location"] = if (done.isEmpty()) "/" else "/?done=$done"; x.sendResponseHeaders(303, -1) }

    // ---- Pages ----

    private fun setup(x: HttpExchange, problem: String? = null) = page(x, if (problem == null) 200 else 400, "Set up this page", """${bad(problem)}
<p>Choose a password for this page. It's separate from the passwords people use in the app.</p>
<form method="post" action="/setup" class="card">
<label>Setup code<input name="code" required autocomplete="off" autocapitalize="characters"></label><small>The update script shows it when it finishes. It's also in the container's log.</small>
<label>New password<input name="password" type="password" required minlength="10" autocomplete="new-password"></label><small>At least 10 characters</small>
<label>Same password again<input name="again" type="password" required autocomplete="new-password"></label>
<button>Save</button></form>""")

    private fun signInPage(x: HttpExchange, problem: String? = null) = page(x, if (problem == null) 200 else 401, "Sign in", """${bad(problem)}
<form method="post" action="/signin" class="card"><label>This page's password<input name="password" type="password" required autofocus autocomplete="current-password"></label><button>Sign in</button></form>
<p><small>Forgot it? Run <code>docker exec macrotrack-server admin reset</code> on the server to choose a new one.</small></p>""")

    private fun users(x: HttpExchange, done: String? = null, problem: String? = null, typed: String = "") {
        val names = accounts.users().keys.sorted()
        page(x, if (problem == null) 200 else 400, "People", """${bad(problem)}${done?.let { "<p class=\"good\" role=\"status\">${safe(it)}</p>" }.orEmpty()}
<h2>Add someone</h2>
<form method="post" action="/add" class="card">
<label>Username<input name="name" value="${safe(typed)}" required minlength="2" maxlength="32" autocomplete="off" autocapitalize="none" spellcheck="false"></label><small>Letters, numbers, dots, dashes and underscores</small>
<label>Password<input name="password" required minlength="10" autocomplete="off" autocapitalize="none" spellcheck="false"></label><small>At least 10 characters. You can see it here so you can pass it on.</small>
<button>Add</button></form>
<h2>Accounts</h2>
${if (names.isEmpty()) "<p>Nobody yet.</p>" else names.joinToString("\n") { n -> """<div class="card"><strong>${safe(n)}</strong>
<details><summary>Change password</summary><form method="post" action="/password"><input type="hidden" name="name" value="${safe(n)}"><label>New password for ${safe(n)}<input name="password" required minlength="10" autocomplete="off" autocapitalize="none" spellcheck="false"></label><small>Their phones will have to sign in again.</small><button>Change password</button></form></details>
<details><summary>Remove</summary><form method="post" action="/remove"><input type="hidden" name="name" value="${safe(n)}"><p>${safe(n)} will be signed out, and their friends and what they were sent will be deleted. Their diary stays on their phone.</p><button class="danger">Remove ${safe(n)}</button></form></details></div>""" }}
<form method="post" action="/signout"><button class="plain">Sign out</button></form>""")
    }

    private fun bad(problem: String?) = problem?.let { "<p class=\"bad\" role=\"alert\">${safe(it)}</p>" }.orEmpty()
    private fun safe(s: String) = s.take(200).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun page(x: HttpExchange, status: Int, title: String, body: String) {
        val out = "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>$title - MacroTrack</title><style>$STYLE</style></head><body><main><header>MacroTrack server</header><h1>$title</h1>$body</main></body></html>".toByteArray()
        x.responseHeaders["Content-Type"] = "text/html; charset=utf-8"
        x.sendResponseHeaders(status, out.size.toLong()); x.responseBody.write(out)
    }

    private fun form(body: String): Map<String, String> = body.split('&').filter { '=' in it }.associate { p -> p.split('=', limit = 2).map { URLDecoder.decode(it, "UTF-8") }.let { it[0] to it[1] } }
    private operator fun com.sun.net.httpserver.Headers.set(k: String, v: String) = set(k, v)

    companion object {
        const val PORT = 1988
        private const val COOKIE = "macrotrack_admin"
        private const val TOO_MANY = "Too many wrong tries. Wait 15 minutes and try again."
        private val PROXIED = listOf("X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto", "X-Real-IP", "Forwarded", "Via", "CF-Connecting-IP")
        private val DONE = mapOf("added" to "Added. They can sign in to the app now.", "changed" to "Password changed.", "removed" to "Removed.")
        private const val STYLE = """:root{color-scheme:light dark;--bg:#fff;--card:#f5f6f8;--text:#17191d;--muted:#5a6068;--line:#8a9099;--blue:#1d5bd7;--on:#fff;--red:#b3261e;--good:#146c2e}
@media(prefers-color-scheme:dark){:root{--bg:#121417;--card:#1d2025;--text:#e6e8eb;--muted:#a7adb5;--line:#7b828c;--blue:#a9c4ff;--on:#0b2a66;--red:#ffb4ab;--good:#8fd6a0}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:16px/1.5 system-ui,sans-serif}main{max-width:32rem;margin:0 auto;padding:1.5rem 1rem 4rem}
header{color:var(--muted)}h1{margin:.1rem 0 1rem;font-size:1.8rem}h2{font-size:1.15rem;margin:2rem 0 .6rem}.card{background:var(--card);border-radius:14px;padding:1rem;margin:0 0 .8rem;overflow-wrap:anywhere}
label{display:block;margin-top:.8rem;font-weight:600}.card>label:first-child{margin-top:0}input{display:block;width:100%;margin-top:.3rem;padding:.7rem;font:inherit;color:inherit;background:var(--bg);border:1px solid var(--line);border-radius:10px}
small{color:var(--muted)}label+small{display:block}button{margin-top:1rem;min-height:44px;padding:.5rem 1.3rem;font:inherit;font-weight:600;border:0;border-radius:22px;background:var(--blue);color:var(--on);cursor:pointer}
button.danger{background:var(--red);color:var(--bg)}button.plain{background:none;color:var(--blue);padding-left:0}summary{cursor:pointer;color:var(--blue);padding:.6rem 0 .2rem}:focus-visible{outline:3px solid var(--blue);outline-offset:2px}
.bad{color:var(--red);font-weight:600}.good{color:var(--good);font-weight:600}"""
    }
}

/** The password for the account page, kept apart from the app's accounts. */
class AdminAccount(folder: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val own = File(folder, "admin").apply { mkdirs() }
    private val codeFile = File(folder, "admin-code")
    private val accounts = Accounts(own, clock)
    private val wrong = ArrayList<Long>()
    val exists get() = accounts.users().isNotEmpty()

    /** The code for choosing the password, or null when that's done. */
    @Synchronized fun code(): String? {
        if (exists) return null
        if (!codeFile.exists()) replaceFile(codeFile, SecureRandom().let { r -> (1..10).map { LETTERS[r.nextInt(LETTERS.length)] }.joinToString("") })
        return codeFile.readText().trim()
    }

    @Synchronized fun create(typed: String, password: String): Boolean {
        val right = code() ?: return false
        wrong.removeIf { clock() - it > Accounts.WINDOW }
        if (wrong.size >= Accounts.MAX_FAILURES) throw Accounts.TooManyTries()
        if (!MessageDigest.isEqual(typed.filter { it.isLetterOrDigit() }.uppercase().toByteArray(), right.toByteArray())) { wrong += clock(); return false }
        accounts.save(NAME, password); codeFile.delete()
        return true
    }

    @Synchronized fun reset(): String { accounts.remove(NAME); codeFile.delete(); return code()!! }
    fun signIn(password: String) = accounts.login(NAME, password)
    fun signedIn(token: String) = accounts.userFor(token) != null
    fun signOut(token: String) = accounts.logout(token)
    private companion object { const val NAME = "admin"; const val LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" }
}

/** admin reset | admin code */
fun adminCommand(args: List<String>, folder: File): Int {
    val a = AdminAccount(folder)
    when (args.firstOrNull()) {
        "reset" -> println("Open the account page and choose a new password with this setup code: ${a.reset()}")
        "code" -> println(a.code()?.let { "The account page's setup code is $it" } ?: "The account page already has a password. To choose a new one: admin reset")
        else -> { println("admin code    show the account page's setup code\nadmin reset   choose a new password for the account page"); return 1 }
    }
    return 0
}
