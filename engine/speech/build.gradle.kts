plugins {
    alias(libs.plugins.fotogramia.android.library)
}

android {
    namespace = "dev.fotogramia.engine.speech"
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        // ADR-0007: arm64 para producción y x86_64 para el emulador.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
}

dependencies {
    api(projects.engine.ai)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)

    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.truth)
}
