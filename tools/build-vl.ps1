param(
    [ValidateSet("arm64-v8a", "x86_64")]
    [string[]]$Architectures = @("arm64-v8a", "x86_64"),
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
