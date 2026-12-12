# Step 25 undo (09.12): removes the voice helper's engines - the whole voice\ folder except voice\voice.ini (the player's settings).
# Close the voice helper window (start_voice.bat) first: its whisper-server and piper must not be running.
param()
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$VoiceDir = Join-Path $Root 'voice'
$LogFile = Join-Path $PSScriptRoot 'logs\25_voice_undo.log'
New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'logs') | Out-Null
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "25_voice_undo $(Get-Date)" -Encoding UTF8
try {
  if (-not (Test-Path -LiteralPath $VoiceDir)) {
    Log "  voice\ is not there - nothing to remove"
  } else {
    $voicePrefix = (Resolve-Path -LiteralPath $VoiceDir).Path.TrimEnd('\') + '\'
    $busy = @(Get-Process -Name 'whisper-server', 'piper' -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.StartsWith($voicePrefix, [StringComparison]::OrdinalIgnoreCase) })
    if ($busy.Count -gt 0) { throw "the voice helper is running ($(($busy | ForEach-Object { $_.Name }) -join ', ')) - close the start_voice.bat window and run 25_voice_undo.bat again" }
    $items = @(Get-ChildItem -LiteralPath $VoiceDir -Force | Where-Object { $_.Name -ne 'voice.ini' })
    foreach ($item in $items) {
      Remove-Item -LiteralPath $item.FullName -Recurse -Force
      Log "  removed voice\$($item.Name)"
    }
    if (Test-Path -LiteralPath (Join-Path $VoiceDir 'voice.ini')) { Log "  kept voice\voice.ini (your settings)" }
    else { Remove-Item -LiteralPath $VoiceDir -Force; Log "  removed the empty voice\ folder" }
  }
  Log "`nSETUP 25 UNDO FINISHED - the voice engines are removed; setup\25_voice.bat installs them again."
} catch {
  Log "`nSETUP 25 UNDO FAILED: $($_.Exception.Message)"
  exit 1
}
