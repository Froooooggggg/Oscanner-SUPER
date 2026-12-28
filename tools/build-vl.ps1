param(
    [ValidateSet("arm64-v8a", "x86_64")]
    [string[]]$Architectures = @("arm64-v8a", "x86_64"),
    [switch]$Hexagon,
    [string]$HexCmake = "cmake.exe",
    [string]$Python = "python.exe",
    [string]$Sdk = $env:ANDROID_HOME
)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot
$tools = Join-Path $Sdk "cmake/3.22.1/bin"
$toolchain = Join-Path $Sdk "ndk/29.0.14206865/build/cmake/android.toolchain.cmake"
$revision = "b65472f408350f8c84be13c597ea9ef07df9ea6e"
$cache = Join-Path $root ".gradle/vl/$revision"
$archive = Join-Path $cache "llama.tar.gz"
$source = Join-Path $cache "llama.cpp-$revision"
New-Item -ItemType Directory -Force -Path $cache | Out-Null
if (!(Test-Path $archive)) {
    Invoke-WebRequest "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/$revision" -OutFile "$archive.part"
    Move-Item -LiteralPath "$archive.part" -Destination $archive
}
if ((Get-FileHash $archive).Hash -ne "11C2B15631237DD45E58634B4482CEAF6D859D4BA0BCB4A12B02507C290D17E7") {
    throw "Unexpected llama.cpp archive"
}
if (!(Test-Path "$cache/extracted")) {
    tar.exe -xf $archive -C $cache
    if ($LASTEXITCODE) { throw "Extraction failed" }
    New-Item "$cache/extracted" -ItemType File | Out-Null
}
foreach ($abi in $Architectures) {
  $variants = if ($abi -eq "arm64-v8a") { "fast", "base" } else { "base" }
  foreach ($variant in $variants) {
    $fast = $variant -eq "fast"
    $arch = if ($fast) { "armv8-a+fp16+dotprod" } else { "" }
    $library = if ($fast) { "libscanner_vl_fast.so" } else { "libscanner_vl.so" }
    $build = Join-Path $root ".gradle/vl/$abi"
    if ($fast) { $build += "-fast" }
    $dest = Join-Path $root ".gradle/vl/libs/$abi"
    & "$tools/cmake.exe" -S "$root/core/ocr/src/main/cpp" -B $build -G Ninja `
        "-DCMAKE_MAKE_PROGRAM=$tools/ninja.exe" "-DCMAKE_TOOLCHAIN_FILE=$toolchain" `
        "-DLLAMA_SOURCE=$source" "-DANDROID_ABI=$abi" "-DANDROID_PLATFORM=android-26" `
        "-DGGML_CPU_ARM_ARCH=$arch" "-DANDROID_STL=c++_static" "-DCMAKE_BUILD_TYPE=Release"
    if ($LASTEXITCODE) { throw "CMake configure failed for $abi" }
    & "$tools/cmake.exe" --build $build --target scanner_vl -j 10
    if ($LASTEXITCODE) { throw "Native build failed for $abi" }
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    $strip = Join-Path $Sdk "ndk/29.0.14206865/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe"
    & $strip --strip-unneeded -o "$dest/$library" "$build/libscanner_vl.so"
    if ($LASTEXITCODE) { throw "Strip failed for $abi" }
}
}

if ($Hexagon) {
    if ($Architectures -notcontains "arm64-v8a") { throw "Hexagon needs arm64-v8a" }
    if (!$env:HEXAGON_SDK_ROOT) { throw "Set HEXAGON_SDK_ROOT for the pinned Hexagon SDK" }
    $build = Join-Path $root ".gradle/htp"
    $pythonPath = (Get-Command $Python -ErrorAction Stop).Source
    & $HexCmake -S "$root/core/ocr/src/main/cpp" -B $build -G Ninja `
        "-DCMAKE_MAKE_PROGRAM=$tools/ninja.exe" "-DCMAKE_TOOLCHAIN_FILE=$toolchain" `
        "-DLLAMA_SOURCE=$source" "-DANDROID_ABI=arm64-v8a" "-DANDROID_PLATFORM=android-26" `
        "-DGGML_CPU_ARM_ARCH=armv8-a+fp16+dotprod" "-DANDROID_STL=c++_static" `
        "-DCMAKE_BUILD_TYPE=Release" "-DSCANNER_HEXAGON=ON" "-DPREBUILT_LIB_DIR=android_Release_aarch64" "-DPython3_EXECUTABLE=$pythonPath"
    if ($LASTEXITCODE) { throw "Hexagon configuration failed" }
    & $HexCmake --build $build --target scanner_vl llama/ggml/src/ggml-hexagon/htp-v79-prefix/src/htp-v79-stamp/htp-v79-configure -j 8
    if ($LASTEXITCODE) { throw "Hexagon host build failed" }
    $htp = "$source/ggml/src/ggml-hexagon/htp"
    $dspDir = "$build/llama/ggml/src/ggml-hexagon/htp-v79-prefix/src/htp-v79-build"
    & $HexCmake -S $htp -B $dspDir "-DCMAKE_PROJECT_INCLUDE=$PSScriptRoot/htp-paths.cmake"
    if ($LASTEXITCODE) { throw "Hexagon DSP configuration failed" }
    & $HexCmake --build $dspDir -j 8
    if ($LASTEXITCODE) { throw "Hexagon build failed" }
    $dest = Join-Path $root ".gradle/vl/libs/arm64-v8a"
    $dsp = "$dspDir/libggml-htp-v79.so"
    Copy-Item -LiteralPath $dsp -Destination $dest -ErrorAction Stop
    & $strip --strip-unneeded -o "$dest/libscanner_vl_htp.so" "$build/libscanner_vl_htp.so"
    if ($LASTEXITCODE) { throw "Hexagon host strip failed" }
}
