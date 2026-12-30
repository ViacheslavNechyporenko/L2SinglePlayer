# Harness of step 36 (setup\36_geodata_get.ps1 - the maps), step 37 (setup\37_client_get.ps1 - the game client, or a link to the client
# of the player) and what they share (setup\36_download_lib.ps1), ADR-2012. Real runs on copies in small temporary projects, never on
# this project and never on a real client.
#  - No internet: in every copy the address of the Google Drive is replaced with a small file server of this harness on 127.0.0.1 (it
#    can answer with a page, refuse, spoil a file, stop in the middle); the archives are small fakes, their sizes and sums are written
#    into the copy; the harness checks that no other address is left in it.
#  - The client is a fake one: Fire.dll, interface.xdat, nwindow.dll, Localization.ini are built here so that the real steps 22, 13, 26
#    (copies of them) know them, change them and put them back. A "game" is a sleeping program with a name of its own in every copy:
#    a real L2.exe of this PC, or a game of another case, changes nothing. 7-Zip and WinRAR are fakes too, never the ones of this PC.
#  - Runs as the launcher does it: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy>, input closed; four at a
#    time and not more. A case may do something in the middle of a run (Events): kill the step, free a held file.
#  - A rule is proven by a "mutant": a copy with that rule taken back. The mutant names the check that must fail on it; a copy that does
#    not parse or a run that did not end in time does not count.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line CLIENT GEODATA STEP TEST ALL OK (N) (exit 0) or CLIENT GEODATA STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\ClientGeodataStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupSrc = Join-Path $ProjectRoot 'setup'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Ascii = New-Object Text.ASCIIEncoding
$NoMark = New-Object Text.UTF8Encoding($false)
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('client_geo_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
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
  param([string]$title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}

# ---------------------------------------------------------------- the file server and the fake programs
$FileServerCode = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
public class L2DriveServer
{
	public readonly Dictionary<string, byte[]> Files = new Dictionary<string, byte[]>();
	public readonly Dictionary<string, string> Modes = new Dictionary<string, string>();
	readonly Dictionary<string, int> _asked = new Dictionary<string, int>();
	readonly List<string> _log = new List<string>();
	readonly TcpListener _listener = new TcpListener(IPAddress.Loopback, 0);
	public int Port;
	const string Page = "<!DOCTYPE html><html><head><title>Google Drive - Quota exceeded</title></head><body>Sorry, you can't view or download this file at this time.</body></html>";
	public void Start()
	{
		_listener.Start(64);
		Port = ((IPEndPoint) _listener.LocalEndpoint).Port;
		Thread t = new Thread(Loop);
		t.IsBackground = true;
		t.Start();
	}
	public void Stop() { _listener.Stop(); }
	// The first byte of every request with this key.
	public int[] Asked(string key) { List<int> from = new List<int>(); lock (_log) { foreach (string s in _log) if (s.StartsWith(key + "|")) from.Add(int.Parse(s.Split('|')[1])); } return from.ToArray(); }
	public void Forget(string key) { lock (_log) { _log.RemoveAll(delegate(string s) { return s.StartsWith(key + "|"); }); _asked.Remove(key); } }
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
		string key = lines[0].Split(' ')[1].Trim('/').Split('/')[0];
		int from = 0;
		foreach (string l in lines) { if (l.ToLowerInvariant().StartsWith("range: bytes=")) from = int.Parse(l.Substring(13).Split('-')[0]); }
		string mode;
		int nth;
		byte[] data;
		lock (_log)
		{
			_log.Add(key + "|" + from);
			_asked.TryGetValue(key, out nth);
			_asked[key] = nth + 1;
			Modes.TryGetValue(key, out mode);
			Files.TryGetValue(key, out data);
		}
		if (mode == null) mode = "";
		string type = "application/octet-stream";
		if (mode == "drop") return;
		// The file is behind a redirect to http.
		if ((mode == "redir") && (lines[0].IndexOf("/again") < 0)) { Send(s, "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + Port + "/" + key + "/again\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return; }
		if (mode.StartsWith("code")) { byte[] no = Encoding.ASCII.GetBytes(Page); Send(s, "HTTP/1.1 " + mode.Substring(4) + " No\r\nContent-Type: text/html\r\nContent-Length: " + no.Length + "\r\nConnection: close\r\n\r\n"); s.Write(no, 0, no.Length); return; }
		if (mode.StartsWith("page") || (mode == "json") || ((mode == "piece_page") && (nth > 0)))
		{
			// page - 200 for any request; json - the same with another type; page206 - words without a tag as "the rest", told by the type;
			// page206raw - a page as "the rest" with the type of a file, told by its first bytes
			byte[] page = Encoding.ASCII.GetBytes((mode == "page206") ? "Quota exceeded" + new string('.', 4000) : (mode == "json") ? "{\"error\":\"quota\"}" : Page);
			bool rest = mode.StartsWith("page206");
			Send(s, (rest ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + (data.Length - 1) + "/" + data.Length + "\r\n" : "HTTP/1.1 200 OK\r\n") + "Content-Type: " + ((mode == "page206raw") ? type : (mode == "json") ? "application/json" : "text/html; charset=utf-8") + "\r\nContent-Length: " + page.Length + "\r\nConnection: close\r\n\r\n");
			s.Write(page, 0, page.Length);
			return;
		}
		if ((mode == "bad") || ((mode == "badonce") && (nth == 0))) { data = (byte[]) data.Clone(); data[data.Length / 2] ^= 0x55; }
		if (mode == "long") { byte[] more = new byte[data.Length + 5000]; data.CopyTo(more, 0); data = more; }
		if (mode == "norange") from = 0;
		int left = Math.Max(0, data.Length - from);
		int send = left;
		if ((mode == "pieces") || (mode == "piece_page")) send = Math.Min(left, data.Length / 4 + 1);
		if ((mode == "slow") && (nth == 0)) send = left / 2;
		Send(s, (from > 0 ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + (data.Length - 1) + "/" + data.Length + "\r\n" : "HTTP/1.1 200 OK\r\n") + "Content-Type: " + type + "\r\nContent-Length: " + left + "\r\nConnection: close\r\n\r\n");
		s.Write(data, from, send);
		s.Flush();
		if ((mode == "slow") && (nth == 0)) Thread.Sleep(30000);
	}
	static void Send(NetworkStream s, string text) { byte[] t = Encoding.ASCII.GetBytes(text); s.Write(t, 0, t.Length); s.Flush(); }
}
'@
# tar.exe, 7z.exe or UnRAR.exe of a copy; what it does is in <name>.txt beside it: fail; slow - unpacks as asked, then does not end;
# drip - a little more in the folder again and again for 8 s, then unpacks as asked;
# 7z - the words of 7-Zip done by the tar of Windows; payload - unpacks payload.zip beside it whatever the archive is.
$FakeToolCode = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;
static class FakeTool
{
	static int Main(string[] a)
	{
		string dir = AppDomain.CurrentDomain.BaseDirectory, name = Path.GetFileNameWithoutExtension(Process.GetCurrentProcess().MainModule.FileName).ToLowerInvariant();
		File.AppendAllText(Path.Combine(dir, "asked.txt"), name + " " + string.Join(" ", a) + "\r\n");
		string mode = File.ReadAllText(Path.Combine(dir, name + ".txt")).Trim();
		if (mode == "fail") { Console.Error.WriteLine(name + ": fake reason"); return 2; }
		List<string> words = new List<string>();
		if (mode == "drip") for (int i = 0; i < 10; i++) { File.AppendAllText("drip.txt", "x"); Thread.Sleep(800); }
		if ((mode == "slow") || (mode == "drip")) words.AddRange(a);
		else if (mode == "payload") words.AddRange(new string[] { "-x", "-f", Path.Combine(dir, "payload.zip") });
		else
		{
			bool named = false;
			for (int i = 1; i < a.Length; i++)
			{
				if ((a[i] == "-y") || (a[i] == "-bd")) continue;
				if (a[i] == "-r") { words.Add("--include"); words.Add(a[++i]); }
				else if (a[i].StartsWith("-x!")) { words.Add("--exclude"); words.Add(a[i].Substring(3).Replace('\\', '/')); }
				else if (!named) { named = true; words.Insert(0, a[i].Replace('\\', '/')); words.Insert(0, "-f"); words.Insert(0, "-x"); }
				else return 7;
			}
		}
		ProcessStartInfo info = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "tar.exe"), "\"" + string.Join("\" \"", words.ToArray()) + "\"");
		info.UseShellExecute = false;
		Process tar = Process.Start(info);
		tar.WaitForExit();
		if (mode == "slow") Thread.Sleep(60000);
		return tar.ExitCode;
	}
}
'@
$FakeGameCode = 'static class FakeGame { static void Main() { System.Threading.Thread.Sleep(90000); } }'

# ---------------------------------------------------------------- the pinned facts (a copy of the contract, not read from the steps)
$Pins = @{
  '36' = @{ Name = 'geodata_src.rar'; DriveId = '12D59GX2z7BvaEJcSuGo0UPlejv6ngam3'; Size = '278218177'; Sha = 'bd9e287c9313bbd6d1d25e5b463bbb5b1d6c8d55b0b52246b3b0720fc0d3f697' }
  '37' = @{ Name = 'client.zip'; DriveId = '1ar-RXRWwuBLjwFNstdfhooSIVt57WYr6'; Size = '3949922537'; Sha = '4a4c6ecd754b805f4e1588a14dfd529d3d06aa924e14d3b0afa1948d2c8792f6' }
}
$SourceFiles = @{ lib = '36_download_lib.ps1'; '36' = '36_geodata_get.ps1'; '37' = '37_client_get.ps1'; '22' = '22_client_fire_dll.ps1'; pe = '22_client_fire_pe.ps1'; '13' = '13_board_window.ps1'; '26' = '26_client_ru.ps1'; ru = '26_client_ru_state.ps1' }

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
function Set-FileBytes([string]$path, [byte[]]$data) { [void][IO.Directory]::CreateDirectory((Split-Path -Parent $path)); [IO.File]::WriteAllBytes($path, $data) }
function Set-FileText([string]$path, [string]$text) { Set-FileBytes $path ($Ascii.GetBytes($text)) }
$Random = New-Object Random 36
function New-Noise([int]$size) { $noise = New-Object byte[] $size; $Random.NextBytes($noise); return ,$noise }
function Get-Half([byte[]]$data) { $piece = New-Object byte[] ([int][math]::Floor($data.Length / 2)); [Array]::Copy($data, $piece, $piece.Length); return ,$piece }
# Exactly one place of the text replaced; otherwise the harness is out of date.
function Edit-Text([string]$text, [string]$old, [string]$new) {
  $count = ([regex]::Matches($text, [regex]::Escape($old))).Count
  if ($count -ne 1) { throw "the harness looks for one place in the file and found ${count}: $old" }
  return $text.Replace($old, $new)
}

# ---------------------------------------------------------------- the fake archives
# A zip: name -> bytes. The name of the archive says .rar, tar.exe looks at the bytes.
function New-Pack($entries) {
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
$MapNames = @(foreach ($x in 16..26) { foreach ($y in 10..25) { "${x}_$y.l2j" } }) | Select-Object -First 139
function New-MapSet([string[]]$names) {
  $entries = [ordered]@{ 'geodata/readme.txt' = $Ascii.GetBytes('not a map') }
  foreach ($name in $names) { $entries["geodata/$name"] = $Ascii.GetBytes("fresh $name $($name.GetHashCode()) 0123456789") }
  return $entries
}

# Fire.dll: a PE32 file with one section and the imports KERNEL32.dll and nosleep.dll.
function New-FireDll {
  $dll = New-Object byte[] 0x800
  $put = { param([int]$at, [uint32]$number) [Array]::Copy([BitConverter]::GetBytes($number), 0, $dll, $at, 4) }
  $say = { param([int]$at, [string]$word) [Array]::Copy($Ascii.GetBytes($word), 0, $dll, $at, $word.Length) }
  & $say 0 'MZ'; & $put 0x3C 0x80; & $say 0x80 'PE'
  & $put 0x84 0x1014C                       # i386, one section
  & $put 0x94 0x210200E0                    # the optional header has 0xE0 bytes, a DLL
  & $put 0x98 0x10B; & $put 0xB4 0x10000000; & $put 0xF4 16
  & $put 0x100 0x1000; & $put 0x104 60      # the import directory: two entries and the end mark
  & $say 0x178 '.rdata'; & $put 0x180 0x400; & $put 0x184 0x1000; & $put 0x188 0x400; & $put 0x18C 0x400; & $put 0x19C 0x40000040
  $entryNo = 0
  foreach ($import in @(@('KERNEL32.dll', 'Sleep'), @('nosleep.dll', 'DllEntryPoint'))) {
    $base = 0x100 + 0x80 * $entryNo
    $entryAt = 0x400 + 20 * $entryNo
    & $put $entryAt (0x1000 + $base); & $put ($entryAt + 12) (0x1000 + $base + 0x20); & $put ($entryAt + 16) (0x1000 + $base + 0x10)
    foreach ($listAt in $base, ($base + 0x10)) { & $put (0x400 + $listAt) (0x1000 + $base + 0x40) }
    & $say (0x400 + $base + 0x20) $import[0]
    & $say (0x400 + $base + 0x42) $import[1]
    $entryNo++
  }
  & $say 0x700 'the rest of the library'
  return ,$dll
}
# interface.xdat with the window of the board: its own numbers, or changed as step 13 does (1000 x 760).
function New-Xdat([bool]$big) {
  $xdat = New-Object byte[] 534267
  foreach ($mark in @(4225, 'BoardWnd'), @(4775, 'texBackBottom'), @(4909, 'L2UI_CH3.BoardWnd.board_back2'), @(5225, 'HtmlViewer')) {
    $xdat[$mark[0]] = [byte]($mark[1].Length + 1)
    [Array]::Copy($Ascii.GetBytes($mark[1]), 0, $xdat, $mark[0] + 1, $mark[1].Length)
  }
  $numbers = if ($big) { @(1000, 760, 1000, 712, 0, 987, 704) } else { @(646, 530, 646, 482, 1, 633, 474) }
  $places = @(4289, 4293, 4853, 4857, 4940, 5300, 5304)
  for ($i = 0; $i -lt 7; $i++) { [Array]::Copy([BitConverter]::GetBytes([int]$numbers[$i]), 0, $xdat, $places[$i], 4) }
  if ($big) { [Array]::Copy([BitConverter]::GetBytes([single]646), 0, $xdat, 4956, 4); [Array]::Copy([BitConverter]::GetBytes([single]482), 0, $xdat, 4960, 4) }
  return ,$xdat
}
$CrcCode = 'public static class ClientStepCrc { public static uint Of(byte[] d, int n) { uint c = 0xFFFFFFFFu; for (int i = 0; i < n; i++) { c ^= d[i]; for (int k = 0; k < 8; k++) c = ((c & 1) != 0) ? ((c >> 1) ^ 0xEDB88320u) : (c >> 1); } return ~c; } }'
# Localization.ini in the format Lineage2Ver111.
function New-LocalIni([string]$letter) {
  $second = if ($letter -eq 'e') { 'LargeFont' } else { 'SmallFont' }
  $body = $Ascii.GetBytes((@('[English]', "English_Font=L2Font-$letter.SmallFont-$letter", "English_Glyph=SmallFont-$letter.gly", "English_Font2=L2Font-$letter.$second-$letter", "English_Glyph2=$second-$letter.gly", '') -join "`r`n"))
  for ($i = 0; $i -lt $body.Length; $i++) { $body[$i] = $body[$i] -bxor 0xAC }
  $made = [byte[]]([Text.Encoding]::Unicode.GetBytes('Lineage2Ver111') + $body + (New-Object byte[] 20))
  [Array]::Copy([BitConverter]::GetBytes([ClientStepCrc]::Of($made, $made.Length - 20)), 0, $made, $made.Length - 8, 4)
  return ,$made
}
function New-Nwindow([byte[]]$filter) {
  $dll = New-Object byte[] (0x18FCB + 300)
  (New-Object Random 26).NextBytes($dll)
  [Array]::Copy([byte[]](@(0x81, 0xFB) + $filter), 0, $dll, 0x18FCB - 2, 6)
  return ,$dll
}
# The place of the windows, with letters that are no ASCII (C0 C1) and a window that is not of step 13.
$WinInfo = [byte[]]($Ascii.GetBytes("[BoardWnd]`r`nposX=7`r`nposY=9`r`n[ChatWnd]`r`nname=") + @(0xC0, 0xC1, 0x98) + $Ascii.GetBytes("`r`nposX=3`r`n"))
# The files of a client: stock as a player may have it, or as the archive of the author has it (the board and the chat changed already).
function New-ClientSet([bool]$ofAuthor) {
  $set = [ordered]@{
    'system/L2.exe' = $Ascii.GetBytes('MZ the game'); 'system/Fire.dll' = $FireDll; 'system/WindowsInfo.ini' = $WinInfo
    'system/Option.ini' = $Ascii.GetBytes("[Video]`r`nGamePlayViewportX=1920`r`nGamePlayViewportY=1044`r`n")
    'system/interface.xdat' = $(if ($ofAuthor) { $XdatBig } else { $XdatOwn }); 'system/nwindow.dll' = $(if ($ofAuthor) { $NwPatched } else { $NwStock })
    'system/Localization.ini' = $(if ($ofAuthor) { $IniRu } else { $IniStock }); 'systextures/l2font-r.utx' = $Ascii.GetBytes('the texture'); 'maps/16_10.unr' = $Ascii.GetBytes('a place')
  }
  if ($ofAuthor) {
    $set['system/SmallFont-r.gly'] = $Ascii.GetBytes('table SmallFont-r.gly'); $set['system/LargeFont-r.gly'] = $Ascii.GetBytes('table LargeFont-r.gly')
    $set['backups/board/interface.xdat'] = $XdatOwn; $set['backups/ru_font/nwindow.dll'] = $NwStock; $set['backups/ru_font/Localization.ini'] = $IniStock
  }
  return $set
}
function Set-Client([string]$dir, $set) { foreach ($rel in $set.Keys) { Set-FileBytes (Join-Path $dir $rel.Replace('/', '\')) $set[$rel] } }

# ---------------------------------------------------------------- the words of the checks
# " ", three Cyrillic letters, " it's" and, where the steps 13, 22, 26 do not run, " [x]".
$OddName = ' ' + [regex]::Unescape('\u0436\u0444\u044b') + " it's"
$HandOf = @{ '36' = 'geodata_src\geodata_src.rar'; '37' = 'client.zip' }
$FixLines = @('Fix 22: done', 'Fix 13: done', 'Fix 26: done')

function Note($c, [string]$title, [bool]$ok) { $c.Found.Add([pscustomobject]@{ Title = "$($c.Key): $title"; Ok = $ok }) }
function Note-Good($c, $r) {
  Note $c "$($r.Tag)code 0, the last line of the log is SETUP $($c.Step) FINISHED (code $($r.Code), '$($r.End)')" (($r.Code -eq 0) -and ($r.End -ceq "SETUP $($c.Step) FINISHED"))
}
# The bad end: the reason, and it stands on one line.
function Note-Bad($c, $r, [string]$like) { Note $c "$($r.Tag)code 1, the last line is FAILED with the reason (code $($r.Code), '$($r.End)')" (($r.Code -eq 1) -and ($r.End -clike "SETUP $($c.Step) FAILED: $like")) }
function Test-FileIs([string]$path, [byte[]]$want) { return ([IO.File]::Exists($path) -and ((Get-Sha ([IO.File]::ReadAllBytes($path))) -eq (Get-Sha $want))) }
# Do the lines of the log hold these ones, in this order.
function Test-Lines($r, [string[]]$want) {
  $at = 0
  foreach ($line in $r.Lines) { if (($at -lt $want.Count) -and ($line -ceq $want[$at])) { $at++ } }
  return ($at -eq $want.Count)
}
# How many of the 139 maps of the server are the fresh ones.
function Get-FreshCount($c) { return @($MapNames | Where-Object { (Get-LiveText "$($c.Maps)\$_") -like "fresh $_ *" }).Count }
function Test-NoLeftovers($c) { return ((-not [IO.File]::Exists($c.Part)) -and (-not [IO.File]::Exists($c.Got)) -and (@(Get-ChildItem -LiteralPath "$($c.Dir)\backup\download" -Force -ErrorAction SilentlyContinue).Count -eq 0)) }
function Note-Maps($c, $r) {
  Note-Good $c $r
  $fresh = Get-FreshCount $c
  Note $c "$($r.Tag)all 139 maps are in the folder of the server, the line Maps: 139 ($fresh)" (($fresh -eq 139) -and (Test-Lines $r @('Maps: 139')))
  Note $c "$($r.Tag)nothing is left in backup\download" (Test-NoLeftovers $c)
}
# What is in a client now: every file with its sum and every folder, the copies and the settings too - nothing is left out.
function Get-Shot([string]$dir) {
  $rows = foreach ($thing in @(Get-ChildItem -LiteralPath $dir -Recurse -Force | Sort-Object FullName)) {
    $rel = $thing.FullName.Substring($dir.Length + 1)
    if ($thing.PSIsContainer) { "$rel\" } else { "$rel $(Get-Sha ([IO.File]::ReadAllBytes($thing.FullName)))" }
  }
  return (@($rows) -join "`n")
}
# What differs between two shots, for the title of a failed check.
function Get-ShotDiff([string]$was, [string]$is) {
  $wasRows = $was -split "`n"; $isRows = $is -split "`n"
  $diff = @($wasRows | Where-Object { $isRows -cnotcontains $_ } | ForEach-Object { "- $(($_ -split ' [0-9a-f]{64}$')[0])" }) + @($isRows | Where-Object { $wasRows -cnotcontains $_ } | ForEach-Object { "+ $(($_ -split ' [0-9a-f]{64}$')[0])" })
  if ($diff.Count -eq 0) { return '' }
  return " ($((@($diff | Select-Object -First 8)) -join ', '))"
}
function Test-Link([string]$path) { $found = Get-Item -LiteralPath $path -Force -ErrorAction SilentlyContinue; return [bool]($found -and ($found.LinkType -eq 'Junction')) }
function New-Link([string]$path, [string]$target) { [void](New-Item -ItemType Junction -Path $path -Target ([Management.Automation.WildcardPattern]::Escape($target))) }
function Note-Linked($c, $r, [string[]]$fixes) {
  Note-Good $c $r
  $target = if (Test-Link $c.Client) { "$(@((Get-Item -LiteralPath $c.Client -Force).Target)[0])" } else { 'no link' }
  Note $c "$($r.Tag)client is a link to the folder of the player ($target)" ($target -ceq $c.Own)
  Note $c "$($r.Tag)the lines for the launcher: own, $($fixes -join ', ') ($(@($r.Lines | Where-Object { $_ -like 'Fix*' }) -join ', '))" (Test-Lines $r (@("Client: own $($c.Own)") + $fixes))
}
function Note-Forgotten($c, $r) {
  Note-Good $c $r
  Note $c "$($r.Tag)the link is gone, the record too" ((-not (Test-Path -LiteralPath $c.Client)) -and (-not [IO.File]::Exists($c.Record)))
  Note-Same $c $r
}
# The folder of the player, whole: every file, every folder, nothing more and nothing less.
function Note-Same($c, $r) {
  $is = Get-Shot $c.Own
  Note $c "$($r.Tag)the folder of the player is byte for byte as it was, no file more$(Get-ShotDiff $c.Shot $is)" ($is -ceq $c.Shot)
}
# Stops the step where a copy of it was told to wait ($StopHere): the place is reached when here.txt is there.
$StopHere = "if ([IO.File]::Exists((Join-Path `$Root 'sleep.txt'))) { [IO.File]::WriteAllText((Join-Path `$Root 'here.txt'), 'x'); Start-Sleep -Seconds 60 }"
$KillHere = @(, @{ When = { param($c, $job) [IO.File]::Exists("$($c.Dir)\here.txt") }; Do = { param($c, $job) Stop-Tree $job.Proc } })
$PrepStop = { param($c) Add-Own $c 'game' (New-ClientSet $false); Set-FileText "$($c.Dir)\sleep.txt" 'x' }
$GoOn = { param($c) [IO.File]::Delete("$($c.Dir)\sleep.txt") }
$OwnArgs = { param($c) "-Own `"$($c.Own)`"" }
$OurCopies = 'backups\l2sp_own'
# The client of the player outside the project; $c.Shot - how it was.
function Add-Own($c, [string]$name, $set) { $c.Own = "$($c.Home)\$name"; Set-Client $c.Own $set; $c.Shot = Get-Shot $c.Own }
# A "game" runs from this folder (it may lie behind the link) until the end of the run.
function Start-Game($c, [string]$clientDir) {
  $gameExe = "$clientDir\system\$($c.GameName).exe"
  if (-not [IO.File]::Exists($gameExe)) { [IO.File]::WriteAllBytes($gameExe, $FakeGameExe) }
  $c.Held.Add((Start-Child $gameExe '' $TempRoot))
}
function Add-Tool($c, [string]$name, [string]$mode) { Set-FileBytes "$($c.Dir)\faketools\$name.exe" $FakeToolExe; Set-FileText "$($c.Dir)\faketools\$name.txt" $mode }
$FakeTar = @('lib', "`$toolPath = Join-Path `$SystemDir 'tar.exe'", "`$toolPath = Join-Path `$Root 'faketools\tar.exe'")
# Kills the step alone and looks whether the programs it started end with it; those that stay are stopped here.
function Stop-StepAlone($c, $job) {
  $kids = @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($job.Proc.Id)" | Where-Object { $_.Name -ne 'conhost.exe' })
  $job.Proc.Kill()
  $clock = [Diagnostics.Stopwatch]::StartNew()
  do {
    Start-Sleep -Milliseconds 100
    $alive = @($kids | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue })
  } while (($alive.Count -gt 0) -and ($clock.Elapsed.TotalSeconds -lt 3))
  Note $c "the step is killed: the program it runs ends together with it ($(@($kids | ForEach-Object { $_.Name }) -join ', '); left $($alive.Count))" (($kids.Count -ge 1) -and ($alive.Count -eq 0))
  foreach ($one in $alive) { try { $one.Kill() } catch { } }
}
$KillDownload = @(, @{ When = { param($c, $job) (Get-LiveLength $c.Part) -gt 1000 }; Do = { param($c, $job) Stop-StepAlone $c $job } })
$Killed = { param($c, $r) Note $c "the killed step wrote no end line ('$($r.End)')" (($r.Code -ne 0) -and ($r.End -notlike 'SETUP*')) }
function Get-Aside($c) { return @(Get-ChildItem -LiteralPath "$($c.Dir)\backup" -Directory -Force -ErrorAction SilentlyContinue | Where-Object { $_.Name -like 'client_old_*' }) }
# Held open so that Windows does not let it be replaced or renamed.
function Lock-File($c, [string]$path) { $c.Held.Add((New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read))) }
$FreeHeld = { param($c, $job) Start-Sleep -Milliseconds 700; Close-Held $c }

# Every file the fixes may write in the folder of a player.
$Guarded = @('system\Fire.dll', 'system\interface.xdat', 'system\WindowsInfo.ini', 'system\nwindow.dll', 'system\Localization.ini', 'system\SmallFont-r.gly', 'system\LargeFont-r.gly', 'systextures\l2font-r.utx')
# Key, Step, Args (text or a script), Pack (the archive), Net (what the server does), Folder (added to the name of the project), Edits
# (file, old, new of the copy), Prep before a run, Events (When, Do) in turn during the run, Look after it; More - the next runs in the
# same project, each with its own Args, Net, Prep, Events, Look.
$Cases = @(
  # ---------- step 36 and the shared part
  @{ Key = 'maps'; Step = '36'; Folder = "$OddName [x]"
    Prep = { param($c) Set-FileText "$($c.Maps)\16_10.l2j" 'old map'; Set-FileText "$($c.Maps)\readme of the player.txt" 'mine'; Set-FileText "$($c.Maps)\26_25.l2j" 'an old map that is not in the archive' }
    Look = { param($c, $r)
      Note-Maps $c $r
      Note $c 'the headers of the launcher are whole lines, in order' (Test-Lines $r @('== 1. Checks ==', '== 2. Download ==', '== 3. Unpack ==', '== 4. Install =='))
      Note $c 'the archive is asked once, from the first byte' (($r.Asked -join ',') -eq '0')
      Note $c 'other files of the folder of the server are not touched' (((Get-FileText "$($c.Maps)\readme of the player.txt") -eq 'mine') -and ((Get-FileText "$($c.Maps)\26_25.l2j") -like 'an old map*'))
      Note $c 'the one map that was another is counted in a NOTE' $r.Log.Contains('NOTE: 1 of the maps that were in the folder of the server differed')
      Note $c 'the mark of an unfinished installation is gone' (-not [IO.File]::Exists("$($c.Dir)\setup\logs\36_geodata_unfinished.txt"))
    } },
  @{ Key = 'hand'; Step = '36'
    Prep = { param($c) Set-FileBytes $c.Hand $c.Data }
    Look = { param($c, $r)
      Note-Maps $c $r
      Note $c 'the file of the player with the right sum: nothing is downloaded, the file stays' (($r.Asked.Count -eq 0) -and (Test-FileIs $c.Hand $c.Data))
    }
    More = @(@{ Prep = { param($c) foreach ($name in $MapNames) { (New-Object IO.FileInfo("$($c.Maps)\$name")).IsReadOnly = $true } }
        Look = { param($c, $r) Note-Maps $c $r; Note $c 'the same maps once more: not written again, no NOTE about replaced ones' (-not $r.Log.Contains('NOTE:')); foreach ($name in $MapNames) { (New-Object IO.FileInfo("$($c.Maps)\$name")).IsReadOnly = $false } } }) },
  @{ Key = 'no_curl'; Step = '36'; Edits = @(, @('lib', "Join-Path `$SystemDir 'curl.exe'", "Join-Path `$Root 'nowhere\curl.exe'"))
    Look = { param($c, $r) Note-Bad $c $r 'this Windows has no curl.exe (*). Download the file in a browser from https://drive.google.com/file/d/12D59GX2z7BvaEJcSuGo0UPlejv6ngam3/view, save it as geodata_src\geodata_src.rar in the project folder and run this step again.'; Note $c 'no curl.exe of Windows: another one is not looked for' ($r.Asked.Count -eq 0) } },
  @{ Key = 'curl_rc'; Step = '36'; Env = 'CURL_HOME'
    Prep = { param($c) foreach ($name in '.curlrc', '_curlrc') { Set-FileText "$($c.Home)\$name" "proxy = `"http://127.0.0.1:1`"`r`n" } }
    Look = { param($c, $r) Note-Maps $c $r } },
  @{ Key = 'redirect'; Step = '36'; Net = 'redir'
    Look = { param($c, $r) Note-Bad $c $r 'cannot download geodata_src.rar: *'; Note $c 'a redirect to http is not followed' ((Get-FreshCount $c) -eq 0) } },
  @{ Key = 'unpack_slow'; Step = '36'; Edits = @($FakeTar, @('lib', '$UnpackIdleSec = 600 ', '$UnpackIdleSec = 3 '))
    Prep = { param($c) Add-Tool $c 'tar' 'slow'; Add-Tool $c '7z' '7z' }
    Look = { param($c, $r)
      Note-Maps $c $r
      Note $c 'tar unpacks and does not end: it is stopped, 7-Zip does it' $r.Log.Contains('NOTE: tar.exe did not unpack the archive: it did not end and unpacked nothing new in 3 s and was stopped')
      Note $c 'the stopped program is not left behind' (@(Get-Process -Name 'tar' -ErrorAction SilentlyContinue | Where-Object { "$($_.Path)" -like "$($c.Dir)\*" }).Count -eq 0)
    } },
  @{ Key = 'unpack_drip'; Step = '36'; Edits = @($FakeTar, @('lib', '$UnpackIdleSec = 600 ', '$UnpackIdleSec = 4 '))
    Prep = { param($c) Add-Tool $c 'tar' 'drip' }
    Look = { param($c, $r) Note-Maps $c $r; Note $c 'a slow unpacking is not stopped while the folder grows' (-not $r.Log.Contains('was stopped')) } },
  @{ Key = 'hand_other'; Step = '36'
    Prep = { param($c) Set-FileText $c.Hand 'another archive' }
    Look = { param($c, $r)
      Note-Maps $c $r
      Note $c 'another file of the player: a NOTE, left alone, the right one is downloaded' ($r.Log.Contains('NOTE: geodata_src\geodata_src.rar in the project folder is another file (15 bytes') -and ($r.Asked.Count -eq 1) -and ((Get-FileText $c.Hand) -eq 'another archive'))
    } },
  @{ Key = 'hand_spoiled'; Step = '36'
    Prep = { param($c) $spoiled = [byte[]]$c.Data.Clone(); $spoiled[3000] = $spoiled[3000] -bxor 1; Set-FileBytes $c.Hand $spoiled }
    Look = { param($c, $r)
      Note-Maps $c $r
      Note $c 'a file of the player of the right size with a wrong sum: a NOTE, the right one is downloaded' ($r.Log.Contains('or a spoiled one (its SHA-256 is wrong)') -and ($r.Asked.Count -eq 1) -and [IO.File]::Exists($c.Hand))
    } },
  @{ Key = 'pieces'; Step = '36'; Net = 'pieces'
    Look = { param($c, $r) Note-Maps $c $r; Note $c "the download goes on from the same place while the file grows ($($r.Asked -join ','))" (($r.Asked.Count -ge 4) -and ($r.Asked[0] -eq 0) -and ($r.Asked[1] -gt 0) -and ($r.Asked[-1] -gt $r.Asked[1])) } },
  @{ Key = 'norange'; Step = '36'; Net = 'norange'
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r) Note-Maps $c $r; Note $c "a server that cannot go on from the middle: once more from the beginning ($($r.Asked -join ','))" ($r.Asked[-1] -eq 0) } },
  @{ Key = 'junk_part'; Step = '36'
    Prep = { param($c) Set-FileText $c.Part '<html>a page saved by an old version' }
    Look = { param($c, $r) Note-Maps $c $r; Note $c 'a .part that is no archive is not gone on with' (($r.Asked -join ',') -eq '0') } },
  @{ Key = 'long_part'; Step = '36'
    Prep = { param($c) Set-FileBytes $c.Part ([byte[]]($c.Data + (New-Noise 300))) }
    Look = { param($c, $r) Note-Maps $c $r; Note $c 'a .part longer than the file is deleted' (($r.Asked -join ',') -eq '0') } },
  @{ Key = 'long'; Step = '36'; Net = 'long'
    Look = { param($c, $r) Note-Bad $c $r 'cannot download geodata_src.rar: the server gives another file (*'; Note $c 'another file is not installed' ((Get-FreshCount $c) -eq 0) } },
  @{ Key = 'bad_once'; Step = '36'; Net = 'badonce'
    Look = { param($c, $r) Note-Maps $c $r; Note $c "a wrong sum: one more download from the beginning ($($r.Asked -join ','))" ((($r.Asked -join ',') -eq '0,0') -and $r.Log.Contains('WARNING: the downloaded geodata_src.rar is spoiled')) } },
  @{ Key = 'bad_twice'; Step = '36'; Net = 'bad'
    Look = { param($c, $r)
      Note-Bad $c $r 'the downloaded geodata_src.rar is not the pinned file twice in a row *'
      Note $c 'a wrong sum twice: two downloads, nothing stays and nothing is installed' (($r.Asked.Count -eq 2) -and (Test-NoLeftovers $c) -and ((Get-FreshCount $c) -eq 0))
    } },
  @{ Key = 'page'; Step = '36'; Net = 'page'
    Look = { param($c, $r)
      Note-Bad $c $r 'Google Drive did not give the file geodata_src.rar: it answered with a web page instead of the file*'
      Note $c 'the reason names the page of the file and the place for the browser' ($r.End.Contains('https://drive.google.com/file/d/12D59GX2z7BvaEJcSuGo0UPlejv6ngam3/view') -and $r.End.Contains('save it as geodata_src\geodata_src.rar in the project folder'))
      Note $c 'the page is not kept as a part, three tries' ((-not [IO.File]::Exists($c.Part)) -and ($r.Asked.Count -eq 3))
    } },
  @{ Key = 'page_later'; Step = '36'; Net = 'page'
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r)
      Note-Bad $c $r 'Google Drive did not give the file geodata_src.rar: *(it goes on from *the part is kept)*'
      Note $c 'a page instead of the rest: the good part stays byte for byte' (Test-FileIs $c.Part (Get-Half $c.Data))
    }
    More = @(@{ Net = ''; Look = { param($c, $r) Note-Maps $c $r; Note $c 'the next run goes on from that part' (($r.Asked -join ',') -eq "$((Get-Half $c.Data).Length)") } }) },
  @{ Key = 'piece_page'; Step = '36'; Net = 'piece_page'
    Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file *'; Note $c 'a piece, then pages: the piece stays' ((Get-LiveLength $c.Part) -eq ([math]::Floor($c.Data.Length / 4) + 1)) } },
  @{ Key = 'page206'; Step = '36'; Net = 'page206'
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file *'; Note $c 'a page written after the good part is cut off again' (Test-FileIs $c.Part (Get-Half $c.Data)) } },
  @{ Key = 'page206raw'; Step = '36'; Net = 'page206raw'
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file *'; Note $c 'the same when the page is called a file: told by its first bytes' (Test-FileIs $c.Part (Get-Half $c.Data)) } },
  @{ Key = 'page_json'; Step = '36'; Net = 'json'
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file *'; Note $c 'an answer of any other type instead of the rest: the good part stays' (Test-FileIs $c.Part (Get-Half $c.Data)) } },
  @{ Key = 'refused'; Step = '36'; Net = 'code403'
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file geodata_src.rar: it answered with the code 403*'; Note $c 'refused with 403: the good part stays' (Test-FileIs $c.Part (Get-Half $c.Data)) }
    More = @(
      @{ Net = 'code404'; Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file geodata_src.rar: it answered with the code 404*' } },
      @{ Net = 'code429'; Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file geodata_src.rar: it answered with the code 429*' } },
      @{ Net = 'code500'; Look = { param($c, $r) Note-Bad $c $r 'cannot download geodata_src.rar: *Check the internet connection*' } }) },
  @{ Key = 'no_net'; Step = '36'; Net = 'drop'
    Look = { param($c, $r) Note-Bad $c $r 'cannot download geodata_src.rar: *Check the internet connection and run this step again (nothing is downloaded yet).' } },
  @{ Key = 'no_space'; Step = '36'
    Edits = @(, @('lib', 'function Get-FreeBytes { return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace }', 'function Get-FreeBytes { return [long]100 }'))
    Look = { param($c, $r) Note-Bad $c $r 'not enough space on the disk *Nothing was downloaded.'; Note $c 'not one byte is asked' ($r.Asked.Count -eq 0) } },
  @{ Key = 'part_space'; Step = '36'
    Edits = @(, @('lib', 'function Get-FreeBytes { return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace }', 'function Get-FreeBytes { return [long]$Archive.Size + $UnpackedBytes + $ReserveBytes - (Get-Length "$ArchivePath.part") }'))
    Prep = { param($c) Set-FileBytes $c.Part (Get-Half $c.Data) }
    Look = { param($c, $r) Note-Maps $c $r } },
  @{ Key = 'no_server'; Step = '36'; NoServer = $true
    Look = { param($c, $r) Note-Bad $c $r 'there is no server here (*Nothing was downloaded.'; Note $c 'no server: nothing is asked, no folder of a server is made' (($r.Asked.Count -eq 0) -and (-not [IO.Directory]::Exists("$($c.Dir)\server"))) } },
  @{ Key = 'maps_138'; Step = '36'; Pack = 'maps_138'
    Prep = { param($c) Set-FileText "$($c.Maps)\16_10.l2j" 'old map' }
    Look = { param($c, $r) Note-Bad $c $r 'the archive has 138 maps, 139 expected. Nothing was installed.*'; Note $c 'one map less: the old maps stay, none is put, no mark' (((Get-FileText "$($c.Maps)\16_10.l2j") -eq 'old map') -and ((Get-FreshCount $c) -eq 0) -and (-not [IO.File]::Exists("$($c.Dir)\setup\logs\36_geodata_unfinished.txt"))) } },
  @{ Key = 'maps_name'; Step = '36'; Pack = 'maps_name'
    Look = { param($c, $r) Note-Bad $c $r 'the archive has files that are no maps of the world: 27_10.l2j *'; Note $c 'a map outside the world: none is put' ((Get-FreshCount $c) -eq 0) } },
  @{ Key = 'maps_empty'; Step = '36'; Pack = 'maps_empty'
    Look = { param($c, $r) Note-Bad $c $r 'the archive has files that are no maps of the world: 16_11.l2j (0 bytes)*'; Note $c 'an empty map: none is put' ((Get-FreshCount $c) -eq 0) } },
  @{ Key = 'kill_download'; Step = '36'; Net = 'slow'; Events = $KillDownload; Look = $Killed
    More = @(@{ Net = ''; Prep = { param($c) $c.Kept = Get-LiveLength $c.Part }; Look = { param($c, $r) Note-Maps $c $r; Note $c "killed in the download: the next run goes on from the same place ($($c.Kept) - $($r.Asked -join ','))" (($c.Kept -gt 1000) -and (($r.Asked -join ',') -eq "$($c.Kept)")) } }) },
  @{ Key = 'kill_unpack'; Step = '36'; Edits = @(, $FakeTar)
    Prep = { param($c) Add-Tool $c 'tar' 'slow' }
    Events = @(, @{ When = { param($c, $job) (Get-LiveLength "$($c.Dir)\backup\download\geodata.unpack\geodata\$($MapNames[138])") -gt 0 }; Do = { param($c, $job) Stop-StepAlone $c $job } })
    Look = { param($c, $r) & $Killed $c $r; Note $c 'killed in the unpacking: nothing is put, the archive is there' (((Get-FreshCount $c) -eq 0) -and (Test-FileIs $c.Got $c.Data))
      Note $c 'only the maps are taken out of the archive' ([IO.File]::Exists("$($c.Dir)\backup\download\geodata.unpack\geodata\$($MapNames[0])") -and (-not [IO.File]::Exists("$($c.Dir)\backup\download\geodata.unpack\geodata\readme.txt"))) }
    More = @(@{ Prep = { param($c) Add-Tool $c 'tar' 'payload'; Set-FileBytes "$($c.Dir)\faketools\payload.zip" $c.Data }; Look = { param($c, $r) Note-Maps $c $r; Note $c 'the next run downloads nothing' ($r.Asked.Count -eq 0) } }) },
  @{ Key = 'kill_move'; Step = '36'
    Prep = { param($c) foreach ($name in $MapNames) { Set-FileText "$($c.Maps)\$name" 'old map' }; Lock-File $c "$($c.Maps)\$($MapNames[70])" }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText "$($c.Maps)\$($MapNames[69])") -like 'fresh*' }; Do = { param($c, $job) $job.Proc.Kill() } })
    Look = { param($c, $r) & $Killed $c $r; $fresh = Get-FreshCount $c; Note $c "killed while the maps are put: every map is whole, old or new ($fresh new)" (($fresh -eq 70) -and (@($MapNames | Where-Object { (Get-FileText "$($c.Maps)\$_") -eq 'old map' }).Count -eq 69))
      Note $c 'the mark of an unfinished installation is there, one line' ((Get-FileText "$($c.Dir)\setup\logs\36_geodata_unfinished.txt") -ceq "Maps: unfinished`r`n") }
    More = @(@{ Look = { param($c, $r) Note-Maps $c $r; Note $c 'the next run downloads nothing' ($r.Asked.Count -eq 0)
      Note $c 'the next run says that it goes to the end, counts the rest and takes the mark away' ($r.Log.Contains('NOTE: the last run was stopped while the maps were put') -and $r.Log.Contains('NOTE: 69 of the maps') -and (-not [IO.File]::Exists("$($c.Dir)\setup\logs\36_geodata_unfinished.txt"))) } }) },
  @{ Key = 'held_map'; Step = '36'
    Prep = { param($c) Set-FileText "$($c.Maps)\$($MapNames[5])" 'old map'; Lock-File $c "$($c.Maps)\$($MapNames[5])" }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText "$($c.Maps)\$($MapNames[4])") -like 'fresh*' }; Do = $FreeHeld })
    Look = { param($c, $r) Note-Maps $c $r } },
  @{ Key = 'held_long'; Step = '36'; Edits = @(, @('lib', '$MoveWaitSec   = 4 ', '$MoveWaitSec   = 1 '))
    Prep = { param($c) Set-FileText "$($c.Maps)\$($MapNames[5])" 'old map'; Lock-File $c "$($c.Maps)\$($MapNames[5])" }
    Look = { param($c, $r) Note-Bad $c $r "cannot put $($MapNames[5]) into server\game\data\geodata (*Close the server and run this step again*"; Note $c 'failed in between: the mark stays' ([IO.File]::Exists("$($c.Dir)\setup\logs\36_geodata_unfinished.txt")) }
    More = @(@{ Look = { param($c, $r) Note-Maps $c $r; Note $c 'the next run downloads nothing' ($r.Asked.Count -eq 0) } }) },
  @{ Key = 'seven_zip'; Step = '36'; Edits = @(, $FakeTar)
    Prep = { param($c) Add-Tool $c 'tar' 'fail'; Add-Tool $c '7z' '7z' }
    Look = { param($c, $r) Note-Maps $c $r; Note $c 'tar cannot read the archive: 7-Zip does it, a NOTE' ($r.Log.Contains('NOTE: tar.exe did not unpack the archive: code 2, tar: fake reason') -and (Get-FileText "$($c.Dir)\faketools\asked.txt").Contains('7z x -y -bd ..\..\..\backup\download\geodata_src.rar -r *.l2j')) } },
  @{ Key = 'unrar'; Step = '36'; Pack = 'rar'
    Prep = { param($c) Add-Tool $c 'UnRAR' 'payload'; Set-FileBytes "$($c.Dir)\faketools\payload.zip" $Packs.maps }
    Look = { param($c, $r) Note-Maps $c $r; Note $c 'tar cannot read the .rar, no 7-Zip: UnRAR.exe of WinRAR does it' ((Get-FileText "$($c.Dir)\faketools\asked.txt").Contains('unrar x -y -idq -n*.l2j ..\..\..\backup\download\geodata_src.rar')) } },
  @{ Key = 'no_unpacker'; Step = '36'; Edits = @(, $FakeTar)
    Prep = { param($c) Add-Tool $c 'tar' 'fail'; Add-Tool $c 'UnRAR' 'payload' }
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot unpack geodata_src.rar: tar.exe - code 2, tar: fake reason. *install 7-Zip*nothing is downloaded twice.'
      Note $c 'the archive stays for the next run; UnRAR is not asked to read a .zip' ((Test-FileIs $c.Got $c.Data) -and (-not (Get-FileText "$($c.Dir)\faketools\asked.txt").Contains('unrar')))
    } },
  @{ Key = 'link_inside'; Step = '36'
    Prep = { param($c) Set-FileText "$($c.Home)\outside\mine.txt" 'mine'; [void][IO.Directory]::CreateDirectory("$($c.Dir)\backup\download\geodata.unpack"); New-Link "$($c.Dir)\backup\download\geodata.unpack\out" "$($c.Home)\outside" }
    Look = { param($c, $r) Note-Maps $c $r; Note $c 'a link in the temporary folder is removed as a link: the files behind it stay' ((Get-FileText "$($c.Home)\outside\mine.txt") -eq 'mine') } },
  @{ Key = 'locked'; Step = '36'
    Prep = { param($c) Set-FileText $c.LogFile 'the log of the running step'; $c.Held.Add((New-Object IO.FileStream(($c.LogFile -replace 'log$', 'lock'), [IO.FileMode]::Create, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read))) }
    Look = { param($c, $r) Note $c "a second run: code 1, says so on the screen only (code $($r.Code), '$($r.Last)')" (($r.Code -eq 1) -and ($r.Last -clike 'SETUP 36 FAILED: step 36 already runs *') -and ($r.Log -eq 'the log of the running step') -and ($r.Asked.Count -eq 0)) } },
  @{ Key = 'lock_folder'; Step = '36'
    Prep = { param($c) [void][IO.Directory]::CreateDirectory(($c.LogFile -replace 'log$', 'lock')) }
    Look = { param($c, $r) Note-Bad $c $r 'the lock file setup\logs\36_geodata_get.lock cannot be opened: *' } },
  @{ Key = 'no_lib'; Step = '36'; Prep = { param($c) [IO.File]::Delete("$($c.Dir)\setup\36_download_lib.ps1") }; Look = { param($c, $r) Note-Bad $c $r 'setup\36_download_lib.ps1 was not found*Nothing was changed.' } },

  # ---------- step 37: the client from the Drive
  @{ Key = 'client'; Step = '37'; Folder = $OddName
    Look = { param($c, $r)
      Note-Good $c $r
      Note $c "the lines for the launcher: the five headers, downloaded, the fixes ($(@($r.Lines | Where-Object { $_ -like 'Fix*' }) -join ', '))" (Test-Lines $r @('== 1. Checks ==', '== 2. Download ==', '== 3. Unpack ==', '== 4. Put in place ==', 'Client: downloaded', '== 5. Game files ==', 'Fix 22: done', 'Fix 13: already', 'Fix 26: already'))
      Note $c 'the client is in the folder client, a real folder' ([IO.File]::Exists("$($c.Client)\system\l2.exe") -and (-not (Test-Link $c.Client)))
      Note $c 'the copies made by hand are left out, the copies of steps 13 and 26 are there' ((-not [IO.Directory]::Exists("$($c.Client)\backups\system")) -and (-not [IO.Directory]::Exists("$($c.Client)\backups\systextures")) -and (-not [IO.Directory]::Exists("$($c.Client)\backups\l2text")) -and [IO.File]::Exists("$($c.Client)\backups\board\interface.xdat") -and [IO.File]::Exists("$($c.Client)\backups\ru_font\nwindow.dll"))
      Note $c 'step 22 kept the original of Fire.dll' (Test-FileIs "$($c.Client)\backups\fire_dll\Fire.dll" $FireDll)
      Note $c 'nothing is left in backup\download, asked once' ((Test-NoLeftovers $c) -and (($r.Asked -join ',') -eq '0'))
      Note $c 'no record of a folder of the player' (-not [IO.File]::Exists($c.Record))
    }
    More = @(@{ Look = { param($c, $r) Note-Good $c $r; Note $c 'a second run: the client is kept, nothing is asked, nothing to fix' (($r.Asked.Count -eq 0) -and (Test-Lines $r @('Client: kept', 'Fix 22: already', 'Fix 13: already', 'Fix 26: already'))) } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Bad $c $r 'client is not a link to a folder of yours but a folder of the project itself. Nothing was changed.'; Note $c '-Forget does not touch a client of the project itself' ([IO.File]::Exists("$($c.Client)\system\l2.exe") -and (-not (Test-FileIs "$($c.Client)\system\Fire.dll" $FireDll))) } }) },
  @{ Key = 'client_hand'; Step = '37'
    Prep = { param($c) Set-FileBytes $c.Hand $c.Data; [void][IO.Directory]::CreateDirectory($c.Client) }
    Look = { param($c, $r) Note-Good $c $r; Note $c 'client.zip of the player and an empty folder client: nothing is downloaded, the file stays' (($r.Asked.Count -eq 0) -and (Test-FileIs $c.Hand $c.Data) -and (Test-Lines $r @('Client: downloaded')) -and ((Get-Aside $c).Count -eq 0)) } },
  @{ Key = 'client_old'; Step = '37'
    Prep = { param($c) Set-FileText "$($c.Client)\screenshots\mine.bmp" 'mine' }
    Look = { param($c, $r) Note-Good $c $r; $aside = Get-Aside $c; Note $c 'a folder client without the game is renamed aside, not deleted' (($aside.Count -eq 1) -and ((Get-FileText "$($aside[0].FullName)\screenshots\mine.bmp") -eq 'mine') -and [IO.File]::Exists("$($c.Client)\system\l2.exe")) } },
  @{ Key = 'client_kept'; Step = '37'
    Prep = { param($c) Set-Client $c.Client (New-ClientSet $false); Set-FileText "$($c.Client)\screenshots\mine.bmp" 'mine' }
    Look = { param($c, $r) Note-Good $c $r; Note $c 'a client that is there: nothing is asked, the three fixes are put' (($r.Asked.Count -eq 0) -and (Test-Lines $r (@('Client: kept') + $FixLines)) -and [IO.File]::Exists("$($c.Client)\screenshots\mine.bmp")) } },
  @{ Key = 'client_count'; Step = '37'; Pack = 'client_less'
    Look = { param($c, $r) Note-Bad $c $r 'the unpacked client has * files, * expected - an antivirus *'; Note $c 'a file less: no client is put, the archive stays' ((-not [IO.Directory]::Exists($c.Client)) -and (Test-FileIs $c.Got $c.Data)) } },
  @{ Key = 'client_no_game'; Step = '37'; Pack = 'client_empty'
    Look = { param($c, $r) Note-Bad $c $r 'the unpacked client has no system\l2.exe *'; Note $c 'no game in the archive: no client is put' (-not [IO.Directory]::Exists($c.Client)) } },
  @{ Key = 'client_page'; Step = '37'; Net = 'page'
    Look = { param($c, $r) Note-Bad $c $r 'Google Drive did not give the file client.zip: *save it as client.zip in the project folder and run this step again.' } },
  @{ Key = 'client_file'; Step = '37'
    Prep = { param($c) Set-FileText $c.Client 'a file' }
    Look = { param($c, $r) Note-Bad $c $r 'client in the project folder is a file, not a folder.*'; Note $c 'nothing is asked' ($r.Asked.Count -eq 0) } },
  @{ Key = 'client_7z'; Step = '37'; Edits = @(, $FakeTar)
    Prep = { param($c) Add-Tool $c 'tar' 'fail'; Add-Tool $c '7z' '7z' }
    Look = { param($c, $r) Note-Good $c $r; Note $c '7-Zip gets the folders to leave out' ((Get-FileText "$($c.Dir)\faketools\asked.txt").Contains('-x!client\backups\system -x!client\backups\systextures -x!client\backups\l2text') -and (-not [IO.Directory]::Exists("$($c.Client)\backups\l2text"))) } },
  @{ Key = 'client_kill_unpack'; Step = '37'; Edits = @(, $FakeTar)
    Prep = { param($c) Add-Tool $c 'tar' 'slow' }
    Events = @(, @{ When = { param($c, $job) (Get-LiveLength "$($c.Dir)\backup\download\client.unpack\client\maps\16_10.unr") -gt 0 }; Do = { param($c, $job) Stop-StepAlone $c $job } })
    Look = { param($c, $r) & $Killed $c $r; Note $c 'killed in the unpacking: no folder client' (-not (Test-Path -LiteralPath $c.Client)) }
    More = @(@{ Prep = { param($c) Add-Tool $c 'tar' 'fail'; Add-Tool $c '7z' '7z' }; Look = { param($c, $r) Note-Good $c $r; Note $c 'the next run downloads nothing and puts the whole client' (($r.Asked.Count -eq 0) -and [IO.File]::Exists("$($c.Client)\system\l2.exe") -and (Test-NoLeftovers $c)) } }) },
  @{ Key = 'client_kill_place'; Step = '37'
    Prep = { param($c) Set-FileText "$($c.Client)\mine.txt" 'mine'; Lock-File $c "$($c.Client)\mine.txt" }
    Events = @(, @{ When = { param($c, $job) (Get-LiveText $c.LogFile).Contains('is held for a moment') }; Do = { param($c, $job) $job.Proc.Kill() } })
    Look = { param($c, $r) & $Killed $c $r; Note $c 'killed before the client is put: the old folder is there, the archive too' ([IO.File]::Exists("$($c.Client)\mine.txt") -and (Test-FileIs $c.Got $c.Data)) }
    More = @(@{ Prep = { param($c) Lock-File $c "$($c.Client)\mine.txt" }
        Events = @(, @{ When = { param($c, $job) (Get-LiveText $c.LogFile).Contains('is held for a moment') }; Do = $FreeHeld })
        Look = { param($c, $r) Note-Good $c $r; Note $c 'a folder held for a moment is renamed all the same, nothing is downloaded' (($r.Asked.Count -eq 0) -and ((Get-Aside $c).Count -eq 1) -and [IO.File]::Exists("$($c.Client)\system\l2.exe")) } }) },
  @{ Key = 'client_game'; Step = '37'
    Prep = { param($c) Set-Client $c.Client (New-ClientSet $false); $c.Shot = Get-Shot $c.Client; Start-Game $c $c.Client }
    Look = { param($c, $r)
      Note-Good $c $r
      Note $c 'the game is open: the fixes are skipped with a NOTE, no failure' ((Test-Lines $r @('Client: kept', 'Fix 22: skipped', 'Fix 13: skipped', 'Fix 26: skipped')) -and $r.Log.Contains('the game is open - close it and run this step again') -and (Test-FileIs "$($c.Client)\system\Fire.dll" $FireDll))
    } },
  @{ Key = 'client_locked'; Step = '37'
    Prep = { param($c) $c.Held.Add((New-Object IO.FileStream(($c.LogFile -replace 'log$', 'lock'), [IO.FileMode]::Create, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read))) }
    Look = { param($c, $r) Note $c "a second run: code 1, says so on the screen only ('$($r.Last)')" (($r.Code -eq 1) -and ($r.Last -clike 'SETUP 37 FAILED: step 37 already runs *') -and ($r.Log -eq '')) } },

  # ---------- step 37: the client of the player
  @{ Key = 'own'; Step = '37'
    Prep = { param($c) Add-Own $c ([regex]::Unescape('\u041c\u043e\u044f \u0438\u0433\u0440\u0430') + " it's [x] II") (New-ClientSet $false); [void][IO.Directory]::CreateDirectory($c.Client) }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r)
      Note-Linked $c $r $FixLines
      Note $c 'the headers 1, 4, 5 and no 2, 3; nothing is asked' ((Test-Lines $r @('== 1. Checks ==', '== 4. Put in place ==', '== 5. Game files ==')) -and (-not $r.Log.Contains('== 2.')) -and (-not $r.Log.Contains('== 3.')) -and ($r.Asked.Count -eq 0))
      Note $c 'the record: the folder and the fixes put here' ((Get-FileText $c.Record).Contains("Folder: $($c.Own)`r`nFixes: 22 13 26`r`n"))
      $info = [Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes("$($c.Own)\system\WindowsInfo.ini"))
      Note $c 'WindowsInfo.ini: the board is moved, every other byte is the same (C0 C1 98 too)' ($info -ceq "[BoardWnd]`r`nposX=460`r`nposY=142`r`n[ChatWnd]`r`nname=$([char]0xC0)$([char]0xC1)$([char]0x98)`r`nposX=3`r`n")
      Note $c 'our copies and the list are there' ((Test-FileIs "$($c.Own)\$OurCopies\WindowsInfo.ini" $WinInfo) -and (Test-FileIs "$($c.Own)\$OurCopies\nwindow.dll" $NwStock) -and (Get-FileText "$($c.Own)\$OurCopies\list.txt").Contains("File: system\SmallFont-r.gly | none | "))
      Note $c 'the copies are in the folder of the player' ((Test-FileIs "$($c.Own)\backups\fire_dll\Fire.dll" $FireDll) -and (Test-FileIs "$($c.Own)\backups\board\interface.xdat" $XdatOwn) -and (Test-FileIs "$($c.Own)\backups\ru_font\nwindow.dll" $NwStock))
    }
    More = @(
      @{ Look = { param($c, $r) Note-Linked $c $r @('Fix 22: already', 'Fix 13: already', 'Fix 26: already'); Note $c 'the same folder again: the fixes are still remembered as ours' ((Get-FileText $c.Record).Contains('Fixes: 22 13 26')) } },
      @{ Args = ''; Look = { param($c, $r) Note-Good $c $r; Note $c 'without parameters: the link is kept, nothing is asked' (($r.Asked.Count -eq 0) -and (Test-Lines $r @('Client: kept', 'Fix 22: already')) -and (Test-Link $c.Client)) } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Good $c $r; Note $c 'no client at all: nothing to do' $r.Log.Contains('nothing to do') } }) },
  @{ Key = 'own_system'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $true) }
    Args = { param($c) "-Own `"$($c.Own)\System\\`"" }
    Look = { param($c, $r) Note-Linked $c $r @('Fix 22: done', 'Fix 13: already', 'Fix 26: already'); Note $c 'the folder system was named: the one above it is taken; only our fix is remembered' ((Get-FileText $c.Record).Contains("Fixes: 22`r`n")) }
    More = @(@{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r; Note $c 'the fixes that were there before stay' ((Test-FileIs "$($c.Own)\system\interface.xdat" $XdatBig) -and (Test-FileIs "$($c.Own)\system\nwindow.dll" $NwPatched)) } }) },
  @{ Key = 'own_strange'; Step = '37'
    Prep = { param($c)
      $set = New-ClientSet $false
      $set['system/interface.xdat'] = $Ascii.GetBytes('another build'); $set['system/nwindow.dll'] = $NwPatched
      Add-Own $c 'game' $set }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r)
      Note-Linked $c $r @('Fix 22: done', 'Fix 13: skipped', 'Fix 26: skipped')
      Note $c 'files of another build and a half of another patch are left alone, a NOTE for each' (([regex]::Matches($r.Log, '(?m)^NOTE: ').Count -eq 2) -and ((Get-FileText "$($c.Own)\system\interface.xdat") -eq 'another build') -and (Test-FileIs "$($c.Own)\system\Localization.ini" $IniStock))
    }
    More = @(@{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'own_strange_copy'; Step = '37'
    Prep = { param($c) $set = New-ClientSet $false; $other = [byte[]]$NwStock.Clone(); $other[7] = $other[7] -bxor 1; $set['backups/ru_font/nwindow.dll'] = $other; Add-Own $c 'game' $set }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r) Note-Linked $c $r @('Fix 22: done', 'Fix 13: done', 'Fix 26: skipped'); Note $c 'a copy of another file was there: the chat is not changed, its undo would put that file' $r.Log.Contains('client\backups\ru_font\nwindow.dll is a copy of another file') }
    More = @(@{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  # The player has tables of his own, no WindowsInfo.ini, no Russian texture; a copy of the original board and an empty folder were there.
  @{ Key = 'own_bare'; Step = '37'
    Prep = { param($c)
      $set = New-ClientSet $false
      $set.Remove('system/WindowsInfo.ini'); $set.Remove('systextures/l2font-r.utx'); $set['systextures/a.utx'] = $Ascii.GetBytes('x')
      $set['system/SmallFont-r.gly'] = $Ascii.GetBytes('a table of the player'); $set['backups/board/interface.xdat'] = $XdatOwn
      Add-Own $c 'game' $set
      [void][IO.Directory]::CreateDirectory("$($c.Own)\backups\ru_font"); $c.Shot = Get-Shot $c.Own
      Set-FileText "$($c.Dir)\client_ru_patch\systextures\l2font-r.utx" 'the texture' }
    Args = $OwnArgs
    Look = { param($c, $r)
      Note-Linked $c $r $FixLines
      Note $c 'the table of the project and the texture are put, WindowsInfo.ini is written' (((Get-FileText "$($c.Own)\system\SmallFont-r.gly") -eq 'table SmallFont-r.gly') -and [IO.File]::Exists("$($c.Own)\systextures\l2font-r.utx") -and [IO.File]::Exists("$($c.Own)\system\WindowsInfo.ini"))
    }
    More = @(@{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  # Every file the fixes have written is changed by the player afterwards.
  @{ Key = 'own_changed'; Step = '37'
    Prep = { param($c) $set = New-ClientSet $false; $set.Remove('systextures/l2font-r.utx'); $set['systextures/a.utx'] = $Ascii.GetBytes('x'); Add-Own $c 'game' $set; Set-FileText "$($c.Dir)\client_ru_patch\systextures\l2font-r.utx" 'the texture' }
    Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Args = '-Forget'
        Prep = { param($c) foreach ($rel in $Guarded) { Set-FileText "$($c.Own)\$rel" "of the player $rel" }; [IO.File]::AppendAllText("$($c.Own)\$OurCopies\list.txt", "File: system\L2.exe | none | $(Get-Sha $Ascii.GetBytes('MZ the game'))`r`n") }
        Look = { param($c, $r)
          Note-Good $c $r
          foreach ($rel in $Guarded) {
            $was = if ($c.Shot -match "(?m)^$([regex]::Escape($rel)) ([0-9a-f]{64})`$") { $Matches[1] } else { '' }
            $copy = "$($c.Own)\$OurCopies\$(Split-Path -Leaf $rel)"
            $told = @($r.Lines | Where-Object { $_.StartsWith("NOTE: $($c.Own)\$rel was changed after this project had changed it") })
            Note $c "${rel} changed by the player: it stays, a NOTE names it and the copy of before" (((Get-FileText "$($c.Own)\$rel") -eq "of the player $rel") -and ($told.Count -eq 1) -and $(if ($was) { $told[0].Contains($copy) -and (Test-Path -LiteralPath $copy) -and ((Get-Sha ([IO.File]::ReadAllBytes($copy))) -eq $was) } else { $told[0].Contains('there was no such file before') -and (-not (Test-Path -LiteralPath $copy)) }))
          }
          Note $c 'nothing else of ours stays: no list, no copies of the steps; the link is gone; a strange line of the list does nothing' (((@(Get-ChildItem -LiteralPath "$($c.Own)\backups" -Recurse -Force | ForEach-Object { $_.Name } | Sort-Object) -join ' ') -eq 'Fire.dll interface.xdat l2sp_own Localization.ini nwindow.dll WindowsInfo.ini') -and (-not (Test-Path -LiteralPath $c.Client)) -and [IO.File]::Exists("$($c.Own)\system\L2.exe"))
        } }) },
  # One file of a pair is replaced; then the same folder once more, with the copies left there.
  @{ Key = 'own_half'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }
    Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Prep = { param($c) Set-FileText "$($c.Own)\system\nwindow.dll" 'of the player' }; Look = { param($c, $r) Note-Linked $c $r @('Fix 22: already', 'Fix 13: already', 'Fix 26: skipped') } },
      @{ Args = '-Forget'; Look = { param($c, $r)
          Note-Good $c $r
          $diff = Get-ShotDiff $c.Shot (Get-Shot $c.Own)
          Note $c "one file of the pair is replaced: it stays, the other one goes back$diff" ($diff -eq ' (- system\nwindow.dll, + backups\, + backups\l2sp_own\, + backups\l2sp_own\nwindow.dll, + system\nwindow.dll)')
        } },
      @{ Prep = { param($c) $other = [byte[]]$NwStock.Clone(); $other[9] = $other[9] -bxor 1; Set-FileBytes "$($c.Own)\system\nwindow.dll" $other; $c.Shot = (Get-Shot $c.Own).Replace("backups\l2sp_own\nwindow.dll ", "backups\l2sp_own\nwindow.dll.1 ") }; Look = { param($c, $r) Note-Linked $c $r $FixLines } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  # Files put back or deleted by the player: the fix is put once more.
  @{ Key = 'own_again'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }
    Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Prep = { param($c) Set-FileBytes "$($c.Own)\system\Fire.dll" $FireDll; [IO.File]::Delete("$($c.Own)\system\LargeFont-r.gly"); $new = [byte[]]$XdatOwn.Clone(); $new[9] = 1; Set-FileBytes "$($c.Own)\system\interface.xdat" $new }
        Look = { param($c, $r) Note-Linked $c $r @('Fix 22: done', 'Fix 13: skipped', 'Fix 26: done'); Note $c 'a file replaced by another version is left alone, a NOTE' $r.Log.Contains("$($c.Own)\system\interface.xdat was changed after this fix had been put") } },
      @{ Args = '-Forget'; Prep = { param($c) Set-FileBytes "$($c.Own)\system\interface.xdat" $XdatOwn }; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  # The step 13 fails after it has written: nothing of it stays. The settings changed between two runs: the last ones come back.
  @{ Key = 'own_fails'; Step = '37'; Edits = @(, @('13', '  Log "WindowsInfo.ini: [BoardWnd] posX', "  if ([IO.File]::Exists((Join-Path `$Root 'sleep.txt'))) { throw 'a fake trouble' }`r`n  Log `"WindowsInfo.ini: [BoardWnd] posX"))
    Prep = $PrepStop; Args = $OwnArgs
    Look = { param($c, $r)
      Note-Linked $c $r @('Fix 22: done', 'Fix 13: skipped', 'Fix 26: done')
      Note $c 'a fix that fails after it has written leaves nothing: the files are as before, its copy is gone' ($r.Log.Contains('(step 13): a fake trouble') -and (Test-FileIs "$($c.Own)\system\interface.xdat" $XdatOwn) -and (Test-FileIs "$($c.Own)\system\WindowsInfo.ini" $WinInfo) -and (-not [IO.File]::Exists("$($c.Own)\backups\board\interface.xdat")))
    }
    More = @(
      @{ Prep = { param($c) & $GoOn $c; Set-FileText "$($c.Own)\system\WindowsInfo.ini" "[Other]`r`nposX=5`r`n"; $c.Shot = $c.Shot.Replace((Get-Sha $WinInfo), (Get-Sha $Ascii.GetBytes("[Other]`r`nposX=5`r`n"))) }; Look = { param($c, $r) Note-Linked $c $r @('Fix 22: already', 'Fix 13: done', 'Fix 26: already') } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'own_slow'; Step = '37'; Edits = @(@('37', '$FixLimitSec = 300 ', '$FixLimitSec = 15 '), @('13', "  [IO.File]::WriteAllBytes(`$Xdat, `$b)`r`n", "  [IO.File]::WriteAllBytes(`$Xdat, `$b)`r`n  & cmd.exe /c 'ping -n 61 127.0.0.1 >nul'`r`n"))
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }; Args = $OwnArgs
    Look = { param($c, $r)
      Note-Linked $c $r @('Fix 22: done', 'Fix 13: skipped', 'Fix 26: done')
      Note $c 'a fix that does not end is stopped with what it has started, its file is as before' ($r.Log.Contains('it did not end in 15 s and was stopped') -and (Test-FileIs "$($c.Own)\system\interface.xdat" $XdatOwn) -and ($r.Seconds -lt 55))
    }
    More = @(@{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  # Not one fix can be put: Fire.dll is held, the board is of another build, half of a Russian patch is there.
  @{ Key = 'own_refused_fix'; Step = '37'
    Prep = { param($c) $set = New-ClientSet $false; $set['system/interface.xdat'] = $Ascii.GetBytes('another build'); $set['system/nwindow.dll'] = $NwPatched; Add-Own $c 'game' $set; Lock-File $c "$($c.Own)\system\Fire.dll" }; Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r @('Fix 22: skipped', 'Fix 13: skipped', 'Fix 26: skipped'); Note-Same $c $r } },
  @{ Key = 'own_game'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false); Start-Game $c $c.Own; $c.Shot = Get-Shot $c.Own }; Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r @('Fix 22: skipped', 'Fix 13: skipped', 'Fix 26: skipped'); Note-Same $c $r } },
  # Stopped between the copies and the list, between the list and the change, between the change and its sum, between "back" and "tidy".
  @{ Key = 'kill_copies'; Step = '37'; Edits = @(, @('37', "    `$guard.Rows += `$row`r`n  }`r`n  Write-Guard `$guard`r`n", "    `$guard.Rows += `$row`r`n  }`r`n  $StopHere`r`n  Write-Guard `$guard`r`n"))
    Prep = $PrepStop; Args = $OwnArgs; Events = $KillHere
    Look = { param($c, $r) & $Killed $c $r; Note $c 'the copies are there, the list is not' ((Test-FileIs "$($c.Own)\$OurCopies\Localization.ini" $IniStock) -and (-not [IO.File]::Exists("$($c.Own)\$OurCopies\list.txt"))) }
    More = @(@{ Args = '-Forget'; Prep = $GoOn; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'kill_list'; Step = '37'; Edits = @(, @('37', "  Update-OwnRecord `$guard`r`n  `$ran = Invoke-FixStep `$fix`r`n", "  Update-OwnRecord `$guard`r`n  $StopHere`r`n  `$ran = Invoke-FixStep `$fix`r`n"))
    Prep = $PrepStop; Args = $OwnArgs; Events = $KillHere
    Look = { param($c, $r) & $Killed $c $r; Note $c 'the list is there before the change' ((Get-FileText "$($c.Own)\$OurCopies\list.txt").Contains("File: system\Fire.dll | $(Get-Sha $FireDll) | ?") -and (Test-FileIs "$($c.Own)\system\Fire.dll" $FireDll)) }
    More = @(@{ Prep = $GoOn; Look = { param($c, $r) Note-Linked $c $r $FixLines } }, @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'kill_sum'; Step = '37'; Edits = @(, @('37', "    foreach (`$row in `$rows) { `$row.After = Get-NowSha", "    $StopHere`r`n    foreach (`$row in `$rows) { `$row.After = Get-NowSha"))
    Prep = $PrepStop; Args = $OwnArgs; Events = $KillHere
    Look = { param($c, $r) & $Killed $c $r; Note $c 'the file is changed, its new sum is not written down' (-not (Test-FileIs "$($c.Own)\system\Fire.dll" $FireDll)) }
    More = @(@{ Args = '-Forget'; Prep = $GoOn; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'kill_back'; Step = '37'; Edits = @(, @('37', "        Remove-Guard `$guard `$changedRows`r`n", "        $StopHere`r`n        Remove-Guard `$guard `$changedRows`r`n"))
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }; Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Args = '-Forget'; Prep = { param($c) Set-FileText "$($c.Dir)\sleep.txt" 'x' }; Events = $KillHere; Look = { param($c, $r) & $Killed $c $r; Note $c 'the link is there still' (Test-Link $c.Client) } },
      @{ Args = '-Forget'; Prep = $GoOn; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  # The list spoiled, then gone.
  @{ Key = 'own_list'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }; Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Args = '-Forget'; Prep = { param($c) $c.Shot = Get-Shot $c.Own; $c.Kept = Get-FileText "$($c.Own)\$OurCopies\list.txt"; Set-FileText "$($c.Own)\$OurCopies\list.txt" 'junk' }
        Look = { param($c, $r) Note-Bad $c $r 'the list of the files of the player *list.txt is damaged *delete *list.txt first.'; Note $c 'a damaged list: the link stays, no file is touched' ((Test-Link $c.Client) -and (Test-FileIs "$($c.Own)\system\nwindow.dll" $NwPatched)) } },
      @{ Look = { param($c, $r) Note-Linked $c $r @('Fix 22: skipped', 'Fix 13: skipped', 'Fix 26: skipped'); Note $c 'a damaged list: what was put is still in the record' (Get-FileText $c.Record).Contains('Fixes: 22 13 26') } },
      @{ Args = '-Forget'; Prep = { param($c) [IO.File]::Delete("$($c.Own)\$OurCopies\list.txt") }
        Look = { param($c, $r) Note-Good $c $r; Note $c 'no list: the files are left as they are, a NOTE names the fixes, the link is gone' ($r.Log.Contains('list.txt is not there - what was changed stays: the crash in Forgotten Temple (step 22), the big') -and (-not (Test-Path -LiteralPath $c.Client)) -and (Test-FileIs "$($c.Own)\system\nwindow.dll" $NwPatched) -and [IO.File]::Exists("$($c.Own)\$OurCopies\nwindow.dll")) } }) },
  # The first folder is gone, the link to the second one fails once: the first one is still remembered and gets its files back.
  @{ Key = 'own_two'; Step = '37'; Edits = @(, @('37', '      [void](New-Item -ItemType Junction', "      if ([IO.File]::Exists((Join-Path `$Root 'sleep.txt'))) { throw 'a fake trouble' }`r`n      [void](New-Item -ItemType Junction"))
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false); Set-Client "$($c.Home)\second" (New-ClientSet $true) }; Args = $OwnArgs
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Args = { param($c) "-Own `"$($c.Home)\second`"" }
        Prep = { param($c) [IO.Directory]::Move($c.Own, "$($c.Own)_away"); [IO.Directory]::Delete($c.Client, $false); Set-FileText "$($c.Dir)\sleep.txt" 'x' }
        Look = { param($c, $r) Note-Bad $c $r 'Windows did not make the link to *second (a fake trouble). Nothing was changed.'; Note $c 'the link was not made: the folder of before is still in the record' ((Get-FileText $c.Record).Contains("Folder: $($c.Own)`r`nFixes: 22 13 26`r`n") -and (-not (Test-Path -LiteralPath $c.Client))) } },
      @{ Args = { param($c) "-Own `"$($c.Home)\second`"" }; Prep = $GoOn
        Look = { param($c, $r) Note-Good $c $r; Note $c 'another folder now: the one of before is remembered apart and named in a NOTE' ($r.Log.Contains("NOTE: the folder $($c.Own) still has changes of this project: the crash in Forgotten Temple (step 22), the big") -and (Get-FileText $c.Record).Contains("Folder: $($c.Home)\second`r`nFixes: 22`r`nLeft: 22 13 26 | $($c.Own)`r`n")) } },
      @{ Args = ''; Look = { param($c, $r) Note-Good $c $r; Note $c 'one more run: the folder of before is still remembered' (Get-FileText $c.Record).Contains("Left: 22 13 26 | $($c.Own)`r`n") } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Good $c $r; Note $c 'the second link is taken away: the first folder is remembered on' ((Get-FileText $c.Record).Contains("Left: 22 13 26 | $($c.Own)`r`n") -and (-not (Get-FileText $c.Record).Contains('Folder: '))) } },
      @{ Prep = { param($c) [IO.Directory]::Move("$($c.Own)_away", $c.Own) }; Look = { param($c, $r) Note-Linked $c $r @('Fix 22: already', 'Fix 13: already', 'Fix 26: already'); Note $c 'the first folder is back: it is the folder of the link again' ((Get-FileText $c.Record).Contains("Folder: $($c.Own)`r`nFixes: 22 13 26`r`n") -and (-not (Get-FileText $c.Record).Contains('Left:'))) } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'own_refuse'; Step = '37'
    Prep = { param($c) Set-FileText "$($c.Home)\nogame\readme.txt" 'x' }
    Args = { param($c) "-Own `"$($c.Home)\nogame`"" }
    Look = { param($c, $r) Note-Bad $c $r 'there is no game in the folder * (system\l2.exe was not found). Nothing was changed.'; Note $c 'no game: no link, no record' ((-not (Test-Path -LiteralPath $c.Client)) -and (-not [IO.File]::Exists($c.Record))) }
    More = @(
      @{ Args = { param($c) "-Own `"$($c.Home)\nowhere`"" }; Look = { param($c, $r) Note-Bad $c $r 'the folder * was not found. Nothing was changed.' } },
      @{ Args = { param($c) '-Own "\\127.0.0.1\share\game"' }; Look = { param($c, $r) Note-Bad $c $r 'the folder \\127.0.0.1\share\game is on a network drive*' } },
      @{ Args = { param($c) '-Own "game"' }; Look = { param($c, $r) Note-Bad $c $r '-Own needs the full path of the folder*' } },
      @{ Args = { param($c) '-Own ""' }; Look = { param($c, $r) Note-Bad $c $r '-Own needs the folder of your client.*' } },
      @{ Args = { param($c) "-Forget -Own `"$($c.Home)`"" }; Look = { param($c, $r) Note-Bad $c $r '-Own and -Forget cannot go together.*' } },
      @{ Prep = { param($c) Set-FileText "$($c.Dir)\games\l2\system\l2.exe" 'game' }; Args = { param($c) "-Own `"$($c.Dir.ToUpperInvariant())\games\l2`"" }; Look = { param($c, $r) Note-Bad $c $r 'the folder * is inside this project. Nothing was changed.' } },
      @{ Prep = { param($c) New-Link "$($c.Home)\shortcut" "$($c.Dir)\games\l2" }; Args = { param($c) "-Own `"$($c.Home)\shortcut`"" }; Look = { param($c, $r) Note-Bad $c $r 'the folder *shortcut is inside this project. Nothing was changed.' } },
      @{ Prep = { param($c) Set-FileText "$($c.Home)\system\l2.exe" 'game' }; Args = { param($c) "-Own `"$($c.Home)`"" }; Look = { param($c, $r) Note-Bad $c $r 'this project is inside the folder *Nothing was changed.'; Note $c 'after all the refusals: no link' (-not (Test-Path -LiteralPath $c.Client)) } }) },
  @{ Key = 'own_neighbour'; Step = '37'
    Prep = { param($c) Add-Own $c "$(Split-Path -Leaf $c.Dir)_game" (New-ClientSet $true) }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r) Note-Linked $c $r @('Fix 22: done') } },
  @{ Key = 'own_network'; Step = '37'; Edits = @(, @('37', '.DriveType -eq [IO.DriveType]::Network)', '.DriveType -eq [IO.DriveType]::Fixed)'))
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $true) }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r) Note-Bad $c $r 'the folder *game is on a network drive*' } },
  @{ Key = 'own_busy'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $true); Set-FileText "$($c.Client)\mine.txt" 'mine' }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r) Note-Bad $c $r 'the project has a client already: the folder client is not empty.*'; Note $c 'the folder client is not touched' (([IO.File]::Exists("$($c.Client)\mine.txt")) -and (-not [IO.File]::Exists($c.Record))) }
    More = @(
      @{ Prep = { param($c) [IO.Directory]::Delete($c.Client, $true); Set-FileText "$($c.Home)\other\system\l2.exe" 'game'; New-Link $c.Client "$($c.Home)\other" }; Look = { param($c, $r) Note-Bad $c $r 'the project has a client already: client is a link to *other. Remove it first*' } },
      @{ Args = { param($c) "-Own `"$($c.Client)`"" }; Look = { param($c, $r) Note-Bad $c $r 'the folder *client is the link of this project itself*'; Note $c 'the link to the other folder is as it was' ((Test-Link $c.Client) -and [IO.File]::Exists("$($c.Home)\other\system\l2.exe")) } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Good $c $r; Note $c 'a link this step does not know: removed, the files are left as they are, a NOTE' ((-not (Test-Path -LiteralPath $c.Client)) -and $r.Log.Contains('This project has nothing of its own in that folder.') -and [IO.File]::Exists("$($c.Home)\other\system\l2.exe")) } }) },
  @{ Key = 'forget_game'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Args = '-Forget'; Prep = { param($c) Start-Game $c $c.Own }; Look = { param($c, $r) Note-Bad $c $r 'the game is open - close it and run this step again. Nothing was changed.'; Note $c 'the game runs from the folder of the player: the link and the fixes stay' ((Test-Link $c.Client) -and (Test-FileIs "$($c.Own)\system\nwindow.dll" $NwPatched)) } },
      @{ Args = '-Forget'; Prep = { param($c) Start-Game $c $c.Client }; Look = { param($c, $r) Note-Bad $c $r 'the game is open - close it*'; Note $c 'the game runs through the link: the same' (Test-Link $c.Client) } },
      @{ Args = '-Forget'; Prep = { param($c) Set-FileText "$($c.Own)\$OurCopies\Fire.dll" 'spoiled' }; Look = { param($c, $r)
          Note-Bad $c $r 'the files of the game were not put back: * does not have the expected SHA-256 (*). The link stays. *'
          Note $c 'a copy that is spoiled is not put: the link stays, the file too, no half of it beside' ((Test-Link $c.Client) -and (Get-FileText $c.Record).Contains("Fixes: 22 13 26`r`n") -and (-not (Test-FileIs "$($c.Own)\system\Fire.dll" $FireDll)) -and ((Get-FileText "$($c.Own)\system\Fire.dll") -ne 'spoiled') -and (-not [IO.File]::Exists("$($c.Own)\system\Fire.dll.l2sp_new"))) } },
      @{ Args = '-Forget'; Prep = { param($c) Set-FileBytes "$($c.Own)\$OurCopies\Fire.dll" $FireDll; [IO.File]::Delete("$($c.Own)\system\$($c.GameName).exe") }; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'forget_gone'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false) }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r) Note-Linked $c $r $FixLines }
    More = @(
      @{ Args = ''; Prep = { param($c) [IO.Directory]::Move($c.Own, "$($c.Own)_away") }; Look = { param($c, $r) Note-Bad $c $r 'client is a link to *game and there is no game now *'; Note $c 'nothing is downloaded over a link of the player' (($r.Asked.Count -eq 0) -and (Test-Link $c.Client)) } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Good $c $r; Note $c 'the folder of the player is gone: the link is removed, the NOTE names the fixes left there' ((-not (Test-Path -LiteralPath $c.Client)) -and $r.Log.Contains('what was changed there stays: the crash in Forgotten Temple (step 22), the big Alt+B window (step 13), Russian chat (step 26)')); Note $c 'the folder that is gone is remembered' (Get-FileText $c.Record).Contains("Left: 22 13 26 | $($c.Own)`r`n") } },
      @{ Prep = { param($c) [IO.Directory]::Move("$($c.Own)_away", $c.Own) }; Look = { param($c, $r) Note-Linked $c $r @('Fix 22: already', 'Fix 13: already', 'Fix 26: already') } },
      @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) },
  @{ Key = 'kill_fix'; Step = '37'
    Edits = @(, @('13', "  [IO.File]::WriteAllBytes(`$Xdat, `$b)`r`n", "  [IO.File]::WriteAllBytes(`$Xdat, `$b)`r`n  $StopHere`r`n"))
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $false); Set-FileText "$($c.Dir)\sleep.txt" 'x' }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Events = @(, @{ When = { param($c, $job) [IO.File]::Exists("$($c.Dir)\here.txt") }; Do = { param($c, $job) Stop-StepAlone $c $job } })
    Look = { param($c, $r) & $Killed $c $r; Note $c 'killed in the middle of a fix: it is remembered as ours already' ((Get-FileText $c.Record).Contains("Fixes: 22 13`r`n")) }
    More = @(@{ Args = '-Forget'; Prep = { param($c) [IO.File]::Delete("$($c.Dir)\sleep.txt") }; Look = { param($c, $r) Note-Forgotten $c $r } }) }
  # The same place, then the step once more: the board looks changed, but its place in WindowsInfo.ini is not written - put anew.
  @{ Key = 'kill_fix_again'; Step = '37'; Edits = @(, @('13', "  [IO.File]::WriteAllBytes(`$Xdat, `$b)`r`n", "  [IO.File]::WriteAllBytes(`$Xdat, `$b)`r`n  $StopHere`r`n"))
    Prep = $PrepStop; Args = $OwnArgs; Events = $KillHere; Look = $Killed
    More = @(@{ Prep = $GoOn; Look = { param($c, $r) Note-Linked $c $r @('Fix 22: already', 'Fix 13: done', 'Fix 26: done') } }, @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }) }
  # Stopped inside the writing of a file: half of it is there under its name. Then the step once more, or straight back.
  foreach ($cut in @('22', 'pe', '[IO.File]::WriteAllBytes($Path, $NewData)', '$Path', '$NewData', 'Fire.dll'), @('13', '13', '[IO.File]::WriteAllBytes($Xdat, $b)', '$Xdat', '$b', 'interface.xdat'), @('26', '26', '[System.IO.File]::WriteAllBytes($NwPath, $bytes)', '$NwPath', '$bytes', 'nwindow.dll')) {
    foreach ($way in 'again', 'back') {
      $back = @{ Args = '-Forget'; Look = { param($c, $r) Note-Forgotten $c $r } }
      $again = @{ Prep = $GoOn; Look = { param($c, $r) Note-Linked $c $r @(@('Fix 22: ', 'Fix 13: ', 'Fix 26: ') | ForEach-Object { if ($_ -lt "Fix $($c.CutNo)" -and ($c.CutNo -eq '26')) { "${_}already" } elseif (($c.CutNo -eq '13') -and ($_ -eq 'Fix 22: ')) { "${_}already" } else { "${_}done" } }) } }
      @{ Key = "cut_$($cut[0])_$way"; Step = '37'; CutNo = $cut[0]; CutFile = $cut[5]; Args = $OwnArgs; Prep = $PrepStop; Events = $KillHere
        Edits = @(, @($cut[1], $cut[2], "if ([IO.File]::Exists((Join-Path (Split-Path -Parent `$PSScriptRoot) 'sleep.txt'))) { [IO.File]::WriteAllBytes($($cut[3]), [byte[]]$($cut[4])[0..1000]); [IO.File]::WriteAllText((Join-Path (Split-Path -Parent `$PSScriptRoot) 'here.txt'), 'x'); Start-Sleep -Seconds 60 }; $($cut[2])"))
        Look = { param($c, $r) & $Killed $c $r; Note $c "stopped inside the writing: a half of $($c.CutFile) is there" ((Get-LiveLength "$($c.Own)\system\$($c.CutFile)") -eq 1001) }
        More = $(if ($way -eq 'again') { @($again, $back) } else { $back.Prep = $GoOn; @(, $back) }) }
    }
  }
  @{ Key = 'delete_project'; Step = '37'
    Prep = { param($c) Add-Own $c 'game' (New-ClientSet $true) }
    Args = { param($c) "-Own `"$($c.Own)`"" }
    Look = { param($c, $r)
      Note-Linked $c $r @('Fix 22: done')
      $before = Get-Shot $c.Own
      Remove-Item -LiteralPath $c.Client -Recurse -Force -ErrorAction SilentlyContinue -Confirm:$false
      if (-not (Test-Path -LiteralPath $c.Client)) { New-Link $c.Client $c.Own }
      $null = cmd /c "rd /s /q `"$($c.Dir)`" 2>&1"
      Note $c 'the project folder is deleted (Remove-Item -Recurse of the link, rd /s of the project): every file of the player is there' ((-not (Test-Path -LiteralPath $c.Client)) -and ((Get-Shot $c.Own) -ceq $before))
    } }
)
# ---------------------------------------------------------------- the copies and the runs
# The text of one file of a copy: fake sizes, sums and addresses, short waits, a game with a name of its own.
function New-CopyText([string]$tag, [string]$text, $case, $c) {
  if ($Pins.ContainsKey($tag)) {
    $text = Edit-Text (Edit-Text $text $Pins[$tag].Size "$($c.Data.Length)") $Pins[$tag].Sha (Get-Sha $c.Data)
  }
  switch ($tag) {
    '36' { $text = Edit-Text $text '$UnpackedBytes = 554682654 ' '$UnpackedBytes = 1000000 ' }
    '37' {
      $text = Edit-Text $text '$UnpackedBytes = 6584551188 ' '$UnpackedBytes = 1000000 '
      $text = Edit-Text $text '$FileCount     = 1651 ' "`$FileCount     = $ClientFiles "
    }
    'lib' {
      $text = Edit-Text $text "'https://drive.usercontent.google.com/download?id={0}&export=download&confirm=t'" "'http://127.0.0.1:$($Files.Port)/$($c.Id)/{0}'"
      $text = Edit-Text $text '$ReserveBytes  = 524288000 ' '$ReserveBytes  = 1000 '
      $text = Edit-Text $text '$StallSec      = 60 ' '$StallSec      = 3 '
      $text = Edit-Text $text '$RetryPauseSec = 5 ' '$RetryPauseSec = 0 '
      $text = Edit-Text $text '$MoveWaitSec   = 60 ' '$MoveWaitSec   = 4 '
      $text = Edit-Text $text 'function Get-UnpackerDirs {' "function Get-UnpackerDirs { Join-Path `$Root 'faketools'; return"
    }
    { $_ -in 'pe', '13' } { $text = Edit-Text $text "Get-Process -Name 'L2'" "Get-Process -Name '$($c.GameName)'" }
    { $_ -in '26', 'ru' } { $text = $text.Replace("Get-Process -Name 'l2'", "Get-Process -Name '$($c.GameName)'") }
  }
  foreach ($edit in @($case.Edits)) { if ($edit -and ($edit[0] -eq $tag)) { $text = Edit-Text $text $edit[1] $edit[2] } }
  $foreign = @([regex]::Matches($text, 'https?://[^\s''"/)]+') | ForEach-Object { $_.Value } | Where-Object { ($_ -notlike 'http://127.0.0.1*') -and (@('https://drive.google.com', 'https://www.7-zip.org') -notcontains $_) })
  if ($foreign.Count -gt 0) { throw "an address of the internet is left in the copy: $($foreign -join ', ')" }
  if ($text -match "Get-Process -Name '[lL]2'") { throw "the copy of $tag looks for the real game" }
  return $text
}

# $envName - a variable of the environment that is set to the folder of the case.
function Start-Child([string]$exe, [string]$argLine, [string]$folder, [string]$envName, [string]$envFolder) {
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe
  $info.Arguments = $argLine
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $folder
  if ($envName) { $info.EnvironmentVariables[$envName] = $envFolder }
  return [Diagnostics.Process]::Start($info)
}
# Stops a process of this harness together with what it started.
function Stop-Tree($proc) { if (-not $proc.HasExited) { $null = cmd /c "taskkill /PID $($proc.Id) /T /F 2>&1"; [void]$proc.WaitForExit(5000) } }
# Files and games held for a run.
function Close-Held($c) {
  foreach ($thing in $c.Held) { if ($thing -is [Diagnostics.Process]) { if (-not $thing.HasExited) { $thing.Kill(); [void]$thing.WaitForExit(5000) } }; $thing.Dispose() }
  $c.Held.Clear()
}

# The next run of a job: the preparation, then the process.
function Start-Run($job) {
  $c = $job.Ctx
  $run = if ($job.RunNo -eq 0) { $job.Case } else { @($job.Case.More)[$job.RunNo - 1] }
  if ($run.ContainsKey('Net') -or ($job.RunNo -eq 0)) { $Files.Modes[$c.Id] = "$($run.Net)" }
  $Files.Forget($c.Id)
  if ([IO.File]::Exists($c.LogFile)) { [IO.File]::Delete($c.LogFile) }
  $job.EventNo = 0
  $job.Events = @($run.Events | Where-Object { $_ })
  try { if ($run.Prep) { $null = & $run.Prep $c } } catch { Note $c "the preparation: $($_.Exception.Message)" $false }
  $argText = if ($run.ContainsKey('Args')) { $run.Args } else { $job.Case.Args }
  if ($argText -is [scriptblock]) { $argText = & $argText $c }
  $job.Proc = Start-Child $PsExe "-NoProfile -ExecutionPolicy Bypass -NonInteractive -File `"$($c.Dir)\setup\$($SourceFiles[$c.Step])`" $argText" $c.Dir $job.Case.Env $c.Home
  $job.Proc.StandardInput.Close()
  $job.Out = $job.Proc.StandardOutput.ReadToEndAsync()
  $job.Err = $job.Proc.StandardError.ReadToEndAsync()
  $job.Clock = [Diagnostics.Stopwatch]::StartNew()
}

$script:JobNo = 0
function New-Job($case, [hashtable]$sources, [int]$limitSec) {
  $script:JobNo++
  $id = "j$($script:JobNo)"
  # The project is one folder deeper: the player of the case keeps his files beside it.
  $homeDir = Join-Path $TempRoot $id
  $dir = "$homeDir\p$($case.Folder)"
  $pack = if ($case.Pack) { $case.Pack } elseif ($case.Step -eq '36') { 'maps' } else { 'client' }
  $data = [byte[]]$Packs[$pack]
  $download = "$dir\backup\download\$($Pins[$case.Step].Name)"
  $logName = [IO.Path]::GetFileNameWithoutExtension($SourceFiles[$case.Step])
  $ctx = @{ Id = $id; Key = $case.Key; Step = $case.Step; Home = $homeDir; Dir = $dir; Data = $data; Got = $download; Part = "$download.part"; Hand = "$dir\$($HandOf[$case.Step])"
    LogFile = "$dir\setup\logs\$logName.log"; Record = "$dir\setup\logs\37_client_own.txt"; Maps = "$dir\server\game\data\geodata"; Client = "$dir\client"; GameName = "L2x$id"; Own = ''; Shot = ''; Kept = 0; CutNo = $case.CutNo; CutFile = $case.CutFile
    Found = (New-Object 'System.Collections.Generic.List[object]'); Held = (New-Object 'System.Collections.Generic.List[object]') }
  [void][IO.Directory]::CreateDirectory("$dir\setup\logs")
  $Files.Files[$id] = $data
  $wanted = if ($case.Step -eq '36') { @('lib', '36') } else { @('lib', '37', '22', 'pe', '13', '26', 'ru') }
  foreach ($tag in $wanted) { [IO.File]::WriteAllText("$dir\setup\$($SourceFiles[$tag])", (New-CopyText $tag $sources[$tag] $case $ctx), $Ascii) }
  if ($case.Step -eq '36') { if (-not $case.NoServer) { [void][IO.Directory]::CreateDirectory("$dir\server\game\data") } }
  else { foreach ($table in 'SmallFont-r.gly', 'LargeFont-r.gly') { Set-FileText "$dir\tools\client_ru_font\files\$table" "table $table" } }
  return @{ Case = $case; Ctx = $ctx; RunNo = 0; Proc = $null; Out = $null; Err = $null; Clock = $null; LimitSec = $limitSec; Events = @(); EventNo = 0; Mutant = $null }
}

# Runs the jobs, four at a time; what they found stays in Ctx.Found.
$Lanes = 4
function Invoke-Jobs($jobs) {
  $waiting = New-Object 'System.Collections.Generic.Queue[object]'
  foreach ($job in $jobs) { $waiting.Enqueue($job) }
  $active = New-Object 'System.Collections.Generic.List[object]'
  while (($waiting.Count -gt 0) -or ($active.Count -gt 0)) {
    while (($active.Count -lt $Lanes) -and ($waiting.Count -gt 0)) { $job = $waiting.Dequeue(); Start-Run $job; $active.Add($job) }
    Start-Sleep -Milliseconds 40
    foreach ($job in $active.ToArray()) {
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
      $logLines = @($logText -split "`r?`n" | Where-Object { $_.Trim() })
      $result = @{ Tag = $(if ($job.RunNo) { "run $($job.RunNo + 1): " } else { '' }); Code = $job.Proc.ExitCode; Log = $logText; Lines = $logLines; End = "$($logLines | Select-Object -Last 1)"
        Last = "$(@($job.Out.Result -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 1)"; Errors = $job.Err.Result; Seconds = $job.Clock.Elapsed.TotalSeconds; Asked = @($Files.Asked($c.Id)) }
      $run = if ($job.RunNo -eq 0) { $job.Case } else { @($job.Case.More)[$job.RunNo - 1] }
      try { & $run.Look $c $result } catch { Note $c "the look at the result: $($_.Exception.Message)" $false }
      if ($result.Errors.Trim()) { Note $c "nothing in the error stream: $($result.Errors.Trim())" $false }
      $job.RunNo++
      # A mutant that is caught needs no more runs.
      if ($job.Mutant -and (@($c.Found | Where-Object { (-not $_.Ok) -and $_.Title.Contains($job.Mutant[5]) }).Count -gt 0)) { [void]$active.Remove($job); continue }
      if ($job.Case.More -and ($job.RunNo -le @($job.Case.More).Count) -and (-not $late)) { Start-Run $job } else { [void]$active.Remove($job) }
    }
  }
}

$Files = $null
try {
  "== The text of the steps"
  $Sources = @{}
  foreach ($tag in $SourceFiles.Keys) { $Sources[$tag] = ([IO.File]::ReadAllText((Join-Path $SetupSrc $SourceFiles[$tag])) -replace '\r?\n', "`r`n") }
  $spellings = @{}
  foreach ($tag in 'lib', '36', '37') {
    $name = $SourceFiles[$tag]
    $bytes = [IO.File]::ReadAllBytes((Join-Path $SetupSrc $name))
    Check "${name}: ASCII, no BOM" (@($bytes | Where-Object { $_ -gt 126 }).Count -eq 0)
    $parseErrors = $null
    $tree = [Management.Automation.Language.Parser]::ParseInput($Sources[$tag], [ref]$null, [ref]$parseErrors)
    Check "$name parses" ($parseErrors.Count -eq 0)
    foreach ($node in $tree.FindAll({ param($item) $item -is [Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $word = $node.VariablePath.UserPath -replace '^script:', ''
      if (-not $spellings.ContainsKey($word)) { $spellings[$word] = $word } elseif ($spellings[$word] -cne $word) { $spellings[$word] += " $word" }
    }
    $commands = @($tree.FindAll({ param($item) $item -is [Management.Automation.Language.CommandAst] }, $true) | ForEach-Object { "$($_.GetCommandName())" })
    Check "${name}: no Remove-Item, no Invoke-Expression, no recursive deleting by .NET" ((@($commands | Where-Object { @('Remove-Item', 'Invoke-Expression', 'iex', 'rd', 'rm', 'del') -contains $_ }).Count -eq 0) -and ($Sources[$tag] -notmatch 'Directory\]::Delete\([^)]*\$true'))
  }
  Check "one spelling of every variable in the three files ($(@($spellings.Values | Where-Object { $_.Contains(' ') }) -join '; '))" (@($spellings.Values | Where-Object { $_.Contains(' ') }).Count -eq 0)
  foreach ($tag in '36', '37') {
    $pin = $Pins[$tag]
    Check "step ${tag}: the pinned archive of ADR-2012, every value once" ((@("Name    = '$($pin.Name)'", "DriveId = '$($pin.DriveId)'", "Size    = $($pin.Size)`r`n", "Sha     = '$($pin.Sha)'") | Where-Object { ([regex]::Matches($Sources[$tag], [regex]::Escape($_))).Count -ne 1 }).Count -eq 0)
  }
  Check 'the undo of step 37 is -Forget; the .bat of step 37 gives its parameters on' ((Get-FileText (Join-Path $SetupSrc '37_client_get_undo.bat')).Contains('37_client_get.ps1" -Forget') -and (Get-FileText (Join-Path $SetupSrc '37_client_get.bat')).Contains('37_client_get.ps1" %*'))

  # The fakes.
  Add-Type -TypeDefinition $CrcCode
  Add-Type -TypeDefinition $FakeToolCode -OutputAssembly (Join-Path $TempRoot 'tool.exe') -OutputType ConsoleApplication
  Add-Type -TypeDefinition $FakeGameCode -OutputAssembly (Join-Path $TempRoot 'game.exe') -OutputType ConsoleApplication
  $FakeToolExe = [IO.File]::ReadAllBytes((Join-Path $TempRoot 'tool.exe'))
  $FakeGameExe = [IO.File]::ReadAllBytes((Join-Path $TempRoot 'game.exe'))
  $FireDll = New-FireDll
  $XdatOwn = New-Xdat $false
  $XdatBig = New-Xdat $true
  $NwStock = New-Nwindow @(0x81, 0, 0, 0)
  $NwPatched = New-Nwindow @(0xFF, 0xFF, 0xFF, 0xFF)
  $IniStock = New-LocalIni 'e'
  $IniRu = New-LocalIni 'r'
  $mapSet = New-MapSet $MapNames
  $noMap = New-MapSet @($MapNames | Select-Object -First 138)
  $strangeMap = New-MapSet (@($MapNames | Select-Object -First 138) + '27_10.l2j')
  $emptyMap = New-MapSet $MapNames
  $emptyMap['geodata/16_11.l2j'] = [byte[]]@()
  $clientSet = New-ClientSet $true
  $ClientFiles = $clientSet.Count
  $whole = [ordered]@{}
  foreach ($rel in $clientSet.Keys) { $whole["client/$rel"] = $clientSet[$rel] }
  foreach ($rel in 'system/L2.exe', 'systextures/a.utx', 'l2text/a.htm') { $whole["client/backups/$rel"] = $Ascii.GetBytes('a copy by hand') }
  $less = [ordered]@{}
  foreach ($rel in $whole.Keys) { if ($rel -ne 'client/maps/16_10.unr') { $less[$rel] = $whole[$rel] } }
  $Packs = @{ maps = (New-Pack $mapSet); maps_138 = (New-Pack $noMap); maps_name = (New-Pack $strangeMap); maps_empty = (New-Pack $emptyMap)
    rar = [byte[]](@(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) + (New-Noise 9000)); client = (New-Pack $whole); client_less = (New-Pack $less); client_empty = (New-Pack ([ordered]@{ 'client/readme.txt' = $Ascii.GetBytes('x') })) }
  Add-Type -TypeDefinition $FileServerCode
  $Files = New-Object L2DriveServer
  $Files.Start()

  "== Runs of steps 36 and 37 ($($Cases.Count) cases, $Lanes at a time)"
  $jobs = @($Cases | ForEach-Object { New-Job $_ $Sources 60 })
  Invoke-Jobs $jobs
  foreach ($job in $jobs) { foreach ($result in $job.Ctx.Found) { Check $result.Title $result.Ok } }
  "  ($([math]::Round($Watch.Elapsed.TotalSeconds)) s)"

  "== Mutants: the named check must fail"
  # What is taken back, the file, old and new text, the case, the check (a part of its title); late - without that rule the run has no end.
  $mutants = @(
    @('the sum of a download is not checked', 'lib', 'if ($gotSha -eq $pin.Sha) {', 'if ($true) {', 'bad_twice', 'a wrong sum twice'),
    @('a wrong sum is not downloaded again', 'lib', '$round -le 2; $round++', '$round -le 1; $round++', 'bad_once', 'a wrong sum: one more'),
    @('a download starts anew after a break', 'lib', ' -C - --connect-timeout', ' --connect-timeout', 'pieces', 'goes on from the same place'),
    @('the first bytes of a download are not looked at', 'lib', 'if (-not (Test-ArchiveHead $part)) { $isPage = $true; [IO.File]::Delete($part) }', '', 'page', 'the page is not kept as a part'),
    @('an error code with a page is a page', 'lib', '} elseif (($have -gt 0) -and ($httpCode -notmatch ''^[45]'')) {', '} elseif ($have -gt 0) {', 'refused', 'FAILED with the reason'),
    @('the type of the rest is not looked at', 'lib', '$isPage = $bodyType -match ''^text/''', '$isPage = $false', 'page206', 'cut off again'),
    @('the first bytes of the rest are not looked at', 'lib', '(-not $isPage) -and ($now -gt $have) -and ((Get-FileHex', '$false -and ((Get-FileHex', 'page206raw', 'told by its first bytes'),
    @('a page is left after the good part', 'lib', 'if ($isPage -and ($now -gt $have)) {', 'if ($false) {', 'page206', 'cut off again'),
    @('"not the rest" of any type costs the good part', 'lib', '($run.Code -eq 33) -and ($bodyType -notmatch', '$false -and ($bodyType -notmatch', 'page_json', 'the good part stays'),
    @('a server that cannot go on is taken for a page', 'lib', '''^(binary/|application/(octet-stream|', '''^(never/|application/(never|', 'norange', 'code 0, the last line'),
    @('a refusal by its code is an ordinary break', 'lib', '@(''401'', ''403'', ''404'', ''429'') -contains $httpCode', '$false', 'refused', 'FAILED with the reason'),
    @('a .part that is no archive is gone on with', 'lib', '} elseif (((Get-Length $part) -gt 0) -and (-not (Test-ArchiveHead $part))) {', '} elseif ($false) {', 'junk_part', 'is not gone on with'),
    @('a longer .part is not deleted', 'lib', 'if ((Get-Length $part) -gt $size) {', 'if ($false) {', 'long_part', 'longer than the file is deleted'),
    @('the space is not checked', 'lib', 'if ($freeBytes -lt $needBytes)', 'if ($false)', 'no_space', 'not one byte is asked'),
    @('what is downloaded already is counted again', 'lib', 'return [long]$pin.Size - $partLength', 'return [long]$pin.Size', 'part_space', 'code 0, the last line'),
    @('the deleting goes through a link', 'lib', 'if (([IO.File]::GetAttributes($dir) -band [IO.FileAttributes]::ReparsePoint) -eq 0) {', 'if ($true) {', 'link_inside', 'the files behind it stay'),
    @('no job object', 'lib', 'limits.Flags = 0x2000;', 'limits.Flags = 0;', 'kill_download', 'ends together with it'),
    @('the lock is not held', 'lib', '[IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)', '[IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)', 'locked', 'a second run: code 1'),
    @('any trouble with the lock is "already runs"', 'lib', 'if (@(-2147024864, -2147024863) -contains $lockError.HResult) {', 'if ($true) {', 'lock_folder', 'FAILED with the reason'),
    @('the sum of the file of the player is not checked', 'lib', 'if ((Get-FileSha $handPath) -eq $pin.Sha) {', 'if ($true) {', 'hand_spoiled', 'with a wrong sum: a NOTE'),
    @('the size of the file of the player is not checked', 'lib', 'if ($handSize -ne $pin.Size) {', 'if ($false) {', 'hand_other', 'another file of the player: a NOTE'),
    @('a held map is not tried again', 'lib', '($moveWatch.Elapsed.TotalSeconds -lt $MoveWaitSec)', '$false', 'held_map', 'code 0, the last line'),
    @('a held folder is not tried again', 'lib', '($moveWatch.Elapsed.TotalSeconds -lt $MoveWaitSec)', '$false', 'client_kill_place', 'held for a moment is renamed'),
    @('7-Zip unpacks everything', 'lib', '$zipArgs += " `"-x!$($outDir.Replace(''/'', ''\''))`""', '', 'client_7z', 'the folders to leave out'),
    @('UnRAR is asked to read a .zip', 'lib', 'elseif ($isRar) {', 'elseif ($true) {', 'no_unpacker', 'FAILED with the reason'),
    @('the maps are not counted', '36', 'if ($mapFiles.Count -ne $MapCount)', 'if ($false)', 'maps_138', 'one map less'),
    @('the names of the maps are not checked', '36', '(-not $isMap) -or ($mapFile.Length -eq 0)', '($mapFile.Length -eq 0)', 'maps_name', 'a map outside the world'),
    @('the size of the maps is not checked', '36', '(-not $isMap) -or ($mapFile.Length -eq 0)', '(-not $isMap)', 'maps_empty', 'an empty map'),
    @('the server is not looked for', '36', 'if (-not [IO.Directory]::Exists($ServerDir)) {', 'if ($false) {', 'no_server', 'no server: nothing is asked'),
    @('the archive is deleted before the maps are put', '36', '  [void][IO.Directory]::CreateDirectory($MapsDir)', '  [void][IO.Directory]::CreateDirectory($MapsDir); Remove-Download $Archive', 'kill_move', 'the next run downloads nothing'),
    @('nothing is left out of the archive', '37', '$SkipDirs      = @(''client/backups/system'', ''client/backups/systextures'', ''client/backups/l2text'')', '$SkipDirs      = @()', 'client', 'made by hand are left out'),
    @('the files of the client are not counted', '37', 'if ($gotFiles -ne $FileCount)', 'if ($false)', 'client_count', 'a file less'),
    @('the old folder client is deleted', '37', 'try { Move-Folder $ClientDir $aside }', 'try { [IO.Directory]::Delete($ClientDir, $true) }', 'client_old', 'is renamed aside, not deleted'),
    @('a client that is there is not seen', '37', "  if (Test-Game `$ClientDir) {`r`n", "  if (`$false) {`r`n", 'client_kept', 'nothing is asked, the three fixes'),
    @('the open game is not seen before the fixes', '37', 'try { $gameOpen = Test-GameOpen $playerDir } catch { $gameOpen = $true }', '', 'client_game', 'the game is open: the fixes are skipped'),
    @('only the link is looked at for the game', '37', '@($ClientDir, $realFolder, $(if ($realFolder) { Get-RealPath $realFolder }))', '@($ClientDir)', 'forget_game', 'FAILED with the reason'),
    @('the letters [ ] of the path are a pattern', '37', '([Management.Automation.WildcardPattern]::Escape($ownDir))', '$ownDir', 'own', 'client is a link to the folder of the player'),
    @('a link into the project is not opened', '37', '(Test-Inside $full $Root) -or (Test-Inside $realOwn $realRoot)', '(Test-Inside $full $Root)', 'own_refuse', 'FAILED with the reason'),
    @('a folder inside the project is taken', '37', '(Test-Inside $full $Root) -or (Test-Inside $realOwn $realRoot)', '$false', 'own_refuse', 'FAILED with the reason'),
    @('a folder with a longer name is "inside"', '37', '($inner.TrimEnd(''\'') + ''\'').StartsWith($outer.TrimEnd(''\'') + ''\'',', '$inner.StartsWith($outer,', 'own_neighbour', 'code 0, the last line'),
    @('a folder with the project in it is taken', '37', '(Test-Inside $Root $full) -or (Test-Inside $realRoot $realOwn)', '$false', 'own_refuse', 'after all the refusals: no link'),
    @('a network path is not refused as one', '37', 'if ($asked.StartsWith(''\\'')) {', 'if ($false) {', 'own_refuse', 'FAILED with the reason'),
    @('the folder system is not understood', '37', '((Split-Path -Leaf $full) -eq ''system'')', '$false', 'own_system', 'client is a link to the folder of the player'),
    @('the own link is taken for a client', '37', 'if (($full -eq $ClientDir) -and', 'if ($false -and', 'own_busy', 'FAILED with the reason'),
    @('a link to another folder is not refused', '37', 'if ((Get-RealPath $target) -ne (Get-RealPath $ownDir)) {', 'if ($false) {', 'own_busy', 'FAILED with the reason'),
    @('a fix is written down after it is done', '37', '{ ''?'' } else { ''-'' } }', '{ ''-'' } else { ''-'' } }', 'kill_fix', 'it is remembered as ours already'),
    @('a fix stopped in the middle is not taken back', '37', "if ((`$row.After -eq '?') -or (`$nowSha -eq `$row.After)) {`r`n            Restore-Row", "if (`$nowSha -eq `$row.After) {`r`n            Restore-Row", 'cut_13_back', 'byte for byte as it was'),
    @('a fix stopped in the middle is not begun anew', '37', '$begun = @($rows | Where-Object { $_.After -eq ''?'' }).Count -gt 0', '$begun = $false', 'kill_fix_again', 'run 2: the lines for the launcher'),
    @('a file changed by the player is put back', '37', "if ((`$row.After -eq '?') -or (`$nowSha -eq `$row.After)) {`r`n            Restore-Row", "if (`$true) {`r`n            Restore-Row", 'own_changed', 'interface.xdat changed by the player'),
    @('the copies of changed files are not kept', '37', 'Remove-Guard $guard $changedRows', 'Remove-Guard $guard @()', 'own_changed', 'nwindow.dll changed by the player'),
    @('a file that was not there is not deleted', '37', 'if ($row.Before -eq ''none'') { [IO.File]::Delete($playerFile); return }', 'if ($row.Before -eq ''none'') { return }', 'own_bare', 'byte for byte as it was'),
    @('WindowsInfo.ini is not kept', '37', "  @{ Fix = '13'; Path = 'system\WindowsInfo.ini'; Whole = `$true }`r`n", '', 'own', 'byte for byte as it was'),
    @('WindowsInfo.ini is written as ASCII', '13', '$latin.GetBytes(', '[Text.Encoding]::ASCII.GetBytes(', 'own', 'every other byte is the same'),
    @('the copies that were there before are deleted', '37', 'if ([IO.File]::Exists((Join-Path $playerDir $stepCopy.Path))) { ''there'' }', 'if ($false) { ''there'' }', 'own_bare', 'byte for byte as it was'),
    @('the folders that were there before are deleted', '37', 'if ([IO.Directory]::Exists((Join-Path $playerDir $stepDir))) { ''there'' }', 'if ($false) { ''there'' }', 'own_bare', 'byte for byte as it was'),
    @('the copies of the steps are left', '37', "  Remove-StepCopies `$guard ''`r`n", '', 'own', 'byte for byte as it was'),
    @('the copies of a stopped run are left', '37', "      Clear-GuardRest `$target`r`n", '', 'kill_copies', 'byte for byte as it was'),
    @('an older copy is written over', '37', 'Save-Before $guard $row $true', 'Save-Before $guard $row $false', 'own_half', 'run 5: the folder of the player'),
    @('the files are copied once and for all', '37', 'if ((Get-NowSha $playerDir $row.Path) -ne $row.Before) { Save-Before $guard $row $false }', '', 'own_fails', 'byte for byte as it was'),
    @('a fix that fails leaves what it has written', '37', 'if ($row.After -eq ''?'') { Restore-Row $guard $row }', '', 'own_fails', 'leaves nothing'),
    @('a file changed after the fix is changed once more', '37', 'elseif ($nowSha -ne $row.Before) { Skip-Fix', 'elseif ($false) { Skip-Fix', 'own_again', 'the lines for the launcher'),
    @('what is left of a fix is not taken back first', '37', 'if ($ourRows.Count -gt 0) {', 'if ($false) {', 'own_again', 'the lines for the launcher'),
    @('nothing is put, the copies stay', '37', '-eq 0) { Remove-Guard $guard @() }', '-lt 0) { Remove-Guard $guard @() }', 'own_refused_fix', 'byte for byte as it was'),
    @('the sum of a copy is not looked at', 'lib', 'if ((Get-FileSha $tempFile) -ne $wantSha) {', 'if ($false) {', 'forget_game', 'a copy that is spoiled is not put'),
    @('a damaged list is taken for no list', '37', 'if (-not $known) { throw', 'if (-not $known) { return $null; throw', 'own_list', 'FAILED with the reason'),
    @('the record is written before the link is made', '37', "    Remove-EmptyClient`r`n    try {", "    Remove-EmptyClient`r`n    Set-OwnRecord `$ownDir`r`n    try {", 'own_two', 'the folder of before is still in the record'),
    @('the folder of before is not remembered apart', '37', '@(@($record.Left) + @{ Folder = $record.Folder; Fixes = $record.Fixes } |', '@(@($record.Left) |', 'own_two', 'the one of before is remembered apart'),
    @('the folders of before are forgotten at the next run', '37', '$record.Left = @(@($record.Left) + @{', '$record.Left = @(@{', 'own_two', 'one more run'),
    @('a step of a fix may work for ever', '37', '$Root $FixLimitSec', '$Root', 'own_slow', 'the lines for the launcher', 'late'),
    @('an unpacking may stand for ever', 'lib', '$stagingDir $UnpackIdleSec $stagingDir', '$stagingDir', 'unpack_slow', 'tar unpacks and does not end', 'late'),
    @('a slow unpacking is stopped though it grows', 'lib', '$stagingDir $UnpackIdleSec $stagingDir', '$stagingDir $UnpackIdleSec', 'unpack_drip', 'a slow unpacking is not stopped'),
    @('any curl.exe will do', 'lib', '{ throw "this Windows has no curl.exe', '{ $curlExe = ''curl.exe'' } if ($false) { throw "this Windows has no curl.exe', 'no_curl', 'another one is not looked for'),
    @('the settings of curl of the player are read', 'lib', '"-q -L -g', '"-L -g', 'curl_rc', 'code 0, the last line'),
    @('a redirect to http is followed', 'lib', ' --proto-redir =https', '', 'redirect', 'a redirect to http is not followed'),
    @('no mark of an unfinished installation', '36', "  Write-SafeText `$MarkFile `"Maps: unfinished``r``n`"`r`n", '', 'kill_move', 'the mark of an unfinished installation is there'),
    @('the mark is taken away before the maps are put', '36', "  `$replaced = 0`r`n", "  `$replaced = 0; [IO.File]::Delete(`$MarkFile)`r`n", 'held_long', 'the mark stays'),
    @('the mark is never taken away', '36', "  [IO.File]::Delete(`$MarkFile)`r`n", '', 'maps', 'the mark of an unfinished installation is gone'),
    @('replaced maps are not counted', '36', '-eq ''other'') { $replaced++ }', '-eq ''other'') { }', 'maps', 'is counted in a NOTE'),
    @('the same maps are written again', '36', '{ return ''same'' }', '{ }', 'hand', 'run 2: code 0'),
    @('everything is unpacked', 'lib', 'if ($onlyMask) { $tarArgs += " --include `"$onlyMask`"" }', '', 'kill_unpack', 'only the maps are taken out'),
    @('-Forget does not look whether client is a link', '37', 'if ($place -ne ''link'') {', 'if ($false) {', 'client', 'FAILED with the reason'),
    @('the fixes of a folder that is gone are forgotten', '37', '$leftHere = @{ Folder = $target; Fixes = $putFixes }', '', 'forget_gone', 'the folder that is gone is remembered'),
    @('a strange copy is not looked at', '37', 'if ($strangeCopy) {', 'if ($false) {', 'own_strange_copy', 'the lines for the launcher'),
    @('a half of another patch is finished', '37', 'if ($chat.State -eq ''partial'') {', 'if ($false) {', 'own_strange', 'the lines for the launcher'),
    @('a link without the game is downloaded over', '37', 'if (($place -eq ''link'') -and (-not (Test-Game $ClientDir))) {', 'if ($false) {', 'forget_gone', 'nothing is downloaded over a link')
  )
  $mutantJobs = @()
  foreach ($mutant in $mutants) {
    $spoiled = $Sources.Clone()
    try { $spoiled[$mutant[1]] = Edit-Text $Sources[$mutant[1]] $mutant[2] $mutant[3] } catch { Check "mutant '$($mutant[0])': $($_.Exception.Message)" $false; continue }
    $mutantErrors = $null
    [void][Management.Automation.Language.Parser]::ParseInput($spoiled[$mutant[1]], [ref]$null, [ref]$mutantErrors)
    if ($mutantErrors.Count -gt 0) { Check "mutant '$($mutant[0])' parses" $false; continue }
    $job = New-Job (@($Cases | Where-Object { $_.Key -eq $mutant[4] })[0]) $spoiled 45
    $job.Mutant = $mutant
    $mutantJobs += $job
  }
  Invoke-Jobs $mutantJobs
  foreach ($job in $mutantJobs) {
    $failedChecks = @($job.Ctx.Found | Where-Object { -not $_.Ok } | ForEach-Object { $_.Title })
    $named = @($failedChecks | Where-Object { $_.Contains($job.Mutant[5]) })
    $lateRuns = @($failedChecks | Where-Object { $_ -like '*: the run ended in *' })
    $caught = ($named.Count -gt 0) -and (($lateRuns.Count -eq 0) -or ($job.Mutant[6] -eq 'late'))
    Check "mutant '$($job.Mutant[0])' caught by '$($job.Mutant[5])' ($($job.Case.Key))$(if (-not $caught) { ' - failed instead: ' + ($failedChecks -join ' || ') })" $caught
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))" $false
} finally {
  if ($Files) { $Files.Stop() }
  # .NET removes a link inside as a link; everything here was made by this run.
  for ($attempt = 1; $attempt -le 10; $attempt++) {
    try { [IO.Directory]::Delete($TempRoot, $true); break } catch { if ($attempt -eq 10) { "  (could not remove $TempRoot - $($_.Exception.Message))" } else { Start-Sleep -Milliseconds 300 } }
  }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "CLIENT GEODATA STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"CLIENT GEODATA STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
