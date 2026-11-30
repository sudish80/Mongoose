package dev.ollamobile.app.ui

import java.io.File

/**
 * Real CPU capability detection from /proc/cpuinfo (never assumed).
 * NEON = asimd; dotprod = asimddp; i8mm = i8mm.
 */
object CpuFeatures {

    data class Features(val neon: Boolean, val dotprod: Boolean, val i8mm: Boolean) {
        val label: String
            get() {
                val parts = mutableListOf("NEON")
                if (dotprod) parts += "dotprod"
                if (i8mm) parts += "i8mm"
                return parts.joinToString(", ")
            }
    }

    fun detect(): Features {
        var neon = false
        var dotprod = false
        var i8mm = false
        try {
            val text = File("/proc/cpuinfo").readText()
            neon = text.contains("asimd")
            dotprod = text.contains("asimddp")
            i8mm = text.contains("i8mm")
        } catch (_: Exception) {
        }
        return Features(neon, dotprod, i8mm)
    }
}
