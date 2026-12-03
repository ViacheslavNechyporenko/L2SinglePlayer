# Step 03: point an original (unmodified) Interlude client at the local server.
# Original NA/EU Interlude clients log in to "l2authd.lineage2.com". We map that name to 127.0.0.1 in the
# Windows hosts file, so no client files need patching. Needs admin rights (Windows will ask once).
# Run with -Remove to undo (removes only the lines this script added).
param([switch]$Remove)
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Client  = Join-Path $Root 'client'
$LogFile = Join-Path $PSScriptRoot 'logs\03_client.log'
$Hosts   = "$env:SystemRoot\System32\drivers\etc\hosts"
$Marker  = '# L2_Bot_Build local server'
$Names   = @('l2authd.lineage2.com', 'l2testauthd.lineage2.com')
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "03_client $(Get-Date)" -Encoding UTF8

# Rewrites a hosts file: drops the lines with $marker, and (unless $removeOnly) adds "127.0.0.1 <name> <marker>" for every name.
# 01.12: read and written as bytes through .NET, not Get-Content / Set-Content - on a second PC Set-Content ended in "Stream was
# not readable" while running as administrator, and the same step passed on the next run (the file was held for a moment). The
# bytes of every other line stay as they were (Latin-1 keeps any byte), a copy goes to $backupDir before the write, the write is
# tried several times, and a failure names the stage and the kind of the error. Checked by tools\setup_test\HostsFileTest.ps1.
function Update-L2HostsFile {
  param($file, $hostNames, $marker, [bool]$removeOnly, $backupDir)
  $stage = 'read hosts'
  try {
    $latin = [Text.Encoding]::GetEncoding(28591)
    $bytes = [IO.File]::ReadAllBytes($file)
    $skip = if (($bytes.Length -ge 3) -and ($bytes[0] -eq 0xEF) -and ($bytes[1] -eq 0xBB) -and ($bytes[2] -eq 0xBF)) { 3 } else { 0 }
    $lines = @($latin.GetString($bytes, $skip, $bytes.Length - $skip) -split "`r?`n")
    $kept  = @($lines | Where-Object { $_ -notmatch [regex]::Escape($marker) })
    while (($kept.Count -gt 0) -and ($kept[$kept.Count - 1].Trim() -eq '')) { $kept = @($kept | Select-Object -First ($kept.Count - 1)) }
    $final = if ($removeOnly) { $kept } else { $kept + @($hostNames | ForEach-Object { "127.0.0.1 $_ $marker" }) }
    $stage = 'copy hosts to the logs folder'
    $backup = Join-Path $backupDir ("hosts_before_" + (Get-Date -Format 'yyyyMMdd_HHmmss') + '.txt')
    [IO.File]::WriteAllBytes($backup, $bytes)
    Log "hosts: $($lines.Count) line(s); copy of the file as it was: $backup"
    $stage = 'write hosts'
    $out = $latin.GetBytes((($final -join "`r`n") + "`r`n"))
    $written = $false
    for ($attempt = 1; ($attempt -le 5) -and (-not $written); $attempt++) {
      try { [IO.File]::WriteAllBytes($file, $out); $written = $true }
      catch {
        if ($attempt -eq 5) { throw }
        Log "hosts is busy (attempt $attempt of 5: $($_.Exception.GetBaseException().GetType().Name)) - waiting a second."
        Start-Sleep -Seconds 1
      }
    }
  } catch {
    $cause = $_.Exception.GetBaseException()
    throw "hosts file, stage '$stage': $($cause.GetType().Name) - $($cause.Message)"
  }
}

try {
  # 1. Client check
  Log "`n== 1. Client folder =="
  $exe = Join-Path $Client 'system\l2.exe'
  if (Test-Path $exe) {
    Log "Found $exe ($([math]::Round((Get-Item $exe).Length/1MB,1)) MB)"
    $ver = (Get-Item $exe).VersionInfo
    Log "l2.exe version info: $($ver.FileVersion) $($ver.ProductName)"
    $ini = Join-Path $Client 'system\l2.ini'
    if (Test-Path $ini) {
      $head = [Text.Encoding]::Unicode.GetString([IO.File]::ReadAllBytes($ini)[0..27])
      Log "l2.ini header: $head  (Lineage2Ver... = encrypted, otherwise plain text)"
      if ($head -notmatch 'Lineage2Ver') {
        $addr = Select-String -Path $ini -Pattern '^\s*ServerAddr\s*=' | Select-Object -First 1
        Log "Plain-text l2.ini, ServerAddr line: $($addr.Line)"
      }
    }
  } else {
    Log "Client not found: put the Interlude client so that this file exists: $exe"
  }

  # 2. Hosts file
  Log "`n== 2. Hosts file =="
  $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
  Log "Running as administrator: $isAdmin"
  $hf = Get-Item $Hosts -Force
  Log "hosts attributes: $($hf.Attributes)"
  if ($hf.Attributes -band [IO.FileAttributes]::ReadOnly) {
    $hf.Attributes = $hf.Attributes -bxor [IO.FileAttributes]::ReadOnly
    Log "Removed ReadOnly attribute from hosts."
  }
  Update-L2HostsFile $Hosts $Names $Marker ([bool]$Remove) (Join-Path $PSScriptRoot 'logs')
  if ($Remove) { Log "Removed L2_Bot_Build entries from hosts." }
  else { Log "Hosts now maps to 127.0.0.1: $($Names -join ', ')" }
  ipconfig /flushdns | Out-Null
  $r = Resolve-DnsName 'l2authd.lineage2.com' -ErrorAction SilentlyContinue | Select-Object -First 1
  Log "l2authd.lineage2.com resolves to: $($r.IPAddress)"
  Log "`nSETUP 03 FINISHED"
} catch {
  Log "`nSETUP 03 FAILED: $($_.Exception.Message)"
  Log "If it says UnauthorizedAccessException or IOException while 'Running as administrator: True': an antivirus or Windows Security protects the hosts file, or another program holds it. Run the step once more; if it fails again - allow changes to the hosts file in the antivirus, or add by hand (Notepad as administrator, $Hosts) the lines:"
  foreach ($hostName in $Names) { Log "  127.0.0.1 $hostName $Marker" }
  exit 1
}
