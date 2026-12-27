param([ValidateSet("start","stop")]$Action)
$ErrorActionPreference="Stop"
$app = Split-Path $PSScriptRoot
$env:PATH = "$app;$env:PATH"
if (Test-Path "$app/java/bin/keytool.exe") { $env:JAVA_HOME = "$app/java" }
elseif (!(Test-Path "$env:JAVA_HOME/bin/keytool.exe")) {
    $env:JAVA_HOME = Split-Path (Split-Path (Get-Command keytool.exe -ErrorAction Stop).Source)
}
$env:OSCANNER_STATE = Join-Path $env:LOCALAPPDATA 'Oscanner-PC'
New-Item -ItemType Directory -Force $env:OSCANNER_STATE | Out-Null
try {
    if ($Action -eq 'stop') { & "$PSScriptRoot/stop.ps1"; exit 0 }
    $listener = Get-NetTCPConnection -State Listen -LocalPort 17861 -ErrorAction SilentlyContinue
    if ($listener -and (Get-Process -Id $listener.OwningProcess).Path -ne "$app\node.exe") {
        throw "Port 17861 occupied by another server"
    }
    & "$PSScriptRoot/start.ps1"
} catch {
    $_.Exception.Message | Set-Content (Join-Path $env:OSCANNER_STATE "startup-error.log")
    exit 1
}
