package io.github.jvytrbl.dmtranslator.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType
import io.github.jvytrbl.dmtranslator.ui.theme.tint
import kotlin.random.Random

/** Ease-out quart, for every small motion in the app. */
internal val EaseOut = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)

/**
 * A flat surface with a thin outline. (Named Glass from the earlier look; [tint] is its fill and
 * [frosted] is kept only so call sites didn't have to change. Nothing is blurred.)
 */
@Composable
fun Glass(
    modifier: Modifier = Modifier,
    shape: Shape = Dm.Shape,
    tint: Color = Dm.Surface,
    @Suppress("UNUSED_PARAMETER") frosted: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.clip(shape).background(tint).border(1.dp, Dm.Line, shape), content = content)
}

/** The page background: plain warm black. The poster block carries the colour. */
@Composable
fun Aura(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Dm.Ink))
}

// ---------- Grain and the poster block ----------

/** A small tile of random grey pixels, repeated to look like film grain. Made once. */
private val GrainTile: ImageBitmap by lazy {
    val n = 160
    val r = Random(7)
    val px = IntArray(n * n) {
        val v = r.nextInt(256)
        (255 shl 24) or (v shl 16) or (v shl 8) or v
    }
    Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Overlays film grain on whatever this element draws behind its content. */
fun Modifier.grain(strength: Float = 0.42f): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val brush = ShaderBrush(ImageShader(GrainTile, TileMode.Repeated, TileMode.Repeated))
        onDrawBehind { drawRect(brush, alpha = strength, blendMode = BlendMode.Overlay) }
    }

/** The poster gradient: black at the top left, through red, to cream at the bottom right. */
fun Modifier.posterGradient(): Modifier = drawBehind {
    val center = Offset(size.width * 0.75f, size.height * 1.08f)
    val radius = maxOf(size.width, size.height) * 1.15f
    drawRect(
        Brush.radialGradient(
            0f to Dm.Paper, 0.22f to Dm.Glow, 0.46f to Dm.Flame, 0.75f to Dm.Ember, 0.95f to Dm.Ink,
            center = center,
            radius = radius,
        ),
    )
}

/** The grainy red block at the top of Home. */
@Composable
fun PosterBlock(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxWidth().clip(Dm.Shape).grain().posterGradient(), content = content)
}

/** The printer's crosshair from the poster: two lines and a half-filled circle. */
@Composable
fun Crosshair(color: Color, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    Canvas(modifier.size(size)) {
        val c = center
        val w = 1.2.dp.toPx()
        drawLine(color, Offset(c.x, 0f), Offset(c.x, this.size.height), w)
        drawLine(color, Offset(0f, c.y), Offset(this.size.width, c.y), w)
        val r = 6.dp.toPx()
        drawArc(color, -90f, 180f, true, Offset(c.x - r, c.y - r), Size(r * 2, r * 2))
        drawCircle(color, r, c, style = Stroke(1.4.dp.toPx()))
    }
}

// ---------- Icons (24-unit grid, 1.6 stroke) ----------

private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathData(block),
        fill = null,
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

object DmIcons {
    val ChevronDown = icon("down") { moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f) }
    val ChevronRight = icon("right") { moveTo(10f, 7f); lineTo(15f, 12f); lineTo(10f, 17f) }
    val Back = icon("back") { moveTo(19f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) }
    val Arrow = icon("arrow") { moveTo(5f, 12f); lineTo(19f, 12f); moveTo(13f, 6f); lineTo(19f, 12f); lineTo(13f, 18f) }
    val Check = icon("check") { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f) }
}

/** A round button face: filled red with a dark arrow, or an outline with a light one. */
@Composable
fun ArrowCircle(filled: Boolean, modifier: Modifier = Modifier, size: Dp = 40.dp, icon: ImageVector = DmIcons.Arrow) {
    val m = modifier.size(size).clip(Dm.ShapeDot)
    Box(
        if (filled) m.background(Dm.Accent) else m.border(1.3.dp, Dm.Outline, Dm.ShapeDot),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (filled) Dm.Ink else Dm.Text, modifier = Modifier.size(size * 0.48f))
    }
}

// ---------- Small pieces ----------

/** The translator's colour, as a small round dot. Hollow when not connected. */
@Composable
fun ProviderDot(id: ProviderId?, connected: Boolean = true, size: Dp = 8.dp) {
    val m = Modifier.size(size).clip(Dm.ShapeDot)
    if (id != null && connected) Box(m.background(id.tint()))
    else Box(m.border(1.3.dp, Dm.Faint, Dm.ShapeDot))
}

enum class TagKind { Plain, Warn, Bad, Accent }

/** A status word with a dot in front: hollow for plain, filled for anything that needs a look. */
@Composable
fun Tag(text: String, kind: TagKind) {
    val (dot, fg) = when (kind) {
        TagKind.Plain -> null to Dm.Muted
        TagKind.Warn -> Dm.Amber to Dm.Amber
        TagKind.Bad -> Dm.Accent to Dm.Accent
        TagKind.Accent -> Dm.Accent to Dm.Text
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val m = Modifier.size(8.dp).clip(Dm.ShapeDot)
        Box(if (dot != null) m.background(dot) else m.border(1.3.dp, Dm.Faint, Dm.ShapeDot))
        Spacer(Modifier.width(6.dp))
        Text(text.uppercase(), style = DmType.Tag, color = fg, maxLines = 1)
    }
}

/** A section head: optional red number, a mono label, a note at the end, then a full-width rule. */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier, end: String? = null, n: Int? = null) {
    Column(modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (n != null) Text("%02d".format(n) + "  ", style = DmType.Label, color = Dm.Accent)
            Text(text.uppercase(), style = DmType.Label, color = Dm.Text, modifier = Modifier.weight(1f))
            if (end != null) Text(end.uppercase(), style = DmType.Label.copy(fontWeight = DmType.Meta.fontWeight), color = Dm.Muted)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dm.Text))
    }
}

/** Huge capitals that shrink to fit the width rather than break a word. */
@Composable
fun FitText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    min: TextUnit = DmType.Figure.fontSize,
) {
    BasicText(
        text,
        modifier = modifier,
        style = style.copy(color = color),
        maxLines = maxLines,
        autoSize = TextAutoSize.StepBased(minFontSize = min, maxFontSize = style.fontSize),
    )
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    FitText(text.uppercase(), DmType.Title, Dm.Text, modifier.fillMaxWidth().padding(bottom = 22.dp))
}

/** The meta line at the top of each tab: what this is, which apps. */
@Composable
fun Brand() {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("DM—TRANSLATOR", style = DmType.Meta, color = Dm.Muted, modifier = Modifier.weight(1f))
            Text("INSTAGRAM · TIKTOK", style = DmType.Meta, color = Dm.Muted)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dm.Line))
    }
}

/** "← Back to …" at the top of a sub-page: a round button and the page's name. */
@Composable
fun BackRow(label: String, onBack: () -> Unit) {
    Row(
        Modifier.padding(top = 10.dp, bottom = 22.dp).clip(Dm.ShapePill).clickable(onClickLabel = "Back", onClick = onBack).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArrowCircle(filled = false, size = 38.dp, icon = DmIcons.Back)
        Spacer(Modifier.width(10.dp))
        Text(label.uppercase(), style = DmType.Label, color = Dm.Muted)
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
            drawRoundRect(Dm.Red.copy(alpha = 0.3f), Offset(0f, top), Size(w, h), r)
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
            drawLine(Dm.Amber.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
        }
    }
}

/** On/off: an outlined pill with a round knob; on, the knob is red with a soft ring. */
@Composable
fun DmSwitch(on: Boolean) {
    val x by animateDpAsState(if (on) 27.dp else 3.dp, tween(220, easing = EaseOut), label = "knob")
    val rim by animateColorAsState(if (on) Dm.Text else Dm.Outline, tween(220), label = "rim")
    Box(Modifier.size(54.dp, 30.dp).clip(Dm.ShapePill).border(1.3.dp, rim, Dm.ShapePill)) {
        val knob = Modifier.offset { IntOffset(x.roundToPx(), 3.dp.roundToPx()) }.size(24.dp)
        if (on) {
            Box(knob.drawBehind { drawCircle(Dm.Accent.copy(alpha = 0.22f), radius = size.minDimension / 2 + 3.dp.toPx()) })
            Box(knob.clip(Dm.ShapeDot).background(Dm.Accent))
        } else {
            Box(knob.clip(Dm.ShapeDot).border(1.3.dp, Dm.Faint, Dm.ShapeDot))
        }
    }
}

/** A setting with a title, a one-line explanation and a switch. The whole row is the target. */
@Composable
fun ToggleRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = DmType.Item, color = Dm.Text)
            Text(detail, style = DmType.Small, color = Dm.Muted, modifier = Modifier.padding(top = 3.dp))
        }
        DmSwitch(checked)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Dm.Line))
}

/** A row that opens a page; a round arrow at the end. */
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
        ArrowCircle(filled = false, size = 34.dp, icon = DmIcons.ChevronRight)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Dm.Line))
}

/**
 * Main action: a cream pill with a red arrow circle at the end. With [accent] off it's an
 * outlined pill with an outlined circle, for a second action next to the main one.
 */
@Composable
fun GlassButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, accent: Boolean = true) {
    val base = modifier.fillMaxWidth().heightIn(min = 58.dp).alpha(if (enabled) 1f else 0.45f).clip(Dm.ShapePill)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    Row(
        (if (accent) base.background(Dm.Text) else base.border(1.3.dp, Dm.Outline, Dm.ShapePill))
            .padding(start = 22.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = DmType.Button, color = if (accent) Dm.Ink else Dm.Text, modifier = Modifier.weight(1f))
        ArrowCircle(filled = accent, size = 42.dp)
    }
}

/** Quiet text action, for secondary choices like Remove or Reset. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, color: Color = Dm.Muted) {
    Text(
        text,
        style = DmType.Button,
        color = color,
        modifier = Modifier.clip(Dm.ShapePill).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 12.dp),
    )
}

/** One-of-many picker: an outlined pill strip; the chosen one is a cream pill. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().clip(Dm.ShapePill).border(1.3.dp, Dm.Outline, Dm.ShapePill)) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEach { o ->
                val on = o == selected
                val bg by animateColorAsState(if (on) Dm.Text else Color.Transparent, tween(180), label = "seg")
                val item = Modifier.weight(1f).clip(Dm.ShapePill).background(bg)
                    .selectable(on, role = Role.RadioButton) { onSelect(o) }
                Box(item.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                    Text(label(o), style = DmType.Small.copy(fontWeight = DmType.Item.fontWeight), color = if (on) Dm.Ink else Dm.Muted, maxLines = 1)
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

/** Space that keeps the last item above the tab bar. */
@Composable
fun TabBarClearance() = Spacer(Modifier.height(104.dp))

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, style: TextStyle = DmType.Small) {
    Text(text, style = style, color = Dm.Muted, modifier = modifier)
}
