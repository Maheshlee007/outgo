package app.outgo.capture

import app.outgo.core.merchantKey
import app.outgo.data.Hint
import app.outgo.data.Kind
import app.outgo.data.Txn
import kotlin.math.abs

sealed interface Verdict {
    data object New : Verdict
    /** Another alert for a payment already here: add what it knows, stay quiet. */
    data class Same(val txn: Txn) : Verdict
    /** Could be either, so ask. */
    data class Unsure(val txn: Txn) : Verdict
}

/**
 * One payment is reported by the bank's SMS, its email, its app and the UPI app. This decides whether an alert is a payment
 * already recorded. The order of the rules matters, and the rules lean towards asking: a wrong merge hides a payment, a wrong
 * split counts it twice. Built on the ideas in JustMoney's samePayment.ts (MIT).
 */
object Matcher {
    const val MINUTE = 60_000L
    /** Alerts for one payment normally land within this long of each other. */
    const val WINDOW = 15 * MINUTE
    /** Emails can be hours late. Then only the same shop counts as proof. */
    const val LATE = 6 * 60 * MINUTE
    /** An app posting the same notification again. */
    const val REPOST = 2 * MINUTE

    fun judge(seen: List<Txn>, a: Found, source: String): Verdict {
        // Both sides of a transfer between your own accounts carry one reference, so the direction must agree too.
        a.ref?.let { r -> seen.firstOrNull { it.ref == r && (it.amount == a.amount || it.edited && r.length == 12) && it.abroad == a.abroad && comesIn(it.kind) == comesIn(a.kind) }?.let { return Verdict.Same(it) } }

        val fits = seen.filter { possible(it, a) }.sortedBy { abs(it.at - a.at) }
        fits.firstOrNull { clearlySame(it, a, source) }?.let { return Verdict.Same(it) }
        fits.firstOrNull { abs(it.at - a.at) <= WINDOW && !it.seenBy(source) }?.let { return Verdict.Unsure(it) }
        return Verdict.New
    }

    private fun comesIn(k: Kind) = k == Kind.INCOME || k == Kind.REFUND

    /** Nothing about the two rules out that they are one payment. */
    private fun possible(t: Txn, a: Found): Boolean {
        if (t.amount != a.amount || comesIn(t.kind) != comesIn(a.kind) || t.abroad != a.abroad) return false
        if (abs(t.at - a.at) > LATE) return false
        val (r1, r2) = t.ref to a.ref
        // An app's own order number and the bank's 12 digits can both belong to one payment, so only like is compared with like.
        if (r1 != null && r2 != null && r1.length == r2.length && r1 != r2) return false
        if (t.last4 != null && a.last4 != null && t.last4 != a.last4) return false
        return true
    }

    private fun clearlySame(t: Txn, a: Found, source: String): Boolean {
        val gap = abs(t.at - a.at)
        val names = compareNames(t.merchant.takeUnless { it == UNNAMED }, a.merchant)
        return when {
            // One source does not report a payment twice, except when an app posts its notification again. Two teas stay two teas.
            t.seenBy(source) -> names == Names.ALIKE && gap <= REPOST && (a.ref == null || a.ref == t.ref)
            // Typed in by hand moments ago, and now the bank confirms it.
            t.sources.isEmpty() -> gap <= WINDOW && names != Names.DIFFERENT
            names == Names.ALIKE -> gap <= WINDOW || source == "email" || t.seenBy("email")
            names == Names.UNKNOWN -> gap <= WINDOW
            else -> false
        }
    }

    private enum class Names { ALIKE, UNKNOWN, DIFFERENT }

    private fun compareNames(a: String?, b: String?): Names {
        val x = a?.let(::merchantKey).orEmpty()
        val y = b?.let(::merchantKey).orEmpty()
        if (x.length < 2 || y.length < 2) return Names.UNKNOWN
        val short = minOf(x.length, y.length)
        // "Rahul" from a UPI id and "Rahul Sharma" from the app are one person; "Ram" and "Raman" are too short to say.
        return if (x == y || short >= 4 && (x.startsWith(y) || y.startsWith(x))) Names.ALIKE else Names.DIFFERENT
    }

    private fun Txn.seenBy(source: String) = source in sources.split(',')

    /** Shown until an alert or you give the payment a name. */
    const val UNNAMED = "Unknown payee"

    /** What a later alert adds. Anything you edited, and anything already known, is left as it is. */
    fun complete(t: Txn, a: Found, source: String): Txn {
        val fuller = a.merchant != null && !t.edited &&
            (t.merchant == UNNAMED || merchantKey(a.merchant).let { it.length > merchantKey(t.merchant).length && it.startsWith(merchantKey(t.merchant)) })
        return t.copy(
            merchant = if (fuller) a.merchant!! else t.merchant,
            // The bank's 12 digits replace an app's own number: they are what the other alerts carry.
            ref = if (t.ref == null || t.ref.length != 12 && a.ref?.length == 12) a.ref ?: t.ref else t.ref,
            bank = t.bank ?: a.bank,
            last4 = t.last4 ?: a.last4,
            hint = t.hint.takeUnless { it == Hint.GAP },
            // The app's alert can beat the SMS by seconds. The earlier time is right, and a balance stated then already includes it.
            at = if (t.edited && t.at - a.at > WINDOW) t.at else minOf(t.at, a.at),
            kind = if (t.kind == Kind.SPEND && a.kind == Kind.TRANSFER && !t.edited) Kind.TRANSFER else t.kind,
            sources = (t.sources.split(',') + source).filter { it.isNotEmpty() }.distinct().joinToString(","),
        )
    }
}
