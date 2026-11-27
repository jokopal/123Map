param(
    [string]$Task = "assembleDebug"
)

docker info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Docker Desktop belum berjalan. Buka Docker Desktop, tunggu sampai statusnya "Running", lalu ulangi.'
    exit 1
}

Push-Location "$PSScriptRoot\.."
try {
    docker compose run --rm build ./gradlew $Task.Split(' ')
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
