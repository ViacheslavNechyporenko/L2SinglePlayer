# Checks the version of the project (ADR-0025; owner's quiz 04.12): VERSION is raised by GitHub - after every push into dev the action
# .github\workflows\version.yml runs tools\version_bump.ps1 -Push and commits the next number; nobody writes VERSION by hand.
#  - the files: 00_version.ps1 only functions with param(), ASCII; the bump script parses, takes exactly its parameters; no name with two
#    spellings. Nothing here depends on the line ends of the checkout (CRLF or LF): texts are brought to CRLF before the checks and spoils;
#  - Read-L2Version (good and bad numbers, BOM, spaces, CRLF / LF, the second line ignored, a real date), Compare-L2Version (by the
#    four integers: ".10" above ".9"), Get-L2NextVersion (no base, yesterday, today, today .3, the clock behind, a new month and year);
#  - Get-L2VersionAt and the bump script - real runs on temporary git repositories under %TEMP% (a bare "origin" with the branch dev and
#    a server hook pre-receive, a clone with the two scripts): the bump commit (parent, only VERSION, LF, author), the same day .2, the
#    next day, the number before the push above dev, dev not a number with and without a number before the push, nothing to do under a
#    bump and on the bump commit itself (ADR-0102: the push of the action starts the action again), a rejected push and its retry,
#    every push rejected, a dry run, -Before 40 zeros / unknown / not fetched yet, a failed fetch;
#    the working tree, the index and VERSION of the clone never touched; statically - no force, no ways to touch the working tree;
#  - the action: every requirement of the quiz on the text of .github\workflows\version.yml (only push into dev, one group without
#    cancel, windows-latest, 15 min, checkout of dev with the history, the SHA only through env, -Push) and of ADR-0102 (a push that
#    changes only VERSION starts nothing, GITHUB_TOKEN only reads, the deploy key from the environment version-bump);
#  - the project: VERSION on disk is a number or there is none (GitHub writes it); with a local origin/dev the branch does not change
#    VERSION (merge base -> HEAD) and the working VERSION is the one of HEAD (else that one check is NOT EVALUATED, the rest counts).
# Every key check also runs a spoiled copy (of setup\00_version.ps1 or of the text of the action) - it must be caught.
# Exit code: 0 all checks passed, 1 a check failed.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\VersionTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$VersionScript = Join-Path $Root 'setup\00_version.ps1'
$BumpScript = Join-Path $Root 'tools\version_bump.ps1'
$ActionFile = Join-Path $Root '.github\workflows\version.yml'
$Work = Join-Path $env:TEMP ("l2versiontest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$Ascii = New-Object Text.ASCIIEncoding
$script:Checks = 0
$script:Failed = 0
$script:NotEvaluated = ''
function Check { param($title, [bool]$ok) $script:Checks++; if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" } }
function Get-Tree { param($scriptFile) $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs); if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }; return $ast }
function Get-Body {
  param($scriptFile, $functionName)
  $fn = (Get-Tree $scriptFile).FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn.Body.GetScriptBlock()
}
# The text with the first $old replaced by $new; $null when $old is not in it.
function Edit-Spoil {
  param($source, $old, $new)
  $at = $source.IndexOf($old)
  if ($at -lt 0) { return $null }
  return $source.Substring(0, $at) + $new + $source.Substring($at + $old.Length)
}
# The text of a file with CRLF line ends ('' when there is no file).
function Read-Crlf { param($file) if (-not [IO.File]::Exists($file)) { return '' }; return ([IO.File]::ReadAllText($file) -replace '\r?\n', "`r`n") }

# Every function of 00_version.ps1 - the real ones.
$VersionFunctions = @((Get-Tree $VersionScript).FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $false) | ForEach-Object { $_.Name })
function Use-RealVersion { foreach ($fn in $VersionFunctions) { Set-Item "function:script:$fn" (Get-Body $VersionScript $fn) } }
Use-RealVersion
# A spoiled copy of one function in place of the real one for $action; '(the spoil did not apply)' when $old is not in the text.
function Use-Spoiled {
  param($functionName, $old, $new, $action)
  $spoiledText = Edit-Spoil (Read-Crlf $VersionScript) $old $new
  if ($null -eq $spoiledText) { return '(the spoil did not apply)' }
  $spoiledFile = Join-Path $Work 'spoiled_version.ps1'
  [IO.File]::WriteAllText($spoiledFile, $spoiledText, $Ascii)
  Set-Item "function:script:$functionName" (Get-Body $spoiledFile $functionName)
  try { return (& $action) } catch { return 'threw' } finally { Use-RealVersion }
}
# A spoil is caught: it applied and the check gives a wrong answer (a non-empty list of wrong cases, 'threw', or $false).
function Test-Caught { param($outcome) return (($outcome -ne '(the spoil did not apply)') -and (($outcome -is [array]) -or ($outcome -is [string]) -or ($outcome -eq $false))) }
function Test-Ascii { param($file) if (-not [IO.File]::Exists($file)) { return $false }; return (-not ([IO.File]::ReadAllBytes($file) | Where-Object { $_ -gt 127 } | Select-Object -First 1)) }
function Get-FileStamp { param($file) if (-not [IO.File]::Exists($file)) { return 'none' }; return "$((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash)|$([IO.File]::GetLastWriteTimeUtc($file).Ticks)" }
function Get-Git { param($dir, [string[]]$gitArgs) $res = Invoke-L2VersionGit $dir $gitArgs 120000; if ($res.Code -ne 0) { throw "git $($gitArgs -join ' ') in $dir failed: $($res.Err)" }; return $res.Out.Trim() }
function Save-TestCommit { param($repo, $message) $null = Get-Git $repo @('add', '-A'); $null = Get-Git $repo @('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', 'commit', '-q', '--allow-empty', '-m', $message) }
function Write-Version { param($repo, $text) [IO.File]::WriteAllText((Join-Path $repo 'VERSION'), $text, $Ascii) }
# The bump script of a clone run in its own PowerShell: @{ Code; Out }. Arguments with spaces (or empty) are quoted.
function Invoke-Bump {
  param($repo, [string[]]$bumpArgs)
  $quotedArgs = @(foreach ($one in $bumpArgs) { if (($one -eq '') -or ($one -match '\s')) { '"' + $one + '"' } else { $one } })
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = Join-Path $PSHOME 'powershell.exe'
  $info.Arguments = (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', ('"' + (Join-Path $repo 'tools\version_bump.ps1') + '"')) + $quotedArgs) -join ' '
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.WorkingDirectory = $Work
  $proc = [Diagnostics.Process]::Start($info)
  $errTask = $proc.StandardError.ReadToEndAsync()
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  $proc.WaitForExit()
  $res = @{ Code = $proc.ExitCode; Out = ("$($outTask.Result)" + "$($errTask.Result)").Trim() }
  $proc.Dispose()
  return $res
}

try {
  "== the files"
  $tree = Get-Tree $VersionScript
  $loose = @($tree.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check "setup\00_version.ps1: only functions, no top-level code, no param of its own ($($VersionFunctions.Count) functions)" (($loose.Count -eq 0) -and (-not $tree.ParamBlock) -and ($VersionFunctions.Count -ge 6))
  $noParam = @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | Where-Object { $_.Parameters -or (-not $_.Body.ParamBlock) } | ForEach-Object { $_.Name })
  Check "every function declares its parameters with param()$(if ($noParam) { ': ' + ($noParam -join ', ') })" ($noParam.Count -eq 0)
  Check 'the functions of the quiz are there: Read-L2Version, Compare-L2Version, Get-L2NextVersion, Get-L2VersionAt' (-not (@('Read-L2Version', 'Compare-L2Version', 'Get-L2NextVersion', 'Get-L2VersionAt') | Where-Object { $VersionFunctions -notcontains $_ }))
  Check 'setup\00_version.ps1, tools\version_bump.ps1 and .github\workflows\version.yml: ASCII only' ((Test-Ascii $VersionScript) -and (Test-Ascii $BumpScript) -and (Test-Ascii $ActionFile))
  $bumpTree = Get-Tree $BumpScript
  $bumpParams = @($bumpTree.ParamBlock.Parameters | ForEach-Object { $_.Name.VariablePath.UserPath })
  Check "tools\version_bump.ps1 parses, takes exactly -Before -Pushed -Remote -Branch -Push -NoFetch -Tries -Today -Name -Email (got: $($bumpParams -join ', '))" ((($bumpParams | Sort-Object) -join ',') -eq 'Before,Branch,Email,Name,NoFetch,Push,Pushed,Remote,Today,Tries')
  Set-Item function:Get-NameClashes (Get-Body (Join-Path $Root 'tools\setup_test\UpdateWizardTest.ps1') 'Get-NameClashes')
  $clashes = @(Get-NameClashes @($BumpScript, $VersionScript))
  Check "version_bump.ps1 + 00_version.ps1 (dot-sourced): no name with two spellings$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  $others = @(Get-ChildItem -LiteralPath (Join-Path $Root 'setup') -Filter '*.ps1' -File | Where-Object { $_.Name -ne '00_version.ps1' })
  $taken = @($others | ForEach-Object { (Get-Tree $_.FullName).FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true) | ForEach-Object { $_.Name } })
  $twice = @($VersionFunctions | Where-Object { $taken -contains $_ })
  Check "no function of 00_version.ps1 has the name of a function of another setup\*.ps1 ($($others.Count) files)$(if ($twice) { ': ' + ($twice -join ', ') })" ($twice.Count -eq 0)

  "== Read-L2Version"
  $arabic = -join ([char[]]@(0x0662, 0x0660, 0x0662, 0x0666)) + '.12.04'
  # text -> the number it is (Text|N), or '' - not a number.
  $readCases = @(
    @('2026.12.04', '2026.12.04|1'), @('2026.12.04.2', '2026.12.04.2|2'), @('2026.12.04.10', '2026.12.04.10|10'), @('2026.12.04.999', '2026.12.04.999|999'),
    @('2026.12.04.1', '2026.12.04|1'), @(([string][char]0xFEFF + '2026.12.04'), '2026.12.04|1'), @("  2026.12.04.3`t ", '2026.12.04.3|3'),
    @("2026.12.04`r`n", '2026.12.04|1'), @("2026.12.04`n", '2026.12.04|1'), @("2026.12.04.5`r`n2027.01.01`r`n", '2026.12.04.5|5'), @("2026.12.04`nnot a number", '2026.12.04|1'),
    @(([string][char]0xFEFF + "2026.12.04.7`r`n"), '2026.12.04.7|7'), @('2028.02.29', '2028.02.29|1'), @('2026.01.31', '2026.01.31|1'),
    @('2026.12.04.0', ''), @('2026.12.04.01', ''), @('2026.12.04.1000', ''), @('2026.13.01', ''), @('2026.02.30', ''), @('2026.02.29', ''), @('2026.04.31', ''),
    @('2026.00.10', ''), @('2026.12.00', ''), @('0000.01.01', ''), @('2026-12-04', ''), @('', ''), @('   ', ''), @('hello', ''), @('2026.12.04.', ''),
    @('26.12.04', ''), @('v2026.12.04', ''), @('2026.12.4', ''), @("not a number`r`n2026.12.04", ''), @($arabic, ''), @('2026.12.04 .2', ''), @('2026.12.04.2a', '')
  )
  function Test-ReadCases {
    $wrong = @()
    foreach ($case in $readCases) {
      $got = Read-L2Version $case[0]
      $seen = ''
      if ($got.Valid) { $seen = "$($got.Text)|$($got.N)" }
      if ($seen -ne $case[1]) { $wrong += "'$($case[0])' -> '$seen'" }
    }
    $nullRead = Read-L2Version $null
    if ($nullRead.Valid -or ($nullRead.Text -ne '')) { $wrong += '$null' }
    $lines = Read-L2Version @('2026.12.04.4', 'junk')
    if ((-not $lines.Valid) -or ($lines.Text -ne '2026.12.04.4')) { $wrong += 'the lines of a file' }
    if ((Read-L2Version @()).Valid) { $wrong += 'no lines' }
    return $wrong
  }
  $wrongRead = @(Test-ReadCases)
  Check "good: no suffix, .2, .10, .999; .1 = no suffix; BOM, spaces, CRLF / LF, the second line ignored; bad: .0, .01, .1000, month 13, Feb 30, dashes, empty, `$null, text, not ASCII digits ($($readCases.Count + 3) cases)$(if ($wrongRead) { ': ' + ($wrongRead -join '; ') })" ($wrongRead.Count -eq 0)
  $parts = Read-L2Version '2027.03.09.12'
  Check 'the parts: Year 2027, Month 3, Day 9, N 12 (integers)' (($parts.Year -eq 2027) -and ($parts.Month -eq 3) -and ($parts.Day -eq 9) -and ($parts.N -eq 12) -and ($parts.N -is [int]))
  $thrown = @(foreach ($odd in @(@(1, 2), (New-Object object), 12345, [char]0xFEFF, "`r`n`r`n")) { try { $null = Read-L2Version $odd } catch { "$odd" } })
  Check 'never throws (a number, an object, a lone BOM, empty lines)' ($thrown.Count -eq 0)
  $readSpoils = @(
    @('a day that does not exist', '-gt [DateTime]::DaysInMonth($year, $month))', '-gt 31)'),
    @('month 13', '($month -gt 12)', '($month -gt 13)'),
    @('.0 and .01 read', '(?:\.([1-9][0-9]{0,2}))?$', '(?:\.([0-9]{1,3}))?$'),
    @('.1000 read', '(?:\.([1-9][0-9]{0,2}))?$', '(?:\.([1-9][0-9]{0,3}))?$'),
    @('the BOM not cut', '.Trim().TrimStart([char]0xFEFF).Trim()', '.Trim()'),
    @('LF alone not a line end', '-split "`r`n|`n|`r", 2)', '-split "`r`n", 2)'),
    @('.1 kept in the text', 'Text = (Format-L2Version $year $month $dayOfMonth $suffix)', 'Text = $line'),
    @('any digits (\d)', "'^([0-9]{4})", "'^(\d{4})")
  )
  foreach ($spoil in $readSpoils) {
    $outcome = Use-Spoiled 'Read-L2Version' $spoil[1] $spoil[2] { @(Test-ReadCases) }
    Check "spoil caught ($($spoil[0]))" ((Test-Caught $outcome) -and (@($outcome).Count -gt 0))
  }
  $outcome = Use-Spoiled 'Format-L2Version' 'if ($N -gt 1)' 'if ($N -ge 1)' { @(Test-ReadCases) }
  Check 'spoil caught (Format-L2Version writes .1)' ((Test-Caught $outcome) -and (@($outcome).Count -gt 0))

  "== Compare-L2Version"
  # a, b, the answer (a against b)
  $compareCases = @(
    @('2026.12.04.10', '2026.12.04.9', 1), @('2026.12.04', '2026.12.04.2', -1), @('2026.12.04.1', '2026.12.04', 0), @('2026.12.04.3', '2026.12.04.3', 0),
    @('2027.01.01', '2026.12.31.999', 1), @('2026.11.30.5', '2026.12.01', -1), @('2026.12.05', '2026.12.04.999', 1), @('2026.12.04.100', '2026.12.04.99', 1),
    @('2026.02.01', '2026.10.01', -1), @('2026.12.09', '2026.12.10', -1), @('not a number', '2026.12.04', -1), @('2026.12.04', '', 1), @('junk', 'other junk', 0)
  )
  function Test-CompareCases {
    $wrong = @()
    foreach ($case in $compareCases) {
      $first = Read-L2Version $case[0]
      $second = Read-L2Version $case[1]
      $there = Compare-L2Version $first $second
      $back = Compare-L2Version $second $first
      if (($there -ne $case[2]) -or ($back -ne (-$case[2]))) { $wrong += "$($case[0]) ? $($case[1]) -> $there / $back" }
    }
    $some = Read-L2Version '2026.12.04'
    if (((Compare-L2Version $null $some) -ne -1) -or ((Compare-L2Version $some $null) -ne 1) -or ((Compare-L2Version $null $null) -ne 0)) { $wrong += '$null' }
    return $wrong
  }
  $wrongCompare = @(Test-CompareCases)
  Check "by integers: .10 > .9, no suffix < .2, .1 = no suffix, year / month / day, equal, not a number and `$null below every number - both ways ($($compareCases.Count + 1) cases)$(if ($wrongCompare) { ': ' + ($wrongCompare -join '; ') })" ($wrongCompare.Count -eq 0)
  $compareSpoils = @(
    @('compared as strings', "foreach (`$key in 'Year', 'Month', 'Day', 'N') {", "if (`$true) { return [Math]::Sign([string]::CompareOrdinal(`$A.Text, `$B.Text)) }`r`n  foreach (`$key in 'Year', 'Month', 'Day', 'N') {"),
    @('N left out', "'Year', 'Month', 'Day', 'N'", "'Year', 'Month', 'Day'"),
    @('not a number above a number', 'if (-not $aValid) { return -1 }', 'if (-not $aValid) { return 1 }')
  )
  foreach ($spoil in $compareSpoils) {
    $outcome = Use-Spoiled 'Compare-L2Version' $spoil[1] $spoil[2] { @(Test-CompareCases) }
    Check "spoil caught ($($spoil[0]))" ((Test-Caught $outcome) -and (@($outcome).Count -gt 0))
  }

  "== Get-L2NextVersion"
  # the base ('' - none), today, the answer
  $nextCases = @(
    @('', '2026-12-04', '2026.12.04'), @('not a number', '2026-12-04', '2026.12.04'), @('2026.12.03.5', '2026-12-04', '2026.12.04'),
    @('2026.12.04', '2026-12-04', '2026.12.04.2'), @('2026.12.04.1', '2026-12-04', '2026.12.04.2'), @('2026.12.04.3', '2026-12-04', '2026.12.04.4'),
    @('2026.12.04.9', '2026-12-04', '2026.12.04.10'), @('2026.12.05', '2026-12-04', '2026.12.05.2'), @('2026.12.31.2', '2026-12-04', '2026.12.31.3'),
    @('2026.11.30.4', '2026-12-01', '2026.12.01'), @('2026.12.31.2', '2027-01-01', '2027.01.01'), @('2026.12.04', '2026-12-04 23:59:59', '2026.12.04.2'),
    @('2026.12.04.7', '2026-12-05 00:00:01', '2026.12.05')
  )
  function Test-NextCases {
    $wrong = @()
    foreach ($case in $nextCases) {
      $current = $null
      if ($case[0] -ne '') { $current = Read-L2Version $case[0] }
      $got = Get-L2NextVersion $current ([datetime]$case[1])
      if ($got -ne $case[2]) { $wrong += "$($case[0]) on $($case[1]) -> $got" }
    }
    return $wrong
  }
  $wrongNext = @(Test-NextCases)
  Check "no base, yesterday, today, today .3, .9 -> .10, the clock behind (tomorrow), a new month, a new year, the time of day ($($nextCases.Count) cases)$(if ($wrongNext) { ': ' + ($wrongNext -join '; ') })" ($wrongNext.Count -eq 0)
  $written = @()
  $walk = Read-L2Version '2026.11.29'
  foreach ($step in 1..40) {
    $at = ([datetime]'2026-11-29').AddDays([Math]::Floor($step / 4))
    $nextText = Get-L2NextVersion $walk $at
    $written += $nextText
    $walk = Read-L2Version $nextText
  }
  $badWalk = @($written | Where-Object { ($_ -match '\.1$') -or (-not (Read-L2Version $_).Valid) })
  $rising = $true
  foreach ($i in 1..($written.Count - 1)) { if ((Compare-L2Version (Read-L2Version $written[$i]) (Read-L2Version $written[$i - 1])) -ne 1) { $rising = $false } }
  Check "40 bumps over 10 days: every number good, none ends with .1, each above the one before (last $($written[-1]))" (($badWalk.Count -eq 0) -and $rising)
  $said = ''
  try { $null = Get-L2NextVersion (Read-L2Version '2026.12.04.999') ([datetime]'2026-12-04') } catch { $said = "$($_.Exception.Message)" }
  Check '.999 on the same day: refused (no .1000)' ($said -match 'No number after 2026\.12\.04\.999')
  $nextSpoils = @(
    @('the same day gets today without a suffix', 'if ($date -gt $baseDate) { return $fresh }', 'if ($date -ge $baseDate) { return $fresh }'),
    @('the clock behind gets today', 'if ($date -gt $baseDate) { return $fresh }', 'if ($date -ne $baseDate) { return $fresh }'),
    @('N not raised', '$next = [int]$Current.N + 1', '$next = [int]$Current.N'),
    @('a bad base read as a base', 'if (($null -eq $Current) -or ($Current.Valid -ne $true)) { return $fresh }', 'if ($null -eq $Current) { return $fresh }'),
    @('the time of day kept', '$date = $Today.Date', '$date = $Today')
  )
  foreach ($spoil in $nextSpoils) {
    $outcome = Use-Spoiled 'Get-L2NextVersion' $spoil[1] $spoil[2] { try { @(Test-NextCases) } catch { 'threw' } }
    Check "spoil caught ($($spoil[0]))" ((Test-Caught $outcome) -and (@($outcome).Count -gt 0))
  }
  $outcome = Use-Spoiled 'Format-L2Version' 'if ($N -gt 1)' 'if ($N -ge 1)' { @(Test-NextCases) }
  Check 'spoil caught (Format-L2Version writes .1: no base -> 2026.12.04.1)' ((Test-Caught $outcome) -and (@($outcome).Count -gt 0))

  "== Get-L2VersionAt (temporary git repositories)"
  $gitRoot = Join-Path $Work 'git'
  $bare = Join-Path $gitRoot 'origin.git'
  $seed = Join-Path $gitRoot 'seed'
  New-Item -ItemType Directory -Force -Path $gitRoot | Out-Null
  $null = Get-Git $null @('init', '-q', '--bare', $bare)
  $null = Get-Git $null @('init', '-q', $seed)
  $null = Get-Git $seed @('symbolic-ref', 'HEAD', 'refs/heads/dev')
  [IO.File]::WriteAllText((Join-Path $seed 'README.txt'), "dev`r`n", $Ascii)
  Save-TestCommit $seed 'dev without VERSION'
  $null = Get-Git $seed @('remote', 'add', 'origin', $bare)
  $null = Get-Git $seed @('push', '-q', 'origin', 'dev')
  # A clone at dev with the two scripts of the project in it (not committed: .git\info\exclude).
  function New-Clone {
    param($name)
    $dir = Join-Path $gitRoot $name
    $null = Get-Git $null @('clone', '-q', '-b', 'dev', $bare, $dir)
    New-Item -ItemType Directory -Force -Path (Join-Path $dir 'setup'), (Join-Path $dir 'tools') | Out-Null
    Copy-Item -LiteralPath $VersionScript -Destination (Join-Path $dir 'setup\00_version.ps1')
    Copy-Item -LiteralPath $BumpScript -Destination (Join-Path $dir 'tools\version_bump.ps1')
    [IO.File]::AppendAllText((Join-Path $dir '.git\info\exclude'), "`r`n/setup/`r`n/tools/`r`n", $Ascii)
    return $dir
  }
  $c1 = New-Clone 'c1'
  $plain = Join-Path $gitRoot 'plain'
  New-Item -ItemType Directory -Force -Path $plain | Out-Null
  $diskBad = Join-Path $gitRoot 'disk_bad'
  New-Item -ItemType Directory -Force -Path $diskBad | Out-Null
  Write-Version $diskBad "2026-12-04`r`n"
  $diskBom = Join-Path $gitRoot 'disk_bom'
  New-Item -ItemType Directory -Force -Path $diskBom | Out-Null
  [IO.File]::WriteAllText((Join-Path $diskBom 'VERSION'), "2026.12.04.3`r`n", (New-Object Text.UTF8Encoding($true)))
  $seedBad = Join-Path $gitRoot 'seed_bad'
  $null = Get-Git $null @('clone', '-q', '-b', 'dev', $bare, $seedBad)
  $null = Get-Git $seedBad @('checkout', '-q', '-b', 'badbr')
  Write-Version $seedBad "version two`r`n"
  Save-TestCommit $seedBad 'a VERSION that is not a number'
  $null = Get-Git $seedBad @('push', '-q', 'origin', 'badbr')
  $null = Get-Git $c1 @('fetch', '-q', 'origin')
  # where, revision, the state, the number ('' - none)
  $atCases = @(
    @($c1, 'origin/dev', 'missing', ''), @($c1, 'HEAD', 'missing', ''), @($c1, 'nosuch', 'unknown', ''), @($c1, '', 'missing', ''),
    @($c1, 'origin/badbr', 'bad', ''), @($plain, 'HEAD', 'unknown', ''), @((Join-Path $gitRoot 'nofolder'), 'HEAD', 'unknown', ''),
    @($diskBad, '', 'bad', ''), @($diskBom, '', 'present', '2026.12.04.3'), @((Join-Path $gitRoot 'nofolder'), '', 'missing', '')
  )
  function Test-AtCases {
    param($cases)
    $wrong = @()
    foreach ($case in $cases) {
      $rev = $null
      if ($case[1] -ne '') { $rev = $case[1] }
      $got = Get-L2VersionAt $case[0] $rev
      $text = ''
      if ($got.State -eq 'present') { $text = $got.Version.Text }
      if (($got.State -ne $case[2]) -or ($text -ne $case[3])) { $wrong += "$(Split-Path -Leaf $case[0]) '$($case[1])' -> $($got.State) '$text'" }
    }
    return $wrong
  }
  $wrongAt = @(Test-AtCases $atCases)
  Check "missing (a commit without VERSION, no file on disk), unknown (no such revision, not a repository, no folder), bad (a commit and a file that are not a number), present (a file with a BOM) ($($atCases.Count) cases)$(if ($wrongAt) { ': ' + ($wrongAt -join '; ') })" ($wrongAt.Count -eq 0)
  $atSpoils = @(
    @('no such revision read as missing', 'if ($commit.Code -ne 0) { return $unknown }', 'if ($false) { return $unknown }'),
    @('a commit without VERSION read as unknown', "if (`$there.Code -ne 0) { return @{ State = 'missing'; Version = `$null } }", 'if ($there.Code -ne 0) { return $unknown }'),
    @('a file that is not a number read as present', 'if ($read.Valid) {', 'if ($true) {'),
    @('no file on disk read as unknown', "if (-not [IO.File]::Exists(`$file)) { return @{ State = 'missing'; Version = `$null } }", 'if (-not [IO.File]::Exists($file)) { return $unknown }')
  )
  foreach ($spoil in $atSpoils) {
    $outcome = Use-Spoiled 'Get-L2VersionAt' $spoil[1] $spoil[2] { @(Test-AtCases $atCases) }
    Check "spoil caught ($($spoil[0]))" ((Test-Caught $outcome) -and (@($outcome).Count -gt 0))
  }

  "== tools\version_bump.ps1 (real runs on the clone c1; dev of the bare origin moves only by the bump)"
  $bumpText = Read-Crlf $BumpScript
  $forbidden = @(@('--force', '--force'), @(' -f ', "' -f '"), @('+refs', '+refs'), @('checkout', 'checkout'), @('reset', 'reset'), @("'add'", "'add'"))
  $found = @($forbidden | Where-Object { $bumpText.IndexOf($_[0], [StringComparison]::OrdinalIgnoreCase) -ge 0 } | ForEach-Object { $_[1] })
  Check "(l) the text: no --force, ' -f ', +refs, checkout, reset, 'add' - no force, the working tree not touched$(if ($found) { ': found ' + ($found -join ', ') })" ($found.Count -eq 0)
  Check '(l) the push: the commit to refs/heads/<Branch> without +; the temporary index set and given back in finally; today by UTC' (($bumpText.Contains("@('push', '--quiet', `$Remote, `"`$(`$commitSha):refs/heads/`$Branch`")")) -and ($bumpText -match "finally \{\r\n\s+\[Environment\]::SetEnvironmentVariable\('GIT_INDEX_FILE', \`$oldIndex\)") -and ($bumpText.Contains('[datetime]::UtcNow.Date')))

  $Zeros = '0' * 40
  $who = @('-Name', 'L2 Bump Test', '-Email', 'bump@example.invalid')
  $whoText = 'L2 Bump Test|bump@example.invalid'
  $botText = 'github-actions[bot]|41898282+github-actions[bot]@users.noreply.github.com'
  $tempDir = [IO.Path]::GetTempPath()
  $leftBefore = @(Get-ChildItem -LiteralPath $tempDir -Filter 'l2version_bump_*' -File -ErrorAction SilentlyContinue | ForEach-Object { $_.Name })
  # Fetching a commit by its id works on GitHub; the bare origin allows it the same way.
  $null = Get-Git $bare @('config', 'uploadpack.allowReachableSHA1InWant', 'true')
  # The server hook: a flag file in the bare repository rejects a push (reject_once - one push, the flag removed; reject_all - every push).
  [IO.File]::WriteAllText((Join-Path $bare 'hooks\pre-receive'), "#!/bin/sh`n# VersionTest: reject a push while a flag file is there`nif [ -f reject_all ]; then echo 'rejected by the test hook' >&2; exit 1; fi`nif [ -f reject_once ]; then rm reject_once; echo 'rejected by the test hook (once)' >&2; exit 1; fi`nexit 0`n", $Ascii)
  function Get-DevTip { return (Get-Git $bare @('rev-parse', 'refs/heads/dev')) }
  # A push into dev by a person: seed takes dev, writes VERSION ($null - untouched, '' - deleted, else the text), changes README.txt.
  function Push-Dev {
    param($message, $versionText)
    $null = Get-Git $seed @('fetch', '-q', 'origin')
    $null = Get-Git $seed @('merge', '-q', '--ff-only', 'origin/dev')
    if ($null -ne $versionText) {
      if ($versionText -eq '') { [IO.File]::Delete((Join-Path $seed 'VERSION')) } else { Write-Version $seed $versionText }
    }
    [IO.File]::AppendAllText((Join-Path $seed 'README.txt'), "$message`r`n", $Ascii)
    Save-TestCommit $seed $message
    $null = Get-Git $seed @('push', '-q', 'origin', 'dev')
    return (Get-Git $seed @('rev-parse', 'HEAD'))
  }
  # The clone as it is: its index, HEAD, README.txt and VERSION (none - not there).
  function Get-CloneState {
    param($repo)
    return "$(Get-FileStamp (Join-Path $repo '.git\index'))|$(Get-Git $repo @('rev-parse', 'HEAD'))|$(Get-FileStamp (Join-Path $repo 'README.txt'))|$(Get-FileStamp (Join-Path $repo 'VERSION'))"
  }
  # The tip of dev is the bump of $parentSha to $number: one parent, the subject, only VERSION changed, the blob "<number>\n", the author.
  function Test-Bumped {
    param($parentSha, $number, $author)
    $wrong = @()
    $tip = Get-DevTip
    $ids = @((Get-Git $bare @('rev-list', '--parents', '-n', '1', $tip)) -split ' ')
    if (($ids.Count -ne 2) -or ($ids[1] -ne $parentSha)) { $wrong += "parents: $($ids -join ' ')" }
    $subject = Get-Git $bare @('log', '-1', '--format=%s', $tip)
    if ($subject -cne "version: $number") { $wrong += "subject '$subject'" }
    if ($ids.Count -eq 2) {
      $changed = Get-Git $bare @('diff-tree', '-r', '--name-only', $ids[1], $tip)
      if ($changed -cne 'VERSION') { $wrong += "changed: $($changed -replace "`r?`n", ', ')" }
    }
    $blob = Invoke-L2VersionGit $bare @('cat-file', 'blob', "$($tip):VERSION")
    if (($blob.Code -ne 0) -or ($blob.Out -cne "$number`n")) { $wrong += "blob '$(($blob.Out -replace "`r", '\r') -replace "`n", '\n')'" }
    $people = Get-Git $bare @('log', '-1', '--format=%an|%ae|%cn|%ce', $tip)
    if ($people -cne "$author|$author") { $wrong += "author / committer '$people'" }
    return $wrong
  }
  function Show-Run { param($run, $wrong) $said = ''; if ($wrong) { $said = ': ' + ($wrong -join '; ') }; if (($run.Code -ne 0) -or $wrong) { $said += " [exit $($run.Code): $($run.Out -replace "`r?`n", ' / ')]" }; return $said }
  $cloneStart = Get-CloneState $c1

  # (a) dev without VERSION.
  $d0 = Get-DevTip
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-04', '-Before', $Zeros, '-Pushed', $d0, '-Push') + $who)
  $wrong = @(Test-Bumped $d0 '2026.12.04' $whoText)
  Check "(a) dev without VERSION, -Push: dev gets 'version: 2026.12.04' - parent the old tip, only VERSION, the blob '2026.12.04\n' (LF), the author and committer given$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'VERSION: none -> 2026\.12\.04 \(dev: none; before the push: none given\) - pushed [0-9a-f]{8}'))
  Check "(k) -Before 40 zeros: none, it does not matter (before the push: none given)" ($run.Out -match 'before the push: none given\)')
  Check "(a) the clone not touched: VERSION did not appear, its index, HEAD and README.txt the same" (((Get-CloneState $c1) -eq $cloneStart) -and (-not [IO.File]::Exists((Join-Path $c1 'VERSION'))))

  # (b) the same day, one more push.
  $b1 = Get-DevTip
  $p1 = Push-Dev 'work 1 of 2026-12-04' $null
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-04', '-Before', $b1, '-Pushed', $p1, '-Push') + $who)
  $wrong = @(Test-Bumped $p1 '2026.12.04.2' $whoText)
  Check "(b) the same day, one more push: 2026.12.04.2 on top of it$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'VERSION: 2026\.12\.04 -> 2026\.12\.04\.2 \(dev: 2026\.12\.04; before the push: 2026\.12\.04\)'))

  # (c) the next day; -Before a commit nobody has; the default author.
  $p2 = Push-Dev 'work of 2026-12-05' $null
  $unknownSha = 'deadbeef' * 5
  $run = Invoke-Bump $c1 @('-Today', '2026-12-05', '-Before', $unknownSha, '-Pushed', $p2, '-Push')
  $wrong = @(Test-Bumped $p2 '2026.12.05' $botText)
  Check "(c) the next day: 2026.12.05; the author by default github-actions[bot]$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'VERSION: 2026\.12\.04\.2 -> 2026\.12\.05 \(dev: 2026\.12\.04\.2; before the push: not looked at\)'))
  Check "(k) -Before an unknown commit: 'not looked at', the number from dev" ($run.Out -match "VERSION before the push: not looked at \($unknownSha is not here")

  # (d) a merged branch with an older number: the number before the push is above dev.
  $b3 = Get-DevTip
  $p3 = Push-Dev 'merge of a branch with an old number' "2026.12.03`r`n"
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-05', '-Before', $b3, '-Pushed', $p3, '-Push') + $who)
  $wrong = @(Test-Bumped $p3 '2026.12.05.2' $whoText)
  Check "(d) dev 2026.12.03 (an old branch merged), before the push 2026.12.05: the next after it - 2026.12.05.2$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'VERSION: 2026\.12\.05 -> 2026\.12\.05\.2 \(dev: 2026\.12\.03; before the push: 2026\.12\.05\)'))

  # (f) dev not a number, nothing before the push to go on from.
  $b4 = Get-DevTip
  $p4 = Push-Dev 'VERSION broken by hand' "not a number`r`n"
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-05', '-Pushed', $p4, '-Push') + $who)
  Check "(f) dev not a number, no -Before: exit 1, 'fix it by hand', dev did not move$(Show-Run $run @())" (($run.Code -eq 1) -and ($run.Out -match "VERSION of origin/dev is not a version \('not a number'\) and there is no number before the push to go on from - fix it by hand") -and ((Get-DevTip) -eq $p4))
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-05', '-Before', $Zeros, '-Pushed', $p4, '-Push') + $who)
  Check '(f) the same with -Before 40 zeros: exit 1, dev did not move' (($run.Code -eq 1) -and ($run.Out -match 'fix it by hand') -and ((Get-DevTip) -eq $p4))

  # (e) dev not a number, the number before the push there - mended.
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-05', '-Before', $b4, '-Pushed', $p4, '-Push') + $who)
  $wrong = @(Test-Bumped $p4 '2026.12.05.3' $whoText)
  Check "(e) dev not a number, before the push 2026.12.05.2: mended to 2026.12.05.3$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match "VERSION: 2026\.12\.05\.2 -> 2026\.12\.05\.3 \(dev: bad \('not a number'\); before the push: 2026\.12\.05\.2\)"))

  # (g) the pushed commit is already under a bump commit (the action of a later push made it).
  $tip = Get-DevTip
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-05', '-Before', $b4, '-Pushed', $p4, '-Push') + $who)
  Check "(g) -Pushed under the bump commit of dev: 'Nothing to do', exit 0, dev did not move$(Show-Run $run @())" (($run.Code -eq 0) -and ($run.Out -match "Nothing to do: $p4 is already under the bump $tip") -and ((Get-DevTip) -eq $tip))
  $run = Invoke-Bump $c1 @('-Today', '2026-12-05', '-Before', $b4, '-Pushed', $p4)
  Check "(g) the same as a dry run: 'Nothing to do'" (($run.Code -eq 0) -and ($run.Out -match 'Nothing to do'))
  # (m) the pushed commit is the bump commit itself: the push of the action, made with a deploy key, starts the action again (ADR-0102).
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-06', '-Before', $p4, '-Pushed', $tip, '-Push') + $who)
  Check "(m) -Pushed is the tip of dev and a bump commit itself, the next day: 'Nothing to do', exit 0, dev did not move$(Show-Run $run @())" (($run.Code -eq 0) -and ($run.Out -match "Nothing to do: $tip is a bump commit itself") -and ((Get-DevTip) -eq $tip))
  $run = Invoke-Bump $c1 @('-Today', '2026-12-06', '-Pushed', $tip)
  Check "(m) the same as a dry run: 'Nothing to do', no number printed" (($run.Code -eq 0) -and ($run.Out -match 'is a bump commit itself') -and ($run.Out -notmatch 'Next VERSION'))
  # A commit that only looks like a bump (the subject "version: ", but README.txt changed too) is no bump - counted on top of it.
  $p5 = Push-Dev 'version: 2026.12.06' "2026.12.06`r`n"
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-06', '-Before', $tip, '-Pushed', $tip, '-Push') + $who)
  $wrong = @(Test-Bumped $p5 '2026.12.06.2' $whoText)
  Check "(g) dev is a commit 'version: ...' that changes README.txt too, -Pushed under it: not a bump - 2026.12.06.2 on top$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'VERSION: 2026\.12\.06 -> 2026\.12\.06\.2'))

  # (h) a rejected push: the server hook rejects the first one.
  $b6 = Get-DevTip
  $p6 = Push-Dev 'work of 2026-12-07' $null
  [IO.File]::WriteAllText((Join-Path $bare 'reject_once'), "x`n", $Ascii)
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-07', '-Before', $b6, '-Pushed', $p6, '-Push') + $who)
  $wrong = @(Test-Bumped $p6 '2026.12.07' $whoText)
  Check "(h) the first push rejected by pre-receive: 'rejected (dev moved on?) - try 1 of 5', pushed by the second, 2026.12.07$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'rejected \(dev moved on\?\) - try 1 of 5') -and ($run.Out -notmatch 'try 2 of') -and ($run.Out -match 'VERSION: 2026\.12\.06\.2 -> 2026\.12\.07') -and (-not [IO.File]::Exists((Join-Path $bare 'reject_once'))))
  $p7 = Push-Dev 'work 2 of 2026-12-07' $null
  [IO.File]::WriteAllText((Join-Path $bare 'reject_all'), "x`n", $Ascii)
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-07', '-Pushed', $p7, '-Push', '-Tries', '2') + $who)
  [IO.File]::Delete((Join-Path $bare 'reject_all'))
  Check "(h) every push rejected, -Tries 2: exit 1, tries 1 and 2, dev did not move$(Show-Run $run @())" (($run.Code -eq 1) -and ($run.Out -match 'try 1 of 2') -and ($run.Out -match 'try 2 of 2') -and ($run.Out -match 'Every push was rejected \(2 tries\)') -and ((Get-DevTip) -eq $p7))

  # (i) a dry run.
  $tip = Get-DevTip
  $stateNow = Get-CloneState $c1
  $objectsNow = Get-Git $c1 @('count-objects', '-v')
  $run = Invoke-Bump $c1 @('-Today', '2026-12-07', '-Pushed', $p7)
  Check "(i) a dry run: prints 'Next VERSION: 2026.12.07.2 (dev: 2026.12.07, ...)', exit 0; dev did not move, no new objects, the clone not touched$(Show-Run $run @())" (($run.Code -eq 0) -and ($run.Out -match 'Next VERSION: 2026\.12\.07\.2 \(dev: 2026\.12\.07, before the push: none given\)') -and ((Get-DevTip) -eq $tip) -and ((Get-Git $c1 @('count-objects', '-v')) -eq $objectsNow) -and ((Get-CloneState $c1) -eq $stateNow))
  $run = Invoke-Bump $c1 @('-Today', '2026-12-07', '-NoFetch')
  Check '(i) a dry run with -NoFetch: the same number from the local origin/dev' (($run.Code -eq 0) -and ($run.Out -match 'Next VERSION: 2026\.12\.07\.2') -and ((Get-DevTip) -eq $tip))
  # (k) -Before a commit that is on the origin only (a branch the clone has not fetched): fetched by its id.
  $side = Join-Path $gitRoot 'side'
  $null = Get-Git $null @('clone', '-q', '-b', 'dev', $bare, $side)
  Write-Version $side "2026.12.09`r`n"
  Save-TestCommit $side 'VERSION 2026.12.09 on a side branch'
  $null = Get-Git $side @('push', '-q', 'origin', 'HEAD:refs/heads/side')
  $sideSha = Get-Git $side @('rev-parse', 'HEAD')
  $notHere = (Invoke-L2VersionGit $c1 @('cat-file', '-e', "$($sideSha)^{commit}")).Code -ne 0
  $run = Invoke-Bump $c1 @('-Today', '2026-12-07', '-Before', $sideSha, '-Pushed', $p7)
  Check "(k) -Before not in the clone yet: fetched by its id and counted - 2026.12.09.2$(Show-Run $run @())" ($notHere -and ($run.Code -eq 0) -and ($run.Out -match 'Next VERSION: 2026\.12\.09\.2 \(dev: 2026\.12\.07, before the push: 2026\.12\.09\)'))
  $run = Invoke-Bump $c1 @('-Today', '2026-12-07', '-Before', $unknownSha, '-Pushed', $p7)
  Check '(k) a dry run with -Before an unknown commit: not looked at, the number from dev' (($run.Code -eq 0) -and ($run.Out -match 'not looked at') -and ($run.Out -match 'Next VERSION: 2026\.12\.07\.2 \(dev: 2026\.12\.07, before the push: not looked at\)'))

  # dev without VERSION after a number: the number before the push goes on.
  $b8 = Get-DevTip
  $p8 = Push-Dev 'VERSION deleted' ''
  $run = Invoke-Bump $c1 (@('-Today', '2026-12-07', '-Before', $b8, '-Pushed', $p8, '-Push') + $who)
  $wrong = @(Test-Bumped $p8 '2026.12.07.2' $whoText)
  Check "dev without VERSION, before the push 2026.12.07: 2026.12.07.2$(Show-Run $run $wrong)" (($run.Code -eq 0) -and ($wrong.Count -eq 0) -and ($run.Out -match 'VERSION: 2026\.12\.07 -> 2026\.12\.07\.2 \(dev: none; before the push: 2026\.12\.07\)'))
  $tip = Get-DevTip
  $run = Invoke-Bump $c1 @('-Today', '2026-12-08', '-Remote', 'nosuch', '-Push')
  Check "a failed fetch (no remote nosuch): exit 1, nothing pushed" (($run.Code -eq 1) -and ($run.Out -match 'git fetch nosuch dev failed') -and ((Get-DevTip) -eq $tip))
  $run = Invoke-Bump $c1 @('-Today', '2026-13-01', '-Push')
  Check "-Today not a date (2026-13-01): exit 1, nothing pushed" (($run.Code -eq 1) -and ($run.Out -match 'is not a date') -and ((Get-DevTip) -eq $tip))
  # A spoiled bump without the temporary index (GIT_INDEX_FILE not set): the index of its clone changes - the check of the clone catches it.
  $c9 = New-Clone 'c9'
  $noIndexText = Edit-Spoil $bumpText "[Environment]::SetEnvironmentVariable('GIT_INDEX_FILE', `$indexFile)" '$null = 0'
  $caughtIndex = $false
  if ($null -ne $noIndexText) {
    [IO.File]::WriteAllText((Join-Path $c9 'tools\version_bump.ps1'), $noIndexText, $Ascii)
    $c9Start = Get-CloneState $c9
    # A commit of work first: on the tip that is a bump commit the script has nothing to do (m).
    $tip = Push-Dev 'work of 2026-12-08' $null
    $run = Invoke-Bump $c9 (@('-Today', '2026-12-08', '-Pushed', $tip, '-Push') + $who)
    $caughtIndex = ($run.Code -eq 0) -and ((Get-CloneState $c9) -ne $c9Start)
  }
  Check '  spoil caught (the bump without the temporary index changes the index of the clone)' $caughtIndex
  # A spoiled bump without the check (m): run on its own bump commit it bumps again - dev moves (on GitHub: a run after every run).
  $c10 = New-Clone 'c10'
  $noOwnText = Edit-Spoil $bumpText '($pushedSha -eq $headSha) -and (Test-BumpCommit $headSha)' '$false'
  $caughtOwn = $false
  if ($null -ne $noOwnText) {
    [IO.File]::WriteAllText((Join-Path $c10 'tools\version_bump.ps1'), $noOwnText, $Ascii)
    $tip = Get-DevTip
    $real = Invoke-Bump $c1 (@('-Today', '2026-12-09', '-Pushed', $tip, '-Push') + $who)
    $realHeld = ($real.Code -eq 0) -and ($real.Out -match 'is a bump commit itself') -and ((Get-DevTip) -eq $tip)
    $run = Invoke-Bump $c10 (@('-Today', '2026-12-09', '-Pushed', $tip, '-Push') + $who)
    $caughtOwn = $realHeld -and ($run.Code -eq 0) -and ((Get-DevTip) -ne $tip)
  }
  Check '  spoil caught (the bump without the check of its own commit bumps it again: dev moves)' $caughtOwn
  $leftAfter = @(Get-ChildItem -LiteralPath $tempDir -Filter 'l2version_bump_*' -File -ErrorAction SilentlyContinue | ForEach-Object { $_.Name } | Where-Object { $leftBefore -notcontains $_ })
  Check "no temporary index or blob file left in %TEMP%$(if ($leftAfter) { ': ' + ($leftAfter -join ', ') })" ($leftAfter.Count -eq 0)
  # The state first: git status may refresh the index of the clone itself.
  $cloneEnd = Get-CloneState $c1
  $cloneStatus = Get-Git $c1 @('status', '--porcelain')
  Check "after every run the clone is as it was: its index, HEAD, README.txt, no VERSION, git status clean$(if ($cloneStatus) { ': ' + $cloneStatus })" (($cloneEnd -eq $cloneStart) -and ($cloneStatus -eq ''))

  "== .github\workflows\version.yml (the text brought to CRLF)"
  $yml = Read-Crlf $ActionFile
  # The lines under a top-level key (comments and empty lines left out, right-trimmed); its value on the same line - '=value'.
  function Get-YamlBlock {
    param($text, $key)
    $out = @()
    $inside = $false
    foreach ($raw in @($text -split "`r`n")) {
      if ($raw -match '^\s*#') { continue }
      $line = ($raw -replace '\s+#.*$', '').TrimEnd()
      if ($line -eq '') { continue }
      if ($line -match '^\S') {
        if ($inside) { break }
        if ($line -match "^$([regex]::Escape($key)):(.*)$") {
          $inside = $true
          if ($Matches[1].Trim() -ne '') { $out += "=$($Matches[1].Trim())" }
        }
        continue
      }
      if ($inside) { $out += $line }
    }
    return $out
  }
  function Get-Trimmed { param($text, $key) return (@(Get-YamlBlock $text $key | ForEach-Object { $_.Trim() }) -join '|') }
  $runLine = 'powershell -NoProfile -ExecutionPolicy Bypass -File tools\version_bump.ps1 -Before "$env:BEFORE" -Pushed "$env:PUSHED" -Push'
  # title, the check on a text, the spoils (title, old, new) that it must catch.
  $actionChecks = @(
    @('on: only the event push', { param($t) (@(Get-YamlBlock $t 'on' | Where-Object { $_ -match '^  \S' } | ForEach-Object { $_.Trim() }) -join '|') -eq 'push:' },
      @(@('a second event', "on:`r`n  push:", "on:`r`n  pull_request:`r`n  push:"), @('workflow_dispatch instead of push', "`r`n  push:`r`n", "`r`n  workflow_dispatch:`r`n"))),
    @('on push: only the branch dev; a push that changes only VERSION starts nothing (paths-ignore: the bump commit, pushed with a key)', { param($t) (@(Get-YamlBlock $t 'on' | Where-Object { $_ -match '^   +\S' } | ForEach-Object { $_.Trim() }) -join '|') -ceq 'branches: [dev]|paths-ignore: [VERSION]' },
      @(@('dev and main', 'branches: [dev]', 'branches: [dev, main]'), @('every branch', 'branches: [dev]', "branches: ['**']"), @('no paths-ignore', "`r`n    paths-ignore: [VERSION]", ''), @('another file ignored', 'paths-ignore: [VERSION]', 'paths-ignore: [README.md]'), @('paths instead of paths-ignore', '    paths-ignore: [VERSION]', '    paths: [VERSION]'))),
    @('permissions: contents: read, nothing else (GITHUB_TOKEN pushes nothing)', { param($t) (Get-Trimmed $t 'permissions') -eq 'contents: read' },
      @(@('contents: write', 'contents: read', 'contents: write'), @('write-all', "permissions:`r`n  contents: read", 'permissions: write-all'))),
    @('concurrency: group version-dev', { param($t) @(Get-YamlBlock $t 'concurrency' | ForEach-Object { $_.Trim() }) -contains 'group: version-dev' },
      @(, @('another group', 'group: version-dev', 'group: version-${{ github.sha }}'))),
    @('concurrency: cancel-in-progress: false (a run waits, none is cancelled)', { param($t) ((Get-Trimmed $t 'concurrency') -split '\|' | Where-Object { $_ -match '^cancel-in-progress:' }) -ceq 'cancel-in-progress: false' },
      @(, @('cancel-in-progress: true', 'cancel-in-progress: false', 'cancel-in-progress: true'))),
    @('jobs: exactly one job', { param($t) @(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^  [A-Za-z0-9_-]+:$' }).Count -eq 1 },
      @(, @('a second job', "jobs:`r`n", "jobs:`r`n  other:`r`n    runs-on: windows-latest`r`n    steps:`r`n      - run: echo other`r`n"))),
    @('runs-on: windows-latest', { param($t) (@(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^\s+runs-on:' } | ForEach-Object { $_.Trim() }) -join '|') -eq 'runs-on: windows-latest' },
      @(, @('ubuntu-latest', 'runs-on: windows-latest', 'runs-on: ubuntu-latest'))),
    @('timeout-minutes: 15', { param($t) (@(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^\s+timeout-minutes:' } | ForEach-Object { $_.Trim() }) -join '|') -eq 'timeout-minutes: 15' },
      @(, @('60 minutes', 'timeout-minutes: 15', 'timeout-minutes: 60'))),
    @('environment: version-bump, once (its secret is open to the branch dev alone)', { param($t) (@(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^\s+environment:' } | ForEach-Object { $_.Trim() }) -join '|') -ceq 'environment: version-bump' },
      @(@('no environment', "`r`n    environment: version-bump", ''), @('another environment', 'environment: version-bump', 'environment: production'))),
    @('actions/checkout@v4 with ref: dev and fetch-depth: 0 (the whole history)', { param($t) $lines = @(Get-YamlBlock $t 'jobs' | ForEach-Object { $_.Trim() }); ($lines -contains '- uses: actions/checkout@v4') -and ($lines -contains 'ref: dev') -and ($lines -contains 'fetch-depth: 0') },
      @(@('fetch-depth: 1', 'fetch-depth: 0', 'fetch-depth: 1'), @('ref: main', 'ref: dev', 'ref: main'))),
    @('checkout with ssh-key: the secret VERSION_DEPLOY_KEY - the only secret, no token given, the credentials kept for the push', { param($t) $lines = @(Get-YamlBlock $t 'jobs' | ForEach-Object { $_.Trim() }); $secrets = @($lines | Where-Object { $_ -match 'secrets\.' }); ($secrets.Count -eq 1) -and ($secrets[0] -ceq 'ssh-key: ${{ secrets.VERSION_DEPLOY_KEY }}') -and (-not @($lines | Where-Object { $_ -match '^(token|persist-credentials):' })) },
      @(@('no ssh-key', "`r`n          ssh-key: `${{ secrets.VERSION_DEPLOY_KEY }}", ''), @('another secret', 'secrets.VERSION_DEPLOY_KEY', 'secrets.OTHER_KEY'), @('a token given too', '          fetch-depth: 0', "          fetch-depth: 0`r`n          token: `${{ secrets.VERSION_DEPLOY_KEY }}"), @('the credentials not kept', '          fetch-depth: 0', "          fetch-depth: 0`r`n          persist-credentials: false"))),
    @('shell: powershell', { param($t) (@(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^\s+shell:' } | ForEach-Object { $_.Trim() }) -join '|') -eq 'shell: powershell' },
      @(, @('pwsh', 'shell: powershell', 'shell: pwsh'))),
    @('env: BEFORE = github.event.before, PUSHED = github.sha', { param($t) $lines = @(Get-YamlBlock $t 'jobs' | ForEach-Object { $_.Trim() }); ($lines -ccontains 'BEFORE: ${{ github.event.before }}') -and ($lines -ccontains 'PUSHED: ${{ github.sha }}') },
      @(, @('event.after', 'github.event.before', 'github.event.after'))),
    @("run: exactly '$runLine'", { param($t) $runs = @(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^\s+(- )?run:' } | ForEach-Object { ($_ -replace '^\s+(- )?run:', '').Trim() }); ($runs.Count -eq 1) -and ($runs[0] -ceq $runLine) },
      @(, @('-NoFetch added', ' -Push', ' -NoFetch -Push'))),
    @('run: the bump with -Push', { param($t) $runs = @(Get-YamlBlock $t 'jobs' | Where-Object { $_ -match '^\s+(- )?run:' }); ($runs.Count -eq 1) -and ($runs[0] -cmatch '(^|\s)-Push(\s|$)') -and ($runs[0] -match 'tools\\version_bump\.ps1') },
      @(, @('no -Push (a dry run)', ' -Pushed "$env:PUSHED" -Push', ' -Pushed "$env:PUSHED"'))),
    @('run: no ${{ in it - the SHA only through env', { param($t) -not @(Get-YamlBlock $t 'jobs' | Where-Object { ($_ -match '^\s+(- )?run:') -and ($_.Contains('${{')) }) },
      @(, @('the SHA in the command', '-Before "$env:BEFORE"', '-Before "${{ github.event.before }}"'))),
    @('the header: ADR-0025, ADR-0102 (the push with a deploy key, GITHUB_TOKEN only reads), the date by UTC, VERSION not by hand', { param($t) $head = (@($t -split "`r`n" | Where-Object { $_ -match '^#' }) -join ' '); ($head -match 'ADR-0025') -and ($head -match 'ADR-0102') -and ($head -match 'deploy key') -and ($head -match 'GITHUB_TOKEN only reads') -and ($head -match 'UTC') -and ($head -match 'VERSION by hand') },
      @())
  )
  foreach ($one in $actionChecks) {
    Check $one[0] ([bool](& $one[1] $yml))
    foreach ($spoil in $one[2]) {
      $spoiledYml = Edit-Spoil $yml $spoil[1] $spoil[2]
      Check "  spoil caught ($($spoil[0]))" (($null -ne $spoiledYml) -and (-not [bool](& $one[1] $spoiledYml)))
    }
  }

  "== the project ($Root)"
  $projectVersion = Join-Path $Root 'VERSION'
  $onDisk = Get-L2VersionAt $Root
  if ($onDisk.State -eq 'missing') {
    Check 'VERSION on disk: none - ok, GitHub writes it on the first push into dev' $true
  } else {
    $bytes = [IO.File]::ReadAllBytes($projectVersion)
    $rawText = $Ascii.GetString([byte[]]$bytes)
    Check "VERSION on disk is a number: ASCII, no BOM, one line ($($onDisk.State)$(if ($onDisk.Version) { ' ' + $onDisk.Version.Text }))" (($onDisk.State -eq 'present') -and ($bytes.Count -gt 2) -and (-not ($bytes | Where-Object { $_ -gt 127 })) -and ($rawText -match "^[^`r`n]+(`r?`n)?$"))
  }
  $reason = ''
  $mergeBase = ''
  if ($null -eq (Get-Command git -CommandType Application -ErrorAction SilentlyContinue)) { $reason = 'no git' }
  elseif ((Invoke-L2VersionGit $Root @('rev-parse', '--verify', '--quiet', 'origin/dev^{commit}')).Code -ne 0) { $reason = 'no local origin/dev' }
  else {
    $found = Invoke-L2VersionGit $Root @('merge-base', 'HEAD', 'origin/dev')
    if ($found.Code -ne 0) { $reason = 'no merge base of HEAD and origin/dev' } else { $mergeBase = $found.Out.Trim() }
  }
  $title = 'the branch does not change VERSION (merge base with origin/dev -> HEAD) and the working VERSION is the one of HEAD'
  if (-not $reason) {
    $diffRes = Invoke-L2VersionGit $Root @('diff', '--quiet', $mergeBase, 'HEAD', '--', 'VERSION')
    $atHead = Get-L2VersionAt $Root 'HEAD'
    if (($diffRes.Code -gt 1) -or ($diffRes.Code -lt 0) -or ($atHead.State -eq 'unknown') -or ($onDisk.State -eq 'unknown')) { $reason = "git failed (diff $($diffRes.Code), HEAD $($atHead.State), disk $($onDisk.State))" }
  }
  if ($reason) { "  NOT EVALUATED  ${title}: $reason"; $script:NotEvaluated = "$title - $reason" }
  else {
    $headShown = $atHead.State
    if ($atHead.Version) { $headShown = $atHead.Version.Text }
    $diskShown = $onDisk.State
    if ($onDisk.Version) { $diskShown = $onDisk.Version.Text }
    $same = ($atHead.State -eq $onDisk.State) -and (($atHead.State -eq 'missing') -or ($atHead.Version.Text -ceq $onDisk.Version.Text))
    Check "$title (base $($mergeBase.Substring(0, 8)): $(if ($diffRes.Code -eq 0) { 'unchanged' } else { 'CHANGED' }); HEAD $headShown, disk $diskShown)" (($diffRes.Code -eq 0) -and $same)
  }
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -gt 0) { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
if ($script:NotEvaluated) { "ALL OK, $($script:Checks) (NOT EVALUATED: $($script:NotEvaluated))"; exit 0 }
"ALL OK, $($script:Checks)"
