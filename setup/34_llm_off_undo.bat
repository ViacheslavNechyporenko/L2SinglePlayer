@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 34 undo: the local AI model of the bots on again.
echo The change works from the next start of the language models.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp034_llm_off.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\34_llm_off.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
