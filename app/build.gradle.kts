plugins {
    alias(libs.plugins.fotogramia.android.application)
    alias(libs.plugins.fotogramia.android.compose)
}

android {
    namespace = "dev.fotogramia.app"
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
    implementation(projects.core.designsystem)
    implementation(projects.engine.export)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material3)
}
