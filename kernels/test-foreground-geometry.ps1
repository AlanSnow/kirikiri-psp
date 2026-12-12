param([string]$SdkRoot = "$env:LOCALAPPDATA/Android/Sdk")
$ErrorActionPreference = "Stop"
# The production geometry helper is freestanding. Execute it as WebAssembly
# on the host; this needs neither a PICO device nor an emulator nor Java.
$clang = Join-Path $SdkRoot "ndk/28.0.13004108/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe"
$out = Join-Path $PSScriptRoot "krkrsdl3_build/out/vr-release/vr_layer_geometry_test.wasm"
& $clang --target=wasm32-unknown-unknown -std=c++17 -O2 -nostdlib '-Wl,--no-entry' '-Wl,--export=runGeometryTests' "$PSScriptRoot/tests/vr_layer_geometry_test.cpp" -o $out
if ($LASTEXITCODE -ne 0) { throw "Native geometry compile failed" }
& node "$PSScriptRoot/tests/run_geometry_test.cjs" $out
if ($LASTEXITCODE -ne 0) { throw "Native geometry runtime tests failed" }
