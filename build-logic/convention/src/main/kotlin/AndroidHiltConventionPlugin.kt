import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/** Hilt con KSP (ADR-0011). */
class AndroidHiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.google.devtools.ksp")
        pluginManager.apply("com.google.dagger.hilt.android")
        dependencies {
            add("implementation", libs.findLibrary("hilt-android").get())
            add("ksp", libs.findLibrary("hilt-compiler").get())
            add("ksp", libs.findLibrary("kotlin-metadata-jvm").get())
            // La tarea de agregación de Hilt (hiltJavaCompile) usa el classpath de annotationProcessor.
            add("annotationProcessor", libs.findLibrary("kotlin-metadata-jvm").get())
        }
    }
}
