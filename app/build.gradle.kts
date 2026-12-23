plugins {
    alias(libs.plugins.fotogramia.android.application)
    alias(libs.plugins.fotogramia.android.compose)
    alias(libs.plugins.fotogramia.android.hilt)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "dev.fotogramia.app"
    // Necesario para quitar los símbolos de depuración de las bibliotecas nativas al empaquetar.
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        applicationId = "dev.fotogramia.editor"
    }
    // Firma de publicación (Fase 5, bloque F). Los datos llegan solo por variables de entorno; nunca
    // se escriben en el repositorio ni en gradle.properties. Sin ellas, la versión de publicación se
    // firma con la clave de depuración, como hasta ahora (ver docs/RELEASE.md).
    val uploadKeystore = providers.environmentVariable("FOTOGRAMIA_KEYSTORE").orNull
    signingConfigs {
        if (uploadKeystore != null) {
            create("upload") {
                storeFile = file(uploadKeystore)
                storePassword = providers.environmentVariable("FOTOGRAMIA_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("FOTOGRAMIA_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("FOTOGRAMIA_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.designsystem)
    implementation(projects.core.media)
    implementation(projects.core.storage)
    implementation(projects.engine.export)
    implementation(projects.engine.playback)
    implementation(projects.engine.ai)
    implementation(projects.engine.speech)
    implementation(projects.feature.projects)
    implementation(projects.feature.editor)
    implementation(projects.feature.export)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(projects.benchmark)
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}
