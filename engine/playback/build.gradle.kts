plugins {
    alias(libs.plugins.fotogramia.android.library)
}

android {
    namespace = "dev.fotogramia.engine.playback"

    // Lógica pura de la medición de fluidez (análisis, geometría de cortes, escena sintética): la usan
    // la prueba instrumentada y las pruebas JVM, que así la verifican sin dispositivo. Solo entra en
    // los conjuntos de prueba; no forma parte de la biblioteca.
    sourceSets {
        getByName("test").kotlin.directories.add("src/fluidezCompartido/kotlin")
        getByName("androidTest").kotlin.directories.add("src/fluidezCompartido/kotlin")
    }
}

dependencies {
    api(projects.engine.timeline)
    implementation(libs.kotlinx.coroutines.android)
}

dependencies {
    testImplementation(libs.junit4)
    testImplementation(libs.truth)

    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
