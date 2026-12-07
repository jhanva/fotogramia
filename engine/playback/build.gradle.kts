plugins {
    alias(libs.plugins.fotogramia.android.library)
}

android {
    namespace = "dev.fotogramia.engine.playback"
}

dependencies {
    api(projects.engine.timeline)
    implementation(libs.kotlinx.coroutines.android)
}
