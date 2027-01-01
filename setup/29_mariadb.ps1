# Step 29 (12.12, owner's quiz and the architect's note, ADR-0065): MariaDB 12.3.4 (LTS) from mariadb.org as a Windows service - a
# TEMPORARY step, until the variant with a built-in database (debt #36 of the layer). Step 02 then finds the server with step 19, takes
# its port and asks for the root password as always; this step never creates the database of the game.
#  What is found decides (before anything is downloaded):
#   - the record of this step (setup\logs\29_mariadb_state.json, format 1): damaged or of another Windows user (SID) - a refusal,
#     nothing changed; 'installing' with its msiexec still running - "wait"; the product (the Uninstall entry named by the product code
#     of the record) and the service of the record both there - an 'installing' record is read to its end ('installed') and the step
#     goes on to the password;
#     'installed' + root 'open' - only the password; 'installed' + root 'set' - FINISHED; root 'unknown' - FAILED with step 02a; neither
#     the product nor the service - the record is removed and the step goes on as with no record; only one of them - a refusal;
#   - no record: step 19 recommends a server - FINISHED, nothing to install; an Uninstall entry "MariaDB 12.3..." or a folder of the
#     program that is not empty (its data folder after an undo) - a refusal; otherwise the install (no server, or only old ones - this
#     one goes next to them, on a free port).
#  The service: the first free name of MariaDB, MariaDB_12.3, MariaDB_L2 (by the name and the display name of every service). The port:
#  the first of 3306...3315 with no listener on any address and not the port of any server of step 19 (a stopped one too). A port taken
#  between the choice and the start is not locked against: the step fails by the facts, a new run picks again.
#  The order of the install: the pinned MSI (backup\mariadb\mariadb-12.3.4-winx64.msi through .part, SHA-256 checked; the size is not
#  known - -1, not checked) -> its product code read from it -> the new root password typed twice, hidden, in this window (6+ characters,
#  printable ASCII, no ' and no \; 3 attempts) -> the record 'installing' (root 'open', the product code), atomically -> msiexec with
#  administrator rights (the only elevated process: Start-Process -Verb RunAs; the question of Windows declined - the record removed,
#  nothing installed):
#    /i "<msi>" /qn /norestart /l*v "setup\logs\29_mariadb_msi.log" INSTALLDIR="<dir>" DATADIR="<dir>\data" SERVICENAME=<name>
#    PORT=<port> ALLOWREMOTEROOTACCESS=""
#  (no PASSWORD: the command line of a process can be read by others and goes into the audit log of Windows). msiexec is never killed:
#  after its timeout the step fails, the record stays 'installing', the next run reads the result. Then the record is 'installed' with
#  the product code, the print of bin\mariadbd.exe (size | CreationTimeUtc ticks | LastWriteTimeUtc ticks) and root 'open' (a window
#  closed now leaves root without a password until step 29 runs again; it then only sets the password).
#  The password: root logs in with an empty password over TCP (bin\mariadb.exe --no-defaults --protocol=TCP --host=127.0.0.1 --port=N
#  --user=root), the hosts of root are read from mysql.user and ALTER USER runs for each of them - the SQL goes into the stdin of the
#  client, never on its command line; then the new password logs in (a --defaults-file in setup\tmp\29_<PID>_<start>, removed right
#  after its one use) and gives 12.3.4 and the chosen port, and an empty password is refused on 127.0.0.1 and on localhost. An empty
#  password refused right after the install - root 'unknown', FAILED: run 02a_reset_root.bat, then step 02 (the record is good for the
#  undo). The password is never on a command line, in an environment variable, in a log, in the record or on disk after the step.
#  Success - all five: the Uninstall entry of the product; the service of the record runs and its program is inside the program
#  folder; the port answers; the new password logs in with 12.3.4 and the chosen port; the empty password is refused.
#  -Undo: only with a record of this Windows user in state 'installed' whose product (Uninstall entry with the recorded code), service
#  (its program inside the program folder) and print of bin\mariadbd.exe are there; the Login / Game server running (or the list of
#  processes not readable) - a refusal. Then, with administrator rights for msiexec only:
#    /i "<msi>" REMOVE=ALL CLEANUPDATA="" /qn /norestart /l*v "setup\logs\29_mariadb_msi_undo.log"
#  (the MSI gone - downloaded and checked again). After it the service and the entry are gone; the data folder is never touched by
#  this step - its path goes to the log and to the end line; the record and the MSI are removed. (Windows Settings - Apps removes the
#  data folder too: the MSI default is CLEANUPDATA=1.)
#  The review of 12.12 (owner's quiz, ADR-0065): one run at a time - setup\logs\29_mariadb.lock is held for the whole run of the step
#  and of the undo (as the locks of steps 09 / 23 / 28: the holder keeps the file open for writing, others only read the token - its
#  PID; a killed holder frees it); a second run is refused before the log, so the log of the running one stays. A 32-bit PowerShell
#  on 64-bit Windows (another view of the registry and of the program folders) and a 32-bit Windows - a refusal before any change.
#  The record keeps the MSI as a path from the project folder (a moved project keeps its record); the step never uses that field as a
#  path - the MSI is always <MsiDir>\mariadb-12.3.4-winx64.msi. The password set by ALTER USER (exit code 0) is written as root 'set'
#  at once; an ALTER USER that failed - an empty login is tried again: it logs in - root 'open' (a new run sets the password), it does
#  not - root 'unknown' (the password may be set in part: 02a, then step 02). The undo counts a java.exe whose command line cannot be
#  read (empty) as a possible Login / Game server.
#  The log starts anew right after the lock; everything after it runs inside the try of the end lines.
#  The product (15.12, owner's quiz after the first real install, ADR-0065): the MSI of 12.3.4 makes TWO Uninstall entries with the same
#  DisplayName "MariaDB 12.3 (x64)" - the key {product code}, hidden (SystemComponent=1), and the key "MariaDB 12.3 (x64)", the one
#  Windows Settings - Apps shows. The step waited for exactly one entry and failed after a good install. Now it reads ProductCode from
#  the pinned MSI itself (Get-L2MariaMsiCode, read only) and its product is the Uninstall entry whose key is that code; how many other
#  entries "MariaDB 12.3..." there are changes nothing. An 'installing' record of the earlier step has no code - it is read from the
#  MSI (downloaded again when it is gone) only when there is an entry to look through; then the run goes on to the password, with no
#  second msiexec. With no record any entry "MariaDB 12.3..." is still a refusal.
#  The review of 15.12 (owner's quiz): an 'installing' record is taken to its end only when its data folder was made while that install
#  ran (Test-L2MariaInstallTime) - the same MSI installed later by the user has the same product code, folder and service; the service of
#  the record that runs a program of another folder is not ours - with no entry of our code the record is stale; the PID of msiexec is
#  looked at only while the record has no exit code (after a restart of Windows it may be any process).
# For the harness (tools\setup_test\MariaDbStepTest.ps1): -MsiUrl / -MsiSha256 / -MsiBytes, -MsiDir, -InstallDir, -StateFile,
# -LogFile, -LockFile, -MsiexecCommand, -NoElevate (the harness only: msiexec without -Verb RunAs), -RegistryRoots (a folder is a stand-in
# registry: a key is a folder, a value is a file <name>.value), -ServicesRoot (a folder of services: <name>\DisplayName.value,
# PathName.value, State.value), -ProcessFile (JSON of the java processes: ProcessId, CommandLine; a missing file is "not readable"),
# -FoundFile (JSON of the servers of step 19), -ListenersFile (a port per line), -PortFirst / -PortLast, -TimeoutSec,
# -ServiceWaitSec. None of them carries a password: it is typed in the window, or read from the input when the input is redirected.
# Logs: setup\logs\29_mariadb.log; msiexec: setup\logs\29_mariadb_msi.log, 29_mariadb_msi_undo.log.
param([switch]$Undo,
  [string]$MsiUrl = 'https://archive.mariadb.org/mariadb-12.3.4/winx64-packages/mariadb-12.3.4-winx64.msi',
  [string]$MsiSha256 = '5defb68d4d899dbd0900759af6cbe01a1dbeaf6b2322134c8fd4793c9b88ecac',
  [long]$MsiBytes = -1, [string]$MsiDir = '', [string]$InstallDir = '', [string]$StateFile = '', [string]$LogFile = '',
  [string]$MsiexecCommand = '', [switch]$NoElevate, [string[]]$RegistryRoots = $null, [string]$ServicesRoot = '', [string]$ProcessFile = '',
  [string]$FoundFile = '', [string]$ListenersFile = '', [int]$PortFirst = 3306, [int]$PortLast = 3315, [int]$TimeoutSec = 1800,
  [int]$ServiceWaitSec = 90, [string]$LockFile = '')
$ErrorActionPreference = 'Stop'

# The step lock (the same two functions as in setup\23_update.ps1 and 28_git.ps1): the holder keeps the file open for writing and lets
# others only read it - a second holder is refused, the token inside can be read. A killed holder frees the lock by itself.
function Enter-L2StepLock {
  param($LockPath, [string]$Token)
  $stream = $null
  try { $stream = New-Object IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) }
  catch { return $null }
  try {
    $bytes = [Text.Encoding]::ASCII.GetBytes("$Token")
    $stream.SetLength(0)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch { $stream.Dispose(); return $null }
  return $stream
}

function Test-L2StepLock {
  param($LockPath)
  $state = @{ Held = $false; Token = '' }
  $probe = $null
  # 10.12 (ADR-0072): no typed catch - once PS 5.1 compiles this function it stops unwrapping the error of New-Object (a held lock read as free).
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

# One run at a time: the lock first, before the log - a second run must not start the log of the running one anew (its end line goes
# to the screen only).
if (-not $LockFile) {
  $LockFile = Join-Path $PSScriptRoot 'logs\29_mariadb.lock'
}
$stepLock = $null
try {
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LockFile))
  $stepLock = Enter-L2StepLock $LockFile "$PID"
} catch { $stepLock = $null }
if (-not $stepLock) {
  $lockState = Test-L2StepLock $LockFile
  $reason = if ($lockState.Held) { "step 29 already runs (the lock $LockFile is held$(if ($lockState.Token) { " by PID $($lockState.Token)" })) - wait until it ends, then run this step again. Nothing was changed." } else { "the lock $LockFile cannot be opened. Nothing was changed." }
  if ($Undo) { Write-Host "`nSETUP 29 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 29 FAILED: $reason" }
  exit 1
}

# The log starts anew right after the lock (as steps 27 and 28). A log that cannot be started - the end line on the screen only, exit 1.
if (-not $LogFile) {
  $LogFile = Join-Path $PSScriptRoot 'logs\29_mariadb.log'
}
try {
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
  Set-Content -LiteralPath $LogFile -Value "29_mariadb $(Get-Date)" -Encoding UTF8
} catch {
  $reason = "the log $LogFile cannot be started - $($_.Exception.Message)"
  if ($Undo) { Write-Host "`nSETUP 29 UNDO FAILED: $reason" } else { Write-Host "`nSETUP 29 FAILED: $reason" }
  exit 1
}
$TmpDir = $null

function Log { param($Message) Write-Host $Message; Add-Content -LiteralPath $LogFile -Value $Message -Encoding UTF8 }

# A path from the project folder when it is inside it, else the full path.
function Get-L2MariaShown {
  param([string]$FullPath)
  if ($FullPath.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase)) { return $FullPath.Substring($Root.Length + 1) }
  return $FullPath
}

# A full path as it is: rooted, no '..', no '/', GetFullPath gives it back unchanged.
function Test-L2MariaFullPath {
  param([string]$PathText)
  if ((-not $PathText) -or (-not [IO.Path]::IsPathRooted($PathText))) { return $false }
  try { $fullText = [IO.Path]::GetFullPath($PathText) } catch { return $false }
  return ($fullText.TrimEnd('\') -ceq $PathText.TrimEnd('\'))
}

# Is the path inside the folder (below it, not the folder itself).
function Test-L2MariaInside {
  param([string]$PathText, [string]$Folder)
  if ((-not $PathText) -or (-not $Folder)) { return $false }
  try { $fullText = [IO.Path]::GetFullPath($PathText.Trim().Trim('"')) } catch { return $false }
  return $fullText.StartsWith($Folder.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)
}

function Get-L2MariaFileSha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = [IO.File]::OpenRead($FilePath)
    try { $digest = $hasher.ComputeHash($stream) } finally { $stream.Dispose() }
  } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}

# The print of a file: "<length>|<CreationTimeUtc ticks>|<LastWriteTimeUtc ticks>"; '' - no file.
function Get-L2MariaFilePrint {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $fileInfo = New-Object IO.FileInfo($FilePath)
  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}

# The record written atomically: a temporary file next to it, then replaced (as step 28).
function Save-L2MariaRecord {
  param($RecordTable)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($StateFile))
  $temp = $StateFile + '.tmp'
  [IO.File]::WriteAllText($temp, (ConvertTo-Json -InputObject $RecordTable -Depth 4), (New-Object System.Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($StateFile)) { [IO.File]::Replace($temp, $StateFile, [NullString]::Value) } else { [IO.File]::Move($temp, $StateFile) }
}

# The record of the file as an ordered table (the fields of format 1), to change and save again.
function ConvertTo-L2MariaRecordData {
  param($RecordObject)
  $table = [ordered]@{}
  foreach ($field in $RecordFields) { $table[$field] = $RecordObject.$field }
  return $table
}

# The field msi of the record leads inside MsiDir (a path from the project folder, or a full one) - as step 28 checks its installer
# field. The step never uses it as a path: the MSI is always <MsiDir>\mariadb-12.3.4-winx64.msi.
function Test-L2MariaMsiField {
  param([string]$Recorded)
  if (-not $Recorded) { return $false }
  try {
    $recordedFull = if ([IO.Path]::IsPathRooted($Recorded)) { [IO.Path]::GetFullPath($Recorded) } else { [IO.Path]::GetFullPath([IO.Path]::Combine($Root, $Recorded)) }
  } catch { return $false }
  return $recordedFull.StartsWith($MsiDir + '\', [StringComparison]::OrdinalIgnoreCase)
}

# The record of step 29: @{ Why; Data }. Why '' - read and checked; 'none' - no file; otherwise why it cannot be used.
function Read-L2MariaRecord {
  param()
  $read = @{ Why = ''; Data = $null }
  if (-not [IO.File]::Exists($StateFile)) { $read.Why = 'none'; return $read }
  try {
    $text = (New-Object System.Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($StateFile)).TrimStart([char]0xFEFF)
    $data = ConvertFrom-Json $text
  } catch { $read.Why = "it cannot be read: $($_.Exception.Message)"; return $read }
  $damaged = ''
  if ($data -isnot [Management.Automation.PSCustomObject]) { $damaged = 'not a JSON object' }
  elseif ("$($data.format)" -ne '1') { $damaged = "format '$($data.format)', 1 expected" }
  elseif ($data.state -notin @('installing', 'installed')) { $damaged = "state '$($data.state)', installing or installed expected" }
  elseif ($data.root -notin @('open', 'set', 'unknown')) { $damaged = "root '$($data.root)', open, set or unknown expected" }
  elseif ([string]$data.version -ne $PinnedVersion) { $damaged = "version '$($data.version)', this step installs $PinnedVersion" }
  elseif (-not (Test-L2MariaFullPath ([string]$data.install_dir))) { $damaged = "install_dir '$($data.install_dir)' is not a full path" }
  elseif ([string]$data.data_dir -ne (Join-Path ([string]$data.install_dir).TrimEnd('\') 'data')) { $damaged = "data_dir '$($data.data_dir)' is not <install_dir>\data" }
  elseif ($ServiceNames -notcontains [string]$data.service) { $damaged = "service '$($data.service)' is not one of $($ServiceNames -join ', ')" }
  elseif (("$($data.port)" -notmatch '^\d{1,5}$') -or ([int]"$($data.port)" -lt 1) -or ([int]"$($data.port)" -gt 65535)) { $damaged = "port '$($data.port)'" }
  elseif (-not (Test-L2MariaMsiField ([string]$data.msi))) { $damaged = "msi '$($data.msi)' is not inside $MsiDir" }
  elseif ([string]$data.sha256 -notmatch '^[0-9a-fA-F]{64}$') { $damaged = "sha256 '$($data.sha256)' is not 64 hex digits" }
  elseif (-not [string]$data.user_sid) { $damaged = 'no user_sid' }
  if ($damaged) { $read.Why = "it is damaged: $damaged"; return $read }
  $read.Data = $data
  return $read
}

function Get-L2MariaMismatchText {
  param([string]$HaveSha, [string]$WantSha, [long]$HaveBytes, [long]$WantBytes)
  $bytesPart = if ($WantBytes -ge 0) { "$HaveBytes bytes, expected $WantBytes" } else { "$HaveBytes bytes" }
  return "the downloaded file is not the pinned $MsiName (SHA-256 $HaveSha, expected $WantSha; $bytesPart). The file was deleted, nothing was changed. If a second run says the same - tell the developers and do not install that file."
}

# The pinned MSI at $MsiFile, checked: SHA-256 and (when -MsiBytes >= 0) the size. A file there is checked again; a wrong one is deleted
# and the step stops. The download goes to <file>.part and is renamed after the check.
function Get-L2MariaMsi {
  param()
  $wantSha = $MsiSha256.ToLowerInvariant()
  [void][IO.Directory]::CreateDirectory($MsiDir)
  if ([IO.File]::Exists($MsiFile)) {
    $gotSha = Get-L2MariaFileSha $MsiFile
    $gotBytes = (New-Object IO.FileInfo($MsiFile)).Length
    if (($gotSha -eq $wantSha) -and (($MsiBytes -lt 0) -or ($gotBytes -eq $MsiBytes))) { Log "MSI: $(Get-L2MariaShown $MsiFile) is there, SHA-256 $gotSha matches"; return $MsiFile }
    [IO.File]::Delete($MsiFile)
    throw (Get-L2MariaMismatchText $gotSha $wantSha $gotBytes $MsiBytes)
  }
  $part = $MsiFile + '.part'
  if ([IO.File]::Exists($part)) { [IO.File]::Delete($part) }
  Log "Downloading $MsiUrl -> $(Get-L2MariaShown $part)"
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $webClient = New-Object System.Net.WebClient
    try { $webClient.DownloadFile($MsiUrl, $part) } finally { $webClient.Dispose() }
  } catch {
    $netError = $_.Exception.GetBaseException().Message.Trim().TrimEnd('.')
    if ([IO.File]::Exists($part)) { [IO.File]::Delete($part) }
    throw "cannot download ${MsiUrl}: $netError. Nothing was changed. Check the internet connection and run this step again."
  }
  $gotSha = Get-L2MariaFileSha $part
  $gotBytes = (New-Object IO.FileInfo($part)).Length
  if (($gotSha -ne $wantSha) -or (($MsiBytes -ge 0) -and ($gotBytes -ne $MsiBytes))) {
    [IO.File]::Delete($part)
    throw (Get-L2MariaMismatchText $gotSha $wantSha $gotBytes $MsiBytes)
  }
  [IO.File]::Move($part, $MsiFile)
  Log "MSI: $(Get-L2MariaShown $MsiFile), $gotBytes bytes, SHA-256 $gotSha (pinned)"
  return $MsiFile
}

# The product code of an MSI - {GUID}, the name of its Uninstall key (15.12, owner's quiz, ADR-0065): read from its table Property with
# the Windows Installer object, the file opened read-only (mode 0), nothing installed. Everything is released before the return: the
# undo deletes that file. The index of StringData must be a plain [int] (a PSObject gives DISP_E_TYPEMISMATCH).
function Get-L2MariaMsiCode {
  param([string]$MsiPath)
  $installer = $null; $database = $null; $view = $null; $row = $null
  $codeText = ''
  $readError = ''
  try {
    $installer = New-Object -ComObject WindowsInstaller.Installer
    $database = $installer.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $installer, [object[]]@($MsiPath, [int]0))
    $view = $database.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $database, [object[]]@('SELECT `Value` FROM `Property` WHERE `Property`=''ProductCode'''))
    [void]$view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null)
    $row = $view.GetType().InvokeMember('Fetch', 'InvokeMethod', $null, $view, $null)
    if ($row) { $codeText = [string]$row.GetType().InvokeMember('StringData', 'GetProperty', $null, $row, [object[]]@([int]1)) } else { $readError = 'it has no ProductCode' }
  } catch { $readError = "Windows Installer does not read it as an MSI ($($_.Exception.GetBaseException().Message.Trim().TrimEnd('.')))" }
  finally {
    if ($view) { try { [void]$view.GetType().InvokeMember('Close', 'InvokeMethod', $null, $view, $null) } catch { } }
    foreach ($comPart in @($row, $view, $database, $installer)) { if ($comPart) { try { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($comPart) } catch { } } }
  }
  if ((-not $readError) -and ($codeText -notmatch '^\{[0-9A-Fa-f]{8}(-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}\}$')) { $readError = "its ProductCode '$codeText' is not a {GUID}" }
  if ($readError) { throw "the product code of the MariaDB installer $MsiPath cannot be read: $readError. This run installed nothing and changed nothing. Run this step again; if it says the same - tell the developers." }
  return $codeText
}

# A time of the record in UTC ("yyyy-MM-ddTHH:mm:ssZ" as the step writes it, or the DateTime ConvertFrom-Json may make of it); $null - it
# cannot be read.
function ConvertTo-L2MariaUtc {
  param($TimeValue)
  if ($TimeValue -is [DateTime]) {
    if ($TimeValue.Kind -eq [DateTimeKind]::Unspecified) { return [DateTime]::SpecifyKind($TimeValue, [DateTimeKind]::Utc) }
    return $TimeValue.ToUniversalTime()
  }
  $parsedTime = [DateTime]::MinValue
  $timeStyle = [Globalization.DateTimeStyles]'AssumeUniversal, AdjustToUniversal'
  if ([DateTime]::TryParseExact([string]$TimeValue, 'yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture, $timeStyle, [ref]$parsedTime)) { return $parsedTime }
  return $null
}

# Was a folder made ($MadeUtc) while the install of the record ran: from 5 min before its start to 2 min after its end; an end not
# recorded (the window closed while msiexec ran) - to $LimitSec + 10 min after the start. A time that cannot be read - no.
function Test-L2MariaInstallTime {
  param($MadeUtc, $StartedValue, $FinishedValue, [int]$LimitSec)
  $startedAt = ConvertTo-L2MariaUtc $StartedValue
  if (($null -eq $MadeUtc) -or ($null -eq $startedAt)) { return $false }
  if ("$FinishedValue") {
    $finishedAt = ConvertTo-L2MariaUtc $FinishedValue
    if ($null -eq $finishedAt) { return $false }
    $lastAt = $finishedAt.AddMinutes(2)
  } else { $lastAt = $startedAt.AddSeconds($LimitSec).AddMinutes(10) }
  return (($MadeUtc -ge $startedAt.AddMinutes(-5)) -and ($MadeUtc -le $lastAt))
}

# When a folder was made (UTC; only its attributes - the rights of an ordinary user are enough); $null - no folder or not readable.
function Get-L2MariaFolderMade {
  param([string]$FolderPath)
  try {
    $folderInfo = New-Object IO.DirectoryInfo($FolderPath)
    if (-not $folderInfo.Exists) { return $null }
    return $folderInfo.CreationTimeUtc
  } catch { return $null }
}

# The exit code of msiexec: @{ Code (0x8007NNNN cut to its low word); Text; Ok }.
function Get-L2MariaExitMeaning {
  param([long]$ExitCode)
  $unsigned = $ExitCode -band 4294967295
  $code = $ExitCode
  if (($unsigned -shr 16) -eq 32775) { $code = $unsigned -band 65535 }
  switch ($code) {
    0 { return @{ Code = 0; Text = 'success'; Ok = $true } }
    3010 { return @{ Code = 3010; Text = 'success, Windows asks for a restart'; Ok = $true } }
    1641 { return @{ Code = 1641; Text = 'success, Windows asks for a restart'; Ok = $true } }
    1602 { return @{ Code = 1602; Text = 'cancelled'; Ok = $false } }
    1618 { return @{ Code = 1618; Text = 'Windows Installer is busy with another installation - wait for it and run again'; Ok = $false } }
    1603 { return @{ Code = 1603; Text = 'a fatal error during the installation'; Ok = $false } }
    1638 { return @{ Code = 1638; Text = 'another version of MariaDB 12.3 is installed already'; Ok = $false } }
  }
  return @{ Code = $code; Text = ('an unknown code, hex 0x{0:X8}' -f ($code -band 4294967295)); Ok = $false }
}

# A value of a registry key, or of a stand-in key (a folder: the value is the file <name>.value); $null when there is none.
function Get-L2MariaKeyValue {
  param([string]$KeyPath, [string]$ValueName)
  $key = Get-Item -LiteralPath $KeyPath -ErrorAction SilentlyContinue
  if (-not $key) { return $null }
  if ($key -is [Microsoft.Win32.RegistryKey]) {
    $got = $key.GetValue($ValueName)
    if ($null -eq $got) { return $null }
    return [string]$got
  }
  $valueFile = Join-Path $KeyPath ($ValueName + '.value')
  if (-not [IO.File]::Exists($valueFile)) { return $null }
  return ([IO.File]::ReadAllText($valueFile)).Trim()
}

# The names of the sub keys of a registry key, or of a stand-in key (the sub folders).
function Get-L2MariaSubKeys {
  param([string]$KeyPath)
  return @(Get-ChildItem -LiteralPath $KeyPath -ErrorAction SilentlyContinue | Where-Object { $_.PSIsContainer } | ForEach-Object { $_.PSChildName })
}

# The Uninstall entries of MariaDB 12.3 (DisplayName "MariaDB 12.3..."), both views of the registry: @{ Code (the name of the key); Name }.
# Only read. One MSI makes two of them (the header): the product is the entry whose Code is the product code.
function Get-L2MariaProducts {
  param()
  $products = @()
  foreach ($regRoot in $RegRootList) {
    $uninstallKey = Join-Path $regRoot 'Microsoft\Windows\CurrentVersion\Uninstall'
    foreach ($codeName in (Get-L2MariaSubKeys $uninstallKey)) {
      $shownName = Get-L2MariaKeyValue (Join-Path $uninstallKey $codeName) 'DisplayName'
      if ($shownName -and ($shownName -like 'MariaDB 12.3*')) { $products += [pscustomobject]@{ Code = $codeName; Name = $shownName } }
    }
  }
  return $products
}

# The Windows services (Win32_Service, only read) or the stand-in folder: @{ Name; DisplayName; PathName; State }.
function Get-L2MariaServices {
  param()
  if ($ServicesRoot) {
    $standIn = @()
    foreach ($svcFolder in @(Get-ChildItem -LiteralPath $ServicesRoot -Directory -ErrorAction Stop)) {
      $standIn += [pscustomobject]@{ Name = $svcFolder.Name; DisplayName = [string](Get-L2MariaKeyValue $svcFolder.FullName 'DisplayName')
        PathName = [string](Get-L2MariaKeyValue $svcFolder.FullName 'PathName'); State = [string](Get-L2MariaKeyValue $svcFolder.FullName 'State') }
    }
    return $standIn
  }
  try { $winServices = @(Get-CimInstance Win32_Service -ErrorAction Stop) } catch { throw "the list of Windows services cannot be read ($($_.Exception.Message)). Nothing was changed - run this step again." }
  return @($winServices | ForEach-Object { [pscustomobject]@{ Name = [string]$_.Name; DisplayName = [string]$_.DisplayName; PathName = [string]$_.PathName; State = [string]$_.State } })
}

# The program of a service from its PathName (as step 19 reads it).
function Get-L2MariaServiceExe {
  param([string]$PathText)
  if ($PathText -match '^\s*"([^"]+)"') { return $Matches[1] }
  return ($PathText -split '\s+--')[0].Trim()
}

# The servers of step 19 (Get-L2MariaDb) or of the stand-in file (JSON).
function Get-L2MariaFound {
  param()
  if ($FoundFile) {
    try { $parsed = ConvertFrom-Json ([IO.File]::ReadAllText($FoundFile)) } catch { throw "the list of database servers ($FoundFile) cannot be read - $($_.Exception.Message). Nothing was changed." }
    foreach ($oneServer in @($parsed)) { if ($oneServer) { $oneServer } }
    return
  }
  return @(Get-L2MariaDb)
}

# The TCP ports with a listener on any address (only read) or of the stand-in file (a port per line).
function Get-L2MariaListeners {
  param()
  if ($ListenersFile) { return @([IO.File]::ReadAllLines($ListenersFile) | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^\d{1,5}$' } | ForEach-Object { [int]$_ }) }
  return @([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | ForEach-Object { $_.Port })
}

# The first port of -PortFirst..-PortLast without a listener and not the port of a server of step 19 (a stopped one too); 0 - none.
function Select-L2MariaPort {
  param($TakenPorts, $ServerList)
  for ($tryPort = $PortFirst; $tryPort -le $PortLast; $tryPort++) {
    if (@($TakenPorts) -contains $tryPort) { continue }
    if (@($ServerList | Where-Object { $_ -and ("$($_.Port)" -eq "$tryPort") }).Count -gt 0) { continue }
    return $tryPort
  }
  return 0
}

# The first name of $ServiceNames that no service has as its name or its display name; '' - none.
function Select-L2MariaServiceName {
  param($ServiceList)
  foreach ($wantName in $ServiceNames) {
    if (@($ServiceList | Where-Object { ($_.Name -ieq $wantName) -or ($_.DisplayName -ieq $wantName) }).Count -eq 0) { return $wantName }
  }
  return ''
}

# The java.exe processes of the Login / Game server (as step 02): @{ Ok; List; Why } - Ok $false when the list cannot be read.
function Get-L2MariaJavaServers {
  param()
  $javaList = $null
  if ($ProcessFile) {
    try { $javaList = @(ConvertFrom-Json ([IO.File]::ReadAllText($ProcessFile)) | ForEach-Object { $_ }) } catch { return @{ Ok = $false; List = @(); Why = $_.Exception.Message } }
  } else {
    try { $javaList = @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction Stop) } catch { return @{ Ok = $false; List = @(); Why = $_.Exception.Message } }
  }
  # 12.12 (owner's quiz): a java.exe whose command line cannot be read (empty - another user's or an elevated process) may be the
  # Login / Game server too - it counts as one.
  return @{ Ok = $true; List = @($javaList | Where-Object { $_ -and ((-not "$($_.CommandLine)".Trim()) -or ("$($_.CommandLine)" -match 'GameServer\.jar|LoginServer\.jar')) }); Why = '' }
}

# The msiexec of an earlier run still runs: a process with that id, its path unreadable (elevated) or the path of msiexec.
function Test-L2MariaMsiexecAlive {
  param([long]$ProcId)
  if ($ProcId -le 0) { return $false }
  $seenProc = Get-Process -Id $ProcId -ErrorAction SilentlyContinue
  if (-not $seenProc) { return $false }
  $seenPath = $null
  try { $seenPath = $seenProc.Path } catch { $seenPath = $null }
  if (-not $seenPath) { return $true }
  return ($seenPath -ieq $MsiexecExe)
}

# '' - the password keeps the rule (step 02a's: 6+ characters, no ' and no \; plus only printable ASCII: the stdin of the client and the
# file of the login would give other bytes for other letters); otherwise what is wrong with it (never the password itself).
function Test-L2MariaPasswordRule {
  param([string]$Candidate)
  if ($Candidate.Length -lt 6) { return 'is shorter than 6 characters' }
  if ($Candidate -match "['\\]") { return "has ' or \" }
  if ($Candidate -cmatch '[^\x20-\x7E]') { return 'has a character other than English letters, digits, space and the signs of the keyboard' }
  return ''
}

# One hidden line typed in this window (Read-Host -AsSecureString, as steps 02 and 02a ask); a redirected input (the harness) - one line
# of it. Never logged.
function Read-L2MariaSecret {
  param([string]$Prompt)
  if ([Console]::IsInputRedirected) {
    $typedLine = [Console]::In.ReadLine()
    if ($null -eq $typedLine) { throw "no password was typed: the input of this window is closed - run setup\29_mariadb.bat in its own window or with the button of the wizard. $script:NothingNote" }
    Write-Host "${Prompt}: (read from the input)"
    return $typedLine
  }
  $secure = Read-Host $Prompt -AsSecureString
  $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
  try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

# The new root password, typed twice; 3 attempts. $NothingNote - what the stop says was changed.
function Read-L2MariaRootPassword {
  param([string]$NothingNote)
  $script:NothingNote = $NothingNote
  Log "`n== The new root password of MariaDB (typed here, hidden; write it down - step 02 asks for it) =="
  for ($attempt = 1; $attempt -le 3; $attempt++) {
    $firstTyped = Read-L2MariaSecret "Type a NEW MariaDB root password (attempt $attempt of 3; 6+ characters: English letters, digits, signs; no ' and no \)"
    $secondTyped = Read-L2MariaSecret 'Type the same password again'
    if ($firstTyped -cne $secondTyped) { Log "The two passwords differ - type them again (attempt $attempt of 3)."; continue }
    $ruleBreak = Test-L2MariaPasswordRule $firstTyped
    if ($ruleBreak) { Log "The password $ruleBreak - type another one (attempt $attempt of 3)."; continue }
    Log 'Password accepted (it is not shown and not written anywhere).'
    return $firstTyped
  }
  throw "no password was accepted in 3 attempts (6+ characters: English letters, digits, signs; no ' and no \; the same twice). $NothingNote Run this step again."
}

# msiexec with administrator rights (the only elevated process of the step): the Process, or $null when the question of Windows was
# declined (error 1223 - the text of Start-Process carries its message, in the language of Windows). -NoElevate: the harness only.
function Start-L2MariaMsiexec {
  param([string]$ArgLine)
  try {
    if ($NoElevate) { $launched = Start-Process -FilePath $MsiexecExe -ArgumentList $ArgLine -PassThru -WindowStyle Hidden }
    else { $launched = Start-Process -FilePath $MsiexecExe -ArgumentList $ArgLine -Verb RunAs -PassThru -WindowStyle Hidden }
  } catch {
    $declinedText = (New-Object ComponentModel.Win32Exception 1223).Message
    $startError = $_.Exception
    while ($startError) {
      if ((($startError -is [ComponentModel.Win32Exception]) -and ($startError.NativeErrorCode -eq 1223)) -or ($declinedText -and $startError.Message.Contains($declinedText))) { return $null }
      $startError = $startError.InnerException
    }
    throw "msiexec could not be started: $($_.Exception.Message)"
  }
  # The handle is taken now: without it the exit code of a process of Start-Process may stay empty.
  $null = $launched.Handle
  return $launched
}

# A run of the client: SQL into its stdin (never on its command line), no window. @{ Code ($null - no answer in 30 s, then it is killed:
# it is this step's own client); Out (stdout and stderr) }.
function Invoke-L2MariaClient {
  param([string]$ClientExe, [string]$ArgLine, [string]$SqlText)
  $plainUtf8 = New-Object System.Text.UTF8Encoding($false)
  $startInfo = New-Object System.Diagnostics.ProcessStartInfo
  $startInfo.FileName = $ClientExe
  $startInfo.Arguments = $ArgLine
  $startInfo.UseShellExecute = $false
  $startInfo.CreateNoWindow = $true
  $startInfo.RedirectStandardInput = $true
  $startInfo.RedirectStandardOutput = $true
  $startInfo.RedirectStandardError = $true
  $startInfo.StandardOutputEncoding = $plainUtf8
  $startInfo.StandardErrorEncoding = $plainUtf8
  $startInfo.WorkingDirectory = Split-Path -Parent $ClientExe
  # .NET Framework writes the preamble of the console input encoding into the pipe when it starts the process - a UTF-8 BOM after the
  # chcp 65001 of the .bat, in front of the SQL. The same code page without the preamble for the start only.
  $keptEncoding = $null
  if ([Console]::InputEncoding.GetPreamble().Length -gt 0) { $keptEncoding = [Console]::InputEncoding; [Console]::InputEncoding = $plainUtf8 }
  try { $clientProc = [Diagnostics.Process]::Start($startInfo) } finally { if ($keptEncoding) { [Console]::InputEncoding = $keptEncoding } }
  try {
    $outTask = $clientProc.StandardOutput.ReadToEndAsync()
    $errTask = $clientProc.StandardError.ReadToEndAsync()
    try { $clientProc.StandardInput.Write($SqlText); $clientProc.StandardInput.Close() } catch [IO.IOException] { }
    if (-not $clientProc.WaitForExit(30000)) { try { $clientProc.Kill() } catch { }; return @{ Code = $null; Out = 'no answer in 30 s' } }
    [void][Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 5000)
    return @{ Code = $clientProc.ExitCode; Out = ("$($outTask.Result)`n$($errTask.Result)").Trim() }
  } finally { $clientProc.Dispose() }
}

# The error of a client run for a log line: only "ERROR <number>" and the first line when it carries no SQL (an error of a statement
# may quote it - the ALTER USER has the password).
function Get-L2MariaClientError {
  param($ClientRun, [bool]$QuoteLine)
  if ($null -eq $ClientRun.Code) { return 'no answer in 30 s' }
  $firstLine = @("$($ClientRun.Out)" -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -First 1
  $errorNo = if ("$firstLine" -match '\bERROR (\d+)') { "ERROR $($Matches[1])" } else { "exit code $($ClientRun.Code)" }
  if ($QuoteLine -and $firstLine) { return "$errorNo - $(("$firstLine").Trim())" }
  return $errorNo
}

function Test-L2MariaDenied {
  param($ClientRun)
  return (($null -ne $ClientRun.Code) -and ($ClientRun.Code -ne 0) -and ("$($ClientRun.Out)" -match '\bERROR 1045\b|Access denied'))
}

# The service of the record runs and the port answers: polled for up to -ServiceWaitSec. @{ Service; Running; Answers }.
function Wait-L2MariaReady {
  param([string]$SvcName, [int]$DbPort)
  $readyClock = [Diagnostics.Stopwatch]::StartNew()
  while ($true) {
    $svcNow = @(Get-L2MariaServices | Where-Object { $_.Name -ieq $SvcName }) | Select-Object -First 1
    $svcRuns = [bool]($svcNow -and ($svcNow.State -eq 'Running'))
    $portAnswers = $svcRuns -and (Test-L2DbPort $DbPort)
    if ($portAnswers -or ($readyClock.Elapsed.TotalSeconds -ge $ServiceWaitSec)) { return @{ Service = $svcNow; Running = $svcRuns; Answers = [bool]$portAnswers } }
    Start-Sleep -Milliseconds 500
  }
}

# The password of root on an installed MariaDB of the record (root 'open'), then the five conditions of success. The text of FINISHED.
function Complete-L2MariaRoot {
  param($RecordTable, [string]$NewPassword)
  $dbDir = ([string]$RecordTable.install_dir).TrimEnd('\')
  $dbPort = [int]$RecordTable.port
  $svcName = [string]$RecordTable.service
  $openNote = 'The record stays (root without a password): run this step again - it only sets the password.'
  Log "`n== The root password =="
  $ready = Wait-L2MariaReady $svcName $dbPort
  if (-not $ready.Running) { throw "the service $svcName does not run$(if ($ready.Service) { " (state $($ready.Service.State))" } else { ' (it is not there)' }) after $ServiceWaitSec s - start it (Windows Settings - Services) and run this step again. $openNote" }
  if (-not $ready.Answers) { throw "the service $svcName runs, but the port $dbPort does not answer after $ServiceWaitSec s (another program may have taken it between the choice and the start) - see $(Get-L2MariaShown $MsiLog). $openNote" }
  $clientExe = Join-Path $dbDir 'bin\mariadb.exe'
  if (-not [IO.File]::Exists($clientExe)) { throw "$clientExe is not there - the install is not complete. $openNote" }
  $openArgs = { param($HostName) "--no-defaults --protocol=TCP --host=$HostName --port=$dbPort --user=root --batch --skip-column-names" }
  $emptyRun = Invoke-L2MariaClient $clientExe (& $openArgs '127.0.0.1') "SELECT User, Host FROM mysql.user WHERE User='root';`n"
  if ($emptyRun.Code -ne 0) {
    if (Test-L2MariaDenied $emptyRun) {
      $RecordTable.root = 'unknown'
      Save-L2MariaRecord $RecordTable
      Log "root does not log in with an empty password ($(Get-L2MariaClientError $emptyRun $true)) - the record says root unknown."
      throw $UnknownText
    }
    throw "root cannot log in on 127.0.0.1:$dbPort ($(Get-L2MariaClientError $emptyRun $true)). $openNote"
  }
  $rootHosts = @(@("$($emptyRun.Out)" -split "`r?`n") | ForEach-Object { $cols = $_.Split("`t"); if (($cols.Count -ge 2) -and ($cols[0] -ceq 'root')) { $cols[1].Trim() } })
  if ($rootHosts.Count -eq 0) { throw "mysql.user has no account root (the answer: $(Get-L2MariaClientError $emptyRun $true)). $openNote" }
  Log "The accounts of root: $(($rootHosts | ForEach-Object { "root@$_" }) -join ', ')"
  $alterSql = (@($rootHosts | ForEach-Object { "ALTER USER 'root'@'$($_.Replace('\', '\\').Replace("'", "''"))' IDENTIFIED BY '$NewPassword';" }) -join "`n") + "`n"
  $alterRun = Invoke-L2MariaClient $clientExe (& $openArgs '127.0.0.1') $alterSql
  $alterSql = $null
  if ($alterRun.Code -ne 0) {
    # 12.12 (the review, owner's quiz): a part of the accounts may have the new password already - an empty login tells.
    $alterError = Get-L2MariaClientError $alterRun $false
    $afterRun = Invoke-L2MariaClient $clientExe (& $openArgs '127.0.0.1') "SELECT 1;`n"
    if ($afterRun.Code -eq 0) {
      $RecordTable.root = 'open'
      Save-L2MariaRecord $RecordTable
      throw "ALTER USER of root failed ($alterError); root still logs in with an empty password. $openNote"
    }
    $RecordTable.root = 'unknown'
    Save-L2MariaRecord $RecordTable
    Log "ALTER USER of root failed ($alterError) and an empty login is not let in now ($(Get-L2MariaClientError $afterRun $true)) - the record says root unknown."
    throw "ALTER USER of root failed ($alterError), and root no longer logs in with an empty password: the root password may be set in part. Run setup\02a_reset_root.bat (it sets a new root password), then step 02. The record stays - 29_mariadb_undo.bat removes this MariaDB."
  }
  # The password is set: the record says so at once - whatever stops the step from here on, root is no longer without a password.
  $RecordTable.root = 'set'
  Save-L2MariaRecord $RecordTable
  Log "ALTER USER ran for $($rootHosts.Count) account(s) of root - the record says root set."
  # The new password logs in: a file of the client in the folder of this run, removed right after its one use.
  if (-not $script:TmpDir) {
    $script:TmpDir = Get-L2TempDir '29' $PSScriptRoot
    $leftOver = Clear-L2TempDir $script:TmpDir 60
    foreach ($stuckPath in $leftOver.Failed) { Log "WARNING: $stuckPath (left by a run that ended) could not be removed - delete it by hand." }
  }
  $cnfFile = Join-Path $script:TmpDir ('root_' + [guid]::NewGuid().ToString('N') + '.cnf')
  try {
    [IO.File]::WriteAllText($cnfFile, "[client]`r`nuser=root`r`npassword=`"$($NewPassword.Replace('"', '\"'))`"`r`n", (New-Object System.Text.UTF8Encoding($false)))
    $newRun = Invoke-L2MariaClient $clientExe "--defaults-file=`"$cnfFile`" --protocol=TCP --host=127.0.0.1 --port=$dbPort --batch --skip-column-names" "SELECT VERSION(), @@port;`n"
  } finally { if ([IO.File]::Exists($cnfFile)) { [IO.File]::Delete($cnfFile) } }
  if (($newRun.Code -ne 0) -or ("$($newRun.Out)" -notmatch '(?m)^(\S+)\t(\d+)\s*$')) {
    $RecordTable.root = 'unknown'
    Save-L2MariaRecord $RecordTable
    Log "The new password does not log in ($(Get-L2MariaClientError $newRun $true)) - the record says root unknown."
    throw $UnknownText
  }
  $seenVersion = $Matches[1]
  $seenPort = [int]$Matches[2]
  $RecordTable.root = 'set'
  Save-L2MariaRecord $RecordTable
  Log "The new password logs in: version $seenVersion, port $seenPort - the record says root set."
  if ($seenVersion -notmatch ('^' + [regex]::Escape($PinnedVersion) + '(\D|$)')) { throw "the server answers version $seenVersion, not $PinnedVersion - this is not the MariaDB of this step. The root password is set; run 29_mariadb_undo.bat if you do not want it." }
  if ($seenPort -ne $dbPort) { throw "the server says its port is $seenPort, not the chosen $dbPort. The root password is set; step 02 takes the port the server says." }
  foreach ($emptyHost in '127.0.0.1', 'localhost') {
    $againRun = Invoke-L2MariaClient $clientExe (& $openArgs $emptyHost) "SELECT 1;`n"
    if (-not (Test-L2MariaDenied $againRun)) {
      $howAgain = if ($againRun.Code -eq 0) { 'it logs in' } else { Get-L2MariaClientError $againRun $true }
      throw "an empty root password on $emptyHost is not refused ($howAgain) - a root or an anonymous account without a password is left, MariaDB is not safe to use. Run 29_mariadb_undo.bat, then this step again."
    }
  }
  Log 'An empty password is refused on 127.0.0.1 and on localhost.'
  # The five conditions of success, the last look: the product, the service and its program, the port (the login and the empty password above).
  $productNow = @(Get-L2MariaProducts | Where-Object { $_.Code -eq $RecordTable.product_code })
  if ($productNow.Count -eq 0) { throw "the Uninstall entry $($RecordTable.product_code) of MariaDB 12.3 is gone - the install is not whole. The root password is set; run 29_mariadb_undo.bat, then this step again." }
  $readyNow = Wait-L2MariaReady $svcName $dbPort
  if ((-not $readyNow.Running) -or (-not $readyNow.Answers)) { throw "the service $svcName or its port $dbPort stopped answering after the password was set. The root password is set; start the service and run this step again." }
  $svcExe = Get-L2MariaServiceExe $readyNow.Service.PathName
  if (-not (Test-L2MariaInside $svcExe $dbDir)) { throw "the service $svcName runs $svcExe, not a program inside $dbDir. The root password is set; nothing else was changed." }
  return "MariaDB $PinnedVersion is installed in $dbDir (service $svcName, port $dbPort, data $([string]$RecordTable.data_dir)); the root password is set - step 02 (the button of the wizard) asks for it now"
}

function Invoke-L2MariaInstall {
  param()
  $shownState = Get-L2MariaShown $StateFile
  $record = Read-L2MariaRecord
  if ($record.Why -and ($record.Why -ne 'none')) { throw "the record of step 29 ($shownState) cannot be used: $($record.Why). Nothing was changed - if step 29 installed no MariaDB here, remove that file and run this step again." }
  if (-not $record.Why) {
    $ours = ConvertTo-L2MariaRecordData $record.Data
    if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 29 ($shownState) was made by another Windows user (SID $($ours.user_sid)) - this step leaves that record and its MariaDB alone. Nothing was changed." }
    # The exit code in the record: msiexec ended while the step looked - its PID may belong to any process by now.
    if (($ours.state -eq 'installing') -and ($null -eq $ours.exit_code) -and $ours.msiexec_pid -and (Test-L2MariaMsiexecAlive ([long]$ours.msiexec_pid))) {
      throw "the MariaDB installer of an earlier run still runs (msiexec, PID $($ours.msiexec_pid)) - wait until it ends, then run this step again: it reads the result. Nothing was changed."
    }
    $ourDir = ([string]$ours.install_dir).TrimEnd('\')
    $codesNow = @(Get-L2MariaProducts)
    # An 'installing' record of the step before 15.12 has no product code: the MSI has it. With no entry at all there is nothing to look
    # through - no file is read or downloaded for it.
    $ourCode = [string]$ours.product_code
    if (($ours.state -eq 'installing') -and (-not $ourCode) -and ($codesNow.Count -gt 0)) {
      Log "The record of step 29 (installing) has no product code, Uninstall entries MariaDB 12.3: $($codesNow.Count) - the code is read from the MSI."
      $ourCode = Get-L2MariaMsiCode (Get-L2MariaMsi)
      Log "The product code of the MSI: $ourCode"
    }
    $ourProduct = @($codesNow | Where-Object { $_.Code -eq $ourCode })
    $ourService = @(Get-L2MariaServices | Where-Object { $_.Name -ieq $ours.service }) | Select-Object -First 1
    # A service of that name with a program outside our folder is another server's (an unreadable program is not taken for one).
    $ourExe = if ($ourService) { Get-L2MariaServiceExe $ourService.PathName } else { '' }
    $foreignService = [bool]$ourExe -and (-not (Test-L2MariaInside $ourExe $ourDir))
    if (($ourProduct.Count -eq 0) -and ((-not $ourService) -or $foreignService)) {
      [IO.File]::Delete($StateFile)
      $goneText = if ($foreignService) { "the product MariaDB 12.3 of the record is not there, and the service $($ours.service) runs $ourExe - another server, not the one of $ourDir" } else { "neither the product MariaDB 12.3 nor the service $($ours.service) is there" }
      Log "The record of step 29 ($($ours.state)): $goneText - the record is removed, the step goes on as with no record."
    } else {
      if ($ourProduct.Count -eq 0) { throw "MariaDB 12.3 of the record is there only in part: the service $($ours.service) of $ourDir is there, its Uninstall entry$(if ($ourCode) { " $ourCode" }) is not (entries MariaDB 12.3 on this PC: $($codesNow.Count)). To use this database: run setup\02a_reset_root.bat (it sets a new root password), then step 02, and delete the record $StateFile - step 29 then forgets this MariaDB. To remove it: Windows Settings - Apps (WARNING: that removes its data folder $($ours.data_dir) too), if MariaDB 12.3 is listed there. Nothing was changed." }
      if (-not $ourService) { throw "MariaDB 12.3 of the record is there only in part: the Uninstall entry is there, the service $($ours.service) is not. Remove MariaDB 12.3 in Windows Settings - Apps (WARNING: that removes its data folder $($ours.data_dir) too), then run this step again. Nothing was changed." }
      if (-not (Test-L2MariaInside $ourExe $ourDir)) { throw "the service $($ours.service) runs $ourExe, not a program inside $ourDir - it is not the MariaDB of this step. Nothing was changed." }
      if ($ours.state -eq 'installing') {
        # The same MSI installed by the user after ours was removed has the same code, folder and service: the time tells them apart.
        $dataMade = Get-L2MariaFolderMade ([string]$ours.data_dir)
        if (-not (Test-L2MariaInstallTime $dataMade $ours.started_utc $ours.finished_utc $TimeoutSec)) {
          $madeText = if ($null -ne $dataMade) { "was made $($dataMade.ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture))" } else { 'is not there or its time cannot be read' }
          throw "the MariaDB 12.3 that is there now may not be the one this step installed: its data folder $($ours.data_dir) $madeText, the install of the record started $($ours.started_utc) and ended $(if ("$($ours.finished_utc)") { $ours.finished_utc } else { '(not recorded)' }) (UTC). If you installed this MariaDB yourself: delete the record $StateFile and run step 02 with your root password. If you installed nothing yourself: run setup\02a_reset_root.bat (it sets a new root password), then step 02. Nothing was changed."
        }
        $ours.product_code = $ourProduct[0].Code
        $ours.exe_print = Get-L2MariaFilePrint (Join-Path $ourDir 'bin\mariadbd.exe')
        if (-not $ours.exe_print) { throw "$ourDir\bin\mariadbd.exe is not there - the install of an earlier run is not whole. Remove MariaDB 12.3 in Windows Settings - Apps (WARNING: that removes its data folder $($ours.data_dir) too), then run this step again. Nothing was changed." }
        $ours.state = 'installed'
        if (-not $ours.finished_utc) { $ours.finished_utc = & $NowUtc }
        Save-L2MariaRecord $ours
        Log "The record of step 29 said installing; the product $($ours.product_code) and the service $($ours.service) are there - the record is set to installed (root $($ours.root))."
      }
      if ($ours.root -eq 'set') { return "MariaDB $PinnedVersion installed by this step is there (service $($ours.service), port $($ours.port), $ourDir) - nothing to install" }
      if ($ours.root -eq 'unknown') { throw $UnknownText }
      Log "MariaDB $PinnedVersion of this step is installed (service $($ours.service), port $($ours.port)); root has no password yet."
      $againPassword = Read-L2MariaRootPassword 'MariaDB stays installed; root has no password yet.'
      return (Complete-L2MariaRoot $ours $againPassword)
    }
  }

  # No record: a usable server is there - nothing to install; MariaDB 12.3 or the program folder there - a refusal.
  $foundList = @(Get-L2MariaFound)
  Log "Database servers found by step 19: $($foundList.Count)"
  foreach ($foundDb in $foundList) { Log "  $($foundDb.Product) $($foundDb.Version) - $($foundDb.Dir); port $($foundDb.Port)$(if ($foundDb.Recommended) { ' <- recommended' } elseif ($foundDb.TooOld) { ' (too old, no utf8mb4)' })" }
  $usableDb = @($foundList | Where-Object { $_.Recommended }) | Select-Object -First 1
  if ($usableDb) { return "nothing to install: $($usableDb.Product) $($usableDb.Version) ($($usableDb.Dir), port $($usableDb.Port)) can be used - step 02 (the button of the wizard) sets up the database on it" }
  $products = @(Get-L2MariaProducts)
  if ($products.Count -gt 0) { throw "MariaDB 12.3 is registered on this PC ($(($products | ForEach-Object { "$($_.Name) $($_.Code)" }) -join ', ')), not by this step - step 29 does not touch it. Repair it, or use the button 'Show the database list' of the wizard. Nothing was changed." }
  if ([IO.Directory]::Exists($InstallDir) -and (@([IO.Directory]::GetFileSystemEntries($InstallDir)).Count -gt 0)) {
    $leftData = Join-Path $InstallDir 'data'
    if ([IO.Directory]::Exists($leftData)) { throw "$InstallDir is not empty: its data folder $leftData is there (an earlier MariaDB 12.3 left it - an undo of step 29 keeps it). Step 29 never touches a data folder: move or delete it yourself if you do not need that database, then run this step again. Nothing was changed." }
    throw "$InstallDir is not empty - step 29 installs MariaDB only into an empty or new folder. Nothing was changed."
  }
  $serviceList = @(Get-L2MariaServices)
  $svcName = Select-L2MariaServiceName $serviceList
  if (-not $svcName) { throw "the service names $($ServiceNames -join ', ') are all taken on this PC. Nothing was changed." }
  $dbPort = Select-L2MariaPort (Get-L2MariaListeners) $foundList
  if (-not $dbPort) { throw "the ports $PortFirst...$PortLast are all taken (a listener, or a server of step 19). Nothing was changed." }
  Log "The service: $svcName; the port: $dbPort; the program folder: $InstallDir; the data folder: $DataDir"

  $msiPath = Get-L2MariaMsi
  $msiCode = Get-L2MariaMsiCode $msiPath
  Log "The product code of the MSI: $msiCode (its Uninstall entry is the product of this step)"
  $newPassword = Read-L2MariaRootPassword 'Nothing was installed.'
  $recordData = [ordered]@{ format = 1; state = 'installing'; root = 'open'; version = $PinnedVersion; product_code = $msiCode; service = $svcName; install_dir = $InstallDir
    data_dir = $DataDir; port = $dbPort; msi = (Get-L2MariaShown $msiPath); sha256 = $MsiSha256.ToLowerInvariant(); url = $MsiUrl; user_sid = $UserSid; msiexec_pid = $null
    started_utc = (& $NowUtc); finished_utc = $null; exit_code = $null; exe_print = '' }
  Save-L2MariaRecord $recordData
  Log "Written before msiexec: $shownState (state installing, root open)"
  $argLine = '/i "' + $msiPath + '" /qn /norestart /l*v "' + $MsiLog + '" INSTALLDIR="' + $InstallDir + '" DATADIR="' + $DataDir + '" SERVICENAME=' + $svcName + ' PORT=' + $dbPort + ' ALLOWREMOTEROOTACCESS=""'
  Log "Running with administrator rights (Windows asks once): $MsiexecExe $argLine"
  $msiProc = Start-L2MariaMsiexec $argLine
  if (-not $msiProc) {
    [IO.File]::Delete($StateFile)
    throw 'Windows did not give the MariaDB installer administrator rights (the question was declined) - nothing was installed. Run this step again and answer Yes.'
  }
  $recordData.msiexec_pid = $msiProc.Id
  Save-L2MariaRecord $recordData
  if (-not $msiProc.WaitForExit($TimeoutSec * 1000)) { throw "the MariaDB installer (msiexec, PID $($msiProc.Id)) did not end in $TimeoutSec s; it was not stopped and the record stays 'installing' - when it ends, run this step again: it reads the result." }
  $exitMeaning = Get-L2MariaExitMeaning $msiProc.ExitCode
  $recordData.exit_code = $exitMeaning.Code
  $recordData.finished_utc = & $NowUtc
  $productsAfter = @(Get-L2MariaProducts)
  $productSeen = @($productsAfter | Where-Object { $_.Code -eq $msiCode }).Count -gt 0
  $serviceAfter = @(Get-L2MariaServices | Where-Object { $_.Name -ieq $svcName }) | Select-Object -First 1
  Log "msiexec ended with code $($exitMeaning.Code) ($($exitMeaning.Text)); the Uninstall entry $msiCode $(if ($productSeen) { 'is there' } else { 'is not there' }) (entries MariaDB 12.3 in all: $($productsAfter.Count)); the service $svcName $(if ($serviceAfter) { "is there ($($serviceAfter.State))" } else { 'is not there' })."
  if (-not $exitMeaning.Ok) {
    if (($productsAfter.Count -eq 0) -and (-not $serviceAfter)) {
      [IO.File]::Delete($StateFile)
      throw "the MariaDB installer ended with code $($exitMeaning.Code) ($($exitMeaning.Text)), its log is $(Get-L2MariaShown $MsiLog). Nothing was installed."
    }
    Save-L2MariaRecord $recordData
    throw "the MariaDB installer ended with code $($exitMeaning.Code) ($($exitMeaning.Text)), its log is $(Get-L2MariaShown $MsiLog). A part may be installed: remove MariaDB 12.3 in Windows Settings - Apps (WARNING: that removes its data folder $DataDir too; no database of the game is in it yet), then run this step again."
  }
  Save-L2MariaRecord $recordData
  if (-not $productSeen) { throw "msiexec ended with code $($exitMeaning.Code), but the Uninstall entry $msiCode (the product code of the MSI) is not there; other entries MariaDB 12.3: $($productsAfter.Count). The record stays 'installing'; see $(Get-L2MariaShown $MsiLog)." }
  if (-not $serviceAfter) { throw "msiexec ended with code $($exitMeaning.Code), but the service $svcName is not there. The record stays 'installing'; see $(Get-L2MariaShown $MsiLog)." }
  $svcExe = Get-L2MariaServiceExe $serviceAfter.PathName
  if (-not (Test-L2MariaInside $svcExe $InstallDir)) { throw "the service $svcName runs $svcExe, not a program inside $InstallDir. The record stays 'installing'." }
  $recordData.exe_print = Get-L2MariaFilePrint (Join-Path $InstallDir 'bin\mariadbd.exe')
  if (-not $recordData.exe_print) { throw "msiexec ended with code $($exitMeaning.Code), but $InstallDir\bin\mariadbd.exe is not there. The record stays 'installing'; see $(Get-L2MariaShown $MsiLog)." }
  $recordData.state = 'installed'
  Save-L2MariaRecord $recordData
  Log "Installed: the product $($recordData.product_code), the service $svcName ($svcExe), print of bin\mariadbd.exe $($recordData.exe_print) - the record is set to installed (root open)."
  return (Complete-L2MariaRoot $recordData $newPassword)
}

function Invoke-L2MariaUndo {
  param()
  $shownState = Get-L2MariaShown $StateFile
  $record = Read-L2MariaRecord
  if ($record.Why -eq 'none') { return 'step 29 installed no MariaDB here - nothing to undo. A MariaDB you installed yourself is never removed by this step.' }
  if ($record.Why) { throw "the record of step 29 ($shownState) cannot be used: $($record.Why). Nothing was changed." }
  $ours = ConvertTo-L2MariaRecordData $record.Data
  if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 29 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you (SID $UserSid) - step 29 removes only a MariaDB it installed for you. Nothing was changed." }
  if ($ours.state -ne 'installed') { throw "the record of step 29 ($shownState) says installing - run 29_mariadb.bat first (it reads the result of that install), then the undo. Nothing was changed." }
  $ourDir = ([string]$ours.install_dir).TrimEnd('\')
  $ourData = [string]$ours.data_dir
  $notOurs = 'the step removes only the MariaDB it recognizes. Nothing was changed (the record stays).'
  if (@(Get-L2MariaProducts | Where-Object { $_.Code -eq $ours.product_code }).Count -eq 0) { throw "the Uninstall entry $($ours.product_code) of the record is not there - $notOurs" }
  $ourService = @(Get-L2MariaServices | Where-Object { $_.Name -ieq $ours.service }) | Select-Object -First 1
  if (-not $ourService) { throw "the service $($ours.service) of the record is not there - $notOurs" }
  $ourExe = Get-L2MariaServiceExe $ourService.PathName
  if (-not (Test-L2MariaInside $ourExe $ourDir)) { throw "the service $($ours.service) runs $ourExe, not a program inside $ourDir - $notOurs" }
  $printNow = Get-L2MariaFilePrint (Join-Path $ourDir 'bin\mariadbd.exe')
  if ((-not $printNow) -or ($printNow -cne [string]$ours.exe_print)) { throw "$ourDir\bin\mariadbd.exe is not the one step 29 installed (it was reinstalled or replaced) - $notOurs" }
  $javaNow = Get-L2MariaJavaServers
  if (-not $javaNow.Ok) { throw "the list of processes cannot be read to see whether the Login / Game server runs ($($javaNow.Why)). Nothing was changed - run the undo again." }
  if (@($javaNow.List).Count -gt 0) { throw "the Login / Game server runs or may run (java PID $((@($javaNow.List) | ForEach-Object { $_.ProcessId }) -join ', '); a java whose command line cannot be read counts as one) - close the Login / Game windows and run the undo again. Nothing was changed." }
  $msiPath = Get-L2MariaMsi
  $undoLog = Join-Path $LogDir '29_mariadb_msi_undo.log'
  $argLine = '/i "' + $msiPath + '" REMOVE=ALL CLEANUPDATA="" /qn /norestart /l*v "' + $undoLog + '"'
  Log "Running with administrator rights (Windows asks once): $MsiexecExe $argLine"
  $msiProc = Start-L2MariaMsiexec $argLine
  if (-not $msiProc) { throw 'Windows did not give the MariaDB installer administrator rights (the question was declined) - nothing was changed. Run the undo again and answer Yes.' }
  if (-not $msiProc.WaitForExit($TimeoutSec * 1000)) { throw "the MariaDB installer (msiexec, PID $($msiProc.Id)) did not end in $TimeoutSec s; it was not stopped and the record stays - when it ends, run the undo again." }
  $exitMeaning = Get-L2MariaExitMeaning $msiProc.ExitCode
  Log "msiexec ended with code $($exitMeaning.Code) ($($exitMeaning.Text)), its log is $(Get-L2MariaShown $undoLog)."
  if (-not $exitMeaning.Ok) { throw "the MariaDB installer ended with code $($exitMeaning.Code) ($($exitMeaning.Text)), its log is $(Get-L2MariaShown $undoLog). The record stays." }
  $productLeft = @(Get-L2MariaProducts | Where-Object { $_.Code -eq $ours.product_code }).Count -gt 0
  $serviceLeft = @(Get-L2MariaServices | Where-Object { $_.Name -ieq $ours.service }).Count -gt 0
  if ($productLeft -or $serviceLeft) { throw "msiexec ended with code $($exitMeaning.Code), but $(if ($productLeft) { "the Uninstall entry $($ours.product_code)" } else { "the service $($ours.service)" }) is still there. The record stays; see $(Get-L2MariaShown $undoLog)." }
  $dataNote = if ([IO.Directory]::Exists($ourData)) { "the data folder $ourData stays" } else { "the data folder $ourData is not there" }
  Log "The service $($ours.service) and the Uninstall entry $($ours.product_code) are gone; $dataNote (this step never touches it)."
  [IO.File]::Delete($StateFile)
  if ([IO.File]::Exists($MsiFile)) { [IO.File]::Delete($MsiFile) }
  if ([IO.Directory]::Exists($MsiDir) -and (@([IO.Directory]::GetFileSystemEntries($MsiDir)).Count -eq 0)) { [IO.Directory]::Delete($MsiDir) }
  Log "Removed: $shownState and $(Get-L2MariaShown $MsiFile)"
  return "MariaDB $PinnedVersion removed (service $($ours.service), $ourDir); $dataNote - this step never deletes it: delete it yourself when you do not need that database"
}

try {
  $Root = (Split-Path -Parent $PSScriptRoot).TrimEnd('\')
  $PinnedVersion = '12.3.4'
  # 12.12 (the review, owner's quiz): before anything is read or changed. A 32-bit PowerShell on 64-bit Windows sees another view of the
  # registry (WOW6432Node) and of the program folders - the step would not see the MariaDB it installs or removes.
  if (-not [Environment]::Is64BitOperatingSystem) { throw "MariaDB $PinnedVersion of step 29 is for 64-bit Windows; this Windows is 32-bit - step 29 cannot be used here. Nothing was changed." }
  if (-not [Environment]::Is64BitProcess) {
    $runLine = "%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe -NoProfile -ExecutionPolicy Bypass -File setup\29_mariadb.ps1$(if ($Undo) { ' -Undo' })"
    throw "this PowerShell is 32-bit ($PSHOME) on 64-bit Windows - it sees another view of the registry and of the program folders. Run step 29 in 64-bit PowerShell: setup\29_mariadb$(if ($Undo) { '_undo' }).bat from the folder window or the wizard, or $runLine in the project folder. Nothing was changed."
  }
  # 24.12 (owner's quiz "Launcher, local database"; step 32): a folder with the mark database\local_db.json (any state) has its own
  # database - the install is refused before anything is read or downloaded (the undo of a MariaDB this step installed stays possible).
  if ((-not $Undo) -and [IO.File]::Exists((Join-Path $Root 'database\local_db.json'))) { throw "this folder uses its local database (database\local_db.json, step 32) - step 29 is not needed for it. Nothing was downloaded or changed." }
  $MsiName = 'mariadb-12.3.4-winx64.msi'
  $ServiceNames = @('MariaDB', 'MariaDB_12.3', 'MariaDB_L2')
  $RecordFields = @('format', 'state', 'root', 'version', 'product_code', 'service', 'install_dir', 'data_dir', 'port', 'msi', 'sha256', 'url', 'user_sid', 'msiexec_pid', 'started_utc', 'finished_utc', 'exit_code', 'exe_print')
  $LogDir = Split-Path -Parent $LogFile
  $MsiLog = Join-Path $LogDir '29_mariadb_msi.log'
  $findScript = Join-Path $PSScriptRoot '19_find_mariadb.ps1'
  if (-not [IO.File]::Exists($findScript)) { throw "setup\19_find_mariadb.ps1 is not next to this step - the setup folder is incomplete; take the whole folder again (setup\23_update.bat). Nothing was changed." }
  . $findScript
  # 19_find_mariadb.ps1 sets its own preference when it is loaded.
  $ErrorActionPreference = 'Stop'
  if (-not $MsiexecCommand) { $MsiexecCommand = Join-Path $env:SystemRoot 'System32\msiexec.exe' }
  $MsiexecExe = $MsiexecCommand
  if (-not $InstallDir) {
    $programDir = if ($env:ProgramW6432) { $env:ProgramW6432 } else { $env:ProgramFiles }
    $InstallDir = Join-Path $programDir 'MariaDB 12.3'
  }
  try { $InstallDir = [IO.Path]::GetFullPath($InstallDir).TrimEnd('\') } catch { throw "-InstallDir '$InstallDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  $DataDir = Join-Path $InstallDir 'data'
  if (-not $StateFile) { $StateFile = Join-Path $PSScriptRoot 'logs\29_mariadb_state.json' }
  if (-not $MsiDir) { $MsiDir = Join-Path $Root 'backup\mariadb' }
  try { $MsiDir = [IO.Path]::GetFullPath($MsiDir).TrimEnd('\') } catch { throw "-MsiDir '$MsiDir' is not a folder path - $($_.Exception.GetBaseException().Message) Nothing was changed." }
  $MsiFile = Join-Path $MsiDir $MsiName
  $RegRootList = if ($null -eq $RegistryRoots) { @('HKLM:\SOFTWARE', 'HKLM:\SOFTWARE\WOW6432Node') } else { @($RegistryRoots | Where-Object { $_ -and ($_ -ne 'none') }) }
  $UserSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
  $NowUtc = { (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ', [Globalization.CultureInfo]::InvariantCulture) }
  $UnknownText = "MariaDB $PinnedVersion is installed, but this step did not set the root password: root does not log in with an empty password. Run setup\02a_reset_root.bat (it sets a new root password), then step 02. The record stays - 29_mariadb_undo.bat removes this MariaDB."
  Log "Program folder: $InstallDir"
  if ($Undo) {
    $done = Invoke-L2MariaUndo
    Log "`nSETUP 29 UNDO FINISHED: $done"
  } else {
    $done = Invoke-L2MariaInstall
    Log "`nSETUP 29 FINISHED: $done"
  }
} catch {
  $reason = $_.Exception.Message
  if ($Undo) { Log "`nSETUP 29 UNDO FAILED: $reason" } else { Log "`nSETUP 29 FAILED: $reason" }
  exit 1
} finally {
  # The folder of this run in setup\tmp (the file of the login is removed right after its use already).
  if ($TmpDir -and [IO.Directory]::Exists($TmpDir)) {
    try { [IO.Directory]::Delete($TmpDir, $true) } catch { Log "WARNING: the temporary folder $TmpDir could not be removed - the next run of step 29 removes it, or delete it by hand." }
  }
  # The lock last (the end of the process frees it too).
  if ($stepLock) { $stepLock.Dispose() }
}
