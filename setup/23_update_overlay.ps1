# Step 23, the datapack overlay and the build owed by an operation (owner's quiz 03.12, ADR-0021). Dot-sourced by
# setup\23_update.ps1 together with 23_update_tree.ps1, 23_update_restore.ps1 and 23_world.ps1 - only functions here, no top-level
# code; it calls the Log of the script that loads it and the helpers of the engine and of the restore (Invoke-L2Git, Split-L2Zero,
# Get-L2Short, Get-L2FirstLine, Get-L2ErrorText, Get-L2Full, Get-L2LinkOnPath, Move-L2File, Get-L2FileHash, Read-L2KeyFile,
# Set-L2KeyValue).
# The overlay: every file of the old src\datapack the new version has not is moved from server\game\data to
# backup\<tx>\overlay_removed and its original from server\game\data_backup_l2bot put back (Move-L2OverlayGone); tx.txt of the snapshot
# says overlay=pending from the switch on, done / left:<N> after it (Invoke-L2Overlay), skipped when the project left that version;
# every -Branch run first finishes the overlay of the last finished operation (Get-L2LastDone, Resume-L2Overlay). What is left is
# told by Get-L2OverlayLeft.
# The build owed: tx.txt build=pending from the switch on, build=done after a step 09 started by step 23 finished (Get-L2BuildDue,
# Set-L2BuildDone); a build record server\setup_state\bots_built.txt newer than the operation counts as its build.
# Lines of the log: == Datapack overlay: N file(s) ... ==, "  moved to ...", "  not on the server: ...", "  cannot move ...".

# Owner's quiz 03.12: an overlay file the new version has not stays on the server by itself (step 10 only copies src\datapack over
# server\game\data), and one script of the datapack that does not compile leaves the server without every script. Every path of
# src/datapack in the old commit and not in the new one (git ls-tree; the case does not count): server\game\data\<path> is moved to
# <the snapshot>\overlay_removed\<path>, and its original from server\game\data_backup_l2bot (saved once by step 10) is put back
# with no moment without a file: the original is copied to <path>.l2stock.tmp first, then the overlay file moves away, then the
# .tmp is renamed into place - a killed run leaves the old file or the original (and a .tmp the next run removes; a failed step
# removes its .tmp at once, or names it for removal by hand). Run again
# on the same snapshot (Resume-L2Overlay) it finishes what an earlier run left. Each path is a line of the log. A failure of git
# ls-tree is an exception (the overlay is not checked). Returns @{ Stuck = the paths that could not be moved (game\data\...);
# NoStock = the paths moved away whose original did not come back (relative to game\data) }.
function Move-L2OverlayGone {
  param($RootDir, $OldSha, $NewSha, $BackupDir, $BackupRel)
  $moved = @{ Stuck = @(); NoStock = @() }
  $lists = @()
  foreach ($commit in $OldSha, $NewSha) {
    $listed = Invoke-L2Git $RootDir @('ls-tree', '-r', '-z', '--name-only', $commit, '--', 'src/datapack')
    if ($listed.Code -ne 0) { throw "the datapack overlay of $(Get-L2Short $commit) could not be listed (git ls-tree: $(Get-L2FirstLine $listed.Err))" }
    $lists += , @(Split-L2Zero $listed.Out)
  }
  $kept = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
  foreach ($path in $lists[1]) { [void]$kept.Add($path) }
  $gone = @($lists[0] | Where-Object { $_.StartsWith('src/datapack/') -and (-not $kept.Contains($_)) })
  if ($gone.Count -eq 0) { Log "`nDatapack overlay: no file of the old src\datapack is gone from the new version."; return $moved }
  Log "`n== Datapack overlay: $($gone.Count) file(s) of the old src\datapack are not in the new version =="
  $dataDir = Join-Path $RootDir 'server\game\data'
  $stockDir = Join-Path $RootDir 'server\game\data_backup_l2bot'
  $asideDir = Join-Path $BackupDir 'overlay_removed'
  foreach ($path in $gone) {
    $rel = $path.Substring('src/datapack/'.Length)
    $shown = "game\data\$($rel -replace '/', '\')"
    $place = Get-L2Full $dataDir $rel
    $aside = Get-L2Full $asideDir $rel
    $stock = Get-L2Full $stockDir $rel
    $stockTmp = "$place.l2stock.tmp"
    try {
      $link = Get-L2LinkOnPath $dataDir $rel
      if ($link) { throw "a link (a junction or a symbolic link) stands at game\data\$($link -replace '/', '\')" }
      $hasStock = [IO.File]::Exists($stock)
      if ([IO.File]::Exists($place) -and [IO.File]::Exists($aside)) {
        # An earlier run moved it away already: what stands there now must be the original it put back.
        if ($hasStock -and ((Get-L2FileHash $place) -eq (Get-L2FileHash $stock))) {
          Log "  moved to $BackupRel\overlay_removed earlier, the original from game\data_backup_l2bot is in place: $shown"
          continue
        }
        throw "$BackupRel\overlay_removed has this file already, and another one stands in game\data"
      }
      if ((-not [IO.File]::Exists($place)) -and (-not [IO.File]::Exists($aside))) {
        Log "  not on the server: $shown"
        continue
      }
      $copiedNow = $false
      if ([IO.File]::Exists($place)) {
        if ($hasStock) { [IO.File]::Copy($stock, $stockTmp, $true); $copiedNow = $true }
        Move-L2File $place $aside
      }
      if ($hasStock) {
        # A .tmp left by an earlier run may be cut - the original is copied again (the .tmp is never trusted).
        if (-not $copiedNow) { [IO.File]::Copy($stock, $stockTmp, $true) }
        [IO.File]::Move($stockTmp, $place)
        Log "  moved to $BackupRel\overlay_removed, the original put back from game\data_backup_l2bot: $shown"
      } else {
        Log "  moved to $BackupRel\overlay_removed: $shown"
      }
    } catch {
      $why = Get-L2ErrorText $_
      if ([IO.File]::Exists($aside) -and (-not [IO.File]::Exists($place))) {
        Log "  moved to $BackupRel\overlay_removed, but the original could not be put back from game\data_backup_l2bot ($why): $shown"
        $moved.NoStock += ($rel -replace '/', '\')
      } else {
        Log "  cannot move ${shown}: $why"
        $moved.Stuck += $shown
      }
    } finally {
      # A copy of the original left beside the file (made by this run and not renamed, or left by an earlier run) goes in the same
      # run; one that cannot go is named for removal by hand.
      if ([IO.File]::Exists($stockTmp)) {
        try { [IO.File]::Delete($stockTmp) }
        catch {
          Log "  cannot remove ${shown}.l2stock.tmp: $(Get-L2ErrorText $_)"
          $moved.Stuck += "$shown.l2stock.tmp"
        }
      }
    }
  }
  return $moved
}

# The overlay of one snapshot (Move-L2OverlayGone) and its mark in tx.txt: overlay=done, overlay=left:<N> (N files left), or
# overlay=pending kept when it could not be checked (git ls-tree failed) - never an exception. Returns @{ Checked; Stuck; NoStock;
# Why (the reason it was not checked); BackupRel }.
function Invoke-L2Overlay {
  param($RootDir, $BackupDir, $BackupRel, $OldSha, $NewSha)
  $txFile = Join-Path $BackupDir 'tx.txt'
  $done = [pscustomobject]@{ Checked = $false; Stuck = @(); NoStock = @(); Why = ''; BackupRel = $BackupRel }
  try {
    $moved = Move-L2OverlayGone $RootDir $OldSha $NewSha $BackupDir $BackupRel
    $done.Checked = $true
    $done.Stuck = @($moved.Stuck)
    $done.NoStock = @($moved.NoStock)
  } catch {
    $done.Why = Get-L2ErrorText $_
    Log "`nDatapack overlay: not checked - $($done.Why) (tx.txt of $BackupRel keeps overlay=pending: the next run of this step does it)."
    try { Set-L2KeyValue $txFile 'overlay' 'pending' } catch { Log "  tx.txt: overlay=pending could not be written ($(Get-L2ErrorText $_))" }
    return $done
  }
  $leftCount = $done.Stuck.Count + $done.NoStock.Count
  $mark = if ($leftCount -gt 0) { "left:$leftCount" } else { 'done' }
  try { Set-L2KeyValue $txFile 'overlay' $mark } catch { Log "  tx.txt: overlay=$mark could not be written ($(Get-L2ErrorText $_))" }
  return $done
}

# The last finished operation of this step (backup\update_* or backup\undo_* whose tx.txt says state=done), the newest by its time:
# @{ Dir; Rel; Time; Tx }; $null - none.
function Get-L2LastDone {
  param($RootDir)
  $backupRoot = Join-Path $RootDir 'backup'
  if (-not [IO.Directory]::Exists($backupRoot)) { return $null }
  $finished = @()
  foreach ($dir in [IO.Directory]::GetDirectories($backupRoot)) {
    $name = [IO.Path]::GetFileName($dir)
    if ($name -notmatch '^(update|undo)_') { continue }
    $tx = Read-L2KeyFile (Join-Path $dir 'tx.txt')
    if ((-not $tx) -or ($tx.state -ne 'done') -or (-not $tx.time)) { continue }
    $finished += [pscustomobject]@{ Dir = $dir; Rel = "backup\$name"; Time = "$($tx.time)"; Tx = $tx }
  }
  return ($finished | Sort-Object -Property @{ Expression = 'Time'; Descending = $true }, @{ Expression = 'Rel'; Descending = $true } | Select-Object -First 1)
}

# The overlay of the last finished operation that a killed or failed run did not finish (tx.txt overlay=pending or left:<N>) is done
# now, on the same snapshot, before anything else of the run - only while the project is still at the version of that operation
# (HEAD = its target_sha); otherwise the overlay is not touched (tx.txt overlay=skipped). Returns the result of Invoke-L2Overlay
# (with Rel); $null - nothing to finish.
function Resume-L2Overlay {
  param($RootDir)
  $last = Get-L2LastDone $RootDir
  if (-not $last) { return $null }
  $mark = "$($last.Tx.overlay)"
  if (($mark -ne 'pending') -and ($mark -notmatch '^left:')) { return $null }
  $headNow = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', 'HEAD^{commit}')
  $headSha = if ($headNow.Code -eq 0) { $headNow.Out.Trim() } else { '' }
  if ($headSha -ne "$($last.Tx.target_sha)") {
    Log "The datapack overlay of $($last.Rel) is not finished, but the project is now at $(Get-L2Short $headSha), not $(Get-L2Short "$($last.Tx.target_sha)") - not touched."
    try { Set-L2KeyValue (Join-Path $last.Dir 'tx.txt') 'overlay' 'skipped' } catch { Log "  tx.txt: overlay=skipped could not be written ($(Get-L2ErrorText $_))" }
    return $null
  }
  Log "The datapack overlay of the last update ($($last.Rel), overlay=$mark) was not finished - it is done now."
  return (Invoke-L2Overlay $RootDir $last.Dir $last.Rel "$($last.Tx.head_sha)" "$($last.Tx.target_sha)")
}

# Is a step 09 due for the last finished operation? The record of a build (server\setup_state\bots_built.txt, setup\09_build_record.ps1,
# ADR-0016) names the files that went into the build, not a commit - so the mark is in tx.txt: build=pending from the switch on, until
# a step 09 started by this step finishes (Set-L2BuildDone). A build record written after the operation (step 09 run by the wizard)
# counts as that build - the mark becomes build=done. Returns the operation (Get-L2LastDone) or $null - nothing due.
function Get-L2BuildDue {
  param($RootDir)
  $last = Get-L2LastDone $RootDir
  if ((-not $last) -or ("$($last.Tx.build)" -ne 'pending')) { return $null }
  $recordFile = Join-Path $RootDir 'server\setup_state\bots_built.txt'
  $opened = [datetime]::MinValue
  if ([IO.File]::Exists($recordFile) -and [datetime]::TryParseExact($last.Time, 'yyyy-MM-dd HH:mm:ss', [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::None, [ref]$opened)) {
    if ([IO.File]::GetLastWriteTime($recordFile) -gt $opened) {
      Log "The last update ($($last.Rel)) is built already (server\setup_state\bots_built.txt is newer than it)."
      Set-L2BuildDone $RootDir @($last)
      return $null
    }
  }
  return $last
}

# build=done in tx.txt of the operations given and of the last finished one (a step 09 started by this step has finished).
function Set-L2BuildDone {
  param($RootDir, $Operations)
  $marked = @()
  foreach ($op in @(@($Operations) + @(Get-L2LastDone $RootDir))) {
    if ((-not $op) -or ($marked -contains $op.Dir) -or ("$($op.Tx.build)" -ne 'pending')) { continue }
    $marked += $op.Dir
    try { Set-L2KeyValue (Join-Path $op.Dir 'tx.txt') 'build' 'done' } catch { Log "  tx.txt of $($op.Rel): build=done could not be written ($(Get-L2ErrorText $_))" }
  }
}

# What is left of the overlay after the runs of $Results (Invoke-L2Overlay): the lists go to the log, the text for the end line is
# returned ('' - nothing is left).
function Get-L2OverlayLeft {
  param($Results)
  $stuck = @()
  $noStock = @()
  $unchecked = @()
  foreach ($one in @($Results)) {
    if (-not $one) { continue }
    if (-not $one.Checked) { $unchecked += "$($one.BackupRel): $($one.Why)" }
    $stuck += @($one.Stuck)
    $noStock += @($one.NoStock)
  }
  $said = @()
  if ($stuck.Count -gt 0) {
    Log "`nOverlay files that could not be moved away - remove them from server\game\data by hand (the server compiles every script there):"
    foreach ($path in $stuck) { Log "  server\$path" }
    $said += "$($stuck.Count) file(s) of the old datapack overlay could not be moved away - remove them from server\game\data by hand: $($stuck -join ', ')"
  }
  if ($noStock.Count -gt 0) {
    Log "`nOverlay files moved away whose original did not come back - copy each from server\game\data_backup_l2bot:"
    foreach ($rel in $noStock) { Log "  server\game\data_backup_l2bot\$rel -> server\game\data\$rel" }
    $said += "$($noStock.Count) file(s) of the old datapack overlay were moved away, but the original did not come back - copy it from server\game\data_backup_l2bot\<path> to server\game\data\<path>: $($noStock -join ', ')"
  }
  if ($unchecked.Count -gt 0) { $said += "the datapack overlay could not be checked ($($unchecked -join '; '))" }
  return ($said -join '; ')
}
