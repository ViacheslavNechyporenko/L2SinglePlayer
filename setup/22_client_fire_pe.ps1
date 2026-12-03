# Step 22 (ADR-0007; 03.12, owner's quiz: the wizard shows the state of Fire.dll in step 6 "Client"): the PE functions of
# client\system\Fire.dll - shared by setup\22_client_fire_dll.ps1 (the patch, the undo, -Check) and setup\00_wizard.ps1 (dot-sourced by
# both; functions only, no top-level code; nothing here writes a file but Save-L2PatchedFile, which only the step calls).
#  - Get-L2PeOffset / Get-L2PeImports: the headers, sections and import table of a PE32 file read from bytes in memory;
#  - Remove-L2PeImport / Test-L2PeImportOnlyChange / Save-L2PatchedFile / Get-L2Sha256: the patch of step 22 and its checks;
#  - Get-L2FireState -ClientDir: the state of Fire.dll, the logic of the -Check of step 22 - @{ State; Why }:
#      need     - Fire.dll imports nosleep.dll, client\system has no nosleep.dll (the client crashes in Forgotten Temple; step 22 helps);
#      nosleep  - the import is there and so is nosleep.dll (Fire.dll loads);
#      patched  - no import, the backup client\backups\fire_dll\Fire.dll has it (step 22 removed it);
#      clean    - no import and no such backup (Why may say the backup could not be read);
#      nofile   - no client\system\Fire.dll;  bad - Fire.dll cannot be read or is not a PE32 file (Why - the reason). Never throws.
#  - Test-L2GameRunning -ClientDir: the game (L2.exe) of that client runs (a process without a readable path counts).
# File offset of an RVA (-1 when it is not in the raw data of a section).
function Get-L2PeOffset {
  param([object[]]$Sections, [long]$Rva)
  foreach ($s in $Sections) {
    $span = [Math]::Max([long]$s.VirtualSize, [long]$s.RawSize)
    if (($Rva -ge $s.VirtualAddress) -and ($Rva -lt ($s.VirtualAddress + $span))) {
      $inside = $Rva - $s.VirtualAddress
      if ($inside -ge $s.RawSize) { return [long]-1 }
      return [long]($s.RawPointer + $inside)
    }
  }
  return [long]-1
}

# The headers, sections and import table of a PE32 file (bytes in memory, nothing is read from disk).
function Get-L2PeImports {
  param([byte[]]$Bytes)
  if (($null -eq $Bytes) -or ($Bytes.Length -lt 0x40) -or ($Bytes[0] -ne 0x4D) -or ($Bytes[1] -ne 0x5A)) { throw 'not a PE file (no MZ header)' }
  $pe = [long][BitConverter]::ToUInt32($Bytes, 0x3C)
  if ((($pe + 24) -gt $Bytes.Length) -or ($Bytes[$pe] -ne 0x50) -or ($Bytes[$pe + 1] -ne 0x45) -or ($Bytes[$pe + 2] -ne 0) -or ($Bytes[$pe + 3] -ne 0)) { throw 'not a PE file (no PE signature)' }
  $machine = [int][BitConverter]::ToUInt16($Bytes, $pe + 4)
  $secCount = [int][BitConverter]::ToUInt16($Bytes, $pe + 6)
  $optSize = [int][BitConverter]::ToUInt16($Bytes, $pe + 20)
  $opt = $pe + 24
  $secTable = $opt + $optSize
  if (($optSize -lt 96) -or (($secTable + 40 * $secCount) -gt $Bytes.Length)) { throw 'not a PE file (headers are cut)' }
  $magic = [int][BitConverter]::ToUInt16($Bytes, $opt)
  if ($magic -ne 0x10B) { throw ('not a PE32 file (optional header magic 0x{0:X})' -f $magic) }
  $imageBase = [long][BitConverter]::ToUInt32($Bytes, $opt + 28)
  $dirCount = [long][BitConverter]::ToUInt32($Bytes, $opt + 92)
  $dirTable = $opt + 96
  $dirs = @()
  for ($i = 0; $i -lt 16; $i++) {
    $at = $dirTable + 8 * $i
    if (($i -lt $dirCount) -and (($at + 8) -le $secTable)) {
      $dirs += ,@([long][BitConverter]::ToUInt32($Bytes, $at), [long][BitConverter]::ToUInt32($Bytes, $at + 4), [long]$at)
    } else {
      $dirs += ,@([long]0, [long]0, [long]-1)
    }
  }
  $secList = @()
  for ($i = 0; $i -lt $secCount; $i++) {
    $at = $secTable + 40 * $i
    $secList += [pscustomobject]@{
      Name            = [Text.Encoding]::ASCII.GetString($Bytes, $at, 8).TrimEnd([char]0)
      VirtualSize     = [long][BitConverter]::ToUInt32($Bytes, $at + 8)
      VirtualAddress  = [long][BitConverter]::ToUInt32($Bytes, $at + 12)
      RawSize         = [long][BitConverter]::ToUInt32($Bytes, $at + 16)
      RawPointer      = [long][BitConverter]::ToUInt32($Bytes, $at + 20)
      Characteristics = [long][BitConverter]::ToUInt32($Bytes, $at + 36)
    }
  }
  # Reads a zero-ended ASCII string at a file offset.
  $readName = {
    param([long]$From)
    if (($From -lt 0) -or ($From -ge $Bytes.Length)) { throw ('a name points outside the file (offset 0x{0:X})' -f $From) }
    $end = $From
    while (($end -lt $Bytes.Length) -and ($Bytes[$end] -ne 0) -and (($end - $From) -lt 512)) { $end++ }
    return [Text.Encoding]::ASCII.GetString($Bytes, $From, $end - $From)
  }
  $importRva = $dirs[1][0]
  $importSize = $dirs[1][1]
  $importOffset = [long]-1
  $descriptors = @()
  if ($importRva -ne 0) {
    $importOffset = Get-L2PeOffset -Sections $secList -Rva $importRva
    if ($importOffset -lt 0) { throw ('the import directory (RVA 0x{0:X}) is not in the file' -f $importRva) }
    for ($k = 0; $k -lt 4096; $k++) {
      $at = $importOffset + 20 * $k
      if (($at + 20) -gt $Bytes.Length) { throw 'the import table runs past the end of the file' }
      $lookupRva = [long][BitConverter]::ToUInt32($Bytes, $at)
      $nameRva = [long][BitConverter]::ToUInt32($Bytes, $at + 12)
      $thunkRva = [long][BitConverter]::ToUInt32($Bytes, $at + 16)
      $zero = $true
      for ($j = 0; $j -lt 20; $j++) { if ($Bytes[$at + $j] -ne 0) { $zero = $false; break } }
      if ($zero) { break }
      $nameAt = Get-L2PeOffset -Sections $secList -Rva $nameRva
      if ($nameAt -lt 0) { throw ('the DLL name of import entry {0} (RVA 0x{1:X}) is not in the file' -f $k, $nameRva) }
      $libName = & $readName $nameAt
      $thunkOffset = Get-L2PeOffset -Sections $secList -Rva $thunkRva
      $lookupOffset = [long]-1
      if ($lookupRva -ne 0) { $lookupOffset = Get-L2PeOffset -Sections $secList -Rva $lookupRva }
      $listOffset = $lookupOffset
      if ($listOffset -lt 0) { $listOffset = $thunkOffset }
      if ($listOffset -lt 0) { throw "the import list of $libName is not in the file" }
      $functions = @()
      $slots = @()
      for ($j = 0; $j -lt 65536; $j++) {
        $tat = $listOffset + 4 * $j
        if (($tat + 4) -gt $Bytes.Length) { throw "the import list of $libName runs past the end of the file" }
        $thunk = [long][BitConverter]::ToUInt32($Bytes, $tat)
        if ($thunk -eq 0) { break }
        if (($thunk -band [long]2147483648) -ne 0) {
          $functions += ('#{0}' -f ($thunk -band 0xFFFF))
        } else {
          $hintAt = Get-L2PeOffset -Sections $secList -Rva $thunk
          if ($hintAt -lt 0) { throw ('an import name of {0} (RVA 0x{1:X}) is not in the file' -f $libName, $thunk) }
          $functions += (& $readName ($hintAt + 2))
        }
        $slots += [long]($imageBase + $thunkRva + 4 * $j)
      }
      $descriptors += [pscustomobject]@{
        Index        = $k
        Dll          = $libName
        Offset       = [long]$at
        NameRva      = $nameRva
        ThunkRva     = $thunkRva
        ThunkOffset  = $thunkOffset
        LookupRva    = $lookupRva
        LookupOffset = $lookupOffset
        Functions    = $functions
        SlotVAs      = $slots
      }
    }
  }
  return [pscustomobject]@{
    Machine          = $machine
    Magic            = $magic
    ImageBase        = $imageBase
    Sections         = $secList
    DataDirOffset    = [long]$dirTable
    DataDirCount     = $dirCount
    ExportRva        = $dirs[0][0]
    ExportSize       = $dirs[0][1]
    ImportRva        = $importRva
    ImportSize       = $importSize
    ImportOffset     = $importOffset
    ImportSizeOffset = [long]($dirs[1][2] + 4)
    BoundImportRva   = $dirs[11][0]
    BoundImportSize  = $dirs[11][1]
    Descriptors      = $descriptors
  }
}

# A copy of the bytes without the import of one DLL (same length). Throws, and changes nothing, when it is not safe.
function Remove-L2PeImport {
  param([byte[]]$Bytes, [string]$Dll)
  $info = Get-L2PeImports -Bytes $Bytes
  if ($info.Machine -ne 0x14C) { throw ('not an i386 PE32 file (machine 0x{0:X}) - nothing changed' -f $info.Machine) }
  $hits = @($info.Descriptors | Where-Object { $_.Dll -ieq $Dll })
  if ($hits.Count -eq 0) { throw "no $Dll in the import - nothing changed" }
  if ($hits.Count -gt 1) { throw "$Dll is in the import $($hits.Count) times - nothing changed" }
  if (($info.BoundImportRva -ne 0) -or ($info.BoundImportSize -ne 0)) { throw 'the file has a bound import table - nothing changed' }
  $count = $info.Descriptors.Count
  if ((20 * ($count + 1)) -gt $info.ImportSize) { throw "the import table is longer than its directory size ($count entries and the end mark, $($info.ImportSize) bytes) - nothing changed" }
  $gone = $hits[0]
  # The import tables themselves (descriptors, import lists, IAT slots) may hold anything; elsewhere the VA of a slot means a call.
  $own = @(, @($info.ImportOffset, ($info.ImportOffset + 20 * ($count + 1))))
  foreach ($x in $info.Descriptors) {
    if ($x.ThunkOffset -ge 0) { $own += , @($x.ThunkOffset, ($x.ThunkOffset + 4 * ($x.Functions.Count + 1))) }
    if ($x.LookupOffset -ge 0) { $own += , @($x.LookupOffset, ($x.LookupOffset + 4 * ($x.Functions.Count + 1))) }
  }
  for ($j = 0; $j -lt $gone.SlotVAs.Count; $j++) {
    $va = $gone.SlotVAs[$j]
    $pat = [BitConverter]::GetBytes([uint32]$va)
    $pos = [Array]::IndexOf($Bytes, $pat[0], 0)
    while (($pos -ge 0) -and ($pos -le ($Bytes.Length - 4))) {
      if (($Bytes[$pos + 1] -eq $pat[1]) -and ($Bytes[$pos + 2] -eq $pat[2]) -and ($Bytes[$pos + 3] -eq $pat[3])) {
        $ours = $false
        foreach ($r in $own) { if (($pos -ge $r[0]) -and (($pos + 4) -le $r[1])) { $ours = $true } }
        if (-not $ours) {
          $where = 'headers or past the sections'
          foreach ($s in $info.Sections) {
            if (($pos -ge $s.RawPointer) -and ($pos -lt ($s.RawPointer + $s.RawSize))) {
              $where = $s.Name
              if (($s.Characteristics -band 0x20000020) -ne 0) { $where = "$where, code" }
            }
          }
          throw ("{0}!{1} is used: the VA of its IAT slot 0x{2:X8} is at file offset 0x{3:X} ({4}) - nothing changed" -f $gone.Dll, $gone.Functions[$j], $va, $pos, $where)
        }
      }
      if (($pos + 1) -ge $Bytes.Length) { break }
      $pos = [Array]::IndexOf($Bytes, $pat[0], $pos + 1)
    }
  }
  $result = [byte[]]$Bytes.Clone()
  $start = $info.ImportOffset + 20 * $gone.Index
  $tail = $info.ImportOffset + 20 * ($count + 1)
  [Array]::Copy($Bytes, $start + 20, $result, $start, $tail - ($start + 20))
  [Array]::Clear($result, $tail - 20, 20)
  [Array]::Copy([BitConverter]::GetBytes([uint32]($info.ImportSize - 20)), 0, $result, $info.ImportSizeOffset, 4)
  return , $result
}

# True when Current differs from Original only inside the import directory of Original and in the field of its size.
function Test-L2PeImportOnlyChange {
  param([byte[]]$Original, [byte[]]$Current)
  if ($Original.Length -ne $Current.Length) { return $false }
  $info = Get-L2PeImports -Bytes $Original
  if (($info.ImportOffset -lt 0) -or (($info.ImportOffset + $info.ImportSize) -gt $Original.Length)) { return $false }
  $probe = [byte[]]$Current.Clone()
  [Array]::Copy($Original, $info.ImportOffset, $probe, $info.ImportOffset, $info.ImportSize)
  [Array]::Copy($Original, $info.ImportSizeOffset, $probe, $info.ImportSizeOffset, 4)
  return ((Get-L2Sha256 -Bytes $probe) -eq (Get-L2Sha256 -Bytes $Original))
}

# Writes NewData to Path and reads it back: the same length as OldData, a PE that parses, the imports of OldData without Dll.
# On any failure the file gets OldData again (from memory) and the function throws. Returns the parsed saved file.
function Save-L2PatchedFile {
  param([string]$Path, [byte[]]$NewData, [byte[]]$OldData, [string]$Dll, [string]$BackupPath)
  $reason = ''
  $savedPe = $null
  try {
    [IO.File]::WriteAllBytes($Path, $NewData)
    $savedBytes = [IO.File]::ReadAllBytes($Path)
    if ($savedBytes.Length -ne $OldData.Length) {
      $reason = "$($savedBytes.Length) bytes, expected $($OldData.Length)"
    } else {
      $savedPe = Get-L2PeImports -Bytes $savedBytes
      $wantList = @((Get-L2PeImports -Bytes $OldData).Descriptors | Where-Object { $_.Dll -ine $Dll } | ForEach-Object { $_.Dll }) -join ','
      $haveList = @($savedPe.Descriptors | ForEach-Object { $_.Dll }) -join ','
      if ($haveList -ne $wantList) { $reason = "imports $haveList, expected $wantList" }
    }
  } catch {
    $cause = $_.Exception
    if ($cause.InnerException) { $cause = $cause.InnerException }
    $reason = "$($cause.GetType().Name): $($cause.Message)"
  }
  if (-not $reason) { return $savedPe }
  $oldHash = Get-L2Sha256 -Bytes $OldData
  $backAgain = $false
  try {
    $nowHash = ''
    if (Test-Path -LiteralPath $Path) { $nowHash = Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($Path)) }
    if ($nowHash -ne $oldHash) { [IO.File]::WriteAllBytes($Path, $OldData) }
    $backAgain = ((Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($Path))) -eq $oldHash)
  } catch {
    $backAgain = $false
  }
  if ($backAgain) { throw "Fire.dll did not save as expected ($reason) - the original is back, nothing changed." }
  throw "Fire.dll did not save as expected ($reason) - copy $BackupPath to $(Split-Path -Parent $Path) by hand."
}

function Get-L2Sha256 {
  param([byte[]]$Bytes)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { return (($hasher.ComputeHash($Bytes) | ForEach-Object { $_.ToString('x2') }) -join '') } finally { $hasher.Dispose() }
}

# The state of Fire.dll of a client folder (the -Check of step 22, the wizard's step 6). Reads only; never throws.
function Get-L2FireState {
  param([string]$ClientDir)
  $fireState = @{ State = 'bad'; Why = '' }
  try {
    $firePath = Join-Path $ClientDir 'system\Fire.dll'
    if (-not (Test-Path -LiteralPath $firePath -PathType Leaf)) { $fireState.State = 'nofile'; $fireState.Why = "no $firePath"; return $fireState }
    $fireInfo = Get-L2PeImports -Bytes ([IO.File]::ReadAllBytes($firePath))
    $hasImport = @($fireInfo.Descriptors | Where-Object { $_.Dll -ieq 'nosleep.dll' }).Count -gt 0
    $hasNoSleep = Test-Path -LiteralPath (Join-Path $ClientDir 'system\nosleep.dll')
    if ($hasImport -and (-not $hasNoSleep)) { $fireState.State = 'need' }
    elseif ($hasImport) { $fireState.State = 'nosleep' }
    else {
      $patched = $false
      $backupFile = Join-Path $ClientDir 'backups\fire_dll\Fire.dll'
      if (Test-Path -LiteralPath $backupFile) {
        try {
          $backupInfo = Get-L2PeImports -Bytes ([IO.File]::ReadAllBytes($backupFile))
          $patched = @($backupInfo.Descriptors | Where-Object { $_.Dll -ieq 'nosleep.dll' }).Count -gt 0
        } catch { $fireState.Why = "The backup $backupFile is not readable: $($_.Exception.Message)" }
      }
      if ($patched) { $fireState.State = 'patched' } else { $fireState.State = 'clean' }
    }
  } catch {
    $fireState.State = 'bad'
    $cause = $_.Exception
    if ($cause.InnerException) { $cause = $cause.InnerException }
    $fireState.Why = "$($cause.Message)"
  }
  return $fireState
}

# The game (L2.exe) of this client folder runs: a process named L2 whose path is inside the folder, or whose path cannot be read.
function Test-L2GameRunning {
  param([string]$ClientDir)
  # A failure is not taken for "no game" (review 03.12): step 22 stops on it as before; the wizard calls this inside its own try.
  $clientFull = [IO.Path]::GetFullPath($ClientDir).TrimEnd('\') + '\'
  $game = @(Get-Process -Name 'L2' -ErrorAction SilentlyContinue | Where-Object { (-not $_.Path) -or $_.Path.StartsWith($clientFull, [StringComparison]::OrdinalIgnoreCase) })
  return ($game.Count -gt 0)
}
