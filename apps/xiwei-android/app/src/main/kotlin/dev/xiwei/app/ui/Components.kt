package dev.xiwei.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.xiwei.app.engine.Side

// ———————————————————— 动效：只有阻尼过渡，不弹、不抖、不发光 ————————————————————

fun <T> damped(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

// ———————————————————— 线与点 ————————————————————

/** 0.5dp 发丝线：页面只靠它和留白分区，不套卡片。 */
@Composable
fun Hairline(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(0.5.dp).background(Xw.colors.hairline))

/** 6dp 状态点；hollow 是还没有记录的空心点。 */
@Composable
fun StatusDot(
    color: Color,
    hollow: Boolean = false,
) = Box(
    Modifier
        .size(6.dp)
        .then(if (hollow) Modifier.border(1.dp, color, CircleShape) else Modifier.background(color, CircleShape)),
)

/** 无框列表行：左边状态点，中间一行主文字加一行小字，右边状态；行与行之间一条发丝线。 */
@Composable
fun HairlineListRow(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    dot: Color? = null,
    hollowDot: Boolean = false,
    trailing: String? = null,
    trailingColor: Color = Xw.colors.inkSecondary,
    titleStyle: TextStyle = XwType.formula,
    divider: Boolean = true,
    onClick: (() -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            dot?.let { Box(Modifier.width(6.dp)) { StatusDot(it, hollowDot) } }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(typeset(title, titleStyle), style = titleStyle, color = Xw.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                meta?.let { Text(it, style = XwType.small, color = Xw.colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            // 右侧状态封顶宽度：字号放大时也给左边的题面留出地方
            trailing?.let {
                Text(it, style = XwType.small, color = trailingColor, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 132.dp))
            }
            end()
        }
        if (divider) Hairline()
    }
}

/** 小节标签：小号、灰、字距略开。 */
@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = XwType.label, color = Xw.colors.inkMuted, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = XwType.metricSmall, color = Xw.colors.inkMuted) }
    }
}

/** 一句说明，左边一条 2dp 语义色边线（不加框）。 */
@Composable
fun Note(
    text: String,
    color: Color = Xw.colors.inkMuted,
    modifier: Modifier = Modifier,
    style: TextStyle = XwType.small,
    textColor: Color = Xw.colors.inkSecondary,
) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(color))
        Text(text, style = style, color = textColor, modifier = Modifier.padding(vertical = 1.dp))
    }
}

/** 等宽小标记，底色 7–8%：比如「带参照模式 · 本次不提升独立掌握度」。 */
@Composable
fun MonoBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) = Text(
    text,
    style = XwType.metricSmall,
    color = color,
    modifier = modifier.background(color.copy(alpha = 0.08f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
)

/** 1.5dp 进度细线：后台预计算时贴在底部或顶部，不挡操作。 */
@Composable
fun ProgressThread(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().height(1.5.dp)) {
        AnimatedVisibility(active, enter = fadeIn(damped()), exit = fadeOut(damped())) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(1.5.dp),
                color = Xw.colors.inkSecondary,
                trackColor = Color.Transparent,
                strokeCap = StrokeCap.Butt,
                gapSize = 0.dp,
            )
        }
    }
}

// ———————————————————— 按钮与控件 ————————————————————

/** 主按钮：墨色实底、纸色字，圆角 10dp，高 48dp，没有渐变和投影。一屏只放一个。 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .background(Xw.colors.ink, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = XwType.body.copy(fontWeight = FontWeight.Medium), color = Xw.colors.background)
    }
}

/** 次要动作：纯文字，不加框。 */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Xw.colors.inkSecondary,
    enabled: Boolean = true,
    style: TextStyle = XwType.body,
) {
    Text(
        text,
        style = style,
        color = color,
        modifier =
            modifier
                .alpha(if (enabled) 1f else 0.4f)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(vertical = 10.dp, horizontal = 2.dp),
    )
}

/** 分段选择：浅底上一格亮起，阻尼过渡。selected 为空表示还没选。 */
@Composable
fun <T> SegmentedControl(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().background(Xw.colors.surface, RoundedCornerShape(10.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (key, label) ->
            val on = key == selected
            val bg by animateColorAsState(if (on) Xw.colors.elevated else Color.Transparent, damped(), label = "segment")
            val edge by animateColorAsState(if (on) Xw.colors.hairline else Color.Transparent, damped(), label = "edge")
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .background(bg, RoundedCornerShape(7.dp))
                    .border(0.5.dp, edge, RoundedCornerShape(7.dp))
                    .clickable { onSelect(key) }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = XwType.small.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal),
                    color = if (on) Xw.colors.ink else Xw.colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 输入框：没有底板，只有一条下划发丝线，聚焦时变成墨色。 */
@Composable
fun PaperField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    singleLine: Boolean = false,
    secret: Boolean = false,
    minHeight: Dp = 0.dp,
) {
    var focused by remember { mutableStateOf(false) }
    val style =
        (
            if (mono) {
                XwType.formula.copy(
                    fontFamily = XwType.Mono,
                    fontSize = XwType.body.fontSize,
                )
            } else {
                XwType.body
            }
        ).copy(color = Xw.colors.ink)
    BasicTextField(
        value,
        onChange,
        textStyle = style,
        singleLine = singleLine,
        cursorBrush = SolidColor(Xw.colors.ink),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        decorationBox = { inner ->
            Column {
                Box(Modifier.fillMaxWidth().heightIn(min = minHeight).padding(vertical = 10.dp)) {
                    if (value.isEmpty()) Text(placeholder, style = style, color = Xw.colors.inkMuted)
                    inner()
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (focused) 1.dp else 0.5.dp)
                        .background(if (focused) Xw.colors.ink else Xw.colors.hairline),
                )
            }
        },
    )
}

/** 折叠段：一行标题加一个转动的细箭头，展开收起都是阻尼过渡。locked 的只显示，不能点开。 */
@Composable
fun Accordion(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    meta: String? = null,
    locked: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val turn by animateFloatAsState(if (expanded) 180f else 0f, damped(), label = "chevron")
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !locked, onClick = onToggle)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (locked) LineIcon(Glyph.LOCK, Xw.colors.inkMuted, 14.dp)
            Text(title, style = XwType.small, color = Xw.colors.inkSecondary, modifier = Modifier.weight(1f))
            meta?.let { Text(it, style = XwType.metricSmall, color = Xw.colors.inkMuted) }
            if (!locked) LineIcon(Glyph.CHEVRON, Xw.colors.inkMuted, 14.dp, Modifier.rotate(turn))
        }
        AnimatedVisibility(
            expanded && !locked,
            enter = expandVertically(damped()) + fadeIn(damped()),
            exit = shrinkVertically(damped()) + fadeOut(damped()),
        ) {
            Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
        Hairline()
    }
}

/** 数字从 from 滚到 to（BKT 掌握度这类），阻尼过渡。 */
@Composable
fun RollingNumber(
    from: Double,
    to: Double,
    style: TextStyle = XwType.metric,
    color: Color = Xw.colors.ink,
    prefix: String = "",
) {
    val v = remember(from, to) { Animatable(from.toFloat()) }
    LaunchedEffect(from, to) { v.animateTo(to.toFloat(), damped()) }
    Text(prefix + "%.2f".format(v.value), style = style, color = color)
}

/** 页面顶栏：返回、衬线标题、右侧几个文字或图标动作。 */
@Composable
fun TopBar(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        onBack?.let {
            Box(Modifier.size(40.dp).clickable(onClick = it), contentAlignment = Alignment.CenterStart) {
                LineIcon(Glyph.BACK, Xw.colors.ink, 20.dp)
            }
        }
        title?.let { Text(it, style = XwType.heading, color = Xw.colors.ink, modifier = Modifier.weight(1f)) }
            ?: Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), content = actions)
    }
}

/** 图标按钮：40dp 点按区，里面一个 1.5dp 线描图标。 */
@Composable
fun IconAction(
    glyph: Glyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = Box(modifier.size(40.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
    LineIcon(glyph, Xw.colors.inkSecondary, 20.dp)
}

enum class Glyph { BACK, NEXT, LOCK, CHEVRON, CLOSE, TUNE, LEDGER }

/** 1.5dp 线描图标，只画有功能的几个：返回、进入、锁、展开、关闭、设置（两根滑杆）、本地数据（三行）。 */
@Composable
fun LineIcon(
    glyph: Glyph,
    color: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size)) {
        val s = this.size.width
        val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun line(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
        ) = drawLine(color, Offset(x1 * s, y1 * s), Offset(x2 * s, y2 * s), stroke.width, StrokeCap.Round)
        when (glyph) {
            Glyph.BACK -> {
                line(0.62f, 0.2f, 0.32f, 0.5f)
                line(0.32f, 0.5f, 0.62f, 0.8f)
            }
            Glyph.NEXT -> {
                line(0.38f, 0.2f, 0.68f, 0.5f)
                line(0.68f, 0.5f, 0.38f, 0.8f)
            }
            Glyph.CHEVRON -> {
                line(0.25f, 0.38f, 0.5f, 0.63f)
                line(0.5f, 0.63f, 0.75f, 0.38f)
            }
            Glyph.CLOSE -> {
                line(0.28f, 0.28f, 0.72f, 0.72f)
                line(0.72f, 0.28f, 0.28f, 0.72f)
            }
            Glyph.LOCK -> {
                drawRoundRect(color, Offset(0.22f * s, 0.46f * s), Size(0.56f * s, 0.4f * s), CornerRadius(0.08f * s), style = stroke)
                val arc = Path().apply { moveTo(0.34f * s, 0.46f * s) }
                arc.cubicTo(0.34f * s, 0.12f * s, 0.66f * s, 0.12f * s, 0.66f * s, 0.46f * s)
                drawPath(arc, color, style = stroke)
            }
            Glyph.TUNE -> {
                line(0.15f, 0.35f, 0.85f, 0.35f)
                line(0.15f, 0.65f, 0.85f, 0.65f)
                drawCircle(color, 0.08f * s, Offset(0.36f * s, 0.35f * s), style = stroke)
                drawCircle(color, 0.08f * s, Offset(0.64f * s, 0.65f * s), style = stroke)
            }
            Glyph.LEDGER -> {
                line(0.2f, 0.3f, 0.8f, 0.3f)
                line(0.2f, 0.5f, 0.8f, 0.5f)
                line(0.2f, 0.7f, 0.6f, 0.7f)
            }
        }
    }
}

// ———————————————————— 公式与前提积木 ————————————————————

/** 前提积木的样子：IDLE 浅底可点，SELECTED 反白，MUTED 改了也不影响（灰掉），PLAIN 不当积木画。 */
enum class ChipState { IDLE, SELECTED, MUTED }

/** 嵌在公式里的前提积木：圆角 6dp，浅底；选中时墨底反白。 */
@Composable
fun FormulaPremiseChip(
    text: String,
    state: ChipState,
    style: TextStyle,
    onClick: (() -> Unit)? = null,
) {
    val bg by animateColorAsState(
        when (state) {
            ChipState.SELECTED -> Xw.colors.ink
            ChipState.IDLE -> Xw.colors.inkTint
            ChipState.MUTED -> Color.Transparent
        },
        damped(),
        label = "chip",
    )
    Text(
        typeset(text, style),
        style = style,
        color =
            when (state) {
                ChipState.SELECTED -> Xw.colors.background
                ChipState.IDLE -> Xw.colors.ink
                ChipState.MUTED -> Xw.colors.inkMuted
            },
        modifier =
            Modifier
                .background(bg, RoundedCornerShape(6.dp))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 题面按段落排：chip 给出某段前提的积木样子（null 就是普通文字），onTap 不为空时积木可点。程序题按换行分行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FormulaText(
    segments: List<List<String?>>,
    style: TextStyle = XwType.formulaLarge,
    center: Boolean = false,
    chip: (List<String>) -> ChipState? = { null },
    onTap: ((List<String>) -> Unit)? = null,
) {
    val rows = lines(segments)
    // 多行的是程序题：照代码排，等宽、左对齐、不排斜体
    val code = rows.size > 1
    val st = if (code) style.copy(fontFamily = XwType.Mono, fontSize = style.fontSize * 0.8f) else style
    val align = if (center && !code) Alignment.CenterHorizontally else Alignment.Start
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = align) {
        for (line in rows) {
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(1.dp, align)) {
                for ((text, ids) in line) {
                    val state = if (ids.isEmpty()) null else chip(ids)
                    if (state == null) {
                        Text(typeset(text, st), style = st, color = Xw.colors.ink, modifier = Modifier.padding(vertical = 2.dp))
                    } else {
                        FormulaPremiseChip(text, state, st, onTap?.let { { it(ids) } })
                    }
                }
            }
        }
    }
}

/** 片段按 "\n" 切成行，每行是（文字，前提编号）。 */
fun lines(segments: List<List<String?>>): List<List<Pair<String, List<String>>>> {
    val rows = mutableListOf(mutableListOf<Pair<String, List<String>>>())
    for (seg in segments) {
        val ids =
            seg
                .getOrNull(1)
                ?.split(" ")
                .orEmpty()
                .filter { it.isNotEmpty() }
        seg[0].orEmpty().split("\n").forEachIndexed { i, part ->
            if (i > 0) rows += mutableListOf<Pair<String, List<String>>>()
            if (part.isNotEmpty()) rows.last() += part to ids
        }
    }
    return rows.filter { it.isNotEmpty() }
}

/** 一行题面压成纯文字（列表摘要用）。 */
fun plain(segments: List<List<String?>>) = lines(segments).joinToString(" ") { line -> line.joinToString("") { it.first } }

/**
 * 行内差异：在变式题面里，唯一改动的那处前提先写原来的（删除线、灰），紧跟着写新的（砖红、7% 底色）。
 * 其余文字照常，不再另起两行对照。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineDiffFormula(
    original: Side,
    variant: Side,
    style: TextStyle = XwType.formulaLarge,
    center: Boolean = true,
) {
    val changed = variant.changed
    val before = lines(original.segments).flatten().filter { changed != null && changed in it.second }.map { it.first }
    var k = 0
    val rows = lines(variant.segments)
    val code = rows.size > 1
    val st = if (code) style.copy(fontFamily = XwType.Mono, fontSize = style.fontSize * 0.8f) else style
    val align = if (center && !code) Alignment.CenterHorizontally else Alignment.Start
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = align) {
        for (line in rows) {
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(1.dp, align)) {
                for ((text, ids) in line) {
                    if (changed != null && changed in ids) {
                        before.getOrNull(k++)?.takeIf { it != text }?.let { old ->
                            // 单个正负号划掉以后像 ±，只把它变灰，新值紧跟在后面
                            val sign = old.trim() in setOf("+", "-", "⁺", "⁻")
                            Text(
                                typeset(old, st),
                                style = if (sign) st else st.copy(textDecoration = TextDecoration.LineThrough),
                                color = Xw.colors.inkMuted,
                                modifier = Modifier.padding(end = 4.dp, top = 1.dp, bottom = 1.dp),
                            )
                        }
                        Text(
                            typeset(text, st),
                            style = st.copy(fontWeight = FontWeight.Medium),
                            color = Xw.colors.perturb,
                            modifier =
                                Modifier
                                    .background(Xw.colors.perturbTint, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    } else {
                        Text(typeset(text, st), style = st, color = Xw.colors.ink, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
    }
}

private val variable = Regex("(?<![A-Za-z])[A-Za-z](?![A-Za-z])")

/** 公式排版：单个拉丁字母是变量，排斜体；lim、sin、ln 这类函数名照旧正体；连字符换成真正的减号。 */
fun math(text: String): AnnotatedString =
    buildAnnotatedString {
        val t = text.replace(Regex("-(?!>)"), "−")
        var last = 0
        for (m in variable.findAll(t)) {
            append(t, last, m.range.first)
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(m.value) }
            last = m.range.last + 1
        }
        append(t, last, t.length)
    }

/** 衬线的公式字体走数学排版，其余（等宽代码、正文）原样。 */
fun typeset(
    text: String,
    style: TextStyle,
) = if (style.fontFamily == XwType.Serif && style.fontFeatureSettings != null) math(text) else AnnotatedString(text)

// ———————————————————— 版面 ————————————————————

/** 把后面的内容推到页底：主按钮总在拇指够得着的地方，不悬在半屏。 */
@Composable
fun ColumnScope.Push() = Spacer(Modifier.weight(1f))

/** 稿纸区：题面居中，上下留足白。 */
@Composable
fun Stage(content: @Composable ColumnScope.() -> Unit) =
    Column(
        Modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )

/** 顶栏右侧的步骤刻度：等宽「1/2」加两段短线，走过的一段是墨色。 */
@Composable
fun Steps(at: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("步骤 $at/2", style = XwType.metricSmall, color = Xw.colors.inkMuted, modifier = Modifier.padding(end = 6.dp))
        repeat(2) {
            Box(Modifier.size(18.dp, 2.dp).background(if (it < at) Xw.colors.ink else Xw.colors.hairline, RoundedCornerShape(1.dp)))
        }
    }
}

/** 一个大号等宽数字，下面一行小字说它是什么。 */
@Composable
fun Figure(
    value: String,
    label: String,
    color: Color = Xw.colors.ink,
) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(value, style = XwType.figure, color = color)
    Text(label, style = XwType.label, color = Xw.colors.inkMuted)
}
