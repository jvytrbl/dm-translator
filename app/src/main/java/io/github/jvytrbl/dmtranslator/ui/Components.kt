package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType
import io.github.jvytrbl.dmtranslator.ui.theme.tint

/** The content that scrolls behind the tab bar and menus; they blur it. */
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

/** Ease-out quart, for every small motion in the app. */
internal val EaseOut = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)

private val RimBrush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.08f)))
private val SheenBrush = Brush.radialGradient(
    listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
    center = Offset(0f, 0f),
    radius = 600f,
)

/**
 * A glass surface: a light rim, a soft sheen and a tint. With [frosted], whatever scrolls behind
 * is blurred (Haze); use it only where content passes underneath (tab bar, menus). Elsewhere
 * nothing moves behind, so the tint alone reads the same and costs nothing.
 */
@Composable
fun Glass(
    modifier: Modifier = Modifier,
    shape: Shape = Dm.Shape,
    tint: Color = Dm.Glass,
    frosted: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val haze = LocalHaze.current
    val style = remember(tint) {
        HazeBlurStyle {
            blurRadius(24.dp)
            backgroundColor(Dm.Ink)
            colorEffects(listOf(HazeColorEffect.tint(tint)))
            noiseFactor(0.06f)
        }
    }
    val base = modifier.clip(shape)
    val fill = if (frosted && haze != null) base.hazeBlur(HazeInput.Sources(haze), style) else base.background(tint)
    Box(
        fill
            .background(SheenBrush)
            .border(0.75.dp, RimBrush, shape),
        content = content,
    )
}

/** The lilac and blue glow behind the glass. */
@Composable
fun Aura(modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().drawBehind {
            drawRect(Dm.Ink)
            drawCircle(
                Brush.radialGradient(
                    listOf(Dm.AuraLilac.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(size.width * 0.95f, -size.height * 0.02f),
                    radius = size.width * 0.8f,
                ),
                radius = size.width * 0.8f,
                center = Offset(size.width * 0.95f, -size.height * 0.02f),
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(Dm.AuraSky.copy(alpha = 0.5f), Color.Transparent),
                    center = Offset(0f, size.height * 0.02f),
                    radius = size.width * 0.7f,
                ),
                radius = size.width * 0.7f,
                center = Offset(0f, size.height * 0.02f),
            )
        },
    )
}

// ---------- Icons (24-unit grid, 1.6 stroke) ----------

private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathData(block),
        fill = null,
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.6f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

object DmIcons {
    val Home = icon("home") {
        moveTo(4f, 11f); lineTo(12f, 4f); lineTo(20f, 11f); lineTo(20f, 20f); lineTo(15f, 20f)
        lineTo(15f, 14f); lineTo(9f, 14f); lineTo(9f, 20f); lineTo(4f, 20f); close()
    }
    val Translators = icon("translators") {
        moveTo(4f, 5f); lineTo(14f, 5f); lineTo(14f, 12f); lineTo(8.5f, 12f); lineTo(5f, 15f); close()
        moveTo(14f, 9f); lineTo(20f, 9f); lineTo(20f, 17.5f); lineTo(17f, 15f); lineTo(12f, 15f); lineTo(12f, 12f)
    }
    val Options = icon("options") {
        moveTo(4f, 7f); lineTo(13f, 7f); moveTo(17f, 7f); lineTo(20f, 7f)
        moveTo(4f, 17f); lineTo(7f, 17f); moveTo(11f, 17f); lineTo(20f, 17f)
        moveTo(13f, 7f); arcToRelative(2f, 2f, 0f, true, true, 4f, 0f); arcToRelative(2f, 2f, 0f, true, true, -4f, 0f)
        moveTo(7f, 17f); arcToRelative(2f, 2f, 0f, true, true, 4f, 0f); arcToRelative(2f, 2f, 0f, true, true, -4f, 0f)
    }
    val Usage = icon("usage") {
        moveTo(5f, 20f); lineTo(5f, 12f); moveTo(12f, 20f); lineTo(12f, 5f); moveTo(19f, 20f); lineTo(19f, 15f)
    }
    val ChevronDown = icon("down") { moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f) }
    val ChevronRight = icon("right") { moveTo(10f, 7f); lineTo(15f, 12f); lineTo(10f, 17f) }
    val Back = icon("back") { moveTo(14f, 6f); lineTo(8f, 12f); lineTo(14f, 18f) }
    val Check = icon("check") { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f) }
}

// ---------- Small pieces ----------

/** The translator's colour, as a small round dot. Dashed outline when not connected. */
@Composable
fun ProviderDot(id: ProviderId?, connected: Boolean = true, size: Dp = 8.dp) {
    val m = Modifier.size(size).clip(Dm.ShapeDot)
    if (id != null && connected) Box(m.background(id.tint()))
    else Box(m.border(1.dp, Dm.Muted, Dm.ShapeDot))
}

enum class TagKind { Plain, Warn, Bad }

@Composable
fun Tag(text: String, kind: TagKind) {
    val (fg, bg) = when (kind) {
        TagKind.Plain -> Dm.Muted to Color.White.copy(alpha = 0.06f)
        TagKind.Warn -> Dm.Amber to Dm.Amber.copy(alpha = 0.12f)
        TagKind.Bad -> Dm.Red to Dm.Red.copy(alpha = 0.14f)
    }
    Text(text, style = DmType.Tag, color = fg, modifier = Modifier.clip(Dm.ShapeTag).background(bg).padding(horizontal = 7.dp, vertical = 4.dp))
}

/** A quiet label above a group, with an optional right-hand note. */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier, end: String? = null) {
    Row(modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Text(text, style = DmType.Small, color = Dm.Muted, modifier = Modifier.weight(1f))
        if (end != null) Text(end, style = DmType.Small, color = Dm.Muted)
    }
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = DmType.Title, color = Dm.Text, modifier = modifier.padding(bottom = 24.dp))
}

@Composable
fun Brand() {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 26.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("DM Translator", style = DmType.Body.copy(fontWeight = DmType.Item.fontWeight), color = Dm.Text, modifier = Modifier.weight(1f))
        Text("Instagram · TikTok", style = DmType.Small, color = Dm.Muted)
    }
}

/** "‹ Back to …" at the top of a sub-page. */
@Composable
fun BackRow(label: String, onBack: () -> Unit) {
    Row(
        Modifier.padding(top = 10.dp, bottom = 22.dp).clip(Dm.ShapeInner).clickable(onClickLabel = "Back", onClick = onBack).padding(end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(DmIcons.Back, null, tint = Dm.Muted, modifier = Modifier.size(20.dp))
        Text(label, style = DmType.Body, color = Dm.Muted)
    }
}

/**
 * The indicator bar. [fraction] is what is left (0..1). [cooling] draws red stripes instead,
 * filling up as the cooldown ends. [warnTick] marks the 20% "almost" line.
 */
@Composable
fun Meter(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    cooling: Boolean = false,
    warnTick: Float? = null,
    thickness: Dp = 6.dp,
) {
    Canvas(modifier.fillMaxWidth().height(thickness + 6.dp)) {
        val h = thickness.toPx()
        val top = (size.height - h) / 2
        val r = CornerRadius(h / 2)
        drawRoundRect(Dm.Track, Offset(0f, top), Size(size.width, h), r)
        val w = size.width * fraction.coerceIn(0f, 1f)
        if (cooling) {
            drawRoundRect(Dm.Red.copy(alpha = 0.35f), Offset(0f, top), Size(w, h), r)
            clipPath(Path().apply { addRoundRect(RoundRect(0f, top, w, top + h, r)) }) {
                val step = 6.dp.toPx()
                var x = -h
                while (x < w + h) {
                    drawLine(Dm.Red, Offset(x, top + h), Offset(x + h, top), strokeWidth = 3.dp.toPx() * 0.7f)
                    x += step
                }
            }
        } else if (w > 0f) {
            drawRoundRect(color, Offset(0f, top), Size(w, h), r)
        }
        if (warnTick != null) {
            val x = size.width * warnTick
            drawLine(Dm.Amber.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
        }
    }
}

/** On/off switch: rounded track, a glass knob that slides. */
@Composable
fun DmSwitch(on: Boolean) {
    val x by animateDpAsState(if (on) 17.dp else 3.dp, tween(220, easing = EaseOut), label = "knob")
    Box(Modifier.size(48.dp, 28.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Dm.Accent else Dm.Track)) {
        Box(
            Modifier.offset { IntOffset(x.roundToPx(), 3.dp.roundToPx()) }.size(28.dp, 22.dp).clip(RoundedCornerShape(11.dp))
                .background(if (on) Color.White.copy(alpha = 0.62f) else Dm.Muted.copy(alpha = 0.9f))
                .border(0.75.dp, RimBrush, RoundedCornerShape(11.dp)),
        )
    }
}

/** A setting with a title, a one-line explanation and a switch. The whole row is the target. */
@Composable
fun ToggleRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = DmType.Item, color = Dm.Text)
            Text(detail, style = DmType.Small, color = Dm.Muted, modifier = Modifier.padding(top = 3.dp))
        }
        DmSwitch(checked)
    }
}

/** A row that opens a page. */
@Composable
fun LinkRow(title: String, detail: String, onClick: () -> Unit, leading: (@Composable () -> Unit)? = null, detailColor: Color = Dm.Muted) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = DmType.Item, color = Dm.Text)
            Text(detail, style = DmType.Small, color = detailColor, modifier = Modifier.padding(top = 3.dp))
        }
        Icon(DmIcons.ChevronRight, null, tint = Dm.Muted, modifier = Modifier.size(18.dp))
    }
}

/** Main action. Lilac glass. */
@Composable
fun GlassButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, accent: Boolean = true) {
    Glass(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        tint = if (accent) Dm.GlassAccent else Dm.Glass,
    ) {
        Text(text, style = DmType.Button, color = Dm.Text, modifier = Modifier.align(Alignment.Center).padding(vertical = 16.dp))
    }
}

/** Quiet text action, for secondary choices like Remove or Reset. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, color: Color = Dm.Muted) {
    Text(
        text,
        style = DmType.Button,
        color = color,
        modifier = Modifier.clip(Dm.ShapeInner).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 12.dp),
    )
}

/** One-of-many picker on a glass strip. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Glass(modifier.fillMaxWidth()) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEach { o ->
                val on = o == selected
                val item = Modifier.weight(1f).clip(Dm.ShapeInner)
                    .selectable(on, role = Role.RadioButton) { onSelect(o) }
                    .let { if (on) it.background(Dm.GlassAccent).border(0.75.dp, RimBrush, Dm.ShapeInner) else it }
                Box(item.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                    Text(label(o), style = DmType.Small.copy(fontWeight = DmType.Item.fontWeight), color = if (on) Dm.Text else Dm.Muted, maxLines = 1)
                }
            }
        }
    }
}

/** Stack of coloured parts in one bar, e.g. today's tokens by translator. Fractions are of the whole bar. */
@Composable
fun StackedMeter(parts: List<Pair<Color, Float>>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Dm.Track, cornerRadius = r)
        val gap = 2.dp.toPx()
        var x = 0f
        parts.filter { it.second > 0f }.forEach { (c, f) ->
            val w = (size.width * f).coerceAtLeast(2.dp.toPx()).coerceAtMost(size.width - x)
            if (w > 0f) drawRoundRect(c, Offset(x, 0f), Size(w, size.height), r)
            x += w + gap
        }
    }
}

/** Space that keeps the last item above the floating tab bar. */
@Composable
fun TabBarClearance() = Spacer(Modifier.height(120.dp))

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, style: TextStyle = DmType.Small) {
    Text(text, style = style, color = Dm.Muted, modifier = modifier)
}

