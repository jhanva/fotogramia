package dev.fotogramia.feature.export

import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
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
        h264Resolutions = listOf(720, 1080, 1440, 2160),
    )

    private fun capture(name: String, state: ExportUiState, otherExportRunning: Boolean = false, advanced: Boolean = false, toEnd: Boolean = advanced) {
        rule.setContent {
            FotogramiaRoot {
                ExportScreen(
                    state = state, otherExportRunning = otherExportRunning, onBack = {},
                    onSelectCodec = {}, onSelectResolution = {}, onSelectQuality = {}, onKeepHdr = {},
                    onAudioOnly = {}, onPreset = {}, onStart = {}, onCancel = {}, onRetryCompatible = {}, onShare = {}, onOpen = {}, onDone = {},
                    advancedInitiallyOpen = advanced,
                )
            }
        }
        // Los avanzados y el aviso de otro export quedan abajo: se baja hasta el final para capturarlos.
        if (toEnd) rule.onNodeWithText("Sin marca de agua. Todo se procesa en tu teléfono.").performScrollTo()
        rule.waitForIdle()
        Golden.check(name, rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun opciones() = capture("export-opciones", base)

    @Test
    fun avanzados() = capture("export-avanzado", base, advanced = true)

    @Test
    fun formatoQueNoCoincide() = capture("export-formato", base.copy(preset = ExportPlanning.PRESETS.first { it.aspectWidth > it.aspectHeight }))

    @Test
    fun soloAudio() = capture("export-solo-audio", base.copy(audioOnly = true))

    @Test
    fun otroExportEnCurso() = capture("export-ocupado", base, otherExportRunning = true, toEnd = true)

    @Test
    fun exportando() = capture("export-en-curso", base.copy(job = ExportJobState.Running("p", "Viaje", 40)))

    @Test
    fun terminado() = capture(
        "export-terminado",
        base.copy(job = ExportJobState.Succeeded("p", Uri.EMPTY, "fotogramia_1.mp4", 24_000_000)),
    )

    @Test
    fun fallido() = capture("export-fallido", base.copy(codec = VideoCodec.HEVC, shortSide = 2160, job = ExportJobState.Failed("p", "El codificador no pudo procesar el video")))
}
