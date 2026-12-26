package app.outgo

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.outgo.capture.Alert
import app.outgo.capture.Intake
import app.outgo.capture.Outcome
import app.outgo.capture.isMe
import app.outgo.capture.samePerson
import app.outgo.core.Tip
import app.outgo.core.balanceOf
import app.outgo.core.billPaidBy
import app.outgo.core.budgetNews
import app.outgo.core.byWeekday
import app.outgo.core.cardStatus
import app.outgo.core.carriedBudget
import app.outgo.core.findHabits
import app.outgo.core.noonMs
import app.outgo.core.pace
import app.outgo.core.paid
import app.outgo.core.periodOf
import app.outgo.core.plusDays
import app.outgo.core.plusMonths
import app.outgo.core.clampDay
import app.outgo.core.readSearch
import app.outgo.core.readSeveral
import app.outgo.core.spent
import app.outgo.core.tipsFor
import app.outgo.core.toDate
import app.outgo.data.Account
import app.outgo.data.AccountKind
import app.outgo.data.Bill
import app.outgo.data.Fate
import app.outgo.data.Hint
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.MIGRATIONS
import app.outgo.data.MerchantRule
import app.outgo.data.OutgoDb
import app.outgo.data.Repeat
import app.outgo.data.Setting
import app.outgo.data.Status
import app.outgo.data.Txn
import app.outgo.data.WordRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val T0 = 1_798_260_000_000L // 26 Dec 2026
private const val MIN = 60_000L
private const val DAY = 1440 * MIN

/** Whose money it was, what is left of it, and what comes next. */
class MoneyTest {
    private val db = Room.inMemoryDatabaseBuilder<OutgoDb>().setDriver(BundledSQLiteDriver()).build()
    private val dao = db.dao()
    private val intake = Intake(dao)
    private val today = LocalDate(2026, 12, 26)

    @AfterTest fun close() = db.close()

    private fun all() = runBlocking { dao.txns().first() }
    private fun fates() = runBlocking { dao.seenAlerts().first().map { it.fate } }
    private fun take(text: String, from: String = "VM-HDFCBK-S", at: Long = T0, source: String = "sms") = runBlocking { intake.receive(Alert(source, from, text, at)) }
    private fun set(key: String, value: String) = runBlocking { dao.save(Setting(key, value)) }
    private fun txn(id: String, amount: Long, name: String, on: LocalDate, kind: Kind = Kind.SPEND, cat: String = "other", account: String? = null) =
        Txn(id, amount, name, on.noonMs(), kind = kind, category = cat, accountId = account, sources = "sms")

    private val hdfcOut = "Sent Rs.5000.00\nFrom HDFC Bank A/C *1234\nTo ARUN KUMAR\nOn 26/12/26\nRef 634512987010\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808"
    private val kotakIn = "Received Rs.5000.00 in your Kotak Bank AC X3333 from arun@okhdfcbank on 26-12-26.UPI Ref 634512987010."

    // ---- moving your own money ----

    @Test fun sameReferenceBothWaysIsYourOwnMoney() {
        for (order in listOf(listOf(0, 1), listOf(1, 0))) {
            all().forEach { runBlocking { dao.deleteTxn(it.id) } }
            runBlocking { dao.forgetAlerts(Long.MAX_VALUE) }
            val at = T0 + order[0] * DAY
            order.forEach { if (it == 0) take(hdfcOut, at = at) else take(kotakIn, "JD-KOTAKB-S", at + MIN) }
            val t = all().single()
            assertEquals(Kind.TRANSFER, t.kind, "$order")
            assertEquals(0, all().map { it.copy(status = Status.CONFIRMED) }.spent())
        }
    }

    @Test fun sameAmountInAnotherAccountIsOnlyASuggestion() {
        take("Received Rs.10.00 in your Kotak Bank AC X3333 from x@ybl on 25-12-26.UPI Ref 111111111111.", "JD-KOTAKB-S", T0 - DAY)
        runBlocking { dao.save(Account("k", "Kotak", AccountKind.BANK, "Kotak Bank", "3333")) }
        take(hdfcOut)
        take(kotakIn.replace("634512987010", "777777777777"), "JD-KOTAKB-S", T0 + 5 * MIN)
        val t = all().single()
        assertEquals(Kind.SPEND to Hint.OWN, t.kind to t.hint)
    }

    @Test fun payingYourselfByName() {
        val me = listOf("Arun Kumar", "arun.k@okaxis")
        assertTrue(isMe(me, "ARUN KUMAR", ""))
        assertTrue(isMe(me, "Arun K", ""))
        assertFalse(isMe(me, "Tarun Kumar", ""))
        assertFalse(isMe(me, "Arun Sharma", ""))
        assertFalse(isMe(me, "Arun", ""), "a friend may be called Arun")
        assertTrue(isMe(me, null, "paid Rs 5 to VPA arun.k@okaxis on"))
        assertFalse(isMe(me, null, "paid Rs 5 to arun.k@okaxisbank on"))
        set(Keys.ME, "Arun Kumar")
        take(hdfcOut)
        assertEquals(Kind.TRANSFER, all().single().kind)
    }

    @Test fun refundWithThePaymentsReferenceIsNotThePayment() {
        take("Sent Rs.250.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY\nOn 26/12/26\nRef 634512987010\nNot You?\nCall 18002586161")
        assertEquals(1, all().size)
        val back = runBlocking { intake.receive(Alert("sms", "JD-KOTAKB-S", "Received Rs.250.00 in your Kotak Bank AC X3333 from swiggy@ybl on 26-12-26.UPI Ref 634512987010. Refund", T0 + 60 * MIN)) }
        assertFalse(back is Outcome.Joined, "$back")
    }

    // ---- people ----

    @Test fun someoneWhoOwesYouPaysBack() {
        assertTrue(samePerson("Ravi", "RAVI KUMAR S") && samePerson("Ravi K", "Ravi Kumar"))
        assertFalse(samePerson("Ravi", "Ravinder Singh") || samePerson("Om", "Om Prakash") || samePerson("Ravi Teja", "Ravi Kumar"))
        runBlocking { dao.save(Loan("l", "Ravi", LoanDirection.LENT, 1_000_00, T0 - 5 * DAY)) }
        val o = take("Received Rs.500.00 in your Kotak Bank AC X3333 from ravi.kumar@oksbi on 26-12-26.UPI Ref 222222222222.", "JD-KOTAKB-S")
        val t = assertIs<Outcome.Asked>(o).txn
        assertEquals(listOf<Any?>(Hint.REPAID, "l", Kind.INCOME), listOf(t.hint, t.loanId, t.kind))
        // Too much for the loan, or a stranger: money in, which is not tracked unless you ask.
        assertIs<Outcome.Ignored>(take("Received Rs.5000.00 in your Kotak Bank AC X3333 from ravi.kumar@oksbi on 26-12-26.UPI Ref 222222222223.", "JD-KOTAKB-S"))
    }

    @Test fun othersSharesAreNotYourSpending() {
        assertEquals(300_00, listOf(txn("a", 1_200_00, "Barbeque Nation", today).copy(othersShare = 900_00)).spent())
        assertEquals(0, listOf(txn("a", 100, "x", today).copy(othersShare = 900)).spent())
    }

    // ---- balances ----

    private fun kotakDebit(amount: String, balance: String, at: Long) = take("Rs.$amount debited from your Kotak Bank AC X4444 on 15-10-25. Avl Bal Rs.$balance", "JD-KOTAKB-S", at)

    @Test fun theBankSaysMoreIsGone() {
        kotakDebit("1000.00", "10000.00", T0)
        assertEquals(10_000_00L, runBlocking { dao.accountList() }.single().balance)
        kotakDebit("500.00", "9500.00", T0 + DAY)
        assertTrue(all().none { it.hint == Hint.GAP }, "everything adds up")
        kotakDebit("200.00", "8870.00", T0 + 2 * DAY)
        val gap = all().single { it.hint == Hint.GAP }
        assertEquals(430_00L to Status.PENDING, gap.amount to gap.status)
        // Its alert arrives after all.
        kotakDebit("430.00", "9070.00", T0 + DAY + 60 * MIN)
        assertTrue(all().none { it.hint == Hint.GAP })
        assertEquals(8_870_00L, runBlocking { dao.accountList() }.single().balance, "an old balance does not replace a newer one")
    }

    @Test fun balanceBetweenStatements() {
        val a = Account("b", "Bank", AccountKind.BANK, balance = 1_000_00, balanceAt = today.plusDays(-2).noonMs())
        val cash = Account("c", "Cash", AccountKind.CASH, balance = 100_00, balanceAt = today.plusDays(-2).noonMs())
        val card = Account("d", "Card", AccountKind.CREDIT_CARD, balance = 5_000_00, balanceAt = today.plusDays(-2).noonMs())
        val list = listOf(
            txn("1", 200_00, "Shop", today, account = "b"), txn("2", 50_00, "Old", today.plusDays(-3), account = "b"), txn("3", 70_00, "Back", today, Kind.REFUND, account = "b"),
            txn("4", 500_00, "Cash withdrawal", today, Kind.TRANSFER, account = "b"), txn("5", 30_00, "Tea", today, account = "c"),
            txn("6", 900_00, "Shop", today, account = "d"), txn("7", 400_00, "Card bill", today, Kind.TRANSFER, account = "d"),
        )
        assertEquals(370_00, balanceOf(a, list))
        assertEquals(570_00, balanceOf(cash, list))
        assertEquals(4_500_00, balanceOf(card, list))
        assertNull(balanceOf(a.copy(balance = null), list))
    }

    @Test fun moneyIntoTheCardPaysItsBill() {
        val card = Account("d", "Card", AccountKind.CREDIT_CARD, statementDay = 18, dueDay = 7)
        val list = listOf(txn("1", 900_00, "Shop", LocalDate(2026, 12, 10), account = "d"), txn("2", 50_00, "Shop", LocalDate(2026, 12, 20), account = "d"))
        assertTrue(cardStatus(card, list, emptyList(), today).billDue)
        val paid = cardStatus(card, list + txn("3", 900_00, "Card bill", LocalDate(2026, 12, 22), Kind.TRANSFER, account = "d"), emptyList(), today)
        assertEquals(false to 50_00L, paid.billDue to paid.used)
    }

    // ---- checks on what was charged ----

    @Test fun chargedTwice() {
        fun zudio(ref: String, at: Long) = take("Sent Rs.799.00\nFrom HDFC Bank A/C *1234\nTo ZUDIO\nOn 26/12/26\nRef $ref\nNot You?\nCall 18002586161", at = at)
        zudio("634512987001", T0)
        zudio("634512987002", T0 + 4 * MIN)
        assertEquals(listOf(null, Hint.DOUBLE), all().sortedBy { it.at }.map { it.hint })
        zudio("634512987003", T0 + 60 * MIN)
        assertEquals(1, all().count { it.hint == Hint.DOUBLE })
    }

    @Test fun purchaseInDollars() {
        set(Keys.AUTO_ADD, "1")
        val dollars = "Spent USD 10.50 On HDFC Bank Card 4821 At OPENAI On 2026-12-26:08:26:20.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4821 to 7308080808"
        val o = take(dollars)
        val t = assertIs<Outcome.Asked>(o, "a foreign amount is never added by itself: $o").txn
        assertEquals("USD 10.5" to 0L, t.abroad to t.amount)
        set(Keys.RATE + "USD", "90")
        assertEquals(945_00L, assertIs<Outcome.Asked>(take(dollars.replace("OPENAI", "NOTION"), at = T0 + 60 * MIN)).txn.amount)
        val icici = assertIs<Outcome.Asked>(take("USD 11.80 spent using ICICI Bank Card XX7004 on 09-Sep-25 on JetBrains. Avl Limit: INR 4,94,835.00.", "JM-ICICIT-S")).txn
        assertEquals(listOf<Any?>("USD 11.8", 1_062_00L, "JetBrains"), listOf(icici.abroad, icici.amount, icici.merchant), "the rupee limit is not the amount")
    }

    // ---- your own rules ----

    @Test fun neverAndWordRules() {
        runBlocking {
            dao.save(MerchantRule("zudio", "shopping", ignore = true))
            dao.save(WordRule("w1", "milk, curd", category = "groceries"))
            dao.save(WordRule("w2", "rd instalment", kind = Kind.TRANSFER))
        }
        assertIs<Outcome.Ignored>(take("Paid ₹90 to Zudio", "com.phonepe.app", source = "app:com.phonepe.app"))
        take("Paid ₹30 to Sri Milk Parlour", "com.phonepe.app", source = "app:com.phonepe.app")
        take("Paid ₹31 to Milkyway Travels", "com.phonepe.app", source = "app:com.phonepe.app")
        assertEquals(listOf("groceries", "transport"), all().sortedBy { it.amount }.map { it.category }, "whole words only")
        assertEquals(listOf(Fate.NEVER, Fate.ASKED, Fate.ASKED).sorted(), fates().sorted())
    }

    @Test fun theLogSaysWhy() {
        take("123456 is your OTP for payment of Rs.999 at AMAZON. Do not share.")
        take("Your payment of Rs.450 to BIG BAZAAR has failed.", at = T0 + MIN)
        take("Rs.300 debited for an unusual thing", "VM-NEWBNK-S", T0 + 2 * MIN)
        take("Your parcel arrives today", at = T0 + 3 * MIN)
        val log = runBlocking { dao.seenAlerts().first() }.associate { it.fate to it.text }
        assertNull(log[Fate.CODE], "an OTP's words are never kept")
        assertEquals(setOf(Fate.CODE, Fate.FAILED), log.keys - Fate.ASKED - Fate.UNREAD)
    }

    // ---- found by review ----

    private fun phonepe(text: String, at: Long = T0) = take(text, "com.phonepe.app", at, "app:com.phonepe.app")
    private fun upi(who: String, amount: String, ref: String, at: Long = T0) = take("Sent Rs.$amount\nFrom HDFC Bank A/C *1234\nTo $who\nOn 26/12/26\nRef $ref\nNot You?\nCall 18002586161", at = at)
    private fun accounts() = runBlocking { dao.accountList() }

    @Test fun theAppsAlertBeatsTheSms() {
        kotakDebit("100.00", "10000.00", T0 - DAY)
        phonepe("Paid ₹500 to Zudio", T0 + 2_000)
        kotakDebit("500.00", "9500.00", T0)
        assertTrue(all().none { it.hint == Hint.GAP }, "nothing is missing")
        assertEquals(listOf("Zudio", app.outgo.capture.Matcher.UNNAMED), all().sortedByDescending { it.at }.map { it.merchant })
        assertEquals(9_500_00L, balanceOf(accounts().single(), all()), "taken off once")
    }

    @Test fun aRenamedShopIsStillOneShop() {
        runBlocking { dao.save(MerchantRule("ravistores", "groceries", name = "Milk")); dao.save(Bill("b", "Ravi Stores", 60_00, T0 + DAY, Repeat.MONTHLY, 27)) }
        val first = assertIs<Outcome.Asked>(upi("RAVI STORES", "60.00", "634512987001"))
        assertEquals("Milk" to "b", first.txn.merchant to first.paid?.id)
        assertIs<Outcome.Joined>(phonepe("Paid ₹60 to Ravi Stores", T0 + 3_000))
        assertEquals("groceries", all().single().category)
    }

    @Test fun readingACreditAgainChangesNothing() {
        set(Keys.TRACK_INCOME, "1")
        take(hdfcOut)
        repeat(2) { take(kotakIn, "JD-KOTAKB-S", T0 + MIN) }
        assertEquals(Kind.TRANSFER, all().single().kind)
    }

    @Test fun theCreditCameFirstAndWasRecorded() {
        set(Keys.TRACK_INCOME, "1"); set(Keys.AUTO_ADD, "1")
        take(kotakIn, "JD-KOTAKB-S")
        take(hdfcOut, at = T0 + MIN)
        assertEquals(listOf(Kind.TRANSFER), all().filter { it.status == Status.CONFIRMED }.map { it.kind })
    }

    @Test fun teaAgainAfterLunch() {
        upi("TEA STALL", "20.00", "634512987001")
        assertIs<Outcome.Asked>(phonepe("Paid ₹20 to Tea Stall", T0 + 240 * MIN))
        assertEquals(2, all().size)
    }

    @Test fun anInvestmentIsNotAlsoSpending() {
        runBlocking { dao.save(Txn("i", 5_000_00, "Groww", T0, kind = Kind.TRANSFER, status = Status.CONFIRMED, sources = "sms")) }
        assertIs<Outcome.Joined>(phonepe("Paid ₹5,000 to Groww", T0 + 5_000))
        assertEquals(0, all().spent())
    }

    @Test fun missingMoneyThatWasThereAllAlong() {
        kotakDebit("100.00", "10000.00", T0)
        phonepe("Paid ₹20 to Tea Stall", T0 + DAY); phonepe("Paid ₹35 to Auto", T0 + DAY + 60 * MIN)
        kotakDebit("200.00", "9745.00", T0 + 2 * DAY)
        assertTrue(all().none { it.hint == Hint.GAP }, "the two small ones are known, only not from where")
        kotakDebit("100.00", "9145.00", T0 + 3 * DAY)
        assertEquals(500_00L, all().single { it.hint == Hint.GAP }.amount)
        // You say what it was, and then its alert comes.
        all().single { it.hint == Hint.GAP }.let { runBlocking { dao.save(it.copy(merchant = "Doctor", status = Status.CONFIRMED, hint = null, edited = true)) } }
        val late = assertIs<Outcome.Asked>(kotakDebit("500.00", "9245.00", T0 + 2 * DAY + 60 * MIN)).txn
        assertEquals("Doctor", all().single { it.id == late.maybeSameAs }.merchant)
    }

    @Test fun aCorrectedAmountStaysCorrected() {
        upi("SWIGGY", "250.00", "634512987010")
        all().single().let { runBlocking { dao.save(it.copy(amount = 200_00, edited = true, status = Status.CONFIRMED)) } }
        take("HDFC Bank. Rs.250.00 has been debited from account 1234 to VPA swiggy@hdfcbank SWIGGY on 26-12-26. Your UPI transaction reference number is 634512987010.", "com.google.android.gm", T0 + 60 * MIN, "email")
        assertEquals(200_00L, all().single().amount)
    }

    @Test fun twoAutopaysAtOneShop() {
        fun google(amount: String, umn: String) = take("E-Mandate! Rs.$amount will be deducted on 03/01/27, 09:00:00 For Google Play mandate UMN $umn@hdfcbank Maintain Balance -HDFC Bank")
        google("130.00", "aaa111"); google("1950.00", "bbb222")
        assertEquals(listOf(130_00L, 1_950_00L), runBlocking { dao.billList() }.map { it.amount }.sorted())
    }

    @Test fun aBackupOntoAPhoneThatReadItsInboxFirst() = runBlocking {
        upi("SWIGGY", "250.00", "634512987010")
        dao.save(all().single().copy(merchant = "Dinner", edited = true))
        val file = app.outgo.data.Backup.export(dao)
        val other = Room.inMemoryDatabaseBuilder<OutgoDb>().setDriver(BundledSQLiteDriver()).build()
        try {
            val sms = Alert("sms", "VM-HDFCBK-S", "Sent Rs.250.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY\nOn 26/12/26\nRef 634512987010\nNot You?\nCall 18002586161", T0)
            Intake(other.dao()).receive(sms)
            app.outgo.data.Backup.restore(other.dao(), app.outgo.data.Backup.parse(file))
            Intake(other.dao()).receive(sms)
            assertEquals("Dinner", other.dao().txns().first().single().merchant)
        } finally { other.close() }
    }

    // ---- what comes next ----

    @Test fun findsWhatRepeats() {
        val months = (0..4).map { today.plusMonths(-it).clampDay(5) }
        val list = months.mapIndexed { i, d -> txn("n$i", 649_00, "Netflix", d, cat = "subscriptions") } +
            months.mapIndexed { i, d -> txn("e$i", 1_800_00L + i * 90_00, "TSSPDCL", d.plusDays(i % 2), cat = "bills") } +
            (0..8).map { txn("s$it", 250_00, "Swiggy", today.plusDays(-7 * it), cat = "food") } +
            listOf(txn("x", 500_00, "Ravi", today), txn("y", 500_00, "Ravi", today.plusDays(-12)))
        val found = findHabits(list, emptyList(), emptySet(), today)
        assertEquals(setOf("Netflix", "TSSPDCL"), found.map { it.merchant }.toSet())
        assertEquals(LocalDate(2027, 1, 5) to Repeat.MONTHLY, found.first { it.merchant == "Netflix" }.let { it.next to it.repeat })
        assertTrue(findHabits(list, emptyList(), setOf("netflix", "tsspdcl"), today).isEmpty(), "told once, remembered")
        assertTrue(findHabits(list.filter { it.at.toDate() < LocalDate(2026, 11, 1) }, emptyList(), emptySet(), today).isEmpty(), "it stopped")
    }

    @Test fun aPaymentSettlesItsBill() {
        val b = Bill("b", "Netflix", 649_00, today.plusDays(2).noonMs(), Repeat.MONTHLY, 28)
        assertEquals("b", billPaidBy(txn("1", 649_00, "NETFLIX COM", today), listOf(b))?.id)
        assertEquals("b", billPaidBy(txn("1", 799_00, "Netflix", today), listOf(b))?.id, "a new price, close to the day")
        assertNull(billPaidBy(txn("1", 649_00, "Netflix", today.plusDays(-10)), listOf(b)), "too early")
        assertNull(billPaidBy(txn("1", 649_00, "Netmeds", today), listOf(b)))
        assertEquals(LocalDate(2027, 1, 28), b.paid(today.noonMs())!!.dueAt.toDate())
        assertEquals(LocalDate(2027, 3, 28), b.paid(LocalDate(2027, 3, 1).noonMs())!!.dueAt.toDate(), "months missed are not nagged about")
        runBlocking { dao.save(Bill("s", "Swiggy One", 250_00, T0 + 2 * DAY, Repeat.MONTHLY, 28, payee = "swiggy")) }
        val o = take("Sent Rs.250.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY\nOn 26/12/26\nRef 634512987010\nNot You?\nCall 18002586161")
        assertEquals("s", assertIs<Outcome.Asked>(o).paid?.id)
        assertTrue(runBlocking { dao.billList() }.single().dueAt > T0 + 20 * DAY)
    }

    @Test fun autopayBecomesABill() {
        val o = take("E-Mandate! Rs.649.00 will be deducted on 03/01/27, 09:00:00 For Netflix mandate UMN abc123def@hdfcbank Maintain Balance -HDFC Bank")
        val b = assertIs<Outcome.Autopay>(o, "$o").bill
        assertEquals(listOf<Any?>("Netflix", 649_00L, LocalDate(2027, 1, 3), true), listOf(b.name, b.amount, b.dueAt.toDate(), b.autopay))
        assertTrue(all().isEmpty(), "nothing is spent yet")
        take("E-Mandate! Rs.649.00 will be deducted on 03/01/27, 09:00:00 For Netflix mandate UMN abc123def@hdfcbank Maintain Balance -HDFC Bank", at = T0 + DAY)
        assertEquals(1, runBlocking { dao.billList() }.size)
    }

    // ---- months, budgets, observations ----

    @Test fun monthsThatStartOnPayday() {
        val p = periodOf(LocalDate(2026, 12, 26), 25)
        assertEquals(LocalDate(2026, 12, 25) to LocalDate(2027, 1, 24), p.start to p.end)
        assertEquals(LocalDate(2026, 11, 25), p.previous().start)
        assertEquals(p, p.previous().next())
        val end = periodOf(LocalDate(2027, 2, 10), 31)
        assertEquals(LocalDate(2027, 1, 31) to LocalDate(2027, 2, 27), end.start to end.end)
        assertEquals(LocalDate(2027, 2, 28), end.next().start)
        assertEquals(LocalDate(2026, 12, 1) to 31, periodOf(today).let { it.start to it.days })
        assertEquals("December", periodOf(today).name(today))
    }

    @Test fun safeToSpend() {
        val p = pace(listOf(txn("1", 10_000_00, "x", today)), 16_000_00, today, bills = 3_000_00)
        assertEquals(6_000_00L to 500_00L, p.left to p.perDay)
        assertEquals(0L, pace(listOf(txn("1", 10_000_00, "x", today)), 11_000_00, today, bills = 3_000_00).perDay)
        assertEquals(12_000_00, carriedBudget(10_000_00, 8_000_00))
        assertEquals(20_000_00, carriedBudget(10_000_00, 0))
        assertEquals(0, carriedBudget(10_000_00, 50_000_00))
        assertEquals(10_000_00, carriedBudget(10_000_00, null))
    }

    @Test fun budgetWarningsComeOnce() {
        val told = mutableMapOf<String, String>()
        val m = periodOf(LocalDate(2026, 12, 10))
        fun news(spent: Long, on: LocalDate) = budgetNews(mapOf("" to 10_000_00L), m, on, listOf(txn("1", spent, "x", LocalDate(2026, 12, 9)))) { told[it] }.onEach { told[it.category] = it.mark }.map { it.percent }
        assertEquals(emptyList(), news(7_900_00, LocalDate(2026, 12, 10)))
        assertEquals(listOf(82), news(8_200_00, LocalDate(2026, 12, 10)))
        assertEquals(emptyList(), news(8_300_00, LocalDate(2026, 12, 11)))
        assertEquals(listOf(100), news(10_000_00, LocalDate(2026, 12, 12)))
        assertEquals(emptyList(), news(12_000_00, LocalDate(2026, 12, 13)))
        told.clear()
        assertEquals(emptyList(), news(8_200_00, LocalDate(2026, 12, 28)), "80% spent with 90% of the month gone is fine")
    }

    @Test fun observations() {
        val list = (1..3).flatMap { m -> (1..5).map { d -> txn("$m-$d", 200_00, "Hotel", today.plusMonths(-m).clampDay(d * 4), cat = "food") } } +
            (1..4).map { txn("now$it", 200_00, "Hotel", LocalDate(2026, 12, it * 4), cat = "food") } + txn("big", 4_000_00, "Barbeque", LocalDate(2026, 12, 20), cat = "food")
        val tips = tipsFor(periodOf(today), today, list, null, emptyList())
        assertEquals("big", tips.filterIsInstance<Tip.Big>().single().txn.id)
        assertEquals("food", tips.filterIsInstance<Tip.Jump>().single().category)
        assertNotNull(tips.filterIsInstance<Tip.Heading>().single())
        assertTrue(tipsFor(periodOf(today), today, emptyList(), null, emptyList()).isEmpty())
        assertEquals(7, byWeekday(list, today).size)
    }

    // ---- finding ----

    @Test fun searchInPlainWords() {
        fun q(s: String) = readSearch(s, today, periodOf(today))
        assertEquals(listOf("swiggy"), q("Swiggy last month").words)
        assertEquals(LocalDate(2026, 11, 1) to LocalDate(2026, 11, 30), q("Swiggy last month").let { it.from to it.to })
        assertEquals(listOf<Any?>(500_00L, listOf("travel")), q("over 500 on travel").let { listOf(it.min, it.words) })
        assertEquals(50_00L, q("tea under ₹50").max)
        val t = txn("1", 250_00, "Swiggy", today).copy(note = "with Ravi #goa-trip")
        assertTrue(q("#goa-trip").matches(t, "Food", "HDFC") && q("ravi food").matches(t, "Food", "HDFC") && q("250").matches(t, "Food", "") && q("today").matches(t, "", ""))
        assertFalse(q("#goa").matches(t, "Food", "HDFC") || q("over 300").matches(t, "", "") || q("yesterday").matches(t, "", ""))
    }

    @Test fun severalAtOnce() {
        assertEquals(listOf("Tea" to 20_00L, "Auto" to 100_00L, "Lunch" to 1_250_50L), readSeveral("tea 20, auto 100 and lunch 1,250.50"))
        assertEquals(listOf("Milk" to 34_00L), readSeveral("₹34 for milk"))
        assertNull(readSeveral("tea 20, auto"))
    }

    @Test fun aLockedBackupOpensOnlyWithItsPassword() {
        val sealed = app.outgo.data.seal("{\"app\":\"outgo\"} ₹", "chai 42")
        assertTrue(app.outgo.data.Backup.isSealed(sealed) && "outgo\"" !in sealed)
        assertEquals("{\"app\":\"outgo\"} ₹", app.outgo.data.unseal(sealed, "chai 42"))
        assertNull(app.outgo.data.unseal(sealed, "chai 43"))
        assertNull(app.outgo.data.unseal(sealed.dropLast(6) + "AAAAAA", "chai 42"), "a changed file")
        assertNull(app.outgo.data.unseal("OUTGO-LOCKED-1", "chai 42"))
    }

    @Test fun whichClockToBelieve() {
        val h = 60 * MIN
        assertEquals(T0 - 3 * h, app.outgo.capture.believable(T0 - 3 * h, T0), "it came late")
        assertEquals(T0, app.outgo.capture.believable(T0 - 12 * h, T0), "the sender's clock is 12 hours off")
        assertEquals(T0, app.outgo.capture.believable(T0 + 5 * h, T0), "from the future")
        assertEquals(T0, app.outgo.capture.believable(0, T0))
    }

    // ---- what people saved with version 0.1.0 ----

    @Test fun aVersionOneFileOpensWithEverythingInIt() {
        val f = File.createTempFile("outgo", ".db").also { it.delete() }
        BundledSQLiteDriver().open(f.path).let { c ->
            V1.forEach { c.execSQL(it) }
            c.execSQL("INSERT INTO txn (id, amount, merchant, at, kind, status, category, channel, note, sources, autoAdded, edited, updatedAt) VALUES ('t', 25000, 'Swiggy', $T0, 'SPEND', 'CONFIRMED', 'food', 'UPI', '', 'sms', 0, 0, $T0)")
            c.execSQL("INSERT INTO bill (id, name, amount, dueAt, repeat, anchorDay, category, remindDaysBefore) VALUES ('b', 'Rent', 1400000, $T0, 'MONTHLY', 3, 'rent', 1)")
            c.execSQL("INSERT INTO merchant_rule (`key`, category, alwaysAdd) VALUES ('swiggy', 'food', 1)")
            c.execSQL("INSERT INTO account (id, name, kind, sort, archived) VALUES ('a', 'HDFC', 'BANK', 0, 0)")
            c.execSQL("PRAGMA user_version = 1")
            c.close()
        }
        val old = Room.databaseBuilder<OutgoDb>(f.path).addMigrations(*MIGRATIONS).setDriver(BundledSQLiteDriver()).build()
        try {
            runBlocking {
                val t = old.dao().txns().first().single()
                assertEquals(listOf<Any?>("Swiggy", 250_00L, 0L, null), listOf(t.merchant, t.amount, t.othersShare, t.hint))
                assertEquals(false, old.dao().billList().single().autopay)
                assertEquals(true to false, old.dao().rule("swiggy")!!.let { it.alwaysAdd to it.ignore })
                assertNull(old.dao().accountList().single().balance)
                old.dao().save(WordRule("w", "x"))
            }
        } finally { old.close(); f.delete() }
    }

    /** The tables exactly as version 0.1.0 made them. */
    private val V1 = listOf(
        "CREATE TABLE txn (id TEXT NOT NULL, amount INTEGER NOT NULL, merchant TEXT NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, status TEXT NOT NULL, category TEXT NOT NULL, accountId TEXT, channel TEXT NOT NULL, note TEXT NOT NULL, ref TEXT, bank TEXT, last4 TEXT, sources TEXT NOT NULL, autoAdded INTEGER NOT NULL, edited INTEGER NOT NULL, maybeSameAs TEXT, tripId TEXT, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))",
        "CREATE INDEX index_txn_at ON txn (at)", "CREATE INDEX index_txn_status ON txn (status)", "CREATE INDEX index_txn_ref ON txn (ref)",
        "CREATE TABLE account (id TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, bank TEXT, last4 TEXT, statementDay INTEGER, dueDay INTEGER, `limit` INTEGER, sort INTEGER NOT NULL, archived INTEGER NOT NULL, PRIMARY KEY(id))",
        "CREATE TABLE merchant_rule (`key` TEXT NOT NULL, category TEXT NOT NULL, name TEXT, alwaysAdd INTEGER NOT NULL, PRIMARY KEY(`key`))",
        "CREATE TABLE budget (category TEXT NOT NULL, amount INTEGER NOT NULL, PRIMARY KEY(category))",
        "CREATE TABLE category (id TEXT NOT NULL, label TEXT NOT NULL, icon TEXT NOT NULL, color INTEGER NOT NULL, PRIMARY KEY(id))",
        "CREATE TABLE bill (id TEXT NOT NULL, name TEXT NOT NULL, amount INTEGER NOT NULL, dueAt INTEGER NOT NULL, repeat TEXT NOT NULL, anchorDay INTEGER NOT NULL, category TEXT NOT NULL, accountId TEXT, remindDaysBefore INTEGER NOT NULL, lastPaidAt INTEGER, PRIMARY KEY(id))",
        "CREATE TABLE loan (id TEXT NOT NULL, person TEXT NOT NULL, direction TEXT NOT NULL, amount INTEGER NOT NULL, at INTEGER NOT NULL, dueAt INTEGER, note TEXT NOT NULL, phone TEXT, PRIMARY KEY(id))",
        "CREATE TABLE loan_payment (id TEXT NOT NULL, loanId TEXT NOT NULL, amount INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY(id))",
        "CREATE INDEX index_loan_payment_loanId ON loan_payment (loanId)",
        "CREATE TABLE card_payment (accountId TEXT NOT NULL, statementAt INTEGER NOT NULL, paidAt INTEGER NOT NULL, PRIMARY KEY(accountId, statementAt))",
        "CREATE TABLE read_sms (print INTEGER NOT NULL, PRIMARY KEY(print))",
        "CREATE TABLE setting (`key` TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(`key`))",
    )
}
