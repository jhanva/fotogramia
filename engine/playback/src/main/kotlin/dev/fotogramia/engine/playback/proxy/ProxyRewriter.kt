package dev.fotogramia.engine.playback.proxy

import dev.fotogramia.engine.model.Clip
import dev.fotogramia.engine.model.MediaRef
import dev.fotogramia.engine.model.Project
import dev.fotogramia.engine.model.TrackKind

/**
 * Un proxy listo para usar: el archivo [uri] contiene el rango [range] del medio [mediaId], con
 * tamaño [width] x [height] y [durationUs] medida en el archivo.
 */
internal data class ReadyProxy(
    val mediaId: String,
    val range: ProxyRange,
    val uri: String,
    val width: Int,
    val height: Int,
    val durationUs: Long,
)

/**
 * Construye la copia del proyecto para la vista previa. No cambia el documento original: devuelve un
 * proyecto nuevo en memoria que nunca debe guardarse ni exportarse.
 *
 * Reglas:
 *  - un clip pasa a leer un proxy solo si algún proxy del mismo medio contiene entero su rango de
 *    fuente (y no está en reversa ni es de una pista que no sea de video); si no, no se toca y lee el original;
 *  - el tiempo de fuente del clip se desplaza por el inicio del proxy; todo lo demás del clip (velocidad,
 *    efectos, volumen, fundidos, transformación, transiciones) queda idéntico;
 *  - el proxy es un [MediaRef] nuevo con el tamaño real del archivo y la misma frecuencia de cuadros,
 *    audio y tipo del original; el original se conserva mientras algún clip lo siga leyendo.
 */
internal object ProxyRewriter {

    fun apply(project: Project, proxies: List<ReadyProxy>): Project {
        if (proxies.isEmpty()) return project
        val taken = HashSet<String>().apply {
            project.media.mapTo(this) { it.id }
            project.tracks.forEach { track ->
                add(track.id)
                track.clips.mapTo(this) { it.id }
            }
        }
        val originals = project.media.associateBy { it.id }
        val byMedia = proxies.filter { it.mediaId in originals }.groupBy { it.mediaId }
        val refs = LinkedHashMap<ReadyProxy, MediaRef>()
        val ends = HashMap<ReadyProxy, Long>()

        val tracks = project.tracks.map { track ->
            if (track.kind != TrackKind.VIDEO) return@map track
            track.copy(
                clips = track.clips.map { clip ->
                    val candidates = byMedia[clip.mediaId]
                    if (clip.reversed || clip.text != null || candidates == null) return@map clip
                    val used = ProxyRange(clip.sourceStartUs, clip.sourceEndUs)
                    val proxy = candidates.filter { used in it.range }.minByOrNull { it.range.durationUs } ?: return@map clip
                    val original = originals.getValue(clip.mediaId)
                    val ref = refs.getOrPut(proxy) { reference(original, proxy, taken) }
                    val shifted = clip.shiftedTo(ref.id, proxy)
                    ends.merge(proxy, shifted.sourceEndUs, ::maxOf)
                    shifted
                },
            )
        }
        if (refs.isEmpty()) return project

        // La duración declarada nunca queda por debajo del final de lo que leen los clips.
        val declared = refs.mapValues { (proxy, ref) -> ref.copy(durationUs = maxOf(ref.durationUs, ends.getValue(proxy))) }
        val stillUsed = tracks.flatMapTo(HashSet()) { track -> track.clips.map { it.mediaId } }
        val media = buildList {
            for (original in project.media) {
                if (original.id in byMedia && original.id !in stillUsed) {
                    // Ningún clip lo lee ya: se sustituye por sus proxies.
                } else {
                    add(original)
                }
                declared.filterKeys { it.mediaId == original.id }.values.forEach(::add)
            }
        }
        return project.copy(media = media, tracks = tracks)
    }

    private fun Clip.shiftedTo(proxyId: String, proxy: ReadyProxy): Clip =
        copy(mediaId = proxyId, sourceStartUs = sourceStartUs - proxy.range.startUs)

    private fun reference(original: MediaRef, proxy: ReadyProxy, taken: MutableSet<String>): MediaRef {
        var id = "${original.id}~proxy${proxy.range.startUs}"
        var n = 1
        while (!taken.add(id)) id = "${original.id}~proxy${proxy.range.startUs}~${n++}"
        return original.copy(
            id = id,
            uri = proxy.uri,
            durationUs = proxy.durationUs,
            width = proxy.width,
            height = proxy.height,
            // La huella identifica el contenido: el proxy no es el original y su tiempo va desplazado.
            fingerprint = "proxy:${original.fingerprint}:${proxy.range.startUs}",
            reversedUri = "",
        )
    }
}
