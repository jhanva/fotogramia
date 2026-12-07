plugins {
    alias(libs.plugins.fotogramia.jvm.library)
}

dependencies {
    api(projects.engine.model)
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
