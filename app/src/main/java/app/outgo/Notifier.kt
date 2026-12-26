package app.outgo

import app.outgo.ui.world
import app.outgo.data.MerchantRule
import app.outgo.data.Hint
import app.outgo.core.paid
import app.outgo.core.merchantKey
import app.outgo.core.Category
import app.outgo.core.BudgetNews
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.outgo.capture.Matcher
import app.outgo.capture.Outcome
import app.outgo.core.BUILT_IN
import app.outgo.core.Due
import app.outgo.core.dueWords
import app.outgo.core.nowMs
import app.outgo.core.rupees
import app.outgo.core.short
import app.outgo.core.toDate
import app.outgo.data.Bill
import app.outgo.data.Kind
import app.outgo.data.Status
import app.outgo.data.Txn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

object Notifier {
    private const val ASK = "ask"
    private const val ADDED = "added"
    private const val DUE = "due"
    private const val MONEY = "money"
    private const val TROUBLE = "trouble"

    private val Context.nm get() = getSystemService(NotificationManager::class.java)

    fun channels(c: Context) = c.nm.createNotificationChannels(
        listOf(
            NotificationChannel(ASK, "Is this yours?", NotificationManager.IMPORTANCE_HIGH).apply { description = "A payment was found and waits for your yes" },
            NotificationChannel(ADDED, "Added for you", NotificationManager.IMPORTANCE_LOW).apply { description = "A payment was added without asking" },
            NotificationChannel(DUE, "Dues", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Bills, card payments and lent money" },
            NotificationChannel(MONEY, "Budgets and recaps", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When a budget runs low, and what you spent if you asked for it" },
            NotificationChannel(TROUBLE, "Outgo needs attention", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When payments are no longer being caught" },
        ),
    )

    suspend fun show(c: Context, o: Outcome) {
        when (o) {
            Outcome.Ignored -> {}
            is Outcome.Autopay -> autopay(c, o.bill)
            is Outcome.Asked -> { o.paid?.let { c.nm.cancel(it.id.hashCode()) }; c.nm.notify(o.txn.id.hashCode(), payment(c, o.txn, asking = true, paid = o.paid, quick = quickCategory(c, o.txn))) }
            is Outcome.Added -> { o.paid?.let { c.nm.cancel(it.id.hashCode()) }; c.nm.notify(o.txn.id.hashCode(), payment(c, o.txn, asking = false, paid = o.paid)) }
            // A second alert may know the name the first one lacked. Correct what is on screen, without a sound.
            is Outcome.Joined -> if (c.nm.activeNotifications.any { it.id == o.txn.id.hashCode() })
                c.nm.notify(o.txn.id.hashCode(), payment(c, o.txn, asking = o.txn.status == Status.PENDING))
        }
    }

    /** For a shop it can't place: the category you use most, one tap away. */
    private suspend fun quickCategory(c: Context, t: Txn): Category? {
        if (t.category != "other" || t.kind != Kind.SPEND || t.merchant == Matcher.UNNAMED) return null
        val w = c.app.db.dao().world()
        return w.confirmed.groupingBy { it.category }.eachCount().filterKeys { it != "other" }.maxByOrNull { it.value }?.let { w.category(it.key) }
    }

    private fun payment(c: Context, t: Txn, asking: Boolean, paid: Bill? = null, quick: Category? = null): Notification {
        val amount = if (t.amount == 0L) t.abroad.orEmpty() else rupees(t.amount)
        val named = t.merchant != Matcher.UNNAMED
        val what = when (t.kind) {
            Kind.INCOME -> "$amount received" + if (named) " from ${t.merchant}" else ""
            Kind.REFUND -> "$amount refunded" + if (named) " by ${t.merchant}" else ""
            else -> if (named) "$amount to ${t.merchant}" else "$amount paid"
        }
        val category = BUILT_IN.firstOrNull { it.id == t.category }?.label
        val unsure = t.maybeSameAs != null || t.hint == Hint.OWN || t.hint == Hint.REPAID || t.amount == 0L
        val text = when {
            t.hint == Hint.REPAID -> "Paying you back? Tap to answer."
            t.hint == Hint.OWN -> "It also arrived in another account of yours. Tap to check."
            t.hint == Hint.DOUBLE -> "The same shop took the same amount minutes ago. Charged twice?"
            t.amount == 0L -> "Tap to say how many rupees it came to."
            paid != null -> "Your bill ${paid.name} is marked as paid." + if (asking) " Add it to your expenses?" else ""
            !asking -> "Added" + (category?.let { " to $it" } ?: "") + ". Tap to change."
            unsure -> "This may be a payment you already have. Tap to check."
            !named -> "Tap to say who it was."
            else -> "Add it" + (category?.let { " to $it" } ?: "") + "?"
        }
        return NotificationCompat.Builder(c, if (asking) ASK else ADDED)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFFFF7F6B.toInt())
            .setContentTitle(what)
            .setContentText(text)
            .setWhen(t.at).setShowWhen(true)
            .setContentIntent(open(c, t.id.hashCode(), if (unsure) MainActivity.INBOX else MainActivity.PAYMENT, t.id))
            .setAutoCancel(true).setOnlyAlertOnce(true)
            .setPriority(if (asking) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            // On a locked screen: that there is one, not how much or to whom.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(c, ASK).setSmallIcon(R.drawable.ic_stat).setContentTitle("Payment found").build())
            .apply {
                if (asking && !unsure && quick != null) addAction(0, quick.label, act(c, t.id, ActionReceiver.ADD, quick.id))
                if (asking && !unsure) addAction(0, "Add", act(c, t.id, ActionReceiver.ADD))
                if (!unsure) addAction(0, if (asking) "Not an expense" else "Undo", act(c, t.id, ActionReceiver.LEAVE))
            }
            .build()
    }

    private fun autopay(c: Context, b: Bill) = c.nm.notify(
        b.id.hashCode(),
        NotificationCompat.Builder(c, DUE).setSmallIcon(R.drawable.ic_stat).setColor(0xFFFF7F6B.toInt())
            .setContentTitle("${b.name} will take ${rupees(b.amount)}").setContentText("On ${b.dueAt.toDate().short()}, by itself. It is among your bills now.")
            .setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open(c, b.id.hashCode(), MainActivity.DUES, null)).build(),
    )

    private fun plain(c: Context, id: Int, channel: String, title: String, text: String?, action: String, more: NotificationCompat.Builder.() -> Unit = {}) = c.nm.notify(
        id,
        NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_stat).setColor(0xFFFF7F6B.toInt()).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open(c, id, action, null)).apply(more).build(),
    )

    fun waiting(c: Context, n: Int) = plain(c, 2, ASK, if (n == 1) "1 payment is waiting for you" else "$n payments are waiting for you", "Add them or leave them out.", MainActivity.INBOX)
    fun recap(c: Context, title: String, text: String?) = plain(c, 3, MONEY, title, text, MainActivity.HOME)
    /** Percent only: a locked phone on a table should not say how much money you have. */
    fun budget(c: Context, n: BudgetNews, name: String) = plain(c, ("budget" + n.category).hashCode(), MONEY, if (n.percent == 100) "$name is used up" else if (n.over) "$name is over its limit" else "$name is ${n.percent}% used", null, MainActivity.HOME) { setOnlyAlertOnce(false) }
    fun trouble(c: Context, what: String) = plain(c, 1, TROUBLE, "Outgo stopped catching payments", "$what: turned off, or no longer arriving. Tap to put it right.", MainActivity.SETTINGS)
    fun cancelTrouble(c: Context) = c.nm.cancel(1)

    fun due(c: Context, d: Due, today: LocalDate, byItself: Boolean = false) {
        val title = when (d.type) {
            Due.Type.BILL, Due.Type.CARD -> "${d.title} is ${dueWords(d.on, today)}"
            Due.Type.LENT -> "${d.title} was to pay you back"
            Due.Type.BORROWED -> "Pay ${d.title} back"
        }
        c.nm.notify(
            d.id.hashCode(),
            NotificationCompat.Builder(c, DUE).setSmallIcon(R.drawable.ic_stat).setColor(0xFFFF7F6B.toInt())
                .setContentTitle(title).setContentText(rupees(d.amount) + if (byItself) ", taken by itself. Keep enough in the account." else "").setAutoCancel(true)
                .apply { if (d.type == Due.Type.BILL && !byItself) addAction(0, "It is paid", act(c, d.id, ActionReceiver.PAID, due = d.on.toEpochDays())) }
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open(c, d.id.hashCode(), MainActivity.DUES, null)).build(),
        )
    }

    fun cancel(c: Context, txnId: String) = c.nm.cancel(txnId.hashCode())

    private fun open(c: Context, code: Int, action: String, id: String?) = PendingIntent.getActivity(
        c, code, Intent(c, MainActivity::class.java).setAction(action).putExtra(MainActivity.ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun act(c: Context, id: String, action: String, category: String? = null, due: Long = 0) = PendingIntent.getBroadcast(
        c, (id + category).hashCode(), Intent(c, ActionReceiver::class.java).setAction(action).putExtra(MainActivity.ID, id).putExtra(ActionReceiver.CATEGORY, category).putExtra(ActionReceiver.DUE, due),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Add or leave out a payment from the notification, without opening the app. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(MainActivity.ID) ?: return
        val category = intent.getStringExtra(CATEGORY)
        val status = if (intent.action == ADD) Status.CONFIRMED else Status.DISMISSED
        val done = goAsync()
        context.app.scope.launch {
            try {
                val dao = context.app.db.dao()
                // The due date must still be the one shown, or an old button would skip a month.
                if (intent.action == PAID) dao.billList().firstOrNull { it.id == id && it.dueAt.toDate().toEpochDays() == intent.getLongExtra(DUE, 0) }?.let { b -> b.paid(nowMs())?.let { dao.save(it) } ?: dao.deleteBill(b.id) }
                else dao.txn(id)?.let { t ->
                    dao.save(t.copy(status = status, category = category ?: t.category, maybeSameAs = null, hint = null, updatedAt = nowMs()))
                    if (category != null) merchantKey(t.merchant).let { k -> dao.save((dao.rule(k) ?: MerchantRule(k, category)).copy(category = category)) }
                }
                Notifier.cancel(context, id)
                context.app.changed()
            } finally { done.finish() }
        }
    }

    companion object {
        const val ADD = "app.outgo.ADD_PAYMENT"
        const val LEAVE = "app.outgo.LEAVE_PAYMENT"
        const val PAID = "app.outgo.BILL_PAID"
        const val CATEGORY = "category"
        const val DUE = "due"
    }
}
