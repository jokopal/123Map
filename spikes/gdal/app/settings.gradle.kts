// Standalone throwaway project for spike R-1. NOT included in the main settings.gradle.kts.
// Built by spikes/gdal/scripts/build-apk.sh with the repo's Gradle wrapper.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "gdal-spike"
