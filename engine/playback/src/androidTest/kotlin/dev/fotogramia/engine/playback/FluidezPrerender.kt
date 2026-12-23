package dev.fotogramia.engine.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.export.prerender.Mp4SegmentJoiner
import dev.fotogramia.engine.export.prerender.PrerenderCache
import dev.fotogramia.engine.export.prerender.PrerenderEngine
import dev.fotogramia.engine.export.prerender.PrerenderPreview
import dev.fotogramia.engine.export.prerender.SegmentState
import dev.fotogramia.engine.model.Project
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Locale

/** El prerender real ([PrerenderEngine]), segmentado o unido, y lo que costó generarlo. */
internal class FluidezPrerenderado(val preview: PrerenderPreview, val descripcion: String)

@UnstableApi
internal object FluidezPrerender {

    private val memoria = HashMap<Boolean, FluidezPrerenderado>()

    /**
     * Prerender de [proyecto] con el perfil por omisión, desde una caché vacía. Mide además la
     * reutilización completa desde la caché y la regeneración tras editar el último rótulo. La reserva
     * de los segmentos dura hasta que termina el proceso de prueba. Con [unido] los segmentos se unen
     * en un solo archivo, como hace la app.
     */
    fun prerenderizar(contexto: Context, proyecto: Project, unido: Boolean = false): FluidezPrerenderado {
        memoria[unido]?.let { return it }
        val nombre = if (unido) "prerender-unido" else "prerender-segmentado"
        val carpeta = File(contexto.cacheDir, "fluidez/$nombre").apply { deleteRecursively() }
        val motor = PrerenderEngine(Media3ExportEngine(contexto), PrerenderCache(carpeta), joiner = if (unido) Mp4SegmentJoiner() else null)

        val inicio = System.nanoTime()
        val hitos = ArrayList<Long>()
        var hechos = 0
        val salida = runBlocking {
            motor.prerender(proyecto) { p ->
                if (p.segmentsDone > hechos) {
                    hechos = p.segmentsDone
                    hitos += msDesde(inicio)
                }
            }
        }
        val generacionMs = msDesde(inicio)

        val inicioCache = System.nanoTime()
        val repetido = runBlocking { motor.prerender(proyecto) }
        val cacheMs = msDesde(inicioCache)
        val reutilizados = repetido.reusedSegments
        repetido.preview.close()

        val editado = editarUltimoRotulo(proyecto)
        val faltan = motor.status(editado).segments.count { it.state == SegmentState.MISSING }
        val inicioEdicion = System.nanoTime()
        val reedicion = runBlocking { motor.prerender(editado) }
        val edicionMs = msDesde(inicioEdicion)
        reedicion.preview.close()
        val union = salida.join?.let {
            "; unión ok=${it.joined} fallo=${it.failure} audio ${it.audioMs} ms remux ${it.remuxMs} ms; " +
                "al editar: ok=${reedicion.join?.joined} audio rehecho=${reedicion.join?.audioRendered} remux ${reedicion.join?.remuxMs} ms"
        } ?: ""
        check(!unido || salida.join?.joined == true) { "No se unieron los segmentos: ${salida.join?.failure}" }

        val segmentos = salida.preview.segments
        val porSegmento = hitos.mapIndexed { i, t -> t - if (i == 0) 0 else hitos[i - 1] }
        val descripcion = String.format(
            Locale.ROOT,
            "$nombre real: %d tramos de %s ms, %.1f MB, generación %d ms (por segmento %s ms, %d renderizados), " +
                "repetido desde caché %d ms (%d reutilizados), editar el último rótulo %d segmento(s) %d ms, derivado %d ms",
            segmentos.size, segmentos.map { it.durationUs / 1000 }, segmentos.sumOf { it.file.length() } / 1e6,
            generacionMs, porSegmento, salida.renderedSegments, cacheMs, reutilizados, faltan, edicionMs, salida.preview.durationUs / 1000,
        ) + union
        return FluidezPrerenderado(salida.preview, descripcion).also { memoria[unido] = it }
    }

    private fun msDesde(inicioNs: Long) = (System.nanoTime() - inicioNs) / 1_000_000

    private fun editarUltimoRotulo(proyecto: Project): Project = proyecto.copy(
        tracks = proyecto.tracks.map { pista ->
            val ultimo = pista.clips.lastOrNull()
            val texto = ultimo?.text
            if (ultimo == null || texto == null) pista
            else pista.copy(clips = pista.clips.dropLast(1) + ultimo.copy(text = texto.copy(content = "Compra ya")))
        },
    )
}
