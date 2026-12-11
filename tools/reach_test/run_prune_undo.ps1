# Undo of run.ps1 -Prune: puts route_problems.json and learned_routes.json back into server\game\data\aibots from a backup folder
# server\game\data\aibots\backup_reach\<yyyyMMdd_HHmmss> written by ReachTest --prune - the newest one, or -Backup <folder name>.
# Refused while the game server is running (a listener on 127.0.0.1:7777, the check of ReachTest) and when the folder is missing.
# Before the copy the current files go into the same backup folder as <name>.before_undo; a second undo from the same folder is
# refused (it would overwrite that copy). A file the backup does not hold is left as it is (ReachTest backs up only the files that
# exist). route_disputed.json is never touched. Exit code 0 = restored, 1 = refused or failed.
param([string]$Backup = '')
$ErrorActionPreference = 'Stop'
$projectDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$aibotsDir = Join-Path $projectDir 'server\game\data\aibots'
$backupRoot = Join-Path $aibotsDir 'backup_reach'
$fileNames = @('route_problems.json', 'learned_routes.json')

function Test-L2GamePort
{
	param([int]$Port)
	$client = New-Object System.Net.Sockets.TcpClient
	try
	{
		$task = $client.ConnectAsync('127.0.0.1', $Port)
		if (-not $task.Wait(1000))
		{
			return $false
		}
		return $client.Connected
	}
	catch
	{
		return $false
	}
	finally
	{
		$client.Close()
	}
}

try
{
	if (Test-L2GamePort -Port 7777)
	{
		Write-Output 'UNDO REFUSED: the game server is running (127.0.0.1:7777 listens). Stop the server and run again. No file changed.'
		exit 1
	}
	if (-not (Test-Path -LiteralPath $backupRoot -PathType Container))
	{
		Write-Output ('UNDO REFUSED: no backup folder ' + $backupRoot + '. No file changed.')
		exit 1
	}
	if ($Backup -eq '')
	{
		$newest = Get-ChildItem -LiteralPath $backupRoot -Directory | Where-Object { $_.Name -match '^\d{8}_\d{6}$' } | Sort-Object Name -Descending | Select-Object -First 1
		if ($null -eq $newest)
		{
			Write-Output ('UNDO REFUSED: no backup <yyyyMMdd_HHmmss> in ' + $backupRoot + '. No file changed.')
			exit 1
		}
		$sourceDir = $newest.FullName
	}
	else
	{
		if (($Backup.IndexOfAny([char[]]'\/:') -ge 0) -or ($Backup -eq '.') -or ($Backup -eq '..'))
		{
			Write-Output ('UNDO REFUSED: -Backup takes a folder name inside ' + $backupRoot + ', not a path: ' + $Backup + '. No file changed.')
			exit 1
		}
		$sourceDir = Join-Path $backupRoot $Backup
		if (-not (Test-Path -LiteralPath $sourceDir -PathType Container))
		{
			Write-Output ('UNDO REFUSED: no backup folder ' + $sourceDir + '. No file changed.')
			exit 1
		}
	}
	$held = @($fileNames | Where-Object { Test-Path -LiteralPath (Join-Path $sourceDir $_) -PathType Leaf })
	if ($held.Count -eq 0)
	{
		Write-Output ('UNDO REFUSED: ' + $sourceDir + ' holds neither ' + ($fileNames -join ' nor ') + '. No file changed.')
		exit 1
	}
	foreach ($name in $held)
	{
		$beforeFile = Join-Path $sourceDir ($name + '.before_undo')
		if (Test-Path -LiteralPath $beforeFile)
		{
			Write-Output ('UNDO REFUSED: ' + $beforeFile + ' exists - this backup was already used for an undo. No file changed.')
			exit 1
		}
	}
	Write-Output ('backup: ' + $sourceDir)
	foreach ($name in $held)
	{
		$liveFile = Join-Path $aibotsDir $name
		if (Test-Path -LiteralPath $liveFile -PathType Leaf)
		{
			$beforeFile = Join-Path $sourceDir ($name + '.before_undo')
			Copy-Item -LiteralPath $liveFile -Destination $beforeFile
			Write-Output ('saved the current ' + $liveFile + ' as ' + $beforeFile)
		}
	}
	foreach ($name in $held)
	{
		$liveFile = Join-Path $aibotsDir $name
		$savedFile = Join-Path $sourceDir $name
		Copy-Item -LiteralPath $savedFile -Destination $liveFile -Force
		Write-Output ('restored ' + $liveFile + ' from ' + $savedFile)
	}
	foreach ($name in $fileNames)
	{
		if ($held -notcontains $name)
		{
			Write-Output ('not in the backup, left as it is: ' + (Join-Path $aibotsDir $name))
		}
	}
	Write-Output ('UNDO DONE: ' + $held.Count + ' file(s) restored from ' + $sourceDir)
	exit 0
}
catch
{
	Write-Output ('UNDO FAILED: ' + $_.Exception.Message)
	exit 1
}
