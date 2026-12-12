@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 25 undo: remove the voice helper engines - the folder voice, your voice\voice.ini stays. Close the voice helper first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp025_voice_undo.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\25_voice_undo.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
