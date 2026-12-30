# Step 26: Russian chat in the game client (type and see Cyrillic).
# Two things block Cyrillic in the NA Interlude client:
#   1. Input: NCEditBox::OnChar in system\nwindow.dll accepts character codes 0x20..0x81 and drops
#      anything above unless the keyboard language is Korean or Thai. The fix - byte-identical to the
#      public RU chat patches - is one instruction: cmp ebx,0x81 -> cmp ebx,0xFFFFFFFF
#      (file offset 0x18FCB: 81 00 00 00 -> FF FF FF FF). Per-field rules still apply
#      (the account-name field stays Latin-only by design).
#   2. Fonts: the English fonts carry no Cyrillic glyphs. The fix points [English] in
#      system\Localization.ini at the Russian font set: texture systextures\l2font-r.utx
#      (L2Font-r.SmallFont-r) plus the glyph tables system\SmallFont-r.gly / LargeFont-r.gly
#      (pure data, kept in tools\client_ru_font\files).
# The step patches nwindow.dll and Localization.ini in place (originals go to client\backups\ru_font)
# and copies the two .gly tables in; a table of the same name that was there and is another file goes to
# client\backups\ru_font first, and the undo puts it back. The l2font-r.utx texture must already sit in systextures
# (it does in this project); if it is missing, the step takes it from client_ru_patch\systextures.
# tools\client_ru_font\gen_ru_font.py and check.py belong to the older bake-glyphs-into-L2Font-e
# approach; they are kept for reference and are no longer called.
# GameGuard is not involved: the system folder is NoGG and the Mobius server never checks client files.
# Run:   26_client_ru.bat            (patch; close the game first)
# Undo:  26_client_ru_undo.bat       (restores nwindow.dll and Localization.ini, removes the .gly tables or puts the client's own back)
# Check: 26_client_ru.bat -Check     (only reads; prints one state line)
# -ClientDir: another client folder (a harness works on a temporary copy).
# -LogFile:   another log file (default setup\logs\26_client_ru.log).
param([switch]$Undo, [switch]$Check, [string]$ClientDir, [string]$LogFile)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
if (-not $ClientDir) { $ClientDir = Join-Path $Root 'client' }
if (-not $LogFile) { $LogFile = Join-Path $PSScriptRoot 'logs\26_client_ru.log' }
$Sys       = Join-Path $ClientDir 'system'
$TexDir    = Join-Path $ClientDir 'systextures'
$BackupDir = Join-Path $ClientDir 'backups\ru_font'
$SrcDir    = Join-Path $Root 'tools\client_ru_font\files'
$NwPath    = Join-Path $Sys 'nwindow.dll'
$IniPath   = Join-Path $Sys 'Localization.ini'
$TexPath   = Join-Path $TexDir 'l2font-r.utx'
$TexSpare  = Join-Path $Root 'client_ru_patch\systextures\l2font-r.utx'
$GlyNames  = @('SmallFont-r.gly', 'LargeFont-r.gly')
# imm32 of "cmp ebx,0x81" inside NCEditBox::OnChar; the two bytes before it are 81 FB (the opcode)
$NwOffset  = 0x18FCB
$NwOpcode  = [byte[]]@(0x81, 0xFB)
$NwStock   = [byte[]]@(0x81, 0x00, 0x00, 0x00)
$NwPatched = [byte[]]@(0xFF, 0xFF, 0xFF, 0xFF)
# Localization.ini [English] lines: stock -> Russian font set (exactly as in the proven RU patch)
$IniPairs = @(
  @{ Old = 'English_Font=L2Font-e.SmallFont-e';  New = 'English_Font=L2Font-r.SmallFont-r' },
  @{ Old = 'English_Glyph=SmallFont-e.gly';      New = 'English_Glyph=SmallFont-r.gly' },
  @{ Old = 'English_Font2=L2Font-e.LargeFont-e'; New = 'English_Font2=L2Font-r.SmallFont-r' },
  @{ Old = 'English_Glyph2=LargeFont-e.gly';     New = 'English_Glyph2=SmallFont-r.gly' }
)
# the running-game check guards the real client only; a harness works on a temporary copy the game never locks
$IsRealClient = ($ClientDir -eq (Join-Path $Root 'client'))

Add-Type -TypeDefinition @"
public static class L2Crc26 {
    public static uint Compute(byte[] data, int length) {
        uint[] t = new uint[256];
        for (uint i = 0; i < 256; i++) {
            uint c = i;
            for (int k = 0; k < 8; k++) { c = ((c & 1) != 0) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1); }
            t[i] = c;
        }
        uint crc = 0xFFFFFFFFu;
        for (int j = 0; j < length; j++) { crc = t[(crc ^ data[j]) & 0xFF] ^ (crc >> 8); }
        return crc ^ 0xFFFFFFFFu;
    }
}
"@

function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }

function Get-L2NwState([string]$path) {
  # stock / patched / unknown, by the imm32 of the OnChar compare
  $fs = [System.IO.File]::OpenRead($path)
  try {
    $buf = New-Object byte[] 6
    $fs.Position = $NwOffset - 2
    [void]$fs.Read($buf, 0, 6)
  } finally { $fs.Close() }
  if ($buf[0] -ne $NwOpcode[0] -or $buf[1] -ne $NwOpcode[1]) { return 'unknown' }
  $imm = $buf[2..5]
  if (-not (Compare-Object $imm $NwStock)) { return 'stock' }
  if (-not (Compare-Object $imm $NwPatched)) { return 'patched' }
  return 'unknown'
}

function Read-L2EncIni([string]$path) {
  # Lineage2Ver111: 28-byte UTF-16 header, body XOR 0xAC (cp1252), 20-byte tail (0, a, b, crc32, 0)
  $data = [System.IO.File]::ReadAllBytes($path)
  if ($data.Length -lt 48) { throw "$path is too short for a Lineage2Ver111 file." }
  $head = [System.Text.Encoding]::Unicode.GetString($data, 0, 28)
  if ($head -ne 'Lineage2Ver111') { throw "$path is not a Lineage2Ver111 file (header '$head')." }
  $n = $data.Length
  $z1  = [System.BitConverter]::ToUInt32($data, $n - 20)
  $a   = [System.BitConverter]::ToUInt32($data, $n - 16)
  $b   = [System.BitConverter]::ToUInt32($data, $n - 12)
  $crc = [System.BitConverter]::ToUInt32($data, $n - 8)
  $z2  = [System.BitConverter]::ToUInt32($data, $n - 4)
  if ($z1 -ne 0 -or $z2 -ne 0) { throw "$path has an unexpected tail." }
  if ([L2Crc26]::Compute($data, $n - 20) -ne $crc) { throw "$path has a wrong CRC in its tail." }
  $body = New-Object byte[] ($n - 48)
  for ($i = 0; $i -lt $body.Length; $i++) { $body[$i] = $data[28 + $i] -bxor 0xAC }
  $text = [System.Text.Encoding]::GetEncoding(1252).GetString($body)
  return @{ Text = $text; A = $a; B = $b }
}

function Write-L2EncIni([string]$path, [string]$text, [uint32]$a, [uint32]$b) {
  $head = [System.Text.Encoding]::Unicode.GetBytes('Lineage2Ver111')
  $body = [System.Text.Encoding]::GetEncoding(1252).GetBytes($text)
  for ($i = 0; $i -lt $body.Length; $i++) { $body[$i] = $body[$i] -bxor 0xAC }
  $out = New-Object byte[] ($head.Length + $body.Length + 20)
  [Array]::Copy($head, 0, $out, 0, $head.Length)
  [Array]::Copy($body, 0, $out, $head.Length, $body.Length)
  $n = $out.Length
  $crc = [L2Crc26]::Compute($out, $n - 20)
  [Array]::Copy([System.BitConverter]::GetBytes([uint32]$a), 0, $out, $n - 16, 4)
  [Array]::Copy([System.BitConverter]::GetBytes([uint32]$b), 0, $out, $n - 12, 4)
  [Array]::Copy([System.BitConverter]::GetBytes([uint32]$crc), 0, $out, $n - 8, 4)
  [System.IO.File]::WriteAllBytes($path, $out)
}

New-Item -ItemType Directory -Force -Path (Split-Path -Parent $LogFile) | Out-Null
Set-Content -Path $LogFile -Value "26_client_ru $(Get-Date) Undo=$Undo Check=$Check Client=$ClientDir" -Encoding UTF8
$failed = $false
try {
  foreach ($p in @($NwPath, $IniPath)) {
    if (-not (Test-Path -LiteralPath $p)) { throw "No $p - is this an Interlude client folder?" }
  }
  $nwState  = Get-L2NwState $NwPath
  $iniText  = (Read-L2EncIni $IniPath).Text
  $iniRu    = $iniText.Contains('L2Font-r.SmallFont-r')
  $glyHere  = @($GlyNames | Where-Object { Test-Path -LiteralPath (Join-Path $Sys $_) }).Count
  $texHere  = Test-Path -LiteralPath $TexPath

  if ($Check) {
    if ($nwState -eq 'patched' -and $iniRu -and $glyHere -eq $GlyNames.Count -and $texHere) { $state = 'OK patched by step 26' }
    elseif ($nwState -eq 'stock' -and -not $iniRu) { $state = 'NEEDS STEP 26' }
    else { $state = "PARTIAL or UNKNOWN: nwindow=$nwState, ini russian=$iniRu, gly files=$glyHere/$($GlyNames.Count), texture=$texHere" }
    Log "`nSETUP 26 CHECK: $state"
  } elseif ($Undo) {
    foreach ($n in @('nwindow.dll', 'Localization.ini')) {
      if (-not (Test-Path -LiteralPath (Join-Path $BackupDir $n))) { throw "No backup $BackupDir\$n - nothing restored." }
    }
    $game = if ($IsRealClient) { Get-Process -Name 'l2' -ErrorAction SilentlyContinue } else { $null }
    if ($game) { throw 'The game is running - close it and run the undo again. Nothing changed.' }
    Copy-Item -LiteralPath (Join-Path $BackupDir 'nwindow.dll') -Destination $NwPath -Force
    Log "Restored $NwPath"
    Copy-Item -LiteralPath (Join-Path $BackupDir 'Localization.ini') -Destination $IniPath -Force
    Log "Restored $IniPath"
    foreach ($n in $GlyNames) {
      $p = Join-Path $Sys $n
      $ownGly = Join-Path $BackupDir $n
      if (Test-Path -LiteralPath $ownGly) {
        # The copy goes with it: the next "turn on" keeps the table that is there then.
        Copy-Item -LiteralPath $ownGly -Destination $p -Force
        Remove-Item -LiteralPath $ownGly -Force -Confirm:$false
        Log "Restored $p"
      } elseif (Test-Path -LiteralPath $p) { Remove-Item -LiteralPath $p -Force -Confirm:$false; Log "Removed $p" }
    }
    Log "Note: $TexPath is left in place - with the stock Localization.ini the client never loads it."
    Log "`nSETUP 26 FINISHED: the client is English-only again."
  } else {
    $game = if ($IsRealClient) { Get-Process -Name 'l2' -ErrorAction SilentlyContinue } else { $null }
    if ($game) { throw 'The game is running - close it and run the step again. Nothing changed.' }
    if ($nwState -eq 'unknown') { throw "nwindow.dll does not look like the stock NA Interlude build (unexpected bytes at 0x$($NwOffset.ToString('X'))). Nothing changed." }
    foreach ($n in $GlyNames) {
      if (-not (Test-Path -LiteralPath (Join-Path $SrcDir $n))) { throw "No $SrcDir\$n - the project folder is incomplete. Nothing changed." }
    }
    New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null

    # 1. the Russian font texture must be in place (one-time copy from the handout folder if needed)
    if (-not $texHere) {
      if (Test-Path -LiteralPath $TexSpare) {
        Copy-Item -LiteralPath $TexSpare -Destination $TexPath
        Log "Copied l2font-r.utx from $TexSpare"
      } else {
        throw "No $TexPath and no spare copy at $TexSpare - the Russian font texture is required. Nothing changed."
      }
    } else { Log 'l2font-r.utx is already in systextures.' }

    # 2. glyph tables (pure data; the source of truth is tools\client_ru_font\files). Another table of this name is the player's own:
    #    kept first, by way of a temporary name - a copy cut in the middle must not look like the whole one.
    foreach ($n in $GlyNames) {
      $p = Join-Path $Sys $n
      $ownGly = Join-Path $BackupDir $n
      if ((Test-Path -LiteralPath $p) -and (-not (Test-Path -LiteralPath $ownGly)) -and ((Get-FileHash -LiteralPath $p -Algorithm SHA256).Hash -ne (Get-FileHash -LiteralPath (Join-Path $SrcDir $n) -Algorithm SHA256).Hash)) {
        Copy-Item -LiteralPath $p -Destination "$ownGly.part" -Force
        [System.IO.File]::Move("$ownGly.part", $ownGly)
        Log "Copied the client's own $n to $ownGly"
      }
      Copy-Item -LiteralPath (Join-Path $SrcDir $n) -Destination (Join-Path $Sys $n) -Force
      Log "Installed $n"
    }

    # 3. nwindow.dll: one-instruction patch (backup the stock file first, once)
    if ($nwState -eq 'stock') {
      $bak = Join-Path $BackupDir 'nwindow.dll'
      if (-not (Test-Path -LiteralPath $bak)) { Copy-Item -LiteralPath $NwPath -Destination $bak; Log "Copied the original nwindow.dll to $bak" }
      $bytes = [System.IO.File]::ReadAllBytes($NwPath)
      for ($i = 0; $i -lt 4; $i++) { $bytes[$NwOffset + $i] = $NwPatched[$i] }
      [System.IO.File]::WriteAllBytes($NwPath, $bytes)
      if ((Get-L2NwState $NwPath) -ne 'patched') { throw 'nwindow.dll did not take the patch.' }
      Log 'nwindow.dll: input filter opened (cmp ebx,0x81 -> cmp ebx,0xFFFFFFFF).'
    } else { Log 'nwindow.dll is already patched.' }

    # 4. Localization.ini: [English] font lines -> the Russian font set
    if (-not $iniRu) {
      foreach ($p in $IniPairs) {
        if (-not $iniText.Contains($p.Old)) { throw "Localization.ini has no line '$($p.Old)' - not a stock [English] section. Nothing changed in the ini." }
      }
      $bak = Join-Path $BackupDir 'Localization.ini'
      if (-not (Test-Path -LiteralPath $bak)) { Copy-Item -LiteralPath $IniPath -Destination $bak; Log "Copied the original Localization.ini to $bak" }
      $ini = Read-L2EncIni $IniPath
      $text = $ini.Text
      foreach ($p in $IniPairs) { $text = $text.Replace($p.Old, $p.New) }
      Write-L2EncIni $IniPath $text $ini.A $ini.B
      $back = Read-L2EncIni $IniPath
      if (-not $back.Text.Contains('L2Font-r.SmallFont-r')) { throw 'Localization.ini did not take the patch.' }
      Log 'Localization.ini: [English] now uses the Russian font set.'
    } else { Log 'Localization.ini already uses the Russian font set.' }

    Log "`nSETUP 26 FINISHED: start the game, switch to the Russian layout and type in the chat."
  }
} catch {
  $failed = $true
  Log "`nSETUP 26 FAILED: $($_.Exception.Message)"
}
if ($failed) { exit 1 }
