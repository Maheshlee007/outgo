package app.outgo.core

import app.outgo.data.Txn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

/** What someone typed into search, understood: "swiggy last month", "over 500 #trip". The idea is JustMoney's nlsearch.ts (MIT). */
data class Search(
    val words: List<String> = emptyList(), val tags: List<String> = emptyList(),
    val min: Long? = null, val max: Long? = null, val from: LocalDate? = null, val to: LocalDate? = null,
) {
    fun matches(t: Txn, categoryLabel: String, accountName: String): Boolean {
        val day = t.at.toDate()
        if (min != null && t.amount < min || max != null && t.amount > max) return false
        if (from != null && day < from || to != null && day > to) return false
        val note = t.note.lowercase()
        if (tags.any { it !in tagsOf(t.note) }) return false
        val text = "${t.merchant} $note $categoryLabel $accountName".lowercase()
        return words.all { w -> w in text || w.all { it.isDigit() || it == '.' } && (t.amount / 100).toString().startsWith(w.substringBefore('.')) || t.ref != null && w.length >= 6 && w in t.ref }
    }
}

private val TAG = Regex("#[\\p{L}\\p{N}_-]+")

/** "#goa" anywhere in a note is a tag. Nothing to set up. */
fun tagsOf(note: String): List<String> = TAG.findAll(note.lowercase()).map { it.value }.distinct().toList()

private val OVER = Regex("\\b(?:over|above|more than|from)\\s+₹?\\s*([\\d,]+(?:\\.\\d+)?)\\b")
private val UNDER = Regex("\\b(?:under|below|less than|up to)\\s+₹?\\s*([\\d,]+(?:\\.\\d+)?)\\b")

fun readSearch(typed: String, today: LocalDate, month: Period): Search {
    var s = " " + typed.lowercase().trim() + " "
    fun cut(r: Regex): String? = r.find(s)?.also { s = s.replaceRange(it.range, " ") }?.let { it.groupValues.getOrElse(1) { "" } }
    fun word(w: String) = cut(Regex("(?<=\\s)$w(?=\\s)")) != null
    val tags = TAG.findAll(s).map { it.value }.toList()
    s = TAG.replace(s, " ")
    val min = cut(OVER)?.let(::parsePaise)
    val max = cut(UNDER)?.let(::parsePaise)
    val monday = today.plusDays(1 - today.dayOfWeek.isoDayNumber)
    val range = when {
        word("today") -> today to today
        word("yesterday") -> today.plusDays(-1).let { it to it }
        word("this week") -> monday to today
        word("last week") -> monday.plusDays(-7) to monday.plusDays(-1)
        word("this month") -> month.start to month.end
        word("last month") -> month.previous().let { it.start to it.end }
        else -> null
    }
    val small = setOf("on", "at", "in", "to", "the", "for", "and")
    val words = s.replace("₹", "").split(' ', ',').filter { it.isNotEmpty() && it !in small }
    // Someone looking for a shop called "In" still finds it.
    return Search(words.ifEmpty { if (range == null && min == null && max == null && tags.isEmpty()) s.trim().split(' ').filter { it.isNotEmpty() } else emptyList() }, tags, min, max, range?.first, range?.second)
}

/** "tea 20, auto 100 and lunch 250" -> three payments. Null when any part has no amount, so nothing is half added. */
fun readSeveral(typed: String): List<Pair<String, Long>>? {
    val parts = typed.split(Regex(",(?!\\d)|\\n|\\band\\b|\\+", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    return parts.map { p ->
        val m = Regex("(?:₹|rs\\.?\\s*)?(\\d[\\d,]*(?:\\.\\d{1,2})?)", RegexOption.IGNORE_CASE).findAll(p).lastOrNull() ?: return null
        val paise = parsePaise(m.groupValues[1]) ?: return null
        val name = p.removeRange(m.range).replace(Regex("\\b(?:for|on|rs)\\b|₹", RegexOption.IGNORE_CASE), " ").replace(Regex("\\s+"), " ").trim()
        name.replaceFirstChar { it.uppercase() } to paise
    }
}
