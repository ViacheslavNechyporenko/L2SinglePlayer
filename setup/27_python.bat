@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 27: Python 3.15.3 from python.org for this Windows user - for step 12 and step 24. Other: 27_python.bat -BesideOld.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp027_python.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\27_python.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\27_python.log ====
)
pause
