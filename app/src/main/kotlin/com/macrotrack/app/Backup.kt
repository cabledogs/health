package com.macrotrack.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.time.LocalDate

/** Everything the app keeps, except the sign-in to the home server, which only this phone can read. */
@Serializable data class BackupFile(val app: String, val version: Int, val made: String, val tables: Map<String, List<Map<String, JsonElement>>>, val settings: Map<String, Setting>)
/** One of these is set, by the kind of setting. */
@Serializable data class Setting(val b: Boolean? = null, val i: Int? = null, val l: Long? = null, val f: Float? = null, val s: String? = null, val set: List<String>? = null)

internal object Backup {
    private const val APP = "MacroTrack"
    private const val MAX = 60 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }

    fun write(diary: Store, prefs: Prefs): ByteArray = json.encodeToString(BackupFile.serializer(), BackupFile(APP, Store.VERSION, LocalDate.now().toString(), diary.everything(), prefs.everything())).toByteArray()

    /** Reads a backup without changing anything, so a wrong file does no harm. */
    fun read(input: java.io.InputStream): BackupFile {
        val out = java.io.ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
        while (true) { val n = input.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > MAX) throw IOException("That file is too large to be a MacroTrack backup.") }
        val file = runCatching { json.decodeFromString(BackupFile.serializer(), out.toByteArray().decodeToString()) }.getOrNull()?.takeIf { it.app == APP } ?: throw IOException("That file isn't a MacroTrack backup.")
        if (file.version > Store.VERSION) throw IOException("That backup is from a newer MacroTrack. Update this app first.")
        return file
    }

    /** Replaces what's here. The diary changes all at once or not at all, and the settings only after it. */
    fun restore(file: BackupFile, diary: Store, prefs: Prefs) { diary.replaceEverything(file.tables); prefs.replaceEverything(file.settings) }
}

private fun Context.activity(): ComponentActivity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.firstOrNull { it is Activity } as? ComponentActivity

@Composable
internal fun RestoreButton(m: AppModel) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.openBackup { context.contentResolver.openInputStream(uri) } }
    OutlinedButton({ runCatching { pick.launch(arrayOf("*/*")) }.onFailure { m.message = "This phone has no app for picking files." } }, Modifier.fillMaxWidth()) { Text("Restore a backup") }
}

/** Asks before a restore, wherever it was started. */
@Composable
internal fun RestoreQuestion(m: AppModel) {
    val f = m.backupToRestore ?: return
    val context = LocalContext.current
    val foods = f.tables["food"].orEmpty().size
    AlertDialog({ m.backupToRestore = null }, title = { Text("Restore this backup?") },
        text = { Text("It was made on ${f.made} and has ${"%,d".format(foods)} ${if (foods == 1) "food" else "foods"} in the diary. It replaces everything in this app now. You'll sign in to your home server and connect watches and scales again afterward.") },
        confirmButton = { TextButton({ m.restoreBackup { context.activity()?.run { viewModelStore.clear(); recreate() } } }) { Text("Replace and restore") } },
        dismissButton = { TextButton({ m.backupToRestore = null }) { Text("Cancel") } })
}

@Composable
internal fun BackupSection(m: AppModel) {
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) m.saveBackup { context.contentResolver.openOutputStream(uri, "wt") } }
    Heading("Backup")
    if (context.packageName == OLD_APP) Muted("This is the older copy of MacroTrack. To move to the one from Google Play, save a backup here and restore it there. Check your diary in the new one before you delete this one.")
    else Muted("Save your diary, goals and settings to a file, to move them to another phone. The file isn't locked, so keep it somewhere private.")
    OutlinedButton({ runCatching { save.launch("MacroTrack-backup-${LocalDate.now()}.json") }.onFailure { m.message = "This phone has no app for saving files." } }, Modifier.fillMaxWidth()) { Text("Save a backup") }
    RestoreButton(m)
}

/** The app's ID before it was on Google Play, where someone else has it. */
private const val OLD_APP = "com.macrotrack.app"
