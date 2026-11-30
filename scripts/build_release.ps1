param(
    [switch]$Publish,
    [switch]$PackageDatabases,
    [switch]$IncludeDatabases,
    [string]$Notes = ""
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if ($PackageDatabases) {
    Write-Host "Packaging latest catalog & covers databases into releases\..."
    python (Join-Path $root "scripts\package_catalog_release.py")
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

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

Get-ChildItem -Path $releasesDir -Filter "RuBooks-v*.apk" -ErrorAction SilentlyContinue | Remove-Item -Force
$dstApk = Join-Path $releasesDir "RuBooks-v$version.apk"
Copy-Item -Force $srcApk $dstApk
$mb = [math]::Round((Get-Item $dstApk).Length / 1MB, 2)
Write-Host "Saved release APK: $dstApk ($mb MB)"

if ($Publish) {
    $ghCmd = Get-Command gh -ErrorAction SilentlyContinue
    $ghExe = if ($ghCmd) { $ghCmd.Source } elseif (Test-Path "C:\Program Files\GitHub CLI\gh.exe") { "C:\Program Files\GitHub CLI\gh.exe" } else { throw "GitHub CLI (gh) not found" }
    $tag = "v$version"
    $relNotes = if ($Notes) { $Notes } else { "Сборка RuBooks $tag" }
    $assets = @("$dstApk#RuBooks-v$version.apk")
    if ($IncludeDatabases -or $PackageDatabases) {
        $catDb = Join-Path $releasesDir "rubooks_catalog.db"
        $covDb = Join-Path $releasesDir "covers.db"
        if (-not (Test-Path $catDb) -or -not (Test-Path $covDb)) {
            throw "Expected databases not found in $releasesDir. Run with -PackageDatabases first."
        }
        $assets += "$catDb#rubooks_catalog.db"
        $assets += "$covDb#covers.db"
    }
    & $ghExe release create $tag @assets --title "RuBooks $tag" --notes $relNotes
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
