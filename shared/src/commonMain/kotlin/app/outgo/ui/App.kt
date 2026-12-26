package app.outgo.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.outgo.core.nowMs
import app.outgo.core.rupees
import app.outgo.core.toDate
import app.outgo.data.Keys
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

val LocalToday = staticCompositionLocalOf<LocalDate> { error("no today") }
private val LocalHidden = staticCompositionLocalOf { false }

/** An amount, or dots when you have hidden them. */
@Composable
fun money(paise: Long, prefix: String = ""): String = if (LocalHidden.current) "₹••••" else prefix + rupees(paise)

@Composable
fun OutgoApp(s: OutgoState, today: LocalDate = nowMs().toDate()) {
    val world by s.world.collectAsState()
    OutgoTheme(world?.settings?.get(Keys.THEME)) {
        val haze = remember { HazeState() }
        val focus = LocalFocusManager.current
        Box(Modifier.fillMaxSize().background(Ui.c.deep)) {
            val w = world ?: return@Box
            CompositionLocalProvider(LocalToday provides today, LocalHidden provides w.on(Keys.HIDE_AMOUNTS)) {
                if (!w.on(Keys.WELCOMED)) {
                    Backdrop(Modifier.fillMaxSize())
                    Welcome(s)
                } else {
                    Box(Modifier.fillMaxSize().hazeSource(haze)) {
                        Backdrop(Modifier.fillMaxSize())
                        AnimatedContent(s.here, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(90)) }) { r -> Screen(r, s, w) }
                    }
                    // Keeps the clock readable when a screen has scrolled under it.
                    Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).frosted(haze).background(Brush.verticalGradient(listOf(Ui.c.base.copy(alpha = 0.5f), Color.Transparent))))
                    NavBar(s, haze, Modifier.align(Alignment.BottomCenter))
                    BottomSheet(s.sheet, haze, { focus.clearFocus(); s.sheet = null }) { SheetContent(it, s, w) }
                }
                Toast(s, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun Screen(r: Route, s: OutgoState, w: World) = when (r) {
    Route.Home -> HomeScreen(s, w)
    Route.Activity -> ActivityScreen(s, w)
    Route.Insights -> InsightsScreen(s, w)
    Route.Dues -> DuesScreen(s, w)
    Route.Inbox -> InboxScreen(s, w)
    Route.Settings -> SettingsScreen(s, w)
    Route.Removed -> RemovedScreen(s, w)
    Route.Log -> LogScreen(s, w)
    Route.Rules -> RulesScreen(s, w)
    is Route.Card -> CardScreen(r.accountId, s, w)
    is Route.Person -> PersonScreen(r.name, s, w)
}

@Composable
private fun ColumnScope.SheetContent(sheet: Sheet, s: OutgoState, w: World) = when (sheet) {
    is Sheet.Edit -> EditSheet(sheet.txn, s, w)
    is Sheet.EditBill -> BillSheet(sheet.bill, s, w)
    is Sheet.EditLoan -> LoanSheet(sheet, s, w)
    is Sheet.PayLoan -> PayLoanSheet(sheet, s)
    is Sheet.EditAccount -> AccountSheet(sheet.account, s)
    Sheet.EditBudget -> BudgetSheet(s, w)
    Sheet.WatchApps -> WatchAppsSheet(s, w)
    is Sheet.Split -> SplitSheet(sheet.txn, s, w)
    Sheet.Several -> SeveralSheet(s, w)
    is Sheet.EditRule -> RuleSheet(sheet.rule, s, w)
    Sheet.Me -> MeSheet(s, w)
    Sheet.MonthStart -> MonthStartSheet(s, w)
    Sheet.KeepRunning -> KeepRunningSheet(s)
    Sheet.DailyBackup -> DailyBackupSheet(s, w)
    is Sheet.Unlock -> UnlockSheet(sheet.sealed, s)
}

/** Screens scroll behind the status bar and the floating bar, so they pad their own ends. */
@Composable
fun topInset(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp

@Composable
fun bottomInset(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 104.dp

@Composable
private fun Modifier.frosted(haze: HazeState): Modifier {
    val style = remember { HazeBlurStyle { blurRadius(26.dp); noiseFactor(0f) } }
    return hazeBlur(input = remember(haze) { HazeInput.Sources(haze) }, style = style)
}

@Composable
private fun NavBar(s: OutgoState, haze: HazeState, modifier: Modifier) {
    val shape = RoundedCornerShape(30.dp)
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 520.dp).fillMaxWidth().height(70.dp)
            .clip(shape).frosted(haze).background(Ui.c.base.copy(alpha = if (Ui.c.dark) 0.55f else 0.62f)).glass(shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab(Ico.House, "Home", s, Route.Home)
        Tab(Ico.Receipt, "Activity", s, Route.Activity)
        Box(Modifier.weight(1f), Alignment.Center) {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(Ui.c.spend).tap { s.sheet = Sheet.Edit(null) }, Alignment.Center,
            ) { Icon(Ico.Plus, "Add an expense", tint = Ui.c.onSpend, size = 26.dp) }
        }
        Tab(Ico.ChartPie, "Insights", s, Route.Insights)
        Tab(Ico.CalendarClock, "Dues", s, Route.Dues)
    }
}

@Composable
private fun RowScope.Tab(icon: ImageVector, label: String, s: OutgoState, r: Route) {
    val on = s.here == r || r == Route.Dues && (s.here is Route.Card || s.here is Route.Person)
    Column(
        Modifier.weight(1f).height(70.dp).clip(RoundedCornerShape(24.dp)).tap(role = Role.Tab) { s.tab(r) }.semantics { selected = on },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = if (on) Ui.c.text else Ui.c.faint, size = 23.dp)
        Txt(label, Ui.t.small, if (on) Ui.c.text else Ui.c.faint, max = 1)
    }
}

@Composable
private fun BottomSheet(sheet: Sheet?, haze: HazeState, onClose: () -> Unit, content: @Composable ColumnScope.(Sheet) -> Unit) {
    // Keeps showing the last sheet while it slides away.
    var shown by remember { mutableStateOf(sheet) }
    if (sheet != null) shown = sheet
    AnimatedVisibility(sheet != null, enter = fadeIn(tween(140)), exit = fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).pointerInput(Unit) { detectTapGestures { onClose() } })
    }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding(), Alignment.BottomCenter) {
        val tallest = maxHeight - topInset() - 12.dp
        AnimatedVisibility(sheet != null, enter = slideInVertically(tween(260)) { it }, exit = slideOutVertically(tween(180)) { it }) {
            val shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(max = tallest).clip(shape).frosted(haze).background(Ui.c.sheet)
                    .border(1.dp, Brush.verticalGradient(listOf(Ui.c.edge, Color.Transparent)), shape)
                    .pointerInput(Unit) { detectTapGestures { } }, // taps on the sheet must not reach the scrim
            ) {
                var pulled by remember { mutableStateOf(0f) }
                Box(
                    Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
                        detectVerticalDragGestures(onDragEnd = { if (pulled > 60) onClose(); pulled = 0f }) { _, dy -> pulled += dy }
                    },
                    Alignment.Center,
                ) { Box(Modifier.size(40.dp, 5.dp).clip(CircleShape).background(Ui.c.faint.copy(alpha = 0.6f))) }
                shown?.let { content(it) }
            }
        }
    }
}

/** The frame every sheet uses: the form scrolls, the buttons stay in reach of your thumb. */
@Composable
fun ColumnScope.SheetBody(buttons: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(18.dp), content = content)
    Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 14.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, buttons)
}

@Composable
private fun Toast(s: OutgoState, modifier: Modifier) {
    val n = s.notice
    var shown by remember { mutableStateOf(n) }
    if (n != null) shown = n
    LaunchedEffect(n) { if (n != null) { delay(if (n.action != null) 6000 else 3500); if (s.notice === n) s.notice = null } }
    AnimatedVisibility(n != null, modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 96.dp), fadeIn() + slideInVertically { it / 2 }, fadeOut()) {
        shown?.let { m ->
            Row(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ui.c.text).padding(start = 18.dp, end = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(m.text, Ui.t.label, Ui.c.deep, Modifier.weight(1f).padding(vertical = 15.dp))
                if (m.action != null) Txt(m.action, Ui.t.name, if (Ui.c.dark) Color(0xFFB3301B) else Color(0xFFFF9A89), Modifier.clip(RoundedCornerShape(12.dp)).tap { s.notice = null; m.onAction() }.padding(14.dp))
            }
        }
    }
}
