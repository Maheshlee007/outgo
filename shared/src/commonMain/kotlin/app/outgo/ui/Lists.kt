package app.outgo.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.outgo.core.clampDay
import app.outgo.core.dueWords
import app.outgo.core.firstOfMonth
import app.outgo.core.plusDays
import app.outgo.core.plusMonths
import app.outgo.core.short
import app.outgo.core.spent
import app.outgo.core.within
import app.outgo.data.Kind
import app.outgo.data.Txn
import kotlinx.datetime.LocalDate

private enum class Span(val label: String) { ALL("Any time"), WEEK("Last 7 days"), MONTH("This month"), LAST("Last month"), PICK("Pick dates") }

/** Every payment, searchable by anything you might remember about it. */
@Composable
fun ActivityScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    var query by remember { mutableStateOf("") }
    var span by remember { mutableStateOf(Span.ALL) }
    var from by remember { mutableStateOf(today.firstOfMonth()) }
    var to by remember { mutableStateOf(today) }
    var account by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<Boolean?>(null) } // true: the first day, false: the last

    val found = remember(w, query, span, from, to, account, today) {
        val list = when (span) {
            Span.ALL -> w.confirmed
            Span.WEEK -> w.confirmed.within(today.plusDays(-6), today)
            Span.MONTH -> w.confirmed.within(today.firstOfMonth(), today)
            Span.LAST -> today.plusMonths(-1).let { w.confirmed.within(it, it.clampDay(31)) }
            Span.PICK -> w.confirmed.within(from, to)
        }
        list.filter { (account == null || it.accountId == account) && it.matches(query, w) }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                Txt("Activity", Ui.t.title, modifier = Modifier.padding(vertical = 8.dp))
                Field(query, { query = it }, "Search a name, note, category or amount")
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(20.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
                Span.entries.forEach { x -> Chip(x.label, span == x) { span = x; picking = if (x == Span.PICK) true else null } }
            }
        }
        if (w.accounts.size > 1) item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                w.accounts.filter { !it.archived }.forEach { a -> Chip(a.name, account == a.id, icon = accountIcon(a.kind)) { account = if (account == a.id) null else a.id } }
            }
        }
        if (span == Span.PICK) item {
            Column(Modifier.padding(20.dp, 0.dp, 20.dp, 12.dp), Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("From ${from.short(today)}", picking == true, Modifier.weight(1f), Ico.Calendar) { picking = true }
                    Chip("To ${to.short(today)}", picking == false, Modifier.weight(1f), Ico.Calendar) { picking = false }
                }
                if (picking != null) DayPicker(if (picking == true) from else to, { d ->
                    if (picking == true) { from = d; if (to < d) to = d; picking = false } else { to = d; if (from > d) from = d; picking = null }
                }, today = today, future = false)
            }
        }
        if (found.isEmpty()) item {
            Empty(Ico.Search, if (w.confirmed.isEmpty()) "No payments yet" else "Nothing matches", if (w.confirmed.isEmpty()) "They appear here as you spend." else "Try fewer words or a longer time.")
        } else {
            if (query.isNotBlank() || span != Span.ALL || account != null) item {
                Row(Modifier.padding(20.dp, 4.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Txt(money(found.spent()), Ui.t.figure, modifier = Modifier.weight(1f))
                    Txt(if (found.size == 1) "1 payment" else "${found.size} payments", Ui.t.label, Ui.c.soft)
                }
            }
            dayList(found, s, w, today)
        }
    }
}

private fun Txn.matches(q: String, w: World): Boolean {
    val t = q.trim().lowercase()
    if (t.isEmpty()) return true
    val amount = t.removePrefix("₹").replace(",", "")
    return t in merchant.lowercase() || t in note.lowercase() || t in w.category(category).label.lowercase() ||
        amount.all { it.isDigit() || it == '.' } && (this.amount / 100).toString().startsWith(amount.substringBefore('.'))
}

/** Behind the bell: payments waiting for a yes, dates that are close, and what was added without asking. */
@Composable
fun InboxScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    val dues = remember(w, today) { w.dues(today, 3) }
    val auto = remember(w, today) { w.confirmed.filter { it.autoAdded && !it.edited }.within(today.plusDays(-2), today) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            ScreenBar("Inbox", s::back) {
                if (w.pending.size > 1) GlassButton("Add all") { w.pending.filter { it.maybeSameAs == null }.forEach { s.accept(it) } }
            }
        }
        if (w.pending.isEmpty() && dues.isEmpty() && auto.isEmpty()) item {
            Empty(Ico.Check, "All caught up", if (s.access.nothing) "Turn on SMS or app alerts in Settings and payments will land here." else "The next payment you make will show up here.")
        }
        if (w.pending.isNotEmpty()) {
            item { SectionTitle("Is this yours?", Modifier.padding(20.dp, 8.dp, 20.dp, 4.dp)) }
            items(w.pending, key = { it.id }) { PendingCard(it, s, w, Modifier.padding(20.dp, 6.dp).animateItem()) }
        }
        if (dues.isNotEmpty()) {
            item { SectionTitle("Due soon", Modifier.padding(20.dp, 16.dp, 20.dp, 4.dp)) }
            item {
                Group(Modifier.padding(horizontal = 20.dp)) {
                    dues.forEachIndexed { i, d ->
                        if (i > 0) Line()
                        RowItem(dueIcon(d), d.title, dueWords(d.on, today).replaceFirstChar { it.uppercase() }, if (d.on < today) Ui.c.spend else Ui.c.due, { Txt(money(d.amount), Ui.t.amount) }) { openDue(d, s) }
                    }
                }
            }
        }
        if (auto.isNotEmpty()) {
            item { SectionTitle("Added for you", Modifier.padding(20.dp, 16.dp, 20.dp, 0.dp)) }
            item { Txt("Tap one to change it.", Ui.t.small, Ui.c.soft, Modifier.padding(horizontal = 20.dp)) }
            items(auto, key = { "auto-" + it.id }) { TxnRow(it, w) { s.sheet = Sheet.Edit(it) } }
        }
    }
}

/** Suggestions while typing: the shops you pay most. */
fun World.frequent(kind: Kind = Kind.SPEND): List<Txn> =
    confirmed.filter { it.kind == kind }.groupBy { it.merchant }.values.filter { it.size > 1 }.sortedByDescending { it.size }.map { it.first() }.take(6)
