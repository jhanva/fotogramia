package dev.fotogramia.engine.model

/**
 * Tabla de color 3D en formato `.cube` (Adobe/Resolve, ADR-0017). [data] guarda los valores RGB
 * normalizados a [0, 1] con el rojo variando más rápido, como el archivo: el índice de la entrada
 * (r, g, b) es `r + g * size + b * size * size`.
 */
class CubeLut(val size: Int, val data: FloatArray, val title: String = "") {

    init {
        require(size in MIN_SIZE..MAX_SIZE) { "Tamaño de LUT fuera de rango: $size" }
        require(data.size == size * size * size * 3) { "La LUT no tiene ${size * size * size} entradas" }
    }

    /** Color de la entrada (r, g, b) de la rejilla. */
    fun entry(r: Int, g: Int, b: Int): FloatArray {
        val i = (r + g * size + b * size * size) * 3
        return floatArrayOf(data[i], data[i + 1], data[i + 2])
    }

    /** Aplica la tabla a un color en [0, 1] con interpolación trilineal, igual que el shader. */
    fun apply(r: Float, g: Float, b: Float): FloatArray {
        val max = size - 1
        fun axis(v: Float): Triple<Int, Int, Float> {
            val p = v.coerceIn(0f, 1f) * max
            val lo = p.toInt().coerceAtMost(max - 1)
            return Triple(lo, lo + 1, p - lo)
        }
        val (r0, r1, fr) = axis(r)
        val (g0, g1, fg) = axis(g)
        val (b0, b1, fb) = axis(b)
        val out = FloatArray(3)
        for (c in 0..2) {
            fun v(ri: Int, gi: Int, bi: Int) = data[(ri + gi * size + bi * size * size) * 3 + c]
            val c00 = v(r0, g0, b0) + (v(r1, g0, b0) - v(r0, g0, b0)) * fr
            val c10 = v(r0, g1, b0) + (v(r1, g1, b0) - v(r0, g1, b0)) * fr
            val c01 = v(r0, g0, b1) + (v(r1, g0, b1) - v(r0, g0, b1)) * fr
            val c11 = v(r0, g1, b1) + (v(r1, g1, b1) - v(r0, g1, b1)) * fr
            val c0 = c00 + (c10 - c00) * fg
            val c1 = c01 + (c11 - c01) * fg
            out[c] = c0 + (c1 - c0) * fb
        }
        return out
    }

    companion object {
        const val MIN_SIZE = 2
        const val MAX_SIZE = 65
        private const val MAX_VALUES = MAX_SIZE * MAX_SIZE * MAX_SIZE * 3

        /**
         * Lee el texto de un `.cube` 3D. Admite `TITLE`, `LUT_3D_SIZE`, `DOMAIN_MIN` y `DOMAIN_MAX`
         * (los valores se normalizan a ese dominio) y comentarios con `#`. Las tablas 1D no se
         * admiten.
         */
        fun parse(text: String): CubeLut {
            var size = 0
            var title = ""
            var domainMin = floatArrayOf(0f, 0f, 0f)
            var domainMax = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>()
            for ((index, raw) in text.lineSequence().withIndex()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(Regex("\\s+"))
                when (parts[0].uppercase()) {
                    "TITLE" -> title = line.substringAfter(parts[0]).trim().trim('"')
                    "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull() ?: throw CubeLutException("Tamaño inválido en la línea ${index + 1}")
                    "LUT_1D_SIZE" -> throw CubeLutException("Las LUT 1D no se admiten")
                    "DOMAIN_MIN" -> domainMin = triple(parts, index)
                    "DOMAIN_MAX" -> domainMax = triple(parts, index)
                    "LUT_3D_INPUT_RANGE", "LUT_1D_INPUT_RANGE" -> Unit
                    else -> {
                        if (parts.size != 3) throw CubeLutException("Línea ${index + 1} inesperada")
                        if (values.size >= MAX_VALUES) throw CubeLutException("La tabla tiene más entradas de las admitidas")
                        for (c in 0..2) {
                            val value = parts[c].toFloatOrNull()?.takeIf { it.isFinite() } ?: throw CubeLutException("Número inválido en la línea ${index + 1}")
                            values += (value - domainMin[c]) / (domainMax[c] - domainMin[c])
                        }
                    }
                }
            }
            if ((0..2).any { domainMax[it] <= domainMin[it] }) throw CubeLutException("El dominio de la tabla está vacío")
            if (size !in MIN_SIZE..MAX_SIZE) throw CubeLutException("Falta LUT_3D_SIZE o está fuera de rango ($MIN_SIZE a $MAX_SIZE)")
            if (values.size != size * size * size * 3) {
                throw CubeLutException("Se esperaban ${size * size * size} entradas y hay ${values.size / 3}")
            }
            return CubeLut(size, FloatArray(values.size) { values[it].coerceIn(0f, 1f) }, title)
        }

        private fun triple(parts: List<String>, index: Int): FloatArray {
            if (parts.size != 4) throw CubeLutException("Dominio inválido en la línea ${index + 1}")
            return FloatArray(3) { parts[it + 1].toFloatOrNull()?.takeIf { v -> v.isFinite() } ?: throw CubeLutException("Dominio inválido en la línea ${index + 1}") }
        }
    }
}

class CubeLutException(message: String) : IllegalArgumentException(message)
