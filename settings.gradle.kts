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
        // JitPack only for the USB serial driver (MIT); nothing else may resolve from it.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.mik3y") }
        }
    }
}

rootProject.name = "123Map"
include(":app")
include(":core:model")
include(":core:geo")
include(":core:designsystem")
include(":core:storage")
include(":core:io")
include(":core:raster")
include(":feature:map")
include(":feature:collect")
include(":gnss:nmea")
include(":gnss:transport")
include(":gnss:ntrip")
