# Checks two functions of the setup scripts on temporary files - without running the steps themselves:
#   Read-L2Text        (setup\00_wizard.ps1) - reads a file another program is writing; $null when it cannot be read at all;
#   Update-L2HostsFile (setup\03_client.ps1) - rewrites a hosts file: adds / removes the project's lines, keeps the other bytes;
#   Get-L2DbUrl        (setup\05_admin.ps1)  - host, port and database of the URL line of Database.ini (made-up text, no real file);
#   Sync-L2BotSources  (setup\09_build_bots.ps1) - mirrors the bot sources into the Mobius tree: copies them, removes a stale .java,
#                      keeps other files, an empty src removes nothing (temporary folders, not the real tree).
# 03.12 (step 02 guards, quiz K3 / K4 / K5 and -Reimport; review round 2 and the mark "schema incomplete"): Get-L2TableState,
#   Read-L2Count, Get-L2ReimportDecision, Select-L2ServerProcess, Get-L2DroppedTables, Format-L2FailList, Test-L2DbIni, Save-L2SchemaMark
#   of setup\02_database.ps1 on made-up data and temporary files (no database, no real Database.ini); the order of the step parsed
#   (the server check with -ErrorAction Stop before the first Read-Host, the ini check and the state before CREATE USER, Database.ini
#   after the password change and before the import, throw on failed / no files / no tables with the mark left, the mark removed on
#   success and taken by the gate, no import for an unknown state, no secret in Log / throw / Write-Host, every .cnf in $tmpFiles),
#   each order check also run on a spoiled copy of the text in memory - it must say no. Round 4: the wiring of the decisions and the
#   counts, Database.ini writable for real (a writer handle, a deny-write ACL; the good file unchanged), the root password file never
#   on disk during a later Read-Host and gone right after the SQL of step 5, a failed login removes its file, both schema parts
#   checked in step 4 (the foreach of the step run on temporary folders), the way out of the mark, more secret variables and writers.
# 02.12 (installer fixes, package I1 - an honest end of a step):
#   parsed - every catch of setup\NN*.ps1 that writes FAILED ends with exit 1 (or sets a flag the script ends with "if ($flag) { exit 1 }");
#            steps 14 / 15 have the four end lines (FINISHED, FAILED, UNDO FINISHED, UNDO FAILED), step 16 two; step 01 checks the Ant
#            exit code and the build zip; every .bat that starts a numbered step says FAILED by "if errorlevel 1" (FINISHED only in its
#            else, no ( ) and no %~dp0 in an echo inside a block);
#   run    - copies of step 06 (no geodata_src, only .l2d, only L2OFF, one .l2j) and step 12 (a stand-in kb\tools\l2db_import.py that
#            exits 1 / 0; skipped without Python 3) in temporary project folders: the exit code and the last end line of the log.
# 04.12 (owner's quiz: a short 8.3 TEMP, MySQL 5.1 without utf8mb4): step 19 - Get-L2DbVersionText on real --version lines and a folder
#   name, Test-L2DbTooOld (5.5.3), Select-L2DbRecommended on made-up lists, Get-L2TempDir on temporary folders (and dot-sourced); steps
#   02 / 02a / 05 without the Windows TEMP; step 02 - Test-L2NoUtf8mb4 on the tester's line, the TooOld stop before the root password
#   and the utf8mb4 stop in the login loop (parsed); each with its spoil.
# 05.12 (owner's quiz, the second review): a folder of its own for each run (Get-L2TempDir <step>, Get-L2ProcessStamp on this and on an
#   ended process, Test-L2RunAlive on made-up stamps, Clear-L2TempDir on temporary folders: ended runs removed whole, live / unreadable /
#   own / other kinds / links kept, old top files removed), the finally of 02 / 02a / 05 removes the folder of the run; a client hung on
#   --version killed alone (a fake exe client built here with Add-Type); the stop texts naming another usable server (Get-L2DbAlternative,
#   Get-L2TooOldText with a number / a .bat, Get-L2NoServiceText of 02a) and their wiring (parsed); each with its spoil.
#   Third review: a run is alive only while powershell runs under its PID (Get-L2ProcessName - PID 4 is System, elevated or not),
#   Get-L2StampOf on stand-in process objects, relative -MariaDbDir (full paths), 02 with -MariaDbDir reads the list at the utf8mb4
#   stop, no case twins in 19 / 02a / 05. Run it in powershell.exe (the name of this process is checked as powershell).
# The functions are taken from the scripts as they are (parsed, the body turned into a script block) - the steps are not started,
# the real hosts file and the Mobius tree are not touched. Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\SetupFilesTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Work = Join-Path $env:TEMP ("l2setuptest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$script:Checks = 0
$script:Failed = 0
$script:LogLines = @()
function Log($m) { $script:LogLines += "$m" }
function Check($title, [bool]$ok) {
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}
# The body of a function of a script file as a script block (the function must declare its parameters with param()).
function Get-Body($scriptFile, $functionName) {
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true) | Select-Object -First 1
  if (-not $fn) { throw "No function $functionName in $scriptFile" }
  return $fn.Body.GetScriptBlock()
}
function Same($left, $right) {
  if ($left.Length -ne $right.Length) { return $false }
  for ($i = 0; $i -lt $left.Length; $i++) { if ($left[$i] -ne $right[$i]) { return $false } }
  return $true
}
# The parsed tree of a script file (a script that does not parse stops the harness).
function Get-Tree($scriptFile) {
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }
  return $ast
}
# A catch ends the process with code 1: its last statement is exit 1, or (steps 22, 23 dispose a lock first) it sets a flag to $true
# and the script ends with if ($flag) { exit 1 } after it.
function Test-ExitOne($catchNode, $tree) {
  $last = @($catchNode.Body.Statements) | Select-Object -Last 1
  if (($last -is [System.Management.Automation.Language.ExitStatementAst]) -and $last.Pipeline -and ($last.Pipeline.Extent.Text -eq '1')) { return $true }
  foreach ($assign in @($catchNode.Body.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($_.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($_.Right.Extent.Text -eq '$true') })) {
    $flagName = '$' + $assign.Left.VariablePath.UserPath
    $tail = @($tree.EndBlock.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.IfStatementAst]) -and ($_.Extent.StartOffset -gt $catchNode.Extent.EndOffset) -and ($_.Clauses.Count -eq 1) -and ($_.Clauses[0].Item1.Extent.Text -eq $flagName) -and ($_.Clauses[0].Item2.Extent.Text -match '^\{\s*exit 1\s*\}$') })
    if ($tail.Count -gt 0) { return $true }
  }
  return $false
}
# The ( ... ) block of every line of a .bat: '' outside, 'errorlevel' inside "if errorlevel 1 (", 'else-errorlevel' in its ") else (",
# 'other' / 'else-other' in any other block. A line that opens or closes a block gets the block around it.
function Get-BatBlocks($batRows) {
  $stack = New-Object 'System.Collections.Generic.List[string]'
  $kinds = New-Object 'System.Collections.Generic.List[string]'
  foreach ($batRow in $batRows) {
    $line = $batRow.Trim()
    $current = if ($stack.Count -gt 0) { $stack[$stack.Count - 1] } else { '' }
    $kinds.Add($current)
    if ($line -match '^\)\s*else\s*\($') {
      if ($stack.Count -gt 0) { $stack.RemoveAt($stack.Count - 1) }
      $stack.Add('else-' + $(if ($current) { $current } else { 'other' }))
    } elseif ($line -match '^\)') {
      if ($stack.Count -gt 0) { $stack.RemoveAt($stack.Count - 1) }
    } elseif (($line -notmatch '^(?i)echo[ .]') -and ($line -match '\($')) {
      $stack.Add($(if ($line -match '^(?i)if errorlevel 1 \($') { 'errorlevel' } else { 'other' }))
    }
  }
  return ,$kinds.ToArray()
}
# A copy of a step in <projectRoot>\setup (the step finds its project from $PSScriptRoot), with setup\logs as the .bat makes it.
function New-StepCopy($projectRoot, $stepFileName) {
  New-Item -ItemType Directory -Force -Path (Join-Path $projectRoot 'setup\logs') | Out-Null
  $copyPath = Join-Path $projectRoot "setup\$stepFileName"
  Copy-Item -LiteralPath (Join-Path $Root "setup\$stepFileName") -Destination $copyPath -Force
  return $copyPath
}
# Runs a step copy the way its .bat does; the exit code, the last end line of its log (as the wizard reads it) and the log text.
function Invoke-StepCopy($stepPath, $stepLog) {
  $keepPref = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $null = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $stepPath 2>&1 | Out-String
  $stepCode = $LASTEXITCODE
  $ErrorActionPreference = $keepPref
  $logText = if (Test-Path -LiteralPath $stepLog) { [IO.File]::ReadAllText($stepLog) } else { '' }
  $ends = [regex]::Matches($logText, 'SETUP \d+\w*(?: UNDO)? (?:FINISHED|FAILED)[^\r\n]*')
  $lastEnd = if ($ends.Count -gt 0) { $ends[$ends.Count - 1].Value } else { '' }
  return @{ Code = $stepCode; End = $lastEnd; Text = $logText }
}

# ---- 03.12: step 02 guards (K3 / K4 / K5, -Reimport) - order checks on the parsed text of the step, each takes a parsed tree
# ($null - the text does not parse - is a failed check). The harness also runs them on spoiled copies of the text in memory.
function Get-TextTree($scriptText) {
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseInput($scriptText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $null }
  return $ast
}
function Find-FirstNode($ast02, $predicate) {
  return (@($ast02.FindAll($predicate, $true)) | Sort-Object { $_.Extent.StartOffset } | Select-Object -First 1)
}
function Find-CommandNodes($ast02, $commandName) {
  return @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq $commandName) }, $true))
}
function Find-StringNode($ast02, $pattern) {
  return (Find-FirstNode $ast02 { param($node) (($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst])) -and ($node.Value -cmatch $pattern) })
}
# The outer import loop: foreach whose body runs Invoke-Sql $botCnf $f.FullName $DbName.
function Find-ImportLoop($ast02) {
  return (Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('Invoke-Sql $botCnf $f.FullName $DbName') })
}
# K4: Get-CimInstance into Select-L2ServerProcess, then throw "Server is running", inside the try, before the first Read-Host.
function Test-Db02ServerFirst($ast02) {
  if (-not $ast02) { return $false }
  # The try of the script itself (top level), not a try inside a function above it.
  $tryNode = @($ast02.EndBlock.Statements | Where-Object { $_ -is [System.Management.Automation.Language.TryStatementAst] }) | Select-Object -First 1
  $cim =Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Get-CimInstance') }
  $pick = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -match '^\$running = @\(Select-L2ServerProcess \$javaList\)') }
  $refusal = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains('Server is running') }
  $reads = @(Find-CommandNodes $ast02 'Read-Host' | ForEach-Object { $_.Extent.StartOffset } | Sort-Object)
  if (-not ($tryNode -and $cim -and $pick -and $refusal -and ($reads.Count -gt 0))) { return $false }
  $inTry = ($refusal.Extent.StartOffset -gt $tryNode.Body.Extent.StartOffset) -and ($refusal.Extent.EndOffset -lt $tryNode.Body.Extent.EndOffset)
  return ($inTry -and ($cim.Extent.EndOffset -lt $pick.Extent.StartOffset) -and ($pick.Extent.EndOffset -lt $refusal.Extent.StartOffset) -and ($refusal.Extent.EndOffset -lt $reads[0]))
}
# Review 03.12: Get-CimInstance with -ErrorAction Stop inside a try whose catch throws (a list not read is a refusal).
function Test-Db02CimStop($ast02) {
  if (-not $ast02) { return $false }
  $cims = @(Find-CommandNodes $ast02 'Get-CimInstance')
  if ($cims.Count -eq 0) { return $false }
  foreach ($cim in $cims) {
    $parts = @($cim.CommandElements | ForEach-Object { $_.Extent.Text })
    $at = [array]::IndexOf($parts, '-ErrorAction')
    if (($at -lt 0) -or ($at + 1 -ge $parts.Count) -or ($parts[$at + 1] -ne 'Stop')) { return $false }
    $guarded = $false
    for ($up = $cim.Parent; $up; $up = $up.Parent) {
      if (($up -is [System.Management.Automation.Language.TryStatementAst]) -and ($cim.Extent.StartOffset -lt $up.Body.Extent.EndOffset)) {
        foreach ($catchNode in $up.CatchClauses) { if ($catchNode.Body.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)) { $guarded = $true } }
        break
      }
    }
    if (-not $guarded) { return $false }
  }
  return $true
}
# Review 03.12: both Database.ini are checked (Test-L2DbIni, if ($iniProblem) { throw }) before the first Read-Host and CREATE USER.
function Test-Db02IniCheck($ast02) {
  if (-not $ast02) { return $false }
  $create = Find-StringNode $ast02 'CREATE USER'
  $reads = @(Find-CommandNodes $ast02 'Read-Host' | ForEach-Object { $_.Extent.StartOffset } | Sort-Object)
  $loop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('Test-L2DbIni $ini') }
  if (-not ($create -and $loop -and ($reads.Count -gt 0))) { return $false }
  $both = $loop.Condition.Extent.Text.Contains("'login\config\Database.ini'") -and $loop.Condition.Extent.Text.Contains("'game\config\Database.ini'")
  $stop = $loop.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$iniProblem') -and $node.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) }, $true)
  return ($both -and [bool]$stop -and ($loop.Extent.EndOffset -lt $reads[0]) -and ($loop.Extent.EndOffset -lt $create.Extent.StartOffset))
}
# K3: Get-L2TableState and if (unknown) { throw } before the first CREATE USER; before that throw Invoke-Sql runs only the probe,
# the port and the table count; both "-Reimport refused" throws are before CREATE USER too.
function Test-Db02StateFirst($ast02) {
  if (-not $ast02) { return $false }
  $create = Find-StringNode $ast02 'CREATE USER'
  $stateCall = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Get-L2TableState') }
  $unknownIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$dbState.State -eq 'unknown'") -and $node.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) }
  $refused = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains(' refused - nothing was changed') }, $true))
  if (-not ($create -and $stateCall -and $unknownIf) -or ($refused.Count -lt 2)) { return $false }
  $early = @(Find-CommandNodes $ast02 'Invoke-Sql' | Where-Object { $_.Extent.StartOffset -lt $unknownIf.Extent.StartOffset })
  $earlyBad = @($early | Where-Object { ($_.CommandElements.Count -lt 3) -or (@('$probe', '$portSql', '$tables') -notcontains $_.CommandElements[2].Extent.Text) })
  $firstDdl = Find-StringNode $ast02 '\b(CREATE|ALTER|DROP|GRANT)\s+(DATABASE|USER|TABLE|ALL)\b'
  return (($stateCall.Extent.EndOffset -lt $create.Extent.StartOffset) -and ($unknownIf.Extent.EndOffset -lt $create.Extent.StartOffset) -and
          ($earlyBad.Count -eq 0) -and ($firstDdl.Extent.StartOffset -gt $unknownIf.Extent.EndOffset) -and
          (@($refused | Where-Object { $_.Extent.EndOffset -gt $create.Extent.StartOffset }).Count -eq 0))
}
# K5 order: both Database.ini are written after the password change (the SQL with CREATE USER / ALTER USER) and before the import loop.
function Test-Db02IniFirst($ast02) {
  if (-not $ast02) { return $false }
  $write = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and $node.Extent.Text.StartsWith('[IO.File]::WriteAllText($ini') }
  $userSql = Find-StringNode $ast02 'ALTER USER'
  $create = Find-StringNode $ast02 'CREATE USER'
  $loop = Find-ImportLoop $ast02
  if (-not ($write -and $userSql -and $create -and $loop)) { return $false }
  return (($write.Extent.StartOffset -gt $userSql.Extent.EndOffset) -and ($write.Extent.StartOffset -gt $create.Extent.EndOffset) -and ($write.Extent.EndOffset -lt $loop.Extent.StartOffset))
}
# The then-block of the if ($importSchema) that holds the import loop - the import branch (step 4 has an if ($importSchema) too).
function Find-ImportBranch($ast02) {
  $gateIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$importSchema') -and $node.Clauses[0].Item2.Extent.Text.Contains('Invoke-Sql $botCnf $f.FullName') }
  if (-not $gateIf) { return $null }
  return $gateIf.Clauses[0].Item2
}
function Test-UnderCatch($node) {
  for ($up = $node.Parent; $up; $up = $up.Parent) { if ($up -is [System.Management.Automation.Language.CatchClauseAst]) { return $true } }
  return $false
}
# The statement of a block (StatementBlockAst / NamedBlockAst) that holds a node, and its index there: @{ Block; At } or $null.
function Get-OwnStatement($node) {
  for ($stmt = $node; $stmt -and $stmt.Parent; $stmt = $stmt.Parent) {
    $holder = $stmt.Parent
    if ((($holder -is [System.Management.Automation.Language.StatementBlockAst]) -or ($holder -is [System.Management.Automation.Language.NamedBlockAst])) -and $holder.Statements) {
      $list = @($holder.Statements)
      $at = [array]::IndexOf($list, $stmt)
      if ($at -ge 0) { return @{ Block = $list; At = $at } }
    }
  }
  return $null
}
# The mark of the start of the import: an if right in the import branch whose condition is -not (Save-L2SchemaMark ...) and whose
# then-block throws.
function Get-StartMarkIf($branch) {
  foreach ($stmt in @($branch.Statements)) {
    if (-not ($stmt -is [System.Management.Automation.Language.IfStatementAst])) { continue }
    $cond = $stmt.Clauses[0].Item1
    $saveInCond = $cond.Find({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Save-L2SchemaMark') }, $true)
    $throwInBody = $stmt.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)
    if ($saveInCond -and $throwInBody -and $cond.Extent.Text.StartsWith('-not')) { return $stmt }
  }
  return $null
}
# Owner's quiz 03.12 (round 3): the mark is written as soon as the import starts - Get-StartMarkIf in the import branch before the first
# Invoke-Sql of the import loop; its throw says the schema was not imported, nothing dropped.
function Test-Db02MarkStart($ast02) {
  if (-not $ast02) { return $false }
  $branch = Find-ImportBranch $ast02
  $loop = Find-ImportLoop $ast02
  if (-not ($branch -and $loop)) { return $false }
  $startIf = Get-StartMarkIf $branch
  if (-not $startIf) { return $false }
  $firstSql = Find-FirstNode $loop { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Invoke-Sql') }
  $throwText = $startIf.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true).Extent.Text
  return ([bool]$firstSql -and ($startIf.Extent.EndOffset -lt $firstSql.Extent.StartOffset) -and ($throwText -match 'not imported, nothing dropped'))
}
# Owner's quiz 03.12: every throw of the import branch (but the one of the start mark and the one in the catch of the mark removal)
# comes right after Save-L2SchemaMark $SchemaMark ... in its block (at least three: no files, failed files, no tables);
# Save-L2SchemaMark is called only in the branch, and each call but the start mark is followed right away by a throw; the mark is
# removed (Remove-Item -LiteralPath $SchemaMark - once in the step) in the branch after the last of those throws.
function Test-Db02MarkPaths($ast02) {
  if (-not $ast02) { return $false }
  $branch = Find-ImportBranch $ast02
  if (-not $branch) { return $false }
  $startIf = Get-StartMarkIf $branch
  $inStart = { param($node) $startIf -and ($node.Extent.StartOffset -ge $startIf.Extent.StartOffset) -and ($node.Extent.EndOffset -le $startIf.Extent.EndOffset) }
  $throws = @($branch.FindAll({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) | Where-Object { (-not (Test-UnderCatch $_)) -and (-not (& $inStart $_)) })
  if ($throws.Count -lt 2) { return $false }
  foreach ($throwNode in $throws) {
    $own = Get-OwnStatement $throwNode
    if ((-not $own) -or ($own.At -lt 1)) { return $false }
    if ($own.Block[$own.At - 1].Extent.Text -notmatch '^(\$null = )?Save-L2SchemaMark \$SchemaMark ') { return $false }
  }
  $saves = @(Find-CommandNodes $ast02 'Save-L2SchemaMark')
  if (@($saves | Where-Object { ($_.Extent.StartOffset -lt $branch.Extent.StartOffset) -or ($_.Extent.EndOffset -gt $branch.Extent.EndOffset) }).Count -gt 0) { return $false }
  # ... and each Save-L2SchemaMark but the start mark is followed right away by a throw (a mark on a path that goes on would stay after a success).
  foreach ($save in $saves) {
    if (& $inStart $save) { continue }
    $own = Get-OwnStatement $save
    if ((-not $own) -or ($own.At + 1 -ge $own.Block.Count) -or (-not ($own.Block[$own.At + 1] -is [System.Management.Automation.Language.ThrowStatementAst]))) { return $false }
  }
  $removes = @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { $_.Extent.Text.Contains('$SchemaMark') })
  if ($removes.Count -ne 1) { return $false }
  $lastThrow = ($throws | ForEach-Object { $_.Extent.EndOffset } | Sort-Object | Select-Object -Last 1)
  return (($removes[0].Extent.StartOffset -gt $lastThrow) -and ($removes[0].Extent.EndOffset -lt $branch.Extent.EndOffset))
}
# Owner's quiz 03.12 (round 3): who asked for the re-import is named - $reimportSource is '-Reimport' with the key, else a text about
# the mark (evaluated); the refusals and the lines "on a database with characters" / "no characters" of the confirmation block use it,
# none says "-Reimport refused" as a fixed text.
function Test-Db02SourceNamed($ast02) {
  if (-not $ast02) { return $false }
  $sources = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$reimportSource') }, $true))
  if ($sources.Count -ne 1) { return $false }
  $source = [ScriptBlock]::Create('param($Reimport) ' + $sources[0].Right.Extent.Text)
  $withKey = "$(& $source $true)"
  $byMark = "$(& $source $false)"
  if (($withKey -ne '-Reimport') -or ($byMark -notmatch 'mark') -or $byMark.Contains('-Reimport')) { return $false }
  $confirmIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "(`$dbState.State -eq 'installed') -and `$wantReimport") }
  if (-not $confirmIf) { return $false }
  $body = $confirmIf.Clauses[0].Item2
  $named = { param($node) [bool]$node.Find({ param($inner) ($inner -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($inner.VariablePath.UserPath -eq 'reimportSource') }, $true) }
  $refusals = @($body.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains('refused') }, $true))
  $lines = @($body.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and (($node.Extent.Text -match 'on a database with characters') -or ($node.Extent.Text -match 'no characters in the database')) }, $true))
  if (($refusals.Count -lt 2) -or ($lines.Count -lt 2)) { return $false }
  foreach ($said in @($refusals + $lines)) {
    if ((-not (& $named $said)) -or $said.Extent.Text.Contains('-Reimport refused')) { return $false }
  }
  return $true
}
# Owner's quiz 03.12: $schemaMarked = Test-Path -LiteralPath $SchemaMark; $wantReimport = -Reimport or the mark (evaluated); the
# confirmation block (both Get-L2ReimportDecision calls) runs under ($dbState.State -eq 'installed') -and $wantReimport.
function Test-Db02MarkGate($ast02) {
  if (-not $ast02) { return $false }
  $markRead = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$schemaMarked') }, $true))
  if (($markRead.Count -ne 1) -or ($markRead[0].Right.Extent.Text -ne 'Test-Path -LiteralPath $SchemaMark')) { return $false }
  $wants = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$wantReimport') }, $true))
  if ($wants.Count -ne 1) { return $false }
  $want = [ScriptBlock]::Create('param($Reimport, $schemaMarked) ' + $wants[0].Right.Extent.Text)
  foreach ($case in @(@($false, $false, $false), @($true, $false, $true), @($false, $true, $true), @($true, $true, $true))) {
    if ([bool](& $want $case[0] $case[1]) -ne $case[2]) { return $false }
  }
  $decisions = @(Find-CommandNodes $ast02 'Get-L2ReimportDecision')
  if ($decisions.Count -lt 2) { return $false }
  $confirmIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "(`$dbState.State -eq 'installed') -and `$wantReimport") }
  if (-not $confirmIf) { return $false }
  $body = $confirmIf.Clauses[0].Item2.Extent
  return (@($decisions | Where-Object { ($_.Extent.StartOffset -lt $body.StartOffset) -or ($_.Extent.EndOffset -gt $body.EndOffset) }).Count -eq 0)
}
# Review 03.12: after the import loop the table count as l2bot: $afterOut = Invoke-Sql $botCnf $tables, then
# if ($afterState.State -ne 'installed') { throw }.
function Test-Db02AfterChecks($ast02) {
  if (-not $ast02) { return $false }
  $loop = Find-ImportLoop $ast02
  $branch = Find-ImportBranch $ast02
  if (-not ($loop -and $branch)) { return $false }
  $noTables = $branch.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "`$afterState.State -ne 'installed'") -and $node.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) -and ($node.Extent.StartOffset -gt $loop.Extent.EndOffset) }, $true)
  $count = $branch.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$afterOut = Invoke-Sql $botCnf $tables') -and ($node.Extent.StartOffset -gt $loop.Extent.EndOffset) }, $true)
  return ([bool]$noTables -and [bool]$count -and ($count.Extent.EndOffset -lt $noTables.Extent.StartOffset))
}
# Review 03.12 (round 4): no Log / Write-Host / Write-Output / Add-Content / throw carries a secret variable ($botPass, $plain,
# $typed, $sec, $rootSec, $t - the text of Database.ini with the l2bot password).
function Test-Db02NoSecrets($ast02) {
  if (-not $ast02) { return $false }
  $speakers = @($ast02.FindAll({ param($node) (($node -is [System.Management.Automation.Language.CommandAst]) -and (@('Log', 'Write-Host', 'Write-Output', 'Add-Content') -contains $node.GetCommandName())) -or ($node -is [System.Management.Automation.Language.ThrowStatementAst]) }, $true))
  if ($speakers.Count -eq 0) { return $false }
  foreach ($speaker in $speakers) {
    $secretVars = @($speaker.FindAll({ param($node) ($node -is [System.Management.Automation.Language.VariableExpressionAst]) -and (@('botPass', 'plain', 'typed', 'sec', 'rootSec', 't') -contains $node.VariablePath.UserPath) }, $true))
    if ($secretVars.Count -gt 0) { return $false }
  }
  return $true
}
# The statement right before / after a node in its block ($null when there is none).
function Get-NextStatement($node, $step) {
  $own = Get-OwnStatement $node
  if (-not $own) { return $null }
  $at = $own.At + $step
  if (($at -lt 0) -or ($at -ge $own.Block.Count)) { return $null }
  return $own.Block[$at]
}
function Test-IfThrow($stmt, $condText) {
  return (($stmt -is [System.Management.Automation.Language.IfStatementAst]) -and ($stmt.Clauses[0].Item1.Extent.Text -eq $condText) -and [bool]$stmt.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true))
}
# Review 03.12 (round 4, A): the wiring of the decisions - the first Get-L2ReimportDecision with $null, right after it
# if ($decision -eq 'refuse') { throw }; the second with "$typed" from the Read-Host right above it, right after it
# if ($decision -ne 'go') { throw }; both get $players, $dbCounts['bots'], $dbCounts['accounts']; $dbCounts[$countKey] = $countRead.Count;
# $players = [math]::Max(0, total - bots) of $dbCounts; K4 - if ($running.Count -gt 0) { throw }.
function Test-Db02Wiring($ast02) {
  if (-not $ast02) { return $false }
  $decisions = @(Find-CommandNodes $ast02 'Get-L2ReimportDecision' | Sort-Object { $_.Extent.StartOffset })
  if ($decisions.Count -ne 2) { return $false }
  foreach ($call in $decisions) {
    $parts = @($call.CommandElements | ForEach-Object { $_.Extent.Text })
    if (($parts.Count -ne 5) -or ($parts[1] -ne '$players') -or ($parts[2] -ne "`$dbCounts['bots']") -or ($parts[3] -ne "`$dbCounts['accounts']")) { return $false }
  }
  if (@($decisions[0].CommandElements)[4].Extent.Text -ne '$null') { return $false }
  if (-not (Test-IfThrow (Get-NextStatement $decisions[0] 1) "`$decision -eq 'refuse'")) { return $false }
  if (@($decisions[1].CommandElements)[4].Extent.Text -ne '"$typed"') { return $false }
  $asked = Get-NextStatement $decisions[1] -1
  if ((-not $asked) -or ($asked.Extent.Text -notmatch '^\$typed = Read-Host ')) { return $false }
  if (-not (Test-IfThrow (Get-NextStatement $decisions[1] 1) "`$decision -ne 'go'")) { return $false }
  $countSet = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$dbCounts[$countKey] = $countRead.Count') }
  $playerSet = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$players') -and ($node.Right.Extent.Text -eq "[math]::Max(0, `$dbCounts['total'] - `$dbCounts['bots'])") }
  $serverIf = Find-FirstNode $ast02 { param($node) Test-IfThrow $node '$running.Count -gt 0' }
  return ([bool]$countSet -and [bool]$playerSet -and [bool]$serverIf -and ($countSet.Extent.EndOffset -lt $decisions[0].Extent.StartOffset) -and ($playerSet.Extent.EndOffset -lt $decisions[0].Extent.StartOffset))
}
# Review 03.12 (round 4, D): in step 4 - after $importSchema, before CREATE USER - $schemaFiles[$part] for login and game, a part with
# 0 files throws; the import loop takes $schemaFiles[$part]. Also run: the foreach of the step on temporary folders
# ($script:PartsRoot\one_empty: login empty - throws; \both: one file in each - no throw, two lists).
function Test-Db02PartsFirst($ast02) {
  if (-not $ast02) { return $false }
  $create = Find-StringNode $ast02 'CREATE USER'
  $gate = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$importSchema') }
  $partsLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('$schemaFiles[$part] = @(Get-ChildItem') }
  $importLoop = Find-ImportLoop $ast02
  if (-not ($create -and $gate -and $partsLoop -and $importLoop)) { return $false }
  if (-not (($partsLoop.Extent.StartOffset -gt $gate.Extent.EndOffset) -and ($partsLoop.Extent.EndOffset -lt $create.Extent.StartOffset))) { return $false }
  if (-not ($partsLoop.Condition.Extent.Text.Contains("'login'") -and $partsLoop.Condition.Extent.Text.Contains("'game'"))) { return $false }
  $inner = $importLoop.Find({ param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and ($node.Condition.Extent.Text -eq '$schemaFiles[$part]') }, $true)
  if (-not $inner) { return $false }
  $run = [ScriptBlock]::Create('param($sqlRoot, $Build) $schemaFiles = @{}; ' + $partsLoop.Extent.Text + '; return $schemaFiles')
  $emptyThrew = $false
  try { $null = & $run (Join-Path $script:PartsRoot 'one_empty') 'zip' } catch { $emptyThrew = "$($_.Exception.Message)".Contains('nothing was changed') -and "$($_.Exception.Message)".Contains('login') }
  $fullThrew = $false; $lists = $null
  try { $lists = & $run (Join-Path $script:PartsRoot 'both') 'zip' } catch { $fullThrew = $true }
  return ($emptyThrew -and (-not $fullThrew) -and $lists -and ($lists['login'].Count -eq 1) -and ($lists['game'].Count -eq 1))
}
# Review 03.12 (round 4, C): the root password file. After the login loop no Read-Host runs while the file of root is on disk (the last
# New-Cnf 'root' / Remove-Item -LiteralPath $rootCnf before each later Read-Host is a Remove-Item); the second file is made from $rootSec.
function Test-Db02RootAsk($ast02) {
  if (-not $ast02) { return $false }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not $loginLoop) { return $false }
  $after = $loginLoop.Extent.EndOffset
  $events = @()
  foreach ($made in @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { ($_.Extent.StartOffset -gt $after) -and (@($_.CommandElements)[1].Extent.Text -eq "'root'") })) { $events += @{ At = $made.Extent.StartOffset; Kind = 'made' } }
  foreach ($gone in @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { ($_.Extent.StartOffset -gt $after) -and $_.Extent.Text.Contains('-LiteralPath $rootCnf') })) { $events += @{ At = $gone.Extent.StartOffset; Kind = 'gone' } }
  $asks = @(Find-CommandNodes $ast02 'Read-Host' | Where-Object { $_.Extent.StartOffset -gt $after })
  if ($asks.Count -eq 0) { return $false }
  foreach ($ask in $asks) {
    $before = @($events | Where-Object { $_.At -lt $ask.Extent.StartOffset } | Sort-Object { $_.At })
    if (($before.Count -eq 0) -or ($before[$before.Count - 1].Kind -ne 'gone')) { return $false }
  }
  $remade = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$plain') -and ($node.Extent.StartOffset -gt $after) -and $node.Right.Extent.Text.Contains('($rootSec)') }
  return [bool]$remade
}
# Review 03.12 (round 4, C): the root file is removed right after the SQL of step 5 ($out = Invoke-Sql $rootCnf $setup) and before
# if ($setupRc -ne 0); no Invoke-Sql / New-Cnf 'root' after it; Database.ini written after it.
function Test-Db02RootGone($ast02) {
  if (-not $ast02) { return $false }
  $setupSql = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$out = Invoke-Sql $rootCnf $setup') }
  $rcIf = Find-FirstNode $ast02 { param($node) Test-IfThrow $node '$setupRc -ne 0' }
  $write = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.InvokeMemberExpressionAst]) -and $node.Extent.Text.StartsWith('[IO.File]::WriteAllText($ini') }
  if (-not ($setupSql -and $rcIf -and $write)) { return $false }
  $gone = @(Find-CommandNodes $ast02 'Remove-Item' | Where-Object { $_.Extent.Text.Contains('-LiteralPath $rootCnf') -and ($_.Extent.StartOffset -gt $setupSql.Extent.EndOffset) -and ($_.Extent.EndOffset -lt $rcIf.Extent.StartOffset) })
  if ($gone.Count -ne 1) { return $false }
  $lateUse = @(Find-CommandNodes $ast02 'Invoke-Sql' | Where-Object { ($_.Extent.StartOffset -gt $gone[0].Extent.EndOffset) -and $_.Extent.Text.Contains('$rootCnf') })
  $lateMade = @(Find-CommandNodes $ast02 'New-Cnf' | Where-Object { ($_.Extent.StartOffset -gt $gone[0].Extent.EndOffset) -and (@($_.CommandElements)[1].Extent.Text -eq "'root'") })
  return (($lateUse.Count -eq 0) -and ($lateMade.Count -eq 0) -and ($write.Extent.StartOffset -gt $gone[0].Extent.EndOffset))
}
# Review 03.12 (round 4, C): a failed login attempt removes its own file - the else of if ($rc -eq 0) in the login loop has
# Remove-Item -LiteralPath $cnf.
function Test-Db02RootFailed($ast02) {
  if (-not $ast02) { return $false }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not $loginLoop) { return $false }
  $probeIf = $loginLoop.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$rc -eq 0') }, $true)
  if ((-not $probeIf) -or (-not $probeIf.ElseClause)) { return $false }
  return [bool]$probeIf.ElseClause.Find({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Remove-Item') -and $node.Extent.Text.Contains('-LiteralPath $cnf') }, $true)
}
# Review 03.12 (round 4, E / F): "no characters" names the accounts; the found-mark line and the refusals by the mark say how to leave
# the mark by hand ($markHint: '' with -Reimport, the advice with the path otherwise - evaluated).
function Test-Db02MarkExit($ast02) {
  if (-not $ast02) { return $false }
  $noChars = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('no characters in the database') }
  if ((-not $noChars) -or (-not $noChars.Extent.Text.Contains("(accounts `$(`$dbCounts['accounts']))"))) { return $false }
  $found = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Log') -and $node.Extent.Text.Contains('Found the mark') }
  if ((-not $found) -or (-not $found.Extent.Text.Contains('delete the mark by hand: $SchemaMark'))) { return $false }
  $hints = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$markHint') }, $true))
  if ($hints.Count -ne 1) { return $false }
  $hint = [ScriptBlock]::Create('param($Reimport, $SchemaMark) ' + $hints[0].Right.Extent.Text)
  if (("$(& $hint $true 'X:\m.txt')" -ne '') -or (-not "$(& $hint $false 'X:\m.txt')".Contains('delete the mark by hand: X:\m.txt'))) { return $false }
  $refusals = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains(' refused - nothing was changed') }, $true))
  if ($refusals.Count -lt 2) { return $false }
  return (@($refusals | Where-Object { -not $_.Extent.Text.Contains('$markHint') }).Count -eq 0)
}
# Review 03.12: the result of every New-Cnf call goes into $tmpFiles in the same statement or the next one of its block.
function Test-Db02CnfCleanup($ast02) {
  if (-not $ast02) { return $false }
  $calls = @(Find-CommandNodes $ast02 'New-Cnf')
  if ($calls.Count -eq 0) { return $false }
  foreach ($call in $calls) {
    $assign = $call.Parent
    while ($assign -and -not ($assign -is [System.Management.Automation.Language.AssignmentStatementAst])) { $assign = $assign.Parent }
    if (-not $assign) { return $false }
    if ($assign.Left.Extent.Text -eq '$tmpFiles') { continue }
    $block = @($assign.Parent.Statements)
    $at = [array]::IndexOf($block, $assign)
    if (($at -lt 0) -or ($at + 1 -ge $block.Count)) { return $false }
    if ($block[$at + 1].Extent.Text -ne ('$tmpFiles += ' + $assign.Left.Extent.Text)) { return $false }
  }
  return $true
}
# K5: after the import loop and before SETUP 02 FINISHED - if ($fail -gt 0) { throw ... -Reimport }.
function Test-Db02FailThrow($ast02) {
  if (-not $ast02) { return $false }
  $loop = Find-ImportLoop $ast02
  $finished = Find-StringNode $ast02 'SETUP 02 FINISHED'
  if (-not ($loop -and $finished)) { return $false }
  $failIf = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$fail -gt 0') -and ($node.Extent.StartOffset -gt $loop.Extent.EndOffset) -and ($node.Extent.EndOffset -lt $finished.Extent.StartOffset) }
  if (-not $failIf) { return $false }
  $failThrow = $failIf.Clauses[0].Item2.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)
  return ([bool]$failThrow -and $failThrow.Extent.Text.Contains('02_database.bat -Reimport') -and $failThrow.Extent.Text.Contains('Format-L2FailList'))
}
# K3: every import loop is in the then-block of if ($importSchema); $importSchema (one assignment) is true only for empty, or
# installed with -Reimport - evaluated on the four states, unknown never imports.
function Test-Db02ImportGate($ast02) {
  if (-not $ast02) { return $false }
  $loops = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and $node.Body.Extent.Text.Contains('$f.FullName') -and $node.Body.Extent.Text.Contains('Invoke-Sql') }, $true))
  if ($loops.Count -eq 0) { return $false }
  foreach ($loop in $loops) {
    $gated = $false
    for ($up = $loop.Parent; $up; $up = $up.Parent) {
      if ($up -is [System.Management.Automation.Language.IfStatementAst]) {
        foreach ($clause in $up.Clauses) {
          if (($clause.Item1.Extent.Text -eq '$importSchema') -and ($loop.Extent.StartOffset -ge $clause.Item2.Extent.StartOffset) -and ($loop.Extent.EndOffset -le $clause.Item2.Extent.EndOffset)) { $gated = $true }
        }
      }
    }
    if (-not $gated) { return $false }
  }
  $assigns = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$importSchema') }, $true))
  if ($assigns.Count -ne 1) { return $false }
  $gate = [ScriptBlock]::Create('param($dbState, $wantReimport) ' + $assigns[0].Right.Extent.Text)
  $want = @(@('unknown', $false, $false), @('unknown', $true, $false), @('empty', $false, $true), @('empty', $true, $true), @('installed', $false, $false), @('installed', $true, $true))
  foreach ($case in $want) {
    if ([bool](& $gate @{ State = $case[0]; Count = $null } $case[1]) -ne $case[2]) { return $false }
  }
  return $true
}
# Rule of the project (CLAUDE.md 6.5): no two variable names of a script differ only by case.
function Test-NoCaseTwins($ast02) {
  if (-not $ast02) { return $false }
  $spellings = @{}
  foreach ($var in @($ast02.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true))) {
    $varName = $var.VariablePath.UserPath
    $key = $varName.ToLowerInvariant()
    if (-not $spellings.ContainsKey($key)) { $spellings[$key] = @() }
    if ($spellings[$key] -cnotcontains $varName) { $spellings[$key] += $varName }
  }
  return (@($spellings.Values | Where-Object { @($_).Count -gt 1 }).Count -eq 0)
}
# 04.12 (owner's quiz): a server without utf8mb4 stops step 02 in step 2 - if ($dbPick.TooOld) { throw } after the number is picked and
# if (Test-L2DbTooOld $handVersion) { throw } for a folder given by hand, both with Get-L2TooOldText, before the first Read-Host of the
# root password (-AsSecureString) and the first New-Cnf.
function Test-Db02TooOldFirst($ast02) {
  if (-not $ast02) { return $false }
  $askPass = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Read-Host') -and $node.Extent.Text.Contains('-AsSecureString') }
  $firstCnf = @(Find-CommandNodes $ast02 'New-Cnf' | Sort-Object { $_.Extent.StartOffset }) | Select-Object -First 1
  $picked = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$dbPick = $dbList[$pickNo - 1]') }
  if (-not ($askPass -and $firstCnf -and $picked)) { return $false }
  $limit = [math]::Min($askPass.Extent.StartOffset, $firstCnf.Extent.StartOffset)
  foreach ($condText in '$dbPick.TooOld', 'Test-L2DbTooOld $handVersion') {
    $stopIf = Find-FirstNode $ast02 { param($node) Test-IfThrow $node $condText }
    if ((-not $stopIf) -or ($stopIf.Extent.EndOffset -gt $limit) -or (-not $stopIf.Extent.Text.Contains('Get-L2TooOldText'))) { return $false }
  }
  $pickStop = Find-FirstNode $ast02 { param($node) Test-IfThrow $node '$dbPick.TooOld' }
  return ($pickStop.Extent.StartOffset -gt $picked.Extent.EndOffset)
}
# 04.12: in the login loop a clause "elseif (Test-L2NoUtf8mb4 $out)" of if ($rc -eq 0) removes the file of the attempt, then throws with
# Get-L2TooOldText - no next attempt, no "Root login failed" line.
function Test-Db02Utf8Stop($ast02) {
  if (-not $ast02) { return $false }
  $loginLoop = Find-FirstNode $ast02 { param($node) ($node -is [System.Management.Automation.Language.ForStatementAst]) -and $node.Body.Extent.Text.Contains("New-Cnf 'root'") }
  if (-not $loginLoop) { return $false }
  $probeIf = $loginLoop.Body.Find({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq '$rc -eq 0') }, $true)
  if (-not $probeIf) { return $false }
  $utfClause = @($probeIf.Clauses | Where-Object { $_.Item1.Extent.Text -eq 'Test-L2NoUtf8mb4 $out' }) | Select-Object -First 1
  if (-not $utfClause) { return $false }
  $utfBody = $utfClause.Item2
  $stopNode = $utfBody.Find({ param($inner) $inner -is [System.Management.Automation.Language.ThrowStatementAst] }, $true)
  $goneNode = $utfBody.Find({ param($inner) ($inner -is [System.Management.Automation.Language.CommandAst]) -and ($inner.GetCommandName() -eq 'Remove-Item') -and $inner.Extent.Text.Contains('-LiteralPath $cnf') }, $true)
  if (-not ($stopNode -and $goneNode)) { return $false }
  return (($goneNode.Extent.StartOffset -lt $stopNode.Extent.StartOffset) -and (-not $utfBody.Extent.Text.Contains('Root login failed')) -and $stopNode.Extent.Text.Contains('Get-L2TooOldText'))
}
# Review 04.12 (owner's quiz 3a): steps 02 / 02a - $goodDb = Get-L2DbUsable $dbList, then if (-not $goodDb) { throw (Get-L2TooOldText ...
# $null) }, both before the first Read-Host of the number ("Several database servers").
function Test-NoUsableFirst($stepTree) {
  if (-not $stepTree) { return $false }
  $usableSet = Find-FirstNode $stepTree { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$goodDb = Get-L2DbUsable $dbList') }
  $noneIf = Find-FirstNode $stepTree { param($node) Test-IfThrow $node '-not $goodDb' }
  $askNumber = Find-FirstNode $stepTree { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Read-Host') -and $node.Extent.Text.Contains('Several database servers') }
  if (-not ($usableSet -and $noneIf -and $askNumber)) { return $false }
  if (-not ($noneIf.Extent.Text.Contains('Get-L2TooOldText') -and $noneIf.Extent.Text.Contains('$null)'))) { return $false }
  return (($usableSet.Extent.EndOffset -lt $noneIf.Extent.StartOffset) -and ($noneIf.Extent.EndOffset -lt $askNumber.Extent.StartOffset))
}
# Review 04.12 (owner's quiz 2): step 02a - if ($dbPick.TooOld) { throw (Get-L2TooOldText ... $goodDb) } after the number is picked, before
# the Read-Host of the new password and before Stop-Service.
function Test-Db02aTooOldFirst($stepTree) {
  if (-not $stepTree) { return $false }
  $picked = Find-FirstNode $stepTree { param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Extent.Text -eq '$dbPick = $dbList[$pickNo - 1]') }
  $askPass = Find-FirstNode $stepTree { param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Read-Host') -and $node.Extent.Text.Contains('-AsSecureString') }
  $stopSvc = @(Find-CommandNodes $stepTree 'Stop-Service' | Sort-Object { $_.Extent.StartOffset }) | Select-Object -First 1
  $stopIf = Find-FirstNode $stepTree { param($node) Test-IfThrow $node '$dbPick.TooOld' }
  if (-not ($picked -and $askPass -and $stopSvc -and $stopIf)) { return $false }
  if (-not ($stopIf.Extent.Text.Contains('Get-L2TooOldText') -and $stopIf.Extent.Text.Contains('$goodDb)'))) { return $false }
  return (($stopIf.Extent.StartOffset -gt $picked.Extent.EndOffset) -and ($stopIf.Extent.EndOffset -lt [math]::Min($askPass.Extent.StartOffset, $stopSvc.Extent.StartOffset)))
}
# Review 04.12 (finding 4): every cmdlet on a temporary file takes -LiteralPath. Temporary files: variables assigned from an expression
# with $TmpDir or from New-Cnf, and the loop variable of foreach over $tmpFiles / $tmp. Returns the number of such cmdlets checked;
# -1 when one has no -LiteralPath (0 - none found, a failed check too).
function Get-TempLiteralCount($stepTree) {
  if (-not $stepTree) { return -1 }
  $tempNames = @{}
  foreach ($assign in @($stepTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.Right.Extent.Text.Contains('$TmpDir') -or $node.Right.Extent.Text.Contains('New-Cnf ')) }, $true))) { $tempNames[$assign.Left.VariablePath.UserPath] = $true }
  foreach ($loop in @($stepTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ForEachStatementAst]) -and ($node.Condition.Extent.Text -in '$tmpFiles', '$tmp') }, $true))) { $tempNames[$loop.Variable.VariablePath.UserPath] = $true }
  $cmdNames = @('Set-Content', 'Add-Content', 'Remove-Item', 'Test-Path', 'Get-Content', 'Out-File', 'Copy-Item', 'Move-Item', 'Clear-Content')
  $seenCount = 0
  foreach ($cmd in @($stepTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -in $cmdNames) }, $true))) {
    $onTemp = @($cmd.CommandElements | Select-Object -Skip 1 | Where-Object { ($_ -is [System.Management.Automation.Language.VariableExpressionAst]) -and $tempNames.ContainsKey($_.VariablePath.UserPath) })
    if ($onTemp.Count -eq 0) { continue }
    $seenCount++
    if (-not @($cmd.CommandElements | Where-Object { ($_ -is [System.Management.Automation.Language.CommandParameterAst]) -and ($_.ParameterName -eq 'LiteralPath') })) { return -1 }
  }
  return $seenCount
}
# The processes of the fake clients (exe files of the given folder, built by this harness) still alive.
function Get-FakeClientProcs($binDir) {
  $binPrefix = $binDir.TrimEnd('\') + '\'
  return @(Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($binPrefix, [StringComparison]::OrdinalIgnoreCase) })
}
# The PID a fake client wrote at its start (<exe>.pid), 0 when there is none yet (waits up to 3 s for it).
function Get-FakeClientPid($exePath) {
  $pidFile = "$exePath.pid"
  for ($waitPid = 0; ($waitPid -lt 30) -and (-not (Test-Path -LiteralPath $pidFile)); $waitPid++) { Start-Sleep -Milliseconds 100 }
  if (-not (Test-Path -LiteralPath $pidFile)) { return 0 }
  return [int]([IO.File]::ReadAllText($pidFile).Trim())
}
# A process of this number that runs the given exe (a reused number of another program does not count).
function Test-FakeClientAlive($exePath, $processNo) {
  if ($processNo -le 0) { return $false }
  $seen = Get-Process -Id $processNo -ErrorAction SilentlyContinue
  return [bool]($seen -and $seen.Path -and ($seen.Path -ieq $exePath))
}
# The body of a function of a script text as a script block; $null when the text does not parse or has no such function.
function Get-TextBody($scriptText, $functionName) {
  $textTree = Get-TextTree $scriptText
  if (-not $textTree) { return $null }
  $fn = $textTree.Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $functionName) }, $true)
  if (-not $fn) { return $null }
  return $fn.Body.GetScriptBlock()
}
# A copy of a text with the first $old replaced by $new; $null when $old is not there (the spoil did not apply).
function Edit-Spoil($source, $old, $new) {
  $at = $source.IndexOf($old)
  if ($at -lt 0) { return $null }
  return $source.Substring(0, $at) + $new + $source.Substring($at + $old.Length)
}
# 28.12 (ADR-2011): step 02 asks for the build zip only where it unpacks it; run on temporary folders: a server without the zip goes on,
# no server and no zip - the same stop as before.
function Test-Db02ZipGate($ast02) {
  $zipThrows = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.ThrowStatementAst]) -and $node.Extent.Text.Contains('Build zip not found') }, $true))
  $unpackIf = @($ast02.FindAll({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and ($node.Clauses[0].Item1.Extent.Text -eq "Test-Path (Join-Path `$Server 'game')") }, $true))
  if (($zipThrows.Count -ne 1) -or ($unpackIf.Count -ne 1) -or (-not $unpackIf[0].ElseClause)) { return $false }
  $elseExtent = $unpackIf[0].ElseClause.Extent
  if (($zipThrows[0].Extent.StartOffset -lt $elseExtent.StartOffset) -or ($zipThrows[0].Extent.EndOffset -gt $elseExtent.EndOffset)) { return $false }
  $gateDir = Join-Path ([IO.Path]::GetTempPath()) ("l2zipgate_" + [guid]::NewGuid().ToString('N'))
  [void][IO.Directory]::CreateDirectory((Join-Path $gateDir 'with\game'))
  $gateBlock = [scriptblock]::Create("param(`$Server, `$Build)`nfunction Log { }`n" + $unpackIf[0].Extent.Text)
  $gateSaid = @()
  try {
    foreach ($serverName in 'with', 'without') { try { & $gateBlock (Join-Path $gateDir $serverName) (Join-Path $gateDir 'none.zip'); $gateSaid += 'on' } catch { $gateSaid += "$($_.Exception.Message)" } }
  } finally { [IO.Directory]::Delete($gateDir, $true) }
  return (($gateSaid[0] -eq 'on') -and ($gateSaid[1] -like 'Build zip not found: *'))
}
# A spoiled copy is caught: it applied, still parses, and the check says no.
function Test-Caught($spoiled, $checkName) {
  if (-not $spoiled) { return $false }
  $spoiledTree = Get-TextTree $spoiled
  if (-not $spoiledTree) { return $false }
  return (-not (& $checkName $spoiledTree))
}

try {
  $readText = Get-Body (Join-Path $Root 'setup\00_wizard.ps1') 'Read-L2Text'
  $editHosts = Get-Body (Join-Path $Root 'setup\03_client.ps1') 'Update-L2HostsFile'
  $ascii = [Text.Encoding]::ASCII
  $marker = '# L2_Bot_Build local server'
  $names = @('l2authd.lineage2.com', 'l2testauthd.lineage2.com')

  "== Read-L2Text"
  $busy = Join-Path $Work 'step.log'
  [IO.File]::WriteAllText($busy, "line one`r`nSETUP 01 FINISHED`r`n")
  # A writer the way cmd.exe redirection holds a log: write access, others may only read.
  $writer = New-Object IO.FileStream($busy, [IO.FileMode]::Open, [IO.FileAccess]::Write, [IO.FileShare]::Read)
  $plainFails = $false
  try { [void][IO.File]::ReadAllText($busy) } catch { $plainFails = $true }
  Check 'a log held by a writer: the old ReadAllText fails (the bug is reproduced)' $plainFails
  $text = & $readText $busy
  Check 'a log held by a writer: Read-L2Text returns its text' ("$text".Contains('SETUP 01 FINISHED'))
  $writer.Dispose()
  $locked = New-Object IO.FileStream($busy, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $text = & $readText $busy
  Check 'a file held exclusively: $null, no exception' ($null -eq $text)
  $locked.Dispose()
  Check 'a missing file: $null' ($null -eq (& $readText (Join-Path $Work 'none.log')))
  Check 'an empty path: $null' ($null -eq (& $readText ''))
  $utf = Join-Path $Work 'utf.log'
  [IO.File]::WriteAllText($utf, ([string][char]0x0428 + [char]0x0430 + [char]0x0433), (New-Object Text.UTF8Encoding($false)))
  Check 'UTF-8 text is read as UTF-8' ((& $readText $utf) -eq ([string][char]0x0428 + [char]0x0430 + [char]0x0433))

  "== Update-L2HostsFile"
  $hosts = Join-Path $Work 'hosts'
  # A hosts file with bytes above 127 in a comment (a Cyrillic comment in cp1251) and no line end at the end.
  $original = [byte[]]($ascii.GetBytes("# Copyright (c) 1993-2009 Microsoft Corp.`r`n# ") + [byte[]](0xEF, 0xF0, 0xE8, 0xEC, 0xE5, 0xF0) + $ascii.GetBytes("`r`n127.0.0.1 localhost"))
  [IO.File]::WriteAllBytes($hosts, $original)
  & $editHosts $hosts $names $marker $false $Work
  $after = [IO.File]::ReadAllBytes($hosts)
  $afterText = [Text.Encoding]::GetEncoding(28591).GetString($after)
  Check 'add: both names are mapped to 127.0.0.1' (($afterText -split "`r?`n" | Where-Object { $_ -match '^127\.0\.0\.1 l2(test)?authd\.lineage2\.com # L2_Bot_Build' }).Count -eq 2)
  Check 'add: the bytes of the other lines are kept (comment above 127 too)' (Same ([byte[]]$after[0..($original.Length - 1)]) $original)
  Check 'add: the file ends with a line end' ($afterText.EndsWith("`r`n"))
  $backup = Get-ChildItem $Work -Filter 'hosts_before_*.txt' | Select-Object -First 1
  Check 'add: a copy of the file as it was is saved' ([bool]$backup -and (Same ([IO.File]::ReadAllBytes($backup.FullName)) $original))
  & $editHosts $hosts $names $marker $false $Work
  $twice = [Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes($hosts))
  Check 'add twice: still two lines of the project' (([regex]::Matches($twice, [regex]::Escape($marker))).Count -eq 2)
  & $editHosts $hosts $names $marker $true $Work
  $removed = [IO.File]::ReadAllBytes($hosts)
  Check 'remove: the file is the original plus a line end' (Same $removed ([byte[]]($original + [byte[]](13, 10))))

  $bom = Join-Path $Work 'hosts_bom'
  [IO.File]::WriteAllBytes($bom, [byte[]]([byte[]](0xEF, 0xBB, 0xBF) + $ascii.GetBytes("127.0.0.1 localhost`r`n`r`n`r`n")))
  & $editHosts $bom $names $marker $false $Work
  $bomAfter = [IO.File]::ReadAllBytes($bom)
  Check 'a UTF-8 mark at the start is dropped, empty lines at the end too' ($ascii.GetString($bomAfter).StartsWith("127.0.0.1 localhost`r`n127.0.0.1 l2authd"))

  $empty = Join-Path $Work 'hosts_empty'
  [IO.File]::WriteAllBytes($empty, (New-Object byte[] 0))
  & $editHosts $empty $names $marker $false $Work
  Check 'an empty hosts file: two lines of the project' (($ascii.GetString([IO.File]::ReadAllBytes($empty)) -split "`r`n" | Where-Object { $_ }).Count -eq 2)

  # Held by another program for two seconds - the write waits and passes (the second PC, 01.12: passed on the next run).
  $held = Join-Path $Work 'hosts_held'
  [IO.File]::WriteAllBytes($held, $ascii.GetBytes("127.0.0.1 localhost`r`n"))
  $flag = Join-Path $Work 'held.flag'
  $holder = Start-Job -ArgumentList $held, $flag -ScriptBlock { param($path, $ready) $s = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read); [IO.File]::WriteAllText($ready, 'held'); Start-Sleep -Milliseconds 2500; $s.Dispose() }
  for ($wait = 0; ($wait -lt 150) -and (-not (Test-Path -LiteralPath $flag)); $wait++) { Start-Sleep -Milliseconds 100 }
  $script:LogLines = @()
  & $editHosts $held $names $marker $false $Work
  Check 'held for a moment: written after waiting' (([regex]::Matches($ascii.GetString([IO.File]::ReadAllBytes($held)), [regex]::Escape($marker))).Count -eq 2)
  Check 'held for a moment: the log says the file was busy' ([bool]($script:LogLines | Where-Object { $_ -match 'hosts is busy \(attempt 1 of 5: IOException\)' }))
  Remove-Job $holder -Force

  # Held all the time - an error that names the stage and the kind, the file stays as it was.
  $stuck = Join-Path $Work 'hosts_stuck'
  $stuckBytes = $ascii.GetBytes("127.0.0.1 localhost`r`n")
  [IO.File]::WriteAllBytes($stuck, $stuckBytes)
  $keep = New-Object IO.FileStream($stuck, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  $message = ''
  try { & $editHosts $stuck $names $marker $false $Work } catch { $message = "$($_.Exception.Message)" }
  $keep.Dispose()
  Check 'held all the time: the error names the stage and IOException' ($message -match "^hosts file, stage 'write hosts': IOException - ")
  Check 'held all the time: the file is untouched' (Same ([IO.File]::ReadAllBytes($stuck)) $stuckBytes)

  $message = ''
  try { & $editHosts (Join-Path $Work 'no_such_hosts') $names $marker $false $Work } catch { $message = "$($_.Exception.Message)" }
  Check 'no hosts file: the error names the stage read hosts' ($message -match "^hosts file, stage 'read hosts': FileNotFoundException - ")

  "== Get-L2DbUrl"
  $dbUrl = Get-Body (Join-Path $Root 'setup\05_admin.ps1') 'Get-L2DbUrl'
  # A made-up config like the second PC's (01.12): an address without a port in a comment above the URL line on 3307.
  $ini = "# Database URL`r`n# Example: jdbc:mariadb://localhost/l2jmobiusinterlude?useUnicode=true`r`nURL = jdbc:mariadb://localhost:3307/l2jmobiusinterlude?useUnicode=true&characterEncoding=utf-8`r`nLogin = test`r`n"
  $old = [regex]::Match($ini, 'jdbc:(?:mysql|mariadb)://([^/:\s]+)(?::(\d+))?/([A-Za-z0-9_]+)')
  Check 'a comment with an address above the URL line: the old match takes the comment, no port (the bug is reproduced)' ($old.Success -and (-not $old.Groups[2].Success))
  $got = & $dbUrl $ini
  Check 'a comment with an address above the URL line: port 3307, localhost, l2jmobiusinterlude' (($got.Port -eq 3307) -and ($got.Server -eq 'localhost') -and ($got.Database -eq 'l2jmobiusinterlude'))
  $got = & $dbUrl "URL = jdbc:mysql://localhost/l2jmobiusinterlude?useUnicode=true`r`n"
  Check 'no port in the URL line: 3306' (($got.Port -eq 3306) -and ($got.Server -eq 'localhost'))
  $got = & $dbUrl "Login = test`r`nURL=jdbc:mysql://127.0.0.1:3310/l2test`nPassword = x`n"
  Check 'no spaces, LF line ends: 127.0.0.1, 3310, l2test' (($got.Port -eq 3310) -and ($got.Server -eq '127.0.0.1') -and ($got.Database -eq 'l2test'))
  Check 'only a comment with an address, no URL line: $null' ($null -eq (& $dbUrl "# jdbc:mariadb://localhost/l2jmobiusinterlude`r`n"))

  "== Step 19 (04.12): version without ProductVersion, TooOld, the recommended one, setup\tmp (functions parsed, made-up lists)"
  $file19 = Join-Path $Root 'setup\19_find_mariadb.ps1'
  $text19 = [IO.File]::ReadAllText($file19) -replace '\r?\n', "`r`n"
  $verText = Get-Body $file19 'Get-L2DbVersionText'
  $tooOld = Get-Body $file19 'Test-L2DbTooOld'
  $pickBest = Get-Body $file19 'Select-L2DbRecommended'
  $tempDirFn = Get-Body $file19 'Get-L2TempDir'
  $asciiOnly = { param($fileBytes) -not ($fileBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1) }
  $bytes19 = [IO.File]::ReadAllBytes($file19)
  Check 'step 19: ASCII only' (& $asciiOnly $bytes19)
  Check 'ASCII caught: one Cyrillic letter (UTF-8) at the end' (-not (& $asciiOnly ([byte[]]($bytes19 + [byte[]](0xD0, 0x90)))))
  # The lines of "--version" of real clients and an install folder (the tester's PC, 04.12: MySQL 5.1 with an empty ProductVersion).
  $verCases = @(
    @('mysql  Ver 14.14 Distrib 5.1.73, for Win32 (ia32)', '5.1.73'),
    @('mysql  Ver 15.1 Distrib 10.6.16-MariaDB, for Win64 (AMD64)', '10.6.16'),
    @('mariadb from 12.0.2-MariaDB, client 15.2 for Win64 (AMD64)', '12.0.2'),
    @('mysql  Ver 8.0.36 for Win64 on x86_64 (MySQL Community Server - GPL)', '8.0.36'),
    @('C:\Program Files\MySQL\MySQL Server 5.1', '5.1'),
    @('C:\Program Files\MariaDB 12.0', '12.0'),
    @('', ''),
    @('mysql.exe: unknown option', ''))
  foreach ($verCase in $verCases) {
    $gotVer = "$(& $verText $verCase[0])"
    Check "version of '$($verCase[0])': '$($verCase[1])' (got '$gotVer')" ($gotVer -eq $verCase[1])
  }
  foreach ($oldCase in @(@('5.1', $true), @('5.1.73', $true), @('5.5.2', $true), @('5.0', $true), @('5.5.3', $false), @('5.5', $false), @('10.6.16', $false), @('12.0.2', $false), @('8.0.36', $false), @('', $false), @('unknown', $false))) {
    $gotOld = & $tooOld $oldCase[0]
    Check "TooOld '$($oldCase[0])': $($oldCase[1]) (got $gotOld)" (($gotOld -is [bool]) -and ($gotOld -eq $oldCase[1]))
  }
  $fakeDb = { param($product, $version, $portNo, $answers) [pscustomobject]@{ Product = $product; Version = $version; Dir = "C:\x\$product $version"; Client = "C:\x\$product $version\bin\mysql.exe"; Port = $portNo; Answers = $answers; Tested = (($product -eq 'MariaDB') -and ($version -match '^12\.')); TooOld = [bool](& $tooOld $version); Recommended = $false } }
  $onlyOld = @(& $fakeDb 'MySQL' '5.1' 3306 $true)
  $oldAndNew = @((& $fakeDb 'MySQL' '5.1' 3306 $true), (& $fakeDb 'MariaDB' '13.1.2' 3307 $true))
  $oldAndSilent = @((& $fakeDb 'MySQL' '5.1' 3306 $true), (& $fakeDb 'MariaDB' '12.0.2' 3307 $false))
  Check 'recommended of [MySQL 5.1 on 3306, answers]: none' ($null -eq (& $pickBest $onlyOld))
  $gotBest = & $pickBest $oldAndNew
  Check 'recommended of [MySQL 5.1 3306 + MariaDB 13.1.2 3307, both answer]: MariaDB 13.1.2' ($gotBest -and ($gotBest.Product -eq 'MariaDB') -and ($gotBest.Version -eq '13.1.2'))
  $gotBest = & $pickBest $oldAndSilent
  Check 'recommended of [MySQL 5.1 answers + MariaDB 12.0.2 silent]: MariaDB (a silent one before a too old one)' ($gotBest -and ($gotBest.Product -eq 'MariaDB'))
  $gotBest = & $pickBest @((& $fakeDb 'MariaDB' '10.6.16' 3306 $true), (& $fakeDb 'MariaDB' '12.0.2' 3307 $true))
  Check 'recommended of [MariaDB 10.6.16 + 12.0.2, both answer]: 12.0.2 (the tested one; the old order kept)' ($gotBest -and ($gotBest.Version -eq '12.0.2'))
  $mariaWired = { param($t) [bool]$t -and $t.Contains('TooOld = (Test-L2DbTooOld $version)') -and $t.Contains('$best = Select-L2DbRecommended $list') -and ($t.IndexOf('elseif ($item.TooOld)') -gt $t.IndexOf("`$item.Note = if (-not `$item.Client)")) -and ($t.IndexOf('elseif ($item.TooOld)') -lt $t.IndexOf('elseif (-not $item.Service)')) }
  Check 'Get-L2MariaDb: TooOld by Test-L2DbTooOld, the recommended one by Select-L2DbRecommended, a TooOld note before the others' (& $mariaWired $text19)
  Check 'Get-L2MariaDb caught: TooOld always $false' (-not (& $mariaWired (Edit-Spoil $text19 'TooOld = (Test-L2DbTooOld $version)' 'TooOld = $false')))
  Check 'Get-L2MariaDb caught: the TooOld note after "no service"' (-not (& $mariaWired ([regex]::new('(?m)^      elseif \(\$item\.TooOld\) [^\r\n]*\r\n').Replace($text19, '', 1) + "`r`n# elseif (`$item.TooOld)")))
  $noFilter = Get-TextBody (Edit-Spoil $text19 ' -and (-not $_.TooOld)' '') 'Select-L2DbRecommended'
  Check 'recommended caught: without the TooOld filter MySQL 5.1 is recommended on [MySQL 5.1]' ($noFilter -and ((& $noFilter $onlyOld).Version -eq '5.1'))
  Check 'recommended caught: without the TooOld filter MySQL 5.1 (answers) wins over a silent MariaDB 12' ($noFilter -and ((& $noFilter $oldAndSilent).Version -eq '5.1'))
  $oldPivot = Get-TextBody (Edit-Spoil $text19 '[version]::new(5, 5, 3)' '[version]::new(5, 1, 0)') 'Test-L2DbTooOld'
  Check 'TooOld caught: the bound 5.1.0 instead of 5.5.3 - 5.1.73 is not old' ($oldPivot -and (-not (& $oldPivot '5.1.73')))
  $verSpoiled = Get-TextBody (Edit-Spoil $text19 '"\bDistrib\s+$verNumber", ' '') 'Get-L2DbVersionText'
  Check 'version caught: without Distrib the MySQL 5.1 line gives 14.14' ($verSpoiled -and ((& $verSpoiled 'mysql  Ver 14.14 Distrib 5.1.73, for Win32 (ia32)') -eq '14.14'))
  # 05.12 (owner's quiz): the start time of a process (Get-L2ProcessStamp) - this one, as .NET tells it here; a spoiled format must differ.
  $stampFn = Get-Body $file19 'Get-L2ProcessStamp'
  Set-Item function:Get-L2ProcessStamp $stampFn
  $stampOfFn = Get-Body $file19 'Get-L2StampOf'
  Set-Item function:Get-L2StampOf $stampOfFn
  $ownStamp = [Diagnostics.Process]::GetCurrentProcess().StartTime.ToUniversalTime().ToString('yyyyMMddHHmmssfff', [Globalization.CultureInfo]::InvariantCulture)
  $gotStamp = & $stampFn $PID
  Check "Get-L2ProcessStamp of this process: its UTC start time, 17 digits (got '$gotStamp')" (($gotStamp -eq $ownStamp) -and ($gotStamp -match '^\d{17}$'))
  $shortStamp = Get-TextBody (Edit-Spoil $text19 "ToString('yyyyMMddHHmmssfff'," "ToString('yyyyMMddHHmmss',") 'Get-L2StampOf'
  $shortGot = ''
  if ($shortStamp) { Set-Item function:Get-L2StampOf $shortStamp; $shortGot = & $stampFn $PID; Set-Item function:Get-L2StampOf $stampOfFn }
  Check "Get-L2ProcessStamp caught: the milliseconds dropped from the format (got '$shortGot')" ($shortStamp -and ($shortGot -ne $ownStamp))
  # 05.12 (third review): Get-L2StampOf on stand-in process objects - get_StartTime() that throws (no access) - $null; a known time - its
  # UTC string. The spoil of the "not readable" branch must say '' (gone) instead.
  $noAccessProc = New-Object psobject
  $noAccessProc | Add-Member -MemberType ScriptMethod -Name get_StartTime -Value { throw (New-Object ComponentModel.Win32Exception 5) }
  $knownProc = New-Object psobject
  $knownProc | Add-Member -MemberType ScriptMethod -Name get_StartTime -Value { [datetime]::new(2026, 12, 5, 10, 11, 12, 345, [DateTimeKind]::Utc) }
  $stampOfOk = { param($fn) ($null -eq (& $fn $noAccessProc)) -and ((& $fn $knownProc) -eq '20261205101112345') }
  Check 'Get-L2StampOf: a start time that cannot be read (Win32Exception) - $null; a known one - 20261205101112345' (& $stampOfOk $stampOfFn)
  Check 'Get-L2StampOf caught: a start time that cannot be read taken as gone' (-not (& $stampOfOk (Get-TextBody (Edit-Spoil $text19 '} catch [InvalidOperationException] { return '''' } catch { return $null }' '} catch [InvalidOperationException] { return '''' } catch { return '''' }') 'Get-L2StampOf')))
  # Get-L2TempDir: <setup>\tmp\<step>_<PID>_<start> made in the given setup folder; a dot-sourced copy without a folder takes the folder of the file.
  $runName = "02_${PID}_$ownStamp"
  $fakeSetup = Join-Path $Work 'tmp19\setup'
  New-Item -ItemType Directory -Force -Path $fakeSetup | Out-Null
  $makesTmp = { param($dirFn, $setupDir) $made = & $dirFn '02' $setupDir; ($made -eq (Join-Path $setupDir "tmp\$runName")) -and (Test-Path -LiteralPath $made -PathType Container) }
  Check "Get-L2TempDir '02': returns <setup>\tmp\02_<PID>_<start> of this process and makes it" (& $makesTmp $tempDirFn $fakeSetup)
  $noMake = Get-TextBody (Edit-Spoil $text19 '  [void][IO.Directory]::CreateDirectory($tempFolder)' '') 'Get-L2TempDir'
  $fakeSetup2 = Join-Path $Work 'tmp19b\setup'
  New-Item -ItemType Directory -Force -Path $fakeSetup2 | Out-Null
  Check 'Get-L2TempDir caught: the folder not made' ($noMake -and (-not (& $makesTmp $noMake $fakeSetup2)))
  $fakeSetup3 = Join-Path $Work 'tmp19c\setup'
  New-Item -ItemType Directory -Force -Path $fakeSetup3 | Out-Null
  $noStart = Get-TextBody (Edit-Spoil $text19 '"${StepLabel}_${PID}_$ownStart"' '"${StepLabel}_${PID}"') 'Get-L2TempDir'
  Check 'Get-L2TempDir caught: the name without the start time (a reused PID would look alive)' ($noStart -and (-not (& $makesTmp $noStart $fakeSetup3)))
  $labelsOk = { param($dirFn) $got05 = & $dirFn '05' $fakeSetup; $got02a = & $dirFn '02a' $fakeSetup; $badThrows = $false; try { $null = & $dirFn '..\x' $fakeSetup } catch { $badThrows = $true }; ($got05 -eq (Join-Path $fakeSetup "tmp\05_${PID}_$ownStamp")) -and ($got02a -eq (Join-Path $fakeSetup "tmp\02a_${PID}_$ownStamp")) -and $badThrows }
  Check "Get-L2TempDir: '05' / '02a' - their own folders; a label with '..\' throws" (& $labelsOk $tempDirFn)
  Check 'Get-L2TempDir caught: the label check removed' (-not (& $labelsOk (Get-TextBody (Edit-Spoil $text19 "if (`$StepLabel -notmatch '^[0-9A-Za-z]+$') { throw" "if (`$false) { throw") 'Get-L2TempDir')))
  $gotTmp = Join-Path $fakeSetup "tmp\$runName"
  $tmpProbe = Join-Path $gotTmp 'probe.txt'
  $keepsFiles = { param($dirFn) [IO.File]::WriteAllText($tmpProbe, 'x', $ascii); ((& $dirFn '02' $fakeSetup) -eq $gotTmp) -and (Test-Path -LiteralPath $tmpProbe) }
  Check 'Get-L2TempDir: a second call - the same folder, its files kept' (& $keepsFiles $tempDirFn)
  $wipes = Get-TextBody (Edit-Spoil $text19 '  [void][IO.Directory]::CreateDirectory($tempFolder)' '  if ([IO.Directory]::Exists($tempFolder)) { [IO.Directory]::Delete($tempFolder, $true) }; [void][IO.Directory]::CreateDirectory($tempFolder)') 'Get-L2TempDir'
  Check 'Get-L2TempDir caught: a second call that makes the folder anew (its files gone)' ($wipes -and (-not (& $keepsFiles $wipes)))
  $dotSetup = Join-Path $Work 'dot19\setup'
  New-Item -ItemType Directory -Force -Path $dotSetup | Out-Null
  Copy-Item -LiteralPath $file19 -Destination $dotSetup -Force
  $dotGot = & { param($copyFile) . $copyFile; Get-L2TempDir '02' } (Join-Path $dotSetup '19_find_mariadb.ps1')
  Check "Get-L2TempDir dot-sourced, no folder: the folder of the file + tmp\$runName" (($dotGot -eq (Join-Path $dotSetup "tmp\$runName")) -and (Test-Path -LiteralPath $dotGot -PathType Container))
  $dotSpoiled = Join-Path $Work 'dot19s\setup'
  New-Item -ItemType Directory -Force -Path $dotSpoiled | Out-Null
  [IO.File]::WriteAllText((Join-Path $dotSpoiled '19_find_mariadb.ps1'), (Edit-Spoil $text19 '} else { $PSScriptRoot }' '} else { (Join-Path $PSScriptRoot ''other'') }'), $ascii)
  $dotBad = & { param($copyFile) . $copyFile; Get-L2TempDir '02' } (Join-Path $dotSpoiled '19_find_mariadb.ps1')
  Check 'Get-L2TempDir dot-sourced caught: another folder than the one of the file' ($dotBad -and ($dotBad -ne (Join-Path $dotSpoiled "tmp\$runName")))
  $dotNetOnly = { param($fnBody) [bool]$fnBody -and $fnBody.ToString().Contains('[IO.Directory]::CreateDirectory') -and (-not ($fnBody.ToString() -match '\$env:TEMP|GetTempPath|New-Item')) }
  Check 'Get-L2TempDir: .NET only, no TEMP' (& $dotNetOnly (Get-Body $file19 'Get-L2TempDir'))
  Check 'Get-L2TempDir .NET caught: New-Item instead of CreateDirectory' (-not (& $dotNetOnly (Get-TextBody (Edit-Spoil $text19 '[void][IO.Directory]::CreateDirectory($tempFolder)' 'New-Item -ItemType Directory -Force -Path $tempFolder | Out-Null') 'Get-L2TempDir')))

  # Review 04.12 / 05.12 (owner's quiz): the client's --version. The fake clients are exe files built here with Add-Type (no package
  # loaded): mysql.exe prints the line of MySQL 5.1; hang.exe (the same exe under another name) sleeps 30 s. Each writes <exe>.pid.
  Set-Item function:Get-L2DbVersionText $verText
  $versionLineFn = Get-Body $file19 'Get-L2DbClientVersionLine'
  Set-Item function:Get-L2DbClientVersionLine $versionLineFn
  $fakeBin = Join-Path $Work 'fakeclient\bin'
  New-Item -ItemType Directory -Force -Path $fakeBin | Out-Null
  $fakeSource = @'
using System;
using System.Diagnostics;
using System.IO;
public static class L2FakeDbClient {
  public static int Main(string[] args) {
    string self = Process.GetCurrentProcess().MainModule.FileName;
    File.WriteAllText(self + ".pid", Process.GetCurrentProcess().Id.ToString());
    if (Path.GetFileNameWithoutExtension(self).StartsWith("hang", StringComparison.OrdinalIgnoreCase)) { System.Threading.Thread.Sleep(30000); return 0; }
    Console.WriteLine("mysql  Ver 14.14 Distrib 5.1.73, for Win32 (ia32)");
    return 0;
  }
}
'@
  $fake51 = Join-Path $fakeBin 'mysql.exe'
  Add-Type -TypeDefinition $fakeSource -OutputAssembly $fake51 -OutputType ConsoleApplication
  $fakeHang = Join-Path $fakeBin 'hang.exe'
  Copy-Item -LiteralPath $fake51 -Destination $fakeHang -Force
  $gotLine = Get-L2DbClientVersionLine $fake51 5000
  Check "--version of a fake MySQL 5.1 client (exe): its line (got '$gotLine')" ($gotLine -eq 'mysql  Ver 14.14 Distrib 5.1.73, for Win32 (ia32)')
  $outLost = Get-TextBody (Edit-Spoil $text19 'return ("$($verOutTask.Result) $($verErrTask.Result)").Trim()' 'return ("$($verErrTask.Result)").Trim()') 'Get-L2DbClientVersionLine'
  Check '--version caught: the standard output not read' ($outLost -and ((& $outLost $fake51 5000) -eq ''))
  $missingClient = Join-Path $fakeBin 'none.exe'
  Check '--version of a missing client: empty' ((Get-L2DbClientVersionLine $missingClient 1000) -eq '')
  # Spoil: no check for a missing file and the error of the start returned - the missing client gives the error text, not ''.
  $missingSpoiled = Get-TextBody (Edit-Spoil (Edit-Spoil $text19 "if (-not `$ClientExe -or -not (Test-Path -LiteralPath `$ClientExe)) { return '' }" "if (-not `$ClientExe) { return '' }") "} catch { return '' } finally { if (`$verProc)" "} catch { return `"`$(`$_.Exception.Message)`" } finally { if (`$verProc)") 'Get-L2DbClientVersionLine'
  Check '--version of a missing client caught: no file check, the start error returned' ($missingSpoiled -and ((& $missingSpoiled $missingClient 1000) -ne ''))
  $hangWatch = [Diagnostics.Stopwatch]::StartNew()
  $gotHang = Get-L2DbClientVersionLine $fakeHang 800
  $hangWatch.Stop()
  $hangPid = Get-FakeClientPid $fakeHang
  $hangLeft = Test-FakeClientAlive $fakeHang $hangPid
  Check "a hung client (exe): '' in at most 800 + 2500 ms, its process (PID $hangPid) gone ($([int]$hangWatch.ElapsedMilliseconds) ms, alive $hangLeft)" (($gotHang -eq '') -and ($hangWatch.ElapsedMilliseconds -lt 3300) -and ($hangPid -gt 0) -and (-not $hangLeft))
  $treeKill = { param($t) [bool]$t -and (-not ($t -match '(?i)taskkill\.exe|/T /F')) -and $t.Contains('try { $verProc.Kill() } catch { }') }
  Check 'a hung client: only the process itself is killed - no taskkill /T in Get-L2DbClientVersionLine' (& $treeKill $versionLineFn.ToString())
  $treeSpoil = Get-TextBody (Edit-Spoil $text19 'try { $verProc.Kill() } catch { }' 'try { Start-Process -FilePath taskkill.exe -ArgumentList "/T /F /PID $($verProc.Id)" -WindowStyle Hidden -Wait } catch { }; try { $verProc.Kill() } catch { }') 'Get-L2DbClientVersionLine'
  Check 'no tree kill caught: taskkill /T back' ($treeSpoil -and (-not (& $treeKill $treeSpoil.ToString())))
  [IO.File]::Delete("$fakeHang.pid")
  $noKill = Get-TextBody (Edit-Spoil $text19 'try { $verProc.Kill() } catch { }' '') 'Get-L2DbClientVersionLine'
  $spoiledPid = 0
  $spoiledLeft = $false
  if ($noKill) { $null = & $noKill $fakeHang 800; $spoiledPid = Get-FakeClientPid $fakeHang; $spoiledLeft = Test-FakeClientAlive $fakeHang $spoiledPid }
  Check "a hung client caught: without Kill() its process (PID $spoiledPid) stays" $spoiledLeft
  # The spoiled run left its fixture - this harness kills it (only an exe of its own folder; the finally below does it too).
  foreach ($leftClient in @(Get-FakeClientProcs $fakeBin)) { try { $leftClient.Kill(); [void]$leftClient.WaitForExit(3000) } catch { } }
  Check 'a hung client: nothing of the fixture left at the end' ((Get-FakeClientProcs $fakeBin).Count -eq 0)

  # Review 04.12: the order of the sources of a version - ProductVersion, then --version, then the folder name.
  $installVer = Get-Body $file19 'Get-L2DbInstallVersion'
  $verOrder = { param($fn) ((& $fn '10.6.16.0' $fake51 'C:\x\MySQL Server 5.0') -eq '10.6.16') -and ((& $fn '' $fake51 'C:\x\MySQL Server 5.0') -eq '5.1.73') -and ((& $fn '' '' 'C:\x\MySQL Server 5.0') -eq '5.0') -and ((& $fn '' (Join-Path $fakeBin 'none.exe') 'C:\x\MySQL Server 5.0') -eq '5.0') }
  Check 'install version: ProductVersion 10.6.16.0 first; empty - the client 5.1.73; no client - the folder 5.0' (& $verOrder $installVer)
  Check 'install version caught: ProductVersion skipped' (-not (& $verOrder (Get-TextBody (Edit-Spoil $text19 '  if ($ProductVersion -match ' '  if ($false -and $ProductVersion -match ') 'Get-L2DbInstallVersion')))
  Check 'install version caught: the client never asked' (-not (& $verOrder (Get-TextBody (Edit-Spoil $text19 '$fromClient = if ($ClientExe) {' '$fromClient = if ($false) {') 'Get-L2DbInstallVersion')))

  # 05.12 (owner's quizzes): is a run alive - on made-up values (the name and the start time of the process under the folder's PID).
  $aliveFn = Get-Body $file19 'Test-L2RunAlive'
  $aliveOk = {
    param($fn)
    $runAt = '20261205101010123'
    return (((& $fn $runAt '' '') -eq $false) -and ((& $fn $runAt 'powershell' $runAt) -eq $true) -and ((& $fn $runAt 'powershell' $null) -eq $true) -and
      ((& $fn $runAt 'powershell' '20261205101010124') -eq $false) -and ((& $fn $runAt 'System' $null) -eq $false) -and ((& $fn $runAt 'svchost' $runAt) -eq $false))
  }
  Check 'Test-L2RunAlive: no process - gone; powershell + same start - alive; powershell + not readable - alive; powershell + other start - gone; System / svchost (not readable / same start) - gone' (& $aliveOk $aliveFn)
  Check 'Test-L2RunAlive caught: the name not compared (a service under the number keeps the folder)' (-not (& $aliveOk (Get-TextBody (Edit-Spoil $text19 "if (`$SeenName -ne 'powershell') { return `$false }" '') 'Test-L2RunAlive')))
  Check 'Test-L2RunAlive caught: powershell + not readable taken as gone' (-not (& $aliveOk (Get-TextBody (Edit-Spoil $text19 'if ($null -eq $SeenStamp) { return $true }' 'if ($null -eq $SeenStamp) { return $false }') 'Test-L2RunAlive')))
  Check 'Test-L2RunAlive caught: the start time not compared (a reused PID alive)' (-not (& $aliveOk (Get-TextBody (Edit-Spoil $text19 'return ("$SeenStamp" -eq $FolderStamp)' 'return $true') 'Test-L2RunAlive')))
  Check 'Test-L2RunAlive caught: the start time compared the wrong way (the same start gone)' (-not (& $aliveOk (Get-TextBody (Edit-Spoil $text19 'return ("$SeenStamp" -eq $FolderStamp)' 'return ("$SeenStamp" -ne $FolderStamp)') 'Test-L2RunAlive')))
  Set-Item function:Test-L2RunAlive $aliveFn
  # Get-L2ProcessStamp / Get-L2ProcessName of an ended process - the fake client (mysql.exe) ran above and wrote its PID - of this one and
  # of the System process 4: its name is read without a handle in any case; its start time - not without elevation ($null), maybe with it.
  $endedPid = Get-FakeClientPid $fake51
  $endedOk = { param($fn) ($endedPid -gt 0) -and (-not (Test-FakeClientAlive $fake51 $endedPid)) -and ("$(& $fn $endedPid)" -eq '') -and ($null -ne (& $fn $endedPid)) }
  Check "Get-L2ProcessStamp of an ended process (PID $endedPid): ''" (& $endedOk $stampFn)
  Check 'Get-L2ProcessStamp caught: no process taken as not readable' (-not (& $endedOk (Get-TextBody (Edit-Spoil $text19 'catch [ArgumentException] { return '''' } catch { return $null }' 'catch [ArgumentException] { return $null } catch { return $null }') 'Get-L2ProcessStamp')))
  $nameFn = Get-Body $file19 'Get-L2ProcessName'
  $namesOk = { param($fn) ((& $fn $PID) -eq 'powershell') -and ((& $fn 4) -eq 'System') -and ("$(& $fn $endedPid)" -eq '') }
  Check "Get-L2ProcessName: this harness - powershell; PID 4 - System; the ended PID $endedPid - ''" (& $namesOk $nameFn)
  Check 'Get-L2ProcessName caught: no process named powershell' (-not (& $namesOk (Get-TextBody (Edit-Spoil $text19 'GetProcessById($ProcessNo) } catch { return '''' }' 'GetProcessById($ProcessNo) } catch { return ''powershell'' }') 'Get-L2ProcessName')))
  $elevated = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
  $systemStamp = & $stampFn 4
  $systemCase = if ($null -eq $systemStamp) { 'its start time not readable ($null)' } else { "its start time readable ('$systemStamp')" }
  Check "PID 4 (System), $(if ($elevated) { 'elevated' } else { 'not elevated' }): name System, $systemCase - either way gone for Test-L2RunAlive" ((($null -eq $systemStamp) -or ("$systemStamp" -match '^\d{17}$')) -and ($elevated -or ($null -eq $systemStamp)) -and (-not (& $aliveFn $ownStamp (& $nameFn 4) $systemStamp)))
  Set-Item function:Get-L2ProcessName $nameFn
  # Clear-L2TempDir on a made-up setup\tmp. Ended runs - a PID of the ended fake client, this PID with another start (the number reused),
  # PID 4 (the number went to the System process); live - this process under another label; unreadable - stand-ins say powershell and
  # $null for one number; other kinds; a link.
  $realStamp = $stampFn
  $realName = $nameFn
  $unreadableNo = 2147483644
  $stampStandIn = { param([int]$ProcessNo) if ($ProcessNo -eq 2147483644) { return $null }; return (& $realStamp $ProcessNo) }.GetNewClosure()
  $nameStandIn = { param([int]$ProcessNo) if ($ProcessNo -eq 2147483644) { return 'powershell' }; return (& $realName $ProcessNo) }.GetNewClosure()
  Set-Item function:Get-L2ProcessStamp $stampStandIn
  Set-Item function:Get-L2ProcessName $nameStandIn
  $clearFn = Get-Body $file19 'Clear-L2TempDir'
  $clearRoot = Join-Path $Work 'clear19\setup\tmp'
  $linkTarget = Join-Path $Work 'clear19\linked'
  $clearRun = {
    param($fn, $ownName = $runName)
    if ([IO.Directory]::Exists($clearRoot)) { foreach ($oldLink in [IO.Directory]::GetDirectories($clearRoot)) { if (([IO.File]::GetAttributes($oldLink) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { [IO.Directory]::Delete($oldLink) } }; [IO.Directory]::Delete($clearRoot, $true) }
    $layout = [ordered]@{
      own = $ownName; live = "05_${PID}_$ownStamp"; unreadable = "02a_${unreadableNo}_$ownStamp"; ended = "02_${endedPid}_$ownStamp"
      reused = "05_${PID}_20000101000000000"; system = "02a_4_$(if ($systemStamp) { $systemStamp } else { $ownStamp })"; shortStamp = "02_${endedPid}_123"; noPid = '02_abc_20000101000000000'; other = 'notes'
    }
    foreach ($kind in $layout.Keys) { [void][IO.Directory]::CreateDirectory((Join-Path $clearRoot "$($layout[$kind])\inner")); [IO.File]::WriteAllText((Join-Path $clearRoot "$($layout[$kind])\l2cnf_x.cnf"), 'x', $ascii) }
    [void][IO.Directory]::CreateDirectory($linkTarget)
    [IO.File]::WriteAllText((Join-Path $linkTarget 'keep.txt'), 'x', $ascii)
    $linkPath = Join-Path $clearRoot "02_${endedPid}_20000101000000001"
    New-Item -ItemType Junction -Path $linkPath -Value $linkTarget | Out-Null
    foreach ($topName in 'old.cnf', 'fresh.cnf') { [IO.File]::WriteAllText((Join-Path $clearRoot $topName), 'x', $ascii) }
    [IO.File]::SetLastWriteTime((Join-Path $clearRoot 'old.cnf'), [DateTime]::Now.AddHours(-2))
    $cleared = & $fn (Join-Path $clearRoot $layout.own) 60
    $seen = @{}
    foreach ($kind in $layout.Keys) { $seen[$kind] = Test-Path -LiteralPath (Join-Path $clearRoot "$($layout[$kind])\l2cnf_x.cnf") }
    return [pscustomobject]@{
      Ok = ($seen.own -and $seen.live -and $seen.unreadable -and (-not $seen.ended) -and (-not $seen.reused) -and (-not $seen.system) -and (-not (Test-Path -LiteralPath (Join-Path $clearRoot $layout.ended))) -and $seen.shortStamp -and $seen.noPid -and $seen.other -and
        (Test-Path -LiteralPath $linkPath) -and (Test-Path -LiteralPath (Join-Path $linkTarget 'keep.txt')) -and
        (-not (Test-Path -LiteralPath (Join-Path $clearRoot 'old.cnf'))) -and (Test-Path -LiteralPath (Join-Path $clearRoot 'fresh.cnf')) -and
        ($cleared.Folders -eq 3) -and ($cleared.Files -eq 1) -and (@($cleared.Failed).Count -eq 0))
      Seen = (($layout.Keys | ForEach-Object { "$_=$($seen[$_])" }) -join ' ') + " folders=$($cleared.Folders) files=$($cleared.Files)"
    }
  }
  $clearGood = & $clearRun $clearFn
  Check "Clear-L2TempDir: ended runs (gone PID, reused PID, PID of the System process) removed whole; own / live / unreadable powershell / other kinds / a link kept; a top file 2 h old removed, a fresh one kept ($($clearGood.Seen))" $clearGood.Ok
  $clearSpoils = @(
    @('the run not looked at (a live folder removed)', 'if (Test-L2RunAlive $folderStart (Get-L2ProcessName $runNo) (Get-L2ProcessStamp $runNo)) { continue }', 'if ($false) { continue }'),
    @('the name of the process not given (the folder under the System PID kept)', '(Get-L2ProcessName $runNo)', "'powershell'"),
    @('the name not checked to the end (a short stamp taken as a run)', "_(\d{1,10})_(\d{17})$'", "_(\d{1,10})_(\d+)$'"),
    @('links not skipped', 'if (([IO.File]::GetAttributes($runFolder) -band [IO.FileAttributes]::ReparsePoint) -ne 0) { continue }', ''),
    @('the age of top files not looked at (the fresh file removed too)', '-ge $oldBefore) { continue }', '-ge [DateTime]::MaxValue) { continue }'))
  foreach ($clearSpoil in $clearSpoils) {
    $spoiledClear = Get-TextBody (Edit-Spoil $text19 $clearSpoil[1] $clearSpoil[2]) 'Clear-L2TempDir'
    Check "Clear-L2TempDir caught: $($clearSpoil[0])" ($spoiledClear -and (-not (& $clearRun $spoiledClear).Ok))
  }
  # Its own folder is never touched, even when its name would look ended (a made-up start time).
  $ownLooksEnded = "02_${PID}_20000101000000002"
  $ownKept = { param($fn) $null = & $clearRun $fn $ownLooksEnded; Test-Path -LiteralPath (Join-Path $clearRoot "$ownLooksEnded\l2cnf_x.cnf") }
  Check 'Clear-L2TempDir: its own folder kept even when its name looks ended' (& $ownKept $clearFn)
  Check 'Clear-L2TempDir caught: its own folder not skipped' (-not (& $ownKept (Get-TextBody (Edit-Spoil $text19 'if ($runName -eq $ownName) { continue }' '') 'Clear-L2TempDir')))
  $lockedRun = {
    param($fn)
    $null = & $clearRun $fn
    $endedAgain = Join-Path $clearRoot "02_${endedPid}_$ownStamp"
    [void][IO.Directory]::CreateDirectory($endedAgain)
    $lockedFile = Join-Path $endedAgain 'held.cnf'
    [IO.File]::WriteAllText($lockedFile, 'x', $ascii)
    $lockedTop = Join-Path $clearRoot 'held_top.cnf'
    [IO.File]::WriteAllText($lockedTop, 'x', $ascii)
    [IO.File]::SetLastWriteTime($lockedTop, [DateTime]::Now.AddHours(-2))
    $holdIt = New-Object IO.FileStream($lockedFile, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
    $holdTop = New-Object IO.FileStream($lockedTop, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
    $lockedOk = $false
    try { $cleared = & $fn (Join-Path $clearRoot $runName) 60; $lockedOk = ((@($cleared.Failed) -contains $endedAgain) -and (@($cleared.Failed) -contains $lockedTop)) } catch { $lockedOk = $false } finally { $holdIt.Dispose(); $holdTop.Dispose() }
    return $lockedOk
  }
  Check 'Clear-L2TempDir: a held file in an ended folder and a held old top file - no exception, both paths in Failed' (& $lockedRun $clearFn)
  Check 'Clear-L2TempDir caught: a failed folder delete throws' (-not (& $lockedRun (Get-TextBody (Edit-Spoil $text19 '} catch { $failedPaths += $runFolder }' '} catch { throw }') 'Clear-L2TempDir')))
  Check 'Clear-L2TempDir caught: a failed file delete throws' (-not (& $lockedRun (Get-TextBody (Edit-Spoil $text19 '} catch { $failedPaths += $leftFile }' '} catch { throw }') 'Clear-L2TempDir')))
  Set-Item function:Get-L2ProcessStamp $stampFn
  Set-Item function:Get-L2ProcessName $nameFn
  $linkLeft = Join-Path $clearRoot "02_${endedPid}_20000101000000001"
  if ([IO.Directory]::Exists($linkLeft)) { [IO.Directory]::Delete($linkLeft) }

  # Review 04.12 (owner's quiz 3b): the usable server of a step's list and the text of the stop.
  $usableFn = Get-Body $file19 'Get-L2DbUsable'
  $tooOldTextFn = Get-Body $file19 'Get-L2TooOldText'
  $newPlain = & $fakeDb 'MariaDB' '10.6.16' 3308 $true
  $newRec = & $fakeDb 'MariaDB' '12.0.2' 3307 $true
  $newRec.Recommended = $true
  $usableOk = { param($fn) ($null -eq (& $fn $onlyOld)) -and ((& $fn @($onlyOld[0], $newPlain)).Version -eq '10.6.16') -and ((& $fn @($onlyOld[0], $newPlain, $newRec)).Version -eq '12.0.2') }
  Check 'usable: [MySQL 5.1] none; [5.1, MariaDB 10.6.16] 10.6.16; + MariaDB 12.0.2 recommended - 12.0.2' (& $usableOk $usableFn)
  Check 'usable caught: the TooOld filter removed' (-not (& $usableOk (Get-TextBody (Edit-Spoil $text19 '$_ -and (-not $_.TooOld) })' '$_ })') 'Get-L2DbUsable')))
  $textsOk = {
    param($fn)
    $withGood = "$(& $fn 'The picked MySQL 5.1 (C:\x)' $newRec)"
    $noGood = "$(& $fn 'Every database server found (MySQL 5.1)' $null)"
    return ($withGood.StartsWith('The picked MySQL 5.1 (C:\x): too old') -and $withGood.Contains('no utf8mb4') -and $withGood.Contains('Run this step again and press Enter: MariaDB 12.0.2 (C:\x\MariaDB 12.0.2) will be used.') -and (-not $withGood.Contains('Install MariaDB 12')) -and $noGood.Contains('Install MariaDB 12') -and (-not $noGood.Contains('press Enter')))
  }
  Check 'stop text: a usable one named with "press Enter ... will be used"; none - install MariaDB 12' (& $textsOk $tooOldTextFn)
  Check 'stop text caught: the usable one never named' (-not (& $textsOk (Get-TextBody (Edit-Spoil $text19 '  if ($UsableDb) { return' '  if ($false) { return') 'Get-L2TooOldText')))
  # 05.12 (owner's quiz 3a): with its number in the list - "type N" (Enter would take the same server); with a .bat - its command line.
  $numberOk = {
    param($fn)
    $byNumber = "$(& $fn 'The database client C:\y\bin\mysql.exe' $newRec 2)"
    $byBat = "$(& $fn 'The database client C:\y\bin\mysql.exe' $newRec 0 '05_admin.bat')"
    $batNoDb = "$(& $fn 'The database client C:\y\bin\mysql.exe' $null 0 '05_admin.bat')"
    return ($byNumber.Contains('Run this step again and type 2: MariaDB 12.0.2 (C:\x\MariaDB 12.0.2) will be used.') -and (-not $byNumber.Contains('press Enter')) -and
      $byBat.Contains('Run 05_admin.bat -MariaDbDir "C:\x\MariaDB 12.0.2": the client of MariaDB 12.0.2 will be used.') -and (-not $byBat.Contains('press Enter')) -and (-not $byBat.Contains('Install MariaDB 12')) -and
      $batNoDb.Contains('Install MariaDB 12') -and (-not $batNoDb.Contains('-MariaDbDir')))
  }
  Check 'stop text: a number - "type 2: MariaDB 12.0.2 (dir) will be used", no Enter; a .bat - "Run 05_admin.bat -MariaDbDir "dir""; a .bat without a usable one - install MariaDB 12' (& $numberOk $tooOldTextFn)
  Check 'stop text caught: the number never used (press Enter again)' (-not (& $numberOk (Get-TextBody (Edit-Spoil $text19 'if ($UsableDb -and ($UsableNo -gt 0)) {' 'if ($false) {') 'Get-L2TooOldText')))
  Check 'stop text caught: the .bat never used' (-not (& $numberOk (Get-TextBody (Edit-Spoil $text19 'if ($UsableDb -and $RunBat) {' 'if ($false) {') 'Get-L2TooOldText')))
  # 05.12 (owner's quiz 3a): another usable server of the list instead of the picked one (Get-L2DbAlternative).
  $altFn = Get-Body $file19 'Get-L2DbAlternative'
  $unknownPick = & $fakeDb 'MySQL' '' 3306 $true
  $unknownPick.Recommended = $true
  $noClientDb = & $fakeDb 'MariaDB' '12.0.3' 3309 $true
  $noClientDb.Client = $null
  $altOk = {
    param($fn)
    $r1 = & $fn @($unknownPick, $newPlain, $onlyOld[0]) $unknownPick
    $r2 = & $fn @($newPlain, $unknownPick, $newRec) $unknownPick
    $r3 = & $fn @($unknownPick, $onlyOld[0], $noClientDb) $unknownPick
    $r4 = & $fn @($newRec, $newPlain) ([pscustomobject]@{ Dir = ($newRec.Dir + '\') })
    $r5 = & $fn @($newPlain) $null
    return ($r1 -and ($r1.Number -eq 2) -and ($r1.Db.Version -eq '10.6.16') -and $r2 -and ($r2.Number -eq 3) -and ($r2.Db.Version -eq '12.0.2') -and ($null -eq $r3) -and
      $r4 -and ($r4.Number -eq 2) -and $r5 -and ($r5.Number -eq 1))
  }
  Check 'alternative: [picked, 10.6.16, 5.1] - 2; [10.6.16, picked, 12.0.2 recommended] - 3; [picked, 5.1, no client] - none; the picked by its folder (a trailing \) skipped; nothing picked - 1' (& $altOk $altFn)
  Check 'alternative caught: the picked one not skipped' (-not (& $altOk (Get-TextBody (Edit-Spoil $text19 '    if ($pickedDir -and ((& $fullDir $candidate.Dir) -eq $pickedDir)) { continue }' '') 'Get-L2DbAlternative')))
  # 05.12 (third review): a relative -MariaDbDir of the same folder is the picked one, not another client (full paths compared). The
  # process folder is set for the check and put back.
  $relBase = Join-Path $Work 'altdb'
  $relA = [pscustomobject]@{ Product = 'MariaDB'; Version = '10.6.16'; Dir = (Join-Path $relBase 'MariaDB A'); Client = 'a.exe'; TooOld = $false; Recommended = $true }
  $relB = [pscustomobject]@{ Product = 'MariaDB'; Version = '11.4.2'; Dir = (Join-Path $relBase 'MariaDB B'); Client = 'b.exe'; TooOld = $false; Recommended = $false }
  [void][IO.Directory]::CreateDirectory((Join-Path $relBase 'sub'))
  $relOk = {
    param($fn)
    $keepCwd = [Environment]::CurrentDirectory
    try {
      [Environment]::CurrentDirectory = $relBase
      $byDot = & $fn @($relA, $relB) ([pscustomobject]@{ Dir = '.\MariaDB A' })
      $byUp = & $fn @($relA, $relB) ([pscustomobject]@{ Dir = '"sub\..\MariaDB A\"' })
      return ($byDot -and ($byDot.Db.Version -eq '11.4.2') -and ($byDot.Number -eq 2) -and $byUp -and ($byUp.Db.Version -eq '11.4.2'))
    } finally { [Environment]::CurrentDirectory = $keepCwd }
  }
  Check 'alternative: -MariaDbDir ".\MariaDB A" / "sub\..\MariaDB A\" (relative, quoted) is the picked one - the other client (B, 2) named' (& $relOk $altFn)
  Check 'alternative caught: folders compared as typed (the relative path of the picked one taken as another client)' (-not (& $relOk (Get-TextBody (Edit-Spoil $text19 'try { return [IO.Path]::GetFullPath($plainDir).TrimEnd(''\'') }' 'try { return $plainDir.TrimEnd(''\'') }') 'Get-L2DbAlternative')))
  Check 'alternative caught: TooOld / no client not skipped' (-not (& $altOk (Get-TextBody (Edit-Spoil $text19 'if ((-not $candidate.Client) -or $candidate.TooOld) { continue }' 'if ($false) { continue }') 'Get-L2DbAlternative')))
  Check 'alternative caught: the recommended one not preferred' (-not (& $altOk (Get-TextBody (Edit-Spoil $text19 'if ($candidate.Recommended) { return' 'if ($false) { return') 'Get-L2DbAlternative')))
  # 05.12 (owner's quiz 3a): step 02a - no usable server with a service, a usable one without.
  $noSvcFn = Get-Body $file19 'Get-L2NoServiceText'
  $noSvcOk = {
    param($fn)
    $noneWith = "$(& $fn @() $newRec)"
    $oldWith = "$(& $fn @($onlyOld[0]) $newRec)"
    $named = 'MariaDB 12.0.2 (C:\x\MariaDB 12.0.2) can be used, but it has no Windows service'
    return ($noneWith.StartsWith('No database server is installed as a Windows service on this PC - nothing was changed.') -and $noneWith.Contains($named) -and $noneWith.Contains('stopping and starting the service') -and $noneWith.Contains("run its installer again and keep 'Install as service'") -and
      $oldWith.StartsWith('Every database server with a Windows service is too old, no utf8mb4 (MySQL 5.1) - nothing was changed.') -and $oldWith.Contains($named))
  }
  Check 'no-service text (02a): none with a service / all of them too old; names the usable one without a service, says the step needs a service, how to make one' (& $noSvcOk $noSvcFn)
  Check 'no-service text caught: the usable one not named' (-not (& $noSvcOk (Get-TextBody (Edit-Spoil $text19 '$($UsableDb.Product) $($UsableDb.Version) ($($UsableDb.Dir)) can be used, but it has no Windows service' 'A server can be used, but it has no Windows service') 'Get-L2NoServiceText')))
  Check 'no-service text caught: the head "every one with a service is too old" never chosen' (-not (& $noSvcOk (Get-TextBody (Edit-Spoil $text19 '$noneHead = if ($withService.Count -eq 0) {' '$noneHead = if ($true) {') 'Get-L2NoServiceText')))

  # Steps 02, 02a, 05: no Windows TEMP, the folder of the run from Get-L2TempDir '<step>' $PSScriptRoot (05.12).
  $stepLabels = @{ '02_database.ps1' = '02'; '02a_reset_root.ps1' = '02a'; '05_admin.ps1' = '05' }
  $noTempUse = { param($scriptText, $stepLabel) [bool]$scriptText -and ($scriptText -notmatch '\$env:TEMP|GetTempPath|GetTempFileName') -and $scriptText.Contains("`$TmpDir = Get-L2TempDir '$stepLabel' `$PSScriptRoot") }
  $stepTexts = @{}
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1', '05_admin.ps1') {
    $stepTexts[$tempStep] = [IO.File]::ReadAllText((Join-Path $Root "setup\$tempStep")) -replace '\r?\n', "`r`n"
    Check "${tempStep}: no `$env:TEMP / GetTempPath / GetTempFileName, `$TmpDir = Get-L2TempDir '$($stepLabels[$tempStep])' `$PSScriptRoot" (& $noTempUse $stepTexts[$tempStep] $stepLabels[$tempStep])
  }
  $tempSpoil = Edit-Spoil $stepTexts['05_admin.ps1'] 'Join-Path $TmpDir (' 'Join-Path $env:TEMP ('
  Check 'TEMP caught: a query file of 05 back in $env:TEMP' ($tempSpoil -and (-not (& $noTempUse $tempSpoil '05')))
  $tempSpoil = Edit-Spoil $stepTexts['02a_reset_root.ps1'] "`$TmpDir = Get-L2TempDir '02a' `$PSScriptRoot" '$TmpDir = [IO.Path]::GetTempPath()'
  Check 'TEMP caught: 02a takes GetTempPath()' ($tempSpoil -and (-not (& $noTempUse $tempSpoil '02a')))
  $tempSpoil = Edit-Spoil $stepTexts['05_admin.ps1'] "Get-L2TempDir '05'" "Get-L2TempDir '02'"
  Check 'label caught: 05 names its folder 02_' ($tempSpoil -and (-not (& $noTempUse $tempSpoil '05')))
  $ignoreText = [IO.File]::ReadAllText((Join-Path $Root '.gitignore'))
  $ignoresTmp = { param($t) [bool]$t -and ($t -match '(?m)^setup/tmp/\r?$') }
  Check '.gitignore: setup/tmp/' (& $ignoresTmp $ignoreText)
  Check '.gitignore caught: the line commented out' (-not (& $ignoresTmp (Edit-Spoil $ignoreText 'setup/tmp/' '# setup/tmp/')))
  # 05.12: git itself ignores the files of the run folders too (a temporary repository with the project's .gitignore, check-ignore).
  $ignoreRun = {
    param($ignoreBody)
    if ((-not $ignoreBody) -or (-not (Get-Command git -ErrorAction SilentlyContinue))) { return 'no .gitignore text or no git' }
    $ignoreRepo = Join-Path $Work ('ignore_' + [guid]::NewGuid().ToString('N'))
    [void][IO.Directory]::CreateDirectory($ignoreRepo)
    [IO.File]::WriteAllText((Join-Path $ignoreRepo '.gitignore'), $ignoreBody, (New-Object Text.UTF8Encoding($false)))
    # .sql names - the .gitignore also has *.cnf, which would hide a missing setup/tmp/ for the password files.
    $ignoredPaths = @('setup/tmp/l2probe.sql', "setup/tmp/02_${PID}_$ownStamp/l2tables.sql", 'setup/tmp/05_4_20000101000000000/inner/l2q_x.sql')
    foreach ($ignoredRel in $ignoredPaths) { $ignoredFull = Join-Path $ignoreRepo $ignoredRel; [void][IO.Directory]::CreateDirectory((Split-Path -Parent $ignoredFull)); [IO.File]::WriteAllText($ignoredFull, 'x', $ascii) }
    $keepPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $null = & git -C $ignoreRepo init -q 2>&1
    $notIgnored = @()
    foreach ($ignoredRel in $ignoredPaths) { $null = & git -C $ignoreRepo check-ignore -q -- $ignoredRel 2>&1; if ($LASTEXITCODE -ne 0) { $notIgnored += "$ignoredRel ($LASTEXITCODE)" } }
    $ErrorActionPreference = $keepPref
    return ($notIgnored -join ', ')
  }
  $ignoreMiss = & $ignoreRun $ignoreText
  Check "git check-ignore with the project's .gitignore: setup/tmp/<file>, setup/tmp/02_<PID>_<start>/<file>, a deeper one - all ignored (not ignored: '$ignoreMiss')" ($ignoreMiss -eq '')
  $ignoreSpoiled = & $ignoreRun (Edit-Spoil $ignoreText 'setup/tmp/' '# setup/tmp/')
  Check "git check-ignore caught: the line commented out - the files of setup\tmp not ignored ('$ignoreSpoiled')" (($ignoreSpoiled -ne '') -and ($ignoreSpoiled -ne 'no .gitignore text or no git'))
  $pick05Ok = {
    param($t)
    $pick05 = [regex]::Match("$t", '(?ms)^    if \(\$dbPick\.TooOld\) \{.*?^    \}\r?\n')
    return ($pick05.Success -and $pick05.Value.Contains('Where-Object { -not $_.TooOld }') -and ($pick05.Index -lt $t.IndexOf('$Mysql = $dbPick.Client')))
  }
  Check '05: a TooOld client is replaced by a not old one of the list (before $Mysql is taken)' (& $pick05Ok $stepTexts['05_admin.ps1'])
  Check '05 caught: the replacement takes any client' (-not (& $pick05Ok (Edit-Spoil $stepTexts['05_admin.ps1'] 'Where-Object { -not $_.TooOld }' 'Where-Object { $_ }')))

  # Review 04.12 (owner's quiz 1a) / 05.12: each step clears setup\tmp right after Get-L2TempDir (the folders of runs that ended, old top
  # files) and says what could not be removed; the clearing comes before the first file with a password (ADR-0015).
  $clearsLeft = { param($t, $stepLabel) [bool]$t -and $t.Contains("`$TmpDir = Get-L2TempDir '$stepLabel' `$PSScriptRoot`r`n  `$leftOver = Clear-L2TempDir `$TmpDir 60`r`n  Log `"Temporary folder `${TmpDir}: removed `$(`$leftOver.Folders) folder(s) of runs that ended and `$(`$leftOver.Files) file(s) older than 60 min.`"") -and $t.Contains('foreach ($stuckPath in $leftOver.Failed) { Log "WARNING: $stuckPath (left by a run that ended) could not be removed') }
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1', '05_admin.ps1') { Check "${tempStep}: Clear-L2TempDir 60 right after Get-L2TempDir, folders and files counted, a WARNING with the path" (& $clearsLeft $stepTexts[$tempStep] $stepLabels[$tempStep]) }
  Check 'clear caught: 02 without Clear-L2TempDir' (-not (& $clearsLeft ([regex]::new('(?m)^  \$leftOver = Clear-L2TempDir [^\r\n]*\r\n').Replace($stepTexts['02_database.ps1'], '', 1)) '02'))
  $firstSecret = @{ '02_database.ps1' = "New-Cnf 'root'"; '02a_reset_root.ps1' = 'Join-Path $TmpDir ("l2reset_'; '05_admin.ps1' = 'Join-Path $TmpDir ("l2cnf_' }
  $clearFirst = { param($t, $secretMark) $clearAt = "$t".IndexOf('$leftOver = Clear-L2TempDir $TmpDir 60'); $secretAt = "$t".IndexOf($secretMark); ($clearAt -ge 0) -and ($secretAt -gt $clearAt) }
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1', '05_admin.ps1') { Check "${tempStep}: the clearing before the first file with a password ($($firstSecret[$tempStep]))" (& $clearFirst $stepTexts[$tempStep] $firstSecret[$tempStep]) }
  $clearLine05 = [regex]::Match($stepTexts['05_admin.ps1'], '(?m)^  \$leftOver = Clear-L2TempDir [^\r\n]*\r\n')
  $clearLate05 = if ($clearLine05.Success) { Edit-Spoil ($stepTexts['05_admin.ps1'].Remove($clearLine05.Index, $clearLine05.Length)) '  $pass = $null' ($clearLine05.Value + '  $pass = $null') } else { $null }
  Check 'clear first caught: 05 clears after the file of l2bot is written' ($clearLate05 -and (-not (& $clearFirst $clearLate05 $firstSecret['05_admin.ps1'])))
  # 05.12 (owner's quiz 1): the finally of each step removes the folder of the run after its files; a folder that cannot go - a WARNING.
  $folderGone = {
    param($t)
    $stepAst = Get-TextTree $t
    if (-not $stepAst) { return $false }
    $topTry = @($stepAst.EndBlock.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.TryStatementAst]) -and $_.Finally }) | Select-Object -First 1
    if (-not $topTry) { return $false }
    $finStmts = @($topTry.Finally.Statements)
    $loopAt = -1; $folderAt = -1
    for ($at = 0; $at -lt $finStmts.Count; $at++) {
      $finOne = $finStmts[$at]
      if (($loopAt -lt 0) -and ($finOne -is [System.Management.Automation.Language.ForEachStatementAst]) -and ($finOne.Condition.Extent.Text -in '$tmpFiles', '$tmp')) { $loopAt = $at }
      if (($finOne -is [System.Management.Automation.Language.IfStatementAst]) -and ($finOne.Clauses[0].Item1.Extent.Text -eq '$TmpDir -and [IO.Directory]::Exists($TmpDir)') -and $finOne.Clauses[0].Item2.Extent.Text.Contains('try { [IO.Directory]::Delete($TmpDir, $true) } catch { Log "WARNING: the temporary folder $TmpDir could not be removed')) { $folderAt = $at }
    }
    return (($loopAt -ge 0) -and ($folderAt -gt $loopAt))
  }
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1', '05_admin.ps1') { Check "${tempStep}: the finally removes the folder of the run after its files, a WARNING with the path when it cannot" (& $folderGone $stepTexts[$tempStep]) }
  $folderBlock = '(?ms)^  if \(\$TmpDir -and \[IO\.Directory\]::Exists\(\$TmpDir\)\) \{\r\n.*?^  \}\r\n'
  Check 'folder caught: 05 without the removal of its folder' (-not (& $folderGone ([regex]::new($folderBlock).Replace($stepTexts['05_admin.ps1'], '', 1))))
  $folder02 = [regex]::Match($stepTexts['02_database.ps1'], $folderBlock)
  $folderEarly02 = if ($folder02.Success) { Edit-Spoil ($stepTexts['02_database.ps1'].Remove($folder02.Index, $folder02.Length)) '  foreach ($f in $tmpFiles) { Remove-Item' ($folder02.Value + '  foreach ($f in $tmpFiles) { Remove-Item') } else { $null }
  Check 'folder caught: 02 removes the folder before its files' ($folderEarly02 -and (-not (& $folderGone $folderEarly02)))
  Check 'folder caught: 02a without the WARNING' (-not (& $folderGone (Edit-Spoil $stepTexts['02a_reset_root.ps1'] '{ Log "WARNING: the temporary folder $TmpDir could not be removed' '{ $null = "the temporary folder $TmpDir could not be removed')))
  # Review 04.12 (finding 4): -LiteralPath on every cmdlet with a temporary file.
  $treeSteps = @{}
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1', '05_admin.ps1') {
    $treeSteps[$tempStep] = Get-TextTree $stepTexts[$tempStep]
    $literalCount = Get-TempLiteralCount $treeSteps[$tempStep]
    Check "${tempStep}: every cmdlet on a temporary file takes -LiteralPath (checked $literalCount)" ($literalCount -gt 0)
  }
  Check '-LiteralPath caught: 02 Set-Content $probe' ((Get-TempLiteralCount (Get-TextTree (Edit-Spoil $stepTexts['02_database.ps1'] 'Set-Content -LiteralPath $probe' 'Set-Content $probe'))) -eq -1)
  Check '-LiteralPath caught: 02a Remove-Item $sql' ((Get-TempLiteralCount (Get-TextTree (Edit-Spoil $stepTexts['02a_reset_root.ps1'] 'Remove-Item -LiteralPath $sql -Force' 'Remove-Item $sql -Force'))) -eq -1)
  Check '-LiteralPath caught: 05 the finally loop' ((Get-TempLiteralCount (Get-TextTree (Edit-Spoil $stepTexts['05_admin.ps1'] 'foreach ($f in $tmp) { Remove-Item -LiteralPath $f' 'foreach ($f in $tmp) { Remove-Item $f'))) -eq -1)
  # Review 04.12 (finding 5): step 05 - a client answering without utf8mb4 stops with the text of step 19, before the raw "Cannot read".
  # 05.12 (owner's quiz 3a): the stop names another usable client with "05_admin.bat -MariaDbDir" (a folder given by hand - the list read then).
  $utf05 = {
    param($t)
    $utfIf = [regex]::Match("$t", '(?ms)^  if \(\(\$rc -ne 0\) -and \(Test-L2NoUtf8mb4 \$roster\)\) \{\r\n.*?^  \}\r\n')
    $rawAt = "$t".IndexOf('if ($rc -ne 0) { throw "Cannot read')
    if ((-not $utfIf.Success) -or ($rawAt -lt $utfIf.Index)) { return $false }
    $handAt = $utfIf.Value.IndexOf('if ($MariaDbDir) { $dbList = @(Get-L2MariaDb | Where-Object { $_.Client }); $dbPick = [pscustomobject]@{ Dir = $MariaDbDir } }')
    $altAt = $utfIf.Value.IndexOf('$otherDb = Get-L2DbAlternative $dbList $dbPick')
    $stopAt = $utfIf.Value.IndexOf("throw (Get-L2TooOldText `"The database client `$Mysql`" `$otherDb.Db 0 '05_admin.bat')")
    return (($handAt -ge 0) -and ($altAt -gt $handAt) -and ($stopAt -gt $altAt))
  }
  Check '05: a client without utf8mb4 - throw Get-L2TooOldText with another usable client and 05_admin.bat, before the raw Cannot read' (& $utf05 $stepTexts['05_admin.ps1'])
  Check '05 caught: the utf8mb4 stop only logged' (-not (& $utf05 (Edit-Spoil $stepTexts['05_admin.ps1'] 'throw (Get-L2TooOldText "The database client $Mysql" $otherDb.Db' 'Log (Get-L2TooOldText "The database client $Mysql" $otherDb.Db')))
  Check '05 caught: the other client not passed' (-not (& $utf05 (Edit-Spoil $stepTexts['05_admin.ps1'] '$otherDb.Db 0 ''05_admin.bat''' '$null 0 ''05_admin.bat''')))
  Check '05 caught: a folder given by hand - the list not read' (-not (& $utf05 ([regex]::new('(?m)^    if \(\$MariaDbDir\) \{ \$dbList = [^\r\n]*\r\n').Replace($stepTexts['05_admin.ps1'], '', 1))))
  # 05.12 (owner's quiz 3a): step 02 - the utf8mb4 stop names another usable server by its number; the stop of a picked TooOld still says
  # "press Enter" ($goodDb, no number), and Enter takes exactly $goodDb (only a number in range changes the pick).
  # Third review: a folder given by hand (-MariaDbDir) - the list is read at the stop, the other one named with 02_database.bat -MariaDbDir.
  $utf02 = {
    param($t)
    $utfBlock = [regex]::Match("$t", '(?ms)^    elseif \(Test-L2NoUtf8mb4 \$out\) \{\r\n.*?^    \}\r\n')
    if (-not $utfBlock.Success) { return $false }
    $goneAt = $utfBlock.Value.IndexOf('Remove-Item -LiteralPath $cnf -Force -ErrorAction Stop')
    $handAt = $utfBlock.Value.IndexOf("if (`$MariaDbDir) { `$dbList = @(Get-L2MariaDb | Where-Object { `$_.Client }); `$dbPick = [pscustomobject]@{ Dir = `$MariaDbDir }; `$otherHow = '02_database.bat' }")
    $altAt = $utfBlock.Value.IndexOf('$otherDb = Get-L2DbAlternative $dbList $dbPick')
    $stopAt = $utfBlock.Value.IndexOf('throw (Get-L2TooOldText "The database client $Mysql" $otherDb.Db $otherDb.Number $otherHow)')
    return (($goneAt -ge 0) -and ($handAt -gt $goneAt) -and ($altAt -gt $handAt) -and ($stopAt -gt $altAt) -and $utfBlock.Value.Contains("`$otherHow = ''"))
  }
  Check '02: the utf8mb4 stop - the file goes first; by hand the list is read; Get-L2DbAlternative without the picked one; its number (or 02_database.bat) into the text' (& $utf02 $stepTexts['02_database.ps1'])
  Check '02 utf8mb4 caught: no number (press Enter would take the same server)' (-not (& $utf02 (Edit-Spoil $stepTexts['02_database.ps1'] '$otherDb.Db $otherDb.Number $otherHow)' '$otherDb.Db 0 $otherHow)')))
  Check '02 utf8mb4 caught: the picked one not given (the same server named)' (-not (& $utf02 (Edit-Spoil $stepTexts['02_database.ps1'] 'Get-L2DbAlternative $dbList $dbPick' 'Get-L2DbAlternative $dbList $null')))
  Check '02 utf8mb4 caught: a folder given by hand - the list not read' (-not (& $utf02 ([regex]::new('(?m)^      if \(\$MariaDbDir\) \{ \$dbList = [^\r\n]*\r\n').Replace($stepTexts['02_database.ps1'], '', 1))))
  Check '02 utf8mb4 caught: by hand the .bat not named ("type N" for a run with -MariaDbDir)' (-not (& $utf02 (Edit-Spoil $stepTexts['02_database.ps1'] '$otherDb.Number $otherHow)' '$otherDb.Number)')))
  $enterPick = {
    param($t)
    $setAt = "$t".IndexOf('$dbPick = $goodDb')
    $askAt = "$t".IndexOf('Read-Host "Several database servers found.')
    $byNoAt = "$t".IndexOf('if (($pickNo -ge 1) -and ($pickNo -le $dbList.Count)) { $dbPick = $dbList[$pickNo - 1] }')
    $stopAt = "$t".IndexOf('if ($dbPick.TooOld) { throw (Get-L2TooOldText')
    # Not counted: the stand-in of the utf8mb4 stop for a folder given by hand ($dbPick = [pscustomobject]@{ Dir = $MariaDbDir }, no list pick).
    return (($setAt -ge 0) -and ($askAt -gt $setAt) -and ($byNoAt -gt $askAt) -and ($stopAt -gt $byNoAt) -and ([regex]::Matches("$t", '\$dbPick = (?!\[pscustomobject\]@\{ Dir = \$MariaDbDir \})').Count -eq 2))
  }
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1') { Check "${tempStep}: Enter keeps `$dbPick = `$goodDb (the one the TooOld stop names with press Enter), only a number in range changes it" (& $enterPick $stepTexts[$tempStep]) }
  Check 'Enter caught: 02 Enter takes the first of the list' (-not (& $enterPick (Edit-Spoil $stepTexts['02_database.ps1'] '$dbPick = $goodDb' '$dbPick = $dbList[0]')))
  # 05.12 (owner's quiz 3a): step 02a - a usable server without a Windows service is named when none with a service can be used.
  $noSvc02a = {
    param($t)
    $selAt = "$t".IndexOf('$noServiceDb = Get-L2DbUsable @($allDb | Where-Object { $_.Client -and (-not $_.Service) })')
    $emptyAt = "$t".IndexOf('if (($dbList.Count -eq 0) -and $noServiceDb) { throw (Get-L2NoServiceText $dbList $noServiceDb) }')
    $notFoundAt = "$t".IndexOf('if ($dbList.Count -eq 0) { throw "mysql.exe not found')
    $goodIfAt = "$t".IndexOf('  if (-not $goodDb) {')
    $innerAt = "$t".IndexOf('    if ($noServiceDb) { throw (Get-L2NoServiceText $dbList $noServiceDb) }')
    $oldAt = "$t".IndexOf('    throw (Get-L2TooOldText ("Every database server found')
    $askAt = "$t".IndexOf('Read-Host "Several database servers found.')
    return (($selAt -ge 0) -and ($emptyAt -gt $selAt) -and ($notFoundAt -gt $emptyAt) -and ($goodIfAt -gt $notFoundAt) -and ($innerAt -gt $goodIfAt) -and ($oldAt -gt $innerAt) -and ($askAt -gt $oldAt))
  }
  Check '02a: no usable server with a service, a usable one without - Get-L2NoServiceText (empty list and all too old), before the number' (& $noSvc02a $stepTexts['02a_reset_root.ps1'])
  Check '02a no service caught: the empty list says "not found" again' (-not (& $noSvc02a ([regex]::new('(?m)^  if \(\(\$dbList\.Count -eq 0\) -and \$noServiceDb\) [^\r\n]*\r\n').Replace($stepTexts['02a_reset_root.ps1'], '', 1))))
  Check '02a no service caught: all too old says install MariaDB 12 again' (-not (& $noSvc02a (Edit-Spoil $stepTexts['02a_reset_root.ps1'] '    if ($noServiceDb) { throw' '    if ($false) { throw')))
  Check '02a no service caught: the servers with a service taken instead' (-not (& $noSvc02a (Edit-Spoil $stepTexts['02a_reset_root.ps1'] '$_.Client -and (-not $_.Service) })' '$_.Client -and $_.Service })')))
  # Review 04.12 (owner's quiz 2, 3a, 3b): steps 02 / 02a.
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1') { Check "${tempStep}: no usable server - throw before the number is asked" (Test-NoUsableFirst $treeSteps[$tempStep]) }
  Check 'no usable caught: 02 only logs' (Test-Caught (Edit-Spoil $stepTexts['02_database.ps1'] 'if (-not $goodDb) { throw' 'if (-not $goodDb) { Log') 'Test-NoUsableFirst')
  $noneLine = [regex]::Match($stepTexts['02a_reset_root.ps1'], '(?ms)^  if \(-not \$goodDb\) \{\r\n.*?^  \}\r\n')
  $noneLate = if ($noneLine.Success) { Edit-Spoil ($stepTexts['02a_reset_root.ps1'].Remove($noneLine.Index, $noneLine.Length)) '  $binDir = Join-Path' ($noneLine.Value + '  $binDir = Join-Path') } else { $null }
  Check 'no usable caught: 02a asks the number first' (Test-Caught $noneLate 'Test-NoUsableFirst')
  Check '02a: a TooOld picked - throw (with the usable one) after the pick, before the new password and Stop-Service' (Test-Db02aTooOldFirst $treeSteps['02a_reset_root.ps1'])
  Check '02a TooOld caught: only logged' (Test-Caught (Edit-Spoil $stepTexts['02a_reset_root.ps1'] 'if ($dbPick.TooOld) { throw' 'if ($dbPick.TooOld) { Log') 'Test-Db02aTooOldFirst')
  $stop02a = [regex]::Match($stepTexts['02a_reset_root.ps1'], '(?m)^  if \(\$dbPick\.TooOld\) \{ throw [^\r\n]*\r\n')
  $stopLate02a = if ($stop02a.Success) { Edit-Spoil ($stepTexts['02a_reset_root.ps1'].Remove($stop02a.Index, $stop02a.Length)) '  Log "Service stopped."' ($stop02a.Value + '  Log "Service stopped."') } else { $null }
  Check '02a TooOld caught: the stop after Stop-Service' (Test-Caught $stopLate02a 'Test-Db02aTooOldFirst')
  $namesGood = { param($t) [regex]::IsMatch("$t", 'if \(\$dbPick\.TooOld\) \{ throw \(Get-L2TooOldText "[^"\r\n]*" \$goodDb\) \}') }
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1') { Check "${tempStep}: the stop of a picked TooOld names the usable one (`$goodDb)" (& $namesGood $stepTexts[$tempStep]) }
  Check 'usable named caught: 02 passes $null' (-not (& $namesGood (Edit-Spoil $stepTexts['02_database.ps1'] '$goodDb) }' '$null) }')))
  $listMark = { param($t) "$t".Contains("elseif (`$db.TooOld) { '   <- too old, no utf8mb4: cannot be used' }") }
  foreach ($tempStep in '02_database.ps1', '02a_reset_root.ps1') { Check "${tempStep}: the list line marks a TooOld server" (& $listMark $stepTexts[$tempStep]) }
  Check 'list mark caught: 02a without the mark' (-not (& $listMark (Edit-Spoil $stepTexts['02a_reset_root.ps1'] "elseif (`$db.TooOld) { '   <- too old" "elseif (`$false) { '   <- too old")))
  # Review 04.12 (owner's quiz 1b): step 23 does not count setup\tmp among the leftovers of a ZIP install (UpdateTest runs it).
  $tree23Text = [IO.File]::ReadAllText((Join-Path $Root 'setup\23_update_tree.ps1'))
  $tmpExcluded = { param($t) [bool]$t -and $t.Contains("'.', ':(exclude)backup', ':(exclude)setup/logs', ':(exclude)setup/tmp')") }
  Check '23_update_tree: ls-files of the leftovers excludes setup/tmp next to setup/logs' (& $tmpExcluded $tree23Text)
  Check '23 caught: the exclusion removed' (-not (& $tmpExcluded (Edit-Spoil $tree23Text ", ':(exclude)setup/tmp'" '')))

  "== Sync-L2BotSources"
  $sync = Get-Body (Join-Path $Root 'setup\09_build_bots.ps1') 'Sync-L2BotSources'
  $utf8 = New-Object Text.UTF8Encoding($false)
  $syncSrc = Join-Path $Work 'sync_src'
  $syncDst = Join-Path $Work 'sync_dst'
  New-Item -ItemType Directory -Force -Path $syncSrc, $syncDst | Out-Null
  # The second PC (02.12): the tree keeps AiConflict.java and AiNames.java of an older install, src\aibots no longer has them.
  [IO.File]::WriteAllText((Join-Path $syncSrc 'AiBot.java'), 'class AiBot { int v = 2; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncSrc 'AiNew.java'), 'class AiNew { }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncSrc 'AiFoo.java'), 'class AiFoo { int v = 2; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'AiBot.java'), 'class AiBot { int v = 1; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'AiConflict.java'), 'class AiConflict { }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'AiNames.java'), 'class AiNames { }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'aifoo.java'), 'class AiFoo { int v = 1; }', $utf8)
  [IO.File]::WriteAllText((Join-Path $syncDst 'notes.txt'), 'keep me', $utf8)
  $script:LogLines = @()
  & $sync $syncSrc $syncDst
  Check 'stale files of an older install: AiConflict.java and AiNames.java are removed' ((-not (Test-Path -LiteralPath (Join-Path $syncDst 'AiConflict.java'))) -and (-not (Test-Path -LiteralPath (Join-Path $syncDst 'AiNames.java'))))
  Check 'stale files: the log says removed stale AiConflict.java' ([bool]($script:LogLines | Where-Object { $_ -eq '  removed stale AiConflict.java' }))
  Check 'stale files: the log says removed stale AiNames.java' ([bool]($script:LogLines | Where-Object { $_ -eq '  removed stale AiNames.java' }))
  Check 'a file in both: the tree gets the content of src' ([IO.File]::ReadAllText((Join-Path $syncDst 'AiBot.java')) -eq 'class AiBot { int v = 2; }')
  Check 'a new file of src: it appears in the tree' ([IO.File]::ReadAllText((Join-Path $syncDst 'AiNew.java')) -eq 'class AiNew { }')
  Check 'a file that is not .java (notes.txt) is kept' ([IO.File]::ReadAllText((Join-Path $syncDst 'notes.txt')) -eq 'keep me')
  $fooLeft = @(Get-ChildItem -LiteralPath $syncDst -File | Where-Object { $_.Name -ieq 'AiFoo.java' })
  Check 'case: aifoo.java in the tree is replaced by AiFoo.java (one file, the exact name of src, its content)' (($fooLeft.Count -eq 1) -and ($fooLeft[0].Name -ceq 'AiFoo.java') -and ([IO.File]::ReadAllText($fooLeft[0].FullName) -eq 'class AiFoo { int v = 2; }'))
  Check 'case: the log says removed stale aifoo.java' ([bool]($script:LogLines | Where-Object { $_ -ceq '  removed stale aifoo.java' }))
  $bytes = (Get-Item -LiteralPath (Join-Path $syncSrc 'AiBot.java')).Length
  Check 'the copy line of the log keeps its format "  <name> (<N> bytes)"' ([bool]($script:LogLines | Where-Object { $_ -eq "  AiBot.java ($bytes bytes)" }))
  Check 'every source has a copy line' ((@($script:LogLines | Where-Object { $_ -match '^  Ai[A-Za-z]+\.java \(\d+ bytes\)$' })).Count -eq 3)
  Check 'the tree has exactly the three sources and notes.txt' ((@(Get-ChildItem -LiteralPath $syncDst -File)).Count -eq 4)

  # An empty src\aibots: an exception, and nothing is removed from the tree.
  $emptySrc = Join-Path $Work 'sync_empty_src'
  New-Item -ItemType Directory -Force -Path $emptySrc | Out-Null
  [IO.File]::WriteAllText((Join-Path $emptySrc 'readme.txt'), 'not a source', $utf8)
  $before = @(Get-ChildItem -LiteralPath $syncDst -File | ForEach-Object { $_.Name } | Sort-Object)
  $script:LogLines = @()
  $message = ''
  try { & $sync $emptySrc $syncDst } catch { $message = "$($_.Exception.Message)" }
  Check 'empty src: the error No sources in src\aibots' ($message -eq 'No sources in src\aibots')
  $afterNames = @(Get-ChildItem -LiteralPath $syncDst -File | ForEach-Object { $_.Name } | Sort-Object)
  Check 'empty src: nothing in the tree is removed' (($before -join '|') -eq ($afterNames -join '|'))
  Check 'empty src: no removed stale line in the log' (-not ($script:LogLines | Where-Object { $_ -match 'removed stale' }))
  $message = ''
  try { & $sync (Join-Path $Work 'sync_no_src') $syncDst } catch { $message = "$($_.Exception.Message)" }
  Check 'missing src folder: the error No sources in src\aibots, the tree untouched' (($message -eq 'No sources in src\aibots') -and ((@(Get-ChildItem -LiteralPath $syncDst -File | ForEach-Object { $_.Name } | Sort-Object) -join '|') -eq ($before -join '|')))

  # The tree folder does not exist yet: it is created and filled.
  $newDst = Join-Path $Work 'sync_new\java\aibots'
  $script:LogLines = @()
  & $sync $syncSrc $newDst
  $newNames = @(Get-ChildItem -LiteralPath $newDst -File -ErrorAction SilentlyContinue | ForEach-Object { $_.Name } | Sort-Object)
  Check 'a missing tree folder: created with the three sources' (($newNames -join '|') -eq 'AiBot.java|AiFoo.java|AiNew.java')
  Check 'a missing tree folder: no removed stale line' (-not ($script:LogLines | Where-Object { $_ -match 'removed stale' }))

  # A copy that fails (the tree file is held exclusively): the step stops, and the log has no copy line for that file.
  $lockDst = Join-Path $Work 'sync_lock'
  New-Item -ItemType Directory -Force -Path $lockDst | Out-Null
  [IO.File]::WriteAllText((Join-Path $lockDst 'AiBot.java'), 'class AiBot { int v = 1; }', $utf8)
  $held = New-Object IO.FileStream((Join-Path $lockDst 'AiBot.java'), [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  $script:LogLines = @()
  $message = ''
  try { & $sync $syncSrc $lockDst } catch { $message = "$($_.Exception.Message)" } finally { $held.Dispose() }
  Check 'a failed copy: the error Cannot copy AiBot.java' ($message -like 'Cannot copy AiBot.java to *')
  Check 'a failed copy: no copy line for AiBot.java in the log' (-not ($script:LogLines | Where-Object { $_ -like '  AiBot.java (*' }))

  "== Step 02: guards K3 / K4 / K5 and -Reimport (functions parsed, made-up data, no database)"
  $step02 = Join-Path $Root 'setup\02_database.ps1'
  $tableState = Get-Body $step02 'Get-L2TableState'
  $readCount = Get-Body $step02 'Read-L2Count'
  $reimportDecision = Get-Body $step02 'Get-L2ReimportDecision'
  $serverPick = Get-Body $step02 'Select-L2ServerProcess'
  $droppedTables = Get-Body $step02 'Get-L2DroppedTables'
  $failList = Get-Body $step02 'Format-L2FailList'

  # Get-L2TableState: the answer of mysql in batch mode is the header COUNT(*) and the number.
  $got = & $tableState @('COUNT(*)', '0') 0
  Check 'table state: 0 tables, exit 0 - empty, 0' (($got.State -eq 'empty') -and ($got.Count -eq 0))
  $got = & $tableState @('COUNT(*)', '5') 0
  Check 'table state: 5 tables, exit 0 - installed, 5' (($got.State -eq 'installed') -and ($got.Count -eq 5))
  $got = & $tableState @('COUNT(*)', "  12`t ", '') 0
  Check 'table state: a number with spaces and an empty last line - installed, 12' (($got.State -eq 'installed') -and ($got.Count -eq 12))
  $got = & $tableState @() 0
  Check 'table state: no output, exit 0 - unknown (the old code took it for 0)' (($got.State -eq 'unknown') -and ($null -eq $got.Count) -and ($got.Error -eq 'no output'))
  $got = & $tableState $null 0
  Check 'table state: $null output - unknown' ($got.State -eq 'unknown')
  $got = & $tableState @("ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: YES)") 1
  Check 'table state: an error text, exit 1 - unknown, the error is kept short' (($got.State -eq 'unknown') -and $got.Error.Contains('Access denied') -and ($got.Error.Length -le 200))
  $got = & $tableState @('COUNT(*)', '5') 1
  Check 'table state: a number but exit code 1 - unknown' ($got.State -eq 'unknown')
  $got = & $tableState @('COUNT(*)', 'ERROR 2013 (HY000): Lost connection') 0
  Check 'table state: exit 0 but the last line is not a number - unknown' (($got.State -eq 'unknown') -and $got.Error.StartsWith('not a number'))
  $got = & $tableState @('COUNT(*)', '5') $null
  Check 'table state: no exit code - unknown' ($got.State -eq 'unknown')
  $got = & $tableState @(('ERROR ' + ('x' * 500))) 1
  Check 'table state: a long error - cut to 200 characters' (($got.State -eq 'unknown') -and ($got.Error.Length -eq 200))

  # Read-L2Count: a number; a missing table (1146) is 0; any other error - not read.
  $got = & $readCount @('COUNT(*)', '7') 0
  Check 'count: 7, exit 0 - read, 7' ($got.Ok -and ($got.Count -eq 7))
  $got = & $readCount @('COUNT(*)', ' 0 ') 0
  Check 'count: 0 with spaces - read, 0' ($got.Ok -and ($got.Count -eq 0))
  $got = & $readCount @("ERROR 1146 (42S02) at line 1: Table 'l2jmobiusinterlude.accounts' doesn't exist") 1
  Check 'count: error 1146 (the table does not exist) - read, 0' ($got.Ok -and ($got.Count -eq 0))
  $got = & $readCount @("ERROR (42S02) at line 1: Table 'x.characters' doesn't exist") 1
  Check "count: ""doesn't exist"" without the number - read, 0" ($got.Ok -and ($got.Count -eq 0))
  $got = & $readCount @('ERROR 2013 (HY000): Lost connection to server during query') 1
  Check 'count: another error - not read, no number' ((-not $got.Ok) -and ($null -eq $got.Count) -and $got.Error.Contains('Lost connection'))
  $got = & $readCount @() 0
  Check 'count: no output, exit 0 - not read' (-not $got.Ok)
  $got = & $readCount @("Table 'x' doesn't exist") 0
  Check "count: ""doesn't exist"" with exit 0 and no number - not read" (-not $got.Ok)
  $got = & $readCount @('COUNT(*)', '7') 1
  Check 'count: a number with exit code 1 - not read' (-not $got.Ok)

  # Get-L2ReimportDecision: players, bots, accounts, the typed word ($null - not asked yet).
  Check 'reimport: 0 players, 0 bots - go without a question' ((& $reimportDecision 0 0 3 $null) -eq 'go')
  Check 'reimport: 0 players, 0 bots, 0 accounts - go' ((& $reimportDecision 0 0 0 $null) -eq 'go')
  Check 'reimport: 2 players - ask' ((& $reimportDecision 2 0 1 $null) -eq 'ask')
  Check 'reimport: only bots (0 players, 5 bots) - ask' ((& $reimportDecision 0 5 5 $null) -eq 'ask')
  Check 'reimport: characters + REIMPORT - go' ((& $reimportDecision 2 5 6 'REIMPORT') -eq 'go')
  Check 'reimport: characters + " REIMPORT " (Trim) - go' ((& $reimportDecision 2 5 6 ' REIMPORT ') -eq 'go')
  Check 'reimport: characters + reimport (lower case) - refuse' ((& $reimportDecision 2 5 6 'reimport') -eq 'refuse')
  Check 'reimport: characters + empty input - refuse' ((& $reimportDecision 2 5 6 '') -eq 'refuse')
  Check 'reimport: characters + yes - refuse' ((& $reimportDecision 2 5 6 'yes') -eq 'refuse')
  Check 'reimport: characters + REIMPORT2 - refuse' ((& $reimportDecision 2 5 6 'REIMPORT2') -eq 'refuse')
  Check 'reimport: players not read - refuse, even with REIMPORT' (((& $reimportDecision $null 5 6 $null) -eq 'refuse') -and ((& $reimportDecision $null 5 6 'REIMPORT') -eq 'refuse'))
  Check 'reimport: bots not read - refuse' ((& $reimportDecision 2 $null 6 'REIMPORT') -eq 'refuse')
  Check 'reimport: accounts not read, no characters - refuse (no number, no import)' ((& $reimportDecision 0 0 $null $null) -eq 'refuse')

  # Select-L2ServerProcess: made-up processes with CommandLine (as Get-CimInstance Win32_Process gives them).
  $procs = @(
    [pscustomobject]@{ ProcessId = 11; CommandLine = '"D:\L2\tools\jdk-27\bin\java.exe" -Xmx4g -jar ..\libs\GameServer.jar' },
    [pscustomobject]@{ ProcessId = 12; CommandLine = 'java.exe -jar ..\libs\LoginServer.jar' },
    [pscustomobject]@{ ProcessId = 13; CommandLine = 'java.exe -jar ide.jar' },
    [pscustomobject]@{ ProcessId = 14; CommandLine = $null },
    [pscustomobject]@{ ProcessId = 15; CommandLine = 'java.exe -jar GameServerXjar' })
  $picked = @(& $serverPick $procs)
  Check 'server processes: GameServer.jar and LoginServer.jar are picked, other java and an empty CommandLine are not' ((($picked | ForEach-Object { $_.ProcessId }) -join ',') -eq '11,12')
  Check 'server processes: none given - none picked' ((@(& $serverPick $null)).Count -eq 0)
  Check 'server processes: one Game server - one picked' ((@(& $serverPick @($procs[0]))).Count -eq 1)
  # 04.12: the spoils below look for CRLF text (git on Windows with core.autocrlf gives CRLF; with .gitattributes eol=crlf, ADR-0024,
  # every checkout and the ZIP too); a working tree with LF is read as CRLF as well, so the checks do not depend on the line endings.
  $text09 = [IO.File]::ReadAllText((Join-Path $Root 'setup\09_build_bots.ps1')) -replace '\r?\n', "`r`n"
  $text02 = [IO.File]::ReadAllText($step02) -replace '\r?\n', "`r`n"
  Check 'server processes: the same pattern as step 09 (GameServer\.jar|LoginServer\.jar, java.exe by Get-CimInstance)' ($text09.Contains("-match 'GameServer\.jar|LoginServer\.jar'") -and $text02.Contains("-match 'GameServer\.jar|LoginServer\.jar'") -and $text02.Contains("Get-CimInstance Win32_Process -Filter `"Name='java.exe'`""))

  # Get-L2DroppedTables: temporary sql\login and sql\game with the forms of the real files.
  $sqlTest = Join-Path $Work 'sql02'
  New-Item -ItemType Directory -Force -Path (Join-Path $sqlTest 'login'), (Join-Path $sqlTest 'game') | Out-Null
  [IO.File]::WriteAllText((Join-Path $sqlTest 'login\accounts.sql'), "DROP TABLE IF EXISTS ``accounts``;`r`nCREATE TABLE IF NOT EXISTS ``accounts`` (login VARCHAR(45));`r`n", $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\character_offline_play.sql'), "DROP TABLE IF EXISTS character_offline_play;`nCREATE TABLE character_offline_play (x INT);`n", $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\herb_droplist_groups.sql'), (("-- line`r`n" * 16) + "DROP TABLE IF EXISTS ``herb_droplist_groups``;`r`n"), $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\characters.sql'), "CREATE TABLE IF NOT EXISTS ``characters`` (account_name VARCHAR(45));`r`n-- DROP TABLE characters is not run`r`n", $ascii)
  [IO.File]::WriteAllText((Join-Path $sqlTest 'game\notes.txt'), "DROP TABLE IF EXISTS ``notes``;`r`n", $ascii)
  $dropList = @(& $droppedTables $sqlTest)
  Check "dropped tables: accounts, character_offline_play, herb_droplist_groups (line 17); not characters, not a comment, not a .txt (got: $($dropList -join ', '))" (($dropList -join ',') -eq 'accounts,character_offline_play,herb_droplist_groups')
  Check 'dropped tables: no sql folder - an empty list' ((@(& $droppedTables (Join-Path $Work 'no_sql'))).Count -eq 0)

  # Format-L2FailList: at most 10 names, then "and N more".
  Check 'fail list: 3 names - all three' ((& $failList @('login\a.sql', 'game\b.sql', 'game\c.sql')) -eq 'login\a.sql, game\b.sql, game\c.sql')
  $tenNames = @(1..10 | ForEach-Object { "game\f$_.sql" })
  Check 'fail list: 10 names - all ten, no "more"' ((& $failList $tenNames) -eq ($tenNames -join ', '))
  $twelveNames = @(1..12 | ForEach-Object { "game\f$_.sql" })
  Check 'fail list: 12 names - the first 10 and "and 2 more"' ((& $failList $twelveNames) -eq ((@($twelveNames[0..9]) -join ', ') + ' and 2 more'))
  Check 'fail list: one name' ((& $failList @('game\x.sql')) -eq 'game\x.sql')

  # Test-L2DbIni (review 03.12): made-up ini files in a temporary folder - never the real Database.ini.
  $iniCheck = Get-Body $step02 'Test-L2DbIni'
  $iniDir = Join-Path $Work 'ini02'
  New-Item -ItemType Directory -Force -Path $iniDir | Out-Null
  $secretWord = 'S3cretValue42'
  $goodIni = "# Database`r`nURL = jdbc:mariadb://localhost:3307/l2jmobiusinterlude?useUnicode=true`r`nLogin = l2bot`r`nPassword = $secretWord`r`n"
  $iniGood = Join-Path $iniDir 'good.ini'
  [IO.File]::WriteAllText($iniGood, $goodIni, $ascii)
  $iniResults = @()
  $got = & $iniCheck $iniGood; $iniResults += $got
  Check 'ini check: Login, Password, URL there, writable - no problem' ($got -eq '')
  $got = & $iniCheck (Join-Path $iniDir 'none.ini'); $iniResults += $got
  Check 'ini check: no file - "is missing"' ("$got".EndsWith('none.ini is missing'))
  $iniRo = Join-Path $iniDir 'readonly.ini'
  [IO.File]::WriteAllText($iniRo, $goodIni, $ascii)
  (Get-Item -LiteralPath $iniRo).IsReadOnly = $true
  $got = & $iniCheck $iniRo; $iniResults += $got
  (Get-Item -LiteralPath $iniRo).IsReadOnly = $false
  Check 'ini check: read-only - "is read-only"' ("$got".EndsWith('readonly.ini is read-only'))
  $iniNoPass = Join-Path $iniDir 'nopass.ini'
  [IO.File]::WriteAllText($iniNoPass, "URL = jdbc:mysql://localhost/l2jmobiusinterlude`r`nLogin = l2bot`r`n# Password = $secretWord`r`npassword = $secretWord`r`nPassword2 = $secretWord`r`n", $ascii)
  $got = & $iniCheck $iniNoPass; $iniResults += $got
  Check "ini check: Password only commented / lower case / Password2 - no line 'Password =' (got: $got)" ("$got".EndsWith("nopass.ini has no line 'Password ='"))
  $iniNoTwo = Join-Path $iniDir 'notwo.ini'
  [IO.File]::WriteAllText($iniNoTwo, "Password = $secretWord`r`n", $ascii)
  $got = & $iniCheck $iniNoTwo; $iniResults += $got
  Check "ini check: no Login and no URL - both named (got: $got)" ("$got".EndsWith("notwo.ini has no line 'Login =', 'URL ='"))
  $iniHeld = Join-Path $iniDir 'held.ini'
  [IO.File]::WriteAllText($iniHeld, $goodIni, $ascii)
  $iniLock = New-Object IO.FileStream($iniHeld, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
  try { $got = & $iniCheck $iniHeld; $iniResults += $got } finally { $iniLock.Dispose() }
  Check "ini check: held exclusively - cannot be read, the kind of error only (got: $got)" ("$got" -match 'held\.ini cannot be read \(IOException\)$')
  # Round 4 (B): writable for real - another handle holding it for writing, a deny-write ACL; the check itself changes nothing.
  $iniWriter = Join-Path $iniDir 'writer.ini'
  [IO.File]::WriteAllText($iniWriter, $goodIni, $ascii)
  $writerLock = New-Object IO.FileStream($iniWriter, [IO.FileMode]::Open, [IO.FileAccess]::Write, [IO.FileShare]::Read)
  try { $got = & $iniCheck $iniWriter; $iniResults += $got } finally { $writerLock.Dispose() }
  Check "ini check: held by another program for writing (FileShare.Read) - cannot be written, the kind of error only (got: $got)" ("$got" -match 'writer\.ini cannot be written \(IOException\)$')
  $iniAcl = Join-Path $iniDir 'acl.ini'
  [IO.File]::WriteAllText($iniAcl, $goodIni, $ascii)
  $me = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
  $denyWrite = New-Object System.Security.AccessControl.FileSystemAccessRule($me, [System.Security.AccessControl.FileSystemRights]::WriteData, [System.Security.AccessControl.AccessControlType]::Deny)
  $aclSet = $false
  try { $acl = Get-Acl -LiteralPath $iniAcl; $acl.AddAccessRule($denyWrite); Set-Acl -LiteralPath $iniAcl -AclObject $acl; $aclSet = $true } catch { "  SKIPPED ini check with a deny-write ACL: the ACL could not be set without admin rights ($($_.Exception.GetType().Name))" }
  if ($aclSet) {
    $got = & $iniCheck $iniAcl; $iniResults += $got
    try { $acl = Get-Acl -LiteralPath $iniAcl; [void]$acl.RemoveAccessRule($denyWrite); Set-Acl -LiteralPath $iniAcl -AclObject $acl } catch { "  note: the deny-write rule of $iniAcl could not be removed - the temporary folder may stay" }
    Check "ini check: a deny-write ACL (NTFS rights) - cannot be written, the kind of error only (got: $got)" ("$got" -match 'acl\.ini cannot be written \(UnauthorizedAccessException\)$')
  }
  $hashBefore = (Get-FileHash -LiteralPath $iniGood -Algorithm SHA256).Hash
  (Get-Item -LiteralPath $iniGood).LastWriteTimeUtc = [datetime]::new(2020, 1, 2, 3, 4, 5, [DateTimeKind]::Utc)
  $timeBefore = (Get-Item -LiteralPath $iniGood).LastWriteTimeUtc
  $got = & $iniCheck $iniGood
  Check 'ini check: a good file after the check - no problem, the same hash and the same last write time' (($got -eq '') -and ((Get-FileHash -LiteralPath $iniGood -Algorithm SHA256).Hash -eq $hashBefore) -and ((Get-Item -LiteralPath $iniGood).LastWriteTimeUtc -eq $timeBefore))
  Check 'ini check: no answer carries the content of the file (the password word)' (-not ($iniResults | Where-Object { "$_".Contains($secretWord) -or "$_".Contains('l2bot') -or "$_".Contains('jdbc') }))

  # Save-L2SchemaMark (owner's quiz 03.12): the mark in a folder that does not exist yet; a mark that cannot be written - WARNING, no exception.
  $markSave = Get-Body $step02 'Save-L2SchemaMark'
  $markPath = Join-Path $Work 'mark02\server\setup_state\db_schema_incomplete.txt'
  $script:LogLines = @()
  $markSaved = & $markSave $markPath 3 '3 of 10 SQL files failed'
  Check 'mark: written - returns $true (one value, a boolean)' (($markSaved -is [bool]) -and ($markSaved -eq $true))
  $markRows = if (Test-Path -LiteralPath $markPath) { @([IO.File]::ReadAllText($markPath) -split "`r`n") } else { @() }
  Check "mark: written into a new setup_state folder - name line, date, failed files 3, reason (got: $($markRows -join ' | '))" (($markRows.Count -ge 4) -and ($markRows[0] -eq 'db_schema_incomplete') -and ($markRows[1] -match "^date`t\d{4}-\d\d-\d\d \d\d:\d\d:\d\d$") -and ($markRows[2] -eq "failed_files`t3") -and ($markRows[3] -eq "reason`t3 of 10 SQL files failed"))
  Check 'mark: the log says Mark left' ([bool]($script:LogLines | Where-Object { $_ -like "Mark left: $markPath*" }))
  $markBlocker = Join-Path $Work 'mark02\a_file.txt'
  [IO.File]::WriteAllText($markBlocker, 'x', $ascii)
  $script:LogLines = @()
  $message = ''
  $markSaved = $null
  try { $markSaved = & $markSave (Join-Path $markBlocker 'setup_state\db_schema_incomplete.txt') 1 'x' } catch { $message = "$($_.Exception.Message)" }
  Check 'mark: cannot be written (its folder is a file) - no exception, a WARNING line' (($message -eq '') -and [bool]($script:LogLines | Where-Object { $_ -like 'WARNING: the mark *could not be written*' }))
  Check 'mark: cannot be written - returns $false (one value, a boolean)' (($markSaved -is [bool]) -and ($markSaved -eq $false))

  # The order of the step (parsed) - and each order check catches a spoiled copy of the text.
  $tree02 = Get-TextTree $text02
  Check 'step 02 parses' ([bool]$tree02)
  Check 'step 02: ASCII only' (-not ([IO.File]::ReadAllBytes($step02) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  $heads = @([regex]::Matches($text02, 'Log "`n== (\d+)\. ') | ForEach-Object { $_.Groups[1].Value })
  Check "step 02: step headers of the log are 1..8 in order (got $($heads -join ','))" (($heads -join ',') -eq '1,2,3,4,5,6,7,8')
  Check 'step 02: the end lines SETUP 02 FINISHED / SETUP 02 FAILED: (the wizard reads FINISHED)' ($text02.Contains('Log "`nSETUP 02 FINISHED"') -and $text02.Contains('SETUP 02 FAILED: '))
  Check 'step 02: the old guess "else { 0 }" of the table count is gone' ((-not $text02.Contains('$hadTables')) -and (-not $text02.Contains('else { 0 }')))
  Check '28.12: the build zip is asked for only in the branch that unpacks it (no server\game)' (Test-Db02ZipGate $tree02)
  $zipLine = [regex]::Match($text02, '(?m)^    if \(-not \(Test-Path \$Build\)\) \{ throw [^\r\n]*\r?\n').Value
  Check '28.12 caught: the build zip asked for always' ($zipLine -and (Test-Caught (Edit-Spoil (Edit-Spoil $text02 $zipLine '') "  if (Test-Path (Join-Path `$Server 'game')) {" "$zipLine  if (Test-Path (Join-Path `$Server 'game')) {") 'Test-Db02ZipGate'))
  Check 'K4: the server check is in the try, before the first Read-Host' (Test-Db02ServerFirst $tree02)
  Check 'K4 caught: the refusal turned into a log line' (Test-Caught (Edit-Spoil $text02 'throw "Server is running' 'Log "Server is running') 'Test-Db02ServerFirst')
  Check 'K4 caught: a Read-Host before the server check' (Test-Caught ([regex]::new('(?m)^try \{').Replace($text02, "try {`r`n  `$early = Read-Host 'x'", 1)) 'Test-Db02ServerFirst')
  Check 'K3: the state is read and unknown throws before CREATE USER; only probe / port / count run before; -Reimport refusals before CREATE USER' (Test-Db02StateFirst $tree02)
  Check 'K3 caught: unknown only logged' (Test-Caught (Edit-Spoil $text02 "if (`$dbState.State -eq 'unknown') { throw" "if (`$dbState.State -eq 'unknown') { Log") 'Test-Db02StateFirst')
  Check 'K3 caught: the user SQL run before the state is read' (Test-Caught (Edit-Spoil $text02 '  $stateOut = Invoke-Sql $rootCnf $tables' ("  `$out = Invoke-Sql `$rootCnf `$setup`r`n" + '  $stateOut = Invoke-Sql $rootCnf $tables')) 'Test-Db02StateFirst')
  Check 'K3 caught: a -Reimport refusal turned into a log line' (Test-Caught (Edit-Spoil $text02 'throw "$reimportSource refused - nothing was changed (' 'Log "$reimportSource refused - nothing was changed (') 'Test-Db02StateFirst')
  Check 'K3: the import runs only under if ($importSchema), true only for empty or installed + $wantReimport' (Test-Db02ImportGate $tree02)
  Check 'K3 caught: $importSchema true for unknown' (Test-Caught (Edit-Spoil $text02 "`$importSchema = (`$dbState.State -eq 'empty')" "`$importSchema = (`$dbState.State -ne 'installed')") 'Test-Db02ImportGate')
  Check 'K3 caught: the import under if ($true)' (Test-Caught (Edit-Spoil $text02 "  if (`$importSchema) {`r`n    # 03.12 (owner's quiz): the mark goes down" "  if (`$true) {`r`n    # 03.12 (owner's quiz): the mark goes down") 'Test-Db02ImportGate')
  # Swaps of whole sections "  # ---------- N." .. "  # ---------- N+1.".
  $at5 = $text02.IndexOf('  # ---------- 5.'); $at6 = $text02.IndexOf('  # ---------- 6.'); $at7 = $text02.IndexOf('  # ---------- 7.'); $at8 = $text02.IndexOf('  # ---------- 8.')
  $swapped = if (($at6 -ge 0) -and ($at7 -gt $at6) -and ($at8 -gt $at7)) { $text02.Substring(0, $at6) + $text02.Substring($at7, $at8 - $at7) + $text02.Substring($at6, $at7 - $at6) + $text02.Substring($at8) } else { $null }
  $iniEarly = if (($at5 -ge 0) -and ($at6 -gt $at5) -and ($at7 -gt $at6)) { $text02.Substring(0, $at5) + $text02.Substring($at6, $at7 - $at6) + $text02.Substring($at5, $at6 - $at5) + $text02.Substring($at7) } else { $null }
  Check 'K5 order: both Database.ini are written after CREATE USER / ALTER USER and before the import loop' (Test-Db02IniFirst $tree02)
  Check 'K5 order caught: the Database.ini section moved after the import' (Test-Caught $swapped 'Test-Db02IniFirst')
  Check 'K5 order caught: the Database.ini section moved before the password change' (Test-Caught $iniEarly 'Test-Db02IniFirst')
  Check 'K5: after the import loop - if ($fail -gt 0) { throw ... names ... 02_database.bat -Reimport }' (Test-Db02FailThrow $tree02)
  Check 'K5 caught: the failed import only logged' (Test-Caught (Edit-Spoil $text02 'throw "$fail of' 'Log "$fail of') 'Test-Db02FailThrow')
  $failBlock = [regex]::Match($text02, '(?ms)^    if \(\$fail -gt 0\) \{.*?^    \}\r?\n')
  $failMoved = if ($failBlock.Success) { Edit-Spoil ($text02.Remove($failBlock.Index, $failBlock.Length)) "    foreach (`$part in 'login','game') {" ($failBlock.Value + "    foreach (`$part in 'login','game') {") } else { $null }
  Check 'K5 caught: the fail check moved before the import loop' (Test-Caught $failMoved 'Test-Db02FailThrow')
  Check 'step 02: no two variable names differ only by case' (Test-NoCaseTwins $tree02)
  Check 'case twins caught: $Rc next to $rc' (Test-Caught ($text02 + "`r`n`$Rc = 1`r`n") 'Test-NoCaseTwins')
  # 05.12 (third review): the same rule for step 19 ($RunStamp next to $runStamp was there) and steps 02a, 05.
  foreach ($twinStep in '19_find_mariadb.ps1', '02a_reset_root.ps1', '05_admin.ps1') {
    $twinText = [IO.File]::ReadAllText((Join-Path $Root "setup\$twinStep")) -replace '\r?\n', "`r`n"
    Check "${twinStep}: no two variable names differ only by case" (Test-NoCaseTwins (Get-TextTree $twinText))
  }
  $twin19 = [IO.File]::ReadAllText((Join-Path $Root 'setup\19_find_mariadb.ps1')) -replace '\r?\n', "`r`n"
  Check 'case twins caught: 19 with $FolderStamp and $folderstamp' (Test-Caught ($twin19 + "`r`n`$folderstamp = 1`r`n") 'Test-NoCaseTwins')

  # Review 03.12 and the mark "schema incomplete" (owner's quiz 03.12).
  Check 'K4: Get-CimInstance -ErrorAction Stop inside a try whose catch throws' (Test-Db02CimStop $tree02)
  Check 'K4 caught: the CIM call without -ErrorAction Stop' (Test-Caught (Edit-Spoil $text02 "-Filter `"Name='java.exe'`" -ErrorAction Stop" "-Filter `"Name='java.exe'`" -ErrorAction SilentlyContinue") 'Test-Db02CimStop')
  Check 'K4 caught: the catch of the CIM call only logs' (Test-Caught (Edit-Spoil $text02 'catch { throw "Could not read the list of processes' 'catch { Log "Could not read the list of processes') 'Test-Db02CimStop')
  Check 'ini: both Database.ini checked (Test-L2DbIni, throw) before the first Read-Host and CREATE USER' (Test-Db02IniCheck $tree02)
  Check 'ini caught: a bad ini only logged' (Test-Caught (Edit-Spoil $text02 'if ($iniProblem) { throw' 'if ($iniProblem) { Log') 'Test-Db02IniCheck')
  Check 'ini caught: only the game ini checked' (Test-Caught (Edit-Spoil $text02 "foreach (`$ini in (Join-Path `$Server 'login\config\Database.ini'), (Join-Path `$Server 'game\config\Database.ini')) {`r`n    `$iniProblem" "foreach (`$ini in (Join-Path `$Server 'game\config\Database.ini')) {`r`n    `$iniProblem") 'Test-Db02IniCheck')
  Check 'mark: each throw of the import branch right after Save-L2SchemaMark (no files, failed files, no tables); removed once, after them' (Test-Db02MarkPaths $tree02)
  Check 'mark caught: no mark before the failed-files throw' (Test-Caught ([regex]::new("(?m)^[ \t]*\`$null = Save-L2SchemaMark \`$SchemaMark \`$fail [^\r\n]*\r?\n").Replace($text02, '', 1)) 'Test-Db02MarkPaths')
  Check 'mark caught: the mark not removed on success' (Test-Caught (Edit-Spoil $text02 'Remove-Item -LiteralPath $SchemaMark' 'Remove-Item -LiteralPath $LogFile') 'Test-Db02MarkPaths')
  Check 'mark caught: the mark left on success too' (Test-Caught (Edit-Spoil $text02 '    Log "Tables in ${DbName}: $($afterState.Count)"' ("    Save-L2SchemaMark `$SchemaMark 0 'x'`r`n" + '    Log "Tables in ${DbName}: $($afterState.Count)"')) 'Test-Db02MarkPaths')
  # Round 3 (owner's quiz 03.12): the mark goes down as soon as the import starts; the re-import names who asked for it.
  Check 'mark start: -not (Save-L2SchemaMark) -> throw, in the import branch before the first Invoke-Sql of the import loop' (Test-Db02MarkStart $tree02)
  $startLine = [regex]::Match($text02, '(?m)^    if \(-not \(Save-L2SchemaMark [^\r\n]*\r?\n')
  $okLine = [regex]::Match($text02, '(?m)^    Log "Imported OK: \$ok, failed: \$fail"\r?\n')
  $startMoved = $null
  if ($startLine.Success -and $okLine.Success -and ($startLine.Index -lt $okLine.Index)) {
    $startMoved = $text02.Substring(0, $startLine.Index) + $text02.Substring($startLine.Index + $startLine.Length, $okLine.Index + $okLine.Length - $startLine.Index - $startLine.Length) + $startLine.Value + $text02.Substring($okLine.Index + $okLine.Length)
  }
  Check 'mark start caught: the start mark moved after the import loop' (Test-Caught $startMoved 'Test-Db02MarkStart')
  Check 'mark start caught: a start mark that cannot be written only logged' (Test-Caught (Edit-Spoil $text02 "'import started')) { throw `"Could not write the mark" "'import started')) { Log `"Could not write the mark") 'Test-Db02MarkStart')
  Check 'mark paths: a start mark followed by Log (not inside if -not ... throw) is a Save without a throw - caught' (Test-Caught (Edit-Spoil $text02 "    if (-not (Save-L2SchemaMark `$SchemaMark 0 'import started')) {" "    `$null = Save-L2SchemaMark `$SchemaMark 0 'import started'`r`n    Log 'x'`r`n    if (`$false) {") 'Test-Db02MarkPaths')
  Check 're-import source: $reimportSource is -Reimport or the mark; the refusals and the lines of the confirmation block name it' (Test-Db02SourceNamed $tree02)
  Check 're-import source caught: a refusal says "-Reimport refused" as a fixed text' (Test-Caught (Edit-Spoil $text02 'throw "$reimportSource refused - nothing was changed (' 'throw "-Reimport refused - nothing was changed (') 'Test-Db02SourceNamed')
  Check 're-import source caught: the "no characters" line without the source' (Test-Caught (Edit-Spoil $text02 'Log "${reimportSource}: no characters' 'Log "-Reimport: no characters') 'Test-Db02SourceNamed')
  Check 're-import source caught: the source always -Reimport' (Test-Caught (Edit-Spoil $text02 "else { 'Re-import by the mark of an incomplete import' }" "else { '-Reimport' }") 'Test-Db02SourceNamed')
  Check 'mark: read by Test-Path; $wantReimport = -Reimport or the mark; the confirmation runs under installed -and $wantReimport' (Test-Db02MarkGate $tree02)
  Check 'mark caught: $wantReimport without the mark' (Test-Caught (Edit-Spoil $text02 '$wantReimport = $Reimport -or $schemaMarked' '$wantReimport = [bool]$Reimport') 'Test-Db02MarkGate')
  Check 'mark caught: the confirmation only for -Reimport (the mark imports without it)' (Test-Caught (Edit-Spoil $text02 "if ((`$dbState.State -eq 'installed') -and `$wantReimport) {" "if ((`$dbState.State -eq 'installed') -and `$Reimport) {") 'Test-Db02MarkGate')
  Check 'import: the tables counted as l2bot after the import - throw when not installed' (Test-Db02AfterChecks $tree02)
  Check 'import caught: the table check after the import removed' (Test-Caught (Edit-Spoil $text02 "if (`$afterState.State -ne 'installed') {" "if (`$afterState.State -eq 'none') {") 'Test-Db02AfterChecks')
  Check 'secrets: no Log / Write-Host / throw carries $botPass, $plain, $typed, $sec' (Test-Db02NoSecrets $tree02)
  Check 'secrets caught: Log with $botPass' (Test-Caught ($text02 + "`r`nLog `"pass `$botPass`"`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: throw with $typed' (Test-Caught (Edit-Spoil $text02 '(the word REIMPORT was not typed).' '(typed: $typed).') 'Test-Db02NoSecrets')
  Check 'secrets caught: Write-Host $plain' (Test-Caught ($text02 + "`r`nWrite-Host `$plain`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: Log $sec' (Test-Caught ($text02 + "`r`nLog `$sec`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: Log "Updated $ini $t" (the ini text with the l2bot password)' (Test-Caught (Edit-Spoil $text02 'Log "Updated $ini (password not shown; database port $DbPort)"' 'Log "Updated $ini $t"') 'Test-Db02NoSecrets')
  Check 'secrets caught: Write-Output $rootSec' (Test-Caught ($text02 + "`r`nWrite-Output `$rootSec`r`n") 'Test-Db02NoSecrets')
  Check 'secrets caught: Add-Content with $botPass' (Test-Caught ($text02 + "`r`nAdd-Content -Path `$LogFile -Value `$botPass`r`n") 'Test-Db02NoSecrets')

  # Round 4 (acceptance review 03.12).
  Check 'A: decisions wired - $null then refuse -> throw; "$typed" from the Read-Host above, then -ne go -> throw; counts, players, K4 -gt 0' (Test-Db02Wiring $tree02)
  Check 'A caught: "$typed" replaced by REIMPORT' (Test-Caught (Edit-Spoil $text02 "`$dbCounts['accounts'] `"`$typed`"" "`$dbCounts['accounts'] 'REIMPORT'") 'Test-Db02Wiring')
  Check 'A caught: $dbCounts[$countKey] = 0' (Test-Caught (Edit-Spoil $text02 '$dbCounts[$countKey] = $countRead.Count' '$dbCounts[$countKey] = 0') 'Test-Db02Wiring')
  Check "A caught: -ne 'go' turned into -eq 'refuse'" (Test-Caught (Edit-Spoil $text02 "if (`$decision -ne 'go') { throw" "if (`$decision -eq 'refuse') { throw") 'Test-Db02Wiring')
  Check 'A caught: the refuse check after the first decision removed' (Test-Caught ([regex]::new("(?m)^[ \t]*if \(\`$decision -eq 'refuse'\) \{ throw [^\r\n]*\r?\n").Replace($text02, '', 1)) 'Test-Db02Wiring')
  Check 'A caught: K4 $running.Count -gt 99' (Test-Caught (Edit-Spoil $text02 'if ($running.Count -gt 0) { throw' 'if ($running.Count -gt 99) { throw') 'Test-Db02Wiring')
  Check 'A caught: $players without the bots taken off' (Test-Caught (Edit-Spoil $text02 "[math]::Max(0, `$dbCounts['total'] - `$dbCounts['bots'])" "[math]::Max(0, `$dbCounts['total'])") 'Test-Db02Wiring')
  $script:PartsRoot = Join-Path $Work 'parts02'
  New-Item -ItemType Directory -Force -Path (Join-Path $script:PartsRoot 'one_empty\login'), (Join-Path $script:PartsRoot 'one_empty\game'), (Join-Path $script:PartsRoot 'both\login'), (Join-Path $script:PartsRoot 'both\game') | Out-Null
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'one_empty\game\a.sql'), 'SELECT 1;', $ascii)
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'one_empty\login\notes.txt'), 'not sql', $ascii)
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'both\login\accounts.sql'), 'SELECT 1;', $ascii)
  [IO.File]::WriteAllText((Join-Path $script:PartsRoot 'both\game\characters.sql'), 'SELECT 1;', $ascii)
  Check 'D: file lists of login and game taken in step 4 (after $importSchema, before CREATE USER), a part with 0 files throws (run on temporary folders), the loop imports the lists' (Test-Db02PartsFirst $tree02)
  Check 'D caught: an empty part only logged - the step goes on to the import' (Test-Caught (Edit-Spoil $text02 'if ($schemaFiles[$part].Count -eq 0) { throw' 'if ($schemaFiles[$part].Count -eq 0) { Log') 'Test-Db02PartsFirst')
  Check 'D caught: an empty part never noticed (-lt 0)' (Test-Caught (Edit-Spoil $text02 'if ($schemaFiles[$part].Count -eq 0) {' 'if ($schemaFiles[$part].Count -lt 0) {') 'Test-Db02PartsFirst')
  Check 'D caught: the loop takes the folder again instead of the lists' (Test-Caught (Edit-Spoil $text02 'foreach ($f in $schemaFiles[$part]) {' 'foreach ($f in (Get-ChildItem (Join-Path $sqlRoot $part) -Filter *.sql)) {') 'Test-Db02PartsFirst')
  Check 'C: no Read-Host after the root login while the root file is on disk; the second file made from $rootSec' (Test-Db02RootAsk $tree02)
  Check 'C caught: the root file kept during the REIMPORT question' (Test-Caught ([regex]::new("(?m)^[ \t]*Remove-Item -LiteralPath \`$rootCnf -Force -ErrorAction Stop\r?\n[ \t]*\`$typed = Read-Host").Replace($text02, '      $typed = Read-Host', 1)) 'Test-Db02RootAsk')
  Check 'C caught: the second file made from $sec instead of $rootSec' (Test-Caught (Edit-Spoil $text02 'SecureStringToBSTR($rootSec))' 'SecureStringToBSTR($sec))') 'Test-Db02RootAsk')
  Check 'C: the root file removed right after the SQL of step 5, before if ($setupRc -ne 0), before Database.ini; no root SQL after it' (Test-Db02RootGone $tree02)
  Check 'C caught: the root file removed only after the rc check (a failed SQL keeps it)' (Test-Caught (Edit-Spoil $text02 ("  Remove-Item -LiteralPath `$rootCnf -Force -ErrorAction Stop`r`n  if (`$setupRc -ne 0) { throw `"Creating DB/user failed: `$(`$out -join ' ')`" }") ("  if (`$setupRc -ne 0) { throw `"Creating DB/user failed: `$(`$out -join ' ')`" }`r`n  Remove-Item -LiteralPath `$rootCnf -Force -ErrorAction Stop")) 'Test-Db02RootGone')
  Check 'C caught: a root SQL after the removal' (Test-Caught (Edit-Spoil $text02 '  $botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf' ("  `$null = Invoke-Sql `$rootCnf `$tables`r`n" + '  $botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf')) 'Test-Db02RootGone')
  Check 'C: a failed login attempt removes its own file (else of if ($rc -eq 0))' (Test-Db02RootFailed $tree02)
  Check 'C caught: the failed attempt keeps its file' (Test-Caught (Edit-Spoil $text02 'else { Remove-Item -LiteralPath $cnf -Force -ErrorAction Stop; Log "Root login failed' 'else { Log "Root login failed') 'Test-Db02RootFailed')
  Check 'E / F: "no characters" names the accounts; the found-mark line and the refusals by the mark say how to delete the mark by hand' (Test-Db02MarkExit $tree02)
  Check 'E caught: "no characters" without the accounts' (Test-Caught (Edit-Spoil $text02 " (accounts `$(`$dbCounts['accounts']))" '') 'Test-Db02MarkExit')
  Check 'F caught: a refusal without $markHint' (Test-Caught (Edit-Spoil $text02 '(the word REIMPORT was not typed).$markHint"' '(the word REIMPORT was not typed)."') 'Test-Db02MarkExit')
  Check 'F caught: the found-mark line without the way out' (Test-Caught (Edit-Spoil $text02 ' If the database is complete (restored from a copy, for example), delete the mark by hand: $SchemaMark" }' '" }') 'Test-Db02MarkExit')
  Check '.cnf files: every New-Cnf result goes into $tmpFiles in the same or the next statement' (Test-Db02CnfCleanup $tree02)
  Check '.cnf caught: the l2bot .cnf not put into $tmpFiles' (Test-Caught (Edit-Spoil $text02 '$botCnf = New-Cnf $DbUser $botPass; $tmpFiles += $botCnf' '$botCnf = New-Cnf $DbUser $botPass') 'Test-Db02CnfCleanup')
  Check '.cnf caught: the root .cnf put into $tmpFiles a statement too late' (Test-Caught (Edit-Spoil $text02 "`$cnf = New-Cnf 'root' `$plain; `$tmpFiles += `$cnf" "`$cnf = New-Cnf 'root' `$plain; `$plain = `$null; `$tmpFiles += `$cnf") 'Test-Db02CnfCleanup')

  # 04.12 (owner's quiz): a server without utf8mb4 (MySQL 5.1 on a tester's PC).
  # Review 04.12: the recognizer lives in step 19 now (steps 02, 02a, 05 call it).
  $noUtf = Get-Body (Join-Path $Root 'setup\19_find_mariadb.ps1') 'Test-L2NoUtf8mb4'
  $text19b = [IO.File]::ReadAllText((Join-Path $Root 'setup\19_find_mariadb.ps1')) -replace '\r?\n', "`r`n"
  $noUtfSpoiled = Get-TextBody (Edit-Spoil $text19b "'?utf8mb4'? is not a compiled character set" "'?utf8mb4'? is not a known character set") 'Test-L2NoUtf8mb4'
  $utfLine = "Root login failed: C:\Program Files\MySQL\MySQL Server 5.1\bin\mysql.exe: Character set 'utf8mb4' is not a compiled character set and is not specified in the 'c:\Program Files\MySQL\MySQL Server 5.1\\share\charsets\Index.xml' file"
  Check 'utf8mb4: the line of the tester''s log - true' ((& $noUtf $utfLine) -eq $true)
  Check 'utf8mb4 caught: another wording of the pattern misses the tester''s line' ($noUtfSpoiled -and ((& $noUtfSpoiled $utfLine) -eq $false))
  Check 'utf8mb4: the same as two output lines (mysql.exe prints it with the error line after) - true' ((& $noUtf @("mysql.exe: Character set 'utf8mb4' is not a compiled character set and is not specified in the 'x' file", 'ERROR 2019 (HY000): Can''t initialize character set utf8mb4')) -eq $true)
  Check 'utf8mb4: a wrong password (ERROR 1045) - false' ((& $noUtf "ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: YES)") -eq $false)
  Check 'utf8mb4: no output - false' ((& $noUtf $null) -eq $false)
  $noUtfInverted = Get-TextBody (Edit-Spoil $text19b "-join ' ') -match `"Character set" "-join ' ') -notmatch `"Character set") 'Test-L2NoUtf8mb4'
  Check 'utf8mb4 caught: an inverted match says true for ERROR 1045 and for no output' ($noUtfInverted -and ((& $noUtfInverted "ERROR 1045 (28000): Access denied for user 'root'@'localhost' (using password: YES)") -eq $true) -and ((& $noUtfInverted $null) -eq $true))
  Check 'TooOld: step 2 stops (if $dbPick.TooOld / Test-L2DbTooOld $handVersion -> throw Get-L2TooOldText) after the number is picked, before the root password and the first New-Cnf' (Test-Db02TooOldFirst $tree02)
  Check 'TooOld caught: the stop turned into a log line' (Test-Caught (Edit-Spoil $text02 'if ($dbPick.TooOld) { throw' 'if ($dbPick.TooOld) { Log') 'Test-Db02TooOldFirst')
  Check 'TooOld caught: the folder given by hand not checked' (Test-Caught (Edit-Spoil $text02 'if (Test-L2DbTooOld $handVersion) { throw' 'if (Test-L2DbTooOld $handVersion) { Log') 'Test-Db02TooOldFirst')
  $stopLine = [regex]::Match($text02, '(?m)^    if \(\$dbPick\.TooOld\) \{ throw [^\r\n]*\r?\n')
  $tooOldLate = if ($stopLine.Success) { Edit-Spoil ($text02.Remove($stopLine.Index, $stopLine.Length)) '  Log "Database port: $DbPort"' ($stopLine.Value + '  Log "Database port: $DbPort"') } else { $null }
  Check 'TooOld caught: the stop moved after the root login' (Test-Caught $tooOldLate 'Test-Db02TooOldFirst')
  $tooOldEarly = if ($stopLine.Success) { Edit-Spoil ($text02.Remove($stopLine.Index, $stopLine.Length)) '    if ($dbList.Count -gt 1) {' ($stopLine.Value + '    if ($dbList.Count -gt 1) {') } else { $null }
  Check 'TooOld caught: the stop before the number is picked (a TooOld picked by number goes on)' (Test-Caught $tooOldEarly 'Test-Db02TooOldFirst')
  Check 'utf8mb4: in the login loop "elseif (Test-L2NoUtf8mb4 $out)" removes the attempt file, then throws (no next attempt, no Root login failed)' (Test-Db02Utf8Stop $tree02)
  Check 'utf8mb4 caught: the stop only logged (three attempts again)' (Test-Caught (Edit-Spoil $text02 'throw (Get-L2TooOldText "The database client $Mysql" $otherDb.Db' 'Log (Get-L2TooOldText "The database client $Mysql" $otherDb.Db') 'Test-Db02Utf8Stop')
  Check 'utf8mb4 caught: the attempt file kept on the stop' (Test-Caught (Edit-Spoil $text02 "      Remove-Item -LiteralPath `$cnf -Force -ErrorAction Stop`r`n      `$otherHow = ''" "      `$otherHow = ''") 'Test-Db02Utf8Stop')
  Check 'utf8mb4 caught: the recognizer not called' (Test-Caught (Edit-Spoil $text02 'elseif (Test-L2NoUtf8mb4 $out) {' 'elseif ($false) {') 'Test-Db02Utf8Stop')

  "== Step 02: the template of start_server.bat - the block of the local database (24.12, step 32; parsed)"
  # The lines of the template: the string constants of the array assigned to $all (step 8 of step 02), in their order.
  $tplLines = {
    param($scriptText)
    $tree = Get-TextTree $scriptText
    if (-not $tree) { return $null }
    $assign = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$all') }, $true)) | Select-Object -First 1
    if (-not $assign) { return $null }
    $arrayNode = @($assign.Right.FindAll({ param($node) $node -is [System.Management.Automation.Language.ArrayLiteralAst] }, $true)) | Select-Object -First 1
    if (-not $arrayNode) { return $null }
    return @($arrayNode.Elements | ForEach-Object { "$($_.Value)" })
  }
  # What is wrong with the block (an empty list - nothing): it is there (if exist "%~dp0database\local_db.json" ( at column 0), after the
  # refusal of a second start (its closing ")" after "if defined L2_BUSY (") and before the models (:8080) and run\login.bat; inside -
  # powershell ... 32_local_db_run.ps1" -Start, then if errorlevel 1 ( with exit /b 1 before its ")"; no ( or ) in an echo of the block;
  # every line of the template ASCII.
  $tplProblems = {
    param($scriptText)
    $rows = & $tplLines $scriptText
    if (-not $rows) { return @('the template (the array assigned to $all) is not found') }
    $found = @()
    if (@($rows | Where-Object { $_ -match '[^\x00-\x7F]' }).Count -gt 0) { $found += 'a line of the template is not ASCII' }
    $openAt = [array]::IndexOf([object[]]$rows, 'if exist "%~dp0database\local_db.json" (')
    if ($openAt -lt 0) { return @($found + 'no line if exist "%~dp0database\local_db.json" (') }
    $closeAt = -1
    for ($i = $openAt + 1; $i -lt $rows.Count; $i++) { if ($rows[$i] -ceq ')') { $closeAt = $i; break } }
    if ($closeAt -lt 0) { return @($found + 'the block of the local database is not closed') }
    $busyAt = [array]::IndexOf([object[]]$rows, 'if defined L2_BUSY (')
    $busyEnd = -1
    if ($busyAt -ge 0) { for ($i = $busyAt + 1; $i -lt $rows.Count; $i++) { if ($rows[$i] -ceq ')') { $busyEnd = $i; break } } }
    $modelsAt = -1; $loginAt = -1
    for ($i = 0; $i -lt $rows.Count; $i++) {
      if (($modelsAt -lt 0) -and ($rows[$i] -match ':8080 ')) { $modelsAt = $i }
      if (($loginAt -lt 0) -and ($rows[$i] -match 'run\\login\.bat')) { $loginAt = $i }
    }
    if (($busyEnd -lt 0) -or ($openAt -lt $busyEnd)) { $found += 'the block is not after the refusal of a second start (ports 2106 / 7777)' }
    if (($modelsAt -lt 0) -or ($loginAt -lt 0) -or ($closeAt -gt $modelsAt) -or ($closeAt -gt $loginAt)) { $found += 'the block is not before the models and run\login.bat' }
    $inner = @($rows[($openAt + 1)..($closeAt - 1)])
    if (@($inner | Where-Object { $_ -match '^\s*powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup\\32_local_db_run\.ps1" -Start$' }).Count -ne 1) { $found += 'no powershell ... setup\32_local_db_run.ps1" -Start in the block' }
    $errAt = -1
    for ($i = 0; $i -lt $inner.Count; $i++) { if ($inner[$i] -match '^\s*if errorlevel 1 \($') { $errAt = $i; break } }
    $exitSeen = $false
    if ($errAt -ge 0) { for ($i = $errAt + 1; $i -lt $inner.Count; $i++) { if ($inner[$i].Trim() -ceq ')') { break }; if ($inner[$i].Trim() -ceq 'exit /b 1') { $exitSeen = $true } } }
    if (-not $exitSeen) { $found += 'no exit /b 1 inside if errorlevel 1 ( of the block' }
    if (@($inner | Where-Object { ($_.Trim() -match '^echo') -and ($_ -match '[()]') }).Count -gt 0) { $found += 'an echo with ( or ) inside the block' }
    return @($found)
  }
  $tplNow = @(& $tplProblems $text02)
  Check "the template of start_server.bat: the block of the local database after the refusal of a second start, before the models and run\login.bat, powershell ... 32_local_db_run.ps1 -Start, exit /b 1 inside if errorlevel 1, no ( ) in its echo, ASCII$(if ($tplNow) { ': ' + ($tplNow -join '; ') })" ($tplNow.Count -eq 0)
  $tplRows = & $tplLines $text02
  Check "the template: the lines before the block of the local database are those of 11.12 (the refusal of a second start), the last three start the models, Login, Game ($(@($tplRows).Count) lines)" ($tplRows -and ($tplRows[3] -ceq 'set "L2_BUSY="') -and ($tplRows[$tplRows.Count - 1] -ceq 'start "" "%~dp0run\game.bat"') -and ($tplRows[$tplRows.Count - 3] -ceq 'start "" "%~dp0run\login.bat"'))
  $loginRow = "    'start `"`" `"%~dp0run\login.bat`"',`r`n"
  $tplMoved = Edit-Spoil (Edit-Spoil $text02 $loginRow '') "    'rem 24.12 (step 32)" ($loginRow + "    'rem 24.12 (step 32)")
  Check 'template caught: run\login.bat started before the block of the local database' ($tplMoved -and (@(& $tplProblems $tplMoved) -contains 'the block is not before the models and run\login.bat'))
  # The block (from its rem line to the line of the models) moved in front of the refusal of a second start.
  $blockFrom = $text02.IndexOf("    'rem 24.12 (step 32)")
  $blockTo = $text02.IndexOf("    'netstat -ano | findstr /c:`":8080 `"")
  $tplEarly = $null
  if (($blockFrom -ge 0) -and ($blockTo -gt $blockFrom)) {
    $blockText = $text02.Substring($blockFrom, $blockTo - $blockFrom)
    $tplEarly = Edit-Spoil $text02.Remove($blockFrom, $blockTo - $blockFrom) "    'set `"L2_BUSY=`"',`r`n" ($blockText + "    'set `"L2_BUSY=`"',`r`n")
  }
  Check 'template caught: the block of the local database before the refusal of a second start ends' ($tplEarly -and (@(& $tplProblems $tplEarly) -contains 'the block is not after the refusal of a second start (ports 2106 / 7777)'))
  $tplNoExit = Edit-Spoil $text02 "    '    exit /b 1',`r`n" ''
  Check 'template caught: no exit /b 1 when the local database did not start' ($tplNoExit -and (@(& $tplProblems $tplNoExit) -contains 'no exit /b 1 inside if errorlevel 1 ( of the block'))
  $tplParen = Edit-Spoil $text02 'echo LOCAL DATABASE DID NOT START - see setup\logs\32_local_db_run.log' 'echo LOCAL DATABASE DID NOT START (see setup\logs\32_local_db_run.log)'
  Check 'template caught: ( ) in an echo of the block' ($tplParen -and (@(& $tplProblems $tplParen) -contains 'an echo with ( or ) inside the block'))
  $tplWide = Edit-Spoil $text02 'LOCAL DATABASE DID NOT START -' ('LOCAL DATABASE DID NOT START ' + [char]0x2014)
  Check 'template caught: a line of the template not ASCII' ($tplWide -and (@(& $tplProblems $tplWide) -contains 'a line of the template is not ASCII'))
  $tplNoStart = Edit-Spoil $text02 '32_local_db_run.ps1" -Start' '32_local_db_run.ps1"'
  Check 'template caught: the keeper called without -Start' ($tplNoStart -and (@(& $tplProblems $tplNoStart) -contains 'no powershell ... setup\32_local_db_run.ps1" -Start in the block'))

  "== The end of a step: exit code 1 with FAILED (parsed)"
  $setupDir = Join-Path $Root 'setup'
  $stepScripts = @(Get-ChildItem -LiteralPath $setupDir -Filter '*.ps1' -File | Where-Object { $_.Name -match '^\d' } | Sort-Object Name)
  $catchCount = 0
  $catchBad = @()
  foreach ($stepScript in $stepScripts) {
    $tree = Get-Tree $stepScript.FullName
    foreach ($catchNode in @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true))) {
      if (-not $catchNode.Body.Extent.Text.Contains('FAILED')) { continue }
      $catchCount++
      if (-not (Test-ExitOne $catchNode $tree)) { $catchBad += "$($stepScript.Name):$($catchNode.Extent.StartLineNumber)" }
    }
  }
  Check "every catch that writes FAILED ends with exit 1 ($catchCount catch blocks in $($stepScripts.Count) scripts$(if ($catchBad) { '; without: ' + ($catchBad -join ', ') }))" (($catchCount -gt 0) -and ($catchBad.Count -eq 0))
  # The other way round (review 02.12): a catch that ends the step with code 1 writes the end line too - the code and the log agree.
  $exitCount = 0
  $exitBad = @()
  foreach ($stepScript in $stepScripts) {
    $tree = Get-Tree $stepScript.FullName
    foreach ($catchNode in @($tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.CatchClauseAst] }, $true))) {
      if (-not (Test-ExitOne $catchNode $tree)) { continue }
      $exitCount++
      $bodyText = $catchNode.Body.Extent.Text
      $okLine = $bodyText -match 'SETUP \d+\w*(?: UNDO)? FAILED'
      # Step 23 writes "$Tag FAILED: ..." - the variable counts only when the script sets it to a 'SETUP NN ...' text.
      if ((-not $okLine) -and ($bodyText -match '\$(\w+) FAILED')) {
        $tagName = $Matches[1]
        $okLine = ([IO.File]::ReadAllText($stepScript.FullName) -match ('\$' + $tagName + "\s*=.*'SETUP \d+"))
      }
      if (-not $okLine) { $exitBad += "$($stepScript.Name):$($catchNode.Extent.StartLineNumber)" }
    }
  }
  Check "every catch that exits with code 1 writes SETUP NN FAILED ($exitCount catch blocks$(if ($exitBad) { '; without: ' + ($exitBad -join ', ') }))" (($exitCount -gt 0) -and ($exitBad.Count -eq 0))

  # 12.12 (ADR-0065): step 29 (MariaDB) too; its runs - tools\setup_test\MariaDbStepTest.ps1.
  foreach ($stepNo in '14', '15', '28', '29') {
    $stepText = [IO.File]::ReadAllText((Get-ChildItem -LiteralPath $setupDir -Filter "${stepNo}_*.ps1" -File | Select-Object -First 1).FullName)
    $missing = @("SETUP $stepNo FINISHED", "SETUP $stepNo FAILED: ", "SETUP $stepNo UNDO FINISHED", "SETUP $stepNo UNDO FAILED: " | Where-Object { -not $stepText.Contains($_) })
    Check "step ${stepNo}: the four end lines FINISHED / FAILED / UNDO FINISHED / UNDO FAILED$(if ($missing) { '; missing: ' + ($missing -join ', ') })" ($missing.Count -eq 0)
  }
  $text14 = [IO.File]::ReadAllText((Join-Path $setupDir '14_craftlab_rates.ps1'))
  Check 'step 14: the old line "Done. Start the server" is kept (RulesKeepTest reads it)' ($text14.Contains('"Done. Start the server'))
  $text16 = [IO.File]::ReadAllText((Join-Path $setupDir '16_rates.ps1'))
  Check 'step 16: the end lines SETUP 16 FINISHED / SETUP 16 FAILED: (no undo)' ($text16.Contains('SETUP 16 FINISHED') -and $text16.Contains('SETUP 16 FAILED: ') -and (-not $text16.Contains('SETUP 16 UNDO')))

  $tree01 = Get-Tree (Join-Path $setupDir '01_setup.ps1')
  $antCall = $tree01.Find({ param($node) ($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -and ($node.Value -eq 'ant -f build.xml') }, $true)
  $finished01 = $tree01.Find({ param($node) (($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst])) -and $node.Value.Contains('SETUP 01 FINISHED') }, $true)
  $ifs01 = @($tree01.FindAll({ param($node) $node -is [System.Management.Automation.Language.IfStatementAst] }, $true) | Where-Object { $antCall -and $finished01 -and ($_.Extent.StartOffset -gt $antCall.Extent.EndOffset) -and ($_.Extent.EndOffset -lt $finished01.Extent.StartOffset) })
  $rcCheck = @($ifs01 | Where-Object { ($_.Clauses[0].Item1.Extent.Text -eq '$rc -ne 0') -and $_.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) })
  $zipCheck = @($ifs01 | Where-Object { ($_.Clauses[0].Item1.Extent.Text -match 'Test-Path') -and $_.Clauses[0].Item2.Find({ param($node) $node -is [System.Management.Automation.Language.ThrowStatementAst] }, $true) })
  $zipName = $tree01.Find({ param($node) ($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -and ($node.Value -eq 'build\L2J_Mobius_CT_0_Interlude.zip') -and $antCall -and ($node.Extent.StartOffset -gt $antCall.Extent.EndOffset) }, $true)
  Check 'step 01: after "ant -f build.xml" and before FINISHED - if ($rc -ne 0) { throw }' ($rcCheck.Count -eq 1)
  Check 'step 01: after the build - build\L2J_Mobius_CT_0_Interlude.zip is there (Test-Path, else throw), as in step 09' (($zipCheck.Count -eq 1) -and [bool]$zipName)
  # 12.12 (ADR-0064): step 01 runs step 28 as its own powershell.exe, alone in its pipeline (no pipe, no capture: the installer's children
  # must not hold step 01), only when no other problem was found; runs of it - tools\setup_test\GitStepTest.ps1.
  $own28 = {
    param($tree)
    $call = @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'powershell.exe') -and $node.Extent.Text.Contains('-File $step28') }, $true))
    if ($call.Count -ne 1) { return $false }
    $pipe = $call[0].Parent
    $alone = ($pipe -is [System.Management.Automation.Language.PipelineAst]) -and ($pipe.PipelineElements.Count -eq 1) -and ($pipe.Parent -is [System.Management.Automation.Language.NamedBlockAst] -or $pipe.Parent -is [System.Management.Automation.Language.StatementBlockAst])
    $guard = $call[0].Parent
    while ($guard -and (-not ($guard -is [System.Management.Automation.Language.IfStatementAst]))) { $guard = $guard.Parent }
    return ($alone -and $guard -and $guard.Clauses[0].Item1.Extent.Text.Contains('$problems.Count -eq 0'))
  }
  Check 'step 01: step 28 runs as its own powershell.exe, alone in its pipeline, only with no other problem (parsed)' (& $own28 $tree01)
  $text01 = [IO.File]::ReadAllText((Join-Path $setupDir '01_setup.ps1'))
  $piped01 = $text01.Replace('& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $step28', '& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $step28 | Out-Host')
  Check 'step 01 caught: the run of step 28 piped' (($piped01 -ne $text01) -and (-not (& $own28 ([System.Management.Automation.Language.Parser]::ParseInput($piped01, [ref]$null, [ref]$null)))))
  $anyway01 = $text01.Replace(' -and ($problems.Count -eq 0) -and (Test-Path -LiteralPath $step28', ' -and (Test-Path -LiteralPath $step28')
  Check 'step 01 caught: step 28 run with other problems too' (($anyway01 -ne $text01) -and (-not (& $own28 ([System.Management.Automation.Language.Parser]::ParseInput($anyway01, [ref]$null, [ref]$null)))))

  "== The .bat files of the steps: FAILED by the exit code (parsed)"
  $batCount = 0
  foreach ($batFile in @(Get-ChildItem -LiteralPath $setupDir -Filter '*.bat' -File | Sort-Object Name)) {
    $raw = [IO.File]::ReadAllText($batFile.FullName)
    $rows = @($raw -split "`r`n")
    $calls = @(for ($i = 0; $i -lt $rows.Count; $i++) { if ($rows[$i] -match '^\s*powershell .*-File "%~dp0((\d\d)[a-z]?_[A-Za-z0-9_]+)\.ps1"') { if ($Matches[2] -ne '00') { @{ Row = $i; Step = $Matches[1] } } } })
    if ($calls.Count -eq 0) { continue }
    $batCount++
    $batName = $batFile.Name
    Check "${batName}: ASCII only, CRLF line ends only" ((-not ([IO.File]::ReadAllBytes($batFile.FullName) | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($raw -replace "`r`n", '') -notmatch "[`r`n]"))
    $blocks = Get-BatBlocks $rows
    foreach ($call in $calls) {
      $stepPs1 = Join-Path $setupDir "$($call.Step).ps1"
      $logName = $null
      $logMatch = [regex]::Match([IO.File]::ReadAllText($stepPs1), "\`$LogFile\s*=\s*Join-Path \`$PSScriptRoot 'logs\\([^']+)'")
      if ($logMatch.Success) { $logName = $logMatch.Groups[1].Value }
      elseif ($rows[$call.Row] -match '> "logs\\([^"]+)"') { $logName = $Matches[1] }
      $next = $call.Row + 1
      while (($next -lt $rows.Count) -and ($rows[$next].Trim() -eq '')) { $next++ }
      Check "${batName}: right after $($call.Step).ps1 - if errorlevel 1 (" (($next -lt $rows.Count) -and ($rows[$next].Trim() -eq 'if errorlevel 1 ('))
      $failRows = @(for ($i = $call.Row + 1; $i -lt $rows.Count; $i++) { if (($rows[$i] -match '^\s*echo .*FAILED') -and ($blocks[$i] -eq 'errorlevel')) { $rows[$i].Trim() } })
      $failWhere = if ($logName) { "setup\logs\$logName" } else { 'above in this window' }
      Check "${batName}: FAILED inside if errorlevel 1, the reason - $failWhere" (($failRows.Count -ge 1) -and (@($failRows | Where-Object { $_.Contains($failWhere) }).Count -ge 1))
      $loose = @(for ($i = $call.Row + 1; $i -lt $rows.Count; $i++) { if (($rows[$i] -match '^\s*echo .*FINISHED') -and ($blocks[$i] -ne 'else-errorlevel')) { $i + 1 } })
      $okRows = @(for ($i = $call.Row + 1; $i -lt $rows.Count; $i++) { if (($rows[$i] -match '^\s*echo .*FINISHED') -and ($blocks[$i] -eq 'else-errorlevel')) { $i } })
      Check "${batName}: FINISHED only in the else of if errorlevel 1, never unconditionally$(if ($loose) { '; line ' + ($loose -join ', ') })" (($loose.Count -eq 0) -and ($okRows.Count -ge 1))
    }
    $parenEcho = @(for ($i = 0; $i -lt $rows.Count; $i++) { if (($blocks[$i] -ne '') -and ($rows[$i] -match '^\s*echo[ .](.*)$') -and ($Matches[1] -match '[()]|%~dp0')) { $i + 1 } })
    Check "${batName}: no ( ) and no %~dp0 in echo inside a ( ... ) block$(if ($parenEcho) { '; line ' + ($parenEcho -join ', ') })" ($parenEcho.Count -eq 0)
  }
  Check "the .bat files that start a step: $batCount (00_wizard.bat and 00_check.bat start no numbered step)" ($batCount -gt 0)

  "== Step 06 on a temporary project (a copy of the step)"
  $geoRoot = Join-Path $Work 'geo'
  $geoStep = New-StepCopy $geoRoot '06_geodata.ps1'
  $geoSrc = Join-Path $geoRoot 'geodata_src'
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  Check "06, no geodata_src: exit code 1, SETUP 06 FAILED (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 06 FAILED: *'))
  [IO.File]::WriteAllBytes((Join-Path $geoSrc '20_20.l2d'), [byte[]](1, 2, 3))
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  Check "06, only .l2d: exit code 1, SETUP 06 FAILED, the reason names 06b (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 06 FAILED: *') -and $run.End.Contains('06b_convert_l2d.bat'))
  Remove-Item -LiteralPath (Join-Path $geoSrc '20_20.l2d') -Force
  [IO.File]::WriteAllBytes((Join-Path $geoSrc '20_20_conv.dat'), [byte[]](1, 2, 3))
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  Check "06, only L2OFF _conv.dat: exit code 1, SETUP 06 FAILED, no 06b advice (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 06 FAILED: *') -and (-not $run.End.Contains('06b')))
  Check '06: the old text "a converter will be prepared" is gone' (-not $run.Text.Contains('converter will be prepared'))
  [IO.File]::WriteAllBytes((Join-Path $geoSrc '20_20.l2j'), [byte[]](7, 8, 9))
  $run = Invoke-StepCopy $geoStep (Join-Path $geoRoot 'setup\logs\06_geodata.log')
  $geoDst = Join-Path $geoRoot 'server\game\data\geodata\20_20.l2j'
  Check "06, one .l2j in the region range: exit code 0, SETUP 06 FINISHED, the file copied (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 06 FINISHED*') -and (Test-Path -LiteralPath $geoDst) -and (Same ([IO.File]::ReadAllBytes($geoDst)) ([byte[]](7, 8, 9))))

  "== Step 12 on a temporary project (a copy of the step, a stand-in l2db_import.py)"
  # 10.12: the Python the step copy finds (setup\27_python_find.ps1 - the path of the exe, no split on a space). The copy gets that
  # file and a stand-in 27_python.ps1 (never the real one: it would install Python) that only says it ran and exits 1.
  . (Join-Path $Root 'setup\27_python_find.ps1')
  $pyFound = Find-L2Python -MinMinor 0
  if (-not $pyFound) {
    "  SKIPPED (no Python 3) - step 12 is not checked on a temporary project"
  } else {
    "  Python $($pyFound.Version) ($($pyFound.Source)): $($pyFound.Exe)"
    $dbRoot = Join-Path $Work 'l2db'
    $dbStep = New-StepCopy $dbRoot '12_l2db_import.ps1'
    Copy-Item -LiteralPath (Join-Path $Root 'setup\27_python_find.ps1') -Destination (Join-Path $dbRoot 'setup\27_python_find.ps1') -Force
    [IO.File]::WriteAllText((Join-Path $dbRoot 'setup\27_python.ps1'), "# A stand-in of step 27 (SetupFilesTest): the copy of step 12 found a Python 3, this must not run.`r`n'stand-in 27_python.ps1 ran'`r`nexit 1`r`n", $ascii)
    $dbTools = Join-Path $dbRoot 'kb\tools'
    $dbServerKb = Join-Path $dbRoot 'server\game\data\aibots\kb'
    New-Item -ItemType Directory -Force -Path $dbTools, $dbServerKb | Out-Null
    foreach ($pyCase in @(@{ Code = 1; Want = 'FAILED' }, @{ Code = 0; Want = 'FINISHED' })) {
      $stand = "import argparse, os, sys`nap = argparse.ArgumentParser()`nap.add_argument('--kb')`nap.add_argument('--delay')`nargs = ap.parse_args()`nwith open(os.path.join(args.kb, 'l2db_quests.json'), 'w') as out:`n    out.write('{""exit"": $($pyCase.Code)}')`nprint('stand-in: exit $($pyCase.Code)')`nsys.exit($($pyCase.Code))`n"
      [IO.File]::WriteAllText((Join-Path $dbTools 'l2db_import.py'), $stand, $ascii)
      Remove-Item -LiteralPath (Join-Path $dbServerKb 'l2db_quests.json') -Force -ErrorAction SilentlyContinue
      $run = Invoke-StepCopy $dbStep (Join-Path $dbRoot 'setup\logs\12_l2db_import.log')
      $copiedJson = Join-Path $dbServerKb 'l2db_quests.json'
      $jsonOk = (Test-Path -LiteralPath $copiedJson) -and ([IO.File]::ReadAllText($copiedJson) -eq ('{"exit": ' + $pyCase.Code + '}'))
      if ($pyCase.Code -eq 1) {
        Check "12, the import exits 1: exit code 1, SETUP 12 FAILED ... run this step again, the json copied anyway (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 12 FAILED: *') -and $run.End.Contains('run this step again') -and $jsonOk)
      } else {
        Check "12, the import exits 0: exit code 0, SETUP 12 FINISHED, the json copied (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 12 FINISHED*') -and $jsonOk)
        Check "12: the Python of the copy is the one found here ($($pyFound.Exe)), step 27 not started" ($run.Text.Contains("): $($pyFound.Exe)") -and (-not $run.Text.Contains('running step 27')))
      }
    }
    # Review 02.12: the import breaks before writing - the json of an earlier run stays in kb\ and must not go to the server.
    $oldJson = Join-Path $dbRoot 'kb\l2db_quests.json'
    [IO.File]::WriteAllText($oldJson, '{"old": 1}', $ascii)
    (Get-Item -LiteralPath $oldJson).LastWriteTime = (Get-Date).AddHours(-1)
    $broken = "import sys`nprint('stand-in: broke before writing')`nsys.exit(2)`n"
    [IO.File]::WriteAllText((Join-Path $dbTools 'l2db_import.py'), $broken, $ascii)
    Remove-Item -LiteralPath (Join-Path $dbServerKb 'l2db_quests.json') -Force -ErrorAction SilentlyContinue
    $run = Invoke-StepCopy $dbStep (Join-Path $dbRoot 'setup\logs\12_l2db_import.log')
    $oldCopied = Test-Path -LiteralPath (Join-Path $dbServerKb 'l2db_quests.json')
    Check "12, the import breaks before writing: exit code 1, SETUP 12 FAILED with the code, the old json not copied (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 12 FAILED: *code 2*') -and (-not $oldCopied))
  }
} finally {
  # 05.12: the fake clients built by this harness that are still running (a spoiled run leaves its hung one) - only exe files of $Work.
  foreach ($leftClient in @(Get-FakeClientProcs $Work)) { try { $leftClient.Kill(); [void]$leftClient.WaitForExit(3000) } catch { } }
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
