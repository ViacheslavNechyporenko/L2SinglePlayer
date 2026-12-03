@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 15: siege machines cast 30 s instead of 5 min (skills 13 and 299, for the siege tests). Server stopped.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp015_siege_fast_cast.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\15_siege_fast_cast.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
