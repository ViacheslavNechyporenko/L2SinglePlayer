# Steps 36 (geodata) and 37 (game client), ADR-2012: what both of them do the same way - dot-sourced by the two steps; functions only,
# nothing happens here by itself. Taken over from setup\08_llm.ps1 (the lock, the log, the job object, the download that goes on from
# the same place, the check of the sum), new here: Google Drive that answers with a page, the unpacking, the file of the player.
#  - The step sets before the dot-sourcing: $Root, $LogFile, $LockFile; the settings below are of this file.
#  - A pin is a table of the step: Name, DriveId, Size (bytes), Sha (SHA-256) - the archive on the Google Drive of the author. Or, of the
#    programs steps 01, 28 and 32 bring (29.12, 30.12): Name and Urls, its https addresses. With Size and Sha they all have one and the same file: whatever
#    is wrong with one, the next one is asked. Without the two it is "the newest one": nothing of an earlier run is gone on with, the
#    archive is read through instead of the sum. Fallback = 'missing' - the next address has another file, a worse one: it is asked only
#    when the one before answers that it has none (404, 410), never after a trouble that passes.
#  - Downloads go to backup\download\<name>.part; the real name is given only to a file with the right size and sum
#    (or read through to its end).
#  - "Google Drive did not give the file" - the stable words of a refusal of the Drive (the launcher finds the reason by them). A refusal
#    is any answer that is not the archive: a page with code 200 (told by the first bytes, and by the type when the Drive answers a
#    page to a request for the rest), or the codes 401, 403, 404, 429. A good part is never lost to it.
#  - "cannot download <name>" - the same of any other trouble, and of the addresses of Urls when the last of them did not give the file.
# Harness: tools\setup_test\ClientGeodataStepTest.ps1; of Urls - tools\setup_test\ToolsDownloadStepTest.ps1; of -stepStays - GitStepTest.ps1 and
# LocalDbStepTest.ps1 there.

$DriveUrl      = 'https://drive.usercontent.google.com/download?id={0}&export=download&confirm=t'
$DrivePage     = 'https://drive.google.com/file/d/{0}/view'
$ReserveBytes  = 524288000     # bytes, 500 MB left free on the disk
$ConnectSec    = 30            # seconds, curl: no connection
$StallSec      = 60            # seconds, curl: slower than 1 KB/s for that long - the connection is dropped and made again
$RetryPauseSec = 5             # seconds between two tries of a download
$MaxIdleTries  = 3             # tries in a row that bring nothing new - the step stops
$MoveWaitSec   = 60            # seconds, a held folder or file is moved again and again (an antivirus reads fresh files)
$UnpackIdleSec = 600           # seconds, the folder of the unpacking does not grow for that long - the program is stopped
$DownloadDir   = Join-Path $Root 'backup\download'
$SystemDir     = Join-Path $env:SystemRoot $(if ([Environment]::Is64BitProcess) { 'System32' } else { 'Sysnative' })
$NoBom         = New-Object Text.UTF8Encoding($false)
$LockStream    = $null

# ---------- log ----------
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
function Start-Log { Write-LogText "$([IO.Path]::GetFileNameWithoutExtension($LogFile)) $(Get-Date)`r`n" $true 5 }
function Log($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 5 }
# The end line: the launcher reads the result from it, so it gets more tries.
function Write-EndLine($message) { Write-Host $message; Write-LogText (("$message" -replace "`r?`n", "`r`n") + "`r`n") $false 20 }

function Get-Mb([double]$bytes) { return [string][math]::Round($bytes / 1MB) }
# The text as one line: the reason of a FAILED line must not break it.
function Get-OneLine([string]$text) { return (($text -replace '\s*[\r\n]+\s*', ' ').Trim()) }
# The length of a file; 0 - no file.
function Get-Length([string]$path) {
  if (-not [IO.File]::Exists($path)) { return [long]0 }
  return (New-Object IO.FileInfo($path)).Length
}

# ---------- lock ----------
# Takes the lock before the first line of the log: a second run must not start the log of the running one anew. '' - taken; 'busy' -
# another run holds it; any other text - the error of Windows. A killed holder frees the lock by itself.
function Enter-StepLock {
  try {
    [void][IO.Directory]::CreateDirectory((Split-Path -Parent $LockFile))
    $script:LockStream = New-Object IO.FileStream($LockFile, [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::Read)
    return ''
  } catch {
    $lockError = $_.Exception.GetBaseException()
    # 0x80070020, 0x80070021: the file is open in another program.
    if (@(-2147024864, -2147024863) -contains $lockError.HResult) { return 'busy' }
    return (Get-OneLine $lockError.Message)
  }
}
function Exit-StepLock { if ($script:LockStream) { $script:LockStream.Dispose(); $script:LockStream = $null } }

# ---------- programs ----------
# No error windows of the programs started from here, and one job for all of them: when this process dies - closed, killed - Windows
# stops them too. An orphan curl would write the .part together with the curl of the next run. And the real path of a folder.
# -stepStays (steps 28 and 32): this process stays out of the job, for whatever else it starts lives on its own - the mariadbd of step 32
# must not be killed in the middle of its writing. Then each program of Invoke-Exe has a dying job of its own.
function Initialize-Children([switch]$stepStays) {
  try {
    Add-Type -TypeDefinition @'
using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;
public static class L2DownloadNative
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
	[DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern IntPtr CreateFile(string name, uint access, uint share, IntPtr security, uint mode, uint flags, IntPtr template);
	[DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)] static extern uint GetFinalPathNameByHandle(IntPtr file, StringBuilder path, uint size, uint flags);
	[DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);
	[DllImport("kernel32.dll", SetLastError = true)] static extern bool TerminateJobObject(IntPtr job, uint code);
	// The handle is never closed here: Windows closes it with the process.
	static IntPtr _job;
	static bool _eachDies;
	public static void NoErrorWindows() { SetErrorMode(0x8003); }
	// "" - done, else the error of Windows.
	public static string DieTogether()
	{
		_job = CreateJobObject(IntPtr.Zero, null);
		if ((_job == IntPtr.Zero) || !Dies(_job) || !AssignProcessToJobObject(_job, GetCurrentProcess())) return new Win32Exception(Marshal.GetLastWin32Error()).Message;
		return "";
	}
	// The other way: this process stays out, every job of JobOf dies with it.
	public static void EachDies() { _eachDies = true; }
	// The job ends with its last handle, and everything in it too.
	static bool Dies(IntPtr job)
	{
		JobLimits limits = new JobLimits();
		limits.Flags = 0x2000; // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
		return SetInformationJobObject(job, 9, ref limits, Marshal.SizeOf(typeof(JobLimits)));
	}
	// A job of its own for one program (inside the job above, if there is one), so that it can be stopped with everything it has started.
	// IntPtr.Zero - Windows gave none.
	public static IntPtr JobOf(IntPtr process)
	{
		IntPtr job = CreateJobObject(IntPtr.Zero, null);
		if ((job != IntPtr.Zero) && ((_eachDies && !Dies(job)) || !AssignProcessToJobObject(job, process))) { CloseHandle(job); job = IntPtr.Zero; }
		return job;
	}
	public static void StopJob(IntPtr job) { TerminateJobObject(job, 1); }
	public static void CloseJob(IntPtr job) { if (job != IntPtr.Zero) CloseHandle(job); }
	// The path of a folder with every link and SUBST on the way opened; "" - Windows does not tell.
	public static string RealPath(string folder)
	{
		// 7 - share everything, 3 - OPEN_EXISTING, 0x02000000 - FILE_FLAG_BACKUP_SEMANTICS (a folder)
		IntPtr handle = CreateFile(folder, 0, 7, IntPtr.Zero, 3, 0x02000000, IntPtr.Zero);
		if (handle == new IntPtr(-1)) return "";
		try
		{
			StringBuilder path = new StringBuilder(32768);
			uint length = GetFinalPathNameByHandle(handle, path, 32768, 0);
			if ((length == 0) || (length >= 32768)) return "";
			string real = path.ToString();
			if (real.StartsWith(@"\\?\UNC\")) return @"\\" + real.Substring(8);
			return real.StartsWith(@"\\?\") ? real.Substring(4) : real;
		}
		finally { CloseHandle(handle); }
	}
}
'@
    [L2DownloadNative]::NoErrorWindows()
    $jobError = ''
    if ($stepStays) { [L2DownloadNative]::EachDies() } else { $jobError = [L2DownloadNative]::DieTogether() }
  } catch { $jobError = $_.Exception.Message }
  if ($jobError) { Log "NOTE: Windows gave no job object ($(Get-OneLine $jobError)): if this step is killed, look for a curl.exe or tar.exe left behind." }
}

# How much is in a folder: bytes and files; it only has to change while a program writes there.
function Get-FolderMark([string]$dir) {
  try {
    $markBytes = [long]0
    $markFiles = 0
    foreach ($inFile in (New-Object IO.DirectoryInfo($dir)).EnumerateFiles('*', [IO.SearchOption]::AllDirectories)) { $markBytes += $inFile.Length; $markFiles++ }
    return "$markBytes $markFiles"
  } catch { return '' }
}
# Runs a program without a window and without input: Code ($null - it did not start or was stopped), Out and Err (all it wrote), Text
# (both). $limitSec - it may run that long (0 - no limit of ours: curl has its own); with $growDir - as long as that folder grows, and
# $limitSec more. After that the program is stopped with everything it has started.
function Invoke-Exe([string]$exe, [string]$argLine, [string]$folder = $Root, [int]$limitSec = 0, [string]$growDir = '') {
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe
  $info.Arguments = $argLine
  $info.WorkingDirectory = $folder
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  try { $child = [Diagnostics.Process]::Start($info) } catch {
    $startError = "it does not start: $($_.Exception.GetBaseException().Message)"
    return @{ Code = $null; Out = ''; Err = $startError; Text = $startError }
  }
  $childJob = [IntPtr]::Zero
  try {
    try { $childJob = [L2DownloadNative]::JobOf($child.Handle) } catch { $childJob = [IntPtr]::Zero }
    $child.StandardInput.Close()
    $outTask = $child.StandardOutput.ReadToEndAsync()
    $errTask = $child.StandardError.ReadToEndAsync()
    $stopped = $false
    if ($limitSec -le 0) { $child.WaitForExit() } else {
      $idleWatch = [Diagnostics.Stopwatch]::StartNew()
      $lastMark = ''
      while (-not $child.WaitForExit(2000)) {
        if ($growDir) {
          $newMark = Get-FolderMark $growDir
          if ($newMark -ne $lastMark) { $lastMark = $newMark; $idleWatch.Restart() }
        }
        if ($idleWatch.Elapsed.TotalSeconds -lt $limitSec) { continue }
        $stopped = $true
        if ($childJob -ne [IntPtr]::Zero) { [L2DownloadNative]::StopJob($childJob) } else { try { $child.Kill() } catch { } }
        [void]$child.WaitForExit(10000)
        break
      }
    }
    # A program left behind by the child may hold its output: not waited for without end.
    $outText = if ($outTask.Wait(10000)) { $outTask.Result } else { '' }
    $errText = if ($errTask.Wait(10000)) { $errTask.Result } else { '' }
    if ($stopped) {
      $stopText = "it did not end $(if ($growDir) { "and unpacked nothing new " })in $limitSec s and was stopped"
      return @{ Code = $null; Out = $outText; Err = $stopText; Text = $stopText }
    }
    return @{ Code = $child.ExitCode; Out = $outText; Err = $errText; Text = ($outText + "`n" + $errText).Trim() }
  } finally {
    if ($childJob -ne [IntPtr]::Zero) { [L2DownloadNative]::CloseJob($childJob) }
    $child.Dispose()
  }
}

# ---------- files ----------
# SHA-256 of a file.
function Get-FileSha([string]$path) {
  $hasher = New-Object Security.Cryptography.SHA256Cng
  try {
    $stream = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite, 4096, [IO.FileOptions]::SequentialScan)
    try {
      $chunk = New-Object byte[] 4194304
      while (($count = $stream.Read($chunk, 0, $chunk.Length)) -gt 0) { [void]$hasher.TransformBlock($chunk, 0, $count, $chunk, 0) }
      [void]$hasher.TransformFinalBlock($chunk, 0, 0)
    } finally { $stream.Dispose() }
    return ([BitConverter]::ToString($hasher.Hash) -replace '-', '').ToLowerInvariant()
  } finally { $hasher.Dispose() }
}

# A finished temporary file gets its name in one move: whoever looks sees the old file or the new one, never a half. A held file is
# tried again for a while.
function Move-File([string]$fromFile, [string]$toFile) {
  $moveWatch = [Diagnostics.Stopwatch]::StartNew()
  while ($true) {
    try {
      if ([IO.File]::Exists($toFile)) { [IO.File]::Replace($fromFile, $toFile, [NullString]::Value) } else { [IO.File]::Move($fromFile, $toFile) }
      return
    } catch {
      $moveError = $_.Exception.GetBaseException()
      if (-not (Test-HeldError $moveError $moveWatch)) { throw $moveError }
      Start-Sleep -Milliseconds 500
    }
  }
}
# A small text file, on the disk for sure before it gets its name.
function Write-SafeText([string]$path, [string]$text) {
  $textBytes = $NoBom.GetBytes($text)
  $stream = New-Object IO.FileStream("$path.part", [IO.FileMode]::Create, [IO.FileAccess]::Write, [IO.FileShare]::Read)
  try { $stream.Write($textBytes, 0, $textBytes.Length); $stream.Flush($true) } finally { $stream.Dispose() }
  Move-File "$path.part" $path
}
# A copy of a file by way of $tempFile, on the disk for sure, its sum looked at before it gets its name; the time of the file goes along.
function Copy-SafeFile([string]$fromFile, [string]$tempFile, [string]$toFile, [string]$wantSha) {
  $inStream = New-Object IO.FileStream($fromFile, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
  try {
    $stream = New-Object IO.FileStream($tempFile, [IO.FileMode]::Create, [IO.FileAccess]::Write, [IO.FileShare]::Read)
    try { $inStream.CopyTo($stream); $stream.Flush($true) } finally { $stream.Dispose() }
  } finally { $inStream.Dispose() }
  if ((Get-FileSha $tempFile) -ne $wantSha) { [IO.File]::Delete($tempFile); throw "$fromFile does not have the expected SHA-256 ($wantSha)" }
  [IO.File]::SetLastWriteTimeUtc($tempFile, [IO.File]::GetLastWriteTimeUtc($fromFile))
  Move-File $tempFile $toFile
}

# Up to $count bytes of a file from $offset as hex: '52-61-72-21'.
function Get-FileHex([string]$path, [long]$offset, [int]$count) {
  $stream = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
  try {
    [void]$stream.Seek($offset, [IO.SeekOrigin]::Begin)
    $piece = New-Object byte[] $count
    $got = $stream.Read($piece, 0, $count)
    return [BitConverter]::ToString($piece, 0, $got)
  } finally { $stream.Dispose() }
}

# Does the file begin as an archive: 'Rar!' 1A 07 or 'PK' 03 04; of a file shorter than that - as far as it goes.
function Test-ArchiveHead([string]$path) {
  $head = Get-FileHex $path 0 6
  if (-not $head) { return $false }
  foreach ($mark in '52-61-72-21-1A-07', '50-4B-03-04') {
    $common = [math]::Min($mark.Length, $head.Length)
    if ($head.Substring(0, $common) -eq $mark.Substring(0, $common)) { return $true }
  }
  return $false
}

# Reads a .zip through, every file of it: '' - it is whole, else what is wrong. For an archive without a pinned sum. What it cannot see
# (one byte for another) tar.exe finds out by the sums inside the archive.
function Get-ZipDamage([string]$path) {
  try {
    Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
    $zipFile = [IO.Compression.ZipFile]::OpenRead($path)
    try {
      if ($zipFile.Entries.Count -eq 0) { return 'there is nothing in it' }
      $chunk = New-Object byte[] 1048576
      foreach ($zipEntry in $zipFile.Entries) {
        $unpacked = [long]0
        $stream = $zipEntry.Open()
        try { while (($count = $stream.Read($chunk, 0, $chunk.Length)) -gt 0) { $unpacked += $count } } finally { $stream.Dispose() }
        if ($unpacked -ne $zipEntry.Length) { return "$($zipEntry.FullName) in it is not whole" }
      }
      return ''
    } finally { $zipFile.Dispose() }
  } catch { return (Get-OneLine $_.Exception.GetBaseException().Message) }
}

function Get-FreeBytes { return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace }
# Stops the step before the first downloaded byte when the disk is too small.
function Assert-Space([long]$bytes) {
  $needBytes = $bytes + $ReserveBytes
  $freeBytes = Get-FreeBytes
  Log "Disk: $(Get-Mb $needBytes) MB needed, $(Get-Mb $freeBytes) MB free."
  if ($freeBytes -lt $needBytes) { throw "not enough space on the disk $([IO.Path]::GetPathRoot($Root)): needed $(Get-Mb $needBytes) MB, free $(Get-Mb $freeBytes) MB. Free some space and run this step again. Nothing was downloaded." }
}

# Does a refused move deserve another try: a program that holds the file lets it go after a while.
function Test-HeldError($moveError, $moveWatch) {
  return ((($moveError -is [UnauthorizedAccessException]) -or ($moveError -is [IO.IOException])) -and ($moveWatch.Elapsed.TotalSeconds -lt $MoveWaitSec))
}
# A folder renamed (the same disk), tried again for at most $MoveWaitSec; still refused - the error of the last try.
function Move-Folder([string]$fromDir, [string]$toDir) {
  $moveWatch = [Diagnostics.Stopwatch]::StartNew()
  $noted = $false
  while ($true) {
    try { [IO.Directory]::Move($fromDir, $toDir); return }
    catch {
      $moveError = $_.Exception.GetBaseException()
      if (-not (Test-HeldError $moveError $moveWatch)) { throw $moveError }
      if (-not $noted) { Log "  $fromDir is held for a moment ($(Get-OneLine $moveError.Message)) - trying again for at most $MoveWaitSec s"; $noted = $true }
      Start-Sleep -Milliseconds 500
    }
  }
}

# Deletes a folder with everything in it. A link inside (or the folder itself being one) is removed as a link: nothing behind it is
# touched. Read-only files go too.
function Remove-Tree([string]$dir) {
  if (-not [IO.Directory]::Exists($dir)) { return }
  if (([IO.File]::GetAttributes($dir) -band [IO.FileAttributes]::ReparsePoint) -eq 0) {
    foreach ($inFile in [IO.Directory]::GetFiles($dir)) {
      if (([IO.File]::GetAttributes($inFile) -band [IO.FileAttributes]::ReadOnly) -ne 0) { [IO.File]::SetAttributes($inFile, [IO.FileAttributes]::Normal) }
      [IO.File]::Delete($inFile)
    }
    foreach ($inDir in [IO.Directory]::GetDirectories($dir)) { Remove-Tree $inDir }
  }
  [IO.Directory]::Delete($dir, $false)
}
# Only a folder of our own: backup\download\<name>.unpack.
function Remove-Staging([string]$stagingDir) {
  if (((Split-Path -Parent $stagingDir) -ne $DownloadDir) -or (-not $stagingDir.EndsWith('.unpack'))) { throw "$stagingDir is not a temporary folder of this step." }
  Remove-Tree $stagingDir
}
# The same when it is not needed any more: a held file there is no failure of the step.
function Clear-Staging([string]$stagingDir) {
  try { Remove-Staging $stagingDir } catch { Log "NOTE: $stagingDir stays, delete it when you like: $(Get-OneLine $_.Exception.GetBaseException().Message)" }
}

# ---------- downloads ----------
# The proxy Windows has for this address, as curl wants it: the scheme, the host and always the port (curl takes 1080 without it); '' -
# none, or it cannot be read. curl.exe does not look at the settings of Windows by itself. A name and a password in it are left out: the command line and the log are open to everybody.
# $readProxy gives the System.Net.IWebProxy.
function Get-ProxyOf([string]$url, [scriptblock]$readProxy) {
  try {
    $webProxy = & $readProxy
    $target = [Uri]$url
    if ((-not $webProxy) -or $webProxy.IsBypassed($target)) { return '' }
    $proxyUri = $webProxy.GetProxy($target)
    if ((-not $proxyUri) -or ($proxyUri -eq $target) -or ($proxyUri.Scheme -ne 'http')) { return '' }
    return ('{0}://{1}:{2}' -f $proxyUri.Scheme, $proxyUri.Host, $proxyUri.Port)
  } catch { return '' }
}
# Brings $part to the size of the pin: goes on from what is there, again and again while the file grows. The own --retry of curl is not
# used: together with -C - it starts from the old place and spoils the file. curl gets the bare name of the .part and its folder as the
# working folder: so nothing depends on how the curl.exe of this Windows reads the letters of the path of the project. Only the curl.exe
# of Windows itself: another one from the PATH may be anything. -q (it has to be the first) - the settings file of the player is not
# read; a redirect may lead to https only.
# With Urls the next address is asked after a refusal, or after the tries that bring nothing new (with Fallback = 'missing' - only after
# "there is none"); a part of a pinned file goes on from there. Without a pinned size the end is the code 0 of curl, and a part is gone
# on with only from the same address in the same run: anywhere else it may be of another file.
# A proxy of Windows that gives no connection (no byte, no code of the site or of the proxy itself) is left out for the rest of the tries
# of this address; that one try is not counted. A code is an answer: the way is there, and it stays.
# $way.At - the number of the address to begin with, then the one that gave the last of the file.
function Receive-Part($pin, [string]$part, [string]$handWhere, $way) {
  $urls = @(if ($pin.Urls) { $pin.Urls } else { $DriveUrl -f $pin.DriveId })
  $urlNo = [int]$way.At
  $onlyMissing = $pin.Fallback -eq 'missing'
  $proxyNo = -1
  $proxyArg = ''
  $proxyWords = ''
  $sizeKnown = $pin.ContainsKey('Size')
  $size = [long]$pin.Size
  $ofSize = if ($sizeKnown) { " of $(Get-Mb $size) MB" } else { '' }
  $curlExe = Join-Path $SystemDir 'curl.exe'
  if (-not [IO.File]::Exists($curlExe)) { throw "this Windows has no curl.exe ($curlExe). $(if ($pin.Urls) { 'Update Windows' } else { "Download the file in a browser from $($DrivePage -f $pin.DriveId), save it as $handWhere" }) and run this step again." }
  $troubles = @()
  $idleTries = 0
  $restarts = 0
  $reason = ''
  $refusal = ''
  $isMissing = $false
  if ((-not $sizeKnown) -and [IO.File]::Exists($part)) {
    Log "  $($pin.Name).part was left by an earlier run and may be of another file - deleted."
    [IO.File]::Delete($part)
  }
  if ((Get-Length $part) -gt $size) {
    Log "  $($pin.Name).part is longer than the whole file - deleted."
    [IO.File]::Delete($part)
  } elseif (((Get-Length $part) -gt 0) -and (-not (Test-ArchiveHead $part))) {
    Log "  $($pin.Name).part is not the beginning of an archive - deleted."
    [IO.File]::Delete($part)
  }
  $farthest = Get-Length $part
  while ($true) {
    $have = Get-Length $part
    if ($sizeKnown -and ($have -eq $size)) { return }
    if (($idleTries -ge $MaxIdleTries) -or ($restarts -ge $MaxIdleTries)) {
      if ($pin.Urls) { $troubles += "$(([Uri]$urls[$urlNo]).Host) - $(if ($refusal) { $refusal } else { $reason })" }
      if (($urlNo + 1 -lt $urls.Count) -and ($isMissing -or (-not $onlyMissing))) {
        $urlNo++
        $way.At = $urlNo
        Log "  another address: $($urls[$urlNo])"
        if (-not $sizeKnown) { [IO.File]::Delete($part) }
        $farthest = Get-Length $part
        $idleTries = 0
        $restarts = 0
        continue
      }
      $goesOn = if (-not $sizeKnown) { 'it starts from the beginning' } elseif ($have -gt 0) { "it goes on from $(Get-Mb $have) MB of $(Get-Mb $size) MB, the part is kept" } else { 'nothing is downloaded yet' }
      if ($pin.Urls) { throw "cannot download $($pin.Name): $($troubles -join '; '). Check the internet connection$proxyWords and run this step again ($goesOn)." }
      if ($refusal) { throw "Google Drive did not give the file $($pin.Name): $refusal. Most likely its limit of downloads a day is used up. Run this step again later ($goesOn), or download the file in a browser from $($DrivePage -f $pin.DriveId), save it as $handWhere and run this step again." }
      throw "cannot download $($pin.Name): $reason. Check the internet connection and run this step again ($goesOn)."
    }
    if (($idleTries -gt 0) -or ($restarts -gt 0)) { Start-Sleep -Seconds $RetryPauseSec }
    if ($have -gt 0) { Log "  goes on from $(Get-Mb $have) MB$ofSize" }
    if ($pin.Urls -and ($proxyNo -ne $urlNo)) {
      $proxyNo = $urlNo
      $proxy = Get-ProxyOf $urls[$urlNo] { [Net.WebRequest]::GetSystemWebProxy() }
      $proxyArg = if ($proxy) { " --proxy `"$proxy`"" } else { '' }
      if ($proxy) {
        Log "  through the proxy of Windows: $proxy"
        $proxyWords = " and the proxy set in Windows ($proxy)"
      }
    }
    # http_connect - the code of the proxy itself when it is asked for a way to an https address.
    $connectOut = if ($proxyArg) { ' connect=%{http_connect}' } else { '' }
    $run = Invoke-Exe $curlExe "-q -L -g --fail -sS$proxyArg --proto-redir =https -C - --connect-timeout $ConnectSec --speed-limit 1024 --speed-time $StallSec -w `"%{http_code} %{content_type}$connectOut`" -o `"$([IO.Path]::GetFileName($part))`" `"$($urls[$urlNo])`"" (Split-Path -Parent $part)
    $now = Get-Length $part
    $httpCode = ''
    $bodyType = ''
    $connectCode = ''
    $curlSaid = "$($run.Out)".Trim()
    if ($proxyArg -and ($curlSaid -match '^(.*?)\s*connect=(\d*)$')) { $curlSaid = $Matches[1]; $connectCode = $Matches[2] }
    if ($curlSaid -match '^(\d{3})(?:\s+(.*))?$') { $httpCode = $Matches[1]; $bodyType = "$($Matches[2])".Trim() }
    $reason = (Get-OneLine "$($run.Err)").TrimEnd('.')
    if (-not $reason) { $reason = "curl ended with code $($run.Code), $now bytes$(if ($sizeKnown) { " of $size" }) are here" }
    # A page instead of the file. Written from the beginning - the first bytes tell; written after a good piece (or refused by curl as
    # "not the rest", code 33) - the type or the first bytes of what came do. Only what this try has written is thrown away.
    $refusal = ''
    $isPage = $false
    if (($have -eq 0) -and ($now -gt 0)) {
      if (-not (Test-ArchiveHead $part)) { $isPage = $true; [IO.File]::Delete($part) }
    } elseif (($have -gt 0) -and ($httpCode -notmatch '^[45]')) {
      # (An answer with an error code has a page too, but --fail does not write it: the code itself tells what it is.)
      $isPage = $bodyType -match '^text/'
      # Code 33: nothing was written. The good piece is given up only when the server surely offers a file from the beginning.
      if (($run.Code -eq 33) -and ($bodyType -notmatch '^(binary/|application/(octet-stream|zip|rar|vnd\.rar|x-))')) { $isPage = $true }
      # 3C - '<'
      if ((-not $isPage) -and ($now -gt $have) -and ((Get-FileHex $part $have 64) -match '^((09|0A|0D|20|EF-BB-BF)-)*3C-(21-(44|64)-(4F|6F)-(43|63)|(48|68)-(54|74)-(4D|6D)-(4C|6C))')) { $isPage = $true }
      if ($isPage -and ($now -gt $have)) {
        $stream = New-Object IO.FileStream($part, [IO.FileMode]::Open, [IO.FileAccess]::Write)
        try { $stream.SetLength($have) } finally { $stream.Dispose() }
      }
    }
    if ($isPage) {
      $refusal = "it answered with a web page instead of the file$(if ($bodyType) { " ($bodyType)" })"
    } elseif ((@('401', '403', '404', '429') -contains $httpCode) -or ($pin.Urls -and ($httpCode -match '^(410|5\d\d)$'))) {
      $refusal = "it answered with the code $httpCode"
    }
    $isMissing = (-not $isPage) -and (@('404', '410') -contains $httpCode)
    if ($refusal) {
      Log "  $refusal"
      # Another address has the file: this one is not asked again.
      if (($urlNo + 1 -lt $urls.Count) -and ($isMissing -or (-not $onlyMissing))) { $idleTries = $MaxIdleTries } else { $idleTries++ }
      continue
    }
    if ((-not $sizeKnown) -and ($run.Code -eq 0) -and ($now -gt 0)) { return }
    if ($proxyArg -and ($now -eq $have) -and ("$httpCode$connectCode" -match '^0*$')) {
      Log "  no connection through the proxy of Windows ($reason) - the same address without it"
      $proxyArg = ''
      continue
    }
    if ($sizeKnown -and ($now -gt $size)) {
      $reason = "the server gives another file ($now bytes, $size expected)"
      $idleTries++
    } elseif ($now -gt $farthest) {
      $farthest = $now
      $idleTries = 0
    } else {
      $idleTries++
    }
    if ((-not $sizeKnown) -or ($now -ne $size)) { Log "  the download stopped at $(Get-Mb $now) MB: $reason" }
    # Longer than the whole, or 33 - this server cannot go on from the middle: the next try starts from the beginning. The count of the
    # growth starts anew too; how many times that may happen has its own limit, or a bad server would keep this going for ever.
    if (($sizeKnown -and ($now -gt $size)) -or (($run.Code -eq 33) -and [IO.File]::Exists($part))) {
      [IO.File]::Delete($part)
      $farthest = [long]0
      $restarts++
    }
  }
}

# Downloads the file of the pin into $target.part, checks the size and the sum, then gives the file its name. One more try when the sum
# is wrong - from the next address when there are several of them; the same when an archive without a pinned sum cannot be read through.
# $handWhere - where the player may put a file downloaded in a browser.
function Get-PinnedFile($pin, [string]$target, [string]$handWhere) {
  $part = $target + '.part'
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $target))
  Log "Downloading $($pin.Name)$(if ($pin.ContainsKey('Size')) { " ($(Get-Mb $pin.Size) MB)" })..."
  $way = @{ At = 0 }
  for ($round = 1; $round -le 2; $round++) {
    Receive-Part $pin $part $handWhere $way
    if (-not $pin.Sha) {
      $damage = Get-ZipDamage $part
      if (-not $damage) {
        Log "  $($pin.Name) is here: $(Get-Length $part) bytes, the archive is whole."
        [IO.File]::Move($part, $target)
        return
      }
      [IO.File]::Delete($part)
      $way.At = 0
      if ($round -eq 1) { Log "WARNING: the downloaded $($pin.Name) is spoiled ($damage) - deleted, downloading it once more from the beginning." }
      continue
    }
    Log "  checking the SHA-256 of $($pin.Name)..."
    $gotSha = Get-FileSha $part
    if ($gotSha -eq $pin.Sha) {
      [IO.File]::Move($part, $target)
      Log "  $($pin.Name) is here: $($pin.Size) bytes, SHA-256 as pinned."
      return
    }
    [IO.File]::Delete($part)
    if ($pin.Urls) { $way.At = ($way.At + 1) % @($pin.Urls).Count }
    if ($round -eq 1) { Log "WARNING: the downloaded $($pin.Name) is spoiled (SHA-256 $gotSha) - deleted, downloading it once more from the beginning." }
  }
  if (-not $pin.Sha) { throw "cannot download $($pin.Name): it came spoiled twice in a row ($damage) and was deleted. Check the internet connection and run this step again." }
  throw "the downloaded $($pin.Name) is not the pinned file twice in a row (SHA-256 $gotSha, expected $($pin.Sha)) - it was deleted. Run this step again later; the same again - tell the developers."
}

# A whole archive that is here already: the file of the player ($handPath, never deleted) or the one left by a stopped run ($target).
# '' - it has to be downloaded.
function Find-Archive($pin, [string]$handPath, [string]$handWhere, [string]$target) {
  if ([IO.File]::Exists($handPath)) {
    $handSize = Get-Length $handPath
    if ($handSize -ne $pin.Size) {
      Log "NOTE: $handWhere is another file ($handSize bytes, $($pin.Size) expected) - left alone, the right one is downloaded."
    } else {
      Log "$handWhere is here - checking its SHA-256..."
      if ((Get-FileSha $handPath) -eq $pin.Sha) { Log '  it is the right file, nothing is downloaded.'; return $handPath }
      Log "NOTE: $handWhere is another file or a spoiled one (its SHA-256 is wrong) - left alone, the right one is downloaded."
    }
  }
  if ([IO.File]::Exists($target)) {
    $isWhole = if ($pin.Sha) { ((Get-Length $target) -eq $pin.Size) -and ((Get-FileSha $target) -eq $pin.Sha) } else { -not (Get-ZipDamage $target) }
    if ($isWhole) { Log "$($pin.Name) is downloaded already."; return $target }
    [IO.File]::Delete($target)
  }
  return ''
}
# Bytes still to download.
function Get-DownloadLeft($pin, [string]$target) {
  $partLength = Get-Length ($target + '.part')
  if ($partLength -gt $pin.Size) { return [long]$pin.Size }
  return [long]$pin.Size - $partLength
}
# The downloaded archive is not needed any more: only our own names in backup\download.
function Remove-Download($pin) {
  foreach ($leftPath in @((Join-Path $DownloadDir $pin.Name), (Join-Path $DownloadDir "$($pin.Name).part"))) {
    try { if ([IO.File]::Exists($leftPath)) { [IO.File]::Delete($leftPath) } } catch { Log "NOTE: $leftPath could not be deleted: $(Get-OneLine $_.Exception.GetBaseException().Message)" }
  }
}

# ---------- unpacking ----------
# The folders where 7-Zip and WinRAR may be: Program Files and what their installers wrote to the registry (it is only read).
function Get-UnpackerDirs {
  foreach ($programs in @($env:ProgramW6432, $env:ProgramFiles, ${env:ProgramFiles(x86)})) {
    if ($programs) { Join-Path $programs '7-Zip'; Join-Path $programs 'WinRAR' }
  }
  foreach ($hive in 'HKLM:\SOFTWARE', 'HKLM:\SOFTWARE\WOW6432Node', 'HKCU:\SOFTWARE') {
    $zipKey = Get-ItemProperty -LiteralPath "$hive\7-Zip" -ErrorAction SilentlyContinue
    if ($zipKey) { "$($zipKey.Path64)"; "$($zipKey.Path)" }
    $rarKey = Get-ItemProperty -LiteralPath "$hive\WinRAR" -ErrorAction SilentlyContinue
    if ($rarKey) { foreach ($rarExe in "$($rarKey.exe64)", "$($rarKey.exe32)") { if ($rarExe) { Split-Path -Parent $rarExe } } }
  }
}
# The first 7z.exe or UnRAR.exe that is there; '' - none. UnRAR.exe reads only .rar.
function Find-Unpacker([string]$exeName) {
  foreach ($toolDir in @(Get-UnpackerDirs | Where-Object { $_ })) {
    $toolPath = [IO.Path]::Combine($toolDir, $exeName)
    if ([IO.File]::Exists($toolPath)) { return $toolPath }
  }
  return ''
}

# The archive (inside the project) into the empty folder $stagingDir. $onlyMask - only the files of this mask ('' - all), $leftOut -
# folders of the archive that are left out, written with '/'. tar.exe of Windows reads .rar and .zip; when it does not (an old Windows
# 10) - 7-Zip or WinRAR of this PC. Every program works inside $stagingDir and gets relative names only: the letters of the path of the
# project mean nothing to it.
function Expand-Download([string]$packPath, [string]$stagingDir, [string]$onlyMask, [string[]]$leftOut) {
  $upPath = '..\..\..\' + $packPath.Substring($Root.TrimEnd('\').Length + 1)
  $tarArgs = "-x -f `"$($upPath.Replace('\', '/'))`""
  if ($onlyMask) { $tarArgs += " --include `"$onlyMask`"" }
  $zipArgs = "x -y -bd `"$upPath`""
  if ($onlyMask) { $zipArgs += " -r `"$onlyMask`"" }
  $rarArgs = "x -y -idq `"$upPath`""
  if ($onlyMask) { $rarArgs = "x -y -idq `"-n$onlyMask`" `"$upPath`"" }
  foreach ($outDir in @($leftOut | Where-Object { $_ })) {
    $tarArgs += " --exclude `"$outDir`""
    $zipArgs += " `"-x!$($outDir.Replace('/', '\'))`""
  }
  $isRar = (Get-FileHex $packPath 0 4) -eq '52-61-72-21'
  $troubles = @()
  foreach ($toolName in 'tar.exe', '7z.exe', 'UnRAR.exe') {
    if ($toolName -eq 'tar.exe') { $toolPath = Join-Path $SystemDir 'tar.exe'; $toolArgs = $tarArgs }
    elseif ($toolName -eq '7z.exe') { $toolPath = Find-Unpacker $toolName; $toolArgs = $zipArgs }
    elseif ($isRar) { $toolPath = Find-Unpacker $toolName; $toolArgs = $rarArgs }
    else { continue }
    if (-not $toolPath) { continue }
    Remove-Staging $stagingDir
    [void][IO.Directory]::CreateDirectory($stagingDir)
    $run = Invoke-Exe $toolPath $toolArgs $stagingDir $UnpackIdleSec $stagingDir
    if ($run.Code -eq 0) { Log "Unpacked with $toolPath."; return }
    $words = Get-OneLine "$($run.Text)"
    if ($words.Length -gt 400) { $words = $words.Substring(0, 400) + '...' }
    if ($null -ne $run.Code) { $words = "code $($run.Code), $words" }
    Log "NOTE: $toolName did not unpack the archive: $words"
    $troubles += "$toolName - $words"
  }
  Clear-Staging $stagingDir
  throw "cannot unpack $([IO.Path]::GetFileName($packPath)): $($troubles -join '; '). Check the free space of the disk; on an old Windows 10 install 7-Zip (https://www.7-zip.org). Then run this step again - nothing is downloaded twice."
}
