package app.outgo.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.outgo.capture.Matcher
import app.outgo.core.Due
import app.outgo.core.clampDay
import app.outgo.core.clock
import app.outgo.core.daysInMonth
import app.outgo.core.dueWords
import app.outgo.core.firstOfMonth
import app.outgo.core.friendly
import app.outgo.core.monthName
import app.outgo.core.pace
import app.outgo.core.plusMonths
import app.outgo.core.rupees
import app.outgo.core.short
import app.outgo.core.spent
import app.outgo.core.toDate
import app.outgo.core.toTime
import app.outgo.core.within
import app.outgo.data.Channel
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.Txn
import kotlinx.datetime.LocalDate
import kotlin.math.sqrt

/**
 * Answers, in this order, what someone opening the app mid-errand wants to know: how am I doing, is anything waiting for me,
 * what is about to be due, and did that last payment land.
 */
@Composable
fun HomeScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    var month by remember { mutableStateOf(today.firstOfMonth()) }
    var day by remember(month) { mutableStateOf<LocalDate?>(null) }
    val end = month.clampDay(31)
    val inMonth = remember(w, month) { w.confirmed.within(month, end) }
    val dues = remember(w, today) { w.dues(today, 35) }
    val list = day?.let { d -> inMonth.filter { it.at.toDate() == d } } ?: inMonth

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            Row(Modifier.padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MonthSwitch(month, today) { month = it }
                Spacer(Modifier.weight(1f))
                IconButton(if (w.on(Keys.HIDE_AMOUNTS)) Ico.EyeOff else Ico.Eye, if (w.on(Keys.HIDE_AMOUNTS)) "Show amounts" else "Hide amounts") { s.toggle(Keys.HIDE_AMOUNTS) }
                IconButton(Ico.Bell, "Inbox", badge = w.pending.size) { s.open(Route.Inbox) }
                IconButton(Ico.Settings, "Settings") { s.open(Route.Settings) }
            }
        }
        item { Headline(s, w, inMonth, month, today) }
        if (w.pending.isNotEmpty()) item {
            val t = w.pending.first()
            Column(Modifier.padding(20.dp, 6.dp, 20.dp, 10.dp)) {
                PendingCard(t, s, w)
                if (w.pending.size > 1) GlassButton("See ${w.pending.size - 1} more waiting", Modifier.fillMaxWidth().padding(top = 8.dp)) { s.open(Route.Inbox) }
            }
        }
        item { MonthRibbon(month, today, inMonth, dues, w, day) { day = if (day == it) null else it } }
        if (day == null && month == today.firstOfMonth()) dues.filter { it.on <= today.clampDay(31) || it.on <= LocalDate.fromEpochDays(today.toEpochDays() + 10) }.let { soon ->
            if (soon.isNotEmpty()) item { ComingUp(soon, s, today) }
        }
        if (s.access.nothing && s.platform.canReadAlerts) item {
            Row(Modifier.padding(20.dp, 8.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)).tap { s.open(Route.Settings) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ico.CircleAlert, null, tint = Ui.c.due)
                Column(Modifier.padding(start = 14.dp)) {
                    Txt("Payments aren't being caught", Ui.t.name)
                    Txt("Turn on SMS or app alerts in Settings.", Ui.t.small, Ui.c.soft)
                }
            }
        }
        if (list.isEmpty()) item {
            if (day != null) Txt("Nothing spent on ${day!!.friendly(today)}", Ui.t.body, Ui.c.soft, Modifier.padding(20.dp))
            else Empty(Ico.Wallet, "Nothing here yet", "Pay for something and it shows up here, or add one yourself.") { GlassButton("Add an expense", icon = Ico.Plus) { s.sheet = Sheet.Edit(null) } }
        }
        dayList(if (day == null && list.size > 60) list.take(60) else list, s, w, today)
        if (day == null && list.size > 60) item { GlassButton("See all ${list.size}", Modifier.padding(20.dp).fillMaxWidth()) { s.tab(Route.Activity) } }
    }
}

@Composable
fun MonthSwitch(month: LocalDate, today: LocalDate, onChange: (LocalDate) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(Ico.ChevronLeft, "Previous month") { onChange(month.plusMonths(-1)) }
    Txt(month.monthName + if (month.year != today.year) " ${month.year}" else "", Ui.t.heading, max = 1)
    if (month < today.firstOfMonth()) IconButton(Ico.ChevronRight, "Next month") { onChange(month.plusMonths(1)) }
}

@Composable
private fun Headline(s: OutgoState, w: World, inMonth: List<Txn>, month: LocalDate, today: LocalDate) {
    val now = month == today.firstOfMonth()
    val p = pace(inMonth, w.budgets[""], today)
    Column(Modifier.padding(20.dp, 6.dp, 20.dp, 14.dp).fillMaxWidth()) {
        Txt(money(p.spent), Ui.t.hero, max = 1)
        val left = p.left
        when {
            left == null -> Txt(
                if (now) "Set a monthly budget to see what's left" else "Spent in ${month.monthName}", Ui.t.body, Ui.c.soft,
                if (now) Modifier.clip(RoundedCornerShape(8.dp)).tap { s.sheet = Sheet.EditBudget }.padding(vertical = 8.dp) else Modifier.padding(vertical = 8.dp),
            )
            else -> Column(Modifier.clip(RoundedCornerShape(12.dp)).tap("Change budget") { s.sheet = Sheet.EditBudget }.padding(vertical = 8.dp)) {
                Row {
                    Txt(if (left >= 0) "${money(left)} left" else "${money(-left)} over budget", Ui.t.name, if (left >= 0) Ui.c.left else Ui.c.spend)
                    if (now && left > 0) Txt(", so about ${money((p.perDay ?: 0) / 100 * 100)} a day", Ui.t.body, Ui.c.soft)
                }
                Spacer(Modifier.height(10.dp))
                Meter(p.spent.toFloat() / (p.budget ?: 1).coerceAtLeast(1), if (left >= 0) Ui.c.left else Ui.c.spend)
            }
        }
    }
}

/**
 * The month as a skyline. Each day's height is what it cost, coloured by what it went on. Days to come are stubs, and a day with
 * a bill waiting carries an amber lamp. Heights grow with the square root, so one rent day doesn't flatten everything else.
 */
@Composable
private fun MonthRibbon(month: LocalDate, today: LocalDate, txns: List<Txn>, dues: List<Due>, w: World, picked: LocalDate?, onPick: (LocalDate) -> Unit) {
    val n = month.daysInMonth()
    val days = remember(txns, month) {
        val by = txns.groupBy { it.at.toDate().day }
        (1..n).map { d -> by[d].orEmpty().filter { it.spent > 0 }.groupBy { it.category }.mapValues { it.value.spent() }.toList().sortedByDescending { it.second } }
    }
    val top = days.maxOf { d -> d.sumOf { it.second } }.coerceAtLeast(1)
    val lamps = remember(dues, month) { dues.filter { it.on.firstOfMonth() == month }.map { it.on.day }.toSet() }
    val grow = remember(month) { Animatable(0f) }
    LaunchedEffect(month) { grow.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
    val c = Ui.c
    val colors = days.map { d -> d.map { Color(w.category(it.first).color) } }
    val say = "Spending by day. " + if (picked != null) "${picked.day} ${month.monthName} chosen." else "Highest day ${rupees(top)}."

    Column(Modifier.padding(horizontal = 20.dp)) {
        Canvas(Modifier.fillMaxWidth().height(if (days.all { it.isEmpty() }) 34.dp else 118.dp).semantics { contentDescription = say }.pointerInput(month) {
            detectTapGestures { p -> onPick(month.clampDay((p.x / size.width * n).toInt().coerceIn(0, n - 1) + 1)) }
        }) {
            val slot = size.width / n
            val bw = slot * 0.64f
            val room = size.height - 14.dp.toPx()
            val r = CornerRadius(bw / 2)
            for (i in 0 until n) {
                val d = month.clampDay(i + 1)
                val x = i * slot + (slot - bw) / 2
                val total = days[i].sumOf { it.second }
                val dim = if (picked != null && picked != d) 0.28f else 1f
                if (d == today && picked == null || picked == d) drawRoundRect(c.glassStrong, Offset(i * slot, 0f), Size(slot, size.height), CornerRadius(slot / 2))
                if (total == 0L) {
                    val h = bw
                    drawRoundRect(if (d > today) c.line else c.faint.copy(alpha = 0.45f), Offset(x, size.height - h - 3.dp.toPx()), Size(bw, h), r)
                } else {
                    val h = (sqrt(total.toFloat() / top) * room * grow.value).coerceAtLeast(bw)
                    // The two biggest categories of the day, blended: enough to see "food day" from "fuel day".
                    val a = colors[i][0]
                    val b = colors[i].getOrElse(1) { a }
                    drawRoundRect(Brush.verticalGradient(listOf(a, b.copy(alpha = 0.75f)), size.height - h, size.height), Offset(x, size.height - h - 3.dp.toPx()), Size(bw, h), r, alpha = dim)
                }
                if (i + 1 in lamps) drawCircle(c.due, 3.dp.toPx(), Offset(x + bw / 2, if (total == 0L) size.height - bw - 12.dp.toPx() else 5.dp.toPx()), alpha = dim)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
            Txt("1", Ui.t.small, Ui.c.faint)
            Txt(if (picked != null) picked.friendly(today) else if (month == today.firstOfMonth()) "Tap a day to look closer" else "", Ui.t.small, Ui.c.soft)
            Txt("$n", Ui.t.small, Ui.c.faint)
        }
    }
}

@Composable
private fun ComingUp(dues: List<Due>, s: OutgoState, today: LocalDate) = Column(Modifier.padding(top = 14.dp)) {
    SectionTitle("Coming up", Modifier.padding(horizontal = 20.dp), "All dues") { s.tab(Route.Dues) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), Arrangement.spacedBy(10.dp)) {
        dues.take(8).forEach { d ->
            val late = d.on < today
            Column(Modifier.defaultMinSize(minWidth = 150.dp).glass(RoundedCornerShape(20.dp)).tap { openDue(d, s) }.padding(16.dp, 13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(dueIcon(d), null, tint = Ui.c.soft, size = 17.dp)
                    Txt(d.title, Ui.t.label, Ui.c.soft, Modifier.padding(start = 7.dp), max = 1)
                }
                Txt(money(d.amount), Ui.t.amount.copy(fontSize = Ui.t.heading.fontSize), modifier = Modifier.padding(top = 6.dp))
                Txt(dueWords(d.on, today).replaceFirstChar { it.uppercase() }, Ui.t.small, if (late) Ui.c.spend else Ui.c.due)
            }
        }
    }
}

fun dueIcon(d: Due) = when (d.type) { Due.Type.BILL -> Ico.Receipt; Due.Type.CARD -> Ico.CreditCard; else -> Ico.HandCoins }
fun openDue(d: Due, s: OutgoState) {
    when (d.type) {
        Due.Type.CARD -> s.open(Route.Card(d.id))
        Due.Type.LENT, Due.Type.BORROWED -> s.open(Route.Person(d.title))
        Due.Type.BILL -> s.tab(Route.Dues)
    }
}

/** Payments under their days, straight on the backdrop: a card around each would only add noise. */
fun androidx.compose.foundation.lazy.LazyListScope.dayList(txns: List<Txn>, s: OutgoState, w: World, today: LocalDate) {
    txns.groupBy { it.at.toDate() }.forEach { (d, list) ->
        item(key = "day-$d") {
            SectionTitle(d.friendly(today), Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp), list.spent().takeIf { it != 0L }?.let { money(it) })
        }
        items(list, key = { it.id }) { TxnRow(it, w) { s.sheet = Sheet.Edit(it) } }
    }
}

fun channelName(c: Channel) = when (c) { Channel.UPI -> "UPI"; Channel.CARD -> "Card"; Channel.NETBANKING -> "Net banking"; Channel.CASH -> "Cash"; Channel.OTHER -> "Other" }

@Composable
fun TxnRow(t: Txn, w: World, onClick: () -> Unit) {
    val cat = w.category(t.category)
    val from = w.account(t.accountId)?.name ?: channelName(t.channel)
    val unnamed = t.merchant == Matcher.UNNAMED
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(20.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
        CategoryIcon(cat, icon = when {
            t.kind != Kind.TRANSFER -> null
            t.merchant == "Card bill" -> Ico.CreditCard
            t.channel == Channel.CASH -> Ico.Banknote
            else -> Ico.Repeat
        })
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Txt(if (unnamed) "Who was this?" else t.merchant, Ui.t.name, if (unnamed) Ui.c.due else Ui.c.text, max = 1)
            Txt(t.note.ifBlank { from }, Ui.t.small, Ui.c.soft, max = 1)
        }
        Column(horizontalAlignment = Alignment.End) {
            Txt(money(t.amount, if (t.kind == Kind.INCOME || t.kind == Kind.REFUND) "+" else ""), Ui.t.amount, when (t.kind) { Kind.SPEND -> Ui.c.text; Kind.TRANSFER -> Ui.c.faint; else -> Ui.c.left }, max = 1)
            Txt(if (t.kind == Kind.TRANSFER) "Not counted" else t.at.toTime().clock(), Ui.t.small, Ui.c.faint)
        }
    }
}

/** A payment the phone just heard about. One tap to keep it, one to say no, and a tap on the card to change anything first. */
@Composable
fun PendingCard(t: Txn, s: OutgoState, w: World, modifier: Modifier = Modifier) {
    val today = LocalToday.current
    val twin = t.maybeSameAs?.let { id -> w.txns.firstOrNull { it.id == id } }
    Column(modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), strong = true).tap("Change details") { s.sheet = Sheet.Edit(t) }.padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryIcon(w.category(t.category), 48.dp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Txt(if (t.merchant == Matcher.UNNAMED) "Who was this?" else t.merchant, Ui.t.heading, max = 1)
                Txt(w.category(t.category).label + ", " + (w.account(t.accountId)?.name ?: channelName(t.channel)), Ui.t.small, Ui.c.soft, max = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(money(t.amount), Ui.t.figure.copy(fontSize = Ui.t.title.fontSize), max = 1)
                Txt(t.at.toDate().let { if (it == today) t.at.toTime().clock() else it.short(today) }, Ui.t.small, Ui.c.faint)
            }
        }
        if (twin != null) {
            Txt("Is this the same payment as ${twin.merchant} at ${twin.at.toTime().clock()}?", Ui.t.body, Ui.c.due, Modifier.padding(top = 12.dp))
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                GlassButton("Two payments", Modifier.weight(1f)) { s.notSame(t) }
                MainButton("Same payment", Modifier.weight(1f)) { s.merge(t) }
            }
        } else Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            GlassButton("Not an expense", Modifier.weight(1f)) { s.dismiss(t) }
            MainButton("Add", Modifier.weight(1f)) { s.accept(t) }
        }
    }
}
