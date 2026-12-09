package dev.fotogramia.engine.speech

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.fotogramia.core.testing.SyntheticMedia
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** Decodificación a PCM de 16 kHz mono con un tono sintético (ADR-0022). */
@RunWith(AndroidJUnit4::class)
class AudioDecoderTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun decodificaUnTramoA16kHzMono() = runBlocking {
        val file = SyntheticMedia.sineWav(context, "decoder-tone", 3_000_000, amplitude = 0.5)
        val samples = AudioDecoder.decode(context, Uri.fromFile(file), 1_000_000, 2_500_000)!!
        assertThat(samples.size).isWithin(160).of(24_000)
        val rms = sqrt(samples.map { it.toDouble() * it }.average())
        // Una senoide de amplitud 0.5 tiene un valor eficaz de 0.354.
        assertThat(rms).isWithin(0.03).of(0.354)
    }
}
