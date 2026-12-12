@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 27 undo: removes the Python 3.15.3 that step 27 installed; a Python you installed yourself is never touched.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp027_python.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\27_python.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\27_python.log ====
)
pause
