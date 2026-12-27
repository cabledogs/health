package com.macrotrack.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** A piece of text the camera found, with its position on the photo. */
data class OcrText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Text with its four corners, clockwise from where the line starts: x and y of each. */
class SlantedText(val text: String, val corners: List<Pair<Double, Double>>) {
    internal val angle get() = atan2(corners[1].second - corners[0].second, corners[1].first - corners[0].first)
}

data class LabelResult(val macros: Macros, val serving: String, val missing: List<String>, val warning: String?,
    /** Everything was found and the calories agree with the rest, so it can be used without a second opinion. */
    val sure: Boolean = false) {
    /** For the AI, so it doesn't have to make out small print that the phone already read. */
    fun inWords() = "one serving is $serving: ${Numbers.trim(macros.kcal)} calories, ${Numbers.trim(macros.carbs)} g carbs, ${Numbers.trim(macros.fat)} g fat, ${Numbers.trim(macros.protein)} g protein"
}

object LabelParser {
    /** Turns a photo taken at an angle, or sideways, so that its rows are level again. */
    fun level(pieces: List<SlantedText>): List<OcrText> {
        // Long lines show the angle best.
        val turn = -(pieces.sortedByDescending { it.text.length }.take(9).map { it.angle }.sorted().let { it.getOrNull(it.size / 2) } ?: return emptyList())
        return pieces.map { p ->
            val at = p.corners.map { (x, y) -> x * cos(turn) - y * sin(turn) to x * sin(turn) + y * cos(turn) }
            // Averaging opposite corners keeps the box tight around a line that still leans a little.
            fun mid(a: Double, b: Double) = ((a + b) / 2).roundToInt()
            OcrText(p.text, mid(at[0].first, at[3].first), mid(at[0].second, at[1].second), mid(at[1].first, at[2].first), mid(at[2].second, at[3].second))
        }
    }

    fun read(pieces: List<SlantedText>) = parse(rows(level(pieces)))

    /**
     * Text recognition often returns the name column and the number column separately.
     * This puts pieces that share a row back on one line, left to right.
     */
    fun rows(pieces: List<OcrText>): List<String> {
        val rows = mutableListOf<MutableList<OcrText>>()
        for (p in pieces.sortedBy { (it.top + it.bottom) / 2 }) {
            val mid = (p.top + p.bottom) / 2
            val row = rows.lastOrNull()?.takeIf { r ->
                val a = r.minByOrNull { it.bottom - it.top }!!
                val aMid = (a.top + a.bottom) / 2
                abs(mid - aMid) < 0.5 * minOf(p.bottom - p.top, a.bottom - a.top).coerceAtLeast(1)
            }
            if (row != null) row += p else rows += mutableListOf(p)
        }
        return rows.map { r -> r.sortedBy { it.left }.joinToString(" ") { it.text } }
    }

    private const val NUM = """(?<![A-Za-z])([\dOoIl]+(?:[.,]\d+)?)(?=\s|m?g|\W|$)"""
    private const val VALUE = """(?:\s*/\s*[\p{L} ]{3,30}?)?[^\dOolI<]{0,12}<?\s*$NUM\s*(mg|g)?"""
    private fun re(name: String) = Regex("""$name$VALUE""", RegexOption.IGNORE_CASE)
    // The surest wording first. Packages also shout about carbs and protein outside the table.
    private val fatRe = listOf(re("""total\s*fat\b"""), re("""^\W*fat\b"""), re("""\bfat\b"""))
    private val carbRe = listOf(re("""\w{0,3}[tl]al\s*carb\w*\.?"""), re("""^\W*carbohydrates?\b"""), re("""\bcarbohydrates?\b"""), re("""^\W*carbs?\b"""))
    private val proteinRe = listOf(re("""^\W*proteins?\b"""), re("""\bproteins?\b"""))
    private val fiberRe = listOf(re("""\bfib(?:er|re)\b"""))
    private val alcoholRe = listOf(re("""\b(?:sugar\s*alcohols?|erythritol|allulose)\b"""))
    private val notFat = Regex("""saturat|trans|unsat|calories from|fat free|less fat""", RegexOption.IGNORE_CASE)
    private val notCarbs = Regex("""\bnet\b|balance|friendly|low""", RegexOption.IGNORE_CASE)
    private val footer = Regex("""calories per gram|carbohydrate 4\W+protein|less than [\d.,]+\s*m?g\s+[\d.,]+\s*m?g|daily value tells""", RegexOption.IGNORE_CASE)
    private val kcalRe = Regex("""(\d[\d.,]*)\s*kcal""", RegexOption.IGNORE_CASE)
    private val servingRe = Regex("""serving\s*size[:\s]*(.*)""", RegexOption.IGNORE_CASE)

    fun parse(rows: List<String>): LabelResult {
        val clean = rows.map { it.replace(Regex("""\s+"""), " ").replace(Regex("""\b[Oo](?=\s?(?:mc?)?g\b)"""), "0").trim() }.filterNot { footer.containsMatchIn(it) }
            .map { it.replace(Regex("""\bless than\b""", RegexOption.IGNORE_CASE), "<").replace(Regex("""<\s?[iIl]\s?g\b"""), "<1g") }
        val fats = candidates(clean, fatRe, notFat)
        val carbs = candidates(clean, carbRe, notCarbs)
        val proteins = candidates(clean, proteinRe, null)
        val lighter = (candidates(clean, fiberRe, null).firstOrNull() ?: 0.0) + (candidates(clean, alcoholRe, null).firstOrNull() ?: 0.0)
        val kcals = calories(clean)

        // Fiber and sugar alcohols have fewer calories, and labels round everything.
        fun off(m: Macros): Double {
            val high = m.impliedKcal; val low = high - 4 * minOf(lighter, m.carbs)
            return max(0.0, max(low * 0.95 - 12 - m.kcal, m.kcal - high * 1.05 - 12))
        }
        // A "g" is often read as a 9 or 0 ("8g" becomes "89"). Choose the reading that agrees with the calories.
        val none = listOf(0.0)
        val all = kcals.ifEmpty { none }.flatMap { k -> carbs.ifEmpty { none }.flatMap { c -> fats.ifEmpty { none }.flatMap { f -> proteins.ifEmpty { none }.map { p -> Macros(k, c, f, p) } } } }
        val best = if (kcals.isEmpty()) all.first() else all.minBy { off(it) }
        val missing = buildList {
            if (kcals.isEmpty()) add("calories")
            if (carbs.isEmpty()) add("carbs")
            if (fats.isEmpty()) add("fat")
            if (proteins.isEmpty()) add("protein")
        }
        val gap = off(best)
        val warning = if (missing.isEmpty() && gap > max(15.0, best.kcal * 0.15)) "The calories and macros don't add up. Check these numbers against the label." else null
        val i = clean.indexOfFirst { servingRe.containsMatchIn(it) }
        val serving = clean.getOrNull(i)?.let { servingRe.find(it)!!.groupValues[1].trim() }?.ifEmpty { clean.getOrNull(i + 1)?.takeIf { it.any(Char::isDigit) && "alories" !in it } }
            ?: if (clean.any { Regex("""per\s*100\s*g""", RegexOption.IGNORE_CASE).containsMatchIn(it) }) "100 g" else "1 serving"
        return LabelResult(best, serving.take(60), missing, warning, missing.isEmpty() && gap == 0.0 && best.kcal > 0)
    }

    /** Possible readings, likeliest first. The big number can sit on its own line just above or below the word. */
    private fun calories(rows: List<String>): List<Double> {
        rows.firstNotNullOfOrNull { kcalRe.find(it)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull() }?.let { return listOf(it) }
        val found = LinkedHashSet<Double>()
        fun add(s: String?) { s?.toDoubleOrNull()?.takeIf { it <= 2500 }?.let { found += it } }
        val word = Regex("""\bcalories\b""", RegexOption.IGNORE_CASE)
        for ((i, r) in rows.withIndex()) {
            val m = word.find(r) ?: continue
            if (Regex("""calories a day|calorie diet|^\W*calories from""", RegexOption.IGNORE_CASE).containsMatchIn(r)) continue
            val after = Regex("""^[^\d]{0,12}(\d{1,4})\b(?!\s*%)""").find(r.substring(m.range.last + 1).replace(Regex("""from fat.*""", RegexOption.IGNORE_CASE), ""))
            if (after != null) { add(after.groupValues[1]); continue }
            add(Regex("""(\d{1,4})\W*$""").find(r.substring(0, m.range.first))?.groupValues?.get(1))
            for (n in listOf(i - 1, i + 1, i - 2, i + 2)) rows.getOrNull(n)?.let { near ->
                add(Regex("""^\W*(\d{1,4})\W*$""").find(near)?.groupValues?.get(1) ?: Regex("""per serving\D{0,4}(\d{1,4})\b""", RegexOption.IGNORE_CASE).find(near)?.groupValues?.get(1))
            }
        }
        return found.toList()
    }

    private fun candidates(rows: List<String>, res: List<Regex>, skip: Regex?): List<Double> {
        for (re in res) for (r in rows) {
            val m = re.find(r) ?: continue
            // Only the words around the match count, because the row can go on into other text on the package.
            if (skip != null && skip.containsMatchIn(r.substring(max(0, m.range.first - 14), m.range.last + 1)) && !m.value.contains("total", true)) continue
            val digits = m.groupValues[1].replace(Regex("[Oo]"), "0").replace(Regex("[Il]"), "1").replace(",", ".")
            val v = digits.toDoubleOrNull() ?: continue
            if (m.groupValues[2].equals("mg", true)) return listOf(v / 1000)
            if (m.groupValues[2].isNotEmpty() || digits.length < 2 || digits.last() !in "90") return listOf(v)
            // Labels always print the unit, so a missing one was probably read as the last digit.
            return listOfNotNull(digits.dropLast(1).trimEnd('.').toDoubleOrNull(), v)
        }
        return emptyList()
    }
}
