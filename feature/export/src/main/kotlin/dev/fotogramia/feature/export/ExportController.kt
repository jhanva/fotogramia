package dev.fotogramia.feature.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportFailedException
import dev.fotogramia.engine.export.ExportSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ExportJobState {
    data object Idle : ExportJobState
    data class Running(val projectId: String, val projectName: String, val progress: Int) : ExportJobState
    data class Succeeded(
        val projectId: String,
        val uri: Uri,
        val displayName: String,
        val sizeBytes: Long,
        val encoderName: String?,
    ) : ExportJobState
    data class Failed(val projectId: String, val message: String) : ExportJobState
    data class Cancelled(val projectId: String) : ExportJobState
}

/**
 * Exportación única en curso de toda la app. Vive mientras viva el proceso; [ExportService] la
 * mantiene en primer plano y muestra su progreso. El resultado se guarda en la galería con
 * MediaStore, sin pedir permisos de almacenamiento.
 */
@Singleton
class ExportController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: ProjectStore,
    private val engine: ExportEngine,
    private val dispatchers: AppDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<ExportJobState>(ExportJobState.Idle)
    val state: StateFlow<ExportJobState> = _state.asStateFlow()
    private var job: Job? = null

    val isRunning: Boolean get() = _state.value is ExportJobState.Running

    /** Inicia la exportación; devuelve `false` si ya hay otra en curso. */
    fun start(projectId: String, settings: ExportSettings): Boolean {
        if (isRunning) return false
        _state.value = ExportJobState.Running(projectId, "", 0)
        ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java))
        job = scope.launch { run(projectId, settings) }
        return true
    }

    fun cancel() {
        job?.cancel()
    }

    /** La UI ya mostró el resultado: se vuelve al estado inicial. */
    fun acknowledge() {
        if (!isRunning) _state.value = ExportJobState.Idle
    }

    private suspend fun run(projectId: String, settings: ExportSettings) {
        val temp = File(context.cacheDir, "exports/$projectId.mp4")
        try {
            val project = withContext(dispatchers.io) { store.load(projectId).project }
            _state.value = ExportJobState.Running(projectId, project.name, 0)
            val canvas = project.canvas
            val estimate = ExportPlanning.estimatedBytes(
                project.durationUs, canvas.width, canvas.height, canvas.frameRateNum.toDouble() / canvas.frameRateDen, settings,
            )
            val required = ExportPlanning.requiredBytes(estimate)
            val available = withContext(dispatchers.io) { allocatableBytes() }
            if (available in 0 until required) {
                _state.value = ExportJobState.Failed(
                    projectId,
                    "Espacio insuficiente: se necesitan unos ${ExportPlanning.formatBytes(required)} y hay ${ExportPlanning.formatBytes(available)} libres",
                )
                return
            }
            withContext(dispatchers.io) { temp.parentFile?.mkdirs() }
            val outcome = engine.export(project, temp, settings) { progress ->
                _state.value = ExportJobState.Running(projectId, project.name, progress)
            }
            val name = ExportPlanning.displayName(LocalDateTime.now())
            val uri = withContext(dispatchers.io) { saveToGallery(temp, name) }
            _state.value = ExportJobState.Succeeded(projectId, uri, name, outcome.fileSizeBytes, outcome.videoEncoderName)
        } catch (e: CancellationException) {
            _state.value = ExportJobState.Cancelled(projectId)
        } catch (e: ExportFailedException) {
            _state.value = ExportJobState.Failed(projectId, e.message ?: "La exportación falló")
        } catch (e: IOException) {
            _state.value = ExportJobState.Failed(projectId, "No se pudo guardar el video en la galería")
        } catch (e: Exception) {
            _state.value = ExportJobState.Failed(projectId, "No se pudo exportar el proyecto")
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + dispatchers.io) { temp.delete() }
        }
    }

    /** Bytes asignables en el volumen principal, o -1 si no se pueden consultar. */
    private fun allocatableBytes(): Long = try {
        val storage = context.getSystemService(StorageManager::class.java)
        storage.getAllocatableBytes(StorageManager.UUID_DEFAULT)
    } catch (e: IOException) {
        -1L
    }

    private fun saveToGallery(source: File, displayName: String): Uri {
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, ExportPlanning.RELATIVE_DIRECTORY)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore rechazó el archivo")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("No se pudo abrir el destino")
            output.use { out -> source.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
