@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 11: download Qwen3-8B (~5 GB) and measure its speed on this laptop. Close llama-server first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp011_llm_8b.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\11_llm_8b.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
