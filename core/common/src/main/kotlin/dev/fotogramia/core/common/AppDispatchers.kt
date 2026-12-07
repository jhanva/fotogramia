package dev.fotogramia.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.UUID

/** Despachadores inyectables para que las pruebas controlen el tiempo y los hilos. */
class AppDispatchers(
    val io: CoroutineDispatcher = Dispatchers.IO,
    val default: CoroutineDispatcher = Dispatchers.Default,
)

/** Fuente de identificadores; los comandos de edición los reciben ya creados (ADR-0012). */
fun interface IdGenerator {
    fun next(): String
}

/** Identificadores UUID: solo usan letras, dígitos y guiones, válidos como nombre de carpeta. */
object UuidIdGenerator : IdGenerator {
    override fun next(): String = UUID.randomUUID().toString()
}
