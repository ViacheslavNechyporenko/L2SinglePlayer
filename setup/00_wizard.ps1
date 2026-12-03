# Step 00: the setup wizard - one window instead of a dozen .bat files run in an order only the README knows (02.12: it was
# setup\20_wizard; now first in the list, next to 00_check).
# Shows the steps of the installation in order, and for each: what is there already, what is missing, what to press, and what the
# step's log said in plain words. It installs nothing itself: every button starts the author's own step (setup\NN_*.bat) in its own
# console window - passwords are typed there, admin rights are asked there, logs go to setup\logs as always.
# Read-only checks: files of the project, Windows services and registry keys of MariaDB (step 19), the hosts file, the port in the
# URL line of the game server's database config (never the password), running java / the chat model's port.
#  00_wizard.bat            the window (Russian or English - the button in the corner; remembered in logs\00_wizard_lang.txt)
#  00_wizard.ps1 -Check     no window: the same steps and states as text (for a report or a quick look)
#  00_wizard.ps1 -SmokeTest the window is built, every step and both languages are shown once, then it closes by itself (03.12: at the
#                           first and the smallest size of the window every button must be wholly visible; no git ls-remote)
# 02.12: step 8 "Update" - the branch and commit of the project, whether the main repository has newer (git ls-remote, at most once in
# 10 minutes, the Check button asks again), buttons for its three branches (setup\23_update.bat -Branch ...) and the undo (23_update_undo.bat).
# While step 23 or step 09 runs (setup\logs\23_update.lock / 09_build_bots.lock held - from this window or not), every button but
# "open a folder" waits; the locks are probed at the click.
# 02.12 (round 6): this file is the window and its buttons; the state of the PC, the steps, the texts (T), the log view and the locks
# are in setup\00_wizard_steps.ps1 (dot-sourced below).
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
# A step may replace this very file (step 23): the window then says so.
$WizardFile = $MyInvocation.MyCommand.Path
$WizardStamp = if ($WizardFile -and (Test-Path -LiteralPath $WizardFile)) { (Get-Item -LiteralPath $WizardFile).LastWriteTimeUtc } else { $null }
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

# ---------------------------------------------------------------- the state of the PC and the steps (setup\00_wizard_steps.ps1)
. (Join-Path $Setup '00_wizard_steps.ps1')
# 03.12: the record of the last build of step 09 (Compare-L2BuildRecord - step 4 "Bot module").
. (Join-Path $Setup '09_build_record.ps1')
# 03.12: the PE functions of step 22 (Get-L2FireState, Test-L2GameRunning - step 6 "Client").
. (Join-Path $Setup '22_client_fire_pe.ps1')

# 02.12: a step of setup\ started from the window is still running - another action must wait for it (two steps at once could
# build over an update, or update under a build). Opening a folder never waits; a server started from here (start_server.bat,
# not under setup\) does not block the steps. $HeldLocks (Get-L2HeldLocks at the click): step 23 or 09 runs - from this window or
# not (a second window, the wizard opened again) - and every action but opening a folder waits, the server too.
function Test-L2ClickBlocked {
  param($ClickAct, $RunningAct, [bool]$RunningAlive, $SetupDir, $HeldLocks)
  if ($ClickAct.Kind -eq 'folder') { return $false }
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

function Start-L2Action {
  param($act)
  if ($act.Kind -eq 'folder') {
    [void][IO.Directory]::CreateDirectory($act.File)
    Start-Process -FilePath 'explorer.exe' -ArgumentList "`"$($act.File)`""
    return $null
  }
  if (-not (Test-Path -LiteralPath $act.File)) { return $null }
  if ($act.Kind -eq 'confirm') {
    $answer = [System.Windows.Forms.MessageBox]::Show($act.Question, (T 'title'), [System.Windows.Forms.MessageBoxButtons]::YesNo, [System.Windows.Forms.MessageBoxIcon]::Question)
    if ($answer -ne [System.Windows.Forms.DialogResult]::Yes) { return $null }
  }
  $launch = @{ FilePath = $act.File; WorkingDirectory = (Split-Path -Parent $act.File); PassThru = $true }
  if ($act.Args) { $launch.ArgumentList = $act.Args }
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
# 03.12: 600 high (was 560) - the Russian step 8 with "Update: ... - current" takes four rows of buttons at the smallest width, and
# the log under them keeps its 30 px.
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
# 03.12: the state column shows the branch of step 8 ("stage . Needs you" in Russian is 185 px) - the step column gives it room.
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

# 03.12 (owner's finding: the Russian step 8 had no "Switch: Experimental (dev)" - the second row of buttons was cut off): the strip
# of buttons is as high as its rows at the width it has now (after the buttons change and when the window is resized); the log title
# and the log go below it, the log gets shorter.
function Set-L2ButtonRows {
  param()
  $wanted = $panel.GetPreferredSize((New-Object System.Drawing.Size($panel.Width, 0)))
  $panel.Height = [math]::Max(42, $wanted.Height)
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

# -SmokeTest (03.12): made-up steps 8 with the fixed words of every state - all five statuses x the shapes of the state (up to date,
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
# without a state text and the state texts of the made-up steps 8 (Get-L2FakeUpdSteps).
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
# and the made-up steps 8 (Get-L2FakeUpdSteps).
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

# -SmokeTest: the longest sets of buttons whatever the PC has - step 8: the three "Switch" and the undo or the put-back of a stopped
# run (never both - the longer label of the two in this language); step 7: every button of it; 03.12: step 6 - hosts and Fire.dll.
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
  $playSet = @((New-L2Action (T 'a_models') $Setup '' 'run'), (New-L2Action (T 'a_server') $Setup '' 'run'), (New-L2Action (T 'a_game') $Setup '' 'run'), (New-L2Action (T 'a_gm') $Setup '' 'run'))
  foreach ($gbSize in 8, 12, 16) { $playSet += (New-L2Action (T 'a_mem' $gbSize) $Setup '' 'run') }
  # 03.12: step 6 - hosts and the longer of the two Fire.dll buttons.
  $fireLabel = T 'a_fire'
  $fireUndoLabel = T 'a_fire_undo'
  if ($fireUndoLabel.Length -gt $fireLabel.Length) { $fireLabel = $fireUndoLabel }
  $clientSet = @((New-L2Action (T 'a_client') $Setup '' 'run'), (New-L2Action $fireLabel $Setup '' 'run'))
  return @(@{ Name = 'update'; Acts = $updateSet }, @{ Name = 'play'; Acts = $playSet }, @{ Name = 'client'; Acts = $clientSet })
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
$btnRefresh.Add_Click({ $lblStatus.Text = ''; $script:RemoteAt = $null; Update-L2View })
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
    # Step 23 may have replaced this file: the running window is the old one. A version without this file (02.12: the wizard was
    # renamed from setup\20_wizard) - the window names the wizard that is there now.
    if ($WizardStamp -and (-not (Test-Path -LiteralPath $WizardFile))) { $lblStatus.Text = (T 'wizard_moved' (Get-L2WizardName $Setup)) }
    elseif ($WizardStamp -and ((Get-Item -LiteralPath $WizardFile).LastWriteTimeUtc -ne $WizardStamp)) { $lblStatus.Text = (T 'wizard_updated') }
  }
})

$failed = $null
$smokeHidden = @()
$smokeButtons = 0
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
  "SMOKE TEST OK: $($script:StepList.Count) steps, languages ru + en, $smokeButtons buttons checked at two sizes of the window"
} elseif ($failed) {
  [void][System.Windows.Forms.MessageBox]::Show("$($failed.Exception.Message)`n`nline $($failed.InvocationInfo.ScriptLineNumber)", 'L2SinglePlayer')
}
