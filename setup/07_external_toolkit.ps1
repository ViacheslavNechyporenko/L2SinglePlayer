# Step 07: clone third-party "l2j-interlude-toolkit" (GPLv3, github.com/elberacasa/l2j-interlude-toolkit) for reference/testing.
# Only tools\ (headless Python client, geodata editor), README and a few reference Java files are checked out (sparse).
# Its server part (older Mobius, Java 21, L2D geodata) is NOT used. Nothing is installed, nothing is executed.
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Dst     = Join-Path $Root 'external\l2j-interlude-toolkit'
$LogFile = Join-Path $PSScriptRoot 'logs\07_external_toolkit.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
function Run($c) { $o = cmd /c "$c 2>&1"; $script:rc = $LASTEXITCODE; $o | ForEach-Object { Log "  $_" } }
Set-Content -Path $LogFile -Value "07_external_toolkit $(Get-Date)" -Encoding UTF8
try {
  New-Item -ItemType Directory -Force -Path (Split-Path $Dst) | Out-Null
  if (-not (Test-Path (Join-Path $Dst '.git'))) {
    Log "Cloning (sparse)..."
    Run "git clone --depth 1 --filter=blob:none --sparse https://github.com/elberacasa/l2j-interlude-toolkit.git `"$Dst`""
    if ($rc -ne 0) { throw "git clone failed ($rc)" }
  }
  Push-Location $Dst
  Run "git sparse-checkout set --no-cone /README.md /tools/ /java/org/l2jmobius/gameserver/handler/admincommandhandlers/AdminTerrainScan.java /java/org/l2jmobius/gameserver/handler/admincommandhandlers/AdminGeoExport.java"
  Run "git config --local user.name L2SinglePlayer"
  Run "git config --local user.email l2singleplayer@users.noreply.github.com"
  Log ("Commit: " + (cmd /c "git log -1 --format=%h_%cd --date=short"))
  Pop-Location
  Log "`nFiles:"
  Get-ChildItem $Dst -Recurse -File | Where-Object { $_.FullName -notmatch '\\.git\\' } | ForEach-Object { Log ("  " + $_.FullName.Substring($Dst.Length + 1)) }

  Log "`nPython check (needed later for the headless client; nothing is installed now):"
  foreach ($c in 'py -3 --version', 'python --version') { Log ("  $c -> " + ((cmd /c "$c 2>&1") -join ' ')) }
  Log "`nSETUP 07 FINISHED"
} catch {
  Log "`nSETUP 07 FAILED: $($_.Exception.Message)"
  exit 1
}
