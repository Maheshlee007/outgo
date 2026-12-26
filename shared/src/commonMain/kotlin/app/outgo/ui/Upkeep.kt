package app.outgo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.outgo.core.clock
import app.outgo.core.friendly
import app.outgo.core.guessCategory
import app.outgo.core.merchantKey
import app.outgo.core.parsePaise
import app.outgo.core.readSeveral
import app.outgo.core.rupees
import app.outgo.core.toDate
import app.outgo.core.toTime
import app.outgo.data.Fate
import app.outgo.data.Keys
import app.outgo.data.Kind
import app.outgo.data.SeenAlert
import app.outgo.data.Status
import app.outgo.data.Txn
import app.outgo.data.WordRule

// ---- sharing and typing ----

/** Dinner for four on your card: three quarters of it is not your spending. */
@Composable
fun ColumnScope.SplitSheet(t: Txn, s: OutgoState, w: World) {
    val typed = remember(t.id) { mutableStateMapOf<String, String>() }
    var people by remember(t.id) { mutableStateOf(listOf<String>()) }
    var name by remember(t.id) { mutableStateOf("") }
    // Equal parts, rounded down; what is left over is yours, so the parts always add up.
    val fixed = people.mapNotNull { p -> typed[p]?.let(::parsePaise) }.sum()
    val free = people.filter { typed[it].isNullOrEmpty() }
    val each = if (free.isEmpty()) 0 else (t.amount - fixed).coerceAtLeast(0) / (free.size + 1)
    val shares = people.map { it to (typed[it]?.takeIf { x -> x.isNotEmpty() }?.let { x -> parsePaise(x) ?: 0 } ?: each) }
    val mine = t.amount - shares.sumOf { it.second }
    fun add(p: String) { val n = p.trim(); if (n.isNotEmpty() && people.none { it.equals(n, true) }) people = people + n; name = "" }

    SheetBody({ MainButton("Save the split", Modifier.weight(1f), shares.isNotEmpty() && mine >= 0 && shares.all { it.second > 0 }) { s.split(t, shares) } }) {
        Txt("Split ${money(t.amount)}", Ui.t.title)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(name, { name = it }, "Who shared this?", Modifier.weight(1f))
            GlassButton("Add", icon = Ico.Plus) { add(name) }
        }
        val known = remember(w) { w.loans.map { it.person }.distinct().take(12) }
        if (known.any { it !in people }) Chips { known.filter { it !in people }.forEach { p -> Chip(p, false, icon = Ico.User) { add(p) } } }
        if (people.isNotEmpty()) Group {
            shares.forEachIndexed { i, (p, sum) ->
                if (i > 0) Line()
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Txt(p, Ui.t.name, max = 1); Txt("owes you ${money(sum)}", Ui.t.small, Ui.c.soft) }
                    Field(typed[p].orEmpty(), { typed[p] = it }, "Or exactly", Modifier.weight(0.8f), KeyboardType.Decimal, "₹")
                    IconButton(Ico.X, "Remove $p") { people = people - p; typed.remove(p) }
                }
            }
        }
        Txt(if (mine >= 0) "Your share is ${money(mine)}. Only that counts as your spending." else "That is more than the whole payment.", Ui.t.body, if (mine >= 0) Ui.c.soft else Ui.c.spend)
    }
}

/** "tea 20, auto 100, lunch 250" at the end of a day, in one go. */
@Composable
fun ColumnScope.SeveralSheet(s: OutgoState, w: World) {
    var text by remember { mutableStateOf("") }
    val list = remember(text) { if (text.isBlank()) null else readSeveral(text) }
    SheetBody({ MainButton(if (list == null || list.size < 2) "Add" else "Add ${list.size}", Modifier.weight(1f), list != null) { s.addSeveral(list!!) } }) {
        Txt("Several at once", Ui.t.title)
        Field(text, { text = it }, "What and how much, with commas between", lines = 4)
        if (list == null) Txt("For example: tea 20, auto 100, lunch 250. They are added as cash, for today.", Ui.t.body, Ui.c.soft)
        else Group {
            list.forEachIndexed { i, (name, paise) ->
                if (i > 0) Line()
                val c = w.category(w.rules[merchantKey(name)]?.category ?: guessCategory(name))
                Row(Modifier.fillMaxWidth().padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CategoryIcon(c, 36.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Txt(name.ifEmpty { "Expense" }, Ui.t.name, max = 1); Txt(c.label, Ui.t.small, Ui.c.soft) }
                    Txt(money(paise), Ui.t.amount)
                }
            }
        }
    }
}

// ---- shops and rules ----

@Composable
fun RulesScreen(s: OutgoState, w: World) {
    val shops = w.rules.values.filter { it.alwaysAdd || it.ignore }.sortedBy { it.name ?: it.key }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item { ScreenBar("Shops and rules", s::back) }
        item { Txt("Outgo also remembers the category you last gave each shop. That needs no rule.", Ui.t.body, Ui.c.soft, Modifier.padding(horizontal = 20.dp)) }
        item { SectionTitle("When a message says…", Modifier.padding(20.dp, 14.dp, 20.dp, 4.dp)) }
        if (w.wordRules.isNotEmpty()) item {
            Group(Modifier.padding(horizontal = 20.dp)) {
                w.wordRules.forEachIndexed { i, r -> if (i > 0) Line(); RowItem(Ico.Tag, r.words, then(r, w)) { s.sheet = Sheet.EditRule(r) } }
            }
        }
        item { GlassButton("New rule", Modifier.padding(20.dp, 10.dp).fillMaxWidth(), Ico.Plus) { s.sheet = Sheet.EditRule(null) } }
        if (shops.isNotEmpty()) {
            item { SectionTitle("Shops", Modifier.padding(20.dp, 14.dp, 20.dp, 4.dp)) }
            item {
                Group(Modifier.padding(horizontal = 20.dp)) {
                    shops.forEachIndexed { i, r ->
                        if (i > 0) Line()
                        // The rule only keeps a squeezed key; the name comes from the payments.
                        val name = r.name ?: w.txns.firstOrNull { merchantKey(it.merchant) == r.key }?.merchant ?: r.key.replaceFirstChar { it.uppercase() }
                        RowItem(Ico.Store, name, if (r.ignore) "Never recorded" else "Always added", end = { Txt("Ask again", Ui.t.label, Ui.c.info) }) { s.forgetRule(r) }
                    }
                }
            }
        }
    }
}

private fun then(r: WordRule, w: World): String = when {
    r.ignore -> "Never record it"
    r.kind == Kind.TRANSFER -> "My own money, not spending"
    else -> "File under ${w.category(r.category ?: "other").label}"
}

@Composable
fun ColumnScope.RuleSheet(given: WordRule?, s: OutgoState, w: World) {
    val r = remember(given?.id) { given ?: WordRule(OutgoState.newId(), "") }
    var words by remember(r.id) { mutableStateOf(r.words) }
    var what by remember(r.id) { mutableStateOf(if (r.ignore) 2 else if (r.kind == Kind.TRANSFER) 1 else 0) }
    var category by remember(r.id) { mutableStateOf(r.category ?: "groceries") }
    val ok = words.split(',').any { it.trim().length >= 2 }
    SheetBody({
        if (given != null) IconButton(Ico.Trash, "Delete") { s.deleteRule(r) }
        MainButton("Save", Modifier.weight(1f), ok) { s.saveRule(r.copy(words = words.trim(), category = category.takeIf { what == 0 }, kind = Kind.TRANSFER.takeIf { what == 1 }, ignore = what == 2)) }
    }) {
        Txt("When a message says…", Ui.t.title)
        Field(words, { words = it }, "Any of these words, commas between")
        Txt("The words are looked for in the shop's name and in the whole message. Payments already recorded don't change.", Ui.t.small, Ui.c.soft)
        Chips { listOf("File it under…", "It's my own money", "Never record it").forEachIndexed { i, l -> Chip(l, what == i) { what = i } } }
        if (what == 0) Chips { w.categories.forEach { c -> Chip(c.label, category == c.id, icon = CATEGORY_ICONS[c.icon], color = catColor(c)) { category = c.id } } }
    }
}

// ---- what was read, what was removed ----

@Composable
fun LogScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    val seen by s.seenAlerts.collectAsState(null)
    val list = seen ?: return
    val unread = list.filter { it.fate == Fate.UNREAD && it.text != null }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item { ScreenBar("What Outgo read", s::back) }
        item { Txt("Every alert about money from the last 30 days, and what became of it.", Ui.t.body, Ui.c.soft, Modifier.padding(horizontal = 20.dp)) }
        if (list.isEmpty()) item { Empty(Ico.MessageSquare, "Nothing read yet", if (s.access.nothing) "Turn on SMS or app alerts in Settings first." else "It fills up with the next bank message.") }
        if (unread.isNotEmpty()) {
            item { SectionTitle("Couldn't be read", Modifier.padding(20.dp, 14.dp, 20.dp, 4.dp)) }
            items(unread, key = { "u" + it.id }) { a -> Unread(a, s, today) }
        }
        list.filter { it !in unread }.groupBy { it.at.toDate() }.forEach { (d, day) ->
            item(key = "d$d") { SectionTitle(d.friendly(today), Modifier.padding(20.dp, 14.dp, 20.dp, 0.dp)) }
            items(day, key = { it.id }) { a ->
                Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (a.source == "sms") Ico.MessageSquare else if (a.source == "email") Ico.Mail else Ico.Smartphone, null, tint = Ui.c.faint, size = 20.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Txt(fateWords(a.fate), Ui.t.name, if (a.fate == Fate.ASKED || a.fate == Fate.ADDED) Ui.c.left else Ui.c.text)
                        Txt(listOfNotNull(a.who, senderName(a), a.at.toTime().clock()).joinToString(", "), Ui.t.small, Ui.c.soft, max = 1)
                    }
                    a.amount?.takeIf { it > 0 }?.let { Txt(money(it), Ui.t.amount, Ui.c.soft) }
                }
            }
        }
    }
}

@Composable
private fun Unread(a: SeenAlert, s: OutgoState, today: kotlinx.datetime.LocalDate) = Column(Modifier.padding(20.dp, 6.dp).glass(RoundedCornerShape(22.dp)).padding(16.dp)) {
    Txt("${senderName(a)}, ${a.at.toDate().friendly(today)}", Ui.t.small, Ui.c.soft)
    SelectionContainer { Txt(a.text.orEmpty(), Ui.t.body, modifier = Modifier.padding(top = 6.dp)) }
    Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
        GlassButton("Not a payment", Modifier.weight(1f)) { s.forgetAlert(a) }
        MainButton("Add it", Modifier.weight(1f)) { s.forgetAlert(a); s.sheet = Sheet.Edit(null) }
    }
    Txt("Share it without the numbers, to get it supported", Ui.t.label, Ui.c.info, Modifier.padding(top = 4.dp).tap { s.platform.shareText(a.text.orEmpty().hideNumbers()) }.padding(vertical = 10.dp))
}

/** Digits become 0, so the shape of the message stays and nothing in it is yours. Names stay; the share sheet shows them before sending. */
private fun String.hideNumbers() = replace(Regex("\\d"), "0")

private fun senderName(a: SeenAlert) = when (a.source) { "sms" -> a.sender; "email" -> "an email"; else -> "an app" }

private fun fateWords(f: Fate) = when (f) {
    Fate.ASKED -> "Put in your inbox"
    Fate.ADDED -> "Added"
    Fate.JOINED -> "Same payment, seen again"
    Fate.REPEATED -> "Read before"
    Fate.INCOME -> "Money in, which you don't track"
    Fate.OWN -> "Your own money, moved"
    Fate.NEVER -> "Left out, as you asked"
    Fate.AUTOPAY -> "Autopay, put among your bills"
    Fate.BALANCE -> "Your balance"
    Fate.CODE -> "A one-time code"
    Fate.FAILED -> "A payment that failed"
    Fate.REQUEST -> "A request for money"
    Fate.LATER -> "Due later, not paid yet"
    Fate.OFFER -> "An offer"
    Fate.REFUND -> "A refund it couldn't match"
    Fate.OTHER -> "Something else"
    Fate.UNREAD -> "Couldn't be read"
}

@Composable
fun RemovedScreen(s: OutgoState, w: World) {
    val today = LocalToday.current
    val gone = remember(w) { w.txns.filter { it.status == Status.DISMISSED && it.kind != Kind.INCOME } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item { ScreenBar("Removed payments", s::back) }
        if (gone.isEmpty()) item { Empty(Ico.Trash, "Nothing removed", "Payments you delete, or say are not an expense, can be put back from here.") }
        gone.groupBy { it.at.toDate() }.forEach { (d, list) ->
            item(key = "d$d") { SectionTitle(d.friendly(today), Modifier.padding(20.dp, 14.dp, 20.dp, 0.dp)) }
            items(list, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().padding(end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { TxnRow(t, w) { s.sheet = Sheet.Edit(t) } }
                    GlassButton("Put back") { s.putBack(t) }
                }
            }
        }
    }
}

// ---- settings that need more than a switch ----

@Composable
fun ColumnScope.MeSheet(s: OutgoState, w: World) {
    var me by remember { mutableStateOf(w.settings[Keys.ME].orEmpty()) }
    SheetBody({ MainButton("Save", Modifier.weight(1f)) { s.set(Keys.ME, me.trim()); s.sheet = null } }) {
        Txt("Your name and UPI ids", Ui.t.title)
        Txt("Money you send yourself is then not counted as spending. Write your name as your bank does, and every UPI id you have.", Ui.t.body, Ui.c.soft)
        Field(me, { me = it }, "Commas between: Arun Kumar, arun@okaxis", lines = 3, keyboard = KeyboardType.Email)
        Txt("Your first UPI id is also added when you remind someone to pay you back.", Ui.t.small, Ui.c.soft)
    }
}

@Composable
fun ColumnScope.MonthStartSheet(s: OutgoState, w: World) {
    var day by remember { mutableStateOf(w.startDay) }
    SheetBody({ MainButton("Save", Modifier.weight(1f)) { s.set(Keys.MONTH_START, "$day"); s.sheet = null } }) {
        Txt("Your month starts on the…", Ui.t.title)
        Txt("Pick the day your salary comes. Budgets, totals and comparisons then run from one payday to the next.", Ui.t.body, Ui.c.soft)
        Chips { (1..31).forEach { d -> Chip("$d", day == d) { day = d } } }
        if (day > 28) Txt("In shorter months it starts on the last day.", Ui.t.small, Ui.c.soft)
    }
}

/** What each maker calls the switch that lets an app keep working. Collected from UPI Expense Tracker's OemGuide.kt and the makers' own menus. */
private fun makerSteps(maker: String): String? = when {
    listOf("xiaomi", "redmi", "poco").any { it in maker } -> "On Xiaomi, Redmi and Poco: open App info for Outgo, turn on “Autostart”, and set Battery saver to “No restrictions”. After a restart, check that App and email alerts is still on; these phones can switch it off."
    listOf("oppo", "realme", "oneplus").any { it in maker } -> "On Oppo, Realme and OnePlus: open App info for Outgo, then Battery usage, and allow background activity and auto launch."
    listOf("vivo", "iqoo").any { it in maker } -> "On Vivo and iQOO: open App info for Outgo, then Battery, and allow high background power use. Also turn on Autostart under Permissions."
    "samsung" in maker -> "On Samsung: open App info for Outgo, then Battery, and choose “Unrestricted”. If installing was refused, Auto Blocker in Security was the reason."
    listOf("huawei", "honor").any { it in maker } -> "On Huawei and Honor: open App info for Outgo, then App launch, turn off automatic management and allow all three switches."
    else -> null
}

@Composable
fun ColumnScope.KeepRunningSheet(s: OutgoState) {
    val a = s.access
    SheetBody({ GlassButton("Open App info", Modifier.weight(1f)) { s.platform.openAppInfo() }; if (!a.awake) MainButton("Allow", Modifier.weight(1f)) { s.platform.askBattery() } }) {
        Txt("Keep Outgo awake", Ui.t.title)
        Txt(
            if (a.awake) "Android is not holding Outgo back. If payments are still missed, your phone's maker may have its own switch."
            else "To save battery, Android may put Outgo to sleep and then alerts are missed. Find Outgo in the list that opens and choose “Don't optimise”. It uses next to nothing.",
            Ui.t.body, Ui.c.soft,
        )
        makerSteps(s.platform.maker)?.let { Txt(it, Ui.t.body, modifier = Modifier.glass(RoundedCornerShape(20.dp)).padding(16.dp)) }
    }
}

@Composable
fun ColumnScope.DailyBackupSheet(s: OutgoState, w: World) {
    val folder = w.settings[Keys.BACKUP_FOLDER].orEmpty()
    var password by remember { mutableStateOf(w.settings[Keys.BACKUP_PASSWORD].orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    val at = w.settings[Keys.BACKUP_AT]?.toLongOrNull()
    SheetBody({
        if (folder.isEmpty()) MainButton("Choose a folder", Modifier.weight(1f)) { s.set(Keys.BACKUP_PASSWORD, password); s.platform.pickFolder { uri, _ -> s.set(Keys.BACKUP_FOLDER, uri) } }
        else {
            GlassButton("Turn off", Modifier.weight(1f)) { s.set(Keys.BACKUP_FOLDER, ""); s.sheet = null }
            MainButton(if (busy) "Saving…" else "Save one now", Modifier.weight(1f), !busy) { busy = true; s.set(Keys.BACKUP_PASSWORD, password); s.platform.backUpNow { ok -> busy = false; s.notice = Notice(if (ok) "Backup saved" else "That didn't work. Choose the folder again.") } }
        }
    }) {
        Txt("Backup every day", Ui.t.title)
        Txt("Outgo keeps everything on this phone only. A copy in a folder saves you if the phone is lost or the app is removed. Pick a folder that your phone copies to a cloud or a computer, and the copy leaves the phone too.", Ui.t.body, Ui.c.soft)
        Field(password, { password = it }, "Password for the file, if you want one", secret = true)
        Txt(if (password.isEmpty()) "Without a password, anyone who opens the file can read it." else "Write it down. Nobody can open the backup without it, and Outgo can't look it up for you.", Ui.t.small, if (password.isEmpty()) Ui.c.soft else Ui.c.due)
        if (folder.isNotEmpty()) Txt(
            when { w.on(Keys.BACKUP_FAILED) -> "The last backup didn't work. Choose the folder again."; at != null -> "Last saved ${at.toDate().friendly(LocalToday.current)}, ${at.toTime().clock()}. The three newest are kept."; else -> "The first one is made tonight." },
            Ui.t.name, if (w.on(Keys.BACKUP_FAILED)) Ui.c.spend else Ui.c.left,
        )
    }
}

@Composable
fun ColumnScope.UnlockSheet(file: String, s: OutgoState) {
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    SheetBody({ MainButton(if (busy) "Opening…" else "Open", Modifier.weight(1f), password.isNotEmpty() && !busy) { busy = true; s.unlockBackup(file, password) { ok -> busy = false; wrong = !ok } } }) {
        Txt("This backup is locked", Ui.t.title)
        Field(password, { password = it; wrong = false }, "Its password", secret = true)
        if (wrong) Txt("That password doesn't open it.", Ui.t.body, Ui.c.spend)
    }
}

/** What to say about catching payments, worst first, or null when all is well. */
fun trouble(a: Access): Pair<String, String>? = when {
    a.nothing -> "Payments aren't being caught" to "Turn on SMS or app alerts in Settings."
    a.alerts && !a.listening -> "App alerts have stopped arriving" to "In Settings, turn App and email alerts off and on again."
    else -> null
}
