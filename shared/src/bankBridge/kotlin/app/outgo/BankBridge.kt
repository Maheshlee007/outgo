package app.outgo.capture

import app.outgo.core.noonMs
import app.outgo.data.Kind
import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.bank.BankParserFactory
import com.pennywiseai.parser.core.bank.BaseIndianBankParser
import com.pennywiseai.parser.core.bank.HDFCBankParser
import kotlinx.datetime.LocalDate
import java.math.BigDecimal

private val REFUND = Regex("refund|reversal|reversed|cashback", RegexOption.IGNORE_CASE)

/** "debited from your Kotak Bank AC X4444": some parsers take that for the shop. */
private val OWN_ACCOUNT = Regex("^your\\b.*\\b(?:bank|a/?c|acct|account|card)\\b", RegexOption.IGNORE_CASE)

private fun BigDecimal.paise(): Long = multiply(BigDecimal(100)).toLong()

actual fun readBankSms(text: String, sender: String, at: Long): BankRead {
    val parsers = BankParserFactory.getParsers(sender)
    if (parsers.isEmpty()) return BankRead(false, null)
    // A parser meeting wording it was not written for may throw; that must not lose the message.
    val p = parsers.firstNotNullOfOrNull { runCatching { it.parse(text, sender, at) }.getOrNull() } ?: return BankRead(true, null)
    val home = p.currency == "INR"
    val amount = p.amount.paise()
    if (amount <= 0) return BankRead(true, null)
    // Money into a credit card is you paying its bill.
    val intoCard = p.type == TransactionType.INCOME && p.isFromCard && !REFUND.containsMatchIn(text)
    val kind = when (p.type) {
        TransactionType.EXPENSE, TransactionType.CREDIT -> Kind.SPEND
        TransactionType.INCOME -> if (REFUND.containsMatchIn(text)) Kind.REFUND else if (intoCard) Kind.TRANSFER else Kind.INCOME
        // Moved to your own account or into savings: worth recording, not spending.
        TransactionType.TRANSFER, TransactionType.INVESTMENT -> Kind.TRANSFER
        TransactionType.BALANCE_UPDATE -> return BankRead(true, null)
    }
    if (!home && kind != Kind.SPEND) return BankRead(true, null)
    val credit = p.type == TransactionType.CREDIT || intoCard
    return BankRead(
        true,
        Found(
            amount = if (home) amount else 0, kind = kind, at = at,
            merchant = p.merchant?.takeUnless(OWN_ACCOUNT::containsMatchIn)?.let(TextReader::tidyName),
            ref = p.reference?.filter { it.isDigit() }?.takeIf { it.length in 9..16 },
            bank = p.bankName, last4 = p.accountLast4, creditCard = credit, debitCard = p.isFromCard && !credit,
            abroad = if (home) null else "${p.currency} ${p.amount.stripTrailingZeros().toPlainString()}",
            // On a credit card the parsers put what is still free to spend in creditLimit; its "balance" can mean either thing.
            balance = if (!home) null else if (credit) p.creditLimit?.paise() else p.balance?.paise(),
            intoCard = intoCard,
        ),
    )
}

private val STOPPED = Regex("\\b(?:cancel|cancelled|canceled|revoked|paused|deleted)\\b", RegexOption.IGNORE_CASE)
private val DATE = Regex("(\\d{1,2})[-/ ](\\d{1,2}|[A-Za-z]{3})[-/ ](\\d{4}|\\d{2})")
private const val MONTHS = "janfebmaraprmayjunjulaugsepoctnovdec"

actual fun readMandate(text: String, sender: String): Mandate? {
    val parser = BankParserFactory.getParsers(sender).firstNotNullOfOrNull { it as? BaseIndianBankParser } ?: return null
    val m = runCatching {
        (parser as? HDFCBankParser)?.let { it.parseEMandateSubscription(text) ?: it.parseFutureDebit(text) } ?: parser.parseMandateSubscription(text)
    }.getOrNull() ?: return null
    val amount = m.amount.paise()
    val name = TextReader.tidyName(m.merchant)
    if (amount <= 0 || name.length < 3 || m.merchant.startsWith("Unknown")) return null
    return Mandate(name, amount, m.nextDeductionDate?.let(::day), m.umn, m.accountLast4, STOPPED.containsMatchIn(text))
}

/** "03-Jan-27", "03/01/27" or "03-01-2027". The parsers hand the date over as printed. */
private fun day(s: String): Long? {
    val (d, m, y) = DATE.find(s)?.destructured ?: return null
    val month = m.toIntOrNull() ?: ((MONTHS.indexOf(m.lowercase()).takeIf { it >= 0 && it % 3 == 0 } ?: return null) / 3 + 1)
    return runCatching { LocalDate(y.toInt().let { if (it < 100) 2000 + it else it }, month, d.toInt()).noonMs() }.getOrNull()
}

actual fun readBalance(text: String, sender: String): Stated? = BankParserFactory.getParsers(sender).firstNotNullOfOrNull { p ->
    (p as? BaseIndianBankParser)?.let { runCatching { it.parseBalanceUpdate(text) }.getOrNull() }
        ?.let { b -> b.accountLast4?.let { Stated(b.bankName, it, b.balance.paise()) } }
}
