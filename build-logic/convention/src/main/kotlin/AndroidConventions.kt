import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.intVersion(alias: String): Int =
    findVersion(alias).get().requiredVersion.toInt()

/** Configuración común a aplicación y bibliotecas Android. */
internal fun Project.configureAndroidCommon(extension: CommonExtension) {
    extension.apply {
        compileSdk = libs.intVersion("sdk-compile")
        compileSdkMinor = libs.intVersion("sdk-compileMinor")
        defaultConfig.minSdk = libs.intVersion("sdk-min")
        defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        compileOptions.sourceCompatibility = JavaVersion.VERSION_17
        compileOptions.targetCompatibility = JavaVersion.VERSION_17
        // Los modelos de IA (ADR-0021) se leen sin descomprimir desde cualquier APK que los incluya,
        // también los de prueba de los módulos que dependen de engine:ai.
        androidResources.noCompress += AndroidModelsConventionPlugin.MODEL_EXTENSIONS
    }
    // Todo módulo instala un APK de prueba en connectedAndroidTest; sin el runner, los que aún no
    // tienen pruebas instrumentadas fallan al arrancar la instrumentación.
    dependencies {
        add("androidTestImplementation", libs.findLibrary("androidx-test-runner").get())
        add("androidTestImplementation", libs.findLibrary("androidx-test-ext-junit").get())
    }
}
