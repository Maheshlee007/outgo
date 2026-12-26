package app.outgo.ui

import kotlinx.coroutines.flow.first
import app.outgo.data.OutgoDao
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.room3.withWriteTransaction
import app.outgo.capture.Matcher
import app.outgo.core.BUILT_IN
import app.outgo.core.Category
import app.outgo.core.Due
import app.outgo.core.Habit
import app.outgo.core.Period
import app.outgo.core.balanceOf
import app.outgo.core.carriedBudget
import app.outgo.core.comingUp
import app.outgo.core.findHabits
import app.outgo.core.guessCategory
import app.outgo.core.merchantKey
import app.outgo.core.nextDue
import app.outgo.core.nowMs
import app.outgo.core.periodOf
import app.outgo.core.plusDays
import app.outgo.core.rupees
import app.outgo.core.spent
import app.outgo.core.within
import app.outgo.core.toDate
import app.outgo.core.noonMs
import app.outgo.core.startMs
import app.outgo.data.Account
import app.outgo.data.Backup
import app.outgo.data.Bill
import app.outgo.data.Budget
import app.outgo.data.CardPayment
import app.outgo.data.Channel
import app.outgo.data.CustomCategory
import app.outgo.data.Hint
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.LoanPayment
import app.outgo.data.MerchantRule
import app.outgo.data.OutgoDb
import app.outgo.data.Repeat
import app.outgo.data.SeenAlert
import app.outgo.data.Setting
import app.outgo.data.Status
import app.outgo.data.Txn
import app.outgo.data.WordRule
import app.outgo.data.unseal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.uuid.Uuid

/** Everything in the database, as one snapshot. */
data class World(
    val txns: List<Txn>, val accounts: List<Account>, val rules: Map<String, MerchantRule>, val budgets: Map<String, Long>,
    val custom: List<CustomCategory>, val bills: List<Bill>, val loans: List<Loan>, val loanPayments: List<LoanPayment>,
    val cardPayments: List<CardPayment>, val settings: Map<String, String>, val wordRules: List<WordRule> = emptyList(),
) {
    val confirmed = txns.filter { it.status == Status.CONFIRMED }
    val pending = txns.filter { it.status == Status.PENDING }
    val categories: List<Category> = BUILT_IN + custom.map { Category(it.id, it.label, it.icon, it.color) }
    private val byId = categories.associateBy { it.id }
    fun category(id: String): Category = byId[id] ?: byId.getValue("other")
    fun account(id: String?): Account? = accounts.firstOrNull { it.id == id }
    fun on(key: String) = settings[key] == "1"
    /** The day your month starts on. */
    val startDay = settings[Keys.MONTH_START]?.toIntOrNull()?.coerceIn(1, 31) ?: 1
    fun month(d: LocalDate): Period = periodOf(d, startDay)
    fun balance(a: Account): Long? = balanceOf(a, txns)

    /** Added already, but something about it looks odd. */
    val checks = confirmed.filter { it.hint == Hint.OWN || it.hint == Hint.DOUBLE }

    /** The budget of a category, or of everything with "", in one month. Carrying over starts once a whole month has been tracked. */
    fun budget(category: String, month: Period): Long? {
        val base = budgets[category] ?: return null
        if (!on(Keys.CARRY_OVER)) return base
        val before = month.previous()
        val whole = confirmed.isNotEmpty() && confirmed.last().at.toDate() <= before.start.plusDays(3)
        return carriedBudget(base, if (whole) confirmed.within(before).let { l -> if (category.isEmpty()) l else l.filter { it.category == category } }.spent() else null)
    }

    fun habits(today: LocalDate): List<Habit> = findHabits(confirmed, bills, settings[Keys.NOT_REPEATING].orEmpty().split(',').toSet(), today)
    fun dues(today: LocalDate, days: Int): List<Due> = comingUp(bills, accounts, txns, cardPayments, loans, loanPayments, today, days)
}

/** The same snapshot, once, for the widget and for work done while no screen is open. */
suspend fun OutgoDao.world() = World(
    txns().first(), accountList(), rules().first().associateBy { it.key }, budgets().first().associate { it.category to it.amount }, categories().first(), billList(),
    loanList(), loanPaymentList(), cardPaymentList(), settings().first().associate { it.key to it.value }, wordRuleList(),
)

sealed interface Route {
    data object Home : Route
    data object Activity : Route
    data object Insights : Route
    data object Dues : Route
    data object Inbox : Route
    data object Settings : Route
    /** Left out or deleted, and still there to put back. */
    data object Removed : Route
    /** What Outgo made of each alert. */
    data object Log : Route
    data object Rules : Route
    data class Card(val accountId: String) : Route
    data class Person(val name: String) : Route
}

sealed interface Sheet {
    /** [txn] null means a new expense. */
    data class Edit(val txn: Txn?) : Sheet
    data class EditBill(val bill: Bill?) : Sheet
    data class EditLoan(val loan: Loan?, val person: String = "") : Sheet
    data class Split(val txn: Txn) : Sheet
    data object Several : Sheet
    data class EditRule(val rule: WordRule?) : Sheet
    data object Me : Sheet
    data object MonthStart : Sheet
    data object KeepRunning : Sheet
    data object DailyBackup : Sheet
    /** A backup that needs its password first. */
    data class Unlock(val sealed: String) : Sheet
    data class PayLoan(val loan: Loan, val left: Long) : Sheet
    data class EditAccount(val account: Account?) : Sheet
    data object EditBudget : Sheet
    data object WatchApps : Sheet
}

class Notice(val text: String, val action: String? = null, val onAction: () -> Unit = {})

class OutgoState(private val db: OutgoDb, private val scope: CoroutineScope, val platform: Platform) {
    private val dao = db.dao()

    /** Null until the first read, so nothing is drawn as "zero spent" for a moment. */
    val world: StateFlow<World?> = combine(
        combine(dao.txns(), dao.accounts(), dao.rules(), dao.budgets()) { t, a, r, b -> Four(t, a, r, b) },
        combine(dao.categories(), dao.bills(), dao.loans(), dao.loanPayments()) { c, b, l, p -> Four(c, b, l, p) },
        dao.cardPayments(), dao.settings(), dao.wordRules(),
    ) { x, y, cards, settings, words ->
        World(
            x.a, x.b, x.c.associateBy { it.key }, x.d.associate { it.category to it.amount }, y.a, y.b, y.c, y.d, cards,
            settings.associate { it.key to it.value }, words,
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private class Four<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    val seenAlerts = dao.seenAlerts()

    // ---- where you are ----
    val stack = mutableStateListOf<Route>(Route.Home)
    var sheet by mutableStateOf<Sheet?>(null)
    /** 0 accounts, 1 bills, 2 people. */
    var duesTab by mutableStateOf(0)
    var notice by mutableStateOf<Notice?>(null)
    var access by mutableStateOf(platform.access())
    val here: Route get() = stack.last()

    fun open(r: Route) { if (here != r) stack.add(r) }
    fun tab(r: Route) { stack.clear(); stack.add(Route.Home); if (r != Route.Home) stack.add(r) }
    val canGoBack: Boolean get() = sheet != null || stack.size > 1
    fun back() { if (sheet != null) sheet = null else if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun refreshAccess() { access = platform.access() }

    /** A tap on "₹250 paid to Swiggy" in the notification shade lands on that payment. */
    fun openPayment(id: String) = scope.launch { dao.txn(id)?.let { sheet = Sheet.Edit(it) } }

    private fun write(done: Notice? = null, block: suspend () -> Unit) = scope.launch {
        try {
            block()
            if (done != null) notice = done
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            notice = Notice("That wasn't saved. Check that the phone has free space and try again.")
        }
    }

    // ---- payments ----
    /** Saves an edited or new payment, and learns the shop's category from it. */
    fun saveTxn(t: Txn, alwaysAdd: Boolean? = null) {
        val was = world.value?.txns?.firstOrNull { it.id == t.id }
        val saved = t.copy(status = Status.CONFIRMED, edited = true, maybeSameAs = null, hint = null, updatedAt = nowMs())
        val key = merchantKey(saved.merchant)
        // The shop's earlier payments are in the old category still. Offered, never done unasked.
        val earlier = if (key.length < 3 || saved.merchant == Matcher.UNNAMED || was == null || was.category == saved.category) emptyList()
        else world.value?.confirmed.orEmpty().filter { it.id != saved.id && it.category != saved.category && merchantKey(it.merchant) == key }
        val done = if (was?.status == Status.CONFIRMED) "Saved" else "Added"
        val notice = if (earlier.isEmpty()) Notice(done) else Notice("$done. Change ${if (earlier.size == 1) "the earlier one" else "${earlier.size} earlier ones"} too?", "Change") { categorise(earlier, saved.category) }
        write(notice) {
            db.withWriteTransaction {
                dao.save(saved)
                learn(was, saved, alwaysAdd)
                saved.abroad?.split(' ')?.let { (money, sum) -> sum.toDoubleOrNull()?.takeIf { it > 0 }?.let { dao.save(Setting(Keys.RATE + money, (saved.amount / 100.0 / it).toString())) } }
            }
        }
        sheet = null
    }

    private suspend fun learn(was: Txn?, t: Txn, alwaysAdd: Boolean?) {
        // Keyed by the name the alert used, so "Ravi Stores" renamed to "Milk" is "Milk" next time too.
        val seenAs = was?.merchant?.takeIf { it != Matcher.UNNAMED && was.sources.isNotEmpty() } ?: t.merchant
        val key = merchantKey(seenAs)
        if (key.length < 2 || t.merchant == Matcher.UNNAMED) return
        val old = dao.rule(key)
        val renamed = if (was != null && was.sources.isNotEmpty() && t.merchant != seenAs) t.merchant else old?.name
        val rule = MerchantRule(key, t.category, renamed, alwaysAdd ?: old?.alwaysAdd ?: false, old?.ignore ?: false)
        if (rule != old) dao.save(rule)
    }

    fun accept(t: Txn) = write(Notice("Added ${t.merchant}", "Undo") { restore(t) }) {
        dao.save(t.copy(status = Status.CONFIRMED, maybeSameAs = null, hint = null, updatedAt = nowMs()))
    }

    fun dismiss(t: Txn) {
        sheet = null
        write(Notice("Left out", "Undo") { restore(t) }) { dao.save(t.copy(status = Status.DISMISSED, updatedAt = nowMs())) }
    }

    /** "Same payment": the later alert's details go to the first entry and the second entry goes away. */
    fun merge(t: Txn) = write(Notice("Kept as one payment")) {
        val first = t.maybeSameAs?.let { dao.txn(it) } ?: return@write
        db.withWriteTransaction {
            dao.save(first.copy(
                ref = first.ref ?: t.ref, bank = first.bank ?: t.bank, last4 = first.last4 ?: t.last4, accountId = first.accountId ?: t.accountId,
                sources = (first.sources.split(',') + t.sources.split(',')).filter { it.isNotEmpty() }.distinct().joinToString(","),
            ))
            dao.deleteTxn(t.id)
        }
    }

    fun notSame(t: Txn) = write { dao.save(t.copy(maybeSameAs = null)) }

    fun delete(t: Txn) {
        sheet = null
        // One found in an alert is hidden, not erased, or its late email would bring it back.
        val owed = owedFor(listOf(t))
        write(Notice("Deleted ${t.merchant}", "Undo") { restore(t); write { owed.forEach { dao.save(it) } } }) {
            dao.deleteSplit(t.id)
            if (t.sources.isEmpty()) dao.deleteTxn(t.id) else dao.save(t.copy(status = Status.DISMISSED, updatedAt = nowMs()))
        }
    }

    private fun restore(t: Txn) { write { dao.save(t) } }
    private fun restore(l: List<Txn>) { write { db.withWriteTransaction { l.forEach { dao.save(it) } } } }

    // ---- answers to "is this…?" ----
    /** Your own money, moved. Kept, and no longer spending. */
    fun ownMoney(t: Txn) = write(Notice("Not counted as spending", "Undo") { restore(t) }) { dao.save(t.copy(kind = Kind.TRANSFER, hint = null, status = Status.CONFIRMED, updatedAt = nowMs())) }
    fun looksRight(t: Txn) = write { dao.save(t.copy(hint = null)) }

    fun repaid(t: Txn) = write(Notice("Marked as paid back")) {
        db.withWriteTransaction {
            dao.save(LoanPayment(newId(), t.loanId ?: return@withWriteTransaction, t.amount, t.at))
            dao.save(t.copy(hint = null, status = if (world.value?.on(Keys.TRACK_INCOME) == true) Status.CONFIRMED else Status.DISMISSED))
        }
    }
    fun notRepaid(t: Txn) = write { dao.save(t.copy(hint = null, loanId = null, status = if (world.value?.on(Keys.TRACK_INCOME) == true) Status.PENDING else Status.DISMISSED)) }

    /** Never record or ask about this shop again. */
    fun never(t: Txn) {
        sheet = null
        val key = merchantKey(t.merchant)
        write(Notice("Outgo won't record ${t.merchant} again. Undo it in Shops and rules.")) {
            db.withWriteTransaction {
                dao.save((dao.rule(key) ?: MerchantRule(key, t.category)).copy(ignore = true, alwaysAdd = false))
                if (t.status == Status.PENDING) dao.save(t.copy(status = Status.DISMISSED, updatedAt = nowMs()))
            }
        }
    }

    // ---- several at once ----
    private fun many(l: List<Txn>, said: String, change: (Txn) -> Txn) = write(Notice(said, "Undo") { restore(l) }) { db.withWriteTransaction { l.forEach { dao.save(change(it)) } } }
    private fun count(l: List<Txn>) = if (l.size == 1) "1 payment" else "${l.size} payments"
    fun categorise(l: List<Txn>, category: String) = many(l, "Changed ${count(l)}") { it.copy(category = category, updatedAt = nowMs()) }
    fun countAs(l: List<Txn>, kind: Kind) = many(l, "Changed ${count(l)}") { it.copy(kind = kind, hint = null, updatedAt = nowMs()) }
    fun deleteAll(l: List<Txn>) {
        val owed = owedFor(l)
        write(Notice("Deleted ${count(l)}", "Undo") { restore(l); write { owed.forEach { dao.save(it) } } }) {
            db.withWriteTransaction { l.forEach { dao.deleteSplit(it.id); dao.save(it.copy(status = Status.DISMISSED, updatedAt = nowMs())) } }
        }
    }
    fun putBack(t: Txn) = write(Notice("Put back")) { dao.save(t.copy(status = Status.CONFIRMED, hint = null, maybeSameAs = null, updatedAt = nowMs())) }

    fun addSeveral(l: List<Pair<String, Long>>) {
        sheet = null
        write(Notice("Added ${l.size}")) {
            val now = nowMs()
            db.withWriteTransaction {
                l.forEachIndexed { i, (name, paise) ->
                    val category = dao.rule(merchantKey(name))?.category ?: guessCategory(name)
                    dao.save(Txn(newId(), paise, name.ifEmpty { "Expense" }, now - i, category = category, channel = Channel.CASH, edited = true))
                }
            }
        }
    }

    /** Others owe you their part. It leaves your spending and becomes money to get back. */
    fun split(t: Txn, shares: List<Pair<String, Long>>) {
        sheet = null
        write(Notice("Split. Your share is ${rupees(t.amount - shares.sumOf { it.second })}")) {
            db.withWriteTransaction {
                dao.save(t.copy(othersShare = shares.sumOf { it.second }, status = Status.CONFIRMED, edited = true, hint = null, maybeSameAs = null, updatedAt = nowMs()))
                dao.deleteSplit(t.id)
                shares.forEach { (who, sum) -> dao.save(Loan("${t.id}/$who", who, LoanDirection.LENT, sum, t.at, note = t.merchant.takeUnless { it == Matcher.UNNAMED }.orEmpty())) }
            }
        }
    }

    /** Nobody owes you for this after all. */
    fun unsplit(t: Txn) {
        sheet = null
        write(Notice("All of it is yours again")) { db.withWriteTransaction { dao.deleteSplit(t.id); dao.save(t.copy(othersShare = 0, updatedAt = nowMs())) } }
    }
    private fun owedFor(l: List<Txn>) = world.value?.loans.orEmpty().filter { o -> l.any { o.id.startsWith(it.id + "/") } }

    // ---- rules and repeats ----
    fun saveRule(r: WordRule) { sheet = null; write(Notice("Saved")) { dao.save(r) } }
    fun deleteRule(r: WordRule) { sheet = null; write(Notice("Removed", "Undo") { write { dao.save(r) } }) { dao.deleteWordRule(r.id) } }
    fun forgetRule(r: MerchantRule) = write(Notice("Removed", "Undo") { write { dao.save(r) } }) { dao.save(r.copy(alwaysAdd = false, ignore = false)) }
    fun remember(h: Habit) = write(Notice("${h.merchant} is among your bills")) {
        dao.save(Bill(newId(), h.merchant, h.amount, h.next.noonMs(), h.repeat, h.next.day, h.category, h.accountId, payee = h.key))
    }
    fun notRepeating(h: Habit) = set(Keys.NOT_REPEATING, (world.value?.settings?.get(Keys.NOT_REPEATING).orEmpty().split(',') + h.key).filter { it.isNotEmpty() }.distinct().joinToString(","))
    fun forgetAlert(a: SeenAlert) = write { dao.forgetAlert(a.id) }

    // ---- accounts, bills, people ----
    fun saveAccount(a: Account) { sheet = null; write(Notice("Saved")) { dao.save(a) } }
    fun deleteAccount(a: Account) {
        sheet = null
        if (here is Route.Card) back()
        write(Notice("Removed ${a.name}. Its payments are kept.")) {
            db.withWriteTransaction { dao.forgetAccount(a.id); dao.deleteCardPayments(a.id); dao.deleteAccount(a.id) }
        }
    }

    fun cardPaid(a: Account, statement: LocalDate) = write(Notice("Marked as paid")) {
        dao.save(CardPayment(a.id, statement.startMs(), nowMs()))
    }

    fun saveBill(b: Bill) { sheet = null; write(Notice("Saved")) { dao.save(b) } }
    fun deleteBill(b: Bill) { sheet = null; write(Notice("Deleted ${b.name}", "Undo") { write { dao.save(b) } }) { dao.deleteBill(b.id) } }

    /** Paying a bill moves it to its next date. [record] also adds the expense, unless the bank's alert already did. */
    fun billPaid(b: Bill, record: Boolean) = write(Notice(if (record) "Paid, and added to expenses" else "Marked as paid")) {
        val now = nowMs()
        val next = nextDue(b.dueAt.toDate(), b.repeat, b.anchorDay)
        db.withWriteTransaction {
            if (next == null) dao.deleteBill(b.id) else dao.save(b.copy(dueAt = next.noonMs(), lastPaidAt = now))
            if (record) dao.save(Txn(newId(), b.amount, b.name, now, category = b.category, accountId = b.accountId, edited = true))
        }
    }

    fun saveLoan(l: Loan) { sheet = null; write(Notice("Saved")) { dao.save(l) } }
    fun deleteLoan(l: Loan) { sheet = null; write(Notice("Deleted")) { db.withWriteTransaction { dao.deleteLoanPayments(l.id); dao.deleteLoan(l.id) } } }
    fun payLoan(l: Loan, amount: Long, at: Long) { sheet = null; write(Notice("Saved")) { dao.save(LoanPayment(newId(), l.id, amount, at)) } }

    fun setBudget(category: String, amount: Long?) = write { if (amount == null) dao.deleteBudget(category) else dao.save(Budget(category, amount)) }
    fun addCategory(label: String, icon: String, color: Long, then: (String) -> Unit) = write {
        val c = CustomCategory(newId(), label.trim(), icon, color)
        dao.save(c)
        then(c.id)
    }

    fun set(key: String, value: String) = write { dao.save(Setting(key, value)) }
    fun toggle(key: String) = set(key, if (world.value?.on(key) == true) "0" else "1")

    // ---- files ----
    fun exportBackup() = write { platform.saveFile("outgo-backup-${nowMs().toDate()}.json", "application/json", Backup.export(dao)) }
    fun exportCsv() = write {
        val w = world.value ?: return@write
        platform.saveFile("outgo-expenses-${nowMs().toDate()}.csv", "text/csv", Backup.csv(w.confirmed, w.accounts) { w.category(it).label })
    }

    fun importBackup() = platform.openFile { text ->
        if (Backup.isSealed(text)) sheet = Sheet.Unlock(text) else bringBack(text)
    }

    private fun bringBack(text: String) = scope.launch {
        notice = try {
            val b = Backup.parse(text)
            db.withWriteTransaction { Backup.restore(dao, b) }
            Notice("Restored ${b.txns.size} payments and ${b.loans.size} loans")
        } catch (e: IllegalArgumentException) {
            Notice(e.message ?: "This file can't be read.")
        }
    }

    /** Calls back with false when the password is wrong. */
    fun unlockBackup(sealed: String, password: String, done: (Boolean) -> Unit) = scope.launch {
        val text = withContext(Dispatchers.Default) { unseal(sealed, password) }
        if (text != null) { sheet = null; bringBack(text) }
        done(text != null)
    }

    fun readOldSms() = platform.readOldSms(30) { n ->
        notice = Notice(if (n == 0) "No new payments in the last 30 days" else if (n == 1) "Found 1 payment" else "Found $n payments")
    }

    companion object {
        fun newId() = Uuid.random().toString()
        fun blank() = Txn(newId(), 0, "", nowMs(), kind = Kind.SPEND)
        fun blankBill(today: LocalDate) = Bill(newId(), "", 0, today.noonMs(), Repeat.MONTHLY, today.day)
    }
}
