$TaskName = "AESpeakerV2Server"
Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue | Select-Object TaskName, State | Format-Table -AutoSize
$Exe = Join-Path (Split-Path $PSScriptRoot -Parent) "aespeaker-server.exe"
if (Test-Path $Exe) {
    Start-Process -FilePath $Exe -ArgumentList '--status' -Wait -NoNewWindow
}
