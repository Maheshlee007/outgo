package app.outgo.core

import app.outgo.data.Kind
import app.outgo.data.Txn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

/** One sentence worth knowing about a month. The words are in ui/Insights.kt. Limits from PennyWise's InsightRules.kt and JustMoney's anomaly.ts. */
sealed interface Tip {
    /** Where the month ends if it goes on like this. */
    data class Heading(val total: Long, val budget: Long?) : Tip
    /** A category well above its usual. */
    data class Jump(val category: String, val now: Long, val usual: Long) : Tip
    /** One payment far above what you normally pay in that category. */
    data class Big(val txn: Txn, val usual: Long) : Tip
    data class CardUse(val name: String, val percent: Int) : Tip
    data class Kept(val percent: Int) : Tip
    data class QuietDays(val days: Int) : Tip
}

fun tipsFor(month: Period, today: LocalDate, all: List<Txn>, budget: Long?, cards: List<CardStatus>): List<Tip> = buildList {
    val now = all.within(month)
    val open = today in month
    val gone = if (open) (today.toEpochDays() - month.start.toEpochDays()).toInt() + 1 else month.days
    val spent = now.spent()
    if (open && gone in 7 until month.days && spent > 0) {
        // Rent on the 3rd must not be multiplied by ten, so only everyday spending is carried on.
        val typical = median(now.filter { it.spent > 0 }.map { it.spent })
        val everyday = now.filter { it.spent in 1..maxOf(typical * 8, 1_000_00) }.spent()
        add(Tip.Heading(spent + everyday * (month.days - gone) / gone, budget))
    }
    // The same days of the three months before, so that the 5th is compared with the 5th.
    val before = generateSequence(month.previousUntil(today)) { p -> p.previous().let { if (open) it.copy(end = minOf(it.end, it.start.plusDays(gone - 1))) else it } }.take(3)
        .map { all.within(it) }.filter { it.isNotEmpty() }.toList()
    if (before.size >= 2) now.byCategory().map { (c, v) -> Tip.Jump(c, v, before.sumOf { m -> m.filter { it.category == c }.spent() } / before.size) }
        .filter { it.usual > 0 && it.now * 2 >= it.usual * 3 && (it.now - it.usual) * 20 >= spent }.maxByOrNull { it.now - it.usual }?.let { add(it) }
    now.filter { it.spent > 0 }.mapNotNull { t ->
        val usual = all.filter { it.category == t.category && it.id != t.id && it.spent > 0 && it.at < t.at }.map { it.spent }.takeIf { it.size >= 5 }?.let(::median)
        if (usual != null && t.spent >= usual * 3 && t.spent - usual >= 500_00) Tip.Big(t, usual) else null
    }.maxByOrNull { it.txn.spent - it.usual }?.let { add(it) }
    if (open) cards.forEach { c -> c.account.limit?.takeIf { it > 0 }?.let { l -> (c.used * 100 / l).toInt().takeIf { it >= 50 }?.let { add(Tip.CardUse(c.account.name, it)) } } }
    val came = now.filter { it.kind == Kind.INCOME }.sumOf { it.amount }
    if (came > 0) add(Tip.Kept(((came - spent) * 100 / came).toInt()))
    val busy = now.filter { it.spent > 0 }.map { it.at.toDate() }.toSet()
    (0 until gone).count { month.start.plusDays(it) !in busy }.takeIf { it >= 2 && busy.isNotEmpty() }?.let { add(Tip.QuietDays(it)) }
}

fun median(v: List<Long>): Long = v.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }

/** What an average Monday to Sunday costs, over the last [weeks] whole weeks. */
fun byWeekday(txns: List<Txn>, today: LocalDate, weeks: Int = 8): List<Long> {
    val list = txns.within(today.plusDays(-7 * weeks), today.plusDays(-1)).filter { it.category != "rent" }
    // ponytail: rent is left out by name, or the 3rd's weekday would tower. Leave out any bill once bills and payments are linked.
    val first = list.minOfOrNull { it.at.toDate() } ?: return List(7) { 0 }
    val seen = ((today.toEpochDays() - first.toEpochDays() + 6) / 7).coerceIn(1, weeks.toLong())
    return (1..7).map { d -> list.filter { it.at.toDate().dayOfWeek.isoDayNumber == d }.spent().coerceAtLeast(0) / seen }
}

/** A budget line crossed: 80 or 100 percent. [mark] is stored, so each is said once a month. */
data class BudgetNews(val category: String, val percent: Int, val over: Boolean, val mark: String)

/** At 80% only when the month is less than 80% gone: near its end that is not news. Rule from PennyWise's MoneyAlertRules.kt. */
fun budgetNews(budgets: Map<String, Long>, month: Period, today: LocalDate, txns: List<Txn>, told: (String) -> String?): List<BudgetNews> {
    val now = txns.within(month)
    val gone = (today.toEpochDays() - month.start.toEpochDays() + 1) * 100 / month.days
    return budgets.mapNotNull { (cat, limit) ->
        if (limit <= 0) return@mapNotNull null
        val percent = ((if (cat.isEmpty()) now else now.filter { it.category == cat }).spent() * 100 / limit).toInt()
        val step = if (percent >= 100) 100 else if (percent >= 80 && gone < 80) 80 else return@mapNotNull null
        val before = told(cat)?.split('/')?.takeIf { it[0] == month.start.toString() }?.getOrNull(1)?.toIntOrNull() ?: 0
        if (step <= before) null else BudgetNews(cat, percent, step == 100, "${month.start}/$step")
    }
}
