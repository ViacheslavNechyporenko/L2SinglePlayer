# Checks step 22 (setup\22_client_fire_dll.ps1) without touching the real client:
#   - the PE functions (03.12: in setup\22_client_fire_pe.ps1, shared with the wizard; taken from it by parsing) on the bytes of Fire.dll;
#   - 03.12: Get-L2FireState on temporary client copies in every state (need / nosleep / patched / clean / nofile / bad) and the -Check
#     line of the real step on the same copy; Test-L2GameRunning; the step without 22_client_fire_pe.ps1 stops and changes nothing;
#   - refusals on made-up files (not a PE, the VA of the nosleep.dll slot inside .text, a bound import table);
#   - the whole step on a temporary copy of the client (-ClientDir, -LogFile in the temporary folder - setup\logs is not written);
#   - loading in a 32-bit process: the original Fire.dll does not load (126), the patched copy loads.
# The argument is the Fire.dll to read (default: the real client). It is only read and copied to %TEMP%\client_fire_test_<random>,
# which is removed at the end. If that Fire.dll is already patched, its backup (client\backups\fire_dll\Fire.dll) is used.
# Run from the project root: powershell -NoProfile -ExecutionPolicy Bypass -File tools\client_fire_test\ClientFireTest.ps1
# Another client (a git worktree has none): ... ClientFireTest.ps1 -FireDll <client>\system\Fire.dll
# Exit code: 0 all checks passed, 1 a check failed, 2 not evaluated (no Fire.dll, or the 32-bit load check skipped).
param([string]$FireDll)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if (-not $FireDll) { $FireDll = Join-Path $Root 'client\system\Fire.dll' }
$Step = Join-Path $Root 'setup\22_client_fire_dll.ps1'
$PeFile = Join-Path $Root 'setup\22_client_fire_pe.ps1'
$DllName = 'nosleep.dll'
$script:Checks = 0
$script:Failed = 0
$script:Skipped32 = ''
function Check($title, [bool]$ok) {
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
function Same($left, $right) {
  if ($left.Length -ne $right.Length) { return $false }
  for ($i = 0; $i -lt $left.Length; $i++) { if ($left[$i] -ne $right[$i]) { return $false } }
  return $true
}
# Offsets where two arrays of the same length differ, as text ranges.
function Get-DiffRanges($left, $right) {
  $found = @()
  $from = -1
  for ($i = 0; $i -le $left.Length; $i++) {
    $differs = ($i -lt $left.Length) -and ($left[$i] -ne $right[$i])
    if ($differs -and ($from -lt 0)) { $from = $i }
    if ((-not $differs) -and ($from -ge 0)) { $found += , @($from, ($i - 1)); $from = -1 }
  }
  return , $found
}
# The export names of a PE32 file (read with the step's own section table).
function Get-ExportNames($data, $peInfo) {
  if ($peInfo.ExportRva -eq 0) { return , @() }
  $dirAt = Get-L2PeOffset -Sections $peInfo.Sections -Rva $peInfo.ExportRva
  $nameCount = [BitConverter]::ToUInt32($data, $dirAt + 24)
  $namesAt = Get-L2PeOffset -Sections $peInfo.Sections -Rva ([BitConverter]::ToUInt32($data, $dirAt + 32))
  $list = @()
  for ($i = 0; $i -lt $nameCount; $i++) {
    $at = Get-L2PeOffset -Sections $peInfo.Sections -Rva ([BitConverter]::ToUInt32($data, $namesAt + 4 * $i))
    $end = $at
    while ($data[$end] -ne 0) { $end++ }
    $list += [Text.Encoding]::ASCII.GetString($data, $at, $end - $at)
  }
  return , $list
}
function Get-Refusal($block) {
  try { & $block | Out-Null; return '' } catch { return "$($_.Exception.Message)" }
}
function Get-FileSha($path) { return (Get-L2Sha256 -Bytes ([IO.File]::ReadAllBytes($path))) }
function Get-LogStamp($path) {
  if (Test-Path -LiteralPath $path) { $fi = Get-Item -LiteralPath $path; return "$($fi.Length) $($fi.LastWriteTimeUtc.Ticks)" }
  return 'none'
}

if (-not (Test-Path -LiteralPath $FireDll)) { "NOT EVALUATED: no Fire.dll ($FireDll)"; exit 2 }

# The PE functions, defined here from the text of the shared file (each must declare its parameters with param()).
$PeNames = @('Get-L2PeOffset', 'Get-L2PeImports', 'Remove-L2PeImport', 'Test-L2PeImportOnlyChange', 'Save-L2PatchedFile', 'Get-L2Sha256', 'Get-L2FireState', 'Test-L2GameRunning')
$parseErrors = $null; $tokens = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile($PeFile, [ref]$tokens, [ref]$parseErrors)
if ($parseErrors.Count -gt 0) { "FAILED: $PeFile does not parse: $($parseErrors[0].Message)"; exit 1 }
foreach ($name in $PeNames) {
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $name) }, $true) | Select-Object -First 1
  if (-not $fn) { "FAILED: no function $name in $PeFile"; exit 1 }
  . ([scriptblock]::Create($fn.Extent.Text))
}

$Work = Join-Path $env:TEMP ('client_fire_test_' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$realLogs = @((Join-Path $Root 'setup\logs\22_client_fire_dll.log'), 'D:\L2Offline\setup\logs\22_client_fire_dll.log')
$stampsBefore = @($realLogs | ForEach-Object { Get-LogStamp $_ })
$inputSha = Get-FileSha $FireDll
try {
  $source = $FireDll
  $orig = [IO.File]::ReadAllBytes($source)
  $origInfo = Get-L2PeImports -Bytes $orig
  if (@($origInfo.Descriptors | Where-Object { $_.Dll -ieq $DllName }).Count -eq 0) {
    $saved = Join-Path (Split-Path -Parent (Split-Path -Parent $FireDll)) 'backups\fire_dll\Fire.dll'
    if (-not (Test-Path -LiteralPath $saved)) { "NOT EVALUATED: $FireDll has no $DllName import and there is no backup $saved"; exit 2 }
    "Note: $FireDll is already without $DllName - the original is taken from $saved"
    $source = $saved
    $orig = [IO.File]::ReadAllBytes($source)
    $origInfo = Get-L2PeImports -Bytes $orig
  }
  $origSha = Get-L2Sha256 -Bytes $orig
  "Fire.dll: $source, $($orig.Length) bytes, sha256 $origSha"

  "== PE functions on the bytes"
  $names = @($origInfo.Descriptors | ForEach-Object { $_.Dll })
  Check 'i386 PE32 (machine 0x14C, magic 0x10B)' (($origInfo.Machine -eq 0x14C) -and ($origInfo.Magic -eq 0x10B))
  Check "before: imports Core.dll, Engine.dll, KERNEL32.dll, nosleep.dll ($($names -join ', '))" (($names -join ',') -eq 'Core.dll,Engine.dll,KERNEL32.dll,nosleep.dll')
  $gone = $origInfo.Descriptors[3]
  Check ('before: nosleep.dll imports only DllEntryPoint, IAT slot RVA 0x51080 (VA 0x{0:X8})' -f $gone.SlotVAs[0]) ((($gone.Functions -join ',') -eq 'DllEntryPoint') -and ($gone.SlotVAs.Count -eq 1) -and ($gone.SlotVAs[0] -eq ($origInfo.ImageBase + 0x51080)))
  Check ('before: import directory RVA 0x{0:X}, 100 bytes; no bound import' -f $origInfo.ImportRva) (($origInfo.ImportRva -eq 0x51000) -and ($origInfo.ImportSize -eq 100) -and ($origInfo.BoundImportRva -eq 0))
  $patched = Remove-L2PeImport -Bytes $orig -Dll $DllName
  $patchedInfo = Get-L2PeImports -Bytes $patched
  $after = @($patchedInfo.Descriptors | ForEach-Object { $_.Dll })
  Check "after Remove: imports Core.dll, Engine.dll, KERNEL32.dll ($($after -join ', '))" (($after -join ',') -eq 'Core.dll,Engine.dll,KERNEL32.dll')
  $keptSame = $true
  for ($i = 0; $i -lt 3; $i++) { if (($patchedInfo.Descriptors[$i].Functions -join ',') -ne ($origInfo.Descriptors[$i].Functions -join ',')) { $keptSame = $false } }
  Check 'after Remove: the functions of the other three DLLs are the same' $keptSame
  Check "after Remove: the same length ($($patched.Length))" ($patched.Length -eq $orig.Length)
  Check "after Remove: import directory $($patchedInfo.ImportSize) bytes (100 - 20)" ($patchedInfo.ImportSize -eq 80)
  $ranges = Get-DiffRanges $orig $patched
  $rangeText = @($ranges | ForEach-Object { if ($_[0] -eq $_[1]) { '0x{0:X}' -f $_[0] } else { '0x{0:X}-0x{1:X}' -f $_[0], $_[1] } }) -join ', '
  $inPlace = $ranges.Count -gt 0
  foreach ($r in $ranges) {
    $inDir = ($r[0] -ge $origInfo.ImportOffset) -and ($r[1] -lt ($origInfo.ImportOffset + $origInfo.ImportSize))
    $inField = ($r[0] -ge $origInfo.ImportSizeOffset) -and ($r[1] -lt ($origInfo.ImportSizeOffset + 4))
    if ((-not $inDir) -and (-not $inField)) { $inPlace = $false }
  }
  Check ('changed bytes only in the import directory (file 0x{0:X}, 100 bytes) and its size field (0x{1:X}): {2}' -f $origInfo.ImportOffset, $origInfo.ImportSizeOffset, $rangeText) $inPlace
  $exportsBefore = Get-ExportNames $orig $origInfo
  $exportsAfter = Get-ExportNames $patched $patchedInfo
  Check "the export names are the same ($($exportsBefore.Count))" (($exportsBefore.Count -gt 0) -and (($exportsBefore -join ',') -eq ($exportsAfter -join ',')))
  Check 'Test-L2PeImportOnlyChange: original -> patched is an import-only change' (Test-L2PeImportOnlyChange -Original $orig -Current $patched)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $patched -Dll $DllName }
  Check "Remove on the patched bytes: refused ($message)" ($message -match '^no nosleep\.dll in the import')
  $patchedSha = Get-L2Sha256 -Bytes $patched
  "  patched sha256 $patchedSha"

  "== Refusals on made-up files"
  $junk = New-Object byte[] 4096
  (New-Object Random 22).NextBytes($junk)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $junk -Dll $DllName }
  Check "random bytes: refused ($message)" ($message -match '^not a PE file')
  $junk[0] = 0x4D; $junk[1] = 0x5A; [Array]::Copy([BitConverter]::GetBytes([uint32]0x80), 0, $junk, 0x3C, 4)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $junk -Dll $DllName }
  Check "MZ without a PE signature: refused ($message)" ($message -match '^not a PE file')
  $called = [byte[]]$orig.Clone()
  $text = $origInfo.Sections | Where-Object { $_.Name -eq '.text' } | Select-Object -First 1
  [Array]::Copy([BitConverter]::GetBytes([uint32]($origInfo.ImageBase + 0x51080)), 0, $called, $text.RawPointer + 0x1000, 4)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $called -Dll $DllName }
  Check "the VA of the slot written into .text: refused ($message)" ($message -match 'is used: .*\(\.text, code\) - nothing changed')
  $called = [byte[]]$orig.Clone()
  $rsrc = $origInfo.Sections | Where-Object { $_.Name -eq '.rsrc' } | Select-Object -First 1
  [Array]::Copy([BitConverter]::GetBytes([uint32]($origInfo.ImageBase + 0x51080)), 0, $called, $rsrc.RawPointer + 0x10, 4)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $called -Dll $DllName }
  Check "the VA of the slot written into .rsrc (not code): refused ($message)" ($message -match 'is used: .*\(\.rsrc\) - nothing changed')
  $bound = [byte[]]$orig.Clone()
  [Array]::Copy([BitConverter]::GetBytes([uint32]0x200), 0, $bound, $origInfo.DataDirOffset + 88, 4)
  [Array]::Copy([BitConverter]::GetBytes([uint32]0x30), 0, $bound, $origInfo.DataDirOffset + 92, 4)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $bound -Dll $DllName }
  Check "a bound import table: refused ($message)" ($message -match 'bound import')
  $twice = [byte[]]$orig.Clone()
  [Array]::Copy($orig, $origInfo.Descriptors[2].Offset, $twice, $origInfo.Descriptors[1].Offset, 20)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $twice -Dll 'KERNEL32.dll' }
  Check "a DLL twice in the import: refused ($message)" ($message -match 'in the import 2 times')
  $short = [byte[]]$orig.Clone()
  [Array]::Copy([BitConverter]::GetBytes([uint32]60), 0, $short, $origInfo.ImportSizeOffset, 4)
  $message = Get-Refusal { Remove-L2PeImport -Bytes $short -Dll $DllName }
  Check "import directory size 60 for 4 entries and the end mark: refused ($message)" ($message -match '^the import table is longer than its directory size .* - nothing changed$')
  $other = [byte[]]$orig.Clone()
  $other[$text.RawPointer + 0x2000] = [byte](($other[$text.RawPointer + 0x2000] + 1) % 256)
  Check 'Test-L2PeImportOnlyChange: a byte changed in .text is not an import-only change' (-not (Test-L2PeImportOnlyChange -Original $orig -Current $other))

  "== Save-L2PatchedFile: a failed check puts the original back"
  $saveDir = Join-Path $Work 'save'
  New-Item -ItemType Directory -Force -Path $saveDir | Out-Null
  $saveFile = Join-Path $saveDir 'Fire.dll'
  $saveBackup = Join-Path $saveDir 'backup_Fire.dll'
  [IO.File]::WriteAllBytes($saveFile, $orig)
  $goodPe = Save-L2PatchedFile -Path $saveFile -NewData $patched -OldData $orig -Dll $DllName -BackupPath $saveBackup
  Check 'good bytes: saved, the parsed imports returned' (((Get-FileSha $saveFile) -eq $patchedSha) -and ((@($goodPe.Descriptors | ForEach-Object { $_.Dll }) -join ',') -eq 'Core.dll,Engine.dll,KERNEL32.dll'))
  [IO.File]::WriteAllBytes($saveFile, $orig)
  $message = Get-Refusal { Save-L2PatchedFile -Path $saveFile -NewData $orig -OldData $orig -Dll $DllName -BackupPath $saveBackup }
  Check "the import still there after the write: refused ($message), the original bytes in place" (($message -match '^Fire\.dll did not save as expected \(imports .*\) - the original is back') -and ((Get-FileSha $saveFile) -eq $origSha))
  $message = Get-Refusal { Save-L2PatchedFile -Path $saveFile -NewData ([byte[]]$patched[0..999]) -OldData $orig -Dll $DllName -BackupPath $saveBackup }
  Check "a shorter file written: refused ($message), the original bytes in place" (($message -match '^Fire\.dll did not save as expected \(1000 bytes, expected .*\) - the original is back') -and ((Get-FileSha $saveFile) -eq $origSha))
  $message = Get-Refusal { Save-L2PatchedFile -Path $saveFile -NewData (New-Object byte[] $orig.Length) -OldData $orig -Dll $DllName -BackupPath $saveBackup }
  Check "zeros written (not a PE): refused ($message), the original bytes in place" (($message -match '^Fire\.dll did not save as expected \(.*not a PE file.*\) - the original is back') -and ((Get-FileSha $saveFile) -eq $origSha))
  (Get-Item -LiteralPath $saveFile).IsReadOnly = $true
  $message = Get-Refusal { Save-L2PatchedFile -Path $saveFile -NewData $patched -OldData $orig -Dll $DllName -BackupPath $saveBackup }
  (Get-Item -LiteralPath $saveFile).IsReadOnly = $false
  Check "the write itself fails (read-only file): refused ($message), the original bytes in place" (($message -match '^Fire\.dll did not save as expected \(UnauthorizedAccessException: .*\) - the original is back') -and ((Get-FileSha $saveFile) -eq $origSha))

  "== The step on a temporary copy of the client"
  $logPath = Join-Path $Work 'logs\22_client_fire_dll.log'
  function Invoke-Step($clientDir, [string[]]$extra) {
    $stepArgs = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $Step, '-ClientDir', $clientDir, '-LogFile', $logPath) + $extra
    return ((& powershell.exe @stepArgs) | Out-String)
  }
  $copy = Join-Path $Work 'client'
  $copyFire = Join-Path $copy 'system\Fire.dll'
  $copyBackup = Join-Path $copy 'backups\fire_dll\Fire.dll'
  New-Item -ItemType Directory -Force -Path (Join-Path $copy 'system') | Out-Null
  [IO.File]::WriteAllBytes($copyFire, $orig)
  $out = Invoke-Step $copy @('-Check')
  Check '-Check on the original: NEEDS STEP 22, the file and backups untouched' (($out -match '(?m)^NEEDS STEP 22\r?$') -and ($out -match 'SETUP 22 FINISHED \(check\)') -and ((Get-FileSha $copyFire) -eq $origSha) -and (-not (Test-Path -LiteralPath (Join-Path $copy 'backups'))))
  Check '-Check writes its log to -LogFile' ((Test-Path -LiteralPath $logPath) -and ((Get-Content -LiteralPath $logPath -Raw) -match 'NEEDS STEP 22'))
  $out = Invoke-Step $copy @()
  Check 'patch: SETUP 22 FINISHED' (($out -match 'SETUP 22 FINISHED: Fire.dll loads without nosleep.dll') -and ($LASTEXITCODE -eq 0))
  Check 'patch: the backup is the original' ((Test-Path -LiteralPath $copyBackup) -and ((Get-FileSha $copyBackup) -eq $origSha))
  Check 'patch: Fire.dll is exactly the bytes of Remove-L2PeImport' ((Get-FileSha $copyFire) -eq $patchedSha)
  Check 'patch: the log has sha256 before and after' (($out -match "sha256 before $origSha") -and ($out -match "sha256 after  $patchedSha"))
  $out = Invoke-Step $copy @('-Check')
  Check '-Check after the patch: OK patched by step 22' ($out -match '(?m)^OK patched by step 22\r?$')
  $out = Invoke-Step $copy @()
  Check 'patch again: nothing to do, the file the same' (($out -match 'already without nosleep.dll import - nothing to do') -and ((Get-FileSha $copyFire) -eq $patchedSha))
  $out = Invoke-Step $copy @('-Undo')
  Check 'undo: SETUP 22 FINISHED (undo), sha256 = the original' (($out -match 'SETUP 22 FINISHED \(undo\): the original Fire.dll') -and ((Get-FileSha $copyFire) -eq $origSha))
  $out = Invoke-Step $copy @('-Undo')
  Check 'undo again: nothing to undo' (($out -match 'nothing to undo') -and ((Get-FileSha $copyFire) -eq $origSha))
  $out = Invoke-Step $copy @()
  Check 'patch after undo: the backup kept, patched again' (($out -match 'is already there') -and ((Get-FileSha $copyFire) -eq $patchedSha))
  $foreign = [IO.File]::ReadAllBytes($copyFire)
  $foreign[$text.RawPointer + 0x2000] = [byte](($foreign[$text.RawPointer + 0x2000] + 1) % 256)
  [IO.File]::WriteAllBytes($copyFire, $foreign)
  $foreignSha = Get-FileSha $copyFire
  $out = Invoke-Step $copy @('-Undo')
  Check 'undo after a foreign change (a byte in .text): refused, the file the same' (($out -match 'SETUP 22 FAILED: Fire.dll changed by something else - nothing changed') -and ($LASTEXITCODE -eq 1) -and ((Get-FileSha $copyFire) -eq $foreignSha))
  [IO.File]::WriteAllBytes($copyFire, $orig)
  [IO.File]::WriteAllBytes($copyBackup, $foreign)
  $out = Invoke-Step $copy @()
  Check 'patch with a backup of another file: refused before any write, Fire.dll and the backup the same' (($out -match 'SETUP 22 FAILED: The backup .* is another file \(sha256 [0-9a-f]{64}\) - move it away and run again; nothing changed\.') -and ($LASTEXITCODE -eq 1) -and ((Get-FileSha $copyFire) -eq $origSha) -and ((Get-FileSha $copyBackup) -eq $foreignSha))

  $copy2 = Join-Path $Work 'client2'
  $copy2Fire = Join-Path $copy2 'system\Fire.dll'
  New-Item -ItemType Directory -Force -Path (Join-Path $copy2 'system') | Out-Null
  [IO.File]::WriteAllBytes($copy2Fire, $orig)
  [IO.File]::WriteAllBytes((Join-Path $copy2 'system\nosleep.dll'), (New-Object byte[] 0))
  $out = Invoke-Step $copy2 @('-Check')
  Check 'nosleep.dll in system: -Check says OK nosleep present' ($out -match '(?m)^OK nosleep present\r?$')
  $out = Invoke-Step $copy2 @()
  Check 'nosleep.dll in system: patch changes nothing, no backup' (($out -match 'nosleep.dll is in client\\system - Fire.dll loads, nothing changed') -and ((Get-FileSha $copy2Fire) -eq $origSha) -and (-not (Test-Path -LiteralPath (Join-Path $copy2 'backups'))))

  $copy3 = Join-Path $Work 'client3'
  New-Item -ItemType Directory -Force -Path (Join-Path $copy3 'system') | Out-Null
  [IO.File]::WriteAllBytes((Join-Path $copy3 'system\Fire.dll'), $patched)
  $out = Invoke-Step $copy3 @('-Check')
  Check 'no import and no backup: -Check says OK no nosleep import' ($out -match '(?m)^OK no nosleep import\r?$')
  $out = Invoke-Step $copy3 @('-Undo')
  Check 'undo without a backup: refused' (($out -match 'SETUP 22 FAILED: No backup') -and ($LASTEXITCODE -eq 1))
  $out = Invoke-Step (Join-Path $Work 'client4') @()
  Check 'no Fire.dll: refused' (($out -match 'SETUP 22 FAILED: No ') -and ($LASTEXITCODE -eq 1))
  $stampsAfter = @($realLogs | ForEach-Object { Get-LogStamp $_ })
  Check "setup\logs of the project not written ($($realLogs -join '; '))" (($stampsBefore -join '|') -eq ($stampsAfter -join '|'))

  "== The shared file setup\22_client_fire_pe.ps1 (03.12)"
  $peTree = [System.Management.Automation.Language.Parser]::ParseFile($PeFile, [ref]$null, [ref]$null)
  $peFns = @($peTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true))
  $peLoose = @($peTree.EndBlock.Statements | Where-Object { $_ -isnot [System.Management.Automation.Language.FunctionDefinitionAst] })
  Check "the shared file: only functions ($($peFns.Count)), each with param(), no param block of its own" (($peLoose.Count -eq 0) -and (-not $peTree.ParamBlock) -and (-not ($peFns | Where-Object { (-not $_.Body.ParamBlock) -or $_.Parameters })))
  $peBytes = [IO.File]::ReadAllBytes($PeFile)
  Check 'the shared file: ASCII only, CRLF line ends only' ((-not ($peBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and ((([Text.Encoding]::ASCII.GetString($peBytes)) -replace "`r`n", '') -notmatch "[`r`n]"))
  $stepTree = [System.Management.Automation.Language.Parser]::ParseFile($Step, [ref]$null, [ref]$null)
  $stepOwn = @($stepTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($PeNames -contains $node.Name) }, $true) | ForEach-Object { $_.Name })
  $stepText = [IO.File]::ReadAllText($Step)
  Check "step 22 has none of the shared functions of its own ($($stepOwn -join ', ')), checks the file and dot-sources it inside try" (($stepOwn.Count -eq 0) -and ($stepText -match "if \(-not \(Test-Path -LiteralPath \`$peScript -PathType Leaf\)\) \{ throw ") -and ($stepText -match "(?m)^  \. \`$peScript\r?$") -and ($stepText.IndexOf('. $peScript') -gt $stepText.IndexOf("`ntry {")))
  # Dot-sourced together: PowerShell names are case-blind ($backupPath IS $BackupPath) - one spelling per name in both files.
  $spellings = @{}
  foreach ($tree in $stepTree, $peTree) {
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $varName = $var.VariablePath.UserPath -replace '^(script|global|local|private):', ''
      if ($varName.Contains(':')) { continue }
      $lowName = $varName.ToLowerInvariant()
      if (-not $spellings.ContainsKey($lowName)) { $spellings[$lowName] = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal) }
      [void]$spellings[$lowName].Add($varName)
    }
  }
  $twoSpelled = @($spellings.Keys | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
  Check "variable names of step 22 + the shared file differ in more than case ($($twoSpelled -join ', '))" ($twoSpelled.Count -eq 0)
  Check 'Test-L2GameRunning: no game of a temporary client runs' (-not (Test-L2GameRunning -ClientDir $copy))
  $checkLine = @{ need = 'NEEDS STEP 22'; nosleep = 'OK nosleep present'; patched = 'OK patched by step 22'; clean = 'OK no nosleep import' }
  function New-StateClient($dirName, $fireBytes, $backupBytes, [switch]$NoSleepToo) {
    $dir = Join-Path $Work $dirName
    New-Item -ItemType Directory -Force -Path (Join-Path $dir 'system') | Out-Null
    if ($null -ne $fireBytes) { [IO.File]::WriteAllBytes((Join-Path $dir 'system\Fire.dll'), $fireBytes) }
    if ($null -ne $backupBytes) { New-Item -ItemType Directory -Force -Path (Join-Path $dir 'backups\fire_dll') | Out-Null; [IO.File]::WriteAllBytes((Join-Path $dir 'backups\fire_dll\Fire.dll'), $backupBytes) }
    if ($NoSleepToo) { [IO.File]::WriteAllBytes((Join-Path $dir 'system\nosleep.dll'), (New-Object byte[] 0)) }
    return $dir
  }
  $junkFire = New-Object byte[] 4096
  (New-Object Random 7).NextBytes($junkFire)
  $stateCases = @(
    @{ Name = 'need'; Dir = (New-StateClient 'st_need' $orig $null) },
    @{ Name = 'nosleep'; Dir = (New-StateClient 'st_nosleep' $orig $null -NoSleepToo) },
    @{ Name = 'patched'; Dir = (New-StateClient 'st_patched' $patched $orig) },
    @{ Name = 'clean'; Dir = (New-StateClient 'st_clean' $patched $null) }
  )
  foreach ($case in $stateCases) {
    $shaBefore = Get-FileSha (Join-Path $case.Dir 'system\Fire.dll')
    $seen = Get-L2FireState -ClientDir $case.Dir
    $out = Invoke-Step $case.Dir @('-Check')
    $want = $checkLine[$case.Name]
    Check "Get-L2FireState $($case.Name) (Why '$($seen.Why)'); the real -Check on the same copy: $want, the file untouched" (($seen.State -eq $case.Name) -and (-not $seen.Why) -and ($out -match ('(?m)^' + [regex]::Escape($want) + '\r?$')) -and ($out -match ('SETUP 22 FINISHED \(check\): ' + [regex]::Escape($want))) -and ((Get-FileSha (Join-Path $case.Dir 'system\Fire.dll')) -eq $shaBefore))
  }
  $badBackupDir = New-StateClient 'st_clean_badbackup' $patched $junkFire
  $seen = Get-L2FireState -ClientDir $badBackupDir
  $out = Invoke-Step $badBackupDir @('-Check')
  Check "a backup that is not a PE: clean, Why says so ($($seen.Why)); -Check: the same log line, OK no nosleep import" (($seen.State -eq 'clean') -and ($seen.Why -match '^The backup .* is not readable: not a PE file') -and ($out -match 'The backup .* is not readable: not a PE file') -and ($out -match '(?m)^OK no nosleep import\r?$'))
  $noFileDir = New-StateClient 'st_nofile' $null $null
  $seen = Get-L2FireState -ClientDir $noFileDir
  $out = Invoke-Step $noFileDir @('-Check')
  Check "no Fire.dll: nofile ($($seen.Why)); -Check refuses as before (SETUP 22 FAILED: No ..., exit 1)" (($seen.State -eq 'nofile') -and ($seen.Why -match 'Fire\.dll') -and ($out -match 'SETUP 22 FAILED: No ') -and ($LASTEXITCODE -eq 1))
  $badDir = New-StateClient 'st_bad' $junkFire $null
  $seen = Get-L2FireState -ClientDir $badDir
  $out = Invoke-Step $badDir @('-Check')
  Check "Fire.dll not a PE: bad ($($seen.Why)); -Check refuses as before (SETUP 22 FAILED: not a PE file, exit 1)" (($seen.State -eq 'bad') -and ($seen.Why -match '^not a PE file') -and ($out -match 'SETUP 22 FAILED: not a PE file') -and ($LASTEXITCODE -eq 1))
  $heldFire = New-Object IO.FileStream((Join-Path $stateCases[0].Dir 'system\Fire.dll'), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
  try { $seen = $null; $threw = $false; try { $seen = Get-L2FireState -ClientDir $stateCases[0].Dir } catch { $threw = $true } } finally { $heldFire.Dispose() }
  Check "Fire.dll held by another program (FileShare.None): bad, no exception ($($seen.Why))" ((-not $threw) -and ($seen.State -eq 'bad') -and $seen.Why)
  $loneSetup = Join-Path $Work 'lone_setup'
  New-Item -ItemType Directory -Force -Path $loneSetup | Out-Null
  Copy-Item -LiteralPath $Step -Destination $loneSetup
  $loneFire = Join-Path $stateCases[0].Dir 'system\Fire.dll'
  $loneSha = Get-FileSha $loneFire
  $loneOut = ((& powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $loneSetup '22_client_fire_dll.ps1') -ClientDir $stateCases[0].Dir -LogFile $logPath) | Out-String)
  Check "step 22 without 22_client_fire_pe.ps1: SETUP 22 FAILED (file not found), exit 1, Fire.dll unchanged, no backup" (($loneOut -match 'SETUP 22 FAILED: setup\\22_client_fire_pe\.ps1 not found') -and ($LASTEXITCODE -eq 1) -and ((Get-FileSha $loneFire) -eq $loneSha) -and (-not (Test-Path -LiteralPath (Join-Path $stateCases[0].Dir 'backups'))))
  $stampsAfter = @($realLogs | ForEach-Object { Get-LogStamp $_ })
  Check "setup\logs of the project still not written after the state checks" (($stampsBefore -join '|') -eq ($stampsAfter -join '|'))

  "== Loading in a 32-bit process"
  $ps32 = 'C:\Windows\SysWOW64\WindowsPowerShell\v1.0\powershell.exe'
  $searchDir = Split-Path -Parent $FireDll
  if (-not (Test-Path -LiteralPath $ps32)) {
    $script:Skipped32 = "no 32-bit PowerShell ($ps32)"
    "  NOT EVALUATED  $($script:Skipped32)"
  } elseif (Test-Path -LiteralPath (Join-Path $searchDir $DllName)) {
    $script:Skipped32 = "$DllName is in $searchDir - the original loads there, the check tells nothing"
    "  NOT EVALUATED  $($script:Skipped32)"
  } else {
    $origDir = Join-Path $Work 'orig'
    $newDir = Join-Path $Work 'patched'
    New-Item -ItemType Directory -Force -Path $origDir, $newDir | Out-Null
    [IO.File]::WriteAllBytes((Join-Path $origDir 'Fire.dll'), $orig)
    [IO.File]::WriteAllBytes((Join-Path $newDir 'Fire.dll'), $patched)
    $probe = Join-Path $Work 'probe.ps1'
    $probeText = @(
      'param([string]$SearchDir, [string]$Target)',
      '$sig = ''[DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] public static extern bool SetDllDirectory(string path);',
      '[DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] public static extern IntPtr LoadLibraryEx(string path, IntPtr file, uint flags);''',
      '$k32 = Add-Type -MemberDefinition $sig -Name Loader -Namespace ClientFireTest -PassThru',
      '"BITS $([IntPtr]::Size * 8)"',
      '[void]$k32::SetDllDirectory($SearchDir)',
      '$handle = $k32::LoadLibraryEx($Target, [IntPtr]::Zero, 8)',
      '$code = [Runtime.InteropServices.Marshal]::GetLastWin32Error()',
      'if ($handle -ne [IntPtr]::Zero) { "LOADED" } else { "ERROR $code" }'
    )
    [IO.File]::WriteAllLines($probe, $probeText, [Text.Encoding]::ASCII)
    $loadOrig = (& $ps32 -NoProfile -ExecutionPolicy Bypass -File $probe -SearchDir $searchDir -Target (Join-Path $origDir 'Fire.dll')) | Out-String
    $loadNew = (& $ps32 -NoProfile -ExecutionPolicy Bypass -File $probe -SearchDir $searchDir -Target (Join-Path $newDir 'Fire.dll')) | Out-String
    $shortOrig = ($loadOrig.Trim() -split "\r?\n") -join ' / '
    $shortNew = ($loadNew.Trim() -split "\r?\n") -join ' / '
    Check "32-bit LoadLibraryEx of the original (search dir $searchDir): ERROR 126 [$shortOrig]" (($loadOrig -match 'BITS 32') -and ($loadOrig -match 'ERROR 126'))
    Check "32-bit LoadLibraryEx of the patched copy: loaded [$shortNew]" (($loadNew -match 'BITS 32') -and ($loadNew -match 'LOADED'))
  }
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
Check 'the input Fire.dll is untouched' ((Get-FileSha $FireDll) -eq $inputSha)
""
if ($script:Failed -gt 0) { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
if ($script:Skipped32) { "ALL OK, $($script:Checks) (NOT EVALUATED: 32-bit load - $($script:Skipped32))"; exit 2 }
"ALL OK, $($script:Checks)"
