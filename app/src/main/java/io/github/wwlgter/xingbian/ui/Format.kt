package io.github.wwlgter.xingbian.ui

import java.util.Locale

fun size(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun dur(ms: Long): String {
    val s = ms / 1000
    return if (s < 60) "${s} 秒" else "${s / 60} 分 ${s % 60} 秒"
}

/** 增益类数值：+3 / -2 / 0 */
fun signed(v: Int, unit: String = ""): String =
    (if (v > 0) "+$v" else "$v") + unit
