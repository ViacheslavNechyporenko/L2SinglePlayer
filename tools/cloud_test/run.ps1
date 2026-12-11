# Companion (09.12, ADR-0037): harness of the cloud lane - the AiCloud* family, AiLife.setValue - against fake_cloud.py on a free
# port of 127.0.0.1 (no network outside this computer). Compiles the whole module (src\aibots\*.java) with JDK 27 against
# server\libs\* (10.12, ADR-0038: AiLife calls AiTranslit / AiTemper / AiBanter - the installed GameServer.jar may be older than the sources),
# then CloudTest.java, and runs it in an empty temp folder with -Daibots.vault=<temp folder> (real DPAPI, never the owner's key).
# Writes nothing into the project: everything goes to %TEMP%\l2bot_cloud_test. Exit code 0 = ALL OK, 1 = failed, 2 = not evaluated.
param()
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jdkBin = Join-Path $projectDir 'tools\jdk-27+35\bin'
$tempDir = Join-Path $env:TEMP 'l2bot_cloud_test'
$modDir = Join-Path $tempDir 'mod'
$testDir = Join-Path $tempDir 'test'
$runDir = Join-Path $tempDir 'run'
$vaultDir = Join-Path $tempDir 'vault'
$emptyDir = Join-Path $tempDir 'nosources'
foreach ($dir in @($modDir, $testDir, $runDir, $vaultDir))
{
	if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
}
foreach ($dir in @($modDir, $testDir, $runDir, $vaultDir, $emptyDir))
{
	New-Item -ItemType Directory -Force $dir | Out-Null
}
$libs = Join-Path $projectDir 'server\libs\*'
$srcDir = Join-Path $projectDir 'src\aibots'
$sources = @(Get-ChildItem (Join-Path $srcDir '*.java') | ForEach-Object { $_.FullName })
$javacExe = Join-Path $jdkBin 'javac.exe'
$javaExe = Join-Path $jdkBin 'java.exe'

Write-Output 'compile: the module (src\aibots\*.java)'
& $javacExe -proc:none -nowarn -encoding UTF-8 -implicit:none -sourcepath $emptyDir -d $modDir -cp $libs $sources
if ($LASTEXITCODE -ne 0) { Write-Output 'CLOUD TEST FAILED: the module does not compile'; exit 1 }
Write-Output 'compile: test'
& $javacExe -proc:none -nowarn -encoding UTF-8 -implicit:none -sourcepath $emptyDir -d $testDir -cp "$modDir;$libs" (Join-Path $PSScriptRoot 'CloudTest.java')
if ($LASTEXITCODE -ne 0) { Write-Output 'CLOUD TEST FAILED: the test does not compile'; exit 1 }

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
if ($null -eq $pyExe) { Write-Output 'CLOUD TEST NOT EVALUATED: python not found'; exit 2 }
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
if (($fakePort -le 0) -or (@(3306, 8080, 8081, 8787, 8790) -contains $fakePort)) { Write-Output ('CLOUD TEST NOT EVALUATED: no free port of our own (' + $fakePort + ')'); exit 2 }

$fakeScript = Join-Path $PSScriptRoot 'fake_cloud.py'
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
		Write-Output ('CLOUD TEST NOT EVALUATED: the fake cloud did not start (' + $fakeErr + ')')
	}
	else
	{
		Write-Output ('fake cloud pid ' + $fakeProc.Id + ' on 127.0.0.1:' + $fakePort)
		$classPath = "$testDir;$modDir;$libs"
		$errLog = Join-Path $tempDir 'cloud_stderr.log'
		Push-Location $runDir
		try
		{
			cmd /c "`"$javaExe`" -Dstdout.encoding=UTF-8 `"-Daibots.vault=$vaultDir`" -cp `"$classPath`" org.l2jmobius.gameserver.aibots.CloudTest $fakePort `"$srcDir`" 2>`"$errLog`""
			$testCode = $LASTEXITCODE
			if ($testCode -ne 0) { Write-Output ('stderr of CloudTest: ' + $errLog) }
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
	Write-Output 'CLOUD TEST: ALL OK'
	exit 0
}
if ($testCode -eq 2)
{
	exit 2
}
Write-Output ('CLOUD TEST FAILED: code ' + $testCode)
exit 1
