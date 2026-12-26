package app.outgo

import app.outgo.capture.believable
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.outgo.capture.Alert
import app.outgo.capture.AlertReader
import app.outgo.capture.BankEmail
import app.outgo.capture.Outcome
import app.outgo.data.Keys
import app.outgo.data.Setting
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "Outgo"

fun Context.may(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** A new SMS, also while the app is closed. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        val from = parts[0].displayOriginatingAddress ?: return
        // Long messages come in pieces, and the reference number is often in the last one.
        val alert = Alert("sms", from, parts.joinToString("") { it.displayMessageBody.orEmpty() }, believable(parts[0].timestampMillis, System.currentTimeMillis()), parts[0].timestampMillis)
        if (!AlertReader.isBusinessSender(from)) return
        val done = goAsync() // Android may stop the process as soon as this returns; this holds it until the payment is saved
        context.app.scope.launch {
            try { context.app.take(alert) } catch (e: Exception) { Log.w(TAG, "SMS not recorded: ${e.javaClass.simpleName}") } finally { done.finish() }
        }
    }
}

/** Alerts from payment apps, bank apps and bank emails. Everything else is dropped before its text is read. */
class AlertListener : NotificationListenerService() {
    override fun onListenerConnected() { connected = true }

    override fun onListenerDisconnected() {
        // Android lets go of listeners after updates and when memory is short, and does not always come back by itself.
        connected = false
        runCatching { requestRebind(ComponentName(this, AlertListener::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == packageName || sbn.isOngoing || sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val sms = pkg == Telephony.Sms.getDefaultSmsPackage(this)
        val mail = BankEmail.isMailApp(pkg)
        if (!sms && !mail && pkg !in APPS && !PAYMENT_APP.containsMatchIn(pkg) && pkg !in app.watched.value) return
        // With SMS access the message itself is read; without it, the messages app's notification is the next best thing.
        if (sms && may(android.Manifest.permission.RECEIVE_SMS)) return

        val x = sbn.notification.extras ?: return
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        // A messages app puts the whole conversation in the expanded text, old OTPs included; its short text is the newest message alone.
        val keys = listOf(Notification.EXTRA_BIG_TEXT, Notification.EXTRA_TEXT).let { if (sms) it.reversed() else it }
        val body = keys.firstNotNullOfOrNull { x.getCharSequence(it) }?.toString().orEmpty()
        val subject = if (mail) x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().takeIf { it !in body }.orEmpty() else ""
        val alert = when {
            sms -> Alert("sms", title, body, sbn.postTime)
            mail -> Alert("email", pkg, listOf(title, subject, body).filter { it.isNotBlank() }.joinToString(". "), sbn.postTime)
            else -> Alert("app:$pkg", pkg, if (title.isBlank() || title in body) body else "$title. $body", sbn.postTime)
        }
        app.scope.launch { try { app.take(alert) } catch (e: Exception) { Log.w(TAG, "alert not recorded: ${e.javaClass.simpleName}") } }
    }

    companion object {
        @Volatile var connected = false
            private set

        private val APPS = setOf(
            "com.google.android.apps.nbu.paisa.user", // Google Pay
            "net.one97.paytm", "com.dreamplug.androidapp", "in.amazon.mShop.android.shopping", "com.whatsapp.w4b.pay",
            // Bank apps whose package does not say so: HDFC, ICICI iMobile, Union, Canara, Kotak, Yes, India Post, Axis.
            "com.snapwork.hdfc", "com.csam.icici.bank.imobile", "com.infrasoft.uboi", "com.infrasofttech.uboi", "com.canarabank.mobility", "com.msf.kbank.mobile", "com.atomyes", "com.iexceed.appzillon.ippbMB", "com.axis.mobile", "com.Version1",
        )
        private val PAYMENT_APP = Regex("bank|upi|phonepe|bhim|\\bsbi|yono|wallet|\\.pay|pay\\b", RegexOption.IGNORE_CASE)

        /**
         * Access can stay switched on while nothing is delivered, seen after app updates. Asks Android to connect again, and as a
         * last resort switches the service off and on. Adapted from JustMoney (MIT).
         */
        fun ensureConnected(context: Context) {
            val a = context.app
            if (a.packageName !in NotificationManagerCompat.getEnabledListenerPackages(a)) return
            a.scope.launch {
                delay(4000)
                if (connected) return@launch
                val me = ComponentName(a, AlertListener::class.java)
                runCatching { requestRebind(me) }
                delay(3000)
                if (connected) return@launch
                for (s in listOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.COMPONENT_ENABLED_STATE_ENABLED))
                    a.packageManager.setComponentEnabledSetting(me, s, PackageManager.DONT_KILL_APP)
            }
        }
    }
}

object SmsInbox {
    /** Records payments from bank SMS received since [since]. Returns how many were new. */
    suspend fun read(app: App, since: Long, tell: Boolean): Int {
        if (!app.may(android.Manifest.permission.READ_SMS)) return 0
        val found = buildList {
            app.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("address", "body", "date", "date_sent"), "date >= ?", arrayOf(since.toString()), "date ASC")?.use { c ->
                while (c.moveToNext()) {
                    val from = c.getString(0) ?: continue
                    // date_sent is the time the receiver sees too, so the fingerprints of one message agree.
                    if (AlertReader.isBusinessSender(from)) add(Alert("sms", from, c.getString(1).orEmpty(), believable(c.getLong(3), c.getLong(2)), c.getLong(3).takeIf { it > 0 } ?: c.getLong(2)))
                }
            }
        }
        return found.count { app.take(it, tell).let { o -> o is Outcome.Asked || o is Outcome.Added } }
    }

    /** On opening the app: whatever arrived while Android had it stopped. The first time only marks the starting point. */
    suspend fun catchUp(app: App, tell: Boolean = false) {
        val dao = app.db.dao()
        val now = System.currentTimeMillis()
        dao.setting(Keys.SMS_SEEN)?.toLongOrNull()?.let { read(app, it - 60_000, tell) }
        if (app.may(android.Manifest.permission.READ_SMS)) dao.save(Setting(Keys.SMS_SEEN, now.toString()))
    }
}

/** "Add expense" in the quick settings panel, for cash. */
class QuickAddTile : TileService() {
    override fun onClick() {
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.ADD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(open)
    }
}
