package dev.finnly.engine

import java.time.DateTimeException
import java.time.LocalDate

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** How money and dates are written. Mirrors kit.py in the skill, so keep the two the same. */
internal class Formats(currencies: List<String>, after: Boolean, decimal: String, val minorDigits: Int, private val dayFirst: Boolean) {
    private val dec = if (decimal == ",") ',' else '.'
    private val number = "\\d[\\d${if (dec == ',') "." else ","}]*(?:${if (dec == ',') "," else "\\."}\\d+)?"
    val amount: String
    private val date: String
    val datePlain: String

    init {
        val c = currencies.sortedByDescending { it.length }
        val before = c.joinToString("|") { (if (it.first().isLetter()) "(?<![A-Za-z])" else "") + Regex.escape(it) + (if (it.last().isLetter()) "\\.?" else "") }
        amount = if (after) "(?:(?:$before)\\s*$number|\\b$number\\s*(?:${c.joinToString("|") { Regex.escape(it) }})(?![A-Za-z]))" else "(?:$before)\\s*$number"
        fun dates(sep: String, again: String) = "(?<!\\d)(?:\\d{1,2}[-/ ]?(?:${MONTHS.joinToString("|")})[a-z]*[-/ ,]*(?:\\d{4}|\\d{2})|" +
            "\\d{4}-\\d{2}-\\d{2}|\\d{1,2}$sep\\d{1,2}$again(?:\\d{4}|\\d{2}))(?!\\d)"
        date = dates("([-/.])", "\\1"); datePlain = dates("[-/.]", "[-/.]")
    }

    val amountRegex = Regex(amount, RegexOption.IGNORE_CASE)
    val dateRegex = Regex(date, RegexOption.IGNORE_CASE)
    private val numberRegex = Regex(number)
    private val named = Regex("^(\\d{1,2})[-/ ]?([A-Za-z]{3})[a-z]*[-/ ,]*(\\d+)", RegexOption.IGNORE_CASE)

    /** Whole paise or cents. */
    fun money(s: String): Long? {
        val n = numberRegex.find(s)?.value ?: return null
        val whole = n.substringBefore(dec).filter { it.isDigit() }
        val fraction = n.substringAfter(dec, "").take(minorDigits).padEnd(minorDigits, '0')
        return (whole + fraction).toLongOrNull()
    }

    private val typed = (if (dec == ',') "\\." else ",").let { g -> Regex("([0-9]+|[0-9]{1,3}(?:$g[0-9]{2,3})*$g[0-9]{3})(?:${Regex.escape(dec.toString())}([0-9]{0,$minorDigits}))?") }

    /** For amounts a person types. Refuses anything unclear, such as 12,50 or 1.234, instead of guessing. */
    fun typed(s: String): Long? {
        val m = typed.matchEntire(s.trim()) ?: return null
        return (m.groupValues[1].filter { it in '0'..'9' } + m.groupValues[2].padEnd(minorDigits, '0')).toLongOrNull()?.takeIf { it > 0 }
    }

    /** The opposite of [typed], for filling in a form. */
    fun plain(amount: Long): String {
        val s = amount.toString().padStart(minorDigits + 1, '0'); val fraction = s.takeLast(minorDigits)
        return s.dropLast(minorDigits) + if (fraction.all { it == '0' }) "" else dec + fraction
    }

    fun date(s: String): LocalDate? {
        val (y, m, d) = named.find(s)?.let { Triple(it.groupValues[3].toInt(), MONTHS.indexOf(it.groupValues[2].lowercase()) + 1, it.groupValues[1].toInt()) }
            ?: s.split('-', '/', '.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 }?.let { (a, b, c) ->
                if (s.substringBefore('-').length == 4) Triple(a, b, c) else if (dayFirst) Triple(c, b, a) else Triple(c, a, b)
            } ?: return null
        return try { LocalDate.of(if (y < 100) y + 2000 else y, m, d) } catch (e: DateTimeException) { null }
    }
}
