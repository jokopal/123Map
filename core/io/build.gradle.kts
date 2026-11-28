plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.map123.core.io"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

tasks.withType<Test>().configureEach {
    if (name.contains("Release")) enabled = false
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:storage"))
    implementation(project(":core:geo"))

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
