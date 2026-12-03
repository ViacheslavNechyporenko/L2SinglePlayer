# Step 19: find the MariaDB / MySQL servers installed on this PC. Read-only: changes nothing, asks for no password.
# Why: setup\02_database had the path "C:\Program Files\MariaDB 12.0" written in - any other version or folder ended in
# "mysql.exe not found", and a second server on the PC (port 3306 taken -> the new one goes to 3307) ended in a game server
# that cannot log in. This script lists every server it finds - version, folder, service, port, does the port answer - and
# marks the one to use. Looked at: Windows services (mysqld / mariadbd), the installer's registry keys, Program Files.
#  - run it alone (19_find_mariadb.bat): prints the list, log in logs\19_find_mariadb.log;
#  - dot-source it (. .\19_find_mariadb.ps1): only defines Get-L2MariaDb for other scripts and the setup wizard.
$ErrorActionPreference = 'Continue'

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
# Properties: Product, Version, Major, Dir, Client (mysql.exe / mariadb.exe), Service, State, Ini, Port, Answers, Tested, Recommended, Note.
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
    $version = if ($info.ProductVersion -match '(\d+\.\d+(\.\d+)?)') { $Matches[1] } else { '' }
    $product = if (("$($info.ProductName) $($info.FileDescription) $($entry.Dir)") -match 'MariaDB') { 'MariaDB' } else { 'MySQL' }
    $ini = if ($entry.Ini) { $entry.Ini } else { Join-Path $entry.Dir 'data\my.ini' }
    $portNumber = Get-L2DbPort $ini
    $major = if ($version -match '^(\d+)') { [int]$Matches[1] } else { 0 }
    $list += [pscustomobject]@{
      Product = $product; Version = $version; Major = $major; Dir = $entry.Dir; Client = $client
      Service = $entry.Service; State = $entry.State; Ini = $ini; Port = $portNumber; Answers = (Test-L2DbPort $portNumber)
      Tested = (($product -eq 'MariaDB') -and ($major -eq 12)); Recommended = $false; Note = ''
    }
  }
  foreach ($item in $list) {
    $item.Note = if (-not $item.Client) { 'no mysql.exe / mariadb.exe in bin - cannot be used' }
      elseif (-not $item.Service) { 'no Windows service - start the server by hand, or reinstall with "Install as service"' }
      elseif (-not $item.Answers) { "the service is $($item.State), port $($item.Port) does not answer - start the service" }
      elseif ($item.Tested) { 'the version the project was tested with' }
      elseif ($item.Product -eq 'MariaDB') { 'works by its protocol, but the project was tested with MariaDB 12' }
      else { 'MySQL - not tested with the project' }
  }
  # The one to use: it can be used at all, then answers now, then the tested major, then the newest.
  $usable = @($list | Where-Object { $_.Client } | Sort-Object @{ Expression = { $_.Answers }; Descending = $true }, @{ Expression = { $_.Tested }; Descending = $true }, @{ Expression = { $parts = ($_.Version + '.0.0').Split('.'); ([int]$parts[0] * 1000000) + ([int]$parts[1] * 1000) + [int]$parts[2] }; Descending = $true })
  if ($usable.Count -gt 0) { $usable[0].Recommended = $true }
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
    $ports = @($servers | Where-Object { $_.Answers } | Select-Object -ExpandProperty Port)
    if ($ports.Count -gt 1) { Log "`n  More than one server answers ($($ports -join ', ')): the game server must use the port of the one that holds its database." }
    Log "`nSETUP 19 FINISHED"
  } catch {
    Log "`nSETUP 19 FAILED: $($_.Exception.Message)"
    exit 1
  }
}
