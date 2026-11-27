plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:model"))
    implementation(libs.geographiclib)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
