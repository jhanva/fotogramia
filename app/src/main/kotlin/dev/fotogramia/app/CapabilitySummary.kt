package dev.fotogramia.app

import dev.fotogramia.engine.export.DeviceCodecReport
import dev.fotogramia.engine.export.VideoCodecSupport

/**
 * Resumen legible de las capacidades de export (Fase 6 B): la tabla de códecs queda como detalle y
 * arriba se dice en una frase qué puede hacer el teléfono.
 */
object CapabilitySummary {
    private const val AVC = "video/avc"
    private const val HEVC = "video/hevc"

    fun describe(report: DeviceCodecReport): String {
        val levels = listOf(AVC to "H.264", HEVC to "HEVC").mapNotNull { (mime, name) ->
            report.bestEncoder(mime)?.let { name to level(it) }
        }
        if (levels.isEmpty()) return "No se encontró un codificador de video compatible."
        val byLevel = levels.groupBy({ it.second }, { it.first })
        val parts = byLevel.entries.sortedByDescending { it.key.rank }.map { (level, names) ->
            "${level.label} en ${names.joinToString(" y ")}"
        }
        val hdr = report.encoders.any { it.mimeType == HEVC && it.hdrEditing }
        return "Este teléfono exporta hasta ${parts.joinToString("; hasta ")}" +
            (if (hdr) ", y conserva HDR en HEVC." else ".")
    }

    private enum class Level(val label: String, val rank: Int) {
        UHD60("4K a 60 cuadros/s", 4),
        UHD30("4K a 30 cuadros/s", 3),
        FHD60("1080p a 60 cuadros/s", 2),
        FHD("1080p", 1),
    }

    private fun level(codec: VideoCodecSupport): Level = when {
        codec.supports4k60 -> Level.UHD60
        codec.supports4k30 -> Level.UHD30
        codec.supports1080p60 -> Level.FHD60
        else -> Level.FHD
    }
}
