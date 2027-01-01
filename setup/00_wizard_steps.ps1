# The setup wizard, part 2 (ADR-0010 section 8, round 6): what is on the PC and the steps - dot-sourced by setup\00_wizard.ps1 (the
# window and its buttons). Only functions here, no top-level code; they use the variables of the wizard: $Setup, $Root, $Logs,
# $UpdateRepo, $UpdateBranches, $AllText, $script:Lang, $script:RemoteHeads / RemoteAt, $script:HashMemo, $script:FireMemo, and its
# Read-L2Text (04.12: and Test-L2WizardStale, Get-L2WizardName - the files of the window changed on disk; 10.12: Get-L2PyView, Get-L2L2dbCount).
#  T                    a text of setup\00_wizard_text.json in the language of the window
#  Get-L2State          read-only checks: files of the project, MariaDB (step 19), hosts, the URL port, java, the chat model, git,
#                       the project against the record of the last build (Compare-L2BuildRecord, setup\09_build_record.ps1, 03.12)
#  Get-L2Steps          the nine steps: state, lines, buttons (step 6 - setup\00_wizard_voice.ps1: 10.12, under the language model since 14.12;
#                       24.12: step 2 "Database" - setup\00_wizard_db.ps1, Get-L2DbStep / Get-L2DbLocalStep)
#  Get-L2StateWord / Get-L2StepHeading / Get-L2UpdStateText / Get-L2TitleTail   03.12: the branch in the list, the titles, -Check
#  Get-L2FireView / Get-L2NewerLog   03.12: Fire.dll of the client for step 7 (memo), the newer of two logs
#  Get-L2RamGb / Get-L2MemorySizes   30.12: the memory of the PC (memo) and the sizes of the Game server step 21 would not refuse on it
#  Get-L2LogView        the end of a step's log and its hints in plain words
#  Enter-L2StepLock / Test-L2StepLock / Get-L2HeldLocks   the locks of steps 23 and 09 (copies of setup\23_update.ps1)
#  Invoke-L2Git         git with its output captured (a copy of setup\23_update_tree.ps1)
# 03.12: the bots' world of step 9 (tips against HEAD, copies, the switch to an older branch, the return) - setup\00_wizard_world.ps1;
# 14.12: there too the state of the folder against the tips (Get-L2UpdateState) and the branches that would not see the MinGit of tools\git.

function T {
  param($key)
  $phrase = $AllText.($script:Lang).$key
  if (-not $phrase) { $phrase = $AllText.en.$key }
  if (-not $phrase) { return $key }
  if ($args.Count -gt 0) { return [string]::Format($phrase, [object[]]$args) }
  return $phrase
}

function Test-L2LogHas {
  param($logName, $marker)
  $content = Read-L2Text (Join-Path $Logs $logName)
  return ([bool]$content -and $content.Contains($marker))
}

# 02.12: the LAST end line of a step's log ("SETUP NN ... FINISHED" / "FAILED") is $marker - a refused second run adds its own end
# line to the log of the running one, and the running one writes its own end after it.
function Test-L2LogEnd {
  param($logName, $marker)
  $marks = [regex]::Matches("$(Read-L2Text (Join-Path $Logs $logName))", 'SETUP \d+\w*(?: UNDO)? (?:FINISHED|FAILED)')
  return (($marks.Count -gt 0) -and $marks[$marks.Count - 1].Value.StartsWith($marker))
}

# Step locks of 23 and 09 (setup\logs\23_update.lock, 09_build_bots.lock): the holder keeps the file open for writing and lets others
# only read it - a second holder is refused, the token inside can be read. A killed holder frees the lock by itself.
# The same two functions are in setup\23_update.ps1, setup\09_build_bots.ps1 and setup\00_wizard.ps1 (the harness compares them).
function Enter-L2StepLock {
  param($LockPath, [string]$Token)
  $stream = $null
  try { $stream = New-Object IO.FileStream($LockPath, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read) }
  catch { return $null }
  try {
    $bytes = [Text.Encoding]::ASCII.GetBytes("$Token")
    $stream.SetLength(0)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch { $stream.Dispose(); return $null }
  return $stream
}

function Test-L2StepLock {
  param($LockPath)
  $state = @{ Held = $false; Token = '' }
  $probe = $null
  # 10.12 (ADR-0072): no typed catch - once PS 5.1 compiles this function it stops unwrapping the error of New-Object (a held lock read as free).
  try { $probe = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) }
  catch {
    $failure = $_.Exception
    while ((($failure -is [Management.Automation.RuntimeException]) -or ($failure -is [Reflection.TargetInvocationException])) -and $failure.InnerException) { $failure = $failure.InnerException }
    if (($failure -is [IO.FileNotFoundException]) -or ($failure -is [IO.DirectoryNotFoundException])) { return $state }
    if ($failure -is [IO.IOException]) { $state.Held = $true } else { return $state }
  }
  finally { if ($probe) { $probe.Dispose() } }
  if (-not $state.Held) { return $state }
  try {
    $reader = New-Object IO.FileStream($LockPath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try {
      $buffer = New-Object byte[] 256
      $count = $reader.Read($buffer, 0, $buffer.Length)
      $state.Token = [Text.Encoding]::ASCII.GetString($buffer, 0, $count).Trim()
    } finally { $reader.Dispose() }
  } catch { }
  return $state
}

# The steps whose lock is held now: '23' (update), '09' (build) - a step started outside this window counts too.
function Get-L2HeldLocks {
  param($LogsDir)
  $held = @()
  if ((Test-L2StepLock (Join-Path $LogsDir '23_update.lock')).Held) { $held += '23' }
  if ((Test-L2StepLock (Join-Path $LogsDir '09_build_bots.lock')).Held) { $held += '09' }
  return $held
}

# The port of the URL line of the game server's database config; 0 - no config yet. Only that line is looked at.
function Get-L2UrlPort {
  param()
  $ini = Join-Path $Root 'server\game\config\Database.ini'
  if (-not (Test-Path -LiteralPath $ini)) { return 0 }
  foreach ($line in ("$(Read-L2Text $ini)" -split "`r?`n")) {
    if ($line -match '^URL\s*=\s*jdbc:(?:mysql|mariadb)://[^/:\s]+(?::(\d+))?/') {
      if ($Matches[1]) { return [int]$Matches[1] }
      return 3306
    }
  }
  return 0
}

# git with its output captured (the same function as in setup\23_update.ps1): stdout, stderr, the exit code; no windows, no
# credential manager, a slow transfer is dropped, a timeout kills git with its child processes (taskkill /T); git never looks
# above the folder it is given (GIT_CEILING_DIRECTORIES).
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

# The tips of main / stage / dev in the main repository ('' - no such branch there); $null - the repository did not answer.
function Get-L2RemoteHeads {
  param($Url)
  try { $remote = Invoke-L2Git $null @('ls-remote', $Url, 'refs/heads/main', 'refs/heads/stage', 'refs/heads/dev') 20000 } catch { return $null }
  if ($remote.Code -ne 0) { return $null }
  $tipsFound = @{ main = ''; stage = ''; dev = '' }
  foreach ($line in ($remote.Out -split "`r?`n")) {
    if ($line -match '^([0-9a-f]{40,64})\s+refs/heads/(main|stage|dev)$') { $tipsFound[$Matches[2]] = $Matches[1] }
  }
  return $tipsFound
}

# setup\logs\23_update_before.txt of the last update (key=value lines: branch, commit, time, backup); $null - none.
function Read-L2UpdateBefore {
  param($RecordFile)
  $content = Read-L2Text $RecordFile
  if (-not $content) { return $null }
  $before = @{}
  foreach ($line in ($content -split "`r?`n")) {
    if ($line -match '^\s*([a-z]+)\s*=\s*(.*?)\s*$') { $before[$Matches[1]] = $Matches[2] }
  }
  if (-not $before.commit -or -not $before.branch) { return $null }
  return $before
}

# The pointer of a stopped run names its backup; its tx.txt says restored=files once the files are back (only git is left then).
function Test-L2PendingRestored {
  param($RootDir, $PointerPath)
  $pointerText = Read-L2Text $PointerPath
  if ((-not $pointerText) -or ($pointerText -notmatch '(?m)^\s*backup\s*=\s*(.+?)\s*$')) { return $false }
  $txText = Read-L2Text (Join-Path (Join-Path $RootDir $Matches[1]) 'tx.txt')
  return ([bool]$txText -and ($txText -match '(?m)^\s*restored\s*=\s*files\s*$'))
}

function Get-L2ShortSha {
  param($Sha)
  if ((-not $Sha) -or ($Sha -eq 'none')) { return 'none' }
  return $Sha.Substring(0, [math]::Min(7, $Sha.Length))
}

# 03.12 (owner's quiz): the state of client\system\Fire.dll (Get-L2FireState of setup\22_client_fire_pe.ps1). The PE is parsed again
# only when Fire.dll (length, time), nosleep.dll (there or not) or the backup client\backups\fire_dll\Fire.dll (length, time) change -
# $script:FireMemo of the window. Read-only; never throws.
function Get-L2FireView {
  param($ClientDir)
  try {
    $stamps = @()
    foreach ($part in 'system\Fire.dll', 'system\nosleep.dll', 'backups\fire_dll\Fire.dll') {
      $partPath = Join-Path $ClientDir $part
      if (Test-Path -LiteralPath $partPath -PathType Leaf) { $partItem = Get-Item -LiteralPath $partPath; $stamps += "$($partItem.Length)/$($partItem.LastWriteTimeUtc.Ticks)" }
      else { $stamps += 'none' }
    }
    # nosleep.dll counts only as there or not.
    if ($stamps[1] -ne 'none') { $stamps[1] = 'there' }
    $memoKey = "$([IO.Path]::GetFullPath($ClientDir))|$($stamps -join '|')"
    if (($script:FireMemo -is [hashtable]) -and $script:FireMemo.ContainsKey($memoKey)) { return $script:FireMemo[$memoKey] }
    $seen = Get-L2FireState -ClientDir $ClientDir
    # A bad read is not kept (review 03.12): a Fire.dll held for a moment (an antivirus) reads well at the next refresh.
    if (($script:FireMemo -is [hashtable]) -and ($seen.State -ne 'bad')) { $script:FireMemo[$memoKey] = $seen }
    return $seen
  } catch { return @{ State = 'bad'; Why = "$($_.Exception.Message)" } }
}

# The name of the newer (LastWriteTime) of two logs of setup\logs; the first one when neither is there.
function Get-L2NewerLog {
  param($FirstName, $SecondName)
  $firstFile = Join-Path $Logs $FirstName
  $secondFile = Join-Path $Logs $SecondName
  if (-not (Test-Path -LiteralPath $secondFile -PathType Leaf)) { return $FirstName }
  if (-not (Test-Path -LiteralPath $firstFile -PathType Leaf)) { return $SecondName }
  if ((Get-Item -LiteralPath $secondFile).LastWriteTimeUtc -gt (Get-Item -LiteralPath $firstFile).LastWriteTimeUtc) { return $SecondName }
  return $FirstName
}

function Get-L2State {
  param()
  $st = @{}
  $tools = Join-Path $Root 'tools'
  $st.Jdk = [bool](Get-ChildItem -LiteralPath $tools -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1)
  $st.Ant = [bool](Get-ChildItem -LiteralPath $tools -Directory -Filter 'apache-ant-*' -ErrorAction SilentlyContinue | Select-Object -First 1)
  $st.Zip = Test-Path -LiteralPath (Join-Path $Root 'L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip')
  # Git (12.12: Use-L2GitInPath of 28_git_find.ps1 - a Git found outside PATH puts its cmd folder in front of PATH of this window; 14.12:
  # GitUse keeps what it found - Source 'project' is the MinGit of tools\git, a new window does not see it) and what stops step 1.
  $st.GitUse = Use-L2GitInPath
  $st.Git = [bool]$st.GitUse
  $st.PathBad = [bool](($Root -match '\s') -or ($Root -match '[^\x00-\x7F]') -or ($Root -match '(?i)\\Program Files'))
  $st.Server = Test-Path -LiteralPath (Join-Path $Root 'server\game\config')
  $st.Db = @(Get-L2MariaDb)
  $st.DbRec = $st.Db | Where-Object { $_.Recommended } | Select-Object -First 1
  $st.DbLogOk = Test-L2LogHas '02_database.log' 'SETUP 02 FINISHED'
  # 24.12 (step 32): the mark of the local database of this folder and whether its mariadbd runs ($null - unknown).
  $st.LocalDb = Get-L2LocalDbState $Root
  $st.LocalDbRun = $null
  if ($st.LocalDb) {
    try {
      $st.LocalDbRun = (@(Find-L2LocalDbProcess $Root).Count -gt 0)
    }
    catch {
      $st.LocalDbRun = $null
    }
  }
  $st.UrlPort = Get-L2UrlPort
  $st.Geo = @(Get-ChildItem -LiteralPath (Join-Path $Root 'server\game\data\geodata') -Filter *.l2j -File -ErrorAction SilentlyContinue).Count
  $src = Join-Path $Root 'geodata_src'
  $st.SrcL2d = @(Get-ChildItem -LiteralPath $src -Filter *.l2d -File -ErrorAction SilentlyContinue).Count
  $st.SrcL2j = @(Get-ChildItem -LiteralPath $src -Recurse -File -ErrorAction SilentlyContinue | Where-Object { $_.Extension -in '.l2j', '.zip' }).Count
  $st.BotsLogOk = Test-L2LogEnd '09_build_bots.log' 'SETUP 09 FINISHED'
  $st.Kb = Test-Path -LiteralPath (Join-Path $Root 'server\game\data\aibots\kb')
  # 03.12: the project against the record of the last build (setup\09_build_record.ps1) - by content, not by the time of the files
  # (a ZIP gives them the time of the commit); a file is hashed only when its time differs, once (the memo of the window).
  $st.Build = Compare-L2BuildRecord $Root (Join-Path $Root 'server\setup_state\bots_built.txt') $script:HashMemo
  # 10.12 (owner's quiz): Python of this PC and the quests of the l2db.ru help for step 4 (Get-L2PyView / Get-L2L2dbCount, both memo).
  $st.Py = Get-L2PyView
  $st.L2db = Get-L2L2dbCount (Join-Path $Root 'kb\l2db_quests.json')
  $st.LlmBin = Test-Path -LiteralPath (Join-Path $Root 'llm\bin\llama-server.exe')
  $model4 = Join-Path $Root 'llm\models\Qwen3-4B-Q4_K_M.gguf'
  $st.Model4 = [bool]((Test-Path -LiteralPath $model4) -and ((Get-Item -LiteralPath $model4).Length -gt 2000000000))
  $st.Model8 = Test-Path -LiteralPath (Join-Path $Root 'llm\models\Qwen3-8B-Q4_K_M.gguf')
  $st.Client = Test-Path -LiteralPath (Join-Path $Root 'client\system\l2.exe')
  # 03.12: Fire.dll of the client (step 22) and whether its game runs (then step 22 refuses - no button).
  $st.Fire = Get-L2FireView (Join-Path $Root 'client')
  $st.Ru = Get-L2ClientRuView -ClientDir (Join-Path $Root 'client') -RootDir $Root   # 16.12: Russian chat (step 26)
  $st.RuGame = Test-L2ClientRuGame
  $st.GameRunning = $false
  try { $st.GameRunning = [bool](Test-L2GameRunning -ClientDir (Join-Path $Root 'client')) } catch { }
  $st.Hosts = $false
  $hostsFile = Join-Path $env:SystemRoot 'System32\drivers\etc\hosts'
  if (Test-Path -LiteralPath $hostsFile) {
    foreach ($line in ("$(Read-L2Text $hostsFile)" -split "`r?`n")) { if ($line -match '^\s*127\.0\.0\.1\s+(.*\s)?l2authd\.lineage2\.com(\s|$)') { $st.Hosts = $true } }
  }
  $st.ServerRunning = [bool](Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' })
  $st.Voice = Get-L2VoiceState $Root $st.ServerRunning
  $st.LlmAnswers = Test-L2DbPort 8080
  # The Game server's memory limit (-Xmx of java.cfg, setup\21_server_memory) and whether a late run ran out of it.
  $st.HeapGb = 0
  $javaCfg = Join-Path $Root 'server\game\java.cfg'
  if ("$(Read-L2Text $javaCfg)" -match '-Xmx(\d+)[gG]') { $st.HeapGb = [int]$Matches[1] }
  $st.RamGb = Get-L2RamGb
  $st.Oom = $false
  foreach ($errName in 'error0.log', 'error1.log') {
    $errFile = Join-Path $Root "server\game\log\$errName"
    if ((Test-Path -LiteralPath $errFile) -and ((Get-Item -LiteralPath $errFile).Length -lt 20MB) -and ("$(Read-L2Text $errFile)".Contains('OutOfMemoryError'))) { $st.Oom = $true }
  }
  # Update: the main repository is asked at most once in 10 minutes (the Check button clears $script:RemoteAt).
  $st.UpdBefore = Read-L2UpdateBefore (Join-Path $Logs '23_update_before.txt')
  # A run of step 23 that stopped in the middle: the next update or undo puts its files back first. While the lock of step 23 is
  # held the pointer is the one of the run going on now. UpdRestored - its files are back already (restored=files in its tx.txt).
  $st.UpdRunning = (Test-L2StepLock (Join-Path $Logs '23_update.lock')).Held
  # 13.12 (core pin): a failed step 09 leaves this mark when the core in L2J_Mobius is not the pinned one - step 1 switches it.
  $st.CoreUnfit = Test-Path -LiteralPath (Join-Path $Logs '09_core_unfit.txt')
  $st.UpdPending = Test-Path -LiteralPath (Join-Path $Logs '23_update_pending.txt')
  $st.UpdRestored = Test-L2PendingRestored $Root (Join-Path $Logs '23_update_pending.txt')
  $st.Upd = $null
  if ($st.Git) {
    if ((-not $script:RemoteAt) -or (((Get-Date) - $script:RemoteAt).TotalMinutes -ge 10)) {
      $script:RemoteHeads = Get-L2RemoteHeads $UpdateRepo
      $script:RemoteAt = Get-Date
    }
    $st.Upd = Get-L2UpdateState $Root $script:RemoteHeads
    # 14.12 (owner's quiz): the branches that would not find this MinGit (Add-L2GitLost of 00_wizard_world.ps1 - the switch question says so).
    Add-L2GitLost $Root $st.Upd "$($st.GitUse.Source)"
    # 30.12 (owner's word): the branches that do not know the database of this folder (Add-L2DbLost - the switch question says so).
    Add-L2DbLost $Root $st.Upd $st.LocalDb
  }
  # 03.12 (owner's quiz): the copies of the bots' world for step 9 (Get-L2WorldState of setup\00_wizard_world.ps1).
  $worldSeen = Get-L2WorldState $Root
  $st.WorldCopies = $worldSeen.Copies
  $st.LeaveCopies = $worldSeen.Leave
  # 04.12 (owner's quiz): the files of this window changed on disk since its start (Test-L2WizardStale of setup\00_wizard.ps1).
  $st.WizardStale = [bool](Test-L2WizardStale)
  return $st
}

# ---------------------------------------------------------------- the steps
# Kind: run (start the file), folder (open in Explorer), confirm (ask $question Yes / No first, then run); 03.12: world (a switch to
# an older branch - New-L2SwitchDialog), restore (New-L2RestoreDialog); 10.12: open (a local address or a file by its program, no wait).
function New-L2Action {
  param($label, $file, $arguments, $kind, $question)
  return @{ Label = $label; File = $file; Args = $arguments; Kind = $kind; Question = $question }
}
# 03.12: $stateText (optional) - what the list, -Check and the title on the right show instead of the status word (step 9: the branch).
function New-L2Step {
  param($id, $status, $lines, $actions, $logName, $stateText = '')
  return [pscustomobject]@{ Id = $id; Title = (T "s_$id"); Status = $status; Lines = @($lines); Actions = @($actions); Log = $logName; StateText = "$stateText" }
}

# The state column of the list and of -Check: the state text of the step, else the status word.
function Get-L2StateWord {
  param($step)
  if ($step.StateText) { return $step.StateText }
  return (T "st_$($step.Status)")
}

# The title on the right: "<step> - now <state text>" (step 9), else "<step> - <status word>". A blocked step or one to fix: its
# state text carries the status word already - no "now" (the heading fits the smallest window, 03.12).
function Get-L2StepHeading {
  param($step)
  if ($step.StateText -and ($step.Status -in 'blocked', 'fix')) { return "$($step.Title) - $($step.StateText)" }
  if ($step.StateText) { return "$($step.Title) - $(T 'upd_title_now' $step.StateText)" }
  return "$($step.Title) - $(T "st_$($step.Status)")"
}

# 03.12 (owner's quiz): the short state of step 9 - the branch code / name and how fresh it is: "dev . up to date", "dev . newer: 3",
# "dev . newer out", "dev" (the main repository did not answer), "from ZIP", "feature/x", "commit abc1234"; a blocked / fix step adds
# its status word instead of the freshness. '' - nothing known about the branch (no git, a broken .git, another owner): the status word.
function Get-L2UpdStateText {
  param($upd, $status)
  if ((-not $upd) -or $upd.Broken -or $upd.Owner) { return '' }
  $fresh = ''
  if ($upd.Zip) { $label = T 'upd_state_zip' }
  elseif ($upd.Branch) {
    $label = $upd.Branch
    if (($upd.Branch -cin $UpdateBranches) -and $upd.Heads) {
      if ($upd.Latest) { $fresh = T 'upd_state_latest' }
      elseif ($upd.Newer -and ($upd.Count -gt 0)) { $fresh = T 'upd_state_newer_n' $upd.Count }
      elseif ($upd.Newer) { $fresh = T 'upd_state_newer' }
    }
  }
  elseif ($upd.Sha) { $label = T 'upd_state_detached' (Get-L2ShortSha $upd.Sha) }
  else { return '' }
  if ($status -in 'blocked', 'fix') { $fresh = T "st_$status" }
  if ($fresh) { return (T 'upd_state' $label $fresh) }
  return $label
}

# 03.12: what the window title adds - "branch dev . 132a23f", "install from a ZIP", "commit abc1234"; '' - no git or nothing known.
function Get-L2TitleTail {
  param($upd)
  if ((-not $upd) -or $upd.Broken -or $upd.Owner) { return '' }
  if ($upd.Zip) { return (T 'title_zip') }
  if ($upd.Branch -and $upd.Sha) { return (T 'title_branch' $upd.Branch (Get-L2ShortSha $upd.Sha)) }
  if ($upd.Sha) { return (T 'title_detached' (Get-L2ShortSha $upd.Sha)) }
  return ''
}

# 30.12 (owner's quiz): whole GB of the PC, as setup\21_server_memory.ps1 counts them; 0 - Windows did not say. Asked once: it does not change.
function Get-L2RamGb {
  param()
  if (-not $script:RamGb) {
    $script:RamGb = 0
    try { $script:RamGb = [int][math]::Floor((Get-CimInstance Win32_ComputerSystem -ErrorAction Stop).TotalPhysicalMemory / 1GB) } catch { }
  }
  return $script:RamGb
}

# The sizes of the buttons: step 21 leaves 8 GB to Windows, the models and the game (the same bound is there). Memory not known - all.
function Get-L2MemorySizes {
  param([int]$RamGb)
  return @(6, 8, 12, 16 | Where-Object { ($RamGb -le 0) -or ($_ -le [math]::Max(2, $RamGb - 8)) })
}

function Get-L2Steps {
  param($st)
  $steps = @()

  # 1. Build
  $lines = @(); $acts = @()
  if ($st.CoreUnfit) {
    $status = 'fix'; $lines += (T 'build_core_unfit')
    if ($st.ServerRunning) { $lines += (T 'server_running') }
    else { $acts += (New-L2Action (T 'a_build') (Join-Path $Setup '01_setup.bat') '' 'run') }
  }
  elseif ($st.Jdk -and $st.Ant -and $st.Zip) { $status = 'done'; $lines += (T 'build_done') }
  else {
    $status = 'ready'; $miss = @()
    if (-not $st.Jdk) { $miss += 'JDK 27' }
    if (-not $st.Ant) { $miss += 'Apache Ant' }
    if (-not $st.Zip) { $miss += 'L2J Mobius (build)' }
    $lines += (T 'build_miss' ($miss -join ', '))
    if ($st.PathBad) { $status = 'blocked'; $lines += (T 'build_path' $Root) }
    if (-not $st.Git) { $lines += (T 'build_git') }
    if ($status -eq 'ready') { $lines += (T 'build_need'); $acts += (New-L2Action (T 'a_build') (Join-Path $Setup '01_setup.bat') '' 'run') }; if (-not $st.Git) { $acts += (New-L2Action (T 'a_git') (Join-Path $Setup '28_git.bat') '' 'run') }
  }
  # 14.12 (owner's quiz): the Git in use is the MinGit of the project (step 28, tools\git) - said in every status.
  if ($st.Git -and ($st.GitUse.Source -eq 'project')) { $lines += (T 'git_project') }
  $steps += (New-L2Step 'build' $status $lines $acts (Get-L2NewerLog '01_setup.log' '28_git.log'))

  # 2. Database (24.12, owner's quiz "move the Database step out"): Get-L2DbStep of setup\00_wizard_db.ps1 - the servers of the
  # system, step 32 for a new folder, the mark of the local database; the state $st.Db / DbRec / LocalDb of Get-L2State.
  $steps += (Get-L2DbStep $st)

  # 3. Geodata
  $lines = @(); $acts = @()
  if ($st.Geo -gt 0) { $status = 'done'; $lines += (T 'geo_done' $st.Geo); if ($st.Geo -lt 139) { $lines += (T 'geo_few') } }
  elseif (-not $st.Server) { $status = 'blocked'; $lines += (T 'geo_need_server') }
  elseif ($st.SrcL2j -gt 0) { $status = 'ready'; $lines += (T 'geo_src_l2j' $st.SrcL2j); $acts += (New-L2Action (T 'a_geo') (Join-Path $Setup '06_geodata.bat') '' 'run') }
  elseif ($st.SrcL2d -gt 0) { $status = 'ready'; $lines += (T 'geo_src_l2d' $st.SrcL2d); $acts += (New-L2Action (T 'a_geo_conv') (Join-Path $Setup '06b_convert_l2d.bat') '' 'run') }
  else { $status = 'blocked'; $lines += (T 'geo_none') }
  $acts += (New-L2Action (T 'a_geo_folder') (Join-Path $Root 'geodata_src') '' 'folder')
  $steps += (New-L2Step 'geo' $status $lines $acts '06_geodata.log')

  # 4. Bots
  $lines = @(); $acts = @()
  # 03.12: done only when the project is as the record of the build says; no record (a build of an older step 09), a record that
  # cannot be used, changed files - a line and the build button (a state without Build counts as not the same).
  $build = $st.Build
  $buildSame = [bool]($build -and ($build.State -eq 'same'))
  if (-not ($st.Zip -and $st.Server)) { $status = 'blocked'; $lines += (T 'bots_need') }
  elseif ($st.BotsLogOk -and $st.Kb -and $buildSame) { $status = 'done'; $lines += (T 'bots_done') }
  else {
    if ($build -and ($build.State -eq 'bad')) { $lines += (T 'bots_badrecord' $build.Why) }
    elseif ($build -and ($build.State -eq 'none') -and $st.BotsLogOk) { $lines += (T 'bots_norecord') }
    elseif ($build -and ($build.State -eq 'changed')) {
      $changedFiles = @($build.Changed)
      $shownFiles = (@($changedFiles | Select-Object -First 3) -join ', ')
      if ($changedFiles.Count -gt 3) { $shownFiles += ', ...' }
      $lines += (T 'bots_changed' $changedFiles.Count $shownFiles)
    }
    $lines += (T 'bots_ready')
    if ($st.CoreUnfit) { $lines += (T 'h_core') }
    if ($st.ServerRunning) { $status = 'blocked'; $lines += (T 'server_running') }
    else { $status = 'ready'; $acts += (New-L2Action (T 'a_bots') (Join-Path $Setup '09_build_bots.bat') '' 'run') }
  }
  # 10.12 (owner's quiz): the quest help of l2db.ru (step 12) and Python for it - in every status, the status does not depend on them;
  # no Python 3 (or only the Microsoft Store alias): step 12 installs one by step 27, so the button asks first.
  $lines += (T 'bots_l2db' ([int]$st.L2db))
  $pyState = if ($st.Py) { "$($st.Py.State)" } else { 'none' }
  if ($pyState -eq 'ok') { $lines += (T 'bots_py_yes' $st.Py.Version) } elseif ($pyState -eq 'old') { $lines += (T 'bots_py_old' $st.Py.Version) } else { $lines += (T 'bots_py_no') }
  if ($pyState -in 'ok', 'old') { $acts += (New-L2Action (T 'a_l2db') (Join-Path $Setup '12_l2db_import.bat') '' 'run') }
  else { $acts += (New-L2Action (T 'a_l2db') (Join-Path $Setup '12_l2db_import.bat') '' 'confirm' (T 'q_l2db_python')) }
  $steps += (New-L2Step 'bots' $status $lines $acts (Get-L2NewerLog '09_build_bots.log' '12_l2db_import.log'))

  # 5. Language model
  $lines = @(); $acts = @()
  if ($st.LlmBin -and $st.Model4) {
    $status = 'done'; $lines += (T 'llm_done')
    if ($st.Model8) { $lines += (T 'llm_8b_yes') }
    else { $lines += (T 'llm_8b_no'); $acts += (New-L2Action (T 'a_llm8') (Join-Path $Setup '11_llm_8b.bat') '' 'run') }
  }
  else { $status = 'ready'; $lines += (T 'llm_need'); $acts += (New-L2Action (T 'a_llm') (Join-Path $Setup '08_llm.bat') '' 'run') }
  $steps += (New-L2Step 'llm' $status $lines $acts '08_llm.log')

  # 6. Voice and companions (10.12, owner's quiz; 14.12, owner's quiz: right under the language model, was the last):
  # Get-L2VoiceStep of setup\00_wizard_voice.ps1, the state $st.Voice of Get-L2State.
  $steps += (Get-L2VoiceStep $st)

  # 7. Client
  $lines = @(); $acts = @()
  if (-not $st.Client) { $status = 'blocked'; $lines += (T 'client_none'); $acts += (New-L2Action (T 'a_client_folder') (Join-Path $Root 'client') '' 'folder') }
  else {
    if ($st.Hosts) { $status = 'done'; $lines += (T 'client_done') }
    else { $status = 'ready'; $lines += (T 'client_ready'); $acts += (New-L2Action (T 'a_client') (Join-Path $Setup '03_client.bat') '' 'run') }
    # 03.12 (owner's quiz): Fire.dll (step 22) - "need" makes a done step "fix"; the button only while the game is closed.
    $fire = $st.Fire
    $fireState = if ($fire) { "$($fire.State)" } else { '' }
    if ($fireState -eq 'need') {
      if ($st.Hosts) { $status = 'fix' }
      $lines += (T 'client_fire_need')
      if ($st.GameRunning) { $lines += (T 'client_fire_game') }
      else { $acts += (New-L2Action (T 'a_fire') (Join-Path $Setup '22_client_fire_dll.bat') '' 'run') }
    }
    elseif ($fireState -eq 'patched') {
      $lines += (T 'client_fire_patched')
      if ($st.GameRunning) { $lines += (T 'client_fire_game') }
      else { $acts += (New-L2Action (T 'a_fire_undo') (Join-Path $Setup '22_client_fire_dll_undo.bat') '' 'confirm' (T 'q_fire_undo')) }
    }
    elseif ($fireState -eq 'nosleep') { $lines += (T 'client_fire_nosleep') }
    elseif ($fireState -eq 'clean') { $lines += (T 'client_fire_ok') }
    elseif ($fireState -in 'nofile', 'bad') { $lines += (T 'client_fire_bad' "$($fire.Why)") }
    # 16.12 (owner's decision): Russian chat (step 26; setup\26_client_ru_state.ps1) - at will, the status of the step never depends on it.
    $ruPart = Get-L2ClientRuPart -View $st.Ru -GameRunning $st.RuGame -PageUrl "$($st.Voice.PageUrl)"
    $lines += $ruPart.Lines; $acts += $ruPart.Acts
  }
  # The log of the step is the newest of 03_client.log, 22_client_fire_dll.log (03.12) and 26_client_ru.log (16.12): of the last button.
  $steps += (New-L2Step 'client' $status $lines $acts (Get-L2NewerLog (Get-L2NewerLog '03_client.log' '22_client_fire_dll.log') '26_client_ru.log'))

  # 8. Launch
  $lines = @(); $acts = @()
  if (-not ($st.Server -and $st.DbLogOk -and $st.BotsLogOk)) { $status = 'blocked'; $lines += (T 'play_need') }
  else {
    $status = 'info'; $lines += (T 'play_hint')
    # 03.12: an out-of-date build only warns - the status and the server button stay (the owner's quiz).
    if ($st.BotsLogOk -and (-not $buildSame)) { $lines += (T 'play_stale') }
    $lines += $(if ($st.LlmAnswers) { T 'play_llm_on' } else { T 'play_llm_off' })
    $lines += $(if ($st.ServerRunning) { T 'play_server_on' } else { T 'play_server_off' })
    if ($st.LlmBin -and -not $st.LlmAnswers) { $acts += (New-L2Action (T 'a_models') (Join-Path $Root 'llm\start_llm.bat') '' 'run') }
    if (-not $st.ServerRunning) { $acts += (New-L2Action (T 'a_server') (Join-Path $Root 'start_server.bat') '' 'run') }
    if ($st.Client) { $acts += (New-L2Action (T 'a_game') (Join-Path $Root 'client\system\l2.exe') '' 'run') }
    $acts += (New-L2Action (T 'a_gm') (Join-Path $Setup '05_admin.bat') '' 'run')
    # Memory of the Game server: what it has, what that means in bots, and the buttons to change it (server stopped only).
    if ($st.Oom) { $lines += (T 'play_oom') }
    if ($st.HeapGb -gt 0) { $lines += (T 'mem_now' $st.HeapGb ([math]::Max(0, [int](($st.HeapGb - 1.5) * 60)))) }
    $lines += (T 'mem_guide')
    $sizes = @(Get-L2MemorySizes ([int]$st.RamGb))
    # 30.12: no button for more is no mistake of the wizard - the PC has no more to give.
    if (($st.HeapGb -gt 0) -and ($st.HeapGb -lt 16) -and (@($sizes | Where-Object { $_ -gt $st.HeapGb }).Count -eq 0)) { $lines += (T 'mem_none') }
    if (-not $st.ServerRunning) {
      foreach ($size in $sizes) { if ($size -ne $st.HeapGb) { $acts += (New-L2Action (T 'a_mem' $size) (Join-Path $Setup '21_server_memory.bat') "-Gb $size" 'run') } }
    }
  }
  $steps += (New-L2Step 'play' $status $lines $acts '05_admin.log')

  # 9. Update from the main repository (setup\23_update)
  $lines = @(); $acts = @()
  $upd = $st.Upd
  # 14.12 (owner's quiz): no Git does not block - step 23 downloads MinGit itself (step 28); the button does it now.
  if (-not $st.Git) { $status = 'info'; $lines += (T 'build_git'); $acts += (New-L2Action (T 'a_git') (Join-Path $Setup '28_git.bat') '' 'run') }
  else {
    $nowLabel = T 'upd_from_zip'
    if ($upd.Zip) { $lines += (T 'upd_now_zip') }
    elseif ($upd.Broken) { $lines += (T 'upd_broken' $upd.Broken) }
    elseif ($upd.Owner) { $lines += (T 'upd_owner') }
    elseif ($upd.Branch -cin $UpdateBranches) {
      $nowLabel = "$(T "br_$($upd.Branch)") ($($upd.Branch))"
      $lines += (T 'upd_now_branch' (T "br_$($upd.Branch)") $upd.Branch (Get-L2ShortSha $upd.Sha))
    }
    elseif ($upd.Branch) { $nowLabel = $upd.Branch; $lines += (T 'upd_now_work' $upd.Branch (Get-L2ShortSha $upd.Sha)) }
    else { $nowLabel = Get-L2ShortSha $upd.Sha; $lines += (T 'upd_now_detached' (Get-L2ShortSha $upd.Sha)) }
    if ($upd.Failed) { $lines += (T 'ui_error' $upd.Failed) }
    if (-not $upd.Heads) { $lines += (T 'upd_check_failed') }
    else {
      if ($upd.Latest) { $lines += (T 'upd_latest') }
      elseif ($upd.Newer -and ($upd.Count -gt 0)) { $lines += (T 'upd_newer_n' $upd.Count) }
      elseif ($upd.Newer) { $lines += (T 'upd_newer') }
      $tips = @()
      $oldBranches = @()
      foreach ($branchName in $UpdateBranches) {
        $tip = $upd.Heads[$branchName]
        if (-not $tip) { $tips += (T 'upd_tip_none' (T "br_$branchName") $branchName); continue }
        $tipText = T 'upd_tip' (T "br_$branchName") $branchName (Get-L2ShortSha $tip)
        if ($upd.NoUpdater -contains $branchName) { $tipText += (T 'upd_tip_old'); $oldBranches += "$(T "br_$branchName") ($branchName)" }
        $tips += $tipText
      }
      $lines += (T 'upd_tips' ($tips -join '; '))
      # 03.12 (owner's quiz): such a branch gets no button below - the line says why, next to the branches (review: not under the fold).
      if ($oldBranches.Count -gt 0) { $lines += (T 'upd_no_switch' ($oldBranches -join ', ')) }
    }
    $lines += (T 'upd_hint')
    $before = $st.UpdBefore
    if ($before) {
      $wasLabel = if ($before.branch -eq 'none') { T 'upd_from_zip' } else { "$($before.branch) $(Get-L2ShortSha $before.commit)" }
      $lines += (T 'upd_before' $wasLabel $before.time "$($before.backup)\aibots_data")
    }
    # The pointer while step 23 runs is the run going on now, not a stopped one. A stopped run with a broken .git: its files go back
    # first (step 23 puts them back before it looks at .git) - the button is there until restored=files.
    $pending = $st.UpdPending -and (-not $st.UpdRunning)
    $undoBat = Join-Path $Setup '23_update_undo.bat'
    if ($st.UpdRunning) { $lines += (T 'upd_running') }
    elseif ($pending -and $upd.Broken -and $st.UpdRestored) { $lines += (T 'upd_broken_pending') }
    elseif ($pending -and $upd.Broken) { $lines += (T 'upd_broken_pending_files') }
    elseif ($pending -and $st.UpdRestored) { $lines += (T 'upd_pending_git') }
    elseif ($pending) { $lines += (T 'upd_pending') }
    $lines += (T 'upd_check_every')
    if ($st.ServerRunning) { $status = 'blocked'; $lines += (T 'server_running') }
    elseif ($pending -and $upd.Broken -and (-not $st.UpdRestored)) {
      $status = 'fix'
      $acts += (New-L2Action (T 'a_upd_pending') $undoBat '' 'confirm' (T 'q_upd_pending'))
    }
    elseif ($upd.Owner -or $upd.Broken) { $status = 'blocked' }
    else {
      $status = if ($upd.Latest) { 'done' } elseif ($upd.Newer) { 'ready' } else { 'info' }
      $updateBat = Join-Path $Setup '23_update.bat'
      # 03.12 (owner's quiz): a branch whose downloaded tip has no setup/23_update.ps1 gets no button (step 23 would refuse it) -
      # the line upd_no_switch names such branches instead. Before the first download nothing is known: the button stays.
      foreach ($branchName in $UpdateBranches) {
        $toLabel = "$(T "br_$branchName") ($branchName)"
        if ($upd.NoUpdater -contains $branchName) { continue }
        if ((-not $upd.Zip) -and ($upd.Branch -ceq $branchName)) { $acts += (New-L2Action (T 'a_upd_update' $toLabel) $updateBat "-Branch $branchName" 'run') }
        # 03.12 (owner's quiz): an older branch (or one not known, with a copy made when leaving it) asks about the bots' world too.
        else { $acts += (Get-L2SwitchAction $branchName $toLabel $nowLabel $updateBat $upd $(if ($st.LeaveCopies) { $st.LeaveCopies[$branchName] })) }
      }
      if ($pending) {
        # A run stopped in the middle: the undo button only puts its files back (one press - one action), the question says so.
        $acts += (New-L2Action (T 'a_upd_pending') $undoBat '' 'confirm' (T 'q_upd_pending'))
      } elseif ($before) {
        $wasLabel = if ($before.branch -eq 'none') { T 'upd_from_zip' } else { "$($before.branch) $(Get-L2ShortSha $before.commit)" }
        $acts += (New-L2Action (T 'a_upd_undo') $undoBat '' 'confirm' (T 'q_upd_undo' $wasLabel "$($before.backup)\aibots_data"))
      }
      # 03.12 (owner's quiz): the bots' data back from a whole copy (23_update.bat -RestoreWorld) - not while step 23 runs.
      $acts += @(Get-L2RestoreActs $st $updateBat)
    }
  }
  $steps += (New-L2Step 'update' $status $lines $acts '23_update.log' (Get-L2UpdStateText $st.Upd $status))
  # 04.12 (owner's quiz): the files of this window changed on disk - its old code starts no step (step 23 of another version may not
  # know the arguments of its buttons): no button anywhere, the first line names the wizard to open again; the states stay.
  if ($st.WizardStale) {
    $staleLine = T 'wizard_stale' (Get-L2WizardName $Setup)
    foreach ($step in $steps) { $step.Actions = @(); $step.Lines = @($staleLine) + @($step.Lines) }
  }
  return $steps
}

# The end of a step's log and what it means in plain words.
function Get-L2LogView {
  param($logName)
  $file = Join-Path $Logs $logName
  if (-not (Test-Path -LiteralPath $file)) { return @{ File = $file; Hints = @((T 'h_nolog')); Tail = '' } }
  $content = Read-L2Text $file
  if ($null -eq $content) { return @{ File = $file; Hints = @((T 'h_busy')); Tail = '' } }
  $hints = @()
  # 02.12: the LAST end line counts - a refused second run of step 23 adds its own line to the log of the running one.
  $marks = [regex]::Matches($content, 'SETUP \d+\w*(?: UNDO)? (?:FINISHED|FAILED: ([^\r\n]+))')
  if ($marks.Count -gt 0) {
    $lastMark = $marks[$marks.Count - 1]
    if ($lastMark.Groups[1].Success) { $hints += (T 'h_failed' $lastMark.Groups[1].Value) } else { $hints += (T 'h_finished') }
    if ($lastMark.Value -match 'Another update is running') { $hints += (T 'h_upd_busy') }
  }
  $tail = (($content -split "`r?`n") | Select-Object -Last 40) -join "`r`n"
  # A run that could not put its files back fully: only that hint - the others say "the folder is as it was", untrue then.
  $exclusive = [ordered]@{ 'putting the files back is not finished' = 'h_upd_putback'; 'git metadata cannot be restored' = 'h_upd_git_broken'; 'git could not be set' = 'h_upd_git_set'
    'the files are back by manifest\.txt, but git is not touched' = 'h_upd_tx_broken' }
  foreach ($pattern in $exclusive.Keys) { if ($content -match $pattern) { return @{ File = $file; Hints = @($hints + (T $exclusive[$pattern])); Tail = $tail } } }
  if ($content -match "Git is not installed|'git' is not recognized") { $hints += (T 'h_nogit') }
  if ($content -match 'has a space in its path|non-English letters in its path|inside Program Files') { $hints += (T 'h_path') }
  if ($content -match 'mysql\.exe not found') { $hints += (T 'h_db_notfound') }
  if ($content -match 'Root login failed|Could not log in as root') { $hints += (T 'h_root') }
  if ($content -match 'SETUP 32( UNDO)? FAILED') { $hints += (T 'h_local_db') }  # 24.12: step 32, its undo or its start with the server
  if ($content -match 'Server is running') { $hints += (T 'h_running') }
  if ($content -match 'another version of the Mobius core') { $hints += (T 'h_core') }
  elseif ($content -match 'anchor not found') { $hints += (T 'h_anchor') }
  if ($content -match 'Ant build failed|BUILD FAILED') { $hints += (T 'h_build') }
  if ($content -match 'Download failed|size mismatch|could not be resolved|Unable to connect') { $hints += (T 'h_download') }
  if ($content -match 'Build zip not found|is not unpacked yet') { $hints += (T 'h_nosource') }
  # Step 23 (update): its stops change nothing - what to do about each.
  # The log of an undo ends with SETUP 23 UNDO - its hints differ (the files are back already; no advice to commit).
  $undoLog = $content -match 'SETUP 23 UNDO (FINISHED|FAILED)'
  if ($content -match 'Local changes in tracked files') { $hints += $(if ($undoLog) { T 'h_upd_local_undo' } else { T 'h_upd_local' }) }
  if ($content -match 'dubious ownership') { $hints += (T 'h_upd_owner' ($Root -replace '\\', '/')) }
  if ($content -match 'step 09 failed') { $hints += $(if ($undoLog) { T 'h_upd_09_undo' } else { T 'h_upd_09' }) }
  if ($content -match 'Files held by a program') { $hints += $(if ($undoLog) { T 'h_upd_held_undo' } else { T 'h_upd_held' }) }
  # The other stops of step 23 and the lock refusals of 23 / 09: one hint for each (the keys are in 00_wizard_text.json).
  $stepHints = [ordered]@{ 'has commits of its own' = 'h_upd_own'; 'has no setup/23_update\.ps1' = 'h_upd_noupd'; 'putting the files back is not finished' = 'h_upd_putback'
    'Nothing to undo' = 'h_upd_nothing'; 'nothing else was undone' = 'h_upd_rollback_only'; 'Step 09 \(build\) is running' = 'h_upd_09_busy'; 'Another build is running' = 'h_09_busy'
    'Step 23 \(update\) is running' = 'h_09_upd'; 'Another git program works in the project folder' = 'h_upd_gitlock'; 'Too many leftover files' = 'h_upd_extra'
    'has no \.gitignore' = 'h_upd_noignore'; 'Delete setup\\logs\\23_update_pending\.txt' ='h_upd_pending_lost'; 'has no manifest\.txt' = 'h_upd_oldbackup'
    '23_update_before\.txt could not be removed' = 'h_upd_record_held'; 'FAILED: cannot move ' = 'h_upd_cannot_move'
    'git metadata cannot be restored' = 'h_upd_git_broken'; '\.git is missing, but the undo was not done' = 'h_upd_zip_nogit'
    'is open in another folder of this git' = 'h_upd_worktree'; 'A link \(a junction or a symbolic link\) is on the way' = 'h_upd_link'
    "returning the bots' data (from [^\r\n]+? )?stopped( in the middle)?:" = 'h_world_stopped' }
  foreach ($pattern in $stepHints.Keys) { if ($content -match $pattern) { $hints += (T $stepHints[$pattern]) } }
  return @{ File = $file; Hints = $hints; Tail = $tail }
}
