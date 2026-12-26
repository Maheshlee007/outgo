package app.outgo.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.outgo.core.Category
import app.outgo.core.clampDay
import app.outgo.core.daysInMonth
import app.outgo.core.firstOfMonth
import app.outgo.core.monthName
import app.outgo.core.plusMonths
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

@Composable
fun Txt(
    text: String, style: TextStyle = Ui.t.body, color: Color = Ui.c.text, modifier: Modifier = Modifier,
    max: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified,
) = BasicText(text, modifier, style.copy(color = color, textAlign = align), overflow = TextOverflow.Ellipsis, maxLines = max)

/** [label] is read out by TalkBack; null when the words next to it already say it. */
@Composable
fun Icon(icon: ImageVector, label: String?, modifier: Modifier = Modifier, tint: Color = Ui.c.text, size: Dp = 22.dp) = Box(
    modifier.size(size).then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .paint(rememberVectorPainter(icon), colorFilter = ColorFilter.tint(tint)),
)

/**
 * A pane of glass: lighter at the top edge where the light catches it. The blurred kind is only used where something scrolls
 * underneath ([frosted]); over the still backdrop a blur would cost battery and look the same.
 */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp), strong: Boolean = false): Modifier {
    val c = Ui.c
    val fill = if (strong) c.glassStrong else c.glass
    return clip(shape)
        .background(Brush.verticalGradient(listOf(fill, fill.copy(alpha = fill.alpha * 0.62f))))
        .border(1.dp, Brush.verticalGradient(listOf(c.edge, c.edge.copy(alpha = c.edge.alpha * 0.25f))), shape)
}

@Composable
fun Modifier.tap(label: String? = null, role: Role = Role.Button, enabled: Boolean = true, onHold: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    return if (onHold == null) clickable(touch, ripple(), enabled, label, role, onClick)
    else combinedClickable(interactionSource = touch, indication = ripple(), enabled = enabled, onClickLabel = label, role = role, onLongClickLabel = "Select", onLongClick = onHold, onClick = onClick)
}

/** The one loud button on a screen. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.defaultMinSize(minHeight = 52.dp).clip(RoundedCornerShape(17.dp)).background(if (enabled) Ui.c.spend else Ui.c.glassStrong)
        .tap(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    Alignment.Center,
) { Txt(text, Ui.t.name, if (enabled) Ui.c.onSpend else Ui.c.faint, max = 2, align = TextAlign.Center) }

@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = Ui.c.text, onClick: () -> Unit) = Row(
    modifier.defaultMinSize(minHeight = 52.dp).glass(RoundedCornerShape(17.dp), strong = true).tap(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    Arrangement.Center, Alignment.CenterVertically,
) {
    if (icon != null) { Icon(icon, null, tint = color, size = 19.dp); Spacer(Modifier.width(8.dp)) }
    Txt(text, Ui.t.label, color, max = 2, align = TextAlign.Center)
}

@Composable
fun IconButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, badge: Int = 0, onClick: () -> Unit) = Box(modifier.size(48.dp)) {
    Box(Modifier.size(48.dp).clip(CircleShape).tap(onClick = onClick), Alignment.Center) { Icon(icon, if (badge > 0) "$label, $badge waiting" else label) }
    if (badge > 0) Box(
        Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 3.dp).defaultMinSize(18.dp, 18.dp).clip(CircleShape).background(Ui.c.spend).padding(horizontal = 5.dp),
        Alignment.Center,
    ) { Txt(if (badge > 99) "99+" else "$badge", Ui.t.small.copy(fontSize = Ui.t.small.fontSize * 0.86f, lineHeight = Ui.t.small.fontSize * 1.2f), Ui.c.onSpend) }
}

@Composable
fun ScreenBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(Ico.ArrowLeft, "Back", onClick = onBack)
    Txt(title, Ui.t.title, modifier = Modifier.padding(start = 4.dp).weight(1f), max = 1)
    actions()
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, side: String? = null, onSide: (() -> Unit)? = null) = Row(
    modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Txt(text, Ui.t.heading, modifier = Modifier.weight(1f))
    if (side != null) Txt(side, Ui.t.label, Ui.c.soft, if (onSide != null) Modifier.clip(RoundedCornerShape(10.dp)).tap(onClick = onSide).padding(horizontal = 8.dp, vertical = 10.dp) else Modifier)
}

/** Pick one of a few. The lit pane slides to your choice. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) = BoxWithConstraints(
    modifier.fillMaxWidth().height(48.dp).glass(RoundedCornerShape(16.dp)).padding(4.dp),
) {
    val w = maxWidth / options.size
    val x by animateDpAsState(w * options.indexOfFirst { it.first == selected }.coerceAtLeast(0))
    Box(Modifier.offset(x = x).width(w).fillMaxHeight().glass(RoundedCornerShape(12.dp), strong = true))
    Row {
        options.forEach { (v, label) ->
            Box(Modifier.width(w).fillMaxHeight().clip(RoundedCornerShape(12.dp)).tap(role = Role.Tab) { onPick(v) }.semantics { this.selected = v == selected }, Alignment.Center) {
                Txt(label, Ui.t.label, if (v == selected) Ui.c.text else Ui.c.soft, max = 1)
            }
        }
    }
}

@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = Ui.c.info, onClick: () -> Unit) {
    val fill by animateColorAsState(if (on) color.copy(alpha = 0.26f) else Ui.c.glass)
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.defaultMinSize(minHeight = 44.dp).clip(shape).background(fill).border(1.dp, if (on) color else Ui.c.line, shape)
            .tap(role = Role.RadioButton, onClick = onClick).semantics { selected = on }.padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = color, size = 18.dp); Spacer(Modifier.width(7.dp)) }
        Txt(text, Ui.t.label, if (on) Ui.c.text else Ui.c.soft, max = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text, prefix: String? = null, lines: Int = 1, secret: Boolean = false,
) = Column(modifier) {
    Txt(label, Ui.t.small, Ui.c.soft, Modifier.padding(start = 2.dp, bottom = 6.dp))
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
        textStyle = Ui.t.body.copy(color = Ui.c.text), cursorBrush = SolidColor(Ui.c.spend), singleLine = lines == 1, maxLines = lines,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(if (secret || keyboard == KeyboardType.Email) KeyboardCapitalization.None else KeyboardCapitalization.Sentences, autoCorrectEnabled = !secret, keyboardType = keyboard, imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default),
        decorationBox = { inner ->
            Row(Modifier.defaultMinSize(minHeight = 50.dp).border(1.dp, Ui.c.faint.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).glass(RoundedCornerShape(16.dp)).padding(horizontal = 15.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                if (prefix != null) Txt(prefix, Ui.t.body, Ui.c.soft, Modifier.padding(end = 4.dp))
                Box(Modifier.weight(1f)) { inner() }
            }
        },
    )
}

@Composable
fun Toggle(title: String, detail: String?, on: Boolean, modifier: Modifier = Modifier, onChange: () -> Unit) = Row(
    modifier.fillMaxWidth().defaultMinSize(minHeight = 58.dp).tap(role = Role.Switch, onClick = onChange).padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Txt(title, Ui.t.name)
        if (detail != null) Txt(detail, Ui.t.small, Ui.c.soft)
    }
    Switch(
        on, null,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Ui.c.deep, checkedTrackColor = Ui.c.left, checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Ui.c.soft, uncheckedTrackColor = Ui.c.glass, uncheckedBorderColor = Ui.c.faint,
        ),
    )
}

@Composable
fun RowItem(icon: ImageVector, title: String, detail: String? = null, color: Color = Ui.c.soft, end: @Composable () -> Unit = { Icon(Ico.ChevronRight, null, tint = Ui.c.faint, size = 18.dp) }, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().defaultMinSize(minHeight = 58.dp).tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, tint = color)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
        Txt(title, Ui.t.name)
        if (detail != null) Txt(detail, Ui.t.small, Ui.c.soft)
    }
    end()
}

@Composable
fun Line(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(Ui.c.line))

/** Rows that belong together, on one pane. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp)), content = content)

@Composable
fun CategoryIcon(cat: Category, size: Dp = 44.dp, icon: ImageVector? = null) = Box(
    Modifier.size(size).clip(RoundedCornerShape(size * 0.34f)).background(Color(cat.color).copy(alpha = if (Ui.c.dark) 0.2f else 0.24f)), Alignment.Center,
) { Icon(icon ?: CATEGORY_ICONS[cat.icon] ?: Ico.Shapes, null, tint = catColor(cat), size = size * 0.48f) }

/** The bright category colours are too pale for icons on a light background. */
@Composable
fun catColor(cat: Category): Color = Color(cat.color).let { if (Ui.c.dark) it else Color(it.red * 0.62f, it.green * 0.62f, it.blue * 0.62f) }

/** A bar that fills. [over] turns it coral when the budget is gone. */
@Composable
fun Meter(part: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val track = Ui.c.line
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).drawBehind {
        drawRect(track)
        drawRoundRect(color, Offset.Zero, size.copy(width = size.width * part.coerceIn(0f, 1f)), androidx.compose.ui.geometry.CornerRadius(size.height / 2))
    })
}

@Composable
fun Empty(icon: ImageVector, title: String, detail: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) = Column(
    modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(icon, null, tint = Ui.c.faint, size = 38.dp)
    Txt(title, Ui.t.heading, modifier = Modifier.padding(top = 14.dp), align = TextAlign.Center)
    Txt(detail, Ui.t.body, Ui.c.soft, Modifier.padding(top = 6.dp, bottom = 18.dp), align = TextAlign.Center)
    action()
}

/** A month to pick a day from. */
@Composable
fun DayPicker(value: LocalDate, onPick: (LocalDate) -> Unit, modifier: Modifier = Modifier, today: LocalDate, future: Boolean = true) {
    var month by remember { mutableStateOf(value.firstOfMonth()) }
    Column(modifier.glass(RoundedCornerShape(20.dp)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(Ico.ChevronLeft, "Previous month") { month = month.plusMonths(-1) }
            Txt("${month.monthName} ${month.year}", Ui.t.name, modifier = Modifier.weight(1f), align = TextAlign.Center)
            IconButton(Ico.ChevronRight, "Next month") { month = month.plusMonths(1) }
        }
        Row { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Txt(it, Ui.t.small, Ui.c.faint, Modifier.weight(1f), align = TextAlign.Center) } }
        val lead = month.dayOfWeek.isoDayNumber - 1
        val total = month.daysInMonth()
        for (week in 0..(lead + total - 1) / 7) Row {
            for (i in 0..6) {
                val n = week * 7 + i - lead + 1
                if (n !in 1..total) { Spacer(Modifier.weight(1f)); continue }
                val d = month.clampDay(n)
                val ok = future || d <= today
                Box(
                    Modifier.weight(1f).height(42.dp).padding(2.dp).clip(CircleShape).background(if (d == value) Ui.c.spend else Color.Transparent)
                        .tap(enabled = ok) { onPick(d) }.semantics { selected = d == value; contentDescription = "$n ${month.monthName}" },
                    Alignment.Center,
                ) { Txt("$n", Ui.t.label, when { d == value -> Ui.c.onSpend; !ok -> Ui.c.faint.copy(alpha = 0.5f); d == today -> Ui.c.spend; else -> Ui.c.text }) }
            }
        }
    }
}

val ScreenPadding = PaddingValues(horizontal = 20.dp)
