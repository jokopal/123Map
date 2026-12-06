plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.map123"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "app.map123"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    // Fixed debug key (public Android debug credentials, not a release key). Docker builds run in throwaway
    // containers, so without this every build got a new key and could not update the installed app.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("config/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The licence texts the app shows are the repository's own files, so they cannot drift apart.
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("licenses"))

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    jvmToolchain(17)
}

val copyLicenses by tasks.registering(Copy::class) {
    from(rootProject.file("NOTICE")) { rename { "NOTICE.txt" } }
    from(rootProject.file("LICENSE")) { rename { "GPL-3.0.txt" } }
    into(layout.buildDirectory.dir("licenses/licenses"))
}
tasks.named("preBuild") { dependsOn(copyLicenses) }

// Compose test manifest is debugImplementation only, so release unit tests cannot
// resolve ComponentActivity; run unit tests on the debug variant only.
tasks.withType<Test>().configureEach {
    if (name.contains("Release")) enabled = false
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":feature:map"))
    implementation(project(":feature:collect"))
    implementation(project(":core:io"))
    implementation(project(":core:raster"))
    implementation(project(":gnss:transport"))
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(project(":core:geo"))
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.exifinterface)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
