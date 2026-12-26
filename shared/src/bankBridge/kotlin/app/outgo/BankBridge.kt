package app.outgo.capture

import app.outgo.data.Kind
import com.pennywiseai.parser.core.TransactionType
import com.pennywiseai.parser.core.bank.BankParserFactory
import java.math.BigDecimal

private val REFUND = Regex("refund|reversal|reversed|cashback", RegexOption.IGNORE_CASE)

actual fun readBankSms(text: String, sender: String, at: Long): BankRead {
    val parsers = BankParserFactory.getParsers(sender)
    if (parsers.isEmpty()) return BankRead(false, null)
    // A parser meeting wording it was not written for may throw; that must not lose the message.
    val p = parsers.firstNotNullOfOrNull { runCatching { it.parse(text, sender, at) }.getOrNull() } ?: return BankRead(true, null)
    // ponytail: rupees only. A card used abroad reports dollars; needs a rate before it can be added up.
    if (p.currency != "INR") return BankRead(true, null)
    val amount = p.amount.multiply(BigDecimal(100)).toLong()
    if (amount <= 0) return BankRead(true, null)
    val kind = when (p.type) {
        TransactionType.EXPENSE, TransactionType.CREDIT -> Kind.SPEND
        TransactionType.INCOME -> when {
            REFUND.containsMatchIn(text) -> Kind.REFUND
            p.isFromCard -> Kind.TRANSFER // money into a credit card is you paying its bill
            else -> Kind.INCOME
        }
        // Moved to your own account or into savings: worth recording, not spending.
        TransactionType.TRANSFER, TransactionType.INVESTMENT -> Kind.TRANSFER
        TransactionType.BALANCE_UPDATE -> return BankRead(true, null)
    }
    val credit = p.type == TransactionType.CREDIT
    return BankRead(
        true,
        Found(
            amount = amount, kind = kind, at = at,
            merchant = p.merchant?.let(TextReader::tidyName),
            ref = p.reference?.filter { it.isDigit() }?.takeIf { it.length in 9..16 },
            bank = p.bankName, last4 = p.accountLast4, creditCard = credit, debitCard = p.isFromCard && !credit,
        ),
    )
}
