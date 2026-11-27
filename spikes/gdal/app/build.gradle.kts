// Spike R-1 test app. Plain Java (no Kotlin/Compose) so the APK delta is GDAL only.
//   -PwithGdal=false        baseline APK without GDAL (for size deltas)
//   -PlegacyPackaging=true  store .so compressed in the APK (extractNativeLibs=true)
plugins {
    id("com.android.application") version "8.11.1" // same as gradle/libs.versions.toml
}

val withGdal = (findProperty("withGdal") ?: "true").toString().toBoolean()
val legacyPackaging = (findProperty("legacyPackaging") ?: "false").toString().toBoolean()

android {
    namespace = "app.map123.spike.gdal"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.map123.spike.gdal"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1-spike"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    sourceSets["main"].apply {
        if (!withGdal) {
            jniLibs.setSrcDirs(emptyList<String>())
            assets.setSrcDirs(emptyList<String>())
            java.setSrcDirs(listOf("src/baseline/java"))
        }
    }

    packaging {
        jniLibs.useLegacyPackaging = legacyPackaging
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    if (withGdal) implementation(files("libs/gdal.jar"))
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
