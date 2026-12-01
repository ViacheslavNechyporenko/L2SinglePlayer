# Step 20: the setup wizard - one window instead of a dozen .bat files run in an order only the README knows.
# Shows the steps of the installation in order, and for each: what is there already, what is missing, what to press, and what the
# step's log said in plain words. It installs nothing itself: every button starts the author's own step (setup\NN_*.bat) in its own
# console window - passwords are typed there, admin rights are asked there, logs go to setup\logs as always.
# Read-only checks: files of the project, Windows services and registry keys of MariaDB (step 19), the hosts file, the port in the
# URL line of the game server's database config (never the password), running java / the chat model's port.
#  20_wizard.bat            the window (Russian or English - the button in the corner; remembered in logs\20_wizard_lang.txt)
#  20_wizard.ps1 -Check     no window: the same steps and states as text (for a report or a quick look)
#  20_wizard.ps1 -SmokeTest the window is built, every step and both languages are shown once, then it closes by itself
param([switch]$Check, [switch]$SmokeTest, [string]$Lang = '')
$ErrorActionPreference = 'Continue'
$Setup = $PSScriptRoot
$Root  = Split-Path -Parent $Setup
$Logs  = Join-Path $Setup 'logs'
New-Item -ItemType Directory -Force -Path $Logs | Out-Null
. (Join-Path $Setup '19_find_mariadb.ps1')

# ---------------------------------------------------------------- texts (setup\20_wizard_text.json: "ru" and "en")
$AllText = ConvertFrom-Json ([IO.File]::ReadAllText((Join-Path $Setup '20_wizard_text.json'), [Text.Encoding]::UTF8))
$CfgFile = Join-Path $Logs '20_wizard_lang.txt'
if (-not $Lang -and (Test-Path $CfgFile)) { $Lang = ([IO.File]::ReadAllText($CfgFile)).Trim() }
if ($Lang -notin 'ru', 'en') { $Lang = if ([Globalization.CultureInfo]::CurrentUICulture.TwoLetterISOLanguageName -eq 'ru') { 'ru' } else { 'en' } }
function T($key) {
  $phrase = $AllText.($script:Lang).$key
  if (-not $phrase) { $phrase = $AllText.en.$key }
  if (-not $phrase) { return $key }
  if ($args.Count -gt 0) { return [string]::Format($phrase, [object[]]$args) }
  return $phrase
}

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

function Test-L2LogHas($logName, $marker) {
  $content = Read-L2Text (Join-Path $Logs $logName)
  return ([bool]$content -and $content.Contains($marker))
}

# The port of the URL line of the game server's database config; 0 - no config yet. Only that line is looked at.
function Get-L2UrlPort {
  $ini = Join-Path $Root 'server\game\config\Database.ini'
  if (-not (Test-Path $ini)) { return 0 }
  foreach ($line in ("$(Read-L2Text $ini)" -split "`r?`n")) {
    if ($line -match '^URL\s*=\s*jdbc:(?:mysql|mariadb)://[^/:\s]+(?::(\d+))?/') {
      if ($Matches[1]) { return [int]$Matches[1] }
      return 3306
    }
  }
  return 0
}

function Get-L2State {
  $st = @{}
  $tools = Join-Path $Root 'tools'
  $st.Jdk = [bool](Get-ChildItem $tools -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1)
  $st.Ant = [bool](Get-ChildItem $tools -Directory -Filter 'apache-ant-*' -ErrorAction SilentlyContinue | Select-Object -First 1)
  $st.Zip = Test-Path (Join-Path $Root 'L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip')
  # What stops step 1 (setup\01_setup checks the same): no git, a path with spaces / non-English letters, Program Files.
  $st.Git = [bool](Get-Command git -ErrorAction SilentlyContinue)
  $st.PathBad = [bool](($Root -match '\s') -or ($Root -match '[^\x00-\x7F]') -or ($Root -match '(?i)\\Program Files'))
  $st.Server = Test-Path (Join-Path $Root 'server\game\config')
  $st.Db = @(Get-L2MariaDb)
  $st.DbRec = $st.Db | Where-Object { $_.Recommended } | Select-Object -First 1
  $st.DbLogOk = Test-L2LogHas '02_database.log' 'SETUP 02 FINISHED'
  $st.UrlPort = Get-L2UrlPort
  $st.Geo = @(Get-ChildItem (Join-Path $Root 'server\game\data\geodata') -Filter *.l2j -File -ErrorAction SilentlyContinue).Count
  $src = Join-Path $Root 'geodata_src'
  $st.SrcL2d = @(Get-ChildItem $src -Filter *.l2d -File -ErrorAction SilentlyContinue).Count
  $st.SrcL2j = @(Get-ChildItem $src -Recurse -File -ErrorAction SilentlyContinue | Where-Object { $_.Extension -in '.l2j', '.zip' }).Count
  $jar = Join-Path $Root 'server\libs\GameServer.jar'
  $st.BotsLogOk = Test-L2LogHas '09_build_bots.log' 'SETUP 09 FINISHED'
  $st.Kb = Test-Path (Join-Path $Root 'server\game\data\aibots\kb')
  $newest = Get-ChildItem (Join-Path $Root 'src\aibots') -Filter *.java -File -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1
  $st.Stale = [bool]($newest -and (Test-Path $jar) -and ($newest.LastWriteTime -gt (Get-Item $jar).LastWriteTime))
  $st.LlmBin = Test-Path (Join-Path $Root 'llm\bin\llama-server.exe')
  $model4 = Join-Path $Root 'llm\models\Qwen3-4B-Q4_K_M.gguf'
  $st.Model4 = [bool]((Test-Path $model4) -and ((Get-Item $model4).Length -gt 2000000000))
  $st.Model8 = Test-Path (Join-Path $Root 'llm\models\Qwen3-8B-Q4_K_M.gguf')
  $st.Client = Test-Path (Join-Path $Root 'client\system\l2.exe')
  $st.Hosts = $false
  $hostsFile = Join-Path $env:SystemRoot 'System32\drivers\etc\hosts'
  if (Test-Path $hostsFile) {
    foreach ($line in ("$(Read-L2Text $hostsFile)" -split "`r?`n")) { if ($line -match '^\s*127\.0\.0\.1\s+(.*\s)?l2authd\.lineage2\.com(\s|$)') { $st.Hosts = $true } }
  }
  $st.ServerRunning = [bool](Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' })
  $st.LlmAnswers = Test-L2DbPort 8080
  # The Game server's memory limit (-Xmx of java.cfg, setup\21_server_memory) and whether a late run ran out of it.
  $st.HeapGb = 0
  $javaCfg = Join-Path $Root 'server\game\java.cfg'
  if ("$(Read-L2Text $javaCfg)" -match '-Xmx(\d+)[gG]') { $st.HeapGb = [int]$Matches[1] }
  $st.Oom = $false
  foreach ($errName in 'error0.log', 'error1.log') {
    $errFile = Join-Path $Root "server\game\log\$errName"
    if ((Test-Path $errFile) -and ((Get-Item $errFile).Length -lt 20MB) -and ("$(Read-L2Text $errFile)".Contains('OutOfMemoryError'))) { $st.Oom = $true }
  }
  return $st
}

# ---------------------------------------------------------------- the steps
function New-L2Action($label, $file, $arguments, $kind) { return @{ Label = $label; File = $file; Args = $arguments; Kind = $kind } }
function New-L2Step($id, $status, $lines, $actions, $logName) {
  return [pscustomobject]@{ Id = $id; Title = (T "s_$id"); Status = $status; Lines = @($lines); Actions = @($actions); Log = $logName }
}

function Get-L2Steps($st) {
  $steps = @()

  # 1. Build
  $lines = @(); $acts = @()
  if ($st.Jdk -and $st.Ant -and $st.Zip) { $status = 'done'; $lines += (T 'build_done') }
  else {
    $status = 'ready'; $miss = @()
    if (-not $st.Jdk) { $miss += 'JDK 27' }
    if (-not $st.Ant) { $miss += 'Apache Ant' }
    if (-not $st.Zip) { $miss += 'L2J Mobius (build)' }
    $lines += (T 'build_miss' ($miss -join ', '))
    if ($st.PathBad) { $status = 'blocked'; $lines += (T 'build_path' $Root) }
    if (-not $st.Git) { $status = 'blocked'; $lines += (T 'build_git') }
    if ($status -eq 'ready') { $lines += (T 'build_need'); $acts += (New-L2Action (T 'a_build') (Join-Path $Setup '01_setup.bat') '' 'run') }
  }
  $steps += (New-L2Step 'build' $status $lines $acts '01_setup.log')

  # 2. Database
  $lines = @(); $acts = @(); $logName = '02_database.log'
  foreach ($db in $st.Db) {
    $service = if ($db.Service) { "$($db.Service) ($($db.State))" } else { T 'db_noservice' }
    $answer = if ($db.Answers) { T 'db_answers' } else { T 'db_silent' }
    $lines += (T 'db_found' $db.Product $db.Version $db.Dir $service $db.Port $answer)
  }
  $answering = @($st.Db | Where-Object { $_.Answers } | ForEach-Object { $_.Port })
  if ($answering.Count -gt 1) { $lines += (T 'db_several' ($answering -join ', ')) }
  $rec = $st.DbRec
  if (-not $rec) { $status = 'blocked'; $lines += (T 'db_none') }
  else {
    $lines += (T 'db_rec' $rec.Product $rec.Version $rec.Port)
    if ($st.Server -and $st.DbLogOk) {
      if ($st.UrlPort -eq $rec.Port) { $status = 'done'; $lines += (T 'db_done'); $lines += (T 'db_port_ok' $st.UrlPort) }
      else {
        $status = 'fix'; $logName = '18_db_port.log'
        $lines += (T 'db_port_bad' $st.UrlPort $rec.Port)
        if ($st.ServerRunning) { $lines += (T 'server_running') }
        else { $acts += (New-L2Action (T 'a_port' $rec.Port) (Join-Path $Setup '18_db_port.bat') "-Port $($rec.Port)" 'run') }
      }
    }
    elseif (-not $st.Zip) { $status = 'blocked'; $lines += (T 'db_need_build') }
    else { $status = 'ready'; $lines += (T 'db_ready'); $acts += (New-L2Action (T 'a_db') (Join-Path $Setup '02_database.bat') '' 'run') }
  }
  $acts += (New-L2Action (T 'a_find_db') (Join-Path $Setup '19_find_mariadb.bat') '' 'run')
  $steps += (New-L2Step 'db' $status $lines $acts $logName)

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
  if (-not ($st.Zip -and $st.Server)) { $status = 'blocked'; $lines += (T 'bots_need') }
  elseif ($st.BotsLogOk -and $st.Kb -and -not $st.Stale) { $status = 'done'; $lines += (T 'bots_done') }
  else {
    if ($st.Stale) { $lines += (T 'bots_stale') }
    $lines += (T 'bots_ready')
    if ($st.ServerRunning) { $status = 'blocked'; $lines += (T 'server_running') }
    else { $status = 'ready'; $acts += (New-L2Action (T 'a_bots') (Join-Path $Setup '09_build_bots.bat') '' 'run') }
  }
  $steps += (New-L2Step 'bots' $status $lines $acts '09_build_bots.log')

  # 5. Language model
  $lines = @(); $acts = @()
  if ($st.LlmBin -and $st.Model4) {
    $status = 'done'; $lines += (T 'llm_done')
    if ($st.Model8) { $lines += (T 'llm_8b_yes') }
    else { $lines += (T 'llm_8b_no'); $acts += (New-L2Action (T 'a_llm8') (Join-Path $Setup '11_llm_8b.bat') '' 'run') }
  }
  else { $status = 'ready'; $lines += (T 'llm_need'); $acts += (New-L2Action (T 'a_llm') (Join-Path $Setup '08_llm.bat') '' 'run') }
  $steps += (New-L2Step 'llm' $status $lines $acts '08_llm.log')

  # 6. Client
  $lines = @(); $acts = @()
  if (-not $st.Client) { $status = 'blocked'; $lines += (T 'client_none'); $acts += (New-L2Action (T 'a_client_folder') (Join-Path $Root 'client') '' 'folder') }
  elseif ($st.Hosts) { $status = 'done'; $lines += (T 'client_done') }
  else { $status = 'ready'; $lines += (T 'client_ready'); $acts += (New-L2Action (T 'a_client') (Join-Path $Setup '03_client.bat') '' 'run') }
  $steps += (New-L2Step 'client' $status $lines $acts '03_client.log')

  # 7. Launch
  $lines = @(); $acts = @()
  if (-not ($st.Server -and $st.DbLogOk -and $st.BotsLogOk)) { $status = 'blocked'; $lines += (T 'play_need') }
  else {
    $status = 'info'; $lines += (T 'play_hint')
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
    if (-not $st.ServerRunning) {
      foreach ($size in 8, 12, 16) { if ($size -ne $st.HeapGb) { $acts += (New-L2Action (T 'a_mem' $size) (Join-Path $Setup '21_server_memory.bat') "-Gb $size" 'run') } }
    }
  }
  $steps += (New-L2Step 'play' $status $lines $acts '05_admin.log')
  return $steps
}

# The end of a step's log and what it means in plain words.
function Get-L2LogView($logName) {
  $file = Join-Path $Logs $logName
  if (-not (Test-Path $file)) { return @{ File = $file; Hints = @((T 'h_nolog')); Tail = '' } }
  $content = Read-L2Text $file
  if ($null -eq $content) { return @{ File = $file; Hints = @((T 'h_busy')); Tail = '' } }
  $hints = @()
  if ($content -match 'SETUP \d+\w*(?: UNDO)? FAILED: ([^\r\n]+)') { $hints += (T 'h_failed' $Matches[1]) }
  elseif ($content -match 'SETUP \d+\w*(?: UNDO)? FINISHED') { $hints += (T 'h_finished') }
  if ($content -match "Git is not installed|'git' is not recognized") { $hints += (T 'h_nogit') }
  if ($content -match 'has a space in its path|non-English letters in its path|inside Program Files') { $hints += (T 'h_path') }
  if ($content -match 'mysql\.exe not found') { $hints += (T 'h_db_notfound') }
  if ($content -match 'Root login failed|Could not log in as root') { $hints += (T 'h_root') }
  if ($content -match 'Server is running') { $hints += (T 'h_running') }
  if ($content -match 'anchor not found') { $hints += (T 'h_anchor') }
  if ($content -match 'Ant build failed|BUILD FAILED') { $hints += (T 'h_build') }
  if ($content -match 'Download failed|size mismatch|could not be resolved|Unable to connect') { $hints += (T 'h_download') }
  if ($content -match 'Build zip not found|is not unpacked yet') { $hints += (T 'h_nosource') }
  $all = $content -split "`r?`n"
  $tail = ($all | Select-Object -Last 40) -join "`r`n"
  return @{ File = $file; Hints = $hints; Tail = $tail }
}

function Start-L2Action($act) {
  if ($act.Kind -eq 'folder') {
    New-Item -ItemType Directory -Force -Path $act.File | Out-Null
    Start-Process -FilePath 'explorer.exe' -ArgumentList "`"$($act.File)`""
    return $null
  }
  if (-not (Test-Path $act.File)) { return $null }
  $launch = @{ FilePath = $act.File; WorkingDirectory = (Split-Path -Parent $act.File); PassThru = $true }
  if ($act.Args) { $launch.ArgumentList = $act.Args }
  return (Start-Process @launch)
}

# ---------------------------------------------------------------- no window: the steps as text
if ($Check) {
  try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }
  foreach ($step in (Get-L2Steps (Get-L2State))) {
    "`n[$(T "st_$($step.Status)")] $($step.Title)"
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
$script:Steps = @()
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
$form.MinimumSize = New-Object System.Drawing.Size(860, 560)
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
[void]$list.Columns.Add('', 170)
[void]$list.Columns.Add('', 168)

$lblTitle = New-Object System.Windows.Forms.Label
$lblTitle.SetBounds(368, 52, 660, 28)
$lblTitle.Font = New-Object System.Drawing.Font('Segoe UI', 13, [System.Drawing.FontStyle]::Bold)
$lblTitle.Anchor = $anchorTop -bor $anchorLeft -bor $anchorRight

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

function Show-L2Step($index) {
  if (($index -lt 0) -or ($index -ge $script:Steps.Count)) { return }
  $step = $script:Steps[$index]
  $lblTitle.Text = "$($step.Title) - $(T "st_$($step.Status)")"
  $txtInfo.Text = ($step.Lines -join "`r`n`r`n")
  $panel.Controls.Clear()
  foreach ($act in $step.Actions) {
    $button = New-Object System.Windows.Forms.Button
    $button.Text = $act.Label
    $button.AutoSize = $true
    $button.Height = 32
    $button.Padding = New-Object System.Windows.Forms.Padding(8, 2, 8, 2)
    $button.Tag = $act
    $button.Add_Click({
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
  $view = Get-L2LogView $step.Log
  $script:LogFile = $view.File
  $txtLog.Text = (($view.Hints -join "`r`n") + "`r`n`r`n" + $view.Tail)
  $btnLog.Enabled = (Test-Path $view.File)
}

function Update-L2View {
  $form.Text = (T 'title')
  $lblSub.Text = (T 'subtitle')
  $btnRefresh.Text = (T 'refresh')
  $btnLog.Text = (T 'open_log')
  $lblLog.Text = (T 'log_title')
  $list.Columns[0].Text = (T 'col_step')
  $list.Columns[1].Text = (T 'col_state')
  $keep = if ($list.SelectedIndices.Count -gt 0) { $list.SelectedIndices[0] } else { -1 }
  $script:Steps = @(Get-L2Steps (Get-L2State))
  if ($keep -lt 0) {
    $keep = 0
    for ($i = 0; $i -lt $script:Steps.Count; $i++) { if ($script:Steps[$i].Status -ne 'done') { $keep = $i; break } }
  }
  $list.BeginUpdate()
  $list.Items.Clear()
  foreach ($step in $script:Steps) {
    $item = New-Object System.Windows.Forms.ListViewItem($step.Title)
    [void]$item.SubItems.Add((T "st_$($step.Status)"))
    $item.ForeColor = switch ($step.Status) {
      'done' { [System.Drawing.Color]::FromArgb(0, 120, 40) }
      'ready' { [System.Drawing.Color]::FromArgb(0, 90, 160) }
      'info' { [System.Drawing.Color]::FromArgb(0, 90, 160) }
      default { [System.Drawing.Color]::FromArgb(190, 80, 0) }
    }
    [void]$list.Items.Add($item)
  }
  $list.EndUpdate()
  if ($script:Steps.Count -gt 0) { $list.Items[$keep].Selected = $true; Show-L2Step $keep }
  # A step still runs: its status line in the language of the window (01.12: it stayed English after the switch to Russian).
  if ($script:Running -and $script:RunningAct) {
    $runLabel = $script:RunningAct.Label
    foreach ($step in $script:Steps) {
      foreach ($act in $step.Actions) {
        if (($act.File -eq $script:RunningAct.File) -and ("$($act.Args)" -eq "$($script:RunningAct.Args)")) { $runLabel = $act.Label }
      }
    }
    $lblStatus.Text = (T 'running_action' $runLabel)
  }
}

function Set-L2Language($code) {
  $script:Lang = $code
  if (-not $SmokeTest) { [IO.File]::WriteAllText($CfgFile, $code) }
  Update-L2View
}

$list.Add_SelectedIndexChanged({ if ($list.SelectedIndices.Count -gt 0) { Show-L2Step $list.SelectedIndices[0] } })
$btnRefresh.Add_Click({ $lblStatus.Text = ''; Update-L2View })
$btnRu.Add_Click({ Set-L2Language 'ru' })
$btnEn.Add_Click({ Set-L2Language 'en' })
$btnLog.Add_Click({ if ($script:LogFile -and (Test-Path $script:LogFile)) { Start-Process -FilePath 'notepad.exe' -ArgumentList "`"$($script:LogFile)`"" } })
$timer.Add_Tick({
  if ($script:Running -and $script:Running.HasExited) {
    $script:Running = $null
    $script:RunningAct = $null
    $timer.Stop()
    Update-L2View
    $lblStatus.Text = (T 'action_done')
  }
})

$failed = $null
try {
  Update-L2View
  if ($SmokeTest) {
    # Every step and both languages once - a mistake in a text key or a control shows up here, not at the user's first click.
    foreach ($code in 'en', 'ru') {
      $script:Lang = $code
      Update-L2View
      for ($i = 0; $i -lt $script:Steps.Count; $i++) { $list.Items[$i].Selected = $true; Show-L2Step $i }
    }
    $closer = New-Object System.Windows.Forms.Timer
    $closer.Interval = 1500
    $closer.Add_Tick({ $closer.Stop(); $form.Close() })
    $closer.Start()
  }
  [void]$form.ShowDialog()
} catch { $failed = $_ }
$timer.Dispose()
$form.Dispose()
if ($SmokeTest) {
  if ($failed) { "SMOKE TEST FAILED: $($failed.Exception.Message) at line $($failed.InvocationInfo.ScriptLineNumber)"; exit 1 }
  "SMOKE TEST OK: $($script:Steps.Count) steps, languages ru + en"
} elseif ($failed) {
  [void][System.Windows.Forms.MessageBox]::Show("$($failed.Exception.Message)`n`nline $($failed.InvocationInfo.ScriptLineNumber)", 'L2SinglePlayer')
}
