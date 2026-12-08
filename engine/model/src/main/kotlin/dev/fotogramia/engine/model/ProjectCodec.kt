package dev.fotogramia.engine.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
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
     * con valor por defecto (ADR-0013), así que basta con cambiar el número.
     */
    private fun migrate(tree: JsonObject, fromVersion: Int): JsonObject {
        var current = tree
        var version = fromVersion
        while (version < Project.CURRENT_SCHEMA_VERSION) {
            current = when (version) {
                1 -> JsonObject(current + ("schemaVersion" to JsonPrimitive(2)))
                else -> error("Falta la migración desde la versión $version")
            }
            version++
        }
        return current
    }
}
