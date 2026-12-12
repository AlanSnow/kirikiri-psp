param(
    [string]$SdkRoot = "$env:LOCALAPPDATA/Android/Sdk",
    [string]$ClassicOut = "$PSScriptRoot/../app/src/main/jniLibs/arm64-v8a",
    [string]$VrOut = "$PSScriptRoot/../app/src/main/jniLibs/arm64-v8a"
)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$upstream = Join-Path $root "krkrsdl3_build"
$ndk = Join-Path $SdkRoot "ndk/28.0.13004108"
$llvm = Join-Path $ndk "toolchains/llvm/prebuilt/windows-x86_64/bin"
$installed = Join-Path $upstream "out/android-vr/vcpkg_installed/arm64-android"
$out = Join-Path $upstream "out/common-smoke"
New-Item -ItemType Directory -Force $out | Out-Null

$includeDirs=@("cpp/core/archive","cpp/core/main","cpp/core/media/font","cpp/core/media/image",
    "cpp/core/media/movie","cpp/core/media/sound","cpp/core/msg","cpp/core/render","cpp/core/script",
    "cpp/core/utils","cpp/core/utils/math","cpp/environ","cpp/plugins","cpp/tjs2")
$includes=$includeDirs | ForEach-Object {"-I$(Join-Path $upstream $_)"}
$includes += "-I$installed/include"
foreach ($mode in @("classic","vr")) {
    # Same public ABI for this probe, independent of SDLActivity/VRHost.
    $libDir = if ($mode -eq "classic") { $ClassicOut } else { $VrOut }
    $tag = "krkrsdl3_$mode"
    & "$llvm/clang++.exe" (@("--target=aarch64-linux-android35","-std=c++17",
        "-D_KRKRSDL3_ANDROID=1","-O2","-I$libDir/bpg/include") + $includes +
        @("$root/tests/common_save_opus_smoke.cpp","-L$libDir","-l$tag",
          "-L$installed/lib","-lSDL3","-landroid","-llog","-ljnigraphics",
          "-static-libstdc++","-Wl,--export-dynamic","-o","$out/common_$mode"))
    if ($LASTEXITCODE -ne 0) { throw "Smoke link failed ($mode)" }
}
& python "$root/tests/make_common_save_opus_fixture.py" "$out/fixture"
if ($LASTEXITCODE -ne 0) { throw "Synthetic fixture generation failed" }
Write-Host "Smoke executables and fixture: $out"
