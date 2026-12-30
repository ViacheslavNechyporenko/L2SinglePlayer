# Checks the state of Russian chat the setup wizard shows (setup\26_client_ru_state.ps1, 16.12, ADR-0043 addendum) against the real step
# 26 (setup\26_client_ru.ps1) - no real client, no network, no window:
#  - a temporary project (a copy of step 26, its .gly tables) and MADE-UP clients: nwindow.dll is noise with the bytes 81 FB 81 00 00 00
#    in place, Localization.ini is built here in the format Lineage2Ver111 with a right CRC, l2font-r.utx is a small stand-in;
#  - every state of Get-L2ClientRuState (patched / need / partial / notex / unknown / nofile / bad) with the real -Check on the same copy
#    (where it tells them apart) and with what the real step then does: need and partial - it finishes and the state is patched; notex
#    and unknown - it refuses; the undo - the files are byte for byte as they were; the reading changes nothing in the client;
#  - the copies of the originals in backups\ru_font by their content (none / good / spoiled), read-only files, a changed client without
#    the texture: what the window offers (Get-L2ClientRuPart) against the real step - every "turn on" offered ends with code 0 and
#    patched, every "turn off" offered ends with code 0 and the original files byte for byte; what the step does where none is offered;
#  - Get-L2ClientRuView: the memo (a bad read is not kept, each of the watched files and its read-only mark change the key);
#  - Get-L2ClientRuPart with stand-ins of T / New-L2Action: each state x a game runs or not x changed or not x the originals good or not;
#  - spoiled copies of the functions: the same checks must fail on them.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\client_ru_test\ClientRuTest.ps1 [-TempRoot <folder>]
# Exit code: 0 - ALL OK, 1 - a check failed.
param([string]$TempRoot)
$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StateFile = Join-Path $RepoRoot 'setup\26_client_ru_state.ps1'
$StepFile = Join-Path $RepoRoot 'setup\26_client_ru.ps1'
if (-not $TempRoot) { $TempRoot = $env:TEMP }
$Work = Join-Path $TempRoot ('client_ru_test_' + [guid]::NewGuid().ToString('N').Substring(0, 8))
$WindowsPs = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
$script:Checks = 0
$script:Failed = 0
function Check {
  param($title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}

# The CRC of the test is its own (bit by bit), not the one of the step nor of the state file.
Add-Type -TypeDefinition @"
public static class ClientRuTestCrc {
    public static uint Of(byte[] data, int length) {
        uint crc = 0xFFFFFFFFu;
        for (int i = 0; i < length; i++) {
            crc ^= data[i];
            for (int bit = 0; bit < 8; bit++) { crc = ((crc & 1) != 0) ? ((crc >> 1) ^ 0xEDB88320u) : (crc >> 1); }
        }
        return ~crc;
    }
}
"@
$Cp1252 = [Text.Encoding]::GetEncoding(1252)
function New-IniBytes {
  param([string]$text, [switch]$WrongCrc, [string]$head = 'Lineage2Ver111')
  $headBytes = [Text.Encoding]::Unicode.GetBytes($head)
  $body = $Cp1252.GetBytes($text)
  for ($i = 0; $i -lt $body.Length; $i++) { $body[$i] = $body[$i] -bxor 0xAC }
  $made = New-Object byte[] ($headBytes.Length + $body.Length + 20)
  [Array]::Copy($headBytes, 0, $made, 0, $headBytes.Length)
  [Array]::Copy($body, 0, $made, $headBytes.Length, $body.Length)
  $crc = [ClientRuTestCrc]::Of($made, $made.Length - 20)
  if ($WrongCrc) { $crc = [uint32]($crc -bxor 1) }
  [Array]::Copy([BitConverter]::GetBytes([uint32]287454020), 0, $made, $made.Length - 16, 4)
  [Array]::Copy([BitConverter]::GetBytes([uint32]1432778632), 0, $made, $made.Length - 12, 4)
  [Array]::Copy([BitConverter]::GetBytes([uint32]$crc), 0, $made, $made.Length - 8, 4)
  return , $made
}
$IniStock = (@('[Korean]', 'Korean_Font=L2Font.SmallFont', '', '[English]', 'English_Font=L2Font-e.SmallFont-e', 'English_Glyph=SmallFont-e.gly', 'English_Font2=L2Font-e.LargeFont-e', 'English_Glyph2=LargeFont-e.gly', "Note=caf$([char]0xE9) $([char]0x20AC)", '') -join "`r`n")
$IniRussian = $IniStock.Replace('L2Font-e.SmallFont-e', 'L2Font-r.SmallFont-r').Replace('L2Font-e.LargeFont-e', 'L2Font-r.SmallFont-r').Replace('SmallFont-e.gly', 'SmallFont-r.gly').Replace('LargeFont-e.gly', 'SmallFont-r.gly')
$IniForeign = $IniStock.Replace('English_Glyph2=LargeFont-e.gly', 'English_Glyph2=Other.gly')
# nwindow.dll: noise of a fixed seed, a little longer than the place of the filter.
function New-DllBytes {
  param([byte[]]$filter)
  $made = New-Object byte[] (0x18FCB + 300)
  (New-Object Random 26).NextBytes($made)
  [Array]::Copy($filter, 0, $made, 0x18FCB - 2, $filter.Length)
  return , $made
}
$DllStock = New-DllBytes ([byte[]]@(0x81, 0xFB, 0x81, 0, 0, 0))
$DllPatched = New-DllBytes ([byte[]]@(0x81, 0xFB, 0xFF, 0xFF, 0xFF, 0xFF))
$DllForeign = New-DllBytes ([byte[]]@(0x83, 0xFB, 0x81, 0, 0, 0))
$DllOtherNumber = New-DllBytes ([byte[]]@(0x81, 0xFB, 0x82, 0, 0, 0))
$Texture = New-Object byte[] 5000
(New-Object Random 27).NextBytes($Texture)

function New-Project {
  param($name, [switch]$Spare, [switch]$NoTables)
  $dir = Join-Path $Work "p_$name"
  New-Item -ItemType Directory -Force -Path (Join-Path $dir 'setup'), (Join-Path $dir 'tools\client_ru_font\files') | Out-Null
  Copy-Item -LiteralPath $StepFile -Destination (Join-Path $dir 'setup')
  if (-not $NoTables) { foreach ($table in 'SmallFont-r.gly', 'LargeFont-r.gly') { Copy-Item -LiteralPath (Join-Path $RepoRoot "tools\client_ru_font\files\$table") -Destination (Join-Path $dir 'tools\client_ru_font\files') } }
  if ($Spare) {
    New-Item -ItemType Directory -Force -Path (Join-Path $dir 'client_ru_patch\systextures') | Out-Null
    [IO.File]::WriteAllBytes((Join-Path $dir 'client_ru_patch\systextures\l2font-r.utx'), $Texture)
  }
  return $dir
}
# $gly: how many of the two tables are in the client. The client is never <project>\client: step 26 looks for a running game only there.
function New-Client {
  param($name, $dll, $ini, [int]$gly = 0, [switch]$NoTexture)
  $dir = Join-Path $Work "c_$name"
  New-Item -ItemType Directory -Force -Path (Join-Path $dir 'system'), (Join-Path $dir 'systextures') | Out-Null
  if ($null -ne $dll) { [IO.File]::WriteAllBytes((Join-Path $dir 'system\nwindow.dll'), $dll) }
  if ($null -ne $ini) { [IO.File]::WriteAllBytes((Join-Path $dir 'system\Localization.ini'), $ini) }
  foreach ($table in @('SmallFont-r.gly', 'LargeFont-r.gly') | Select-Object -First $gly) { Copy-Item -LiteralPath (Join-Path $RepoRoot "tools\client_ru_font\files\$table") -Destination (Join-Path $dir 'system') }
  if (-not $NoTexture) { [IO.File]::WriteAllBytes((Join-Path $dir 'systextures\l2font-r.utx'), $Texture) }
  return $dir
}
# Every file under a folder with its hash and time (but the copies of step 26 when $NoBackup).
function Get-Shot {
  param($dir, [switch]$NoBackup, [switch]$NoTime)
  $rows = foreach ($file in @(Get-ChildItem -LiteralPath $dir -Recurse -File | Sort-Object FullName)) {
    $rel = $file.FullName.Substring($dir.Length + 1)
    if ($NoBackup -and $rel.StartsWith('backups\')) { continue }
    "$rel|$((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash)$(if (-not $NoTime) { "|$($file.LastWriteTimeUtc.Ticks)" })"
  }
  return (@($rows) -join "`n")
}
function Get-BytesHash { param([byte[]]$bytes) return (Get-FileHash -InputStream (New-Object IO.MemoryStream(, $bytes)) -Algorithm SHA256).Hash }
function Get-DiskHash { param($file) return (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash }
# The copy of step 26 of a project in its own Windows PowerShell 5.1: @{ Code; End } - End is its last "SETUP 26" line.
function Invoke-Step26 {
  param($project, $client, [string[]]$extra = @())
  $logFile = Join-Path $Work 'logs\26_client_ru.log'
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $said = & $WindowsPs -NoProfile -ExecutionPolicy Bypass -File (Join-Path $project 'setup\26_client_ru.ps1') -ClientDir $client -LogFile $logFile @extra 2>&1 | ForEach-Object { "$_" }
  $code = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  $end = @($said | ForEach-Object { $_ -split "`r?`n" } | Where-Object { $_ -match '^SETUP 26 ' }) | Select-Object -Last 1
  return @{ Code = $code; End = "$end" }
}
# The state, and whether the client stayed untouched by the reading (files, bytes, times, no new file).
function Read-State {
  param($project, $client)
  $before = if (Test-Path -LiteralPath $client) { Get-Shot $client } else { 'none' }
  $answer = Get-L2ClientRuState -ClientDir $client -RootDir $project
  $after = if (Test-Path -LiteralPath $client) { Get-Shot $client } else { 'none' }
  return @{ State = $answer.State; Why = "$($answer.Why)"; Changed = [bool]$answer.Changed; Backup = [bool]$answer.Backup; BadCopies = @($answer.BadCopies); ReadOnly = @($answer.ReadOnly); Clean = ($before -ceq $after) }
}

New-Item -ItemType Directory -Force -Path $Work | Out-Null
$realLog = Join-Path $RepoRoot 'setup\logs\26_client_ru.log'
$logStamp = if (Test-Path -LiteralPath $realLog) { "$((Get-Item -LiteralPath $realLog).LastWriteTimeUtc.Ticks)" } else { 'none' }
try {
  "== the file setup\26_client_ru_state.ps1"
  $parseErrors = $null; $tokens = $null
  $stateTree = [System.Management.Automation.Language.Parser]::ParseFile($StateFile, [ref]$tokens, [ref]$parseErrors)
  $stateFns = @($stateTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true))
  $loose = @($stateTree.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check "parses; only functions ($($stateFns.Count)), each with param(), no param block of its own" (($parseErrors.Count -eq 0) -and ($stateFns.Count -ge 3) -and ($loose.Count -eq 0) -and (-not $stateTree.ParamBlock) -and (-not ($stateFns | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) })))
  $stateBytes = [IO.File]::ReadAllBytes($StateFile)
  $stateText = [Text.Encoding]::ASCII.GetString($stateBytes)
  Check 'ASCII only, CRLF line ends only' ((-not ($stateBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($stateText -replace "`r`n", '') -notmatch "[`r`n]"))
  $commands = @($stateTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CommandAst] }, $true) | ForEach-Object { $_.GetCommandName() } | Sort-Object -Unique)
  $allowed = @('Join-Path', 'Split-Path', 'Test-Path', 'Get-Item', 'New-Object', 'Where-Object', 'Get-Process', 'T', 'New-L2Action') + @($stateFns | ForEach-Object { $_.Name })
  $extraCommands = @($commands | Where-Object { $allowed -notcontains $_ })
  Check "reads only: no command that writes or starts anything ($($commands.Count) kinds of commands$(if ($extraCommands) { '; not expected: ' + ($extraCommands -join ', ') })), files opened with FileAccess.Read only" (($extraCommands.Count -eq 0) -and (-not ($stateText -match '\[IO\.File\]::|FileAccess\]::(Write|ReadWrite)|Process\]::')) -and ($stateText -match 'FileAccess\]::Read,'))
  . $StateFile
  # Stand-ins of the wizard: T answers with the key and its arguments.
  function T { param($key) if ($args.Count -gt 0) { return "$key|$($args -join '|')" } return $key }
  function New-L2Action { param($label, $file, $arguments, $kind, $question) return @{ Label = $label; File = $file; Args = $arguments; Kind = $kind; Question = $question } }
  # What the window offers for an answer of the state: "a_ru", "a_ru,a_ru_undo", ... ; its lines.
  function Get-Offer { param($seen, $partFn = 'Get-L2ClientRuPart') return (@((& $partFn -View $seen -GameRunning $false).Acts | ForEach-Object { $_.Label }) -join ',') }
  function Get-OfferLines { param($seen, $partFn = 'Get-L2ClientRuPart') return (@((& $partFn -View $seen -GameRunning $false).Lines) -join ',') }

  $plain = New-Project 'plain'
  $spareProject = New-Project 'spare' -Spare
  $noTables = New-Project 'notables' -NoTables
  $Setup = Join-Path $plain 'setup'
  $stockIni = New-IniBytes $IniStock
  $russianIni = New-IniBytes $IniRussian

  "== need -> step 26 -> patched -> the undo -> need"
  $round = New-Client 'round' $DllStock $stockIni
  $roundBefore = Get-Shot $round -NoTime
  $seen = Read-State $plain $round
  $run = Invoke-Step26 $plain $round @('-Check')
  Check "stock files, the texture in the client: need, no originals kept, the client not touched; '$($run.End)'" (($seen.State -eq 'need') -and (-not $seen.Why) -and (-not $seen.Backup) -and $seen.Clean -and ($run.End -eq 'SETUP 26 CHECK: NEEDS STEP 26'))
  $run = Invoke-Step26 $plain $round
  $seen = Read-State $plain $round
  Check "the step ('$($run.End)', code $($run.Code)): patched, both originals kept, the client not touched by the reading" (($run.Code -eq 0) -and ($run.End -like 'SETUP 26 FINISHED*') -and ($seen.State -eq 'patched') -and (-not $seen.Why) -and $seen.Backup -and $seen.Clean)
  Check 'the made-up client is what step 26 works on: its nwindow.dll and ini are exactly the patched ones of this test' (((Get-DiskHash (Join-Path $round 'system\nwindow.dll')) -eq (Get-BytesHash $DllPatched)) -and ((Get-DiskHash (Join-Path $round 'system\Localization.ini')) -eq (Get-BytesHash $russianIni)))
  $run = Invoke-Step26 $plain $round @('-Check')
  Check "patched: -Check says the same ('$($run.End)')" ($run.End -eq 'SETUP 26 CHECK: OK patched by step 26')
  $patchedShot = Get-Shot $round -NoTime
  $run = Invoke-Step26 $plain $round
  Check 'the step once more on a patched client: finished, the files the same' (($run.Code -eq 0) -and ((Get-Shot $round -NoTime) -ceq $patchedShot))
  $run = Invoke-Step26 $plain $round @('-Undo')
  $seen = Read-State $plain $round
  Check "the undo ('$($run.End)'): need again, the files byte for byte as they were, the originals stay kept" (($run.Code -eq 0) -and ($seen.State -eq 'need') -and $seen.Backup -and ((Get-Shot $round -NoBackup -NoTime) -ceq $roundBefore))
  # A table of the same name that is another file is the client's own: kept, put back by the undo; the one of the project is not kept.
  $ownTable = New-Client 'owntable' $DllStock $stockIni 2
  $tableFile = Join-Path $ownTable 'system\SmallFont-r.gly'; $tableCopy = Join-Path $ownTable 'backups\ru_font\SmallFont-r.gly'
  [IO.File]::WriteAllBytes($tableFile, [byte[]]@(4, 5, 6))
  $otherCopy = Join-Path $ownTable 'backups\ru_font\LargeFont-r.gly'
  $run = Invoke-Step26 $plain $ownTable
  Check "a .gly of the client that is another file: patched, the own one kept, the one of the project not ('$($run.End)')" (($run.Code -eq 0) -and ((Read-State $plain $ownTable).State -eq 'patched') -and ((Get-DiskHash $tableFile) -eq (Get-DiskHash (Join-Path $RepoRoot 'tools\client_ru_font\files\SmallFont-r.gly'))) -and (Test-Path -LiteralPath $tableCopy) -and ((Get-DiskHash $tableCopy) -eq (Get-BytesHash ([byte[]]@(4, 5, 6)))) -and (-not (Test-Path -LiteralPath $otherCopy)))
  $run = Invoke-Step26 $plain $ownTable
  Check 'the step once more: the kept table is not written over' (($run.Code -eq 0) -and ((Get-DiskHash $tableCopy) -eq (Get-BytesHash ([byte[]]@(4, 5, 6)))))
  $run = Invoke-Step26 $plain $ownTable @('-Undo')
  Check "the undo: the own table is back byte for byte, its copy is gone, the table of the project is removed" (($run.Code -eq 0) -and ((Get-DiskHash $tableFile) -eq (Get-BytesHash ([byte[]]@(4, 5, 6)))) -and (-not (Test-Path -LiteralPath $tableCopy)) -and (-not (Test-Path -LiteralPath (Join-Path $ownTable 'system\LargeFont-r.gly'))))
  $tablesOnly = New-Client 'tablesonly' $DllStock $stockIni 2
  $seen = Read-State $plain $tablesOnly
  $run = Invoke-Step26 $plain $tablesOnly @('-Check')
  Check "stock files and only the two .gly tables there: need, as -Check ('$($run.End)')" (($seen.State -eq 'need') -and $seen.Clean -and ($run.End -eq 'SETUP 26 CHECK: NEEDS STEP 26'))

  "== partial: step 26 does the rest"
  $partials = [ordered]@{
    'only nwindow.dll patched'                                 = @{ Client = (New-Client 'p_dll' $DllPatched $stockIni); Project = $plain }
    'only the ini Russian'                                     = @{ Client = (New-Client 'p_ini' $DllStock $russianIni); Project = $plain }
    'all but one .gly table'                                   = @{ Client = (New-Client 'p_gly' $DllPatched $russianIni 1); Project = $plain }
    'all but the texture, it is in client_ru_patch'            = @{ Client = (New-Client 'p_tex' $DllPatched $russianIni 2 -NoTexture); Project = $spareProject }
    'only nwindow.dll patched, the texture in client_ru_patch' = @{ Client = (New-Client 'p_dlltex' $DllPatched $stockIni -NoTexture); Project = $spareProject }
  }
  foreach ($caseName in $partials.Keys) {
    $case = $partials[$caseName]
    $seen = Read-State $case.Project $case.Client
    $checked = Invoke-Step26 $case.Project $case.Client @('-Check')
    $run = Invoke-Step26 $case.Project $case.Client
    $later = Read-State $case.Project $case.Client
    Check "${caseName}: partial, -Check PARTIAL; the step finishes: patched, not both originals kept" (($seen.State -eq 'partial') -and (-not $seen.Why) -and $seen.Clean -and ($checked.End -like 'SETUP 26 CHECK: PARTIAL or UNKNOWN: *') -and ($run.Code -eq 0) -and ($later.State -eq 'patched') -and (-not $later.Backup))
  }
  $oneTable = New-Client 'onetable' $DllStock $stockIni
  [void](Invoke-Step26 $plain $oneTable)
  Remove-Item -LiteralPath (Join-Path $oneTable 'system\LargeFont-r.gly')
  $seen = Read-State $plain $oneTable
  [void](Invoke-Step26 $plain $oneTable)
  $later = Read-State $plain $oneTable
  Check 'patched by the step, then one .gly removed: partial (both originals kept); the step: patched' (($seen.State -eq 'partial') -and $seen.Backup -and ($later.State -eq 'patched') -and $later.Backup)
  $noOriginals = $partials['only nwindow.dll patched'].Client
  $run = Invoke-Step26 $plain $noOriginals @('-Undo')
  Check 'patched without both originals (Backup false): the undo refuses (no backup, nothing restored) - the wizard offers no button' (($run.Code -eq 1) -and ($run.End -like 'SETUP 26 FAILED: No backup *nothing restored.') -and ((Read-State $plain $noOriginals).State -eq 'patched'))

  "== the copies of the originals, read-only files: what the window offers and what the real step then does"
  # A client in a given condition. $keptDll / $keptIni: the bytes of the copies in backups\ru_font ($null - no copy).
  function New-KeptClient {
    param($name, $dll, $ini, $keptDll, $keptIni, [int]$gly = 0, [switch]$NoTexture)
    $dir = New-Client $name $dll $ini $gly -NoTexture:$NoTexture
    New-Item -ItemType Directory -Force -Path (Join-Path $dir 'backups\ru_font') | Out-Null
    if ($null -ne $keptDll) { [IO.File]::WriteAllBytes((Join-Path $dir 'backups\ru_font\nwindow.dll'), $keptDll) }
    if ($null -ne $keptIni) { [IO.File]::WriteAllBytes((Join-Path $dir 'backups\ru_font\Localization.ini'), $keptIni) }
    return $dir
  }
  function Set-TestReadOnly { param($file, [bool]$mark) (Get-Item -LiteralPath $file -Force).IsReadOnly = $mark }
  $threeBytes = [byte[]]@(1, 2, 3)
  $DllLonger = [byte[]]($DllStock + [byte[]]@(0, 0))
  $stockShot = @("system\Localization.ini|$(Get-BytesHash $stockIni)", "system\nwindow.dll|$(Get-BytesHash $DllStock)") -join "`n"
  function Get-CoreShot { param($dir) return (@('Localization.ini', 'nwindow.dll') | ForEach-Object { "system\$_|$(Get-DiskHash (Join-Path $dir "system\$_"))" }) -join "`n" }
  # Every condition: the state, the buttons and the lines of the window. Then each offered button by the real step on this very client:
  # "turn off" first (the originals byte for byte, no tables, the state need / notex, no "turn off" any more), then "turn on".
  $kd = 'backups\ru_font\nwindow.dll'; $ki = 'backups\ru_font\Localization.ini'; $sd = 'system\nwindow.dll'; $si = 'system\Localization.ini'
  $conditions = @(
    @{ Id = 'k01'; Name = 'stock, no copies'; Dll = $DllStock; Ini = $stockIni; State = 'need'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k02'; Name = 'stock, both copies good (after an undo)'; Dll = $DllStock; Ini = $stockIni; KeptDll = $DllStock; KeptIni = $stockIni; State = 'need'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k03'; Name = 'stock, only the copy of nwindow.dll'; Dll = $DllStock; Ini = $stockIni; KeptDll = $DllStock; State = 'need'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k04'; Name = 'stock, only the copy of the ini'; Dll = $DllStock; Ini = $stockIni; KeptIni = $stockIni; State = 'need'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k05'; Name = 'stock, the copy of nwindow.dll spoiled (3 bytes)'; Dll = $DllStock; Ini = $stockIni; KeptDll = $threeBytes; KeptIni = $stockIni; State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$kd") },
    @{ Id = 'k06'; Name = 'stock, the copy of nwindow.dll empty'; Dll = $DllStock; Ini = $stockIni; KeptDll = (New-Object byte[] 0); State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$kd") },
    @{ Id = 'k07'; Name = 'stock, the copy of nwindow.dll patched itself'; Dll = $DllStock; Ini = $stockIni; KeptDll = $DllPatched; State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$kd") },
    @{ Id = 'k08'; Name = 'stock, the copy of nwindow.dll of another length'; Dll = $DllStock; Ini = $stockIni; KeptDll = $DllLonger; State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$kd") },
    @{ Id = 'k09'; Name = 'stock, the copy of the ini spoiled (3 bytes)'; Dll = $DllStock; Ini = $stockIni; KeptDll = $DllStock; KeptIni = $threeBytes; State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$ki") },
    @{ Id = 'k10'; Name = 'stock, the copy of the ini Russian itself'; Dll = $DllStock; Ini = $stockIni; KeptIni = $russianIni; State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$ki") },
    @{ Id = 'k11'; Name = 'stock, the copy of the ini without a stock line'; Dll = $DllStock; Ini = $stockIni; KeptIni = (New-IniBytes $IniForeign); State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$ki") },
    @{ Id = 'k12'; Name = 'stock, both copies spoiled'; Dll = $DllStock; Ini = $stockIni; KeptDll = $threeBytes; KeptIni = $threeBytes; State = 'need'; Offer = ''; Extra = @("client_ru_badcopy|$kd", "client_ru_badcopy|$ki") },
    @{ Id = 'k13'; Name = 'stock, the ini read-only'; Dll = $DllStock; Ini = $stockIni; Locked = @($si); State = 'need'; Offer = ''; Extra = @("client_ru_readonly|$si") },
    @{ Id = 'k14'; Name = 'stock, nwindow.dll read-only'; Dll = $DllStock; Ini = $stockIni; Locked = @($sd); State = 'need'; Offer = ''; Extra = @("client_ru_readonly|$sd") },
    @{ Id = 'k15'; Name = 'only nwindow.dll patched, both copies good'; Dll = $DllPatched; Ini = $stockIni; KeptDll = $DllStock; KeptIni = $stockIni; State = 'partial'; Offer = 'a_ru,a_ru_undo'; Extra = @() },
    @{ Id = 'k16'; Name = 'only nwindow.dll patched, its copy good, no copy of the ini'; Dll = $DllPatched; Ini = $stockIni; KeptDll = $DllStock; State = 'partial'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k17'; Name = 'only nwindow.dll patched, the copy of the ini spoiled'; Dll = $DllPatched; Ini = $stockIni; KeptDll = $DllStock; KeptIni = $threeBytes; State = 'partial'; Offer = ''; Extra = @("client_ru_badcopy|$ki") },
    @{ Id = 'k18'; Name = 'only nwindow.dll patched, its own copy spoiled (not written again)'; Dll = $DllPatched; Ini = $stockIni; KeptDll = $threeBytes; State = 'partial'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k19'; Name = 'only nwindow.dll patched, both copies good, the ini read-only (a run stopped half-way)'; Dll = $DllPatched; Ini = $stockIni; KeptDll = $DllStock; KeptIni = $stockIni; Gly = 2; Locked = @($si); State = 'partial'; Offer = 'a_ru_undo'; Extra = @("client_ru_readonly|$si") },
    @{ Id = 'k20'; Name = 'only nwindow.dll patched and read-only (not written again)'; Dll = $DllPatched; Ini = $stockIni; Locked = @($sd); State = 'partial'; Offer = 'a_ru'; Extra = @() },
    @{ Id = 'k21'; Name = 'only the ini Russian, both copies good'; Dll = $DllStock; Ini = $russianIni; KeptDll = $DllStock; KeptIni = $stockIni; State = 'partial'; Offer = 'a_ru,a_ru_undo'; Extra = @() },
    @{ Id = 'k22'; Name = 'patched, both copies good'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $DllStock; KeptIni = $stockIni; Gly = 2; State = 'patched'; Offer = 'a_ru_undo'; Extra = @() },
    @{ Id = 'k23'; Name = 'patched, both copies good, the client files read-only'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $DllStock; KeptIni = $stockIni; Gly = 2; Locked = @($sd, $si); State = 'patched'; Offer = 'a_ru_undo'; Extra = @() },
    @{ Id = 'k24'; Name = 'patched, the copy of nwindow.dll spoiled'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $threeBytes; KeptIni = $stockIni; Gly = 2; State = 'patched'; Offer = ''; Extra = @('client_ru_nocopies') },
    @{ Id = 'k25'; Name = 'patched, the copy of the ini spoiled'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $DllStock; KeptIni = $threeBytes; Gly = 2; State = 'patched'; Offer = ''; Extra = @('client_ru_nocopies') },
    @{ Id = 'k26'; Name = 'patched, no copy of the ini'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $DllStock; Gly = 2; State = 'patched'; Offer = ''; Extra = @('client_ru_nocopies') },
    @{ Id = 'k27'; Name = 'changed, no texture anywhere, both copies good'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $DllStock; KeptIni = $stockIni; Gly = 2; NoTexture = $true; State = 'notex'; Offer = 'a_ru_undo'; Extra = @() },
    @{ Id = 'k28'; Name = 'changed, no texture anywhere, a copy spoiled'; Dll = $DllPatched; Ini = $russianIni; KeptDll = $threeBytes; KeptIni = $stockIni; Gly = 2; NoTexture = $true; State = 'notex'; Offer = ''; Extra = @() },
    @{ Id = 'k29'; Name = 'stock, no texture anywhere, both copies good (after an undo)'; Dll = $DllStock; Ini = $stockIni; KeptDll = $DllStock; KeptIni = $stockIni; NoTexture = $true; State = 'notex'; Offer = ''; Extra = @() }
  )
  $mainLine = @{ need = 'client_ru_need'; partial = 'client_ru_partial'; patched = 'client_ru_patched|http://127.0.0.1:8787/ai.html'; notex = 'client_ru_notex' }
  function New-ConditionClient {
    param($condition, $prefix = '')
    $dir = New-KeptClient "$prefix$($condition.Id)" $condition.Dll $condition.Ini $condition.KeptDll $condition.KeptIni ([int]$condition.Gly) -NoTexture:([bool]$condition.NoTexture)
    foreach ($rel in $condition.Locked) { Set-TestReadOnly (Join-Path $dir $rel) $true }
    return $dir
  }
  $onRuns = 0; $offRuns = 0
  foreach ($condition in $conditions) {
    $dir = New-ConditionClient $condition
    $seen = Read-State $plain $dir
    $offer = Get-Offer $seen
    $wantLines = (@($mainLine[$condition.State]) + @($condition.Extra)) -join ','
    $gotLines = (Get-OfferLines $seen).Replace("$dir\", '')
    $told = "'$offer'"
    $good = ($seen.State -eq $condition.State) -and $seen.Clean -and ($offer -ceq $condition.Offer) -and ($gotLines -ceq $wantLines)
    if ($offer -match 'a_ru_undo') {
      $offRuns++
      $off = Invoke-Step26 $plain $dir @('-Undo')
      $later = Read-State $plain $dir
      $good = $good -and ($off.Code -eq 0) -and ((Get-CoreShot $dir) -ceq $stockShot) -and (-not (Get-ChildItem -LiteralPath (Join-Path $dir 'system') -Filter '*.gly')) -and ($later.State -in 'need', 'notex') -and $later.Backup -and (-not $later.Changed) -and ((Get-Offer $later) -notmatch 'a_ru_undo')
      $told += "; turn off: code $($off.Code), the originals back, then $($later.State) '$(Get-Offer $later)'"
      $dir = New-ConditionClient $condition 'on_'
    }
    if ($offer -match '^a_ru(,|$)') {
      $onRuns++
      $on = Invoke-Step26 $plain $dir
      $later = Read-State $plain $dir
      $good = $good -and ($on.Code -eq 0) -and ($later.State -eq 'patched')
      $told += "; turn on: code $($on.Code), then $($later.State)"
    }
    Check "$($condition.Name): $($condition.State), buttons $told$(if (-not $good) { " [got $($seen.State) / $gotLines]" })" $good
  }
  Check "the real step ran for every offered button ($onRuns on, $offRuns off of $($conditions.Count) conditions)" (($onRuns -ge 8) -and ($offRuns -ge 6))
  # Why these buttons are held back: what the real step does there.
  $lockedIni = New-ConditionClient $conditions[12] 'why_'
  $run = Invoke-Step26 $plain $lockedIni
  $seen = Read-State $plain $lockedIni
  Check "a read-only ini, the real step started anyway: FAILED half-way (nwindow.dll changed already) - partial, the line of the mark, 'turn off' offered ('$(Get-Offer $seen)')" (($run.Code -eq 1) -and ($seen.State -eq 'partial') -and $seen.Changed -and ((Get-OfferLines $seen) -match 'client_ru_readonly') -and ((Get-Offer $seen) -eq 'a_ru_undo'))
  Set-TestReadOnly (Join-Path $lockedIni $si) $false
  $seen = Read-State $plain $lockedIni
  $run = Invoke-Step26 $plain $lockedIni
  Check 'the mark cleared: "turn on" is back and the step finishes - patched' (((Get-Offer $seen) -eq 'a_ru,a_ru_undo') -and ($run.Code -eq 0) -and ((Read-State $plain $lockedIni).State -eq 'patched'))
  $spoiledKept = New-ConditionClient $conditions[4] 'why_'
  $run = Invoke-Step26 $plain $spoiledKept
  $off = Invoke-Step26 $plain $spoiledKept @('-Undo')
  Check 'a spoiled copy of nwindow.dll, the real step and its undo started anyway: both code 0 and nwindow.dll of the client is the 3 bytes' (($run.Code -eq 0) -and ($off.Code -eq 0) -and ((Get-DiskHash (Join-Path $spoiledKept $sd)) -eq (Get-BytesHash $threeBytes)))
  # A copy held by a program is not "spoiled": no advice to delete it.
  $heldKept = New-ConditionClient $conditions[1] 'held_'
  $holder = New-Object IO.FileStream((Join-Path $heldKept $kd), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
  try { $seen = Get-L2ClientRuState -ClientDir $heldKept -RootDir $plain } finally { $holder.Dispose() }
  Check 'a good copy held whole by a program: bad with what Windows said, no button, no advice to delete it' (($seen.State -eq 'bad') -and $seen.Why.Contains('nwindow.dll') -and ((Get-Offer $seen) -eq '') -and ((Get-OfferLines $seen) -notmatch 'badcopy'))
  # The spoils of the rules above: the same conditions, another answer than the right one for exactly the ones each rule is for.
  function Find-WrongConditions {
    param([string]$fnName, [string[]]$oldNew, [string]$partFn = 'Get-L2ClientRuPart')
    $fnText = ($stateFns | Where-Object { $_.Name -eq $fnName })[0].Extent.Text
    for ($i = 0; $i -lt $oldNew.Count; $i += 2) {
      if (-not $fnText.Contains($oldNew[$i])) { return 'the line is not there' }
      $fnText = $fnText.Replace($oldNew[$i], $oldNew[$i + 1])
    }
    . ([scriptblock]::Create($fnText))
    $wrong = foreach ($condition in $conditions) {
      $dir = New-ConditionClient $condition "sp$($script:SpoilAt)_"
      $seen = Get-L2ClientRuState -ClientDir $dir -RootDir $plain
      if (($seen.State -ne $condition.State) -or ((Get-Offer $seen) -cne $condition.Offer) -or ((Get-OfferLines $seen).Replace("$dir\", '') -cne ((@($mainLine[$condition.State]) + @($condition.Extra)) -join ','))) { $condition.Id }
    }
    $script:SpoilAt++
    return (@($wrong) -join ',')
  }
  $script:SpoilAt = 1
  $spoils = @(
    @{ Title = 'the length of the copy of nwindow.dll not compared'; Fn = 'Get-L2ClientRuCopies'; Text = @('($kept.Length -eq $DllLength) -and ', ''); Want = 'k08' },
    @{ Title = 'the bytes of the copy of nwindow.dll not compared'; Fn = 'Get-L2ClientRuCopies'; Text = @(' -and ([BitConverter]::ToString($kept.Bytes) -ceq ''81-FB-81-00-00-00'')', ''); Want = 'k07' },
    @{ Title = 'a copy is good when it is there'; Fn = 'Get-L2ClientRuCopies'; Text = @('$copies.Dll = ''bad''', '$copies.Dll = ''good''', '$copies.Ini = ''bad''', '$copies.Ini = ''good'''); Want = 'k05,k06,k07,k08,k09,k10,k11,k12,k17,k24,k25,k28' },
    @{ Title = 'a Russian copy of the ini taken for good'; Fn = 'Get-L2ClientRuCopies'; Text = @('(-not $keptSays.Russian) -and (-not $keptSays.Missing)', '$true'); Want = 'k10,k11' },
    @{ Title = 'no copy taken for a spoiled one'; Fn = 'Get-L2ClientRuCopies'; Text = @('@{ Dll = ''none''; Ini = ''none'' }', '@{ Dll = ''bad''; Ini = ''bad'' }'); Want = 'k01,k03,k04,k06,k07,k08,k10,k11,k13,k14,k16,k18,k20' },
    @{ Title = 'a spoiled copy does not stop "turn on"'; Fn = 'Get-L2ClientRuPart'; Text = @('foreach ($badCopy in $View.BadCopies) {', 'foreach ($badCopy in @()) {'); Want = 'k05,k06,k07,k08,k09,k10,k11,k12,k17' },
    @{ Title = 'the spoiled copy of a file already changed stops "turn on"'; Fn = 'Get-L2ClientRuState'; Text = @('if ($dllState -eq ''stock'') {', 'if ($true) {'); Want = 'k18,k20' },
    @{ Title = 'a read-only file does not stop "turn on"'; Fn = 'Get-L2ClientRuPart'; Text = @('foreach ($lockedFile in $View.ReadOnly) {', 'foreach ($lockedFile in @()) {'); Want = 'k13,k14,k19' },
    @{ Title = '"turn off" of a client that is not changed'; Fn = 'Get-L2ClientRuPart'; Text = @('-and $View.Changed -and', '-and'); Want = 'k29' },
    @{ Title = '"turn off" only when patched in full'; Fn = 'Get-L2ClientRuPart'; Text = @('-in ''patched'', ''partial'', ''notex'')', '-eq ''patched'')'); Want = 'k15,k19,k21,k27' },
    @{ Title = '"turn off" without good copies'; Fn = 'Get-L2ClientRuPart'; Text = @(' -and $View.Backup) {', ') {'); Want = 'k16,k17,k18,k20,k24,k25,k26,k28' },
    @{ Title = 'no word why there is no "turn off"'; Fn = 'Get-L2ClientRuPart'; Text = @('$ruLines += (T ''client_ru_nocopies'')', ''); Want = 'k24,k25,k26' }
  )
  foreach ($spoil in $spoils) {
    $caught = Find-WrongConditions $spoil.Fn $spoil.Text
    Check "spoil caught: $($spoil.Title) - wrong in $caught" ($caught -ceq $spoil.Want)
  }

  "== the font texture l2font-r.utx"
  $noTexture = New-Client 'notexture' $DllStock $stockIni -NoTexture
  $seen = Read-State $plain $noTexture
  $shot = Get-Shot $noTexture
  $run = Invoke-Step26 $plain $noTexture
  Check 'in neither place: notex; the step refuses (the Russian font texture is required), no file changed' (($seen.State -eq 'notex') -and (-not $seen.Why) -and $seen.Clean -and ($run.Code -eq 1) -and ($run.End -like '*the Russian font texture is required*') -and ((Get-Shot $noTexture) -ceq $shot))
  $seen = Read-State $spareProject $noTexture
  $run = Invoke-Step26 $spareProject $noTexture
  $later = Read-State $spareProject $noTexture
  Check 'only in client_ru_patch of the project: need; the step copies it: patched' (($seen.State -eq 'need') -and $seen.Clean -and ($run.Code -eq 0) -and ($later.State -eq 'patched') -and ((Get-DiskHash (Join-Path $noTexture 'systextures\l2font-r.utx')) -eq (Get-BytesHash $Texture)))
  Remove-Item -LiteralPath (Join-Path $noTexture 'systextures\l2font-r.utx')
  $gone = Read-State $plain $noTexture
  $goneSpare = Read-State $spareProject $noTexture
  Check 'patched, then the texture removed: notex without the spare copy, partial with it' (($gone.State -eq 'notex') -and $gone.Backup -and ($goneSpare.State -eq 'partial'))

  "== unknown: the files of another build"
  foreach ($foreign in @(@{ Name = 'another instruction'; Dll = $DllForeign; Id = 'f1' }, @{ Name = 'another number'; Dll = $DllOtherNumber; Id = 'f2' })) {
    $client = New-Client $foreign.Id $foreign.Dll $stockIni
    $seen = Read-State $plain $client
    $shot = Get-Shot $client
    $checked = Invoke-Step26 $plain $client @('-Check')
    $run = Invoke-Step26 $plain $client
    Check "nwindow.dll, $($foreign.Name): unknown ($($seen.Why)); -Check nwindow=unknown; the step refuses, nothing changed" (($seen.State -eq 'unknown') -and ($seen.Why -match '^nwindow\.dll .*0x18FCB') -and (-not $seen.Why.EndsWith('.')) -and $seen.Clean -and ($checked.End -match 'nwindow=unknown') -and ($run.Code -eq 1) -and ($run.End -match 'does not look like the stock') -and ((Get-Shot $client) -ceq $shot))
  }
  $foreignBoth = New-Client 'f4' $DllForeign $stockIni -NoTexture
  Check 'another nwindow.dll and no texture: unknown, not notex (no font file would help)' ((Read-State $plain $foreignBoth).State -eq 'unknown')
  $foreignIni = New-Client 'f3' $DllStock (New-IniBytes $IniForeign)
  $seen = Read-State $plain $foreignIni
  $run = Invoke-Step26 $plain $foreignIni
  $later = Read-State $plain $foreignIni
  Check "an ini without one of the 4 stock lines: unknown ($($seen.Why)); the step refuses, unknown still" (($seen.State -eq 'unknown') -and ($seen.Why -match "^Localization\.ini .*'English_Glyph2=LargeFont-e\.gly'") -and $seen.Clean -and ($run.Code -eq 1) -and ($run.End -match 'has no line') -and ($later.State -eq 'unknown'))

  "== nofile and bad"
  foreach ($missing in @(@{ Dll = $null; Ini = $stockIni; Id = 'n1'; Leaf = 'nwindow.dll' }, @{ Dll = $DllStock; Ini = $null; Id = 'n2'; Leaf = 'Localization.ini' })) {
    $client = New-Client $missing.Id $missing.Dll $missing.Ini
    $seen = Read-State $plain $client
    $checked = Invoke-Step26 $plain $client @('-Check')
    Check "no $($missing.Leaf): nofile, Why names it; -Check refuses" (($seen.State -eq 'nofile') -and $seen.Why.EndsWith("system\$($missing.Leaf)") -and $seen.Clean -and ($checked.Code -eq 1) -and ($checked.End -like 'SETUP 26 FAILED: No *'))
  }
  $seen = Read-State $plain (Join-Path $Work 'c_none')
  Check 'no client folder at all: nofile, no exception' (($seen.State -eq 'nofile') -and $seen.Why)
  $broken = [ordered]@{
    'too short for the format' = @{ Ini = [byte[]]@(1, 2, 3); Why = 'too short' }
    'another header'           = @{ Ini = (New-IniBytes $IniStock -head 'Lineage2Ver413'); Why = 'not a Lineage2Ver111' }
    'a wrong CRC'              = @{ Ini = (New-IniBytes $IniStock -WrongCrc); Why = 'wrong CRC' }
  }
  $brokenAt = 0
  foreach ($caseName in $broken.Keys) {
    $brokenAt++
    $client = New-Client "b$brokenAt" $DllStock $broken[$caseName].Ini
    $seen = Read-State $plain $client
    $checked = Invoke-Step26 $plain $client @('-Check')
    Check "Localization.ini, ${caseName}: bad ($($seen.Why)); -Check refuses for the same reason" (($seen.State -eq 'bad') -and ($seen.Why -match $broken[$caseName].Why) -and (-not $seen.Why.EndsWith('.')) -and $seen.Clean -and ($checked.Code -eq 1) -and ($checked.End -match $broken[$caseName].Why))
  }
  $shortDll = New-Client 'b_dll' ([byte[]]$DllStock[0..999]) $stockIni
  $seen = Read-State $plain $shortDll
  Check "a short nwindow.dll: bad ($($seen.Why))" (($seen.State -eq 'bad') -and ($seen.Why -match '^nwindow\.dll is too short \(1000 bytes\)$'))
  $cutDll = New-Client 'b_cut' ([byte[]]$DllStock[0..(0x18FCB + 1)]) $stockIni
  Check 'an nwindow.dll cut inside the number (81 FB 81 00): bad, not need' ((Read-State $plain $cutDll).State -eq 'bad')
  $noSource = New-Client 'b_src' $DllStock $stockIni
  $seen = Read-State $noTables $noSource
  $run = Invoke-Step26 $noTables $noSource
  Check 'no .gly tables in the project: bad (the project folder is incomplete); the step refuses' (($seen.State -eq 'bad') -and ($seen.Why -match 'SmallFont-r\.gly, the project folder is incomplete$') -and ($run.Code -eq 1) -and ($run.End -match 'the project folder is incomplete'))
  Check 'no .gly tables in the project, a patched client: patched (the tables are not needed)' ((Read-State $noTables $oneTable).State -eq 'patched')
  # Held files: whole (FileShare.None) - bad, no exception; by a program that lets others read and write - read well.
  $held = New-Client 'held' $DllStock $stockIni
  foreach ($leaf in 'nwindow.dll', 'Localization.ini') {
    $holder = New-Object IO.FileStream((Join-Path $held "system\$leaf"), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
    try { $seen = $null; $threw = $false; try { $seen = Get-L2ClientRuState -ClientDir $held -RootDir $plain } catch { $threw = $true } } finally { $holder.Dispose() }
    Check "$leaf held whole by a program: bad, no exception, Why - what Windows said" ((-not $threw) -and ($seen.State -eq 'bad') -and $seen.Why -and (-not $seen.Why.EndsWith('.')) -and $seen.Why.Contains($leaf) -and ($seen.Why -notmatch '\.ctor'))
  }
  $bodies = @{}
  foreach ($stateFn in $stateFns) { $bodies[$stateFn.Name] = $stateFn.Extent.Text }
  $sharePart = '([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)'
  $holders = @(foreach ($leaf in 'nwindow.dll', 'Localization.ini') { New-Object IO.FileStream((Join-Path $held "system\$leaf"), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite) })
  try {
    $seen = Get-L2ClientRuState -ClientDir $held -RootDir $plain
    $spoiledSeen = & {
      . ([scriptblock]::Create($bodies['Get-L2ClientRuBytes'].Replace($sharePart, '[IO.FileShare]::Read')))
      Get-L2ClientRuState -ClientDir $held -RootDir $plain
    }
  } finally { foreach ($holder in $holders) { $holder.Dispose() } }
  Check 'both files open for writing in a program that shares them: need' ($seen.State -eq 'need')
  Check 'spoil caught: the files opened without sharing the writing - bad' ($bodies['Get-L2ClientRuBytes'].Contains($sharePart) -and ($spoiledSeen.State -eq 'bad'))

  "== spoiled copies of the state"
  # One spoil: a function text with one part replaced, run in its own scope on a client whose right answer is known.
  function Get-SpoiledState {
    param($body, $old, $new, $project, $client)
    if (-not $body.Contains($old)) { return 'the line is not there' }
    return (& { . ([scriptblock]::Create($body.Replace($old, $new))); (Get-L2ClientRuState -ClientDir $client -RootDir $project).State })
  }
  $stateBody = $bodies['Get-L2ClientRuState']
  $spoiled = Get-SpoiledState $bodies['Get-L2ClientRuIni'] 'if (-not $iniText.Contains($stockLine))' 'if ($false)' $plain (New-Client 's1' $DllStock (New-IniBytes $IniForeign))
  Check "spoil caught: the 4 stock lines not looked at - an ini of another build shows as '$spoiled', not unknown" ($spoiled -eq 'need')
  $spoiled = Get-SpoiledState $bodies['Get-L2ClientRuIni'] 'throw "$Leaf has a wrong CRC in its tail"' '' $plain (New-Client 's2' $DllStock (New-IniBytes $IniStock -WrongCrc))
  Check "spoil caught: the CRC not compared - '$spoiled', not bad" ($spoiled -eq 'need')
  $spoiled = Get-SpoiledState $stateBody "'client_ru_patch\systextures\l2font-r.utx'" "'no_such_folder\l2font-r.utx'" $spareProject (New-Client 's3' $DllStock $stockIni -NoTexture)
  Check "spoil caught: the spare texture not looked for - '$spoiled', not need" ($spoiled -eq 'notex')
  $spoiled = Get-SpoiledState $stateBody 'if ($filterHex -ceq ''81-FB-81-00-00-00'') { $dllState = ''stock'' }' '$dllState = ''stock''' $plain (New-Client 's4' $DllForeign $stockIni)
  Check "spoil caught: any bytes taken for stock - '$spoiled', not unknown" ($spoiled -eq 'need')
  $spoiled = Get-SpoiledState $stateBody '($tablesHere -eq $tables.Count)' '$true' $plain (New-Client 's5' $DllPatched $russianIni 1)
  Check "spoil caught: the .gly tables not counted - '$spoiled', not partial" ($spoiled -eq 'patched')

  "== Get-L2ClientRuView: the memo"
  $memoClient = New-Client 'memo' $DllStock ([byte[]]@(1, 2, 3))
  $script:RuMemo = @{}
  $first = Get-L2ClientRuView -ClientDir $memoClient -RootDir $spareProject
  $keptBad = $script:RuMemo.Count
  [IO.File]::WriteAllBytes((Join-Path $memoClient 'system\Localization.ini'), $stockIni)
  $second = Get-L2ClientRuView -ClientDir $memoClient -RootDir $spareProject
  Check "a bad ini - bad, not kept; the right one - need, kept (memo $keptBad -> $($script:RuMemo.Count))" (($first.State -eq 'bad') -and ($keptBad -eq 0) -and ($second.State -eq 'need') -and ($script:RuMemo.Count -eq 1))
  # The stand-in counts the parses: the same files - no parse; each watched file changed (length, then time only) - one more.
  $realState = (Get-Item function:Get-L2ClientRuState).ScriptBlock
  $script:StateCalls = 0
  $script:StateAnswer = @{ State = 'need'; Why = ''; Backup = $false }
  Set-Item function:Get-L2ClientRuState { param($ClientDir, $RootDir) $script:StateCalls++; return $script:StateAnswer }
  $watchedFiles = @(foreach ($part in 'system\nwindow.dll', 'system\Localization.ini', 'system\SmallFont-r.gly', 'system\LargeFont-r.gly', 'systextures\l2font-r.utx', 'backups\ru_font\nwindow.dll', 'backups\ru_font\Localization.ini') { Join-Path $memoClient $part }) + @(Join-Path $spareProject 'client_ru_patch\systextures\l2font-r.utx')
  New-Item -ItemType Directory -Force -Path (Join-Path $memoClient 'backups\ru_font') | Out-Null
  function Test-MemoKey {
    param($viewFn)
    $missed = @()
    foreach ($file in $watchedFiles) {
      $leafName = $file.Substring($Work.Length + 1)
      $was = if (Test-Path -LiteralPath $file) { [IO.File]::ReadAllBytes($file) } else { [byte[]]@(1) }
      $script:RuMemo = @{}
      [void](& $viewFn -ClientDir $memoClient -RootDir $spareProject)
      $script:StateCalls = 0
      [void](& $viewFn -ClientDir $memoClient -RootDir $spareProject)
      if ($script:StateCalls -ne 0) { $missed += "$leafName (parsed again without a change)" }
      $callsBefore = $script:StateCalls
      [IO.File]::WriteAllBytes($file, [byte[]](@($was) + [byte]7))
      [void](& $viewFn -ClientDir $memoClient -RootDir $spareProject)
      if ($script:StateCalls -ne ($callsBefore + 1)) { $missed += "$leafName (length)" }
      $callsBefore = $script:StateCalls
      [IO.File]::SetLastWriteTimeUtc($file, [DateTime]::UtcNow.AddHours(-3))
      [void](& $viewFn -ClientDir $memoClient -RootDir $spareProject)
      if ($script:StateCalls -ne ($callsBefore + 1)) { $missed += "$leafName (time)" }
      $callsBefore = $script:StateCalls
      (Get-Item -LiteralPath $file -Force).IsReadOnly = $true
      [void](& $viewFn -ClientDir $memoClient -RootDir $spareProject)
      (Get-Item -LiteralPath $file -Force).IsReadOnly = $false
      if ($script:StateCalls -ne ($callsBefore + 1)) { $missed += "$leafName (read-only)" }
    }
    return @($missed)
  }
  $missedFiles = @(Test-MemoKey 'Get-L2ClientRuView')
  Check "each of the $($watchedFiles.Count) watched files: the same - from the memo, another length, time or read-only mark - parsed again$(if ($missedFiles) { ': ' + ($missedFiles -join '; ') })" (($missedFiles.Count -eq 0) -and ($watchedFiles.Count -eq 8))
  $viewBody = $bodies['Get-L2ClientRuView'].Replace('function Get-L2ClientRuView', 'function Get-SpoiledView')
  . ([scriptblock]::Create($viewBody.Replace("'systextures\l2font-r.utx', ", '')))
  $missedFiles = @(Test-MemoKey 'Get-SpoiledView')
  Check "spoil caught: the texture of the client not in the key ($($missedFiles -join '; '))" (($missedFiles.Count -eq 3) -and (-not ($missedFiles | Where-Object { $_ -notmatch '^c_memo\\systextures' })))
  . ([scriptblock]::Create($viewBody.Replace('/$($watchedItem.IsReadOnly)', '')))
  $missedFiles = @(Test-MemoKey 'Get-SpoiledView')
  Check "spoil caught: the read-only mark not in the key ($($missedFiles.Count) files)" (($missedFiles.Count -eq 8) -and (-not ($missedFiles | Where-Object { $_ -notmatch '\(read-only\)$' })))
  function Test-BadNotKept {
    param($viewFn)
    $script:RuMemo = @{}
    $script:StateAnswer = @{ State = 'bad'; Why = 'held for a moment'; Backup = $false }
    $momentView = & $viewFn -ClientDir $memoClient -RootDir $spareProject
    $script:StateAnswer = @{ State = 'need'; Why = ''; Backup = $false }
    $laterView = & $viewFn -ClientDir $memoClient -RootDir $spareProject
    return (($momentView.State -eq 'bad') -and ($laterView.State -eq 'need'))
  }
  Check 'a bad read, then the same files read well: need at the next refresh' (Test-BadNotKept 'Get-L2ClientRuView')
  . ([scriptblock]::Create($viewBody.Replace(' -and ($seen.State -ne ''bad'')', '')))
  Check 'spoil caught: a bad read kept in the memo' (-not (Test-BadNotKept 'Get-SpoiledView'))
  Set-Item function:Get-L2ClientRuState $realState
  $script:RuMemo = $null
  $noMemo = Get-L2ClientRuView -ClientDir $round -RootDir $plain
  $threw = $false; $emptyView = $null
  try { $emptyView = Get-L2ClientRuView -ClientDir '' -RootDir '' } catch { $threw = $true }
  # With the memo and the real state: a file marked read-only between two refreshes is seen at once, the cleared mark too.
  $script:RuMemo = @{}
  $markClient = New-Client 'mark' $DllStock $stockIni
  $markOffers = @(foreach ($mark in $false, $true, $false) {
    (Get-Item -LiteralPath (Join-Path $markClient 'system\Localization.ini') -Force).IsReadOnly = $mark
    $markView = Get-L2ClientRuView -ClientDir $markClient -RootDir $plain
    "$($markView.State):$(Get-Offer $markView):$(@($markView.ReadOnly).Count)"
  })
  Check "the memo and the read-only mark set and cleared on the ini: $($markOffers -join ' -> ')" (($markOffers -join ' ') -ceq 'need:a_ru:0 need::1 need:a_ru:0')
  Check "no memo in the script - still the state ($($noMemo.State)); empty folders - no exception ($($emptyView.State))" (($noMemo.State -eq 'need') -and (-not $threw) -and ($emptyView.State -eq 'bad'))

  "== Get-L2ClientRuPart: the lines and the buttons of the wizard"
  # What the window must show for a view: worked out here from the rules, not by the function.
  $page = 'http://127.0.0.1:9191/ai.html'
  $turnOn = "a_ru;$Setup\26_client_ru.bat;run;"
  $turnOff = "a_ru_undo;$Setup\26_client_ru_undo.bat;confirm;q_ru_undo"
  $mainLines = [ordered]@{ need = 'client_ru_need'; partial = 'client_ru_partial'; patched = "client_ru_patched|$page"; notex = 'client_ru_notex'; unknown = 'client_ru_bad|the reason'; nofile = 'client_ru_bad|the reason'; bad = 'client_ru_unread|the reason' }
  function Find-WrongParts {
    param($partFn)
    $wrong = @(); $script:PartCases = 0
    foreach ($stateName in $mainLines.Keys) {
      foreach ($gameOn in $false, $true) { foreach ($good in $false, $true) { foreach ($changed in $false, $true) { foreach ($way in 'free', 'copy', 'mark') {
        $script:PartCases++
        $view = @{ State = $stateName; Why = 'the reason'; Changed = $changed; Backup = $good; BadCopies = @(); ReadOnly = @() }
        if ($way -eq 'copy') { $view.BadCopies = @('X:\kept') } elseif ($way -eq 'mark') { $view.ReadOnly = @('X:\locked') }
        $wantLines = @($mainLines[$stateName]); $wantActs = @()
        if ($stateName -in 'need', 'partial') {
          if ($way -eq 'copy') { $wantLines += 'client_ru_badcopy|X:\kept' } elseif ($way -eq 'mark') { $wantLines += 'client_ru_readonly|X:\locked' } else { $wantActs += $turnOn }
        }
        if (($stateName -eq 'patched') -and (-not $good)) { $wantLines += 'client_ru_nocopies' }
        if (($stateName -in 'patched', 'partial', 'notex') -and $changed -and $good) { $wantActs += $turnOff }
        if ($gameOn -and ($wantActs.Count -gt 0)) { $wantActs = @(); $wantLines += 'client_ru_game' }
        $part = & $partFn -View $view -GameRunning $gameOn -PageUrl $page
        $gotActs = @($part.Acts | ForEach-Object { "$($_.Label);$($_.File);$($_.Kind);$($_.Question)" })
        if (((@($part.Lines) -join ',') -cne ($wantLines -join ',')) -or (($gotActs -join ',') -cne ($wantActs -join ',')) -or ($gotActs.Count -ne $wantActs.Count)) { $wrong += "$stateName game=$gameOn originals=$good changed=$changed $way" }
      } } } }
    }
    return @($wrong)
  }
  $wrongParts = @(Find-WrongParts 'Get-L2ClientRuPart')
  Check "7 states x a game runs / not x the originals good / not x changed / not x a spoiled copy / a read-only file / neither ($($script:PartCases) cases): the lines and the buttons$(if ($wrongParts) { ': ' + (@($wrongParts | Select-Object -First 5) -join '; ') })" (($wrongParts.Count -eq 0) -and ($script:PartCases -eq 168))
  Check 'the files of the two buttons are in setup\' ((Test-Path -LiteralPath (Join-Path $RepoRoot 'setup\26_client_ru.bat')) -and (Test-Path -LiteralPath (Join-Path $RepoRoot 'setup\26_client_ru_undo.bat')))
  $threw = $false; $nothing = $null
  try { $nothing = @((Get-L2ClientRuPart -View $null -GameRunning $false), (Get-L2ClientRuPart -View $null -GameRunning $true)) } catch { $threw = $true }
  Check 'no view: no line, no button, no exception' ((-not $threw) -and ($nothing.Count -eq 2) -and (-not ($nothing | Where-Object { (@($_.Lines).Count -ne 0) -or (@($_.Acts).Count -ne 0) })))
  $partBody = $bodies['Get-L2ClientRuPart'].Replace('function Get-L2ClientRuPart', 'function Get-SpoiledPart')
  . ([scriptblock]::Create($partBody.Replace('if ($GameRunning -and ', 'if ($false -and ')))
  $wrongParts = @(Find-WrongParts 'Get-SpoiledPart')
  Check "spoil caught: the buttons while a game runs ($($wrongParts.Count) cases)" (($wrongParts.Count -gt 0) -and (-not ($wrongParts | Where-Object { $_ -notmatch 'game=True' })))
  . ([scriptblock]::Create($partBody.Replace('(T ''client_ru_unread'' ', '(T ''client_ru_bad'' ')))
  $wrongParts = @(Find-WrongParts 'Get-SpoiledPart')
  Check "spoil caught: a file that could not be read shown as 'cannot be turned on' ($($wrongParts.Count) cases)" (($wrongParts.Count -eq 24) -and (-not ($wrongParts | Where-Object { $_ -notmatch '^bad ' })))
  . ([scriptblock]::Create($partBody.Replace('(T ''client_ru_patched'' $PageUrl)', '(T ''client_ru_patched'' ''http://127.0.0.1:8787/ai.html'')')))
  $wrongParts = @(Find-WrongParts 'Get-SpoiledPart')
  Check "spoil caught: the page always on port 8787 ($($wrongParts.Count) cases)" (($wrongParts.Count -eq 24) -and (-not ($wrongParts | Where-Object { $_ -notmatch '^patched ' })))
  $noPage = @((Get-L2ClientRuPart -View @{ State = 'patched'; Changed = $true; Backup = $true } -GameRunning $false).Lines)[0]
  Check "no address of the page given: $noPage" ($noPage -ceq 'client_ru_patched|http://127.0.0.1:8787/ai.html')

  "== a game runs: the sign of step 26 (any process l2)"
  # Get-Process is stood in: it answers only to the very call of step 26 (the name l2, no other condition).
  $stepTree = [System.Management.Automation.Language.Parser]::ParseFile($StepFile, [ref]$null, [ref]$null)
  $stepAsks = @($stepTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Get-Process') }, $true) | ForEach-Object { $_.Extent.Text } | Sort-Object -Unique)
  $ownAsks = @(($stateFns | Where-Object { $_.Name -eq 'Test-L2ClientRuGame' })[0].FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) }, $true) | ForEach-Object { $_.Extent.Text })
  Check "Test-L2ClientRuGame asks what step 26 asks: $($stepAsks -join ' / ')" (($stepAsks.Count -eq 1) -and ($ownAsks.Count -eq 1) -and ($ownAsks[0] -ceq $stepAsks[0]))
  $gameAnswers = & {
    function Get-Process { param($Name, $ErrorAction) if ($script:GameName -and ($Name -eq $script:GameName)) { return [pscustomobject]@{ Name = $Name; Path = 'E:\another_client\system\l2.exe' } } }
    foreach ($script:GameName in '', 'l2', 'notepad') { Test-L2ClientRuGame }
  }
  Check "no game - no; l2 of another folder - yes; another program - no ($($gameAnswers -join ', '))" (($gameAnswers -join ',') -eq 'False,True,False')
  $logNow = if (Test-Path -LiteralPath $realLog) { "$((Get-Item -LiteralPath $realLog).LastWriteTimeUtc.Ticks)" } else { 'none' }
  Check 'setup\logs of the project not written' ($logNow -eq $logStamp)
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
Check 'the temporary folder is gone (the read-only files too)' (-not (Test-Path -LiteralPath $Work))
""
if ($script:Failed -gt 0) { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
"ALL OK, $($script:Checks)"
exit 0
