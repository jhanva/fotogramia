package dev.fotogramia.engine.model

/**
 * Manifiestos del catálogo de efectos (ADR-0005, ADR-0017). Cada efecto declara sus parámetros
 * con rango, valor neutro y si se anima; el shader del mismo [EffectManifest.id] vive en
 * `engine:rendering` y recibe cada parámetro como uniform `u_<id>`. Los identificadores son el
 * valor serializado: no se renombran.
 */
data class EffectParam(
    val id: String,
    val label: String,
    val min: Float,
    val max: Float,
    /** Valor con el que el efecto no cambia la imagen, o el inicial si no lo hay. */
    val default: Float,
    val animatable: Boolean = true,
    /** Unidad que muestra la UI junto al valor. */
    val unit: EffectUnit = EffectUnit.PERCENT,
) {
    init {
        require(min < max && default in min..max) { "Rango inválido en el parámetro $id" }
    }
}

enum class EffectUnit { PERCENT, STOPS, PIXELS, LEVELS }

enum class EffectCategory(val label: String) {
    COLOR("Color"),
    STYLE("Estilo"),
    LUT("LUT"),
}

data class EffectManifest(
    val id: String,
    val name: String,
    val category: EffectCategory,
    val params: List<EffectParam>,
) {
    fun param(id: String): EffectParam? = params.firstOrNull { it.id == id }

    /** Instancia nueva con cada parámetro en su valor por defecto. */
    fun instance(resource: String = ""): EffectInstance =
        EffectInstance(id, params.associate { it.id to AnimatedValue.of(it.default) }, resource)
}

object EffectCatalog {
    const val BRIGHTNESS = "brightness"
    const val CONTRAST = "contrast"
    const val SATURATION = "saturation"
    const val EXPOSURE = "exposure"
    const val TEMPERATURE = "temperature"
    const val TINT = "tint"
    const val GRAYSCALE = "grayscale"
    const val SEPIA = "sepia"
    const val INVERT = "invert"
    const val VIGNETTE = "vignette"
    const val PIXELATE = "pixelate"
    const val GRAIN = "grain"
    const val CHROMATIC = "chromatic"
    const val SHARPEN = "sharpen"
    const val POSTERIZE = "posterize"
    const val BLUR = "blur"
    const val LUT = "lut"

    const val AMOUNT = "amount"
    const val INTENSITY = "intensity"

    private fun amount(label: String = "Cantidad", default: Float = 0f) = EffectParam(AMOUNT, label, -1f, 1f, default)
    private fun intensity(default: Float = 1f) = EffectParam(INTENSITY, "Intensidad", 0f, 1f, default)

    val all: List<EffectManifest> = listOf(
        EffectManifest(BRIGHTNESS, "Brillo", EffectCategory.COLOR, listOf(amount())),
        EffectManifest(CONTRAST, "Contraste", EffectCategory.COLOR, listOf(amount())),
        EffectManifest(SATURATION, "Saturación", EffectCategory.COLOR, listOf(amount())),
        EffectManifest(
            EXPOSURE, "Exposición", EffectCategory.COLOR,
            listOf(EffectParam(AMOUNT, "Pasos", -2f, 2f, 0f, unit = EffectUnit.STOPS)),
        ),
        EffectManifest(TEMPERATURE, "Temperatura", EffectCategory.COLOR, listOf(amount())),
        EffectManifest(TINT, "Tinte", EffectCategory.COLOR, listOf(amount())),
        EffectManifest(GRAYSCALE, "Blanco y negro", EffectCategory.COLOR, listOf(intensity())),
        EffectManifest(SEPIA, "Sepia", EffectCategory.COLOR, listOf(intensity())),
        EffectManifest(INVERT, "Invertir", EffectCategory.COLOR, listOf(intensity())),
        EffectManifest(
            VIGNETTE, "Viñeta", EffectCategory.STYLE,
            listOf(EffectParam(AMOUNT, "Cantidad", 0f, 1f, 0.5f), EffectParam("softness", "Suavidad", 0.05f, 1f, 0.5f)),
        ),
        EffectManifest(
            PIXELATE, "Pixelado", EffectCategory.STYLE,
            listOf(EffectParam("size", "Tamaño", 1f, 64f, 12f, unit = EffectUnit.PIXELS)),
        ),
        EffectManifest(GRAIN, "Grano", EffectCategory.STYLE, listOf(EffectParam(AMOUNT, "Cantidad", 0f, 1f, 0.3f))),
        EffectManifest(
            CHROMATIC, "Aberración cromática", EffectCategory.STYLE,
            listOf(EffectParam(AMOUNT, "Desplazamiento", 0f, 20f, 4f, unit = EffectUnit.PIXELS)),
        ),
        EffectManifest(SHARPEN, "Nitidez", EffectCategory.STYLE, listOf(EffectParam(AMOUNT, "Cantidad", 0f, 2f, 0.5f))),
        EffectManifest(
            POSTERIZE, "Posterizar", EffectCategory.STYLE,
            listOf(EffectParam("levels", "Niveles", 2f, 16f, 5f, unit = EffectUnit.LEVELS)),
        ),
        // Desenfoque de Media3 (GaussianBlur): radio fijo por clip, sin keyframes.
        EffectManifest(
            BLUR, "Desenfoque", EffectCategory.STYLE,
            listOf(EffectParam("sigma", "Radio", 1f, 30f, 6f, animatable = false, unit = EffectUnit.PIXELS)),
        ),
        // Tabla .cube importada; `EffectInstance.resource` es su URI.
        EffectManifest(LUT, "LUT", EffectCategory.LUT, listOf(intensity())),
    )

    private val byId = all.associateBy { it.id }

    fun manifest(id: String): EffectManifest? = byId[id]
}

/**
 * Modo de fusión de una capa de imagen con lo que tiene debajo (ADR-0017). Media3 1.11.1 solo
 * mezcla por opacidad entre secuencias, así que los videos usan siempre [NORMAL]. Los nombres son
 * el valor serializado: no se renombran.
 */
@kotlinx.serialization.Serializable
enum class BlendMode(val label: String) {
    NORMAL("Normal"),
    MULTIPLY("Multiplicar"),
    SCREEN("Trama"),
    OVERLAY("Superponer"),
    SOFT_LIGHT("Luz suave"),
    DARKEN("Oscurecer"),
    LIGHTEN("Aclarar"),
    ADD("Sumar"),
    DIFFERENCE("Diferencia"),
    ;

    /** Mezcla de un canal: [base] es lo de debajo y [top] la capa, ambos en [0, 1]; igual que el shader. */
    fun blend(base: Float, top: Float): Float = when (this) {
        NORMAL -> top
        MULTIPLY -> base * top
        SCREEN -> 1f - (1f - base) * (1f - top)
        OVERLAY -> if (base < 0.5f) 2f * base * top else 1f - 2f * (1f - base) * (1f - top)
        SOFT_LIGHT -> if (top <= 0.5f) {
            base - (1f - 2f * top) * base * (1f - base)
        } else {
            val d = if (base <= 0.25f) ((16f * base - 12f) * base + 4f) * base else kotlin.math.sqrt(base)
            base + (2f * top - 1f) * (d - base)
        }
        DARKEN -> minOf(base, top)
        LIGHTEN -> maxOf(base, top)
        ADD -> minOf(base + top, 1f)
        DIFFERENCE -> kotlin.math.abs(base - top)
    }
}
