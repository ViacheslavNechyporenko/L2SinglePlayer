# Step 12 (R5-K): quest walkthroughs from l2db.ru -> kb\l2db_quests.json (the bots read them as help: "walkthrough (l2db.ru)", in Russian).
#  - runs kb\tools\l2db_import.py with Python 3 of this PC (setup\27_python_find.ps1: python in PATH, py -3, the Python of step 27,
#    the user's .venv, the registry - any 3.x); none found - runs step 27 (setup\27_python.ps1, it installs Python 3.15.3) and looks
#    again; without 27_python_find.ps1 next to it - py -3, python or the user's .venv as before. Only the standard library;
#  - the python is started by its path, the arguments apart (a path with a space or Cyrillic letters works);
#  - polite: one page every 2 s; pages are cached in kb\source\l2db\quests, so a re-run downloads only what is missing
#    (Ctrl+C is safe - run again to continue); ~343 quests = about 12 minutes the first time;
#  - after it: setup\09_build_bots.bat copies kb\*.json to the server (or copy kb\l2db_quests.json to server\game\data\aibots\kb);
#    10.12 (owner's quiz): when this step copied the json to the server, its line in the build record (server\setup_state\bots_built.txt,
#    setup\09_build_record.ps1) is updated - the wizard keeps step 09 "built". Not while step 09 runs (setup\logs\09_build_bots.lock
#    held - Test-L2StepLock, the same text as in setup\09_build_bots.ps1): step 09 removes the record at its start and writes it at its
#    end; the line is saved only when the record is still there and has not changed since it was read (Update-L2BuildRecordFile).
#  - the log starts anew before anything else; the rest runs inside the try of the end lines.
# For the harness (tools\setup_test\PythonStepTest.ps1): -PythonCommand, -LauncherCommand, -VenvDir, -RegistryRoots - where the
# Python is looked for (see 27_python_find.ps1); step 27 is always run without them.
param([string]$PythonCommand = 'python', [string]$LauncherCommand = 'py', [string]$VenvDir = '', [string[]]$RegistryRoots = $null)
$ErrorActionPreference = 'Continue'
$LogFile = Join-Path $PSScriptRoot 'logs\12_l2db_import.log'
try {
  New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'logs') -ErrorAction Stop | Out-Null
  Set-Content -Path $LogFile -Value "12_l2db_import $(Get-Date)" -Encoding UTF8 -ErrorAction Stop
} catch {
  Write-Host "`nSETUP 12 FAILED: the log $LogFile cannot be started - $($_.Exception.Message)"
  exit 1
}
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }

function Test-L2StepLock {
  param($LockPath)
  $state = @{ Held = $false; Token = '' }
  $probe = $null
  # 10.12 (ADR-0045): no typed catch - once PS 5.1 compiles this function it stops unwrapping the error of New-Object (a held lock read as free).
  try { $probe = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
  catch {
    $failure = $_.Exception
    while ((($failure -is [Management.Automation.RuntimeException]) -or ($failure -is [Reflection.TargetInvocationException])) -and $failure.InnerException) { $failure = $failure.InnerException }
    if (($failure -is [IO.FileNotFoundException]) -or ($failure -is [IO.DirectoryNotFoundException])) { return $state }
    if ($failure -is [IO.IOException]) { $state.Held = $true } else { return $state }
  }
  finally { if ($probe) { $probe.Dispose() } }
  if (-not $state.Held) { return $state }
  try {
    $reader = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
      $buffer = New-Object byte[] 256
      $count = $reader.Read($buffer, 0, $buffer.Length)
      $state.Token = [Text.Encoding]::ASCII.GetString($buffer, 0, $count).Trim()
    } finally { $reader.Dispose() }
  } catch { }
  return $state
}

try {
  $Root = Split-Path -Parent $PSScriptRoot
  $pyExe = $null
  $pyPre = @()
  $findScript = Join-Path $PSScriptRoot '27_python_find.ps1'
  $step27 = Join-Path $PSScriptRoot '27_python.ps1'
  if (Test-Path -LiteralPath $findScript -PathType Leaf) {
    . $findScript
    $found = Find-L2Python -MinMinor 0 -PythonCommand $PythonCommand -LauncherCommand $LauncherCommand -VenvDir $VenvDir -RegistryRoots $RegistryRoots
    if ((-not $found) -and (Test-Path -LiteralPath $step27 -PathType Leaf)) {
      Log "Python 3 not found - running step 27 (setup\27_python.ps1, its log setup\logs\27_python.log)"
      # No pipe here: a piped stdout is inherited by the installer's child processes, and step 12 would wait for the last of them, not for step 27
      & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $step27
      $code27 = $LASTEXITCODE
      if ($code27 -ne 0) { throw "Python 3 was not found and step 27 did not install it - see setup\logs\27_python.log; or install Python 3 from python.org yourself and run this step again" }
      $found = Find-L2Python -MinMinor 0 -PythonCommand $PythonCommand -LauncherCommand $LauncherCommand -VenvDir $VenvDir -RegistryRoots $RegistryRoots
      if (-not $found) { throw "step 27 finished, but Python 3 is still not found - see setup\logs\27_python.log; or install Python 3 from python.org yourself and run this step again" }
    }
    if ($found) { $pyExe = $found.Exe; Log "Python $($found.Version) ($($found.Source)): $pyExe" }
  } else {
    foreach ($cand in @(@{ Exe = 'py'; Pre = @('-3') }, @{ Exe = 'python'; Pre = @() }, @{ Exe = (Join-Path $env:USERPROFILE '.venv\Scripts\python.exe'); Pre = @() })) {
      if ((Get-Command $cand.Exe -ErrorAction SilentlyContinue) -or (Test-Path -LiteralPath $cand.Exe)) {
        $candPre = $cand.Pre
        $ver = & $cand.Exe @candPre --version 2>&1
        if ("$ver" -match 'Python 3') { $pyExe = $cand.Exe; $pyPre = $candPre; break }
      }
    }
    if ($pyExe) { Log "Python: $pyExe $($pyPre -join ' ')" }
  }
  if (-not $pyExe) { throw "Python 3 not found (py / python / %USERPROFILE%\.venv). Install Python 3 and run again." }
  $script = Join-Path $Root 'kb\tools\l2db_import.py'
  $kb = Join-Path $Root 'kb'
  $env:PYTHONIOENCODING = 'utf-8'
  $importStart = (Get-Date).AddSeconds(-1)
  & $pyExe @pyPre $script --kb $kb --delay 2 2>&1 | ForEach-Object { Log "  $_" }
  $importCode = $LASTEXITCODE
  if ($importCode -ne 0) { Log "l2db_import.py exit code $importCode - some pages were not downloaded, or the import itself failed (the lines above)." }
  $out = Join-Path $kb 'l2db_quests.json'
  # Review 02.12: only a json this run wrote goes to the server - not the one of an earlier run when the import broke before writing.
  if ((Test-Path $out) -and ((Get-Item -LiteralPath $out).LastWriteTime -ge $importStart)) {
    $dst = Join-Path $Root 'server\game\data\aibots\kb'
    if (Test-Path $dst) {
      Copy-Item $out $dst -Force
      if ($?) {
        Log "copied to $dst (restart the server or //aibot reload)"
        # 10.12 (owner's quiz): the server has the new json - its line in the build record follows, the wizard keeps step 09 "built".
        $recordScript = Join-Path $PSScriptRoot '09_build_record.ps1'
        if ((Test-L2StepLock (Join-Path $PSScriptRoot 'logs\09_build_bots.lock')).Held) {
          Log 'build record not updated: step 09 is running - the bots step of the wizard asks to rebuild'
        } elseif (Test-Path -LiteralPath $recordScript -PathType Leaf) {
          . $recordScript
          Log (Update-L2BuildRecordFile -RootDir $Root -RecordPath (Join-Path $Root 'server\setup_state\bots_built.txt') -RelPath 'kb\l2db_quests.json')
        } else { Log "build record: setup\09_build_record.ps1 is not here - not changed" }
      }
    }
  }
  # 02.12 (quiz): what was downloaded is copied above, and a partial run is a failed step - its next run fetches only the missing pages.
  if ($importCode -ne 0) { throw "l2db_import.py ended with code $importCode - pages not downloaded (network) or the import failed, see the lines above; run this step again, it fetches only the missing ones" }
  Log "`nSETUP 12 FINISHED"
} catch {
  Log "`nSETUP 12 FAILED: $($_.Exception.Message)"
  exit 1
}
