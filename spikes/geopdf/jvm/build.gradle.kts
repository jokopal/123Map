plugins { kotlin("jvm") version "2.2.0" }

kotlin { jvmToolchain(17) }

dependencies {
    // main: NO dependencies on purpose -- the parser must run unchanged on Android (API 26+).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107")
    // Proxy for PdfBox-Android (com.tom_roush:pdfbox-android, a port of PDFBox 2.0.x). Test-only.
    testImplementation("org.apache.pdfbox:pdfbox:2.0.32")
}

tasks.test {
    systemProperty("geopdf.data", rootDir.resolve("../data").absolutePath)
    testLogging { events("passed", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    maxHeapSize = "512m"
}
