package app.outgo.core

import app.outgo.data.Repeat
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

private val zone get() = TimeZone.currentSystemDefault()

fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
fun Long.toDate(): LocalDate = Instant.fromEpochMilliseconds(this).toLocalDateTime(zone).date
fun Long.toTime(): LocalTime = Instant.fromEpochMilliseconds(this).toLocalDateTime(zone).time
fun LocalDate.startMs(): Long = atStartOfDayIn(zone).toEpochMilliseconds()
fun LocalDate.at(time: LocalTime): Long = atTime(time).toInstant(zone).toEpochMilliseconds()
fun LocalDate.noonMs(): Long = at(LocalTime(12, 0))

fun LocalDate.daysInMonth(): Int = LocalDate(year, month, 1).let { it.daysUntil(it.plus(1, DateTimeUnit.MONTH)) }
fun LocalDate.firstOfMonth(): LocalDate = LocalDate(year, month, 1)

/** The [day]th of this date's month, or its last day when the month is shorter. */
fun LocalDate.clampDay(day: Int): LocalDate = LocalDate(year, month, day.coerceIn(1, daysInMonth()))
fun LocalDate.plusMonths(n: Int): LocalDate = firstOfMonth().plus(n, DateTimeUnit.MONTH)
fun LocalDate.plusDays(n: Int): LocalDate = if (n >= 0) plus(n, DateTimeUnit.DAY) else minus(-n, DateTimeUnit.DAY)

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
val LocalDate.monthName: String get() = MONTHS[month.number - 1]
fun LocalDate.short(today: LocalDate? = null): String =
    "$day ${monthName.take(3)}" + if (today != null && today.year != year) " $year" else ""

fun LocalDate.friendly(today: LocalDate): String = when (today.daysUntil(this)) {
    0 -> "Today"
    -1 -> "Yesterday"
    1 -> "Tomorrow"
    else -> short(today)
}

/** "due today", "due in 3 days", "2 days late" */
fun dueWords(due: LocalDate, today: LocalDate): String = when (val d = today.daysUntil(due)) {
    0 -> "due today"
    1 -> "due tomorrow"
    -1 -> "1 day late"
    in 2..30 -> "due in $d days"
    in Int.MIN_VALUE..-2 -> "${-d} days late"
    else -> "due ${due.short(today)}"
}

fun LocalTime.clock(): String {
    val h = if (hour % 12 == 0) 12 else hour % 12
    return "$h:${minute.toString().padStart(2, '0')} ${if (hour < 12) "am" else "pm"}"
}

/** The next time a repeating bill is due after [from]. [anchorDay] keeps a 31st bill on month ends. */
fun nextDue(from: LocalDate, repeat: Repeat, anchorDay: Int): LocalDate? = when (repeat) {
    Repeat.ONCE -> null
    Repeat.WEEKLY -> from.plusDays(7)
    Repeat.MONTHLY -> from.plusMonths(1).clampDay(anchorDay)
    Repeat.YEARLY -> from.plusMonths(12).clampDay(anchorDay)
}
