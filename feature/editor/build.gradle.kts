plugins {
    alias(libs.plugins.fotogramia.android.feature)
}

android {
    namespace = "dev.fotogramia.feature.editor"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.storage)
    implementation(projects.core.media)
    implementation(projects.engine.playback)
    implementation(libs.androidx.activity.compose)
}
