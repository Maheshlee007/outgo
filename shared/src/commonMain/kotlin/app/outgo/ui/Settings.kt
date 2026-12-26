package app.outgo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.outgo.data.Keys

@Composable
fun SettingsScreen(s: OutgoState, w: World) {
    val p = s.platform
    var stuck by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = bottomInset())) {
        item { ScreenBar("Settings", s::back) }
        section("When a payment is found") {
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                Segmented(listOf(false to "Ask me first", true to "Add it for me"), w.on(Keys.AUTO_ADD)) { s.set(Keys.AUTO_ADD, if (it) "1" else "0") }
                Txt(
                    if (w.on(Keys.AUTO_ADD)) "Payments are added at once and you get a note you can tap to change. If two alerts might be one payment, you are still asked."
                    else "Each payment waits in your inbox for a yes. For shops you trust, turn on “Always add” when you add a payment.",
                    Ui.t.small, Ui.c.soft,
                )
                Group { RowItem(Ico.Store, "Shops and rules", "Always add, never record, file by words") { s.open(Route.Rules) } }
            }
        }
        if (p.canReadAlerts) section("Catching payments") {
            Group(Modifier.padding(horizontal = 20.dp)) {
                AccessRow(Ico.MessageSquare, "Bank SMS", "Messages from banks, never from people", s.access.sms) { p.askSms() }
                Line()
                AccessRow(Ico.Mail, "App and email alerts", "Payment apps, bank apps and bank emails", s.access.alerts) { p.openNotificationAccess() }
                Line()
                AccessRow(Ico.Bell, "Tell me when one is found", "And before bills are due", s.access.notify) { p.askNotify() }
                Line()
                RowItem(Ico.ShieldCheck, "Keep Outgo awake", if (s.access.awake) "So that no alert is missed" else "Android may put it to sleep", if (s.access.awake) Ui.c.soft else Ui.c.due) { s.sheet = Sheet.KeepRunning }
                Line()
                RowItem(Ico.MessageSquare, "What Outgo read", "And why something was left out") { s.open(Route.Log) }
                Line()
                RowItem(Ico.Plus, "Watch more apps", "Any app that tells you when you pay") { s.sheet = Sheet.WatchApps }
                if (s.access.sms) { Line(); RowItem(Ico.History, "Find past payments", "Reads the last 30 days of bank SMS") { s.readOldSms() } }
            }
            Txt("A switch is greyed out?", Ui.t.label, Ui.c.info, Modifier.padding(start = 12.dp, top = 6.dp).tap { stuck = !stuck }.padding(10.dp))
            if (stuck) Column(Modifier.padding(horizontal = 20.dp).glass(RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Txt("Android holds these back for apps installed outside the Play Store. Open App info, tap the three dots at the top right, choose “Allow restricted settings”, then come back and try again.", Ui.t.body, Ui.c.soft)
                GlassButton("Open App info") { p.openAppInfo() }
            }
        }
        section("Money") {
            Group(Modifier.padding(horizontal = 20.dp)) {
                RowItem(Ico.Wallet, "Monthly budget", w.budgets[""]?.let { money(it) } ?: "Not set") { s.sheet = Sheet.EditBudget }
                Line()
                RowItem(Ico.CreditCard, "Accounts and cards", when (w.accounts.size) { 0 -> "They add themselves as alerts arrive"; 1 -> "1 account"; else -> "${w.accounts.size} accounts" }) { s.tab(Route.Dues) }
                Line()
                RowItem(Ico.Calendar, "Your month starts on", if (w.startDay == 1) "The 1st" else "Day ${w.startDay}") { s.sheet = Sheet.MonthStart }
                Line()
                RowItem(Ico.User, "Your name and UPI ids", "So paying yourself isn't spending") { s.sheet = Sheet.Me }
                Line()
                Toggle("Check against my bank balance", "Tells you when money left without an alert", w.settings[Keys.CHECK_BALANCE] != "0") { s.set(Keys.CHECK_BALANCE, if (w.settings[Keys.CHECK_BALANCE] == "0") "1" else "0") }
                Line()
                Toggle("Track money coming in", "Salary and transfers to you. They never lower what you spent.", w.on(Keys.TRACK_INCOME)) { s.toggle(Keys.TRACK_INCOME) }
                Line()
                Toggle("Remind me about dues", "Bills, card dues and lent money", w.settings[Keys.REMIND] != "0") { s.set(Keys.REMIND, if (w.settings[Keys.REMIND] == "0") "1" else "0") }
            }
            Txt("Tell me what I spent", Ui.t.small, Ui.c.soft, Modifier.padding(start = 22.dp, top = 14.dp, bottom = 6.dp))
            Segmented(listOf("" to "Never", "daily" to "Every evening", "weekly" to "Sundays"), w.settings[Keys.RECAP].orEmpty(), Modifier.padding(horizontal = 20.dp)) { s.set(Keys.RECAP, it) }
        }
        section("Privacy and look") {
            Group(Modifier.padding(horizontal = 20.dp)) {
                if (p.canLock()) { Toggle("Lock Outgo", "Opens with your fingerprint, face or phone PIN", w.on(Keys.APP_LOCK)) { s.toggle(Keys.APP_LOCK) }; Line() }
                Toggle("Hide amounts", "For opening the app in company", w.on(Keys.HIDE_AMOUNTS)) { s.toggle(Keys.HIDE_AMOUNTS) }
            }
            Segmented(listOf("" to "Like my phone", "dark" to "Dark", "light" to "Light"), w.settings[Keys.THEME].orEmpty(), Modifier.padding(20.dp, 12.dp, 20.dp, 0.dp)) { s.set(Keys.THEME, it) }
        }
        section("Your data") {
            Group(Modifier.padding(horizontal = 20.dp)) {
                RowItem(Ico.History, "Backup every day", if (w.settings[Keys.BACKUP_FOLDER].isNullOrEmpty()) "Off. Your data is on this phone only." else if (w.on(Keys.BACKUP_FAILED)) "The last one didn't work" else "On", if (w.settings[Keys.BACKUP_FOLDER].isNullOrEmpty() || w.on(Keys.BACKUP_FAILED)) Ui.c.due else Ui.c.left) { s.sheet = Sheet.DailyBackup }
                Line()
                RowItem(Ico.Trash, "Removed payments", "Put one back") { s.open(Route.Removed) }
                Line()
                RowItem(Ico.Upload, "Save a backup", "One file with everything. Keep it somewhere safe.") { s.exportBackup() }
                Line()
                RowItem(Ico.Download, "Restore a backup", "From Outgo or SplitTrip") { s.importBackup() }
                Line()
                RowItem(Ico.Receipt, "Save as a spreadsheet", "CSV, for Excel or Google Sheets") { s.exportCsv() }
            }
            Txt("Outgo has no internet permission, so it can't send your messages or payments anywhere. They are only copied when you save or share a file, or by Android's own encrypted phone backup if you use it.", Ui.t.small, Ui.c.soft, Modifier.padding(20.dp, 12.dp))
            Txt("Outgo ${p.version}", Ui.t.small, Ui.c.faint, Modifier.padding(horizontal = 20.dp))
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(title: String, content: @Composable () -> Unit) {
    item { SectionTitle(title, Modifier.padding(20.dp, 18.dp, 20.dp, 4.dp)) }
    item { Column { content() } }
}

@Composable
private fun AccessRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, on: Boolean, ask: () -> Unit) =
    RowItem(icon, title, detail, if (on) Ui.c.left else Ui.c.due, { Txt(if (on) "On" else "Turn on", Ui.t.label, if (on) Ui.c.left else Ui.c.due) }, ask)

/** First run: what it does, what it needs for that, and a way in without granting anything. */
@Composable
fun Welcome(s: OutgoState) {
    val p = s.platform
    Column(Modifier.fillMaxSize().padding(top = topInset()).navigationBarsPadding().padding(horizontal = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(36.dp))
            Txt("Outgo", Ui.t.hero)
            Txt("Pay however you like. Outgo notices and writes it down.", Ui.t.heading, Ui.c.soft, Modifier.padding(top = 6.dp, bottom = 28.dp))
            if (p.canReadAlerts) {
                Group {
                    AccessRow(Ico.MessageSquare, "Bank SMS", "Reads messages from banks, never from people", s.access.sms) { p.askSms() }
                    Line()
                    AccessRow(Ico.Mail, "App and email alerts", "Catches small payments that banks no longer text about", s.access.alerts) { p.openNotificationAccess() }
                    Line()
                    AccessRow(Ico.Bell, "Tell me", "Asks about each payment and reminds you of dues", s.access.notify) { p.askNotify() }
                }
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ico.ShieldCheck, null, tint = Ui.c.left)
                    Txt("Everything stays on this phone. Outgo has no internet permission.", Ui.t.body, Ui.c.soft, Modifier.padding(start = 12.dp))
                }
                if (!s.access.all) Txt("If a switch is greyed out, open App info, tap the three dots and choose “Allow restricted settings”.", Ui.t.small, Ui.c.faint, Modifier.padding(top = 14.dp).tap { p.openAppInfo() }.padding(vertical = 8.dp))
            }
            GlassButton("I have a backup from Outgo or SplitTrip", Modifier.padding(top = 18.dp).fillMaxWidth(), Ico.Download) { s.importBackup() }
        }
        MainButton(if (s.access.nothing) "Start without these" else "Start", Modifier.fillMaxWidth().padding(vertical = 18.dp)) { s.set(Keys.WELCOMED, "1") }
    }
}

@Composable
fun LockScreen(theme: String?, onUnlock: () -> Unit) = OutgoTheme(theme) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), Alignment.Center) {
        Backdrop(Modifier.fillMaxSize())
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Icon(Ico.Lock, null, size = 40.dp)
            Txt("Outgo is locked", Ui.t.title)
            MainButton("Unlock", onClick = onUnlock)
        }
    }
}
