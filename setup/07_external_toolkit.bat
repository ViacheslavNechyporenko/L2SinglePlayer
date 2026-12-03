@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 07: clone l2j-interlude-toolkit (tools only) into external\
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp007_external_toolkit.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\07_external_toolkit.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
