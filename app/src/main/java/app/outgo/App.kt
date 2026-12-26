package app.outgo

import android.app.Application
import android.content.Context
import app.outgo.capture.Alert
import app.outgo.capture.Intake
import app.outgo.capture.Outcome
import app.outgo.data.Keys
import app.outgo.data.OutgoDb
import app.outgo.ui.OutgoState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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
        scheduleWork(this)
    }

    /** After a payment came or went outside the app's own screens. */
    suspend fun changed(budgets: Boolean = true) {
        MonthWidget.refresh(this)
        if (budgets) checkBudgets(this)
    }

    /** Every alert from every source ends here. */
    suspend fun take(alert: Alert, tell: Boolean = true): Outcome {
        val outcome = intake.receive(alert)
        if (tell) Notifier.show(this, outcome)
        if (outcome is Outcome.Added || outcome is Outcome.Asked) changed(budgets = tell && outcome is Outcome.Added)
        return outcome
    }
}

val Context.app get() = applicationContext as App
