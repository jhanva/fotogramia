package dev.fotogramia.engine.model

/**
 * Filtros de un toque (ADR-0025): recetas de efectos del catálogo con valores fijos. En el
 * proyecto un filtro es un [EffectInstance] con [FilterCatalog.FILTER] como `effectId`, el id de
 * la receta en `resource` y un único parámetro [FilterCatalog.INTENSITY]. Los ids son el valor
 * serializado: no se renombran.
 */
enum class FilterGroup(val label: String) {
    NATURAL("Natural"),
    TEMPERATURE("Temperatura"),
    RETRO("Retro"),
    MONO("Blanco y negro"),
}

/** Un efecto de la receta con sus valores a intensidad completa; lo que no aparece toma el valor por defecto. */
data class FilterStep(val effectId: String, val values: Map<String, Float>)

data class FilterPreset(
    val id: String,
    val name: String,
    val group: FilterGroup,
    val steps: List<FilterStep>,
) {
    /** Instancia del filtro con la intensidad dada. */
    fun instance(intensity: Float = 1f): EffectInstance =
        EffectInstance(FilterCatalog.FILTER, mapOf(FilterCatalog.INTENSITY to AnimatedValue.of(intensity)), id)

    /**
     * Efectos del catálogo equivalentes al filtro con [intensity]. Cada parámetro con valor neutro
     * va de su neutro (intensidad 0) al valor de la receta (intensidad 1); como la relación es
     * lineal, se aplica a la constante y a cada keyframe y las curvas se conservan.
     */
    fun expand(intensity: AnimatedValue): List<EffectInstance> = steps.map { step ->
        val manifest = EffectCatalog.manifest(step.effectId)!!
        EffectInstance(
            step.effectId,
            manifest.params.associate { param ->
                val target = step.values[param.id] ?: param.default
                val neutral = FilterCatalog.neutral(step.effectId, param.id)
                param.id to if (neutral == null) AnimatedValue.of(target) else intensity.lerp(neutral, target)
            },
        )
    }
}

object FilterCatalog {
    const val FILTER = "filter"
    const val INTENSITY = "intensity"

    private fun step(effectId: String, vararg values: Pair<String, Float>) = FilterStep(effectId, values.toMap())
    private fun amount(effectId: String, value: Float) = step(effectId, EffectCatalog.AMOUNT to value)
    private fun vignette(amount: Float, softness: Float) =
        step(EffectCatalog.VIGNETTE, EffectCatalog.AMOUNT to amount, "softness" to softness)

    val all: List<FilterPreset> = listOf(
        FilterPreset(
            "natural", "Natural", FilterGroup.NATURAL,
            listOf(amount(EffectCatalog.CONTRAST, 0.08f), amount(EffectCatalog.SATURATION, 0.1f)),
        ),
        FilterPreset(
            "vivid", "Vivo", FilterGroup.NATURAL,
            listOf(amount(EffectCatalog.CONTRAST, 0.15f), amount(EffectCatalog.SATURATION, 0.45f), amount(EffectCatalog.SHARPEN, 0.3f)),
        ),
        FilterPreset(
            "warm", "Cálido", FilterGroup.TEMPERATURE,
            listOf(amount(EffectCatalog.TEMPERATURE, 0.4f), amount(EffectCatalog.TINT, 0.1f), amount(EffectCatalog.SATURATION, 0.1f)),
        ),
        FilterPreset(
            "cool", "Frío", FilterGroup.TEMPERATURE,
            listOf(amount(EffectCatalog.TEMPERATURE, -0.4f), amount(EffectCatalog.SATURATION, -0.1f), amount(EffectCatalog.BRIGHTNESS, 0.02f)),
        ),
        FilterPreset(
            "sunset", "Atardecer", FilterGroup.TEMPERATURE,
            listOf(
                amount(EffectCatalog.TEMPERATURE, 0.6f), amount(EffectCatalog.TINT, 0.25f), amount(EffectCatalog.CONTRAST, 0.1f),
                amount(EffectCatalog.SATURATION, 0.2f), vignette(0.3f, 0.6f),
            ),
        ),
        FilterPreset(
            "vintage", "Vintage", FilterGroup.RETRO,
            listOf(
                step(EffectCatalog.SEPIA, INTENSITY to 0.45f), amount(EffectCatalog.CONTRAST, -0.15f), amount(EffectCatalog.BRIGHTNESS, 0.04f),
                amount(EffectCatalog.SATURATION, -0.2f), vignette(0.35f, 0.7f), amount(EffectCatalog.GRAIN, 0.12f),
            ),
        ),
        FilterPreset(
            "faded", "Desvaído", FilterGroup.RETRO,
            listOf(amount(EffectCatalog.CONTRAST, -0.3f), amount(EffectCatalog.BRIGHTNESS, 0.06f), amount(EffectCatalog.SATURATION, -0.35f)),
        ),
        FilterPreset(
            "film", "Película", FilterGroup.RETRO,
            listOf(
                amount(EffectCatalog.CONTRAST, 0.2f), amount(EffectCatalog.SATURATION, -0.15f), amount(EffectCatalog.TEMPERATURE, 0.15f),
                vignette(0.25f, 0.6f), amount(EffectCatalog.GRAIN, 0.18f),
            ),
        ),
        FilterPreset(
            "noir", "Noir", FilterGroup.MONO,
            listOf(
                step(EffectCatalog.GRAYSCALE, INTENSITY to 1f), amount(EffectCatalog.CONTRAST, 0.4f), amount(EffectCatalog.EXPOSURE, -0.2f),
                vignette(0.4f, 0.6f),
            ),
        ),
        FilterPreset(
            "silver", "Plata", FilterGroup.MONO,
            listOf(step(EffectCatalog.GRAYSCALE, INTENSITY to 1f), amount(EffectCatalog.CONTRAST, -0.1f), amount(EffectCatalog.BRIGHTNESS, 0.06f)),
        ),
    )

    private val byId = all.associateBy { it.id }

    fun preset(id: String): FilterPreset? = byId[id]

    /**
     * Valor con el que cada parámetro deja la imagen igual; `null` en los parámetros de forma, que
     * no se escalan con la intensidad. Solo estos efectos pueden entrar en una receta.
     */
    fun neutral(effectId: String, paramId: String): Float? = NEUTRAL[effectId]?.get(paramId)

    /** Efectos que una receta puede usar: los que tienen parámetro neutro y un shader propio. */
    val allowedEffects: Set<String> get() = NEUTRAL.keys

    private val NEUTRAL: Map<String, Map<String, Float>> = mapOf(
        EffectCatalog.BRIGHTNESS to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.CONTRAST to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.SATURATION to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.EXPOSURE to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.TEMPERATURE to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.TINT to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.GRAYSCALE to mapOf(EffectCatalog.INTENSITY to 0f),
        EffectCatalog.SEPIA to mapOf(EffectCatalog.INTENSITY to 0f),
        EffectCatalog.VIGNETTE to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.GRAIN to mapOf(EffectCatalog.AMOUNT to 0f),
        EffectCatalog.SHARPEN to mapOf(EffectCatalog.AMOUNT to 0f),
    )
}

val EffectInstance.isFilter: Boolean get() = effectId == FilterCatalog.FILTER

/** Intensidad del filtro; 1 si falta. */
val EffectInstance.filterIntensity: AnimatedValue get() = params[FilterCatalog.INTENSITY] ?: AnimatedValue.of(1f)

/** Filtro del clip, o `null`. */
val Clip.filter: EffectInstance? get() = effects.firstOrNull { it.isFilter }

/**
 * Efectos que se renderizan, en orden: el filtro expandido en su receta y el resto igual. Un
 * filtro con receta desconocida se deja tal cual para que el compilador lo rechace.
 */
val Clip.renderEffects: List<EffectInstance>
    get() = if (effects.none { it.isFilter }) effects else effects.flatMap { effect ->
        val preset = if (effect.isFilter) FilterCatalog.preset(effect.resource) else null
        preset?.expand(effect.filterIntensity) ?: listOf(effect)
    }

/** Lista de efectos con [filter] primero en lugar del filtro que hubiera; `null` lo quita. */
fun List<EffectInstance>.withFilter(filter: EffectInstance?): List<EffectInstance> =
    listOfNotNull(filter) + filterNot { it.isFilter }

/** `neutral + (target - neutral) * this`, en la constante y en cada keyframe. */
private fun AnimatedValue.lerp(neutral: Float, target: Float): AnimatedValue {
    fun at(t: Float) = neutral + (target - neutral) * t
    return AnimatedValue(constant = at(constant), keyframes = keyframes.map { it.copy(value = at(it.value)) })
}
