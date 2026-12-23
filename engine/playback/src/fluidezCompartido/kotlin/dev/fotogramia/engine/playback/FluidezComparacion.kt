package dev.fotogramia.engine.playback

import java.util.Locale

/*
 * Agregación entre ciclos y comparación entre variantes (preview en vivo contra control continuo
 * prerenderizado). Lógica pura. Dos valores se consideran "separados" solo si los rangos mínimo a máximo
 * de sus ciclos no se tocan: no es una prueba estadística, es la exigencia mínima para no atribuir a la
 * variante lo que ya varía de un ciclo a otro.
 */
internal data class FluidezValorAgregado(val media: Double, val minimo: Double, val maximo: Double, val n: Int)

internal data class FluidezDiferencia(
    val clave: String,
    val vivo: FluidezValorAgregado,
    val control: FluidezValorAgregado,
    /** control - vivo. */
    val delta: Double,
    /** Los rangos de los ciclos no se solapan. */
    val separados: Boolean,
    /** Con las dos condiciones anteriores, el control está mejor; `null` si no hay separación. */
    val controlMejor: Boolean?,
) {
    fun linea(): String = String.format(
        Locale.ROOT, "%-24s vivo=%.2f [%.2f a %.2f] control=%.2f [%.2f a %.2f] delta=%+.2f %s",
        clave, vivo.media, vivo.minimo, vivo.maximo, control.media, control.minimo, control.maximo, delta,
        when (controlMejor) {
            true -> "CONTROL MEJOR (rangos separados)"
            false -> "CONTROL PEOR (rangos separados)"
            null -> "sin diferencia fuera de la variación entre ciclos"
        },
    )
}

internal object FluidezComparacion {

    /** Métricas en que un valor mayor es mejor; en el resto, menor es mejor. */
    private val MAYOR_ES_MEJOR = setOf("fps", "velocidadRelativa", "fidelidad.alineadosPct", "fidelidad.lecturasPct")

    /** Las que se comparan por omisión, en el orden en que se informan. */
    val CLAVES = listOf(
        "corte.p95", "corte.p99", "corte.max", "corte.pausas", "resto.p95", "resto.p99", "resto.max", "resto.pausas",
        "restoEstable.p95", "todo.p95", "todo.pausas", "perdidos", "perdidaPct", "colaSinMostrar", "arranqueMs", "retraso.final",
        "retraso.p95", "incrementoMaxCorteMs", "velocidadRelativa", "fps", "sincronia.variacionP95", "fidelidad.alineadosPct",
    )

    /** Qué no dice la comparación; se imprime siempre con ella. */
    val LIMITES = listOf(
        "El control es un solo clip H.264 de 1080p a 30 cuadros ya con la velocidad, los cortes, el audio y (según la variante) los rótulos aplicados: " +
            "no decodifica 4K, no cambia de velocidad, no monta el control de cadencia y no cambia de decodificador en los cortes. Es una cota superior de lo que " +
            "puede ganar un prerender, no una predicción de lo que dará dentro del editor.",
        "El costo de generar el control (tiempo y almacenamiento) se informa aparte y no entra en la comparación; cualquier edición lo invalida y obliga a regenerar el tramo.",
        "La variante de texto horneado no anima rótulos en vivo; la de prerender más texto en vivo aísla lo que cuesta el rótulo sobre una base sin cortes.",
        "Las dos variantes se observan con el mismo muestreador (PixelCopy): el efecto del observador es común pero no se mide, porque en Android 17 SurfaceFlinger no entrega cuadros de la capa.",
        "Los tiempos salen del primer instante en que PixelCopy ve cada cuadro: no resuelven menos que el hueco entre lecturas (resolución p90 en el informe); diferencias menores no se interpretan.",
        "Un dispositivo y una versión de Android, con pocos ciclos: los rangos entre ciclos son la única medida de variación. Con menos de 3 ciclos no se concluye.",
        "La sincronía del preview es la posición del motor frente al contenido visible (el reloj de audio cuando hay audio): no incluye la latencia de la salida de sonido (altavoz o Bluetooth).",
        "La sincronía audio/video sobre archivo valida el contenedor del prerender, no la reproducción en el teléfono.",
    )

    fun agregar(medidas: List<FluidezMedicion>): Map<String, FluidezValorAgregado> = agregarEscalares(medidas.map { it.escalares() })

    fun agregarEscalares(corridas: List<Map<String, Double>>): Map<String, FluidezValorAgregado> {
        val claves = corridas.flatMapTo(LinkedHashSet()) { it.keys }
        return claves.associateWith { clave ->
            val valores = corridas.mapNotNull { it[clave] }
            FluidezValorAgregado(valores.average(), valores.min(), valores.max(), valores.size)
        }
    }

    fun comparar(
        vivo: Map<String, FluidezValorAgregado>,
        control: Map<String, FluidezValorAgregado>,
        claves: List<String> = CLAVES,
    ): List<FluidezDiferencia> = claves.mapNotNull { clave ->
        val v = vivo[clave] ?: return@mapNotNull null
        val c = control[clave] ?: return@mapNotNull null
        val separados = c.maximo < v.minimo || c.minimo > v.maximo
        val menorEsMejor = clave !in MAYOR_ES_MEJOR
        val controlMenor = c.media < v.media
        FluidezDiferencia(clave, v, c, c.media - v.media, separados, if (separados) controlMenor == menorEsMejor else null)
    }
}
