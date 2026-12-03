# Step 11 (R4): local model Qwen3-8B for the bots' role play.
#  1. downloads Qwen3-8B-Q4_K_M.gguf (~5 GB, resumable) from huggingface.co/Qwen/Qwen3-8B-GGUF into llm\models;
#  2. measures speed with llama-bench for several numbers of layers on the GPU (-ngl), the rest runs on the CPU;
#     the fastest setting that fits is reduced by 4 layers (room for the game client's video memory) and saved to llm\ngl_8b.txt;
#  3. sets MaxLookups = 1 in server\game\data\aibots\agent.ini (each tool call is one more slow generation).
# llm\start_llm.bat then starts the 8B model automatically (the 4B model stays as a fallback: llm\start_llm_4b.bat).
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Llm     = Join-Path $Root 'llm'
$Models  = Join-Path $Llm 'models'
$Bin     = Join-Path $Llm 'bin'
$LogFile = Join-Path $PSScriptRoot 'logs\11_llm_8b.log'
$ModelFile = 'Qwen3-8B-Q4_K_M.gguf'
$ModelUrl  = "https://huggingface.co/Qwen/Qwen3-8B-GGUF/resolve/main/$ModelFile"
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "11_llm_8b $(Get-Date)" -Encoding UTF8
try {
  $running = Get-Process -Name 'llama-server' -ErrorAction SilentlyContinue
  if ($running) { throw "llama-server is running - close the LLM window first (the benchmark needs the whole GPU)." }

  # 1. Download
  Log "`n== 1. Model =="
  New-Item -ItemType Directory -Force -Path $Models | Out-Null
  $model = Join-Path $Models $ModelFile
  if ((Test-Path $model) -and ((Get-Item $model).Length -gt 4.6GB)) {
    Log "  already here: $model ($([math]::Round((Get-Item $model).Length/1GB,2)) GB)"
  } else {
    Log "  downloading $ModelUrl (~5 GB, resumable - run again if it stops)..."
    cmd /c "curl.exe -L --fail --retry 5 -C - -o `"$model`" `"$ModelUrl`" 2>&1" | Out-Null
    if (-not (Test-Path $model) -or ((Get-Item $model).Length -lt 4.6GB)) { throw "download incomplete ($((Get-Item $model -ErrorAction SilentlyContinue).Length) bytes) - run 11_llm_8b.bat again to resume" }
    Log "  done: $([math]::Round((Get-Item $model).Length/1GB,2)) GB"
  }

  # 2. Benchmark -ngl (layers on the GPU). Qwen3-8B has 36 layers; ~130 MB each in Q4_K_M.
  Log "`n== 2. Speed test (llama-bench, prompt 1024 + answer 64 tokens; 2-4 minutes) =="
  $bench = Join-Path $Bin 'llama-bench.exe'
  $results = @()
  foreach ($ngl in 12, 16, 20, 24, 28) {
    $out = cmd /c "`"$bench`" -m `"$model`" -ngl $ngl -p 1024 -n 64 -fa 1 -ctk q8_0 -ctv q8_0 -t 6 -r 1 -o csv 2>&1"
    $pp = $null; $tg = $null
    foreach ($line in $out) {
      if ($line -match '^"') {
        $cols = ($line -replace '"', '') -split ','
        # csv columns end with ... n_prompt, n_gen, ..., avg_ts, stddev_ts (avg_ts is the second to last)
        $avg = [double]::Parse($cols[$cols.Length - 2], [Globalization.CultureInfo]::InvariantCulture)
        if ($line -match ',"?1024"?,"?0"?,') { $pp = $avg } elseif ($line -match ',"?0"?,"?64"?,') { $tg = $avg }
      }
    }
    if ($tg) {
      Log ("  -ngl {0,2}: prompt {1,7:N0} tok/s, answer {2,5:N1} tok/s" -f $ngl, $pp, $tg)
      $results += [pscustomobject]@{ ngl = $ngl; pp = $pp; tg = $tg }
    } else {
      Log "  -ngl ${ngl}: does not fit / failed ($((($out | Select-Object -Last 2) -join ' ').Trim()))"
      break
    }
  }
  if (-not $results) { throw "llama-bench failed for every setting - see the lines above" }
  $best = $results | Sort-Object tg -Descending | Select-Object -First 1
  $use = [math]::Max(8, $best.ngl - 4)
  [IO.File]::WriteAllText((Join-Path $Llm 'ngl_8b.txt'), "$use", $Utf8NoBom)
  $chosen = $results | Where-Object { $_.ngl -eq $use } | Select-Object -First 1
  if (-not $chosen) { $chosen = $best }
  $answer = 150 / $chosen.tg
  $prompt = 3000 / $chosen.pp
  Log ("  fastest: -ngl {0} ({1:N1} tok/s); saved -ngl {2} (4 layers left free for the game client) to llm\ngl_8b.txt" -f $best.ngl, $best.tg, $use)
  Log ("  expected chat answer: ~{0:N0} s (3000-token prompt {1:N0} s + 150-token answer {2:N0} s)" -f ($answer + $prompt), $prompt, $answer)

  # 3. agent.ini: one tool call at most
  Log "`n== 3. agent.ini =="
  $ini = Join-Path $Root 'server\game\data\aibots\agent.ini'
  if (Test-Path $ini) {
    $c = [IO.File]::ReadAllText($ini)
    $c2 = [regex]::Replace($c, '(?m)^MaxLookups\s*=.*$', 'MaxLookups = 1')
    [IO.File]::WriteAllText($ini, $c2, $Utf8NoBom)
    Log "  MaxLookups = 1 ($ini)"
  } else {
    Log "  $ini not created yet (first server start creates it) - set MaxLookups = 1 there later"
  }
  Log "`nSETUP 11 FINISHED - start llm\start_llm.bat (it picks the 8B model), then the server."
} catch {
  Log "`nSETUP 11 FAILED: $($_.Exception.Message)"
  exit 1
}
