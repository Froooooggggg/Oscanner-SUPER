param([string]$Address)
$ErrorActionPreference = 'Stop'
if (!$Address) {
    $Address = (Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } | Select-Object -First 1).IPv4Address.IPAddress
}
& (Join-Path $PSScriptRoot 'paddle.ps1')
$entry = Join-Path $PSScriptRoot 'server.mjs'
$logs = Join-Path $PSScriptRoot '../private/pc'
if ($env:OSCANNER_STATE) { $logs = $env:OSCANNER_STATE }
New-Item -ItemType Directory -Force $logs | Out-Null
if (!(Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort 17861 -State Listen -ErrorAction SilentlyContinue)) {
    Start-Process node.exe -WindowStyle Hidden -ArgumentList @(('"' + $entry + '"'), $Address) -RedirectStandardError "$logs/error.log" -RedirectStandardOutput "$logs/server.log"
}
for ($i=0; $i -lt 20; $i++) {
    try {
        $state = Invoke-RestMethod http://127.0.0.1:17861/status -TimeoutSec 2
        if ($state.host -ne $Address) { throw 'Address mismatch' }
        $state
        return
    } catch { Start-Sleep -Milliseconds 700 }
}
throw "Check $logs/error.log"
