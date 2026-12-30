# Harness of step 28 (setup\28_git.ps1 - MinGit into tools\git, 14.12 owner's quiz), its find file (setup\28_git_find.ps1) and of the
# Git part of steps 01 and 23: real runs of the steps on copies in temporary projects, never on this project and never with a network.
#  - The download (30.12, setup\36_download_lib.ps1) breaks off, stands still, answers nothing at a small file server on 127.0.0.1 - the
#    one of ClientGeodataStepTest.ps1, taken out of it by its text. In the copies of the library a new try waits 0 s, not 5.
#  - Fakes built here: fake_git.exe (Add-Type, ConsoleApplication) - by <exe>.cfg: version=<v> ("git version <v>" for --version, 0
#    for anything else), sleep_ms=<n>, proxy=<a real git.exe> (every call goes to that git, its exit code back); "--busy <ms>" only
#    sleeps (a program running from tools\git); each run is a line in <exe>.runs. Fake MinGit archives (System.IO.Compression):
#    cmd\git.exe (the fake) + its cfg, etc\gitconfig, mingw64\bin, usr\, LICENSE.txt - good, wrong version, zip-slip ('..\' and full
#    path names, last in the archive); a wrong size and a wrong SHA-256 are given by the parameters of the step.
#  - Every run of step 28 gets -ArchiveUrl (a local path, file:// or that server - any other http / https / ftp is refused), -ArchiveSha256 /
#    -ArchiveBytes of the fake, -RegistryRoots / -KnownDirs / -MachinePath / -UserPath 'none' (or a stand-in) and PATH of its process
#    = the folders of the case + System32; the target, the record, the archive folder, the log and the lock are the defaults of the
#    copy (its own project folder).
#  - Steps 01 and 23: copies in temporary projects with a stand-in step 28 (it puts a fake MinGit into tools\git of its project, or
#    fails); step 01 with Invoke-WebRequest replaced by a refusal (put right after its param block, found by the parser); step 23
#    through a wrapper that answers "no java server runs", against a local bare repository built here with the real git of PATH
#    (its tools\git\cmd\git.exe is a proxy to that git).
#  - No process started here inherits MSYSTEM (Invoke-Exe): the steps are started from a .bat, which never has it. A harness started
#    from Git Bash passes MSYSTEM=MINGW64 on, PATH of Git Bash gives mingw64\bin\git.exe (not the cmd\git.exe wrapper of a player), and
#    that git with MSYSTEM and without usr\bin in PATH (as here) dies in a fetch from a folder: 0xC0000005, not a word (29.12).
#  - A fix is proven by a "mutant": a copy with that fix taken back - the check that passes on the step must fail on it.
#  - The texts of the steps are read with every line end made CRLF (the checks and the mutants do not depend on the line ends).
# -RealArchive <path to MinGit-2.56.1.2-64-bit.zip>: the real archive unpacked by the real step into the temporary root (file://,
# the pinned size and SHA-256), git --version asked, the undo; without it - a SKIPPED line, not counted.
# -TempRoot must be absent or empty, outside any project tree (no CLAUDE.md in it or above), without spaces and non-English letters
# (step 01 refuses such a folder); when nothing failed only what this run made is removed, otherwise everything is kept for a look.
# Result: ALL OK, N (exit 0); FAILED k of N (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\GitStepTest.ps1 -TempRoot <folder> [-RealArchive <zip>]
param([Parameter(Mandatory)][string]$TempRoot, [string]$RealArchive = '')
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$StepSrc = Join-Path $Root 'setup\28_git.ps1'
$FindSrc = Join-Path $Root 'setup\28_git_find.ps1'
$GetSrc = Join-Path $Root 'setup\36_download_lib.ps1'
$Step01Src = Join-Path $Root 'setup\01_setup.ps1'
$Step23Src = Join-Path $Root 'setup\23_update.ps1'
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
if ((-not $refusal) -and (($TempRoot -match '\s') -or ($TempRoot -match '[^\x00-\x7F]'))) { $refusal = 'it has a space or non-English letters (step 01 refuses such a project folder)' }
if ((-not $refusal) -and $RealArchive -and (-not [IO.File]::Exists($RealArchive))) { $refusal = "-RealArchive $RealArchive is not a file" }
if ($refusal) { "REFUSED: -TempRoot $TempRoot - $refusal; give a new or empty folder outside the project. Nothing was done."; exit 1 }
$CreatedTop = $null
$probe = $TempRoot
while ($probe -and (-not [IO.Directory]::Exists($probe))) { $CreatedTop = $probe; $probe = Split-Path -Parent $probe }
[void][IO.Directory]::CreateDirectory($TempRoot)
# Cyrillic letters without putting them in this ASCII file: "Imya", "Fam".
$CyrA = -join @([char]0x0418, [char]0x043C, [char]0x044F)
$CyrB = -join @([char]0x0424, [char]0x0430, [char]0x043C)
$BasePath = @((Join-Path $env:SystemRoot 'System32'), (Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0'), (Join-Path $env:SystemRoot 'System32\Wbem'))
$Pinned = '2.56.1.windows.2'
$ArchiveName = 'MinGit-2.56.1.2-64-bit.zip'
$RealGit = [string](@(Get-Command git -CommandType Application -ErrorAction SilentlyContinue) | Select-Object -First 1).Source
$script:Started = New-Object 'System.Collections.Generic.List[object]'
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
  return ([IO.File]::ReadAllText($FilePath)).TrimStart([char]0xFEFF).Replace("`r`n", "`n")
}
function Read-Crlf {
  param([string]$FilePath)
  return ([IO.File]::ReadAllText($FilePath) -replace '\r?\n', "`r`n")
}
function Get-Sha {
  param([string]$FilePath)
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { $digest = $hasher.ComputeHash([IO.File]::ReadAllBytes($FilePath)) } finally { $hasher.Dispose() }
  return (-join ($digest | ForEach-Object { $_.ToString('x2') }))
}
# Every file of a folder: "<relative path>|<SHA-256>", sorted, one text ('' - no folder); the .runs files of the fake git left out.
function Get-DirPrint {
  param([string]$Folder)
  if (-not [IO.Directory]::Exists($Folder)) { return '' }
  $rows = foreach ($file in @(Get-ChildItem -LiteralPath $Folder -Recurse -Force -File | Where-Object { $_.Extension -ne '.runs' })) { "$($file.FullName.Substring($Folder.Length + 1))|$(Get-Sha $file.FullName)" }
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
function Get-Body {
  param([string]$ScriptText, [string]$FunctionName)
  $errs = $null; $tokens = $null
  $ast = [System.Management.Automation.Language.Parser]::ParseInput($ScriptText, [ref]$tokens, [ref]$errs)
  if ($errs.Count -gt 0) { return $null }
  return ($ast.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Name -eq $FunctionName) }, $true) | Select-Object -First 1)
}
# PowerShell names are case-blind: in files dot-sourced together a script-scope name has one spelling in all of them, and inside one
# function one spelling per name (as UpdateWizardTest).
function Get-NameClashes {
  param([string[]]$Files)
  $automatic = @('_', 'args', 'this', 'null', 'true', 'false', 'matches', 'lastexitcode', 'psscriptroot', 'myinvocation', 'erroractionpreference', 'input', 'psboundparameters', 'host', 'pid', 'home', 'error', 'foreach', 'switch', 'sender', 'eventargs', 'pscmdlet', 'progresspreference', 'pshome')
  $names = New-Object 'System.Collections.Generic.List[object]'
  foreach ($file in $Files) {
    $tree = [System.Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    foreach ($var in $tree.FindAll({ param($node) $node -is [System.Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $path = $var.VariablePath.UserPath
      $varName = $path -replace '^(script|global|local|private|using):', ''
      if (($varName -match ':') -or ($automatic -contains $varName.ToLowerInvariant())) { continue }
      $owner = $var.Parent
      while ($owner -and (-not ($owner -is [System.Management.Automation.Language.FunctionDefinitionAst]))) { $owner = $owner.Parent }
      $names.Add([pscustomobject]@{ Name = $varName; Script = (($path -match '^script:') -or (-not $owner)); Owner = $owner; Where = "$(Split-Path -Leaf $file):$($var.Extent.StartLineNumber)" })
    }
  }
  $clashes = @()
  foreach ($entry in @($names | Where-Object { $_.Script })) {
    $other = @($names | Where-Object { ($_.Name -ieq $entry.Name) -and ($_.Name -cne $entry.Name) } | Select-Object -First 1)
    if ($other.Count -gt 0) { $clashes += "`$$($entry.Name) ($($entry.Where)) ~ `$$($other[0].Name) ($($other[0].Where))" }
  }
  foreach ($group in @($names | Where-Object { $_.Owner } | Group-Object { "$($_.Owner.Extent.File)|$($_.Owner.Extent.StartOffset)" })) {
    $first = @{}
    foreach ($entry in $group.Group) {
      $low = $entry.Name.ToLowerInvariant()
      if (-not $first.ContainsKey($low)) { $first[$low] = $entry.Name }
      elseif ($first[$low] -cne $entry.Name) { $clashes += "in $($entry.Owner.Name): `$$($first[$low]) ~ `$$($entry.Name) ($($entry.Where))" }
    }
  }
  return @($clashes | Sort-Object -Unique)
}
# The ls-files pathspecs the leftovers query of a ZIP install gives to git: Get-L2Extras of $TreeText runs here with a git that only
# writes down what it is asked (nothing - no such function, or no query over the whole folder).
function Get-ZipPathspecs {
  param([string]$TreeText)
  $extrasFn = Get-Body $TreeText 'Get-L2Extras'
  if (-not $extrasFn) { return @() }
  $asked = New-Object 'System.Collections.Generic.List[object]'
  function Invoke-L2Git { param($Dir, [string[]]$GitArgs, [int]$TimeoutMs = 0, [hashtable]$ExtraEnv = $null) $asked.Add($GitArgs); return @{ Code = 0; Out = ''; Err = '' } }
  function Split-L2Zero { param($Text) return @() }
  . ([scriptblock]::Create($extrasFn.Extent.Text))
  [void](Get-L2Extras $TempRoot 'no-index' 'zip')
  foreach ($query in $asked) {
    $dash = [Array]::IndexOf($query, '--')
    if (($query[0] -ceq 'ls-files') -and ($dash -gt 0) -and ($query[$dash + 1] -ceq '.')) { return @($query[($dash + 1)..($query.Count - 1)]) }
  }
  return @()
}
# A program with its output: @{ Code; Out } (no window, stdin closed; PATH of the process = $PathText when given; no MSYSTEM). $During gets the
# process as soon as it runs.
function Invoke-Exe {
  param([string]$FilePath, [string[]]$ExeArgs, [string]$WorkDir = '', [string]$PathText = '', [int]$TimeoutMs = 240000, [scriptblock]$During = $null)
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
  if ($WorkDir) { $info.WorkingDirectory = $WorkDir }
  if ($PathText) { $info.EnvironmentVariables['PATH'] = $PathText }
  $info.EnvironmentVariables.Remove('MSYSTEM')
  $proc = [Diagnostics.Process]::Start($info)
  $proc.StandardInput.Close()
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  $errTask = $proc.StandardError.ReadToEndAsync()
  if ($During) { & $During $proc }
  if (-not $proc.WaitForExit($TimeoutMs)) { try { $proc.Kill() } catch { }; return @{ Code = -1; Out = '' } }
  [void][Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($outTask, $errTask), 30000)
  return @{ Code = $proc.ExitCode; Out = ($outTask.Result + $errTask.Result).Replace("`r`n", "`n") }
}
# A script in powershell.exe as the .bat does, PATH of the process = $PathDirs + System32: @{ Code; Out }.
function Invoke-PsOut {
  param([string]$ScriptPath, [string[]]$ScriptArgs, [string[]]$PathDirs, [scriptblock]$During = $null)
  return (Invoke-Exe $PsExe (@('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $ScriptPath) + @($ScriptArgs)) '' ((@($PathDirs) + $BasePath) -join ';') 240000 $During)
}
# The real git of PATH of this harness (it builds the repositories): the output; a failure throws.
function Invoke-RealGit {
  param([string]$Dir, [string[]]$GitArgs)
  $run = Invoke-Exe $RealGit (@('-c', 'user.name=L2 Test', '-c', 'user.email=test@example.invalid', '-c', 'core.autocrlf=false', '-C', $Dir) + $GitArgs)
  if ($run.Code -ne 0) { throw "git $($GitArgs -join ' ') in $Dir failed: $($run.Out)" }
  return $run.Out
}
# A copy with a fix taken back: $Pairs - old text, new text, ...; each old text must be in the source exactly once.
function Set-Mutant {
  param([string]$SourceFile, [string]$CopyFile, [string]$Title, [string[]]$Pairs)
  $mutantText = Read-Crlf $SourceFile
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($CopyFile))
  $notFound = @()
  for ($i = 0; $i -lt $Pairs.Count; $i += 2) {
    if ($mutantText.Split([string[]]@($Pairs[$i]), 'None').Count -ne 2) { $notFound += $Pairs[$i] } else { $mutantText = $mutantText.Replace($Pairs[$i], $Pairs[$i + 1]) }
  }
  [IO.File]::WriteAllText($CopyFile, $mutantText, $Utf8)
  Check "mutant '$Title': the fix is taken back in the copy$(if ($notFound) { '; not found: ' + ($notFound -join ' | ') })" ($notFound.Count -eq 0)
}

# ---- the fakes ----
$Bin = Join-Path $TempRoot 'bin'
[void][IO.Directory]::CreateDirectory($Bin)
$gitSource = @'
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;
public static class L2FakeGit {
  static string Rest(string line) {
    line = line.TrimStart();
    int end = line.StartsWith("\"") ? line.IndexOf('"', 1) + 1 : line.IndexOf(' ');
    if (end <= 0) return "";
    return line.Substring(end).TrimStart();
  }
  public static int Main(string[] args) {
    if (args.Length == 2 && args[0] == "--busy") { Thread.Sleep(int.Parse(args[1])); return 0; }
    UTF8Encoding u = new UTF8Encoding(false);
    string self = Process.GetCurrentProcess().MainModule.FileName;
    try { File.AppendAllText(self + ".runs", string.Join("|", args) + "\n", u); } catch { }
    string cfg = self + ".cfg";
    if (!File.Exists(cfg)) return 9;
    string version = null; string proxy = null; int sleepMs = 0;
    foreach (string line in File.ReadAllLines(cfg, Encoding.UTF8)) {
      int eq = line.IndexOf('=');
      if (eq < 0) continue;
      string k = line.Substring(0, eq).Trim(); string v = line.Substring(eq + 1).Trim();
      if (k == "version") version = v; else if (k == "sleep_ms") sleepMs = int.Parse(v); else if (k == "proxy") proxy = v;
    }
    if (proxy != null) {
      ProcessStartInfo info = new ProcessStartInfo(proxy, Rest(Environment.CommandLine));
      info.UseShellExecute = false;
      Process p = Process.Start(info);
      p.WaitForExit();
      return p.ExitCode;
    }
    if (sleepMs > 0) Thread.Sleep(sleepMs);
    if (args.Length == 1 && args[0] == "--version") {
      if (version == null) return 1;
      byte[] b = u.GetBytes("git version " + version + "\n");
      Stream o = Console.OpenStandardOutput(); o.Write(b, 0, b.Length); o.Flush();
    }
    return 0;
  }
}
'@
$FakeGit = Join-Path $Bin 'fake_git.exe'
Add-Type -TypeDefinition $gitSource -OutputAssembly $FakeGit -OutputType ConsoleApplication
# A fake git in a folder answering $Version ('' - no cfg: it does not answer); $More - more lines of the cfg.
function Set-FakeGit {
  param([string]$Folder, [string]$Version, [string]$More = '')
  [void][IO.Directory]::CreateDirectory($Folder)
  $exeAt = Join-Path $Folder 'git.exe'
  Copy-Item -LiteralPath $FakeGit -Destination $exeAt -Force
  if ($Version -or $More) { Write-Text ($exeAt + '.cfg') ($(if ($Version) { "version=$Version`n" } else { '' }) + $More) }
  return $exeAt
}
# A fake MinGit archive: the tree of MinGit in small (cmd\git.exe answering $Version) and then the names of $BadNames. $Noise - so many
# bytes that no zip makes smaller are in it too.
function New-FakeArchive {
  param([string]$ZipPath, [string]$Version, [string[]]$BadNames = @(), [int]$Noise = 0)
  [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($ZipPath))
  $zipStream = [IO.File]::Open($ZipPath, [IO.FileMode]::Create)
  $zip = New-Object IO.Compression.ZipArchive($zipStream, [IO.Compression.ZipArchiveMode]::Create)
  try {
    $parts = [ordered]@{ 'cmd/git.exe' = [IO.File]::ReadAllBytes($FakeGit); 'cmd/git.exe.cfg' = $Utf8.GetBytes("version=$Version`n")
      'etc/gitconfig' = $Utf8.GetBytes("[core]`n`tautocrlf = true`n"); 'mingw64/bin/readme.txt' = $Utf8.GetBytes('mingw64'); 'LICENSE.txt' = $Utf8.GetBytes('GPLv2') }
    if ($Noise) { $parts['mingw64/bin/readme.txt'] = New-Object byte[] $Noise; (New-Object Random 28).NextBytes($parts['mingw64/bin/readme.txt']) }
    foreach ($dirName in 'cmd/', 'usr/', 'usr/bin/') { [void]$zip.CreateEntry($dirName) }
    foreach ($partName in @($parts.Keys) + @($BadNames)) {
      $bytes = if ($parts.Contains($partName)) { $parts[$partName] } else { $Utf8.GetBytes('escaped') }
      $entryStream = $zip.CreateEntry($partName).Open()
      try { $entryStream.Write($bytes, 0, $bytes.Length) } finally { $entryStream.Dispose() }
    }
  } finally { $zip.Dispose(); $zipStream.Dispose() }
  return $ZipPath
}
$Arc = Join-Path $TempRoot 'arc'
$GoodZip = New-FakeArchive (Join-Path $Arc 'good.zip') $Pinned
$OldZip = New-FakeArchive (Join-Path $Arc 'v240.zip') '2.40.0.windows.1'
$SlipZip = New-FakeArchive (Join-Path $Arc 'slip.zip') $Pinned @('../escape.txt')
$AbsZip = New-FakeArchive (Join-Path $Arc 'abs.zip') $Pinned @('C:/l2gst_abs_escape.txt')
$GoodSha = Get-Sha $GoodZip
$GoodBytes = (New-Object IO.FileInfo($GoodZip)).Length
$GoodUri = ([Uri]$GoodZip).AbsoluteUri
$BigZip = New-FakeArchive (Join-Path $Arc 'big.zip') $Pinned @() 400000
$BigSha = Get-Sha $BigZip
$BigData = [IO.File]::ReadAllBytes($BigZip)
# The library in the copies: no waiting between two tries.
$PauseText = '$RetryPauseSec = 5 '
$GetText = Read-Crlf $GetSrc
if ($GetText.Split([string[]]@($PauseText), 'None').Count -ne 2) { "FAILED - the pause between two tries is not in 36_download_lib.ps1 as this harness knows it"; exit 1 }
$GetText = $GetText.Replace($PauseText, '$RetryPauseSec = 0 ')
# The file server: http://127.0.0.1:<port>/<key> gives $Server.Files[<key>], what goes wrong is in $Server.Modes[<key>].
$serverTree = [System.Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'ClientGeodataStepTest.ps1'), [ref]$null, [ref]$null)
$serverNode = $serverTree.Find({ param($node) ($node -is [System.Management.Automation.Language.AssignmentStatementAst]) -and ($node.Left.Extent.Text -eq '$FileServerCode') }, $true)
Add-Type -TypeDefinition $serverNode.Right.Find({ param($node) $node -is [System.Management.Automation.Language.StringConstantExpressionAst] }, $true).Value
$Server = New-Object L2DriveServer
$Server.Start()
"== Fakes: fake_git.exe; good.zip $GoodBytes bytes, SHA-256 $GoodSha; real git of PATH: $(if ($RealGit) { $RealGit } else { 'none' })"
$baseHits = @($BasePath | ForEach-Object { $hit = Join-Path $_ 'git.exe'; if ([IO.File]::Exists($hit)) { $hit } })
Check "the base PATH of the step processes (System32, WindowsPowerShell, Wbem) has no git.exe$(if ($baseHits) { ': ' + ($baseHits -join ', ') })" ($baseHits.Count -eq 0)
Check "a real git in PATH of this harness (it builds the repositories of the step 23 cases): $RealGit" ([bool]$RealGit)
if (($baseHits.Count -gt 0) -or (-not $RealGit)) { "FAILED - the harness cannot control what the steps find"; exit 1 }

# A case: a project copy with setup\28_git.ps1, 28_git_find.ps1 and 36_download_lib.ps1; the target, the record, the archive folder, the log and the lock
# are the defaults of that copy.
function New-GitCase {
  param([string]$Name, [string]$ProjName = 'p')
  $projDir = Join-Path (Join-Path $TempRoot $Name) $ProjName
  $setupDir = Join-Path $projDir 'setup'
  [void][IO.Directory]::CreateDirectory($setupDir)
  Copy-Item -LiteralPath $StepSrc -Destination (Join-Path $setupDir '28_git.ps1')
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $setupDir '28_git_find.ps1')
  Write-Text (Join-Path $setupDir '36_download_lib.ps1') $GetText
  return [pscustomobject]@{ Dir = (Join-Path $TempRoot $Name); Proj = $projDir; Setup = $setupDir; Step = (Join-Path $setupDir '28_git.ps1'); Find = (Join-Path $setupDir '28_git_find.ps1')
    Target = (Join-Path $projDir 'tools\git'); Exe = (Join-Path $projDir 'tools\git\cmd\git.exe'); ArcDir = (Join-Path $projDir 'backup\git')
    ArcFile = (Join-Path $projDir "backup\git\$ArchiveName"); Staging = (Join-Path $projDir 'backup\git\MinGit-2.56.1.2-64-bit.unpack')
    State = (Join-Path $setupDir 'logs\28_git_state.json'); Log = (Join-Path $setupDir 'logs\28_git.log'); Lock = (Join-Path $setupDir 'logs\28_git.lock')
    PathDirs = @(); Machine = 'none'; User = 'none' }
}
# Refuses a real download: only a local path, file:// or the server of this harness goes to step 28.
function Assert-LocalUrl {
  param([string]$Url)
  if (($Url -match '^\s*(?i)(https?|ftp)://') -and (-not $Url.StartsWith("http://127.0.0.1:$($Server.Port)/"))) { throw "REFUSED: the harness never starts step 28 with the address $Url (a real download)" }
  if (-not $Url) { throw 'REFUSED: no -ArchiveUrl - step 28 would take the GitHub address' }
}
function Invoke-Step28 {
  param($Case, [string[]]$Extra = @(), [string]$Url = $GoodZip, [string]$Sha = $GoodSha, [long]$Bytes = $GoodBytes, [switch]$Pinned, [scriptblock]$During = $null)
  Assert-LocalUrl $Url
  $stepArgs = @('-ArchiveUrl', $Url)
  if (-not $Pinned) { $stepArgs += @('-ArchiveSha256', $Sha, '-ArchiveBytes', "$Bytes") }
  $stepArgs += @('-RegistryRoots', 'none', '-KnownDirs', 'none', '-MachinePath', $Case.Machine, '-UserPath', $Case.User) + @($Extra)
  $run = Invoke-PsOut $Case.Step $stepArgs $Case.PathDirs $During
  $logText = Read-Text $Case.Log
  $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 28 ' }) | Select-Object -Last 1
  return @{ Code = $run.Code; End = "$endLine"; Log = $logText; Out = $run.Out }
}
# Step 28 of the case downloads big.zip from the server; $Mode - what goes wrong there. Asked - the first byte of every request.
function Invoke-Download {
  param($Case, [string]$Key, [string]$Mode, [scriptblock]$During = $null)
  $Server.Files[$Key] = $BigData
  $Server.Modes[$Key] = $Mode
  $Server.Forget($Key)
  $run = Invoke-Step28 -Case $Case -Url "http://127.0.0.1:$($Server.Port)/$Key/$ArchiveName" -Sha $BigSha -Bytes $BigData.Length -During $During
  $run.Asked = @($Server.Asked($Key))
  $run.Part = if ([IO.File]::Exists($Case.ArcFile + '.part')) { (New-Object IO.FileInfo($Case.ArcFile + '.part')).Length } else { 0 }
  return $run
}
# Kills the step alone when curl has written something of the archive, and looks for 3 s whether that curl ends with it; one that stays is
# stopped here.
$KillStep = {
  param($proc)
  $script:Orphans = @{ Curls = 0; Alive = 0 }
  $clock = [Diagnostics.Stopwatch]::StartNew()
  while (($clock.Elapsed.TotalSeconds -lt 60) -and (-not $proc.HasExited)) {
    if ([IO.File]::Exists($KillPart)) { $live = [IO.File]::Open($KillPart, 'Open', 'Read', 'ReadWrite, Delete'); try { if ($live.Length -gt 1000) { break } } finally { $live.Dispose() } }
    Start-Sleep -Milliseconds 100
  }
  $curls = @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($proc.Id) AND Name = 'curl.exe'" | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue })
  $proc.Kill()
  $clock.Restart()
  while ((@($curls | Where-Object { -not $_.HasExited }).Count -gt 0) -and ($clock.Elapsed.TotalSeconds -lt 3)) { Start-Sleep -Milliseconds 100 }
  $alive = @($curls | Where-Object { -not $_.HasExited })
  $script:Orphans = @{ Curls = $curls.Count; Alive = $alive.Count }
  foreach ($orphan in $alive) { try { $orphan.Kill() } catch { } }
}
function Read-State {
  param($Case)
  if (-not [IO.File]::Exists($Case.State)) { return $null }
  return (ConvertFrom-Json (Read-Text $Case.State))
}
function Get-FilePrint {
  param([string]$FilePath)
  $fileInfo = New-Object IO.FileInfo($FilePath)
  if (-not $fileInfo.Exists) { return '' }
  return "$($fileInfo.Length)|$($fileInfo.CreationTimeUtc.Ticks)|$($fileInfo.LastWriteTimeUtc.Ticks)"
}
# A file put there again: deleted, written anew, its creation time 20 s later (as NTFS gives a file made again after the tunneling time).
function Set-PutAgain {
  param([string]$FilePath)
  $wasCreated = (New-Object IO.FileInfo($FilePath)).CreationTimeUtc
  $keep = [IO.File]::ReadAllBytes($FilePath)
  [IO.File]::Delete($FilePath)
  [IO.File]::WriteAllBytes($FilePath, $keep)
  (New-Object IO.FileInfo($FilePath)).CreationTimeUtc = $wasCreated.AddSeconds(20)
}
# Nothing downloaded or made: no tools\git, no backup\git, no record.
$noTrace = { param($Case) (-not [IO.Directory]::Exists($Case.Target)) -and (-not [IO.Directory]::Exists($Case.ArcDir)) -and (-not [IO.File]::Exists($Case.State)) }

$pathKeep = $env:PATH
try {
  $msysKeep = $env:MSYSTEM
  $env:MSYSTEM = 'MINGW64'
  $msysSeen = (Invoke-Exe (Join-Path $env:SystemRoot 'System32\cmd.exe') @('/c', 'set', 'MSYSTEM')).Out
  $env:MSYSTEM = $msysKeep
  Check "the processes started here do not get MSYSTEM of a harness started from Git Bash$(if ($msysSeen -match 'MSYSTEM=') { ': ' + $msysSeen.Trim() })" ($msysSeen -notmatch 'MSYSTEM=')
  "== Static: step 28 and the find file - nothing outside the project, no installer left"
  $stepText = Read-Crlf $StepSrc
  $findText = Read-Crlf $FindSrc
  $forbidden = '(?i)SetEnvironmentVariable|HKCU:\\Environment|Set-ItemProperty|New-ItemProperty|Remove-ItemProperty|Rename-ItemProperty|\.SetValue\(|\.DeleteValue\(|CreateSubKey|DeleteSubKey|\breg(\.exe)?\s+(add|delete|import|copy)\b|New-Item\b[^\r\n]*\bHK(CU|LM)|Remove-Item\b[^\r\n]*\bHK(CU|LM)|setx\b'
  $gitConfig = '(?i)\bgit(\.exe)?[''"]?\s+(-\S+\s+(\S+\s+)?)*config\b|[''"]config[''"]'
  foreach ($scanned in @($StepSrc, $FindSrc, $Step01Src, $Step23Src, (Join-Path $Root 'setup\07_external_toolkit.ps1'), (Join-Path $Root 'setup\00_check.ps1'))) {
    $hits = @([regex]::Matches([IO.File]::ReadAllText($scanned), $forbidden) | ForEach-Object { $_.Value })
    Check "$([IO.Path]::GetFileName($scanned)): no environment / registry writer$(if ($hits) { ': ' + ($hits -join ', ') })" ($hits.Count -eq 0)
  }
  foreach ($scanned in @($StepSrc, $FindSrc)) {
    $hits = @([regex]::Matches([IO.File]::ReadAllText($scanned), $gitConfig) | ForEach-Object { $_.Value })
    Check "$([IO.Path]::GetFileName($scanned)): no git config$(if ($hits) { ': ' + ($hits -join ', ') })" ($hits.Count -eq 0)
  }
  Check 'static (proof): a SetEnvironmentVariable / setx / reg add / git config put into a copy is found' ([regex]::IsMatch("[Environment]::SetEnvironmentVariable('Path', 'x', 'User')", $forbidden) -and [regex]::IsMatch('setx PATH x', $forbidden) -and [regex]::IsMatch('reg.exe add HKCU\x', $forbidden) -and [regex]::IsMatch("& git -C `$x config core.autocrlf false", $gitConfig) -and [regex]::IsMatch("@('config', '--global')", $gitConfig))
  $gone = @('Get-L2GitRegistered', 'Read-L2GitRecord', 'Get-L2GitStatePath', 'Get-L2GitPathLeftovers', 'unins000', 'VERYSILENT', 'GitConfigFiles', 'InstallerUrl', 'Git-2.56.1.2-64-bit.exe') | Where-Object { $stepText.Contains($_) -or $findText.Contains($_) }
  Check "no part of the installer left in step 28 and the find file$(if ($gone) { ': ' + ($gone -join ', ') })" (@($gone).Count -eq 0)
  $envSets = @([regex]::Matches($findText, '(?im)^[^#\r\n]*\$env:(\w+)\s*=') | ForEach-Object { $_.Groups[1].Value })
  Check "28_git_find.ps1: the only environment change is `$env:PATH of this process, once ($($envSets -join ', '))" (($envSets -join ',') -eq 'PATH')
  $findAst = [System.Management.Automation.Language.Parser]::ParseInput($findText, [ref]$null, [ref]$null)
  $findLoose = @($findAst.EndBlock.Statements | Where-Object { -not ($_ -is [System.Management.Automation.Language.FunctionDefinitionAst]) })
  Check '28_git_find.ps1: only functions (no top-level code, no param block), each with param()' (($findLoose.Count -eq 0) -and (-not $findAst.ParamBlock) -and (-not @($findAst.FindAll({ param($node) ($node -is [System.Management.Automation.Language.FunctionDefinitionAst]) -and ($node.Parameters -or (-not $node.Body.ParamBlock)) }, $true)).Count))
  $markerCode = @(($findText -split "`r`n") | Where-Object { ($_ -notmatch '^\s*#') -and $_.Contains("'tools\git\cmd\git.exe'") })
  Check "28_git_find.ps1: the marker tools\git\cmd\git.exe in code, not only in a comment ($($markerCode.Count) line)" ($markerCode.Count -ge 1)
  Check 'step 28: $LogFile = Join-Path $PSScriptRoot ''logs\28_git.log'' (the form SetupFilesTest reads)' ($stepText -match "(?m)^\s*\`$LogFile\s*=\s*Join-Path \`$PSScriptRoot 'logs\\28_git\.log'\r?$")
  Check 'step 28: the four end lines FINISHED / FAILED / UNDO FINISHED / UNDO FAILED' ($stepText.Contains('SETUP 28 FINISHED: ') -and $stepText.Contains('SETUP 28 FAILED: ') -and $stepText.Contains('SETUP 28 UNDO FINISHED: ') -and $stepText.Contains('SETUP 28 UNDO FAILED: '))
  Check 'step 28: the pinned address, SHA-256, size, version and file name' ($stepText.Contains("'https://github.com/git-for-windows/git/releases/download/v2.56.1.windows.2/MinGit-2.56.1.2-64-bit.zip'") -and $stepText.Contains("'e9a9cad9be796c049d2bf709aadb728d85615011675b8e0c67548bda66f30d28'") -and $stepText.Contains('[long]$ArchiveBytes = 52686313') -and $stepText.Contains("`$PinnedVersion = '2.56.1.windows.2'") -and $stepText.Contains("`$ArchiveName = 'MinGit-2.56.1.2-64-bit.zip'"))
  Check "step 28: the default target <project>\tools\git, the staging folder under backup\git" ($stepText.Contains("`$TargetDir = Join-Path `$Root 'tools\git'") -and $stepText.Contains("`$ArchiveDir = Join-Path `$Root 'backup\git'") -and $stepText.Contains("'.unpack'"))
  $lockAt = $stepText.IndexOf('$stepLock = Enter-L2StepLock $LockFile "$PID"')
  $logAt = $stepText.IndexOf('Set-Content -LiteralPath $LogFile -Value "28_git $(Get-Date)"')
  Check "step 28: the lock is taken before the log starts anew (offsets $lockAt < $logAt)" (($lockAt -gt 0) -and ($logAt -gt $lockAt))
  $text23 = Read-Crlf $Step23Src
  foreach ($lockFn in 'Enter-L2StepLock', 'Test-L2StepLock') {
    Check "step 28: $lockFn is the same text as in 23_update.ps1" ((Get-Body $stepText $lockFn).Extent.Text -ceq (Get-Body $text23 $lockFn).Extent.Text)
  }
  "== Names of variables: no two spellings of one name (case-blind PowerShell) in the scripts and the files loaded with them"
  foreach ($group in @(@('28_git.ps1', '28_git_find.ps1', '36_download_lib.ps1'), @('01_setup.ps1', '28_git_find.ps1'), @('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '23_world.ps1', '23_update_overlay.ps1', '28_git_find.ps1'), @('07_external_toolkit.ps1', '28_git_find.ps1'), @('00_check.ps1', '28_git_find.ps1'))) {
    $clashes = @(Get-NameClashes @($group | ForEach-Object { Join-Path $Root "setup\$_" }))
    Check "$($group -join ' + '): no name with two spellings$(if ($clashes) { ': ' + ($clashes -join '; ') })" ($clashes.Count -eq 0)
  }
  $clashSpoil = Join-Path $TempRoot 'clash_spoil.ps1'
  Write-Text $clashSpoil ($findText + "`r`nfunction Get-L2GitSpoil {`r`n  param()`r`n  `$found = 1`r`n  `$Found = 2`r`n  return `$found`r`n}`r`n")
  Check 'names (proof): a function with $found and $Found is caught' (@(Get-NameClashes @($clashSpoil)).Count -gt 0)
  $changed = @($StepSrc, $FindSrc, $GetSrc, $Step01Src, $Step23Src, (Join-Path $Root 'setup\23_update_tree.ps1'), (Join-Path $Root 'setup\07_external_toolkit.ps1'), (Join-Path $Root 'setup\00_check.ps1'))
  foreach ($parsed in $changed) {
    $errs = $null; $tokens = $null
    [void][System.Management.Automation.Language.Parser]::ParseFile($parsed, [ref]$tokens, [ref]$errs)
    Check "$([IO.Path]::GetFileName($parsed)) parses ($($errs.Count) errors)" ($errs.Count -eq 0)
  }
  foreach ($asciiFile in @($changed) + @((Join-Path $Root 'setup\28_git.bat'), (Join-Path $Root 'setup\28_git_undo.bat'), $PSCommandPath)) {
    Check "$([IO.Path]::GetFileName($asciiFile)): ASCII only" (-not ([IO.File]::ReadAllBytes($asciiFile) | Where-Object { $_ -gt 127 } | Select-Object -First 1))
  }
  Check '.gitignore: tools/git/ is ignored' ((Read-Crlf (Join-Path $Root '.gitignore')) -match '(?m)^tools/git/\r?$')
  $treeText = Read-Crlf (Join-Path $Root 'setup\23_update_tree.ps1')
  $zipSpecs = @(Get-ZipPathspecs $treeText)
  Check "23_update_tree.ps1: the ZIP leftovers query leaves out tools/git ($($zipSpecs -join ' '))" (($zipSpecs.Count -gt 1) -and ($zipSpecs -ccontains ':(exclude)tools/git'))
  $specCode = "':(exclude)tools/git'"
  $specSpoils = @($treeText.Replace($specCode, "':(exclude)tools/gitx'"), $treeText.Replace("@($specCode)", "@() <# $specCode #>"), $treeText.Replace("(`$Policy -eq 'zip')", "(`$Policy -eq 'git')"))
  $specMissed = @($specSpoils | Where-Object { ($_ -ceq $treeText) -or (-not (Get-Body $_ 'Get-L2Extras')) -or (@(Get-ZipPathspecs $_) -ccontains ':(exclude)tools/git') })
  Check "23_update_tree.ps1 (proof): another folder left out, tools/git only in a comment, no query for a ZIP install - each is caught ($($specMissed.Count) missed of $($specSpoils.Count))" (($specSpoils.Count -eq 3) -and ($specMissed.Count -eq 0))

  "== The functions of 28_git_find.ps1 (a copy in a temporary project, dot-sourced here)"
  $pf = Join-Path $TempRoot 'pure'
  $pfProj = Join-Path $pf 'proj'
  [void][IO.Directory]::CreateDirectory((Join-Path $pfProj 'setup'))
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $pfProj 'setup\28_git_find.ps1')
  . (Join-Path $pfProj 'setup\28_git_find.ps1')
  Check "Get-L2GitProjectExe: <project of the find file>\tools\git\cmd\git.exe ($(Get-L2GitProjectExe))" ((Get-L2GitProjectExe) -eq (Join-Path $pfProj 'tools\git\cmd\git.exe'))
  $g240 = Set-FakeGit (Join-Path $pf 'a240\cmd') '2.40.0.windows.1'
  $answer = Test-L2GitExe $g240
  Check "Test-L2GitExe: 'git version 2.40.0.windows.1' - Version and Line ($($answer.Version))" ($answer -and ($answer.Version -eq '2.40.0.windows.1') -and ($answer.Line -eq 'git version 2.40.0.windows.1') -and ($answer.Exe -eq $g240))
  [void](Test-L2GitExe $g240); [void](Test-L2GitExe $g240)
  $runs240 = @((Read-Text ($g240 + '.runs')).Split("`n") | Where-Object { $_ })
  Check "the memo: three asks, one run ($($runs240 -join ' / '))" (($runs240.Count -eq 1) -and ($runs240[0] -eq '--version'))
  $gMute = Set-FakeGit (Join-Path $pf 'mute\cmd') ''
  Check 'Test-L2GitExe: a git without an answer - $null' ($null -eq (Test-L2GitExe $gMute))
  $gSlow = Set-FakeGit (Join-Path $pf 'slow\cmd') '2.40.0.windows.1' "sleep_ms=13000`n"
  $slowWatch = [Diagnostics.Stopwatch]::StartNew()
  $slowAnswer = Test-L2GitExe $gSlow
  Check "Test-L2GitExe: a git that answers after 13 s - `$null within the 10 s ($($slowWatch.ElapsedMilliseconds) ms)" (($null -eq $slowAnswer) -and ($slowWatch.ElapsedMilliseconds -lt 12500))
  # Every kind of place, each with its own git, in a stand-in registry; PATH of this process has one too.
  $places = Join-Path $pf 'places'
  $placeGit = [ordered]@{
    path = Set-FakeGit (Join-Path $places 'p_path') '2.1.0'
    project = Set-FakeGit (Join-Path $pfProj 'tools\git\cmd') '2.2.0'
    'machine-path' = Set-FakeGit (Join-Path $places 'p_machine') '2.3.0'
    'user-path' = Set-FakeGit (Join-Path $places 'p_user') '2.4.0'
    registry = Set-FakeGit (Join-Path $places 'p_reg\cmd') '2.5.0'
    uninstall = Set-FakeGit (Join-Path $places 'p uninstall\cmd') '2.6.0'
    known = Set-FakeGit (Join-Path $places 'p_known\cmd') '2.7.0'
  }
  $placeReg = Join-Path $places 'reg'
  Write-Text (Join-Path $placeReg 'GitForWindows\InstallPath.value') (Join-Path $places 'p_reg')
  Write-Text (Join-Path $placeReg 'Microsoft\Windows\CurrentVersion\Uninstall\Git_x\InstallLocation.value') ('"' + (Join-Path $places 'p uninstall') + '\"')
  $env:PATH = (Join-Path $places 'p_path') + ';' + ($BasePath -join ';')
  $env:L2GITTEST_USER = Join-Path $places 'p_user'
  $cands = @(Get-L2GitCandidates @($placeReg) @((Join-Path $places 'p_known')) (Join-Path $places 'p_machine') '%L2GITTEST_USER%\')
  $env:PATH = $pathKeep
  $gotOrder = @($cands | ForEach-Object { $_.Source })
  $gotFiles = @($cands | ForEach-Object { $_.File })
  Check "Get-L2GitCandidates: path, project, machine-path, user-path (%VAR% expanded), registry, uninstall (a quoted InstallLocation), known - in this order ($($gotOrder -join ', '))" ((($gotOrder -join ',') -eq (@($placeGit.Keys) -join ',')) -and (($gotFiles -join '|') -eq (@($placeGit.Values) -join '|')))
  $noProjectFind = Join-Path $pf 'mutant_find\setup\28_git_find.ps1'
  Set-Mutant $FindSrc $noProjectFind 'no project candidate' @("  `$places += ,@('project', (Get-L2GitProjectExe))`r`n", '')
  Set-Item function:Get-L2GitCandidates (Get-Body (Read-Crlf $noProjectFind) 'Get-L2GitCandidates').Body.GetScriptBlock()
  $env:PATH = ($BasePath -join ';')
  $candsMutant = @(Get-L2GitCandidates @() @('none') 'none' 'none')
  Set-Item function:Get-L2GitCandidates (Get-Body $findText 'Get-L2GitCandidates').Body.GetScriptBlock()
  $candsReal = @(Get-L2GitCandidates @() @('none') 'none' 'none')
  $env:PATH = $pathKeep
  Check "Get-L2GitCandidates (proof): without the project candidate the MinGit of the project is not found ($($candsMutant.Count) / $($candsReal.Count) candidates)" (($candsMutant.Count -eq 0) -and ($candsReal.Count -eq 1) -and ($candsReal[0].Source -eq 'project'))
  # Find / Use: a mute git of PATH is passed over, the MinGit of the project goes in front of PATH with its cmd folder.
  $env:PATH = (Split-Path -Parent $gMute) + ';' + ($BasePath -join ';')
  $seenSkip = New-Object 'System.Collections.Generic.List[string]'
  $findSkip = Find-L2GitUsable @() @('none') 'none' 'none' @() $seenSkip
  $before = $env:PATH
  $usedProject = Use-L2GitInPath @() @('none') 'none' 'none'
  $after = $env:PATH
  # A second call (the wizard's refresh): the MinGit of the project is now first in PATH - still 'project', PATH as it was.
  $usedAgain = Use-L2GitInPath @() @('none') 'none' 'none'
  $afterAgain = $env:PATH
  $env:PATH = $pathKeep
  Check "Use-L2GitInPath again, the MinGit of the project first in PATH - still project, PathDir empty, PATH unchanged ($($usedAgain.Source))" ($usedAgain -and ($usedAgain.Source -eq 'project') -and ($usedAgain.Version -eq '2.2.0') -and (-not $usedAgain.PathDir) -and ($afterAgain -ceq $after))
  Check "Find-L2GitUsable: the first git of PATH is mute - the MinGit of the project (project, 2.2.0, PathDir its cmd) ($($findSkip.Source) $($findSkip.Version) $($findSkip.PathDir))" ($findSkip -and ($findSkip.Source -eq 'project') -and ($findSkip.Version -eq '2.2.0') -and ($findSkip.PathDir -eq (Join-Path $pfProj 'tools\git\cmd')))
  Check "Find-L2GitUsable: one line per git asked ($($seenSkip -join ' | '))" (($seenSkip.Count -eq 2) -and ($seenSkip[0] -ceq "(path): $gMute - no answer") -and ($seenSkip[1] -ceq "(project): $($placeGit.project) - git version 2.2.0"))
  Check "Use-L2GitInPath: <project>\tools\git\cmd goes in front of PATH of this process, nothing else" ($usedProject -and ($after -ceq ((Join-Path $pfProj 'tools\git\cmd') + ';' + $before)))
  $env:PATH = (Split-Path -Parent $g240) + ';' + ($BasePath -join ';')
  $before = $env:PATH
  $usedPath = Use-L2GitInPath @() @('none') 'none' 'none'
  $samePath = ($env:PATH -ceq $before)
  $env:PATH = $pathKeep
  Check "Use-L2GitInPath: the first git of PATH answers - PATH unchanged, PathDir empty ($($usedPath.Exe))" ($usedPath -and ($usedPath.Exe -eq $g240) -and ($usedPath.Source -eq 'path') -and $samePath -and (-not $usedPath.PathDir))
  Remove-Item -LiteralPath (Join-Path $pfProj 'tools') -Recurse -Force
  $rDir = Join-Path $pf 'gitroot'
  $rCmd = Set-FakeGit (Join-Path $rDir 'cmd') $Pinned
  [void](Set-FakeGit (Join-Path $rDir 'mingw64\bin') $Pinned)
  $env:PATH = ($BasePath -join ';')
  $before = $env:PATH
  $usedRoot = Use-L2GitInPath @() @('none') (Join-Path $rDir 'mingw64\bin') 'none'
  $afterRoot = $env:PATH
  $env:PATH = $pathKeep
  Check "Use-L2GitInPath: found by a machine PATH entry mingw64\bin - only <root>\cmd goes in front ($($afterRoot.Split(';')[0]))" ($usedRoot -and ($usedRoot.Exe -eq $rCmd) -and ($afterRoot -ceq ((Join-Path $rDir 'cmd') + ';' + $before)))
  $regOnly = Join-Path $pf 'regnocmd'
  [void](Set-FakeGit (Join-Path $regOnly 'Git') $Pinned)
  Write-Text (Join-Path $regOnly 'reg\GitForWindows\InstallPath.value') (Join-Path $regOnly 'Git')
  $env:PATH = ($BasePath -join ';')
  $regOnlyUsed = Use-L2GitInPath @((Join-Path $regOnly 'reg')) @((Join-Path $regOnly 'Git')) 'none' 'none'
  $env:PATH = $pathKeep
  Check 'Use-L2GitInPath: a git of the registry / a known folder right in the folder (no cmd\git.exe) - not used, $null' ($null -eq $regOnlyUsed)
  # A new window: the first git.exe of the machine PATH, then of the user PATH, must answer.
  $nwOk = Join-Path $pf 'nw_ok'
  $nwMute = Join-Path $pf "nw $CyrB"
  [void](Set-FakeGit $nwOk '2.45.0')
  [void](Set-FakeGit $nwMute '')
  Check 'Test-L2GitInNewWindow: no git.exe in the machine / user PATH - $false' ((Test-L2GitInNewWindow 'none' 'none') -eq $false)
  Check 'Test-L2GitInNewWindow: an answering git in the user PATH - $true' ((Test-L2GitInNewWindow 'C:\l2git-none' $nwOk) -eq $true)
  Check 'Test-L2GitInNewWindow: an answering git in the machine PATH (quoted entry) - $true' ((Test-L2GitInNewWindow ('"' + $nwOk + '"') 'none') -eq $true)
  Check 'Test-L2GitInNewWindow: the first git.exe a new window starts (machine) is mute, the user one answers - $false' ((Test-L2GitInNewWindow $nwMute $nwOk) -eq $false)
  # Does a commit know tools\git: a repository built with the real git.
  $seed = Join-Path $TempRoot 'seed'
  [void](Invoke-RealGit $TempRoot @('init', '-q', $seed))
  [void](Invoke-RealGit $seed @('symbolic-ref', 'HEAD', 'refs/heads/main'))
  # The find file of 12.12 had no marker: the current one with the marker changed (needs no .git and stays right after a commit).
  $oldFinder = (Read-Text $FindSrc).Replace('tools\git\cmd\git.exe', 'tools\gitx\cmd\git.exe')
  $parts23 = @('23_update.ps1', '23_update_tree.ps1', '23_update_restore.ps1', '23_world.ps1', '23_update_overlay.ps1')
  [void][IO.Directory]::CreateDirectory((Join-Path $seed 'setup'))
  foreach ($part23 in $parts23) { Copy-Item -LiteralPath (Join-Path $Root "setup\$part23") -Destination (Join-Path $seed "setup\$part23") }
  Write-Text (Join-Path $seed '.gitignore') "/backup/`n**/logs/`n"
  Write-Text (Join-Path $seed 'README.txt') 'main'
  [void](Invoke-RealGit $seed @('add', '-A'))
  [void](Invoke-RealGit $seed @('commit', '-q', '-m', 'main: no find file'))
  [void](Invoke-RealGit $seed @('checkout', '-q', '-b', 'dev'))
  Write-Text (Join-Path $seed 'setup\28_git_find.ps1') $oldFinder
  [void](Invoke-RealGit $seed @('add', '-A'))
  [void](Invoke-RealGit $seed @('commit', '-q', '-m', 'dev: the find file of 12.12'))
  [void](Invoke-RealGit $seed @('checkout', '-q', '-b', 'stage'))
  Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $seed 'setup\28_git_find.ps1') -Force
  [void](Invoke-RealGit $seed @('add', '-A'))
  [void](Invoke-RealGit $seed @('commit', '-q', '-m', 'stage: the find file of 14.12'))
  [void](Invoke-RealGit $seed @('checkout', '-q', 'main'))
  $Bare = Join-Path $TempRoot 'bare.git'
  [void](Invoke-RealGit $TempRoot @('clone', '-q', '--bare', $seed, $Bare))
  $env:PATH = (Split-Path -Parent $RealGit) + ';' + ($BasePath -join ';')
  $knowStage = Test-L2GitTipKnowsProject -RepoDir $seed -Rev 'stage'
  $knowDev = Test-L2GitTipKnowsProject -RepoDir $seed -Rev 'dev'
  $knowMain = Test-L2GitTipKnowsProject -RepoDir $seed -Rev 'main'
  $knowNone = Test-L2GitTipKnowsProject -RepoDir $seed -Rev 'no-such-branch'
  $env:PATH = ($BasePath -join ';')
  $knowNoGit = Test-L2GitTipKnowsProject -RepoDir $seed -Rev 'stage'
  $env:PATH = $pathKeep
  Check "Test-L2GitTipKnowsProject: the find file of this branch - `$true ($knowStage)" ($knowStage -eq $true)
  Check "Test-L2GitTipKnowsProject: a find file without the marker (as of 12.12) - `$false ($knowDev; it has $($oldFinder.Length) chars)" (($knowDev -eq $false) -and ($oldFinder.Length -gt 1000) -and (-not $oldFinder.Contains('tools\git\cmd\git.exe')))
  Check "Test-L2GitTipKnowsProject: no setup/28_git_find.ps1 in the commit - `$false ($knowMain)" ($knowMain -eq $false)
  Check "Test-L2GitTipKnowsProject: an unknown revision - `$null ($(if ($null -eq $knowNone) { 'null' } else { $knowNone }))" ($null -eq $knowNone)
  Check "Test-L2GitTipKnowsProject: no git in PATH - `$null ($(if ($null -eq $knowNoGit) { 'null' } else { $knowNoGit }))" ($null -eq $knowNoGit)

  "== 1. Install from nothing (a file:// address; the project folder with a space and Cyrillic letters)"
  $c1 = New-GitCase 'c1' "p $CyrA"
  $run = Invoke-Step28 $c1 @() $GoodUri
  $rec1 = Read-State $c1
  Check "1: FINISHED, MinGit in tools\git (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: MinGit 2.56.1 (git version $Pinned) is in $($c1.Target)") -and [IO.File]::Exists($c1.Exe))
  Check '1: the log - the download, the check, the unpack, the move, the record, the archive deleted' ($run.Log.Contains("Downloading $ArchiveName (0 MB)...") -and $run.Log.Contains(' MB needed, ') -and $run.Log.Contains("Archive: backup\git\$ArchiveName, $GoodBytes bytes, SHA-256 $GoodSha (pinned)") -and $run.Log.Contains('Unpacked 5 files into backup\git\MinGit-2.56.1.2-64-bit.unpack') -and $run.Log.Contains('Moved backup\git\MinGit-2.56.1.2-64-bit.unpack -> tools\git') -and $run.Log.Contains("Deleted the archive backup\git\$ArchiveName"))
  Check '1: the record - format 2, mingit, version, archive, sha256, target_dir, the print of cmd\git.exe, made_utc' ($rec1 -and ($rec1.format -eq 2) -and ($rec1.kind -eq 'mingit') -and ($rec1.version -eq $Pinned) -and ($rec1.archive -eq $ArchiveName) -and ($rec1.sha256 -eq $GoodSha) -and ($rec1.target_dir -eq $c1.Target) -and ($rec1.git_exe_print -eq (Get-FilePrint $c1.Exe)) -and ($rec1.made_utc -match '^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$'))
  Check '1: the tree of the archive in tools\git (etc\gitconfig as shipped, usr\bin), no archive, no .part, no staging folder' ([IO.File]::Exists((Join-Path $c1.Target 'etc\gitconfig')) -and [IO.Directory]::Exists((Join-Path $c1.Target 'usr\bin')) -and ((Read-Text (Join-Path $c1.Target 'etc\gitconfig')) -ceq "[core]`n`tautocrlf = true`n") -and (-not [IO.File]::Exists($c1.ArcFile)) -and (-not [IO.File]::Exists($c1.ArcFile + '.part')) -and (-not [IO.Directory]::Exists($c1.Staging)))
  Check '1: the log says a new window does not find this Git (not in PATH)' $run.Log.Contains('A new window does not find this Git by the command git (it is not put in PATH)')

  "== 2. The same run again: made by this step, nothing downloaded"
  $run = Invoke-Step28 $c1
  Check "2: FINISHED made by this step answers, no download (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: MinGit $Pinned made by this step answers ($($c1.Exe)) - nothing to download") -and (-not $run.Log.Contains('Downloading')) -and (-not [IO.File]::Exists($c1.ArcFile)) -and (-not $run.Log.Contains('left by a run that was stopped')))
  # A run stopped between the record and the deletion of the archive: the next run deletes it and downloads nothing.
  Write-Text $c1.ArcFile 'left archive'
  $run = Invoke-Step28 $c1
  Check "2: an archive left after the record - deleted by the next run, nothing downloaded (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: MinGit $Pinned made by this step answers ($($c1.Exe)) - nothing to download") -and (-not [IO.File]::Exists($c1.ArcFile)) -and $run.Log.Contains("Deleted the archive backup\git\$ArchiveName left by a run that was stopped") -and (-not $run.Log.Contains('Downloading')))

  "== 3. A Git found elsewhere: nothing downloaded"
  $c3 = New-GitCase 'c3'
  $p3 = Set-FakeGit (Join-Path $c3.Dir 'path') '2.49.0.windows.1'
  $c3.PathDirs = @((Split-Path -Parent $p3))
  $run = Invoke-Step28 $c3
  Check "3: a git in PATH - FINISHED nothing to download, nothing made (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.49.0.windows.1 answers ($p3, path) - nothing to download") -and (& $noTrace $c3))
  $c3b = New-GitCase 'c3b'
  $u3 = Set-FakeGit (Join-Path $c3b.Dir 'shims') '2.48.0.windows.1'
  $c3b.User = Split-Path -Parent $u3
  $run = Invoke-Step28 $c3b
  Check "3: a git in the user PATH (no cmd folder) - FINISHED, the log names it (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: Git 2.48.0.windows.1 answers ($u3, user-path) - nothing to download") -and $run.Log.Contains("Found (user-path): $u3 - git version 2.48.0.windows.1") -and (& $noTrace $c3b))
  $c3c = New-GitCase 'c3c'
  [void](Set-FakeGit (Split-Path -Parent $c3c.Exe) '2.40.0.windows.1')
  $before3c = Get-DirPrint $c3c.Target
  $run = Invoke-Step28 $c3c
  Check "3: an answering tools\git of another version without a record - FINISHED it is used, nothing changed, no record (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: a Git in $($c3c.Target) answers (git version 2.40.0.windows.1; not the one this step recorded) - it is used as it is, nothing to download") -and ((Get-DirPrint $c3c.Target) -ceq $before3c) -and (-not [IO.File]::Exists($c3c.State)) -and (-not [IO.Directory]::Exists($c3c.ArcDir)))

  "== 4. Adopt: tools\git answers the pinned version, no record (a run stopped between the move and the record)"
  $c4 = New-GitCase 'c4'
  [void](Set-FakeGit (Split-Path -Parent $c4.Exe) $Pinned)
  $run = Invoke-Step28 $c4
  $rec4 = Read-State $c4
  Check "4: FINISHED, the record written with the print of git.exe, nothing downloaded (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: MinGit $Pinned in $($c4.Target) answers - nothing to download (the record of this step written)") -and $rec4 -and ($rec4.format -eq 2) -and ($rec4.git_exe_print -eq (Get-FilePrint $c4.Exe)) -and (-not $run.Log.Contains('Downloading')))
  $run = Invoke-Step28 $c4 @('-Undo')
  Check "4: the adopted folder can be undone (end '$($run.End)')" (($run.Code -eq 0) -and (-not [IO.Directory]::Exists($c4.Target)) -and (-not [IO.File]::Exists($c4.State)))
  $c4m = New-GitCase 'c4m'
  [void](Set-FakeGit (Split-Path -Parent $c4m.Exe) $Pinned)
  Set-Mutant $StepSrc $c4m.Step 'no adoption' @('    if (($record.Format -ne 2) -and ($target.Answer.Version -eq $PinnedVersion)) {', '    if ($false) {')
  [void](Invoke-Step28 $c4m)
  Check '4 (proof): without the adoption no record is written' (-not [IO.File]::Exists($c4m.State))

  "== 5. Left by a killed run: the staging folder and a .part"
  $c5 = New-GitCase 'c5'
  Write-Text (Join-Path $c5.Staging 'cmd\half.txt') 'half'
  Write-Text ($c5.ArcFile + '.part') 'cut'
  $run = Invoke-Step28 $c5
  Check "5: the staging folder of a killed run removed and unpacked anew, the .part that is no archive replaced - FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains('backup\git\MinGit-2.56.1.2-64-bit.unpack is there - left by a run that was stopped; it is removed and the archive unpacked anew.') -and $run.Log.Contains("$ArchiveName.part is not the beginning of an archive - deleted.") -and [IO.File]::Exists($c5.Exe) -and (-not [IO.File]::Exists((Join-Path $c5.Target 'cmd\half.txt'))) -and (-not [IO.File]::Exists($c5.ArcFile + '.part')) -and (-not [IO.Directory]::Exists($c5.Staging)))
  $c5b = New-GitCase 'c5b'
  [void][IO.Directory]::CreateDirectory($c5b.ArcDir)
  Copy-Item -LiteralPath $GoodZip -Destination $c5b.ArcFile
  $run = Invoke-Step28 $c5b @() (Join-Path $c5b.Dir 'nowhere.zip')
  Check "5: a good archive already there - used without a download (the address is not even there) (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains("$ArchiveName is downloaded already.") -and $run.Log.Contains("Archive: backup\git\$ArchiveName, $GoodBytes bytes, SHA-256 $GoodSha (pinned)") -and (-not $run.Log.Contains('Downloading')) -and [IO.File]::Exists($c5b.Exe))

  "== 6. tools\git is there and does not answer"
  $c6 = New-GitCase 'c6'
  [void](Set-FakeGit (Split-Path -Parent $c6.Exe) '')
  Write-Text (Join-Path $c6.Target 'mine.txt') 'my file'
  $before6 = Get-DirPrint $c6.Target
  $run = Invoke-Step28 $c6
  Check "6: not made by this step - FAILED naming the folder, nothing deleted, nothing downloaded (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: $($c6.Target) is there, its cmd\git.exe does not answer git --version (in 10 s), and it was not made by this step (no record of step 28 for it) - nothing was deleted. Rename or remove that folder yourself, then run this step again.") -and ((Get-DirPrint $c6.Target) -ceq $before6) -and (-not [IO.Directory]::Exists($c6.ArcDir)))
  $c6m = New-GitCase 'c6m'
  [void](Set-FakeGit (Split-Path -Parent $c6m.Exe) '')
  Set-Mutant $StepSrc $c6m.Step 'a silent folder taken for ours' @('    } elseif (Test-L2GitOurs $record $TargetDir $false) {', '    } elseif ($true) {')
  [void](Invoke-Step28 $c6m)
  Check '6 (proof): without the ownership check the foreign folder is moved away' (@(Get-ChildItem -LiteralPath $c6m.ArcDir -Directory -Filter 'broken_*' -ErrorAction SilentlyContinue).Count -eq 1)
  $c6b = New-GitCase 'c6b'
  [void][IO.Directory]::CreateDirectory($c6b.Target)
  $run = Invoke-Step28 $c6b
  Check "6: an empty tools\git - removed, MinGit unpacked (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains('Removed the empty folder tools\git') -and [IO.File]::Exists($c6b.Exe))
  $c6c = New-GitCase 'c6c'
  [void](Invoke-Step28 $c6c)
  [IO.File]::Delete((Join-Path $c6c.Target 'cmd\git.exe.cfg'))
  Write-Text (Join-Path $c6c.Target 'usr\bin\left.txt') 'left'
  $run = Invoke-Step28 $c6c
  $broken = @(Get-ChildItem -LiteralPath $c6c.ArcDir -Directory -Filter 'broken_*')
  Check "6: made by this step and broken - renamed to backup\git\broken_<time> (its files kept), MinGit unpacked anew (end '$($run.End)')" (($run.Code -eq 0) -and ($broken.Count -eq 1) -and [IO.File]::Exists((Join-Path $broken[0].FullName 'usr\bin\left.txt')) -and [IO.File]::Exists($c6c.Exe) -and [IO.File]::Exists((Join-Path $c6c.Target 'cmd\git.exe.cfg')) -and $run.Log.Contains("tools\git (made by this step) is there, but its cmd\git.exe does not answer git --version (in 10 s) - it was renamed to backup\git\$($broken[0].Name)") -and ((Read-State $c6c).git_exe_print -eq (Get-FilePrint $c6c.Exe)))
  $c6d = New-GitCase 'c6d'
  [void](Invoke-Step28 $c6d)
  [IO.File]::Delete((Join-Path $c6d.Target 'cmd\git.exe.cfg'))
  $p6d = Set-FakeGit (Join-Path $c6d.Dir 'path') '2.49.0.windows.1'
  $c6d.PathDirs = @((Split-Path -Parent $p6d))
  $run = Invoke-Step28 $c6d
  Check "6: ours broken but another Git answers - that Git is used, a WARNING, tools\git left (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -like 'SETUP 28 FINISHED: Git 2.49.0.windows.1 answers *') -and $run.Log.Contains('WARNING: tools\git\cmd\git.exe does not answer git --version (in 10 s) - the Git above is used') -and [IO.File]::Exists($c6d.Exe) -and (@(Get-ChildItem -LiteralPath $c6d.ArcDir -Directory -Filter 'broken_*' -ErrorAction SilentlyContinue).Count -eq 0))

  "== 7. The pinned archive: SHA-256, size, the download"
  $c7 = New-GitCase 'c7'
  $run = Invoke-Step28 $c7 @() $GoodZip ('0' * 64)
  Check "7: a wrong SHA-256 - downloaded once more, FAILED, the file deleted, nothing unpacked (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: the downloaded $ArchiveName is not the pinned file twice in a row (SHA-256 $GoodSha, expected $('0' * 64)) - it was deleted. Run this step again later; the same again - tell the developers. Nothing was unpacked. You may also install Git for Windows yourself (https://git-scm.com).") -and (-not [IO.File]::Exists($c7.ArcFile)) -and (-not [IO.File]::Exists($c7.ArcFile + '.part')) -and (-not [IO.Directory]::Exists($c7.Target)))
  $c7b = New-GitCase 'c7b'
  $run = Invoke-Step28 $c7b @() $GoodZip $GoodSha ($GoodBytes - 1)
  Check "7: a file longer than the pinned one - FAILED, deleted (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: cannot download ${ArchiveName}: * - the server gives another file ($GoodBytes bytes, $($GoodBytes - 1) expected).*") -and (-not [IO.File]::Exists($c7b.ArcFile)) -and (-not [IO.File]::Exists($c7b.ArcFile + '.part')) -and (-not [IO.Directory]::Exists($c7b.Target)))
  $c7s = New-GitCase 'c7s'
  $run = Invoke-Step28 $c7s @() $GoodZip $GoodSha ($GoodBytes + 1)
  Check "7: a file shorter than the pinned one - FAILED, never given the name of the archive (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: cannot download ${ArchiveName}: *") -and (-not [IO.File]::Exists($c7s.ArcFile)) -and (-not [IO.Directory]::Exists($c7s.Target)))
  $c7c = New-GitCase 'c7c'
  [void][IO.Directory]::CreateDirectory($c7c.ArcDir)
  Copy-Item -LiteralPath $OldZip -Destination $c7c.ArcFile
  $run = Invoke-Step28 $c7c
  Check "7: a wrong archive already there - deleted, the pinned one downloaded in the same run, FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains("Downloading $ArchiveName (") -and ((Read-State $c7c).sha256 -eq $GoodSha) -and [IO.File]::Exists($c7c.Exe) -and (-not [IO.File]::Exists($c7c.ArcFile)))
  $c7d = New-GitCase 'c7d'
  $run = Invoke-Step28 $c7d @() (Join-Path $c7d.Dir 'nowhere\MinGit.zip')
  Check "7: no source - FAILED cannot download, no .part (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: cannot download ${ArchiveName}: *. Check the internet connection and run this step again (nothing is downloaded yet). Nothing was unpacked. *") -and (-not [IO.File]::Exists($c7d.ArcFile + '.part')) -and (-not [IO.Directory]::Exists($c7d.Target)))
  $c7n = New-GitCase 'c7n'
  [IO.File]::Delete((Join-Path $c7n.Setup '36_download_lib.ps1'))
  $run = Invoke-Step28 $c7n
  Check "7: no 36_download_lib.ps1 next to the step - FAILED naming it (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: setup\36_download_lib.ps1 was not found*Nothing was downloaded.') -and (-not [IO.Directory]::Exists($c7n.Target)))

  "== 7a. The download is broken off, stands still, does not come (the file server of the harness, $($BigData.Length) bytes)"
  # The piece an older version of the step left: the same file, so it is gone on with. No connection - the piece stays.
  $setPiece = { param($Case) $piece = New-Object byte[] 100000; [Array]::Copy($BigData, $piece, $piece.Length); [void][IO.Directory]::CreateDirectory($Case.ArcDir); [IO.File]::WriteAllBytes($Case.ArcFile + '.part', $piece) }
  $c7e = New-GitCase 'c7e'
  $run = Invoke-Download $c7e 'e' 'pieces'
  Check "7a: broken off again and again - each time on from the same place, FINISHED (asked from $($run.Asked -join ', '))" (($run.Code -eq 0) -and ($run.Asked.Count -ge 4) -and (($run.Asked -join ',') -ceq (@($run.Asked | Sort-Object -Unique) -join ',')) -and [IO.File]::Exists($c7e.Exe) -and (-not [IO.File]::Exists($c7e.ArcFile + '.part')))
  $c7f = New-GitCase 'c7f'
  & $setPiece $c7f
  $run = Invoke-Download $c7f 'f' 'drop'
  Check "7a: no connection - FAILED cannot download, the .part stays as it was ($($run.Part) bytes; end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: cannot download ${ArchiveName}: 127.0.0.1 - *the part is kept). Nothing was unpacked. *") -and ($run.Part -eq 100000) -and (-not [IO.Directory]::Exists($c7f.Target)))
  $run = Invoke-Download $c7f 'f' ''
  Check "7a: ... the next run goes on from it, FINISHED (asked from $($run.Asked -join ', '))" (($run.Code -eq 0) -and (($run.Asked -join ',') -eq '100000') -and [IO.File]::Exists($c7f.Exe))
  $c7fm = New-GitCase 'c7fm'
  Set-Mutant $StepSrc $c7fm.Step 'the .part thrown away before the download' @("  [void][IO.Directory]::CreateDirectory(`$ArchiveDir)`r`n  if (-not (Find-Archive", "  [IO.File]::Delete(`$ArchiveFile + '.part')`r`n  [void][IO.Directory]::CreateDirectory(`$ArchiveDir)`r`n  if (-not (Find-Archive")
  & $setPiece $c7fm
  $run = Invoke-Download $c7fm 'fm' ''
  Check "7a (proof): ... then the file is asked from its beginning ($($run.Asked -join ', '))" (($run.Asked -join ',') -eq '0')
  $c7g = New-GitCase 'c7g'
  $KillPart = $c7g.ArcFile + '.part'
  $run = Invoke-Download $c7g 'g' 'slow' $KillStep
  Check "7a: the step is killed while it downloads - its curl ends with it (curl: $($Orphans.Curls), left $($Orphans.Alive); .part $($run.Part) bytes)" ((-not $run.End) -and ($Orphans.Curls -eq 1) -and ($Orphans.Alive -eq 0) -and ($run.Part -gt 1000))
  $run = Invoke-Download $c7g 'g' ''
  Check "7a: ... the next run goes on from what it has brought, FINISHED (asked from $($run.Asked -join ', '))" (($run.Code -eq 0) -and ($run.Asked.Count -eq 1) -and ($run.Asked[0] -gt 1000))
  $c7gm = New-GitCase 'c7gm'
  Set-Mutant (Join-Path $c7gm.Setup '36_download_lib.ps1') (Join-Path $c7gm.Setup '36_download_lib.ps1') 'the job of a program does not die' @('(_eachDies && !Dies(job)) || ', '')
  $KillPart = $c7gm.ArcFile + '.part'
  $run = Invoke-Download $c7gm 'gm' 'slow' $KillStep
  Check "7a (proof): ... then the curl of the killed step goes on (left $($Orphans.Alive))" (($Orphans.Curls -eq 1) -and ($Orphans.Alive -eq 1))
  # The piece is not left behind when Git is there without it.
  & $setPiece $c1
  $run = Invoke-Step28 $c1
  Check "7a: a .part left and tools\git answers - deleted (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains("Deleted the archive backup\git\$ArchiveName.part left by a run that was stopped") -and (-not [IO.File]::Exists($c1.ArcFile + '.part')))
  $c7h = New-GitCase 'c7h'
  Set-Mutant (Join-Path $c7h.Setup '36_download_lib.ps1') (Join-Path $c7h.Setup '36_download_lib.ps1') 'the disk is full (not a fix taken back)' @('return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace', 'return [long]($ArchiveBytes + $ReserveBytes - 1)')
  $run = Invoke-Download $c7h 'h' ''
  Check "7a: one byte less on the disk than needed - FAILED before anything is asked (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: not enough space on the disk *Nothing was downloaded.') -and ($run.Asked.Count -eq 0))

  "== 8. The names of the archive (zip-slip) and its git"
  $c8 = New-GitCase 'c8'
  $slipSha = Get-Sha $SlipZip
  $run = Invoke-Step28 $c8 @() $SlipZip $slipSha ((New-Object IO.FileInfo($SlipZip)).Length)
  $escaped = @(Get-ChildItem -LiteralPath $c8.Dir -Recurse -Filter 'escape.txt' -File -ErrorAction SilentlyContinue)
  Check "8: an entry ..\escape.txt - FAILED, nothing unpacked anywhere, no tools\git, no staging folder (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: the archive $ArchiveName has the entry '../escape.txt' that leads outside the folder it is unpacked to - nothing was unpacked, tools\git was not made. Tell the developers.") -and ($escaped.Count -eq 0) -and (-not [IO.Directory]::Exists($c8.Target)) -and (-not [IO.Directory]::Exists($c8.Staging)))
  $c8b = New-GitCase 'c8b'
  $run = Invoke-Step28 $c8b @() $AbsZip (Get-Sha $AbsZip) ((New-Object IO.FileInfo($AbsZip)).Length)
  Check "8: an entry with a full path C:/... - FAILED, nothing written to C:\ (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 FAILED: the archive $ArchiveName has the entry 'C:/l2gst_abs_escape.txt' that leads outside*") -and (-not [IO.File]::Exists('C:\l2gst_abs_escape.txt')) -and (-not [IO.Directory]::Exists($c8b.Target)))
  $c8m = New-GitCase 'c8m'
  Set-Mutant $StepSrc $c8m.Step 'no zip-slip guard' @('      $bad = (-not $relName) -or $relName.StartsWith(''\'') -or $relName.Contains('':'') -or (@($relName.Split(''\'') | Where-Object { $_ -eq ''..'' }).Count -gt 0)', '      $bad = $false',
    '      if ((-not $bad) -and (-not $entryFull.StartsWith(', '      if ($false -and (-not $entryFull.StartsWith(')
  [void](Invoke-Step28 $c8m @() $SlipZip $slipSha ((New-Object IO.FileInfo($SlipZip)).Length))
  Check '8 (proof): without the guard ..\escape.txt is written outside the staging folder' ([IO.File]::Exists((Join-Path $c8m.ArcDir 'escape.txt')))
  $c8c = New-GitCase 'c8c'
  $run = Invoke-Step28 $c8c @() $OldZip (Get-Sha $OldZip) ((New-Object IO.FileInfo($OldZip)).Length)
  Check "8: git.exe of the archive answers another version - FAILED, no tools\git, the unpacked files removed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 FAILED: cmd\git.exe of the unpacked archive answers git version 2.40.0.windows.1, not git version $Pinned - tools\git was not made (the unpacked files were removed). Tell the developers.") -and (-not [IO.Directory]::Exists($c8c.Target)) -and (-not [IO.Directory]::Exists($c8c.Staging)) -and (-not [IO.File]::Exists($c8c.State)))
  $c8cm = New-GitCase 'c8cm'
  Set-Mutant $StepSrc $c8cm.Step 'no version check before the move' @('  if ((-not $staged.Answer) -or ($staged.Answer.Version -ne $PinnedVersion)) {', '  if ($false) {')
  [void](Invoke-Step28 $c8cm @() $OldZip (Get-Sha $OldZip) ((New-Object IO.FileInfo($OldZip)).Length))
  Check '8 (proof): without the check before the move tools\git is made with the wrong git' ([IO.File]::Exists($c8cm.Exe))

  "== 9. The window and Windows"
  $c9 = New-GitCase 'c9'
  $run = Invoke-Step28 $c9 @('-AssumeElevated')
  Check "9: an elevated window - a WARNING line, FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains('WARNING: this window runs with administrator rights - tools\git is made by the administrators then') -and [IO.File]::Exists($c9.Exe))
  $c9b = New-GitCase 'c9b'
  $run = Invoke-Step28 $c9b @('-Assume32Bit')
  Check "9: 32-bit Windows - FAILED, nothing downloaded (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq 'SETUP 28 FAILED: MinGit 2.56.1 is 64-bit and this Windows is 32-bit - install Git yourself (https://git-scm.com), then run this step again. Nothing was downloaded.') -and (& $noTrace $c9b))

  "== 10. The record"
  $format1 = [ordered]@{ format = 1; state = 'installed'; version = $Pinned; target_dir = 'C:\Users\x\AppData\Local\Programs\Git'; installer = 'backup\git\Git-2.56.1.2-64-bit.exe'; sha256 = ('a' * 64); user_sid = 'S-1-5-21-1'; git_exe_print = '1|2|3' }
  $c10 = New-GitCase 'c10'
  Write-Text $c10.State (ConvertTo-Json -InputObject $format1)
  $run = Invoke-Step28 $c10 @('-Undo')
  Check "10: the undo with a record of format 1 - UNDO FAILED: Windows Settings - Apps, only tools\git (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like '*remove that Git for Windows via Windows Settings - Apps; this step removes only tools\git. Nothing was changed.') -and [IO.File]::Exists($c10.State))
  $run = Invoke-Step28 $c10
  Check "10: the install with a record of format 1 - one line about it, MinGit unpacked, the record of format 2 replaces it (end '$($run.End)')" (($run.Code -eq 0) -and $run.Log.Contains('The record of step 28 is of format 1: Git for Windows installed by an earlier version of this step in C:\Users\x\AppData\Local\Programs\Git - this step does not touch it') -and ((Read-State $c10).format -eq 2) -and [IO.File]::Exists($c10.Exe))
  $c10b = New-GitCase 'c10b'
  Write-Text $c10b.State '{ "format": 2, "kind": "mingit", "version": '
  $run = Invoke-Step28 $c10b
  Check "10: a cut record - FAILED cannot be used, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: the record of step 28 (setup\logs\28_git_state.json) cannot be used: it cannot be read*') -and (-not [IO.Directory]::Exists($c10b.Target)))
  Write-Text $c10b.State (ConvertTo-Json -InputObject ([ordered]@{ format = 2; kind = 'mingit'; version = $Pinned; archive = $ArchiveName; sha256 = $GoodSha; target_dir = '..\tools\git'; git_exe_print = '1|2|3' }))
  $run = Invoke-Step28 $c10b @('-Undo')
  Check "10: target_dir not a full path - damaged, UNDO FAILED (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "*cannot be used: it is damaged: target_dir '..\tools\git' is not a full path. Nothing was changed."))

  "== 11. The undo"
  $c11 = New-GitCase 'c11'
  [void](Invoke-Step28 $c11)
  $run = Invoke-Step28 $c11 @('-Undo')
  Check "11: ours - UNDO FINISHED, tools\git, the record and the empty backup\git gone (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 UNDO FINISHED: MinGit removed from $($c11.Target) (the record setup\logs\28_git_state.json removed)") -and (-not [IO.Directory]::Exists($c11.Target)) -and (-not [IO.File]::Exists($c11.State)) -and (-not [IO.Directory]::Exists($c11.ArcDir)) -and $run.Log.Contains('Moved tools\git -> backup\git\removed_'))
  $run = Invoke-Step28 $c11 @('-Undo')
  Check "11: again - nothing to undo, FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq 'SETUP 28 UNDO FINISHED: step 28 made no tools\git here - nothing to undo'))
  $c11b = New-GitCase 'c11b'
  [void](Invoke-Step28 $c11b)
  $busy = Start-Process -FilePath $c11b.Exe -ArgumentList '--busy', '60000' -WindowStyle Hidden -PassThru
  $script:Started.Add($busy)
  $before11b = Get-DirPrint $c11b.Target
  $run = Invoke-Step28 $c11b @('-Undo')
  Check "11: a program running from tools\git - UNDO FAILED naming it, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 UNDO FAILED: a program from $($c11b.Target) runs (git PID $($busy.Id)) - close it and run the undo again. Nothing was changed.") -and ((Get-DirPrint $c11b.Target) -ceq $before11b) -and [IO.File]::Exists($c11b.State))
  try { $busy.Kill(); [void]$busy.WaitForExit(10000) } catch { }
  $held = New-Object IO.FileStream((Join-Path $c11b.Target 'etc\gitconfig'), [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
  try { $run = Invoke-Step28 $c11b @('-Undo') } finally { $held.Dispose() }
  Check "11: a held file in tools\git - UNDO FAILED cannot be moved aside, nothing half-deleted (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like "SETUP 28 UNDO FAILED: $($c11b.Target) cannot be moved aside (*) - a file of it is in use; close the program that holds it and run the undo again. Nothing was changed.") -and ((Get-DirPrint $c11b.Target) -ceq $before11b) -and [IO.File]::Exists($c11b.State))
  $run = Invoke-Step28 $c11b @('-Undo')
  Check "11: released - UNDO FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and (-not [IO.Directory]::Exists($c11b.Target)))
  $c11c = New-GitCase 'c11c'
  [void](Set-FakeGit (Split-Path -Parent $c11c.Exe) $Pinned)
  $before11c = Get-DirPrint $c11c.Target
  $run = Invoke-Step28 $c11c @('-Undo')
  Check "11: tools\git without a record - UNDO FAILED not made by this step, nothing changed (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 UNDO FAILED: $($c11c.Target) was not made by this step (there is no record of step 28) - it is left as it is. Nothing was changed.") -and ((Get-DirPrint $c11c.Target) -ceq $before11c))
  $c11d = New-GitCase 'c11d'
  [void](Invoke-Step28 $c11d)
  Set-PutAgain $c11d.Exe
  $before11d = Get-DirPrint $c11d.Target
  $run = Invoke-Step28 $c11d @('-Undo')
  Check "11: git.exe put there again (another print) - UNDO FAILED not made by this step (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -ceq "SETUP 28 UNDO FAILED: $($c11d.Target) was not made by this step (its cmd\git.exe is not the one the record of step 28 names) - it is left as it is. Nothing was changed.") -and ((Get-DirPrint $c11d.Target) -ceq $before11d))
  $c11dm = New-GitCase 'c11dm'
  [void](Invoke-Step28 $c11dm)
  Set-PutAgain $c11dm.Exe
  Set-Mutant $StepSrc $c11dm.Step 'the undo without the print' @('  if (-not (Test-L2GitOurs $record $TargetDir $true)) { throw "$TargetDir was not made', '  if ($false) { throw "$TargetDir was not made')
  [void](Invoke-Step28 $c11dm @('-Undo'))
  Check '11 (proof): without the print the undo removes a folder it did not recognize' (-not [IO.Directory]::Exists($c11dm.Target))

  "== 12. One run at a time and the start"
  $c12 = New-GitCase 'c12'
  Write-Text $c12.Log 'the log of the running step'
  $holder = New-Object IO.FileStream($c12.Lock, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
  try {
    $tokenBytes = [Text.Encoding]::ASCII.GetBytes('4242')
    $holder.Write($tokenBytes, 0, $tokenBytes.Length); $holder.Flush()
    $second = Invoke-Step28 $c12
    $secondUndo = Invoke-Step28 $c12 @('-Undo')
  } finally { $holder.Dispose() }
  Check "12: the lock held - exit 1, on the screen FAILED step 28 already runs by PID 4242, the log of the running step untouched, nothing made" (($second.Code -eq 1) -and $second.Out.Contains("SETUP 28 FAILED: step 28 already runs (the lock $($c12.Lock) is held by PID 4242) - wait until it ends, then run this step again. Nothing was changed.") -and ((Read-Text $c12.Log) -ceq 'the log of the running step') -and (-not [IO.Directory]::Exists($c12.Target)))
  Check '12: the undo then - exit 1, on the screen UNDO FAILED step 28 already runs' (($secondUndo.Code -eq 1) -and $secondUndo.Out.Contains("SETUP 28 UNDO FAILED: step 28 already runs (the lock $($c12.Lock) is held by PID 4242)"))
  $run = Invoke-Step28 $c12
  Check "12: the lock free - FINISHED (end '$($run.End)')" (($run.Code -eq 0) -and [IO.File]::Exists($c12.Exe))
  $c12m = New-GitCase 'c12m'
  Set-Mutant $StepSrc $c12m.Step 'no lock' @('  $stepLock = Enter-L2StepLock $LockFile "$PID"', '  $stepLock = $true')
  Write-Text $c12m.Log 'the log of the running step'
  $holder = New-Object IO.FileStream($c12m.Lock, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
  try { [void](Invoke-Step28 $c12m) } finally { $holder.Dispose() }
  Check '12 (proof): without the lock the second run starts the log of the first anew' ((Read-Text $c12m.Log) -cne 'the log of the running step')
  $c12b = New-GitCase 'c12b'
  [IO.File]::Delete($c12b.Find)
  $run = Invoke-Step28 $c12b
  Check "12: no 28_git_find.ps1 next to the step - FAILED inside the log (end '$($run.End)')" (($run.Code -eq 1) -and ($run.End -like 'SETUP 28 FAILED: setup\28_git_find.ps1 is not next to this step*'))

  if ($RealArchive) {
    "== 13. The real MinGit archive through the real step (file://, the pinned size and SHA-256)"
    $c13 = New-GitCase 'c13'
    $realWatch = [Diagnostics.Stopwatch]::StartNew()
    $run = Invoke-Step28 -Case $c13 -Extra @() -Url ([Uri]([IO.Path]::GetFullPath($RealArchive))).AbsoluteUri -Pinned
    $realVersion = Invoke-Exe $c13.Exe @('--version')
    Check "13: FINISHED in $([Math]::Round($realWatch.Elapsed.TotalSeconds, 1)) s, tools\git\cmd\git.exe --version: $($realVersion.Out.Trim()) (end '$($run.End)')" (($run.Code -eq 0) -and ($run.End -ceq "SETUP 28 FINISHED: MinGit 2.56.1 (git version $Pinned) is in $($c13.Target)") -and ($realVersion.Out.Trim() -ceq "git version $Pinned") -and (-not [IO.File]::Exists($c13.ArcFile)))
    $files13 = @(Get-ChildItem -LiteralPath $c13.Target -Recurse -File).Count
    Check "13: the tree of MinGit - cmd, etc, mingw64, usr, LICENSE.txt ($files13 files)" ([IO.Directory]::Exists((Join-Path $c13.Target 'mingw64')) -and [IO.Directory]::Exists((Join-Path $c13.Target 'usr')) -and [IO.File]::Exists((Join-Path $c13.Target 'LICENSE.txt')) -and ($files13 -gt 200))
    $run = Invoke-Step28 -Case $c13 -Extra @('-Undo') -Url ([Uri]([IO.Path]::GetFullPath($RealArchive))).AbsoluteUri -Pinned
    Check "13: the undo - UNDO FINISHED, tools\git gone (end '$($run.End)')" (($run.Code -eq 0) -and (-not [IO.Directory]::Exists($c13.Target)))
  } else {
    "  SKIPPED  13: the real MinGit archive (no -RealArchive)"
  }

  "== 14. Step 01 (a copy with a stand-in step 28; nothing is downloaded)"
  $standIn = "# A stand-in of step 28 (GitStepTest): says it ran; with stand_code.txt 0 puts a fake MinGit into tools\git of its project.`r`n" +
    "Set-Content -LiteralPath (Join-Path `$PSScriptRoot 'stand_ran.txt') -Value `$args.Count`r`n" +
    "`$saysFile = Join-Path `$PSScriptRoot 'stand_says.txt'`r`n" +
    "if ([IO.File]::Exists(`$saysFile)) { [void][IO.Directory]::CreateDirectory((Join-Path `$PSScriptRoot 'logs')); [IO.File]::WriteAllText((Join-Path `$PSScriptRoot 'logs\28_git.log'), [IO.File]::ReadAllText(`$saysFile)) }`r`n" +
    "`$standCode = [int](Get-Content -LiteralPath (Join-Path `$PSScriptRoot 'stand_code.txt'))`r`n" +
    "if (`$standCode -eq 0) { `$gitDir = Join-Path (Split-Path -Parent `$PSScriptRoot) 'tools\git\cmd'; New-Item -ItemType Directory -Force -Path `$gitDir | Out-Null; Copy-Item -LiteralPath (Join-Path `$PSScriptRoot 'stand_git.exe') -Destination (Join-Path `$gitDir 'git.exe'); Copy-Item -LiteralPath (Join-Path `$PSScriptRoot 'stand_git.exe.cfg') -Destination (Join-Path `$gitDir 'git.exe.cfg') }`r`n" +
    "exit `$standCode`r`n"
  function Set-StandIn {
    param([string]$SetupDir, [string]$StandCode, [string]$Cfg)
    [IO.File]::WriteAllText((Join-Path $SetupDir '28_git.ps1'), $standIn, [Text.Encoding]::ASCII)
    Write-Text (Join-Path $SetupDir 'stand_code.txt') $StandCode
    Copy-Item -LiteralPath $FakeGit -Destination (Join-Path $SetupDir 'stand_git.exe')
    Write-Text (Join-Path $SetupDir 'stand_git.exe.cfg') $Cfg
  }
  $noDownload = "function Invoke-WebRequest { throw 'REFUSED: GitStepTest - no download from a copy of step 01' }"
  function New-Step01Case {
    param([string]$ProjDir, [string]$StandCode, [string]$Source = $Step01Src)
    $setupDir = Join-Path $ProjDir 'setup'
    [void][IO.Directory]::CreateDirectory($setupDir)
    $text01 = Read-Crlf $Source
    $tree01 = [System.Management.Automation.Language.Parser]::ParseInput($text01, [ref]$null, [ref]$null)
    if (-not $tree01.ParamBlock) { throw 'step 01 has no param block - the harness cannot put its guard in' }
    $paramEnd = $tree01.ParamBlock.Extent.EndOffset
    Write-Text (Join-Path $setupDir '01_setup.ps1') ($text01.Substring(0, $paramEnd) + "`r`n" + $noDownload + $text01.Substring($paramEnd))
    Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $setupDir '28_git_find.ps1')
    Set-StandIn $setupDir $StandCode "version=$Pinned`n"
    # Step 01 looks whether java and ant of tools\ answer (29.12): an empty folder is "not whole".
    foreach ($made in 'tools\jdk-27-stub\bin\java.cmd', 'tools\apache-ant-1.10.15\bin\ant.cmd') {
      [void][IO.Directory]::CreateDirectory((Split-Path -Parent (Join-Path $ProjDir $made)))
      Write-Text (Join-Path $ProjDir $made) "@echo off`r`necho stand-in`r`nexit /b 0`r`n"
    }
    return [pscustomobject]@{ Proj = $ProjDir; Step = (Join-Path $setupDir '01_setup.ps1'); Setup = $setupDir; Git = (Join-Path $ProjDir 'tools\git\cmd\git.exe') }
  }
  $none01 = @('-GitRegistryRoots', 'none', '-GitKnownDirs', 'none', '-GitMachinePath', 'none', '-GitUserPath', 'none')
  $s14 = New-Step01Case (Join-Path $TempRoot 's01_found\proj') '0'
  $run = Invoke-PsOut $s14.Step $none01 @()
  Check "14: no git - step 28 started without arguments, its MinGit found as 'project', its cmd folder in front of PATH" (((Read-Text (Join-Path $s14.Setup 'stand_ran.txt')).Trim() -eq '0') -and $run.Out.Contains('  Git not found - running step 28 (setup\28_git.ps1: MinGit, about 50 MB, into tools\git; its log setup\logs\28_git.log)') -and $run.Out.Contains('  step 28 ended with code 0') -and $run.Out.Contains("  git found (project): $($s14.Git) - $(Split-Path -Parent $s14.Git) put in front of PATH of this step"))
  Check "14: ... the command git of step 01 is that MinGit (git: git version $Pinned), the step goes on past Git to the core (no 01_core_pin.ps1 in the copy)" ($run.Out.Contains("  git: git version $Pinned") -and $run.Out.Contains('SETUP 01 FAILED: setup\01_core_pin.ps1 not found') -and (-not $run.Out.Contains('REFUSED')))
  $s14b = New-Step01Case (Join-Path $TempRoot 's01_notfound\proj') '1'
  $run = Invoke-PsOut $s14b.Step $none01 @()
  Check "14: no git and step 28 exits 1 - SETUP 01 FAILED, the problem names step 28, MinGit and its log (code $($run.Code))" (($run.Code -eq 1) -and $run.Out.Contains('  - Git is not installed (the server core is downloaded with it) and step 28 did not download MinGit into tools\git - the reason is at the end of setup\logs\28_git.log; run setup\28_git.bat, then this step again.') -and $run.Out.Contains('SETUP 01 FAILED: the install cannot go on: 1 problem(s) above'))
  # Why step 28 failed stands in the end line of step 01: the launcher shows only that one.
  $says14 = "28_git 12/30/2026 10:00:00`r`nSETUP 28 FAILED: not this one`r`nDownloading...`r`n`r`nSETUP 28 FAILED: cannot download ${ArchiveName}: github.com - curl: (6) Could not resolve host: github.com. Check the internet connection`r`nand run this step again.`r`n"
  $want14 = "SETUP 01 FAILED: the install cannot go on: 1 problem(s) above - fix them and run this step again. JDK, Ant and the server core were not downloaded. Step 28 said: cannot download ${ArchiveName}: github.com - curl: (6) Could not resolve host: github.com. Check the internet connection and run this step again."
  $end01 = { param($Case) $run = Invoke-PsOut $Case.Step $none01 @(); return "$(@($run.Out.Split("`n") | Where-Object { $_ -like 'SETUP 01 *' }) | Select-Object -Last 1)" }
  $s14g = New-Step01Case (Join-Path $TempRoot 's01_why\proj') '1'
  Write-Text (Join-Path $s14g.Setup 'stand_says.txt') $says14
  $end14 = & $end01 $s14g
  Check "14: step 28 fails for the net - the end line of step 01 has its last reason, on one line ('$end14')" ($end14 -ceq $want14)
  $why01 = Join-Path $TempRoot 'why01.ps1'
  Set-Mutant $Step01Src $why01 'the reason of step 28 is not looked for' @('if ($step28Code -ne 0) { $gitWhy = Get-L2GitStepReason $step28Began }', '')
  $s14gm = New-Step01Case (Join-Path $TempRoot 's01m_why\proj') '1' $why01
  Write-Text (Join-Path $s14gm.Setup 'stand_says.txt') $says14
  Check '14 (proof): ... then the end line does not say cannot download' (-not (& $end01 $s14gm).Contains('cannot download'))
  # A step 28 that finds another one at work leaves the log alone: the reason in it is of another day.
  $setOldLog = { param($Case) $oldLog = Join-Path $Case.Setup 'logs\28_git.log'; Write-Text $oldLog $says14; [IO.File]::SetLastWriteTimeUtc($oldLog, [DateTime]::UtcNow.AddMinutes(-5)) }
  $s14h = New-Step01Case (Join-Path $TempRoot 's01_oldlog\proj') '1'
  & $setOldLog $s14h
  $end14 = & $end01 $s14h
  Check "14: the log of step 28 is of an earlier run - its reason is not told ('$end14')" ($end14.EndsWith('JDK, Ant and the server core were not downloaded.'))
  $old01 = Join-Path $TempRoot 'old01.ps1'
  Set-Mutant $Step01Src $old01 'the time of the log is not looked at' @("    if ([IO.File]::GetLastWriteTimeUtc(`$gitLog) -lt `$since.AddSeconds(-2)) { return '' }`r`n", '')
  $s14hm = New-Step01Case (Join-Path $TempRoot 's01m_oldlog\proj') '1' $old01
  & $setOldLog $s14hm
  Check '14 (proof): ... then the old reason is told' ((& $end01 $s14hm).Contains('Step 28 said: '))
  $s14c = New-Step01Case (Join-Path $TempRoot 's01 space\proj') '0'
  $run = Invoke-PsOut $s14c.Step $none01 @()
  Check "14: a project folder with a space - step 28 not started, two problems (code $($run.Code))" (($run.Code -eq 1) -and (-not [IO.File]::Exists((Join-Path $s14c.Setup 'stand_ran.txt'))) -and $run.Out.Contains('has a space in its path') -and $run.Out.Contains('once the problems above are fixed, this step downloads MinGit into tools\git by step 28') -and $run.Out.Contains('2 problem(s) above'))
  $s14d = New-Step01Case (Join-Path $TempRoot 's01_inpath\proj') '0'
  $p14d = Set-FakeGit (Join-Path $TempRoot 's01_inpath\path') '2.40.0.windows.1'
  $run = Invoke-PsOut $s14d.Step $none01 @((Split-Path -Parent $p14d))
  Check "14: a git in PATH - step 28 not started, git: git version 2.40.0.windows.1 (code $($run.Code))" ((-not [IO.File]::Exists((Join-Path $s14d.Setup 'stand_ran.txt'))) -and $run.Out.Contains("  git found (path): $p14d") -and $run.Out.Contains('  git: git version 2.40.0.windows.1'))
  $s14e = New-Step01Case (Join-Path $TempRoot 's01_had\proj') '1'
  [void](Set-FakeGit (Split-Path -Parent $s14e.Git) $Pinned)
  $run = Invoke-PsOut $s14e.Step $none01 @()
  Check "14: tools\git already there - step 28 not started, git found (project) (code $($run.Code))" ((-not [IO.File]::Exists((Join-Path $s14e.Setup 'stand_ran.txt'))) -and $run.Out.Contains("  git found (project): $($s14e.Git)") -and $run.Out.Contains("  git: git version $Pinned"))
  $mutant01 = Join-Path $TempRoot 'mutant01.ps1'
  Set-Mutant $Step01Src $mutant01 'no second look after step 28' @("Get-L2GitStepReason `$step28Began }`r`n    `$gitSeen = Use-L2GitInPath -RegistryRoots `$GitRegistryRoots -KnownDirs `$GitKnownDirs -MachinePath `$GitMachinePath -UserPath `$GitUserPath`r`n", "Get-L2GitStepReason `$step28Began }`r`n")
  $s14m = New-Step01Case (Join-Path $TempRoot 's01m_found\proj') '0' $mutant01
  $run = Invoke-PsOut $s14m.Step $none01 @()
  Check '14 (proof): without the second look the MinGit step 28 put is not used - the step stops' ($run.Out.Contains('step 28 did not download MinGit') -and (-not $run.Out.Contains('01_core_pin.ps1 not found')))
  $text01 = Read-Crlf $Step01Src
  Check 'step 01: the head says MinGit into tools\git and nothing installed outside the project; no git-scm.com; the old probe kept' ($text01.Contains('downloads MinGit (the portable Git, about 50 MB) into tools\git of the project') -and $text01.Contains('nothing is') -and (-not $text01.Contains('installs Git for Windows')) -and (-not $text01.Contains('git-scm')) -and $text01.Contains('cmd /c "git --version >nul 2>&1"'))

  "== 15. Step 23 (copies against a local bare repository; the git of tools\git is a proxy to the real git)"
  $wrap23 = Join-Path $TempRoot 'run23.ps1'
  Write-Text $wrap23 ("param([string]`$StepFile, [string]`$Branch = '', [string]`$RestoreWorld = '', [string]`$RepoUrl = '', [switch]`$SkipBuild, [string]`$GitRegistryRoots = '',`r`n" +
    "  [string]`$GitKnownDirs = '', [string]`$GitMachinePath = '', [string]`$GitUserPath = '')`r`n" +
    "function global:Get-CimInstance { }`r`n" +
    "`$splat = @{}`r`n" +
    "foreach (`$key in @(`$PSBoundParameters.Keys)) { if (`$key -ne 'StepFile') { `$splat[`$key] = `$PSBoundParameters[`$key] } }`r`n" +
    "& `$StepFile @splat`r`n" +
    "exit `$LASTEXITCODE`r`n")
  function New-Step23Case {
    param([string]$Name, [string]$StandCode, [string]$Source = $Step23Src, [switch]$NoFind)
    $projDir = Join-Path (Join-Path $TempRoot $Name) 'proj'
    $setupDir = Join-Path $projDir 'setup'
    [void][IO.Directory]::CreateDirectory($setupDir)
    foreach ($part23 in $parts23) { Copy-Item -LiteralPath (Join-Path $Root "setup\$part23") -Destination (Join-Path $setupDir $part23) }
    Copy-Item -LiteralPath $Source -Destination (Join-Path $setupDir '23_update.ps1') -Force
    if (-not $NoFind) { Copy-Item -LiteralPath $FindSrc -Destination (Join-Path $setupDir '28_git_find.ps1') }
    Set-StandIn $setupDir $StandCode "proxy=$RealGit`n"
    return [pscustomobject]@{ Proj = $projDir; Setup = $setupDir; Step = (Join-Path $setupDir '23_update.ps1'); Log = (Join-Path $setupDir 'logs\23_update.log'); Git = (Join-Path $projDir 'tools\git\cmd\git.exe') }
  }
  function Invoke-Step23 {
    param($Case, [string[]]$StepArgs, [string]$Machine = 'none', [string]$User = 'none')
    $run = Invoke-PsOut $wrap23 (@($Case.Step) + $StepArgs + @('-SkipBuild', '-RepoUrl', $Bare, '-GitRegistryRoots', 'none', '-GitKnownDirs', 'none', '-GitMachinePath', $Machine, '-GitUserPath', $User)) @()
    $logText = Read-Text $Case.Log
    $endLine = @($logText.Split("`n") | Where-Object { $_ -match '^SETUP 23 ' }) | Select-Object -Last 1
    return @{ Code = $run.Code; End = "$endLine"; Log = $logText; Out = $run.Out }
  }
  $warn23 = 'WARNING: branch dev does not see the Git of the project folder (tools\git) - to come back from it with the wizard, Git must be installed on this PC (Git for Windows, https://git-scm.com). The switch goes on.'
  $s15 = New-Step23Case 's23_dev' '0'
  $run = Invoke-Step23 $s15 @('-Branch', 'dev')
  Check "15: no git - step 28 run as a child, its MinGit found (project) (end '$($run.End)')" ($run.Log.Contains('Git not found - running step 28 (setup\28_git.ps1: MinGit, about 50 MB, into tools\git; its log setup\logs\28_git.log)') -and $run.Log.Contains('step 28 ended with code 0') -and $run.Log.Contains("git found (project): $($s15.Git)"))
  Check "15: a ZIP install switched to dev (its find file does not know tools\git), no Git in a new window - the WARNING after the line of the branch, before the switch; FINISHED (end '$($run.End)')" ($run.Log.Contains($warn23) -and ($run.Log.IndexOf($warn23) -gt $run.Log.IndexOf('Branch dev of the main repository: ')) -and ($run.End -like 'SETUP 23 FINISHED*'))
  Check '15: tools\git stayed in place after the switch (not a leftover)' ([IO.File]::Exists($s15.Git) -and (-not $run.Log.Contains('tools/git/cmd/git.exe')))
  $s15b = New-Step23Case 's23_stage' '0'
  $run = Invoke-Step23 $s15b @('-Branch', 'stage')
  Check "15: switched to stage (its find file knows tools\git) - no WARNING (end '$($run.End)')" ((-not $run.Log.Contains('does not see the Git of the project folder')) -and $run.Log.Contains('Branch stage of the main repository: ') -and ($run.End -like 'SETUP 23 FINISHED*'))
  $s15c = New-Step23Case 's23_newwin' '0'
  [void](Set-FakeGit (Split-Path -Parent $s15c.Git) '' "proxy=$RealGit`n")
  $nw15 = Set-FakeGit (Join-Path $TempRoot 's23_newwin\userpath') '2.45.0.windows.1'
  $run = Invoke-Step23 $s15c @('-Branch', 'dev') 'none' (Split-Path -Parent $nw15)
  Check "15: MinGit of tools\git in use and a new window finds a Git of its own (the user PATH) - no WARNING (end '$($run.End)')" ((-not $run.Log.Contains('does not see the Git of the project folder')) -and $run.Log.Contains("git found (project): $($s15c.Git)") -and $run.Log.Contains('Branch dev of the main repository: ') -and ($run.End -like 'SETUP 23 FINISHED*'))
  $mutant23 = Join-Path $TempRoot 'mutant23.ps1'
  Set-Mutant $Step23Src $mutant23 'no look at a new window' @('  if (Test-L2GitInNewWindow -MachinePath $GitMachinePath -UserPath $GitUserPath) { return }', '')
  $s15cm = New-Step23Case 's23m_newwin' '0' $mutant23
  [void](Set-FakeGit (Split-Path -Parent $s15cm.Git) '' "proxy=$RealGit`n")
  $run = Invoke-Step23 $s15cm @('-Branch', 'dev') 'none' (Split-Path -Parent $nw15)
  Check '15 (proof): without the look at a new window the WARNING is written there too' $run.Log.Contains($warn23)
  $s15d = New-Step23Case 's23_fail' '1'
  $run = Invoke-Step23 $s15d @('-Branch', 'dev')
  Check "15: step 28 fails - the old stop naming step 28 and MinGit, nothing downloaded (end '$($run.End)')" (($run.Code -eq 1) -and $run.Log.Contains('step 28 ended with code 1') -and ($run.End -ceq 'SETUP 23 FAILED: Git is not installed - step 28 downloads MinGit into tools\git of the project: the button Download Git of the wizard (step Build or Update) or setup\28_git.bat (its log setup\logs\28_git.log), then run again.') -and (-not [IO.Directory]::Exists((Join-Path $s15d.Proj '.git'))))
  $s15e = New-Step23Case 's23_world' '0'
  $run = Invoke-Step23 $s15e @('-RestoreWorld', 'backup\nothing')
  Check "15: -RestoreWorld - no git, step 28 not run (end '$($run.End)')" ((-not [IO.File]::Exists((Join-Path $s15e.Setup 'stand_ran.txt'))) -and (-not $run.Log.Contains('Git not found')) -and ($run.End -like 'SETUP 23 FAILED*'))
  $s15f = New-Step23Case 's23_nofind' '0' $Step23Src -NoFind
  $run = Invoke-Step23 $s15f @('-Branch', 'dev')
  Check "15: a copy without 28_git_find.ps1 and without git - step 28 not run, the stop (end '$($run.End)')" (($run.Code -eq 1) -and (-not [IO.File]::Exists((Join-Path $s15f.Setup 'stand_ran.txt'))) -and ($run.End -like 'SETUP 23 FAILED: Git is not installed - step 28 downloads MinGit*'))
  $tree23 = [System.Management.Automation.Language.Parser]::ParseInput($text23, [ref]$null, [ref]$null)
  $call23 = @($tree23.FindAll({ param($node) ($node -is [System.Management.Automation.Language.CommandAst]) -and ($node.GetCommandName() -eq 'powershell.exe') -and $node.Extent.Text.Contains('-File $GitStepFile') }, $true))
  $alone23 = ($call23.Count -eq 1) -and ($call23[0].Parent -is [System.Management.Automation.Language.PipelineAst]) -and ($call23[0].Parent.PipelineElements.Count -eq 1)
  Check 'step 23 (parsed): step 28 runs as its own powershell.exe, alone in its pipeline (no pipe), only without -RestoreWorld' ($alone23 -and $text23.Contains("if ((-not `$RestoreWorld) -and (Get-Command Use-L2GitInPath -CommandType Function -ErrorAction SilentlyContinue)) {"))
} finally {
  $env:PATH = $pathKeep
  $Server.Stop()
  foreach ($leftProc in $script:Started) { try { if (-not $leftProc.HasExited) { $leftProc.Kill(); [void]$leftProc.WaitForExit(5000) } } catch { } }
  Remove-Item -LiteralPath 'Env:\L2GITTEST_USER' -ErrorAction SilentlyContinue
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
