# Builds setup.exe of L2 Single Player (ADR-2017): the files of the project at the current commit and the launcher in one file.
#  - The files are taken from git (git archive HEAD), so nothing of this computer gets in: no world, no logs, no settings. The tree must
#    be clean, and the launcher must be built after its last change - otherwise the setup would carry another launcher than its sources.
#  - The number of the launcher (tauri.conf.json) is the one inside the built launcher, and launcher\app\whats_new.json tells the player
#    what is new in it (ADR-2018). The same words are written beside setup.exe: the text of the page on GitHub.
#  - NSIS and the small WebView2 setup of Microsoft are not downloaded here: the script checks the files put into the cache once
#    (launcher\prototype\.cache, outside git) and says where they come from.
#  - Warnings of makensis stop the build.
# -PayloadDir, -LauncherExe, -WebViewExe, -Define: for tools\setup_test\SetupExeTest.ps1 only - a small setup with a registry key and
# folders of its own.
# Result: setup.exe, launcher-v<number>.md beside it; the last line SETUP EXE BUILT: <file> (<bytes> bytes, SHA-256 <sum>) (exit 0) or SETUP EXE FAILED: <reason> (exit 1).
# Run: powershell -NoProfile -ExecutionPolicy Bypass -File launcher\app\installer\build_setup.ps1
param(
  [string]$Out = '',
  [string]$PayloadDir = '',
  [string]$LauncherExe = '',
  [string]$WebViewExe = '',
  [string[]]$Define = @()
)
$ErrorActionPreference = 'Stop'
$AppDir = Split-Path -Parent $PSScriptRoot
$ProjectRoot = Split-Path -Parent (Split-Path -Parent $AppDir)
$CacheDir = Join-Path $ProjectRoot 'launcher\prototype\.cache'
$TauriDir = Join-Path $AppDir 'src-tauri'
$NsisZip = Join-Path $CacheDir 'nsis\nsis-3.13.zip'
$NsisZipSum = 'BA63DFFC4410EE89193E1CB5A41989991BD77C61068DA17E3156D136B7B0B3D8'
$NsisFrom = 'https://github.com/tauri-apps/binary-releases/releases/download/nsis-3.13/nsis-3.13.zip'
$MakeNsis = Join-Path $CacheDir 'nsis\nsis-3.13\makensis.exe'
$WebViewFrom = 'https://go.microsoft.com/fwlink/p/?LinkId=2124703'
$TempDir = ''
# "What is new" in Russian; this file has English letters only.
$WhatsNewTitle = @{ ru = (-join [char[]](0x427, 0x442, 0x43E, 0x20, 0x43D, 0x43E, 0x432, 0x43E, 0x433, 0x43E)); en = 'What is new' }

function Stop-Build {
  param([string]$Reason)
  throw [InvalidOperationException]$Reason
}

# The output of git; a failure is the end of the build.
function Get-GitLines {
  param([string[]]$GitArgs)
  $lines = @(& git -C $ProjectRoot @GitArgs)
  if ($LASTEXITCODE -ne 0) { Stop-Build "git $($GitArgs[0]) answered with code $LASTEXITCODE" }
  return $lines
}

# What is new in this version, the lines of the page on GitHub: Russian first.
function Get-WhatsNew {
  param([string]$Version)
  $path = Join-Path $AppDir 'whats_new.json'
  if (-not [IO.File]::Exists($path)) { Stop-Build "there is no $path" }
  $list = [IO.File]::ReadAllText($path, [Text.Encoding]::UTF8) | ConvertFrom-Json
  $own = @($list | Where-Object { $_.version -ceq $Version })
  if ($own.Count -ne 1) { Stop-Build "whats_new.json has $($own.Count) entries for $Version instead of one: write what is new for the player" }
  $rows = @()
  foreach ($lang in 'ru', 'en') {
    $lines = @($own[0].$lang | Where-Object { "$_".Trim() })
    if ($lines.Count -eq 0) { Stop-Build "whats_new.json says nothing about $Version in '$lang'" }
    if ($rows) { $rows += '' }
    $rows += "## $($WhatsNewTitle[$lang])", ''
    $rows += $lines | ForEach-Object { "- $_" }
  }
  return $rows
}

try {
  if (-not [IO.File]::Exists($MakeNsis)) { Stop-Build "there is no $MakeNsis - unpack nsis-3.13.zip there ($NsisFrom)" }
  if (-not [IO.File]::Exists($NsisZip)) { Stop-Build "there is no $NsisZip ($NsisFrom)" }
  $zipSum = (Get-FileHash -LiteralPath $NsisZip -Algorithm SHA256).Hash
  if ($zipSum -ne $NsisZipSum) { Stop-Build "$NsisZip is not NSIS 3.13: SHA-256 $zipSum" }
  $version = (Get-Content -LiteralPath (Join-Path $TauriDir 'tauri.conf.json') -Raw -Encoding UTF8 | ConvertFrom-Json).version
  # main gets 0.1.0, stage gets 0.1.0-beta.1 (30.12): the launcher itself looks for these two kinds only.
  if ($version -notmatch '^\d+\.\d+\.\d+(-beta\.[1-9]\d*)?$') { Stop-Build "the version of the launcher is '$version' in tauri.conf.json" }
  $news = @(Get-WhatsNew $version)
  $projectVersion = ([IO.File]::ReadAllText((Join-Path $ProjectRoot 'VERSION'))).Trim()

  if (-not $WebViewExe) {
    $WebViewExe = Join-Path $CacheDir 'webview2\MicrosoftEdgeWebview2Setup.exe'
    if (-not [IO.File]::Exists($WebViewExe)) { Stop-Build "there is no $WebViewExe ($WebViewFrom)" }
    # Microsoft renews this file under the same address, so its signature is checked, not a sum.
    $sign = Get-AuthenticodeSignature -LiteralPath $WebViewExe
    if (($sign.Status -ne 'Valid') -or ($sign.SignerCertificate.Subject -notmatch '(^|, )O=Microsoft Corporation(,|$)')) {
      Stop-Build "$WebViewExe is not signed by Microsoft ($($sign.Status))"
    }
  }
  if (-not $LauncherExe) {
    $LauncherExe = Join-Path $TauriDir 'target\release\l2sp-launcher.exe'
    if (-not [IO.File]::Exists($LauncherExe)) { Stop-Build "there is no $LauncherExe - build the launcher first (launcher\app\README.md)" }
    $builtAt = [IO.File]::GetLastWriteTimeUtc($LauncherExe)
    $sources = @('src', 'src-tauri\src', 'src-tauri\icons', 'src-tauri\capabilities') | ForEach-Object { Join-Path $AppDir $_ } | Where-Object { Test-Path -LiteralPath $_ }
    $newer = @(Get-ChildItem -LiteralPath $sources -Recurse -File | Where-Object { ($_.LastWriteTimeUtc -gt $builtAt) -and ($_.FullName -notmatch '\\src\\tests\\') })
    foreach ($one in @('index.html', 'package.json', 'src-tauri\Cargo.toml', 'src-tauri\Cargo.lock', 'src-tauri\tauri.conf.json', 'src-tauri\build.rs')) {
      $item = Get-Item -LiteralPath (Join-Path $AppDir $one) -ErrorAction SilentlyContinue
      if ($item -and ($item.LastWriteTimeUtc -gt $builtAt)) { $newer += $item }
    }
    if ($newer.Count -gt 0) { Stop-Build "the launcher was built before $($newer.Count) of its files were changed, $($newer[0].Name) is one of them: build it again" }
    $inside = (Get-Item -LiteralPath $LauncherExe).VersionInfo.ProductVersion
    if ($inside -cne $version) { Stop-Build "the built launcher is $inside, and tauri.conf.json says $($version): build it again" }
  }
  $LauncherExe = [IO.Path]::GetFullPath($LauncherExe)
  $WebViewExe = [IO.Path]::GetFullPath($WebViewExe)

  if (-not $PayloadDir) {
    $changed = @(Get-GitLines @('status', '--porcelain'))
    if ($changed.Count -gt 0) { Stop-Build "the tree has $($changed.Count) change(s) outside a commit, the first one: $($changed[0].Trim())" }
    $commit = @(Get-GitLines @('rev-parse', 'HEAD'))[0]
    $TempDir = Join-Path ([IO.Path]::GetTempPath()) ('l2sp_exe_' + [Guid]::NewGuid().ToString('N').Substring(0, 8))
    $PayloadDir = Join-Path $TempDir 'files'
    [void][IO.Directory]::CreateDirectory($PayloadDir)
    $archive = Join-Path $TempDir 'files.zip'
    [void](Get-GitLines @('archive', '--format=zip', "--output=$archive", 'HEAD'))
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($archive, $PayloadDir)
    $files = @([IO.Directory]::GetFiles($PayloadDir, '*', [IO.SearchOption]::AllDirectories))
    if (-not [IO.File]::Exists((Join-Path $PayloadDir 'setup\01_setup.ps1'))) { Stop-Build 'the archive of git has no setup\01_setup.ps1' }
    $longest = ($files | ForEach-Object { $_.Length - $PayloadDir.Length - 1 } | Measure-Object -Maximum).Maximum
    "  Project: $projectVersion, commit $commit, $($files.Count) files, the longest name has $longest characters."
  }
  $PayloadDir = [IO.Path]::GetFullPath($PayloadDir).TrimEnd('\')
  if (-not $Out) { $Out = Join-Path $PSScriptRoot 'out\L2SinglePlayer-setup.exe' }
  $Out = [IO.Path]::GetFullPath($Out)
  [void][IO.Directory]::CreateDirectory((Split-Path -Parent $Out))
  if ([IO.File]::Exists($Out)) { [IO.File]::Delete($Out) }

  $flags = @('/V2', '/WX', '/INPUTCHARSET', 'UTF8', "/DVERSION=$version", "/DPROJECT_VERSION=$projectVersion", "/DOUT=$Out",
    "/DICON=$(Join-Path $TauriDir 'icons\icon.ico')", "/DPAYLOAD=$PayloadDir", "/DLAUNCHER=$LauncherExe", "/DWEBVIEW=$WebViewExe")
  foreach ($pair in $Define) { $flags += "/D$pair" }
  $flags += (Join-Path $PSScriptRoot 'setup.nsi')
  & $MakeNsis @flags
  if ($LASTEXITCODE -ne 0) { Stop-Build "makensis answered with code $LASTEXITCODE" }
  if (-not [IO.File]::Exists($Out)) { Stop-Build "makensis has not written $Out" }
  $sum = (Get-FileHash -LiteralPath $Out -Algorithm SHA256).Hash
  $page = Join-Path (Split-Path -Parent $Out) "launcher-v$version.md"
  [IO.File]::WriteAllText($page, (($news + @('', "SHA-256 (L2SinglePlayer-setup.exe): ``$sum``", '')) -join "`n"))
  "  The text of the page on GitHub: $page"
  "SETUP EXE BUILT: $Out ($((Get-Item -LiteralPath $Out).Length) bytes, SHA-256 $sum)"
  $code = 0
} catch {
  "SETUP EXE FAILED: $($_.Exception.Message)"
  $code = 1
} finally {
  if ($TempDir -and [IO.Directory]::Exists($TempDir)) { [IO.Directory]::Delete($TempDir, $true) }
}
exit $code
