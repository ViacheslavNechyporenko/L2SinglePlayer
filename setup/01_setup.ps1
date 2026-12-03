# Step 01: portable JDK 27 + Apache Ant, sparse clone of L2J Mobius (C6 Interlude only), build.
# Installs nothing system-wide: everything goes to L2_Bot_Build\tools. No admin rights needed.
# Does not touch global git config, MySQL or any passwords.
# 'Continue': in Windows PowerShell 5.1 stderr of native tools (git, java) would otherwise abort the script.
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

try {
$Root  = Split-Path -Parent $PSScriptRoot          # ...\L2_Bot_Build
$Tools = Join-Path $Root 'tools'
$Repo  = Join-Path $Root 'L2J_Mobius'
New-Item -ItemType Directory -Force -Path $Tools | Out-Null
function Step($t) { "`n===== $t ===== $(Get-Date -Format 'HH:mm:ss')" }
# Native tools run through cmd so their stderr never becomes a PowerShell error record.
function Run($cmdline) { cmd /c "$cmdline 2>&1"; $script:rc = $LASTEXITCODE }

# ---------- 0. What would stop the install later - said now, before anything is downloaded ----------
# 30.11 (a user's log): no git on the PC - JDK and Ant were downloaded, then "'git' is not recognized" and a bare
# "git clone failed with exit code 1"; the project sat in "C:\Program Files (x86)\Lineage 2\..." - a path with spaces in a
# protected folder, while the README asks for a plain path.
Step "Checks"
$problems = @()
if ($Root -match '\s') { $problems += "The project folder has a space in its path: `"$Root`". Move the whole folder to a plain path, for example C:\L2SinglePlayer or D:\L2Offline." }
if ($Root -match '[^\x00-\x7F]') { $problems += "The project folder has non-English letters in its path: `"$Root`". Move it to a path of English letters only." }
if ($Root -match '(?i)\\Program Files') { $problems += "The project folder is inside Program Files - Windows protects it. Move it out, for example to C:\L2SinglePlayer." }
cmd /c "git --version >nul 2>&1"
if ($LASTEXITCODE -ne 0) { $problems += "Git is not installed (the server core is downloaded with it). Install Git for Windows from https://git-scm.com/download/win with the default options, then run this step again." }
if ($problems.Count -gt 0) {
  $problems | ForEach-Object { "  - $_" }
  throw "the install cannot go on: $($problems.Count) problem(s) above - fix them and run this step again. Nothing was downloaded."
}
"  git: " + (cmd /c "git --version 2>&1")
"  folder: $Root"

# ---------- 1. JDK 27 (portable, Eclipse Temurin early-access; Mobius build.xml requires source=27) ----------
Step "JDK 27"
$Jdk = Get-ChildItem $Tools -Directory -Filter 'jdk-27*' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $Jdk) {
  $zip = Join-Path $Tools 'jdk27.zip'
  "Downloading Temurin JDK 27 (early access)..."
  try {
    Invoke-WebRequest -ErrorAction Stop 'https://api.adoptium.net/v3/binary/latest/27/ga/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $zip
    "Got GA build."
  } catch {
    Invoke-WebRequest -ErrorAction Stop 'https://api.adoptium.net/v3/binary/latest/27/ea/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $zip
    "Got EA build."
  }
  Expand-Archive -ErrorAction Stop $zip -DestinationPath $Tools -Force
  Remove-Item $zip
  $Jdk = Get-ChildItem $Tools -Directory -Filter 'jdk-27*' | Select-Object -First 1
  if (-not $Jdk) { "Folders in tools:"; Get-ChildItem $Tools -Directory | Select-Object -ExpandProperty Name; throw "JDK 27 folder not found after unpacking" }
}
$env:JAVA_HOME = $Jdk.FullName
$env:PATH = "$($Jdk.FullName)\bin;$env:PATH"
Run 'java -version'

# ---------- 2. Apache Ant (portable) ----------
Step "Apache Ant"
$AntVer = '1.10.15'
$Ant = Join-Path $Tools "apache-ant-$AntVer"
if (-not (Test-Path $Ant)) {
  $zip = Join-Path $Tools 'ant.zip'
  "Downloading Ant $AntVer..."
  Invoke-WebRequest -ErrorAction Stop "https://archive.apache.org/dist/ant/binaries/apache-ant-$AntVer-bin.zip" -OutFile $zip
  Expand-Archive -ErrorAction Stop $zip -DestinationPath $Tools -Force
  Remove-Item $zip
}
$env:ANT_HOME = $Ant
$env:PATH = "$Ant\bin;$env:PATH"
Run 'ant -version'

# ---------- 3. Sparse clone of L2J Mobius ----------
Step "git clone (sparse, C6 Interlude only)"
if (-not (Test-Path (Join-Path $Repo '.git'))) {
  Run "git clone --depth 1 --filter=blob:none --sparse https://gitlab.com/MobiusDevelopment/L2J_Mobius.git `"$Repo`""
  if ($rc -ne 0) { throw "git clone failed with exit code $rc" }
}
Push-Location $Repo
"Top-level folders in repository:"
$dirs = cmd /c "git ls-tree -d --name-only HEAD"
$dirs
$C6 = $dirs | Where-Object { $_ -match 'Interlude' -and $_ -notmatch 'Classic' } | Select-Object -First 1
if (-not $C6) { throw "Interlude folder not found in repository - see list above." }
"Selected chronicle folder: $C6"
Run "git sparse-checkout set `"$C6`""
# Repo-local identity only (home account). Global config is never touched.
Run 'git config --local user.name L2SinglePlayer'
Run 'git config --local user.email l2singleplayer@users.noreply.github.com'
"HEAD commit: " + (cmd /c "git log -1 --format=%h_%cd --date=short")
Pop-Location

# ---------- 4. Build ----------
Step "ant build"
$C6Path = Join-Path $Repo $C6
"Build files in ${C6Path}:"
Get-ChildItem $C6Path -Filter 'build*.xml' | Select-Object -ExpandProperty Name
Push-Location $C6Path
$buildStart = (Get-Date).AddSeconds(-1)
$out = Run 'ant -f build.xml'
$out | Select-Object -Last 60
"ant exit code: $rc"
Pop-Location
"Build output:"
Get-ChildItem $C6Path -Recurse -Include *.zip -ErrorAction SilentlyContinue | Select-Object FullName, @{n='MB';e={[math]::Round($_.Length/1MB,1)}} | Format-Table -AutoSize | Out-String
# 02.12 (quiz): a failed Ant build is a failed step - the same checks as step 09 (exit code, then the build zip it deploys from).
if ($rc -ne 0) { throw "Ant build failed ($rc)" }
$zipPath = Join-Path $Repo 'build\L2J_Mobius_CT_0_Interlude.zip'
if (-not (Test-Path -LiteralPath $zipPath)) { throw "Ant build gave no $zipPath" }
# Review 02.12: step 01 does not delete an old zip first (step 09 does) - the zip must be written by this build.
if ((Get-Item -LiteralPath $zipPath).LastWriteTime -lt $buildStart) { throw "Ant build did not write $zipPath - the one there is from an earlier build" }

"`nSETUP 01 FINISHED"
} catch {
  "`nSETUP 01 FAILED: $($_.Exception.Message)"
  $_.ScriptStackTrace
  exit 1
}
