# 17.12 (owner quiz 17.12 "the hook in the core"): harness of core hook H21 - the body of the splash timer of SplashScreen (commons\ui;
# login and game server) runs on the AWT event thread. 16.12 23:42 the game server window did not appear: the timer thread showed the
# window holding the AWT tree lock and waited for the console document, the event thread in JTextArea.append held the document and
# waited for the tree lock.
#  a) setup\09_build_bots.ps1 by its syntax tree: one Apply-Hook 'H21' into $spl, $spl assigned once (SplashScreen.java), no other
#     spelling of it in the step and the files it loads; the replacement carries its marker, names no module class, of the Java names
#     only javax.swing.SwingUtilities, at most 3 lines of code; the step is ASCII; no H2x hook goes into $rjp (RequestJoinParty.java).
#  b) copies of SplashScreen.java - the pinned commit ($L2CoreCommit of setup\01_core_pin.ps1, by its syntax tree), HEAD of the
#     L2J_Mobius clone, the working tree's file (after a build of step 09 already hooked) - each with CRLF and with LF line ends: the
#     step's own Apply-Hook (taken out of the step by its syntax tree) on a copy - the anchor found once, inserted, a second run "already
#     present" and nothing changed, one marker; line ends not mixed on CRLF copies, on LF copies the hook's lines end with CRLF and the
#     rest of the file is as it was (the real inputs - the core's blobs and the tree's file - are CRLF).
#  c) the text after the hook: the guard is the first statement of run(), the core's statements of the body once each in their order,
#     as many setVisible( as before.
#  d) javac (JDK 27) of each hooked copy without a classpath.
#  e) SplashHookTest (package org.l2jmobius.commons.ui) against the hooked class: every call of the body on the event thread, once, in
#     order; the spoil - the same test against the stock class must catch parent.setVisible outside the event thread. An empty
#     transparent splash window shows for ~100 ms. No graphics environment - not evaluated.
#  f) delivery by text: build.xml packs commons\ui into LoginServer.jar and GameServer.jar; step 09 deploys both jars.
# Nothing depends on the line ends of the inputs (texts are brought to one form). Writes only into tools\splash_hook_test\build.
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\splash_hook_test\run.ps1 [-DepsRoot <folder with tools\jdk-27* and
# L2J_Mobius\>] (default - this project; a git worktree passes the main checkout). The last line: "SPLASH HOOK TEST ALL OK (N)",
# "SPLASH HOOK TEST FAILED (k of N)" or "SPLASH HOOK TEST NOT EVALUATED (...)". Exit code 0 all ok, 1 a failure, 2 not evaluated.
param([string]$DepsRoot = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $DepsRoot) { $DepsRoot = $projectDir }
$depsDir = (Resolve-Path -LiteralPath $DepsRoot).Path
$startedAt = Get-Date
$buildDir = Join-Path $PSScriptRoot 'build'
if (Test-Path -LiteralPath $buildDir) { Remove-Item -LiteralPath $buildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$script:checkCount = 0
$script:failCount = 0
$script:notEvaluated = New-Object System.Collections.Generic.List[string]
function Test-L2Check
{
	param([bool]$Ok, [string]$What)
	$script:checkCount++
	if ($Ok) { Write-Output ('  ok    ' + $What) }
	else
	{
		$script:failCount++
		Write-Output ('FAIL: ' + $What)
	}
}
function Add-L2NotEvaluated
{
	param([string]$What)
	$script:notEvaluated.Add($What)
	Write-Output ('NOT EVALUATED: ' + $What)
}
function Get-L2Tree
{
	param([string]$ScriptFile)
	$tokenList = $null
	$errorList = $null
	$tree = [System.Management.Automation.Language.Parser]::ParseFile($ScriptFile, [ref]$tokenList, [ref]$errorList)
	return [pscustomobject]@{ Ast = $tree; Errors = @($errorList).Count }
}

$jdkFolder = Get-ChildItem -LiteralPath (Join-Path $depsDir 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $jdkFolder) { Write-Output ('SPLASH HOOK TEST FAILED (no tools\jdk-27* in ' + $depsDir + ')'); exit 1 }
$javacExe = Join-Path $jdkFolder.FullName 'bin\javac.exe'
$javaExe = Join-Path $jdkFolder.FullName 'bin\java.exe'
$coreRepo = Join-Path $depsDir 'L2J_Mobius'
$coreRel = 'L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/commons/ui/SplashScreen.java'
$gitCmd = Get-Command git -ErrorAction SilentlyContinue
$gitExe = if ($gitCmd) { $gitCmd.Source } else { Join-Path $depsDir 'tools\git\cmd\git.exe' }
Write-Output ('project ' + $projectDir + '; deps ' + $depsDir + '; jdk ' + $jdkFolder.Name)

# ---------------------------------------------------------------- a) the step by its syntax tree
Write-Output '--- a) setup\09_build_bots.ps1'
$stepFile = Join-Path $projectDir 'setup\09_build_bots.ps1'
$stepParsed = Get-L2Tree $stepFile
Test-L2Check ($stepParsed.Errors -eq 0) 'setup\09_build_bots.ps1 parses'
$stepAst = $stepParsed.Ast
$hookCalls = @($stepAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'Apply-Hook') }, $true))
$hookSpecs = @()
foreach ($callAst in $hookCalls)
{
	$elems = $callAst.CommandElements
	if (($elems.Count -ne 5) -or -not ($elems[2] -is [System.Management.Automation.Language.StringConstantExpressionAst])) { continue }
	$fileVar = if ($elems[1] -is [System.Management.Automation.Language.VariableExpressionAst]) { $elems[1].VariablePath.UserPath } else { '' }
	$hookSpecs += [pscustomobject]@{ Id = $elems[2].Value; FileVar = $fileVar; Ast = $callAst; Offset = $callAst.Extent.StartOffset }
}
$h21Specs = @($hookSpecs | Where-Object { $_.Id -ceq 'H21' })
Test-L2Check ($h21Specs.Count -eq 1) ('exactly one Apply-Hook H21: ' + $h21Specs.Count)
$hookPattern = $null
$hookReplacement = $null
if ($h21Specs.Count -ge 1)
{
	$h21 = $h21Specs[0]
	Test-L2Check ($h21.FileVar -ceq 'spl') ('H21 goes into $spl: $' + $h21.FileVar)
	$patternAst = $h21.Ast.CommandElements[3]
	$replAst = $h21.Ast.CommandElements[4]
	Test-L2Check ($patternAst -is [System.Management.Automation.Language.StringConstantExpressionAst]) 'H21 pattern is a plain string'
	$replPlain = ($replAst -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or (($replAst -is [System.Management.Automation.Language.ExpandableStringExpressionAst]) -and ($replAst.NestedExpressions.Count -eq 0))
	Test-L2Check $replPlain 'H21 replacement is a plain string (no expansion)'
	$hookPattern = $patternAst.Value
	$hookReplacement = $replAst.Value
	$afterH20c = @($hookSpecs | Where-Object { ($_.Id -ceq 'H20c') -and ($_.Offset -lt $h21.Offset) }).Count -eq 1
	$beforeH3 = @($hookSpecs | Where-Object { ($_.Id -ceq 'H3') -and ($_.Offset -gt $h21.Offset) }).Count -ge 1
	Test-L2Check ($afterH20c -and $beforeH3) 'H21 stands after H20c and before H3'
	Test-L2Check ($hookReplacement -cmatch 'AIBOTS-HOOK H21\b') 'H21 replacement carries its marker'
	Test-L2Check (-not ($hookReplacement -cmatch 'gameserver\.aibots|\bAi[A-Z]')) 'H21 names no module class (CLAUDE.md 4.5)'
	$replLines = @($hookReplacement -split '\r?\n')
	$codeLines = @()
	$javaNames = @()
	foreach ($replLine in $replLines)
	{
		$bare = ($replLine -replace '\$\{?\d+\}?', '' -replace '//.*$', '').Trim()
		if ($bare -eq '' -or $bare -eq '{' -or $bare -eq '}') { continue }
		$codeLines += $bare
		$javaNames += @([regex]::Matches($bare, '(?<![\w.])(?:[a-z][a-z0-9_]*\.)+[A-Z]\w*') | ForEach-Object { $_.Value })
	}
	Test-L2Check (($codeLines.Count -ge 1) -and ($codeLines.Count -le 3)) ('H21 at most 3 lines of code: ' + ($codeLines -join ' | '))
	$otherNames = @($javaNames | Where-Object { $_ -cne 'javax.swing.SwingUtilities' })
	Test-L2Check (($javaNames.Count -ge 1) -and ($otherNames.Count -eq 0)) ('H21 Java names - only javax.swing.SwingUtilities: ' + (($javaNames | Sort-Object -Unique) -join ', '))
}
# $spl: assigned once, one spelling, the path of SplashScreen.java; no other spelling in the files the step loads.
$splAssigns = @($stepAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.Left.VariablePath.UserPath -ieq 'spl') }, $true))
Test-L2Check ($splAssigns.Count -eq 1) ('$spl assigned once in the step: ' + $splAssigns.Count)
if ($splAssigns.Count -ge 1)
{
	$splCall = $splAssigns[0].Right.Find({ param($node) $node -is [System.Management.Automation.Language.CommandAst] }, $true)
	$splOk = $false
	if ($splCall -and ($splCall.GetCommandName() -eq 'Join-Path') -and ($splCall.CommandElements.Count -eq 3))
	{
		$splBase = $splCall.CommandElements[1]
		$splLeaf = $splCall.CommandElements[2]
		$splOk = ($splBase -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($splBase.VariablePath.UserPath -ceq 'Chron') -and ($splLeaf -is [System.Management.Automation.Language.StringConstantExpressionAst]) -and ($splLeaf.Value -ceq 'java\org\l2jmobius\commons\ui\SplashScreen.java')
	}
	Test-L2Check $splOk ('$spl = Join-Path $Chron ''java\org\l2jmobius\commons\ui\SplashScreen.java'': ' + $splAssigns[0].Extent.Text)
}
$stepVarNames = @($stepAst.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true) | ForEach-Object { $_.VariablePath.UserPath })
$splSpellings = @($stepVarNames | Where-Object { $_ -ieq 'spl' } | Sort-Object -Unique -CaseSensitive)
Test-L2Check (($splSpellings.Count -eq 1) -and ($splSpellings[0] -ceq 'spl')) ('$spl has one spelling in the step: ' + ($splSpellings -join ','))
foreach ($loadedName in @('01_core_pin.ps1', '10_rules_keep.ps1', '09_build_record.ps1', '10_server_rules.ps1'))
{
	$loadedFile = Join-Path $projectDir ('setup\' + $loadedName)
	if (-not (Test-Path -LiteralPath $loadedFile -PathType Leaf)) { Test-L2Check $false ('setup\' + $loadedName + ' exists'); continue }
	$loadedParsed = Get-L2Tree $loadedFile
	$clash = @($loadedParsed.Ast.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true) | Where-Object { $_.VariablePath.UserPath -ieq 'spl' })
	Test-L2Check ($clash.Count -eq 0) ('setup\' + $loadedName + ' has no variable $spl in any case: ' + $clash.Count)
}
$stepBytes = [IO.File]::ReadAllBytes($stepFile)
Test-L2Check (-not ($stepBytes | Where-Object { $_ -gt 127 } | Select-Object -First 1)) 'setup\09_build_bots.ps1 is ASCII'
$intoRjp = @($hookSpecs | Where-Object { ($_.Id -cmatch '^H2\d') -and ($_.FileVar -ieq 'rjp') })
Test-L2Check ($intoRjp.Count -eq 0) ('no H2x hook goes into $rjp (RequestJoinParty.java - the H2 marker would read it as present): ' + (($intoRjp | ForEach-Object { $_.Id }) -join ','))

# The step's own Apply-Hook, taken out of its syntax tree; its Log goes into a list.
$applyFn = $stepAst.Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Apply-Hook') }, $true)
Test-L2Check ($null -ne $applyFn) 'the step defines Apply-Hook'
if (-not $applyFn -or -not $hookPattern)
{
	Write-Output ('SPLASH HOOK TEST FAILED (' + $script:failCount + ' of ' + $script:checkCount + ') - no Apply-Hook H21 to test')
	exit 1
}
$script:hookLog = New-Object System.Collections.Generic.List[string]
function Log
{
	param($m)
	$script:hookLog.Add([string]$m)
}
. ([scriptblock]::Create($applyFn.Extent.Text))
$ErrorActionPreference = 'Continue'

# ---------------------------------------------------------------- b) c) d) copies of SplashScreen.java
function Get-L2Blob
{
	param([string]$Spec)
	if (-not (Test-Path -LiteralPath $gitExe)) { return $null }
	$startInfo = New-Object System.Diagnostics.ProcessStartInfo
	$startInfo.FileName = $gitExe
	$startInfo.Arguments = '-C "' + $coreRepo + '" cat-file blob ' + $Spec
	$startInfo.UseShellExecute = $false
	$startInfo.RedirectStandardOutput = $true
	$startInfo.RedirectStandardError = $true
	$startInfo.CreateNoWindow = $true
	$gitProc = [System.Diagnostics.Process]::Start($startInfo)
	$errRead = $gitProc.StandardError.ReadToEndAsync()
	$blobStream = New-Object System.IO.MemoryStream
	$gitProc.StandardOutput.BaseStream.CopyTo($blobStream)
	$gitProc.WaitForExit()
	$null = $errRead.Result
	if ($gitProc.ExitCode -ne 0) { return $null }
	return [System.Text.Encoding]::UTF8.GetString($blobStream.ToArray())
}
# The body of the timer's run() (between its braces), or $null.
function Get-L2RunBody
{
	param([string]$Text)
	$head = [regex]::Match($Text, 'public void run\(\)\r?\n\t+\{')
	if (-not $head.Success) { return $null }
	$from = $head.Index + $head.Length
	$depth = 1
	$at = $from
	while (($at -lt $Text.Length) -and ($depth -gt 0))
	{
		if ($Text[$at] -eq '{') { $depth++ }
		elseif ($Text[$at] -eq '}') { $depth-- }
		$at++
	}
	if ($depth -ne 0) { return $null }
	return $Text.Substring($from, $at - 1 - $from)
}
# The lines of code of a body: comments cut, trimmed, empty dropped.
function Get-L2CodeLines
{
	param([string]$Body)
	return @($Body -split '\r?\n' | ForEach-Object { ($_ -replace '//.*$', '').Trim() } | Where-Object { $_ -ne '' })
}
function Test-L2Mixed
{
	param([string]$Text)
	$crlfCount = [regex]::Matches($Text, '\r\n').Count
	$lfCount = [regex]::Matches($Text, '(?<!\r)\n').Count
	$crCount = [regex]::Matches($Text, '\r(?!\n)').Count
	return [pscustomobject]@{ Mixed = ($crCount -gt 0) -or (($crlfCount -gt 0) -and ($lfCount -gt 0)); Crlf = $crlfCount; Lf = $lfCount; Cr = $crCount }
}

$pinFile = Join-Path $projectDir 'setup\01_core_pin.ps1'
$pinCommit = ''
if (Test-Path -LiteralPath $pinFile -PathType Leaf)
{
	$pinParsed = Get-L2Tree $pinFile
	$pinAssign = $pinParsed.Ast.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left -is [System.Management.Automation.Language.VariableExpressionAst]) -and ($node.Left.VariablePath.UserPath -eq 'L2CoreCommit') }, $true)
	if ($pinAssign)
	{
		$pinValue = $pinAssign.Right.Find({ param($node) $node -is [System.Management.Automation.Language.StringConstantExpressionAst] }, $true)
		if ($pinValue) { $pinCommit = $pinValue.Value }
	}
}
Test-L2Check ($pinCommit -match '^[0-9a-f]{40}$') ('$L2CoreCommit taken from setup\01_core_pin.ps1: ' + $pinCommit)

$copies = @()
if ($pinCommit) { $copies += [pscustomobject]@{ Name = 'pin'; Text = (Get-L2Blob ($pinCommit + ':' + $coreRel)); Where = ($pinCommit.Substring(0, 8) + ':' + $coreRel) } }
$copies += [pscustomobject]@{ Name = 'head'; Text = (Get-L2Blob ('HEAD:' + $coreRel)); Where = ('HEAD:' + $coreRel) }
$treeFile = Join-Path $coreRepo ($coreRel -replace '/', '\')
$treeText = if (Test-Path -LiteralPath $treeFile -PathType Leaf) { [IO.File]::ReadAllText($treeFile) } else { $null }
$copies += [pscustomobject]@{ Name = 'tree'; Text = $treeText; Where = $treeFile }

# The core's statements of the body, in order (each once).
$bodyStatements = @('setVisible(false);', 'parent.setVisible(true);', 'parent.toFront();', 'parent.setState(Frame.ICONIFIED);', 'parent.setState(Frame.NORMAL);', 'dispose();')
$guardLines = @('if (!javax.swing.SwingUtilities.isEventDispatchThread())', '{', 'javax.swing.SwingUtilities.invokeLater(this);', 'return;', '}')
# The reference of the stock body: the first copy without the hook.
$stockRef = $null
foreach ($copy in $copies)
{
	if ($copy.Text -and ($copy.Text -notmatch 'AIBOTS-HOOK H21')) { $stockRef = $copy.Text -replace '\r?\n', "`r`n"; break }
}
$stockBodyLines = if ($stockRef) { Get-L2CodeLines (Get-L2RunBody $stockRef) } else { $null }
$stockVisibleCount = if ($stockRef) { [regex]::Matches($stockRef, 'setVisible\(').Count } else { -1 }
if ($stockRef)
{
	$stockStatements = @($stockBodyLines | Where-Object { $_.EndsWith(';') })
	Test-L2Check ((($stockStatements -join "`n") -ceq ($bodyStatements -join "`n"))) ('the stock body is the one the hook was written for: ' + ($stockStatements -join ' '))
}
$hookedForRun = $null
$stockForRun = $stockRef
foreach ($copy in $copies)
{
	Write-Output ('--- b) c) d) copy ' + $copy.Name + ' (' + $copy.Where + ')')
	if (-not $copy.Text)
	{
		Add-L2NotEvaluated ('copy ' + $copy.Name + ': no such object or file (' + $copy.Where + ')')
		continue
	}
	$wasHooked = $copy.Text -match 'AIBOTS-HOOK H21'
	if ($copy.Name -ne 'tree') { Test-L2Check (-not $wasHooked) ('[' + $copy.Name + '] the core commit carries no H21') }
	foreach ($ends in @('crlf', 'lf'))
	{
		$tag = '[' + $copy.Name + '/' + $ends + ']'
		$eol = if ($ends -eq 'crlf') { "`r`n" } else { "`n" }
		$inText = $copy.Text -replace '\r?\n', $eol
		$copyDir = Join-Path $buildDir ('src_' + $copy.Name + '_' + $ends)
		New-Item -ItemType Directory -Force -Path $copyDir | Out-Null
		$copyFile = Join-Path $copyDir 'SplashScreen.java'
		[IO.File]::WriteAllText($copyFile, $inText, $Utf8NoBom)
		$anchorCount = [regex]::Matches($inText, $hookPattern).Count
		$script:hookLog.Clear()
		$hookError = ''
		try { Apply-Hook $copyFile 'H21' $hookPattern $hookReplacement } catch { $hookError = $_.Exception.Message }
		$firstLog = ($script:hookLog -join ' / ')
		if ($wasHooked)
		{
			Test-L2Check (($hookError -eq '') -and ($firstLog -match '\[H21\] already present')) ($tag + ' already hooked by a build: "already present": ' + $firstLog + $hookError)
		}
		else
		{
			Test-L2Check ($anchorCount -eq 1) ($tag + ' the anchor found exactly once: ' + $anchorCount)
			Test-L2Check (($hookError -eq '') -and ($firstLog -match '\[H21\] inserted')) ($tag + ' Apply-Hook inserts: ' + $firstLog + $hookError)
		}
		$outText = [IO.File]::ReadAllText($copyFile)
		$script:hookLog.Clear()
		$againError = ''
		try { Apply-Hook $copyFile 'H21' $hookPattern $hookReplacement } catch { $againError = $_.Exception.Message }
		$againText = [IO.File]::ReadAllText($copyFile)
		Test-L2Check (($againError -eq '') -and (($script:hookLog -join ' ') -match '\[H21\] already present')) ($tag + ' a second run: "already present": ' + ($script:hookLog -join ' / ') + $againError)
		Test-L2Check ($againText -ceq $outText) ($tag + ' a second run changes nothing')
		Test-L2Check ([regex]::Matches($outText, 'AIBOTS-HOOK H21\b').Count -eq 1) ($tag + ' one marker AIBOTS-HOOK H21')
		# Line ends: the real inputs (the core's blobs and the tree's file) are CRLF, and the replacement of step 09 writes CRLF like every hook there - so "not mixed" only on CRLF copies; on LF ones the hook's own line breaks are CRLF and the rest of the file is as it was.
		if ($ends -eq 'crlf')
		{
			$endsInfo = Test-L2Mixed $outText
			Test-L2Check (-not $endsInfo.Mixed) ($tag + ' line ends not mixed: CRLF ' + $endsInfo.Crlf + ', LF ' + $endsInfo.Lf + ', CR ' + $endsInfo.Cr)
		}
		elseif ($wasHooked)
		{
			Test-L2Check ($outText -ceq $inText) ($tag + ' already hooked: the file is as it was')
		}
		else
		{
			$anchorHit = [regex]::Match($inText, $hookPattern)
			$keepHead = $inText.Substring(0, $anchorHit.Index + $anchorHit.Length)
			$keepTail = $inText.Substring($anchorHit.Index + $anchorHit.Length)
			$restSame = $anchorHit.Success -and ($outText.Length -gt $inText.Length) -and $outText.StartsWith($keepHead, [StringComparison]::Ordinal) -and $outText.EndsWith($keepTail, [StringComparison]::Ordinal)
			Test-L2Check $restSame ($tag + ' the rest of the file is as it was (the hook only adds after its anchor)')
			$insertedText = if ($restSame) { $outText.Substring($keepHead.Length, $outText.Length - $inText.Length) } else { '' }
			$insertedInfo = Test-L2Mixed $insertedText
			Test-L2Check ($restSame -and ($insertedInfo.Crlf -ge 1) -and ($insertedInfo.Lf -eq 0) -and ($insertedInfo.Cr -eq 0)) ($tag + ' the inserted lines of the hook end with CRLF (like every hook of step 09): CRLF ' + $insertedInfo.Crlf + ', LF ' + $insertedInfo.Lf + ', CR ' + $insertedInfo.Cr)
		}
		# c) the text after the hook
		$hookedBody = Get-L2RunBody $outText
		$hookedLines = if ($null -ne $hookedBody) { Get-L2CodeLines $hookedBody } else { @() }
		$guardOk = ($hookedLines.Count -ge $guardLines.Count) -and ((($hookedLines[0..($guardLines.Count - 1)]) -join "`n") -ceq ($guardLines -join "`n"))
		Test-L2Check $guardOk ($tag + ' the guard is the first statement of run(): ' + (($hookedLines | Select-Object -First 5) -join ' '))
		$restLines = if ($hookedLines.Count -gt $guardLines.Count) { @($hookedLines[$guardLines.Count..($hookedLines.Count - 1)]) } else { @() }
		if ($stockBodyLines)
		{
			Test-L2Check (($restLines -join "`n") -ceq ($stockBodyLines -join "`n")) ($tag + ' after the guard - the stock body as it was')
		}
		$restStatements = @($restLines | Where-Object { $_.EndsWith(';') })
		Test-L2Check (($restStatements -join "`n") -ceq ($bodyStatements -join "`n")) ($tag + ' the core statements once each in their order: ' + ($restStatements -join ' '))
		if ($stockVisibleCount -ge 0)
		{
			$visibleNow = [regex]::Matches($outText, 'setVisible\(').Count
			Test-L2Check ($visibleNow -eq $stockVisibleCount) ($tag + ' setVisible( as many as in the stock: ' + $visibleNow + ' of ' + $stockVisibleCount)
		}
		# d) javac without a classpath
		$classDir = Join-Path $buildDir ('cls_' + $copy.Name + '_' + $ends)
		New-Item -ItemType Directory -Force -Path $classDir | Out-Null
		$javacLog = Join-Path $buildDir ('javac_' + $copy.Name + '_' + $ends + '.log')
		cmd /c "`"$javacExe`" -proc:none -nowarn -encoding UTF-8 -d `"$classDir`" `"$copyFile`" > `"$javacLog`" 2>&1"
		$javacCode = $LASTEXITCODE
		Test-L2Check ($javacCode -eq 0) ($tag + ' javac (JDK 27) of the hooked copy without a classpath: rc ' + $javacCode)
		if ($javacCode -ne 0) { Get-Content -LiteralPath $javacLog | Select-Object -First 20 | ForEach-Object { Write-Output ('    ' + $_) } }
		if (-not $hookedForRun -and ($ends -eq 'crlf') -and ($javacCode -eq 0)) { $hookedForRun = $outText }
	}
}

# ---------------------------------------------------------------- e) behaviour
Write-Output '--- e) behaviour (SplashHookTest)'
$javaChecks = 0
function Invoke-L2Behaviour
{
	param([string]$Mode, [string]$SplashText)
	$runRoot = Join-Path $script:buildDir ('run_' + $Mode)
	$runSrc = Join-Path $runRoot 'src'
	$runCls = Join-Path $runRoot 'classes'
	New-Item -ItemType Directory -Force -Path $runSrc, $runCls | Out-Null
	$splashFile = Join-Path $runSrc 'SplashScreen.java'
	[IO.File]::WriteAllText($splashFile, $SplashText, $script:Utf8NoBom)
	$compileLog = Join-Path $runRoot 'javac.log'
	$testSrc = Join-Path $PSScriptRoot 'SplashHookTest.java'
	cmd /c "`"$script:javacExe`" -proc:none -nowarn -encoding UTF-8 -d `"$runCls`" `"$splashFile`" `"$testSrc`" > `"$compileLog`" 2>&1"
	if ($LASTEXITCODE -ne 0)
	{
		Get-Content -LiteralPath $compileLog | Select-Object -First 20 | ForEach-Object { Write-Host ('    ' + $_) }
		return [pscustomobject]@{ Code = 3; Checks = 0; Line = 'does not compile' }
	}
	$outLog = Join-Path $runRoot 'out.log'
	$errLog = Join-Path $runRoot 'err.log'
	$javaProc = Start-Process -FilePath $script:javaExe -ArgumentList @('-Dstdout.encoding=UTF-8', '-cp', ('"' + $runCls + '"'), 'org.l2jmobius.commons.ui.SplashHookTest', $Mode) -WorkingDirectory $runRoot -RedirectStandardOutput $outLog -RedirectStandardError $errLog -NoNewWindow -PassThru
	# The handle is taken now: without it Start-Process leaves ExitCode empty after the process ends.
	$null = $javaProc.Handle
	if (-not $javaProc.WaitForExit(30000))
	{
		$javaProc.Kill()
		$javaProc.WaitForExit()
		return [pscustomobject]@{ Code = 4; Checks = 0; Line = 'hung for 30 s (killed)' }
	}
	$javaProc.WaitForExit()
	$runLines = @(Get-Content -LiteralPath $outLog) + @(Get-Content -LiteralPath $errLog)
	# Write-Host: the output of a function is its return value.
	$runLines | ForEach-Object { Write-Host ('    [' + $Mode + '] ' + $_) }
	$resultLine = $runLines | Where-Object { $_ -match '^SplashHookTest \(' } | Select-Object -Last 1
	$foundChecks = 0
	if ($resultLine -and ($resultLine -match 'checks (\d+), failed (\d+)$')) { $foundChecks = [int]$Matches[1] }
	return [pscustomobject]@{ Code = $javaProc.ExitCode; Checks = $foundChecks; Line = [string]$resultLine }
}
if (-not $hookedForRun -or -not $stockForRun)
{
	Add-L2NotEvaluated 'e) behaviour: no hooked or no stock copy of SplashScreen.java'
}
else
{
	foreach ($runMode in @('hooked', 'stock'))
	{
		$runText = if ($runMode -eq 'hooked') { $hookedForRun } else { $stockForRun }
		$runResult = Invoke-L2Behaviour $runMode $runText
		if ($runResult.Code -eq 2) { Add-L2NotEvaluated ('e) ' + $runMode + ': no graphics environment - ' + $runResult.Line); continue }
		$javaChecks += $runResult.Checks
		$label = if ($runMode -eq 'hooked') { 'e) hooked: every call of the body on the event thread, once, in order' } else { 'e) stock (spoil): parent.setVisible outside the event thread is caught' }
		Test-L2Check (($runResult.Code -eq 0) -and ($runResult.Checks -gt 0)) ($label + ' - code ' + $runResult.Code + ', ' + $runResult.Line)
	}
}

# ---------------------------------------------------------------- f) delivery by text
Write-Output '--- f) delivery'
$buildXml = Join-Path $coreRepo 'L2J_Mobius_CT_0_Interlude\build.xml'
function ConvertTo-L2AntRegex
{
	param([string]$Glob)
	$antGlob = $Glob -replace '\\', '/'
	if ($antGlob.EndsWith('/')) { $antGlob += '**' }
	$sb = New-Object System.Text.StringBuilder
	$at = 0
	while ($at -lt $antGlob.Length)
	{
		if ($antGlob.Substring($at).StartsWith('**/')) { [void]$sb.Append('(?:.*/)?'); $at += 3; continue }
		if ($antGlob.Substring($at).StartsWith('**')) { [void]$sb.Append('.*'); $at += 2; continue }
		$ch = $antGlob[$at]
		if ($ch -eq '*') { [void]$sb.Append('[^/]*') }
		elseif ($ch -eq '?') { [void]$sb.Append('[^/]') }
		else { [void]$sb.Append([regex]::Escape([string]$ch)) }
		$at++
	}
	return '^' + $sb.ToString() + '$'
}
if (Test-Path -LiteralPath $buildXml -PathType Leaf)
{
	[xml]$antDoc = [IO.File]::ReadAllText($buildXml)
	$splashClasses = @('org/l2jmobius/commons/ui/SplashScreen.class', 'org/l2jmobius/commons/ui/SplashScreen$1.class')
	foreach ($jarName in @('LoginServer.jar', 'GameServer.jar'))
	{
		$jarNode = @($antDoc.SelectNodes('//jar') | Where-Object { $_.GetAttribute('destfile') -like ('*/' + $jarName) })
		if ($jarNode.Count -ne 1) { Test-L2Check $false ('build.xml: one jar ' + $jarName + ': ' + $jarNode.Count); continue }
		$excludes = @($jarNode[0].SelectNodes('fileset/exclude') | ForEach-Object { $_.GetAttribute('name') })
		$includes = @($jarNode[0].SelectNodes('fileset/include') | ForEach-Object { $_.GetAttribute('name') })
		$packed = $true
		foreach ($classPath in $splashClasses)
		{
			foreach ($exGlob in $excludes) { if ($classPath -match (ConvertTo-L2AntRegex $exGlob)) { $packed = $false } }
			if ($includes.Count -gt 0)
			{
				$hit = $false
				foreach ($inGlob in $includes) { if ($classPath -match (ConvertTo-L2AntRegex $inGlob)) { $hit = $true } }
				if (-not $hit) { $packed = $false }
			}
		}
		Test-L2Check $packed ('build.xml: ' + $jarName + ' packs commons/ui (excludes: ' + ($excludes -join ', ') + ')')
	}
}
else
{
	Add-L2NotEvaluated ('f) build.xml not found: ' + $buildXml)
}
$stepText = [IO.File]::ReadAllText($stepFile)
Test-L2Check ($stepText.Contains("foreach (`$name in 'libs/GameServer.jar', 'libs/LoginServer.jar')")) 'step 09 deploys both jars (libs/GameServer.jar, libs/LoginServer.jar)'

$total = $script:checkCount + $javaChecks
$seconds = [math]::Round(((Get-Date) - $startedAt).TotalSeconds, 1)
Write-Output ('script checks ' + $script:checkCount + ', failed ' + $script:failCount + '; java checks ' + $javaChecks + '; ' + $seconds + ' s')
if ($script:failCount -gt 0)
{
	Write-Output ('SPLASH HOOK TEST FAILED (' + $script:failCount + ' of ' + $total + ')')
	exit 1
}
if ($script:notEvaluated.Count -gt 0)
{
	Write-Output ('SPLASH HOOK TEST NOT EVALUATED (' + ($script:notEvaluated -join '; ') + '; passed ' + $total + ')')
	exit 2
}
Write-Output ('SPLASH HOOK TEST ALL OK (' + $total + ')')
exit 0
