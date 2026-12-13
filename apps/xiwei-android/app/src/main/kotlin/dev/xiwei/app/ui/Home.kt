package dev.xiwei.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.xiwei.app.Home
import dev.xiwei.app.Mode
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.Parsed
import dev.xiwei.app.ledger.PremiseState
import dev.xiwei.app.ledger.Question
import dev.xiwei.core.Radar
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal val day = SimpleDateFormat("M 月 d 日", Locale.CHINA)

/** 一道题在队列里的状态：按它含的前提里最急的那个算。 */
private data class Status(
    val color: Color,
    val hollow: Boolean,
    val text: String,
    val due: Boolean,
)

@Composable
private fun status(
    q: Question,
    premises: List<PremiseState>,
    now: Long,
): Status {
    val c = Xw.colors
    val kcs = q.kcs.split(",").filter { it.isNotBlank() }.toSet()
    val seen = premises.filter { it.kc in kcs && (it.due != null || it.sealed) }
    return when {
        seen.isEmpty() -> Status(c.inkMuted, true, "未核验", true)
        seen.any { !it.sealed && it.due!! <= now } -> Status(c.pending, false, "临界衰减 · 建议复测", true)
        seen.size == kcs.size && seen.all { it.sealed } -> Status(c.verified, false, "已巩固", false)
        else -> Status(c.inkMuted, false, "下次 " + day.format(Date(seen.filter { !it.sealed }.minOf { it.due!! })), false)
    }
}

/** 一道题的公式摘要：读题时存下的片段压成一行；存的不是读题结果（旧数据）就用原文第一行。 */
internal fun summary(q: Question) =
    runCatching { plain(EngineJson.decodeFromString(Parsed.serializer(), q.parsedJson).segments) }
        .getOrNull()
        ?.ifBlank { null } ?: q.text.lineSequence().first().trim()

private fun subject(q: Question) =
    Radar.Axis.entries
        .filter { a -> q.kcs.split(",").any { it in a.kcs } }
        .map { it.subject }
        .distinct()
        .joinToString("、")
        .ifEmpty { "未分类" }

// ———————————————————— 核验工作台 ————————————————————

@Composable
fun HomeScreen(
    home: Home,
    onOpen: (Question, Mode) -> Unit,
    onRules: () -> Unit,
    onZero: () -> Unit,
    onData: () -> Unit,
    onSettings: () -> Unit,
) {
    val now = remember { System.currentTimeMillis() }
    val due = home.premises.count { !it.sealed && (it.due ?: Long.MAX_VALUE) <= now }
    val solo = home.evidence.sumOf { it.solo }
    var axis by rememberSaveable { mutableStateOf<Radar.Axis?>(null) }

    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("析微", style = XwType.display, color = Xw.colors.ink)
            Text("核验工作台", style = XwType.small, color = Xw.colors.inkMuted)
        }
        IconAction(Glyph.LEDGER, onData)
        IconAction(Glyph.TUNE, onSettings)
    }
    Row(Modifier.padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        Figure("$due", "待复测", if (due > 0) Xw.colors.pending else Xw.colors.ink)
        Figure("$solo", "独立通过", if (solo > 0) Xw.colors.verified else Xw.colors.ink)
        Figure("${home.questions.size}", "账本里的题")
    }
    Hairline()

    SectionLabel("脆弱前提 · 越靠外越薄弱", trailing = "1 − P(L)")
    val points = Radar.points(home.mastery)
    RadarChart(points, axis) { axis = if (it == axis) null else it }
    if (points.any { it.weakness == null }) {
        Text("空心点：这一类还没独立作答过，先按先验 ${"%.2f".format(PRIOR)} 画", style = XwType.metricSmall, color = Xw.colors.inkMuted)
    }
    Radar.alerts(points).forEach { a ->
        Note(
            "「${a.meta.label}」上不止一处薄弱：${a.axes.joinToString("、") { it.label }}" + if (a.crossSubject) "，跨了学科" else "",
            Xw.colors.pending,
        )
    }

    val queue =
        home.questions
            .filter { q -> axis == null || q.kcs.split(",").any { it in axis!!.kcs } }
            .map { it to status(it, home.premises, now) }
            .sortedByDescending { it.second.due && !it.second.hollow }
    SectionLabel(
        axis?.let { "待核验队列 · 只看「${it.label}」" } ?: "待核验队列",
        trailing = "${queue.size} 题",
    )
    if (axis != null) TextAction("显示全部", { axis = null }, style = XwType.small)
    if (queue.isEmpty()) {
        Text(
            if (axis == null) "还没有题。AI 讲完一道题后，选中题面分享到析微，或者点下面的新建核验。" else "这个方向上还没有题。",
            style = XwType.small,
            color = Xw.colors.inkMuted,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        Hairline()
    }
    queue.take(30).forEach { (q, st) ->
        HairlineListRow(
            summary(q),
            meta = "${day.format(Date(q.createdAt))} · ${subject(q)}",
            dot = st.color,
            hollowDot = st.hollow,
            trailing = st.text,
            trailingColor = if (st.color == Xw.colors.inkMuted) Xw.colors.inkMuted else st.color,
            onClick = { onOpen(q, if (st.due) Mode.VERIFY else Mode.TRAIN) },
        )
    }
    if (queue.size > 30) Text("还有 ${queue.size - 30} 题，在本地数据里看全部", style = XwType.small, color = Xw.colors.inkMuted)

    SectionLabel("工具")
    HairlineListRow("规则与反例", meta = "把理解写成规则，在有界函数族里找最短反例", titleStyle = XwType.heading, onClick = onRules) {
        LineIcon(Glyph.NEXT, Xw.colors.inkMuted, 16.dp)
    }
    HairlineListRow(
        "平行零世界",
        meta = "组间置换，审计数据泄漏",
        titleStyle = XwType.heading,
        divider = false,
        onClick = onZero,
    ) { LineIcon(Glyph.NEXT, Xw.colors.inkMuted, 16.dp) }
}

/** 还没独立作答过的方向按 BKT 先验掌握度 0.30 画，薄弱度就是 0.70。 */
private const val PRIOR = 0.7

/**
 * 极坐标雷达：三圈细灰环、六根发丝辐条，低饱和多边形是各方向的薄弱度。点一个方向（节点或标签）就按它筛队列。
 * 还没有独立作答的方向不画节点，标签灰掉。
 */
@Composable
private fun RadarChart(
    points: List<Radar.Point>,
    selected: Radar.Axis?,
    onTap: (Radar.Axis) -> Unit,
) {
    // 横屏、平板上雷达不跟着放大，封顶 420dp 居中
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { RadarCanvas(points, selected, onTap) }
}

@Composable
private fun RadarCanvas(
    points: List<Radar.Point>,
    selected: Radar.Axis?,
    onTap: (Radar.Axis) -> Unit,
) {
    val c = Xw.colors
    val measurer = rememberTextMeasurer()
    val n = points.size

    fun angle(i: Int) = -PI / 2 + 2 * PI * i / n
    Canvas(
        Modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .aspectRatio(1.35f)
            .pointerInput(points) {
                detectTapGestures { tap ->
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val r = size.height * 0.34f

                    // 点到某个方向的标签或节点附近才算；点中间空白处不筛
                    fun gap(i: Int): Float {
                        val dir = Offset(cos(angle(i)).toFloat(), sin(angle(i)).toFloat())
                        val node = center + dir * (r * (points[i].weakness ?: PRIOR).toFloat().coerceIn(0f, 1f))
                        val tip = center + dir * (r * 1.2f)
                        return minOf(hypot(tap.x - tip.x, tap.y - tip.y), hypot(tap.x - node.x, tap.y - node.y))
                    }
                    points.indices
                        .minByOrNull(::gap)
                        ?.takeIf { gap(it) < 40.dp.toPx() }
                        ?.let { onTap(points[it].axis) }
                }
            },
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val r = size.height * 0.34f
        val hair = 0.5.dp.toPx()

        fun at(
            i: Int,
            k: Float,
        ) = center + Offset(cos(angle(i)).toFloat(), sin(angle(i)).toFloat()) * (r * k)
        listOf(1f / 3, 2f / 3, 1f).forEach { drawCircle(c.hairline, r * it, center, style = Stroke(hair)) }
        points.indices.forEach { drawLine(c.hairline, center, at(it, 1f), hair) }
        val shape =
            Path().apply {
                points.forEachIndexed { i, p ->
                    val o = at(i, (p.weakness ?: PRIOR).toFloat().coerceIn(0f, 1f))
                    if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y)
                }
                close()
            }
        drawPath(shape, c.ink.copy(alpha = 0.05f), style = Fill)
        drawPath(shape, c.inkSecondary.copy(alpha = 0.6f), style = Stroke(1.dp.toPx(), join = StrokeJoin.Round))
        points.forEachIndexed { i, p ->
            val o = at(i, (p.weakness ?: PRIOR).toFloat().coerceIn(0f, 1f))
            val on = p.axis == selected
            val dot = if ((p.weakness ?: 0.0) >= Radar.WEAK) c.pending else c.ink
            val rad = if (on) 4.5.dp.toPx() else 3.dp.toPx()
            if (p.weakness != null) {
                drawCircle(dot, rad, o)
            } else {
                drawCircle(c.background, rad, o)
                drawCircle(c.inkMuted, rad, o, style = Stroke(1.dp.toPx()))
            }
            val tone =
                when {
                    on -> c.ink
                    p.weakness == null -> c.inkMuted
                    else -> c.inkSecondary
                }
            val label = measurer.measure(p.axis.label, (if (on) XwType.label else XwType.small).copy(color = tone))
            val tip = at(i, 1.2f)
            drawText(label, topLeft = tip - Offset(label.size.width / 2f, label.size.height / 2f))
        }
    }
}

// ———————————————————— 本地数据 ————————————————————

/** 本地数据管理：每道题可以删，删了 6 秒内能撤销。 */
@Composable
fun DataScreen(
    home: Home,
    removed: Question?,
    onBack: () -> Unit,
    onRemove: (Question) -> Unit,
    onUndo: () -> Unit,
    onForget: () -> Unit,
) {
    LaunchedEffect(removed) {
        if (removed != null) {
            delay(6_000)
            onForget()
        }
    }
    TopBar("本地数据", onBack)
    Text(
        "题目、作答和规则都只存在这台手机上。删一道题只删题面，作答记录和前提掌握度留着。",
        style = XwType.small,
        color = Xw.colors.inkSecondary,
    )
    SectionLabel("题目", trailing = "${home.questions.size} 题 · ${home.rules.size} 版规则")
    if (home.questions.isEmpty()) {
        Text("账本是空的。", style = XwType.small, color = Xw.colors.inkMuted, modifier = Modifier.padding(vertical = 12.dp))
    }
    home.questions.forEach { q ->
        HairlineListRow(summary(q), meta = day.format(Date(q.createdAt))) {
            TextAction("删除", { onRemove(q) }, color = Xw.colors.perturb, style = XwType.small)
        }
    }
}
