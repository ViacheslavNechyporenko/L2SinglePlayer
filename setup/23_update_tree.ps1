# Step 23, the engine (ADR-0010): "snapshot -> switch -> check". Dot-sourced by setup\23_update.ps1 - no top-level code here; it calls
# the Log of the script that loads it.
# Git never writes or removes anything in the working folder: the tree of the target is laid out under backup\<tx>\new by
# git checkout-index --prefix, and the working files change only by moves - nothing is overwritten, nothing is deleted:
#   the old version of a file and every file in the way -> backup\<tx>\files\<path>; the new version <- backup\<tx>\new\<path>.
# backup\<tx>\manifest.txt gets the line of a move (and closes it) BEFORE the move; setup\logs\23_update_pending.txt names the open
# operation. Any failure after the operation is open puts the snapshot back (Restore-L2Snapshot of setup\23_update_restore.ps1 - one
# idempotent function); a killed run is put back by the next run. A file a program holds is found on its own move, while nothing has
# been done to it yet; only such a file (a sharing violation) is tried again - any other failure stops at once with its own reason.
# This file: plan, switch, check. setup\23_update_restore.ps1: putting a snapshot back, tx.txt, the manifest, the pointer.
# setup\23_world.ps1: the copy of the bots' data (Copy-L2WorldData) and putting the bots' memory back from a copy.
# Git commands of the step: rev-parse, symbolic-ref, update-ref, cat-file, ls-files, ls-tree, diff-files, diff, read-tree (into an index,
# never into the folder), update-index, checkout-index (only with --prefix), status, worktree (list).
# Links (junctions, symbolic links) are never entered: a link on the way of a move stops the run before any change (ADR-0010 section 8).
# Lines of the log written BEFORE the action they name (the harness acts on them):
#   == Snapshot and switch ... ==   the moves start          -> backup: <path> (<reason>)   the manifest line is written, the move follows
#     > <path>                      the old file is in files\, the new one goes in place      + <path>   a new file goes in place
#   held (try K of 3): ...          a pause before the next try                                 == Leftovers ... ==   == Check ==   == Record ==
#   == Commit ==                    git is set, the pointer is removed next                     == Putting back ==   the snapshot goes back
#     < <path>                      a file of the snapshot goes back                            == Putting back: git ==   the files are back, git next

# git with its output captured: stdout and stderr as text, the exit code - stderr never becomes a PowerShell error record.
# No windows and no endless waits: no terminal prompt, no credential manager (the main repository is public), a transfer slower
# than 1000 bytes/s for 60 s is dropped; a timeout kills git with its child processes. $ExtraEnv - more environment (GIT_INDEX_FILE).
# GIT_CEILING_DIRECTORIES: git never looks above $Dir - a broken .git of the project is not replaced by a repository around it.
function Invoke-L2Git {
  param($Dir, [string[]]$GitArgs, [int]$TimeoutMs = 0, [hashtable]$ExtraEnv = $null)
  $exe = Get-Command git -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $exe) { throw "Git is not installed - step 28 downloads MinGit into tools\git of the project (the button Download Git of the wizard, or setup\28_git.bat); run again then." }
  $parts = @('-c', 'core.quotepath=off', '-c', 'credential.helper=', '-c', 'http.lowSpeedLimit=1000', '-c', 'http.lowSpeedTime=60')
  if ($Dir) { $parts += @('-C', "$Dir") }
  $parts += $GitArgs
  $quoted = foreach ($part in $parts) {
    if (($part -eq '') -or ($part -match '[\s"]')) { '"' + (($part -replace '(\\*)"', '$1$1\"') -replace '(\\+)$', '$1$1') + '"' } else { $part }
  }
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe.Source
  $info.Arguments = ($quoted -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.StandardOutputEncoding = [Text.Encoding]::UTF8
  $info.StandardErrorEncoding = [Text.Encoding]::UTF8
  $info.WorkingDirectory = if ($Dir) { "$Dir" } else { [IO.Path]::GetTempPath() }
  $info.EnvironmentVariables['GIT_TERMINAL_PROMPT'] = '0'
  $info.EnvironmentVariables['GCM_INTERACTIVE'] = 'never'
  if ($Dir) {
    $above = Split-Path -Parent ([IO.Path]::GetFullPath("$Dir"))
    if ($above) { $info.EnvironmentVariables['GIT_CEILING_DIRECTORIES'] = ($above -replace '\\', '/') }
  }
  if ($ExtraEnv) { foreach ($key in $ExtraEnv.Keys) { $info.EnvironmentVariables[$key] = "$($ExtraEnv[$key])" } }
  $proc = [Diagnostics.Process]::Start($info)
  $errTask = $proc.StandardError.ReadToEndAsync()
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  if (($TimeoutMs -gt 0) -and (-not $proc.WaitForExit($TimeoutMs))) {
    $killer = Join-Path $env:SystemRoot 'System32\taskkill.exe'
    try { Start-Process -FilePath $killer -ArgumentList "/T /F /PID $($proc.Id)" -WindowStyle Hidden -Wait -ErrorAction Stop } catch { }
    try { if (-not $proc.HasExited) { $proc.Kill() } } catch { }
    return @{ Code = -1; Out = ''; Err = "git $($GitArgs -join ' ') did not answer in $([int]($TimeoutMs / 1000)) s" }
  }
  $proc.WaitForExit()
  $result = @{ Code = $proc.ExitCode; Out = "$($outTask.Result)"; Err = "$($errTask.Result)" }
  $proc.Dispose()
  if ($result.Err -match 'dubious ownership') {
    $why = (($result.Err -split "`r?`n") | Where-Object { $_ -match 'dubious ownership' } | Select-Object -First 1).Trim()
    throw "Git does not trust the project folder (dubious ownership): it belongs to another Windows user. Git said: $why"
  }
  return $result
}

# The lines of a -z output (NUL separated), empty ones dropped.
function Split-L2Zero {
  param($Text)
  return @("$Text" -split [char]0 | Where-Object { $_ -ne '' })
}

function Get-L2FirstLine {
  param($Text)
  $first = ("$Text" -split "`r?`n") | Where-Object { $_.Trim() } | Select-Object -First 1
  return "$first".Trim()
}

function Get-L2Short {
  param($Sha)
  if ((-not $Sha) -or ($Sha -eq 'none')) { return 'none' }
  return $Sha.Substring(0, [math]::Min(7, $Sha.Length))
}

# The message of an error record without the "Exception calling ..." wrapper of a .NET call.
function Get-L2ErrorText {
  param($Failure)
  $err = if ($Failure -is [Management.Automation.ErrorRecord]) { $Failure.Exception } else { $Failure }
  while (($err -is [Management.Automation.MethodInvocationException]) -and $err.InnerException) { $err = $err.InnerException }
  return "$($err.Message)".Trim()
}

# What kind of failure: held (another program shares the file: HResult 0x80070020 / 0x80070021), denied (no right to it), other.
function Get-L2ErrorKind {
  param($Failure)
  $err = if ($Failure -is [Management.Automation.ErrorRecord]) { $Failure.Exception } else { $Failure }
  while (($err -is [Management.Automation.MethodInvocationException]) -and $err.InnerException) { $err = $err.InnerException }
  if ($err.Data -and $err.Data['L2Kind']) { return "$($err.Data['L2Kind'])" }
  if (($err.HResult -eq -2147024864) -or ($err.HResult -eq -2147024863)) { return 'held' }
  if (($err -is [UnauthorizedAccessException]) -or ($err.HResult -eq -2147024891)) { return 'denied' }
  return 'other'
}

# An exception whose text is final: the caller must not add "The project files are not changed" to it.
function New-L2Final {
  param($Message)
  $final = New-Object Exception($Message)
  $final.Data['L2Final'] = $true
  return $final
}

# An exception of a kind (held / denied / other / broken) - the text after it depends on the kind.
function New-L2Error {
  param($Message, $Kind)
  $failure = New-Object Exception($Message)
  $failure.Data['L2Kind'] = $Kind
  return $failure
}

# The first part of a path (from the project folder down) that is a link - a junction or a symbolic link; '' - none.
function Get-L2LinkOnPath {
  param($RootDir, $RelPath)
  $parts = @("$RelPath" -split '/')
  for ($depth = 1; $depth -le $parts.Count; $depth++) {
    $rel = ($parts[0..($depth - 1)]) -join '/'
    $full = Get-L2Full $RootDir $rel
    if ((-not [IO.File]::Exists($full)) -and (-not [IO.Directory]::Exists($full))) { return '' }
    if (([IO.File]::GetAttributes($full) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { return $rel }
  }
  return ''
}

# Links on the paths of a list: a stop before any change (the update never touches a file outside the project folder).
function Assert-L2NoLinks {
  param($RootDir, $Paths)
  $links = @()
  foreach ($path in @($Paths)) {
    $link = Get-L2LinkOnPath $RootDir $path
    if ($link -and ($links -notcontains $link)) { $links += $link }
  }
  if ($links.Count -gt 0) {
    throw "A link (a junction or a symbolic link) is on the way of the update: $($links -join ', ') - it may point to a folder outside the project, and the update never touches files there. Remove the link (the folder it points to stays) and run again."
  }
}

# The git folder of a project (a linked worktree has a .git FILE - Join-Path .git would be wrong).
function Get-L2GitDir {
  param($RootDir)
  $res = Invoke-L2Git $RootDir @('rev-parse', '--absolute-git-dir')
  if ($res.Code -ne 0) { throw "git rev-parse failed: $(Get-L2FirstLine $res.Err)" }
  return ($res.Out.Trim() -replace '/', '\')
}

function Get-L2Full {
  param($BaseDir, $RelPath)
  return [IO.Path]::Combine("$BaseDir", ("$RelPath" -replace '/', '\'))
}

# SHA-256 of a file read with every kind of sharing - a program that only reads it does not stop the hash.
function Get-L2FileHash {
  param($FilePath)
  $stream = [IO.File]::Open($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  try {
    $hasher = [Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($hasher.ComputeHash($stream)) -replace '-', '').ToLowerInvariant() } finally { $hasher.Dispose() }
  } finally { $stream.Dispose() }
}

# One line of manifest.txt, written and closed before the move it names. Fields: kind, reason, length, sha256, path.
function Add-L2ManifestLine {
  param($ManifestFile, $Fields)
  [IO.File]::AppendAllText($ManifestFile, ((@($Fields) -join "`t") + "`n"), (New-Object Text.UTF8Encoding($false)))
}

# A move that never overwrites: [IO.File]::Move refuses when the target exists; the folders of the target are made.
function Move-L2File {
  param($FromPath, $ToPath)
  $parent = [IO.Path]::GetDirectoryName($ToPath)
  if (-not [IO.Directory]::Exists($parent)) { [void][IO.Directory]::CreateDirectory($parent) }
  [IO.File]::Move($FromPath, $ToPath)
}

# Empty folders only, from the bottom up ([IO.Directory]::Delete without recursion); links to other folders are not entered.
function Remove-L2EmptyDirs {
  param($DirPath)
  if (-not [IO.Directory]::Exists($DirPath)) { return }
  if (([IO.File]::GetAttributes($DirPath) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { return }
  foreach ($sub in [IO.Directory]::GetDirectories($DirPath)) { Remove-L2EmptyDirs $sub }
  if (@([IO.Directory]::GetFileSystemEntries($DirPath)).Count -eq 0) { [IO.Directory]::Delete($DirPath, $false) }
}

# The folders above a moved file that are empty now (not the project folder itself).
function Remove-L2EmptyParents {
  param($RootDir, $RelPath)
  $parts = @("$RelPath" -split '/')
  for ($depth = $parts.Count - 1; $depth -ge 1; $depth--) {
    $dir = Get-L2Full $RootDir (($parts[0..($depth - 1)]) -join '/')
    if ((-not [IO.Directory]::Exists($dir)) -or (@([IO.Directory]::GetFileSystemEntries($dir)).Count -gt 0)) { return }
    if (([IO.File]::GetAttributes($dir) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { return }
    [IO.Directory]::Delete($dir, $false)
  }
}

# Every file under a folder (hidden and ignored ones too) as paths with '/' relative to the project; $DirRel - the folder's own path.
# A link inside is listed itself and never entered (the caller stops on it).
function Get-L2FilesUnder {
  param($RootDir, $DirRel)
  $found = New-Object 'System.Collections.Generic.List[string]'
  $pending = New-Object 'System.Collections.Generic.Stack[string]'
  $pending.Push($DirRel)
  while ($pending.Count -gt 0) {
    $rel = $pending.Pop()
    foreach ($entry in [IO.Directory]::GetFileSystemEntries((Get-L2Full $RootDir $rel))) {
      $child = $rel + '/' + [IO.Path]::GetFileName($entry)
      $attributes = [IO.File]::GetAttributes($entry)
      if ((($attributes -band [IO.FileAttributes]::Directory) -ne 0) -and (($attributes -band [IO.FileAttributes]::ReparsePoint) -eq 0)) { $pending.Push($child) }
      else { $found.Add($child) }
    }
  }
  return $found.ToArray()
}

# Changed tracked files: @{ Code = 'XY'; Path } of "git status --porcelain -z" (untracked files are not counted).
function Get-L2LocalChanges {
  param($RepoDir)
  $status = Invoke-L2Git $RepoDir @('status', '--porcelain', '-z', '--untracked-files=no', '--no-renames')
  if ($status.Code -ne 0) { throw "git status failed: $(Get-L2FirstLine $status.Err)" }
  return @(Split-L2Zero $status.Out | Where-Object { $_.Length -gt 3 } | ForEach-Object { @{ Code = $_.Substring(0, 2); Path = $_.Substring(3) } })
}

# Every file of a commit: path -> @{ Mode; Sha } (git ls-tree -r -z; links and submodules keep their own modes). No commit - empty.
function Get-L2TreeBlobs {
  param($RepoDir, $Commit)
  $blobs = New-Object 'System.Collections.Generic.Dictionary[string,object]' ([StringComparer]::Ordinal)
  if (-not $Commit) { return , $blobs }
  $list = Invoke-L2Git $RepoDir @('ls-tree', '-r', '-z', '--full-tree', $Commit)
  if ($list.Code -ne 0) { throw "git ls-tree failed: $(Get-L2FirstLine $list.Err)" }
  foreach ($row in (Split-L2Zero $list.Out)) {
    $tab = $row.IndexOf([char]9)
    if ($tab -lt 0) { continue }
    $meta = @($row.Substring(0, $tab) -split ' ')
    if ($meta.Count -ge 3) { $blobs[$row.Substring($tab + 1)] = @{ Mode = $meta[0]; Sha = $meta[2] } }
  }
  return , $blobs
}

# The git blob id of bytes: SHA-1 of "blob <length>" + NUL + the bytes.
function Get-L2BlobId {
  param([byte[]]$Bytes)
  $head = [Text.Encoding]::ASCII.GetBytes("blob $($Bytes.Length)")
  $hasher = [Security.Cryptography.SHA1]::Create()
  try {
    [void]$hasher.TransformBlock($head, 0, $head.Length, $null, 0)
    [void]$hasher.TransformBlock([byte[]]@(0), 0, 1, $null, 0)
    [void]$hasher.TransformFinalBlock($Bytes, 0, $Bytes.Length)
    return ([BitConverter]::ToString($hasher.Hash) -replace '-', '').ToLowerInvariant()
  } finally { $hasher.Dispose() }
}

# The blob ids a file on the disk stands for: its bytes as they are and - only for a text file (no NUL in the first 8000 bytes: the
# binary test of git diff) - with every CRLF turned into LF and with every line ending turned into CRLF. Read with every kind of
# sharing. A file longer than $MaxBytes (bytes; 256 MB - the variants take about 8 times its size in memory) is not normalised: only
# the id of its bytes as they are, hashed as a stream - a big file that differs only in line endings stays a change.
function Get-L2ContentIds {
  param($FilePath, [long]$MaxBytes = 268435456)
  $stream = [IO.File]::Open($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  try {
    $length = $stream.Length
    if ($length -gt $MaxBytes) {
      $head = [Text.Encoding]::ASCII.GetBytes("blob $length")
      $hasher = [Security.Cryptography.SHA1]::Create()
      try {
        [void]$hasher.TransformBlock($head, 0, $head.Length, $null, 0)
        [void]$hasher.TransformBlock([byte[]]@(0), 0, 1, $null, 0)
        $buffer = New-Object byte[] 1048576
        while (($count = $stream.Read($buffer, 0, $buffer.Length)) -gt 0) { [void]$hasher.TransformBlock($buffer, 0, $count, $null, 0) }
        [void]$hasher.TransformFinalBlock((New-Object byte[] 0), 0, 0)
        return @(([BitConverter]::ToString($hasher.Hash) -replace '-', '').ToLowerInvariant())
      } finally { $hasher.Dispose() }
    }
    $bytes = New-Object byte[] $length
    $done = 0
    while ($done -lt $length) {
      $count = $stream.Read($bytes, $done, $length - $done)
      if ($count -le 0) { break }
      $done += $count
    }
    if ($done -lt $length) { [Array]::Resize([ref]$bytes, [int]$done) }
  } finally { $stream.Dispose() }
  $ids = @(Get-L2BlobId $bytes)
  if ([Array]::IndexOf($bytes, [byte]0, 0, [math]::Min(8000, $bytes.Length)) -ge 0) { return $ids }
  # ISO-8859-1 maps every byte to one char and back: the line endings change, no other byte does.
  $latin = [Text.Encoding]::GetEncoding(28591)
  $text = $latin.GetString($bytes)
  $lf = $text.Replace("`r`n", "`n")
  foreach ($variant in $lf, $lf.Replace("`n", "`r`n")) {
    if ($variant -cne $text) { $ids += Get-L2BlobId ($latin.GetBytes($variant)) }
  }
  return $ids
}

# The log of the files a check leaves out: the title, then every path (none left out of the list).
function Write-L2PathList {
  param($Title, $Paths, $Indent)
  Log $Title
  foreach ($path in @($Paths)) { Log "$Indent$path" }
}

# Owner's quiz 03.12: which local changes are real. An entry of Get-L2LocalChanges (or of diff-files) is NOT a change when the file
# on the disk is the blob of $HeadSha or of $TargetSha as it is or with other line endings (text files only), or when a missing file
# is a path $TargetSha has not ('' - no target: only the line endings against HEAD count). Always changes: a staged entry (the index
# differs from HEAD), a type or mode change (git diff-files --raw, $IndexEnv - the index it compares with), a link on the path,
# a folder where a file was, a submodule or a link in the commit. Returns @{ Real = the entries that are changes; Same = paths }.
function Get-L2RealChanges {
  param($RepoDir, $Entries, $HeadSha, $TargetSha, [hashtable]$IndexEnv = $null)
  $sorted = @{ Real = @(); Same = @() }
  $list = @($Entries | Where-Object { $_ })
  if ($list.Count -eq 0) { return $sorted }
  $raw = Invoke-L2Git $RepoDir @('diff-files', '--raw', '-z') -ExtraEnv $IndexEnv
  if ($raw.Code -ne 0) { throw "git diff-files failed: $(Get-L2FirstLine $raw.Err)" }
  $modeChanged = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::Ordinal)
  $records = @(Split-L2Zero $raw.Out)
  for ($i = 0; $i + 1 -lt $records.Count; $i += 2) {
    $meta = @($records[$i].TrimStart(':') -split ' ')
    if (($meta.Count -ge 2) -and ($meta[1] -ne '000000') -and ($meta[0] -ne $meta[1])) { [void]$modeChanged.Add($records[$i + 1]) }
  }
  $headBlobs = Get-L2TreeBlobs $RepoDir $HeadSha
  $targetBlobs = $null
  $targetPaths = $null
  if ($TargetSha) {
    $targetBlobs = if ($TargetSha -eq $HeadSha) { $headBlobs } else { Get-L2TreeBlobs $RepoDir $TargetSha }
    $targetPaths = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
    foreach ($path in $targetBlobs.Keys) { [void]$targetPaths.Add($path) }
  }
  foreach ($entry in $list) {
    $path = $entry.Path
    $full = Get-L2Full $RepoDir $path
    $same = $false
    if (($entry.Code[0] -eq ' ') -and (-not $modeChanged.Contains($path)) -and (-not (Get-L2LinkOnPath $RepoDir $path))) {
      if ($entry.Code[1] -eq 'D') {
        $same = ($null -ne $targetPaths) -and (-not $targetPaths.Contains($path)) -and (-not [IO.File]::Exists($full)) -and (-not [IO.Directory]::Exists($full))
      } elseif (($entry.Code[1] -eq 'M') -and [IO.File]::Exists($full)) {
        $known = @()
        foreach ($blobs in $headBlobs, $targetBlobs) {
          if (($null -ne $blobs) -and $blobs.ContainsKey($path) -and ($blobs[$path].Mode -in '100644', '100755')) { $known += $blobs[$path].Sha }
        }
        if ($known.Count -gt 0) { $same = [bool](@(Get-L2ContentIds $full) | Where-Object { $known -contains $_ }) }
      }
    }
    if ($same) { $sorted.Same += $path } else { $sorted.Real += $entry }
  }
  return $sorted
}

# Part 1 of the plan (before any change), against the target in the temporary index $IndexFile. Items @{ Path; Reason }:
#   Replace - the file differs from the target (reason replace, or step for a file a setup step writes - $StepMap);
#   Missing - a path of the target that is not a file on the disk; Remove - a file of HEAD the target has not (git installs only);
#   Blocker - what stands on the way of a missing path: every file of a folder there, or a file where the target has a folder.
# $Same - the same version: the files of $StepMap are left out of the plan and of the check.
function Get-L2Plan {
  param($RootDir, $TargetSha, $IndexFile, $Policy, $HeadSha, $StepMap, [bool]$Same)
  $indexEnv = @{ GIT_INDEX_FILE = $IndexFile }
  $read = Invoke-L2Git $RootDir @('read-tree', $TargetSha) -ExtraEnv $indexEnv
  if ($read.Code -ne 0) { throw "git read-tree failed: $(Get-L2FirstLine $read.Err)" }
  $null = Invoke-L2Git $RootDir @('update-index', '-q', '--refresh') -ExtraEnv $indexEnv
  $tree = Invoke-L2Git $RootDir @('ls-files', '-z') -ExtraEnv $indexEnv
  $diff = Invoke-L2Git $RootDir @('diff-files', '--name-status', '-z') -ExtraEnv $indexEnv
  foreach ($res in $tree, $diff) { if ($res.Code -ne 0) { throw "git ls-files / diff-files failed: $(Get-L2FirstLine $res.Err)" } }
  $plan = @{ Replace = @(); Missing = @(); Remove = @(); Blocker = @(); Skip = @() }
  $plan.Target = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
  foreach ($path in (Split-L2Zero $tree.Out)) { [void]$plan.Target.Add($path) }
  $taken = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
  $pairs = @(Split-L2Zero $diff.Out)
  for ($i = 0; $i + 1 -lt $pairs.Count; $i += 2) {
    $path = $pairs[$i + 1]
    if ($Same -and $StepMap -and $StepMap.ContainsKey($path)) { $plan.Skip += $path; continue }
    if (-not $taken.Add($path)) { continue }
    if ($pairs[$i] -eq 'D') { $plan.Missing += @{ Path = $path; Reason = 'add' } }
    else {
      $why = if ($StepMap -and $StepMap.ContainsKey($path)) { 'step' } else { 'replace' }
      $plan.Replace += @{ Path = $path; Reason = $why }
    }
  }
  if (($Policy -eq 'git') -and $HeadSha) {
    $gone = Invoke-L2Git $RootDir @('diff', '--name-only', '-z', '--no-renames', '--diff-filter=D', $HeadSha, $TargetSha)
    if ($gone.Code -ne 0) { throw "git diff failed: $(Get-L2FirstLine $gone.Err)" }
    # A path the target has under another case only (foo.txt -> Foo.txt, dir/ -> Dir/) is a rename, not a removal: [IO.File]::Exists
    # does not see the case, and the file of the new name would be gone with the old one.
    $exactCase = New-Object 'System.Collections.Generic.Dictionary[string,string]' ([StringComparer]::OrdinalIgnoreCase)
    foreach ($path in $plan.Target) { $exactCase[$path] = $path }
    foreach ($path in (Split-L2Zero $gone.Out)) {
      if (-not ([IO.File]::Exists((Get-L2Full $RootDir $path)) -and $taken.Add($path))) { continue }
      if ($exactCase.ContainsKey($path) -and ($exactCase[$path] -cne $path)) { $plan.Replace += @{ Path = $path; Reason = 'replace'; NewPath = $exactCase[$path] } }
      else { $plan.Remove += @{ Path = $path; Reason = 'remove' } }
    }
  }
  # What is in the way of a missing path - git's own list of untracked files does not show the ignored ones there.
  foreach ($item in $plan.Missing) {
    $parts = @($item.Path -split '/')
    for ($depth = 1; $depth -lt $parts.Count; $depth++) {
      $above = ($parts[0..($depth - 1)]) -join '/'
      if ([IO.File]::Exists((Get-L2Full $RootDir $above))) {
        if ($taken.Add($above)) { $plan.Blocker += @{ Path = $above; Reason = 'blocker' } }
        break
      }
    }
    if ([IO.Directory]::Exists((Get-L2Full $RootDir $item.Path)) -and (-not (Get-L2LinkOnPath $RootDir $item.Path))) {
      foreach ($inner in (Get-L2FilesUnder $RootDir $item.Path)) { if ($taken.Add($inner)) { $plan.Blocker += @{ Path = $inner; Reason = 'blocker' } } }
    }
  }
  $all = @($plan.Replace + $plan.Missing + $plan.Remove + $plan.Blocker)
  foreach ($item in $all) { Assert-L2PathName $item.Path }
  Assert-L2NoLinks $RootDir @($all | ForEach-Object { $_.Path })
  return $plan
}

function Assert-L2PathName {
  param($RelPath)
  if ("$RelPath" -match "[`t`r`n]") {
    throw "A file name with a TAB or a line break: '$(("$RelPath" -replace "`t", '<TAB>') -replace "`r?`n", '<LF>')' - rename the file and run again."
  }
}

# Part 2 - the leftovers, counted after the files of the target are in place (the .gitignore in the folder is the target's then).
# ZIP installs: every untracked file that is not ignored (backup\, setup\logs and setup\tmp - 04.12, the temporary files of steps
# 02 / 02a / 05 - left out; tools\git - 14.12, the MinGit step 28 downloads, the git this step runs: the .gitignore of an older
# target does not name it; database and tools\mariadb - 24.12, step 32: the local database of the folder, its world and its program,
# for the same reason) and every untracked file under src;
# git installs: every untracked file under src. Nested - folders with a repository of their own (git lists them with '/' at the end).
function Get-L2Extras {
  param($RootDir, $IndexFile, $Policy)
  $indexEnv = @{ GIT_INDEX_FILE = $IndexFile }
  $found = @{ Files = @(); Nested = @() }
  $seen = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
  $queries = @()
  if ($Policy -eq 'zip') { $queries += , (@('ls-files', '--others', '--exclude-standard', '-z', '--', '.', ':(exclude)backup', ':(exclude)setup/logs', ':(exclude)setup/tmp') + @(':(exclude)tools/git') + @(':(exclude)database') + @(':(exclude)tools/mariadb')) }
  $queries += , @('ls-files', '--others', '-z', '--', 'src')
  foreach ($query in $queries) {
    $res = Invoke-L2Git $RootDir $query -ExtraEnv $indexEnv
    if ($res.Code -ne 0) { throw "git ls-files failed: $(Get-L2FirstLine $res.Err)" }
    foreach ($path in (Split-L2Zero $res.Out)) {
      if (-not $seen.Add($path)) { continue }
      if ($path.EndsWith('/')) { $found.Nested += $path } else { $found.Files += $path }
    }
  }
  return $found
}

# The fuse (both kinds of install, round 6): too many leftovers means a folder that is not an older install of the project - stop
# (0 - no limit).
function Assert-L2ExtraLimit {
  param($RootDir, $Paths, [int]$MaxFiles, [int]$MaxMb)
  $total = [int64]0
  $groups = @{}
  foreach ($path in @($Paths)) {
    $full = Get-L2Full $RootDir $path
    $size = if ([IO.File]::Exists($full)) { (New-Object IO.FileInfo($full)).Length } else { 0 }
    $total += $size
    $parts = @($path -split '/')
    $group = if ($parts.Count -gt 2) { "$($parts[0])/$($parts[1])" } elseif ($parts.Count -eq 2) { $parts[0] } else { '(the project folder)' }
    if (-not $groups.ContainsKey($group)) { $groups[$group] = @{ Count = 0; Bytes = [int64]0 } }
    $groups[$group].Count++
    $groups[$group].Bytes += $size
  }
  $count = @($Paths).Count
  $mb = [math]::Round($total / 1MB, 1)
  $over = (($MaxFiles -gt 0) -and ($count -gt $MaxFiles)) -or (($MaxMb -gt 0) -and ($total -gt ([int64]$MaxMb * 1MB)))
  if (-not $over) { return }
  Log "  leftover files: $count, $mb MB; the biggest folders:"
  foreach ($entry in @($groups.GetEnumerator() | Sort-Object { $_.Value.Bytes }, { $_.Value.Count } -Descending | Select-Object -First 5)) {
    Log "    $($entry.Key): $($entry.Value.Count) files, $([math]::Round($entry.Value.Bytes / 1MB, 1)) MB"
  }
  throw "Too many leftover files to move away: $count files, $mb MB (the limit is $MaxFiles files, $MaxMb MB) - this folder does not look like an older install of the project. The list of the biggest folders is above in the log"
}

function Get-L2HeldText {
  param($Op, $Paths)
  $again = if ($Op -eq 'undo') { 'run the undo again' } else { 'run the update again' }
  return "Files held by a program: $(@($Paths) -join ', '). Close the program (an antivirus, an editor) and $again"
}

# One item of the switch. Moves (reason replace / step / remove / blocker / extra): hash -> manifest line -> the old file to files\;
# replace / step: then the new one from new\ to its place. add: manifest line -> the new file from new\ (empty folders in its way go).
# Each part is skipped when it is done already - a held file is simply tried again.
function Invoke-L2MoveItem {
  param($Ctx, $Item)
  $rel = $Item.Path
  $place = Get-L2Full $Ctx.Root $rel
  if ($Item.Reason -eq 'add') {
    if ($Ctx.Lined.Add("add|$rel")) {
      Add-L2ManifestLine $Ctx.Manifest @('added', '-', '-', '-', $rel)
      Log "  + $rel"
    }
    if ([IO.Directory]::Exists($place)) { Remove-L2EmptyDirs $place }
    Move-L2File (Get-L2Full $Ctx.NewDir $rel) $place
    return
  }
  $saved = Get-L2Full $Ctx.FilesDir $rel
  if ((-not $Ctx.Lined.Contains("move|$rel")) -and [IO.File]::Exists($place)) {
    $size = (New-Object IO.FileInfo($place)).Length
    $hash = Get-L2FileHash $place
    Add-L2ManifestLine $Ctx.Manifest @('moved', $Item.Reason, "$size", $hash, $rel)
    [void]$Ctx.Lined.Add("move|$rel")
    Log "  -> backup: $rel ($($Item.Reason))"
  }
  if ([IO.File]::Exists($place) -and (-not [IO.File]::Exists($saved))) {
    Move-L2File $place $saved
    if (($Item.Reason -in 'remove', 'blocker', 'extra') -or $Item.NewPath) { Remove-L2EmptyParents $Ctx.Root $rel }
  }
  # A rename only by case (foo.txt -> Foo.txt): the new name is a path of its own - its "added" line, then the file in place.
  $newRel = if ($Item.NewPath) { $Item.NewPath } else { $rel }
  $newPlace = Get-L2Full $Ctx.Root $newRel
  if (($Item.Reason -in 'replace', 'step') -and (-not [IO.File]::Exists($newPlace))) {
    if ($Item.NewPath -and $Ctx.Lined.Add("add|$newRel")) {
      Add-L2ManifestLine $Ctx.Manifest @('added', '-', '-', '-', $newRel)
      Log "  + $newRel"
    }
    Log "  > $newRel"
    Move-L2File (Get-L2Full $Ctx.NewDir $newRel) $newPlace
  }
}

# Every item once. A file another program shares (a sharing violation) is tried again up to 3 times, 2 s apart; any other failure
# stops at once with its own reason ("cannot move <path>: <reason>").
function Invoke-L2Moves {
  param($Ctx, $Items)
  $left = @($Items | Where-Object { $_ })
  if ($left.Count -eq 0) { return }
  $errors = @{}
  $kinds = @{}
  $failed = @()
  for ($attempt = 0; ; $attempt++) {
    $failed = @()
    foreach ($item in $left) {
      try { Invoke-L2MoveItem $Ctx $item } catch { $failed += $item; $errors[$item.Path] = Get-L2ErrorText $_; $kinds[$item.Path] = Get-L2ErrorKind $_ }
    }
    if ($failed.Count -eq 0) { return }
    $other = @($failed | Where-Object { $kinds[$_.Path] -ne 'held' })
    if ($other.Count -gt 0) {
      foreach ($item in $other) { Log "  cannot move $($item.Path): $($errors[$item.Path])" }
      throw (New-L2Error "cannot move $($other[0].Path): $($errors[$other[0].Path])" $kinds[$other[0].Path])
    }
    if ($attempt -ge 3) { break }
    Log "  held (try $($attempt + 1) of 3): $(@($failed | ForEach-Object { $_.Path }) -join ', ')"
    Start-Sleep -Milliseconds 2000
    $left = $failed
  }
  foreach ($item in $failed) { Log "  cannot move $($item.Path): $($errors[$item.Path])" }
  throw (New-L2Error (Get-L2HeldText $Ctx.Op @($failed | ForEach-Object { $_.Path })) 'held')
}

# A branch open in another worktree of the same git would change under that folder: a stop before any change, with its path.
function Assert-L2BranchFree {
  param($RootDir, $BranchRef)
  # Without -z (git older than 2.36 has no -z here): one record per block, blocks apart by an empty line; a prunable record is a
  # folder that is gone - it does not count.
  $list = Invoke-L2Git $RootDir @('worktree', 'list', '--porcelain')
  $top = Invoke-L2Git $RootDir @('rev-parse', '--show-toplevel')
  if (($list.Code -ne 0) -or ($top.Code -ne 0)) { throw "git worktree list failed: $(Get-L2FirstLine ($list.Err + $top.Err))" }
  $here = ($top.Out.Trim() -replace '/', '\').TrimEnd('\')
  foreach ($block in ("$($list.Out)" -split "(?:`r?`n){2,}")) {
    $rows = @($block -split "`r?`n" | Where-Object { $_ })
    $folder = @($rows | Where-Object { $_.StartsWith('worktree ') } | ForEach-Object { ($_.Substring(9) -replace '/', '\').TrimEnd('\') }) | Select-Object -First 1
    if ((-not $folder) -or ($folder -ieq $here) -or ($rows -match '^prunable')) { continue }
    if ($rows -ccontains "branch $BranchRef") {
      throw "Branch $($BranchRef -replace '^refs/heads/', '') is open in another folder of this git (a worktree): $folder - switch that folder to another branch, or update it there, and run again (if that folder is gone, run git worktree prune in the project folder first)."
    }
  }
}

# The check after the switch - the same functions as the plan: no file differs from the target, no leftovers, no file that had to
# leave is there (unless the target has it). Returns what is wrong.
function Get-L2TreeErrors {
  param($RootDir, $Spec, $IndexFile, $Plan)
  $wrong = @()
  $indexEnv = @{ GIT_INDEX_FILE = $IndexFile }
  $null = Invoke-L2Git $RootDir @('update-index', '-q', '--refresh') -ExtraEnv $indexEnv
  $diff = Invoke-L2Git $RootDir @('diff-files', '--name-status', '-z') -ExtraEnv $indexEnv
  if ($diff.Code -ne 0) { return @("git diff-files: $(Get-L2FirstLine $diff.Err)") }
  $pairs = @(Split-L2Zero $diff.Out)
  $differ = @()
  for ($i = 0; $i + 1 -lt $pairs.Count; $i += 2) { if ($Plan.Skip -notcontains $pairs[$i + 1]) { $differ += @{ Code = " $($pairs[$i])"; Path = $pairs[$i + 1] } } }
  # The same rule as before the switch: a file that is the version's blob with other line endings is the version.
  $sorted = Get-L2RealChanges $RootDir $differ $Spec.TargetSha $Spec.TargetSha $indexEnv
  if ($sorted.Same.Count -gt 0) { Write-L2PathList "  $($sorted.Same.Count) file(s) match the version (or differ from it only in line endings) - left as they are:" $sorted.Same '    ' }
  foreach ($entry in $sorted.Real) { $wrong += "$($entry.Code.Trim()) $($entry.Path)" }
  $extras = Get-L2Extras $RootDir $IndexFile $Spec.Policy
  foreach ($path in $extras.Files) { $wrong += "leftover $path" }
  foreach ($item in ($Plan.Remove + $Plan.Blocker)) {
    if ([IO.File]::Exists((Get-L2Full $RootDir $item.Path)) -and (-not $Plan.Target.Contains($item.Path))) { $wrong += "still there $($item.Path)" }
  }
  return $wrong
}

# Git after the files: the real index is the target, the branch points at it, HEAD names the branch (or the commit); then checked.
function Set-L2GitMeta {
  param($RootDir, $Spec, $Plan)
  $read = Invoke-L2Git $RootDir @('read-tree', $Spec.TargetSha)
  if ($read.Code -ne 0) { throw "git read-tree failed: $(Get-L2FirstLine $read.Err)" }
  $null = Invoke-L2Git $RootDir @('update-index', '-q', '--refresh')
  if ($Spec.TargetRef -ne 'detached') {
    $res = Invoke-L2Git $RootDir @('update-ref', '-m', 'l2sp update', $Spec.TargetRef, $Spec.TargetSha)
    if ($res.Code -ne 0) { throw "git update-ref failed: $(Get-L2FirstLine $res.Err)" }
    $res = Invoke-L2Git $RootDir @('symbolic-ref', 'HEAD', $Spec.TargetRef)
  } else {
    $res = Invoke-L2Git $RootDir @('update-ref', '--no-deref', '-m', 'l2sp update', 'HEAD', $Spec.TargetSha)
  }
  if ($res.Code -ne 0) { throw "git could not point HEAD at the new version: $(Get-L2FirstLine $res.Err)" }
  $left = @(Get-L2LocalChanges $RootDir | Where-Object { $Plan.Skip -notcontains $_.Path })
  $sorted = Get-L2RealChanges $RootDir $left $Spec.TargetSha $Spec.TargetSha
  if ($sorted.Same.Count -gt 0) { Write-L2PathList "  git status: $($sorted.Same.Count) file(s) match the version (or differ from it only in line endings) - left as they are:" $sorted.Same '    ' }
  $dirty = @($sorted.Real | ForEach-Object { "$($_.Code) $($_.Path)" })
  if ($dirty.Count -gt 0) { throw "git status is not clean after the switch: $($dirty -join ', ')" }
  $head = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', 'HEAD^{commit}')
  if (($head.Code -ne 0) -or ($head.Out.Trim() -ne $Spec.TargetSha)) { throw "HEAD is not the new version after the switch" }
}

# The switch. $Spec: TargetSha, TargetRef (refs/heads/<b> or detached), Policy (git | zip), Op (update | undo), Same (the same
# version), StepMap, MadeGit, RecordLines (the record "before" without its backup= line - only an update with a new version), CopyData, MaxFiles, MaxMb, Title,
# TxExtra (more key=value lines of tx.txt: world_format_from / world_format_to of an update, overlay=pending of a new git version).
# Returns @{ UpToDate; Op; BackupDir; BackupRel; Same }. A failure before the operation is open: a plain exception (nothing changed);
# after it: the snapshot is put back and the exception is final (New-L2Final).
function Switch-L2Tree {
  param($RootDir, [hashtable]$Spec)
  $result = @{ UpToDate = $false; Op = $Spec.Op; BackupDir = ''; BackupRel = ''; Same = [bool]$Spec.Same }
  $gitDir = Get-L2GitDir $RootDir
  if ([IO.File]::Exists((Join-Path $gitDir 'index.lock'))) {
    throw "Another git program works in the project folder (there is $($gitDir)\index.lock) - close it (an editor with git, a git window) and run again; if no git program runs, delete that index.lock."
  }
  if ($Spec.TargetRef -ne 'detached') { Assert-L2BranchFree $RootDir $Spec.TargetRef }
  $indexFile = Join-Path $gitDir 'l2sp_update_index'
  foreach ($stale in $indexFile, "$indexFile.lock") { if ([IO.File]::Exists($stale)) { Remove-Item -LiteralPath $stale -Force -ErrorAction Stop } }
  $headRes = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', 'HEAD^{commit}')
  $headSha = if ($headRes.Code -eq 0) { $headRes.Out.Trim() } else { '' }
  $plan = Get-L2Plan $RootDir $Spec.TargetSha $indexFile $Spec.Policy $headSha $Spec.StepMap ([bool]$Spec.Same)
  $op = $Spec.Op
  $work = @($plan.Replace + $plan.Remove + $plan.Blocker + $plan.Missing)
  # The leftovers as they look now: a link among them stops the run before any change (git lists the files behind a junction).
  $extras = Get-L2Extras $RootDir $indexFile $Spec.Policy
  Assert-L2NoLinks $RootDir @($extras.Files)
  if ($Spec.Same -and ($work.Count -eq 0)) {
    if ($extras.Files.Count -eq 0) {
      foreach ($nested in $extras.Nested) { Log "  not touched (a repository of its own): $nested" }
      Remove-Item -LiteralPath $indexFile -Force -ErrorAction SilentlyContinue
      $result.UpToDate = $true
      return $result
    }
    $op = 'leftovers'
  }
  $result.Op = $op
  # The snapshot folder, the bots' data copy and the target laid out under new\ - still no working file changed.
  $stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
  $kind = if ($op -eq 'undo') { 'undo' } else { 'update' }
  $backupRel = "backup\${kind}_$stamp"
  for ($n = 2; Test-Path -LiteralPath (Join-Path $RootDir $backupRel); $n++) { $backupRel = "backup\${kind}_${stamp}_$n" }
  $backupDir = Join-Path $RootDir $backupRel
  [void][IO.Directory]::CreateDirectory($backupDir)
  $result.BackupDir = $backupDir; $result.BackupRel = $backupRel
  # Owner's quiz 03.12: the copy has no derived data (kb\, map\, map_cache\; 14.12 - reports\) and no agent.ini - Copy-L2WorldData of setup\23_world.ps1.
  $data = Join-Path $RootDir 'server\game\data\aibots'
  if ($Spec.CopyData -and ($op -eq 'update') -and (Test-Path -LiteralPath $data)) {
    try { $copied = Copy-L2WorldData $data (Join-Path $backupDir 'aibots_data') }
    catch { throw "Cannot copy the bots' data to $backupRel\aibots_data - $(Get-L2ErrorText $_)" }
    Log "The bots' data (server\game\data\aibots without kb, map, map_cache, agent.ini and reports) is copied to $backupRel\aibots_data"
    foreach ($link in @($copied.Links)) { Log "  not in the copy - a link (a junction or a symbolic link), what is behind it is not copied: server\game\data\aibots\$link" }
  }
  $newDir = Join-Path $backupDir 'new'
  if (($plan.Replace.Count + $plan.Missing.Count) -gt 0) {
    $lay = Invoke-L2Git $RootDir @('checkout-index', '-a', "--prefix=$(($newDir -replace '\\', '/') + '/')") -ExtraEnv @{ GIT_INDEX_FILE = $indexFile }
    if ($lay.Code -ne 0) { throw "git checkout-index failed: $(Get-L2FirstLine $lay.Err)" }
  }
  # The operation opens: tx.txt, the copy of the index and of the record, an empty manifest, then the pointer.
  $headRef = Invoke-L2Git $RootDir @('symbolic-ref', '-q', 'HEAD')
  $headKind = if ($headRes.Code -ne 0) { 'unborn' } elseif ($headRef.Code -eq 0) { 'branch' } else { 'detached' }
  $refBefore = 'none'
  if ($Spec.TargetRef -ne 'detached') {
    $refNow = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', $Spec.TargetRef)
    if ($refNow.Code -eq 0) { $refBefore = $refNow.Out.Trim() }
  }
  $logsDir = Join-Path $RootDir 'setup\logs'
  $recordFile = Join-Path $logsDir '23_update_before.txt'
  $indexPath = Join-Path $gitDir 'index'
  $hasIndex = [IO.File]::Exists($indexPath)
  $hasRecord = [IO.File]::Exists($recordFile)
  $tx = @('format=1', "op=$op", "time=$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')", "policy=$($Spec.Policy)",
    "git=$(if ($Spec.MadeGit) { 'made' } else { 'was' })", "head_kind=$headKind",
    "head_ref=$(if ($headRef.Code -eq 0) { $headRef.Out.Trim() } else { 'none' })", "head_sha=$(if ($headSha) { $headSha } else { 'none' })",
    "target_sha=$($Spec.TargetSha)", "target_ref=$($Spec.TargetRef)", "target_ref_before=$refBefore",
    "index=$(if ($hasIndex) { 'yes' } else { 'no' })", "record=$(if ($hasRecord) { 'yes' } else { 'no' })")
  if ($Spec.TxExtra) { $tx += @($Spec.TxExtra) }
  Write-L2KeyFile (Join-Path $backupDir 'tx.txt') $tx
  if ($hasIndex) { Copy-Item -LiteralPath $indexPath -Destination (Join-Path $backupDir 'git_index') -Force -ErrorAction Stop }
  if ($hasRecord) { Copy-Item -LiteralPath $recordFile -Destination (Join-Path $backupDir 'before_prev.txt') -Force -ErrorAction Stop }
  $manifest = Join-Path $backupDir 'manifest.txt'
  [IO.File]::WriteAllText($manifest, '', (New-Object Text.UTF8Encoding($false)))
  [void][IO.Directory]::CreateDirectory($logsDir)
  Write-L2KeyFile (Join-Path $logsDir '23_update_pending.txt') @("backup=$backupRel", 'op=rollback')
  $ctx = @{ Root = $RootDir; FilesDir = (Join-Path $backupDir 'files'); NewDir = $newDir; Manifest = $manifest; Op = $op
    Lined = (New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)) }
  try {
    Log "`n== Snapshot and switch: $($Spec.Title) (backup: $backupRel) =="
    Invoke-L2Moves $ctx $work
    Log "`n== Leftovers ($(if ($Spec.Policy -eq 'zip') { 'everything the version has not and .gitignore does not name; src' } else { 'src' })) =="
    $extras = Get-L2Extras $RootDir $indexFile $Spec.Policy
    foreach ($nested in $extras.Nested) { Log "  not touched (a repository of its own): $nested" }
    foreach ($path in $extras.Files) { Assert-L2PathName $path }
    Assert-L2NoLinks $RootDir @($extras.Files)
    Assert-L2ExtraLimit $RootDir $extras.Files $Spec.MaxFiles $Spec.MaxMb
    Invoke-L2Moves $ctx @($extras.Files | ForEach-Object { @{ Path = $_; Reason = 'extra' } })
    Log "`n== Check =="
    $wrong = @(Get-L2TreeErrors $RootDir $Spec $indexFile $plan)
    if ($wrong.Count -gt 0) { throw "The folder does not match the version after the switch: $(@($wrong | Select-Object -First 20) -join ', ')" }
    Log "  the files are the version $(Get-L2Short $Spec.TargetSha)"
    Log "`n== Record =="
    Set-L2GitMeta $RootDir $Spec $plan
    if ($Spec.RecordLines) { Write-L2KeyFile $recordFile (@($Spec.RecordLines) + "backup=$backupRel") }
    Log "`n== Commit =="
    Remove-Item -LiteralPath (Join-Path $logsDir '23_update_pending.txt') -Force -ErrorAction Stop
  } catch {
    $why = (Get-L2ErrorText $_).TrimEnd('.')
    Log "  stopped: $why"
    try { $count = Restore-L2Snapshot $RootDir $backupDir }
    catch { throw (New-L2Final (Get-L2PutBackText $why $_)) }
    throw (New-L2Final "$why. The project files are back as they were ($count put back, backup: $backupRel).")
  }
  # The operation is closed (no pointer): only now tx.txt says so - state is never written inside an open operation.
  try { Set-L2KeyValue (Join-Path $backupDir 'tx.txt') 'state' 'done' } catch { Log "  tx.txt: state=done could not be written ($(Get-L2ErrorText $_))" }
  if (Test-Path -LiteralPath $newDir) { Remove-Item -LiteralPath $newDir -Recurse -Force -ErrorAction SilentlyContinue }
  Remove-Item -LiteralPath $indexFile -Force -ErrorAction SilentlyContinue
  return $result
}
