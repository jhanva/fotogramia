plugins {
    alias(libs.plugins.fotogramia.android.library)
}

android {
    namespace = "dev.fotogramia.engine.rendering"
}

dependencies {
    api(projects.engine.model)
    api(libs.media3.effect)
    api(libs.media3.common)
    implementation(projects.engine.ai)
    testImplementation(libs.junit4)
    testImplementation(libs.truth)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.truth)
}
