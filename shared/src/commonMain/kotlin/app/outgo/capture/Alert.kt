package app.outgo.capture

import app.outgo.data.Channel
import app.outgo.data.Kind

/**
 * One message as the phone delivered it. Never stored: only what is read out of it is kept.
 * [source] is "sms", "email" or "app:<package>"; [sender] is the SMS header or the app's package.
 */
data class Alert(val source: String, val sender: String, val text: String, val at: Long)

/** A payment read out of an [Alert]. */
data class Found(
    val amount: Long,
    val kind: Kind,
    val at: Long,
    /** Null when the message does not say who was paid. */
    val merchant: String? = null,
    val ref: String? = null,
    val bank: String? = null,
    val last4: String? = null,
    val creditCard: Boolean = false,
    val debitCard: Boolean = false,
    val channel: Channel = Channel.OTHER,
)

/** [known] is true when the sender is a bank we have a parser for, even if this message is not a payment. */
class BankRead(val known: Boolean, val found: Found?)

/** PennyWise's bank parsers, reached per platform because they are written against java.math. */
expect fun readBankSms(text: String, sender: String, at: Long): BankRead

object AlertReader {
    fun read(a: Alert): Found? = when {
        a.source == "sms" -> if (isBusinessSender(a.sender)) {
            val bank = readBankSms(a.text, a.sender, a.at)
            // A known bank with new wording still deserves a try with the general reader, which is strict about what it accepts.
            (bank.found ?: TextReader.read(a.text, a.at))?.let { refine(it, a.text) }
        } else null
        a.source == "email" -> BankEmail.alertOf(a.text)?.let { t -> TextReader.read(t, a.at)?.let { refine(it, t) } }
        else -> TextReader.read(a.text, a.at)?.let { refine(it, a.text) }
    }

    /**
     * Banks write from a name such as VM-HDFCBK-S. A phone number is a person, and "-P" is an advert by TRAI's own rule.
     * Rule adapted from JustMoney (MIT).
     */
    fun isBusinessSender(sender: String): Boolean {
        val s = sender.trim().uppercase()
        return !s.endsWith("-P") && !s.matches(Regex("\\+?[0-9 ]{6,}")) &&
            s.matches(Regex("[A-Z0-9]{2}-?[A-Z0-9&]{3,9}(-[A-Z])?|[A-Z][A-Z0-9]{4,10}"))
    }

    private val CARD_BILL = Regex("credit card (?:bill|payment)|(?:payment|bill).{0,40}towards your .{0,30}credit card|card bill", RegexOption.IGNORE_CASE)
    private val ATM = Regex("\\batm\\b|cash withdraw|\\bwithdrawn\\b", RegexOption.IGNORE_CASE)
    private val NAMELESS = Regex("(?:upi|bank|card|neft|imps|mobile banking|net ?banking|atm|cash)? ?(?:transaction|transfer|payment|debit|withdrawal|txn)", RegexOption.IGNORE_CASE)

    /** Machine-made UPI ids of shop QR codes, and phone numbers: true, but not a name anyone recognises. */
    private val MACHINE_ID = Regex("(?:paytmqr|phonepeqr|gpay-|bharatpe|paytm-|ptys|q)[a-z0-9.\\-]*\\d{3,}[a-z0-9.\\-]*|\\d{6,}.*", RegexOption.IGNORE_CASE)

    /** Paid to a shop's Paytm QR code: Paytm carried the money, it is not who got it. */
    private val QR_ID = Regex("paytmqr|phonepeqr|bharatpe|gpay-|\\bq\\d{6,}", RegexOption.IGNORE_CASE)
    private val CARRIER = Regex("(?:paytm|phonepe|google ?pay|gpay|bharatpe|upi)(?: (?:qr|merchant))?", RegexOption.IGNORE_CASE)

    /** Money that only moved between your own pockets must not be counted as spent. */
    private fun refine(f: Found, text: String): Found {
        val named = f.merchant?.trim()?.takeUnless { it.isEmpty() || NAMELESS.matches(it) || MACHINE_ID.matches(it) || CARRIER.matches(it) && QR_ID.containsMatchIn(text) }
        val g = f.copy(merchant = named, ref = f.ref ?: refOf(text), last4 = f.last4 ?: last4Of(text), channel = if (f.channel == Channel.OTHER) channelOf(text, f) else f.channel)
        return when {
            g.kind == Kind.SPEND && ATM.containsMatchIn(text) -> g.copy(kind = Kind.TRANSFER, merchant = "Cash withdrawal", channel = Channel.CASH)
            g.kind != Kind.REFUND && (CARD_BILL.containsMatchIn(text) || named?.lowercase() in setOf("cred", "cred club")) -> g.copy(kind = Kind.TRANSFER, merchant = "Card bill")
            else -> g
        }
    }

    private fun channelOf(t: String, f: Found): Channel = when {
        Regex("\\bupi\\b|\\bvpa\\b|@upi_|[\\w.]@[a-z]{2,}", RegexOption.IGNORE_CASE).containsMatchIn(t) -> Channel.UPI
        f.creditCard || f.debitCard || Regex("\\bcard\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> Channel.CARD
        Regex("\\b(?:neft|imps|rtgs|net ?banking)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> Channel.NETBANKING
        else -> Channel.UPI
    }

    private val REFS = listOf(
        Regex("\\b(?:upi\\s*)?(?:ref(?:erence)?(?:\\s*(?:no|number|id)\\.?)?|utr(?:\\s*(?:no|number)\\.?)?|rrn|(?:transaction|txn)\\s*(?:reference\\s*)?(?:id|no|number)\\.?)\\s*(?:is\\s*)?[:#.-]*\\s*(\\d{9,16})\\b", RegexOption.IGNORE_CASE),
        Regex("\\bupi\\s*[:#/-]?\\s*(\\d{12})\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:upi|imps)/(?:[^/\\s]+(?: [^/\\s]+)*/)?(\\d{12})(?:/|\\b)", RegexOption.IGNORE_CASE),
    )

    /** The UPI or UTR reference number. Patterns from JustMoney (MIT). */
    fun refOf(t: String): String? = REFS.firstNotNullOfOrNull { it.find(t)?.groupValues?.get(1) }

    private val LAST4 = Regex("\\b(?:a/c|acc?t?|account|card)\\b[^\\d\\n]{0,24}?[x*•]*(\\d{4})\\b", RegexOption.IGNORE_CASE)
    fun last4Of(t: String): String? = LAST4.find(t)?.groupValues?.get(1)
}

/**
 * Alerts that arrive as a mail app's notification. Mail footers ("never share your OTP") trip filters written for SMS, so they
 * are cut first. Adapted from JustMoney (MIT).
 */
object BankEmail {
    private val APP = Regex("com\\.google\\.android\\.gm(\\.lite)?|.*outlook.*|.*\\bemail\\b.*|.*\\.mail\\b.*|.*yahoo\\.mobile.*|.*protonmail.*", RegexOption.IGNORE_CASE)
    private val FOOTER = Regex("\\b(?:if\\s+(?:you\\s+(?:did|have|do)\\s+not|not\\s+(?:you|done|u)\\b|this\\s+(?:was|is)\\s+not)|not\\s+you\\s*\\?|never\\s+share|(?:do\\s+not|don['’]t)\\s+share|please\\s+do\\s+not|(?:warm\\s+)?regards\\b)[\\s\\S]*$", RegexOption.IGNORE_CASE)
    private val BANK = Regex("\\b(?:bank|hdfc|icici|sbi|axis|kotak|pnb|uco|idfc|idbi|indusind|rbl|bob|canara|union|yes ?bank|suryoday|ippb|india post)\\b", RegexOption.IGNORE_CASE)
    private val CARD_USED = Regex("\\bused\\s+for\\s+(?:an?\\s+)?(?:online\\s+)?transaction\\b", RegexOption.IGNORE_CASE)

    fun isMailApp(pkg: String) = APP.matches(pkg)

    /** The alert without its footer, or null when no bank is named: an order confirmation is not proof of payment. */
    fun alertOf(all: String): String? =
        if (!BANK.containsMatchIn(all)) null else CARD_USED.replace(FOOTER.replaceFirst(all, ""), "spent in a transaction")
}
