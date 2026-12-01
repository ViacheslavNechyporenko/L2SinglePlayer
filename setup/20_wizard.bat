@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
rem The setup wizard: one window with the steps of the installation, what is missing for each and what to press.
powershell -NoProfile -ExecutionPolicy Bypass -STA -File "%~dp020_wizard.ps1" %*
