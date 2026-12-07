import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Falla el build si el manifiesto fusionado declara un permiso prohibido (ADR-0008). Así una
 * dependencia nueva no puede agregar acceso a red en silencio.
 */
@CacheableTask
abstract class VerifyManifestPermissionsTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val forbiddenPermissions: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val manifest = mergedManifest.get().asFile.readText()
        val found = forbiddenPermissions.get().filter { manifest.contains("\"$it\"") }
        if (found.isNotEmpty()) {
            throw GradleException("El manifiesto fusionado declara permisos prohibidos: $found")
        }
        report.get().asFile.writeText("Sin permisos prohibidos: ${forbiddenPermissions.get()}\n")
    }
}
