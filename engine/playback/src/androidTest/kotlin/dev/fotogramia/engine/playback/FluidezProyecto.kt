package dev.fotogramia.engine.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextAnimation
import dev.fotogramia.engine.model.TextAnimationType
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import java.io.File

/**
 * Parámetros de la prueba de fluidez. Se leen de los argumentos de la instrumentación
 * (`-e fluidez.<nombre> <valor>`, o `-Pandroid.testInstrumentationRunnerArguments.fluidez.<nombre>=<valor>`
 * con Gradle); sin argumentos corre el escenario de la fase 3: 7 cortes separados a 2,5x, 30 fps, 15 s,
 * con audio, lienzo horizontal y fuente sin giro.
 */
internal data class FluidezConfig(
    /** `hevc4k60` (por defecto), `avc4k60`, `hevc4k30` o `hevc1080p60`. */
    val fuente: String?,
    /** Con `true` no se usan alternativas: si el formato pedido no existe, la prueba se omite. */
    val estricto: Boolean,
    val cortes: Int,
    val velocidad: Double,
    val segundos: Int,
    val fpsLienzo: Int,
    /** Separación, en la fuente, entre el final de un corte y el inicio del siguiente. */
    val separacionS: Double,
    /** Segundo de la fuente donde empieza el primer corte (a mitad de un GOP a propósito). */
    val inicioS: Double,
    val fuenteMbps: Int,
    val gopS: Int,
    /** `16x9` (1920x1080) o `9x16` (1080x1920, con la fuente horizontal ajustada al lienzo). */
    val lienzo: String,
    /** Cada ciclo abre el proyecto desde cero (arranque en frío) y lo reproduce otra vez en caliente. */
    val ciclos: Int,
    val umbralPausaMs: Long,
    /** Intervalo entre lecturas de PixelCopy; 0 lee sin pausa. */
    val muestreoMs: Long,
    val ligera: Boolean,
    /** Alto del proxy; 0 lo elige [FluidezCalidad] según el visor. */
    val proxyAlto: Int,
    val proxyGopS: Float,
    val proxyUnirMs: Long,
    val proxyColaCuadros: Int,
    /** La fuente lleva audio (marca cada medio segundo) y el proyecto lo reproduce. `false` reproduce la medición anterior. */
    val audio: Boolean = true,
    /** Giro que declara el contenedor de la fuente: 0, o 90 para una toma vertical (con `lienzo=9x16`). */
    val rotacion: Int = 0,
    /** Mitad de la ventana alrededor de cada corte que separa "cortes" del "resto" en la medición. */
    val ventanaCorteMs: Long = 250,
    /** Variantes con control continuo prerenderizado (ver [FluidezControl]). */
    val control: Boolean = true,
    /** Reutiliza de `cacheDir` el prerender de una corrida anterior; por omisión se regenera, para medir el export actual. */
    val controlCache: Boolean = false,
    /** Marcas de audio que se comparan con su cuadro de video en la sincronía sobre archivo. */
    val marcasSincronia: Int = 20,
    /** Intervalo entre copias de la fidelidad de píxeles, y tope de copias por reproducción. */
    val fidelidadMs: Long = 100,
    val fidelidadMuestras: Int = 150,
) {
    val canvas: Canvas
        get() = if (lienzo == "9x16") Canvas(1080, 1920, fpsLienzo, 1) else Canvas(1920, 1080, fpsLienzo, 1)

    /** Todos los parámetros en una línea: va al registro y al informe para que una corrida se pueda repetir. */
    fun descripcion(): String =
        "fuente=${fuente ?: "hevc4k60"} estricto=$estricto cortes=$cortes velocidad=$velocidad segundos=$segundos fps=$fpsLienzo " +
            "separacionS=$separacionS inicioS=$inicioS fuenteMbps=$fuenteMbps gopS=$gopS lienzo=$lienzo ciclos=$ciclos " +
            "umbralPausaMs=$umbralPausaMs muestreoMs=$muestreoMs ligera=$ligera proxyAlto=$proxyAlto proxyGopS=$proxyGopS " +
            "proxyUnirMs=$proxyUnirMs proxyColaCuadros=$proxyColaCuadros audio=$audio rotacion=$rotacion ventanaCorteMs=$ventanaCorteMs " +
            "control=$control controlCache=$controlCache marcasSincronia=$marcasSincronia fidelidadMs=$fidelidadMs fidelidadMuestras=$fidelidadMuestras"

    companion object {
        fun leer(args: Bundle): FluidezConfig {
            fun texto(nombre: String): String? = args.getString("fluidez.$nombre")?.takeIf { it.isNotBlank() }
            fun entero(nombre: String, defecto: Int) = texto(nombre)?.toIntOrNull() ?: defecto
            fun decimal(nombre: String, defecto: Double) = texto(nombre)?.toDoubleOrNull() ?: defecto
            fun logico(nombre: String, defecto: Boolean) = texto(nombre)?.toBooleanStrictOrNull() ?: defecto
            return FluidezConfig(
                fuente = texto("fuente"),
                estricto = logico("estricto", false),
                cortes = entero("cortes", 7).coerceAtLeast(1),
                velocidad = decimal("velocidad", 2.5),
                segundos = entero("segundos", 15).coerceAtLeast(1),
                fpsLienzo = entero("fps", 30),
                separacionS = decimal("separacionS", 4.0),
                inicioS = decimal("inicioS", 1.5),
                fuenteMbps = entero("fuenteMbps", 24),
                gopS = entero("gopS", 1),
                lienzo = texto("lienzo") ?: "16x9",
                ciclos = entero("ciclos", 2).coerceAtLeast(1),
                umbralPausaMs = entero("umbralPausaMs", 100).toLong(),
                muestreoMs = entero("muestreoMs", 8).toLong(),
                ligera = logico("ligera", true),
                proxyAlto = entero("proxyAlto", 0),
                proxyGopS = decimal("proxyGopS", 0.5).toFloat(),
                proxyUnirMs = entero("proxyUnirMs", 0).toLong(),
                proxyColaCuadros = entero("proxyColaCuadros", 2),
                audio = logico("audio", true),
                rotacion = entero("rotacion", 0).let { if (it == 90) 90 else 0 },
                ventanaCorteMs = entero("ventanaCorteMs", 250).toLong().coerceAtLeast(1),
                control = logico("control", true),
                controlCache = logico("controlCache", false),
                marcasSincronia = entero("marcasSincronia", 20).coerceAtLeast(1),
                fidelidadMs = entero("fidelidadMs", 100).toLong().coerceAtLeast(20),
                fidelidadMuestras = entero("fidelidadMuestras", 150).coerceAtLeast(1),
            )
        }
    }
}

/**
 * Los cortes del escenario y el proyecto que los usa (la geometría es [FluidezGeometria], que se
 * verifica en JVM). Con la fuente a 60 cuadros y velocidad 2,5 en un lienzo de 30 fps, cada cuadro de
 * salida avanza exactamente cinco cuadros de la fuente, y eso es lo que el código de cuadro permite
 * comprobar.
 */
@UnstableApi
internal class FluidezPlan(val perfil: FluidezPerfil, val config: FluidezConfig) {

    private val geometria = FluidezGeometria(
        perfil.fps, config.cortes, config.velocidad, config.segundos, config.fpsLienzo, config.separacionS, config.inicioS, MEDIO_ID,
    )

    val pasoCuadros: Double get() = geometria.pasoCuadros

    /** Clips de la pista principal, con el medio y los tiempos de la fuente original. */
    val clips: List<Clip> get() = geometria.clips
    val cortes: List<FluidezCorte> get() = geometria.cortes

    /** Segundos que debe durar la fuente para contener todos los cortes y un margen final. */
    val segundosFuente: Int get() = geometria.segundosFuente

    val duracionProyectoUs: Long get() = geometria.duracionProyectoUs

    /** Cuadros de salida del escenario (el objetivo) y cuadros de la fuente que la cadencia descarta a propósito. */
    val salidasTotales: Int get() = geometria.salidasTotales
    val descartesIntencionales: Int get() = geometria.descartesIntencionales

    /** Proyecto de preview con la fuente original; [conTexto] añade un rótulo animado por corte. */
    fun proyecto(fuente: File, inspeccion: FluidezInspeccion, conTexto: Boolean): Project {
        // Lo que el importador de la app guarda de un video: tamaño en pantalla (tras el giro), audio y frecuencia medida.
        val medio = MediaRef(
            id = MEDIO_ID,
            uri = Uri.fromFile(fuente).toString(),
            kind = MediaKind.VIDEO,
            durationUs = inspeccion.duracionUs + Math.round(perfil.usPorCuadro),
            width = inspeccion.anchoVisible,
            height = inspeccion.altoVisible,
            hasAudio = config.audio && inspeccion.tieneAudio,
            frameRateNum = perfil.fps,
            frameRateDen = 1,
        )
        return proyectoCon(medio, clips, conTexto, if (conTexto) "fluidez-texto" else "fluidez")
    }

    /** Pistas de video (los [clipsVideo] dados) y, con [conTexto], la de rótulos del escenario. */
    fun proyectoCon(medio: MediaRef, clipsVideo: List<Clip>, conTexto: Boolean, id: String): Project {
        val pistas = ArrayList<Track>()
        pistas += Track("principal", TrackKind.VIDEO, clipsVideo)
        if (conTexto) pistas += rotulos()
        return Project(id = id, name = "fluidez", canvas = config.canvas, media = listOf(medio), tracks = pistas)
    }

    /** La pista de rótulos: uno por corte, en la misma línea de tiempo en cualquier variante. */
    fun rotulos(): Track = Track("rotulos", TrackKind.TEXT, clips.mapIndexed { i, clip -> rotulo(i, clip) })

    private fun rotulo(indice: Int, corte: Clip): Clip = Clip(
        id = "t$indice",
        mediaId = "",
        timelineStartUs = corte.timelineStartUs,
        sourceStartUs = 0,
        sourceDurationUs = corte.timelineDurationUs,
        transform = ClipTransform(offsetY = AnimatedValue.of(-0.3f)),
        text = TextSpec(
            content = "Oferta ${indice + 1}",
            bold = true,
            sizeFraction = 0.09f,
            strokeWidth = 0.08f,
            shadow = true,
            animationIn = TextAnimation(TextAnimationType.RISE, 300_000),
            animationOut = TextAnimation(TextAnimationType.FADE, 200_000),
        ),
    )

    companion object {
        const val MEDIO_ID = "fuente"
    }
}

/**
 * Selección de calidad del proxy: el menor escalón que cubre el alto que el visor muestra de verdad.
 * Un proxy más grande que el visor solo cuesta decodificación; uno menor se vería borroso.
 */
internal object FluidezCalidad {
    val ESCALONES = listOf(480, 720, 1080, 1440)

    /**
     * [altoVisorPx] es el alto en píxeles que ocupa el video en pantalla y [altoFuente] el de la
     * fuente: nunca se pide un proxy más grande que la fuente.
     */
    fun elegirAlto(altoVisorPx: Int, altoFuente: Int): Int =
        ESCALONES.firstOrNull { it >= altoVisorPx }?.coerceAtMost(altoFuente) ?: altoFuente
}
