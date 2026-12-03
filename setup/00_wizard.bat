@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
rem The setup wizard: one window with the steps of the installation, what is missing for each and what to press.
rem Step 23 started from the wizard replaces this .bat too while cmd waits for the wizard, and cmd reads a .bat as it goes:
rem everything from here to the end is one block.
(
powershell -NoProfile -ExecutionPolicy Bypass -STA -File "%~dp000_wizard.ps1" %*
exit /b
)
