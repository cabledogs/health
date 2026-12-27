package com.macrotrack.core

import kotlin.math.abs
import kotlin.math.max

/** A piece of text the camera found, with its position on the photo. */
data class OcrText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

data class LabelResult(val macros: Macros, val serving: String, val missing: List<String>, val warning: String?)

object LabelParser {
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

    private const val NUM = """([\dOoIl]+(?:[.,]\d+)?)"""
    private val fatRe = Regex("""\b(?:total\s*fat|fat)\b[^\dOolI<]{0,12}<?\s*$NUM\s*(g|mg)?""", RegexOption.IGNORE_CASE)
    private val carbRe = Regex("""\b(?:total\s*carb\w*\.?|carbohydrates?|carbs?)\b[^\dOolI<]{0,12}<?\s*$NUM\s*(g|mg)?""", RegexOption.IGNORE_CASE)
    private val proteinRe = Regex("""\bprotein\b[^\dOolI<]{0,12}<?\s*$NUM\s*(g|mg)?""", RegexOption.IGNORE_CASE)
    private val kcalRe = Regex("""(\d[\d.,]*)\s*kcal""", RegexOption.IGNORE_CASE)
    private val calRe = Regex("""\bcalories\b[^\d]{0,12}(\d+)""", RegexOption.IGNORE_CASE)
    private val servingRe = Regex("""serving\s*size[:\s]*(.+)""", RegexOption.IGNORE_CASE)

    fun parse(rows: List<String>): LabelResult {
        val clean = rows.map { it.replace(Regex("""\s+"""), " ").trim() }
        val kcal = calories(clean)
        val fats = candidates(clean, fatRe, Regex("""saturat|trans|unsat|calories from""", RegexOption.IGNORE_CASE))
        val carbs = candidates(clean, carbRe, null)
        val proteins = candidates(clean, proteinRe, null)

        // A "g" is often read as a 9 ("8g" becomes "89"). Choose the reading that agrees with the calories.
        var best = Macros(kcal ?: 0.0, carbs.firstOrNull() ?: 0.0, fats.firstOrNull() ?: 0.0, proteins.firstOrNull() ?: 0.0)
        if (kcal != null) {
            val all = carbs.ifEmpty { listOf(0.0) }.flatMap { c ->
                fats.ifEmpty { listOf(0.0) }.flatMap { f -> proteins.ifEmpty { listOf(0.0) }.map { p -> Macros(kcal, c, f, p) } }
            }
            best = all.minBy { abs(it.impliedKcal - kcal) }
        }
        val missing = buildList {
            if (kcal == null) add("calories")
            if (carbs.isEmpty()) add("carbs")
            if (fats.isEmpty()) add("fat")
            if (proteins.isEmpty()) add("protein")
        }
        // Fiber and sugar alcohols legitimately lower the total, so only large gaps are flagged.
        val warning = if (missing.isEmpty() && abs(best.impliedKcal - best.kcal) > max(40.0, best.kcal * 0.3))
            "The calories and macros don't add up. Check these numbers against the label." else null
        val serving = clean.firstNotNullOfOrNull { servingRe.find(it)?.groupValues?.get(1)?.trim() }
            ?: if (clean.any { Regex("""per\s*100\s*g""", RegexOption.IGNORE_CASE).containsMatchIn(it) }) "100 g" else "1 serving"
        return LabelResult(best, serving.take(60), missing, warning)
    }

    private fun calories(rows: List<String>): Double? {
        rows.firstNotNullOfOrNull { kcalRe.find(it)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull() }?.let { return it }
        for ((i, r) in rows.withIndex()) {
            if (r.contains("from fat", true) && !Regex("""calories\s+\d+""", RegexOption.IGNORE_CASE).containsMatchIn(r)) continue
            if (r.contains("calories a day", true) || r.contains("calorie diet", true)) continue
            calRe.find(r)?.let { return it.groupValues[1].toDouble() }
            // The big calorie number can sit on its own line just above or below the word.
            if (r.trim().equals("calories", true)) {
                listOf(i + 1, i - 1).firstNotNullOfOrNull { n -> rows.getOrNull(n)?.trim()?.takeIf { it.matches(Regex("""\d{1,4}""")) } }
                    ?.let { return it.toDouble() }
            }
        }
        return null
    }

    private fun candidates(rows: List<String>, re: Regex, skip: Regex?): List<Double> {
        for (r in rows) {
            if (skip != null && skip.containsMatchIn(r) && !r.contains("total fat", true)) continue
            val m = re.find(r) ?: continue
            val digits = m.groupValues[1].replace(Regex("[Oo]"), "0").replace(Regex("[Il]"), "1").replace(",", ".")
            val v = digits.toDoubleOrNull() ?: continue
            if (m.groupValues[2].equals("mg", true)) return listOf(v / 1000)
            val alt = if (m.groupValues[2].isEmpty() && digits.length > 1 && digits.endsWith("9"))
                digits.dropLast(1).trimEnd('.').toDoubleOrNull() else null
            return listOfNotNull(v, alt)
        }
        return emptyList()
    }
}
