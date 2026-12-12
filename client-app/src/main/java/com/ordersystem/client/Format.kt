package com.ordersystem.client

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/** 金额分转元显示，例如 12345 -> ¥123.45，5 -> ¥0.05。 */
fun formatCents(cents: Long): String {
    val sign = if (cents < 0) "-" else ""
    val abs = kotlin.math.abs(cents)
    val yuan = abs / 100
    val fen = (abs % 100).toString().padStart(2, '0')
    return "$sign¥$yuan.$fen"
}

/**
 * 把服务端返回的创建时间格式化为本地时间显示。
 * 兼容 epoch 毫秒数字与 ISO-8601 字符串；无法解析时原样显示。
 */
fun formatCreatedAt(value: Any?): String {
    if (value == null) return ""
    if (value is Number) {
        val millis = value.toLong()
        // 小于 2001-09-09 的值多半是秒级时间戳，补成毫秒。
        val normalized = if (millis in 1 until 1_000_000_000_000L) millis * 1000 else millis
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(normalized))
    }
    val text = value.toString().trim()
    if (text.isEmpty()) return ""
    val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    val zone = ZoneId.systemDefault()
    runCatching { Instant.parse(text).atZone(zone).format(formatter) }
        .getOrNull()
        ?.let { return it }
    runCatching { OffsetDateTime.parse(text).atZoneSameInstant(zone).format(formatter) }
        .getOrNull()
        ?.let { return it }
    return text
}
