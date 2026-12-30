package com.macrotrack.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

@Serializable data class User(val salt: String, val hash: String)
@Serializable data class Login(val user: String, val salt: String)

/**
 * Accounts live in users.json, written by the account command and the account page, and sign-ins in sessions.json, written only by the server.
 * Neither holds a password or a usable token. A sign-in remembers the salt of its account, so changing a password ends it.
 */
class Accounts(folder: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val usersFile = File(folder, "users.json")
    private val sessionsFile = File(folder, "sessions.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val random = SecureRandom()
    private val failures = HashMap<String, MutableList<Long>>()

    fun users(): Map<String, User> = if (usersFile.exists()) json.decodeFromString(usersFile.readText()) else emptyMap()
    private fun sessions(): Map<String, Login> = if (sessionsFile.exists()) json.decodeFromString(sessionsFile.readText()) else emptyMap()

    /** Creates an account, or changes the password of an existing one. */
    @Synchronized fun save(name: String, password: String) {
        val user = clean(name)
        require(Regex("[a-z0-9._-]{2,32}").matches(user)) { "Use 2 to 32 letters, numbers, dots, dashes or underscores for the username." }
        require(password.length >= 10) { "Use at least 10 characters for the password." }
        val salt = token()
        replaceFile(usersFile, json.encodeToString(users() + (user to User(salt, hash(password, salt)))))
    }

    @Synchronized fun remove(name: String): Boolean {
        val all = users()
        if (clean(name) !in all) return false
        replaceFile(usersFile, json.encodeToString(all - clean(name)))
        return true
    }

    /** Returns a token, or null when the username or password is wrong. Throws after too many tries. */
    @Synchronized fun login(name: String, password: String): String? {
        val user = clean(name).take(64)
        val now = clock()
        failures.values.removeIf { times -> times.removeIf { now - it > WINDOW }; times.isEmpty() }
        if ((failures[user]?.size ?: 0) >= MAX_FAILURES || failures.size > 1000) throw TooManyTries()
        val saved = users()[user]
        // The work is the same for unknown names, so the time taken doesn't reveal which names exist.
        val ok = MessageDigest.isEqual(hash(password.take(200), saved?.salt ?: "none").toByteArray(), (saved?.hash ?: "").toByteArray())
        if (!ok || saved == null) { failures.getOrPut(user) { mutableListOf() } += now; return null }
        failures -= user
        val token = token()
        val valid = users()
        replaceFile(sessionsFile, json.encodeToString(sessions().filterValues { valid[it.user]?.salt == it.salt } + (digest(token) to Login(user, saved.salt))))
        return token
    }

    @Synchronized fun userFor(token: String): String? = sessions()[digest(token)]?.takeIf { users()[it.user]?.salt == it.salt }?.user
    @Synchronized fun logout(token: String) = replaceFile(sessionsFile, json.encodeToString(sessions() - digest(token)))

    private fun clean(name: String) = name.trim().lowercase()
    private fun token() = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private fun digest(token: String) = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
    private fun hash(password: String, salt: String) = Base64.getEncoder().encodeToString(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(PBEKeySpec(password.toCharArray(), salt.toByteArray(), 210_000, 256)).encoded)

    class TooManyTries : Exception()
    companion object { const val MAX_FAILURES = 10; const val WINDOW = 15 * 60_000L }
}

/** Replaces the file in one step, so a crash can't leave half of it. Only the server's own user can read it. */
internal fun replaceFile(file: File, text: String) {
    val temp = File(file.path + ".tmp").apply { delete(); createNewFile() }
    Files.setPosixFilePermissions(temp.toPath(), PosixFilePermissions.fromString("rw-------"))
    temp.writeText(text)
    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** account add NAME | account list | account remove NAME */
fun accountCommand(args: List<String>, folder: File): Int {
    val accounts = Accounts(folder)
    val name = args.getOrNull(1)
    when {
        args.firstOrNull() == "list" -> println(accounts.users().keys.sorted().ifEmpty { listOf("No accounts yet.") }.joinToString("\n"))
        args.firstOrNull() == "remove" && name != null -> println(if (accounts.remove(name)) "Removed $name." else "There is no account called $name.")
        args.firstOrNull() == "add" && name != null -> {
            val console = System.console() ?: run { System.err.println("Run this with docker exec -it, so it can ask for a password."); return 1 }
            val first = String(console.readPassword("Password for %s: ", name) ?: return 1)
            val second = String(console.readPassword("Same password again: ") ?: return 1)
            if (first != second) { System.err.println("Those passwords don't match. Nothing was changed."); return 1 }
            try { accounts.save(name, first) } catch (e: IllegalArgumentException) { System.err.println(e.message); return 1 }
            println("Saved. Sign in to the app as ${name.trim().lowercase()}.")
        }
        else -> { println("account add NAME     create an account, or change its password\naccount list         show accounts\naccount remove NAME  delete an account"); return 1 }
    }
    return 0
}
