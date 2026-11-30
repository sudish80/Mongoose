package dev.ollamobile.app.ui

import java.util.Locale
import kotlin.math.roundToLong

/** Human-readable byte counts without fake precision. */
fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024
        i++
    }
    return if (i == 0) "${v.roundToLong()} ${units[i]}"
    else String.format(Locale.US, "%.1f %s", v, units[i])
}

/** "1.2 GB" from bytes. */
fun formatBytesShort(bytes: Long): String = formatBytes(bytes)

/** mm:ss or h:mm:ss from milliseconds. */
fun formatDurationMs(ms: Long): String {
    if (ms <= 0) return "0s"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return when {
        h > 0 -> String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        m > 0 -> String.format(Locale.US, "%02d:%02d", m, s)
        else -> "${s}s"
    }
}

fun formatTps(tps: Double): String =
    if (tps <= 0) "—" else String.format(Locale.US, "%.1f", tps)

fun formatPercent(fraction: Float): String =
    "${(fraction.coerceIn(0f, 1f) * 100).roundToLong()}%"

fun formatCount(n: Long): String = if (n < 0) "—" else "$n"
