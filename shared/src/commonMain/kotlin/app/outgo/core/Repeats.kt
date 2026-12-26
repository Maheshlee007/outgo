package app.outgo.core

import app.outgo.data.Bill
import app.outgo.data.Kind
import app.outgo.data.Repeat
import app.outgo.data.Txn
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/** Something you seem to pay again and again, found in your own payments. */
data class Habit(val merchant: String, val key: String, val amount: Long, val repeat: Repeat, val next: LocalDate, val category: String, val accountId: String?, val times: Int)

/** Rules and numbers from PennyWise's RecurringSuggestions.kt (AGPL-3.0). */
private class Cycle(val repeat: Repeat, val gap: Int, val need: Int, val off: Int, val late: Int)

private val CYCLES = listOf(
    Cycle(Repeat.WEEKLY, 7, 4, 1, 3), Cycle(Repeat.MONTHLY, 30, 3, 3, 10), Cycle(Repeat.QUARTERLY, 91, 3, 5, 15),
    Cycle(Repeat.HALF_YEARLY, 182, 2, 7, 20), Cycle(Repeat.YEARLY, 365, 2, 10, 30),
)

/** You eat every week too, but nobody wants a reminder for it. */
private val NEVER = setOf("food", "groceries", "cafe", "transport", "fuel", "shopping", "travel", "fun", "care", "gifts")
private val VARIES = setOf("bills", "rent")

fun findHabits(txns: List<Txn>, bills: List<Bill>, not: Set<String>, today: LocalDate): List<Habit> {
    val known = bills.flatMap { listOfNotNull(merchantKey(it.name), it.payee) }.toSet() + not
    return txns.filter { it.kind == Kind.SPEND && it.category !in NEVER && it.amount > 0 }
        .groupBy { merchantKey(it.merchant) }.filterKeys { it.length >= 3 && it !in known && it != "unknownpayee" }
        .mapNotNull { (key, list) -> habit(key, list.sortedBy { it.at }, today) }.sortedBy { it.next }
}

private fun habit(key: String, list: List<Txn>, today: LocalDate): Habit? {
    if (list.size < 2) return null
    val last = list.last()
    val spread = if (last.category in VARIES) 25 else 5
    val alike = list.filter { near(it.amount, last.amount, spread) }
    // Bought at other prices in between just as often: a shop you like, not a subscription.
    if (alike.size < list.size * 0.7) return null
    val days = alike.map { it.at.toDate() }
    for (c in CYCLES) {
        if (days.size < c.need) continue
        val recent = days.takeLast(6)
        val steady = recent.zipWithNext().all { (a, b) ->
            val due = nextDue(a, c.repeat, a.day)!!
            abs(b.toEpochDays() - due.toEpochDays()) <= c.off
        }
        if (!steady) continue
        val next = nextDue(days.last(), c.repeat, days.last().day)!!
        if (today.toEpochDays() - next.toEpochDays() > c.late) return null // it stopped
        return Habit(last.merchant, key, last.amount, c.repeat, next, last.category, last.accountId, days.size)
    }
    return null
}

fun near(a: Long, b: Long, percent: Int): Boolean = abs(a - b) * 100 <= maxOf(a, b) * percent

/**
 * The bill this payment settles: the same payee, no earlier than 5 days before it is due, and about the amount. Close to the day
 * a new price is accepted too. Rules from PennyWise's RecurringCharge.kt (AGPL-3.0).
 */
fun billPaidBy(t: Txn, bills: List<Bill>): Bill? {
    if (t.kind != Kind.SPEND) return null
    val key = merchantKey(t.merchant)
    if (key.length < 3) return null
    val day = t.at.toDate().toEpochDays()
    return bills.firstOrNull { b ->
        val mine = b.payee ?: merchantKey(b.name)
        val due = b.dueAt.toDate().toEpochDays()
        (mine == key || mine.length >= 5 && key.startsWith(mine) || key.length >= 5 && mine.startsWith(key)) && day >= due - 5 &&
            (near(t.amount, b.amount, 5) || abs(day - due) <= 5 && t.amount * 2 >= b.amount && t.amount <= b.amount * 2)
    }
}

/** The bill after it was paid on [paidAt]: on to its next date, at the new price. Null when it does not repeat. */
fun Bill.paid(paidAt: Long, amount: Long = this.amount): Bill? {
    var next = dueAt.toDate()
    // Paid late: dates that have gone by are covered, or it would nag about months nobody remembers.
    do { next = nextDue(next, repeat, anchorDay) ?: return null } while (next <= paidAt.toDate())
    return copy(dueAt = next.noonMs(), lastPaidAt = paidAt, amount = amount)
}
