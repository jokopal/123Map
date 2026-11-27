# 123Map

Open-source native Android GIS survey app (Kotlin, Jetpack Compose). Licensed GPL-3.0-or-later.

## Build (Docker, from Windows)

Requires Docker Desktop running.

    powershell -File scripts\build.ps1
    powershell -File scripts\build.ps1 -Task test

APK output: `app\build\outputs\apk\debug\app-debug.apk`. See `docs\PREVIEW.md` to preview on a device.
