# Step 12 (R5-K): quest walkthroughs from l2db.ru -> kb\l2db_quests.json (the bots read them as help: «прохождение (l2db.ru)»).
#  - runs kb\tools\l2db_import.py with Python 3 of this PC (py -3, python or the user's .venv); only the standard library;
#  - polite: one page every 2 s; pages are cached in kb\source\l2db\quests, so a re-run downloads only what is missing
#    (Ctrl+C is safe - run again to continue); ~343 quests = about 12 minutes the first time;
#  - after it: setup\09_build_bots.bat copies kb\*.json to the server (or copy kb\l2db_quests.json to server\game\data\aibots\kb).
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$LogFile = Join-Path $PSScriptRoot 'logs\12_l2db_import.log'
New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'logs') | Out-Null
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "12_l2db_import $(Get-Date)" -Encoding UTF8
try {
  $py = $null
  foreach ($cand in @('py -3', 'python', (Join-Path $env:USERPROFILE '.venv\Scripts\python.exe'))) {
    $exe = $cand.Split(' ')[0]
    if ((Get-Command $exe -ErrorAction SilentlyContinue) -or (Test-Path $exe)) {
      $ver = & cmd /c "$cand --version 2>&1"
      if ($ver -match 'Python 3') { $py = $cand; break }
    }
  }
  if (-not $py) { throw "Python 3 not found (py / python / %USERPROFILE%\.venv). Install Python 3 and run again." }
  Log "Python: $py"
  $script = Join-Path $Root 'kb\tools\l2db_import.py'
  $kb = Join-Path $Root 'kb'
  $env:PYTHONIOENCODING = 'utf-8'
  $importStart = (Get-Date).AddSeconds(-1)
  & cmd /c "$py `"$script`" --kb `"$kb`" --delay 2 2>&1" | ForEach-Object { Log "  $_" }
  $importCode = $LASTEXITCODE
  if ($importCode -ne 0) { Log "l2db_import.py exit code $importCode - some pages were not downloaded, or the import itself failed (the lines above)." }
  $out = Join-Path $kb 'l2db_quests.json'
  # Review 02.12: only a json this run wrote goes to the server - not the one of an earlier run when the import broke before writing.
  if ((Test-Path $out) -and ((Get-Item -LiteralPath $out).LastWriteTime -ge $importStart)) {
    $dst = Join-Path $Root 'server\game\data\aibots\kb'
    if (Test-Path $dst) { Copy-Item $out $dst -Force; Log "copied to $dst (restart the server or //aibot reload)" }
  }
  # 02.12 (quiz): what was downloaded is copied above, and a partial run is a failed step - its next run fetches only the missing pages.
  if ($importCode -ne 0) { throw "l2db_import.py ended with code $importCode - pages not downloaded (network) or the import failed, see the lines above; run this step again, it fetches only the missing ones" }
  Log "`nSETUP 12 FINISHED"
} catch {
  Log "`nSETUP 12 FAILED: $($_.Exception.Message)"
  exit 1
}
