# Step 06: install geodata for L2J Mobius CT_0 Interlude.
# Mobius GeoEngine loads files named "X_Y.l2j" (L2J format) for regions X=16..26, Y=10..25 from server\game\data\geodata\.
# Put the downloaded geodata (zip/7z already unpacked, or a .zip) into L2_Bot_Build\geodata_src\ and run this script.
# It detects the format; L2J files are copied. 02.12 (quiz): no L2J files - the step fails; L2D files - the reason names
# setup\06b_convert_l2d.bat (it converts them and runs this step), other formats - the counts above the end line.
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Src     = Join-Path $Root 'geodata_src'
$Dst     = Join-Path $Root 'server\game\data\geodata'
$LogFile = Join-Path $PSScriptRoot 'logs\06_geodata.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "06_geodata $(Get-Date)" -Encoding UTF8
try {
  if (-not (Test-Path $Src)) { New-Item -ItemType Directory -Path $Src | Out-Null; throw "Created $Src - put the geodata there and run again." }

  # 1. Unpack any .zip found in geodata_src
  foreach ($z in Get-ChildItem $Src -Filter *.zip -File) {
    $to = Join-Path $Src ($z.BaseName)
    if (-not (Test-Path $to)) { Log "Unpacking $($z.Name)..."; Expand-Archive $z.FullName -DestinationPath $to -Force }
  }
  $archives = Get-ChildItem $Src -Recurse -File | Where-Object { $_.Extension -in '.7z', '.rar' }
  if ($archives) { Log "NOTE: unpack these manually first (7-Zip/WinRAR): $($archives.Name -join ', ')" }

  # 2. Detect formats
  $all = Get-ChildItem $Src -Recurse -File
  $l2j  = $all | Where-Object { $_.Name -match '^\d{2}_\d{2}\.l2j$' }
  $l2d  = $all | Where-Object { $_.Name -match '^\d{2}_\d{2}\.l2d$' }
  $conv = $all | Where-Object { $_.Name -match '^\d{2}_\d{2}_conv\.dat$' }
  $path = $all | Where-Object { $_.Name -match '^\d{2}_\d{2}_path\.dat$|\.pn$' }
  Log "`n== Formats found in geodata_src =="
  Log "L2J  (X_Y.l2j)       : $($l2j.Count)"
  Log "L2D  (X_Y.l2d)       : $($l2d.Count)"
  Log "L2OFF (X_Y_conv.dat) : $($conv.Count)"
  Log "pathnode files       : $($path.Count)"
  $ext = $all | Group-Object Extension | Sort-Object Count -Descending | Select-Object -First 8 | ForEach-Object { "$($_.Name)=$($_.Count)" }
  Log "All extensions       : $($ext -join ', ')"
  $sample = $all | Select-Object -First 5 | ForEach-Object { "$($_.Name) ($([math]::Round($_.Length/1KB)) KB)" }
  Log "Sample files         : $($sample -join '; ')"

  # 3. Install L2J files (only regions Mobius loads: X 16..26, Y 10..25)
  if ($l2j.Count -gt 0) {
    New-Item -ItemType Directory -Force -Path $Dst | Out-Null
    $copied = 0; $skipped = 0
    foreach ($f in $l2j) {
      $m = [regex]::Match($f.Name, '^(\d{2})_(\d{2})\.l2j$'); $x = [int]$m.Groups[1].Value; $y = [int]$m.Groups[2].Value
      if ($x -ge 16 -and $x -le 26 -and $y -ge 10 -and $y -le 25) { Copy-Item $f.FullName -Destination $Dst -Force; $copied++ } else { $skipped++ }
    }
    Log "`nCopied $copied .l2j files to $Dst (skipped outside range: $skipped)."
    Log "Restart the server (close both windows, run start_server.bat) - log must show 'GeoEngine: Loaded N regions'."
  } elseif ($l2d.Count -gt 0) {
    throw "no L2J geodata (X_Y.l2j) in $Src, nothing installed; found $($l2d.Count) L2D file(s) (X_Y.l2d) - run setup\06b_convert_l2d.bat, it converts them to L2J and installs them"
  } else {
    throw "no L2J geodata (X_Y.l2j) in $Src, nothing installed; found: L2OFF $($conv.Count), pathnode $($path.Count), files in all $($all.Count) (the formats are listed above) - Mobius needs X_Y.l2j files"
  }
  Log "`nSETUP 06 FINISHED"
} catch {
  Log "`nSETUP 06 FAILED: $($_.Exception.Message)"
  exit 1
}
