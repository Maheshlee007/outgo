package app.outgo.data

import app.outgo.core.guessCategory
import app.outgo.core.toDate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

/** Names of the rows in the setting table. Values are "1" or missing unless noted. */
object Keys {
    const val AUTO_ADD = "autoAdd"
    const val TRACK_INCOME = "trackIncome"
    const val HIDE_AMOUNTS = "hideAmounts"
    const val APP_LOCK = "appLock"
    const val WELCOMED = "welcomed"
    /** "dark", "light", or missing to follow the phone. */
    const val THEME = "theme"
    /** Packages you picked to watch, comma separated. */
    const val WATCHED = "watchedApps"
    /** "0" turns bill and lending reminders off. */
    const val REMIND = "remind"

    /** The day your month starts on, "1" to "31". Missing means the 1st. */
    const val MONTH_START = "monthStart"
    /** What was left of a budget moves to the next month. */
    const val CARRY_OVER = "carryOver"
    /** Your name and UPI ids, comma separated, so that paying yourself is not spending. */
    const val ME = "me"
    /** Shops you said don't repeat, as merchant keys, comma separated. */
    const val NOT_REPEATING = "notRepeating"
    /** "0" stops comparing with the balance the bank states. */
    const val CHECK_BALANCE = "checkBalance"
    /** "daily", "weekly" or missing. */
    const val RECAP = "recap"
    /** Rupees for one of another currency, for example "rate:USD" = "84.2". */
    const val RATE = "rate:"

    /** Where the daily backup goes, and how the last one went. */
    const val BACKUP_FOLDER = "backupFolder"
    const val BACKUP_PASSWORD = "backupPassword"
    const val BACKUP_AT = "backupAt"
    const val BACKUP_FAILED = "backupFailed"
    /** The budget warnings already given: "told:food" = "2026-12-01/80". */
    const val TOLD = "told:"

    /** When the SMS inbox was last read, so a message missed while the app was stopped is found on the next open. */
    const val SMS_SEEN = "smsSeenAt"

    /** These describe this phone, not your money, so a backup leaves them out. */
    private val LOCAL = setOf(APP_LOCK, WELCOMED, SMS_SEEN, BACKUP_FOLDER, BACKUP_PASSWORD, BACKUP_AT, BACKUP_FAILED)
    fun local(key: String) = key in LOCAL || key.startsWith(TOLD)
}

@Serializable
data class BackupFile(
    val app: String = "outgo",
    val version: Int = 1,
    val txns: List<Txn> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val rules: List<MerchantRule> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val categories: List<CustomCategory> = emptyList(),
    val bills: List<Bill> = emptyList(),
    val loans: List<Loan> = emptyList(),
    val loanPayments: List<LoanPayment> = emptyList(),
    val cardPayments: List<CardPayment> = emptyList(),
    val settings: List<Setting> = emptyList(),
    val wordRules: List<WordRule> = emptyList(),
    /** Messages already dealt with, as fingerprints, so that reading the inbox on a new phone does not add them again. */
    val prints: List<Long> = emptyList(),
)

/** Locks a backup with a password, or opens one. AES-256-GCM with a key made slowly from the password, so guessing is slow too. */
expect fun seal(text: String, password: String): String
/** Null when the password is wrong or the file was changed. */
expect fun unseal(sealed: String, password: String): String?

object Backup {
    fun isSealed(text: String) = text.trimStart().startsWith("OUTGO-LOCKED-1")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun export(dao: OutgoDao): String = json.encodeToString(
        BackupFile(
            txns = dao.txns().first(), accounts = dao.accountList(), rules = dao.rules().first(), budgets = dao.budgets().first(),
            categories = dao.categories().first(), bills = dao.billList(), loans = dao.loanList(), loanPayments = dao.loanPaymentList(),
            cardPayments = dao.cardPaymentList(), settings = dao.settings().first().filter { !Keys.local(it.key) },
            wordRules = dao.wordRuleList(), prints = dao.prints(),
        ),
    )

    /** Reads an Outgo or a SplitTrip backup. Throws IllegalArgumentException, with words for the user, when it is neither. */
    fun parse(text: String): BackupFile {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw IllegalArgumentException("This file is not a backup.")
        return when (root["app"]?.jsonPrimitive?.contentOrNull) {
            "outgo" -> runCatching { json.decodeFromString<BackupFile>(text) }.getOrElse { throw IllegalArgumentException("This backup is damaged and can't be read.") }
            "splittrip" -> runCatching { splitTrip(root) }.getOrElse { throw IllegalArgumentException("This SplitTrip backup can't be read.") }
            else -> throw IllegalArgumentException("This is not an Outgo or SplitTrip backup.")
        }
    }

    /** Adds the backup to what is here. The same entry is replaced, never doubled, so restoring twice is safe. */
    suspend fun restore(dao: OutgoDao, b: BackupFile) {
        b.accounts.forEach { dao.save(it) }
        b.categories.forEach { dao.save(it) }
        b.rules.forEach { dao.save(it) }
        b.budgets.forEach { dao.save(it) }
        b.bills.forEach { dao.save(it) }
        b.loans.forEach { dao.save(it) }
        b.loanPayments.forEach { dao.save(it) }
        b.cardPayments.forEach { dao.save(it) }
        b.settings.filter { !Keys.local(it.key) }.forEach { dao.save(it) }
        b.wordRules.forEach { dao.save(it) }
        b.prints.forEach { dao.save(ReadSms(it)) }
        // The same alert may have been read here first, under another id. The backup's entry has what you did to it.
        val here = dao.txns().first().filter { it.sources.isNotEmpty() }.groupBy { Triple(it.at, it.amount, it.kind) }
        b.txns.forEach { t ->
            if (t.sources.isNotEmpty()) here[Triple(t.at, t.amount, t.kind)]?.filter { it.id != t.id && b.txns.none { x -> x.id == it.id } }?.forEach { dao.deleteTxn(it.id) }
            dao.save(t)
        }
    }

    // SplitTrip keeps rupees as decimals and its own category names. Trips stay in SplitTrip for now.
    private val CATEGORY = mapOf("drinks" to "fun", "stay" to "travel", "travel" to "transport", "tickets" to "travel", "flight" to "travel", "misc" to "other", "advance" to "other", "cc_paid" to "other")

    private fun splitTrip(root: JsonObject): BackupFile {
        fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
        fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
        fun JsonObject.paise(k: String) = ((this[k]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 100).roundToLong()
        fun list(k: String) = root[k]?.jsonArray?.map { it.jsonObject }.orEmpty()

        val custom = list("categories").mapNotNull { c -> c.str("id")?.let { CustomCategory(it, c.str("label") ?: it, "shapes", 0xFF9AA6C4) } }
        val known = app.outgo.core.BUILT_IN.map { it.id }.toSet() + custom.map { it.id }
        val txns = list("personalExpenses").filter { (it.str("currency") ?: "INR") == "INR" }.mapNotNull { e ->
            val id = e.str("id") ?: return@mapNotNull null
            val was = e.str("category") ?: "misc"
            val name = e.str("description")?.ifBlank { null } ?: "Expense"
            val cat = (CATEGORY[was] ?: was).takeIf { it in known } ?: "other"
            val method = e.str("paymentMethod").orEmpty().lowercase()
            Txn(
                id = id, amount = e.paise("amount"), merchant = name, at = e.long("date") ?: return@mapNotNull null,
                kind = if (was == "cc_paid") Kind.TRANSFER else Kind.SPEND,
                category = if (cat == "other") guessCategory(name) else cat,
                channel = when { "upi" in method -> Channel.UPI; "card" in method -> Channel.CARD; "cash" in method -> Channel.CASH; else -> Channel.OTHER },
                note = e.str("note").orEmpty(), edited = true,
            )
        }.filter { it.amount > 0 }
        val loans = list("lendings").mapNotNull { l ->
            Loan(
                id = l.str("id") ?: return@mapNotNull null, person = l.str("personName") ?: "Someone",
                direction = if (l.str("direction") == "i_owe") LoanDirection.BORROWED else LoanDirection.LENT,
                amount = l.paise("amount"), at = l.long("date") ?: return@mapNotNull null, dueAt = l.long("dueDate"),
                note = l.str("reason").orEmpty(), phone = l.str("personPhone"),
            ) to l
        }.filter { it.first.amount > 0 }
        val paid = loans.mapNotNull { (loan, l) ->
            val sum = if (l.str("status") == "settled") loan.amount else l.paise("partialAmount")
            if (sum <= 0) null else LoanPayment("${loan.id}-import", loan.id, sum, l.long("settledAt") ?: loan.at)
        }
        // SplitTrip sets a budget per month; the latest one carries on here.
        val budgets = list("personalBudgets").filter { it.str("category") == null }.maxByOrNull { it.str("monthKey").orEmpty() }
            ?.let { listOf(Budget("", it.paise("amount"))) }.orEmpty().filter { it.amount > 0 }
        return BackupFile(txns = txns, loans = loans.map { it.first }, loanPayments = paid, categories = custom, budgets = budgets)
    }

    /** For a spreadsheet. */
    fun csv(txns: List<Txn>, accounts: List<Account>, categoryLabel: (String) -> String): String = buildString {
        fun cell(s: String): String {
            // A cell starting with = + - @ would run as a formula when the file is opened.
            val safe = if (s.firstOrNull() in setOf('=', '+', '-', '@', '\t')) "'$s" else s
            return if (safe.any { it in ",\"\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
        }
        append("Date,Name,Amount,My share,Type,Category,Paid from,Paid by,Reference,Note\n")
        for (t in txns) {
            fun plain(p: Long) = "${p / 100}.${(p % 100).toString().padStart(2, '0')}"
            append(listOf(t.at.toDate().toString(), t.merchant, plain(t.amount), plain((t.amount - t.othersShare).coerceAtLeast(0)), t.kind.name.lowercase(), categoryLabel(t.category), accounts.firstOrNull { it.id == t.accountId }?.name.orEmpty(), t.channel.name, t.ref.orEmpty(), t.note).joinToString(",") { cell(it) })
            append('\n')
        }
    }
}
