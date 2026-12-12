# Harness of step 27 (setup\27_python.ps1, setup\27_python_find.ps1) and of the Python part of step 12 (10.12, owner's quiz and the
# architect's note): real runs of the steps on temporary folders, never with the real installer and never on this project.
#  - Fakes built here with Add-Type -OutputAssembly (ConsoleApplication):
#      fake_installer.exe - writes its command line (fake_calls.txt) and its arguments (fake_args.txt) next to itself, the file of /log,
#        the record of step 27 as it saw it at its start (fake_seen_state.txt); by fake_mode.txt next to it: ok, ok:<code>,
#        part:<code>, code:<code>, hang (sleeps fake_hang_ms.txt ms, then ok, then fake_done.txt), ok_no_python, wrong_version,
#        child (starts itself as "/linger <fake_child_ms.txt>" - a child that inherits its handles, the stdout pipe too, and lives
#        longer than it; its pid in fake_child_pid.txt - then ok at once);
#        ok puts payload_python.exe into TargetDir as python.exe (+ python.exe.cfg, version 3 15 3); /uninstall removes them
#        (exit code from fake_uninstall_mode.txt);
#      fake_python.exe - by <exe>.cfg (version=, exe=, import_exit=, sleep_ms=): -c prints the version and sys.executable,
#        --version prints "Python x.y.z", anything else plays kb\tools\l2db_import.py (writes <kb>\l2db_quests.json); each run is a
#        line in <exe>.runs.
#    Neither touches the registry or PATH.
#  - Every step run gets all the substitutes (-InstallerUrl a local path or file://, -InstallerSha256 / -InstallerBytes of the fake,
#    -TargetDir with a space and Cyrillic letters, -StateFile, -InstallerDir, -LogFile, -VenvDir, -RegistryRoots a stand-in folder)
#    and PATH of its process = the folders of the case + System32; the harness refuses to start step 27 with an http(s) / ftp address.
#  - A fix is proven by a "mutant": a step copy with that fix taken back - the check that passes on the step must fail on it.
# -TempRoot must be absent or empty and outside any project tree (no CLAUDE.md in it or above); when nothing failed only what this
# run made is removed, otherwise everything is kept for a look.
# Result: ALL OK, N (exit 0); FAILED k of N (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\PythonStepTest.ps1 -TempRoot <folder>
param([Parameter(Mandatory)][string]$TempRoot)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $Root 'setup\27_python.ps1'
$FindSrc = Join-Path $Root 'setup\27_python_find.ps1'
$Step12Src = Join-Path $Root 'setup\12_l2db_import.ps1'
$RecordSrc = Join-Path $Root 'setup\09_build_record.ps1'
$Utf8 = New-Object System.Text.UTF8Encoding($false)
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
$refusal = $null
$probe = $TempRoot
while ($probe -and (-not $refusal)) {
  if ([IO.File]::Exists((Join-Path $probe 'CLAUDE.md'))) { $refusal = "it is inside a project tree ($probe has CLAUDE.md)" }
  $probe = Split-Path -Parent $probe
}
if ((-not $refusal) -and (($TempRoot -ieq $Root) -or $TempRoot.StartsWith($Root + '\', [StringComparison]::OrdinalIgnoreCase))) { $refusal = "it is inside this project ($Root)" }
if ((-not $refusal) -and [IO.File]::Exists($TempRoot)) { $refusal = 'it is a file' }
if ((-not $refusal) -and [IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0)) { $refusal = 'it is not empty' }
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal; give a new or empty folder outside the project. Nothing was done."; exit 1 }
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
[void][IO.Directory]::CreateDirectory($TempRoot)
# Cyrillic letters without putting them in this ASCII file: "Imya", "Fam".
$CyrA = -join @([char]0x0418, [char]0x043C, [char]0x044F)
$CyrB = -join @([char]0x0424, [char]0x0430, [char]0x043C)
$BasePath = @((Join-Path $env:SystemRoot 'System32'), (Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0'), (Join-Path $env:SystemRoot 'System32\Wbem'))
$MySid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$script:Started = New-Object 'System.Collections.Generic.List[object]'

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
  return ([IO.File]::ReadAllText($FilePath)).TrimStart([char]0xFEFF).Replace("`r`n", "`n")
}
function Get-Sha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash([IO.File]::ReadAllBytes($FilePath)) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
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
function Get-Body {
  param([string]$ScriptText, [string]$FunctionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $null }
  $fn = $ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $FunctionName) }, $true) | Select-Object -First 1
  if (-not $fn) { return $null }
  return $fn
}

# ---- the fakes ----
$Bin = Join-Path $TempRoot 'bin'
[void][IO.Directory]::CreateDirectory($Bin)
$installerSource = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
public static class L2FakePyInstaller {
  static string Here;
  static UTF8Encoding U = new UTF8Encoding(false);
  static string Read(string name, string fallback) {
    string p = Path.Combine(Here, name);
    return File.Exists(p) ? File.ReadAllText(p, Encoding.UTF8).Trim() : fallback;
  }
  static void Put(string target, string version) {
    Directory.CreateDirectory(target);
    File.Copy(Path.Combine(Here, "payload_python.exe"), Path.Combine(target, "python.exe"), true);
    File.WriteAllText(Path.Combine(target, "python.exe.cfg"), "version=" + version + "\n", U);
    File.WriteAllText(Path.Combine(Here, "fake_target.txt"), target, U);
  }
  public static int Main(string[] args) {
    if (args.Length == 2 && args[0] == "/linger") { Thread.Sleep(int.Parse(args[1])); return 0; }
    string self = Process.GetCurrentProcess().MainModule.FileName;
    Here = Path.GetDirectoryName(self);
    File.AppendAllText(Path.Combine(Here, "fake_calls.txt"), Environment.CommandLine + "\n", U);
    File.WriteAllText(Path.Combine(Here, "fake_args.txt"), string.Join("\n", args), U);
    File.WriteAllText(Path.Combine(Here, "fake_pid.txt"), Process.GetCurrentProcess().Id.ToString(), U);
    string statePath = Read("fake_state_path.txt", "");
    if (statePath.Length > 0) File.WriteAllText(Path.Combine(Here, "fake_seen_state.txt"), File.Exists(statePath) ? File.ReadAllText(statePath, Encoding.UTF8) : "<none>", U);
    for (int i = 0; i + 1 < args.Length; i++) { if (args[i] == "/log") File.WriteAllText(args[i + 1], "fake installer log: " + Environment.CommandLine + "\n", U); }
    string target = null;
    foreach (string a in args) { if (a.StartsWith("TargetDir=")) target = a.Substring(10); }
    if (Array.IndexOf(args, "/uninstall") >= 0) {
      int code = int.Parse(Read("fake_uninstall_mode.txt", "0"));
      string t = Read("fake_target.txt", "");
      if (code == 0 && t.Length > 0) {
        foreach (string n in new string[] { "python.exe", "python.exe.cfg", "python.exe.runs" }) { string f = Path.Combine(t, n); if (File.Exists(f)) File.Delete(f); }
      }
      return code;
    }
    string mode = Read("fake_mode.txt", "ok");
    if (mode == "hang") { Thread.Sleep(int.Parse(Read("fake_hang_ms.txt", "8000"))); Put(target, "3 15 3"); File.WriteAllText(Path.Combine(Here, "fake_done.txt"), "done", U); return 0; }
    if (mode == "ok") { Put(target, "3 15 3"); return 0; }
    if (mode == "child") {
      ProcessStartInfo kidInfo = new ProcessStartInfo(self, "/linger " + Read("fake_child_ms.txt", "20000"));
      kidInfo.UseShellExecute = false;
      kidInfo.CreateNoWindow = true;
      Process kid = Process.Start(kidInfo);
      File.WriteAllText(Path.Combine(Here, "fake_child_pid.txt"), kid.Id.ToString(), U);
      if (target != null) Put(target, "3 15 3");
      return 0;
    }
    if (mode == "ok_no_python") return 0;
    if (mode == "wrong_version") { Put(target, "3 15 2"); return 0; }
    if (mode.StartsWith("ok:")) { Put(target, "3 15 3"); return int.Parse(mode.Substring(3)); }
    if (mode.StartsWith("part:")) { Put(target, "3 15 3"); return int.Parse(mode.Substring(5)); }
    if (mode.StartsWith("code:")) return int.Parse(mode.Substring(5));
    return 99;
  }
}
'@
$pythonSource = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
public static class L2FakePython {
  public static int Main(string[] args) {
    UTF8Encoding u = new UTF8Encoding(false);
    string self = Process.GetCurrentProcess().MainModule.FileName;
    File.AppendAllText(self + ".runs", string.Join("|", args) + "\n", u);
    string cfg = self + ".cfg";
    if (!File.Exists(cfg)) return 9;
    string version = null; string exe = self; int importExit = 0; int sleepMs = 0;
    foreach (string line in File.ReadAllLines(cfg, Encoding.UTF8)) {
      int eq = line.IndexOf('=');
      if (eq < 0) continue;
      string k = line.Substring(0, eq).Trim(); string v = line.Substring(eq + 1).Trim();
      if (k == "version") version = v; else if (k == "exe") exe = v; else if (k == "import_exit") importExit = int.Parse(v); else if (k == "sleep_ms") sleepMs = int.Parse(v);
    }
    if (sleepMs > 0) Thread.Sleep(sleepMs);
    Stream o = Console.OpenStandardOutput();
    byte[] b;
    if (Array.IndexOf(args, "-c") >= 0) {
      if (version == null) return 1;
      b = u.GetBytes(version + "\n" + exe + "\n"); o.Write(b, 0, b.Length); o.Flush(); return 0;
    }
    if (args.Length == 1 && args[0] == "--version") {
      if (version == null) return 1;
      b = u.GetBytes("Python " + version.Replace(' ', '.') + "\n"); o.Write(b, 0, b.Length); o.Flush(); return 0;
    }
    int kb = Array.IndexOf(args, "--kb");
    if (kb >= 0 && kb + 1 < args.Length) File.WriteAllText(Path.Combine(args[kb + 1], "l2db_quests.json"), "{\"exit\": " + importExit + "}", u);
    b = u.GetBytes("fake python: import exit " + importExit + "\n"); o.Write(b, 0, b.Length); o.Flush();
    return importExit;
  }
}
'@
$FakeInstaller = Join-Path $Bin 'fake_installer.exe'
$FakePython = Join-Path $Bin 'fake_python.exe'
Add-Type -TypeDefinition $installerSource -OutputAssembly $FakeInstaller -OutputType ConsoleApplication
Add-Type -TypeDefinition $pythonSource -OutputAssembly $FakePython -OutputType ConsoleApplication
$FakeSha = Get-Sha $FakeInstaller
$FakeBytes = (New-Object IO.FileInfo($FakeInstaller)).Length
"== Fakes: fake_installer.exe $FakeBytes bytes, SHA-256 $FakeSha; fake_python.exe"
$baseHits = @($BasePath | ForEach-Object { foreach ($leaf in 'python.exe', 'py.exe', 'python3.exe') { $hit = Join-Path $_ $leaf; if ([IO.File]::Exists($hit)) { $hit } } })
Check "the base PATH of the step processes (System32, WindowsPowerShell, Wbem) has no python / py$(if ($baseHits) { ': ' + ($baseHits -join ', ') })" ($baseHits.Count -eq 0)
if ($baseHits.Count -gt 0) { "FAILED - the harness cannot control what the steps find"; exit 1 }

function Set-FakePython {
  param([string]$Folder, [string]$Version, [string]$ExeName = 'python.exe', [string]$More = '')
  [void][IO.Directory]::CreateDirectory($Folder)
  $exeAt = Join-Path $Folder $ExeName
  Copy-Item -LiteralPath $FakePython -Destination $exeAt -Force
  Write-Text ($exeAt + '.cfg') ("version=$Version`n" + $More)
  return $exeAt
}

# A case: a project copy (setup\27_python.ps1, 27_python_find.ps1), the installer folder with the payload and the mode, the target.
function New-PyCase {
  param([string]$Name, [string]$Mode = 'ok')
  $caseDir = Join-Path $TempRoot $Name
  $setupDir = Join-Path $caseDir 'proj\setup'
  [void][IO.Directory]::CreateDirectory($setupDir)
  Copy-Item -LiteralPath $StepSrc -Destination (Join-Path $setupDir '27_python.ps1')
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $setupDir '27_python_find.ps1')
  $instDir = Join-Path $caseDir 'inst'
  [void][IO.Directory]::CreateDirectory($instDir)
  Copy-Item -LiteralPath $FakePython -Destination (Join-Path $instDir 'payload_python.exe')
  $stateAt = Join-Path $caseDir 'state\27_python_state.json'
  Write-Text (Join-Path $instDir 'fake_mode.txt') $Mode
  Write-Text (Join-Path $instDir 'fake_state_path.txt') $stateAt
  $pathDir = Join-Path $caseDir 'path'
  [void][IO.Directory]::CreateDirectory($pathDir)
  $regDir = Join-Path $caseDir 'reg'
  [void][IO.Directory]::CreateDirectory($regDir)
  return [pscustomobject]@{ Dir = $caseDir; Step = (Join-Path $setupDir '27_python.ps1'); Find = (Join-Path $setupDir '27_python_find.ps1'); Inst = $instDir
    Target = (Join-Path $caseDir "Program Files $CyrA\Python315"); State = $stateAt; Log = (Join-Path $caseDir 'logs\27_python.log'); LogDir = (Join-Path $caseDir 'logs')
    Venv = (Join-Path $caseDir 'venv'); Reg = $regDir; PathDirs = @($pathDir); PathDir = $pathDir; Timeout = 60
    Installer = (Join-Path $instDir 'python-3.15.3-amd64.exe') }
}
# Refuses a real download: only a local path or file:// goes to step 27.
function Assert-LocalUrl {
  param([string]$Url)
  if ($Url -match '^\s*(?i)(https?|ftp)://') { throw "REFUSED: the harness never starts step 27 with the address $Url (a real download)" }
  if (-not $Url) { throw 'REFUSED: no -InstallerUrl - step 27 would take the python.org address' }
}
# Runs a script in powershell.exe as the .bat does, no window, PATH of the process = $PathDirs + System32; the exit code.
function Invoke-Ps {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [string[]]$PathDirs, [string]$HomeDir = '')
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = (@(@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ScriptPath) + @($ScriptArgs) | ForEach-Object { ConvertTo-Arg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.EnvironmentVariables['PATH'] = ((@($PathDirs) + $BasePath) -join ';')
  if ($HomeDir) { $info.EnvironmentVariables['USERPROFILE'] = $HomeDir }
  $proc = [Diagnostics.Process]::Start($info)
  if (-not $proc.WaitForExit(240000)) { try { $proc.Kill() } catch { }; return -1 }
  return $proc.ExitCode
}
# The same as Invoke-Ps, the output of the script read: @{ Code; Out } (stdout and stderr).
function Invoke-PsOut {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [string[]]$PathDirs)
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $PsExe
  $info.Arguments = (@(@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ScriptPath) + @($ScriptArgs) | ForEach-Object { ConvertTo-Arg $_ }) -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.EnvironmentVariables['PATH'] = ((@($PathDirs) + $BasePath) -join ';')
  $proc = [Diagnostics.Process]::Start($info)
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  $errTask = $proc.StandardError.ReadToEndAsync()
  if (-not $proc.WaitForExit(240000)) { try { $proc.Kill() } catch { }; return @{ Code = -1; Out = '' } }
  if (-not [Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 20000)) { return @{ Code = $proc.ExitCode; Out = '' } }
  return @{ Code = $proc.ExitCode; Out = ($outTask.Result + $errTask.Result) }
}
function Get-Step27Args {
  param($Case, [string[]]$Extra, [string]$Url, [string]$Sha, [long]$Bytes)
  Assert-LocalUrl $Url
  return (@('-InstallerUrl', $Url, '-InstallerSha256', $Sha, '-InstallerBytes', "$Bytes", '-TargetDir', $Case.Target, '-StateFile', $Case.State,
    '-InstallerDir', $Case.Inst, '-LogFile', $Case.Log, '-TimeoutSec', "$($Case.Timeout)", '-PythonCommand', 'python', '-LauncherCommand', 'py',
    '-VenvDir', $Case.Venv, '-RegistryRoots', $Case.Reg) + @($Extra))
}
function Invoke-Step27 {
  param($Case, [string[]]$Extra = @(), [string]$Url = $FakeInstaller, [string]$Sha = $FakeSha, [long]$Bytes = $FakeBytes)
  $stepArgs = Get-Step27Args $Case $Extra $Url $Sha $Bytes
  $stepCode = Invoke-Ps $Case.Step $stepArgs $Case.PathDirs
  $logText = Read-Text $Case.Log
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 27 ' }) | Select-Object -Last 1
  return @{ Code = $stepCode; End = "$endLine"; Log = $logText }
}
function Get-Calls { param($Case) return ,@((Read-Text (Join-Path $Case.Inst 'fake_calls.txt')).Split("`n") | Where-Object { $_ }) }
function Read-State {
  param($Case)
  if (-not [IO.File]::Exists($Case.State)) { return $null }
  return (ConvertFrom-Json (Read-Text $Case.State))
}
function Write-State {
  param($Case, [string]$StateName, [string]$Sid, [string]$Version = '3.15.3')
  $table = [ordered]@{ format = 1; state = $StateName; version = $Version; target_dir = $Case.Target; installer = $Case.Installer; sha256 = $FakeSha; url = $FakeInstaller
    user_sid = $Sid; installer_pid = 0; started_utc = '2026-12-10T00:00:00Z'; finished_utc = $null; exit_code = $null; user_path_before = '' }
  Write-Text $Case.State (ConvertTo-Json -InputObject $table)
}
# A step copy with a fix taken back: $Pairs - old text, new text, ...; each old text must be in the source exactly once.
function Set-Mutant {
  param([string]$SourceFile, [string]$CopyFile, [string]$Title, [string[]]$Pairs)
  $mutantText = [IO.File]::ReadAllText($SourceFile)
  $notFound = @()
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    if ($mutantText.Split([string[]]@($Pairs[$i]), 'None').Count -ne 2) { $notFound += $Pairs[$i] } else { $mutantText = $mutantText.Replace($Pairs[$i], $Pairs[$i + 1]) }
  }
  [IO.File]::WriteAllText($CopyFile, $mutantText, $Utf8)
  Check "mutant '$Title': the fix is taken back in the copy$(if ($notFound) { '; not found: ' + ($notFound -join ' | ') })" ($notFound.Count -eq 0)
}
function Wait-Gone {
  param([int]$ProcId, [int]$TimeoutMs)
  $gone = [Diagnostics.Stopwatch]::StartNew()
  while ($gone.ElapsedMilliseconds -lt $TimeoutMs) {
    if (-not (Get-Process -Id $ProcId -ErrorAction SilentlyContinue)) { return $true }
    Start-Sleep -Milliseconds 200
  }
  return $false
}
function Get-Pid { param($Case) $pidText = Read-Text (Join-Path $Case.Inst 'fake_pid.txt'); if ($pidText -match '^\d+') { return [int]$pidText } return 0 }
# The print step 27 keeps of <Folder>\python.exe: length | CreationTimeUtc ticks | LastWriteTimeUtc ticks; '' - no file.
function Get-ExePrint {
  param([string]$Folder)
  $exeInfo = New-Object IO.FileInfo((Join-Path $Folder 'python.exe'))
  if (-not $exeInfo.Exists) { return '' }
  return "$($exeInfo.Length)|$($exeInfo.CreationTimeUtc.Ticks)|$($exeInfo.LastWriteTimeUtc.Ticks)"
}
# The lingering child of a fake installer in the mode child (fake_child_pid.txt in its folder): stopped, it is only a sleeper.
function Stop-FakeChild {
  param([string]$Folder)
  $kidText = Read-Text (Join-Path $Folder 'fake_child_pid.txt')
  if ($kidText -notmatch '^\d+') { return }
  $kid = Get-Process -Id ([int]$kidText) -ErrorAction SilentlyContinue
  if ($kid -and ($kid.Path -like "$Folder\*")) { try { $kid.Kill(); [void]$kid.WaitForExit(5000) } catch { } }
}

try {
  "== Static: step 27, its find file and step 12 never set an environment variable and never write the registry"
  $forbidden = '(?i)SetEnvironmentVariable|HKCU:\\Environment|Set-ItemProperty|New-ItemProperty|Remove-ItemProperty|Rename-ItemProperty|\.SetValue\(|\.DeleteValue\(|CreateSubKey|DeleteSubKey|\breg(\.exe)?\s+(add|delete|import)\b|New-Item\b[^\r\n]*\bHK(CU|LM)|Remove-Item\b[^\r\n]*\bHK(CU|LM)|setx\b'
  foreach ($scanned in @($StepSrc, $FindSrc, $Step12Src)) {
    $hits = @([regex]::Matches([IO.File]::ReadAllText($scanned), $forbidden) | ForEach-Object { $_.Value })
    Check "$([IO.Path]::GetFileName($scanned)): no environment / registry writer$(if ($hits) { ': ' + ($hits -join ', ') })" ($hits.Count -eq 0)
  }
  $spoiledScan = [IO.File]::ReadAllText($StepSrc).Replace('function Write-L2PyNewWindow {', "function Write-L2PyNewWindow {`r`n  [Environment]::SetEnvironmentVariable('Path', 'x', 'User')")
  Check 'static (proof): a SetEnvironmentVariable put into the step is found' ([regex]::IsMatch($spoiledScan, $forbidden))
  $stepText = [IO.File]::ReadAllText($StepSrc)
  Check 'step 27: $LogFile = Join-Path $PSScriptRoot ''logs\27_python.log'' (the form SetupFilesTest reads)' ($stepText -match "(?m)^\s*\`$LogFile\s*=\s*Join-Path \`$PSScriptRoot 'logs\\27_python\.log'\r?$")
  Check 'step 27: the four end lines FINISHED / FAILED / UNDO FINISHED / UNDO FAILED' ($stepText.Contains('SETUP 27 FINISHED: ') -and $stepText.Contains('SETUP 27 FAILED: ') -and $stepText.Contains('SETUP 27 UNDO FINISHED: ') -and $stepText.Contains('SETUP 27 UNDO FAILED: '))
  # The order of the install (parsed): the Windows check, then the installer, then the record 'installing', then the start.
  $orderOk = {
    param([string]$ScriptText)
    $fn = Get-Body $ScriptText 'Invoke-L2PyInstall'
    if (-not $fn) { return $false }
    $calls = @($fn.FindAll({ param($node) $node -is [System.Management.Automation.Language.CommandAst] }, $true))
    $firstOf = { param($cmdName, $after) $hit = @($calls | Where-Object { ($_.GetCommandName() -eq $cmdName) -and ($_.Extent.StartOffset -gt $after) } | Sort-Object { $_.Extent.StartOffset }) | Select-Object -First 1; if ($hit) { $hit.Extent.StartOffset } else { -1 } }
    $osNode = @($fn.FindAll({ param($node) ($node -is [System.Management.Automation.Language.IfStatementAst]) -and $node.Clauses[0].Item1.Extent.Text.Contains('Is64BitOperatingSystem') -and $node.Clauses[0].Item1.Extent.Text.Contains('.Major -lt 10') }, $true)) | Select-Object -First 1
    $osAt = if ($osNode) { $osNode.Extent.StartOffset } else { -1 }
    $getAt = & $firstOf 'Get-L2PyInstaller' 0
    $saveAt = & $firstOf 'Save-L2PyRecord' $getAt
    $startAt = & $firstOf 'Start-L2PyProcess' 0
    return (($osAt -ge 0) -and ($getAt -gt $osAt) -and ($saveAt -gt $getAt) -and ($startAt -gt $saveAt))
  }
  Check 'step 27 (parsed): Windows 10 / 64-bit check -> Get-L2PyInstaller -> Save-L2PyRecord (installing) -> Start-L2PyProcess' (& $orderOk $stepText)
  $lateSave = $stepText.Replace("  Save-L2PyRecord `$recordData`r`n  Log ""Written before the installer", "  Log ""Written before the installer").Replace("  `$recordData.installer_pid = `$started.Proc.Id`r`n  Save-L2PyRecord `$recordData", "  `$recordData.installer_pid = `$started.Proc.Id")
  Check 'step 27 order (proof): without the saves before the start the parsed order fails' (($lateSave -ne $stepText) -and (-not (& $orderOk $lateSave)))
  $noOs = $stepText.Replace('if (($osVersion.Major -lt 10) -or (-not [Environment]::Is64BitOperatingSystem)) {', 'if ($false) {')
  Check 'step 27 order (proof): without the Windows check the parsed order fails' (($noOs -ne $stepText) -and (-not (& $orderOk $noOs)))

  "== The functions of 27_python_find.ps1 (dot-sourced) and of step 27 (parsed)"
  . $FindSrc
  $pf = Join-Path $TempRoot 'pure'
  $py312 = Set-FakePython (Join-Path $pf 'a312') '3 12 1'
  $py39 = Set-FakePython (Join-Path $pf 'b39') '3 9 7'
  $pyStore = Set-FakePython (Join-Path $pf 'Microsoft\WindowsApps') '3 12 1'
  $noFile = Join-Path $pf 'none\nothing.json'
  $noVenv = Join-Path $pf 'novenv'
  $stateOk = Get-L2PythonState -PythonCommand $py312 -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()
  Check "Get-L2PythonState: a 3.12 in PATH - ok 3.12.1 ($($stateOk.State) $($stateOk.Version))" (($stateOk.State -eq 'ok') -and ($stateOk.Version -eq '3.12.1') -and ($stateOk.Path -eq $py312))
  $stateOld = Get-L2PythonState -PythonCommand $py39 -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()
  Check "Get-L2PythonState: only a 3.9 - old 3.9.7 ($($stateOld.State) $($stateOld.Version))" (($stateOld.State -eq 'old') -and ($stateOld.Version -eq '3.9.7'))
  $stateStore = Get-L2PythonState -PythonCommand $pyStore -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()
  Check "Get-L2PythonState: only the Store alias - store, never run ($($stateStore.State); runs file $([IO.File]::Exists($pyStore + '.runs')))" (($stateStore.State -eq 'store') -and ($stateStore.Path -eq $pyStore) -and (-not [IO.File]::Exists($pyStore + '.runs')))
  $stateNone = Get-L2PythonState -PythonCommand 'l2py-no-python' -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()
  Check "Get-L2PythonState: nothing - none ($($stateNone.State))" ($stateNone.State -eq 'none')
  $venvPy = Set-FakePython (Join-Path $pf 'venv\Scripts') '3 11 4'
  $stateVenv = Get-L2PythonState -PythonCommand 'l2py-no-python' -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir (Join-Path $pf 'venv') -RegistryRoots @()
  Check "Get-L2PythonState: a 3.11 in the venv - ok ($($stateVenv.State) $($stateVenv.Path))" (($stateVenv.State -eq 'ok') -and ($stateVenv.Path -eq $venvPy))
  $find39 = Find-L2Python -MinMinor 10 -PythonCommand $py39 -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()
  $find39any = Find-L2Python -MinMinor 0 -PythonCommand $py39 -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()
  Check "Find-L2Python: a 3.9 - none for -MinMinor 10, the 3.9 for -MinMinor 0 (source $($find39any.Source))" (($null -eq $find39) -and $find39any -and ($find39any.Version -eq '3.9.7') -and ($find39any.Exe -eq $py39) -and ($find39any.Source -eq 'path'))
  $runs39 = @((Read-Text ($py39 + '.runs')).Split("`n") | Where-Object { $_ })
  Check "the memo: the 3.9 was asked by three calls and ran once ($($runs39.Count))" ($runs39.Count -eq 1)
  # PEP 514 and Uninstall in a stand-in registry (a folder).
  $regPf = Join-Path $pf 'reg'
  $regPy = Set-FakePython (Join-Path $pf "Py $CyrA 311") '3 11 2'
  Write-Text (Join-Path $regPf 'Python\PythonCore\3.11\InstallPath\(default).value') (Split-Path -Parent $regPy)
  $findReg = Find-L2Python -MinMinor 0 -PythonCommand 'l2py-no-python' -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @($regPf)
  Check "Find-L2Python: PEP 514 InstallPath of a stand-in registry, a path with a space and Cyrillic ($($findReg.Source) $($findReg.Exe))" ($findReg -and ($findReg.Source -eq 'registry') -and ($findReg.Exe -eq $regPy))
  Check 'Find-L2Python: an empty list of registry roots reads no registry' ($null -eq (Find-L2Python -MinMinor 0 -PythonCommand 'l2py-no-python' -LauncherCommand 'l2py-no-launcher' -StateFile $noFile -VenvDir $noVenv -RegistryRoots @()))
  Write-Text (Join-Path $regPf 'Python\PythonCore\3.15t\InstallPath\(default).value') 'C:\Py315t'
  Write-Text (Join-Path $regPf 'Microsoft\Windows\CurrentVersion\Uninstall\{L2-TEST}\DisplayName.value') 'Python 3.15.1 (64-bit)'
  Write-Text (Join-Path $regPf 'Microsoft\Windows\CurrentVersion\Uninstall\{L2-OTHER}\DisplayName.value') 'Python 3.12.1 (64-bit)'
  $signs315 = @(Get-L2PyInstalled315 '' @($regPf))
  Check "Get-L2PyInstalled315: the tag 3.15t and the Uninstall entry 'Python 3.15.1', not 3.11 / 3.12 ($($signs315.Count): $(($signs315 | ForEach-Object { $_.What }) -join '; '))" (($signs315.Count -eq 2) -and ($signs315[0].Dir -eq 'C:\Py315t'))
  # A new window: the machine PATH first, %VAR% expanded.
  $nwA = Join-Path $pf 'nwA'
  $nwB = Join-Path $pf "nw $CyrB"
  [void](Set-FakePython $nwA '3 9 1')
  [void](Set-FakePython $nwB '3 15 3')
  $env:L2PYTEST_NW = $nwB
  Check 'Get-L2PyNewWindowPython: the user PATH entry (%VAR% expanded) when the machine PATH has none' ((Get-L2PyNewWindowPython 'C:\l2py-none' '%L2PYTEST_NW%\') -eq (Join-Path $nwB 'python.exe'))
  Check 'Get-L2PyNewWindowPython: the machine PATH comes first' ((Get-L2PyNewWindowPython "C:\l2py-none;$nwA" "$nwB") -eq (Join-Path $nwA 'python.exe'))
  Check 'Get-L2PyNewWindowPython: none - empty' ((Get-L2PyNewWindowPython '' 'C:\l2py-none') -eq '')
  $leftovers = @(Get-L2PyPathLeftovers "C:\a;$nwB;$nwB\Scripts\;C:\b;$nwB-other" $nwB)
  Check "Get-L2PyPathLeftovers: the folder and below, the raw lines, not a sibling ($($leftovers -join ' | '))" (($leftovers.Count -eq 2) -and ($leftovers[0] -eq $nwB) -and ($leftovers[1] -eq "$nwB\Scripts\"))
  $badRecord = Join-Path $pf 'rec\bad.json'
  Write-Text $badRecord '{ "format": 1, "state": '
  Check 'Read-L2PyRecord: a cut JSON - a reason' ((Read-L2PyRecord $badRecord).Why -match 'cannot be read')
  Write-Text $badRecord '{ "format": 2, "state": "installed", "version": "3.15.3", "target_dir": "C:\\x", "user_sid": "S-1" }'
  Check 'Read-L2PyRecord: format 2 - a reason' ((Read-L2PyRecord $badRecord).Why -match 'format')
  Write-Text $badRecord '{ "format": 1, "state": "installed", "version": "3.15.3", "target_dir": "x", "user_sid": "S-1" }'
  Check 'Read-L2PyRecord: a relative target_dir - a reason' ((Read-L2PyRecord $badRecord).Why -match 'target_dir')
  $meaningFn = Get-Body $stepText 'Get-L2PyExitMeaning'
  Set-Item function:Get-L2PyExitMeaning $meaningFn.Body.GetScriptBlock()
  $m0642 = Get-L2PyExitMeaning (-2147023294)
  Check "exit codes: 0x80070642 -> 1602 cancelled ($($m0642.Code) $($m0642.Text))" (($m0642.Code -eq 1602) -and ($m0642.Text -eq 'cancelled') -and (-not $m0642.Ok))
  $m3010 = Get-L2PyExitMeaning 3010
  $m1641 = Get-L2PyExitMeaning 1641
  Check 'exit codes: 3010 and 1641 - success with a restart' ($m3010.Ok -and $m3010.Restart -and $m1641.Ok -and $m1641.Restart)
  $m5 = Get-L2PyExitMeaning 5
  Check "exit codes: 5 - dec and hex ($($m5.Code) $($m5.Text))" (($m5.Code -eq 5) -and ($m5.Text -match '0x00000005') -and (-not $m5.Ok))
  $mNeg = Get-L2PyExitMeaning (-1073741819)
  Check "exit codes: 0xC0000005 stays itself, hex shown ($($mNeg.Code) $($mNeg.Text))" (($mNeg.Code -eq -1073741819) -and ($mNeg.Text -match '0xC0000005'))

  "== The reading of the output: never without end (Wait-L2PyProcess); the installer not redirected"
  $lingerDir = Join-Path $TempRoot 'linger'
  [void][IO.Directory]::CreateDirectory($lingerDir)
  $lingerExe = Join-Path $lingerDir 'inst_child.exe'
  Copy-Item -LiteralPath $FakeInstaller -Destination $lingerExe
  Write-Text (Join-Path $lingerDir 'fake_mode.txt') 'child'
  Write-Text (Join-Path $lingerDir 'fake_child_ms.txt') '12000'
  $readWatch = [Diagnostics.Stopwatch]::StartNew()
  $readRun = Invoke-L2PyProcess $lingerExe '/quiet' 3000 $true $true
  $readMs = $readWatch.ElapsedMilliseconds
  Stop-FakeChild $lingerDir
  Check "Wait-L2PyProcess: the output read, a child keeps the pipe 12 s - TimedOut with the exit code within the 3 s ($readMs ms, TimedOut $($readRun.TimedOut), code $($readRun.Code))" ($readRun.TimedOut -and ($readRun.Code -eq 0) -and ($readMs -lt 8000))
  $readWatch = [Diagnostics.Stopwatch]::StartNew()
  $noReadRun = Invoke-L2PyProcess $lingerExe '/quiet' 3000 $false $false
  $noReadMs = $readWatch.ElapsedMilliseconds
  Stop-FakeChild $lingerDir
  Check "Invoke-L2PyProcess without reading the output: the same child does not hold it ($noReadMs ms, TimedOut $($noReadRun.TimedOut), code $($noReadRun.Code))" ((-not $noReadRun.TimedOut) -and ($noReadRun.Code -eq 0) -and ($noReadMs -lt 3000))
  $findText = [IO.File]::ReadAllText($FindSrc)
  $waitOld = $findText.Replace('if (-not [Threading.Tasks.Task]::WaitAll($readers, $leftMs)) {', 'if (-not [Threading.Tasks.Task]::WaitAll($readers, -1)) {')
  Check 'mutant ''the reading without a time limit'': the fix is taken back in the copy' ($waitOld -ne $findText)
  Set-Item function:Wait-L2PyProcess (Get-Body $waitOld 'Wait-L2PyProcess').Body.GetScriptBlock()
  $readWatch = [Diagnostics.Stopwatch]::StartNew()
  [void](Invoke-L2PyProcess $lingerExe '/quiet' 3000 $true $true)
  $oldMs = $readWatch.ElapsedMilliseconds
  Set-Item function:Wait-L2PyProcess (Get-Body $findText 'Wait-L2PyProcess').Body.GetScriptBlock()
  Stop-FakeChild $lingerDir
  Check "Wait-L2PyProcess (proof): reading without a time limit waits for the child ($oldMs ms)" ($oldMs -ge 10000)
  $badTargets = @(@('C:\x\..\y', '..'), @('\Python315', 'drive-relative'), @('C:/Python315', 'slash'), @('C:\a\.\b', 'dot'))
  foreach ($badTarget in $badTargets) {
    Write-Text $badRecord ('{ "format": 1, "state": "installed", "version": "3.15.3", "target_dir": ' + (ConvertTo-Json $badTarget[0]) + ', "user_sid": "S-1" }')
    Check "Read-L2PyRecord: target_dir $($badTarget[0]) ($($badTarget[1])) - not a full path" ((Read-L2PyRecord $badRecord).Why -match 'target_dir .* is not a full path')
  }
  Write-Text $badRecord '{ "format": 1, "state": "installed", "version": "3.15.3", "target_dir": "C:\\Py 315\\", "user_sid": "S-1" }'
  Check 'Read-L2PyRecord: a full target_dir with a closing backslash - read' (-not (Read-L2PyRecord $badRecord).Why)

  "== Guards of the harness"
  $guardCase = New-PyCase 'guard'
  $guardText = ''
  try { [void](Invoke-Step27 $guardCase @() 'https://www.python.org/ftp/python/3.15.3/python-3.15.3-amd64.exe') } catch { $guardText = $_.Exception.Message }
  Check "the harness refuses step 27 with an https address, before any process ($guardText)" ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guardCase.Log)))
  $guardText = ''
  try { [void](Invoke-Step27 $guardCase @() 'HTTP://example.invalid/x.exe') } catch { $guardText = $_.Exception.Message }
  Check 'the harness refuses an HTTP address in capitals too' ($guardText.StartsWith('REFUSED') -and (-not [IO.File]::Exists($guardCase.Log)))

  "== 1. A fresh install: TargetDir with a space and Cyrillic letters"
  $c1 = New-PyCase 'fresh'
  $run = Invoke-Step27 $c1
  Check "1: exit 0, SETUP 27 FINISHED: Python 3.15.3 is installed in <target> (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -eq "SETUP 27 FINISHED: Python 3.15.3 is installed in $($c1.Target) - open a new window for the command python"))
  $calls1 = Get-Calls $c1
  $installLog1 = Join-Path $c1.LogDir '27_python_install.log'
  $wantCmd = '"' + $c1.Installer + '" /quiet /log "' + $installLog1 + '" InstallAllUsers=0 PrependPath=1 Include_launcher=0 InstallLauncherAllUsers=0 Shortcuts=0 AssociateFiles=0 Include_test=0 Include_doc=0 "TargetDir=' + $c1.Target + '"'
  Check "1: one installer call, the command line exactly ($($calls1.Count) call(s))" (($calls1.Count -eq 1) -and ($calls1[0] -ceq $wantCmd))
  if (($calls1.Count -ge 1) -and ($calls1[0] -cne $wantCmd)) { "        got:  $($calls1[0])"; "        want: $wantCmd" }
  $args1 = @((Read-Text (Join-Path $c1.Inst 'fake_args.txt')).Split("`n"))
  $wantArgs = @('/quiet', '/log', $installLog1, 'InstallAllUsers=0', 'PrependPath=1', 'Include_launcher=0', 'InstallLauncherAllUsers=0', 'Shortcuts=0', 'AssociateFiles=0', 'Include_test=0', 'Include_doc=0', "TargetDir=$($c1.Target)")
  $argMiss = @(for ($i = 0; $i -lt $wantArgs.Count; $i++) { if (($i -ge $args1.Count) -or ($args1[$i] -cne $wantArgs[$i])) { $wantArgs[$i] } })
  Check "1: the installer gets each parameter as one argument ($($args1.Count) of $($wantArgs.Count))$(if ($argMiss) { '; wrong: ' + ($argMiss -join ', ') })" (($argMiss.Count -eq 0) -and ($args1.Count -eq $wantArgs.Count))
  Check '1: the installer wrote the file of /log (setup\logs\27_python_install.log of the case)' ([IO.File]::Exists($installLog1))
  $seen1 = Read-Text (Join-Path $c1.Inst 'fake_seen_state.txt')
  Check '1: the record was there with state installing when the installer started (by fact)' ($seen1 -match '"state":\s*"installing"')
  $state1 = Read-State $c1
  $pid1 = Get-Pid $c1
  $fieldsOk = $state1 -and ($state1.format -eq 1) -and ($state1.state -eq 'installed') -and ($state1.version -eq '3.15.3') -and ($state1.target_dir -eq $c1.Target) -and ($state1.installer -eq $c1.Installer) -and ($state1.sha256 -eq $FakeSha) -and ($state1.url -eq $FakeInstaller) -and ($state1.user_sid -eq $MySid) -and ($state1.installer_pid -eq $pid1) -and ($state1.exit_code -eq 0) -and $state1.started_utc -and $state1.finished_utc -and ($state1.PSObject.Properties.Name -contains 'user_path_before')
  Check "1: the record - installed, every field (pid $pid1, sid, sha256, url, installer, times, exit_code 0, user_path_before)" $fieldsOk
  $print1 = Get-ExePrint $c1.Target
  Check "1: the record keeps the print of python.exe - length, creation and write time UTC ($($state1.python_exe_print))" ($print1 -and ($state1.python_exe_print -ceq $print1))
  Check '1: the installer stays in the installer folder under its name, no .part' ([IO.File]::Exists($c1.Installer) -and (-not [IO.File]::Exists($c1.Installer + '.part')))
  Check '1: the log - the signature line and its WARNING (the fake is not signed)' (($run.Log -match '(?m)^Signature: NotSigned, ') -and ($run.Log -match '(?m)^WARNING: the signature of the installer is NotSigned'))
  Check '1: the log - what a new window starts (the real PATH does not lead to the case: a WARNING)' ($run.Log -match '(?m)^WARNING: (a new window starts|PATH of the machine and of the user has no python\.exe)')
  Check '1: the log - the record written before the installer' ($run.Log -match '(?m)^Written before the installer: ')

  "== 2. The same run again: the record answers, nothing is installed"
  $run = Invoke-Step27 $c1
  Check "2: exit 0, FINISHED installed by this step answers, no second installer call (code $($run.Code), end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 installed by this step answers*') -and ((Get-Calls $c1).Count -eq 1))

  "== 3. Mutants of the command line"
  $c3 = New-PyCase 'mut_prepend'
  Set-Mutant $StepSrc $c3.Step 'PrependPath=1 dropped' @(' PrependPath=1 Include_launcher=0', ' Include_launcher=0')
  [void](Invoke-Step27 $c3)
  $calls3 = Get-Calls $c3
  $want3 = '"' + $c3.Installer + '" /quiet /log "' + (Join-Path $c3.LogDir '27_python_install.log') + '" InstallAllUsers=0 PrependPath=1 Include_launcher=0 InstallLauncherAllUsers=0 Shortcuts=0 AssociateFiles=0 Include_test=0 Include_doc=0 "TargetDir=' + $c3.Target + '"'
  Check '3 (proof): without PrependPath=1 the exact command line check fails' (($calls3.Count -eq 1) -and ($calls3[0] -cne $want3))
  $c3b = New-PyCase 'mut_quotes'
  Set-Mutant $StepSrc $c3b.Step 'TargetDir without quotes' @('Include_doc=0 "TargetDir='' + $TargetDir + ''"''', 'Include_doc=0 TargetDir='' + $TargetDir + ''''')
  [void](Invoke-Step27 $c3b)
  $args3b = @((Read-Text (Join-Path $c3b.Inst 'fake_args.txt')).Split("`n"))
  Check "3 (proof): without the quotes the target with a space is split ($($args3b.Count) arguments, the last '$($args3b[$args3b.Count - 1])')" (($args3b.Count -gt 12) -and ($args3b -notcontains "TargetDir=$($c3b.Target)"))

  "== 4. The pinned file: SHA-256, size, a wrong file already there"
  $c4 = New-PyCase 'badsha'
  $run = Invoke-Step27 $c4 @() $FakeInstaller ('0' * 64)
  $leftInst4 = @(Get-ChildItem -LiteralPath $c4.Inst -Filter 'python-3.15.3-amd64.exe*' -File)
  Check "4: a wrong SHA-256 - exit 1, FAILED is not the pinned file (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 FAILED: the downloaded file is not the pinned python-3.15.3-amd64.exe (SHA-256 $FakeSha, expected $('0' * 64); $FakeBytes bytes, expected $FakeBytes). The file was deleted, nothing was installed.*"))
  Check "4: the file deleted (no .exe, no .part: $($leftInst4.Count)), the installer not run, no record" (($leftInst4.Count -eq 0) -and ((Get-Calls $c4).Count -eq 0) -and (-not [IO.File]::Exists($c4.State)))
  $c4b = New-PyCase 'badsize'
  $run = Invoke-Step27 $c4b @() $FakeInstaller $FakeSha ($FakeBytes + 1)
  Check "4: a wrong size with the right SHA-256 - FAILED, deleted, not run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "*$FakeBytes bytes, expected $($FakeBytes + 1)*") -and (@(Get-ChildItem -LiteralPath $c4b.Inst -Filter 'python-3.15.3-amd64.exe*' -File).Count -eq 0) -and ((Get-Calls $c4b).Count -eq 0) -and (-not [IO.File]::Exists($c4b.State)))
  $c4c = New-PyCase 'badfile'
  Write-Text $c4c.Installer 'not the installer'
  $run = Invoke-Step27 $c4c
  Check "4: a wrong file already in the installer folder - checked again, deleted, FAILED, not run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 FAILED: the downloaded file is not the pinned*') -and (-not [IO.File]::Exists($c4c.Installer)) -and ((Get-Calls $c4c).Count -eq 0))
  $run = Invoke-Step27 $c4c
  Check "4: the second run downloads the pinned file and installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*'))
  $c4d = New-PyCase 'mut_sha'
  Set-Mutant $StepSrc $c4d.Step 'the check of the download off' @('  if (($gotSha -ne $WantSha) -or (($WantBytes -ge 0) -and ($gotBytes -ne $WantBytes))) {', '  if ($false) {')
  [void](Invoke-Step27 $c4d @() $FakeInstaller ('0' * 64))
  Check '4 (proof): without the check a wrong SHA-256 reaches the installer' ((Get-Calls $c4d).Count -gt 0)

  "== 5. The download: a missing source, a file:// address"
  $c5 = New-PyCase 'nosource'
  $run = Invoke-Step27 $c5 @() (Join-Path $c5.Dir 'nowhere\python.exe')
  Check "5: a source that is not there - exit 1, FAILED cannot download ... Nothing was installed, no record, not run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 FAILED: cannot download *: *. Nothing was installed. Check the internet connection and run this step again, or install Python 3.10+ from python.org yourself with "Add python.exe to PATH".') -and (-not [IO.File]::Exists($c5.State)) -and ((Get-Calls $c5).Count -eq 0) -and (@(Get-ChildItem -LiteralPath $c5.Inst -Filter 'python-3.15.3-amd64.exe*' -File).Count -eq 0))
  $c5b = New-PyCase 'fileuri'
  $run = Invoke-Step27 $c5b @() ([Uri]$FakeInstaller).AbsoluteUri
  Check "5: a file:// address downloads and installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and ((Read-State $c5b).url -like 'file:///*'))

  "== 6. Exit codes of the installer"
  $codeCases = @(
    @{ Name = 'c3010'; Mode = 'ok:3010'; Exit = 0; End = 'SETUP 27 FINISHED: Python 3.15.3 is installed*'; LogHas = 'Windows asks for a restart'; State = 'installed' },
    @{ Name = 'c1641'; Mode = 'ok:1641'; Exit = 0; End = 'SETUP 27 FINISHED: Python 3.15.3 is installed*'; LogHas = 'Windows asks for a restart'; State = 'installed' },
    @{ Name = 'c1603'; Mode = 'code:1603'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 1603 (a fatal error during the installation), its log is *27_python_install.log. Nothing was installed.'; LogHas = ''; State = $null },
    @{ Name = 'c1603p'; Mode = 'part:1603'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 1603 (a fatal error during the installation), its log is *27_python_install.log. A part may be installed: run 27_python_undo.bat, then this step again.'; LogHas = ''; State = 'installing' },
    @{ Name = 'c1602'; Mode = 'code:1602'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 1602 (cancelled)*Nothing was installed.'; LogHas = ''; State = $null },
    @{ Name = 'c1618'; Mode = 'code:1618'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 1618 (Windows Installer is busy*'; LogHas = ''; State = $null },
    @{ Name = 'c1638'; Mode = 'code:1638'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 1638 (another build of Python 3.15 is installed already)*'; LogHas = ''; State = $null },
    @{ Name = 'c0642'; Mode = 'code:-2147023294'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 1602 (cancelled)*'; LogHas = ''; State = $null },
    @{ Name = 'c5'; Mode = 'code:5'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 5 (an unknown code, hex 0x00000005)*'; LogHas = ''; State = $null },
    @{ Name = 'cnopy'; Mode = 'ok_no_python'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 0 (success), but *\python.exe is not there, its log is *Nothing was installed.'; LogHas = ''; State = $null },
    @{ Name = 'cwrong'; Mode = 'wrong_version'; Exit = 1; End = 'SETUP 27 FAILED: the Python installer ended with code 0 (success), but *\python.exe answers Python 3.15.2, its log is *A part may be installed*'; LogHas = ''; State = 'installing' })
  foreach ($codeCase in $codeCases) {
    $cc = New-PyCase $codeCase.Name $codeCase.Mode
    $run = Invoke-Step27 $cc
    $ccState = Read-State $cc
    $stateOkHere = if ($null -eq $codeCase.State) { $null -eq $ccState } else { $ccState -and ($ccState.state -eq $codeCase.State) }
    $logOkHere = (-not $codeCase.LogHas) -or $run.Log.Contains($codeCase.LogHas)
    Check "6: $($codeCase.Mode) - exit $($codeCase.Exit), the end line, record $(if ($codeCase.State) { $codeCase.State } else { 'removed' }) (code $($run.Code), end '$($run.End)')" (($run.Code -eq $codeCase.Exit) -and ($run.End -like $codeCase.End) -and $stateOkHere -and $logOkHere)
  }
  $c6m = New-PyCase 'mut_success' 'ok_no_python'
  Set-Mutant $StepSrc $c6m.Step 'success by the code alone' @('  if ($meaning.Ok -and $check.Ok) {', '  if ($meaning.Ok) {')
  $run = Invoke-Step27 $c6m
  Check "6 (proof): with success by the code alone a missing python.exe FINISHES (code $($run.Code))" ($run.Code -eq 0)

  "== 7. A timeout: the installer is not killed, the next run reads the result"
  $c7 = New-PyCase 'hang' 'hang'
  $c7.Timeout = 2
  Write-Text (Join-Path $c7.Inst 'fake_hang_ms.txt') '9000'
  $hangWatch = [Diagnostics.Stopwatch]::StartNew()
  $run = Invoke-Step27 $c7
  $hangMs = $hangWatch.ElapsedMilliseconds
  $pid7 = Get-Pid $c7
  $state7 = Read-State $c7
  Check "7: exit 1 in $hangMs ms, FAILED did not end in 2 s, record installing with the pid of the installer ($pid7) (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 FAILED: the Python installer did not end in 2 s (PID $pid7); it was not stopped*") -and $state7 -and ($state7.state -eq 'installing') -and ($state7.installer_pid -eq $pid7) -and ($hangMs -lt 8500))
  $alive7 = [bool](Get-Process -Id $pid7 -ErrorAction SilentlyContinue)
  $run = Invoke-Step27 $c7
  Check "7: a run while the installer still runs (alive $alive7) - FAILED still runs, nothing changed (end '$($run.End)')" ($alive7 -and ($run.Code -eq 1) -and ($run.End -like "SETUP 27 FAILED: the Python installer of an earlier run still runs (PID $pid7)*") -and ((Get-Calls $c7).Count -eq 1))
  $gone7 = Wait-Gone $pid7 30000
  Check "7: the installer was not killed - it ended by itself and finished its work (fake_done.txt; gone $gone7)" ($gone7 -and [IO.File]::Exists((Join-Path $c7.Inst 'fake_done.txt')))
  $run = Invoke-Step27 $c7
  $state7 = Read-State $c7
  Check "7: the next run - FINISHED, the record set to installed, no new installer call (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 installed by this step answers*') -and ($state7.state -eq 'installed') -and $run.Log.Contains('the record is set to installed') -and ((Get-Calls $c7).Count -eq 1))
  Check "7: the record 'installing' without a print got the print of python.exe on the move to installed ($($state7.python_exe_print))" ($state7.python_exe_print -and ($state7.python_exe_print -ceq (Get-ExePrint $c7.Target)))
  $c7m = New-PyCase 'mut_kill' 'hang'
  $c7m.Timeout = 2
  Write-Text (Join-Path $c7m.Inst 'fake_hang_ms.txt') '6000'
  Set-Mutant $StepSrc $c7m.Step 'kill on the timeout' @('  $run = Wait-L2PyProcess $started ($TimeoutSec * 1000) $false', '  $run = Wait-L2PyProcess $started ($TimeoutSec * 1000) $true')
  [void](Invoke-Step27 $c7m)
  $pid7m = Get-Pid $c7m
  [void](Wait-Gone $pid7m 15000)
  Start-Sleep -Milliseconds 300
  Check '7 (proof): a step that kills on the timeout leaves no fake_done.txt' (-not [IO.File]::Exists((Join-Path $c7m.Inst 'fake_done.txt')))

  "== 8. What is found decides"
  $c8a = New-PyCase 'path312'
  $p8a = Set-FakePython $c8a.PathDir '3 12 1'
  $run = Invoke-Step27 $c8a
  Check "8: python 3.12 in PATH - exit 0, FINISHED nothing to install, no record, nothing downloaded or run (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -eq "SETUP 27 FINISHED: Python 3.12.1 in PATH ($p8a) - nothing to install") -and (-not [IO.File]::Exists($c8a.State)) -and (-not [IO.File]::Exists($c8a.Installer)) -and ((Get-Calls $c8a).Count -eq 0))
  $c8b = New-PyCase 'path39'
  $p8b = Set-FakePython $c8b.PathDir '3 9 7'
  $run = Invoke-Step27 $c8b
  Check "8: python 3.9 in PATH, no -BesideOld - FAILED with the text, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -eq "SETUP 27 FAILED: Python 3.9.7 is in PATH ($p8b): enough for step 12, too old for step 24 (3.10+). Run ""27_python.bat -BesideOld"" to install Python 3.15.3 next to it (undo: 27_python_undo.bat). Nothing was changed.") -and (-not [IO.File]::Exists($c8b.State)) -and (-not [IO.File]::Exists($c8b.Installer)) -and ((Get-Calls $c8b).Count -eq 0))
  $run = Invoke-Step27 $c8b @('-BesideOld')
  Check "8: the same with -BesideOld - installs next to it (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and $run.Log.Contains('-BesideOld: installing Python 3.15.3 next to it') -and ((Read-State $c8b).state -eq 'installed'))
  $c8c = New-PyCase 'store'
  $storeDir = Join-Path $c8c.Dir 'Microsoft\WindowsApps'
  $p8c = Set-FakePython $storeDir '3 12 1'
  $c8c.PathDirs = @($storeDir)
  $run = Invoke-Step27 $c8c
  Check "8: only the Store alias in PATH - never run, the log line, installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and $run.Log.Contains("python in PATH is the Microsoft Store alias ($p8c), not Python - installing Python 3.15.3.") -and (-not [IO.File]::Exists($p8c + '.runs')))
  $c8cm = New-PyCase 'mut_store'
  $storeDirM = Join-Path $c8cm.Dir 'Microsoft\WindowsApps'
  [void](Set-FakePython $storeDirM '3 12 1')
  $c8cm.PathDirs = @($storeDirM)
  Set-Mutant $FindSrc $c8cm.Find 'the Store alias counted' @("Store = (`$cmdPath -match '\\WindowsApps\\') }", 'Store = $false }')
  $run = Invoke-Step27 $c8cm
  Check "8 (proof): with the alias counted the step says nothing to install (end '$($run.End)')" ($run.End -like '*in PATH*nothing to install')
  $c8d = New-PyCase 'pyonly'
  [void](Set-FakePython $c8d.PathDir '3 12 1' 'py.exe')
  $run = Invoke-Step27 $c8d
  Check "8: only py -3 (3.12) - installs, py seen (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and ($run.Log -match '(?m)^Found \(py\): .*Python 3\.12\.1'))
  $c8e = New-PyCase 'venvonly'
  [void](Set-FakePython (Join-Path $c8e.Venv 'Scripts') '3 12 1')
  $run = Invoke-Step27 $c8e
  Check "8: only a venv 3.12 - installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and ($run.Log -match '(?m)^Found \(venv\): .*Python 3\.12\.1'))
  $c8f = New-PyCase 'reg311'
  $p8f = Set-FakePython (Join-Path $c8f.Dir 'Python311') '3 11 2'
  Write-Text (Join-Path $c8f.Reg 'Python\PythonCore\3.11\InstallPath\(default).value') (Split-Path -Parent $p8f)
  $run = Invoke-Step27 $c8f
  Check "8: only a registered 3.11 - installs (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and ($run.Log -match '(?m)^Found \(registry\): .*Python 3\.11\.2'))
  $foreignText = 'not by this step, but the command python does not start it. Step 27 does not change your Python: Windows Settings - Apps - Python 3.15 - Modify - "Add Python to environment variables". Nothing was changed.'
  $c8g = New-PyCase 'foreign_tag'
  Write-Text (Join-Path $c8g.Reg 'Python\PythonCore\3.15\InstallPath\(default).value') 'C:\Other\Python315\'
  $run = Invoke-Step27 $c8g
  Check "8: a PEP 514 tag 3.15 - FAILED already installed (C:\Other\Python315), nothing downloaded, not run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -eq "SETUP 27 FAILED: Python 3.15 is already installed on this PC (C:\Other\Python315), $foreignText") -and (-not [IO.File]::Exists($c8g.Installer)) -and ((Get-Calls $c8g).Count -eq 0) -and (-not [IO.File]::Exists($c8g.State)))
  $c8h = New-PyCase 'foreign_uninstall'
  Write-Text (Join-Path $c8h.Reg 'Microsoft\Windows\CurrentVersion\Uninstall\{L2-PY315}\DisplayName.value') 'Python 3.15.1 (64-bit)'
  Write-Text (Join-Path $c8h.Reg 'Microsoft\Windows\CurrentVersion\Uninstall\{L2-PY315}\InstallLocation.value') 'D:\Py315'
  $run = Invoke-Step27 $c8h
  Check "8: an Uninstall entry Python 3.15.1 - FAILED already installed (D:\Py315), not run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -eq "SETUP 27 FAILED: Python 3.15 is already installed on this PC (D:\Py315), $foreignText") -and ((Get-Calls $c8h).Count -eq 0) -and (-not [IO.File]::Exists($c8h.State)))
  $c8i = New-PyCase 'foreign_exe'
  [void](Set-FakePython $c8i.Target '3 15 3')
  $run = Invoke-Step27 $c8i
  Check "8: a python.exe in TargetDir without a record - FAILED already installed, the installer not run, no record (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -eq "SETUP 27 FAILED: Python 3.15 is already installed on this PC ($($c8i.Target)), $foreignText") -and ((Get-Calls $c8i).Count -eq 0) -and (-not [IO.File]::Exists($c8i.State)) -and (-not [IO.File]::Exists($c8i.Installer)))
  $c8j = New-PyCase 'record_installing'
  [void](Set-FakePython $c8j.Target '3 15 3')
  Write-State $c8j 'installing' $MySid
  $run = Invoke-Step27 $c8j
  Check "8: our record installing and its python.exe answers 3.15.3 - FINISHED, the record set to installed, not run (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 installed by this step answers*') -and ((Read-State $c8j).state -eq 'installed') -and ((Get-Calls $c8j).Count -eq 0))
  Check '8: ... and the record got the print of that python.exe' ((Read-State $c8j).python_exe_print -ceq (Get-ExePrint $c8j.Target))
  $c8k = New-PyCase 'record_other_sid'
  Write-State $c8k 'installed' 'S-1-5-21-1-2-3-1001'
  $before8k = Get-Sha $c8k.State
  $run = Invoke-Step27 $c8k
  Check "8: a record of another Windows user - FAILED, the record unchanged, not run (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 FAILED: the record of step 27 * was made by another Windows user*') -and ((Get-Sha $c8k.State) -eq $before8k) -and ((Get-Calls $c8k).Count -eq 0))

  "== 9. The undo"
  $c9a = New-PyCase 'undo_none'
  $run = Invoke-Step27 $c9a @('-Undo')
  Check "9: no record - exit 0, the end line exactly (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 27 UNDO FINISHED: step 27 installed no Python here - nothing to undo. A Python you installed yourself is never removed by this step.'))
  $c9b = New-PyCase 'undo_ok'
  [void](Invoke-Step27 $c9b)
  Write-Text (Join-Path $c9b.Target 'Lib\site-packages\pkg.py') "x = 1`n"
  $run = Invoke-Step27 $c9b @('-Undo')
  $calls9b = Get-Calls $c9b
  $wantUndo = '"' + $c9b.Installer + '" /uninstall /quiet /log "' + (Join-Path $c9b.LogDir '27_python_uninstall.log') + '"'
  Check "9: after an install - exit 0, UNDO FINISHED removed (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -eq "SETUP 27 UNDO FINISHED: Python 3.15.3 removed from $($c9b.Target)"))
  Check '9: the uninstall command line exactly' (($calls9b.Count -eq 2) -and ($calls9b[1] -ceq $wantUndo))
  Check '9: the record, the installer and python.exe gone; the folder with pip files stays, the log counts 1 file' ((-not [IO.File]::Exists($c9b.State)) -and (-not [IO.File]::Exists($c9b.Installer)) -and (-not [IO.File]::Exists((Join-Path $c9b.Target 'python.exe'))) -and [IO.File]::Exists((Join-Path $c9b.Target 'Lib\site-packages\pkg.py')) -and $run.Log.Contains('is not empty: 1 file(s) left'))
  $c9c = New-PyCase 'undo_empty'
  [void](Invoke-Step27 $c9c)
  $run = Invoke-Step27 $c9c @('-Undo')
  Check "9: an empty target folder after the uninstall is removed (end '$($run.End)')" (($run.Code -eq 0) -and (-not [IO.Directory]::Exists($c9c.Target)))
  $c9d = New-PyCase 'undo_sid'
  [void](Invoke-Step27 $c9d)
  $sidText = (Read-Text $c9d.State).Replace($MySid, 'S-1-5-21-1-2-3-1001')
  Write-Text $c9d.State $sidText
  $before9d = Get-Sha $c9d.State
  $run = Invoke-Step27 $c9d @('-Undo')
  Check "9: a record of another SID - UNDO FAILED, the record and python.exe stay, no uninstall (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 UNDO FAILED: the record of step 27 * was made by another Windows user*') -and ((Get-Sha $c9d.State) -eq $before9d) -and [IO.File]::Exists((Join-Path $c9d.Target 'python.exe')) -and ((Get-Calls $c9d).Count -eq 1))
  $c9dm = New-PyCase 'mut_undo_sid'
  [void](Invoke-Step27 $c9dm)
  Write-Text $c9dm.State ((Read-Text $c9dm.State).Replace($MySid, 'S-1-5-21-1-2-3-1001'))
  Set-Mutant $StepSrc $c9dm.Step 'the SID check of the undo off' @('  if ([string]$ours.user_sid -ne $UserSid) { throw "the record of step 27 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you', '  if ($false) { throw "the record of step 27 ($shownState) was made by another Windows user (SID $($ours.user_sid)), not by you')
  $run = Invoke-Step27 $c9dm @('-Undo')
  Check "9 (proof): without the SID check the undo removes the Python of another user (code $($run.Code))" (($run.Code -eq 0) -and (-not [IO.File]::Exists((Join-Path $c9dm.Target 'python.exe'))))
  $c9e = New-PyCase 'undo_version'
  [void](Invoke-Step27 $c9e)
  Write-Text (Join-Path $c9e.Target 'python.exe.cfg') "version=3 15 2`n"
  $run = Invoke-Step27 $c9e @('-Undo')
  Check "9: python.exe answers another version - UNDO FAILED, the record stays, no uninstall (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 UNDO FAILED: *\python.exe answers Python 3.15.2, not the Python 3.15.3 step 27 installed*') -and [IO.File]::Exists($c9e.State) -and ((Get-Calls $c9e).Count -eq 1))
  $c9f = New-PyCase 'undo_refetch'
  [void](Invoke-Step27 $c9f)
  [IO.File]::Delete($c9f.Installer)
  $run = Invoke-Step27 $c9f @('-Undo')
  $calls9f = Get-Calls $c9f
  Check "9: the installer gone - downloaded again, the uninstall runs, UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 UNDO FINISHED: Python 3.15.3 removed*') -and $run.Log.Contains('is gone - downloading it again') -and ($calls9f.Count -eq 2) -and ($calls9f[1] -like '*/uninstall /quiet /log *') -and (-not [IO.File]::Exists($c9f.State)))
  $c9g = New-PyCase 'undo_nonet'
  [void](Invoke-Step27 $c9g)
  [IO.File]::Delete($c9g.Installer)
  $run = Invoke-Step27 $c9g @('-Undo') (Join-Path $c9g.Dir 'gone\installer.exe')
  Check "9: the installer gone and no download - UNDO FAILED with the advice of Settings - Apps, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 UNDO FAILED: cannot download *Nothing was removed.*Windows Settings - Apps*') -and [IO.File]::Exists($c9g.State) -and [IO.File]::Exists((Join-Path $c9g.Target 'python.exe')))
  $c9h = New-PyCase 'undo_busy'
  [void](Invoke-Step27 $c9h)
  $sleeper = Set-FakePython $c9h.Target '3 15 3' 'sleeper.exe' "sleep_ms=60000`n"
  $sleepProc = Start-Process -FilePath $sleeper -ArgumentList '-c', 'x' -WindowStyle Hidden -PassThru
  $script:Started.Add($sleepProc)
  Start-Sleep -Milliseconds 500
  $run = Invoke-Step27 $c9h @('-Undo')
  Check "9: a program runs from the target folder - UNDO FAILED, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 UNDO FAILED: a program from $($c9h.Target) runs (sleeper PID $($sleepProc.Id))*") -and [IO.File]::Exists($c9h.State) -and ((Get-Calls $c9h).Count -eq 1))
  try { $sleepProc.Kill(); [void]$sleepProc.WaitForExit(5000) } catch { }
  $c9i = New-PyCase 'undo_code'
  [void](Invoke-Step27 $c9i)
  Write-Text (Join-Path $c9i.Inst 'fake_uninstall_mode.txt') '1603'
  $run = Invoke-Step27 $c9i @('-Undo')
  Check "9: the uninstaller ends with 1603 - UNDO FAILED with the code, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 UNDO FAILED: the Python uninstaller ended with code 1603 (a fatal error during the installation)*The record stays.') -and [IO.File]::Exists($c9i.State))

  "== 10. Step 12 on a temporary project"
  . $RecordSrc
  $p12 = Join-Path $TempRoot 'step12'
  $s12 = Join-Path $p12 'setup'
  [void][IO.Directory]::CreateDirectory($s12)
  Copy-Item -LiteralPath $Step12Src -Destination (Join-Path $s12 '12_l2db_import.ps1')
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $s12 '27_python_find.ps1')
  Copy-Item -LiteralPath $RecordSrc -Destination (Join-Path $s12 '09_build_record.ps1')
  $standIn = "# A stand-in of step 27 (PythonStepTest): says it ran, puts the record of the case, exits with stand_code.txt.`r`n" +
    "Set-Content -LiteralPath (Join-Path `$PSScriptRoot 'stand_ran.txt') -Value `$args.Count`r`n" +
    "`$standCode = [int](Get-Content -LiteralPath (Join-Path `$PSScriptRoot 'stand_code.txt'))`r`n" +
    "if (`$standCode -eq 0) { New-Item -ItemType Directory -Force -Path (Join-Path `$PSScriptRoot 'logs') | Out-Null; Copy-Item -LiteralPath (Join-Path `$PSScriptRoot 'stand_record.json') -Destination (Join-Path `$PSScriptRoot 'logs\27_python_state.json') -Force }`r`n" +
    "exit `$standCode`r`n"
  [IO.File]::WriteAllText((Join-Path $s12 '27_python.ps1'), $standIn, [Text.Encoding]::ASCII)
  Write-Text (Join-Path $p12 'kb\tools\l2db_import.py') "# stand-in, the fake python plays it`n"
  Write-Text (Join-Path $p12 'kb\other.json') '{"other": 1}'
  $kbJson = Join-Path $p12 'kb\l2db_quests.json'
  Write-Text $kbJson '{"old": 1}'
  (Get-Item -LiteralPath $kbJson).LastWriteTime = (Get-Date).AddHours(-2)
  $srvKb = Join-Path $p12 'server\game\data\aibots\kb'
  [void][IO.Directory]::CreateDirectory($srvKb)
  $buildRecord = Join-Path $p12 'server\setup_state\bots_built.txt'
  $pyDir12 = Join-Path $p12 "Py $CyrA $CyrB"
  $py12 = Set-FakePython $pyDir12 '3 12 1'
  $args12 = @('-LauncherCommand', 'l2py-no-launcher', '-VenvDir', (Join-Path $p12 'venv'), '-RegistryRoots', (Join-Path $p12 'reg'))
  $log12 = Join-Path $s12 'logs\12_l2db_import.log'
  $Home12 = Join-Path $p12 'home'
  [void][IO.Directory]::CreateDirectory($Home12)
  $readEnd12 = { $text12 = Read-Text $log12; @($text12.Split("`n") | Where-Object { $_ -match '^SETUP 12 ' }) | Select-Object -Last 1 }
  $snap = New-L2BuildRecord $p12
  Save-L2BuildRecord $buildRecord $snap.Text
  $recordBefore = (Read-Text $buildRecord).Split("`n")
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12
  $text12 = Read-Text $log12
  $runs12 = @((Read-Text ($py12 + '.runs')).Split("`n") | Where-Object { $_ })
  $wantRun12 = (Join-Path $p12 'kb\tools\l2db_import.py') + '|--kb|' + (Join-Path $p12 'kb') + '|--delay|2'
  Check "12: a Python in PATH under a folder with a space and Cyrillic - exit 0, SETUP 12 FINISHED (code $code12, end '$(& $readEnd12)')" (($code12 -eq 0) -and ((& $readEnd12) -like 'SETUP 12 FINISHED*') -and $text12.Contains("Python 3.12.1 (path): $py12"))
  Check "12: the python got the script and its arguments one by one ($($runs12.Count) runs, the last '$($runs12[$runs12.Count - 1])')" ($runs12[$runs12.Count - 1] -ceq $wantRun12)
  Check '12: the json written and copied to the server, step 27 not started' (([IO.File]::ReadAllText((Join-Path $srvKb 'l2db_quests.json')) -eq '{"exit": 0}') -and (-not [IO.File]::Exists((Join-Path $s12 'stand_ran.txt'))))
  $recordAfter = (Read-Text $buildRecord).Split("`n")
  $kbItem = Get-Item -LiteralPath $kbJson
  $wantRow = "file`tkb\l2db_quests.json`t$($kbItem.Length)`t$($kbItem.LastWriteTimeUtc.Ticks)`t$(Get-L2BuildHash $kbJson)"
  $otherSame = ($recordBefore.Count -eq $recordAfter.Count) -and (@(for ($i = 0; $i -lt $recordBefore.Count; $i++) { if (($recordBefore[$i] -cne $recordAfter[$i]) -and ($recordAfter[$i] -cne $wantRow)) { $i } }).Count -eq 0)
  Check "12: the build record - the line of kb\l2db_quests.json is the file now, every other line the same ($($recordAfter.Count) lines)" (($recordAfter -ccontains $wantRow) -and ($recordBefore -cnotcontains $wantRow) -and $otherSame -and $text12.Contains('build record: the line of kb\l2db_quests.json updated'))
  $verdict12 = Compare-L2BuildRecord $p12 $buildRecord @{}
  Check "12: the project against the record after the import - same ($($verdict12.State) $($verdict12.Changed -join ', '))" ($verdict12.State -eq 'same')
  [IO.File]::Delete($buildRecord)
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12
  Check "12: no build record - FINISHED, none made, a log line (code $code12)" (($code12 -eq 0) -and (-not [IO.File]::Exists($buildRecord)) -and (Read-Text $log12).Contains('build record: there is none'))
  $cutText = $snap.Text.Substring(0, $snap.Text.Length - 2)
  Write-Text $buildRecord $cutText
  $cutSha = Get-Sha $buildRecord
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12
  Check "12: a broken record (its last line cut) - not changed, a log line (code $code12)" (($code12 -eq 0) -and ((Get-Sha $buildRecord) -eq $cutSha) -and (Read-Text $log12).Contains('build record: not changed - its last line is cut'))
  $noRowText = ($snap.Text -split "`r`n" | Where-Object { $_ -notlike "file`tkb\l2db_quests.json`t*" }) -join "`r`n"
  Write-Text $buildRecord $noRowText
  $noRowSha = Get-Sha $buildRecord
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12
  Check "12: a record without the line of the json - not changed, a log line (code $code12)" (($code12 -eq 0) -and ((Get-Sha $buildRecord) -eq $noRowSha) -and (Read-Text $log12).Contains('build record: it has no line of kb\l2db_quests.json'))
  # Finding 3: step 09 runs (its lock held as Enter-L2StepLock holds it) - the record is not touched.
  $lock12Text = (Get-Body ([IO.File]::ReadAllText($Step12Src)) 'Test-L2StepLock').Extent.Text
  $lock09Text = (Get-Body ([IO.File]::ReadAllText((Join-Path $Root 'setup\09_build_bots.ps1'))) 'Test-L2StepLock').Extent.Text
  Check 'step 12: Test-L2StepLock is the same text as in setup\09_build_bots.ps1' ($lock12Text -and ($lock12Text -ceq $lock09Text))
  Save-L2BuildRecord $buildRecord $snap.Text
  $lockSha = Get-Sha $buildRecord
  $lock09 = Join-Path $s12 'logs\09_build_bots.lock'
  $held09 = New-Object IO.FileStream($lock09, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
  try { $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12 } finally { $held09.Dispose() }
  Check "12: step 09 runs (its lock held) - the json copied, the build record not touched, the log line (code $code12)" (($code12 -eq 0) -and ((Get-Sha $buildRecord) -eq $lockSha) -and (Read-Text $log12).Contains('build record not updated: step 09 is running - the bots step of the wizard asks to rebuild') -and ([IO.File]::ReadAllText((Join-Path $srvKb 'l2db_quests.json')) -eq '{"exit": 0}'))
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12
  Check "12: the lock released - the line is updated again (code $code12)" (($code12 -eq 0) -and ((Get-Sha $buildRecord) -ne $lockSha) -and (Read-Text $log12).Contains('build record: the line of kb\l2db_quests.json updated'))
  $mLock = Join-Path $TempRoot 'step12_mut_lock'
  Copy-Item -LiteralPath $p12 -Destination $mLock -Recurse
  Set-Mutant $Step12Src (Join-Path $mLock 'setup\12_l2db_import.ps1') 'the lock of step 09 not looked at' @("if ((Test-L2StepLock (Join-Path `$PSScriptRoot 'logs\09_build_bots.lock')).Held) {", 'if ($false) {')
  $mRecord = Join-Path $mLock 'server\setup_state\bots_built.txt'
  Save-L2BuildRecord $mRecord (New-L2BuildRecord $mLock).Text
  $mLockSha = Get-Sha $mRecord
  $heldM = New-Object IO.FileStream((Join-Path $mLock 'setup\logs\09_build_bots.lock'), [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
  try { [void](Invoke-Ps (Join-Path $mLock 'setup\12_l2db_import.ps1') @('-LauncherCommand', 'l2py-no-launcher', '-VenvDir', (Join-Path $mLock 'venv'), '-RegistryRoots', (Join-Path $mLock 'reg')) @((Join-Path $mLock "Py $CyrA $CyrB")) $Home12) } finally { $heldM.Dispose() }
  Check '12 (proof): without the look at the lock the record is changed while step 09 runs' ((Get-Sha $mRecord) -ne $mLockSha)
  # Finding 3: the record removed (step 09 started) or changed between the read and the save - Update-L2BuildRecordFile leaves it so.
  # The moment: Get-L2BuildHash of the json, called after the read and before the save, does it first (a stand-in of this harness).
  $hashOriginal = ${function:Get-L2BuildHash}
  $script:HashHook = $null
  Set-Item function:Get-L2BuildHash { param([string]$Path) if ($script:HashHook) { & $script:HashHook }; & $hashOriginal $Path }
  $raceRuns = {
    param([string]$Title)
    Write-Text $kbJson ('{"race": "' + $Title + '"}')
    Save-L2BuildRecord $buildRecord $snap.Text
    $script:HashHook = { [IO.File]::Delete($buildRecord) }
    $goneLine = Update-L2BuildRecordFile -RootDir $p12 -RecordPath $buildRecord -RelPath 'kb\l2db_quests.json'
    $goneOk = (-not [IO.File]::Exists($buildRecord)) -and (-not [IO.File]::Exists($buildRecord + '.tmp')) -and $goneLine.Contains('removed meanwhile')
    Save-L2BuildRecord $buildRecord $snap.Text
    $otherText = $snap.Text.Replace("format`t1`r`n", "format`t1`r`nfile`tsrc\other.java`t1`t1`t$('A' * 64)`r`n")
    $script:HashHook = { Save-L2BuildRecord $buildRecord $otherText }
    $otherLine = Update-L2BuildRecordFile -RootDir $p12 -RecordPath $buildRecord -RelPath 'kb\l2db_quests.json'
    $otherOk = ((Read-Text $buildRecord) -ceq $otherText.Replace("`r`n", "`n")) -and $otherLine.Contains('changed meanwhile')
    $script:HashHook = $null
    return @($goneOk, $otherOk, $goneLine, $otherLine)
  }
  $race = & $raceRuns 'step'
  Check "build record: removed between the read and the save - not written back, no .tmp left ('$($race[2])')" $race[0]
  Check "build record: changed between the read and the save - the other text stays ('$($race[3])')" $race[1]
  $recordText = [IO.File]::ReadAllText($RecordSrc)
  $resurrect = $recordText.Replace("    `$notSaved = Save-L2BuildRecordIfSame `$RecordPath `$readBytes ((`$lines -join ""``r``n"") + ""``r``n"")", "    Save-L2BuildRecord `$RecordPath ((`$lines -join ""``r``n"") + ""``r``n""); `$notSaved = ''")
  Check 'mutant ''the save of Update-L2BuildRecordFile through Save-L2BuildRecord'': the fix is taken back in the copy' ($resurrect -ne $recordText)
  Set-Item function:Update-L2BuildRecordFile (Get-Body $resurrect 'Update-L2BuildRecordFile').Body.GetScriptBlock()
  $raceM = & $raceRuns 'mutant'
  Set-Item function:Update-L2BuildRecordFile (Get-Body $recordText 'Update-L2BuildRecordFile').Body.GetScriptBlock()
  Set-Item function:Get-L2BuildHash $hashOriginal
  Check 'build record (proof): saved through Save-L2BuildRecord the removed record comes back and the changed one is overwritten' ((-not $raceM[0]) -and (-not $raceM[1]) -and [IO.File]::Exists($buildRecord))
  Save-L2BuildRecord $buildRecord $noRowText
  # Mutant: the run line of step 12 as it was (cmd /c with the path in one string) - the path with a space breaks it.
  $m12 = Join-Path $TempRoot 'step12_mutant'
  Copy-Item -LiteralPath $p12 -Destination $m12 -Recurse
  $oldRun = '  & cmd /c "$pyExe `"$script`" --kb `"$kb`" --delay 2 2>&1" | ForEach-Object { Log "  $_" }'
  Set-Mutant $Step12Src (Join-Path $m12 'setup\12_l2db_import.ps1') 'the run of python through cmd /c' @('  & $pyExe @pyPre $script --kb $kb --delay 2 2>&1 | ForEach-Object { Log "  $_" }', $oldRun)
  $pyDirM = Join-Path $m12 "Py $CyrA $CyrB"
  Remove-Item -LiteralPath (Join-Path $m12 'server\game\data\aibots\kb\l2db_quests.json') -Force
  $codeM = Invoke-Ps (Join-Path $m12 'setup\12_l2db_import.ps1') @('-LauncherCommand', 'l2py-no-launcher', '-VenvDir', (Join-Path $m12 'venv'), '-RegistryRoots', (Join-Path $m12 'reg')) @($pyDirM) $Home12
  Check "12 (proof): through cmd /c the python under a folder with a space does not run the import (code $codeM)" (($codeM -ne 0) -and (-not [IO.File]::Exists((Join-Path $m12 'server\game\data\aibots\kb\l2db_quests.json'))))
  # No Python anywhere: the stand-in of step 27 puts a record whose target has a python, step 12 finds it.
  $t12 = Join-Path $p12 "Target $CyrA\Python315"
  [void](Set-FakePython $t12 '3 15 3')
  $standRecord = [ordered]@{ format = 1; state = 'installed'; version = '3.15.3'; target_dir = $t12; installer = 'backup\python\python-3.15.3-amd64.exe'; sha256 = $FakeSha; url = 'stand-in'
    user_sid = $MySid; installer_pid = 0; started_utc = '2026-12-10T00:00:00Z'; finished_utc = '2026-12-10T00:01:00Z'; exit_code = 0; user_path_before = '' }
  Write-Text (Join-Path $s12 'stand_record.json') (ConvertTo-Json -InputObject $standRecord)
  Write-Text (Join-Path $s12 'stand_code.txt') '0'
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @() $Home12
  $text12 = Read-Text $log12
  Check "12: no Python - step 27 started (no arguments), its record gives the Python, FINISHED (code $code12, end '$(& $readEnd12)')" (($code12 -eq 0) -and ((& $readEnd12) -like 'SETUP 12 FINISHED*') -and ((Read-Text (Join-Path $s12 'stand_ran.txt')).Trim() -eq '0') -and $text12.Contains('Python 3 not found - running step 27') -and $text12.Contains("Python 3.15.3 (step27): $(Join-Path $t12 'python.exe')"))
  [IO.File]::Delete((Join-Path $s12 'logs\27_python_state.json'))
  [IO.File]::Delete((Join-Path $s12 'stand_ran.txt'))
  Write-Text (Join-Path $s12 'stand_code.txt') '1'
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @() $Home12
  Check "12: no Python and step 27 exits 1 - exit 1, SETUP 12 FAILED with the text (code $code12, end '$(& $readEnd12)')" (($code12 -eq 1) -and ((& $readEnd12) -ceq 'SETUP 12 FAILED: Python 3 was not found and step 27 did not install it - see setup\logs\27_python.log; or install Python 3 from python.org yourself and run this step again') -and [IO.File]::Exists((Join-Path $s12 'stand_ran.txt')))
  # Without 27_python_find.ps1 next to it: the three old candidates (python of PATH here), step 27 not started.
  [IO.File]::Delete((Join-Path $s12 '27_python_find.ps1'))
  [IO.File]::Delete((Join-Path $s12 'stand_ran.txt'))
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @($pyDir12) $Home12
  $text12 = Read-Text $log12
  Check "12: without 27_python_find.ps1 - the old candidates (python), FINISHED, step 27 not started (code $code12, end '$(& $readEnd12)')" (($code12 -eq 0) -and ((& $readEnd12) -like 'SETUP 12 FINISHED*') -and $text12.Contains('Python: python') -and (-not [IO.File]::Exists((Join-Path $s12 'stand_ran.txt'))))
  $code12 = Invoke-Ps (Join-Path $s12 '12_l2db_import.ps1') $args12 @() $Home12
  Check "12: without 27_python_find.ps1 and without a Python - the old refusal text (code $code12, end '$(& $readEnd12)')" (($code12 -eq 1) -and ((& $readEnd12) -ceq 'SETUP 12 FAILED: Python 3 not found (py / python / %USERPROFILE%\.venv). Install Python 3 and run again.') -and (-not [IO.File]::Exists((Join-Path $s12 'stand_ran.txt'))))

  "== 16. The start: the log first, the find file and the parameters inside the try (finding 2)"
  $earlier = "27_python earlier`r`nSETUP 27 FINISHED: Python 3.15.3 is installed (an earlier run)`r`n"
  $c12a = New-PyCase 'nofind'
  [IO.File]::Delete($c12a.Find)
  Write-Text $c12a.Log $earlier
  $run = Invoke-Step27 $c12a
  $noFindOk = { param($runNow) ($runNow.Code -eq 1) -and ($runNow.End -like 'SETUP 27 FAILED: setup\27_python_find.ps1 is not next to this step*') -and (-not $runNow.Log.Contains('an earlier run')) }
  Check "16: no 27_python_find.ps1 next to the step - exit 1, SETUP 27 FAILED in a new log, not the FINISHED of the earlier run (code $($run.Code), end '$($run.End)')" (& $noFindOk $run)
  $c12m = New-PyCase 'mut_find_outside'
  [IO.File]::Delete($c12m.Find)
  Write-Text $c12m.Log $earlier
  Set-Mutant $StepSrc $c12m.Step 'the find file dot-sourced before the log, outside the try' @("  . `$findScript`r`n", '', "`$ErrorActionPreference = 'Stop'`r`n", "`$ErrorActionPreference = 'Stop'`r`n. (Join-Path `$PSScriptRoot '27_python_find.ps1')`r`n")
  $run = Invoke-Step27 $c12m
  Check "16 (proof): dot-sourced outside the try the log keeps the earlier FINISHED (code $($run.Code), end '$($run.End)')" (-not (& $noFindOk $run))
  $c12b = New-PyCase 'badtarget'
  $c12b.Target = 'C:\l2py|bad'
  Write-Text $c12b.Log $earlier
  $run = Invoke-Step27 $c12b
  Check "16: a -TargetDir that is not a path - exit 1, SETUP 27 FAILED in a new log (code $($run.Code), end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 FAILED: -TargetDir '$($c12b.Target)' is not a folder path - *Nothing was changed.") -and (-not $run.Log.Contains('an earlier run')) -and ((Get-Calls $c12b).Count -eq 0))
  $c12c = New-PyCase 'nolog'
  Write-Text (Join-Path $c12c.Dir 'blocker') "a file where the log folder should be`n"
  $c12c.Log = Join-Path $c12c.Dir 'blocker\logs\27_python.log'
  $outRun = Invoke-PsOut $c12c.Step (Get-Step27Args $c12c @() $FakeInstaller $FakeSha $FakeBytes) $c12c.PathDirs
  Check "16: the log cannot be started - exit 1, SETUP 27 FAILED: the log ... on the screen, nothing else done (code $($outRun.Code))" (($outRun.Code -eq 1) -and ($outRun.Out -match 'SETUP 27 FAILED: the log .* cannot be started') -and ((Get-Calls $c12c).Count -eq 0) -and (-not [IO.File]::Exists($c12c.State)))
  $outRun = Invoke-PsOut $c12c.Step (Get-Step27Args $c12c @('-Undo') $FakeInstaller $FakeSha $FakeBytes) $c12c.PathDirs
  Check "16: the same for the undo - SETUP 27 UNDO FAILED on the screen (code $($outRun.Code))" (($outRun.Code -eq 1) -and ($outRun.Out -match 'SETUP 27 UNDO FAILED: the log .* cannot be started'))
  $n12 = Join-Path $TempRoot 'step12_nolog'
  [void][IO.Directory]::CreateDirectory((Join-Path $n12 'setup'))
  Copy-Item -LiteralPath $Step12Src -Destination (Join-Path $n12 'setup\12_l2db_import.ps1')
  Write-Text (Join-Path $n12 'setup\logs') "a file where the log folder should be`n"
  $outRun = Invoke-PsOut (Join-Path $n12 'setup\12_l2db_import.ps1') @('-LauncherCommand', 'l2py-no-launcher') @()
  Check "16: step 12 whose log cannot be started - exit 1, SETUP 12 FAILED: the log ... on the screen (code $($outRun.Code))" (($outRun.Code -eq 1) -and ($outRun.Out -match 'SETUP 12 FAILED: the log .* cannot be started'))

  "== 13. The print of python.exe: a Python put there again is not the one step 27 installed (finding 1)"
  $notOurs = 'the Python in {0} is not the one step 27 installed (it was reinstalled or replaced) - remove it via Windows Settings - Apps if you want; nothing was changed'
  $reinstall = {
    param($Case)
    $exeAt = Join-Path $Case.Target 'python.exe'
    $wasCreated = (New-Object IO.FileInfo($exeAt)).CreationTimeUtc
    [IO.File]::Delete($exeAt)
    Copy-Item -LiteralPath (Join-Path $Case.Inst 'payload_python.exe') -Destination $exeAt
    # As NTFS gives a file made again more than 15 s after the delete (within 15 s tunneling gives the old creation time back).
    (New-Object IO.FileInfo($exeAt)).CreationTimeUtc = $wasCreated.AddSeconds(20)
  }
  $c13 = New-PyCase 'reinstalled'
  [void](Invoke-Step27 $c13)
  $print13 = (Read-State $c13).python_exe_print
  & $reinstall $c13
  $nowPrint13 = Get-ExePrint $c13.Target
  $before13 = Get-Sha $c13.State
  Check "13: the Python put again - same length and write time, another creation time ($print13 -> $nowPrint13)" ((($print13 -split '\|')[0] -eq ($nowPrint13 -split '\|')[0]) -and (($print13 -split '\|')[2] -eq ($nowPrint13 -split '\|')[2]) -and ($print13 -cne $nowPrint13))
  $run = Invoke-Step27 $c13 @('-Undo')
  Check "13: the undo - exit 1, UNDO FAILED with the text exactly, python.exe and the record stay, no uninstall (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 27 UNDO FAILED: ' + ($notOurs -f $c13.Target))) -and [IO.File]::Exists((Join-Path $c13.Target 'python.exe')) -and ((Get-Sha $c13.State) -eq $before13) -and ((Get-Calls $c13).Count -eq 1))
  $run = Invoke-Step27 $c13
  Check "13: the install - exit 1, FAILED with the same text, nothing installed, the record stays (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq ('SETUP 27 FAILED: ' + ($notOurs -f $c13.Target))) -and ((Get-Sha $c13.State) -eq $before13) -and ((Get-Calls $c13).Count -eq 1))
  $c13m = New-PyCase 'mut_print_undo'
  [void](Invoke-Step27 $c13m)
  & $reinstall $c13m
  Set-Mutant $StepSrc $c13m.Step 'the print check of the undo off' @('  if ($undoRefusal) { throw $undoRefusal }', '')
  $run = Invoke-Step27 $c13m @('-Undo')
  Check "13 (proof): without the print check the undo removes the Python put there again (code $($run.Code))" (($run.Code -eq 0) -and (-not [IO.File]::Exists((Join-Path $c13m.Target 'python.exe'))))
  $c13n = New-PyCase 'mut_print_install'
  [void](Invoke-Step27 $c13n)
  & $reinstall $c13n
  Set-Mutant $StepSrc $c13n.Step 'the print check of the install off' @('        if ($printRefusal) { throw $printRefusal }', '')
  $run = Invoke-Step27 $c13n
  Check "13 (proof): without the print check the install says installed by this step (end '$($run.End)')" ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 installed by this step answers*')
  $c13b = New-PyCase 'installing_noprint'
  [void](Invoke-Step27 $c13b)
  $noPrint = Read-State $c13b
  $noPrint.state = 'installing'
  $noPrint.python_exe_print = $null
  Write-Text $c13b.State (ConvertTo-Json -InputObject $noPrint)
  $before13b = Get-Sha $c13b.State
  $run = Invoke-Step27 $c13b @('-Undo')
  Check "13: the undo of a record 'installing' without a print - UNDO FAILED run 27_python.bat first, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 UNDO FAILED: the record of step 27 * says installing and has no print of *run 27_python.bat first*Nothing was changed.') -and ((Get-Sha $c13b.State) -eq $before13b) -and ((Get-Calls $c13b).Count -eq 1))
  $run = Invoke-Step27 $c13b
  $state13b = Read-State $c13b
  Check "13: then the install run - installed, with the print of now (end '$($run.End)')" (($run.Code -eq 0) -and ($state13b.state -eq 'installed') -and ($state13b.python_exe_print -ceq (Get-ExePrint $c13b.Target)))
  $run = Invoke-Step27 $c13b @('-Undo')
  Check "13: then the undo - UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 UNDO FINISHED: Python 3.15.3 removed*'))
  $c13p = New-PyCase 'part_undo' 'part:1603'
  $run = Invoke-Step27 $c13p
  $state13p = Read-State $c13p
  Check "13: a failed install that left python.exe - the record installing keeps its print (end '$($run.End)')" (($run.Code -eq 1) -and ($state13p.state -eq 'installing') -and ($state13p.python_exe_print -ceq (Get-ExePrint $c13p.Target)))
  $run = Invoke-Step27 $c13p @('-Undo')
  Check "13: its undo, as the FAILED line advises - UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 UNDO FINISHED: Python 3.15.3 removed*'))

  "== 14. The record is checked; the undo takes the installer, URL and SHA-256 only from the step (finding 5)"
  $c14 = New-PyCase 'record_outside'
  [void](Invoke-Step27 $c14)
  $victim = Join-Path $c14.Dir "outside $CyrA\python-3.15.3-amd64.exe"
  Write-Text $victim "victim`n"
  $outside = Read-State $c14
  $outside.installer = $victim
  Write-Text $c14.State (ConvertTo-Json -InputObject $outside)
  $before14 = Get-Sha $c14.State
  $run = Invoke-Step27 $c14 @('-Undo')
  Check "14: installer of the record outside the installer folder - UNDO FAILED damaged, that file whole, python.exe and the record stay, no uninstall (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 UNDO FAILED: the record of step 27 * cannot be used: it is damaged: installer '*' is not inside *. Nothing was changed.") -and ((Read-Text $victim) -eq "victim`n") -and [IO.File]::Exists((Join-Path $c14.Target 'python.exe')) -and ((Get-Sha $c14.State) -eq $before14) -and ((Get-Calls $c14).Count -eq 1))
  $run = Invoke-Step27 $c14
  Check "14: the same record and the install - FAILED damaged, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 27 FAILED: the record of step 27 * cannot be used: it is damaged: installer*') -and ((Read-Text $victim) -eq "victim`n") -and ((Get-Sha $c14.State) -eq $before14) -and ((Get-Calls $c14).Count -eq 1))
  $c14m = New-PyCase 'mut_record_installer'
  [void](Invoke-Step27 $c14m)
  $victimM = Join-Path $c14m.Dir 'outside\python-3.15.3-amd64.exe'
  Write-Text $victimM "victim`n"
  $outsideM = Read-State $c14m
  $outsideM.installer = $victimM
  Write-Text $c14m.State (ConvertTo-Json -InputObject $outsideM)
  Set-Mutant $StepSrc $c14m.Step 'the installer field trusted' @('  elseif (-not (Test-L2PyInstallerField ([string]$data.installer))) {', '  elseif ($false) {', '  $installer = Get-L2PyInstaller $InstallerUrl $InstallerSha256 $InstallerBytes $InstallerFile $true ''nothing was removed'' $noNet', '  $installer = Get-L2PyInstaller $InstallerUrl $InstallerSha256 $InstallerBytes ([string]$ours.installer) $true ''nothing was removed'' $noNet')
  [void](Invoke-Step27 $c14m @('-Undo'))
  Check '14 (proof): with the field trusted the undo deletes and replaces the file outside the installer folder' ((Read-Text $victimM) -ne "victim`n")
  $c14u = New-PyCase 'record_url'
  [void](Invoke-Step27 $c14u)
  [IO.File]::Delete($c14u.Installer)
  $otherUrl = Read-State $c14u
  $otherUrl.url = Join-Path $c14u.Dir 'elsewhere\python-3.15.3-amd64.exe'
  Write-Text $c14u.State (ConvertTo-Json -InputObject $otherUrl)
  $run = Invoke-Step27 $c14u @('-Undo')
  $calls14u = Get-Calls $c14u
  Check "14: url of the record another (not there) - not used: the installer downloaded from the address of the step, UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 UNDO FINISHED: Python 3.15.3 removed*') -and $run.Log.Contains("Downloading $FakeInstaller ") -and (-not $run.Log.Contains('elsewhere')) -and ($calls14u.Count -eq 2))
  $c14um = New-PyCase 'mut_record_url'
  [void](Invoke-Step27 $c14um)
  [IO.File]::Delete($c14um.Installer)
  $otherUrlM = Read-State $c14um
  $otherUrlM.url = Join-Path $c14um.Dir 'elsewhere\python-3.15.3-amd64.exe'
  Write-Text $c14um.State (ConvertTo-Json -InputObject $otherUrlM)
  Set-Mutant $StepSrc $c14um.Step 'the url of the record used' @('  $installer = Get-L2PyInstaller $InstallerUrl $InstallerSha256 $InstallerBytes $InstallerFile $true ''nothing was removed'' $noNet', '  $installer = Get-L2PyInstaller ([string]$ours.url) $InstallerSha256 $InstallerBytes $InstallerFile $true ''nothing was removed'' $noNet')
  $run = Invoke-Step27 $c14um @('-Undo')
  Check "14 (proof): with the url of the record the undo downloads from it (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*cannot download*elsewhere*'))
  $c14v = New-PyCase 'record_version'
  [void](Invoke-Step27 $c14v)
  $otherVersion = Read-State $c14v
  $otherVersion.version = '3.15.2'
  Write-Text $c14v.State (ConvertTo-Json -InputObject $otherVersion)
  $run = Invoke-Step27 $c14v @('-Undo')
  Check "14: version of the record not the pinned one - UNDO FAILED damaged, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 UNDO FAILED: the record of step 27 * cannot be used: it is damaged: version '3.15.2', this step installs 3.15.3. Nothing was changed.") -and [IO.File]::Exists((Join-Path $c14v.Target 'python.exe')) -and ((Get-Calls $c14v).Count -eq 1))
  $c14t = New-PyCase 'record_dotdot'
  [void](Invoke-Step27 $c14t)
  $dotdot = Read-State $c14t
  $dotdot.target_dir = (Join-Path $c14t.Dir 'x\..') + '\' + (Split-Path -Leaf (Split-Path -Parent $c14t.Target)) + '\Python315'
  Write-Text $c14t.State (ConvertTo-Json -InputObject $dotdot)
  $run = Invoke-Step27 $c14t @('-Undo')
  Check "14: target_dir of the record with '..' - UNDO FAILED, not a full path, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 27 UNDO FAILED: the record of step 27 * cannot be used: target_dir '*' is not a full path. Nothing was changed.") -and [IO.File]::Exists((Join-Path $c14t.Target 'python.exe')) -and ((Get-Calls $c14t).Count -eq 1))

  "== 15. An installer that leaves a child with its handles: the step does not wait for it (finding 4)"
  $c15 = New-PyCase 'child' 'child'
  Write-Text (Join-Path $c15.Inst 'fake_child_ms.txt') '20000'
  $childWatch = [Diagnostics.Stopwatch]::StartNew()
  $run = Invoke-Step27 $c15
  $childMs = $childWatch.ElapsedMilliseconds
  $childAlive = [bool](Get-Process -Id ([int](Read-Text (Join-Path $c15.Inst 'fake_child_pid.txt'))) -ErrorAction SilentlyContinue)
  Stop-FakeChild $c15.Inst
  Check "15: the installer ends, its child lives 20 s - FINISHED in $childMs ms while the child still ran ($childAlive) (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 27 FINISHED: Python 3.15.3 is installed*') -and $childAlive -and ($childMs -lt 15000))
  $c15m = New-PyCase 'mut_child' 'child'
  Write-Text (Join-Path $c15m.Inst 'fake_child_ms.txt') '20000'
  Set-Mutant $StepSrc $c15m.Step 'the output of the installer read' @('  $started = Start-L2PyProcess $installer $installArgs $false', '  $started = Start-L2PyProcess $installer $installArgs $true')
  $childWatch = [Diagnostics.Stopwatch]::StartNew()
  [void](Invoke-Step27 $c15m)
  $childMsM = $childWatch.ElapsedMilliseconds
  Stop-FakeChild $c15m.Inst
  Check "15 (proof): reading the output of the installer the step waits for its child ($childMsM ms)" ($childMsM -ge 18000)

  "== 11. The harness refuses a bad -TempRoot"
  $guardFull = Join-Path $TempRoot 'guard_full'
  Write-Text (Join-Path $guardFull 'keep.txt') "keep`n"
  $guardInside = Join-Path $Root 'python_harness_tmp'
  foreach ($guardRun in @(@($guardFull, 'it is not empty'), @($guardInside, 'it is inside'))) {
    $keepPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $guardOut = & $PsExe -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath -TempRoot $guardRun[0] 2>&1 | Out-String
    $guardCode = $LASTEXITCODE
    $ErrorActionPreference = $keepPref
    Check "11: -TempRoot $($guardRun[0]) - REFUSED before any action, '$($guardRun[1])' (exit $guardCode)" (($guardCode -eq 1) -and $guardOut.Contains('REFUSED') -and $guardOut.Contains($guardRun[1]) -and (-not $guardOut.Contains('== Fakes')))
  }
  Check '11: after the refusals keep.txt is alone, no folder made in this project' ((@([IO.Directory]::GetFileSystemEntries($guardFull)).Count -eq 1) -and (-not (Test-Path -LiteralPath $guardInside)))
} finally {
  foreach ($leftProc in $script:Started) { try { if (-not $leftProc.HasExited) { $leftProc.Kill() } } catch { } }
  foreach ($childFile in @(Get-ChildItem -LiteralPath $TempRoot -Recurse -Filter 'fake_child_pid.txt' -File -ErrorAction SilentlyContinue)) { Stop-FakeChild $childFile.DirectoryName }
  Remove-Item -LiteralPath 'Env:\L2PYTEST_NW' -ErrorAction SilentlyContinue
}

""
$elapsed = [Math]::Round($Watch.Elapsed.TotalSeconds, 1)
if ($script:Failed -eq 0) {
  foreach ($made in @([IO.Directory]::GetFileSystemEntries($TempRoot))) { Remove-Item -LiteralPath $made -Recurse -Force }
  if ($CreatedTop) {
    $probe = $TempRoot
    while ($probe -and [IO.Directory]::Exists($probe) -and (@([IO.Directory]::GetFileSystemEntries($probe)).Count -eq 0)) {
      [IO.Directory]::Delete($probe)
      if ($probe -ieq $CreatedTop) { break }
      $probe = Split-Path -Parent $probe
    }
  }
  "ALL OK, $($script:Checks) ($elapsed s)"
  exit 0
}
"FAILED $($script:Failed) of $($script:Checks) ($elapsed s) - the cases are kept in $TempRoot"
exit 1
