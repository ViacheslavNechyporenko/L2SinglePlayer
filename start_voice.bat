@echo off
cd /d "%~dp0"
rem Voice helper next to the game client: hold the key in the game window and speak; the companions' lines are read aloud.
rem Settings: voice\voice.ini. Engines: setup\25_voice.bat. Journal: voice\logs\helper.log. Close this window to stop the helper and its speech recognition.
rem The game client always runs as administrator, and Windows hides the key and the game window from a program without the same rights:
rem so this file asks for administrator rights on every start - it starts itself again elevated and this window closes.
rem One helper at a time: a second one started next to a running helper says so and exits.
setlocal
chcp 65001 >nul
net session >nul 2>&1
if not errorlevel 1 goto elevated
if /i "%~1"=="--elevated" goto norights
echo The voice helper needs administrator rights - the game runs as administrator.
echo Answer Yes in the Windows window that opens now.
set "SELF=%~f0"
set "SELF=%SELF:'=''%"
powershell -NoProfile -ExecutionPolicy Bypass -Command "try { Start-Process -FilePath '%SELF%' -ArgumentList '--elevated' -Verb RunAs -ErrorAction Stop; exit 0 } catch { exit 1 }"
if errorlevel 1 goto refused
exit /b 0

:norights
echo Windows did not confirm administrator rights - the helper checks them itself, see its first lines.

:elevated
set "JDK=%~dp0tools\jdk-27+35\bin"
if not exist "%JDK%\java.exe" for /d %%D in ("tools\jdk-27*") do set "JDK=%%~fD\bin"
set "MISSING="
for %%F in ("voice\whisper\Release\whisper-server.exe" "voice\whisper\ggml-small.bin" "voice\piper\piper.exe" "voice\voices\ru_RU-irina-medium.onnx" "voice\voices\ru_RU-irina-medium.onnx.json" "voice\voices\ru_RU-ruslan-medium.onnx" "voice\voices\ru_RU-ruslan-medium.onnx.json") do if not exist %%F set "MISSING=%%~F"
if defined MISSING goto noengines
if not exist "%JDK%\java.exe" goto nojdk
if not exist "voice\helper" mkdir "voice\helper"
"%JDK%\javac.exe" -encoding UTF-8 -nowarn -d "voice\helper" "src\voice\VoiceHelper.java" "src\voice\VoiceNet.java" "src\voice\VoiceSpeech.java" "src\voice\VoiceDiag.java" "src\voice\VoiceEngine.java"
if errorlevel 1 goto nocompile
"%JDK%\java.exe" --enable-native-access=ALL-UNNAMED -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "voice\helper" VoiceHelper "%~dp0."
set "CODE=%errorlevel%"
if "%CODE%"=="0" exit /b 0
echo.
echo The voice helper stopped - exit code %CODE%. See the lines above and voice\logs\helper.log.
pause
exit /b %CODE%

:refused
echo Administrator rights were not given - the voice helper is not started.
echo Without them the key does not work in the game window. Run start_voice.bat again and answer Yes.
pause
exit /b 1

:noengines
echo Voice engines are missing - %MISSING%
echo run setup\25_voice.bat
pause
exit /b 1

:nojdk
echo Java is missing - %JDK%\java.exe. Run setup\01_setup.bat first.
pause
exit /b 1

:nocompile
echo The voice helper does not compile - see the lines above.
pause
exit /b 1
