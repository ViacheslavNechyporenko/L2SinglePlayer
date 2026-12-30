@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 39: order bots for the world, without questions. They come with the first live player.
echo   39_population.bat                                       - what is ordered, nothing is changed
echo   39_population.bat -Bots 60 -First 15 -Wave 4 -Pause 7   - 60 bots: 15 at once, then waves of 1-4 about 7 minutes apart
echo   39_population_undo.bat                                  - no new bots
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp039_population.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\39_population.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
