package dev.fotogramia.feature.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.core.testing.Golden
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.Keyframe
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.playback.PlaybackState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regresión visual del editor (Fase 5, bloque E): timeline con pistas de video, texto y audio, y
 * cada panel abierto. Los medios no existen y se marcan como faltantes, así las miniaturas no
 * dependen de una carga en segundo plano.
 */
@RunWith(AndroidJUnit4::class)
class EditorScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val project = Project(
        id = "p", name = "Viaje", canvas = Canvas(1080, 1920),
        media = listOf(
            MediaRef("v", "file:///no-existe/video.mp4", MediaKind.VIDEO, 6_000_000, 1920, 1080, hasAudio = true),
            MediaRef("a", "file:///no-existe/musica.m4a", MediaKind.AUDIO, 6_000_000, hasAudio = true),
        ),
        tracks = listOf(
            Track(
                "main", TrackKind.VIDEO,
                listOf(
                    Clip("c1", "v", 0, 0, 3_000_000),
                    Clip("c2", "v", 3_000_000, 3_000_000, 3_000_000, transitionIn = Transition(TransitionType.CROSSFADE, 500_000)),
                ),
            ),
            Track("txt", TrackKind.TEXT, listOf(Clip("t1", "", 1_000_000, 0, 2_000_000, text = TextSpec("Hola")))),
            Track("music", TrackKind.AUDIO, listOf(Clip("m1", "a", 0, 0, 6_000_000))),
        ),
    )

    /** Cinco pistas libres: no caben en compacto y aparece el divisor. */
    private val crowded = project.copy(
        tracks = project.tracks + listOf(
            Track("txt2", TrackKind.TEXT, listOf(Clip("t2", "", 3_000_000, 0, 2_000_000, text = TextSpec("Fin")))),
            Track("music2", TrackKind.AUDIO, listOf(Clip("m2", "a", 2_000_000, 0, 3_000_000))),
            Track("txt3", TrackKind.TEXT, listOf(Clip("t3", "", 0, 0, 1_000_000, text = TextSpec("Inicio")))),
        ),
    )

    private fun show(selected: String?, shown: Project = project, hint: String? = null) {
        var state by mutableStateOf(
            EditorUiState(project = shown, selectedClipId = selected, canUndo = true, missingMediaIds = setOf("v", "a")),
        )
        val playback = mutableStateOf(PlaybackState(positionUs = 1_500_000, durationUs = 6_000_000, isReady = true))
        rule.setContent {
            FotogramiaRoot {
                EditorScreen(
                    state = state, playback = playback,
                    thumbnails = ThumbnailCache(context), waveforms = WaveformCache(context),
                    onBack = {}, onExport = {}, onAddMedia = {}, onAddOverlay = {}, onAddAudio = {}, onRelink = {},
                    actions = noopActions(select = { state = state.copy(selectedClipId = it) }),
                    hint = hint,
                )
            }
        }
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        Golden.check(name, rule.onRoot().captureToImage().asAndroidBitmap())
    }

    /** Abre la herramienta [label] y captura la pantalla con su panel. */
    private fun open(label: String, name: String) {
        val node = rule.onAllNodes(hasText(label, substring = false))[0]
        runCatching { node.performScrollTo() }
        node.performClick()
        capture(name)
    }

    @Test
    fun sinSeleccion() {
        show(null)
        capture("editor-sin-seleccion")
    }

    /** Pista de primer uso sobre la barra (Fase 6, bloque G). */
    @Test
    fun pistaInicial() {
        show(null, hint = CLIP_HINT)
        capture("editor-pista-inicial")
    }

    @Test
    fun clipSeleccionado() {
        show("c2")
        capture("editor-clip")
    }

    @Test
    fun textoSeleccionado() {
        show("t1")
        capture("editor-texto")
    }

    /** Recorte a medio arrastre: el borde final del texto se alarga y la lectura muestra la duración. */
    @Test
    fun recorteEnCurso() {
        show("t1")
        rule.onNodeWithContentDescription("Línea de tiempo").performTouchInput {
            // El texto termina a 3 s; el cabezal está en 1,5 s y la escala inicial es de 60 dp por segundo.
            val edge = Offset(centerX + 90.dp.toPx(), 139.dp.toPx())
            down(edge)
            moveTo(edge + Offset(30.dp.toPx(), 0f))
            moveTo(edge + Offset(60.dp.toPx(), 0f))
        }
        capture("editor-recorte")
    }

    @Test
    fun muchasPistas() {
        show(null, crowded)
        capture("editor-pistas-compacto")
        rule.onNodeWithContentDescription("Divisor entre vista previa y línea de tiempo").performClick()
        capture("editor-pistas-ampliado")
    }

    @Test
    fun panelLienzo() {
        show(null)
        open("Lienzo", "editor-panel-lienzo")
    }

    @Test
    fun panelMezclador() {
        show(null)
        open("Mezclador", "editor-panel-mezclador")
    }

    @Test
    fun panelTransicion() {
        show("c2")
        open("Transición", "editor-panel-transicion")
    }

    /** Modo Curva (ADR-0026): banda ampliada con puntos, fundidos y guía de 0 dB. */
    @Test
    fun panelCurva() {
        val volume = AnimatedValue(
            keyframes = listOf(Keyframe(1_000_000, 1f), Keyframe(2_000_000, 0.25f), Keyframe(4_000_000, 0.25f), Keyframe(5_000_000, 1.5f)),
        )
        val curved = project.copy(
            tracks = project.tracks.map { track ->
                track.copy(clips = track.clips.map { if (it.id == "m1") it.copy(volume = volume, fadeInUs = 500_000, fadeOutUs = 700_000) else it })
            },
        )
        show("m1", curved)
        open("Curva", "editor-panel-curva")
    }

    @Test
    fun panelEfectos() {
        show("c2")
        open("Efectos", "editor-panel-efectos")
    }
}
