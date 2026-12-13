package dev.xiwei.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.xiwei.app.Settings

@Composable
fun ColumnScope.SettingsScreen(
    settings: Settings,
    onBack: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
) {
    var key by rememberSaveable { mutableStateOf(settings.llmKey) }
    var base by rememberSaveable { mutableStateOf(settings.llmBase) }
    var model by rememberSaveable { mutableStateOf(settings.llmModel) }
    var server by rememberSaveable { mutableStateOf(settings.serverUrl) }
    TopBar("设置", onBack)
    Text(
        "钥匙只存在这台手机里。填了 DeepSeek 的 API Key，截图和照片就由大模型看图读题；不填也能用：手机本地识别文字、规则读题、模板写规则。",
        style = XwType.small,
        color = Xw.colors.inkSecondary,
    )
    SectionLabel("大模型（可选）")
    Caption("API Key")
    PaperField(key, { key = it }, "DeepSeek 开放平台里建的 API Key", singleLine = true, secret = true)
    Caption("接口地址（OpenAI 兼容）")
    PaperField(base, { base = it }, "https://api.deepseek.com", singleLine = true, mono = true)
    Caption("模型")
    PaperField(model, { model = it }, "deepseek-flash（要能看图）", singleLine = true, mono = true)
    SectionLabel("服务器（可选）")
    PaperField(server, { server = it }, "FastAPI 地址，空着用手机内置引擎", singleLine = true, mono = true)
    Push()
    PrimaryButton("保存", { onSave(key, base, model, server) })
}

/** 输入框上方的小字段名：有值时占位字看不见，靠它说明这一栏是什么。 */
@Composable
private fun Caption(text: String) = Text(text, style = XwType.small, color = Xw.colors.inkMuted)
