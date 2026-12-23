package dev.fotogramia.feature.editor

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.fotogramia.core.common.AppDispatchers
import dev.fotogramia.core.common.IdGenerator
import dev.fotogramia.core.media.MediaAccess
import dev.fotogramia.core.media.MediaProbe
import dev.fotogramia.core.media.MediaProbeException
import dev.fotogramia.core.storage.ProjectStore
import dev.fotogramia.core.storage.TemplateStore
import dev.fotogramia.core.media.MediaDerivatives
import dev.fotogramia.engine.model.BlendMode
import dev.fotogramia.engine.model.CubeLut
import dev.fotogramia.engine.model.CubeLutException
import dev.fotogramia.engine.model.EffectCatalog
import dev.fotogramia.engine.model.EffectInstance
import dev.fotogramia.engine.model.FilterCatalog
import dev.fotogramia.engine.model.filter
import dev.fotogramia.engine.model.filterIntensity
import dev.fotogramia.engine.model.isFilter
import dev.fotogramia.engine.model.withFilter
import dev.fotogramia.engine.model.edit.ApplyFilterToAll
import dev.fotogramia.engine.model.edit.MainTrack.updateClip
import dev.fotogramia.engine.model.edit.SetBlendMode
import dev.fotogramia.engine.model.edit.SetEffects
import dev.fotogramia.engine.model.MasterBus
import dev.fotogramia.engine.model.TrackMixer
import dev.fotogramia.engine.model.edit.SetMasterBus
import dev.fotogramia.engine.model.edit.SetTrackMixer
import dev.fotogramia.engine.model.SpeedRamp
import dev.fotogramia.engine.model.edit.FreezeFrame
import dev.fotogramia.engine.model.edit.SetReversed
import dev.fotogramia.engine.model.edit.SetSpeed
import java.io.File
import dev.fotogramia.engine.model.AnimatedValue
import dev.fotogramia.engine.model.Background
import dev.fotogramia.engine.model.CanvasPreset
import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.ClipKey
import dev.fotogramia.engine.model.ClipMask
import dev.fotogramia.engine.model.ClipTransform
import dev.fotogramia.engine.model.TextSpec
import dev.fotogramia.engine.model.ProjectTemplates
import dev.fotogramia.engine.model.TextTemplate
import dev.fotogramia.engine.model.edit.ApplyTextTemplate
import dev.fotogramia.engine.model.edit.AddToLayer
import dev.fotogramia.engine.model.edit.MoveInTime
import dev.fotogramia.engine.model.edit.SetBackground
import dev.fotogramia.engine.model.edit.SetCanvasSize
import dev.fotogramia.engine.model.edit.SetFrameRate
import dev.fotogramia.engine.model.edit.SetFrameRateAuto
import dev.fotogramia.engine.model.edit.SetFrameRateAutoMeasured
import dev.fotogramia.engine.model.edit.MeasuredMedia
import dev.fotogramia.engine.model.edit.SetAnchorOffset
import dev.fotogramia.engine.model.edit.SetClipAudio
import dev.fotogramia.engine.model.edit.SetMatte
import dev.fotogramia.engine.model.edit.SetText
import dev.fotogramia.engine.model.edit.SetTrackHidden
import dev.fotogramia.engine.model.edit.AddEmptyTrack
import dev.fotogramia.engine.model.edit.DeleteEmptyTrack
import dev.fotogramia.engine.model.edit.MoveTrack
import dev.fotogramia.engine.model.edit.RenameTrack
import dev.fotogramia.engine.model.edit.SetTrackLocked
import dev.fotogramia.engine.model.edit.SetTransforms
import dev.fotogramia.engine.model.FrameRates
import dev.fotogramia.engine.model.MediaKind
import dev.fotogramia.core.media.MediaIntelligence
import dev.fotogramia.engine.model.FaceReframe
import dev.fotogramia.engine.model.FaceSample
import dev.fotogramia.engine.model.PersonMatte
import dev.fotogramia.engine.model.SpokenWord
import dev.fotogramia.engine.model.SubtitleBuilder
import dev.fotogramia.engine.model.SubtitleFormats
import dev.fotogramia.engine.model.SubtitleStyle
import dev.fotogramia.engine.model.SubtitleTracks
import dev.fotogramia.engine.model.edit.AddSubtitles
import dev.fotogramia.engine.model.edit.RegroupSubtitles
import dev.fotogramia.engine.model.edit.RestyleSubtitles
import dev.fotogramia.engine.model.edit.Reframe
import dev.fotogramia.engine.model.edit.ReplaceImage
import dev.fotogramia.engine.model.edit.SetPersonMatte
import dev.fotogramia.engine.model.edit.vertical
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.Track
import dev.fotogramia.engine.model.TrackKind
import dev.fotogramia.engine.model.TrackOrder
import dev.fotogramia.engine.model.Transition
import dev.fotogramia.engine.model.TransitionType
import dev.fotogramia.engine.model.edit.DetachAudio
import dev.fotogramia.engine.model.edit.EditCommand
import dev.fotogramia.engine.model.edit.EditException
import dev.fotogramia.engine.model.edit.EditHistory
import dev.fotogramia.engine.model.edit.MainTrack
import dev.fotogramia.engine.playback.PlaybackState
import dev.fotogramia.engine.playback.PreviewEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class BusyTask(val label: String, val progress: Int? = null, val cancellable: Boolean = false)

data class EditorUiState(
    val project: Project? = null,
    val loadError: String? = null,
    val selectedClipId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoLabel: String? = null,
    val redoLabel: String? = null,
    val missingMediaIds: Set<String> = emptySet(),
    val importing: Boolean = false,
    val message: String? = null,
    /** Tarea larga en curso (congelar, preparar reversa), con progreso de 0 a 100 si se conoce. */
    val busy: BusyTask? = null,
) {
    val mainTrack: Track? get() = project?.mainTrack
    val selectedTrack: Track? get() = project?.tracks?.firstOrNull { track -> track.clips.any { it.id == selectedClipId } }
    val selectedClip: Clip? get() = selectedTrack?.clips?.firstOrNull { it.id == selectedClipId }
    val selectionIsMain: Boolean get() = selectedTrack != null && selectedTrack?.id == mainTrack?.id
    val hasClips: Boolean get() = mainTrack?.clips?.isNotEmpty() == true

    /**
     * Todas las pistas en el orden visual de la timeline (ADR-0027): texto y superposiciones
     * encima de la principal, de la capa más alta a la más baja, y el audio debajo.
     */
    val timelineTracks: List<Track>
        get() = project?.let(TrackOrder::visual).orEmpty()

    /** Las pistas libres, es decir, todas menos la principal, en el orden visual. */
    val layerTracks: List<Track>
        get() = timelineTracks.filter { it.id != mainTrack?.id }

    /**
     * Duración máxima de la transición de entrada del clip seleccionado: los dos clips deben
     * conservar al menos un cuadro propio. Nulo si no admite transición (primer clip o clips cortos).
     */
    val transitionMaxUs: Long?
        get() {
            if (!selectionIsMain) return null
            val clips = mainTrack?.clips ?: return null
            val clip = selectedClip ?: return null
            val previous = clips.getOrNull(clips.indexOf(clip) - 1) ?: return null
            // Sin solaparse con la transición de entrada del anterior ni con la de salida de este.
            val previousIn = previous.transitionIn?.durationUs ?: 0L
            val nextIn = clips.getOrNull(clips.indexOf(clip) + 1)?.transitionIn?.durationUs ?: 0L
            val limit = minOf(previous.timelineDurationUs - previousIn, clip.timelineDurationUs - nextIn) - MainTrack.MIN_CLIP_DURATION_US
            return limit.takeIf { it >= MainTrack.MIN_CLIP_DURATION_US }
        }
}

@HiltViewModel
class EditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val store: ProjectStore,
    private val templates: TemplateStore,
    private val probe: MediaProbe,
    private val access: MediaAccess,
    private val preview: PreviewEngine,
    private val dispatchers: AppDispatchers,
    private val derivatives: MediaDerivatives,
    private val intelligence: MediaIntelligence,
    private val ids: IdGenerator,
) : ViewModel() {

    private val projectId: String = checkNotNull(savedStateHandle[ARG_PROJECT_ID]) { "Falta el proyecto" }

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()
    val playback: StateFlow<PlaybackState> = preview.state

    private var history: EditHistory? = null
    private val pendingSave = MutableStateFlow<Project?>(null)
    @Volatile private var lastSaved: Project? = null
    private var frameRateJob: Job? = null

    init {
        viewModelScope.launch { load() }
        // Autoguardado: cada cambio se escribe de forma atómica; los intermedios se descartan.
        viewModelScope.launch {
            pendingSave.filterNotNull().collect { project ->
                runCatching { withContext(dispatchers.io) { saveNow(project) } }
                    .onFailure { _state.update { it.copy(message = "No se pudo guardar el proyecto") } }
            }
        }
    }

    private suspend fun load() {
        try {
            val loaded = withContext(dispatchers.io) { store.load(projectId) }
            lastSaved = loaded.project
            history = EditHistory(loaded.project)
            val missing = withContext(dispatchers.io) { access.missing(loaded.project.media) }
            _state.update {
                it.copy(
                    missingMediaIds = missing,
                    message = if (loaded.recoveredFromBackup) "Se recuperó la versión anterior del proyecto" else null,
                )
            }
            publish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("FotogramiaEditor", "No se pudo abrir el proyecto $projectId", e)
            _state.update { it.copy(loadError = "No se pudo abrir el proyecto") }
        }
    }

    /** Vuelve a comprobar los medios, por ejemplo al regresar a la app. */
    fun refreshMissingMedia() {
        val project = history?.current ?: return
        viewModelScope.launch {
            val missing = withContext(dispatchers.io) { access.missing(project.media) }
            if (missing != _state.value.missingMediaIds) {
                _state.update { it.copy(missingMediaIds = missing) }
                updatePreview(project)
            }
        }
    }

    // --- Edición ---

    fun select(clipId: String?) = _state.update { it.copy(selectedClipId = clipId) }

    fun addMedia(uris: List<Uri>) {
        val history = history ?: return
        if (uris.isEmpty()) return
        val trackId = mainTrackId(history.current) ?: return
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val probed = mutableListOf<MediaRef>()
            var failures = 0
            val audio = mutableListOf<MediaRef>()
            for (uri in uris) {
                access.persistReadPermission(uri)
                try {
                    val ref = probe.probe(uri, ids.next()).ref
                    if (ref.kind == MediaKind.AUDIO) audio += ref else probed += ref
                } catch (e: MediaProbeException) {
                    failures++
                }
            }
            _state.update { it.copy(importing = false) }
            if (probed.isNotEmpty()) {
                val after = _state.value.selectedClipId?.takeIf { _state.value.selectionIsMain }
                execute(EditCommand.InsertMedia(trackId, probed, probed.map { ids.next() }, afterClipId = after))
            }
            // Los audios elegidos aquí van a una pista de audio en el cabezal.
            audio.forEach { placeOnLayer(TrackKind.AUDIO, it) }
            val message = when {
                failures == 1 -> "Un archivo no se pudo leer"
                failures > 1 -> "$failures archivos no se pudieron leer"
                else -> null
            }
            if (message != null) _state.update { it.copy(message = message) }
        }
    }

    /** Divide el clip seleccionado, o el de la pista principal bajo el cabezal, en la posición actual. */
    fun splitAtPlayhead() {
        val position = playback.value.positionUs
        val target = _state.value.selectedClip?.takeIf { it.containsProjectTime(position) } ?: clipAt(position) ?: return
        execute(EditCommand.Split(target.id, position, ids.next()))
    }

    // --- Capas (ADR-0013) ---

    /** Fotos o videos como superposición en el cabezal, reducidos para que se vea la capa de debajo. */
    fun addOverlay(uris: List<Uri>) = importOnto(uris) { ref ->
        if (ref.kind == MediaKind.AUDIO) {
            false
        } else {
            placeOnLayer(TrackKind.VIDEO, ref, ClipTransform(scale = AnimatedValue.of(OVERLAY_SCALE)))
            true
        }
    }

    /** Audio (o el sonido de un video) en una pista de audio, en el cabezal. */
    fun addAudio(uris: List<Uri>) = importOnto(uris) { ref ->
        if (ref.kind == MediaKind.AUDIO || (ref.kind == MediaKind.VIDEO && ref.hasAudio)) {
            placeOnLayer(TrackKind.AUDIO, ref)
            true
        } else {
            false
        }
    }

    private fun importOnto(uris: List<Uri>, place: (MediaRef) -> Boolean) {
        if (uris.isEmpty() || history == null) return
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            var rejected = 0
            for (uri in uris) {
                access.persistReadPermission(uri)
                val ref = try {
                    probe.probe(uri, ids.next()).ref
                } catch (e: MediaProbeException) {
                    null
                }
                if (ref == null || !place(ref)) rejected++
            }
            _state.update {
                it.copy(importing = false, message = if (rejected > 0) "Algunos archivos no sirven para esta pista" else it.message)
            }
        }
    }

    private fun placeOnLayer(kind: TrackKind, ref: MediaRef, transform: ClipTransform = ClipTransform.IDENTITY) {
        val clipId = ids.next()
        val command = try {
            AddToLayer.media(kind, ref, clipId, ids.next(), startUs = playback.value.positionUs, transform = transform)
        } catch (e: EditException) {
            _state.update { it.copy(message = e.message) }
            return
        }
        if (execute(command)) select(clipId)
    }

    /** Texto nuevo de [DEFAULT_TEXT_US] en el cabezal; queda seleccionado para editarlo. */
    fun addText(): Boolean {
        val clipId = ids.next()
        val spec = TextSpec("Texto", bold = true, shadow = true)
        val command = AddToLayer.text(clipId, ids.next(), playback.value.positionUs, DEFAULT_TEXT_US, spec)
        return execute(command).also { if (it) select(clipId) }
    }

    fun setText(spec: TextSpec) {
        val clip = _state.value.selectedClip ?: return
        if (spec != clip.text) execute(SetText(clip.id, spec))
    }

    /** Estilo, animaciones y posición de una plantilla sobre el texto seleccionado (ADR-0019). */
    fun applyTextTemplate(template: TextTemplate) {
        val clip = _state.value.selectedClip ?: return
        if (clip.text != null) execute(ApplyTextTemplate(clip.id, template))
    }

    /**
     * Guarda el proyecto como plantilla con [name]: lienzo, fondo, mezcla maestra y textos, sin
     * medios (ADR-0019).
     */
    fun saveAsTemplate(name: String) {
        val project = _state.value.project ?: return
        val template = ProjectTemplates.fromProject(project, ids.next(), name)
        viewModelScope.launch {
            val saved = runCatching { withContext(dispatchers.io) { templates.save(template) } }.isSuccess
            _state.update { it.copy(message = if (saved) "Plantilla \"${template.name}\" guardada" else "No se pudo guardar la plantilla") }
        }
    }

    /** Máscara geométrica y clave de color del clip de video seleccionado (ADR-0014). */
    fun setMatte(mask: ClipMask?, key: ClipKey?) {
        val clip = _state.value.selectedClip ?: return
        if (mask != clip.mask || key != clip.key) execute(SetMatte(clip.id, mask, key))
    }

    // --- Tiempo (ADR-0015) ---

    /** Velocidad constante, curva y tono del clip seleccionado. */
    fun setSpeed(speed: Double, ramp: SpeedRamp?, keepPitch: Boolean) {
        val clip = _state.value.selectedClip ?: return
        if (speed != clip.speed || ramp != clip.speedRamp || keepPitch != clip.keepPitch) execute(SetSpeed(clip.id, speed, ramp, keepPitch))
    }

    /** Congela el cuadro bajo el cabezal del clip de video seleccionado o del principal. */
    fun freezeAtPlayhead() {
        val state = _state.value
        val project = state.project ?: return
        if (state.busy != null) return
        val position = playback.value.positionUs
        val target = state.selectedClip?.takeIf { it.timelineStartUs <= position && position <= it.timelineEndUs } ?: clipAt(position)
        val media = target?.let { project.mediaById(it.mediaId) }
        if (target == null || media?.kind != MediaKind.VIDEO) {
            _state.update { it.copy(message = "Pon el cabezal sobre un video para congelar") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = BusyTask("Congelando cuadro")) }
            try {
                val frameId = ids.next()
                val file = File(withContext(dispatchers.io) { store.assetDir(projectId, FRAMES_DIR) }, "$frameId.png")
                val sourceUs = target.toSourceTime(position.coerceAtMost(target.timelineEndUs - 1))
                val (width, height) = derivatives.extractFrame(media, sourceUs, file)
                val frame = MediaRef(frameId, Uri.fromFile(file).toString(), MediaKind.IMAGE, 0, width, height)
                val freezeId = ids.next()
                if (execute(FreezeFrame(target.id, position, frame, freezeId, ids.next()))) select(freezeId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("FotogramiaEditor", "No se pudo congelar", e)
                _state.update { it.copy(message = "No se pudo congelar el cuadro") }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    /**
     * Invierte o restaura el clip de video seleccionado. La primera vez genera el proxy invertido
     * del medio (se reutiliza para todos sus clips) y muestra el progreso.
     */
    fun toggleReverse() {
        val state = _state.value
        val clip = state.selectedClip ?: return
        val media = state.project?.mediaById(clip.mediaId) ?: return
        if (state.busy != null) return
        if (media.kind != MediaKind.VIDEO) {
            _state.update { it.copy(message = "Solo los videos se invierten") }
            return
        }
        if (clip.reversed) {
            execute(SetReversed(clip.id, false))
            return
        }
        viewModelScope.launch {
            try {
                val file = File(withContext(dispatchers.io) { store.assetDir(projectId, PROXIES_DIR) }, "${media.id}-rev.mp4")
                if (!file.exists()) {
                    _state.update { it.copy(busy = BusyTask("Preparando reversa", 0)) }
                    derivatives.buildReversed(media, file) { progress ->
                        _state.update { it.copy(busy = it.busy?.copy(progress = progress)) }
                    }
                }
                execute(SetReversed(clip.id, true, Uri.fromFile(file).toString()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("FotogramiaEditor", "No se pudo invertir", e)
                _state.update { it.copy(message = "No se pudo preparar la reversa") }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }


    // --- IA local (ADR-0022) ---

    private var aiJob: Job? = null

    /** Detiene la tarea de IA en curso (transcripción, reencuadre o superresolución). */
    fun cancelBusy() {
        aiJob?.cancel()
    }

    /**
     * Transcribe con whisper el clip seleccionado (si suena) o los clips de la pista principal y
     * añade los subtítulos en una pista de texto nueva con el aspecto de [style]; si es de karaoke
     * resaltan cada palabra.
     */
    fun generateSubtitles(language: String, style: SubtitleStyle) {
        val state = _state.value
        val project = state.project ?: return
        if (state.busy != null) return
        val sources = subtitleSources(project, state.selectedClip)
        if (sources.isEmpty()) {
            _state.update { it.copy(message = "No hay voz que transcribir: el video no tiene sonido") }
            return
        }
        runAiTask("Transcribiendo", "No se pudo transcribir el audio") {
            val words = mutableListOf<SpokenWord>()
            sources.forEachIndexed { index, clip ->
                val media = project.mediaById(clip.mediaId) ?: return@forEachIndexed
                val found = intelligence.transcribe(media, clip.sourceStartUs, clip.sourceEndUs, language) { p ->
                    setProgress((index + p) / sources.size)
                }
                words += found.mapNotNull { toTimeline(clip, it) }
            }
            val cues = style.cues(words)
            if (cues.isEmpty()) {
                _state.update { it.copy(message = "No se reconoció ninguna voz") }
            } else if (execute(AddSubtitles(ids.next(), cues, cues.map { ids.next() }, style))) {
                _state.update { it.copy(message = "${cues.size} subtítulos añadidos") }
            }
        }
    }

    /**
     * Cambia el aspecto de los subtítulos que ya hay (estilo, posición, palabra activa, líneas y
     * palabras por línea) sin transcribir de nuevo: parte de las palabras y los tiempos guardados
     * en cada clip. Un texto editado a mano ya no tiene tiempos de palabras: no se vuelve a agrupar,
     * solo cambia de estilo si conservaba el de los subtítulos. Los títulos de la misma pista no
     * se tocan. Con la pista bloqueada no cambia nada y se avisa.
     */
    fun restyleSubtitles(style: SubtitleStyle) {
        val state = _state.value
        val project = state.project ?: return
        if (state.busy != null) return
        val track = SubtitleTracks.find(project, state.selectedTrack?.id, onlyTranscribed = true)
        if (track == null) {
            _state.update { it.copy(message = "No hay subtítulos que cambiar") }
            return
        }
        // Solo se agrupan los subtítulos transcritos; los títulos y los textos editados a mano de la
        // misma pista conservan su contenido y su tiempo (ver RegroupSubtitles).
        val cues = SubtitleBuilder.regrouped(track, style).takeIf { it.isNotEmpty() }
        val command = if (cues != null) {
            RegroupSubtitles(track.id, cues, cues.map { ids.next() }, style)
        } else {
            RestyleSubtitles(track.id, style)
        }
        if (execute(command)) _state.update { it.copy(message = "Estilo de subtítulos aplicado") }
    }

    /** Clips a transcribir: el seleccionado si suena, o los de la pista principal, o los de la primera pista de audio. */
    private fun subtitleSources(project: Project, selected: Clip?): List<Clip> {
        fun usable(clip: Clip) = !clip.reversed && clip.text == null && project.clipHasSound(clip)
        if (selected != null && usable(selected)) return listOf(selected)
        val main = project.mainTrack?.clips.orEmpty().filter(::usable)
        if (main.isNotEmpty()) return main
        return project.tracks.firstOrNull { it.kind == TrackKind.AUDIO && it.clips.any(::usable) }?.clips.orEmpty().filter(::usable)
    }

    /** Pasa una palabra de tiempo de fuente a tiempo de proyecto según la velocidad del clip. */
    private fun toTimeline(clip: Clip, word: SpokenWord): SpokenWord? {
        val from = word.startUs - clip.sourceStartUs
        if (from < 0 || from >= clip.sourceDurationUs) return null
        val to = (word.endUs - clip.sourceStartUs).coerceIn(from, clip.sourceDurationUs)
        val start = clip.timelineStartUs + clip.speedMap.clipTimeAt(from)
        val end = clip.timelineStartUs + clip.speedMap.clipTimeAt(to)
        return SpokenWord(start, end.coerceAtLeast(start), word.text)
    }

    /**
     * Pista de subtítulos a exportar: la del texto seleccionado o, si no, la última de texto.
     * Devuelve el contenido en SubRip o WebVTT, o `null` si no hay textos.
     */
    fun subtitleText(vtt: Boolean): String? {
        val state = _state.value
        val project = state.project ?: return null
        val track = SubtitleTracks.find(project, state.selectedTrack?.id) ?: return null
        val cues = SubtitleFormats.fromTrack(track)
        if (cues.isEmpty()) return null
        return if (vtt) SubtitleFormats.vtt(cues) else SubtitleFormats.srt(cues)
    }

    /** Guarda los subtítulos en el documento [uri] que eligió el usuario. */
    fun exportSubtitles(uri: Uri, vtt: Boolean) {
        val text = subtitleText(vtt)
        if (text == null) {
            _state.update { it.copy(message = "No hay subtítulos que exportar") }
            return
        }
        viewModelScope.launch {
            val saved = runCatching { derivatives.writeText(uri.toString(), text) }.isSuccess
            _state.update { it.copy(message = if (saved) "Subtítulos exportados" else "No se pudieron exportar los subtítulos") }
        }
    }

    /**
     * Pasa el lienzo a 9:16 y encuadra cada clip de la pista principal siguiendo la cara más
     * grande, con un movimiento suavizado. Las imágenes y los clips sin cara quedan centrados.
     */
    fun reframeVertical() {
        val state = _state.value
        val project = state.project ?: return
        if (state.busy != null) return
        val clips = project.mainTrack?.clips.orEmpty()
        if (clips.isEmpty()) return
        val (width, height) = project.canvas.vertical()
        val canvas = project.canvas.copy(width = width, height = height)
        runAiTask("Buscando caras", "No se pudo reencuadrar") {
            val transforms = mutableMapOf<String, dev.fotogramia.engine.model.ClipTransform>()
            clips.forEachIndexed { index, clip ->
                val media = project.mediaById(clip.mediaId) ?: return@forEachIndexed
                if (media.width <= 0 || media.height <= 0) return@forEachIndexed
                val samples = if (media.kind == MediaKind.VIDEO) {
                    val times = FaceReframe.sampleTimes(clip)
                    val sourceTimes = times.map { clip.toSourceTime(clip.timelineStartUs + it) }
                    val centers = intelligence.faceCenters(media, sourceTimes) { p -> setProgress((index + p) / clips.size) }
                    times.zip(centers) { time, center -> FaceSample(time, center) }
                } else {
                    emptyList()
                }
                transforms[clip.id] = FaceReframe.transformFor(clip, media.width, media.height, canvas, samples)
            }
            if (execute(Reframe(width, height, transforms))) _state.update { it.copy(message = "Reencuadrado a 9:16") }
        }
    }

    /** Amplía cuatro veces la imagen seleccionada con Real-ESRGAN y la sustituye en el clip. */
    fun upscaleSelected() {
        val state = _state.value
        val clip = state.selectedClip ?: return
        val media = state.project?.mediaById(clip.mediaId) ?: return
        if (state.busy != null) return
        if (media.kind != MediaKind.IMAGE || maxOf(media.width, media.height) > MediaIntelligence.MAX_UPSCALE_INPUT) {
            _state.update { it.copy(message = "Solo se mejoran imágenes de hasta ${MediaIntelligence.MAX_UPSCALE_INPUT} px") }
            return
        }
        runAiTask("Mejorando resolución", "No se pudo mejorar la imagen") {
            val id = ids.next()
            val file = File(withContext(dispatchers.io) { store.assetDir(projectId, UPSCALED_DIR) }, "$id.png")
            try {
                val (width, height) = intelligence.upscale(media, file) { setProgress(it) }
                val better = MediaRef(id, Uri.fromFile(file).toString(), MediaKind.IMAGE, 0, width, height)
                if (execute(ReplaceImage(clip.id, better))) _state.update { it.copy(message = "Imagen ampliada a $width x $height") }
            } catch (e: Exception) {
                withContext(dispatchers.io) { file.delete() }
                throw e
            }
        }
    }

    /** Recorte de persona del clip de video seleccionado; `null` lo quita. */
    fun setPersonMatte(person: PersonMatte?) {
        val clip = _state.value.selectedClip ?: return
        if (person != clip.person) execute(SetPersonMatte(clip.id, person))
    }

    private fun setProgress(fraction: Float) {
        val percent = (fraction * 100).toInt().coerceIn(0, 100)
        _state.update { state -> state.busy?.takeIf { it.progress != percent }?.let { state.copy(busy = it.copy(progress = percent)) } ?: state }
    }

    /** Lanza una tarea de IA cancelable con aviso de progreso; los errores se muestran con [failure]. */
    private fun runAiTask(label: String, failure: String, block: suspend () -> Unit) {
        aiJob = viewModelScope.launch {
            _state.update { it.copy(busy = BusyTask(label, 0, cancellable = true)) }
            try {
                block()
            } catch (e: CancellationException) {
                _state.update { it.copy(message = "Cancelado") }
                throw e
            } catch (e: Exception) {
                android.util.Log.e("FotogramiaEditor", failure, e)
                _state.update { it.copy(message = failure) }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    // --- Efectos (ADR-0017) ---

    /** Sustituye los efectos del clip seleccionado, en orden de aplicación. */
    fun setEffects(effects: List<EffectInstance>) {
        val clip = _state.value.selectedClip ?: return
        if (effects != clip.effects) execute(SetEffects(clip.id, effects))
    }

    // --- Filtros de un toque (ADR-0025) ---

    /** Pone el filtro [presetId] en el clip seleccionado, a intensidad completa; `null` lo quita. */
    fun setFilter(presetId: String?) {
        val clip = _state.value.selectedClip ?: return
        val preset = presetId?.let { FilterCatalog.preset(it) ?: return }
        setEffects(clip.effects.withFilter(preset?.instance()))
    }

    /** Intensidad (con sus keyframes) del filtro del clip seleccionado. */
    fun setFilterIntensity(intensity: AnimatedValue) {
        val clip = _state.value.selectedClip ?: return
        val filter = clip.filter ?: return
        setEffects(clip.effects.withFilter(filter.copy(params = mapOf(FilterCatalog.INTENSITY to intensity))))
    }

    /** Copia el filtro del clip seleccionado, o su ausencia, a todos los clips que admiten efectos. */
    fun applyFilterToAll() {
        val clip = _state.value.selectedClip ?: return
        execute(ApplyFilterToAll(clip.filter))
    }

    /** Sustituye el filtro por los efectos de su receta, para ajustarlos uno por uno. */
    fun expandFilter() {
        val clip = _state.value.selectedClip ?: return
        val filter = clip.filter ?: return
        val preset = FilterCatalog.preset(filter.resource) ?: return
        setEffects(preset.expand(filter.filterIntensity) + clip.effects.filterNot { it.isFilter })
    }

    /**
     * Mientras [on], la vista previa muestra el clip seleccionado sin su filtro. No toca el
     * historial ni el proyecto guardado.
     */
    fun compareWithoutFilter(on: Boolean) {
        val project = history?.current ?: return
        val clip = _state.value.selectedClip
        if (!on || clip?.filter == null) {
            updatePreview(project)
            return
        }
        updatePreview(project.updateClip(clip.id) { it.copy(effects = it.effects.withFilter(null)) })
    }

    /** Modo de fusión de la imagen seleccionada. */
    fun setBlendMode(mode: BlendMode) {
        val clip = _state.value.selectedClip ?: return
        if (mode != clip.blendMode) execute(SetBlendMode(clip.id, mode))
    }

    /**
     * Copia una tabla `.cube` al proyecto y la aplica al clip seleccionado, sustituyendo la LUT que
     * tuviera. Una tabla inválida se descarta con un mensaje.
     */
    fun importLut(uri: Uri) {
        val clip = _state.value.selectedClip ?: return
        if (_state.value.busy != null) return
        viewModelScope.launch {
            _state.update { it.copy(busy = BusyTask("Importando LUT")) }
            val file = File(withContext(dispatchers.io) { store.assetDir(projectId, LUTS_DIR) }, "${ids.next()}.cube")
            try {
                val text = derivatives.copyText(uri.toString(), file)
                withContext(dispatchers.io) { CubeLut.parse(text) }
                val lut = EffectCatalog.manifest(EffectCatalog.LUT)!!.instance(Uri.fromFile(file).toString())
                setEffects(clip.effects.filterNot { it.effectId == EffectCatalog.LUT } + lut)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(dispatchers.io) { file.delete() }
                val reason = (e as? CubeLutException)?.message ?: "no se pudo leer"
                _state.update { it.copy(message = "La LUT no es válida: $reason") }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    fun setTransform(transform: ClipTransform) {
        val clip = _state.value.selectedClip ?: return
        if (transform != clip.transform) execute(SetTransforms(mapOf(clip.id to transform)))
    }

    /**
     * Pantalla dividida entre el clip seleccionado y el de otra pista de video bajo el cabezal: cada
     * uno se recorta al centro con la proporción de medio lienzo y se coloca en su mitad (lado a lado
     * en lienzos horizontales, arriba y abajo en verticales). El seleccionado ocupa la segunda mitad.
     */
    fun applySplitScreen() {
        val state = _state.value
        val project = state.project ?: return
        val selected = state.selectedClip ?: return
        val position = playback.value.positionUs
        val partner = project.tracks
            .filter { it.kind == TrackKind.VIDEO && !it.hidden && it.id != state.selectedTrack?.id }
            .flatMap { it.clips }
            .firstOrNull { it.containsProjectTime(position) }
        if (partner == null || !selected.containsProjectTime(position)) {
            _state.update { it.copy(message = "Coloca el cabezal donde coincidan dos clips de video") }
            return
        }
        val layout = SplitScreen.layout(project.canvas, project.mediaById(partner.mediaId), project.mediaById(selected.mediaId))
        execute(SetTransforms(mapOf(partner.id to layout.first, selected.id to layout.second), "Pantalla dividida"))
    }

    fun setClipAudio(volume: AnimatedValue, fadeInUs: Long, fadeOutUs: Long) {
        val clip = _state.value.selectedClip ?: return
        if (volume != clip.volume || fadeInUs != clip.fadeInUs || fadeOutUs != clip.fadeOutUs) {
            execute(SetClipAudio(clip.id, volume, fadeInUs, fadeOutUs))
        }
    }

    /**
     * Separa el audio del clip de video seleccionado (ADR-0024): el video queda mudo y su sonido
     * pasa a una pista de audio, anclado al video. Queda seleccionado el clip de audio.
     */
    fun detachAudio() {
        val clip = _state.value.selectedClip ?: return
        val audioId = ids.next()
        if (execute(DetachAudio(clip.id, audioId, ids.next()))) {
            select(audioId)
            _state.update { it.copy(message = "Audio separado") }
        }
    }

    /** Quita el sonido del clip seleccionado, o lo devuelve a su volumen original si ya no suena. */
    fun toggleClipSound() {
        val clip = _state.value.selectedClip ?: return
        val volume = AnimatedValue.of(if (clip.volume.isZero) 1f else 0f)
        execute(SetClipAudio(clip.id, volume, clip.fadeInUs, clip.fadeOutUs))
    }

    /** Devuelve el clip anclado seleccionado a la sincronía con su video (ADR-0024). */
    fun resyncAnchor() {
        val clip = _state.value.selectedClip ?: return
        if (clip.anchor != null) execute(SetAnchorOffset(clip.id, 0))
    }

    /** Canal del mezclador de una pista (ADR-0018). */
    fun setTrackMixer(trackId: String, mixer: TrackMixer) {
        val track = _state.value.project?.tracks?.firstOrNull { it.id == trackId } ?: return
        if (mixer != track.mixer) execute(SetTrackMixer(trackId, mixer))
    }

    fun setMaster(master: MasterBus) {
        if (master != _state.value.project?.master) execute(SetMasterBus(master))
    }

    fun setBackground(background: Background) {
        if (background != _state.value.project?.background) execute(SetBackground(background))
    }

    /** Lienzo de tamaño libre, ya validado con `CanvasLimits`. */
    fun setCanvasSize(width: Int, height: Int) {
        val canvas = _state.value.project?.canvas ?: return
        if (canvas.width != width || canvas.height != height) execute(SetCanvasSize(width, height))
    }

    /**
     * Frecuencia de cuadros del proyecto: una de `FrameRates.PRESETS`, o `null` para el modo
     * automático. La última elección manda: cancela una medición del automático que siga en curso.
     */
    fun setFrameRate(fps: Int?) {
        val canvas = _state.value.project?.canvas ?: return
        frameRateJob?.cancel()
        frameRateJob = null
        if (fps == null) {
            enableAutoFrameRate(alreadyAuto = canvas.frameRateAuto)
        } else if (canvas.frameRateAuto || canvas.frameRateNum != fps || canvas.frameRateDen != 1) {
            execute(SetFrameRate(fps))
        }
    }

    /**
     * Modo automático. Los videos importados antes de medir la frecuencia se miden en segundo plano
     * al elegirlo (nunca al abrir el proyecto) y el resultado entra como un único paso sobre el
     * proyecto vigente en ese momento: lo editado mientras tanto se conserva. Si algún medio no se
     * puede medir el automático se activa igual con los demás, y el export limita sus cuadros al lienzo.
     */
    private fun enableAutoFrameRate(alreadyAuto: Boolean) {
        val project = history?.current ?: return
        val unmeasured = FrameRates.unmeasuredVideos(project)
        if (unmeasured.isEmpty()) {
            if (!alreadyAuto) execute(SetFrameRateAuto)
            return
        }
        frameRateJob = viewModelScope.launch {
            val missing = _state.value.missingMediaIds
            val measured = mutableListOf<MeasuredMedia>()
            var failures = 0
            for (media in unmeasured) {
                if (media.id in missing) {
                    failures++
                    continue
                }
                try {
                    val rate = probe.probeFrameRate(media)
                    if (rate != null) measured += MeasuredMedia(media.id, media.uri, rate) else failures++
                } catch (e: MediaProbeException) {
                    failures++
                }
            }
            execute(SetFrameRateAutoMeasured(measured))
            if (failures > 0) {
                val subject = if (failures == 1) "un video" else "$failures videos"
                _state.update { it.copy(message = "No se pudo medir la frecuencia de $subject: el export limita sus cuadros al lienzo") }
            }
        }
    }

    fun setCanvas(preset: CanvasPreset) {
        val canvas = _state.value.project?.canvas ?: return
        if (canvas.width != preset.width || canvas.height != preset.height) execute(SetCanvasSize(preset.width, preset.height))
    }

    fun moveInTime(clipId: String, startUs: Long, toTrackId: String?) {
        execute(MoveInTime(clipId, startUs.coerceAtLeast(0), toTrackId))
    }

    fun toggleTrackMuted(trackId: String) {
        val track = _state.value.project?.tracks?.firstOrNull { it.id == trackId } ?: return
        execute(EditCommand.SetTrackMuted(trackId, !track.muted))
    }

    fun toggleTrackHidden(trackId: String) {
        val track = _state.value.project?.tracks?.firstOrNull { it.id == trackId } ?: return
        execute(SetTrackHidden(trackId, !track.hidden))
    }

    // --- Gestión de pistas (ADR-0027) ---

    /**
     * Crea una pista vacía de [kind]: texto y superposición quedan en la capa más alta de su
     * grupo y el audio al final. Devuelve su identificador, o `null` si no se pudo crear.
     */
    fun addTrack(kind: TrackKind): String? {
        val id = ids.next()
        return id.takeIf { execute(AddEmptyTrack(kind, id)) }
    }

    /** Pone el nombre de la pista; un nombre en blanco restaura el de defecto. */
    fun renameTrack(trackId: String, name: String) {
        val track = _state.value.project?.tracks?.firstOrNull { it.id == trackId } ?: return
        if (name.trim() != track.name) execute(RenameTrack(trackId, name))
    }

    fun toggleTrackLocked(trackId: String) {
        val track = _state.value.project?.tracks?.firstOrNull { it.id == trackId } ?: return
        execute(SetTrackLocked(trackId, !track.locked))
    }

    /** Sube (pasos negativos) o baja una pista dentro de su grupo en el orden visual. */
    fun moveTrack(trackId: String, steps: Int) {
        if (steps != 0) execute(MoveTrack(trackId, steps))
    }

    /** Elimina una pista vacía; con clips, o la principal, avisa de por qué no. */
    fun deleteTrack(trackId: String) {
        execute(DeleteEmptyTrack(trackId))
    }

    /** Aviso de que la pista está bloqueada, al intentar mover o recortar uno de sus clips. */
    fun notifyTrackLocked() {
        _state.update { it.copy(message = "La pista está bloqueada") }
    }

    /**
     * Borra el clip seleccionado y deja el cabezal en la unión donde estaba: el inicio del clip
     * borrado, limitado a la nueva duración (al borrar el último clip queda en el final y, sin
     * clips, en cero). La línea de tiempo se centra en el cabezal, así que la unión queda a la vista.
     */
    fun deleteSelected() {
        val clip = _state.value.selectedClip ?: return
        if (!execute(EditCommand.Delete(clip.id))) return
        select(null)
        val durationUs = _state.value.project?.durationUs ?: return
        // El reproductor limita el salto a su último instante; si ya está ahí, el salto sobra.
        val target = clip.timelineStartUs.coerceIn(0, durationUs)
        val reachable = target.coerceIn(0, (durationUs - 1).coerceAtLeast(0))
        if (playback.value.positionUs != reachable) preview.seekTo(target, scrubbing = false)
    }

    fun duplicateSelected() {
        val clip = _state.value.selectedClip ?: return
        val newId = ids.next()
        if (execute(EditCommand.Duplicate(clip.id, newId))) select(newId)
    }

    fun joinWithNext() {
        val track = _state.value.selectedTrack ?: return
        val clip = _state.value.selectedClip ?: return
        val next = track.clips.getOrNull(track.clips.indexOf(clip) + 1)
        if (next == null) {
            _state.update { it.copy(message = "No hay un clip siguiente para unir") }
            return
        }
        execute(EditCommand.Join(clip.id, next.id))
    }

    fun trim(clipId: String, sourceStartUs: Long, sourceDurationUs: Long, timelineStartUs: Long? = null) {
        execute(EditCommand.Trim(clipId, sourceStartUs, sourceDurationUs, timelineStartUs))
    }

    fun move(clipId: String, toIndex: Int) {
        execute(EditCommand.Move(clipId, toIndex))
    }

    /**
     * Pone una transición de entrada en el clip seleccionado. La duración se limita a
     * [EditorUiState.transitionMaxUs].
     */
    fun setTransition(type: TransitionType?, durationUs: Long = DEFAULT_TRANSITION_US) {
        val state = _state.value
        val track = state.mainTrack ?: return
        val clip = state.selectedClip ?: return
        if (type == null) {
            execute(EditCommand.SetTransition(clip.id, null))
            return
        }
        if (track.clips.firstOrNull()?.id == clip.id) {
            _state.update { it.copy(message = "El primer clip no admite transición de entrada") }
            return
        }
        val max = state.transitionMaxUs
        if (max == null) {
            _state.update { it.copy(message = "Los clips son demasiado cortos para una transición") }
            return
        }
        val duration = durationUs.coerceIn(MainTrack.MIN_CLIP_DURATION_US, max)
        execute(EditCommand.SetTransition(clip.id, Transition(type, duration)))
    }

    /** La misma transición en todas las uniones de la pista principal, en un solo paso de deshacer. */
    fun applyTransitionToAll(type: TransitionType?, durationUs: Long) {
        val track = _state.value.mainTrack ?: return
        execute(EditCommand.ApplyTransitionToAll(track.id, type?.let { Transition(it, durationUs) }))
    }

    fun toggleMainTrackMuted() {
        val track = _state.value.mainTrack ?: return
        execute(EditCommand.SetTrackMuted(track.id, !track.muted))
    }

    /** Sustituye un medio faltante por otro archivo elegido por el usuario. */
    fun relink(mediaId: String, uri: Uri) {
        viewModelScope.launch {
            access.persistReadPermission(uri)
            try {
                val ref = probe.probe(uri, mediaId).ref
                if (execute(EditCommand.ReplaceMedia(mediaId, ref))) {
                    _state.update { it.copy(missingMediaIds = it.missingMediaIds - mediaId) }
                    history?.current?.let(::updatePreview)
                }
            } catch (e: MediaProbeException) {
                _state.update { it.copy(message = "El archivo elegido no se pudo leer") }
            }
        }
    }

    fun undo() = history?.let { if (it.canUndo) apply(it.undo()) }

    fun redo() = history?.let { if (it.canRedo) apply(it.redo()) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // --- Reproducción ---

    fun togglePlayback() = if (playback.value.isPlaying) preview.pause() else preview.play()

    fun pause() = preview.pause()

    fun seekTo(positionUs: Long, scrubbing: Boolean) = preview.seekTo(positionUs, scrubbing)

    fun attachSurface(view: android.view.SurfaceView) = preview.attach(view)

    /**
     * En pausa el reproductor no dibuja de nuevo al cambiar el tamaño de la superficie (abrir un
     * panel, pantalla completa) y queda un cuadro deformado: un salto al mismo punto lo redibuja.
     */
    fun redrawAfterResize() {
        val playback = playback.value
        if (!playback.isPlaying && playback.durationUs > 0) preview.seekTo(playback.positionUs, scrubbing = false)
    }

    fun detachSurface(view: android.view.SurfaceView) = preview.detach(view)

    // --- Interno ---

    private fun execute(command: EditCommand): Boolean {
        val current = history ?: return false
        return try {
            apply(current.execute(command))
            true
        } catch (e: EditException) {
            _state.update { it.copy(message = e.message) }
            false
        }
    }

    private fun apply(next: EditHistory) {
        val changed = next.current != history?.current
        history = next
        publish()
        if (changed) pendingSave.value = next.current
    }

    private fun publish() {
        val history = history ?: return
        val project = history.current
        _state.update { state ->
            val selection = state.selectedClipId?.takeIf { id -> project.tracks.any { t -> t.clips.any { it.id == id } } }
            state.copy(
                project = project,
                selectedClipId = selection,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                undoLabel = history.undoLabel,
                redoLabel = history.redoLabel,
            )
        }
        updatePreview(project)
    }

    private fun updatePreview(project: Project) {
        val missing = _state.value.missingMediaIds
        val usesMissing = project.tracks.any { track -> track.clips.any { it.mediaId in missing } }
        // Con medios faltantes no se compila: el reproductor fallaría al abrirlos.
        if (!usesMissing) preview.setProject(project)
    }

    private fun clipAt(positionUs: Long): Clip? =
        _state.value.mainTrack?.clips?.lastOrNull { it.timelineStartUs <= positionUs && positionUs < it.timelineEndUs }

    private fun mainTrackId(project: Project): String? = project.tracks.firstOrNull { it.kind == TrackKind.VIDEO }?.id

    private fun saveNow(project: Project) {
        if (project == lastSaved) return
        store.save(project)
        lastSaved = project
    }

    override fun onCleared() {
        // Último guardado síncrono por si el autoguardado no llegó a ejecutarse.
        history?.current?.let { project ->
            if (project != lastSaved) {
                try {
                    runBlocking(dispatchers.io) { saveNow(project) }
                } catch (e: java.io.IOException) {
                    // Queda la última versión guardada por el autoguardado.
                }
            }
        }
        preview.release()
    }

    companion object {
        const val ARG_PROJECT_ID = "projectId"
        const val DEFAULT_TRANSITION_US = 500_000L
        const val DEFAULT_TEXT_US = 3_000_000L
        const val OVERLAY_SCALE = 0.5f
        const val FRAMES_DIR = "frames"
        const val PROXIES_DIR = "proxies"
        const val LUTS_DIR = "luts"
        const val UPSCALED_DIR = "upscaled"
    }
}
