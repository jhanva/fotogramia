plugins {
    alias(libs.plugins.fotogramia.android.library)
    alias(libs.plugins.fotogramia.android.models)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.fotogramia.engine.ai"
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.litert)
    implementation(libs.litert.gpu)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.truth)
}
