# Step 15 (Core 27.11d, user 27.11: "for the siege tests the Warsmith's siege machines cast 30 seconds, not 5 minutes - we change it back later"):
#  the cast of Summon Siege Golem (skill 13) and Summon Wild Hog Cannon (skill 299) - 30 s instead of 300 s, for everybody (bots and players).
#  1. backs up server\game\data\stats\skills\00000-00099.xml and 00200-00299.xml to server\backup\siege_fast_cast (once - the originals);
#  2. in the two skills only: <hitTime>300000</hitTime> -> <hitTime>30000</hitTime>.
#  -Undo: puts both files back from the backup and deletes it.
#  The server reads skills at start: run this with the server stopped (or restart it after).
param([switch]$Undo)
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Skills  = Join-Path $Root 'server\game\data\stats\skills'
$Backup  = Join-Path $Root 'server\backup\siege_fast_cast'
$LogFile = Join-Path $PSScriptRoot 'logs\15_siege_fast_cast.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "15_siege_fast_cast $(Get-Date) Undo=$Undo" -Encoding UTF8
$targets = @(@{ File = '00000-00099.xml'; Id = '13' }, @{ File = '00200-00299.xml'; Id = '299' })
try {
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar' }
  if ($running) { Log "WARNING: the Game server is running - the new cast time works after its restart." }

  if ($Undo) {
    if (-not (Test-Path $Backup)) { Log "No backup in $Backup - nothing to put back."; Log "`nSETUP 15 UNDO FINISHED - nothing to put back."; return }
    foreach ($t in $targets) {
      $b = Join-Path $Backup $t.File
      if (Test-Path $b) { Copy-Item $b (Join-Path $Skills $t.File) -Force; Log "  restored $($t.File)" } else { Log "  no backup of $($t.File)" }
    }
    Remove-Item $Backup -Recurse -Force
    Log "Done: the siege machines cast 5 minutes again."
    Log "`nSETUP 15 UNDO FINISHED - start the server."
    return
  }

  # 1. Backup (only the first time - a second run keeps the originals)
  New-Item -ItemType Directory -Force -Path $Backup | Out-Null
  foreach ($t in $targets) {
    $f = Join-Path $Skills $t.File
    if (-not (Test-Path $f)) { throw "Not found: $f" }
    $b = Join-Path $Backup $t.File
    if (Test-Path $b) { Log "  backup kept: $b" } else { Copy-Item $f $b; Log "  backup: $b" }
  }

  # 2. The cast time inside the one skill block of each file
  foreach ($t in $targets) {
    $f = Join-Path $Skills $t.File
    $c = [IO.File]::ReadAllText($f)
    $rx = [regex]::new('(<skill id="' + $t.Id + '" [^>]*>)(.*?)(</skill>)', [System.Text.RegularExpressions.RegexOptions]::Singleline)
    $m = $rx.Match($c)
    if (-not $m.Success) { throw "skill $($t.Id) not found in $($t.File) - tell Claude." }
    $body = $m.Groups[2].Value
    if ($body -match '<hitTime>30000</hitTime>') { Log "  skill $($t.Id): already 30 s"; continue }
    if ($body -notmatch '<hitTime>300000</hitTime>') { throw "skill $($t.Id): <hitTime>300000</hitTime> not found (Mobius changed?) - tell Claude." }
    $body2 = $body.Replace('<hitTime>300000</hitTime>', '<hitTime>30000</hitTime>')
    $c2 = $c.Substring(0, $m.Groups[2].Index) + $body2 + $c.Substring($m.Groups[2].Index + $m.Groups[2].Length)
    [IO.File]::WriteAllText($f, $c2, $Utf8NoBom)
    Log "  skill $($t.Id) ($($t.File)): cast 300 s -> 30 s"
  }
  Log ""
  Log "Done. Start the server: the Warsmith's Siege Golem / Wild Hog Cannon cast 30 s."
  Log "After the tests: stop the server, setup\15_siege_fast_cast_undo.bat."
  Log "`nSETUP 15 FINISHED - start the server."
}
catch {
  Log "ERROR: $($_.Exception.Message)"
  # 02.12 (quiz): the end line the wizard reads, after the old ERROR line.
  if ($Undo) { Log "`nSETUP 15 UNDO FAILED: $($_.Exception.Message)" } else { Log "`nSETUP 15 FAILED: $($_.Exception.Message)" }
  exit 1
}
