package app.outgo.capture

import app.outgo.core.billPaidBy
import app.outgo.core.guessCategory
import app.outgo.core.isWithdrawal
import app.outgo.core.merchantKey
import app.outgo.core.near
import app.outgo.core.paid
import app.outgo.core.remaining
import app.outgo.core.short
import app.outgo.core.toDate
import app.outgo.core.unexplained
import app.outgo.data.Account
import app.outgo.data.AccountKind
import app.outgo.data.Bill
import app.outgo.data.Channel
import app.outgo.data.Fate
import app.outgo.data.Hint
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.OutgoDao
import app.outgo.data.ReadSms
import app.outgo.data.Repeat
import app.outgo.data.SeenAlert
import app.outgo.data.Status
import app.outgo.data.Txn
import app.outgo.data.WordRule
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.uuid.Uuid

sealed interface Outcome {
    /** Not a payment, or one you do not track. */
    data object Ignored : Outcome
    /** Another alert for a payment already here. Nobody is told again. */
    data class Joined(val txn: Txn) : Outcome
    /** Waiting in the inbox for your yes. [paid] is the bill it settled. */
    data class Asked(val txn: Txn, val paid: Bill? = null) : Outcome
    data class Added(val txn: Txn, val paid: Bill? = null) : Outcome
    /** The bank says a payment will be taken on a date. It is now among your bills. */
    data class Autopay(val bill: Bill) : Outcome
}

/** The one door every SMS, email and app alert comes through. */
class Intake(private val dao: OutgoDao) {
    companion object {
        /** An SMS and an app alert can arrive in the same instant on two threads. One at a time, or both are "new". */
        private val door = Mutex()
        private const val HOUR = 60 * Matcher.MINUTE
        private const val DAY = 24 * HOUR
        /** The source of an entry made because the bank's balance fell by more than the alerts explain. */
        const val FROM_BALANCE = "balance"
    }

    suspend fun receive(alert: Alert): Outcome {
        val found = AlertReader.read(alert)
        return door.withLock { if (found == null) notPaid(alert) else paid(alert, found) }
    }

    // ---- alerts that are not a payment ----

    private suspend fun notPaid(alert: Alert): Outcome {
        if (alert.source == "sms" && AlertReader.isBusinessSender(alert.sender)) {
            readMandate(alert.text, alert.sender)?.let { m ->
                val bill = if (known(alert)) null else saveMandate(m, alert)
                note(alert, Fate.AUTOPAY, m.amount, m.name)
                return if (bill == null) Outcome.Ignored else Outcome.Autopay(bill)
            }
            readBalance(alert.text, alert.sender)?.let { b ->
                note(alert, Fate.BALANCE, b.balance, b.bank, last4 = b.last4)
                dao.accountList().firstOrNull { it.last4 == b.last4 && it.kind == AccountKind.BANK && (it.bank == null || it.bank == b.bank) }?.let { settle(it, b.balance, minOf(b.at ?: alert.at, alert.at)) }
                return Outcome.Ignored
            }
        }
        AlertReader.whyNot(alert)?.let { why -> note(alert, why, text = alert.text.takeIf { why == Fate.UNREAD }) }
        return Outcome.Ignored
    }

    private suspend fun saveMandate(m: Mandate, alert: Alert): Bill? {
        val key = merchantKey(m.name)
        val old = dao.billList().let { all ->
            all.firstOrNull { m.number != null && it.mandate == m.number } ?: all.firstOrNull { (it.payee ?: merchantKey(it.name)) == key && (it.mandate == null || m.number == null) }
        }
        if (m.stopped) { old?.let { dao.save(it.copy(autopay = false)) }; return null }
        // A set-up message without a date can't be put on a calendar, unless the bill is already there.
        val due = m.next ?: old?.dueAt ?: return null
        if (due < alert.at - DAY) return null
        val account = m.last4?.let { n -> dao.accountList().firstOrNull { it.last4 == n }?.id }
        val b = old?.copy(amount = m.amount, dueAt = maxOf(due, old.dueAt), autopay = true, mandate = m.number ?: old.mandate, accountId = old.accountId ?: account)
            ?: Bill(
                newId(), m.name, m.amount, due, Repeat.MONTHLY, due.toDate().day, guessCategory(m.name).takeIf { it != "other" } ?: "subscriptions",
                account, 1, payee = key, autopay = true, mandate = m.number,
            )
        dao.save(b)
        return b
    }

    // ---- payments ----

    private suspend fun paid(alert: Alert, read: Found): Outcome {
        // The same SMS is delivered once and can be read again from the inbox later. An app may post the same words twice for two payments.
        // A mail app posts an unread mail again when the next one arrives.
        val print = if (alert.source == "sms" || alert.source == "email") fingerprint(alert) else null
        if (print != null && dao.hasRead(print)) return Outcome.Ignored

        val words = dao.wordRuleList().firstOrNull { it.fits(alert.text, read.merchant) }
        if (words?.ignore == true || read.merchant?.let { dao.rule(merchantKey(it)) }?.ignore == true) {
            note(alert, Fate.NEVER, read)
            stated(read, alert.at)
            return Outcome.Ignored
        }

        val me = dao.setting(Keys.ME).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (read.kind == Kind.INCOME) incoming(alert, read, me, print)?.let { return it }
        // The credit may have come first. With the same reference it is your own money on its way between your accounts.
        val arrived = if (read.kind != Kind.SPEND || read.amount == 0L) emptyList()
        else dao.seenBetween(alert.at - HOUR, alert.at + HOUR).filter { it.fate == Fate.INCOME && it.amount == read.amount }
        val credit = read.ref?.takeIf { read.kind == Kind.SPEND }?.let { r -> dao.near(alert.at - HOUR, alert.at + HOUR, r).firstOrNull { it.ref == r && it.kind == Kind.INCOME && it.amount == read.amount } }
        if (credit != null) dao.save(credit.copy(status = Status.DISMISSED)) // one move, not money in and money out
        val own = read.kind == Kind.SPEND && (credit != null || isMe(me, read.merchant, alert.text) || read.ref != null && arrived.any { it.ref == read.ref })
        val a = inRupees(read).let { it.copy(kind = words?.kind ?: if (own) Kind.TRANSFER else it.kind) }

        val outcome = record(a, alert.source, words?.category)
        if (print != null) dao.save(ReadSms(print))
        val elsewhere = arrived.any { it.last4 != null && a.last4 != null && it.last4 != a.last4 }
        val done = when (outcome) {
            is Outcome.Asked -> after(outcome.txn, a, elsewhere).let { (t, bill) -> Outcome.Asked(t, bill) }
            is Outcome.Added -> after(outcome.txn, a, elsewhere).let { (t, bill) -> if (t.status == Status.PENDING) Outcome.Asked(t, bill) else Outcome.Added(t, bill) }
            else -> outcome
        }
        note(alert, when (done) { is Outcome.Asked -> Fate.ASKED; is Outcome.Added -> Fate.ADDED; else -> Fate.JOINED }, a)
        stated(a, alert.at)
        return done
    }

    /** Money coming in. Returns what became of it, or null when it is to be recorded like any payment. */
    private suspend fun incoming(alert: Alert, a: Found, me: List<String>, print: Long?): Outcome? {
        val again = known(alert)
        val around = dao.near(a.at - HOUR, a.at + HOUR, a.ref).filter { it.amount == a.amount && it.kind == Kind.SPEND && it.status != Status.DISMISSED }
        val twin = a.ref?.let { r -> around.firstOrNull { it.ref == r } }
        if (twin != null || isMe(me, a.merchant, "")) {
            if (twin != null && !again) dao.save(twin.copy(kind = Kind.TRANSFER, hint = null))
            if (print != null) dao.save(ReadSms(print))
            note(alert, Fate.OWN, a)
            stated(a, alert.at)
            return Outcome.Ignored
        }
        if (!again) {
            val paid = dao.loanPaymentList()
            val loan = dao.loanList().firstOrNull { it.direction == LoanDirection.LENT && samePerson(it.person, a.merchant) && it.remaining(paid) >= a.amount }
            if (loan != null) {
                val o = record(a, alert.source, null, loan)
                if (print != null) dao.save(ReadSms(print))
                note(alert, if (o is Outcome.Joined) Fate.JOINED else Fate.ASKED, a)
                stated(a, alert.at)
                return o
            }
            // Two of your accounts, one amount, one hour. Likely your own money, but only you can say.
            val mine = accountFor(a, make = false)
            if (mine != null) around.firstOrNull { it.accountId != null && it.accountId != mine.id && it.hint == null && !it.edited }?.let { dao.save(it.copy(hint = Hint.OWN)) }
        }
        if (dao.setting(Keys.TRACK_INCOME) == "1") return null
        note(alert, Fate.INCOME, a)
        stated(a, alert.at)
        return Outcome.Ignored
    }

    private suspend fun record(read: Found, source: String, category: String?, loan: Loan? = null): Outcome {
        val rule = read.merchant?.let { dao.rule(merchantKey(it)) }
        // Compared by the name you gave it, or every renamed shop would look like two payments.
        val a = read.copy(merchant = rule?.name ?: read.merchant)
        val seen = dao.near(a.at - Matcher.LATE, a.at + Matcher.LATE, a.ref)
        val verdict = Matcher.judge(seen, a, source)
        if (verdict is Verdict.Same) {
            val account = verdict.txn.accountId ?: accountFor(a)?.id
            val full = Matcher.complete(verdict.txn, a, source).copy(accountId = account)
            // A shop's name may only arrive with the second alert; file it properly then.
            val filed = if (!full.edited && full.merchant != verdict.txn.merchant) full.copy(category = category ?: rule?.category ?: categoryOf(full.merchant)) else full
            if (filed != verdict.txn) dao.save(filed)
            return Outcome.Joined(filed)
        }

        val unsure = verdict as? Verdict.Unsure
        val auto = unsure == null && loan == null && a.abroad == null && (rule?.alwaysAdd == true || dao.setting(Keys.AUTO_ADD) == "1")
        val txn = Txn(
            id = newId(),
            amount = a.amount,
            merchant = a.merchant ?: Matcher.UNNAMED,
            at = a.at,
            kind = a.kind,
            status = if (auto) Status.CONFIRMED else Status.PENDING,
            category = category ?: rule?.category ?: read.merchant?.let(::guessCategory) ?: "other",
            accountId = accountFor(a)?.id,
            channel = a.channel,
            ref = a.ref, bank = a.bank, last4 = a.last4,
            sources = source,
            autoAdded = auto,
            maybeSameAs = unsure?.txn?.id,
            hint = if (loan != null) Hint.REPAID else null, loanId = loan?.id,
            abroad = a.abroad,
        )
        dao.save(txn)
        return if (auto) Outcome.Added(txn) else Outcome.Asked(txn)
    }

    /** What a new payment means for everything else: a card bill, a double charge, money already missed, a bill it settles. */
    private suspend fun after(new: Txn, a: Found, arrivedElsewhere: Boolean): Pair<Txn, Bill?> {
        var t = new
        val close = if (t.amount == 0L) emptyList() else dao.near(t.at - 3 * DAY, t.at + DAY, null).filter { it.id != t.id && it.status != Status.DISMISSED && it.amount == t.amount }
        if (a.intoCard) {
            // The card says "payment received". The one debit of that size from a bank these days was the bill, not spending.
            close.filter { it.kind == Kind.SPEND && it.accountId != t.accountId && it.hint == null && !it.edited && it.amount >= 1_000_00 }.singleOrNull()
                ?.let { dao.save(it.copy(hint = Hint.OWN)) }
        } else if (t.kind == Kind.SPEND && t.maybeSameAs == null) {
            val cards = dao.accountList().filter { it.kind == AccountKind.CREDIT_CARD }.map { it.id }.toSet()
            val cardGotIt = t.amount >= 1_000_00 && t.accountId !in cards && close.any { it.kind == Kind.TRANSFER && !it.isWithdrawal && it.accountId in cards && abs(it.at - t.at) <= DAY }
            val twice = t.amount >= 100_00 && t.merchant != Matcher.UNNAMED &&
                close.any { it.kind == Kind.SPEND && merchantKey(it.merchant) == merchantKey(t.merchant) && abs(it.at - t.at) <= 10 * Matcher.MINUTE }
            if (cardGotIt || arrivedElsewhere) t = t.copy(hint = Hint.OWN) else if (twice) t = t.copy(hint = Hint.DOUBLE)
            if (t != new) dao.save(t)
        }
        // A late alert explains money the balance already said was gone.
        val gaps = t.accountId?.takeIf { t.amount > 0 && (t.kind == Kind.SPEND || t.kind == Kind.TRANSFER) }?.let { dao.gaps(it) }.orEmpty().filter { it.at >= t.at && it.at - t.at < 10 * DAY }
        val open = gaps.firstOrNull { it.status == Status.PENDING }
        if (open != null) { if (open.amount - t.amount <= 1_00) dao.deleteTxn(open.id) else dao.save(open.copy(amount = open.amount - t.amount)) }
        // You already said what the missing money was. Only you can tell whether this is it.
        else gaps.firstOrNull { it.amount == t.amount && t.maybeSameAs == null }?.let { t = t.copy(maybeSameAs = it.id, status = Status.PENDING, autoAdded = false); dao.save(t) }

        // Looked for by the name in the alert first: you may have renamed the shop but not the bill, or the other way round.
        val bills = dao.billList()
        val bill = if (t.hint == Hint.OWN) null else (a.merchant?.let { billPaidBy(t.copy(merchant = it), bills) } ?: billPaidBy(t, bills))
        if (bill != null) bill.paid(t.at, if (near(t.amount, bill.amount, 5)) bill.amount else t.amount).let { if (it == null) dao.deleteBill(bill.id) else dao.save(it) }
        return t to bill
    }

    // ---- balances ----

    private suspend fun stated(a: Found, at: Long) {
        val b = a.balance ?: return
        val account = accountFor(a, make = false) ?: return
        if ((account.kind == AccountKind.CREDIT_CARD) == a.creditCard) settle(account, b, at)
    }

    /** Takes the bank's word for the balance. If more left the account than the alerts explain, that becomes something to look at. */
    private suspend fun settle(a: Account, balance: Long, at: Long) {
        val before = a.balanceAt
        if (before != null && at < before) return // an old message, read late
        if (a.kind == AccountKind.BANK && before != null && at - before < 45 * DAY && dao.setting(Keys.CHECK_BALANCE) != "0") {
            val seen = dao.near(before, at, null)
            val other = dao.seenBetween(before + 1, at).filter { it.last4 == a.last4 }
                .sumOf { s -> when (s.fate) { Fate.INCOME, Fate.OWN -> s.amount ?: 0L; Fate.NEVER -> -(s.amount ?: 0L); else -> 0L } }
            // Payments whose account nobody knows, from an app's alert or typed in. They may be the missing ones, so they are not asked about.
            val loose = seen.filter { it.accountId == null && it.at > before && it.kind == Kind.SPEND && it.channel != Channel.CASH && it.status != Status.DISMISSED }.sumOf { it.amount }
            val gone = unexplained(a, balance, at, seen, other) - loose
            if (gone > 1_00) dao.save(
                Txn(
                    newId(), gone, Matcher.UNNAMED, at, status = Status.PENDING, accountId = a.id, channel = Channel.OTHER, bank = a.bank, last4 = a.last4,
                    sources = FROM_BALANCE, hint = Hint.GAP, note = "Between ${before.toDate().short()} and ${at.toDate().short()}",
                ),
            )
        }
        dao.save(a.copy(balance = balance, balanceAt = at))
    }

    // ---- small helpers ----

    private suspend fun note(alert: Alert, fate: Fate, a: Found) = note(alert, fate, a.amount, a.merchant, a.ref, a.last4)
    private suspend fun note(alert: Alert, fate: Fate, amount: Long? = null, who: String? = null, ref: String? = null, last4: String? = null, text: String? = null) =
        dao.save(SeenAlert(idOf(alert), alert.at, alert.source, alert.sender, fate, amount, who, ref, last4, text))

    /** An SMS read again keeps its line in the log. */
    private fun idOf(a: Alert) = if (a.source == "sms") fingerprint(a).toString() else newId()
    private suspend fun known(a: Alert) = a.source == "sms" && dao.hasSeen(idOf(a))

    /** FNV-1a. The minute is part of it, because some banks send word for word the same text for two payments. */
    private fun fingerprint(a: Alert): Long {
        var h = -3750763034362895579L
        for (c in "${a.sender}|${a.text}|${a.stamp / if (a.source == "email") DAY else 60_000L}") h = (h xor c.code.toLong()) * 1099511628211L
        return h
    }

    /** "USD 12.99" at the rate you last paid. Without one the amount stays 0 and you are asked for it. */
    private suspend fun inRupees(a: Found): Found {
        val (currency, sum) = (a.abroad ?: return a).split(' ')
        val rate = dao.setting(Keys.RATE + currency)?.toDoubleOrNull() ?: return a
        return a.copy(amount = ((sum.toDoubleOrNull() ?: return a) * rate * 100).roundToLong())
    }

    private suspend fun categoryOf(merchant: String) = dao.rule(merchantKey(merchant))?.category ?: guessCategory(merchant)

    /** The account the money left. Seen for the first time, it is set up for you: nobody types card numbers into an expense app. */
    private suspend fun accountFor(a: Found, make: Boolean = true): Account? {
        if (a.channel == Channel.CASH && a.bank == null) return null
        val all = dao.accountList()
        a.last4?.let { n -> all.firstOrNull { it.last4 == n && (a.bank == null || it.bank == null || it.bank == a.bank) }?.let { return it } }
        val bank = a.bank ?: return null
        val kind = if (a.creditCard) AccountKind.CREDIT_CARD else AccountKind.BANK
        val same = all.filter { it.bank == bank && it.kind == kind }
        // A debit card's digits are not the account's, and some alerts give no digits at all.
        if ((a.last4 == null || a.debitCard) && same.size == 1) return same[0]
        if (a.last4 == null || a.debitCard || !make) return null
        return Account(
            id = newId(),
            name = bank + if (a.creditCard) " credit card" else "",
            kind = kind, bank = bank, last4 = a.last4, sort = all.size,
        ).also { dao.save(it) }
    }

    private fun newId() = Uuid.random().toString()
}

fun WordRule.fits(text: String, merchant: String?): Boolean {
    val all = " ${merchant.orEmpty()} $text ".lowercase()
    return words.split(',').map { it.trim().lowercase() }.any { it.length >= 2 && Regex("(?<![a-z0-9])${Regex.escape(it)}(?![a-z0-9])").containsMatchIn(all) }
}

private val TITLES = setOf("mr", "mrs", "ms", "dr", "shri", "smt")
private fun nameWords(s: String) = s.substringBefore('@').lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() && it !in TITLES }

/**
 * Paying yourself. A UPI id must be the whole id; a name must agree word by word, later words may be initials. Matching parts of
 * words made "Tarun" the same as "Arun" in UPI Expense Tracker, whose rule this is.
 */
fun isMe(me: List<String>, merchant: String?, text: String): Boolean = me.any { m ->
    if ('@' in m) Regex("\\b(?:to|towards)\\s+(?:vpa\\s+)?${Regex.escape(m)}(?![\\w.-])", RegexOption.IGNORE_CASE).containsMatchIn(text)
    else {
        val mine = nameWords(m)
        val theirs = nameWords(merchant.orEmpty())
        mine.isNotEmpty() && theirs.isNotEmpty() && mine[0] == theirs[0] && (theirs.size >= 2 || mine.size == 1) &&
            mine.drop(1).zip(theirs.drop(1)).all { (a, b) -> a == b || a.length == 1 && b.startsWith(a) || b.length == 1 && a.startsWith(b) }
    }
}

/** "Ravi" in your notes is "RAVI KUMAR S" to the bank. Three letters at least, or everyone called Om owes you. */
fun samePerson(noted: String, sender: String?): Boolean {
    val a = nameWords(noted)
    val b = nameWords(sender.orEmpty())
    return a.isNotEmpty() && b.isNotEmpty() && a[0].length >= 3 && a[0] == b[0] && a.drop(1).zip(b.drop(1)).all { (x, y) -> x[0] == y[0] }
}
