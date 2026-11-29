param(
    [switch]$Publish,
    [string]$Notes = ""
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

Write-Host "Building RuBooks v$version..."
& .\gradlew.bat testDebugUnitTest assembleRelease --no-daemon
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$releasesDir = Join-Path $root "releases"
New-Item -ItemType Directory -Force -Path $releasesDir | Out-Null

$srcApk = Join-Path $root "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $srcApk)) {
    throw "Release APK not found at $srcApk"
}

$dstApk = Join-Path $releasesDir "RuBooks-v$version.apk"
Copy-Item -Force $srcApk $dstApk
$mb = [math]::Round((Get-Item $dstApk).Length / 1MB, 2)
Write-Host "Saved release APK: $dstApk ($mb MB)"

if ($Publish) {
    $ghCmd = Get-Command gh -ErrorAction SilentlyContinue
    $ghExe = if ($ghCmd) { $ghCmd.Source } elseif (Test-Path "C:\Program Files\GitHub CLI\gh.exe") { "C:\Program Files\GitHub CLI\gh.exe" } else { throw "GitHub CLI (gh) not found" }
    $tag = "v$version"
    $relNotes = if ($Notes) { $Notes } else { "Сборка RuBooks $tag" }
    & $ghExe release create $tag "$dstApk#RuBooks-v$version.apk" --title "RuBooks $tag" --notes $relNotes
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
