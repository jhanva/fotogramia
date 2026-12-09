plugins {
    `kotlin-dsl`
}

group = "dev.fotogramia.buildlogic"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

dependencies {
    compileOnly(libs.android.gradle.plugin)
    compileOnly(libs.kotlin.gradle.plugin)
    compileOnly(libs.compose.gradle.plugin)
    compileOnly(libs.ksp.gradle.plugin)
    compileOnly(libs.hilt.gradle.plugin)
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "fotogramia.android.application"
            implementationClass = "AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "fotogramia.android.library"
            implementationClass = "AndroidLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = "fotogramia.android.compose"
            implementationClass = "AndroidComposeConventionPlugin"
        }
        register("androidHilt") {
            id = "fotogramia.android.hilt"
            implementationClass = "AndroidHiltConventionPlugin"
        }
        register("androidFeature") {
            id = "fotogramia.android.feature"
            implementationClass = "AndroidFeatureConventionPlugin"
        }
        register("androidModels") {
            id = "fotogramia.android.models"
            implementationClass = "AndroidModelsConventionPlugin"
        }
        register("jvmLibrary") {
            id = "fotogramia.jvm.library"
            implementationClass = "JvmLibraryConventionPlugin"
        }
    }
}
