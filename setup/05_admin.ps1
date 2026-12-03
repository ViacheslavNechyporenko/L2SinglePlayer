# Step 05: give a character admin rights (accesslevel 100 = "Master" in server\game\config\AccessLevels.xml).
# DB credentials are read locally from server\game\config\Database.ini and never printed.
# The character must be OFFLINE (log out to character select or close the client) - the level is loaded on login.
# 01.12: the client (mariadb.exe / mysql.exe) is found by setup\19_find_mariadb, not taken from "C:\Program Files\MariaDB 12.0";
# the host and the port are those of the URL line of Database.ini - the database the game server itself uses (3307 when 3306
# was taken at the install). By hand: 05_admin.bat -MariaDbDir "C:\...\MariaDB".
param([string]$MariaDbDir = '')
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Ini     = Join-Path $Root 'server\game\config\Database.ini'
$Mysql   = $null   # the client of an installed server - found below
$LogFile = Join-Path $PSScriptRoot 'logs\05_admin.log'
. (Join-Path $PSScriptRoot '19_find_mariadb.ps1')
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
# The URL line of Database.ini (URL = jdbc:mysql://host[:port]/database...): host, port (3306 when not written), database; $null without
# that line. Only the line itself, as steps 02, 18 and the wizard read it: 01.12 a jdbc address without a port above it (a comment)
# sent this step to another server on 3306 while the game server used 3307 ("Access denied for user 'l2bot'").
function Get-L2DbUrl {
  param([string]$Text)
  $found = [regex]::Match($Text, '(?m)^URL\s*=\s*jdbc:(?:mysql|mariadb)://([^/:\s]+)(?::(\d+))?/([A-Za-z0-9_]+)')
  if (-not $found.Success) { return $null }
  $portNumber = 3306
  if ($found.Groups[2].Success) { $portNumber = [int]$found.Groups[2].Value }
  return [pscustomobject]@{ Server = $found.Groups[1].Value; Port = $portNumber; Database = $found.Groups[3].Value }
}
Set-Content -Path $LogFile -Value "05_admin $(Get-Date)" -Encoding UTF8
$tmp = @()
try {
  if (-not (Test-Path -LiteralPath $Ini)) { throw "No $Ini - the server is not unpacked yet: run 02_database.bat first." }
  $t = [IO.File]::ReadAllText($Ini)
  $user = ([regex]::Match($t, '(?m)^Login\s*=\s*(.*?)\s*$')).Groups[1].Value
  $pass = ([regex]::Match($t, '(?m)^Password\s*=\s*(.*?)\s*$')).Groups[1].Value
  $url  = Get-L2DbUrl -Text $t
  if (-not $url) { throw "No line 'URL = jdbc:mysql://host[:port]/database' in $Ini." }
  $dbHost = $url.Server
  $dbPort = $url.Port
  $db     = $url.Database
  Log "DB: $db at ${dbHost}:$dbPort, user: $user (password not shown)"
  if ($MariaDbDir) {
    $Mysql = @('mariadb.exe', 'mysql.exe') | ForEach-Object { Join-Path (Join-Path $MariaDbDir 'bin') $_ } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $Mysql) { throw "No bin\mariadb.exe or bin\mysql.exe in $MariaDbDir" }
    Log "Client given by hand: $Mysql"
  } else {
    # The install that listens on the port of the URL; none such - the recommended one (any client speaks to any server).
    $dbList = @(Get-L2MariaDb | Where-Object { $_.Client })
    if ($dbList.Count -eq 0) { throw "mysql.exe not found: no MariaDB / MySQL on this PC (see 19_find_mariadb.bat), or give the folder: 05_admin.bat -MariaDbDir `"C:\path\to\MariaDB`"" }
    $dbPick = $dbList | Where-Object { $_.Port -eq $dbPort } | Select-Object -First 1
    if (-not $dbPick) { $dbPick = $dbList | Where-Object { $_.Recommended } | Select-Object -First 1 }
    if (-not $dbPick) { $dbPick = $dbList[0] }
    $Mysql = $dbPick.Client
    Log "Client: $Mysql ($($dbPick.Product) $($dbPick.Version))"
  }
  $cnf = Join-Path $env:TEMP ("l2cnf_" + [guid]::NewGuid().ToString('N') + '.cnf'); $tmp += $cnf
  [IO.File]::WriteAllText($cnf, "[client]`r`nuser=$user`r`npassword=`"$pass`"`r`n", $Utf8NoBom)
  $pass = $null
  function Q($sql) {
    $f = Join-Path $env:TEMP ("l2q_" + [guid]::NewGuid().ToString('N') + '.sql'); $script:tmp += $f
    [IO.File]::WriteAllText($f, $sql, $Utf8NoBom)
    $o = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --host=$dbHost --port=$dbPort --default-character-set=utf8mb4 -N -B $db < `"$f`" 2>&1"
    $script:rc = $LASTEXITCODE; return $o
  }
  $roster = @(Q "SELECT char_name, account_name, level, accesslevel, online FROM characters ORDER BY lastAccess DESC;")
  if ($rc -ne 0) { throw "Cannot read the database $db at ${dbHost}:$dbPort - $($roster -join ' ')" }
  Log "`nCharacters in DB (name | account | level | accesslevel | online):"
  $roster | ForEach-Object { Log "  $_" }
  $name = Read-Host "`nCharacter name to make ADMIN"
  if ($name -notmatch '^[A-Za-z0-9]{1,35}$') { throw "Invalid character name: letters and digits only." }
  $online = Q "SELECT online FROM characters WHERE char_name='$name';"
  if (-not $online) { throw "Character '$name' not found." }
  if ("$online".Trim() -eq '1') { throw "Character '$name' is ONLINE. Log out to character select (or close the client) and run again." }
  Q "UPDATE characters SET accesslevel=100 WHERE char_name='$name';" | Out-Null
  if ($rc -ne 0) { throw "UPDATE failed." }
  Log ("Now: " + (Q "SELECT char_name, accesslevel FROM characters WHERE char_name='$name';"))
  Log "`nSETUP 05 FINISHED - log in with '$name' and type //admin in chat."
} catch {
  Log "`nSETUP 05 FAILED: $($_.Exception.Message)"
  exit 1
} finally {
  foreach ($f in $tmp) { Remove-Item $f -Force -ErrorAction SilentlyContinue }
}
