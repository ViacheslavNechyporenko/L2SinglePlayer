# Checks the rates of Core 07.12b (user quiz 07.12: "x3 solo and x5 in a party are exactly 3 and 5, not 3 x 5; the pet the same; by
# default the party and the pet = the main rate"). In the core RatePartyXp / RatePartySp (a party of 2+) and PetXpRate (the owner's share
# that already has RateXp) multiply ON TOP of RateXp / RateSp.
#  - setup\16_rates.ps1: the functions of the total rates (ConvertTo-L2RateNumber, Format-L2Rate, Get-L2RateBase, Get-L2RateShown,
#    Get-L2RateStored) taken from the script by parsing (the body as a script block) and run on numbers: 25 over 25, solo 3 and party 5,
#    the pet = solo, Enter after the base 25 -> 3, a base of 0 / not a number / missing refused, a comma, the culture ru-RU, zero; the
#    three total items of the list with their base keys; review 07.12b - Get-L2TotalItem: a base of 0 (the ini or typed in the run) shows
#    the item as "0 (main rate 0)" and skips it, a base 0 -> 5 typed in the run gives the total over 5, not a number / missing - the error;
#  - setup\10_server_rules.ps1 (parsed): RatePartyXp / RatePartySp / PetXpRate '1' in $rates and the project's earlier 25 / 25 / 10 in
#    $rulesWas, the rates loop passes -Was; the buffs list (the summoners' 4699 / 4700 / 4702 / 4703, the earlier list in $rulesWas);
#    the profession prices half (and the earlier ones in $rulesWas).
# ADR-0083 (owner quiz 19.12, "parity with experience"): Get-L2ParityRates stands in steps 10 and 16 - the two texts are equal, both run
#    on numbers (25 -> drop 5 x 5, spoil 1 x 25; 10 -> 3.3333 x 3 and 1 x 10; a rate that is not whole; below 1; zero / not a number -
#    nothing; chance x amount = the rate and a whole amount for the rates 1..100; ru-RU); step 10: the four keys of $rates are the parity
#    with its RateXp, the earlier 3 / 2 / 3 / 2 in $rulesWas, the loop writes the parity of the server's RateXp; step 16: the question.
# Every check also runs a spoiled copy (of the script or of its text) - it must be caught. Nothing depends on the line ends of the
# checkout (texts are brought to CRLF). The steps are not started; the real server is not touched.
# Exit code: 0 all checks passed, 1 a check failed.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\RatesTest.ps1
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Step16 = Join-Path $Root 'setup\16_rates.ps1'
$Step10 = Join-Path $Root 'setup\10_server_rules.ps1'
$Work = Join-Path $env:TEMP ("l2ratestest_" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $Work | Out-Null
$Utf8Bom = New-Object Text.UTF8Encoding($true)
$script:Checks = 0
$script:Failed = 0
function Check { param($title, [bool]$ok) $script:Checks++; if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" } }
function Get-Tree { param($scriptFile) $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseFile($scriptFile, [ref]$tokens, [ref]$errs); if ($errs.Count -gt 0) { throw "$scriptFile does not parse: $($errs[0].Message)" }; return $ast }
function Get-TextTree { param($scriptText) $errs = $null; $tokens = $null; $ast = [System.Management.Automation.Language.Parser]::ParseInput($scriptText, [ref]$tokens, [ref]$errs); if ($errs.Count -gt 0) { return $null }; return $ast }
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
# The text of a file with CRLF line ends.
function Read-Crlf { param($file) return ([IO.File]::ReadAllText($file) -replace '\r?\n', "`r`n") }
# The words of the step's errors (Russian, written here by char codes - this harness is ASCII): "ne chislo" = not a number.
$NotNumber = -join [char[]](0x043D, 0x0435, 0x0020, 0x0447, 0x0438, 0x0441, 0x043B, 0x043E)
# Review 07.12b: the item over a base of 0 - "0 (osnovnoy reyt 0)" = "0 (main rate 0)".
$ZeroShown = '0 (' + (-join [char[]](0x043E, 0x0441, 0x043D, 0x043E, 0x0432, 0x043D, 0x043E, 0x0439, 0x0020, 0x0440, 0x0435, 0x0439, 0x0442)) + ' 0)'

# ---------------------------------------------------------------- step 16: the functions, real and spoiled
$RateFunctions = @('ConvertTo-L2RateNumber', 'Format-L2Rate', 'Get-L2RateBase', 'Get-L2RateShown', 'Get-L2RateStored', 'Get-L2TotalItem')
function Use-Real16 { foreach ($fn in $RateFunctions) { Set-Item "function:script:$fn" (Get-Body $Step16 $fn) } }
# A spoiled copy of step 16 for $action (every rate function from it); '(the spoil did not apply)' when $old is not in the text.
function Use-Spoiled16 {
  param($old, $new, $action)
  $spoiledText = Edit-Spoil (Read-Crlf $Step16) $old $new
  if ($null -eq $spoiledText) { return '(the spoil did not apply)' }
  $spoiledFile = Join-Path $Work 'spoiled_16_rates.ps1'
  [IO.File]::WriteAllText($spoiledFile, $spoiledText, $Utf8Bom)
  try {
    foreach ($fn in $RateFunctions) { Set-Item "function:script:$fn" (Get-Body $spoiledFile $fn) }
    return (& $action)
  } catch { return "threw: $($_.Exception.Message)" } finally { Use-Real16 }
}
# Runs $action with the culture ru-RU (a comma is its decimal separator) and puts the culture back.
function Invoke-InRussian {
  param($action)
  $thread = [Threading.Thread]::CurrentThread
  $before = $thread.CurrentCulture
  try { $thread.CurrentCulture = [Globalization.CultureInfo]::GetCultureInfo('ru-RU'); return (& $action) } finally { $thread.CurrentCulture = $before }
}
# The message of the error of $action; '' when it did not throw.
function Get-Thrown { param($action) try { $null = & $action; return '' } catch { return "$($_.Exception.Message)" } }

# The cases of the quiz: name -> a block that gives $true when the rate functions behave.
$RateCases = [ordered]@{
  'party 25 over RateXp 25: shown 25, the ini 1' = { ((Get-L2RateShown '1' '25' 'RatePartyXp' 'RateXp') -ceq '25') -and ((Get-L2RateStored '25' '25' 'RatePartyXp' 'RateXp') -ceq '1') }
  'solo 3 and party 5: the ini 1.6667' = { (Get-L2RateStored '5' '3' 'RatePartyXp' 'RateXp') -ceq '1.6667' }
  'the pet = solo 3: the ini 1' = { (Get-L2RateStored '3' '3' 'PetXpRate' 'RateXp') -ceq '1' }
  'Enter after the base 25 -> 3: the total stays 25, the ini 8.3333' = { $kept = Get-L2RateShown '1' '25' 'RatePartyXp' 'RateXp'; ($kept -ceq '25') -and ((Get-L2RateStored $kept '3' 'RatePartyXp' 'RateXp') -ceq '8.3333') }
  'a base of 0 refused (stored and shown), the error names the key' = { $one = Get-Thrown { Get-L2RateStored '5' '0' 'RatePartyXp' 'RateXp' }; $two = Get-Thrown { Get-L2RateShown '1' '0' 'RatePartyXp' 'RateXp' }; $one.Contains('RateXp') -and $two.Contains('RateXp') }
  'a base that is not a number refused: "not a number", the key and the value' = { $msg = Get-Thrown { Get-L2RateStored '5' 'abc' 'RatePartySp' 'RateSp' }; $msg.Contains($NotNumber) -and $msg.Contains('RateSp') -and $msg.Contains('abc') }
  'a missing base refused, the error names the key' = { $msg = Get-Thrown { Get-L2RateStored '5' '' 'PetXpRate' 'RateXp' }; $msg.Contains('RateXp') }
  'a total that is not a number refused' = { $msg = Get-Thrown { Get-L2RateStored 'x5' '25' 'RatePartyXp' 'RateXp' }; $msg.Contains($NotNumber) -and $msg.Contains('x5') }
  'a comma = a point (total 5,0 over 3; base 2,5)' = { ((Get-L2RateStored '5,0' '3' 'RatePartyXp' 'RateXp') -ceq '1.6667') -and ((Get-L2RateStored '5' '2,5' 'RatePartyXp' 'RateXp') -ceq '2') -and ((ConvertTo-L2RateNumber '1,5') -eq 1.5) }
  'ru-RU: written with a point - "1.6667", not "1,6667"' = { Invoke-InRussian { ((Get-L2RateStored '5' '3' 'RatePartyXp' 'RateXp') -ceq '1.6667') -and ((Format-L2Rate 0.5) -ceq '0.5') } }
  'ru-RU: a point is read as a point (1.5, not 15)' = { Invoke-InRussian { ((ConvertTo-L2RateNumber '1.5') -eq 1.5) -and ((Get-L2RateShown '1.5' '2' 'PetXpRate' 'RateXp') -ceq '3') } }
  'no trailing zeros, at most 4 decimals ("1", "1.5", "8.3333")' = { ((Format-L2Rate 1.0) -ceq '1') -and ((Format-L2Rate 1.5) -ceq '1.5') -and ((Format-L2Rate 8.333333333) -ceq '8.3333') -and ((Format-L2Rate 25) -ceq '25') }
  'zero is legal: a party total 0 -> the ini 0, shown 0' = { ((Get-L2RateStored '0' '25' 'RatePartyXp' 'RateXp') -ceq '0') -and ((Get-L2RateShown '0' '25' 'RatePartyXp' 'RateXp') -ceq '0') }
  # Review 07.12b: a base of 0 is legal - the item is shown and skipped, nothing thrown.
  'base 0 in the ini: the item shown "0 (main rate 0)" and skipped, no error' = { $it = Get-L2TotalItem '1' '0' '' 'RatePartyXp' 'RateXp'; $it.Skip -and ($it.Shown -ceq $ZeroShown) }
  'base 0.0 in the ini: skipped too' = { (Get-L2TotalItem '1.5' '0.0' '' 'PetXpRate' 'RateXp').Skip }
  'base 25 typed 0 in this run: skipped (the multiplier stays)' = { $it = Get-L2TotalItem '1' '25' '0' 'RatePartySp' 'RateSp'; $it.Skip -and ($it.Shown -ceq $ZeroShown) }
  'base 0 typed 5 in this run: asked, the total over 5 (the ini 2 -> 10)' = { $it = Get-L2TotalItem '2' '0' '5' 'RatePartyXp' 'RateXp'; (-not $it.Skip) -and ($it.Shown -ceq '10') -and ((Get-L2RateStored $it.Shown '5' 'RatePartyXp' 'RateXp') -ceq '2') }
  'base 25 typed 3 in this run: the total still over 25 (Enter keeps it)' = { $it = Get-L2TotalItem '1' '25' '3' 'RatePartyXp' 'RateXp'; (-not $it.Skip) -and ($it.Shown -ceq '25') }
  'base not a number in the ini: still the clear error' = { $msg = Get-Thrown { Get-L2TotalItem '1' 'abc' '' 'RatePartySp' 'RateSp' }; $msg.Contains($NotNumber) -and $msg.Contains('RateSp') }
  'base missing in the ini: still the clear error' = { $msg = Get-Thrown { Get-L2TotalItem '1' '' '' 'PetXpRate' 'RateXp' }; $msg.Contains('RateXp') }
}
# The names of the cases that fail (a throw counts as a failure).
function Test-RateCases {
  param([string[]]$only = @())
  $wrong = @()
  foreach ($caseName in @($RateCases.Keys)) {
    if ($only.Count -and ($only -notcontains $caseName)) { continue }
    $ok = $false
    try { $ok = [bool](& $RateCases[$caseName]) } catch { $ok = $false }
    if (-not $ok) { $wrong += $caseName }
  }
  return $wrong
}
# A spoil is caught: it applied and the case fails.
function Test-Caught { param($outcome, $caseName) return (($outcome -ne '(the spoil did not apply)') -and (@($outcome) -contains $caseName)) }

# ---------------------------------------------------------------- step 10: facts of the text (parsed)
function Get-Table {
  param($tree, $tableName)
  $asg = $tree.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.Left.VariablePath.UserPath -eq $tableName) }, $true)
  $found = @{}
  if (-not $asg) { return $found }
  $table = $asg.Right.Find({ param($node) $node -is [System.Management.Automation.Language.HashtableAst] }, $true)
  if (-not $table) { return $found }
  foreach ($pair in $table.KeyValuePairs) {
    $valueNode = $pair.Item2.Find({ param($node) $node -is [System.Management.Automation.Language.StringConstantExpressionAst] }, $true)
    if ($valueNode) { $found[$pair.Item1.Value] = $valueNode.Value }
  }
  return $found
}
# $rulesWas['Key'] = @('old', ...) -> Key -> the old values (every assignment of the key).
function Get-WasTable {
  param($tree)
  $found = @{}
  foreach ($asg in @($tree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.IndexExpressionAst]) -and ($node.Left.Target.Extent.Text -eq '$rulesWas') }, $true))) {
    if ($asg.Left.Index -isnot [System.Management.Automation.Language.StringConstantExpressionAst]) { continue }
    $found[$asg.Left.Index.Value] = @($asg.Right.FindAll({ param($node) $node -is [System.Management.Automation.Language.StringConstantExpressionAst] }, $true) | ForEach-Object { $_.Value })
  }
  return $found
}
function Get-Durations {
  param($tree)
  $asg = $tree.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.Left.VariablePath.UserPath -eq 'durations') }, $true)
  if ((-not $asg) -or ($asg.Right.Expression -isnot [System.Management.Automation.Language.StringConstantExpressionAst])) { return $null }
  return $asg.Right.Expression.Value
}
function Test-RatesTable {
  param($stepText)
  $tree = Get-TextTree $stepText
  if (-not $tree) { return $false }
  $rates = Get-Table $tree 'rates'
  return (($rates['RatePartyXp'] -ceq '1') -and ($rates['RatePartySp'] -ceq '1') -and ($rates['PetXpRate'] -ceq '1') -and ($rates['RateXp'] -ceq '25') -and ($rates['RateSp'] -ceq '25'))
}
function Test-RatesWas {
  param($stepText)
  $tree = Get-TextTree $stepText
  if (-not $tree) { return $false }
  $was = Get-WasTable $tree
  return ((@($was['RatePartyXp']) -contains '25') -and (@($was['RatePartySp']) -contains '25') -and (@($was['PetXpRate']) -contains '10'))
}
function Test-RatesLoop {
  param($stepText)
  return (($stepText -match "foreach \(\`$k in \`$rates\.Keys\) \{\r\n\s+\`$ruleValue = \`$rates\[\`$k\]\r\n") -and ($stepText -match "\r\n\s+\`$ruleResult = Set-L2Rule 'game\\config\\Rates\.ini' \`$k \`$ruleValue -Must -Was \`$rulesWas\[\`$k\]"))
}
# ---------------------------------------------------------------- ADR-0083: the parity with experience
$ParityKeys = @('DeathDropChanceMultiplier', 'DeathDropAmountMultiplier', 'SpoilDropChanceMultiplier', 'SpoilDropAmountMultiplier')
# The four values of a parity table as "a / b / c / d"; 'null' - no table.
function Join-Parity {
  param($parityTable)
  if ($null -eq $parityTable) { return 'null' }
  return (@($ParityKeys | ForEach-Object { [string]$parityTable[$_] }) -join ' / ')
}
function Get-InvNumber { param($numberText) return [double]::Parse([string]$numberText, [Globalization.CultureInfo]::InvariantCulture) }
# The cases: name -> a block that takes the function (a script block) and gives $true when it behaves.
$ParityCases = [ordered]@{
  'RateXp 25: drop 5 x 5, spoil 1 x 25' = { param($parityFn) (Join-Parity (& $parityFn '25')) -ceq '5 / 5 / 1 / 25' }
  'RateXp 10: drop 3.3333 x 3, spoil 1 x 10' = { param($parityFn) (Join-Parity (& $parityFn '10')) -ceq '3.3333 / 3 / 1 / 10' }
  'RateXp 1 (retail): 1 / 1 / 1 / 1' = { param($parityFn) (Join-Parity (& $parityFn '1')) -ceq '1 / 1 / 1 / 1' }
  'RateXp 3: drop 1.5 x 2, spoil 1 x 3' = { param($parityFn) (Join-Parity (& $parityFn '3')) -ceq '1.5 / 2 / 1 / 3' }
  'RateXp 100: drop 10 x 10, spoil 1 x 100' = { param($parityFn) (Join-Parity (& $parityFn '100')) -ceq '10 / 10 / 1 / 100' }
  'RateXp 2.7 (not whole): drop 1.35 x 2, spoil 1.35 x 2 - the amounts are whole' = { param($parityFn) (Join-Parity (& $parityFn '2.7')) -ceq '1.35 / 2 / 1.35 / 2' }
  'RateXp 0.5 (below 1): the amounts stay 1, the chances 0.5' = { param($parityFn) (Join-Parity (& $parityFn '0.5')) -ceq '0.5 / 1 / 0.5 / 1' }
  'a comma = a point (10,0 as 10)' = { param($parityFn) (Join-Parity (& $parityFn ' 10,0 ')) -ceq '3.3333 / 3 / 1 / 10' }
  'zero, a text, nothing, a negative: no parity ($null)' = { param($parityFn) ($null -eq (& $parityFn '0')) -and ($null -eq (& $parityFn 'abc')) -and ($null -eq (& $parityFn '')) -and ($null -eq (& $parityFn '-5')) }
  'ru-RU: written with a point (3.3333, not 3,3333)' = { param($parityFn) Invoke-InRussian { ((Join-Parity (& $parityFn '10')) -ceq '3.3333 / 3 / 1 / 10') -and ((Join-Parity (& $parityFn '2,7')) -ceq '1.35 / 2 / 1.35 / 2') } }
  'rates 1..100: chance x amount = the rate (to 0.001), whole amounts of 1 or more, the spoil chance 1' = {
    param($parityFn)
    $bad = 0
    foreach ($wholeRate in 1..100) {
      $got = & $parityFn ([string]$wholeRate)
      if ($null -eq $got) { $bad++; continue }
      $dropChance = Get-InvNumber $got['DeathDropChanceMultiplier']; $dropCount = Get-InvNumber $got['DeathDropAmountMultiplier']
      $spoilCount = Get-InvNumber $got['SpoilDropAmountMultiplier']
      if ([Math]::Abs($dropChance * $dropCount - $wholeRate) -gt 0.001) { $bad++ }
      if (($dropCount -lt 1) -or ($dropCount -ne [Math]::Floor($dropCount))) { $bad++ }
      if (($got['SpoilDropChanceMultiplier'] -cne '1') -or ($spoilCount -ne $wholeRate)) { $bad++ }
    }
    $bad -eq 0
  }
  'the four keys, in the order of Rates.ini' = { param($parityFn) (@((& $parityFn '25').Keys) -join ',') -ceq ($ParityKeys -join ',') }
}
# The names of the parity cases that fail for the function of $scriptFile (a throw counts as a failure).
function Test-ParityCases {
  param($scriptFile, [string[]]$only = @())
  $wrong = @()
  $parityBody = $null
  try { $parityBody = Get-Body $scriptFile 'Get-L2ParityRates' } catch { return @($ParityCases.Keys) }
  foreach ($caseName in @($ParityCases.Keys)) {
    if ($only.Count -and ($only -notcontains $caseName)) { continue }
    $ok = $false
    try { $ok = [bool](& $ParityCases[$caseName] $parityBody) } catch { $ok = $false }
    if (-not $ok) { $wrong += $caseName }
  }
  return $wrong
}
# A spoiled copy of $scriptFile: the names of the parity cases it fails; '(the spoil did not apply)' when $old is not in the text.
function Test-ParitySpoiled {
  param($scriptFile, $old, $new, [string[]]$only = @())
  $spoiledText = Edit-Spoil (Read-Crlf $scriptFile) $old $new
  if ($null -eq $spoiledText) { return '(the spoil did not apply)' }
  $spoiledFile = Join-Path $Work ('spoiled_parity_' + [IO.Path]::GetFileName($scriptFile))
  [IO.File]::WriteAllText($spoiledFile, $spoiledText, $Utf8Bom)
  return @(Test-ParityCases $spoiledFile $only)
}
# The text of the function in a script, CRLF; '' - no function.
function Get-ParityText {
  param($scriptFile)
  $fn = (Get-Tree $scriptFile).FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Get-L2ParityRates') }, $true) | Select-Object -First 1
  if (-not $fn) { return '' }
  return ($fn.Extent.Text -replace '\r?\n', "`r`n")
}
# Step 10: the four keys of $rates are the parity with the RateXp of the same table; the project's earlier 3 / 2 / 3 / 2 are in $rulesWas.
function Test-ParityTable {
  param($stepText)
  $tree = Get-TextTree $stepText
  if (-not $tree) { return $false }
  $rates = Get-Table $tree 'rates'
  $was = Get-WasTable $tree
  $want = & (Get-Body $Step10 'Get-L2ParityRates') $rates['RateXp']
  if ($null -eq $want) { return $false }
  foreach ($parityKey in $ParityKeys) { if ($rates[$parityKey] -cne $want[$parityKey]) { return $false } }
  return ((@($was['DeathDropChanceMultiplier']) -contains '3') -and (@($was['DeathDropAmountMultiplier']) -contains '2') -and (@($was['SpoilDropChanceMultiplier']) -contains '3') -and (@($was['SpoilDropAmountMultiplier']) -contains '2'))
}
# Step 10: the loop takes the parity of the server's own RateXp for the four keys and writes it to the server and to the lab backup.
function Test-ParityLoop {
  param($stepText)
  return (($stepText -match "\`$expNow = Get-L2IniValue \(Read-L2Text \`$srvRates\)\.Text 'RateXp'") -and ($stepText -match "\`$parityFound = Get-L2ParityRates \`$expNow") -and ($stepText -match "if \(\`$parityNow\.Contains\(\`$k\)\) \{ \`$ruleValue = \`$parityNow\[\`$k\] \}") -and ($stepText -match "\`$labNew = Set-L2IniValue \`$labText \`$k \`$ruleValue"))
}
# Step 16: the question stands before the four keys, counts from the RateXp typed in this run and its answer skips their questions.
function Test-ParityAsk {
  param($stepText)
  return (($stepText -match "if \(\(\`$g\.File -eq \`$Ini\) -and \(\`$key -eq 'DeathDropChanceMultiplier'\)\)") -and ($stepText -match "if \(\`$typed\.ContainsKey\('RateXp'\)\) \{ \`$expNow = \`$typed\['RateXp'\] \}") -and ($stepText -match "\`$parityOffer = Get-L2ParityRates \`$expNow") -and ($stepText -match "if \(\`$parityPicked\.ContainsKey\(\`$key\)\) \{"))
}
$SummonBuffs = @('4699,7200', '4700,7200', '4702,7200', '4703,7200')
function Test-Durations {
  param($stepText)
  $tree = Get-TextTree $stepText
  if (-not $tree) { return $false }
  $now = Get-Durations $tree
  if (-not $now) { return $false }
  $nowItems = @($now.Split(';'))
  $wasList = (Get-WasTable $tree)['SkillDurationList']
  if (($null -eq $wasList) -or (@($wasList).Count -ne 1)) { return $false }
  $wasItems = @(@($wasList)[0].Split(';'))
  $missing = @($SummonBuffs | Where-Object { $nowItems -notcontains $_ })
  $notInWas = @($SummonBuffs | Where-Object { $wasItems -notcontains $_ })
  $wellFormed = -not ($nowItems | Where-Object { $_ -notmatch '^\d+,7200$' })
  $unique = (@($nowItems | Sort-Object -Unique).Count -eq $nowItems.Count)
  $earlierKept = ((@($wasItems + $SummonBuffs) -join ';') -ceq $now)
  $shown = ($stepText -match "'SkillDurationList' \`$durations -Must -Show '$($nowItems.Count) buffs, songs and dances x 7200 s' -Was \`$rulesWas\['SkillDurationList'\]")
  return (($nowItems.Count -eq 129) -and ($wasItems.Count -eq 125) -and ($missing.Count -eq 0) -and ($notInWas.Count -eq 4) -and $wellFormed -and $unique -and $earlierKept -and $shown)
}
function Test-Fees {
  param($stepText)
  $tree = Get-TextTree $stepText
  if (-not $tree) { return $false }
  $fees = Get-Table $tree 'fees'
  $was = Get-WasTable $tree
  $newOk = ($fees['ProfessionFee1'] -ceq '50000') -and ($fees['ProfessionFee2'] -ceq '250000') -and ($fees['ProfessionFee3'] -ceq '500000000') -and ($fees['BotProfessionFee1'] -ceq '50000') -and ($fees['BotProfessionFee2'] -ceq '250000') -and ($fees['BotProfessionFee3'] -ceq '25000000')
  $oldOk = (@($was['ProfessionFee2']) -contains '500000') -and (@($was['ProfessionFee3']) -contains '1000000000') -and (@($was['BotProfessionFee2']) -contains '500000') -and (@($was['BotProfessionFee2']) -contains '100000') -and (@($was['BotProfessionFee3']) -contains '50000000') -and (@($was['BotProfessionFee3']) -contains '5000000')
  return ($newOk -and $oldOk)
}
# A spoil of a text is caught: it applied (the old text was there) and the test gives $false on the spoiled text.
function Test-TextSpoil {
  param($testName, $source, $old, $new)
  $spoiledText = Edit-Spoil $source $old $new
  if ($null -eq $spoiledText) { return $false }
  return (-not (& $testName $spoiledText))
}
# Step 16: the three total items of the SERVER list with their base keys.
function Test-TotalItems {
  param($stepText)
  return (($stepText -match "@\('RatePartyXp', '[^']+', 'RateXp'\)") -and ($stepText -match "@\('RatePartySp', '[^']+', 'RateSp'\)") -and ($stepText -match "@\('PetXpRate', '[^']+', 'RateXp'\)"))
}

try {
  "== the files"
  $tree16 = Get-Tree $Step16
  $fns16 = @($tree16.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true))
  $absent = @($RateFunctions | Where-Object { $fnName = $_; -not ($fns16 | Where-Object { $_.Name -eq $fnName }) })
  $noParam = @($fns16 | Where-Object { ($RateFunctions -contains $_.Name) -and ($_.Parameters -or (-not $_.Body.ParamBlock)) } | ForEach-Object { $_.Name })
  Check "16: the $($RateFunctions.Count) rate functions are there, each with param()$(if ($absent -or $noParam) { ': ' + (($absent + $noParam) -join ', ') })" (($absent.Count -eq 0) -and ($noParam.Count -eq 0))
  Check 'this harness is ASCII only' (-not ([IO.File]::ReadAllBytes($PSCommandPath) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  Use-Real16

  "== step 16: the total rates"
  foreach ($caseName in @($RateCases.Keys)) { Check $caseName (@(Test-RateCases @($caseName)).Count -eq 0) }
  $spoils16 = @(
    @('party 25 over RateXp 25: shown 25, the ini 1', 'shown = ini / base', '($storedNum * (Get-L2RateBase', '($storedNum / (Get-L2RateBase'),
    @('solo 3 and party 5: the ini 1.6667', 'stored = total x base (3 x 5)', '($totalNum / (Get-L2RateBase', '($totalNum * (Get-L2RateBase'),
    @('the pet = solo 3: the ini 1', 'stored = the total itself', '($totalNum / (Get-L2RateBase $baseText $baseName))', '($totalNum + 0 * (Get-L2RateBase $baseText $baseName))'),
    @('Enter after the base 25 -> 3: the total stays 25, the ini 8.3333', 'rounded to whole numbers', '[Math]::Round($rateValue, 4,', '[Math]::Round($rateValue, 0,'),
    @('a base of 0 refused (stored and shown), the error names the key', 'a base of 0 let through', 'if ($baseNum -le 0)', 'if ($baseNum -lt 0)'),
    @('a base that is not a number refused: "not a number", the key and the value', 'no "not a number" check of the base', 'if ($null -eq $baseNum) { throw', 'if ($false) { throw'),
    @('a missing base refused, the error names the key', 'a missing base taken as 1', "if (`"`$baseText`".Trim() -eq '') { throw", "if (`"`$baseText`".Trim() -eq '') { return 1; throw"),
    @('a total that is not a number refused', 'no check of the total', 'if ($null -eq $totalNum) { throw', 'if ($false) { throw'),
    @('a comma = a point (total 5,0 over 3; base 2,5)', 'a comma not turned into a point', "`"`$rateText`".Trim().Replace(',', '.')", "`"`$rateText`".Trim().Replace(';', '.')"),
    @('ru-RU: written with a point - "1.6667", not "1,6667"', 'written in the culture of the PC', "ToString('0.####', [Globalization.CultureInfo]::InvariantCulture)", "ToString('0.####', [Globalization.CultureInfo]::CurrentCulture)"),
    @('ru-RU: a point is read as a point (1.5, not 15)', 'read in the culture of the PC', '[Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture', '[Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::CurrentCulture'),
    @('no trailing zeros, at most 4 decimals ("1", "1.5", "8.3333")', 'trailing zeros', "ToString('0.####',", "ToString('0.0000',"),
    @('zero is legal: a party total 0 -> the ini 0, shown 0', 'zero refused as not a number', "if (`$clean -notmatch '^[0-9]+(\.[0-9]+)?$')", "if (`$clean -notmatch '^[1-9][0-9]*(\.[0-9]+)?$')"),
    @('base 0 in the ini: the item shown "0 (main rate 0)" and skipped, no error', 'a base of 0 not skipped', 'if (($null -ne $baseNum) -and ($baseNum -eq 0)) { return', 'if ($false) { return'),
    @('base 0.0 in the ini: skipped too', 'only the text "0" skipped', 'if (($null -ne $baseNum) -and ($baseNum -eq 0)) { return', "if (`$baseNow -eq '0') { return"),
    @('base 25 typed 0 in this run: skipped (the multiplier stays)', 'the typed base not looked at', "if (`"`$baseTypedText`" -ne '') { `$baseNow = `$baseTypedText }", "if (`$false) { `$baseNow = `$baseTypedText }"),
    @('base 0 typed 5 in this run: asked, the total over 5 (the ini 2 -> 10)', 'the total over the ini 0, not the typed base', 'if (($null -ne $oldNum) -and ($oldNum -eq 0)) { $baseShow = $baseNow }', 'if ($false) { $baseShow = $baseNow }'),
    @('base 25 typed 3 in this run: the total still over 25 (Enter keeps it)', 'the total over the typed base always', '$baseShow = $baseOldText', '$baseShow = $baseNow'),
    @('base not a number in the ini: still the clear error', 'the ini base not looked at', '$baseShow = $baseOldText', "`$baseShow = '1'"),
    @('base missing in the ini: still the clear error', 'a missing base taken as 0 (skipped)', '$baseNow = $baseOldText', "`$baseNow = '0'")
  )
  foreach ($spoil in $spoils16) {
    $outcome = Use-Spoiled16 $spoil[2] $spoil[3] { @(Test-RateCases @($spoil[0])) }
    Check "spoil caught ($($spoil[1])) by: $($spoil[0])" (Test-Caught $outcome $spoil[0])
  }
  $text16 = Read-Crlf $Step16
  Check '16: the total items RatePartyXp / RatePartySp / PetXpRate with their base keys RateXp / RateSp' (Test-TotalItems $text16)
  Check 'spoil caught (PetXpRate not a total item)' (Test-TextSpoil 'Test-TotalItems' $text16 "@('PetXpRate', " "@('PetXpRate2', ")

  "== ADR-0083: the parity with experience (steps 10 and 16)"
  $parity16 = Get-ParityText $Step16
  $parity10 = Get-ParityText $Step10
  Check 'Get-L2ParityRates stands in step 16 and in step 10, the two texts are equal' (($parity16 -ne '') -and ($parity16 -ceq $parity10))
  foreach ($parityStep in @(@('16', $Step16), @('10', $Step10))) {
    foreach ($caseName in @($ParityCases.Keys)) { Check "step $($parityStep[0]): $caseName" (@(Test-ParityCases $parityStep[1] @($caseName)).Count -eq 0) }
  }
  $paritySpoils = @(
    @('RateXp 25: drop 5 x 5, spoil 1 x 25', 'the whole drop rate in the amount (no square root)', '[Math]::Sqrt($parityRate)', '$parityRate'),
    @('RateXp 10: drop 3.3333 x 3, spoil 1 x 10', 'the spoil amount as the drop one', '[Math]::Floor($parityRate)', '$dropAmount'),
    @('RateXp 2.7 (not whole): drop 1.35 x 2, spoil 1.35 x 2 - the amounts are whole', 'the spoil amount rounded up', '[Math]::Floor($parityRate)', '[Math]::Ceiling($parityRate)'),
    @('RateXp 0.5 (below 1): the amounts stay 1, the chances 0.5', 'an amount of 0 below 1', '$spoilAmount = [Math]::Max(1, ', '$spoilAmount = [Math]::Max(0, '),
    @('zero, a text, nothing, a negative: no parity ($null)', 'zero let through', 'if ($parityRate -le 0) { return $null }', 'if ($parityRate -lt 0) { return $null }'),
    @('a comma = a point (10,0 as 10)', 'a comma not turned into a point', "`"`$expRateText`".Trim().Replace(',', '.')", "`"`$expRateText`".Trim().Replace(';', '.')"),
    @('ru-RU: written with a point (3.3333, not 3,3333)', 'written in the culture of the PC', '$parityCulture = [Globalization.CultureInfo]::InvariantCulture', '$parityCulture = [Globalization.CultureInfo]::CurrentCulture'),
    @('rates 1..100: chance x amount = the rate (to 0.001), whole amounts of 1 or more, the spoil chance 1', 'the drop chance is the rate itself', '[Math]::Round($parityRate / $dropAmount, 4,', '[Math]::Round($parityRate, 4,'),
    @('the four keys, in the order of Rates.ini', 'a key under another name', "`$parityOut['SpoilDropAmountMultiplier'] =", "`$parityOut['SpoilAmountMultiplier'] =")
  )
  foreach ($parityStep in @(@('16', $Step16), @('10', $Step10))) {
    foreach ($spoil in $paritySpoils) {
      $outcome = Test-ParitySpoiled $parityStep[1] $spoil[2] $spoil[3] @($spoil[0])
      Check "step $($parityStep[0]): spoil caught ($($spoil[1])) by: $($spoil[0])" (Test-Caught $outcome $spoil[0])
    }
  }
  Check '16: the parity question before the four keys, from the RateXp typed in this run, its answer skips their questions' (Test-ParityAsk $text16)
  Check 'spoil caught (the RateXp typed in this run not looked at)' (Test-TextSpoil 'Test-ParityAsk' $text16 "if (`$typed.ContainsKey('RateXp')) { `$expNow = `$typed['RateXp'] }" '')
  Check 'spoil caught (the picked parity still asked key by key)' (Test-TextSpoil 'Test-ParityAsk' $text16 'if ($parityPicked.ContainsKey($key)) {' 'if ($false) {')

  "== step 10: the party / pet rates, the buffs, the profession prices"
  $text10 = Read-Crlf $Step10
  Check '10: parses without errors' ($null -ne (Get-TextTree $text10))
  Check '10: $rates - RatePartyXp / RatePartySp / PetXpRate 1, RateXp / RateSp 25' (Test-RatesTable $text10)
  Check 'spoil caught (RatePartyXp 25 again)' (Test-TextSpoil 'Test-RatesTable' $text10 "'RatePartyXp' = '1'" "'RatePartyXp' = '25'")
  Check 'spoil caught (PetXpRate 10 again)' (Test-TextSpoil 'Test-RatesTable' $text10 "'PetXpRate' = '1'" "'PetXpRate' = '10'")
  Check '10: $rulesWas - the earlier RatePartyXp 25, RatePartySp 25, PetXpRate 10' (Test-RatesWas $text10)
  Check 'spoil caught (the earlier PetXpRate not 10)' (Test-TextSpoil 'Test-RatesWas' $text10 "`$rulesWas['PetXpRate'] = @('10')" "`$rulesWas['PetXpRate'] = @('1')")
  Check 'spoil caught (no earlier RatePartySp)' (Test-TextSpoil 'Test-RatesWas' $text10 "`$rulesWas['RatePartySp'] = @('25')" '')
  Check '10: the rates loop passes -Was $rulesWas[$k] to Set-L2Rule' (Test-RatesLoop $text10)
  Check 'spoil caught (the rates loop without -Was)' (Test-TextSpoil 'Test-RatesLoop' $text10 '$ruleValue -Must -Was $rulesWas[$k]' '$ruleValue -Must')
  Check '10: $rates - the four drop / spoil keys are the parity with its RateXp, the earlier 3 / 2 / 3 / 2 in $rulesWas' (Test-ParityTable $text10)
  Check 'spoil caught (the spoil chance x3 again)' (Test-TextSpoil 'Test-ParityTable' $text10 "'SpoilDropChanceMultiplier' = '1'" "'SpoilDropChanceMultiplier' = '3'")
  Check 'spoil caught (no earlier DeathDropAmountMultiplier 2)' (Test-TextSpoil 'Test-ParityTable' $text10 "`$rulesWas['DeathDropAmountMultiplier'] = @('2')" '')
  Check '10: the loop writes the parity of the server''s own RateXp (the server and the lab backup)' (Test-ParityLoop $text10)
  Check 'spoil caught (the loop writes the table value, not the parity of the server)' (Test-TextSpoil 'Test-ParityLoop' $text10 '{ $ruleValue = $parityNow[$k] }' '{ $ruleValue = $rates[$k] }')
  Check 'spoil caught (the lab backup gets the table value)' (Test-TextSpoil 'Test-ParityLoop' $text10 '$labNew = Set-L2IniValue $labText $k $ruleValue' '$labNew = Set-L2IniValue $labText $k $rates[$k]')
  Check '10: SkillDurationList - 129 buffs with 4699 / 4700 / 4702 / 4703 x 7200, the earlier 125 in $rulesWas, -Show 129' (Test-Durations $text10)
  Check 'spoil caught (4703 missing)' (Test-TextSpoil 'Test-Durations' $text10 ';4703,7200' '')
  Check 'spoil caught (-Show still 125)' (Test-TextSpoil 'Test-Durations' $text10 "-Show '129 buffs" "-Show '125 buffs")
  Check 'spoil caught (no earlier list in $rulesWas)' (Test-TextSpoil 'Test-Durations' $text10 "`$rulesWas['SkillDurationList'] = @(" "`$rulesWasOld = @(")
  Check '10: profession prices half (250 000 / 500 000 000, bots 250 000 / 25 000 000), the earlier ones in $rulesWas' (Test-Fees $text10)
  Check 'spoil caught (ProfessionFee3 1 000 000 000 again)' (Test-TextSpoil 'Test-Fees' $text10 "'ProfessionFee3' = '500000000'" "'ProfessionFee3' = '1000000000'")
  Check 'spoil caught (the earlier BotProfessionFee3 50 000 000 forgotten)' (Test-TextSpoil 'Test-Fees' $text10 "'5000000', '50000000'" "'5000000'")
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
