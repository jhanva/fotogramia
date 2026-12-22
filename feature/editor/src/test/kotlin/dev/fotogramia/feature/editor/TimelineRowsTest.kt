package dev.fotogramia.feature.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimelineRowsTest {

    // Texto, superposición, principal, audio.
    private val rows = TimelineRows(listOf(false, false, true, false))

    @Test
    fun `las filas se apilan en orden con la principal mas alta que las demas`() {
        assertThat(rows.top(0)).isEqualTo(40f)
        assertThat(rows.height(0)).isEqualTo(34f)
        assertThat(rows.top(1)).isEqualTo(80f)
        assertThat(rows.top(2)).isEqualTo(120f)
        assertThat(rows.height(2)).isEqualTo(72f)
        assertThat(rows.top(3)).isEqualTo(198f)
        assertThat(rows.center(2)).isEqualTo(156f)
    }

    @Test
    fun `el alto del contenido no depende de donde este la principal`() {
        val mainFirst = TimelineRows(listOf(true, false, false, false))
        val mainLast = TimelineRows(listOf(false, false, false, true))
        assertThat(mainFirst.contentHeightDp).isEqualTo(rows.contentHeightDp)
        assertThat(mainLast.contentHeightDp).isEqualTo(rows.contentHeightDp)
        assertThat(rows.contentHeightDp).isEqualTo(40f + 72f + 3 * 34f + 3 * 6f + 14f)
    }

    @Test
    fun `solo la principal ocupa el alto minimo y conserva la formula anterior con carriles`() {
        assertThat(TimelineRows(listOf(true)).contentHeightDp).isEqualTo(TimelineRows.MIN_HEIGHT_DP)
        assertThat(TimelineRows.heightDp(0)).isEqualTo(136f)
        // Antes: 122 + (34 + 6) * n + 4 dp con la principal arriba.
        assertThat(TimelineRows.heightDp(1)).isEqualTo(166f)
        assertThat(TimelineRows.heightDp(2)).isEqualTo(206f)
        assertThat(TimelineRows.heightDp(5)).isEqualTo(326f)
    }

    @Test
    fun `un toque cae en su fila y la separacion se reparte entre las dos vecinas`() {
        assertThat(rows.indexAt(20f)).isNull()
        assertThat(rows.indexAt(40f)).isEqualTo(0)
        assertThat(rows.indexAt(73f)).isEqualTo(0)
        // Separación entre el texto (termina en 74) y la superposición (empieza en 80).
        assertThat(rows.indexAt(76f)).isEqualTo(0)
        assertThat(rows.indexAt(78f)).isEqualTo(1)
        assertThat(rows.indexAt(150f)).isEqualTo(2)
        assertThat(rows.indexAt(230f)).isEqualTo(3)
        assertThat(rows.indexAt(300f)).isNull()
        assertThat(TimelineRows(emptyList()).indexAt(50f)).isNull()
    }

    @Test
    fun `la unidad convierte dp en pixeles sin cambiar la proporcion`() {
        val px = TimelineRows(listOf(false, true), unit = 2.5f)
        assertThat(px.top(1)).isEqualTo((40f + 34f + 6f) * 2.5f)
        assertThat(px.contentHeight).isEqualTo(px.contentHeightDp * 2.5f)
        assertThat(px.indexAt(px.top(1) + 1f)).isEqualTo(1)
    }

    @Test
    fun `desplazar para mostrar una fila solo si hace falta`() {
        val tall = TimelineRows(List(8) { it == 5 })
        val region = 206f
        val sticky = 30f
        // Todo visible desde arriba: la primera fila no pide desplazar.
        assertThat(TimelineRows.scrollToReveal(tall, 0, 0, region, sticky)).isNull()
        // La principal queda por debajo: se baja lo justo para verla entera.
        val toMain = TimelineRows.scrollToReveal(tall, 5, 0, region, sticky)!!
        assertThat(toMain).isGreaterThan(0)
        assertThat(tall.bottom(5) - toMain).isAtMost(region)
        assertThat(TimelineRows.scrollToReveal(tall, 5, toMain, region, sticky)).isNull()
        // Una fila que quedó tapada por la regla fija sube hasta quedar bajo ella.
        val back = TimelineRows.scrollToReveal(tall, 1, toMain, region, sticky)!!
        assertThat(back).isLessThan(toMain)
        assertThat(tall.top(1) - back).isAtLeast(sticky)
        assertThat(TimelineRows.scrollToReveal(tall, 99, 0, region, sticky)).isNull()
    }
}
