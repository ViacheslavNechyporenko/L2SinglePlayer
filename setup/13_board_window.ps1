# Step 13: a bigger Community Board (Alt+B) window in the Interlude client, so the bots' GM panel fits in it.
# The client's own board is 646 x 530 with an HTML area of 633 x 474 (client\system\interface.xdat, window BoardWnd);
# the GM panel needs more. The script changes only numbers inside interface.xdat (the file keeps its length): the size of
# the window, of its dark background (stretched to the new size) and of the HTML area. It also moves the window in
# WindowsInfo.ini to the middle of the game screen (Option.ini GamePlayViewportX/Y), so the bigger window fits.
# The original interface.xdat is copied once to client\backups\board\interface.xdat.
# Default 1000 x 760 (HTML area 987 x 704 - life.ini PanelWidth = 950). Other size: 13_board_window.bat -Width 1200 -Height 900.
# Undo: 13_board_window_undo.bat (puts the client's own 646 x 530 back). Close the game first - it reads interface.xdat at start
# and writes WindowsInfo.ini on exit.
param([int]$Width = 1000, [int]$Height = 760, [switch]$Undo)
$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $PSScriptRoot
$Sys     = Join-Path $Root 'client\system'
$Xdat    = Join-Path $Sys 'interface.xdat'
$WinInfo = Join-Path $Sys 'WindowsInfo.ini'
$Option  = Join-Path $Sys 'Option.ini'
$Backup  = Join-Path $Root 'client\backups\board\interface.xdat'
$LogFile = Join-Path $PSScriptRoot 'logs\13_board_window.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "13_board_window $(Get-Date) Width=$Width Height=$Height Undo=$Undo" -Encoding UTF8

# BoardWnd in the Interlude interface.xdat (534 267 bytes). Offsets found by Claude with the field order of the xdat_editor
# schema for Interlude (ct0): DefaultProperty size_absolute_width/height, Texture type/uSize/vSize.
$Len = 534267
# Names that must be at these offsets (length byte, then the text) - otherwise it is another client build and nothing is changed.
$Marks = @(
  @{ Off = 4225; Text = 'BoardWnd' },
  @{ Off = 4775; Text = 'texBackBottom' },
  @{ Off = 4909; Text = 'L2UI_CH3.BoardWnd.board_back2' },
  @{ Off = 5225; Text = 'HtmlViewer' }
)
# Field = offset, kind (i = int32, f = float), the client's own value.
$Fields = [ordered]@{
  WinW     = @(4289, 'i', 646)   # the window
  WinH     = @(4293, 'i', 530)
  BackW    = @(4853, 'i', 646)   # texBackBottom - the dark background under the HTML area (y = 48)
  BackH    = @(4857, 'i', 482)
  BackType = @(4940, 'i', 1)     # 1 Normal (the texture 1:1) -> 0 Stretch
  BackUS   = @(4956, 'f', 0)     # the drawn part of the 1024 x 512 texture: 646 x 482
  BackVS   = @(4960, 'f', 0)
  HtmlW    = @(5300, 'i', 633)   # HtmlViewer (x = 8, y = 51)
  HtmlH    = @(5304, 'i', 474)
}

try {
  if (Get-Process -Name 'L2' -ErrorAction SilentlyContinue) { throw 'The game (L2.exe) is running - close it and run this again.' }
  if (-not (Test-Path $Xdat)) { throw "No $Xdat" }
  $b = [IO.File]::ReadAllBytes($Xdat)
  if ($b.Length -ne $Len) { throw "interface.xdat is $($b.Length) bytes, expected $Len - another client build, nothing changed." }
  foreach ($m in $Marks) {
    $n = [int]$b[$m.Off]
    $t = [Text.Encoding]::ASCII.GetString($b, $m.Off + 1, [Math]::Max(0, $n - 1))
    if (($n -ne ($m.Text.Length + 1)) -or ($t -ne $m.Text)) { throw "interface.xdat: no '$($m.Text)' at $($m.Off) - another client build, nothing changed." }
  }
  $now = @{}
  foreach ($k in $Fields.Keys) {
    $fd = $Fields[$k]
    if ($fd[1] -eq 'i') { $now[$k] = [BitConverter]::ToInt32($b, $fd[0]) } else { $now[$k] = [double][BitConverter]::ToSingle($b, $fd[0]) }
  }
  $own = $true
  foreach ($k in $Fields.Keys) { if ($now[$k] -ne $Fields[$k][2]) { $own = $false } }
  $ours = ($now['BackType'] -eq 0) -and ($now['BackUS'] -eq 646) -and ($now['BackVS'] -eq 482) -and ($now['BackW'] -eq $now['WinW']) -and ($now['BackH'] -eq ($now['WinH'] - 48)) -and ($now['HtmlW'] -eq ($now['WinW'] - 13)) -and ($now['HtmlH'] -eq ($now['WinH'] - 56))
  $state = if ($own) { "the client's own" } elseif ($ours) { 'changed by this script' } else { 'UNKNOWN' }
  Log "Now: window $($now['WinW']) x $($now['WinH']), HTML area $($now['HtmlW']) x $($now['HtmlH']) ($state)"
  if ((-not $own) -and (-not $ours)) { throw 'interface.xdat has other BoardWnd numbers (another interface mod?) - nothing changed.' }

  # The game screen (windowed or full screen) - the window must fit it.
  $vx = 1024; $vy = 768
  if (Test-Path $Option) {
    foreach ($line in Get-Content $Option) {
      if ($line -match '^\s*GamePlayViewportX\s*=\s*(\d+)') { $vx = [int]$Matches[1] }
      if ($line -match '^\s*GamePlayViewportY\s*=\s*(\d+)') { $vy = [int]$Matches[1] }
    }
  }
  Log "Game screen (Option.ini): $vx x $vy"
  if ($Undo) {
    $w = 646; $h = 530
  } else {
    $w = [Math]::Max(646, [Math]::Min($Width, $vx - 20))
    $h = [Math]::Max(530, [Math]::Min($Height, $vy - 40))
  }

  if ($own -and (-not $Undo) -and (-not (Test-Path $Backup))) {
    New-Item -ItemType Directory -Force -Path (Split-Path $Backup) | Out-Null
    Copy-Item $Xdat $Backup
    Log "Copied the original interface.xdat to $Backup"
  }

  $new = [ordered]@{ WinW = $w; WinH = $h; BackW = $w; BackH = ($h - 48); BackType = 0; BackUS = 646; BackVS = 482; HtmlW = ($w - 13); HtmlH = ($h - 56) }
  if ($Undo) { $new['BackType'] = 1; $new['BackUS'] = 0; $new['BackVS'] = 0 }
  foreach ($k in $new.Keys) {
    $fd = $Fields[$k]
    if ($fd[1] -eq 'i') { $bytes = [BitConverter]::GetBytes([int]$new[$k]) } else { $bytes = [BitConverter]::GetBytes([single]$new[$k]) }
    [Array]::Copy($bytes, 0, $b, $fd[0], 4)
  }
  [IO.File]::WriteAllBytes($Xdat, $b)
  $c = [IO.File]::ReadAllBytes($Xdat)
  if (($c.Length -ne $Len) -or ([BitConverter]::ToInt32($c, $Fields['HtmlW'][0]) -ne $new['HtmlW']) -or ([BitConverter]::ToInt32($c, $Fields['WinH'][0]) -ne $h)) { throw 'interface.xdat did not save - restore it from client\backups\board.' }
  Log "interface.xdat: window $w x $h, background $w x $($h - 48) ($(if ($Undo) { 'Normal' } else { 'Stretch' })), HTML area $($w - 13) x $($h - 56)"

  # WindowsInfo.ini: [BoardWnd] posX / posY - the middle of the game screen.
  $px = [Math]::Max(0, [int][Math]::Floor(($vx - $w) / 2))
  $py = [Math]::Max(0, [int][Math]::Floor(($vy - $h) / 2))
  $out = New-Object System.Collections.Generic.List[string]
  $in = $false; $found = $false; $doneX = $false; $doneY = $false
  # Latin-1 (code page 28591) is one letter for one byte in both directions: the file of the player may have any bytes in it.
  $latin = [Text.Encoding]::GetEncoding(28591)
  $winText = if ([IO.File]::Exists($WinInfo)) { $latin.GetString([IO.File]::ReadAllBytes($WinInfo)) } else { '' }
  if ($winText) {
    foreach ($line in (($winText -replace '\r?\n\z', '') -split '\r?\n')) {
      if ($line -match '^\s*\[(.+)\]\s*$') {
        if ($in) {
          if (-not $doneX) { $out.Add("posX=$px") }
          if (-not $doneY) { $out.Add("posY=$py") }
        }
        $in = ($Matches[1] -eq 'BoardWnd')
        if ($in) { $found = $true }
      } elseif ($in -and ($line -match '^\s*posX\s*=')) {
        $out.Add("posX=$px"); $doneX = $true; continue
      } elseif ($in -and ($line -match '^\s*posY\s*=')) {
        $out.Add("posY=$py"); $doneY = $true; continue
      }
      $out.Add($line)
    }
    if ($in) {
      if (-not $doneX) { $out.Add("posX=$px") }
      if (-not $doneY) { $out.Add("posY=$py") }
    }
  }
  if (-not $found) { $out.Add(''); $out.Add('[BoardWnd]'); $out.Add("posX=$px"); $out.Add("posY=$py") }
  [IO.File]::WriteAllBytes($WinInfo, $latin.GetBytes(($out -join "`r`n") + "`r`n"))
  Log "WindowsInfo.ini: [BoardWnd] posX=$px posY=$py"
  if ($Undo) {
    Log "`nSETUP 13 FINISHED (undo): the client's own board again. Set life.ini PanelWidth = 620 (or the Narrow button of the panel)."
  } else {
    Log "`nSETUP 13 FINISHED: start the game, Alt+B. The panel width is life.ini PanelWidth (950 for this board)."
  }
} catch {
  Log "`nSETUP 13 FAILED: $($_.Exception.Message)"
  exit 1
}
