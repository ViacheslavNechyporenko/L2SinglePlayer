@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 06b: convert L2D geodata (geodata_src\*.l2d) to L2J (geodata_src\l2j\*.l2j), then install it (step 06).
for /d %%D in ("%~dp0..\tools\jdk-27*") do set "JDK=%%~fD"
if not defined JDK (
  echo JDK 27 not found in tools\ - run 01_setup.bat first.
  pause
  exit /b 1
)
"%JDK%\bin\java.exe" "%~dp0L2dToL2j.java" "%~dp0..\geodata_src" "%~dp0..\geodata_src\l2j" > "logs\06b_convert_l2d.log" 2>&1
type "logs\06b_convert_l2d.log"
findstr /c:"failed: 0" "logs\06b_convert_l2d.log" >nul
if errorlevel 1 (
  echo.
  echo Conversion had errors - not installing. Tell Claude.
  pause
  exit /b 1
)
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp006_geodata.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\06_geodata.log ====
) else (
  echo.
  echo ==== FINISHED. Restart the server - close both windows, run start_server.bat - then tell Claude "gotovo". ====
)
pause
