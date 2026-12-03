@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
rem Re-launch elevated: editing the hosts file needs admin rights (Windows will ask to confirm).
net session >nul 2>&1
if %errorlevel% neq 0 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp003_client.ps1" -Remove
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\03_client.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
