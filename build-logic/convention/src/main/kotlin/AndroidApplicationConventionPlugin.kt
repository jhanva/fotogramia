import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register

class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.application")
        extensions.configure<ApplicationExtension> {
            configureAndroidCommon(this)
            defaultConfig {
                targetSdk = libs.intVersion("sdk-target")
                versionCode = libs.intVersion("app-versionCode")
                versionName = libs.findVersion("app-versionName").get().requiredVersion
                // ADR-0007: arm64 para producción y x86_64 para el emulador.
                ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
            }
        }
        extensions.configure<ApplicationAndroidComponentsExtension> {
            onVariants { variant ->
                val name = variant.name.replaceFirstChar { it.uppercase() }
                val verify = tasks.register<VerifyManifestPermissionsTask>("verify${name}ManifestPermissions") {
                    mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                    forbiddenPermissions.set(FORBIDDEN_PERMISSIONS)
                    report.set(layout.buildDirectory.file("reports/permissions/${variant.name}.txt"))
                }
                tasks.named("check") { dependsOn(verify) }
                tasks.matching { it.name == "assemble$name" || it.name == "bundle$name" }.configureEach { dependsOn(verify) }
            }
        }
    }

    private companion object {
        val FORBIDDEN_PERMISSIONS = listOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
        )
    }
}
