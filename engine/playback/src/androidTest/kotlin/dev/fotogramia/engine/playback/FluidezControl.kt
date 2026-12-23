package dev.fotogramia.engine.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.export.Media3ExportEngine
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import kotlinx.coroutines.runBlocking
import java.io.File

/*
 * Control continuo prerenderizado: el mismo proyecto (7 cortes a 2,5x, audio, y rótulos según la
 * variante) exportado a un único archivo H.264 al tamaño del lienzo y a su frecuencia, y reproducido en
 * el preview como un solo clip a velocidad 1. Sirve para acotar el beneficio que podría dar un prerender
 * o una caché de render al editor: cuánto de lo que se mide viene de decodificar 4K60, cambiar de
 * velocidad, montar el control de cadencia y cambiar de decodificador en cada corte, y cuánto del propio
 * reproductor o de la pantalla. Los límites de lo que dice (cota superior, sin el costo de generarlo ni
 * de invalidarlo) están en FluidezComparacion.LIMITES y se imprimen con cada comparación.
 *
 * Se exporta con el export real de la app (Media3ExportEngine), así que mide también el estado actual de
 * ese camino: el archivo se regenera en cada corrida salvo que se pida la caché (`fluidez.controlCache`).
 */

/** Variantes del control. */
internal enum class FluidezTipoControl(val nombre: String, val horneaTexto: Boolean, val textoVivo: Boolean) {
    /** Prerender sin rótulos. */
    SIN_TEXTO("control-sin-texto", horneaTexto = false, textoVivo = false),

    /** Prerender con los rótulos ya dibujados en el archivo. */
    TEXTO_HORNEADO("control-con-texto-horneado", horneaTexto = true, textoVivo = false),

    /** Prerender sin rótulos y los rótulos del escenario dibujados en vivo sobre el clip: aísla el costo del texto. */
    TEXTO_VIVO("control-texto-vivo", horneaTexto = false, textoVivo = true),
}

internal class FluidezControlArchivo(
    val clave: String,
    val archivo: File,
    val inspeccion: FluidezInspeccion,
    /** Lo que tardó el export (0 si el archivo vino de la caché). */
    val generacionMs: Long,
    val desdeCache: Boolean,
) {
    val megabytes: Double get() = archivo.length() / 1e6
}

@UnstableApi
internal object FluidezControl {

    /** Archivos ya generados en este proceso: las tres variantes comparten dos prerenders. */
    private val memoria = HashMap<String, FluidezControlArchivo>()

    /**
     * Prerender de [proyecto] (con sus rótulos o sin ellos, según lo que el llamador pasó). [clave]
     * identifica el archivo; con [FluidezConfig.controlCache] se reutiliza el de una corrida anterior.
     */
    fun prerenderizar(contexto: Context, clave: String, proyecto: Project, config: FluidezConfig, fuente: File): FluidezControlArchivo {
        memoria[clave]?.takeIf { it.archivo.exists() }?.let { return it }
        val huella = "${fuente.length()}-${fuente.lastModified()}-${config.canvas.width}x${config.canvas.height}@${config.fpsLienzo}-a${config.audio}"
        val archivo = File(contexto.cacheDir, "fluidez/control-$clave-${huella.hashCode().toUInt().toString(16)}.mp4")
        archivo.parentFile?.mkdirs()
        if (config.controlCache && archivo.length() > 0) {
            val inspeccion = runCatching { FluidezGenerador.inspeccionar(archivo) }.getOrNull()
            if (inspeccion != null) return FluidezControlArchivo(clave, archivo, inspeccion, 0, true).also { memoria[clave] = it }
        }
        archivo.delete()
        val inicio = System.nanoTime()
        runBlocking { Media3ExportEngine(contexto).export(proyecto, archivo, ExportSettings()) }
        val generacionMs = (System.nanoTime() - inicio) / 1_000_000
        return FluidezControlArchivo(clave, archivo, FluidezGenerador.inspeccionar(archivo), generacionMs, false).also { memoria[clave] = it }
    }

    /** Proyecto de preview del control: un solo clip del archivo, y los rótulos del escenario si [rotulosVivos]. */
    fun proyecto(plan: FluidezPlan, control: FluidezControlArchivo, rotulosVivos: Boolean, id: String): Project {
        val inspeccion = control.inspeccion
        val cuadroUs = Math.round(1_000_000.0 / plan.config.fpsLienzo)
        val medio = MediaRef(
            id = MEDIO_ID,
            uri = Uri.fromFile(control.archivo).toString(),
            kind = MediaKind.VIDEO,
            durationUs = inspeccion.duracionUs + cuadroUs,
            width = inspeccion.anchoVisible,
            height = inspeccion.altoVisible,
            hasAudio = plan.config.audio && inspeccion.tieneAudio,
            frameRateNum = plan.config.fpsLienzo,
            frameRateDen = 1,
        )
        val duracionUs = minOf(plan.duracionProyectoUs, medio.durationUs)
        val clip = Clip(id = "control", mediaId = MEDIO_ID, timelineStartUs = 0, sourceStartUs = 0, sourceDurationUs = duracionUs)
        return plan.proyectoCon(medio, listOf(clip), conTexto = rotulosVivos, id = id)
    }

    private const val MEDIO_ID = "medio-control"
}
