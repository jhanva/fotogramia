package dev.fotogramia.core.media

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.engine.model.MediaKind
import org.junit.Test

class MediaFormatsTest {

    @Test
    fun `el tipo MIME decide la clase`() {
        assertThat(MediaFormats.kindOf("video/mp4", "x.jpg")).isEqualTo(MediaKind.VIDEO)
        assertThat(MediaFormats.kindOf("image/heic", null)).isEqualTo(MediaKind.IMAGE)
        assertThat(MediaFormats.kindOf("audio/mpeg", null)).isEqualTo(MediaKind.AUDIO)
    }

    @Test
    fun `sin tipo MIME se usa la extensión`() {
        assertThat(MediaFormats.kindOf(null, "clip.MOV")).isEqualTo(MediaKind.VIDEO)
        assertThat(MediaFormats.kindOf("application/octet-stream", "foto.jpeg")).isEqualTo(MediaKind.IMAGE)
        assertThat(MediaFormats.kindOf(null, "documento.pdf")).isNull()
        assertThat(MediaFormats.kindOf(null, null)).isNull()
    }

    @Test
    fun `la rotación de 90 y 270 grados intercambia las dimensiones`() {
        assertThat(MediaFormats.displaySize(1920, 1080, 90)).isEqualTo(1080 to 1920)
        assertThat(MediaFormats.displaySize(1920, 1080, -90)).isEqualTo(1080 to 1920)
        assertThat(MediaFormats.displaySize(1920, 1080, 180)).isEqualTo(1920 to 1080)
    }

    @Test
    fun `la huella depende del tamaño y del contenido inicial`() {
        val a = MediaFormats.fingerprint(10, byteArrayOf(1, 2, 3))
        assertThat(a).startsWith("v1:10:")
        assertThat(MediaFormats.fingerprint(10, byteArrayOf(1, 2, 3))).isEqualTo(a)
        assertThat(MediaFormats.fingerprint(11, byteArrayOf(1, 2, 3))).isNotEqualTo(a)
        assertThat(MediaFormats.fingerprint(10, byteArrayOf(1, 2, 4))).isNotEqualTo(a)
    }
}
