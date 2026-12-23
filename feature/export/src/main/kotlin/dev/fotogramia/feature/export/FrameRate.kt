package dev.fotogramia.feature.export

import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.Project
import java.util.Locale

/**
 * Cuadros por segundo de una exportación, como fracción igual que `Canvas` (29,97 es 30000/1001).
 * Es independiente de la calidad y de la resolución: el export aplica este valor a una copia del
 * proyecto y el original no cambia.
 */
data class FrameRate(val num: Int, val den: Int = 1) {
    init {
        require(num > 0 && den > 0) { "La frecuencia de cuadros debe ser positiva" }
    }

    val value: Double get() = num.toDouble() / den

    val label: String
        get() = String.format(Locale.ROOT, if (value % 1.0 == 0.0) "%.0f" else "%.2f", value)

    companion object {
        /** Frecuencias que se ofrecen además de la del proyecto, de menor a mayor: las mismas que el editor ([FrameRates.PRESETS]). */
        val OPTIONS: List<FrameRate> = FrameRates.PRESETS.map { FrameRate(it) }

        fun of(project: Project): FrameRate = project.canvas.let { reduce(it.frameRateNum, it.frameRateDen) }

        /** Fracción irreducible: 60/2 y 30/1 son la misma frecuencia. */
        fun reduce(num: Int, den: Int): FrameRate {
            tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
            val d = gcd(num, den).coerceAtLeast(1)
            return FrameRate(num / d, den / d)
        }

        /** Las frecuencias que se pueden elegir: las [OPTIONS] salvo la del proyecto (que es la opción por defecto). */
        fun choices(projectRate: FrameRate): List<FrameRate> = OPTIONS.filter { it != projectRate }
    }
}
