package app.outgo.core

import app.outgo.data.Account
import app.outgo.data.AccountKind
import app.outgo.data.Bill
import app.outgo.data.CardPayment
import app.outgo.data.Hint
import app.outgo.data.Kind
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.LoanPayment
import app.outgo.data.Status
import app.outgo.data.Txn
import kotlinx.datetime.LocalDate

/** What a payment adds to "spent": a refund takes away, money in and transfers do not count, nor does what others owe you for it. */
val Txn.spent: Long
    get() = when {
        status != Status.CONFIRMED -> 0
        kind == Kind.SPEND -> (amount - othersShare).coerceAtLeast(0)
        kind == Kind.REFUND -> -amount
        else -> 0
    }

fun List<Txn>.within(from: LocalDate, to: LocalDate): List<Txn> {
    val a = from.startMs()
    val b = to.plusDays(1).startMs()
    return filter { it.at in a until b }
}

fun List<Txn>.within(p: Period): List<Txn> = within(p.start, p.end)

fun List<Txn>.spent(): Long = sumOf { it.spent }

/** Biggest first. A category whose refunds outweigh its spending is left out, as a chart can't draw it. */
fun List<Txn>.byCategory(): List<Pair<String, Long>> =
    groupBy { it.category }.mapValues { it.value.spent() }.filter { it.value > 0 }.toList().sortedByDescending { it.second }

/** How this month is going against the budget. [perDay] is safe to spend on each remaining day, today included, with [bills] set aside. */
data class Pace(val spent: Long, val budget: Long?, val left: Long?, val perDay: Long?, val bills: Long = 0)

fun pace(monthTxns: List<Txn>, budget: Long?, today: LocalDate, month: Period = periodOf(today), bills: Long = 0): Pace {
    val spent = monthTxns.spent()
    val left = budget?.minus(spent)
    val days = (month.end.toEpochDays() - today.toEpochDays()).toInt() + 1
    return Pace(spent, budget, left, left?.let { ((it - bills) / days.coerceAtLeast(1)).coerceAtLeast(0) }, bills)
}

/** The budget with last month's rest on top, or its overspending taken off. One month back, and never more than one budget either way. */
fun carriedBudget(base: Long, spentBefore: Long?): Long = if (spentBefore == null) base else base + (base - spentBefore).coerceIn(-base, base)

/** Money this payment took from its account, or below zero what it brought in. */
private fun Txn.out(card: Boolean): Long = when {
    kind == Kind.INCOME || kind == Kind.REFUND -> -amount
    kind == Kind.TRANSFER && card && !isWithdrawal -> -amount // money into a card is you paying its bill
    else -> amount
}

val Txn.isWithdrawal: Boolean get() = kind == Kind.TRANSFER && merchant == WITHDRAWAL
const val WITHDRAWAL = "Cash withdrawal"

/**
 * What is in the account now: the balance last stated, and everything seen since. On a credit card, what is free to spend.
 * Your pocket also fills when you withdraw from any account. Null until a balance is known.
 */
fun balanceOf(a: Account, txns: List<Txn>): Long? {
    val base = a.balance ?: return null
    val since = txns.filter { it.at > (a.balanceAt ?: 0) && (it.status != Status.DISMISSED || it.sources.isNotEmpty() && it.maybeSameAs == null) && it.hint != Hint.GAP } // "not an expense" still left the account
    val moved = since.filter { it.accountId == a.id }.sumOf { it.out(a.kind == AccountKind.CREDIT_CARD) }
    val filled = if (a.kind == AccountKind.CASH) since.filter { it.isWithdrawal && it.accountId != a.id }.sumOf { it.amount } else 0
    return base - moved + filled
}

/** What the alerts leave unexplained when the bank states a new balance: above zero, money went out that nobody told us about. */
fun unexplained(a: Account, stated: Long, at: Long, seen: List<Txn>, untrackedIn: Long = 0): Long {
    val base = a.balance ?: return 0
    val known = seen.filter { it.accountId == a.id && it.at > (a.balanceAt ?: 0) && it.at <= at && it.hint != Hint.GAP }.sumOf { it.out(false) }
    return base - known + untrackedIn - stated
}

data class CardStatus(
    val account: Account,
    /** Being spent on now. Null until the card's dates are set. */
    val cycle: CardCycle?,
    val cycleSpent: Long,
    /** The statement that has closed: what it came to, when it is due, and whether you marked it paid. */
    val lastCycle: CardCycle?,
    val lastTotal: Long,
    val lastPaid: Boolean,
) {
    val billDue: Boolean get() = lastCycle != null && !lastPaid && lastTotal > 0
    /** Counts what you owe against the limit: this cycle plus an unpaid statement. */
    val used: Long get() = (cycleSpent + if (billDue) lastTotal else 0).coerceAtLeast(0)
}

fun cardStatus(a: Account, txns: List<Txn>, payments: List<CardPayment>, today: LocalDate): CardStatus {
    val mine = txns.filter { it.accountId == a.id && it.status == Status.CONFIRMED }
    val s = a.statementDay
    val d = a.dueDay
    if (s == null || d == null) return CardStatus(a, null, mine.within(today.firstOfMonth(), today).spent(), null, 0, false)
    val now = cardCycle(s, d, today)
    val last = now.previous(s, d)
    val total = mine.within(last.start, last.statement).spent()
    // Money that reached the card after the statement pays that statement.
    val paidIn = txns.filter { it.accountId == a.id && it.kind == Kind.TRANSFER && !it.isWithdrawal }.within(last.statement.plusDays(1), today).sumOf { it.amount }
    return CardStatus(
        a, now, mine.within(now.start, now.statement).spent(), last, total,
        payments.any { it.accountId == a.id && it.statementAt == last.statement.startMs() } || total > 0 && paidIn >= total,
    )
}

/** Still to come back or to pay back, after part payments. */
fun Loan.remaining(payments: List<LoanPayment>): Long = (amount - payments.filter { it.loanId == id }.sumOf { it.amount }).coerceAtLeast(0)

/** Something with a date you should not miss. */
data class Due(val id: String, val type: Type, val title: String, val amount: Long, val on: LocalDate) {
    enum class Type { BILL, CARD, LENT, BORROWED }
}

/** Worth a notification today: the day you asked for, the day itself, and three days of nagging when it is late. */
fun remindToday(d: Due, daysBefore: Int, today: LocalDate): Boolean {
    val left = (d.on.toEpochDays() - today.toEpochDays()).toInt()
    return left == daysBefore || left in -3..0
}

/** Everything unpaid from any time in the past up to [days] ahead, soonest first. */
fun comingUp(
    bills: List<Bill>, accounts: List<Account>, txns: List<Txn>, cardPayments: List<CardPayment>,
    loans: List<Loan>, loanPayments: List<LoanPayment>, today: LocalDate, days: Int,
): List<Due> {
    val end = today.plusDays(days)
    return buildList {
        // Paying a bill moves its date on, so every bill here is unpaid.
        bills.forEach { add(Due(it.id, Due.Type.BILL, it.name, it.amount, it.dueAt.toDate())) }
        accounts.filter { it.kind == AccountKind.CREDIT_CARD && !it.archived }.map { cardStatus(it, txns, cardPayments, today) }.filter { it.billDue }
            .forEach { add(Due(it.account.id, Due.Type.CARD, it.account.name, it.lastTotal, it.lastCycle!!.due)) }
        loans.forEach { l ->
            val left = l.remaining(loanPayments)
            if (left > 0 && l.dueAt != null) add(Due(l.id, if (l.direction == LoanDirection.LENT) Due.Type.LENT else Due.Type.BORROWED, l.person, left, l.dueAt.toDate()))
        }
    }.filter { it.on <= end }.sortedBy { it.on }
}
