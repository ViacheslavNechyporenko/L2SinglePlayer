# Harness of the local AI model: step 08 (setup\08_llm.ps1 - the engine and the model), step 34 (setup\34_llm_off.ps1 - off and on) and
# the launcher of the models (llm\start_llm.bat). Real runs on copies in small temporary projects, never on this project.
#  - No internet: in every copy the pinned addresses are replaced with a small file server of this harness on 127.0.0.1 (it can break
#    a download, spoil a file, fall silent, refuse); the archives and the model are small fakes, their sizes and sums are written into
#    the copy; the harness checks that no other address is left. Port 8080 of the models is another, free port in every copy.
#  - llama-server.exe is a fake built here (Add-Type): --version to stderr as the real b11972 does, --list-devices, /health, answers;
#    it ends with 0xC0000135 when a runtime library is neither next to it nor in the fake System32. The real engine, the real models
#    and the real llm\ are never touched.
#  - Runs as the launcher does it: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy>, input closed; four at a
#    time and not more. A case may do something in the middle of a run (Events): kill the step, take the port, free a held folder.
#  - A rule is proven by a "mutant": a copy with that rule taken back. The mutant names the check that must fail on it; another failed
#    check, a copy that does not parse or a run that did not end in time do not count.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line LLM STEP TEST ALL OK (N) (exit 0) or LLM STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\LlmStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Step08Src = Join-Path $ProjectRoot 'setup\08_llm.ps1'
$Step34Src = Join-Path $ProjectRoot 'setup\34_llm_off.ps1'
$BatSrc = Join-Path $ProjectRoot 'llm\start_llm.bat'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Ascii = New-Object Text.ASCIIEncoding
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('llm_step_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) {
  "REFUSED: -TempRoot $TempRoot is a file or a folder that is not empty. Nothing was done."
  exit 1
}
if ($TempRoot.StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
  "REFUSED: -TempRoot $TempRoot is inside this project. Nothing was done."
  exit 1
}
[void][IO.Directory]::CreateDirectory($TempRoot)

function Check {
  param([string]$title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}

# ---------------------------------------------------------------- the file server and the fake engine
$FileServerCode = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
public class L2FileServer
{
	public readonly Dictionary<string, byte[]> Files = new Dictionary<string, byte[]>();
	public readonly Dictionary<string, string> Modes = new Dictionary<string, string>();
	readonly Dictionary<string, int> _asked = new Dictionary<string, int>();
	readonly List<string> _log = new List<string>();
	readonly TcpListener _listener = new TcpListener(IPAddress.Loopback, 0);
	public int Port;
	public void Start()
	{
		_listener.Start(64);
		Port = ((IPEndPoint) _listener.LocalEndpoint).Port;
		Thread t = new Thread(Loop);
		t.IsBackground = true;
		t.Start();
	}
	public void Stop() { _listener.Stop(); }
	// "key|file|first byte|milliseconds" of every request with this key.
	public string[] Asked(string key) { lock (_log) { return _log.FindAll(delegate(string s) { return s.StartsWith(key + "|"); }).ToArray(); } }
	public void Forget(string key) { lock (_log) { _log.RemoveAll(delegate(string s) { return s.StartsWith(key + "|"); }); foreach (string k in new List<string>(_asked.Keys)) if (k.StartsWith(key + "/")) _asked.Remove(k); } }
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
		string[] path = lines[0].Split(' ')[1].Trim('/').Split('/');
		string key = path[0], name = path[path.Length - 1];
		int from = 0;
		foreach (string l in lines) { if (l.ToLowerInvariant().StartsWith("range: bytes=")) from = int.Parse(l.Substring(13).Split('-')[0]); }
		string mode = "", full = key + "/" + name;
		int nth;
		byte[] data = null;
		lock (_log)
		{
			_log.Add(key + "|" + name + "|" + from + "|" + Environment.TickCount);
			_asked.TryGetValue(full, out nth);
			_asked[full] = nth + 1;
			Modes.TryGetValue(full, out mode);
			if (!Files.TryGetValue(full, out data)) Files.TryGetValue(name, out data);
		}
		if (mode == null) mode = "";
		if ((data == null) || (mode == "none") || ((mode == "die") && (nth > 0))) { Send(s, "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return; }
		if ((mode == "bad") || ((mode == "badonce") && (nth == 0))) { data = (byte[]) data.Clone(); data[data.Length / 2] ^= 0x55; }
		if (mode == "long") { byte[] more = new byte[data.Length + 5000]; data.CopyTo(more, 0); data = more; }
		if ((mode == "norange") || (mode == "norange_half") || ((mode == "norange_pieces") && (nth == 0))) from = 0;
		int left = Math.Max(0, data.Length - from);
		int send = left;
		if (mode == "norange_half") send = left / 2;
		if ((mode == "pieces") || (mode == "norange_pieces")) send = Math.Min(left, data.Length / 4 + 1);
		if (((mode == "die") || (mode == "silent")) && (nth == 0)) send = left / 2;
		Send(s, (from > 0 ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + (data.Length - 1) + "/" + data.Length + "\r\n" : "HTTP/1.1 200 OK\r\n") + "Content-Length: " + left + "\r\nConnection: close\r\n\r\n");
		s.Write(data, from, send);
		s.Flush();
		if ((mode == "silent") && (nth == 0)) Thread.Sleep(20000);
	}
	static void Send(NetworkStream s, string text) { byte[] t = Encoding.ASCII.GetBytes(text); s.Write(t, 0, t.Length); s.Flush(); }
}
'@
$FakeEngineCode = @'
using System;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
static class FakeLlama
{
	static string Env(string name) { return Environment.GetEnvironmentVariable(name) ?? ""; }
	static bool Has(string file) { return File.Exists(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, file)); }
	static int Main(string[] a)
	{
		foreach (string dll in new string[] { "vcruntime140.dll", "vcruntime140_1.dll", "msvcp140.dll" }) if (!Has(dll) && !File.Exists(Path.Combine(Env("FAKE_SYSTEM"), dll))) return -1073741515;
		string mode = Env("FAKE_MODE");
		if (a[0] == "--version")
		{
			Console.Error.WriteLine("version: 0.8.0-dev (build " + (mode == "oldbuild" ? "11000" : "11972") + ", commit cf24317be)");
			Console.Error.WriteLine("built with Clang 20.1.8 for Windows x86_64");
			return 0;
		}
		if (a[0] == "--list-devices")
		{
			Console.WriteLine("Available devices:");
			if ((mode != "nodevice") && Has("ggml-cuda.dll")) Console.WriteLine("  CUDA0: NVIDIA Fake (16310 MiB, 15172 MiB free)");
			if ((mode != "nodevice") && Has("ggml-vulkan.dll")) Console.WriteLine("  Vulkan0: AMD Fake (8176 MiB, 8000 MiB free)");
			return 0;
		}
		Record("start " + System.Diagnostics.Process.GetCurrentProcess().Id + " " + string.Join(" ", a));
		Console.Error.WriteLine("main: loading model");
		if (mode == "exit") { Console.Error.WriteLine("llama_model_load: error loading model: fake reason"); Console.Error.WriteLine("main: bye"); return 1; }
		TcpListener listener = new TcpListener(IPAddress.Loopback, int.Parse(a[Array.IndexOf(a, "--port") + 1]));
		listener.Start();
		while (true)
		{
			TcpClient c = listener.AcceptTcpClient();
			Thread t = new Thread(delegate() { try { Serve(c, mode); } catch { } finally { c.Close(); } });
			t.IsBackground = true;
			t.Start();
		}
	}
	static void Record(string line) { lock (typeof(FakeLlama)) File.AppendAllText(Env("FAKE_RECORD"), line + "\r\n"); }
	static void Serve(TcpClient c, string mode)
	{
		NetworkStream s = c.GetStream();
		StringBuilder head = new StringBuilder();
		int b;
		while ((b = s.ReadByte()) >= 0) { head.Append((char) b); if (head.ToString().EndsWith("\r\n\r\n")) break; }
		if (head.ToString().StartsWith("GET /health"))
		{
			if (mode == "notready") Reply(s, "503 Service Unavailable", "{\"error\":{\"message\":\"Loading model\"}}"); else Reply(s, "200 OK", "{\"status\":\"ok\"}");
			return;
		}
		foreach (string l in head.ToString().Split('\n')) if (l.ToLowerInvariant().StartsWith("expect: 100")) { byte[] go = Encoding.ASCII.GetBytes("HTTP/1.1 100 Continue\r\n\r\n"); s.Write(go, 0, go.Length); }
		int size = 0;
		foreach (string l in head.ToString().Split('\n')) if (l.ToLowerInvariant().StartsWith("content-length:")) size = int.Parse(l.Substring(15).Trim());
		byte[] body = new byte[size];
		for (int got = 0; got < size;) got += s.Read(body, got, size - got);
		Record("ask");
		if (mode == "mute") { Thread.Sleep(60000); return; }
		if (mode == "fall") { Console.Error.WriteLine("ggml: fatal error: the fake card is lost"); Environment.Exit(7); }
		Reply(s, "200 OK", "{\"choices\":[{\"message\":{\"content\":\"fake answer\"}}],\"timings\":{\"prompt_per_second\":100.0,\"predicted_per_second\":50.0,\"predicted_n\":12}}");
	}
	static void Reply(NetworkStream s, string status, string json)
	{
		byte[] j = Encoding.UTF8.GetBytes(json);
		byte[] h = Encoding.ASCII.GetBytes("HTTP/1.1 " + status + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + j.Length + "\r\nConnection: close\r\n\r\n");
		s.Write(h, 0, h.Length);
		s.Write(j, 0, j.Length);
		s.Flush();
	}
}
'@

# ---------------------------------------------------------------- the pinned facts (a copy of the contract, not read from the step)
$Pinned = @(
  @{ Name = 'llama-b11972-bin-win-cuda-12.4-x64.zip'; Size = '279764740'; Sha = '2c8b6e789650f836291e7b1732dc6c11f6b3a1cf86440fc19d14caa2f55237bd' },
  @{ Name = 'cudart-llama-bin-win-cuda-12.4-x64.zip'; Size = '391443627'; Sha = '8c79a9b226de4b3cacfd1f83d24f962d0773be79f1e7b75c6af4ded7e32ae1d6' },
  @{ Name = 'llama-b11972-bin-win-vulkan-x64.zip'; Size = '37347306'; Sha = '5f3fa9b3ec948e6cb1af3c8f1063fa39c79f58bb5dc9bb9dfb2db890d098508d' },
  @{ Name = 'llama-b11972-bin-win-cpu-x64.zip'; Size = '24409699'; Sha = '3ae2300ba3abbd7dc3ed1555a2688338451767737b1a66cd211becb4531244d2' },
  @{ Name = 'Qwen3-4B-Q4_K_M.gguf'; Size = '2497280256'; Sha = '7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5' }
)
$CudaZip = $Pinned[0].Name
$CudartZip = $Pinned[1].Name
$VulkanZip = $Pinned[2].Name
$CpuZip = $Pinned[3].Name
$ModelName = $Pinned[4].Name
$Runtime = @('vcruntime140.dll', 'vcruntime140_1.dll', 'msvcp140.dll')

function Get-Sha([byte[]]$data) {
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { return ([BitConverter]::ToString($hasher.ComputeHash($data)) -replace '-', '').ToLowerInvariant() } finally { $hasher.Dispose() }
}
# A file another process writes now: it is never kept from writing.
function Get-LiveText([string]$path) {
  if (-not [IO.File]::Exists($path)) { return '' }
  try { $reader = New-Object IO.StreamReader((New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)))) } catch { return '' }
  try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
}
# The length by the open file: the folder shows the old one while somebody writes. No file - 0.
function Get-LiveLength([string]$path) {
  if (-not [IO.File]::Exists($path)) { return [long]0 }
  try { $stream = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)) } catch { return [long]0 }
  try { return $stream.Length } finally { $stream.Dispose() }
}
function Get-FileText([string]$path) { if ([IO.File]::Exists($path)) { return [IO.File]::ReadAllText($path) } else { return '' } }
$Random = New-Object Random 8
function New-Noise([int]$size) { $noise = New-Object byte[] $size; $Random.NextBytes($noise); return ,$noise }
# A zip of the fakes: name -> bytes.
function New-FakeZip([Collections.Specialized.OrderedDictionary]$entries) {
  $memory = New-Object IO.MemoryStream
  $zip = New-Object IO.Compression.ZipArchive($memory, [IO.Compression.ZipArchiveMode]::Create, $true)
  foreach ($entryName in $entries.Keys) {
    $stream = $zip.CreateEntry($entryName).Open()
    $entryBytes = [byte[]]$entries[$entryName]
    $stream.Write($entryBytes, 0, $entryBytes.Length)
    $stream.Dispose()
  }
  $zip.Dispose()
  return ,$memory.ToArray()
}

# Exactly one place of the text replaced; otherwise the harness is out of date.
function Edit-Text([string]$text, [string]$old, [string]$new) {
  $count = ([regex]::Matches($text, [regex]::Escape($old))).Count
  if ($count -ne 1) { throw "the harness looks for one place in the file and found ${count}: $old" }
  return $text.Replace($old, $new)
}

# ---------------------------------------------------------------- cases of step 08
# " ", three Cyrillic letters, a Chinese and a Thai one, " [x]".
$OddName = ' ' + [regex]::Unescape('\u0436\u0444\u044b\u4e2d\u0e01') + ' [x]'
# A port nobody listens on, another one every time, below the range Windows gives to outgoing connections.
$script:NextPort = 21000 + ($PID % 9000)
function Get-FreePort {
  $taken = @([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | ForEach-Object { $_.Port })
  do { $script:NextPort++ } while (($taken -contains $script:NextPort) -or ($script:NextPort -eq 8080))
  return $script:NextPort
}

function Note($c, [string]$title, [bool]$ok) { $c.Found.Add([pscustomobject]@{ Title = "$($c.Key): $title"; Ok = $ok }) }
function Test-FileIs([string]$path, [byte[]]$want) { return ([IO.File]::Exists($path) -and ((Get-Sha ([IO.File]::ReadAllBytes($path))) -eq (Get-Sha $want))) }
function Set-FileBytes([string]$path, [byte[]]$data) { [void][IO.Directory]::CreateDirectory((Split-Path -Parent $path)); [IO.File]::WriteAllBytes($path, $data) }
function Get-Part([byte[]]$data, [int]$count) { $piece = New-Object byte[] $count; [Array]::Copy($data, $piece, $count); return ,$piece }
# The good end: code 0, the exact last line, engine and model in place, nothing left of the downloads.
function Note-Done($c, $r) {
  Note $c "$($r.Tag)code 0, the last line of the log is SETUP 08 FINISHED (code $($r.Code), '$($r.End)')" (($r.Code -eq 0) -and ($r.End -ceq 'SETUP 08 FINISHED'))
  $rest = @(Get-ChildItem -LiteralPath $c.Dir -Recurse -File | Where-Object { ($_.Name -match '\.(part|zip)$') -and ($c.Mine -notcontains $_.Name) } | ForEach-Object { $_.Name })
  Note $c "$($r.Tag)the engine and the model are in place, no .part and no archive left ($($rest -join ', '))" ([IO.File]::Exists("$($c.Dir)\llm\bin\llama-server.exe") -and [IO.File]::Exists($c.Model) -and ($rest.Count -eq 0) -and (-not [IO.Directory]::Exists("$($c.Dir)\backup\llm\engine.unpack")))
  Note $c "$($r.Tag)the test server is stopped" ($r.LeftServers -eq 0)
}
function Note-Failed($c, $r, [string]$like) { Note $c "$($r.Tag)code 1, the last line is FAILED with the reason (code $($r.Code), '$($r.End)')" (($r.Code -eq 1) -and ($r.End -clike "SETUP 08 FAILED: $like")) }
# The fake servers of a run that still run - they are stopped here (only processes of this harness); their number.
function Stop-LeftServers($starts) {
  $leftCount = 0
  foreach ($line in $starts) {
    $left = Get-Process -Id ([int]$line.Split(' ')[1]) -ErrorAction SilentlyContinue
    if ($left -and ($left.ProcessName -eq 'llama-server') -and ("$($left.Path)" -like "*\$(Split-Path -Leaf $TempRoot)\*")) { $leftCount++; $left.Kill(); [void]$left.WaitForExit(5000) }
  }
  return $leftCount
}
# An engine that is there already: the case is about something else.
function Add-Engine($c) { Set-FileBytes "$($c.Dir)\llm\bin\llama-server.exe" $FakeExe }
# A program listens on the port of the models from now on.
function Open-ModelsPort($c) { $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, $c.Port); $listener.Start(); $c.Held.Add($listener); $c.Since = [Diagnostics.Stopwatch]::StartNew() }
# Kills the step alone and looks whether the processes $ids that it started end with it; those that stay are stopped here.
function Stop-StepAlone($c, $job, [int[]]$ids, [string]$title) {
  $job.Proc.Kill()
  $clock = [Diagnostics.Stopwatch]::StartNew()
  do {
    Start-Sleep -Milliseconds 100
    $alive = @($ids | ForEach-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue })
  } while (($alive.Count -gt 0) -and ($clock.Elapsed.TotalSeconds -lt 3))
  Note $c "$title ($($ids.Count) started, $($alive.Count) left)" (($ids.Count -ge 1) -and ($alive.Count -eq 0))
  foreach ($one in $alive) { try { $one.Kill() } catch { } }
}
function Get-Asked($r, [string]$name) { return ,@($r.Asked | Where-Object { $_ -like "*|$name|*" } | ForEach-Object { [int]$_.Split('|')[2] }) }

# Key, Build ('' - no parameter), Mode of the fake engine, Net (file -> what the server does), System (runtime libraries of the fake
# System32), Jdk, Folder (added to the name of the project folder), Cards (what the copy gets instead of the question to Windows),
# Edits (old, new of the copy), Prep before a run, Events (When, Do) in turn during the run, Look after it; More - the next runs in the
# same project, each with its own Mode, Net, Prep, Events, Look.
$Cases = @(
  @{ Key = 'cuda'; Build = 'cuda'; Cards = '@(Get-VideoCards)'
    Prep = { param($c) Set-FileBytes "$($c.Dir)\llm\start_llm.bat" ($Ascii.GetBytes('rem mine')) }
    Look = { param($c, $r)
      Note-Done $c $r
      $marks = @('== 1. Video card ==', '== 2. Engine ==', 'Downloading cudart-', '== 3. Model ==', '== 4. Test ==')
      $places = @($marks | ForEach-Object { $mark = $_; [array]::IndexOf($r.Screen, (@($r.Screen | Where-Object { $_.StartsWith($mark, [StringComparison]::Ordinal) }) | Select-Object -First 1)) })
      Note $c "the phases of the launcher at the start of a line, in order ($($places -join ' '))" (($places[0] -ge 0) -and ($places[1] -gt $places[0]) -and ($places[2] -gt $places[1]) -and ($places[3] -gt $places[2]) -and ($places[4] -gt $places[3]))
      Note $c 'the headers are whole lines' ((@($marks | Where-Object { $_ -like '==*' } | Where-Object { $r.Screen -ccontains $_ })).Count -eq 4)
      Note $c 'both archives and the model asked once, from the first byte' (((Get-Asked $r $CudaZip) -join ',') -eq '0' -and ((Get-Asked $r $CudartZip) -join ',') -eq '0' -and ((Get-Asked $r $ModelName) -join ',') -eq '0' -and ($r.Asked.Count -eq 3))
      Note $c 'both archives are unpacked into llm\bin' ([IO.File]::Exists("$($c.Dir)\llm\bin\ggml-cuda.dll") -and [IO.File]::Exists("$($c.Dir)\llm\bin\cublas64_12.dll"))
      Note $c 'the model is the pinned one' (Test-FileIs $c.Model $FakeModel)
      Note $c 'llm\VERSION.txt byte for byte as in the repository' (Test-FileIs "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes("llama.cpp b11972 (CUDA 12)`r`n")))
      Note $c 'the runtime of System32 is not copied' (-not [IO.File]::Exists("$($c.Dir)\llm\bin\msvcp140.dll"))
      Note $c 'llm\start_llm.bat of the player is not touched' (Test-FileIs "$($c.Dir)\llm\start_llm.bat" ($Ascii.GetBytes('rem mine')))
      $testPort = if ("$($r.Starts)" -match ' --port (\d+) ') { [int]$Matches[1] } else { 0 }
      Note $c "the test server gets the settings of run_4b.bat ($($r.Starts -join ' | '))" (($r.Starts.Count -eq 1) -and $r.Starts[0].EndsWith("-m $($c.Model) --host 127.0.0.1 --port $testPort -c 8192 -np 2 --kv-unified -fa on -ctk q8_0 -ctv q8_0 -ngl 99 --jinja -t 2"))
      Note $c "the test server listens on a port of its own ($testPort, of the models - $($c.Port))" (($testPort -gt 0) -and (@($c.Port, 8080, 8081) -notcontains $testPort))
      Note $c "three questions ($($r.Asks))" ($r.Asks -eq 3)
      Note $c 'no llm\threads_4b.txt for a card' (-not [IO.File]::Exists("$($c.Dir)\llm\threads_4b.txt"))
      Note $c 'the device is in the log, no WARNING' ($r.Log.Contains('the engine sees CUDA0:') -and (-not $r.Log.Contains('WARNING')))
    }
    More = @(@{ Look = { param($c, $r)
          Note-Done $c $r
          Note $c 'second run: nothing is downloaded' ($r.Asked.Count -eq 0)
          Note $c 'second run: the engine is kept, no folder put aside' ($r.Log.Contains('answers - kept') -and (@(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm" -Force)).Count -eq 0)
        } }) },
  @{ Key = 'vulkan'; Build = 'vulkan'
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c "only the vulkan archive and the model asked ($($r.Asked.Count))" (((Get-Asked $r $VulkanZip).Count -eq 1) -and ($r.Asked.Count -eq 2))
      Note $c 'llm\VERSION.txt names Vulkan' (Test-FileIs "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes("llama.cpp b11972 (Vulkan)`r`n")))
      Note $c 'no llm\start_llm.bat - the one-model line is written' ((Get-FileText "$($c.Dir)\llm\start_llm.bat") -match '(?s)\A@echo off\r\n.*bin\\llama-server\.exe.*\r\npause\r\n\z')
    } },
  @{ Key = 'cpu'; Build = 'cpu'
    Look = { param($c, $r)
      Note-Done $c $r
      $threads = [math]::Max(2, [math]::Floor([Environment]::ProcessorCount / 2))
      Note $c 'llm\VERSION.txt names CPU' (Test-FileIs "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes("llama.cpp b11972 (CPU)`r`n")))
      Note $c "llm\threads_4b.txt is written: $threads, no BOM" (Test-FileIs "$($c.Dir)\llm\threads_4b.txt" ($Ascii.GetBytes("$threads`r`n")))
      Note $c 'what the test server wrote is in setup\logs\08_llm_server.log' ((Get-FileText "$($c.Dir)\setup\logs\08_llm_server.log").Contains('main: loading model'))
      Note $c "the test server gets -t $threads, one question ($($r.Asks))" (($r.Starts.Count -eq 1) -and $r.Starts[0].EndsWith(" -t $threads") -and ($r.Asks -eq 1))
    } },
  @{ Key = 'cpu_threads'; Build = 'cpu'
    Prep = { param($c)
      Set-FileBytes "$($c.Dir)\llm\threads_4b.txt" ($Ascii.GetBytes("3`r`n"))
      Set-FileBytes "$($c.Dir)\llm\slots_4b.txt" ($Ascii.GetBytes("1`r`n"))
    }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'llm\threads_4b.txt of the player is not touched' (Test-FileIs "$($c.Dir)\llm\threads_4b.txt" ($Ascii.GetBytes("3`r`n")))
      Note $c 'the test uses the threads and the slots of the player' (($r.Starts.Count -eq 1) -and $r.Starts[0].EndsWith(' -t 3') -and $r.Starts[0].Contains(' -np 1 -fa'))
    } },
  @{ Key = 'auto_nvidia'; Build = ''
    Cards = '@([pscustomobject]@{ Name = ''Small''; Id = ''PCI\VEN_8086&DEV_A780''; Memory = [long]1073741824 }, [pscustomobject]@{ Name = ''Big''; Id = ''PCI\ven_10de&dev_2d04''; Memory = [long]4294967296 })'
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'an NVIDIA card of 4 GB without -Build: the cuda build' ([IO.File]::Exists("$($c.Dir)\llm\bin\ggml-cuda.dll") -and $r.Log.Contains('Build of llama.cpp: cuda (by the video card)'))
    } },
  @{ Key = 'auto_silent'; Build = 'auto'
    Cards = '$(throw ''no answer'')'
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'Windows does not tell the cards: the cpu build' ((Get-Asked $r $CpuZip).Count -eq 1)
    } },
  @{ Key = 'pieces'; Build = 'cpu'; Net = @{ $CpuZip = 'pieces'; $ModelName = 'pieces' }
    Look = { param($c, $r)
      Note-Done $c $r
      $starts = Get-Asked $r $ModelName
      Note $c "a connection that breaks again and again: goes on while the file grows ($($starts -join ', '))" (($starts.Count -ge 4) -and ($starts[1] -gt 0) -and ($starts[2] -gt $starts[1]) -and ($starts[3] -gt $starts[2]) -and ((Get-Asked $r $CpuZip).Count -ge 4))
      Note $c 'the model came whole' (Test-FileIs $c.Model $FakeModel)
    } },
  @{ Key = 'broken'; Build = 'cpu'; Net = @{ $ModelName = 'die' }
    Look = { param($c, $r)
      Note-Failed $c $r 'cannot download Qwen3-4B-Q4_K_M.gguf: *Check the internet connection and run this step again - it goes on from *'
      Note $c 'the part stays, no file under the real name' ([IO.File]::Exists("$($c.Model).part") -and (-not [IO.File]::Exists($c.Model)))
      Note $c "three tries without growth, not more ($((Get-Asked $r $ModelName).Count) requests)" ((Get-Asked $r $ModelName).Count -eq 4)
    }
    More = @(@{ Net = @{}
        Look = { param($c, $r)
          Note-Done $c $r
          Note $c "the next run goes on from the same place ($((Get-Asked $r $ModelName) -join ', '))" (((Get-Asked $r $ModelName) -join ',') -eq "$([int][math]::Floor($FakeModel.Length / 2))")
          Note $c 'the next run does not download the engine again; the model is whole' (((Get-Asked $r $CpuZip).Count -eq 0) -and (Test-FileIs $c.Model $FakeModel))
        } }) },
  @{ Key = 'engine_broken'; Build = 'cpu'; Net = @{ $CpuZip = 'none' }
    Look = { param($c, $r)
      Note-Failed $c $r 'cannot download llama-b11972-bin-win-cpu-x64.zip: *404*'
      Note $c 'no llm\bin, the model not asked' ((-not [IO.Directory]::Exists("$($c.Dir)\llm\bin")) -and ((Get-Asked $r $ModelName).Count -eq 0))
    } },
  @{ Key = 'silent'; Build = 'cpu'; Net = @{ $ModelName = 'silent' }
    Look = { param($c, $r)
      Note-Done $c $r
      $times = @($r.Asked | Where-Object { $_ -like "*|$ModelName|*" } | ForEach-Object { [long]$_.Split('|')[3] })
      $gap = if ($times.Count -eq 2) { ($times[1] - $times[0]) / 1000 } else { -1 }
      Note $c "a server that falls silent: the connection is dropped after 3 s and made again ($((Get-Asked $r $ModelName) -join ', '), $gap s between)" (($gap -gt 0) -and ($gap -lt 12) -and ((Get-Asked $r $ModelName)[1] -gt 0))
    } },
  @{ Key = 'norange'; Build = 'cpu'; Net = @{ $ModelName = 'norange' }
    Prep = { param($c) Set-FileBytes "$($c.Model).part" (Get-Part $FakeModel 5000) }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a server that cannot go on from the middle: from the beginning, the file is whole' (Test-FileIs $c.Model $FakeModel)
    } },
  @{ Key = 'norange_pieces'; Build = 'cpu'; Net = @{ $ModelName = 'norange_pieces' }
    Prep = { param($c) Add-Engine $c; Set-FileBytes "$($c.Model).part" (Get-Part $FakeModel 200000) }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c "the part is thrown away: the growth is counted from the beginning again ($((Get-Asked $r $ModelName) -join ', '))" ((Test-FileIs $c.Model $FakeModel) -and ((Get-Asked $r $ModelName).Count -ge 5))
    } },
  @{ Key = 'norange_half'; Build = 'cpu'; Net = @{ $ModelName = 'norange_half' }
    Prep = { param($c) Add-Engine $c }
    Look = { param($c, $r)
      Note-Failed $c $r 'cannot download Qwen3-4B-Q4_K_M.gguf: *'
      Note $c "a server that breaks off and cannot go on from the middle does not keep the step for ever ($((Get-Asked $r $ModelName).Count) requests)" ((Get-Asked $r $ModelName).Count -eq 6)
    } },
  @{ Key = 'other_file'; Build = 'cpu'; Net = @{ $ModelName = 'long' }
    Look = { param($c, $r)
      Note-Failed $c $r 'cannot download Qwen3-4B-Q4_K_M.gguf: the server gives another file*'
      Note $c "a longer file: three tries, nothing under the real name ($((Get-Asked $r $ModelName).Count))" (((Get-Asked $r $ModelName).Count -eq 3) -and (-not [IO.File]::Exists($c.Model)))
    } },
  @{ Key = 'sum_once'; Build = 'cpu'; Net = @{ $CpuZip = 'badonce'; $ModelName = 'badonce' }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a wrong sum: one more download from the first byte, with a WARNING' ((((Get-Asked $r $ModelName) -join ',') -eq '0,0') -and (((Get-Asked $r $CpuZip) -join ',') -eq '0,0') -and ((Test-FileIs $c.Model $FakeModel)) -and ([regex]::Matches($r.Log, 'WARNING: the downloaded ').Count -eq 2))
    } },
  @{ Key = 'sum_model'; Build = 'cpu'; Net = @{ $ModelName = 'bad' }
    Look = { param($c, $r)
      Note-Failed $c $r 'the downloaded Qwen3-4B-Q4_K_M.gguf is not the pinned file twice in a row*'
      Note $c "two downloads, neither a file nor a part stays ($((Get-Asked $r $ModelName).Count))" (((Get-Asked $r $ModelName).Count -eq 2) -and (-not [IO.File]::Exists($c.Model)) -and (-not [IO.File]::Exists("$($c.Model).part")))
    } },
  @{ Key = 'sum_engine'; Build = 'cpu'; Net = @{ $CpuZip = 'bad' }
    Look = { param($c, $r)
      Note-Failed $c $r 'the downloaded llama-b11972-bin-win-cpu-x64.zip is not the pinned file twice in a row*'
      Note $c 'nothing is unpacked' ((-not [IO.Directory]::Exists("$($c.Dir)\llm\bin")) -and (@(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm")).Count -eq 0)
    } },
  @{ Key = 'old_part'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model (Get-Part $FakeModel 7000) }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c "a part of the old step under the real name: goes on from it ($((Get-Asked $r $ModelName) -join ', '))" ((((Get-Asked $r $ModelName) -join ',') -eq '7000') -and (Test-FileIs $c.Model $FakeModel))
    } },
  @{ Key = 'old_and_part'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model (Get-Part $FakeModel 7000); Set-FileBytes "$($c.Model).part" (Get-Part $FakeModel 9000) }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the longer of the two parts goes on' (((Get-Asked $r $ModelName) -join ',') -eq '9000')
    } },
  @{ Key = 'whole_part'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes "$($c.Model).part" $FakeModel }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a whole .part is only checked, not downloaded' (((Get-Asked $r $ModelName).Count -eq 0) -and (Test-FileIs $c.Model $FakeModel))
    } },
  @{ Key = 'long_part'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes "$($c.Model).part" (New-Object byte[] ($FakeModel.Length + 10)) }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a .part longer than the file: from the beginning' (((Get-Asked $r $ModelName) -join ',') -eq '0')
    } },
  @{ Key = 'spoiled_model'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; $data = [byte[]]$FakeModel.Clone(); $data[200000] = $data[200000] -bxor 1; Set-FileBytes $c.Model $data }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the right size, a wrong sum: downloaded again' ((((Get-Asked $r $ModelName) -join ',') -eq '0') -and (Test-FileIs $c.Model $FakeModel))
    } },
  @{ Key = 'spoiled_long'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model ([byte[]]($FakeModel + (New-Noise 5000))) }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the beginning of the pinned model, longer than the whole: downloaded again' ((((Get-Asked $r $ModelName) -join ',') -eq '0') -and (Test-FileIs $c.Model $FakeModel) -and $r.Log.Contains('is spoiled (longer than the whole model)'))
    } },
  @{ Key = 'own_long'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $OwnLong }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a longer GGUF of the player is kept, with a NOTE' ((Test-FileIs $c.Model $OwnLong) -and ($r.Asked.Count -eq 0) -and $r.Log.Contains('a model of your own'))
    } },
  @{ Key = 'own_small'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $OwnSmall }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a shorter GGUF of the player is kept, with a NOTE' ((Test-FileIs $c.Model $OwnSmall) -and ($r.Asked.Count -eq 0) -and $r.Log.Contains('a model of your own'))
    } },
  @{ Key = 'own_same'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $OwnSame }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a GGUF of the player with the size of the pinned one is kept, with a NOTE' ((Test-FileIs $c.Model $OwnSame) -and ($r.Asked.Count -eq 0) -and $r.Log.Contains('a model of your own'))
    } },
  @{ Key = 'not_a_model'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model (New-Object byte[] ($FakeModel.Length + 10)) }
    Look = { param($c, $r)
      Note-Failed $c $r '*no GGUF header*'
      Note $c 'the file is not touched, nothing is downloaded' (((New-Object IO.FileInfo($c.Model)).Length -eq ($FakeModel.Length + 10)) -and ($r.Asked.Count -eq 0))
    } },
  @{ Key = 'not_small'; Build = 'cpu'
    Prep = { param($c) Set-FileBytes $c.Model ($Ascii.GetBytes('my notes')) }
    Look = { param($c, $r)
      Note-Failed $c $r '*no GGUF header*'
      Note $c 'a short file that is no model is not touched, nothing is downloaded' (((Get-FileText $c.Model) -ceq 'my notes') -and ($r.Asked.Count -eq 0))
    } },
  @{ Key = 'no_space'; Build = 'cpu'
    Edits = @(, @('$ReserveBytes  = 524288000 ', '$ReserveBytes  = 900000000000000000 '))
    Look = { param($c, $r)
      Note-Failed $c $r 'not enough space on the disk *: needed 8583* MB, free * MB*'
      Note $c 'not one byte is downloaded' ($r.Asked.Count -eq 0)
    } },
  @{ Key = 'clean_windows'; Build = 'cpu'; System = @()
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'no runtime in System32: three libraries from the JDK next to the engine' ((@($Runtime | Where-Object { (Get-FileText "$($c.Dir)\llm\bin\$_") -eq "jdk $_" })).Count -eq 3)
    } },
  @{ Key = 'half_windows'; Build = 'cpu'; System = @('vcruntime140.dll', 'msvcp140.dll')
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'one is missing: only that one is copied' ([IO.File]::Exists("$($c.Dir)\llm\bin\vcruntime140_1.dll") -and (-not [IO.File]::Exists("$($c.Dir)\llm\bin\vcruntime140.dll")) -and (-not [IO.File]::Exists("$($c.Dir)\llm\bin\msvcp140.dll")))
    } },
  @{ Key = 'no_runtime'; Build = 'cpu'; System = @(); Jdk = $false
    Look = { param($c, $r)
      Note-Failed $c $r 'this Windows has no vcruntime140.dll *step 01*https://aka.ms/vs/17/release/vc_redist.x64.exe*'
      Note $c 'nothing is downloaded' ($r.Asked.Count -eq 0)
    } },
  @{ Key = 'kept_no_runtime'; Build = 'cpu'; System = @()
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'an engine that ends with 0xC0000135 gets the libraries and stays' (($r.Asked.Count -eq 0) -and ((Get-FileText "$($c.Dir)\llm\bin\msvcp140.dll") -eq 'jdk msvcp140.dll'))
    } },
  @{ Key = 'kept_old'; Build = 'cuda'; Mode = 'oldbuild'
    Prep = { param($c) Add-Engine $c; Set-FileBytes "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes('mine')); Set-FileBytes $c.Model $FakeModel }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'another version that answers is kept, VERSION.txt too, a NOTE about the other build' (($r.Asked.Count -eq 0) -and (Test-FileIs "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes('mine'))) -and $r.Log.Contains('NOTE: it is the cpu build, not cuda'))
    } },
  @{ Key = 'kept_vulkan'; Build = 'vulkan'
    Prep = { param($c)
      Add-Engine $c
      Set-FileBytes "$($c.Dir)\llm\bin\ggml-vulkan.dll" ($Ascii.GetBytes('x'))
      Set-FileBytes "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes("llama.cpp b11972 (CUDA 12)`r`n"))
      Set-FileBytes $c.Model (Get-Part $FakeModel 200000)
    }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the pinned version is here: llm\VERSION.txt gets the name of what is in llm\bin' (Test-FileIs "$($c.Dir)\llm\VERSION.txt" ($Ascii.GetBytes("llama.cpp b11972 (Vulkan)`r`n")))
      Note $c "a part longer than the compared beginning goes on ($((Get-Asked $r $ModelName) -join ', '))" ((((Get-Asked $r $ModelName) -join ',') -eq '200000') -and (Test-FileIs $c.Model $FakeModel))
    } },
  @{ Key = 'broken_bin'; Build = 'cpu'
    Prep = { param($c) Set-FileBytes "$($c.Dir)\llm\bin\llama-server.exe" ($Ascii.GetBytes('not a program')) }
    Look = { param($c, $r)
      Note-Done $c $r
      $aside = @(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm" -Directory -Filter 'broken_*')
      Note $c 'an engine that does not start is renamed aside, a new one is installed' (($aside.Count -eq 1) -and ((Get-FileText "$($aside[0].FullName)\llama-server.exe") -eq 'not a program'))
    } },
  @{ Key = 'bin_no_exe'; Build = 'cpu'
    Prep = { param($c) Set-FileBytes "$($c.Dir)\llm\bin\ggml.dll" ($Ascii.GetBytes('left')) }
    Look = { param($c, $r)
      Note-Done $c $r
      $aside = @(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm" -Directory -Filter 'broken_*')
      Note $c 'a folder bin without the exe is renamed aside' (($aside.Count -eq 1) -and ((Get-FileText "$($aside[0].FullName)\ggml.dll") -eq 'left') -and (-not [IO.File]::Exists("$($c.Dir)\llm\bin\ggml.dll")))
    } },
  @{ Key = 'left_behind'; Build = 'cpu'
    Prep = { param($c)
      [void][IO.Directory]::CreateDirectory("$($c.Dir)\llm\bin")
      Set-FileBytes "$($c.Dir)\backup\llm\$CpuZip" $FakeZips[$CpuZip]
      Set-FileBytes "$($c.Dir)\backup\llm\engine.unpack\rubbish.txt" ($Ascii.GetBytes('x'))
    }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a stopped run: the whole archive is used, the half-unpacked folder is not; an empty bin is no broken_ folder' (((Get-Asked $r $CpuZip).Count -eq 0) -and (-not [IO.File]::Exists("$($c.Dir)\llm\bin\rubbish.txt")) -and (@(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm")).Count -eq 0)
    } },
  @{ Key = 'leftovers'; Build = 'cpu'
    Prep = { param($c)
      $c.Mine = @('my.zip', 'llama-b11900-bin-win-cpu-x64.zip', 'llama-b11900-bin-win-cpu-x64.zip.part')
      foreach ($name in $c.Mine + @("$CudaZip.part", $CudartZip, "$VulkanZip.part")) { Set-FileBytes "$($c.Dir)\backup\llm\$name" ($Ascii.GetBytes('left')) }
      Set-FileBytes $c.Model (New-Object byte[] 0)
    }
    Look = { param($c, $r)
      Note-Done $c $r
      $names = @(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm" | ForEach-Object { $_.Name })
      Note $c 'archives and parts of the other builds are deleted' ((@($names | Where-Object { $c.Mine -notcontains $_ })).Count -eq 0)
      Note $c "other files of backup\llm stay ($($names -join ', '))" ((@($c.Mine | Where-Object { $names -contains $_ })).Count -eq 3)
      Note $c 'an empty file under the name of the model: downloaded from the beginning' ((((Get-Asked $r $ModelName) -join ',') -eq '0') -and (Test-FileIs $c.Model $FakeModel))
    } },
  @{ Key = 'held_bin'; Build = 'cpu'
    Prep = { param($c)
      $exe = "$($c.Dir)\llm\bin\llama-server.exe"
      Set-FileBytes $exe ($Ascii.GetBytes('not a program'))
      $c.Held.Add((New-Object IO.FileStream($exe, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)))
    }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText $c.LogFile).Contains('llm\bin is held for a moment') }; Do = { param($c, $job) Start-Sleep -Milliseconds 300; Close-Held $c } })
    Look = { param($c, $r)
      Note-Done $c $r
      $aside = @(Get-ChildItem -LiteralPath "$($c.Dir)\backup\llm" -Directory -Filter 'broken_*')
      Note $c 'a folder held for a moment is renamed at one of the next tries' (($aside.Count -eq 1) -and $r.Log.Contains('trying again for at most 15 s'))
    } },
  @{ Key = 'held_ever'; Build = 'cpu'
    Edits = @(, @('$MoveWaitSec   = 15 ', '$MoveWaitSec   = 1 '))
    Prep = { param($c)
      $exe = "$($c.Dir)\llm\bin\llama-server.exe"
      Set-FileBytes $exe ($Ascii.GetBytes('not a program'))
      $c.Held.Add((New-Object IO.FileStream($exe, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)))
    }
    Look = { param($c, $r)
      Note-Failed $c $r 'llm\bin does not work and cannot be moved aside (*'
      Note $c 'a folder held for ever: it stays as it was, nothing is downloaded' (((Get-FileText "$($c.Dir)\llm\bin\llama-server.exe") -eq 'not a program') -and ($r.Asked.Count -eq 0))
    } },
  @{ Key = 'held_unpacked'; Build = 'cpu'
    Edits = @(, @('[void][IO.Directory]::CreateDirectory($LlmDir)', 'Start-Sleep -Milliseconds 1500; [void][IO.Directory]::CreateDirectory($LlmDir)'))
    Events = @(
      @{ When = { param($c, $job) (Get-LiveText $c.LogFile).Contains('Unpacked ') }
        Do = { param($c, $job) $c.Held.Add((New-Object IO.FileStream("$($c.Dir)\backup\llm\engine.unpack\ggml-cpu-x64.dll", [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read))) } },
      @{ When = { param($c, $job) (Get-LiveText $c.LogFile).Contains('engine.unpack is held for a moment') }; Do = { param($c, $job) Start-Sleep -Milliseconds 300; Close-Held $c } })
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the unpacked engine held for a moment gets its place at one of the next tries' ($r.Log.Contains('engine.unpack is held for a moment') -and [IO.File]::Exists("$($c.Dir)\llm\bin\ggml-cpu-x64.dll"))
    } },
  @{ Key = 'odd_root'; Build = 'cpu'; System = @(); Folder = $OddName
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a project folder with a space, Cyrillic, other letters and [x]: the libraries from the JDK' ((@($Runtime | Where-Object { (Get-FileText "$($c.Dir)\llm\bin\$_") -eq "jdk $_" })).Count -eq 3)
      Note $c 'the same folder: the model is downloaded whole' (Test-FileIs $c.Model $FakeModel)
      Note $c "the same folder: the test runs, its log is written ($($r.Asks))" (($r.Asks -eq 1) -and (Get-FileText "$($c.Dir)\setup\logs\08_llm_server.log").Contains('main: loading model'))
    } },
  @{ Key = 'kill_download'; Build = 'cpu'; Net = @{ $ModelName = 'silent' }
    Edits = @(, @('$StallSec      = 3 ', '$StallSec      = 15 '))
    Prep = { param($c) Add-Engine $c }
    Events = @(, @{ When = { param($c, $job) (Get-LiveLength "$($c.Model).part") -ge 65536 }
        Do = { param($c, $job)
          $ids = @(Get-CimInstance -ClassName Win32_Process -Filter "ParentProcessId = $($job.Proc.Id)" | Where-Object { $_.Name -eq 'curl.exe' } | ForEach-Object { [int]$_.ProcessId })
          Stop-StepAlone $c $job $ids 'the step is killed in the middle of a download: curl ends together with it'
          $c.PartLength = Get-LiveLength "$($c.Model).part"
        } })
    Look = { param($c, $r) Note $c "the killed step wrote no end line, the part stays ('$($r.End)')" (($r.Code -ne 0) -and ($r.End -notlike 'SETUP 08*') -and ($c.PartLength -ge 65536) -and ($c.PartLength -lt $FakeModel.Length) -and (-not [IO.File]::Exists($c.Model))) }
    More = @(@{ Net = @{}
        Look = { param($c, $r)
          Note-Done $c $r
          Note $c "after the kill the next run goes on from the same place ($((Get-Asked $r $ModelName) -join ', '))" ((((Get-Asked $r $ModelName) -join ',') -eq "$($c.PartLength)") -and (Test-FileIs $c.Model $FakeModel))
        } }) },
  @{ Key = 'kill_test'; Build = 'cpu'; Mode = 'mute'
    Edits = @(, @('$AskCpuSec     = 4 ', '$AskCpuSec     = 30 '))
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText $c.Record) -match '(?m)^ask' }
        Do = { param($c, $job)
          $ids = @([regex]::Matches((Get-LiveText $c.Record), '(?m)^start (\d+) ') | ForEach-Object { [int]$_.Groups[1].Value })
          Stop-StepAlone $c $job $ids 'the step is killed in the middle of the test: the test server ends together with it'
        } })
    Look = { param($c, $r) Note $c "the killed step wrote no end line ('$($r.End)')" (($r.Code -ne 0) -and ($r.End -notlike 'SETUP 08*')) }
    More = @(@{ Mode = ''; Look = { param($c, $r) Note-Done $c $r; Note $c "after the kill the next run tests again ($($r.Asks))" ($r.Asks -eq 1) } }) },
  @{ Key = 'world_loading'; Build = 'cpu'; Mode = 'notready'
    Edits = @(, @('$ReadyWaitSec  = 15 ', '$ReadyWaitSec  = 20 '))
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText $c.Record) -match '(?m)^start ' }; Do = { param($c, $job) Open-ModelsPort $c } })
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c "the world starts while the model loads: the test is broken off at once, a NOTE ($([int]$c.Since.Elapsed.TotalSeconds) s)" ($r.Log.Contains('NOTE: the world is started') -and $r.Log.Contains('Test server stopped.') -and ($c.Since.Elapsed.TotalSeconds -lt 10))
    } },
  @{ Key = 'world_answer'; Build = 'cpu'; Mode = 'mute'
    Edits = @(, @('$AskCpuSec     = 4 ', '$AskCpuSec     = 20 '))
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText $c.Record) -match '(?m)^ask' }; Do = { param($c, $job) Open-ModelsPort $c } })
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c "the world starts while the model answers: the test is broken off at once, a NOTE ($([int]$c.Since.Elapsed.TotalSeconds) s)" ($r.Log.Contains('NOTE: the world is started') -and $r.Log.Contains('Test server stopped.') -and (-not $r.Log.Contains('WARNING')) -and ($c.Since.Elapsed.TotalSeconds -lt 10))
    } },
  @{ Key = 'zip_slip'; Build = 'cpu'; Slip = $true
    Look = { param($c, $r)
      Note-Failed $c $r '*leads outside its folder*'
      Note $c 'nothing is written: neither outside nor llm\bin' ((@(Get-ChildItem -LiteralPath $c.Dir -Recurse -File -Filter 'evil.txt')).Count -eq 0 -and (-not [IO.Directory]::Exists("$($c.Dir)\llm\bin")) -and (-not [IO.Directory]::Exists("$($c.Dir)\backup\llm\engine.unpack")))
    } },
  @{ Key = 'wrong_build'; Build = 'cpu'; Mode = 'oldbuild'
    Look = { param($c, $r)
      Note-Failed $c $r '*does not answer as build 11972 of llama.cpp*'
      Note $c 'the wrong engine does not get into llm\bin' (-not [IO.Directory]::Exists("$($c.Dir)\llm\bin"))
    } },
  @{ Key = 'no_device'; Build = 'vulkan'; Mode = 'nodevice'
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the engine does not see the card: a WARNING about the driver, one question as on the processor' ($r.Log.Contains('WARNING: the engine (vulkan) does not see the video card') -and ($r.Asks -eq 1))
    } },
  @{ Key = 'busy_port'; Build = 'cpu'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel; Open-ModelsPort $c }
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'the port is taken: the test is skipped with a NOTE' (($r.Starts.Count -eq 0) -and $r.Log.Contains('the test is skipped'))
    } },
  @{ Key = 'server_ends'; Build = 'cpu'; Mode = 'exit'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel }
    Look = { param($c, $r) Note-Failed $c $r 'the model does not start: llama-server ended with code 1. Its last words: llama_model_load: error loading model: fake reason (*' } },
  @{ Key = 'server_slow'; Build = 'cpu'; Mode = 'notready'
    Prep = { param($c) Add-Engine $c; Set-FileBytes $c.Model $FakeModel }
    Edits = @(, @('$ReadyWaitSec  = 15 ', '$ReadyWaitSec  = 4 '))
    Look = { param($c, $r)
      Note-Failed $c $r 'the model did not load in 4 s.*main: loading model*'
      Note $c 'its server is stopped all the same' (($r.Starts.Count -eq 1) -and ($r.LeftServers -eq 0))
    } },
  @{ Key = 'no_answer'; Build = 'cuda'; Mode = 'mute'
    Look = { param($c, $r)
      Note-Done $c $r
      Note $c 'a question without an answer is a WARNING, no more questions' ($r.Log.Contains("WARNING: the model loads, but the question 'chat' got no answer") -and ($r.Asks -eq 1))
    } },
  @{ Key = 'server_falls'; Build = 'cuda'; Mode = 'fall'
    Look = { param($c, $r) Note-Failed $c $r 'the model fell while answering: llama-server ended with code 7. Its last words: ggml: fatal error: the fake card is lost (*' } },
  @{ Key = 'bad_build'; Build = 'metal'
    Look = { param($c, $r)
      Note-Failed $c $r '-Build metal is not taken*'
      Note $c 'nothing is downloaded' ($r.Asked.Count -eq 0)
    } },
  @{ Key = 'locked'; Build = 'cpu'
    Prep = { param($c)
      Set-FileBytes $c.LogFile ($Ascii.GetBytes("the log of the other run`r`n"))
      $c.Held.Add((New-Object IO.FileStream("$($c.Dir)\setup\logs\08_llm.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)))
    }
    Look = { param($c, $r)
      Note $c "a second run: code 1, FAILED on the screen, the log of the first one untouched, nothing downloaded (code $($r.Code))" (($r.Code -eq 1) -and ((@($r.Screen | Where-Object { $_ -like 'SETUP 08 FAILED: step 08 already runs*' })).Count -eq 1) -and ($r.Log -eq "the log of the other run`r`n") -and ($r.Asked.Count -eq 0))
    } },
  @{ Key = 'lock_folder'; Build = 'cpu'
    Prep = { param($c) [void][IO.Directory]::CreateDirectory("$($c.Dir)\setup\logs\08_llm.lock") }
    Look = { param($c, $r)
      Note-Failed $c $r 'the lock file setup\logs\08_llm.lock cannot be opened: *Nothing was changed.'
      Note $c 'a lock file that cannot be opened: the real reason on the screen, not "already runs"' (((@($r.Screen | Where-Object { $_ -like 'SETUP 08 FAILED: the lock file*' })).Count -eq 1) -and (-not ("$($r.Screen)" -like '*already runs*')) -and ($r.Asked.Count -eq 0))
    } },
  @{ Key = 'log_held'; Build = 'cpu'
    Prep = { param($c)
      Set-FileBytes $c.LogFile ($Ascii.GetBytes('held'))
      Add-Engine $c
      Set-FileBytes $c.Model $FakeModel
      $c.Held.Add((New-Object IO.FileStream($c.LogFile, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)))
    }
    Look = { param($c, $r) Note $c "the log cannot be written: the step still ends with code 0 and FINISHED on the screen (code $($r.Code))" (($r.Code -eq 0) -and (($r.Screen | Select-Object -Last 1) -ceq 'SETUP 08 FINISHED') -and ($r.Log -eq 'held')) } }
)

# The text of the copy for a case: fake sizes, sums and addresses, short waits, a port of its own, a fake System32.
function New-StepText([string]$stepText, $case, [string]$key, [int]$port) {
  $text = $stepText
  foreach ($file in $Pinned) {
    $data = if ($file.Name -eq $ModelName) { $FakeModel } elseif ($case.Slip) { $SlipZip } else { $FakeZips[$file.Name] }
    $text = $text.Replace($file.Size, "$($data.Length)").Replace($file.Sha, (Get-Sha $data))
  }
  $text = $text.Replace('Unpacked = 1330000000', 'Unpacked = 1000000').Replace('Unpacked = 105020189', 'Unpacked = 1000000').Replace('Unpacked = 63034141', 'Unpacked = 1000000')
  $text = $text.Replace("'https://github.com/ggml-org/llama.cpp/releases/download/b11972'", "'http://127.0.0.1:$($Files.Port)/$key'")
  $text = $text.Replace("'https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/bc640142c66e1fdd12af0bd68f40445458f3869b/$ModelName'", "'http://127.0.0.1:$($Files.Port)/$key/$ModelName'")
  $text = Edit-Text $text '$Port          = 8080' "`$Port          = $port"
  $text = Edit-Text $text '$HeadBytes = 16777216 ' '$HeadBytes = 65536 '
  $text = Edit-Text $text 'e1beae032ed467484c1afacd96f07bf945cddfb6c37ee96b9f5ebbc3223142a8' (Get-Sha (Get-Part $FakeModel 65536))
  $text = Edit-Text $text '$cardList = @(Get-VideoCards)' "`$cardList = $(if ($case.Cards) { $case.Cards } else { '@()' })"
  $text = Edit-Text $text '$StallSec      = 60 ' '$StallSec      = 3 '
  $text = Edit-Text $text '$RetryPauseSec = 5 ' '$RetryPauseSec = 0 '
  $text = Edit-Text $text '$ReadyWaitSec  = 180 ' '$ReadyWaitSec  = 15 '
  $text = Edit-Text $text '$AskCardSec    = 120 ' '$AskCardSec    = 4 '
  $text = Edit-Text $text '$AskCpuSec     = 300 ' '$AskCpuSec     = 4 '
  $systemLine = [regex]::Match($text, '(?m)^\$SystemDir  = [^\r\n]+').Value
  $text = Edit-Text $text $systemLine '$SystemDir  = Join-Path $Root ''fakesystem'''
  foreach ($edit in @($case.Edits)) { if ($edit) { $text = Edit-Text $text $edit[0] $edit[1] } }
  $foreign = @([regex]::Matches($text, 'https?://[^\s''"/]+') | ForEach-Object { $_.Value } | Where-Object { ($_ -notlike 'http://127.0.0.1*') -and ($_ -ne 'https://aka.ms') })
  if ($foreign.Count -gt 0) { throw "an address of the internet is left in the copy: $($foreign -join ', ')" }
  return $text
}

function Start-Child([string]$exe, [string]$argLine, [string]$folder, [hashtable]$env2) {
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe
  $info.Arguments = $argLine
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $folder
  foreach ($name in $env2.Keys) { $info.EnvironmentVariables[$name] = $env2[$name] }
  return [Diagnostics.Process]::Start($info)
}
# Stops a process of this harness together with what it started.
function Stop-Tree($proc) { if (-not $proc.HasExited) { $null = cmd /c "taskkill /PID $($proc.Id) /T /F 2>&1"; [void]$proc.WaitForExit(5000) } }

# The next run of a job: the preparation, then the process.
function Start-Run($job) {
  $c = $job.Ctx
  $run = if ($job.RunNo -eq 0) { $job.Case } else { @($job.Case.More)[$job.RunNo - 1] }
  $net = if ($run.ContainsKey('Net')) { $run.Net } elseif ($job.RunNo -eq 0) { @{} } else { $null }
  if ($null -ne $net) { foreach ($name in $Pinned.Name) { $Files.Modes["$($c.Id)/$name"] = "$($net[$name])" } }
  $Files.Forget($c.Id)
  if ([IO.File]::Exists($c.Record)) { [IO.File]::Delete($c.Record) }
  if ($run.Prep) { $null = & $run.Prep $c }
  $job.EventNo = 0
  $job.Events = @($run.Events | Where-Object { $_ })
  $mode = if ($run.ContainsKey('Mode')) { $run.Mode } else { $job.Case.Mode }
  $buildArg = if ($job.Case.Build) { " -Build $($job.Case.Build)" } else { '' }
  $job.Proc = Start-Child $PsExe "-NoProfile -ExecutionPolicy Bypass -NonInteractive -File `"$($c.Dir)\setup\08_llm.ps1`"$buildArg" $c.Dir @{ FAKE_MODE = "$mode"; FAKE_SYSTEM = "$($c.Dir)\fakesystem"; FAKE_RECORD = $c.Record }
  $job.Proc.StandardInput.Close()
  $job.Out = $job.Proc.StandardOutput.ReadToEndAsync()
  $job.Err = $job.Proc.StandardError.ReadToEndAsync()
  $job.Clock = [Diagnostics.Stopwatch]::StartNew()
}

function New-Job($case, [string]$stepText, [int]$limitSec) {
  $script:JobNo++
  $id = "j$($script:JobNo)"
  $dir = Join-Path $TempRoot "$id$($case.Folder)"
  [void][IO.Directory]::CreateDirectory("$dir\setup\logs")
  [void][IO.Directory]::CreateDirectory("$dir\fakesystem")
  $system = if ($case.ContainsKey('System')) { $case.System } else { $Runtime }
  foreach ($dll in $system) { [IO.File]::WriteAllText("$dir\fakesystem\$dll", "system $dll") }
  if ($case.Jdk -ne $false) { foreach ($dll in $Runtime) { Set-FileBytes "$dir\tools\jdk-27.0.1+9\bin\$dll" ($Ascii.GetBytes("jdk $dll")) } }
  $port = Get-FreePort
  if ($case.Slip) { $Files.Files["$id/$CpuZip"] = $SlipZip }
  [IO.File]::WriteAllText("$dir\setup\08_llm.ps1", (New-StepText $stepText $case $id $port), $Ascii)
  $ctx = @{ Id = $id; Key = $case.Key; Dir = $dir; Port = $port; Model = "$dir\llm\models\$ModelName"; LogFile = "$dir\setup\logs\08_llm.log"; Record = "$dir\record.txt"
    Found = (New-Object 'System.Collections.Generic.List[object]'); Held = (New-Object 'System.Collections.Generic.List[object]'); Mine = @(); Since = $null; PartLength = 0 }
  return @{ Case = $case; Ctx = $ctx; RunNo = 0; Proc = $null; Out = $null; Err = $null; Clock = $null; LimitSec = $limitSec; Events = @(); EventNo = 0 }
}
# Files and ports held for a case.
function Close-Held($c) {
  foreach ($thing in $c.Held) { if ($thing -is [IDisposable]) { $thing.Dispose() } else { $thing.Stop() } }
  $c.Held.Clear()
}

# Runs the jobs (of the step and of the launcher of the models), four at a time; what they found stays in Ctx.Found.
$Lanes = 4
function Invoke-Jobs($jobs) {
  $waiting = New-Object 'System.Collections.Generic.Queue[object]'
  foreach ($job in $jobs) { $waiting.Enqueue($job) }
  $active = New-Object 'System.Collections.Generic.List[object]'
  while (($waiting.Count -gt 0) -or ($active.Count -gt 0)) {
    while (($active.Count -lt $Lanes) -and ($waiting.Count -gt 0)) {
      $job = $waiting.Dequeue()
      if ($job.Bat) { Start-BatRun $job } else { Start-Run $job }
      $active.Add($job)
    }
    Start-Sleep -Milliseconds 50
    foreach ($job in $active.ToArray()) {
      if ($job.Bat) { if (Complete-BatRun $job) { [void]$active.Remove($job) }; continue }
      $c = $job.Ctx
      if (($job.EventNo -lt $job.Events.Count) -and (-not $job.Proc.HasExited)) {
        $caseEvent = $job.Events[$job.EventNo]
        if (& $caseEvent.When $c $job) { $job.EventNo++; $null = & $caseEvent.Do $c $job }
      }
      $late = $job.Clock.Elapsed.TotalSeconds -gt $job.LimitSec
      if ((-not $job.Proc.HasExited) -and (-not $late)) { continue }
      if (-not $job.Proc.HasExited) { Stop-Tree $job.Proc; Note $c "the run ended in $($job.LimitSec) s" $false }
      Close-Held $c
      if ($job.EventNo -lt $job.Events.Count) { Note $c "event $($job.EventNo + 1) of $($job.Events.Count) happened during the run" $false }
      $logText = Get-FileText $c.LogFile
      $record = @((Get-FileText $c.Record) -split "`r`n" | Where-Object { $_ })
      # Before the screen is read: a server left alone keeps the stream of the step open.
      $starts = @($record | Where-Object { $_ -like 'start *' })
      $leftServers = Stop-LeftServers $starts
      $result = @{ Tag = $(if ($job.RunNo) { 'next run: ' } else { '' }); Code = $job.Proc.ExitCode; Log = $logText
        End = [string](@($logText -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1)
        Screen = @($job.Out.Result -split "`r?`n" | Where-Object { $_.Trim() }); Errors = $job.Err.Result; Asked = @($Files.Asked($c.Id))
        Starts = $starts; LeftServers = $leftServers; Asks = @($record | Where-Object { $_ -eq 'ask' }).Count }
      $run = if ($job.RunNo -eq 0) { $job.Case } else { @($job.Case.More)[$job.RunNo - 1] }
      try { & $run.Look $c $result } catch { Note $c "the look at the result: $($_.Exception.Message)" $false }
      if ($result.Errors.Trim()) { Note $c "nothing in the error stream: $($result.Errors.Trim())" $false }
      $job.RunNo++
      if ($job.Case.More -and ($job.RunNo -le @($job.Case.More).Count) -and (-not $late)) { Start-Run $job } else { [void]$active.Remove($job) }
    }
  }
}

# ---------------------------------------------------------------- the launcher of the models
# Key, Have - what lies in llm\, Until - the file that ends the look (else the window closes itself or the time is over), Look. A copy
# runs the way "start" opens it: cmd /K, a keyboard that stays silent. Instead of the windows of the models it writes started4.txt and
# started8.txt; end.txt - the launcher has come to its last line and stays open.
$BatCases = @(
  @{ Key = 'bat_off'; Have = @('engine', 'model4', 'model8', 'mark8', 'off')
    Look = { param($c, $r) Note $c 'off.txt: says so, starts nothing, the window closes itself' ($r.Closed -and (-not $r.Started4) -and (-not $r.Started8) -and $r.Text.Contains('switched off') -and $r.Text.Contains('setup\34_llm_off_undo.bat')) } },
  @{ Key = 'bat_no_engine'; Have = @('model4', 'model8', 'mark8'); Until = 'started8.txt'
    Look = { param($c, $r) Note $c "no engine: 'not installed', starts nothing, the window closes itself" ($r.Closed -and (-not $r.Started4) -and (-not $r.Started8) -and $r.Text.Contains('is not installed - nothing is started') -and $r.Text.Contains('setup\08_llm.bat')) } },
  @{ Key = 'bat_no_model'; Have = @('engine', 'model8'); Until = 'started4.txt'
    Look = { param($c, $r) Note $c "no 4B, the 8B not asked for: 'not installed', starts nothing, the window closes itself" ($r.Closed -and (-not $r.Started4) -and (-not $r.Started8) -and $r.Text.Contains('is not installed - nothing is started')) } },
  @{ Key = 'bat_4'; Have = @('engine', 'model4', 'model8'); Until = 'end.txt'
    Look = { param($c, $r) Note $c 'the 4B alone is started as before, the 8B is not' ($r.Started4 -and (-not $r.Started8) -and (-not $r.Closed) -and $r.Text.Contains('chat 4B        :8080  OK') -and (-not $r.Text.Contains('not installed'))) } },
  @{ Key = 'bat_both'; Have = @('engine', 'model4', 'model8', 'mark8'); Until = 'end.txt'
    Look = { param($c, $r) Note $c 'both models are started, both answer' ($r.Started4 -and $r.Started8 -and (-not $r.Closed) -and $r.Text.Contains('chat 4B        :8080  OK') -and $r.Text.Contains('background 8B  :8081  OK')) } },
  @{ Key = 'bat_8'; Have = @('engine', 'model8', 'mark8'); Until = 'end.txt'
    Look = { param($c, $r) Note $c 'no 4B, the 8B asked for: the 8B is started, the window waits for it alone and stays' ($r.Started8 -and (-not $r.Started4) -and (-not $r.Closed) -and $r.Text.Contains('chat 4B        :8080  not installed') -and $r.Text.Contains('background 8B  :8081  OK')) } }
)
# Every replacement - in exactly one place. "Does the model answer" is asked from the file server: it has a file with the name health.
function New-BatJob($case, [string]$batText) {
  $script:JobNo++
  $dir = Join-Path $TempRoot "b$($script:JobNo)"
  [void][IO.Directory]::CreateDirectory("$dir\llm")
  $text = Edit-Text $batText 'start "L2 LLM chat 4B (GPU :8080)" "%~dp0run_4b.bat"' 'echo started>"%~dp0started4.txt"'
  $text = Edit-Text $text 'start "L2 LLM background 8B (CPU :8081)" "%~dp0run_8b.bat"' 'echo started>"%~dp0started8.txt"'
  $text = Edit-Text $text 'findstr /c:":8080 "' "findstr /c:`":$(Get-FreePort) `""
  $text = Edit-Text $text 'findstr /c:":8081 "' "findstr /c:`":$(Get-FreePort) `""
  $text = Edit-Text $text 'call :health 8080 C4' "call :health $(if ($case.Have -contains 'model4') { $Files.Port } else { Get-FreePort }) C4"
  $text = Edit-Text $text 'call :health 8081 C8' "call :health $($Files.Port) C8"
  $text = Edit-Text $text ":end`r`npause`r`n" ":end`r`necho end>`"%~dp0end.txt`"`r`npause`r`n"
  $text = Edit-Text $text 'ping -n 11 ' 'ping -n 2 '
  [IO.File]::WriteAllText("$dir\llm\start_llm.bat", $text, $Ascii)
  $places = @{ engine = 'bin\llama-server.exe'; model4 = "models\$ModelName"; model8 = 'models\Qwen3-8B-Q4_K_M.gguf'; mark8 = 'use_8b.txt'; off = 'off.txt' }
  foreach ($what in $case.Have) { Set-FileBytes "$dir\llm\$($places[$what])" ($Ascii.GetBytes('x')) }
  return @{ Bat = $true; Case = $case; Ctx = @{ Key = $case.Key; Dir = $dir; Found = (New-Object 'System.Collections.Generic.List[object]') }; Proc = $null; Out = $null; Err = $null; Clock = $null }
}
function Start-BatRun($job) {
  $job.Proc = Start-Child (Join-Path $env:SystemRoot 'System32\cmd.exe') "/K `"`"$($job.Ctx.Dir)\llm\start_llm.bat`"`"" $job.Ctx.Dir @{}
  $job.Out = $job.Proc.StandardOutput.ReadToEndAsync()
  $job.Err = $job.Proc.StandardError.ReadToEndAsync()
  $job.Clock = [Diagnostics.Stopwatch]::StartNew()
}
# $true - the look at the window is over.
function Complete-BatRun($job) {
  $llm = "$($job.Ctx.Dir)\llm"
  $waitSec = if ($job.Case.Until) { 20 } else { 8 }
  if ((-not $job.Proc.HasExited) -and ($job.Clock.Elapsed.TotalSeconds -lt $waitSec) -and (-not ($job.Case.Until -and [IO.File]::Exists("$llm\$($job.Case.Until)")))) { return $false }
  $closed = $job.Proc.HasExited
  Stop-Tree $job.Proc
  & $job.Case.Look $job.Ctx @{ Closed = $closed; Started4 = [IO.File]::Exists("$llm\started4.txt"); Started8 = [IO.File]::Exists("$llm\started8.txt"); Text = $job.Out.Result + $job.Err.Result }
  return $true
}

# ---------------------------------------------------------------- step 34
function Invoke-Step34([string]$dir, [bool]$undo) {
  $proc = Start-Child $PsExe "-NoProfile -ExecutionPolicy Bypass -NonInteractive -File `"$dir\setup\34_llm_off.ps1`"$(if ($undo) { ' -Undo' })" $dir @{}
  $proc.StandardInput.Close()
  $err = $proc.StandardError.ReadToEndAsync()
  [void]$proc.StandardOutput.ReadToEnd()
  $proc.WaitForExit()
  $markPath = "$dir\llm\off.txt"
  return @{ Code = $proc.ExitCode; Errors = $err.Result; Mark = [IO.File]::Exists($markPath); Text = (Get-FileText $markPath)
    End = [string](@((Get-FileText "$dir\setup\logs\34_llm_off.log") -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1) }
}
function New-Project34([string]$stepText, [bool]$withLlm) {
  $script:JobNo++
  $dir = Join-Path $TempRoot "s$($script:JobNo)"
  [void][IO.Directory]::CreateDirectory("$dir\setup")
  if ($withLlm) { [void][IO.Directory]::CreateDirectory("$dir\llm") }
  [IO.File]::WriteAllText("$dir\setup\34_llm_off.ps1", $stepText, $Ascii)
  return $dir
}
function Get-Checks34([string]$stepText) {
  $dir = New-Project34 $stepText $true
  $run = Invoke-Step34 $dir $false
  $text = $run.Text
  [pscustomobject]@{ Title = "step 34: off.txt is written, ASCII, FINISHED (code $($run.Code), '$($run.End)')"; Ok = (($run.Code -eq 0) -and ($run.End -cmatch '^SETUP 34 FINISHED( - .+)?$') -and $run.Mark -and $text.Contains('34_llm_off_undo.bat') -and ($text -notmatch '[^\x00-\x7F]')) }
  $run = Invoke-Step34 $dir $false
  [pscustomobject]@{ Title = "step 34 twice: FINISHED, 'already', the same mark ('$($run.End)')"; Ok = (($run.Code -eq 0) -and ($run.End -cmatch '^SETUP 34 FINISHED - .*already') -and ($run.Text -eq $text)) }
  $run = Invoke-Step34 $dir $true
  [pscustomobject]@{ Title = "step 34 -Undo: no mark, UNDO FINISHED ('$($run.End)')"; Ok = (($run.Code -eq 0) -and ($run.End -cmatch '^SETUP 34 UNDO FINISHED( - .+)?$') -and (-not $run.Mark)) }
  $run = Invoke-Step34 $dir $true
  [pscustomobject]@{ Title = "step 34 -Undo twice: UNDO FINISHED, 'already' ('$($run.End)')"; Ok = (($run.Code -eq 0) -and ($run.End -cmatch '^SETUP 34 UNDO FINISHED - .*already')) }
  $dir = New-Project34 $stepText $false
  $run = Invoke-Step34 $dir $false
  $back = Invoke-Step34 $dir $true
  [pscustomobject]@{ Title = "step 34 without the folder llm: FAILED both ways, nothing made ('$($run.End)', '$($back.End)')"; Ok = (($run.Code -eq 1) -and ($run.End -clike 'SETUP 34 FAILED: Not found*') -and ($back.Code -eq 1) -and ($back.End -clike 'SETUP 34 UNDO FAILED: Not found*') -and (-not [IO.Directory]::Exists("$dir\llm"))) }
  $dir = New-Project34 $stepText $true
  Set-FileBytes "$dir\setup\logs\34_llm_off.log" ($Ascii.GetBytes('held'))
  $held = New-Object IO.FileStream("$dir\setup\logs\34_llm_off.log", [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  try { $run = Invoke-Step34 $dir $false } finally { $held.Dispose() }
  [pscustomobject]@{ Title = "step 34 with a log nobody can write: the mark is written, code 0 (code $($run.Code))"; Ok = (($run.Code -eq 0) -and $run.Mark -and ($run.End -eq 'held')) }
}

$script:JobNo = 0
$Files = $null
try {
  $source08 = [IO.File]::ReadAllText($Step08Src) -replace '\r?\n', "`r`n"
  $source34 = [IO.File]::ReadAllText($Step34Src) -replace '\r?\n', "`r`n"
  $sourceBat = [IO.File]::ReadAllText($BatSrc) -replace '\r?\n', "`r`n"
  Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem

  "== The texts"
  foreach ($path in @($Step08Src, $Step34Src, $BatSrc)) {
    $name = Split-Path -Leaf $path
    Check "${name}: ASCII only" (-not ([IO.File]::ReadAllBytes($path) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
    if ($name -notlike '*.ps1') { continue }
    $tokens = $null
    $parseErrors = $null
    $tree = [Management.Automation.Language.Parser]::ParseInput(([IO.File]::ReadAllText($path)), [ref]$tokens, [ref]$parseErrors)
    Check "${name}: parses, no Read-Host" (($parseErrors.Count -eq 0) -and (-not $tree.Extent.Text.Contains('Read-Host')))
    $spellings = @{}
    foreach ($varNode in @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.VariableExpressionAst] }, $true))) {
      $varName = $varNode.VariablePath.UserPath
      $lower = $varName.ToLowerInvariant()
      if (-not $spellings.ContainsKey($lower)) { $spellings[$lower] = New-Object 'System.Collections.Generic.HashSet[string]' }
      [void]$spellings[$lower].Add($varName)
    }
    $clashes = @($spellings.Keys | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
    Check "${name}: no variable name with two spellings$(if ($clashes) { ': ' + ($clashes -join ', ') })" ($clashes.Count -eq 0)
  }
  foreach ($file in $Pinned) { Check "08_llm.ps1 pins $($file.Name): $($file.Size) bytes and its SHA-256, each once" ($source08.Contains($file.Name) -and ([regex]::Matches($source08, "\b$($file.Size)\b").Count -eq 1) -and ([regex]::Matches($source08, $file.Sha).Count -eq 1)) }
  foreach ($fact in @('https://github.com/ggml-org/llama.cpp/releases/download/b11972''', 'https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/bc640142c66e1fdd12af0bd68f40445458f3869b/Qwen3-4B-Q4_K_M.gguf''', '= 3758096384 ', 'Unpacked = 1330000000;', 'Unpacked = 105020189;', 'Unpacked = 63034141;', '$ReserveBytes  = 524288000 ', '$Port          = 8080', '$ReadyWaitSec  = 180 ', '$AskCpuSec     = 300 ', '$MaxIdleTries  = 3 ', '$MoveWaitSec   = 15 ', '$HeadBytes = 16777216 ', '$HeadSha   = ''e1beae032ed467484c1afacd96f07bf945cddfb6c37ee96b9f5ebbc3223142a8''')) { Check "08_llm.ps1 holds the number of the contract: $fact" ($source08.Contains($fact)) }
  Check '08_llm.ps1: curl without its own --retry' ($source08 -notmatch '--retry[ \d]+(-|\d)' -and $source08.Contains('-C - --connect-timeout'))
  Check '.gitignore: llm/off.txt' (@([IO.File]::ReadAllLines((Join-Path $ProjectRoot '.gitignore'))) -ccontains 'llm/off.txt')

  "== The choice of the build (the functions of the step on made-up cards)"
  $tree = [Management.Automation.Language.Parser]::ParseInput($source08, [ref]$null, [ref]$null)
  foreach ($functionName in 'Select-Build', 'ConvertTo-CardBytes', 'Get-CardKey') {
    $node = $tree.Find({ param($item) ($item -is [Management.Automation.Language.FunctionDefinitionAst]) -and ($item.Name -eq $functionName) }, $true)
    . ([ScriptBlock]::Create($node.Extent.Text))
  }
  $MinCardBytes = 3758096384
  $nv = 'PCI\VEN_10DE&DEV_2D04&SUBSYS_1'
  $amd = 'PCI\VEN_1002&DEV_744C&SUBSYS_1'
  $intel = 'PCI\VEN_8086&DEV_A780&SUBSYS_1'
  $gb = [long]1073741824
  $choices = @(
    @('no cards', @(), 'cpu'),
    @('NVIDIA 16 GB beside Intel without memory', @(@($intel, 0), @($nv, (16 * $gb))), 'cuda'),
    @('NVIDIA exactly 3.5 GiB', @(, @($nv, 3758096384)), 'cuda'),
    @('NVIDIA one byte less', @(, @($nv, 3758096383)), 'cpu'),
    @('NVIDIA 2 GB', @(, @($nv, (2 * $gb))), 'cpu'),
    @('AMD 8 GB', @(, @($amd, (8 * $gb))), 'vulkan'),
    @('AMD 16 GB beside NVIDIA 4 GB', @(@($nv, (4 * $gb)), @($amd, (16 * $gb))), 'vulkan'),
    @('NVIDIA 8 GB beside AMD 2 GB, the small one last', @(@($nv, (8 * $gb)), @($amd, (2 * $gb))), 'cuda'),
    @('Intel, memory not known', @(, @($intel, 0)), 'cpu'),
    @('a card without VEN_', @(, @('ROOT\BASICDISPLAY', 0)), 'cpu')
  )
  foreach ($choice in $choices) {
    $cardSet = @($choice[1] | ForEach-Object { [pscustomobject]@{ Name = 'x'; Id = $_[0]; Memory = [long]$_[1] } })
    $got = Select-Build $cardSet
    Check "$($choice[0]): $($choice[2]) ($got)" ($got -ceq $choice[2])
  }
  Check 'memory: a number, 8 bytes, 4 bytes, nothing, a negative number, rubbish' (((ConvertTo-CardBytes ([long]17103323136)) -eq 17103323136) -and ((ConvertTo-CardBytes ([BitConverter]::GetBytes([long]17103323136))) -eq 17103323136) -and ((ConvertTo-CardBytes ([BitConverter]::GetBytes([uint32]4294967295))) -eq 4294967295) -and ((ConvertTo-CardBytes $null) -eq 0) -and ((ConvertTo-CardBytes ([long]-5)) -eq 0) -and ((ConvertTo-CardBytes 'abc') -eq 0))
  Check 'the key of a card: small and capital letters are one card' (((Get-CardKey 'pci\ven_10de&dev_2d04') -ceq (Get-CardKey $nv)) -and ((Get-CardKey 'ROOT\BASICDISPLAY') -eq ''))

  # The fakes.
  $exePath = Join-Path $TempRoot 'llama-server.exe'
  Add-Type -TypeDefinition $FakeEngineCode -OutputAssembly $exePath -OutputType ConsoleApplication
  $FakeExe = [IO.File]::ReadAllBytes($exePath)
  $FakeZips = @{
    $CudaZip   = (New-FakeZip ([ordered]@{ 'llama-server.exe' = $FakeExe; 'ggml-cuda.dll' = (New-Noise 90000); 'libomp.dll' = (New-Noise 100) }))
    $CudartZip = (New-FakeZip ([ordered]@{ 'cublas64_12.dll' = (New-Noise 120000); 'cudart64_12.dll' = (New-Noise 100) }))
    $VulkanZip = (New-FakeZip ([ordered]@{ 'llama-server.exe' = $FakeExe; 'ggml-vulkan.dll' = (New-Noise 70000) }))
    $CpuZip    = (New-FakeZip ([ordered]@{ 'llama-server.exe' = $FakeExe; 'ggml-cpu-x64.dll' = (New-Noise 60000) }))
  }
  $SlipZip = New-FakeZip ([ordered]@{ 'llama-server.exe' = $FakeExe; '../../../evil.txt' = (New-Noise 50) })
  $FakeModel = [byte[]]($Ascii.GetBytes('GGUF') + (New-Noise 250000))
  $OwnLong = [byte[]]($Ascii.GetBytes('GGUF') + (New-Noise 260000))
  $OwnSmall = [byte[]]($Ascii.GetBytes('GGUF') + (New-Noise 100000))
  $OwnSame = [byte[]]($Ascii.GetBytes('GGUF') + (New-Noise 250000))
  Add-Type -TypeDefinition $FileServerCode
  $Files = New-Object L2FileServer
  $Files.Start()
  foreach ($name in $FakeZips.Keys) { $Files.Files[$name] = $FakeZips[$name] }
  $Files.Files[$ModelName] = $FakeModel
  $Files.Files['health'] = $Ascii.GetBytes('ok')

  "== Runs of step 08 and of llm\start_llm.bat ($($Cases.Count) + $($BatCases.Count) cases, $Lanes at a time)"
  $jobs = @($Cases | ForEach-Object { New-Job $_ $source08 90 }) + @($BatCases | ForEach-Object { New-BatJob $_ $sourceBat })
  Invoke-Jobs $jobs
  foreach ($job in $jobs) { foreach ($result in $job.Ctx.Found) { Check $result.Title $result.Ok } }
  "  ($([math]::Round($Watch.Elapsed.TotalSeconds)) s)"

  "== Runs of step 34"
  foreach ($result in @(Get-Checks34 $source34)) { Check $result.Title $result.Ok }

  "== Mutants of step 08 and of llm\start_llm.bat: the named check must fail"
  # What is taken back, old and new text (several, when the rule stands in several places), the case, the check (a part of its title).
  $mutants = @(
    @('the sum of a download is not checked', 'if ($gotSha -eq $sha) {', 'if ($true) {', 'sum_model', 'two downloads, neither a file nor a part stays'),
    @('a wrong sum is not downloaded again', '$round -le 2; $round++', '$round -le 1; $round++', 'sum_once', 'a wrong sum: one more download'),
    @('a spoiled part stays', "    [IO.File]::Delete(`$part)`r`n    if (`$round -eq 1)", '    if ($round -eq 1)', 'sum_once', 'a wrong sum: one more download'),
    @('a download starts anew after a break', ' -C - --connect-timeout', ' --connect-timeout', 'pieces', 'goes on while the file grows'),
    @('a growing file does not count', "      `$idleTries = 0`r`n    } else {", "      `$idleTries++`r`n    } else {", 'pieces', 'goes on while the file grows'),
    @('no guard against a silent server', '--speed-limit 1024 --speed-time $StallSec ', '', 'silent', 'a server that falls silent'),
    @('the growth mark stays after the part is deleted', "      `$farthest = [long]0`r`n      `$restarts++", '      $restarts++', 'norange_pieces', 'the growth is counted from the beginning again'),
    @('a longer .part is not deleted', "    [IO.File]::Delete(`$part)`r`n    `$farthest = [long]0", '    $farthest = [long]0', 'long_part', 'a .part longer than the file'),
    @('the folder of the JDK is a pattern', 'Get-ChildItem -LiteralPath (Join-Path $Root ''tools'')', 'Get-ChildItem -Path (Join-Path $Root ''tools'')', 'odd_root', 'the libraries from the JDK'),
    @('the space is not checked', 'if ($freeBytes -lt $needBytes)', 'if ($false)', 'no_space', 'not one byte is downloaded'),
    @('a library of System32 is copied too', 'if ([IO.File]::Exists((Join-Path $SystemDir $dllName))) { continue }', '', 'half_windows', 'only that one is copied'),
    @('the libraries are not copied', '      Copy-Runtime $runtimePlan $Staging', '', 'clean_windows', 'three libraries from the JDK'),
    @('the names of the archive are not checked', @('$bad = (-not $relName) -or $relName.StartsWith(''\'') -or $relName.Contains('':'') -or (@($relName.Split(''\'') | Where-Object { $_ -eq ''..'' }).Count -gt 0)', 'if ($bad -or (-not $entryPath.StartsWith($Staging + ''\'', [StringComparison]::OrdinalIgnoreCase)))'), @('$bad = $false', 'if ($false)'), 'zip_slip', 'nothing is written: neither outside'),
    @('the version of the unpacked engine is not checked', '-or ($engine.Line -notmatch "\bbuild $EngineBuild\b")', '', 'wrong_build', 'the wrong engine does not get into'),
    @('a broken bin is deleted', 'try { Move-Folder $BinDir $aside }', 'try { [IO.Directory]::Delete($BinDir, $true) }', 'broken_bin', 'is renamed aside, a new one'),
    @('a held folder is not tried again', '-or ($moveWatch.Elapsed.TotalSeconds -ge $MoveWaitSec)', '-or $true', 'held_bin', 'a folder held for a moment is renamed'),
    @('a held folder is not tried again (the unpacked one)', 'try { Move-Folder $Staging $BinDir }', 'try { [IO.Directory]::Move($Staging, $BinDir) }', 'held_unpacked', 'the unpacked engine held for a moment'),
    @('a kept engine must be the pinned one', 'Ok = ($run.Code -eq 0);', 'Ok = (($run.Code -eq 0) -and ("$($run.Text)" -match $EngineBuild));', 'kept_old', 'another version that answers is kept'),
    @('VERSION.txt of another version is written over', 'if ($engine.Line -match "\bbuild $EngineBuild\b") { Write-Version', 'if ($true) { Write-Version', 'kept_old', 'another version that answers is kept'),
    @('VERSION.txt of a kept engine is not looked at', 'if ($engine.Line -match "\bbuild $EngineBuild\b") { Write-Version (Get-EngineKind $BinDir) }', '', 'kept_vulkan', 'gets the name of what is in'),
    @('VERSION.txt with a BOM', '$versionText, (New-Object Text.ASCIIEncoding))', '$versionText, [Text.Encoding]::UTF8)', 'cuda', 'VERSION.txt byte for byte'),
    @('leftovers of other builds stay', '@($EngineSets.Values | ForEach-Object { $_.Files })', '$engineSet.Files', 'leftovers', 'of the other builds are deleted'),
    @('leftovers are deleted by a mask', '@($EngineSets.Values | ForEach-Object { $_.Files })', '@(Get-ChildItem -LiteralPath $BackupDir -File)', 'leftovers', 'other files of backup'),
    @('the old part under the real name is not taken over', '[IO.File]::Move($ModelPath, $ModelPart)', '[IO.File]::Delete($ModelPath)', 'old_part', 'goes on from it'),
    @('the sum of a model that is there is not checked', '(Get-FileSha $ModelPath) -eq $ModelSha', '$true', 'spoiled_model', 'the right size, a wrong sum'),
    @('whose model it is told by the size (a shorter one)', '(Get-FileSha $ModelPath $HeadBytes) -eq $HeadSha', '$have -le $ModelSize', 'own_small', 'a shorter GGUF of the player is kept'),
    @('whose model it is told by the size (the same size)', '(Get-FileSha $ModelPath $HeadBytes) -eq $HeadSha', '$have -le $ModelSize', 'own_same', 'with the size of the pinned one is kept'),
    @('a spoiled long download is taken for a model of the player', '@{ Kind = ''spoiled''; Left', '@{ Kind = ''own''; Left', 'spoiled_long', 'longer than the whole: downloaded again'),
    @('a short file of any kind is a part', '{ ($have -eq 0) -or $isGguf }', '{ $true }', 'not_small', 'a short file that is no model is not touched'),
    @('a taken port is not seen before the test', "if (Test-PortTaken `$Port) {`r`n    Log ", "if (`$false) {`r`n    Log ", 'busy_port', 'the test is skipped with a NOTE'),
    @('the test listens on the port of the models', '--port $testPort -c', '--port $Port -c', 'cuda', 'listens on a port of its own'),
    @('the world is not seen while the model loads', '      if (Test-PortTaken $Port) { Log $worldNote; return }', '', 'world_loading', 'while the model loads'),
    @('the world is not seen while the model answers', 'if (Test-PortTaken $Port) { return @{ State = ''world''; Text = '''' } }', '', 'world_answer', 'while the model answers'),
    @('the test server is not stopped', "      `$server.Proc.Kill()`r`n      [void]`$server.Proc.WaitForExit(10000)`r`n", '', 'cpu', 'what the test server wrote is in'),
    @('no job object (a download)', 'limits.Flags = 0x2000;', 'limits.Flags = 0;', 'kill_download', 'curl ends together with it'),
    @('no job object (the test)', 'limits.Flags = 0x2000;', 'limits.Flags = 0;', 'kill_test', 'the test server ends together with it'),
    @('no answer is a failure', '      Log "WARNING: the model loads, but', '      throw "WARNING: the model loads, but', 'no_answer', 'code 0, the last line of the log'),
    @('the threads of the player are overwritten', '} elseif (-not [IO.File]::Exists($ThreadFile)) {', '} else {', 'cpu_threads', 'threads_4b.txt of the player is not touched'),
    @('the lock is not held', '[IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)', '[IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)', 'locked', 'a second run: code 1'),
    @('any trouble with the lock is "already runs"', 'if (@(-2147024864, -2147024863) -contains $lockError.HResult) {', 'if ($true) {', 'lock_folder', 'the real reason on the screen'),
    @('a line that cannot be written stops the step', 'function Log($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 5 }', 'function Log($message) { Write-Host $message; [IO.File]::AppendAllText($LogFile, "$message`r`n") }', 'log_held', 'the log cannot be written'),
    @('off.txt is not looked at', 'if exist "%~dp0off.txt" (', 'if exist "%~dp0off_never.txt" (', 'bat_off', 'off.txt: says so'),
    @('the window stays open (exit /b)', "ping -n 11 127.0.0.1 >nul`r`nexit`r`n", "ping -n 11 127.0.0.1 >nul`r`nexit /b`r`n", 'bat_off', 'off.txt: says so'),
    @('the engine is not looked for', 'if not exist "%~dp0bin\llama-server.exe" goto absent', 'rem', 'bat_no_engine', 'no engine:'),
    @('the 4B is not looked for', 'set HAS4=0', 'set HAS4=1', 'bat_no_model', 'no 4B, the 8B not asked for'),
    @('without the 4B nothing is started', 'if "%HAS4%%HAS8%"=="00" goto absent', 'if "%HAS4%"=="0" goto absent', 'bat_8', 'no 4B, the 8B asked for')
  )
  $mutantJobs = @()
  foreach ($mutant in $mutants) {
    $isBat = $mutant[3] -like 'bat_*'
    $baseText = if ($isBat) { $sourceBat } else { $source08 }
    $mutantCase = @(($Cases + $BatCases) | Where-Object { $_.Key -eq $mutant[3] })[0]
    $spoiled = $baseText
    try { for ($i = 0; $i -lt @($mutant[1]).Count; $i++) { $spoiled = Edit-Text $spoiled @($mutant[1])[$i] @($mutant[2])[$i] } } catch { Check "mutant '$($mutant[0])': $($_.Exception.Message)" $false; continue }
    if ($isBat) { $job = New-BatJob $mutantCase $spoiled } else {
      $mutantErrors = $null
      [void][Management.Automation.Language.Parser]::ParseInput($spoiled, [ref]$null, [ref]$mutantErrors)
      if ($mutantErrors.Count -gt 0) { Check "mutant '$($mutant[0])' parses" $false; continue }
      $job = New-Job $mutantCase $spoiled 60
    }
    $job.Mutant = $mutant
    $mutantJobs += $job
  }
  Invoke-Jobs $mutantJobs
  foreach ($job in $mutantJobs) {
    $failedChecks = @($job.Ctx.Found | Where-Object { -not $_.Ok } | ForEach-Object { $_.Title })
    $named = @($failedChecks | Where-Object { $_.Contains($job.Mutant[4]) })
    $lateRuns = @($failedChecks | Where-Object { $_ -like '*: the run ended in *' })
    $caught = ($named.Count -gt 0) -and ($lateRuns.Count -eq 0)
    Check "mutant '$($job.Mutant[0])' caught by '$($job.Mutant[4])' ($($job.Case.Key))$(if (-not $caught) { ' - failed instead: ' + ($failedChecks -join ' || ') })" $caught
  }

  "== Mutants of step 34: the named check must fail"
  $mutants34 = @(
    @('-Undo leaves the mark', '[IO.File]::Delete($OffFile)', '', 'step 34 -Undo: no mark'),
    @('no folder llm is no failure', 'if (-not [IO.Directory]::Exists($LlmDir))', 'if ($false)', 'step 34 without the folder llm')
  )
  foreach ($mutant in $mutants34) {
    $count = ([regex]::Matches($source34, [regex]::Escape($mutant[1]))).Count
    if ($count -ne 1) { Check "mutant '$($mutant[0])': its place is in the file once (found $count)" $false; continue }
    $named = @(Get-Checks34 ($source34.Replace($mutant[1], $mutant[2])) | Where-Object { (-not $_.Ok) -and $_.Title.Contains($mutant[3]) })
    Check "mutant '$($mutant[0])' caught by '$($mutant[3])'" ($named.Count -gt 0)
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))" $false
} finally {
  if ($Files) { $Files.Stop() }
  for ($attempt = 1; $attempt -le 10; $attempt++) {
    try { [IO.Directory]::Delete($TempRoot, $true); break } catch { if ($attempt -eq 10) { "  (could not remove $TempRoot - $($_.Exception.Message))" } else { Start-Sleep -Milliseconds 300 } }
  }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "LLM STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"LLM STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
