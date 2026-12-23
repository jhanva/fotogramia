package dev.fotogramia.engine.playback

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.fotogramia.engine.export.prerender.PrerenderPlanner
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.timeline.CompositionCompiler
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Medición de fluidez de la vista previa para el escenario publicitario (fase 3): 7 cortes separados
 * de una misma fuente HEVC 4K60 con movimiento, acelerados 2,5x, en un lienzo de 30 fps y 15 s, con y
 * sin rótulos de texto, con audio y, si se pide, vertical (fuente girada 90 grados en un lienzo 9x16).
 * Se mide el preview en vivo (original y versión ligera, ver [FluidezProxyPlan]) y un control continuo
 * prerenderizado del mismo proyecto (ver [FluidezControl]) para acotar el beneficio de prerenderizar.
 * Solo mide: no cambia el motor y solo falla si la medición no es válida (la señal no llega, un corte
 * nunca se muestra, el proxy no reproduce el mismo contenido o la fuente no lleva lo que se declara).
 *
 * Qué se mide y con qué (ver [FluidezSondaPresentacion], [FluidezSondaContenido], [FluidezAnalisis],
 * [FluidezEvaluacion]):
 *  - Cadencia: instantes de presentación de la capa del SurfaceView según SurfaceFlinger (S1) o, sin esa
 *    señal, el primer instante en que PixelCopy ve cada cuadro (S2, con resolución del muestreo). No es
 *    la UI ni la posición que publica el motor. Con ellos se calculan intervalos con p50, p95, p99 y
 *    máximo, tirones (1,5 a 3 periodos), pausas de al menos 100 ms y fps efectivos, separados en los
 *    intervalos que rodean a un corte (+-250 ms, `fluidez.ventanaCorteMs`) y el resto.
 *  - Pérdida frente al objetivo de 30 cuadros por segundo: cuadros de salida que nunca se mostraron, con
 *    la rejilla de la fuente (5 de 60 por cuadro de salida a 2,5x): el resto de los cuadros de la fuente
 *    los descarta el control de cadencia a propósito y no cuenta. Los tramos en que el muestreador estuvo
 *    ciego se informan aparte, no como pérdida.
 *  - Arranque y progreso: de `play()` al primer cambio de contenido; retraso del contenido respecto al
 *    reloj y lo que añade cada corte; velocidad relativa de la reproducción.
 *  - Sincronía: posición del motor (el reloj del audio cuando hay audio) frente al contenido visible, y
 *    sobre archivo (fuente y control) las marcas de audio frente a su cuadro de video.
 *  - Fidelidad: del código de cuadro (lecturas válidas, cuadros en la rejilla, orden de los cortes) y de
 *    píxeles contra la escena que debía verse ([FluidezPixeles]), en una pasada aparte.
 *  - Efecto del observador: cada ciclo repite la reproducción en caliente solo con S1, sin PixelCopy.
 *    Si S1 no entrega señal en este Android (`--latency` solo devuelve el periodo de refresco en la
 *    capa BLAST de Android 17), esa tercera pasada no puede medir nada: se registra como NO
 *    DISPONIBLE con el motivo, no se reproduce ni se informa como medición, y las dos primeras pasadas
 *    siguen midiendo la cadencia y el contenido con PixelCopy (su cadencia se etiqueta PIXELCOPY).
 *
 * Cómo correrla (el teléfono desbloqueado, pantalla encendida, cargador, volumen bajo y sin otras apps abiertas):
 *
 *   .\gradlew.bat :engine:playback:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=dev.fotogramia.engine.playback.FluidezPlaybackTest"
 *
 * Argumentos opcionales: `-Pandroid.testInstrumentationRunnerArguments.fluidez.<nombre>=<valor>` (ver
 * [FluidezConfig]). Resultados: etiqueta FLUIDEZ en logcat y `files/fluidez/informe.jsonl` en el
 * almacenamiento externo de la app de prueba (`adb pull /sdcard/Android/data/dev.fotogramia.engine.playback.test/files/fluidez`).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FluidezPlaybackTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** La fuente lleva el código de cuadro en cada cuadro, con la cadencia, los cuadros clave, el audio y el giro pedidos. */
    @Test
    fun a1_fuenteSinteticaLlevaElCodigoDeCuadro() {
        val fuente = obtenerFuente()
        val perfil = fuente.plan.perfil
        val inspeccion = fuente.inspeccion
        assertThat(inspeccion.mime).isEqualTo(perfil.mime)
        assertThat(inspeccion.ancho).isEqualTo(perfil.ancho)
        assertThat(inspeccion.alto).isEqualTo(perfil.alto)
        assertThat(inspeccion.muestras).isEqualTo(fuente.plan.segundosFuente * perfil.fps)
        assertWithMessage("giro declarado de la fuente").that(inspeccion.rotacion).isEqualTo(perfil.rotacion)
        assertWithMessage("pista de audio de la fuente").that(inspeccion.tieneAudio).isEqualTo(perfil.audio)
        val huecos = inspeccion.clavesUs.toList().zipWithNext { a, b -> (b - a) / 1000.0 }
        registrar("fuente: ${perfil.etiqueta}; cuadros clave=${inspeccion.clavesUs.size} cada ${"%.0f".format(Locale.ROOT, huecos.average())}ms; ${inspeccion.muestras} muestras")
        val total = inspeccion.muestras
        val indices = listOf(0, perfil.fps - 1, perfil.fps, 1234, fuente.plan.cortes[3].cuadroInicio + 10, total - 2)
        FluidezLectorCodigos(fuente.archivo, inspeccion.anchoVisible, inspeccion.altoVisible).use { lector ->
            for (indice in indices) {
                assertWithMessage("Código del cuadro $indice").that(lector.leer((indice * perfil.usPorCuadro).toLong())).isEqualTo(indice)
            }
        }
    }

    /** La lógica de análisis separa límites de corte, pausas, tirones y arranque con datos simulados. */
    @Test
    fun a2_analizadorDistingueLimitesPausasYArranque() {
        val perfil = FluidezPerfiles.hevc4k60(24_000_000, 1)
        val plan = FluidezPlan(perfil, FluidezConfig.leer(Bundle()))
        val parada1 = 64 * 3
        val parada2 = 64 * 5 + 2 + 20
        val (entrada, primero) = FluidezSimulacion.entrada(
            plan.cortes, 30, 250, listOf(parada1 to 180L, parada2 to 130L, 100 to 35L),
            plan.pasoCuadros, perfil.usPorCuadro, plan.config.velocidad,
        )
        val informe = FluidezAnalisis.analizar(entrada)
        registrar("analizador simulado: ${informe.resumen()}")
        assertThat(informe.arranqueS1Ms).isWithin(1.0).of(250.0)
        assertThat(informe.pausas.map { it.zona }).containsExactly("corte 3", "intra corte 5").inOrder()
        assertThat(informe.tirones).isEqualTo(1)
        assertThat(informe.contenido!!.cortesVistos).isEqualTo(plan.cortes.size)
        assertThat(informe.contenido.saltosAdelante).isEqualTo(0)
        assertThat(primero[1]).isEqualTo(65)
        val medicion = FluidezEvaluacion.evaluar(entrada)
        registrar("evaluación simulada: ${medicion.resumen()}")
        assertThat(medicion.corte.pausas).isEqualTo(1)
        assertThat(medicion.resto.pausas).isEqualTo(1)
        assertThat(medicion.perdida.perdidosConfirmados).isEqualTo(0)
        assertThat(medicion.perdida.esperados).isEqualTo(plan.salidasTotales)
        val sinContenido = FluidezAnalisis.analizar(
            FluidezEntrada(
                entrada.cortes, entrada.tPlayNs, entrada.tFinNs, entrada.presentaciones, emptyList(), 0, entrada.periodoNs,
                entrada.umbralPausaNs, entrada.pasoCuadros, entrada.usPorCuadroFuente, entrada.velocidad,
            ),
        )
        assertThat(sinContenido.pausas).hasSize(2)
        val celdas = FluidezCodigo.celdas(3599)
        assertThat(FluidezCodigo.decodificar(IntArray(FluidezCodigo.CELDAS) { if (celdas[it]) 235 else 16 })).isEqualTo(3599)
        val parseado = FluidezAnalisis.parsearLatencia("16666666\n10 20 15\n30 9223372036854775807 35\n0 0 0\n50 60 55\n")
        assertThat(parseado!!.second).containsExactly(20L, 60L).inOrder()
    }

    /**
     * Sincronía audio/video de la propia fuente: la referencia contra la que se lee la del control. Un
     * desfase constante aquí (cebado del codificador de audio) es de la fuente, no del preview.
     */
    @Test
    fun a3_fuenteSincroniaAudioVideo() {
        val fuente = obtenerFuente()
        assumeTrue("La fuente no lleva audio (fluidez.audio=false)", fuente.inspeccion.tieneAudio)
        val perfil = fuente.plan.perfil
        val marcas = (1 until fuente.inspeccion.duracionUs.div(500_000).toInt() - 2).map { m ->
            FluidezSincronia.MarcaEsperada(m, FluidezAudio.marcaFuenteUs(m), FluidezAudio.cuadroDeMarca(m, perfil.fps))
        }
        val (sincronia, detectadas) = FluidezArchivos.sincronia(
            fuente.archivo, marcas, config.marcasSincronia, fuente.inspeccion.anchoVisible, fuente.inspeccion.altoVisible,
        ) ?: error("La fuente no tiene audio que decodificar")
        registrar("fuente: audio ${detectadas.size} marcas detectadas de ${marcas.size} esperadas; ${sincronia.resumen()}")
        guardarSincronia("fuente", sincronia, detectadas.size, marcas.size)
        assertWithMessage("marcas de audio de la fuente emparejadas con su cuadro (medición válida)")
            .that(sincronia.emparejadas).isAtLeast(sincronia.esperadas * MIN_MARCAS_EMPAREJADAS / 100)
    }

    @Test
    fun b1_originalSinTexto() = medir("original-sin-texto", ligera = false, texto = false)

    @Test
    fun b2_originalConTexto() = medir("original-con-texto", ligera = false, texto = true)

    @Test
    fun c1_ligeraSinTexto() = medir("ligera-sin-texto", ligera = true, texto = false)

    @Test
    fun c2_ligeraConTexto() = medir("ligera-con-texto", ligera = true, texto = true)

    /** Control continuo prerenderizado, sin rótulos. */
    @Test
    fun d1_controlSinTexto() = medir(FluidezTipoControl.SIN_TEXTO.nombre, ligera = false, texto = false, control = FluidezTipoControl.SIN_TEXTO)

    /** Control continuo prerenderizado con los rótulos ya en el archivo. */
    @Test
    fun d2_controlConTextoHorneado() = medir(FluidezTipoControl.TEXTO_HORNEADO.nombre, ligera = false, texto = true, control = FluidezTipoControl.TEXTO_HORNEADO)

    /** Prerender sin rótulos y rótulos en vivo encima: lo que cuesta el texto sobre una base sin cortes. */
    @Test
    fun d3_controlConTextoEnVivo() = medir(FluidezTipoControl.TEXTO_VIVO.nombre, ligera = false, texto = true, control = FluidezTipoControl.TEXTO_VIVO)

    /** Prerender segmentado real de [dev.fotogramia.engine.export.prerender.PrerenderEngine], con texto y audio. */
    @Test
    fun d4_prerenderSegmentadoConTexto() = medir(SEGMENTADO, ligera = false, texto = true, prerender = SEGMENTADO)

    /** El mismo prerender con los segmentos unidos en un solo archivo, lo que reproduce el editor. */
    @Test
    fun d5_prerenderUnidoConTexto() = medir(UNIDO, ligera = false, texto = true, prerender = UNIDO)

    /**
     * Sobre archivo: el unido tiene que ser continuo (cuadros en orden sin huecos, sonido sin cortes en
     * las uniones, marcas de audio con el mismo desfase que el prerender continuo) y enseñar en cada
     * unión el cuadro que toca. Del segmentado se registran las mismas cifras como referencia.
     */
    @Test
    fun f1_unidoContinuoEnArchivo() {
        val fuente = obtenerFuente()
        val plan = fuente.plan
        val proyecto = plan.proyecto(fuente.archivo, fuente.inspeccion, true)
        val uniones = PrerenderPlanner.segmentation(proyecto).drop(1).map { it.startUs }
        val segmentado = FluidezPrerender.prerenderizar(contexto, proyecto).preview
        val unido = FluidezPrerender.prerenderizar(contexto, proyecto, unido = true)
        val archivo = unido.preview.segments.single().file
        val control = FluidezControl.prerenderizar(contexto, "con-texto", proyecto, config, fuente.archivo).archivo
        registrar("[uniones] en ${uniones.map { it / 1000 }} ms | ${unido.descripcion}")

        val tiempos = FluidezGenerador.inspeccionar(archivo).tiemposUs.sorted()
        val intervalos = tiempos.zipWithNext { a, b -> b - a }
        val enUniones = uniones.map { u -> tiempos.zipWithNext().first { it.second >= u }.let { it.second - it.first } }
        registrar(
            "[unido] cuadros=${tiempos.size} (objetivo ${plan.salidasTotales}) intervalo min=${intervalos.min()} max=${intervalos.max()}us " +
                "en uniones=$enUniones; control ${FluidezGenerador.inspeccionar(control).muestras} cuadros",
        )
        assertWithMessage("cuadros repetidos o fuera de orden").that(intervalos.min()).isGreaterThan(0L)
        assertWithMessage("hueco de video").that(intervalos.max()).isAtMost(2 * 1_000_000L / config.fpsLienzo)

        // El propio export continuo tiene huecos de pocos ms en los cortes acelerados: el unido no puede añadir ninguno.
        val huecos = listOf(
            "control" to silencios(listOf(control to plan.duracionProyectoUs), plan.duracionProyectoUs),
            "unido" to silencios(listOf(archivo to plan.duracionProyectoUs), plan.duracionProyectoUs),
            "segmentado" to silencios(segmentado.segments.map { it.file to it.durationUs }, plan.duracionProyectoUs),
        ).associate { (nombre, lista) ->
            registrar("[$nombre] silencios de audio (inicio ms a duración ms): ${lista.map { "${it.first / 1000}+${it.second / 1000}" }}")
            nombre to lista
        }
        val anadidos = huecos.getValue("unido").filter { (inicio, duracion) ->
            huecos.getValue("control").none { abs(it.first - inicio) <= 5_000 && duracion <= it.second + 2_000 }
        }
        assertWithMessage("cortes de audio que el continuo no tiene").that(anadidos).isEmpty()

        val marcas = marcasDe(plan)
        val desfases = listOf("control" to control, "unido" to archivo).associate { (nombre, file) ->
            val i = FluidezGenerador.inspeccionar(file)
            val r = FluidezArchivos.sincronia(file, marcas, marcas.size, i.anchoVisible, i.altoVisible) ?: error("$nombre sin audio")
            registrar("[$nombre] todas las marcas: ${r.first.resumen()}")
            guardarSincronia("uniones-$nombre", r.first, r.second.size, marcas.size)
            nombre to r
        }
        assertThat(desfases.getValue("unido").first.sesgoMs).isWithin(TOLERANCIA_SINCRONIA_MS).of(desfases.getValue("control").first.sesgoMs)
        // Deriva: cada marca del unido frente a la misma marca del continuo, de principio a fin.
        val deriva = desfases.getValue("control").second.map { c ->
            (desfases.getValue("unido").second.minBy { abs(it - c) } - c) / 1000.0
        }
        registrar("[unido] marcas de audio frente al continuo (ms): min=${deriva.min()} max=${deriva.max()}")
        assertThat(deriva.maxOf { abs(it) }).isAtMost(TOLERANCIA_SINCRONIA_MS)

        val vistos = FluidezArchivos.inspeccionarCodigos(
            archivo, control, uniones.flatMap { listOf(it - CUADRO_SALIDA_US, it, it + CUADRO_SALIDA_US) },
        )
        registrar("[unido] códigos en uniones (instante ms, unido, continuo): ${vistos.map { Triple(it.first / 1000, it.second, it.third) }}")
        for ((instante, propio, esperado) in vistos) {
            assertWithMessage("cuadro legible en $instante us").that(propio).isNotNull()
            assertWithMessage("cuadro en $instante us").that(abs(propio!! - esperado!!)).isAtMost(plan.pasoCuadros.roundToInt())
        }
    }

    /** Seek sobre el unido en el reproductor real: posición pedida y cuadro visible, también en las uniones. */
    @Test
    fun f2_seekEnElUnido() {
        val fuente = obtenerFuente()
        val proyecto = fuente.plan.proyecto(fuente.archivo, fuente.inspeccion, true)
        val preview = FluidezPrerender.prerenderizar(contexto, proyecto, unido = true).preview
        val uniones = PrerenderPlanner.segmentation(proyecto).drop(1).map { it.startUs }
        val instantes = uniones.flatMap { listOf(it - 100_000, it + 100_000) } + listOf(500_000L, 9_000_000L, 1_000_000L)
        val escenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        var motor: CompositionPreviewEngine? = null
        try {
            lateinit var actividad: PreviewHostActivity
            escenario.onActivity { actividad = it }
            val (anchoVisor, altoVisor) = FluidezVisor.preparar(instrumentation, actividad, config.canvas.width, config.canvas.height)
            val (region, ancho, alto) = FluidezVisor.regionBanda(anchoVisor, altoVisor, fuente.inspeccion.anchoVisible, fuente.inspeccion.altoVisible)
            val engine = abrirMotor(actividad, preview.project) { motor = it }
            preparar(engine)
            for (instante in instantes) {
                val inicio = SystemClock.elapsedRealtime()
                instrumentation.runOnMainSync { engine.seekTo(preview.toPreviewUs(instante)!!) }
                SystemClock.sleep(ESPERA_SEEK_MS)
                val sonda = FluidezSondaContenido(actividad.surfaceView, region, ancho, alto, { engine.state.value.positionUs }, config.muestreoMs)
                sonda.start()
                SystemClock.sleep(300)
                sonda.detener()
                val cuadro = sonda.muestras.lastOrNull()?.cuadro
                val corte = fuente.plan.clips.last { it.timelineStartUs <= instante }
                val esperado = ((corte.sourceStartUs + (instante - corte.timelineStartUs) * config.velocidad) / fuente.plan.perfil.usPorCuadro).toInt()
                registrar("[seek] ${instante / 1000} ms -> posición ${engine.state.value.positionUs / 1000} ms, cuadro $cuadro (esperado $esperado), ${SystemClock.elapsedRealtime() - inicio} ms")
                engine.state.value.error?.let { error("El preview falló al buscar: $it") }
                assertThat(preview.toOriginalUs(engine.state.value.positionUs)).isIn(Range.closed(instante - CUADRO_SALIDA_US, instante + CUADRO_SALIDA_US))
                assertWithMessage("cuadro visible tras seek a $instante us").that(cuadro).isNotNull()
                assertThat(abs(cuadro!! - esperado)).isAtMost(2 * fuente.plan.pasoCuadros.roundToInt())
            }
        } finally {
            motor?.let { m -> instrumentation.runOnMainSync { m.release() } }
            escenario.close()
        }
    }

    private fun marcasDe(plan: FluidezPlan) = FluidezSincronia.marcasEsperadas(
        plan.clips.map { FluidezSincronia.TramoAudio(it.timelineStartUs, it.sourceStartUs, it.sourceDurationUs, config.velocidad) },
        plan.perfil.fps,
    )

    /**
     * Tramos de al menos 3 ms sin el tono de fondo de la fuente en el audio de [archivos], puestos uno
     * detrás de otro (cada uno recortado a su duración). Se ignoran los 100 ms de cada extremo.
     */
    private fun silencios(archivos: List<Pair<File, Long>>, duracionUs: Long): List<Pair<Long, Long>> {
        val tasa = FluidezAudio.TASA
        val pcm = ShortArray((duracionUs * tasa / 1_000_000).toInt())
        var base = 0L
        for ((archivo, propia) in archivos) {
            val audio = FluidezArchivos.decodificarAudio(archivo) ?: error("sin audio: $archivo")
            check(audio.tasa == tasa) { "Tasa inesperada ${audio.tasa}" }
            val desde = ((base + audio.inicioUs) * tasa / 1_000_000).toInt()
            val hasta = ((base + propia) * tasa / 1_000_000).toInt().coerceAtMost(pcm.size)
            // El cebado de AAC puede empezar antes de cero: esas muestras no suenan.
            val saltar = (-desde).coerceAtLeast(0)
            val destino = desde.coerceAtLeast(0)
            val n = minOf(audio.muestras.size - saltar, hasta - destino)
            if (n > 0) audio.muestras.copyInto(pcm, destino, saltar, saltar + n)
            base += propia
        }
        val ventana = tasa / 1000
        val margen = 100
        val huecos = ArrayList<Pair<Long, Long>>()
        var inicio = -1
        val total = pcm.size / ventana
        for (ms in margen..total - margen) {
            // Pico por milisegundo: el fondo (amplitud 0,08) nunca pasa 3 ms seguidos por debajo de una cuarta parte.
            val callado = ms < total - margen && (ms * ventana until (ms + 1) * ventana).all { abs(pcm[it].toInt()) < UMBRAL_SILENCIO }
            if (callado && inicio < 0) inicio = ms
            if (!callado && inicio >= 0) {
                if (ms - inicio >= 3) huecos += inicio * 1000L to (ms - inicio) * 1000L
                inicio = -1
            }
        }
        return huecos
    }

    /**
     * Fidelidad de píxeles: una reproducción por variante con copias del video entero (sin la sonda de
     * contenido) comparadas con la escena que debía verse. Mide si el preview muestra lo que el modelo
     * dice, no su cadencia. Las variantes con rótulos no cuentan la franja de los rótulos.
     */
    @Test
    fun e1_fidelidadDePixeles() {
        val fuente = obtenerFuente()
        val variantes = ArrayList<Triple<String, Project, Boolean>>()
        val base = fuente.plan.proyecto(fuente.archivo, fuente.inspeccion, false)
        val conTexto = fuente.plan.proyecto(fuente.archivo, fuente.inspeccion, true)
        variantes += Triple("original-sin-texto", base, false)
        variantes += Triple("original-con-texto", conTexto, true)
        if (config.ligera) variantes += Triple("ligera-sin-texto", construirLigera(fuente, base).first, false)
        if (config.control) {
            variantes += Triple(FluidezTipoControl.SIN_TEXTO.nombre, construirControl(fuente, FluidezTipoControl.SIN_TEXTO).first, false)
            variantes += Triple(FluidezTipoControl.TEXTO_HORNEADO.nombre, construirControl(fuente, FluidezTipoControl.TEXTO_HORNEADO).first, true)
        }
        variantes += Triple(SEGMENTADO, construirSegmentado(fuente, conTexto, SEGMENTADO).first, true)
        variantes += Triple(UNIDO, construirSegmentado(fuente, conTexto, UNIDO).first, true)
        for ((nombre, proyecto, texto) in variantes) {
            val f = medirFidelidad(nombre, fuente, proyecto, texto)
            assertWithMessage("$nombre: copias comparables para medir la fidelidad de píxeles").that(f.muestras).isAtLeast(MIN_COPIAS_FIDELIDAD)
        }
    }

    // ---------------------------------------------------------------------------------------------

    private fun medir(nombre: String, ligera: Boolean, texto: Boolean, control: FluidezTipoControl? = null, prerender: String? = null) {
        assumeTrue("Versión ligera desactivada (fluidez.ligera=false)", !ligera || config.ligera)
        assumeTrue("Control prerenderizado desactivado (fluidez.control=false)", control == null || config.control)
        val fuente = obtenerFuente()
        val original = fuente.plan.proyecto(fuente.archivo, fuente.inspeccion, texto)
        var proyecto = original
        var descripcionProxy = "sin proxy (medio original)"
        if (ligera) {
            val (ligero, descripcion) = construirLigera(fuente, original)
            proyecto = ligero
            descripcionProxy = descripcion
        } else if (prerender != null) {
            val (derivado, descripcion) = construirSegmentado(fuente, original, prerender)
            proyecto = derivado
            descripcionProxy = descripcion
        } else if (control != null) {
            val (preview, descripcion) = construirControl(fuente, control)
            proyecto = preview
            descripcionProxy = descripcion
        }
        // El export siempre compila el proyecto con el medio original: solo el preview cambia la URI.
        var uriExport: String? = null
        instrumentation.runOnMainSync {
            val primera = CompositionCompiler.compile(original).composition.sequences.first().editedMediaItems.first()
            uriExport = primera.mediaItem.localConfiguration?.uri?.toString()
        }
        assertThat(uriExport).isEqualTo(original.media.first().uri)
        registrar("[$nombre] ${fuente.descripcion} | $descripcionProxy")
        val corridas = ArrayList<Corrida>()
        repeat(config.ciclos) { ciclo -> corridas += ejecutarCiclo(nombre, ciclo, fuente, proyecto, descripcionProxy) }
        resultados[nombre] = corridas
        corridas.forEach { c ->
            val informe = c.informe
            // La cadencia sale de S1 si hubo señal y, si no, de PixelCopy; en ambos casos se exige el mismo
            // mínimo de cuadros y, con PixelCopy, que el visor mostrara contenido.
            assertWithMessage("${c.etiqueta}: la señal de presentación (${informe.cadencia}) no llegó (${c.diagnosticoS1})")
                .that(informe.presentados).isAtLeast((informe.esperados * MIN_PRESENTADOS).toInt())
            if (informe.cadencia == FuenteCadencia.PIXELCOPY) {
                assertWithMessage("${c.etiqueta}: sin lecturas de contenido, la cadencia por PixelCopy no es válida")
                    .that(informe.contenido?.lecturasValidas ?: 0).isGreaterThan(0)
            }
            informe.contenido?.let {
                assertWithMessage("${c.etiqueta}: el visor no mostró todos los cortes").that(it.cortesVistos).isEqualTo(fuente.plan.cortes.size)
            }
        }
    }

    private fun construirLigera(fuente: FuenteLista, original: Project): Pair<Project, String> {
        val inspeccion = fuente.inspeccion
        val perfil = fuente.plan.perfil
        val anchoPantalla = contexto.resources.displayMetrics.widthPixels
        val altoVisor = (anchoPantalla.toLong() * config.canvas.height / config.canvas.width).toInt()
        // Alto que el video ocupa de verdad en el visor: la fuente, tal como se ve, ajustada al lienzo.
        val escala = min(anchoPantalla / inspeccion.anchoVisible.toFloat(), altoVisor / inspeccion.altoVisible.toFloat())
        val altoMostrado = (inspeccion.altoVisible * escala).roundToInt()
        val alto = config.proxyAlto.takeIf { it > 0 } ?: FluidezCalidad.elegirAlto(altoMostrado, inspeccion.altoVisible)
        val ancho = (alto.toLong() * inspeccion.anchoVisible / inspeccion.altoVisible).toInt() and 1.inv()
        val bitrate = (ancho.toLong() * alto * perfil.fps * BITS_POR_PIXEL_PROXY).toInt()
        val perfilProxy = FluidezPerfilProxy(alto, bitrate, config.proxyGopS)
        val usados = FluidezProxyPlan.rangosUsados(original, FluidezPlan.MEDIO_ID)
        val rangos = FluidezProxyPlan.planificar(
            usados, inspeccion.clavesUs, original.media.first().durationUs,
            (config.proxyColaCuadros * perfil.usPorCuadro).toLong(), config.proxyUnirMs * 1000,
        )
        val cache = FluidezProxyCache(File(contexto.cacheDir, "fluidez/proxies"))
        val constructor = FluidezProxyBuilder(contexto, cache)
        val proxies = rangos.map { constructor.obtener(fuente.archivo, it, perfilProxy) }
        verificarProxies(fuente, proxies)
        val cubiertoS = rangos.sumOf { it.duracionUs } / 1e6
        val usadoS = usados.sumOf { it.duracionUs } / 1e6
        val fuenteS = original.media.first().durationUs / 1e6
        val descripcion = String.format(
            Locale.ROOT,
            "proxy %s: %d archivos, cubren %.1fs (uso %.1fs) de %.1fs de fuente, %.0f MB, generación %d ms (%d de caché)",
            perfilProxy.id, proxies.size, cubiertoS, usadoS, fuenteS, proxies.sumOf { it.archivo.length() } / 1e6,
            proxies.sumOf { it.generacionMs }, proxies.count { it.desdeCache },
        )
        return FluidezProxyPlan.conProxies(original, FluidezPlan.MEDIO_ID, proxies) to descripcion
    }

    /**
     * El control: prerender del proyecto (con o sin rótulos, según la variante) con el export real, el
     * proyecto de un solo clip que lo reproduce y su sincronía audio/video sobre archivo, que se mide
     * una vez por archivo. Devuelve el proyecto de preview y la descripción con el costo de generarlo.
     */
    private fun construirControl(fuente: FuenteLista, tipo: FluidezTipoControl): Pair<Project, String> {
        val plan = fuente.plan
        val proyectoPrerender = plan.proyecto(fuente.archivo, fuente.inspeccion, tipo.horneaTexto)
        val clave = if (tipo.horneaTexto) "con-texto" else "sin-texto"
        val archivo = FluidezControl.prerenderizar(contexto, clave, proyectoPrerender, config, fuente.archivo)
        val i = archivo.inspeccion
        val descripcion = String.format(
            Locale.ROOT,
            "control %s: prerender %dx%d %s %.1fs, %.1f MB, generación %s, %d muestras",
            tipo.nombre, i.anchoVisible, i.altoVisible, i.mime.removePrefix("video/"), i.duracionUs / 1e6, archivo.megabytes,
            if (archivo.desdeCache) "de la caché" else "${archivo.generacionMs} ms", i.muestras,
        )
        if (clave !in sincroniaControlMedida) {
            sincroniaControlMedida += clave
            medirSincroniaControl(fuente, archivo, clave)
        }
        return FluidezControl.proyecto(plan, archivo, rotulosVivos = tipo.textoVivo, id = "fluidez-${tipo.nombre}") to descripcion
    }

    /** El proyecto derivado del prerender segmentado real y la sincronía audio/video de cada archivo. */
    private fun construirSegmentado(fuente: FuenteLista, original: Project, variante: String): Pair<Project, String> {
        val listo = FluidezPrerender.prerenderizar(contexto, original, unido = variante == UNIDO)
        val preview = listo.preview
        val cuadroUs = 1_000_000L / config.fpsLienzo
        assertWithMessage("duración del derivado segmentado").that(preview.durationUs)
            .isAtLeast(fuente.plan.duracionProyectoUs - 3 * cuadroUs)
        if (sincroniaControlMedida.add(variante)) {
            val plan = fuente.plan
            val tramos = plan.clips.map { FluidezSincronia.TramoAudio(it.timelineStartUs, it.sourceStartUs, it.sourceDurationUs, config.velocidad) }
            val marcas = FluidezSincronia.marcasEsperadas(tramos, plan.perfil.fps)
            for (segmento in preview.segments) {
                val inspeccion = FluidezGenerador.inspeccionar(segmento.file)
                val propias = marcas.filter { it.proyectoUs in segmento.original }.map { it.copy(proyectoUs = it.proyectoUs - segmento.original.startUs) }
                val resultado = FluidezArchivos.sincronia(segmento.file, propias, config.marcasSincronia, inspeccion.anchoVisible, inspeccion.altoVisible)
                val nombre = "$variante-${segmento.index}"
                registrar(
                    "[$nombre] ${inspeccion.anchoVisible}x${inspeccion.altoVisible} ${inspeccion.mime} muestras=${inspeccion.muestras} " +
                        "duración=${inspeccion.duracionUs / 1000}ms audio=${inspeccion.tieneAudio} | " +
                        (resultado?.let { "audio ${it.second.size} marcas detectadas de ${propias.size}; ${it.first.resumen()}" } ?: "sin audio decodificable"),
                )
                resultado?.let { guardarSincronia(nombre, it.first, it.second.size, propias.size) }
            }
        }
        registrar("[$variante] ${listo.descripcion}")
        return preview.project to listo.descripcion
    }

    /** Marcas de audio del control contra su cuadro de video, con lo que la fuente midió como referencia. */
    private fun medirSincroniaControl(fuente: FuenteLista, control: FluidezControlArchivo, clave: String) {
        if (!control.inspeccion.tieneAudio) {
            registrar("[control $clave] el prerender no tiene audio: sincronía audio/video sobre archivo no disponible")
            return
        }
        val plan = fuente.plan
        val tramos = plan.clips.map { FluidezSincronia.TramoAudio(it.timelineStartUs, it.sourceStartUs, it.sourceDurationUs, config.velocidad) }
        val marcas = FluidezSincronia.marcasEsperadas(tramos, plan.perfil.fps)
        val resultado = FluidezArchivos.sincronia(control.archivo, marcas, config.marcasSincronia, control.inspeccion.anchoVisible, control.inspeccion.altoVisible)
        if (resultado == null) {
            registrar("[control $clave] no se pudo decodificar el audio del prerender")
            return
        }
        registrar("[control $clave] audio ${resultado.second.size} marcas detectadas de ${marcas.size} esperadas; ${resultado.first.resumen()}")
        guardarSincronia("control-$clave", resultado.first, resultado.second.size, marcas.size)
    }

    /** El cuadro de un proxy en un instante tiene que ser el mismo (por su código) que el del original. */
    private fun verificarProxies(fuente: FuenteLista, proxies: List<FluidezProxyArchivo>) {
        val perfil = fuente.plan.perfil
        for (corte in fuente.plan.cortes) {
            val cuadro = corte.cuadroInicio + 40
            val tOriginal = (cuadro * perfil.usPorCuadro).toLong()
            val proxy = proxies.first { tOriginal in it.rango.inicioUs until it.rango.finUs }
            val leido = FluidezArchivos.leerCodigo(proxy.archivo, tOriginal - proxy.rango.inicioUs, proxy.ancho, proxy.alto)
            assertWithMessage("Cuadro $cuadro del corte ${corte.indice} en su proxy").that(leido).isIn(listOf(cuadro - 1, cuadro, cuadro + 1))
        }
    }

    private class FuenteLista(val plan: FluidezPlan, val archivo: File, val inspeccion: FluidezInspeccion, val descripcion: String)

    private fun obtenerFuente(): FuenteLista {
        fuenteCompartida?.let { return it }
        val seleccion = FluidezPerfiles.elegir(config.fuente, config.fuenteMbps * 1_000_000, config.gopS, config.estricto)
        assumeTrue("El dispositivo no codifica y decodifica la fuente pedida (${config.fuente ?: "hevc4k60"}); sin alternativas con fluidez.estricto o ninguna disponible", seleccion != null)
        seleccion!!
        val plan = FluidezPlan(seleccion.perfil.copy(rotacion = config.rotacion, audio = config.audio), config)
        val perfil = plan.perfil
        val archivo = File(
            contexto.cacheDir,
            "fluidez/fuente-${perfil.id}-${plan.segundosFuente}s-gop${perfil.gopSegundos}-${config.fuenteMbps}M-rot${perfil.rotacion}-${if (perfil.audio) "audio" else "mudo"}-v2.mp4",
        )
        val esperadas = plan.segundosFuente * perfil.fps
        var inspeccion = if (archivo.exists()) runCatching { FluidezGenerador.inspeccionar(archivo) }.getOrNull() else null
        var generacion = "reutilizada de la caché"
        if (inspeccion == null || inspeccion.muestras != esperadas || inspeccion.mime != perfil.mime ||
            inspeccion.rotacion != perfil.rotacion || inspeccion.tieneAudio != perfil.audio
        ) {
            var codec = ""
            val inicio = SystemClock.elapsedRealtime()
            inspeccion = FluidezGenerador.generar(perfil, plan.segundosFuente, archivo) { codec = it }
            generacion = "generada en ${(SystemClock.elapsedRealtime() - inicio) / 1000}s con $codec"
        }
        val aviso = seleccion.motivo?.let { " ALTERNATIVA a ${seleccion.solicitado}: $it" } ?: ""
        val descripcion = "fuente ${perfil.etiqueta}, ${plan.segundosFuente}s, ${archivo.length() / 1_000_000} MB, $generacion.$aviso"
        val lista = FuenteLista(plan, archivo, inspeccion, descripcion)
        fuenteCompartida = lista
        registrar(descripcion)
        registrar("configuración: ${config.descripcion()}")
        registrar(
            "escenario: ${plan.cortes.size} cortes de ${plan.cortes.map { it.duracionProyectoUs / 1000 }}ms a ${config.velocidad}x, " +
                "lienzo ${config.canvas.width}x${config.canvas.height}@${config.fpsLienzo}, duración ${plan.duracionProyectoUs / 1000}ms, " +
                "objetivo ${plan.salidasTotales} cuadros de salida, ${plan.descartesIntencionales} cuadros de la fuente descartados a propósito por la cadencia, " +
                "paso esperado ${plan.pasoCuadros} cuadros de fuente por cuadro de salida, cortes en cuadros de fuente ${plan.cortes.map { it.cuadroInicio }}",
        )
        return lista
    }

    /** Una apertura del proyecto en un reproductor nuevo (arranque en frío), con tres reproducciones. */
    private fun ejecutarCiclo(nombre: String, ciclo: Int, fuente: FuenteLista, proyecto: Project, descripcionProxy: String): List<Corrida> {
        val escenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        var motor: CompositionPreviewEngine? = null
        val corridas = ArrayList<Corrida>()
        try {
            lateinit var actividad: PreviewHostActivity
            escenario.onActivity { actividad = it }
            val (anchoVisor, altoVisor) = FluidezVisor.preparar(instrumentation, actividad, config.canvas.width, config.canvas.height)
            val (region, destAncho, destAlto) = FluidezVisor.regionBanda(anchoVisor, altoVisor, fuente.inspeccion.anchoVisible, fuente.inspeccion.altoVisible)
            val engine = abrirMotor(actividad, proyecto) { motor = it }
            val preparacionMs = preparar(engine)
            val entorno = FluidezEntorno.describir(contexto, actividad)
            registrar("[$nombre ciclo $ciclo] preparar=${"%.0f".format(Locale.ROOT, preparacionMs)}ms | $entorno")
            val modos = listOf("frio" to true, "caliente" to true, "caliente-solo-S1" to false)
            for ((modo, conContenido) in modos) {
                if (!conContenido && corridas.none { it.informe.cadencia == FuenteCadencia.SURFACEFLINGER }) {
                    // Solo S1 y sin señal de S1: no hay nada que medir. No se reproduce ni se inventa una cifra.
                    val motivo = "S1 sin señal en las pasadas anteriores (${corridas.joinToString("; ") { it.diagnosticoS1 }}); " +
                        "no hay observador alternativo sin PixelCopy, el efecto del observador no se puede medir en este Android"
                    registrar("[$nombre ciclo $ciclo $modo] NO DISPONIBLE: $motivo")
                    noDisponibles += "$nombre ciclo $ciclo $modo"
                    guardarNoDisponible(nombre, ciclo, modo, fuente.plan.perfil, entorno, descripcionProxy, motivo)
                    continue
                }
                val sondaContenido = if (conContenido) {
                    FluidezSondaContenido(actividad.surfaceView, region, destAncho, destAlto, { engine.state.value.positionUs }, config.muestreoMs)
                } else {
                    null
                }
                corridas += reproducir(nombre, ciclo, modo, fuente, engine, sondaContenido, preparacionMs, entorno, descripcionProxy)
            }
        } finally {
            motor?.let { m -> instrumentation.runOnMainSync { m.release() } }
            escenario.close()
        }
        return corridas
    }

    /** Crea el motor sobre el visor de [actividad] y carga [proyecto]; [alCrear] recibe el motor para liberarlo. */
    private fun abrirMotor(actividad: PreviewHostActivity, proyecto: Project, alCrear: (CompositionPreviewEngine) -> Unit): CompositionPreviewEngine {
        var motor: CompositionPreviewEngine? = null
        instrumentation.runOnMainSync {
            val nuevo = CompositionPreviewEngine(actividad)
            nuevo.attach(actividad.surfaceView)
            motor = nuevo
            alCrear(nuevo)
            tCarga = System.nanoTime()
            nuevo.setProject(proyecto)
        }
        return motor!!
    }

    /** Espera a que el motor quede listo y devuelve lo que tardó (ms); después deja pasar el tiempo de estabilización. */
    private fun preparar(engine: CompositionPreviewEngine): Double {
        val limite = SystemClock.elapsedRealtime() + TIEMPO_PREPARAR_MS
        while (!engine.state.value.isReady) {
            engine.state.value.error?.let { error("El preview falló al cargar: $it") }
            check(SystemClock.elapsedRealtime() < limite) { "El preview no quedó listo en ${TIEMPO_PREPARAR_MS / 1000}s" }
            SystemClock.sleep(10)
        }
        val preparacionMs = (System.nanoTime() - tCarga) / 1e6
        SystemClock.sleep(ESTABILIZAR_MS)
        return preparacionMs
    }

    private var tCarga = 0L

    /** Lo que pasó entre `play()` y el final de una reproducción. */
    private class Juego(val tPlayNs: Long, val tFinNs: Long, val terminado: Boolean)

    /** Da `play()` y espera a que la posición llegue al final del proyecto y el motor deje de reproducir. */
    private fun jugar(etiqueta: String, fuente: FuenteLista, engine: CompositionPreviewEngine, alPlay: () -> Unit = {}): Juego {
        SystemClock.sleep(ANTES_DE_PLAY_MS)
        val duracionUs = fuente.plan.duracionProyectoUs
        val tPlay = System.nanoTime()
        instrumentation.runOnMainSync { engine.play() }
        alPlay()
        // Termina cuando la posición llega al final y el motor deja de reproducir; un parón intermedio no cuenta.
        val limite = SystemClock.elapsedRealtime() + duracionUs / 1000 * 3 + TIEMPO_EXTRA_MS
        val cuadroUs = 1_000_000L / config.fpsLienzo
        var terminado = false
        // Traza de la posición que publica el motor (una por segundo): si la reproducción no termina,
        // el fallo dice dónde se detuvo en vez de quedar sin datos.
        val traza = StringBuilder()
        var ultimaTraza = 0L
        val inicioReproduccion = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() < limite) {
            val estado = engine.state.value
            estado.error?.let { error("El preview falló al reproducir: $it") }
            if (!estado.isPlaying && estado.positionUs >= duracionUs - 3 * cuadroUs) {
                terminado = true
                break
            }
            val ahora = SystemClock.elapsedRealtime()
            if (ahora - ultimaTraza >= 1_000) {
                ultimaTraza = ahora
                traza.append(String.format(Locale.ROOT, " [%ds pos=%dms play=%b listo=%b]", (ahora - inicioReproduccion) / 1000, estado.positionUs / 1000, estado.isPlaying, estado.isReady))
            }
            SystemClock.sleep(20)
        }
        if (!terminado) registrar("[$etiqueta] SIN FIN; traza motor:$traza")
        SystemClock.sleep(DESPUES_DEL_FIN_MS)
        return Juego(tPlay, System.nanoTime(), terminado)
    }

    private fun reproducir(
        nombre: String,
        ciclo: Int,
        modo: String,
        fuente: FuenteLista,
        engine: CompositionPreviewEngine,
        contenido: FluidezSondaContenido?,
        preparacionMs: Double,
        entorno: String,
        descripcionProxy: String,
    ): Corrida {
        val presentacion = FluidezSondaPresentacion(instrumentation)
        presentacion.iniciar()
        contenido?.start()
        val juego = jugar("$nombre ciclo $ciclo $modo", fuente, engine)
        contenido?.detener()
        val presentaciones = presentacion.detener()
        assertWithMessage("La reproducción de $nombre ($modo) no terminó a tiempo").that(juego.terminado).isTrue()
        val plan = fuente.plan
        val entrada = FluidezEntrada(
            cortes = plan.cortes,
            tPlayNs = juego.tPlayNs,
            tFinNs = juego.tFinNs,
            presentaciones = presentaciones,
            muestras = contenido?.muestras?.filter { it.tNs >= juego.tPlayNs } ?: emptyList(),
            intentosMuestreo = contenido?.intentos ?: 0,
            periodoNs = 1_000_000_000L / config.fpsLienzo,
            umbralPausaNs = config.umbralPausaMs * 1_000_000L,
            pasoCuadros = plan.pasoCuadros,
            usPorCuadroFuente = plan.perfil.usPorCuadro,
            velocidad = config.velocidad,
        )
        val informe = FluidezAnalisis.analizar(entrada)
        val medicion = FluidezEvaluacion.evaluar(
            entrada, FluidezOpciones(ventanaCorteMs = config.ventanaCorteMs, conAudio = config.audio && fuente.inspeccion.tieneAudio),
        )
        val etiqueta = "$nombre ciclo $ciclo $modo"
        val corrida = Corrida(nombre, ciclo, modo, etiqueta, informe, medicion, preparacionMs, presentacion.diagnostico)
        registrar("[$etiqueta] ${informe.resumen()}")
        registrar("[$etiqueta] MEDICION ${medicion.resumen()}")
        informe.detallePausas().forEach { registrar("[$etiqueta]   $it") }
        informe.detalleLimites().filter { it.endsWith("PAUSA") || ciclo == 0 }.forEach { registrar("[$etiqueta]   $it") }
        contenido?.let { registrar("[$etiqueta]   PixelCopy: fallosCopia=${it.fallosCopia} fallosLectura=${it.fallosLectura}") }
        registrar("[$etiqueta]   S1: ${presentacion.diagnostico}; refresco=${presentacion.periodoRefrescoNs / 1e6}ms; presentaciones=${presentaciones.size}")
        guardarJson(corrida, plan.perfil, entorno, descripcionProxy)
        return corrida
    }

    /** Una reproducción en frío con copias del video entero y su comparación con la escena de referencia. */
    private fun medirFidelidad(nombre: String, fuente: FuenteLista, proyecto: Project, texto: Boolean): FluidezFidelidadPixeles {
        val escenario = ActivityScenario.launch(PreviewHostActivity::class.java)
        var motor: CompositionPreviewEngine? = null
        try {
            lateinit var actividad: PreviewHostActivity
            escenario.onActivity { actividad = it }
            val (anchoVisor, altoVisor) = FluidezVisor.preparar(instrumentation, actividad, config.canvas.width, config.canvas.height)
            val (region, ancho, alto) = FluidezVisor.regionVideo(anchoVisor, altoVisor, fuente.inspeccion.anchoVisible, fuente.inspeccion.altoVisible)
            val engine = abrirMotor(actividad, proyecto) { motor = it }
            preparar(engine)
            val sonda = FluidezSondaFidelidad(actividad.surfaceView, region, ancho, alto, config.fidelidadMs, config.fidelidadMuestras)
            sonda.start()
            val juego = jugar("$nombre fidelidad", fuente, engine)
            sonda.detener()
            assertWithMessage("La reproducción de $nombre (fidelidad) no terminó a tiempo").that(juego.terminado).isTrue()
            val f = sonda.evaluar(juego.tPlayNs, fuente.plan.cortes, excluirTexto = texto)
            registrar("[$nombre fidelidad] copias=${sonda.copias.size} intentos=${sonda.intentos} ${f.resumen()}")
            guardarFidelidad(nombre, f, texto)
            return f
        } finally {
            motor?.let { m -> instrumentation.runOnMainSync { m.release() } }
            escenario.close()
        }
    }

    private fun guardarNoDisponible(nombre: String, ciclo: Int, modo: String, perfil: FluidezPerfil, entorno: String, descripcionProxy: String, motivo: String) {
        val linea = "{\"variante\":\"$nombre\",\"ciclo\":$ciclo,\"modo\":\"$modo\",\"disponible\":false," +
            "\"fuente\":\"${perfil.etiqueta}\",\"proxy\":\"${esc(descripcionProxy)}\",\"entorno\":\"${esc(entorno)}\",\"motivo\":\"${esc(motivo)}\"}"
        agregarLinea(linea)
    }

    private fun guardarJson(corrida: Corrida, perfil: FluidezPerfil, entorno: String, descripcionProxy: String) {
        val linea = "{\"variante\":\"${corrida.variante}\",\"ciclo\":${corrida.ciclo},\"modo\":\"${corrida.modo}\"," +
            "\"fuente\":\"${perfil.etiqueta}\",\"proxy\":\"${esc(descripcionProxy)}\",\"entorno\":\"${esc(entorno)}\"," +
            "\"configuracion\":\"${esc(config.descripcion())}\"," +
            "\"preparacionMs\":${"%.0f".format(Locale.ROOT, corrida.preparacionMs)},\"informe\":${corrida.informe.json()}," +
            "\"medicion\":${corrida.medicion.json()}}"
        agregarLinea(linea)
    }

    private fun guardarSincronia(nombre: String, s: FluidezSincroniaArchivo, detectadas: Int, esperadas: Int) {
        agregarLinea(
            "{\"tipo\":\"sincroniaArchivo\",\"archivo\":\"$nombre\",\"marcasDetectadas\":$detectadas,\"marcasEsperadas\":$esperadas," +
                "\"configuracion\":\"${esc(config.descripcion())}\",\"sincronia\":${s.json()}}",
        )
    }

    private fun guardarFidelidad(nombre: String, f: FluidezFidelidadPixeles, texto: Boolean) {
        agregarLinea(
            "{\"tipo\":\"fidelidadPixeles\",\"variante\":\"$nombre\",\"excluyeTexto\":$texto," +
                "\"configuracion\":\"${esc(config.descripcion())}\",\"fidelidad\":${f.json()}}",
        )
    }

    private class Corrida(
        val variante: String,
        val ciclo: Int,
        val modo: String,
        val etiqueta: String,
        val informe: FluidezInforme,
        val medicion: FluidezMedicion,
        val preparacionMs: Double,
        val diagnosticoS1: String,
    )

    companion object {
        private const val TAG = "FLUIDEZ"
        private const val SEGMENTADO = "prerender-segmentado"
        private const val UNIDO = "prerender-unido"
        private const val CUADRO_SALIDA_US = 33_333L
        private const val ESPERA_SEEK_MS = 500L
        private const val TOLERANCIA_SINCRONIA_MS = 10.0
        private const val UMBRAL_SILENCIO = 650
        private const val ESTABILIZAR_MS = 1_000L
        private const val ANTES_DE_PLAY_MS = 800L
        private const val DESPUES_DEL_FIN_MS = 500L
        private const val TIEMPO_PREPARAR_MS = 60_000L
        private const val TIEMPO_EXTRA_MS = 20_000L
        private const val MIN_PRESENTADOS = 0.5
        private const val BITS_POR_PIXEL_PROXY = 0.15
        private const val MIN_MARCAS_EMPAREJADAS = 50
        private const val MIN_COPIAS_FIDELIDAD = 20

        private val instrumentacion get() = InstrumentationRegistry.getInstrumentation()
        private val contexto get() = instrumentacion.targetContext
        private val config: FluidezConfig by lazy { FluidezConfig.leer(InstrumentationRegistry.getArguments()) }
        private var fuenteCompartida: FuenteLista? = null
        private val resultados = LinkedHashMap<String, List<Corrida>>()

        /** Pasadas que no se pudieron medir (variante, ciclo y modo), con el motivo en el registro. */
        private val noDisponibles = ArrayList<String>()

        /** Prerenders cuya sincronía audio/video sobre archivo ya se midió en este proceso. */
        private val sincroniaControlMedida = HashSet<String>()

        private fun esc(t: String) = t.replace("\\", "\\\\").replace("\"", "\\\"")

        private fun carpeta(): File = File(contexto.getExternalFilesDir(null) ?: contexto.filesDir, "fluidez").apply { mkdirs() }

        private fun agregarLinea(linea: String) {
            File(carpeta(), "informe.jsonl").appendText(linea + "\n")
        }

        private fun registrar(linea: String) {
            Log.w(TAG, linea)
            instrumentacion.sendStatus(0, Bundle().apply { putString("fluidez", linea) })
            File(carpeta(), "registro.txt").appendText(linea + "\n")
        }

        /** Pares (referencia, variante) que se comparan: lo que cuesta la composición en vivo frente a cada alternativa. */
        private val COMPARACIONES = listOf(
            "original-sin-texto" to "ligera-sin-texto",
            "original-con-texto" to "ligera-con-texto",
            "original-sin-texto" to FluidezTipoControl.SIN_TEXTO.nombre,
            "original-con-texto" to FluidezTipoControl.TEXTO_HORNEADO.nombre,
            "original-con-texto" to FluidezTipoControl.TEXTO_VIVO.nombre,
            "original-con-texto" to SEGMENTADO,
            FluidezTipoControl.TEXTO_HORNEADO.nombre to SEGMENTADO,
            SEGMENTADO to UNIDO,
            FluidezTipoControl.TEXTO_HORNEADO.nombre to UNIDO,
        )

        /** Resumen comparativo de las variantes que corrieron: original, ligera y control, con y sin texto. */
        @JvmStatic
        @AfterClass
        fun resumenComparativo() {
            if (resultados.isEmpty()) return
            registrar("==== RESUMEN (promedio de los ciclos; pausa = al menos ${config.umbralPausaMs} ms) ====")
            if (noDisponibles.isNotEmpty()) registrar("NO DISPONIBLE (sin señal S1, sin medir): ${noDisponibles.joinToString("; ")}")
            for ((nombre, corridas) in resultados) {
                for (modo in listOf("frio", "caliente", "caliente-solo-S1")) {
                    val c = corridas.filter { it.modo == modo }
                    if (c.isEmpty()) continue
                    fun media(f: (FluidezInforme) -> Double) = c.map { f(it.informe) }.average()
                    val fuenteCadencia = c.map { it.informe.cadencia.name }.distinct().joinToString("/")
                    registrar(
                        String.format(
                            Locale.ROOT,
                            "%-26s %-17s [%s] prepara=%.0fms arranqueS1=%.0fms fps=%.2f p50=%.1f p99=%.1f max=%.1fms tirones=%.1f perdidosEst=%.1f pausas=%.1f (en cortes %.1f) maxEnLimites=%.1fms",
                            nombre, modo, fuenteCadencia, c.map { it.preparacionMs }.average(), media { it.arranqueS1Ms ?: Double.NaN },
                            media { it.fpsEfectivo }, media { it.intervalos.p50 }, media { it.intervalos.p99 }, media { it.intervalos.max },
                            media { it.tirones.toDouble() }, media { it.cuadrosPerdidosEstimados.toDouble() },
                            media { it.pausas.size.toDouble() }, media { it.pausasEnLimites.toDouble() }, media { it.maxIntervaloEnLimitesMs },
                        ),
                    )
                    val agregado = FluidezComparacion.agregar(c.map { it.medicion })
                    fun v(clave: String) = agregado[clave]?.let { String.format(Locale.ROOT, "%.1f[%.1f a %.1f]", it.media, it.minimo, it.maximo) } ?: "n/d"
                    registrar(
                        "%-26s %-17s corte p95=%s p99=%s max=%s pausas=%s | resto p95=%s p99=%s max=%s pausas=%s | perdidos=%s (%s%%) noObs=%s cola=%s | arranque=%sms retrasoFinal=%sms vel=%s | sincroniaMotor sesgo=%s var.p95=%s | alineados=%s%%"
                            .format(
                                Locale.ROOT, nombre, modo, v("corte.p95"), v("corte.p99"), v("corte.max"), v("corte.pausas"), v("resto.p95"), v("resto.p99"),
                                v("resto.max"), v("resto.pausas"), v("perdidos"), v("perdidaPct"), v("perdidosNoObservables"), v("colaSinMostrar"),
                                v("arranqueMs"), v("retraso.final"), v("velocidadRelativa"), v("sincronia.sesgo"), v("sincronia.variacionP95"),
                                v("fidelidad.alineadosPct"),
                            ),
                    )
                }
            }
            for ((referencia, variante) in COMPARACIONES) {
                for (modo in listOf("frio", "caliente")) {
                    val a = resultados[referencia]?.filter { it.modo == modo } ?: continue
                    val b = resultados[variante]?.filter { it.modo == modo } ?: continue
                    if (a.isEmpty() || b.isEmpty()) continue
                    registrar("---- $variante frente a $referencia ($modo; ${a.size} y ${b.size} ciclos) ----")
                    FluidezComparacion.comparar(FluidezComparacion.agregar(a.map { it.medicion }), FluidezComparacion.agregar(b.map { it.medicion }))
                        .forEach { registrar(it.linea()) }
                }
            }
            if (resultados.keys.any { it.startsWith("control") || it == SEGMENTADO || it == UNIDO }) {
                registrar("LIMITES DE LA COMPARACION CON EL CONTROL PRERENDERIZADO:")
                FluidezComparacion.LIMITES.forEachIndexed { i, l -> registrar("  ${i + 1}. $l") }
            }
        }
    }
}
