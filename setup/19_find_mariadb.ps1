# Step 19: find the MariaDB / MySQL servers installed on this PC. Read-only: changes nothing, asks for no password.
# Why: setup\02_database had the path "C:\Program Files\MariaDB 12.0" written in - any other version or folder ended in
# "mysql.exe not found", and a second server on the PC (port 3306 taken -> the new one goes to 3307) ended in a game server
# that cannot log in. This script lists every server it finds - version, folder, service, port, does the port answer - and
# marks the one to use. Looked at: Windows services (mysqld / mariadbd), the installer's registry keys, Program Files.
#  - run it alone (19_find_mariadb.bat): prints the list, log in logs\19_find_mariadb.log;
#  - dot-source it (. .\19_find_mariadb.ps1): only defines functions for other scripts and the setup wizard - Get-L2MariaDb (the
#    list), Get-L2TempDir (the folder of temporary files of steps 02, 02a, 05) and the helpers below.
# 04.12 (owner's quiz): a server without utf8mb4 (MySQL older than 5.5.3; MySQL 5.1 on a tester's PC) is TooOld - never recommended,
#    its note says to install MariaDB 12; the version of an exe with an empty ProductVersion is taken from "<client> --version", then
#    from the folder name ("MySQL Server 5.1").
# 05.12 (owner's quiz): each run of steps 02, 02a, 05 has its own folder setup\tmp\<step>_<PID>_<start>, removed by the next run only
#    when its process has ended (third review: alive only while a powershell with that number and start time runs - a number taken
#    by a service or another program frees the folder); a client hung on --version is killed alone (no tree kill); the stop texts name a usable server of the
#    list (by its number, by -MariaDbDir, or one without a Windows service for 02a).
$ErrorActionPreference = 'Continue'

# 05.12: the start time of a process object the way Get-L2TempDir writes it into a folder name (UTC, yyyyMMddHHmmssfff); '' - the process
# has just ended; $null - its start time cannot be read (no access to it: a service, another account). Any object with get_StartTime().
function Get-L2StampOf {
  param($SeenProcess)
  try {
    # The getter method, not the property: PowerShell turns a property that throws into $null.
    return $SeenProcess.get_StartTime().ToUniversalTime().ToString('yyyyMMddHHmmssfff', [Globalization.CultureInfo]::InvariantCulture)
  } catch [InvalidOperationException] { return '' } catch { return $null }
}

# 05.12: the start time of the process with this number (Get-L2StampOf); '' - no process with this number.
function Get-L2ProcessStamp {
  param([int]$ProcessNo)
  $seenProc = $null
  try { $seenProc = [Diagnostics.Process]::GetProcessById($ProcessNo) } catch [ArgumentException] { return '' } catch { return $null }
  try { return (Get-L2StampOf $seenProc) } finally { $seenProc.Dispose() }
}

# 05.12 (owner's quiz, the third review): the name of the process with this number ('powershell', 'System', ...) - read from the snapshot
# of the system, without a handle, so it is there for a service and for another account too; '' - no such process.
function Get-L2ProcessName {
  param([int]$ProcessNo)
  $namedProc = $null
  try { $namedProc = [Diagnostics.Process]::GetProcessById($ProcessNo) } catch { return '' }
  try { return [string]$namedProc.get_ProcessName() } catch { return '' } finally { $namedProc.Dispose() }
}

# 05.12 (owner's quizzes): does the run of a temporary folder go on. $FolderStamp - the start time in the folder name; $SeenName and
# $SeenStamp - Get-L2ProcessName / Get-L2ProcessStamp of its PID now. Only powershell runs the steps (their .bat start powershell.exe):
# another name or none ('' - no such process) - gone, the number went to a service or another program; powershell with the same start
# time - alive; with another one - gone (the number went to another powershell); its start time not readable ($null - an elevated 02a
# seen from a plain 02) - alive, its files are not removed.
function Test-L2RunAlive {
  param([string]$FolderStamp, [string]$SeenName, $SeenStamp)
  if ($SeenName -ne 'powershell') { return $false }
  if ($null -eq $SeenStamp) { return $true }
  return ("$SeenStamp" -eq $FolderStamp)
}

# 04.12: the temporary files of steps 02, 02a and 05 live in <setup>\tmp inside the project (setup/tmp/ in .gitignore), made through
# .NET with the rights of the project folder. Not the Windows TEMP: a TEMP in the short 8.3 form (C:\Users\C3E0~1\...) stopped step 02
# with "An object at the specified path ... does not exist".
# 05.12 (owner's quiz): a folder of its own for each run - <setup>\tmp\<StepLabel>_<PID>_<start> (this process, its start time as
# Get-L2ProcessStamp writes it), made and returned. Clear-L2TempDir removes only the folders of runs that ended, so a step waiting for
# an answer longer than an hour keeps its files. $StepLabel - '02', '02a', '05'; $SetupFolder '' - the folder of this file.
function Get-L2TempDir {
  param([string]$StepLabel, [string]$SetupFolder = '')
  if ($StepLabel -notmatch '^[0-9A-Za-z]+$') { throw "The step label '$StepLabel' of the temporary folder must be letters and digits." }
  $setupBase = if ($SetupFolder) { $SetupFolder } else { $PSScriptRoot }
  if (-not $setupBase) { throw 'The setup folder is not known - the folder for temporary files cannot be made.' }
  $ownStart = Get-L2ProcessStamp $PID
  if (-not $ownStart) { throw 'The start time of this process cannot be read - the folder for temporary files cannot be named.' }
  $tempFolder = [IO.Path]::Combine([IO.Path]::Combine($setupBase, 'tmp'), "${StepLabel}_${PID}_$ownStart")
  [void][IO.Directory]::CreateDirectory($tempFolder)
  return $tempFolder
}

# 04.12: the version in the text of "<client> --version" or in the name of an install folder; '' when there is none.
# "mysql  Ver 14.14 Distrib 5.1.73, for Win32" -> 5.1.73; "mariadb from 12.0.2-MariaDB, client 15.2" -> 12.0.2;
# "mysql  Ver 8.0.36 for Win64" -> 8.0.36; "...\MySQL\MySQL Server 5.1" -> 5.1.
function Get-L2DbVersionText {
  param([string]$VersionSource)
  if (-not $VersionSource) { return '' }
  $verNumber = '(\d+\.\d+(?:\.\d+)?)'
  foreach ($verPattern in "\bDistrib\s+$verNumber", "\bfrom\s+$verNumber", "\bVer\s+$verNumber", "(?:MySQL Server|MariaDB|MySQL)\s+$verNumber\s*$") {
    if ($VersionSource -match $verPattern) { return $Matches[1] }
  }
  return ''
}

# 04.12: utf8mb4 (the character set of the schema and of step 02) came with MySQL 5.5.3; MariaDB has it from 5.5. True for a known version
# below that; a version without its third number (from a folder name, "5.5") is compared by major.minor; an unknown one is not too old.
function Test-L2DbTooOld {
  param([string]$DbVersion)
  if ($DbVersion -notmatch '^(\d+)\.(\d+)(?:\.(\d+))?') { return $false }
  $verMajor = [int]$Matches[1]; $verMinor = [int]$Matches[2]
  if (-not $Matches[3]) { return ([version]::new($verMajor, $verMinor) -lt [version]::new(5, 5)) }
  return ([version]::new($verMajor, $verMinor, [int]$Matches[3]) -lt [version]::new(5, 5, 3))
}

# 04.12: the text of "<client> --version" (no password, no connection); '' when it fails or does not answer in $WaitMs (then killed).
function Get-L2DbClientVersionLine {
  param([string]$ClientExe, [int]$WaitMs = 5000)
  if (-not $ClientExe -or -not (Test-Path -LiteralPath $ClientExe)) { return '' }
  $verProc = $null
  try {
    $verStart = New-Object Diagnostics.ProcessStartInfo
    $verStart.FileName = $ClientExe
    $verStart.Arguments = '--version'
    $verStart.UseShellExecute = $false
    $verStart.CreateNoWindow = $true
    $verStart.RedirectStandardOutput = $true
    $verStart.RedirectStandardError = $true
    $verStart.WorkingDirectory = Split-Path -Parent $ClientExe
    $verProc = [Diagnostics.Process]::Start($verStart)
    $verErrTask = $verProc.StandardError.ReadToEndAsync()
    $verOutTask = $verProc.StandardOutput.ReadToEndAsync()
    if (-not $verProc.WaitForExit($WaitMs)) {
      # 05.12 (owner's quiz): only the process itself, no taskkill /T - a real mysql.exe / mariadb.exe starts no children on --version,
      # and a tree killed by its number could take processes that are not ours.
      try { $verProc.Kill() } catch { }
      try { [void]$verProc.WaitForExit(2000) } catch { }
      return ''
    }
    $verProc.WaitForExit()
    return ("$($verOutTask.Result) $($verErrTask.Result)").Trim()
  } catch { return '' } finally { if ($verProc) { $verProc.Dispose() } }
}

# 04.12: the version of an install - the ProductVersion of its exe; empty (MySQL 5.1) - the client's own --version, then the folder
# name ("MySQL Server 5.1"); '' when none of them tells it.
function Get-L2DbInstallVersion {
  param([string]$ProductVersion, [string]$ClientExe, [string]$InstallDir)
  if ($ProductVersion -match '(\d+\.\d+(\.\d+)?)') { return $Matches[1] }
  $fromClient = if ($ClientExe) { Get-L2DbVersionText (Get-L2DbClientVersionLine $ClientExe) } else { '' }
  if ($fromClient) { return $fromClient }
  return (Get-L2DbVersionText $InstallDir)
}

# 04.12: the server to recommend among the found ones, $null when none can be: it has a client and is not TooOld (step 02 cannot work
# with a server without utf8mb4); then it answers now, then the tested major, then the newest.
function Select-L2DbRecommended {
  param($ServerList)
  $usable = @($ServerList | Where-Object { $_ -and $_.Client -and (-not $_.TooOld) } | Sort-Object @{ Expression = { $_.Answers }; Descending = $true }, @{ Expression = { $_.Tested }; Descending = $true }, @{ Expression = { $parts = ($_.Version + '.0.0').Split('.'); ([int]$parts[0] * 1000000) + ([int]$parts[1] * 1000) + [int]$parts[2] }; Descending = $true })
  if ($usable.Count -gt 0) { return $usable[0] }
  return $null
}

# 04.12 (owner's quiz): the server a step can use among those of its own list (02 - with a client, 02a - with a client and a service):
# the recommended one when it is there, else the first one that is not TooOld; $null - every one is TooOld (or the list is empty).
function Get-L2DbUsable {
  param($StepList)
  $goodOnes = @($StepList | Where-Object { $_ -and (-not $_.TooOld) })
  $goodRec = @($goodOnes | Where-Object { $_.Recommended })
  if ($goodRec.Count -gt 0) { return $goodRec[0] }
  if ($goodOnes.Count -gt 0) { return $goodOnes[0] }
  return $null
}

# 04.12: the client cannot speak utf8mb4 at all (MySQL older than 5.5.3) - its answer to a login or a query, whatever the password.
function Test-L2NoUtf8mb4 {
  param($ClientOutput)
  return ((@($ClientOutput) -join ' ') -match "Character set '?utf8mb4'? is not a compiled character set")
}

# 04.12 (owner's quiz): the stop of steps 02, 02a, 05 for a server / client without utf8mb4. $UsableDb - a server of the list that can be
# used, $null - none: install MariaDB 12. How to use it: $UsableNo > 0 - type its number in the list (05.12: the picked one was taken by
# Enter, so Enter would take it again); $RunBat - run that .bat with -MariaDbDir of it (step 05); neither - run again and press Enter.
function Get-L2TooOldText {
  param($DbTitle, $UsableDb = $null, [int]$UsableNo = 0, [string]$RunBat = '')
  $tooOldHead = "${DbTitle}: too old for this project, no utf8mb4 (needs MySQL 5.5.3+ / MariaDB 5.5+) - nothing was changed."
  if ($UsableDb -and $RunBat) { return "$tooOldHead Run $RunBat -MariaDbDir `"$($UsableDb.Dir)`": the client of $($UsableDb.Product) $($UsableDb.Version) will be used." }
  if ($UsableDb -and ($UsableNo -gt 0)) { return "$tooOldHead Run this step again and type ${UsableNo}: $($UsableDb.Product) $($UsableDb.Version) ($($UsableDb.Dir)) will be used." }
  if ($UsableDb) { return "$tooOldHead Run this step again and press Enter: $($UsableDb.Product) $($UsableDb.Version) ($($UsableDb.Dir)) will be used." }
  return "$tooOldHead Install MariaDB 12 (mariadb.org -> Download -> MSI package, x64), keep 'Install as service' and remember the root password; with port 3306 taken it goes to 3307 and the steps find it. Then run this step again."
}

# 05.12 (owner's quiz): another server of a step's list to use instead of the picked one, whose client turned out to have no utf8mb4: with
# a client, not TooOld, not the picked one (by its folder) - the recommended one first, else the first such. Db and its Number in the
# list as the step shows it (from 1); $null - there is none. The folders are compared as full paths (05.12, the third review: a relative
# -MariaDbDir of the same folder is not another client; a short 8.3 path is not made long).
function Get-L2DbAlternative {
  param($StepList, $PickedDb)
  $listed = @($StepList | Where-Object { $_ })
  $fullDir = {
    param($rawDir)
    $plainDir = ([string]$rawDir).Trim().Trim('"')
    if (-not $plainDir) { return '' }
    try { return [IO.Path]::GetFullPath($plainDir).TrimEnd('\') } catch { return $plainDir.TrimEnd('\') }
  }
  $pickedDir = if ($PickedDb) { & $fullDir $PickedDb.Dir } else { '' }
  $firstNo = 0
  for ($at = 0; $at -lt $listed.Count; $at++) {
    $candidate = $listed[$at]
    if ((-not $candidate.Client) -or $candidate.TooOld) { continue }
    if ($pickedDir -and ((& $fullDir $candidate.Dir) -eq $pickedDir)) { continue }
    if ($candidate.Recommended) { return [pscustomobject]@{ Db = $candidate; Number = $at + 1 } }
    if ($firstNo -eq 0) { $firstNo = $at + 1 }
  }
  if ($firstNo -gt 0) { return [pscustomobject]@{ Db = $listed[$firstNo - 1]; Number = $firstNo } }
  return $null
}

# 05.12 (owner's quiz): the stop of step 02a when no usable server has a Windows service, but $UsableDb (usable, no service) is there - the
# step resets the password by stopping and starting the service of the server, without one it has nothing to do. $ServiceList - the
# servers with a service (empty, or all too old).
function Get-L2NoServiceText {
  param($ServiceList, $UsableDb)
  $withService = @($ServiceList | Where-Object { $_ })
  $noneHead = if ($withService.Count -eq 0) { 'No database server is installed as a Windows service on this PC' }
    else { 'Every database server with a Windows service is too old, no utf8mb4 (' + (($withService | ForEach-Object { "$($_.Product) $($_.Version)" }) -join ', ') + ')' }
  return "$noneHead - nothing was changed. $($UsableDb.Product) $($UsableDb.Version) ($($UsableDb.Dir)) can be used, but it has no Windows service, and this step resets the root password by stopping and starting the service of the server. Make it a service - run its installer again and keep 'Install as service' (or install MariaDB 12 that way) - then run this step again."
}

# 04.12 / 05.12 (owner's quizzes): what ended runs left in setup\tmp (a window closed in the middle does not run its finally - a file with
# a password may stay). $OwnFolder - the folder of this run (Get-L2TempDir); its parent setup\tmp is looked at:
#  - a folder <step>_<PID>_<start> of another run - removed whole when that run has ended (Test-L2RunAlive), never while it may go on;
#  - a file right in setup\tmp (written there before 05.12) - removed when older than $MaxAgeMinutes;
#  - anything else (this run's folder, folders of another kind, links) - not touched.
# Folders / Files - how many were removed; Failed - the paths that could not be removed (the step goes on and names them).
function Clear-L2TempDir {
  param([string]$OwnFolder, [int]$MaxAgeMinutes = 60)
  $removedFolders = 0
  $removedFiles = 0
  $failedPaths = @()
  $ownPath = if ($OwnFolder) { $OwnFolder.TrimEnd('\') } else { '' }
  $tempRoot = if ($ownPath) { [IO.Path]::GetDirectoryName($ownPath) } else { '' }
  if ((-not $tempRoot) -or (-not [IO.Directory]::Exists($tempRoot))) { return @{ Folders = 0; Files = 0; Failed = @() } }
  $ownName = [IO.Path]::GetFileName($ownPath)
  foreach ($runFolder in [IO.Directory]::GetDirectories($tempRoot)) {
    $runName = [IO.Path]::GetFileName($runFolder)
    if ($runName -eq $ownName) { continue }
    if ($runName -notmatch '^[0-9A-Za-z]+_(\d{1,10})_(\d{17})$') { continue }
    $folderStart = $Matches[2]
    $runNo = 0
    if (-not [int]::TryParse($Matches[1], [ref]$runNo)) { continue }
    try {
      if (([IO.File]::GetAttributes($runFolder) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { continue }
      if (Test-L2RunAlive $folderStart (Get-L2ProcessName $runNo) (Get-L2ProcessStamp $runNo)) { continue }
      [IO.Directory]::Delete($runFolder, $true)
      $removedFolders++
    } catch { $failedPaths += $runFolder }
  }
  $oldBefore = [DateTime]::Now.AddMinutes(-$MaxAgeMinutes)
  foreach ($leftFile in [IO.Directory]::GetFiles($tempRoot)) {
    try {
      if ([IO.File]::GetLastWriteTime($leftFile) -ge $oldBefore) { continue }
      [IO.File]::Delete($leftFile)
      $removedFiles++
    } catch { $failedPaths += $leftFile }
  }
  return @{ Folders = $removedFolders; Files = $removedFiles; Failed = $failedPaths }
}

# The folder of an install from a path inside its bin\ ("...\MariaDB 12.0\bin\mysqld.exe" -> "...\MariaDB 12.0").
function Get-L2DbFolderKey($path) { return ([string]$path).Trim().Trim('"').TrimEnd('\').ToLowerInvariant() }

# First "port = N" of the server's own section in my.ini; 3306 when the file or the line is missing.
function Get-L2DbPort($iniFile) {
  if (-not $iniFile -or -not (Test-Path -LiteralPath $iniFile)) { return 3306 }
  $section = ''
  foreach ($line in [IO.File]::ReadAllLines($iniFile)) {
    if ($line -match '^\s*\[([^\]]+)\]') { $section = $Matches[1].Trim().ToLowerInvariant(); continue }
    if (($section -in 'mysqld', 'mariadb', 'mariadbd', 'server') -and ($line -match '^\s*port\s*=\s*(\d+)')) { return [int]$Matches[1] }
  }
  return 3306
}

function Test-L2DbPort([int]$portNumber) {
  $probe = New-Object Net.Sockets.TcpClient
  try {
    $wait = $probe.BeginConnect('127.0.0.1', $portNumber, $null, $null)
    return ($wait.AsyncWaitHandle.WaitOne(1500) -and $probe.Connected)
  } catch { return $false } finally { $probe.Close() }
}

# Every MariaDB / MySQL install of this PC, the recommended one first.
# Properties: Product, Version, Major, Dir, Client (mysql.exe / mariadb.exe), Service, State, Ini, Port, Answers, Tested, TooOld (no
# utf8mb4, 04.12), Recommended, Note.
function Get-L2MariaDb {
  $found = @{}
  function Add-L2DbFolder($dir, $serviceName, $state, $iniFile) {
    if (-not $dir) { return }
    $key = Get-L2DbFolderKey $dir
    if (-not $key -or -not (Test-Path -LiteralPath $key)) { return }
    if (-not $found.ContainsKey($key)) { $found[$key] = @{ Dir = ([string]$dir).Trim().Trim('"').TrimEnd('\'); Service = ''; State = ''; Ini = '' } }
    if ($serviceName) { $found[$key].Service = $serviceName; $found[$key].State = $state }
    if ($iniFile) { $found[$key].Ini = $iniFile }
  }

  # 1. Windows services: the path of the running program and its --defaults-file.
  foreach ($svc in @(Get-CimInstance Win32_Service -ErrorAction SilentlyContinue | Where-Object { $_.PathName -match '\\bin\\(mysqld|mariadbd)(\.exe)?' })) {
    $exe = if ($svc.PathName -match '^\s*"([^"]+)"') { $Matches[1] } else { ($svc.PathName -split '\s+--')[0].Trim() }
    $ini = if ($svc.PathName -match '--defaults-file=("?)([^"]+)\1') { $Matches[2].Trim() } else { '' }
    Add-L2DbFolder (Split-Path -Parent (Split-Path -Parent $exe)) $svc.Name $svc.State $ini
  }
  # 2. The installer's own registry keys (INSTALLDIR, SERVICENAME).
  foreach ($hive in 'HKLM:\SOFTWARE', 'HKLM:\SOFTWARE\WOW6432Node') {
    foreach ($node in @(Get-ChildItem $hive -ErrorAction SilentlyContinue | Where-Object { $_.PSChildName -match '^(MariaDB|MySQL)' })) {
      $props = Get-ItemProperty $node.PSPath -ErrorAction SilentlyContinue
      if ($props -and $props.INSTALLDIR) { Add-L2DbFolder $props.INSTALLDIR '' '' '' }
    }
  }
  # 3. Program Files: "MariaDB *", "MySQL\MySQL Server *".
  foreach ($base in @($env:ProgramFiles, ${env:ProgramFiles(x86)}) | Where-Object { $_ }) {
    foreach ($sub in @(Get-ChildItem $base -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^(MariaDB|MySQL)' })) {
      if (Test-Path (Join-Path $sub.FullName 'bin')) { Add-L2DbFolder $sub.FullName '' '' '' }
      foreach ($deep in @(Get-ChildItem $sub.FullName -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^MySQL Server' })) { Add-L2DbFolder $deep.FullName '' '' '' }
    }
  }

  $list = @()
  foreach ($key in $found.Keys) {
    $entry = $found[$key]
    $bin = Join-Path $entry.Dir 'bin'
    $client = @('mariadb.exe', 'mysql.exe') | ForEach-Object { Join-Path $bin $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    $daemon = @('mariadbd.exe', 'mysqld.exe') | ForEach-Object { Join-Path $bin $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $client -and -not $daemon) { continue }
    $info = if ($daemon) { (Get-Item -LiteralPath $daemon).VersionInfo } else { (Get-Item -LiteralPath $client).VersionInfo }
    $version = Get-L2DbInstallVersion $info.ProductVersion $client $entry.Dir
    $product = if (("$($info.ProductName) $($info.FileDescription) $($entry.Dir)") -match 'MariaDB') { 'MariaDB' } else { 'MySQL' }
    $ini = if ($entry.Ini) { $entry.Ini } else { Join-Path $entry.Dir 'data\my.ini' }
    $portNumber = Get-L2DbPort $ini
    $major = if ($version -match '^(\d+)') { [int]$Matches[1] } else { 0 }
    $list += [pscustomobject]@{
      Product = $product; Version = $version; Major = $major; Dir = $entry.Dir; Client = $client
      Service = $entry.Service; State = $entry.State; Ini = $ini; Port = $portNumber; Answers = (Test-L2DbPort $portNumber)
      Tested = (($product -eq 'MariaDB') -and ($major -eq 12)); TooOld = (Test-L2DbTooOld $version); Recommended = $false; Note = ''
    }
  }
  foreach ($item in $list) {
    $item.Note = if (-not $item.Client) { 'no mysql.exe / mariadb.exe in bin - cannot be used' }
      elseif ($item.TooOld) { "too old: version $($item.Version) has no utf8mb4 (needs MySQL 5.5.3+ / MariaDB 5.5+) - cannot be used; install MariaDB 12" }
      elseif (-not $item.Service) { 'no Windows service - start the server by hand, or reinstall with "Install as service"' }
      elseif (-not $item.Answers) { "the service is $($item.State), port $($item.Port) does not answer - start the service" }
      elseif ($item.Tested) { 'the version the project was tested with' }
      elseif ($item.Product -eq 'MariaDB') { 'works by its protocol, but the project was tested with MariaDB 12' }
      else { 'MySQL - not tested with the project' }
  }
  # The one to use: it can be used at all (a client, not TooOld), then answers now, then the tested major, then the newest.
  $best = Select-L2DbRecommended $list
  if ($best) { $best.Recommended = $true }
  return @($list | Sort-Object @{ Expression = { $_.Recommended }; Descending = $true }, @{ Expression = { $_.Answers }; Descending = $true }, Dir)
}

if ($MyInvocation.InvocationName -ne '.') {
  $LogFile = Join-Path $PSScriptRoot 'logs\19_find_mariadb.log'
  New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null
  function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
  Set-Content -Path $LogFile -Value "19_find_mariadb $(Get-Date)" -Encoding UTF8
  try {
    $servers = Get-L2MariaDb
    Log "`n== MariaDB / MySQL on this PC: $($servers.Count) =="
    if ($servers.Count -eq 0) {
      Log "  none found. Install MariaDB 12 (mariadb.org -> Download -> MSI package, x64): keep 'Install as service', remember the root password."
    }
    $n = 0
    foreach ($server in $servers) {
      $n++
      Log ("`n  [$n] $($server.Product) $($server.Version)" + $(if ($server.Recommended) { '   <- RECOMMENDED' } else { '' }))
      Log "      folder  : $($server.Dir)"
      Log ("      service : " + $(if ($server.Service) { "$($server.Service) ($($server.State))" } else { '-' }))
      Log ("      port    : $($server.Port) (" + $(if ($server.Answers) { 'answers' } else { 'does not answer' }) + ')')
      Log "      note    : $($server.Note)"
    }
    if (($servers.Count -gt 0) -and (-not ($servers | Where-Object { $_.Recommended }))) {
      Log "`n  None of them can be used. Install MariaDB 12 (mariadb.org -> Download -> MSI package, x64): keep 'Install as service', remember the root password; with port 3306 taken it goes to 3307."
    }
    $ports = @($servers | Where-Object { $_.Answers } | Select-Object -ExpandProperty Port)
    if ($ports.Count -gt 1) { Log "`n  More than one server answers ($($ports -join ', ')): the game server must use the port of the one that holds its database." }
    Log "`nSETUP 19 FINISHED"
  } catch {
    Log "`nSETUP 19 FAILED: $($_.Exception.Message)"
    exit 1
  }
}
