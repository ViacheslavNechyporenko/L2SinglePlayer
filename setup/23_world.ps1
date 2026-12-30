# Step 23, the bots' world (owner's quiz 03.12): the copies of server\game\data\aibots that step 23 makes, and putting the bots'
# memory back from one of them. Dot-sourced by setup\23_update.ps1 (and by the wizard) - only functions here, no top-level code; the
# helpers it needs are its own (no Log of the caller: Restore-L2World takes the log as -Log). Git only through Invoke-L2Git of the
# script that loads this file (head_sha of world.txt, the world format of a commit).
# A copy: backup\update_<time>\aibots_data (made by an update, tx.txt beside it) or backup\world_<time>\aibots_data (the world as it
# was before a return from a copy, world.txt beside it). A copy has no derived data: no kb\, map\, map_cache\ (step 09 and the server
# make them again), no reports\ (14.12: a harness makes them again) and no agent.ini (the settings of the web search); copies made
# before 03.12 may have them - they are never read.
# A copy is written to aibots_data.part and renamed to aibots_data when it is whole; only a whole copy (update: tx.txt beside it;
# world: world.txt copied=yes) is listed as Whole and can be returned. A link (junction, symbolic link) in the world stops a return
# before any change; a link on the way to a copy (backup\, its folder, aibots_data) makes the copy unusable.
# The parts of the world (every data\aibots path of src\aibots is in one of them - tools\setup_test\WorldTest.ps1 checks it):
#   soul   - memory\*.json (merged: the files of the copy go over, the file of a bot the copy has not stays), chronicle.json, legacy.json,
#            quest_log.json (14.12, owner's quiz: the journal of the live bots' quests, ADR-0059 - the history of the same world);
#   roads  - learned_routes.json, route_problems.json, route_edits.json, siege_posts.json, learned_skills.json, route_disputed.json
#            (10.12, owner's quiz: the disputed traps and dead ends of Core 07.12 - one picture of the roads with the two files above),
#            hotspots.json (14.12, owner's quiz: the spots where bots get stuck, ADR-0059),
#            goal_roads_found.json (16.12, owner's quiz: the roads to the goals the server found and the bots walked, ADR-0062),
#            agent_guides.json (21.12, the agent's choice: how to pass a quest, how to beat a boss - what the cloud agent has found out, ADR-0095),
#            dungeon_rooms.json (25.12, the agent's choice by the rule of hotspots.json: the rooms of the catacombs the owner showed and
#            described in the dungeon lab, ADR-0143 - his knowledge of the places),
#            raid_lab.json (27.12, the agent's choice by the same rule: the fight plans and the rules of raid fights the owner
#            dictated and confirmed in the raid lab, ADR-0144 - his knowledge; it names no character of the database),
#            crew_mix.txt (28.12, the agent's choice by the rule of hotspots.json: which make-ups of the Seven Signs crews lived
#            and which died, ADR-1003 - experience of the world; it names no character of the database),
#            textbook.json (28.12, the agent's choice by the rule of raid_lab.json: the rules of the dungeons and the starting
#            plans of the raids the labs worked out and the owner released to the bots, ADR-1005 - it names no character);
#   ledger - only with -Ledger: active.txt, retired.txt, companion.json (11.12, owner's quiz: who serves whom - it names characters
#            of the database, like active.txt), debts.json, clans.json, market.json, gear_gift.json, mana_gift.json,
#            siege_smiths.json, craftlab.json, questlab.json (14.12, owner's quiz: the quest lab names its test characters of the database,
#            like craftlab.json), dynamic.json (16.12, owner's quiz: the running plan of //aibot dynamic, ADR-0066 - an old plan over
#            the database of today would make bots a second time), crystal_orders.json (23.12, ADR-0101: what a crystallizer bot
#            owes a live player - it names characters of the database, like debts.json), dungeon_lab.json (25.12, the agent's
#            choice by the rule of questlab.json: the dungeon lab names its test characters of the database, ADR-0143),
#            population_order.json, population.json (29.12, ADR-2015: the bots ordered from the launcher and what came of the order, by
#            the rule of dynamic.json - an old order must not bring bots a second time; the two always go together);
#            buffer_schemes.json (28.12, the agent's choice by the rule of debts.json: the saved schemes of the players of the NPC
#            buffer, ADR-1004 - it names characters of the database);
#   never  - the settings (life.ini, debug.ini, agent.ini, synonyms.txt, door_packet.txt, crest_format.json, keep_items.json - 04.12:
#            the dear items of the map tab, Core 03.12; cloud_usage.json - 11.12, owner's quiz: the spending of the cloud model,
#            an old count would hide real money from its limits; traders.json - 16.12, owner's quiz: the goods and prices of the
#            Luxury Shop set on the settings page, ADR-0063; crystals.json - 23.12, ADR-0101: the owner's rules of crystallization,
#            edited by hand; gmshop.json - 28.12, ADR-1002: the owner's stock of the GM shop, set on the page "GM shop"; buffer.json - 28.12,
#            ADR-1004: the owner's stock of the NPC buffer, set on the page "Buffer") and the
#            derived data (kb\,
#            map\, map_cache\, web_cache.txt, archive\, route_disputed.json.bad - 10.12: a broken file the server set aside, copied as
#            evidence, never put back; rank_history.jsonl - 24.12, ADR-0105: the totals of every day for the page "Rating", copied,
#            never put back - an old copy would drop the days recorded since; party_stats.jsonl (and .1) - 25.12, ADR-0114: what the
#            parties of the bots make an hour, the same; reports\ - 14.12, owner's quiz: the reports of the offline harnesses for the map editor (the
#            page takes one of up to 32 MB) - not copied, like kb\ and map\: a harness makes them again).
# A file the copy has not stays as it is; nothing is deleted. The database is never touched.
# backup\world_<time>\world.txt (key=value): format=1, op=world, time, from (the copy, relative to the project folder), ledger=yes|no,
# head_sha (none - no commit, unknown - no git), copied=no|yes (yes - aibots_data beside it is the whole world from before the return),
# state=started -> done; a return that stopped in the middle is finished by the next return of the same copy (the same backup);
# a return of another copy marks it state=stopped (copied=yes - its aibots_data is still a whole copy) or state=dropped (copied=no).
# Lines of the log of a return: == Returning the bots' data from <copy> (...) ==, "  < <path>" (a file comes back from the copy).

# The parts of the world - the names under server\game\data\aibots.
function Get-L2WorldParts {
  param()
  return @{
    Soul = @('chronicle.json', 'legacy.json', 'quest_log.json'); SoulDir = 'memory'
    Roads = @('learned_routes.json', 'route_problems.json', 'route_edits.json', 'siege_posts.json', 'learned_skills.json', 'route_disputed.json', 'dungeon_rooms.json', 'raid_lab.json', 'crew_mix.txt', 'hotspots.json', 'goal_roads_found.json', 'agent_guides.json', 'textbook.json')
    Ledger = @('active.txt', 'retired.txt', 'companion.json', 'debts.json', 'clans.json', 'market.json', 'gear_gift.json', 'mana_gift.json', 'siege_smiths.json', 'dungeon_lab.json', 'population_order.json', 'population.json', 'craftlab.json', 'questlab.json', 'dynamic.json', 'raid_lessons.json', 'cloud_bots.json', 'crystal_orders.json', 'buffer_schemes.json')
    Settings = @('life.ini', 'debug.ini', 'agent.ini', 'synonyms.txt', 'door_packet.txt', 'crest_format.json', 'keep_items.json', 'cloud_usage.json', 'traders.json', 'crystals.json', 'gmshop.json', 'buffer.json')
    Derived = @('kb', 'map', 'map_cache', 'web_cache.txt', 'archive', 'route_disputed.json.bad', 'rank_history.jsonl', 'party_stats.jsonl', 'party_stats.jsonl.1', 'reports')
    NotCopied = @('kb', 'map', 'map_cache', 'agent.ini', 'reports')
  }
}

# A line of the log: the log function (or script block) of the caller, else the console.
function Write-L2WorldLine {
  param($Sink, $Text)
  if ($Sink) { & $Sink $Text } else { Write-Host $Text }
}

# key=value files (world.txt, tx.txt); $null - no file.
function Read-L2WorldKeys {
  param($FilePath)
  if ((-not $FilePath) -or (-not [IO.File]::Exists($FilePath))) { return $null }
  $map = @{}
  foreach ($line in [IO.File]::ReadAllLines($FilePath)) {
    if ($line -match '^\s*([a-z_]+)\s*=\s*(.*?)\s*$') { $map[$Matches[1]] = $Matches[2] }
  }
  return $map
}

# A key=value file written whole: a temporary file next to it, then a replace - a killed run leaves the old file or the new one. 28.12:
# the temporary file is on the disk itself (Flush) before the replace - a power cut does not leave the name on an empty file.
function Write-L2WorldKeys {
  param($FilePath, $Lines)
  $temporary = "$FilePath.tmp"
  $keyBytes = (New-Object Text.UTF8Encoding($false)).GetBytes((@($Lines | ForEach-Object { "$_`r`n" }) -join ''))
  $keyStream = New-Object IO.FileStream($temporary, [IO.FileMode]::Create, [IO.FileAccess]::Write, [IO.FileShare]::None)
  try { $keyStream.Write($keyBytes, 0, $keyBytes.Length); $keyStream.Flush($true) } finally { $keyStream.Dispose() }
  if ([IO.File]::Exists($FilePath)) { [IO.File]::Replace($temporary, $FilePath, [NullString]::Value) }
  else { [IO.File]::Move($temporary, $FilePath) }
}

# One key of an existing key=value file set (its line replaced, or added); no file - nothing is written.
function Set-L2WorldKey {
  param($FilePath, $KeyName, $KeyValue)
  if (-not [IO.File]::Exists($FilePath)) { return }
  $kept = @([IO.File]::ReadAllLines($FilePath) | Where-Object { $_ -notmatch "^\s*$KeyName\s*=" })
  Write-L2WorldKeys $FilePath ($kept + "$KeyName=$KeyValue")
}

# The copy of a world without the derived data: everything under $From but kb\, map\, map_cache\, agent.ini and reports\ of its top level.
# Links (junctions, symbolic links) are not entered and not copied. The copy is written to <$To>.part and renamed to $To only when it
# is whole - a killed run leaves a .part folder, never a $To that looks whole. Returns @{ Files = the number copied; Left = what was
# left out (the names of the top level, the links); Links = the links left out, relative to $From }.
function Copy-L2WorldData {
  param($From, $To)
  if (-not [IO.Directory]::Exists($From)) { throw "the bots' data folder $From is missing" }
  $partDir = "$To.part"
  if ([IO.Directory]::Exists($To) -or [IO.File]::Exists($To)) { throw "$To is there already" }
  if ([IO.Directory]::Exists($partDir) -or [IO.File]::Exists($partDir)) { throw "a part of an earlier copy is there ($partDir)" }
  $notCopied = (Get-L2WorldParts).NotCopied
  $tally = @{ Files = 0; Left = @(); Links = @(); Base = [IO.Path]::GetFullPath("$From").TrimEnd('\') }
  [void][IO.Directory]::CreateDirectory($partDir)
  foreach ($entry in [IO.Directory]::GetFileSystemEntries($From)) {
    $name = [IO.Path]::GetFileName($entry)
    if ($notCopied -contains $name) { $tally.Left += $name; continue }
    Copy-L2WorldTree $entry (Join-Path $partDir $name) $tally
  }
  [IO.Directory]::Move($partDir, $To)
  return @{ Files = $tally.Files; Left = $tally.Left; Links = $tally.Links }
}

# The links (junctions, symbolic links) in a world folder where Copy-L2WorldData goes: the folder itself and every path under it but
# the names of the top level it never copies. Paths relative to $Dir ('' - the folder itself); none - an empty list.
function Find-L2WorldLinks {
  param($Dir)
  $found = @()
  if (-not [IO.Directory]::Exists($Dir)) { return $found }
  if (([IO.File]::GetAttributes($Dir) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { return @('') }
  $notCopied = (Get-L2WorldParts).NotCopied
  $base = [IO.Path]::GetFullPath("$Dir").TrimEnd('\')
  $pending = New-Object 'System.Collections.Generic.Stack[string]'
  foreach ($entry in [IO.Directory]::GetFileSystemEntries($Dir)) { if ($notCopied -notcontains [IO.Path]::GetFileName($entry)) { $pending.Push($entry) } }
  while ($pending.Count -gt 0) {
    $entry = $pending.Pop()
    $attributes = [IO.File]::GetAttributes($entry)
    if (($attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) { $found += [IO.Path]::GetFullPath($entry).Substring($base.Length + 1); continue }
    if (($attributes -band [IO.FileAttributes]::Directory) -ne 0) { foreach ($inner in [IO.Directory]::GetFileSystemEntries($entry)) { $pending.Push($inner) } }
  }
  return $found
}

# One entry of Copy-L2WorldData: a file is copied, a folder is made and its entries copied, a link is left out.
function Copy-L2WorldTree {
  param($FromPath, $ToPath, $Tally)
  $attributes = [IO.File]::GetAttributes($FromPath)
  if (($attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
    $Tally.Left += $FromPath
    $Tally.Links += [IO.Path]::GetFullPath($FromPath).Substring($Tally.Base.Length + 1)
    return
  }
  if (($attributes -band [IO.FileAttributes]::Directory) -ne 0) {
    [void][IO.Directory]::CreateDirectory($ToPath)
    foreach ($inner in [IO.Directory]::GetFileSystemEntries($FromPath)) { Copy-L2WorldTree $inner (Join-Path $ToPath ([IO.Path]::GetFileName($inner))) $Tally }
    return
  }
  [IO.File]::Copy($FromPath, $ToPath, $true)
  $Tally.Files++
}

# The name of a copy as step 23 writes it: the folder of aibots_data relative to the project folder (backup\update_...); a folder
# outside the project - its full path.
function Get-L2WorldRel {
  param($RootDir, $CopyPath)
  $full = [IO.Path]::GetFullPath("$CopyPath").TrimEnd('\')
  if ([IO.Path]::GetFileName($full) -ieq 'aibots_data') { $full = [IO.Path]::GetDirectoryName($full) }
  $base = [IO.Path]::GetFullPath("$RootDir").TrimEnd('\') + '\'
  if ($full.StartsWith($base, [StringComparison]::OrdinalIgnoreCase)) { return $full.Substring($base.Length) }
  return $full
}

# Is the copy whole? update_*: its tx.txt and aibots_data are there; world_*: world.txt says copied=yes (aibots_data is there).
function Test-L2WorldWhole {
  param($CopyFolder, $Kind)
  if (-not [IO.Directory]::Exists((Join-Path $CopyFolder 'aibots_data'))) { return $false }
  if ($Kind -eq 'update') { return [IO.File]::Exists((Join-Path $CopyFolder 'tx.txt')) }
  $keys = Read-L2WorldKeys (Join-Path $CopyFolder 'world.txt')
  return ([bool]$keys -and ($keys.copied -eq 'yes'))
}

# A copy named relative to the project folder (backup\update_<time> or backup\world_<time>, with or without \aibots_data):
# @{ Dir = its aibots_data (full path); Problem = '' } or @{ Dir = ''; Problem = why it cannot be used }. The full path must lie under
# <project>\backup\, no part of it from backup\ down to aibots_data may be a link, it is not the bots' data folder, the copy is whole.
function Find-L2WorldCopy {
  param($RootDir, $Rel)
  $found = @{ Dir = ''; Problem = '' }
  $text = ("$Rel".Trim() -replace '/', '\').TrimEnd('\')
  $expected = 'a folder backup\update_... or backup\world_... with aibots_data is expected'
  if ((-not $text) -or ($text.IndexOfAny([IO.Path]::GetInvalidPathChars()) -ge 0) -or [IO.Path]::IsPathRooted($text)) { $found.Problem = "No copy of the bots' data at '$Rel' ($expected)"; return $found }
  $parts = @($text -split '\\')
  if (($parts -contains '..') -or ($parts -contains '.') -or ($parts[0] -ine 'backup') -or ($parts.Count -lt 2) -or ($parts.Count -gt 3) -or (($parts.Count -eq 3) -and ($parts[2] -ine 'aibots_data'))) {
    $found.Problem = "No copy of the bots' data at $text ($expected)"; return $found
  }
  $name = $parts[1]
  $kind = if ($name -match '^update_') { 'update' } elseif ($name -match '^world_') { 'world' } else { '' }
  if ((-not $kind) -or ($name -match '\.part$') -or ($name.IndexOfAny([IO.Path]::GetInvalidFileNameChars()) -ge 0) -or ($name -match '[*?]')) {
    $found.Problem = "No copy of the bots' data at $text ($expected)"; return $found
  }
  try {
    $backupFull = [IO.Path]::GetFullPath([IO.Path]::Combine("$RootDir", 'backup')).TrimEnd('\') + '\'
    $copyFolder = [IO.Path]::GetFullPath([IO.Path]::Combine("$RootDir", 'backup', $name)).TrimEnd('\')
  } catch { $found.Problem = "No copy of the bots' data at $text ($expected)"; return $found }
  $dataFull = $copyFolder + '\aibots_data'
  if (-not $dataFull.StartsWith($backupFull, [StringComparison]::OrdinalIgnoreCase)) { $found.Problem = "No copy of the bots' data at $text (it is not under backup\)"; return $found }
  if (-not [IO.Directory]::Exists($dataFull)) { $found.Problem = "No copy of the bots' data at $text ($expected)"; return $found }
  $rootLength = [IO.Path]::GetFullPath("$RootDir").TrimEnd('\').Length + 1
  foreach ($step in @($backupFull.TrimEnd('\'), $copyFolder, $dataFull)) {
    if (([IO.File]::GetAttributes($step) -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
      $found.Problem = "The copy $text cannot be used: $($step.Substring($rootLength)) is a link (a junction or a symbolic link)"; return $found
    }
  }
  $worldFull = [IO.Path]::GetFullPath((Join-Path $RootDir 'server\game\data\aibots')).TrimEnd('\')
  if ($dataFull -ieq $worldFull) { $found.Problem = "The copy $text is the bots' data folder itself"; return $found }
  if (-not (Test-L2WorldWhole $copyFolder $kind)) {
    $why = if ($kind -eq 'update') { 'no tx.txt beside aibots_data' } else { 'world.txt does not say copied=yes' }
    $found.Problem = "The copy backup\$name is not whole ($why)"; return $found
  }
  $found.Dir = $dataFull
  return $found
}

# The aibots_data folder of a whole copy named relative to the project folder (Find-L2WorldCopy); '' - it cannot be used.
function Resolve-L2WorldCopy {
  param($RootDir, $Rel)
  return (Find-L2WorldCopy $RootDir $Rel).Dir
}

# The commit the folder is at for world.txt: its SHA, none (no commit), unknown (no git or no Invoke-L2Git).
function Get-L2WorldHead {
  param($RootDir)
  if (-not (Get-Command Invoke-L2Git -CommandType Function -ErrorAction SilentlyContinue)) { return 'unknown' }
  try { $head = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', 'HEAD^{commit}') } catch { return 'unknown' }
  if ($head.Code -eq 0) { return $head.Out.Trim() }
  return 'none'
}

# The world format of a version (setup\world_format.txt, one line - a number): of a commit ($Commit) by git, of the files on the
# disk ($Commit '' - a ZIP install has no commit). No file, or no number in its first line - 1 (the format before the file).
function Get-L2WorldFormat {
  param($RootDir, $Commit)
  $text = $null
  if ($Commit) {
    $shown = Invoke-L2Git $RootDir @('show', "${Commit}:setup/world_format.txt")
    if ($shown.Code -eq 0) { $text = $shown.Out }
  } else {
    $onDisk = Join-Path $RootDir 'setup\world_format.txt'
    if ([IO.File]::Exists($onDisk)) { $text = [IO.File]::ReadAllText($onDisk) }
  }
  if ($null -eq $text) { return 1 }
  $number = 0
  if ([int]::TryParse((@("$text" -split "`r?`n")[0]).Trim().TrimStart([char]0xFEFF), [ref]$number)) { return $number }
  return 1
}

# Every copy of the world under backup\ (folders update_* and world_* with aibots_data), the newest first. Wrap the call in @().
# Rel (backup\update_...), Dir (its aibots_data), Kind (update | world), Time (of tx.txt / world.txt; no file - the time the folder was
# made), FromRef / FromSha / ToRef / ToSha (tx.txt: head_ref, head_sha, target_ref, target_sha; world.txt: from, head_sha), Done
# (state=done), Known ($false - no tx.txt / world.txt with a time), Whole (Test-L2WorldWhole: update - tx.txt beside aibots_data;
# world - world.txt copied=yes; only a whole copy can be returned). A copy still being written (aibots_data.part) is not listed.
function Get-L2WorldCopies {
  param($RootDir)
  $backupRoot = Join-Path $RootDir 'backup'
  if (-not [IO.Directory]::Exists($backupRoot)) { return }
  $found = @()
  foreach ($dir in [IO.Directory]::GetDirectories($backupRoot)) {
    $name = [IO.Path]::GetFileName($dir)
    if ($name -match '\.part$') { continue }
    if ($name -match '^update_') { $kind = 'update'; $keyName = 'tx.txt' }
    elseif ($name -match '^world_') { $kind = 'world'; $keyName = 'world.txt' }
    else { continue }
    $dataDir = Join-Path $dir 'aibots_data'
    if (-not [IO.Directory]::Exists($dataDir)) { continue }
    $keys = Read-L2WorldKeys (Join-Path $dir $keyName)
    $copy = [pscustomobject]@{ Rel = "backup\$name"; Dir = $dataDir; Kind = $kind; Time = ''; FromRef = ''; FromSha = ''; ToRef = ''; ToSha = ''; Done = $false; Known = $false
      Whole = (Test-L2WorldWhole $dir $kind) }
    if ($keys -and $keys.time) {
      $copy.Known = $true
      $copy.Time = $keys.time
      $copy.Done = ($keys.state -eq 'done')
      $copy.FromSha = "$($keys.head_sha)"
      if ($kind -eq 'update') { $copy.FromRef = "$($keys.head_ref)"; $copy.ToRef = "$($keys.target_ref)"; $copy.ToSha = "$($keys.target_sha)" }
      else { $copy.FromRef = "$($keys.from)" }
    } else { $copy.Time = [IO.Directory]::GetCreationTime($dir).ToString('yyyy-MM-dd HH:mm:ss') }
    $found += $copy
  }
  $found | Sort-Object -Property @{ Expression = 'Time'; Descending = $true }, @{ Expression = 'Rel'; Descending = $true }
}

# The copy made when the folder left the branch $Branch: the newest finished (state=done) copy of an update from refs/heads/<branch>
# to another branch - not an update inside that branch, not a run that was put back; $null - none.
function Get-L2LeaveCopy {
  param($RootDir, $Branch)
  $own = "refs/heads/$Branch"
  foreach ($copy in @(Get-L2WorldCopies $RootDir)) {
    if (($copy.Kind -eq 'update') -and $copy.Whole -and $copy.Known -and $copy.Done -and ($copy.FromRef -ceq $own) -and ($copy.ToRef -cne $own)) { return $copy }
  }
  return $null
}

# The returns of the world that did not finish (world.txt says state=started), the newest first: @{ Rel; Dir; Keys }.
function Get-L2WorldOpen {
  param($RootDir)
  $backupRoot = Join-Path $RootDir 'backup'
  if (-not [IO.Directory]::Exists($backupRoot)) { return }
  $open = @()
  foreach ($dir in [IO.Directory]::GetDirectories($backupRoot, 'world_*')) {
    $keys = Read-L2WorldKeys (Join-Path $dir 'world.txt')
    if ($keys -and ($keys.state -eq 'started')) { $open += [pscustomobject]@{ Rel = "backup\$([IO.Path]::GetFileName($dir))"; Dir = $dir; Keys = $keys; Time = "$($keys.time)" } }
  }
  $open | Sort-Object -Property @{ Expression = 'Time'; Descending = $true }, @{ Expression = 'Rel'; Descending = $true }
}

# The return of the world from a copy ($CopyDir - its aibots_data): first the world now goes whole to backup\world_<time>\aibots_data
# (world.txt: state=started, copied=no -> yes), then the soul and the roads (and with -Ledger the ledger) of the copy go over the files
# of server\game\data\aibots, then state=done. A return of the same copy that stopped in the middle is finished with its own backup
# (the world in it is the one from before that return). $Log - the log function of the caller (a script block; none - the console).
# Returns @{ BackupRel; Restored = the paths put back (relative to aibots); Skipped = the paths the copy has not }.
function Restore-L2World {
  param($RootDir, $CopyDir, [switch]$Ledger, $Log = $null)
  $worldDir = Join-Path $RootDir 'server\game\data\aibots'
  if ((-not $CopyDir) -or (-not [IO.Directory]::Exists($CopyDir))) { throw "The copy of the bots' data is missing ($CopyDir). Nothing was changed." }
  if (-not [IO.Directory]::Exists((Join-Path $RootDir 'server\game\data'))) { throw "The server is not installed (no server\game\data) - there is nowhere to put the bots' data back. Nothing was changed." }
  if ([IO.Path]::GetFullPath("$CopyDir").TrimEnd('\') -ieq [IO.Path]::GetFullPath($worldDir).TrimEnd('\')) { throw "The copy is the bots' data folder itself ($CopyDir) - choose a copy in backup\. Nothing was changed." }
  # A link in the world: its copy would miss what is behind it, and a file put back through it would land outside the world.
  $links = @(Find-L2WorldLinks $worldDir)
  if ($links.Count -gt 0) {
    $shown = 'server\game\data\aibots' + $(if ($links[0]) { "\$($links[0])" } else { '' })
    throw "Nothing was changed: $shown is a link (a junction or a symbolic link) - the world cannot be copied safely$(if ($links.Count -gt 1) { " ($($links.Count) links: $($links -join ', '))" }). Make it a plain folder or file and run again."
  }
  $parts = Get-L2WorldParts
  $fromRel = Get-L2WorldRel $RootDir $CopyDir
  $ledgerWord = if ($Ledger) { 'yes' } else { 'no' }
  # 1. Returns that did not finish: the newest one of the same copy is finished now, the others are marked.
  $resumeRel = ''
  $open = @(Get-L2WorldOpen $RootDir)
  for ($i = 0; $i -lt $open.Count; $i++) {
    $earlier = $open[$i]
    if (($i -eq 0) -and ($earlier.Keys.copied -eq 'yes') -and ($earlier.Keys.from -ieq $fromRel) -and ($earlier.Keys.ledger -eq $ledgerWord)) { $resumeRel = $earlier.Rel; continue }
    $whole = ($earlier.Keys.copied -eq 'yes')
    Set-L2WorldKey (Join-Path $earlier.Dir 'world.txt') 'state' $(if ($whole) { 'stopped' } else { 'dropped' })
    $what = if ($whole) { "the world from before it is in $($earlier.Rel)\aibots_data" } else { "its copy of the world is not whole ($($earlier.Rel)) and is not used" }
    Write-L2WorldLine $Log "An earlier return of the bots' data from $($earlier.Keys.from) stopped in the middle - $what."
  }
  if ($resumeRel) {
    $backupRel = $resumeRel
    Write-L2WorldLine $Log "The last return of the bots' data from $fromRel stopped in the middle - it is finished now; the world from before it is in $backupRel\aibots_data."
  } else {
    $stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
    $backupRel = "backup\world_$stamp"
    for ($n = 2; Test-Path -LiteralPath (Join-Path $RootDir $backupRel); $n++) { $backupRel = "backup\world_${stamp}_$n" }
    $backupDir = Join-Path $RootDir $backupRel
    $keyFile = Join-Path $backupDir 'world.txt'
    $copyTo = Join-Path $backupDir 'aibots_data'
    try {
      [void][IO.Directory]::CreateDirectory($backupDir)
      Write-L2WorldKeys $keyFile @('format=1', 'op=world', "time=$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')", "from=$fromRel", "ledger=$ledgerWord",
        "head_sha=$(Get-L2WorldHead $RootDir)", 'copied=no', 'state=started')
      Write-L2WorldLine $Log "The bots' data now (server\game\data\aibots) is copied to $backupRel\aibots_data first."
      if ([IO.Directory]::Exists($worldDir)) { $null = Copy-L2WorldData $worldDir $copyTo } else { [void][IO.Directory]::CreateDirectory($copyTo) }
      Set-L2WorldKey $keyFile 'copied' 'yes'
    } catch { throw "Cannot copy the bots' data to $backupRel\aibots_data - $($_.Exception.Message). The bots' data is not changed." }
  }
  # 2. The parts of the copy over the files of the world. A failure here leaves the world half returned: the exception carries the
  # backup (Data['L2WorldBackup']) - the same return run again finishes it with that backup, or a return from the backup goes back.
  $restored = @()
  $skipped = @()
  try {
    $names = @($parts.Soul + $parts.Roads)
    $title = "the memory of the bots, the chronicle and the legacy; the learned roads, the dead ends, the road edits, the siege posts, the learned skills$(if ($Ledger) { '; the ledger' })"
    Write-L2WorldLine $Log "`n== Returning the bots' data from $fromRel ($title) =="
    [void][IO.Directory]::CreateDirectory($worldDir)
    if ($Ledger) { $names += $parts.Ledger } else { Write-L2WorldLine $Log "  the ledger is not touched (it comes back only with -Ledger): $($parts.Ledger -join ', ')" }
    foreach ($name in $names) {
      $source = Join-Path $CopyDir $name
      if (-not [IO.File]::Exists($source)) { $skipped += $name; Write-L2WorldLine $Log "  not in the copy - kept as it is: $name"; continue }
      Write-L2WorldLine $Log "  < $name"
      [IO.File]::Copy($source, (Join-Path $worldDir $name), $true)
      $restored += $name
    }
    $memoryFrom = Join-Path $CopyDir $parts.SoulDir
    $memoryTo = Join-Path $worldDir $parts.SoulDir
    if ([IO.Directory]::Exists($memoryFrom)) {
      [void][IO.Directory]::CreateDirectory($memoryTo)
      $fromCopy = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
      foreach ($file in [IO.Directory]::GetFiles($memoryFrom)) {
        $name = [IO.Path]::GetFileName($file)
        if ([IO.Path]::GetExtension($name) -ine '.json') { continue }
        [void]$fromCopy.Add($name)
        Write-L2WorldLine $Log "  < $($parts.SoulDir)\$name"
        [IO.File]::Copy($file, (Join-Path $memoryTo $name), $true)
        $restored += "$($parts.SoulDir)\$name"
      }
      $own = @([IO.Directory]::GetFiles($memoryTo) | Where-Object { ([IO.Path]::GetExtension($_) -ieq '.json') -and (-not $fromCopy.Contains([IO.Path]::GetFileName($_))) })
      if ($own.Count -gt 0) { Write-L2WorldLine $Log "  the memory of $($own.Count) bot(s) the copy has not stays as it is" }
    } else { $skipped += "$($parts.SoulDir)\"; Write-L2WorldLine $Log "  not in the copy - kept as it is: $($parts.SoulDir)\" }
  } catch {
    $err = $_.Exception
    while (($err -is [Management.Automation.MethodInvocationException]) -and $err.InnerException) { $err = $err.InnerException }
    $failure = New-Object Exception("$($err.Message)".Trim(), $err)
    $failure.Data['L2WorldBackup'] = $backupRel
    $failure.Data['L2WorldFrom'] = $fromRel
    throw $failure
  }
  try { Set-L2WorldKey (Join-Path (Join-Path $RootDir $backupRel) 'world.txt') 'state' 'done' }
  catch { Write-L2WorldLine $Log "  world.txt: state=done could not be written ($($_.Exception.Message))" }
  Write-L2WorldLine $Log "The bots' data is back from ${fromRel}: $($restored.Count) file(s) put back, $($skipped.Count) not in the copy; the world from before it is in $backupRel\aibots_data."
  return [pscustomobject]@{ BackupRel = $backupRel; Restored = $restored; Skipped = $skipped }
}
