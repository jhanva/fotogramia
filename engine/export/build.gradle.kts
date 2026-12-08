plugins {
    alias(libs.plugins.fotogramia.android.library)
}

android {
    namespace = "dev.fotogramia.engine.export"
}

dependencies {
    api(projects.engine.timeline)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)

    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
