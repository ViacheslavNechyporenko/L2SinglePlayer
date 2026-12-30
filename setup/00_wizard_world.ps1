# The setup wizard, part 3 (owner's quiz 03.12): the bots' world in step 9 - the switch to an older branch asks what to do with the
# bots' world, and the button "Return the bots' data from a copy". Dot-sourced by setup\00_wizard.ps1 after 00_wizard_steps.ps1 and
# setup\23_world.ps1 (the copies: Get-L2WorldCopies, Get-L2LeaveCopy - no git). Only functions here, no top-level code; they use T,
# New-L2Action and Get-L2ShortSha of 00_wizard_steps.ps1 and $UpdateBranches, $script:Lang of the wizard.
#  Get-L2UpdateState    14.12 (moved from 00_wizard_steps.ps1): the folder against the tips of the main repository
#  Add-L2TipFacts / Get-L2BranchAge   the tips of the branches against HEAD: no updater, forward / older (the memo of the window)
#  Add-L2GitLost / Get-L2TipKnowsGit / Add-L2GitNote   14.12: a branch that would not find the MinGit of the project - its paragraph
#  Add-L2DbLost / Get-L2TipKnowsDb / Add-L2DbNote   30.12: a branch that does not know the database in the game folder - its paragraph
#  Get-L2WorldState / Get-L2RestoreActs / Test-L2CopyName   the copies for step 9, the return button, a name cmd can carry
#  Get-L2SwitchAction       the button of a switch: confirm (forward, or not known and no copy) or world (older, or a copy of leaving)
#  Test-L2LessStable / Add-L2UnstableNote   a switch to a less stable branch: the warning paragraph after the first line of the question
#  New-L2RestoreAction      the button of the return (kind restore, the whole copies in .Copies)
#  Get-L2SwitchArgs / Get-L2RestoreArgs   the arguments of setup\23_update.bat for a choice
#  New-L2SwitchDialog / New-L2RestoreDialog   the windows, built and laid out but not shown (Show-L2WorldDialog shows one);
#                           Read-L2SwitchDialog / Read-L2RestoreDialog - the arguments of what is chosen in one ($null - nothing);
#                           the question of a switch - New-L2ScrollText (scrolls in a low window)
#  Get-L2WorstDialogs / Get-L2DialogProblems   -SmokeTest: the longest texts of both windows, what does not fit at a size

# Where the project folder is and how it stands against the tips of the main repository ($Heads of Get-L2RemoteHeads, $null - unknown).
# Zip - no commit (no .git, or a .git without a commit); Broken - git cannot read the .git (what git said; not a ZIP install - step 23
# stops on it); Latest / Newer - only for a folder on main / stage / dev; Count - new commits when the tip is already downloaded (-1 -
# not known without a download); NoUpdater / Age / Behind - Add-L2TipFacts; GitLost / DbLost -
# Add-L2GitLost / Add-L2DbLost (Get-L2State calls them after this).
function Get-L2UpdateState {
  param($RootDir, $Heads)
  $upd = @{ Zip = $false; Broken = ''; Sha = ''; Branch = ''; Owner = $false; Heads = $Heads; Latest = $false; Newer = $false; Count = -1; NoUpdater = @(); Failed = ''; Age = @{}; Behind = @{}; GitLost = @(); DbLost = @() }
  if (-not (Test-Path -LiteralPath (Join-Path $RootDir '.git'))) { $upd.Zip = $true; return $upd }
  try {
    $probe = Invoke-L2Git $RootDir @('rev-parse', '--git-dir')
    if ($probe.Code -ne 0) {
      $said = (("$($probe.Err)" -split "`r?`n") | Where-Object { $_.Trim() } | Select-Object -First 1)
      $upd.Broken = if ($said) { "$said".Trim() } else { "git exit code $($probe.Code)" }
      return $upd
    }
    $head = Invoke-L2Git $RootDir @('rev-parse', '--verify', '-q', 'HEAD^{commit}')
    if ($head.Code -ne 0) { $upd.Zip = $true; return $upd }
    $upd.Sha = $head.Out.Trim()
    $name = Invoke-L2Git $RootDir @('symbolic-ref', '-q', '--short', 'HEAD')
    if ($name.Code -eq 0) { $upd.Branch = $name.Out.Trim() }
    if ($Heads) {
      Add-L2TipFacts $RootDir $upd $Heads
      $tip = if ($upd.Branch -cin 'main', 'stage', 'dev') { $Heads[$upd.Branch] } else { '' }
      if ($tip) {
        if ($tip -eq $upd.Sha) { $upd.Latest = $true }
        elseif ((Invoke-L2Git $RootDir @('cat-file', '-e', "$tip^{commit}")).Code -eq 0) {
          $upd.Count = [int]((Invoke-L2Git $RootDir @('rev-list', '--count', "HEAD..$tip")).Out.Trim())
          if ($upd.Count -eq 0) { $upd.Latest = $true } else { $upd.Newer = $true }
        }
        else { $upd.Newer = $true }
      }
    }
  } catch {
    if ("$($_.Exception.Message)" -match 'dubious ownership') { $upd.Owner = $true } else { $upd.Failed = "$($_.Exception.Message)" }
  }
  return $upd
}

# The downloaded tips of main / stage / dev against the folder (Get-L2UpdateState, $Upd with its Sha and Branch): NoUpdater - a tip without
# setup/23_update.ps1 (step 23 would refuse a switch to it); Age / Behind of every other branch (Get-L2BranchAge); a tip not downloaded
# gets nothing (not known).
function Add-L2TipFacts {
  param($RootDir, $Upd, $Heads)
  foreach ($branchName in 'main', 'stage', 'dev') {
    $tip = $Heads[$branchName]
    if (-not $tip) { continue }
    if ((Invoke-L2Git $RootDir @('cat-file', '-e', "$tip^{commit}")).Code -ne 0) { continue }
    if ((Invoke-L2Git $RootDir @('cat-file', '-e', "${tip}:setup/23_update.ps1")).Code -ne 0) { $Upd.NoUpdater += $branchName; continue }
    if ($Upd.Branch -ceq $branchName) { continue }
    $seenAge = Get-L2BranchAge $RootDir $Upd.Sha $tip
    if ($seenAge.Age) { $Upd.Age[$branchName] = $seenAge.Age; $Upd.Behind[$branchName] = $seenAge.Behind }
  }
}

# 03.12 (owner's quiz): is the downloaded tip $Tip ahead of the commit $HeadSha (forward) or not (older - an older version or another
# history); Behind - for an older one, the commits of $HeadSha not in $Tip (-1 - git did not say); Age '' - git could not tell. Git gets
# the SHA itself, not HEAD: two commits never change their relation, so $script:AgeMemo of the window keeps an answer ("<sha>|<tip>") -
# but not one git could not give whole (no Age, or an older one without its count): that is asked again at the next look.
function Get-L2BranchAge {
  param($RootDir, $HeadSha, $Tip)
  $seenAge = @{ Age = ''; Behind = -1 }
  if ((-not $HeadSha) -or (-not $Tip)) { return $seenAge }
  $ageKey = "$HeadSha|$Tip"
  if (($script:AgeMemo -is [hashtable]) -and $script:AgeMemo.ContainsKey($ageKey)) { return $script:AgeMemo[$ageKey] }
  $ancestor = Invoke-L2Git $RootDir @('merge-base', '--is-ancestor', $HeadSha, $Tip)
  if ($ancestor.Code -eq 0) { $seenAge.Age = 'forward' }
  elseif ($ancestor.Code -eq 1) {
    $seenAge.Age = 'older'
    $ahead = Invoke-L2Git $RootDir @('rev-list', '--count', "$Tip..$HeadSha")
    $aheadCount = 0
    if (($ahead.Code -eq 0) -and [int]::TryParse($ahead.Out.Trim(), [ref]$aheadCount)) { $seenAge.Behind = $aheadCount }
  }
  $settled = ($seenAge.Age -eq 'forward') -or (($seenAge.Age -eq 'older') -and ($seenAge.Behind -ge 0))
  if ($settled -and ($script:AgeMemo -is [hashtable])) { $script:AgeMemo[$ageKey] = $seenAge }
  return $seenAge
}

# 14.12 (owner's quiz): old branches find Git only in PATH. $Upd.GitLost - the branches of the main repository whose downloaded tip
# does not look at tools\git (Test-L2GitTipKnowsProject of 28_git_find.ps1 says $false), when the Git in use ($GitSource - Source of
# Use-L2GitInPath) is the MinGit of the project and a new window finds no Git of its own (Test-L2GitInNewWindow, asked once - the
# memo $script:NewWindowGitMemo, dropped by the Check button): from such a branch the wizard could not come back before Git is
# installed on the PC. Not listed: the current branch, a branch without the updater (no button), a tip git cannot tell about ($null).
function Add-L2GitLost {
  param($RootDir, $Upd, [string]$GitSource)
  if (-not $Upd) { return }
  $Upd.GitLost = @()
  if (($GitSource -ne 'project') -or (-not $Upd.Heads) -or $Upd.Zip -or $Upd.Broken -or $Upd.Owner -or (-not $Upd.Sha)) { return }
  if ($null -eq $script:NewWindowGitMemo) { $script:NewWindowGitMemo = [bool](Test-L2GitInNewWindow) }
  if ($script:NewWindowGitMemo) { return }
  foreach ($branchName in 'main', 'stage', 'dev') {
    $tip = $Upd.Heads[$branchName]
    if ((-not $tip) -or ($Upd.Branch -ceq $branchName) -or (@($Upd.NoUpdater) -contains $branchName)) { continue }
    $knows = Get-L2TipKnowsGit $RootDir $tip
    if (($knows -is [bool]) -and (-not $knows)) { $Upd.GitLost += $branchName }
  }
}

# Test-L2GitTipKnowsProject for a downloaded tip, once: a commit never changes, so $script:TipGitMemo of the window keeps $true /
# $false by the SHA; $null (git could not answer) is not kept - asked again at the next look.
function Get-L2TipKnowsGit {
  param($RootDir, $Tip)
  if (($script:TipGitMemo -is [hashtable]) -and $script:TipGitMemo.ContainsKey("$Tip")) { return $script:TipGitMemo["$Tip"] }
  $knows = Test-L2GitTipKnowsProject -RepoDir $RootDir -Rev $Tip
  if (($knows -is [bool]) -and ($script:TipGitMemo -is [hashtable])) { $script:TipGitMemo["$Tip"] = $knows }
  return $knows
}

# The question of a switch to a branch of $Upd.GitLost with the paragraph q_upd_nogit right after its first line (Add-L2UnstableNote,
# called after it, puts its warning in front of it); any other branch - the question as it is.
function Add-L2GitNote {
  param($Question, $BranchName, $ToLabel, $Upd)
  if ((-not $Upd) -or (@($Upd.GitLost) -cnotcontains $BranchName)) { return $Question }
  $note = T 'q_upd_nogit' $ToLabel
  $firstEnd = "$Question".IndexOf("`n")
  if ($firstEnd -lt 0) { return "$Question`n`n$note" }
  return "$($Question.Substring(0, $firstEnd))`n`n$note$($Question.Substring($firstEnd))"
}

# 30.12 (owner's word): $Upd.DbLost - the branches of the main repository whose downloaded tip has no setup\32_local_db_run.ps1, when the
# database of this folder is in the folder itself ($LocalDb - Get-L2LocalDbState, $null - it is not): the start file of such a branch
# starts no database of the folder, so the server would not start before the way back. The launcher refuses such a switch; the wizard
# warns and lets it go. Not listed: the current branch, a branch without the updater (no button), a tip not downloaded or not readable.
function Add-L2DbLost {
  param($RootDir, $Upd, $LocalDb)
  if (-not $Upd) { return }
  $Upd.DbLost = @()
  if ((-not $LocalDb) -or (-not $Upd.Heads) -or $Upd.Zip -or $Upd.Broken -or $Upd.Owner -or (-not $Upd.Sha)) { return }
  foreach ($branchName in 'main', 'stage', 'dev') {
    $tip = $Upd.Heads[$branchName]
    if ((-not $tip) -or ($Upd.Branch -ceq $branchName) -or (@($Upd.NoUpdater) -contains $branchName)) { continue }
    $knows = Get-L2TipKnowsDb $RootDir $tip
    if (($knows -is [bool]) -and (-not $knows)) { $Upd.DbLost += $branchName }
  }
}

# Whether a downloaded tip has the start of the database of the folder, once ($script:TipDbMemo by the SHA, made at the first answer: a
# commit never changes); $null - git could not answer (the tip is not downloaded), asked again at the next look.
function Get-L2TipKnowsDb {
  param($RootDir, $Tip)
  if (($script:TipDbMemo -is [hashtable]) -and $script:TipDbMemo.ContainsKey("$Tip")) { return $script:TipDbMemo["$Tip"] }
  $listed = Invoke-L2Git $RootDir @('ls-tree', '--name-only', "$Tip", 'setup/32_local_db_run.ps1')
  if ($listed.Code -ne 0) { return $null }
  $knows = [bool]"$($listed.Out)".Trim()
  if ($script:TipDbMemo -isnot [hashtable]) { $script:TipDbMemo = @{} }
  $script:TipDbMemo["$Tip"] = $knows
  return $knows
}

# The question of a switch to a branch of $Upd.DbLost with the paragraph q_upd_nodb right after its first line, before the other
# warnings (it is called after them); any other branch - the question as it is.
function Add-L2DbNote {
  param($Question, $BranchName, $ToLabel, $Upd)
  if ((-not $Upd) -or (@($Upd.DbLost) -cnotcontains $BranchName)) { return $Question }
  $note = T 'q_upd_nodb' $ToLabel
  $firstEnd = "$Question".IndexOf("`n")
  if ($firstEnd -lt 0) { return "$Question`n`n$note" }
  return "$($Question.Substring(0, $firstEnd))`n`n$note$($Question.Substring($firstEnd))"
}

# Can the name of a copy go on the command line of setup\23_update.bat? Not with " (it ends the quotes) or % (cmd expands it even
# in quotes) - such a copy is not offered at all.
function Test-L2CopyName {
  param($Rel)
  return ([bool]"$Rel" -and ("$Rel" -notmatch '["%]'))
}

# The copies of the bots' world for step 9 (Get-L2State): Copies - the whole ones the command line can carry (setup\23_world.ps1, no
# git), the newest first; Leave - for each branch of the main repository the newest of them made when the folder left it (the rule
# of Get-L2LeaveCopy, but a copy the command line cannot carry does not hide an older one).
function Get-L2WorldState {
  param($RootDir)
  $seen = @{ Copies = @(); Leave = @{} }
  try {
    $seen.Copies = @(Get-L2WorldCopies $RootDir | Where-Object { $_.Whole -and (Test-L2CopyName $_.Rel) })
    foreach ($branchName in $UpdateBranches) {
      $own = "refs/heads/$branchName"
      $seen.Leave[$branchName] = $seen.Copies | Where-Object { ($_.Kind -eq 'update') -and $_.Known -and $_.Done -and ($_.FromRef -ceq $own) -and ($_.ToRef -cne $own) } | Select-Object -First 1
    }
  } catch { $seen = @{ Copies = @(); Leave = @{} } }
  return $seen
}

# The button "Return the bots' data from a copy" of step 9 ($St - the state of Get-L2State): there with a whole copy whose name the
# command line can carry, not while step 23 runs; nothing - no button.
function Get-L2RestoreActs {
  param($St, $UpdateBat)
  $wholeCopies = @($St.WorldCopies | Where-Object { $_ -and $_.Whole -and (Test-L2CopyName $_.Rel) })
  if ((-not $St.UpdRunning) -and ($wholeCopies.Count -gt 0)) { return (New-L2RestoreAction $UpdateBat $wholeCopies) }
}

# "dev abc1234" for a ref and a SHA of tx.txt (refs/heads/<branch>, none, detached); no branch - the SHA; neither - a ZIP install.
function Get-L2CopyVersion {
  param($RefName, $ShaText)
  $branchPart = if ("$RefName" -match '^refs/heads/(.+)$') { $Matches[1] } else { '' }
  $shaPart = if ($ShaText -and ($ShaText -ne 'none') -and ($ShaText -ne 'unknown')) { Get-L2ShortSha "$ShaText" } else { '' }
  if ($branchPart -and $shaPart) { return "$branchPart $shaPart" }
  if ($shaPart) { return $shaPart }
  if ($branchPart) { return $branchPart }
  return (T 'upd_from_zip')
}

# The time of a copy to the minute (tx.txt / world.txt: yyyy-MM-dd HH:mm:ss).
function Get-L2CopyWhen {
  param($Copy)
  $when = "$($Copy.Time)"
  if ($when.Length -gt 16) { return $when.Substring(0, 16) }
  return $when
}

# A line of the list of copies: the time and what the copy is - an update (from - to), the world from before a return, or not known.
function Get-L2CopyText {
  param($Copy)
  $when = Get-L2CopyWhen $Copy
  if (-not $Copy.Known) { return (T 'rw_item_unknown' $when $Copy.Rel) }
  if ($Copy.Kind -eq 'world') { return (T 'rw_item_world' $when $Copy.FromRef) }
  return (T 'rw_item_update' $when (Get-L2CopyVersion $Copy.FromRef $Copy.FromSha) (Get-L2CopyVersion $Copy.ToRef $Copy.ToSha))
}

# The button "Switch: <branch>" of step 9. $Upd.Age of the branch: forward - the plain question (confirm, q_upd_switch); older - the
# window with the warning (q_world_older with the count of the commits of the current version not in the branch) and the choice about
# the world; not known - the plain question, or the window (q_world_maybe) when a copy made when leaving the branch is there
# ($LeaveCopy - Get-L2LeaveCopy). The window offers the copy only when there is one. A switch to a less stable branch gets the warning
# q_upd_unstable in every kind of the question (Add-L2UnstableNote); 14.12: a branch that would not find the MinGit of the project -
# the paragraph q_upd_nogit after it (Add-L2GitNote), the switch stays allowed; 30.12: a branch without the database of the folder -
# q_upd_nodb before both (Add-L2DbNote), allowed too.
function Get-L2SwitchAction {
  param($BranchName, $ToLabel, $NowLabel, $UpdateBat, $Upd, $LeaveCopy)
  $plainArgs = "-Branch $BranchName"
  if ($LeaveCopy -and (-not (Test-L2CopyName $LeaveCopy.Rel))) { $LeaveCopy = $null }
  $age = ''
  if ($Upd -and ($Upd.Age -is [hashtable]) -and $Upd.Age.ContainsKey($BranchName)) { $age = "$($Upd.Age[$BranchName])" }
  if (($age -eq 'forward') -or (($age -ne 'older') -and (-not $LeaveCopy))) {
    return (New-L2Action (T 'a_upd_switch' $ToLabel) $UpdateBat $plainArgs 'confirm' (Add-L2DbNote (Add-L2UnstableNote (Add-L2GitNote (T 'q_upd_switch' $NowLabel $ToLabel) $BranchName $ToLabel $Upd) $BranchName $ToLabel $Upd) $BranchName $ToLabel $Upd))
  }
  $act = New-L2Action (T 'a_upd_switch' $ToLabel) $UpdateBat $plainArgs 'world' ''
  if ($age -eq 'older') {
    $behind = -1
    if (($Upd.Behind -is [hashtable]) -and $Upd.Behind.ContainsKey($BranchName)) { $behind = [int]$Upd.Behind[$BranchName] }
    $act.Question = if ($behind -gt 0) { T 'q_world_older' $NowLabel $ToLabel $behind } else { T 'q_world_older_some' $NowLabel $ToLabel }
  } else { $act.Question = T 'q_world_maybe' $NowLabel $ToLabel }
  $act.Question = Add-L2UnstableNote (Add-L2GitNote $act.Question $BranchName $ToLabel $Upd) $BranchName $ToLabel $Upd
  $act.Question = Add-L2DbNote $act.Question $BranchName $ToLabel $Upd
  $act.KeepText = T 'world_keep'
  $act.CopyText = ''
  $act.CopyRel = ''
  if ($LeaveCopy) {
    $act.CopyText = T 'world_copy' (Get-L2CopyWhen $LeaveCopy) (Get-L2CopyVersion $LeaveCopy.FromRef $LeaveCopy.FromSha)
    $act.CopyRel = "$($LeaveCopy.Rel)"
  }
  return $act
}

# 03.12 (owner's quiz): is the switch to $BranchName a step to a less stable branch (the rank: main 0, stage 1, dev 2)? Only a switch
# to stage or dev: yes when the current branch ($Upd.Branch) is main / stage of a lower rank, or when it is not known - a ZIP install,
# a working branch, a detached HEAD. Never to main; not dev -> stage (the window of an older version says enough there).
function Test-L2LessStable {
  param($BranchName, $Upd)
  $stableRank = @{ main = 0; stage = 1; dev = 2 }
  if ($BranchName -cnotin 'stage', 'dev') { return $false }
  $nowBranch = if ($Upd -and (-not $Upd.Zip)) { "$($Upd.Branch)" } else { '' }
  if ($nowBranch -cnotin 'main', 'stage', 'dev') { return $true }
  return ($stableRank[$nowBranch] -lt $stableRank[$BranchName])
}

# The question of a switch with the warning about a less stable branch (q_upd_unstable, Test-L2LessStable) as its own paragraph right
# after the first line of the question; no warning - the question as it is.
function Add-L2UnstableNote {
  param($Question, $BranchName, $ToLabel, $Upd)
  if (-not (Test-L2LessStable $BranchName $Upd)) { return $Question }
  $note = T 'q_upd_unstable' $ToLabel
  $firstEnd = "$Question".IndexOf("`n")
  if ($firstEnd -lt 0) { return "$Question`n`n$note" }
  return "$($Question.Substring(0, $firstEnd))`n`n$note$($Question.Substring($firstEnd))"
}

# The button "Return the bots' data from a copy": the window lists $Copies (whole copies, the newest first).
function New-L2RestoreAction {
  param($UpdateBat, $Copies)
  $act = New-L2Action (T 'a_world_restore') $UpdateBat '' 'restore' ''
  $act.Copies = @($Copies | Where-Object { $_ -and (Test-L2CopyName $_.Rel) })
  return $act
}

# A copy for the command line of setup\23_update.bat: always in quotes (a name with a space, ( ) or & stays one argument for cmd);
# a name with " or % never gets here (Test-L2CopyName).
function Get-L2CopyArg {
  param($Rel)
  return "`"$Rel`""
}

# The arguments of a switch: -Branch X, with the copy chosen in the window also -WorldCopy <copy> (the soul and the roads, never the ledger).
function Get-L2SwitchArgs {
  param($Act, [bool]$UseCopy)
  if ($UseCopy -and $Act.CopyRel) { return "$($Act.Args) -WorldCopy $(Get-L2CopyArg $Act.CopyRel)" }
  return "$($Act.Args)"
}

# The arguments of a return: -RestoreWorld <copy>, with the box of the ledger also -Ledger.
function Get-L2RestoreArgs {
  param($Rel, [bool]$WithLedger)
  $made = "-RestoreWorld $(Get-L2CopyArg $Rel)"
  if ($WithLedger) { $made += ' -Ledger' }
  return $made
}

# ---------------------------------------------------------------- the windows (WinForms; built by the window of the wizard only)
# A window: a stack of parts from the top (texts wrap; one part may take the room left - Fill) and two buttons at the bottom right.
function New-L2Dialog {
  param($OkText, [int]$Wide, [int]$High, [int]$MinWide, [int]$MinHigh)
  $box = New-Object System.Windows.Forms.Form
  $box.Text = (T 'title')
  $box.Font = New-Object System.Drawing.Font('Segoe UI', 9.5)
  $box.StartPosition = 'CenterScreen'
  $box.MinimizeBox = $false
  $box.MaximizeBox = $false
  $box.ShowInTaskbar = $false
  $box.ClientSize = New-Object System.Drawing.Size($Wide, $High)
  $box.MinimumSize = New-Object System.Drawing.Size($MinWide, $MinHigh)
  $okButton = New-Object System.Windows.Forms.Button
  $okButton.Text = $OkText
  $okButton.DialogResult = [System.Windows.Forms.DialogResult]::OK
  $cancelButton = New-Object System.Windows.Forms.Button
  $cancelButton.Text = (T 'b_cancel')
  $cancelButton.DialogResult = [System.Windows.Forms.DialogResult]::Cancel
  $box.AcceptButton = $okButton
  $box.CancelButton = $cancelButton
  $box.Controls.AddRange(@($okButton, $cancelButton))
  $dialog = @{ Form = $box; Ok = $okButton; Cancel = $cancelButton; Stack = @(); Fill = $null; FillMin = 0; FillFit = $false; Act = $null }
  $box.Tag = $dialog
  $box.Add_Resize({ Set-L2DialogLayout $this.Tag })
  return $dialog
}

# A part of the stack: $Indent px from the left edge, $Gap px above it.
function Add-L2DialogPart {
  param($Dialog, $Part, [int]$Indent = 0, [int]$Gap = 8)
  $Dialog.Form.Controls.Add($Part)
  $Dialog.Stack += @{ Part = $Part; Indent = $Indent; Gap = $Gap }
}

function New-L2WrapLabel {
  param($Text)
  $label = New-Object System.Windows.Forms.Label
  $label.AutoSize = $false
  $label.Text = "$Text"
  return $label
}

# A read-only text that wraps and scrolls when the window is too low for all of it (the question of a switch; 03.12: the warning of
# a less stable branch makes it long). The text box breaks lines only at CR LF.
function New-L2ScrollText {
  param($Text)
  $textBox = New-Object System.Windows.Forms.TextBox
  $textBox.Multiline = $true
  $textBox.ReadOnly = $true
  $textBox.TabStop = $false
  $textBox.WordWrap = $true
  $textBox.BorderStyle = [System.Windows.Forms.BorderStyle]::None
  $textBox.BackColor = [System.Drawing.SystemColors]::Control
  $textBox.ScrollBars = [System.Windows.Forms.ScrollBars]::None
  $textBox.Text = ("$Text" -replace "`r?`n", "`r`n")
  return $textBox
}

# A radio button or a check box whose text wraps (AutoSize off, the box at the top left).
function New-L2Choice {
  param($TypeName, $Text)
  $choice = New-Object "System.Windows.Forms.$TypeName"
  $choice.AutoSize = $false
  $choice.Text = "$Text"
  $choice.CheckAlign = [System.Drawing.ContentAlignment]::TopLeft
  $choice.TextAlign = [System.Drawing.ContentAlignment]::TopLeft
  return $choice
}

# The height a part needs at a width: a label - its wrapped text; a radio button / a check box - its text beside the box (24 px).
function Get-L2PartHeight {
  param($Part, [int]$Wide)
  $flags = [System.Windows.Forms.TextFormatFlags]::WordBreak -bor [System.Windows.Forms.TextFormatFlags]::TextBoxControl
  if ($Part -is [System.Windows.Forms.Label]) {
    return ([System.Windows.Forms.TextRenderer]::MeasureText($Part.Text, $Part.Font, (New-Object System.Drawing.Size($Wide, 0)), $flags).Height + 2)
  }
  if ($Part -is [System.Windows.Forms.TextBox]) {
    # Measured beside a scroll bar and the margins of the box: the text never needs more than this, with the bar or without it.
    $textWide = [math]::Max(20, $Wide - [System.Windows.Forms.SystemInformation]::VerticalScrollBarWidth - 8)
    return ([System.Windows.Forms.TextRenderer]::MeasureText($Part.Text, $Part.Font, (New-Object System.Drawing.Size($textWide, 0)), $flags).Height + 6)
  }
  if ($Part -is [System.Windows.Forms.ButtonBase]) {
    $textHigh = [System.Windows.Forms.TextRenderer]::MeasureText($Part.Text, $Part.Font, (New-Object System.Drawing.Size([math]::Max(20, $Wide - 24), 0)), $flags).Height
    return [math]::Max(24, $textHigh + 6)
  }
  return $Part.Height
}

# The layout at the size the window has now: the buttons at the bottom right, the parts from the top, Fill gets the room left (at least
# FillMin; with FillFit - a scrolling text - no more than its text needs, and a scroll bar only when the room is less than that). A
# window too small for its parts leaves them over the buttons - Get-L2DialogProblems says so.
function Set-L2DialogLayout {
  param($Dialog)
  $box = $Dialog.Form
  $inner = $box.ClientSize
  foreach ($button in @($Dialog.Ok, $Dialog.Cancel)) {
    $button.Width = [math]::Max(96, [System.Windows.Forms.TextRenderer]::MeasureText($button.Text, $button.Font).Width + 28)
    $button.Height = 32
    $button.Top = $inner.Height - 12 - $button.Height
  }
  $Dialog.Cancel.Left = $inner.Width - 12 - $Dialog.Cancel.Width
  $Dialog.Ok.Left = $Dialog.Cancel.Left - 8 - $Dialog.Ok.Width
  $taken = 12
  foreach ($entry in $Dialog.Stack) {
    $entry.Part.Left = 12 + $entry.Indent
    $entry.Part.Width = [math]::Max(40, $inner.Width - 24 - $entry.Indent)
    if ($entry.Part -ne $Dialog.Fill) { $entry.Part.Height = Get-L2PartHeight $entry.Part $entry.Part.Width; $taken += $entry.Part.Height }
    $taken += $entry.Gap
  }
  if ($Dialog.Fill) {
    $fillRoom = $Dialog.Ok.Top - 12 - $taken
    if ($Dialog.FillFit) {
      $fillNeed = Get-L2PartHeight $Dialog.Fill $Dialog.Fill.Width
      $Dialog.Fill.ScrollBars = if ($fillNeed -gt $fillRoom) { [System.Windows.Forms.ScrollBars]::Vertical } else { [System.Windows.Forms.ScrollBars]::None }
      $fillRoom = [math]::Min($fillRoom, $fillNeed)
    }
    $Dialog.Fill.Height = [math]::Max($Dialog.FillMin, $fillRoom)
  }
  $nextTop = 12
  foreach ($entry in $Dialog.Stack) {
    $nextTop += $entry.Gap
    $entry.Part.Top = $nextTop
    $nextTop += $entry.Part.Height
  }
}

# The question of a switch to an older branch (or one not known, with a copy made when leaving it): the warning, the world - keep it
# (the default) or return the bots' memory from the copy (only when the action has one). The question scrolls when the window is too
# low for it (New-L2ScrollText, FillFit) - the size of the window stays.
function New-L2SwitchDialog {
  param($Act)
  $dialog = New-L2Dialog (T 'b_go') 680 460 620 440
  $dialog.Act = $Act
  $questionText = New-L2ScrollText $Act.Question
  $dialog.Fill = $questionText
  $dialog.FillMin = 80
  $dialog.FillFit = $true
  Add-L2DialogPart $dialog $questionText 0 0
  Add-L2DialogPart $dialog (New-L2WrapLabel (T 'world_choice')) 0 14
  $keep = New-L2Choice 'RadioButton' $Act.KeepText
  $keep.Checked = $true
  Add-L2DialogPart $dialog $keep 0 6
  $dialog.Keep = $keep
  $dialog.Copy = $null
  if ($Act.CopyRel) {
    $copyChoice = New-L2Choice 'RadioButton' $Act.CopyText
    Add-L2DialogPart $dialog $copyChoice 0 4
    Add-L2DialogPart $dialog (New-L2WrapLabel (T 'world_copy_hint')) 20 2
    $dialog.Copy = $copyChoice
  } else { Add-L2DialogPart $dialog (New-L2WrapLabel (T 'world_nocopy')) 20 2 }
  Set-L2DialogLayout $dialog
  return $dialog
}

function Read-L2SwitchDialog {
  param($Dialog)
  return (Get-L2SwitchArgs $Dialog.Act ([bool]($Dialog.Copy -and $Dialog.Copy.Checked)))
}

# The return of the bots' data: what happens, the copies (the newest first; nothing chosen - the button is off), the box of the ledger
# (off) with its risk.
function New-L2RestoreDialog {
  param($Act)
  $dialog = New-L2Dialog (T 'b_restore') 720 500 660 480
  $dialog.Act = $Act
  Add-L2DialogPart $dialog (New-L2WrapLabel (T 'rw_intro')) 0 0
  $copyList = New-Object System.Windows.Forms.ListBox
  $copyList.IntegralHeight = $false
  $copyList.HorizontalScrollbar = $true
  foreach ($copy in @($Act.Copies)) { [void]$copyList.Items.Add((Get-L2CopyText $copy)) }
  $dialog.Fill = $copyList
  $dialog.FillMin = 60
  Add-L2DialogPart $dialog $copyList 0 6
  $ledgerBox = New-L2Choice 'CheckBox' (T 'rw_ledger')
  $ledgerBox.Checked = $false
  Add-L2DialogPart $dialog $ledgerBox 0 10
  Add-L2DialogPart $dialog (New-L2WrapLabel (T 'rw_ledger_risk')) 20 2
  $dialog.List = $copyList
  $dialog.Ledger = $ledgerBox
  $dialog.Ok.Enabled = $false
  $copyList.Add_SelectedIndexChanged({ $this.FindForm().Tag.Ok.Enabled = ($this.SelectedIndex -ge 0) })
  Set-L2DialogLayout $dialog
  return $dialog
}

function Read-L2RestoreDialog {
  param($Dialog)
  $at = $Dialog.List.SelectedIndex
  if ($at -lt 0) { return $null }
  $picked = @($Dialog.Act.Copies)[$at]
  return (Get-L2RestoreArgs $picked.Rel $Dialog.Ledger.Checked)
}

# Shows a window built by New-L2SwitchDialog / New-L2RestoreDialog: the arguments of the choice ($ReadName - its Read-L2... function),
# $null - cancelled.
function Show-L2WorldDialog {
  param($Dialog, $ReadName)
  try {
    if ($Dialog.Form.ShowDialog() -ne [System.Windows.Forms.DialogResult]::OK) { return $null }
    return (& $ReadName $Dialog)
  } finally { $Dialog.Form.Dispose() }
}

# -SmokeTest: both windows with the longest texts of this language - a switch to an older branch with a copy (the longest branch label,
# 99999 commits), a branch not known with a copy, a switch without a copy (all three from dev to stage - no warning), a switch to dev
# from a branch not known with a copy (the longer of the questions older / not known, with the warning of a less stable branch and,
# 14.12, the paragraph of a branch that would not find the MinGit of the project; 30.12, of one without the database of the folder),
# the return with copies of every kind.
function Get-L2WorstDialogs {
  param()
  $longLabel = ''
  foreach ($branchName in $UpdateBranches) {
    $branchLabel = "$(T "br_$branchName") ($branchName)"
    if ($branchLabel.Length -gt $longLabel.Length) { $longLabel = $branchLabel }
  }
  $fakeSha = 'a' * 40
  $leave = [pscustomobject]@{ Rel = 'backup\update_20261203_101010'; Dir = ''; Kind = 'update'; Time = '2026-12-03 10:10:10'; FromRef = 'refs/heads/stage'; FromSha = $fakeSha
    ToRef = 'refs/heads/stage'; ToSha = $fakeSha; Done = $true; Known = $true; Whole = $true }
  $olderUpd = @{ Branch = 'dev'; Age = @{ stage = 'older' }; Behind = @{ stage = 99999 } }
  $made = @()
  $made += @{ Name = 'switch, older, a copy'; Dialog = (New-L2SwitchDialog (Get-L2SwitchAction 'stage' $longLabel $longLabel $Setup $olderUpd $leave)) }
  $made += @{ Name = 'switch, not known, a copy'; Dialog = (New-L2SwitchDialog (Get-L2SwitchAction 'stage' $longLabel $longLabel $Setup @{ Branch = 'dev' } $leave)) }
  $made += @{ Name = 'switch, older, no copy'; Dialog = (New-L2SwitchDialog (Get-L2SwitchAction 'stage' $longLabel $longLabel $Setup $olderUpd $null)) }
  $unsureActs = @((Get-L2SwitchAction 'dev' $longLabel $longLabel $Setup @{ Branch = ''; GitLost = @('dev'); DbLost = @('dev') } $leave),
    (Get-L2SwitchAction 'dev' $longLabel $longLabel $Setup @{ Branch = ''; Age = @{ dev = 'older' }; Behind = @{ dev = 99999 }; GitLost = @('dev'); DbLost = @('dev') } $leave))
  $unsureAct = @($unsureActs | Sort-Object { "$($_.Question)".Length } -Descending)[0]
  $made += @{ Name = 'switch to dev, the branch not known, a copy, the warning'; Dialog = (New-L2SwitchDialog $unsureAct) }
  $world = [pscustomobject]@{ Rel = 'backup\world_20261203_111111'; Dir = ''; Kind = 'world'; Time = '2026-12-03 11:11:11'; FromRef = 'backup\update_20261203_101010'; FromSha = $fakeSha
    ToRef = ''; ToSha = ''; Done = $true; Known = $true; Whole = $true }
  $unknown = [pscustomobject]@{ Rel = 'backup\update_20261203_090909'; Dir = ''; Kind = 'update'; Time = '2026-12-03 09:09:09'; FromRef = ''; FromSha = ''; ToRef = ''; ToSha = ''
    Done = $false; Known = $false; Whole = $true }
  $copies = @($world, $leave, $unknown) * 4
  $made += @{ Name = 'return'; Dialog = (New-L2RestoreDialog (New-L2RestoreAction $Setup $copies)) }
  return $made
}

# -SmokeTest: a part of the window over the buttons or past the right edge, the room of the list under its minimum, the buttons past
# the left edge - at the size the window has now.
function Get-L2DialogProblems {
  param($Dialog, $Name)
  $found = @()
  $box = $Dialog.Form
  $shownSize = "$($box.Width)x$($box.Height)"
  $limit = $Dialog.Ok.Top - 6
  foreach ($entry in $Dialog.Stack) {
    $part = $entry.Part
    $what = if ($part -is [System.Windows.Forms.ListBox]) { 'the list of copies' } else { "$($part.Text)" -replace "`r?`n", ' ' }
    if ($what.Length -gt 40) { $what = $what.Substring(0, 40) + '...' }
    if (($part.Top -lt 0) -or ($part.Bottom -gt $limit) -or ($part.Right -gt ($box.ClientSize.Width - 6))) {
      $found += "cut window part '$what' in '$Name' (bottom $($part.Bottom), the buttons at $($Dialog.Ok.Top); $script:Lang, $shownSize)"
    }
  }
  $fillWhat = if ($Dialog.Fill -is [System.Windows.Forms.ListBox]) { 'the list of copies' } else { 'the question' }
  if ($Dialog.Fill -and ($Dialog.Fill.Height -lt $Dialog.FillMin)) { $found += "$fillWhat in '$Name' is $($Dialog.Fill.Height) px ($script:Lang, $shownSize)" }
  if ($Dialog.Ok.Left -lt 12) { $found += "cut window buttons in '$Name' ($script:Lang, $shownSize)" }
  return $found
}
