package app.outgo

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.outgo.core.Due
import app.outgo.core.budgetNews
import app.outgo.core.comingUp
import app.outgo.core.nowMs
import app.outgo.core.pace
import app.outgo.core.plusDays
import app.outgo.core.remindToday
import app.outgo.core.rupees
import app.outgo.core.spent
import app.outgo.core.toDate
import app.outgo.core.toTime
import app.outgo.core.within
import app.outgo.data.Backup
import app.outgo.data.Keys
import app.outgo.data.Setting
import app.outgo.data.seal
import app.outgo.ui.world
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** A job that runs at [hour] o'clock, or a few times a day. A failure waits for the next turn; it must never stop the ones after it. */
private inline fun <reified W : CoroutineWorker> Context.every(name: String, times: Long, hour: Int?) {
    val wait = if (hour == null) 15 * 60_000L else Calendar.getInstance().run {
        set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0)
        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
        timeInMillis - System.currentTimeMillis()
    }
    val work = PeriodicWorkRequestBuilder<W>(times, TimeUnit.HOURS).setInitialDelay(wait, TimeUnit.MILLISECONDS).build()
    WorkManager.getInstance(this).enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, work)
}

fun scheduleWork(c: Context) {
    c.every<Reminders>("reminders", 24, 9)
    c.every<Recap>("recap", 24, 21)
    c.every<Upkeep>("upkeep", 6, null)
}

private suspend fun quietly(what: String, block: suspend () -> Unit) = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Outgo", "$what: ${e.javaClass.simpleName}") }

/** In the morning: what is due, and payments that have waited for a yes since yesterday. */
class Reminders(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val w = app.db.dao().world()
        val today = nowMs().toDate()
        if (w.settings[Keys.REMIND] != "0") comingUp(w.bills, w.accounts, w.txns, w.cardPayments, w.loans, w.loanPayments, today, 8)
            .filter { d ->
                val before = when (d.type) { Due.Type.BILL -> w.bills.first { it.id == d.id }.remindDaysBefore; Due.Type.CARD -> 3; else -> 0 }
                remindToday(d, before, today)
            }
            .forEach { d -> Notifier.due(applicationContext, d, today, byItself = w.bills.any { it.id == d.id && it.autopay }) }
        val old = w.pending.count { it.at < nowMs() - 12 * 3_600_000L }
        if (old > 0) Notifier.waiting(applicationContext, old)
        return Result.success()
    }

    private val app get() = applicationContext.app
}

/** In the evening, if you asked for it: what today or this week came to. Silent when it came to nothing. */
class Recap(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val w = applicationContext.app.db.dao().world()
        val today = nowMs().toDate()
        val left = w.budget("", w.month(today))?.let { it - w.confirmed.within(w.month(today)).spent() }?.let { if (it >= 0) "${rupees(it)} left this month" else "${rupees(-it)} over this month's budget" }
        when (w.settings[Keys.RECAP]) {
            "daily" -> w.confirmed.within(today, today).filter { it.spent > 0 }.let { l -> if (l.isNotEmpty()) Notifier.recap(applicationContext, "${rupees(l.spent())} today, in ${if (l.size == 1) "1 payment" else "${l.size} payments"}", left) }
            "weekly" -> if (today.dayOfWeek == DayOfWeek.SUNDAY) {
                val now = w.confirmed.within(today.plusDays(-6), today).spent()
                val before = w.confirmed.within(today.plusDays(-13), today.plusDays(-7)).spent()
                val than = if (before > 0) (if (now > before) "${rupees(now - before)} more" else "${rupees(before - now)} less") + " than last week" else null
                if (now > 0) Notifier.recap(applicationContext, "${rupees(now)} this week", listOfNotNull(than, left).joinToString(". ").ifEmpty { null })
            }
        }
        return Result.success()
    }
}

/** A few times a day: messages missed while asleep, whether alerts still arrive, budgets, the backup, and the widget's new day. */
class Upkeep(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        quietly("catch up") { SmsInbox.catchUp(app, tell = true) }
        quietly("health") { checkHealth(app) }
        quietly("budgets") { checkBudgets(app) }
        quietly("log") { app.db.dao().forgetAlerts(nowMs() - 30 * 86_400_000L) }
        val last = app.db.dao().setting(Keys.BACKUP_AT)?.toLongOrNull() ?: 0
        if (nowMs() - last > 20 * 3_600_000L) quietly("backup") { Backups.save(app) }
        MonthWidget.refresh(app)
        return Result.success()
    }
}

/** Says so when something that used to deliver payments no longer does. Someone who never turned it on is left alone. */
suspend fun checkHealth(app: App) {
    val had = app.getSharedPreferences("health", Context.MODE_PRIVATE)
    var now = app.platform.access()
    if (now.alerts && !now.listening) { AlertListener.ensureConnected(app); delay(12_000); now = app.platform.access() }
    val lost = listOfNotNull(
        "Bank SMS".takeIf { had.getBoolean("sms", false) && !now.sms },
        "App and email alerts".takeIf { had.getBoolean("alerts", false) && (!now.alerts || !now.listening) },
    )
    if (lost.isEmpty()) {
        Notifier.cancelTrouble(app)
        had.edit().putBoolean("sms", now.sms).putBoolean("alerts", now.alerts).remove("told").apply()
    } else lost.joinToString(" and ").let { what ->
        // Once. It may have been turned off on purpose, and the app's first screen says it as well.
        if (had.getString("told", null) != what) { Notifier.trouble(app, what); had.edit().putString("told", what).apply() }
    }
}

suspend fun checkBudgets(app: App) {
    val dao = app.db.dao()
    val w = dao.world()
    if (w.budgets.isEmpty()) return
    val today = nowMs().toDate()
    val month = w.month(today)
    val limits = w.budgets.keys.associateWith { w.budget(it, month) ?: 0 }
    budgetNews(limits, month, today, w.confirmed) { w.settings[Keys.TOLD + it] }.forEach { n ->
        Notifier.budget(app, n, if (n.category.isEmpty()) "Your monthly budget" else "Your ${w.category(n.category).label} budget")
        dao.save(Setting(Keys.TOLD + n.category, n.mark))
    }
}

/**
 * The daily copy, in a folder you picked. The new file is written and read back before an old one goes. The three newest stay, and
 * the one with the most payments, so an emptied app can't push out the last good copy. Idea from UPI Expense Tracker and PennyWise.
 */
object Backups {
    private const val NAME = "outgo-daily-"

    suspend fun save(app: App): Boolean {
        val dao = app.db.dao()
        val tree = dao.setting(Keys.BACKUP_FOLDER)?.takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: return false
        val count = dao.world().txns.size
        if (count == 0) return false
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val password = dao.setting(Keys.BACKUP_PASSWORD).orEmpty()
                val bytes = Backup.export(dao).let { if (password.isEmpty()) it else seal(it, password) }.encodeToByteArray()
                val files = app.contentResolver
                val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val now = nowMs()
                val name = NAME + now.toDate() + "-" + now.toTime().toString().take(5).replace(":", "") + "-p$count"
                val file = DocumentsContract.createDocument(files, folder, if (password.isEmpty()) "application/json" else "text/plain", name)!!
                files.openOutputStream(file, "wt")!!.use { it.write(bytes) }
                check(files.openInputStream(file)!!.use { it.readBytes() }.contentEquals(bytes)) { "written wrong" }
                prune(app, tree)
            }.onFailure { Log.w("Outgo", "backup: ${it.javaClass.simpleName}") }.isSuccess
        }
        dao.save(Setting(Keys.BACKUP_FAILED, if (ok) "0" else "1"))
        if (ok) dao.save(Setting(Keys.BACKUP_AT, nowMs().toString()))
        return ok
    }

    private fun prune(app: App, tree: Uri) {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val mine = buildList {
            app.contentResolver.query(list, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) { val name = c.getString(1).orEmpty(); if (name.startsWith(NAME)) add(name to c.getString(0)) }
            }
        }.sortedByDescending { it.first }
        fun size(name: String) = Regex("-p(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val fullest = mine.maxByOrNull { size(it.first) }
        mine.drop(3).filter { it != fullest }.forEach { DocumentsContract.deleteDocument(app.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.second)) }
    }
}

/** This month on the home screen. Shows dots instead of amounts when you hide them in the app or lock it. */
class MonthWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val done = goAsync()
        context.app.scope.launch { try { draw(context.app) } finally { done.finish() } }
    }

    companion object {
        fun refresh(app: App) { app.scope.launch { quietly("widget") { draw(app) } } }

        private suspend fun draw(app: App) {
            val manager = AppWidgetManager.getInstance(app) ?: return
            val me = ComponentName(app, MonthWidget::class.java)
            if (manager.getAppWidgetIds(me).isEmpty()) return
            val w = app.db.dao().world()
            val today = nowMs().toDate()
            val month = w.month(today)
            val hidden = w.on(Keys.HIDE_AMOUNTS) || w.on(Keys.APP_LOCK)
            fun say(paise: Long) = if (hidden) "₹••••" else rupees(paise / 100 * 100)
            val p = pace(w.confirmed.within(month), w.budget("", month), today, month)
            val left = p.left
            val v = RemoteViews(app.packageName, R.layout.widget_month)
            v.setTextViewText(R.id.month, month.name(today))
            v.setTextViewText(R.id.spent, say(p.spent))
            v.setTextViewText(R.id.left, if (left == null) "${say(w.confirmed.within(today, today).spent())} today" else if (left >= 0) "${say(left)} left" else "${say(-left)} over")
            v.setTextColor(R.id.left, if (left != null && left < 0) 0xFFFF7F6B.toInt() else 0xFF63E6BE.toInt())
            v.setTextViewText(R.id.waiting, when (val n = w.pending.size) { 0 -> ""; 1 -> "1 to check"; else -> "$n to check" })
            fun open(code: Int, action: String?) = PendingIntent.getActivity(app, code, Intent(app, MainActivity::class.java).setAction(action ?: Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.whole, open(71, null))
            v.setOnClickPendingIntent(R.id.waiting, open(72, if (w.pending.isEmpty()) null else MainActivity.INBOX))
            v.setOnClickPendingIntent(R.id.add, open(73, MainActivity.ADD))
            manager.updateAppWidget(me, v)
        }
    }
}
