param([string]$SdkRoot="$env:LOCALAPPDATA/Android/Sdk")
$ErrorActionPreference="Stop"
$clang="$SdkRoot/ndk/28.0.13004108/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe"
$out="$PSScriptRoot/krkrsdl3_build/out/vr-release/vr_capture_bench.wasm"
& $clang --target=wasm32-unknown-unknown -std=c++17 -O3 -nostdlib -fno-builtin -mbulk-memory -msimd128 '-Wl,--no-entry' '-Wl,--export=init' '-Wl,--export=mutate' '-Wl,--export=baseline' '-Wl,--export=optimized' '-Wl,--export=resetEvidence' '-Wl,--export=verify' "$PSScriptRoot/tests/vr_capture_bench.cpp" -o $out
if($LASTEXITCODE){throw "Native capture benchmark compile failed"}
& node "$PSScriptRoot/tests/run_capture_bench.cjs" $out
if($LASTEXITCODE){throw "Capture benchmark failed"}
