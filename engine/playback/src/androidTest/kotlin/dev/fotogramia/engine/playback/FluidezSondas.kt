package dev.fotogramia.engine.playback

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import java.util.TreeSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Sondas de la prueba de fluidez. Ninguna usa la UI de Compose ni el reloj del motor como medida:
 *
 * S1 (principal): instantes en que SurfaceFlinger presentó cada cuadro de la capa del SurfaceView
 *     (`dumpsys SurfaceFlinger --latency`, columna "actual present time"). Es la cadencia real que
 *     llega a la pantalla, separada de lo que dibuje el resto de la actividad, y no altera la
 *     reproducción más que una consulta de ~20 ms cada segundo.
 * S2 (contenido): PixelCopy del borde superior del visor y lectura del código de cuadro. Dice qué
 *     cuadro de la fuente se ve y cuándo cambia de corte; tiene el costo de la copia, por eso se
 *     compara con una corrida solo con S1 (efecto del observador).
 */

internal object FluidezShell {
    fun ejecutar(instrumentation: Instrumentation, comando: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(comando)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }
}

/** Presentaciones de la capa del visor según SurfaceFlinger (S1). */
internal class FluidezSondaPresentacion(private val instrumentation: Instrumentation) {

    @Volatile
    var capa: String? = null
        private set

    @Volatile
    var periodoRefrescoNs: Long = 0
        private set

    /** Por qué no hay señal, o cómo se consultó; va al informe. */
    @Volatile
    var diagnostico: String = "sin iniciar"
        private set

    private val tiempos = TreeSet<Long>()

    /** Última respuesta cruda de `--latency` por forma de consulta, para explicar una señal vacía. */
    private val crudo = arrayOfNulls<String>(2)

    @Volatile
    private var activo = false
    private var hilo: Thread? = null
    private var formaQueFunciona = -1

    fun iniciar(intervaloMs: Long = 700) {
        val nombre = resolverCapa()
        if (nombre == null) {
            diagnostico = "no se encontró la capa SurfaceView[...PreviewHostActivity] en `dumpsys SurfaceFlinger --list`"
            return
        }
        capa = nombre
        // Descarta el historial de la capa para que solo cuenten los cuadros posteriores.
        runCatching { FluidezShell.ejecutar(instrumentation, "dumpsys SurfaceFlinger --latency-clear $nombre") }.onFailure { diagnostico = "no se pudo limpiar la capa: ${it.message}" }
        diagnostico = "capa $nombre"
        activo = true
        hilo = Thread {
            while (activo) {
                consultar()
                SystemClock.sleep(intervaloMs)
            }
        }.apply { name = "fluidez-sf"; isDaemon = true; start() }
    }

    /** Detiene la consulta, hace una última y devuelve los instantes de presentación en orden. */
    fun detener(): LongArray {
        activo = false
        hilo?.join(5_000)
        if (capa != null) consultar()
        if (capa != null && synchronized(tiempos) { tiempos.isEmpty() }) {
            diagnostico += "; la capa no devolvió ningún cuadro presentado (¿`--latency` no disponible en este Android?); " +
                "respuesta cruda sin comillas=${resumirCrudo(crudo[0])} con comillas=${resumirCrudo(crudo[1])}"
        }
        return synchronized(tiempos) { tiempos.toLongArray() }
    }

    private fun resolverCapa(): String? {
        val listado = FluidezShell.ejecutar(instrumentation, "dumpsys SurfaceFlinger --list")
        val candidatas = listado.lines().map { nombreDeCapa(it.trim()) }
            .filter { "SurfaceView[" in it && "PreviewHostActivity" in it && !it.startsWith("Background for") }
        // La capa con cuadros es la del búfer (BLAST); la otra es el padre sin contenido.
        return (candidatas.filter { "(BLAST)" in it }.ifEmpty { candidatas }).lastOrNull()
    }

    private fun resumirCrudo(texto: String?): String =
        texto?.lines()?.filter { it.isNotBlank() }?.let { "${it.size} líneas, primeras=${it.take(3)}" } ?: "sin respuesta"

    /**
     * Nombre de la capa tal como lo espera `--latency`. Android 17 lista cada capa como
     * `RequestedLayerState{nombre#id parentId=... z=...}`: el nombre es lo que hay entre las llaves,
     * sin los atributos finales, y con el `#id`. Los formatos anteriores listan el nombre solo.
     */
    private fun nombreDeCapa(linea: String): String {
        if (!linea.startsWith("RequestedLayerState{")) return linea
        return linea.removePrefix("RequestedLayerState{").removeSuffix("}").substringBefore(" parentId=").trim()
    }

    private fun consultar() {
        val nombre = capa ?: return
        // Sin shell el nombre va tal cual; con shell, los paréntesis de "(BLAST)" necesitan comillas.
        val formas = listOf("dumpsys SurfaceFlinger --latency $nombre", "dumpsys SurfaceFlinger --latency '$nombre'")
        val orden = if (formaQueFunciona >= 0) listOf(formaQueFunciona) else formas.indices.toList()
        for (i in orden) {
            val texto = runCatching { FluidezShell.ejecutar(instrumentation, formas[i]) }.getOrNull() ?: continue
            crudo[i] = texto
            val analisis = FluidezAnalisis.parsearLatencia(texto) ?: continue
            if (analisis.second.isNotEmpty()) formaQueFunciona = i
            periodoRefrescoNs = analisis.first
            synchronized(tiempos) { tiempos.addAll(analisis.second) }
            if (analisis.second.isNotEmpty()) return
        }
    }
}

/** Lectura del código de cuadro en el borde superior del visor con PixelCopy (S2). */
internal class FluidezSondaContenido(
    private val vista: SurfaceView,
    private val region: Rect,
    private val destAncho: Int,
    private val destAlto: Int,
    private val posicionMotorUs: () -> Long,
    private val periodoMs: Long,
) : Thread("fluidez-contenido") {

    val muestras = ArrayList<MuestraContenido>()

    @Volatile
    var intentos = 0
        private set
    var fallosCopia = 0
        private set
    var fallosLectura = 0
        private set

    @Volatile
    private var activo = true
    private val receptor = HandlerThread("fluidez-pixelcopy").apply { start() }
    private val manejador = Handler(receptor.looper)
    private val bitmap = Bitmap.createBitmap(destAncho, destAlto, Bitmap.Config.ARGB_8888)
    private val pixeles = IntArray(destAncho * destAlto)
    private val fila = IntArray(destAncho)

    /** Filas del centro hacia fuera: la banda ocupa la parte central de la región copiada. */
    private val ordenFilas: List<Int> = (0 until destAlto).sortedBy { abs(it - destAlto / 2) }

    override fun run() {
        while (activo) {
            val t0 = System.nanoTime()
            intentos++
            val resultado = copiar()
            val tFin = System.nanoTime()
            if (resultado == PixelCopy.SUCCESS) {
                val cuadro = leerCodigo()
                if (cuadro != null) muestras += MuestraContenido(tFin, cuadro, posicionMotorUs()) else fallosLectura++
            } else {
                fallosCopia++
            }
            val restanteMs = periodoMs - (System.nanoTime() - t0) / 1_000_000
            if (restanteMs > 0) sleep(restanteMs)
        }
    }

    fun detener() {
        activo = false
        join(5_000)
        receptor.quitSafely()
    }

    private fun copiar(): Int {
        val fin = CountDownLatch(1)
        var resultado = PixelCopy.ERROR_UNKNOWN
        try {
            PixelCopy.request(vista, region, bitmap, { codigo -> resultado = codigo; fin.countDown() }, manejador)
        } catch (e: IllegalArgumentException) {
            return PixelCopy.ERROR_SOURCE_INVALID
        }
        return if (fin.await(2, TimeUnit.SECONDS)) resultado else PixelCopy.ERROR_TIMEOUT
    }

    private fun leerCodigo(): Int? {
        bitmap.getPixels(pixeles, 0, destAncho, 0, 0, destAncho, destAlto)
        for (y in ordenFilas) {
            System.arraycopy(pixeles, y * destAncho, fila, 0, destAncho)
            FluidezCodigo.decodificarFila(fila)?.let { return it }
        }
        return null
    }
}

/** Colocación del visor y de la banda del código dentro de él. */
internal object FluidezVisor {

    /**
     * Ajusta el SurfaceView a la proporción del lienzo, con el ancho de la pantalla, y mantiene la
     * pantalla encendida. Devuelve el tamaño final en píxeles.
     */
    fun preparar(instrumentation: Instrumentation, actividad: PreviewHostActivity, lienzoAncho: Int, lienzoAlto: Int): Pair<Int, Int> {
        val ancho = actividad.resources.displayMetrics.widthPixels
        val alto = (ancho.toLong() * lienzoAlto / lienzoAncho).toInt()
        instrumentation.runOnMainSync {
            actividad.setShowWhenLocked(true)
            actividad.setTurnScreenOn(true)
            actividad.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            actividad.surfaceView.layoutParams = FrameLayout.LayoutParams(ancho, alto)
        }
        val limite = SystemClock.elapsedRealtime() + 5_000
        while (SystemClock.elapsedRealtime() < limite) {
            val v = actividad.surfaceView
            if (v.width == ancho && v.height == alto && v.holder.surface.isValid) return ancho to alto
            SystemClock.sleep(20)
        }
        error("El visor no alcanzó $ancho x $alto")
    }

    /**
     * Región del visor que cubre la banda del código y tamaño de la copia reducida. El contenido
     * se ajusta al lienzo por completo (como `LAYOUT_SCALE_TO_FIT`) y el visor tiene la proporción
     * del lienzo, así que la banda queda arriba del cuadro de la fuente, centrado en el visor.
     */
    fun regionBanda(anchoVista: Int, altoVista: Int, fuenteAncho: Int, fuenteAlto: Int): Triple<Rect, Int, Int> {
        val escala = min(anchoVista / fuenteAncho.toFloat(), altoVista / fuenteAlto.toFloat())
        val ancho = fuenteAncho * escala
        val alto = fuenteAlto * escala
        val x0 = (anchoVista - ancho) / 2f
        val y0 = (altoVista - alto) / 2f
        val region = Rect(
            x0.roundToInt().coerceAtLeast(0),
            y0.roundToInt().coerceAtLeast(0),
            (x0 + ancho).roundToInt().coerceAtMost(anchoVista),
            (y0 + alto * (FluidezEscena.ALTO_BANDA + 0.04f)).roundToInt().coerceAtMost(altoVista),
        )
        val destAncho = FluidezCodigo.CELDAS * PIXELES_POR_CELDA
        val destAlto = (destAncho.toFloat() * region.height() / region.width()).roundToInt().coerceAtLeast(MIN_ALTO_COPIA)
        return Triple(region, destAncho, destAlto)
    }

    /**
     * Rectángulo del visor que ocupa el video entero (la fuente ajustada al lienzo, centrada) y tamaño
     * de la copia reducida que se compara con la escena de referencia ([FluidezSondaFidelidad]).
     */
    fun regionVideo(anchoVista: Int, altoVista: Int, fuenteAncho: Int, fuenteAlto: Int): Triple<Rect, Int, Int> {
        val escala = min(anchoVista / fuenteAncho.toFloat(), altoVista / fuenteAlto.toFloat())
        val ancho = fuenteAncho * escala
        val alto = fuenteAlto * escala
        val x0 = (anchoVista - ancho) / 2f
        val y0 = (altoVista - alto) / 2f
        val region = Rect(
            x0.roundToInt().coerceAtLeast(0),
            y0.roundToInt().coerceAtLeast(0),
            (x0 + ancho).roundToInt().coerceAtMost(anchoVista),
            (y0 + alto).roundToInt().coerceAtMost(altoVista),
        )
        val destAncho = FluidezCodigo.CELDAS * PIXELES_POR_CELDA_FIDELIDAD
        val destAlto = (destAncho.toFloat() * region.height() / region.width()).roundToInt().coerceAtLeast(FluidezPixeles.BLOQUE * 2)
        return Triple(region, destAncho, destAlto)
    }

    private const val PIXELES_POR_CELDA = 8
    private const val PIXELES_POR_CELDA_FIDELIDAD = 16
    private const val MIN_ALTO_COPIA = 6
}

/**
 * Copias reducidas del video entero en el visor (PixelCopy), con el instante de cada una, para medir la
 * fidelidad de píxeles después de reproducir: cada copia lleva en su banda superior el código del
 * cuadro que muestra, y con él se dibuja la escena que debía verse y se compara ([FluidezPixeles]).
 * Corre en una pasada propia, sin la sonda de contenido, para no sumar dos copias a la cadencia medida.
 */
internal class FluidezSondaFidelidad(
    private val vista: SurfaceView,
    private val region: Rect,
    private val ancho: Int,
    private val alto: Int,
    private val periodoMs: Long,
    private val maximo: Int,
) : Thread("fluidez-fidelidad") {

    class Copia(val tNs: Long, val pixeles: IntArray)

    val copias = ArrayList<Copia>()

    @Volatile
    var intentos = 0
        private set
    var fallos = 0
        private set

    @Volatile
    private var activo = true
    private val receptor = HandlerThread("fluidez-pixelcopy-fidelidad").apply { start() }
    private val manejador = Handler(receptor.looper)
    private val bitmap = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888)

    override fun run() {
        while (activo && copias.size < maximo) {
            val t0 = System.nanoTime()
            intentos++
            val fin = CountDownLatch(1)
            var resultado = PixelCopy.ERROR_UNKNOWN
            try {
                PixelCopy.request(vista, region, bitmap, { codigo -> resultado = codigo; fin.countDown() }, manejador)
                if (!fin.await(2, TimeUnit.SECONDS)) resultado = PixelCopy.ERROR_TIMEOUT
            } catch (e: IllegalArgumentException) {
                resultado = PixelCopy.ERROR_SOURCE_INVALID
            }
            if (resultado == PixelCopy.SUCCESS) {
                val pixeles = IntArray(ancho * alto)
                bitmap.getPixels(pixeles, 0, ancho, 0, 0, ancho, alto)
                copias += Copia(System.nanoTime(), pixeles)
            } else {
                fallos++
            }
            val restanteMs = periodoMs - (System.nanoTime() - t0) / 1_000_000
            if (restanteMs > 0) sleep(restanteMs)
        }
    }

    fun detener() {
        activo = false
        join(5_000)
        receptor.quitSafely()
    }

    /**
     * Compara cada copia con la escena de su cuadro. Las copias sin código legible, o con un cuadro que
     * no es de ningún corte, se descartan y se cuentan. Con [excluirTexto] no cuenta la franja de rótulos.
     */
    fun evaluar(tPlayNs: Long, cortes: List<FluidezCorte>, excluirTexto: Boolean): FluidezFidelidadPixeles {
        val errores = ArrayList<Double>()
        var descartadas = fallos
        val filaBanda = (alto * FluidezEscena.ALTO_BANDA / 2).toInt().coerceIn(0, alto - 1)
        for (copia in copias) {
            if (copia.tNs < tPlayNs) continue
            val codigo = (listOf(filaBanda, filaBanda / 2, filaBanda + filaBanda / 2)).firstNotNullOfOrNull { y ->
                FluidezCodigo.decodificarFila(copia.pixeles.copyOfRange(y.coerceIn(0, alto - 1) * ancho, (y.coerceIn(0, alto - 1) + 1) * ancho))
            }
            if (codigo == null || cortes.none { codigo in it }) {
                descartadas++
                continue
            }
            errores += FluidezPixeles.errorPorBloques(copia.pixeles, FluidezPixeles.referencia(codigo, ancho, alto), ancho, alto, excluirTexto)
        }
        return FluidezPixeles.resumir(errores, descartadas)
    }
}

/** Estado del dispositivo que explica diferencias entre mediciones (se registra con cada corrida). */
internal object FluidezEntorno {

    fun describir(contexto: Context, actividad: PreviewHostActivity?): String {
        val energia = contexto.getSystemService(PowerManager::class.java)
        val bateria: Intent? = contexto.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temperatura = (bateria?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val nivel = bateria?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val pantalla = contexto.getSystemService(DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val modos = pantalla.supportedModes.map { it.refreshRate.roundToInt() }.distinct().sorted()
        return "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) " +
            "pantalla=${"%.0f".format(pantalla.refreshRate)}Hz modos=$modos " +
            "bateria=$nivel% ${"%.1f".format(temperatura)}C termico=${energia.currentThermalStatus} ahorro=${energia.isPowerSaveMode}" +
            (actividad?.let { " visor=${it.surfaceView.width}x${it.surfaceView.height}" } ?: "")
    }
}
