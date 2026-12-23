package dev.fotogramia.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.fotogramia.core.designsystem.FotogramiaRoot
import dev.fotogramia.core.media.ThumbnailCache
import dev.fotogramia.core.media.WaveformCache
import dev.fotogramia.feature.editor.PreviewPerformance
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var thumbnails: ThumbnailCache
    @Inject lateinit var waveforms: WaveformCache
    @Inject lateinit var previewPerformance: PreviewPerformance

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FotogramiaRoot { FotogramiaNavHost(thumbnails, waveforms, previewPerformance) }
        }
    }
}
