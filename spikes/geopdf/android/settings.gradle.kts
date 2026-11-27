// Throwaway on-device harness for spike R-2 (GeoPDF). NOT part of the main build.
// Build: spikes/geopdf/run.sh android   Run (needs a device/emulator): see docs/spikes/2026-geopdf.md
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "geopdf-harness"
