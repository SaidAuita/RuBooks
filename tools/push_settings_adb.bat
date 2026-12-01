@echo off
chcp 65001 >nul
if "%~1"=="" (
  echo Перетащите файл rubooks-settings-*.json на этот .bat или передайте путь аргументом:
  echo   push_settings_adb.bat rubooks-settings-2026-12-01.json
  pause
  exit /b 1
)
set ADB_EXE=adb
if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" (
  set "ADB_EXE=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
)
"%ADB_EXE%" push "%~1" /sdcard/Download/
if errorlevel 1 (
  echo Ошибка копирования. Проверьте отладку по USB на телефоне.
  pause
  exit /b 1
)
echo Файл скопирован в Download телефона. Откройте RuBooks -^> Настройки -^> Общие настройки -^> Импорт JSON.
pause
