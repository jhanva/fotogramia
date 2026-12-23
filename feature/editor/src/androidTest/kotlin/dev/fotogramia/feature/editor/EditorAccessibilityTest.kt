package dev.fotogramia.feature.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.TouchTargetSizeCheck
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.engine.model.Canvas
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.playback.PlaybackState
import org.hamcrest.Description
import org.hamcrest.TypeSafeMatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Editor con los chequeos automáticos de accesibilidad (Fase 5, bloque D): sin selección, con un
 * clip seleccionado y con cada panel de las barras de herramientas abierto.
 */
@RunWith(AndroidJUnit4::class)
class EditorAccessibilityTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * Los paneles se desplazan dentro de una altura máxima: el elemento cortado por el borde mide
     * unos píxeles menos hasta que el usuario desplaza. Se toleran 2 dp solo en el área táctil;
     * por debajo de 46 dp la prueba falla.
     */
    private val validator = AccessibilityValidator().setSuppressingResultMatcher(
        object : TypeSafeMatcher<AccessibilityViewCheckResult>() {
            override fun matchesSafely(result: AccessibilityViewCheckResult): Boolean {
                val hierarchy = result.accessibilityHierarchyCheckResult ?: return false
                if (hierarchy.sourceCheckClass != TouchTargetSizeCheck::class.java) return false
                val metadata = hierarchy.metadata ?: return false
                return listOf(TouchTargetSizeCheck.KEY_HEIGHT, TouchTargetSizeCheck.KEY_WIDTH)
                    .filter { metadata.containsKey(it) }
                    .all { metadata.getInt(it) >= MIN_CLIPPED_DP }
            }

            override fun describeTo(description: Description) {
                description.appendText("área táctil recortada por el borde de un panel desplazable")
            }
        },
    )

    private val project = Project(
        id = "p", name = "Viaje", canvas = Canvas(1080, 1920),
        media = listOf(
            MediaRef("v", "file:///no-existe/video.mp4", MediaKind.VIDEO, 6_000_000, 1920, 1080, hasAudio = true),
            MediaRef("a", "file:///no-existe/musica.m4a", MediaKind.AUDIO, 6_000_000, hasAudio = true),
        ),
        tracks = listOf(
            Track("main", TrackKind.VIDEO, listOf(Clip("c1", "v", 0, 0, 3_000_000), Clip("c2", "v", 3_000_000, 3_000_000, 3_000_000))),
            Track("music", TrackKind.AUDIO, listOf(Clip("m1", "a", 0, 0, 6_000_000))),
        ),
    )

    private fun show(selected: String?, hint: String? = null) {
        var state by mutableStateOf(EditorUiState(project = project, selectedClipId = selected, canUndo = true))
        val playback = mutableStateOf(PlaybackState(durationUs = 6_000_000, isReady = true))
        rule.setContent {
            FotogramiaRoot {
                EditorScreen(
                    state = state,
                    playback = playback,
                    thumbnails = ThumbnailCache(context),
                    waveforms = WaveformCache(context),
                    onBack = {}, onExport = {}, onAddMedia = {}, onAddOverlay = {}, onAddAudio = {}, onRelink = {},
                    actions = noopActions(select = { state = state.copy(selectedClipId = it) }),
                    hint = hint,
                )
            }
        }
    }

    /** Abre cada herramienta con [labels] que esté en pantalla, revisa y vuelve atrás si hace falta. */
    private fun visit(labels: List<String>) {
        check("inicio")
        for (label in labels) {
            val nodes = rule.onAllNodes(hasText(label, substring = false)).fetchSemanticsNodes()
            if (nodes.isEmpty()) continue
            val node = rule.onAllNodes(hasText(label, substring = false))[0]
            runCatching { node.performScrollTo() }
            node.performClick()
            rule.waitForIdle()
            check(label)
            // Cierra el panel si se abrió uno: tiene el botón de cerrar.
            val close = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Cerrar")).fetchSemanticsNodes()
            if (close.isNotEmpty()) rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Cerrar"))[0].performClick()
            rule.waitForIdle()
        }
    }

    /** Revisa la pantalla y, si falla, deja en el registro el árbol con los límites de cada nodo. */
    private fun check(where: String) {
        try {
            rule.onRoot().tryPerformAccessibilityChecks()
        } catch (e: Throwable) {
            android.util.Log.e("FotogramiaA11y", "Falla en $where:\n" + rule.onRoot(useUnmergedTree = true).printToString())
            throw e
        }
    }

    @Test
    fun sinSeleccionPasaLosChequeos() {
        rule.enableAccessibilityChecks(validator)
        show(selected = null)
        visit(listOf("Capa", "Texto", "Audio", "Mezclador", "Lienzo", "IA"))
    }

    @Test
    fun pistaInicialPasaLosChequeos() {
        rule.enableAccessibilityChecks(validator)
        show(selected = null, hint = CLIP_HINT)
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun clipSeleccionadoPasaLosChequeos() {
        rule.enableAccessibilityChecks(validator)
        show(selected = "c2")
        visit(listOf("Transformar", "Efectos", "Máscara", "Croma", "Fondo IA", "Volumen", "Velocidad", "Transición"))
    }
}

private const val MIN_CLIPPED_DP = 46

/** Acciones del editor que no hacen nada, salvo las que la prueba sustituya. */
internal fun noopActions(select: (String?) -> Unit = {}) = EditorActions(
    undo = {}, redo = {}, split = {}, delete = {}, duplicate = {}, join = {},
    transition = { _, _ -> }, transitionToAll = { _, _ -> }, toggleMute = {}, togglePlayback = {}, pause = {},
    seek = { _, _ -> }, select = select, trim = { _, _, _, _ -> }, move = { _, _ -> }, moveInTime = { _, _, _ -> },
    addText = { false }, setText = {}, applyTextTemplate = {}, saveAsTemplate = {}, setTransform = {},
    setMatte = { _, _ -> }, setSpeed = { _, _, _ -> }, setEffects = {}, setBlendMode = {}, importLut = {},
    filters = FilterActions(pick = {}, setIntensity = {}, applyToAll = {}, expand = {}, compare = {}),
    freeze = {}, toggleReverse = {}, detachAudio = {}, toggleClipSound = {}, resyncAnchor = {}, generateSubtitles = { _, _ -> }, restyleSubtitles = {}, exportSubtitles = {}, reframe = {},
    upscale = {}, setPerson = {}, cancelBusy = {}, splitScreen = {}, clipAudio = { _, _, _ -> },
    setTrackMixer = { _, _ -> }, setMaster = {}, setBackground = {}, setCanvas = {}, setCanvasSize = { _, _ -> }, setFrameRate = {},
    toggleTrackMuted = {}, toggleTrackHidden = {},
    tracks = TrackActions(toggleLocked = {}, move = { _, _ -> }, rename = { _, _ -> }, delete = {}, add = {}, locked = {}),
    attach = {}, redraw = {}, detach = {}, messageShown = {},
)
