# Step 08: local LLM. Downloads llama.cpp (Windows, CUDA 12 build; Vulkan fallback) and Qwen3-4B Q4_K_M (official Qwen GGUF),
# writes llm\start_llm.bat, then runs a self-test: starts the server, sends 3 requests (incl. JSON-schema answer), logs speed + VRAM.
# Everything goes to L2_Bot_Build\llm. No admin rights, nothing installed system-wide. Server listens on 127.0.0.1 only.
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$Root    = Split-Path -Parent $PSScriptRoot
$Llm     = Join-Path $Root 'llm'
$Bin     = Join-Path $Llm 'bin'
$Models  = Join-Path $Llm 'models'
$ModelFile = 'Qwen3-4B-Q4_K_M.gguf'
$ModelUrl  = "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/$ModelFile"
$Port    = 8080
$LogFile = Join-Path $PSScriptRoot 'logs\08_llm.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "08_llm $(Get-Date)" -Encoding UTF8
New-Item -ItemType Directory -Force -Path $Bin, $Models | Out-Null
$proc = $null
try {
  # ---------- 1. GPU / driver ----------
  Log "`n== 1. GPU =="
  $smi = cmd /c "nvidia-smi --query-gpu=name,driver_version,memory.total,memory.used --format=csv,noheader 2>&1"
  Log "nvidia-smi: $smi"
  $cudaLine = (cmd /c "nvidia-smi 2>&1") | Where-Object { $_ -match 'CUDA Version' } | Select-Object -First 1
  if ($cudaLine) { Log "Driver supports: $($cudaLine.Trim())" } else { Log "Driver CUDA version: not shown by nvidia-smi" }

  # ---------- 2. llama.cpp ----------
  Log "`n== 2. llama.cpp =="
  $server = Join-Path $Bin 'llama-server.exe'
  if (-not (Test-Path $server)) {
    $rels = Invoke-RestMethod -Uri 'https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=15' -Headers @{ 'User-Agent' = 'L2_Bot_Build' } -ErrorAction Stop
    $pick = $null
    foreach ($r in $rels) {
      $main = $r.assets | Where-Object { $_.name -match '^llama-.*bin-win-cuda-12[\.\d]*-x64\.zip$' -and $_.name -notmatch '^cudart' } | Select-Object -First 1
      $rt   = $r.assets | Where-Object { $_.name -match '^cudart-.*win-cuda-12[\.\d]*-x64\.zip$' } | Select-Object -First 1
      if ($main -and $rt) { $pick = @{ tag = $r.tag_name; files = @($main, $rt); kind = 'CUDA 12' }; break }
    }
    if (-not $pick) {
      foreach ($r in $rels) {
        $vk = $r.assets | Where-Object { $_.name -match 'bin-win-vulkan-x64\.zip$' } | Select-Object -First 1
        if ($vk) { $pick = @{ tag = $r.tag_name; files = @($vk); kind = 'Vulkan' }; break }
      }
    }
    if (-not $pick) { throw "No suitable Windows build found in the last 15 releases." }
    Log "Release $($pick.tag), build: $($pick.kind)"
    foreach ($a in $pick.files) {
      $zip = Join-Path $Llm $a.name
      Log "Downloading $($a.name) ($([math]::Round($a.size/1MB)) MB)..."
      cmd /c "curl.exe -L --fail --retry 3 -o `"$zip`" `"$($a.browser_download_url)`" 2>&1" | Out-Null
      if (-not (Test-Path $zip) -or (Get-Item $zip).Length -ne $a.size) { throw "Download failed or size mismatch: $($a.name)" }
      Expand-Archive $zip -DestinationPath $Bin -Force
      Remove-Item $zip
    }
    if (-not (Test-Path $server)) {
      $found = Get-ChildItem $Bin -Recurse -Filter 'llama-server.exe' | Select-Object -First 1
      if ($found) { Get-ChildItem $found.DirectoryName | Move-Item -Destination $Bin -Force }
    }
    if (-not (Test-Path $server)) { throw "llama-server.exe not found after unpacking." }
    Set-Content (Join-Path $Llm 'VERSION.txt') "llama.cpp $($pick.tag) ($($pick.kind))"
  }
  Log ("llama-server version: " + ((cmd /c "`"$server`" --version 2>&1") -join ' | '))

  # ---------- 3. Model ----------
  Log "`n== 3. Model $ModelFile =="
  $model = Join-Path $Models $ModelFile
  if (-not (Test-Path $model) -or (Get-Item $model).Length -lt 2000000000) {
    Log "Downloading from huggingface.co/Qwen/Qwen3-4B-GGUF (~2.5 GB, resumable)..."
    cmd /c "curl.exe -L --fail --retry 5 -C - -o `"$model`" `"$ModelUrl`" 2>&1" | Out-Null
  }
  if (-not (Test-Path $model)) { throw "Model download failed." }
  $fs = [IO.File]::OpenRead($model); $hdr = New-Object byte[] 4; [void]$fs.Read($hdr, 0, 4); $fs.Close(); $magic = [Text.Encoding]::ASCII.GetString($hdr)
  Log "Model size: $([math]::Round((Get-Item $model).Length/1GB,2)) GB, header: $magic (must be GGUF)"
  if ($magic -ne 'GGUF') { throw "Model file is not GGUF - delete it and run again." }

  # ---------- 4. start_llm.bat ----------
  $srvArgs = "-m `"%~dp0models\$ModelFile`" --host 127.0.0.1 --port $Port -c 4096 -ngl 99 --jinja -t 6"
  $bat = "@echo off`r`ntitle L2 LLM (llama-server :$Port)`r`n`"%~dp0bin\llama-server.exe`" $srvArgs`r`npause`r`n"
  # 30.11: the repository ships llm\start_llm.bat - the launcher of both models in their own windows (run_4b.bat / run_8b.bat).
  # This step used to overwrite it with the one-model line above. It is written only when there is no launcher at all.
  $launcher = Join-Path $Llm 'start_llm.bat'
  if (Test-Path $launcher) {
    Log "`nllm\start_llm.bat is already there - kept (the launcher of the models; delete it to get the one-model line written here)."
  } else {
    [IO.File]::WriteAllText($launcher, $bat, [Text.Encoding]::ASCII)
    Log "`nWrote llm\start_llm.bat: llama-server $srvArgs"
  }

  # ---------- 5. Self-test ----------
  Log "`n== 5. Self-test =="
  $srvLog = Join-Path $PSScriptRoot 'logs\08_llm_server.log'
  $proc = Start-Process -FilePath $server -ArgumentList @('-m', "`"$model`"", '--host', '127.0.0.1', '--port', "$Port", '-c', '4096', '-ngl', '99', '--jinja', '-t', '6') -PassThru -WindowStyle Hidden -RedirectStandardError $srvLog -RedirectStandardOutput "$srvLog.out"
  $ready = $false
  for ($i = 0; $i -lt 120 -and -not $ready; $i++) {
    Start-Sleep -Seconds 1
    try { $h = Invoke-RestMethod "http://127.0.0.1:$Port/health" -TimeoutSec 2; $ready = ($h.status -eq 'ok') } catch {}
    if ($proc.HasExited) { throw "llama-server exited (code $($proc.ExitCode)) - see logs\08_llm_server.log" }
  }
  if (-not $ready) { throw "llama-server not ready in 120 s." }
  Log "Server ready after ~$i s."
  Log ("VRAM now: " + (cmd /c "nvidia-smi --query-gpu=memory.used,memory.total --format=csv,noheader 2>&1"))

  $sys = "/no_think Ты — Гримли, гном-спойлер 23 уровня на сервере Lineage 2 Interlude. Характер: ворчливый, жадный, но добрый. Пишешь коротко, как живой игрок в чате, без смайликов-эмодзи, по-русски."
  $tests = @(
    @{ name = 'chat'; user = 'Привет! Где лучше качаться на 23 уровне?'; schema = $null },
    @{ name = 'chat2'; user = 'Продашь 500 сосок D-грейда?'; schema = $null },
    @{ name = 'intent-json'; user = 'Игрок Slava пишет тебе в приват: "го в пати на Ant Nest?". Ответь репликой и намерением.';
       schema = @{ type = 'object'; properties = @{ say = @{ type = 'string' }; intent = @{ type = 'string'; enum = @('none', 'party_accept', 'party_decline', 'trade_offer') } }; required = @('say', 'intent') } }
  )
  foreach ($t in $tests) {
    $body = @{ messages = @(@{ role = 'system'; content = $sys }, @{ role = 'user'; content = $t.user }); max_tokens = 120; temperature = 0.7 }
    if ($t.schema) { $body.response_format = @{ type = 'json_schema'; json_schema = @{ name = 'reply'; schema = $t.schema } } }
    $json = $body | ConvertTo-Json -Depth 10
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $r = Invoke-RestMethod "http://127.0.0.1:$Port/v1/chat/completions" -Method Post -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($json)) -TimeoutSec 120
    $sw.Stop()
    $txt = $r.choices[0].message.content
    $tm = $r.timings
    Log ("[$($t.name)] {0:N1} s total, prompt {1:N0} tok/s, generation {2:N1} tok/s, {3} tokens" -f $sw.Elapsed.TotalSeconds, $tm.prompt_per_second, $tm.predicted_per_second, $tm.predicted_n)
    Log "  Q: $($t.user)"
    Log "  A: $txt"
  }
  Log "`nSETUP 08 FINISHED"
} catch {
  Log "`nSETUP 08 FAILED: $($_.Exception.Message)"
  exit 1
} finally {
  if ($proc -and -not $proc.HasExited) { Stop-Process -Id $proc.Id -Force; Log "Test server stopped." }
}
