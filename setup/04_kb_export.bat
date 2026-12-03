@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 04: packing the datapack for the knowledge base (1-3 minutes)...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp004_kb_export.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\04_kb_export.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
