package dev.fotogramia.core.designsystem

import java.util.Locale

/** Formatos de tiempo para la UI. */
object TimeFormat {
    /** `m:ss` o `h:mm:ss`. */
    fun duration(us: Long): String {
        val totalSeconds = (us.coerceAtLeast(0) + 500_000) / 1_000_000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds) else "%d:%02d".format(Locale.ROOT, minutes, seconds)
    }

    /** `m:ss.cc` con centésimas, para el transporte del editor. */
    fun precise(us: Long): String {
        val clamped = us.coerceAtLeast(0)
        val totalCentis = clamped / 10_000
        val minutes = totalCentis / 6000
        val seconds = (totalCentis / 100) % 60
        val centis = totalCentis % 100
        return "%d:%02d.%02d".format(Locale.ROOT, minutes, seconds, centis)
    }
}
