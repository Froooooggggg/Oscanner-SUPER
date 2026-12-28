param([string]$Destination,[switch]$PublicBundle)
$ErrorActionPreference='Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
if (!$Destination) { $Destination = "$root/private/Oscanner-PC" }
if (Test-Path $Destination) { throw "Choose a new empty destination to keep existing installations safe." }
$app = "$Destination/app"
function Copy-BundleFiles($from,$to,$patterns) {
    New-Item -ItemType Directory -Path $to -Force | Out-Null
    foreach ($pattern in $patterns) { Copy-Item "$from/$pattern" -Destination $to -Recurse -Force }
}
Copy-BundleFiles "$root/pc" "$app/pc" @('server.mjs','pairing.mjs','layout.mjs','paddle.mjs','page-plan.mjs','rebuild.mjs','recover.mjs','start.ps1','stop.ps1','paddle.ps1','layout.py','index.html')
Copy-BundleFiles "$root/pc/desktop" "$app/pc" @('desktop.ps1')
if (!$PublicBundle) { Copy-BundleFiles "$root/.." "$Destination" @('PaddleOCR-VL-1.8-GGUF.gguf','PaddleOCR-VL-1.8-GGUF-mmproj.gguf') }
Copy-BundleFiles "$root/private/pc/runtime" "$app/private/pc/runtime" @('llama-server.exe','LICENSE-LLVM-OpenMP','ggml-base.dll','ggml-rpc.dll','ggml-vulkan.dll','ggml.dll','libomp.dll',
    'llama-common.dll','llama-server-impl.dll','llama.dll','mtmd.dll',
    'ggml-cpu-alderlake.dll','ggml-cpu-cannonlake.dll','ggml-cpu-cascadelake.dll','ggml-cpu-cooperlake.dll',
    'ggml-cpu-haswell.dll','ggml-cpu-icelake.dll','ggml-cpu-ivybridge.dll','ggml-cpu-piledriver.dll',
    'ggml-cpu-sandybridge.dll','ggml-cpu-sapphirerapids.dll','ggml-cpu-skylakex.dll','ggml-cpu-sse42.dll',
    'ggml-cpu-x64.dll','ggml-cpu-zen4.dll')
if (!$PublicBundle) { Copy-BundleFiles "$root/private/rebuild" "$app/private/rebuild" @('layout.onnx') }
Copy-BundleFiles "$root/private/rebuild" "$app/private/rebuild" @('config.json','package.json')
Copy-BundleFiles "$root/private/rebuild/node_modules" "$app/private/rebuild/node_modules" @('playwright-core')
Copy-BundleFiles "$root/core/ocr/src/main/assets/paddle" "$app/core/ocr/src/main/assets/paddle" @('det.onnx','rec_zh.onnx','rec_zh_dict.txt')
Copy-BundleFiles "$root/feature/text/src/main/assets" "$app/feature/text/src/main/assets" @('math')
$python = "$app/private/layout-env/Scripts"
Copy-BundleFiles "$root/private/python/cpython-3.12-windows-x86_64-none" $python @('python.exe','python3.dll','python312.dll','vcruntime140.dll','vcruntime140_1.dll','DLLs','Lib','LICENSE.txt')
Copy-BundleFiles "$root/private/layout-env/Lib/site-packages" "$python/Lib/site-packages" @('cv2','google','numpy','numpy.libs','onnxruntime','packaging','flatbuffers','flatbuffers-26.12.11.dist-info','numpy-2.5.5.dist-info',
    'onnxruntime-1.32.0.dist-info','opencv_python_headless-5.1.0.95.dist-info','packaging-26.4.dist-info','protobuf-7.37.1.dist-info')
Copy-Item (Get-Command node.exe).Source "$app/node.exe"
Copy-BundleFiles $root $Destination @('LICENSE','NOTICE.md','PRIVACY.md','licenses')
if ($PublicBundle) {
    Copy-BundleFiles "$root/pc/desktop" $Destination @('Setup.ps1','Setup.cmd','README.txt')
    curl.exe -fsSL https://raw.githubusercontent.com/ggml-org/llama.cpp/b13721/LICENSE -o "$Destination/licenses/llama-PC-MIT.txt"
    if ($LASTEXITCODE) { throw "Missing llama license" }
    $v = node -v
    curl.exe -fsSL "https://raw.githubusercontent.com/nodejs/node/$v/LICENSE" -o "$Destination/licenses/Node-LICENSE.txt"
    if ($LASTEXITCODE) { throw "Missing Node license" }
} else {
& "$env:JAVA_HOME/bin/jlink.exe" --add-modules java.base --strip-debug --no-header-files --no-man-pages --output "$app/java"
if ($LASTEXITCODE -or !(Test-Path "$app/java/bin/keytool.exe")) { throw "Java packaging failed" }
}
& "$env:WINDIR/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /target:winexe /codepage:65001 "/out:$Destination\Oscanner.exe" (Resolve-Path "$root/pc/desktop/Launcher.cs").Path
if ($LASTEXITCODE) { throw "Launcher build failed" }
& "$python/python.exe" -I -c "import cv2, numpy, onnxruntime"
if ($LASTEXITCODE) { throw "Layout runtime failed" }

if ($PublicBundle) {
    & "$python/python.exe" -I "$PSScriptRoot/archive.py" $Destination
    if ($LASTEXITCODE) { throw "Archive failed" }
}
