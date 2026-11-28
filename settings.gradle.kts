pluginManagement {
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

rootProject.name = "123Map"
include(":app")
include(":core:model")
include(":core:geo")
include(":core:designsystem")
include(":feature:map")
include(":gnss:nmea")
include(":gnss:transport")
include(":gnss:ntrip")
