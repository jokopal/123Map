# Preview 123Map di perangkat

## 1. Nyalakan Docker Desktop
Buka Docker Desktop dan tunggu statusnya "Running". Lalu bangun APK:

    powershell -File scripts\build.ps1

APK ada di `app\build\outputs\apk\debug\app-debug.apk`.

## 2. HP fisik
1. Aktifkan Developer options (ketuk Build number 7 kali).
2. Aktifkan USB debugging, atau Wireless debugging.
3. Install alat: `winget install Genymobile.scrcpy` (sudah menyertakan adb).
4. USB: colok kabel, setujui prompt di HP. Nirkabel: `adb pair <ip>:<port>` lalu `adb connect <ip>:<port>`.
5. Jalankan `powershell -File scripts\preview.ps1`. Skrip memasang APK (`adb install -r`) lalu membuka `scrcpy`.

## 3. Emulator (opsional)
Pakai Android Studio Device Manager, atau `emulator` CLI. Aktifkan Windows Hypervisor Platform
dan pilih system image `x86_64` API 36. Setelah emulator menyala, jalankan `scripts\preview.ps1`.
