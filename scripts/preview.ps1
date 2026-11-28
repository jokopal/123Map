param(
    [string]$Apk = "$PSScriptRoot\..\app\build\outputs\apk\debug\app-debug.apk"
)

foreach ($tool in 'adb', 'scrcpy') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        Write-Host "Perintah $tool tidak ditemukan di PATH."
        Write-Host 'Install dengan: winget install Genymobile.scrcpy (sudah menyertakan adb), lalu buka terminal baru.'
        exit 1
    }
}

if (-not (Test-Path -LiteralPath $Apk)) {
    Write-Host "APK tidak ditemukan: $Apk. Jalankan scripts\build.ps1 dulu."
    exit 1
}

$devices = @(adb devices | Select-Object -Skip 1 | Where-Object { $_ -match '\tdevice$' })
if ($devices.Count -lt 1) {
    Write-Host 'Tidak ada perangkat terhubung. Lihat docs\PREVIEW.md (USB/Wireless debugging atau emulator).'
    exit 1
}

$out = (adb install -r "$Apk" 2>&1 | Out-String)
Write-Host $out
if ($LASTEXITCODE -ne 0) {
    if ($out -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
        Write-Host 'Aplikasi 123Map di HP ditandatangani kunci lain (versi lama), jadi tidak bisa di-update.'
        Write-Host 'Hapus sekali (data aplikasi di HP ikut terhapus), lalu jalankan skrip ini lagi:'
        Write-Host '    adb uninstall app.map123'
    }
    exit 1
}
adb shell am start -n app.map123/.MainActivity | Out-Null
scrcpy
