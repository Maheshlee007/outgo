package app.outgo

import app.outgo.core.cardCycle
import app.outgo.core.guessCategory
import app.outgo.core.merchantKey
import app.outgo.core.nextDue
import app.outgo.core.parsePaise
import app.outgo.core.rupees
import app.outgo.core.rupeesShort
import app.outgo.data.Repeat
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class CoreTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun money() {
        assertEquals("₹0", rupees(0))
        assertEquals("₹950", rupees(95_000))
        assertEquals("₹1,000", rupees(1_00_000))
        assertEquals("₹12,34,567.50", rupees(12_34_567_50))
        assertEquals("−₹99.05", rupees(-99_05))
        assertEquals(listOf("₹950", "₹12.4k", "₹1L", "₹3.2L", "₹1.1Cr"), listOf(950_00L, 12_400_00L, 99_990_00L, 3_20_000_00L, 1_10_00_000_00L).map(::rupeesShort))
        assertEquals(listOf(1_250_50L, 5_00L, 50L, null, null, null, null), listOf("₹1,250.5", "5", ".5", "0", "", "1.234", "12a").map(::parsePaise))
    }

    @Test fun cardCycles() {
        // Statement on the 15th, bill due on the 5th.
        cardCycle(15, 5, d("2026-12-26")).let {
            assertEquals(listOf(d("2026-12-16"), d("2027-01-15"), d("2027-02-05")), listOf(it.start, it.statement, it.due))
        }
        // Bought on the statement day itself: still on that bill.
        assertEquals(d("2026-12-15"), cardCycle(15, 5, d("2026-12-15")).statement)
        assertEquals(d("2027-01-15"), cardCycle(15, 5, d("2026-12-16")).statement)
        // Due later in the same month as the statement.
        assertEquals(d("2026-12-25"), cardCycle(5, 25, d("2026-12-01")).due)
        // The 31st in short months.
        cardCycle(31, 20, d("2027-02-10")).let {
            assertEquals(listOf(d("2027-02-01"), d("2027-02-28"), d("2027-03-20")), listOf(it.start, it.statement, it.due))
        }
        // No day is ever in two cycles or in none.
        var day = d("2026-01-01")
        repeat(800) {
            for (s in listOf(1, 15, 28, 30, 31)) check(day in cardCycle(s, 10, day)) { "$day with statement day $s" }
            day = LocalDate.fromEpochDays(day.toEpochDays() + 1)
        }
    }

    @Test fun repeatingBills() {
        assertEquals(d("2027-02-28"), nextDue(d("2027-01-31"), Repeat.MONTHLY, 31))
        assertEquals(d("2027-03-31"), nextDue(d("2027-02-28"), Repeat.MONTHLY, 31))
        assertEquals(d("2027-02-28"), nextDue(d("2026-02-28"), Repeat.YEARLY, 28))
        assertEquals(d("2027-01-02"), nextDue(d("2026-12-26"), Repeat.WEEKLY, 26))
        assertEquals(null, nextDue(d("2026-12-26"), Repeat.ONCE, 26))
    }

    @Test fun categories() {
        val want = mapOf(
            "Swiggy Instamart" to "groceries", "SWIGGY LIMITED" to "food", "swiggy@axb" to "food", "JioMart" to "groceries", "Jio Prepaid" to "bills",
            "Tea Stall" to "cafe", "CITY CAFE" to "cafe", "Chaitanya Rao" to "other", "Uber India Systems" to "transport", "Apollo Pharmacy" to "health", "Ravi Kumar" to "other",
            "Republic Traders" to "other", "HP Petrol Pump" to "fuel", "AMAZON" to "shopping", "Netflix Entertainment Ser" to "subscriptions",
        )
        assertEquals(want, want.mapValues { guessCategory(it.key) })
        assertEquals(merchantKey("swiggy@axb"), merchantKey("SWIGGY LIMITED"))
    }
}
