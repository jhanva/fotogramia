package dev.fotogramia.engine.speech

/** Palabra transcrita con tiempos relativos al inicio del audio. */
data class WhisperWord(val startMs: Long, val endMs: Long, val text: String)

/**
 * Junta los tokens de un segmento de whisper en palabras (ADR-0022). Un token que empieza con
 * espacio abre palabra; la puntuación se pega a la anterior. Los bytes se juntan antes de
 * decodificar porque un carácter UTF-8 puede venir partido entre dos tokens.
 */
internal object WordAssembler {

    /**
     * [tokenBytes] son los bytes de cada token y [tokenTimes] su inicio y fin intercalados (ms, en
     * la escala de whisper). Los tiempos se reparten en proporción dentro de [segmentStartMs] y
     * [segmentEndMs]: con VAD whisper solo traslada al audio original los tiempos del segmento.
     */
    fun assemble(tokenBytes: List<ByteArray>, tokenTimes: LongArray, segmentStartMs: Long, segmentEndMs: Long): List<WhisperWord> {
        require(tokenTimes.size == tokenBytes.size * 2) { "Cada token necesita inicio y fin" }
        if (tokenBytes.isEmpty()) return emptyList()
        data class Raw(var bytes: ByteArray, val start: Long, var end: Long)
        val raws = mutableListOf<Raw>()
        tokenBytes.forEachIndexed { i, bytes ->
            if (bytes.isEmpty()) return@forEachIndexed
            val start = tokenTimes[i * 2]
            val end = tokenTimes[i * 2 + 1]
            val opensWord = bytes[0] == ' '.code.toByte()
            val last = raws.lastOrNull()
            if (last == null || opensWord) {
                raws += Raw(bytes, start, end)
            } else {
                last.bytes += bytes
                last.end = maxOf(last.end, end)
            }
        }
        val first = raws.minOf { it.start }
        val last = raws.maxOf { it.end }
        val span = (last - first).coerceAtLeast(1)
        val target = (segmentEndMs - segmentStartMs).coerceAtLeast(0)
        fun map(t: Long): Long = segmentStartMs + (t - first) * target / span
        return raws.mapNotNull { raw ->
            val text = raw.bytes.decodeToString().trim()
            if (text.isEmpty()) null else WhisperWord(map(raw.start), map(raw.end).coerceAtLeast(map(raw.start)), text)
        }
    }

    /** Separa los tokens que whisper_jni devuelve unidos con un byte cero tras cada uno. */
    fun split(joined: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var from = 0
        for (i in joined.indices) {
            if (joined[i] == 0.toByte()) {
                result += joined.copyOfRange(from, i)
                from = i + 1
            }
        }
        return result
    }
}
