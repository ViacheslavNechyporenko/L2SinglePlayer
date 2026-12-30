# Step 25 (09.12): engines of the voice helper (start_voice.bat) next to the game client.
#  - whisper.cpp server (speech recognition) into voice\whisper, its model ggml-small.bin;
#  - piper (speech) into voice\piper, two Russian voices (irina, ruslan) into voice\voices.
# Every file is downloaded only when it is not there yet: into <name>.part1 (the project's copy) or <name>.part2 (the author), then
# renamed. A download goes on from the same place - in this run and in the next one; the step may be stopped at any moment.
# Sources (ADR-0042): first the project's own copy - the release voice-assets-1 of the project repository - then the address of
# the author, pinned to a release or a commit. A source that does not answer or gives a file with a wrong SHA-256 is skipped
# with a line in the log; the step stops only when no source gave the right file.
# An archive is unpacked into voice\<name>.unpack and its folder is put in place by one renaming: the power may go out at any moment, a
# program without its libraries does not stay. The archive is deleted last - while it lies in voice\, the launcher does not end the step.
# Downloaded files and the files already there are checked by SHA-256 (an .onnx.json config is checked only as downloaded:
# this step edits it afterwards); a wrong file is deleted.
# The voice configs (.onnx.json) lose the phoneme_id_map keys that are not exactly one character (piper for Windows stops on them);
# the edit is idempotent. Undo: 25_voice_undo.bat (removes voice\ except voice\voice.ini).
# The curl.exe of Windows only, without the settings file of the player; a stalled download is dropped and made again. In a window it
# shows its progress; with the output taken away (the launcher) it is silent and its error goes into the log.
# One run at a time: setup\logs\25_voice.lock is held open for the whole run; a second run says FAILED on the screen only.
# Harness: tools\setup_test\VoiceStepTest.ps1.
# -MirrorUrl: the address of the project's copy (the harness passes another one); empty = only the authors' addresses.
param([string]$MirrorUrl = 'https://github.com/ViacheslavNechyporenko/L2SinglePlayer/releases/download/voice-assets-1')
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$Root = Split-Path -Parent $PSScriptRoot
$VoiceDir = Join-Path $Root 'voice'
$LogFile = Join-Path $PSScriptRoot 'logs\25_voice.log'
$LockFile = Join-Path $PSScriptRoot 'logs\25_voice.lock'
# The authors' addresses, each pinned: a release tag or a commit (a floating branch replaced ru_RU-ruslan-medium.onnx on
# 10.12.2026 and every install started to fail the SHA-256 check, ADR-0041).
$VoicesUrl = 'https://huggingface.co/rhasspy/piper-voices/resolve/375a0fe641dea077c2a47b4e9a056d6da521eed3/ru/ru_RU'
$VoiceNames = @('irina', 'ruslan')
# Every downloaded file: its name in the project's copy, the author's address, the SHA-256 of the file as downloaded.
# $SpaceMb below: MB it takes on the disk at most, an archive - together with what comes out of it; rounded up from the sizes of
# ADR-0042 and ADR-0072 (the model 465, a voice 60, everything about 640), only for the question "is there enough space".
$Downloads = @(
  @{ Name = 'whisper-bin-x64.zip'; Url = 'https://github.com/ggml-org/whisper.cpp/releases/download/b5907/whisper-bin-x64.zip'; Sha256 = 'ECCA07B277D943E9B9F4712856A144B857271A6B333104E511E1988E80DB582B' }
  @{ Name = 'ggml-small.bin'; Url = 'https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.bin'; Sha256 = '1BE3A9B2063867B937E64E2EC7483364A79917E157FA98C5D94B5C1FFFEA987B' }
  @{ Name = 'piper_windows_amd64.zip'; Url = 'https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip'; Sha256 = 'F3C58906402B24F3A96D92145F58ACBA6D86C9B5DB896D207F78DC80811EFCEA' }
  @{ Name = 'ru_RU-irina-medium.onnx'; Url = "$VoicesUrl/irina/medium/ru_RU-irina-medium.onnx"; Sha256 = '4B728CB782E535C3042DF35A7F29C08A720E72CEB3AD681D5BC786DB4011FADD' }
  @{ Name = 'ru_RU-irina-medium.onnx.json'; Url = "$VoicesUrl/irina/medium/ru_RU-irina-medium.onnx.json"; Sha256 = 'C2EC28BB38E2B59E93B959B3E40348C1AFEBBD272F30FED5D41205D08E98A9D7' }
  @{ Name = 'ru_RU-ruslan-medium.onnx'; Url = "$VoicesUrl/ruslan/medium/ru_RU-ruslan-medium.onnx"; Sha256 = '72A5F88E0B20928064EB45D88E1DAA21F8AF62D18613580D32CBB4AED48DCF7F' }
  @{ Name = 'ru_RU-ruslan-medium.onnx.json'; Url = "$VoicesUrl/ruslan/medium/ru_RU-ruslan-medium.onnx.json"; Sha256 = '706A4FB17BC304ABD07809B552DEAE615E64DCBFFBFBD09854BA37CA59E88117' }
)
$SpaceMb = @{ 'whisper-bin-x64.zip' = 100; 'ggml-small.bin' = 470; 'piper_windows_amd64.zip' = 100; 'ru_RU-irina-medium.onnx' = 65; 'ru_RU-ruslan-medium.onnx' = 65 }
# The two archives: the folder they are unpacked into and the program they bring (paths under voice\).
$Archives = @(
  @{ Name = 'whisper-bin-x64.zip'; Dir = 'whisper'; Exe = 'whisper\Release\whisper-server.exe' }
  @{ Name = 'piper_windows_amd64.zip'; Dir = ''; Exe = 'piper\piper.exe' }
)
# Reference SHA-256 of the installed files (path under voice\). The two .exe are checked after their archive is unpacked.
$Reference = @(
  @{ Path = 'whisper\ggml-small.bin'; Sha256 = '1BE3A9B2063867B937E64E2EC7483364A79917E157FA98C5D94B5C1FFFEA987B' }
  @{ Path = 'voices\ru_RU-irina-medium.onnx'; Sha256 = '4B728CB782E535C3042DF35A7F29C08A720E72CEB3AD681D5BC786DB4011FADD' }
  @{ Path = 'voices\ru_RU-ruslan-medium.onnx'; Sha256 = '72A5F88E0B20928064EB45D88E1DAA21F8AF62D18613580D32CBB4AED48DCF7F' }
  @{ Path = 'whisper\Release\whisper-server.exe'; Sha256 = '214418F6705775F8A10FA21F9E4C76F1CD64B3446253CB4D6D9CE0D7C54E9292' }
  @{ Path = 'piper\piper.exe'; Sha256 = '96F3DA3811151580073E40BB4DD20EB0FB8115F5F5F76E2FB54282B3EDFA5C1F' }
)
$LibFile = Join-Path $PSScriptRoot '36_download_lib.ps1'
if (-not [IO.File]::Exists($LibFile)) {
  $noLib = "SETUP 25 FAILED: setup\36_download_lib.ps1 was not found - the setup folder is not whole, update the project. Nothing was changed.`r`n"
  Write-Host $noLib
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LogFile))
  [IO.File]::WriteAllText($LogFile, $noLib)
  exit 1
}
# The log, the lock, the job object of the programs, the free space, a file renamed in one move.
. $LibFile
$CurlExe = Join-Path $SystemDir 'curl.exe'
# Nobody looks at the output: no progress meter.
$Hidden = [Console]::IsOutputRedirected -or [Console]::IsErrorRedirected

# One run of curl: goes on from the end of the .partN. @{ Code; Http (0 - no answer); Page (a web page came); Words (what is wrong) }.
# curl gets the bare name and the folder as the working folder: the letters of the path of the project mean nothing to it. -q has to be
# the first; its own --retry is not used: together with -C - it starts from the old place and spoils the file.
function Invoke-L2Curl {
  param([string]$SrcUrl, [string]$PartFile)
  $curlArgs = @('-q', '-L', '-g', '--fail', '--proto-redir', '=https', '-C', '-', '--connect-timeout', "$ConnectSec", '--speed-limit', '1024', '--speed-time', "$StallSec",
    '-w', '%{http_code}|%{content_type}', '-o', (Split-Path -Leaf $PartFile), $SrcUrl)
  $partDir = Split-Path -Parent $PartFile
  if ($Hidden) {
    $curlRun = Invoke-Exe $CurlExe ((@('-q', '-sS') + $curlArgs[1..($curlArgs.Count - 1)] | ForEach-Object { "`"$_`"" }) -join ' ') $partDir
    $curlCode = $curlRun.Code
    $curlOut = "$($curlRun.Out)"
    $curlWords = (Get-OneLine "$($curlRun.Err)").TrimEnd('.')
  } else {
    Push-Location -LiteralPath $partDir
    try { $curlOut = (& $CurlExe @curlArgs) -join ''; $curlCode = $LASTEXITCODE } finally { Pop-Location }
    $curlWords = ''
  }
  $httpCode = 0
  $isPage = $false
  if ($curlOut.Trim() -match '^(\d{3})\|(.*)$') { $httpCode = [int]$Matches[1]; $isPage = $Matches[2] -match '^text/' }
  return @{ Code = $curlCode; Http = $httpCode; Page = $isPage; Words = "curl code $curlCode$(if ($curlWords) { ", $curlWords" } elseif ($httpCode -ge 400) { ", the server answered $httpCode" })" }
}

# One source: again and again while the .partN grows; '' - curl says the file is whole, else what is wrong with the source. What has
# been downloaded stays, unless the server cannot go on from the middle.
function Receive-L2Source {
  param([string]$SrcUrl, [string]$PartFile)
  $idleTries = 0
  $restarts = 0
  $farthest = Get-Length $PartFile
  while ($true) {
    $haveBytes = Get-Length $PartFile
    if ($haveBytes -gt 0) { Log "  goes on from $(Get-Mb $haveBytes) MB" }
    $curlRun = Invoke-L2Curl $SrcUrl $PartFile
    $nowBytes = Get-Length $PartFile
    if ($curlRun.Code -eq 0) { return $(if ($nowBytes -gt 0) { '' } else { 'the download is empty' }) }
    # The source says no: another try gives the same. 408 and 429 - "later", 416 - about our .partN.
    if (($curlRun.Http -ge 400) -and ($curlRun.Http -lt 500) -and (@(408, 416, 429) -notcontains $curlRun.Http)) { return $curlRun.Words }
    if (($curlRun.Code -eq 33) -or ($curlRun.Http -eq 416)) {
      # A web page instead of the rest of the file (a login page of a Wi-Fi) is no reason to give up a good part.
      if ($curlRun.Page -and ($curlRun.Http -ne 416)) { return 'a web page came instead of the file' }
      $restarts++
      if ($restarts -ge $MaxIdleTries) { return $curlRun.Words }
      Log '  this source does not go on from the middle - from the beginning'
      [IO.File]::Delete($PartFile)
      $farthest = [long]0
      continue
    }
    if ($nowBytes -gt $farthest) { $farthest = $nowBytes; $idleTries = 0 } else { $idleTries++ }
    Log "  the download stopped at $(Get-Mb $nowBytes) MB: $($curlRun.Words)"
    if ($idleTries -ge $MaxIdleTries) { return $curlRun.Words }
    Start-Sleep -Seconds $RetryPauseSec
  }
}

# Downloads a file by its name in $Downloads: tries the project's copy, then the author's address. Each source writes its own
# <file>.partN (resumable on the next run), the result is checked by SHA-256 and only then renamed. A source that fails or
# gives a wrong file is logged and skipped; throws when no source gave the right file.
function Get-L2Download {
  param([string]$Name, [string]$Target)
  $entry = $Downloads | Where-Object { $_.Name -eq $Name } | Select-Object -First 1
  if (-not $entry) { throw "no download entry for $Name" }
  $sourceUrls = @()
  if ($MirrorUrl) { $sourceUrls += ($MirrorUrl.TrimEnd('/') + '/' + $Name) }
  $sourceUrls += $entry.Url
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Target) | Out-Null
  # Whole already, the step was stopped before the renaming.
  $readyPart = @("$Target.part1", "$Target.part2" | Where-Object { ((Get-Length $_) -gt 0) -and ((Get-FileSha $_) -eq $entry.Sha256) }) | Select-Object -First 1
  if ($readyPart) { Log "  $Name is downloaded already"; Save-L2Download $entry $readyPart $Target; return }
  $failures = @()
  for ($srcIndex = 0; $srcIndex -lt $sourceUrls.Count; $srcIndex++) {
    $fromUrl = $sourceUrls[$srcIndex]
    $partPath = "$Target.part$($srcIndex + 1)"
    Log "  downloading $fromUrl"
    $problem = Receive-L2Source $fromUrl $partPath
    if (-not $problem) {
      $gotHash = Get-FileSha $partPath
      if ($gotHash -eq $entry.Sha256) { Save-L2Download $entry $partPath $Target; return }
      Remove-Item -LiteralPath $partPath -Force
      $problem = "SHA-256 mismatch: expected $($entry.Sha256), got $($gotHash.ToUpperInvariant()) - the file is deleted"
    }
    Log "  source failed ($problem): $fromUrl"
    $failures += "$fromUrl - $problem"
  }
  throw "no source gave ${Name}: $($failures -join '; ') - run 25_voice.bat again (an interrupted download resumes)"
}
# A checked .partN gets its name; the parts of the other source go.
function Save-L2Download {
  param($DoneEntry, [string]$PartFile, [string]$Target)
  Move-File $PartFile $Target
  Get-ChildItem -LiteralPath (Split-Path -Parent $Target) -Filter ((Split-Path -Leaf $Target) + '.part*') | Remove-Item -Force
  Log ("  saved {0} ({1:N1} MB)  sha256 {2}" -f $Target, ((Get-Length $Target) / 1MB), $DoneEntry.Sha256)
}

# Is there enough space for what is not installed yet - asked before the first byte; everything is here - not asked.
function Assert-L2VoiceSpace {
  $needBytes = [long]0
  foreach ($entry in $Downloads) {
    if (-not $SpaceMb.ContainsKey($entry.Name)) { continue }   # the configs of the voices: a few KB
    $archive = $Archives | Where-Object { $_.Name -eq $entry.Name } | Select-Object -First 1
    if ($archive) {
      if (Test-L2Unpacked $archive) { continue }
      $wantedPath = Join-Path $VoiceDir $entry.Name
    } else {
      $wantedPath = Join-Path $VoiceDir ($Reference | Where-Object { (Split-Path -Leaf $_.Path) -eq $entry.Name } | Select-Object -First 1).Path
      if (Test-Path -LiteralPath $wantedPath) { continue }
    }
    $doneBytes = [math]::Max([math]::Max((Get-Length "$wantedPath.part1"), (Get-Length "$wantedPath.part2")), (Get-Length $wantedPath))
    $needBytes += [math]::Max([long]0, [long]$SpaceMb[$entry.Name] * 1MB - $doneBytes)
  }
  if ($needBytes -gt 0) { Assert-Space $needBytes }
}

# Checks a file under voice\ against its reference SHA-256; a wrong file is deleted and the step stops with both hashes.
function Test-L2Hash {
  param([string]$RelPath)
  $refEntry = $Reference | Where-Object { $_.Path -eq $RelPath } | Select-Object -First 1
  if (-not $refEntry) { throw "no reference hash for $RelPath" }
  $filePath = Join-Path $VoiceDir $RelPath
  if (-not (Test-Path -LiteralPath $filePath)) { throw "missing after install: voice\$RelPath" }
  $actualHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $filePath).Hash
  if ($actualHash -ne $refEntry.Sha256) {
    Remove-Item -LiteralPath $filePath -Force
    throw "SHA-256 mismatch: voice\$RelPath expected $($refEntry.Sha256), got $actualHash - the file is deleted"
  }
  Log "  ok  voice\$RelPath  sha256 $actualHash"
}

# A file under voice\ (its download is found by the file name), only when it is not there yet.
function Install-L2File {
  param([string]$RelPath)
  $filePath = Join-Path $VoiceDir $RelPath
  if (Test-Path -LiteralPath $filePath) { Log "  already here: voice\$RelPath"; return }
  Get-L2Download (Split-Path -Leaf $RelPath) $filePath
}

# Is an archive unpacked: its program is there and the archive is gone - it is deleted only after its folder is in place. (A step older
# than 29.12 unpacked straight into the place: a program next to its archive may lack its libraries.)
function Test-L2Unpacked {
  param($Pack)
  return ((Test-Path -LiteralPath (Join-Path $VoiceDir $Pack.Exe)) -and (-not (Test-Path -LiteralPath (Join-Path $VoiceDir $Pack.Name))))
}

# A release archive unpacked into its folder. An archive left by a stopped run is unpacked again, not downloaded.
function Install-L2Archive {
  param([string]$ZipName)
  $archive = $Archives | Where-Object { $_.Name -eq $ZipName } | Select-Object -First 1
  if (Test-L2Unpacked $archive) { Log "  already here: voice\$($archive.Exe)"; return }
  $entry = $Downloads | Where-Object { $_.Name -eq $ZipName } | Select-Object -First 1
  $zipPath = Join-Path $VoiceDir $ZipName
  $destDir = if ($archive.Dir) { Join-Path $VoiceDir $archive.Dir } else { $VoiceDir }
  if ((Test-Path -LiteralPath $zipPath) -and ((Get-FileSha $zipPath) -eq $entry.Sha256)) { Log "  $ZipName is downloaded already" }
  else { Get-L2Download $ZipName $zipPath }
  Log "  unpacking $ZipName into $destDir"
  $stagingDir = Join-Path $VoiceDir ([IO.Path]::GetFileNameWithoutExtension($ZipName) + '.unpack')
  Remove-Tree $stagingDir
  New-Item -ItemType Directory -Force -Path $stagingDir, $destDir | Out-Null
  Expand-Archive -LiteralPath $zipPath -DestinationPath $stagingDir -Force -ErrorAction Stop
  $placeDir = Split-Path -Parent (Join-Path $VoiceDir $archive.Exe)
  $freshDir = Join-Path $stagingDir (Split-Path -Leaf $placeDir)
  if (-not (Test-Path -LiteralPath (Join-Path $freshDir (Split-Path -Leaf $archive.Exe)))) { throw "the archive $ZipName has no voice\$($archive.Exe)" }
  # On the disk itself before the renaming: a power cut leaves a renamed file without its bytes otherwise.
  foreach ($freshFile in [IO.Directory]::GetFiles($freshDir, '*', [IO.SearchOption]::AllDirectories)) {
    $freshStream = New-Object IO.FileStream($freshFile, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::ReadWrite)
    try { $freshStream.Flush($true) } finally { $freshStream.Dispose() }
  }
  Remove-Tree $placeDir
  Move-Folder $freshDir $placeDir
  Remove-Tree $stagingDir
  Remove-Item -LiteralPath $zipPath -Force
}

# A JSON string literal (with its quotes) to its text.
function ConvertFrom-L2JsonString {
  param([string]$Literal)
  $inner = $Literal.Substring(1, $Literal.Length - 2)
  $sb = New-Object System.Text.StringBuilder
  $pos = 0
  while ($pos -lt $inner.Length) {
    $ch = $inner[$pos]
    if ($ch -ne '\') { [void]$sb.Append($ch); $pos++; continue }
    $esc = $inner[$pos + 1]
    switch -CaseSensitive ([string]$esc) {
      'u' { [void]$sb.Append([char][Convert]::ToInt32($inner.Substring($pos + 2, 4), 16)); $pos += 6 }
      'n' { [void]$sb.Append("`n") }
      't' { [void]$sb.Append("`t") }
      'r' { [void]$sb.Append("`r") }
      'b' { [void]$sb.Append([char]8) }
      'f' { [void]$sb.Append([char]12) }
      default { [void]$sb.Append($esc) }
    }
    if ([string]$esc -cne 'u') { $pos += 2 }
  }
  return $sb.ToString()
}

# Number of Unicode code points (a surrogate pair is one).
function Get-L2CodePoints {
  param([string]$Text)
  $points = 0
  foreach ($unit in $Text.ToCharArray()) { if (-not [char]::IsLowSurrogate($unit)) { $points++ } }
  return $points
}

# Removes from phoneme_id_map every key that is not exactly one character; returns how many were removed (0 = file untouched).
function Repair-L2VoiceConfig {
  param([string]$ConfigPath)
  $jsonText = [IO.File]::ReadAllText($ConfigPath, [Text.Encoding]::UTF8)
  $mapStart = [regex]::Match($jsonText, '"phoneme_id_map"\s*:\s*\{')
  if (-not $mapStart.Success) { throw "no phoneme_id_map in $ConfigPath" }
  $entryRx = New-Object System.Text.RegularExpressions.Regex('\G\s*("(?:[^"\\]|\\.)*")\s*:\s*(\[[^\]]*\])\s*,?')
  $cursor = $mapStart.Index + $mapStart.Length
  $kept = New-Object System.Collections.Generic.List[string]
  $removed = 0
  while ($true) {
    $entry = $entryRx.Match($jsonText, $cursor)
    if (-not $entry.Success) { break }
    $keyText = ConvertFrom-L2JsonString $entry.Groups[1].Value
    if ((Get-L2CodePoints $keyText) -eq 1) { $kept.Add($entry.Groups[1].Value + ': ' + $entry.Groups[2].Value) } else { $removed++ }
    $cursor = $entry.Index + $entry.Length
  }
  $mapEnd = [regex]::Match($jsonText.Substring($cursor), '^\s*\}')
  if (-not $mapEnd.Success) { throw "phoneme_id_map of $ConfigPath is not read to its end (at $cursor)" }
  if ($removed -eq 0) { return 0 }
  $newText = $jsonText.Substring(0, $mapStart.Index + $mapStart.Length) + ($kept -join ', ') + '}' + $jsonText.Substring($cursor + $mapEnd.Length)
  Write-SafeText $ConfigPath $newText
  return $removed
}

$lockState = Enter-StepLock
if ($lockState -eq 'busy') {
  Write-Host "`nSETUP 25 FAILED: step 25 already runs (setup\logs\25_voice.lock is held) - wait until it ends, then run it again. Nothing was changed."
  exit 1
}
Start-Log
if ($lockState) {
  Write-EndLine "`nSETUP 25 FAILED: the lock file setup\logs\25_voice.lock cannot be opened: $lockState Nothing was changed."
  exit 1
}
try {
  if (-not [IO.File]::Exists($CurlExe)) { throw "curl.exe is not found ($CurlExe; Windows 10 1803 or newer has it)" }
  Initialize-Children
  Assert-L2VoiceSpace
  New-Item -ItemType Directory -Force -Path $VoiceDir | Out-Null

  Log "`n== 1. Speech recognition: whisper.cpp server =="
  Install-L2Archive 'whisper-bin-x64.zip'
  Test-L2Hash 'whisper\Release\whisper-server.exe'
  Install-L2File 'whisper\ggml-small.bin'
  Test-L2Hash 'whisper\ggml-small.bin'

  Log "`n== 2. Speech: piper =="
  Install-L2Archive 'piper_windows_amd64.zip'
  Test-L2Hash 'piper\piper.exe'

  Log "`n== 3. Voices =="
  foreach ($voiceName in $VoiceNames) {
    $onnxRel = "voices\ru_RU-$voiceName-medium.onnx"
    Install-L2File $onnxRel
    Test-L2Hash $onnxRel
    Install-L2File "$onnxRel.json"
    $removedKeys = Repair-L2VoiceConfig (Join-Path $VoiceDir "$onnxRel.json")
    if ($removedKeys -gt 0) { Log "  voice\$onnxRel.json: removed $removedKeys phoneme_id_map keys longer than one character" }
    else { Log "  voice\$onnxRel.json: phoneme_id_map is fine, nothing to fix" }
  }

  Write-EndLine "`nSETUP 25 FINISHED - start start_voice.bat next to the game (hold the middle mouse button in the game window and speak)."
} catch {
  Write-EndLine "`nSETUP 25 FAILED: $(Get-OneLine $_.Exception.Message)"
  exit 1
} finally { Exit-StepLock }
