plugins {
    alias(libs.plugins.fotogramia.android.library)
}

android {
    namespace = "dev.fotogramia.engine.timeline"
}

dependencies {
    api(projects.engine.model)
    api(projects.engine.rendering)
    api(libs.media3.transformer)
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
