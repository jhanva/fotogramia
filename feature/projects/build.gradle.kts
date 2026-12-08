plugins {
    alias(libs.plugins.fotogramia.android.feature)
}

android {
    namespace = "dev.fotogramia.feature.projects"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.storage)
    implementation(projects.core.media)
}
