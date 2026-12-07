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

dependencies {
    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
