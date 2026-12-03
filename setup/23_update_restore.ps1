# Step 23, putting a snapshot back (ADR-0010 sections 2, 8, 9). Dot-sourced by setup\23_update.ps1 together with 23_update_tree.ps1
# (whose helpers it uses: Invoke-L2Git, Get-L2Full, Get-L2FileHash, Move-L2File, Get-L2LinkOnPath, Get-L2FilesUnder ...); no
# top-level code here; it calls the Log of the script that loads it.
# What a snapshot is: backup\<tx>\tx.txt (key=value, written whole - a temporary file and a replace), manifest.txt (a line per move,
# written BEFORE the move), files\ (the old files), aside\ (what stood in the way of putting back), git_index, before_prev.txt;
# setup\logs\23_update_pending.txt (the pointer) names an open operation.
# Putting back never overwrites and never deletes a file of the project; it is idempotent - a run that stopped is simply run again.
# Lines of the log: == Putting back ==, "  < <path>" (a file goes back), == Putting back: git == (the files are back, git next).

# key=value files (tx.txt, the pointer, the record); $null - no file.
function Read-L2KeyFile {
  param($FilePath)
  if ((-not $FilePath) -or (-not [IO.File]::Exists($FilePath))) { return $null }
  $map = @{}
  foreach ($line in [IO.File]::ReadAllLines($FilePath)) {
    if ($line -match '^\s*([a-z_]+)\s*=\s*(.*?)\s*$') { $map[$Matches[1]] = $Matches[2] }
  }
  return $map
}

# A key=value file written whole: a temporary file next to it, then a replace - a killed run leaves the old file or the new one.
function Write-L2KeyFile {
  param($FilePath, $Lines)
  $temporary = "$FilePath.tmp"
  [IO.File]::WriteAllLines($temporary, [string[]]@($Lines), (New-Object Text.UTF8Encoding($false)))
  if ([IO.File]::Exists($FilePath)) { [IO.File]::Replace($temporary, $FilePath, [NullString]::Value) }
  else { [IO.File]::Move($temporary, $FilePath) }
}

# One key of an existing key=value file set (its line replaced, or added); no file - nothing is written.
function Set-L2KeyValue {
  param($FilePath, $KeyName, $KeyValue)
  if (-not [IO.File]::Exists($FilePath)) { return }
  $kept = @([IO.File]::ReadAllLines($FilePath) | Where-Object { $_ -notmatch "^\s*$KeyName\s*=" })
  Write-L2KeyFile $FilePath ($kept + "$KeyName=$KeyValue")
}

# The lines of manifest.txt; an unfinished last line (no line end - the run was killed while writing it) is skipped.
function Read-L2Manifest {
  param($ManifestFile)
  $entries = New-Object 'System.Collections.Generic.List[object]'
  if (-not [IO.File]::Exists($ManifestFile)) { return $entries.ToArray() }
  $text = [IO.File]::ReadAllText($ManifestFile, [Text.Encoding]::UTF8)
  $text = $text.Substring(0, $text.LastIndexOf("`n") + 1)
  foreach ($line in ($text -split "`n")) {
    $fields = $line.Split([char]9)
    if ($fields.Count -ne 5) { continue }
    $entries.Add(@{ Kind = $fields[0]; Reason = $fields[1]; Length = $fields[2]; Hash = $fields[3]; Path = $fields[4] })
  }
  return $entries.ToArray()
}

# setup\logs\23_update_pending.txt: backup=<rel>, op=rollback|zipundo; $null - no unfinished operation.
function Read-L2Pending {
  param($PointerPath)
  $map = Read-L2KeyFile $PointerPath
  if ((-not $map) -or (-not $map.backup)) { return $null }
  return $map
}

# A whole tx.txt names every key putting git back needs; an empty or cut one does not (git is then not touched).
function Test-L2TxWhole {
  param($Tx)
  if (-not $Tx) { return $false }
  foreach ($key in 'format', 'op', 'policy', 'git', 'head_kind', 'head_ref', 'head_sha', 'target_sha', 'target_ref', 'target_ref_before', 'index', 'record') {
    if (-not $Tx.ContainsKey($key)) { return $false }
  }
  return $true
}

# The end of a run whose snapshot could not be put back fully ($Failure - what Restore-L2Snapshot threw).
function Get-L2PutBackText {
  param($Reason, $Failure)
  $kind = Get-L2ErrorKind $Failure
  $what = Get-L2ErrorText $Failure
  if ($kind -eq 'broken') {
    return "$Reason; the files are back, but git metadata cannot be restored: the .git folder is broken ($what) - rename .git (the folder becomes a ZIP install) and delete setup\logs\23_update_pending.txt."
  }
  if ($kind -eq 'git') {
    return "$Reason; the files are back; git could not be set: $what. Run the update or the undo again - it sets git first."
  }
  if ($kind -eq 'notx') {
    return "$Reason; the files are back by manifest.txt, but git is not touched: $what. Look at the folder with git status (HEAD and the index may name the other version), then delete setup\logs\23_update_pending.txt."
  }
  if ($kind -in 'held', 'denied') {
    return "$Reason; putting the files back is not finished: $what. Close the programs that hold the files and run the update or the undo again - it finishes putting the files back first."
  }
  return "$Reason; putting the files back is not finished: $what. Run the update or the undo again - it finishes putting the files back first."
}

# A file that stands where the snapshot puts one back goes to aside\<path> (the name taken - <path>.~2, .~3 ...).
function Move-L2Aside {
  param($RootDir, $BackupDir, $RelPath)
  $target = Get-L2Full (Join-Path $BackupDir 'aside') $RelPath
  $free = $target
  for ($n = 2; [IO.File]::Exists($free) -or [IO.Directory]::Exists($free); $n++) { $free = "$target.~$n" }
  Move-L2File (Get-L2Full $RootDir $RelPath) $free
  Log "  aside: $RelPath"
}

# The path as the disk spells it (the case of every part); '' - not there.
function Get-L2ActualPath {
  param($RootDir, $RelPath)
  $dir = "$RootDir"
  $spelled = @()
  foreach ($part in @("$RelPath" -split '/')) {
    $found = @([IO.Directory]::GetFileSystemEntries($dir, $part))
    if ($found.Count -eq 0) { return '' }
    $spelled += [IO.Path]::GetFileName($found[0])
    $dir = $found[0]
  }
  return ($spelled -join '/')
}

# A file of the path (or its .~2, .~3 ... names) in aside\ with the hash of a "moved" line - where a lost file went; '' - none.
function Find-L2AsideCopy {
  param($BackupDir, $RelPath, $Hash)
  $first = Get-L2Full (Join-Path $BackupDir 'aside') $RelPath
  $name = $first
  for ($n = 2; [IO.File]::Exists($name); $n++) {
    if ((Get-L2FileHash $name) -eq $Hash) { return "backup\$(Split-Path -Leaf $BackupDir)\aside\$($name.Substring((Join-Path $BackupDir 'aside').Length + 1))" }
    $name = "$first.~$n"
  }
  return ''
}

# Steps 1-3 of putting a snapshot back: the new files to aside\, what stands on the way of the old ones to aside\, the old ones back.
# A "moved" line without its copy in files\ is a move that did not happen: the file in place is the real one and stays as it is.
# A link on a path is a stop. Only a file another program shares is tried again (3 times, 2 s apart); any other failure stops at once.
function Restore-L2Files {
  param($RootDir, $BackupDir, $Moved, $Added)
  $filesDir = Join-Path $BackupDir 'files'
  # A rename only by case (foo.txt -> Foo.txt): the "added" Foo.txt and the "moved" foo.txt are one file on the disk - once foo.txt is
  # back, a repeated run must not take it for the new file.
  $movedCase = New-Object 'System.Collections.Generic.Dictionary[string,string]' ([StringComparer]::OrdinalIgnoreCase)
  foreach ($entry in $Moved) { $movedCase[$entry.Path] = $entry.Path }
  for ($attempt = 0; ; $attempt++) {
    $problems = @()
    $kinds = @()
    # A link on a path: nothing is done for that entry at all (no aside, no move) - the stop names the link.
    $linked = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal)
    foreach ($entry in @($Added) + @($Moved)) {
      $link = Get-L2LinkOnPath $RootDir $entry.Path
      if ($link -and $linked.Add($entry.Path)) {
        $problems += "$($entry.Path) (a link stands at $link - remove the link, the folder it points to stays, and run again)"; $kinds += 'other'
      }
    }
    foreach ($entry in $Added) {
      if ($linked.Contains($entry.Path)) { continue }
      try {
        $place = Get-L2Full $RootDir $entry.Path
        if (-not [IO.File]::Exists($place)) { continue }
        if ($movedCase.ContainsKey($entry.Path) -and ((Get-L2ActualPath $RootDir $entry.Path) -ceq $movedCase[$entry.Path])) { continue }
        Move-L2Aside $RootDir $BackupDir $entry.Path
        Remove-L2EmptyParents $RootDir $entry.Path
      } catch { $problems += "$($entry.Path) ($(Get-L2ErrorText $_))"; $kinds += Get-L2ErrorKind $_ }
    }
    foreach ($entry in $Moved) {
      if ($linked.Contains($entry.Path) -or (-not [IO.File]::Exists((Get-L2Full $filesDir $entry.Path)))) { continue }
      try {
        $place = Get-L2Full $RootDir $entry.Path
        if ([IO.Directory]::Exists($place)) {
          foreach ($inner in (Get-L2FilesUnder $RootDir $entry.Path)) {
            if (Get-L2LinkOnPath $RootDir $inner) { throw "a link stands at $inner" }
            Move-L2Aside $RootDir $BackupDir $inner
          }
          Remove-L2EmptyDirs $place
        }
        $parts = @($entry.Path -split '/')
        for ($depth = 1; $depth -lt $parts.Count; $depth++) {
          $above = ($parts[0..($depth - 1)]) -join '/'
          if ([IO.File]::Exists((Get-L2Full $RootDir $above))) { Move-L2Aside $RootDir $BackupDir $above }
        }
      } catch { $problems += "$($entry.Path) ($(Get-L2ErrorText $_))"; $kinds += Get-L2ErrorKind $_ }
    }
    foreach ($entry in $Moved) {
      if ($linked.Contains($entry.Path)) { continue }
      try {
        $place = Get-L2Full $RootDir $entry.Path
        $saved = Get-L2Full $filesDir $entry.Path
        if (-not [IO.File]::Exists($saved)) {
          # No copy in files\: the move did not happen (the file in place is the real one) - or the file is back already.
          if ([IO.File]::Exists($place)) {
            if ($attempt -eq 0) { Log "  $(if ((Get-L2FileHash $place) -eq $entry.Hash) { 'in place already' } else { 'not moved - left as it is' }): $($entry.Path)" }
            continue
          }
          $lost = Find-L2AsideCopy $BackupDir $entry.Path $entry.Hash
          if ($lost) { throw "its file is in $lost, not in its place - move it back by hand" }
          if ($attempt -eq 0) { Log "  not moved - nothing there: $($entry.Path)" }
          continue
        }
        if ([IO.File]::Exists($place)) {
          if ((Get-L2FileHash $place) -eq $entry.Hash) { continue }
          Move-L2Aside $RootDir $BackupDir $entry.Path
        }
        Log "  < $($entry.Path)"
        Move-L2File $saved $place
      } catch { $problems += "$($entry.Path) ($(Get-L2ErrorText $_))"; $kinds += Get-L2ErrorKind $_ }
    }
    if ($problems.Count -eq 0) { return }
    $notHeld = @($kinds | Where-Object { $_ -ne 'held' })
    if (($notHeld.Count -gt 0) -or ($attempt -ge 3)) {
      $kind = if ($notHeld -contains 'other') { 'other' } elseif ($notHeld.Count -gt 0) { $notHeld[0] } else { 'held' }
      throw (New-L2Error "these files could not be put back: $($problems -join ', ')" $kind)
    }
    Log "  held (try $($attempt + 1) of 3): $($problems -join ', ')"
    Start-Sleep -Milliseconds 2000
  }
}

# The index of the snapshot back the way git writes it: index.lock made exclusively, written, closed, then renamed to index.
function Restore-L2Index {
  param($GitDir, $SavedIndex)
  $indexPath = Join-Path $GitDir 'index'
  $lockPath = "$indexPath.lock"
  $stream = $null
  try { $stream = New-Object IO.FileStream($lockPath, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None) }
  catch { throw (New-L2Error "the git index cannot be put back: $lockPath cannot be made ($(Get-L2ErrorText $_)) - another git program works in the folder; close it, or delete index.lock if none runs" 'other') }
  $written = $false
  try {
    $bytes = [IO.File]::ReadAllBytes($SavedIndex)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
    $written = $true
  } finally {
    $stream.Dispose()
    if (-not $written) { Remove-Item -LiteralPath $lockPath -Force -ErrorAction SilentlyContinue }
  }
  try {
    if ([IO.File]::Exists($indexPath)) { [IO.File]::Delete($indexPath) }
    [IO.File]::Move($lockPath, $indexPath)
  } catch { throw (New-L2Error "the git index cannot be put back: $(Get-L2ErrorText $_)" (Get-L2ErrorKind $_)) }
}

# Step 4 - git as it was: values are set, not changed step by step - a repeated run sets the same. A .git git cannot read (git=was) -
# kind broken: the files are back, the folder can go on only as a ZIP install. The index goes only when tx.txt says index=no.
function Restore-L2Git {
  param($RootDir, $BackupDir, $Tx)
  if ($Tx.git -eq 'made') {
    $gitPath = Join-Path $RootDir '.git'
    if (Test-Path -LiteralPath $gitPath) { Remove-Item -LiteralPath $gitPath -Recurse -Force -ErrorAction SilentlyContinue }
    if (Test-Path -LiteralPath $gitPath) { throw (New-L2Error "the .git folder made by the update could not be removed fully ($gitPath)" 'denied') }
    return
  }
  $probe = Invoke-L2Git $RootDir @('rev-parse', '--absolute-git-dir')
  if ($probe.Code -ne 0) { throw (New-L2Error "git: $(Get-L2FirstLine $probe.Err)" 'broken') }
  $gitDir = $probe.Out.Trim() -replace '/', '\'
  $indexPath = Join-Path $gitDir 'index'
  if ($Tx.index -eq 'yes') { Restore-L2Index $gitDir (Join-Path $BackupDir 'git_index') }
  elseif (($Tx.index -eq 'no') -and [IO.File]::Exists($indexPath)) {
    try { [IO.File]::Delete($indexPath) } catch { throw (New-L2Error "the git index cannot be removed: $(Get-L2ErrorText $_)" (Get-L2ErrorKind $_)) }
  }
  if ($Tx.target_ref -and ($Tx.target_ref -ne 'detached')) {
    $refArgs = if ($Tx.target_ref_before -eq 'none') { @('update-ref', '-d', $Tx.target_ref) } else { @('update-ref', $Tx.target_ref, $Tx.target_ref_before) }
    $exists = (Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', $Tx.target_ref)).Code -eq 0
    if (($Tx.target_ref_before -ne 'none') -or $exists) {
      $res = Invoke-L2Git $RootDir $refArgs
      if ($res.Code -ne 0) { throw (New-L2Error "git update-ref failed: $(Get-L2FirstLine $res.Err)" 'other') }
    }
  }
  $headArgs = if ($Tx.head_kind -eq 'detached') { @('update-ref', '--no-deref', 'HEAD', $Tx.head_sha) } else { @('symbolic-ref', 'HEAD', $Tx.head_ref) }
  $res = Invoke-L2Git $RootDir $headArgs
  if ($res.Code -ne 0) { throw (New-L2Error "git $($headArgs[0]) HEAD failed: $(Get-L2FirstLine $res.Err)" 'other') }
  $tempIndex = Join-Path $gitDir 'l2sp_update_index'
  if ([IO.File]::Exists($tempIndex)) { Remove-Item -LiteralPath $tempIndex -Force -ErrorAction SilentlyContinue }
}

# The folder back as the snapshot $BackupDir found it - the files (Restore-L2Files), then git (Restore-L2Git), then the record.
# After the files tx.txt gets restored=files: a run that stopped after that only sets git again (the files are not compared again -
# a file changed since then stays as it is). An empty or cut tx.txt: the files go back by the manifest, git is not touched, a stop
# (kind notx). $KeepRecord - the undo of a ZIP install: the record of the update stays for the end of the undo and gets undone=<time>.
# Returns the number of moved files of the snapshot.
function Restore-L2Snapshot {
  param($RootDir, $BackupDir, [switch]$KeepRecord)
  $backupRel = "backup\$(Split-Path -Leaf $BackupDir)"
  Log "`n== Putting back =="
  Log "  the snapshot $backupRel"
  $txFile = Join-Path $BackupDir 'tx.txt'
  $tx = Read-L2KeyFile $txFile
  $movedSeen = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal)
  $moved = @(); $added = @()
  foreach ($entry in @(Read-L2Manifest (Join-Path $BackupDir 'manifest.txt'))) {
    if (($entry.Kind -eq 'moved') -and $movedSeen.Add($entry.Path)) { $moved += $entry }
    elseif ($entry.Kind -eq 'added') { $added += $entry }
  }
  if ((-not $tx) -or ($tx.restored -ne 'files')) {
    Restore-L2Files $RootDir $BackupDir $moved $added
    if ([IO.File]::Exists($txFile)) { Set-L2KeyValue $txFile 'restored' 'files' } else { Write-L2KeyFile $txFile @('restored=files') }
  } else { Log "  the files were put back by an earlier run - only git is set now" }
  if (-not (Test-L2TxWhole $tx)) { throw (New-L2Error "$backupRel\tx.txt is missing, empty or cut" 'notx') }
  Log "`n== Putting back: git =="
  # The files are back: a failure from here on is git's own (its text says so, not "a program holds the files").
  try { Restore-L2Git $RootDir $BackupDir $tx }
  catch {
    if ((Get-L2ErrorKind $_) -eq 'broken') { throw }
    throw (New-L2Error (Get-L2ErrorText $_) 'git')
  }
  $logsDir = Join-Path $RootDir 'setup\logs'
  $recordFile = Join-Path $logsDir '23_update_before.txt'
  if ($KeepRecord) { Set-L2KeyValue $recordFile 'undone' (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') }
  else {
    $prevRecord = Join-Path $BackupDir 'before_prev.txt'
    if ([IO.File]::Exists($prevRecord)) { Copy-Item -LiteralPath $prevRecord -Destination $recordFile -Force -ErrorAction Stop }
    elseif ([IO.File]::Exists($recordFile)) { Remove-Item -LiteralPath $recordFile -Force -ErrorAction Stop }
  }
  $newDir = Join-Path $BackupDir 'new'
  if (Test-Path -LiteralPath $newDir) { Remove-Item -LiteralPath $newDir -Recurse -Force -ErrorAction SilentlyContinue }
  $PointerPath = Join-Path $logsDir '23_update_pending.txt'
  if ([IO.File]::Exists($PointerPath)) { Remove-Item -LiteralPath $PointerPath -Force -ErrorAction Stop }
  # state is for people only: a failure to write it is a line of the log, not a failure of putting back.
  try { Set-L2KeyValue $txFile 'state' 'back' } catch { Log "  tx.txt: state=back could not be written ($(Get-L2ErrorText $_))" }
  Log "  put back: $($moved.Count) files; new files moved to $backupRel\aside: $($added.Count)"
  return $moved.Count
}
