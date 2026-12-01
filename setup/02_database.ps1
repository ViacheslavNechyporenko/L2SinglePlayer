# Step 02: unpack the built server, create DB + dedicated DB user, import schema, write launchers.
# - MariaDB root password is typed by the user into THIS window, used once, never written anywhere.
# - Password for the 'l2bot' DB user is generated locally and written ONLY into server\*\config\Database.ini.
# - Nothing secret is printed to the console or the log.
# - 30.11: MariaDB is found by setup\19_find_mariadb (services, registry, Program Files) - any version, any folder; several on
#   the PC - the list is shown and the user picks (Enter = the recommended one). By hand: 02_database.bat -MariaDbDir "C:\...\MariaDB".
#   The port the chosen server listens on (3307 when 3306 was taken at its install) goes into the URL of both Database.ini.
#   A second run on an installed server does NOT import the schema again: 15 of its files start with DROP TABLE (accounts,
#   gameservers, item_variables...) - 30.11 a re-run wiped the accounts. It refreshes the l2bot password, the port and the
#   launchers only. To import the schema anew on purpose: 02_database.bat -Reimport.
param([string]$MariaDbDir = '', [switch]$Reimport)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Tools   = Join-Path $Root 'tools'
$Server  = Join-Path $Root 'server'
$Build   = Join-Path $Root 'L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip'
$LogFile = Join-Path $PSScriptRoot 'logs\02_database.log'
$DbName  = 'l2jmobiusinterlude'
$DbUser  = 'l2bot'
$Mysql   = $null   # the client (mariadb.exe / mysql.exe) of the chosen server - step 1b
$DbPort  = 3306    # the port of the chosen server - step 1b, checked against the server itself in step 2
. (Join-Path $PSScriptRoot '19_find_mariadb.ps1')
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
Set-Content -Path $LogFile -Value "02_database $(Get-Date)" -Encoding UTF8

function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
function New-Cnf($user, $pass) {
  $esc = $pass.Replace('\','\\').Replace('"','\"')
  $f = Join-Path $env:TEMP ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf')
  [IO.File]::WriteAllText($f, "[client]`r`nuser=$user`r`npassword=`"$esc`"`r`n", $Utf8NoBom)
  return $f
}
# Runs mysql with a credentials file; SQL comes from a file. Returns combined output, sets $script:rc.
function Invoke-Sql($cnf, $sqlFile, $db = '') {
  $out = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --port=$DbPort --default-character-set=utf8mb4 $db < `"$sqlFile`" 2>&1"
  $script:rc = $LASTEXITCODE
  return $out
}
$tmpFiles = @()

try {
  # ---------- 1. Unpack server ----------
  Log "`n== 1. Unpack server =="
  if (-not (Test-Path $Build)) { throw "Build zip not found: $Build (run 01_setup.bat first)" }
  if (Test-Path (Join-Path $Server 'game')) {
    Log "server\ already exists - not overwriting (configs are kept)."
  } else {
    Expand-Archive -Path $Build -DestinationPath $Server -Force -ErrorAction Stop
    Log "Unpacked to $Server"
  }
  Log ("server\ contains: " + ((Get-ChildItem $Server -Directory | Select-Object -ExpandProperty Name) -join ', '))

  # ---------- 1b. Which MariaDB ----------
  Log "`n== 1b. MariaDB =="
  if ($MariaDbDir) {
    $Mysql = @('mariadb.exe', 'mysql.exe') | ForEach-Object { Join-Path (Join-Path $MariaDbDir 'bin') $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $Mysql) { throw "No bin\mariadb.exe or bin\mysql.exe in $MariaDbDir" }
    $DbPort = Get-L2DbPort (Join-Path $MariaDbDir 'data\my.ini')
    Log "Given by hand: $MariaDbDir (port $DbPort by its my.ini)"
  } else {
    $dbList = @(Get-L2MariaDb | Where-Object { $_.Client })
    if ($dbList.Count -eq 0) { throw "No MariaDB found on this PC. Install MariaDB 12 (mariadb.org, MSI x64, keep 'Install as service' and remember the root password), or give the folder: 02_database.bat -MariaDbDir `"C:\path\to\MariaDB`"" }
    $n = 0
    foreach ($db in $dbList) {
      $n++
      Log ("  [$n] $($db.Product) $($db.Version) - $($db.Dir); service " + $(if ($db.Service) { "$($db.Service) ($($db.State))" } else { '-' }) + "; port $($db.Port) (" + $(if ($db.Answers) { 'answers' } else { 'does not answer' }) + ')' + $(if ($db.Recommended) { '   <- recommended' } else { '' }))
    }
    $dbPick = $dbList | Where-Object { $_.Recommended } | Select-Object -First 1
    if (-not $dbPick) { $dbPick = $dbList[0] }
    if ($dbList.Count -gt 1) {
      $answer = Read-Host "Several database servers found. Number of the one to use (Enter = the recommended one)"
      if ("$answer" -match '^\s*(\d+)\s*$') {
        $pickNo = [int]$Matches[1]
        if (($pickNo -ge 1) -and ($pickNo -le $dbList.Count)) { $dbPick = $dbList[$pickNo - 1] }
      }
    }
    if (-not $dbPick.Answers) { throw "$($dbPick.Product) $($dbPick.Version): port $($dbPick.Port) does not answer - start its service ($($dbPick.Service)) and run again." }
    $Mysql = $dbPick.Client
    $DbPort = $dbPick.Port
    Log "Using $($dbPick.Product) $($dbPick.Version): $Mysql, port $DbPort"
  }

  # ---------- 2. Root password (typed by the user) ----------
  Log "`n== 2. MariaDB root login =="
  $rootCnf = $null
  for ($i = 1; $i -le 3 -and -not $rootCnf; $i++) {
    $sec = Read-Host "Enter MariaDB ROOT password (attempt $i of 3; input is hidden)" -AsSecureString
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec))
    $cnf = New-Cnf 'root' $plain; $tmpFiles += $cnf
    $plain = $null
    $probe = Join-Path $env:TEMP 'l2probe.sql'; 'SELECT VERSION();' | Set-Content $probe -Encoding ASCII; $tmpFiles += $probe
    $out = Invoke-Sql $cnf $probe
    if ($rc -eq 0) { $rootCnf = $cnf; Log "Root login OK. Server version: $($out | Select-Object -Last 1)" }
    else { Log "Root login failed: $($out -join ' ')" }
  }
  if (-not $rootCnf) { throw "Could not log in as root after 3 attempts." }
  # 30.11: the port by the server's own word (my.ini may be silent about it) - it goes into the URL of Database.ini in step 5.
  $portSql = Join-Path $env:TEMP 'l2port.sql'; 'SELECT @@port;' | Set-Content $portSql -Encoding ASCII; $tmpFiles += $portSql
  $seenPort = Invoke-Sql $rootCnf $portSql | Select-Object -Last 1
  if ("$seenPort" -match '^\s*(\d+)\s*$') {
    if ([int]$Matches[1] -ne $DbPort) { Log "The server says its port is $($Matches[1]) (expected $DbPort) - using $($Matches[1])." }
    $DbPort = [int]$Matches[1]
  }
  Log "Database port: $DbPort"

  # ---------- 3. Database + dedicated user ----------
  Log "`n== 3. Create database '$DbName' and user '$DbUser' =="
  $chars = [char[]]'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
  $bytes = New-Object byte[] 24
  [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
  $botPass = -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
  $setup = Join-Path $env:TEMP ("l2setup_" + [guid]::NewGuid().ToString('N') + '.sql'); $tmpFiles += $setup
  @"
CREATE DATABASE IF NOT EXISTS $DbName CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS '$DbUser'@'localhost' IDENTIFIED BY '$botPass';
CREATE USER IF NOT EXISTS '$DbUser'@'127.0.0.1' IDENTIFIED BY '$botPass';
ALTER USER '$DbUser'@'localhost' IDENTIFIED BY '$botPass';
ALTER USER '$DbUser'@'127.0.0.1' IDENTIFIED BY '$botPass';
GRANT ALL PRIVILEGES ON $DbName.* TO '$DbUser'@'localhost';
GRANT ALL PRIVILEGES ON $DbName.* TO '$DbUser'@'127.0.0.1';
FLUSH PRIVILEGES;
"@ | Set-Content $setup -Encoding ASCII
  $out = Invoke-Sql $rootCnf $setup
  Remove-Item $setup -Force -ErrorAction SilentlyContinue
  if ($rc -ne 0) { throw "Creating DB/user failed: $($out -join ' ')" }
  Log "Database and user ready (privileges limited to $DbName only)."

  # ---------- 4. Import schema as l2bot ----------
  Log "`n== 4. Import SQL schema =="
  $botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf
  $sqlRoot = Join-Path $Server 'db_installer\sql'
  $tables = Join-Path $env:TEMP 'l2tables.sql'; "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DbName';" | Set-Content $tables -Encoding ASCII; $tmpFiles += $tables
  $had = Invoke-Sql $botCnf $tables | Select-Object -Last 1
  $hadTables = if ("$had" -match '^\s*(\d+)\s*$') { [int]$Matches[1] } else { 0 }
  if (($hadTables -gt 0) -and -not $Reimport) {
    Log "The database already has $hadTables tables - the schema is NOT imported again (accounts and characters are kept)."
    Log "To import it anew on purpose (accounts will be wiped): 02_database.bat -Reimport"
  } else {
    $ok = 0; $fail = 0
    foreach ($part in 'login','game') {
      $files = Get-ChildItem (Join-Path $sqlRoot $part) -Filter *.sql -ErrorAction SilentlyContinue | Sort-Object Name
      foreach ($f in $files) {
        $out = Invoke-Sql $botCnf $f.FullName $DbName
        if ($rc -eq 0) { $ok++ } else { $fail++; Log "FAILED $part\$($f.Name): $($out -join ' ')" }
      }
    }
    Log "Imported OK: $ok, failed: $fail"
  }
  Log ("Tables in ${DbName}: " + ((Invoke-Sql $botCnf $tables) | Select-Object -Last 1))

  # ---------- 5. Point server configs at l2bot ----------
  Log "`n== 5. Update Database.ini (login + game) =="
  foreach ($ini in (Join-Path $Server 'login\config\Database.ini'), (Join-Path $Server 'game\config\Database.ini')) {
    $t = [IO.File]::ReadAllText($ini)
    $t = [regex]::Replace($t, '(?m)^Login\s*=.*$', "Login = $DbUser")
    $t = [regex]::Replace($t, '(?m)^Password\s*=.*$', "Password = $botPass")
    # 30.11: the port of the chosen server into the URL (jdbc:mysql://host[:port]/...) - without it the servers go to 3306.
    $urlLine = [regex]'(?m)^(URL\s*=\s*jdbc:(?:mysql|mariadb)://)([^/:\s]+)(?::(\d+))?(/)'
    if ($urlLine.IsMatch($t)) {
      $t = $urlLine.Replace($t, [System.Text.RegularExpressions.MatchEvaluator]{ param($hit) $hit.Groups[1].Value + $hit.Groups[2].Value + ':' + $DbPort + $hit.Groups[4].Value }, 1)
    } else { Log "WARNING: no URL line in $ini - the database port $DbPort was not written; the server will try 3306 (setup\18_db_port.bat)." }
    [IO.File]::WriteAllText($ini, $t, $Utf8NoBom)
    Log "Updated $ini (password not shown; database port $DbPort)"
  }
  $botPass = $null

  # ---------- 6. Launchers using the portable JDK 27 ----------
  Log "`n== 6. Write launchers =="
  $Jdk = (Get-ChildItem $Tools -Directory -Filter 'jdk-27*' | Select-Object -First 1).FullName
  if (-not $Jdk) { throw "JDK 27 not found in tools" }
  $RunDir = Join-Path $Root 'run'
  New-Item -ItemType Directory -Force -Path $RunDir | Out-Null
  foreach ($srv in @(@{n='login'; jar='LoginServer.jar'; title='L2 Login Server'}, @{n='game'; jar='GameServer.jar'; title='L2 Game Server'})) {
    $bat = @"
@echo off
title $($srv.title)
cd /d "%~dp0..\server\$($srv.n)"
set /p JAVA_OPTS=<java.cfg
:start
"$Jdk\bin\java.exe" %JAVA_OPTS% -jar ..\libs\$($srv.jar)
if %ERRORLEVEL%==2 goto start
echo.
echo Server stopped with exit code %ERRORLEVEL%. Logs: %CD%\log
pause
"@
    [IO.File]::WriteAllText((Join-Path $RunDir "$($srv.n).bat"), $bat.Replace("`n", "`r`n").Replace("`r`r", "`r"), [Text.Encoding]::ASCII)
  }
  # 30.11: the language models first, when they are installed (llm\start_llm.bat skips a model that already runs) - the launcher
  # written here before started only Login and Game, and a fresh install had silent bots until the models were started by hand.
  $all = "@echo off`r`nif exist `"%~dp0llm\start_llm.bat`" if exist `"%~dp0llm\bin\llama-server.exe`" start `"L2 LLM launcher`" `"%~dp0llm\start_llm.bat`"`r`nstart `"`" `"%~dp0run\login.bat`"`r`ntimeout /t 5 >nul`r`nstart `"`" `"%~dp0run\game.bat`"`r`n"
  [IO.File]::WriteAllText((Join-Path $Root 'start_server.bat'), $all, [Text.Encoding]::ASCII)
  Log "Launchers: start_server.bat, run\login.bat, run\game.bat (JDK: $Jdk)"

  Log "`nSETUP 02 FINISHED"
} catch {
  Log "`nSETUP 02 FAILED: $($_.Exception.Message)"
} finally {
  foreach ($f in $tmpFiles) { Remove-Item $f -Force -ErrorAction SilentlyContinue }
}
