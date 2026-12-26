package app.outgo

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
    override val version = "0.1.0"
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
    }

    private fun shoot(name: String, theme: String = "dark", access: Access = Access(true, true, true), filled: Boolean = true, welcomed: Boolean = true, height: Int = 860, scale: Float = 1f, go: suspend OutgoState.() -> Unit = {}) {
        val db = Room.inMemoryDatabaseBuilder<OutgoDb>().setDriver(BundledSQLiteDriver()).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            if (filled) fill(db)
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
    @Test fun insightsLight() = shoot("19-insights-light", "light") { tab(Route.Insights) }
}
