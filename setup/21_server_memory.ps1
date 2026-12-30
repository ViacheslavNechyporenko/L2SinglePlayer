# Step 21: how much memory the Game server may use (the Java heap limit -Xmx in server\game\java.cfg).
# The server comes with 4 GB. 30.11: with 231 bots it ran out ("OutOfMemoryError: Java heap space" in log\error0.log - first in
# the bots' path search, then in saving characters); the author ran up to 138 bots on 4 GB.
# A rough guide (an estimate from those two runs, not a measurement): about 1.5 GB for the world and geodata, then ~60 bots a GB -
#   4 GB ~ 150 bots, 6 GB ~ 270, 8 GB ~ 390, 12 GB ~ 630, 16 GB ~ 870. The memory is taken from the PC's RAM only as it is needed.
#  - changes only the -Xmx value of server\game\java.cfg; the line from before the first run is kept in
#    server\backup\server_memory\java_cfg_before.txt;
#  - refuses to run while the Game server is running (it reads java.cfg only at start);
#  - -Gb N (default 12, from 2 up to the PC's RAM minus 8 GB for Windows, the models and the client); -Undo puts the old line back.
param([int]$Gb = 12, [switch]$Undo)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Cfg     = Join-Path $Root 'server\game\java.cfg'
$State   = Join-Path $Root 'server\backup\server_memory\java_cfg_before.txt'
$LogFile = Join-Path $PSScriptRoot 'logs\21_server_memory.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
New-Item -ItemType Directory -Force -Path (Split-Path $LogFile) | Out-Null
Set-Content -Path $LogFile -Value "21_server_memory $(Get-Date)" -Encoding UTF8
try {
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar' }
  if ($running) { throw "The Game server is running (java pid $($running.ProcessId -join ', ')). Close its window and run again." }
  if (-not (Test-Path $Cfg)) { throw "Not found: $Cfg (run setup\02_database.bat first)" }
  $line = ([IO.File]::ReadAllText($Cfg)).Trim()
  if ($line -notmatch '-Xmx(\d+)([gGmM])') { throw "No -Xmx value in $Cfg - nothing was changed. Tell Claude." }
  $now = "$($Matches[1])$($Matches[2].ToLower())"

  if ($Undo) {
    if (-not (Test-Path $State)) { throw "Nothing to undo: $State is missing (step 21 was not run, or was undone already)." }
    $old = ([IO.File]::ReadAllText($State)).Trim()
    [IO.File]::WriteAllText($Cfg, $old, [Text.Encoding]::ASCII)
    Remove-Item $State -Force
    Log "`njava.cfg is back as it was before step 21 (the limit was $now)."
    Log "`nSETUP 21 UNDO FINISHED - start the server."
    return
  }

  $ram = [math]::Floor((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB)
  $max = [math]::Max(2, $ram - 8)
  if (($Gb -lt 2) -or ($Gb -gt $max)) { throw "-Gb $Gb is out of range: this PC has $ram GB of RAM, the Game server may get 2..$max GB." }
  if (-not (Test-Path $State)) {
    New-Item -ItemType Directory -Force -Path (Split-Path $State) | Out-Null
    [IO.File]::WriteAllText($State, $line, [Text.Encoding]::ASCII)
    Log "The line from before saved to $State"
  }
  $changed = [regex]::Replace($line, '-Xmx\d+[gGmM]', "-Xmx${Gb}g")
  [IO.File]::WriteAllText($Cfg, $changed, [Text.Encoding]::ASCII)
  $bots = [math]::Max(0, [int](($Gb - 1.5) * 60))
  Log "`nGame server memory limit: $now -> ${Gb}g (this PC: $ram GB of RAM)."
  Log "By the rough guide that is about $bots bots (an estimate from two runs: 138 bots worked on 4 GB, 231 did not)."
  Log "`nSETUP 21 FINISHED - start the server (start_server.bat)."
} catch {
  Log "`nSETUP 21 FAILED: $($_.Exception.Message)"
  exit 1
}
