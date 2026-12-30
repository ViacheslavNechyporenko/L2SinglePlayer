# Launcher prototype fixture: imitation of a setup step (plan 5.2, 6.1, 6.3). ASCII only.
#
# Prints plain lines and one-line events "@@L2EV {json}" (plan 6.3), optionally asks for input with
# Read-Host and exits with the given code. Run the way the launcher does (plan 6.1):
#   powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File step.ps1 [keys]
#
#   -Phases N      phase events (default 3), each followed by -Lines plain lines (default 2)
#   -DelayMs N     pause after every phase, ms (default 0)
#   -AskInput      event "need", then Read-Host (with -NonInteractive PowerShell refuses it)
#   -ExitCode N    exit code (default 0)
#   -Fail          result "failed" with -ErrorCode (default BUILD_FAILED) instead of "done"
#   -Cyrillic      line "CYR: <text>" with Cyrillic built from code points (encoding check of E2)
#   -ComponentId   componentId of the events (default step.99)
# The operation id comes from L2SP_OPERATION_ID (set by the launcher), "op-manual" without it.
# Events: one "log" (step.started), one "phase" per phase, ["need"], exactly one "result".

param(
    [int]$Phases = 3,
    [int]$Lines = 2,
    [int]$DelayMs = 0,
    [switch]$AskInput,
    [int]$ExitCode = 0,
    [switch]$Fail,
    [string]$ErrorCode = 'BUILD_FAILED',
    [switch]$Cyrillic,
    [string]$ComponentId = 'step.99'
)

$ErrorActionPreference = 'Stop'
$opId = $env:L2SP_OPERATION_ID
if (-not $opId) { $opId = 'op-manual' }

function Get-StepTime {
    (Get-Date).ToString('yyyy-MM-ddTHH:mm:ss.fffzzz', [Globalization.CultureInfo]::InvariantCulture)
}

function Write-StepEvent {
    param([string]$Type, [System.Collections.IDictionary]$Fields, [string]$MessageKey, [hashtable]$ArgTable)
    $ev = [ordered]@{ v = 1; ts = (Get-StepTime); operationId = $opId; componentId = $ComponentId; type = $Type }
    if ($Fields) {
        foreach ($name in $Fields.Keys) { $ev[$name] = $Fields[$name] }
    }
    if ($MessageKey) { $ev['messageKey'] = $MessageKey }
    if ($ArgTable -and $ArgTable.Count -gt 0) { $ev['args'] = $ArgTable }
    $json = ConvertTo-Json -InputObject $ev -Compress -Depth 4
    [Console]::Out.WriteLine('@@L2EV ' + $json)
}

Write-StepEvent -Type 'log' -Fields @{ level = 'info' } -MessageKey 'step.started' -ArgTable @{ phases = $Phases }
[Console]::Error.WriteLine('step: stderr line for the stream check')

for ($p = 1; $p -le $Phases; $p++) {
    Write-StepEvent -Type 'phase' -Fields ([ordered]@{ phase = $p; phases = $Phases }) -MessageKey ('step.phase' + $p)
    for ($i = 1; $i -le $Lines; $i++) {
        [Console]::Out.WriteLine(('step line {0}.{1}: plain text' -f $p, $i))
    }
    if ($DelayMs -gt 0) { Start-Sleep -Milliseconds $DelayMs }
}

if ($Cyrillic) {
    $cyr = -join [char[]](0x041F, 0x0440, 0x0438, 0x0432, 0x0435, 0x0442, 0x002C, 0x0020, 0x0451, 0x0401)
    [Console]::Out.WriteLine('CYR: ' + $cyr)
}

if ($AskInput) {
    Write-StepEvent -Type 'need' -MessageKey 'step.need_input'
    # No try / catch on purpose: the launcher has to see what Read-Host does under -NonInteractive.
    $answer = Read-Host 'Value'
    [Console]::Out.WriteLine('step: got input of length ' + "$answer".Length)
}

if ($Fail) {
    Write-StepEvent -Type 'result' -Fields @{ state = 'failed'; errorCode = $ErrorCode } -MessageKey 'step.failed'
} else {
    Write-StepEvent -Type 'result' -Fields @{ state = 'done' } -MessageKey 'step.done'
}
exit $ExitCode
