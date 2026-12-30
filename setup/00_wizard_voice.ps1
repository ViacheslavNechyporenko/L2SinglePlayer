# The setup wizard, part 4 (10.12 (owner's quiz), ADR-0072): step 6 "Voice and companions" - the voice helper of the companions
# (start_voice.bat in the root; its engines - setup\25_voice.bat, the undo setup\25_voice_undo.bat), the page "AI and companions" of
# the game server and the guide of the companions (docs\companion_guide.pdf). Dot-sourced by setup\00_wizard.ps1 after
# 00_wizard_world.ps1. Only functions here, no top-level code; they use T, New-L2Action, New-L2Step, Get-L2NewerLog and
# Test-L2StepLock of 00_wizard_steps.ps1, Read-L2Text and $Setup / $Root of the wizard, Test-L2DbPort of setup\19_find_mariadb.ps1.
# Read-only: nothing here starts a step; only a click of a button of kind open starts something (Start-L2OpenAction).
#  Get-L2VoiceState       the engines (the 7 files start_voice.bat checks), a stopped download (*.part, *.partN), the lock of the running helper,
#                         the engines working, the guide, MapPort of the game server's life.ini and whether the page answers
#  Get-L2VoiceStep        step 6: status, lines, buttons
#  Start-L2OpenAction     a button of kind open: a local address in the browser or a .pdf / .html file with its program - nothing else
#  Get-L2VoiceWorstActs   -SmokeTest: the longest set of buttons of step 6

# The voice side of this PC for step 6 ($ServerRunning - the game or login server runs, Get-L2State): Missing - the files of the 7
# start_voice.bat checks that are not there (paths from the root); Engines - ok (none missing), partial (some there, or a stopped
# download), none; Part - a *.part or *.partN under voice\ (setup\25_voice downloads into <file>.part1 / .part2 and goes on from it); Any - voice\ holds
# something but voice.ini (what the undo removes); HelperRunning - voice\tmp\helper.lock held (the helper keeps it open while it
# lives, src\voice\VoiceDiag.java); EngineBusy - a process whisper-server or piper (by name only: the path of a process run as
# administrator is not seen from a window without the rights); Guide, StartVoice - the files are there; MapPort - the value of the
# last "MapPort =" line of server\game\data\aibots\life.ini, read as the server reads it (the last such line counts even when it is no
# number - 8787 then), 8787 when there is no file or no such line, 0 - the page is off; PageAnswers - the server runs, MapPort is on and its port answers (no
# server - the port is not probed). Never throws: a probe that fails leaves what it gave (or the value it started with).
function Get-L2VoiceState {
  param($RootDir, $ServerRunning)
  $engineFiles = @('voice\whisper\Release\whisper-server.exe', 'voice\whisper\ggml-small.bin', 'voice\piper\piper.exe', 'voice\voices\ru_RU-irina-medium.onnx',
    'voice\voices\ru_RU-irina-medium.onnx.json', 'voice\voices\ru_RU-ruslan-medium.onnx', 'voice\voices\ru_RU-ruslan-medium.onnx.json')
  $seen = @{ Missing = $engineFiles; Engines = 'none'; Part = $false; Any = $false; HelperRunning = $false; EngineBusy = $false; Guide = $false; StartVoice = $false
    MapPort = 8787; PageUrl = 'http://127.0.0.1:8787/ai.html'; PageAnswers = $false }
  if (-not "$RootDir") { return $seen }
  $voiceDir = Join-Path $RootDir 'voice'
  try { $seen.Missing = @($engineFiles | Where-Object { -not (Test-Path -LiteralPath (Join-Path $RootDir $_) -PathType Leaf) }) } catch { }
  try {
    if (Test-Path -LiteralPath $voiceDir -PathType Container) {
      $seen.Part = [bool](Get-ChildItem -LiteralPath $voiceDir -Recurse -File -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '\.part\d*$' } | Select-Object -First 1)
      $seen.Any = [bool](Get-ChildItem -LiteralPath $voiceDir -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -ne 'voice.ini' } | Select-Object -First 1)
    }
  } catch { }
  $missingCount = @($seen.Missing).Count
  if ($missingCount -eq 0) { $seen.Engines = 'ok' }
  elseif (($missingCount -lt $engineFiles.Count) -or $seen.Part) { $seen.Engines = 'partial' }
  try { $seen.HelperRunning = [bool](Test-L2StepLock (Join-Path $voiceDir 'tmp\helper.lock')).Held } catch { }
  try { $seen.EngineBusy = [bool](Get-Process -Name 'whisper-server', 'piper' -ErrorAction SilentlyContinue | Select-Object -First 1) } catch { }
  try { $seen.Guide = Test-Path -LiteralPath (Join-Path $RootDir 'docs\companion_guide.pdf') -PathType Leaf } catch { }
  try { $seen.StartVoice = Test-Path -LiteralPath (Join-Path $RootDir 'start_voice.bat') -PathType Leaf } catch { }
  try {
    # As AiLife reads life.ini: each line trimmed (chars up to a space); empty, "#..." and no "=" or "=" first - skipped; the key up to
    # the first "=" (trimmed, any case); the LAST mapport line counts, even with no number (8787 then); a number is cut toward zero and
    # kept in 0..65535. Unlike Java's Double.parseDouble: NaN, Infinity, the d / f suffixes and hex floats are 8787 here.
    $lifeText = Read-L2Text (Join-Path $RootDir 'server\game\data\aibots\life.ini')
    $blankChars = [char[]](0..32)
    $portValue = $null
    foreach ($rawLine in ("$lifeText" -split '\r\n|\r|\n')) {
      $iniLine = $rawLine.Trim($blankChars)
      $eqAt = $iniLine.IndexOf('=')
      if (($iniLine -eq '') -or $iniLine.StartsWith('#') -or ($eqAt -le 0)) { continue }
      if ($iniLine.Substring(0, $eqAt).Trim($blankChars) -ieq 'mapport') { $portValue = $iniLine.Substring($eqAt + 1).Trim($blankChars) }
    }
    if ($null -ne $portValue) {
      $portReal = 0.0
      $seen.MapPort = 8787
      if ([double]::TryParse(($portValue -replace ',', '.'), [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$portReal) -and
        (-not [double]::IsNaN($portReal)) -and (-not [double]::IsInfinity($portReal))) {
        $seen.MapPort = [int][math]::Max([double]0, [math]::Min([double]65535, [math]::Truncate($portReal)))
      }
    }
  } catch { }
  $seen.PageUrl = "http://127.0.0.1:$($seen.MapPort)/ai.html"
  if ([bool]$ServerRunning -and ($seen.MapPort -gt 0)) {
    try { $seen.PageAnswers = [bool](Test-L2DbPort $seen.MapPort) } catch { }
  }
  return $seen
}

# Step 6 "Voice and companions" ($st.Voice - Get-L2VoiceState, $st.Jdk - JDK 27 of step 1). Optional: done with the engines in
# place, else ready. The buttons in their order: the engines (resume a stopped download - run; install - confirm, the download is
# about 640 MB), the helper (the engines, JDK and start_voice.bat there, the helper not running), the page (only when it answers),
# the guide, the undo (something to remove, the helper and the engines not running - they hold the files).
function Get-L2VoiceStep {
  param($st)
  $voice = $st.Voice
  $lines = @(); $acts = @()
  $enginesOk = ($voice.Engines -eq 'ok')
  $status = if ($enginesOk) { 'done' } else { 'ready' }
  $lines += (T 'voice_intro')
  if ($enginesOk) { $lines += (T 'voice_engines_ok') }
  elseif ($voice.Part) { $lines += (T 'voice_engines_part') }
  elseif ($voice.Engines -eq 'partial') { $lines += (T 'voice_engines_partial' @($voice.Missing).Count) }
  else { $lines += (T 'voice_engines_none') }
  if (-not $st.Jdk) { $lines += (T 'voice_need_jdk') }
  $lines += $(if ($voice.HelperRunning) { T 'voice_helper_on' } else { T 'voice_helper_off' })
  $lines += (T 'voice_admin')
  if ($voice.EngineBusy -and (-not $voice.HelperRunning)) { $lines += (T 'voice_engines_busy') }
  if ($voice.PageAnswers) { $lines += (T 'voice_page_on' $voice.PageUrl) }
  elseif ($voice.MapPort -eq 0) { $lines += (T 'voice_page_off') }
  else { $lines += (T 'voice_page_wait' $voice.PageUrl) }
  if (-not $voice.Guide) { $lines += (T 'voice_no_guide') }
  $installBat = Join-Path $Setup '25_voice.bat'
  if (-not $enginesOk) {
    if ($voice.Part) { $acts += (New-L2Action (T 'a_voice_resume') $installBat '' 'run') }
    else { $acts += (New-L2Action (T 'a_voice_install') $installBat '' 'confirm' (T 'q_voice_install')) }
  }
  elseif ($st.Jdk -and $voice.StartVoice -and (-not $voice.HelperRunning)) { $acts += (New-L2Action (T 'a_voice_start') (Join-Path $Root 'start_voice.bat') '' 'run') }
  if ($voice.PageAnswers) { $acts += (New-L2Action (T 'a_voice_page') $voice.PageUrl '' 'open') }
  if ($voice.Guide) { $acts += (New-L2Action (T 'a_voice_guide') (Join-Path $Root 'docs\companion_guide.pdf') '' 'open') }
  if ($voice.Any -and (-not $voice.HelperRunning) -and (-not $voice.EngineBusy)) {
    $acts += (New-L2Action (T 'a_voice_undo') (Join-Path $Setup '25_voice_undo.bat') '' 'confirm' (T 'q_voice_undo'))
  }
  return (New-L2Step 'voice' $status $lines $acts (Get-L2NewerLog '25_voice.log' '25_voice_undo.log'))
}

# A button of kind open: an address of this PC (http://127.0.0.1:<port>/<path>) in the browser, or a file that is there with the
# extension .pdf or .html (any case) with the program Windows has for it - never a program or a script (.bat, .exe, .ps1, .cmd, no
# extension, anything else). Anything else - nothing is started. $true - started, $false - not (refused, or Windows failed).
function Start-L2OpenAction {
  param($act)
  $target = "$($act.File)"
  $allowed = $target -match '^http://127\.0\.0\.1:\d{1,5}/[A-Za-z0-9._/-]*\z'
  if (-not $allowed) {
    try {
      $allowed = [bool]($target -and ([IO.Path]::GetExtension($target) -in '.pdf', '.html') -and (Test-Path -LiteralPath $target -PathType Leaf))
    } catch { $allowed = $false }
  }
  if (-not $allowed) { return $false }
  try { Start-Process -FilePath $target -ErrorAction Stop; return $true } catch { return $false }
}

# -SmokeTest: the longest set of buttons of step 6 whatever the PC has - the longest of the three engine / helper labels (one of them
# at a time), the page, the guide and the undo.
function Get-L2VoiceWorstActs {
  param()
  $firstLabel = T 'a_voice_install'
  foreach ($otherLabel in (T 'a_voice_resume'), (T 'a_voice_start')) { if ($otherLabel.Length -gt $firstLabel.Length) { $firstLabel = $otherLabel } }
  return @((New-L2Action $firstLabel $Setup '' 'confirm' ''), (New-L2Action (T 'a_voice_page') $Setup '' 'open'), (New-L2Action (T 'a_voice_guide') $Setup '' 'open'),
    (New-L2Action (T 'a_voice_undo') $Setup '' 'confirm' ''))
}
