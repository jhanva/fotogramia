package dev.fotogramia.engine.playback

import dev.fotogramia.engine.model.Clip
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Geometría del escenario de la medición: los cortes separados de una misma fuente, acelerados
 * [velocidad] veces, uno a continuación del otro en la pista principal. Con la fuente a 60 cuadros y
 * velocidad 2,5 en un lienzo de 30 fps, cada cuadro de salida avanza exactamente cinco cuadros de la
 * fuente, y eso es lo que el código de cuadro permite comprobar. Es lógica pura: la usan el plan de la
 * prueba instrumentada y las pruebas JVM.
 */
internal class FluidezGeometria(
    fpsFuente: Int,
    cantidadCortes: Int,
    val velocidad: Double,
    segundos: Int,
    val fpsLienzo: Int,
    separacionS: Double,
    inicioS: Double,
    medioId: String,
) {
    val usPorCuadroFuente: Double = 1_000_000.0 / fpsFuente

    /** Cuadros de la fuente que avanza la reproducción por cuadro de salida. */
    val pasoCuadros: Double = velocidad * fpsFuente / fpsLienzo

    /** Clips de la pista principal, con el medio y los tiempos de la fuente original. */
    val clips: List<Clip>
    val cortes: List<FluidezCorte>

    /** Segundos que debe durar la fuente para contener todos los cortes y un margen final. */
    val segundosFuente: Int

    init {
        val cuadrosSalida = segundos * fpsLienzo
        val separacionCuadros = (separacionS * fpsFuente).roundToInt()
        val base = cuadrosSalida / cantidadCortes
        val resto = cuadrosSalida % cantidadCortes
        val clipsCreados = ArrayList<Clip>()
        val cortesCreados = ArrayList<FluidezCorte>()
        var cuadroFuente = (inicioS * fpsFuente).roundToInt()
        var inicioProyecto = 0L
        for (i in 0 until cantidadCortes) {
            val cuadrosDeSalida = base + if (i < resto) 1 else 0
            val duracionProyectoUs = cuadrosDeSalida * 1_000_000L / fpsLienzo
            val duracionFuenteUs = (duracionProyectoUs * velocidad).roundToLong()
            val cuadrosFuente = ceil(duracionFuenteUs / usPorCuadroFuente).toInt()
            val clip = Clip(
                id = "c$i",
                mediaId = medioId,
                timelineStartUs = inicioProyecto,
                sourceStartUs = (cuadroFuente * usPorCuadroFuente).roundToLong(),
                sourceDurationUs = duracionFuenteUs,
                speed = velocidad,
            )
            clipsCreados += clip
            cortesCreados += FluidezCorte(i, cuadroFuente, cuadrosFuente, clip.timelineStartUs, clip.timelineDurationUs, cuadrosDeSalida)
            inicioProyecto = clip.timelineEndUs
            cuadroFuente += cuadrosFuente + separacionCuadros
        }
        clips = clipsCreados
        cortes = cortesCreados
        segundosFuente = ceil((cuadroFuente - separacionCuadros).toDouble() / fpsFuente).toInt() + 1
    }

    val duracionProyectoUs: Long get() = clips.last().timelineEndUs

    /** Cuadros de salida del escenario completo (el objetivo de la medición: `segundos x fpsLienzo`). */
    val salidasTotales: Int get() = cortes.sumOf { it.salidas }

    /** Cuadros de la fuente que cubren los cortes y que la cadencia descarta a propósito (no son una pérdida). */
    val descartesIntencionales: Int get() = cortes.sumOf { it.cuadros - it.salidas }
}
