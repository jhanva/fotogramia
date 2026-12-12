package dev.fotogramia.feature.projects

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShortResolutionTest {

    @Test
    fun losLienzosHabitualesSeNombranPorSuLadoCorto() {
        assertThat(shortResolution(1080, 1920)).isEqualTo("1080p")
        assertThat(shortResolution(3840, 2160)).isEqualTo("2160p")
        assertThat(shortResolution(1080, 1080)).isEqualTo("1080p")
    }

    @Test
    fun losTamanosLibresSeMuestranCompletos() {
        assertThat(shortResolution(1000, 1500)).isEqualTo("1000×1500")
    }
}
