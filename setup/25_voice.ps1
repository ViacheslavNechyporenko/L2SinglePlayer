# Step 25 (09.12): engines of the voice helper (start_voice.bat) next to the game client.
#  - whisper.cpp server (speech recognition) into voice\whisper, its model ggml-small.bin;
#  - piper (speech) into voice\piper, two Russian voices (irina, ruslan) into voice\voices.
# Every file is downloaded only when it is not there yet: into <name>.part, then renamed; the size must be above zero.
# Sources (ADR-0042): first the project's own copy - the release voice-assets-1 of the project repository - then the address of
# the author, pinned to a release or a commit. A source that does not answer or gives a file with a wrong SHA-256 is skipped
# with a line in the log; the step stops only when no source gave the right file.
# Downloaded files and the files already there are checked by SHA-256 (an .onnx.json config is checked only as downloaded:
# this step edits it afterwards); a wrong file is deleted.
# The voice configs (.onnx.json) lose the phoneme_id_map keys that are not exactly one character (piper for Windows stops on them);
# the edit is idempotent. Undo: 25_voice_undo.bat (removes voice\ except voice\voice.ini).
# -MirrorUrl: the address of the project's copy (the harness passes another one); empty = only the authors' addresses.
param([string]$MirrorUrl = 'https://github.com/ViacheslavNechyporenko/L2SinglePlayer/releases/download/voice-assets-1')
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$VoiceDir = Join-Path $Root 'voice'
$LogFile = Join-Path $PSScriptRoot 'logs\25_voice.log'
# The authors' addresses, each pinned: a release tag or a commit (a floating branch replaced ru_RU-ruslan-medium.onnx on
# 10.12.2026 and every install started to fail the SHA-256 check, ADR-0041).
$VoicesUrl = 'https://huggingface.co/rhasspy/piper-voices/resolve/375a0fe641dea077c2a47b4e9a056d6da521eed3/ru/ru_RU'
$VoiceNames = @('irina', 'ruslan')
# Every downloaded file: its name in the project's copy, the author's address, the SHA-256 of the file as downloaded.
$Downloads = @(
  @{ Name = 'whisper-bin-x64.zip'; Url = 'https://github.com/ggml-org/whisper.cpp/releases/download/b5907/whisper-bin-x64.zip'; Sha256 = 'ECCA07B277D943E9B9F4712856A144B857271A6B333104E511E1988E80DB582B' }
  @{ Name = 'ggml-small.bin'; Url = 'https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.bin'; Sha256 = '1BE3A9B2063867B937E64E2EC7483364A79917E157FA98C5D94B5C1FFFEA987B' }
  @{ Name = 'piper_windows_amd64.zip'; Url = 'https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip'; Sha256 = 'F3C58906402B24F3A96D92145F58ACBA6D86C9B5DB896D207F78DC80811EFCEA' }
  @{ Name = 'ru_RU-irina-medium.onnx'; Url = "$VoicesUrl/irina/medium/ru_RU-irina-medium.onnx"; Sha256 = '4B728CB782E535C3042DF35A7F29C08A720E72CEB3AD681D5BC786DB4011FADD' }
  @{ Name = 'ru_RU-irina-medium.onnx.json'; Url = "$VoicesUrl/irina/medium/ru_RU-irina-medium.onnx.json"; Sha256 = 'C2EC28BB38E2B59E93B959B3E40348C1AFEBBD272F30FED5D41205D08E98A9D7' }
  @{ Name = 'ru_RU-ruslan-medium.onnx'; Url = "$VoicesUrl/ruslan/medium/ru_RU-ruslan-medium.onnx"; Sha256 = '72A5F88E0B20928064EB45D88E1DAA21F8AF62D18613580D32CBB4AED48DCF7F' }
  @{ Name = 'ru_RU-ruslan-medium.onnx.json'; Url = "$VoicesUrl/ruslan/medium/ru_RU-ruslan-medium.onnx.json"; Sha256 = '706A4FB17BC304ABD07809B552DEAE615E64DCBFFBFBD09854BA37CA59E88117' }
)
# Reference SHA-256 of the installed files (path under voice\). The two .exe are checked after their archive is unpacked.
$Reference = @(
  @{ Path = 'whisper\ggml-small.bin'; Sha256 = '1BE3A9B2063867B937E64E2EC7483364A79917E157FA98C5D94B5C1FFFEA987B' }
  @{ Path = 'voices\ru_RU-irina-medium.onnx'; Sha256 = '4B728CB782E535C3042DF35A7F29C08A720E72CEB3AD681D5BC786DB4011FADD' }
  @{ Path = 'voices\ru_RU-ruslan-medium.onnx'; Sha256 = '72A5F88E0B20928064EB45D88E1DAA21F8AF62D18613580D32CBB4AED48DCF7F' }
  @{ Path = 'whisper\Release\whisper-server.exe'; Sha256 = '214418F6705775F8A10FA21F9E4C76F1CD64B3446253CB4D6D9CE0D7C54E9292' }
  @{ Path = 'piper\piper.exe'; Sha256 = '96F3DA3811151580073E40BB4DD20EB0FB8115F5F5F76E2FB54282B3EDFA5C1F' }
)
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'logs') | Out-Null
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "25_voice $(Get-Date)" -Encoding UTF8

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
  $failures = @()
  for ($srcIndex = 0; $srcIndex -lt $sourceUrls.Count; $srcIndex++) {
    $srcUrl = $sourceUrls[$srcIndex]
    $partFile = "$Target.part$($srcIndex + 1)"
    Log "  downloading $srcUrl"
    & curl.exe -L --fail --retry 5 -C - -o $partFile $srcUrl
    $curlCode = $LASTEXITCODE
    $problem = ''
    if ($curlCode -ne 0) { $problem = "curl code $curlCode" }
    elseif (-not (Test-Path -LiteralPath $partFile) -or ((Get-Item -LiteralPath $partFile).Length -le 0)) { $problem = 'the download is empty' }
    else {
      $gotHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $partFile).Hash
      if ($gotHash -ne $entry.Sha256) {
        Remove-Item -LiteralPath $partFile -Force
        $problem = "SHA-256 mismatch: expected $($entry.Sha256), got $gotHash - the file is deleted"
      }
    }
    if (-not $problem) {
      Move-Item -LiteralPath $partFile -Destination $Target -Force
      Get-ChildItem -LiteralPath (Split-Path -Parent $Target) -Filter ((Split-Path -Leaf $Target) + '.part*') | Remove-Item -Force
      Log ("  saved {0} ({1:N1} MB)  sha256 {2}" -f $Target, ((Get-Item -LiteralPath $Target).Length / 1MB), $entry.Sha256)
      return
    }
    Log "  source failed ($problem): $srcUrl"
    $failures += "$srcUrl - $problem"
  }
  throw "no source gave ${Name}: $($failures -join '; ') - run 25_voice.bat again (an interrupted download resumes)"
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

# A release archive unpacked into a folder, only when the program it brings is not there yet.
function Install-L2Archive {
  param([string]$ZipName, [string]$DestDir, [string]$ExeRel)
  $exePath = Join-Path $VoiceDir $ExeRel
  if (Test-Path -LiteralPath $exePath) { Log "  already here: voice\$ExeRel"; return }
  $zipPath = Join-Path $VoiceDir $ZipName
  Get-L2Download $ZipName $zipPath
  Log "  unpacking $ZipName into $DestDir"
  New-Item -ItemType Directory -Force -Path $DestDir | Out-Null
  Expand-Archive -LiteralPath $zipPath -DestinationPath $DestDir -Force
  if (-not (Test-Path -LiteralPath $exePath)) { throw "the archive $ZipName has no voice\$ExeRel" }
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
  [IO.File]::WriteAllText($ConfigPath, $newText, $Utf8NoBom)
  return $removed
}

try {
  if (-not (Get-Command curl.exe -ErrorAction SilentlyContinue)) { throw 'curl.exe is not found (Windows 10 1803 or newer has it in System32)' }
  New-Item -ItemType Directory -Force -Path $VoiceDir | Out-Null

  Log "`n== 1. Speech recognition: whisper.cpp server =="
  Install-L2Archive 'whisper-bin-x64.zip' (Join-Path $VoiceDir 'whisper') 'whisper\Release\whisper-server.exe'
  Test-L2Hash 'whisper\Release\whisper-server.exe'
  Install-L2File 'whisper\ggml-small.bin'
  Test-L2Hash 'whisper\ggml-small.bin'

  Log "`n== 2. Speech: piper =="
  Install-L2Archive 'piper_windows_amd64.zip' $VoiceDir 'piper\piper.exe'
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

  Log "`nSETUP 25 FINISHED - start start_voice.bat next to the game (hold the middle mouse button in the game window and speak)."
} catch {
  Log "`nSETUP 25 FAILED: $($_.Exception.Message)"
  exit 1
}
