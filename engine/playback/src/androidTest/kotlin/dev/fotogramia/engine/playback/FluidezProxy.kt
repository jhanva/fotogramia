package dev.fotogramia.engine.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/*
 * Prototipo de la versión ligera (proxies solo por rangos), para medir en la misma prueba qué gana el
 * preview. Es código de prueba: la solución de producción se decide tras la medición centralizada.
 * Reglas del diseño que se ejercitan aquí:
 *  - solo se crean proxies de los rangos de la fuente que usa algún clip, ampliados a cuadros clave
 *    (margen de GOP) para que el recodificado empiece sin precarga a medias y una pequeña
 *    corrección del recorte no obligue a regenerar;
 *  - los rangos que se tocan o están a menos de [FluidezConfig.proxyUnirMs] se unen en un solo archivo;
 *  - el tiempo del proxy es el del original menos el inicio del rango, y el contenido de cada cuadro
 *    (código de cuadro) tiene que coincidir con el original;
 *  - la calidad sale del tamaño real del visor ([FluidezCalidad]) y el archivo se guarda en una caché
 *    con clave por origen, rango y perfil;
 *  - el export no pasa por aquí: siempre compila el proyecto con el medio original.
 */

/** Rango del medio original, en microsegundos de su propio tiempo. */
internal data class FluidezRango(val inicioUs: Long, val finUs: Long) {
    val duracionUs: Long get() = finUs - inicioUs

    operator fun contains(otro: FluidezRango): Boolean = otro.inicioUs >= inicioUs && otro.finUs <= finUs
}

internal data class FluidezPerfilProxy(val altoPx: Int, val bitrate: Int, val gopSegundos: Float) {
    val id: String get() = "h264-${altoPx}p-${bitrate / 1000}k-gop$gopSegundos"
}

internal data class FluidezProxyArchivo(
    val rango: FluidezRango,
    val archivo: File,
    val ancho: Int,
    val alto: Int,
    val duracionUs: Long,
    val generacionMs: Long,
    val desdeCache: Boolean,
)

internal object FluidezProxyPlan {

    /** Rangos de [mediaId] que usan los clips del proyecto, tal como se ven (sin margen). */
    fun rangosUsados(proyecto: Project, mediaId: String): List<FluidezRango> =
        proyecto.tracks.flatMap { it.clips }.filter { it.mediaId == mediaId }
            .map { FluidezRango(it.sourceStartUs, it.sourceEndUs) }

    /**
     * Rangos de proxy: cada rango usado se amplía hacia atrás hasta el cuadro clave que lo antecede
     * y hacia delante hasta el primero que queda después de [colaUs] más allá del final, y los que
     * quedan a [unirSiHuecoMenorUs] o menos entre sí se funden.
     */
    fun planificar(usados: List<FluidezRango>, clavesUs: LongArray, duracionMedioUs: Long, colaUs: Long, unirSiHuecoMenorUs: Long): List<FluidezRango> {
        val ampliados = usados.sortedBy { it.inicioUs }.map { r ->
            val inicio = clavesUs.lastOrNull { it <= r.inicioUs } ?: 0L
            val fin = clavesUs.firstOrNull { it >= r.finUs + colaUs } ?: duracionMedioUs
            FluidezRango(inicio, minOf(fin, duracionMedioUs))
        }
        val unidos = ArrayList<FluidezRango>()
        for (r in ampliados) {
            val ultimo = unidos.lastOrNull()
            if (ultimo != null && r.inicioUs - ultimo.finUs <= unirSiHuecoMenorUs) {
                unidos[unidos.lastIndex] = FluidezRango(ultimo.inicioUs, maxOf(ultimo.finUs, r.finUs))
            } else {
                unidos += r
            }
        }
        return unidos
    }

    /** Proyecto para el preview: cada clip del medio original lee su proxy, con el inicio desplazado. */
    fun conProxies(proyecto: Project, mediaId: String, proxies: List<FluidezProxyArchivo>): Project {
        // El proxy conserva el audio y la frecuencia del original (solo cambia el tamaño): lo que el motor ve de él es lo mismo.
        val original = proyecto.mediaById(mediaId)
        val referencias = proxies.mapIndexed { i, p ->
            MediaRef(
                "proxy-$i", Uri.fromFile(p.archivo).toString(), MediaKind.VIDEO, p.duracionUs, p.ancho, p.alto,
                hasAudio = original?.hasAudio ?: false, frameRateNum = original?.frameRateNum ?: 0, frameRateDen = original?.frameRateDen ?: 1,
            )
        }
        fun destino(inicioUs: Long, finUs: Long): Int {
            val rango = FluidezRango(inicioUs, finUs)
            val i = proxies.indexOfFirst { rango in it.rango }
            check(i >= 0) { "Ningún proxy cubre $rango" }
            return i
        }
        return proyecto.copy(
            media = proyecto.media.filter { it.id != mediaId } + referencias,
            tracks = proyecto.tracks.map { pista ->
                pista.copy(
                    clips = pista.clips.map { clip ->
                        if (clip.mediaId != mediaId) {
                            clip
                        } else {
                            val i = destino(clip.sourceStartUs, clip.sourceEndUs)
                            clip.copy(mediaId = "proxy-$i", sourceStartUs = clip.sourceStartUs - proxies[i].rango.inicioUs)
                        }
                    },
                )
            },
        )
    }
}

/** Caché de proxies: un archivo por origen, rango y perfil. */
internal class FluidezProxyCache(private val carpeta: File) {

    fun archivo(origen: File, rango: FluidezRango, perfil: FluidezPerfilProxy): File {
        val bruto = "$VERSION|${origen.absolutePath}|${origen.length()}|${origen.lastModified()}|$rango|${perfil.id}"
        val resumen = MessageDigest.getInstance("SHA-1").digest(bruto.toByteArray())
        return File(carpeta, "proxy-" + resumen.take(8).joinToString("") { "%02x".format(it) } + ".mp4")
    }

    /** Borra los archivos menos recientes hasta que la carpeta ocupe [maximoBytes] o menos. */
    fun podar(maximoBytes: Long) {
        val archivos = carpeta.listFiles { f -> f.name.startsWith("proxy-") }?.sortedBy { it.lastModified() } ?: return
        var total = archivos.sumOf { it.length() }
        for (f in archivos) {
            if (total <= maximoBytes) break
            total -= f.length()
            f.delete()
        }
    }

    private companion object {
        const val VERSION = 1
    }
}

@UnstableApi
internal class FluidezProxyBuilder(private val context: Context, private val cache: FluidezProxyCache) {

    /** El proxy de [rango] de [origen]: de la caché si existe y es legible, y si no lo genera. */
    fun obtener(origen: File, rango: FluidezRango, perfil: FluidezPerfilProxy): FluidezProxyArchivo {
        val archivo = cache.archivo(origen, rango, perfil)
        val inicio = System.nanoTime()
        var desdeCache = false
        if (archivo.length() > 0) {
            desdeCache = runCatching { FluidezGenerador.inspeccionar(archivo) }.isSuccess
        }
        if (!desdeCache) {
            archivo.delete()
            transcodificar(origen, rango, perfil, archivo)
        }
        val inspeccion = FluidezGenerador.inspeccionar(archivo)
        archivo.setLastModified(System.currentTimeMillis())
        return FluidezProxyArchivo(
            rango = rango,
            archivo = archivo,
            ancho = inspeccion.ancho,
            alto = inspeccion.alto,
            // La última muestra empieza un cuadro antes del final: se suma uno para la duración del medio.
            duracionUs = inspeccion.duracionUs + FRAME_US,
            generacionMs = (System.nanoTime() - inicio) / 1_000_000,
            desdeCache = desdeCache,
        )
    }

    private fun transcodificar(origen: File, rango: FluidezRango, perfil: FluidezPerfilProxy, salida: File) {
        salida.parentFile?.mkdirs()
        val parcial = File(salida.parentFile, salida.name + ".parcial")
        parcial.delete()
        val fin = CountDownLatch(1)
        var falla: Throwable? = null
        // Transformer exige un hilo con Looper; la prueba espera en su propio hilo.
        Handler(Looper.getMainLooper()).post {
            try {
                val recorte = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(rango.inicioUs)
                    .setEndPositionUs(rango.finUs)
                    .build()
                val item = MediaItem.Builder().setUri(Uri.fromFile(origen)).setClippingConfiguration(recorte).build()
                val editado = EditedMediaItem.Builder(item)
                    .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(perfil.altoPx))))
                    .build()
                val codificadores = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setBitrate(perfil.bitrate).setiFrameIntervalSeconds(perfil.gopSegundos).build(),
                    )
                    .build()
                Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(codificadores)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) = fin.countDown()

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            falla = exportException
                            fin.countDown()
                        }
                    })
                    .build()
                    .start(editado, parcial.absolutePath)
            } catch (t: Throwable) {
                falla = t
                fin.countDown()
            }
        }
        check(fin.await(TIEMPO_MAXIMO_MIN, TimeUnit.MINUTES)) { "El proxy de $rango no terminó a tiempo" }
        falla?.let { throw IllegalStateException("No se pudo generar el proxy de $rango", it) }
        check(parcial.renameTo(salida)) { "No se pudo guardar el proxy" }
    }

    private companion object {
        const val FRAME_US = 16_667L
        const val TIEMPO_MAXIMO_MIN = 15L
    }
}
