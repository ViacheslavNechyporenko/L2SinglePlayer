# The bump of VERSION in dev by GitHub (ADR-0025; owner's quiz 04.12): run by the action .github\workflows\version.yml after every
# push into dev (a direct push or a pull request merged with the button). People and agents never write VERSION by hand and never
# run this script with -Push on their PCs.
# The next number: Get-L2NextVersion of setup\00_version.ps1 with the base and today (UTC). The base is the higher of two numbers:
# VERSION of <Remote>/<Branch> (fetched) and VERSION of the commit before the push (-Before: a merged branch may carry an older number,
# or a number that is not a number). The new commit "version: <number>" on top of <Remote>/<Branch> changes only VERSION (one line,
# LF in the repository); it is made by plumbing commands of git with a temporary index - the working tree, its index and VERSION on
# disk are never touched. Pushed without force; rejected (dev moved on) - fetched and counted again, up to -Tries times. The action
# pushes with a deploy key (ADR-0102: dev takes only approved pull requests, the key is let through), and a push made with a key
# starts the action again - so when -Pushed is the tip of dev and a bump commit itself, there is nothing to do; the same when dev is
# already a bump commit above -Pushed (an action of a later push did it).
#   -Before <sha>   the tip of dev before the push (github.event.before); empty or 40 zeros - none;
#   -Pushed <sha>   the pushed tip (github.sha); empty - none;
#   -Remote origin -Branch dev;  -Push  commit and push (else a dry run: the number is printed, nothing written, nothing pushed);
#   -NoFetch  no git fetch (only for a dry run without the network);  -Tries 5  attempts of the push;
#   -Today yyyy-MM-dd  the date (tests; else today by UTC);  -Name / -Email  the author of the commit (github-actions[bot]).
# Exit code: 0 - pushed, nothing to do, or a dry run; 1 - nothing pushed (fetch failed, no such branch, VERSION of dev is not a number
# and there is no number before the push, git failed, every push rejected).
# Run (a dry run): powershell -NoProfile -ExecutionPolicy Bypass -File tools\version_bump.ps1
# Run (the action): powershell -NoProfile -ExecutionPolicy Bypass -File tools\version_bump.ps1 -Before <sha> -Pushed <sha> -Push
param(
  [string]$Before = '',
  [string]$Pushed = '',
  [string]$Remote = 'origin',
  [string]$Branch = 'dev',
  [switch]$Push,
  [switch]$NoFetch,
  [int]$Tries = 5,
  [string]$Today = '',
  [string]$Name = 'github-actions[bot]',
  [string]$Email = '41898282+github-actions[bot]@users.noreply.github.com'
)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$Zeros = '0000000000000000000000000000000000000000'

# The first non-empty line git wrote to stderr (or its exit code).
function Get-BumpWhy {
  param($res)
  $line = (("$($res.Err)" -split "`r?`n") | Where-Object { $_.Trim() -ne '' } | Select-Object -First 1)
  if (-not $line) { return "exit code $($res.Code)" }
  return "$line".Trim()
}
# git in the project; a failure throws with the words of git. Returns the output trimmed.
function Invoke-BumpGit {
  param([string[]]$GitArgs, [int]$TimeoutMs = 120000)
  $res = Invoke-L2VersionGit $Root $GitArgs $TimeoutMs
  if ($res.Code -ne 0) { throw "git $($GitArgs -join ' ') failed: $(Get-BumpWhy $res)" }
  return $res.Out.Trim()
}
# The full id of a commit of the project, or '' when there is none.
function Get-BumpCommitId {
  param($rev)
  $res = Invoke-L2VersionGit $Root @('rev-parse', '--verify', '--quiet', "$($rev)^{commit}") 120000
  if ($res.Code -ne 0) { return '' }
  return $res.Out.Trim()
}
# A VERSION state as text.
function Format-BumpState {
  param($at)
  if ($at.State -eq 'present') { return $at.Version.Text }
  if ($at.State -eq 'missing') { return 'none' }
  if ($at.State -eq 'bad') { return "bad ('$($at.Version.Text)')" }
  return 'unreadable'
}
# A commit made by this script: the subject starts with "version: " and only VERSION differs from the first parent.
function Test-BumpCommit {
  param($sha)
  $parent = Get-BumpCommitId "$($sha)^1"
  if (-not $parent) { return $false }
  $subject = Invoke-L2VersionGit $Root @('log', '-1', '--format=%s', $sha) 120000
  if (($subject.Code -ne 0) -or (-not $subject.Out.StartsWith('version: '))) { return $false }
  $changed = Invoke-L2VersionGit $Root @('diff-tree', '-r', '--name-only', $parent, $sha) 120000
  if ($changed.Code -ne 0) { return $false }
  $names = @(("$($changed.Out)" -split "`r?`n") | Where-Object { $_ -ne '' })
  return (($names.Count -eq 1) -and ($names[0] -ceq 'VERSION'))
}
# The commit "version: <number>" on top of $parentSha that changes only VERSION; the working tree and its index are not used:
# a temporary index (GIT_INDEX_FILE, the old value back in finally) and the blob written from a temporary file without filters.
function New-BumpCommit {
  param($parentSha, $numberText)
  $stamp = [guid]::NewGuid().ToString('N')
  $blobFile = Join-Path ([IO.Path]::GetTempPath()) "l2version_bump_$stamp.txt"
  $indexFile = Join-Path ([IO.Path]::GetTempPath()) "l2version_bump_$stamp.idx"
  $oldIndex = [Environment]::GetEnvironmentVariable('GIT_INDEX_FILE')
  try {
    [IO.File]::WriteAllText($blobFile, "$numberText`n", (New-Object Text.ASCIIEncoding))
    $blobSha = Invoke-BumpGit @('hash-object', '-w', '--no-filters', $blobFile)
    [Environment]::SetEnvironmentVariable('GIT_INDEX_FILE', $indexFile)
    $null = Invoke-BumpGit @('read-tree', $parentSha)
    $null = Invoke-BumpGit @('update-index', '--add', '--cacheinfo', "100644,$blobSha,VERSION")
    $treeSha = Invoke-BumpGit @('write-tree')
  } finally {
    [Environment]::SetEnvironmentVariable('GIT_INDEX_FILE', $oldIndex)
    foreach ($leftover in @($blobFile, $indexFile, "$indexFile.lock")) { if ([IO.File]::Exists($leftover)) { [IO.File]::Delete($leftover) } }
  }
  return (Invoke-BumpGit @('-c', "user.name=$Name", '-c', "user.email=$Email", 'commit-tree', $treeSha, '-p', $parentSha, '-m', "version: $numberText"))
}

try {
  . (Join-Path $Root 'setup\00_version.ps1')
  $todayDate = [datetime]::UtcNow.Date
  if ($Today -ne '') {
    $parsed = [datetime]::MinValue
    if (-not [datetime]::TryParseExact($Today, 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::None, [ref]$parsed)) {
      "-Today '$Today' is not a date yyyy-MM-dd. Nothing pushed."
      exit 1
    }
    $todayDate = $parsed.Date
  }
  if ($Tries -lt 1) { "-Tries is $Tries - 1 or more. Nothing pushed."; exit 1 }
  $ref = "$Remote/$Branch"
  $beforeId = $Before.Trim()
  if ($beforeId -eq $Zeros) { $beforeId = '' }
  $pushedId = $Pushed.Trim()
  $attempts = 1
  if ($Push) { $attempts = $Tries }
  $beforeAt = $null
  $beforeText = 'none given'
  $beforeDone = $false
  for ($attempt = 1; $attempt -le $attempts; $attempt++) {
    if (-not $NoFetch) {
      $fetched = $null
      try { $fetched = Invoke-L2VersionGit $Root @('fetch', '--quiet', $Remote, $Branch) 300000 } catch { $fetched = @{ Code = -1; Out = ''; Err = "$($_.Exception.Message)" } }
      if ($fetched.Code -ne 0) { "git fetch $Remote $Branch failed: $(Get-BumpWhy $fetched). Nothing pushed."; exit 1 }
    }
    $headSha = Get-BumpCommitId $ref
    if (-not $headSha) { "No $ref (no such branch, or git failed). Nothing pushed."; exit 1 }

    # Nothing to count: the pushed commit is the tip of dev and a bump commit itself (the push of the action, made with a deploy key,
    # started the action again), or dev is a bump commit above the pushed commit (the action of a later push made it).
    if ($pushedId -ne '') {
      $pushedSha = ''
      if ($pushedId -match '^[0-9a-fA-F]{4,64}$') { $pushedSha = Get-BumpCommitId $pushedId }
      if ($pushedSha -and ($pushedSha -eq $headSha) -and (Test-BumpCommit $headSha)) { "Nothing to do: $pushedSha is a bump commit itself"; exit 0 }
      if ($pushedSha -and ($pushedSha -ne $headSha) -and (Test-BumpCommit $headSha)) {
        $under = Invoke-L2VersionGit $Root @('merge-base', '--is-ancestor', $pushedSha, $headSha) 120000
        if ($under.Code -eq 0) { "Nothing to do: $pushedSha is already under the bump $headSha"; exit 0 }
      }
    }

    # VERSION of the commit before the push - looked at once.
    if ((-not $beforeDone) -and ($beforeId -ne '')) {
      $beforeDone = $true
      $beforeSha = ''
      if ($beforeId -notmatch '^[0-9a-fA-F]{4,64}$') {
        "VERSION before the push: not looked at ('$beforeId' is not a commit id)"
      } else {
        $beforeSha = Get-BumpCommitId $beforeId
        if ((-not $beforeSha) -and (-not $NoFetch)) {
          $got = $null
          try { $got = Invoke-L2VersionGit $Root @('fetch', '--quiet', $Remote, $beforeId) 300000 } catch { $got = @{ Code = -1; Out = ''; Err = "$($_.Exception.Message)" } }
          $beforeSha = Get-BumpCommitId $beforeId
          if (-not $beforeSha) { "VERSION before the push: not looked at ($beforeId is not here, git fetch $Remote of it: $(Get-BumpWhy $got))" }
        } elseif (-not $beforeSha) {
          "VERSION before the push: not looked at ($beforeId is not here, -NoFetch)"
        }
      }
      if ($beforeSha) {
        $beforeAt = Get-L2VersionAt $Root $beforeSha
        $beforeText = Format-BumpState $beforeAt
      } else {
        $beforeText = 'not looked at'
      }
    }

    # The base: the higher number of dev and of the commit before the push.
    $headAt = Get-L2VersionAt $Root $headSha
    $devText = Format-BumpState $headAt
    $baseVersion = $null
    if ($headAt.State -eq 'present') { $baseVersion = $headAt.Version }
    if (($null -ne $beforeAt) -and ($beforeAt.State -eq 'present')) {
      if (($null -eq $baseVersion) -or ((Compare-L2Version $beforeAt.Version $baseVersion) -gt 0)) { $baseVersion = $beforeAt.Version }
    }
    if (($null -eq $baseVersion) -and ($headAt.State -ne 'missing')) {
      if ($headAt.State -eq 'bad') {
        "VERSION of $ref is not a version ('$($headAt.Version.Text)') and there is no number before the push to go on from - fix it by hand. Nothing pushed."
      } else {
        "Cannot read VERSION of $ref (git failed) and there is no number before the push to go on from. Nothing pushed."
      }
      exit 1
    }
    $baseText = 'none'
    if ($null -ne $baseVersion) { $baseText = $baseVersion.Text }
    $newText = Get-L2NextVersion $baseVersion $todayDate

    if (-not $Push) {
      "Next VERSION: $newText ($Branch`: $devText, before the push: $beforeText)"
      'A dry run: nothing written, nothing pushed.'
      exit 0
    }
    $commitSha = New-BumpCommit $headSha $newText
    $pushRes = $null
    try { $pushRes = Invoke-L2VersionGit $Root @('push', '--quiet', $Remote, "$($commitSha):refs/heads/$Branch") 300000 } catch { $pushRes = @{ Code = -1; Out = ''; Err = "$($_.Exception.Message)" } }
    if ($pushRes.Code -eq 0) {
      "VERSION: $baseText -> $newText ($Branch`: $devText; before the push: $beforeText) - pushed $($commitSha.Substring(0, 8))"
      exit 0
    }
    "rejected (dev moved on?) - try $attempt of $attempts`: $(Get-BumpWhy $pushRes)"
    if ($attempt -lt $attempts) { Start-Sleep -Seconds 3 }
  }
  "Every push was rejected ($attempts tries). Nothing pushed."
  exit 1
} catch {
  "Version bump stopped: $($_.Exception.Message). Nothing pushed."
  exit 1
}
