plugins {
    alias(libs.plugins.fotogramia.android.feature)
}

android {
    namespace = "dev.fotogramia.feature.export"
}

dependencies {
    androidTestImplementation(projects.core.testing)
    implementation(projects.core.common)
    implementation(projects.core.storage)
    implementation(projects.core.media)
    implementation(projects.engine.export)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
}
