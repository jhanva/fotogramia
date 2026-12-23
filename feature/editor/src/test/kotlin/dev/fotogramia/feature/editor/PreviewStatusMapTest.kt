package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import dev.fotogramia.feature.editor.PreviewSegmentStatus.INSUFFICIENT
import dev.fotogramia.feature.editor.PreviewSegmentStatus.PROCESSING
import dev.fotogramia.feature.editor.PreviewSegmentStatus.READY
import dev.fotogramia.feature.editor.PreviewSegmentStatus.REALTIME
import org.junit.Assert.assertThrows
import org.junit.Test

class PreviewStatusMapTest {

    private val total = 40_000_000L

    @Test
    fun `sin tramos o sin duracion no hay nada que mostrar`() {
        assertThat(PreviewStatusMap.of(emptyList(), total)).isNull()
        assertThat(PreviewStatusMap.of(listOf(PreviewSegment(0, 1_000_000, READY)), 0)).isNull()
    }

    @Test
    fun `se descartan los tramos vacios o fuera del proyecto y se recortan al final`() {
        val map = PreviewStatusMap.of(
            listOf(
                PreviewSegment(5_000_000, 5_000_000, READY),
                PreviewSegment(9_000_000, 3_000_000, READY),
                PreviewSegment(50_000_000, 60_000_000, REALTIME),
                PreviewSegment(-2_000_000, 4_000_000, PROCESSING),
                PreviewSegment(38_000_000, 45_000_000, INSUFFICIENT),
            ),
            total,
        )!!
        assertThat(map.segments).containsExactly(
            PreviewSegment(0, 4_000_000, PROCESSING),
            PreviewSegment(38_000_000, total, INSUFFICIENT),
        ).inOrder()
    }

    @Test
    fun `los tramos se ordenan por inicio`() {
        val map = PreviewStatusMap.of(
            listOf(PreviewSegment(10_000_000, 20_000_000, REALTIME), PreviewSegment(0, 10_000_000, READY)),
            total,
        )!!
        assertThat(map.segments.map { it.status }).containsExactly(READY, REALTIME).inOrder()
    }

    @Test
    fun `si dos tramos se solapan el que empieza antes conserva el tiempo`() {
        val map = PreviewStatusMap.of(
            listOf(PreviewSegment(0, 12_000_000, READY), PreviewSegment(10_000_000, 20_000_000, PROCESSING)),
            total,
        )!!
        assertThat(map.segments).containsExactly(
            PreviewSegment(0, 12_000_000, READY),
            PreviewSegment(12_000_000, 20_000_000, PROCESSING),
        ).inOrder()
        // Un tramo contenido por otro no aporta tiempo.
        val contained = PreviewStatusMap.of(
            listOf(PreviewSegment(0, 20_000_000, READY), PreviewSegment(5_000_000, 8_000_000, INSUFFICIENT)),
            total,
        )!!
        assertThat(contained.segments).containsExactly(PreviewSegment(0, 20_000_000, READY))
    }

    @Test
    fun `los tramos contiguos del mismo estado se unen y los de otro estado no`() {
        val map = PreviewStatusMap.of(
            listOf(
                PreviewSegment(0, 5_000_000, READY),
                PreviewSegment(5_000_000, 9_000_000, READY),
                PreviewSegment(9_000_000, 12_000_000, REALTIME),
            ),
            total,
        )!!
        assertThat(map.segments).containsExactly(
            PreviewSegment(0, 9_000_000, READY),
            PreviewSegment(9_000_000, 12_000_000, REALTIME),
        ).inOrder()
    }

    @Test
    fun `los totales cuentan solo el tiempo informado y en el orden de la leyenda`() {
        val map = PreviewStatusMap.of(
            listOf(
                PreviewSegment(0, 12_000_000, READY),
                PreviewSegment(12_000_000, 20_000_000, PROCESSING),
                PreviewSegment(25_000_000, 32_000_000, READY),
            ),
            total,
        )!!
        assertThat(map.totals).containsExactly(READY, 19_000_000L, PROCESSING, 8_000_000L).inOrder()
        assertThat(map.statuses).containsExactly(READY, PROCESSING).inOrder()
    }

    @Test
    fun `la lectura nombra los estados presentes y calla los ausentes`() {
        val map = PreviewStatusMap.of(
            listOf(PreviewSegment(0, 12_500_000, READY), PreviewSegment(12_500_000, 20_000_000, INSUFFICIENT)),
            total,
        )!!
        assertThat(map.description).isEqualTo("Vista previa: preparado 12.5 s; rendimiento insuficiente 7.5 s, de 40.0 s de proyecto")
        assertThat(map.description).doesNotContain("procesando")
        assertThat(map.description).doesNotContain("tiempo real")
    }

    @Test
    fun `cada estado tiene su nombre y un trazo propio`() {
        assertThat(PreviewSegmentStatus.entries.map { it.label })
            .containsExactly("Preparado", "Tiempo real", "Rendimiento insuficiente", "Procesando").inOrder()
        // El color no es el unico aviso, pero tampoco se repite entre estados.
        assertThat(PreviewSegmentStatus.entries.map { it.color }.toSet()).hasSize(4)
    }

    @Test
    fun `etiquetas de modo y resolucion`() {
        assertThat(PreviewMode.entries.map { it.label }).containsExactly("Automático", "Rendimiento", "Calidad").inOrder()
        assertThat(PreviewResolution.entries.map { it.label }).containsExactly("Original", "1080p", "720p", "480p").inOrder()
        assertThat(PreviewResolution.ORIGINAL.shortSidePx).isNull()
        assertThat(PreviewResolution.P720.shortSidePx).isEqualTo(720)
    }

    @Test
    fun `la linea de progreso solo trae porcentaje si el motor lo mide`() {
        assertThat(PrerenderState.Running(PrerenderScope.Whole, 0.424f).label()).isEqualTo("Preparando el proyecto 42 %")
        assertThat(PrerenderState.Running(PrerenderScope.Whole, null).label()).isEqualTo("Preparando el proyecto")
        assertThat(PrerenderState.Running(PrerenderScope.Range(3_000_000, 8_500_000), 1.7f).label())
            .isEqualTo("Preparando el tramo 0:03.00 a 0:08.50 100 %")
    }

    @Test
    fun `un tramo de prerender necesita inicio y fin validos`() {
        assertThrows(IllegalArgumentException::class.java) { PrerenderScope.Range(5, 5) }
        assertThrows(IllegalArgumentException::class.java) { PrerenderScope.Range(-1, 5) }
    }

    @Test
    fun `tamano de la cache`() {
        assertThat(formatBytes(0)).isEqualTo("0 B")
        assertThat(formatBytes(1023)).isEqualTo("1023 B")
        assertThat(formatBytes(1536)).isEqualTo("1.5 KB")
        assertThat(formatBytes(13_000_000)).isEqualTo("12.4 MB")
        assertThat(formatBytes(300L * 1024 * 1024)).isEqualTo("300 MB")
        assertThat(formatBytes(1_400_000_000)).isEqualTo("1.3 GB")
        assertThat(formatBytes(-5)).isEqualTo("0 B")
    }
}
