# Harness of sections 1 and 2 of step 01 (setup\01_setup.ps1 - JDK 27 and Apache Ant) and of the part of setup\36_download_lib.ps1 they use:
# the pins with addresses of their own (Urls). Real runs on copies in small temporary projects, never on this project.
#  - No internet: in every copy the four addresses are replaced with a small file server of this harness on 127.0.0.1 (the one of
#    ClientGeodataStepTest.ps1, taken out of it by its text); the archives are small fakes, the size and the sum of the fake Ant are
#    written into the copy; the harness checks that no other address is left in it.
#  - The copy of step 01 is cut after section 2: no core, no build. The end lines are the real ones of the step. Git is a fake git.cmd,
#    java and ant in the archives are fake .cmd files that say their folder.
#  - Runs as 01_setup.bat does it: powershell -NoProfile -ExecutionPolicy Bypass -File <copy>, the log is what the step prints; four at a
#    time and not more. A case may do something in the middle of a run (Events).
#  - A rule is proven by a "mutant": a copy with that rule taken back. The mutant names the check that must fail on it; a copy that does
#    not parse or a run that did not end in time does not count.
# -TempRoot: a new or empty folder (default - a fresh one under the TEMP folder; no spaces, English letters only: step 01 wants it so);
# everything this run made there is removed.
# Result: the last line TOOLS DOWNLOAD STEP TEST ALL OK (N) (exit 0) or TOOLS DOWNLOAD STEP TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\ToolsDownloadStepTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$SetupSrc = Join-Path $ProjectRoot 'setup'
$PsExe = Join-Path $PSHOME 'powershell.exe'
$Ascii = New-Object Text.ASCIIEncoding
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
if (-not $TempRoot) { $TempRoot = Join-Path ([IO.Path]::GetTempPath()) ('tools_get_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)) }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) {
  "REFUSED: -TempRoot $TempRoot is a file or a folder that is not empty. Nothing was done."
  exit 1
}
if (($TempRoot + '\').StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
  "REFUSED: -TempRoot $TempRoot is inside this project. Nothing was done."
  exit 1
}
if ($TempRoot -match '\s|[^\x00-\x7F]') {
  "REFUSED: -TempRoot $TempRoot has a space or a letter that is not English - step 01 does not work in such a folder. Nothing was done."
  exit 1
}
[void][IO.Directory]::CreateDirectory($TempRoot)
Add-Type -AssemblyName System.IO.Compression

function Check {
  param([string]$title, [bool]$ok)
  $script:Checks++
  if ($ok) { "  ok    $title" } else { $script:Failed++; "  FAIL  $title" }
}

# ---------------------------------------------------------------- the pinned facts (a copy of the contract, not read from the step)
$AntName = 'apache-ant-1.10.18-bin.zip'
$AntSize = '10413759'
$AntSum = 'd3d2009bc815e8fe4808e3af2f2aa7019cd666a26d112a3d9ea5a45345edf236'
# The four addresses in the order they stand; the letter - what stands for it at the server of the harness.
$Addresses = @(
  @{ Letter = 'g'; Url = 'https://api.adoptium.net/v3/binary/latest/27/ga/windows/x64/jdk/hotspot/normal/eclipse' },
  @{ Letter = 'e'; Url = 'https://api.adoptium.net/v3/binary/latest/27/ea/windows/x64/jdk/hotspot/normal/eclipse' },
  @{ Letter = 'a'; Url = 'https://dlcdn.apache.org/ant/binaries/apache-ant-1.10.18-bin.zip' },
  @{ Letter = 'b'; Url = 'https://archive.apache.org/dist/ant/binaries/apache-ant-1.10.18-bin.zip' }
)
$SourceFiles = @{ lib = '36_download_lib.ps1'; '01' = '01_setup.ps1' }

function Get-Sha([byte[]]$data) {
  $hasher = [Security.Cryptography.SHA256]::Create()
  try { return ([BitConverter]::ToString($hasher.ComputeHash($data)) -replace '-', '').ToLowerInvariant() } finally { $hasher.Dispose() }
}
# The length by the open file: the folder shows the old one while somebody writes. No file - 0.
function Get-LiveLength([string]$path) {
  if (-not [IO.File]::Exists($path)) { return [long]0 }
  try { $stream = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete)) } catch { return [long]0 }
  try { return $stream.Length } finally { $stream.Dispose() }
}
function Set-FileBytes([string]$path, [byte[]]$data) { [void][IO.Directory]::CreateDirectory((Split-Path -Parent $path)); [IO.File]::WriteAllBytes($path, $data) }
function Set-FileText([string]$path, [string]$text) { Set-FileBytes $path ($Ascii.GetBytes($text)) }
$Random = New-Object Random 27
function New-Noise([int]$size) { $noise = New-Object byte[] $size; $Random.NextBytes($noise); return ,$noise }
# Exactly one place of the text replaced; otherwise the harness is out of date.
function Edit-Text([string]$text, [string]$old, [string]$new) {
  $count = ([regex]::Matches($text, [regex]::Escape($old))).Count
  if ($count -ne 1) { throw "the harness looks for one place in the file and found ${count}: $old" }
  return $text.Replace($old, $new)
}
# A zip: name -> bytes.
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
# A program as its archive has it: one folder; the noise makes the archive long enough to be cut anywhere.
function New-Program([string]$folderName, [string]$command) {
  $entries = [ordered]@{}
  $entries["$folderName/lib/big.bin"] = New-Noise 120000
  $entries["$folderName/bin/$command.cmd"] = $Ascii.GetBytes("@echo fake $command of $folderName`r`n")
  return (New-Pack $entries)
}

# ---------------------------------------------------------------- the words of the checks
function Note($c, [string]$title, [bool]$ok) { $c.Found.Add([pscustomobject]@{ Title = "$($c.Key): $title"; Ok = $ok }) }
function Get-Asked($r, [string]$letter) { return ($r.Asked[$letter] -join ',') }
function Test-Tool($c, [string]$folderName) { return [IO.Directory]::Exists("$($c.Dir)\tools\$folderName") }
function Get-Left($c) { return @(Get-ChildItem -LiteralPath $c.Downloads -Force -ErrorAction SilentlyContinue | ForEach-Object { $_.Name }) }
# The whole way: both programs in their places, used, nothing left behind.
function Note-Good($c, $r, [string]$jdkName = 'jdk-27+35', [string]$antFolder = 'apache-ant-1.10.18') {
  Note $c "$($r.Tag)code 0, SETUP 01 FINISHED (code $($r.Code), '$($r.End)')" (($r.Code -eq 0) -and ($r.End -ceq 'SETUP 01 FINISHED'))
  Note $c "$($r.Tag)java of $jdkName and ant of $antFolder are the ones the step works with" (($r.Lines -ccontains "fake java of $jdkName") -and ($r.Lines -ccontains "fake ant of $antFolder"))
  $there = @(Get-ChildItem -LiteralPath "$($c.Dir)\tools" -Force | ForEach-Object { $_.Name })
  Note $c "$($r.Tag)nothing else is in tools ($($there -join ', '))" (@($there | Where-Object { ($_ -notlike 'jdk-27*') -and ($_ -notlike 'apache-ant-*') }).Count -eq 0)
  $left = Get-Left $c
  Note $c "$($r.Tag)nothing is left in backup\download ($($left -join ', '))" ($left.Count -eq 0)
  Note $c "$($r.Tag)the settings of the step are its own again, nothing of the library is left in it" ($r.Lines -ccontains 'after: Continue, library False')
}
# The bad end: the reason, and it stands on one line.
function Note-Bad($c, $r, [string]$like) {
  Note $c "$($r.Tag)code 1, FAILED with the reason on one line (code $($r.Code), '$($r.End)')" (($r.Code -eq 1) -and ($r.End -clike "SETUP 01 FAILED: $like"))
  Note $c "$($r.Tag)no word of Google Drive" (-not $r.Log.Contains('Google'))
}
# Stops the step where a copy of it was told to wait: the place is reached when here.txt is there.
$StopHere = "if ([IO.File]::Exists((Join-Path `$Root 'sleep.txt'))) { [IO.File]::WriteAllText((Join-Path `$Root 'here.txt'), 'x'); Start-Sleep -Seconds 60 }"
$KillHere = @(, @{ When = { param($c, $job) [IO.File]::Exists("$($c.Dir)\here.txt") }; Do = { param($c, $job) Stop-Tree $job.Proc } })
$PrepStop = { param($c) Set-FileText "$($c.Dir)\sleep.txt" 'x' }
$GoOn = { param($c) [IO.File]::Delete("$($c.Dir)\sleep.txt") }
$Killed = { param($c, $r) Note $c "the killed step wrote no end line ('$($r.End)')" (($r.Code -ne 0) -and (-not $r.End)) }
# Kills the step alone and looks whether the program it started ends with it; one that stays is stopped here.
function Stop-StepAlone($c, $job) {
  $kids = @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($job.Proc.Id)" | Where-Object { $_.Name -ne 'conhost.exe' })
  $job.Proc.Kill()
  $clock = [Diagnostics.Stopwatch]::StartNew()
  do {
    Start-Sleep -Milliseconds 100
    $alive = @($kids | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue })
  } while (($alive.Count -gt 0) -and ($clock.Elapsed.TotalSeconds -lt 3))
  Note $c "the step is killed: its curl ends together with it ($(@($kids | ForEach-Object { $_.Name }) -join ', '); left $($alive.Count))" (($kids.Count -ge 1) -and ($alive.Count -eq 0))
  foreach ($one in $alive) { try { $one.Kill() } catch { } }
}
$HaveJdk = { param($c) Set-FileText "$($c.Dir)\tools\jdk-27-old\bin\java.cmd" "@echo fake java of jdk-27-old`r`n" }
$HaveAnt = { param($c) Set-FileText "$($c.Dir)\tools\apache-ant-1.10.15\bin\ant.cmd" "@echo fake ant of apache-ant-1.10.15`r`n" }
$FreeText = 'function Get-FreeBytes { return (New-Object IO.DriveInfo([IO.Path]::GetPathRoot($Root))).AvailableFreeSpace }'
$SystemProxy = '{ [Net.WebRequest]::GetSystemWebProxy() }'
# The text that puts a proxy of Windows into the copy, with a name and a password in it.
function Get-ProxyText([string]$place) { return "{ `$fake = New-Object Net.WebProxy('http://user:secret@$place'); `$fake | Add-Member -MemberType ScriptMethod -Name IsBypassed -Value { `$false } -Force; `$fake | Add-Member -MemberType ScriptMethod -Name GetProxy -Value { `$this.Address } -Force; `$fake }" }
# Nobody listens there.
$DeadProxy = Get-ProxyText '127.0.0.1:1'
function Get-Via($c, [string]$letter) { return @($Files.Asked("via-$($c.Id)$letter")).Count }
$NoLib = { param($c) [IO.File]::Delete("$($c.Dir)\setup\36_download_lib.ps1") }

# Key, Net (letter of an address = what the server does, '' - gives the file), Files (letter = another archive), Edits (file, old, new of the
# copy), Prep before a run, Events (When, Do) in turn during the run, Look after it; More - the next runs in the same project, each with
# its own Net, Prep, Events, Look.
$Cases = @(
  @{ Key = 'both'
    Look = { param($c, $r)
      Note-Good $c $r
      Note $c 'each archive is asked once, from the first byte, at the first address' (((Get-Asked $r 'g') -eq '0') -and ((Get-Asked $r 'a') -eq '0') -and (-not (Get-Asked $r 'e')) -and (-not (Get-Asked $r 'b')))
      Note $c 'the files are the ones of the archives' (([IO.FileInfo]"$($c.Dir)\tools\jdk-27+35\lib\big.bin").Length -eq 120000)
      $heads = @($r.Lines | Where-Object { $_ -like '===== *' } | ForEach-Object { ($_ -split ' =====')[0] })
      Note $c "the headers of the launcher, in order ($($heads -join ' | '))" (($heads -join '|') -ceq '===== Checks|===== JDK 27|===== Apache Ant')
      # Of each program on its own: "Unpacked with ..." is said of both.
      $antAt = [array]::IndexOf($r.Lines, @($r.Lines | Where-Object { $_ -like "===== Apache Ant*" })[0])
      $twice = @(foreach ($part in @($r.Lines[0..($antAt - 1)]), @($r.Lines[$antAt..($r.Lines.Count - 1)])) { $part | Group-Object -CaseSensitive | Where-Object { $_.Count -gt 1 } | ForEach-Object { $_.Name } })
      Note $c "no line of the log is there twice ($($twice -join ' | '))" (($r.Lines -contains "Downloading $AntName (0 MB)...") -and ($twice.Count -eq 0))
      Note $c 'the step writes no log of its own' (@(Get-ChildItem -LiteralPath "$($c.Dir)\setup" -Recurse -File | Where-Object { $_.Extension -ne '.ps1' }).Count -eq 0)
    }
    More = @(
      @{ Look = { param($c, $r) Note-Good $c $r; Note $c 'run 2: nothing is asked' ($r.AskedAll -eq 0) } }) },
  @{ Key = 'pieces'; Net = @{ g = 'pieces'; a = 'pieces' }
    Look = { param($c, $r)
      Note-Good $c $r
      foreach ($letter in 'g', 'a') {
        $from = @($r.Asked[$letter])
        Note $c "'$letter' is broken off again and again: goes on from the same place ($($from -join ', '))" (($from.Count -ge 4) -and (($from -join ',') -ceq (@($from | Sort-Object -Unique) -join ',')))
      }
    } },
  @{ Key = 'hang'; Net = @{ g = 'slow'; a = 'slow' }
    Look = { param($c, $r)
      Note-Good $c $r
      foreach ($letter in 'g', 'a') { Note $c "'$letter' stands still in the middle: dropped and gone on with ($(Get-Asked $r $letter))" ((@($r.Asked[$letter]).Count -eq 2) -and (@($r.Asked[$letter])[1] -gt 1000)) }
    } },
  @{ Key = 'ant_404'; Net = @{ a = 'code404' }; Prep = $HaveJdk
    Look = { param($c, $r)
      Note-Good $c $r 'jdk-27-old'
      Note $c "the first address refuses: asked once, then the second one ($(Get-Asked $r 'a'); $(Get-Asked $r 'b'))" (((Get-Asked $r 'a') -eq '0') -and ((Get-Asked $r 'b') -eq '0'))
      Note $c 'a JDK that is there is not downloaded' ((-not (Get-Asked $r 'g')) -and (-not (Get-Asked $r 'e')))
    } },
  @{ Key = 'ant_503'; Net = @{ a = 'code503' }; Prep = $HaveJdk
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "a server that is out of order is asked once ($(Get-Asked $r 'a'))" ((Get-Asked $r 'a') -eq '0') } },
  @{ Key = 'ant_page'; Net = @{ a = 'page' }; Prep = $HaveJdk
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "a page instead of the file: asked once ($(Get-Asked $r 'a'))" ((Get-Asked $r 'a') -eq '0') } },
  @{ Key = 'ant_part'; Net = @{ a = 'piece_page' }; Prep = $HaveJdk
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "a piece of the first address is gone on with at the second one ($(Get-Asked $r 'b'))" ((@($r.Asked['b']).Count -eq 1) -and (@($r.Asked['b'])[0] -gt 1000)) } },
  @{ Key = 'ant_dead'; Net = @{ a = 'piece_page'; b = 'drop' }; Prep = $HaveJdk
    Look = { param($c, $r)
      Note-Bad $c $r "cannot download ${AntName}: 127.0.0.1 - *; 127.0.0.1 - *. Check the internet connection and run this step again (it goes on from * the part is kept)."
      Note $c "the last address is tried three times ($(Get-Asked $r 'b'))" (@($r.Asked['b']).Count -eq 3)
      Note $c 'no folder of Ant in tools' (@(Get-ChildItem -LiteralPath "$($c.Dir)\tools" -Filter 'apache-ant*').Count -eq 0)
      $c.Kept = Get-LiveLength "$($c.Downloads)\$AntName.part"
      Note $c "the piece is kept ($($c.Kept))" ($c.Kept -gt 1000)
    }
    More = @(
      @{ Net = @{}; Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "run 2: goes on from the piece ($(Get-Asked $r 'a'))" ((Get-Asked $r 'a') -eq "$($c.Kept)") } }) },
  @{ Key = 'ant_refused'; Net = @{ a = 'code404'; b = 'code410' }; Prep = $HaveJdk
    Look = { param($c, $r) Note-Bad $c $r "cannot download ${AntName}: 127.0.0.1 - it answered with the code 404; 127.0.0.1 - it answered with the code 410. Check the internet connection and run this step again (nothing is downloaded yet)." } },
  @{ Key = 'ant_bad_first'; Net = @{ a = 'bad' }; Prep = $HaveJdk
    Look = { param($c, $r)
      Note-Good $c $r 'jdk-27-old'
      Note $c "a wrong sum: the second try is made at the other address ($(Get-Asked $r 'a'); $(Get-Asked $r 'b'))" (((Get-Asked $r 'a') -eq '0') -and ((Get-Asked $r 'b') -eq '0') -and $r.Log.Contains('is spoiled (SHA-256 '))
    } },
  @{ Key = 'ant_bad_second'; Net = @{ a = 'code404'; b = 'badonce' }; Prep = $HaveJdk
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "a wrong sum of the last address: from the first one again ($(Get-Asked $r 'a'); $(Get-Asked $r 'b'))" (((Get-Asked $r 'a') -eq '0,0') -and ((Get-Asked $r 'b') -eq '0,0')) } },
  @{ Key = 'ant_bad'; Net = @{ a = 'bad'; b = 'bad' }; Prep = $HaveJdk
    Look = { param($c, $r)
      Note-Bad $c $r "the downloaded $AntName is not the pinned file twice in a row *"
      Note $c "a wrong sum twice: each address once, not kept, no folder of Ant ($(Get-Asked $r 'a'); $(Get-Asked $r 'b'))" (((Get-Asked $r 'a') -eq '0') -and ((Get-Asked $r 'b') -eq '0') -and ((Get-Left $c).Count -eq 0) -and (-not (Test-Tool $c 'apache-ant-1.10.18')))
    } },
  @{ Key = 'jdk_cut_once'; Net = @{ g = 'cutonce' }; Prep = $HaveAnt
    Look = { param($c, $r)
      Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15'
      Note $c "half of the archive sent as the whole of it: one more time from the beginning ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0') -and $r.Log.Contains('WARNING: the downloaded jdk27.zip is spoiled ('))
    } },
  @{ Key = 'jdk_cut'; Net = @{ g = 'cut' }; Prep = $HaveAnt
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot download jdk27.zip: it came spoiled twice in a row (*) and was deleted. Check the internet connection and run this step again.'
      Note $c "twice, not kept, no folder of the JDK ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0') -and ((Get-Left $c).Count -eq 0) -and (-not (Test-Tool $c 'jdk-27+35')))
    } },
  @{ Key = 'jdk_byte'; Net = @{ g = 'bad' }; Prep = $HaveAnt
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot unpack jdk27.zip: *Then run this step again.'
      Note $c 'one byte for another is found by the unpacking: the archive is not kept, no folder of the JDK' (((Get-Left $c).Count -eq 0) -and (-not (Test-Tool $c 'jdk-27+35')))
    }
    More = @(
      @{ Net = @{}; Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15'; Note $c "run 2: downloaded anew ($(Get-Asked $r 'g'))" ((Get-Asked $r 'g') -eq '0') } }) },
  @{ Key = 'jdk_strange'; Files = @{ g = 'jdk28' }; Prep = $HaveAnt
    Look = { param($c, $r)
      Note-Bad $c $r 'jdk27.zip has no folder jdk-27* (in it: jdk-28+1). *'
      Note $c 'an archive of something else is not kept' (@(Get-Left $c | Where-Object { $_ -like '*.zip*' }).Count -eq 0)
    } },
  @{ Key = 'jdk_ea'; Net = @{ g = 'code404' }; Prep = $HaveAnt
    Look = { param($c, $r) Note-Good $c $r 'jdk-27+36-ea' 'apache-ant-1.10.15'; Note $c "no release: the early access build ($(Get-Asked $r 'g'); $(Get-Asked $r 'e'))" (((Get-Asked $r 'g') -eq '0') -and ((Get-Asked $r 'e') -eq '0')) } },
  @{ Key = 'jdk_busy'; Net = @{ g = 'code503' }; Prep = $HaveAnt
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot download jdk27.zip: 127.0.0.1 - it answered with the code 503. Check the internet connection and run this step again (it starts from the beginning).'
      Note $c "the release is busy: tried three times, the early access build is not asked ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0,0') -and (-not (Get-Asked $r 'e')) -and (-not (Test-Tool $c 'jdk-27+36-ea')))
    }
    More = @(@{ Net = @{}; Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15' } }) },
  @{ Key = 'jdk_busy_once'; Net = @{ g = 'busyonce' }; Prep = $HaveAnt
    Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15'; Note $c "the release is busy for a moment: asked again ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0') -and (-not (Get-Asked $r 'e'))) } },
  @{ Key = 'jdk_page'; Net = @{ g = 'piece_page' }; Prep = $HaveAnt
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot download jdk27.zip: 127.0.0.1 - it answered with a web page instead of the file *'
      Note $c "a page after a piece of the release: the early access build is not asked ($(Get-Asked $r 'g'))" ((@($r.Asked['g']).Count -eq 4) -and (-not (Get-Asked $r 'e')))
    } },
  @{ Key = 'jdk_gone'; Net = @{ g = 'code410' }; Prep = $HaveAnt
    Look = { param($c, $r) Note-Good $c $r 'jdk-27+36-ea' 'apache-ant-1.10.15'; Note $c "the release is gone (410): the early access build at once ($(Get-Asked $r 'g'))" ((Get-Asked $r 'g') -eq '0') } },
  @{ Key = 'jdk_part_ea'; Net = @{ g = 'piece404' }; Prep = $HaveAnt
    Look = { param($c, $r) Note-Good $c $r 'jdk-27+36-ea' 'apache-ant-1.10.15'; Note $c "a piece of one build is not gone on with by another ($(Get-Asked $r 'e'))" ((Get-Asked $r 'e') -eq '0') } },
  @{ Key = 'jdk_dead'; Net = @{ g = 'drop' }
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot download jdk27.zip: 127.0.0.1 - *. Check the internet connection and run this step again (it starts from the beginning).'
      Note $c "no answer: tried three times, neither the early access build nor Ant is asked, tools is empty ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0,0') -and ($r.AskedAll -eq 3) -and (@(Get-ChildItem -LiteralPath "$($c.Dir)\tools" -Force).Count -eq 0))
    }
    More = @(@{ Net = @{}; Look = { param($c, $r) Note-Good $c $r } }) },
  @{ Key = 'jdk_none'; Net = @{ g = 'code404'; e = 'code404' }; Prep = $HaveAnt
    Look = { param($c, $r) Note-Bad $c $r 'cannot download jdk27.zip: 127.0.0.1 - it answered with the code 404; 127.0.0.1 - it answered with the code 404. *' } },
  # The place on the disk: 500 MB stay free, the numbers of the JDK are of the pin.
  @{ Key = 'no_space_jdk'; Edits = @(, @('lib', $FreeText, 'function Get-FreeBytes { return [long](230000000 + 350000000 + $ReserveBytes - 1) }'))
    Look = { param($c, $r) Note-Bad $c $r 'not enough space on the disk *Nothing was downloaded.'; Note $c 'one byte less than needed: nothing is asked' ($r.AskedAll -eq 0) } },
  @{ Key = 'no_space_ant'; Prep = $HaveJdk; Edits = @(, @('lib', $FreeText, 'function Get-FreeBytes { return [long]($pin.Size + 60000000 + $ReserveBytes - 1) }'))
    Look = { param($c, $r) Note-Bad $c $r 'not enough space on the disk *Nothing was downloaded.'; Note $c 'one byte less than needed: nothing is asked' ($r.AskedAll -eq 0) } },
  @{ Key = 'space_ready'; Edits = @(, @('lib', $FreeText, 'function Get-FreeBytes { return [long]$(if ($pin.Sha) { 9000000000 } else { 350000000 + $ReserveBytes }) }'))
    Prep = { param($c) Set-FileBytes "$($c.Downloads)\jdk27.zip" ([byte[]]$Packs['jdk']) }
    Look = { param($c, $r) Note-Good $c $r; Note $c 'an archive that is here is not counted once more, nor asked' (-not (Get-Asked $r 'g')) } },
  @{ Key = 'space_part'; Prep = { param($c) & $HaveJdk $c; $piece = New-Object byte[] 50000; [Array]::Copy($c.Ant, $piece, $piece.Length); Set-FileBytes "$($c.Downloads)\$AntName.part" $piece }
    Edits = @(, @('lib', $FreeText, 'function Get-FreeBytes { return [long]($pin.Size + 60000000 + $ReserveBytes - 50000) }'))
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "a piece that is here is not counted once more ($(Get-Asked $r 'a'))" ((Get-Asked $r 'a') -eq '50000') } },
  # The proxy of Windows is put in by the copy; the server of the harness is the proxy too and knows the requests that come so.
  @{ Key = 'proxy'; Edits = @(, @('lib', $SystemProxy, (Get-ProxyText '127.0.0.1:PORT')))
    Look = { param($c, $r)
      Note-Good $c $r
      Note $c 'both archives are asked through the proxy of Windows' ((@($Files.Asked("via-$($c.Id)g")).Count -eq 1) -and (@($Files.Asked("via-$($c.Id)a")).Count -eq 1))
      Note $c 'the name and the password of the proxy are neither in the log nor sent' ($r.Log.Contains('through the proxy of Windows: http://127.0.0.1:') -and (-not $r.Log.Contains('secret')) -and (@($Files.Asked("auth-$($c.Id)g")).Count -eq 0))
    } },
  @{ Key = 'proxy_dead'; Edits = @(, @('lib', $SystemProxy, $DeadProxy))
    Look = { param($c, $r)
      Note-Good $c $r
      Note $c "a proxy that gives no connection: the same address without it ($(Get-Asked $r 'g'); $(Get-Asked $r 'a'))" (((Get-Asked $r 'g') -eq '0') -and ((Get-Asked $r 'a') -eq '0') -and (-not (Get-Asked $r 'b')) -and ([regex]::Matches($r.Log, 'no connection through the proxy of Windows \(curl: \(7\)')).Count -eq 2)
    } },
  @{ Key = 'proxy_dead_all'; Prep = $HaveAnt; Net = @{ g = 'drop' }; Edits = @(, @('lib', $SystemProxy, $DeadProxy))
    Look = { param($c, $r)
      Note-Bad $c $r 'cannot download jdk27.zip: 127.0.0.1 - *. Check the internet connection and the proxy set in Windows (http://127.0.0.1:1) and run this step again (it starts from the beginning).'
      Note $c "neither way: once through the proxy, three times without it ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0,0') -and ([regex]::Matches($r.Log, 'no connection through the proxy')).Count -eq 1 -and (-not $r.Log.Contains('secret')))
    } },
  @{ Key = 'proxy_part'; Prep = { param($c) & $HaveJdk $c; $piece = New-Object byte[] 50000; [Array]::Copy($c.Ant, $piece, $piece.Length); Set-FileBytes "$($c.Downloads)\$AntName.part" $piece }; Edits = @(, @('lib', $SystemProxy, $DeadProxy))
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "a piece that is here is gone on with without the proxy ($(Get-Asked $r 'a'))" ((Get-Asked $r 'a') -eq '50000') } },
  @{ Key = 'proxy_code'; Prep = $HaveAnt; Net = @{ g = 'code407' }; Edits = @(, @('lib', $SystemProxy, (Get-ProxyText '127.0.0.1:PORT')))
    Look = { param($c, $r)
      Note $c "code 1, the reason is named (code $($r.Code), '$($r.End)')" (($r.Code -eq 1) -and ($r.End -like 'SETUP 01 FAILED: cannot download jdk27.zip: 127.0.0.1 - *407*. Check the internet connection and the proxy set in Windows (http://127.0.0.1:*'))
      Note $c "a code is an answer: every try goes through the proxy ($(Get-Via $c 'g') of $(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0,0,0') -and ((Get-Via $c 'g') -eq 3))
    } },
  @{ Key = 'proxy_503'; Prep = $HaveAnt; Net = @{ g = 'code503' }; Edits = @(, @('lib', $SystemProxy, (Get-ProxyText '127.0.0.1:PORT')))
    Look = { param($c, $r) Note $c "503: every try goes through the proxy too ($(Get-Via $c 'g') of $(Get-Asked $r 'g'))" (($r.Code -eq 1) -and ((Get-Asked $r 'g') -eq '0,0,0') -and ((Get-Via $c 'g') -eq 3)) } },
  # The addresses are https here, as the real ones: curl asks the proxy for a way (CONNECT), the proxy refuses with a code of its own.
  @{ Key = 'proxy_tunnel'; Prep = { param($c) & $HaveAnt $c; $tunnel = "127.0.0.1:$($Files.Port)"; $Files.Modes[$tunnel] = 'code407'; $Files.Forget($tunnel) }
    Edits = @(@('lib', $SystemProxy, (Get-ProxyText '127.0.0.1:PORT')), @('lib', '$urls = @(if ($pin.Urls) { $pin.Urls }', '$urls = @(if ($pin.Urls) { $pin.Urls -replace ''^http:'', ''https:'' }'))
    Look = { param($c, $r)
      $ways = @($Files.Asked("127.0.0.1:$($Files.Port)")).Count
      Note $c "the proxy itself refuses the way to an https address (407): the proxy stays, three tries ($ways)" (($r.Code -eq 1) -and ($ways -eq 3) -and $r.End.Contains('407') -and $r.End.Contains('the proxy set in Windows') -and (-not $r.Log.Contains('no connection through the proxy')))
    } },
  # What step 01 before 29.12 stopped in the middle leaves: a part of the program and the archive. Another java and ant answer in the PATH.
  @{ Key = 'half_jdk'; Prep = { param($c) & $HaveAnt $c; Set-FileText "$($c.Dir)\tools\jdk-27-old\bin\java.cmd" "@exit /b 3`r`n"; Set-FileText "$($c.Dir)\tools\jdk27.zip" 'half' }
    Look = { param($c, $r)
      Note-Bad $c $r "the folder $($c.Dir)\tools\jdk-27-old is not whole (java -version ended with code 3). Delete this folder and run this step again: the program is downloaded anew."
      Note $c 'java does not start: tools\jdk27.zip stays, nothing is asked' ([IO.File]::Exists("$($c.Dir)\tools\jdk27.zip") -and ($r.AskedAll -eq 0))
    }
    More = @(@{ Prep = { param($c) [IO.Directory]::Delete("$($c.Dir)\tools\jdk-27-old", $true) }; Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15' } }) },
  @{ Key = 'no_java'; Prep = { param($c) & $HaveAnt $c; Set-FileText "$($c.Dir)\tools\jdk-27-old\bin\java.dll" 'half'; Set-FileText "$($c.Dir)\tools\jdk27.zip" 'half' }
    Look = { param($c, $r)
      Note-Bad $c $r "the folder $($c.Dir)\tools\jdk-27-old is not whole (java is not in it). Delete this folder *"
      Note $c 'another java answered: tools\jdk27.zip stays' ($r.Log.Contains('java of the PATH') -and [IO.File]::Exists("$($c.Dir)\tools\jdk27.zip"))
    } },
  @{ Key = 'half_ant'; Prep = { param($c) & $HaveJdk $c; Set-FileText "$($c.Dir)\tools\apache-ant-1.10.15\bin\ant.cmd" "@exit /b 1`r`n"; Set-FileText "$($c.Dir)\tools\ant.zip" 'half' }
    Look = { param($c, $r)
      Note-Bad $c $r "the folder $($c.Dir)\tools\apache-ant-1.10.15 is not whole (ant -version ended with code 1). Delete this folder *"
      Note $c 'ant does not start: tools\ant.zip stays' ([IO.File]::Exists("$($c.Dir)\tools\ant.zip"))
    } },
  # The words and the code of the real ant.bat 1.10.15 without its lib.
  @{ Key = 'no_ant_lib'; Prep = { param($c) & $HaveJdk $c; Set-FileText "$($c.Dir)\tools\apache-ant-1.10.15\bin\ant.cmd" "@echo ANT_HOME is set incorrectly or ant could not be located. Please set ANT_HOME.`r`n@exit /b 0`r`n"; Set-FileText "$($c.Dir)\tools\ant.zip" 'half' }
    Look = { param($c, $r)
      Note-Bad $c $r "the folder $($c.Dir)\tools\apache-ant-1.10.15 is not whole (the lib of Ant is not in it). Delete this folder *"
      Note $c 'an ant without its lib: tools\ant.zip stays' ([IO.File]::Exists("$($c.Dir)\tools\ant.zip"))
    } },
  @{ Key = 'proxy_fails'; Edits = @(, @('lib', $SystemProxy, "{ throw 'no settings' }"))
    Look = { param($c, $r) Note-Good $c $r; Note $c 'the settings of the proxy cannot be read: without a proxy' (@($Files.Asked("via-$($c.Id)g")).Count -eq 0) } },
  # What the step left in tools before 29.12.
  @{ Key = 'old_archives'; Prep = { param($c) & $HaveJdk $c; & $HaveAnt $c; & $NoLib $c; Set-FileText "$($c.Dir)\tools\jdk27.zip" 'half'; Set-FileText "$($c.Dir)\tools\ant.zip" 'half' }
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old' 'apache-ant-1.10.15'; Note $c 'the log names both' ($r.Log.Contains('tools\jdk27.zip of an earlier run is deleted') -and $r.Log.Contains('tools\ant.zip of an earlier run is deleted')) } },
  @{ Key = 'old_held'; Prep = { param($c) & $HaveJdk $c; & $HaveAnt $c; Set-FileText "$($c.Dir)\tools\jdk27.zip" 'half'; [void][IO.Directory]::CreateDirectory("$($c.Dir)\tools\ant.zip"); [IO.File]::SetAttributes("$($c.Dir)\tools\jdk27.zip", 'ReadOnly') }
    Look = { param($c, $r)
      Note $c "it cannot be deleted: a NOTE, the step goes on (code $($r.Code))" (($r.Code -eq 0) -and ($r.End -ceq 'SETUP 01 FINISHED') -and $r.Log.Contains('NOTE: tools\jdk27.zip could not be deleted: '))
      Note $c 'a folder of that name is not touched' ([IO.Directory]::Exists("$($c.Dir)\tools\ant.zip"))
      [IO.File]::SetAttributes("$($c.Dir)\tools\jdk27.zip", 'Normal')
    } },
  @{ Key = 'old_failed'; Net = @{ g = 'drop' }; Prep = { param($c) Set-FileText "$($c.Dir)\tools\jdk27.zip" 'half' }
    Look = { param($c, $r) Note-Bad $c $r 'cannot download jdk27.zip: *'; Note $c 'no JDK yet: tools\jdk27.zip is left alone' ([IO.File]::Exists("$($c.Dir)\tools\jdk27.zip")) } },
  # The last move is refused: something stands in its place.
  @{ Key = 'move_refused'; Prep = { param($c) & $HaveAnt $c; Set-FileText "$($c.Dir)\tools\jdk-27+35" 'a file' }
    Look = { param($c, $r) Note-Bad $c $r 'the unpacked jdk-27+35 cannot be put to the folder tools (*) - an antivirus may hold it; run this step again, nothing is downloaded twice.' }
    More = @(
      @{ Prep = { param($c) [IO.File]::Delete("$($c.Dir)\tools\jdk-27+35") }
        Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15'; Note $c 'run 2: really nothing is downloaded twice' ($r.AskedAll -eq 0) } }) },
  @{ Key = 'jdk_left'
    Prep = { param($c) & $HaveAnt $c; $other = [byte[]]$Packs['jdk_ea']; $piece = New-Object byte[] 50000; [Array]::Copy($other, $piece, $piece.Length); Set-FileBytes "$($c.Downloads)\jdk27.zip.part" $piece }
    Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15'; Note $c "a piece of an earlier run is not gone on with ($(Get-Asked $r 'g'))" (((Get-Asked $r 'g') -eq '0') -and $r.Log.Contains('jdk27.zip.part was left by an earlier run')) } },
  @{ Key = 'jdk_left_bad'; Prep = { param($c) & $HaveAnt $c; Set-FileBytes "$($c.Downloads)\jdk27.zip" (New-Noise 40000) }
    Look = { param($c, $r) Note-Good $c $r 'jdk-27+35' 'apache-ant-1.10.15'; Note $c "a jdk27.zip that is no archive is downloaded anew ($(Get-Asked $r 'g'))" ((Get-Asked $r 'g') -eq '0') } },
  @{ Key = 'old_ant'; Prep = { param($c) & $HaveJdk $c; & $HaveAnt $c; & $NoLib $c }
    Look = { param($c, $r)
      Note-Good $c $r 'jdk-27-old' 'apache-ant-1.10.15'
      Note $c 'both are there, an older Ant too: nothing is asked, the library is not needed' (($r.AskedAll -eq 0) -and (-not (Test-Path -LiteralPath $c.Downloads)))
    } },
  @{ Key = 'two_ants'; Prep = { param($c) & $HaveJdk $c; & $HaveAnt $c; Set-FileText "$($c.Dir)\tools\apache-ant-1.10.18\bin\ant.cmd" "@echo fake ant of apache-ant-1.10.18`r`n" }
    Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c 'the pinned Ant is taken before an older one, nothing is asked' ($r.AskedAll -eq 0) } },
  @{ Key = 'no_lib'; Prep = $NoLib
    Look = { param($c, $r) Note-Bad $c $r 'setup\36_download_lib.ps1 was not found - the setup folder is not whole, update the project.'; Note $c 'nothing is asked' ($r.AskedAll -eq 0) } },
  @{ Key = 'kill_download'; Net = @{ a = 'slow' }; Prep = $HaveJdk
    Events = @(, @{ When = { param($c, $job) (Get-LiveLength "$($c.Downloads)\$AntName.part") -gt 1000 }; Do = { param($c, $job) Stop-StepAlone $c $job } })
    Look = $Killed
    More = @(
      @{ Net = @{}
        Prep = { param($c) $c.Kept = Get-LiveLength "$($c.Downloads)\$AntName.part" }
        Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c "the next run goes on from the piece ($(Get-Asked $r 'a'))" (($c.Kept -gt 1000) -and ((Get-Asked $r 'a') -eq "$($c.Kept)")) } }) },
  @{ Key = 'kill_unpack'; Prep = $PrepStop; Events = $KillHere
    Edits = @(, @('lib', '    $run = Invoke-Exe $toolPath $toolArgs $stagingDir $UnpackIdleSec $stagingDir', "    if ([IO.File]::Exists((Join-Path `$Root 'sleep.txt'))) { [void][IO.Directory]::CreateDirectory(`"`$stagingDir\jdk-27+35`"); [IO.File]::WriteAllText(`"`$stagingDir\jdk-27+35\half.txt`", 'x') }`r`n    $StopHere`r`n    `$run = Invoke-Exe `$toolPath `$toolArgs `$stagingDir `$UnpackIdleSec `$stagingDir"))
    Look = { param($c, $r) & $Killed $c $r; Note $c 'no half of the JDK is in tools' (@(Get-ChildItem -LiteralPath "$($c.Dir)\tools" -Force).Count -eq 0) }
    More = @(
      @{ Prep = $GoOn
        Look = { param($c, $r)
          Note-Good $c $r
          Note $c "the next run unpacks what is downloaded, anew ($(Get-Asked $r 'g'); $(Get-Asked $r 'a'))" ((-not (Get-Asked $r 'g')) -and ((Get-Asked $r 'a') -eq '0') -and (-not [IO.File]::Exists("$($c.Dir)\tools\jdk-27+35\half.txt")))
        } }) },
  @{ Key = 'kill_move'; Prep = { param($c) & $HaveJdk $c; & $PrepStop $c }; Events = $KillHere
    Edits = @(, @('01', '    try { Move-Folder $toolDirs[0].FullName ', "    $StopHere`r`n    try { Move-Folder `$toolDirs[0].FullName "))
    Look = $Killed
    More = @(@{ Prep = $GoOn; Look = { param($c, $r) Note-Good $c $r 'jdk-27-old'; Note $c 'killed before the last move: the next run downloads nothing' ($r.AskedAll -eq 0) } }) }
)

# ---------------------------------------------------------------- the copies and the runs
# The text of one file of a copy: fake addresses, size and sum, short waits; of step 01 - only what stands before section 3, and its end.
function New-CopyText([string]$tag, [string]$text, $case, $c) {
  if ($tag -eq '01') {
    $cutAt = $text.IndexOf("`r`n# ---------- 3. L2J Mobius ")
    $endAt = $text.IndexOf("`r`n`"``nSETUP 01 FINISHED`"")
    if (($cutAt -lt 0) -or ($endAt -lt $cutAt)) { throw 'the harness does not find section 3 or the end line of step 01' }
    $text = $text.Substring(0, $cutAt) + "`r`n`"after: `$ErrorActionPreference, library `$(Test-Path function:Receive-Part)`"" + $text.Substring($endAt)
    foreach ($address in $Addresses) { $text = Edit-Text $text "'$($address.Url)'" "'http://127.0.0.1:$($Files.Port)/$($c.Id)$($address.Letter)/file'" }
    $text = Edit-Text (Edit-Text $text "Size = $AntSize" "Size = $($c.Ant.Length)") $AntSum (Get-Sha $c.Ant)
  } else {
    $text = Edit-Text $text "'https://drive.usercontent.google.com/download?id={0}&export=download&confirm=t'" "'http://127.0.0.1:$($Files.Port)/never/{0}'"
    $text = Edit-Text $text '$StallSec      = 60 ' '$StallSec      = 3 '
    $text = Edit-Text $text '$RetryPauseSec = 5 ' '$RetryPauseSec = 0 '
    $text = Edit-Text $text '$MoveWaitSec   = 60 ' '$MoveWaitSec   = 4 '
    # 7-Zip and WinRAR of this PC take no part.
    $text = Edit-Text $text 'function Get-UnpackerDirs {' "function Get-UnpackerDirs { return"
  }
  foreach ($edit in @($case.Edits)) { if ($edit -and ($edit[0] -eq $tag)) { $text = Edit-Text $text $edit[1] $edit[2].Replace(':PORT', ":$($Files.Port)") } }
  $foreign = @([regex]::Matches($text, 'https?://[^\s''"/)]+') | ForEach-Object { $_.Value } | Where-Object { ($_ -notmatch '^http://(127\.0\.0\.1|user:secret@127\.0\.0\.1)') -and (@('https://drive.google.com', 'https://www.7-zip.org') -notcontains $_) })
  if (($foreign.Count -gt 0) -or ($text -match 'Invoke-WebRequest|WebClient')) { throw "a way to the internet is left in the copy of ${tag}: $($foreign -join ', ')" }
  return $text
}

function Start-Child([string]$exe, [string]$argLine, [string]$folder) {
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe
  $info.Arguments = $argLine
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.CreateNoWindow = $true
  $info.WorkingDirectory = $folder
  foreach ($envName in 'no_proxy', 'http_proxy', 'https_proxy', 'all_proxy') { $info.EnvironmentVariables.Remove($envName) }
  $info.EnvironmentVariables['PATH'] = "$TempRoot\bin;$env:PATH"
  return [Diagnostics.Process]::Start($info)
}
# Stops a process of this harness together with what it started.
function Stop-Tree($proc) { if (-not $proc.HasExited) { $null = cmd /c "taskkill /PID $($proc.Id) /T /F 2>&1"; [void]$proc.WaitForExit(5000) } }

# The next run of a job: the preparation, then the process.
function Start-Run($job) {
  $c = $job.Ctx
  $run = if ($job.RunNo -eq 0) { $job.Case } else { @($job.Case.More)[$job.RunNo - 1] }
  foreach ($address in $Addresses) {
    $key = "$($c.Id)$($address.Letter)"
    if ($run.ContainsKey('Net') -or ($job.RunNo -eq 0)) { $Files.Modes[$key] = $(if ($run.Net) { "$($run.Net[$address.Letter])" } else { '' }) }
    $Files.Forget($key)
  }
  $job.EventNo = 0
  $job.Events = @($run.Events | Where-Object { $_ })
  try { if ($run.Prep) { $null = & $run.Prep $c } } catch { Note $c "the preparation: $($_.Exception.Message)" $false }
  $job.Proc = Start-Child $PsExe "-NoProfile -ExecutionPolicy Bypass -File `"$($c.Dir)\setup\01_setup.ps1`"" $c.Dir
  $job.Proc.StandardInput.Close()
  $job.Out = $job.Proc.StandardOutput.ReadToEndAsync()
  $job.Err = $job.Proc.StandardError.ReadToEndAsync()
  $job.Clock = [Diagnostics.Stopwatch]::StartNew()
}

$script:JobNo = 0
function New-Job($case, [hashtable]$sources, [int]$limitSec) {
  $script:JobNo++
  $id = "j$($script:JobNo)"
  $dir = Join-Path $TempRoot $id
  $ctx = @{ Id = $id; Key = $case.Key; Dir = $dir; Downloads = "$dir\backup\download"; Ant = [byte[]]$Packs['ant']; Kept = 0; Found = (New-Object 'System.Collections.Generic.List[object]') }
  [void][IO.Directory]::CreateDirectory("$dir\setup")
  $given = @{ g = 'jdk'; e = 'jdk_ea'; a = 'ant'; b = 'ant' }
  if ($case.Files) { foreach ($letter in $case.Files.Keys) { $given[$letter] = $case.Files[$letter] } }
  foreach ($letter in $given.Keys) { $Files.Files["$id$letter"] = [byte[]]$Packs[$given[$letter]] }
  foreach ($tag in $SourceFiles.Keys) { [IO.File]::WriteAllText("$dir\setup\$($SourceFiles[$tag])", (New-CopyText $tag $sources[$tag] $case $ctx), $Ascii) }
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
      if ($job.EventNo -lt $job.Events.Count) { Note $c "event $($job.EventNo + 1) of $($job.Events.Count) happened during the run" $false }
      $logText = $job.Out.Result
      $logLines = @($logText -split "`r?`n" | Where-Object { $_.Trim() })
      $asked = @{}
      $askedAll = 0
      foreach ($address in $Addresses) { $asked[$address.Letter] = @($Files.Asked("$($c.Id)$($address.Letter)")); $askedAll += $asked[$address.Letter].Count }
      $result = @{ Tag = $(if ($job.RunNo) { "run $($job.RunNo + 1): " } else { '' }); Code = $job.Proc.ExitCode; Log = $logText; Lines = $logLines
        End = "$($logLines | Where-Object { $_ -like 'SETUP 01 *' } | Select-Object -Last 1)"; Asked = $asked; AskedAll = $askedAll }
      $run = if ($job.RunNo -eq 0) { $job.Case } else { @($job.Case.More)[$job.RunNo - 1] }
      try { & $run.Look $c $result } catch { Note $c "the look at the result: $($_.Exception.Message)" $false }
      if ($job.Err.Result.Trim()) { Note $c "nothing in the error stream: $($job.Err.Result.Trim())" $false }
      $job.RunNo++
      # A mutant that is caught needs no more runs.
      if ($job.Mutant -and (@($c.Found | Where-Object { (-not $_.Ok) -and $_.Title.Contains($job.Mutant[5]) }).Count -gt 0)) { [void]$active.Remove($job); continue }
      if ($job.Case.More -and ($job.RunNo -le @($job.Case.More).Count) -and (-not $late)) { Start-Run $job } else { [void]$active.Remove($job) }
    }
  }
}

$Files = $null
try {
  "== The text of the step"
  $Sources = @{}
  foreach ($tag in $SourceFiles.Keys) { $Sources[$tag] = ([IO.File]::ReadAllText((Join-Path $SetupSrc $SourceFiles[$tag])) -replace '\r?\n', "`r`n") }
  foreach ($tag in $SourceFiles.Keys) {
    $name = $SourceFiles[$tag]
    Check "${name}: ASCII, no BOM" (@([IO.File]::ReadAllBytes((Join-Path $SetupSrc $name)) | Where-Object { $_ -gt 126 }).Count -eq 0)
    $parseErrors = $null
    [void][Management.Automation.Language.Parser]::ParseInput($Sources[$tag], [ref]$null, [ref]$parseErrors)
    Check "$name parses" ($parseErrors.Count -eq 0)
  }
  $spellings = @{}
  foreach ($tag in $SourceFiles.Keys) {
    $tree = [Management.Automation.Language.Parser]::ParseInput($Sources[$tag], [ref]$null, [ref]$null)
    foreach ($node in $tree.FindAll({ param($item) $item -is [Management.Automation.Language.VariableExpressionAst] }, $true)) {
      $word = $node.VariablePath.UserPath -replace '^script:', ''
      if (-not $spellings.ContainsKey($word)) { $spellings[$word] = $word } elseif (($spellings[$word] -split ' ') -cnotcontains $word) { $spellings[$word] += " $word" }
    }
  }
  # Fresh - the switch of step 01; fresh - a parameter of Write-LogText, it lives only there.
  $both = @($spellings.Values | Where-Object { $_.Contains(' ') -and ($_ -ne 'Fresh fresh') })
  Check "one spelling of every variable in the two files ($($both -join '; '))" ($both.Count -eq 0)
  $places = @("Name = '$AntName'", "Size = $AntSize`r`n", "Sha  = '$AntSum'") + @($Addresses | ForEach-Object { "'$($_.Url)'" })
  Check 'the pinned Ant and the four addresses, every value once' (@($places | Where-Object { ([regex]::Matches($Sources['01'], [regex]::Escape($_))).Count -ne 1 }).Count -eq 0)
  $order = @($Addresses | ForEach-Object { $Sources['01'].IndexOf($_.Url) })
  Check 'the addresses stand in their order: release, early access; the server of Ant, its archive' (($order -join ',') -ceq (@($order | Sort-Object) -join ','))

  # The fakes: the file server of ClientGeodataStepTest.ps1 with two answers more (half of the file sent as the whole of it).
  $serverErrors = $null
  $serverTree = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'ClientGeodataStepTest.ps1'), [ref]$null, [ref]$serverErrors)
  $serverNode = $serverTree.Find({ param($item) ($item -is [Management.Automation.Language.AssignmentStatementAst]) -and ($item.Left.Extent.Text -eq '$FileServerCode') }, $true)
  if (-not $serverNode) { throw 'ClientGeodataStepTest.ps1 has no $FileServerCode any more' }
  $serverCode = $serverNode.Right.Find({ param($item) $item -is [Management.Automation.Language.StringConstantExpressionAst] }, $true).Value
  $serverCode = Edit-Text $serverCode 'if (mode == "norange") from = 0;' 'if (mode == "norange") from = 0; if ((mode == "cut") || ((mode == "cutonce") && (nth == 0))) { byte[] half = new byte[data.Length / 2]; Array.Copy(data, half, half.Length); data = half; }'
  # Busy once; a piece, then "there is none"; a request to a proxy names the whole address.
  $serverCode = Edit-Text $serverCode 'if (mode == "drop") return;' 'if ((mode == "busyonce") && (nth == 0)) mode = "code503"; if ((mode == "piece404") && (nth > 0)) mode = "code404"; if (mode == "drop") return;'
  $serverCode = Edit-Text $serverCode '|| (mode == "piece_page")) send' '|| (mode == "piece_page") || (mode == "piece404")) send'
  # https without a proxy (22 - the first byte of its hello): ends at once.
  $serverCode = Edit-Text $serverCode '{ head.Append((char) b);' '{ if ((b == 22) && (head.Length == 0)) return; head.Append((char) b);'
  $serverCode = Edit-Text $serverCode "string key = lines[0].Split(' ')[1].Trim('/').Split('/')[0];" "string way = lines[0].Split(' ')[1]; bool via = way.StartsWith(`"http://`"); if (via) way = new Uri(way).AbsolutePath; string key = way.Trim('/').Split('/')[0]; lock (_log) { if (via) _log.Add(`"via-`" + key + `"|0`"); if (head.ToString().IndexOf(`"Proxy-Authorization`") >= 0) _log.Add(`"auth-`" + key + `"|0`"); }"
  Add-Type -TypeDefinition $serverCode
  $Files = New-Object L2DriveServer
  $Files.Start()
  Set-FileText "$TempRoot\bin\git.cmd" "@echo git version 0.0.fake`r`n"
  foreach ($command in 'java', 'ant') { Set-FileText "$TempRoot\bin\$command.cmd" "@echo fake $command of the PATH`r`n" }
  $Packs = @{ jdk = (New-Program 'jdk-27+35' 'java'); jdk_ea = (New-Program 'jdk-27+36-ea' 'java'); jdk28 = (New-Program 'jdk-28+1' 'java'); ant = (New-Program 'apache-ant-1.10.18' 'ant') }

  "== The proxy of an address"
  Add-Type -TypeDefinition 'using System; using System.Net; public class L2FakeProxy : IWebProxy { public Uri Gives; public bool Out, Fails; public ICredentials Credentials { get; set; } public bool IsBypassed(Uri u) { return Out; } public Uri GetProxy(Uri u) { if (Fails) throw new WebException("no"); return Gives ?? u; } }'
  $libTree = [Management.Automation.Language.Parser]::ParseInput($Sources['lib'], [ref]$null, [ref]$null)
  $proxyText = $libTree.Find({ param($item) ($item -is [Management.Automation.Language.FunctionDefinitionAst]) -and ($item.Name -eq 'Get-ProxyOf') }, $true).Extent.Text
  # What is asked of Get-ProxyOf; '' - all is right, else the first thing that is not.
  function Get-ProxyWrong([string]$functionText) {
    . ([scriptblock]::Create($functionText))
    $asks = @(
      @('a proxy', 'http://10.1.2.3:8080', @{ Gives = [Uri]'http://10.1.2.3:8080/' }), @('a proxy with a name and a password', 'http://proxy.test:3128', @{ Gives = [Uri]('http://user:secret{0}proxy.test:3128/' -f '@') }),
      @('a proxy at the port 80', 'http://proxy.test:80', @{ Gives = [Uri]'http://proxy.test/' }),
      @('the address goes past it', '', @{ Gives = [Uri]'http://10.1.2.3:8080/'; Out = $true }), @('the address itself', '', @{}), @('a proxy curl may not know', '', @{ Gives = [Uri]'socks://10.1.2.3:1080/' }), @('an error', '', @{ Fails = $true })
    )
    foreach ($ask in $asks) {
      $fakeProxy = New-Object L2FakeProxy -Property $ask[2]
      $got = Get-ProxyOf 'https://example.test/file.zip' { $fakeProxy }
      if ($got -cne $ask[1]) { return "$($ask[0]): '$got'" }
    }
    if ((Get-ProxyOf 'https://example.test/file.zip' { $null }) -cne '') { return 'no settings' }
    if ((Get-ProxyOf 'https://example.test/file.zip' { throw 'x' }) -cne '') { return 'the settings cannot be read' }
    return ''
  }
  $wrong = Get-ProxyWrong $proxyText
  Check "Get-ProxyOf: host and port only; none, bypassed, the address itself, socks, an error - without a proxy ($wrong)" ($wrong -eq '')
  Check 'Get-ProxyOf caught: the password is given on' ((Get-ProxyWrong (Edit-Text $proxyText 'return (''{0}://{1}:{2}'' -f $proxyUri.Scheme, $proxyUri.Host, $proxyUri.Port)' 'return "$proxyUri".TrimEnd(''/'')')) -like 'a proxy with a name*')
  Check 'Get-ProxyOf caught: a bypassed address goes through the proxy' ((Get-ProxyWrong (Edit-Text $proxyText '-or $webProxy.IsBypassed($target)' '')) -like 'the address goes past*')
  Check 'Get-ProxyOf caught: the address itself is taken for a proxy' ((Get-ProxyWrong (Edit-Text $proxyText '-or ($proxyUri -eq $target) -or ($proxyUri.Scheme -ne ''http'')' '')) -like 'the address itself*')
  Check 'the proxy is looked at only for the pins with Urls (steps 36 and 37 stay as they were)' (([regex]::Matches($Sources['lib'], 'Get-ProxyOf \$urls')).Count -eq 1 -and $Sources['lib'].Contains("if (`$pin.Urls -and (`$proxyNo -ne `$urlNo)) {`r`n      `$proxyNo = `$urlNo`r`n      `$proxy = Get-ProxyOf `$urls"))

  "== Runs of the copy of step 01 ($($Cases.Count) cases, $Lanes at a time)"
  $jobs = @($Cases | ForEach-Object { New-Job $_ $Sources 60 })
  Invoke-Jobs $jobs
  foreach ($job in $jobs) { foreach ($result in $job.Ctx.Found) { Check $result.Title $result.Ok } }
  "  ($([math]::Round($Watch.Elapsed.TotalSeconds)) s)"

  "== Mutants: the named check must fail"
  # What is taken back, the file, old and new text, the case, the check (a part of its title).
  $mutants = @(
    @('the next address is not asked', 'lib', "if ((`$urlNo + 1 -lt `$urls.Count) -and (`$isMissing -or (-not `$onlyMissing))) {`r`n", "if (`$false) {`r`n", 'ant_404', 'code 0, SETUP 01 FINISHED'),
    @('an address that refuses is asked again and again', 'lib', 'if (($urlNo + 1 -lt $urls.Count) -and ($isMissing -or (-not $onlyMissing))) { $idleTries = $MaxIdleTries } else { $idleTries++ }', '$idleTries++', 'ant_404', 'the first address refuses: asked once'),
    @('5xx is an ordinary break', 'lib', '($pin.Urls -and ($httpCode -match ''^(410|5\d\d)$''))', '$false', 'ant_503', 'out of order is asked once'),
    @('a page is not told from the file', 'lib', 'if (-not (Test-ArchiveHead $part)) { $isPage = $true; [IO.File]::Delete($part) }', '', 'ant_page', 'asked once'),
    @('the words of the Drive are said of Ant', 'lib', 'if ($pin.Urls) { throw "cannot download', 'if ($false) { throw "cannot download', 'ant_refused', 'no word of Google Drive'),
    @('a piece of an earlier run is gone on with', 'lib', 'if ((-not $sizeKnown) -and [IO.File]::Exists($part)) {', 'if ($false) {', 'jdk_left', 'of an earlier run is not gone on with'),
    @('a piece of one build is gone on with by another', 'lib', 'if (-not $sizeKnown) { [IO.File]::Delete($part) }', '', 'jdk_part_ea', 'is not gone on with by another'),
    @('the archive without a sum is not read through', 'lib', 'if (-not $damage) {', 'if ($true) {', 'jdk_cut_once', 'one more time from the beginning'),
    @('jdk27.zip that is there is not looked at', 'lib', '-not (Get-ZipDamage $target)', '$true', 'jdk_left_bad', 'is downloaded anew'),
    @('any end of curl is the end of the file', 'lib', '(-not $sizeKnown) -and ($run.Code -eq 0) -and', '(-not $sizeKnown) -and', 'pieces', 'goes on from the same place'),
    @('the sum of Ant is not checked', 'lib', 'if ($gotSha -eq $pin.Sha) {', 'if ($true) {', 'ant_bad', 'a wrong sum twice'),
    @('an archive that cannot be unpacked is kept', '01', "      Remove-Download `$pin`r`n", '', 'jdk_byte', 'the archive is not kept'),
    @('the folder in the archive is not looked at', '01', 'if ($toolDirs.Count -ne 1) {', 'if ($false) {', 'jdk_strange', 'FAILED with the reason'),
    @('an older Ant is not taken', '01', 'if ($antThere) {', 'if ($false) {', 'old_ant', 'code 0, SETUP 01 FINISHED'),
    @('an older Ant is taken before the pinned one', '01', 'if (-not (Test-Path $Ant)) {', 'if ($true) {', 'two_ants', 'are the ones the step works with'),
    @('the library is always asked for', '01', "Step `"JDK 27`"`r`n", "Step `"JDK 27`"`r`n. (Join-Path `$PSScriptRoot '36_download_lib.ps1')`r`n", 'old_ant', 'code 0, SETUP 01 FINISHED'),
    @('the library is not kept inside the function', '01', "  . `$libFile`r`n", "  . `$libFile; `$script:ErrorActionPreference = 'Stop'`r`n", 'both', 'the settings of the step are its own again'),
    @('the programs of the step outlive it', 'lib', 'limits.Flags = 0x2000;', 'limits.Flags = 0;', 'kill_download', 'ends together with it'),
    @('the early access build comes when the release is busy', 'lib', '$onlyMissing = $pin.Fallback -eq ''missing''', '$onlyMissing = $false', 'jdk_busy', 'the early access build is not asked'),
    @('the pin of the JDK does not say that its addresses differ', '01', "    Fallback = 'missing'`r`n", '', 'jdk_dead', 'neither the early access build'),
    @('"there is none" is a trouble that passes', 'lib', '$isMissing = (-not $isPage) -and (@(''404'', ''410'') -contains $httpCode)', '$isMissing = $false', 'jdk_ea', 'code 0, SETUP 01 FINISHED'),
    @('a wrong sum: the same address again', 'lib', '$way.At = ($way.At + 1) % @($pin.Urls).Count', '$way.At = 0', 'ant_bad_first', 'the second try is made at the other address'),
    @('the address that gave the file is not remembered', 'lib', "        `$way.At = `$urlNo`r`n", '', 'ant_bad_second', 'from the first one again'),
    @('the space is not checked', '01', "    Assert-Space (`$toGet + `$pin.Unpacked)`r`n", '', 'no_space_jdk', 'FAILED with the reason'),
    @('what comes out of the archive is not counted', '01', 'Assert-Space ($toGet + $pin.Unpacked)', 'Assert-Space $toGet', 'no_space_ant', 'FAILED with the reason'),
    @('the size of the JDK is not guessed', '01', 'else { $pin.About }', 'else { 0 }', 'no_space_jdk', 'FAILED with the reason'),
    @('an archive that is here is counted', '01', 'if ($readyFile) { [long]0 } else {', 'if ($false) { [long]0 } else {', 'space_ready', 'code 0, SETUP 01 FINISHED'),
    @('curl is not told the proxy', 'lib', '-sS$proxyArg --proto', '-sS --proto', 'proxy', 'are asked through the proxy'),
    @('a dead proxy is asked again and again', 'lib', '("$httpCode$connectCode" -match ''^0*$'')', '$false', 'proxy_dead', 'code 0, SETUP 01 FINISHED'),
    @('a code sends past the proxy', 'lib', 'if ($proxyArg -and ($now -eq $have) -and ("$httpCode$connectCode" -match ''^0*$''))', 'if ($proxyArg -and ($now -eq $have))', 'proxy_tunnel', 'the proxy stays, three tries'),
    @('any refusal sends past the proxy', 'lib', "    if (`$refusal) {`r`n      Log", "    if (`$refusal -and `$proxyArg) { `$proxyArg = ''; continue }`r`n    if (`$refusal) {`r`n      Log", 'proxy_503', 'every try goes through the proxy too'),
    @('the code of the proxy itself is not looked at', 'lib', '"$httpCode$connectCode"', '"$httpCode"', 'proxy_tunnel', 'the proxy stays, three tries'),
    @('the refusal does not name the proxy', 'lib', '$proxyWords = " and the proxy set in Windows ($proxy)"', '', 'proxy_dead_all', 'FAILED with the reason'),
    @('the try through the dead proxy is not the only one', 'lib', "      `$proxyArg = ''`r`n      continue", "      `$idleTries++`r`n      continue", 'proxy_dead_all', 'three times without it'),
    @('java is not checked', '01', "Assert-L2Tool 'java' `$Jdk.FullName `$said`r`n", '', 'half_jdk', 'tools\jdk27.zip stays'),
    @('ant is not checked', '01', "Assert-L2Tool 'ant' `$Ant `$said`r`n", '', 'half_ant', 'tools\ant.zip stays'),
    @('the code of the program is not looked at', '01', 'elseif ($rc -ne 0) {', 'elseif ($false) {', 'half_jdk', 'FAILED with the reason'),
    @('a java of another folder will do', '01', '(-not $answering[0].Source.StartsWith("$toolDir\", [StringComparison]::OrdinalIgnoreCase))', '$false', 'no_java', 'FAILED with the reason'),
    @('the words of ant.bat are not looked at', '01', 'elseif ("$said" -match ''ANT_HOME is set incorrectly'') {', 'elseif ($false) {', 'no_ant_lib', 'FAILED with the reason'),
    @('the old archives are left', '01', "Remove-OldArchive 'jdk27.zip'`r`n", '', 'old_archives', 'nothing else is in tools'),
    @('the old archive of Ant is left', '01', "Remove-OldArchive 'ant.zip'`r`n", '', 'old_archives', 'nothing else is in tools'),
    @('a refused last move has no words of its own', '01', 'an antivirus may hold it; ', '', 'move_refused', 'FAILED with the reason'),
    @('the archive is left', '01', "    Remove-Download `$pin`r`n    Clear", '    Clear', 'both', 'nothing is left in backup\download')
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
    $caught = ($named.Count -gt 0) -and ($lateRuns.Count -eq 0)
    Check "mutant '$($job.Mutant[0])' caught by '$($job.Mutant[5])' ($($job.Case.Key))$(if (-not $caught) { ' - failed instead: ' + ($failedChecks -join ' || ') })" $caught
  }
} catch {
  Check "the harness ran to the end: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))" $false
} finally {
  if ($Files) { $Files.Stop() }
  # Everything here was made by this run.
  for ($attempt = 1; $attempt -le 10; $attempt++) {
    try { [IO.Directory]::Delete($TempRoot, $true); break } catch { if ($attempt -eq 10) { "  (could not remove $TempRoot - $($_.Exception.Message))" } else { Start-Sleep -Milliseconds 300 } }
  }
}

"time: $([math]::Round($Watch.Elapsed.TotalSeconds, 1)) s"
if ($script:Failed -eq 0) {
  "TOOLS DOWNLOAD STEP TEST ALL OK ($($script:Checks))"
  exit 0
}
"TOOLS DOWNLOAD STEP TEST FAILED ($($script:Failed) of $($script:Checks))"
exit 1
