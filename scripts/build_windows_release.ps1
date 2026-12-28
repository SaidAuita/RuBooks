param(
    [string]$CopyToDir = "Z:\0\RuBooks\releases\windows",
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$gradleText = Get-Content (Join-Path $root "app\build.gradle.kts") -Raw
if ($gradleText -match 'versionName\s*=\s*"([^"]+)"') {
    $version = $Matches[1]
} else {
    throw "Cannot detect versionName in app/build.gradle.kts"
}
$versionCode = if ($gradleText -match 'versionCode\s*=\s*(\d+)') { $Matches[1] } else { "197" }

# Автосинхронизация версии в desktop/BuildConfig.kt и desktop/build.gradle.kts (строго UTF-8 без BOM)
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$desktopBuildConfig = Join-Path $root "desktop\src\main\kotlin\com\rubooks\app\BuildConfig.kt"
if (Test-Path $desktopBuildConfig) {
    $bc = [System.IO.File]::ReadAllText($desktopBuildConfig, $utf8NoBom)
    $bc = $bc -replace 'VERSION_CODE:\s*Int\s*=\s*\d+', "VERSION_CODE: Int = $versionCode"
    $bc = $bc -replace 'VERSION_NAME:\s*String\s*=\s*"[^"]+"', "VERSION_NAME: String = `"$version`""
    [System.IO.File]::WriteAllText($desktopBuildConfig, $bc, $utf8NoBom)
}
$desktopGradle = Join-Path $root "desktop\build.gradle.kts"
if (Test-Path $desktopGradle) {
    $dg = [System.IO.File]::ReadAllText($desktopGradle, $utf8NoBom)
    $dg = $dg -replace 'packageVersion\s*=\s*"[^"]+"', "packageVersion = `"$version.0`""
    [System.IO.File]::WriteAllText($desktopGradle, $dg, $utf8NoBom)
}

Write-Host "=== Building RuBooks Windows 11 Release v$version ==="
$tasks = @()
if (-not $SkipTests) {
    $tasks += ":desktop:test"
    $tasks += ":app:testDebugUnitTest"
}
$tasks += ":desktop:createReleaseDistributable"
$tasks += ":desktop:packageReleaseMsi"
$tasks += ":desktop:packageReleaseExe"

& .\gradlew.bat @tasks --no-daemon
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$winOutDir = Join-Path $root "releases\windows"
New-Item -ItemType Directory -Force -Path $winOutDir | Out-Null

# Очистка старых артефактов и папок Windows
Get-ChildItem -Path $winOutDir -Filter "RuBooks-v*-Win11*" -File -ErrorAction SilentlyContinue | Remove-Item -Force
Get-ChildItem -Path $winOutDir -Filter "RuBooks-v*" -Directory -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue

$builtAppDir = Join-Path $root "desktop\build\compose\binaries\main-release\app\RuBooks"
$builtMsi = Get-ChildItem (Join-Path $root "desktop\build\compose\binaries\main-release\msi") -Filter "*.msi" | Select-Object -First 1
$builtExe = Get-ChildItem (Join-Path $root "desktop\build\compose\binaries\main-release\exe") -Filter "*.exe" | Select-Object -First 1

if (-not (Test-Path (Join-Path $builtAppDir "RuBooks.exe"))) {
    throw "Packaged RuBooks.exe not found in $builtAppDir"
}

# 1. Закрываем запущенный RuBooks.exe (если занят) и всегда пишем в одну папку RuBooks\RuBooks.exe
$running = Get-Process -Name "RuBooks" -ErrorAction SilentlyContinue
if ($running) {
    Write-Host "Stopping running RuBooks.exe before updating $winOutDir\RuBooks..."
    $running | Stop-Process -Force -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 800
}
$readyAppDir = Join-Path $winOutDir "RuBooks"
New-Item -ItemType Directory -Force -Path $readyAppDir | Out-Null
Get-ChildItem -Path $readyAppDir -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -ne "data" -and $_.Name -ne ".portable" } | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
Copy-Item -Path (Join-Path $builtAppDir "*") -Destination $readyAppDir -Recurse -Force

# 2. Упаковываем Portable ZIP (с файлом-маркером .portable для автономного хранения данных рядом с RuBooks.exe)
$portableStaging = Join-Path $root "desktop\build\compose\tmp\portable_staging"
if (Test-Path $portableStaging) { Remove-Item $portableStaging -Recurse -Force }
New-Item -ItemType Directory -Force -Path $portableStaging | Out-Null
$portableInner = Join-Path $portableStaging "RuBooks"
Copy-Item -Path $builtAppDir -Destination $portableInner -Recurse -Force
Set-Content -Path (Join-Path $portableInner ".portable") -Value "RuBooks Portable Mode (stores settings, databases and cache in .\data\)" -Encoding UTF8
$portableZip = Join-Path $winOutDir "RuBooks-v$version-Win11-Portable.zip"
Compress-Archive -Path $portableInner -DestinationPath $portableZip -CompressionLevel Optimal -Force
Remove-Item $portableStaging -Recurse -Force

# 3. Копируем установщики Setup EXE и MSI
$destSetupExe = Join-Path $winOutDir "RuBooks-v$version-Win11-Setup.exe"
$destMsi = Join-Path $winOutDir "RuBooks-v$version-Win11.msi"
if ($builtExe) { Copy-Item $builtExe.FullName $destSetupExe -Force }
if ($builtMsi) { Copy-Item $builtMsi.FullName $destMsi -Force }

Write-Host "Windows 11 artifacts ready in $winOutDir :"
Get-ChildItem $winOutDir | Select-Object Name, Mode, @{N='SizeMB';E={[math]::Round($_.Length/1MB, 2)}} | Format-Table -AutoSize

# 4. Дублируем на Z:\0\RuBooks\releases\windows при доступности диска Z:
if ($CopyToDir) {
    $driveRoot = [System.IO.Path]::GetPathRoot($CopyToDir)
    if ($driveRoot -and (Test-Path $driveRoot)) {
        New-Item -ItemType Directory -Force -Path $CopyToDir | Out-Null
        Get-ChildItem -Path $CopyToDir -Filter "RuBooks-v*-Win11*" -File -ErrorAction SilentlyContinue | Remove-Item -Force
        Copy-Item $portableZip (Join-Path $CopyToDir (Split-Path $portableZip -Leaf)) -Force
        if (Test-Path $destSetupExe) { Copy-Item $destSetupExe (Join-Path $CopyToDir (Split-Path $destSetupExe -Leaf)) -Force }
        if (Test-Path $destMsi) { Copy-Item $destMsi (Join-Path $CopyToDir (Split-Path $destMsi -Leaf)) -Force }
        Write-Host "Mirrored Windows 11 installers & Portable ZIP to $CopyToDir"
    }
}
