# Checks two functions of the setup scripts on temporary files - without running the steps themselves:
#   Read-L2Text        (setup\20_wizard.ps1) - reads a file another program is writing; $null when it cannot be read at all;
#   Update-L2HostsFile (setup\03_client.ps1) - rewrites a hosts file: adds / removes the project's lines, keeps the other bytes;
#   Get-L2DbUrl        (setup\05_admin.ps1)  - host, port and database of the URL line of Database.ini (made-up text, no real file).
# The functions are taken from the scripts as they are (parsed, the body turned into a script block) - the steps are not started,
# the real hosts file is not touched. Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\SetupFilesTest.ps1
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

try {
  $readText = Get-Body (Join-Path $Root 'setup\20_wizard.ps1') 'Read-L2Text'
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
} finally {
  Remove-Item -Recurse -Force -LiteralPath $Work -ErrorAction SilentlyContinue
}
""
if ($script:Failed -eq 0) { "ALL OK, $($script:Checks)" } else { "FAILED $($script:Failed) of $($script:Checks)"; exit 1 }
