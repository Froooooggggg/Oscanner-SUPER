param([string]$ModelDir = (Join-Path $PSScriptRoot '../..'), [string]$Device = 'Vulkan0')
$ErrorActionPreference = 'Stop'
$dir = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../private/pc'))
$exe = Join-Path $dir 'runtime/llama-server.exe'
if ($env:OSCANNER_STATE) { $dir = $env:OSCANNER_STATE }
$aliasName = 'PaddleOCR-VL-1.8'
$keyFile = Join-Path $dir 'paddle.key'
if (!(Test-Path $keyFile)) {
    $token = node -p "require('node:crypto').randomBytes(32).toString('hex')"
    if ($LASTEXITCODE -or !$token) { throw 'Key generation failed' }
    [IO.File]::WriteAllText($keyFile, $token)
}
$headers = @{ Authorization = 'Bearer ' + [IO.File]::ReadAllText($keyFile) }
if (Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort 17863 -State Listen -ErrorAction SilentlyContinue) {
    $models = Invoke-RestMethod http://127.0.0.1:17863/v1/models -Headers $headers -TimeoutSec 4
    if ($models.data.id -notcontains $aliasName) { throw 'Port 17863 is in use' }
    return
}
$main = (Resolve-Path (Join-Path $ModelDir 'PaddleOCR-VL-1.8-GGUF.gguf')).Path
$vision = (Resolve-Path (Join-Path $ModelDir 'PaddleOCR-VL-1.8-GGUF-mmproj.gguf')).Path
if ((Get-FileHash $main).Hash -ne '01583C92C074F87C87B6B79F40097848FDC79C752EB312DD77DFED4AF61414AC' -or
    (Get-FileHash $vision).Hash -ne '7562BDDA11508E21E988791409A01B2E65A7E7DD97D8ECD5BAEC475EC76AB567') { throw 'Unexpected model files' }
$arguments = @('--host','127.0.0.1','--port','17863','--alias',$aliasName,
    '-m',('"' + $main + '"'),'--mmproj',('"' + $vision + '"'),
    '--device',$Device,'--mmproj-device',$Device,'-ngl','all','--no-webui',
    '--api-key-file',('"' + $keyFile + '"'),'--parallel','1','-c','8192','--image-max-tokens','2048','--jinja','--cache-ram','0')
$worker = Start-Process $exe -WindowStyle Hidden -ArgumentList $arguments -PassThru -RedirectStandardError "$dir/paddle.log" -RedirectStandardOutput "$dir/paddle-out.log"
for ($i=0; $i -lt 90; $i++) {
    if ($worker.HasExited) { break }
    try {
        if ((Invoke-RestMethod http://127.0.0.1:17863/health -Headers $headers -TimeoutSec 2).status -eq 'ok') { return }
    } catch { }
    Start-Sleep -Milliseconds 700
}
throw "PaddleOCR startup failed. Check $dir/paddle.log"
