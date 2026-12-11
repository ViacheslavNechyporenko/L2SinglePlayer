# ADR-0037 wave B3a: harness of the powers and the cloud wired into the talk and the plan (AiLlm grammar and wrapper, AiTools.fromPlan,
# AiGoals skill steps, the "yes" machine of AiCompanionService, the text of the sources) - WiringTest.
# Compiles the module (src\aibots) with JDK 27 against server\libs into a temp folder, then the test; starts tools\cloud_test\fake_cloud.py
# on a free port of 127.0.0.1 (no network outside this computer) and runs the test in an empty temp folder with -Daibots.vault=<temp
# folder> (real DPAPI, never the owner's key).
# -Exclude: file names of src\aibots left out of the compile (a file of another work in progress that does not compile yet).
# Writes nothing into the project: everything goes to %TEMP%\l2bot_wiring_test. Exit code 0 = ALL OK, 1 = failed, 2 = not evaluated.
param([string[]]$Exclude = @())
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_wiring_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
$vaultDir = Join-Path $tempDir 'vault'
foreach ($dir in @($modDir, $testDir, $runDir, $vaultDir))
{
	if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
}
foreach ($dir in @($modDir, $testDir, $runDir, $vaultDir))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$sources = Get-ChildItem (Join-Path $srcDir '*.java') | Where-Object { $Exclude -notcontains $_.Name } | ForEach-Object { $_.FullName }
if ($Exclude.Count -gt 0) { Write-Output ('compile: left out ' + ($Exclude -join ', ')) }
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output 'compile: module'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'WIRING TEST FAILED: module does not compile'; exit 1 }
Write-Output 'compile: test'
& $javacExe -proc:none -nowarn -encoding UTF-8 -d $testDir -cp "$modDir;$libs" (Join-Path $PSScriptRoot 'WiringTest.java')
if ($LASTEXITCODE -ne 0) { Write-Output 'WIRING TEST FAILED: test does not compile'; exit 1 }

$pyExe = $null
$pyCmd = Get-Command python -ErrorAction SilentlyContinue
if ($pyCmd)
{
	try
	{
		$pyOut = & $pyCmd.Source -c "print(1)"
		if (($LASTEXITCODE -eq 0) -and ("$pyOut".Trim() -eq '1')) { $pyExe = $pyCmd.Source }
	}
	catch
	{
		$pyExe = $null
	}
}
if ($null -eq $pyExe) { Write-Output 'WIRING TEST NOT EVALUATED: python not found'; exit 2 }
$fakePort = 0
try
{
	$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, 0)
	$listener.Start()
	$fakePort = $listener.LocalEndpoint.Port
	$listener.Stop()
}
catch
{
	$fakePort = 0
}
if (($fakePort -le 0) -or (@(3306, 8080, 8081, 8787, 8790) -contains $fakePort)) { Write-Output ('WIRING TEST NOT EVALUATED: no free port of our own (' + $fakePort + ')'); exit 2 }

$fakeScript = Join-Path $projectDir 'tools\cloud_test\fake_cloud.py'
$fakeOut = Join-Path $tempDir 'fake_cloud_out.log'
$fakeErr = Join-Path $tempDir 'fake_cloud_err.log'
$fakeProc = $null
$testCode = 2
try
{
	$fakeProc = Start-Process -FilePath $pyExe -ArgumentList @("`"$fakeScript`"", $fakePort) -PassThru -NoNewWindow -RedirectStandardOutput $fakeOut -RedirectStandardError $fakeErr
	$fakeUp = $false
	for ($i = 0; ($i -lt 50) -and (-not $fakeUp) -and (-not $fakeProc.HasExited); $i++)
	{
		Start-Sleep -Milliseconds 200
		try
		{
			$health = Invoke-WebRequest -UseBasicParsing -Uri ('http://127.0.0.1:' + $fakePort + '/health') -TimeoutSec 2
			$fakeUp = $health.StatusCode -eq 200
		}
		catch
		{
			$fakeUp = $false
		}
	}
	if (-not $fakeUp)
	{
		Write-Output ('WIRING TEST NOT EVALUATED: the fake cloud did not start (' + $fakeErr + ')')
	}
	else
	{
		Write-Output ('fake cloud pid ' + $fakeProc.Id + ' on 127.0.0.1:' + $fakePort)
		$classPath = "$testDir;$modDir;$libs"
		$errLog = Join-Path $tempDir 'wiring_stderr.log'
		Write-Output '--- WiringTest'
		Push-Location $runDir
		try
		{
			cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 `"-Daibots.vault=$vaultDir`" -cp `"$classPath`" org.l2jmobius.gameserver.aibots.WiringTest `"$projectDir`" $fakePort 2>`"$errLog`""
			$testCode = $LASTEXITCODE
			if ($testCode -ne 0) { Write-Output ('stderr of WiringTest: ' + $errLog) }
		}
		finally
		{
			Pop-Location
		}
	}
}
finally
{
	if (($null -ne $fakeProc) -and (-not $fakeProc.HasExited))
	{
		Stop-Process -Id $fakeProc.Id -Force
		Write-Output ('fake cloud pid ' + $fakeProc.Id + ' stopped')
	}
}
if ($testCode -eq 0)
{
	Write-Output 'WIRING TEST: ALL OK'
	exit 0
}
if ($testCode -eq 2)
{
	exit 2
}
Write-Output ('WIRING TEST FAILED: code ' + $testCode)
exit 1
