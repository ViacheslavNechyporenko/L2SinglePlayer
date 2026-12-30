# The local database of a game folder (24.12, owner's quiz "Launcher, local database"; step 32): the functions shared by step 32
# (setup\32_local_db.ps1), its keeper (setup\32_local_db_run.ps1) and, later, steps 02 / 05 / 19, the wizard and the launcher.
# Dot-sourced: only functions, every name with L2LocalDb (the wizard dot-sources many files - a name must not repeat).
#  The layout (a folder <root> of the game):
#   tools\mariadb\                  - the program (MariaDB 12.3.4, the pinned ZIP; step 32 puts it there)
#   database\my.ini                 - [mysqld] datadir, port, bind-address=127.0.0.1, log-error, log_warnings; [client] port. Never a
#                                     password. The only truth about the port; its paths must lead into <root>\database\ (a copied or
#                                     moved folder - the database is not started until step 32 writes the paths anew).
#                                     29.12 (owner's quiz): the journal of InnoDB goes to the disk once a second, not after every change -
#                                     by the command line (Get-L2LocalDbFlushArgs), unless my.ini has its own innodb_flush_log_at_trx_commit
#   database\data\                  - the data folder; database\logs\mariadb.err - the error log of the database
#   database\local_db.json          - the mark: format 1, state creating | ready, version, time. Written by step 32; -Return of step 35 only
#                                     turns creating into ready, when step 32 was stopped in the middle of a new world (28.12, ADR-2011)
#  The database runs as a plain process of the user (no Windows service, no administrator rights), in a hidden window.
#  "Own" process: mariadbd.exe of <root>\tools\mariadb\bin AND --defaults-file of <root>\database\my.ini on its command line - a
#  mariadbd of another folder is never stopped here. An own process with --skip-networking / --skip-grant-tables is the rest of a run
#  of step 32 or step 02 that was stopped - Start-L2LocalDb stops it hard before it starts the database. Its callers hold the lock of
#  the local database (below), and so does every run that starts or stops the database - such a process is never a run that goes on.
#  The lock (24.12, the review of P1b, owner's quiz): setup\logs\32_local_db.lock, held while the database of the folder is started or
#  stopped - step 32 for its whole run, step 02 from its local branch to the end of its finally, step 05 likewise at the mark, -Start
#  and -Stop of setup\32_local_db_run.ps1 for their start / stop, the keeper for its stop. The holder keeps the file open for writing
#  and lets others only read it; inside - its token "<who> PID <n>" (a refusal names it); a killed holder frees it by itself. A held
#  lock: the steps refuse before they change anything, -Start / -Stop fail, the keeper does not count down. Own names (the wizard
#  dot-sources this library and has its own Enter-L2StepLock / Test-L2StepLock).
#  The server of this folder (owner's quiz 24.12): java.exe / javaw.exe with GameServer.jar / LoginServer.jar on its command line AND
#  its program under <root>\tools\ (run\*.bat start "<root>\tools\jdk-27...\bin\java.exe"). "Maybe of this folder": java.exe /
#  javaw.exe whose program path or command line cannot be read (started as administrator) - counted as of this folder (the database
#  is not stopped, the steps refuse); 25.12 (owner's quiz) - except in the session 0 (the services of Windows; also the tasks of the
#  Task Scheduler with "run whether the user is logged on or not" - see Select-L2LocalDbServers). The undo of step 29 has its own rule,
#  without that exception. A java of another folder is not the server of this one.
#  A copied or moved game folder (25.12, owner's quiz): run\login.bat and run\game.bat (step 02 writes them) keep the full path of the
#  Java of the old folder - its server is not seen by the rule above. Step 32 writes the path of this folder into them, -Start of
#  setup\32_local_db_run.ps1 refuses until then (Select-L2LocalDbForeignJava, Get-L2LocalDbRunForeign).
#  A password is never written to a file, a log or a command line: a client gets it in the variable MYSQL_PWD of its own process
#  only (the environment of the caller is never changed); SQL with a password goes into the standard input of mariadb.exe, and the
#  output of a client has every password replaced by *** before anybody sees it.
#  Alive is asked with mariadb-admin ping (it ends with 0 while the server runs, even on "Access denied"); a raw TCP probe is never
#  made (it writes "Aborted connection" into the error log of the database).
#  Messages: Write-L2LocalDbNote calls the script block in $L2LocalDbNote of the caller when it is set (the log of a step), else
#  Write-Host.

function Write-L2LocalDbNote {
  param([string]$NoteText)
  $noteSink = Get-Variable -Name 'L2LocalDbNote' -ValueOnly -ErrorAction SilentlyContinue
  if ($noteSink -is [scriptblock]) { & $noteSink $NoteText } else { Write-Host $NoteText }
}

# One argument for a command line of Windows (CommandLineToArgvW rules).
function ConvertTo-L2LocalDbArg {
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

# The paths of the local database of a folder.
function Get-L2LocalDbPaths {
  param([string]$RootDir)
  $full = [IO.Path]::GetFullPath($RootDir).TrimEnd('\')
  $binDir = Join-Path $full 'tools\mariadb\bin'
  $dbDir = Join-Path $full 'database'
  return [pscustomobject]@{ Root = $full; Program = (Join-Path $full 'tools\mariadb'); Bin = $binDir; Daemon = (Join-Path $binDir 'mariadbd.exe')
    Admin = (Join-Path $binDir 'mariadb-admin.exe'); Client = (Join-Path $binDir 'mariadb.exe'); InstallDb = (Join-Path $binDir 'mariadb-install-db.exe')
    DbDir = $dbDir; DataDir = (Join-Path $dbDir 'data'); LogsDir = (Join-Path $dbDir 'logs'); MyIni = (Join-Path $dbDir 'my.ini')
    Mark = (Join-Path $dbDir 'local_db.json'); ErrLog = (Join-Path $dbDir 'logs\mariadb.err'); GameDb = (Join-Path $dbDir 'data\l2jmobiusinterlude') }
}

# The port of [mysqld] in my.ini; 0 - no file or no such line.
function Get-L2LocalDbPort {
  param([string]$IniPath)
  if ((-not $IniPath) -or (-not [IO.File]::Exists($IniPath))) { return 0 }
  $section = ''
  foreach ($iniLine in [IO.File]::ReadAllLines($IniPath)) {
    if ($iniLine -match '^\s*\[([^\]]+)\]') { $section = $Matches[1].Trim().ToLowerInvariant(); continue }
    if (($section -eq 'mysqld') -and ($iniLine -match '^\s*port\s*=\s*(\d+)\s*$')) { return [int]$Matches[1] }
  }
  return 0
}

# A path of database\my.ini that does not lead into <root>\database\ ('' - all of them do): every value that is a full path (a drive
# letter), in any section; no datadir in [mysqld] (or an empty one) is such a path too. A copied or moved game folder keeps the paths of
# the old one.
function Get-L2LocalDbIniForeign {
  param([string]$RootDir)
  $paths = Get-L2LocalDbPaths $RootDir
  if (-not [IO.File]::Exists($paths.MyIni)) { return '' }
  $homeDir = $paths.DbDir + '\'
  $section = ''
  $dataSeen = $false
  foreach ($iniLine in [IO.File]::ReadAllLines($paths.MyIni)) {
    if ($iniLine -match '^\s*\[([^\]]+)\]') { $section = $Matches[1].Trim().ToLowerInvariant(); continue }
    if ($iniLine -notmatch '^\s*([A-Za-z_\-]+)\s*=\s*(.*?)\s*$') { continue }
    $iniKey = $Matches[1].ToLowerInvariant()
    $iniValue = $Matches[2].Trim('"')
    if (($section -eq 'mysqld') -and ($iniKey -eq 'datadir') -and $iniValue) { $dataSeen = $true }
    if ($iniValue -notmatch '^[A-Za-z]:[\\/]') { continue }
    $valueFull = ''
    try { $valueFull = [IO.Path]::GetFullPath($iniValue.Replace('/', '\')) } catch { return $iniValue }
    if (-not $valueFull.StartsWith($homeDir, [StringComparison]::OrdinalIgnoreCase)) { return $iniValue }
  }
  if (-not $dataSeen) { return '(no datadir)' }
  return ''
}

# The database is never started on the paths of another folder.
function Assert-L2LocalDbIniHome {
  param([string]$RootDir)
  $foreign = Get-L2LocalDbIniForeign $RootDir
  if ($foreign) { throw "the game folder was moved or copied - the paths in database\my.ini lead to $foreign; run setup\32_local_db.bat, it writes the paths anew. The database was not started." }
}

# The local database of a folder: $null - no mark (database\local_db.json); else State (creating | ready | '' when the mark cannot be
# read - Why says why), Version, Port (database\my.ini; 0 - none), MyIni, DataDir, Bin.
function Get-L2LocalDbState {
  param([string]$RootDir)
  $paths = Get-L2LocalDbPaths $RootDir
  if (-not [IO.File]::Exists($paths.Mark)) { return $null }
  $stateText = ''; $versionText = ''; $whyText = ''
  try {
    $markData = ConvertFrom-Json ((New-Object System.Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($paths.Mark)).TrimStart([char]0xFEFF))
    if ($markData -isnot [Management.Automation.PSCustomObject]) { $whyText = 'not a JSON object' }
    elseif ($markData.format -ne 1) { $whyText = "format '$($markData.format)', 1 expected" }
    elseif (@('creating', 'ready') -notcontains [string]$markData.state) { $whyText = "state '$($markData.state)'" }
    else { $stateText = [string]$markData.state; $versionText = [string]$markData.version }
  } catch { $whyText = "it cannot be read: $($_.Exception.Message)" }
  return [pscustomobject]@{ State = $stateText; Version = $versionText; Port = (Get-L2LocalDbPort $paths.MyIni); MyIni = $paths.MyIni; DataDir = $paths.DataDir
    Bin = $paths.Bin; Why = $whyText }
}

# The login of the game server (server\game\config\Database.ini - Login, Password; read as step 05 reads it): $null - no file or no
# Login line. Only for the keeper and the stop; nothing of it is logged.
function Get-L2LocalDbLogin {
  param([string]$RootDir)
  $iniFile = Join-Path ([IO.Path]::GetFullPath($RootDir).TrimEnd('\')) 'server\game\config\Database.ini'
  if (-not [IO.File]::Exists($iniFile)) { return $null }
  $iniText = [IO.File]::ReadAllText($iniFile)
  $loginMatch = [regex]::Match($iniText, '(?m)^Login\s*=\s*(.*?)\s*$')
  if ((-not $loginMatch.Success) -or (-not $loginMatch.Groups[1].Value)) { return $null }
  $secretMatch = [regex]::Match($iniText, '(?m)^Password\s*=\s*(.*?)\s*$')
  return [pscustomobject]@{ User = $loginMatch.Groups[1].Value; Password = $(if ($secretMatch.Success) { $secretMatch.Groups[1].Value } else { '' }) }
}

# Only the Login line of server\game\config\Database.ini ('' - no file or no such line); the password is not read.
function Get-L2LocalDbLoginName {
  param([string]$RootDir)
  $iniFile = Join-Path ([IO.Path]::GetFullPath($RootDir).TrimEnd('\')) 'server\game\config\Database.ini'
  if (-not [IO.File]::Exists($iniFile)) { return '' }
  foreach ($iniLine in [IO.File]::ReadAllLines($iniFile)) {
    if ($iniLine -match '^Login\s*=\s*(.*?)\s*$') { return $Matches[1] }
  }
  return ''
}

# The rule "the server of this folder" on a list of process objects (Name, ProcessId, ExecutablePath, CommandLine, SessionId - as
# Win32_Process): @{ Own = PIDs of java.exe / javaw.exe with GameServer.jar / LoginServer.jar whose program is under <root>\tools\; Maybe =
# PIDs of java.exe / javaw.exe whose program path or command line cannot be read }. 25.12 (owner's quiz): not Maybe when it is of the
# session 0 - the services of Windows run there (a java service of another program kept the database running for ever); an unknown
# session (no value) stays Maybe - $null is not 0 here. Known and left so: the session 0 also has the tasks of the Task Scheduler with
# "run whether the user is logged on or not" - a server of this folder started by such a task whose path cannot be read is not seen
# here (with a path that can be read it is Own in any session). Nothing else is looked at.
function Select-L2LocalDbServers {
  param([string]$RootDir, [object[]]$ProcessList)
  $toolsDir = (Get-L2LocalDbPaths $RootDir).Root + '\tools\'
  $ownIds = @()
  $maybeIds = @()
  foreach ($javaProc in @($ProcessList)) {
    if (-not $javaProc) { continue }
    if (@('java.exe', 'javaw.exe') -notcontains ([string]$javaProc.Name).ToLowerInvariant()) { continue }
    $exeText = [string]$javaProc.ExecutablePath
    $cmdText = [string]$javaProc.CommandLine
    if ((-not $exeText) -or (-not $cmdText)) { if ($javaProc.SessionId -ne 0) { $maybeIds += [int]$javaProc.ProcessId }; continue }
    if ($cmdText -notmatch '(?i)GameServer\.jar|LoginServer\.jar') { continue }
    if ($exeText.StartsWith($toolsDir, [StringComparison]::OrdinalIgnoreCase)) { $ownIds += [int]$javaProc.ProcessId }
  }
  return [pscustomobject]@{ Own = $ownIds; Maybe = $maybeIds }
}

# Whose Java a run\*.bat starts (25.12, owner's quiz), on its text: the places with a full path <another folder>\tools\jdk-27*\bin\java.exe
# that is not under <root>\tools\ - objects Java (the path as it is written), At and Len (its place in the text); none - nothing. Lines of
# rem / :: are not looked at. Any other Java (without \tools\jdk-27, or by %variables%) was put there by the player - not named here.
function Select-L2LocalDbForeignJava {
  param([string]$RootDir, [string]$BatText)
  $homeTools = (Get-L2LocalDbPaths $RootDir).Root + '\tools\'
  $javaPattern = '(?i)(?<![A-Za-z0-9_])[A-Za-z]:[\\/](?:[^":%<>|*?\r\n]*[\\/])?tools[\\/]jdk-27[^\\/":%<>|*?\r\n]*[\\/]bin[\\/]java\.exe(?![\w.\-])'
  foreach ($batLine in [regex]::Matches($BatText, '[^\r\n]+')) {
    if ($batLine.Value -match '^\s*@?\s*(?:::|(?i:rem)(?:\s|$))') { continue }
    foreach ($javaHit in [regex]::Matches($batLine.Value, $javaPattern)) {
      $javaFull = ''
      try { $javaFull = [IO.Path]::GetFullPath($javaHit.Value.Replace('/', '\')) } catch { continue }
      if ($javaFull.StartsWith($homeTools, [StringComparison]::OrdinalIgnoreCase)) { continue }
      [pscustomobject]@{ Java = $javaHit.Value; At = ($batLine.Index + $javaHit.Index); Len = $javaHit.Length }
    }
  }
}

# The Java of another folder in run\login.bat and run\game.bat of a folder (Select-L2LocalDbForeignJava): objects File (run\<name>), Java;
# nothing - none, or no such files yet (step 02 writes them). A file that cannot be read throws.
function Get-L2LocalDbRunForeign {
  param([string]$RootDir)
  foreach ($batName in 'login.bat', 'game.bat') {
    $batFile = Join-Path (Get-L2LocalDbPaths $RootDir).Root "run\$batName"
    if (-not [IO.File]::Exists($batFile)) { continue }
    $batBody = [Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes($batFile))
    foreach ($javaPlace in @(Select-L2LocalDbForeignJava $RootDir $batBody)) { [pscustomobject]@{ File = "run\$batName"; Java = $javaPlace.Java } }
  }
}

# The servers of this folder now (Select-L2LocalDbServers on Win32_Process). A list that cannot be read throws - the callers refuse.
function Get-L2LocalDbServerSet {
  param([string]$RootDir)
  try { $javaList = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" -ErrorAction Stop) }
  catch { throw "the list of processes cannot be read ($($_.Exception.Message))" }
  return (Select-L2LocalDbServers $RootDir $javaList)
}

# Why the database of this folder must not be stopped or changed now ('' - no server of this folder); throws when the list cannot be read.
function Get-L2LocalDbServerRefusal {
  param([string]$RootDir)
  $serverSet = Get-L2LocalDbServerSet $RootDir
  $parts = @()
  if ($serverSet.Own.Count -gt 0) { $parts += "a Login / Game server of this folder runs (java PID $($serverSet.Own -join ', '))" }
  if ($serverSet.Maybe.Count -gt 0) { $parts += "java PID $($serverSet.Maybe -join ', ') may be the server of this folder - the path of the process cannot be read (started as administrator?); close the server windows or run this file as administrator" }
  return ($parts -join '; ')
}

# The own mariadbd.exe processes of a folder (objects of Win32_Process): the program of <root>\tools\mariadb\bin AND --defaults-file of
# <root>\database\my.ini on the command line. A list that cannot be read throws.
function Find-L2LocalDbProcess {
  param([string]$RootDir)
  $paths = Get-L2LocalDbPaths $RootDir
  try { $daemonList = @(Get-CimInstance Win32_Process -Filter "Name='mariadbd.exe'" -ErrorAction Stop) }
  catch { throw "the list of processes cannot be read ($($_.Exception.Message))" }
  $iniPattern = '(?i)--defaults-file=("?)' + [regex]::Escape($paths.MyIni) + '\1(\s|$)'
  return @($daemonList | Where-Object { $_ -and ([string]$_.ExecutablePath -ieq $paths.Daemon) -and ("$($_.CommandLine)" -match $iniPattern) })
}

# Is something listening on the TCP port (any address) - read from the table of Windows, no connection is made.
function Test-L2LocalDbPortBusy {
  param([int]$PortAsked)
  $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
  return (@($listeners | Where-Object { $_.Port -eq $PortAsked }).Count -gt 0)
}

# The PIDs listening on the TCP port (an empty array - nobody); $null - the table of owners cannot be read.
function Get-L2LocalDbPortOwnerIds {
  param([int]$PortAsked)
  try { $rows = @(Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object { $_.LocalPort -eq $PortAsked }) }
  catch { return $null }
  return , @($rows | ForEach-Object { [int]$_.OwningProcess } | Sort-Object -Unique)
}

# The port to ask the running database (its PIDs) on, 0 - none (25.12): the one of my.ini ($WrittenPort) when one of these processes listens
# on it; else (my.ini or its port line is gone, or it was changed while the database runs) the one they listen on - the password never
# goes to a port of another program. The table of owners cannot be read - the one of my.ini, as before.
function Get-L2LocalDbAskPort {
  param([int[]]$ProcessIds, [int]$WrittenPort)
  try { $listenRows = @(Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object { $ProcessIds -contains [int]$_.OwningProcess }) }
  catch { return $WrittenPort }
  $ownPorts = @($listenRows | ForEach-Object { [int]$_.LocalPort } | Sort-Object -Unique)
  if ($ownPorts -contains $WrittenPort) { return $WrittenPort }
  if ($ownPorts.Count -gt 0) { return $ownPorts[0] }
  return 0
}

# Who listens on the port, for a message: "PID n" or ''.
function Get-L2LocalDbPortOwner {
  param([int]$PortAsked)
  $owners = Get-L2LocalDbPortOwnerIds $PortAsked
  if ($owners -and ($owners.Count -gt 0)) { return "PID $($owners -join ', ')" }
  return ''
}

# A program of the database with its output: @{ Code; Out }. No window; the standard input gets $InputText (then it is closed). The
# password goes only into MYSQL_PWD of that process; MYSQL_PWD of the caller is never passed on. Every text of $Secret and $Mask in the
# output is replaced by *** (a client error quotes the statement - it may hold a password). A program that does not end in
# $TimeoutSec is stopped (its own PID) - Code -1.
function Invoke-L2LocalDbTool {
  param([string]$FilePath, [string[]]$ToolArgs, [string]$InputText = '', [string]$Secret = '', [int]$TimeoutSec = 60, [string[]]$Mask = @())
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $FilePath
  $info.Arguments = (@($ToolArgs | ForEach-Object { ConvertTo-L2LocalDbArg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.WorkingDirectory = [IO.Path]::GetDirectoryName($FilePath)
  if ($info.EnvironmentVariables.ContainsKey('MYSQL_PWD')) { $info.EnvironmentVariables.Remove('MYSQL_PWD') }
  if ($Secret) { $info.EnvironmentVariables['MYSQL_PWD'] = $Secret }
  # .NET Framework opens the standard input of the program with [Console]::InputEncoding and writes its preamble at once: a console in
  # UTF-8 (chcp 65001) would give the client a BOM before the first statement. For this start - the same code page without a preamble.
  $consoleIn = $null
  try {
    $inNow = [Console]::InputEncoding
    if (($inNow.CodePage -eq 65001) -and ($inNow.GetPreamble().Length -gt 0)) { [Console]::InputEncoding = New-Object System.Text.UTF8Encoding($false); $consoleIn = $inNow }
  } catch { $consoleIn = $null }
  try { $toolProc = [Diagnostics.Process]::Start($info) } finally { if ($consoleIn) { try { [Console]::InputEncoding = $consoleIn } catch { } } }
  try {
    $outTask = $toolProc.StandardOutput.ReadToEndAsync()
    $errTask = $toolProc.StandardError.ReadToEndAsync()
    try {
      if ($InputText) { $toolProc.StandardInput.Write($InputText) }
      $toolProc.StandardInput.Close()
    } catch { }
    if (-not $toolProc.WaitForExit($TimeoutSec * 1000)) {
      try { $toolProc.Kill() } catch { }
      return @{ Code = -1; Out = "$(Split-Path -Leaf $FilePath) did not end in $TimeoutSec s and was stopped" }
    }
    [void][Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 10000)
    $toolOut = ("$($outTask.Result)$($errTask.Result)").Trim()
    foreach ($hidden in @(@($Secret) + @($Mask) | Where-Object { $_ })) { $toolOut = $toolOut.Replace($hidden, '***') }
    return @{ Code = $toolProc.ExitCode; Out = $toolOut }
  } finally { $toolProc.Dispose() }
}

# What bin\mariadbd.exe of a folder says to --version: the version ("12.3.4") or '' (no file, no answer, another text).
function Get-L2LocalDbVersion {
  param([string]$ProgramDir)
  $daemonFile = Join-Path $ProgramDir 'bin\mariadbd.exe'
  if (-not [IO.File]::Exists($daemonFile)) { return '' }
  $said = Invoke-L2LocalDbTool $daemonFile @('--version') '' '' 20
  if (($said.Code -eq 0) -and ($said.Out -match 'Ver (\d+\.\d+\.\d+)-MariaDB')) { return $Matches[1] }
  return ''
}

# The last lines of database\logs\mariadb.err, for a message ('' - none).
function Get-L2LocalDbErrTail {
  param([string]$RootDir, [int]$LineCount = 5)
  $paths = Get-L2LocalDbPaths $RootDir
  if (-not [IO.File]::Exists($paths.ErrLog)) { return '' }
  try {
    $stream = New-Object IO.FileStream($paths.ErrLog, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try { $reader = New-Object IO.StreamReader($stream); $errText = $reader.ReadToEnd() } finally { $stream.Dispose() }
  } catch { return '' }
  $errRows = @($errText -split '\r?\n' | Where-Object { $_.Trim() })
  return (@($errRows | Select-Object -Last $LineCount) -join ' | ')
}

# Does the local database answer on its TCP port: mariadb-admin ping as root without a password (it ends with 0 while the server runs,
# "Access denied" is an answer too). No port, no program - $false.
function Test-L2LocalDbAlive {
  param([string]$RootDir)
  $paths = Get-L2LocalDbPaths $RootDir
  $portNumber = Get-L2LocalDbPort $paths.MyIni
  if (($portNumber -le 0) -or (-not [IO.File]::Exists($paths.Admin))) { return $false }
  $ping = Invoke-L2LocalDbTool $paths.Admin @('--no-defaults', '--protocol=tcp', '--host=127.0.0.1', "--port=$portNumber", '--connect-timeout=3', '--user=root', 'ping') '' '' 15
  if ($ping.Code -eq 0) { return $true }
  return ($ping.Out -match 'Access denied')
}

# Waits until the given PIDs are gone (at most $WaitSec); $true - all gone.
function Wait-L2LocalDbGone {
  param([int[]]$ProcessIds, [int]$WaitSec)
  $until = (Get-Date).AddSeconds($WaitSec)
  do {
    $living = @($ProcessIds | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue })
    if ($living.Count -eq 0) { return $true }
    Start-Sleep -Milliseconds 250
  } while ((Get-Date) -lt $until)
  return $false
}

# Has database\my.ini its own innodb_flush_log_at_trx_commit: a line in a group mariadbd reads ([mysqld], [server], [mariadb],
# [mariadbd], [client-server], also with a version: [mariadb-12.3]); - and _ in the name are the same for it, loose- may stand before.
function Test-L2LocalDbIniFlush {
  param([string]$IniPath)
  if (-not [IO.File]::Exists($IniPath)) { return $false }
  $section = ''
  foreach ($iniLine in [IO.File]::ReadAllLines($IniPath)) {
    if ($iniLine -match '^\s*\[([^\]]+)\]') { $section = $Matches[1].Trim().ToLowerInvariant(); continue }
    if (($section -match '^(mysqld|server|mariadbd?|client-server)(-\d+(\.\d+)?)?$') -and ($iniLine -match '^\s*(loose[-_])?innodb[-_]flush[-_]log[-_]at[-_]trx[-_]commit\s*(=|$)')) { return $true }
  }
  return $false
}

# When the journal of InnoDB goes to the disk (29.12, owner's quiz; ADR-0106): once a second (=2) instead of after every change (=1) - the
# server saves the world row by row, and on a hard disk every row waited for the disk (the manor alone 57 s). A crash of mariadbd loses
# nothing; the power cut or a hang of Windows - about the last second. By the command line: a my.ini made earlier is not rewritten.
# The line of my.ini of the player wins (nothing is added; the command line would be stronger than the file).
function Get-L2LocalDbFlushArgs {
  param([string]$IniPath)
  if (Test-L2LocalDbIniFlush $IniPath) { return @() }
  return @('--innodb-flush-log-at-trx-commit=2')
}

# The program of the database started in a hidden window (not a child of a console), its process object. --defaults-file is the first
# argument: mariadbd takes it only there.
function Start-L2LocalDbDaemon {
  param([string]$RootDir, [string[]]$DaemonArgs)
  $paths = Get-L2LocalDbPaths $RootDir
  $allArgs = @(Get-L2LocalDbFlushArgs $paths.MyIni) + @($DaemonArgs)
  $argText = (@("--defaults-file=`"$($paths.MyIni)`"") + @($allArgs | ForEach-Object { ConvertTo-L2LocalDbArg $_ })) -join ' '
  $daemonProc = Start-Process -FilePath $paths.Daemon -ArgumentList $argText -WorkingDirectory $paths.DbDir -WindowStyle Hidden -PassThru
  [void]$daemonProc.Handle
  return $daemonProc
}

# The lock of the local database of a folder: <root>\setup\logs\32_local_db.lock.
function Get-L2LocalDbLockPath {
  param([string]$RootDir)
  return (Join-Path (Get-L2LocalDbPaths $RootDir).Root 'setup\logs\32_local_db.lock')
}

# Takes the lock (its folder is made): the open file stream - keep it, Dispose frees the lock; $null - held or cannot be opened.
function Enter-L2LocalDbLock {
  param([string]$LockPath, [string]$Token)
  $dbLockStream = $null
  try {
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($LockPath))
    $dbLockStream = New-Object IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
  } catch { return $null }
  try {
    $dbLockBytes = [Text.Encoding]::ASCII.GetBytes("$Token")
    $dbLockStream.SetLength(0)
    $dbLockStream.Write($dbLockBytes, 0, $dbLockBytes.Length)
    $dbLockStream.Flush()
  } catch { $dbLockStream.Dispose(); return $null }
  return $dbLockStream
}

# Is the lock held: @{ Held; Token }. No file, no folder - not held. No typed catch (as Test-L2StepLock of setup\23_update.ps1, 10.12
# ADR-0072: once PS 5.1 compiles the function it stops unwrapping the error of New-Object - a held lock would be read as free).
function Test-L2LocalDbLock {
  param([string]$LockPath)
  $dbLockState = @{ Held = $false; Token = '' }
  $dbLockProbe = $null
  try { $dbLockProbe = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
  catch {
    $dbLockFailure = $_.Exception
    while ((($dbLockFailure -is [Management.Automation.RuntimeException]) -or ($dbLockFailure -is [Reflection.TargetInvocationException])) -and $dbLockFailure.InnerException) { $dbLockFailure = $dbLockFailure.InnerException }
    if (($dbLockFailure -is [IO.FileNotFoundException]) -or ($dbLockFailure -is [IO.DirectoryNotFoundException])) { return $dbLockState }
    if ($dbLockFailure -is [IO.IOException]) { $dbLockState.Held = $true } else { return $dbLockState }
  }
  finally { if ($dbLockProbe) { $dbLockProbe.Dispose() } }
  if (-not $dbLockState.Held) { return $dbLockState }
  try {
    $dbLockReader = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
      $dbLockBuffer = New-Object byte[] 256
      $dbLockCount = $dbLockReader.Read($dbLockBuffer, 0, $dbLockBuffer.Length)
      $dbLockState.Token = [Text.Encoding]::ASCII.GetString($dbLockBuffer, 0, $dbLockCount).Trim()
    } finally { $dbLockReader.Dispose() }
  } catch { }
  return $dbLockState
}

# Takes the lock or says why not: @{ Lock = the stream ($null - not taken); Why = '' or the reason, which names the holder by its token
# ("<token> works with the local database of this folder (the lock ... is held) - wait until it ends"). It tries again for $WaitMs: the
# look of another run (the keeper looks every second, Test-L2LocalDbLock opens the file alone for a moment) is not a holder.
function Open-L2LocalDbLock {
  param([string]$LockPath, [string]$Token, [int]$WaitMs = 2000)
  $dbLockUntil = (Get-Date).AddMilliseconds($WaitMs)
  while ($true) {
    $dbLockTaken = Enter-L2LocalDbLock $LockPath $Token
    if ($dbLockTaken) { return [pscustomobject]@{ Lock = $dbLockTaken; Why = '' } }
    if ((Get-Date) -ge $dbLockUntil) { break }
    Start-Sleep -Milliseconds 100
  }
  $dbLockSeen = Test-L2LocalDbLock $LockPath
  if ($dbLockSeen.Held) {
    $dbLockWho = if ($dbLockSeen.Token) { $dbLockSeen.Token } else { 'another run' }
    return [pscustomobject]@{ Lock = $null; Why = "$dbLockWho works with the local database of this folder (the lock $LockPath is held) - wait until it ends" }
  }
  return [pscustomobject]@{ Lock = $null; Why = "the lock $LockPath of the local database cannot be opened" }
}

# Starts the local database of a folder (my.ini and the program must be there, the paths of my.ini of this folder) and waits until it
# answers (at most $TimeoutSec): @{ ProcessId; Port; Already }. The caller holds the lock of the local database (Open-L2LocalDbLock):
# an own process without the network or without the grant tables is then the rest of a run of step 32 or step 02 that was stopped,
# and it is stopped hard first. A running own process is taken (Already) when the port is listened by it
# (when the owners of the port cannot be read - when it answers); the port listened by another program - a refusal, nothing started.
function Start-L2LocalDb {
  param([string]$RootDir, [int]$TimeoutSec = 40)
  $paths = Get-L2LocalDbPaths $RootDir
  if (-not [IO.File]::Exists($paths.MyIni)) { throw "there is no $($paths.MyIni) - the local database of this folder is not made (run setup\32_local_db.bat)" }
  if (-not [IO.File]::Exists($paths.Daemon)) { throw "there is no $($paths.Daemon) - run setup\32_local_db.bat (it puts the program back; the data stay)" }
  Assert-L2LocalDbIniHome $paths.Root
  $portNumber = Get-L2LocalDbPort $paths.MyIni
  if ($portNumber -le 0) { throw "$($paths.MyIni) has no line port = N in [mysqld]" }
  $until = (Get-Date).AddSeconds($TimeoutSec)
  $own = @(Find-L2LocalDbProcess $paths.Root)
  $leftIds = @($own | Where-Object { "$($_.CommandLine)" -match '(?i)--skip-networking|--skip-grant-tables' } | ForEach-Object { [int]$_.ProcessId })
  if ($leftIds.Count -gt 0) {
    foreach ($leftId in $leftIds) {
      Write-L2LocalDbNote "WARNING: hard stop of the local database left by a run of step 32 or 02 that was stopped (PID $leftId, without the network) - it recovers at the next start."
      try { Stop-Process -Id $leftId -Force -ErrorAction Stop } catch { }
    }
    if (-not (Wait-L2LocalDbGone $leftIds 15)) { throw "the local database left by a run of step 32 or 02 (PID $($leftIds -join ', ')) could not be stopped - close it in the Task Manager. Nothing was started." }
    $own = @(Find-L2LocalDbProcess $paths.Root)
  }
  if ($own.Count -gt 0) {
    $ownIds = @($own | ForEach-Object { [int]$_.ProcessId })
    do {
      if (@($ownIds | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue }).Count -eq 0) { break }
      $owners = Get-L2LocalDbPortOwnerIds $portNumber
      if ($null -eq $owners) {
        if (Test-L2LocalDbAlive $paths.Root) { return [pscustomobject]@{ ProcessId = $ownIds[0]; Port = $portNumber; Already = $true } }
      } elseif ($owners.Count -gt 0) {
        $mine = @($owners | Where-Object { $ownIds -contains $_ })
        if ($mine.Count -eq 0) { throw "the port $portNumber of the local database is listened by another program (PID $($owners -join ', ')) while the database of this folder runs (PID $($ownIds -join ', ')) - stop it with setup\32_local_db_stop.bat and close that program. Nothing was started." }
        if (Test-L2LocalDbAlive $paths.Root) { return [pscustomobject]@{ ProcessId = $mine[0]; Port = $portNumber; Already = $true } }
      }
      Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $until)
    if (@($ownIds | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue }).Count -gt 0) {
      throw "the local database of this folder runs (PID $($ownIds -join ', ')) but does not answer on port $portNumber in $TimeoutSec s - stop it with setup\32_local_db_stop.bat and start the server again"
    }
  }
  if (Test-L2LocalDbPortBusy $portNumber) {
    $ownerText = Get-L2LocalDbPortOwner $portNumber
    throw "the port $portNumber of the local database (database\my.ini) is taken by another program$(if ($ownerText) { " ($ownerText)" }) - perhaps the local database of another game folder; stop that one first. Nothing was started."
  }
  $daemonProc = Start-L2LocalDbDaemon $paths.Root @()
  Write-L2LocalDbNote "The local database starts: PID $($daemonProc.Id), port $portNumber (127.0.0.1)"
  do {
    if ($daemonProc.HasExited) { throw "the local database stopped while starting (exit code $($daemonProc.ExitCode)); database\logs\mariadb.err: $(Get-L2LocalDbErrTail $paths.Root)" }
    if (Test-L2LocalDbAlive $paths.Root) { return [pscustomobject]@{ ProcessId = $daemonProc.Id; Port = $portNumber; Already = $false } }
    Start-Sleep -Milliseconds 300
  } while ((Get-Date) -lt $until)
  throw "the local database (PID $($daemonProc.Id)) does not answer on port $portNumber in $TimeoutSec s - it was left running; database\logs\mariadb.err: $(Get-L2LocalDbErrTail $paths.Root)"
}

# Stops the local database of a folder: refused while a Login / Game server of this folder runs (or may run - a java whose path cannot
# be read) or when the list of processes cannot be read. The soft way - mariadb-admin shutdown as $User (the password in MYSQL_PWD of that
# process only) on the port the own process listens on (Get-L2LocalDbAskPort: my.ini may be gone - 25.12); then the own processes are
# waited for. The hard way (the own PIDs only, never while a server of this folder runs) - only when the soft one failed or cannot be
# tried: no login, no port, no mariadb-admin.exe - the note says which. A text of what was done.
function Stop-L2LocalDb {
  param([string]$RootDir, [string]$User = '', [string]$Password = '', [int]$WaitSec = 60)
  $paths = Get-L2LocalDbPaths $RootDir
  try { $busyText = Get-L2LocalDbServerRefusal $paths.Root }
  catch { throw "$($_.Exception.Message) - nothing was stopped; run it again" }
  if ($busyText) { throw "$busyText - the database was not stopped" }
  try { $own = @(Find-L2LocalDbProcess $paths.Root) }
  catch { throw "$($_.Exception.Message) - nothing was stopped; run it again" }
  if ($own.Count -eq 0) { return 'the local database of this folder is not running - nothing to stop' }
  $ownIds = @($own | ForEach-Object { [int]$_.ProcessId })
  $myIniPort = Get-L2LocalDbPort $paths.MyIni
  $portNumber = Get-L2LocalDbAskPort $ownIds $myIniPort
  if (-not $User) {
    Write-L2LocalDbNote 'No login of the game server (server\game\config\Database.ini) - the database cannot be asked to stop by itself.'
  } elseif (-not [IO.File]::Exists($paths.Admin)) {
    Write-L2LocalDbNote 'There is no tools\mariadb\bin\mariadb-admin.exe - the database cannot be asked to stop by itself.'
  } elseif ($portNumber -le 0) {
    Write-L2LocalDbNote "The port of the running database (PID $($ownIds -join ', ')) was not found: database\my.ini names $(if ($myIniPort -gt 0) { $myIniPort } else { 'none' }), and no port listened by that process is seen - the database cannot be asked to stop by itself."
  } else {
    if ($portNumber -ne $myIniPort) { Write-L2LocalDbNote "database\my.ini names $(if ($myIniPort -gt 0) { "the port $myIniPort" } else { 'no port' }) - the running database is asked on the port $portNumber it listens on." }
    $shut = Invoke-L2LocalDbTool $paths.Admin @('--no-defaults', '--protocol=tcp', '--host=127.0.0.1', "--port=$portNumber", '--connect-timeout=5', "--user=$User", 'shutdown') '' $Password 90
    if ($shut.Code -eq 0) {
      if (Wait-L2LocalDbGone $ownIds $WaitSec) { return "the local database (PID $($ownIds -join ', ')) stopped by itself (mariadb-admin shutdown as $User)" }
      Write-L2LocalDbNote "The local database did not end in $WaitSec s after mariadb-admin shutdown."
    } else {
      Write-L2LocalDbNote "mariadb-admin shutdown as $User did not work: $(($shut.Out -split '\r?\n' | Where-Object { $_ -notmatch 'ssl-verify-server-cert' }) -join ' ')"
    }
  }
  # The hard way: the servers are asked again; only the own PIDs of this folder.
  try { $busyText = Get-L2LocalDbServerRefusal $paths.Root }
  catch { throw "$($_.Exception.Message) - the database was not stopped; run it again" }
  if ($busyText) { throw "$busyText - the database was not stopped (asked again before the hard stop)" }
  $own = @(Find-L2LocalDbProcess $paths.Root)
  if ($own.Count -eq 0) { return "the local database (PID $($ownIds -join ', ')) has ended" }
  $ownIds = @($own | ForEach-Object { [int]$_.ProcessId })
  foreach ($ownId in $ownIds) {
    Write-L2LocalDbNote "WARNING: hard stop of the local database of this folder (PID $ownId) - it did not stop by itself; it recovers at the next start."
    try { Stop-Process -Id $ownId -Force -ErrorAction Stop } catch { }
  }
  if (-not (Wait-L2LocalDbGone $ownIds 15)) { throw "the local database (PID $($ownIds -join ', ')) could not be stopped - close it in the Task Manager" }
  return "the local database (PID $($ownIds -join ', ')) was stopped hard"
}

# A password of 24 letters and digits without the ones easy to mix up (only in memory).
function New-L2LocalDbPassword {
  param()
  $alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789'
  $bytes = New-Object byte[] 24
  $rng = New-Object Security.Cryptography.RNGCryptoServiceProvider
  try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
  return (-join ($bytes | ForEach-Object { $alphabet[$_ % $alphabet.Length] }))
}

# The local database started without the network, only on a named pipe with a random name: @{ Proc; Socket }. The paths of my.ini
# must be of this folder.
function Start-L2LocalDbPipe {
  param([string]$RootDir, [bool]$SkipGrants)
  Assert-L2LocalDbIniHome $RootDir
  $socketName = 'l2ldb_' + [guid]::NewGuid().ToString('N')
  $pipeArgs = @('--skip-networking', '--enable-named-pipe', "--socket=$socketName")
  if ($SkipGrants) { $pipeArgs = @('--skip-grant-tables') + $pipeArgs }
  $daemonProc = Start-L2LocalDbDaemon $RootDir $pipeArgs
  Write-L2LocalDbNote "The local database started without the network (named pipe only): PID $($daemonProc.Id)$(if ($SkipGrants) { ', --skip-grant-tables' })"
  return [pscustomobject]@{ Proc = $daemonProc; Socket = $socketName }
}

# Waits until the pipe instance answers mariadb-admin ping as root (at most $TimeoutSec).
function Wait-L2LocalDbPipe {
  param([string]$RootDir, $PipeRun, [int]$TimeoutSec = 60)
  $paths = Get-L2LocalDbPaths $RootDir
  $until = (Get-Date).AddSeconds($TimeoutSec)
  do {
    if ($PipeRun.Proc.HasExited) { throw "the local database stopped while starting (exit code $($PipeRun.Proc.ExitCode)); database\logs\mariadb.err: $(Get-L2LocalDbErrTail $paths.Root)" }
    $ping = Invoke-L2LocalDbTool $paths.Admin @('--no-defaults', '--protocol=pipe', "--socket=$($PipeRun.Socket)", '--user=root', 'ping') '' '' 15
    if (($ping.Code -eq 0) -or ($ping.Out -match 'Access denied')) { return }
    Start-Sleep -Milliseconds 300
  } while ((Get-Date) -lt $until)
  throw "the local database (PID $($PipeRun.Proc.Id)) did not answer on its named pipe in $TimeoutSec s; database\logs\mariadb.err: $(Get-L2LocalDbErrTail $paths.Root)"
}

# SQL into mariadb.exe of the pipe instance as root (the standard input; the password of the connection - MYSQL_PWD of that process).
# Every text of $Mask (the passwords inside the SQL) is replaced by *** in the output before it is returned or thrown - a client error
# quotes the statement ("near '...'"). A failure throws with that output.
function Invoke-L2LocalDbPipeSql {
  param([string]$RootDir, $PipeRun, [string]$SqlText, [string]$Secret = '', [string]$What = 'SQL', [string[]]$Mask = @())
  $paths = Get-L2LocalDbPaths $RootDir
  $sqlRun = Invoke-L2LocalDbTool $paths.Client @('--no-defaults', '--protocol=pipe', "--socket=$($PipeRun.Socket)", '--user=root', '--batch', '--skip-column-names') $SqlText $Secret 120 $Mask
  if ($sqlRun.Code -ne 0) { throw "$What failed (mariadb.exe exit code $($sqlRun.Code)): $(($sqlRun.Out -split '\r?\n' | Where-Object { $_ -notmatch 'ssl-verify-server-cert' }) -join ' ')" }
  return $sqlRun.Out
}

# Stops the pipe instance: mariadb-admin shutdown over the pipe as root with $Secret, then waits for the process. Not ended - it is
# stopped hard (it is the process started here) and the function throws.
function Stop-L2LocalDbPipe {
  param([string]$RootDir, $PipeRun, [string]$Secret, [int]$WaitSec = 60)
  $paths = Get-L2LocalDbPaths $RootDir
  $shut = Invoke-L2LocalDbTool $paths.Admin @('--no-defaults', '--protocol=pipe', "--socket=$($PipeRun.Socket)", '--user=root', 'shutdown') '' $Secret 90
  if (($shut.Code -eq 0) -and $PipeRun.Proc.WaitForExit($WaitSec * 1000)) { Write-L2LocalDbNote "The local database (PID $($PipeRun.Proc.Id)) stopped by itself."; return }
  $shutText = ($shut.Out -split '\r?\n' | Where-Object { $_ -notmatch 'ssl-verify-server-cert' }) -join ' '
  if (-not $PipeRun.Proc.HasExited) {
    Write-L2LocalDbNote "WARNING: the local database (PID $($PipeRun.Proc.Id)) did not stop by itself - stopped hard."
    try { $PipeRun.Proc.Kill(); [void]$PipeRun.Proc.WaitForExit(15000) } catch { }
  }
  throw "the local database did not stop by itself after the change (mariadb-admin: $(if ($shutText) { $shutText } else { "exit code $($shut.Code)" }))"
}

# A new root password for the local database of a folder (step 02 needs one; the one of step 32 is forgotten): the database must be
# stopped (a refusal otherwise). Started once with --skip-grant-tables on a named pipe only (no TCP), FLUSH PRIVILEGES and ALTER USER
# of root (localhost, 127.0.0.1, ::1) through the standard input, stopped over the pipe with the new password, then started as usual
# (Start-L2LocalDb). The password is returned (only in memory).
function New-L2LocalDbRoot {
  param([string]$RootDir, [int]$TimeoutSec = 60)
  $paths = Get-L2LocalDbPaths $RootDir
  if (-not [IO.File]::Exists($paths.MyIni)) { throw "there is no $($paths.MyIni) - the local database of this folder is not made (run setup\32_local_db.bat)" }
  if (-not [IO.File]::Exists($paths.Daemon)) { throw "there is no $($paths.Daemon) - run setup\32_local_db.bat (it puts the program back; the data stay)" }
  Assert-L2LocalDbIniHome $paths.Root
  $own = @(Find-L2LocalDbProcess $paths.Root)
  if ($own.Count -gt 0) { throw "the local database of this folder runs (PID $(($own | ForEach-Object { $_.ProcessId }) -join ', ')) - stop the database first (setup\32_local_db_stop.bat), then run this again. Nothing was changed." }
  $newSecret = New-L2LocalDbPassword
  $rootPipe = Start-L2LocalDbPipe $paths.Root $true
  try {
    Wait-L2LocalDbPipe $paths.Root $rootPipe $TimeoutSec
    $sqlBody = "FLUSH PRIVILEGES;`nALTER USER 'root'@'localhost' IDENTIFIED BY '$newSecret';`nALTER USER IF EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '$newSecret';`nALTER USER IF EXISTS 'root'@'::1' IDENTIFIED BY '$newSecret';`nFLUSH PRIVILEGES;`n"
    [void](Invoke-L2LocalDbPipeSql $paths.Root $rootPipe $sqlBody '' 'The new root password' @($newSecret))
    $sqlBody = $null
    Stop-L2LocalDbPipe $paths.Root $rootPipe $newSecret
  } finally {
    if (-not $rootPipe.Proc.HasExited) { try { $rootPipe.Proc.Kill(); [void]$rootPipe.Proc.WaitForExit(15000) } catch { } }
  }
  Write-L2LocalDbNote 'The root password of the local database is new (it is not shown and not written anywhere).'
  [void](Start-L2LocalDb $paths.Root $TimeoutSec)
  return $newSecret
}
