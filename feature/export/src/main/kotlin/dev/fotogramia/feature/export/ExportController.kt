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
import dev.fotogramia.core.media.MediaAccess
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.engine.export.ExportEngine
import dev.fotogramia.engine.export.ExportFailedException
import dev.fotogramia.engine.export.ExportSettings
import dev.fotogramia.engine.model.Project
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
        /** Tipo MIME del archivo guardado: `video/mp4` o `audio/mp4`. */
        val mimeType: String = MIME_VIDEO,
        /** Cadencia y sincronía medidas sobre el archivo; `null` si no se pudo revisar o es solo audio. */
        val validation: ExportValidation? = null,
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
    private val access: MediaAccess,
    private val dispatchers: AppDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<ExportJobState>(ExportJobState.Idle)
    val state: StateFlow<ExportJobState> = _state.asStateFlow()
    private var job: Job? = null

    val isRunning: Boolean get() = _state.value is ExportJobState.Running

    /**
     * Inicia la exportación; devuelve `false` si ya hay otra en curso. [frameRate] es la frecuencia
     * de salida elegida (`null` usa la del proyecto); se aplica a una copia del proyecto.
     */
    fun start(projectId: String, settings: ExportSettings, frameRate: FrameRate? = null): Boolean {
        if (isRunning) return false
        _state.value = ExportJobState.Running(projectId, "", 0)
        ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java))
        job = scope.launch { run(projectId, settings, frameRate) }
        return true
    }

    fun cancel() {
        job?.cancel()
    }

    /** La UI ya mostró el resultado: se vuelve al estado inicial. */
    fun acknowledge() {
        if (!isRunning) _state.value = ExportJobState.Idle
    }

    private suspend fun run(projectId: String, settings: ExportSettings, frameRate: FrameRate?) {
        val temp = File(context.cacheDir, "exports/$projectId." + if (settings.audioOnly) "m4a" else "mp4")
        try {
            val stored = withContext(dispatchers.io) { store.load(projectId).project }
            // El export usa una copia con la frecuencia elegida; el proyecto guardado no cambia.
            val project = ExportPlanning.withFrameRate(stored, frameRate)
            _state.value = ExportJobState.Running(projectId, project.name, 0)
            // Un medio borrado o con el permiso revocado haría fallar a Media3 con un error genérico.
            val used = project.tracks.flatMap { track -> track.clips.map { it.mediaId } }.toSet()
            val missing = withContext(dispatchers.io) { access.missing(project.media.filter { it.id in used }) }
            if (missing.isNotEmpty()) {
                val count = if (missing.size == 1) "Falta 1 medio" else "Faltan ${missing.size} medios"
                _state.value = ExportJobState.Failed(projectId, "$count del proyecto: vuelve a enlazarlos en el editor")
                return
            }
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
            val validation = if (settings.audioOnly) null else validate(temp, project)
            val name = ExportPlanning.displayName(LocalDateTime.now(), settings.audioOnly)
            val uri = withContext(dispatchers.io) { if (settings.audioOnly) saveAudio(temp, name) else saveToGallery(temp, name) }
            val mime = if (settings.audioOnly) MIME_AUDIO else MIME_VIDEO
            _state.value = ExportJobState.Succeeded(projectId, uri, name, outcome.fileSizeBytes, mime, validation)
        } catch (e: CancellationException) {
            _state.value = ExportJobState.Cancelled(projectId)
        } catch (e: ExportFailedException) {
            _state.value = ExportJobState.Failed(projectId, e.message ?: "La exportación falló")
        } catch (e: IOException) {
            _state.value = ExportJobState.Failed(projectId, "No se pudo guardar el archivo exportado")
        } catch (e: Exception) {
            _state.value = ExportJobState.Failed(projectId, "No se pudo exportar el proyecto")
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + dispatchers.io) { temp.delete() }
        }
    }

    /**
     * Cadencia y sincronía del archivo recién exportado. Un fallo al leerlo no invalida la
     * exportación: se devuelve `null` y el archivo se guarda igual.
     */
    private suspend fun validate(file: File, project: Project): ExportValidation? = withContext(dispatchers.io) {
        try {
            val canvas = project.canvas
            ExportTimingReader.validate(file, canvas.frameRateNum.toDouble() / canvas.frameRateDen, project.hasAudibleAudio)
        } catch (e: IOException) {
            null
        }
    }

    /** Bytes asignables en el volumen principal, o -1 si no se pueden consultar. */
    private fun allocatableBytes(): Long = try {
        val storage = context.getSystemService(StorageManager::class.java)
        storage.getAllocatableBytes(StorageManager.UUID_DEFAULT)
    } catch (e: IOException) {
        -1L
    }

    /** Audio exportado en `Music/fotogramia`, en la colección de audio de MediaStore. */
    private fun saveAudio(source: File, displayName: String): Uri {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, MIME_AUDIO)
            put(MediaStore.Audio.Media.RELATIVE_PATH, ExportPlanning.RELATIVE_AUDIO_DIRECTORY)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        return write(source, collection, values)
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
        return write(source, collection, values)
    }

    private fun write(source: File, collection: Uri, values: ContentValues): Uri {
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore rechazó el archivo")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("No se pudo abrir el destino")
            output.use { out -> source.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}

const val MIME_VIDEO = "video/mp4"
const val MIME_AUDIO = "audio/mp4"
