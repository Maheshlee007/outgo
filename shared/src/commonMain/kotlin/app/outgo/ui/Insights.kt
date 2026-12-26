package app.outgo.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.outgo.core.byCategory
import app.outgo.core.clampDay
import app.outgo.core.daysInMonth
import app.outgo.core.firstOfMonth
import app.outgo.core.monthName
import app.outgo.core.plusMonths
import app.outgo.core.rupeesShort
import app.outgo.core.spent
import app.outgo.core.within
import app.outgo.data.Keys
import app.outgo.data.Txn
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/** Where the month went, whether that is more than usual, and to whom. Tap a category to see its payments. */
@Composable
fun InsightsScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    var month by remember { mutableStateOf(today.firstOfMonth()) }
    var open by remember(month) { mutableStateOf<String?>(null) }
    val txns = remember(w, month) { w.confirmed.within(month, month.clampDay(31)) }
    val parts = remember(txns) { txns.byCategory() }
    val total = txns.spent()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            Row(Modifier.padding(start = 20.dp, end = if (month < today.firstOfMonth()) 8.dp else 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("Insights", Ui.t.title, modifier = Modifier.weight(1f))
                MonthSwitch(month, today) { month = it }
            }
        }
        if (parts.isEmpty()) { item { Empty(Ico.ChartPie, "Nothing spent in ${month.monthName}", "Spend something and see where it goes.") }; return@LazyColumn }
        item { Ring(parts, total, w, Modifier.padding(20.dp, 14.dp)) }
        item { Compare(month, today, total, w) }
        item { SectionTitle("Where it went", Modifier.padding(20.dp, 12.dp, 20.dp, 4.dp)) }
        parts.forEach { (id, sum) ->
            item(key = "cat-$id") {
                val c = w.category(id)
                val budget = w.budgets[id]
                Column(Modifier.fillMaxWidth().tap(if (open == id) "Hide payments" else "Show payments") { open = if (open == id) null else id }.padding(20.dp, 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryIcon(c)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Txt(c.label, Ui.t.name)
                            Meter(sum.toFloat() / (budget ?: total).coerceAtLeast(1), if (budget != null && sum > budget) Ui.c.spend else catColor(c), Modifier.padding(vertical = 5.dp), 6.dp)
                            if (budget != null) Txt(if (sum <= budget) "${money(budget - sum)} left of ${money(budget)}" else "${money(sum - budget)} over ${money(budget)}", Ui.t.small, if (sum <= budget) Ui.c.soft else Ui.c.spend)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Txt(money(sum), Ui.t.amount)
                            Txt("${(sum * 100 + total / 2) / total.coerceAtLeast(1)}%", Ui.t.small, Ui.c.faint)
                        }
                    }
                }
            }
            if (open == id) dayList(txns.filter { it.category == id }, s, w, today)
        }
        item { Months(month, w) { month = it } }
        item { TopShops(txns, s, w) }
    }
}

@Composable
private fun Ring(parts: List<Pair<String, Long>>, total: Long, w: World, modifier: Modifier) {
    val sweep = remember(parts) { Animatable(0f) }
    LaunchedEffect(parts) { sweep.animateTo(1f, tween(700)) }
    // Small slices blur into each other, so everything after the sixth is one.
    val shown = parts.take(6).map { Color(w.category(it.first).color) to it.second } + listOfNotNull(parts.drop(6).sumOf { it.second }.takeIf { it > 0 }?.let { Ui.c.faint to it })
    val whole = parts.sumOf { it.second }.coerceAtLeast(1).toFloat()
    val say = parts.take(3).joinToString { "${w.category(it.first).label} ${(it.second * 100 / whole).toInt()} percent" }
    Box(modifier.fillMaxWidth(), Alignment.Center) {
        val track = Ui.c.line
        Canvas(Modifier.size(236.dp).semantics { contentDescription = "Biggest categories: $say" }) {
            val width = 26.dp.toPx()
            val box = Size(size.width - width, size.height - width)
            val at = Offset(width / 2, width / 2)
            drawArc(track, 0f, 360f, false, at, box, style = Stroke(width))
            var from = -90f
            val gap = if (shown.size > 1) 15f else 0f // round ends reach past the slice
            shown.forEach { (c, v) ->
                val deg = v / whole * 360f * sweep.value
                if (deg > gap + 1) drawArc(c, from + gap / 2, deg - gap, false, at, box, style = Stroke(width * 0.86f, cap = StrokeCap.Round))
                else drawArc(c, from + deg * 0.12f, deg * 0.76f, false, at, box, style = Stroke(width * 0.86f))
                from += deg
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(money(total), Ui.t.figure, max = 1)
            w.category(parts[0].first).let { Txt("Mostly ${it.label.lowercase()}", Ui.t.label, Ui.c.soft) }
        }
    }
}

/** Compares with the same days of the month before: on the 5th, a whole last month says nothing. */
@Composable
private fun Compare(month: LocalDate, today: LocalDate, total: Long, w: World) {
    val prev = month.plusMonths(-1)
    val now = month == today.firstOfMonth()
    val before = w.confirmed.within(prev, if (now) prev.clampDay(today.day) else prev.clampDay(31)).spent()
    if (before <= 0) return
    val diff = total - before
    val soFar = if (now && today.day < today.daysInMonth()) " so far" else ""
    val same = abs(diff) * 100 < before * 3
    Row(Modifier.padding(20.dp, 4.dp).fillMaxWidth().glass().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(if (same) Ico.Same else if (diff > 0) Ico.TrendingUp else Ico.ArrowDownLeft, null, tint = if (same) Ui.c.info else if (diff > 0) Ui.c.spend else Ui.c.left)
        Txt(
            if (same) "About the same as ${prev.monthName}$soFar" else "${money(abs(diff))} ${if (diff > 0) "more" else "less"} than in ${prev.monthName}$soFar",
            Ui.t.name,
        )
    }
}

@Composable
private fun Months(month: LocalDate, w: World, onPick: (LocalDate) -> Unit) {
    val list = remember(w, month) { (5 downTo 0).map { back -> month.plusMonths(-back).let { it to w.confirmed.within(it, it.clampDay(31)).spent().coerceAtLeast(0) } } }
    if (list.count { it.second > 0 } < 2) return
    val top = list.maxOf { it.second }.coerceAtLeast(1)
    val hidden = w.on(Keys.HIDE_AMOUNTS)
    Column(Modifier.padding(20.dp, 18.dp, 20.dp, 0.dp)) {
        SectionTitle("Month by month")
        Row(Modifier.fillMaxWidth().height(170.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            list.forEach { (m, v) ->
                val on = m == month
                val color = if (on) Ui.c.spend else Ui.c.info.copy(alpha = 0.45f)
                Column(Modifier.weight(1f).tap("Show ${m.monthName}") { onPick(m) }, Arrangement.Bottom, Alignment.CenterHorizontally) {
                    Txt(if (hidden) "••" else rupeesShort(v), Ui.t.small, if (on) Ui.c.text else Ui.c.soft, max = 1)
                    Canvas(Modifier.padding(top = 4.dp).fillMaxWidth().height((112 * v.toFloat() / top).coerceAtLeast(6f).dp)) { drawRoundRect(color, cornerRadius = CornerRadius(12.dp.toPx())) }
                    Txt(m.monthName.take(3), Ui.t.small, if (on) Ui.c.text else Ui.c.faint, Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun TopShops(txns: List<Txn>, s: OutgoState, w: World) {
    val top = remember(txns) { txns.filter { it.spent > 0 }.groupBy { it.merchant }.map { (n, l) -> Triple(n, l.size, l.spent()) to l.first() }.sortedByDescending { it.first.third }.take(5) }
    if (top.size < 2) return
    Column(Modifier.padding(20.dp, 18.dp, 20.dp, 0.dp)) {
        SectionTitle("Paid most to")
        Group {
            top.forEachIndexed { i, (x, first) ->
                if (i > 0) Line()
                Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CategoryIcon(w.category(first.category), 36.dp)
                    Txt(x.first, Ui.t.name, modifier = Modifier.weight(1f).padding(horizontal = 12.dp), max = 1)
                    Column(horizontalAlignment = Alignment.End) {
                        Txt(money(x.third), Ui.t.amount)
                        Txt(if (x.second == 1) "once" else "${x.second} times", Ui.t.small, Ui.c.faint)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
