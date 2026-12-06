package dev.xiwei.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.xiwei.app.engine.Side
import dev.xiwei.core.Radar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ———————————————————— 液态玻璃材质 ————————————————————

/** 整页背后的色光：三团径向渐变，玻璃卡片透出来的就是它。 */
@Composable
fun GlassBackdrop() {
    val glass = LocalGlass.current
    Canvas(Modifier.fillMaxSize().background(glass.backdrop)) {
        fun glow(
            color: Color,
            x: Float,
            y: Float,
            r: Float,
        ) = drawCircle(
            Brush.radialGradient(
                listOf(color.copy(alpha = glass.glow), Color.Transparent),
                Offset(size.width * x, size.height * y),
                size.width * r,
            ),
            size.width * r,
            Offset(size.width * x, size.height * y),
        )
        glow(Prism.Sky, 0.1f, 0.08f, 0.85f)
        glow(Prism.Amber, 1.0f, 0.42f, 0.75f)
        glow(Prism.Jade, 0.2f, 0.92f, 0.8f)
    }
}

/** 玻璃面：上亮下淡的半透明填充，一道上亮下暗的细高光边，一点投影。 */
fun Modifier.glass(
    glass: Glass,
    shape: Shape,
    tint: Color? = null,
    elevation: Dp = 10.dp,
) = this
    .shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.10f))
    .clip(shape)
    .background(
        Brush.verticalGradient(
            listOf(
                tint?.copy(alpha = 0.22f)?.compositeOver(glass.fillTop) ?: glass.fillTop,
                tint?.copy(alpha = 0.12f)?.compositeOver(glass.fillBottom) ?: glass.fillBottom,
            ),
        ),
    ).border(BorderStroke(1.dp, Brush.verticalGradient(listOf(glass.edgeTop, glass.edgeBottom))), shape)

private fun Color.compositeOver(under: Color): Color {
    val a = alpha + under.alpha * (1 - alpha)

    fun mix(
        f: Float,
        u: Float,
    ) = (f * alpha + u * under.alpha * (1 - alpha)) / a
    return Color(mix(red, under.red), mix(green, under.green), mix(blue, under.blue), a)
}

private val Card = RoundedCornerShape(28.dp)

@Composable
fun GlassCard(
    title: String? = null,
    accent: Color? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.fillMaxWidth().glass(LocalGlass.current, Card).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        title?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                accent?.let { c -> Box(Modifier.size(8.dp).background(c, CircleShape)) }
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content()
    }
}

/** 胶囊按钮。filled 是这一屏的主动作（实心深色），其余是玻璃面；tint 给玻璃染一层颜色。 */
@Composable
fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    tint: Color? = null,
    enabled: Boolean = true,
) {
    val shape = CircleShape
    val base =
        if (filled) {
            modifier.shadow(12.dp, shape).clip(shape).background(MaterialTheme.colorScheme.primary)
        } else {
            modifier.glass(LocalGlass.current, shape, tint, elevation = 4.dp)
        }
    Box(
        base.alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (filled) MaterialTheme.colorScheme.onPrimary else tint ?: MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}

/** 一组里只能选一个（或多个）的选项：选中时染上 accent。 */
@Composable
fun Choice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    accent: Color = Prism.Sky,
    mono: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .glass(LocalGlass.current, RoundedCornerShape(18.dp), if (selected) accent else null, elevation = if (selected) 6.dp else 2.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (mono) Prism.Mono else null,
            fontWeight = if (selected) FontWeight.SemiBold else null,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 一行按钮平均分宽。 */
@Composable
fun PillRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** 小标签：这次作答带了什么（提示级数、带参照）。 */
@Composable
fun Tag(
    text: String,
    color: Color,
) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier.background(color.copy(alpha = 0.14f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** 四张卡走到第几张：入口、预测、证据、记录。 */
@Composable
fun Steps(at: Int) {
    val labels = listOf("入口", "预测", "证据", "记录")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { i, label ->
            val on = i <= at
            Box(
                Modifier
                    .height(6.dp)
                    .width(if (i == at) 28.dp else 12.dp)
                    .background(if (on) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline, CircleShape),
            )
            if (i == at) Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onBackground)
        }
    }
}

// ———————————————————— 题面 ————————————————————

/** 题面：带前提编号的片段画成小玻璃块，color 决定它亮成什么颜色，onTap 非空时可以点。程序题按换行分成多行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProblemText(
    segments: List<List<String?>>,
    color: (List<String>) -> Color? = { null },
    onTap: ((List<String>) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (line in lines(segments)) {
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((text, ids) in line) Piece(text, ids, color, onTap)
            }
        }
    }
}

/** 片段按 "\n" 切成行，每行是（文字，前提编号）。 */
private fun lines(segments: List<List<String?>>): List<List<Pair<String, List<String>>>> {
    val rows = mutableListOf(mutableListOf<Pair<String, List<String>>>())
    for (seg in segments) {
        val ids = seg.getOrNull(1)?.split(" ").orEmpty()
        seg[0].orEmpty().split("\n").forEachIndexed { i, part ->
            if (i > 0) rows += mutableListOf<Pair<String, List<String>>>()
            if (part.isNotEmpty()) rows.last() += part to ids
        }
    }
    return rows.filter { it.isNotEmpty() }
}

@Composable
private fun Piece(
    text: String,
    ids: List<String>,
    color: (List<String>) -> Color?,
    onTap: ((List<String>) -> Unit)?,
) {
    val tint = if (ids.isEmpty()) null else color(ids)
    val chip = ids.isNotEmpty() && (tint != null || onTap != null)
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        fontFamily = Prism.Mono,
        fontWeight = if (tint != null) FontWeight.SemiBold else null,
        color = tint ?: MaterialTheme.colorScheme.onSurface,
        modifier =
            if (chip) {
                Modifier
                    .background((tint ?: MaterialTheme.colorScheme.onSurface).copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                    .border(1.dp, (tint ?: MaterialTheme.colorScheme.outline).copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .then(if (onTap != null) Modifier.clickable { onTap(ids) } else Modifier)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            } else {
                Modifier.padding(vertical = 3.dp)
            },
    )
}

/** 棱镜对照：原题一行淡掉，变式一行把被改的那一处亮成激光红。 */
@Composable
fun PrismDiff(
    original: Side,
    variant: Side,
) {
    val changed = variant.changed
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    GlassCard("对照 · 只改了一处", Prism.Laser) {
        DiffLine("原", muted, Modifier.alpha(0.6f)) {
            ProblemText(original.segments, color = { ids -> if (changed in ids) muted else null })
        }
        DiffLine("变", Prism.Laser) {
            ProblemText(variant.segments, color = { ids -> if (changed in ids) Prism.Laser else null })
        }
    }
}

@Composable
private fun DiffLine(
    sign: String,
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(sign, color = color, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(24.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}

/** 判分钢印：落下时有一点弹性。 */
@Composable
fun Stamp(
    text: String,
    color: Color,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val s by animateFloatAsState(if (shown) 1f else 2.2f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "stamp")
    Text(
        text,
        color = color,
        fontFamily = Prism.Mono,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleMedium,
        modifier =
            Modifier
                .scale(s)
                .alpha(if (shown) 1f else 0f)
                .rotate(-6f)
                .border(2.dp, color, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/** 脆弱前提雷达：外圈 = 最脆弱。没作答过的轴不画点；复赛才接入的轴画成虚线。 */
@Composable
fun RadarChart(points: List<Radar.Point>) {
    val grid = MaterialTheme.colorScheme.outline
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxWidth().aspectRatio(1.25f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth(0.62f).aspectRatio(1f)) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2

            fun at(
                i: Int,
                k: Float,
            ) = (2 * PI * i / points.size - PI / 2).let { a -> Offset(c.x + r * k * cos(a).toFloat(), c.y + r * k * sin(a).toFloat()) }
            for (ring in 1..4) {
                val path = Path()
                points.indices.forEach { i -> at(i, ring / 4f).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
                path.close()
                drawPath(path, grid, style = Stroke(1f))
            }
            points.forEachIndexed { i, p ->
                val dashed = if (p.axis == Radar.Axis.LOOP) PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) else null
                drawLine(grid, c, at(i, 1f), strokeWidth = 1f, pathEffect = dashed)
            }
            val seen = points.withIndex().filter { it.value.weakness != null }
            if (seen.isNotEmpty()) {
                val shape = Path()
                points.forEachIndexed {
                        i,
                        p,
                    ->
                    at(i, (p.weakness ?: 0.0).toFloat()).let { if (i == 0) shape.moveTo(it.x, it.y) else shape.lineTo(it.x, it.y) }
                }
                shape.close()
                drawPath(shape, Prism.Amber.copy(alpha = 0.22f))
                drawPath(shape, Prism.Amber, style = Stroke(2.5f))
                seen.forEach { (i, p) ->
                    val w = p.weakness!!
                    drawCircle(if (w >= Radar.WEAK) Prism.Laser else Prism.Jade, 7f, at(i, w.toFloat()))
                }
            }
        }
        RadarLabels(points, label)
    }
}

@Composable
private fun RadarLabels(
    points: List<Radar.Point>,
    color: Color,
) {
    Box(Modifier.fillMaxWidth().aspectRatio(1.25f)) {
        points.forEachIndexed { i, p ->
            val a = 2 * PI * i / points.size - PI / 2
            val align = androidx.compose.ui.BiasAlignment(cos(a).toFloat() * 0.98f, sin(a).toFloat() * 0.95f)
            Text(
                p.axis.label + if (p.axis == Radar.Axis.LOOP) "（复赛）" else "",
                style = MaterialTheme.typography.labelMedium,
                color = if (p.axis == Radar.Axis.LOOP) color.copy(alpha = 0.5f) else color,
                modifier = Modifier.align(align),
            )
        }
    }
}
