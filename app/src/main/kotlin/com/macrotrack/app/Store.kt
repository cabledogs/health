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
import com.macrotrack.core.DayLog
import com.macrotrack.core.Food
import com.macrotrack.core.Macros
import com.macrotrack.core.PlanIdea
import com.macrotrack.core.Profile
import com.macrotrack.core.QuickItem
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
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

data class WeightEntry(val day: LocalDate, val kg: Double)

/** [meal] is missing for foods logged before the diary had meals. */
data class FoodEntry(val id: Long, val name: String, val serving: String, val quantity: Double, val perServing: Macros, val source: String, val meal: Meal? = null) {
    val total get() = perServing * quantity
}

/** Times are in milliseconds since 1970. A fast that's still going has no [end]. */
data class FastEntry(val id: Long, val start: Long, val end: Long?, val goalHours: Int) {
    fun hours(now: Long) = ((end ?: now) - start).coerceAtLeast(0) / 3_600_000.0
    val goalAt get() = start + goalHours * 3_600_000L
}

data class ExerciseEntry(val id: Long, val name: String, val minutes: Double, val kcal: Double)

class Store(context: Context) : SQLiteOpenHelper(context, "macrotrack.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE food(id INTEGER PRIMARY KEY, day INTEGER NOT NULL, name TEXT NOT NULL, serving TEXT NOT NULL, quantity REAL NOT NULL, kcal REAL NOT NULL, carbs REAL NOT NULL, fat REAL NOT NULL, protein REAL NOT NULL, source TEXT NOT NULL, meal INTEGER)")
        db.execSQL("CREATE TABLE exercise(id INTEGER PRIMARY KEY, day INTEGER NOT NULL, name TEXT NOT NULL, minutes REAL NOT NULL, kcal REAL NOT NULL)")
        db.execSQL("CREATE TABLE weight(day INTEGER PRIMARY KEY, kg REAL NOT NULL)")
        db.execSQL(FASTS)
        db.execSQL("CREATE INDEX food_day ON food(day)")
        db.execSQL("CREATE INDEX exercise_day ON exercise(day)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) db.execSQL("ALTER TABLE food ADD COLUMN meal INTEGER")
        if (old < 3) db.execSQL(FASTS)
    }

    /** Newest first. */
    fun fasts() = query("SELECT id,start,stop,hours FROM fast ORDER BY start DESC LIMIT 60") { FastEntry(it.getLong(0), it.getLong(1), if (it.isNull(2)) null else it.getLong(2), it.getInt(3)) }
    fun saveFast(f: FastEntry) {
        val v = ContentValues().apply { put("start", f.start); put("stop", f.end); put("hours", f.goalHours) }
        if (f.id == 0L) writableDatabase.insertOrThrow("fast", null, v) else writableDatabase.update("fast", v, "id=?", arrayOf("${f.id}"))
    }

    /** An entry being changed keeps its meal when [meal] is null. */
    fun saveFood(day: LocalDate, f: Food, id: Long? = null, meal: Meal? = null): Long {
        val v = ContentValues().apply {
            put("day", day.toEpochDay()); put("name", f.name); put("serving", f.serving); put("quantity", f.quantity)
            put("kcal", f.perServing.kcal); put("carbs", f.perServing.carbs); put("fat", f.perServing.fat)
            put("protein", f.perServing.protein); put("source", f.source)
            if (meal != null) put("meal", meal.ordinal)
        }
        if (id == null) return writableDatabase.insertOrThrow("food", null, v)
        writableDatabase.update("food", v, "id=?", arrayOf("$id"))
        return id
    }

    fun foods(day: LocalDate) = query("SELECT id,name,serving,quantity,kcal,carbs,fat,protein,source,meal FROM food WHERE day=? ORDER BY id", day.toEpochDay()) {
        FoodEntry(it.getLong(0), it.getString(1), it.getString(2), it.getDouble(3),
            Macros(it.getDouble(4), it.getDouble(5), it.getDouble(6), it.getDouble(7)), it.getString(8), if (it.isNull(9)) null else Meal.entries.getOrNull(it.getInt(9)))
    }

    /** Foods logged before, newest first, so recipes and regular meals can be picked again. */
    fun pastFoods(text: String) = query("SELECT name,serving,kcal,carbs,fat,protein,source,MAX(id) AS last FROM food GROUP BY name,serving ORDER BY last DESC LIMIT 500") {
        Food(it.getString(0), it.getString(1), Macros(it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)), source = it.getString(6))
    }.filter { f -> text.trim().split(Regex("\\s+")).all { f.name.contains(it, ignoreCase = true) } }.take(10)

    /** Foods logged on at least two days since [since], the most frequent first, in the amount they were last logged. */
    fun regulars(since: LocalDate, limit: Int) = query("SELECT name,serving,kcal,carbs,fat,protein,source,quantity,MAX(id),COUNT(DISTINCT day) AS days FROM food WHERE day>=? " +
        "GROUP BY LOWER(name) HAVING days>=2 ORDER BY days DESC,MAX(id) DESC LIMIT ?", since.toEpochDay(), limit.toLong()) {
        Food(it.getString(0), it.getString(1), Macros(it.getDouble(2), it.getDouble(3), it.getDouble(4), it.getDouble(5)), it.getDouble(7), it.getString(6))
    }

    fun saveExercise(day: LocalDate, name: String, minutes: Double, kcal: Double) {
        writableDatabase.insertOrThrow("exercise", null, ContentValues().apply {
            put("day", day.toEpochDay()); put("name", name); put("minutes", minutes); put("kcal", kcal)
        })
    }

    fun exercises(from: LocalDate, to: LocalDate) =
        query("SELECT id,name,minutes,kcal FROM exercise WHERE day BETWEEN ? AND ? ORDER BY day,id", from.toEpochDay(), to.toEpochDay()) {
            ExerciseEntry(it.getLong(0), it.getString(1), it.getDouble(2), it.getDouble(3))
        }

    fun delete(table: String, id: Long) { writableDatabase.delete(table, "id=?", arrayOf("$id")) }

    fun saveWeight(day: LocalDate, kg: Double) {
        writableDatabase.insertWithOnConflict("weight", null, ContentValues().apply { put("day", day.toEpochDay()); put("kg", kg) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Every day since [since] with anything on it, oldest first. */
    fun days(since: LocalDate): List<DayLog> {
        val from = since.toEpochDay()
        val eaten = query("SELECT day,SUM(quantity*kcal),SUM(quantity*carbs),SUM(quantity*fat),SUM(quantity*protein) FROM food WHERE day>=? GROUP BY day", from) { it.getLong(0) to Macros(it.getDouble(1), it.getDouble(2), it.getDouble(3), it.getDouble(4)) }.toMap()
        val burned = query("SELECT day,SUM(kcal) FROM exercise WHERE day>=? GROUP BY day", from) { it.getLong(0) to it.getDouble(1) }.toMap()
        val kg = query("SELECT day,kg FROM weight WHERE day>=?", from) { it.getLong(0) to it.getDouble(1) }.toMap()
        return (eaten.keys + burned.keys + kg.keys).sorted().map { DayLog(it, eaten[it] ?: Macros(), burned[it] ?: 0.0, kg[it]) }
    }

    fun weights() = query("SELECT day,kg FROM weight ORDER BY day") { WeightEntry(LocalDate.ofEpochDay(it.getLong(0)), it.getDouble(1)) }
    fun deleteWeight(day: LocalDate) { writableDatabase.delete("weight", "day=?", arrayOf("${day.toEpochDay()}")) }

    fun firstWeight() = query("SELECT kg FROM weight ORDER BY day LIMIT 1") { it.getDouble(0) }.firstOrNull()

    private fun <T> query(sql: String, vararg args: Long, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args.map { "$it" }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }
}

private const val FASTS = "CREATE TABLE fast(id INTEGER PRIMARY KEY, start INTEGER NOT NULL, stop INTEGER, hours INTEGER NOT NULL)"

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
    var pantry get() = p.getString("pantry", null).orEmpty(); set(v) = p.edit { putString("pantry", v) }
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
