package dev.ollamobile.core.monitor

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import java.io.File
import kotlin.math.min
import kotlin.math.roundToLong

data class DeviceMemory(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowMemory: Boolean,
    val thresholdBytes: Long?,
) {
    val usedFraction: Float
        get() = if (totalRamBytes > 0) 1f - availableRamBytes.toFloat() / totalRamBytes else 0f
}

data class ProcessMemory(
    val rssBytes: Long,
    val vmsBytes: Long,
    val nativePssBytes: Long?,
    val javaHeapBytes: Long?,
)

data class StorageStats(
    val internalFreeBytes: Long,
    val internalTotalBytes: Long,
    val modelDirBytes: Long,
)

data class ThermalState(
    /** PowerManager.getThermalHeadroom * 100, 0..99; null when unsupported. */
    val headroomPercent: Int?,
)

/** Linear token-rate tracker with a decaying window. */
class TokenRateTracker(private val windowMs: Long = 3000) {
    private data class Sample(val tokens: Int, val atMs: Long)

    private val samples = ArrayDeque<Sample>()

    @Synchronized
    fun add(tokens: Int, elapsedNs: Long) {
        val now = System.currentTimeMillis()
        samples.addLast(Sample(tokens, now))
        // keep the window sliding (ignore elapsedNs; caller-driven rate)
        while (samples.size > 1 && (now - samples.first().atMs) > windowMs) {
            samples.removeFirst()
        }
    }

    /** Tokens per second over the current window (0 when empty). */
    @Synchronized
    fun tokensPerSecond(): Double {
        if (samples.isEmpty()) return 0.0
        val first = samples.first()
        val last = samples.last()
        val span = last.atMs - first.atMs
        if (span < 50) return 0.0
        val tokens = samples.sumOf { it.tokens }.toDouble()
        return tokens / (span / 1000.0)
    }

    @Synchronized
    fun reset() = samples.clear()
}

/**
 * Real device metrics. All reads are cheap and can run on any thread; they are
 * deliberately cold-path (no polling loops here).
 */
class RuntimeMonitor(private val context: Context) {

    private val activityManager: ActivityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    fun memory(): DeviceMemory {
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return DeviceMemory(
            totalRamBytes = info.totalMem,
            availableRamBytes = info.availMem,
            lowMemory = info.lowMemory,
            thresholdBytes = if (Build.VERSION.SDK_INT >= 16) info.threshold else null,
        )
    }

    /** Native RSS/VMS from /proc/self/statm (pages × page size). */
    fun processMemory(): ProcessMemory {
        val pageSize = 4096L
        var rss = 0L
        var vms = 0L
        try {
            val fields = File("/proc/self/statm").readText().trim().split(" ")
            if (fields.size >= 2) {
                vms = fields[0].toLong() * pageSize
                rss = fields[1].toLong() * pageSize
            }
        } catch (_: Exception) {
        }
        val debugInfo = Debug.getMemoryInfo()
        return ProcessMemory(
            rssBytes = rss,
            vmsBytes = vms,
            nativePssBytes = if (Build.VERSION.SDK_INT >= 23) debugInfo.nativePss.toLong() * 1024 else null,
            javaHeapBytes = debugInfo.getTotalPss().toLong() * 1024,
        )
    }

    @SuppressLint("SdCardPath")
    fun storage(): StorageStats {
        val internal = StatFs(Environment.getDataDirectory().absolutePath)
        val modelDir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
        val modelBytes = modelDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return StorageStats(
            internalFreeBytes = internal.availableBytes,
            internalTotalBytes = internal.totalBytes,
            modelDirBytes = modelBytes,
        )
    }

    fun thermal(): ThermalState {
        if (Build.VERSION.SDK_INT >= 29) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return try {
                val headroom = pm?.getThermalHeadroom(0) ?: -1.0f
                ThermalState(if (headroom >= 0) (headroom * 100).roundToLong().toInt() else null)
            } catch (_: Exception) {
                ThermalState(null)
            }
        }
        return ThermalState(null)
    }

    /**
     * Safe RAM budget for a single loaded model: warn above [warnFraction],
     * refuse above [refuseFraction]. Fractions are of available RAM (free +
     * reclaimable in practice) — we use available RAM directly, which is the
     * conservative choice for a phone.
     */
    fun canFit(estimateBytes: Long, warnFraction: Float = 0.5f, refuseFraction: Float = 0.9f): FitVerdict {
        val mem = memory()
        val available = mem.availableRamBytes
        return when {
            estimateBytes <= 0 -> FitVerdict.OK
            estimateBytes >= refuseFraction * available -> FitVerdict.REFUSE
            estimateBytes >= warnFraction * available -> FitVerdict.WARN
            else -> FitVerdict.OK
        }
    }

    enum class FitVerdict { OK, WARN, REFUSE }

    /** Free storage after reserving the model file size. */
    fun storageAfterModel(sizeBytes: Long): StorageStats =
        storage().let { it.copy(internalFreeBytes = (it.internalFreeBytes - sizeBytes).coerceAtLeast(0)) }
}
