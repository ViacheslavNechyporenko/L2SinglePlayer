# Step 04: pack the server datapack (game\data) into one zip so Claude can build the knowledge base from it.
# Read-only for the server: copies nothing back, changes no configs. No secrets inside game\data.
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Src     = Join-Path $Root 'L2J_Mobius\L2J_Mobius_CT_0_Interlude\dist\game\data'
$OutDir  = Join-Path $Root 'kb\source'
$Zip     = Join-Path $OutDir 'datapack.zip'
$LogFile = Join-Path $PSScriptRoot 'logs\04_kb_export.log'
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "04_kb_export $(Get-Date)" -Encoding UTF8
try {
  Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
  New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
  if (Test-Path $Zip) { Remove-Item $Zip -Force }
  $skip = @('geodata', 'xsd', 'pathnode')
  $files = Get-ChildItem $Src -Recurse -File | Where-Object {
    $rel = $_.FullName.Substring($Src.Length + 1)
    -not ($skip | Where-Object { $rel -like "$_\*" })
  }
  Log "Files to pack: $($files.Count), size $([math]::Round(($files | Measure-Object Length -Sum).Sum/1MB,1)) MB"
  $z = [IO.Compression.ZipFile]::Open($Zip, 'Create')
  foreach ($f in $files) {
    $rel = $f.FullName.Substring($Src.Length + 1).Replace('\', '/')
    [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $f.FullName, $rel, 'Optimal')
  }
  $z.Dispose()
  Log "Zip: $Zip ($([math]::Round((Get-Item $Zip).Length/1MB,1)) MB)"
  Log "Top-level folders:"
  Get-ChildItem $Src -Directory | ForEach-Object {
    $c = (Get-ChildItem $_.FullName -Recurse -File).Count
    Log ("  {0,-20} {1,6} files" -f $_.Name, $c)
  }
  Log "`nSETUP 04 FINISHED"
} catch {
  Log "`nSETUP 04 FAILED: $($_.Exception.Message)"
  exit 1
}
