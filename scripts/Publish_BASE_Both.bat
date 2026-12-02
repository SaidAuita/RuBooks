@echo off
chcp 65001 >nul
setlocal
set "ROOT=%~dp0"
if "%ROOT:~-1%"=="\" set "ROOT=%ROOT:~0,-1%"
set "PYTHONIOENCODING=utf-8"

echo === RuBooks: Rebuild FULL BASE DBs and publish to GitHub (BASE) + HuggingFace ===
python "%ROOT%\scripts\package_catalog_release.py" --with-400q25 --catalog-dir "%ROOT%\catalog" --out-dir "c:\_CODE\Android\RuBooks\releases"
if errorlevel 1 goto :end
powershell -NoProfile -ExecutionPolicy Bypass -File "c:\_CODE\Android\RuBooks\scripts\build_release.ps1" -PublishBase
if errorlevel 1 goto :end
python "%ROOT%\scripts\publish_huggingface.py" --repo-id "SaidAuitaKlg/RuBooks-Catalog" --releases-dir "c:\_CODE\Android\RuBooks\releases"
:end
echo.
if /I not "%NO_PAUSE%"=="1" pause
