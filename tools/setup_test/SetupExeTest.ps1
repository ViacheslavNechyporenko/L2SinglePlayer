# Harness of setup.exe (launcher\app\installer\setup.nsi, ADR-2017): real silent runs of a small setup built from the same script.
#  - The setup is built twice by build_setup.ps1 with made-up project files and stub programs instead of the launcher and WebView2;
#    its registry key, shortcut folders and launcher data are the harness's own (made up for this run and removed at the end).
#  - A folder: new, empty, the project already there, other files inside, a stopped setup; paths that do not fit; the launcher held open.
#  - The uninstaller: keeps the game, deletes it only on /DELETEGAME and only when the setup made the folder; whatever is behind the
#    links inside survives; a file in use - nothing is deleted.
#  - An older launcher over a newer one: refused with 5, nothing is changed; the same, an older one and a file without our number: put.
#  - The build: no words of what is new in this version - no setup.exe; the page for GitHub has them and the sum of the file.
#  - The words: every text in both languages, every text used.
#  - A rule is proven by a "mutant": a setup built from the script with that rule taken back - the check of that rule must fail on it.
# The windows of the setup and the real WebView2 are not checked here.
# -TempRoot: a new or empty folder with a short plain English path (default - C:\l2sp_se_<8 signs>); everything made there is removed.
# Result: the last line SETUP EXE TEST ALL OK (N) (exit 0) or SETUP EXE TEST FAILED (k of N) (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\SetupExeTest.ps1 [-TempRoot <folder>]
param([string]$TempRoot = '')
$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$InstallerDir = Join-Path $ProjectRoot 'launcher\app\installer'
$RunId = [Guid]::NewGuid().ToString('N').Substring(0, 8)
$Watch = [Diagnostics.Stopwatch]::StartNew()
$script:Checks = 0
$script:Failed = 0
if (-not $TempRoot) { $TempRoot = "C:\l2sp_se_$RunId" }
$TempRoot = [IO.Path]::GetFullPath($TempRoot).TrimEnd('\')
if ([IO.File]::Exists($TempRoot) -or ([IO.Directory]::Exists($TempRoot) -and (@([IO.Directory]::GetFileSystemEntries($TempRoot)).Count -gt 0))) {
  "REFUSED: -TempRoot $TempRoot is a file or a folder that is not empty. Nothing was done."
  exit 1
}
if ((($TempRoot + '\').StartsWith($ProjectRoot + '\', [StringComparison]::OrdinalIgnoreCase)) -or ($TempRoot -notmatch '^[A-Za-z]:\\[A-Za-z0-9_\\-]{1,40}$')) {
  "REFUSED: -TempRoot $TempRoot is inside this project, or it is not a short path of plain English letters. Nothing was done."
  exit 1
}
[void][IO.Directory]::CreateDirectory($TempRoot)
$RegKey = "Software\L2SP_SetupExeTest_$RunId"
$WebViewId = '{' + [Guid]::NewGuid().ToString().ToUpperInvariant() + '}'
$WebViewKey = "Software\Microsoft\EdgeUpdate\Clients\$WebViewId"
$DesktopDir = Join-Path $TempRoot 'desktop'
$MenuDir = Join-Path $TempRoot 'menu'
$DataDir = Join-Path $TempRoot 'launcher_data'
$Games = Join-Path $TempRoot 'g'
foreach ($dir in @($DesktopDir, $MenuDir, $DataDir, $Games)) { [void][IO.Directory]::CreateDirectory($dir) }
$Unfinished = 'l2sp-setup-unfinished.txt'
$Record = 'setup\logs\l2sp_setup.ini'
$script:GameNo = 0

function Check {
  param([string]$Title, [bool]$Ok)
  $script:Checks++
  if ($Ok) { "  ok    $Title" } else { $script:Failed++; "  FAIL  $Title" }
}

function New-Text {
  param([string]$Path, [string]$Text)
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $Path))
  [IO.File]::WriteAllText($Path, $Text)
}

# "a relative path|its text" of every file, links are not followed.
function Get-Tree {
  param([string]$Dir)
  if (-not [IO.Directory]::Exists($Dir)) { return '' }
  $rows = New-Object 'System.Collections.Generic.List[string]'
  $queue = New-Object 'System.Collections.Generic.Queue[string]'
  $queue.Enqueue($Dir)
  while ($queue.Count -gt 0) {
    $now = $queue.Dequeue()
    foreach ($file in [IO.Directory]::GetFiles($now)) { $rows.Add($file.Substring($Dir.Length + 1) + '|' + (Get-FileHash -LiteralPath $file).Hash) }
    foreach ($sub in [IO.Directory]::GetDirectories($now)) {
      $rows.Add($sub.Substring($Dir.Length + 1) + '\')
      if (-not ([IO.File]::GetAttributes($sub) -band [IO.FileAttributes]::ReparsePoint)) { $queue.Enqueue($sub) }
    }
  }
  $rows.Sort([StringComparer]::Ordinal)
  return ($rows -join "`n")
}

# The exit code of a program; 999 - it has not ended in a minute (it asks something: a silent run must not).
function Invoke-Exe {
  param([string]$Exe, [string]$Arguments)
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $Exe
  $info.Arguments = $Arguments
  $info.UseShellExecute = $false
  $info.WorkingDirectory = $TempRoot
  $process = [Diagnostics.Process]::Start($info)
  if (-not $process.WaitForExit(60000)) { $process.Kill(); $process.WaitForExit(); return 999 }
  return $process.ExitCode
}

function Install {
  param([string]$Exe, [string]$Dir)
  return (Invoke-Exe $Exe "/S /D=$Dir")
}

# The uninstaller as Windows runs it copies itself to TEMP and answers at once; "_?=" is its own way to wait for the end, and the copy
# lies outside of the game, as that one does.
function Uninstall {
  param([string]$Dir, [string]$Arguments = '')
  $copy = Join-Path $TempRoot "un_$([Guid]::NewGuid().ToString('N').Substring(0, 6)).exe"
  [IO.File]::Copy((Join-Path $Dir 'l2sp-uninstall.exe'), $copy)
  $answer = Invoke-Exe $copy "/S $Arguments _?=$Dir"
  [IO.File]::Delete($copy)
  return $answer
}

function New-GamePath {
  $script:GameNo++
  return (Join-Path $Games "game$($script:GameNo)")
}

function Get-RegValue {
  param([string]$Name)
  $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey($RegKey)
  if (-not $key) { return $null }
  try { return $key.GetValue($Name) } finally { $key.Dispose() }
}

function Get-ShortcutTarget {
  param([string]$Dir)
  $path = Join-Path $Dir 'L2 Single Player.lnk'
  if (-not [IO.File]::Exists($path)) { return '' }
  return (New-Object -ComObject WScript.Shell).CreateShortcut($path).TargetPath
}

function New-Junction {
  param([string]$Link, [string]$Target)
  [void](New-Item -ItemType Junction -Path $Link -Target $Target)
}

# A program that says this version of itself, as the built launcher does.
function New-Launcher {
  param([string]$Path, [string]$Version)
  Add-Type -OutputAssembly $Path -OutputType ConsoleApplication -TypeDefinition @"
[assembly: System.Reflection.AssemblyInformationalVersion("$Version")]
public static class Stub { public static int Main() { return 0; } }
"@
  if ((Get-Item -LiteralPath $Path).VersionInfo.ProductVersion.Trim() -ne $Version.Trim()) { throw "the stub $Path does not say $Version" }
}

# A folder with the game of the player and a launcher of this version in it.
function New-GameWith {
  param([string]$Version)
  $dir = New-GamePath
  New-OwnProject $dir
  New-Launcher (Join-Path $dir 'l2sp-launcher.exe') $Version
  return $dir
}

# A setup of the harness; -Script - a changed copy of setup.nsi (a mutant), built beside the other files of the installer; -Version -
# another version of the launcher than the one of the project; -News - another whats_new.json than a good one.
function Build-Setup {
  param([string]$Name, [string]$Launcher, [string]$Script = '', [string]$Version = '', [string]$News = '')
  $dir = $InstallerDir
  if ($Script -or $Version) {
    if (-not $Version) { $Version = '1.2.3-beta.2' }
    $dir = Join-Path $TempRoot "installer_$Name\launcher\app\installer"
    [void][IO.Directory]::CreateDirectory($dir)
    foreach ($file in @('build_setup.ps1', 'words.nsh', 'side.bmp')) { [IO.File]::Copy((Join-Path $InstallerDir $file), (Join-Path $dir $file)) }
    [IO.File]::WriteAllText((Join-Path $dir 'setup.nsi'), $(if ($Script) { $Script } else { [IO.File]::ReadAllText((Join-Path $InstallerDir 'setup.nsi')) }))
    $fakeRoot = Join-Path $TempRoot "installer_$Name"
    New-Text (Join-Path $fakeRoot 'VERSION') '2026.01.02'
    [void][IO.Directory]::CreateDirectory((Join-Path $fakeRoot 'launcher\app\src-tauri\icons'))
    [IO.File]::Copy((Join-Path $ProjectRoot 'launcher\app\src-tauri\icons\icon.ico'), (Join-Path $fakeRoot 'launcher\app\src-tauri\icons\icon.ico'))
    New-Text (Join-Path $fakeRoot 'launcher\app\src-tauri\tauri.conf.json') "{ `"version`": `"$Version`" }"
    New-Text (Join-Path $fakeRoot 'launcher\app\whats_new.json') $(if ($News) { $News } else { "[ { `"version`": `"$Version`", `"ru`": [`"one`", `"two`"], `"en`": [`"three`", `"four`"] } ]" })
    [void][IO.Directory]::CreateDirectory((Join-Path $fakeRoot 'launcher\prototype'))
    New-Junction (Join-Path $fakeRoot 'launcher\prototype\.cache') (Join-Path $ProjectRoot 'launcher\prototype\.cache')
  }
  $exe = Join-Path $TempRoot "$Name.exe"
  $said = & (Join-Path $dir 'build_setup.ps1') -Out $exe -PayloadDir $Payload -LauncherExe $Launcher -WebViewExe $WebViewStub -Define @(
    "REG_KEY=$RegKey", "DESKTOP_DIR=$DesktopDir", "MENU_DIR=$MenuDir", "LAUNCHER_DATA=$DataDir", "WEBVIEW_ID=$WebViewId")
  if ($LASTEXITCODE -ne 0) { throw "the setup '$Name' is not built: $($said -join ' ')" }
  return $exe
}

# A folder of the project that was there before any setup.exe.
function New-OwnProject {
  param([string]$Dir)
  New-Text (Join-Path $Dir 'setup\01_setup.ps1') 'the step of the player'
  New-Text (Join-Path $Dir 'server\world.txt') 'the world of the player'
  New-Text (Join-Path $Dir 'VERSION') '2025.01.01'
}

# What appears in a game folder after the setup.
function Add-World {
  param([string]$Dir)
  New-Text (Join-Path $Dir 'server\game\world.txt') 'a world'
  $locked = Join-Path $Dir 'L2J_Mobius\.git\objects\pack.idx'
  New-Text $locked 'read only'
  [IO.File]::SetAttributes($locked, [IO.FileAttributes]'ReadOnly, Hidden')
}

try {
  # ---------- the files of the test ----------
  $Payload = Join-Path $TempRoot 'payload'
  New-Text (Join-Path $Payload 'setup\01_setup.ps1') 'step 01 of the setup'
  New-Text (Join-Path $Payload 'VERSION') '2026.01.02'
  New-Text (Join-Path $Payload '.gitattributes') 'hidden by name'
  New-Text (Join-Path $Payload 'LICENSE') 'no ending'
  New-Text (Join-Path $Payload 'docs\deep\er\note.txt') 'a note'
  $FilesOfProject = @('setup\01_setup.ps1', 'VERSION', '.gitattributes', 'LICENSE', 'docs\deep\er\note.txt')
  $LauncherOne = Join-Path $TempRoot 'launcher_one.exe'
  $LauncherTwo = Join-Path $TempRoot 'launcher_two.exe'
  New-Text $LauncherOne 'launcher one'
  New-Text $LauncherTwo 'launcher two, another length'
  $WebViewStub = Join-Path $TempRoot 'webview_stub.exe'
  $WebViewRan = Join-Path $TempRoot 'webview_ran.txt'
  Add-Type -OutputAssembly $WebViewStub -OutputType ConsoleApplication -TypeDefinition @"
public static class Stub {
  public static int Main(string[] args) {
    System.IO.File.AppendAllText(@"$WebViewRan", string.Join(" ", args) + "\n");
    if (System.IO.File.Exists(@"$TempRoot\webview_fails.txt")) return 5;
    using (var key = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(@"$WebViewKey")) key.SetValue("pv", "1.2.3.4");
    return 0;
  }
}
"@
  "The setups are being built"
  $One = Build-Setup 'one' $LauncherOne
  $Two = Build-Setup 'two' $LauncherTwo
  Check 'both setups are built without warnings' ([IO.File]::Exists($One) -and [IO.File]::Exists($Two))
  $info = (Get-Item -LiteralPath $One).VersionInfo
  Check 'the version of the file is the version of the launcher and the project' ($info.ProductVersion -match '^\d+\.\d+\.\d+(-beta\.\d+)? \(\d{4}\.\d\d\.\d\d(\.\d+)?\)$')
  $betaInfo = (Get-Item -LiteralPath (Build-Setup 'beta' $LauncherOne -Version '1.2.3-beta.14')).VersionInfo
  Check 'a version for stage: its whole name in the words, its three numbers for Windows' (($betaInfo.ProductVersion -eq '1.2.3-beta.14 (2026.01.02)') -and ($betaInfo.FileVersion -eq '1.2.3-beta.14') -and ("$($betaInfo.ProductMajorPart).$($betaInfo.ProductMinorPart).$($betaInfo.ProductBuildPart).$($betaInfo.ProductPrivatePart)" -eq '1.2.3.0'))
  $mainInfo = (Get-Item -LiteralPath (Build-Setup 'main' $LauncherOne -Version '1.2.3')).VersionInfo
  Check 'a version for main' ($mainInfo.ProductVersion -eq '1.2.3 (2026.01.02)')
  $taken = @()
  foreach ($bad in '1.2', '1.2.3-beta', '1.2.3-beta.0', '1.2.3-rc.1', 'v1.2.3', '1.2.3-beta.1 ') { try { [void](Build-Setup "bad$($taken.Count)$([Guid]::NewGuid().ToString('N').Substring(0, 6))" $LauncherOne -Version $bad); $taken += $bad } catch { if ($_.Exception.Message -notmatch 'the version of the launcher is') { $taken += "$bad ($($_.Exception.Message))" } } }
  Check "any other version stops the build$(if ($taken) { ': ' + ($taken -join '; ') })" ($taken.Count -eq 0)

  $page = Join-Path $TempRoot 'launcher-v1.2.3-beta.14.md'
  $pageText = $(if ([IO.File]::Exists($page)) { [IO.File]::ReadAllText($page) } else { '' })
  Check 'the page for GitHub: what is new in both languages and the sum of the file' (($pageText -match '(?s)^## \S+ \S+\n\n- one\n- two\n\n## What is new\n\n- three\n- four\n\nSHA-256 \(L2SinglePlayer-setup\.exe\): `([0-9A-F]{64})`\n$') -and ($Matches[1] -eq (Get-FileHash -LiteralPath (Join-Path $TempRoot 'beta.exe')).Hash))
  $taken = @()
  $badNews = @('[]', '[ { "version": "1.2.4", "ru": ["a"], "en": ["b"] } ]', '[ { "version": "1.2.3", "ru": ["a"], "en": [] } ]', '[ { "version": "1.2.3", "ru": [" "], "en": ["b"] } ]',
    '[ { "version": "1.2.3", "en": ["b"] } ]', '[ { "version": "1.2.3", "ru": ["a"], "en": ["b"] }, { "version": "1.2.3", "ru": ["a"], "en": ["b"] } ]')
  foreach ($bad in $badNews) {
    $name = "news$([Guid]::NewGuid().ToString('N').Substring(0, 6))"
    try { [void](Build-Setup $name $LauncherOne -Version '1.2.3' -News $bad); $taken += $bad } catch { if ($_.Exception.Message -notmatch 'whats_new\.json') { $taken += "$bad ($($_.Exception.Message))" } }
    if ([IO.File]::Exists((Join-Path $TempRoot "$name.exe"))) { $taken += "$bad (the file is there)" }
  }
  Check "without the words of what is new there is no setup.exe$(if ($taken) { ': ' + ($taken -join '; ') })" ($taken.Count -eq 0)

  "A new folder"
  $game = New-GamePath
  Check 'the answer is 0' ((Install $One $game) -eq 0)
  $same = @($FilesOfProject | Where-Object { [IO.File]::Exists((Join-Path $game $_)) -and ((Get-FileHash -LiteralPath (Join-Path $game $_)).Hash -eq (Get-FileHash -LiteralPath (Join-Path $Payload $_)).Hash) })
  Check 'every file of the project is there byte for byte' ($same.Count -eq $FilesOfProject.Count)
  Check 'the launcher is there' ([IO.File]::ReadAllText((Join-Path $game 'l2sp-launcher.exe')) -eq 'launcher one')
  $all = @((Get-Tree $game) -split "`n" | Where-Object { $_ -notmatch '\\$' }).Count
  Check 'and nothing else but the uninstaller and the record' ($all -eq ($FilesOfProject.Count + 3))
  Check 'the record names the folder' ([IO.File]::ReadAllText((Join-Path $game $Record)) -match ('(?m)^made=' + [regex]::Escape($game) + '\r?$'))
  Check 'the mark of a stopped setup is gone' (-not [IO.File]::Exists((Join-Path $game $Unfinished)))
  Check 'both shortcuts open the launcher' (((Get-ShortcutTarget $DesktopDir) -eq "$game\l2sp-launcher.exe") -and ((Get-ShortcutTarget $MenuDir) -eq "$game\l2sp-launcher.exe"))
  Check 'Windows knows how to remove it' (((Get-RegValue 'UninstallString') -eq "`"$game\l2sp-uninstall.exe`"") -and ((Get-RegValue 'InstallLocation') -eq $game) -and ((Get-RegValue 'DisplayName') -eq 'L2 Single Player'))
  Check 'WebView2 was missing: its setup ran once, silently' ([IO.File]::Exists($WebViewRan) -and ([IO.File]::ReadAllText($WebViewRan) -eq "/silent /install`n"))

  "Once more over it, with a newer launcher"
  Add-World $game
  New-Text (Join-Path $game 'VERSION') '2026.05.05'
  [IO.File]::Delete((Join-Path $game 'LICENSE'))
  $before = Get-Tree $game
  Check 'the answer is 0' ((Install $Two $game) -eq 0)
  $after = Get-Tree $game
  $changed = @(Compare-Object ($before -split "`n") ($after -split "`n") | ForEach-Object { ($_.InputObject -split '\|')[0] } | Sort-Object -Unique)
  Check 'only the launcher and the uninstaller are changed' (@($changed | Where-Object { $_ -notin @('l2sp-launcher.exe', 'l2sp-uninstall.exe') }).Count -eq 0)
  Check 'the launcher is the new one' ([IO.File]::ReadAllText((Join-Path $game 'l2sp-launcher.exe')) -eq 'launcher two, another length')
  Check 'WebView2 is there already: its setup did not run again' ([IO.File]::ReadAllText($WebViewRan) -eq "/silent /install`n")
  Check 'without a folder in the command it finds the game itself' (((Invoke-Exe $One '/S') -eq 0) -and ([IO.File]::ReadAllText((Join-Path $game 'l2sp-launcher.exe')) -eq 'launcher one') -and -not [IO.Directory]::Exists((Join-Path $game 'L2SinglePlayer')))

  "Removing, the game stays"
  New-Text (Join-Path $DataDir 'settings.txt') 'the language'
  $before = Get-Tree $game
  Check 'the answer is 0' ((Uninstall $game) -eq 0)
  $gone = @(Compare-Object ($before -split "`n") ((Get-Tree $game) -split "`n") | ForEach-Object { ($_.InputObject -split '\|')[0] } | Sort-Object)
  Check 'only the launcher and the uninstaller are gone' (($gone -join ' ') -eq 'l2sp-launcher.exe l2sp-uninstall.exe')
  Check 'no shortcuts, no line in "Apps"' (((Get-ShortcutTarget $DesktopDir) -eq '') -and ((Get-ShortcutTarget $MenuDir) -eq '') -and ($null -eq (Get-RegValue 'UninstallString')))
  Check 'the settings of the launcher stay with the game' ([IO.File]::Exists((Join-Path $DataDir 'settings.txt')))
  Check 'the launcher comes back into the same game' (((Install $One $game) -eq 0) -and ([IO.File]::ReadAllText((Join-Path $game 'server\game\world.txt')) -eq 'a world') -and ([IO.File]::ReadAllText((Join-Path $game 'VERSION')) -eq '2026.05.05'))

  "Removing with the game"
  $ownClient = Join-Path $TempRoot 'own_client'
  New-Text (Join-Path $ownClient 'system\l2.exe') 'the client of the player'
  $elsewhere = Join-Path $TempRoot 'elsewhere'
  New-Text (Join-Path $elsewhere 'photo.txt') 'a photo of the player'
  New-Junction (Join-Path $game 'client') $ownClient
  New-Junction (Join-Path $game 'server\link') $elsewhere
  $held = [IO.File]::Open((Join-Path $game 'server\game\world.txt'), 'Open', 'Read', 'Read')
  $before = Get-Tree $game
  Check 'a file in use: the answer is 4' ((Uninstall $game '/DELETEGAME') -eq 4)
  Check 'and nothing at all is deleted' (((Get-Tree $game) -eq $before) -and ((Get-RegValue 'InstallLocation') -eq $game) -and ((Get-ShortcutTarget $DesktopDir) -ne '') -and [IO.File]::Exists((Join-Path $DataDir 'settings.txt')))
  $held.Dispose()
  Check 'nothing is in use: the answer is 0' ((Uninstall $game '/DELETEGAME') -eq 0)
  Check 'the folder is gone, read-only files too, nothing is left beside it' (@([IO.Directory]::GetFileSystemEntries($Games)).Count -eq 0)
  Check 'the client of the player is whole' ([IO.File]::ReadAllText((Join-Path $ownClient 'system\l2.exe')) -eq 'the client of the player')
  Check 'whatever is behind another link is whole' ([IO.File]::ReadAllText((Join-Path $elsewhere 'photo.txt')) -eq 'a photo of the player')
  Check 'the settings of the launcher, the shortcuts and the line in "Apps" are gone' (-not [IO.Directory]::Exists($DataDir) -and ((Get-ShortcutTarget $DesktopDir) -eq '') -and ($null -eq (Get-RegValue 'UninstallString')))

  "The way Windows runs it: from the folder of the game itself"
  $game = New-GamePath
  [void](Install $One $game)
  Check 'the answer is 0' ((Invoke-Exe (Join-Path $game 'l2sp-uninstall.exe') '/S /DELETEGAME') -eq 0)
  $until = [DateTime]::UtcNow.AddSeconds(30)
  while (([DateTime]::UtcNow -lt $until) -and ((@([IO.Directory]::GetFileSystemEntries($Games)).Count -gt 0) -or ($null -ne (Get-RegValue 'UninstallString')))) { Start-Sleep -Milliseconds 200 }
  Check 'the folder is gone' ((@([IO.Directory]::GetFileSystemEntries($Games)).Count -eq 0) -and ($null -eq (Get-RegValue 'UninstallString')))

  "The folder of the project was there before"
  $game = New-GamePath
  New-OwnProject $game
  $before = Get-Tree $game
  Check 'the answer is 0' ((Install $One $game) -eq 0)
  $added = @(Compare-Object ($before -split "`n") ((Get-Tree $game) -split "`n") | ForEach-Object { ($_.InputObject -split '\|')[0] } | Sort-Object)
  Check 'only the launcher and the uninstaller are added' (($added -join ' ') -eq 'l2sp-launcher.exe l2sp-uninstall.exe')
  Check 'it is not ours to delete: the answer is 3' ((Uninstall $game '/DELETEGAME') -eq 3)
  Check 'and everything stays' ([IO.File]::Exists((Join-Path $game 'server\world.txt')) -and [IO.File]::Exists((Join-Path $game 'l2sp-launcher.exe')))
  Check 'the launcher alone is removed' (((Uninstall $game) -eq 0) -and ((Get-Tree $game) -eq $before))

  "A copy of the game folder"
  $game = New-GamePath
  [void](Install $One $game)
  $copyDir = New-GamePath
  Copy-Item -LiteralPath $game -Destination $copyDir -Recurse
  Check 'the setup has not made the copy: the answer is 3' ((Uninstall $copyDir '/DELETEGAME') -eq 3)
  Check 'the copy stays whole' ((Get-Tree $copyDir) -eq (Get-Tree $game))
  Check 'the launcher of the copy is removed, the shortcuts of the first game stay' (((Uninstall $copyDir) -eq 0) -and ((Get-ShortcutTarget $DesktopDir) -eq "$game\l2sp-launcher.exe") -and ((Get-RegValue 'InstallLocation') -eq $game))

  "The launcher runs"
  $held = [IO.File]::Open((Join-Path $game 'l2sp-launcher.exe'), 'Open', 'Read', 'Read')
  $before = Get-Tree $game
  Check 'the setup: the answer is 4, nothing is changed' (((Install $Two $game) -eq 4) -and ((Get-Tree $game) -eq $before))
  Check 'the uninstaller: the answer is 4, nothing is changed' (((Uninstall $game) -eq 4) -and ((Get-Tree $game) -eq $before))
  Check 'the uninstaller with the game: the same' (((Uninstall $game '/DELETEGAME') -eq 4) -and ((Get-Tree $game) -eq $before))
  $held.Dispose()

  "A launcher of another version is there"
  $LauncherOfBeta = Join-Path $TempRoot 'launcher_beta2.exe'
  $LauncherOfMain = Join-Path $TempRoot 'launcher_main.exe'
  New-Launcher $LauncherOfBeta '1.2.3-beta.2'
  New-Launcher $LauncherOfMain '1.2.3'
  $ofBeta = Build-Setup 'v_beta2' $LauncherOfBeta -Version '1.2.3-beta.2'
  $ofMain = Build-Setup 'v_main' $LauncherOfMain -Version '1.2.3'
  foreach ($there in '1.2.3-beta.3', '1.2.3-beta.10', '1.2.3', '1.2.4-beta.1', '1.2.10', '1.10.0', '2.0.0-beta.1', '10.0.0') {
    $game = New-GameWith $there
    $before = Get-Tree $game
    Check "1.2.3-beta.2 over $($there): 5, nothing is changed" (((Install $ofBeta $game) -eq 5) -and ((Get-Tree $game) -eq $before))
  }
  foreach ($there in '1.2.3-beta.2', '1.2.3-beta.1', '1.2.2', '1.2.2-beta.30', '1.1.9', '0.10.10') {
    $game = New-GameWith $there
    Check "1.2.3-beta.2 over $($there): put" (((Install $ofBeta $game) -eq 0) -and ((Get-FileHash -LiteralPath (Join-Path $game 'l2sp-launcher.exe')).Hash -eq (Get-FileHash -LiteralPath $LauncherOfBeta).Hash))
  }
  foreach ($there in '9.9.9.9', '9.9', '9.9.9-rc.1', '9.9.9-beta', '9.9.9-beta.x', 'v9.9.9', '9.9.9 (2026.01.02)', '9..9.9', '9999999999.0.0', ' ') {
    $game = New-GameWith $there
    Check "a number that is not ours ('$there') stops nothing" ((Install $ofBeta $game) -eq 0)
  }
  $game = New-GameWith '1.2.3-beta.10'
  Check '1.2.3 over 1.2.3-beta.10: put, the release is above its trial versions' ((Install $ofMain $game) -eq 0)
  $game = New-GameWith '1.2.4-beta.1'
  Check '1.2.3 over 1.2.4-beta.1: 5' ((Install $ofMain $game) -eq 5)
  $game = New-GamePath
  [void](Install $ofMain $game)
  Add-World $game
  $before = Get-Tree $game
  Check 'the real way: the newer one put by its setup, the older one refused' (((Install $ofBeta $game) -eq 5) -and ((Get-Tree $game) -eq $before) -and ((Get-RegValue 'DisplayVersion') -eq '1.2.3'))
  Check 'the newer one is removed first - the older one is put, the world stays' (((Uninstall $game) -eq 0) -and ((Install $ofBeta $game) -eq 0) -and ((Get-RegValue 'DisplayVersion') -eq '1.2.3-beta.2') -and ([IO.File]::ReadAllText((Join-Path $game 'server\game\world.txt')) -eq 'a world'))
  Check 'both texts of the refusal name the two versions' (@([regex]::Matches([IO.File]::ReadAllText((Join-Path $InstallerDir 'words.nsh'), [Text.Encoding]::UTF8), '(?m)^LangString Older .+\$LauncherWas.+\$\{VERSION\}')).Count -eq 2)

  "Other folders"
  $game = New-GamePath
  [void][IO.Directory]::CreateDirectory($game)
  Check 'an empty folder will do' (((Install $One $game) -eq 0) -and [IO.File]::Exists((Join-Path $game 'setup\01_setup.ps1')))
  $game = New-GamePath
  New-Text (Join-Path $game 'photo.txt') 'a photo'
  $before = Get-Tree $game
  Check 'a folder with other files: 3, nothing is put there' (((Install $One $game) -eq 3) -and ((Get-Tree $game) -eq $before))
  $game = New-GamePath
  New-Text $game 'a file'
  Check 'a file instead of a folder: 3' (((Install $One $game) -eq 3) -and ([IO.File]::ReadAllText($game) -eq 'a file'))
  $game = New-GamePath
  New-Text (Join-Path $game $Unfinished) 'stopped'
  New-Text (Join-Path $game 'setup\01_setup.ps1') 'half of the st'
  Check 'a stopped setup is done anew' (((Install $One $game) -eq 0) -and ([IO.File]::ReadAllText((Join-Path $game 'setup\01_setup.ps1')) -eq 'step 01 of the setup') -and -not [IO.File]::Exists((Join-Path $game $Unfinished)))
  $game = New-GamePath
  New-Text (Join-Path $game $Unfinished) 'stopped'
  New-Text (Join-Path $game 'VERSION') 'held'
  $held = [IO.File]::Open((Join-Path $game 'VERSION'), 'Open', 'Read', 'Read')
  Check 'a file cannot be written: 2, the mark stays' (((Install $One $game) -eq 2) -and [IO.File]::Exists((Join-Path $game $Unfinished)) -and -not [IO.File]::Exists((Join-Path $game 'l2sp-launcher.exe')))
  $held.Dispose()
  Check 'the next try is good' (((Install $One $game) -eq 0) -and -not [IO.File]::Exists((Join-Path $game $Unfinished)))
  $game = New-GamePath
  New-OwnProject $game
  Check '"Browse" put its own folder after the game: the game is taken' (((Install $One "$game\L2SinglePlayer") -eq 0) -and [IO.File]::Exists((Join-Path $game 'l2sp-launcher.exe')) -and -not [IO.Directory]::Exists("$game\L2SinglePlayer"))
  $game = New-GamePath
  Check 'a slash at the end does not matter' (((Install $One "$game\") -eq 0) -and ((Get-RegValue 'InstallLocation') -eq $game))

  "Paths that do not fit: 3, and no folder appears"
  $cyrillic = -join @([char]0x0438, [char]0x0433, [char]0x0440, [char]0x0430)
  $bad = [ordered]@{
    'a space' = "$Games\my game"; 'a Russian letter' = "$Games\$cyrillic"; 'a letter with a mark' = "$Games\caf$([char]0xE9)"
    'an exclamation sign' = "$Games\game!"; 'a percent sign' = "$Games\ga%me"; 'brackets' = "$Games\game(1)"; 'an ampersand' = "$Games\a&b"
    'two dots' = "$Games\x\..\y"; 'a dot at the end' = "$Games\game."; 'two slashes' = "$Games\a\\b"
    'more than 80 characters' = "$Games\" + ('a' * (81 - $Games.Length - 1)); 'the disk itself' = "$($TempRoot.Substring(0, 3))"
    'a network folder' = '\\localhost\C$\l2sp_se_never'; 'the folder of Windows' = "$env:WINDIR\l2sp_se_never"; 'no such disk' = '1:\l2sp'
  }
  $before = Get-Tree $Games
  $keyBefore = Get-RegValue 'InstallLocation'
  $defaultWas = [IO.Directory]::Exists('C:\L2SinglePlayer')
  foreach ($name in $bad.Keys) {
    $answer = Install $One $bad[$name]
    Check "$name" (($answer -eq 3) -and ((Get-Tree $Games) -eq $before))
  }
  Check 'none of them became the game of Windows, and the default folder was not touched' (([IO.Directory]::Exists('C:\L2SinglePlayer') -eq $defaultWas) -and ((Get-RegValue 'InstallLocation') -eq $keyBefore))
  $longest = "$Games\" + ('a' * (80 - $Games.Length - 1))
  Check '80 characters still fit, and the folder is deleted later' (((Install $One $longest) -eq 0) -and ((Uninstall $longest '/DELETEGAME') -eq 0) -and -not [IO.Directory]::Exists($longest))

  "WebView2 cannot be put"
  [Microsoft.Win32.Registry]::CurrentUser.DeleteSubKeyTree($WebViewKey, $false)
  New-Text (Join-Path $TempRoot 'webview_fails.txt') 'yes'
  $game = New-GamePath
  Check 'the game is there all the same, the answer is 0' (((Install $One $game) -eq 0) -and [IO.File]::Exists((Join-Path $game 'l2sp-launcher.exe')))
  [IO.File]::Delete((Join-Path $TempRoot 'webview_fails.txt'))
  Check 'the next run puts it' (((Install $One $game) -eq 0) -and ($null -ne [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey($WebViewKey)))

  "The words"
  $words = [IO.File]::ReadAllText((Join-Path $InstallerDir 'words.nsh'), [Text.Encoding]::UTF8)
  $script1 = [IO.File]::ReadAllText((Join-Path $InstallerDir 'setup.nsi'), [Text.Encoding]::UTF8)
  $ru = @([regex]::Matches($words, '(?m)^LangString (\w+) \$\{LANG_RUSSIAN\} "(.+)"\r?$') | ForEach-Object { $_.Groups[1].Value })
  $en = @([regex]::Matches($words, '(?m)^LangString (\w+) \$\{LANG_ENGLISH\} "(.+)"\r?$') | ForEach-Object { $_.Groups[1].Value })
  Check "every text is in both languages ($($ru.Count))" (($ru.Count -gt 20) -and (($ru -join ' ') -eq ($en -join ' ')) -and (@($ru | Sort-Object -Unique).Count -eq $ru.Count))
  Check 'every text is used, and nothing is used without a text' ((@($ru | Where-Object { $script1 -notmatch ('\$\(' + $_ + '\)') }).Count -eq 0) -and (@([regex]::Matches($script1, '\$\((\w+)\)') | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -notin $ru }).Count -eq 0))
  $russianInEnglish = @([regex]::Matches($words, '(?m)^LangString \w+ \$\{LANG_ENGLISH\} "(.+)"\r?$') | Where-Object { $_.Groups[1].Value -match '[\u0400-\u04FF]' })
  Check 'no Russian letters in the English texts, none at all in setup.nsi' (($russianInEnglish.Count -eq 0) -and ($script1 -notmatch '[\u0400-\u04FF]'))
  Check 'the folder is asked about twice before it is deleted, "No" is the first answer' ($script1 -match 'MB_YESNO\|MB_ICONEXCLAMATION\|MB_DEFBUTTON2 "\$\(UnSure\)"')

  "Rules taken back (each check must fail on its mutant)"
  $source = $script1
  function New-Mutant {
    param([string]$From, [string]$To)
    $parts = $source.Split([string[]]@($From), [StringSplitOptions]::None)
    if ($parts.Count -ne 2) { throw "the text of a mutant is found $($parts.Count - 1) times: $From" }
    return ($parts[0] + $To + $parts[1])
  }
  $mutant = Build-Setup 'm1' $LauncherOne (New-Mutant '${If} $R0 == $INSTDIR
  ${AndIf} $R3 > 3'.Replace("`r", '').Replace("`n", $(if ($source.Contains("`r`n")) { "`r`n" } else { "`n" })) '${If} $R3 > 3')
  $game = New-GamePath
  New-OwnProject $game
  [void](Install $mutant $game)
  Check 'without the record a folder that was there before would be deleted' (((Uninstall $game '/DELETEGAME') -eq 0) -and -not [IO.Directory]::Exists($game))
  $mutant = Build-Setup 'm2' $LauncherOne (New-Mutant 'StrCpy $Mode "launcher"' 'StrCpy $Mode "new"')
  $game = New-GamePath
  New-OwnProject $game
  [void](Install $mutant $game)
  Check 'without the "launcher only" way the files of the player would be written over' ([IO.File]::ReadAllText((Join-Path $game 'setup\01_setup.ps1')) -ne 'the step of the player')
  $mutant = Build-Setup 'm3' $LauncherOne (New-Mutant 'StrCpy $Refusal "$(NotEmpty)"
          Return'.Replace("`r", '').Replace("`n", $(if ($source.Contains("`r`n")) { "`r`n" } else { "`n" })) 'Nop')
  $game = New-GamePath
  New-Text (Join-Path $game 'photo.txt') 'a photo'
  Check 'without the check of the folder the game would be put among other files' ((Install $mutant $game) -eq 0)
  $mutant = Build-Setup 'm4' $LauncherOfBeta (New-Mutant 'Call IsOlderThanThere' 'StrCpy $R1 0')
  Check 'without the check of the version the older launcher would be put over the newer one' ((Install $mutant (New-GameWith '1.2.3')) -eq 0)
  $mutant = Build-Setup 'm5' $LauncherOfBeta (New-Mutant 'StrCpy $R3 "999999999"' 'StrCpy $R3 "0"')
  Check 'without the high number of a release its trial version would be put over it' ((Install $mutant (New-GameWith '1.2.3')) -eq 0)
} catch {
  $script:Checks++
  $script:Failed++
  "  FAIL  the harness stopped: $($_.Exception.Message) (line $($_.InvocationInfo.ScriptLineNumber))"
} finally {
  if ($held) { $held.Dispose() }
  foreach ($key in @($RegKey, $WebViewKey)) { [Microsoft.Win32.Registry]::CurrentUser.DeleteSubKeyTree($key, $false) }
  # Links first: whatever is behind them is not of this run.
  if ([IO.Directory]::Exists($TempRoot)) {
    foreach ($link in @(Get-ChildItem -LiteralPath $TempRoot -Directory -Filter 'installer_*' | ForEach-Object { Join-Path $_.FullName 'launcher\prototype\.cache' })) {
      if ([IO.Directory]::Exists($link)) { [IO.Directory]::Delete($link, $false) }
    }
    & "$env:SystemRoot\System32\cmd.exe" /d /c "rd /s /q `"$TempRoot`""
  }
}
if ([IO.Directory]::Exists($TempRoot)) { "NOTE: $TempRoot could not be removed" }
"Time: $([int]$Watch.Elapsed.TotalSeconds) s"
if ($script:Failed -gt 0) { "SETUP EXE TEST FAILED ($($script:Failed) of $($script:Checks))"; exit 1 }
"SETUP EXE TEST ALL OK ($($script:Checks))"
exit 0
