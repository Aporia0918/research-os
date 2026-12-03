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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.xiwei.app.engine.Side
import dev.xiwei.core.Radar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 题面一行：带前提编号的片段画成「积木」，color 决定它亮成什么颜色，onTap 非空时可以点。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProblemText(
    segments: List<List<String?>>,
    color: (List<String>) -> Color? = { null },
    onTap: ((List<String>) -> Unit)? = null,
) {
    FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (seg in segments.filterNot { it[0].isNullOrEmpty() }) {
            val text = seg[0]!!
            val ids = seg.getOrNull(1)?.split(" ").orEmpty()
            if (ids.isEmpty()) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = Prism.Mono,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            } else {
                val tint = color(ids)
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tint?.copy(alpha = 0.14f) ?: MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.5.dp, tint ?: MaterialTheme.colorScheme.outline),
                    modifier =
                        Modifier
                            .padding(horizontal = 2.dp)
                            .then(if (onTap != null) Modifier.clickable { onTap(ids) } else Modifier),
                ) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyLarge,
                        fontFamily = Prism.Mono,
                        fontWeight = FontWeight.SemiBold,
                        color = tint ?: MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun Panel(
    title: String? = null,
    accent: Color? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent?.copy(alpha = 0.6f) ?: MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            title?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            content()
        }
    }
}

/** 棱镜 diff：原题一行灰掉（解析已锁），变式一行把被改的那块积木亮成激光红。 */
@Composable
fun PrismDiff(
    original: Side,
    variant: Side,
) {
    val changed = variant.changed
    Panel("棱镜对照 · 只改了一处", Prism.Laser) {
        DiffLine("−", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.alpha(0.55f)) {
            ProblemText(original.segments, color = { ids -> if (changed in ids) MaterialTheme.colorScheme.onSurfaceVariant else null })
        }
        DiffLine("+", Prism.Laser) {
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
        Text(sign, color = color, fontFamily = Prism.Mono, fontWeight = FontWeight.Bold, modifier = Modifier.width(20.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}

/** 判分钢印：答对盖翡翠青，落下时有一点弹性。 */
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
                .rotate(-8f)
                .border(2.dp, color, RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
fun MasteryBar(
    label: String,
    value: Double,
    color: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(value.toFloat().coerceIn(0f, 1f))
                    .padding(vertical = 4.dp)
                    .background(color, RoundedCornerShape(4.dp)),
            )
        }
    }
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
