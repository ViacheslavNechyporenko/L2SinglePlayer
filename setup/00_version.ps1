# The version of the project (ADR-0025, stage 0a; owner's quiz 04.12): the file VERSION in the project folder - one line
# yyyy.MM.dd or yyyy.MM.dd.N (N = 2..999, the next merge into dev on the same day), ASCII, no BOM, CRLF. ".1" is read as no suffix
# and never written. Dot-sourced by tools\version_bump.ps1 and the harness tools\setup_test\VersionTest.ps1 - only functions here, no
# top-level code; git only through Invoke-L2VersionGit of this file.
#  - Read-L2Version -Text: the first line of a text (BOM and spaces cut) - @{ Valid; Text; Year; Month; Day; N }; N = 1 without a
#    suffix; Text - the number as it is written (no ".1"), or the line read when it is not a number. Never throws;
#  - Compare-L2Version -A -B: -1 / 0 / 1 by the four integers (year, month, day, N) - ".10" is above ".9"; not a number (or $null) is
#    below every number;
#  - Get-L2NextVersion -Current -Today: the number of the next merge into dev - today without a suffix when there is no base or today is
#    later than its day, else the day of the base with N + 1 (the same day, or the clock behind it);
#  - Get-L2VersionAt -RootDir -Rev: VERSION of a commit (no -Rev - the file on disk) - @{ State; Version }: present (Version - the
#    number), missing (no file - "before the versions", below every number), bad (a file, not a number; Version - what was read),
#    unknown (no git, no such revision, git failed);
#  - Format-L2Version, Invoke-L2VersionGit: the helpers.

# The text of a number: yyyy.MM.dd, and .N when N is above 1.
function Format-L2Version {
  param([int]$Year, [int]$Month, [int]$Day, [int]$N)
  $text = '{0:D4}.{1:D2}.{2:D2}' -f $Year, $Month, $Day
  if ($N -gt 1) { $text += ".$N" }
  return $text
}

# The number in the first line of a text (a string, or the lines of a file - the first one is read). Never throws.
function Read-L2Version {
  param($Text)
  $first = $Text
  if ($Text -is [array]) {
    if ($Text.Length -eq 0) { $first = $null } else { $first = $Text[0] }
  }
  $line = ''
  if ($null -ne $first) { $line = ("$first" -split "`r`n|`n|`r", 2)[0].Trim().TrimStart([char]0xFEFF).Trim() }
  $result = @{ Valid = $false; Text = $line; Year = 0; Month = 0; Day = 0; N = 0 }
  if ($line -notmatch '^([0-9]{4})\.([0-9]{2})\.([0-9]{2})(?:\.([1-9][0-9]{0,2}))?$') { return $result }
  $year = [int]$Matches[1]
  $month = [int]$Matches[2]
  $dayOfMonth = [int]$Matches[3]
  $suffix = 1
  if ($Matches[4]) { $suffix = [int]$Matches[4] }
  if (($year -lt 1) -or ($month -lt 1) -or ($month -gt 12)) { return $result }
  if (($dayOfMonth -lt 1) -or ($dayOfMonth -gt [DateTime]::DaysInMonth($year, $month))) { return $result }
  return @{ Valid = $true; Text = (Format-L2Version $year $month $dayOfMonth $suffix); Year = $year; Month = $month; Day = $dayOfMonth; N = $suffix }
}

# -1 / 0 / 1: $A below / equal to / above $B, by the four integers (never as strings). Not a number (or $null) is below every number.
function Compare-L2Version {
  param($A, $B)
  $aValid = ($null -ne $A) -and ($A.Valid -eq $true)
  $bValid = ($null -ne $B) -and ($B.Valid -eq $true)
  if ((-not $aValid) -and (-not $bValid)) { return 0 }
  if (-not $aValid) { return -1 }
  if (-not $bValid) { return 1 }
  foreach ($key in 'Year', 'Month', 'Day', 'N') {
    $left = [int]$A[$key]
    $right = [int]$B[$key]
    if ($left -lt $right) { return -1 }
    if ($left -gt $right) { return 1 }
  }
  return 0
}

# The number of the next merge into dev (a string). $Current - the number of dev (Read-L2Version), or $null - dev has none yet.
# Today later than the day of $Current (or no $Current) - today without a suffix; else (the same day, or the clock behind it) - the day
# of $Current with N + 1 (no suffix - ".2"). ".1" is never written.
function Get-L2NextVersion {
  param($Current, [datetime]$Today = (Get-Date))
  $date = $Today.Date
  $fresh = Format-L2Version $date.Year $date.Month $date.Day 1
  if (($null -eq $Current) -or ($Current.Valid -ne $true)) { return $fresh }
  $baseDate = [DateTime]::new([int]$Current.Year, [int]$Current.Month, [int]$Current.Day)
  if ($date -gt $baseDate) { return $fresh }
  $next = [int]$Current.N + 1
  if ($next -gt 999) { throw "No number after $($Current.Text): N is 999 at most." }
  return (Format-L2Version ([int]$Current.Year) ([int]$Current.Month) ([int]$Current.Day) $next)
}

# git with its output captured: @{ Code; Out; Err } - stderr never becomes a PowerShell error record. No windows, no prompts; git never
# looks above $Dir (GIT_CEILING_DIRECTORIES). $TimeoutMs above 0 - git (with its child processes) is killed after it, Code -1.
# Throws when git is not installed.
function Invoke-L2VersionGit {
  param($Dir, [string[]]$GitArgs, [int]$TimeoutMs = 0)
  $exe = Get-Command git -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $exe) { throw 'Git is not installed.' }
  $parts = @('-c', 'credential.helper=', '-c', 'http.lowSpeedLimit=1000', '-c', 'http.lowSpeedTime=60')
  if ($Dir) { $parts += @('-C', "$Dir") }
  $parts += $GitArgs
  $quoted = foreach ($part in $parts) {
    if (($part -eq '') -or ($part -match '[\s"]')) { '"' + (($part -replace '(\\*)"', '$1$1\"') -replace '(\\+)$', '$1$1') + '"' } else { $part }
  }
  $info = New-Object Diagnostics.ProcessStartInfo
  $info.FileName = $exe.Source
  $info.Arguments = ($quoted -join ' ')
  $info.UseShellExecute = $false
  $info.CreateNoWindow = $true
  $info.RedirectStandardOutput = $true
  $info.RedirectStandardError = $true
  $info.StandardOutputEncoding = [Text.Encoding]::UTF8
  $info.StandardErrorEncoding = [Text.Encoding]::UTF8
  $info.WorkingDirectory = [IO.Path]::GetTempPath()
  $info.EnvironmentVariables['GIT_TERMINAL_PROMPT'] = '0'
  $info.EnvironmentVariables['GCM_INTERACTIVE'] = 'never'
  if ($Dir) {
    $info.WorkingDirectory = "$Dir"
    $above = Split-Path -Parent ([IO.Path]::GetFullPath("$Dir"))
    if ($above) { $info.EnvironmentVariables['GIT_CEILING_DIRECTORIES'] = ($above -replace '\\', '/') }
  }
  $proc = [Diagnostics.Process]::Start($info)
  $errTask = $proc.StandardError.ReadToEndAsync()
  $outTask = $proc.StandardOutput.ReadToEndAsync()
  if (($TimeoutMs -gt 0) -and (-not $proc.WaitForExit($TimeoutMs))) {
    $killer = Join-Path $env:SystemRoot 'System32\taskkill.exe'
    try { Start-Process -FilePath $killer -ArgumentList "/T /F /PID $($proc.Id)" -WindowStyle Hidden -Wait -ErrorAction Stop } catch { }
    try { if (-not $proc.HasExited) { $proc.Kill() } } catch { }
    return @{ Code = -1; Out = ''; Err = "git $($GitArgs -join ' ') did not answer in $([int]($TimeoutMs / 1000)) s" }
  }
  $proc.WaitForExit()
  $result = @{ Code = $proc.ExitCode; Out = "$($outTask.Result)"; Err = "$($errTask.Result)" }
  $proc.Dispose()
  return $result
}

# VERSION of a commit ($Rev - a revision: HEAD, origin/dev, a hash), or of the file on disk in $RootDir (no $Rev). @{ State; Version }:
#   present - Version is the number (Read-L2Version);
#   missing - the commit (or the folder) has no VERSION: "before the versions", below every number; Version $null;
#   bad     - VERSION is there, not a number; Version - what was read (Valid $false);
#   unknown - no git, no such revision, git or the file could not be read; Version $null. Never throws.
function Get-L2VersionAt {
  param($RootDir, $Rev)
  $unknown = @{ State = 'unknown'; Version = $null }
  $content = $null
  if (-not $Rev) {
    $file = Join-Path "$RootDir" 'VERSION'
    try {
      if (-not [IO.File]::Exists($file)) { return @{ State = 'missing'; Version = $null } }
      $content = [IO.File]::ReadAllText($file)
    } catch { return $unknown }
  } else {
    try {
      $commit = Invoke-L2VersionGit $RootDir @('rev-parse', '--verify', '--quiet', "$($Rev)^{commit}")
      if ($commit.Code -ne 0) { return $unknown }
      $there = Invoke-L2VersionGit $RootDir @('cat-file', '-e', "$($Rev):VERSION")
      if ($there.Code -ne 0) { return @{ State = 'missing'; Version = $null } }
      $shown = Invoke-L2VersionGit $RootDir @('show', "$($Rev):VERSION")
      if ($shown.Code -ne 0) { return $unknown }
      $content = $shown.Out
    } catch { return $unknown }
  }
  $read = Read-L2Version $content
  if ($read.Valid) { return @{ State = 'present'; Version = $read } }
  return @{ State = 'bad'; Version = $read }
}
