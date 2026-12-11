package dev.fotogramia.feature.export

import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.testing.Golden
import dev.fotogramia.engine.export.VideoCodec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regresión visual de la pantalla de export en cada estado (Fase 5, bloque E). */
@RunWith(AndroidJUnit4::class)
class ExportScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

    private val base = ExportUiState(
        summary = ExportSummary("Viaje", 12_000_000, 1080, 1920, 30.0, hasAudio = true),
        codecs = listOf(VideoCodec.H264, VideoCodec.HEVC),
        resolutions = listOf(720, 1080, 1440, 2160),
        shortSide = 1080,
        hdr = HdrOption(blocker = null),
    )

    private fun capture(name: String, state: ExportUiState, otherExportRunning: Boolean = false) {
        rule.setContent {
            FotogramiaRoot {
                ExportScreen(
                    state = state, otherExportRunning = otherExportRunning, onBack = {},
                    onSelectCodec = {}, onSelectResolution = {}, onSelectQuality = {}, onKeepHdr = {},
                    onAudioOnly = {}, onPreset = {}, onStart = {}, onCancel = {}, onShare = {}, onOpen = {}, onDone = {},
                )
            }
        }
        rule.waitForIdle()
        Golden.check(name, rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun opciones() = capture("export-opciones", base)

    @Test
    fun formatoQueNoCoincide() = capture("export-formato", base.copy(preset = ExportPlanning.PRESETS.first { it.aspectWidth > it.aspectHeight }))

    @Test
    fun soloAudio() = capture("export-solo-audio", base.copy(audioOnly = true))

    @Test
    fun otroExportEnCurso() = capture("export-ocupado", base, otherExportRunning = true)

    @Test
    fun exportando() = capture("export-en-curso", base.copy(job = ExportJobState.Running("p", "Viaje", 40)))

    @Test
    fun terminado() = capture(
        "export-terminado",
        base.copy(job = ExportJobState.Succeeded("p", Uri.EMPTY, "fotogramia_1.mp4", 24_000_000, null)),
    )

    @Test
    fun fallido() = capture("export-fallido", base.copy(job = ExportJobState.Failed("p", "Espacio insuficiente")))
}
