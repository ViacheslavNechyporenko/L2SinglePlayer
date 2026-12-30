# Step 00: the setup wizard - one window instead of a dozen .bat files run in an order only the README knows (02.12: it was
# setup\20_wizard; now first in the list, next to 00_check).
# Shows the steps of the installation in order, and for each: what is there already, what is missing, what to press, and what the
# step's log said in plain words. It installs nothing itself: every button starts the author's own step (setup\NN_*.bat) in its own
# console window - passwords are typed there, admin rights are asked there, logs go to setup\logs as always.
# Read-only checks: files of the project, Windows services and registry keys of MariaDB (step 19), the hosts file, the port in the
# URL line of the game server's database config (never the password), running java / the chat model's port; 24.12 - the mark of the
# local database of the folder (step 32, database\local_db.json) and whether its mariadbd runs. Step 2 "Database" - setup\00_wizard_db.ps1.
#  00_wizard.bat            the window (Russian or English - the button in the corner; remembered in logs\00_wizard_lang.txt)
#  00_wizard.ps1 -Check     no window: the same steps and states as text (for a report or a quick look)
#  00_wizard.ps1 -SmokeTest the window is built, every step and both languages are shown once, then it closes by itself (03.12: at the
#                           first and the smallest size of the window every button must be wholly visible; no git ls-remote;
#                           04.12: and the view of a window whose files changed on disk - no button, the line seen whole)
# 04.12 (owner's quiz): the window remembers its files at its start (Get-L2WizardPrint); when a step has changed them on disk (an
# update, a switch to another branch, an undo), the buttons of the steps are hidden and the window asks to be opened again.
# 02.12: step 9 "Update" - the branch and commit of the project, whether the main repository has newer (git ls-remote, at most once in
# 10 minutes, the Check button asks again), buttons for its three branches (setup\23_update.bat -Branch ...) and the undo (23_update_undo.bat).
# While step 23 or step 09 runs (setup\logs\23_update.lock / 09_build_bots.lock held - from this window or not), every button but
# "open a folder" waits; the locks are probed at the click.
# 02.12 (round 6): this file is the window and its buttons; the state of the PC, the steps, the texts (T), the log view and the locks
# are in setup\00_wizard_steps.ps1 (dot-sourced below). 10.12 (owner's quiz): step 6 "Voice and companions" - setup\00_wizard_voice.ps1.
param([switch]$Check, [switch]$SmokeTest, [string]$Lang = '')
$ErrorActionPreference = 'Continue'
$Setup = $PSScriptRoot
$Root  = Split-Path -Parent $Setup
$Logs  = Join-Path $Setup 'logs'
# The main repository of the project (the same default as -RepoUrl of setup\23_update.ps1) and its branches in the order of the buttons.
$UpdateRepo = 'https://github.com/ViacheslavNechyporenko/L2SinglePlayer.git'
$UpdateBranches = @('main', 'stage', 'dev')
$script:RemoteHeads = $null
$script:RemoteAt = $null
# 03.12: the hashes of the inputs of a build already computed ("<full path>|<length>|<ticks>" -> sha) - Compare-L2BuildRecord at every
# refresh of the window hashes a file only once per state of it.
$script:HashMemo = @{}
# 03.12: the state of client\system\Fire.dll by the length / time of Fire.dll, nosleep.dll there or not, the length / time of its backup -
# Get-L2FireView parses the PE again only when one of them changes.
$script:FireMemo = @{}
# 16.12 (owner's decision): the state of Russian chat of the client (step 26) by the length / time of its files - Get-L2ClientRuView.
$script:RuMemo = @{}
# 03.12: whether a downloaded tip of a branch is ahead of HEAD or not ("<head>|<tip>" -> Age, Behind; Get-L2UpdateState) - two commits
# never change their relation, git is asked once per pair.
$script:AgeMemo = @{}
# 14.12 (owner's quiz): whether a downloaded tip looks at the MinGit of tools\git ("<tip>" -> $true / $false; Get-L2TipKnowsGit) and
# whether a new window finds a Git of its own ($null - not asked; dropped by the Check button) - 00_wizard_world.ps1, Add-L2GitLost.
$script:TipGitMemo = @{}
$script:NewWindowGitMemo = $null
# 10.12 (owner's quiz): Python of this PC for step 4 (Get-L2PyView: @{ Key; At; View }, dropped by the Check button) and the count of
# the quests of kb\l2db_quests.json by its length / time ("<full path>|<length>|<ticks>" -> count; Get-L2L2dbCount).
$script:PyMemo = $null
$script:L2dbMemo = @{}

# 04.12 (owner's quiz): the print of the files this window loads at its start - this file and the ones dot-sourced or read below
# (UpdateWizardTest checks that the list matches them). A step may replace them (step 23: an update, a switch to another branch, an
# undo): the window then keeps its old code, so it hides the buttons of the steps and asks to open the wizard again. SHA-256 of each
# file with CRLF read as LF - a change of the line ends only (a ZIP install becoming a git copy, ADR-0020 / ADR-0024) is no change;
# 'none' - no such file, 'unreadable' - it could not be read. One string: two prints are compared with -cne.
function Get-L2WizardPrint {
  param($SetupDir)
  $latin = [Text.Encoding]::GetEncoding(28591)
  $hasher = [Security.Cryptography.SHA256]::Create()
  $printParts = @()
  try {
    # In the order of loading, this file last.
    foreach ($partName in '19_find_mariadb.ps1', '00_wizard_text.json', '00_wizard_steps.ps1', '09_build_record.ps1', '22_client_fire_pe.ps1', '26_client_ru_state.ps1', '27_python_find.ps1', '28_git_find.ps1', '32_local_db_lib.ps1', '00_wizard_db.ps1', '23_world.ps1', '00_wizard_world.ps1', '00_wizard_voice.ps1', '00_wizard.ps1') {
      $partFile = Join-Path $SetupDir $partName
      $mark = 'none'
      if (Test-Path -LiteralPath $partFile -PathType Leaf) {
        $mark = 'unreadable'
        # Shared access, three tries (as Read-L2Text): a file another program writes right now is still read.
        for ($attempt = 0; $attempt -lt 3; $attempt++) {
          $stream = $null
          try {
            $stream = New-Object IO.FileStream($partFile, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
            $content = New-Object IO.MemoryStream
            $stream.CopyTo($content)
            # Latin-1 maps every byte to one char and back: only the CRLF pairs change.
            $flat = $latin.GetBytes($latin.GetString($content.ToArray()).Replace("`r`n", "`n"))
            $mark = [BitConverter]::ToString($hasher.ComputeHash($flat)).Replace('-', '')
            break
          } catch { Start-Sleep -Milliseconds 150 } finally { if ($stream) { $stream.Dispose() } }
        }
      }
      $printParts += "$partName=$mark"
    }
  } finally { $hasher.Dispose() }
  return ($printParts -join ';')
}

# 04.12 (owner's quiz): whether the files of this window changed on disk since its start (Get-L2State - WizardStale). The smoke test
# never compares them; it shows the stale view only when it sets $script:ForceStale itself.
function Test-L2WizardStale {
  param()
  if ($SmokeTest) { return [bool]$script:ForceStale }
  if (-not $script:WizardPrint) { return $false }
  return ((Get-L2WizardPrint $Setup) -cne $script:WizardPrint)
}

# 04.12 (owner's quiz): the status line of a window whose files changed on disk - short: the label is one line of 520 px, 324 px in
# the smallest window (the smoke test measures it); the whole text with the name of the wizard is the first line of every step.
function Get-L2StaleStatus {
  param()
  return (T 'wizard_stale_status')
}

# Taken before the files are loaded: a file replaced while they load shows as a change, never as the state at the start (taken once
# more after the loading only when a file could not be read - below).
$script:ForceStale = $false
$script:WizardStale = $false
$script:WizardPrint = if ($SmokeTest) { '' } else { Get-L2WizardPrint $Setup }
[void][IO.Directory]::CreateDirectory($Logs)
. (Join-Path $Setup '19_find_mariadb.ps1')

# ---------------------------------------------------------------- texts (setup\00_wizard_text.json: "ru" and "en")
$AllText = ConvertFrom-Json ([IO.File]::ReadAllText((Join-Path $Setup '00_wizard_text.json'), [Text.Encoding]::UTF8))
$CfgFile = Join-Path $Logs '00_wizard_lang.txt'
# The language chosen in the window of setup\20_wizard (the name of the wizard before 02.12).
$OldCfgFile = Join-Path $Logs '20_wizard_lang.txt'
if (-not $Lang -and (Test-Path -LiteralPath $CfgFile)) { $Lang = ([IO.File]::ReadAllText($CfgFile)).Trim() }
elseif (-not $Lang -and (Test-Path -LiteralPath $OldCfgFile)) { $Lang = ([IO.File]::ReadAllText($OldCfgFile)).Trim() }
if ($Lang -notin 'ru', 'en') { $Lang = if ([Globalization.CultureInfo]::CurrentUICulture.TwoLetterISOLanguageName -eq 'ru') { 'ru' } else { 'en' } }

# ---------------------------------------------------------------- what is on the disk (read-only)
# 01.12: a file another program writes right now (the log of a step that still runs, error0.log of a running server) is read
# with shared access - [IO.File]::ReadAllText asks for a file nobody writes and threw "being used by another process", which
# ended in the .NET "Unhandled exception" window. $null - no such file, or it could not be read at all (held exclusively).
function Read-L2Text {
  param($file)
  if (-not $file -or -not (Test-Path -LiteralPath $file)) { return $null }
  for ($attempt = 0; $attempt -lt 3; $attempt++) {
    $stream = $null
    try {
      $stream = New-Object IO.FileStream($file, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
      $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::UTF8, $true)
      return $reader.ReadToEnd()
    } catch { Start-Sleep -Milliseconds 150 } finally { if ($stream) { $stream.Dispose() } }
  }
  return $null
}

# 10.12 (owner's quiz): Python of this PC for step 4 (Get-L2PythonState of setup\27_python_find.ps1): @{ State = ok | old | store |
# none; Version; Path }. The window builds its view many times (the smoke test more than ten) - the answer is kept in $script:PyMemo
# while its stamp is the same: the length / time of the record of step 27 and of the logs of steps 27 and 12 (a run of step 12 or 27,
# from this window or not, changes them - the view after it asks again). Asked again after 60 s anyway (a Python installed by hand)
# and after the Check button (it drops the memo and the answers of the probed files). Never throws: a failure is 'none', not kept.
function Get-L2PyView {
  param()
  $stamps = foreach ($partPath in (Get-L2PyStatePath $Setup), (Join-Path $Logs '27_python.log'), (Join-Path $Logs '12_l2db_import.log')) {
    if (Test-Path -LiteralPath $partPath -PathType Leaf) { $partItem = Get-Item -LiteralPath $partPath; "$($partItem.Length)/$($partItem.LastWriteTimeUtc.Ticks)" }
    else { 'none' }
  }
  $memoKey = $stamps -join '|'
  $kept = $script:PyMemo
  if (($kept -is [hashtable]) -and ($kept.Key -ceq $memoKey) -and (((Get-Date) - $kept.At).TotalSeconds -lt 60)) { return $kept.View }
  try { $seen = Get-L2PythonState } catch { return [pscustomobject]@{ State = 'none'; Version = ''; Path = '' } }
  $script:PyMemo = @{ Key = $memoKey; At = (Get-Date); View = $seen }
  return $seen
}

# 10.12 (owner's quiz): how many quests the quest help of step 12 holds - the keys of "quests" in kb\l2db_quests.json; 0 when there
# is no file, it is not JSON or has no "quests" object. Kept in $script:L2dbMemo by the length / time of the file; a file that could
# not be read (held by step 12 writing it) is not kept. Never throws.
function Get-L2L2dbCount {
  param($JsonFile)
  try {
    if (-not (Test-Path -LiteralPath $JsonFile -PathType Leaf)) { return 0 }
    $fileItem = Get-Item -LiteralPath $JsonFile
    $memoKey = "$($fileItem.FullName)|$($fileItem.Length)|$($fileItem.LastWriteTimeUtc.Ticks)"
    if (($script:L2dbMemo -is [hashtable]) -and $script:L2dbMemo.ContainsKey($memoKey)) { return $script:L2dbMemo[$memoKey] }
    $jsonText = Read-L2Text $JsonFile
    if ($null -eq $jsonText) { return 0 }
    $questCount = 0
    try {
      $parsed = ConvertFrom-Json $jsonText
      if (($parsed -is [Management.Automation.PSCustomObject]) -and ($parsed.quests -is [Management.Automation.PSCustomObject])) { $questCount = @($parsed.quests.PSObject.Properties).Count }
    } catch { $questCount = 0 }
    if ($script:L2dbMemo -is [hashtable]) { $script:L2dbMemo[$memoKey] = $questCount }
    return $questCount
  } catch { return 0 }
}

# ---------------------------------------------------------------- the state of the PC and the steps (setup\00_wizard_steps.ps1)
. (Join-Path $Setup '00_wizard_steps.ps1')
# 03.12: the record of the last build of step 09 (Compare-L2BuildRecord - step 4 "Bot module").
. (Join-Path $Setup '09_build_record.ps1')
# 03.12: the PE functions of step 22 (Get-L2FireState, Test-L2GameRunning - step 7 "Client").
. (Join-Path $Setup '22_client_fire_pe.ps1')
# 16.12 (owner's decision): Russian chat of the client - the state of step 26, its line and button (Get-L2ClientRuView / Part, step 7).
. (Join-Path $Setup '26_client_ru_state.ps1')
# 10.12 (owner's quiz): where Python 3 is (setup\27_python_find.ps1 - Get-L2PythonState, step 4 "Bot module": the l2db.ru button).
. (Join-Path $Setup '27_python_find.ps1')
# 12.12 (owner's quiz, ADR-0064; 14.12 - MinGit of tools\git): where Git is (setup\28_git_find.ps1 - Use-L2GitInPath, steps 1 "Build" and
# 8 "Update": the Download Git button; Test-L2GitInNewWindow / Test-L2GitTipKnowsProject - the paragraph of a switch, Add-L2GitLost).
. (Join-Path $Setup '28_git_find.ps1')
# 24.12 (owner's quizzes, ADR-0106): the local database of the folder (step 32: Get-L2LocalDbState, Find-L2LocalDbProcess); step 2 "Database".
. (Join-Path $Setup '32_local_db_lib.ps1')
. (Join-Path $Setup '00_wizard_db.ps1')
# 03.12 (owner's quiz): the copies of the bots' world (setup\23_world.ps1 - Get-L2WorldCopies, Get-L2LeaveCopy) and the windows of
# the switch to an older branch and of the return of the bots' data (setup\00_wizard_world.ps1).
. (Join-Path $Setup '23_world.ps1')
. (Join-Path $Setup '00_wizard_world.ps1')
# 10.12 (owner's quiz, ADR-0072): step 6 "Voice and companions" - the voice helper, its engines, the page, the guide.
. (Join-Path $Setup '00_wizard_voice.ps1')
# 04.12 (owner's quiz): a file that could not be read at the start (an antivirus scanning it) would make the window stale for good -
# the print is taken once more now that the files are loaded; a file still unreadable stays so.
if ($script:WizardPrint -match '=unreadable(;|$)') { $script:WizardPrint = Get-L2WizardPrint $Setup }

# 02.12: a step of setup\ started from the window is still running - another action must wait for it (two steps at once could
# build over an update, or update under a build). Opening a folder (10.12: or a page / a file - kind open) never waits; a server
# started from here (start_server.bat, not under setup\) does not block the steps. $HeldLocks (Get-L2HeldLocks at the click): step 23
# or 09 runs - from this window or not (a second window, the wizard opened again) - and every action but opening waits, the server too.
function Test-L2ClickBlocked {
  param($ClickAct, $RunningAct, [bool]$RunningAlive, $SetupDir, $HeldLocks)
  if ($ClickAct.Kind -in 'folder', 'open') { return $false }
  if (@($HeldLocks | Where-Object { $_ }).Count -gt 0) { return $true }
  if ((-not $RunningAlive) -or (-not $RunningAct)) { return $false }
  $setupPrefix = ([IO.Path]::GetFullPath("$SetupDir")).TrimEnd('\') + '\'
  return ([IO.Path]::GetFullPath("$($RunningAct.File)")).StartsWith($setupPrefix, [StringComparison]::OrdinalIgnoreCase)
}

# The .bat of the wizard in setup\ now (step 23 may have brought a version where it has another name); 00_wizard.bat when none.
function Get-L2WizardName {
  param($SetupDir)
  $found = Get-ChildItem -LiteralPath $SetupDir -Filter '*_wizard.bat' -File -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -First 1
  if ($found) { return $found.Name }
  return '00_wizard.bat'
}

# 10.12: kind open that started nothing (refused, or Windows has no program) says so in the status line - open_failed.
function Start-L2Action {
  param($act)
  if ($act.Kind -eq 'open') { if (-not (Start-L2OpenAction $act)) { $lblStatus.Text = (T 'open_failed' $act.Label) }; return $null }
  if ($act.Kind -eq 'folder') {
    [void][IO.Directory]::CreateDirectory($act.File)
    Start-Process -FilePath 'explorer.exe' -ArgumentList "`"$($act.File)`""
    return $null
  }
  if (-not (Test-Path -LiteralPath $act.File)) { return $null }
  $launchArgs = $act.Args
  if ($act.Kind -eq 'confirm') {
    $answer = [System.Windows.Forms.MessageBox]::Show($act.Question, (T 'title'), [System.Windows.Forms.MessageBoxButtons]::YesNo, [System.Windows.Forms.MessageBoxIcon]::Question)
    if ($answer -ne [System.Windows.Forms.DialogResult]::Yes) { return $null }
  }
  # 03.12 (owner's quiz): a switch to an older branch asks about the bots' world; the return of the bots' data asks for the copy.
  elseif ($act.Kind -eq 'world') {
    $launchArgs = Show-L2WorldDialog (New-L2SwitchDialog $act) 'Read-L2SwitchDialog'
    if (-not $launchArgs) { return $null }
  }
  elseif ($act.Kind -eq 'restore') {
    $launchArgs = Show-L2WorldDialog (New-L2RestoreDialog $act) 'Read-L2RestoreDialog'
    if (-not $launchArgs) { return $null }
  }
  # 04.12 (owner's quiz): the files of the window may have changed while the question was open (a step run elsewhere) - asked again
  # right before the start; stale - the view again, the short status line, nothing started.
  if (Test-L2WizardStale) { Update-L2View; $lblStatus.Text = (Get-L2StaleStatus); return $null }
  $launch = @{ FilePath = $act.File; WorkingDirectory = (Split-Path -Parent $act.File); PassThru = $true }
  if ($launchArgs) { $launch.ArgumentList = $launchArgs }
  return (Start-Process @launch)
}

# ---------------------------------------------------------------- no window: the steps as text
if ($Check) {
  try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }
  foreach ($step in (Get-L2Steps (Get-L2State))) {
    "`n[$(Get-L2StateWord $step)] $($step.Title)"
    foreach ($line in $step.Lines) { "    $line" }
    if ($step.Actions.Count -gt 0) { '    > ' + (($step.Actions | ForEach-Object { $_.Label }) -join ' | ') }
    foreach ($hint in (Get-L2LogView $step.Log).Hints) { "    log: $hint" }
  }
  return
}

# ---------------------------------------------------------------- the window
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()
$script:StepList = @()
$script:Running = $null
$script:RunningAct = $null
# 01.12: an error inside a click or a list selection goes to the status line, not to the .NET "Unhandled exception" window.
try {
  [System.Windows.Forms.Application]::SetUnhandledExceptionMode([System.Windows.Forms.UnhandledExceptionMode]::CatchException)
  [System.Windows.Forms.Application]::add_ThreadException({ param($source, $failure) if ($lblStatus) { $lblStatus.Text = (T 'ui_error' "$($failure.Exception.Message)") } })
} catch { }
$anchorTop = [System.Windows.Forms.AnchorStyles]::Top
$anchorBottom = [System.Windows.Forms.AnchorStyles]::Bottom
$anchorLeft = [System.Windows.Forms.AnchorStyles]::Left
$anchorRight = [System.Windows.Forms.AnchorStyles]::Right

$form = New-Object System.Windows.Forms.Form
$form.ClientSize = New-Object System.Drawing.Size(1040, 660)
# 03.12: 600 high (was 560) - the Russian step 9 with "Update: ... - current" takes four rows of buttons at the smallest width, and
# the log under them keeps its 30 px. Review 03.12: still 600 with the fifth button "Return the bots' data from a copy" (five rows in
# Russian) - the text of the step gives up height then (Set-L2ButtonRows; it scrolls), a 1366 x 768 screen at 125 % has room for it.
$form.MinimumSize = New-Object System.Drawing.Size(860, 600)
$form.StartPosition = 'CenterScreen'
$form.Font = New-Object System.Drawing.Font('Segoe UI', 9.5)

$lblSub = New-Object System.Windows.Forms.Label
$lblSub.SetBounds(12, 10, 740, 34)
$lblSub.Anchor = $anchorTop -bor $anchorLeft -bor $anchorRight

$btnRefresh = New-Object System.Windows.Forms.Button
$btnRefresh.SetBounds(768, 10, 110, 30)
$btnRefresh.Anchor = $anchorTop -bor $anchorRight
$btnRu = New-Object System.Windows.Forms.Button
$btnRu.SetBounds(888, 10, 66, 30); $btnRu.Text = 'RU'
$btnRu.Anchor = $anchorTop -bor $anchorRight
$btnEn = New-Object System.Windows.Forms.Button
$btnEn.SetBounds(960, 10, 66, 30); $btnEn.Text = 'EN'
$btnEn.Anchor = $anchorTop -bor $anchorRight

$list = New-Object System.Windows.Forms.ListView
$list.SetBounds(12, 52, 344, 596)
$list.Anchor = $anchorTop -bor $anchorBottom -bor $anchorLeft
$list.View = 'Details'; $list.FullRowSelect = $true; $list.HideSelection = $false; $list.MultiSelect = $false; $list.HeaderStyle = 'Nonclickable'
# 03.12: the state column shows the branch of step 9 ("stage . Needs you" in Russian is 185 px) - the step column gives it room.
[void]$list.Columns.Add('', 140)
[void]$list.Columns.Add('', 198)

$lblTitle = New-Object System.Windows.Forms.Label
$lblTitle.SetBounds(368, 52, 660, 28)
$lblTitle.Font = New-Object System.Drawing.Font('Segoe UI', 13, [System.Drawing.FontStyle]::Bold)
$lblTitle.Anchor = $anchorTop -bor $anchorLeft -bor $anchorRight
# 03.12: a long name of a working branch is cut with an ellipsis, not in the middle of a word.
$lblTitle.AutoEllipsis = $true

$txtInfo = New-Object System.Windows.Forms.TextBox
$txtInfo.SetBounds(368, 84, 660, 196)
$txtInfo.Multiline = $true; $txtInfo.ReadOnly = $true; $txtInfo.ScrollBars = 'Vertical'; $txtInfo.BackColor = [System.Drawing.Color]::White
$txtInfo.Anchor = $anchorTop -bor $anchorLeft -bor $anchorRight

$panel = New-Object System.Windows.Forms.FlowLayoutPanel
$panel.SetBounds(368, 286, 660, 42)
$panel.Anchor = $anchorTop -bor $anchorLeft -bor $anchorRight

$lblLog = New-Object System.Windows.Forms.Label
$lblLog.SetBounds(368, 334, 500, 20)
$lblLog.Anchor = $anchorTop -bor $anchorLeft

$txtLog = New-Object System.Windows.Forms.TextBox
$txtLog.SetBounds(368, 356, 660, 250)
$txtLog.Multiline = $true; $txtLog.ReadOnly = $true; $txtLog.ScrollBars = 'Both'; $txtLog.WordWrap = $false
$txtLog.Font = New-Object System.Drawing.Font('Consolas', 9)
$txtLog.BackColor = [System.Drawing.Color]::FromArgb(250, 250, 250)
$txtLog.Anchor = $anchorTop -bor $anchorBottom -bor $anchorLeft -bor $anchorRight

$btnLog = New-Object System.Windows.Forms.Button
$btnLog.SetBounds(368, 614, 130, 32)
$btnLog.Anchor = $anchorBottom -bor $anchorLeft

$lblStatus = New-Object System.Windows.Forms.Label
$lblStatus.SetBounds(508, 620, 520, 24)
$lblStatus.ForeColor = [System.Drawing.Color]::FromArgb(0, 90, 160)
$lblStatus.Anchor = $anchorBottom -bor $anchorLeft -bor $anchorRight

$form.Controls.AddRange(@($lblSub, $btnRefresh, $btnRu, $btnEn, $list, $lblTitle, $txtInfo, $panel, $lblLog, $txtLog, $btnLog, $lblStatus))

$timer = New-Object System.Windows.Forms.Timer
$timer.Interval = 2000

# 03.12 (owner's finding: the Russian step 9 had no "Switch: Experimental (dev)" - the second row of buttons was cut off): the strip
# of buttons is as high as its rows at the width it has now (after the buttons change and when the window is resized); the log title
# and the log go below it, the log gets shorter. Review 03.12: when the log would get less than 30 px, the text of the step above the
# strip gives up height first (down to 80 px - it has a scroll bar).
function Set-L2ButtonRows {
  param()
  $wanted = $panel.GetPreferredSize((New-Object System.Drawing.Size($panel.Width, 0)))
  $panel.Height = [math]::Max(42, $wanted.Height)
  $infoRoom = $btnLog.Top - 8 - 30 - 2 - $lblLog.Height - 6 - $panel.Height - 6 - $txtInfo.Top
  $txtInfo.Height = [math]::Max(80, [math]::Min(196, $infoRoom))
  $panel.Top = $txtInfo.Bottom + 6
  $panel.PerformLayout()
  $lblLog.Top = $panel.Bottom + 6
  $txtLog.Top = $lblLog.Bottom + 2
  $txtLog.Height = [math]::Max(30, $btnLog.Top - 8 - $txtLog.Top)
}

function Set-L2Buttons {
  param($actions)
  $panel.Controls.Clear()
  foreach ($act in $actions) {
    $button = New-Object System.Windows.Forms.Button
    $button.Text = $act.Label
    $button.AutoSize = $true
    $button.Height = 32
    $button.Padding = New-Object System.Windows.Forms.Padding(8, 2, 8, 2)
    $button.Tag = $act
    $button.Add_Click({
      # 04.12 (owner's quiz): the files of the window changed after the view was built (a step run elsewhere) - the old code starts
      # nothing: the view again (no buttons) and the line that asks to open the wizard again.
      if (Test-L2WizardStale) { Update-L2View; $lblStatus.Text = (Get-L2StaleStatus); return }
      $alive = [bool]($script:Running -and (-not $script:Running.HasExited))
      $heldNow = @(Get-L2HeldLocks $Logs)
      if (Test-L2ClickBlocked $this.Tag $script:RunningAct $alive $Setup $heldNow) {
        if ($heldNow -contains '23') { $lblStatus.Text = (T 'wait_lock_23') }
        elseif ($heldNow -contains '09') { $lblStatus.Text = (T 'wait_lock_09') }
        else { $lblStatus.Text = (T 'wait_running' $script:RunningAct.Label) }
        return
      }
      $started = Start-L2Action $this.Tag
      if ($started) {
        $script:Running = $started
        $script:RunningAct = $this.Tag
        $lblStatus.Text = (T 'running_action' $this.Tag.Label)
        $timer.Start()
      } else { Update-L2View }
    })
    $panel.Controls.Add($button)
  }
  Set-L2ButtonRows
}

# -SmokeTest: every button lies wholly inside the strip, the strip does not reach the log title, the log not the bottom row.
function Get-L2HiddenButtons {
  param()
  $found = @()
  $shownSize = "$($form.Width)x$($form.Height)"
  foreach ($button in $panel.Controls) {
    $inside = ($button.Left -ge 0) -and ($button.Top -ge 0) -and ($button.Right -le $panel.ClientSize.Width) -and ($button.Bottom -le $panel.ClientSize.Height)
    if (-not $inside) { $found += "hidden button '$($button.Text)' ($script:Lang, $shownSize)" }
  }
  if (($panel.Bottom -gt $lblLog.Top) -or ($lblLog.Bottom -gt $txtLog.Top) -or ($txtLog.Bottom -gt $btnLog.Top)) { $found += "the buttons reach the log ($script:Lang, $shownSize)" }
  return $found
}

# -SmokeTest (03.12): made-up steps 9 with the fixed words of every state - all five statuses x the shapes of the state (up to date,
# newer by 999, newer, no answer, ZIP) with the code of the longest branch name of the main repository (stage). The state of this PC
# (a working branch, a commit) is not measured - it may be cut by an ellipsis, and the check must not depend on the PC.
function Get-L2FakeUpdSteps {
  param()
  $fakeHeads = @{ main = 'a'; stage = 'b'; dev = 'c' }
  $fakeSha = 'a' * 40
  $fakeSteps = @()
  foreach ($status in 'done', 'ready', 'info', 'blocked', 'fix') {
    foreach ($fakeUpd in @(@{ Branch = 'stage'; Sha = $fakeSha; Heads = $fakeHeads; Latest = $true }, @{ Branch = 'stage'; Sha = $fakeSha; Heads = $fakeHeads; Newer = $true; Count = 999 },
      @{ Branch = 'stage'; Sha = $fakeSha; Heads = $fakeHeads; Newer = $true; Count = -1 }, @{ Branch = 'stage'; Sha = $fakeSha; Heads = $null }, @{ Zip = $true; Heads = $fakeHeads })) {
      $fakeSteps += (New-L2Step 'update' $status @() @() '' (Get-L2UpdStateText $fakeUpd $status))
    }
  }
  return $fakeSteps
}

# -SmokeTest (03.12): the texts of the list fit their columns - the titles of every step of this PC, the status words of the steps
# without a state text and the state texts of the made-up steps 9 (Get-L2FakeUpdSteps).
function Get-L2CutTexts {
  param()
  $found = @()
  $shownSize = "$($form.Width)x$($form.Height)"
  $pairs = @()
  for ($i = 0; $i -lt $list.Items.Count; $i++) {
    $pairs += , @($list.Items[$i].Text, 0)
    if (-not $script:StepList[$i].StateText) { $pairs += , @($list.Items[$i].SubItems[1].Text, 1) }
  }
  foreach ($fakeStep in (Get-L2FakeUpdSteps)) { $pairs += , @((Get-L2StateWord $fakeStep), 1) }
  foreach ($pair in $pairs) {
    $wide = [System.Windows.Forms.TextRenderer]::MeasureText("$($pair[0])", $list.Font).Width
    # 8 px: the list's own padding around the text of a cell.
    if (($wide + 8) -gt $list.Columns[$pair[1]].Width) { $found += "cut list text '$($pair[0])' ($wide px, column $($pair[1]) $($list.Columns[$pair[1]].Width) px; $script:Lang, $shownSize)" }
  }
  return $found
}

# -SmokeTest (03.12): the title on the right fits its label at this size of the window - every step of this PC without a state text
# and the made-up steps 9 (Get-L2FakeUpdSteps).
function Get-L2CutHeadings {
  param()
  $found = @()
  $shownSize = "$($form.Width)x$($form.Height)"
  $headSteps = @($script:StepList | Where-Object { -not $_.StateText }) + @(Get-L2FakeUpdSteps)
  foreach ($headStep in $headSteps) {
    $heading = Get-L2StepHeading $headStep
    $wide = [System.Windows.Forms.TextRenderer]::MeasureText($heading, $lblTitle.Font).Width
    if ($wide -gt $lblTitle.ClientSize.Width) { $found += "cut title '$heading' ($wide px, the title $($lblTitle.ClientSize.Width) px; $script:Lang, $shownSize)" }
  }
  return $found
}

# -SmokeTest: the longest sets of buttons whatever the PC has - step 9: the three "Switch", the undo or the put-back of a stopped
# run (never both - the longer label of the two in this language) and the return of the bots' data; step 8: every button of it;
# 03.12: step 7 - hosts and Fire.dll (16.12: and Russian chat); 10.12: step 4 - the build and the l2db.ru help; step 6 - voice (Get-L2VoiceWorstActs);
# 12.12: step 1 - the build and the Git download (14.12: run, no question); step 2 - the MariaDB install and the list of servers.
function Get-L2WorstButtons {
  param()
  $updateSet = @()
  foreach ($branchName in $UpdateBranches) {
    # 03.12: the button of the current branch says "Update: ... - current" - the longer of the two labels for each branch.
    $branchLabel = T 'a_upd_switch' "$(T "br_$branchName") ($branchName)"
    $currentLabel = T 'a_upd_update' "$(T "br_$branchName") ($branchName)"
    if ($currentLabel.Length -gt $branchLabel.Length) { $branchLabel = $currentLabel }
    $updateSet += (New-L2Action $branchLabel $Setup '' 'confirm' '')
  }
  $undoLabel = T 'a_upd_undo'
  $putBackLabel = T 'a_upd_pending'
  if ($putBackLabel.Length -gt $undoLabel.Length) { $undoLabel = $putBackLabel }
  $updateSet += (New-L2Action $undoLabel $Setup '' 'confirm' '')
  # 03.12: and the return of the bots' data (a whole copy under backup\).
  $updateSet += (New-L2Action (T 'a_world_restore') $Setup '' 'restore' '')
  $playSet = @((New-L2Action (T 'a_models') $Setup '' 'run'), (New-L2Action (T 'a_server') $Setup '' 'run'), (New-L2Action (T 'a_game') $Setup '' 'run'), (New-L2Action (T 'a_gm') $Setup '' 'run'))
  foreach ($gbSize in (Get-L2MemorySizes 0)) { $playSet += (New-L2Action (T 'a_mem' $gbSize) $Setup '' 'run') }
  # 03.12: step 7 - hosts and the longer of the two Fire.dll buttons.
  $fireLabel = T 'a_fire'
  $fireUndoLabel = T 'a_fire_undo'
  if ($fireUndoLabel.Length -gt $fireLabel.Length) { $fireLabel = $fireUndoLabel }
  # 16.12: and both buttons of Russian chat (half done: turn on and turn off).
  $clientSet = @(foreach ($clientLabel in (T 'a_client'), $fireLabel, (T 'a_ru'), (T 'a_ru_undo')) { New-L2Action $clientLabel $Setup '' 'run' })
  # 10.12 (owner's quiz): step 4 - the build and the quest help of l2db.ru.
  $botsSet = @((New-L2Action (T 'a_bots') $Setup '' 'run'), (New-L2Action (T 'a_l2db') $Setup '' 'confirm' ''))
  $buildSet = @((New-L2Action (T 'a_build') $Setup '' 'run'), (New-L2Action (T 'a_git') $Setup '' 'run'))
  $dbSet = @((New-L2Action (T 'a_local_db') $Setup '' 'confirm' ''), (New-L2Action (T 'a_mariadb') $Setup '' 'confirm' ''), (New-L2Action (T 'a_find_db') $Setup '' 'run'))
  return @(@{ Name = 'build'; Acts = $buildSet }, @{ Name = 'db'; Acts = $dbSet }, @{ Name = 'update'; Acts = $updateSet }, @{ Name = 'play'; Acts = $playSet }, @{ Name = 'client'; Acts = $clientSet }, @{ Name = 'bots'; Acts = $botsSet }, @{ Name = 'voice'; Acts = (Get-L2VoiceWorstActs) })
}

# -SmokeTest (04.12, owner's quiz): the stale view of the step shown now - no button, the first paragraph is wizard_stale and the whole
# of it is seen in the text of the step without scrolling; the short status line fits its label.
function Get-L2StaleViewProblems {
  param()
  $found = @()
  $shownSize = "$($form.Width)x$($form.Height)"
  $staleLine = T 'wizard_stale' (Get-L2WizardName $Setup)
  if ($panel.Controls.Count -gt 0) { $found += "a button in the stale view of '$($lblTitle.Text)' ($script:Lang, $shownSize)" }
  if (-not $txtInfo.Text.StartsWith($staleLine)) { $found += "no stale line first in '$($lblTitle.Text)' ($script:Lang, $shownSize)" }
  # 8 px: the margins of the text box around its text.
  $room = New-Object System.Drawing.Size(($txtInfo.ClientSize.Width - 8), 0)
  $wrap = [System.Windows.Forms.TextFormatFlags]::WordBreak -bor [System.Windows.Forms.TextFormatFlags]::TextBoxControl
  $tall = [System.Windows.Forms.TextRenderer]::MeasureText($staleLine, $txtInfo.Font, $room, $wrap).Height
  if ($tall -gt $txtInfo.ClientSize.Height) { $found += "cut stale line ($tall px, the text of the step $($txtInfo.ClientSize.Height) px; $script:Lang, $shownSize)" }
  # The status line the timer and a click put there: one line, wholly in the label.
  $lblStatus.Text = (Get-L2StaleStatus)
  $statusWide = [System.Windows.Forms.TextRenderer]::MeasureText($lblStatus.Text, $lblStatus.Font).Width
  if ($statusWide -gt $lblStatus.ClientSize.Width) { $found += "cut stale status '$($lblStatus.Text)' ($statusWide px, the status line $($lblStatus.ClientSize.Width) px; $script:Lang, $shownSize)" }
  return $found
}

function Show-L2Step {
  param($index)
  if (($index -lt 0) -or ($index -ge $script:StepList.Count)) { return }
  $step = $script:StepList[$index]
  $lblTitle.Text = (Get-L2StepHeading $step)
  $txtInfo.Text = ($step.Lines -join "`r`n`r`n")
  Set-L2Buttons $step.Actions
  $view = Get-L2LogView $step.Log
  $script:LogFile = $view.File
  $txtLog.Text = (($view.Hints -join "`r`n") + "`r`n`r`n" + $view.Tail)
  $btnLog.Enabled = (Test-Path -LiteralPath $view.File)
}

function Update-L2View {
  param()
  $form.Text = (T 'title')
  $lblSub.Text = (T 'subtitle')
  $btnRefresh.Text = (T 'refresh')
  $btnLog.Text = (T 'open_log')
  $lblLog.Text = (T 'log_title')
  $list.Columns[0].Text = (T 'col_step')
  $list.Columns[1].Text = (T 'col_state')
  $keep = if ($list.SelectedIndices.Count -gt 0) { $list.SelectedIndices[0] } else { -1 }
  $pcState = Get-L2State
  $script:WizardStale = [bool]$pcState.WizardStale
  $script:StepList = @(Get-L2Steps $pcState)
  # 03.12 (owner's quiz): the title says where the project is - the branch and its commit, a ZIP install or a commit.
  $titleTail = Get-L2TitleTail $pcState.Upd
  if ($titleTail) { $form.Text = "$(T 'title') $([char]0x00B7) $titleTail" }
  if ($keep -lt 0) {
    $keep = 0
    for ($i = 0; $i -lt $script:StepList.Count; $i++) { if ($script:StepList[$i].Status -ne 'done') { $keep = $i; break } }
  }
  $list.BeginUpdate()
  $list.Items.Clear()
  foreach ($step in $script:StepList) {
    $item = New-Object System.Windows.Forms.ListViewItem($step.Title)
    [void]$item.SubItems.Add((Get-L2StateWord $step))
    $item.ForeColor = switch ($step.Status) {
      'done' { [System.Drawing.Color]::FromArgb(0, 120, 40) }
      'ready' { [System.Drawing.Color]::FromArgb(0, 90, 160) }
      'info' { [System.Drawing.Color]::FromArgb(0, 90, 160) }
      default { [System.Drawing.Color]::FromArgb(190, 80, 0) }
    }
    [void]$list.Items.Add($item)
  }
  $list.EndUpdate()
  if ($script:StepList.Count -gt 0) { $list.Items[$keep].Selected = $true; Show-L2Step $keep }
  # A step still runs: its status line in the language of the window (01.12: it stayed English after the switch to Russian).
  if ($script:Running -and $script:RunningAct) {
    $runLabel = $script:RunningAct.Label
    foreach ($step in $script:StepList) {
      foreach ($act in $step.Actions) {
        if (($act.File -eq $script:RunningAct.File) -and ("$($act.Args)" -eq "$($script:RunningAct.Args)")) { $runLabel = $act.Label }
      }
    }
    $lblStatus.Text = (T 'running_action' $runLabel)
  }
}

function Set-L2Language {
  param($code)
  $script:Lang = $code
  if (-not $SmokeTest) { [IO.File]::WriteAllText($CfgFile, $code) }
  Update-L2View
}

$list.Add_SelectedIndexChanged({ if ($list.SelectedIndices.Count -gt 0) { Show-L2Step $list.SelectedIndices[0] } })
# The anchors have moved the controls already when Resize comes: the rows of the strip at its new width.
$form.Add_Resize({ Set-L2ButtonRows })
# 10.12: the Check button asks about Python again too - the memo of the view and the answers of the probed files (27_python_find.ps1);
# 12.12: and about Git (the answers of 28_git_find.ps1; 14.12: and whether a new window finds a Git of its own).
$btnRefresh.Add_Click({ $lblStatus.Text = ''; $script:RemoteAt = $null; $script:PyMemo = $null; $script:L2PyMemo = $null; $script:L2GitMemo = $null; $script:NewWindowGitMemo = $null; Update-L2View })
$btnRu.Add_Click({ Set-L2Language 'ru' })
$btnEn.Add_Click({ Set-L2Language 'en' })
$btnLog.Add_Click({ if ($script:LogFile -and (Test-Path -LiteralPath $script:LogFile)) { Start-Process -FilePath 'notepad.exe' -ArgumentList "`"$($script:LogFile)`"" } })
$timer.Add_Tick({
  if ($script:Running -and $script:Running.HasExited) {
    $script:Running = $null
    $script:RunningAct = $null
    $timer.Stop()
    Update-L2View
    $lblStatus.Text = (T 'action_done')
    # Step 23 may have replaced the files of this window: it is the old one. 04.12 (owner's quiz): the buttons of the steps are hidden
    # (Get-L2Steps; their first line names the wizard that is there now - also a version where the wizard has another name, 02.12: it
    # was setup\20_wizard; the old line of a moved wizard is this one now) and the status line says so shortly (Get-L2StaleStatus).
    if ($script:WizardStale) { $lblStatus.Text = (Get-L2StaleStatus) }
  }
})

$failed = $null
$smokeHidden = @()
$smokeButtons = 0
$smokeWindows = 0
$smokeParts = 0
$smokeStaleSteps = 0
try {
  # 03.12: the smoke test does not ask the main repository (git ls-remote) - the window is checked, not the network.
  if ($SmokeTest) { $script:RemoteAt = Get-Date }
  Update-L2View
  if ($SmokeTest) {
    # Every step and both languages once - a mistake in a text key or a control shows up here, not at the user's first click.
    # 03.12: at the first size of the window and at its smallest, every button of every step and the longest sets of buttons
    # (Get-L2WorstButtons) must be wholly visible.
    $firstSize = $form.Size
    foreach ($code in 'en', 'ru') {
      $script:Lang = $code
      foreach ($formSize in $firstSize, $form.MinimumSize) {
        $form.Size = $formSize
        Update-L2View
        for ($i = 0; $i -lt $script:StepList.Count; $i++) {
          $list.Items[$i].Selected = $true; Show-L2Step $i
          $smokeButtons += $panel.Controls.Count
          $smokeHidden += @(Get-L2HiddenButtons)
        }
        $smokeHidden += @(Get-L2CutTexts)
        $smokeHidden += @(Get-L2CutHeadings)
        foreach ($worst in (Get-L2WorstButtons)) {
          Set-L2Buttons $worst.Acts
          $smokeButtons += $panel.Controls.Count
          $smokeHidden += @(Get-L2HiddenButtons)
        }
        # 04.12 (owner's quiz): the view of a window whose files changed on disk - every step once, then the real view again.
        $script:ForceStale = $true
        Update-L2View
        for ($i = 0; $i -lt $script:StepList.Count; $i++) {
          $list.Items[$i].Selected = $true; Show-L2Step $i
          $smokeStaleSteps++
          $smokeHidden += @(Get-L2StaleViewProblems)
          $smokeHidden += @(Get-L2HiddenButtons)
        }
        $script:ForceStale = $false
        $lblStatus.Text = ''
      }
      # 03.12: the windows of the bots' world (00_wizard_world.ps1) with the longest texts, at their first and their smallest size.
      foreach ($worldWindow in (Get-L2WorstDialogs)) {
        try {
          $windowBox = $worldWindow.Dialog.Form
          foreach ($windowSize in $windowBox.Size, $windowBox.MinimumSize) {
            $windowBox.Size = $windowSize
            Set-L2DialogLayout $worldWindow.Dialog
            $smokeWindows++
            $smokeParts += $worldWindow.Dialog.Stack.Count + 2
            $smokeHidden += @(Get-L2DialogProblems $worldWindow.Dialog $worldWindow.Name)
          }
        } finally { $worldWindow.Dialog.Form.Dispose() }
      }
    }
    $form.Size = $firstSize
    Update-L2View
    $closer = New-Object System.Windows.Forms.Timer
    $closer.Interval = 1500
    $closer.Add_Tick({ $closer.Stop(); $form.Close() })
    $closer.Start()
  }
  if (-not ($SmokeTest -and ($smokeHidden.Count -gt 0))) { [void]$form.ShowDialog() }
} catch { $failed = $_ }
$timer.Dispose()
$form.Dispose()
if ($SmokeTest) {
  if ($failed) { "SMOKE TEST FAILED: $($failed.Exception.Message) at line $($failed.InvocationInfo.ScriptLineNumber)"; exit 1 }
  if ($smokeHidden.Count -gt 0) { foreach ($hiddenLine in $smokeHidden) { "SMOKE TEST FAILED: $hiddenLine" }; exit 1 }
  "SMOKE TEST OK: $($script:StepList.Count) steps, languages ru + en, $smokeButtons buttons checked at two sizes of the window, $smokeWindows world windows ($smokeParts parts), $smokeStaleSteps stale steps without buttons"
} elseif ($failed) {
  [void][System.Windows.Forms.MessageBox]::Show("$($failed.Exception.Message)`n`nline $($failed.InvocationInfo.ScriptLineNumber)", 'L2SinglePlayer')
}
