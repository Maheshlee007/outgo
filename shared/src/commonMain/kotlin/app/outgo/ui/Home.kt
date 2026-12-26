package app.outgo.ui

import app.outgo.data.Status
import app.outgo.data.Hint
import app.outgo.core.Period
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.background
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
    var month by remember(w.startDay) { mutableStateOf(w.month(today)) }
    var day by remember(month) { mutableStateOf<LocalDate?>(null) }
    val inMonth = remember(w, month) { w.confirmed.within(month) }
    val dues = remember(w, today) { w.dues(today, 35) }
    val list = day?.let { d -> inMonth.filter { it.at.toDate() == d } } ?: inMonth

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            Row(Modifier.padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MonthSwitch(month, today) { month = it }
                Spacer(Modifier.weight(1f))
                IconButton(if (w.on(Keys.HIDE_AMOUNTS)) Ico.EyeOff else Ico.Eye, if (w.on(Keys.HIDE_AMOUNTS)) "Show amounts" else "Hide amounts") { s.toggle(Keys.HIDE_AMOUNTS) }
                IconButton(Ico.Bell, "Inbox", badge = w.pending.size + w.checks.size) { s.open(Route.Inbox) }
                IconButton(Ico.Settings, "Settings") { s.open(Route.Settings) }
            }
        }
        item { Headline(s, w, inMonth, month, today, if (today in month) dues.filter { it.type == Due.Type.BILL && it.on <= month.end }.sumOf { it.amount } else 0) }
        if (w.pending.isNotEmpty()) item {
            val t = w.pending.first()
            Column(Modifier.padding(20.dp, 6.dp, 20.dp, 10.dp)) {
                PendingCard(t, s, w)
                if (w.pending.size > 1) GlassButton("See ${w.pending.size - 1} more waiting", Modifier.fillMaxWidth().padding(top = 8.dp)) { s.open(Route.Inbox) }
            }
        }
        item { MonthRibbon(month, today, inMonth, dues, w, day) { day = if (day == it) null else it } }
        if (day == null && today in month) dues.filter { it.on <= month.end || it.on <= LocalDate.fromEpochDays(today.toEpochDays() + 10) }.let { soon ->
            if (soon.isNotEmpty()) item { ComingUp(soon, s, today) }
        }
        val wrong = if (s.platform.canReadAlerts) trouble(s.access) else null
        if (wrong != null) item {
            Row(Modifier.padding(20.dp, 8.dp).fillMaxWidth().glass(RoundedCornerShape(20.dp)).tap { s.open(Route.Settings) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ico.CircleAlert, null, tint = Ui.c.due)
                Column(Modifier.padding(start = 14.dp)) {
                    Txt(wrong.first, Ui.t.name)
                    Txt(wrong.second, Ui.t.small, Ui.c.soft)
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
fun MonthSwitch(month: Period, today: LocalDate, onChange: (Period) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(Ico.ChevronLeft, "Previous month") { onChange(month.previous()) }
    Txt(month.name(today), Ui.t.heading, max = 1)
    if (month.end < today) IconButton(Ico.ChevronRight, "Next month") { onChange(month.next()) }
}

@Composable
private fun Headline(s: OutgoState, w: World, inMonth: List<Txn>, month: Period, today: LocalDate, bills: Long) {
    val now = today in month
    val p = pace(inMonth, w.budget("", month), today, month, bills)
    Column(Modifier.padding(20.dp, 6.dp, 20.dp, 14.dp).fillMaxWidth()) {
        Txt(money(p.spent), Ui.t.hero, max = 1)
        val left = p.left
        // The bills alone will use up what is left. "₹0 a day" would be true and no help.
        val tight = now && left != null && left > 0 && bills > left
        when {
            left == null -> Txt(
                if (now) "Set a monthly budget to see what's left" else "Spent in ${month.name(today)}", Ui.t.body, Ui.c.soft,
                if (now) Modifier.clip(RoundedCornerShape(8.dp)).tap { s.sheet = Sheet.EditBudget }.padding(vertical = 8.dp) else Modifier.padding(vertical = 8.dp),
            )
            else -> Column(Modifier.clip(RoundedCornerShape(12.dp)).tap("Change budget") { s.sheet = Sheet.EditBudget }.padding(vertical = 8.dp)) {
                Row {
                    Txt(if (left >= 0) "${money(left)} left" else "${money(-left)} over budget", Ui.t.name, if (left >= 0) Ui.c.left else Ui.c.spend)
                    if (tight) Txt(", but ${money(bills)} of bills to come", Ui.t.body, Ui.c.due)
                    else if (now && left > 0) Txt(", so about ${money((p.perDay ?: 0) / 100 * 100)} a day", Ui.t.body, Ui.c.soft)
                }
                if (now && left > 0 && bills > 0 && !tight) Txt("with ${money(bills)} set aside for bills", Ui.t.small, Ui.c.soft)
                Spacer(Modifier.height(10.dp))
                Meter(p.spent.toFloat() / (p.budget ?: 1).coerceAtLeast(1), if (left < 0) Ui.c.spend else if (tight) Ui.c.due else Ui.c.left)
            }
        }
    }
}

/**
 * The month as a skyline. Each day's height is what it cost, coloured by what it went on. Days to come are stubs, and a day with
 * a bill waiting carries an amber lamp. Heights grow with the square root, so one rent day doesn't flatten everything else.
 */
@Composable
private fun MonthRibbon(month: Period, today: LocalDate, txns: List<Txn>, dues: List<Due>, w: World, picked: LocalDate?, onPick: (LocalDate) -> Unit) {
    val n = month.days
    val days = remember(txns, month) {
        val by = txns.groupBy { it.at.toDate() }
        (1..n).map { d -> by[month.day(d)].orEmpty().filter { it.spent > 0 }.groupBy { it.category }.mapValues { it.value.spent() }.toList().sortedByDescending { it.second } }
    }
    val top = days.maxOf { d -> d.sumOf { it.second } }.coerceAtLeast(1)
    val lamps = remember(dues, month) { dues.map { it.on }.filter { it in month }.toSet() }
    val grow = remember(month) { Animatable(0f) }
    LaunchedEffect(month) { grow.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
    val c = Ui.c
    val colors = days.map { d -> d.map { Color(w.category(it.first).color) } }
    val say = "Spending by day. " + if (picked != null) "${picked.short()} chosen." else "Highest day ${rupees(top)}."

    Column(Modifier.padding(horizontal = 20.dp)) {
        Canvas(Modifier.fillMaxWidth().height(if (days.all { it.isEmpty() }) 34.dp else 118.dp).semantics { contentDescription = say }.pointerInput(month) {
            detectTapGestures { p -> onPick(month.day((p.x / size.width * n).toInt().coerceIn(0, n - 1) + 1)) }
        }) {
            val slot = size.width / n
            val bw = slot * 0.64f
            val room = size.height - 14.dp.toPx()
            val r = CornerRadius(bw / 2)
            for (i in 0 until n) {
                val d = month.day(i + 1)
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
                if (d in lamps) drawCircle(c.due, 3.dp.toPx(), Offset(x + bw / 2, if (total == 0L) size.height - bw - 12.dp.toPx() else 5.dp.toPx()), alpha = dim)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
            Txt("${month.start.day}", Ui.t.small, Ui.c.faint)
            Txt(if (picked != null) picked.friendly(today) else if (today in month) "Tap a day to look closer" else "", Ui.t.small, Ui.c.soft)
            Txt("${month.end.day}", Ui.t.small, Ui.c.faint)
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
        Due.Type.BILL -> { s.duesTab = 1; s.tab(Route.Dues) }
    }
}

/** Payments under their days, straight on the backdrop: a card around each would only add noise. */
fun androidx.compose.foundation.lazy.LazyListScope.dayList(
    txns: List<Txn>, s: OutgoState, w: World, today: LocalDate, picked: Set<String>? = null, onHold: ((Txn) -> Unit)? = null,
    onTap: (Txn) -> Unit = { s.sheet = Sheet.Edit(it) },
) {
    txns.groupBy { it.at.toDate() }.forEach { (d, list) ->
        item(key = "day-$d") {
            SectionTitle(d.friendly(today), Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp), list.spent().takeIf { it != 0L }?.let { money(it) })
        }
        items(list, key = { it.id }) { t -> TxnRow(t, w, picked?.let { t.id in it }, onHold?.let { hold -> { hold(t) } }) { onTap(t) } }
    }
}

fun channelName(c: Channel) = when (c) { Channel.UPI -> "UPI"; Channel.CARD -> "Card"; Channel.NETBANKING -> "Net banking"; Channel.CASH -> "Cash"; Channel.OTHER -> "Other" }

@Composable
fun TxnRow(t: Txn, w: World, picked: Boolean? = null, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val cat = w.category(t.category)
    val from = w.account(t.accountId)?.name ?: channelName(t.channel)
    val unnamed = t.merchant == Matcher.UNNAMED
    Row(
        Modifier.fillMaxWidth().background(if (picked == true) Ui.c.info.copy(alpha = 0.18f) else Color.Transparent).tap(onHold = onHold, onClick = onClick)
            .semantics { if (picked != null) selected = picked }.padding(20.dp, 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryIcon(cat, icon = when {
            picked == true -> Ico.Check
            t.kind != Kind.TRANSFER -> null
            t.merchant == "Card bill" -> Ico.CreditCard
            t.channel == Channel.CASH -> Ico.Banknote
            else -> Ico.Repeat
        })
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Txt(if (unnamed) "Who was this?" else t.merchant, Ui.t.name, if (unnamed) Ui.c.due else Ui.c.text, max = 1)
            Txt(
                when { t.hint == Hint.DOUBLE -> "Charged twice?"; t.hint == Hint.OWN -> "Your own money?"; t.othersShare > 0 -> "Your share of ${money(t.amount)}"; else -> t.note.ifBlank { from } },
                Ui.t.small, if (t.hint == Hint.DOUBLE || t.hint == Hint.OWN) Ui.c.due else Ui.c.soft, max = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Txt(money(if (t.othersShare > 0) t.spent else t.amount, if (t.kind == Kind.INCOME || t.kind == Kind.REFUND) "+" else ""), Ui.t.amount, when (t.kind) { Kind.SPEND -> Ui.c.text; Kind.TRANSFER -> Ui.c.faint; else -> Ui.c.left }, max = 1)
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
                Txt(if (t.hint == Hint.GAP) "Something is missing" else if (t.merchant == Matcher.UNNAMED) "Who was this?" else t.merchant, Ui.t.heading, max = 1)
                Txt((if (t.kind == Kind.SPEND && t.hint != Hint.GAP) w.category(t.category).label + ", " else "") + (w.account(t.accountId)?.name ?: channelName(t.channel)), Ui.t.small, Ui.c.soft, max = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(if (t.amount == 0L) t.abroad.orEmpty() else money(t.amount), Ui.t.figure.copy(fontSize = Ui.t.title.fontSize), max = 1)
                Txt(t.at.toDate().let { if (it == today) t.at.toTime().clock() else it.short(today) }, Ui.t.small, Ui.c.faint)
            }
        }
        if (twin != null) {
            Txt("Is this the same payment as ${twin.merchant} at ${twin.at.toTime().clock()}?", Ui.t.body, Ui.c.due, Modifier.padding(top = 12.dp))
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                GlassButton("Two payments", Modifier.weight(1f)) { s.notSame(t) }
                MainButton("Same payment", Modifier.weight(1f)) { s.merge(t) }
            }
        } else {
            val q = question(t, w)
            if (q != null) Txt(q, Ui.t.body, Ui.c.due, Modifier.padding(top = 12.dp))
            Row(Modifier.padding(top = if (q == null) 16.dp else 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Answers(t, s) }
        }
    }
}

/** What a hint asks, in words. */
@Composable
private fun question(t: Txn, w: World): String? {
    val account = w.account(t.accountId)?.name ?: "your account"
    return when (t.hint) {
        Hint.GAP -> "$account has ${money(t.amount)} less than its alerts explain. ${t.note}, something was paid that no alert told Outgo about."
        Hint.OWN -> "${money(t.amount)} also arrived in another account or card of yours around then. Were you moving your own money?"
        Hint.REPAID -> "Is this ${w.loans.firstOrNull { it.id == t.loanId }?.person ?: "someone"} paying you back?"
        Hint.DOUBLE -> "The same shop took the same amount minutes before. Were you charged twice?"
        null -> if (t.amount == 0L) "Paid in other money. Say how many rupees it came to; Outgo works out the next one." else null
    }
}

/** The two answers that fit the question. */
@Composable
private fun RowScope.Answers(t: Txn, s: OutgoState) {
    val half = Modifier.weight(1f)
    val waiting = t.status == Status.PENDING
    when {
        t.hint == Hint.GAP -> { GlassButton("Ignore", half) { s.dismiss(t) }; MainButton("Say what it was", half) { s.sheet = Sheet.Edit(t) } }
        t.hint == Hint.OWN -> { GlassButton("No, I spent it", half) { if (waiting) s.accept(t) else s.looksRight(t) }; MainButton("Yes, my own", half) { s.ownMoney(t) } }
        t.hint == Hint.REPAID -> { GlassButton("No", half) { s.notRepaid(t) }; MainButton("Yes, paid back", half) { s.repaid(t) } }
        t.hint == Hint.DOUBLE && !waiting -> { GlassButton("Remove this one", half) { s.delete(t) }; MainButton("Both are right", half) { s.looksRight(t) } }
        t.amount == 0L -> { GlassButton("Not an expense", half) { s.dismiss(t) }; MainButton("Enter rupees", half) { s.sheet = Sheet.Edit(t) } }
        else -> { GlassButton(if (t.hint == Hint.DOUBLE) "Leave it out" else "Not an expense", half) { s.dismiss(t) }; MainButton("Add", half) { s.accept(t) } }
    }
}
