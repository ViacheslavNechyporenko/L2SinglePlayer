# Harness of step 38 (setup\38_admin_rights.ps1 - the characters of living people and their administrator rights, without questions; the
# launcher, step 19): real runs of copies of the step in small temporary projects, never on this project.
#  - No real database: one program built here (Add-Type) plays mariadb.exe, mariadb-admin.exe, mariadbd.exe and java.exe. The table of
#    the characters is a text file of the case; the program answers the two statements of the step by what stands in them (which accounts
#    are left out, the order, the conditions of UPDATE). setup\19_find_mariadb.ps1 of a copy is a stub that names the fake client: the
#    MariaDB of this PC is never looked for, asked or stopped. The local database of a case is a fake mariadbd.exe of its own folder on
#    the port 47440 of 127.0.0.1.
#  - The password of a case is looked for in every file of the case (but the settings it was written into) and on every command line.
#  - Every run: powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -File <copy> with the input closed, as the launcher does.
#  - A rule is proven by a "mutant": a copy of the step with that rule taken back - at least one check of its group must fail on it.
# Needs: no java.exe of this PC with a path that cannot be read (the step takes it for a server of every folder), the port 47440 free.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder); everything this run made there is removed.
# Result: the last line ADMIN RIGHTS STEP TEST ALL OK (N) (exit 0) or ADMIN RIGHTS STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\AdminRightsStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupSrc = Join-Path $ProjectRoot 'setup'
$StepName = '38_admin_rights'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Utf8 = New-Object Text.UTF8Encoding($false)
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
$script:CaseNo = 0
$LocalPort = 47440
$SysPort = 47441
$Secret = 'Zq7RmW4kXt9LpB2v'
$refusal = ''
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('admin_rights_step_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) { $refusal = 'it is a file or a folder that is not empty' }
elseif (($TempRoot + '\').StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) { $refusal = 'it is inside this project' }
else {
  $hiddenJava = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object { ((-not $_.ExecutablePath) -or (-not $_.CommandLine)) -and ($_.SessionId -ne 0) })
  if ($hiddenJava.Count -gt 0) { $refusal = "java PID $(($hiddenJava | ForEach-Object { $_.ProcessId }) -join ', ') of this PC has a path that cannot be read - the step takes it for the server of every folder" }
  elseif (@([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | Where-Object { $_.Port -eq $LocalPort }).Count -gt 0) { $refusal = "the port $LocalPort is taken" }
}
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal. Nothing was done."; exit 1 }
[void][IO.Directory]::CreateDirectory($TempRoot)
$script:Spawned = New-Object 'System.Collections.Generic.List[object]'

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
  $stream = New-Object IO.FileStream($FilePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
  try { return (New-Object IO.StreamReader($stream, $Utf8)).ReadToEnd() } finally { $stream.Dispose() }
}

# ---------------------------------------------------------------- the fake programs
# The folder of the case comes in L2ADM_FX: calls.log - every run (name, PID, whether MYSQL_PWD came, the command line);
# srv_<port>.txt - a database: "pid=<n>" (0 - "of Windows", nothing runs) and "data=<folder>"; ctl.txt - what goes wrong.
# <data>\characters.txt: charId|account (- : NULL)|name|level|accesslevel|online|lastAccess; <data>\login.txt: user=password.
$fakeSource = @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
public static class L2FakeAdminDb {
  static UTF8Encoding U = new UTF8Encoding(false);
  static string Fx = Environment.GetEnvironmentVariable("L2ADM_FX") ?? "";
  static string Get(Dictionary<string, string> d, string k) { string v; return d.TryGetValue(k, out v) ? v : ""; }
  static int Cry(string s, int code) { Console.Error.WriteLine(s); return code; }
  static Dictionary<string, string> Pairs(string path) {
    Dictionary<string, string> r = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
    foreach (string raw in File.ReadAllLines(path)) { int eq = raw.IndexOf('='); if (eq > 0) r[raw.Substring(0, eq).Trim()] = raw.Substring(eq + 1).Trim(); }
    return r;
  }
  public static int Main(string[] args) {
    string name = Path.GetFileNameWithoutExtension(Process.GetCurrentProcess().MainModule.FileName).ToLowerInvariant();
    int pid = Process.GetCurrentProcess().Id;
    string pw = Environment.GetEnvironmentVariable("MYSQL_PWD") ?? "";
    File.AppendAllText(Path.Combine(Fx, "calls.log"), name + "|" + pid + "|" + (pw == "" ? "no" : "pwd") + "|" + Environment.CommandLine + "\n", U);
    if (name == "java") { Thread.Sleep(120000); return 0; }
    Dictionary<string, string> o = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
    string word = "";
    foreach (string a in args) { if (a.StartsWith("--")) { int eq = a.IndexOf('='); if (eq > 0) o[a.Substring(2, eq - 2)] = a.Substring(eq + 1); else o[a.Substring(2)] = ""; } else word = a; }
    if (name == "mariadbd") return Server(o, pid);
    string ctl = File.Exists(Path.Combine(Fx, "ctl.txt")) ? File.ReadAllText(Path.Combine(Fx, "ctl.txt")).Trim() : "";
    string srvFile = Path.Combine(Fx, "srv_" + Get(o, "port") + ".txt");
    if (!File.Exists(srvFile)) return Cry("ERROR 2002 (HY000): Can't connect to server on '" + Get(o, "host") + "' (10061)", 1);
    Dictionary<string, string> srv = Pairs(srvFile);
    string data = Get(srv, "data");
    Dictionary<string, string> login = Pairs(Path.Combine(data, "login.txt"));
    string user = Get(o, "user");
    bool known = (pw != "") && (Get(login, user) == pw);
    if (name == "mariadb-admin") {
      if (word == "ping") return known ? 0 : Cry("Access denied for user '" + user + "'", 0);
      if (!known) return Cry("Access denied", 1);
      int daemon = int.Parse(Get(srv, "pid"));
      File.WriteAllText(Path.Combine(Fx, "stop_" + daemon), "x");
      for (int i = 0; (i < 100) && File.Exists(srvFile); i++) Thread.Sleep(50);
      return 0;
    }
    // The real client reads the file .my.cnf of the user without this word, and it has to be the first one.
    if ((args.Length == 0) || (args[0] != "--no-defaults")) return Cry("ERROR: the fake wants --no-defaults first", 9);
    if (!known) return Cry("ERROR 1045 (28000): Access denied for user '" + user + "'@'localhost' (using password: " + (pw == "" ? "NO" : "YES") + ")", 1);
    if (Get(o, "database") != "l2test") return Cry("ERROR 1049 (42000): Unknown database '" + Get(o, "database") + "'", 1);
    if (ctl == "notable") return Cry("ERROR 1146 (42S02) at line 1: Table 'l2test.characters' doesn't exist", 1);
    if (ctl == "warning") Console.Error.WriteLine("WARNING: option --ssl-verify-server-cert is disabled, because of an insecure passwordless login.");
    string table = Path.Combine(data, "characters.txt");
    List<string[]> rows = File.ReadAllLines(table, U).Where(l => l != "").Select(l => l.Split('|')).ToList();
    string sql = Console.In.ReadToEnd().Trim();
    File.AppendAllText(Path.Combine(Fx, "sql.log"), sql + "\n", U);
    if (sql.StartsWith("SELECT ")) {
      IEnumerable<string[]> seen = rows;
      Match skip = Regex.Match(sql, @"WHERE LEFT\(COALESCE\(account_name, ''\), (\d+)\) <> '([^']*)'");
      if (skip.Success) seen = seen.Where(r => { string acc = (r[1] == "-") ? "" : r[1]; int n = int.Parse(skip.Groups[1].Value); return !string.Equals(acc.Length > n ? acc.Substring(0, n) : acc, skip.Groups[2].Value, StringComparison.OrdinalIgnoreCase); });
      if (sql.Contains("ORDER BY lastAccess DESC")) seen = seen.OrderByDescending(r => long.Parse(r[6]));
      foreach (string[] r in seen) Console.Out.Write("L2CHAR\t" + r[0] + "\t" + BitConverter.ToString(U.GetBytes(r[2])).Replace("-", "") + "\t" + r[3] + "\t" + r[4] + "\t" + r[5] + (ctl == "badrow" ? "x" : "") + "\n");
      Console.Out.Flush();
      // The player comes into the game between the look and the change.
      if (ctl == "enters") { foreach (string[] r in rows) if (r[2] == "Kain") r[5] = "1"; Save(table, rows); }
      return 0;
    }
    Match set = Regex.Match(sql, @"^UPDATE characters SET accesslevel = (\d+) WHERE charId = (\d+) AND COALESCE\(accesslevel, 0\) >= 0( AND COALESCE\(online, 0\) = 0)?;$");
    if (!set.Success) return Cry("ERROR 1064 (42000) at line 1: the fake does not know this statement", 1);
    if (ctl != "deaf") foreach (string[] r in rows) if ((r[0] == set.Groups[2].Value) && (int.Parse(r[4]) >= 0) && (!set.Groups[3].Success || (r[5] == "0"))) r[4] = set.Groups[1].Value;
    Save(table, rows);
    return 0;
  }
  static void Save(string table, List<string[]> rows) { File.WriteAllText(table, string.Join("\n", rows.Select(r => string.Join("|", r))) + "\n", U); }
  static int Server(Dictionary<string, string> o, int pid) {
    Dictionary<string, string> ini = Pairs(Get(o, "defaults-file").Trim('"'));
    int port = int.Parse(Get(ini, "port"));
    TcpListener l = new TcpListener(IPAddress.Loopback, port);
    l.Start();
    string reg = Path.Combine(Fx, "srv_" + port + ".txt"), stop = Path.Combine(Fx, "stop_" + pid);
    File.WriteAllText(reg, "pid=" + pid + "\ndata=" + Get(ini, "datadir").Replace('/', '\\') + "\n", U);
    for (int i = 0; (i < 2400) && !File.Exists(stop); i++) Thread.Sleep(50);
    l.Stop();
    File.Delete(reg);
    return 0;
  }
}
'@
$FakeExe = Join-Path $TempRoot 'fake.exe'

# ---------------------------------------------------------------- a case
$CyrName = -join @([char]0x0418, [char]0x043C, [char]0x044F)
$People = @(
  '10|player1|Oldie|20|0|0|1000'
  '11|player1|Kain|40|0|0|3000'
  '12|-|Boss|78|100|0|2000'
  '13|bad|Cheater|5|-1|0|1500'
  '14|aibot_001|Botty|60|0|1|9000'
  '15|AIBOT_002|Botto|61|0|0|8000'
  "16|player2|$CyrName|1|0|0|500"
  '17|aibotfan|Fan|3|0|0|400'
)
function Get-Settings {
  param([int]$Port)
  return "# the settings of the case`r`nURL = jdbc:mysql://localhost:$Port/l2test?useSSL=false`r`nLogin = l2bot`r`nPassword = $Secret`r`n"
}
# A fake database a mutant has left running: asked to end by its own sign.
function Stop-LeftDb {
  foreach ($left in @(Get-ChildItem -LiteralPath $TempRoot -Recurse -Filter "srv_$LocalPort.txt" -File)) {
    $leftPid = [int][regex]::Match((Read-Text $left.FullName), 'pid=(\d+)').Groups[1].Value
    Write-Text (Join-Path $left.DirectoryName "stop_$leftPid") 'x'
    for ($i = 0; ($i -lt 100) -and (Get-Process -Id $leftPid -ErrorAction SilentlyContinue) -and [IO.File]::Exists($left.FullName); $i++) { Start-Sleep -Milliseconds 50 }
    if ([IO.File]::Exists($left.FullName)) { [IO.File]::Delete($left.FullName) }
  }
}
# A small project: the step (this text) with its libraries and the stub, its fakes. -Local: the database of the folder. -Sql: the characters.
function New-MiniProject {
  param([string]$StepText, [switch]$Local, [string[]]$Rows = $People, [string]$Ctl = '')
  if ($Local) { Stop-LeftDb }
  $script:CaseNo++
  $dir = Join-Path $TempRoot ('p' + $script:CaseNo)
  $fx = Join-Path $TempRoot ('x' + $script:CaseNo)
  [void][IO.Directory]::CreateDirectory((Join-Path $dir 'setup\logs'))
  [void][IO.Directory]::CreateDirectory("$fx\sys")
  Write-Text "$dir\setup\$StepName.ps1" $StepText
  foreach ($libName in '36_download_lib.ps1', '32_local_db_lib.ps1') { [IO.File]::Copy((Join-Path $SetupSrc $libName), "$dir\setup\$libName") }
  Write-Text "$dir\setup\19_find_mariadb.ps1" "function Get-L2MariaDb { [pscustomobject]@{ Client = '$fx\sys\mariadb.exe'; Port = $SysPort; Recommended = `$true; TooOld = `$false } }`r`n"
  Write-Text "$dir\server\game\config\Database.ini" (Get-Settings $(if ($Local) { $LocalPort } else { $SysPort }))
  $data = if ($Local) { "$dir\database\data" } else { "$fx\data" }
  Write-Text "$data\characters.txt" (($Rows -join "`n") + "`n")
  Write-Text "$data\login.txt" "l2bot=$Secret`n"
  if ($Ctl) { Write-Text "$fx\ctl.txt" $Ctl }
  if ($Local) {
    [void][IO.Directory]::CreateDirectory("$dir\tools\mariadb\bin")
    foreach ($exeName in 'mariadb', 'mariadb-admin', 'mariadbd') { [IO.File]::Copy($FakeExe, "$dir\tools\mariadb\bin\$exeName.exe") }
    Write-Text "$dir\database\my.ini" "[mysqld]`r`ndatadir=$($data.Replace('\', '/'))`r`nport=$LocalPort`r`nbind-address=127.0.0.1`r`n"
    Write-Text "$dir\database\local_db.json" '{"format":1,"state":"ready","version":"12.3.4"}'
  } else {
    [IO.File]::Copy($FakeExe, "$fx\sys\mariadb.exe")
    Write-Text "$fx\srv_$SysPort.txt" "pid=0`ndata=$data`n"
  }
  return [pscustomobject]@{ Dir = $dir; Fx = $fx; Table = "$data\characters.txt"; Json = "$dir\setup\logs\$StepName.json"; Log = "$dir\setup\logs\$StepName.log"; Logs = "$dir\setup\logs" }
}
# A process with the folder of the fakes in its environment.
function Start-Quiet {
  param($Case, [string]$FilePath, [string]$ArgText)
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $FilePath
  $info.Arguments = $ArgText
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $Case.Dir
  $info.EnvironmentVariables['L2ADM_FX'] = $Case.Fx
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  return $proc
}
function Get-Result {
  param($Case, [int]$Code, [string]$Screen)
  $logText = Read-Text $Case.Log
  return [pscustomobject]@{
    Code = $Code; Screen = $Screen; Log = $logText; Json = (Read-Text $Case.Json); Table = (Read-Text $Case.Table); Calls = (Read-Text "$($Case.Fx)\calls.log"); Sql = (Read-Text "$($Case.Fx)\sql.log")
    End = [string](@($logText -split '\r?\n' | Where-Object { $_.Trim() }) | Select-Object -Last 1)
  }
}
function Invoke-StepCopy {
  param($Case, [string]$ArgText = '')
  $proc = Start-Quiet $Case $PsExe ('-NoProfile -ExecutionPolicy Bypass -NonInteractive -File "' + "$($Case.Dir)\setup\$StepName.ps1" + '" ' + $ArgText)
  $errTask = $proc.StandardError.ReadToEndAsync()
  $screen = $proc.StandardOutput.ReadToEnd() + $errTask.Result
  $proc.WaitForExit()
  return (Get-Result $Case $proc.ExitCode $screen)
}
# The fake database of the folder, started by the harness: "it runs already".
function Start-CaseDb {
  param($Case)
  $daemon = Start-Quiet $Case "$($Case.Dir)\tools\mariadb\bin\mariadbd.exe" "--defaults-file=`"$($Case.Dir)\database\my.ini`""
  $script:Spawned.Add($daemon)
  for ($i = 0; ($i -lt 100) -and (-not [IO.File]::Exists("$($Case.Fx)\srv_$LocalPort.txt")); $i++) { Start-Sleep -Milliseconds 50 }
  return $daemon
}
function Start-CaseJava {
  param($Case, [string]$JarName)
  [void][IO.Directory]::CreateDirectory("$($Case.Dir)\tools\jdk\bin")
  if (-not [IO.File]::Exists("$($Case.Dir)\tools\jdk\bin\java.exe")) { [IO.File]::Copy($FakeExe, "$($Case.Dir)\tools\jdk\bin\java.exe") }
  $javaProc = Start-Quiet $Case "$($Case.Dir)\tools\jdk\bin\java.exe" "-jar $JarName"
  $script:Spawned.Add($javaProc)
  return $javaProc
}
# Only what this harness started.
function Stop-Spawned {
  foreach ($proc in $script:Spawned) { try { if (-not $proc.HasExited) { $proc.Kill(); [void]$proc.WaitForExit(10000) } } catch { } }
  $script:Spawned.Clear()
}
function Get-Access {
  param($Run, [string]$Name)
  foreach ($line in ($Run.Table -split "`n")) { $cells = $line -split '\|'; if (($cells.Count -eq 7) -and ($cells[2] -ceq $Name)) { return [int]$cells[4] } }
  return -99
}
# The files of the case with the password in them, but for the settings and the made-up login.
function Find-Secret {
  param($Case)
  foreach ($file in @(Get-ChildItem -LiteralPath $Case.Dir, $Case.Fx -Recurse -Force -File)) {
    if (@('Database.ini', 'login.txt') -contains $file.Name) { continue }
    if ((Read-Text $file.FullName).Contains($Secret)) { $file.Name }
  }
}

# The cases on one text of the step, one group or all (''); a list of (title, ok).
function Invoke-Cases {
  param([string]$StepText, [string]$Group)
  $found = New-Object 'System.Collections.Generic.List[object]'
  $note = { param($Title, $Ok) $found.Add([pscustomobject]@{ Title = $Title; Ok = [bool]$Ok }) }
  $want = { param($Name) (-not $Group) -or ($Group -eq $Name) }
  $refused = { param($Title, $Case, $Run, $Reason, $Before)
    & $note "$($Title): code 1, the last line of the log is SETUP 38 FAILED: $Reason (code $($Run.Code), '$($Run.End)')" (($Run.Code -eq 1) -and ($Run.End -cmatch ('^SETUP 38 FAILED: ' + [regex]::Escape($Reason) + '(:|$)')))
    & $note "$($Title): the characters as they were, no json" (($Run.Table -ceq $Before) -and (-not [IO.File]::Exists($Case.Json)) -and (-not [IO.File]::Exists("$($Case.Json).tmp"))) }
  $before = ($People -join "`n") + "`n"

  if (& $want 'list') {
    $case = New-MiniProject $StepText -Ctl 'warning'
    $run = Invoke-StepCopy $case '-List'
    & $note "-List: code 0, the last line is SETUP 38 FINISHED (code $($run.Code), '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 38 FINISHED'))
    $row = { param($Name, $Level, $Admin, $Banned) "{`"name`":`"$Name`",`"level`":$Level,`"admin`":$Admin,`"online`":false,`"banned`":$Banned}" }
    $wantRows = @((& $row 'Kain' 40 'false' 'false'), (& $row 'Boss' 78 'true' 'false'), (& $row 'Cheater' 5 'false' 'true'), (& $row 'Oldie' 20 'false' 'false'), (& $row $CyrName 1 'false' 'false'), (& $row 'Fan' 3 'false' 'false')) -join ','
    $shape = [regex]::Match($run.Json, '^\{"format":1,"at":(\d+),"characters":\[(.*)\]\}\z')
    & $note "the json by the letter: those who played last first, no bots (an account like aibotfan is a person), admin and banned in place ($($run.Json))" ($shape.Success -and ($shape.Groups[2].Value -ceq $wantRows))
    $age = if ($shape.Success) { [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() - [long]$shape.Groups[1].Value } else { -1 }
    & $note "at - unix milliseconds of now ($age ms ago)" (($age -ge 0) -and ($age -lt 60000))
    & $note 'the json has no BOM, no .tmp is left' ([IO.File]::Exists($case.Json) -and ([IO.File]::ReadAllBytes($case.Json)[0] -eq 0x7B) -and (-not [IO.File]::Exists("$($case.Json).tmp")))
    & $note 'the names of the accounts are not in the json, the log or on the screen' (-not (($run.Json + $run.Log + $run.Screen) -match 'player1|aibotfan|aibot_00'))
    & $note 'the characters are not touched' ($run.Table -ceq $before)
    $names = @(Find-Secret $case)
    & $note "the password is in no file and on no command line$(if ($names) { ": $($names -join ', ')" }); it came in MYSQL_PWD" (($names.Count -eq 0) -and (-not $run.Screen.Contains($Secret)) -and ($run.Calls -match '(?m)^mariadb\|\d+\|pwd\|'))
    & $note 'the statement is not on a command line' (-not ($run.Calls -match 'SELECT|accesslevel'))
    # No argument at all: the same; and an empty table.
    $case = New-MiniProject $StepText -Rows @('14|aibot_001|Botty|60|0|1|9000')
    $run = Invoke-StepCopy $case ''
    & $note "no arguments and no living people: FINISHED, an empty list ($($run.Json))" (($run.Code -eq 0) -and ($run.Json -match '^\{"format":1,"at":\d+,"characters":\[\]\}\z'))
    $case = New-MiniProject $StepText -Rows @('11|player1|Kain|40|0|0|3000')
    $run = Invoke-StepCopy $case ''
    & $note "one character: still a list ($($run.Json))" ($run.Json -match '"characters":\[\{"name":"Kain"[^\[\]]*\}\]\}\z')
  }

  if (& $want 'change') {
    $case = New-MiniProject $StepText
    $run = Invoke-StepCopy $case '-Give Kain'
    & $note "-Give Kain: FINISHED, accesslevel 100, nobody else changed, admin in the json at once (code $($run.Code), '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 38 FINISHED') -and ($run.Table -ceq $before.Replace('|Kain|40|0|', '|Kain|40|100|')) -and $run.Json.Contains('{"name":"Kain","level":40,"admin":true,'))
    $run = Invoke-StepCopy $case '-Take kain'
    & $note "-Take kain (other letters): 0 again, the table as before (code $($run.Code))" (($run.Code -eq 0) -and ($run.Table -ceq $before) -and $run.Json.Contains('{"name":"Kain","level":40,"admin":false,'))
    $run = Invoke-StepCopy $case '-Take Boss'
    & $note "-Take Boss (no account name): 0 (code $($run.Code))" (($run.Code -eq 0) -and ((Get-Access $run 'Boss') -eq 0))
    $run = Invoke-StepCopy $case '-Give Oldie'
    $run = Invoke-StepCopy $case '-Give Oldie'
    & $note "-Give twice: no failure (code $($run.Code))" (($run.Code -eq 0) -and ((Get-Access $run 'Oldie') -eq 100))
    & $note 'the password is in no file and on no command line' (@(Find-Secret $case).Count -eq 0)
    # A json that is there stays when the next run fails.
    $jsonBefore = $run.Json
    $run = Invoke-StepCopy $case '-Give Nobody'
    & $note 'a failure leaves the json of the last success' (($run.Code -eq 1) -and ($run.Json -ceq $jsonBefore))
    # The answer of the database is looked at again.
    $case = New-MiniProject $StepText -Ctl 'deaf'
    $run = Invoke-StepCopy $case '-Give Kain'
    & $refused 'a database that did not write' $case $run 'the database does not answer' $before
  }

  if (& $want 'who') {
    $case = New-MiniProject $StepText
    & $refused '-Give Nobody' $case (Invoke-StepCopy $case '-Give Nobody') 'no such character' $before
    & $refused '-Give of a bot' $case (Invoke-StepCopy $case '-Give Botty') 'no such character' $before
    & $refused '-Give of a banned one' $case (Invoke-StepCopy $case '-Give Cheater') 'the character is banned' $before
    & $refused '-Take of a banned one (0 would lift the ban)' $case (Invoke-StepCopy $case '-Take Cheater') 'the character is banned' $before
  }

  if (& $want 'game') {
    foreach ($mark in 1, 2) {
      $rows = @($People | ForEach-Object { $_.Replace('|Kain|40|0|0|', "|Kain|40|0|$mark|") })
      $case = New-MiniProject $StepText -Rows $rows
      & $refused "online $mark in the database of Windows" $case (Invoke-StepCopy $case '-Give Kain') 'the character is in the game' (($rows -join "`n") + "`n")
      $run = Invoke-StepCopy $case '-List'
      & $note "online $mark is online in the list" ($run.Json.Contains('{"name":"Kain","level":40,"admin":false,"online":true,"banned":false}'))
    }
    $case = New-MiniProject $StepText -Ctl 'enters'
    $run = Invoke-StepCopy $case '-Give Kain'
    & $refused 'the player enters the game after the look' $case $run 'the character is in the game' $before.Replace('|Kain|40|0|0|', '|Kain|40|0|1|')
  }

  if (& $want 'local') {
    $rows = @($People | ForEach-Object { $_.Replace('|Kain|40|0|0|', '|Kain|40|0|1|') })
    $marked = ($rows -join "`n") + "`n"
    # The server does not run, the mark is left by a crash; the database is started and stopped again.
    $case = New-MiniProject $StepText -Local -Rows $rows
    $run = Invoke-StepCopy $case '-Give Kain'
    & $note "the database of the folder does not run, no server: started, the old mark is no refusal, given (code $($run.Code), '$($run.End)')" (($run.Code -eq 0) -and ($run.Table -ceq $marked.Replace('|Kain|40|0|1|', '|Kain|40|100|1|')) -and ($run.Calls -match '(?m)^mariadbd\|'))
    & $note 'online is false in its list' ($run.Json.Contains('{"name":"Kain","level":40,"admin":true,"online":false,"banned":false}'))
    & $note 'it is stopped again by itself, the lock is free' ((-not [IO.File]::Exists("$($case.Fx)\srv_$LocalPort.txt")) -and ($run.Log -match 'stopped by itself') -and ($run.Log -notmatch 'hard stop'))
    & $note 'the password is in no file and on no command line' (@(Find-Secret $case).Count -eq 0)
    & $refused 'a refusal after the start' $(Remove-Item -LiteralPath $case.Json -Force -ErrorAction SilentlyContinue; $case) (Invoke-StepCopy $case '-Give Nobody') 'no such character' $run.Table
    & $note 'stopped again after a refusal too' (-not [IO.File]::Exists("$($case.Fx)\srv_$LocalPort.txt"))

    # It runs already: left running.
    $case = New-MiniProject $StepText -Local -Rows $rows
    $daemon = Start-CaseDb $case
    $run = Invoke-StepCopy $case '-List'
    & $note "it runs already: FINISHED and left running (code $($run.Code))" (($run.Code -eq 0) -and (-not $daemon.HasExited) -and (@($run.Calls -split "`n" | Where-Object { $_ -like 'mariadbd|*' }).Count -eq 1))
    # Only the login server: the characters are not in a game.
    [void](Start-CaseJava $case 'LoginServer.jar')
    $run = Invoke-StepCopy $case '-Give Kain'
    & $note "only the login server of the folder runs: the mark is old, given (code $($run.Code), '$($run.End)')" (($run.Code -eq 0) -and ((Get-Access $run 'Kain') -eq 100))
    Write-Text $case.Table $marked
    Remove-Item -LiteralPath $case.Json -Force -ErrorAction SilentlyContinue
    [void](Start-CaseJava $case 'GameServer.jar')
    & $refused 'the game server of the folder runs' $case (Invoke-StepCopy $case '-Give Kain') 'the character is in the game' $marked
    $run = Invoke-StepCopy $case '-Give Oldie'
    & $note "with the game server running, a character out of the game: given; online of the other is true (code $($run.Code))" (($run.Code -eq 0) -and ((Get-Access $run 'Oldie') -eq 100) -and $run.Json.Contains('{"name":"Kain","level":40,"admin":false,"online":true,"banned":false}') -and (-not $daemon.HasExited))
    Stop-Spawned
    Stop-LeftDb

    # Its port is taken by another program.
    $case = New-MiniProject $StepText -Local
    $other = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, $LocalPort)
    $other.Start()
    try { $run = Invoke-StepCopy $case '-List' } finally { $other.Stop() }
    & $refused 'the port of the local database is taken' $case $run 'the database does not answer' $before
    $case = New-MiniProject $StepText -Local
    Write-Text "$($case.Dir)\database\local_db.json" '{"format":1,"state":"creating","version":"12.3.4"}'
    & $refused 'the local database is not made to the end' $case (Invoke-StepCopy $case '-List') 'the server is not set up' $before
    $case = New-MiniProject $StepText -Local
    [IO.File]::Delete("$($case.Dir)\tools\mariadb\bin\mariadb.exe")
    & $refused 'no client in the folder' $case (Invoke-StepCopy $case '-List') 'the server is not set up' $before
  }

  if (& $want 'broken') {
    $case = New-MiniProject $StepText
    [IO.File]::Delete("$($case.Fx)\srv_$SysPort.txt")
    & $refused 'no database on the port' $case (Invoke-StepCopy $case '-List') 'the database does not answer' $before
    $case = New-MiniProject $StepText
    Write-Text (Join-Path $case.Fx 'data\login.txt') 'l2bot=another'
    $run = Invoke-StepCopy $case '-List'
    & $refused 'a wrong password' $case $run 'the database does not answer' $before
    & $note 'the words of the client are in the reason, the password is not' ($run.End.Contains('1045') -and (@(Find-Secret $case).Count -eq 0))
    $case = New-MiniProject $StepText -Ctl 'badrow'
    & $refused 'a row that cannot be read is not lost without a word' $case (Invoke-StepCopy $case '-List') 'the database does not answer' $before
    $case = New-MiniProject $StepText -Ctl 'notable'
    & $refused 'a database without tables' $case (Invoke-StepCopy $case '-List') 'the server is not set up' $before
    foreach ($bad in @(@('no settings of the game server', $null), @('the settings without a line URL', "Login = l2bot`r`nPassword = $Secret`r`n"), @('the settings without a line Login', "URL = jdbc:mysql://localhost:$SysPort/l2test`r`n"), @('another name of the database', (Get-Settings $SysPort).Replace('/l2test', '/l2none')))) {
      $case = New-MiniProject $StepText
      $settings = Join-Path $case.Dir 'server\game\config\Database.ini'
      if ($null -eq $bad[1]) { [IO.File]::Delete($settings) } else { Write-Text $settings $bad[1] }
      & $refused $bad[0] $case (Invoke-StepCopy $case '-List') 'the server is not set up' $before
    }
    $case = New-MiniProject $StepText
    [IO.File]::Delete("$($case.Dir)\setup\32_local_db_lib.ps1")
    & $refused 'a file of the setup folder is missing' $case (Invoke-StepCopy $case '-List') 'the server is not set up' $before
    $case = New-MiniProject $StepText
    Write-Text "$($case.Dir)\setup\19_find_mariadb.ps1" 'function Get-L2MariaDb { }'
    & $refused 'no client on this PC' $case (Invoke-StepCopy $case '-List') 'the database does not answer' $before
  }

  if (& $want 'names') {
    $case = New-MiniProject $StepText
    foreach ($bad in @('-Give ""', '-Give "Kain''; DROP TABLE characters; --"', '-Give "Ka in"', '-Give Kain%', '-Give Ka_in', "-Give $CyrName", ('-Give ' + 'a' * 36), '-Take ""', '-Give Kain -Take Boss', '-List -Give Kain', '-Give Kain Boss', 'Kain')) {
      $run = Invoke-StepCopy $case $bad
      & $refused "'$bad'" $case $run 'the name is not a character name' $before
      & $note "'$bad': the database was not asked" (-not $run.Calls)
    }
    $run = Invoke-StepCopy $case ('-Give ' + 'a' * 35)
    & $note "35 letters are a name: '$($run.End)'" ($run.End -clike 'SETUP 38 FAILED: no such character*')
  }

  if (& $want 'locks') {
    $case = New-MiniProject $StepText
    Write-Text $case.Log 'the log of the running one'
    $held = New-Object IO.FileStream("$($case.Logs)\$StepName.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    try { $run = Invoke-StepCopy $case '-Give Kain' } finally { $held.Dispose() }
    & $note "a second run: code 1, 'step 38 already runs' on the screen, the log of the running one untouched (code $($run.Code))" (($run.Code -eq 1) -and $run.Screen.Contains('SETUP 38 FAILED: step 38 already runs:') -and ($run.Log -ceq 'the log of the running one') -and (-not $run.Calls) -and ($run.Table -ceq $before))
    foreach ($lockName in '09_build_bots.lock', '23_update.lock', '35_world_reset.lock', '32_local_db.lock') {
      $case = New-MiniProject $StepText
      $held = New-Object IO.FileStream("$($case.Logs)\$lockName", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
      try { $run = Invoke-StepCopy $case '-Give Kain' } finally { $held.Dispose() }
      & $refused "$lockName is held" $case $run 'the project is being set up' $before
      & $note "$lockName is named in the reason, the database was not asked" ($run.End.Contains($lockName) -and (-not $run.Calls))
      $run = Invoke-StepCopy $case '-Give Kain'
      & $note "$lockName is there but free: given (code $($run.Code))" (($run.Code -eq 0) -and ((Get-Access $run 'Kain') -eq 100))
    }
    $case = New-MiniProject $StepText
    Write-Text "$($case.Logs)\35_world_reset_pending.txt" 'x'
    & $refused 'a new world that is not finished' $case (Invoke-StepCopy $case '-List') 'the project is being set up' $before
  }

  if (& $want 'client') {
    # Two clients of this PC: the one of the port is too old for the letters of the names - the newer one asks.
    $case = New-MiniProject $StepText
    [void][IO.Directory]::CreateDirectory("$($case.Fx)\old")
    [IO.File]::Copy($FakeExe, "$($case.Fx)\old\mariadb.exe")
    Write-Text "$($case.Dir)\setup\19_find_mariadb.ps1" "function Get-L2MariaDb { [pscustomobject]@{ Client = '$($case.Fx)\old\mariadb.exe'; Port = $SysPort; Recommended = `$false; TooOld = `$true }; [pscustomobject]@{ Client = '$($case.Fx)\sys\mariadb.exe'; Port = 1; Recommended = `$true; TooOld = `$false } }`r`n"
    $run = Invoke-StepCopy $case '-List'
    & $note "a client that is too old is not used (code $($run.Code))" (($run.Code -eq 0) -and ($run.Calls -notmatch '\\old\\'))
  }

  if (& $want 'bat') {
    $case = New-MiniProject $StepText
    [IO.File]::Copy((Join-Path $SetupSrc "$StepName.bat"), "$($case.Dir)\setup\$StepName.bat")
    foreach ($try in @(@('', 'FINISHED', 0), @(' -Give Kain', 'FINISHED', 100), @(' -Give Nobody', 'FAILED', 100), @(' -Take Kain', 'FINISHED', 0))) {
      $doFile = "$($case.Dir)\do.cmd"
      Write-Text $doFile "@call `"%~dp0setup\$StepName.bat`"$($try[0]) <nul`r`n"
      $proc = Start-Quiet $case "$env:SystemRoot\System32\cmd.exe" "/c `"$doFile`""
      $errTask = $proc.StandardError.ReadToEndAsync()
      $screen = $proc.StandardOutput.ReadToEnd() + $errTask.Result
      $proc.WaitForExit()
      $run = Get-Result $case $proc.ExitCode $screen
      & $note "the .bat$($try[0]): ==== $($try[1]), accesslevel of Kain $($try[2])" ($screen.Contains("==== $($try[1])") -and ((Get-Access $run 'Kain') -eq $try[2]))
    }
  }
  return $found
}

try {
  Add-Type -TypeDefinition $fakeSource -OutputAssembly $FakeExe -OutputType ConsoleApplication -ReferencedAssemblies 'System.dll', 'System.Core.dll'
  $StepSrc = Join-Path $SetupSrc "$StepName.ps1"
  $stepSource = [IO.File]::ReadAllText($StepSrc) -replace '\r?\n', "`r`n"

  '== The text of the step'
  Check 'the step and its .bat: ASCII only, no BOM' (-not (@([IO.File]::ReadAllBytes($StepSrc)) + @([IO.File]::ReadAllBytes((Join-Path $SetupSrc "$StepName.bat"))) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  Check 'no Read-Host' (-not $stepSource.Contains('Read-Host'))
  $tokens = $null
  $parseErrors = $null
  $tree = [Management.Automation.Language.Parser]::ParseInput($stepSource, [ref]$tokens, [ref]$parseErrors)
  Check "parses ($($parseErrors.Count) errors)" ($parseErrors.Count -eq 0)
  $catches = @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.CatchClauseAst] }, $true) | Where-Object { $_.Body.Extent.Text.Contains('FAILED') })
  $notExit = @($catches | Where-Object { $last = @($_.Body.Statements) | Select-Object -Last 1; -not ($last -and ($last.Extent.Text -match '^exit\s+1$')) })
  Check "every catch that writes FAILED ends with exit 1 ($($catches.Count))" (($catches.Count -ge 1) -and ($notExit.Count -eq 0))
  $spellings = @{}
  foreach ($varNode in @($tree.FindAll({ param($node) $node -is [Management.Automation.Language.VariableExpressionAst] }, $true))) {
    $varName = $varNode.VariablePath.UserPath -replace '^script:', ''
    $lower = $varName.ToLowerInvariant()
    if (-not $spellings.ContainsKey($lower)) { $spellings[$lower] = New-Object 'System.Collections.Generic.HashSet[string]' }
    [void]$spellings[$lower].Add($varName)
  }
  $clashes = @($spellings.Keys | Where-Object { $spellings[$_].Count -gt 1 } | ForEach-Object { ($spellings[$_] | Sort-Object) -join '/' })
  Check "no name with two spellings$(if ($clashes) { ': ' + ($clashes -join ', ') })" ($clashes.Count -eq 0)
  # The reasons: a copy of the contract with the launcher.
  $reasons = @('the character is in the game', 'no such character', 'the character is banned', 'the name is not a character name', 'the database does not answer', 'the server is not set up', 'step 38 already runs', 'the project is being set up')
  $whyText = [regex]::Match($stepSource, '(?s)\$Why = @\{(.*?)\n\}').Groups[1].Value
  $given = @([regex]::Matches($whyText, "= '([^']*)'") | ForEach-Object { $_.Groups[1].Value })
  Check "the reasons are the 8 of the contract, by the letter ($($given.Count))" ((($given | Sort-Object) -join '|') -ceq (($reasons | Sort-Object) -join '|'))
  $urlReader = { param($FileName)
    $fileTree = [Management.Automation.Language.Parser]::ParseFile((Join-Path $SetupSrc $FileName), [ref]$null, [ref]$null)
    $node = $fileTree.Find({ param($one) ($one -is [Management.Automation.Language.FunctionDefinitionAst]) -and ($one.Name -eq 'Get-L2DbUrl') }, $true)
    if ($node) { $node.Extent.Text -replace '\r?\n', "`n" } else { "none in $FileName" } }
  Check 'the address of the database is read as step 05 reads it (the same function)' ((& $urlReader '05_admin.ps1') -ceq (& $urlReader "$StepName.ps1"))
  $botPrefix = [regex]::Match([IO.File]::ReadAllText((Join-Path $ProjectRoot 'src\aibots\AiBot.java')), 'ACCOUNT_PREFIX = "([^"]+)"').Groups[1].Value
  Check "the accounts of the bots begin as in AiBot.ACCOUNT_PREFIX ($botPrefix)" ($botPrefix -and $stepSource.Contains("`$BotAccount    = '$botPrefix'"))

  '== Runs of the step'
  foreach ($result in (Invoke-Cases $stepSource '')) { Check $result.Title $result.Ok }

  '== Mutants: each must fail at least one check of its group'
  $mutants = @(
    @('the bots are in the list', 'list', " WHERE LEFT(COALESCE(account_name, ''), `$(`$BotAccount.Length)) <> '`$BotAccount'", ''),
    @('no order', 'list', ' ORDER BY lastAccess DESC, charId', ''),
    @('the json with a BOM', 'list', '$jsonBytes = $NoBom.GetBytes(', '$jsonBytes = [byte[]](0xEF, 0xBB, 0xBF) + $NoBom.GetBytes('),
    @('the password on the command line', 'list', "'--batch', '--skip-column-names'", "`"--password=`$(`$target.Secret)`", '--batch', '--skip-column-names'"),
    @('the settings file of the user is read', 'list', "@('--no-defaults', '--protocol=tcp'", "@('--protocol=tcp'"),
    @('the answer of the database is believed', 'change', 'if ($character.Access -ne $newLevel) {', 'if ($false) {'),
    @('a ban does not matter', 'who', 'if ($character.Access -lt 0) { throw', 'if ($false) { throw'),
    @('only online 1 is in the game', 'game', 'if ($marksHold -and ($character.Online -ne 0)) { throw', 'if ($marksHold -and ($character.Online -eq 1)) { throw'),
    @('UPDATE does not look at online', 'game', "if (`$marksHold) { ' AND COALESCE(online, 0) = 0' } else { '' }", "''"),
    @('an old mark is believed', 'local', 'if (-not $target.Local) { return $true }', 'return $true'),
    @('no mark is believed in the database of the folder', 'local', 'return ((@($servers.Own).Count + @($servers.Maybe).Count) -gt 0)', 'return $false'),
    @('the login server counts as the game', 'local', "Where-Object { `"`$(`$_.CommandLine)`" -notmatch '(?i)LoginServer\.jar' }", 'Where-Object { $_ }'),
    @('the started database is left running', 'local', 'if ($startedHere) { Stop-OwnDb $target }', ''),
    @('a running database is stopped', 'local', '$startedHere = (@(Find-L2LocalDbProcess $Root).Count -eq 0)', '$startedHere = $true'),
    @('a row that cannot be read is dropped', 'broken', "if (`$line -match '\t.*\t.*\t') { throw", 'if ($false) { throw'),
    @('any name', 'names', "if (`$person -notmatch '^[A-Za-z0-9]{1,35}\z') { throw", 'if ($false) { throw'),
    @('two orders at once', 'names', 'if ($asked.Count -gt 1) { throw', 'if ($false) { throw'),
    @('the words that are not understood are dropped', 'names', 'if (@($Unknown | Where-Object { $_ }).Count -gt 0) { throw', 'if ($false) { throw'),
    @('a second run goes on', 'locks', "if (`$lockState -eq 'busy') {", 'if ($false) {'),
    @('the other steps are not looked at', 'locks', '    Assert-NobodyWorks', '    '),
    @('the lock of the local database is not looked at', 'locks', 'if (-not $lockTry.Lock) { throw', 'if ($false) { throw'),
    @('the old client is taken', 'client', 'if ($chosen.TooOld) {', 'if ($false) {')
  )
  foreach ($mutant in $mutants) {
    $count = ([regex]::Matches($stepSource, [regex]::Escape($mutant[2]))).Count
    if ($count -ne 1) { Check "mutant '$($mutant[0])': its place is in the step once (found $count)" $false; continue }
    $failedHere = @(Invoke-Cases $stepSource.Replace($mutant[2], $mutant[3]) $mutant[1] | Where-Object { -not $_.Ok })
    Stop-Spawned
    Check "mutant '$($mutant[0])' caught by $($failedHere.Count) checks of '$($mutant[1])'" ($failedHere.Count -gt 0)
    Stop-LeftDb
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message) ($($_.InvocationInfo.ScriptLineNumber))" $false
} finally {
  Stop-Spawned
  Stop-LeftDb
  for ($i = 0; $i -lt 20; $i++) { try { [IO.Directory]::Delete($TempRoot, $true); break } catch { if ($i -eq 19) { "  (could not remove $TempRoot - $($_.Exception.Message))" } else { Start-Sleep -Milliseconds 250 } } }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "ADMIN RIGHTS STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"ADMIN RIGHTS STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
