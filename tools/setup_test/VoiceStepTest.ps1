# Harness of step 25 (setup\25_voice.ps1 - the engines of the voice helper), its undo and what the wizard sees of a stopped download
# (setup\00_wizard_voice.ps1): the lock, the downloads that go on from the same place, the free space, a step stopped in the middle
# (the launcher, step 19). Real runs of copies in small temporary projects, never on this project.
#  - No internet: in every copy the addresses are replaced with a small file server of this harness on 127.0.0.1, the files are small
#    fakes with their own sums; the harness checks that no other address is left. The curl.exe is the one of Windows.
#  - Runs as the launcher does it: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy>, output taken away, input
#    closed; one group runs in a hidden window of its own - the way with the progress meter. Every run sees another curl.exe in its PATH
#    and a settings file of curl that spoils every download: the step must use neither.
#  - Only processes started here are stopped (a step stopped in the middle of a download, with its curl.exe).
#  - A rule is proven by a "mutant": a copy with that rule taken back - at least one check of its group must fail on it.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line VOICE STEP TEST ALL OK (N) (exit 0) or VOICE STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\VoiceStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupSrc = Join-Path $ProjectRoot 'setup'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Utf8 = New-Object Text.UTF8Encoding($false)
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
$script:CaseNo = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('voice_step_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) {
  "REFUSED: -TempRoot $TempRoot is a file or a folder that is not empty. Nothing was done."
  exit 1
}
if (($TempRoot + '\').StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
  "REFUSED: -TempRoot $TempRoot is inside this project. Nothing was done."
  exit 1
}
[void][IO.Directory]::CreateDirectory($TempRoot)
Add-Type -AssemblyName System.IO.Compression

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}
function Write-Bytes {
  param([string]$FilePath, [byte[]]$Data)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  [IO.File]::WriteAllBytes($FilePath, $Data)
}
function Write-Text {
  param([string]$FilePath, [string]$Text)
  Write-Bytes $FilePath $Utf8.GetBytes($Text)
}
function Read-Text {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  try { return (New-Object IO.StreamReader($stream, $Utf8)).ReadToEnd() } finally { $stream.Dispose() }
}
function Get-LiveLength {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return [long]0 }
  try { $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)) } catch { return [long]0 }
  try { return $stream.Length } finally { $stream.Dispose() }
}
function Get-Sha {
  param([byte[]]$Data)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { return ([BitConverter]::ToString($hasher.ComputeHash($Data)) -replace '-', '') } finally { $hasher.Dispose() }
}
function Test-Same {
  param([string]$FilePath, [byte[]]$Data)
  return ([IO.File]::Exists($FilePath) -and ((Get-Sha ([IO.File]::ReadAllBytes($FilePath))) -eq (Get-Sha $Data)))
}
function Get-Half {
  param([byte[]]$Data)
  $piece = New-Object byte[] ([int][math]::Floor($Data.Length / 2))
  [Array]::Copy($Data, $piece, $piece.Length)
  return , $piece
}

# ---------------------------------------------------------------- the file server
# A key - <mirror|author>/<name>. Its mode: '' - as asked; drop - the connection is closed; codeNNN - that answer; bad - one byte is
# another one; pieces - a quarter of the file, then the end; stall - half of the rest at the first time, then silence; norange - from
# the beginning whatever is asked; page - a web page with the code 200.
$serverSource = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
public class L2VoiceServer
{
	public readonly Dictionary<string, byte[]> Files = new Dictionary<string, byte[]>();
	public readonly Dictionary<string, string> Modes = new Dictionary<string, string>();
	readonly List<string> _log = new List<string>();
	readonly TcpListener _listener = new TcpListener(IPAddress.Loopback, 0);
	public int Port;
	public void Start() { _listener.Start(64); Port = ((IPEndPoint) _listener.LocalEndpoint).Port; Thread t = new Thread(Loop); t.IsBackground = true; t.Start(); }
	public void Stop() { _listener.Stop(); }
	// "<key>|<the first byte asked>" of every request.
	public string[] Asked() { lock (_log) return _log.ToArray(); }
	public void Reset() { lock (_log) { _log.Clear(); Modes.Clear(); } }
	public void Forget() { lock (_log) _log.Clear(); }
	void Loop()
	{
		try { while (true) { TcpClient c = _listener.AcceptTcpClient(); Thread t = new Thread(delegate() { try { Serve(c); } catch { } finally { c.Close(); } }); t.IsBackground = true; t.Start(); } }
		catch { }
	}
	void Serve(TcpClient c)
	{
		NetworkStream s = c.GetStream();
		StringBuilder head = new StringBuilder();
		int b;
		while ((b = s.ReadByte()) >= 0) { head.Append((char) b); if (head.ToString().EndsWith("\r\n\r\n")) break; }
		string[] lines = head.ToString().Split(new string[] { "\r\n" }, StringSplitOptions.None);
		string key = lines[0].Split(' ')[1].Trim('/');
		int from = 0;
		foreach (string l in lines) if (l.ToLowerInvariant().StartsWith("range: bytes=")) from = int.Parse(l.Substring(13).Split('-')[0]);
		string mode;
		byte[] data;
		bool first = true;
		lock (_log)
		{
			foreach (string seen in _log) if (seen.StartsWith(key + "|")) first = false;
			_log.Add(key + "|" + from);
			Modes.TryGetValue(key, out mode);
			Files.TryGetValue(key, out data);
		}
		if (mode == null) mode = "";
		if (mode == "drop") return;
		if (data == null) mode = "code404";
		if (mode.StartsWith("code") || (mode == "page"))
		{
			byte[] page = Encoding.ASCII.GetBytes("<!DOCTYPE html><html><body>please log in</body></html>");
			Send(s, "HTTP/1.1 " + ((mode == "page") ? "200 OK" : mode.Substring(4) + " No") + "\r\nContent-Type: text/html\r\nContent-Length: " + page.Length + "\r\nConnection: close\r\n\r\n");
			s.Write(page, 0, page.Length);
			return;
		}
		if (mode == "bad") { data = (byte[]) data.Clone(); data[data.Length / 2] ^= 0x55; }
		if (mode == "norange") from = 0;
		if ((from > 0) && (from >= data.Length)) { Send(s, "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return; }
		int left = data.Length - from, send = left;
		if (mode == "pieces") send = Math.Min(left, data.Length / 4 + 1);
		bool stall = (mode == "stall") && first;
		if (stall) send = left / 2;
		Send(s, (from > 0 ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + (data.Length - 1) + "/" + data.Length + "\r\n" : "HTTP/1.1 200 OK\r\n") + "Content-Type: application/octet-stream\r\nContent-Length: " + left + "\r\nConnection: close\r\n\r\n");
		s.Write(data, from, send);
		s.Flush();
		if (stall) Thread.Sleep(25000);
	}
	static void Send(NetworkStream s, string text) { byte[] t = Encoding.ASCII.GetBytes(text); s.Write(t, 0, t.Length); s.Flush(); }
}
'@

# ---------------------------------------------------------------- the fake files
$Random = New-Object Random 25
function New-Noise { param([int]$Size) $noise = New-Object byte[] $Size; $Random.NextBytes($noise); return , $noise }
function New-Pack {
  param($Entries)
  $memory = New-Object IO.MemoryStream
  $zip = New-Object IO.Compression.ZipArchive($memory, [IO.Compression.ZipArchiveMode]::Create, $true)
  foreach ($entryName in $Entries.Keys) {
    $stream = $zip.CreateEntry($entryName).Open()
    $entryBytes = [byte[]]$Entries[$entryName]
    $stream.Write($entryBytes, 0, $entryBytes.Length)
    $stream.Dispose()
  }
  $zip.Dispose()
  return , $memory.ToArray()
}
# As the real one: a key of two characters stops piper for Windows, a key written \u... is one character.
$VoiceJson = '{"audio": {"sample_rate": 22050}, "phoneme_id_map": {"_": [0], "a": [1], "ab": [2], "\u0259": [3], " ": [4]}, "num_symbols": 256}'
$VoiceJsonFixed = '{"audio": {"sample_rate": 22050}, "phoneme_id_map": {"_": [0], "a": [1], "\u0259": [3], " ": [4]}, "num_symbols": 256}'
$Exe = @{ whisper = (New-Noise 9000); piper = (New-Noise 7000) }
$Dll = New-Noise 5000
$Content = @{
  'whisper-bin-x64.zip' = (New-Pack ([ordered]@{ 'Release/whisper-server.exe' = $Exe.whisper; 'Release/ggml.dll' = $Dll }))
  'ggml-small.bin' = (New-Noise 400000)
  'piper_windows_amd64.zip' = (New-Pack ([ordered]@{ 'piper/piper.exe' = $Exe.piper; 'piper/espeak-ng.dll' = $Dll }))
  'ru_RU-irina-medium.onnx' = (New-Noise 60000)
  'ru_RU-ruslan-medium.onnx' = (New-Noise 50000)
  'ru_RU-irina-medium.onnx.json' = $Utf8.GetBytes($VoiceJson)
  'ru_RU-ruslan-medium.onnx.json' = $Utf8.GetBytes($VoiceJsonFixed)
}
$Installed = @{
  'whisper\Release\whisper-server.exe' = $Exe.whisper; 'whisper\Release\ggml.dll' = $Dll; 'whisper\ggml-small.bin' = $Content['ggml-small.bin']
  'piper\piper.exe' = $Exe.piper; 'piper\espeak-ng.dll' = $Dll
  'voices\ru_RU-irina-medium.onnx' = $Content['ru_RU-irina-medium.onnx']; 'voices\ru_RU-ruslan-medium.onnx' = $Content['ru_RU-ruslan-medium.onnx']
  'voices\ru_RU-irina-medium.onnx.json' = $Utf8.GetBytes($VoiceJsonFixed); 'voices\ru_RU-ruslan-medium.onnx.json' = $Utf8.GetBytes($VoiceJsonFixed)
}
$ExeOfPath = @{ 'whisper\Release\whisper-server.exe' = $Exe.whisper; 'piper\piper.exe' = $Exe.piper }

# The step with the addresses and the sums of the fakes. Every place must be there; no address of the internet may stay.
function Convert-Step {
  param([string]$StepText)
  $text = $StepText
  foreach ($name in $Content.Keys) {
    $rx = New-Object regex("(@\{ Name = '" + [regex]::Escape($name) + "'; Url = )('[^']*'|`"[^`"]*`")(; Sha256 = ')[0-9A-F]{64}'")
    if ($rx.Matches($text).Count -ne 1) { throw "the harness: no single download entry $name in the step" }
    $text = $rx.Replace($text, ('${1}' + "'http://127.0.0.1:$($Server.Port)/author/$name'" + '${3}' + (Get-Sha $Content[$name]) + "'"))
  }
  foreach ($match in @([regex]::Matches($StepText, "@\{ Path = '([^']+)'; Sha256 = '([0-9A-F]{64})'"))) {
    $rel = $match.Groups[1].Value
    $bytes = if ($ExeOfPath.ContainsKey($rel)) { $ExeOfPath[$rel] } else { $Content[(Split-Path -Leaf $rel)] }
    $text = $text.Replace($match.Value, "@{ Path = '$rel'; Sha256 = '$(Get-Sha $bytes)'")
  }
  $text = $text -replace "\`$MirrorUrl = 'https://[^']*'", "`$MirrorUrl = 'http://127.0.0.1:$($Server.Port)/mirror'" -replace "\`$VoicesUrl = 'https://[^']*'", "`$VoicesUrl = ''"
  if ($text.Contains('https://')) { throw 'the harness: an address of the internet is left in the copy of the step' }
  return $text
}
$LibEdits = @{ Pause = @('$RetryPauseSec = 5 ', '$RetryPauseSec = 0 '); Stall = @('$StallSec      = 60 ', '$StallSec      = 2 ')
  Free = 'function Get-FreeBytes { return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace }' }

# A small project: the step, its undo, the library. -FreeMb: what the disk says; -Have: files under voice\ (path -> bytes).
function New-MiniProject {
  param([string]$StepText, [int]$FreeMb = 5000, [hashtable]$Have = @{}, [switch]$SlowStall)
  $script:CaseNo++
  $dir = Join-Path $TempRoot ('p' + $script:CaseNo)
  [void][IO.Directory]::CreateDirectory("$dir\setup\logs")
  Write-Text "$dir\setup\25_voice.ps1" (Convert-Step $StepText)
  Write-Text "$dir\setup\25_voice_undo.ps1" $script:UndoText
  $lib = $LibText
  foreach ($edit in @($LibEdits.Pause, $(if ($SlowStall) { $null } else { $LibEdits.Stall }), @($LibEdits.Free, "function Get-FreeBytes { return [long]$FreeMb * 1MB }"))) {
    if (-not $edit) { continue }
    if ($lib.Split([string[]]@($edit[0]), 'None').Count -ne 2) { throw "the harness: no single place '$($edit[0])' in the library" }
    $lib = $lib.Replace($edit[0], $edit[1])
  }
  Write-Text "$dir\setup\36_download_lib.ps1" $lib
  foreach ($rel in $Have.Keys) { Write-Bytes "$dir\voice\$rel" $Have[$rel] }
  $Server.Reset()
  return [pscustomobject]@{ Dir = $dir; Voice = "$dir\voice"; Log = "$dir\setup\logs\25_voice.log"; Lock = "$dir\setup\logs\25_voice.lock" }
}
function Start-Copy {
  param($Case, [string]$FileName = '25_voice.ps1')
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = '-NoProfile -ExecutionPolicy Bypass -NonInteractive -File "' + "$($Case.Dir)\setup\$FileName" + '"'
  if ($FileName -like '*.bat') {
    Write-Text "$($Case.Dir)\setup\$FileName" $script:BatText[$FileName]
    Write-Text "$($Case.Dir)\do.cmd" "@call `"%~dp0setup\$FileName`" <nul`r`n"
    $info.FileName = "$env:SystemRoot\System32\cmd.exe"
    $info.Arguments = "/c `"$($Case.Dir)\do.cmd`""
  }
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $Case.Dir
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  return $proc
}
function Get-Result {
  param($Case, [int]$Code, [string]$Screen, [string]$LogName = '25_voice.log')
  $logText = Read-Text "$($Case.Dir)\setup\logs\$LogName"
  return [pscustomobject]@{ Code = $Code; Screen = $Screen; Log = $logText; Asked = @($Server.Asked())
    End = [string](@($logText -split '\r?\n' | Where-Object { $_.Trim() }) | Select-Object -Last 1) }
}
function Invoke-Copy {
  param($Case, [string]$FileName = '25_voice.ps1')
  $proc = Start-Copy $Case $FileName
  $errTask = $proc.StandardError.ReadToEndAsync()
  $screen = $proc.StandardOutput.ReadToEnd() + $errTask.Result
  $proc.WaitForExit()
  return (Get-Result $Case $proc.ExitCode $screen ([IO.Path]::GetFileNameWithoutExtension($FileName) + '.log'))
}
# The lock as VoiceDiag.Instance of src\voice holds it: the file open for writing, shared with everybody, all of its bytes locked.
function Start-HelperLock {
  param($Case)
  [void][IO.Directory]::CreateDirectory("$($Case.Voice)\tmp")
  $stream = New-Object IO.FileStream("$($Case.Voice)\tmp\helper.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::Write, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  $stream.Lock(0, [long]::MaxValue)
  return $stream
}
# In a window of its own (hidden): the output is a console, not a pipe.
function Invoke-InWindow {
  param($Case)
  $proc = Start-Process -FilePath $PsExe -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -File "' + "$($Case.Dir)\setup\25_voice.ps1" + '"') -WorkingDirectory $Case.Dir -WindowStyle Hidden -PassThru
  [void]$proc.Handle
  if (-not $proc.WaitForExit(120000)) { $proc.Kill() }
  return (Get-Result $Case $proc.ExitCode '')
}
# Everything is installed and nothing else is there. '' - yes.
function Get-Lack {
  param($Case)
  $lack = @(foreach ($rel in $Installed.Keys) { if (-not (Test-Same "$($Case.Voice)\$rel" $Installed[$rel])) { "not right: $rel" } })
  $lack += @(Get-ChildItem -LiteralPath $Case.Voice -Recurse -File -Force -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName.Substring($Case.Voice.Length + 1) } | Where-Object { -not $Installed.ContainsKey($_) } | ForEach-Object { "left: $_" })
  return ($lack -join ', ')
}
$Finished = 'SETUP 25 FINISHED - start start_voice.bat next to the game (hold the middle mouse button in the game window and speak).'
$Heads = "== 1. Speech recognition: whisper.cpp server ==`n== 2. Speech: piper ==`n== 3. Voices =="
$BusyText = 'SETUP 25 FAILED: step 25 already runs (setup\logs\25_voice.lock is held) - '

# The cases on one text of the step, one group or all (''); a list of (title, ok).
function Invoke-Cases {
  param([string]$StepText, [string]$Group)
  $found = New-Object 'System.Collections.Generic.List[object]'
  $note = { param($Title, $Ok) $found.Add([pscustomobject]@{ Title = $Title; Ok = [bool]$Ok }) }
  $want = { param($Name) (-not $Group) -or ($Group -eq $Name) }
  $good = { param($Title, $Case, $Run)
    $lack = Get-Lack $Case
    & $note "$($Title): code 0, FINISHED by the letter, everything is installed and nothing is left over (code $($Run.Code), '$($Run.End)'$(if ($lack) { ", $lack" }))" (($Run.Code -eq 0) -and ($Run.End -ceq $Finished) -and (-not $lack)) }
  $bad = { param($Title, $Run, $Like) & $note "$($Title): code 1, the last line of the log is FAILED with the reason (code $($Run.Code), '$($Run.End)')" (($Run.Code -eq 1) -and ($Run.End -clike "SETUP 25 FAILED: $Like")) }
  $asked = { param($Run, $Key) @($Run.Asked | Where-Object { $_.StartsWith("$Key|") } | ForEach-Object { [int]$_.Split('|')[1] }) }

  if (& $want 'fresh') {
    $case = New-MiniProject $StepText
    $run = Invoke-Copy $case
    & $good 'a clean folder' $case $run
    $headLines = (@($run.Log -split '\r?\n' | Where-Object { $_ -match '^== ' }) -join "`n")
    & $note 'the three headings of the launcher by the letter' ($headLines -ceq $Heads)
    & $note "every file asked once, from the project's copy only ($($run.Asked.Count))" (($run.Asked.Count -eq 7) -and (@($run.Asked | Where-Object { $_ -notlike 'mirror/*|0' }).Count -eq 0))
    & $note 'no progress meter on the taken away output' ($run.Screen -notmatch '% Total|Dload|#{5}')
    & $note 'the key of two characters is taken out of the config of the voice, once' (([regex]::Matches($run.Log, 'removed 1 phoneme_id_map keys')).Count -eq 1)
    $Server.Forget()
    $run = Invoke-Copy $case
    & $good 'a second run after it' $case $run
    & $note 'it asks nobody for anything, unpacks nothing and does not look at the free space' (($run.Asked.Count -eq 0) -and ($run.Log -notmatch 'Disk:|unpacking'))
  }

  if (& $want 'window') {
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part1' = (Get-Half $Content['ggml-small.bin']) }
    $Server.Modes['mirror/ru_RU-irina-medium.onnx'] = 'code404'
    $run = Invoke-InWindow $case
    & $good 'in a window of its own' $case $run
    & $note 'the part went on from the middle there too' (((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq '200000')
    & $note 'the answer 404 is in the log' ($run.Log -match 'source failed \(curl code 22, the server answered 404\)')
  }

  if (& $want 'resume') {
    $model = $Content['ggml-small.bin']
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part1' = (Get-Half $model) }
    $run = Invoke-Copy $case
    & $good 'half of the model is there (.part1)' $case $run
    & $note "only the rest is asked ($((& $asked $run 'mirror/ggml-small.bin') -join ','))" (((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq '200000')
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part2' = (Get-Half $model) }
    $Server.Modes['mirror/ggml-small.bin'] = 'code404'
    $run = Invoke-Copy $case
    & $good 'half of the model from the author (.part2), the project''s copy refuses' $case $run
    & $note "each source goes on with its own part ($((& $asked $run 'author/ggml-small.bin') -join ','))" ((((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq '0') -and (((& $asked $run 'author/ggml-small.bin') -join ',') -eq '200000'))
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part2' = $model; 'whisper\ggml-small.bin.part1' = (Get-Half $model) }
    $run = Invoke-Copy $case
    & $good 'a whole part, stopped before the renaming' $case $run
    & $note 'it is not downloaded again' (@($run.Asked | Where-Object { $_ -like '*ggml-small.bin*' }).Count -eq 0)
    $case = New-MiniProject $StepText
    $Server.Modes['mirror/ggml-small.bin'] = 'pieces'
    $run = Invoke-Copy $case
    & $good 'a connection that breaks again and again' $case $run
    & $note "every try goes on from the end ($((& $asked $run 'mirror/ggml-small.bin') -join ','))" (((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq '0,100001,200002,300003')
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part1' = (Get-Half $model) }
    $Server.Modes['mirror/ggml-small.bin'] = 'norange'
    $run = Invoke-Copy $case
    & $good 'a source that cannot go on from the middle' $case $run
    & $note 'it is downloaded from the beginning' (((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq '200000,0')
    # Longer than the whole file: 416.
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part1' = [byte[]]($model + (New-Noise 500)) }
    & $good 'a part longer than the file' $case (Invoke-Copy $case)
  }

  if (& $want 'stall') {
    $case = New-MiniProject $StepText
    $Server.Modes['mirror/ggml-small.bin'] = 'stall'
    $stallWatch = [Diagnostics.Stopwatch]::StartNew()
    $run = Invoke-Copy $case
    & $good 'a source that falls silent in the middle' $case $run
    & $note "it is dropped soon and asked again for the rest ($([int]$stallWatch.Elapsed.TotalSeconds) s, $((& $asked $run 'mirror/ggml-small.bin') -join ','))" (($stallWatch.Elapsed.TotalSeconds -lt 20) -and (((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq '0,200000'))
  }

  if (& $want 'sources') {
    $case = New-MiniProject $StepText
    foreach ($name in $Content.Keys) { $Server.Modes["mirror/$name"] = 'drop' }
    $run = Invoke-Copy $case
    & $good "the project's copy does not answer: the author" $case $run
    & $note 'the skipped source is in the log' ($run.Log -match 'source failed \(curl code 52')
    $case = New-MiniProject $StepText
    $Server.Modes['mirror/ggml-small.bin'] = 'bad'
    $run = Invoke-Copy $case
    & $good "a spoiled file in the project's copy: the author" $case $run
    & $note 'the wrong sum is in the log' ($run.Log -match 'SHA-256 mismatch: expected [0-9A-F]{64}, got [0-9A-F]{64} - the file is deleted')
    $case = New-MiniProject $StepText
    $Server.Modes['mirror/ggml-small.bin'] = 'code404'
    $Server.Modes['author/ggml-small.bin'] = 'code403'
    $run = Invoke-Copy $case
    & $bad 'both sources refuse' $run 'no source gave ggml-small.bin: *mirror/ggml-small.bin - curl code 22*404*; *author/ggml-small.bin - curl code 22*403* - run 25_voice.bat again (an interrupted download resumes)'
    & $note 'no progress meter among the words of the failure' ($run.Log -notmatch '% Total|Dload|--:--')
    & $note 'a refusal is not asked again' (@($run.Asked | Where-Object { $_ -like '*ggml-small.bin*' }).Count -eq 2)
    & $note 'what is installed stays: whisper-server.exe' (Test-Same "$($case.Voice)\whisper\Release\whisper-server.exe" $Exe.whisper)
    $Server.Modes.Clear()
    & $good 'the next run after it' $case (Invoke-Copy $case)
    $case = New-MiniProject $StepText
    foreach ($name in $Content.Keys) { $Server.Modes["mirror/$name"] = 'drop'; $Server.Modes["author/$name"] = 'drop' }
    $run = Invoke-Copy $case
    & $bad 'nobody answers' $run 'no source gave whisper-bin-x64.zip: *'
    & $note "three tries for each source ($($run.Asked.Count))" ($run.Asked.Count -eq 6)
    $case = New-MiniProject $StepText
    $Server.Modes['mirror/ggml-small.bin'] = 'bad'
    $Server.Modes['author/ggml-small.bin'] = 'bad'
    $run = Invoke-Copy $case
    & $bad 'a wrong file in both sources' $run 'no source gave ggml-small.bin: *SHA-256 mismatch*SHA-256 mismatch*'
    & $note 'the wrong files are deleted' (@(Get-ChildItem -LiteralPath $case.Voice -Recurse -File | Where-Object { $_.Name -like '*.part*' }).Count -eq 0)
  }

  if (& $want 'page') {
    $case = New-MiniProject $StepText -Have @{ 'whisper\ggml-small.bin.part1' = (Get-Half $Content['ggml-small.bin']) }
    $Server.Modes['mirror/ggml-small.bin'] = 'page'
    $Server.Modes['author/ggml-small.bin'] = 'drop'
    $run = Invoke-Copy $case
    & $bad 'a login page of a Wi-Fi instead of the rest' $run 'no source gave ggml-small.bin: *a web page came instead of the file*'
    & $note 'the good part is kept' (Test-Same "$($case.Voice)\whisper\ggml-small.bin.part1" (Get-Half $Content['ggml-small.bin']))
  }

  if (& $want 'killed') {
    $case = New-MiniProject $StepText -SlowStall
    $Server.Modes['mirror/ggml-small.bin'] = 'stall'
    $proc = Start-Copy $case
    $partPath = "$($case.Voice)\whisper\ggml-small.bin.part1"
    $partWatch = [Diagnostics.Stopwatch]::StartNew()
    while (((Get-LiveLength $partPath) -lt 100000) -and ($partWatch.Elapsed.TotalSeconds -lt 60)) { Start-Sleep -Milliseconds 100 }
    $curls = @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$($proc.Id)" | Where-Object { $_.Name -eq 'curl.exe' } | ForEach-Object { [Diagnostics.Process]::GetProcessById([int]$_.ProcessId) })
    & $note "in the middle of the download: one curl.exe ($($curls.Count)), a piece of the file ($(Get-LiveLength $partPath))" (($curls.Count -eq 1) -and ((Get-LiveLength $partPath) -ge 100000))
    $second = Invoke-Copy $case
    & $note "a second run now: code 1, the words of the lock on the screen, the log of the first run untouched (code $($second.Code))" (($second.Code -eq 1) -and $second.Screen.Contains($BusyText) -and (-not $second.Log.Contains('FAILED')) -and $second.Log.Contains('== 1.'))
    $undo = Invoke-Copy $case '25_voice_undo.ps1'
    & $note "the undo now: refused, nothing removed (code $($undo.Code), '$($undo.End)')" (($undo.Code -eq 1) -and ($undo.End -like 'SETUP 25 UNDO FAILED: step 25 runs now (setup\logs\25_voice.lock *Nothing was removed.') -and ((Get-LiveLength $partPath) -ge 100000) -and [IO.File]::Exists("$($case.Voice)\whisper\Release\whisper-server.exe"))
    if (-not $proc.HasExited) { $proc.Kill() }
    [void]$proc.WaitForExit(10000)
    $curlGone = $true
    foreach ($curlProc in $curls) { if (-not $curlProc.WaitForExit(5000)) { $curlGone = $false; $curlProc.Kill() } }
    $keptBytes = Get-LiveLength $partPath
    & $note 'the step is killed: its curl.exe ends with it' $curlGone
    $Server.Reset()
    $run = Invoke-Copy $case
    & $good 'the run after it' $case $run
    & $note "it goes on from the same place, $keptBytes ($((& $asked $run 'mirror/ggml-small.bin') -join ','))" (($keptBytes -ge 100000) -and (((& $asked $run 'mirror/ggml-small.bin') -join ',') -eq "$keptBytes"))
  }

  if (& $want 'unpack') {
    # Killed in the middle of the unpacking: the program is there, a library is not, the archive is not deleted yet.
    $case = New-MiniProject $StepText -Have @{ 'whisper\Release\whisper-server.exe' = [byte[]](1, 2, 3); 'whisper-bin-x64.zip' = $Content['whisper-bin-x64.zip'] }
    $run = Invoke-Copy $case
    & $good 'stopped in the middle of the unpacking' $case $run
    & $note 'the archive is unpacked again, not downloaded' (@($run.Asked | Where-Object { $_ -like '*whisper-bin-x64.zip*' }).Count -eq 0)
    $case = New-MiniProject $StepText -Have @{ 'piper_windows_amd64.zip' = (Get-Half $Content['piper_windows_amd64.zip']) }
    & $good 'a spoiled archive there' $case (Invoke-Copy $case)
    # A wrong program is deleted, the step says so; the next run puts it back.
    $case = New-MiniProject $StepText -Have @{ 'whisper\Release\whisper-server.exe' = [byte[]](1, 2, 3) }
    $run = Invoke-Copy $case
    & $bad 'a wrong whisper-server.exe' $run 'SHA-256 mismatch: voice\whisper\Release\whisper-server.exe expected *'
    & $good 'the next run after it' $case (Invoke-Copy $case)
  }

  if (& $want 'cut') {
    # The step stops for a while in the middle of the unpacking (a library has not come out yet) and is killed there.
    foreach ($archive in @(@('whisper-bin-x64', 'whisper\Release', 'Release\ggml.dll'), @('piper_windows_amd64', 'piper', 'piper\espeak-ng.dll'))) {
      $unpackLine = 'Expand-Archive -LiteralPath $zipPath -DestinationPath $stagingDir -Force -ErrorAction Stop'
      $pause = "; if (`$ZipName -eq '$($archive[0]).zip') { [IO.File]::Delete((Join-Path `$stagingDir '$($archive[2])')); [IO.File]::WriteAllText((Join-Path `$PSScriptRoot 'logs\middle.txt'), ''); Start-Sleep -Seconds 60 }"
      if (-not $StepText.Contains($unpackLine)) { throw 'the harness: no line of the unpacking in the step' }
      $case = New-MiniProject $StepText.Replace($unpackLine, $unpackLine + $pause)
      $proc = Start-Copy $case
      $midWatch = [Diagnostics.Stopwatch]::StartNew()
      while ((-not [IO.File]::Exists("$($case.Dir)\setup\logs\middle.txt")) -and ($midWatch.Elapsed.TotalSeconds -lt 60)) { Start-Sleep -Milliseconds 100 }
      if (-not $proc.HasExited) { $proc.Kill() }
      [void]$proc.WaitForExit(10000)
      & $note "$($archive[0]), killed in the middle of the unpacking: no half of the engine in its place, the archive is still there (the sign for the launcher)" ([IO.File]::Exists("$($case.Dir)\setup\logs\middle.txt") -and [IO.File]::Exists("$($case.Voice)\$($archive[0]).zip") -and (-not [IO.Directory]::Exists("$($case.Voice)\$($archive[1])")))
      Write-Text "$($case.Voice)\$($archive[0]).unpack\$(Split-Path -Parent $archive[2])\stray.tmp" 'x'
      Write-Text "$($case.Dir)\setup\25_voice.ps1" (Convert-Step $StepText)
      $Server.Forget()
      $run = Invoke-Copy $case
      & $good "$($archive[0]), the run after it" $case $run
      & $note 'the archive is not downloaded again' (@($run.Asked | Where-Object { $_ -like "*$($archive[0]).zip*" }).Count -eq 0)
    }
  }

  if (& $want 'space') {
    $case = New-MiniProject $StepText -FreeMb 1299
    $run = Invoke-Copy $case
    & $bad 'not enough space' $run 'not enough space on the disk *: needed 1300 MB, free 1299 MB. Free some space and run this step again. Nothing was downloaded.'
    & $note 'nobody is asked, the folder voice is not made' (($run.Asked.Count -eq 0) -and (-not [IO.Directory]::Exists($case.Voice)))
    $case = New-MiniProject $StepText -FreeMb 1300
    & $good 'just enough' $case (Invoke-Copy $case)
    $case = New-MiniProject $StepText -FreeMb 830 -Have @{ 'whisper\ggml-small.bin' = $Content['ggml-small.bin'] }
    & $good 'the model is there: less is needed' $case (Invoke-Copy $case)
  }

  if (& $want 'lock') {
    $case = New-MiniProject $StepText
    Write-Text $case.Log 'the log of the running one'
    $held = New-Object IO.FileStream($case.Lock, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    try { $run = Invoke-Copy $case } finally { $held.Dispose() }
    & $note "the lock is held: code 1, the words on the screen, the log untouched, nothing downloaded (code $($run.Code))" (($run.Code -eq 1) -and $run.Screen.Contains($BusyText) -and ($run.Log -ceq 'the log of the running one') -and ($run.Asked.Count -eq 0) -and (-not [IO.Directory]::Exists($case.Voice)))
    # The file of the lock left by a killed run is no lock.
    & $good 'the file of the lock is there but free' $case (Invoke-Copy $case)
    $case = New-MiniProject $StepText
    [IO.File]::Delete("$($case.Dir)\setup\36_download_lib.ps1")
    & $bad 'the library is missing' (Invoke-Copy $case) 'setup\36_download_lib.ps1 was not found*'
  }

  if (& $want 'undo') {
    $case = New-MiniProject $StepText -Have @{ 'voice.ini' = $Utf8.GetBytes('Key=1'); 'whisper\ggml-small.bin.part1' = [byte[]](1, 2); 'piper\piper.exe' = [byte[]](1, 2) }
    $held = New-Object IO.FileStream($case.Lock, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    try { $run = Invoke-Copy $case '25_voice_undo.ps1' } finally { $held.Dispose() }
    & $note "the undo while step 25 holds its lock: refused, nothing removed (code $($run.Code))" (($run.Code -eq 1) -and ($run.End -like 'SETUP 25 UNDO FAILED: step 25 runs now*') -and [IO.File]::Exists("$($case.Voice)\piper\piper.exe") -and [IO.File]::Exists("$($case.Voice)\whisper\ggml-small.bin.part1"))
    $here = { (@(Get-ChildItem -LiteralPath $case.Voice -Recurse -Force | ForEach-Object { "$($_.FullName)|$(if (-not $_.PSIsContainer) { $_.Length })" }) | Sort-Object) -join "`n" }
    $helper = Start-HelperLock $case
    try {
      $filesBefore = & $here
      $run = Invoke-Copy $case '25_voice_undo.ps1'
      $filesAfter = & $here
      $still = $false
      try { $probe = New-Object IO.FileStream($helper.Name, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)); try { [void]$probe.ReadByte() } finally { $probe.Dispose() } } catch { $still = $true }
    } finally { $helper.Dispose() }
    & $note "the helper holds its lock (its programs are not seen): refused with the advice, nothing removed (code $($run.Code), '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 25 UNDO FAILED: the voice helper is running (voice\tmp\helper.lock is held) - close the start_voice.bat window and run 25_voice_undo.bat again. Nothing was removed.') -and ($filesBefore -ceq $filesAfter) -and ($run.Log -notmatch '  removed '))
    & $note 'the lock of the helper is as it was' $still
    # Programs of the voice that outlived their helper: the lock is free. -Hidden - as one started by an administrator: its path cannot be
    # read (the copy of the undo sees no path at all; a real whisper-server.exe on this PC changes nothing either). -Closed - the file of
    # the engine here cannot be opened for writing. Every case lays its programs anew: a spoiled undo has removed them.
    $hideLine = 'Path = $procPath }'
    $whisperExe = "$($case.Voice)\whisper\Release\whisper-server.exe"
    $piperExe = "$($case.Voice)\piper\piper.exe"
    $foreignExe = "$($case.Dir)\other\whisper-server.exe"
    $undoWhile = { param($Program, [bool]$Hidden, [bool]$Closed)
      foreach ($place in $piperExe, $whisperExe, $foreignExe) {
        if ([IO.File]::Exists($place)) { [IO.File]::SetAttributes($place, [IO.FileAttributes]::Normal) }
        Write-Bytes $place ([IO.File]::ReadAllBytes($SleeperExe))
      }
      if ($Closed) { [IO.File]::SetAttributes($whisperExe, [IO.FileAttributes]::ReadOnly) }
      $stamp = [IO.File]::GetLastWriteTimeUtc($whisperExe)
      if ($script:UndoText.Split([string[]]@($hideLine), 'None').Count -ne 2) { throw "the harness: no single place '$hideLine' in the undo" }
      Write-Text "$($case.Dir)\setup\25_voice_undo.ps1" $(if ($Hidden) { $script:UndoText.Replace($hideLine, 'Path = $null }') } else { $script:UndoText })
      $sleeper = Start-Process -FilePath $Program -WindowStyle Hidden -PassThru
      try {
        $filesBefore = & $here
        $run = Invoke-Copy $case '25_voice_undo.ps1'
        $kept = ($filesBefore -ceq (& $here)) -and (Test-Same $whisperExe ([IO.File]::ReadAllBytes($SleeperExe))) -and ([IO.File]::GetLastWriteTimeUtc($whisperExe) -eq $stamp)
      } finally { if (-not $sleeper.HasExited) { $sleeper.Kill() }; [void]$sleeper.WaitForExit(10000) }
      [pscustomobject]@{ Run = $run; Kept = $kept; Id = $sleeper.Id } }
    $advice = 'close the start_voice.bat window and run 25_voice_undo.bat again; if the window is closed already, restart the computer first. Nothing was removed.'
    $refused = { param($Title, $Seen, $Why) & $note "$($Title): refused in one line with the advice, nothing removed or changed (code $($Seen.Run.Code), '$($Seen.Run.End)')" (($Seen.Run.Code -eq 1) -and ($Seen.Run.End -clike "SETUP 25 UNDO FAILED: the voice helper still works ($Why) - $advice") -and $Seen.Kept -and (([regex]::Matches($Seen.Run.Log, 'FAILED')).Count -eq 1) -and ($Seen.Run.Log -notmatch '  removed ')) }
    $seenRun = & $undoWhile $piperExe $false
    & $refused 'a piper.exe of this folder runs, the lock is free' $seenRun "piper PID $($seenRun.Id) runs from voice\"
    & $refused 'a whisper-server.exe of this folder runs as administrator' (& $undoWhile $whisperExe $true) 'voice\whisper\Release\whisper-server.exe runs or is in use'
    # A file that cannot be asked.
    $seenRun = & $undoWhile $foreignExe $true $true
    & $refused 'a whisper-server.exe with an unread path, the file here cannot be asked' $seenRun "*whisper-server PID $($seenRun.Id)* may be a program of voice\ - its path cannot be read"
    $seenRun = & $undoWhile $foreignExe $true
    & $note "a whisper-server.exe of another folder runs, its path is not read either: it is not taken for this one (code $($seenRun.Run.Code), '$($seenRun.Run.End)')" (($seenRun.Run.Code -eq 0) -and ($seenRun.Run.End -like 'SETUP 25 UNDO FINISHED*'))
    Write-Text "$($case.Dir)\setup\25_voice_undo.ps1" $script:UndoText
    Write-Bytes $piperExe ([byte[]](1, 2))
    Write-Bytes "$($case.Voice)\whisper\ggml-small.bin.part1" ([byte[]](1, 2))
    $run = Invoke-Copy $case '25_voice_undo.ps1'
    & $note "the undo: everything but voice.ini is removed, stopped downloads too (code $($run.Code), '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 25 UNDO FINISHED*') -and ((@(Get-ChildItem -LiteralPath $case.Voice -Recurse -Force | ForEach-Object { $_.Name }) -join ',') -eq 'voice.ini'))
    $run = Invoke-Copy $case
    & $note "step 25 after the undo: the lock is free (code $($run.Code))" (($run.Code -eq 0) -and ($run.End -ceq $Finished))
  }

  if (& $want 'bat') {
    $case = New-MiniProject $StepText
    $words = { param($Title, $Run, $Yes, $No) & $note "$($Title): ==== $Yes in the window, no ==== $No ('$($Run.End)')" ($Run.Screen.Contains("==== $Yes") -and (-not $Run.Screen.Contains("==== $No")) -and ($Run.End -clike "SETUP 25*$Yes*")) }
    foreach ($name in $Content.Keys) { $Server.Modes["mirror/$name"] = 'code404'; $Server.Modes["author/$name"] = 'code404' }
    & $words '25_voice.bat, no source gives the file' (Invoke-Copy $case '25_voice.bat') 'FAILED' 'FINISHED'
    $Server.Reset()
    $run = Invoke-Copy $case '25_voice.bat'
    & $words '25_voice.bat' $run 'FINISHED' 'FAILED'
    & $good '25_voice.bat' $case $run
    $helper = Start-HelperLock $case
    try { $run = Invoke-Copy $case '25_voice_undo.bat' } finally { $helper.Dispose() }
    & $words '25_voice_undo.bat, the helper works' $run 'FAILED' 'FINISHED'
    & $words '25_voice_undo.bat' (Invoke-Copy $case '25_voice_undo.bat') 'FINISHED' 'FAILED'
  }
  return $found
}

# What the wizard sees of a stopped download: Get-L2VoiceState of this text of the file.
function Get-WizardChecks {
  param([string]$WizardText)
  $wizardFile = Join-Path $TempRoot 'wizard_voice.ps1'
  Write-Text $wizardFile $WizardText
  function Test-L2StepLock { param($LockPath) return @{ Held = $false } }
  function Read-L2Text { param($FilePath) return '' }
  . $wizardFile
  $tries = @(@('ggml-small.bin.part1', $true), @('ggml-small.bin.part2', $true), @('ggml-small.bin.part', $true), @('ggml-small.bin.partial', $false), @('ggml.part.txt', $false))
  foreach ($try in $tries) {
    $script:CaseNo++
    $dir = Join-Path $TempRoot ('w' + $script:CaseNo)
    Write-Text "$dir\voice\whisper\$($try[0])" 'x'
    $seen = Get-L2VoiceState $dir $false
    [pscustomobject]@{ Title = "the wizard, only $($try[0]): Part $($try[1]), the engines $(if ($try[1]) { 'partial' } else { 'none' }) ($($seen.Part), $($seen.Engines))"
      Ok = (($seen.Part -eq $try[1]) -and ($seen.Engines -eq $(if ($try[1]) { 'partial' } else { 'none' }))) }
  }
}

$oldEnv = @{ PATH = $env:PATH; CURL_HOME = $env:CURL_HOME; NO_PROXY = $env:NO_PROXY }
$Server = $null
try {
  Add-Type -TypeDefinition $serverSource
  $Server = New-Object L2VoiceServer
  foreach ($name in $Content.Keys) { $Server.Files["mirror/$name"] = $Content[$name]; $Server.Files["author/$name"] = $Content[$name] }
  $Server.Start()
  # A curl.exe that is no curl and a settings file that lets no download through.
  $trapDir = Join-Path $TempRoot 'trap'
  [void][IO.Directory]::CreateDirectory($trapDir)
  [IO.File]::Copy("$env:SystemRoot\System32\whoami.exe", "$trapDir\curl.exe")
  foreach ($rcName in '.curlrc', '_curlrc') { Write-Text "$trapDir\$rcName" "max-filesize = 1`n" }
  $env:PATH = "$trapDir;$env:PATH"
  $env:CURL_HOME = $trapDir
  $env:NO_PROXY = '127.0.0.1'

  $StepSrc = Join-Path $SetupSrc '25_voice.ps1'
  $stepSource = [IO.File]::ReadAllText($StepSrc) -replace '\r?\n', "`r`n"
  $undoSource = [IO.File]::ReadAllText((Join-Path $SetupSrc '25_voice_undo.ps1')) -replace '\r?\n', "`r`n"
  $LibText = [IO.File]::ReadAllText((Join-Path $SetupSrc '36_download_lib.ps1')) -replace '\r?\n', "`r`n"
  $wizardSource = [IO.File]::ReadAllText((Join-Path $SetupSrc '00_wizard_voice.ps1')) -replace '\r?\n', "`r`n"
  $script:UndoText = $undoSource
  $batSource = @{}
  foreach ($batName in '25_voice.bat', '25_voice_undo.bat') { $batSource[$batName] = [IO.File]::ReadAllText((Join-Path $SetupSrc $batName)) -replace '\r?\n', "`r`n" }
  $script:BatText = $batSource.Clone()
  # Stands for a program of the voice that works.
  $SleeperExe = Join-Path $TempRoot 'sleeper.exe'
  Add-Type -TypeDefinition 'public static class L2Sleeper { public static void Main() { System.Threading.Thread.Sleep(60000); } }' -OutputAssembly $SleeperExe -OutputType ConsoleApplication

  '== The text of the step'
  foreach ($pair in @(@('25_voice.ps1', $stepSource), @('25_voice_undo.ps1', $undoSource))) {
    Check "$($pair[0]): ASCII only, no BOM, no Read-Host" ((-not ($pair[1] -match '[^\x00-\x7F]')) -and (-not $pair[1].Contains('Read-Host')))
    $tokens = $null
    $parseErrors = $null
    $tree = [Management.Automation.Language.Parser]::ParseInput($pair[1], [ref]$tokens, [ref]$parseErrors)
    $catches = @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.CatchClauseAst] }, $true) | Where-Object { $_.Body.Extent.Text.Contains('FAILED') })
    $notExit = @($catches | Where-Object { $last = @($_.Body.Statements) | Select-Object -Last 1; -not ($last -and ($last.Extent.Text -match '^exit\s+1$')) })
    Check "$($pair[0]): parses ($($parseErrors.Count) errors), every catch that writes FAILED ends with exit 1 ($($catches.Count))" (($parseErrors.Count -eq 0) -and ($catches.Count -ge 1) -and ($notExit.Count -eq 0))
    $spellings = @{}
    foreach ($varNode in @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.VariableExpressionAst] }, $true))) {
      $varName = $varNode.VariablePath.UserPath -replace '^script:', ''
      $lower = $varName.ToLowerInvariant()
      if (-not $spellings.ContainsKey($lower)) { $spellings[$lower] = New-Object 'System.Collections.Generic.HashSet[string]' }
      [void]$spellings[$lower].Add($varName)
    }
    $clashes = @($spellings.Keys | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
    Check "$($pair[0]): no name with two spellings$(if ($clashes) { ': ' + ($clashes -join ', ') })" ($clashes.Count -eq 0)
  }
  Check 'the word of the launcher: 25_voice.lock stands in the text of the step' $stepSource.Contains('25_voice.lock')
  $spaceNames = @([regex]::Matches([regex]::Match($stepSource, '\$SpaceMb = @\{(.*?)\}').Groups[1].Value, "'([^']+)' = (\d+)") | ForEach-Object { $_.Groups[1].Value })
  Check "the space is counted for every download but the configs of the voices ($($spaceNames.Count))" ((($spaceNames | Sort-Object) -join '|') -ceq ((@($Content.Keys | Where-Object { $_ -notlike '*.json' }) | Sort-Object) -join '|'))

  # The launcher lets the unpacking end by the archives and tells the phases by the headings.
  $launcherDir = Join-Path $ProjectRoot 'launcher\app\src-tauri\src'
  if ([IO.File]::Exists("$launcherDir\voice_plan.rs")) {
    $planText = [IO.File]::ReadAllText("$launcherDir\voice_plan.rs")
    $phaseText = [IO.File]::ReadAllText("$launcherDir\setup_phases.rs")
    $archiveNames = @([regex]::Matches($planText, '_ARCHIVE: &str = r"voice\\([^"]+)"') | ForEach-Object { $_.Groups[1].Value })
    Check "the archives the launcher looks for are those of the step ($($archiveNames -join ', '))" (($archiveNames.Count -eq 2) -and (@($archiveNames | Where-Object { -not $stepSource.Contains("@{ Name = '$_'; Dir = ") }).Count -eq 0))
    $voicePhases = [regex]::Match($phaseText, '(?s)const VOICE: &\[Phase\] = &\[(.*?)\n\];').Groups[1].Value
    $phaseHeads = @([regex]::Matches($voicePhases, '&\["(== [^"]+)"\]') | ForEach-Object { $_.Groups[1].Value })
    $stepHeads = $Heads -split "`n"
    Check "the headings the launcher waits for are those of the step ($($phaseHeads.Count))" (($phaseHeads.Count -eq 3) -and (@(0..2 | Where-Object { -not $stepHeads[$_].StartsWith($phaseHeads[$_]) }).Count -eq 0))
  }

  '== Runs of the step'
  foreach ($result in (Invoke-Cases $stepSource '')) { Check $result.Title $result.Ok }
  foreach ($result in @(Get-WizardChecks $wizardSource)) { Check $result.Title $result.Ok }

  '== Mutants: each must fail at least one check of its group'
  $mutants = @(
    @('the settings file of the player is read', 'fresh', 'step', "(@('-q', '-sS')", "(@('-sS')"),
    @('the progress meter on the taken away output', 'sources', 'step', "(@('-q', '-sS')", "(@('-q')"),
    @('the space is asked for although everything is here', 'fresh', 'step', 'if ($needBytes -gt 0) { Assert-Space', 'if ($true) { Assert-Space'),
    @('a download starts from the beginning', 'resume', 'step', "'-C', '-', ", ''),
    @('a whole part is not known', 'resume', 'step', 'if ($readyPart) {', 'if ($false) {'),
    @('a silent source is waited for', 'stall', 'step', "'--speed-limit', '1024', '--speed-time', `"`$StallSec`",", ''),
    @('a refusal is asked again', 'sources', 'step', 'if (($curlRun.Http -ge 400) -and ($curlRun.Http -lt 500)', 'if ($false -and ($curlRun.Http -lt 500)'),
    @('the sum is not looked at', 'sources', 'step', 'if ($gotHash -eq $entry.Sha256) {', 'if ($true) {'),
    @('a page throws the good part away', 'page', 'step', 'if ($curlRun.Page -and ($curlRun.Http -ne 416)) {', 'if ($false) {'),
    @('no job: curl.exe outlives the step', 'killed', 'step', '  Initialize-Children', ''),
    @('unpacked when the program is there', 'unpack', 'step', ' -and (-not (Test-Path -LiteralPath (Join-Path $VoiceDir $Pack.Name)))', ''),
    @('unpacked straight into the place', 'cut', 'step', "`$stagingDir = Join-Path `$VoiceDir ([IO.Path]::GetFileNameWithoutExtension(`$ZipName) + '.unpack')", "`$stagingDir = `$(if (`$archive.Dir) { `$destDir } else { Join-Path `$VoiceDir 'piper' })"),
    @('the rest of the stopped unpacking stays', 'cut', 'step', "'.unpack')`r`n  Remove-Tree `$stagingDir", "'.unpack')"),
    @('the space is not looked at', 'space', 'step', '  Assert-L2VoiceSpace', ''),
    @('what is here is counted too', 'space', 'step', 'if (Test-Path -LiteralPath $wantedPath) { continue }', ''),
    @('a second run goes on', 'lock', 'step', "if (`$lockState -eq 'busy') {", 'if ($false) {'),
    @('the undo does not look at the lock', 'undo', 'undo', '[IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)', '[IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)'),
    @('the undo does not look at the lock of the helper', 'undo', 'undo', 'if ($helperHold) { throw', 'if ($false) { throw'),
    @('the undo does not look at the programs', 'undo', 'undo', 'if ($engineHold) { throw', 'if ($false) { throw'),
    @('the undo does not look at the paths of the programs', 'undo', 'undo', 'if ($own.Count -gt 0) { return', 'if ($false) { return'),
    @('the undo does not ask the files of the programs', 'undo', 'undo', 'if ($_.Exception.GetBaseException().HResult -eq 0x80070020) { return', 'if ($false) { return'),
    @('the undo does not say "may be"', 'undo', 'undo', 'if ($maybe.Count -gt 0) { return', 'if ($false) { return'),
    @('any whisper-server.exe with an unread path is taken for this one', 'undo', 'undo', '($unread -contains $_.Name)', '($_.Name -eq ''whisper-server'')'),
    @('25_voice.bat does not see the exit code', 'bat', '25_voice.bat', 'if errorlevel 1 (', 'if errorlevel 2 ('),
    @('25_voice_undo.bat does not see the exit code', 'bat', '25_voice_undo.bat', 'if errorlevel 1 (', 'if errorlevel 2 (')
  )
  foreach ($mutant in $mutants) {
    $source = if ($mutant[2] -eq 'undo') { $undoSource } elseif ($mutant[2] -like '*.bat') { $batSource[$mutant[2]] } else { $stepSource }
    $count = ([regex]::Matches($source, [regex]::Escape($mutant[3]))).Count
    # "Initialize-Children" and "Assert-L2VoiceSpace": the call with its blanks, not the definition.
    if ($count -ne 1) { Check "mutant '$($mutant[0])': its place is there once (found $count)" $false; continue }
    $spoiled = $source.Replace($mutant[3], $mutant[4])
    if ($mutant[2] -eq 'undo') { $script:UndoText = $spoiled; $spoiled = $stepSource }
    if ($mutant[2] -like '*.bat') { $script:BatText[$mutant[2]] = $spoiled; $spoiled = $stepSource }
    $failedHere = @(Invoke-Cases $spoiled $mutant[1] | Where-Object { -not $_.Ok })
    $script:UndoText = $undoSource
    $script:BatText = $batSource.Clone()
    Check "mutant '$($mutant[0])' caught by $($failedHere.Count) checks of '$($mutant[1])'" ($failedHere.Count -gt 0)
  }
  $partRule = '$_.Name -match ''\.part\d*$'''
  Check 'mutant ''the wizard looks for *.part only'': its place is there once' (([regex]::Matches($wizardSource, [regex]::Escape($partRule))).Count -eq 1)
  $failedHere = @(Get-WizardChecks $wizardSource.Replace($partRule, '$_.Name -like ''*.part''') | Where-Object { -not $_.Ok })
  Check "mutant 'the wizard looks for *.part only' caught by $($failedHere.Count) checks" ($failedHere.Count -eq 2)
} catch {
  Check "the harness ran to the end: $($_.Exception.Message) ($($_.InvocationInfo.ScriptLineNumber))" $false
} finally {
  if ($Server) { $Server.Stop() }
  foreach ($envName in $oldEnv.Keys) { [Environment]::SetEnvironmentVariable($envName, $oldEnv[$envName], 'Process') }
  for ($i = 0; $i -lt 20; $i++) { try { [IO.Directory]::Delete($TempRoot, $true); break } catch { if ($i -eq 19) { "  (could not remove $TempRoot - $($_.Exception.Message))" } else { Start-Sleep -Milliseconds 250 } } }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "VOICE STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"VOICE STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
