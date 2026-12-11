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
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Firma de depuración mientras no exista keystore de publicación (Fase 5).
            signingConfig = signingConfigs.getByName("debug")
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
}
