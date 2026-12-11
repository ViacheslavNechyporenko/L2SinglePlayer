@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 25: engines of the voice helper - speech recognition whisper.cpp ~0.5 GB, speech piper and two Russian voices ~130 MB.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp025_voice.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\25_voice.log ====
) else (
  echo.
  echo ==== FINISHED. Start start_voice.bat next to the game. ====
)
pause
