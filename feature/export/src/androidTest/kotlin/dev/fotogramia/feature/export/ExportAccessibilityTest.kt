package dev.fotogramia.feature.export

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.engine.export.ExportQuality
import dev.fotogramia.engine.export.VideoCodec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pantalla de export con los chequeos automáticos de accesibilidad (Fase 5, bloque D). */
@RunWith(AndroidJUnit4::class)
class ExportAccessibilityTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun opcionesFormatosYSoloAudioPasanLosChequeos() {
        rule.enableAccessibilityChecks()
        var state by mutableStateOf(
            ExportUiState(
                summary = ExportSummary("Viaje", 12_000_000, 1080, 1920, 30.0, hasAudio = true),
                codecs = listOf(VideoCodec.H264, VideoCodec.HEVC),
                resolutions = listOf(720, 1080, 1440, 2160),
                shortSide = 1080,
                hdr = HdrOption(blocker = null),
            ),
        )
        rule.setContent {
            FotogramiaRoot {
                ExportScreen(
                    state = state, otherExportRunning = false, onBack = {},
                    onSelectCodec = { state = state.copy(codec = it) },
                    onSelectResolution = { state = state.copy(shortSide = it) },
                    onSelectQuality = { state = state.copy(quality = it) },
                    onKeepHdr = { state = state.copy(keepHdr = it) },
                    onAudioOnly = { state = state.copy(audioOnly = it) },
                    onPreset = { state = state.copy(preset = it, quality = ExportQuality.HIGH) },
                    onStart = {}, onCancel = {}, onRetryCompatible = {}, onShare = {}, onOpen = {}, onDone = {},
                )
            }
        }
        rule.onRoot().tryPerformAccessibilityChecks()
        rule.onNodeWithText("Horizontal 1080p").performClick()
        rule.onRoot().tryPerformAccessibilityChecks()
        rule.onNodeWithText("Ajustes avanzados").performClick()
        rule.waitForIdle()
        rule.onRoot().tryPerformAccessibilityChecks()
        rule.onNodeWithText("Solo audio").performClick()
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun exportandoYTerminadoPasanLosChequeos() {
        rule.enableAccessibilityChecks()
        var state by mutableStateOf(
            ExportUiState(
                summary = ExportSummary("Viaje", 12_000_000, 1080, 1920, 30.0, hasAudio = true),
                job = ExportJobState.Running("p", "Viaje", 40),
            ),
        )
        rule.setContent {
            FotogramiaRoot {
                ExportScreen(
                    state = state, otherExportRunning = false, onBack = {},
                    onSelectCodec = {}, onSelectResolution = {}, onSelectQuality = {}, onKeepHdr = {},
                    onAudioOnly = {}, onPreset = {}, onStart = {}, onCancel = {}, onRetryCompatible = {}, onShare = {}, onOpen = {}, onDone = {},
                )
            }
        }
        rule.onRoot().tryPerformAccessibilityChecks()
        state = state.copy(job = ExportJobState.Succeeded("p", android.net.Uri.EMPTY, "fotogramia_1.mp4", 1_000_000, null))
        rule.waitForIdle()
        rule.onRoot().tryPerformAccessibilityChecks()
        state = state.copy(job = ExportJobState.Failed("p", "Espacio insuficiente"))
        rule.waitForIdle()
        rule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun conLetraAlDobleSeLlegaAlBotonDeExportar() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                FotogramiaRoot {
                    ExportScreen(
                        state = ExportUiState(
                            summary = ExportSummary("Viaje", 12_000_000, 1080, 1920, 30.0, hasAudio = true),
                            codecs = listOf(VideoCodec.H264, VideoCodec.HEVC), resolutions = listOf(720, 1080), shortSide = 1080,
                        ),
                        otherExportRunning = false, onBack = {}, onSelectCodec = {}, onSelectResolution = {}, onSelectQuality = {},
                        onKeepHdr = {}, onAudioOnly = {}, onPreset = {}, onStart = {}, onCancel = {}, onRetryCompatible = {}, onShare = {}, onOpen = {}, onDone = {},
                    )
                }
            }
        }
        // La pantalla se desplaza: con letra grande el botón queda abajo pero se alcanza.
        rule.onNodeWithText("Exportar video").performScrollTo().assertIsDisplayed()
    }
}
