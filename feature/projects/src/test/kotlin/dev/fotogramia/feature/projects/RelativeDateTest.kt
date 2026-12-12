package dev.fotogramia.feature.projects

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RelativeDateTest {

    private val zone = ZoneId.of("America/Bogota")
    private fun ms(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private val now = ms("2026-12-12T10:00")

    @Test
    fun hoyConLaHora() {
        assertThat(RelativeDate.format(ms("2026-12-12T00:05"), now, zone)).isEqualTo("Hoy, 00:05")
    }

    @Test
    fun ayerPorDiaDeCalendarioAunqueSeanMenosDe24Horas() {
        assertThat(RelativeDate.format(ms("2026-12-11T23:50"), now, zone)).isEqualTo("Ayer")
    }

    @Test
    fun diasDeLaUltimaSemana() {
        assertThat(RelativeDate.format(ms("2026-12-09T12:00"), now, zone)).isEqualTo("Hace 3 días")
        assertThat(RelativeDate.format(ms("2026-12-06T12:00"), now, zone)).isEqualTo("Hace 6 días")
    }

    @Test
    fun fechaCortaDespuesDeUnaSemana() {
        assertThat(RelativeDate.format(ms("2025-12-06T00:46"), now, zone)).isEqualTo("6 dic 2025")
    }

    @Test
    fun unaFechaFuturaCuentaComoHoy() {
        assertThat(RelativeDate.format(ms("2026-12-12T18:30"), now, zone)).isEqualTo("Hoy, 18:30")
    }
}
