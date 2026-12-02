@echo off
chcp 65001 >nul
setlocal
set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "PYTHONIOENCODING=utf-8"

echo === RuBooks: Build monthly delta and publish to GitHub (UPDATES) + HuggingFace ===
echo Catalog dir: %ROOT%\catalog
echo.

python "%ROOT%\scripts\build_monthly_update.py" --catalog-dir "%ROOT%\catalog" --base-epoch "2026-12" --publish --repo "SaidAuita/RuBooks" --hf-repo "SaidAuitaKlg/RuBooks-Catalog" %*
echo.
if /I not "%NO_PAUSE%"=="1" pause
