@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 33: the rates of the server without questions, for example
echo   33_server_rates.bat -Set "RateXp=10;RateSp=10;ADENA=10"
echo The step with a question for each rate is 16_rates.bat.
echo The new rates work from the next start of the server.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp033_server_rates.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\33_server_rates.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
