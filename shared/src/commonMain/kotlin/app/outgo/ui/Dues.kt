package app.outgo.ui

import app.outgo.data.Keys
import app.outgo.core.Habit
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.outgo.core.CardCycle
import app.outgo.core.CardStatus
import app.outgo.core.cardStatus
import app.outgo.core.dueWords
import app.outgo.core.previous
import app.outgo.core.remaining
import app.outgo.core.short
import app.outgo.core.spent
import app.outgo.core.startMs
import app.outgo.core.toDate
import app.outgo.core.within
import app.outgo.data.AccountKind
import app.outgo.data.Bill
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.Repeat
import kotlinx.datetime.LocalDate

/** Everything with a date or a person attached: card bills, other bills, and money lent or borrowed. */
@Composable
fun DuesScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    val tab = s.duesTab
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                Txt("Dues", Ui.t.title, modifier = Modifier.padding(vertical = 8.dp))
                Segmented(listOf(0 to "Accounts", 1 to "Bills", 2 to "People"), tab) { s.duesTab = it }
                Spacer(Modifier.padding(2.dp))
            }
        }
        when (tab) { 0 -> cards(s, w, today); 1 -> bills(s, w, today); else -> people(s, w, today) }
    }
}

private fun LazyListScope.cards(s: OutgoState, w: World, today: LocalDate) {
    val cards = w.accounts.filter { it.kind == AccountKind.CREDIT_CARD && !it.archived }
    val rest = w.accounts.filter { it.kind != AccountKind.CREDIT_CARD && !it.archived }
    val known = rest.mapNotNull { w.balance(it) }
    if (known.isNotEmpty()) item {
        Column(Modifier.padding(20.dp, 2.dp, 20.dp, 10.dp)) {
            Txt("In your accounts", Ui.t.small, Ui.c.soft)
            Txt(money(known.sum()), Ui.t.figure, max = 1)
        }
    }
    if (cards.isEmpty()) item {
        Empty(Ico.CreditCard, "No credit cards yet", "Outgo adds a card by itself when its first alert arrives. Or add one now to track its bill dates.") { GlassButton("Add a card", icon = Ico.Plus) { s.sheet = Sheet.EditAccount(null) } }
    }
    items(cards, key = { it.id }) { a ->
        val st = remember(w, today) { cardStatus(a, w.confirmed, w.cardPayments, today) }
        CardFace(st, w.balance(a), today, Modifier.padding(20.dp, 7.dp)) { s.open(Route.Card(a.id)) }
    }
    if (rest.isNotEmpty()) item {
        SectionTitle("Other accounts", Modifier.padding(20.dp, 14.dp, 20.dp, 4.dp))
        Group(Modifier.padding(horizontal = 20.dp)) {
            rest.forEachIndexed { i, a -> if (i > 0) Line(); RowItem(accountIcon(a.kind), a.name, a.last4?.let { "Ending $it" }, end = { w.balance(a)?.let { Txt(money(it), Ui.t.amount) } ?: Icon(Ico.ChevronRight, null, tint = Ui.c.faint, size = 18.dp) }) { s.sheet = Sheet.EditAccount(a) } }
        }
    }
    if (w.accounts.isNotEmpty()) item { GlassButton("Add an account or card", Modifier.padding(20.dp, 14.dp).fillMaxWidth(), Ico.Plus) { s.sheet = Sheet.EditAccount(null) } }
}

private val CARD_TINTS = listOf(Color(0xFF3557C9), Color(0xFFB9473A), Color(0xFF0E7F72), Color(0xFF7A4BC2), Color(0xFFA86A12))

/** Drawn like the card it stands for, so you find it by looks. */
@Composable
private fun CardFace(st: CardStatus, free: Long?, today: LocalDate, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val a = st.account
    val tint = CARD_TINTS[(a.bank ?: a.name).sumOf { it.code } % CARD_TINTS.size]
    val white = Color(0xFFF6F8FF)
    Column(
        modifier.fillMaxWidth().aspectRatio(1.72f).clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(tint, tint.copy(red = tint.red * 0.5f, green = tint.green * 0.5f, blue = tint.blue * 0.62f)), Offset.Zero))
            .background(Brush.linearGradient(listOf(Color(0x38FFFFFF), Color(0x05FFFFFF), Color(0x14FFFFFF)), Offset.Zero)).glass(RoundedCornerShape(26.dp)).tap(onClick = onClick).padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(a.name, Ui.t.heading, white, Modifier.weight(1f), max = 1)
            a.last4?.let { Txt("•• $it", Ui.t.amount, white.copy(alpha = 0.85f)) }
        }
        Spacer(Modifier.weight(1f))
        Txt(if (st.cycle == null) "Spent this month" else "On the next bill so far", Ui.t.small, white.copy(alpha = 0.85f))
        Txt(money(st.cycleSpent), Ui.t.figure, white, max = 1)
        Txt(
            when {
                st.cycle == null -> "Add its bill dates to track each statement"
                st.billDue -> "${money(st.lastTotal)} ${dueWords(st.lastCycle!!.due, today)}"
                else -> "Statement on ${st.cycle.statement.short(today)}, due ${st.cycle.due.short(today)}"
            },
            Ui.t.label, if (st.billDue || st.cycle == null) Color(0xFFFFE2AE) else white, Modifier.padding(top = 8.dp), max = 1,
        )
        val limit = a.limit
        // The bank's own figure when there is one: it also knows what Outgo has not seen.
        if (limit != null) Meter((if (free != null) limit - free else st.used).toFloat() / limit, white, Modifier.padding(top = 10.dp), 5.dp)
        else if (free != null) Txt("${money(free)} free to spend", Ui.t.small, white.copy(alpha = 0.85f), Modifier.padding(top = 4.dp), max = 1)
    }
}

/** One card, bill by bill. Step back through past statements to check a bill against the bank's. */
@Composable
fun CardScreen(id: String, s: OutgoState, w: World) {
    val today = LocalToday.current
    val a = w.account(id) ?: return
    val st = remember(w, today) { cardStatus(a, w.confirmed, w.cardPayments, today) }
    var shown by remember(st.cycle) { mutableStateOf(if (st.billDue) st.lastCycle else st.cycle) }
    val c: CardCycle? = shown
    val mine = w.confirmed.filter { it.accountId == id }
    val list = if (c == null) mine else mine.within(c.start, c.statement)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item { ScreenBar(a.name, s::back) { IconButton(Ico.Pencil, "Edit card") { s.sheet = Sheet.EditAccount(a) } } }
        if (c == null || a.statementDay == null || a.dueDay == null) item {
            Column(Modifier.padding(20.dp).glass(strong = true).padding(18.dp)) {
                Txt("When does this card's statement come?", Ui.t.heading)
                Txt("Add the statement day and due day. Outgo then adds up each bill from the right dates and reminds you to pay.", Ui.t.body, Ui.c.soft, Modifier.padding(top = 4.dp, bottom = 14.dp))
                MainButton("Add dates", Modifier.fillMaxWidth()) { s.sheet = Sheet.EditAccount(a) }
            }
        } else item {
            val paid = w.cardPayments.any { it.accountId == id && it.statementAt == c.statement.startMs() } || c == st.lastCycle && st.lastPaid
            val closed = c.statement < today
            Column(Modifier.padding(20.dp, 8.dp).glass(RoundedCornerShape(26.dp), strong = true).padding(8.dp, 8.dp, 8.dp, 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Ico.ChevronLeft, "Previous bill") { shown = c.previous(a.statementDay, a.dueDay) }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Txt("${c.start.short(today)} to ${c.statement.short(today)}", Ui.t.name)
                        Txt(if (closed) "Statement closed" else "Still open", Ui.t.small, Ui.c.soft)
                    }
                    if (closed) IconButton(Ico.ChevronRight, "Next bill") { shown = app.outgo.core.cardCycle(a.statementDay, a.dueDay, LocalDate.fromEpochDays(c.statement.toEpochDays() + 1)) } else Spacer(Modifier.padding(24.dp))
                }
                Column(Modifier.padding(12.dp, 10.dp, 12.dp, 0.dp)) {
                    Txt(money(list.spent()), Ui.t.hero, max = 1)
                    Txt(if (paid) "Paid" else dueWords(c.due, today).replaceFirstChar { it.uppercase() } + ", ${c.due.short(today)}", Ui.t.name, if (paid) Ui.c.left else if (c.due < today) Ui.c.spend else Ui.c.due)
                    val free = w.balance(a)
                    a.limit?.let { limit ->
                        Meter((if (free != null) limit - free else st.used).toFloat() / limit, Ui.c.info, Modifier.padding(top = 14.dp, bottom = 6.dp))
                        Txt("${money((free ?: (limit - st.used)).coerceAtLeast(0))} of your ${money(limit)} limit is free", Ui.t.small, Ui.c.soft)
                    } ?: free?.let { Txt("${money(it)} is free to spend, by the bank's last message", Ui.t.small, Ui.c.soft, Modifier.padding(top = 8.dp)) }
                    if (closed && !paid) MainButton("Mark as paid", Modifier.padding(top = 16.dp).fillMaxWidth()) { s.cardPaid(a, c.statement) }
                    Txt("Only payments Outgo has seen are counted, so check it against the bank's bill.", Ui.t.small, Ui.c.faint, Modifier.padding(top = 12.dp))
                }
            }
        }
        if (list.isEmpty()) item { Txt("Nothing on this bill.", Ui.t.body, Ui.c.soft, Modifier.padding(20.dp)) }
        dayList(list, s, w, today)
    }
}

private fun every(r: Repeat) = when (r) { Repeat.ONCE -> "once"; Repeat.WEEKLY -> "every week"; Repeat.MONTHLY -> "every month"; Repeat.QUARTERLY -> "every 3 months"; Repeat.HALF_YEARLY -> "every 6 months"; Repeat.YEARLY -> "every year" }

private fun LazyListScope.bills(s: OutgoState, w: World, today: LocalDate) {
    val habits = w.habits(today)
    if (habits.isNotEmpty()) {
        item { SectionTitle("These seem to repeat", Modifier.padding(20.dp, 6.dp, 20.dp, 4.dp)) }
        items(habits.take(5), key = { "h" + it.key }) { HabitRow(it, s, w, today) }
        if (w.bills.isNotEmpty()) item { SectionTitle("Your bills", Modifier.padding(20.dp, 14.dp, 20.dp, 4.dp), w.monthly().takeIf { it > 0 }?.let { "${money(it / 100 * 100)} a month" }) }
    }
    if (w.bills.isEmpty() && habits.isEmpty()) item { Empty(Ico.Receipt, "No bills to remember", "Rent, electricity, EMIs, subscriptions. Outgo reminds you before each one is due.") }
    items(w.bills, key = { it.id }) { b -> BillRow(b, s, w, today) }
    item { GlassButton("Add a bill or reminder", Modifier.padding(20.dp, 14.dp).fillMaxWidth(), Ico.Plus) { s.sheet = Sheet.EditBill(null) } }
}

/** What all bills come to in an average month. */
private fun World.monthly(): Long = bills.sumOf { b ->
    when (b.repeat) { Repeat.ONCE -> 0L; Repeat.WEEKLY -> b.amount * 52 / 12; Repeat.MONTHLY -> b.amount; Repeat.QUARTERLY -> b.amount / 3; Repeat.HALF_YEARLY -> b.amount / 6; Repeat.YEARLY -> b.amount / 12 }
}

@Composable
private fun HabitRow(h: Habit, s: OutgoState, w: World, today: LocalDate) = Column(Modifier.padding(20.dp, 6.dp).glass(RoundedCornerShape(22.dp)).padding(14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CategoryIcon(w.category(h.category))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Txt(h.merchant, Ui.t.name, max = 1)
            Txt("Paid ${h.times} times, ${every(h.repeat)}. Next around ${h.next.short()}", Ui.t.small, Ui.c.soft)
        }
        Txt(money(h.amount), Ui.t.amount)
    }
    Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
        GlassButton("It doesn't", Modifier.weight(1f)) { s.notRepeating(h) }
        MainButton("Remind me", Modifier.weight(1f)) { s.remember(h) }
    }
}

@Composable
private fun BillRow(b: Bill, s: OutgoState, w: World, today: LocalDate) {
    var asking by remember(b.dueAt) { mutableStateOf(false) }
    val due = b.dueAt.toDate()
    Column(Modifier.padding(20.dp, 6.dp).glass(RoundedCornerShape(22.dp)).tap("Edit") { s.sheet = Sheet.EditBill(b) }.padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryIcon(w.category(b.category))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Txt(b.name, Ui.t.name, max = 1)
                Txt(dueWords(due, today).replaceFirstChar { it.uppercase() } + if (b.autopay) ", autopay" else "", Ui.t.small, if (due < today) Ui.c.spend else if (due.toEpochDays() - today.toEpochDays() <= 3) Ui.c.due else Ui.c.soft)
            }
            Column(horizontalAlignment = Alignment.End) {
                Txt(money(b.amount), Ui.t.amount)
                Txt(every(b.repeat), Ui.t.small, Ui.c.faint)
            }
        }
        // An autopay settles itself when its alert comes; asking you to do it would be noise.
        if (b.autopay && due >= today) Unit
        else if (!asking) GlassButton("I paid this", Modifier.padding(top = 12.dp).fillMaxWidth(), Ico.Check) { asking = true }
        else Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            // The bank's alert usually adds the expense already; adding it again would count it twice.
            Txt("Is it in your expenses already?", Ui.t.label, Ui.c.soft)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton("Yes, it is", Modifier.weight(1f)) { s.billPaid(b, false) }
                MainButton("No, add it", Modifier.weight(1f)) { s.billPaid(b, true) }
            }
        }
    }
}

private fun LazyListScope.people(s: OutgoState, w: World, today: LocalDate) {
    val open = w.loans.groupBy { it.person }.mapValues { (_, l) -> l.sumOf { signed(it, w) } }
    val toMe = open.values.filter { it > 0 }.sum()
    val byMe = -open.values.filter { it < 0 }.sum()
    if (w.loans.isEmpty()) item { Empty(Ico.HandCoins, "Nobody owes anybody", "Lend a friend money or cover their share, and note it here so neither of you forgets.") }
    else item {
        Row(Modifier.padding(20.dp, 6.dp), Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).glass().padding(16.dp)) { Txt("You get back", Ui.t.small, Ui.c.soft); Txt(money(toMe), Ui.t.figure.copy(fontSize = Ui.t.title.fontSize), Ui.c.left, max = 1) }
            Column(Modifier.weight(1f).glass().padding(16.dp)) { Txt("You owe", Ui.t.small, Ui.c.soft); Txt(money(byMe), Ui.t.figure.copy(fontSize = Ui.t.title.fontSize), if (byMe > 0) Ui.c.spend else Ui.c.text, max = 1) }
        }
    }
    items(open.entries.sortedWith(compareBy({ it.value == 0L }, { -kotlin.math.abs(it.value) })).toList(), key = { it.key }) { (name, net) ->
        RowItem(Ico.User, name, when { net > 0 -> "Owes you"; net < 0 -> "You owe them"; else -> "All settled" }, end = { if (net != 0L) Txt(money(kotlin.math.abs(net)), Ui.t.amount, if (net > 0) Ui.c.left else Ui.c.spend) else Icon(Ico.Check, null, tint = Ui.c.faint, size = 18.dp) }) { s.open(Route.Person(name)) }
    }
    item { GlassButton("Add lent or borrowed money", Modifier.padding(20.dp, 14.dp).fillMaxWidth(), Ico.Plus) { s.sheet = Sheet.EditLoan(null) } }
}

/** Positive when they owe you. */
private fun signed(l: Loan, w: World) = l.remaining(w.loanPayments).let { if (l.direction == LoanDirection.LENT) it else -it }

@Composable
fun PersonScreen(name: String, s: OutgoState, w: World) {
    val today = LocalToday.current
    val loans = w.loans.filter { it.person == name }
    val net = loans.sumOf { signed(it, w) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item { ScreenBar(name, s::back) }
        item {
            Column(Modifier.padding(20.dp, 4.dp, 20.dp, 12.dp)) {
                Txt(money(kotlin.math.abs(net)), Ui.t.hero, if (net > 0) Ui.c.left else if (net < 0) Ui.c.spend else Ui.c.text, max = 1)
                Txt(when { net > 0 -> "$name owes you"; net < 0 -> "You owe $name"; else -> "All settled" }, Ui.t.body, Ui.c.soft)
                Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
                    if (net > 0) GlassButton("Send a reminder", Modifier.weight(1f), Ico.MessageSquare) {
                        s.platform.shareText("Hi $name, a small reminder about ${app.outgo.core.rupees(net)}" + (loans.firstOrNull { it.remaining(w.loanPayments) > 0 && it.note.isNotBlank() }?.let { " for ${it.note}" } ?: "") + "." + (w.settings[Keys.ME].orEmpty().split(',').firstOrNull { '@' in it }?.let { " My UPI id is ${it.trim()}." } ?: "") + " Thanks!")
                    }
                    GlassButton("Add another", Modifier.weight(1f), Ico.Plus) { s.sheet = Sheet.EditLoan(null, name) }
                }
            }
        }
        items(loans, key = { it.id }) { l ->
            val left = l.remaining(w.loanPayments)
            Column(Modifier.padding(20.dp, 6.dp).glass(RoundedCornerShape(22.dp)).tap("Edit") { s.sheet = Sheet.EditLoan(l) }.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(l.note.ifBlank { if (l.direction == LoanDirection.LENT) "You lent" else "You borrowed" }, Ui.t.name)
                        Txt(l.at.toDate().short(today) + (if (left > 0 && l.dueAt != null) ", " + dueWords(l.dueAt.toDate(), today) else ""), Ui.t.small, Ui.c.soft)
                    }
                    Txt(money(l.amount), Ui.t.amount, if (left == 0L) Ui.c.faint else Ui.c.text)
                }
                w.loanPayments.filter { it.loanId == l.id }.forEach { p -> Txt("${money(p.amount)} paid on ${p.at.toDate().short(today)}", Ui.t.small, Ui.c.left, Modifier.padding(top = 6.dp)) }
                if (left > 0) GlassButton(if (l.direction == LoanDirection.LENT) "They paid me back" else "I paid them back", Modifier.padding(top = 12.dp).fillMaxWidth(), Ico.Check) { s.sheet = Sheet.PayLoan(l, left) }
            }
        }
    }
}
