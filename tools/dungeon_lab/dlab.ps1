# ADR-0143: the developer's side of the dungeon lab - Claude (or a person at the terminal) reads the lab and leads its bots over the
# same local paths as the page (http://127.0.0.1:<MapPort>/api/dlab/...). Everything in UTF-8; nothing leaves this machine.
#
#   dlab.ps1 -Get state                                   what the page shows
#   dlab.ps1 -Get log -Query "since=120&who=Dl1Bishop"    the timeline after a number
#   dlab.ps1 -Wait -Since 120 -Seconds 900                waits for the owner's word or mark after entry 120, prints it and ends
#   dlab.ps1 -Post say -JsonFile say.json                    Claude's line into the game chat
#   dlab.ps1 -Post command -JsonFile body.json            commands to a bot / a group (the body from a UTF-8 file)
#
# Exit codes: 0 - done; 1 - the server did not answer or refused; 3 - -Wait ended with nothing new.
param(
    [string]$Get = '',
    [string]$Post = '',
    [string]$Query = '',
    [string]$Json = '',
    [string]$JsonFile = '',
    [switch]$Wait,
    [long]$Since = 0,
    [int]$Seconds = 600,
    [int]$Port = 8787,
    # Which lab's paths: dlab - the dungeon lab (bots, commands, the timeline), rlab - the raid lab (bosses, plans, rules).
    [ValidateSet('dlab', 'rlab')][string]$Lab = 'dlab'
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$base = 'http://127.0.0.1:' + $Port + '/api/' + $Lab + '/'
$utf8 = New-Object Text.UTF8Encoding($false)

function Invoke-Lab([string]$method, [string]$url, [string]$bodyText) {
    $req = [Net.HttpWebRequest]::Create($url)
    $req.Method = $method
    $req.Timeout = 15000
    $req.Proxy = $null
    if ($method -eq 'POST') {
        $req.Headers.Add('X-AiMap', '1')
        $req.ContentType = 'application/json; charset=utf-8'
        $bytes = $utf8.GetBytes($bodyText)
        $req.ContentLength = $bytes.Length
        $stream = $req.GetRequestStream()
        $stream.Write($bytes, 0, $bytes.Length)
        $stream.Close()
    }
    $resp = $req.GetResponse()
    try {
        $reader = New-Object IO.StreamReader($resp.GetResponseStream(), $utf8)
        return $reader.ReadToEnd()
    }
    finally { $resp.Close() }
}

try {
    if ($Wait) {
        $deadline = (Get-Date).AddSeconds($Seconds)
        while ((Get-Date) -lt $deadline) {
            $text = Invoke-Lab 'GET' ($base + 'inbox?since=' + $Since) ''
            if ($text -notmatch '"entries":\[\]') { Write-Output $text; exit 0 }
            Start-Sleep -Seconds 2
        }
        Write-Output 'DLAB WAIT: nothing new'
        exit 3
    }
    if ($Get) {
        $url = $base + $Get
        if ($Query) { $url = $url + '?' + $Query }
        Write-Output (Invoke-Lab 'GET' $url '')
        exit 0
    }
    if ($Post) {
        $bodyText = $Json
        if ($JsonFile) { $bodyText = [IO.File]::ReadAllText($JsonFile, $utf8) }
        if (-not $bodyText) { $bodyText = '{}' }
        $answer = Invoke-Lab 'POST' ($base + $Post) $bodyText
        Write-Output $answer
        if ($answer -match '"ok":false') { exit 1 }
        exit 0
    }
    Write-Output 'DLAB: give -Get <path>, -Post <path> or -Wait'
    exit 1
}
catch {
    Write-Output ('DLAB FAILED: ' + $_.Exception.Message)
    exit 1
}
