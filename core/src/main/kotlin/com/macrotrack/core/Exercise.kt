package com.macrotrack.core

import kotlin.math.abs

/** MET values follow the Compendium of Physical Activities (moderate effort unless named otherwise). */
enum class Exercise(val label: String, val met: Double, internal val words: Regex) {
    RUN("Running", 9.8, Regex("""\b(run|ran|running)\b""")),
    JOG("Jogging", 7.0, Regex("""\bjog(ged|ging)?\b""")),
    HIKE("Hiking", 6.0, Regex("""\bhik(e|ed|ing)\b""")),
    WALK("Walking", 3.5, Regex("""\bwalk(ed|ing)?\b""")),
    INCLINE_WALK("Incline walking", 6.5, Regex("""^(?=.*\b(?:inclined?|uphill|grade|slope|steep)\b).*\bwalk(?:ed|ing)?\b|\b12 3 30\b""")),
    INCLINE_RUN("Incline running", 11.5, Regex("""^(?=.*\b(?:inclined?|uphill|grade|slope|steep)\b).*\b(?:run|ran|running|jog(?:ged|ging)?)\b""")),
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

    /** Whether the speed and the slope decide the burn. */
    val hilly get() = this == INCLINE_WALK || this == INCLINE_RUN
    val usualMph get() = if (this == INCLINE_RUN) 5.5 else 3.0
    val usualIncline get() = if (this == INCLINE_RUN) 3.0 else 6.0

    /** The same for a [hilly] exercise, by the American College of Sports Medicine's walking and running equations. [incline] is in percent. */
    fun burned(minutes: Double, weightKg: Double, mph: Double, incline: Double): Double {
        val speed = mph * 26.8224 // Meters a minute.
        val oxygen = if (this == INCLINE_RUN) speed * (0.2 + 0.9 * incline / 100) else speed * (0.1 + 1.8 * incline / 100)
        return oxygen / 3.5 * weightKg * minutes / 60
    }
}

data class ParsedExercise(val exercise: Exercise, val minutes: Double?, val mph: Double? = null, val incline: Double? = null)

object ExerciseParser {
    /** Understands "ran for 30 minutes", "an hour and a half of yoga", "walked 2 miles". */
    fun parse(text: String): ParsedExercise? {
        val t = Numbers.normalize(text.replace(Regex("""\b12-3-30\b"""), "12 3 30").replace("%", " percent"))
        val type = Exercise.entries.sortedByDescending { it.hilly }.firstOrNull { it.words.containsMatchIn(t) } ?: return null
        if (type.hilly) {
            // A well-known treadmill workout: 12 percent, 3 mph, 30 minutes.
            if (Regex("""\b12 3 30\b""").containsMatchIn(t)) return ParsedExercise(type, 30.0, 3.0, 12.0)
            fun number(vararg patterns: String) = patterns.firstNotNullOfOrNull { Regex(it).find(t)?.groupValues?.get(1)?.toDoubleOrNull() }
            val mph = number("""([\d.]+) ?(?:mph|miles? (?:an|per) hour)""") ?: number("""([\d.]+) ?(?:kph|km/h|kilomet(?:er|re)s? (?:an|per) hour)""")?.times(0.621371)
            val slope = number("""([\d.]+) ?percent""", """([\d.]+) (?:incline|grade|slope)""", """(?:incline|grade|slope) (?:of |at |to |was )?([\d.]+)""")?.takeIf { it <= 40 }
            val far = Regex("""([\d.]+)\s*miles?\b(?! (?:an|per) hour)""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
            return ParsedExercise(type, minutes(t) ?: far?.let { it / (mph ?: type.usualMph) * 60 }, mph, slope)
        }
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
