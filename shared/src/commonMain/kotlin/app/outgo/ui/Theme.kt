package app.outgo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.outgo.res.Res
import app.outgo.res.anek_bold
import app.outgo.res.anek_medium
import app.outgo.res.anek_regular
import app.outgo.res.anek_semibold
import app.outgo.res.anek_wide_bold
import app.outgo.res.anek_wide_semibold
import org.jetbrains.compose.resources.Font

/**
 * Midnight blue glass. Two colours carry meaning everywhere and are used for nothing else: coral is money going out, mint is
 * money you still have or are getting back. Amber is a date that is close.
 */
@Immutable
data class Palette(
    val dark: Boolean,
    val base: Color, val deep: Color,
    val text: Color, val soft: Color, val faint: Color,
    val glass: Color, val glassStrong: Color, val edge: Color, val line: Color,
    val sheet: Color,
    val spend: Color, val left: Color, val due: Color, val info: Color,
    /** Text that sits on [spend]. */
    val onSpend: Color,
)

val Night = Palette(
    dark = true,
    base = Color(0xFF101A3F), deep = Color(0xFF070C22),
    text = Color(0xFFF3F6FF), soft = Color(0xFFB4C0E4), faint = Color(0xFF8792BA),
    glass = Color(0x12FFFFFF), glassStrong = Color(0x1FFFFFFF), edge = Color(0x2EFFFFFF), line = Color(0x14FFFFFF),
    sheet = Color(0xF2121B40),
    spend = Color(0xFFFF7F6B), left = Color(0xFF63E6BE), due = Color(0xFFFFC46B), info = Color(0xFF8FB2FF),
    onSpend = Color(0xFF2B0A05),
)

val Day = Palette(
    dark = false,
    base = Color(0xFFE6EDFC), deep = Color(0xFFF7F9FF),
    text = Color(0xFF111A3C), soft = Color(0xFF4A5682), faint = Color(0xFF6B76A0),
    glass = Color(0xA6FFFFFF), glassStrong = Color(0xE6FFFFFF), edge = Color(0xF2FFFFFF), line = Color(0x14111A3C),
    sheet = Color(0xFAF6F9FF),
    spend = Color(0xFFD9452D), left = Color(0xFF07805C), due = Color(0xFF9A5B00), info = Color(0xFF2F5BD0),
    onSpend = Color(0xFFFFFFFF),
)

/** One family, Anek Latin by Ek Type of Mumbai. Amounts use its wide cut, so a rupee figure is recognisable at a glance. */
@Immutable
class Type(text: FontFamily, wide: FontFamily) {
    private fun t(f: FontFamily, w: FontWeight, size: Int, line: Int, track: Double = 0.0) =
        TextStyle(fontFamily = f, fontWeight = w, fontSize = size.sp, lineHeight = line.sp, letterSpacing = track.em, fontFeatureSettings = "tnum")

    val hero = t(wide, FontWeight.Bold, 52, 56, -0.02)
    val figure = t(wide, FontWeight.Bold, 30, 34, -0.01)
    val amount = t(wide, FontWeight.SemiBold, 16, 22)
    val title = t(text, FontWeight.Bold, 26, 32, -0.01)
    val heading = t(text, FontWeight.SemiBold, 19, 25)
    val name = t(text, FontWeight.SemiBold, 17, 22)
    val body = t(text, FontWeight.Normal, 16, 22)
    val label = t(text, FontWeight.Medium, 15, 20)
    val small = t(text, FontWeight.Normal, 14, 19)
}

private val LocalPalette = staticCompositionLocalOf { Night }
private val LocalType = staticCompositionLocalOf<Type> { error("OutgoTheme is missing") }

object Ui {
    val c: Palette @Composable get() = LocalPalette.current
    val t: Type @Composable get() = LocalType.current
}

/** [theme] is "dark", "light", or null to follow the phone. */
@Composable
fun OutgoTheme(theme: String?, content: @Composable () -> Unit) {
    val p = if (theme == "light" || theme == null && !isSystemInDarkTheme()) Day else Night
    val text = FontFamily(
        Font(Res.font.anek_regular, FontWeight.Normal), Font(Res.font.anek_medium, FontWeight.Medium),
        Font(Res.font.anek_semibold, FontWeight.SemiBold), Font(Res.font.anek_bold, FontWeight.Bold),
    )
    val wide = FontFamily(Font(Res.font.anek_wide_semibold, FontWeight.SemiBold), Font(Res.font.anek_wide_bold, FontWeight.Bold))
    // Material is only used for its ripple, switch and text selection.
    val scheme = if (p.dark) darkColorScheme(primary = p.spend, onPrimary = p.onSpend, surface = p.base, onSurface = p.text)
    else lightColorScheme(primary = p.spend, onPrimary = p.onSpend, surface = p.base, onSurface = p.text)
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalPalette provides p, LocalType provides Type(text, wide), content = content)
    }
}

/** The sky behind the glass: midnight with a coral glow where spending is shown and a mint one below. */
@Composable
fun Backdrop(modifier: Modifier = Modifier) {
    val p = Ui.c
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(p.base, p.deep)))
        val a = if (p.dark) 1f else 0.75f
        glow(p.spend.copy(alpha = 0.34f * a), 1.02f, 0.04f, 0.78f)
        glow(p.info.copy(alpha = 0.26f * a), -0.10f, 0.26f, 0.85f)
        glow(p.left.copy(alpha = 0.17f * a), 1.05f, 0.80f, 0.80f)
    }
}

private fun DrawScope.glow(color: Color, x: Float, y: Float, r: Float) {
    val center = Offset(size.width * x, size.height * y)
    drawRect(Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * 0.35f), Color.Transparent), center, size.width * r))
}

internal fun lucide(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach {
            addPath(addPathNodes(it), stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }
    }.build()

/** Icon names are stored with your own categories, so never rename a key. */
val CATEGORY_ICONS: Map<String, ImageVector> by lazy {
    mapOf(
        "utensils" to Ico.Utensils, "basket" to Ico.ShoppingBasket, "coffee" to Ico.Coffee, "car" to Ico.Car, "fuel" to Ico.Fuel,
        "bag" to Ico.ShoppingBag, "plug" to Ico.PlugZap, "key" to Ico.KeyRound, "heart" to Ico.HeartPulse, "repeat" to Ico.Repeat,
        "movie" to Ico.Clapperboard, "plane" to Ico.Plane, "cap" to Ico.GraduationCap, "scissors" to Ico.Scissors, "gift" to Ico.Gift,
        "shapes" to Ico.Shapes, "store" to Ico.Store, "user" to Ico.User, "phone" to Ico.Smartphone, "tag" to Ico.Tag,
    )
}
