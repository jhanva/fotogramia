pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "fotogramia"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":app")
include(":benchmark")
include(":core:common")
include(":core:designsystem")
include(":core:storage")
include(":core:media")
include(":core:testing")
include(":feature:projects")
include(":feature:editor")
include(":feature:export")
include(":engine:model")
include(":engine:rendering")
include(":engine:timeline")
include(":engine:playback")
include(":engine:export")
include(":engine:ai")
include(":engine:speech")
