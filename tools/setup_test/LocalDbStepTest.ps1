# Harness of step 32 (setup\32_local_db.ps1 - the local MariaDB of a game folder, 24.12 owner's quiz "Launcher, local database"), its
# library (setup\32_local_db_lib.ps1), its keeper (setup\32_local_db_run.ps1) and the three .bat files: real runs of copies of the
# scripts in temporary game folders - never on this project, never with a network, never the service of MariaDB of this PC.
#  - Fakes built here (Add-Type, ConsoleApplication): one program copied under the names mariadbd.exe, mariadb-install-db.exe,
#    mariadb.exe, mariadb-admin.exe and java.exe / javaw.exe (a "server" - it only waits; copied into <case>\tools\jdk\bin, so it is the
#    server of that case folder only); each run is a line in <fx>\calls.log (its name, PID, command line; install-db - whether
#    the parent of --datadir was there). The folder <fx> comes in the variable L2LDT_FX (set here, inherited by the steps and by what
#    they start). By <fx>\ctl_<name>.txt: fail, hang, failshutdown (mariadb-admin), failalter (mariadb: an error that quotes the ALTER
#    USER statement with its password, as the real client does). The fake mariadbd: --version ("Ver 12.3.4-MariaDB",
#    another version by <exe>.ver); the server - reads --defaults-file ([mysqld] datadir, port, bind-address, log-error), listens on
#    the TCP port unless --skip-networking (a real TcpListener), a "named pipe" is the record <fx>\srv_<pid>.txt (socket, port,
#    --skip-grant-tables); it ends on <fx>\shutdown_<pid>. The accounts live in <datadir>\fake_users.txt as SHA-256 of the password
#    (never the password); ALTER USER puts the password it got into <fx>\captured.txt - outside the game folders - so that the harness
#    knows what to look for. The fake mariadb-install-db makes the data folder as the real one (accounts root@localhost, root@<PC>,
#    root@127.0.0.1, root@::1, an anonymous one, mariadb.sys; the database test; my.ini with plugin-dir), refuses a missing parent and
#    a data folder that is not empty. The fake client: SELECT User, Host / SHOW DATABASES / FLUSH PRIVILEGES / ALTER USER [IF EXISTS] /
#    DROP USER / DROP DATABASE IF EXISTS; in --skip-grant-tables mode ALTER USER only after FLUSH PRIVILEGES (as the real server).
#  - Fake archives (System.IO.Compression): the tree mariadb-12.3.4-winx64/ with the fakes in bin\, a .pdb and include\ (they must be
#    left out) - good, another version, zip-slip ('../'), an entry outside the folder; a wrong size and SHA-256 by the parameters.
#  - The download (30.12, setup\36_download_lib.ps1) breaks off, stands still, answers nothing at a small file server on 127.0.0.1 - the
#    one of ClientGeodataStepTest.ps1, taken out of it by its text. In the copies of the library a new try waits 0 s, not 5.
#  - Every run of step 32 gets -ArchiveUrl (a local path or that server - any other http / https / ftp is refused here) and a port range
#    from 47400 up.
#  - A fix is proven by a "mutant": a copy with that fix taken back - the check that passes on the step must fail on it.
#  - Processes: only those this harness started are ever stopped - fakes and real mariadbd of the temporary folders, keepers whose
#    command line names a temporary folder; at the end nothing of them may be left.
# -RealArchive <path to mariadb-12.3.4-winx64.zip>: the real archive and the real programs - step 32 in a temporary folder on a port of
# 47410..47419 to 'ready', New-L2LocalDbRoot, Start / Stop, the keeper, the undo; without it - a SKIPPED line, not counted.
# 24.12 (task P1b): the steps that know the mark - 02, 05 and 18 parsed (the functions of their local branch on fake states, the
# wiring by the tree, the path without the mark against its text from before), 02a and 29 - real runs of copies in a temporary
# folder with the mark (a copy of 02a with the fix taken back is only parsed: it would go to the MariaDB service of this PC).
# -TempRoot must be absent or empty, without spaces and non-English letters; inside a project tree only under its backup\ (ignored by
# git). A java of this PC whose path cannot be read (started as administrator; not one of a Windows service - the session 0) is a refusal:
# the steps count it as "maybe the server of this folder" in every temporary folder too. When nothing failed what this run made is removed, otherwise the folders are kept for a look.
# Result: LOCAL DB STEP TEST ALL OK (N) (exit 0); LOCAL DB STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\LocalDbStepTest.ps1 -TempRoot <folder> [-RealArchive <zip>]
param([Parameter(Mandatory)][string]$TempRoot, [string]$RealArchive = '')
$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false) } catch { }
trap { "  FAIL  the harness broke: $($_.Exception.GetType().FullName): $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber): $($_.InvocationInfo.Line.Trim()))"; break }
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $Root 'setup\32_local_db.ps1'
$LibSrc = Join-Path $Root 'setup\32_local_db_lib.ps1'
$RunSrc = Join-Path $Root 'setup\32_local_db_run.ps1'
$GetSrc = Join-Path $Root 'setup\36_download_lib.ps1'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
$refusal = $null
$probe = $TempRoot
$projectTop = $null
while ($probe -and (-not $projectTop)) {
  if ([IO.File]::Exists((Join-Path $probe 'CLAUDE.md'))) { $projectTop = $probe }
  $probe = Split-Path -Parent $probe
}
if ($projectTop -and (-not $TempRoot.StartsWith((Join-Path $projectTop 'backup') + '\', [StringComparison]::OrdinalIgnoreCase))) { $refusal = "it is inside the project tree $projectTop but not under its backup\ folder" }
if ((-not $refusal) -and [IO.File]::Exists($TempRoot)) { $refusal = 'it is a file' }
if ((-not $refusal) -and [IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0)) { $refusal = 'it is not empty' }
if ((-not $refusal) -and (($TempRoot -match '\s') -or ($TempRoot -match '[^\x00-\x7F]'))) { $refusal = 'it has a space or non-English letters (step 32 refuses such a game folder)' }
if ((-not $refusal) -and $RealArchive -and (-not [IO.File]::Exists($RealArchive))) { $refusal = "-RealArchive $RealArchive is not a file" }
if (-not $refusal) {
  $hiddenJava = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object { ((-not $_.ExecutablePath) -or (-not $_.CommandLine)) -and ($_.SessionId -ne 0) })
  if ($hiddenJava.Count -gt 0) { $refusal = "java PID $(($hiddenJava | ForEach-Object { $_.ProcessId }) -join ', ') of this PC has a path that cannot be read (started as administrator?) - the steps take it for the server of every folder and refuse; close it or run this harness as administrator" }
}
if (-not $refusal) {
  $busyPorts = @([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | Where-Object { ($_.Port -ge 47400) -and ($_.Port -le 47419) } | ForEach-Object { $_.Port })
  if ($busyPorts.Count -gt 0) { $refusal = "the ports $($busyPorts -join ', ') of 47400..47419 are taken - the harness needs them free" }
}
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal. Nothing was done."; exit 1 }
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
[void][IO.Directory]::CreateDirectory($TempRoot)
$Fx = Join-Path $TempRoot 'fx'
$Cases = Join-Path $TempRoot 'c'
[void][IO.Directory]::CreateDirectory($Fx)
[void][IO.Directory]::CreateDirectory($Cases)
$env:L2LDT_FX = $Fx
$CyrA = -join @([char]0x0418, [char]0x043C, [char]0x044F)
$PwLetters = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789'
$script:OpenSockets = New-Object 'System.Collections.Generic.List[object]'
$script:Spawned = New-Object 'System.Collections.Generic.List[object]'
$script:Notes = New-Object 'System.Collections.Generic.List[string]'
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}
function Write-Text {
  param([string]$FilePath, [string]$Text)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($FilePath))
  [IO.File]::WriteAllText($FilePath, $Text, $Utf8)
}
function Read-Text {
  param([string]$FilePath)
  if (-not [IO.File]::Exists($FilePath)) { return '' }
  $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
  try { $reader = New-Object IO.StreamReader($stream, $Utf8); $fileText = $reader.ReadToEnd() } finally { $stream.Dispose() }
  return $fileText.TrimStart([char]0xFEFF).Replace("`r`n", "`n")
}
function Read-Crlf {
  param([string]$FilePath)
  return ([IO.File]::ReadAllText($FilePath) -replace '\r?\n', "`r`n")
}
function Get-Sha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try {
    $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
    try { $digest = $hasher.ComputeHash($stream) } finally { $stream.Dispose() }
  } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
function Get-TextSha {
  param([string]$Text)
  if (-not $Text) { return '' }
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash($Utf8.GetBytes($Text)) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
# Every file of a folder: "<relative path>|<SHA-256>", sorted, one text ('' - no folder).
function Get-DirPrint {
  param([string]$Folder)
  if (-not [IO.Directory]::Exists($Folder)) { return '' }
  $rows = foreach ($file in @(Get-ChildItem -LiteralPath $Folder -Recurse -Force -File)) { "$($file.FullName.Substring($Folder.Length + 1))|$(Get-Sha $file.FullName)" }
  return ((@($rows) | Sort-Object) -join "`n")
}
function ConvertTo-Arg {
  param([string]$Value)
  if ($Value -and ($Value -notmatch '[\s"]')) { return $Value }
  $quoted = '"'
  $slashes = 0
  foreach ($ch in $Value.ToCharArray()) {
    if ($ch -eq [char]'\') { $slashes++; continue }
    if ($ch -eq [char]'"') { $quoted += ('\' * ($slashes * 2 + 1)) + '"' } else { $quoted += ('\' * $slashes) + $ch }
    $slashes = 0
  }
  return $quoted + ('\' * ($slashes * 2)) + '"'
}
# A program with its output: @{ Code; Out } (no window, stdin closed).
function Invoke-Exe {
  param([string]$FilePath, [string[]]$ExeArgs, [int]$TimeoutMs = 240000)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $FilePath
  $info.Arguments = (@($ExeArgs | ForEach-Object { ConvertTo-Arg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.StandardOutputEncoding = $Utf8
  $info.StandardErrorEncoding = $Utf8
  $exeProc = [Diagnostics.Process]::Start($info)
  $exeProc.StandardInput.Close()
  $outTask = $exeProc.StandardOutput.ReadToEndAsync()
  $errTask = $exeProc.StandardError.ReadToEndAsync()
  if (-not $exeProc.WaitForExit($TimeoutMs)) { try { $exeProc.Kill() } catch { }; return @{ Code = -1; Out = 'TIMEOUT' } }
  [void][Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 30000)
  return @{ Code = $exeProc.ExitCode; Out = ($outTask.Result + $errTask.Result).Replace("`r`n", "`n") }
}
# PowerShell names are case-blind (CLAUDE.md, section 6 p. 5): in the files dot-sourced together no variable or parameter name may
# differ from another one only by case - anywhere in the files, in any function, automatic variables too. "<name> (file:line) ~ ...".
function Get-NameClashes {
  param([string[]]$Files)
  $spellings = New-Object 'System.Collections.Generic.Dictionary[string,System.Collections.Generic.Dictionary[string,string]]'
  foreach ($file in $Files) {
    $tree = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $varName = $var.VariablePath.UserPath -replace '^(script|global|local|private|using):', ''
      if ($varName -match ':') { continue }
      $low = $varName.ToLowerInvariant()
      if (-not $spellings.ContainsKey($low)) { $spellings[$low] = New-Object 'System.Collections.Generic.Dictionary[string,string]' }
      if (-not $spellings[$low].ContainsKey($varName)) { $spellings[$low][$varName] = "$(Split-Path -Leaf $file):$($var.Extent.StartLineNumber)" }
    }
  }
  $clashes = @()
  foreach ($low in @($spellings.Keys)) {
    $one = $spellings[$low]
    if ($one.Count -gt 1) { $clashes += ((@($one.Keys) | ForEach-Object { "`$$_ ($($one[$_]))" }) -join ' ~ ') }
  }
  return @($clashes | Sort-Object)
}
# A copy with a fix taken back: $Pairs - old text, new text, ...; each old text must be in the source exactly once. The text of the copy.
function Get-Mutant {
  param([string]$SourceFile, [string]$Title, [string[]]$Pairs)
  $mutantText = Read-Crlf $SourceFile
  $notFound = @()
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    if ($mutantText.Split([string[]]@($Pairs[$i]), 'None').Count -ne 2) { $notFound += $Pairs[$i] } else { $mutantText = $mutantText.Replace($Pairs[$i], $Pairs[$i + 1]) }
  }
  Write-Host (Check "mutant '$Title': the fix is taken back in the copy$(if ($notFound) { '; not found: ' + ($notFound -join ' | ') })" ($notFound.Count -eq 0))
  return $mutantText
}

# ---- the fakes ----
$fakeSource = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
public static class L2FakeLocalDb {
  static UTF8Encoding U = new UTF8Encoding(false);
  static string Fx = Environment.GetEnvironmentVariable("L2LDT_FX") ?? "";
  static string Self = "";
  static string Name = "";
  static int Pid = 0;
  const RegexOptions I = RegexOptions.IgnoreCase;
  static void Note(string line) {
    if (Fx == "") return;
    for (int i = 0; i < 50; i++) { try { File.AppendAllText(Path.Combine(Fx, "calls.log"), line + "\n", U); return; } catch { Thread.Sleep(20); } }
  }
  static string Ctl() {
    if (Fx == "") return "";
    string f = Path.Combine(Fx, "ctl_" + Name + ".txt");
    try { return File.Exists(f) ? File.ReadAllText(f).Trim() : ""; } catch { return ""; }
  }
  static void Hang() { while (true) Thread.Sleep(200); }
  static void Say(string s) { Console.Out.Write(s); Console.Out.Flush(); }
  static void Cry(string s) { Console.Error.Write(s); Console.Error.Flush(); }
  static string Hash(string s) {
    if (string.IsNullOrEmpty(s)) return "";
    using (SHA256 h = SHA256.Create()) {
      byte[] d = h.ComputeHash(U.GetBytes(s));
      StringBuilder b = new StringBuilder();
      foreach (byte x in d) b.Append(x.ToString("x2"));
      return b.ToString();
    }
  }
  static bool Alive(int p) { try { Process q = Process.GetProcessById(p); return !q.HasExited; } catch { return false; } }
  static string Get(Dictionary<string, string> d, string k, string dflt) { string v; return d.TryGetValue(k, out v) ? v : dflt; }
  public static int Main(string[] args) {
    try {
      Self = Process.GetCurrentProcess().MainModule.FileName;
      Name = Path.GetFileNameWithoutExtension(Self).ToLowerInvariant();
      Pid = Process.GetCurrentProcess().Id;
      Dictionary<string, string> o = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
      List<string> pos = new List<string>();
      foreach (string a in args) {
        if (a.StartsWith("--")) { int eq = a.IndexOf('='); if (eq > 0) o[a.Substring(2, eq - 2)] = a.Substring(eq + 1); else o[a.Substring(2)] = ""; }
        else pos.Add(a);
      }
      string extra = "";
      if (Name == "mariadb-install-db" && o.ContainsKey("datadir")) {
        string parent = Path.GetDirectoryName(o["datadir"].TrimEnd('\\', '/'));
        extra = "|parent=" + (Directory.Exists(parent) ? "1" : "0");
      }
      Note(Name + "|" + Pid + "|" + Environment.CommandLine + extra);
      if (o.ContainsKey("fake-hang") || Name == "java" || Name == "javaw") Hang();
      if (o.ContainsKey("version") && args.Length == 1) {
        string ver = File.Exists(Self + ".ver") ? File.ReadAllText(Self + ".ver").Trim() : "12.3.4";
        Say(Name + "  Ver " + ver + "-MariaDB for Win64 on AMD64 (fake)\n");
        return 0;
      }
      if (Name == "mariadbd") return Server(o);
      if (Name == "mariadb-install-db") return Install(o);
      if (Name == "mariadb-admin") return Admin(o, pos);
      if (Name == "mariadb") return Client(o);
      return 9;
    } catch (Exception e) { Cry("fake crashed: " + e.Message + "\n"); return 3; }
  }
  static Dictionary<string, string> ReadIni(string path) {
    Dictionary<string, string> r = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
    string sec = "";
    foreach (string raw in File.ReadAllLines(path)) {
      string l = raw.Trim();
      if (l.StartsWith("[")) { sec = l.Trim('[', ']').ToLowerInvariant(); continue; }
      if (sec != "mysqld") continue;
      int eq = l.IndexOf('=');
      if (eq > 0) r[l.Substring(0, eq).Trim()] = l.Substring(eq + 1).Trim();
    }
    return r;
  }
  static void ErrLog(string path, string line) {
    if (string.IsNullOrEmpty(path)) return;
    try { File.AppendAllText(path, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " 0 [Note] " + line + "\r\n", U); } catch { }
  }
  static List<Dictionary<string, string>> Servers() {
    List<Dictionary<string, string>> r = new List<Dictionary<string, string>>();
    if (Fx == "" || !Directory.Exists(Fx)) return r;
    foreach (string f in Directory.GetFiles(Fx, "srv_*.txt")) {
      Dictionary<string, string> d = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
      try { foreach (string line in File.ReadAllLines(f)) { int eq = line.IndexOf('='); if (eq > 0) d[line.Substring(0, eq)] = line.Substring(eq + 1); } } catch { continue; }
      int p;
      if (!int.TryParse(Get(d, "pid", ""), out p) || !Alive(p)) continue;
      // A PID is soon used again by Windows: the record counts only for the very process that wrote it.
      try { Process q = Process.GetProcessById(p); if (q.ProcessName.ToLowerInvariant() != "mariadbd" || q.StartTime.ToUniversalTime().Ticks.ToString() != Get(d, "start", "")) continue; } catch { continue; }
      r.Add(d);
    }
    return r;
  }
  static int Server(Dictionary<string, string> o) {
    if (Ctl() == "fail") return 1;
    if (!o.ContainsKey("defaults-file")) return 2;
    Dictionary<string, string> ini = ReadIni(o["defaults-file"].Trim('"'));
    string data = Get(ini, "datadir", "").Replace('/', '\\');
    string errLog = Get(ini, "log-error", "").Replace('/', '\\');
    int port = int.Parse(Get(ini, "port", "3306"));
    string bind = Get(ini, "bind-address", "0.0.0.0");
    bool skipNet = o.ContainsKey("skip-networking");
    bool skipGr = o.ContainsKey("skip-grant-tables");
    string sock = (o.ContainsKey("socket") && o.ContainsKey("enable-named-pipe")) ? o["socket"] : "";
    if (data == "" || !Directory.Exists(Path.Combine(data, "mysql"))) { ErrLog(errLog, "[ERROR] fake: no system tables in " + data); return 1; }
    foreach (Dictionary<string, string> s in Servers()) {
      if (string.Equals(Get(s, "datadir", ""), data, StringComparison.OrdinalIgnoreCase)) { ErrLog(errLog, "[ERROR] fake: Unable to lock ibdata1, another server uses " + data); return 1; }
    }
    TcpListener l = null;
    if (!skipNet) {
      try { l = new TcpListener(IPAddress.Parse(bind), port); l.Start(); }
      catch { ErrLog(errLog, "[ERROR] Can't start server: Bind on TCP/IP port. Got error: 10048"); return 1; }
    }
    string reg = Path.Combine(Fx, "srv_" + Pid + ".txt");
    File.WriteAllText(reg, "pid=" + Pid + "\nstart=" + Process.GetCurrentProcess().StartTime.ToUniversalTime().Ticks + "\ndatadir=" + data + "\nport=" + (skipNet ? 0 : port) + "\nsocket=" + sock + "\nskipgrants=" + (skipGr ? "1" : "0") + "\n", U);
    ErrLog(errLog, "fake mariadbd: ready for connections. port: " + (skipNet ? 0 : port) + (sock != "" ? " (named pipe)" : ""));
    string stop = Path.Combine(Fx, "shutdown_" + Pid);
    while (!File.Exists(stop)) Thread.Sleep(100);
    try { File.Delete(reg); } catch { }
    try { File.Delete(stop); } catch { }
    try { File.Delete(Path.Combine(Fx, "flushed_" + Pid)); } catch { }
    if (l != null) l.Stop();
    ErrLog(errLog, "fake mariadbd: Shutdown complete");
    return 0;
  }
  static Dictionary<string, string> Find(Dictionary<string, string> o) {
    string proto = Get(o, "protocol", "tcp").ToLowerInvariant();
    foreach (Dictionary<string, string> s in Servers()) {
      if (proto == "pipe") { if (Get(s, "socket", "") != "" && Get(s, "socket", "") == Get(o, "socket", "?")) return s; }
      else if (Get(s, "port", "0") != "0" && Get(s, "port", "0") == Get(o, "port", "3306")) return s;
    }
    return null;
  }
  static Dictionary<string, string> Users(string data) {
    Dictionary<string, string> u = new Dictionary<string, string>();
    string f = Path.Combine(data, "fake_users.txt");
    if (!File.Exists(f)) return u;
    foreach (string line in File.ReadAllLines(f)) { int eq = line.IndexOf('='); if (eq > 0) u[line.Substring(0, eq)] = line.Substring(eq + 1); }
    return u;
  }
  static void SaveUsers(string data, Dictionary<string, string> u) {
    StringBuilder b = new StringBuilder();
    foreach (KeyValuePair<string, string> kv in u) b.Append(kv.Key + "=" + kv.Value + "\n");
    File.WriteAllText(Path.Combine(data, "fake_users.txt"), b.ToString(), U);
  }
  static bool Flushed(Dictionary<string, string> s) { return File.Exists(Path.Combine(Fx, "flushed_" + Get(s, "pid", ""))); }
  static bool Auth(Dictionary<string, string> s, string user, string pw) {
    if (Get(s, "skipgrants", "0") == "1" && !Flushed(s)) return true;
    Dictionary<string, string> u = Users(Get(s, "datadir", ""));
    string key = user + "@localhost";
    return u.ContainsKey(key) && u[key] == Hash(pw);
  }
  static int Admin(Dictionary<string, string> o, List<string> pos) {
    string ctl = Ctl();
    if (ctl == "hang") Hang();
    if (ctl == "fail") { Cry("mariadb-admin: fake failure\n"); return 1; }
    string user = Get(o, "user", "ODBC");
    string pw = Environment.GetEnvironmentVariable("MYSQL_PWD") ?? "";
    Dictionary<string, string> s = Find(o);
    if (s == null) { Cry("mariadb-admin: connect to server at 'localhost' failed\nerror: 'Can't connect to server on '127.0.0.1' (10061)'\n"); return 1; }
    string cmd = pos.Count > 0 ? pos[0] : "";
    // As the real one: ping ends with 0 while the server runs, even on Access denied.
    if (!Auth(s, user, pw)) { Cry("mariadb-admin: connect to server at 'localhost' failed\nerror: 'Access denied for user '" + user + "'@'localhost' (using password: " + (pw == "" ? "NO" : "YES") + ")'\n"); return cmd == "ping" ? 0 : 1; }
    if (cmd == "ping") { Say("mysqld is alive\n"); return 0; }
    if (cmd == "shutdown") {
      if (ctl == "failshutdown") { Cry("mariadb-admin: shutdown failed (fake)\n"); return 1; }
      File.WriteAllText(Path.Combine(Fx, "shutdown_" + Get(s, "pid", "")), "x");
      int p = int.Parse(Get(s, "pid", "0"));
      for (int i = 0; i < 100 && Alive(p); i++) Thread.Sleep(100);
      return 0;
    }
    Cry("mariadb-admin: unknown command\n");
    return 1;
  }
  static int Client(Dictionary<string, string> o) {
    string ctl = Ctl();
    if (ctl == "fail") { Cry("ERROR 2013 (HY000): fake failure\n"); return 1; }
    string user = Get(o, "user", "ODBC");
    string pw = Environment.GetEnvironmentVariable("MYSQL_PWD") ?? "";
    Dictionary<string, string> s = Find(o);
    if (s == null) { Cry("ERROR 2002 (HY000): Can't connect to server on '127.0.0.1' (10061)\n"); return 1; }
    if (!Auth(s, user, pw)) { Cry("ERROR 1045 (28000): Access denied for user '" + user + "'@'localhost' (using password: " + (pw == "" ? "NO" : "YES") + ")\n"); return 1; }
    string sql = o.ContainsKey("execute") ? o["execute"] : Console.In.ReadToEnd();
    if (ctl == "hang") Hang();
    string data = Get(s, "datadir", "");
    int n = 0;
    foreach (string raw in sql.Split(';')) {
      string st = raw.Trim();
      if (st == "") continue;
      n++;
      Dictionary<string, string> u = Users(data);
      Match m;
      if (Regex.IsMatch(st, @"^SELECT\s+User\s*,\s*Host\s+FROM\s+mysql\.user$", I)) {
        foreach (string k in u.Keys) { int at = k.IndexOf('@'); Say(k.Substring(0, at) + "\t" + k.Substring(at + 1) + "\n"); }
        continue;
      }
      if (Regex.IsMatch(st, @"^SHOW\s+DATABASES$", I)) { foreach (string d in Directory.GetDirectories(data)) Say(Path.GetFileName(d) + "\n"); continue; }
      if (Regex.IsMatch(st, @"^FLUSH\s+PRIVILEGES$", I)) { if (Get(s, "skipgrants", "0") == "1") File.WriteAllText(Path.Combine(Fx, "flushed_" + Get(s, "pid", "")), "x"); continue; }
      m = Regex.Match(st, @"^ALTER\s+USER\s+(IF\s+EXISTS\s+)?'([^']*)'@'([^']*)'\s+IDENTIFIED\s+BY\s+'([^']*)'$", I);
      if (m.Success) {
        if (ctl == "failalter") {
          // As the real client on a syntax error: the statement is quoted - with the password in it.
          try { File.AppendAllText(Path.Combine(Fx, "captured.txt"), m.Groups[4].Value + "\n", U); } catch { }
          Cry("ERROR 1064 (42000) at line " + n + ": You have an error in your SQL syntax; check the manual that corresponds to your MariaDB server version for the right syntax to use near '" + st + "' at line 1\n");
          return 1;
        }
        if (Get(s, "skipgrants", "0") == "1" && !Flushed(s)) { Cry("ERROR 1290 (HY000) at line " + n + ": The MariaDB server is running with the --skip-grant-tables option so it cannot execute this statement\n"); return 1; }
        string key = m.Groups[2].Value + "@" + m.Groups[3].Value;
        if (!u.ContainsKey(key)) { if (m.Groups[1].Success) continue; Cry("ERROR 1396 (HY000) at line " + n + ": Operation ALTER USER failed for '" + m.Groups[2].Value + "'@'" + m.Groups[3].Value + "'\n"); return 1; }
        u[key] = Hash(m.Groups[4].Value);
        SaveUsers(data, u);
        try { File.AppendAllText(Path.Combine(Fx, "captured.txt"), m.Groups[4].Value + "\n", U); } catch { }
        continue;
      }
      m = Regex.Match(st, @"^DROP\s+USER\s+(IF\s+EXISTS\s+)?'([^']*)'@'([^']*)'$", I);
      if (m.Success) {
        string key = m.Groups[2].Value + "@" + m.Groups[3].Value;
        if (!u.ContainsKey(key)) { if (m.Groups[1].Success) continue; Cry("ERROR 1396 (HY000) at line " + n + ": Operation DROP USER failed\n"); return 1; }
        u.Remove(key);
        SaveUsers(data, u);
        continue;
      }
      m = Regex.Match(st, @"^DROP\s+DATABASE\s+IF\s+EXISTS\s+`?(\w+)`?$", I);
      if (m.Success) { string dir = Path.Combine(data, m.Groups[1].Value); if (Directory.Exists(dir)) Directory.Delete(dir, true); continue; }
      Cry("ERROR 1064 (42000) at line " + n + ": the fake does not know the statement " + st.Split(' ')[0] + "\n");
      return 1;
    }
    return 0;
  }
  static int Install(Dictionary<string, string> o) {
    string ctl = Ctl();
    if (!o.ContainsKey("datadir")) { Cry("no --datadir\n"); return 1; }
    string data = o["datadir"].TrimEnd('\\', '/');
    string parent = Path.GetDirectoryName(data);
    if (!Directory.Exists(parent)) { Cry("Can't create data directory '" + data + "' (intermediate directories do not exist)\n"); return 1; }
    if (Directory.Exists(data) && Directory.GetFileSystemEntries(data).Length > 0) { Cry("ERROR : Data directory " + data + " is not empty. Only new or empty existing directories are accepted for --datadir\n"); return 1; }
    Directory.CreateDirectory(Path.Combine(data, "mysql"));
    File.WriteAllText(Path.Combine(data, "mysql", "db.opt"), "fake", U);
    if (ctl == "fail") { Cry("fake: mariadb-install-db failed in the middle\n"); return 1; }
    if (ctl == "hang") Hang();
    Directory.CreateDirectory(Path.Combine(data, "test"));
    string pc = Environment.MachineName.ToLowerInvariant();
    File.WriteAllText(Path.Combine(data, "fake_users.txt"), "root@localhost=\nroot@" + pc + "=\nroot@127.0.0.1=\nroot@::1=\n@localhost=\nmariadb.sys@localhost=locked\n", U);
    string port = Get(o, "port", "3306");
    File.WriteAllText(Path.Combine(data, "my.ini"), "[mysqld]\r\ndatadir=" + data.Replace('\\', '/') + "\r\nport=" + port + "\r\n[client]\r\nport=" + port + "\r\nplugin-dir=C:/fake/unpack/lib/plugin\r\n", U);
    File.WriteAllText(Path.Combine(data, pc + ".err"), "fake install log\r\n", U);
    Say("Running bootstrap\nCreating my.ini file\nCreation of the database was successful\n");
    return 0;
  }
}
'@
$FakeExe = Join-Path $Fx 'fake.exe'
Add-Type -TypeDefinition $fakeSource -OutputAssembly $FakeExe -OutputType ConsoleApplication
$FakeNames = @('mariadbd.exe', 'mariadb-install-db.exe', 'mariadb.exe', 'mariadb-admin.exe')
$OtherBin = Join-Path $Fx 'other\bin'
[void][IO.Directory]::CreateDirectory($OtherBin)
Copy-Item -LiteralPath $FakeExe -Destination (Join-Path $OtherBin 'mariadbd.exe')

# A fake archive of MariaDB: the tree mariadb-12.3.4-winx64/ (the fakes in bin\, a .pdb, include\, share\, lib\plugin), then $More names.
# $NoiseBytes - a file of noise in share\, so that the archive is big enough to be broken off in the middle.
function New-FakeArchive {
  param([string]$ZipPath, [string]$Version = '', [string[]]$More = @(), [int]$NoiseBytes = 0)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($ZipPath))
  $zipStream = [IO.File]::Open($ZipPath, [IO.FileMode]::Create)
  $zip = New-Object IO.Compression.ZipArchive($zipStream, [IO.Compression.ZipArchiveMode]::Create)
  try {
    $exeBytes = [IO.File]::ReadAllBytes($FakeExe)
    $parts = [ordered]@{}
    foreach ($fakeName in $FakeNames) { $parts["mariadb-12.3.4-winx64/bin/$fakeName"] = $exeBytes }
    if ($Version) { $parts['mariadb-12.3.4-winx64/bin/mariadbd.exe.ver'] = $Utf8.GetBytes($Version) }
    $parts['mariadb-12.3.4-winx64/bin/server.pdb'] = $Utf8.GetBytes('pdb')
    $parts['mariadb-12.3.4-winx64/include/mysql.h'] = $Utf8.GetBytes('header')
    $parts['mariadb-12.3.4-winx64/include/mysql/plugin.h'] = $Utf8.GetBytes('header')
    $parts['mariadb-12.3.4-winx64/share/english/errmsg.sys'] = $Utf8.GetBytes('errmsg')
    $parts['mariadb-12.3.4-winx64/lib/plugin/readme.txt'] = $Utf8.GetBytes('plugins')
    if ($NoiseBytes -gt 0) { $noise = New-Object byte[] $NoiseBytes; (New-Object Random(32)).NextBytes($noise); $parts['mariadb-12.3.4-winx64/share/noise.bin'] = $noise }
    foreach ($dirName in 'mariadb-12.3.4-winx64/', 'mariadb-12.3.4-winx64/bin/', 'mariadb-12.3.4-winx64/include/', 'mariadb-12.3.4-winx64/data/') { [void]$zip.CreateEntry($dirName) }
    foreach ($partName in @($parts.Keys) + @($More)) {
      $partBytes = if ($parts.Contains($partName)) { $parts[$partName] } else { $Utf8.GetBytes('escaped') }
      $entryStream = $zip.CreateEntry($partName).Open()
      try { $entryStream.Write($partBytes, 0, $partBytes.Length) } finally { $entryStream.Dispose() }
    }
  } finally { $zip.Dispose(); $zipStream.Dispose() }
  return $ZipPath
}
$Arc = Join-Path $TempRoot 'arc'
$GoodZip = New-FakeArchive (Join-Path $Arc 'good.zip')
$OldZip = New-FakeArchive (Join-Path $Arc 'v1233.zip') '12.3.3'
$SlipZip = New-FakeArchive (Join-Path $Arc 'slip.zip') '' @('../escape.txt')
$OutZip = New-FakeArchive (Join-Path $Arc 'outside.zip') '' @('other/readme.txt')
$UpZip = New-FakeArchive (Join-Path $Arc 'updot.zip') '' @('mariadb-12.3.4-winx64/../../x')
$BigZip = New-FakeArchive (Join-Path $Arc 'big.zip') '' @() 400000
$BigSha = Get-Sha $BigZip
$BigData = [IO.File]::ReadAllBytes($BigZip)
$GoodSha = Get-Sha $GoodZip
$GoodBytes = (New-Object IO.FileInfo($GoodZip)).Length
"== Fakes: fake.exe as $($FakeNames -join ', '), java.exe; good.zip $GoodBytes bytes, SHA-256 $GoodSha; L2LDT_FX=$Fx"
$pauseLine = '$RetryPauseSec = 5 '
$GetText = Read-Crlf $GetSrc
if ($GetText.Split([string[]]@($pauseLine), 'None').Count -ne 2) { "FAILED - the pause between two tries is not in 36_download_lib.ps1 as this harness knows it"; exit 1 }
$GetText = $GetText.Replace($pauseLine, '$RetryPauseSec = 0 ')
# The file server: http://127.0.0.1:<port>/<key> gives $FileServer.Files[<key>], what goes wrong is in $FileServer.Modes[<key>].
$serverTree = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'ClientGeodataStepTest.ps1'), [ref]$null, [ref]$null)
$serverNode = $serverTree.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$FileServerCode') }, $true)
Add-Type -TypeDefinition $serverNode.Right.Find({ param($node) $node -is [System.Management.Automation.Language.StringConstantExpressionAst] }, $true).Value
$FileServer = New-Object L2DriveServer
$FileServer.Start()

# ---- cases ----
# A case: a game folder with copies of the step, its library, the keeper and the library of the download in setup\ ($Texts - file name ->
# text of a mutant copy).
function New-Case {
  param([string]$Name, [string]$ProjName = 'p', [hashtable]$Texts = @{})
  $projDir = Join-Path (Join-Path $Cases $Name) $ProjName
  $setupDir = Join-Path $projDir 'setup'
  [void][IO.Directory]::CreateDirectory((Join-Path $setupDir 'logs'))
  foreach ($copyFrom in @($StepSrc, $LibSrc, $RunSrc)) {
    $leaf = Split-Path -Leaf $copyFrom
    $copyText = if ($Texts.ContainsKey($leaf)) { $Texts[$leaf] } else { Read-Crlf $copyFrom }
    [IO.File]::WriteAllText((Join-Path $setupDir $leaf), $copyText, $Utf8)
  }
  $getName = '36_download_lib.ps1'
  [IO.File]::WriteAllText((Join-Path $setupDir $getName), $(if ($Texts.ContainsKey($getName)) { $Texts[$getName] } else { $GetText }), $Utf8)
  return [pscustomobject]@{ Name = $Name; Proj = $projDir; Setup = $setupDir; Step = (Join-Path $setupDir '32_local_db.ps1'); Run = (Join-Path $setupDir '32_local_db_run.ps1')
    Log = (Join-Path $setupDir 'logs\32_local_db.log'); RunLog = (Join-Path $setupDir 'logs\32_local_db_run.log'); Lock = (Join-Path $setupDir 'logs\32_local_db.lock')
    State = (Join-Path $setupDir 'logs\32_local_db_state.json'); Program = (Join-Path $projDir 'tools\mariadb'); Daemon = (Join-Path $projDir 'tools\mariadb\bin\mariadbd.exe')
    DbDir = (Join-Path $projDir 'database'); DataDir = (Join-Path $projDir 'database\data'); MyIni = (Join-Path $projDir 'database\my.ini')
    Mark = (Join-Path $projDir 'database\local_db.json'); ArcDir = (Join-Path $projDir 'backup\mariadb') }
}
function Assert-LocalUrl {
  param([string]$Url)
  if (($Url -match '^\s*(?i)(https?|ftp)://') -and (-not $Url.StartsWith("http://127.0.0.1:$($FileServer.Port)/"))) { throw "REFUSED: the harness never starts step 32 with the address $Url (a real download)" }
  if (-not $Url) { throw 'REFUSED: no -ArchiveUrl - step 32 would take the address of archive.mariadb.org' }
}
function Get-StepArgs {
  param([string]$Url, [string]$Sha, [long]$ZipBytes, [bool]$Pinned, [int]$First, [int]$Last, [string[]]$Extra)
  Assert-LocalUrl $Url
  $stepArgs = @('-ArchiveUrl', $Url)
  if (-not $Pinned) { $stepArgs += @('-ArchiveSha256', $Sha, '-ArchiveBytes', "$ZipBytes") }
  return ($stepArgs + @('-PortFirst', "$First", '-PortLast', "$Last", '-StartTimeoutSec', '60') + @($Extra))
}
function Invoke-Step32 {
  param($Case, [string[]]$Extra = @(), [string]$Url = $GoodZip, [string]$Sha = $GoodSha, [long]$ZipBytes = $GoodBytes, [switch]$Pinned, [int]$First = 47400, [int]$Last = 47409, [int]$TimeoutMs = 240000)
  $stepArgs = Get-StepArgs $Url $Sha $ZipBytes ([bool]$Pinned) $First $Last $Extra
  $run = Invoke-Exe $PsExe (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $Case.Step) + $stepArgs) $TimeoutMs
  $logText = Read-Text $Case.Log
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 32 ' }) | Select-Object -Last 1
  return @{ Code = $run.Code; End = "$endLine"; Log = $logText; Out = $run.Out }
}
# The arguments of a run of step 32 that downloads big.zip from the server; $Mode - what goes wrong there.
function Get-DownloadArgs {
  param([string]$Key, [string]$Mode)
  $FileServer.Files[$Key] = $BigData
  $FileServer.Modes[$Key] = $Mode
  $FileServer.Forget($Key)
  return @{ Url = "http://127.0.0.1:$($FileServer.Port)/$Key/mariadb-12.3.4-winx64.zip"; Sha = $BigSha; ZipBytes = $BigData.Length }
}
function Get-PartBytes {
  param($Case)
  $partInfo = New-Object IO.FileInfo((Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip.part'))
  if ($partInfo.Exists) { return $partInfo.Length }
  return 0
}
# Such a run; Asked - the first byte of every request, Part - the bytes of the .part after it.
function Invoke-Download {
  param($Case, [string]$Key, [string]$Mode)
  $getArgs = Get-DownloadArgs $Key $Mode
  $getRun = Invoke-Step32 $Case @() @getArgs
  $getRun.Asked = @($FileServer.Asked($Key))
  $getRun.Part = Get-PartBytes $Case
  return $getRun
}
# Kills the step alone when its curl has written something of the archive, and looks for 3 s whether that curl ends with it; one that stays
# is stopped here. @{ Curls; Alive }.
function Stop-DownloadingStep {
  param($Case, [string]$Key)
  $getArgs = Get-DownloadArgs $Key 'slow'
  $slowStep = Start-Hidden $PsExe (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $Case.Step) + (Get-StepArgs $getArgs.Url $getArgs.Sha $getArgs.ZipBytes $false 47400 47409 @()))
  $partPath = Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip.part'
  [void](Wait-Until { [IO.File]::Exists($partPath) -and ($(try { $live = [IO.File]::Open($partPath, 'Open', 'Read', 'ReadWrite, Delete'); $live.Length; $live.Dispose() } catch { 0 }) -gt 1000) } 60)
  $curls = @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($slowStep.Id) AND Name = 'curl.exe'" | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue })
  Stop-Own $slowStep
  [void](Wait-Until { @($curls | Where-Object { -not $_.HasExited }).Count -eq 0 } 3)
  $aliveCurls = @($curls | Where-Object { -not $_.HasExited })
  foreach ($orphan in $aliveCurls) { try { $orphan.Kill() } catch { } }
  return @{ Curls = $curls.Count; Alive = $aliveCurls.Count }
}
function Invoke-Run {
  param($Case, [string[]]$RunArgs, [int]$TimeoutMs = 120000)
  $run = Invoke-Exe $PsExe (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $Case.Run) + $RunArgs) $TimeoutMs
  return @{ Code = $run.Code; Out = $run.Out; Log = (Read-Text $Case.RunLog) }
}
# The stamp of -Start of a case (setup\logs\32_local_db_keep.start), written $SecondsAgo ago (below 0 - in the future).
function Set-Stamp {
  param($Case, [int]$SecondsAgo)
  Write-Text (Join-Path $Case.Setup 'logs\32_local_db_keep.start') "$([DateTime]::UtcNow.AddSeconds(-$SecondsAgo).Ticks)"
}
function Set-Ctl {
  param([string]$CtlName, [string]$Mode)
  $ctlFile = Join-Path $Fx "ctl_$CtlName.txt"
  if ($Mode) { Write-Text $ctlFile $Mode } elseif ([IO.File]::Exists($ctlFile)) { [IO.File]::Delete($ctlFile) }
}
# The runs of the fakes whose command line names $Needle: objects Name, Id, Cmd, Parent ('1' / '0' / '').
function Get-Calls {
  param([string]$Needle)
  $callText = Read-Text (Join-Path $Fx 'calls.log')
  $rows = @()
  foreach ($callLine in $callText.Split("`n")) {
    if (-not $callLine) { continue }
    $cells = $callLine.Split([char[]]@('|'), 3)
    if ($cells.Count -lt 3) { continue }
    if (-not $cells[2].ToLowerInvariant().Contains($Needle.ToLowerInvariant())) { continue }
    $parentFlag = ''
    $cmdText = $cells[2]
    if ($cmdText -match '\|parent=([01])$') { $parentFlag = $Matches[1]; $cmdText = $cmdText.Substring(0, $cmdText.Length - 9) }
    $rows += [pscustomobject]@{ Name = $cells[0]; Id = [int]$cells[1]; Cmd = $cmdText; Parent = $parentFlag }
  }
  return $rows
}
function Get-Captured {
  param()
  return @((Read-Text (Join-Path $Fx 'captured.txt')).Split("`n") | Where-Object { $_ })
}
# The files under $Folder that hold $Secret (ASCII or UTF-16LE).
function Find-Secret {
  param([string]$Folder, [string]$Secret)
  if ((-not $Secret) -or (-not [IO.Directory]::Exists($Folder))) { return @() }
  $latin = [Text.Encoding]::GetEncoding(28591)
  $wide = -join ($Secret.ToCharArray() | ForEach-Object { "$_" + [char]0 })
  $hits = @()
  foreach ($file in @(Get-ChildItem -LiteralPath $Folder -Recurse -Force -File)) {
    try {
      $stream = New-Object IO.FileStream($file.FullName, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
      try { $buffer = New-Object byte[] $stream.Length; [void]$stream.Read($buffer, 0, $buffer.Length) } finally { $stream.Dispose() }
    } catch { continue }
    $flat = $latin.GetString($buffer)
    if (($flat.IndexOf($Secret, [StringComparison]::Ordinal) -ge 0) -or ($flat.IndexOf($wide, [StringComparison]::Ordinal) -ge 0)) { $hits += $file.FullName }
  }
  return $hits
}
function Read-Mark {
  param($Case)
  if (-not [IO.File]::Exists($Case.Mark)) { return $null }
  return (ConvertFrom-Json (Read-Text $Case.Mark))
}
function Read-Users {
  param($Case)
  $users = @{}
  foreach ($userLine in (Read-Text (Join-Path $Case.DataDir 'fake_users.txt')).Split("`n")) { $eq = $userLine.IndexOf('='); if ($eq -gt 0) { $users[$userLine.Substring(0, $eq)] = $userLine.Substring($eq + 1) } }
  return $users
}
function Get-OwnCount {
  param($Case)
  return @(Find-L2LocalDbProcess $Case.Proj).Count
}
function Start-Hidden {
  param([string]$FilePath, [string[]]$ExeArgs)
  $started = Start-Process -FilePath $FilePath -ArgumentList ((@($ExeArgs | ForEach-Object { ConvertTo-Arg $_ })) -join ' ') -WindowStyle Hidden -PassThru
  $script:Spawned.Add($started)
  return $started
}
# A fake Game server of a case folder: <case>\tools\jdk\bin\<ExeName> with GameServer.jar on its command line (as run\game.bat starts
# it); it waits until the rule of the library sees it as the server of that folder.
function Start-FakeJava {
  param($Case, [string]$ExeName = 'java.exe')
  $javaExe = Join-Path $Case.Proj "tools\jdk\bin\$ExeName"
  if (-not [IO.File]::Exists($javaExe)) {
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($javaExe))
    Copy-Item -LiteralPath $FakeExe -Destination $javaExe
  }
  $javaProc = Start-Hidden $javaExe @('-Xmx1g', '-jar', '..\libs\GameServer.jar')
  for ($i = 0; $i -lt 50; $i++) {
    $seen = Select-L2LocalDbServers $Case.Proj @(Get-CimInstance Win32_Process -Filter "ProcessId=$($javaProc.Id)")
    if ($seen.Own -contains $javaProc.Id) { break }
    Start-Sleep -Milliseconds 100
  }
  return $javaProc
}
function Stop-Own {
  param($Victim)
  if ($Victim) { try { if (-not $Victim.HasExited) { $Victim.Kill(); [void]$Victim.WaitForExit(10000) } } catch { } }
}
function Open-Listener {
  param([int]$ListenPort)
  $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Parse('127.0.0.1'), $ListenPort)
  $listener.Start()
  $script:OpenSockets.Add($listener)
  return $listener
}
function Close-Listener {
  param($OpenOne)
  try { $OpenOne.Stop() } catch { }
  [void]$script:OpenSockets.Remove($OpenOne)
}
# A library copy with a fix taken back, dot-sourced in a child scope; $Call runs there with the case root: what it returns.
function Invoke-MutantLib {
  param([string]$LibText, [string]$FileName, [scriptblock]$Call, $CallArg)
  $mutFile = Join-Path $Cases $FileName
  [IO.File]::WriteAllText($mutFile, $LibText, $Utf8)
  return (& { param($libFile, $callBlock, $callValue) . $libFile; & $callBlock $callValue } $mutFile $Call $CallArg)
}
# Lines "Access denied" in the error log of the database of a case (read while the database writes it).
function Get-DeniedCount {
  param($Case)
  return ([regex]::Matches((Read-Text (Join-Path $Case.DbDir 'logs\mariadb.err')), 'Access denied')).Count
}
function Wait-Until {
  param([scriptblock]$Condition, [int]$Seconds)
  $until = (Get-Date).AddSeconds($Seconds)
  do { if (& $Condition) { return $true }; Start-Sleep -Milliseconds 250 } while ((Get-Date) -lt $until)
  return $false
}
function Get-Keepers {
  param($Case)
  return @(Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { ($_.ProcessId -ne $PID) -and "$($_.CommandLine)".Contains($Case.Run) -and ("$($_.CommandLine)" -match ' -Keep') })
}
# Nothing left behind: every process this harness started (an executable under -TempRoot, a powershell naming a case folder).
function Stop-Everything {
  param()
  foreach ($listener in $script:OpenSockets.ToArray()) { try { $listener.Stop() } catch { } }
  $script:OpenSockets.Clear()
  foreach ($spawnedProc in $script:Spawned.ToArray()) { Stop-Own $spawnedProc }
  $parentId = (Get-CimInstance Win32_Process -Filter "ProcessId=$PID").ParentProcessId
  foreach ($leftProc in @(Get-CimInstance Win32_Process)) {
    if (($leftProc.ProcessId -eq $PID) -or ($leftProc.ProcessId -eq $parentId)) { continue }
    $exePath = [string]$leftProc.ExecutablePath
    $ownExe = $exePath -and $exePath.StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase)
    $ownShell = ($leftProc.Name -ieq 'powershell.exe') -and "$($leftProc.CommandLine)".ToLowerInvariant().Contains(($Cases + '\').ToLowerInvariant())
    if ($ownExe -or $ownShell) { try { Stop-Process -Id $leftProc.ProcessId -Force -ErrorAction Stop } catch { } }
  }
}

# The library in this process (for its own checks); its notes are collected.
. $LibSrc
$L2LocalDbNote = { param($noteEntry) $script:Notes.Add($noteEntry) }

try {
  "== Static: the new files of setup\"
  $setupDir = Join-Path $Root 'setup'
  foreach ($newName in '32_local_db.ps1', '32_local_db_lib.ps1', '32_local_db_run.ps1', '32_local_db.bat', '32_local_db_undo.bat', '32_local_db_stop.bat') {
    $newFile = Join-Path $setupDir $newName
    $raw = if ([IO.File]::Exists($newFile)) { [IO.File]::ReadAllBytes($newFile) } else { [byte[]]@() }
    $rawText = [Text.Encoding]::ASCII.GetString($raw)
    Check "${newName}: there, ASCII only, CRLF line ends only" (($raw.Length -gt 0) -and (-not ($raw | Where-Object { $_ -gt 127 } | Select-Object -First 1)) -and (($rawText -replace "`r`n", '') -notmatch "[`r`n]"))
  }
  foreach ($batPair in @(@('32_local_db.bat', '32_local_db.ps1" %*', '32_local_db.log'), @('32_local_db_undo.bat', '32_local_db.ps1" -Undo', '32_local_db.log'), @('32_local_db_stop.bat', '32_local_db_run.ps1" -Stop', '32_local_db_run.log'))) {
    $batRows = @((Read-Crlf (Join-Path $setupDir $batPair[0])) -split "`r`n")
    $callRow = -1
    for ($i = 0; $i -lt $batRows.Count; $i++) { if ($batRows[$i] -match ('^powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0' + [regex]::Escape($batPair[1]) + '$')) { $callRow = $i } }
    $okBat = ($callRow -ge 0) -and ($batRows[$callRow + 1] -eq 'if errorlevel 1 (') -and ($batRows[$callRow + 3] -match "FAILED.*setup\\logs\\$([regex]::Escape($batPair[2]))") -and ($batRows[$callRow + 4] -eq ') else (') -and ($batRows[$callRow + 6] -match "FINISHED.*setup\\logs\\$([regex]::Escape($batPair[2]))")
    Check "$($batPair[0]): runs $($batPair[1]), then if errorlevel 1 ( FAILED - setup\logs\$($batPair[2]) ) else ( FINISHED )" $okBat
  }
  $clashStep = Get-NameClashes @($StepSrc, $LibSrc)
  Check "step + library: no case-blind name clashes$(if ($clashStep) { ': ' + ($clashStep -join '; ') })" ($clashStep.Count -eq 0)
  # The library of the download is dot-sourced into this one function: nothing it sets there may be a name of the function.
  $getFnNode = ([System.Management.Automation.Language.Parser]::ParseFile($StepSrc, [ref]$null, [ref]$null)).Find({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq 'Get-L2LocalDbArchive') }, $true)
  $getFnFile = Join-Path $Cases 'get_archive_fn.ps1'
  [IO.File]::WriteAllText($getFnFile, $getFnNode.Extent.Text, $Utf8)
  $getFnNames = @($getFnNode.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true) | ForEach-Object { $_.VariablePath.UserPath })
  $getSets = @(([System.Management.Automation.Language.Parser]::ParseFile($GetSrc, [ref]$null, [ref]$null)).EndBlock.Statements | Where-Object { $_ -is [System.Management.Automation.Language.AssignmentStatementAst] } | ForEach-Object { ($_.Left.Extent.Text -replace '^\$(script:)?', '') })
  $clashGet = @(Get-NameClashes @($getFnFile, $GetSrc)) + @($getSets | Where-Object { $getFnNames -contains $_ })
  Check "Get-L2LocalDbArchive + 36_download_lib.ps1: no case-blind name clashes, none of the $($getSets.Count) names the library sets is one of the function$(if ($clashGet) { ': ' + ($clashGet -join '; ') })" (($getSets.Count -gt 8) -and ($getFnNames.Count -gt 5) -and ($clashGet.Count -eq 0))
  $clashRun = Get-NameClashes @($RunSrc, $LibSrc)
  Check "keeper + library: no case-blind name clashes$(if ($clashRun) { ': ' + ($clashRun -join '; ') })" ($clashRun.Count -eq 0)
  $clashSelf = Get-NameClashes @($PSCommandPath, $LibSrc)
  Check "this harness + library: no case-blind name clashes$(if ($clashSelf) { ': ' + ($clashSelf -join '; ') })" ($clashSelf.Count -eq 0)
  $mutClash = Get-Mutant $LibSrc 'a name spelt in two cases' @("function Write-L2LocalDbNote {`r`n  param([string]`$NoteText)", "function Write-L2LocalDbNote {`r`n  param([string]`$noteText)")
  $mutClashFile = Join-Path $Cases 'mut_clash_lib.ps1'
  [IO.File]::WriteAllText($mutClashFile, $mutClash, $Utf8)
  $clashMut = Get-NameClashes @($StepSrc, $mutClashFile)
  Check "mutant 'a name spelt in two cases' caught: $($clashMut -join '; ')" ($clashMut.Count -gt 0)
  $libTree = [System.Management.Automation.Language.Parser]::ParseFile($LibSrc, [ref]$null, [ref]$null)
  $libTop = @($libTree.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  $libFns = @($libTree.FindAll({ param($node) $node -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true))
  Check "library: only function definitions at its top (it is dot-sourced) - $($libTop.Count) other statement(s)" ($libTop.Count -eq 0)
  Check "library: every function named *-L2LocalDb* and declaring param() ($($libFns.Count) functions)" (($libFns.Count -gt 10) -and (@($libFns | Where-Object { ($_.Name -notmatch '^[A-Z][A-Za-z]+-L2LocalDb') -or (-not $_.Body.ParamBlock) }).Count -eq 0))
  foreach ($needFn in 'Get-L2LocalDbState', 'Find-L2LocalDbProcess', 'Test-L2LocalDbAlive', 'Start-L2LocalDb', 'Stop-L2LocalDb', 'New-L2LocalDbRoot', 'Get-L2LocalDbLogin', 'Select-L2LocalDbServers', 'Get-L2LocalDbServerSet', 'Get-L2LocalDbIniForeign', 'Select-L2LocalDbForeignJava', 'Get-L2LocalDbRunForeign', 'Get-L2LocalDbLockPath', 'Enter-L2LocalDbLock', 'Test-L2LocalDbLock', 'Open-L2LocalDbLock') {
    Check "library: $needFn is there" (@($libFns | Where-Object { $_.Name -eq $needFn }).Count -eq 1)
  }

  "== A fresh folder: the program, the data folder, root closed"
  $c1 = New-Case 'fresh'
  $capturedBefore = (Get-Captured).Count
  $r = Invoke-Step32 $c1
  Check "fresh: exit 0, SETUP 32 FINISHED (code $($r.Code), end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 FINISHED*'))
  $mark1 = Read-Mark $c1
  Check 'fresh: the mark - format 1, state ready, version 12.3.4, no port in it' ($mark1 -and ($mark1.format -eq 1) -and ($mark1.state -eq 'ready') -and ($mark1.version -eq '12.3.4') -and (-not ($mark1.PSObject.Properties.Name -contains 'port')))
  Check 'fresh: tools\mariadb\bin\mariadbd.exe and the other programs are there' (@($FakeNames | Where-Object { -not [IO.File]::Exists((Join-Path $c1.Program "bin\$_")) }).Count -eq 0)
  Check 'fresh: no *.pdb and no include\ in tools\mariadb (share\, lib\plugin kept)' ((@(Get-ChildItem -LiteralPath $c1.Program -Recurse -Filter '*.pdb').Count -eq 0) -and (-not [IO.Directory]::Exists((Join-Path $c1.Program 'include'))) -and [IO.File]::Exists((Join-Path $c1.Program 'share\english\errmsg.sys')) -and [IO.File]::Exists((Join-Path $c1.Program 'lib\plugin\readme.txt')))
  $rec1 = if ([IO.File]::Exists($c1.State)) { ConvertFrom-Json (Read-Text $c1.State) } else { $null }
  $print1 = "$((New-Object IO.FileInfo($c1.Daemon)).Length)|$((New-Object IO.FileInfo($c1.Daemon)).LastWriteTimeUtc.Ticks)"
  Check "fresh: the record - format 1, kind mariadb, version 12.3.4, sha256 of the archive, the print length|last write of bin\mariadbd.exe, target_dir relative 'tools\mariadb' (no full path in it)" ($rec1 -and ($rec1.format -eq 1) -and ($rec1.kind -eq 'mariadb') -and ($rec1.version -eq '12.3.4') -and ($rec1.sha256 -eq $GoodSha) -and ($rec1.daemon_print -eq $print1) -and ($rec1.target_dir -ceq 'tools\mariadb') -and (-not (Read-Text $c1.State).Contains($c1.Proj.Replace('\', '\\'))))
  Check 'fresh: no archive, .part or .unpack left in backup\mariadb' (@(Get-ChildItem -LiteralPath $c1.ArcDir -Force -ErrorAction SilentlyContinue).Count -eq 0)
  $ini1 = Read-Text $c1.MyIni
  Check 'fresh: my.ini - [mysqld] datadir (full path, forward slashes), port=47400, bind-address=127.0.0.1, log-error, [client] port' ($ini1.Contains("datadir=$($c1.DataDir.Replace('\', '/'))`n") -and ($ini1 -match '(?m)^\[mysqld\]\n(.*\n)*port=47400\n') -and $ini1.Contains("bind-address=127.0.0.1`n") -and $ini1.Contains('log-error=') -and ($ini1 -match '(?m)^\[client\]\nport=47400$'))
  Check 'fresh: my.ini [mysqld] has log_warnings=1 (the probes without a password do not fill the error log)' ($ini1 -match '(?m)^\[mysqld\]\n(.*\n)*log_warnings=1\n(.*\n)*\[client\]')
  Check 'fresh: my.ini has no plugin-dir and no password line'((-not ($ini1 -match '(?i)plugin-dir')) -and (-not ($ini1 -match '(?im)^\s*password')))
  Check 'fresh: database\data\my.ini of mariadb-install-db is deleted' (-not [IO.File]::Exists((Join-Path $c1.DataDir 'my.ini')))
  Check 'fresh: the database test is dropped' (-not [IO.Directory]::Exists((Join-Path $c1.DataDir 'test')))
  $users1 = Read-Users $c1
  $secret1 = @(Get-Captured | Select-Object -Skip $capturedBefore)
  $rootSecret1 = if ($secret1.Count -gt 0) { $secret1[0] } else { '' }
  Check "fresh: one password given to ALTER USER (three accounts: $($secret1.Count) lines), 24 letters of the alphabet without the ones easy to mix up" (($secret1.Count -eq 3) -and (@($secret1 | Sort-Object -Unique).Count -eq 1) -and ($rootSecret1.Length -eq 24) -and (@($rootSecret1.ToCharArray() | Where-Object { -not $PwLetters.Contains([string]$_) }).Count -eq 0))
  $wantHash = Get-TextSha $rootSecret1
  Check 'fresh: root@localhost, root@127.0.0.1, root@::1 have that password' ($wantHash -and ($users1['root@localhost'] -eq $wantHash) -and ($users1['root@127.0.0.1'] -eq $wantHash) -and ($users1['root@::1'] -eq $wantHash))
  Check "fresh: root@<PC> and the anonymous account are dropped, mariadb.sys kept (accounts: $(@($users1.Keys) -join ', '))" ((-not $users1.ContainsKey("root@$($env:COMPUTERNAME.ToLowerInvariant())")) -and (-not $users1.ContainsKey('@localhost')) -and $users1.ContainsKey('mariadb.sys@localhost') -and ($users1.Count -eq 4))
  $calls1 = @(Get-Calls $c1.Proj)
  $install1 = @($calls1 | Where-Object { $_.Name -eq 'mariadb-install-db' })
  Check "fresh: mariadb-install-db once, without --service and --password, with --datadir and --port ($($install1.Count) call(s))" (($install1.Count -eq 1) -and (-not ($install1[0].Cmd -match '(?i)--service|--password')) -and $install1[0].Cmd.Contains("--datadir=$($c1.DataDir)") -and $install1[0].Cmd.Contains('--port=47400'))
  Check 'fresh: database\ was there before mariadb-install-db ran' (($install1.Count -eq 1) -and ($install1[0].Parent -eq '1'))
  $servers1 = @($calls1 | Where-Object { ($_.Name -eq 'mariadbd') -and ($_.Cmd -notmatch '--version') })
  Check "fresh: the database of the step ran only without the network - --skip-networking --enable-named-pipe --socket=<random> ($($servers1.Count) run(s))" (($servers1.Count -eq 1) -and (@($servers1 | Where-Object { ($_.Cmd -notmatch '--skip-networking') -or ($_.Cmd -notmatch '--enable-named-pipe') -or ($_.Cmd -notmatch '--socket=l2ldb_[0-9a-f]{32}') -or ($_.Cmd -match '--skip-grant-tables') }).Count -eq 0) -and $servers1[0].Cmd.Contains("--defaults-file=`"$($c1.MyIni)`""))
  Check 'fresh: that first run of the database already has --innodb-flush-log-at-trx-commit=2 (29.12)' (($servers1.Count -eq 1) -and ($servers1[0].Cmd -match ' --innodb-flush-log-at-trx-commit=2(\s|$)'))
  Check 'fresh: the database of the step is stopped at the end' ((Get-OwnCount $c1) -eq 0)
  $secretFiles1 = @(Find-Secret $TempRoot $rootSecret1 | Where-Object { $_ -ne (Join-Path $Fx 'captured.txt') })
  Check "fresh: the root password is in no file of the temporary root, ASCII or UTF-16 (the fake's own captured.txt aside)$(if ($secretFiles1) { ': ' + ($secretFiles1 -join ', ') })" ($rootSecret1 -and ($secretFiles1.Count -eq 0))
  Check 'fresh: the root password is on no command line of the programs and not on the screen of the step' ($rootSecret1 -and (-not ((Read-Text (Join-Path $Fx 'calls.log')).Contains($rootSecret1))) -and (-not $r.Out.Contains($rootSecret1)))
  Check 'fresh: MYSQL_PWD of this harness is not set (the clients get it in their own process only)' (-not $env:MYSQL_PWD)
  $dbPrint1 = Get-DirPrint $c1.DbDir

  "== Again: made already"
  $r = Invoke-Step32 $c1
  Check "again: exit 0, FINISHED, nothing else to do (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 FINISHED*nothing else to do*'))
  Check 'again: no download, no new mariadb-install-db, database\ unchanged' ((-not $r.Log.Contains('Downloading')) -and (@(Get-Calls $c1.Proj | Where-Object { $_.Name -eq 'mariadb-install-db' }).Count -eq 1) -and ((Get-DirPrint $c1.DbDir) -eq $dbPrint1))

  "== Undo and the program put back"
  $r = Invoke-Step32 $c1 @('-Undo')
  Check "undo: exit 0, SETUP 32 UNDO FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 UNDO FINISHED*'))
  Check 'undo: tools\mariadb and the record are gone, backup\mariadb holds nothing' ((-not [IO.Directory]::Exists($c1.Program)) -and (-not [IO.File]::Exists($c1.State)) -and (@(Get-ChildItem -LiteralPath $c1.ArcDir -Force -ErrorAction SilentlyContinue).Count -eq 0))
  Check 'undo: database\ is the same, file by file (SHA-256)' ((Get-DirPrint $c1.DbDir) -eq $dbPrint1)
  $r = Invoke-Step32 $c1
  Check "ready without the program: exit 0, FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 FINISHED*'))
  Check 'ready without the program: the program and the record are back, no new mariadb-install-db, database\ unchanged' ([IO.File]::Exists($c1.Daemon) -and [IO.File]::Exists($c1.State) -and (@(Get-Calls $c1.Proj | Where-Object { $_.Name -eq 'mariadb-install-db' }).Count -eq 1) -and ((Get-DirPrint $c1.DbDir) -eq $dbPrint1))

  "== The library"
  $c0 = New-Case 'nomark'
  Check 'Get-L2LocalDbState: no mark - $null' ($null -eq (Get-L2LocalDbState $c0.Proj))
  $st1 = Get-L2LocalDbState $c1.Proj
  Check "Get-L2LocalDbState: ready, port 47400 from my.ini, the paths (state '$($st1.State)', port $($st1.Port))" ($st1 -and ($st1.State -eq 'ready') -and ($st1.Port -eq 47400) -and ($st1.MyIni -ieq $c1.MyIni) -and ($st1.DataDir -ieq $c1.DataDir) -and ($st1.Bin -ieq (Join-Path $c1.Program 'bin')))
  Check 'Get-L2LocalDbLogin: no Database.ini - $null' ($null -eq (Get-L2LocalDbLogin $c1.Proj))
  Check 'Test-L2LocalDbAlive: asleep - $false' (-not (Test-L2LocalDbAlive $c1.Proj))
  $s1 = Start-L2LocalDb $c1.Proj 30
  Check "Start-L2LocalDb: started (PID $($s1.ProcessId), port $($s1.Port), Already $($s1.Already))" ($s1 -and (-not $s1.Already) -and ($s1.Port -eq 47400) -and (Test-L2LocalDbAlive $c1.Proj))
  $own1 = @(Find-L2LocalDbProcess $c1.Proj)
  Check 'Find-L2LocalDbProcess: one own process - the one started' (($own1.Count -eq 1) -and ($own1[0].ProcessId -eq $s1.ProcessId))
  $s2 = Start-L2LocalDb $c1.Proj 30
  Check 'Start-L2LocalDb: a running own database is taken (Already, the same PID, still one process)' ($s2.Already -and ($s2.ProcessId -eq $s1.ProcessId) -and ((Get-OwnCount $c1) -eq 1))
  $r = Invoke-Step32 $c1
  Check "step again while the database runs: FINISHED, it runs (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like '*it runs, PID*'))
  $r = Invoke-Step32 $c1 @('-Undo')
  Check "undo while the own database runs: exit 1, UNDO FAILED, tools\mariadb kept (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 UNDO FAILED*runs*') -and [IO.File]::Exists($c1.Daemon))
  # Foreign processes: the program of another folder with this my.ini; the own program with the my.ini of another folder.
  $foreignIni = Join-Path $Cases 'foreign\database\my.ini'
  Write-Text $foreignIni "[mysqld]`r`nport=47409`r`n"
  $foreign1 = Start-Hidden (Join-Path $OtherBin 'mariadbd.exe') @('--fake-hang', "--defaults-file=$($c1.MyIni)")
  $foreign2 = Start-Hidden $c1.Daemon @('--fake-hang', "--defaults-file=$foreignIni")
  [void](Wait-Until { @(Get-Calls '--fake-hang').Count -ge 2 } 10)
  Check 'Find-L2LocalDbProcess: the program of another folder and the my.ini of another folder are not own (still one)' ((Get-OwnCount $c1) -eq 1)
  $mutFind = Get-Mutant $LibSrc 'own = the program only, no --defaults-file' @('([string]$_.ExecutablePath -ieq $paths.Daemon) -and ("$($_.CommandLine)" -match $iniPattern)', '([string]$_.ExecutablePath -ieq $paths.Daemon)')
  $mutFindFile = Join-Path $Cases 'mut_find_lib.ps1'
  [IO.File]::WriteAllText($mutFindFile, $mutFind, $Utf8)
  $mutCount = & { param($libFile, $caseRoot) . $libFile; @(Find-L2LocalDbProcess $caseRoot).Count } $mutFindFile $c1.Proj
  Check "mutant 'own = the program only' caught: it counts $mutCount own processes" ($mutCount -ne 1)
  $mutFind2 = Get-Mutant $LibSrc 'own = the my.ini only, any program' @('([string]$_.ExecutablePath -ieq $paths.Daemon) -and ("$($_.CommandLine)" -match $iniPattern)', '("$($_.CommandLine)" -match $iniPattern)')
  $mutFindFile2 = Join-Path $Cases 'mut_find2_lib.ps1'
  [IO.File]::WriteAllText($mutFindFile2, $mutFind2, $Utf8)
  $mutCount2 = & { param($libFile, $caseRoot) . $libFile; @(Find-L2LocalDbProcess $caseRoot).Count } $mutFindFile2 $c1.Proj
  Check "mutant 'own = the my.ini only' caught: it counts $mutCount2 own processes" ($mutCount2 -ne 1)
  # The rule "the server of this folder" on invented process objects (Win32_Process: Name, ProcessId, ExecutablePath, CommandLine).
  $pr = $c1.Proj
  $fakeSet = @(
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 101; ExecutablePath = "$pr\tools\jdk-27+35\bin\java.exe"; CommandLine = "`"$pr\tools\jdk-27+35\bin\java.exe`" -Xmx4g -jar ..\libs\GameServer.jar" },
    [pscustomobject]@{ Name = 'javaw.exe'; ProcessId = 102; ExecutablePath = "$pr\tools\jdk\bin\javaw.exe"; CommandLine = "javaw -jar ../libs/LoginServer.jar" },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 103; ExecutablePath = 'D:\OtherGame\tools\jdk\bin\java.exe'; CommandLine = 'java -jar ..\libs\GameServer.jar' },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 104; ExecutablePath = "${pr}2\tools\jdk\bin\java.exe"; CommandLine = 'java -jar ..\libs\GameServer.jar' },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 105; ExecutablePath = "$pr\toolsX\bin\java.exe"; CommandLine = 'java -jar ..\libs\GameServer.jar' },
    [pscustomobject]@{ Name = 'JAVA.EXE'; ProcessId = 106; ExecutablePath = "$($pr.ToUpperInvariant())\TOOLS\JDK\BIN\JAVA.EXE"; CommandLine = 'JAVA -JAR ..\LIBS\GAMESERVER.JAR' },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 107; ExecutablePath = ''; CommandLine = 'java -jar ..\libs\GameServer.jar' },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 108; ExecutablePath = "$pr\tools\jdk\bin\java.exe"; CommandLine = $null },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 109; ExecutablePath = "$pr\tools\jdk\bin\java.exe"; CommandLine = 'java -version' },
    [pscustomobject]@{ Name = 'node.exe'; ProcessId = 110; ExecutablePath = ''; CommandLine = '' },
    [pscustomobject]@{ Name = 'javaw.exe'; ProcessId = 111; ExecutablePath = $null; CommandLine = $null },
    # 25.12 (owner's quiz): the session - 0 is a service of Windows; a person (1); no value - unknown (107, 108, 111 have no property at all).
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 112; ExecutablePath = $null; CommandLine = $null; SessionId = [uint32]0 },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 113; ExecutablePath = "$pr\tools\jdk\bin\java.exe"; CommandLine = $null; SessionId = [uint32]0 },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 114; ExecutablePath = $null; CommandLine = $null; SessionId = [uint32]1 },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 115; ExecutablePath = "$pr\tools\jdk\bin\java.exe"; CommandLine = 'java -jar ..\libs\GameServer.jar'; SessionId = [uint32]0 },
    [pscustomobject]@{ Name = 'java.exe'; ProcessId = 116; ExecutablePath = $null; CommandLine = $null; SessionId = $null })
  $wantOwn = '101,102,106,115'
  $wantMaybe = '107,108,111,114,116'
  $ruleOf = { param($setValue) "own $((@($setValue.Own) | Sort-Object) -join ','); maybe $((@($setValue.Maybe) | Sort-Object) -join ',')" }
  $sel = Select-L2LocalDbServers $pr $fakeSet
  Check "Select-L2LocalDbServers: own = java / javaw of <root>\tools\ with the jar (case-blind), maybe = an empty path or command line in the session of a person or an unknown one, not in the session 0 (a service); a readable service of this folder - own; another folder, <root>2, toolsX, no jar, not java - none ($(& $ruleOf $sel))" ((& $ruleOf $sel) -eq "own $wantOwn; maybe $wantMaybe")
  $ruleMutants = @(
    @('any folder is this folder', "    if (`$exeText.StartsWith(`$toolsDir, [StringComparison]::OrdinalIgnoreCase)) { `$ownIds += [int]`$javaProc.ProcessId }", "    `$ownIds += [int]`$javaProc.ProcessId"),
    @('an unreadable path is nobody', "{ if (`$javaProc.SessionId -ne 0) { `$maybeIds += [int]`$javaProc.ProcessId }; continue }", "{ continue }"),
    @('an unreadable service is maybe the server', "if (`$javaProc.SessionId -ne 0) { `$maybeIds", "if (`$true) { `$maybeIds"),
    @('an unknown session is a service', "if (`$javaProc.SessionId -ne 0) { `$maybeIds", "if ([int]`$javaProc.SessionId -ne 0) { `$maybeIds"),
    @('a service is never the server', "    `$exeText = [string]`$javaProc.ExecutablePath", "    if (`$javaProc.SessionId -eq 0) { continue }`r`n    `$exeText = [string]`$javaProc.ExecutablePath"),
    @('the folder without its backslash', "`$toolsDir = (Get-L2LocalDbPaths `$RootDir).Root + '\tools\'", "`$toolsDir = (Get-L2LocalDbPaths `$RootDir).Root + '\tools'"),
    @('javaw is not java', "if (@('java.exe', 'javaw.exe') -notcontains", "if (@('java.exe') -notcontains"))
  foreach ($ruleMutant in $ruleMutants) {
    $ruleText = Get-Mutant $LibSrc $ruleMutant[0] @($ruleMutant[1], $ruleMutant[2])
    $mutSel = Invoke-MutantLib $ruleText 'mut_rule_lib.ps1' { param($callValue) & $callValue[2] (Select-L2LocalDbServers $callValue[0] $callValue[1]) } @($pr, $fakeSet, $ruleOf)
    Check "mutant '$($ruleMutant[0])' caught: $mutSel" ($mutSel -ne "own $wantOwn; maybe $wantMaybe")
  }
  # A "maybe" java: Stop refuses, names the PID and says what to do (the list of processes stands in for Win32_Process).
  $maybeStop = & {
    param($caseRoot)
    function Get-L2LocalDbServerSet { param([string]$RootDir) return [pscustomobject]@{ Own = @(); Maybe = @(4321) } }
    try { [void](Stop-L2LocalDb $caseRoot '' ''); 'stopped' } catch { "$($_.Exception.Message)" }
  } $c1.Proj
  Check "Stop-L2LocalDb with a java whose path cannot be read: refused, PID named, 'as administrator' hint, the database runs ('$maybeStop')" ($maybeStop.Contains('java PID 4321') -and $maybeStop.Contains('cannot be read (started as administrator?)') -and $maybeStop.Contains('run this file as administrator') -and ((Get-OwnCount $c1) -eq 1))
  Check 'keeper: a java that may be the server counts as a server (its list is Own + Maybe)' ((Read-Crlf $RunSrc).Contains('return , @(@($serverSet.Own) + @($serverSet.Maybe))'))
  # Stop refused while a server of this folder runs; a server of another folder does not count.
  $cOther = New-Case 'other_server'
  $javaOther = Start-FakeJava $cOther
  $otherSeen = Select-L2LocalDbServers $c1.Proj @(Get-CimInstance Win32_Process -Filter "ProcessId=$($javaOther.Id)")
  $realSeen = Select-L2LocalDbServers $Root @(Get-CimInstance Win32_Process -Filter "ProcessId=$($javaOther.Id)")
  Check "a fake server of another case folder (PID $($javaOther.Id)) is the server of neither this case nor of the real project folder" (((@($otherSeen.Own) + @($otherSeen.Maybe)).Count -eq 0) -and ((@($realSeen.Own) + @($realSeen.Maybe)).Count -eq 0))
  $stopOther = Stop-L2LocalDb $c1.Proj '' ''
  Check "Stop-L2LocalDb while only a server of another folder runs: not refused ('$stopOther')" ($stopOther.Contains('stopped hard') -and ((Get-OwnCount $c1) -eq 0))
  Stop-Own $javaOther
  $s1 = Start-L2LocalDb $c1.Proj 30
  $java1 = Start-FakeJava $c1
  $stopRefused = ''
  try { [void](Stop-L2LocalDb $c1.Proj '' '') } catch { $stopRefused = "$($_.Exception.Message)" }
  Check "Stop-L2LocalDb with a Game server of this folder running: refused, the database runs ('$stopRefused')" ($stopRefused.Contains('server of this folder runs') -and ((Get-OwnCount $c1) -eq 1))
  $mutStop = Get-Mutant $LibSrc 'Stop does not look at the servers' @(
    '  if ($busyText) { throw "$busyText - the database was not stopped" }', '',
    '  if ($busyText) { throw "$busyText - the database was not stopped (asked again before the hard stop)" }', '')
  $mutStopFile = Join-Path $Cases 'mut_stop_lib.ps1'
  [IO.File]::WriteAllText($mutStopFile, $mutStop, $Utf8)
  $r = Invoke-Step32 $c1 @('-Undo')
  Check "undo while a Game server of this folder runs: exit 1, UNDO FAILED (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 UNDO FAILED*server of this folder runs*'))
  # The keeper refuses -Stop while a server runs.
  $r = Invoke-Run $c1 @('-Stop')
  Check "keeper -Stop with a Game server running: exit 1, FAILED, the database runs (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('SETUP 32 FAILED (local database, -Stop)') -and ((Get-OwnCount $c1) -eq 1))
  $mutStopped = & { param($libFile, $caseRoot) . $libFile; try { [void](Stop-L2LocalDb $caseRoot '' ''); 'stopped' } catch { 'refused' } } $mutStopFile $c1.Proj
  Check "mutant 'Stop does not look at the servers' caught: it $mutStopped the database" ($mutStopped -eq 'stopped')
  Stop-Own $java1
  if ((Get-OwnCount $c1) -eq 0) { $s1 = Start-L2LocalDb $c1.Proj 30 }
  # The hard way: only the own PID, the foreign ones live on.
  $script:Notes.Clear()
  $stopText = Stop-L2LocalDb $c1.Proj '' ''
  Check "Stop-L2LocalDb without a login: the own PID stopped hard ('$stopText'), the WARNING note" ($stopText.Contains('stopped hard') -and ((Get-OwnCount $c1) -eq 0) -and (@($script:Notes | Where-Object { $_ -like 'WARNING: hard stop*' }).Count -ge 1))
  Check 'Stop-L2LocalDb hard: the foreign processes still run' ((-not $foreign1.HasExited) -and (-not $foreign2.HasExited))
  Stop-Own $foreign1
  Stop-Own $foreign2
  # The soft way with the login of the game server; a wrong password - the hard way.
  $usersNow = Read-Users $c1
  $usersNow['l2bot@localhost'] = Get-TextSha 'GameSecret42'
  Write-Text (Join-Path $c1.DataDir 'fake_users.txt') ((@($usersNow.Keys | ForEach-Object { "$_=$($usersNow[$_])" }) -join "`n") + "`n")
  $s1 = Start-L2LocalDb $c1.Proj 30
  $script:Notes.Clear()
  $stopText = Stop-L2LocalDb $c1.Proj 'l2bot' 'GameSecret42'
  Check "Stop-L2LocalDb with the login: stopped by itself, no hard stop ('$stopText')" ($stopText.Contains('stopped by itself') -and ((Get-OwnCount $c1) -eq 0) -and (@($script:Notes | Where-Object { $_ -like 'WARNING*' }).Count -eq 0))
  $s1 = Start-L2LocalDb $c1.Proj 30
  $stopText = Stop-L2LocalDb $c1.Proj 'l2bot' 'WrongSecret'
  Check "Stop-L2LocalDb with a wrong password: the soft way fails, the own PID stopped hard ('$stopText')" ($stopText.Contains('stopped hard') -and ((Get-OwnCount $c1) -eq 0))
  Check "Stop-L2LocalDb when it sleeps: nothing to stop" ((Stop-L2LocalDb $c1.Proj '' '').Contains('nothing to stop'))
  # A port taken by another program.
  $listen1 = Open-Listener 47400
  Check 'Test-L2LocalDbPortBusy: a listener on 47400 - busy; 47408 - free' ((Test-L2LocalDbPortBusy 47400) -and (-not (Test-L2LocalDbPortBusy 47408)))
  $startRefused = ''
  try { [void](Start-L2LocalDb $c1.Proj 10) } catch { $startRefused = "$($_.Exception.Message)" }
  Check "Start-L2LocalDb with the port taken by another program: refused, nothing started ('$startRefused')" ($startRefused.Contains('taken by another program') -and ((Get-OwnCount $c1) -eq 0))
  Check 'Test-L2LocalDbAlive: a foreign listener that does not speak - $false' (-not (Test-L2LocalDbAlive $c1.Proj))
  Close-Listener $listen1
  # An own database left without the network by a stopped run of step 32: Start stops it hard and starts the usual one.
  $orphanStart = {
    param($caseRoot)
    $orphanRun = Start-L2LocalDbPipe $caseRoot $false
    $orphanId = $orphanRun.Proc.Id
    $deadline = (Get-Date).AddSeconds(15)
    while (((Get-Date) -lt $deadline) -and (@(Find-L2LocalDbProcess $caseRoot | Where-Object { $_.ProcessId -eq $orphanId }).Count -eq 0)) { Start-Sleep -Milliseconds 200 }
    $script:Notes.Clear()
    $outcome = try { $startedNow = Start-L2LocalDb $caseRoot 8; "started PID $($startedNow.ProcessId), Already $($startedNow.Already)" } catch { "refused: $($_.Exception.Message)" }
    return @{ Orphan = $orphanId; Outcome = $outcome; OrphanGone = (-not (Get-Process -Id $orphanId -ErrorAction SilentlyContinue)); Warned = (@($script:Notes | Where-Object { $_ -like "WARNING: hard stop of the local database left by a run of step 32*PID $orphanId*" }).Count -eq 1) }
  }
  $orph = & $orphanStart $c1.Proj
  Check "Start-L2LocalDb with an own database without the network (PID $($orph.Orphan)): it is stopped hard with a WARNING, the usual one started ($($orph.Outcome))" ($orph.OrphanGone -and $orph.Warned -and ($orph.Outcome -like 'started PID*Already False') -and ((Get-OwnCount $c1) -eq 1) -and (Test-L2LocalDbAlive $c1.Proj))
  [void](Stop-L2LocalDb $c1.Proj '' '')
  $mutOrphan = Get-Mutant $LibSrc 'the database without the network taken for the usual one' @("  `$leftIds = @(`$own | Where-Object { ""`$(`$_.CommandLine)"" -match '(?i)--skip-networking|--skip-grant-tables' } | ForEach-Object { [int]`$_.ProcessId })", '  $leftIds = @()')
  $orphMut = Invoke-MutantLib $mutOrphan 'mut_orphan_lib.ps1' $orphanStart $c1.Proj
  Check "mutant 'the database without the network taken for the usual one' caught: $($orphMut.Outcome)" (-not ($orphMut.OrphanGone -and ($orphMut.Outcome -like 'started PID*Already False')))
  foreach ($leftOwn in @(Find-L2LocalDbProcess $c1.Proj)) { try { Stop-Process -Id $leftOwn.ProcessId -Force -ErrorAction Stop } catch { } }
  [void](Wait-Until { (Get-OwnCount $c1) -eq 0 } 15)
  # An own process that does not listen while another database answers on the port: refused, that PID named; never taken as own.
  $alienDir = Join-Path $Cases 'alien\database'
  [void][IO.Directory]::CreateDirectory((Join-Path $alienDir 'data\mysql'))
  $alienIni = Join-Path $alienDir 'my.ini'
  Write-Text $alienIni "[mysqld]`r`ndatadir=$((Join-Path $alienDir 'data').Replace('\', '/'))`r`nport=47400`r`nbind-address=127.0.0.1`r`n"
  $alien = Start-Hidden (Join-Path $OtherBin 'mariadbd.exe') @("--defaults-file=$alienIni")
  [void](Wait-Until { Test-L2LocalDbPortBusy 47400 } 15)
  $mute = Start-Hidden $c1.Daemon @('--fake-hang', "--defaults-file=$($c1.MyIni)")
  [void](Wait-Until { (Get-OwnCount $c1) -eq 1 } 15)
  $alienStart = { param($caseRoot) try { $startedNow = Start-L2LocalDb $caseRoot 8; "started PID $($startedNow.ProcessId), Already $($startedNow.Already)" } catch { "refused: $($_.Exception.Message)" } }
  $alienOut = & $alienStart $c1.Proj
  Check "Start-L2LocalDb: an own process that does not listen, another database answers on 47400 (PID $($alien.Id)): refused, that PID named ($alienOut)" ($alienOut.StartsWith('refused') -and $alienOut.Contains("listened by another program (PID $($alien.Id))") -and (-not $alien.HasExited))
  $mutAlien = Get-Mutant $LibSrc 'any answer on the port taken for the own database' @("        if (`$mine.Count -eq 0) { throw ", "        if (`$false) { throw ")
  $alienMut = Invoke-MutantLib $mutAlien 'mut_alien_lib.ps1' $alienStart $c1.Proj
  Check "mutant 'any answer on the port taken for the own database' caught: $alienMut" (-not $alienMut.StartsWith('refused'))
  Stop-Own $mute
  Stop-Own $alien
  [void](Wait-Until { -not (Test-L2LocalDbPortBusy 47400) } 15)
  # A new root password.
  $s1 = Start-L2LocalDb $c1.Proj 30
  $rootRefused = ''
  try { [void](New-L2LocalDbRoot $c1.Proj 30) } catch { $rootRefused = "$($_.Exception.Message)" }
  Check "New-L2LocalDbRoot while the database runs: refused ('$rootRefused')" ($rootRefused.Contains('stop the database first') -and ((Get-OwnCount $c1) -eq 1))
  [void](Stop-L2LocalDb $c1.Proj '' '')
  $callsBefore = @(Get-Calls $c1.Proj).Count
  $newRoot = New-L2LocalDbRoot $c1.Proj 30
  $usersRoot = Read-Users $c1
  Check "New-L2LocalDbRoot: a password of 24 letters; root@localhost, 127.0.0.1, ::1 have it; the database runs and answers" (($newRoot.Length -eq 24) -and ($usersRoot['root@localhost'] -eq (Get-TextSha $newRoot)) -and ($usersRoot['root@127.0.0.1'] -eq (Get-TextSha $newRoot)) -and ($usersRoot['root@::1'] -eq (Get-TextSha $newRoot)) -and ((Get-OwnCount $c1) -eq 1) -and (Test-L2LocalDbAlive $c1.Proj))
  $rootRuns = @(Get-Calls $c1.Proj | Select-Object -Skip $callsBefore | Where-Object { ($_.Name -eq 'mariadbd') -and ($_.Cmd -notmatch '--version') })
  Check "New-L2LocalDbRoot: first --skip-grant-tables --skip-networking --enable-named-pipe, then the usual start ($($rootRuns.Count) runs)" (($rootRuns.Count -eq 2) -and ($rootRuns[0].Cmd -match '--skip-grant-tables') -and ($rootRuns[0].Cmd -match '--skip-networking') -and ($rootRuns[0].Cmd -match '--enable-named-pipe') -and ($rootRuns[1].Cmd -notmatch '--skip'))
  $secretFiles2 = @(Find-Secret $TempRoot $newRoot | Where-Object { $_ -ne (Join-Path $Fx 'captured.txt') })
  Check "New-L2LocalDbRoot: the password is in no file and on no command line$(if ($secretFiles2) { ': ' + ($secretFiles2 -join ', ') })" (($secretFiles2.Count -eq 0) -and (-not ((Read-Text (Join-Path $Fx 'calls.log')).Contains($newRoot))))
  Check 'New-L2LocalDbRoot (step 02): both of its runs have --innodb-flush-log-at-trx-commit=2' (($rootRuns.Count -eq 2) -and (@($rootRuns | Where-Object { $_.Cmd -match ' --innodb-flush-log-at-trx-commit=2(\s|$)' }).Count -eq 2))
  [void](Stop-L2LocalDb $c1.Proj 'root' $newRoot)
  Check 'Stop-L2LocalDb as root with the new password: stopped' ((Get-OwnCount $c1) -eq 0)

  "== The journal of InnoDB once a second (29.12, owner's quiz)"
  # What my.ini says -> is it the player's own line: the groups are those mariadbd reads (the real part asks it).
  $flushIni = Join-Path $Cases 'flush\my.ini'
  $flushOwnTexts = @("[mysqld]`r`ninnodb_flush_log_at_trx_commit=1", "[mysqld]`r`nport=1`r`n  innodb-flush-log-at-trx-commit = 1", "[MySQLd]`ninnodb_flush-log_at-trx_commit=0", "[server]`nloose-innodb_flush_log_at_trx_commit=2", "[client]`nport=1`n[mariadb-12.3]`ninnodb_flush_log_at_trx_commit=1", "[mariadbd]`ninnodb_flush_log_at_trx_commit=1", "[client-server]`ninnodb_flush_log_at_trx_commit=1")
  $flushNoTexts = @("[mysqld]`r`nport=1", "[mysqld]`n#innodb_flush_log_at_trx_commit=1`n; innodb_flush_log_at_trx_commit=1", "[mysqldump]`ninnodb_flush_log_at_trx_commit=1", "[mysqld]`nport=1`n[client]`ninnodb_flush_log_at_trx_commit=1", "innodb_flush_log_at_trx_commit=1`n[mysqld]`nport=1", "[mysqld]`ninnodb_flush_log_at_timeout=1`ninnodb_flush_log_at_trx_commit_x=1", '')
  $flushTable = {
    param($flushFile)
    $flushWrong = @()
    foreach ($flushText in $flushOwnTexts) { Write-Text $flushFile $flushText; if (@(Get-L2LocalDbFlushArgs $flushFile).Count -ne 0) { $flushWrong += "own line not seen: $($flushText -replace '\r?\n', ' / ')" } }
    foreach ($flushText in $flushNoTexts) { Write-Text $flushFile $flushText; if ((@(Get-L2LocalDbFlushArgs $flushFile) -join ' ') -cne '--innodb-flush-log-at-trx-commit=2') { $flushWrong += "taken for an own line: $($flushText -replace '\r?\n', ' / ')" } }
    return , $flushWrong
  }
  $flushBad = & $flushTable $flushIni
  Check "my.ini: $($flushOwnTexts.Count) texts with an own line add nothing, $($flushNoTexts.Count) without it add =2$(if ($flushBad) { ' - ' + ($flushBad -join '; ') })" ($flushBad.Count -eq 0)
  foreach ($flushSpoil in @(@('only the underscores of the name', 'innodb[-_]flush[-_]log[-_]at[-_]trx[-_]commit', 'innodb_flush_log_at_trx_commit'), @('any group of my.ini', "(`$section -match '^(mysqld|server|mariadbd?|client-server)(-\d+(\.\d+)?)?`$')", '$true'), @('only [mysqld]', "^(mysqld|server|mariadbd?|client-server)(-\d+(\.\d+)?)?`$", '^mysqld$'))) {
    $flushBadMut = Invoke-MutantLib (Get-Mutant $LibSrc $flushSpoil[0] @($flushSpoil[1], $flushSpoil[2])) 'mut_flush_ini_lib.ps1' $flushTable $flushIni
    Check "mutant '$($flushSpoil[0])' caught: $($flushBadMut -join '; ')" ($flushBadMut.Count -gt 0)
  }
  # A start of the database: is the argument there, is --defaults-file still the first one, is the process still the own one.
  $flushStart = {
    param($flushCase)
    $flushWas = @(Get-Calls $flushCase.Proj).Count
    try { $flushRun = Start-L2LocalDb $flushCase.Proj 15 } catch { return "did not start: $($_.Exception.Message)" }
    $flushCmd = "$(@(Get-Calls $flushCase.Proj | Select-Object -Skip $flushWas | Where-Object { $_.Name -eq 'mariadbd' } | Select-Object -Last 1).Cmd)"
    $flushTimes = [regex]::Matches($flushCmd, '(?i)\s--innodb[-_]flush[-_]log[-_]at[-_]trx[-_]commit=2(?=\s|$)').Count
    $flushFirst = ($flushCmd -replace '^\s*("[^"]*"|\S+)\s+', '') -match '^--defaults-file='
    $flushOwn = @(Find-L2LocalDbProcess $flushCase.Proj | Where-Object { $_.ProcessId -eq $flushRun.ProcessId }).Count
    $flushAgain = try { (Start-L2LocalDb $flushCase.Proj 5).Already } catch { 'refused' }
    return "argument $flushTimes, first $flushFirst, own $flushOwn, again Already $flushAgain"
  }
  $flushDown = { foreach ($flushLeft in @(Find-L2LocalDbProcess $c1.Proj)) { try { Stop-Process -Id $flushLeft.ProcessId -Force -ErrorAction Stop } catch { } }; [void](Wait-Until { ((Get-OwnCount $c1) -eq 0) -and (-not (Test-L2LocalDbPortBusy 47400)) } 15) }
  $flushIniBytes = [IO.File]::ReadAllBytes($c1.MyIni)
  $flushOwnIni = ([Text.Encoding]::ASCII.GetString($flushIniBytes)).Replace("[mysqld]`r`n", "[mysqld]`r`ninnodb-flush-log-at-trx-commit = 1`r`n")
  $flushUsual = 'argument 1, first True, own 1, again Already True'
  $flushOwned = 'argument 0, first True, own 1, again Already True'
  $flushSaw = & $flushStart $c1
  Check "Start-L2LocalDb: the argument is there once, --defaults-file is the first one, the process is still the own one ($flushSaw)" ($flushSaw -eq $flushUsual)
  $flushStop = Stop-L2LocalDb $c1.Proj 'root' $newRoot
  Check "Stop-L2LocalDb of a database with the argument: found and stopped by itself; my.ini not rewritten ('$flushStop')" ($flushStop.Contains('stopped by itself') -and ((Get-OwnCount $c1) -eq 0) -and ([Convert]::ToBase64String([IO.File]::ReadAllBytes($c1.MyIni)) -ceq [Convert]::ToBase64String($flushIniBytes)))
  foreach ($flushSpoil in @(@('no argument', "  return @('--innodb-flush-log-at-trx-commit=2')", '  return @()'), @('the argument before --defaults-file', "  `$argText = (@(""--defaults-file=``""`$(`$paths.MyIni)``"""") + @(`$allArgs | ForEach-Object { ConvertTo-L2LocalDbArg `$_ })) -join ' '", "  `$argText = (@(`$allArgs | ForEach-Object { ConvertTo-L2LocalDbArg `$_ }) + @(""--defaults-file=``""`$(`$paths.MyIni)``"""")) -join ' '"), @('own = nothing after --defaults-file', "'\1(\s|`$)'", "'\1`$'"))) {
    $flushSawMut = Invoke-MutantLib (Get-Mutant $LibSrc $flushSpoil[0] @($flushSpoil[1], $flushSpoil[2])) 'mut_flush_lib.ps1' $flushStart $c1
    Check "mutant '$($flushSpoil[0])' caught: $flushSawMut" ($flushSawMut -ne $flushUsual)
    & $flushDown
  }
  try {
    [IO.File]::WriteAllText($c1.MyIni, $flushOwnIni, (New-Object System.Text.ASCIIEncoding))
    $flushSaw = & $flushStart $c1
    Check "Start-L2LocalDb with innodb-flush-log-at-trx-commit = 1 in my.ini: no argument, the process is the own one ($flushSaw)" ($flushSaw -eq $flushOwned)
    [void](Stop-L2LocalDb $c1.Proj 'root' $newRoot)
    $flushSawMut = Invoke-MutantLib (Get-Mutant $LibSrc 'the line of my.ini not asked' @('  if (Test-L2LocalDbIniFlush $IniPath) { return @() }', '')) 'mut_flush_lib.ps1' $flushStart $c1
    Check "mutant 'the line of my.ini not asked' caught: $flushSawMut" ($flushSawMut -ne $flushOwned)
    & $flushDown
  } finally { [IO.File]::WriteAllBytes($c1.MyIni, $flushIniBytes) }
  # The client quotes the failed statement (with the password) - the password is *** in what is returned or thrown.
  $maskRoot = { param($caseRoot) try { [void](New-L2LocalDbRoot $caseRoot 30); 'made' } catch { "$($_.Exception.Message)" } }
  Set-Ctl 'mariadb' 'failalter'
  $capBefore = (Get-Captured).Count
  $maskOut = & $maskRoot $c1.Proj
  $maskSecret = "$(@(Get-Captured | Select-Object -Skip $capBefore) | Select-Object -First 1)"
  $capBefore = (Get-Captured).Count
  $maskMutOut = Invoke-MutantLib (Get-Mutant $LibSrc 'the output of a client not masked' @("    foreach (`$hidden in @(@(`$Secret) + @(`$Mask) | Where-Object { `$_ })) { `$toolOut = `$toolOut.Replace(`$hidden, '***') }`r`n", '')) 'mut_mask_lib.ps1' $maskRoot $c1.Proj
  $maskMutSecret = "$(@(Get-Captured | Select-Object -Skip $capBefore) | Select-Object -First 1)"
  Set-Ctl 'mariadb' ''
  $maskFiles = @(Find-Secret $TempRoot $maskSecret | Where-Object { $_ -ne (Join-Path $Fx 'captured.txt') })
  Check "New-L2LocalDbRoot, the client error quotes ALTER USER: the error has *** and not the password, no file has it, nothing left running ('$maskOut')" ($maskSecret -and $maskOut.Contains("near 'ALTER USER") -and $maskOut.Contains('***') -and (-not $maskOut.Contains($maskSecret)) -and ($maskFiles.Count -eq 0) -and ((Get-OwnCount $c1) -eq 0))
  Check "mutant 'the output of a client not masked' caught: the password is in the error" ($maskMutSecret -and $maskMutOut.Contains($maskMutSecret))
  # A console in UTF-8 with a preamble (this harness, chcp 65001): .NET would write a BOM into the standard input of the client.
  if (([Console]::InputEncoding.CodePage -eq 65001) -and ([Console]::InputEncoding.GetPreamble().Length -gt 0)) {
    Check 'the console of the harness is in UTF-8 with a preamble: New-L2LocalDbRoot above worked, the console encoding is as it was' ($newRoot -and ([Console]::InputEncoding.GetPreamble().Length -gt 0))
    $bomOut = Invoke-MutantLib (Get-Mutant $LibSrc 'the standard input with the preamble of the console' @('if (($inNow.CodePage -eq 65001) -and', 'if ($false -and')) 'mut_bom_lib.ps1' $maskRoot $c1.Proj
    Check "mutant 'the standard input with the preamble of the console' caught: the client got a BOM ('$bomOut')" ($bomOut.Contains('does not know the statement') -and ((Get-OwnCount $c1) -eq 0))
  } else {
    "  SKIPPED the BOM of a UTF-8 console: the console of the harness is in code page $([Console]::InputEncoding.CodePage) without a preamble - not counted"
  }

  "== The keeper"
  $r = Invoke-Run $c0 @('-Start')
  Check "keeper -Start without a mark: exit 0, nothing done, no log (code $($r.Code))" (($r.Code -eq 0) -and (-not [IO.File]::Exists($c0.RunLog)) -and (@(Get-CimInstance Win32_Process -Filter "Name='mariadbd.exe'" | Where-Object { "$($_.ExecutablePath)".StartsWith($c0.Proj, [StringComparison]::OrdinalIgnoreCase) }).Count -eq 0))
  $r = Invoke-Run $c0 @('-Stop')
  Check "keeper -Stop without a mark: exit 0, nothing to stop (code $($r.Code))" (($r.Code -eq 0) -and $r.Log.Contains('nothing to stop'))
  $mutRun = Get-Mutant $RunSrc '-Start without the mark check' @("    if (-not `$mark) { exit 0 }`r`n    if (`$mark.State -eq 'creating')", "    if (`$false) { exit 0 }`r`n    if (`$mark.State -eq 'creating')")
  $cm = New-Case 'mut_run' 'p' @{ '32_local_db_run.ps1' = $mutRun }
  $r = Invoke-Run $cm @('-Start')
  Check "mutant '-Start without the mark check' caught: exit code $($r.Code)" ($r.Code -ne 0)
  # 24.12 (the review of P1b, finding 4): a mark that is not ready - FAILED and exit 1 (start_server.bat stops), not a quiet exit 0.
  $noDaemonOf = { param($Case) @(Get-CimInstance Win32_Process -Filter "Name='mariadbd.exe'" | Where-Object { "$($_.ExecutablePath)".StartsWith($Case.Proj, [StringComparison]::OrdinalIgnoreCase) }).Count -eq 0 }
  $cc = New-Case 'creating_keeper'
  Write-Text $cc.Mark '{"format": 1, "state": "creating", "version": "12.3.4", "time": "2026-12-24T00:00:00Z"}'
  $r = Invoke-Run $cc @('-Start')
  Check "keeper -Start with a mark 'creating': exit 1, FAILED (local database, -Start) - not made to the end, run setup\32_local_db.bat; nothing started (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains("SETUP 32 FAILED (local database, -Start): the local database of this folder is not made to the end (database\local_db.json says 'creating'") -and $r.Log.Contains('run setup\32_local_db.bat, then start the server again') -and (& $noDaemonOf $cc) -and (@(Get-Keepers $cc).Count -eq 0))
  $cbad = New-Case 'broken_keeper'
  Write-Text $cbad.Mark 'not a JSON text'
  $r = Invoke-Run $cbad @('-Start')
  Check "keeper -Start with a mark that cannot be read: exit 1, FAILED with the reason and 'run setup\32_local_db.bat'; nothing started (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('SETUP 32 FAILED (local database, -Start): the mark of the local database (database\local_db.json) cannot be used: it cannot be read') -and $r.Log.Contains('run setup\32_local_db.bat') -and (& $noDaemonOf $cbad))
  $mutQuiet = Get-Mutant $RunSrc '-Start quiet on a mark that is not ready' @("    if (`$mark.State -eq 'creating') { throw ", "    if (`$mark.State -ne 'ready') { exit 0 }; if (`$false) { throw ")
  $cq = New-Case 'mut_run_quiet' 'p' @{ '32_local_db_run.ps1' = $mutQuiet }
  Write-Text $cq.Mark '{"format": 1, "state": "creating", "version": "12.3.4", "time": "2026-12-24T00:00:00Z"}'
  $r = Invoke-Run $cq @('-Start')
  Check "mutant '-Start quiet on a mark that is not ready' caught: exit code $($r.Code) (start_server.bat would start the servers without their database)" ($r.Code -eq 0)
  Write-Text (Join-Path $c1.Proj 'server\game\config\Database.ini') "# fake for the harness`r`nURL = jdbc:mariadb://127.0.0.1:47400/l2jmobiusinterlude`r`nLogin = l2bot`r`nPassword = GameSecret42`r`n"
  $login1 = Get-L2LocalDbLogin $c1.Proj
  Check 'Get-L2LocalDbLogin: Login and Password of Database.ini' ($login1 -and ($login1.User -eq 'l2bot') -and ($login1.Password -eq 'GameSecret42'))
  $r = Invoke-Run $c1 @('-Start', '-AppearSeconds', '30', '-GoneSeconds', '2')
  Check "keeper -Start: exit 0, the database runs and answers (code $($r.Code))" (($r.Code -eq 0) -and ((Get-OwnCount $c1) -eq 1) -and (Test-L2LocalDbAlive $c1.Proj) -and $r.Log.Contains('SETUP 32 FINISHED (local database, -Start)'))
  Check 'keeper -Start: one hidden keeper (-Keep) runs' (Wait-Until { @(Get-Keepers $c1).Count -eq 1 } 15)
  $r = Invoke-Run $c1 @('-Start', '-AppearSeconds', '30', '-GoneSeconds', '2')
  Check 'keeper -Start again: exit 0, the database taken (it ran already), still one keeper and one database' (($r.Code -eq 0) -and $r.Log.Contains('it ran already') -and (@(Get-Keepers $c1).Count -eq 1) -and ((Get-OwnCount $c1) -eq 1))
  $keepWatch = [Diagnostics.Stopwatch]::StartNew()
  $r = Invoke-Run $c1 @('-Keep', '-AppearSeconds', '30', '-GoneSeconds', '2') 30000
  Check "a second -Keep ends at once (code $($r.Code), $([Math]::Round($keepWatch.Elapsed.TotalSeconds, 1)) s)" (($r.Code -eq 0) -and ($keepWatch.Elapsed.TotalSeconds -lt 20) -and $r.Log.Contains('Another keeper of this folder runs'))
  $java2 = Start-FakeJava $c1
  Check 'keeper: it sees the Game server' (Wait-Until { (Read-Text $c1.RunLog).Contains('the keeper watches it') } 15)
  Start-Sleep -Seconds 3
  Check 'keeper: the database still runs while the server runs' ((Get-OwnCount $c1) -eq 1)
  Stop-Own $java2
  $goneWatch = [Diagnostics.Stopwatch]::StartNew()
  # The process ends a moment before the keeper writes its end line - wait for both.
  $stoppedByKeeper = Wait-Until { ((Get-OwnCount $c1) -eq 0) -and (Read-Text $c1.RunLog).Contains('SETUP 32 FINISHED (local database, -Keep): the local database') } 30
  Check "keeper: no server for 2 s - the database stopped by itself with the login of Database.ini ($([Math]::Round($goneWatch.Elapsed.TotalSeconds, 1)) s)" ($stoppedByKeeper -and ($goneWatch.Elapsed.TotalSeconds -ge 1.5) -and (Read-Text $c1.RunLog).Contains('SETUP 32 FINISHED (local database, -Keep): the local database') -and (Read-Text $c1.RunLog).Contains('stopped by itself'))
  Check 'keeper: it ended' (Wait-Until { @(Get-Keepers $c1).Count -eq 0 } 15)
  # The server windows closed and start_server.bat run again before -GoneSeconds ran out: the keeper waits for the server anew; a server
  # that comes later than -GoneSeconds finds the database running.
  $restartRun = {
    param($Case)
    $countOf = { param($lineText) ([regex]::Matches((Read-Text $Case.RunLog), [regex]::Escape($lineText))).Count }
    $watched = & $countOf 'the keeper watches it'
    $gone = & $countOf 'unless one comes back'
    $again = & $countOf '-Start ran again'
    $startOne = Invoke-Run $Case @('-Start', '-AppearSeconds', '60', '-GoneSeconds', '8')
    [void](Wait-Until { @(Get-Keepers $Case).Count -eq 1 } 15)
    $serverOne = Start-FakeJava $Case
    $sawOne = Wait-Until { (& $countOf 'the keeper watches it') -gt $watched } 15
    Stop-Own $serverOne
    $sawGone = Wait-Until { (& $countOf 'unless one comes back') -gt $gone } 15
    $startTwo = Invoke-Run $Case @('-Start', '-AppearSeconds', '60', '-GoneSeconds', '8')
    $sawAgain = Wait-Until { (& $countOf '-Start ran again') -gt $again } 15
    Start-Sleep -Seconds 10
    $runsLater = ((Get-OwnCount $Case) -eq 1)
    return @{ Ok = (($startOne.Code -eq 0) -and ($startTwo.Code -eq 0) -and $sawOne -and $sawGone); Again = $sawAgain; Runs = $runsLater; Watched = $watched }
  }
  $rs = & $restartRun $c1
  Check "keeper: -Start again while it counts down - '-Start ran again', the database runs 10 s later (more than -GoneSeconds 8)" ($rs.Ok -and $rs.Again -and $rs.Runs)
  $java5 = Start-FakeJava $c1
  $sawLater = Wait-Until { ([regex]::Matches((Read-Text $c1.RunLog), 'the keeper watches it')).Count -ge ($rs.Watched + 2) } 15
  Stop-Own $java5
  Check "keeper: the server that came later is watched; it goes - the database stops, the keeper ends" ($sawLater -and (Wait-Until { (Get-OwnCount $c1) -eq 0 } 30) -and (Wait-Until { @(Get-Keepers $c1).Count -eq 0 } 15))
  $mutKeep = Get-Mutant $RunSrc 'the keeper does not see -Start again' @("        elseif ((`$quietTicks -ne 0) -and ((Get-L2LocalDbKeepStamp) -gt `$quietTicks)) { Log '-Start ran again - the keeper waits for the server anew.'; `$waitAnew = `$true; break }`r`n", '')
  $ck = New-Case 'mut_keep' 'p' @{ '32_local_db_run.ps1' = $mutKeep }
  [void](Invoke-Step32 $ck)
  $rk = & $restartRun $ck
  Check "mutant 'the keeper does not see -Start again' caught: the database $(if ($rk.Runs) { 'runs' } else { 'was stopped' }) 10 s after the second -Start" ($rk.Ok -and (-not $rk.Runs))
  foreach ($keeperLeft in @(Get-Keepers $ck)) { try { Stop-Process -Id $keeperLeft.ProcessId -Force -ErrorAction Stop } catch { } }
  foreach ($leftOwn in @(Find-L2LocalDbProcess $ck.Proj)) { try { Stop-Process -Id $leftOwn.ProcessId -Force -ErrorAction Stop } catch { } }
  $r = Invoke-Run $c1 @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  Check 'keeper: no server comes in 3 s - it ends and leaves the database running' (($r.Code -eq 0) -and (Wait-Until { (Read-Text $c1.RunLog).Contains('No Login / Game server came in 3 s') } 20) -and (Wait-Until { @(Get-Keepers $c1).Count -eq 0 } 10) -and ((Get-OwnCount $c1) -eq 1))
  Set-Stamp $c1 70
  $r = Invoke-Run $c1 @('-Stop')
  Check "keeper -Stop (32_local_db_stop.bat): exit 0, stopped by itself with the login (code $($r.Code))" (($r.Code -eq 0) -and ((Get-OwnCount $c1) -eq 0) -and $r.Log.Contains('SETUP 32 FINISHED (local database, -Stop): the local database') -and $r.Log.Contains('stopped by itself'))
  Check 'keeper log: no password in it' ((-not (Read-Text $c1.RunLog).Contains('GameSecret42')) -and (-not (Read-Text $c1.RunLog).Contains($newRoot)))

  "== The lock of the local database (24.12, the review of P1b: one lock for every run that starts or stops the database)"
  Check 'Get-L2LocalDbLockPath: <root>\setup\logs\32_local_db.lock - the lock of step 32' ((Get-L2LocalDbLockPath $c1.Proj) -ieq $c1.Lock)
  $fnLock = Join-Path $Cases 'lock_fn\logs\x.lock'
  $fnFree = Test-L2LocalDbLock $fnLock
  $fnHolder = Enter-L2LocalDbLock $fnLock 'step 02 PID 4242'
  $fnSeen = Test-L2LocalDbLock $fnLock
  $fnSecond = Open-L2LocalDbLock $fnLock 'step 05 PID 1' 300
  $fnHolder.Dispose()
  $fnAfter = Test-L2LocalDbLock $fnLock
  $fnThird = Open-L2LocalDbLock $fnLock 'step 05 PID 1' 300
  $fnThirdSeen = Test-L2LocalDbLock $fnLock
  if ($fnThird.Lock) { $fnThird.Lock.Dispose() }
  Check "lock functions: no folder - free; held - Held with its token; a second one refused, Why names the holder; Dispose frees it; Open takes a free one with its own token ('$($fnSecond.Why)')" ((-not $fnFree.Held) -and $fnHolder -and $fnSeen.Held -and ($fnSeen.Token -eq 'step 02 PID 4242') -and ($null -eq $fnSecond.Lock) -and $fnSecond.Why.StartsWith("step 02 PID 4242 works with the local database of this folder (the lock $fnLock is held) - wait until it ends") -and (-not $fnAfter.Held) -and $fnThird.Lock -and $fnThirdSeen.Held -and ($fnThirdSeen.Token -eq 'step 05 PID 1') -and (-not (Test-L2LocalDbLock $fnLock).Held))
  # Open tries again for a while: a holder that lets go within the wait (the look of the keeper is a moment) does not refuse.
  $lockRetry = {
    param($retryPath)
    $briefHolder = Start-Hidden $PsExe @('-NoProfile', '-Command', "`$hold = New-Object IO.FileStream('$retryPath', [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read); Start-Sleep -Milliseconds 1500; `$hold.Dispose()")
    [void](Wait-Until { (Test-L2LocalDbLock $retryPath).Held } 20)
    $heldThen = (Test-L2LocalDbLock $retryPath).Held
    $retryTry = Open-L2LocalDbLock $retryPath 'step 05 PID 2' 6000
    $retryGot = [bool]$retryTry.Lock
    if ($retryTry.Lock) { $retryTry.Lock.Dispose() }
    Stop-Own $briefHolder
    return @{ Held = $heldThen; Got = $retryGot }
  }
  $retryOut = & $lockRetry $fnLock
  Check "Open-L2LocalDbLock: a holder that lets go after 1.5 s - taken within the wait of 6 s (held first: $($retryOut.Held))" ($retryOut.Held -and $retryOut.Got)
  $retryMut = Invoke-MutantLib (Get-Mutant $LibSrc 'Open without a second try' @('    if ((Get-Date) -ge $dbLockUntil) { break }', '    break')) 'mut_retry_lib.ps1' $lockRetry $fnLock
  Check "mutant 'Open without a second try' caught: a moment of another holder refuses (held first: $($retryMut.Held), taken: $($retryMut.Got))" ($retryMut.Held -and (-not $retryMut.Got))
  # -Start and -Stop while another run holds the lock (start_server.bat and 32_local_db_stop.bat during step 02, for example).
  $heldLock = Enter-L2LocalDbLock $c1.Lock 'step 02 PID 4242'
  try { $r = Invoke-Run $c1 @('-Start', '-AppearSeconds', '30', '-GoneSeconds', '2') } finally { $heldLock.Dispose() }
  Check "keeper -Start while step 02 holds the lock: exit 1, FAILED (local database, -Start) naming 'step 02 PID 4242', the database not started, no keeper (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('SETUP 32 FAILED (local database, -Start): step 02 PID 4242 works with the local database of this folder') -and $r.Log.Contains('then start the server again. The database was not started.') -and ((Get-OwnCount $c1) -eq 0) -and (@(Get-Keepers $c1).Count -eq 0))
  $s1 = Start-L2LocalDb $c1.Proj 30
  $heldLock = Enter-L2LocalDbLock $c1.Lock 'step 05 PID 4343'
  try { $r = Invoke-Run $c1 @('-Stop') } finally { $heldLock.Dispose() }
  Check "keeper -Stop while step 05 holds the lock: exit 1, FAILED (local database, -Stop) naming 'step 05 PID 4343', the database runs (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('SETUP 32 FAILED (local database, -Stop): step 05 PID 4343 works with the local database of this folder') -and ((Get-OwnCount $c1) -eq 1))
  $r = Invoke-Run $c1 @('-Stop')
  Check "keeper -Stop when the lock is free: exit 0, stopped, the lock free again (code $($r.Code))" (($r.Code -eq 0) -and ((Get-OwnCount $c1) -eq 0) -and (-not (Test-L2LocalDbLock $c1.Lock).Held))
  # 28.12 (ADR-2011): the mark of unfinished work of step 35 - -Start refuses, everything else goes on as before.
  $crw = New-Case 'half_world'
  [void](Invoke-Step32 $crw)
  $halfMark = Join-Path $crw.Setup 'logs\35_world_reset_pending.txt'
  $halfStamp = Join-Path $crw.Setup 'logs\32_local_db_keep.start'
  $readyText = Read-Text $crw.Mark
  foreach ($half in @(@('reset', 'out', 'ready'), @('reset', 'database', 'creating'), @('return', 'in', 'ready'), @('', '', 'ready'))) {
    $halfTitle = if ($half[0]) { "op=$($half[0]), state=$($half[1]), local_db.json $($half[2])" } else { 'a mark that cannot be read' }
    Write-Text $halfMark $(if ($half[0]) { "format=1`r`nop=$($half[0])`r`ncopy=backup\reset_20261228_101500`r`nstate=$($half[1])`r`n" } else { 'broken' })
    Write-Text $crw.Mark $readyText.Replace('"ready"', "`"$($half[2])`"")
    [IO.File]::Delete($crw.RunLog)
    $r = Invoke-Run $crw @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
    $halfByHand = if ($half[0] -eq 'return') { $r.Log.Contains('by hand - setup\35_world_reset_undo.bat finishes it') -and (-not $r.Log.Contains('setup\35_world_reset.bat')) } else { $r.Log.Contains('setup\35_world_reset.bat makes it to the end, setup\35_world_reset_undo.bat puts the earlier world back') }
    Check "keeper -Start, step 35 has not finished ($halfTitle): exit 1, FAILED, the launcher and the right .bat named, no database, no keeper, no stamp, the lock free (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('SETUP 32 FAILED (local database, -Start): ') -and $r.Log.Contains('Diagnostics, the button Continue') -and $halfByHand -and (-not $r.Log.Contains('32_local_db.bat')) -and $r.Log.Contains('The database was not started.') -and ((Get-OwnCount $crw) -eq 0) -and (@(Get-Keepers $crw).Count -eq 0) -and (-not [IO.File]::Exists($halfStamp)) -and (-not (Test-L2LocalDbLock $crw.Lock).Held))
  }
  Write-Text $crw.Mark $readyText
  [void](Start-L2LocalDb $crw.Proj 30)
  $halfRuns = Get-OwnCount $crw
  $r = Invoke-Run $crw @('-Stop')
  Check "at the same mark the library (steps 02 / 05 / 32) starts the database, -Stop stops it (code $($r.Code))" (($halfRuns -eq 1) -and ($r.Code -eq 0) -and ((Get-OwnCount $crw) -eq 0))
  $halfLock = { param([string]$RunText)
    # How many own databases run after -Start with this text of the keeper script (then stopped).
    [IO.File]::WriteAllText($crw.Run, $RunText, $Utf8)
    [IO.File]::Delete($halfMark)
    [void](Invoke-Run $crw @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2'))
    $halfCount = Get-OwnCount $crw
    [void](Stop-L2LocalDb $crw.Proj)
    return $halfCount
  }
  # The mark written by the run itself right after it took the lock - as step 35 does while -Start waits.
  $lateText = Get-Mutant $RunSrc 'the mark appears while -Start waits for the lock' @('      # Again under the lock: step 35 may have begun while this run waited for it.', "      [IO.File]::WriteAllText((Join-Path `$PSScriptRoot 'logs\35_world_reset_pending.txt'), 'op=reset')")
  Check 'the mark that appears while -Start waits for the lock: the database is not started' ((& $halfLock $lateText) -eq 0)
  $lateMut = $lateText.Replace("      `$halfWorld = Get-L2LocalDbHalfWorld`r`n      if (`$halfWorld) { throw `$halfWorld }`r`n", '')
  Check "mutant 'the mark not looked at under the lock' caught" (($lateMut -ne $lateText) -and ((& $halfLock $lateMut) -eq 1))
  Write-Text $halfMark "format=1`r`nop=reset`r`ncopy=backup\reset_20261228_101500`r`nstate=database`r`n"
  [IO.File]::WriteAllText($crw.Run, (Get-Mutant $RunSrc '-Start does not look at the mark of step 35' @("  if (-not [IO.File]::Exists(`$halfMark)) { return '' }", "  return ''")), $Utf8)
  $r = Invoke-Run $crw @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  Check "mutant '-Start does not look at the mark of step 35' caught: code $($r.Code), own databases $(Get-OwnCount $crw)" (($r.Code -eq 0) -and ((Get-OwnCount $crw) -eq 1))
  [void](Stop-L2LocalDb $crw.Proj)
  [IO.File]::Delete($halfMark)
  [IO.File]::WriteAllText($crw.Run, (Read-Crlf $RunSrc), $Utf8)
  $r = Invoke-Run $crw @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  Check "keeper -Start, the mark of step 35 gone: as before - exit 0, the database runs (code $($r.Code))" (($r.Code -eq 0) -and ((Get-OwnCount $crw) -eq 1))
  [void](Stop-L2LocalDb $crw.Proj)
  $cml = New-Case 'mut_run_lock' 'p' @{ '32_local_db_run.ps1' = (Get-Mutant $RunSrc '-Start without the lock' @('    if (-not $runLockTry.Lock) { throw "$($runLockTry.Why), then start the server again. The database was not started." }', '')) }
  [void](Invoke-Step32 $cml)
  $heldLock = Enter-L2LocalDbLock $cml.Lock 'step 02 PID 4242'
  try { [void](Invoke-Run $cml @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')) } finally { $heldLock.Dispose() }
  Check "mutant '-Start without the lock' caught: the database $(if ((Get-OwnCount $cml) -gt 0) { 'was started' } else { 'was not started' }) while step 02 held the lock" ((Get-OwnCount $cml) -gt 0)
  if ((Get-OwnCount $cml) -eq 0) { [void](Start-L2LocalDb $cml.Proj 30) }
  [IO.File]::WriteAllText($cml.Run, (Get-Mutant $RunSrc '-Stop without the lock' @('    if (-not $runLockTry.Lock) { throw "$($runLockTry.Why), then run setup\32_local_db_stop.bat again. The database was not stopped." }', '')), $Utf8)
  Set-Stamp $cml 70
  $heldLock = Enter-L2LocalDbLock $cml.Lock 'step 02 PID 4242'
  try { [void](Invoke-Run $cml @('-Stop')) } finally { $heldLock.Dispose() }
  Check "mutant '-Stop without the lock' caught: the database $(if ((Get-OwnCount $cml) -eq 0) { 'was stopped' } else { 'runs' }) while step 02 held the lock" ((Get-OwnCount $cml) -eq 0)
  foreach ($keeperLeft in @(Get-Keepers $cml)) { try { Stop-Process -Id $keeperLeft.ProcessId -Force -ErrorAction Stop } catch { } }
  foreach ($leftOwn in @(Find-L2LocalDbProcess $cml.Proj)) { try { Stop-Process -Id $leftOwn.ProcessId -Force -ErrorAction Stop } catch { } }
  [void](Wait-Until { (Get-OwnCount $cml) -eq 0 } 15)
  # The keeper: while the lock is held the "no server" time is not counted (one line in the log); freed - it counts and stops.
  $keeperLock = {
    param($Case)
    $countOf = { param($lineText) ([regex]::Matches((Read-Text $Case.RunLog), [regex]::Escape($lineText))).Count }
    $heldLine = 'step 02 PID 4444 works with the local database of this folder (its lock is held) - the keeper does not count while it is held.'
    $watched = & $countOf 'the keeper watches it'
    $heldBefore = & $countOf $heldLine
    $goneBefore = & $countOf 'unless one comes back'
    $startOne = Invoke-Run $Case @('-Start', '-AppearSeconds', '60', '-GoneSeconds', '2')
    [void](Wait-Until { @(Get-Keepers $Case).Count -eq 1 } 15)
    $serverOne = Start-FakeJava $Case
    $sawOne = Wait-Until { (& $countOf 'the keeper watches it') -gt $watched } 15
    $holdKeep = Enter-L2LocalDbLock $Case.Lock 'step 02 PID 4444'
    try {
      Stop-Own $serverOne
      $sawHeld = Wait-Until { (& $countOf $heldLine) -gt $heldBefore } 10
      Start-Sleep -Seconds 5
      $runsHeld = ((Get-OwnCount $Case) -eq 1)
      $heldCount = (& $countOf $heldLine) - $heldBefore
      $goneCount = (& $countOf 'unless one comes back') - $goneBefore
    } finally { $holdKeep.Dispose() }
    $stoppedAfter = (Wait-Until { (Get-OwnCount $Case) -eq 0 } 30) -and (Wait-Until { @(Get-Keepers $Case).Count -eq 0 } 15)
    return @{ Ok = (($startOne.Code -eq 0) -and $sawOne); SawHeld = $sawHeld; Runs = $runsHeld; Held = $heldCount; Gone = $goneCount; Stopped = $stoppedAfter }
  }
  $kl = & $keeperLock $c1
  Check "keeper: the server went while step 02 holds the lock - one line naming it, no count, the database runs 5 s later (-GoneSeconds 2); freed - it stops, the keeper ends (lines: held $($kl.Held), count $($kl.Gone))" ($kl.Ok -and $kl.SawHeld -and $kl.Runs -and ($kl.Held -eq 1) -and ($kl.Gone -eq 0) -and $kl.Stopped)
  Check 'keeper: after the lock was freed it counted and stopped the database with the login (the end line)' ((Read-Text $c1.RunLog).Contains('SETUP 32 FINISHED (local database, -Keep): the local database') -and ((Get-OwnCount $c1) -eq 0))
  $mutKeepLock = Get-Mutant $RunSrc 'the keeper counts while the lock is held' @("        elseif (`$lockNow.Held) {`r`n", "        elseif (`$false) {`r`n")
  $ckl = New-Case 'mut_keep_lock' 'p' @{ '32_local_db_run.ps1' = $mutKeepLock }
  [void](Invoke-Step32 $ckl)
  $klm = & $keeperLock $ckl
  Check "mutant 'the keeper counts while the lock is held' caught: lines held $($klm.Held), count $($klm.Gone)" ($klm.Ok -and ($klm.Held -eq 0) -and ($klm.Gone -gt 0))
  foreach ($keeperLeft in @(Get-Keepers $ckl)) { try { Stop-Process -Id $keeperLeft.ProcessId -Force -ErrorAction Stop } catch { } }
  foreach ($leftOwn in @(Find-L2LocalDbProcess $ckl.Proj)) { try { Stop-Process -Id $leftOwn.ProcessId -Force -ErrorAction Stop } catch { } }
  [void](Wait-Until { (Get-OwnCount $ckl) -eq 0 } 15)
  [IO.File]::Delete((Join-Path $c1.Proj 'server\game\config\Database.ini'))

  "== A copied (or moved) game folder: my.ini keeps the paths of the old one"
  $copyTo = Join-Path $Cases 'copied\p'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $copyTo))
  Copy-Item -LiteralPath $c1.Proj -Destination $copyTo -Recurse
  $cp = New-Case 'copied'
  $oldData = $c1.DataDir.Replace('\', '/')
  $copyStart = try { [void](Start-L2LocalDb $cp.Proj 10); 'started' } catch { "$($_.Exception.Message)" }
  Check "copy: Start-L2LocalDb refused - moved or copied, the path of the old folder named, setup\32_local_db.bat named, nothing started ('$copyStart')" ($copyStart.Contains('moved or copied') -and $copyStart.Contains($oldData) -and $copyStart.Contains('32_local_db.bat') -and ((Get-OwnCount $cp) -eq 0) -and ((Get-OwnCount $c1) -eq 0))
  $copyRoot = try { [void](New-L2LocalDbRoot $cp.Proj 10); 'made' } catch { "$($_.Exception.Message)" }
  Check "copy: New-L2LocalDbRoot refused the same way, nothing started ('$copyRoot')" ($copyRoot.Contains('moved or copied') -and ((Get-OwnCount $cp) -eq 0) -and ((Get-OwnCount $c1) -eq 0))
  $r = Invoke-Run $cp @('-Start')
  Check "copy: keeper -Start (start_server.bat) - exit 1, FAILED, moved or copied, nothing started (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('SETUP 32 FAILED (local database, -Start)') -and $r.Log.Contains('moved or copied') -and ((Get-OwnCount $cp) -eq 0) -and ((Get-OwnCount $c1) -eq 0))
  $homeStart = { param($caseRoot) try { $startedNow = Start-L2LocalDb $caseRoot 10; "started PID $($startedNow.ProcessId)" } catch { "refused: $($_.Exception.Message)" } }
  $homeMut = Invoke-MutantLib (Get-Mutant $LibSrc 'Start without the check of the paths' @("  Assert-L2LocalDbIniHome `$paths.Root`r`n  `$portNumber = Get-L2LocalDbPort `$paths.MyIni", "  `$portNumber = Get-L2LocalDbPort `$paths.MyIni")) 'mut_home_lib.ps1' $homeStart $cp.Proj
  Check "mutant 'Start without the check of the paths' caught: $homeMut (on the data of the old folder)" ($homeMut.StartsWith('started'))
  foreach ($leftOwn in @(Find-L2LocalDbProcess $cp.Proj)) { try { Stop-Process -Id $leftOwn.ProcessId -Force -ErrorAction Stop } catch { } }
  [void](Wait-Until { (Get-OwnCount $cp) -eq 0 } 15)
  $copyDataPrint = Get-DirPrint $cp.DataDir
  $r = Invoke-Step32 $cp
  Check "copy: step 32 - FINISHED, 'moved or copied' in the log, my.ini of the copy with the same port 47400, the program taken as made by this step (no download), data unchanged (end '$($r.End)')" (($r.Code -eq 0) -and $r.Log.Contains('the game folder was moved or copied') -and (-not $r.Log.Contains('Downloading')) -and (-not $r.Log.Contains('renamed to')) -and (Read-Text $cp.MyIni).Contains("datadir=$($cp.DataDir.Replace('\', '/'))`n") -and ((Get-L2LocalDbPort $cp.MyIni) -eq 47400) -and ((Get-DirPrint $cp.DataDir) -eq $copyDataPrint) -and ('' -eq (Get-L2LocalDbIniForeign $cp.Proj)))
  $copyGo = Start-L2LocalDb $cp.Proj 30
  Check 'copy: then Start-L2LocalDb starts the database of the copy' ((-not $copyGo.Already) -and ((Get-OwnCount $cp) -eq 1) -and ((Get-OwnCount $c1) -eq 0) -and (Test-L2LocalDbAlive $cp.Proj))
  [void](Stop-L2LocalDb $cp.Proj '' '')
  $r = Invoke-Step32 $cp @('-Undo')
  Check "copy: the undo takes the record of the copied folder - UNDO FINISHED, tools\mariadb gone (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 UNDO FINISHED*') -and (-not [IO.Directory]::Exists($cp.Program)))
  $mutPrint = Get-Mutant $StepSrc 'the print with the creation time' @('  return "$($fileInfo.Length)|$($fileInfo.LastWriteTimeUtc.Ticks)"', '  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"', '-notmatch ''^\d+\|\d+$''', '-notmatch ''^\d+\|\d+\|\d+$''')
  $cpm = New-Case 'mut_print_src' 'p' @{ '32_local_db.ps1' = $mutPrint }
  [void](Invoke-Step32 $cpm)
  $copyTo2 = Join-Path $Cases 'mut_print_copy\p'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $copyTo2))
  Copy-Item -LiteralPath $cpm.Proj -Destination $copyTo2 -Recurse
  $cpm2 = New-Case 'mut_print_copy' 'p' @{ '32_local_db.ps1' = $mutPrint }
  $r = Invoke-Step32 $cpm2
  Check "mutant 'the print with the creation time' caught: the copied program is $(if ($r.Log.Contains('renamed to')) { 'not ours - renamed aside and unpacked anew' } else { 'ours' })" ($r.Log.Contains('renamed to') -or ($r.Code -ne 0))

  "== A copied (or moved) game folder: run\login.bat and run\game.bat keep the Java of the old one (25.12, owner's quiz)"
  # The rule on lines of a .bat: the game folder is D:\Games\L2New; what is named - the paths joined by '|'.
  $javaRows = @(
    @('"D:\Games\L2\tools\jdk-27+35\bin\java.exe" %JAVA_OPTS% -jar ..\libs\GameServer.jar', 'D:\Games\L2\tools\jdk-27+35\bin\java.exe'),
    @('"D:\Games\L2New\tools\jdk-27+35\bin\java.exe" %JAVA_OPTS% -jar ..\libs\GameServer.jar', ''),
    @('"d:\games\l2new\TOOLS\JDK-27\BIN\JAVA.EXE" -version', ''),
    @('"D:\Games\L2New2\tools\jdk-27\bin\java.exe" -version', 'D:\Games\L2New2\tools\jdk-27\bin\java.exe'),
    @('"D:\Games\L2New\run\..\tools\jdk-27\bin\java.exe" -version', ''),
    @('"C:\Program Files\Java\jdk-27\bin\java.exe" -version', ''),
    @('"D:\Games\L2\tools\jdk-21\bin\java.exe" -version', ''),
    @('java -jar ..\libs\GameServer.jar', ''),
    @('"%~dp0..\tools\jdk-27\bin\java.exe" -version', ''),
    @('rem "D:\Games\L2\tools\jdk-27\bin\java.exe"', ''),
    @(' @REM D:\Games\L2\tools\jdk-27\bin\java.exe', ''),
    @(':: D:\Games\L2\tools\jdk-27\bin\java.exe', ''),
    @('if exist "D:\A b\tools\jdk-27.0.1\bin\java.exe" "D:\A b\tools\jdk-27.0.1\bin\java.exe" -version', 'D:\A b\tools\jdk-27.0.1\bin\java.exe|D:\A b\tools\jdk-27.0.1\bin\java.exe'),
    @('D:\tools\jdk-27\bin\java.exe -jar D:\x\y.jar', 'D:\tools\jdk-27\bin\java.exe'),
    @('"D:/Games/L2/tools/jdk-27/bin/java.exe" -version', 'D:/Games/L2/tools/jdk-27/bin/java.exe'),
    @('copy "D:\Games\L2\tools\jdk-27\bin\java.exe.bak" x', ''))
  # The rows that come out wrong (numbers from 1; the place At / Len must give the path back from a text of several lines).
  $javaRule = {
    param($rowList)
    $wrongRows = @()
    for ($rowNo = 0; $rowNo -lt $rowList.Count; $rowNo++) {
      $rowText = "@echo off`r`n" + $rowList[$rowNo][0] + "`r`npause"
      $named = @(Select-L2LocalDbForeignJava 'D:\Games\L2New' $rowText)
      $placeOk = @($named | Where-Object { $rowText.Substring($_.At, $_.Len) -cne $_.Java }).Count -eq 0
      if (((@($named | ForEach-Object { $_.Java }) -join '|') -cne $rowList[$rowNo][1]) -or (-not $placeOk)) { $wrongRows += ($rowNo + 1) }
    }
    return ($wrongRows -join ',')
  }
  $javaWrong = & $javaRule $javaRows
  Check "Select-L2LocalDbForeignJava on $($javaRows.Count) lines: <another folder>\tools\jdk-27*\bin\java.exe named with its place; this folder, the player's own Java, %~dp0, rem / :: - not$(if ($javaWrong) { "; wrong rows: $javaWrong" })" (-not $javaWrong)
  foreach ($javaMutant in @(
      @('the Java of this folder is of another one', "      if (`$javaFull.StartsWith(`$homeTools, [StringComparison]::OrdinalIgnoreCase)) { continue }`r`n", ''),
      @('any Java with a full path', 'tools[\\/]jdk-27[^\\/":%<>|*?\r\n]*[\\/]bin', '[^\\/":%<>|*?\r\n]*[\\/]bin'),
      @('the lines of rem too', "    if (`$batLine.Value -match '^\s*@?\s*(?:::|(?i:rem)(?:\s|`$))') { continue }`r`n", ''))) {
    $javaMutWrong = Invoke-MutantLib (Get-Mutant $LibSrc $javaMutant[0] @($javaMutant[1], $javaMutant[2])) 'mut_java_lib.ps1' $javaRule $javaRows
    Check "mutant '$($javaMutant[0])' caught: rows $javaMutWrong" ([bool]$javaMutWrong)
  }
  Check 'Get-L2LocalDbRunForeign: no run\ yet (step 02 has not run) - nothing' (@(Get-L2LocalDbRunForeign $c1.Proj).Count -eq 0)
  # The two files as step 02 writes them: its own statement, taken from its tree, run here with a JDK folder.
  $stepTwoTree = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $Root 'setup\02_database.ps1'), [ref]$null, [ref]$null)
  $batSet = @($stepTwoTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$bat') }, $true))
  $jdkSet = @($stepTwoTree.FindAll({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$Jdk') }, $true))
  Check 'step 02: one statement writes the text of run\*.bat, the JDK - the first folder tools\jdk-27* (step 32 takes the same one)' (($batSet.Count -eq 1) -and ($jdkSet.Count -eq 1) -and ($jdkSet[0].Right.Extent.Text -eq "(Get-ChildItem `$Tools -Directory -Filter 'jdk-27*' | Select-Object -First 1).FullName"))
  $batTextOf = [scriptblock]::Create("param(`$srv, `$Jdk)`r`n" + $batSet[0].Extent.Text + "`r`nreturn (`$bat -replace '\r?\n', ""``r``n"")")
  $putRun = {
    param($Case, [string]$JdkDir)
    foreach ($srvOne in @(@{ n = 'login'; jar = 'LoginServer.jar'; title = 'L2 Login Server' }, @{ n = 'game'; jar = 'GameServer.jar'; title = 'L2 Game Server' })) {
      $batOut = Join-Path $Case.Proj "run\$($srvOne.n).bat"
      [void][IO.Directory]::CreateDirectory((Split-Path -Parent $batOut))
      [IO.File]::WriteAllText($batOut, (& $batTextOf $srvOne $JdkDir), [Text.Encoding]::ASCII)
    }
  }
  $flatText = { param([string]$FilePath) [Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes($FilePath)) }
  $loginOf = { param($Case) Join-Path $Case.Proj 'run\login.bat' }
  $gameOf = { param($Case) Join-Path $Case.Proj 'run\game.bat' }
  $javaIn = { param($Case) Join-Path $Case.Proj 'tools\jdk-27+35\bin\java.exe' }
  $cja = New-Case 'java_old'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent (& $javaIn $cja)))
  Copy-Item -LiteralPath $FakeExe -Destination (& $javaIn $cja)
  $r = Invoke-Step32 $cja
  & $putRun $cja (Join-Path $cja.Proj 'tools\jdk-27+35')
  # The player's changes in game.bat: letters of code page 1251, a line that ends with LF only, a commented line with an old path.
  $oldGame = (& $flatText (& $gameOf $cja)) + "rem " + [char]0xCF + [char]0xF0 + "`nset X=1`r`nrem D:\Old\tools\jdk-27\bin\java.exe"
  [IO.File]::WriteAllBytes((& $gameOf $cja), [Text.Encoding]::GetEncoding(28591).GetBytes($oldGame))
  $oldLogin = & $flatText (& $loginOf $cja)
  Check 'step 02 text: the Java of the JDK folder in quotes, then %JAVA_OPTS% -jar ..\libs\<jar>, CRLF' ($oldGame.Contains("`r`n""$(& $javaIn $cja)"" %JAVA_OPTS% -jar ..\libs\GameServer.jar`r`n") -and $oldLogin.Contains("`r`n""$(& $javaIn $cja)"" %JAVA_OPTS% -jar ..\libs\LoginServer.jar`r`n"))
  $r2 = Invoke-Step32 $cja
  Check "the Java of this folder in run\*.bat: step 32 again - both files the same byte for byte, nothing else to do (end '$($r2.End)')" (($r.Code -eq 0) -and ($r2.Code -eq 0) -and ($r2.End -like '*nothing else to do*') -and ((& $flatText (& $gameOf $cja)) -ceq $oldGame) -and ((& $flatText (& $loginOf $cja)) -ceq $oldLogin))
  # A copy repaired by the step of before 25.12 (the mutant): my.ini leads home, run\*.bat do not.
  $copyJava = {
    param([string]$CaseName)
    $javaTo = Join-Path $Cases "$CaseName\p"
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent $javaTo))
    Copy-Item -LiteralPath $cja.Proj -Destination $javaTo -Recurse
    return (New-Case $CaseName)
  }
  $cjb = & $copyJava 'java_copy'
  [IO.File]::WriteAllText($cjb.Step, (Get-Mutant $StepSrc 'run\*.bat not looked at' @('    Repair-L2LocalDbRunJava ([bool]$iniWhy)', '')), $Utf8)
  $r = Invoke-Step32 $cjb
  $foreignSeen = @(Get-L2LocalDbRunForeign $cjb.Proj)
  Check "mutant 'run\*.bat not looked at' caught: FINISHED, my.ini leads home, the servers start the Java of the old folder ($($foreignSeen.Count) file(s))" (($r.Code -eq 0) -and ('' -eq (Get-L2LocalDbIniForeign $cjb.Proj)) -and ($foreignSeen.Count -eq 2) -and ($foreignSeen[0].File -eq 'run\login.bat') -and ($foreignSeen[1].File -eq 'run\game.bat') -and (@($foreignSeen | Where-Object { $_.Java -cne (& $javaIn $cja) }).Count -eq 0))
  [IO.File]::WriteAllText($cjb.Step, (Read-Crlf $StepSrc), $Utf8)
  $javaAlien = Start-Hidden (& $javaIn $cja) @('-Xmx1g', '-jar', '..\libs\GameServer.jar')
  [void](Wait-Until { @((Select-L2LocalDbServers $cja.Proj @(Get-CimInstance Win32_Process -Filter "ProcessId=$($javaAlien.Id)")).Own).Count -eq 1 } 10)
  $alienSeen = Select-L2LocalDbServers $cjb.Proj @(Get-CimInstance Win32_Process -Filter "ProcessId=$($javaAlien.Id)")
  Stop-Own $javaAlien
  Check 'why it matters: a server started by such a run\game.bat is not seen as a server of the copy' ((@($alienSeen.Own).Count -eq 0) -and (@($alienSeen.Maybe).Count -eq 0))
  $r = Invoke-Run $cjb @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  $startLine = @($r.Log.Split("`n") | Where-Object { $_ -match 'SETUP 32 ' }) | Select-Object -Last 1
  Check "copy: -Start with the Java of the old folder in run\*.bat - exit 1, the file, the path and setup\32_local_db.bat named; no database, no keeper, no stamp ('$startLine')" (($r.Code -eq 1) -and $startLine.Contains('SETUP 32 FAILED (local database, -Start): the game folder was moved or copied - run\login.bat starts the Java of another folder (' + (& $javaIn $cja) + ')') -and $startLine.Contains('run setup\32_local_db.bat') -and $startLine.Contains('The database was not started.') -and ((Get-OwnCount $cjb) -eq 0) -and (@(Get-Keepers $cjb).Count -eq 0) -and (-not [IO.File]::Exists((Join-Path $cjb.Setup 'logs\32_local_db_keep.start'))) -and (-not (Test-L2LocalDbLock $cjb.Lock).Held))
  $libStart = Start-L2LocalDb $cjb.Proj 30
  Check 'copy: Start-L2LocalDb itself (steps 02 and 05 use it) is not refused by run\*.bat' ((-not $libStart.Already) -and ((Get-OwnCount $cjb) -eq 1))
  [void](Stop-L2LocalDb $cjb.Proj '' '')
  $loginLast = & $flatText (& $loginOf $cjb)
  [IO.File]::WriteAllBytes((& $loginOf $cjb), [Text.Encoding]::GetEncoding(28591).GetBytes($loginLast.Replace((& $javaIn $cja), (& $javaIn $cjb))))
  $r = Invoke-Run $cjb @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  Check "copy: -Start with only run\game.bat of the old folder - exit 1, that file named (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('run\game.bat starts the Java of another folder') -and ((Get-OwnCount $cjb) -eq 0))
  [IO.File]::WriteAllBytes((& $loginOf $cjb), [Text.Encoding]::GetEncoding(28591).GetBytes($loginLast))
  [IO.File]::WriteAllText($cjb.Run, (Get-Mutant $RunSrc '-Start does not look at run\*.bat' @('      if ($foreignJava.Count -gt 0) { throw', '      if ($false) { throw')), $Utf8)
  $r = Invoke-Run $cjb @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  Check "mutant '-Start does not look at run\*.bat' caught: code $($r.Code), own databases $(Get-OwnCount $cjb)" (($r.Code -eq 0) -and ((Get-OwnCount $cjb) -eq 1))
  [IO.File]::WriteAllText($cjb.Run, (Read-Crlf $RunSrc), $Utf8)
  [void](Wait-Until { @(Get-Keepers $cjb).Count -eq 0 } 20)
  [void](Stop-L2LocalDb $cjb.Proj '' '')
  # A file held by another program: a refusal, no temporary file left; then the repair.
  $heldBat = New-Object IO.FileStream((& $gameOf $cjb), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  try { $r = Invoke-Step32 $cjb } finally { $heldBat.Dispose() }
  Check "copy: run\game.bat held by another program - exit 1, FAILED naming it, the file as it was, no .tmp left (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*run\game.bat starts the Java of another folder and could not be written*') -and ((& $flatText (& $gameOf $cjb)) -ceq $oldGame) -and (@([IO.Directory]::GetFiles((Join-Path $cjb.Proj 'run'))).Count -eq 2))
  # A read-only file: [IO.File]::Replace refuses it (access denied) and leaves the attribute - the advice of the refusal is true.
  [IO.File]::SetAttributes((& $gameOf $cjb), [IO.FileAttributes]'Archive, ReadOnly')
  $r = Invoke-Step32 $cjb
  $attrNow = [IO.File]::GetAttributes((& $gameOf $cjb))
  Check "copy: run\game.bat read-only - exit 1, FAILED naming it and 'read-only', the attribute and the text as they were ($attrNow), no .tmp left (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like "SETUP 32 FAILED*run\game.bat starts the Java of another folder and could not be written*take off its 'read-only'*") -and ($attrNow -eq [IO.FileAttributes]'Archive, ReadOnly') -and ((& $flatText (& $gameOf $cjb)) -ceq $oldGame) -and (@([IO.Directory]::GetFiles((Join-Path $cjb.Proj 'run'))).Count -eq 2))
  [IO.File]::SetAttributes((& $gameOf $cjb), [IO.FileAttributes]::Archive)
  $r = Invoke-Step32 $cjb
  $newGame =& $flatText (& $gameOf $cjb)
  Check "copy: step 32 - FINISHED, both files start the Java of this folder, every other byte is the same (cp1251, LF, the rem line), said in the log (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like '*nothing else to do*') -and ($newGame -ceq $oldGame.Replace((& $javaIn $cja), (& $javaIn $cjb))) -and ($newGame -cne $oldGame) -and ((& $flatText (& $loginOf $cjb)) -ceq $oldLogin.Replace((& $javaIn $cja), (& $javaIn $cjb))) -and $r.Log.Contains("run\game.bat: the Java of another folder ($(& $javaIn $cja)) replaced by $(& $javaIn $cjb)") -and (@([IO.Directory]::GetFiles((Join-Path $cjb.Proj 'run'))).Count -eq 2))
  $r = Invoke-Step32 $cjb
  Check "copy: step 32 once more - nothing changes, nothing else to do (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like '*nothing else to do*') -and (-not $r.Log.Contains('replaced by')) -and ((& $flatText (& $gameOf $cjb)) -ceq $newGame))
  $r = Invoke-Run $cjb @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  Check "copy: then -Start - exit 0, its database runs (code $($r.Code))" (($r.Code -eq 0) -and ((Get-OwnCount $cjb) -eq 1))
  [void](Wait-Until { @(Get-Keepers $cjb).Count -eq 0 } 20)
  [void](Stop-L2LocalDb $cjb.Proj '' '')
  # Two folders tools\jdk-27*: the one step 02 takes (its own expression, run here on tools\ of the case).
  $jdkOf = [scriptblock]::Create("param(`$Tools)`r`n" + $jdkSet[0].Right.Extent.Text)
  $jdkFirst = Join-Path $cjb.Proj 'tools\jdk-27+12\bin\java.exe'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $jdkFirst))
  Copy-Item -LiteralPath $FakeExe -Destination $jdkFirst
  & $putRun $cjb (Join-Path $cja.Proj 'tools\jdk-27+35')
  $r = Invoke-Step32 $cjb
  $jdkTwo = Join-Path (& $jdkOf (Join-Path $cjb.Proj 'tools')) 'bin\java.exe'
  Check "copy, two folders tools\jdk-27*: step 32 takes the one step 02 takes ($jdkTwo)" (($r.Code -eq 0) -and ($jdkTwo -cne (& $javaIn $cjb)) -and (& $flatText (& $gameOf $cjb)).Contains("""$jdkTwo""") -and (& $flatText (& $loginOf $cjb)).Contains("""$jdkTwo"""))
  Remove-Item -LiteralPath (Join-Path $cjb.Proj 'tools\jdk-27+12') -Recurse -Force
  # No JDK in this folder (tools\jdk-27* without bin\java.exe; then no such folder, and my.ini gone): FAILED, the files stay, my.ini
  # written by the same run stays and is named; -Start refuses still.
  & $putRun $cjb (Join-Path $cja.Proj 'tools\jdk-27+35')
  $noJdkText = (& $flatText (& $loginOf $cjb)) + (& $flatText (& $gameOf $cjb))
  $jdkStays = '(database\my.ini, written anew by this run, stays)'
  foreach ($jdkState in 'a folder tools\jdk-27+35 without bin\java.exe', 'no folder tools\jdk-27*') {
    if ($jdkState.StartsWith('no ')) {
      Remove-Item -LiteralPath (Join-Path $cjb.Proj 'tools\jdk-27+35') -Recurse -Force
      [IO.File]::Delete($cjb.MyIni)
      $jdkTail = "there is no folder tools\jdk-27* in this one. run\login.bat and run\game.bat were not changed $jdkStays. Now run setup\01_setup.bat (it brings the JDK), then run this step again; start_server.bat refuses until then."
    } else {
      [IO.File]::Delete((& $javaIn $cjb))
      $jdkTail = 'tools\jdk-27+35 of this one has no bin\java.exe. run\login.bat and run\game.bat were not changed. Now delete the folder tools\jdk-27+35, run setup\01_setup.bat (it brings the JDK), then run this step again; start_server.bat refuses until then.'
    }
    $r = Invoke-Step32 $cjb
    Check "copy, ${jdkState}: exit 1, FAILED with the reason and step 01, the files as they were, my.ini there (end '$($r.End)')" (($r.Code -eq 1) -and $r.End.StartsWith('SETUP 32 FAILED: the servers of this folder start the Java of another folder (run\login.bat -> ') -and $r.End.EndsWith($jdkTail) -and [IO.File]::Exists($cjb.MyIni) -and (((& $flatText (& $loginOf $cjb)) + (& $flatText (& $gameOf $cjb))) -ceq $noJdkText))
  }
  $r = Invoke-Run $cjb @('-Start')
  $startLine = @($r.Log.Split("`n") | Where-Object { $_ -match 'SETUP 32 ' }) | Select-Object -Last 1
  Check "copy without a JDK: -Start still refuses, for the Java of the old folder (code $($r.Code), '$startLine')" (($r.Code -eq 1) -and ((Get-OwnCount $cjb) -eq 0) -and $startLine.Contains('SETUP 32 FAILED (local database, -Start): the game folder was moved or copied - run\login.bat starts the Java of another folder (' + (& $javaIn $cja) + ')'))
  [IO.File]::WriteAllText($cjb.Step, (Get-Mutant $StepSrc 'no JDK is no failure' @('    throw "the servers of this folder start the Java of another folder', '    return; throw "the servers of this folder start the Java of another folder')), $Utf8)
  $r = Invoke-Step32 $cjb
  Check "mutant 'no JDK is no failure' caught: code $($r.Code) (end '$($r.End)')" (($r.Code -eq 0) -and (@(Get-L2LocalDbRunForeign $cjb.Proj).Count -eq 2))
  [IO.File]::WriteAllText($cjb.Step, (Read-Crlf $StepSrc), $Utf8)
  # A moved folder (the old one is gone); a Java the player wrote into login.bat himself stays.
  $playerLogin = $oldLogin.Replace((& $javaIn $cja), 'C:\Program Files\Java\jdk-27\bin\java.exe')
  [IO.File]::WriteAllBytes((& $loginOf $cja), [Text.Encoding]::GetEncoding(28591).GetBytes($playerLogin))
  $oldJavaPath = & $javaIn $cja
  $movedTo = Join-Path $Cases 'java_moved\p'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $movedTo))
  [IO.Directory]::Move($cja.Proj, $movedTo)
  $cjm = New-Case 'java_moved'
  $r = Invoke-Step32 $cjm
  Check "a moved folder: step 32 repairs my.ini and run\game.bat in one run; the player's own Java in login.bat stays (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like '*nothing else to do*') -and ('' -eq (Get-L2LocalDbIniForeign $cjm.Proj)) -and ((& $flatText (& $gameOf $cjm)) -ceq $oldGame.Replace($oldJavaPath, (& $javaIn $cjm))) -and ((& $flatText (& $loginOf $cjm)) -ceq $playerLogin) -and (@(Get-L2LocalDbRunForeign $cjm.Proj).Count -eq 0))

  "== The mark ready, my.ini gone or incomplete (25.12, owner's quiz)"
  $ci = New-Case 'ini_gone'
  $r = Invoke-Step32 $ci
  $goodIni = Read-Text $ci.MyIni
  $iniDataPrint = Get-DirPrint $ci.DataDir
  # my.ini set to a text ('' - deleted), Database.ini of the game server with a URL ('' - no file), the step: @{ Run; Port; Whole }.
  $iniRun = {
    param([string]$IniBody, [string]$UrlText)
    if ($IniBody) { Write-Text $ci.MyIni $IniBody } elseif ([IO.File]::Exists($ci.MyIni)) { [IO.File]::Delete($ci.MyIni) }
    $gameIniFile = Join-Path $ci.Proj 'server\game\config\Database.ini'
    if ($UrlText) { Write-Text $gameIniFile "# invented for the harness`r`nLogin = l2bot`r`nPassword = NotARealOne`r`nURL = $UrlText`r`n" } elseif ([IO.File]::Exists($gameIniFile)) { [IO.File]::Delete($gameIniFile) }
    $iniOut = Invoke-Step32 $ci
    $iniPort = Get-L2LocalDbPort $ci.MyIni
    return @{ Run = $iniOut; Port = $iniPort; Whole = ((Read-Text $ci.MyIni) -ceq $goodIni.Replace('port=47400', "port=$iniPort")) }
  }
  $urlHead = 'jdbc:mysql://127.0.0.1:'
  $urlTail = '/l2jmobiusinterlude?useUnicode=true'
  # The word about step 02: one WARNING naming what the URL line names, the end line with the port of my.ini, no 'nothing else to do'.
  $adviceSeen = {
    param($StepRun, [string]$UrlSays, [int]$PortNow)
    $StepRun.Log.Contains("WARNING: the URL line of server\game\config\Database.ini names $UrlSays, the local database is on the port $PortNow - ") -and ([regex]::Matches($StepRun.Log, 'WARNING').Count -eq 1) -and $StepRun.End.EndsWith("- run setup\02_database.bat now, it sets the game server to the port $PortNow")
  }
  $i1 = & $iniRun '' ($urlHead + '47405' + $urlTail)
  Check "my.ini deleted: written anew with the port 47405 of the URL line, the data untouched, no login or password in the log, nothing else to do (port $($i1.Port), end '$($i1.Run.End)')" (($r.Code -eq 0) -and ($i1.Run.Code -eq 0) -and ($i1.Port -eq 47405) -and $i1.Whole -and $i1.Run.Log.Contains('database\my.ini is not there - it is written anew (port 47405 - the one the game server is set to') -and ($i1.Run.End -like '*nothing else to do*') -and (-not $i1.Run.Log.Contains('NotARealOne')) -and (-not $i1.Run.Out.Contains('NotARealOne')) -and ((Get-DirPrint $ci.DataDir) -eq $iniDataPrint))
  $iniStart = Start-L2LocalDb $ci.Proj 30
  Check 'my.ini written anew: the database starts on it and answers' ((-not $iniStart.Already) -and ($iniStart.Port -eq 47405) -and (Test-L2LocalDbAlive $ci.Proj))
  # The database runs and my.ini is gone: a refusal, nothing written.
  $iniDaemon = $iniStart.ProcessId
  $i2 = & $iniRun '' ($urlHead + '47405' + $urlTail)
  Check "my.ini deleted while the database runs: exit 1, FAILED, its PID and 32_local_db_stop.bat named, my.ini not written, it still runs (end '$($i2.Run.End)')" (($i2.Run.Code -eq 1) -and ($i2.Run.End -like "SETUP 32 FAILED*runs (PID $iniDaemon) and database\my.ini is not there - nothing was changed*32_local_db_stop.bat*") -and (-not [IO.File]::Exists($ci.MyIni)) -and ((Get-OwnCount $ci) -eq 1))
  [IO.File]::WriteAllText($ci.Step, (Get-Mutant $StepSrc 'my.ini written while the database runs' @('      if ($own.Count -gt 0) { throw "the database of this folder runs', '      if ($false) { throw "the database of this folder runs')), $Utf8)
  $i2m = & $iniRun '' ($urlHead + '47405' + $urlTail)
  Check "mutant 'my.ini written while the database runs' caught: code $($i2m.Run.Code)" ($i2m.Run.Code -eq 0)
  [IO.File]::WriteAllText($ci.Step, (Read-Crlf $StepSrc), $Utf8)
  [void](Stop-L2LocalDb $ci.Proj '' '')
  $iniDataPrint = Get-DirPrint $ci.DataDir
  $i3 = & $iniRun $goodIni.Replace("port=47400`n", '') ($urlHead + '47406' + $urlTail)
  Check "no port in my.ini: written anew with the port of the URL line (port $($i3.Port))" (($i3.Run.Code -eq 0) -and ($i3.Port -eq 47406) -and $i3.Whole -and $i3.Run.Log.Contains('has no port in [mysqld]'))
  $i4 = & $iniRun ($goodIni -replace '(?m)^datadir=.*\n', '').Replace('port=47400', 'port=47403') ($urlHead + '47406' + $urlTail)
  Check "no datadir in my.ini: written anew, its own port 47403 kept, not the one of the URL line (port $($i4.Port))" (($i4.Run.Code -eq 0) -and ($i4.Port -eq 47403) -and $i4.Whole -and $i4.Run.Log.Contains('has no datadir in [mysqld]') -and $i4.Run.Log.Contains('port 47403 kept') -and (& $adviceSeen $i4.Run 'the port 47406 of this PC' 47403))
  $iniNow = Get-Sha $ci.MyIni
  $i5 = Invoke-Step32 $ci
  Check "again: my.ini the same, the game server is still set to 47406 - the WARNING and step 02 again, the data untouched (end '$($i5.End)')" (($i5.Code -eq 0) -and (& $adviceSeen $i5 'the port 47406 of this PC' 47403) -and ((Get-Sha $ci.MyIni) -eq $iniNow) -and (-not $i5.Log.Contains('written anew')) -and ((Get-DirPrint $ci.DataDir) -eq $iniDataPrint))
  $i6 = & $iniRun ($goodIni -replace '(?m)^datadir=.*$', 'datadir=') ('jdbc:mariadb://localhost:47404' + $urlTail)
  Check "an empty datadir= counts as none (port $($i6.Port) kept, the game server set to 47404 - step 02 named)" (($i6.Run.Code -eq 0) -and ($i6.Port -eq 47400) -and $i6.Whole -and (& $adviceSeen $i6.Run 'the port 47404 of this PC' 47400))
  $i7 = & $iniRun '' ('jdbc:mariadb://localhost:47404' + $urlTail)
  Check "my.ini deleted, the URL line of localhost: its port (port $($i7.Port))" (($i7.Run.Code -eq 0) -and ($i7.Port -eq 47404))
  # A port chosen anew; the same step again: the word about step 02 stays while Database.ini names another port or address.
  foreach ($urlRow in @(@('another address', "jdbc:mysql://192.168.1.5:47405$urlTail", 'no database of this PC'), @('a port outside the range (the database of the system)', "jdbc:mysql://127.0.0.1:3307$urlTail", 'the port 3307 of this PC'), @('no port in the URL', "jdbc:mysql://localhost$urlTail", 'the port 3306 of this PC'))) {
    $i8 = & $iniRun '' $urlRow[1]
    Check "my.ini deleted, $($urlRow[0]): a free port of the range, one WARNING and the end line name setup\02_database.bat (port $($i8.Port), end '$($i8.Run.End)')" (($i8.Run.Code -eq 0) -and ($i8.Port -eq 47400) -and $i8.Whole -and (& $adviceSeen $i8.Run $urlRow[2] 47400))
    $i8b = Invoke-Step32 $ci
    Check "  again, $($urlRow[0]): the same WARNING and end line, my.ini not written (end '$($i8b.End)')" (($i8b.Code -eq 0) -and (& $adviceSeen $i8b $urlRow[2] 47400) -and (-not $i8b.Log.Contains('written anew')))
  }
  $i8 = & $iniRun '' ''
  Check "my.ini deleted, no Database.ini: a free port of the range, one WARNING and the end line name setup\02_database.bat (port $($i8.Port), end '$($i8.Run.End)')" (($i8.Run.Code -eq 0) -and ($i8.Port -eq 47400) -and $i8.Whole -and $i8.Run.Log.Contains('WARNING: my.ini had no port and there is no server\game\config\Database.ini to take it from, the local database is on the port 47400') -and $i8.Run.End.EndsWith('- run setup\02_database.bat now, it sets the game server to the port 47400'))
  $i8b = Invoke-Step32 $ci
  Check "  again, no Database.ini (step 02 has not run yet): nothing else to do (end '$($i8b.End)')" (($i8b.Code -eq 0) -and ($i8b.End -like '*nothing else to do*') -and (-not $i8b.Log.Contains('WARNING')))
  $i8 = & $iniRun $goodIni.Replace('port=47400', 'port=47412') ($urlHead + '47412' + $urlTail)
  Check "my.ini and the URL line name the same port outside the range: nothing else to do (end '$($i8.Run.End)')" (($i8.Run.Code -eq 0) -and ($i8.Port -eq 47412) -and ($i8.Run.End -like '*nothing else to do*') -and (-not $i8.Run.Log.Contains('WARNING')))
  [IO.File]::WriteAllText($ci.Step, (Get-Mutant $StepSrc 'the URL line compared only when the port is chosen' @('      if ($urlPort -ne $mark.Port) {', '      if ($portChosen) {')), $Utf8)
  $im = & $iniRun $goodIni ($urlHead + '47406' + $urlTail)
  Check "mutant 'the URL line compared only when the port is chosen' caught (end '$($im.Run.End)')" (($im.Run.Code -eq 0) -and ($im.Run.End -like '*nothing else to do*'))
  [IO.File]::WriteAllText($ci.Step, (Read-Crlf $StepSrc), $Utf8)
  foreach ($iniMutant in @(
      @('my.ini gone not seen', '    if ($iniWhy) {', '    if ($foreign) {', "$($urlHead)47405$urlTail", 0),
      @('the port of the URL line not taken', '        $keptPort = $urlPort', '        $keptPort = 0', "$($urlHead)47405$urlTail", 47400),
      @('any address of the URL line', '(?:127\.0\.0\.1|localhost)', '[^:/]+', "jdbc:mysql://192.168.1.5:47405$urlTail", 47405),
      @('any port of the URL line', '      if (($keptPort -le 0) -and ($urlPort -ge $PortFirst) -and ($urlPort -le $PortLast)) {', '      if ($keptPort -le 0) {', "$($urlHead)3306$urlTail", 3306))) {
    [IO.File]::WriteAllText($ci.Step, (Get-Mutant $StepSrc $iniMutant[0] @($iniMutant[1], $iniMutant[2])), $Utf8)
    $im = & $iniRun '' $iniMutant[3]
    Check "mutant '$($iniMutant[0])' caught: port $($im.Port) (end '$($im.Run.End)')" (($im.Run.Code -eq 0) -and ($im.Port -eq $iniMutant[4]))
  }
  [IO.File]::WriteAllText($ci.Step, (Read-Crlf $StepSrc), $Utf8)
  # -Stop with the log of the case started anew: the last run only.
  $stopRun = { if ([IO.File]::Exists($ci.RunLog)) { [IO.File]::Delete($ci.RunLog) }; $stopOut = Invoke-Run $ci @('-Stop'); return @{ Code = $stopOut.Code; Log = $stopOut.Log; Own = (Get-OwnCount $ci) } }

  "== -Stop while my.ini does not name the port of the running database (25.12)"
  [void](& $iniRun $goodIni ($urlHead + '47400' + $urlTail))
  $usersSoft = Read-Users $ci
  $usersSoft['l2bot@localhost'] = Get-TextSha 'NotARealOne'
  Write-Text (Join-Path $ci.DataDir 'fake_users.txt') ((@($usersSoft.Keys | ForEach-Object { "$_=$($usersSoft[$_])" }) -join "`n") + "`n")
  # The database started, then my.ini set to a text ('' - deleted), -Stop; the ports its mariadb-admin shutdown was sent to.
  $softRun = {
    param([string]$SoftIni)
    Write-Text $ci.MyIni $goodIni
    [void](Start-L2LocalDb $ci.Proj 30)
    if ($SoftIni) { Write-Text $ci.MyIni $SoftIni } else { [IO.File]::Delete($ci.MyIni) }
    $askedBefore = @(Get-Calls $ci.Proj | Where-Object { $_.Cmd -match ' shutdown\s*$' }).Count
    $softOut = & $stopRun
    $askedNow = @(Get-Calls $ci.Proj | Where-Object { $_.Cmd -match ' shutdown\s*$' } | Select-Object -Skip $askedBefore)
    $softOut.Asked = (@($askedNow | ForEach-Object { if ($_.Cmd -match '--port=(\d+)') { $Matches[1] } }) -join ',')
    return $softOut
  }
  foreach ($softRow in @(@('my.ini deleted', '', 'no port'), @('no port line in my.ini', $goodIni.Replace("port=47400`n", ''), 'no port'), @('my.ini names a port another program listens on', $goodIni.Replace('port=47400', 'port=47407'), 'the port 47407'))) {
    $listenSoft = if ($softRow[2] -ne 'no port') { Open-Listener 47407 } else { $null }
    $so = & $softRun $softRow[1]
    if ($listenSoft) { Close-Listener $listenSoft }
    Check "$($softRow[0]): -Stop asks the database on the port it listens on, it stops by itself, no password in the log (code $($so.Code), asked on $($so.Asked))" (($so.Code -eq 0) -and ($so.Own -eq 0) -and ($so.Asked -eq '47400') -and $so.Log.Contains("database\my.ini names $($softRow[2]) - the running database is asked on the port 47400 it listens on.") -and $so.Log.Contains('stopped by itself (mariadb-admin shutdown as l2bot)') -and (-not $so.Log.Contains('WARNING')) -and (-not $so.Log.Contains('NotARealOne')))
  }
  $ciLib = Join-Path $ci.Setup '32_local_db_lib.ps1'
  [IO.File]::WriteAllText($ciLib, (Get-Mutant $LibSrc 'the port only from my.ini' @('  $portNumber = Get-L2LocalDbAskPort $ownIds $myIniPort', '  $portNumber = $myIniPort')), $Utf8)
  $so = & $softRun ''
  Check "mutant 'the port only from my.ini' caught: my.ini deleted - asked on '$($so.Asked)', stopped hard" (($so.Asked -eq '') -and $so.Log.Contains('stopped hard'))
  $listenSoft = Open-Listener 47407
  $so = & $softRun $goodIni.Replace('port=47400', 'port=47407')
  Close-Listener $listenSoft
  Check "mutant 'the port only from my.ini' caught: the password sent to the port of another program ($($so.Asked))" ($so.Asked -eq '47407')
  [IO.File]::WriteAllText($ciLib, (Read-Crlf $LibSrc), $Utf8)
  # Nothing to ask: the true reason in the log, then the hard way.
  Write-Text $ci.MyIni $goodIni
  $muteDb = Start-Hidden $ci.Daemon @('--fake-hang', "--defaults-file=$($ci.MyIni)")
  [void](Wait-Until { (Get-OwnCount $ci) -eq 1 } 15)
  $so = & $stopRun
  Check "a login, but the process listens on no port: the reason in the log, stopped hard (code $($so.Code))" (($so.Code -eq 0) -and ($so.Own -eq 0) -and $so.Log.Contains("The port of the running database (PID $($muteDb.Id)) was not found: database\my.ini names 47400, and no port listened by that process is seen") -and (-not $so.Log.Contains('No login of the game server')) -and $so.Log.Contains('stopped hard'))
  [void](Start-L2LocalDb $ci.Proj 30)
  $adminExe = Join-Path $ci.Program 'bin\mariadb-admin.exe'
  [IO.File]::Move($adminExe, "$adminExe.away")
  $so = & $stopRun
  [IO.File]::Move("$adminExe.away", $adminExe)
  Check "a login, but no mariadb-admin.exe: the reason in the log, stopped hard (code $($so.Code))" (($so.Code -eq 0) -and ($so.Own -eq 0) -and $so.Log.Contains('There is no tools\mariadb\bin\mariadb-admin.exe - the database cannot be asked') -and (-not $so.Log.Contains('No login of the game server')) -and $so.Log.Contains('stopped hard'))
  $i9 = & $iniRun '' ''
  Check "the case is whole again for the next part (port $($i9.Port))" (($i9.Run.Code -eq 0) -and $i9.Whole)
  [void](Start-L2LocalDb $ci.Proj 30)
  $so = & $stopRun
  Check "no Database.ini: 'No login of the game server' in the log, stopped hard (code $($so.Code))" (($so.Code -eq 0) -and ($so.Own -eq 0) -and $so.Log.Contains('No login of the game server (server\game\config\Database.ini)') -and $so.Log.Contains('stopped hard'))

  "== -Stop right after start_server.bat (25.12, owner's quiz)"
  Check 'keeper: -FreshStartSeconds is 60 by default' ((Read-Crlf $RunSrc).Contains('[int]$FreshStartSeconds = 60)'))
  $freshText = "SETUP 32 FAILED (local database, -Stop): start_server.bat has just started the database (less than 60 seconds ago), the Login / Game server of this folder is about to start - run setup\32_local_db_stop.bat again in a minute. The database was not stopped."
  $stampFile = Join-Path $ci.Setup 'logs\32_local_db_keep.start'
  $dbUp = { if ((Get-OwnCount $ci) -eq 0) { [void](Start-L2LocalDb $ci.Proj 30) } }
  $r = Invoke-Run $ci @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2')
  $f1 = & $stopRun
  Check "-Start, then -Stop at once, no server yet: exit 1, the reason and 'in a minute', the database runs, the lock is free (code $($f1.Code))" (($r.Code -eq 0) -and ($f1.Code -eq 1) -and $f1.Log.Contains($freshText) -and ($f1.Own -eq 1) -and (-not (Test-L2LocalDbLock $ci.Lock).Held))
  [void](Wait-Until { @(Get-Keepers $ci).Count -eq 0 } 20)
  Set-Stamp $ci 30
  $f2 = & $stopRun
  Check "the stamp 30 s old: refused still (code $($f2.Code))" (($f2.Code -eq 1) -and $f2.Log.Contains($freshText) -and ($f2.Own -eq 1))
  $javaFresh = Start-FakeJava $ci
  Set-Stamp $ci 0
  $f3 = & $stopRun
  Stop-Own $javaFresh
  Check "a fresh stamp and the server runs already: refused by the server, as before (code $($f3.Code))" (($f3.Code -eq 1) -and $f3.Log.Contains('server of this folder runs') -and (-not $f3.Log.Contains('has just started')) -and ($f3.Own -eq 1))
  foreach ($stampRow in @(@('61 s old', '61'), @('of the future (an hour)', '-3600'), @('unreadable', 'x'), @('not there', ''))) {
    & $dbUp
    if ($stampRow[1] -eq 'x') { Write-Text $stampFile 'not a number' } elseif (-not $stampRow[1]) { [IO.File]::Delete($stampFile) } else { Set-Stamp $ci ([int]$stampRow[1]) }
    $f4 = & $stopRun
    Check "the stamp $($stampRow[0]): no obstacle - exit 0, stopped (code $($f4.Code))" (($f4.Code -eq 0) -and ($f4.Own -eq 0) -and $f4.Log.Contains('SETUP 32 FINISHED (local database, -Stop): the local database'))
  }
  Set-Stamp $ci 0
  $f5 = & $stopRun
  Check "a fresh stamp and no database: exit 0, nothing to stop (code $($f5.Code))" (($f5.Code -eq 0) -and $f5.Log.Contains('nothing to stop'))
  # The mutants: how each stops with the stamp of $SecondsAgo; the database runs or not.
  foreach ($stampMutant in @(
      @('-Stop does not look at the stamp', '      if (Test-L2LocalDbFreshStart) { throw', '      if ($false) { throw', 0, $true, 0),
      @('a stamp of the future counts', '($stampAge -lt 0) -or ', '', -3600, $true, 1),
      @('the age is not counted', ' -or ($stampAge -ge $FreshStartSeconds)', '', 3600, $true, 1),
      @('a fresh stamp without a database', "  if ((Get-L2LocalDbKeepOwnCount) -le 0) { return `$false }`r`n", '', 0, $false, 1))) {
    [IO.File]::WriteAllText($ci.Run, (Get-Mutant $RunSrc $stampMutant[0] @($stampMutant[1], $stampMutant[2])), $Utf8)
    if ($stampMutant[4]) { & $dbUp } elseif ((Get-OwnCount $ci) -gt 0) { [void](Stop-L2LocalDb $ci.Proj '' '') }
    Set-Stamp $ci $stampMutant[3]
    $f6 = & $stopRun
    Check "mutant '$($stampMutant[0])' caught: exit code $($f6.Code)" ($f6.Code -eq $stampMutant[5])
  }
  [IO.File]::WriteAllText($ci.Run, (Read-Crlf $RunSrc), $Utf8)
  if ((Get-OwnCount $ci) -gt 0) { [void](Stop-L2LocalDb $ci.Proj '' '') }
  # -Start that fails (its port is taken): the stamp is put back as it was - its text or no file; -Stop then does not wait for a server.
  $failStart = {
    param([string]$StampBefore)
    if ($StampBefore) { Write-Text $stampFile $StampBefore } elseif ([IO.File]::Exists($stampFile)) { [IO.File]::Delete($stampFile) }
    if ([IO.File]::Exists($ci.RunLog)) { [IO.File]::Delete($ci.RunLog) }
    $portHolder = Open-Listener 47400
    try { $failOut = Invoke-Run $ci @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2') } finally { Close-Listener $portHolder }
    $failEnd = @($failOut.Log.Split("`n") | Where-Object { $_ -match 'SETUP 32 ' }) | Select-Object -Last 1
    return @{ Refused = (($failOut.Code -eq 1) -and "$failEnd".Contains('SETUP 32 FAILED (local database, -Start): the port 47400 of the local database (database\my.ini) is taken by another program')); Log = $failOut.Log
      Stamp = $(if ([IO.File]::Exists($stampFile)) { Read-Text $stampFile } else { 'no file' }); Left = @([IO.Directory]::GetFiles((Join-Path $ci.Setup 'logs'), '*keep.start.*.tmp')).Count }
  }
  $oldTicks = "$([DateTime]::UtcNow.AddHours(-5).Ticks)"
  foreach ($stampPrior in @(@('an old one', $oldTicks, $oldTicks), @('none', '', 'no file'))) {
    $f7 = & $failStart $stampPrior[1]
    Check "a failed -Start, the stamp before - $($stampPrior[0]): its reason and exit 1, the stamp as it was ($($f7.Stamp)), no temporary file" ($f7.Refused -and ($f7.Stamp -ceq $stampPrior[2]) -and ($f7.Left -eq 0) -and (-not $f7.Log.Contains('WARNING')) -and (-not (Test-L2LocalDbLock $ci.Lock).Held))
  }
  & $dbUp
  $f8 = & $stopRun
  Check "after a failed -Start: -Stop does not wait for a server - exit 0, stopped (code $($f8.Code))" (($f8.Code -eq 0) -and ($f8.Own -eq 0))
  [IO.File]::WriteAllText($ci.Run, (Get-Mutant $RunSrc 'the stamp of a failed -Start stays' @("      if (`$stampSaved) { Restore-L2LocalDbKeepStamp `$stampSaved }`r`n", '')), $Utf8)
  $f7 = & $failStart ''
  & $dbUp
  $f8 = & $stopRun
  Check "mutant 'the stamp of a failed -Start stays' caught: the stamp $($f7.Stamp), -Stop - code $($f8.Code)" ($f7.Refused -and ($f7.Stamp -ne 'no file') -and ($f8.Code -eq 1))
  [void](Stop-L2LocalDb $ci.Proj '' '')
  # The stamp cannot be put back (an error put into the copy): a WARNING, the reason of -Start stays the end line.
  [IO.File]::WriteAllText($ci.Run, (Get-Mutant $RunSrc 'the stamp cannot be put back' @('    if ($null -eq $OldStamp.Before) {', "    throw 'no way back'`r`n    if (`$null -eq `$OldStamp.Before) {")), $Utf8)
  $f7 = & $failStart $oldTicks
  Check 'the stamp cannot be put back: a WARNING in the log, the reason of -Start is not hidden' ($f7.Refused -and $f7.Log.Contains('WARNING: the stamp of -Start (') -and $f7.Log.Contains('could not be put back (no way back)'))
  [IO.File]::WriteAllText($ci.Run, (Read-Crlf $RunSrc), $Utf8)

  "== The mark ready, the data not there (25.12): a copy that was not made to the end"
  $cnd = New-Case 'no_data'
  [void](Invoke-Step32 $cnd)
  [IO.File]::Delete($cnd.MyIni)
  $oldFolderBat = """D:\Old\tools\jdk-27\bin\java.exe"" -jar ..\libs\GameServer.jar`r`n"
  Write-Text (Join-Path $cnd.Proj 'run\game.bat') $oldFolderBat
  $dataAdvice = ' - the game folder was not copied to the end. Copy the whole folder database from the old game folder (its database must be stopped there - setup\32_local_db_stop.bat), then run this step again.'
  $newWorld = ' Or, for a new world, move the whole folder database away and run this step again.'
  $wholeOf = { (Get-DirPrint $cnd.DbDir) + '|' + (Get-DirPrint (Join-Path $cnd.Proj 'run')) + '|' + (Get-DirPrint (Join-Path $cnd.Proj 'tools')) + '|' + (@([IO.Directory]::GetDirectories($cnd.DbDir)) -join ',') }
  $stepLog02 = Join-Path $cnd.Setup 'logs\02_database.log'
  foreach ($dataRow in @(@('has no system folder mysql', { Remove-Item -LiteralPath (Join-Path $cnd.DataDir 'mysql') -Recurse -Force }), @('is empty', { Remove-Item -Path (Join-Path $cnd.DataDir '*') -Recurse -Force }), @('is not there', { [IO.Directory]::Delete($cnd.DataDir) }))) {
    & $dataRow[1]
    $wholeNow = & $wholeOf
    $r = Invoke-Step32 $cnd
    Check "ready, but database\data $($dataRow[0]): exit 1, FAILED with what to copy, no my.ini, run\game.bat and the rest as they were (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -ceq "SETUP 32 FAILED: the mark says that the local database is ready, but database\data $($dataRow[0])$dataAdvice$newWorld Nothing was changed.") -and ((& $wholeOf) -ceq $wholeNow) -and (-not [IO.File]::Exists($cnd.MyIni)))
  }
  [IO.File]::WriteAllText($cnd.Step, (Get-Mutant $StepSrc 'ready without the data goes on' @('  } elseif (($mark.State -eq ''ready'') -and (-not [IO.Directory]::Exists((Join-Path $DbPaths.DataDir ''mysql'')))) {', '  } elseif ($false) {')), $Utf8)
  Remove-Item -LiteralPath (Join-Path $cnd.Proj 'run') -Recurse -Force
  $r = Invoke-Step32 $cnd
  Check "mutant 'ready without the data goes on' caught: code $($r.Code), my.ini written (end '$($r.End)')" (($r.Code -eq 0) -and [IO.File]::Exists($cnd.MyIni))
  [IO.File]::WriteAllText($cnd.Step, (Read-Crlf $StepSrc), $Utf8)
  # The second way of the advice: only where it works - not after step 02 (without the mark this step refuses such a folder).
  Write-Text $stepLog02 "SETUP 02 FINISHED`r`n"
  $r = Invoke-Step32 $cnd
  [IO.Directory]::Move($cnd.DbDir, "$($cnd.DbDir)_away")
  $r2 = Invoke-Step32 $cnd
  Check "step 02 has finished here: no word of a new world - and that way would be refused (end '$($r.End)', without database\ '$($r2.End)')" (($r.Code -eq 1) -and ($r.End -ceq "SETUP 32 FAILED: the mark says that the local database is ready, but database\data is not there$dataAdvice Nothing was changed.") -and ($r2.Code -eq 1) -and ($r2.End -like 'SETUP 32 FAILED*already uses the database of the system*'))
  [IO.File]::Delete($stepLog02)
  $r = Invoke-Step32 $cnd
  Check "no sign of step 02: database\ moved away, this step makes a new one (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $cnd).state -eq 'ready') -and [IO.Directory]::Exists((Join-Path $cnd.DataDir 'mysql')))

  "== Stops: a run stopped in each phase, then again"
  $c2 = New-Case 'creating_ini'
  [void][IO.Directory]::CreateDirectory($c2.DbDir)
  Write-Text $c2.Mark '{"format": 1, "state": "creating", "version": "12.3.4", "time": "2026-12-24T00:00:00Z"}'
  Write-Text $c2.MyIni "[mysqld]`r`nport=3399`r`n"
  $r = Invoke-Step32 $c2
  Check "stopped after the mark (my.ini, no data): again - FINISHED, ready, the new port in my.ini (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $c2).state -eq 'ready') -and ((Get-L2LocalDbPort $c2.MyIni) -eq 47400))
  $c3 = New-Case 'install_fails'
  Set-Ctl 'mariadb-install-db' 'fail'
  $r = Invoke-Step32 $c3
  Set-Ctl 'mariadb-install-db' ''
  Check "mariadb-install-db fails: exit 1, FAILED, the mark stays creating, half a data folder (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*mariadb-install-db failed*') -and ((Read-Mark $c3).state -eq 'creating') -and [IO.Directory]::Exists((Join-Path $c3.DataDir 'mysql')))
  $r = Invoke-Step32 $c3
  Check "  again: the half data folder removed, made anew, FINISHED, ready (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $c3).state -eq 'ready') -and $r.Log.Contains('left by a run that was stopped') -and [IO.File]::Exists((Join-Path $c3.DataDir 'fake_users.txt')))
  $mutRemove = Get-Mutant $StepSrc 'the half data folder not removed' @("    Remove-Item -LiteralPath `$DbPaths.DataDir -Recurse -Force`r`n", '')
  $c3m = New-Case 'mut_remove' 'p' @{ '32_local_db.ps1' = $mutRemove }
  Set-Ctl 'mariadb-install-db' 'fail'
  [void](Invoke-Step32 $c3m)
  Set-Ctl 'mariadb-install-db' ''
  $r = Invoke-Step32 $c3m
  Check "mutant 'the half data folder not removed' caught: again - code $($r.Code)" ($r.Code -ne 0)
  # Killed while root is closed: the pipe database is left; the next run refuses; the keeper stops it hard; then again.
  $c4 = New-Case 'killed'
  Set-Ctl 'mariadb' 'hang'
  $asyncArgs = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $c4.Step) + (Get-StepArgs $GoodZip $GoodSha $GoodBytes $false 47400 47409 @())
  $asyncStep = Start-Hidden $PsExe $asyncArgs
  $hung = Wait-Until { @(Get-Calls $c4.Proj | Where-Object { $_.Name -eq 'mariadb' }).Count -ge 1 } 90
  # 24.12 (the review of P1b): while step 32 runs its lock names it, and 32_local_db_stop.bat does not stop its database.
  $lockOf32 = Test-L2LocalDbLock $c4.Lock
  $stopWhile32 = Invoke-Run $c4 @('-Stop')
  Check "while step 32 closes root: its lock is held with the token 'step 32 PID $($asyncStep.Id)'; -Stop - exit 1, FAILED (local database, -Stop) naming it, the database of the step still runs (token '$($lockOf32.Token)', code $($stopWhile32.Code))" ($hung -and $lockOf32.Held -and ($lockOf32.Token -eq "step 32 PID $($asyncStep.Id)") -and ($stopWhile32.Code -eq 1) -and $stopWhile32.Log.Contains("SETUP 32 FAILED (local database, -Stop): step 32 PID $($asyncStep.Id) works with the local database of this folder") -and ((Get-OwnCount $c4) -eq 1))
  Stop-Own $asyncStep
  foreach ($hungCall in @(Get-Calls $c4.Proj | Where-Object { $_.Name -eq 'mariadb' })) { try { Stop-Process -Id $hungCall.Id -Force -ErrorAction Stop } catch { } }
  Set-Ctl 'mariadb' ''
  Check "killed while root is closed: the mark stays creating, the database without the network is left (own: $(Get-OwnCount $c4))" ($hung -and ((Read-Mark $c4).state -eq 'creating') -and ((Get-OwnCount $c4) -eq 1))
  $dataPrint4 = Get-DirPrint $c4.DataDir
  $r = Invoke-Step32 $c4
  Check "  again: exit 1, FAILED - a database of this folder runs, 32_local_db_stop.bat named, data unchanged (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*runs*32_local_db_stop.bat*') -and ((Get-DirPrint $c4.DataDir) -eq $dataPrint4))
  $r = Invoke-Run $c4 @('-Stop')
  Check "  keeper -Stop without Database.ini: exit 0, the own PID stopped hard (code $($r.Code))" (($r.Code -eq 0) -and $r.Log.Contains('stopped hard') -and ((Get-OwnCount $c4) -eq 0))
  $r = Invoke-Step32 $c4
  Check "  again: FINISHED, ready (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $c4).state -eq 'ready') -and ((Get-OwnCount $c4) -eq 0))
  # 30.12: the database outlives the killed step because the step stays out of the job of its downloads; in the way of the other steps it
  # would end in the middle of its writing.
  $c4m = New-Case 'mut_one_job' 'p' @{ '32_local_db.ps1' = (Get-Mutant $StepSrc 'the step in the job of its downloads' @('  Initialize-Children -stepStays', '  Initialize-Children')) }
  Set-Ctl 'mariadb' 'hang'
  $asyncStep = Start-Hidden $PsExe (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $c4m.Step) + (Get-StepArgs $GoodZip $GoodSha $GoodBytes $false 47400 47409 @()))
  $hung = Wait-Until { @(Get-Calls $c4m.Proj | Where-Object { $_.Name -eq 'mariadb' }).Count -ge 1 } 90
  $ownBefore = Get-OwnCount $c4m
  Stop-Own $asyncStep
  Set-Ctl 'mariadb' ''
  [void](Wait-Until { (Get-OwnCount $c4m) -eq 0 } 5)
  Check "mutant 'the step in the job of its downloads' caught: the database ends with the killed step (own: $ownBefore, then $(Get-OwnCount $c4m))" ($hung -and ($ownBefore -eq 1) -and ((Get-OwnCount $c4m) -eq 0))
  # The shutdown over the pipe fails: the step stops its own database hard and fails; again - ready.
  $c5 = New-Case 'shutdown_fails'
  Set-Ctl 'mariadb-admin' 'failshutdown'
  $r = Invoke-Step32 $c5
  Set-Ctl 'mariadb-admin' ''
  Check "the shutdown over the pipe fails: exit 1, FAILED, the database of the step stopped hard, nothing left running (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*did not stop by itself*') -and $r.Log.Contains('stopped hard') -and ((Get-OwnCount $c5) -eq 0) -and ((Read-Mark $c5).state -eq 'creating'))
  $r = Invoke-Step32 $c5
  Check "  again: FINISHED, ready (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $c5).state -eq 'ready'))
  # The database of the game in a data folder of 'creating': never deleted.
  $runGame = {
    param($Case)
    [void][IO.Directory]::CreateDirectory((Join-Path $Case.DataDir 'l2jmobiusinterlude'))
    Write-Text (Join-Path $Case.DataDir 'l2jmobiusinterlude\characters.frm') 'world'
    Write-Text (Join-Path $Case.DataDir 'mysql\db.opt') 'fake'
    Write-Text $Case.Mark '{"format": 1, "state": "creating", "version": "12.3.4", "time": "2026-12-24T00:00:00Z"}'
    Write-Text $Case.MyIni "[mysqld]`r`nport=47400`r`n"
    $before = Get-DirPrint $Case.DbDir
    $gameRun = Invoke-Step32 $Case
    return @{ Run = $gameRun; Same = ([IO.File]::Exists((Join-Path $Case.DataDir 'l2jmobiusinterlude\characters.frm')) -and ((Get-DirPrint $Case.DbDir) -eq $before)) }
  }
  $c6 = New-Case 'game_db'
  $g6 = & $runGame $c6
  Check "the database of the game in 'creating': exit 1, FAILED, nothing deleted (end '$($g6.Run.End)')" (($g6.Run.Code -eq 1) -and ($g6.Run.End -like 'SETUP 32 FAILED*database of the game*') -and $g6.Same)
  $mutGame = Get-Mutant $StepSrc 'the database of the game not guarded' @(
    "  if (`$mark -and (`$mark.State -eq 'creating') -and [IO.Directory]::Exists(`$DbPaths.GameDb)) {", "  if (`$false) {",
    "    if ([IO.Directory]::Exists(`$DbPaths.GameDb)) { throw ""internal: `$(`$DbPaths.GameDb) is there - nothing was deleted"" }`r`n", '')
  $c6m = New-Case 'mut_game' 'p' @{ '32_local_db.ps1' = $mutGame }
  $g6m = & $runGame $c6m
  Check "mutant 'the database of the game not guarded' caught: the world is $(if ($g6m.Same) { 'kept' } else { 'deleted' })" (-not $g6m.Same)

  "== The port"
  $c7 = New-Case 'port_next'
  $listen7 = Open-Listener 47400
  $r = Invoke-Step32 $c7 @() -First 47400 -Last 47402
  Close-Listener $listen7
  Check "47400 taken: the next one, 47401, in my.ini (end '$($r.End)')" (($r.Code -eq 0) -and ((Get-L2LocalDbPort $c7.MyIni) -eq 47401) -and $r.Log.Contains('Port 47400 is taken'))
  $mutPort = Get-Mutant $StepSrc 'the first port taken without a look' @('    if (-not (Test-L2LocalDbPortBusy $candidate)) { return $candidate }', '    return $candidate')
  $c7m = New-Case 'mut_port' 'p' @{ '32_local_db.ps1' = $mutPort }
  $listen7 = Open-Listener 47400
  [void](Invoke-Step32 $c7m @() -First 47400 -Last 47402)
  Close-Listener $listen7
  Check "mutant 'the first port taken without a look' caught: port $(Get-L2LocalDbPort $c7m.MyIni)" ((Get-L2LocalDbPort $c7m.MyIni) -ne 47401)
  $c8 = New-Case 'port_none'
  $listens = @(47400, 47401, 47402 | ForEach-Object { Open-Listener $_ })
  $r = Invoke-Step32 $c8 @() -First 47400 -Last 47402
  foreach ($listener in $listens) { Close-Listener $listener }
  Check "every port taken: exit 1, FAILED, database\ not made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*every port of 47400..47402 is taken*') -and (-not [IO.Directory]::Exists($c8.DbDir)))

  "== Refusals before anything is changed"
  $untouched = { param($Case) (-not [IO.Directory]::Exists($Case.Program)) -and (-not [IO.Directory]::Exists($Case.DbDir)) -and (-not [IO.Directory]::Exists($Case.ArcDir)) }
  $cs = New-Case 'space' 'p q'
  $r = Invoke-Step32 $cs
  Check "a space in the path: exit 1, FAILED, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*space*') -and (& $untouched $cs))
  $cy = New-Case 'cyr' $CyrA
  $r = Invoke-Step32 $cy
  Check "non-English letters in the path: exit 1, FAILED, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*non-English letters*') -and (& $untouched $cy))
  $c32 = New-Case 'bits32'
  $r = Invoke-Step32 $c32 @('-Assume32Bit')
  Check "32-bit Windows: exit 1, FAILED, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*32-bit*') -and (& $untouched $c32))
  $cl = New-Case 'locked'
  $held = New-Object IO.FileStream($cl.Lock, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
  try { $r = Invoke-Step32 $cl } finally { $held.Dispose() }
  Check "the lock held (no token): exit 1, 'another run works with the local database' on the screen, no log, nothing made (code $($r.Code))" (($r.Code -eq 1) -and $r.Out.Contains("SETUP 32 FAILED: another run works with the local database of this folder (the lock $($cl.Lock) is held) - wait until it ends") -and (-not [IO.File]::Exists($cl.Log)) -and (& $untouched $cl))
  # 24.12 (the review of P1b): the lock of every run that works with the local database - a holder of another step is named.
  $held = Enter-L2LocalDbLock $cl.Lock 'step 02 PID 4141'
  try { $r = Invoke-Step32 $cl; $rUndo = Invoke-Step32 $cl @('-Undo') } finally { $held.Dispose() }
  Check "the lock held by step 02 (its token): exit 1, FAILED and UNDO FAILED name 'step 02 PID 4141', no log, nothing made (codes $($r.Code), $($rUndo.Code))" (($r.Code -eq 1) -and $r.Out.Contains('SETUP 32 FAILED: step 02 PID 4141 works with the local database of this folder') -and ($rUndo.Code -eq 1) -and $rUndo.Out.Contains('SETUP 32 UNDO FAILED: step 02 PID 4141 works with the local database of this folder') -and (-not [IO.File]::Exists($cl.Log)) -and (& $untouched $cl))
  $cj = New-Case 'server_runs'
  $java3 = Start-FakeJava $cj 'javaw.exe'
  $r = Invoke-Step32 $cj
  Stop-Own $java3
  Check "a Game server of this folder runs (javaw.exe): exit 1, FAILED, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*server of this folder runs*') -and (-not [IO.Directory]::Exists($cj.Program)) -and (-not [IO.Directory]::Exists($cj.DbDir)))
  $cjo = New-Case 'server_elsewhere'
  $java3 = Start-FakeJava $cj
  $r = Invoke-Step32 $cjo
  Stop-Own $java3
  Check "a Game server of another folder runs: not a refusal - FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $cjo).state -eq 'ready'))
  # The database of the system: step 02 finished (its log), or Database.ini says Login = l2bot (only that line is read).
  $systemRun = {
    param($Case, [string]$Sign, [string]$MarkState = '')
    if ($Sign -eq 'log') { Write-Text (Join-Path $Case.Setup 'logs\02_database.log') "02_database`r`n`r`nSETUP 02 FINISHED`r`n" }
    if ($Sign -eq 'login') { Write-Text (Join-Path $Case.Proj 'server\game\config\Database.ini') "# invented for the harness`r`nURL = jdbc:mariadb://127.0.0.1:3306/l2jmobiusinterlude`r`nLogin = l2bot`r`nPassword = NotARealOne`r`n" }
    if ($Sign -eq 'config') { [void][IO.Directory]::CreateDirectory((Join-Path $Case.Proj 'server\game\config')) }
    if ($Sign -eq 'other') { Write-Text (Join-Path $Case.Proj 'server\game\config\Database.ini') "Login = someone`r`n" }
    if ($MarkState) { Write-Text $Case.Mark "{`"format`": 1, `"state`": `"$MarkState`", `"version`": `"12.3.4`", `"time`": `"2026-12-24T00:00:00Z`"}" }
    return (Invoke-Step32 $Case)
  }
  $nothingMade = { param($Case) (-not [IO.Directory]::Exists($Case.Program)) -and (-not [IO.Directory]::Exists($Case.DataDir)) -and (-not [IO.Directory]::Exists($Case.ArcDir)) }
  $cy2 = New-Case 'system_log'
  $r = & $systemRun $cy2 'log'
  Check "step 02 finished (its log, no server\game\config): exit 1, FAILED - database of the system, later, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*database of the system*step 02 finished*later*') -and (& $untouched $cy2))
  $cy4 = New-Case 'system_login'
  $r = & $systemRun $cy4 'login'
  Check "Database.ini with Login = l2bot: exit 1, FAILED - database of the system, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*database of the system*Login = l2bot*') -and (& $untouched $cy4) -and (-not $r.Log.Contains('NotARealOne')))
  $cy5 = New-Case 'system_creating'
  $r = & $systemRun $cy5 'log' 'creating'
  Check "a mark 'creating' and step 02 finished: exit 1, FAILED - database of the system, nothing made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*database of the system*') -and (& $nothingMade $cy5) -and ((Read-Mark $cy5).state -eq 'creating'))
  $cy3 = New-Case 'system_half'
  $r = & $systemRun $cy3 'config'
  Check "only server\game\config: not that refusal - FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $cy3).state -eq 'ready'))
  $cy6 = New-Case 'system_other'
  $r = & $systemRun $cy6 'other'
  Check "Database.ini with another Login: not that refusal - FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $cy6).state -eq 'ready'))
  $mutSystem = Get-Mutant $StepSrc 'no refusal on the database of the system' @('    if ($systemWhy) { throw', '    if ($false) { throw')
  $cy2m = New-Case 'mut_system' 'p' @{ '32_local_db.ps1' = $mutSystem }
  $r = & $systemRun $cy2m 'log'
  Check "mutant 'no refusal on the database of the system' caught: code $($r.Code)" (($r.Code -eq 0) -or (-not (& $untouched $cy2m)))
  $mutLogin = Get-Mutant $StepSrc 'Database.ini not looked at' @("  if ((Get-L2LocalDbLoginName `$Root) -eq 'l2bot') { return 'server\game\config\Database.ini has Login = l2bot' }`r`n", '')
  $cy4m = New-Case 'mut_login' 'p' @{ '32_local_db.ps1' = $mutLogin }
  $r = & $systemRun $cy4m 'login'
  Check "mutant 'Database.ini not looked at' caught: code $($r.Code)" ($r.Code -eq 0)
  $mutCreating = Get-Mutant $StepSrc 'a mark creating not checked' @("  if ((-not `$mark) -or (`$mark.State -eq 'creating')) {`r`n    if (`$systemWhy)", "  if (-not `$mark) {`r`n    if (`$systemWhy)")
  $cy5m = New-Case 'mut_creating' 'p' @{ '32_local_db.ps1' = $mutCreating }
  $r = & $systemRun $cy5m 'log' 'creating'
  Check "mutant 'a mark creating not checked' caught: code $($r.Code)" ($r.Code -eq 0)
  $cd = New-Case 'db_foreign'
  Write-Text (Join-Path $cd.DbDir 'notes.txt') 'not ours'
  $r = Invoke-Step32 $cd
  Check "database\ without the mark: exit 1, FAILED, its file kept, nothing else made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*without the mark*') -and ((Read-Text (Join-Path $cd.DbDir 'notes.txt')) -eq 'not ours') -and (@(Get-ChildItem -LiteralPath $cd.DbDir).Count -eq 1) -and (-not [IO.Directory]::Exists($cd.Program)))
  $ce = New-Case 'db_empty'
  [void][IO.Directory]::CreateDirectory($ce.DbDir)
  $r = Invoke-Step32 $ce
  Check "an empty database\ (a run stopped before the mark): FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and ((Read-Mark $ce).state -eq 'ready'))
  # Only local_db.json.tmp in database\ (a run stopped while it wrote the mark): deleted, from scratch.
  $tmpRun = { param($Case, [bool]$WithOther) Write-Text ($Case.Mark + '.tmp') '{"format": 1, "state": "creat'; if ($WithOther) { Write-Text (Join-Path $Case.DbDir 'notes.txt') 'not ours' }; return (Invoke-Step32 $Case) }
  $ct = New-Case 'mark_tmp'
  $r = & $tmpRun $ct $false
  Check "only database\local_db.json.tmp: deleted (log line), FINISHED, ready (end '$($r.End)')" (($r.Code -eq 0) -and $r.Log.Contains('Deleted database\local_db.json.tmp') -and ((Read-Mark $ct).state -eq 'ready') -and (-not [IO.File]::Exists($ct.Mark + '.tmp')))
  $ct2 = New-Case 'mark_tmp_other'
  $r = & $tmpRun $ct2 $true
  Check "local_db.json.tmp and another file: exit 1, FAILED without the mark, both kept (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED*without the mark*') -and [IO.File]::Exists($ct2.Mark + '.tmp') -and [IO.File]::Exists((Join-Path $ct2.DbDir 'notes.txt')))
  $mutTmp = Get-Mutant $StepSrc 'local_db.json.tmp - an eternal refusal' @('($dbEntries.Count -eq 1) -and ($dbEntries[0] -ieq $markTemp) -and [IO.File]::Exists($markTemp)', '$false')
  $ctm = New-Case 'mut_tmp' 'p' @{ '32_local_db.ps1' = $mutTmp }
  $r = & $tmpRun $ctm $false
  Check "mutant 'local_db.json.tmp - an eternal refusal' caught: code $($r.Code)" ($r.Code -ne 0)
  $cn = New-Case 'undo_nothing'
  $r = Invoke-Step32 $cn @('-Undo')
  Check "undo with nothing made: exit 0, nothing to undo (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 UNDO FINISHED*nothing to undo*'))
  $co = New-Case 'undo_not_ours'
  [void][IO.Directory]::CreateDirectory((Join-Path $co.Program 'bin'))
  foreach ($fakeName in $FakeNames) { Copy-Item -LiteralPath $FakeExe -Destination (Join-Path $co.Program "bin\$fakeName") }
  $r = Invoke-Step32 $co @('-Undo')
  Check "undo of a tools\mariadb this step did not make: exit 1, UNDO FAILED, kept (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 UNDO FAILED*not made by this step*') -and [IO.File]::Exists($co.Daemon))
  $r = Invoke-Step32 $co
  Check "install over a tools\mariadb answering 12.3.4 without a record (a run stopped after the move): adopted, FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and $r.Log.Contains('the record is written now') -and [IO.File]::Exists($co.State) -and ((Read-Mark $co).state -eq 'ready'))
  $versionRun = {
    param($Case)
    [void][IO.Directory]::CreateDirectory((Join-Path $Case.Program 'bin'))
    foreach ($fakeName in $FakeNames) { Copy-Item -LiteralPath $FakeExe -Destination (Join-Path $Case.Program "bin\$fakeName") }
    Write-Text (Join-Path $Case.Program 'bin\mariadbd.exe.ver') '12.3.3'
    $before = Get-DirPrint $Case.Program
    $versionOut = Invoke-Step32 $Case
    return @{ Run = $versionOut; Same = ((Get-DirPrint $Case.Program) -eq $before) }
  }
  $cv = New-Case 'foreign_version'
  $v1 = & $versionRun $cv
  Check "a tools\mariadb of 12.3.3 without a record: exit 1, FAILED - not made by this step, it answers 12.3.3, nothing deleted, database\ not made (end '$($v1.Run.End)')" (($v1.Run.Code -eq 1) -and ($v1.Run.End -like 'SETUP 32 FAILED*not made by this step*answers 12.3.3*') -and $v1.Same -and (-not [IO.Directory]::Exists($cv.DbDir)))
  $mutVersion = Get-Mutant $StepSrc 'any version adopted' @('if ((-not $record.Data) -and ($haveVersion -eq $PinnedVersion)) {', 'if (-not $record.Data) {')
  $cvm = New-Case 'mut_version' 'p' @{ '32_local_db.ps1' = $mutVersion }
  $v2 = & $versionRun $cvm
  Check "mutant 'any version adopted' caught: code $($v2.Run.Code)" ($v2.Run.Code -eq 0)

  # 28.12 (ADR-2011): a program of an earlier step stays (its record and its print fit) - local_db.json names it, not the pinned one.
  $standsRun = {
    param($Case)
    $madeRun = Invoke-Step32 $Case
    [IO.Directory]::Delete($Case.DbDir, $true)
    Write-Text (Join-Path $Case.Program 'bin\mariadbd.exe.ver') '12.3.3'
    $stayRun = Invoke-Step32 $Case
    return @{ First = $madeRun; Second = $stayRun; Version = "$((Read-Mark $Case).version)" }
  }
  $s1 = & $standsRun (New-Case 'stands_version')
  Check "an older program made by this step stays: FINISHED, local_db.json has its version $($s1.Version), not the pinned 12.3.4 (end '$($s1.Second.End)')" (($s1.First.Code -eq 0) -and ($s1.Second.Code -eq 0) -and ($s1.Version -eq '12.3.3'))
  $s2 = & $standsRun (New-Case 'mut_stands' 'p' @{ '32_local_db.ps1' = (Get-Mutant $StepSrc 'the pinned version in the mark' @('$standsVersion = Get-L2LocalDbVersion $DbPaths.Program', '$standsVersion = ''''')) })
  Check "mutant 'the pinned version in the mark' caught: $($s2.Version)" (($s2.Second.Code -eq 0) -and ($s2.Version -eq '12.3.4'))

  "== Leftovers of runs that were stopped"
  $cl2 = New-Case 'left_unpack'
  $leftRun = {
    param($Case)
    Write-Text (Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip.part') 'half a download'
    Write-Text (Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.unpack\mariadb-12.3.4-winx64\bin\mariadbd.exe') 'half an unpack'
    return (Invoke-Step32 $Case)
  }
  $r = & $leftRun $cl2
  Check "a .part (no beginning of an archive) and an .unpack left by a run stopped while downloading / unpacking / moving: removed by the next run, FINISHED, backup\mariadb empty (end '$($r.End)')" (($r.Code -eq 0) -and $r.Log.Contains('.part is not the beginning of an archive - deleted.') -and $r.Log.Contains('.unpack is there - left by a run that was stopped') -and (@(Get-ChildItem -LiteralPath $cl2.ArcDir -Force -ErrorAction SilentlyContinue).Count -eq 0) -and ((Read-Mark $cl2).state -eq 'ready'))
  $mutUnpack = Get-Mutant $StepSrc 'the .unpack of a stopped run not removed' @("    Remove-L2LocalDbOwnDir `$Staging`r`n  }`r`n  `$unpackWatch", "  }`r`n  `$unpackWatch")
  $cl2m = New-Case 'mut_unpack' 'p' @{ '32_local_db.ps1' = $mutUnpack }
  $r = & $leftRun $cl2m
  Check "mutant 'the .unpack of a stopped run not removed' caught: code $($r.Code)" ($r.Code -ne 0)
  $leftReady = {
    param($Case)
    Write-Text (Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip.part') 'half a download'
    Write-Text (Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.unpack\mariadb-12.3.4-winx64\bin\mariadbd.exe') 'the rest of a move'
    return (Invoke-Step32 $Case)
  }
  $r = & $leftReady $cl2
  Check "the program in place, a .part and an .unpack left: removed (log lines), FINISHED, nothing else to do (end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like '*nothing else to do*') -and $r.Log.Contains('.unpack left by a run that was stopped') -and $r.Log.Contains('.zip.part left by a run that was stopped') -and (@(Get-ChildItem -LiteralPath $cl2.ArcDir -Force -ErrorAction SilentlyContinue).Count -eq 0))
  $mutLeftReady = Get-Mutant $StepSrc 'the .unpack left when the program is in place' @("  if ([IO.Directory]::Exists(`$Staging)) {`r`n    try { Remove-L2LocalDbOwnDir", "  if (`$false) {`r`n    try { Remove-L2LocalDbOwnDir")
  $cl3m = New-Case 'mut_left_ready' 'p' @{ '32_local_db.ps1' = $mutLeftReady }
  [void](Invoke-Step32 $cl3m)
  [void](& $leftReady $cl3m)
  Check "mutant 'the .unpack left when the program is in place' caught" ([IO.Directory]::Exists((Join-Path $cl3m.ArcDir 'mariadb-12.3.4-winx64.unpack')))
  # tools\mariadb of this step whose bin\mariadbd.exe is not the one of the record: renamed aside to broken_<time>, unpacked anew.
  $cb = New-Case 'broken'
  [void](Invoke-Step32 $cb)
  $brokenRun = {
    param($Case)
    [IO.File]::SetLastWriteTimeUtc($Case.Daemon, [DateTime]::UtcNow.AddDays(-1))
    $brokenOut = Invoke-Step32 $Case
    return @{ Run = $brokenOut; Aside = @(Get-ChildItem -LiteralPath $Case.ArcDir -Directory -Filter 'broken_*' -ErrorAction SilentlyContinue) }
  }
  $b1 = & $brokenRun $cb
  $printNow = "$((New-Object IO.FileInfo($cb.Daemon)).Length)|$((New-Object IO.FileInfo($cb.Daemon)).LastWriteTimeUtc.Ticks)"
  Check "another bin\mariadbd.exe in tools\mariadb of this step: renamed to backup\mariadb\broken_<time>, unpacked anew, the record new, FINISHED (end '$($b1.Run.End)')" (($b1.Run.Code -eq 0) -and $b1.Run.Log.Contains('renamed to backup\mariadb\broken_') -and ($b1.Aside.Count -eq 1) -and ((ConvertFrom-Json (Read-Text $cb.State)).daemon_print -eq $printNow))
  $mutBroken = Get-Mutant $StepSrc 'the print not compared' @('  return ((Get-L2LocalDbFilePrint $DbPaths.Daemon) -ceq [string]$RecordRead.Data.daemon_print)', '  return $true')
  $cbm = New-Case 'mut_broken' 'p' @{ '32_local_db.ps1' = $mutBroken }
  [void](Invoke-Step32 $cbm)
  $b2 = & $brokenRun $cbm
  Check "mutant 'the print not compared' caught: $($b2.Aside.Count) broken_ folder(s)" ($b2.Aside.Count -eq 0)
  # The undo removes what this step left in backup\mariadb - and nothing else there.
  $undoLeft = {
    param($Case)
    Write-Text (Join-Path $Case.ArcDir 'removed_20261224_000000_000\x.txt') 'old'
    Write-Text (Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip') 'an archive'
    Write-Text (Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip.part') 'half'
    Write-Text (Join-Path $Case.ArcDir 'keep_me.txt') 'not of this step'
    Write-Text (Join-Path $Case.ArcDir 'broken_old\y.txt') 'a name not of this step'
    $undoOut = Invoke-Step32 $Case @('-Undo')
    return @{ Run = $undoOut; Names = @(Get-ChildItem -LiteralPath $Case.ArcDir -Force -ErrorAction SilentlyContinue | ForEach-Object { $_.Name } | Sort-Object) }
  }
  $u1 = & $undoLeft $cb
  Check "undo: broken_<time>, removed_<time>, the archive and the .part removed and named in the log; keep_me.txt and broken_old kept (left: $($u1.Names -join ', '))" (($u1.Run.Code -eq 0) -and (($u1.Names -join ',') -eq 'broken_old,keep_me.txt') -and $u1.Run.Log.Contains('Deleted backup\mariadb\broken_2') -and $u1.Run.Log.Contains('Deleted backup\mariadb\removed_20261224_000000_000 (left by this step)') -and $u1.Run.Log.Contains('Deleted backup\mariadb\mariadb-12.3.4-winx64.zip (left by this step)'))
  $mutUndoLeft = Get-Mutant $StepSrc 'the undo leaves broken_ and removed_' @('  foreach ($leftDir in $leftDirs) {', '  foreach ($leftDir in @()) {')
  $cum = New-Case 'mut_undo_left' 'p' @{ '32_local_db.ps1' = $mutUndoLeft }
  [void](Invoke-Step32 $cum)
  $u2 = & $undoLeft $cum
  Check "mutant 'the undo leaves broken_ and removed_' caught: left $($u2.Names -join ', ')" ($u2.Names -contains 'removed_20261224_000000_000')

  "== Archives"
  $archiveCase = {
    param([string]$Name, [string]$Url, [string]$Sha, [long]$ZipBytes, [string]$Want, [bool]$ZipStays)
    $ac = New-Case $Name
    $ar = Invoke-Step32 $ac @() $Url $Sha $ZipBytes
    # A file of the pinned size and SHA-256 stays for the next run (no new download); a wrong one is deleted; never a .part or .unpack.
    $leftovers = @(Get-ChildItem -LiteralPath $ac.ArcDir -Force -ErrorAction SilentlyContinue | Where-Object { (-not $ZipStays) -or ($_.Name -ne 'mariadb-12.3.4-winx64.zip') })
    Write-Host (Check "${Name}: exit 1, FAILED ($Want), no tools\mariadb, $(if ($ZipStays) { 'only the checked archive' } else { 'nothing' }) left in backup\mariadb, database\ not made (end '$($ar.End)')" (($ar.Code -eq 1) -and ($ar.End -like "SETUP 32 FAILED*$Want*") -and (-not [IO.Directory]::Exists($ac.Program)) -and ($leftovers.Count -eq 0) -and (-not [IO.Directory]::Exists($ac.DbDir))))
    return $ac
  }
  [void](& $archiveCase 'arc_size' $GoodZip $GoodSha ($GoodBytes - 1) 'cannot download mariadb-12.3.4-winx64.zip*the server gives another file' $false)
  [void](& $archiveCase 'arc_sha' $GoodZip ('ab' * 32) $GoodBytes 'is not the pinned file twice in a row' $false)
  # A wrong archive that is there already: deleted, downloaded anew in the same run.
  $ach = New-Case 'arc_wrong_there'
  Write-Text (Join-Path $ach.ArcDir 'mariadb-12.3.4-winx64.zip') 'not an archive'
  $r = Invoke-Step32 $ach
  Check "arc_wrong_there: the wrong archive deleted, the right one downloaded in the same run, FINISHED (end '$($r.End)')" (($r.Code -eq 0) -and $r.Log.Contains('Downloading mariadb-12.3.4-winx64.zip') -and ((Read-Mark $ach).state -eq 'ready'))
  # The right one that is there (a run stopped while unpacking): nothing is asked.
  $aco = New-Case 'arc_good_there'
  [void][IO.Directory]::CreateDirectory($aco.ArcDir)
  Copy-Item -LiteralPath $BigZip -Destination (Join-Path $aco.ArcDir 'mariadb-12.3.4-winx64.zip')
  $r = Invoke-Download $aco 'there' 'drop'
  Check "arc_good_there: the right archive is there - nothing is asked, FINISHED (asked: $($r.Asked.Count); end '$($r.End)')" (($r.Code -eq 0) -and ($r.Asked.Count -eq 0) -and $r.Log.Contains('is downloaded already'))
  $slipCase = & $archiveCase 'arc_slip' $SlipZip (Get-Sha $SlipZip) ((New-Object IO.FileInfo($SlipZip)).Length) 'leads outside' $true
  Check 'arc_slip: no escape.txt written anywhere near' (@(Get-ChildItem -LiteralPath (Split-Path -Parent $slipCase.Proj) -Recurse -Filter 'escape.txt' -ErrorAction SilentlyContinue).Count -eq 0)
  [void](& $archiveCase 'arc_outside' $OutZip (Get-Sha $OutZip) ((New-Object IO.FileInfo($OutZip)).Length) 'outside its folder' $true)
  $upCase = & $archiveCase 'arc_updot' $UpZip (Get-Sha $UpZip) ((New-Object IO.FileInfo($UpZip)).Length) 'leads outside' $true
  Check "arc_updot: the entry mariadb-12.3.4-winx64/../../x wrote nothing (no x near the case)" (-not [IO.File]::Exists((Join-Path $upCase.ArcDir 'x')) -and (-not [IO.File]::Exists((Join-Path $upCase.Proj 'backup\x'))))
  $mutSlip = Get-Mutant $StepSrc 'the names of the archive not checked' @(
    '$bad = (-not $relName) -or $relName.StartsWith(''\'') -or $relName.Contains('':'') -or (@($relName.Split(''\'') | Where-Object { $_ -eq ''..'' }).Count -gt 0)', '$bad = $false',
    '      if ((-not $bad) -and (-not $entryFull.StartsWith($Staging + ''\'', [StringComparison]::OrdinalIgnoreCase))) { $bad = $true }', '')
  $cum2 = New-Case 'mut_slip' 'p' @{ '32_local_db.ps1' = $mutSlip }
  [void](Invoke-Step32 $cum2 @() $UpZip (Get-Sha $UpZip) ((New-Object IO.FileInfo($UpZip)).Length))
  Check "mutant 'the names of the archive not checked' caught: x written outside the unpack folder" ([IO.File]::Exists((Join-Path $cum2.ArcDir 'x')))
  [void](& $archiveCase 'arc_version' $OldZip (Get-Sha $OldZip) ((New-Object IO.FileInfo($OldZip)).Length) "answers '12.3.3'" $true)
  Check 'the harness never gives step 32 a foreign http(s) address' ($(try { Assert-LocalUrl 'https://archive.mariadb.org/x.zip'; $false } catch { $true }))

  "== The download is broken off, stands still, does not come (the file server of the harness, $($BigData.Length) bytes)"
  # The piece an older version of the step left: the same file, so it is gone on with. No connection - the piece stays.
  $setPiece = { param($Case) $piece = New-Object byte[] 100000; [Array]::Copy($BigData, $piece, $piece.Length); [void][IO.Directory]::CreateDirectory($Case.ArcDir); [IO.File]::WriteAllBytes((Join-Path $Case.ArcDir 'mariadb-12.3.4-winx64.zip.part'), $piece) }
  $cg = New-Case 'get_pieces'
  $r = Invoke-Download $cg 'pieces' 'pieces'
  Check "broken off again and again - each time on from the same place, FINISHED, nothing left in backup\mariadb (asked from $($r.Asked -join ', '); end '$($r.End)')" (($r.Code -eq 0) -and ($r.Asked.Count -ge 4) -and (($r.Asked -join ',') -ceq (@($r.Asked | Sort-Object -Unique) -join ',')) -and ((Read-Mark $cg).state -eq 'ready') -and (@(Get-ChildItem -LiteralPath $cg.ArcDir -Force -ErrorAction SilentlyContinue).Count -eq 0))
  $cgd = New-Case 'get_drop'
  & $setPiece $cgd
  $r = Invoke-Download $cgd 'drop' 'drop'
  Check "no connection - FAILED cannot download, the .part stays as it was ($($r.Part) bytes), database\ not made (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED: cannot download mariadb-12.3.4-winx64.zip: 127.0.0.1 - *the part is kept). Nothing was unpacked.*') -and ($r.Part -eq 100000) -and (-not [IO.Directory]::Exists($cgd.DbDir)) -and (-not [IO.Directory]::Exists($cgd.Program)))
  $r = Invoke-Download $cgd 'drop' ''
  Check "  the next run goes on from it, FINISHED (asked from $($r.Asked -join ', '))" (($r.Code -eq 0) -and (($r.Asked -join ',') -eq '100000') -and ((Read-Mark $cgd).state -eq 'ready'))
  $cgm = New-Case 'mut_part_gone' 'p' @{ '32_local_db.ps1' = (Get-Mutant $StepSrc 'the .part thrown away before the download' @("  `$readyFile = Find-Archive", "  [IO.File]::Delete(`$ArchiveFile + '.part')`r`n  `$readyFile = Find-Archive")) }
  & $setPiece $cgm
  $r = Invoke-Download $cgm 'partgone' ''
  Check "mutant 'the .part thrown away before the download' caught: the file is asked from its beginning ($($r.Asked -join ', '))" (($r.Asked -join ',') -eq '0')
  $cgk = New-Case 'get_killed'
  $orphans = Stop-DownloadingStep $cgk 'killed'
  Check "the step is killed while it downloads - its curl ends with it (curl: $($orphans.Curls), left $($orphans.Alive); .part $(Get-PartBytes $cgk) bytes)" (($orphans.Curls -eq 1) -and ($orphans.Alive -eq 0) -and ((Get-PartBytes $cgk) -gt 1000))
  $r = Invoke-Download $cgk 'killed' ''
  Check "  the next run goes on from what it has brought, FINISHED (asked from $($r.Asked -join ', '))" (($r.Code -eq 0) -and ($r.Asked.Count -eq 1) -and ($r.Asked[0] -gt 1000))
  $cgo = New-Case 'mut_orphan' 'p' @{ '36_download_lib.ps1' = (Get-Mutant $GetSrc 'the job of a program does not die' @('(_eachDies && !Dies(job)) || ', '')) }
  $orphans = Stop-DownloadingStep $cgo 'orphan'
  Check "mutant 'the job of a program does not die' caught: the curl of the killed step goes on (left $($orphans.Alive))" (($orphans.Curls -eq 1) -and ($orphans.Alive -eq 1))
  # The disk: the archive, what comes out of it and the reserve of the library, one byte short.
  $diskText = Get-Mutant $GetSrc 'the disk is full (not a fix taken back)' @('return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace', 'return [long]($ArchiveBytes + $UnpackedBytes + $ReserveBytes - 1)')
  $cgf = New-Case 'get_disk' 'p' @{ '36_download_lib.ps1' = $diskText }
  $r = Invoke-Download $cgf 'disk' ''
  Check "one byte less on the disk than needed - FAILED before anything is asked (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED: not enough space on the disk *Nothing was downloaded.*') -and ($r.Asked.Count -eq 0))
  $cgn = New-Case 'get_no_lib'
  [IO.File]::Delete((Join-Path $cgn.Setup '36_download_lib.ps1'))
  $r = Invoke-Step32 $cgn
  Check "no 36_download_lib.ps1 next to the step - FAILED naming it (end '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 32 FAILED: setup\36_download_lib.ps1 was not found*Nothing was downloaded.*') -and (-not [IO.Directory]::Exists($cgn.Program)))

  "== Mutants of the step"
  $mutantCase = {
    param([string]$Name, [string]$Title, [string[]]$Pairs, [string]$FileName = '32_local_db.ps1', [string]$SrcFile = $StepSrc)
    $mutText = Get-Mutant $SrcFile $Title $Pairs
    $mc = New-Case $Name 'p' @{ $FileName = $mutText }
    $before = (Get-Captured).Count
    $mr = Invoke-Step32 $mc
    $secrets = @(Get-Captured | Select-Object -Skip $before)
    return @{ Case = $mc; Run = $mr; Secret = $(if ($secrets.Count -gt 0) { $secrets[0] } else { '' }); Calls = @(Get-Calls $mc.Proj) }
  }
  $m1 = & $mutantCase 'mut_service' 'mariadb-install-db with --service' @('@("--datadir=$($DbPaths.DataDir)", "--port=$portNumber")', '@("--datadir=$($DbPaths.DataDir)", "--port=$portNumber", ''--service=L2LocalDb'')')
  Check "mutant 'mariadb-install-db with --service' caught" (@($m1.Calls | Where-Object { ($_.Name -eq 'mariadb-install-db') -and ($_.Cmd -match '--service') }).Count -gt 0)
  $m2 = & $mutantCase 'mut_dataini' 'database\data\my.ini kept' @('    [IO.File]::Delete($dataIni)', '    $null = $dataIni')
  Check "mutant 'database\data\my.ini kept' caught" ([IO.File]::Exists((Join-Path $m2.Case.DataDir 'my.ini')))
  $m3 = & $mutantCase 'mut_bind' 'no bind-address' @('bind-address=127.0.0.1`r`n', '')
  Check "mutant 'no bind-address' caught" (-not (Read-Text $m3.Case.MyIni).Contains('bind-address=127.0.0.1'))
  $m4 = & $mutantCase 'mut_network' 'root closed with the network on' @('$pipeArgs = @(''--skip-networking'', ''--enable-named-pipe'', "--socket=$socketName")', '$pipeArgs = @(''--enable-named-pipe'', "--socket=$socketName")') '32_local_db_lib.ps1' $LibSrc
  Check "mutant 'root closed with the network on' caught" (@($m4.Calls | Where-Object { ($_.Name -eq 'mariadbd') -and ($_.Cmd -notmatch '--version') -and ($_.Cmd -notmatch '--skip-networking') }).Count -gt 0)
  $m5 = & $mutantCase 'mut_log' 'the root password into the log' @('    $rootSecret = New-L2LocalDbPassword', '    $rootSecret = New-L2LocalDbPassword; Log "debug $rootSecret"')
  Check "mutant 'the root password into the log' caught" ($m5.Secret -and (@(Find-Secret $m5.Case.Proj $m5.Secret).Count -gt 0))
  $m6 = & $mutantCase 'mut_test_db' 'the database test kept' @('$dropText" + "DROP DATABASE IF EXISTS test;`nFLUSH PRIVILEGES;`n"', '$dropText" + "FLUSH PRIVILEGES;`n"')
  Check "mutant 'the database test kept' caught" ([IO.Directory]::Exists((Join-Path $m6.Case.DataDir 'test')))
  # The client quotes the failed ALTER USER with the password ("near '...'"): it goes into the log of the step only as ***.
  Set-Ctl 'mariadb' 'failalter'
  $capBefore = (Get-Captured).Count
  $cmask = New-Case 'mask'
  $r = Invoke-Step32 $cmask
  $stepSecret = "$(@(Get-Captured | Select-Object -Skip $capBefore) | Select-Object -First 1)"
  $m7 = & $mutantCase 'mut_mask' 'the step does not mask the client error' @("'Closing root' @(`$rootSecret))", "'Closing root')")
  Set-Ctl 'mariadb' ''
  $stepSecretFiles = @(Find-Secret $TempRoot $stepSecret | Where-Object { $_ -ne (Join-Path $Fx 'captured.txt') })
  Check "step 32, the client error quotes ALTER USER: exit 1, FAILED, *** in the log, the password in no output, log or file, nothing left running (end '$($r.End)')" ($stepSecret -and ($r.Code -eq 1) -and $r.Log.Contains("near 'ALTER USER") -and $r.Log.Contains('***') -and (-not $r.Log.Contains($stepSecret)) -and (-not $r.Out.Contains($stepSecret)) -and ($stepSecretFiles.Count -eq 0) -and ((Get-OwnCount $cmask) -eq 0))
  Check "mutant 'the step does not mask the client error' caught: the password is in $(@(Find-Secret $m7.Case.Proj $m7.Secret).Count) file(s)" ($m7.Secret -and (@(Find-Secret $m7.Case.Proj $m7.Secret).Count -gt 0))
} catch {
  $script:Failed++
  "  FAIL  the harness stopped: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))"
} finally {
  Set-Ctl 'mariadb' ''; Set-Ctl 'mariadb-admin' ''; Set-Ctl 'mariadb-install-db' ''; Set-Ctl 'mariadbd' ''
  Stop-Everything
}

# ---- steps 02 / 05 / 18 / 02a / 29 at the mark (24.12, task P1b) ----
# 02, 05 and 18 are parsed (a real run needs a server folder and the database of the PC): their functions of the local branch run
# on fake states, the wiring is read from the tree - the strings and command names that lie in the then-block of if ($LocalDb)
# against the rest; the path without the mark is compared with its text from before (pinned here). 02a and 29 run as copies in a
# temporary folder with the mark: both refuse before anything. A copy of 29 with the fix taken back runs too - without
# 19_find_mariadb.ps1 next to it, it stops at that check; a copy of 02a with the fix taken back is never run (it would go to the
# MariaDB service of this PC) - it is only parsed.
# The tree of a text.
function Get-P1bTree {
  param([string]$Text)
  return [System.Management.Automation.Language.Parser]::ParseInput($Text, [ref]$null, [ref]$null)
}
# Is the node inside the then-block of "if (<condition>) { ... }" (not its elseif / else), at any depth?
function Test-P1bUnder {
  param($AstNode, [string]$Condition = '$LocalDb')
  $up = $AstNode
  while ($up -and $up.Parent) {
    $par = $up.Parent
    if ($par -is [System.Management.Automation.Language.IfStatementAst]) {
      foreach ($clause in $par.Clauses) {
        if ([object]::ReferenceEquals($clause.Item2, $up) -and ($clause.Item1.Extent.Text -eq $Condition)) { return $true }
      }
    }
    $up = $par
  }
  return $false
}
# The strings and command names of a text that contain $Needle (comments are not in the tree): @{ Local; Other } - how many lie in
# the then-block of if (<condition>) and how many elsewhere.
function Get-P1bWhere {
  param([string]$Text, [string]$Needle, [string]$Condition = '$LocalDb')
  $tree = Get-P1bTree $Text
  $hits = @($tree.FindAll({ param($node) (($node -is [System.Management.Automation.Language.StringConstantExpressionAst]) -or ($node -is [System.Management.Automation.Language.ExpandableStringExpressionAst])) -and "$($node.Value)".Contains($Needle) }, $true))
  $inside = @($hits | Where-Object { Test-P1bUnder $_ $Condition }).Count
  return @{ Local = $inside; Other = ($hits.Count - $inside) }
}
# The nodes of one AST type of a tree.
function Get-P1bNodes {
  param($ParsedTree, [type]$AstType)
  return @($ParsedTree.FindAll({ param($node) $node -is $AstType }, $true))
}
# The first offset of a command in a tree (-1 - none).
function Get-P1bCallAt {
  param($ParsedTree, [string]$CallName)
  $offsets = @(Get-P1bNodes $ParsedTree ([System.Management.Automation.Language.CommandAst]) | Where-Object { $_.GetCommandName() -eq $CallName } | ForEach-Object { $_.Extent.StartOffset } | Sort-Object)
  if ($offsets.Count -eq 0) { return -1 }
  return $offsets[0]
}
# The rule of names of UpdateWizardTest (Get-NameClashes there): files dot-sourced together share the script scope - a script-scope name
# ($x outside any function, or $script:x) has one spelling in all of them and in their functions; inside one function, one spelling.
function Get-P1bScopeClashes {
  param([string[]]$Files)
  $automatic = @('_', 'args', 'this', 'null', 'true', 'false', 'matches', 'lastexitcode', 'psscriptroot', 'myinvocation', 'erroractionpreference', 'input', 'psboundparameters', 'host', 'pid', 'home', 'error', 'foreach', 'switch', 'sender', 'eventargs', 'pscmdlet')
  $seen = New-Object 'System.Collections.Generic.List[object]'
  foreach ($file in $Files) {
    $tree = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $userPath = $var.VariablePath.UserPath
      $varName = $userPath -replace '^(script|global|local|private|using):', ''
      if (($varName -match ':') -or ($automatic -contains $varName.ToLowerInvariant())) { continue }
      $owner = $var.Parent
      while ($owner -and (-not ($owner -is [System.Management.Automation.Language.FunctionDefinitionAst]))) { $owner = $owner.Parent }
      $seen.Add([pscustomobject]@{ Name = $varName; Script = (($userPath -match '^script:') -or (-not $owner)); Owner = $owner; Where = "$(Split-Path -Leaf $file):$($var.Extent.StartLineNumber)" })
    }
  }
  $clashes = @()
  foreach ($entry in @($seen | Where-Object { $_.Script })) {
    $other = @($seen | Where-Object { ($_.Name -ieq $entry.Name) -and ($_.Name -cne $entry.Name) } | Select-Object -First 1)
    if ($other.Count -gt 0) { $clashes += "`$$($entry.Name) ($($entry.Where)) ~ `$$($other[0].Name) ($($other[0].Where))" }
  }
  foreach ($fnGroup in @($seen | Where-Object { $_.Owner } | Group-Object { "$($_.Owner.Extent.File)|$($_.Owner.Extent.StartOffset)" })) {
    $spelled = @{}
    foreach ($entry in $fnGroup.Group) {
      $low = $entry.Name.ToLowerInvariant()
      if (-not $spelled.ContainsKey($low)) { $spelled[$low] = $entry.Name }
      elseif ($spelled[$low] -cne $entry.Name) { $clashes += "in $($entry.Owner.Name): `$$($spelled[$low]) ~ `$$($entry.Name) ($($entry.Where))" }
    }
  }
  return @($clashes | Sort-Object -Unique)
}
"== Steps 02 / 05 / 18 / 02a / 29 at the mark of the local database (24.12; 02 / 05 / 18 parsed, 02a / 29 - real runs of copies)"
$p1bWatch = [Diagnostics.Stopwatch]::StartNew()
$P1b = Join-Path $TempRoot 'p1b'
$src02 = Join-Path $Root 'setup\02_database.ps1'
$src05 = Join-Path $Root 'setup\05_admin.ps1'
$src18 = Join-Path $Root 'setup\18_db_port.ps1'
$src02a = Join-Path $Root 'setup\02a_reset_root.ps1'
$src29 = Join-Path $Root 'setup\29_mariadb.ps1'
$src19 = Join-Path $Root 'setup\19_find_mariadb.ps1'
# The path without the mark, as it was before 24.12: the client command of step 02, the SQL of its step 5, the client command of 05.
$pinCmd02 = '$out = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --port=$DbPort --default-character-set=utf8mb4 $db < `"$sqlFile`" 2>&1"'
$pinQ05 = '$o = cmd /c "`"$Mysql`" --defaults-extra-file=`"$cnf`" --protocol=TCP --host=$dbHost --port=$dbPort --default-character-set=utf8mb4 -N -B $db < `"$f`" 2>&1"'
$pinSql02 = @'
CREATE DATABASE IF NOT EXISTS $DbName CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS '$DbUser'@'localhost' IDENTIFIED BY '$botPass';
CREATE USER IF NOT EXISTS '$DbUser'@'127.0.0.1' IDENTIFIED BY '$botPass';
ALTER USER '$DbUser'@'localhost' IDENTIFIED BY '$botPass';
ALTER USER '$DbUser'@'127.0.0.1' IDENTIFIED BY '$botPass';
GRANT ALL PRIVILEGES ON $DbName.* TO '$DbUser'@'localhost';
GRANT ALL PRIVILEGES ON $DbName.* TO '$DbUser'@'127.0.0.1';
FLUSH PRIVILEGES;
'@
# One check per fact of a text; a mutant - the copy must break the named facts.
$factCheck = {
  param([string]$StepTitle, [scriptblock]$Facts, [string]$Text)
  $got = & $Facts $Text
  foreach ($factName in @($got.Keys)) { Check "$StepTitle - $factName" ([bool]$got[$factName]) }
}
$mutantFacts = {
  param([string]$StepTitle, [scriptblock]$Facts, [string]$SrcFile, [string]$Title, [string[]]$Pairs, [string[]]$Broken)
  $mutText = Get-Mutant $SrcFile $Title $Pairs
  $got = & $Facts $mutText
  $missed = @($Broken | Where-Object { (-not $got.Contains($_)) -or [bool]$got[$_] })
  Check "$StepTitle, mutant '$Title' caught by: $($Broken -join ' | ')" ($missed.Count -eq 0)
}
# The then-blocks of if ($LocalDb) of a tree.
$localIfs = {
  param($ParsedTree)
  return @(Get-P1bNodes $ParsedTree ([System.Management.Automation.Language.IfStatementAst]) | Where-Object { $_.Clauses[0].Item1.Extent.Text -eq '$LocalDb' })
}
$facts02 = {
  param([string]$Text)
  $tree = Get-P1bTree $Text
  $ifs = @(& $localIfs $tree)
  $sqlFn = @(Get-P1bNodes $tree ([System.Management.Automation.Language.FunctionDefinitionAst]) | Where-Object { $_.Name -eq 'Invoke-Sql' })
  $sqlIf = @($ifs | Where-Object { ($sqlFn.Count -eq 1) -and ($_.Extent.StartOffset -gt $sqlFn[0].Extent.StartOffset) -and ($_.Extent.EndOffset -lt $sqlFn[0].Extent.EndOffset) })
  $sqlSet = @(Get-P1bNodes $tree ([System.Management.Automation.Language.AssignmentStatementAst]) | Where-Object { $_.Left.Extent.Text -eq '$setupSql' })
  $sqlFirst = @($sqlSet | Where-Object { ($_.Operator -eq 'Equals') -and $_.Right.Extent.Text.StartsWith('@"') })
  $sqlAdd = @($sqlSet | Where-Object { $_.Operator -eq 'PlusEquals' })
  $sqlWrite = @(Get-P1bNodes $tree ([System.Management.Automation.Language.PipelineAst]) | Where-Object { $_.Extent.Text.StartsWith('$setupSql | Set-Content') })
  $sqlOrder = ($sqlFirst.Count -eq 1) -and ($sqlAdd.Count -eq 1) -and ($sqlWrite.Count -eq 1) -and ($sqlFirst[0].Extent.EndOffset -lt $sqlAdd[0].Extent.StartOffset) -and ($sqlAdd[0].Extent.EndOffset -lt $sqlWrite[0].Extent.StartOffset)
  $hereSql = if ($sqlFirst.Count -eq 1) { "$($sqlFirst[0].Right.Expression.Value)" } else { '' }
  $pickIf = @($ifs | Where-Object { $_.Clauses[0].Item2.Extent.Text.Contains('Get-L2LocalPick') })
  $pickStmts = if ($pickIf.Count -eq 1) { @($pickIf[0].Clauses[0].Item2.Statements) } else { @() }
  $tempAt = Get-P1bCallAt $tree 'Get-L2TempDir'
  # 24.12 (the review of P1b): the early block (the mark, its refusal, the lock, the servers) before step 1; step 2 uses the pick.
  $unpackAt = Get-P1bCallAt $tree 'Expand-Archive'
  $earlyIf = @($pickIf | Where-Object { (@($_.Clauses).Count -eq 1) -and ($null -eq $_.ElseClause) })
  $earlyStmts = if ($earlyIf.Count -eq 1) { @($earlyIf[0].Clauses[0].Item2.Statements) } else { @() }
  $busyAt = Get-P1bCallAt $tree 'Get-L2LocalDbServerRefusal'
  $lockAt = Get-P1bCallAt $tree 'Open-L2LocalDbLock'
  $useIf = @($ifs | Where-Object { $_.Clauses[0].Item2.Extent.Text.Contains('$Mysql = $localPick.Client') })
  $pickCalls = @(Get-P1bNodes $tree ([System.Management.Automation.Language.CommandAst]) | Where-Object { $_.GetCommandName() -eq 'Get-L2LocalPick' }).Count
  $dbCalls = @('Find-L2LocalDbProcess', 'Stop-L2LocalDb', 'New-L2LocalDbRoot', 'Start-L2LocalDb' | ForEach-Object { Get-P1bCallAt $tree $_ } | Where-Object { $_ -ge 0 })
  $topTry = @($tree.EndBlock.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.TryStatementAst]) -and $_.Finally })
  $finStmts = if ($topTry.Count -ge 1) { @($topTry[-1].Finally.Statements) } else { @() }
  $tmpIdx = -1; $upIdx = -1; $dirIdx = -1; $freeIdx = -1
  for ($finNo = 0; $finNo -lt $finStmts.Count; $finNo++) {
    $finText = $finStmts[$finNo].Extent.Text
    if ($finText.StartsWith('foreach ($f in $tmpFiles)')) { $tmpIdx = $finNo }
    elseif ($finText.StartsWith('if ($LocalUp)')) { $upIdx = $finNo }
    elseif ($finText.StartsWith('if ($TmpDir')) { $dirIdx = $finNo }
    elseif ($finText -eq 'if ($LocalLock) { $LocalLock.Dispose() }') { $freeIdx = $finNo }
  }
  $rootIf = @($ifs | Where-Object { $_.Clauses[0].Item2.Extent.Text.Contains('New-L2LocalDbRoot') })
  $plainGone = $false
  if ($rootIf.Count -eq 1) {
    $rootStmts = @($rootIf[0].Clauses[0].Item2.Statements)
    for ($stmtNo = 0; $stmtNo -lt $rootStmts.Count; $stmtNo++) {
      if ($rootStmts[$stmtNo].Extent.Text -match '^\$rootCnf = New-Cnf ''root'' \$plain$') {
        $nextPlain = @($rootStmts | Select-Object -Skip ($stmtNo + 1) | Where-Object { $_.Extent.Text.Contains('$plain') } | Select-Object -First 1)
        $plainGone = ($nextPlain.Count -eq 1) -and ($nextPlain[0].Extent.Text -eq '$plain = $null')
      }
    }
  }
  $wHost = Get-P1bWhere $Text '--host=127.0.0.1'
  $wShut = Get-P1bWhere $Text 'GRANT SHUTDOWN'
  $wAsk = Get-P1bWhere $Text 'Read-Host'
  $wMaria = Get-P1bWhere $Text 'Get-L2MariaDb'
  $wRoot = Get-P1bWhere $Text 'New-L2LocalDbRoot'
  $wStopDb = Get-P1bWhere $Text 'Stop-L2LocalDb'
  $wStopUp = Get-P1bWhere $Text 'Stop-L2LocalDb' '$LocalUp'
  return [ordered]@{
    '--host=127.0.0.1 only in the local branch' = ($wHost.Local -ge 1) -and ($wHost.Other -eq 0)
    'the client command without the mark is as before (Invoke-Sql, else)' = ($sqlIf.Count -eq 1) -and ($null -ne $sqlIf[0].ElseClause) -and (@($sqlIf[0].ElseClause.Statements).Count -eq 1) -and ($sqlIf[0].ElseClause.Statements[0].Extent.Text -eq $pinCmd02)
    'the SQL of step 5 (the here-string) is as before' = (($hereSql -replace '\r', '').Trim() -eq ($pinSql02 -replace '\r', '').Trim())
    'GRANT SHUTDOWN only in the local branch, added after the SQL of before and before it is written' = ($wShut.Local -ge 1) -and ($wShut.Other -eq 0) -and $sqlOrder
    'D: the mark, its refusal, the lock and the look at the servers come before step 1 (Expand-Archive) and the temporary folder' = ($earlyStmts.Count -ge 6) -and ($earlyStmts[0].Extent.Text -eq '$localPick = Get-L2LocalPick $LocalDb $MariaDbDir $Root ''02_database.bat''') -and ($earlyStmts[1].Extent.Text -eq 'if ($localPick.Refusal) { throw $localPick.Refusal }') -and ($earlyStmts[2].Extent.Text -eq '$localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 02 PID $PID"') -and ($earlyStmts[3].Extent.Text -eq 'if (-not $localLockTry.Lock) { throw "$($localLockTry.Why), then run this step again. Nothing was changed." }') -and ($earlyStmts[4].Extent.Text -eq '$LocalLock = $localLockTry.Lock') -and ($busyAt -gt $earlyStmts[4].Extent.EndOffset) -and ($busyAt -lt $earlyIf[0].Extent.EndOffset) -and ($unpackAt -gt $earlyIf[0].Extent.EndOffset) -and ($tempAt -gt $earlyIf[0].Extent.EndOffset)
    'the client and the port of the mark used in step 2 (after step 1); -MariaDbDir and the list as before' = ($useIf.Count -eq 1) -and (@($useIf[0].Clauses).Count -eq 2) -and ($useIf[0].Clauses[1].Item1.Extent.Text -eq '$MariaDbDir') -and ($null -ne $useIf[0].ElseClause) -and ($unpackAt -ge 0) -and ($useIf[0].Extent.StartOffset -gt $unpackAt) -and ($pickCalls -eq 1)
    'A: the lock taken before the local database is looked at, stopped or started; freed last in the finally, after the stop' = ($lockAt -ge 0) -and ($earlyIf.Count -eq 1) -and ($lockAt -gt $earlyIf[0].Extent.StartOffset) -and ($lockAt -lt $earlyIf[0].Extent.EndOffset) -and ($dbCalls.Count -ge 3) -and (@($dbCalls | Where-Object { $_ -lt $lockAt }).Count -eq 0) -and ($upIdx -ge 0) -and ($freeIdx -gt $upIdx) -and ($freeIdx -eq ($finStmts.Count - 1))
    'B: the temporary files (the root login among them) removed before the local database is stopped, the folder after' = ($tmpIdx -ge 0) -and ($upIdx -gt $tmpIdx) -and ($dirIdx -gt $upIdx)
    'no password question and no step 19 in the local branch' = ($wAsk.Local -eq 0) -and ($wAsk.Other -ge 1) -and ($wMaria.Local -eq 0) -and ($wMaria.Other -ge 1)
    'New-L2LocalDbRoot only in the local branch' = ($wRoot.Local -ge 1) -and ($wRoot.Other -eq 0)
    'the root password is forgotten right after its file (New-Cnf, then $plain = $null)' = $plainGone
    'Stop-L2LocalDb only in the local branch or under if ($LocalUp)' = ($wStopUp.Local -ge 1) -and (($wStopDb.Local + $wStopUp.Local) -eq ($wStopDb.Local + $wStopDb.Other))
  }
}
$facts05 = {
  param([string]$Text)
  $tree = Get-P1bTree $Text
  $ifs = @(& $localIfs $tree)
  $pickIf = @($ifs | Where-Object { $_.Clauses[0].Item2.Extent.Text.Contains('Get-L2LocalPick') })
  $pickStmts = if ($pickIf.Count -eq 1) { @($pickIf[0].Clauses[0].Item2.Statements) } else { @() }
  $tempAt = Get-P1bCallAt $tree 'Get-L2TempDir'
  $upSet = @(Get-P1bNodes $tree ([System.Management.Automation.Language.AssignmentStatementAst]) | Where-Object { ($_.Left.Extent.Text -eq '$LocalUp') -and ($_.Right.Extent.Text -ne '$false') })
  $upIf = @(Get-P1bNodes $tree ([System.Management.Automation.Language.IfStatementAst]) | Where-Object { ($_.Clauses[0].Item1.Extent.Text -eq '$LocalUp') -and $_.Clauses[0].Item2.Extent.Text.Contains('Stop-L2LocalDb') })
  $upText = if ($upIf.Count -eq 1) { $upIf[0].Clauses[0].Item2.Extent.Text } else { '' }
  $qSame = @(Get-P1bNodes $tree ([System.Management.Automation.Language.AssignmentStatementAst]) | Where-Object { $_.Extent.Text -eq $pinQ05 }).Count
  $wLoop = Get-P1bWhere $Text '127.0.0.1'
  $wStart = Get-P1bWhere $Text 'Start-L2LocalDb'
  $wStopUp = Get-P1bWhere $Text 'Stop-L2LocalDb' '$LocalUp'
  $wAsk = Get-P1bWhere $Text 'Read-Host'
  $wMaria = Get-P1bWhere $Text 'Get-L2MariaDb'
  # 24.12 (the review of P1b): $LocalUp before the start when no own database runs; the lock before the look and the start, freed last.
  $upFind = @($upSet | Where-Object { $_.Right.Extent.Text -eq '(@(Find-L2LocalDbProcess $Root).Count -eq 0)' })
  $upTrue = @($upSet | Where-Object { $_.Right.Extent.Text -eq '$true' })
  $startAt = Get-P1bCallAt $tree 'Start-L2LocalDb'
  $lockAt = Get-P1bCallAt $tree 'Open-L2LocalDbLock'
  $lockNo = -1
  for ($stmtNo = 0; $stmtNo -lt $pickStmts.Count; $stmtNo++) { if ($pickStmts[$stmtNo].Extent.Text -eq '$localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 05 PID $PID"') { $lockNo = $stmtNo } }
  $lockThen = ($lockNo -ge 0) -and ($pickStmts.Count -gt ($lockNo + 2)) -and ($pickStmts[$lockNo + 1].Extent.Text -eq 'if (-not $localLockTry.Lock) { throw "$($localLockTry.Why), then run this step again. Nothing was changed." }') -and ($pickStmts[$lockNo + 2].Extent.Text -eq '$LocalLock = $localLockTry.Lock')
  $dbCalls = @('Find-L2LocalDbProcess', 'Start-L2LocalDb', 'Stop-L2LocalDb' | ForEach-Object { Get-P1bCallAt $tree $_ } | Where-Object { $_ -ge 0 })
  $topTry = @($tree.EndBlock.Statements | Where-Object { ($_ -is [System.Management.Automation.Language.TryStatementAst]) -and $_.Finally })
  $finStmts = if ($topTry.Count -ge 1) { @($topTry[-1].Finally.Statements) } else { @() }
  $upIdx = -1; $freeIdx = -1
  for ($finNo = 0; $finNo -lt $finStmts.Count; $finNo++) {
    $finText = $finStmts[$finNo].Extent.Text
    if ($finText.StartsWith('if ($LocalUp)')) { $upIdx = $finNo }
    elseif ($finText -eq 'if ($LocalLock) { $LocalLock.Dispose() }') { $freeIdx = $finNo }
  }
  return [ordered]@{
    'the client command is as before (--host=$dbHost)' = ($qSame -eq 1)
    '127.0.0.1 only in the local branch' = ($wLoop.Local -ge 1) -and ($wLoop.Other -eq 0)
    'a mark not ready is a refusal before the temporary folder; -MariaDbDir and the list as before' = ($pickStmts.Count -ge 2) -and ($pickStmts[0].Extent.Text -eq '$localPick = Get-L2LocalPick $LocalDb $MariaDbDir $Root ''05_admin.bat''') -and ($pickStmts[1].Extent.Text -eq 'if ($localPick.Refusal) { throw $localPick.Refusal }') -and (@($pickIf[0].Clauses).Count -eq 2) -and ($pickIf[0].Clauses[1].Item1.Extent.Text -eq '$MariaDbDir') -and ($null -ne $pickIf[0].ElseClause) -and ($tempAt -gt $pickIf[0].Extent.EndOffset)
    'Start-L2LocalDb only in the local branch' = ($wStart.Local -ge 1) -and ($wStart.Other -eq 0)
    'G: $LocalUp set before the start when no own database runs (a start that fails is stopped too) and after a start that was not "already"' = ($upSet.Count -eq 2) -and ($upFind.Count -eq 1) -and (Test-P1bUnder $upFind[0]) -and ($startAt -gt $upFind[0].Extent.EndOffset) -and ($upTrue.Count -eq 1) -and (Test-P1bUnder $upTrue[0] '-not $localStart.Already') -and ($upTrue[0].Extent.StartOffset -gt $startAt)
    'A: the lock taken in the local branch before the database is looked at or started; freed last in the finally, after the stop' = $lockThen -and ($lockAt -ge 0) -and ($dbCalls.Count -eq 3) -and (@($dbCalls | Where-Object { $_ -lt $lockAt }).Count -eq 0) -and ($upIdx -ge 0) -and ($freeIdx -gt $upIdx) -and ($freeIdx -eq ($finStmts.Count - 1))
    'stopped at the end only if this step started it and no server of the folder runs' = ($wStopUp.Local -ge 1) -and ($wStopUp.Other -eq 0) -and ($upText.IndexOf('Get-L2LocalDbServerRefusal') -ge 0) -and ($upText.IndexOf('Get-L2LocalDbServerRefusal') -lt $upText.IndexOf('Stop-L2LocalDb'))
    'no question and no step 19 in the local branch' = ($wAsk.Local -eq 0) -and ($wAsk.Other -ge 1) -and ($wMaria.Local -eq 0) -and ($wMaria.Other -ge 1)
  }
}
$facts18 = {
  param([string]$Text)
  $tree = Get-P1bTree $Text
  $ifs = @(& $localIfs $tree)
  $portIf = @($ifs | Where-Object { $_.Clauses[0].Item2.Extent.Text.Contains('Get-L2LocalPort') })
  $portStmts = if ($portIf.Count -eq 1) { @($portIf[0].Clauses[0].Item2.Statements) } else { @() }
  $undoIf = @(Get-P1bNodes $tree ([System.Management.Automation.Language.IfStatementAst]) | Where-Object { $_.Clauses[0].Item1.Extent.Text -eq '$Undo' })
  $wTcp = Get-P1bWhere $Text 'Net.Sockets.TcpClient'
  return [ordered]@{
    'the probe of the port (TcpClient) only without the mark' = ($wTcp.Local -eq 0) -and ($wTcp.Other -ge 1)
    'the port of database\my.ini: -Port only when given, the refusal, then $Port' = ($portStmts.Count -ge 3) -and ($portStmts[0].Extent.Text -eq '$localPort = Get-L2LocalPort $LocalDb $(if ($PSBoundParameters.ContainsKey(''Port'')) { $Port } else { 0 })') -and ($portStmts[1].Extent.Text -eq 'if ($localPort.Refusal) { throw $localPort.Refusal }') -and ($portStmts[2].Extent.Text -eq '$Port = $localPort.Port') -and ($null -ne $portIf[0].ElseClause)
    'the undo comes before any if ($LocalDb) (unchanged)' = ($undoIf.Count -eq 1) -and ($ifs.Count -ge 1) -and (@($ifs | Where-Object { $_.Extent.StartOffset -lt $undoIf[0].Extent.EndOffset }).Count -eq 0)
  }
}
$facts02a = {
  param([string]$Text)
  $tree = Get-P1bTree $Text
  $topTry = @($tree.EndBlock.Statements | Where-Object { $_ -is [System.Management.Automation.Language.TryStatementAst] })
  $firstStmt = if ($topTry.Count -ge 1) { $topTry[0].Body.Statements[0] } else { $null }
  $markFirst = ($firstStmt -is [System.Management.Automation.Language.IfStatementAst]) -and $firstStmt.Clauses[0].Item1.Extent.Text.Contains('database\local_db.json') -and ($firstStmt.Clauses[0].Item2.Statements[0] -is [System.Management.Automation.Language.ThrowStatementAst])
  $later = @('Get-L2TempDir', 'Get-L2MariaDb', 'Stop-Service' | ForEach-Object { Get-P1bCallAt $tree $_ })
  return [ordered]@{
    'the mark is the first statement of the try - a refusal before the temporary folder, step 19 and the service' = $markFirst -and (@($later | Where-Object { $_ -le $firstStmt.Extent.EndOffset }).Count -eq 0)
  }
}
# 24.12 (the review of P1b): 32_local_db_run.ps1 starts and stops the database only under the lock of the local database (-Start, -Stop:
# taken, refused when held, freed by the finally of the try around the call; the keeper: the stop only after it took the lock).
$factsRun = {
  param([string]$Text)
  $tree = Get-P1bTree $Text
  $keepFn = @(Get-P1bNodes $tree ([System.Management.Automation.Language.FunctionDefinitionAst]) | Where-Object { $_.Name -eq 'Invoke-L2LocalDbKeep' })
  $inKeep = { param($AstNode) ($keepFn.Count -eq 1) -and ($AstNode.Extent.StartOffset -gt $keepFn[0].Extent.StartOffset) -and ($AstNode.Extent.EndOffset -lt $keepFn[0].Extent.EndOffset) }
  # The nearest try around a node (in its body) whose finally frees the lock - $null: none.
  $guarded = {
    param($AstNode, [string]$FreeText)
    $tryNode = $AstNode.Parent
    while ($tryNode -and (-not ($tryNode -is [System.Management.Automation.Language.TryStatementAst]))) { $tryNode = $tryNode.Parent }
    if ((-not $tryNode) -or (-not $tryNode.Finally) -or (-not $tryNode.Finally.Extent.Text.Contains($FreeText))) { return $null }
    if (($AstNode.Extent.StartOffset -lt $tryNode.Body.Extent.StartOffset) -or ($AstNode.Extent.EndOffset -gt $tryNode.Body.Extent.EndOffset)) { return $null }
    return $tryNode
  }
  # -Start / -Stop: the try around the call frees $runLockTry.Lock; right before it - the refusal, before that - the lock with its token.
  $runGuard = {
    param($AstNode, [string]$Token)
    $guardTry = & $guarded $AstNode '$runLockTry.Lock.Dispose()'
    if (-not $guardTry) { return $false }
    $siblings = @($guardTry.Parent.Statements)
    $guardAt = [array]::IndexOf($siblings, $guardTry)
    return ($guardAt -ge 2) -and $siblings[$guardAt - 1].Extent.Text.StartsWith('if (-not $runLockTry.Lock) { throw ') -and ($siblings[$guardAt - 2].Extent.Text -eq "`$runLockTry = Open-L2LocalDbLock `$LockFile ""$Token PID `$PID""")
  }
  $calls = @(Get-P1bNodes $tree ([System.Management.Automation.Language.CommandAst]))
  $startCalls = @($calls | Where-Object { $_.GetCommandName() -eq 'Start-L2LocalDb' })
  $stopRun = @($calls | Where-Object { ($_.GetCommandName() -eq 'Stop-L2LocalDb') -and (-not (& $inKeep $_)) })
  $stopKeep = @($calls | Where-Object { ($_.GetCommandName() -eq 'Stop-L2LocalDb') -and (& $inKeep $_) })
  $keepOpen = @($calls | Where-Object { ($_.GetCommandName() -eq 'Open-L2LocalDbLock') -and (& $inKeep $_) })
  $keepBreak = @(Get-P1bNodes $tree ([System.Management.Automation.Language.IfStatementAst]) | Where-Object { ($_.Extent.Text -eq 'if ($keepDbLock.Lock) { break }') -and (& $inKeep $_) })
  return [ordered]@{
    'A: -Start starts the database only under the lock (taken, refused when held, freed by the finally)' = ($startCalls.Count -eq 1) -and (& $runGuard $startCalls[0] 'start_server.bat (32_local_db_run.ps1 -Start)')
    'A: -Stop stops the database only under the lock' = ($stopRun.Count -eq 1) -and (& $runGuard $stopRun[0] 'setup\32_local_db_stop.bat (32_local_db_run.ps1 -Stop)')
    'A: the keeper stops the database only after it took the lock (freed by its finally)' = ($stopKeep.Count -eq 1) -and ($keepOpen.Count -eq 1) -and ($keepBreak.Count -eq 1) -and ($keepOpen[0].Extent.StartOffset -lt $keepBreak[0].Extent.StartOffset) -and ($keepBreak[0].Extent.EndOffset -lt $stopKeep[0].Extent.StartOffset) -and ($null -ne (& $guarded $stopKeep[0] '$keepDbLock.Lock.Dispose()'))
  }
}
try {
  # The functions of the local branch on fake states.
  $pickRoot = Join-Path $P1b 'pick_ok'
  $pickBare = Join-Path $P1b 'pick_bare'
  Write-Text (Join-Path $pickRoot 'tools\mariadb\bin\mariadb.exe') 'x'
  [void][IO.Directory]::CreateDirectory($pickBare)
  $pickRun = {
    param([string]$FnText)
    . ([scriptblock]::Create($FnText))
    $bad = @()
    $lpReady = @{ State = 'ready'; Version = '12.3.4'; Port = 47431; Why = '' }
    $lp1 = Get-L2LocalPick @{ State = 'creating'; Version = ''; Port = 0; Why = '' } '' $pickRoot '02_database.bat'
    if (-not ($lp1.Refusal.Contains('is not finished') -and $lp1.Refusal.Contains('32_local_db.bat') -and $lp1.Refusal.Contains('02_database.bat') -and (-not $lp1.Client))) { $bad += 'creating' }
    $lp2 = Get-L2LocalPick @{ State = 'creating'; Version = ''; Port = 0; Why = '' } 'C:\MariaDB' $pickRoot '05_admin.bat'
    if (-not $lp2.Refusal.Contains('is not finished')) { $bad += 'creating with -MariaDbDir' }
    $lp3 = Get-L2LocalPick @{ State = ''; Version = ''; Port = 0; Why = 'the file is not JSON' } '' $pickRoot '02_database.bat'
    if (-not ($lp3.Refusal.Contains('the file is not JSON') -and (-not $lp3.Client))) { $bad += 'unreadable' }
    $lp4 = Get-L2LocalPick $lpReady 'C:\MariaDB' $pickRoot '02_database.bat'
    if (-not ($lp4.Refusal.Contains('-MariaDbDir') -and (-not $lp4.Client))) { $bad += 'ready with -MariaDbDir' }
    $lp5 = Get-L2LocalPick $lpReady '' $pickBare '02_database.bat'
    if (-not ($lp5.Refusal.Contains('tools\mariadb\bin\mariadb.exe') -and (-not $lp5.Client))) { $bad += 'no client' }
    $lp6 = Get-L2LocalPick @{ State = 'ready'; Version = '12.3.4'; Port = 0; Why = '' } '' $pickRoot '02_database.bat'
    if (-not ($lp6.Refusal.Contains('port = N') -and (-not $lp6.Client))) { $bad += 'no port' }
    $lp7 = Get-L2LocalPick $lpReady '' $pickRoot '05_admin.bat'
    if (-not ((-not $lp7.Refusal) -and ($lp7.Client -eq (Join-Path $pickRoot 'tools\mariadb\bin\mariadb.exe')) -and ($lp7.Port -eq 47431))) { $bad += 'ready' }
    return ($bad -join ', ')
  }
  $text02 = Read-Crlf $src02
  $text05 = Read-Crlf $src05
  $text18 = Read-Crlf $src18
  $fnPick02 = @(Get-P1bNodes (Get-P1bTree $text02) ([System.Management.Automation.Language.FunctionDefinitionAst]) | Where-Object { $_.Name -eq 'Get-L2LocalPick' })
  $fnPick05 = @(Get-P1bNodes (Get-P1bTree $text05) ([System.Management.Automation.Language.FunctionDefinitionAst]) | Where-Object { $_.Name -eq 'Get-L2LocalPick' })
  Check 'Get-L2LocalPick: one in 02, one in 05, the same text' (($fnPick02.Count -eq 1) -and ($fnPick05.Count -eq 1) -and ($fnPick02[0].Extent.Text -eq $fnPick05[0].Extent.Text))
  $pickText = $fnPick02[0].Extent.Text
  $pickBad = & $pickRun $pickText
  Check "Get-L2LocalPick on fake states: creating / unreadable / -MariaDbDir / no client / no port - a refusal; ready - the client of the folder and its port$(if ($pickBad) { ' - wrong: ' + $pickBad })" (-not $pickBad)
  foreach ($pickSpoil in @(
      @('the creating state not refused as such', '  if ($LocalState.State -eq ''creating'') {', 'creating'),
      @('-MariaDbDir taken with the mark', '  if ($GivenDir) {', 'ready with -MariaDbDir'),
      @('the client of the folder not checked', '  if (-not [IO.File]::Exists($localClient)) {', 'no client'),
      @('the port not checked', '  if ($LocalState.Port -le 0) {', 'no port'))) {
    $spoilText = $pickText.Replace($pickSpoil[1], '  if ($false) {')
    $spoilBad = & $pickRun $spoilText
    Check "Get-L2LocalPick, mutant '$($pickSpoil[0])' caught by the case '$($pickSpoil[2])' (wrong: $spoilBad)" (($spoilText -ne $pickText) -and (", $spoilBad, ".Contains(", $($pickSpoil[2]), ")))
  }
  $portRun = {
    param([string]$FnText)
    . ([scriptblock]::Create($FnText))
    $bad = @()
    $lpReady = @{ State = 'ready'; Version = '12.3.4'; Port = 47431; Why = '' }
    $lq1 = Get-L2LocalPort @{ State = 'creating'; Version = ''; Port = 0; Why = '' } 0
    if (-not ($lq1.Refusal.Contains('is not finished') -and ($lq1.Port -eq 0))) { $bad += 'creating' }
    $lq2 = Get-L2LocalPort @{ State = ''; Version = ''; Port = 0; Why = 'the file is not JSON' } 0
    if (-not $lq2.Refusal.Contains('the file is not JSON')) { $bad += 'unreadable' }
    $lq3 = Get-L2LocalPort @{ State = 'ready'; Version = '12.3.4'; Port = 0; Why = '' } 0
    if (-not $lq3.Refusal.Contains('port = N')) { $bad += 'no port' }
    $lq4 = Get-L2LocalPort $lpReady 3307
    if (-not ($lq4.Refusal.Contains('18_db_port.bat without a port') -and $lq4.Refusal.Contains('47431') -and ($lq4.Port -eq 0))) { $bad += 'another port' }
    $lq5 = Get-L2LocalPort $lpReady 47431
    if (-not ((-not $lq5.Refusal) -and ($lq5.Port -eq 47431))) { $bad += 'the same port' }
    $lq6 = Get-L2LocalPort $lpReady 0
    if (-not ((-not $lq6.Refusal) -and ($lq6.Port -eq 47431))) { $bad += 'no port given' }
    return ($bad -join ', ')
  }
  $fnPort18 = @(Get-P1bNodes (Get-P1bTree $text18) ([System.Management.Automation.Language.FunctionDefinitionAst]) | Where-Object { $_.Name -eq 'Get-L2LocalPort' })
  Check 'Get-L2LocalPort: one in 18' ($fnPort18.Count -eq 1)
  $portText = $fnPort18[0].Extent.Text
  $portBad = & $portRun $portText
  Check "Get-L2LocalPort on fake states: creating / unreadable / no port / another -Port - a refusal; the same or no -Port - the port of my.ini$(if ($portBad) { ' - wrong: ' + $portBad })" (-not $portBad)
  foreach ($portSpoil in @(
      @('another -Port taken', '  if (($Asked -gt 0) -and ($Asked -ne $LocalState.Port)) {', 'another port'),
      @('the creating state not refused as such', '  if ($LocalState.State -eq ''creating'') {', 'creating'))) {
    $spoilText = $portText.Replace($portSpoil[1], '  if ($false) {')
    $spoilBad = & $portRun $spoilText
    Check "Get-L2LocalPort, mutant '$($portSpoil[0])' caught by the case '$($portSpoil[2])' (wrong: $spoilBad)" (($spoilText -ne $portText) -and (", $spoilBad, ".Contains(", $($portSpoil[2]), ")))
  }

  # Names: the library dot-sourced into 02 / 05 / 18 brings no new clash (the rule of UpdateWizardTest: a script-scope name - one
  # spelling in all the files; inside one function - one spelling). Clashes the step had with step 19 before the library are not its.
  foreach ($nameGroup in @(@($src02, $src19), @($src05, $src19), @($src18))) {
    $withLib = @(Get-P1bScopeClashes (@($nameGroup) + @($LibSrc)))
    $withoutLib = @(Get-P1bScopeClashes @($nameGroup))
    $libClash = @($withLib | Where-Object { $withoutLib -notcontains $_ })
    Check "names of $((@($nameGroup) | ForEach-Object { Split-Path -Leaf $_ }) -join ' + ') + 32_local_db_lib.ps1: the library adds no name that differs from another only by case$(if ($libClash) { ': ' + ($libClash -join '; ') })" ($libClash.Count -eq 0)
  }
  $clashLib = Join-Path $P1b 'mlib\32_local_db_lib.ps1'
  Write-Text $clashLib ((Read-Crlf $LibSrc) + "`$localdb = `$null`r`n")
  Check "names, mutant 'a library with a script-scope `$localdb' caught with step 18" (@(@(Get-P1bScopeClashes @($src18, $clashLib)) | Where-Object { $_ -match '(?i)\$localdb ' }).Count -gt 0)

  # Step 02, parsed.
  & $factCheck 'step 02' $facts02 $text02
  & $mutantFacts 'step 02' $facts02 $src02 '--host=127.0.0.1 for the database of the system too' @('--protocol=TCP --port=$DbPort', '--protocol=TCP --host=127.0.0.1 --port=$DbPort') @('--host=127.0.0.1 only in the local branch', 'the client command without the mark is as before (Invoke-Sql, else)')
  & $mutantFacts 'step 02' $facts02 $src02 'GRANT SHUTDOWN in the SQL of before' @("FLUSH PRIVILEGES;`r`n`"@", "GRANT SHUTDOWN ON *.* TO '`$DbUser'@'localhost';`r`nFLUSH PRIVILEGES;`r`n`"@") @('the SQL of step 5 (the here-string) is as before', 'GRANT SHUTDOWN only in the local branch, added after the SQL of before and before it is written')
  & $mutantFacts 'step 02' $facts02 $src02 'GRANT SHUTDOWN for every database' @('if ($LocalDb) { $setupSql +=', 'if ($true) { $setupSql +=') @('GRANT SHUTDOWN only in the local branch, added after the SQL of before and before it is written')
  $early02 = 'D: the mark, its refusal, the lock and the look at the servers come before step 1 (Expand-Archive) and the temporary folder'
  $lock02 = 'A: the lock taken before the local database is looked at, stopped or started; freed last in the finally, after the stop'
  $refusal02 = '    if ($localPick.Refusal) { throw $localPick.Refusal }'
  $busy02 = @('    try { $localBusy = Get-L2LocalDbServerRefusal $Root }', '    catch { throw "$($_.Exception.Message) - nothing was changed. Run this step again." }', '    if ($localBusy) { throw "$localBusy - nothing was changed. Close the Login and Game server windows and run again." }') -join "`r`n"
  $tmpLine02 = '  foreach ($f in $tmpFiles) { Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue }'
  & $mutantFacts 'step 02' $facts02 $src02 'a mark not ready goes on' @("$refusal02`r`n    `$localLockTry", '    $localLockTry') @($early02)
  & $mutantFacts 'step 02' $facts02 $src02 'D: the refusal of the mark after step 1' @("$refusal02`r`n    `$localLockTry", '    $localLockTry', '    $Mysql = $localPick.Client', "$refusal02`r`n    `$Mysql = `$localPick.Client") @($early02)
  & $mutantFacts 'step 02' $facts02 $src02 'D: the servers looked at after step 1' @("`r`n$busy02", '', '    $Mysql = $localPick.Client', "$busy02`r`n    `$Mysql = `$localPick.Client") @($early02)
  & $mutantFacts 'step 02' $facts02 $src02 'A: no lock of the local database' @('    $localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 02 PID $PID"', '    $localLockTry = [pscustomobject]@{ Lock = $true; Why = '''' }') @($lock02)
  & $mutantFacts 'step 02' $facts02 $src02 'A: the lock freed before the database is stopped' @('  if ($LocalLock) { $LocalLock.Dispose() }', '', '  foreach ($f in $tmpFiles) {', "  if (`$LocalLock) { `$LocalLock.Dispose() }`r`n  foreach (`$f in `$tmpFiles) {") @($lock02)
  & $mutantFacts 'step 02' $facts02 $src02 'B: the temporary files removed after the database is stopped' @("$tmpLine02`r`n", '', '  # 05.12 (owner''s quiz): the folder of this run goes after its files', "$tmpLine02`r`n  # 05.12 (owner's quiz): the folder of this run goes after its files") @('B: the temporary files (the root login among them) removed before the local database is stopped, the folder after')
  & $mutantFacts 'step 02' $facts02 $src02 'a password question in the local branch' @('    $LocalUp = $true', '    $LocalUp = $true; $null = Read-Host ''root password''') @('no password question and no step 19 in the local branch')
  & $mutantFacts 'step 02' $facts02 $src02 'a new root for every database' @("  `$TmpDir = Get-L2TempDir '02' `$PSScriptRoot", "  `$TmpDir = Get-L2TempDir '02' `$PSScriptRoot; `$null = New-L2LocalDbRoot `$Root") @('New-L2LocalDbRoot only in the local branch')
  & $mutantFacts 'step 02' $facts02 $src02 'the root password kept in memory' @("    `$plain = `$null`r`n    `$probe = Join-Path `$TmpDir 'l2probe.sql'; 'SELECT VERSION();' | Set-Content -LiteralPath `$probe -Encoding ASCII; `$tmpFiles += `$probe`r`n    `$out = Invoke-Sql `$rootCnf `$probe", "    `$probe = Join-Path `$TmpDir 'l2probe.sql'; 'SELECT VERSION();' | Set-Content -LiteralPath `$probe -Encoding ASCII; `$tmpFiles += `$probe`r`n    `$out = Invoke-Sql `$rootCnf `$probe") @('the root password is forgotten right after its file (New-Cnf, then $plain = $null)')
  & $mutantFacts 'step 02' $facts02 $src02 'the local database stopped by every run' @('  if ($LocalUp) {', '  if ($true) {') @('Stop-L2LocalDb only in the local branch or under if ($LocalUp)')

  # Step 05, parsed.
  & $factCheck 'step 05' $facts05 $text05
  & $mutantFacts 'step 05' $facts05 $src05 'the client command sent to 127.0.0.1 always' @('--host=$dbHost --port=$dbPort', '--host=127.0.0.1 --port=$dbPort') @('the client command is as before (--host=$dbHost)', '127.0.0.1 only in the local branch')
  & $mutantFacts 'step 05' $facts05 $src05 '127.0.0.1 for the database of the system' @('  $dbHost = $url.Server', '  $dbHost = ''127.0.0.1''') @('127.0.0.1 only in the local branch')
  & $mutantFacts 'step 05' $facts05 $src05 'a mark not ready goes on' @("    if (`$localPick.Refusal) { throw `$localPick.Refusal }`r`n    `$Mysql = `$localPick.Client", '    $Mysql = $localPick.Client') @('a mark not ready is a refusal before the temporary folder; -MariaDbDir and the list as before')
  & $mutantFacts 'step 05' $facts05 $src05 'the local database started for every database' @("  `$TmpDir = Get-L2TempDir '05' `$PSScriptRoot", "  `$null = Start-L2LocalDb `$Root; `$TmpDir = Get-L2TempDir '05' `$PSScriptRoot") @('Start-L2LocalDb only in the local branch')
  $up05 = 'G: $LocalUp set before the start when no own database runs (a start that fails is stopped too) and after a start that was not "already"'
  $lock05 = 'A: the lock taken in the local branch before the database is looked at or started; freed last in the finally, after the stop'
  & $mutantFacts 'step 05' $facts05 $src05 'a running database stopped too' @('$LocalUp = (@(Find-L2LocalDbProcess $Root).Count -eq 0)', '$LocalUp = $true') @($up05)
  & $mutantFacts 'step 05' $facts05 $src05 'G: $LocalUp only after the start (a start that fails is not stopped)' @("    `$LocalUp = (@(Find-L2LocalDbProcess `$Root).Count -eq 0)`r`n", '') @($up05)
  & $mutantFacts 'step 05' $facts05 $src05 'A: no lock of the local database' @('    $localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath $Root) "step 05 PID $PID"', '    $localLockTry = [pscustomobject]@{ Lock = $true; Why = '''' }') @($lock05)
  & $mutantFacts 'step 05' $facts05 $src05 'A: the lock taken after the database is started' @("    `$localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath `$Root) ""step 05 PID `$PID""`r`n", '', '    if (-not $localStart.Already) { $LocalUp = $true }', "    if (-not `$localStart.Already) { `$LocalUp = `$true }`r`n    `$localLockTry = Open-L2LocalDbLock (Get-L2LocalDbLockPath `$Root) ""step 05 PID `$PID""") @($lock05)
  & $mutantFacts 'step 05' $facts05 $src05 'A: the lock freed before the database is stopped' @('  if ($LocalLock) { $LocalLock.Dispose() }', '', '  if ($LocalUp) {', "  if (`$LocalLock) { `$LocalLock.Dispose() }`r`n  if (`$LocalUp) {") @($lock05)
  & $mutantFacts 'step 05' $facts05 $src05 'stopped while a server runs' @('      $serverNow = Get-L2LocalDbServerRefusal $Root', '      $serverNow = ''''') @('stopped at the end only if this step started it and no server of the folder runs')
  & $mutantFacts 'step 05' $facts05 $src05 'a question in the local branch' @('    $localStart = Start-L2LocalDb $Root', '    $null = Read-Host ''root''; $localStart = Start-L2LocalDb $Root') @('no question and no step 19 in the local branch')

  # 32_local_db_run.ps1, parsed: -Start, -Stop and the keeper under the lock (the runs with a held lock are above).
  & $factCheck '32_local_db_run.ps1' $factsRun (Read-Crlf $RunSrc)
  & $mutantFacts '32_local_db_run.ps1' $factsRun $RunSrc 'A: -Start frees the lock before the start' @("      `$stampSaved = Set-L2LocalDbKeepStamp`r`n      `$started = Start-L2LocalDb `$Root `$StartTimeoutSec`r`n    } catch {`r`n      `$startFailure = `$_`r`n      if (`$stampSaved) { Restore-L2LocalDbKeepStamp `$stampSaved }`r`n      throw `$startFailure`r`n    } finally { `$runLockTry.Lock.Dispose() }", "    } finally { `$runLockTry.Lock.Dispose() }`r`n    [void](Set-L2LocalDbKeepStamp)`r`n   `$started = Start-L2LocalDb `$Root `$StartTimeoutSec") @('A: -Start starts the database only under the lock (taken, refused when held, freed by the finally)')
  & $mutantFacts '32_local_db_run.ps1' $factsRun $RunSrc 'A: -Stop does not free the lock in its finally' @('    } finally { $loginSecret = $null; $runLockTry.Lock.Dispose() }', "    } finally { `$loginSecret = `$null }`r`n    `$runLockTry.Lock.Dispose()") @('A: -Stop stops the database only under the lock')
  & $mutantFacts '32_local_db_run.ps1' $factsRun $RunSrc 'A: the keeper stops without the lock' @('          if ($keepDbLock.Lock) { break }', '          break') @('A: the keeper stops the database only after it took the lock (freed by its finally)')

  # Step 18, parsed.
  & $factCheck 'step 18' $facts18 $text18
  & $mutantFacts 'step 18' $facts18 $src18 'the local port probed' @("  `$LocalDb = Get-L2LocalDbState `$Root`r`n  if (`$LocalDb) {", "  `$LocalDb = Get-L2LocalDbState `$Root`r`n  if (`$LocalDb) { `$null = New-Object Net.Sockets.TcpClient") @('the probe of the port (TcpClient) only without the mark')
  & $mutantFacts 'step 18' $facts18 $src18 'the default -Port 3307 sent to the rule' @('$(if ($PSBoundParameters.ContainsKey(''Port'')) { $Port } else { 0 })', '$Port') @('the port of database\my.ini: -Port only when given, the refusal, then $Port')
  & $mutantFacts 'step 18' $facts18 $src18 'the refusal not thrown' @('    if ($localPort.Refusal) { throw $localPort.Refusal }', '    if ($localPort.Refusal) { Log $localPort.Refusal }') @('the port of database\my.ini: -Port only when given, the refusal, then $Port')
  & $mutantFacts 'step 18' $facts18 $src18 'the mark read before the undo' @('  if ($Undo) {', "  if (`$LocalDb) { `$Port = 0 }`r`n  if (`$Undo) {") @('the undo comes before any if ($LocalDb) (unchanged)')

  # Step 02a: parsed, and a real run of a copy with the mark.
  $text02a = Read-Crlf $src02a
  & $factCheck 'step 02a' $facts02a $text02a
  & $mutantFacts 'step 02a' $facts02a $src02a 'no refusal at the mark' @("  if ([IO.File]::Exists((Join-Path (Split-Path -Parent `$PSScriptRoot) 'database\local_db.json'))) {", '  if ($false) {') @('the mark is the first statement of the try - a refusal before the temporary folder, step 19 and the service')
  $c02a = Join-Path $P1b 'c02a'
  Write-Text (Join-Path $c02a 'database\local_db.json') '{"format":1,"state":"creating"}'
  [void][IO.Directory]::CreateDirectory((Join-Path $c02a 'setup\logs'))
  [IO.File]::Copy($src02a, (Join-Path $c02a 'setup\02a_reset_root.ps1'))
  [IO.File]::Copy($src19, (Join-Path $c02a 'setup\19_find_mariadb.ps1'))
  $r02a = Invoke-Exe $PsExe @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $c02a 'setup\02a_reset_root.ps1')) 120000
  $log02a = Read-Text (Join-Path $c02a 'setup\logs\02a_reset_root.log')
  Check "step 02a (a copy) at the mark: exit 1, SETUP 02a FAILED - the local database, in the log too; no setup\tmp (code $($r02a.Code))" (($r02a.Code -eq 1) -and $r02a.Out.Contains('SETUP 02a FAILED: this folder uses its local database') -and $log02a.Contains('SETUP 02a FAILED: this folder uses its local database') -and (-not [IO.Directory]::Exists((Join-Path $c02a 'setup\tmp'))))

  # Step 29: real runs of copies with the mark (no 19_find_mariadb.ps1 next to them - a copy that goes past the mark stops there).
  $run29 = {
    param([string]$CaseDir, [string]$StepText, [switch]$UndoRun)
    Write-Text (Join-Path $CaseDir 'database\local_db.json') '{"format":1,"state":"ready"}'
    $stepCopy = Join-Path $CaseDir 'setup\29_mariadb.ps1'
    Write-Text $stepCopy $StepText
    $stepArgs29 = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $stepCopy)
    if ($UndoRun) { $stepArgs29 += '-Undo' }
    $stepArgs29 += @('-MsiUrl', (Join-Path $CaseDir 'no_msi\mariadb.msi'), '-MsiDir', (Join-Path $CaseDir 'msi'), '-InstallDir', (Join-Path $CaseDir 'inst'), '-StateFile', (Join-Path $CaseDir 'state.json'),
      '-LogFile', (Join-Path $CaseDir 'setup\logs\29_mariadb.log'), '-LockFile', (Join-Path $CaseDir 'setup\logs\29_mariadb.lock'), '-MsiexecCommand', (Join-Path $CaseDir 'no_msiexec.exe'), '-NoElevate',
      '-RegistryRoots', 'none', '-ServicesRoot', (Join-Path $CaseDir 'svc'), '-FoundFile', (Join-Path $CaseDir 'found.json'), '-ListenersFile', (Join-Path $CaseDir 'listeners.txt'), '-PortFirst', '47420', '-PortLast', '47421')
    $runOut = Invoke-Exe $PsExe $stepArgs29 120000
    return @{ Code = $runOut.Code; Out = $runOut.Out; Log = (Read-Text (Join-Path $CaseDir 'setup\logs\29_mariadb.log')); Made = ([IO.Directory]::Exists((Join-Path $CaseDir 'msi')) -or [IO.Directory]::Exists((Join-Path $CaseDir 'inst'))) }
  }
  $text29 = Read-Crlf $src29
  $r29 = & $run29 (Join-Path $P1b 'c29') $text29
  Check "step 29 (a copy) at the mark: exit 1, SETUP 29 FAILED - the local database, in the log too; nothing made (code $($r29.Code))" (($r29.Code -eq 1) -and $r29.Out.Contains('SETUP 29 FAILED: this folder uses its local database') -and $r29.Log.Contains('SETUP 29 FAILED: this folder uses its local database') -and (-not $r29.Made))
  $r29u = & $run29 (Join-Path $P1b 'c29u') $text29 -UndoRun
  Check "step 29 -Undo (a copy) at the mark: not refused by the mark - it goes on to the check of step 19 (code $($r29u.Code))" (($r29u.Code -eq 1) -and $r29u.Out.Contains('SETUP 29 UNDO FAILED: setup\19_find_mariadb.ps1 is not next') -and (-not $r29u.Out.Contains('uses its local database')))
  $mut29 = Get-Mutant $src29 'step 29 without the refusal at the mark' @("if ((-not `$Undo) -and [IO.File]::Exists((Join-Path `$Root 'database\local_db.json')))", 'if ($false)')
  $r29m = & $run29 (Join-Path $P1b 'c29m') $mut29
  Check "step 29, mutant 'no refusal at the mark' caught: the copy goes past the mark (code $($r29m.Code))" ($r29m.Out.Contains('19_find_mariadb.ps1 is not next') -and (-not $r29m.Out.Contains('uses its local database')))
} catch {
  $script:Failed++
  "  FAIL  the part of steps 02 / 05 / 18 / 02a / 29 stopped: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))"
}
"  the part of steps 02 / 05 / 18 / 02a / 29: $([Math]::Round($p1bWatch.Elapsed.TotalSeconds)) s"

# ---- the real archive ----
if ($RealArchive) {
  "== The real archive: $RealArchive"
  $realWatch = [Diagnostics.Stopwatch]::StartNew()
  try {
    $cr = New-Case 'real'
    $r = Invoke-Step32 $cr @() -Url ([IO.Path]::GetFullPath($RealArchive)) -Pinned -First 47410 -Last 47419 -TimeoutMs 900000
    $realFiles = @(Get-ChildItem -LiteralPath $cr.Program -Recurse -Force -File)
    $realUnpacked = [long]($realFiles | Measure-Object -Property Length -Sum).Sum
    Check "real: the step knows how much comes out of the archive: $realUnpacked bytes in $($realFiles.Count) files" ($realUnpacked -eq [long][regex]::Match((Read-Crlf $StepSrc), '\$UnpackedBytes = (\d+)').Groups[1].Value)
    Check "real: exit 0, SETUP 32 FINISHED ($([Math]::Round($realWatch.Elapsed.TotalSeconds)) s; end '$($r.End)')" (($r.Code -eq 0) -and ($r.End -like 'SETUP 32 FINISHED*'))
    if ($r.Code -ne 0) { "  the end of the log:"; @($r.Log.Split("`n") | Select-Object -Last 15) | ForEach-Object { "    $_" } }
    $realPort = Get-L2LocalDbPort $cr.MyIni
    Check "real: the mark ready, port $realPort of 47410..47419, bind-address=127.0.0.1, no plugin-dir, no data\my.ini" (((Read-Mark $cr).state -eq 'ready') -and ($realPort -ge 47410) -and ($realPort -le 47419) -and (Read-Text $cr.MyIni).Contains('bind-address=127.0.0.1') -and (-not (Read-Text $cr.MyIni).Contains('plugin-dir')) -and (-not [IO.File]::Exists((Join-Path $cr.DataDir 'my.ini'))))
    Check 'real: tools\mariadb without *.pdb and include\, the record' ([IO.File]::Exists($cr.Daemon) -and (@(Get-ChildItem -LiteralPath $cr.Program -Recurse -Filter '*.pdb').Count -eq 0) -and (-not [IO.Directory]::Exists((Join-Path $cr.Program 'include'))) -and [IO.File]::Exists($cr.State))
    Check 'real: the database of the step is stopped, it does not answer' (((Get-OwnCount $cr) -eq 0) -and (-not (Test-L2LocalDbAlive $cr.Proj)))
    $realSecret = New-L2LocalDbRoot $cr.Proj 120
    $realOwn = @(Find-L2LocalDbProcess $cr.Proj)
    Check "real: New-L2LocalDbRoot - a password of 24, the database runs (PID $(($realOwn | ForEach-Object { $_.ProcessId }) -join ', ')) and answers" (($realSecret.Length -eq 24) -and ($realOwn.Count -eq 1) -and (Test-L2LocalDbAlive $cr.Proj))
    $realListen = @(Get-NetTCPConnection -State Listen -OwningProcess $realOwn[0].ProcessId -ErrorAction SilentlyContinue)
    Check "real: it listens only on 127.0.0.1:$realPort ($(($realListen | ForEach-Object { "$($_.LocalAddress):$($_.LocalPort)" }) -join ', '))" (($realListen.Count -ge 1) -and (@($realListen | Where-Object { ($_.LocalAddress -ne '127.0.0.1') -or ($_.LocalPort -ne $realPort) }).Count -eq 0))
    $clientExe = Join-Path $cr.Program 'bin\mariadb.exe'
    $askArgs = @('--no-defaults', '--protocol=tcp', '--host=127.0.0.1', "--port=$realPort", '--user=root', '--batch', '--skip-column-names')
    $accountsReal = Invoke-L2LocalDbTool $clientExe ($askArgs + @('--execute=SELECT User, Host FROM mysql.user')) '' $realSecret 30
    $realRows = @($accountsReal.Out -split '\r?\n' | Where-Object { $_ -match "`t" })
    $rootHosts = @($realRows | Where-Object { $_.StartsWith("root`t") } | ForEach-Object { $_.Split("`t")[1] })
    Check "real: root only at localhost / 127.0.0.1 / ::1 ($($rootHosts -join ', ')), no anonymous account (rows: $($realRows.Count))" (($accountsReal.Code -eq 0) -and ($rootHosts -contains 'localhost') -and (@($rootHosts | Where-Object { @('localhost', '127.0.0.1', '::1') -notcontains $_ }).Count -eq 0) -and (@($realRows | Where-Object { $_.StartsWith("`t") }).Count -eq 0))
    $dbsReal = Invoke-L2LocalDbTool $clientExe ($askArgs + @('--execute=SHOW DATABASES')) '' $realSecret 30
    Check "real: the database test is gone ($(($dbsReal.Out -split '\r?\n' | Where-Object { $_ -notmatch 'WARNING' }) -join ', '))" (($dbsReal.Code -eq 0) -and (-not (@($dbsReal.Out -split '\r?\n') -contains 'test')))
    $noPw = Invoke-L2LocalDbTool $clientExe ($askArgs + @('--execute=SELECT 1')) '' '' 30
    Check "real: root without a password - Access denied (code $($noPw.Code))" (($noPw.Code -ne 0) -and ($noPw.Out -match 'Access denied'))
    $realSecretFiles = @(Find-Secret $cr.DbDir $realSecret) + @(Find-Secret $cr.Setup $realSecret)
    Check "real: the new root password is in no file of database\ and setup\$(if ($realSecretFiles) { ': ' + ($realSecretFiles -join ', ') })" ($realSecretFiles.Count -eq 0)
    $stopReal = Stop-L2LocalDb $cr.Proj 'root' $realSecret
    Check "real: Stop-L2LocalDb as root - stopped by itself, the port is free ('$stopReal')" ($stopReal.Contains('stopped by itself') -and ((Get-OwnCount $cr) -eq 0) -and (-not (Test-L2LocalDbPortBusy $realPort)))
    # The noise of the error log: "is it alive" pings root without a password. With log_warnings=1 (my.ini of the step) no
    # "Access denied" line per ping; without that line (the default level) - the measurement that the line is needed.
    $pingRound = {
      param($caseOne)
      $deniedStart = Get-DeniedCount $caseOne
      for ($pingNo = 0; $pingNo -lt 3; $pingNo++) { [void](Test-L2LocalDbAlive $caseOne.Proj) }
      Start-Sleep -Seconds 2
      return ((Get-DeniedCount $caseOne) - $deniedStart)
    }
    $iniBytes = [IO.File]::ReadAllBytes($cr.MyIni)
    [void](Start-L2LocalDb $cr.Proj 120)
    $deniedWith = & $pingRound $cr
    [void](Stop-L2LocalDb $cr.Proj 'root' $realSecret)
    $iniWithout = ([Text.Encoding]::ASCII.GetString($iniBytes)) -replace '(?m)^log_warnings=1\r?\n', ''
    [IO.File]::WriteAllText($cr.MyIni, $iniWithout, (New-Object System.Text.ASCIIEncoding))
    [void](Start-L2LocalDb $cr.Proj 120)
    $deniedWithout = & $pingRound $cr
    [void](Stop-L2LocalDb $cr.Proj 'root' $realSecret)
    [IO.File]::WriteAllBytes($cr.MyIni, $iniBytes)
    "  the error log, 3 pings of root without a password: $deniedWith new 'Access denied' line(s) with log_warnings=1, $deniedWithout without it"
    Check "real: 3 pings without a password write no 'Access denied' into mariadb.err with log_warnings=1 ($deniedWith)" (($deniedWith -eq 0) -and ((Get-OwnCount $cr) -eq 0))
    Check "real: my.ini without log_warnings=1 (the mutant) - the same pings write $deniedWithout 'Access denied' line(s)" ($deniedWithout -gt 0)
    $startReal = Start-L2LocalDb $cr.Proj 120
    $startReal2 = Start-L2LocalDb $cr.Proj 60
    Check "real: Start-L2LocalDb - started, again - taken (PID $($startReal.ProcessId))" ((-not $startReal.Already) -and $startReal2.Already -and ($startReal2.ProcessId -eq $startReal.ProcessId) -and ((Get-OwnCount $cr) -eq 1))
    # 29.12: the journal of InnoDB once a second - what the real server says of it; an own line in my.ini wins; the groups of my.ini.
    $flushAsk = { "$((Invoke-L2LocalDbTool $clientExe ($askArgs + @('--execute=SELECT @@innodb_flush_log_at_trx_commit')) '' $realSecret 30).Out -split '\r?\n' | Where-Object { $_ -match '^\d$' })" }
    $flushReal = & $flushAsk
    Check "real: innodb_flush_log_at_trx_commit is 2 on the running server ('$flushReal')" ($flushReal -eq '2')
    [void](Stop-L2LocalDb $cr.Proj 'root' $realSecret)
    [IO.File]::WriteAllText($cr.MyIni, ([Text.Encoding]::ASCII.GetString($iniBytes)).Replace("[mysqld]`r`n", "[mysqld]`r`ninnodb-flush-log-at-trx-commit = 1`r`n"), (New-Object System.Text.ASCIIEncoding))
    [void](Start-L2LocalDb $cr.Proj 120)
    $flushReal = & $flushAsk
    Check "real: with innodb-flush-log-at-trx-commit = 1 in my.ini it is 1 ('$flushReal')" (($flushReal -eq '1') -and ((Get-OwnCount $cr) -eq 1))
    [void](Stop-L2LocalDb $cr.Proj 'root' $realSecret)
    [IO.File]::WriteAllBytes($cr.MyIni, $iniBytes)
    $flushHelp = Invoke-L2LocalDbTool $cr.Daemon @('--no-defaults', '--verbose', '--help') '' '' 60
    $flushGroups = @(([regex]::Match($flushHelp.Out, 'The following groups are read: ([^\r\n]+)').Groups[1].Value.Trim() -split '\s+') | Where-Object { $_ })
    $flushMissed = @($flushGroups | Where-Object { [IO.File]::WriteAllText($flushIni, "[$_]`r`ninnodb_flush_log_at_trx_commit=1`r`n"); -not (Test-L2LocalDbIniFlush $flushIni) })
    Check "real: an own line is seen in every group mariadbd reads ($($flushGroups -join ' '))$(if ($flushMissed) { '; missed: ' + ($flushMissed -join ', ') })" (($flushGroups.Count -ge 5) -and ($flushMissed.Count -eq 0))
    [void](Start-L2LocalDb $cr.Proj 120)
    # 25.12: my.ini gone while the database runs - -Stop finds its port by its PID and asks it with the login of Database.ini (an
    # invented one: l2bot with SHUTDOWN, as step 02 grants it).
    $softSecret = 'Harness' + [guid]::NewGuid().ToString('N')
    $grantSql = (@('localhost', '127.0.0.1') | ForEach-Object { "CREATE USER 'l2bot'@'$_' IDENTIFIED BY '$softSecret';`nGRANT SHUTDOWN ON *.* TO 'l2bot'@'$_';`n" }) -join ''
    $granted = Invoke-L2LocalDbTool $clientExe $askArgs $grantSql $realSecret 30 @($softSecret)
    $realGameIni = Join-Path $cr.Proj 'server\game\config\Database.ini'
    Write-Text $realGameIni "# invented for the harness`r`nLogin = l2bot`r`nPassword = $softSecret`r`nURL = jdbc:mysql://127.0.0.1:$realPort/l2jmobiusinterlude`r`n"
    [IO.File]::Delete($cr.MyIni)
    $r = Invoke-Run $cr @('-Stop')
    Check "real: keeper -Stop with my.ini gone - asked on the port $realPort it listens on, stopped by itself, no hard stop, no password in the log (code $($r.Code), grant $($granted.Code))" (($granted.Code -eq 0) -and ($r.Code -eq 0) -and ((Get-OwnCount $cr) -eq 0) -and $r.Log.Contains("database\my.ini names no port - the running database is asked on the port $realPort it listens on.") -and $r.Log.Contains('stopped by itself (mariadb-admin shutdown as l2bot)') -and (-not $r.Log.Contains('hard')) -and (-not $r.Log.Contains($softSecret)))
    [IO.File]::Delete($realGameIni)
    [IO.File]::WriteAllBytes($cr.MyIni, $iniBytes)
    [void](Start-L2LocalDb $cr.Proj 120)
    $r = Invoke-Run $cr @('-Stop')
    Check "real: keeper -Stop without Database.ini -the own PID stopped hard (code $($r.Code))" (($r.Code -eq 0) -and $r.Log.Contains('stopped hard') -and ((Get-OwnCount $cr) -eq 0))
    $r = Invoke-Run $cr @('-Start', '-AppearSeconds', '3', '-GoneSeconds', '2', '-StartTimeoutSec', '120') 300000
    Check "real: keeper -Start - recovers after the hard stop and answers; the keeper ends after 3 s without a server" (($r.Code -eq 0) -and (Test-L2LocalDbAlive $cr.Proj) -and (Wait-Until { @(Get-Keepers $cr).Count -eq 0 } 30) -and ((Get-OwnCount $cr) -eq 1))
    $r = Invoke-Run $cr @('-Stop')
    Check "real: keeper -Stop right after -Start - refused (start_server.bat has just started the database), it runs and answers (code $($r.Code))" (($r.Code -eq 1) -and $r.Log.Contains('start_server.bat has just started the database') -and ((Get-OwnCount $cr) -eq 1) -and (Test-L2LocalDbAlive $cr.Proj))
    Set-Stamp $cr 70
    $r = Invoke-Run $cr @('-Stop')
    Check "real: keeper -Stop - stopped (code $($r.Code))" (($r.Code -eq 0) -and ((Get-OwnCount $cr) -eq 0))
    $realDbPrint = Get-DirPrint $cr.DbDir
    $r = Invoke-Step32 $cr @('-Undo') -Url ([IO.Path]::GetFullPath($RealArchive)) -Pinned -First 47410 -Last 47419
    Check "real: undo - tools\mariadb gone, database\ the same file by file (end '$($r.End)')" (($r.Code -eq 0) -and (-not [IO.Directory]::Exists($cr.Program)) -and ((Get-DirPrint $cr.DbDir) -eq $realDbPrint))
  } catch {
    $script:Failed++
    "  FAIL  the real part stopped: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))"
  } finally {
    Stop-Everything
  }
  "  the real part: $([Math]::Round($realWatch.Elapsed.TotalSeconds)) s"
} else {
  "  SKIPPED the real archive (no -RealArchive) - not counted"
}

$FileServer.Stop()
"== Nothing left behind"
Start-Sleep -Milliseconds 500
$leftDaemons = @(Get-CimInstance Win32_Process -Filter "Name='mariadbd.exe'" | Where-Object { "$($_.ExecutablePath)".StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase) })
Check "no mariadbd.exe of the temporary root runs ($($leftDaemons.Count))" ($leftDaemons.Count -eq 0)
$leftOwn = @(Get-CimInstance Win32_Process | Where-Object { ($_.ProcessId -ne $PID) -and ("$($_.ExecutablePath)".StartsWith($TempRoot + '\', [StringComparison]::OrdinalIgnoreCase) -or (($_.Name -ieq 'powershell.exe') -and "$($_.CommandLine)".ToLowerInvariant().Contains(($Cases + '\').ToLowerInvariant()))) })
Check "no other process of this harness runs ($($leftOwn.Count))" ($leftOwn.Count -eq 0)
$leftPorts = @([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | Where-Object { ($_.Port -ge 47400) -and ($_.Port -le 47419) } | ForEach-Object { $_.Port })
Check "the ports 47400..47419 are free$(if ($leftPorts) { ': taken ' + ($leftPorts -join ', ') })" ($leftPorts.Count -eq 0)

"  time: $([Math]::Round($Watch.Elapsed.TotalSeconds)) s"
if ($script:Failed -eq 0) {
  Remove-Item Env:\L2LDT_FX -ErrorAction SilentlyContinue
  $removeTop = if ($CreatedTop) { $CreatedTop } else { $null }
  try {
    if ($removeTop) { Remove-Item -LiteralPath $removeTop -Recurse -Force } else { foreach ($madeEntry in @(Get-ChildItem -LiteralPath $TempRoot -Force)) { Remove-Item -LiteralPath $madeEntry.FullName -Recurse -Force } }
  } catch { "  note: $TempRoot could not be removed completely ($($_.Exception.Message))" }
  "LOCAL DB STEP TEST ALL OK ($($script:Checks))"
} else {
  "  the folders are kept for a look: $TempRoot"
  "LOCAL DB STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
  exit 1
}
