package dev.fotogramia.feature.projects

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Fecha de modificación legible: "Hoy, 14:05", "Ayer", "Hace 3 días" durante la última semana y
 * la fecha corta después ("6 dic 2025"). Se calcula en días de calendario de la zona del teléfono.
 */
object RelativeDate {
    private val SPANISH = Locale.forLanguageTag("es")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", SPANISH)
    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", SPANISH)

    fun format(timeMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochMilli(timeMs).atZone(zone)
        val days = ChronoUnit.DAYS.between(time.toLocalDate(), Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate())
        return when {
            days <= 0L -> "Hoy, ${TIME.format(time)}"
            days == 1L -> "Ayer"
            days < 7L -> "Hace $days días"
            // Los meses abreviados del español llevan punto ("dic."); se quita para que quede compacto.
            else -> DATE.format(time).replace(".", "")
        }
    }
}
