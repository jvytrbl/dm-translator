package io.github.jvytrbl.dmtranslator.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * Design tokens: neo-Swiss, always dark. Warm black, cream ink, one red accent, a grainy red
 * gradient for the poster block; big black type, mono labels, thin rules. Controls are round
 * (circles and pills, from the poster's crosshair dot); the layout stays straight-edged.
 * The floating card uses the same tokens through [DmTranslatorTheme].
 */
object Dm {
    // Surfaces and text, all tinted warm.
    val Ink = Color(0xFF100D0C)
    val Surface = Color(0xFF1C1816)
    val Surface2 = Color(0xFF262120)
    val Text = Color(0xFFF2ECE2)
    val Muted = Color(0xFF958B80)
    val Faint = Color(0xFF5C544C)
    val Line = Color(0xFF2E2824)
    val Outline = Color(0xFF4A423D)
    val Track = Surface2

    /** The one accent: poster red. */
    val Accent = Color(0xFFFF3D1F)

    // Gradient stops for the poster block (black to red to cream).
    val Ember = Color(0xFF3A0C08)
    val Flame = Color(0xFFE8261A)
    val Glow = Color(0xFFFF5A3A)
    val Paper = Color(0xFFF4E8DA)

    // One colour per translator, warm and told apart by lightness.
    val Cream = Text
    val Salmon = Color(0xFFF4A08A)
    val Stone = Color(0xFFB5A898)
    val Clay = Color(0xFFC8643E)

    // Status, always paired with a word.
    val Amber = Color(0xFFF0B04A)
    val Red = Accent
    val Green = Color(0xFF8FCB8A)

    /** Flat fills (the names stay from the glass era so call sites don't change). */
    val Glass = Surface
    val GlassAccent = Accent.copy(alpha = 0.16f)
    val GlassMenu = Surface

    // Round controls on a straight layout.
    val Shape = RoundedCornerShape(24.dp)
    val ShapeInner = RoundedCornerShape(16.dp)
    val ShapeBar = RoundedCornerShape(24.dp)
    val ShapeTab = RoundedCornerShape(999.dp)
    val ShapeTag = RoundedCornerShape(999.dp)
    val ShapePill = RoundedCornerShape(999.dp)
    val ShapeDot = CircleShape

    val Sans = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
        Font(R.font.inter_bold, FontWeight.Bold),
    )
    val Display = FontFamily(Font(R.font.inter_display_black, FontWeight.Black))
    val Mono = FontFamily(
        Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
        Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
    )
}

/** The translator's own colour, used in dots, bars and charts. */
fun ProviderId.tint(): Color = when (this) {
    ProviderId.GEMINI -> Dm.Cream
    ProviderId.GROQ -> Dm.Salmon
    ProviderId.OPENROUTER -> Dm.Clay
    ProviderId.MISTRAL -> Dm.Stone
}

/**
 * Type scale. Display: Inter Display Black, tight, set in capitals by the caller.
 * Text: Inter. Labels, numbers and model names: JetBrains Mono.
 */
object DmType {
    private fun s(family: FontFamily, size: Float, weight: FontWeight, line: Float, track: Float = 0f) = TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = (size * line).sp,
        letterSpacing = track.em,
    )

    val Display = s(Dm.Display, 58f, FontWeight.Black, 0.88f, -0.045f)
    val Title = s(Dm.Display, 48f, FontWeight.Black, 0.9f, -0.04f)
    val Figure = s(Dm.Display, 28f, FontWeight.Black, 1f, -0.03f)
    val Big = s(Dm.Display, 40f, FontWeight.Black, 1f, -0.035f)
    val Number = s(Dm.Display, 40f, FontWeight.Black, 0.85f, -0.04f)
    val Item = s(Dm.Sans, 16f, FontWeight.SemiBold, 1.25f, -0.005f)
    val Name = s(Dm.Sans, 15f, FontWeight.Bold, 1.2f)
    val Body = s(Dm.Sans, 14f, FontWeight.Normal, 1.45f)
    val Small = s(Dm.Sans, 13f, FontWeight.Normal, 1.4f)
    val Tiny = s(Dm.Sans, 12f, FontWeight.Normal, 1.3f)
    val Label = s(Dm.Mono, 11f, FontWeight.Bold, 1.2f, 0.1f)
    val Meta = s(Dm.Mono, 11.5f, FontWeight.Medium, 1.45f, 0.04f)
    val Tag = s(Dm.Mono, 10.5f, FontWeight.Bold, 1f, 0.08f)
    val Button = s(Dm.Sans, 15f, FontWeight.SemiBold, 1f)
}

/** The colours both the app and the floating card use. */
internal val NeoSwissScheme = darkColorScheme(
    primary = Dm.Accent,
    onPrimary = Dm.Ink,
    primaryContainer = Dm.Text,
    onPrimaryContainer = Dm.Ink,
    secondary = Dm.Text,
    onSecondary = Dm.Ink,
    secondaryContainer = Dm.Surface,
    onSecondaryContainer = Dm.Text,
    tertiary = Dm.Salmon,
    background = Dm.Ink,
    onBackground = Dm.Text,
    surface = Dm.Ink,
    onSurface = Dm.Text,
    surfaceVariant = Dm.Surface2,
    onSurfaceVariant = Dm.Muted,
    surfaceContainerLowest = Dm.Ink,
    surfaceContainerLow = Dm.Ink,
    surfaceContainer = Dm.Ink,
    surfaceContainerHigh = Dm.Surface,
    surfaceContainerHighest = Dm.Surface2,
    outline = Dm.Outline,
    outlineVariant = Dm.Line,
    error = Dm.Accent,
    onError = Dm.Ink,
    errorContainer = Color(0xFF3A1410),
    onErrorContainer = Color(0xFFFFB4A6),
)

/** Material's scale in Inter, with labels in mono. */
internal val NeoSwissTypography: Typography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = Dm.Display, fontWeight = FontWeight.Black),
        displayMedium = t.displayMedium.copy(fontFamily = Dm.Display, fontWeight = FontWeight.Black),
        displaySmall = t.displaySmall.copy(fontFamily = Dm.Display, fontWeight = FontWeight.Black),
        headlineLarge = t.headlineLarge.copy(fontFamily = Dm.Display, fontWeight = FontWeight.Black),
        headlineMedium = t.headlineMedium.copy(fontFamily = Dm.Display, fontWeight = FontWeight.Black),
        headlineSmall = t.headlineSmall.copy(fontFamily = Dm.Display, fontWeight = FontWeight.Black),
        titleLarge = t.titleLarge.copy(fontFamily = Dm.Sans, fontWeight = FontWeight.Bold),
        titleMedium = t.titleMedium.copy(fontFamily = Dm.Sans, fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontFamily = Dm.Sans, fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(fontFamily = Dm.Sans),
        bodyMedium = t.bodyMedium.copy(fontFamily = Dm.Sans),
        bodySmall = t.bodySmall.copy(fontFamily = Dm.Sans),
        labelLarge = t.labelLarge.copy(fontFamily = Dm.Sans, fontWeight = FontWeight.SemiBold),
        labelMedium = t.labelMedium.copy(fontFamily = Dm.Mono, fontWeight = FontWeight.Bold, letterSpacing = 0.06.em),
        labelSmall = t.labelSmall.copy(fontFamily = Dm.Mono, fontWeight = FontWeight.Medium, letterSpacing = 0.04.em),
    )
}

@Composable
fun DmAppTheme(content: @Composable () -> Unit) {
    val type = NeoSwissTypography.copy(
        bodyLarge = DmType.Body.copy(fontSize = 16.sp),
        bodyMedium = DmType.Body,
        bodySmall = DmType.Small,
        labelLarge = DmType.Button,
    )
    MaterialTheme(colorScheme = NeoSwissScheme, typography = type, content = content)
}
