package com.ordersystem.client

import com.ordersystem.shared.ApiError
import com.ordersystem.shared.CreateOrderRequest
import com.ordersystem.shared.HEADER_API_KEY
import com.ordersystem.shared.HealthResponse
import com.ordersystem.shared.Order
import com.ordersystem.shared.Product
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 供界面直接展示的友好错误。 */
class ApiException(message: String) : Exception(message)

/**
 * 基于 HttpURLConnection 的轻量 API 客户端。
 *
 * [baseUrl] 是 Cloudflare Tunnel 暴露出的 https 根地址（不带路径），
 * 例如 `https://xxxx.trycloudflare.com`。除健康检查外，所有请求都带
 * `X-Api-Key` 请求头。超时统一为 10 秒。
 */
class ApiClient(
    baseUrl: String,
    private val apiKey: String,
) {
    private val baseUrl: String = baseUrl.trim().trimEnd('/')

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun health(): HealthResponse =
        json.decodeFromString(request(method = "GET", path = "/api/health", authenticated = false))

    suspend fun products(): List<Product> =
        json.decodeFromString(request(method = "GET", path = "/api/products", authenticated = true))

    suspend fun orders(): List<Order> =
        json.decodeFromString(request(method = "GET", path = "/api/orders", authenticated = true))

    suspend fun createOrder(requestBody: CreateOrderRequest): Order =
        json.decodeFromString(
            request(
                method = "POST",
                path = "/api/orders",
                body = json.encodeToString(requestBody),
                authenticated = true,
            )
        )

    private suspend fun request(
        method: String,
        path: String,
        body: String? = null,
        authenticated: Boolean,
    ): String = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) {
            throw ApiException("尚未填写服务端隧道 URL，请先到「设置」页填写。")
        }

        val connection = try {
            (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                if (authenticated && apiKey.isNotBlank()) {
                    setRequestProperty(HEADER_API_KEY, apiKey)
                }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
        } catch (e: IOException) {
            throw ApiException("无法连接服务器，请检查隧道 URL 与网络：${e.message ?: "未知错误"}")
        }

        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }

            val code = connection.responseCode
            val text = if (code in 200..299) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }

            if (code !in 200..299) {
                val serverMessage = text.takeIf { it.isNotBlank() }?.let {
                    runCatching { json.decodeFromString<ApiError>(it).error }.getOrNull()
                }
                throw ApiException(serverMessage?.takeIf { it.isNotBlank() } ?: "请求失败（HTTP $code）")
            }
            text
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException("无法连接服务器，请检查隧道 URL 与网络：${e.message ?: "未知错误"}")
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
    }
}
