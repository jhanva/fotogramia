package dev.fotogramia.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SafeZoneGuideTest {

    @Test
    fun `Reels deja 14 por ciento arriba, 35 abajo y 6 a cada lado de 1080 x 1920`() {
        val safe = SafeZoneGuide.REELS.safeRect(1080f, 1920f)
        // Cifras de la Meta Ads Guide: 269 px arriba, 672 px abajo y 65 px a cada lado.
        assertThat(safe.top).isWithin(0.5f).of(268.8f)
        assertThat(1920f - safe.bottom).isWithin(0.5f).of(672f)
        assertThat(safe.left).isWithin(0.5f).of(64.8f)
        assertThat(1080f - safe.right).isWithin(0.5f).of(64.8f)
    }

    @Test
    fun `Shorts usa las zonas rojas de YouTube y no reserva el lado izquierdo`() {
        val safe = SafeZoneGuide.SHORTS.safeRect(1000f, 2000f)
        assertThat(safe).isEqualTo(SafeRect(0f, 200f, 900f, 1500f))
    }

    @Test
    fun `TikTok es una referencia no oficial que nunca es menos estricta que Meta ni YouTube`() {
        val tiktok = SafeZoneGuide.TIKTOK
        assertThat(tiktok.official).isFalse()
        listOf(SafeZoneGuide.REELS, SafeZoneGuide.SHORTS).forEach { other ->
            assertThat(tiktok.top).isAtLeast(other.top)
            assertThat(tiktok.bottom).isAtLeast(other.bottom)
            assertThat(tiktok.left).isAtLeast(other.left)
            assertThat(tiktok.right).isAtLeast(other.right)
        }
    }

    @Test
    fun `el control recorre las guías y vuelve a ninguna`() {
        var guide: SafeZoneGuide? = null
        val seen = mutableListOf<SafeZoneGuide?>()
        repeat(SafeZoneGuide.entries.size + 1) {
            guide = SafeZoneGuide.cycle(guide)
            seen += guide
        }
        assertThat(seen).containsExactly(SafeZoneGuide.REELS, SafeZoneGuide.TIKTOK, SafeZoneGuide.SHORTS, null).inOrder()
    }

    @Test
    fun `la línea de márgenes se lee completa`() {
        assertThat(SafeZoneGuide.REELS.marginsLine()).isEqualTo("arriba 14 % · abajo 35 % · izquierda 6 % · derecha 6 %")
    }

    @Test
    fun `el área segura de toda guía tiene tamaño positivo`() {
        SafeZoneGuide.entries.forEach {
            val safe = it.safeRect(1080f, 1920f)
            assertThat(safe.width).isGreaterThan(0f)
            assertThat(safe.height).isGreaterThan(0f)
        }
    }
}
