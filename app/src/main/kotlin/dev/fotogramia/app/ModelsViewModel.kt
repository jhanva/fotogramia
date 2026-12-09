package dev.fotogramia.app

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.engine.ai.ImportResult
import dev.fotogramia.engine.ai.ModelDelivery
import dev.fotogramia.engine.ai.ModelSpec
import dev.fotogramia.engine.ai.ModelState
import dev.fotogramia.engine.ai.ModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

data class ModelRow(val spec: ModelSpec, val state: ModelState, val verifying: Boolean = false)

data class ModelsUiState(
    val rows: List<ModelRow> = emptyList(),
    val importing: String? = null,
    val message: String? = null,
)

/**
 * Gestor de modelos en la UI: muestra cada modelo autorizado, verifica los empaquetados por
 * SHA-256 al abrir la pantalla y permite importar o quitar los opcionales.
 */
@HiltViewModel
class ModelsViewModel @Inject constructor(
    private val store: ModelStore,
    private val dispatchers: AppDispatchers,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ModelsUiState())
    val state: StateFlow<ModelsUiState> = _state

    init {
        viewModelScope.launch {
            val rows = withContext(dispatchers.io) { store.manifest.models.map { ModelRow(it, store.state(it)) } }
            _state.update { it.copy(rows = rows) }
            verifyPending()
        }
    }

    fun import(id: String, uri: Uri) {
        val spec = store.manifest.byId(id)
        viewModelScope.launch {
            _state.update { it.copy(importing = id) }
            val message = withContext(dispatchers.io) {
                try {
                    val result = context.contentResolver.openInputStream(uri)?.use { store.import(spec, it) }
                    when (result) {
                        null -> "No se pudo abrir el archivo"
                        ImportResult.Imported -> "${spec.file} importado y verificado"
                        ImportResult.NotImportable -> "Este modelo no se importa"
                        is ImportResult.WrongSize -> "El archivo no es ${spec.file}: mide ${result.actual} bytes, se esperaban ${result.expected}"
                        is ImportResult.WrongHash -> "El archivo no es el modelo autorizado: su SHA-256 no coincide"
                    }
                } catch (e: IOException) {
                    "No se pudo importar: ${e.message}"
                }
            }
            refresh(spec)
            _state.update { it.copy(importing = null, message = message) }
        }
    }

    fun delete(id: String) {
        val spec = store.manifest.byId(id)
        viewModelScope.launch {
            withContext(dispatchers.io) { store.delete(spec) }
            refresh(spec)
            _state.update { it.copy(message = "${spec.file} quitado") }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private suspend fun verifyPending() {
        // Solo los empaquetados sin verificar: un importable ausente o importado no se verifica aquí.
        val pending = _state.value.rows.filter { row -> row.state.let { it is ModelState.Bundled && it.verified == null } }
        for (row in pending) {
            _state.update { s -> s.copy(rows = s.rows.map { if (it.spec.id == row.spec.id) it.copy(verifying = true) else it }) }
            withContext(dispatchers.io) { store.verifyBundled(row.spec) }
            refresh(row.spec)
        }
    }

    private suspend fun refresh(spec: ModelSpec) {
        val state = withContext(dispatchers.io) { store.state(spec) }
        _state.update { s -> s.copy(rows = s.rows.map { if (it.spec.id == spec.id) ModelRow(spec, state) else it }) }
    }

    companion object {
        fun isImportable(spec: ModelSpec) = spec.delivery == ModelDelivery.IMPORT
    }
}
