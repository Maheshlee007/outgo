package app.outgo.capture

import app.outgo.core.guessCategory
import app.outgo.core.merchantKey
import app.outgo.data.Account
import app.outgo.data.AccountKind
import app.outgo.data.Channel
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.OutgoDao
import app.outgo.data.ReadSms
import app.outgo.data.Status
import app.outgo.data.Txn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid

sealed interface Outcome {
    /** Not a payment, or one you do not track. */
    data object Ignored : Outcome
    /** Another alert for a payment already here. Nobody is told again. */
    data class Joined(val txn: Txn) : Outcome
    /** Waiting in the inbox for your yes. */
    data class Asked(val txn: Txn) : Outcome
    data class Added(val txn: Txn) : Outcome
}

/** The one door every SMS, email and app alert comes through. */
class Intake(private val dao: OutgoDao) {
    companion object {
        /** An SMS and an app alert can arrive in the same instant on two threads. One at a time, or both are "new". */
        private val door = Mutex()
    }

    suspend fun receive(alert: Alert): Outcome {
        val found = AlertReader.read(alert) ?: return Outcome.Ignored
        if (found.kind == Kind.INCOME && dao.setting(Keys.TRACK_INCOME) != "1") return Outcome.Ignored
        return door.withLock {
            // The same SMS is delivered once and can be read again from the inbox later. An app may post the same words twice for two payments.
            val print = if (alert.source == "sms") fingerprint(alert) else null
            if (print != null && dao.hasRead(print)) return@withLock Outcome.Ignored
            record(found, alert.source).also { if (print != null) dao.save(ReadSms(print)) }
        }
    }

    /** FNV-1a. The minute is part of it, because some banks send word for word the same text for two payments. */
    private fun fingerprint(a: Alert): Long {
        var h = -3750763034362895579L
        for (c in "${a.sender}|${a.text}|${a.at / 60_000}") h = (h xor c.code.toLong()) * 1099511628211L
        return h
    }

    private suspend fun record(a: Found, source: String): Outcome {
        val seen = dao.near(a.at - Matcher.LATE, a.at + Matcher.LATE, a.ref)
        val verdict = Matcher.judge(seen, a, source)
        if (verdict is Verdict.Same) {
            val account = verdict.txn.accountId ?: accountFor(a)?.id
            val full = Matcher.complete(verdict.txn, a, source).copy(accountId = account)
            // A shop's name may only arrive with the second alert; file it properly then.
            val filed = if (!full.edited && full.merchant != verdict.txn.merchant) full.copy(category = categoryOf(full.merchant)) else full
            if (filed != verdict.txn) dao.save(filed)
            return Outcome.Joined(filed)
        }

        val rule = a.merchant?.let { dao.rule(merchantKey(it)) }
        val unsure = verdict as? Verdict.Unsure
        val auto = unsure == null && (rule?.alwaysAdd == true || dao.setting(Keys.AUTO_ADD) == "1")
        val txn = Txn(
            id = Uuid.random().toString(),
            amount = a.amount,
            merchant = rule?.name ?: a.merchant ?: Matcher.UNNAMED,
            at = a.at,
            kind = a.kind,
            status = if (auto) Status.CONFIRMED else Status.PENDING,
            category = rule?.category ?: a.merchant?.let(::guessCategory) ?: "other",
            accountId = accountFor(a)?.id,
            channel = a.channel,
            ref = a.ref, bank = a.bank, last4 = a.last4,
            sources = source,
            autoAdded = auto,
            maybeSameAs = unsure?.txn?.id,
        )
        dao.save(txn)
        return if (auto) Outcome.Added(txn) else Outcome.Asked(txn)
    }

    private suspend fun categoryOf(merchant: String) = dao.rule(merchantKey(merchant))?.category ?: guessCategory(merchant)

    /** The account the money left. Seen for the first time, it is set up for you: nobody types card numbers into an expense app. */
    private suspend fun accountFor(a: Found): Account? {
        if (a.channel == Channel.CASH && a.bank == null) return null
        val all = dao.accountList()
        a.last4?.let { n -> all.firstOrNull { it.last4 == n && (a.bank == null || it.bank == null || it.bank == a.bank) }?.let { return it } }
        val bank = a.bank ?: return null
        val kind = if (a.creditCard) AccountKind.CREDIT_CARD else AccountKind.BANK
        val same = all.filter { it.bank == bank && it.kind == kind }
        // A debit card's digits are not the account's, and some alerts give no digits at all.
        if ((a.last4 == null || a.debitCard) && same.size == 1) return same[0]
        if (a.last4 == null) return null
        return Account(
            id = Uuid.random().toString(),
            name = bank + if (a.creditCard) " credit card" else "",
            kind = kind, bank = bank, last4 = a.last4, sort = all.size,
        ).also { dao.save(it) }
    }
}
