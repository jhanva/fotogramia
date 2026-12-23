package dev.fotogramia.feature.export

import dev.fotogramia.core.designsystem.SafeZoneGuide
import dev.fotogramia.core.designsystem.TimeFormat
import dev.fotogramia.engine.export.VideoCodec

/**
 * Perfil publicitario vertical. Cada cifra sale de la documentación oficial de la plataforma,
 * consultada el 2026-12-22; lo que la plataforma no publica queda en `null` y no se comprueba:
 *
 * - Reels: Meta Ads Guide, "Instagram Reels" (video): 9:16, 1440 x 2560 recomendado, H.264, fps fijo
 *   (sin valor), AAC estéreo de 128 kbps o más, hasta 15 minutos y 4 GB, ancho mínimo 250 px (500 px
 *   si dura 30 s o más), sin edit lists.
 * - TikTok: Business Help Center, anuncios In-Feed: 9:16 de 540 x 960 como mínimo, hasta 10 minutos,
 *   500 MB o menos, 516 kbps o más; en la guía de buenas prácticas, 720p como mínimo (la guía para
 *   pequeñas empresas sugiere 1080 x 1920). No publica códec, fps ni márgenes numéricos.
 * - Shorts: YouTube Help (cuadrado o vertical, hasta 3 minutos) y YouTube Shorts Ads (9:16 de
 *   1080 x 1920). Los bitrates de referencia son los de "Recommended upload encoding settings".
 *
 * Que un valor figure aquí no significa que la plataforma rechace lo demás: son los límites y
 * recomendaciones que publica, y [AdProfiles.evaluate] los presenta como avisos.
 */
enum class AdProfile(
    val label: String,
    val description: String,
    val guide: SafeZoneGuide,
    /** Lado corto recomendado o sugerido por la plataforma. */
    val preferredShortSide: Int,
    val maxDurationUs: Long?,
    val maxFileBytes: Long?,
    /** Tasa de video mínima que pide la plataforma, en bits por segundo. */
    val minVideoBitrate: Int?,
    /** Alto y ancho mínimos del lado largo y el corto, si los hay. */
    val minShortSide: Int?,
    val minLongSide: Int?,
    /** La plataforma admite también video cuadrado (Shorts). */
    val acceptsSquare: Boolean,
    /** La plataforma pide fps fijo (Reels). */
    val fixedFrameRate: Boolean,
    /** Solo H.264 está documentado como compatible. */
    val requiresH264: Boolean,
    val source: String,
) {
    REELS(
        label = "Reels",
        description = "9:16, 1440p, H.264, fps fijo",
        guide = SafeZoneGuide.REELS,
        preferredShortSide = 1440,
        maxDurationUs = 15 * MINUTE_US,
        maxFileBytes = 4_000_000_000L,
        minVideoBitrate = null,
        minShortSide = null,
        minLongSide = null,
        acceptsSquare = false,
        fixedFrameRate = true,
        requiresH264 = true,
        source = "Meta Ads Guide, Instagram Reels",
    ),
    TIKTOK(
        label = "TikTok",
        description = "9:16, 1080p, H.264, 516 kbps o más",
        guide = SafeZoneGuide.TIKTOK,
        preferredShortSide = 1080,
        maxDurationUs = 10 * MINUTE_US,
        maxFileBytes = 500_000_000L,
        minVideoBitrate = 516_000,
        minShortSide = 540,
        minLongSide = 960,
        acceptsSquare = false,
        fixedFrameRate = false,
        requiresH264 = false,
        source = "TikTok Business Help Center, anuncios In-Feed",
    ),
    SHORTS(
        label = "Shorts",
        description = "Vertical o cuadrado, hasta 3 min, 1080p",
        guide = SafeZoneGuide.SHORTS,
        preferredShortSide = 1080,
        maxDurationUs = 3 * MINUTE_US,
        maxFileBytes = null,
        minVideoBitrate = null,
        minShortSide = null,
        minLongSide = null,
        acceptsSquare = true,
        fixedFrameRate = false,
        requiresH264 = false,
        source = "YouTube Help: Shorts de tres minutos; YouTube Shorts Ads",
    ),
    ;
}

private const val MINUTE_US = 60_000_000L

enum class AdSeverity { OK, NOTE, WARNING }

data class AdCheck(val severity: AdSeverity, val message: String)

/** Lo que se evalúa de una exportación para un perfil. */
data class AdContext(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val durationUs: Long,
    val videoBitrate: Int,
    val estimatedBytes: Long,
    val codec: VideoCodec,
    val frameRate: FrameRate,
    val projectFrameRate: FrameRate,
)

object AdProfiles {

    /**
     * Tasa de video de referencia de YouTube para subir SDR, en bits por segundo, por lado corto y
     * frecuencia alta (48, 50 o 60 fps) o estándar (24, 25 o 30). 1440p y 2160p usan el extremo
     * inferior del rango publicado en 4K.
     */
    fun youtubeReferenceBitrate(shortSide: Int, highFrameRate: Boolean): Int? = when (shortSide) {
        1080 -> if (highFrameRate) 12_000_000 else 8_000_000
        1440 -> if (highFrameRate) 24_000_000 else 16_000_000
        2160 -> if (highFrameRate) 53_000_000 else 35_000_000
        else -> null
    }

    /** Frecuencias que YouTube llama altas. */
    fun isHighFrameRate(rate: FrameRate): Boolean = rate.value > 30.5

    fun isVerticalNineSixteen(width: Int, height: Int): Boolean = width.toLong() * 16 == height.toLong() * 9

    /** Resultado de comprobar [context] contra [profile]. Nunca bloquea: orienta antes de exportar. */
    fun evaluate(profile: AdProfile, context: AdContext): List<AdCheck> = buildList {
        val ratio = ExportPlanning.aspectLabel(context.canvasWidth, context.canvasHeight)
        val vertical = context.canvasWidth < context.canvasHeight
        val square = context.canvasWidth == context.canvasHeight
        when {
            isVerticalNineSixteen(context.canvasWidth, context.canvasHeight) -> add(AdCheck(AdSeverity.OK, "Proporción 9:16"))
            profile.acceptsSquare && (vertical || square) ->
                add(AdCheck(AdSeverity.NOTE, "El lienzo es $ratio: YouTube lo clasifica como Short, pero recomienda 9:16"))
            profile.acceptsSquare ->
                add(AdCheck(AdSeverity.WARNING, "El lienzo es $ratio: YouTube solo clasifica como Short el video cuadrado o vertical"))
            else -> add(AdCheck(AdSeverity.WARNING, "El lienzo es $ratio y ${profile.label} pide 9:16: cámbialo en Lienzo"))
        }

        val outShort = minOf(context.outputWidth, context.outputHeight)
        val outLong = maxOf(context.outputWidth, context.outputHeight)
        val tooSmall = (profile.minShortSide != null && outShort < profile.minShortSide) ||
            (profile.minLongSide != null && outLong < profile.minLongSide)
        when {
            tooSmall -> add(
                AdCheck(AdSeverity.WARNING, "${context.outputWidth}x${context.outputHeight} es menor que el mínimo de ${profile.label} (${profile.minShortSide}x${profile.minLongSide})"),
            )
            outShort < profile.preferredShortSide ->
                add(AdCheck(AdSeverity.NOTE, "Resolución menor que la recomendada (${profile.preferredShortSide}p)"))
            outShort > profile.preferredShortSide ->
                add(AdCheck(AdSeverity.NOTE, "Resolución mayor que la recomendada (${profile.preferredShortSide}p): el archivo pesa más"))
            else -> add(AdCheck(AdSeverity.OK, "Resolución recomendada (${profile.preferredShortSide}p)"))
        }
        if (profile.fixedFrameRate) {
            // Es un objetivo, no una garantía: que el archivo salga con fps fijo solo se confirma
            // midiéndolo una vez exportado, así que aquí no se da por cumplido.
            add(AdCheck(AdSeverity.NOTE, "Reels pide fps fijo: el objetivo es ${context.frameRate.label} fps y solo se confirma midiendo el archivo exportado"))
        }
        if (context.frameRate.value > context.projectFrameRate.value) {
            // No se afirma cómo se rellenan los cuadros de más: depende de los medios de origen.
            add(AdCheck(AdSeverity.NOTE, "Objetivo de ${context.frameRate.label} fps sobre los ${context.projectFrameRate.label} del proyecto: subir la frecuencia no asegura un movimiento más fluido, que depende de los medios de origen"))
        }

        if (profile.requiresH264) {
            if (context.codec == VideoCodec.H264) {
                add(AdCheck(AdSeverity.OK, "H.264"))
            } else {
                add(AdCheck(AdSeverity.WARNING, "${profile.label} documenta solo H.264: elige H.264"))
            }
        } else if (profile == AdProfile.SHORTS && context.codec != VideoCodec.H264) {
            add(AdCheck(AdSeverity.NOTE, "YouTube recomienda H.264 para subir"))
        }

        profile.maxDurationUs?.let { max ->
            if (context.durationUs > max) {
                add(AdCheck(AdSeverity.WARNING, "Dura ${TimeFormat.duration(context.durationUs)} y ${profile.label} admite hasta ${TimeFormat.duration(max)}"))
            }
        }
        profile.maxFileBytes?.let { max ->
            if (context.estimatedBytes > max) {
                add(AdCheck(AdSeverity.WARNING, "Tamaño estimado ${ExportPlanning.formatBytes(context.estimatedBytes)}, sobre el límite de ${ExportPlanning.formatBytes(max)}"))
            }
        }
        profile.minVideoBitrate?.let { min ->
            if (context.videoBitrate < min) {
                add(AdCheck(AdSeverity.WARNING, "Tasa de video ${ExportPlanning.bitrateLabel(context.videoBitrate)}, bajo el mínimo de ${ExportPlanning.bitrateLabel(min)}"))
            }
        }
        if (profile == AdProfile.SHORTS) {
            youtubeReferenceBitrate(outShort, isHighFrameRate(context.frameRate))?.let { reference ->
                if (context.videoBitrate < reference) {
                    add(AdCheck(AdSeverity.NOTE, "YouTube recomienda ${ExportPlanning.bitrateLabel(reference)} a ${outShort}p; sale ${ExportPlanning.bitrateLabel(context.videoBitrate)}"))
                }
            }
        }
    }
}
