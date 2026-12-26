package app.outgo.capture

import app.outgo.core.parsePaise
import app.outgo.data.Kind

/**
 * Reads "how much, to whom" out of any wording: payment app notifications, bank emails, and SMS from banks without a parser of
 * their own. Strict on purpose, because a payment that never happened is worse than one you add by hand.
 *
 * Every wording it must read or must ignore is a line in jvmTest/resources/payment-samples.tsv. Add the real message there first.
 */
object TextReader {
    private fun re(s: String) = Regex(s, RegexOption.IGNORE_CASE)

    private const val NUM = "(\\d[\\d,]*(?:\\.\\d{1,2})?)"

    /** Warnings and helplines after the payment itself; they hold misleading "to 9215..." text. */
    private val FOOTER = re("\\b(?:not (?:you|u|done by you)\\b|if not (?:you|done)|sms block|call \\d|fwd this|to block|dispute|avl|avail|available|bal(?:ance)?\\b[ :])")

    /** Not a payment that has happened: codes, failures, requests, reminders, offers, and money coming in. */
    private val IGNORE = re(
        "\\b(?:otp|one.time.password|verification code" +
            "|failed|failure|declined|unsuccessful|not processed|could not be|reversed|reversal|refund(?:ed)?|cashback" +
            "|request(?:ed|s|ing)?|pay now|will be|would be|is due|due (?:on|date|by|in)|due:|overdue|statement|min(?:imum)? due|total due|reminder|scheduled|standing instruction|autopay set" +
            "|eligible|pre.?approved|apply now|offer|off on|\\d+% off|coupon|win|won|lottery|congratulations" +
            "|paid you|sent you|paid to you|received|recvd|added to|money added)\\b",
    )
    internal val DEBIT = re("\\b(?:paid|debited|debit|dr|sent|spent|withdrawn|transferred|purchase|payment of|txn of|trnsctn of|(?:neft|imps|rtgs) of)\\b")

    /** "credited" alone is income; "debited ... X credited" (ICICI) is a payment to X. */
    private val CREDIT = re("\\b(?:credited|credit alert|credit of)\\b")
    internal val AMOUNT = re(
        "(?:₹|\\brs\\.?|\\binr)\\s*[:.]?\\s*(?:rs\\.?\\s*)?$NUM" +
            "|$NUM\\s*(?:₹|rs\\b|inr\\b)" +
            "|\\b(?:debited (?:by|for|with)|paid|sent|emi of)\\s+$NUM",
    )

    /** Money of other countries, as card alerts print it. */
    internal val ABROAD = re("\\b(USD|EUR|GBP|AED|SGD|THB|MYR|LKR|NPR|JPY|AUD|CAD|CHF|SAR|QAR|OMR|KWD|HKD|IDR|VND|NZD)\\s*$NUM")

    private const val NAME = "([A-Za-z][A-Za-z0-9&.'@_*\\- ]{1,40}?)"
    private const val STOP_IN = "\\s+(?:on|via|using|thru|through|ref|refno|upi|for|from|successfully|is|has|was|a/c|dt|txn|rrn|at|and|with|in|today|yesterday)\\b|\\s+\\d|\\s*[,;:()\\n]|\\.(?:\\s|$)|\\s*$"
    private const val STOP = "(?=$STOP_IN)"
    private val PAYEE = listOf(
        // "to VPA blinkit.rzp@hdfcbank BLINKIT on", "towards VPA q123@ybl (RAHUL SHARMA)": the printed name says more than the id
        re("\\bvpa\\s+[\\w.\\-]{2,}@[a-z]{2,}\\s+\\(?(?!(?:on|from|in|ref|upi|and|via|is|has|was|dated)\\b)([A-Za-z][A-Za-z0-9 .&'\\-]{1,40}?)\\)?(?=\\s+on\\b|\\s*[.,)]|\\s*$)"),
        re("[;,]\\s*$NAME\\s+credited\\b"), // ICICI: "debited for Rs 598; Dominos Pizza credited"
        re("\\binfo:?\\s*$NAME(?=\\.|$)"), // ICICI card email: "Info: BLINKIT."
        re("\\bcredited to\\s+(?!(?:your|a/c|acct?|account)\\b)$NAME$STOP"),
        re("\\b(?:to|towards|trf to|transfer to)\\s+(?:vpa\\s+)?(?!(?:your|you|a/c|acct?|account|vpa|the|upi|bank)\\b)$NAME$STOP"),
        re("\\bat\\s+$NAME$STOP"),
        re("\\bupi/(?:p2[am]/)?\\d+[/\\-]$NAME(?=[/.]|$STOP_IN)"), // Axis, HDFC: UPI/P2M/412839/BIGBASKET
        re("\\b(?:spent|debited)\\b.*?\\bon\\s+\\d[\\w-]+\\s+(?:on|at)\\s+$NAME$STOP"), // ICICI card: "spent ... on 02-Jun-26 on AMAZON"
        re("\\bVPA\\s+([\\w.\\-]{2,}@[a-z]{2,})"),
        re("([\\w.\\-]{2,}@[a-z]{2,})"),
    )

    fun read(text: String, at: Long): Found? {
        var t = text.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
        if (IGNORE.containsMatchIn(t)) return null
        // Some alerts start with the balance or the warning; only cut when something is left in front.
        FOOTER.find(t)?.let { if (it.range.first > 20) t = t.substring(0, it.range.first).trim() }

        val debit = DEBIT.find(t) ?: return null
        CREDIT.find(t)?.let { if (it.range.first < debit.range.first) return null }
        val m = AMOUNT.find(t) ?: return abroad(t, at, bankOf(text))
        val amount = parsePaise(m.groupValues.drop(1).first { it.isNotEmpty() }) ?: return null
        val credit = Regex("credit card", RegexOption.IGNORE_CASE).containsMatchIn(t)
        return Found(amount, Kind.SPEND, at, payee(t), bank = bankOf(text), creditCard = credit)
    }

    private fun abroad(t: String, at: Long, bank: String?): Found? {
        val (money, sum) = ABROAD.find(t)?.destructured ?: return null
        val number = sum.replace(",", "").let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }
        // Bought abroad with a card that is not called a debit card: in these alerts that is a credit card.
        return Found(0, Kind.SPEND, at, payee(t), bank = bank, creditCard = re("\\bcard\\b").containsMatchIn(t) && !re("debit card").containsMatchIn(t), abroad = "${money.uppercase()} $number")
    }

    private fun payee(t: String): String? {
        for (p in PAYEE) {
            val s = tidyName(p.find(t)?.groupValues?.get(1) ?: continue)
            if (s.length >= 2) return s
        }
        return null
    }

    /** "swiggy@ybl" -> "Swiggy", "BLINKIT" -> "Blinkit". Short all-capital names such as KFC are left alone. */
    fun tidyName(raw: String): String {
        val s = raw.trim().substringBefore('@').replace(Regex("[.\\-_* ]+$"), "").trimStart('.', '*', ' ')
        val shouting = s.length > 4 && s == s.uppercase()
        return if (!shouting && s != s.lowercase()) s
        else s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }

    private val BANKS = listOf(
        "HDFC Bank" to "hdfc", "ICICI Bank" to "icici", "Union Bank" to "union bank", "Yes Bank" to "yes ?bank", "Canara Bank" to "canara",
        "Kotak Bank" to "kotak", "Suryoday Bank" to "suryoday", "India Post Payments Bank" to "ippb|india post", "SBI" to "\\bsbi\\b|state bank",
        "Axis Bank" to "\\baxis\\b", "IDFC First Bank" to "idfc", "IndusInd Bank" to "indusind", "Bank of Baroda" to "bank of baroda|\\bbob\\b", "PNB" to "\\bpnb\\b|punjab national",
    ).map { (name, p) -> name to re(p) }

    /** Reads the bank from words, not from UPI ids: "@okhdfcbank" is the shop's bank or nobody's. */
    fun bankOf(t: String): String? {
        val words = t.replace(Regex("\\S+@\\S+"), " ")
        return BANKS.filter { it.second.containsMatchIn(words) }.singleOrNull()?.first
    }
}
