@echo off
chcp 65001 >nul
setlocal
set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "PYTHONIOENCODING=utf-8"

echo === RuBooks: Ежемесячная дельта + публикация в GitHub (UPDATES) ===
echo Базовая папка: %ROOT%\catalog
echo.

python "%ROOT%\scripts\build_monthly_update.py" --catalog-dir "%ROOT%\catalog" --base-epoch "2026-12" --publish %*
echo.
pause
