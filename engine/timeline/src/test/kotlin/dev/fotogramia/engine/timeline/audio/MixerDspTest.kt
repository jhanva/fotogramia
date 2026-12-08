package dev.fotogramia.engine.timeline.audio

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.Compressor
import dev.fotogramia.engine.model.Equalizer
import dev.fotogramia.engine.model.gainToDb
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class MixerDspTest {

    private val rate = 48_000

    private fun sine(hz: Double, frames: Int, amplitude: Float = 0.5f, channels: Int = 1) =
        FloatArray(frames * channels) { i -> amplitude * sin(2 * PI * hz * (i / channels) / rate).toFloat() }

    private fun rms(buffer: FloatArray, from: Int = 0, channels: Int = 1, channel: Int = 0): Float {
        var sum = 0.0
        var n = 0
        var i = from * channels + channel
        while (i < buffer.size) { sum += buffer[i] * buffer[i]; n++; i += channels }
        return sqrt(sum / n).toFloat()
    }

    private fun strip(
        eq: Equalizer = Equalizer.FLAT,
        compressor: Compressor? = null,
        fader: Float = 1f,
        pan: Float = 0f,
        clipGain: (Long) -> Float = { 1f },
        ducking: ((Long) -> Float)? = null,
    ) = StripConfig(clipGain, ducking, eq, compressor, fader, pan)

    private fun run(config: StripConfig, input: FloatArray, channels: Int = 1, firstUs: Long = 0): Pair<FloatArray, Int> {
        val dsp = StripDsp(config, rate, channels)
        val frames = input.size / channels
        val out = FloatArray(frames * dsp.outputChannels)
        dsp.process(input, out, frames, firstUs)
        return out to dsp.outputChannels
    }

    @Test
    fun `los filtros del ecualizador tienen la ganancia pedida en su banda`() {
        assertThat(Biquad.peaking(1000.0, 6.0, 1.0, rate, 1).magnitudeDb(1000.0, rate)).isWithin(0.01).of(6.0)
        assertThat(Biquad.lowShelf(120.0, -9.0, rate, 1).magnitudeDb(20.0, rate)).isWithin(0.3).of(-9.0)
        assertThat(Biquad.lowShelf(120.0, -9.0, rate, 1).magnitudeDb(5000.0, rate)).isWithin(0.1).of(0.0)
        assertThat(Biquad.highShelf(8000.0, 6.0, rate, 1).magnitudeDb(18000.0, rate)).isWithin(0.5).of(6.0)
    }

    @Test
    fun `el ecualizador atenua un tono grave y deja pasar uno agudo`() {
        val eq = Equalizer(lowDb = -12f)
        val low = run(strip(eq = eq), sine(50.0, rate)).first
        val high = run(strip(eq = eq), sine(3000.0, rate)).first
        assertThat(gainToDb(rms(low, rate / 2, 2) / rms(sine(50.0, rate), rate / 2))).isWithin(1f).of(-11.5f)
        assertThat(gainToDb(rms(high, rate / 2, 2) / rms(sine(3000.0, rate), rate / 2))).isWithin(0.3f).of(0f)
    }

    @Test
    fun `el compresor reduce la diferencia de nivel por encima del umbral`() {
        val c = Compressor(thresholdDb = -20f, ratio = 4f, attackMs = 1f, releaseMs = 50f)
        val loud = run(strip(compressor = c), sine(440.0, rate, amplitude = 1f)).first
        val quiet = run(strip(compressor = c), sine(440.0, rate, amplitude = 0.05f)).first
        // El tono fuerte tiene el pico en 0 dBFS, 20 dB sobre el umbral: con relación 4 baja
        // 20 * (1 - 1/4) = 15 dB. El débil (-26 dBFS) queda por debajo del umbral y no cambia.
        val loudDb = gainToDb(rms(loud, rate / 2, 2) / rms(sine(440.0, rate, 1f), rate / 2))
        val quietDb = gainToDb(rms(quiet, rate / 2, 2) / rms(sine(440.0, rate, 0.05f), rate / 2))
        assertThat(quietDb).isWithin(0.2f).of(0f)
        assertThat(loudDb).isWithin(1.5f).of(-15f)
    }

    @Test
    fun `fader, atenuacion y ganancia del clip se multiplican`() {
        val input = FloatArray(4800) { 0.5f }
        val out = run(strip(fader = 0.5f, clipGain = { 0.8f }, ducking = { 0.25f }), input).first
        assertThat(out.last()).isWithin(1e-5f).of(0.5f * 0.5f * 0.8f * 0.25f)
    }

    @Test
    fun `la atenuacion sigue el tiempo de clip`() {
        val input = FloatArray(rate) { 1f }
        // Rampa de 1 a 0 en el primer segundo del clip, empezando en 0,5 s.
        val (out, ch) = run(strip(ducking = { us -> 1f - (us / 1_000_000f) }), input, firstUs = 500_000)
        assertThat(out[0]).isWithin(0.01f).of(0.5f)
        assertThat(out[(rate / 2) * ch]).isWithin(0.01f).of(0f)
    }

    @Test
    fun `el balance apaga el canal opuesto y pasa un mono a estereo`() {
        val (stereo, ch) = run(strip(pan = 1f), sine(440.0, 4800, channels = 2), channels = 2)
        assertThat(ch).isEqualTo(2)
        assertThat(rms(stereo, 0, 2, 0)).isEqualTo(0f)
        assertThat(rms(stereo, 0, 2, 1)).isWithin(1e-3f).of(rms(sine(440.0, 4800)))
        val (mono, monoCh) = run(strip(pan = -0.5f), sine(440.0, 4800))
        assertThat(monoCh).isEqualTo(2)
        assertThat(rms(mono, 0, 2, 0)).isWithin(1e-3f).of(rms(sine(440.0, 4800)))
        assertThat(rms(mono, 0, 2, 1)).isWithin(1e-3f).of(rms(sine(440.0, 4800)) * 0.5f)
    }

    @Test
    fun `el limitador nunca deja pasar picos por encima del techo`() {
        val buffer = sine(100.0, rate, amplitude = 1f, channels = 2).map { it * 2f }.toFloatArray()
        MasterDsp(gainDb = 0f, limiterCeilingDb = -1f, sampleRate = rate, channels = 2).process(buffer, rate)
        val ceiling = 0.8913f
        assertThat(buffer.maxOf { abs(it) }).isAtMost(ceiling + 1e-4f)
        // Una señal por debajo del techo no cambia.
        val soft = sine(100.0, 4800, amplitude = 0.5f)
        val copy = soft.copyOf()
        MasterDsp(0f, -1f, rate, 1).process(soft, 4800)
        assertThat(soft).isEqualTo(copy)
    }
}
