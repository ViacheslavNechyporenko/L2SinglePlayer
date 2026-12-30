# Step 02a: reset a forgotten MariaDB root password. Data in all databases stays untouched.
# Flow: stop MariaDB service -> start mysqld once with --skip-grant-tables (local only)
#       -> set the NEW root password typed by the user -> graceful shutdown -> start service again.
# The new password is typed into this window, never logged, temp files are deleted at the end.
# 01.12: the server is found by setup\19_find_mariadb (folder, service name, my.ini, port), not taken from
# "C:\Program Files\MariaDB 12.0" and the service name "MariaDB"; several servers on the PC - the list is shown and the user picks.
# 05.12 (owner's quiz): temporary files in a folder of this run (setup\tmp\02a_<PID>_<start>, removed by the finally); no usable server
# with a Windows service, but a usable one without - the stop says so and names it, nothing is touched.
# 24.12 (owner's quiz "Launcher, local database"; step 32): a folder with the mark database\local_db.json (in any state) is refused
# before anything is changed - step 02 sets the root password of the local database itself.
$ErrorActionPreference = 'Continue'
$Service = $null   # step 0: the Windows service of the chosen server
$MyIni   = $null   # its my.ini
$DbPort  = 3306    # its port
$Daemon  = $null   # bin\mariadbd.exe or bin\mysqld.exe
$Admin   = $null   # bin\mariadb-admin.exe or bin\mysqladmin.exe
$Client  = $null   # bin\mariadb.exe or bin\mysql.exe
$TmpDir  = $null   # the folder of this run in setup\tmp - removed by the finally
$LogFile = Join-Path $PSScriptRoot 'logs\02a_reset_root.log'
. (Join-Path $PSScriptRoot '19_find_mariadb.ps1')
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "02a_reset_root $(Get-Date)" -Encoding UTF8
$tmp = @(); $proc = $null

try {
  # 24.12 (step 32): the local database of this folder - not this step's; refused before the temporary folder and the service.
  if ([IO.File]::Exists((Join-Path (Split-Path -Parent $PSScriptRoot) 'database\local_db.json'))) { throw "this folder uses its local database (database\local_db.json) - the root password of the local database is set by step 02 itself: run 02_database.bat. Nothing was changed." }
  # 04.12: temporary files in setup\tmp (Get-L2TempDir of step 19), not the Windows TEMP - a short 8.3 TEMP broke step 02; files
  # older than 1 hour there (a window closed in the middle - its finally did not run) are removed first.
  # 05.12 (owner's quiz): a folder of this run (setup\tmp\02a_<PID>_<start>); the folders of runs that ended are removed, never one
  # that may go on.
  $TmpDir = Get-L2TempDir '02a' $PSScriptRoot
  $leftOver = Clear-L2TempDir $TmpDir 60
  Log "Temporary folder ${TmpDir}: removed $($leftOver.Folders) folder(s) of runs that ended and $($leftOver.Files) file(s) older than 60 min."
  foreach ($stuckPath in $leftOver.Failed) { Log "WARNING: $stuckPath (left by a run that ended) could not be removed - delete it by hand." }

  # 0. Which server
  Log "`n== 0. MariaDB =="
  $allDb = @(Get-L2MariaDb)
  $dbList = @($allDb | Where-Object { $_.Client -and $_.Service })
  # 05.12 (owner's quiz): no usable server with a service, but a usable one without - say that (this step stops and starts the service).
  $noServiceDb = Get-L2DbUsable @($allDb | Where-Object { $_.Client -and (-not $_.Service) })
  if (($dbList.Count -eq 0) -and $noServiceDb) { throw (Get-L2NoServiceText $dbList $noServiceDb) }
  if ($dbList.Count -eq 0) { throw "mysql.exe not found: no MariaDB / MySQL installed as a Windows service on this PC (see 19_find_mariadb.bat)." }
  $n = 0
  foreach ($db in $dbList) {
    $n++
    Log ("  [$n] $($db.Product) $($db.Version) - $($db.Dir); service $($db.Service) ($($db.State)); port $($db.Port)" + $(if ($db.Recommended) { '   <- recommended' } elseif ($db.TooOld) { '   <- too old, no utf8mb4: cannot be used' } else { '' }))
  }
  # 04.12 (owner's quiz): every server found is too old (no utf8mb4) - no number question, the advice at once; nothing is touched.
  $goodDb = Get-L2DbUsable $dbList
  if (-not $goodDb) {
    if ($noServiceDb) { throw (Get-L2NoServiceText $dbList $noServiceDb) }
    throw (Get-L2TooOldText ("Every database server found (" + (($dbList | ForEach-Object { "$($_.Product) $($_.Version)" }) -join ', ') + ")") $null)
  }
  $dbPick = $goodDb
  if ($dbList.Count -gt 1) {
    $answer = Read-Host "Several database servers found. Number of the one whose root password to reset (Enter = $($dbPick.Product) $($dbPick.Version))"
    if ("$answer" -match '^\s*(\d+)\s*$') {
      $pickNo = [int]$Matches[1]
      if (($pickNo -ge 1) -and ($pickNo -le $dbList.Count)) { $dbPick = $dbList[$pickNo - 1] }
    }
  }
  # 04.12 (owner's quiz): a too old server picked by number - stop before the new password and before the service is stopped.
  if ($dbPick.TooOld) { throw (Get-L2TooOldText "The picked $($dbPick.Product) $($dbPick.Version) ($($dbPick.Dir))" $goodDb) }
  $binDir = Join-Path $dbPick.Dir 'bin'
  $Daemon = @('mariadbd.exe', 'mysqld.exe') | ForEach-Object { Join-Path $binDir $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
  $Admin  = @('mariadb-admin.exe', 'mysqladmin.exe') | ForEach-Object { Join-Path $binDir $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
  $Client = $dbPick.Client
  if (-not $Daemon -or -not $Admin) { throw "No mariadbd.exe / mysqld.exe or mariadb-admin.exe / mysqladmin.exe in $binDir" }
  if (-not (Test-Path -LiteralPath $dbPick.Ini)) { throw "The server's my.ini is not found: $($dbPick.Ini)" }
  $MyIni = $dbPick.Ini
  $DbPort = $dbPick.Port
  $Service = $dbPick.Service
  Log "Using $($dbPick.Product) $($dbPick.Version): service $Service, port $DbPort, $MyIni"

  # 1. New password (typed twice)
  Log "`n== 1. New root password =="
  do {
    $a = Read-Host "Type NEW MariaDB root password (write it down!)" -AsSecureString
    $b = Read-Host "Repeat NEW password" -AsSecureString
    $pa = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($a))
    $pb = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($b))
    $okPass = ($pa -eq $pb) -and ($pa.Length -ge 6) -and ($pa -notmatch "['\\]")
    if (-not $okPass) { Write-Host "Passwords differ, shorter than 6 chars, or contain ' or \ - try again." }
  } until ($okPass)
  $pb = $null
  Log "Password accepted (not logged)."

  # 2. Stop service
  Log "`n== 2. Stop service $Service =="
  Stop-Service $Service -Force -ErrorAction Stop
  Log "Service stopped."

  # 3. Start mysqld without grant tables, local only
  Log "`n== 3. Start mysqld --skip-grant-tables (127.0.0.1 only) =="
  $proc = Start-Process -FilePath $Daemon -ArgumentList "--defaults-file=`"$MyIni`"", '--skip-grant-tables', '--bind-address=127.0.0.1', '--console' -PassThru -WindowStyle Hidden
  $ready = $false
  for ($i = 0; $i -lt 30 -and -not $ready; $i++) {
    Start-Sleep -Seconds 1
    cmd /c "`"$Admin`" --protocol=tcp -h 127.0.0.1 --port=$DbPort -u root ping 2>&1" | Out-Null
    $ready = ($LASTEXITCODE -eq 0)
  }
  if (-not $ready) { throw "mysqld did not start in 30 seconds." }
  Log "mysqld is up (pid $($proc.Id))."

  # 4. Set new password for every root account that exists
  Log "`n== 4. Set new root password =="
  $sql = Join-Path $TmpDir ("l2reset_" + [guid]::NewGuid().ToString('N') + '.sql'); $tmp += $sql
  @"
FLUSH PRIVILEGES;
ALTER USER IF EXISTS 'root'@'localhost' IDENTIFIED BY '$pa';
ALTER USER IF EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '$pa';
ALTER USER IF EXISTS 'root'@'::1' IDENTIFIED BY '$pa';
ALTER USER IF EXISTS 'root'@'%' IDENTIFIED BY '$pa';
FLUSH PRIVILEGES;
"@ | Set-Content -LiteralPath $sql -Encoding ASCII
  $out = cmd /c "`"$Client`" --protocol=tcp -h 127.0.0.1 --port=$DbPort -u root < `"$sql`" 2>&1"
  $rc = $LASTEXITCODE
  Remove-Item -LiteralPath $sql -Force
  if ($rc -ne 0) { throw "ALTER USER failed: $($out -join ' ')" }
  Log "Root password changed."

  # 5. Graceful shutdown with the new password
  Log "`n== 5. Shutdown temporary mysqld =="
  $cnf = Join-Path $TmpDir ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf'); $tmp += $cnf
  [IO.File]::WriteAllText($cnf, "[client]`r`nuser=root`r`npassword=`"$pa`"`r`n", $Utf8NoBom)
  $pa = $null
  cmd /c "`"$Admin`" --defaults-extra-file=`"$cnf`" --protocol=tcp -h 127.0.0.1 --port=$DbPort shutdown 2>&1" | Out-Null
  if (-not $proc.WaitForExit(30000)) { Log "Graceful shutdown timed out, killing process."; $proc.Kill() }
  $proc = $null
  Log "Temporary mysqld stopped."

  Log "`nSETUP 02a FINISHED - now run 02_database.bat and enter the NEW root password."
} catch {
  Log "`nSETUP 02a FAILED: $($_.Exception.Message)"
  if ($proc -and -not $proc.HasExited) { $proc.Kill() }
  exit 1
} finally {
  foreach ($f in $tmp) { Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue }
  # 05.12 (owner's quiz): the folder of this run goes after its files; one that cannot go is named (the next run of 02 / 02a / 05 removes it).
  if ($TmpDir -and [IO.Directory]::Exists($TmpDir)) {
    try { [IO.Directory]::Delete($TmpDir, $true) } catch { Log "WARNING: the temporary folder $TmpDir could not be removed - the next run of step 02, 02a or 05 removes it, or delete it by hand." }
  }
  # 6. Always bring the normal service back
  if ($Service) {
    Start-Service $Service -ErrorAction SilentlyContinue
    Log "Service $Service status: $((Get-Service $Service).Status)"
  }
}
