package com.ordersystem.client

import android.content.Context
import java.net.URI

/** 客户端保存的服务端连接设置。 */
data class ClientSettings(
    val baseUrl: String = "",
    val apiKey: String = "",
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank()
}

/** 用 SharedPreferences 保存隧道 URL 与 API Key，减少额外依赖。 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ClientSettings = ClientSettings(
        baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty(),
        apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
    )

    fun save(settings: ClientSettings) {
        prefs.edit()
            .putString(KEY_BASE_URL, settings.baseUrl.trim().trimEnd('/'))
            .putString(KEY_API_KEY, settings.apiKey.trim())
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "client_settings"
        const val KEY_BASE_URL = "base_url"
        const val KEY_API_KEY = "api_key"
    }
}

/**
 * 校验服务端隧道 URL。合法时返回 null，否则返回可直接展示的中文提示。
 * 只允许 https 根地址（不带路径、查询串或片段），例如
 * `https://xxxx.trycloudflare.com`。
 */
fun validateBaseUrl(raw: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return "请填写服务端隧道 URL。"
    if (!value.startsWith("https://")) {
        return "隧道 URL 必须以 https:// 开头（不允许 http 明文地址）。"
    }
    val uri = try {
        URI(value)
    } catch (e: Exception) {
        return "隧道 URL 格式不正确，请检查后重试。"
    }
    if (uri.host.isNullOrBlank()) return "隧道 URL 缺少域名，请检查后重试。"
    if (!uri.userInfo.isNullOrEmpty()) return "隧道 URL 不要包含用户名或密码。"
    val path = uri.path.orEmpty()
    if (path.isNotEmpty() && path != "/") {
        return "隧道 URL 只填写根地址（域名部分），不要带路径。"
    }
    if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) {
        return "隧道 URL 不要带查询参数或 # 片段。"
    }
    return null
}
