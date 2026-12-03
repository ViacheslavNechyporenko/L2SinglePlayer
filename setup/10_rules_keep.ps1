# Steps 09 and 10 (02.12, ADR-0011): they set only what the project set itself - a value or a file the user changed is kept.
#  - the record: server\setup_state\rules_written.txt (UTF-8 without BOM, CRLF, fields by TAB, sorted, the first line "format<TAB>1"):
#      ini  <TAB> <path from server\, lower case> <TAB> <key> <TAB> <value>    - the value the project left in the server's file;
#      file <TAB> <path from server\, lower case> <TAB> <length> <TAB> <sha256> - a file as the project left it;
#      flag <TAB> reset09 <TAB> 1                                              - step 10 -ResetRules asks step 09 to set its keys again.
#    Unreadable, another format, a cut last line = no record (a log line, not an error). Written to a temporary file, then replaced.
#  - a key (Set-L2Rule): the core tree's copy (<DistDir>\<Rel>) always gets the project's value and is the second witness of what the
#    project wrote last time; the server's value is replaced only when it is the project's (the record, the core copy, -Was) or in a reset.
#    A value taken as the project's by the core copy while the record of the key differs - the ini goes to user_edits first.
#  - a file put on the server (Install-L2File): a file the user changed goes to server\backup\user_edits_<time>\ before it is replaced;
#    without a mark only a file equal to the stock (<DistDir>\<Rel>, the core tree's datapack) is replaced without a copy.
#  - a datapack file edited in place (Protect-L2Edit / Set-L2Mark): the edit of the project is a script block text -> text; a file the edit
#    does not change is the project's; otherwise it is the project's when it is as the mark says or - without a mark - the stock or the stock
#    with the edit; any other file is the user's and is not edited (-ResetRules: a copy, then the edit).
#  - a file that cannot be read (held by a program) stops the step: "the file is held by a program".
# Dot-sourced by setup\09_build_bots.ps1 and setup\10_server_rules.ps1 (functions only); the functions call the Log function of the step.

function Open-L2Keep {
  param([string]$Server, [string]$DistDir, [string]$Step, [switch]$Reset)
  $serverDir = [IO.Path]::GetFullPath($Server).TrimEnd('\')
  $stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
  $script:L2Keep = @{
    Server = $serverDir; DistDir = ''; Reset = [bool]$Reset; Stamp = $stamp; Kept = 0; Saved = 0
    File = (Join-Path $serverDir 'setup_state\rules_written.txt'); EditDir = (Join-Path $serverDir ('backup\user_edits_' + $stamp))
    Rows = (New-Object 'System.Collections.Generic.Dictionary[string,object]' ([StringComparer]::OrdinalIgnoreCase))
    Copied = (New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase))
    Missing = (New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase))
  }
  if ($DistDir) { $script:L2Keep.DistDir = [IO.Path]::GetFullPath($DistDir).TrimEnd('\') }
  $why = Read-L2KeepFile
  if ($why) {
    if ($why -ne 'none') { Log "The record server\setup_state\rules_written.txt cannot be used ($why) - taken as no record." }
    Log "No record of earlier runs (server\setup_state\rules_written.txt): a value that differs from the core tree's copy is taken as yours."
  }
  if (($Step -eq '09') -and $script:L2Keep.Rows.ContainsKey('flag|reset09')) {
    $script:L2Keep.Reset = $true
    [void]$script:L2Keep.Rows.Remove('flag|reset09')
    Log "Reset asked by setup\10_server_rules.bat -ResetRules: the project's values of this step are set again."
  } elseif (($Step -eq '10') -and $Reset) {
    $script:L2Keep.Rows['flag|reset09'] = @('flag', 'reset09', '1')
    Log "Reset (-ResetRules): the project's values are set again; a file is copied to server\backup\user_edits_$stamp first. Step 09 resets its own at the next build."
  }
}

# '' - the record is read; otherwise why there is none ('none' - no file).
function Read-L2KeepFile {
  param()
  if (-not (Test-Path -LiteralPath $script:L2Keep.File -PathType Leaf)) { return 'none' }
  try { $content = (New-Object Text.UTF8Encoding($false, $true)).GetString([IO.File]::ReadAllBytes($script:L2Keep.File)) }
  catch { return "it cannot be read: $($_.Exception.Message)" }
  $content = $content.TrimStart([char]0xFEFF)
  if (-not $content.EndsWith("`r`n")) { return 'its last line is cut' }
  $lines = $content.Substring(0, $content.Length - 2).Split([string[]]@("`r`n"), [StringSplitOptions]::None)
  if ($lines[0] -cne "format`t1") { return 'another format' }
  $found = New-Object 'System.Collections.Generic.Dictionary[string,object]' ([StringComparer]::OrdinalIgnoreCase)
  for ($n = 1; $n -lt $lines.Count; $n++) {
    $cells = $lines[$n].Split([char]9)
    if (($cells[0] -ceq 'ini') -and ($cells.Count -ge 4) -and $cells[1] -and $cells[2]) {
      $found["ini|$($cells[1])|$($cells[2])"] = @('ini', $cells[1], $cells[2], ($cells[3..($cells.Count - 1)] -join "`t"))
    } elseif (($cells[0] -ceq 'file') -and ($cells.Count -eq 4) -and $cells[1] -and ($cells[2] -match '^\d+$') -and ($cells[3] -match '^[0-9A-Fa-f]{64}$')) {
      $found["file|$($cells[1])"] = @('file', $cells[1], $cells[2], $cells[3])
    } elseif (($cells[0] -ceq 'flag') -and ($cells.Count -eq 3) -and $cells[1]) {
      $found["flag|$($cells[1])"] = @('flag', $cells[1], $cells[2])
    } else { return "line $($n + 1) is not a record" }
  }
  $script:L2Keep.Rows = $found
  return ''
}

function Save-L2Keep {
  param()
  if (-not $script:L2Keep) { return }
  $rowList = New-Object 'System.Collections.Generic.List[string]'
  foreach ($cells in $script:L2Keep.Rows.Values) { $rowList.Add(($cells -join "`t")) }
  $sorted = $rowList.ToArray()
  [Array]::Sort($sorted, [StringComparer]::Ordinal)
  $builder = New-Object Text.StringBuilder
  [void]$builder.Append("format`t1`r`n")
  foreach ($row in $sorted) { [void]$builder.Append($row).Append("`r`n") }
  $target = $script:L2Keep.File
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))
  $temp = $target + '.tmp'
  [IO.File]::WriteAllText($temp, $builder.ToString(), (New-Object Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($target)) { [IO.File]::Replace($temp, $target, [NullString]::Value) } else { [IO.File]::Move($temp, $target) }
}

# The value of a key as java.util.Properties reads it: the last line of the key, its "\" + line break + indent joined, trimmed; $null - no key.
function Get-L2IniValue {
  param([string]$Text, [string]$Key)
  $hits = [regex]::Matches($Text, '(?m)^[ \t]*' + [regex]::Escape($Key) + '[ \t]*=[ \t]*((?:[^\r\n]*\\\r?\n)*[^\r\n]*)')
  if ($hits.Count -eq 0) { return $null }
  return ([regex]::Replace($hits[$hits.Count - 1].Groups[1].Value, '\\\r?\n[ \t]*', '')).Trim()
}

# Every line of the key (with its continued lines) becomes one line "<Key> = <Value>"; the line break after it is kept, comments are not touched.
function Set-L2IniValue {
  param([string]$Text, [string]$Key, [string]$Value)
  $pattern = '(?m)^[ \t]*' + [regex]::Escape($Key) + '[ \t]*=[ \t]*(?:[^\r\n]*\\\r?\n)*[^\r\n]*'
  return [regex]::Replace($Text, $pattern, ($Key + ' = ' + $Value).Replace('$', '$$'))
}

function Read-L2Text {
  param([string]$Path)
  $raw = [IO.File]::ReadAllBytes($Path)
  $hasBom = ($raw.Length -ge 3) -and ($raw[0] -eq 0xEF) -and ($raw[1] -eq 0xBB) -and ($raw[2] -eq 0xBF)
  $skip = 0
  if ($hasBom) { $skip = 3 }
  return @{ Text = [Text.Encoding]::UTF8.GetString($raw, $skip, $raw.Length - $skip); Bom = $hasBom }
}

function Write-L2Text {
  param([string]$Path, [string]$Text, [bool]$Bom)
  [IO.File]::WriteAllText($Path, $Text, (New-Object Text.UTF8Encoding($Bom)))
}

function Test-L2Same {
  param($Left, $Right)
  return [string]::Equals(([string]$Left).Trim(), ([string]$Right).Trim(), [StringComparison]::OrdinalIgnoreCase)
}

# One key: written | same | kept | absent (no key; -Must throws) | nofile. -Was: the project's earlier values of the key (they count as
# the project's when there is no record). -Show: what the log says instead of a long value. -ServerOnly: no copy in the core tree.
function Set-L2Rule {
  param([string]$Rel, [string]$Key, [string]$Value, [string[]]$Was = @(), [string]$Show = '', [switch]$Must, [switch]$ServerOnly)
  $keep = $script:L2Keep
  if (-not $keep) { throw 'Set-L2Rule: Open-L2Keep was not called' }
  $shown = $Value
  if ($Show) { $shown = $Show }
  $relLower = $Rel.ToLowerInvariant()
  $distValue = $null
  if ((-not $ServerOnly) -and $keep.DistDir) {
    $distFile = Join-Path $keep.DistDir $Rel
    if (Test-Path -LiteralPath $distFile -PathType Leaf) {
      $distRead = Read-L2Text $distFile
      $distValue = Get-L2IniValue $distRead.Text $Key
      if (($null -eq $distValue) -and $Must) { throw "key $Key not found in $distFile (Mobius changed?) - tell Claude." }
      if ($null -ne $distValue) {
        $distNew = Set-L2IniValue $distRead.Text $Key $Value
        if ($distNew -cne $distRead.Text) { Write-L2Text $distFile $distNew $distRead.Bom }
      }
    } elseif ($keep.Missing.Add($distFile)) { Log "  not found: $distFile" }
  }
  $srvFile = Join-Path $keep.Server $Rel
  if (-not (Test-Path -LiteralPath $srvFile -PathType Leaf)) {
    if ((-not $ServerOnly) -and $keep.Missing.Add($srvFile)) { Log "  not found: $srvFile" }
    return 'nofile'
  }
  $srvRead = Read-L2Text $srvFile
  $cur = Get-L2IniValue $srvRead.Text $Key
  if ($null -eq $cur) {
    if ($Must) { throw "key $Key not found in $srvFile (Mobius changed?) - tell Claude." }
    Log "  $Key is not in $srvFile - skipped"
    return 'absent'
  }
  $rowId = "ini|$relLower|$Key"
  $memValue = $null
  if ($keep.Rows.ContainsKey($rowId)) { $memValue = [string]$keep.Rows[$rowId][3] }
  if (Test-L2Same $cur $Value) {
    $keep.Rows[$rowId] = @('ini', $relLower, $Key, $Value.Trim())
    Log "  $Key already $shown"
    return 'same'
  }
  $byMem = ($null -ne $memValue) -and (Test-L2Same $cur $memValue)
  $byDist = ($null -ne $distValue) -and (Test-L2Same $cur $distValue)
  $byWas = $false
  if ($null -eq $memValue) { foreach ($old in @($Was)) { if (($null -ne $old) -and (Test-L2Same $cur $old)) { $byWas = $true } } }
  if ($keep.Reset -or $byMem -or $byDist -or $byWas) {
    # 02.12 (review): the record of the key differs and the core copy alone takes the value as the project's - a stale witness may be
    # wrong, the file is saved first (once a run). No record of the key - no copy (a first run, a clean install).
    if ($keep.Reset -or ($byDist -and ($null -ne $memValue) -and -not $byMem)) {
      $copy = Save-L2UserEditOnce $srvFile
      if ($copy) { Log "  ${Rel}: a copy is saved to $copy" }
    }
    Write-L2Text $srvFile (Set-L2IniValue $srvRead.Text $Key $Value) $srvRead.Bom
    $keep.Rows[$rowId] = @('ini', $relLower, $Key, $Value.Trim())
    Log "  $Key = $shown"
    return 'written'
  }
  $keep.Kept++
  $yours = "your value $cur"
  if ($Show) { $yours = 'your value' }
  if (($null -eq $memValue) -and ($null -eq $distValue)) { Log "  ${Key}: $yours is kept (nothing to compare with; the project's is $shown)" }
  else { Log "  ${Key}: $yours is kept (the project's is $shown)" }
  if (($null -eq $memValue) -and ($null -ne $distValue)) { $keep.Rows[$rowId] = @('ini', $relLower, $Key, $distValue) }
  return 'kept'
}

# The SHA-256 of a file (upper-case hex, as Get-FileHash); a file that cannot be read stops the step - it is never taken for the user's
# edit. "held by a program" only for a sharing violation (0x80070020 / 0x80070021); any other error says its own cause (no rights...).
function Get-L2Sha {
  param([string]$Path)
  $stream = $null
  $hasher = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = New-Object IO.FileStream($Path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    return [BitConverter]::ToString($hasher.ComputeHash($stream)).Replace('-', '')
  } catch {
    $cause = $_.Exception
    $shared = $false
    for ($inner = $cause; $inner; $inner = $inner.InnerException) {
      if (($inner.HResult -eq -2147024864) -or ($inner.HResult -eq -2147024863)) { $shared = $true }
      $cause = $inner
    }
    if ($shared) { throw "Cannot read $Path - the file is held by a program (close it, then run this step again)" }
    throw "Cannot read $Path - $($cause.Message)"
  } finally {
    if ($stream) { $stream.Dispose() }
    $hasher.Dispose()
  }
}

# "<length><TAB><sha256>" of a file; $null - no file.
function Get-L2FileMark {
  param([string]$Path)
  if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $null }
  return "$((Get-Item -LiteralPath $Path -Force).Length)`t$(Get-L2Sha $Path)"
}

# Two files with the same content - byte for byte or as text with CRLF taken as LF (the core tree's checkout and the server's zip may differ).
function Test-L2SameFile {
  param([string]$Left, [string]$Right)
  if (((Get-Item -LiteralPath $Left -Force).Length -eq (Get-Item -LiteralPath $Right -Force).Length) -and ((Get-L2Sha $Left) -eq (Get-L2Sha $Right))) { return $true }
  return ((Read-L2Text $Left).Text.Replace("`r`n", "`n") -ceq (Read-L2Text $Right).Text.Replace("`r`n", "`n"))
}

# The path of a file from server\.
function Get-L2Rel {
  param([string]$Path)
  $full = [IO.Path]::GetFullPath($Path)
  $prefix = $script:L2Keep.Server + '\'
  if ($full.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { return $full.Substring($prefix.Length) }
  return ('outside\' + [IO.Path]::GetFileName($full))
}

# A copy of a server file in server\backup\user_edits_<time>\<path from server\>; a copy that fails stops the step before any replace.
function Save-L2UserEdit {
  param([string]$Path)
  $copy = Join-Path $script:L2Keep.EditDir (Get-L2Rel $Path)
  try {
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($copy))
    Copy-Item -LiteralPath $Path -Destination $copy -Force -ErrorAction Stop
  } catch { throw "Cannot save a copy of $Path to $copy - $($_.Exception.Message) (the file is not replaced)" }
  $script:L2Keep.Saved++
  return $copy
}

# The same, once a run for a file ('' - already copied in this run): before the first write into it.
function Save-L2UserEditOnce {
  param([string]$Path)
  if (-not $script:L2Keep.Copied.Add((Get-L2Rel $Path).ToLowerInvariant())) { return '' }
  return (Save-L2UserEdit $Path)
}

# Puts Src in place of Dst (Rel - from server\). FirstCopy - the copy of the original that is made once (data_backup_l2bot); '' - none.
# Returns new | same | replaced | saved (the old Dst went to user_edits first).
function Install-L2File {
  param([string]$Src, [string]$Dst, [string]$Rel, [string]$FirstCopy = '')
  $keep = $script:L2Keep
  $relLower = $Rel.ToLowerInvariant()
  $rowId = "file|$relLower"
  $srcLen = (Get-Item -LiteralPath $Src -Force).Length
  $srcSha = Get-L2Sha $Src
  $mark = $null
  if ($keep.Rows.ContainsKey($rowId)) { $mark = $keep.Rows[$rowId] }
  $result = 'new'
  if (Test-Path -LiteralPath $Dst -PathType Leaf) {
    $dstLen = (Get-Item -LiteralPath $Dst -Force).Length
    $dstSha = Get-L2Sha $Dst   # always: a held file stops here and is never taken for the user's edit
    if (($dstLen -eq $srcLen) -and ($dstSha -eq $srcSha)) {
      $keep.Rows[$rowId] = @('file', $relLower, "$srcLen", $srcSha)
      return 'same'
    }
    $firstMissing = $FirstCopy -and -not (Test-Path -LiteralPath $FirstCopy)
    if ($null -ne $mark) {
      if (("$dstLen" -eq $mark[2]) -and ($dstSha -eq $mark[3])) { $result = 'replaced' }
      else { $copy = Save-L2UserEdit $Dst; Log "  ${Rel}: your edited file is saved to $copy - the project's version is put in its place"; $result = 'saved' }
    } else {
      # 02.12 (review): without a mark only the stock file (the core tree's datapack, never installed over yet) is replaced without a copy.
      $stock = ''
      if ($keep.DistDir) { $stock = Join-Path $keep.DistDir $Rel }
      if ($firstMissing -and $stock -and (Test-Path -LiteralPath $stock -PathType Leaf) -and (Test-L2SameFile $Dst $stock)) { $result = 'replaced' }
      else { $copy = Save-L2UserEdit $Dst; Log "  ${Rel}: no record of what was installed - your edited file is saved to $copy"; $result = 'saved' }
    }
    if ($firstMissing) {
      [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FirstCopy))
      Copy-Item -LiteralPath $Dst -Destination $FirstCopy -Force -ErrorAction Stop
      Log "  backup  $Rel"
    }
  }
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Dst))
  Copy-Item -LiteralPath $Src -Destination $Dst -Force -ErrorAction Stop
  $keep.Rows[$rowId] = @('file', $relLower, "$srcLen", $srcSha)
  return $result
}

# Before an edit in place. Edit - the project's edit: a script block that takes the text of the file and returns the new text.
# Returns @{ State; Text; Bom }: same (the edit changes nothing - the file is the project's, marked), edit (write Text, then Set-L2Mark),
# kept (the user's file - not edited, a log line). The project's: as the mark says; without a mark - the stock (<DistDir>\<Rel>) or the
# stock with the edit. -ResetRules: a copy in user_edits, then edit.
function Protect-L2Edit {
  param([string]$Path, [string]$Show, [scriptblock]$Edit)
  $editRel = Get-L2Rel $Path
  $rowId = 'file|' + $editRel.ToLowerInvariant()
  $now = Get-L2FileMark $Path
  $curRead = Read-L2Text $Path
  try { $newText = [string](& $Edit $curRead.Text) } catch { throw "${editRel}: $($_.Exception.Message)" }
  $plan = @{ State = 'edit'; Text = $newText; Bom = $curRead.Bom }
  if ($newText -ceq $curRead.Text) {
    Set-L2Mark $Path
    $plan.State = 'same'
    return $plan
  }
  if ($script:L2Keep.Reset) {
    $copy = Save-L2UserEdit $Path
    Log "  ${editRel}: a copy is saved to $copy"
    return $plan
  }
  if ($script:L2Keep.Rows.ContainsKey($rowId)) {
    $mark = $script:L2Keep.Rows[$rowId]
    if ($now -eq "$($mark[2])`t$($mark[3])") { return $plan }
  } elseif ($script:L2Keep.DistDir) {
    $stock = Join-Path $script:L2Keep.DistDir $editRel
    if (Test-Path -LiteralPath $stock -PathType Leaf) {
      $curFlat = $curRead.Text.Replace("`r`n", "`n")
      $stockText = (Read-L2Text $stock).Text
      if ($curFlat -ceq $stockText.Replace("`r`n", "`n")) { return $plan }
      $stockEdited = $null
      try { $stockEdited = [string](& $Edit $stockText) } catch { $stockEdited = $null }
      if (($null -ne $stockEdited) -and ($curFlat -ceq $stockEdited.Replace("`r`n", "`n"))) { return $plan }
    }
  }
  $script:L2Keep.Kept++
  Log "  ${editRel}: your edited version is kept (the project would set $Show)"
  $plan.State = 'kept'
  return $plan
}

# After an edit in place: the file as the project left it.
function Set-L2Mark {
  param([string]$Path)
  $now = Get-L2FileMark $Path
  if ($null -eq $now) { return }
  $markRel = (Get-L2Rel $Path).ToLowerInvariant()
  $parts = $now.Split([char]9)
  $script:L2Keep.Rows["file|$markRel"] = @('file', $markRel, $parts[0], $parts[1])
}

function Write-L2KeepSummary {
  param()
  if (-not $script:L2Keep) { return }
  $summary = "Your values kept: $($script:L2Keep.Kept). Your edited files saved: $($script:L2Keep.Saved)"
  if ($script:L2Keep.Saved -gt 0) { $summary += ' -> server\backup\user_edits_' + $script:L2Keep.Stamp }
  Log ($summary + '.')
}
