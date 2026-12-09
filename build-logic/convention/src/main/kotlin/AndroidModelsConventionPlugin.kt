import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register

/**
 * Empaqueta los modelos de IA del manifiesto `src/main/assets/models/manifest.json` como assets
 * generados (ADR-0021). Se aplica solo al módulo que es dueño del catálogo de modelos.
 */
class AndroidModelsConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        val fetch = tasks.register<FetchModelsTask>("fetchModels") {
            manifest.set(layout.projectDirectory.file("src/main/assets/models/manifest.json"))
            cacheDir.set(gradle.gradleUserHomeDir.resolve("caches/fotogramia-models"))
            outputDir.set(layout.buildDirectory.dir("generated/models"))
        }
        extensions.configure<LibraryAndroidComponentsExtension> {
            onVariants { variant ->
                variant.sources.assets?.addGeneratedSourceDirectory(fetch, FetchModelsTask::outputDir)
            }
        }
    }

    companion object {
        val MODEL_EXTENSIONS = listOf("bin", "tflite")
    }
}
