# Step 08: the local AI model of the bots. The pinned llama.cpp b11972 (llm\bin) and the pinned Qwen3-4B Q4_K_M of Qwen
# (llm\models), then a short test: the server is started, asked and stopped. No admin rights, nothing outside the project folder,
# the server listens on 127.0.0.1 only. No questions: the launcher runs the step without a window and without input.
#  -Build cuda|vulkan|cpu - which build of llama.cpp to take; without it (auto) the step picks by the video card with the most
#   memory: 3.5 GiB or more ("a 4 GB card" shows Windows a bit less) and NVIDIA - cuda, another maker - vulkan, everything else (no
#   card, little memory, Windows does not answer) - cpu.
#  An engine that is there and answers --version is kept, whatever its version is. A folder llm\bin that does not work is renamed
#   to backup\llm\broken_<time>, never deleted.
#  Every address, size and SHA-256 is pinned below. Archives go to backup\llm\<name>.part, the model to llm\models\<name>.part;
#   a broken download goes on from the same place (now or at the next run); a file gets its real name only after the check of the
#   sum; a wrong sum - deleted and downloaded once more, wrong again - the step stops.
#  Whose model lies under the name of the pinned one is told by its first 16 MiB (the GGUF header of the file ends before that): the
#   pinned one - a part goes on, a spoiled one is downloaded again; another GGUF is a model of the player, kept whatever its size is;
#   something else - the step stops and touches nothing.
#  The free space of the disk is checked before the first downloaded byte.
#  llama-server.exe needs vcruntime140.dll, vcruntime140_1.dll and msvcp140.dll, a clean Windows has none of them: the missing ones
#   are copied from the JDK of the project (tools\jdk-27*\bin, step 01) next to the exe. One that is in System32 is never copied: an
#   old copy next to the exe would win over a newer one there.
#  llm\start_llm.bat of the repository is kept (30.11); the one-model line is written only when there is no such file.
#  The launcher reads: the headers "== 1. Video card ==" ... "== 4. Test ==", the line "Downloading cudart-...", the growing .part
#   files and the last line of the log - SETUP 08 FINISHED or SETUP 08 FAILED: <reason>. Do not change them on one side only.
#  The test server listens on a free port, never on 8080: the player may start the world meanwhile. Port 8080 taken before the test -
#   the test is skipped; taken during the test - the world has started, the test is broken off, the step is FINISHED all the same.
#  Programs started from here (curl, llama-server) die together with this process - a job object of Windows.
#  One run at a time: setup\logs\08_llm.lock is held open for the whole run; a second run says FAILED on the screen only.
#  A log line that cannot be written is skipped: the log never turns a done step into FAILED.
# Harness: tools\setup_test\LlmStepTest.ps1. Log: setup\logs\08_llm.log, of the test server - setup\logs\08_llm_server.log.
param([string]$Build = 'auto')
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

# ---- the pinned files (28.12): sizes in bytes, SHA-256
$EngineBuild = '11972'
$EngineUrl   = 'https://github.com/ggml-org/llama.cpp/releases/download/b11972'
$EngineSets  = @{
  cuda   = @{ Title = 'CUDA 12'; Unpacked = 1330000000; Files = @(
      @{ Name = 'llama-b11972-bin-win-cuda-12.4-x64.zip'; Size = 279764740; Sha = '2c8b6e789650f836291e7b1732dc6c11f6b3a1cf86440fc19d14caa2f55237bd' },
      @{ Name = 'cudart-llama-bin-win-cuda-12.4-x64.zip'; Size = 391443627; Sha = '8c79a9b226de4b3cacfd1f83d24f962d0773be79f1e7b75c6af4ded7e32ae1d6' }) }
  vulkan = @{ Title = 'Vulkan'; Unpacked = 105020189; Files = @(
      @{ Name = 'llama-b11972-bin-win-vulkan-x64.zip'; Size = 37347306; Sha = '5f3fa9b3ec948e6cb1af3c8f1063fa39c79f58bb5dc9bb9dfb2db890d098508d' }) }
  cpu    = @{ Title = 'CPU'; Unpacked = 63034141; Files = @(
      @{ Name = 'llama-b11972-bin-win-cpu-x64.zip'; Size = 24409699; Sha = '3ae2300ba3abbd7dc3ed1555a2688338451767737b1a66cd211becb4531244d2' }) }
}
$ModelFile = 'Qwen3-4B-Q4_K_M.gguf'
$ModelUrl  = 'https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/bc640142c66e1fdd12af0bd68f40445458f3869b/Qwen3-4B-Q4_K_M.gguf'
$ModelSize = 2497280256
$ModelSha  = '7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5'
$HeadBytes = 16777216          # bytes, the beginning that tells the pinned model from another one, and its SHA-256
$HeadSha   = 'e1beae032ed467484c1afacd96f07bf945cddfb6c37ee96b9f5ebbc3223142a8'

# ---- the rules
$MinCardBytes  = 3758096384    # bytes, 3.5 GiB: a card with less memory does not take the model
$ReserveBytes  = 524288000     # bytes, 500 MB left free on the disk
$Port          = 8080          # the port of the models; the test only watches it, never listens on it
$ExeWaitSec    = 120           # seconds, --version and --list-devices
$ConnectSec    = 30            # seconds, curl: no connection
$StallSec      = 60            # seconds, curl: slower than 1 KB/s for that long - the connection is dropped and made again
$RetryPauseSec = 5             # seconds between two tries of a download
$MaxIdleTries  = 3             # tries in a row that bring nothing new - the step stops
$MoveWaitSec   = 15            # seconds, a held folder of the engine is renamed again and again
$ReadyWaitSec  = 180          # seconds, the test server loads the model
$AskCardSec    = 120           # seconds, one answer on a video card
$AskCpuSec     = 300           # seconds, one answer on the processor
$MissingDll    = -1073741515   # exit code 0xC0000135: a library of the exe was not found
$RuntimeDlls   = @('vcruntime140.dll', 'vcruntime140_1.dll', 'msvcp140.dll')
$RuntimeUrl    = 'https://aka.ms/vs/17/release/vc_redist.x64.exe'

$Root       = Split-Path -Parent $PSScriptRoot
$SystemDir  = Join-Path $env:SystemRoot $(if ([Environment]::Is64BitProcess) { 'System32' } else { 'Sysnative' })
$LlmDir     = Join-Path $Root 'llm'
$BinDir     = Join-Path $LlmDir 'bin'
$ModelsDir  = Join-Path $LlmDir 'models'
$ModelPath  = Join-Path $ModelsDir $ModelFile
$ModelPart  = $ModelPath + '.part'
$BackupDir  = Join-Path $Root 'backup\llm'
$Staging    = Join-Path $BackupDir 'engine.unpack'
$ThreadFile = Join-Path $LlmDir 'threads_4b.txt'
$LogFile    = Join-Path $PSScriptRoot 'logs\08_llm.log'
$ServerLog  = Join-Path $PSScriptRoot 'logs\08_llm_server.log'
$LockFile   = Join-Path $PSScriptRoot 'logs\08_llm.lock'
$NoBom      = New-Object Text.UTF8Encoding($false)

# One write of the log with a few tries (somebody reads the fresh file); a write that never works is given up.
function Write-LogText([string]$line, [bool]$fresh, [int]$tries) {
  for ($attempt = 1; $attempt -le $tries; $attempt++) {
    try {
      if ($fresh) { [IO.File]::WriteAllText($LogFile, $line, $NoBom) } else { [IO.File]::AppendAllText($LogFile, $line, $NoBom) }
      return
    } catch {
      Start-Sleep -Milliseconds 100
    }
  }
}
function Log($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 5 }
# The end line: the launcher and the wizard read the result from it, so it gets more tries.
function Write-EndLine($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 20 }

function Get-Mb([double]$bytes) { return [string][math]::Round($bytes / 1MB) }
# The text as one line: the reason of a FAILED line must not break it.
function Get-OneLine([string]$text) { return (($text -replace '\s*[\r\n]+\s*', ' ').Trim()) }
# The length of a file; 0 - no file.
function Get-Length([string]$path) {
  if (-not [IO.File]::Exists($path)) { return [long]0 }
  return (New-Object IO.FileInfo($path)).Length
}

# The lock before the first line of the log: a second run must not start the log of the running one anew. A killed holder frees it by
# itself. Only a sharing violation means "another run"; any other error is told as it is.
$lockStream = $null
try {
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LockFile))
  $lockStream = New-Object IO.FileStream($LockFile, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
} catch {
  $lockError = $_.Exception.GetBaseException()
  # 0x80070020, 0x80070021: the file is open in another program.
  if (@(-2147024864, -2147024863) -contains $lockError.HResult) {
    Write-Host "`nSETUP 08 FAILED: step 08 already runs (setup\logs\08_llm.lock is held) - wait until it ends, then run it again. Nothing was changed."
  } else {
    Write-LogText "08_llm $(Get-Date)`r`n" $true 5
    Write-EndLine "`nSETUP 08 FAILED: the lock file setup\logs\08_llm.lock cannot be opened: $(Get-OneLine $lockError.Message) Nothing was changed."
  }
  exit 1
}

# ---------- video cards ----------
# The memory from the registry: a number (REG_QWORD) or bytes (REG_BINARY); nothing there - 0.
function ConvertTo-CardBytes($value) {
  if ($null -eq $value) { return [long]0 }
  if ($value -is [byte[]]) {
    if ($value.Length -ge 8) { return [math]::Max([long]0, [BitConverter]::ToInt64($value, 0)) }
    if ($value.Length -ge 4) { return [long][BitConverter]::ToUInt32($value, 0) }
    return [long]0
  }
  try { return [math]::Max([long]0, [long]$value) } catch { return [long]0 }
}

# 'VEN_10DE&DEV_2D04' of a device id, '' - the id has no such part.
function Get-CardKey([string]$deviceId) {
  if ($deviceId -match 'VEN_[0-9A-Fa-f]{4}&DEV_[0-9A-Fa-f]{4}') { return $Matches[0].ToUpperInvariant() }
  return ''
}

# The video cards of this Windows: Name, Id, Memory (bytes, 0 - not known).
function Get-VideoCards {
  $memoryOf = @{}
  $classKey = 'HKLM:\SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}'
  foreach ($regKey in @(Get-ChildItem -LiteralPath $classKey -ErrorAction SilentlyContinue | Where-Object { $_.PSChildName -match '^\d{4}$' })) {
    $values = Get-ItemProperty -LiteralPath $regKey.PSPath -ErrorAction SilentlyContinue
    if (-not $values) { continue }
    $cardKey = Get-CardKey ([string]$values.MatchingDeviceId)
    if (-not $cardKey) { continue }
    $cardBytes = ConvertTo-CardBytes $values.'HardwareInformation.qwMemorySize'
    if ((-not $memoryOf.ContainsKey($cardKey)) -or ($cardBytes -gt $memoryOf[$cardKey])) { $memoryOf[$cardKey] = $cardBytes }
  }
  foreach ($controller in @(Get-CimInstance -ClassName Win32_VideoController -OperationTimeoutSec 30)) {
    $cardKey = Get-CardKey ([string]$controller.PNPDeviceID)
    $cardMemory = if ($cardKey -and $memoryOf.ContainsKey($cardKey)) { $memoryOf[$cardKey] } else { [long]0 }
    [pscustomobject]@{ Name = [string]$controller.Name; Id = [string]$controller.PNPDeviceID; Memory = $cardMemory }
  }
}

# The build for these cards: the card with the most memory decides.
function Select-Build($cards) {
  $best = $null
  foreach ($card in @($cards)) {
    if ($card -and ((-not $best) -or ($card.Memory -gt $best.Memory))) { $best = $card }
  }
  if ((-not $best) -or ($best.Memory -lt $MinCardBytes)) { return 'cpu' }
  if ($best.Id -match 'VEN_10DE') { return 'cuda' }
  return 'vulkan'
}

# ---------- programs ----------
# Two things for the programs started from here. No error windows: Windows shows "the library was not found" for a broken exe and waits
# for a click nobody sees when the launcher runs this step; the exit code tells enough. And one job for all: when this process dies -
# closed, killed - Windows stops them too. An orphan curl would write the .part together with the curl of the next run, an orphan
# llama-server would keep the memory of the video card.
function Initialize-Children {
  try {
    Add-Type -TypeDefinition @'
using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
public static class L2Step08Native
{
	[StructLayout(LayoutKind.Sequential)]
	struct JobLimits
	{
		public long ProcessTime, JobTime;
		public uint Flags;
		public UIntPtr MinSet, MaxSet;
		public uint ActiveProcesses;
		public UIntPtr Affinity;
		public uint Priority, Scheduling;
		public ulong ReadCount, WriteCount, OtherCount, ReadBytes, WriteBytes, OtherBytes;
		public UIntPtr ProcessMemory, JobMemory, PeakProcessMemory, PeakJobMemory;
	}
	[DllImport("kernel32.dll")] static extern uint SetErrorMode(uint mode);
	[DllImport("kernel32.dll")] static extern IntPtr GetCurrentProcess();
	[DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern IntPtr CreateJobObject(IntPtr security, string name);
	[DllImport("kernel32.dll", SetLastError = true)] static extern bool SetInformationJobObject(IntPtr job, int kind, ref JobLimits limits, int size);
	[DllImport("kernel32.dll", SetLastError = true)] static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
	// The handle is never closed here: Windows closes it with the process.
	static IntPtr _job;
	public static void NoErrorWindows() { SetErrorMode(0x8003); }
	// "" - done, else the error of Windows.
	public static string DieTogether()
	{
		_job = CreateJobObject(IntPtr.Zero, null);
		if (_job == IntPtr.Zero) return new Win32Exception(Marshal.GetLastWin32Error()).Message;
		JobLimits limits = new JobLimits();
		limits.Flags = 0x2000; // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
		if (!SetInformationJobObject(_job, 9, ref limits, Marshal.SizeOf(typeof(JobLimits)))) return new Win32Exception(Marshal.GetLastWin32Error()).Message;
		if (!AssignProcessToJobObject(_job, GetCurrentProcess())) return new Win32Exception(Marshal.GetLastWin32Error()).Message;
		return "";
	}
}
'@
    [L2Step08Native]::NoErrorWindows()
    $jobError = [L2Step08Native]::DieTogether()
  } catch { $jobError = $_.Exception.Message }
  if ($jobError) { Log "NOTE: Windows gave no job object ($(Get-OneLine $jobError)): if this step is killed, look for a curl.exe or llama-server.exe left behind." }
}

# Runs a program without a window: Code ($null - it did not start or did not end in $limitSec) and Text (all it wrote to both streams;
# llama-server writes its version to stderr). 0 - no limit.
function Invoke-Exe([string]$exe, [string]$argLine, [int]$limitSec, [string]$folder = $Root) {
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe
  $info.Arguments = $argLine
  $info.WorkingDirectory = $folder
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  try { $child = [Diagnostics.Process]::Start($info) } catch { return @{ Code = $null; Text = "it does not start: $($_.Exception.GetBaseException().Message)" } }
  try {
    $outTask = $child.StandardOutput.ReadToEndAsync()
    $errTask = $child.StandardError.ReadToEndAsync()
    if ($limitSec -le 0) {
      $child.WaitForExit()
    } elseif (-not $child.WaitForExit($limitSec * 1000)) {
      try { $child.Kill() } catch { Log "NOTE: $exe could not be stopped: $(Get-OneLine $_.Exception.Message)" }
      return @{ Code = $null; Text = "no answer in $limitSec s" }
    }
    return @{ Code = $child.ExitCode; Text = ($outTask.Result + "`n" + $errTask.Result).Trim() }
  } finally { $child.Dispose() }
}

# ---------- downloads ----------
# SHA-256 of a file; $limit - only of its first bytes (0 - the whole file).
function Get-FileSha([string]$path, [long]$limit = 0) {
  $hasher = New-Object Security.Cryptography.SHA256Cng
  try {
    $stream = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite, 4096, [IO.FileOptions]::SequentialScan)
    try {
      $chunk = New-Object byte[] 4194304
      $rest = if ($limit -gt 0) { $limit } else { $stream.Length }
      while (($count = $stream.Read($chunk, 0, [int][math]::Min($rest, [long]$chunk.Length))) -gt 0) {
        [void]$hasher.TransformBlock($chunk, 0, $count, $chunk, 0)
        $rest -= $count
      }
      [void]$hasher.TransformFinalBlock($chunk, 0, 0)
    } finally { $stream.Dispose() }
    return ([BitConverter]::ToString($hasher.Hash) -replace '-', '').ToLowerInvariant()
  } finally { $hasher.Dispose() }
}

# Brings $part to $size bytes: goes on from what is there, again and again while the file grows. The own --retry of curl is not used:
# together with -C - it starts from the old place and spoils the file. curl gets the bare name of the .part and its folder as the
# working folder: so nothing depends on how the curl.exe of this Windows reads the letters of the path of the project.
function Receive-Part([string]$url, [string]$part, [long]$size) {
  $shownName = [IO.Path]::GetFileName($part) -replace '\.part$', ''
  $idleTries = 0
  $restarts = 0
  $farthest = Get-Length $part
  $reason = ''
  if ($farthest -gt $size) {
    Log "  $shownName.part is longer than the whole file - deleted."
    [IO.File]::Delete($part)
    $farthest = [long]0
  }
  while ($true) {
    $have = Get-Length $part
    if ($have -eq $size) { return }
    if (($idleTries -ge $MaxIdleTries) -or ($restarts -ge $MaxIdleTries)) {
      throw "cannot download ${shownName}: $reason. Check the internet connection and run this step again - it goes on from $(Get-Mb $have) MB of $(Get-Mb $size) MB (the part is kept)."
    }
    if ($idleTries -gt 0) { Start-Sleep -Seconds $RetryPauseSec }
    if ($have -gt 0) { Log "  goes on from $(Get-Mb $have) MB of $(Get-Mb $size) MB" }
    $run = Invoke-Exe 'curl.exe' "-L -g --fail -sS -C - --connect-timeout $ConnectSec --speed-limit 1024 --speed-time $StallSec -o `"$([IO.Path]::GetFileName($part))`" `"$url`"" 0 (Split-Path -Parent $part)
    $now = Get-Length $part
    $reason = (Get-OneLine "$($run.Text)").TrimEnd('.')
    if (-not $reason) { $reason = "curl ended with code $($run.Code), $now bytes of $size are here" }
    if ($now -gt $size) {
      $reason = "the server gives another file ($now bytes, $size expected)"
      $idleTries++
    } elseif ($now -gt $farthest) {
      $farthest = $now
      $idleTries = 0
    } else {
      $idleTries++
    }
    if ($now -ne $size) { Log "  the download stopped at $(Get-Mb $now) MB: $reason" }
    # Longer than the whole, or 33 - this server cannot go on from the middle: the next try starts from the beginning. The count of the
    # growth starts anew too; how many times that may happen has its own limit, or a bad server would keep this going for ever.
    if (($now -gt $size) -or (($run.Code -eq 33) -and [IO.File]::Exists($part))) {
      [IO.File]::Delete($part)
      $farthest = [long]0
      $restarts++
    }
  }
}

# Downloads into $target.part, checks the size and the sum, then gives the file its name. One more try when the sum is wrong.
function Get-PinnedFile([string]$url, [string]$target, [long]$size, [string]$sha) {
  $shownName = [IO.Path]::GetFileName($target)
  $part = $target + '.part'
  Log "Downloading $shownName ($(Get-Mb $size) MB)..."
  for ($round = 1; $round -le 2; $round++) {
    Receive-Part $url $part $size
    $gotSha = Get-FileSha $part
    if ($gotSha -eq $sha) {
      [IO.File]::Move($part, $target)
      Log "  $shownName is here: $size bytes, SHA-256 as pinned."
      return
    }
    [IO.File]::Delete($part)
    if ($round -eq 1) { Log "WARNING: the downloaded $shownName is spoiled (SHA-256 $gotSha) - deleted, downloading it once more from the beginning." }
  }
  throw "the downloaded $shownName is not the pinned file twice in a row (SHA-256 $gotSha, expected $sha) - it was deleted. Run this step again later; the same again - tell the developers."
}

# ---------- engine ----------
# Does llama-server.exe of this folder answer --version (code 0): Ok, Code, Line.
function Test-Engine([string]$folder) {
  $run = Invoke-Exe (Join-Path $folder 'llama-server.exe') '--version' $ExeWaitSec
  return @{ Ok = ($run.Code -eq 0); Code = $run.Code; Line = (Get-OneLine "$($run.Text)") }
}

# The build of an engine folder by its files (llm\VERSION.txt is in git and names CUDA before anything is installed).
function Get-EngineKind([string]$folder) {
  if ([IO.File]::Exists((Join-Path $folder 'ggml-cuda.dll'))) { return 'cuda' }
  if ([IO.File]::Exists((Join-Path $folder 'ggml-vulkan.dll'))) { return 'vulkan' }
  return 'cpu'
}

# The runtime libraries that are neither in System32 nor in $folder and where to take them: Name, Source. None in the JDK - stop.
function Get-RuntimePlan([string]$folder) {
  foreach ($dllName in $RuntimeDlls) {
    if ([IO.File]::Exists((Join-Path $SystemDir $dllName))) { continue }
    if ($folder -and [IO.File]::Exists((Join-Path $folder $dllName))) { continue }
    $dllSource = @(Get-ChildItem -LiteralPath (Join-Path $Root 'tools') -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue |
      ForEach-Object { Join-Path $_.FullName "bin\$dllName" } | Where-Object { [IO.File]::Exists($_) }) | Select-Object -First 1
    if (-not $dllSource) { throw "this Windows has no $dllName and the engine does not start without it. Set up the server first (step 01 brings a JDK with this library), or install Microsoft Visual C++ Redistributable: $RuntimeUrl - then run this step again." }
    [pscustomobject]@{ Name = $dllName; Source = $dllSource }
  }
}
function Copy-Runtime($plan, [string]$folder) {
  foreach ($item in @($plan)) {
    [IO.File]::Copy($item.Source, (Join-Path $folder $item.Name), $true)
    Log "  $($item.Name) is not in Windows - copied from the JDK of the project."
  }
}

# The archive into $Staging. Every name is checked before anything is written: nothing may lead outside the folder.
function Expand-EngineArchive([string]$zipPath) {
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  $zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
  try {
    $places = @()
    foreach ($entry in $zip.Entries) {
      $relName = ([string]$entry.FullName).Replace('/', '\')
      $bad = (-not $relName) -or $relName.StartsWith('\') -or $relName.Contains(':') -or (@($relName.Split('\') | Where-Object { $_ -eq '..' }).Count -gt 0)
      $entryPath = ''
      if (-not $bad) { try { $entryPath = [IO.Path]::GetFullPath([IO.Path]::Combine($Staging, $relName)) } catch { $bad = $true } }
      if ($bad -or (-not $entryPath.StartsWith($Staging + '\', [StringComparison]::OrdinalIgnoreCase))) {
        throw "the archive $([IO.Path]::GetFileName($zipPath)) has the entry '$($entry.FullName)' that leads outside its folder - the engine was not installed. Tell the developers."
      }
      $places += ,@($entry, $entryPath, $relName.EndsWith('\'))
    }
    [void][IO.Directory]::CreateDirectory($Staging)
    foreach ($place in $places) {
      if ($place[2]) { [void][IO.Directory]::CreateDirectory($place[1]); continue }
      [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($place[1]))
      [IO.Compression.ZipFileExtensions]::ExtractToFile($place[0], $place[1], $true)
    }
    return $places.Count
  } finally { $zip.Dispose() }
}

# A folder renamed (the same disk). llama-server that has just run (--version) or an antivirus may hold its files for a moment: a
# refused rename is tried again for at most $MoveWaitSec; still refused - the error of the last try.
function Move-Folder([string]$fromDir, [string]$toDir) {
  $moveWatch = [Diagnostics.Stopwatch]::StartNew()
  $noted = $false
  while ($true) {
    try { [IO.Directory]::Move($fromDir, $toDir); return }
    catch {
      $moveError = $_.Exception.GetBaseException()
      if ((-not (($moveError -is [UnauthorizedAccessException]) -or ($moveError -is [IO.IOException]))) -or ($moveWatch.Elapsed.TotalSeconds -ge $MoveWaitSec)) { throw $moveError }
      if (-not $noted) { Log "  $fromDir is held for a moment ($(Get-OneLine $moveError.Message)) - trying again for at most $MoveWaitSec s"; $noted = $true }
      Start-Sleep -Milliseconds 500
    }
  }
}

# llm\VERSION.txt names the engine that is there; nothing is written when it does already.
function Write-Version([string]$kind) {
  $versionPath = Join-Path $LlmDir 'VERSION.txt'
  $versionText = "llama.cpp b$EngineBuild ($($EngineSets[$kind].Title))`r`n"
  if ([IO.File]::Exists($versionPath) -and ([IO.File]::ReadAllText($versionPath) -ceq $versionText)) { return }
  [IO.File]::WriteAllText($versionPath, $versionText, (New-Object Text.ASCIIEncoding))
  Log "llm\VERSION.txt: $($versionText.Trim())"
}

function Remove-Staging {
  if ([IO.Directory]::Exists($Staging)) { Remove-Item -LiteralPath $Staging -Recurse -Force }
}

# Bytes still to download for the archives of a build.
function Get-ArchivesLeft($engineSet) {
  $left = [long]0
  foreach ($file in $engineSet.Files) {
    $zipPath = Join-Path $BackupDir $file.Name
    if ((Get-Length $zipPath) -eq $file.Size) { continue }
    $partLength = Get-Length ($zipPath + '.part')
    $left += if ($partLength -gt $file.Size) { $file.Size } else { $file.Size - $partLength }
  }
  return $left
}

# What lies under the name of the model: Kind (none; ready - the pinned size and beginning; old - a part of the pinned one left by the
# old step; spoiled - the pinned beginning, longer than the whole; own - another model of the player), Left - bytes still to download,
# Frees - bytes the deleted file gives back. Nothing is changed here; a file that is no model at all stops the step.
function Get-ModelPlan {
  $have = Get-Length $ModelPath
  $partLength = Get-Length $ModelPart
  if ($partLength -gt $ModelSize) { $partLength = [long]0 }
  if (-not [IO.File]::Exists($ModelPath)) { return @{ Kind = 'none'; Left = $ModelSize - $partLength; Frees = [long]0 } }
  $stream = [IO.File]::OpenRead($ModelPath)
  try { $mark = New-Object byte[] 4; [void]$stream.Read($mark, 0, 4) } finally { $stream.Dispose() }
  $isGguf = [Text.Encoding]::ASCII.GetString($mark) -ceq 'GGUF'
  $isPinned = if ($have -lt $HeadBytes) { ($have -eq 0) -or $isGguf } else { (Get-FileSha $ModelPath $HeadBytes) -eq $HeadSha }
  if (-not $isPinned) {
    if ($isGguf) { return @{ Kind = 'own'; Left = [long]0; Frees = [long]0 } }
    throw "llm\models\$ModelFile is not a model (no GGUF header, $have bytes). It was not touched: rename or delete it, then run this step again. Nothing was downloaded."
  }
  if ($have -eq $ModelSize) { return @{ Kind = 'ready'; Left = [long]0; Frees = [long]0 } }
  if ($have -lt $ModelSize) { return @{ Kind = 'old'; Left = $ModelSize - [math]::Max($have, $partLength); Frees = [long]0 } }
  return @{ Kind = 'spoiled'; Left = $ModelSize - $partLength; Frees = $have }
}

function Get-FreeBytes { return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace }

# The first line of a settings file of run_4b.bat as a number, else the default of run_4b.bat.
function Get-LlmNumber([string]$fileName, [int]$default) {
  $path = Join-Path $LlmDir $fileName
  if ([IO.File]::Exists($path) -and ("$([IO.File]::ReadAllText($path))" -match '\A(\d{1,3})[ \t]*(\r?\n|\z)')) { return [int]$Matches[1] }
  return $default
}

# The last lines of what the test server wrote that tell something: those with an error, else simply the last ones.
function Get-ServerWords([string]$written) {
  $said = @($written -split "`r?`n" | Where-Object { $_.Trim() })
  $errorLines = @($said | Where-Object { $_ -match 'error|fail|unable|cannot|could not|abort|out of memory' })
  if ($errorLines.Count -gt 0) { $said = $errorLines }
  if ($said.Count -eq 0) { return 'it wrote nothing' }
  $words = Get-OneLine (@($said | Select-Object -Last 3 | ForEach-Object { $_.Trim() }) -join ' | ')
  if ($words.Length -gt 600) { $words = $words.Substring(0, 600) + '...' }
  return $words
}

# ---------- the test: the server with the settings of run_4b.bat on a free port, a few questions ----------
# Does somebody listen on this port now.
function Test-PortTaken([int]$number) {
  try { return (@([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | Where-Object { $_.Port -eq $number }).Count -gt 0) } catch { return $false }
}

# A free port of this PC given by Windows, not one of the models.
function Get-TestPort {
  while ($true) {
    $probe = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Loopback, 0)
    $probe.Start()
    try { $testPort = ([Net.IPEndPoint]$probe.LocalEndpoint).Port } finally { $probe.Stop() }
    if (@($Port, 8080, 8081) -notcontains $testPort) { return $testPort }
  }
}

# Starts the test server without a window: Proc, OutTask and ErrTask (its streams), Words (filled by the stop). Not Start-Process: it
# takes the names of the log files as patterns and fails in a folder with [ ].
function Start-TestServer([string]$argLine) {
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = Join-Path $BinDir 'llama-server.exe'
  $info.Arguments = $argLine
  $info.WorkingDirectory = $LlmDir
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.StandardOutputEncoding = $NoBom
  $info.StandardErrorEncoding = $NoBom
  $started = [Diagnostics.Process]::Start($info)
  return @{ Proc = $started; OutTask = $started.StandardOutput.ReadToEndAsync(); ErrTask = $started.StandardError.ReadToEndAsync(); Words = $null }
}

# Stops the test server (only our own process) and writes what it said to its log. A second call does nothing.
function Stop-TestServer($server) {
  if ((-not $server) -or ($null -ne $server.Words)) { return }
  $server.Words = ''
  try {
    if (-not $server.Proc.HasExited) {
      $server.Proc.Kill()
      [void]$server.Proc.WaitForExit(10000)
      Log 'Test server stopped.'
    }
    if ($server.ErrTask.Wait(5000) -and $server.OutTask.Wait(5000)) {
      $written = $server.ErrTask.Result + $server.OutTask.Result
      $server.Words = Get-ServerWords $written
      [IO.File]::WriteAllText($ServerLog, $written, $NoBom)
    }
  } catch { Log "NOTE: the end of the test server: $(Get-OneLine $_.Exception.GetBaseException().Message)" }
}

# One request to the test server; the port of the models is watched meanwhile. State: ok; world - that port is taken now; late - no
# answer in $limitSec; failed. Text - the answer or the error.
function Send-Request($client, [string]$url, $body, [double]$limitSec) {
  $clock = [Diagnostics.Stopwatch]::StartNew()
  if ($null -ne $body) {
    $content = New-Object Net.Http.ByteArrayContent(,[byte[]]$body)
    [void]$content.Headers.TryAddWithoutValidation('Content-Type', 'application/json; charset=utf-8')
    $answer = $client.PostAsync($url, $content)
  } else { $answer = $client.GetAsync($url) }
  while (-not $answer.IsCompleted) {
    if (Test-PortTaken $Port) { return @{ State = 'world'; Text = '' } }
    if ($clock.Elapsed.TotalSeconds -ge $limitSec) { return @{ State = 'late'; Text = "no answer in $limitSec s" } }
    Start-Sleep -Milliseconds 200
  }
  if ($answer.IsFaulted) { return @{ State = 'failed'; Text = $answer.Exception.GetBaseException().Message } }
  $answerText = $answer.Result.Content.ReadAsStringAsync().Result
  if (-not $answer.Result.IsSuccessStatusCode) { return @{ State = 'failed'; Text = "$([int]$answer.Result.StatusCode) $answerText" } }
  return @{ State = 'ok'; Text = $answerText }
}

function Invoke-LlmTest([bool]$onCard) {
  if (Test-PortTaken $Port) {
    Log "NOTE: port $Port is taken (the model runs already, or another program) - the test is skipped."
    return
  }
  $worldNote = "NOTE: the world is started (port $Port is taken now) - the test is broken off."
  $slots = Get-LlmNumber 'slots_4b.txt' 2
  $shared = if ($slots -ge 2) { ' --kv-unified' } else { '' }
  $testPort = Get-TestPort
  $address = "http://127.0.0.1:$testPort"
  $serverArgs = "-m `"$ModelPath`" --host 127.0.0.1 --port $testPort -c 8192 -np $slots$shared -fa on -ctk q8_0 -ctv q8_0 -ngl $(Get-LlmNumber 'ngl_4b.txt' 99) --jinja -t $(Get-LlmNumber 'threads_4b.txt' 2)"
  $server = $null
  $client = $null
  try {
    Add-Type -AssemblyName System.Net.Http
    $handler = New-Object Net.Http.HttpClientHandler
    $handler.UseProxy = $false
    $client = New-Object Net.Http.HttpClient($handler)
    $client.Timeout = [Threading.Timeout]::InfiniteTimeSpan
    $server = Start-TestServer $serverArgs
    Log "Starting llama-server with the model at $address (up to $ReadyWaitSec s)..."
    $watch = [Diagnostics.Stopwatch]::StartNew()
    while ($true) {
      $ended = $server.Proc.HasExited
      # The world first: its model may have taken the memory of the card away from the test server.
      if (Test-PortTaken $Port) { Log $worldNote; return }
      if ($ended) {
        Stop-TestServer $server
        throw "the model does not start: llama-server ended with code $($server.Proc.ExitCode). Its last words: $($server.Words) (the whole log - setup\logs\08_llm_server.log)."
      }
      if ($watch.Elapsed.TotalSeconds -ge $ReadyWaitSec) {
        Stop-TestServer $server
        throw "the model did not load in $ReadyWaitSec s. The last words of llama-server: $($server.Words) (the whole log - setup\logs\08_llm_server.log)."
      }
      $health = Send-Request $client "$address/health" $null 2
      if (($health.State -eq 'ok') -and ($health.Text -match '"status"\s*:\s*"ok"')) { break }
      Start-Sleep -Milliseconds 500
    }
    Log "Server ready after ~$([math]::Round($watch.Elapsed.TotalSeconds)) s."
    if ($onCard -and ((Get-EngineKind $BinDir) -eq 'cuda')) {
      $smi = Invoke-Exe 'nvidia-smi.exe' '--query-gpu=driver_version,memory.used,memory.total --format=csv,noheader' 20
      if ($smi.Code -eq 0) { Log "Driver, video memory now: $(Get-OneLine $smi.Text)" }
    }

    # The texts are Russian (the bots speak Russian), written as escapes to keep this file ASCII: a grumpy dwarf spoiler of level 23;
    # "hello, where to level at 23?"; "will you sell 500 D-grade shots?"; "a player invites you to a party - answer with a line and an intent".
    $sys = '/no_think ' + [regex]::Unescape('\u0422\u044b \u2014 \u0413\u0440\u0438\u043c\u043b\u0438, \u0433\u043d\u043e\u043c-\u0441\u043f\u043e\u0439\u043b\u0435\u0440 23 \u0443\u0440\u043e\u0432\u043d\u044f \u043d\u0430 \u0441\u0435\u0440\u0432\u0435\u0440\u0435 Lineage 2 Interlude. \u0425\u0430\u0440\u0430\u043a\u0442\u0435\u0440: \u0432\u043e\u0440\u0447\u043b\u0438\u0432\u044b\u0439, \u0436\u0430\u0434\u043d\u044b\u0439, \u043d\u043e \u0434\u043e\u0431\u0440\u044b\u0439. \u041f\u0438\u0448\u0435\u0448\u044c \u043a\u043e\u0440\u043e\u0442\u043a\u043e, \u043a\u0430\u043a \u0436\u0438\u0432\u043e\u0439 \u0438\u0433\u0440\u043e\u043a \u0432 \u0447\u0430\u0442\u0435, \u0431\u0435\u0437 \u0441\u043c\u0430\u0439\u043b\u0438\u043a\u043e\u0432-\u044d\u043c\u043e\u0434\u0437\u0438, \u043f\u043e-\u0440\u0443\u0441\u0441\u043a\u0438.')
    $questions = @(
      @{ Name = 'chat'; User = [regex]::Unescape('\u041f\u0440\u0438\u0432\u0435\u0442! \u0413\u0434\u0435 \u043b\u0443\u0447\u0448\u0435 \u043a\u0430\u0447\u0430\u0442\u044c\u0441\u044f \u043d\u0430 23 \u0443\u0440\u043e\u0432\u043d\u0435?'); Schema = $null },
      @{ Name = 'chat2'; User = [regex]::Unescape('\u041f\u0440\u043e\u0434\u0430\u0448\u044c 500 \u0441\u043e\u0441\u043e\u043a D-\u0433\u0440\u0435\u0439\u0434\u0430?'); Schema = $null },
      @{ Name = 'intent-json'; User = [regex]::Unescape('\u0418\u0433\u0440\u043e\u043a Slava \u043f\u0438\u0448\u0435\u0442 \u0442\u0435\u0431\u0435 \u0432 \u043f\u0440\u0438\u0432\u0430\u0442: "\u0433\u043e \u0432 \u043f\u0430\u0442\u0438 \u043d\u0430 Ant Nest?". \u041e\u0442\u0432\u0435\u0442\u044c \u0440\u0435\u043f\u043b\u0438\u043a\u043e\u0439 \u0438 \u043d\u0430\u043c\u0435\u0440\u0435\u043d\u0438\u0435\u043c.')
        Schema = @{ type = 'object'; properties = @{ say = @{ type = 'string' }; intent = @{ type = 'string'; enum = @('none', 'party_accept', 'party_decline', 'trade_offer') } }; required = @('say', 'intent') } }
    )
    $askSec = $AskCardSec
    if (-not $onCard) { $questions = @($questions[0]); $askSec = $AskCpuSec }
    foreach ($question in $questions) {
      $request = @{ messages = @(@{ role = 'system'; content = $sys }, @{ role = 'user'; content = $question.User }); max_tokens = 120; temperature = 0.7 }
      if ($question.Schema) { $request.response_format = @{ type = 'json_schema'; json_schema = @{ name = 'reply'; schema = $question.Schema } } }
      $requestBytes = [Text.Encoding]::UTF8.GetBytes(($request | ConvertTo-Json -Depth 10))
      $watch = [Diagnostics.Stopwatch]::StartNew()
      $sent = Send-Request $client "$address/v1/chat/completions" $requestBytes $askSec
      if ($sent.State -eq 'ok') {
        try {
          $reply = ConvertFrom-Json $sent.Text
          $speed = $reply.timings
          Log ("[$($question.Name)] {0:N1} s total, prompt {1:N0} tok/s, generation {2:N1} tok/s, {3} tokens" -f $watch.Elapsed.TotalSeconds, $speed.prompt_per_second, $speed.predicted_per_second, $speed.predicted_n)
          Log "  Q: $($question.User)"
          Log "  A: $($reply.choices[0].message.content)"
          continue
        } catch { $sent = @{ State = 'failed'; Text = "the answer cannot be read: $($_.Exception.Message)" } }
      }
      # A server that falls breaks the connection a moment before its process ends.
      $ended = $server.Proc.WaitForExit($(if ($sent.State -eq 'failed') { 2000 } else { 0 }))
      if (($sent.State -eq 'world') -or (Test-PortTaken $Port)) { Log $worldNote; return }
      if ($ended) {
        Stop-TestServer $server
        throw "the model fell while answering: llama-server ended with code $($server.Proc.ExitCode). Its last words: $($server.Words) (the whole log - setup\logs\08_llm_server.log)."
      }
      Log "WARNING: the model loads, but the question '$($question.Name)' got no answer in $([math]::Round($watch.Elapsed.TotalSeconds)) s: $(Get-OneLine $sent.Text)"
      break
    }
  } finally {
    Stop-TestServer $server
    if ($client) { $client.Dispose() }
  }
}

Write-LogText "08_llm $(Get-Date)`r`n" $true 5
try {
  if (@('auto', 'cuda', 'vulkan', 'cpu') -notcontains $Build) { throw "-Build $Build is not taken: only cuda, vulkan or cpu. Nothing was changed." }
  if (-not [Environment]::Is64BitOperatingSystem) { throw 'the local model needs a 64-bit Windows. Nothing was changed.' }

  # ---------- 1. Video card ----------
  Log "`n== 1. Video card =="
  $cardList = @()
  try { $cardList = @(Get-VideoCards) } catch { Log "NOTE: Windows did not tell its video cards: $(Get-OneLine $_.Exception.Message)" }
  foreach ($seenCard in $cardList) { Log "  $($seenCard.Name): $(if ($seenCard.Memory -gt 0) { "$([math]::Round($seenCard.Memory / 1GB, 1)) GB" } else { 'memory not known' }) ($($seenCard.Id))" }
  if ($cardList.Count -eq 0) { Log '  no video card found' }
  if ($Build -eq 'auto') {
    $Build = Select-Build $cardList
    Log "Build of llama.cpp: $Build (by the video card)"
  } else {
    Log "Build of llama.cpp: $Build (asked with -Build; by the video card - $(Select-Build $cardList))"
  }

  # ---------- 2. Engine ----------
  Log "`n== 2. Engine =="
  Initialize-Children
  $engineReady = $false
  if ([IO.File]::Exists((Join-Path $BinDir 'llama-server.exe'))) {
    $engine = Test-Engine $BinDir
    if ((-not $engine.Ok) -and ($engine.Code -eq $MissingDll)) {
      $runtimePlan = @(Get-RuntimePlan $BinDir)
      if ($runtimePlan.Count -gt 0) {
        Copy-Runtime $runtimePlan $BinDir
        $engine = Test-Engine $BinDir
      }
    }
    if ($engine.Ok) {
      $engineReady = $true
      Log "llm\bin\llama-server.exe is here and answers - kept: $($engine.Line)"
      if ($engine.Line -match "\bbuild $EngineBuild\b") { Write-Version (Get-EngineKind $BinDir) }
      if ((Get-EngineKind $BinDir) -ne $Build) { Log "NOTE: it is the $(Get-EngineKind $BinDir) build, not $Build. To change it, delete the folder llm\bin and run this step again." }
    } else {
      Log "llm\bin\llama-server.exe does not answer (code $($engine.Code)): $($engine.Line)"
    }
  }
  $engineSet = $EngineSets[$Build]
  $modelPlan = Get-ModelPlan
  $toGet = [long]$modelPlan.Left
  if (-not $engineReady) {
    $runtimePlan = @(Get-RuntimePlan '')
    Remove-Staging
    $toGet += (Get-ArchivesLeft $engineSet) + $engineSet.Unpacked
  }
  if ($toGet -gt 0) {
    $needBytes = $toGet + $ReserveBytes
    $freeBytes = (Get-FreeBytes) + $modelPlan.Frees
    Log "Disk: $(Get-Mb $needBytes) MB needed, $(Get-Mb $freeBytes) MB free."
    if ($freeBytes -lt $needBytes) { throw "not enough space on the disk $([IO.Path]::GetPathRoot($Root)): needed $(Get-Mb $needBytes) MB, free $(Get-Mb $freeBytes) MB. Free some space and run this step again. Nothing was downloaded." }
  }
  if (-not $engineReady) {
    [void][IO.Directory]::CreateDirectory($BackupDir)
    if ([IO.Directory]::Exists($BinDir)) {
      if (@([IO.Directory]::GetFileSystemEntries($BinDir)).Count -eq 0) {
        [IO.Directory]::Delete($BinDir)
      } else {
        $aside = Join-Path $BackupDir ('broken_' + (Get-Date).ToString('yyyyMMdd_HHmmss_fff', [Globalization.CultureInfo]::InvariantCulture))
        try { Move-Folder $BinDir $aside } catch { throw "llm\bin does not work and cannot be moved aside ($($_.Exception.GetBaseException().Message.Trim())) - close the windows of the language models and run this step again. Nothing was downloaded." }
        Log "llm\bin did not work - renamed to backup\llm\$([IO.Path]::GetFileName($aside)) (delete it when you like)."
      }
    }
    Log "llama.cpp b$EngineBuild ($($engineSet.Title))"
    foreach ($file in $engineSet.Files) {
      $zipPath = Join-Path $BackupDir $file.Name
      if ([IO.File]::Exists($zipPath)) {
        # Left by a run that was stopped after the download.
        if (((Get-Length $zipPath) -eq $file.Size) -and ((Get-FileSha $zipPath) -eq $file.Sha)) { Log "$($file.Name) is here already."; continue }
        [IO.File]::Delete($zipPath)
      }
      Get-PinnedFile "$EngineUrl/$($file.Name)" $zipPath $file.Size $file.Sha
    }
    try {
      foreach ($file in $engineSet.Files) { Log "Unpacked $($file.Name): $(Expand-EngineArchive (Join-Path $BackupDir $file.Name)) files" }
      Copy-Runtime $runtimePlan $Staging
      $engine = Test-Engine $Staging
      if ((-not $engine.Ok) -or ($engine.Line -notmatch "\bbuild $EngineBuild\b")) { throw "the unpacked llama-server.exe does not answer as build $EngineBuild of llama.cpp (code $($engine.Code)): $($engine.Line). An antivirus may hold it; run this step again." }
      [void][IO.Directory]::CreateDirectory($LlmDir)
      try { Move-Folder $Staging $BinDir } catch { throw "the unpacked engine cannot be renamed to llm\bin ($($_.Exception.GetBaseException().Message.Trim())) - an antivirus may hold it; run this step again, nothing is downloaded twice." }
    } catch {
      $unpackError = $_.Exception.Message
      try { Remove-Staging } catch { Log "NOTE: backup\llm\engine.unpack stays: $(Get-OneLine $_.Exception.Message)" }
      throw $unpackError
    }
    Write-Version $Build
    Log "llm\bin is ready: $($engine.Line)"
  }
  # The archives are not needed any more; a stopped run may have left some, of another build too. Only the names of the table.
  foreach ($file in @($EngineSets.Values | ForEach-Object { $_.Files })) {
    foreach ($leftPath in @((Join-Path $BackupDir $file.Name), (Join-Path $BackupDir "$($file.Name).part"))) {
      try { if ([IO.File]::Exists($leftPath)) { [IO.File]::Delete($leftPath) } } catch { Log "NOTE: $leftPath could not be deleted: $(Get-OneLine $_.Exception.Message)" }
    }
  }
  $engineKind = Get-EngineKind $BinDir
  $onCard = $false
  if ($engineKind -ne 'cpu') {
    # Lines like "  CUDA0: NVIDIA GeForce RTX 5060 Ti (16310 MiB, 15172 MiB free)" under "Available devices:".
    $devices = Invoke-Exe (Join-Path $BinDir 'llama-server.exe') '--list-devices' $ExeWaitSec
    $deviceLines = @("$($devices.Text)" -split "`r?`n" | Where-Object { $_ -match '^\s*(CUDA|Vulkan)\d+\s*:\s*\S' })
    $onCard = $deviceLines.Count -gt 0
    foreach ($deviceLine in $deviceLines) { Log "  the engine sees $($deviceLine.Trim())" }
    if (-not $onCard) { Log "WARNING: the engine ($engineKind) does not see the video card - update its driver. Until then the model works on the processor, slowly." }
  } elseif (-not [IO.File]::Exists($ThreadFile)) {
    $threads = [math]::Max(2, [math]::Floor([Environment]::ProcessorCount / 2))
    [IO.File]::WriteAllText($ThreadFile, "$threads`r`n", (New-Object Text.ASCIIEncoding))
    Log "The model works on the processor: $threads threads (llm\threads_4b.txt)."
  }

  # ---------- 3. Model ----------
  Log "`n== 3. Model =="
  [void][IO.Directory]::CreateDirectory($ModelsDir)
  if ($modelPlan.Kind -eq 'own') {
    Log "NOTE: llm\models\$ModelFile is another model than the pinned one ($(Get-Length $ModelPath) bytes) - it is a model of your own, kept as it is."
  } elseif ($modelPlan.Kind -eq 'ready') {
    Log "llm\models\$ModelFile is here - checking its SHA-256 (up to a minute on a slow disk)..."
    if ((Get-FileSha $ModelPath) -eq $ModelSha) {
      Log "  the model is whole: SHA-256 as pinned."
    } else {
      Log "WARNING: llm\models\$ModelFile is spoiled (its SHA-256 is wrong) - deleted, downloading it again."
      [IO.File]::Delete($ModelPath)
    }
  } elseif ($modelPlan.Kind -eq 'spoiled') {
    Log "WARNING: llm\models\$ModelFile is spoiled (longer than the whole model) - deleted, downloading it again."
    [IO.File]::Delete($ModelPath)
  } elseif ($modelPlan.Kind -eq 'old') {
    # The old step 08 downloaded right under the real name: the longer of the two parts goes on.
    if (((Get-Length $ModelPart) -ge (Get-Length $ModelPath)) -and ((Get-Length $ModelPart) -le $ModelSize) -and [IO.File]::Exists($ModelPart)) {
      [IO.File]::Delete($ModelPath)
    } else {
      if ([IO.File]::Exists($ModelPart)) { [IO.File]::Delete($ModelPart) }
      [IO.File]::Move($ModelPath, $ModelPart)
    }
    Log "llm\models\$ModelFile is not whole - the download goes on."
  }
  if (-not [IO.File]::Exists($ModelPath)) { Get-PinnedFile $ModelUrl $ModelPath $ModelSize $ModelSha }

  # 30.11: the repository ships llm\start_llm.bat (the launcher of both models in their own windows); this step used to overwrite it.
  $starter = Join-Path $LlmDir 'start_llm.bat'
  if ([IO.File]::Exists($starter)) {
    Log 'llm\start_llm.bat is already there - kept.'
  } else {
    $oneModelArgs = "-m `"%~dp0models\$ModelFile`" --host 127.0.0.1 --port $Port -c 4096 -ngl 99 --jinja -t 6"
    [IO.File]::WriteAllText($starter, "@echo off`r`ntitle L2 LLM (llama-server :$Port)`r`n`"%~dp0bin\llama-server.exe`" $oneModelArgs`r`npause`r`n", [Text.Encoding]::ASCII)
    Log "Wrote llm\start_llm.bat: llama-server $oneModelArgs"
  }

  # ---------- 4. Test ----------
  Log "`n== 4. Test =="
  Invoke-LlmTest $onCard
  Write-EndLine "`nSETUP 08 FINISHED"
} catch {
  Write-EndLine "`nSETUP 08 FAILED: $(Get-OneLine $_.Exception.Message)"
  exit 1
} finally {
  if ($lockStream) { $lockStream.Dispose() }
}
