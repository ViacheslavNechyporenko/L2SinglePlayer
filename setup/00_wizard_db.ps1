# The setup wizard, part 5 (24.12, ADR-0106, owner's quiz "move the Database step out"): step 2 "Database" - the servers of MariaDB
# found on this PC (step 19), the recommended one and the port of the URL line of the game server's database config (step 18), the
# database of the project (step 02), MariaDB as a Windows service (step 29) and the local database of this folder (step 32).
# Dot-sourced by setup\00_wizard.ps1 after setup\32_local_db_lib.ps1. Only functions here, no top-level code; they use T, New-L2Action,
# New-L2Step and Get-L2NewerLog of 00_wizard_steps.ps1, $Setup of the wizard and the state of Get-L2State ($st.Db, DbRec, DbLogOk,
# LocalDb, LocalDbRun, UrlPort, Server, Zip, ServerRunning). Read-only: nothing here starts a step.
#  Get-L2DbStep           step 2: status, lines, buttons; a folder with the mark of the local database - Get-L2DbLocalStep
#  Get-L2DbLocalStep      step 2 of a folder with the mark of the local database (step 32, setup\32_local_db_lib.ps1)

# Step 2 of Get-L2Steps. 24.12 (step 32): a new folder (no server folder or no finished step 02 yet) gets the local database first
# (confirm q_local_db), the way of the system after it and db_choice, and is ready without a server; a folder on the system - as before;
# the mark of the local database - its own view (Get-L2DbLocalStep).
function Get-L2DbStep {
  param($st)
  if ($st.LocalDb) {
    return (Get-L2DbLocalStep $st)
  }
  $lines = @()
  $acts = @()
  $logName = Get-L2NewerLog '02_database.log' '29_mariadb.log'
  foreach ($db in $st.Db) {
    if ($db.Service) {
      $service = "$($db.Service) ($($db.State))"
    }
    else {
      $service = T 'db_noservice'
    }
    if ($db.Answers) {
      $answer = T 'db_answers'
    }
    else {
      $answer = T 'db_silent'
    }
    $lines += (T 'db_found' $db.Product $db.Version $db.Dir $service $db.Port $answer)
    # 04.12: a server without utf8mb4 (step 19 TooOld) is never recommended - say why and what to install.
    if ($db.TooOld) {
      $lines += (T 'db_old' $db.Product $db.Version $db.Dir)
    }
  }
  $answering = @($st.Db | Where-Object { $_.Answers } | ForEach-Object { $_.Port })
  if ($answering.Count -gt 1) {
    $lines += (T 'db_several' ($answering -join ', '))
  }
  $rec = $st.DbRec
  $freshFolder = -not ($st.Server -and $st.DbLogOk)
  if ($freshFolder) {
    $acts += (New-L2Action (T 'a_local_db') (Join-Path $Setup '32_local_db.bat') '' 'confirm' (T 'q_local_db'))
  }
  if (-not $rec) {
    $status = 'blocked'
    $acts += (New-L2Action (T 'a_mariadb') (Join-Path $Setup '29_mariadb.bat') '' 'confirm' (T 'q_mariadb'))
    if ($freshFolder) {
      $status = 'ready'
    }
    # 04.12 (owner's quiz): servers were found, but every one is too old (no utf8mb4) - say that, not "none found".
    # 05.12 (owner's quiz): only when all of them are too old (a usable one without a client next to an old one - db_none, as before).
    if ((@($st.Db).Count -gt 0) -and (@($st.Db | Where-Object { -not $_.TooOld }).Count -eq 0)) {
      $lines += (T 'db_only_old')
    }
    else {
      $lines += (T 'db_none')
    }
  }
  else {
    $lines += (T 'db_rec' $rec.Product $rec.Version $rec.Port)
    if ($st.Server -and $st.DbLogOk) {
      if ($st.UrlPort -eq $rec.Port) {
        $status = 'done'
        $lines += (T 'db_done')
        $lines += (T 'db_port_ok' $st.UrlPort)
      }
      else {
        $status = 'fix'
        $logName = '18_db_port.log'
        $lines += (T 'db_port_bad' $st.UrlPort $rec.Port)
        if ($st.ServerRunning) {
          $lines += (T 'server_running')
        }
        else {
          $acts += (New-L2Action (T 'a_port' $rec.Port) (Join-Path $Setup '18_db_port.bat') "-Port $($rec.Port)" 'run')
        }
      }
    }
    elseif (-not $st.Zip) {
      $status = 'blocked'
      $lines += (T 'db_need_build')
    }
    else {
      $status = 'ready'
      $lines += (T 'db_ready')
      $acts += (New-L2Action (T 'a_db') (Join-Path $Setup '02_database.bat') '' 'run')
    }
  }
  if ($freshFolder) {
    $lines += (T 'db_choice')
  }
  $acts += (New-L2Action (T 'a_find_db') (Join-Path $Setup '19_find_mariadb.bat') '' 'run')
  return (New-L2Step 'db' $status $lines $acts $logName)
}

# 24.12 (step 32): step 2 with the mark - its line and step 02 (a wrong port too, never 18) or step 32; no servers of the system, no
# 29 / 18 / 19. A mark being made or one that cannot be read - step 32 again.
function Get-L2DbLocalStep {
  param($st)
  $markState = $st.LocalDb
  if ($markState.State -ne 'ready') {
    if ($markState.State -eq 'creating') {
      $fixLine = T 'db_local_creating'
    }
    else {
      $fixLine = T 'db_local_bad' $markState.Why
    }
    $fixAct = New-L2Action (T 'a_local_db_fix') (Join-Path $Setup '32_local_db.bat') '' 'run'
    return (New-L2Step 'db' 'fix' @($fixLine) @($fixAct) '32_local_db.log')
  }
  if ($true -eq $st.LocalDbRun) {
    $runWord = T 'db_local_on'
  }
  elseif ($false -eq $st.LocalDbRun) {
    $runWord = T 'db_local_off'
  }
  else {
    $runWord = T 'db_local_unknown'
  }
  $lines = @(T 'db_local' $markState.Version $markState.Port $runWord)
  $acts = @()
  $dbAct = New-L2Action (T 'a_db') (Join-Path $Setup '02_database.bat') '' 'run'
  if ($st.Server -and $st.DbLogOk -and ($st.UrlPort -eq $markState.Port)) {
    $status = 'done'
    $lines += (T 'db_done')
    $lines += (T 'db_port_ok' $st.UrlPort)
  }
  elseif ($st.Server -and $st.DbLogOk) {
    $status = 'fix'
    $lines += (T 'db_local_port_bad' $st.UrlPort $markState.Port)
    if ($st.ServerRunning) {
      $lines += (T 'server_running')
    }
    else {
      $acts += $dbAct
    }
  }
  elseif (-not $st.Zip) {
    $status = 'blocked'
    $lines += (T 'db_need_build')
  }
  else {
    $status = 'ready'
    $lines += (T 'db_local_ready')
    $acts += $dbAct
  }
  return (New-L2Step 'db' $status $lines $acts (Get-L2NewerLog '02_database.log' '32_local_db.log'))
}
