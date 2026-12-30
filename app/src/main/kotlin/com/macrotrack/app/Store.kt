package com.macrotrack.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.macrotrack.core.Avoided
import com.macrotrack.core.DayLog
import com.macrotrack.core.Food
import com.macrotrack.core.Macros
import com.macrotrack.core.PlanIdea
import com.macrotrack.core.Profile
import com.macrotrack.core.QuickItem
import com.macrotrack.core.Routine
import com.macrotrack.core.WeekPlan
import com.macrotrack.core.Workout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.security.KeyStore
import java.time.LocalDate
import java.time.LocalTime
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Meal(val label: String) {
    BREAKFAST("Breakfast"), LUNCH("Lunch"), DINNER("Dinner"), SNACKS("Snacks");
    companion object {
        /** The likely meal at this time of day. */
        fun at(t: LocalTime) = when (t.hour) { in 4..10 -> BREAKFAST; in 11..14 -> LUNCH; in 17..21 -> DINNER; else -> SNACKS }
        /** The meal that [text] names, as in "for breakfast I had...". */
        fun saidIn(text: String) = Regex("\\b(?:for|at|my) (?:a )?(breakfast|lunch|dinner|supper|snack)s?\\b").find(text.lowercase())?.groupValues?.get(1)?.let { w -> when (w) { "supper" -> DINNER; "snack" -> SNACKS; else -> valueOf(w.uppercase()) } }
    }
}

data class WeightEntry(val day: LocalDate, val kg: Double, val fromScale: Boolean = false)

/** [meal] is missing for foods logged before the diary had meals. */
data class FoodEntry(val id: Long, val name: String, val serving: String, val quantity: Double, val perServing: Macros, val source: String, val meal: Meal? = null,
    /** When it was eaten, in milliseconds since 1970. Missing for older entries and days filled in later. */
    val at: Long? = null) {
    val total get() = perServing * quantity
}

/** Times are in milliseconds since 1970. A fast that's still going has no [end]. */
data class FastEntry(val id: Long, val start: Long, val end: Long?, val goalHours: Int) {
    fun hours(now: Long) = ((end ?: now) - start).coerceAtLeast(0) / 3_600_000.0
    val goalAt get() = start + goalHours * 3_600_000L
}

/** [at] is when it started, if known, and [source] the watch's own id for it. */
data class ExerciseEntry(val id: Long, val name: String, val minutes: Double, val kcal: Double, val at: Long? = null, val source: String? = null)

class Store(context: Context) : SQLiteOpenHelper(context, "macrotrack.db", null, VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE food(id INTEGER PRIMARY KEY, day INTEGER NOT NULL, name TEXT NOT NULL, serving TEXT NOT NULL, quantity REAL NOT NULL, kcal REAL NOT NULL, carbs REAL NOT NULL, fat REAL NOT NULL, protein REAL NOT NULL, source TEXT NOT NULL, meal INTEGER, at INTEGER)")
        db.execSQL("CREATE TABLE exercise(id INTEGER PRIMARY KEY, day INTEGER NOT NULL, name TEXT NOT NULL, minutes REAL NOT NULL, kcal REAL NOT NULL, at INTEGER, source TEXT)")
        db.execSQL("CREATE TABLE weight(day INTEGER PRIMARY KEY, kg REAL NOT NULL, source TEXT)")
        db.execSQL(FASTS); db.execSQL(WORKOUTS)
        db.execSQL("CREATE INDEX food_day ON food(day)")
        db.execSQL("CREATE INDEX exercise_day ON exercise(day)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) db.execSQL("ALTER TABLE food ADD COLUMN meal INTEGER")
        if (old < 3) db.execSQL(FASTS)
        if (old < 4) {
            db.execSQL("ALTER TABLE food ADD COLUMN at INTEGER"); db.execSQL("ALTER TABLE exercise ADD COLUMN at INTEGER"); db.execSQL("ALTER TABLE exercise ADD COLUMN source TEXT")
            db.execSQL("ALTER TABLE weight ADD COLUMN source TEXT"); db.execSQL(WORKOUTS)
        }
    }

    /** Newest first. */
    fun fasts() = query("SELECT id,start,stop,hours FROM fast ORDER BY start DESC LIMIT 60") { FastEntry(it.getLong(0), it.getLong(1), if (it.isNull(2)) null else it.getLong(2), it.getInt(3)) }
    fun saveFast(f: FastEntry) {
        val v = ContentValues().apply { put("start", f.start); put("stop", f.end); put("hours", f.goalHours) }
        if (f.id == 0L) writableDatabase.insertOrThrow("fast", null, v) else writableDatabase.update("fast", v, "id=?", arrayOf("${f.id}"))
    }

    /** An entry being changed keeps its meal and time when those are null. New food on today was eaten now unless [at] says otherwise. */
    fun saveFood(day: LocalDate, f: Food, id: Long? = null, meal: Meal? = null, at: Long? = if (id == null && day == LocalDate.now()) System.currentTimeMillis() else null): Long {
        val v = ContentValues().apply {
            put("day", day.toEpochDay()); put("name", f.name); put("serving", f.serving); put("quantity", f.quantity)
            put("kcal", f.perServing.kcal); put("carbs", f.perServing.carbs); put("fat", f.perServing.fat)
            put("protein", f.perServing.protein); put("source", f.source)
            if (meal != null) put("meal", meal.ordinal)
            if (at != null) put("at", at)
        }
        if (id == null) return writableDatabase.insertOrThrow("food", null, v)
        writableDatabase.update("food", v, "id=?", arrayOf("$id"))
        return id
    }

    fun foods(day: LocalDate) = query("SELECT id,name,serving,quantity,kcal,carbs,fat,protein,source,meal,at FROM food WHERE day=? ORDER BY COALESCE(at,0),id", day.toEpochDay()) {
        FoodEntry(it.getLong(0), it.getString(1), it.getString(2), it.getDouble(3),
            Macros(it.getDouble(4), it.getDouble(5), it.getDouble(6), it.getDouble(7)), it.getString(8), if (it.isNull(9)) null else Meal.entries.getOrNull(it.getInt(9)), if (it.isNull(10)) null else it.getLong(10))
    }

    /** When something with calories was last eaten. */
    fun lastAte() = query("SELECT MAX(at) FROM food WHERE at IS NOT NULL AND quantity*kcal>=10") { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

    /** Foods logged before, newest first, so recipes and regular meals can be picked again. */
    fun pastFoods(text: String) = query("SELECT name,serving,kcal,carbs,fat,protein,source,MAX(id) AS last FROM food GROUP BY name,serving ORDER BY last DESC LIMIT 500") {
        Food(it.getString(0), it.getString(1), Macros(it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)), source = it.getString(6))
    }.filter { f -> text.trim().split(Regex("\\s+")).all { f.name.contains(it, ignoreCase = true) } }.take(10)

    /** Foods logged on at least two days since [since], the most frequent first, in the amount they were last logged. */
    fun regulars(since: LocalDate, limit: Int) = query("SELECT name,serving,kcal,carbs,fat,protein,source,quantity,MAX(id),COUNT(DISTINCT day) AS days FROM food WHERE day>=? " +
        "GROUP BY LOWER(name) HAVING days>=2 ORDER BY days DESC,MAX(id) DESC LIMIT ?", since.toEpochDay(), limit.toLong()) {
        Food(it.getString(0), it.getString(1), Macros(it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)), it.getDouble(7), it.getString(6))
    }

    fun saveExercise(day: LocalDate, name: String, minutes: Double, kcal: Double, at: Long? = null, source: String? = null) {
        writableDatabase.insertOrThrow("exercise", null, ContentValues().apply {
            put("day", day.toEpochDay()); put("name", name); put("minutes", minutes); put("kcal", kcal); put("at", at); put("source", source)
        })
    }

    /**
     * Adds what a watch recorded, once. A workout that's already in the diary, because it was logged here as well, gets the watch's numbers instead of a second entry.
     * [skipped] are the ones the user deleted. True when anything changed.
     */
    fun addWorkouts(found: List<WatchWorkout>, weightKg: Double, skipped: Set<String>): Boolean {
        var changed = false
        val left = found.sortedByDescending { it.kcal ?: 0.0 }.toMutableList()
        while (left.isNotEmpty()) {
            // Two apps can hold the same workout.
            val same = left.filter { it.overlaps(left[0].start, left[0].end) }; left.removeAll(same)
            if (same.any { it.id in skipped }) continue
            val w = same[0]; val day = dayOf(w.start); val logged = exercises(day, day)
            val kcal = w.kcal ?: w.kind?.let { if (it.hilly) it.burned(w.minutes, weightKg, it.usualMph, it.usualIncline) else it.burned(w.minutes, weightKg) } ?: (2.5 * weightKg * w.minutes / 60)
            val old = logged.firstOrNull { e -> same.any { it.id == e.source } }
                ?: logged.firstOrNull { it.source == null && it.at != null && w.overlaps(it.at, it.at + (it.minutes * 60_000).toLong()) }
                ?: logged.firstOrNull { it.source == null && it.at == null && w.kind != null && it.name.startsWith(w.kind.label) && Math.abs(it.minutes - w.minutes) <= 0.2 * w.minutes }
            if (old == null) { saveExercise(day, w.name, w.minutes, kcal, w.start, w.id); changed = true }
            else if (old.source == null || Math.abs(old.kcal - kcal) > 0.5 || Math.abs(old.minutes - w.minutes) > 0.5) {
                writableDatabase.update("exercise", ContentValues().apply { put("minutes", w.minutes); put("kcal", kcal); put("at", w.start); put("source", old.source ?: w.id) }, "id=?", arrayOf("${old.id}")); changed = true
            }
        }
        return changed
    }

    /** Takes over each day's last weigh-in from a scale. One typed in by hand stays. */
    fun addWeights(found: List<ScaleWeight>, skipped: Set<String>): Boolean {
        var changed = false
        found.filter { it.kg in 30.0..320.0 }.groupBy { dayOf(it.at) }.forEach { (day, l) ->
            val kg = l.maxBy { it.at }.kg
            val old = query("SELECT kg,source FROM weight WHERE day=?", day.toEpochDay()) { it.getDouble(0) to it.isNull(1) }.firstOrNull()
            if (weightKey(day) !in skipped && old?.second != true && (old == null || Math.abs(old.first - kg) > 0.005)) { saveWeight(day, kg, "scale"); changed = true }
        }
        return changed
    }

    fun saveWorkout(w: Workout, end: Long) { writableDatabase.insertOrThrow("workout", null, ContentValues().apply { put("start", w.start); put("stop", end); put("data", Json.encodeToString(Workout.serializer(), w)) }) }
    /** Newest first. */
    fun workouts() = query("SELECT data FROM workout ORDER BY start DESC LIMIT 100") { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(Workout.serializer(), it.getString(0)) }.getOrNull() }.filterNotNull()

    fun exercises(from: LocalDate, to: LocalDate) =
        query("SELECT id,name,minutes,kcal,at,source FROM exercise WHERE day BETWEEN ? AND ? ORDER BY day,id", from.toEpochDay(), to.toEpochDay()) {
            ExerciseEntry(it.getLong(0), it.getString(1), it.getDouble(2), it.getDouble(3), if (it.isNull(4)) null else it.getLong(4), it.getString(5))
        }

    fun delete(table: String, id: Long) { writableDatabase.delete(table, "id=?", arrayOf("$id")) }

    fun saveWeight(day: LocalDate, kg: Double, source: String? = null) {
        writableDatabase.insertWithOnConflict("weight", null, ContentValues().apply { put("day", day.toEpochDay()); put("kg", kg); put("source", source) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Every day since [since] with anything on it, oldest first. */
    fun days(since: LocalDate): List<DayLog> {
        val from = since.toEpochDay()
        val eaten = query("SELECT day,SUM(quantity*kcal),SUM(quantity*carbs),SUM(quantity*fat),SUM(quantity*protein) FROM food WHERE day>=? GROUP BY day", from) { it.getLong(0) to Macros(it.getDouble(1), it.getDouble(2), it.getDouble(3), it.getDouble(4)) }.toMap()
        val burned = query("SELECT day,SUM(kcal) FROM exercise WHERE day>=? GROUP BY day", from) { it.getLong(0) to it.getDouble(1) }.toMap()
        val kg = query("SELECT day,kg FROM weight WHERE day>=?", from) { it.getLong(0) to it.getDouble(1) }.toMap()
        return (eaten.keys + burned.keys + kg.keys).sorted().map { DayLog(it, eaten[it] ?: Macros(), burned[it] ?: 0.0, kg[it]) }
    }

    fun weights() = query("SELECT day,kg,source FROM weight ORDER BY day") { WeightEntry(LocalDate.ofEpochDay(it.getLong(0)), it.getDouble(1), !it.isNull(2)) }
    fun deleteWeight(day: LocalDate) { writableDatabase.delete("weight", "day=?", arrayOf("${day.toEpochDay()}")) }

    fun firstWeight() = query("SELECT kg FROM weight ORDER BY day LIMIT 1") { it.getDouble(0) }.firstOrNull()

    /** Every row of every table, for a backup. */
    fun everything(): Map<String, List<Map<String, JsonElement>>> = TABLES.associateWith { t -> query("SELECT * FROM $t") { c ->
        (0 until c.columnCount).filter { !c.isNull(it) }.associate { i -> c.getColumnName(i) to when (c.getType(i)) { Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(c.getLong(i)); Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(c.getDouble(i)); else -> JsonPrimitive(c.getString(i)) } }
    } }

    /** Swaps in the rows of a backup. If any doesn't fit, everything stays as it was. */
    fun replaceEverything(tables: Map<String, List<Map<String, JsonElement>>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (t in TABLES) {
                val columns = query("PRAGMA table_info($t)") { it.getString(1) }.toSet()
                db.delete(t, null, null)
                for (row in tables[t].orEmpty()) db.insertOrThrow(t, null, ContentValues().apply {
                    for ((k, v) in row) if (k in columns) v.jsonPrimitive.let { p -> if (p.isString) put(k, p.content) else p.longOrNull?.let { put(k, it) } ?: p.doubleOrNull?.let { put(k, it) } }
                })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    companion object { const val VERSION = 4; private val TABLES = listOf("food", "exercise", "weight", "fast", "workout") }

    private fun <T> query(sql: String, vararg args: Long, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args.map { "$it" }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }
}

private const val FASTS = "CREATE TABLE fast(id INTEGER PRIMARY KEY, start INTEGER NOT NULL, stop INTEGER, hours INTEGER NOT NULL)"

private const val WORKOUTS = "CREATE TABLE workout(id INTEGER PRIMARY KEY, start INTEGER NOT NULL, stop INTEGER NOT NULL, data TEXT NOT NULL)"
private fun dayOf(ms: Long): LocalDate = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
/** How a deleted weigh-in is remembered, so the scale doesn't bring it back. */
internal fun weightKey(day: LocalDate) = "weight/${day.toEpochDay()}"

class Prefs(context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secrets = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    var profile: Profile?
        get() = p.getString("profile", null)?.let { runCatching { Json.decodeFromString(Profile.serializer(), it) }.getOrNull() }
        set(v) = p.edit { putString("profile", v?.let { Json.encodeToString(Profile.serializer(), it) }) }
    /** Quick add buttons the user made, and the names of automatic ones they don't want. */
    var quick: List<QuickItem>
        get() = p.getString("quick", null)?.let { runCatching { json.decodeFromString(ListSerializer(QuickItem.serializer()), it) }.getOrNull() }.orEmpty()
        set(v) = p.edit { putString("quick", json.encodeToString(ListSerializer(QuickItem.serializer()), v)) }
    /** What came in each numbered meal, as picked before. The name is the order's key. */
    var combos: List<QuickItem>
        get() = p.getString("combos", null)?.let { runCatching { json.decodeFromString(ListSerializer(QuickItem.serializer()), it) }.getOrNull() }.orEmpty()
        set(v) = p.edit { putString("combos", json.encodeToString(ListSerializer(QuickItem.serializer()), v)) }
    /** Meal ideas the user kept, and what they last said they have. */
    var ideas: List<PlanIdea>
        get() = p.getString("ideas", null)?.let { runCatching { json.decodeFromString(ListSerializer(PlanIdea.serializer()), it) }.getOrNull() }.orEmpty()
        set(v) = p.edit { putString("ideas", json.encodeToString(ListSerializer(PlanIdea.serializer()), v)) }
    private fun <T> read(name: String, s: KSerializer<T>): T? = p.getString(name, null)?.let { runCatching { json.decodeFromString(s, it) }.getOrNull() }
    private fun <T> write(name: String, s: KSerializer<T>, v: T?) = p.edit { putString(name, v?.let { json.encodeToString(s, it) }) }
    var planSetup: PlanSetup get() = read("planSetup", PlanSetup.serializer()) ?: PlanSetup(); set(v) = write("planSetup", PlanSetup.serializer(), v)
    var week: WeekPlan? get() = read("week", WeekPlan.serializer()); set(v) = write("week", WeekPlan.serializer(), v)
    var avoided: Avoided get() = read("avoided", Avoided.serializer()) ?: Avoided(); set(v) = write("avoided", Avoided.serializer(), v)
    var routines: List<Routine> get() = read("routines", ListSerializer(Routine.serializer())).orEmpty(); set(v) = write("routines", ListSerializer(Routine.serializer()), v)
    var workout: Workout? get() = read("workout", Workout.serializer()); set(v) = write("workout", Workout.serializer(), v)
    /** Whether watches and scales are read, and what of theirs the user deleted. */
    var health get() = p.getBoolean("health", false); set(v) = p.edit { putBoolean("health", v) }
    var healthSkipped: Set<String> get() = p.getStringSet("healthSkipped", null).orEmpty().toSet(); set(v) = p.edit { putStringSet("healthSkipped", v) }
    var pantry get() = p.getString("pantry", null).orEmpty(); set(v) = p.edit { putString("pantry", v) }
    /** The newest thing from a friend that was on screen. */
    var seenShared get() = p.getLong("seenShared", 0); set(v) = p.edit { putLong("seenShared", v) }
    var fastHours get() = p.getInt("fastHours", 16); set(v) = p.edit { putInt("fastHours", v) }
    var notQuick: Set<String> get() = p.getStringSet("notQuick", null).orEmpty().toSet(); set(v) = p.edit { putStringSet("notQuick", v) }
    /** Daily burn worked out from the diary, once the user chose to use it. Zero means the formula is used. */
    var measured get() = p.getFloat("measured", 0f).toDouble().takeIf { it > 0 }; set(v) = p.edit { putFloat("measured", v?.toFloat() ?: 0f) }
    /** The last day a new goal was offered and answered. */
    var advised get() = p.getLong("advised", 0); set(v) = p.edit { putLong("advised", v) }
    var metric get() = p.getBoolean("metric", false); set(v) = p.edit { putBoolean("metric", v) }
    var accent get() = p.getString("accent", null).let { n -> Accent.entries.firstOrNull { it.name == n } } ?: Accent.BLUE; set(v) = p.edit { putString("accent", v.name) }
    var brightness get() = p.getString("brightness", null).let { n -> Brightness.entries.firstOrNull { it.name == n } } ?: Brightness.PHONE; set(v) = p.edit { putString("brightness", v.name) }
    var burnGoal get() = p.getInt("burnGoal", 300); set(v) = p.edit { putInt("burnGoal", v) }
    var minutesGoal get() = p.getInt("minutesGoal", 150); set(v) = p.edit { putInt("minutesGoal", v) }
    var eatBack get() = p.getBoolean("eatBack", false); set(v) = p.edit { putBoolean("eatBack", v) }
    var serverAddress get() = p.getString("server", null).orEmpty(); set(v) = p.edit { putString("server", v) }
    var serverUser get() = p.getString("serverUser", null).orEmpty(); set(v) = p.edit { putString("serverUser", v) }
    var serverToken get() = secret("serverToken"); set(v) = setSecret("serverToken", v)

    /** For a backup. The sign-in is kept apart and isn't in it. */
    fun everything(): Map<String, Setting> = p.all.mapNotNull { (k, v) -> when (v) {
        is Boolean -> Setting(b = v); is Int -> Setting(i = v); is Long -> Setting(l = v); is Float -> Setting(f = v); is String -> Setting(s = v); is Set<*> -> Setting(set = v.map { "$it" }); else -> null
    }?.let { k to it } }.toMap()

    fun replaceEverything(settings: Map<String, Setting>) {
        p.edit(commit = true) {
            clear()
            for ((k, v) in settings) { v.b?.let { putBoolean(k, it) }; v.i?.let { putInt(k, it) }; v.l?.let { putLong(k, it) }; v.f?.let { putFloat(k, it) }; v.s?.let { putString(k, it) }; v.set?.let { putStringSet(k, it.toSet()) } }
            // The permission to read health data belongs to the app that made the backup, so it's asked for again.
            putBoolean("health", false)
        }
        secrets.edit(commit = true) { clear() }
    }

    /** The sign-in token is encrypted with a key that never leaves the phone's secure storage. */
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("secrets", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("secrets", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun secret(name: String): String {
        val raw = secrets.getString(name, null) ?: return ""
        return runCatching {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
            String(c.doFinal(bytes, 12, bytes.size - 12))
        }.getOrDefault("")
    }

    private fun setSecret(name: String, value: String) {
        val v = value.trim()
        if (v.isEmpty()) return secrets.edit { remove(name) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        secrets.edit { putString(name, Base64.encodeToString(c.iv + c.doFinal(v.toByteArray()), Base64.NO_WRAP)) }
    }
}
