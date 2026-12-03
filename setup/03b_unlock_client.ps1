# Step 03b: release files locked in client\ (leftover game processes and the GameGuard driver npkcrypt).
# Stops processes started from client\ and STOPS (does not delete) GameGuard-related services. Read the log.
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Client  = (Join-Path $Root 'client').ToLower()
$LogFile = Join-Path $PSScriptRoot 'logs\03b_unlock_client.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "03b_unlock_client $(Get-Date)" -Encoding UTF8

Log "`n== 1. Processes started from client\ or GameGuard =="
$procs = Get-CimInstance Win32_Process | Where-Object {
  ($_.ExecutablePath -and $_.ExecutablePath.ToLower().StartsWith($Client)) -or ($_.Name -match '^(l2|lineageii|gamemon|gameguard|npgamemon|npggnt)')
}
if (-not $procs) { Log "None found." }
foreach ($p in $procs) {
  Log "Stopping $($p.Name) (pid $($p.ProcessId)) $($p.ExecutablePath)"
  Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
}

Log "`n== 2. GameGuard drivers/services =="
$svcs = Get-CimInstance Win32_SystemDriver | Where-Object { $_.Name -match 'npkcrypt|npkcusb|npptnt|gameguard|dump_wmimmc' -or ($_.PathName -and $_.PathName.ToLower().Contains($Client)) }
if (-not $svcs) { Log "None found." }
foreach ($s in $svcs) {
  Log "Driver $($s.Name): state=$($s.State), start=$($s.StartMode), path=$($s.PathName)"
  if ($s.State -eq 'Running') {
    $o = cmd /c "sc stop $($s.Name) 2>&1"
    Log "  sc stop -> $($o -join ' ')"
  }
}

Log "`n== 3. Test: can client\system be renamed? =="
$sys = Join-Path $Root 'client\system'
$bak = Join-Path $Root 'client\system_orig'
if (Test-Path $bak) { Log "client\system_orig already exists - rename skipped. Move it away first." }
else {
  try { Rename-Item $sys 'system_orig' -ErrorAction Stop; Log "OK: client\system renamed to client\system_orig. Put the NoGG system into client\system." }
  catch {
    Log "Still locked: $($_.Exception.Message)`nReboot Windows, then rename client\system BEFORE starting the client."
    Log "`nSETUP 03b FAILED: client\system is still locked - reboot Windows, then run this step again."
    exit 1
  }
}
Log "`nSETUP 03b FINISHED"
