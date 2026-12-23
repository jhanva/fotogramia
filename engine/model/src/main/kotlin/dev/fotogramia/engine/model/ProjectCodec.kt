package dev.fotogramia.engine.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class UnsupportedSchemaException(val found: Int) :
    IllegalArgumentException("Versión de esquema no soportada: $found (actual ${Project.CURRENT_SCHEMA_VERSION})")

/**
 * Serialización versionada del documento de proyecto. Los documentos de versiones anteriores
 * pasan por [migrate] antes de decodificarse; los de versiones futuras se rechazan.
 */
object ProjectCodec {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    fun encode(project: Project): String = json.encodeToString(Project.serializer(), project)

    fun decode(text: String): Project {
        val tree = json.parseToJsonElement(text).jsonObject
        val version = tree["schemaVersion"]?.jsonPrimitive?.int ?: 1
        if (version > Project.CURRENT_SCHEMA_VERSION || version < 1) throw UnsupportedSchemaException(version)
        val migrated = migrate(tree, version)
        return json.decodeFromJsonElement(Project.serializer(), migrated)
    }

    /**
     * Punto único de migraciones entre versiones de esquema. De 1 a 2 solo se añadieron campos
     * con valor por defecto (ADR-0013), así que basta con cambiar el número. De 2 a 3 el volumen
     * del clip pasa de número a valor animable (ADR-0018). De 3 a 4 se añade el ancla opcional
     * del clip (ADR-0024), así que también basta con cambiar el número. De 4 a 5 la pista gana
     * nombre y marca de creada a mano (ADR-0027), ambos con valor por defecto. De 5 a 6 el medio
     * gana su frecuencia medida (0 si se desconoce) y el lienzo la marca de modo automático
     * (apagada): ambos con valor por defecto, así que ningún proyecto existente cambia de frecuencia.
     */
    private fun migrate(tree: JsonObject, fromVersion: Int): JsonObject {
        var current = tree
        var version = fromVersion
        while (version < Project.CURRENT_SCHEMA_VERSION) {
            current = when (version) {
                1 -> JsonObject(current + ("schemaVersion" to JsonPrimitive(2)))
                2 -> migrateVolumes(current)
                3 -> JsonObject(current + ("schemaVersion" to JsonPrimitive(4)))
                4 -> JsonObject(current + ("schemaVersion" to JsonPrimitive(5)))
                5 -> JsonObject(current + ("schemaVersion" to JsonPrimitive(6)))
                else -> error("Falta la migración desde la versión $version")
            }
            version++
        }
        return current
    }

    /** `"volume": 0.8` pasa a `"volume": {"constant": 0.8}` en cada clip. */
    private fun migrateVolumes(tree: JsonObject): JsonObject {
        val tracks = tree["tracks"]?.jsonArray ?: JsonArray(emptyList())
        val migratedTracks = JsonArray(
            tracks.map { trackElement ->
                val track = trackElement.jsonObject
                val clips = track["clips"]?.jsonArray ?: return@map track
                JsonObject(
                    track + ("clips" to JsonArray(
                        clips.map { clipElement ->
                            val clip = clipElement.jsonObject
                            val volume = clip["volume"] as? JsonPrimitive ?: return@map clip
                            JsonObject(clip + ("volume" to JsonObject(mapOf("constant" to volume))))
                        },
                    )),
                )
            },
        )
        return JsonObject(tree + ("tracks" to migratedTracks) + ("schemaVersion" to JsonPrimitive(3)))
    }
}
