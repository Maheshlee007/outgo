package app.outgo.ui

import app.outgo.core.tagsOf
import app.outgo.core.readSearch
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.outgo.core.dueWords
import app.outgo.core.firstOfMonth
import app.outgo.core.plusDays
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

    var held by remember { mutableStateOf<Set<String>>(emptySet()) } // long press picks several
    val asked = remember(query, today, w.startDay) { readSearch(query, today, w.month(today)) }
    val found = remember(w, query, span, from, to, account, today) {
        val list = when (span) {
            Span.ALL -> w.confirmed
            Span.WEEK -> w.confirmed.within(today.plusDays(-6), today)
            Span.MONTH -> w.confirmed.within(w.month(today))
            Span.LAST -> w.confirmed.within(w.month(today).previous())
            Span.PICK -> w.confirmed.within(from, to)
        }
        list.filter { (account == null || it.accountId == account) && asked.matches(it, w.category(it.category).label, w.account(it.accountId)?.name.orEmpty()) }
    }
    val picked = found.filter { it.id in held }
    val tags = remember(w) { w.confirmed.flatMap { tagsOf(it.note) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item {
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                Txt("Activity", Ui.t.title, modifier = Modifier.padding(vertical = 8.dp))
                Field(query, { query = it }, "Try “swiggy last month” or “over 500”")
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(20.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
                Span.entries.forEach { x -> Chip(x.label, span == x) { span = x; picking = if (x == Span.PICK) true else null } }
            }
        }
        if (tags.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                tags.forEach { t -> val on = t in asked.tags; Chip(t, on) { query = if (on) query.replace(t, "").trim() else "$query $t".trim() } }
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
            if (picked.isNotEmpty()) item { Picked(picked, found, s, w, { held = it }) }
            else if (query.isNotBlank() || span != Span.ALL || account != null) item {
                Row(Modifier.padding(20.dp, 4.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Txt(money(found.spent()), Ui.t.figure, modifier = Modifier.weight(1f))
                    Txt(if (found.size == 1) "1 payment" else "${found.size} payments", Ui.t.label, Ui.c.soft)
                }
            }
            dayList(found, s, w, today, held.takeIf { it.isNotEmpty() }, { held = held + it.id }) { if (held.isEmpty()) s.sheet = Sheet.Edit(it) else held = if (it.id in held) held - it.id else held + it.id }
        }
    }
}

/** What can be done with several payments at once. */
@Composable
private fun Picked(l: List<Txn>, all: List<Txn>, s: OutgoState, w: World, onHeld: (Set<String>) -> Unit) {
    var filing by remember { mutableStateOf(false) }
    Column(Modifier.padding(20.dp, 4.dp).glass(RoundedCornerShape(22.dp), strong = true).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("${l.size} chosen, ${money(l.spent())}", Ui.t.name, modifier = Modifier.weight(1f))
            IconButton(Ico.X, "Choose none") { onHeld(emptySet()) }
        }
        Chips {
            Chip("Category", filing, icon = Ico.Tag) { filing = !filing }
            Chip("My own money", false, icon = Ico.Repeat) { s.countAs(l, Kind.TRANSFER); onHeld(emptySet()) }
            Chip("Delete", false, icon = Ico.Trash, color = Ui.c.spend) { s.deleteAll(l); onHeld(emptySet()) }
            if (l.size < all.size) Chip("Choose all ${all.size}", false, icon = Ico.Check) { onHeld(all.map { it.id }.toSet()) }
        }
        if (filing) Chips { w.categories.forEach { c -> Chip(c.label, false, icon = CATEGORY_ICONS[c.icon], color = catColor(c)) { s.categorise(l, c.id); onHeld(emptySet()) } } }
    }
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
                w.pending.filter { it.maybeSameAs == null && it.hint == null && it.amount > 0 }.let { sure -> if (sure.size > 1) GlassButton("Add all") { sure.forEach { s.accept(it) } } }
            }
        }
        if (w.pending.isEmpty() && w.checks.isEmpty() && dues.isEmpty() && auto.isEmpty()) item {
            Empty(Ico.Check, "All caught up", if (s.access.nothing) "Turn on SMS or app alerts in Settings and payments will land here." else "The next payment you make will show up here.")
        }
        if (w.pending.isNotEmpty()) {
            item { SectionTitle("Is this yours?", Modifier.padding(20.dp, 8.dp, 20.dp, 4.dp)) }
            items(w.pending, key = { it.id }) { PendingCard(it, s, w, Modifier.padding(20.dp, 6.dp).animateItem()) }
        }
        if (w.checks.isNotEmpty()) {
            item { SectionTitle("Is this right?", Modifier.padding(20.dp, 16.dp, 20.dp, 4.dp)) }
            items(w.checks, key = { it.id }) { PendingCard(it, s, w, Modifier.padding(20.dp, 6.dp).animateItem()) }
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
            items(auto, key = { "auto-" + it.id }) { t -> TxnRow(t, w) { s.sheet = Sheet.Edit(t) } }
        }
    }
}

/** Suggestions while typing: the shops you pay most. */
fun World.frequent(kind: Kind = Kind.SPEND): List<Txn> =
    confirmed.filter { it.kind == kind }.groupBy { it.merchant }.values.filter { it.size > 1 }.sortedByDescending { it.size }.map { it.first() }.take(6)
