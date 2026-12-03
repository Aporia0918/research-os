package dev.xiwei.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.xiwei.app.Home
import dev.xiwei.app.Settings
import dev.xiwei.app.UiState
import dev.xiwei.app.data.Question
import dev.xiwei.core.Radar
import dev.xiwei.core.Seal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val day = SimpleDateFormat("M 月 d 日", Locale.CHINA)

@Composable
private fun Title(
    text: String,
    sub: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
        sub?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// ———————————————————— 首页：雷达、待复测、账本 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    home: Home,
    onImport: () -> Unit,
    onReview: (String) -> Unit,
    onOpen: (Question) -> Unit,
    onSettings: () -> Unit,
) {
    val points = Radar.points(home.mastery)
    val now = System.currentTimeMillis()
    val due = home.premises.filter { !it.sealed && (it.due ?: Long.MAX_VALUE) <= now }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Title("析微", "AI 说的对吗？改一处前提，看你是否真的懂")
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSettings) { Text("设置") }
    }
    Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("粘贴一道 AI 讲过的题") }
    Text(
        "也可以在 DeepSeek、豆包里选中题目和解答，点「分享 → 用析微破幻」",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Panel("脆弱前提雷达 · 越靠外越脆弱", Prism.Amber) {
        RadarChart(points)
        val alerts = Radar.alerts(points)
        if (home.premises.isEmpty()) {
            Text("还没有独立作答。做完第一道变式，这里会亮起来。", style = MaterialTheme.typography.bodyMedium)
        }
        alerts.forEach { a ->
            Text(
                "预警：你在「${a.meta.label}」上不止一处薄弱（${a.axes.joinToString("、") { it.label }}）" +
                    if (a.crossSubject) "，而且跨了学科" else "",
                color = Prism.Laser,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (home.assisted > 0) {
            Text(
                "有 ${home.assisted} 次作答看过提示，按 AI 帮助隔离没有计入掌握度",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (due.isNotEmpty()) {
        Panel("该复测了", Prism.Laser) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                due.forEach { p -> AssistChip(onClick = { onReview(p.kc) }, label = { Text(p.kc) }) }
            }
        }
    }
    val sealed = home.premises.filter { it.sealed }
    if (sealed.isNotEmpty()) {
        Panel("已封印", Prism.Jade) {
            Text(sealed.joinToString("、") { it.kc }, color = Prism.Jade, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (home.questions.isNotEmpty()) {
        Panel("账本") {
            home.questions.take(12).forEach { q ->
                Text(
                    q.text.lines().first().take(40),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = Prism.Mono,
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(q) }.padding(vertical = 6.dp),
                )
            }
        }
    }
}

// ———————————————————— 导入：粘贴或分享进来的题面 ————————————————————

@Composable
fun ImportScreen(
    state: UiState,
    onEdit: (String) -> Unit,
    onParse: () -> Unit,
) {
    Title("读题", "题面、AI 的答案和解法都可以一起贴进来")
    OutlinedTextField(
        value = state.draft,
        onValueChange = onEdit,
        placeholder = { Text("例：求极限 lim(x→0+) |x|/x，AI 说答案是 1，因为 |x| = x") },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Prism.Mono),
        modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
    )
    Button(onClick = onParse, enabled = state.draft.isNotBlank() && state.busy == null, modifier = Modifier.fillMaxWidth()) {
        Text("拆出前提")
    }
}

// ———————————————————— 第 1 关：找承重墙 ————————————————————

@Composable
fun WallScreen(
    state: UiState,
    onTap: (List<String>) -> Unit,
    onEngine: () -> Unit,
) {
    val p = state.parsed ?: return
    Title("找承重墙", "哪一块前提一改，答案就跟着变？点它。")
    Panel(if (p.source == "llm") "大模型读出的题" else "规则读出的题", Prism.Amber) {
        ProblemText(
            p.segments,
            color = {
                    ids ->
                if (ids.all { it in state.notWalls }) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else Prism.Amber
            },
            onTap = onTap,
        )
        p.premises.forEach { pr ->
            val dead = pr.id in state.notWalls
            Text(
                "· ${pr.label}：${pr.text}" + if (dead) "（改了答案不变）" else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alpha(if (dead) 0.5f else 1f),
            )
        }
    }
    if (p.claim != null || p.steps.isNotEmpty()) {
        Panel("AI 的说法 · 先别信", Prism.Amber) {
            p.claim?.let { Text("答案：$it", fontFamily = Prism.Mono, fontWeight = FontWeight.SemiBold) }
            p.steps.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    p.llmError?.let {
        Text("大模型这次没读成（$it），已改用规则读题", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    p.aiKey?.let { key ->
        val label = p.premises.firstOrNull { it.id == key }?.label ?: key
        Text("大模型觉得承重墙在「$label」，你同意吗？自己点一下验证。", style = MaterialTheme.typography.bodyMedium, color = Prism.Amber)
    }
    OutlinedButton(onClick = onEngine, enabled = state.busy == null, modifier = Modifier.fillMaxWidth()) { Text("找不到，让引擎来挑") }
}

// ———————————————————— 第 2 关：棱镜拆弹 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DefuseScreen(
    state: UiState,
    onHint: () -> Unit,
    onSubmit: (String, Int) -> Unit,
) {
    val g = state.round ?: return
    val v = g.variant ?: return
    var typed by remember(v.key) { mutableStateOf("") }
    Title("棱镜拆弹", "原解析已锁住。只看改动，自己算出新答案。")
    PrismDiff(g.original!!, v)
    if (g.aiDisagrees == true) {
        Text("符号引擎算出的原题答案和 AI 说的不一样：AI 这次可能就错了。", color = Prism.Laser, style = MaterialTheme.typography.bodyMedium)
    }
    Panel("你的答案") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            v.options.forEach { o ->
                FilterChip(
                    selected = false,
                    onClick = { onSubmit(o.text, v.options.size) },
                    enabled = state.busy == null,
                    label = { Text(o.text, fontFamily = Prism.Mono) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                placeholder = { Text("或者自己写：-1、1/2、不存在、∞") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { onSubmit(typed, 0) }, enabled = typed.isNotBlank() && state.busy == null) { Text("交卷") }
        }
    }
    if (state.hinted) {
        Panel("提示 · 这次不计入掌握度", MaterialTheme.colorScheme.onSurfaceVariant) {
            Text(v.explain ?: "", style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        TextButton(onClick = onHint) { Text("看提示（看了这题就不算独立作答）") }
    }
}

// ———————————————————— 结果：单句盲区定位 ————————————————————

@Composable
fun ResultScreen(
    state: UiState,
    onNext: () -> Unit,
    onHome: () -> Unit,
) {
    val g = state.graded ?: return
    val after = state.after ?: return
    if (g.correct) {
        Stamp("✓ SymPy Verified", Prism.Jade)
        Text("答对了，新答案是 ${g.truth?.text}", style = MaterialTheme.typography.titleMedium, color = Prism.Jade)
    } else {
        Text(blindSpot(g.verdict, g.missed, g.errors), style = MaterialTheme.typography.titleMedium, color = Prism.Laser)
        Text("正确答案：${g.truth?.text}", fontFamily = Prism.Mono, style = MaterialTheme.typography.bodyLarge)
        g.why.firstOrNull()?.let {
            Text("常见原因：$it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Panel("「${after.kc}」") {
        if (g.assisted) {
            Text("看过提示，这次不计入掌握度。", style = MaterialTheme.typography.bodyMedium)
        } else {
            MasteryBar(
                "掌握度 ${pct(state.masteryBefore ?: 0.0)} → ${pct(after.mastery)}",
                after.mastery,
                if (g.correct) Prism.Jade else Prism.Laser,
            )
        }
        val stage =
            when (after.seal.stage) {
                Seal.Stage.SEALED -> "已封印：隔天两次独立答对，掌握度过 95%"
                Seal.Stage.STUNNED -> "已击晕：隔一天再独立答对一次，掌握度够了就封印"
                Seal.Stage.OPEN -> "还没击晕"
            }
        Text(
            stage,
            style = MaterialTheme.typography.bodyMedium,
            color = if (after.sealed) Prism.Jade else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        after.due?.let { Text("下次复测：${day.format(Date(it))}", style = MaterialTheme.typography.bodyMedium) }
        Text("判分：${g.verifier}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Button(onClick = onNext, enabled = state.busy == null, modifier = Modifier.fillMaxWidth()) { Text("再来一道变式") }
    OutlinedButton(onClick = onHome, modifier = Modifier.fillMaxWidth()) { Text("回首页") }
}

/** 盲区定位只说一句：能锁定一处前提就点名，锁不定就说待复核。 */
internal fun blindSpot(
    verdict: String,
    missed: List<String>,
    errors: List<String>,
) = when (verdict) {
    "missed" -> "盲区：你没注意到${missed.first()}"
    "review" -> "待复核：可能漏看了${missed.joinToString("，或")}"
    "error" -> "答案落在常见错因上：${errors.first()}"
    else -> "前提都看到了，是计算出了错"
}

private fun pct(x: Double) = "${(x * 100).toInt()}%"

// ———————————————————— 设置 ————————————————————

@Composable
fun SettingsScreen(
    settings: Settings,
    onSave: (String, String, String, String) -> Unit,
) {
    var key by remember { mutableStateOf(settings.llmKey) }
    var base by remember { mutableStateOf(settings.llmBase) }
    var model by remember { mutableStateOf(settings.llmModel) }
    var server by remember { mutableStateOf(settings.serverUrl) }
    Title("设置", "密钥只存在这台手机里。不填也能用：规则读题 + 手机内置符号引擎。")
    OutlinedTextField(
        key,
        { key = it },
        label = { Text("大模型 API Key（可选）") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(base, { base = it }, label = { Text("接口地址（OpenAI 兼容）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(model, { model = it }, label = { Text("模型") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        server,
        { server = it },
        label = { Text("FastAPI 服务器（可选，空着用手机内置引擎）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onSave(key, base, model, server) },
        colors = ButtonDefaults.buttonColors(containerColor = Prism.Jade),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("保存") }
}
