# Voice helper (09.12): harness of src\voice - pure functions, the engines end to end (piper -> 16 kHz -> whisper-server, no
# microphone), the helper in test mode against a stub of the bot server (no sound), the step 25 reference hashes against voice\.
# Then the server side (ADR-0037): VoiceServerTest on the module (src\aibots compiled against server\libs) - AiVoice and the AiMap
# delegate, its answers read by the helper's own parser and client.
# VoiceJobTest (29.12): the programs of the helper end with it when it is killed, exits or its console window is closed - on harmless
# processes of its own, no engines (about 40 s).
# -NoEngines: without the parts that need the engines in voice\ and without starting them; the last line says so.
# -DepsRoot: the folder with tools\jdk-27* and server\libs (a worktree has none) - the project by default.
# Compiles the helper and the tests with JDK 27 into the work folder and runs them. Needs the engines in voice\ (setup\25_voice.bat).
# Writes nothing into the project: everything goes to the work folder (default %TEMP%\l2bot_voice_test).
# The last line is one total: VOICE TEST: ALL OK, N (all parts). Exit code 0 = ALL OK.
param([string]$WorkDir = (Join-Path $env:TEMP 'l2bot_voice_test'), [string]$DepsRoot = '', [switch]$NoEngines)
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$jdkHome = Join-Path $DepsRoot 'tools\jdk-27+35'
if (-not (Test-Path (Join-Path $jdkHome 'bin\java.exe'))) {
  $jdkFound = Get-ChildItem (Join-Path $DepsRoot 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
  if (-not $jdkFound) { Write-Output ('VOICE TEST FAILED: no tools\jdk-27* in ' + $DepsRoot + ' (-DepsRoot)'); exit 1 }
  $jdkHome = $jdkFound.FullName
}
$javacExe = Join-Path $jdkHome 'bin\javac.exe'
$javaExe = Join-Path $jdkHome 'bin\java.exe'
$classDir = Join-Path $WorkDir 'classes'
$runDir = Join-Path $WorkDir 'run'
$jobDir = Join-Path $WorkDir 'job'
$modDir = Join-Path $WorkDir 'mod'
$serverTestDir = Join-Path $WorkDir 'server_test'
foreach ($dir in @($classDir, $runDir, $jobDir, $modDir, $serverTestDir)) {
  if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
  New-Item -ItemType Directory -Force $dir | Out-Null
}
$serverTestName = 'VoiceServerTest.java'
$sources = @(Get-ChildItem (Join-Path $projectDir 'src\voice\*.java') | ForEach-Object { $_.FullName }) + @(Get-ChildItem (Join-Path $PSScriptRoot '*.java') | Where-Object { $_.Name -ne $serverTestName } | ForEach-Object { $_.FullName })
Write-Output 'compile: helper + test'
& $javacExe -encoding UTF-8 -nowarn -d $classDir $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'VOICE TEST FAILED: does not compile'; exit 1 }

# Runs a Java test, shows its lines as they come (UTF-8) and returns its "ALL OK, N" count, or -1 when it failed.
function Invoke-L2VoicePart([string]$commandLine) {
  $okCount = -1
  $oldEncoding = [Console]::OutputEncoding
  [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
  try {
    cmd /c $commandLine | ForEach-Object {
      Write-Host $_
      if ($_ -match '^ALL OK, (\d+)$') { $okCount = [int]$Matches[1] }
    }
    if ($LASTEXITCODE -ne 0) { $okCount = -1 }
  }
  finally {
    [Console]::OutputEncoding = $oldEncoding
  }
  return $okCount
}

Write-Output '--- VoiceTest'
$helperCount = Invoke-L2VoicePart "`"$javaExe`" --enable-native-access=ALL-UNNAMED -Dstdout.encoding=UTF-8 -cp `"$classDir`" VoiceTest `"$projectDir`" `"$runDir`"$(if ($NoEngines) { ' no-engines' })"

Write-Output '--- VoiceJobTest'
$jobCount = Invoke-L2VoicePart "`"$javaExe`" --enable-native-access=ALL-UNNAMED -Dstdout.encoding=UTF-8 -cp `"$classDir`" VoiceJobTest `"$projectDir`" `"$jobDir`""

Write-Output 'compile: module (src\aibots) + VoiceServerTest'
$serverCount = -1
$libs = Join-Path $DepsRoot 'server\libs\*'
$modSources = Get-ChildItem (Join-Path $projectDir 'src\aibots\*.java') | ForEach-Object { $_.FullName }
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $modSources
if ($LASTEXITCODE -ne 0) {
  Write-Output 'VoiceServerTest: the module does not compile'
}
else {
  & $javacExe -proc:none -nowarn -encoding UTF-8 -d $serverTestDir -cp "$modDir;$libs;$classDir" (Join-Path $PSScriptRoot $serverTestName)
  if ($LASTEXITCODE -ne 0) {
    Write-Output 'VoiceServerTest: does not compile'
  }
  else {
    Write-Output '--- VoiceServerTest'
    $serverLog = Join-Path $WorkDir 'server_test_stderr.log'
    Push-Location $runDir
    try {
      $serverCount = Invoke-L2VoicePart "`"$javaExe`" -Dstdout.encoding=UTF-8 -cp `"$serverTestDir;$modDir;$libs;$classDir`" org.l2jmobius.gameserver.aibots.VoiceServerTest `"$projectDir`" 2>`"$serverLog`""
    }
    finally {
      Pop-Location
    }
    if ($serverCount -lt 0) { Write-Output ('stderr of VoiceServerTest: ' + $serverLog) }
  }
}

if (($helperCount -ge 0) -and ($jobCount -ge 0) -and ($serverCount -ge 0)) {
  Write-Output ('VOICE TEST: ALL OK, ' + ($helperCount + $jobCount + $serverCount) + $(if ($NoEngines) { ' (WITHOUT the engines: not a full run)' }))
  exit 0
}
Write-Output ('VOICE TEST FAILED: helper ' + $(if ($helperCount -ge 0) { 'ok' } else { 'FAILED' }) + ', job ' + $(if ($jobCount -ge 0) { 'ok' } else { 'FAILED' }) + ', server ' + $(if ($serverCount -ge 0) { 'ok' } else { 'FAILED' }))
exit 1
