package dev.fotogramia.engine.model

/** Errores estructurales que impiden previsualizar o exportar un proyecto. */
sealed interface ValidationError {
    data class MissingMedia(val clipId: String, val mediaId: String) : ValidationError
    data class SourceOutOfRange(val clipId: String) : ValidationError
    data class UnexpectedOverlap(val trackId: String, val clipId: String) : ValidationError
    data class TransitionWithoutOverlap(val clipId: String) : ValidationError
    data class DuplicateId(val id: String) : ValidationError
}

object ProjectValidator {

    fun validate(project: Project): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()
        val ids = project.media.map { it.id } + project.tracks.flatMap { t -> listOf(t.id) + t.clips.map { it.id } }
        ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach {
            errors += ValidationError.DuplicateId(it)
        }
        for (track in project.tracks) {
            val sorted = track.clips.sortedBy { it.timelineStartUs }
            for (clip in sorted) {
                val media = project.mediaById(clip.mediaId)
                if (media == null) {
                    errors += ValidationError.MissingMedia(clip.id, clip.mediaId)
                } else if (media.kind != MediaKind.IMAGE && clip.sourceEndUs > media.durationUs) {
                    errors += ValidationError.SourceOutOfRange(clip.id)
                }
            }
            for ((previous, current) in sorted.zipWithNext()) {
                val overlapUs = previous.timelineEndUs - current.timelineStartUs
                val transition = current.transitionIn
                when {
                    transition != null && overlapUs != transition.durationUs ->
                        errors += ValidationError.TransitionWithoutOverlap(current.id)
                    transition == null && overlapUs > 0 ->
                        errors += ValidationError.UnexpectedOverlap(track.id, current.id)
                }
            }
            sorted.firstOrNull()?.transitionIn?.let { errors += ValidationError.TransitionWithoutOverlap(sorted.first().id) }
        }
        return errors
    }
}
