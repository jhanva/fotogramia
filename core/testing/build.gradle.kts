plugins {
    alias(libs.plugins.fotogramia.android.library)
}

// Apoyo exclusivo para pruebas instrumentadas: genera medios sintéticos en el dispositivo.
// Ningún módulo de producción depende de él.
android {
    namespace = "dev.fotogramia.core.testing"
}

dependencies {
    api(projects.engine.export)
    implementation(libs.androidx.test.runner)
}
