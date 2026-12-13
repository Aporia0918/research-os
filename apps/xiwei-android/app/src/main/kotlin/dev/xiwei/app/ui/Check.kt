package dev.xiwei.app.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.xiwei.app.UiState
import dev.xiwei.app.engine.Doubt

// ———————————————————— 新建核验：手输或选图 ————————————————————

@Composable
fun ColumnScope.InputScreen(
    state: UiState,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onParse: () -> Unit,
    onAlbum: () -> Unit,
    onCamera: () -> Unit,
) {
    val idle = state.busy == null
    TopBar("新建核验", onBack) {
        TextAction("相册", onAlbum, enabled = idle, style = XwType.small)
        TextAction("拍照", onCamera, enabled = idle, style = XwType.small)
    }
    Text("题面、AI 的答案和解法可以一起贴进来。这一步只读题，不判对错。", style = XwType.small, color = Xw.colors.inkSecondary)
    PaperField(state.draft, onEdit, "例：求极限 lim(x→0+) 2|x|/x", mono = true, minHeight = 160.dp)
    state.parsed?.takeIf { !it.ok }?.let { LowConfidence(it.error) }
    Text("也可以在 DeepSeek、豆包里选中题目和解答，点「分享 → 析微」。", style = XwType.small, color = Xw.colors.inkMuted)
    Push()
    PrimaryButton("读题", onParse, enabled = state.draft.isNotBlank() && idle)
}

/** 低置信度边界态：读不出结构就不硬出题，标明退到哪一层、现在能做什么。 */
@Composable
private fun LowConfidence(error: String?) {
    Note(
        "识别置信度低 · 通用语义反事实模式（复赛接入，当前不出变式）。" + (error?.let { "\n$it" } ?: "") +
            "\n请对照原题改一改题面，再读一次。",
        Xw.colors.pending,
    )
}

// ———————————————————— 截图核对：纸张底部抽屉 ————————————————————

/**
 * 分享或截图读题后弹出的抽屉：原图折叠在上面，下面是纠偏后的大号题面。认得没把握的几个字带琥珀色虚下划线，
 * 点它在行内弹出候选（|x| / 1x1 / 手动编辑）。确认无误才进步骤 1。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckSheet(
    state: UiState,
    onEdit: (String) -> Unit,
    onResolve: (Doubt, String) -> Unit,
    onReread: () -> Unit,
    onConfirm: () -> Unit,
    onLater: () -> Unit,
) {
    var image by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var active by remember(state.doubts) { mutableStateOf<Doubt?>(null) }
    val p = state.parsed
    val idle = state.busy == null

    Text("核对题面", style = XwType.title, color = Xw.colors.ink)
    state.image?.let { bmp ->
        Accordion("原截图", image, { image = !image }, meta = "${bmp.width}×${bmp.height}") { Thumb(bmp) }
    }
    if (editing || (p != null && !p.ok)) {
        // 读不出时直接改；一改题面读题结果就清空，这时也要留在输入框里，不能跳回只读的题面
        PaperField(state.draft, {
            editing = true
            onEdit(it)
        }, "题面", mono = true, minHeight = 96.dp)
    } else {
        DoubtText(state.draft, state.doubts, active) { active = it.takeIf { d -> d != active } }
    }
    AnimatedVisibility(
        active != null,
        enter = expandVertically(damped()) + fadeIn(damped()),
        exit = shrinkVertically(damped()) + fadeOut(damped()),
    ) {
        active?.let { d ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(d.why, style = XwType.small, color = Xw.colors.pending)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    d.options.forEach { o ->
                        FormulaPremiseChip(o, if (o == d.text) ChipState.SELECTED else ChipState.IDLE, XwType.formula) {
                            active = null
                            onResolve(d, o)
                        }
                    }
                    TextAction("手动编辑", {
                        active = null
                        editing = true
                    }, style = XwType.small)
                }
            }
        }
    }
    if (state.fixes.isNotEmpty()) {
        Text("已按截图常见错字改过：" + state.fixes.joinToString("；"), style = XwType.small, color = Xw.colors.inkMuted)
    }
    state.check.forEach { Note(it, Xw.colors.pending) }
    p?.llmError?.let { Note("大模型这次没读成（$it），已改用规则读题", Xw.colors.inkMuted) }
    when {
        p == null && !idle -> ProgressThread(true)
        p != null && !p.ok -> LowConfidence(p.error)
        p != null -> Text("读成：" + plain(p.segments), style = XwType.small, color = Xw.colors.inkSecondary)
    }
    if (p?.ok == true && !editing) {
        PrimaryButton("确认题面 · 进入步骤 1", onConfirm, enabled = idle)
    } else {
        PrimaryButton("重新读题", {
            editing = false
            onReread()
        }, enabled = idle && state.draft.isNotBlank())
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (p?.ok == true && !editing) TextAction("手动编辑", { editing = true }, style = XwType.small)
        TextAction("稍后再核验", onLater, enabled = idle && p?.ok == true, style = XwType.small)
    }
}

@Composable
private fun Thumb(bmp: Bitmap) =
    Image(
        bmp.asImageBitmap(),
        "原截图",
        contentScale = ContentScale.FillWidth,
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(8.dp)),
    )

/** 大号题面：可疑的几个字下面画琥珀色虚线，点到哪段就把哪段交出去。 */
@Composable
private fun DoubtText(
    text: String,
    doubts: List<Doubt>,
    active: Doubt?,
    onTap: (Doubt) -> Unit,
) {
    val c = Xw.colors
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val spans = doubts.filter { it.at >= 0 && it.at + it.text.length <= text.length }
    val styled =
        buildAnnotatedString {
            var i = 0
            spans.sortedBy { it.at }.forEach { d ->
                if (d.at < i) return@forEach
                append(math(text.substring(i, d.at)))
                withStyle(SpanStyle(color = c.pending, background = if (d == active) c.pendingTint else c.background.copy(alpha = 0f))) {
                    append(math(d.text))
                }
                i = d.at + d.text.length
            }
            append(math(text.substring(i)))
        }
    Text(
        styled,
        style = XwType.formulaLarge,
        color = c.ink,
        onTextLayout = { layout = it },
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .pointerInput(spans) {
                    detectTapGestures { pos ->
                        val at = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                        spans.firstOrNull { at in it.at..(it.at + it.text.length) }?.let(onTap)
                    }
                }.drawBehind {
                    val l = layout ?: return@drawBehind
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                    spans.forEach { d ->
                        for (k in d.at until d.at + d.text.length) {
                            val box = l.getBoundingBox(k)
                            val y = box.bottom - 2.dp.toPx()
                            drawLine(c.pending, Offset(box.left, y), Offset(box.right, y), 1.2.dp.toPx(), pathEffect = dash)
                        }
                    }
                },
    )
}

/** 抽屉的底板：PaperElevated，上沿两个 16dp 圆角，一根短发丝当把手。 */
@Composable
fun SheetHandle() =
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.Center) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .height(3.dp)
                .fillMaxWidth(0.1f)
                .background(Xw.colors.hairline, RoundedCornerShape(2.dp)),
        )
    }
