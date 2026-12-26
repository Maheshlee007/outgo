package app.outgo.core

import kotlin.math.abs

/** 1234567_50 paise -> "₹12,34,567.50", with Indian digit grouping. Paise are left out when they are zero. */
fun rupees(paise: Long, symbol: Boolean = true): String {
    val a = abs(paise)
    val whole = groupIndian((a / 100).toString())
    val rest = (a % 100).toInt()
    return buildString {
        if (paise < 0) append('−')
        if (symbol) append('₹')
        append(whole)
        if (rest != 0) append('.').append(rest.toString().padStart(2, '0'))
    }
}

/** Short form for charts and tight places: ₹950, ₹12.4k, ₹3.2L, ₹1.1Cr. */
fun rupeesShort(paise: Long): String {
    val r = paise / 100
    fun one(unit: Long, suffix: String): String {
        val tenths = (r * 10 + unit / 2) / unit
        return "₹" + tenths / 10 + (if (tenths % 10 != 0L && tenths < 1000) "." + tenths % 10 else "") + suffix
    }
    return when {
        r < 1_000 -> "₹$r"
        r < 99_950 -> one(1_000, "k")
        r < 99_50_000 -> one(1_00_000, "L")
        else -> one(1_00_00_000, "Cr")
    }
}

private fun groupIndian(d: String): String {
    if (d.length <= 3) return d
    val head = d.dropLast(3)
    val first = head.length % 2
    return buildString {
        if (first == 1) append(head[0])
        head.drop(first).chunked(2).forEach { if (isNotEmpty()) append(','); append(it) }
        append(',').append(d.takeLast(3))
    }
}

/** "1,250.5" or "₹1250" -> 125050. Null for anything that is not a positive amount. */
fun parsePaise(text: String): Long? {
    val t = text.filterNot { it == ',' || it == '₹' || it.isWhitespace() }
    if (!Regex("\\d{1,9}(\\.\\d{0,2})?|\\.\\d{1,2}").matches(t)) return null
    val whole = t.substringBefore('.').ifEmpty { "0" }.toLong()
    val frac = t.substringAfter('.', "").padEnd(2, '0').toLong()
    return (whole * 100 + frac).takeIf { it > 0 }
}
