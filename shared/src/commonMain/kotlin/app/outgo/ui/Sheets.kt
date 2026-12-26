package app.outgo.ui

import app.outgo.data.Hint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.outgo.capture.Matcher
import app.outgo.core.at
import app.outgo.core.clock
import app.outgo.core.friendly
import app.outgo.core.guessCategory
import app.outgo.core.merchantKey
import app.outgo.core.noonMs
import app.outgo.core.nowMs
import app.outgo.core.parsePaise
import app.outgo.core.rupees
import app.outgo.core.toDate
import app.outgo.core.toTime
import app.outgo.data.Account
import app.outgo.data.AccountKind
import app.outgo.data.Bill
import app.outgo.data.Channel
import app.outgo.data.Kind
import app.outgo.data.Loan
import app.outgo.data.LoanDirection
import app.outgo.data.Repeat
import app.outgo.data.Status
import app.outgo.data.Txn
import kotlinx.coroutines.delay

/** 25050 -> "250.50", for editing. */
private fun plain(paise: Long) = if (paise == 0L) "" else rupees(paise, symbol = false).replace(",", "")

fun accountIcon(k: AccountKind) = when (k) { AccountKind.CREDIT_CARD -> Ico.CreditCard; AccountKind.BANK -> Ico.Landmark; AccountKind.WALLET -> Ico.Wallet; AccountKind.CASH -> Ico.Banknote }

@Composable
private fun AmountField(value: String, onChange: (String) -> Unit, focus: Boolean) {
    val fr = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { delay(280); runCatching { fr.requestFocus() } } // after the sheet has risen
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt("₹", Ui.t.hero, Ui.c.faint)
        BasicTextField(
            value, { t -> if (t.length <= 12 && t.all { it.isDigit() || it == '.' }) onChange(t) },
            Modifier.weight(1f).padding(start = 6.dp).focusRequester(fr).semantics { contentDescription = "Amount in rupees" },
            textStyle = Ui.t.hero.copy(color = Ui.c.text), cursorBrush = SolidColor(Ui.c.spend), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            decorationBox = { inner -> Box { if (value.isEmpty()) Txt("0", Ui.t.hero, Ui.c.faint.copy(alpha = 0.5f)); inner() } },
        )
    }
}

@Composable
private fun Label(text: String) = Txt(text, Ui.t.small, Ui.c.soft, Modifier.padding(start = 2.dp, bottom = 8.dp))

@Composable
private fun ScrollChips(content: @Composable () -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { content() }

/**
 * One form for adding, checking and changing a payment. "Paid from" and "Paid by" are separate because they are separate in
 * life: a RuPay credit card pays by UPI, and the money is still the card's.
 */
@Composable
fun ColumnScope.EditSheet(given: Txn?, s: OutgoState, w: World) {
    val today = LocalToday.current
    val t = remember(given?.id) { given ?: OutgoState.blank().copy(accountId = w.confirmed.firstOrNull { it.sources.isEmpty() }?.accountId) }
    val isNew = given == null
    val pending = t.status == Status.PENDING
    val found = t.sources.isNotEmpty()

    var amount by remember(t.id) { mutableStateOf(plain(t.amount)) }
    var name by remember(t.id) { mutableStateOf(t.merchant.takeUnless { it == Matcher.UNNAMED }.orEmpty()) }
    var category by remember(t.id) { mutableStateOf(t.category) }
    var chosen by remember(t.id) { mutableStateOf(!isNew) } // once you pick a category, typing no longer changes it
    var account by remember(t.id) { mutableStateOf(t.accountId) }
    var channel by remember(t.id) { mutableStateOf(t.channel) }
    var note by remember(t.id) { mutableStateOf(t.note) }
    var at by remember(t.id) { mutableStateOf(t.at) }
    var kind by remember(t.id) { mutableStateOf(t.kind) }
    var always by remember(t.id) { mutableStateOf(w.rules[merchantKey(t.merchant)]?.alwaysAdd ?: false) }
    var picking by remember(t.id) { mutableStateOf(false) }
    var naming by remember(t.id) { mutableStateOf(false) }
    var allCats by remember(t.id) { mutableStateOf(false) }
    var more by remember(t.id) { mutableStateOf(t.kind != Kind.SPEND) }
    // The likely ones first: what it is now, then what you use most.
    val likely = remember(t.id, w) {
        val used = w.confirmed.groupingBy { it.category }.eachCount()
        (listOf(w.category(t.category)) + w.categories.sortedByDescending { used[it.id] ?: 0 }).distinctBy { it.id }.take(6)
    }

    val paise = parsePaise(amount)
    fun built() = t.copy(
        amount = paise ?: 0, merchant = name.trim().ifEmpty { if (found) Matcher.UNNAMED else w.category(category).label }, category = category,
        accountId = account, channel = channel, note = note.trim(), at = at, kind = kind,
    )

    SheetBody({
        when {
            pending -> { GlassButton("Not an expense", Modifier.weight(1f)) { s.dismiss(t) }; MainButton("Add", Modifier.weight(1f), paise != null) { s.saveTxn(built(), always) } }
            isNew -> MainButton("Add", Modifier.weight(1f), paise != null) { s.saveTxn(built()) }
            else -> { IconButton(Ico.Trash, "Delete") { s.delete(t) }; MainButton("Save", Modifier.weight(1f), paise != null) { s.saveTxn(built(), if (found) always else null) } }
        }
    }) {
        AmountField(amount, { amount = it }, focus = isNew)
        if (t.abroad != null) Txt("Charged ${t.abroad}. Enter the rupees your bank took; the next one is then worked out for you.", Ui.t.body, Ui.c.soft)
        if (t.hint == Hint.GAP) Txt("${t.note}, this much left the account without an alert. It may be several payments.", Ui.t.body, Ui.c.soft)
        if (isNew) w.frequent().let { usual ->
            if (usual.isNotEmpty() && name.isEmpty()) ScrollChips {
                usual.forEach { u -> Chip(u.merchant, false, icon = CATEGORY_ICONS[w.category(u.category).icon], color = catColor(w.category(u.category))) { name = u.merchant; category = u.category; chosen = true; account = u.accountId; channel = u.channel } }
            }
        }
        Field(name, { name = it; if (!chosen) category = w.rules[merchantKey(it)]?.category ?: guessCategory(it) }, if (found && t.merchant == Matcher.UNNAMED) "Who was this? The alert didn't say" else "Paid to")
        Field(note, { note = it }, "Note or description. #words become tags", lines = 3)
        Column {
            Label("Category")
            Chips {
                val shown = if (allCats) w.categories else likely + listOfNotNull(w.category(category).takeIf { it !in likely })
                shown.forEach { c -> Chip(c.label, category == c.id, icon = CATEGORY_ICONS[c.icon], color = catColor(c)) { category = c.id; chosen = true } }
                if (allCats) Chip("New category", false, icon = Ico.Plus) { naming = !naming } else Chip("All", false, icon = Ico.ChevronDown) { allCats = true }
            }
            if (naming) NewCategory(s) { category = it; chosen = true; naming = false }
        }
        Column {
            Label("Paid from")
            ScrollChips {
                w.accounts.filter { !it.archived || it.id == account }.forEach { a -> Chip(a.name + (a.last4?.let { " $it" } ?: ""), account == a.id, icon = accountIcon(a.kind)) { account = if (account == a.id) null else a.id; if (a.kind == AccountKind.CASH) channel = Channel.CASH } }
                Chip("Add account", false, icon = Ico.Plus) { s.sheet = Sheet.EditAccount(null) }
            }
        }
        Column {
            Label("Paid by")
            ScrollChips { Channel.entries.filter { it != Channel.OTHER || t.channel == Channel.OTHER }.forEach { c -> Chip(channelName(c), channel == c) { channel = c } } }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("${at.toDate().friendly(today)}, ${at.toTime().clock()}", icon = Ico.Calendar) { picking = !picking }
            if (picking) DayPicker(at.toDate(), { at = it.at(at.toTime()); picking = false }, today = today, future = false)
        }
        if (!more) Row(Modifier.clip(RoundedCornerShape(12.dp)).tap { more = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(if (isNew) "Refund, money in, or not spending?" else "More: refund, money in, not spending", Ui.t.label, Ui.c.info)
        }
        if (more) Column {
            Label("Counts as")
            Chips {
                listOf(Kind.SPEND to "Spending", Kind.TRANSFER to "Moving my own money", Kind.REFUND to "Refund", Kind.INCOME to "Money in").forEach { (k, l) -> Chip(l, kind == k) { kind = k } }
            }
            if (kind == Kind.TRANSFER) Txt("Card bills, cash withdrawals and savings. Kept here but never added to what you spent.", Ui.t.small, Ui.c.soft, Modifier.padding(top = 8.dp))
        }
        if (kind == Kind.SPEND && !isNew && paise != null) {
            if (t.othersShare == 0L) GlassButton("Split with others", Modifier.fillMaxWidth(), Ico.Users) { s.sheet = Sheet.Split(built()) }
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("Others owe you ${money(t.othersShare)} of this. It is under Dues, People.", Ui.t.body, Ui.c.soft, Modifier.weight(1f))
                GlassButton("All mine") { s.saveTxn(built().copy(othersShare = 0)) }
            }
        }
        if (isNew) GlassButton("Several at once", Modifier.fillMaxWidth(), Ico.Plus) { s.sheet = Sheet.Several }
        if (found) {
            if (t.merchant != Matcher.UNNAMED) Group {
                Toggle("Always add ${t.merchant}", "Next time, don't ask.", always) { always = !always }
                Line()
                RowItem(Ico.X, "Never record ${t.merchant}", "Not this one, and none after it") { s.never(t) }
            }
            Txt("Seen in " + sourceNames(t.sources) + (t.ref?.let { ". Reference $it" } ?: ""), Ui.t.small, Ui.c.faint)
        }
    }
}

private fun sourceNames(csv: String): String {
    val names = csv.split(',').map { when { it == "sms" -> "a bank SMS"; it == "email" -> "an email"; it == "balance" -> "your bank balance"; else -> "an app alert" } }.distinct()
    return if (names.size < 2) names.first() else names.dropLast(1).joinToString(", ") + " and " + names.last()
}

private val NEW_COLORS = listOf(0xFFFF8A5C, 0xFFFFC857, 0xFF6FD08C, 0xFF4FD6C2, 0xFF5CB8FF, 0xFF9C8CFF, 0xFFF286C4)

@Composable
private fun NewCategory(s: OutgoState, onMade: (String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("tag") }
    var color by remember { mutableStateOf(NEW_COLORS[4]) }
    Column(Modifier.padding(top = 12.dp).glass(RoundedCornerShape(20.dp)).padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Field(label, { if (it.length <= 20) label = it }, "Name of the new category")
        ScrollChips {
            CATEGORY_ICONS.forEach { (k, v) ->
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(if (k == icon) Ui.c.glassStrong else Color.Transparent).tap(k) { icon = k }, Alignment.Center) { Icon(v, k, tint = if (k == icon) Ui.c.text else Ui.c.faint) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NEW_COLORS.forEachIndexed { i, c ->
                Box(Modifier.size(44.dp).clip(CircleShape).tap("Colour ${i + 1}") { color = c }.padding(9.dp).clip(CircleShape).background(Color(c)).border(3.dp, if (c == color) Ui.c.text else Color.Transparent, CircleShape))
            }
        }
        MainButton("Add category", Modifier.fillMaxWidth(), label.isNotBlank()) { s.addCategory(label, icon, color, onMade) }
    }
}

@Composable
fun ColumnScope.AccountSheet(given: Account?, s: OutgoState) {
    val a = remember(given?.id) { given ?: Account(OutgoState.newId(), "", AccountKind.CREDIT_CARD) }
    var name by remember(a.id) { mutableStateOf(a.name) }
    var kind by remember(a.id) { mutableStateOf(a.kind) }
    var last4 by remember(a.id) { mutableStateOf(a.last4.orEmpty()) }
    var statement by remember(a.id) { mutableStateOf(a.statementDay?.toString().orEmpty()) }
    var due by remember(a.id) { mutableStateOf(a.dueDay?.toString().orEmpty()) }
    var limit by remember(a.id) { mutableStateOf(plain(a.limit ?: 0)) }
    var balance by remember(a.id) { mutableStateOf("") }
    fun day(x: String) = x.toIntOrNull()?.takeIf { it in 1..31 }
    val card = kind == AccountKind.CREDIT_CARD
    val datesOk = !card || statement.isEmpty() && due.isEmpty() || day(statement) != null && day(due) != null && day(statement) != day(due)
    SheetBody({
        if (given != null) IconButton(Ico.Trash, "Remove") { s.deleteAccount(a) }
        MainButton("Save", Modifier.weight(1f), name.isNotBlank() && datesOk && last4.length in setOf(0, 3, 4)) {
            val counted = if (card) null else parsePaise(balance)
            s.saveAccount(a.copy(balance = counted ?: a.balance, balanceAt = if (counted != null) nowMs() else a.balanceAt, name = name.trim(), kind = kind, last4 = last4.ifEmpty { null }, statementDay = if (card) day(statement) else null, dueDay = if (card) day(due) else null, limit = if (card) parsePaise(limit) else null))
        }
    }) {
        Txt(if (given == null) "Add an account or card" else "Edit", Ui.t.title)
        ScrollChips { listOf(AccountKind.CREDIT_CARD to "Credit card", AccountKind.BANK to "Bank", AccountKind.CASH to "Cash", AccountKind.WALLET to "Wallet").forEach { (k, l) -> Chip(l, kind == k, icon = accountIcon(k)) { kind = k } } }
        Field(name, { name = it }, "Name")
        if (kind == AccountKind.BANK || card) Field(last4, { if (it.length <= 4 && it.all(Char::isDigit)) last4 = it }, "Last 4 digits, so alerts are matched to it", keyboard = KeyboardType.Number)
        if (!card) {
            Field(balance, { balance = it }, a.balance?.let { "Correct what is in it now" } ?: "What is in it now, if you want to follow it", keyboard = KeyboardType.Decimal, prefix = "₹")
            Txt(if (kind == AccountKind.CASH) "Cash withdrawals fill it and cash expenses empty it." else "Your bank's messages keep it right after that.", Ui.t.small, Ui.c.soft)
        }
        if (card) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(statement, { if (it.length <= 2 && it.all(Char::isDigit)) statement = it }, "Statement day", Modifier.weight(1f), KeyboardType.Number)
                Field(due, { if (it.length <= 2 && it.all(Char::isDigit)) due = it }, "Due day", Modifier.weight(1f), KeyboardType.Number)
            }
            Txt("The days of the month printed on your card's bill. Outgo then adds up each bill from the right dates and reminds you before it is due.", Ui.t.small, Ui.c.soft)
            Field(limit, { limit = it }, "Credit limit, if you want to see it", keyboard = KeyboardType.Decimal, prefix = "₹")
        }
    }
}

@Composable
fun ColumnScope.BillSheet(given: Bill?, s: OutgoState, w: World) {
    val today = LocalToday.current
    val b = remember(given?.id) { given ?: OutgoState.blankBill(today) }
    var name by remember(b.id) { mutableStateOf(b.name) }
    var amount by remember(b.id) { mutableStateOf(plain(b.amount)) }
    var due by remember(b.id) { mutableStateOf(b.dueAt.toDate()) }
    var repeat by remember(b.id) { mutableStateOf(b.repeat) }
    var before by remember(b.id) { mutableStateOf(b.remindDaysBefore) }
    var category by remember(b.id) { mutableStateOf(b.category) }
    var picking by remember(b.id) { mutableStateOf(false) }
    val paise = parsePaise(amount)
    SheetBody({
        if (given != null) IconButton(Ico.Trash, "Delete") { s.deleteBill(b) }
        MainButton("Save", Modifier.weight(1f), name.isNotBlank() && paise != null) {
            s.saveBill(b.copy(name = name.trim(), amount = paise!!, dueAt = due.noonMs(), anchorDay = if (due == b.dueAt.toDate()) b.anchorDay else due.day, repeat = repeat, remindDaysBefore = before, category = category))
        }
    }) {
        Txt(if (given == null) "New bill or reminder" else "Edit bill", Ui.t.title)
        Field(name, { name = it; if (given == null) category = guessCategory(it).takeIf { c -> c != "other" } ?: "bills" }, "What is it for? Rent, Netflix, EMI")
        Field(amount, { amount = it }, "Amount", keyboard = KeyboardType.Decimal, prefix = "₹")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Due ${due.friendly(today)}", icon = Ico.Calendar) { picking = !picking }
            if (picking) DayPicker(due, { due = it; picking = false }, today = today)
        }
        Column { Label("Repeats"); ScrollChips { listOf(Repeat.MONTHLY to "Every month", Repeat.WEEKLY to "Every week", Repeat.QUARTERLY to "Every 3 months", Repeat.HALF_YEARLY to "Every 6 months", Repeat.YEARLY to "Every year", Repeat.ONCE to "Once").forEach { (r, l) -> Chip(l, repeat == r) { repeat = r } } } }
        Column { Label("Remind me"); ScrollChips { listOf(0 to "On the day", 1 to "A day before", 3 to "3 days before", 7 to "A week before").forEach { (n, l) -> Chip(l, before == n) { before = n } } } }
        Column { Label("Category"); ScrollChips { w.categories.forEach { c -> Chip(c.label, category == c.id, icon = CATEGORY_ICONS[c.icon], color = catColor(c)) { category = c.id } } } }
    }
}

@Composable
fun ColumnScope.LoanSheet(sheet: Sheet.EditLoan, s: OutgoState, w: World) {
    val today = LocalToday.current
    val l = remember(sheet) { sheet.loan ?: Loan(OutgoState.newId(), sheet.person, LoanDirection.LENT, 0, nowMs()) }
    var person by remember(l.id) { mutableStateOf(l.person) }
    var amount by remember(l.id) { mutableStateOf(plain(l.amount)) }
    var direction by remember(l.id) { mutableStateOf(l.direction) }
    var note by remember(l.id) { mutableStateOf(l.note) }
    var due by remember(l.id) { mutableStateOf(l.dueAt?.toDate()) }
    var picking by remember(l.id) { mutableStateOf(false) }
    val paise = parsePaise(amount)
    SheetBody({
        if (sheet.loan != null) IconButton(Ico.Trash, "Delete") { s.deleteLoan(l) }
        MainButton("Save", Modifier.weight(1f), person.isNotBlank() && paise != null) {
            s.saveLoan(l.copy(person = person.trim(), amount = paise!!, direction = direction, note = note.trim(), dueAt = due?.noonMs()))
        }
    }) {
        Txt(if (sheet.loan == null) "Lent or borrowed" else "Edit", Ui.t.title)
        Segmented(listOf(LoanDirection.LENT to "They owe me", LoanDirection.BORROWED to "I owe them"), direction) { direction = it }
        AmountField(amount, { amount = it }, focus = false)
        Field(person, { person = it }, "Name")
        w.loans.map { it.person }.distinct().filter { it != person }.take(8).let { known -> if (known.isNotEmpty()) ScrollChips { known.forEach { p -> Chip(p, false, icon = Ico.User) { person = p } } } }
        Field(note, { note = it }, "What for?")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(due?.let { "Remind me ${it.friendly(today)}" } ?: "Remind me on a date", icon = Ico.Bell) { picking = !picking }
                if (due != null) GlassButton("Clear") { due = null; picking = false }
            }
            if (picking) DayPicker(due ?: today, { due = it; picking = false }, today = today)
        }
    }
}

@Composable
fun ColumnScope.PayLoanSheet(sheet: Sheet.PayLoan, s: OutgoState) {
    val l = sheet.loan
    var amount by remember(l.id) { mutableStateOf(plain(sheet.left)) }
    val paise = parsePaise(amount)
    val lent = l.direction == LoanDirection.LENT
    SheetBody({ MainButton(if (paise != null && paise < sheet.left) "Save part payment" else "Settle", Modifier.weight(1f), paise != null && paise <= sheet.left) { s.payLoan(l, paise!!, nowMs()) } }) {
        Txt(if (lent) "How much did ${l.person} pay back?" else "How much did you pay ${l.person}?", Ui.t.title)
        AmountField(amount, { amount = it }, focus = false)
        Txt("${money(sheet.left)} is left on this one.", Ui.t.body, Ui.c.soft)
    }
}

@Composable
fun ColumnScope.BudgetSheet(s: OutgoState, w: World) {
    var whole by remember { mutableStateOf(plain(w.budgets[""] ?: 0)) }
    val per = remember { w.categories.associate { it.id to mutableStateOf(plain(w.budgets[it.id] ?: 0)) } }
    SheetBody({
        MainButton("Save budget", Modifier.weight(1f), whole.isEmpty() || parsePaise(whole) != null) {
            s.setBudget("", parsePaise(whole))
            per.forEach { (id, v) -> val now = parsePaise(v.value); if (now != w.budgets[id]) s.setBudget(id, now) }
            s.sheet = null
        }
    }) {
        Txt("Monthly budget", Ui.t.title)
        AmountField(whole, { whole = it }, focus = false)
        Txt("Leave it empty for no budget. You can also set one for a single category. Outgo tells you at 80% and when it is used up.", Ui.t.small, Ui.c.soft)
        Group { Toggle("Carry over what is left", "Money you didn't spend moves to the next month. Overspending does too.", w.on(app.outgo.data.Keys.CARRY_OVER)) { s.toggle(app.outgo.data.Keys.CARRY_OVER) } }
        w.categories.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(c, 38.dp)
                Txt(c.label, Ui.t.name, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                Box(Modifier.weight(1f).glass(RoundedCornerShape(14.dp)).padding(12.dp)) {
                    var v by per.getValue(c.id)
                    BasicTextField(v, { x -> if (x.all { it.isDigit() || it == '.' }) v = x }, Modifier.fillMaxWidth().semantics { contentDescription = "Budget for ${c.label}" }, textStyle = Ui.t.amount.copy(color = Ui.c.text), singleLine = true, cursorBrush = SolidColor(Ui.c.spend), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        decorationBox = { inner -> Box { if (v.isEmpty()) Txt("No limit", Ui.t.label, Ui.c.faint); inner() } })
                }
            }
        }
    }
}

@Composable
fun ColumnScope.WatchAppsSheet(s: OutgoState, w: World) {
    val apps = remember { s.platform.installedApps() }
    var on by remember { mutableStateOf(w.settings[app.outgo.data.Keys.WATCHED].orEmpty().split(',').filter { it.isNotEmpty() }.toSet()) }
    var query by remember { mutableStateOf("") }
    SheetBody({ MainButton("Save", Modifier.weight(1f)) { s.set(app.outgo.data.Keys.WATCHED, on.joinToString(",")); s.sheet = null } }) {
        Txt("Watch more apps", Ui.t.title)
        Txt("Payment, bank, mail and message apps are watched already. Add any other app that tells you when you pay.", Ui.t.body, Ui.c.soft)
        Field(query, { query = it }, "Search apps")
        Group { apps.filter { query.isBlank() || it.second.contains(query.trim(), true) }.take(60).forEachIndexed { i, (pkg, name) -> if (i > 0) Line(); Toggle(name, null, pkg in on) { on = if (pkg in on) on - pkg else on + pkg } } }
    }
}
