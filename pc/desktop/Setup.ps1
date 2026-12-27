$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
if (!(Test-Path "$env:JAVA_HOME/bin/keytool.exe") -and !(Get-Command keytool.exe -ErrorAction SilentlyContinue)) {
    throw "Install JDK 17+ and set JAVA_HOME first."
}
function Get-VerifiedModel($Url,$Target,$Hash) {
    if (Test-Path -LiteralPath $Target) {
        if ((Get-FileHash -LiteralPath $Target).Hash -eq $Hash) { return }
        throw "Unexpected file: $Target. Move it aside and retry."
    }
    curl.exe --fail --location --retry 3 --continue-at - --output "$Target.part" $Url
    if ($LASTEXITCODE -or (Get-FileHash "$Target.part").Hash -ne $Hash) { throw "Download failed. Check $Target.part" }
    Move-Item -LiteralPath "$Target.part" -Destination $Target
}
$base='https://huggingface.co/PaddlePaddle/PaddleOCR-VL-1.8-GGUF/resolve/160d75aebaf1c56c6bd3b8b195e14d2a2b9b52a2'
Get-VerifiedModel "$base/PaddleOCR-VL-1.8-GGUF.gguf" 'PaddleOCR-VL-1.8-GGUF.gguf' '01583C92C074F87C87B6B79F40097848FDC79C752EB312DD77DFED4AF61414AC'
Get-VerifiedModel "$base/PaddleOCR-VL-1.8-GGUF-mmproj.gguf" 'PaddleOCR-VL-1.8-GGUF-mmproj.gguf' '7562BDDA11508E21E988791409A01B2E65A7E7DD97D8ECD5BAEC475EC76AB567'
Get-VerifiedModel 'https://huggingface.co/alex-dinh/PP-DocLayoutV3-ONNX/resolve/7952bce3e684c7aa90aa7bf47798e8efae3c0921/PP-DocLayoutV3.onnx' 'app/private/rebuild/layout.onnx' 'D24809294B2F9F1A9A2767043A64DF2714B66E5BE056887BE2233D1117D784F6'
Start-Process -FilePath "$PSScriptRoot/Oscanner.exe" -WindowStyle Hidden
