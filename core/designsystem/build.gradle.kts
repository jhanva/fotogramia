plugins {
    alias(libs.plugins.fotogramia.android.library)
    alias(libs.plugins.fotogramia.android.compose)
}

android {
    namespace = "dev.fotogramia.core.designsystem"
}

dependencies {
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
