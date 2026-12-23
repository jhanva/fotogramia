package dev.fotogramia.engine.playback.proxy

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/** Cuadros clave cada [gopUs] y un medio de [durationUs]. */
internal class FixedGopSync(private val gopUs: Long = 2_000_000, private val durationUs: Long = 60_000_000) : SyncPoints {
    override fun previousSyncUs(timeUs: Long): Long? = if (timeUs < 0) null else (timeUs / gopUs) * gopUs

    override fun nextSyncUs(timeUs: Long): Long? {
        val next = ((timeUs + gopUs - 1) / gopUs) * gopUs
        return next.takeIf { it <= durationUs }
    }
}

class ProxyGeometryTest {

    @Test
    fun horizontalConservaLaProporcionConLadoCortoExacto() {
        assertThat(ProxyGeometry.target(3840, 2160, 720)).isEqualTo(ProxySize(1280, 720))
        assertThat(ProxyGeometry.target(3840, 2160, 480)).isEqualTo(ProxySize(854, 480))
        assertThat(ProxyGeometry.target(3840, 2160, 1080)).isEqualTo(ProxySize(1920, 1080))
    }

    @Test
    fun verticalYaGiradoSigueVertical() {
        // Un video grabado en vertical con rotación 90 se ve de 2160 x 3840: el proxy debe verse vertical.
        assertThat(ProxyGeometry.target(2160, 3840, 720)).isEqualTo(ProxySize(720, 1280))
    }

    @Test
    fun cuadradoYRarosSalenPares() {
        assertThat(ProxyGeometry.target(2000, 2000, 480)).isEqualTo(ProxySize(480, 480))
        val size = ProxyGeometry.target(2161, 1217, 480)!!
        assertThat(size.width % 2).isEqualTo(0)
        assertThat(size.height).isEqualTo(480)
    }

    @Test
    fun noHayProxySiNoHayNadaQueReducir() {
        assertThat(ProxyGeometry.target(1280, 720, 720)).isNull()
        assertThat(ProxyGeometry.target(1920, 1080, 1080)).isNull()
        assertThat(ProxyGeometry.target(640, 360, 720)).isNull()
        assertThat(ProxyGeometry.target(0, 0, 720)).isNull()
    }

    @Test
    fun unTamanoGiradoNoCoincide() {
        assertThat(ProxyGeometry.matches(ProxySize(720, 1280), ProxySize(1280, 720))).isFalse()
        assertThat(ProxyGeometry.matches(ProxySize(1280, 718), ProxySize(1280, 720))).isTrue()
    }

    @Test
    fun soloSeAceptanLosTresPerfiles() {
        ProxyProfile.SUPPORTED_SHORT_SIDES.forEach { ProxyProfile(it) }
        assertThrows(IllegalArgumentException::class.java) { ProxyProfile(540) }
    }

    @Test
    fun laTasaDeBitsSubeConElTamanoYEstaAcotada() {
        val p480 = ProxyProfile(480).bitrate(ProxySize(854, 480), 30.0)
        val p1080 = ProxyProfile(1080).bitrate(ProxySize(1920, 1080), 30.0)
        assertThat(p1080).isGreaterThan(p480)
        assertThat(ProxyProfile(1080).bitrate(ProxySize(1920, 1080), 1000.0)).isAtMost(16_000_000)
        assertThat(ProxyProfile(480).bitrate(ProxySize(854, 480), 0.0)).isAtLeast(1_500_000)
    }
}

class ProxyPlannerTest {

    private val config = ProxyConfig(marginUs = 1_000_000, mergeGapUs = 2_000_000)
    private val sync = FixedGopSync()
    private val duration = 60_000_000L

    private fun plan(vararg used: Pair<Number, Number>): List<ProxyUnit> =
        ProxyPlanner.plan(used.map { ProxyRange(it.first.toLong(), it.second.toLong()) }, sync, duration, config)

    @Test
    fun unRangoSeAmpliaConMargenYSeAjustaACuadrosClave() {
        val units = plan(10_000_000 to 15_000_000)
        assertThat(units).hasSize(1)
        // 10 s - 1 s margen = 9 s -> clave anterior 8 s; 15 s + 1 s = 16 s -> clave siguiente 16 s.
        assertThat(units.single().planned).isEqualTo(ProxyRange(8_000_000, 16_000_000))
        assertThat(units.single().core).isEqualTo(ProxyRange(10_000_000, 15_000_000))
    }

    @Test
    fun elProxyEmpiezaSiempreEnUnCuadroClaveNoPosteriorAlUso() {
        val unit = plan(10_500_000 to 12_300_000).single()
        assertThat(unit.planned.startUs % 2_000_000).isEqualTo(0)
        assertThat(unit.planned.startUs).isAtMost(10_500_000 - config.marginUs)
        assertThat(unit.planned.endUs).isAtLeast(12_300_000 + config.marginUs)
    }

    @Test
    fun rangosCercanosSeFundenYLejanosNo() {
        val near = plan(10_000_000 to 12_000_000, 14_000_000 to 16_000_000)
        assertThat(near).hasSize(1)
        assertThat(near.single().core).isEqualTo(ProxyRange(10_000_000, 16_000_000))

        val far = plan(5_000_000 to 6_000_000, 40_000_000 to 41_000_000)
        assertThat(far).hasSize(2)
        assertThat(far[0].planned.endUs).isLessThan(far[1].planned.startUs)
    }

    @Test
    fun rangosSolapadosEnOtroOrdenTambienSeFunden() {
        val units = plan(20_000_000 to 25_000_000, 10_000_000 to 22_000_000)
        assertThat(units).hasSize(1)
        assertThat(units.single().core).isEqualTo(ProxyRange(10_000_000, 25_000_000))
    }

    @Test
    fun unUsoCercaDelInicioYDelFinNoSalenDelMedio() {
        val head = plan(0 to 500_000).single()
        assertThat(head.planned.startUs).isEqualTo(0)
        val tail = plan(59_000_000 to 60_000_000).single()
        assertThat(tail.planned.endUs).isEqualTo(duration)
    }

    @Test
    fun sinCuadrosClaveSeUsaElMedioHastaElLimite() {
        val none = object : SyncPoints {
            override fun previousSyncUs(timeUs: Long): Long? = null
            override fun nextSyncUs(timeUs: Long): Long? = null
        }
        val unit = ProxyPlanner.plan(listOf(ProxyRange(10_000_000, 12_000_000)), none, duration, config).single()
        assertThat(unit.planned).isEqualTo(ProxyRange(0, duration))
    }

    @Test
    fun siLoPlanificadoCubreCasiTodoSeHaceUnProxyDelMedioEntero() {
        val units = plan(1_000_000 to 20_000_000, 24_000_000 to 58_000_000)
        assertThat(units).hasSize(1)
        assertThat(units.single().planned).isEqualTo(ProxyRange(0, duration))
        assertThat(units.single().core).isEqualTo(ProxyRange(1_000_000, 58_000_000))
    }

    @Test
    fun sinUsosNoHayNada() {
        assertThat(plan()).isEmpty()
        assertThat(ProxyPlanner.plan(listOf(ProxyRange(1, 2)), sync, 0, config)).isEmpty()
    }

    @Test
    fun elRangoPlanificadoSiempreContieneLoQueUsanLosClips() {
        val used: List<Pair<Number, Number>> = listOf(3_300_000L to 7_100_000L, 9_900_000L to 10_100_000L, 33_333_333L to 41_000_001L)
        for (unit in plan(*used.toTypedArray())) {
            assertThat(unit.core in unit.planned).isTrue()
        }
        val all = plan(*used.toTypedArray())
        for ((s, e) in used) assertThat(all.any { ProxyRange(s.toLong(), e.toLong()) in it.planned }).isTrue()
    }
}
