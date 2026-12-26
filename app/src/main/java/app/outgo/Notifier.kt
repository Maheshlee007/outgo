package app.outgo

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

    private val Context.nm get() = getSystemService(NotificationManager::class.java)

    fun channels(c: Context) = c.nm.createNotificationChannels(
        listOf(
            NotificationChannel(ASK, "Is this yours?", NotificationManager.IMPORTANCE_HIGH).apply { description = "A payment was found and waits for your yes" },
            NotificationChannel(ADDED, "Added for you", NotificationManager.IMPORTANCE_LOW).apply { description = "A payment was added without asking" },
            NotificationChannel(DUE, "Dues", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Bills, card payments and lent money" },
        ),
    )

    fun show(c: Context, o: Outcome) {
        when (o) {
            Outcome.Ignored -> {}
            is Outcome.Autopay -> autopay(c, o.bill)
            is Outcome.Asked -> c.nm.notify(o.txn.id.hashCode(), payment(c, o.txn, asking = true))
            is Outcome.Added -> c.nm.notify(o.txn.id.hashCode(), payment(c, o.txn, asking = false))
            // A second alert may know the name the first one lacked. Correct what is on screen, without a sound.
            is Outcome.Joined -> if (c.nm.activeNotifications.any { it.id == o.txn.id.hashCode() })
                c.nm.notify(o.txn.id.hashCode(), payment(c, o.txn, asking = o.txn.status == Status.PENDING))
        }
    }

    private fun payment(c: Context, t: Txn, asking: Boolean): Notification {
        val amount = rupees(t.amount)
        val named = t.merchant != Matcher.UNNAMED
        val what = when (t.kind) {
            Kind.INCOME -> "$amount received" + if (named) " from ${t.merchant}" else ""
            Kind.REFUND -> "$amount refunded" + if (named) " by ${t.merchant}" else ""
            else -> if (named) "$amount to ${t.merchant}" else "$amount paid"
        }
        val category = BUILT_IN.firstOrNull { it.id == t.category }?.label
        val unsure = t.maybeSameAs != null
        val text = when {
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

    fun due(c: Context, d: Due, today: LocalDate) {
        val title = when (d.type) {
            Due.Type.BILL, Due.Type.CARD -> "${d.title} is ${dueWords(d.on, today)}"
            Due.Type.LENT -> "${d.title} was to pay you back"
            Due.Type.BORROWED -> "Pay ${d.title} back"
        }
        c.nm.notify(
            d.id.hashCode(),
            NotificationCompat.Builder(c, DUE).setSmallIcon(R.drawable.ic_stat).setColor(0xFFFF7F6B.toInt())
                .setContentTitle(title).setContentText(rupees(d.amount)).setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open(c, d.id.hashCode(), MainActivity.DUES, null)).build(),
        )
    }

    fun cancel(c: Context, txnId: String) = c.nm.cancel(txnId.hashCode())

    private fun open(c: Context, code: Int, action: String, id: String?) = PendingIntent.getActivity(
        c, code, Intent(c, MainActivity::class.java).setAction(action).putExtra(MainActivity.ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun act(c: Context, id: String, action: String) = PendingIntent.getBroadcast(
        c, id.hashCode(), Intent(c, ActionReceiver::class.java).setAction(action).putExtra(MainActivity.ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Add or leave out a payment from the notification, without opening the app. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(MainActivity.ID) ?: return
        val status = if (intent.action == ADD) Status.CONFIRMED else Status.DISMISSED
        val done = goAsync()
        context.app.scope.launch {
            try {
                val dao = context.app.db.dao()
                dao.txn(id)?.let { dao.save(it.copy(status = status, maybeSameAs = null, updatedAt = nowMs())) }
                Notifier.cancel(context, id)
            } finally { done.finish() }
        }
    }

    companion object {
        const val ADD = "app.outgo.ADD_PAYMENT"
        const val LEAVE = "app.outgo.LEAVE_PAYMENT"
    }
}
