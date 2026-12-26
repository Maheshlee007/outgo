package app.outgo.core

import kotlinx.datetime.LocalDate

/** One statement period of a credit card. Everything bought from [start] to [statement], both included, is on this bill. */
data class CardCycle(val start: LocalDate, val statement: LocalDate, val due: LocalDate) {
    operator fun contains(d: LocalDate) = d in start..statement
}

/**
 * The cycle a purchase on [date] falls in. Rules adapted from JustMoney (MIT) and PennyWise: a statement on the 31st closes
 * on the last day of a shorter month, and the due date is the first [dueDay] after the statement, never the statement day itself.
 */
fun cardCycle(statementDay: Int, dueDay: Int, date: LocalDate): CardCycle {
    val thisMonth = date.clampDay(statementDay)
    val statement = if (thisMonth >= date) thisMonth else date.plusMonths(1).clampDay(statementDay)
    val previous = statement.plusMonths(-1).clampDay(statementDay)
    val sameMonth = statement.clampDay(dueDay)
    val due = if (sameMonth > statement) sameMonth else statement.plusMonths(1).clampDay(dueDay)
    return CardCycle(previous.plusDays(1), statement, due)
}

fun CardCycle.previous(statementDay: Int, dueDay: Int): CardCycle = cardCycle(statementDay, dueDay, start.plusDays(-1))
