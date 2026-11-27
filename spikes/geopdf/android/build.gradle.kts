plugins {
    id("com.android.application") version "8.11.1"     // same as gradle/libs.versions.toml
    id("org.jetbrains.kotlin.android") version "2.2.0"
}

android {
    namespace = "app.map123.spike.geopdf"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.map123.spike.geopdf"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1-spike"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // The parser source is shared verbatim with the JVM tests: proves it compiles for Android.
    sourceSets["main"].java.srcDir("../jvm/src/main/kotlin")
    // Test PDFs are copied here by run.sh (generated / downloaded, never committed).
    sourceSets["androidTest"].assets.srcDir("build/harness-assets")
    androidResources { noCompress += "pdf" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
