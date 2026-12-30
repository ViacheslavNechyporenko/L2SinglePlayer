@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 34: the local AI model of the bots off. Undo: 34_llm_off_undo.bat.
echo A running model is not touched: the change works from the next start of the language models.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp034_llm_off.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\34_llm_off.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
