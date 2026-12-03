param(
    [string]$DestDir = "w:\_CODE_BIG\Audiobook_base",
    [string]$JabookRoot = "c:\_CODE\Android\jabook",
    [string]$RuBooksScriptsDir = "c:\_CODE\Android\RuBooks\scripts",
    [switch]$IncludeRawCovers
)

$ErrorActionPreference = "Stop"

$srcCatalog = Join-Path $JabookRoot "catalog"
$srcDb = Join-Path $srcCatalog "rubooks_catalog.db"
if (-not (Test-Path $srcDb)) {
    $srcDb = Join-Path $srcCatalog "jabook_catalog.db"
}
$srcProfile = Join-Path $srcCatalog "chrome_profile"
$srcCovers = Join-Path $srcCatalog "covers"
$srcParser = Join-Path $JabookRoot "src\rutracker_parser"
$srcExt = Join-Path $JabookRoot "chrome_extension"

if (-not (Test-Path $srcDb)) { throw "Не найдена база парсера: $srcDb" }
if (-not (Test-Path $srcParser)) { throw "Не найден код парсера: $srcParser" }
if (-not (Test-Path $srcExt)) { throw "Не найдено расширение Chrome: $srcExt" }

# Verify destination drive space
$rootDrive = Split-Path -Qualifier $DestDir
$driveLetter = $rootDrive.TrimEnd(':')
$driveInfo = Get-PSDrive -Name $driveLetter -ErrorAction SilentlyContinue
if ($driveInfo) {
    $freeBytes = $driveInfo.Free
    $needBytes = (Get-Item $srcDb).Length + 120MB
    if ($IncludeRawCovers -and (Test-Path $srcCovers)) {
        Write-Host "Подсчёт размера исходных обложек ($srcCovers)..."
        $coversSize = (Get-ChildItem -File $srcCovers | Measure-Object -Property Length -Sum).Sum
        $needBytes += $coversSize
    }
    $freeGB = [math]::Round($freeBytes / 1GB, 2)
    $needGB = [math]::Round($needBytes / 1GB, 2)
    Write-Host "Диск ${driveLetter}: свободно $freeGB ГБ, требуется ~ $needGB ГБ."
    if ($freeBytes -lt $needBytes) {
        throw "Недостаточно места на диске ${driveLetter}: (свободно $freeGB ГБ, нужно $needGB ГБ). Освободите место или укажите другой диск через -DestDir."
    }
}

Write-Host "Создаю структуру $DestDir..."
New-Item -ItemType Directory -Force -Path $DestDir | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $DestDir "src") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $DestDir "scripts") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $DestDir "catalog") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $DestDir "catalog\covers") | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $DestDir "catalog\updates") | Out-Null

# Copy clean Python parser source (without __pycache__)
$dstParser = Join-Path $DestDir "src\rutracker_parser"
if (Test-Path $dstParser) { Remove-Item -Recurse -Force $dstParser }
Copy-Item -Recurse -Force $srcParser $dstParser
Get-ChildItem -Recurse -Directory $dstParser -Filter "__pycache__" | Remove-Item -Recurse -Force

# Copy Chrome extension
$dstExt = Join-Path $DestDir "chrome_extension"
if (Test-Path $dstExt) { Remove-Item -Recurse -Force $dstExt }
Copy-Item -Recurse -Force $srcExt $dstExt

# Copy scripts
Copy-Item -Force (Join-Path $RuBooksScriptsDir "build_monthly_update.py") (Join-Path $DestDir "scripts\build_monthly_update.py")
Copy-Item -Force (Join-Path $RuBooksScriptsDir "package_catalog_release.py") (Join-Path $DestDir "scripts\package_catalog_release.py")
Copy-Item -Force (Join-Path $RuBooksScriptsDir "publish_huggingface.py") (Join-Path $DestDir "scripts\publish_huggingface.py")
Copy-Item -Force (Join-Path $RuBooksScriptsDir "Publish_Monthly_Update.bat") (Join-Path $DestDir "Publish_Monthly_Update.bat")

# Write standalone Update_New_Books.bat (strictly UTF-8 without BOM + CRLF for cmd.exe)
$batContent = @"
@echo off
chcp 65001 >nul
setlocal
set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "PYTHONPATH=%ROOT%\src"
set "PYTHONIOENCODING=utf-8"

echo === RuBooks: Update new books from RuTracker ===
echo Open Chrome with RuBooks RuTracker Bridge extension and sign in if prompted.
echo.

python -m rutracker_parser desktop --stage update --no-zip --catalog-dir "%ROOT%\catalog" %*
echo.
if /I not "%NO_PAUSE%"=="1" pause
"@
$batContent = ($batContent -replace "`r?`n", "`r`n")
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText((Join-Path $DestDir "Update_New_Books.bat"), $batContent, $utf8NoBom)

# Copy database & Chrome profile & watermark
Copy-Item -Force $srcDb (Join-Path $DestDir "catalog\rubooks_catalog.db")
if (Test-Path $srcProfile) {
    $dstProfile = Join-Path $DestDir "catalog\chrome_profile"
    if (Test-Path $dstProfile) { Remove-Item -Recurse -Force $dstProfile }
    Copy-Item -Recurse -Force $srcProfile $dstProfile
}
$srcWm = Join-Path $srcCatalog "export_watermark.db"
if (Test-Path $srcWm) {
    Copy-Item -Force $srcWm (Join-Path $DestDir "catalog\export_watermark.db")
} else {
    Write-Host "Инициализирую export_watermark.db в новой папке..."
    python (Join-Path $DestDir "scripts\build_monthly_update.py") --catalog-dir (Join-Path $DestDir "catalog") --init-watermark
}

if ($IncludeRawCovers -and (Test-Path $srcCovers)) {
    Write-Host "Копирую исходные обложки (covers/)..."
    robocopy $srcCovers (Join-Path $DestDir "catalog\covers") /E /NFL /NDL /NJH /NJS /MT:8 | Out-Null
}

Write-Host ""
Write-Host "Готово! Автономная папка парсера развернута в: $DestDir"
Write-Host "Ежемесячный цикл:"
Write-Host "  1. Запустить Update_New_Books.bat (авторизация в Chrome -> сбор новинок)"
Write-Host "  2. Запустить Publish_Monthly_Update.bat (сборка дельты + авто-кумулятив раз в 6 мес. + загрузка в GitHub UPDATES)"
