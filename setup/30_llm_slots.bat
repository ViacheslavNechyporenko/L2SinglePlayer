@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 30: slots of the bot AI model 4B - 30_llm_slots.bat -Slots 1 or 30_llm_slots.bat -Slots 2.
echo The new number works from the next start of the language models.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp030_llm_slots.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\30_llm_slots.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
