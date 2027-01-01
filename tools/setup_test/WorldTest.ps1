# Checks setup\23_world.ps1 (owner's quiz 03.12: the copies of the bots' world and putting the bots' memory back from one of them) on
# temporary folders - the real server folder and the real backup\ are not touched:
#  - the file: only functions, param() everywhere, ASCII, CRLF, nothing removed (no Remove-Item, no Delete), no "FAILED" in a catch;
#  - the parts of the world against the module: every data\aibots path of src\aibots\*.java is in exactly one part, no part names a
#    path the module has not;
#  - Copy-L2WorldData (no kb\, map\, map_cache\, agent.ini, reports\; memory\, archive\ and the rest whole; a link not entered);
#  - Get-L2WorldCopies (tx.txt / world.txt read, no file - Known $false, the order), Get-L2LeaveCopy (the copy of leaving main, not
#    an update inside main, not a run that was put back), Resolve-L2WorldCopy, Get-L2WorldFormat (a temporary git repository);
#  - Restore-L2World: the world first to backup\world_* (world.txt started -> done), memory merged, soul and roads back, the ledger only
#    with -Ledger, settings and derived data never, a file the copy has not kept, a return stopped in the middle finished by the next
#    one (the same backup), refusals that change nothing;
#  - the names of variables of the files dot-sourced together (Get-NameClashes of UpdateWizardTest.ps1): step 23 + 23_world.ps1, the
#    wizard + 23_world.ps1 (wave 2 dot-sources it there).
# Every key check also runs a spoiled copy of the function (the text of setup\23_world.ps1 with one change) - the check must catch it.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\WorldTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Setup = Join-Path $Root 'setup'
$WorldScript = Join-Path $Setup '23_world.ps1'
$Engine = Join-Path $Setup '23_update_tree.ps1'
$Work = Join-Path $env:TEMP ("l2worldtest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$Utf8 = New-Object Text.UTF8Encoding($false)
$script:Checks = 0
$script:Failed = 0
function Check { param($title, [bool]$ok) $script:Checks++; if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" } }
function Get-Tree { param($scriptFile) $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs); if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }; return $ast }
function Get-Body {
  param($scriptFile, $functionName)
  $fn = (Get-Tree $scriptFile).FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn.Body.GetScriptBlock()
}
function Write-TestFile { param($dir, $rel, $text) $path = Join-Path $dir $rel; [void][IO.Directory]::CreateDirectory((Split-Path -Parent $path)); [IO.File]::WriteAllText($path, $text, $Utf8) }
function Read-TestFile { param($dir, $rel) $path = Join-Path $dir $rel; if (Test-Path -LiteralPath $path -PathType Leaf) { return [IO.File]::ReadAllText($path).Trim() }; return $null }
function Test-TestPath { param($dir, $rel) return (Test-Path -LiteralPath (Join-Path $dir $rel)) }
# "As it was": every file under a folder - its path and SHA-256.
function Get-DirHash {
  param($dir)
  if (-not (Test-Path -LiteralPath $dir)) { return 'none' }
  $full = (Resolve-Path -LiteralPath $dir).ProviderPath.TrimEnd('\')
  $rows = foreach ($file in @(Get-ChildItem -LiteralPath $full -Recurse -Force -File)) { "$($file.FullName.Substring($full.Length + 1))|$((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash)" }
  return ((@($rows) | Sort-Object) -join "`n")
}
function Read-Keys { param($file) $map = @{}; if (Test-Path -LiteralPath $file) { foreach ($row in [IO.File]::ReadAllLines($file)) { if ($row -match '^([a-z_]+)=(.*)$') { $map[$Matches[1]] = $Matches[2] } } }; return $map }

# Every function of 23_world.ps1 (and Invoke-L2Git of the engine: head_sha, the world format) - the real ones.
$WorldFunctions = @((Get-Tree $WorldScript).FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $false) | ForEach-Object { $_.Name })
function Use-RealWorld { foreach ($fn in $WorldFunctions) { Set-Item "function:script:$fn" (Get-Body $WorldScript $fn) } }
Use-RealWorld
foreach ($fn in 'Invoke-L2Git', 'Split-L2Zero') { Set-Item "function:$fn" (Get-Body $Engine $fn) }
# A spoiled copy of one function in place of the real one for $action; '(the spoil did not apply)' when $old is not in the text.
function Use-Spoiled {
  param($functionName, $old, $new, $action)
  $text = [IO.File]::ReadAllText($WorldScript)
  if (-not $text.Contains($old)) { return '(the spoil did not apply)' }
  $spoiledFile = Join-Path $Work 'spoiled_world.ps1'
  [IO.File]::WriteAllText($spoiledFile, $text.Replace($old, $new), $Utf8)
  Set-Item "function:$functionName" (Get-Body $spoiledFile $functionName)
  try { return (& $action) } finally { Use-RealWorld }
}
$script:LogLines = New-Object 'System.Collections.Generic.List[string]'
$TestLog = { param($Text) $script:LogLines.Add("$Text") }

try {
  "== the file setup\23_world.ps1"
  $tree = Get-Tree $WorldScript
  $loose = @($tree.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check "only functions, no top-level code, no param of its own ($($WorldFunctions.Count) functions)" (($loose.Count -eq 0) -and (-not $tree.ParamBlock) -and ($WorldFunctions.Count -ge 10))
  $noParam = @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) } | ForEach-Object { $_.Name })
  Check "every function declares its parameters with param()$(if ($noParam) { ': ' + ($noParam -join ', ') })" ($noParam.Count -eq 0)
  $raw = [IO.File]::ReadAllText($WorldScript)
  Check 'ASCII only, CRLF line ends only' ((-not ([IO.File]::ReadAllBytes($WorldScript) | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($raw -replace "`r`n", '') -notmatch "[`r`n]"))
  Check 'nothing is removed: no Remove-Item, no ::Delete, no Move-Item' (-not ($raw -match 'Remove-Item|::Delete\(|Move-Item'))
  $failedCatch = @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true) | Where-Object { $_.Body.Extent.Text.Contains('FAILED') })
  Check 'no catch writes FAILED (the end line is the step''s)' ($failedCatch.Count -eq 0)
  $formatText = [IO.File]::ReadAllText((Join-Path $Setup 'world_format.txt'))
  Check 'setup\world_format.txt is one line "1" with CRLF' ($formatText -ceq "1`r`n")

  "== the parts of the world against the module (src\aibots\*.java)"
  $named = New-Object 'System.Collections.Generic.HashSet[string]' ([StringComparer]::OrdinalIgnoreCase)
  foreach ($javaFile in @(Get-ChildItem -LiteralPath (Join-Path $Root 'src\aibots') -Filter '*.java' -File)) {
    $javaText = [IO.File]::ReadAllText($javaFile.FullName)
    foreach ($m in [regex]::Matches($javaText, 'Path\.of\("data",\s*"aibots",\s*"([^"]+)"')) { [void]$named.Add($m.Groups[1].Value) }
    foreach ($m in [regex]::Matches($javaText, 'new File\("data/aibots/([^"/]+)')) { [void]$named.Add($m.Groups[1].Value) }
    # 11.12 (owner's quiz): a name kept apart from its folder - Path.of("data", "aibots") and FILE_NAME = "companion.json" (AiCompanionState).
    if ($javaText -match 'Path\.of\("data",\s*"aibots"\)') { foreach ($m in [regex]::Matches($javaText, 'static final String [A-Z_]*FILE[A-Z_]* = "([^"]+)"')) { [void]$named.Add($m.Groups[1].Value) } }
  }
  function Test-PartsCover {
    $parts = Get-L2WorldParts
    $all = @($parts.Soul + $parts.SoulDir + $parts.Roads + $parts.Ledger + $parts.Settings + $parts.Derived)
    $twice = @($all | Group-Object { $_.ToLowerInvariant() } | Where-Object { $_.Count -gt 1 } | ForEach-Object { $_.Name })
    $outside = @($named | Where-Object { $all -notcontains $_ })
    $stale = @($all | Where-Object { -not $named.Contains($_) })
    return @{ Ok = (($twice.Count -eq 0) -and ($outside.Count -eq 0) -and ($stale.Count -eq 0)); Twice = $twice; Outside = $outside; Stale = $stale }
  }
  $cover = Test-PartsCover
  Check "every data\aibots path of the module ($($named.Count)) is in exactly one part, no part names a path the module has not$(if (-not $cover.Ok) { ': twice ' + ($cover.Twice -join ',') + '; in no part ' + ($cover.Outside -join ',') + '; not in the module ' + ($cover.Stale -join ',') })" (($named.Count -ge 25) -and $cover.Ok)
  Check 'the module names the files of the quiz (memory, chronicle.json, market.json, crest_format.json, map_cache, archive, cloud_usage.json, companion.json)' (-not (@('memory', 'chronicle.json', 'market.json', 'crest_format.json', 'map_cache', 'archive', 'cloud_usage.json', 'companion.json') | Where-Object { -not $named.Contains($_) }))
  $spoiled = Use-Spoiled 'Get-L2WorldParts' "'craftlab.json', 'questlab.json', 'dynamic.json', 'raid_lessons.json', 'cloud_bots.json', 'crystal_orders.json', 'buffer_schemes.json')" "'questlab.json', 'dynamic.json', 'raid_lessons.json', 'cloud_bots.json', 'crystal_orders.json', 'buffer_schemes.json')" { (Test-PartsCover).Ok }
  Check 'spoil caught (craftlab.json left out of the ledger): a path in no part' ($spoiled -eq $false)
  $spoiled = Use-Spoiled 'Get-L2WorldParts' "'hotspots.json', 'goal_roads_found.json', 'agent_guides.json', 'textbook.json')" "'hotspots.json', 'goal_roads_found.json', 'agent_guides.json', 'textbook.json', 'life.ini')" { (Test-PartsCover).Ok }
  Check 'spoil caught (life.ini in the roads too): a path in two parts' ($spoiled -eq $false)
  $parts = Get-L2WorldParts
  # 04.12 (owner's quiz): keep_items.json (Core 03.12, the dear items of the map tab) is a setting - never comes back from a copy.
  # 11.12 (owner's quiz): cloud_usage.json (the spending of the cloud model) is a setting too; companion.json (who serves whom) is in the ledger.
  # 14.12 (owner's quiz): quest_log.json in the soul, hotspots.json in the roads, questlab.json in the ledger, reports\ derived and not copied.
  # 16.12 (owner's quiz): goal_roads_found.json in the roads, dynamic.json (the running plan of new bots) in the ledger, traders.json in the settings.
  # 23.12 (ADR-0101): crystal_orders.json (what a crystallizer bot owes a live player) in the ledger, crystals.json (the owner's rules) in the settings.
  # 24.12 (ADR-0105): rank_history.jsonl (the daily totals of the page "Rating") is derived: copied, never put back.
  # 25.12 (ADR-0143): dungeon_rooms.json (the rooms the owner showed) in the roads, dungeon_lab.json (the lab's test characters) in the ledger.
  # 29.12 (ADR-2015): population_order.json, population.json (the bots ordered from the launcher) in the ledger, by the rule of dynamic.json.
  # 27.12 (ADR-0144): raid_lab.json (the fight plans and rules of the raid lab) in the roads.
  # 28.12 (ADR-1003): crew_mix.txt (which make-ups of the Seven Signs crews lived) in the roads.
  # 28.12 (ADR-1005): textbook.json (the rules and the raid plans released to the bots) in the roads.
  # 28.12 (ADR-1004, the review): buffer_schemes.json (the saved schemes of the players of the NPC buffer - it names characters) in the ledger.
  # 25.12 (ADR-0114): party_stats.jsonl (what the parties of the bots make an hour) - the same.
  Check 'the parts of the quiz: soul (quest_log.json in it), roads (hotspots.json, goal_roads_found.json, agent_guides.json), ledger (companion.json, questlab.json, dynamic.json, raid_lessons.json, cloud_bots.json, crystal_orders.json), never (settings + derived, keep_items.json, cloud_usage.json, traders.json, crystals.json, gmshop.json and buffer.json in the settings, reports derived), not copied = kb, map, map_cache, agent.ini, reports' ((($parts.Soul -join ',') -eq 'chronicle.json,legacy.json,quest_log.json') -and ($parts.SoulDir -eq 'memory') -and (($parts.Roads -join ',') -eq 'learned_routes.json,route_problems.json,route_edits.json,siege_posts.json,learned_skills.json,route_disputed.json,dungeon_rooms.json,raid_lab.json,crew_mix.txt,hotspots.json,goal_roads_found.json,agent_guides.json,textbook.json') -and (($parts.Ledger -join ',') -eq 'active.txt,retired.txt,companion.json,debts.json,clans.json,market.json,gear_gift.json,mana_gift.json,siege_smiths.json,dungeon_lab.json,population_order.json,population.json,craftlab.json,questlab.json,dynamic.json,raid_lessons.json,cloud_bots.json,crystal_orders.json,buffer_schemes.json') -and (($parts.Settings -join ',') -eq 'life.ini,debug.ini,agent.ini,synonyms.txt,door_packet.txt,crest_format.json,keep_items.json,cloud_usage.json,traders.json,crystals.json,gmshop.json,buffer.json') -and (($parts.Derived -join ',') -eq 'kb,map,map_cache,web_cache.txt,archive,route_disputed.json.bad,rank_history.jsonl,party_stats.jsonl,party_stats.jsonl.1,reports') -and (($parts.NotCopied -join ',') -eq 'kb,map,map_cache,agent.ini,reports'))

  "== Copy-L2WorldData"
  $src = Join-Path $Work 'copy_src'
  $world0 = [ordered]@{ 'kb\npcs.json' = 'kb'; 'map\index.html' = 'map'; 'map_cache\v2\t.png' = 'tile'; 'agent.ini' = 'agent'; 'life.ini' = 'life'
    'memory\orard.json' = 'mem'; 'archive\20261201\memory\old.json' = 'old mem'; 'chronicle.json' = 'chron'; 'web_cache.txt' = 'web'; 'kbx\keep.txt' = 'kbx'; 'memory\kb\deep.json' = 'deep'
    'reports\coverage.json' = 'report' }
  foreach ($rel in $world0.Keys) { Write-TestFile $src $rel $world0[$rel] }
  $outside = Join-Path $Work 'outside'
  Write-TestFile $outside 'secret.txt' 'outside'
  New-Item -ItemType Junction -Path (Join-Path $src 'linked') -Target $outside | Out-Null
  $dst = Join-Path $Work 'copy_dst'
  $tally = Copy-L2WorldData $src $dst
  Check 'the copy has no kb\, map\, map_cache\, agent.ini, reports\ (top level only)' ((-not (Test-TestPath $dst 'kb')) -and (-not (Test-TestPath $dst 'map')) -and (-not (Test-TestPath $dst 'map_cache')) -and (-not (Test-TestPath $dst 'agent.ini')) -and (-not (Test-TestPath $dst 'reports')))
  Check 'the copy has memory\, archive\, life.ini, chronicle.json, web_cache.txt, kbx\ and memory\kb\ (not top level) byte for byte' (((Read-TestFile $dst 'memory\orard.json') -eq 'mem') -and ((Read-TestFile $dst 'archive\20261201\memory\old.json') -eq 'old mem') -and ((Read-TestFile $dst 'life.ini') -eq 'life') -and ((Read-TestFile $dst 'chronicle.json') -eq 'chron') -and ((Read-TestFile $dst 'web_cache.txt') -eq 'web') -and ((Read-TestFile $dst 'kbx\keep.txt') -eq 'kbx') -and ((Read-TestFile $dst 'memory\kb\deep.json') -eq 'deep'))
  Check 'a junction inside is not entered, not copied (the folder outside untouched); the tally: 7 files, 6 left out, Links = linked' ((-not (Test-TestPath $dst 'linked')) -and ((Read-TestFile $outside 'secret.txt') -eq 'outside') -and ($tally.Files -eq 7) -and (@($tally.Left).Count -eq 6) -and ((@($tally.Links) -join ',') -eq 'linked'))
  Check 'the source is as it was; no copy_dst.part left (renamed when whole)' (((Read-TestFile $src 'kb\npcs.json') -eq 'kb') -and (-not (Test-Path -LiteralPath "$dst.part")))
  $spoiled = Use-Spoiled 'Get-L2WorldParts' "NotCopied = @('kb', 'map', 'map_cache', 'agent.ini', 'reports')" "NotCopied = @('kb', 'map', 'map_cache', 'reports')" { $d = Join-Path $Work 'copy_dst2'; $null = Copy-L2WorldData $src $d; Test-TestPath $d 'agent.ini' }
  Check 'spoil caught (agent.ini not in NotCopied): agent.ini in the copy' ($spoiled -eq $true)
  $spoiled = Use-Spoiled 'Get-L2WorldParts' "NotCopied = @('kb', 'map', 'map_cache', 'agent.ini', 'reports')" "NotCopied = @('kb', 'map', 'map_cache', 'agent.ini')" { $d = Join-Path $Work 'copy_dst3'; $null = Copy-L2WorldData $src $d; Test-TestPath $d 'reports' }
  Check 'spoil caught (reports not in NotCopied): reports\ in the copy' ($spoiled -eq $true)
  New-Item -ItemType Junction -Path (Join-Path $src 'memory\deeplink') -Target $outside | Out-Null
  $tallyDeep = Copy-L2WorldData $src (Join-Path $Work 'copy_dst_deep')
  Check 'a junction deeper inside (memory\deeplink): in Links, not copied' (((@($tallyDeep.Links) | Sort-Object) -join ',') -eq 'linked,memory\deeplink')
  [IO.Directory]::Delete((Join-Path $src 'memory\deeplink'), $false)
  # A copy that fails in the middle (a file held by a program): no $To, only $To.part - never a copy that looks whole.
  function Test-CutCopy {
    param($name)
    $to = Join-Path $Work $name
    $held = New-Object IO.FileStream((Join-Path $src 'life.ini'), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
    $failed = $false
    try { $null = Copy-L2WorldData $src $to } catch { $failed = $true } finally { $held.Dispose() }
    return ($failed -and (-not (Test-Path -LiteralPath $to)) -and (Test-Path -LiteralPath "$to.part"))
  }
  Check 'a copy that fails in the middle (life.ini held): no copy_cut, only copy_cut.part' (Test-CutCopy 'copy_cut')
  $said = ''
  try { $null = Copy-L2WorldData $src (Join-Path $Work 'copy_cut') } catch { $said = "$($_.Exception.Message)" }
  Check 'a copy over the .part of an earlier one: refused (nothing written over it)' ($said -match 'a part of an earlier copy is there')
  $spoiled = Use-Spoiled 'Copy-L2WorldData' '$partDir = "$To.part"' '$partDir = $To' { Test-CutCopy 'copy_cut2' }
  Check 'spoil caught (the copy written straight to $To): a cut copy looks whole' ($spoiled -eq $false)
  "== Find-L2WorldLinks"
  $linkWorld = Join-Path $Work 'linkworld'
  Write-TestFile $linkWorld 'memory\a.json' 'a'
  New-Item -ItemType Junction -Path (Join-Path $linkWorld 'kb') -Target $outside | Out-Null
  Check 'a junction at kb\ (never copied) is not a link of the world' (@(Find-L2WorldLinks $linkWorld).Count -eq 0)
  New-Item -ItemType Junction -Path (Join-Path $linkWorld 'memory\in') -Target $outside | Out-Null
  Check 'a junction at memory\in: found (relative path)' ((@(Find-L2WorldLinks $linkWorld) -join ',') -eq 'memory\in')
  $linkTop = Join-Path $Work 'linktop'
  New-Item -ItemType Junction -Path $linkTop -Target $linkWorld | Out-Null
  Check 'the world folder itself a junction: '''' (the folder itself)' ((@(Find-L2WorldLinks $linkTop).Count -eq 1) -and (@(Find-L2WorldLinks $linkTop)[0] -eq ''))
  [IO.Directory]::Delete($linkTop, $false)
  [IO.Directory]::Delete((Join-Path $linkWorld 'memory\in'), $false)
  [IO.Directory]::Delete((Join-Path $linkWorld 'kb'), $false)
  [IO.Directory]::Delete((Join-Path $src 'linked'), $false)

  "== Resolve-L2WorldCopy, Get-L2WorldRel"
  $proj = Join-Path $Work 'proj'
  Write-TestFile $proj 'backup\update_20200101_100000\aibots_data\chronicle.json' 'x'
  Write-TestFile $proj 'backup\update_20200101_100000\tx.txt' 'time=2020-01-01 10:00:00'
  Write-TestFile $proj 'backup\update_empty\tx.txt' 'op=update'
  Write-TestFile $proj 'backup\update_notx\aibots_data\chronicle.json' 'no tx'
  Write-TestFile $proj 'backup\world_20200102_100000\aibots_data\chronicle.json' 'whole'
  Write-TestFile $proj 'backup\world_20200102_100000\world.txt' "time=2020-01-02 10:00:00`r`ncopied=yes`r`nstate=done"
  Write-TestFile $proj 'backup\world_20200103_100000\aibots_data\chronicle.json' 'cut'
  Write-TestFile $proj 'backup\world_20200103_100000\world.txt' "time=2020-01-03 10:00:00`r`ncopied=no`r`nstate=started"
  Write-TestFile $proj 'backup\update_20200104_100000.part\aibots_data\chronicle.json' 'part'
  Write-TestFile $proj 'backup\update_20200104_100000.part\tx.txt' 'time=2020-01-04 10:00:00'
  Write-TestFile $proj 'backup\update_20200105_100000\aibots_data.part\chronicle.json' 'half'
  Write-TestFile $proj 'backup\update_20200105_100000\tx.txt' 'time=2020-01-05 10:00:00'
  Write-TestFile $proj 'backup\other\aibots_data\chronicle.json' 'other'
  Write-TestFile $proj 'server\game\data\aibots\chronicle.json' 'the world'
  Write-TestFile $proj 'backup\update_20200106_100000\tx.txt' 'time=2020-01-06 10:00:00'
  New-Item -ItemType Junction -Path (Join-Path $proj 'backup\update_20200106_100000\aibots_data') -Target (Join-Path $proj 'server\game\data\aibots') | Out-Null
  New-Item -ItemType Junction -Path (Join-Path $proj 'backup\update_20200107_100000') -Target (Join-Path $proj 'backup\update_20200101_100000') | Out-Null
  $want = Join-Path $proj 'backup\update_20200101_100000\aibots_data'
  Check 'backup\update_x, backup/update_x/, backup\update_x\aibots_data - its aibots_data (full path); a whole world_* too' (((Resolve-L2WorldCopy $proj 'backup\update_20200101_100000') -eq $want) -and ((Resolve-L2WorldCopy $proj 'backup/update_20200101_100000/') -eq $want) -and ((Resolve-L2WorldCopy $proj 'backup\update_20200101_100000\aibots_data') -eq $want) -and ((Resolve-L2WorldCopy $proj 'backup\world_20200102_100000') -eq (Join-Path $proj 'backup\world_20200102_100000\aibots_data')))
  Check 'not a copy: no aibots_data, a missing folder, outside backup\, .., ., a full path, empty, deeper than aibots_data, not update_ / world_ - ''''' (-not (@('backup\update_empty', 'backup\nope', 'server\game\data', 'server\game\data\aibots', 'backup\..\server', 'backup\..\backup\update_20200101_100000', 'backup\.\update_20200101_100000', "$want", '', 'backup', 'backup\update_20200101_100000\aibots_data\memory', 'backup\other') | Where-Object { (Resolve-L2WorldCopy $proj $_) -ne '' }))
  $problems = [ordered]@{ 'backup\update_notx' = 'is not whole \(no tx\.txt'; 'backup\world_20200103_100000' = 'is not whole \(world\.txt does not say copied=yes'; 'backup\update_20200104_100000.part' = 'No copy of the bots'' data'; 'backup\update_20200105_100000' = 'No copy of the bots'' data'
    'backup\update_20200106_100000' = 'backup\\update_20200106_100000\\aibots_data is a link'; 'backup\update_20200107_100000' = 'backup\\update_20200107_100000 is a link'; 'backup\..\server' = 'No copy of the bots'' data' }
  $wrongProblems = @($problems.Keys | Where-Object { $found = Find-L2WorldCopy $proj $_; ($found.Dir -ne '') -or ($found.Problem -notmatch $problems[$_]) })
  Check "Find-L2WorldCopy: the reason - not whole (no tx.txt; copied=no), a .part folder, aibots_data.part only, a junction on aibots_data (to the world folder) or on the copy folder$(if ($wrongProblems) { ': ' + ($wrongProblems -join ', ') })" ($wrongProblems.Count -eq 0)
  Check 'Get-L2WorldRel: the folder of aibots_data relative to the project' (((Get-L2WorldRel $proj $want) -eq 'backup\update_20200101_100000') -and ((Get-L2WorldRel $proj (Join-Path $Work 'elsewhere')) -eq (Join-Path $Work 'elsewhere')))
  $findSpoils = @(
    @('a link on the way allowed', '-band [IO.FileAttributes]::ReparsePoint) -ne 0) {', '-band [IO.FileAttributes]::ReparsePoint) -ne 0 -and $false) {', 'backup\update_20200107_100000'),
    @('a copy that is not whole allowed', 'if (-not (Test-L2WorldWhole $copyFolder $kind)) {', 'if ($false) {', 'backup\update_notx'),
    @('a .part folder allowed', " -or (`$name -match '\.part$')", '', 'backup\update_20200104_100000.part')
  )
  foreach ($spoil in $findSpoils) {
    $spoiled = Use-Spoiled 'Find-L2WorldCopy' $spoil[1] $spoil[2] ([scriptblock]::Create("Resolve-L2WorldCopy '$proj' '$($spoil[3])'"))
    Check "spoil caught ($($spoil[0])): $($spoil[3]) resolves" (($spoiled -ne '') -and ($spoiled -ne '(the spoil did not apply)'))
  }
  $odd = @('backup\update_20200101_100000:x', 'backup\update_2020*', 'backup\update_20200101_100000|x','backup\\update_20200101_100000\\..\\..\\server')
  $oddWrong = @($odd | Where-Object { $text = $_; try { $found = Find-L2WorldCopy $proj $text; ($found.Dir -ne '') -or (-not $found.Problem) } catch { $true } })
  Check "odd names (a stream, a wildcard, a bad character, doubled separators with ..): a reason, never an exception or a folder$(if ($oddWrong) { ': ' + ($oddWrong -join ' | ') })" ($oddWrong.Count -eq 0)
  [IO.Directory]::Delete((Join-Path $proj 'backup\update_20200106_100000\aibots_data'), $false)
  [IO.Directory]::Delete((Join-Path $proj 'backup\update_20200107_100000'), $false)

  "== Get-L2WorldCopies, Get-L2LeaveCopy"
  $cp = Join-Path $Work 'copies'
  function New-Copy {
    param($name, $keyName, [string[]]$keyLines)
    Write-TestFile $cp "backup\$name\aibots_data\chronicle.json" $name
    if ($keyName) { [IO.File]::WriteAllLines((Join-Path $cp "backup\$name\$keyName"), $keyLines, $Utf8) }
  }
  New-Copy 'update_20200101_100000' 'tx.txt' @('format=1', 'op=update', 'time=2020-01-01 10:00:00', 'head_ref=refs/heads/main', 'head_sha=aaa', 'target_sha=bbb', 'target_ref=refs/heads/stage', 'state=done')
  New-Copy 'update_20200102_100000' 'tx.txt' @('format=1', 'op=update', 'time=2020-01-02 10:00:00', 'head_ref=refs/heads/main', 'head_sha=bbb', 'target_sha=ccc', 'target_ref=refs/heads/main', 'state=done')
  New-Copy 'update_20200103_100000' 'tx.txt' @('format=1', 'op=update', 'time=2020-01-03 10:00:00', 'head_ref=refs/heads/main', 'head_sha=ccc', 'target_sha=ddd', 'target_ref=refs/heads/dev', 'state=back')
  New-Copy 'update_20200104_100000' 'tx.txt' @('format=1', 'op=update', 'time=2020-01-04 10:00:00', 'head_ref=refs/heads/stage', 'head_sha=ddd', 'target_sha=eee', 'target_ref=refs/heads/main', 'state=done')
  New-Copy 'world_20200105_100000' 'world.txt' @('format=1', 'op=world', 'time=2020-01-05 10:00:00', 'from=backup\update_20200101_100000', 'ledger=no', 'head_sha=fff', 'copied=yes', 'state=done')
  New-Copy 'update_old_no_tx' '' @()
  Write-TestFile $cp 'backup\update_20200106_100000\tx.txt' 'time=2020-01-06 10:00:00'
  Write-TestFile $cp 'backup\undo_20200107_100000\aibots_data\chronicle.json' 'undo'
  Write-TestFile $cp 'backup\other\aibots_data\chronicle.json' 'other'
  New-Copy 'world_20200108_100000' 'world.txt' @('format=1', 'op=world', 'time=2020-01-08 10:00:00', 'from=backup\update_20200101_100000', 'ledger=no', 'head_sha=fff', 'copied=no', 'state=dropped')
  New-Copy 'update_20200109_100000.part' 'tx.txt' @('format=1', 'op=update', 'time=2020-01-09 10:00:00', 'head_ref=refs/heads/main', 'head_sha=aaa', 'target_sha=bbb', 'target_ref=refs/heads/stage', 'state=done')
  Write-TestFile $cp 'backup\update_20200110_100000\aibots_data.part\chronicle.json' 'half'
  [IO.File]::WriteAllLines((Join-Path $cp 'backup\update_20200110_100000\tx.txt'), [string[]]@('format=1', 'op=update', 'time=2020-01-10 10:00:00', 'head_ref=refs/heads/main', 'head_sha=aaa', 'target_sha=bbb', 'target_ref=refs/heads/stage', 'state=done'), $Utf8)
  $copies = @(Get-L2WorldCopies $cp)
  $order = ($copies | ForEach-Object { $_.Rel }) -join ','
  Check "the copies: update_* and world_* with aibots_data (no *.part folder, no aibots_data.part only), the newest first, no tx.txt first by the time the folder was made ($order)" ($order -eq 'backup\update_old_no_tx,backup\world_20200108_100000,backup\world_20200105_100000,backup\update_20200104_100000,backup\update_20200103_100000,backup\update_20200102_100000,backup\update_20200101_100000')
  $wholeOf = (($copies | ForEach-Object { "$($_.Rel)=$($_.Whole)" }) -join ',')
  Check "Whole: an update with tx.txt, a world with copied=yes; not an update without tx.txt, not a world with copied=no ($wholeOf)" ($wholeOf -eq 'backup\update_old_no_tx=False,backup\world_20200108_100000=False,backup\world_20200105_100000=True,backup\update_20200104_100000=True,backup\update_20200103_100000=True,backup\update_20200102_100000=True,backup\update_20200101_100000=True')
  $spoiled = Use-Spoiled 'Test-L2WorldWhole' "return ([bool]`$keys -and (`$keys.copied -eq 'yes'))" 'return [bool]$keys' { (@(Get-L2WorldCopies $cp) | Where-Object { $_.Rel -eq 'backup\world_20200108_100000' }).Whole }
  Check 'spoil caught (copied not read): the cut world copy is Whole' ($spoiled -eq $true)
  $spoiled = Use-Spoiled 'Get-L2WorldCopies' "if (`$name -match '\.part$') { continue }" '' { (@(Get-L2WorldCopies $cp) | ForEach-Object { $_.Rel }) -join ',' }
  Check 'spoil caught (*.part folders listed): another list' (($spoiled -ne $order) -and ($spoiled -ne '(the spoil did not apply)'))
  $first = $copies | Where-Object { $_.Rel -eq 'backup\update_20200101_100000' }
  Check 'tx.txt read: Kind update, Time, FromRef / FromSha / ToRef / ToSha, Done, Known, Dir' (($first.Kind -eq 'update') -and ($first.Time -eq '2020-01-01 10:00:00') -and ($first.FromRef -eq 'refs/heads/main') -and ($first.FromSha -eq 'aaa') -and ($first.ToRef -eq 'refs/heads/stage') -and ($first.ToSha -eq 'bbb') -and $first.Done -and $first.Known -and ($first.Dir -eq (Join-Path $cp 'backup\update_20200101_100000\aibots_data')))
  $noTx = $copies | Where-Object { $_.Rel -eq 'backup\update_old_no_tx' }
  $worldCopy = $copies | Where-Object { $_.Rel -eq 'backup\world_20200105_100000' }
  $back = $copies | Where-Object { $_.Rel -eq 'backup\update_20200103_100000' }
  Check 'no tx.txt: Known $false, not Done, Time = the time the folder was made' ((-not $noTx.Known) -and (-not $noTx.Done) -and ($noTx.Time -match '^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d$') -and ($noTx.Time -gt '2020-01-06'))
  Check 'world.txt read: Kind world, FromRef = from, FromSha = head_sha, Done; a put-back update (state=back) is not Done' (($worldCopy.Kind -eq 'world') -and ($worldCopy.FromRef -eq 'backup\update_20200101_100000') -and ($worldCopy.FromSha -eq 'fff') -and $worldCopy.Done -and (-not $back.Done))
  $spoiled = Use-Spoiled 'Get-L2WorldCopies' "@{ Expression = 'Time'; Descending = `$true }, @{ Expression = 'Rel'; Descending = `$true }" "@{ Expression = 'Rel'; Descending = `$true }" { (@(Get-L2WorldCopies $cp) | ForEach-Object { $_.Rel }) -join ',' }
  Check 'spoil caught (sorted by name only): another order' ($spoiled -ne $order)
  $spoiled = Use-Spoiled 'Get-L2WorldCopies' "if (-not [IO.Directory]::Exists(`$dataDir)) { continue }" '' { @(Get-L2WorldCopies $cp).Count }
  Check 'spoil caught (folders without aibots_data listed): more copies' ($spoiled -ne $copies.Count)
  $leave = Get-L2LeaveCopy $cp 'main'
  Check 'Get-L2LeaveCopy main: the copy of main -> stage (not main -> main, not the put-back main -> dev)' ($leave -and ($leave.Rel -eq 'backup\update_20200101_100000'))
  $leaveStage = Get-L2LeaveCopy $cp 'stage'
  Check 'Get-L2LeaveCopy stage: the copy of stage -> main; dev: none' ($leaveStage -and ($leaveStage.Rel -eq 'backup\update_20200104_100000') -and ($null -eq (Get-L2LeaveCopy $cp 'dev')))
  $spoiled = Use-Spoiled 'Get-L2LeaveCopy' ' -and $copy.Done' '' { (Get-L2LeaveCopy $cp 'main').Rel }
  Check 'spoil caught (Done not checked): the put-back run is taken' ($spoiled -eq 'backup\update_20200103_100000')
  $spoiled = Use-Spoiled 'Get-L2LeaveCopy' ' -and ($copy.ToRef -cne $own)' '' { (Get-L2LeaveCopy $cp 'main').Rel }
  Check 'spoil caught (the target not checked): the update inside main is taken' ($spoiled -eq 'backup\update_20200102_100000')
  Check 'no backup\ folder: no copies, no leave copy' ((@(Get-L2WorldCopies (Join-Path $Work 'nothing')).Count -eq 0) -and ($null -eq (Get-L2LeaveCopy (Join-Path $Work 'nothing') 'main')))

  "== Get-L2WorldFormat"
  $repo = Join-Path $Work 'fmtrepo'
  $null = Invoke-L2Git $null @('init', '-q', $repo)
  function Save-Commit { param($message) $null = Invoke-L2Git $repo @('add', '-A'); $null = Invoke-L2Git $repo @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '--allow-empty', '-m', $message); return (Invoke-L2Git $repo @('rev-parse', 'HEAD')).Out.Trim() }
  Write-TestFile $repo 'README.txt' 'x'
  $noFile = Save-Commit 'no file'
  [void][IO.Directory]::CreateDirectory((Join-Path $repo 'setup')); [IO.File]::WriteAllText((Join-Path $repo 'setup\world_format.txt'), "2`r`n", $Utf8)
  $two = Save-Commit 'format 2'
  [IO.File]::WriteAllText((Join-Path $repo 'setup\world_format.txt'), "0`r`n", $Utf8)
  $zero = Save-Commit 'format 0'
  [IO.File]::WriteAllText((Join-Path $repo 'setup\world_format.txt'), "two`r`n", $Utf8)
  $junk = Save-Commit 'not a number'
  Check 'a commit without the file - 1; with "2" - 2; with "0" - 0 (zero is a value); with "two" - 1' (((Get-L2WorldFormat $repo $noFile) -eq 1) -and ((Get-L2WorldFormat $repo $two) -eq 2) -and ((Get-L2WorldFormat $repo $zero) -eq 0) -and ((Get-L2WorldFormat $repo $junk) -eq 1))
  $zipLike = Join-Path $Work 'ziplike'
  Write-TestFile $zipLike 'setup\world_format.txt' '3'
  Check 'no commit (a ZIP install): the file on the disk - 3; no file - 1' (((Get-L2WorldFormat $zipLike '') -eq 3) -and ((Get-L2WorldFormat (Join-Path $Work 'nothing') '') -eq 1))
  $spoiled = Use-Spoiled 'Get-L2WorldFormat' 'if ($null -eq $text) { return 1 }' 'if ($null -eq $text) { return 0 }' { Get-L2WorldFormat $repo $noFile }
  Check 'spoil caught (no file - 0): not 1' ($spoiled -ne 1)
  Check 'the real setup\world_format.txt of the project: 1' ((Get-L2WorldFormat $Root '') -eq 1)

  "== Restore-L2World"
  # The world now and a copy: each part has a file in both, some only in one of them.
  $nowFiles = [ordered]@{ 'memory\a.json' = 'a now'; 'memory\c.json' = 'c now'; 'chronicle.json' = 'chron now'; 'legacy.json' = 'legacy now'; 'learned_routes.json' = 'routes now'
    'route_edits.json' = 'edits now'; 'active.txt' = 'active now'; 'clans.json' = 'clans now'; 'life.ini' = 'life now'; 'agent.ini' = 'agent now'; 'kb\npcs.json' = 'kb now'
    'map\index.html' = 'map now'; 'map_cache\v2\t.png' = 'tile now'; 'web_cache.txt' = 'web now'; 'archive\s1\memory\z.json' = 'archive now'; 'crest_format.json' = 'crest now'; 'route_disputed.json.bad' = 'bad now' }
  $copyFiles = [ordered]@{ 'memory\a.json' = 'a copy'; 'memory\b.json' = 'b copy'; 'memory\notes.txt' = 'not json'; 'chronicle.json' = 'chron copy'; 'legacy.json' = 'legacy copy'
    'learned_routes.json' = 'routes copy'; 'route_problems.json' = 'problems copy'; 'siege_posts.json' = 'posts copy'; 'learned_skills.json' = 'skills copy'; 'active.txt' = 'active copy'
    'clans.json' = 'clans copy'; 'debts.json' = 'debts copy'; 'life.ini' = 'life copy'; 'agent.ini' = 'agent copy'; 'synonyms.txt' = 'syn copy'; 'kb\npcs.json' = 'kb copy'
    'map\index.html' = 'map copy'; 'web_cache.txt' = 'web copy'; 'archive\s1\memory\z.json' = 'archive copy'; 'crest_format.json' = 'crest copy'; 'debug.ini' = 'debug copy'; 'door_packet.txt' = 'door copy'; 'route_disputed.json' = 'disputed copy'; 'route_disputed.json.bad' = 'bad copy' }
  function New-WorldProject {
    param($name)
    $dir = Join-Path $Work $name
    foreach ($rel in $nowFiles.Keys) { Write-TestFile $dir "server\game\data\aibots\$rel" $nowFiles[$rel] }
    foreach ($rel in $copyFiles.Keys) { Write-TestFile $dir "backup\update_20200101_100000\aibots_data\$rel" $copyFiles[$rel] }
    return $dir
  }
  function Get-WorldBackups { param($dir) return @(Get-ChildItem -LiteralPath (Join-Path $dir 'backup') -Directory -Filter 'world_*' -ErrorAction SilentlyContinue | Sort-Object Name) }
  $r1 = New-WorldProject 'r1'
  $w1 = Join-Path $r1 'server\game\data\aibots'
  $copy1 = Join-Path $r1 'backup\update_20200101_100000\aibots_data'
  $script:LogLines.Clear()
  $got = Restore-L2World -RootDir $r1 -CopyDir $copy1 -Log $TestLog
  $wb = @(Get-WorldBackups $r1)
  $wk = Read-Keys (Join-Path $wb[0].FullName 'world.txt')
  Check 'the world now first in backup\world_*\aibots_data: the world as it was (a and c now, no b), no kb / map / map_cache / agent.ini' (($wb.Count -eq 1) -and ((Read-TestFile $wb[0].FullName 'aibots_data\memory\a.json') -eq 'a now') -and ((Read-TestFile $wb[0].FullName 'aibots_data\memory\c.json') -eq 'c now') -and (-not (Test-TestPath $wb[0].FullName 'aibots_data\memory\b.json')) -and ((Read-TestFile $wb[0].FullName 'aibots_data\active.txt') -eq 'active now') -and (-not (Test-TestPath $wb[0].FullName 'aibots_data\kb')) -and (-not (Test-TestPath $wb[0].FullName 'aibots_data\agent.ini')))
  Check "world.txt: format=1, op=world, time, from=backup\update_..., ledger=no, head_sha, copied=yes, state=done ($(($wk.Keys | Sort-Object) -join ','))" (($wk.format -eq '1') -and ($wk.op -eq 'world') -and ($wk.time -match '^\d{4}-') -and ($wk.from -eq 'backup\update_20200101_100000') -and ($wk.ledger -eq 'no') -and ($wk.head_sha -eq 'none') -and ($wk.copied -eq 'yes') -and ($wk.state -eq 'done'))
  Check 'memory merged: a and b from the copy, c (not in the copy) as it was, notes.txt (not .json) not taken' (((Read-TestFile $w1 'memory\a.json') -eq 'a copy') -and ((Read-TestFile $w1 'memory\b.json') -eq 'b copy') -and ((Read-TestFile $w1 'memory\c.json') -eq 'c now') -and (-not (Test-TestPath $w1 'memory\notes.txt')))
  Check 'the soul and the roads back: chronicle, legacy, learned_routes, route_problems, siege_posts, learned_skills, route_disputed of the copy' (-not (@('chronicle.json|chron copy', 'legacy.json|legacy copy', 'learned_routes.json|routes copy', 'route_problems.json|problems copy', 'siege_posts.json|posts copy', 'learned_skills.json|skills copy', 'route_disputed.json|disputed copy') | Where-Object { $pair = $_.Split('|'); (Read-TestFile $w1 $pair[0]) -ne $pair[1] }))
  Check 'a file the copy has not (route_edits.json) - kept as it is, named in Skipped and in the log' (((Read-TestFile $w1 'route_edits.json') -eq 'edits now') -and (@($got.Skipped) -contains 'route_edits.json') -and ($script:LogLines -contains '  not in the copy - kept as it is: route_edits.json'))
  Check 'without -Ledger the ledger is not touched (active, clans as they were, no debts.json), the log says so' (((Read-TestFile $w1 'active.txt') -eq 'active now') -and ((Read-TestFile $w1 'clans.json') -eq 'clans now') -and (-not (Test-TestPath $w1 'debts.json')) -and (@($script:LogLines | Where-Object { $_ -match '^  the ledger is not touched' }).Count -eq 1))
  $neverOk = (-not (@('life.ini|life now', 'agent.ini|agent now', 'kb\npcs.json|kb now', 'map\index.html|map now', 'map_cache\v2\t.png|tile now', 'web_cache.txt|web now', 'archive\s1\memory\z.json|archive now', 'crest_format.json|crest now', 'route_disputed.json.bad|bad now') | Where-Object { $pair = $_.Split('|'); (Read-TestFile $w1 $pair[0]) -ne $pair[1] })) -and (-not (Test-TestPath $w1 'synonyms.txt')) -and (-not (Test-TestPath $w1 'debug.ini')) -and (-not (Test-TestPath $w1 'door_packet.txt'))
  Check 'settings and derived data never: life.ini, agent.ini, crest_format.json, kb, map, map_cache, web_cache.txt, archive as they were; synonyms.txt, debug.ini, door_packet.txt not made' $neverOk
  Check "the result: BackupRel, Restored (9 paths: 2 memory + 2 soul + 5 roads), the copy itself untouched" (($got.BackupRel -eq "backup\$($wb[0].Name)") -and (@($got.Restored) -contains 'memory\a.json') -and (@($got.Restored) -contains 'chronicle.json') -and (@($got.Restored).Count -eq 9) -and ((Read-TestFile $copy1 'memory\a.json') -eq 'a copy'))
  Check 'the log: the copy first, the title, "< <path>" for each file put back, the end line names the backup' (($script:LogLines[0] -match "^The bots' data now .* is copied to backup\\world_") -and (@($script:LogLines | Where-Object { $_ -match '^\r?\n?== Returning the bots'' data from backup\\update_20200101_100000 \(' }).Count -eq 1) -and ($script:LogLines -contains '  < memory\b.json') -and ($script:LogLines[$script:LogLines.Count - 1] -match "back from backup\\update_20200101_100000: 9 file\(s\) put back, .*backup\\world_"))
  $script:LogLines.Clear()
  $got2 = Restore-L2World -RootDir $r1 -CopyDir $copy1 -Ledger -Log $TestLog
  $wb = @(Get-WorldBackups $r1)
  $wk2 = Read-Keys (Join-Path (Join-Path $r1 $got2.BackupRel) 'world.txt')
  Check 'with -Ledger: a second backup (ledger=yes), active, clans, debts of the copy; the settings still as they were' (($wb.Count -eq 2) -and ($wk2.ledger -eq 'yes') -and ($wk2.state -eq 'done') -and ((Read-TestFile $w1 'active.txt') -eq 'active copy') -and ((Read-TestFile $w1 'clans.json') -eq 'clans copy') -and ((Read-TestFile $w1 'debts.json') -eq 'debts copy') -and ((Read-TestFile $w1 'life.ini') -eq 'life now') -and ((Read-TestFile $w1 'agent.ini') -eq 'agent now'))
  Check 'with -Ledger: the ledger files the copy has not (retired.txt, market.json ...) are in Skipped, not made' ((@($got2.Skipped) -contains 'retired.txt') -and (@($got2.Skipped) -contains 'market.json') -and (-not (Test-TestPath $w1 'retired.txt')))
  # Spoils of Restore-L2World, each on a fresh project.
  $spoilCases = @(
    @('the memory folder emptied first (no merge)', '[void][IO.Directory]::CreateDirectory($memoryTo)', '[IO.Directory]::Delete($memoryTo, $true); [void][IO.Directory]::CreateDirectory($memoryTo)', { param($dir) (Read-TestFile (Join-Path $dir 'server\game\data\aibots') 'memory\c.json') -eq 'c now' }),
    @('the ledger always', 'if ($Ledger) { $names += $parts.Ledger } else {', 'if ($true) { $names += $parts.Ledger } else {', { param($dir) (Read-TestFile (Join-Path $dir 'server\game\data\aibots') 'active.txt') -eq 'active now' }),
    @('no copy of the world first', '{ $null = Copy-L2WorldData $worldDir $copyTo }', '{ [void][IO.Directory]::CreateDirectory($copyTo) }', { param($dir) (Read-TestFile (Get-WorldBackups $dir)[0].FullName 'aibots_data\memory\a.json') -eq 'a now' }),
    @('a setting in the roads', "'goal_roads_found.json', 'agent_guides.json', 'textbook.json')", "'goal_roads_found.json', 'agent_guides.json', 'textbook.json', 'life.ini')", { param($dir) (Read-TestFile (Join-Path $dir 'server\game\data\aibots') 'life.ini') -eq 'life now' }),
    @('state=done not written', "'world.txt') 'state' 'done'", "'world.txt') 'state' 'started'", { param($dir) (Read-Keys (Join-Path (Get-WorldBackups $dir)[0].FullName 'world.txt')).state -eq 'done' }),
    @('the copy of the world after the return', 'Set-L2WorldKey $keyFile ''copied'' ''yes''', 'Set-L2WorldKey $keyFile ''copied'' ''no''', { param($dir) (Read-Keys (Join-Path (Get-WorldBackups $dir)[0].FullName 'world.txt')).copied -eq 'yes' })
  )
  $caseNo = 0
  foreach ($case in $spoilCases) {
    $caseNo++
    $dir = New-WorldProject "rs$caseNo"
    $realOk = & $case[3] (New-WorldProject "rr$caseNo" | ForEach-Object { $null = Restore-L2World -RootDir $_ -CopyDir (Join-Path $_ 'backup\update_20200101_100000\aibots_data') -Log $TestLog; $_ })
    $functionName = if ($case[0] -eq 'a setting in the roads') { 'Get-L2WorldParts' } else { 'Restore-L2World' }
    $spoiled = Use-Spoiled $functionName $case[1] $case[2] { try { $null = Restore-L2World -RootDir $dir -CopyDir (Join-Path $dir 'backup\update_20200101_100000\aibots_data') -Log $TestLog } catch { }; & $case[3] $dir }
    Check "spoil caught ($($case[0])): the real function passes the check, the spoiled one does not" ($realOk -and ($spoiled -eq $false))
  }

  "== Write-L2WorldKeys: on the disk before the replace (28.12)"
  $keyPath = Join-Path $Work 'keys_test.txt'
  Write-L2WorldKeys $keyPath @('a=1', 'b=two words')
  $keyFirst = [IO.File]::ReadAllText($keyPath)
  Write-L2WorldKeys $keyPath @('a=2')
  Check 'the text is as before: a line each with CRLF, no BOM; a second write replaces it; no .tmp left' (($keyFirst -ceq "a=1`r`nb=two words`r`n") -and ([IO.File]::ReadAllBytes($keyPath)[0] -eq 97) -and ([IO.File]::ReadAllText($keyPath) -ceq "a=2`r`n") -and (-not [IO.File]::Exists("$keyPath.tmp")))
  $flushFirst = { param([string]$ScriptText) $flushAt = $ScriptText.IndexOf('$keyStream.Flush($true)'); ($flushAt -gt 0) -and ($flushAt -lt $ScriptText.IndexOf('$keyStream.Dispose()')) -and ($flushAt -lt $ScriptText.IndexOf('[IO.File]::Replace($temporary')) -and ($flushAt -lt $ScriptText.IndexOf('[IO.File]::Move($temporary')) }
  $worldText = [IO.File]::ReadAllText($WorldScript)
  Check 'Flush($true) of the temporary file before Replace and Move' (& $flushFirst $worldText)
  Check 'spoil caught: Flush() without the disk' (-not (& $flushFirst $worldText.Replace('$keyStream.Flush($true)', '$keyStream.Flush()')))

  "== Restore-L2World: a return stopped in the middle, earlier returns of other copies"
  $r2 = New-WorldProject 'r2'
  $w2 = Join-Path $r2 'server\game\data\aibots'
  $copy2 = Join-Path $r2 'backup\update_20200101_100000\aibots_data'
  $script:StopAt = 3
  $dying = { param($Text) $script:LogLines.Add("$Text"); if ($Text -match '^  < ') { $script:StopAt--; if ($script:StopAt -le 0) { throw 'killed (test)' } } }
  $script:LogLines.Clear()
  $died = $false
  $diedBackup = ''
  try { $null = Restore-L2World -RootDir $r2 -CopyDir $copy2 -Log $dying } catch { $died = ("$($_.Exception.Message)" -match 'killed'); $diedBackup = "$($_.Exception.Data['L2WorldBackup'])" }
  $wb = @(Get-WorldBackups $r2)
  $wk = Read-Keys (Join-Path $wb[0].FullName 'world.txt')
  Check 'stopped at the 3rd "< <path>": world.txt state=started, copied=yes; two files back already' ($died -and ($wb.Count -eq 1) -and ($wk.state -eq 'started') -and ($wk.copied -eq 'yes') -and ((Read-TestFile $w2 'chronicle.json') -eq 'chron copy') -and ((Read-TestFile $w2 'learned_routes.json') -eq 'routes now'))
  Check "the exception of a return stopped in the middle carries its backup (Data L2WorldBackup = $diedBackup); the backup is a whole copy (no aibots_data.part)" (($diedBackup -eq "backup\$($wb[0].Name)") -and (-not (Test-Path -LiteralPath (Join-Path $wb[0].FullName 'aibots_data.part'))) -and ((Find-L2WorldCopy $r2 $diedBackup).Dir -ne ''))
  $r2s = New-WorldProject 'r2s'
  $script:StopAt = 3
  $spoiled = Use-Spoiled 'Restore-L2World' "`$failure.Data['L2WorldBackup'] = `$backupRel" '' { $b = ''; try { $null = Restore-L2World -RootDir $r2s -CopyDir (Join-Path $r2s 'backup\update_20200101_100000\aibots_data') -Log $dying } catch { $b = "$($_.Exception.Data['L2WorldBackup'])" }; $b }
  Check 'spoil caught (the backup not in the exception): no backup named' ($spoiled -eq '')
  $script:LogLines.Clear()
  $got = Restore-L2World -RootDir $r2 -CopyDir $copy2 -Log $TestLog
  $wb = @(Get-WorldBackups $r2)
  Check 'the next return of the same copy finishes it: the same backup (no second world_*), state=done, the log says so' (($wb.Count -eq 1) -and ($got.BackupRel -eq "backup\$($wb[0].Name)") -and ((Read-Keys (Join-Path $wb[0].FullName 'world.txt')).state -eq 'done') -and (@($script:LogLines | Where-Object { $_ -match 'stopped in the middle - it is finished now' }).Count -eq 1))
  Check 'finished: the backup holds the world from before the first try (chronicle now), the world has the copy' (((Read-TestFile $wb[0].FullName 'aibots_data\chronicle.json') -eq 'chron now') -and ((Read-TestFile $w2 'learned_routes.json') -eq 'routes copy') -and ((Read-TestFile $w2 'memory\b.json') -eq 'b copy'))
  $r3 = New-WorldProject 'r3'
  $script:StopAt = 3
  try { $null = Restore-L2World -RootDir $r3 -CopyDir (Join-Path $r3 'backup\update_20200101_100000\aibots_data') -Log $dying } catch { }
  $spoiled = Use-Spoiled 'Restore-L2World' '{ $resumeRel = $earlier.Rel; continue }' '{ continue }' { $null = Restore-L2World -RootDir $r3 -CopyDir (Join-Path $r3 'backup\update_20200101_100000\aibots_data') -Log $TestLog; $b = @(Get-WorldBackups $r3); ($b.Count -eq 1) -and ((Read-TestFile $b[0].FullName 'aibots_data\chronicle.json') -eq 'chron now') }
  Check 'spoil caught (no resume): a second backup of the half-returned world' ($spoiled -eq $false)
  # Earlier returns that did not finish: of another copy (copied=yes) - marked stopped; one whose copy is not whole - marked dropped.
  $r4 = New-WorldProject 'r4'
  foreach ($rel in $copyFiles.Keys) { Write-TestFile $r4 "backup\update_20200102_100000\aibots_data\$rel" $copyFiles[$rel] }
  Write-TestFile $r4 'backup\world_20200103_100000\aibots_data\chronicle.json' 'half'
  [IO.File]::WriteAllLines((Join-Path $r4 'backup\world_20200103_100000\world.txt'), [string[]]@('format=1', 'op=world', 'time=2020-01-03 10:00:00', 'from=backup\update_20200102_100000', 'ledger=no', 'head_sha=none', 'copied=yes', 'state=started'), $Utf8)
  Write-TestFile $r4 'backup\world_20200104_100000\aibots_data\x.txt' 'cut'
  [IO.File]::WriteAllLines((Join-Path $r4 'backup\world_20200104_100000\world.txt'), [string[]]@('format=1', 'op=world', 'time=2020-01-04 10:00:00', 'from=backup\update_20200101_100000', 'ledger=no', 'head_sha=none', 'copied=no', 'state=started'), $Utf8)
  $script:LogLines.Clear()
  $got = Restore-L2World -RootDir $r4 -CopyDir (Join-Path $r4 'backup\update_20200101_100000\aibots_data') -Log $TestLog
  $wb = @(Get-WorldBackups $r4)
  Check 'an earlier return of the same copy whose world copy is not whole (copied=no): not used - state=dropped, a new backup' (($wb.Count -eq 3) -and ((Read-Keys (Join-Path $r4 'backup\world_20200104_100000\world.txt')).state -eq 'dropped') -and ($got.BackupRel -ne 'backup\world_20200104_100000'))
  Check 'an earlier return of another copy: state=stopped (its copy of the world kept), both named in the log' (((Read-Keys (Join-Path $r4 'backup\world_20200103_100000\world.txt')).state -eq 'stopped') -and ((Read-TestFile $r4 'backup\world_20200103_100000\aibots_data\chronicle.json') -eq 'half') -and (@($script:LogLines | Where-Object { $_ -match '^An earlier return of the bots'' data from backup\\update_2020010[12]_100000 stopped in the middle' }).Count -eq 2))
  $spoiled = Use-Spoiled 'Restore-L2World' "(`$earlier.Keys.copied -eq 'yes') -and (`$earlier.Keys.from" "(`$earlier.Keys.from" { $r5 = New-WorldProject 'r5'; Write-TestFile $r5 'backup\world_20200104_100000\aibots_data\x.txt' 'cut'; [IO.File]::WriteAllLines((Join-Path $r5 'backup\world_20200104_100000\world.txt'), [string[]]@('format=1', 'op=world', 'time=2020-01-04 10:00:00', 'from=backup\update_20200101_100000', 'ledger=no', 'head_sha=none', 'copied=no', 'state=started'), $Utf8); (Restore-L2World -RootDir $r5 -CopyDir (Join-Path $r5 'backup\update_20200101_100000\aibots_data') -Log $TestLog).BackupRel -ne 'backup\world_20200104_100000' }
  Check 'spoil caught (copied not checked): the cut copy is taken as the world from before' ($spoiled -eq $false)

  "== Restore-L2World: refusals change nothing"
  $r6 = New-WorldProject 'r6'
  $hash0 = Get-DirHash (Join-Path $r6 'server\game\data\aibots')
  $refusals = @(
    @('a missing copy', (Join-Path $r6 'backup\nope\aibots_data'), 'The copy of the bots'' data is missing'),
    @('the world folder itself', (Join-Path $r6 'server\game\data\aibots'), 'The copy is the bots'' data folder itself')
  )
  foreach ($refusal in $refusals) {
    $said = ''
    try { $null = Restore-L2World -RootDir $r6 -CopyDir $refusal[1] -Log $TestLog } catch { $said = "$($_.Exception.Message)" }
    Check "refused ($($refusal[0])): the reason, Nothing was changed, the world as it was, no backup\world_*" (($said -match [regex]::Escape($refusal[2])) -and ($said -match 'Nothing was changed') -and ((Get-DirHash (Join-Path $r6 'server\game\data\aibots')) -eq $hash0) -and (@(Get-WorldBackups $r6).Count -eq 0))
  }
  # A link in the world: refused before any change (no backup\world_*, no world.txt of an earlier return marked).
  $outsideWorld = Join-Path $Work 'outside_world'
  Write-TestFile $outsideWorld 'x.json' 'outside'
  foreach ($linkCase in @(@('memory\linked', 'server\\game\\data\\aibots\\memory\\linked is a link'), @('archive\deep\linked', 'server\\game\\data\\aibots\\archive\\deep\\linked is a link'))) {
    $rl = New-WorldProject "rl_$($linkCase[0] -replace '\\', '_')"
    $wl = Join-Path $rl 'server\game\data\aibots'
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent (Join-Path $wl $linkCase[0])))
    New-Item -ItemType Junction -Path (Join-Path $wl $linkCase[0]) -Target $outsideWorld | Out-Null
    $hashL = Get-DirHash $wl
    $said = ''
    try { $null = Restore-L2World -RootDir $rl -CopyDir (Join-Path $rl 'backup\update_20200101_100000\aibots_data') -Log $TestLog } catch { $said = "$($_.Exception.Message)" }
    Check "refused (a junction at $($linkCase[0])): Nothing was changed: <path> is a link - the world cannot be copied safely; the world, the folder outside as they were, no backup\world_*" (($said -match "^Nothing was changed: $($linkCase[1]) .*the world cannot be copied safely") -and ((Get-DirHash $wl) -eq $hashL) -and ((Read-TestFile $outsideWorld 'x.json') -eq 'outside') -and (@(Get-WorldBackups $rl).Count -eq 0))
    [IO.Directory]::Delete((Join-Path $wl $linkCase[0]), $false)
  }
  $rlTop = New-WorldProject 'rl_top'
  $wlTop = Join-Path $rlTop 'server\game\data\aibots'
  [IO.Directory]::Move($wlTop, (Join-Path $rlTop 'aibots_real'))
  New-Item -ItemType Junction -Path $wlTop -Target (Join-Path $rlTop 'aibots_real') | Out-Null
  $said = ''
  try { $null = Restore-L2World -RootDir $rlTop -CopyDir (Join-Path $rlTop 'backup\update_20200101_100000\aibots_data') -Log $TestLog } catch { $said = "$($_.Exception.Message)" }
  Check 'refused (the world folder itself a junction): Nothing was changed: server\game\data\aibots is a link, no backup\world_*' (($said -match '^Nothing was changed: server\\game\\data\\aibots is a link') -and (@(Get-WorldBackups $rlTop).Count -eq 0))
  [IO.Directory]::Delete($wlTop, $false)
  $rls = New-WorldProject 'rl_spoil'
  New-Item -ItemType Junction -Path (Join-Path $rls 'server\game\data\aibots\memory\linked') -Target $outsideWorld | Out-Null
  $spoiled = Use-Spoiled 'Restore-L2World' 'if ($links.Count -gt 0) {' 'if ($false) {' { try { $null = Restore-L2World -RootDir $rls -CopyDir (Join-Path $rls 'backup\update_20200101_100000\aibots_data') -Log $TestLog } catch { }; @(Get-WorldBackups $rls).Count }
  Check 'spoil caught (links not checked): a backup\world_* made with the link left out' ($spoiled -eq 1)
  [IO.Directory]::Delete((Join-Path $rls 'server\game\data\aibots\memory\linked'), $false)
  # The copy of the world first fails (a world file held by a program): world.txt copied=no, only aibots_data.part, the world as it was.
  $rc = New-WorldProject 'rc'
  $wc = Join-Path $rc 'server\game\data\aibots'
  $hashC = Get-DirHash $wc
  $held = New-Object IO.FileStream((Join-Path $wc 'legacy.json'), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $said = ''
  try { $null = Restore-L2World -RootDir $rc -CopyDir (Join-Path $rc 'backup\update_20200101_100000\aibots_data') -Log $TestLog } catch { $said = "$($_.Exception.Message)" } finally { $held.Dispose() }
  $wb = @(Get-WorldBackups $rc)
  $wkC = if ($wb.Count -gt 0) { Read-Keys (Join-Path $wb[0].FullName 'world.txt') } else { @{} }
  Check 'the copy of the world first fails: Cannot copy ... The bots'' data is not changed; world.txt copied=no; aibots_data.part only; not a whole copy' (($said -match '^Cannot copy the bots'' data to backup\\world_.*The bots'' data is not changed\.$') -and ((Get-DirHash $wc) -eq $hashC) -and ($wb.Count -eq 1) -and ($wkC.copied -eq 'no') -and (-not (Test-Path -LiteralPath (Join-Path $wb[0].FullName 'aibots_data'))) -and (Test-Path -LiteralPath (Join-Path $wb[0].FullName 'aibots_data.part')) -and ((Find-L2WorldCopy $rc "backup\$($wb[0].Name)").Problem -ne '') -and (@(Get-L2WorldCopies $rc | Where-Object { $_.Kind -eq 'world' }).Count -eq 0))
  $r7 = Join-Path $Work 'r7'
  foreach ($rel in $copyFiles.Keys) { Write-TestFile $r7 "backup\update_20200101_100000\aibots_data\$rel" $copyFiles[$rel] }
  $said = ''
  try { $null = Restore-L2World -RootDir $r7 -CopyDir (Join-Path $r7 'backup\update_20200101_100000\aibots_data') -Log $TestLog } catch { $said = "$($_.Exception.Message)" }
  Check 'refused (the server is not installed - no server\game\data): nothing made' (($said -match 'The server is not installed') -and (-not (Test-Path -LiteralPath (Join-Path $r7 'server'))) -and (@(Get-WorldBackups $r7).Count -eq 0))
  $r8 = Join-Path $Work 'r8'
  New-Item -ItemType Directory -Force -Path (Join-Path $r8 'server\game\data') | Out-Null
  foreach ($rel in $copyFiles.Keys) { Write-TestFile $r8 "backup\update_20200101_100000\aibots_data\$rel" $copyFiles[$rel] }
  $got = Restore-L2World -RootDir $r8 -CopyDir (Join-Path $r8 'backup\update_20200101_100000\aibots_data') -Log $TestLog
  Check 'no world yet (server\game\data without aibots): an empty backup, the soul and the roads put in place' ((Test-Path -LiteralPath (Join-Path $r8 "$($got.BackupRel)\aibots_data")) -and ((Read-TestFile $r8 'server\game\data\aibots\memory\a.json') -eq 'a copy') -and (-not (Test-Path -LiteralPath (Join-Path $r8 'server\game\data\aibots\life.ini'))))
  "== an old copy (made before 03.12, with kb\ and agent.ini)"
  $r9 = New-WorldProject 'r9'
  $copies9 = @(Get-L2WorldCopies $r9)
  Check 'without tx.txt: listed, Known $false, Whole $false; Find-L2WorldCopy - not whole' (($copies9.Count -eq 1) -and (-not $copies9[0].Known) -and (-not $copies9[0].Whole) -and ((Find-L2WorldCopy $r9 'backup\update_20200101_100000').Problem -match 'is not whole'))
  Write-TestFile $r9 'backup\update_20200101_100000\tx.txt' 'time=2020-01-01 10:00:00'
  $null = Restore-L2World -RootDir $r9 -CopyDir (Resolve-L2WorldCopy $r9 'backup\update_20200101_100000') -Log $TestLog
  Check 'with tx.txt: returned - memory back, its kb\ and agent.ini ignored' (((Read-TestFile $r9 'server\game\data\aibots\memory\a.json') -eq 'a copy') -and ((Read-TestFile $r9 'server\game\data\aibots\kb\npcs.json') -eq 'kb now') -and ((Read-TestFile $r9 'server\game\data\aibots\agent.ini') -eq 'agent now'))

  "== names of variables of the files dot-sourced together (Get-NameClashes of UpdateWizardTest.ps1)"
  Set-Item function:Get-NameClashes (Get-Body (Join-Path $Root 'tools\setup_test\UpdateWizardTest.ps1') 'Get-NameClashes')
  foreach ($group in @(@('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '23_world.ps1', '23_update_overlay.ps1'),@('00_wizard.ps1', '00_wizard_steps.ps1', '19_find_mariadb.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '23_world.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1'), @('35_world_reset.ps1', '32_local_db_lib.ps1', '23_world.ps1'))) {
    $clashes = @(Get-NameClashes @($group | ForEach-Object { Join-Path $Setup $_ }))
    Check "$($group -join ' + '): no name with two spellings$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  }
  $spoiledWorld = Join-Path $Work '23_world.ps1'
  [IO.File]::WriteAllText($spoiledWorld, ([IO.File]::ReadAllText($WorldScript)).Replace('$fromRel = Get-L2WorldRel $RootDir $CopyDir', '$FromRel = Get-L2WorldRel $RootDir $CopyDir'), $Utf8)
  Check 'spoil caught ($FromRel beside $fromRel in one function)' (@(Get-NameClashes @($spoiledWorld)).Count -gt 0)
  $others = @('00_wizard.ps1', '00_wizard_steps.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1', '19_find_mariadb.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '23_update_overlay.ps1', '35_world_reset.ps1', '32_local_db_lib.ps1')
  $taken = @($others | ForEach-Object { (Get-Tree (Join-Path $Setup $_)).FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | ForEach-Object { $_.Name } })
  $twice = @($WorldFunctions | Where-Object { $taken -contains $_ })
  Check "no function of 23_world.ps1 has the name of a function of the step or of the wizard$(if ($twice) { ': ' + ($twice -join ', ') })" ($twice.Count -eq 0)
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
