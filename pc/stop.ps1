$ErrorActionPreference = 'Stop'
$entry = Join-Path $PSScriptRoot 'server.mjs'
$listener = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort 17861 -State Listen -ErrorAction SilentlyContinue
if ($listener) {
$server = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
if ($server.Name -ne 'node.exe' -or !$server.CommandLine.Contains($entry)) { throw 'Not the server started from this directory' }
if ((Invoke-RestMethod http://127.0.0.1:17861/status).busy) { throw 'Wait for the current page to finish' }
Stop-Process -Id $server.ProcessId
}
$worker = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort 17863 -State Listen -ErrorAction SilentlyContinue
if ($worker) {
    $proc = Get-Process -Id $worker.OwningProcess
    $expected = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../private/pc/runtime/llama-server.exe'))
    if ($proc.Path -ne $expected) { throw 'Different llama-server instance' }
    Stop-Process -Id $proc.Id
}
