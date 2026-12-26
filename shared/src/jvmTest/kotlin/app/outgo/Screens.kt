package app.outgo

import app.outgo.data.WordRule
import app.outgo.data.SeenAlert
import app.outgo.data.MerchantRule
import app.outgo.data.Hint
import app.outgo.data.Fate
import app.outgo.core.plusMonths
import app.outgo.core.clampDay
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.outgo.capture.Matcher
import app.outgo.core.noonMs
import app.outgo.core.plusDays
import app.outgo.core.startMs
import app.outgo.data.Account
import app.outgo.data.AccountKind
import app.outgo.data.Bill
import app.outgo.data.Budget
import app.outgo.data.Channel
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.LoanPayment
import app.outgo.data.OutgoDb
import app.outgo.data.Repeat
import app.outgo.data.Setting
import app.outgo.data.Status
import app.outgo.data.Txn
import app.outgo.ui.Access
import app.outgo.ui.OutgoApp
import app.outgo.ui.OutgoState
import app.outgo.ui.Platform
import app.outgo.ui.Route
import app.outgo.ui.Sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

private class Pretend(private val a: Access) : Platform {
    override val canReadAlerts = true
    override fun access() = a
    override fun askSms() {}
    override fun openNotificationAccess() {}
    override fun askNotify() {}
    override fun openAppInfo() {}
    override fun readOldSms(days: Int, done: (Int) -> Unit) {}
    override fun saveFile(name: String, mime: String, content: String) {}
    override fun openFile(onText: (String) -> Unit) {}
    override fun installedApps() = listOf("a" to "Jupiter", "b" to "Rapido")
    override fun canLock() = true
    override fun shareText(text: String) {}
    override val version = "0.2.0"
    override val maker = "xiaomi redmi"
    override fun askBattery() {}
    override fun pickFolder(done: (String, String) -> Unit) {}
    override fun backUpNow(done: (Boolean) -> Unit) {}
}

/** Draws every screen with made-up data. A screen that crashes fails the test; the pictures are for looking at. */
class Screens {
    private val today = LocalDate(2026, 12, 26)

    private fun fill(db: OutgoDb) = runBlocking {
        val dao = db.dao()
        val r = Random(7)
        dao.save(Account("hdfc", "HDFC Bank", AccountKind.BANK, "HDFC Bank", "1234"))
        dao.save(Account("card", "HDFC credit card", AccountKind.CREDIT_CARD, "HDFC Bank", "4821", 18, 7, 150_000_00, 1))
        dao.save(Account("yes", "Yes Bank credit card", AccountKind.CREDIT_CARD, "Yes Bank", "3349", sort = 2))
        dao.save(Account("cash", "Cash", AccountKind.CASH, sort = 3))
        val shops = listOf("Swiggy" to "food", "Zepto" to "groceries", "Chai Point" to "cafe", "Uber" to "transport", "Indian Oil" to "fuel", "Myntra" to "shopping", "Apollo Pharmacy" to "health", "PVR" to "fun", "Ratnadeep" to "groceries", "Lakshmi Tiffins" to "food")
        for (back in 0..150) {
            val d = today.plusDays(-back)
            repeat(r.nextInt(0, 5)) { i ->
                val (n, c) = shops[r.nextInt(shops.size)]
                val price = when (c) { "fuel" -> 900; "shopping" -> 1400; "health" -> 420; "cafe" -> 40; else -> 260 } * (60 + r.nextInt(90)) / 100
                dao.save(Txn("t$back-$i", price * 100L, n, d.startMs() + (9 + i * 3) * 3_600_000L + 1_260_000, category = c, accountId = listOf("hdfc", "card", "hdfc", "cash")[r.nextInt(4)], channel = Channel.UPI, sources = "sms"))
            }
            if (d.day == 3) dao.save(Txn("rent$back", 14_000_00, "House rent", d.noonMs(), category = "rent", accountId = "hdfc", channel = Channel.NETBANKING))
        }
        dao.save(Txn("bill", 8_240_00, "Card bill", today.plusDays(-1).noonMs(), kind = Kind.TRANSFER, accountId = "hdfc", sources = "sms"))
        dao.save(Txn("ref", 349_00, "Myntra", today.plusDays(-1).noonMs() + 60_000, kind = Kind.REFUND, category = "shopping", accountId = "card", sources = "sms"))
        dao.save(Txn("p1", 250_00, "Swiggy", today.startMs() + 14 * 3_600_000, status = Status.PENDING, category = "food", accountId = "card", sources = "sms,email", ref = "634512987010"))
        dao.save(Txn("p2", 60_00, Matcher.UNNAMED, today.startMs() + 13 * 3_600_000, status = Status.PENDING, accountId = "hdfc", sources = "sms"))
        dao.save(Txn("p3", 500_00, "Ravi Kumar", today.startMs() + 12 * 3_600_000, status = Status.PENDING, accountId = "hdfc", sources = "app:x", maybeSameAs = "ref"))
        dao.save(Budget("", 45_000_00)); dao.save(Budget("food", 6_000_00)); dao.save(Budget("fuel", 1_500_00))
        dao.save(Bill("b1", "Electricity", 1_840_00, today.plusDays(2).noonMs(), Repeat.MONTHLY, 28))
        dao.save(Bill("b2", "Netflix", 649_00, today.plusDays(4).noonMs(), Repeat.MONTHLY, 30, "subscriptions"))
        dao.save(Bill("b3", "Bike insurance", 2_310_00, today.plusDays(-1).noonMs(), Repeat.YEARLY, 25, "bills"))
        dao.save(Loan("l1", "Ravi", LoanDirection.LENT, 3_000_00, today.plusDays(-20).noonMs(), today.plusDays(3).noonMs(), "Goa tickets"))
        dao.save(LoanPayment("lp", "l1", 1_000_00, today.plusDays(-6).noonMs()))
        dao.save(Loan("l2", "Anita", LoanDirection.BORROWED, 1_200_00, today.plusDays(-4).noonMs(), note = "Dinner"))
        dao.save(Loan("l3", "Kiran", LoanDirection.LENT, 450_00, today.plusDays(-9).noonMs(), note = "Cab"))
        dao.save(Setting(Keys.WELCOMED, "1"))
        // What version 0.2 looks at: balances, questions, repeats, rules, the log.
        dao.save(dao.accountList().first { it.id == "hdfc" }.copy(balance = 42_310_00, balanceAt = today.plusDays(-1).startMs()))
        dao.save(dao.accountList().first { it.id == "yes" }.copy(balance = 86_500_00, balanceAt = today.plusDays(-1).startMs()))
        dao.save(dao.accountList().first { it.id == "cash" }.copy(balance = 1_200_00, balanceAt = today.plusDays(-1).startMs()))
        for (m in 0..3) dao.save(Txn("spot$m", 119_00, "Spotify", today.plusMonths(-m).clampDay(12).noonMs(), category = "subscriptions", accountId = "card", sources = "sms"))
        dao.save(Txn("own", 5_000_00, "Arun Kumar", today.plusDays(-1).noonMs(), accountId = "hdfc", hint = Hint.OWN, sources = "sms"))
        dao.save(Txn("twice", 799_00, "Zudio", today.plusDays(-1).noonMs() + 240_000, category = "shopping", accountId = "card", hint = Hint.DOUBLE, sources = "sms"))
        dao.save(Txn("dinner", 2_400_00, "Barbeque Nation", today.plusDays(-2).noonMs(), category = "food", accountId = "card", othersShare = 1_800_00, note = "Team lunch #office", sources = "sms"))
        dao.save(Txn("gone", 480_00, "Rapido", today.plusDays(-3).noonMs(), status = Status.DISMISSED, category = "transport", accountId = "hdfc", sources = "sms"))
        dao.save(WordRule("w1", "milk, curd, paneer", category = "groceries")); dao.save(WordRule("w2", "rd instalment", kind = Kind.TRANSFER))
        dao.save(MerchantRule("swiggy", "food", alwaysAdd = true)); dao.save(MerchantRule("dream11", "fun", ignore = true))
        listOf(Fate.ASKED to "Swiggy", Fate.JOINED to "Swiggy", Fate.CODE to null, Fate.FAILED to null, Fate.LATER to null, Fate.AUTOPAY to "Netflix").forEachIndexed { i, (f, who) ->
            dao.save(SeenAlert("a$i", today.startMs() + (14 - i) * 3_600_000L, if (i == 1) "app:x" else "sms", "VM-HDFCBK", f, if (who != null) 250_00 else null, who))
        }
        dao.save(SeenAlert("u", today.startMs() + 3_600_000L, "sms", "VM-NEWBNK", Fate.UNREAD, text = "Rs 300 debited for ACH-DR-LIC PREM 0098 dt 26/12"))
    }

    private suspend fun ask(db: OutgoDb) {
        val dao = db.dao()
        dao.save(Txn("gap", 430_00, Matcher.UNNAMED, today.noonMs(), status = Status.PENDING, accountId = "hdfc", hint = Hint.GAP, note = "Between 24 Dec and 26 Dec", sources = "balance"))
        dao.save(Txn("back", 500_00, "Ravi Kumar", today.noonMs() - 1, kind = Kind.INCOME, status = Status.PENDING, accountId = "hdfc", hint = Hint.REPAID, loanId = "l1", sources = "sms"))
        dao.save(Txn("usd", 0, "Openai", today.noonMs() - 2, status = Status.PENDING, category = "subscriptions", accountId = "card", abroad = "USD 20", sources = "sms"))
    }

    private fun shoot(name: String, theme: String = "dark", access: Access = Access(true, true, true), filled: Boolean = true, welcomed: Boolean = true, height: Int = 860, scale: Float = 1f, more: suspend (OutgoDb) -> Unit = {}, go: suspend OutgoState.() -> Unit = {}) {
        val db = Room.inMemoryDatabaseBuilder<OutgoDb>().setDriver(BundledSQLiteDriver()).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            if (filled) fill(db)
            runBlocking { more(db) }
            runBlocking { db.dao().save(Setting(Keys.THEME, theme)); db.dao().save(Setting(Keys.WELCOMED, if (welcomed) "1" else "0")) }
            val s = OutgoState(db, scope, Pretend(access))
            runBlocking { s.world.first { it != null }; s.go() }
            val content: @Composable () -> Unit = { OutgoApp(s, today) }
            val scene = ImageComposeScene(400 * 2, height * 2, Density(2f, scale), content = content)
            try {
                // Fonts load and animations run on the scene's clock, so give both real and drawn time.
                for (f in 0..12) { scene.render(f * 120_000_000L); Thread.sleep(25) }
                val png = scene.render(3_000_000_000L).encodeToData()!!.bytes
                File("build/screens").mkdirs()
                File("build/screens/$name.png").writeBytes(png)
                assertTrue(png.size > 20_000, "$name looks blank")
            } finally { scene.close() }
        } finally {
            scope.cancel()
            db.close()
        }
    }

    @Test fun home() = shoot("01-home")
    @Test fun homeLight() = shoot("02-home-light", "light")
    @Test fun homeEmpty() = shoot("03-home-empty", filled = false, access = Access())
    @Test fun activity() = shoot("04-activity") { tab(Route.Activity) }
    @Test fun insights() = shoot("05-insights", height = 1500) { tab(Route.Insights) }
    @Test fun dues() = shoot("06-dues-cards") { tab(Route.Dues) }
    @Test fun card() = shoot("07-card") { open(Route.Card("card")) }
    @Test fun person() = shoot("08-person") { open(Route.Person("Ravi")) }
    @Test fun inbox() = shoot("09-inbox", height = 1100) { open(Route.Inbox) }
    @Test fun settings() = shoot("10-settings", height = 1500) { open(Route.Settings) }
    @Test fun add() = shoot("11-add") { sheet = Sheet.Edit(null) }
    @Test fun check() = shoot("12-check", height = 1300) { sheet = Sheet.Edit(world.value!!.pending.first { it.id == "p1" }) }
    @Test fun checkLight() = shoot("13-check-light", "light", height = 1300) { sheet = Sheet.Edit(world.value!!.pending.first { it.id == "p1" }) }
    @Test fun bill() = shoot("14-bill") { sheet = Sheet.EditBill(null) }
    @Test fun editCard() = shoot("15-edit-card") { sheet = Sheet.EditAccount(world.value!!.account("yes")) }
    @Test fun loan() = shoot("16-loan") { sheet = Sheet.EditLoan(null) }
    @Test fun welcome() = shoot("17-welcome", welcomed = false, filled = false, access = Access())
    @Test fun bigText() = shoot("18-big-text", scale = 1.5f)
    @Test fun questions() = shoot("20-questions", height = 1700, more = { ask(it) }) { open(Route.Inbox) }
    @Test fun bills() = shoot("21-bills", height = 1100) { tab(Route.Dues); duesTab = 1 }
    @Test fun rules() = shoot("22-rules") { open(Route.Rules) }
    @Test fun log() = shoot("23-log", height = 1000) { open(Route.Log) }
    @Test fun removed() = shoot("24-removed") { open(Route.Removed) }
    @Test fun split() = shoot("25-split") { sheet = Sheet.Split(world.value!!.confirmed.first { it.id == "dinner" }) }
    @Test fun several() = shoot("26-several") { sheet = Sheet.Several }
    @Test fun rule() = shoot("27-rule", "light", height = 1000) { sheet = Sheet.EditRule(world.value!!.wordRules[0]) }
    @Test fun keepRunning() = shoot("28-keep-running", access = Access(true, true, true, awake = false)) { sheet = Sheet.KeepRunning }
    @Test fun dailyBackup() = shoot("29-daily-backup") { sheet = Sheet.DailyBackup }
    @Test fun payday() = shoot("30-payday-month", more = { it.dao().save(Setting(Keys.MONTH_START, "25")) })
    @Test fun monthStart() = shoot("31-month-start") { sheet = Sheet.MonthStart }
    @Test fun insightsLight() = shoot("19-insights-light", "light") { tab(Route.Insights) }
}
