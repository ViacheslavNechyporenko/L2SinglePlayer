@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 05: give admin rights to your character (character must be offline).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp005_admin.ps1" %*
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
