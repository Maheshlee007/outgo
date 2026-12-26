package app.outgo

import android.app.Application
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.outgo.capture.Alert
import app.outgo.capture.Intake
import app.outgo.capture.Outcome
import app.outgo.core.Due
import app.outgo.core.comingUp
import app.outgo.core.remindToday
import app.outgo.core.toDate
import app.outgo.core.nowMs
import app.outgo.data.Keys
import app.outgo.data.OutgoDb
import app.outgo.ui.OutgoState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Calendar
import java.util.concurrent.TimeUnit

class App : Application() {
    val db: OutgoDb by lazy { openOutgoDb(this) }
    val intake by lazy { Intake(db.dao()) }
    /** Outlives screens and receivers: an alert is still being written after its broadcast has returned. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val platform by lazy { AndroidPlatform(this) }
    val state by lazy { OutgoState(db, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), platform) }
    val watched: StateFlow<Set<String>> by lazy {
        db.dao().settings().map { all -> all.firstOrNull { it.key == Keys.WATCHED }?.value.orEmpty().split(',').filter { it.isNotEmpty() }.toSet() }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())
    }

    override fun onCreate() {
        super.onCreate()
        Notifier.channels(this)
        Reminders.schedule(this)
    }

    /** Every alert from every source ends here. */
    suspend fun take(alert: Alert, tell: Boolean = true): Outcome {
        val outcome = intake.receive(alert)
        if (tell) Notifier.show(this, outcome)
        return outcome
    }
}

val Context.app get() = applicationContext as App

/** Once a day, in the morning: what is due, and payments still waiting for a yes. */
class Reminders(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val dao = applicationContext.app.db.dao()
        if (dao.setting(Keys.REMIND) == "0") return Result.success()
        val today = nowMs().toDate()
        val bills = dao.billList()
        comingUp(bills, dao.accountList(), dao.txns().first(), dao.cardPaymentList(), dao.loanList(), dao.loanPaymentList(), today, 8)
            .filter { d ->
                val before = when (d.type) { Due.Type.BILL -> bills.first { it.id == d.id }.remindDaysBefore; Due.Type.CARD -> 3; else -> 0 }
                remindToday(d, before, today)
            }
            .forEach { Notifier.due(applicationContext, it, today) }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val nine = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1) }
            val work = PeriodicWorkRequestBuilder<Reminders>(1, TimeUnit.DAYS).setInitialDelay(nine.timeInMillis - System.currentTimeMillis(), TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("reminders", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
