package io.github.jvytrbl.dmtranslator.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.jvytrbl.dmtranslator.R
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId

/**
 * Design tokens for the main app (Minimal + Liquid Glass, cut corners, always dark).
 * The floating overlay keeps [DmTranslatorTheme]; nothing here is used by it.
 */
object Dm {
    // Surfaces and text (from OKLCH, hue 280).
    val Ink = Color(0xFF0C0C0F)
    val Text = Color(0xFFEDEEF2)
    val Muted = Color(0xFF8A8B94)
    val Line = Color(0xFF232429)
    val Track = Color(0xFF212126)
    val AuraLilac = Color(0xFF563E7B)
    val AuraSky = Color(0xFF0B4E6C)

    // One colour per translator. Lilac doubles as the accent.
    val Lilac = Color(0xFFC0A2F5)
    val Sky = Color(0xFF6BC3F4)
    val Aqua = Color(0xFF70D9CC)
    val Rose = Color(0xFFF8A4A3)
    val Accent = Lilac

    // Status, always paired with a word.
    val Amber = Color(0xFFF0BE67)
    val Red = Color(0xFFEA726B)
    val Green = Color(0xFF73CE95)

    /** Glass fills: a faint light tint, and a lilac tint for the selected or primary control. */
    val Glass = Color(0xFFF2F0FA).copy(alpha = 0.075f)
    val GlassAccent = Lilac.copy(alpha = 0.2f)
    val GlassMenu = Color(0xFF212126).copy(alpha = 0.74f)

    // Cut corners: outer 8, inner 5, bars nearly square.
    val Cut = CutCornerShape(8.dp)
    val CutInner = CutCornerShape(5.dp)
    val CutBar = CutCornerShape(10.dp)
    val CutTab = CutCornerShape(7.dp)
    val CutTag = CutCornerShape(3.dp)
    val CutDot = CutCornerShape(2.dp)
    val CutLine = CutCornerShape(1.dp)

    val Sans = FontFamily(
        Font(R.font.instrument_sans_regular, FontWeight.Normal),
        Font(R.font.instrument_sans_medium, FontWeight.Medium),
    )
}

/** The translator's own colour, used in dots, bars and charts. */
fun ProviderId.tint(): Color = when (this) {
    ProviderId.GEMINI -> Dm.Lilac
    ProviderId.GROQ -> Dm.Sky
    ProviderId.OPENROUTER -> Dm.Aqua
    ProviderId.MISTRAL -> Dm.Rose
}

/** Type scale: Instrument Sans 400/500 only, hierarchy by size. */
object DmType {
    private fun s(size: Int, weight: FontWeight = FontWeight.Normal, line: Float = 1.35f, track: Float = 0f) = TextStyle(
        fontFamily = Dm.Sans,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = (size * line).sp,
        letterSpacing = track.em,
    )

    val Display = s(44, line = 1f, track = -0.03f)
    val Title = s(36, line = 1f, track = -0.025f)
    val Figure = s(24, line = 1f, track = -0.02f)
    val Big = s(34, line = 1f, track = -0.02f)
    val Item = s(16, FontWeight.Medium, 1.25f)
    val Name = s(15, FontWeight.Medium, 1.2f)
    val Body = s(14, line = 1.45f)
    val Small = s(13, line = 1.4f)
    val Tiny = s(12, line = 1.3f)
    val Tag = s(11, FontWeight.Medium, 1f, 0.02f)
    val Button = s(15, FontWeight.Medium, 1f)
}

@Composable
fun DmAppTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Dm.Accent,
        onPrimary = Dm.Ink,
        background = Dm.Ink,
        onBackground = Dm.Text,
        surface = Dm.Ink,
        onSurface = Dm.Text,
        surfaceVariant = Dm.Track,
        onSurfaceVariant = Dm.Muted,
        outline = Dm.Line,
        error = Dm.Red,
    )
    val type = Typography(
        bodyLarge = DmType.Body.copy(fontSize = 16.sp),
        bodyMedium = DmType.Body,
        bodySmall = DmType.Small,
        labelLarge = DmType.Button,
    )
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}
