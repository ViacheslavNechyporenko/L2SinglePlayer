# Step 27 (10.12, owner's quiz and the architect's note): Python 3.15.3 from python.org for this Windows user - step 12 needs a
# Python 3, step 24 a Python 3.10+ that the command python starts. The finding of Python is setup\27_python_find.ps1 (dot-sourced).
#  What is found decides (before anything is downloaded):
#   - the record of this step (setup\logs\27_python_state.json) and its python.exe answers 3.15.3 with the print the step wrote
#     (python_exe_print: size | CreationTimeUtc ticks | LastWriteTimeUtc ticks) - FINISHED; another print - a refusal (that Python was
#     reinstalled or replaced, not by this step); an 'installing' record without a print becomes 'installed' with the print of now (the
#     installer of an earlier run ended after its timeout); its installer still runs - a refusal;
#   - python in PATH answers 3.10+ - FINISHED, nothing to install, no record;
#   - Python 3.15 put by something else (a PEP 514 tag 3.15, an Uninstall entry "Python 3.15...", python.exe in the target folder
#     without a record) - a refusal, nothing changed;
#   - python in PATH answers 3.0 - 3.9 - a refusal; -BesideOld installs next to it;
#   - nothing, only the Microsoft Store alias, only py / a venv / a registered Python other than 3.15 - the install.
#  The install: Windows 10+ 64-bit, else a refusal; the pinned installer downloaded to backup\python\python-3.15.3-amd64.exe.part
#  (System.Net.WebClient: http, https, file:// and a local path), its size and SHA-256 checked, then renamed; a file that is there
#  already is checked again on every run; a wrong file is deleted and the step stops. The Authenticode signature is only a log line.
#  The record is written with state 'installing' before the installer starts (atomically: a temporary file, then replaced), then the
#  installer runs per user, quiet, without the py launcher, shortcuts and file associations, with PrependPath=1 (no window, stdin
#  closed). On a timeout it is never killed: FAILED, the record stays 'installing', the next run reads the result. Success is the
#  code 0 / 3010 / 1641 and <target>\python.exe answering 3.15.3 with its sys.executable in the target folder; the record gets the print
#  of that python.exe (a failed run that left a python.exe - too). Then PATH of the machine and of the user is read (never written) - a
#  WARNING when a new window would start another python.
#  The record is checked when it is read: target_dir a full path without '..', version the pinned one, installer inside InstallerDir,
#  sha256 64 hex digits - else it is damaged: a refusal, nothing changed.
#  -Undo: only with a record of this Windows user whose python.exe answers the pinned version and has the recorded print; runs the
#  pinned installer <InstallerDir>\python-3.15.3-amd64.exe with /uninstall (downloaded again when it is gone - the URL, SHA-256 and size
#  are the parameters of the step, never the fields of the record); PATH entries left in the folder - a WARNING with the lines (PATH is
#  never edited); a folder with files left (pip packages) stays; the record and the installer are removed.
#  The log starts anew before anything else; everything after it (the find file, the parameters) runs inside the try of the end lines.
#  This step never sets an environment variable and never writes the registry.
# For the harness (tools\setup_test\PythonStepTest.ps1): -InstallerUrl / -InstallerSha256 / -InstallerBytes, -TargetDir, -StateFile,
# -InstallerDir, -LogFile, -TimeoutSec, -PythonCommand, -LauncherCommand, -VenvDir, -RegistryRoots (none - no registry; a folder - a
# stand-in registry, see 27_python_find.ps1).
# Logs: setup\logs\27_python.log; the installer: setup\logs\27_python_install.log, 27_python_uninstall.log.
param([switch]$Undo, [switch]$BesideOld,
  [string]$InstallerUrl = 'https://www.python.org/ftp/python/3.15.3/python-3.15.3-amd64.exe',
  [string]$InstallerSha256 = 'fe13ff24929b14629d05df373260205465162c847e940ecd00afe7a30b182403',
  [long]$InstallerBytes = 35859152, [string]$TargetDir = '', [string]$StateFile = '', [string]$InstallerDir = '', [string]$LogFile = '',
  [int]$TimeoutSec = 900, [string]$PythonCommand = 'python', [string]$LauncherCommand = 'py', [string]$VenvDir = '', [string[]]$RegistryRoots = $null)
$ErrorActionPreference = 'Stop'
# The log starts anew before anything else (as steps 12 and 24): a step that stops later never leaves the end line of an earlier run.
# A log that cannot be started - the end line on the screen only, exit 1.
if (-not $LogFile) {
  $LogFile = Join-Path $PSScriptRoot 'logs\27_python.log'
}
try {
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
  Set-Content -LiteralPath $LogFile -Value "27_python $(Get-Date)" -Encoding UTF8
} catch {
  $reason = "the log $LogFile cannot be started - $($_.Exception.Message)"
  if ($Undo) { Write-Host "`nSETUP 27 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 27 FAILED: $reason" }
  exit 1
}

function Log { param($Message) Write-Host $Message; Add-Content -LiteralPath $LogFile -Value $Message -Encoding UTF8 }

# A path from the project folder when it is inside it, else the full path.
function Get-L2PyShown {
  param([string]$FullPath)
  if ($FullPath.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($Root.Length + 1) }
  return $FullPath
}

function Get-L2PyFileSha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = [IO.File]::OpenRead($FilePath)
    try { $digest = $hasher.ComputeHash($stream) } finally { $stream.Dispose() }
  } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}

# The record written atomically: a temporary file next to it, then replaced (as Save-L2BuildRecord of step 09).
function Save-L2PyRecord {
  param($RecordTable)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($StateFile))
  $temp = $StateFile + '.tmp'
  [IO.File]::WriteAllText($temp, (ConvertTo-Json -InputObject $RecordTable -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($StateFile)) { [IO.File]::Replace($temp, $StateFile, [NullString]::Value) } else { [IO.File]::Move($temp, $StateFile) }
}

# The record of the file as an ordered table (the fields of format 1), to change and save again.
function ConvertTo-L2PyRecordData {
  param($RecordObject)
  $table = [ordered]@{}
  foreach ($field in 'format', 'state', 'version', 'target_dir', 'installer', 'sha256', 'url', 'user_sid', 'installer_pid', 'started_utc', 'finished_utc', 'exit_code', 'user_path_before', 'python_exe_print') {
    $table[$field] = $RecordObject.$field
  }
  return $table
}

# The exit code of the installer: @{ Code (0x8007NNNN cut to its low word); Text; Ok; Restart }.
function Get-L2PyExitMeaning {
  param([long]$ExitCode)
  $unsigned = $ExitCode -band 4294967295
  $code = $ExitCode
  if (($unsigned -shr 16) -eq 32775) { $code = $unsigned -band 65535 }
  switch ($code) {
    0 { return @{ Code = 0; Text = 'success'; Ok = $true; Restart = $false } }
    3010 { return @{ Code = 3010; Text = 'success, Windows asks for a restart'; Ok = $true; Restart = $true } }
    1641 { return @{ Code = 1641; Text = 'success, Windows asks for a restart'; Ok = $true; Restart = $true } }
    1602 { return @{ Code = 1602; Text = 'cancelled'; Ok = $false; Restart = $false } }
    1618 { return @{ Code = 1618; Text = 'Windows Installer is busy with another installation - wait for it and run again'; Ok = $false; Restart = $false } }
    1603 { return @{ Code = 1603; Text = 'a fatal error during the installation'; Ok = $false; Restart = $false } }
    1638 { return @{ Code = 1638; Text = 'another build of Python 3.15 is installed already'; Ok = $false; Restart = $false } }
  }
  return @{ Code = $code; Text = ('an unknown code, hex 0x{0:X8}' -f ($code -band 4294967295)); Ok = $false; Restart = $false }
}

function Get-L2PyMismatchText {
  param([string]$HaveSha, [string]$WantSha, [long]$HaveBytes, [long]$WantBytes, [string]$Tail)
  $bytesPart = if ($WantBytes -ge 0) { "$HaveBytes bytes, expected $WantBytes" } else { "$HaveBytes bytes" }
  return "the downloaded file is not the pinned $InstallerName (SHA-256 $HaveSha, expected $WantSha; $bytesPart). The file was deleted, $Tail. If a second run says the same - tell the developers and do not install that file."
}

# The installer at $Dest, checked: SHA-256 and (when $WantBytes >= 0) the size. A file there is checked again; a wrong one is
# deleted - then the install stops, the undo ($Fetch) downloads it again. The download goes to <file>.part and is renamed after the check.
function Get-L2PyInstaller {
  param([string]$Url, [string]$WantSha, [long]$WantBytes, [string]$Dest, [bool]$Fetch, [string]$Tail, [string]$NoNetText)
  $WantSha = $WantSha.ToLowerInvariant()
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Dest))
  if ([IO.File]::Exists($Dest)) {
    $gotSha = Get-L2PyFileSha $Dest
    $gotBytes = (New-Object IO.FileInfo($Dest)).Length
    if (($gotSha -eq $WantSha) -and (($WantBytes -lt 0) -or ($gotBytes -eq $WantBytes))) { Log "Installer: $(Get-L2PyShown $Dest) is there, SHA-256 $gotSha matches"; return $Dest }
    [IO.File]::Delete($Dest)
    if (-not $Fetch) { throw (Get-L2PyMismatchText $gotSha $WantSha $gotBytes $WantBytes $Tail) }
    Log "Installer: $(Get-L2PyShown $Dest) was not the pinned file (SHA-256 $gotSha) - deleted, downloading it again"
  }
  $part = $Dest + '.part'
  if ([IO.File]::Exists($part)) { [IO.File]::Delete($part) }
  Log "Downloading $Url -> $(Get-L2PyShown $part)"
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $client = New-Object System.Net.WebClient
    try { $client.DownloadFile($Url, $part) } finally { $client.Dispose() }
  } catch {
    $netError = $_.Exception.GetBaseException().Message.Trim().TrimEnd('.')
    if ([IO.File]::Exists($part)) { [IO.File]::Delete($part) }
    throw "cannot download ${Url}: $netError. $NoNetText"
  }
  $gotSha = Get-L2PyFileSha $part
  $gotBytes = (New-Object IO.FileInfo($part)).Length
  if (($gotSha -ne $WantSha) -or (($WantBytes -ge 0) -and ($gotBytes -ne $WantBytes))) {
    [IO.File]::Delete($part)
    throw (Get-L2PyMismatchText $gotSha $WantSha $gotBytes $WantBytes $Tail)
  }
  [IO.File]::Move($part, $Dest)
  Log "Installer: $(Get-L2PyShown $Dest), $gotBytes bytes, SHA-256 $gotSha (pinned)"
  return $Dest
}

# The Authenticode signature: only a log line; not Valid - a WARNING, not a stop (the pinned SHA-256 decides).
function Write-L2PySignature {
  param([string]$FilePath)
  try {
    $signature = Get-AuthenticodeSignature -LiteralPath $FilePath
    $subject = if ($signature.SignerCertificate) { $signature.SignerCertificate.Subject } else { 'no signer certificate' }
    Log "Signature: $($signature.Status), $subject"
    if ([string]$signature.Status -ne 'Valid') { Log "WARNING: the signature of the installer is $($signature.Status), not Valid - the file matches the pinned SHA-256, the step goes on" }
  } catch { Log "WARNING: the signature of the installer cannot be read ($($_.Exception.Message)) - the file matches the pinned SHA-256, the step goes on" }
}

# The installer of an earlier run still runs: a process with that id, its path unreadable or the installer path.
function Test-L2PyInstallerAlive {
  param([long]$ProcId, [string]$ExePath)
  if ($ProcId -le 0) { return $false }
  $found = Get-Process -Id $ProcId -ErrorAction SilentlyContinue
  if (-not $found) { return $false }
  $procPath = $null
  try { $procPath = $found.Path } catch { $procPath = $null }
  if (-not $procPath) { return $true }
  return ($procPath -ieq $ExePath)
}

# The field installer of the record leads inside InstallerDir (a path from the project folder or a full one). The step never uses it
# as a path: the installer is always <InstallerDir>\python-3.15.3-amd64.exe.
function Test-L2PyInstallerField {
  param([string]$Recorded)
  if (-not $Recorded) { return $false }
  try {
    $recordedFull = if ([IO.Path]::IsPathRooted($Recorded)) { [IO.Path]::GetFullPath($Recorded) } else { [IO.Path]::GetFullPath([IO.Path]::Combine($Root, $Recorded)) }
  } catch { return $false }
  return $recordedFull.StartsWith($InstallerDir + '\', [StringComparison]::OrdinalIgnoreCase)
}

# The record of step 27 (Read-L2PyRecord: @{ Why; Data }) with the fields this step relies on checked; a bad one is "damaged".
function Read-L2PyOwnRecord {
  param()
  $record = Read-L2PyRecord $StateFile
  if ($record.Why) { return $record }
  $data = $record.Data
  $damaged = ''
  if ([string]$data.version -ne $PinnedVersion) { $damaged = "version '$($data.version)', this step installs $PinnedVersion" }
  elseif (-not (Test-L2PyInstallerField ([string]$data.installer))) { $damaged = "installer '$($data.installer)' is not inside $InstallerDir" }
  elseif ([string]$data.sha256 -notmatch '^[0-9a-fA-F]{64}$') { $damaged = "sha256 '$($data.sha256)' is not 64 hex digits" }
  if ($damaged) { return @{ Why = "it is damaged: $damaged"; Data = $null } }
  return $record
}

# The print of <Folder>\python.exe: "<length>|<CreationTimeUtc ticks>|<LastWriteTimeUtc ticks>"; '' - no file. A python.exe put there
# again (another install, by hand or by anything) has another creation time: NTFS gives a new file the time it is made (only a file
# made again in the same folder within 15 s of the delete gets the old time back - tunneling).
function Get-L2PyExePrint {
  param([string]$Folder)
  $exeFile = Join-Path $Folder 'python.exe'
  if (-not [IO.File]::Exists($exeFile)) { return '' }
  $exeInfo = New-Object IO.FileInfo($exeFile)
  return "$($exeInfo.Length)|$($exeInfo.CreationTimeUtc.Ticks)|$($exeInfo.LastWriteTimeUtc.Ticks)"
}

# '' - <Folder>\python.exe has the print of the record; otherwise the refusal (the same text for the install and the undo).
function Get-L2PyPrintRefusal {
  param($RecordData, [string]$Folder)
  $recordPrint = [string]$RecordData.python_exe_print
  if ($recordPrint -and ((Get-L2PyExePrint $Folder) -ceq $recordPrint)) { return '' }
  return "the Python in $Folder is not the one step 27 installed (it was reinstalled or replaced) - remove it via Windows Settings - Apps if you want; nothing was changed"
}

# What a new window starts for the command python (PATH of the machine and of the user, read only).
function Write-L2PyNewWindow {
  param([string]$Folder)
  $ourExe = Join-Path $Folder 'python.exe'
  $winner = Get-L2PyNewWindowPython ([Environment]::GetEnvironmentVariable('Path', 'Machine')) ([Environment]::GetEnvironmentVariable('Path', 'User'))
  if ($winner -ieq $ourExe) { Log "A new window starts this Python for the command python ($ourExe)."; return }
  if ($winner) { Log "WARNING: a new window starts $winner for the command python, not $ourExe (its folder comes first in PATH) - step 24 would use that one; this step does not edit PATH."; return }
  Log "WARNING: PATH of the machine and of the user has no python.exe - a new window will not find the command python. Windows Settings - Apps - Python 3.15 - Modify - ""Add Python to environment variables""; this step does not edit PATH."
}

function Invoke-L2PyInstall {
  param()
  $shownState = Get-L2PyShown $StateFile
  $record = Read-L2PyOwnRecord
  if ($record.Why -and ($record.Why -ne 'none')) { throw "the record of step 27 ($shownState) cannot be used: $($record.Why). Nothing was changed - if step 27 installed no Python here, remove that file and run this step again." }
  $ours = $null
  if (-not $record.Why) {
    $ours = $record.Data
    if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 27 ($shownState) was made by another Windows user (SID $($ours.user_sid)) - this step installs Python only for the user who runs it and leaves that record alone. Nothing was changed." }
    $ourDir = ([string]$ours.target_dir).TrimEnd('\')
    $ourCheck = Get-L2PyCheck $ourDir ([string]$ours.version)
    if ($ourCheck.Ok) {
      $doneData = ConvertTo-L2PyRecordData $ours
      if (($ours.state -eq 'installing') -and (-not [string]$ours.python_exe_print)) {
        $doneData.python_exe_print = Get-L2PyExePrint $ourDir
        Log "The record of step 27 said installing without a print of python.exe (the installer of that run ended after its timeout) - the print now: $($doneData.python_exe_print)"
      } else {
        $printRefusal = Get-L2PyPrintRefusal $ours $ourDir
        if ($printRefusal) { throw $printRefusal }
      }
      if ($ours.state -eq 'installing') {
        $doneData.state = 'installed'
        if (-not $doneData.finished_utc) { $doneData.finished_utc = & $NowUtc }
        Save-L2PyRecord $doneData
        Log "The record of step 27 said installing; $ourDir\python.exe answers $($ourCheck.Answer.Version) - the record is set to installed."
      }
      Write-L2PyNewWindow $ourDir
      return "Python $($ourCheck.Answer.Version) installed by this step answers ($ourDir\python.exe) - nothing to install"
    }
    if (($ours.state -eq 'installing') -and $ours.installer_pid -and (Test-L2PyInstallerAlive ([long]$ours.installer_pid) $InstallerFile)) {
      throw "the Python installer of an earlier run still runs (PID $($ours.installer_pid)) - wait until it ends, then run this step again: it reads the result. Nothing was changed."
    }
    if ($ourDir -ine $TargetDir) { throw "the record of step 27 ($shownState) is for the folder $ourDir, not $TargetDir. Nothing was changed - run this step with -TargetDir ""$ourDir"", or 27_python_undo.bat first." }
    Log "The record of step 27 ($($ours.state)): $ourDir\python.exe $($ourCheck.Why) - the install runs again."
  }

  $candidates = @(Get-L2PyCandidates $PythonCommand $LauncherCommand $StateFile $VenvDir $CheckRoots)
  $storeAlias = @($candidates | Where-Object { ($_.Source -eq 'path') -and $_.Store }) | Select-Object -First 1
  $pathFirst = @($candidates | Where-Object { ($_.Source -eq 'path') -and (-not $_.Store) }) | Select-Object -First 1
  $pathAnswer = $null
  if ($pathFirst) { $pathAnswer = Test-L2PyExe $pathFirst.File $pathFirst.Pre }
  foreach ($cand in $candidates) {
    if ($cand.Store) { Log "Found: $($cand.File) (the Microsoft Store alias, not run)"; continue }
    $seen = Test-L2PyExe $cand.File $cand.Pre
    Log "Found ($($cand.Source)): $($cand.File) - $(if ($seen) { "Python $($seen.Version)" } else { 'no answer' })"
  }
  if ($pathAnswer -and ($pathAnswer.Major -eq 3) -and ($pathAnswer.Minor -ge 10)) { return "Python $($pathAnswer.Version) in PATH ($($pathFirst.File)) - nothing to install" }
  if (-not $ours) {
    $signs = @(Get-L2PyInstalled315 $TargetDir $CheckRoots)
    if ($signs.Count -gt 0) {
      foreach ($sign in $signs) { Log "Python 3.15 found: $($sign.What)$(if ($sign.Dir) { " ($($sign.Dir))" })" }
      $signDir = @($signs | Where-Object { $_.Dir } | ForEach-Object { $_.Dir }) | Select-Object -First 1
      if (-not $signDir) { $signDir = $signs[0].What }
      throw "Python 3.15 is already installed on this PC ($signDir), not by this step, but the command python does not start it. Step 27 does not change your Python: Windows Settings - Apps - Python 3.15 - Modify - ""Add Python to environment variables"". Nothing was changed."
    }
  }
  if ($pathAnswer -and ($pathAnswer.Major -eq 3)) {
    if (-not $BesideOld) { throw "Python $($pathAnswer.Version) is in PATH ($($pathFirst.File)): enough for step 12, too old for step 24 (3.10+). Run ""27_python.bat -BesideOld"" to install Python 3.15.3 next to it (undo: 27_python_undo.bat). Nothing was changed." }
    Log "Python $($pathAnswer.Version) is in PATH ($($pathFirst.File)) - -BesideOld: installing Python 3.15.3 next to it."
  }
  if ($storeAlias -and (-not $pathFirst)) { Log "python in PATH is the Microsoft Store alias ($($storeAlias.File)), not Python - installing Python 3.15.3." }

  # Before the first change: Windows, then the pinned installer.
  $osVersion = [Environment]::OSVersion.Version
  if (($osVersion.Major -lt 10) -or (-not [Environment]::Is64BitOperatingSystem)) {
    throw "Python 3.15 needs Windows 10 or newer (64-bit); this PC has Windows $osVersion ($(if ([Environment]::Is64BitOperatingSystem) { '64-bit' } else { '32-bit' })). Nothing was downloaded."
  }
  $noNet = 'Nothing was installed. Check the internet connection and run this step again, or install Python 3.10+ from python.org yourself with "Add python.exe to PATH".'
  $installer = Get-L2PyInstaller $InstallerUrl $InstallerSha256 $InstallerBytes $InstallerFile $false 'nothing was installed' $noNet
  Write-L2PySignature $installer

  $recordData = [ordered]@{ format = 1; state = 'installing'; version = $PinnedVersion; target_dir = $TargetDir; installer = (Get-L2PyShown $installer)
    sha256 = $InstallerSha256.ToLowerInvariant(); url = $InstallerUrl; user_sid = $UserSid; installer_pid = $null; started_utc = (& $NowUtc); finished_utc = $null
    exit_code = $null; user_path_before = [Environment]::GetEnvironmentVariable('Path', 'User'); python_exe_print = $null }
  Save-L2PyRecord $recordData
  Log "Written before the installer: $shownState (state installing)"
  $installArgs = '/quiet /log "' + $InstallLog + '" InstallAllUsers=0 PrependPath=1 Include_launcher=0 InstallLauncherAllUsers=0 Shortcuts=0 AssociateFiles=0 Include_test=0 Include_doc=0 "TargetDir=' + $TargetDir + '"'
  Log "Running: ""$installer"" $installArgs"
  $started = Start-L2PyProcess $installer $installArgs $false
  $recordData.installer_pid = $started.Proc.Id
  Save-L2PyRecord $recordData
  $run = Wait-L2PyProcess $started ($TimeoutSec * 1000) $false
  if ($run.TimedOut) { throw "the Python installer did not end in $TimeoutSec s (PID $($run.Pid)); it was not stopped and the record stays 'installing' - when it ends, run this step again: it reads the result." }
  $meaning = Get-L2PyExitMeaning $run.Code
  $recordData.exit_code = $meaning.Code
  $recordData.finished_utc = & $NowUtc
  $check = Get-L2PyCheck $TargetDir $PinnedVersion
  if ($meaning.Ok -and $check.Ok) {
    $recordData.state = 'installed'
    $recordData.python_exe_print = Get-L2PyExePrint $TargetDir
    Save-L2PyRecord $recordData
    Log "The installer ended with code $($meaning.Code) ($($meaning.Text)); $TargetDir\python.exe answers $($check.Answer.Version) - the record is set to installed (print of python.exe $($recordData.python_exe_print))."
    if ($meaning.Restart) { Log "Windows asks for a restart (code $($meaning.Code)) - Python works now; restart the PC when it suits you." }
    Write-L2PyNewWindow $TargetDir
    return "Python $PinnedVersion is installed in $TargetDir - open a new window for the command python"
  }
  $leftExe = [IO.File]::Exists((Join-Path $TargetDir 'python.exe'))
  $leftSigns = @(Get-L2PyInstalled315 '' $CheckRoots)
  if ((-not $leftExe) -and ($leftSigns.Count -eq 0)) {
    [IO.File]::Delete($StateFile)
    $endNote = 'Nothing was installed.'
  } else {
    $recordData.python_exe_print = Get-L2PyExePrint $TargetDir
    Save-L2PyRecord $recordData
    $endNote = 'A part may be installed: run 27_python_undo.bat, then this step again.'
  }
  $butPart = if ($meaning.Ok) { ", but $TargetDir\python.exe $($check.Why)" } else { '' }
  throw "the Python installer ended with code $($meaning.Code) ($($meaning.Text))$butPart, its log is $(Get-L2PyShown $InstallLog). $endNote"
}

function Invoke-L2PyUndo {
  param()
  $shownState = Get-L2PyShown $StateFile
  $record = Read-L2PyOwnRecord
  if ($record.Why -eq 'none') { return 'step 27 installed no Python here - nothing to undo. A Python you installed yourself is never removed by this step.' }
  if ($record.Why) { throw "the record of step 27 ($shownState) cannot be used: $($record.Why). Nothing was changed." }
  $ours = $record.Data
  if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 27 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you (SID $UserSid) - step 27 removes only a Python it installed for you. Nothing was changed." }
  $ourDir = ([string]$ours.target_dir).TrimEnd('\')
  $ourVersion = [string]$ours.version
  $ourCheck = Get-L2PyCheck $ourDir $ourVersion
  if (-not $ourCheck.Ok) { throw "$ourDir\python.exe $($ourCheck.Why), not the Python $ourVersion step 27 installed - the step removes only a Python it recognizes. Nothing was changed (the record stays); to remove a Python 3.15 use Windows Settings - Apps." }
  if (($ours.state -eq 'installing') -and (-not [string]$ours.python_exe_print)) { throw "the record of step 27 ($shownState) says installing and has no print of $ourDir\python.exe yet (the installer of that run ended after its timeout) - run 27_python.bat first, it reads the result of that install; then the undo. Nothing was changed." }
  $undoRefusal = Get-L2PyPrintRefusal $ours $ourDir
  if ($undoRefusal) { throw $undoRefusal }
  $busy = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $procPath = $null; try { $procPath = $_.Path } catch { }; $procPath -and $procPath.StartsWith($ourDir + '\', [StringComparison]::OrdinalIgnoreCase) })
  if ($busy.Count -gt 0) { throw "a program from $ourDir runs ($(($busy | ForEach-Object { "$($_.ProcessName) PID $($_.Id)" }) -join ', ')) - close it and run the undo again. Nothing was changed." }
  # The pinned installer only: its place, URL, SHA-256 and size are the parameters of the step, never the fields of the record.
  if (-not [IO.File]::Exists($InstallerFile)) { Log "The installer $(Get-L2PyShown $InstallerFile) is gone - downloading it again (the uninstall needs it)." }
  $noNet = 'Nothing was removed. Without the installer step 27 cannot remove Python: remove it in Windows Settings - Apps - Python 3.15 - Uninstall.'
  $installer = Get-L2PyInstaller $InstallerUrl $InstallerSha256 $InstallerBytes $InstallerFile $true 'nothing was removed' $noNet
  Write-L2PySignature $installer
  $undoArgs = '/uninstall /quiet /log "' + $UninstallLog + '"'
  Log "Running: ""$installer"" $undoArgs"
  $run = Invoke-L2PyProcess $installer $undoArgs ($TimeoutSec * 1000) $false $false
  if ($run.TimedOut) { throw "the Python uninstaller did not end in $TimeoutSec s (PID $($run.Pid)); it was not stopped and the record stays - when it ends, run the undo again." }
  $meaning = Get-L2PyExitMeaning $run.Code
  if (-not $meaning.Ok) { throw "the Python uninstaller ended with code $($meaning.Code) ($($meaning.Text)), its log is $(Get-L2PyShown $UninstallLog). The record stays." }
  if ([IO.File]::Exists((Join-Path $ourDir 'python.exe'))) { throw "the Python uninstaller ended with code $($meaning.Code), but $ourDir\python.exe is still there - its log is $(Get-L2PyShown $UninstallLog). The record stays." }
  Log "The uninstaller ended with code $($meaning.Code) ($($meaning.Text)); $ourDir\python.exe is gone."
  if ($meaning.Restart) { Log "Windows asks for a restart (code $($meaning.Code))." }
  foreach ($scope in 'Machine', 'User') {
    foreach ($leftEntry in (Get-L2PyPathLeftovers ([Environment]::GetEnvironmentVariable('Path', $scope)) $ourDir)) {
      Log "WARNING: PATH of the $($scope.ToLowerInvariant()) still has '$leftEntry' - it leads into the removed Python; remove it in Windows Settings - Environment variables (this step never edits PATH)."
    }
  }
  if ([IO.Directory]::Exists($ourDir)) {
    if (@([IO.Directory]::GetFileSystemEntries($ourDir)).Count -eq 0) { [IO.Directory]::Delete($ourDir); Log "Removed the empty folder $ourDir" }
    else {
      $leftFiles = @(Get-ChildItem -LiteralPath $ourDir -Recurse -File -Force -ErrorAction SilentlyContinue).Count
      Log "$ourDir is not empty: $leftFiles file(s) left (pip packages and the like) - not removed by this step."
    }
  }
  [IO.File]::Delete($StateFile)
  [IO.File]::Delete($installer)
  $installerFolder = [IO.Path]::GetDirectoryName($installer)
  if ([IO.Directory]::Exists($installerFolder) -and (@([IO.Directory]::GetFileSystemEntries($installerFolder)).Count -eq 0)) { [IO.Directory]::Delete($installerFolder) }
  Log "Removed: $shownState and $(Get-L2PyShown $installer)"
  return "Python $ourVersion removed from $ourDir"
}

try {
  $Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
  $PinnedVersion = '3.15.3'
  $InstallerName = 'python-3.15.3-amd64.exe'
  $LogDir = Split-Path -Parent $LogFile
  $InstallLog = Join-Path $LogDir '27_python_install.log'
  $UninstallLog = Join-Path $LogDir '27_python_uninstall.log'
  $findScript = Join-Path $PSScriptRoot '27_python_find.ps1'
  if (-not [IO.File]::Exists($findScript)) { throw "setup\27_python_find.ps1 is not next to this step - the setup folder is incomplete; take the whole folder again (setup\23_update.bat). Nothing was changed." }
  . $findScript
  if (-not $TargetDir) { $TargetDir = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Programs\Python\Python315' }
  try { $TargetDir = [IO.Path]::GetFullPath($TargetDir).TrimEnd('\') } catch { throw "-TargetDir '$TargetDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  if (-not $StateFile) { $StateFile = Get-L2PyStatePath $PSScriptRoot }
  if (-not $InstallerDir) { $InstallerDir = Join-Path $Root 'backup\python' }
  try { $InstallerDir = [IO.Path]::GetFullPath($InstallerDir).TrimEnd('\') } catch { throw "-InstallerDir '$InstallerDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  $InstallerFile = Join-Path $InstallerDir $InstallerName
  $CheckRoots = Get-L2PyRoots $RegistryRoots
  $UserSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
  $NowUtc = { (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture) }
  Log "Target folder: $TargetDir"
  if ($Undo) {
    $done = Invoke-L2PyUndo
    Log "`nSETUP 27 UNDO FINISHED: $done"
  } else {
    $done = Invoke-L2PyInstall
    Log "`nSETUP 27 FINISHED: $done"
  }
} catch {
  $reason = $_.Exception.Message
  if ($Undo) { Log "`nSETUP 27 UNDO FAILED: $reason" } else { Log "`nSETUP 27 FAILED: $reason" }
  exit 1
}
