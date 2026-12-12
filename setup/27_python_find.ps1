# Step 27 (10.12, owner's quiz and the architect's note): where Python 3 is on this PC - shared by setup\27_python.ps1,
# setup\12_l2db_import.ps1 and the wizard (dot-sourced; functions only, no top-level code; nothing here writes a file or the registry).
#  The candidates, in this order (Get-L2PyCandidates):
#   1. python in PATH of this process (Get-Command -All, PATH order); a path with \WindowsApps\ is the Microsoft Store alias - it is
#      never run and never counted;
#   2. py -3 (the Python launcher) - the python it starts is its sys.executable;
#   3. python.exe in target_dir of the record of step 27 (setup\logs\27_python_state.json);
#   4. %USERPROFILE%\.venv\Scripts\python.exe;
#   5. PEP 514: HKCU / HKLM Software\Python\PythonCore\<tag> - ExecutablePath, else InstallPath\python.exe.
#  Each candidate is run (Test-L2PyExe): -c "...print(version_info); print(sys.executable)", no window, stdin closed, 10 s for the run
#  and the reading of its output together; the answer is kept per "path | size | time of the file | arguments" (the memo of this run).
#  The installer of step 27 runs with its output not redirected (Start-L2PyProcess, $ReadOutput $false): a child it leaves behind
#  with the inherited pipe would hold the reading without end; the installer writes its own /log.
#  Find-L2Python -MinMinor n: the first candidate 3.x not lower than 3.n -> @{ Exe; Version; Source } ($null: none).
#  Get-L2PythonState: @{ State = ok (a 3.10+ found) | old (only 3.0 - 3.9) | store (PATH has only the Store alias) | none; Version; Path }.
#  The record of step 27: Get-L2PyStatePath (the default place), Read-L2PyRecord (read and checked).
#  Every place can be replaced by a parameter (tools\setup_test\PythonStepTest.ps1): the command names (PATH of the process decides
#  where they are found), the record file, the venv folder, the registry roots. An empty list of roots reads no registry; a root that
#  is a folder is read as a stand-in registry: a key is a folder, a value is a file <name>.value (the default value: (default).value).

# The registry roots read by default: the PEP 514 keys and the Uninstall keys live under them.
function Get-L2PyDefaultRoots {
  param()
  return @('HKCU:\Software', 'HKLM:\Software', 'HKLM:\Software\WOW6432Node')
}

# The record of step 27 next to its log: setup\logs\27_python_state.json.
function Get-L2PyStatePath {
  param([string]$SetupDir = $PSScriptRoot)
  return (Join-Path $SetupDir 'logs\27_python_state.json')
}

# An argument quoted by the rules of CommandLineToArgvW.
function ConvertTo-L2PyArg {
  param([string]$Value)
  if ($Value -and ($Value -notmatch '[\s"]')) { return $Value }
  $quoted = '"'
  $slashes = 0
  foreach ($ch in $Value.ToCharArray()) {
    if ($ch -eq [char]'\') { $slashes++; continue }
    if ($ch -eq [char]'"') { $quoted += ('\' * ($slashes * 2 + 1)) + '"' } else { $quoted += ('\' * $slashes) + $ch }
    $slashes = 0
  }
  return $quoted + ('\' * ($slashes * 2)) + '"'
}

# A process without a window and with a closed stdin: @{ Proc; OutTask; ErrTask; Clock }. With $ReadOutput its output is read in the
# background; without it stdout / stderr are not redirected (OutTask and ErrTask are $null) - the installer, which has its /log.
# $Arguments - the command line after the program, as it is (.NET puts the program itself in quotes).
function Start-L2PyProcess {
  param([string]$FilePath, [string]$Arguments, [bool]$ReadOutput = $true)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $FilePath
  $info.Arguments = $Arguments
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $ReadOutput
  $info.RedirectStandardError = $ReadOutput
  if ($ReadOutput) {
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $info.StandardOutputEncoding = $utf8NoBom
    $info.StandardErrorEncoding = $utf8NoBom
  }
  $info.CreateNoWindow = $true
  $info.EnvironmentVariables['PYTHONIOENCODING'] = 'utf-8'
  $clock = [Diagnostics.Stopwatch]::StartNew()
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  $outTask = $null
  $errTask = $null
  if ($ReadOutput) {
    $outTask = $proc.StandardOutput.ReadToEndAsync()
    $errTask = $proc.StandardError.ReadToEndAsync()
  }
  return @{ Proc = $proc; OutTask = $outTask; ErrTask = $errTask; Clock = $clock }
}

# Waits for a process of Start-L2PyProcess: @{ TimedOut; Pid; Code; Out; Err }. On a timeout the process is killed only with
# $KillOnTimeout (the probes); the installer is never killed. The output is read within the same time (what is left of it, at least
# 500 ms): a child of the process that keeps the inherited pipe open gives TimedOut with the exit code, never a wait without end.
function Wait-L2PyProcess {
  param($Started, [int]$TimeoutMs, [bool]$KillOnTimeout)
  $proc = $Started.Proc
  if (-not $proc.WaitForExit($TimeoutMs)) {
    if ($KillOnTimeout) { try { $proc.Kill(); [void]$proc.WaitForExit(3000) } catch { } }
    return @{ TimedOut = $true; Pid = $proc.Id; Code = $null; Out = ''; Err = '' }
  }
  if (-not $Started.OutTask) { return @{ TimedOut = $false; Pid = $proc.Id; Code = $proc.ExitCode; Out = ''; Err = '' } }
  $leftMs = [Math]::Max(500, $TimeoutMs - [int]$Started.Clock.ElapsedMilliseconds)
  $readers = [Threading.Tasks.Task[]]@($Started.OutTask, $Started.ErrTask)
  if (-not [Threading.Tasks.Task]::WaitAll($readers, $leftMs)) { return @{ TimedOut = $true; Pid = $proc.Id; Code = $proc.ExitCode; Out = ''; Err = '' } }
  return @{ TimedOut = $false; Pid = $proc.Id; Code = $proc.ExitCode; Out = $Started.OutTask.Result; Err = $Started.ErrTask.Result }
}

# Start-L2PyProcess and Wait-L2PyProcess in one call.
function Invoke-L2PyProcess {
  param([string]$FilePath, [string]$Arguments, [int]$TimeoutMs, [bool]$KillOnTimeout, [bool]$ReadOutput = $true)
  return (Wait-L2PyProcess (Start-L2PyProcess $FilePath $Arguments $ReadOutput) $TimeoutMs $KillOnTimeout)
}

# Runs a python (with the arguments before -c, e.g. -3 of the launcher): @{ Exe = sys.executable; Version = 'x.y.z'; Major; Minor;
# Micro } or $null when it does not answer. The answer of a file in the same state is kept for this run.
function Test-L2PyExe {
  param([string]$Exe, [string[]]$PreArgs = @())
  if ((-not $Exe) -or (-not [IO.File]::Exists($Exe))) { return $null }
  if ($null -eq $script:L2PyMemo) { $script:L2PyMemo = @{} }
  $exeInfo = New-Object IO.FileInfo($Exe)
  $memoKey = "$($exeInfo.FullName)|$($exeInfo.Length)|$($exeInfo.LastWriteTimeUtc.Ticks)|$($PreArgs -join ' ')"
  if ($script:L2PyMemo.ContainsKey($memoKey)) { return $script:L2PyMemo[$memoKey] }
  $probeCode = 'import sys; print(sys.version_info[0], sys.version_info[1], sys.version_info[2]); print(sys.executable)'
  $argText = (@(@($PreArgs) + @('-c', $probeCode) | ForEach-Object { ConvertTo-L2PyArg $_ }) -join ' ')
  $answer = $null
  try { $run = Invoke-L2PyProcess $exeInfo.FullName $argText 10000 $true } catch { $run = $null }
  if ($run -and (-not $run.TimedOut) -and ($run.Code -eq 0)) {
    $outLines = @($run.Out.Replace("`r`n", "`n").Split("`n") | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    if (($outLines.Count -ge 2) -and ($outLines[0] -match '^(\d+) (\d+) (\d+)$')) {
      $answer = [pscustomobject]@{ Exe = $outLines[1]; Version = "$($Matches[1]).$($Matches[2]).$($Matches[3])"
        Major = [int]$Matches[1]; Minor = [int]$Matches[2]; Micro = [int]$Matches[3] }
    }
  }
  $script:L2PyMemo[$memoKey] = $answer
  return $answer
}

# Is <Folder>\python.exe the Python of that version living there: @{ Ok; Answer; Why } (Why - what is wrong, for a message).
function Get-L2PyCheck {
  param([string]$Folder, [string]$WantVersion)
  $folderFull = $Folder.TrimEnd('\')
  $exeFile = Join-Path $folderFull 'python.exe'
  if (-not [IO.File]::Exists($exeFile)) { return [pscustomobject]@{ Ok = $false; Answer = $null; Why = 'is not there' } }
  $answer = Test-L2PyExe $exeFile @()
  if (-not $answer) { return [pscustomobject]@{ Ok = $false; Answer = $null; Why = 'does not answer as Python (no version in 10 s)' } }
  if ($answer.Version -ne $WantVersion) { return [pscustomobject]@{ Ok = $false; Answer = $answer; Why = "answers Python $($answer.Version)" } }
  $exeDir = ''
  try { $exeDir = [IO.Path]::GetDirectoryName([IO.Path]::GetFullPath($answer.Exe)).TrimEnd('\') } catch { $exeDir = '' }
  if ($exeDir -ine $folderFull) { return [pscustomobject]@{ Ok = $false; Answer = $answer; Why = "answers Python $($answer.Version), but its sys.executable is $($answer.Exe)" } }
  return [pscustomobject]@{ Ok = $true; Answer = $answer; Why = '' }
}

# A value of a registry key, or of a stand-in key (a folder: the value is the file <name>.value); $null when there is none.
function Get-L2PyKeyValue {
  param([string]$KeyPath, [string]$ValueName)
  $key = Get-Item -LiteralPath $KeyPath -ErrorAction SilentlyContinue
  if (-not $key) { return $null }
  if ($key -is [Microsoft.Win32.RegistryKey]) {
    $got = $key.GetValue($ValueName)
    if ($null -eq $got) { return $null }
    return [string]$got
  }
  $valueFile = Join-Path $KeyPath ($(if ($ValueName) { $ValueName } else { '(default)' }) + '.value')
  if (-not [IO.File]::Exists($valueFile)) { return $null }
  return ([IO.File]::ReadAllText($valueFile)).Trim()
}

# The names of the sub keys of a registry key, or of a stand-in key (the sub folders).
function Get-L2PySubKeys {
  param([string]$KeyPath)
  return @(Get-ChildItem -LiteralPath $KeyPath -ErrorAction SilentlyContinue | Where-Object { $_.PSIsContainer } | ForEach-Object { $_.PSChildName })
}

# The roots really read: the default ones for $null; the empty strings and 'none' are dropped (an empty list reads nothing).
function Get-L2PyRoots {
  param([string[]]$RegistryRoots)
  if ($null -eq $RegistryRoots) { return (Get-L2PyDefaultRoots) }
  return @($RegistryRoots | Where-Object { $_ -and ($_ -ne 'none') })
}

# PEP 514: @{ Root; Tag; Dir; Exe } for every <root>\Python\PythonCore\<tag> with an InstallPath or an ExecutablePath.
function Get-L2PyRegistryPythons {
  param([string[]]$RegistryRoots)
  $found = @()
  foreach ($regRoot in (Get-L2PyRoots $RegistryRoots)) {
    $core = Join-Path $regRoot 'Python\PythonCore'
    foreach ($tag in (Get-L2PySubKeys $core)) {
      $installKey = Join-Path (Join-Path $core $tag) 'InstallPath'
      $installDir = Get-L2PyKeyValue $installKey ''
      $exePath = Get-L2PyKeyValue $installKey 'ExecutablePath'
      if ((-not $exePath) -and $installDir) { $exePath = Join-Path $installDir 'python.exe' }
      if (-not ($installDir -or $exePath)) { continue }
      $found += [pscustomobject]@{ Root = $regRoot; Tag = $tag; Dir = $(if ($installDir) { $installDir.TrimEnd('\') } else { Split-Path -Parent $exePath }); Exe = $exePath }
    }
  }
  return $found
}

# The Uninstall entries whose DisplayName starts with the text: @{ Root; Name; Dir (InstallLocation, may be empty) }.
function Get-L2PyUninstallEntries {
  param([string[]]$RegistryRoots, [string]$NamePrefix)
  $found = @()
  foreach ($regRoot in (Get-L2PyRoots $RegistryRoots)) {
    $uninstallKey = Join-Path $regRoot 'Microsoft\Windows\CurrentVersion\Uninstall'
    foreach ($entryName in (Get-L2PySubKeys $uninstallKey)) {
      $entryKey = Join-Path $uninstallKey $entryName
      $shownName = Get-L2PyKeyValue $entryKey 'DisplayName'
      if ((-not $shownName) -or (-not $shownName.StartsWith($NamePrefix, [StringComparison]::OrdinalIgnoreCase))) { continue }
      $location = Get-L2PyKeyValue $entryKey 'InstallLocation'
      $found += [pscustomobject]@{ Root = $regRoot; Name = $shownName; Dir = $(if ($location) { $location.TrimEnd('\') } else { '' }) }
    }
  }
  return $found
}

# Python 3.15 put on this PC by anything: a PEP 514 tag 3.15 (3.15, 3.15-32, 3.15t ...), an Uninstall entry "Python 3.15...",
# python.exe in the folder. A list of @{ What; Dir }; empty - none.
function Get-L2PyInstalled315 {
  param([string]$TargetDir, [string[]]$RegistryRoots)
  $signs = @()
  foreach ($regPython in (Get-L2PyRegistryPythons $RegistryRoots)) {
    if ($regPython.Tag -match '^3\.15(?!\d)') { $signs += [pscustomobject]@{ What = "PEP 514 key $($regPython.Root)\Python\PythonCore\$($regPython.Tag)"; Dir = $regPython.Dir } }
  }
  foreach ($entry in (Get-L2PyUninstallEntries $RegistryRoots 'Python 3.15')) {
    $signs += [pscustomobject]@{ What = "the Uninstall entry '$($entry.Name)' in $($entry.Root)"; Dir = $entry.Dir }
  }
  if ($TargetDir -and [IO.File]::Exists((Join-Path $TargetDir 'python.exe'))) { $signs += [pscustomobject]@{ What = "$TargetDir\python.exe"; Dir = $TargetDir } }
  return $signs
}

# The record of step 27: @{ Why; Data }. Why '' - read and checked; 'none' - no file; otherwise why it cannot be used.
function Read-L2PyRecord {
  param([string]$StateFile)
  $read = @{ Why = ''; Data = $null }
  if (-not [IO.File]::Exists($StateFile)) { $read.Why = 'none'; return $read }
  try {
    $text = (New-Object System.Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($StateFile)).TrimStart([char]0xFEFF)
    $data = ConvertFrom-Json $text
  } catch { $read.Why = "it cannot be read: $($_.Exception.Message)"; return $read }
  if ($data -isnot [Management.Automation.PSCustomObject]) { $read.Why = 'not a JSON object'; return $read }
  if ($data.format -ne 1) { $read.Why = "format '$($data.format)', 1 expected"; return $read }
  if ($data.state -notin @('installing', 'installed')) { $read.Why = "state '$($data.state)', installing or installed expected"; return $read }
  if ([string]$data.version -notmatch '^\d+\.\d+\.\d+$') { $read.Why = "version '$($data.version)'"; return $read }
  # target_dir: a full path as it is - not relative, no '..', no '/', not '\x' of the current drive (GetFullPath gives it back unchanged).
  $targetText = [string]$data.target_dir
  $targetFull = ''
  try { if ($targetText -and [IO.Path]::IsPathRooted($targetText)) { $targetFull = [IO.Path]::GetFullPath($targetText) } } catch { $targetFull = '' }
  if ((-not $targetFull) -or ($targetFull.TrimEnd('\') -cne $targetText.TrimEnd('\'))) { $read.Why = "target_dir '$targetText' is not a full path"; return $read }
  if (-not [string]$data.user_sid) { $read.Why = 'no user_sid'; return $read }
  $read.Data = $data
  return $read
}

# The places to try, in order, without running them: @{ Source = path | py | step27 | venv | registry; File; Pre; Store }.
function Get-L2PyCandidates {
  param([string]$PythonCommand = 'python', [string]$LauncherCommand = 'py', [string]$StateFile = '', [string]$VenvDir = '', [string[]]$RegistryRoots = $null)
  if (-not $StateFile) { $StateFile = Get-L2PyStatePath }
  if (-not $VenvDir) { $VenvDir = Join-Path $env:USERPROFILE '.venv' }
  $list = @()
  $seen = @{}
  foreach ($cmd in @(Get-Command $PythonCommand -CommandType Application -All -ErrorAction SilentlyContinue)) {
    $cmdPath = [string]$cmd.Source
    if ((-not $cmdPath) -or $seen.ContainsKey($cmdPath.ToLowerInvariant())) { continue }
    $seen[$cmdPath.ToLowerInvariant()] = $true
    $list += [pscustomobject]@{ Source = 'path'; File = $cmdPath; Pre = @(); Store = ($cmdPath -match '\\WindowsApps\\') }
  }
  $launcher = @(Get-Command $LauncherCommand -CommandType Application -All -ErrorAction SilentlyContinue | Where-Object { $_.Source -and ($_.Source -notmatch '\\WindowsApps\\') }) | Select-Object -First 1
  if ($launcher) { $list += [pscustomobject]@{ Source = 'py'; File = [string]$launcher.Source; Pre = @('-3'); Store = $false } }
  $record = Read-L2PyRecord $StateFile
  if (-not $record.Why) {
    $recordExe = Join-Path ([string]$record.Data.target_dir) 'python.exe'
    if (-not $seen.ContainsKey($recordExe.ToLowerInvariant())) { $seen[$recordExe.ToLowerInvariant()] = $true; $list += [pscustomobject]@{ Source = 'step27'; File = $recordExe; Pre = @(); Store = $false } }
  }
  $venvExe = Join-Path $VenvDir 'Scripts\python.exe'
  if (-not $seen.ContainsKey($venvExe.ToLowerInvariant())) { $seen[$venvExe.ToLowerInvariant()] = $true; $list += [pscustomobject]@{ Source = 'venv'; File = $venvExe; Pre = @(); Store = $false } }
  foreach ($regPython in (Get-L2PyRegistryPythons $RegistryRoots)) {
    if ((-not $regPython.Exe) -or $seen.ContainsKey($regPython.Exe.ToLowerInvariant())) { continue }
    $seen[$regPython.Exe.ToLowerInvariant()] = $true
    $list += [pscustomobject]@{ Source = 'registry'; File = $regPython.Exe; Pre = @(); Store = $false }
  }
  return $list
}

# The first Python 3.x not lower than 3.<MinMinor>: @{ Exe; Version; Source }; $null - none. The Store alias is never run.
function Find-L2Python {
  param([int]$MinMinor = 0, [string]$PythonCommand = 'python', [string]$LauncherCommand = 'py', [string]$StateFile = '', [string]$VenvDir = '', [string[]]$RegistryRoots = $null)
  foreach ($cand in (Get-L2PyCandidates $PythonCommand $LauncherCommand $StateFile $VenvDir $RegistryRoots)) {
    if ($cand.Store) { continue }
    $answer = Test-L2PyExe $cand.File $cand.Pre
    if ($answer -and ($answer.Major -eq 3) -and ($answer.Minor -ge $MinMinor)) { return [pscustomobject]@{ Exe = $answer.Exe; Version = $answer.Version; Source = $cand.Source } }
  }
  return $null
}

# For the wizard: @{ State = ok | old | store | none; Version; Path }.
function Get-L2PythonState {
  param([string]$PythonCommand = 'python', [string]$LauncherCommand = 'py', [string]$StateFile = '', [string]$VenvDir = '', [string[]]$RegistryRoots = $null)
  $oldOne = $null
  $storeOne = $null
  foreach ($cand in (Get-L2PyCandidates $PythonCommand $LauncherCommand $StateFile $VenvDir $RegistryRoots)) {
    if ($cand.Store) { if ((-not $storeOne) -and ($cand.Source -eq 'path')) { $storeOne = $cand.File }; continue }
    $answer = Test-L2PyExe $cand.File $cand.Pre
    if ((-not $answer) -or ($answer.Major -ne 3)) { continue }
    if ($answer.Minor -ge 10) { return [pscustomobject]@{ State = 'ok'; Version = $answer.Version; Path = $answer.Exe } }
    if (-not $oldOne) { $oldOne = $answer }
  }
  if ($oldOne) { return [pscustomobject]@{ State = 'old'; Version = $oldOne.Version; Path = $oldOne.Exe } }
  if ($storeOne) { return [pscustomobject]@{ State = 'store'; Version = ''; Path = $storeOne } }
  return [pscustomobject]@{ State = 'none'; Version = ''; Path = '' }
}

# The entries of a PATH text (as in the registry: %VAR% expanded), without the closing backslash; the empty ones dropped.
function Split-L2PyPath {
  param([string]$PathText)
  if (-not $PathText) { return @() }
  return @($PathText.Split(';') | ForEach-Object { [Environment]::ExpandEnvironmentVariables($_.Trim()).TrimEnd('\') } | Where-Object { $_ })
}

# The python.exe a new window starts: the first entry of the machine PATH, then of the user PATH, that has python.exe; '' - none.
function Get-L2PyNewWindowPython {
  param([string]$MachinePath, [string]$UserPath)
  foreach ($pathEntry in @(Split-L2PyPath $MachinePath) + @(Split-L2PyPath $UserPath)) {
    $candidateExe = Join-Path $pathEntry 'python.exe'
    if ([IO.File]::Exists($candidateExe)) { return $candidateExe }
  }
  return ''
}

# The raw entries of a PATH text that lead into the folder (the folder itself or below it).
function Get-L2PyPathLeftovers {
  param([string]$PathText, [string]$Folder)
  $dirFull = $Folder.TrimEnd('\')
  if (-not $PathText) { return @() }
  return @($PathText.Split(';') | Where-Object {
    $expanded = [Environment]::ExpandEnvironmentVariables($_.Trim()).TrimEnd('\')
    $expanded -and (($expanded -ieq $dirFull) -or $expanded.StartsWith($dirFull + '\', [StringComparison]::OrdinalIgnoreCase))
  })
}
