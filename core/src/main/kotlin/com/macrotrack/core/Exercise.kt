package com.macrotrack.core

import kotlin.math.abs

/** MET values follow the Compendium of Physical Activities (moderate effort unless named otherwise). */
enum class Exercise(val label: String, val met: Double, internal val words: Regex) {
    RUN("Running", 9.8, Regex("""\b(run|ran|running)\b""")),
    JOG("Jogging", 7.0, Regex("""\bjog(ged|ging)?\b""")),
    HIKE("Hiking", 6.0, Regex("""\bhik(e|ed|ing)\b""")),
    WALK("Walking", 3.5, Regex("""\bwalk(ed|ing)?\b""")),
    CYCLE("Cycling", 6.8, Regex("""\b(bik(e|ed|ing)|cycl(e|ed|ing)|spin(ning)?)\b""")),
    SWIM("Swimming", 5.8, Regex("""\b(swim|swam|swimming|laps)\b""")),
    WEIGHTS("Weight training", 3.5, Regex("""\b(weights?|lift(ed|ing)?|strength|gym)\b""")),
    HIIT("HIIT / circuits", 8.0, Regex("""\b(hiit|circuits?|crossfit|interval)\b""")),
    ELLIPTICAL("Elliptical", 5.0, Regex("""\belliptical\b""")),
    ROW("Rowing machine", 7.0, Regex("""\brow(ed|ing|er)?\b""")),
    STAIRS("Stair climber", 9.0, Regex("""\bstairs?\b""")),
    YOGA("Yoga", 2.5, Regex("""\b(yoga|pilates|stretch(ed|ing)?)\b""")),
    DANCE("Dancing", 5.0, Regex("""\bdanc(e|ed|ing)\b""")),
    BASKETBALL("Basketball", 6.5, Regex("""\bbasketball\b""")),
    SOCCER("Soccer", 7.0, Regex("""\bsoccer\b""")),
    TENNIS("Tennis", 7.3, Regex("""\btennis\b""")),
    YARD("Yard work", 4.0, Regex("""\b(yard|garden(ed|ing)?|mow(ed|ing)?|rak(ed|ing))\b""")),
    CHORES("Housework", 3.3, Regex("""\b(clean(ed|ing)?|housework|chores|vacuum(ed|ing)?)\b"""));

    /**
     * Calories burned above resting. The resting part is already in the daily target,
     * so counting it here would double it.
     */
    fun burned(minutes: Double, weightKg: Double) = (met - 1) * weightKg * minutes / 60
}

data class ParsedExercise(val exercise: Exercise, val minutes: Double?)

object ExerciseParser {
    /** Understands "ran for 30 minutes", "an hour and a half of yoga", "walked 2 miles". */
    fun parse(text: String): ParsedExercise? {
        val t = Numbers.normalize(text)
        val type = Exercise.entries.firstOrNull { it.words.containsMatchIn(t) } ?: return null
        return ParsedExercise(type, minutes(t) ?: distanceMinutes(t, type))
    }

    private fun minutes(t: String): Double? {
        val h = Regex("""([\d.]+)\s*(?:hours?|hrs?)\b""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
        val m = Regex("""([\d.]+)\s*(?:minutes?|mins?)\b""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
        if (h == null && m == null) return null
        val half = if (h != null && Regex("""(?:hours?|hrs?) and (?:a )?0\.5""").containsMatchIn(t)) 0.5 else 0.0
        return ((h ?: 0.0) + half) * 60 + (m ?: 0.0)
    }

    private fun distanceMinutes(t: String, e: Exercise): Double? {
        val match = Regex("""([\d.]+)\s*(miles?|mi|kilometers?|kilometres?|km|k)\b""").find(t) ?: return null
        val n = match.groupValues[1].toDoubleOrNull() ?: return null
        val miles = if (match.groupValues[2].startsWith("mi")) n else n * 0.621371
        // Speeds that go with the MET values above.
        val mph = when (e) {
            Exercise.RUN -> 6.0; Exercise.JOG -> 5.0; Exercise.WALK -> 3.0
            Exercise.HIKE -> 2.5; Exercise.CYCLE -> 11.0; else -> return null
        }
        return miles / mph * 60
    }
}

/** Turns spoken numbers into digits so the parsers only deal with "2.5" and "0.5". */
internal object Numbers {
    private val units = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val tens = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val glyphs = mapOf("½" to " 1/2", "¼" to " 1/4", "¾" to " 3/4", "⅓" to " 1/3", "⅔" to " 2/3")

    fun normalize(text: String): String {
        var t = text.lowercase().replace('’', '\'')
        glyphs.forEach { (g, v) -> t = t.replace(g, v) }
        tens.forEachIndexed { i, w ->
            t = t.replace(Regex("""\b$w(?:[ -](${units.subList(1, 10).joinToString("|")}))?\b""")) {
                ((i + 2) * 10 + units.indexOf(it.groupValues[1]).coerceAtLeast(0)).toString()
            }
        }
        units.forEachIndexed { i, w -> t = t.replace(Regex("""\b$w\b"""), "$i") }
        t = t.replace(Regex("""\b3[ -]quarters?\b"""), "0.75")
        t = t.replace(Regex("""\ba quarter\b|\bquarter\b(?= (?:of|cup|pound))"""), "0.25")
        t = t.replace(Regex("""\b(\d+)\s*/\s*(\d+)\b""")) {
            val d = it.groupValues[2].toDouble()
            if (d == 0.0) it.value else trim(it.groupValues[1].toDouble() / d)
        }
        t = t.replace(Regex("""\bhalf an? (?=\w)"""), "0.5 ").replace(Regex("""\bhalf\b"""), "0.5")
        // "2 and a 0.5 cups" and "1 0.5 cups" become one number.
        t = t.replace(Regex("""\b(\d+)(?: and a?)? ?\b(0\.\d+)\b""")) {
            val whole = it.groupValues[1].toDouble()
            trim(whole + it.groupValues[2].toDouble())
        }
        t = t.replace(Regex("""\ba couple(?: of)?\b"""), "2").replace(Regex("""\ba few\b"""), "3")
        t = t.replace(Regex("""\ban? (?=hours?\b)"""), "1 ")
        return t.replace(Regex("""\s+"""), " ").trim()
    }

    fun trim(d: Double): String {
        val r = Math.round(d * 1000) / 1000.0
        return if (abs(r - Math.rint(r)) < 1e-9) r.toLong().toString() else r.toString()
    }
}
