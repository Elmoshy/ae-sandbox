param(
    [string]$ExePath = (Join-Path (Split-Path $PSScriptRoot -Parent) "aespeaker-server.exe")
)

if (-not (Test-Path $ExePath)) {
    Write-Error "Executable not found: $ExePath"
    exit 1
}

$Resolved = (Resolve-Path $ExePath).Path
$TaskName = "AESpeakerV2Server"

$Action = New-ScheduledTaskAction -Execute $Resolved -WorkingDirectory (Split-Path $Resolved -Parent)
$Trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$Settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit (New-TimeSpan -Days 0) -Hidden

Register-ScheduledTask -TaskName $TaskName -Action $Action -Trigger $Trigger -Settings $Settings -Force | Out-Null
Start-ScheduledTask -TaskName $TaskName

Write-Host "Installed and started hidden task '$TaskName' -> $Resolved"
Write-Host "Firewall tip: allow TCP 48480 and UDP 48481-48482 on Private networks if Windows asks."
