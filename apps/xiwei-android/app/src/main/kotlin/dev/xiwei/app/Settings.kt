package dev.xiwei.app

import android.content.Context
import androidx.core.content.edit

/** 大模型和服务器设置，只存在这台手机的应用私有目录里，不进代码、不上传。 */
class Settings(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var llmKey by text("llm_key", "")

    // 默认 DeepSeek 官方接口，deepseek-flash 能看图。存盘的键换过名：旧版存下的 OpenRouter 地址不再沿用
    var llmBase by text("api_base", "https://api.deepseek.com")
    var llmModel by text("api_model", "deepseek-flash")

    /** 空着就用手机里的引擎；填了就走 FastAPI 服务器。 */
    var serverUrl by text("server_url", "")

    private fun text(
        key: String,
        default: String,
    ) = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        override fun getValue(
            thisRef: Any?,
            property: kotlin.reflect.KProperty<*>,
        ) = prefs.getString(key, null)?.ifBlank { null } ?: default // 清空了就回到默认的接口地址和模型

        override fun setValue(
            thisRef: Any?,
            property: kotlin.reflect.KProperty<*>,
            value: String,
        ) = prefs.edit { putString(key, value.trim()) }
    }
}
