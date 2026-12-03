# Step 09 (03.12, owner's finding on a second PC): the record of a build - what went into the server, so that the wizard (step 4 "Bot
# module") sees when a rebuild is needed. The time of a file is not enough: a ZIP of GitHub gives every file the time of its commit, not
# of the unpacking, and a build made after that commit looked fresh; kb, the datapack overlay and the steps 09 / 10 were not looked at.
#  - the inputs of a build (Get-L2BuildInputs): every file under src\ (all folders), kb\*.json of the top level (as step 09 copies them),
#    setup\09_build_bots.ps1, 09_build_record.ps1, 10_server_rules.ps1, 10_rules_keep.ps1 (a missing one is not an input);
#  - the record: server\setup_state\bots_built.txt (UTF-8 without BOM, CRLF, fields by TAB, sorted ordinal, the first line "format<TAB>1"):
#      file <TAB> <path from the project folder, with \> <TAB> <length> <TAB> <LastWriteTimeUtc ticks> <TAB> <sha256, upper hex>
#    Step 09 takes it before the build and removes the old one (a build that stops leaves none), writes it at its very end. Written to
#    a temporary file, then replaced.
#  - the check (Compare-L2BuildRecord): same; changed - a file added or gone, another length, or another time and another content (the
#    hash is computed only when the time differs, once per state of a file - the memo); none - no record (built by an older step 09);
#    bad - unreadable, another format, a cut last line, a broken line. A file that cannot be read is changed. The check never throws.
# Dot-sourced by setup\09_build_bots.ps1 and setup\00_wizard.ps1 (functions only).

# The inputs: a dictionary (paths without regard to case) relative path -> FileInfo.
function Get-L2BuildInputs {
  param([string]$RootDir)
  $base = [IO.Path]::GetFullPath($RootDir).TrimEnd('\')
  $inputs = New-Object 'System.Collections.Generic.Dictionary[string,object]' ([StringComparer]::OrdinalIgnoreCase)
  $picked = @()
  $srcRoot = Join-Path $base 'src'
  if (Test-Path -LiteralPath $srcRoot -PathType Container) { $picked += @(Get-ChildItem -LiteralPath $srcRoot -Recurse -File -ErrorAction SilentlyContinue) }
  $kbRoot = Join-Path $base 'kb'
  if (Test-Path -LiteralPath $kbRoot -PathType Container) { $picked += @(Get-ChildItem -LiteralPath $kbRoot -Filter *.json -File -ErrorAction SilentlyContinue) }
  foreach ($stepName in '09_build_bots.ps1', '09_build_record.ps1', '10_server_rules.ps1', '10_rules_keep.ps1') {
    $stepFile = Join-Path $base "setup\$stepName"
    if (Test-Path -LiteralPath $stepFile -PathType Leaf) { $picked += @(Get-Item -LiteralPath $stepFile) }
  }
  foreach ($item in $picked) {
    if (-not $item) { continue }
    $inputs[$item.FullName.Substring($base.Length + 1)] = $item
  }
  return $inputs
}

# SHA-256 of a file, upper hex; throws when the file cannot be read.
function Get-L2BuildHash {
  param([string]$Path)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = New-Object IO.FileStream($Path, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    try { $digest = $hasher.ComputeHash($stream) } finally { $stream.Dispose() }
  } finally { $hasher.Dispose() }
  return ([BitConverter]::ToString($digest)).Replace('-', '')
}

# The record of the inputs as they are now: @{ Text; Count }. A file that cannot be read stops step 09 (a throw with its path).
function New-L2BuildRecord {
  param([string]$RootDir)
  $inputs = Get-L2BuildInputs $RootDir
  $rowList = New-Object 'System.Collections.Generic.List[string]'
  foreach ($inputRel in $inputs.Keys) {
    $item = $inputs[$inputRel]
    try { $fileSha = Get-L2BuildHash $item.FullName }
    catch { throw "Cannot read $inputRel for the build record - $($_.Exception.Message)" }
    $rowList.Add("file`t$inputRel`t$($item.Length)`t$($item.LastWriteTimeUtc.Ticks)`t$fileSha")
  }
  $sorted = $rowList.ToArray()
  [Array]::Sort($sorted, [StringComparer]::Ordinal)
  $builder = New-Object Text.StringBuilder
  [void]$builder.Append("format`t1`r`n")
  foreach ($row in $sorted) { [void]$builder.Append($row).Append("`r`n") }
  return @{ Text = $builder.ToString(); Count = $sorted.Count }
}

function Save-L2BuildRecord {
  param([string]$RecordPath, [string]$Text)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($RecordPath))
  $temp = $RecordPath + '.tmp'
  [IO.File]::WriteAllText($temp, $Text, (New-Object Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($RecordPath)) { [IO.File]::Replace($temp, $RecordPath, [NullString]::Value) } else { [IO.File]::Move($temp, $RecordPath) }
}

# @{ Why; Rows }: Why '' - read (Rows: relative path -> @(length, ticks, sha)); 'none' - no file; otherwise why it cannot be used.
function Read-L2BuildRecord {
  param([string]$RecordPath)
  $read = @{ Why = ''; Rows = (New-Object 'System.Collections.Generic.Dictionary[string,object]' ([StringComparer]::OrdinalIgnoreCase)) }
  if (-not (Test-Path -LiteralPath $RecordPath -PathType Leaf)) { $read.Why = 'none'; return $read }
  try { $content = (New-Object Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($RecordPath)) }
  catch { $read.Why = "it cannot be read: $($_.Exception.Message)"; return $read }
  $content = $content.TrimStart([char]0xFEFF)
  if (-not $content.EndsWith("`r`n")) { $read.Why = 'its last line is cut'; return $read }
  $lines = $content.Substring(0, $content.Length - 2).Split([string[]]@("`r`n"), [StringSplitOptions]::None)
  if ($lines[0] -cne "format`t1") { $read.Why = 'another format'; return $read }
  for ($n = 1; $n -lt $lines.Count; $n++) {
    $cells = $lines[$n].Split([char]9)
    $good = ($cells.Count -eq 5) -and ($cells[0] -ceq 'file') -and $cells[1] -and ($cells[2] -match '^\d{1,18}$') -and ($cells[3] -match '^\d{1,19}$') -and ($cells[4] -match '^[0-9A-Fa-f]{64}$')
    if (-not $good) { $read.Why = "line $($n + 1) is not a record"; return $read }
    if ($read.Rows.ContainsKey($cells[1])) { $read.Why = "line $($n + 1) repeats a file"; return $read }
    $read.Rows[$cells[1]] = @([long]$cells[2], [long]$cells[3], $cells[4].ToUpperInvariant())
  }
  return $read
}

# The project against the record: @{ State = same | changed | none | bad; Changed = sorted relative paths; Why = the reason of bad }.
# $Memo (a hashtable kept by the caller): "<full path>|<length>|<ticks>" -> sha; a file is hashed again only when it changes.
function Compare-L2BuildRecord {
  param([string]$RootDir, [string]$RecordPath, [hashtable]$Memo)
  $verdict = @{ State = 'same'; Changed = @(); Why = '' }
  if ($null -eq $Memo) { $Memo = @{} }
  try {
    $read = Read-L2BuildRecord $RecordPath
    if ($read.Why -eq 'none') { $verdict.State = 'none'; return $verdict }
    if ($read.Why) { $verdict.State = 'bad'; $verdict.Why = $read.Why; return $verdict }
    $inputs = Get-L2BuildInputs $RootDir
    $diff = New-Object 'System.Collections.Generic.List[string]'
    foreach ($inputRel in $read.Rows.Keys) { if (-not $inputs.ContainsKey($inputRel)) { $diff.Add($inputRel) } }
    foreach ($inputRel in $inputs.Keys) {
      $item = $inputs[$inputRel]
      if (-not $read.Rows.ContainsKey($inputRel)) { $diff.Add($inputRel); continue }
      $row = $read.Rows[$inputRel]
      if ($item.Length -ne $row[0]) { $diff.Add($inputRel); continue }
      $ticks = $item.LastWriteTimeUtc.Ticks
      if ($ticks -eq $row[1]) { continue }
      $memoKey = "$($item.FullName)|$($item.Length)|$ticks"
      $fileSha = $Memo[$memoKey]
      if (-not $fileSha) {
        try { $fileSha = Get-L2BuildHash $item.FullName } catch { $diff.Add($inputRel); continue }
        $Memo[$memoKey] = $fileSha
      }
      if ($fileSha -ne $row[2]) { $diff.Add($inputRel) }
    }
    if ($diff.Count -gt 0) {
      $sorted = $diff.ToArray()
      [Array]::Sort($sorted, [StringComparer]::Ordinal)
      $verdict.State = 'changed'
      $verdict.Changed = $sorted
    }
  } catch {
    $verdict.State = 'bad'
    $verdict.Changed = @()
    $verdict.Why = "the check failed: $($_.Exception.Message)"
  }
  return $verdict
}
