package app.outgo

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.outgo.capture.Alert
import app.outgo.capture.AlertReader
import app.outgo.capture.Intake
import app.outgo.capture.Matcher
import app.outgo.capture.Outcome
import app.outgo.capture.TextReader
import app.outgo.core.merchantKey
import app.outgo.data.AccountKind
import app.outgo.data.Backup
import app.outgo.data.Channel
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.MerchantRule
import app.outgo.data.OutgoDb
import app.outgo.data.Setting
import app.outgo.data.Status
import app.outgo.data.Txn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val T0 = 1_798_260_000_000L // 26 Dec 2026
private const val MIN = 60_000L

class CaptureTest {
    private val db = Room.inMemoryDatabaseBuilder<OutgoDb>().setDriver(BundledSQLiteDriver()).build()
    private val dao = db.dao()
    private val intake = Intake(dao)

    @AfterTest fun close() = db.close()

    private fun all() = runBlocking { dao.txns().first() }
    private fun take(a: Alert) = runBlocking { intake.receive(a) }

    private fun sms(text: String, at: Long = T0, from: String = "VM-HDFCBK-S") = Alert("sms", from, text, at)
    private fun mail(text: String, at: Long = T0) = Alert("email", "com.google.android.gm", "HDFC Bank InstaAlerts. $text", at)
    private fun app(text: String, at: Long = T0, pkg: String = "com.phonepe.app") = Alert("app:$pkg", pkg, text, at)

    private val hdfcSms = "Sent Rs.250.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY\nOn 26/12/26\nRef 634512987010\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808"
    private val hdfcMail = "Dear Customer, Rs.250.00 has been debited from account 1234 to VPA swiggy.rzp@hdfcbank SWIGGY on 26-12-26. Your UPI transaction reference number is 634512987010. If you did not authorize this transaction, please report it by calling 18002586161. Never share your OTP."

    @Test fun samples() {
        val bad = javaClass.getResource("/payment-samples.tsv")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
            val (amount, payee, text) = line.trimEnd('\r').split('\t', limit = 3)
            val got = TextReader.read(text, T0)
            val want = if (amount == "-") null else (amount.toBigDecimal() * 100.toBigDecimal()).toLong()
            val name = if (payee == "Payment") null else payee
            if (got?.amount == want && (want == null || got?.merchant?.let(::merchantKey) == name?.let(::merchantKey))) null else "$line\n   got ${got?.amount} ${got?.merchant}"
        }
        assertEquals(emptyList(), bad)
    }

    /** The banks this app was built for, each in the bank's own wording. */
    @Test fun myBanks() {
        data class Want(val from: String, val text: String, val amount: Long, val who: String?, val last4: String?, val credit: Boolean, val channel: Channel)
        val wants = listOf(
            Want("VM-HDFCBK-S", hdfcSms, 250_00, "Swiggy", "1234", false, Channel.UPI),
            Want("AD-HDFCBK-S", "Spent Rs.572.25 On HDFC Bank Card 0000 At ..GAME ON On 2026-11-22:08:26:20.Not You? To Block+Reissue Call 0000000000/SMS BLOCK CC 0000 to 0000000000", 572_25, "GAME ON", "0000", true, Channel.CARD),
            Want("AX-ICICIT-S", "ICICI Bank Savings Account XX123 is debited for Rs 60.00 on 01-Jan-30 at 12:07:21 for payment to TEST TIFFIN C from UPI App. UPI Ref. No.: 100000000001. Call 18002662 for dispute.", 60_00, "Test Tiffin C", null, false, Channel.UPI),
            Want("JM-ICICIT-S", "INR 500.00 spent using ICICI Bank Card XX5678 on 06-Sep-25 on Swiggy. Avl Limit: INR 1,50,000.00.", 500_00, "Swiggy", "5678", true, Channel.CARD),
            // A credit card used through UPI: from the card, by UPI.
            Want("CP-YESBNK-S", "INR 404.36 spent on YES BANK Card X3349 @UPI_C N S FUEL PORT 24-08-2025 06:17:25 pm. Avl Lmt INR 211,476.24. SMS BLKCC 3349 to 9840909000 if not you", 404_36, "C N S Fuel Port", "3349", true, Channel.UPI),
            Want("JX-UNIONB-S", "Union Bank of India A/c*1234 Dr Rs166.00 on 15-11-26 21:26 by MB 6600000000 SAMPLE STORE, Bal Rs137.57 Not U?Call 18002333/SMS BLOCK 1234 to 0000000000", 166_00, "Sample Store", "1234", false, Channel.UPI),
            Want("VK-CANBNK-S", "Dear Customer, Acct XXX123 Dr. INR 260.00 on 06/07/26 to SAMPLE MART; UPI: 123456789012; Bal INR 12,345.67.Not you? SMS BLOCKUPI to XXXXXXXXXX-CanaraBank", 260_00, "Sample Mart", null, false, Channel.UPI),
            // A shop's QR code id is not a name.
            Want("JD-KOTAKB-S", "Sent Rs.15.00 from Kotak Bank AC X1234 to paytmqr288005050101t74afkchmxjd@paytm on 14-10-25.UPI Ref 1234567890. Not you, https://kotak.com/KBANKT/Fraud", 15_00, null, "1234", false, Channel.UPI),
            Want("JM-SSFBNK-T", "Rs 553.00 spent on Stable Money Suryoday SFB CC 1111 on 20-10-2026 at 23:38:50. Avlb Rs 41628.18 Not you SMS BLOCK CC 1111 to 9000000000. Convert to EMI? visit: https://cc.suryoday.bank.in/emi-web SSFBNK-T", 553_00, null, "1111", true, Channel.CARD),
            Want("VM-DOPBNK-G", "Account No. XXXXXXXX5678 DEBIT with amount Rs. 2000.00 on 15-03-2026. Balance: Rs.18000.00. [D12345678]", 2000_00, null, "5678", false, Channel.UPI),
        )
        val bad = wants.mapNotNull { w ->
            val f = AlertReader.read(sms(w.text, from = w.from))
            val ok = f != null && f.kind == Kind.SPEND && f.amount == w.amount && f.merchant?.let(::merchantKey) == w.who?.let(::merchantKey) &&
                (w.last4 == null || f.last4 == w.last4) && f.creditCard == w.credit && f.channel == w.channel && f.bank != null
            if (ok) null else "$w\n   got $f"
        }
        assertEquals(emptyList(), bad)
    }

    @Test fun ignores() {
        assertNull(AlertReader.read(sms("Rs.500 debited from A/c XX1234 to Ravi", from = "+919876543210")), "a person can text anything")
        assertNull(AlertReader.read(sms("Rs.500 spent at Zudio, spend more and save", from = "VM-ZUDIO-P")), "adverts end in -P")
        assertNull(AlertReader.read(sms("Dear Customer, your OTP for login is 123456. Do not share with anyone. -Yes Bank", from = "CP-YESBNK-S")))
        assertNull(AlertReader.read(Alert("email", "com.google.android.gm", "Blinkit. Dear Arjun, you paid Rs.120 to Blinkit. Order #12345 is on its way", T0)), "no bank named")
        assertNull(AlertReader.read(mail("Dear Customer, your OTP for a transaction of Rs.500 on HDFC Bank Card XX1234 is 123456")))
    }

    @Test fun ownPocketsAreNotSpending() {
        assertEquals(Kind.TRANSFER, AlertReader.read(sms("Paid Rs.5,000 towards your HDFC Bank Credit Card payment from A/c XX1234", from = "VM-OTHERB-S"))?.kind)
        assertEquals("Cash withdrawal", AlertReader.read(sms("INR 2,000 withdrawn from account 9143 at SBI ATM MG Road on 03 Sep 2026.", from = "VM-OTHERB-S"))?.merchant)
        assertEquals(Kind.TRANSFER, AlertReader.read(app("Paid ₹12,000 to CRED"))?.kind)
    }

    @Test fun oneSmsOneEmailOneAppAlertIsOnePayment() {
        for ((n, order) in listOf(listOf(0, 1, 2), listOf(1, 0, 2), listOf(2, 1, 0), listOf(1, 2, 0), listOf(2, 0, 1), listOf(0, 2, 1)).withIndex()) {
            val t0 = T0 + n * 1440 * MIN
            val alerts = listOf(sms(hdfcSms, t0), mail(hdfcMail, t0 + 40_000), app("Paid ₹250 to Swiggy", t0 + 5_000))
            all().forEach { runBlocking { dao.deleteTxn(it.id) } }
            val outcomes = order.map { take(alerts[it]) }
            assertIs<Outcome.Asked>(outcomes[0], "$order: only the first alert may ask")
            assertTrue(outcomes.drop(1).all { it is Outcome.Joined }, "$order: $outcomes")
            val t = all().single()
            assertEquals(listOf<Any?>("Swiggy", "634512987010", 250_00L, "food"), listOf(t.merchant, t.ref, t.amount, t.category), "$order")
            assertEquals(3, t.sources.split(',').size)
        }
    }

    @Test fun lateEmailStaysQuiet() {
        take(sms(hdfcSms))
        // Even when you already said it is not an expense.
        val t = all().single()
        runBlocking { dao.save(t.copy(status = Status.DISMISSED)) }
        assertIs<Outcome.Joined>(take(mail(hdfcMail, T0 + 5 * 60 * MIN)))
        // The mail app posts it again when the next mail arrives.
        assertIs<Outcome.Ignored>(take(mail(hdfcMail, T0 + 5 * 60 * MIN)))
        assertEquals(Status.DISMISSED, all().single().status)
    }

    @Test fun twoRealPaymentsStayTwo() {
        // Two teas at one stall, minutes apart, each with its own reference number.
        take(sms("Sent Rs.20.00 From HDFC Bank A/C *1234 To TEA STALL On 26/12/26 Ref 634512987001"))
        take(sms("Sent Rs.20.00 From HDFC Bank A/C *1234 To TEA STALL On 26/12/26 Ref 634512987002", T0 + 4 * MIN))
        // The same from an app that gives no reference.
        take(app("Paid ₹35 to Tea Stall", T0))
        take(app("Paid ₹35 to Tea Stall", T0 + 10 * MIN))
        // One amount from two accounts.
        take(sms("Sent Rs.99.00 From HDFC Bank A/C *1234 To RAVI On 26/12/26 Ref 634512987003"))
        take(sms("Sent Rs.99.00 from Kotak Bank AC X5678 to ravi@ybl on 26-12-26.UPI Ref 634512987004.", from = "JD-KOTAKB-S"))
        assertEquals(6, all().size)
        assertTrue(all().none { it.maybeSameAs != null })
    }

    @Test fun repostedNotificationIsOnePayment() {
        take(app("Paid ₹35 to Tea Stall"))
        assertIs<Outcome.Joined>(take(app("Paid ₹35 to Tea Stall", T0 + 30_000)))
    }

    @Test fun asksWhenItCannotTell() {
        runBlocking { dao.save(Setting(Keys.AUTO_ADD, "1")) }
        take(app("Paid ₹500 to Lakshmi Stores"))
        val o = take(app("Paid ₹500 to Ravi Kumar", T0 + 2 * MIN, "com.google.android.apps.nbu.paisa.user"))
        // Two apps, two names, one amount: never added on its own, even when set to add automatically.
        assertIs<Outcome.Asked>(o)
        assertEquals(all().first { it.merchant == "Lakshmi Stores" }.id, o.txn.maybeSameAs)
    }

    @Test fun typedInByHandThenConfirmedByTheBank() {
        runBlocking { dao.save(Txn("mine", 250_00, "Swiggy dinner", T0 - 3 * MIN, category = "food", edited = true)) }
        assertIs<Outcome.Joined>(take(sms(hdfcSms)))
        val t = all().single()
        assertEquals("Swiggy dinner", t.merchant, "your words stay")
        assertEquals("634512987010", t.ref)
        assertNotNull(t.accountId)
    }

    @Test fun askOrAdd() {
        assertEquals(Status.PENDING, assertIs<Outcome.Asked>(take(sms(hdfcSms))).txn.status)
        runBlocking { dao.save(MerchantRule(merchantKey("Swiggy"), "cafe", alwaysAdd = true)) }
        val t = assertIs<Outcome.Added>(take(app("Paid ₹90 to Swiggy", T0 + 60 * MIN))).txn
        assertEquals(Status.CONFIRMED to "cafe", t.status to t.category)
        runBlocking { dao.save(Setting(Keys.AUTO_ADD, "1")) }
        assertIs<Outcome.Added>(take(app("Paid ₹70 to Someone New", T0 + 90 * MIN)))
    }

    @Test fun accountsSetThemselvesUp() {
        take(sms("INR 500.00 spent using ICICI Bank Card XX5678 on 06-Sep-25 on Swiggy. Avl Limit: INR 1,50,000.00.", from = "JM-ICICIT-S"))
        take(sms("INR 700.00 spent using ICICI Bank Card XX5678 on 07-Sep-25 on Zudio. Avl Limit: INR 1,50,000.00.", T0 + MIN, "JM-ICICIT-S"))
        val a = runBlocking { dao.accountList() }.single()
        assertEquals(AccountKind.CREDIT_CARD to "5678", a.kind to a.last4)
        assertTrue(all().all { it.accountId == a.id })
    }

    @Test fun readingTheInboxAgainFindsNothingNew() {
        // No reference number and no name: only the message itself can tell.
        val m = sms("Rs.1000.00 debited from your Kotak Bank AC X4444 on 15-10-25. Avl Bal Rs.10000.00", from = "JD-KOTAKB-S")
        assertIs<Outcome.Asked>(take(m))
        assertIs<Outcome.Ignored>(take(m))
        assertIs<Outcome.Asked>(take(m.copy(at = T0 + 30 * MIN, stamp = T0 + 30 * MIN)))
        assertEquals(2, all().size)
    }

    @Test fun incomeOnlyWhenAsked() {
        val credit = sms("Received Rs.250.00 in your Kotak Bank AC X3333 from john.doe@oksbi on 14-10-25.UPI Ref 222222222222.", from = "JD-KOTAKB-S")
        assertIs<Outcome.Ignored>(take(credit))
        runBlocking { dao.save(Setting(Keys.TRACK_INCOME, "1")) }
        assertEquals(Kind.INCOME, assertIs<Outcome.Asked>(take(credit)).txn.kind)
    }

    @Test fun backupComesBackWhole() = runBlocking {
        take(sms(hdfcSms))
        val before = all()
        val file = Backup.export(dao)
        before.forEach { dao.deleteTxn(it.id) }
        repeat(2) { Backup.restore(dao, Backup.parse(file)) }
        assertEquals(before, all())
    }

    @Test fun splitTripImport() = runBlocking {
        val file = """{"app":"splittrip","version":4,"exportedAt":1,"profile":null,"groups":[],
            "personalExpenses":[{"id":"e1","description":"Zepto","amount":249.5,"currency":"INR","category":"misc","paymentMethod":"upi","date":$T0,"monthKey":"2026-12","createdAt":1,"updatedAt":1},
              {"id":"e2","description":"HDFC card","amount":9000,"currency":"INR","category":"cc_paid","paymentMethod":"netbanking","date":$T0,"monthKey":"2026-12","createdAt":1,"updatedAt":1}],
            "personalBudgets":[{"monthKey":"2026-11","amount":100,"currency":"INR"},{"monthKey":"2026-12","amount":30000,"currency":"INR"}],
            "lendings":[{"id":"l1","personName":"Ravi","amount":2000,"currency":"INR","direction":"owed_to_me","date":$T0,"status":"partial","partialAmount":500,"createdAt":1}]}"""
        Backup.restore(dao, Backup.parse(file))
        val (card, zepto) = all().sortedBy { it.merchant }
        assertEquals(listOf(249_50L, "groceries", Channel.UPI), listOf(zepto.amount, zepto.category, zepto.channel))
        assertEquals(Kind.TRANSFER, card.kind)
        assertEquals(30_000_00L, dao.budgets().first().single().amount)
        assertEquals(500_00L, dao.loanPaymentList().single().amount)
        assertTrue(runCatching { Backup.parse("""{"app":"else"}""") }.isFailure)
    }

    @Test fun csvCannotRunFormulas() {
        val csv = Backup.csv(listOf(Txn("1", 100, "=HYPERLINK(1)", T0, note = "a, \"b\"")), emptyList()) { it }
        assertTrue("'=HYPERLINK(1)" in csv && "\"a, \"\"b\"\"\"" in csv)
    }
}
