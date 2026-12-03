@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
net session >nul 2>&1
if %errorlevel% neq 0 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
echo Step 03b: unlock client\system (stop leftover game processes and GameGuard driver), then rename it to system_orig.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp003b_unlock_client.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\03b_unlock_client.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
