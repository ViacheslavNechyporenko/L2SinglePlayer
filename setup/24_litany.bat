@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 24: the litany layer for Claude Code and Codex - .claude, .codex, docs\litany, tools\litany from setup\litany. Other: 24_litany.bat -Force / -Propose.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp024_litany.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\24_litany.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\24_litany.log ====
)
pause
