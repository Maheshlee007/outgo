package app.outgo.data

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** Money is always whole paise, never a floating point number. Times are epoch milliseconds. */

/** What a payment means for your totals. Only [SPEND] adds and only [REFUND] subtracts. */
enum class Kind { SPEND, INCOME, REFUND, TRANSFER }

/** [PENDING] waits for a yes in the inbox and is not in any total. [DISMISSED] is kept so that a late email about it stays quiet. */
enum class Status { PENDING, CONFIRMED, DISMISSED }

/** Why a payment needs a second look. The words are in ui/Home.kt. */
enum class Hint {
    /** The bank's balance fell by more than the alerts explain. */
    GAP,
    /** The same amount reached another of your accounts, or your card, around then. */
    OWN,
    /** Someone who owes you sent money. */
    REPAID,
    /** Same shop, same amount, minutes apart. */
    DOUBLE,
}

/** How the money moved, which is not where it came from: a RuPay credit card can pay by UPI. */
enum class Channel { UPI, CARD, NETBANKING, CASH, OTHER }

enum class AccountKind { BANK, CREDIT_CARD, WALLET, CASH }

enum class Repeat { ONCE, WEEKLY, MONTHLY, QUARTERLY, HALF_YEARLY, YEARLY }

enum class LoanDirection { LENT, BORROWED }

@Serializable
@Entity(tableName = "txn", indices = [Index("at"), Index("status"), Index("ref")])
data class Txn(
    @PrimaryKey val id: String,
    val amount: Long,
    val merchant: String,
    val at: Long,
    val kind: Kind = Kind.SPEND,
    val status: Status = Status.CONFIRMED,
    val category: String = "other",
    val accountId: String? = null,
    val channel: Channel = Channel.UPI,
    val note: String = "",
    /** Bank or UPI reference number: the surest sign that two alerts are one payment. */
    val ref: String? = null,
    val bank: String? = null,
    val last4: String? = null,
    /** Where it was seen: "sms", "email", "app:<package>", comma separated. Empty when typed in by hand. */
    val sources: String = "",
    val autoAdded: Boolean = false,
    /** You changed it by hand, so alerts may only fill gaps. */
    val edited: Boolean = false,
    /** Set when this may be another alert for that payment and only you can tell. */
    val maybeSameAs: String? = null,
    /** Reserved for trips. */
    val tripId: String? = null,
    val updatedAt: Long = at,
    /** What other people owe you for this. It is in [amount], because it left your account, but it is not your spending. */
    @ColumnInfo(defaultValue = "0") val othersShare: Long = 0,
    val hint: Hint? = null,
    /** With [Hint.REPAID]: the loan it may pay back. */
    val loanId: String? = null,
    /** "USD 12.99" when the card was charged in other money. [amount] is then 0 or worked out from the last rate you gave. */
    val abroad: String? = null,
)

@Serializable
@Entity(tableName = "account")
data class Account(
    @PrimaryKey val id: String,
    val name: String,
    val kind: AccountKind,
    val bank: String? = null,
    val last4: String? = null,
    /** Credit cards only: the days of the month the statement closes and the bill is due. */
    val statementDay: Int? = null,
    val dueDay: Int? = null,
    val limit: Long? = null,
    val sort: Int = 0,
    val archived: Boolean = false,
    /** What the bank last said, or you did: money in the account, or on a credit card what is still free to spend. */
    val balance: Long? = null,
    val balanceAt: Long? = null,
)

/** What you taught the app about a shop or person. The key is [app.outgo.core.merchantKey]. */
@Serializable
@Entity(tableName = "merchant_rule")
data class MerchantRule(
    @PrimaryKey val key: String,
    val category: String,
    val name: String? = null,
    /** Add this shop's payments without asking, even when the app is set to ask. */
    val alwaysAdd: Boolean = false,
    /** Never record or ask about this one. */
    @ColumnInfo(defaultValue = "0") val ignore: Boolean = false,
)

/** "If the message has any of these words, then…", for what a shop's name alone can't tell. */
@Serializable
@Entity(tableName = "word_rule")
data class WordRule(
    @PrimaryKey val id: String,
    /** Comma separated. Any one of them is enough. */
    val words: String,
    val category: String? = null,
    val kind: Kind? = null,
    val ignore: Boolean = false,
)

/** [category] is "" for the whole month's budget. */
@Serializable
@Entity(tableName = "budget")
data class Budget(@PrimaryKey val category: String, val amount: Long)

@Serializable
@Entity(tableName = "category")
data class CustomCategory(@PrimaryKey val id: String, val label: String, val icon: String, val color: Long)

@Serializable
@Entity(tableName = "bill")
data class Bill(
    @PrimaryKey val id: String,
    val name: String,
    val amount: Long,
    val dueAt: Long,
    val repeat: Repeat = Repeat.MONTHLY,
    /** The day it was first set to, so a bill due on the 31st does not drift to the 28th after February. */
    val anchorDay: Int,
    val category: String = "bills",
    val accountId: String? = null,
    val remindDaysBefore: Int = 1,
    val lastPaidAt: Long? = null,
    /** The name alerts use, when you call the bill something else. */
    val payee: String? = null,
    /** The bank said it takes this one by itself. */
    @ColumnInfo(defaultValue = "0") val autopay: Boolean = false,
    /** The bank's number for an autopay, so that a change or the next notice finds it. */
    val mandate: String? = null,
)

@Serializable
@Entity(tableName = "loan")
data class Loan(
    @PrimaryKey val id: String,
    val person: String,
    val direction: LoanDirection,
    val amount: Long,
    val at: Long,
    val dueAt: Long? = null,
    val note: String = "",
    val phone: String? = null,
)

@Serializable
@Entity(tableName = "loan_payment", indices = [Index("loanId")])
data class LoanPayment(@PrimaryKey val id: String, val loanId: String, val amount: Long, val at: Long)

/** A paid credit card bill, so that a paid statement stops asking to be paid. */
@Serializable
@Entity(tableName = "card_payment", primaryKeys = ["accountId", "statementAt"])
data class CardPayment(val accountId: String, val statementAt: Long, val paidAt: Long)

/** A bank SMS already dealt with, by fingerprint, so reading the inbox again finds only what was missed. */
@Entity(tableName = "read_sms")
data class ReadSms(@PrimaryKey val print: Long)

/** What became of one alert. Its words are kept only when they looked like a payment nobody could read, and then for 30 days. */
@Entity(tableName = "seen_alert", indices = [Index("at")])
data class SeenAlert(
    @PrimaryKey val id: String,
    val at: Long,
    val source: String,
    val sender: String,
    val fate: Fate,
    val amount: Long? = null,
    val who: String? = null,
    val ref: String? = null,
    val last4: String? = null,
    val text: String? = null,
)

/** The words for each are in ui/Upkeep.kt. */
enum class Fate { ASKED, ADDED, JOINED, REPEATED, INCOME, OWN, NEVER, AUTOPAY, BALANCE, CODE, FAILED, REQUEST, LATER, OFFER, REFUND, OTHER, UNREAD }

@Serializable
@Entity(tableName = "setting")
data class Setting(@PrimaryKey val key: String, val value: String)
