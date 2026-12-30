@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 30 undo: llm\slots_4b.txt back as it was before step 30.
echo The old number works from the next start of the language models.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp030_llm_slots.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\30_llm_slots.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
