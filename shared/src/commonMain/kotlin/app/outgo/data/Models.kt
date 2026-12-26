package app.outgo.data

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** Money is always whole paise, never a floating point number. Times are epoch milliseconds. */

/** What a payment means for your totals. Only [SPEND] adds and only [REFUND] subtracts. */
enum class Kind { SPEND, INCOME, REFUND, TRANSFER }

/** [PENDING] waits for a yes in the inbox and is not in any total. [DISMISSED] is kept so that a late email about it stays quiet. */
enum class Status { PENDING, CONFIRMED, DISMISSED }

/** How the money moved, which is not where it came from: a RuPay credit card can pay by UPI. */
enum class Channel { UPI, CARD, NETBANKING, CASH, OTHER }

enum class AccountKind { BANK, CREDIT_CARD, WALLET, CASH }

enum class Repeat { ONCE, WEEKLY, MONTHLY, YEARLY }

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

@Serializable
@Entity(tableName = "setting")
data class Setting(@PrimaryKey val key: String, val value: String)
