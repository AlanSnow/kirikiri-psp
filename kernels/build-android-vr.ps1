param(
    [string]$SdkRoot = "$env:LOCALAPPDATA/Android/Sdk",
    [int]$Jobs = 12,
    [switch]$BuildSmoke,
    [switch]$KernelOnly
)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$upstream = Join-Path $root "krkrsdl3_build"
$vcpkg = Join-Path $root "vcpkg"
$ndk = Join-Path $SdkRoot "ndk/28.0.13004108"
$cmake = Join-Path $SdkRoot "cmake/3.31.1/bin/cmake.exe"
$ninja = Join-Path $SdkRoot "cmake/3.31.1/bin/ninja.exe"
$llvm = Join-Path $ndk "toolchains/llvm/prebuilt/windows-x86_64/bin"
$dest = Join-Path (Split-Path $root -Parent) "app/src/main/jniLibs/arm64-v8a"

function Run([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed ($LASTEXITCODE)" }
}
function Patch([string]$Repository, [string]$File) {
    & git -C $Repository apply --reverse --check $File 2>$null
    if ($LASTEXITCODE -eq 0) { return }
    Run git @("-C",$Repository,"apply","--check",$File)
    Run git @("-C",$Repository,"apply",$File)
}
if (!(Test-Path "$ndk/source.properties") -or !(Test-Path $cmake)) {
    throw 'Install ndk;28.0.13004108 and cmake;3.31.1 with Android sdkmanager first.'
}
if (!(Test-Path "$upstream/.git")) {
    Run git @("clone","--filter=blob:none","https://github.com/krkrsdl3/krkrsdl3_build.git",$upstream)
    Run git @("-C",$upstream,"checkout","23be2f0b20810824744dbf3ec8f2f1859b52e33f")
    Run git @("-C",$upstream,"submodule","update","--init","--depth","1")
}
if (!(Test-Path "$vcpkg/.git")) {
    Run git @("clone","--filter=blob:none","https://github.com/microsoft/vcpkg.git",$vcpkg)
    Run git @("-C",$vcpkg,"checkout","0e54c56a29db185d784a3afeb864b8ca822c1866")
}
if (!(Test-Path "$vcpkg/vcpkg.exe")) { Run "$vcpkg/bootstrap-vcpkg.bat" @("-disableMetrics") }
Patch $upstream "$root/patches/build-system.patch"
Patch "$upstream/cpp" "$root/patches/engine-vr.patch"
Patch $upstream "$root/patches/build-system-common-save-opus.patch"
Patch "$upstream/cpp" "$root/patches/engine-common-save-opus.patch"
Patch "$upstream/cpp" "$root/patches/engine-vr-restart.patch"
Patch "$upstream/cpp" "$root/patches/engine-font.patch"
$env:VCPKG_ROOT = $vcpkg.Replace('\','/')
$env:ANDROID_NDK_HOME = $ndk.Replace('\','/')
$env:PATH = "$(Split-Path $cmake);$env:PATH"
# CMake's Android toolchain and vcpkg need forward slashes in cached paths.
$out = "$upstream/out/vr-release"
$installed = "$upstream/out/android-vr/vcpkg_installed"
New-Item -ItemType Directory -Force $installed | Out-Null
$captureDiagnostics = if ($BuildSmoke) { "ON" } else { "OFF" }
Run $cmake @("-S",$upstream,"-B",$out,"-G","Ninja",
    "-DKRKR_CAPTURE_DIAGNOSTICS=$captureDiagnostics",
    "-DCMAKE_MAKE_PROGRAM=$($ninja.Replace('\','/'))",
    "-DANDROID=ON","-DANDROID_ABI=arm64-v8a","-DANDROID_PLATFORM=android-35",
    "-DCMAKE_BUILD_TYPE=Release","-DUSE_FFMPEG=OFF","-DUSE_RENDER_GL=OFF",
    "-DUSE_RENDER_VK=OFF","-DENABLE_AUTOTEST=OFF","-DVCPKG_HOST_TRIPLET=x64-vr-host",
    "-DVCPKG_INSTALLED_DIR=$($installed.Replace('\','/'))")
Run $cmake @("--build",$out,"--parallel","$Jobs")
New-Item -ItemType Directory -Force $dest | Out-Null
Copy-Item "$out/libkrkrsdl3_vr.so" $dest -Force
if (!$KernelOnly) { Copy-Item "$installed/arm64-android/lib/libSDL3.so" $dest -Force }
Run "$llvm/llvm-strip.exe" @("--strip-debug","$dest/libkrkrsdl3_vr.so")
if (!$KernelOnly) { Run "$llvm/llvm-strip.exe" @("--strip-debug","$dest/libSDL3.so") }
$exports = & "$llvm/llvm-nm.exe" -D --defined-only "$dest/libkrkrsdl3_vr.so" |
    Select-String 'Java_com_galgame_portalvr_krkr_KrkrNativeBridge_'
$exports | Write-Output
$expected = @("nativeStart","nativeSetFramePeriodNanos","nativeStop","nativeIsRunning","nativePollLayers",
    "nativeInjectClick","nativeInjectHover","nativeInjectRightClick","nativeInjectKey","nativeSetKeyHeld",
    "nativeInjectWheel","nativeGetLayerDebugInfo","nativeGetOriginalLayers","nativeSetOriginalLayerTransforms")
$actual = @($exports | ForEach-Object { $_.Line -replace '^.*Java_com_galgame_portalvr_krkr_KrkrNativeBridge_', '' })
if (Compare-Object $expected $actual) {throw "Unexpected JNI bridge exports."}
Run "$llvm/llvm-readelf.exe" @("-d","$dest/libkrkrsdl3_vr.so")
if ($BuildSmoke) {
    # Compile-time checks for the exact pacing helper used by the native worker (no device needed).
    Run "$llvm/clang++.exe" @("--target=aarch64-linux-android35","-std=c++17","-fsyntax-only","$root/tests/vr_frame_pacing_test.cpp")
    Push-Location $upstream
    try {
        $includes = @("cpp/core/archive","cpp/core/main","cpp/core/media/font","cpp/core/media/image",
            "cpp/core/media/movie","cpp/core/media/sound","cpp/core/msg","cpp/core/render","cpp/core/script",
            "cpp/core/utils","cpp/core/utils/math","cpp/environ","cpp/plugins","cpp/tjs2",
            "out/vr-release/bpg/include","out/android-vr/vcpkg_installed/arm64-android/include") |
            ForEach-Object {"-I$_"}
        Run "$llvm/clang++.exe" (@("--target=aarch64-linux-android35","-std=c++17","-O2",
            "-D_KRKRSDL3_ANDROID=1","-DKRKR_VR_HOST=1") + $includes +
            @("tests/vr_smoke.cpp","-Lout/vr-release","-lkrkrsdl3_vr",
              "-Lout/android-vr/vcpkg_installed/arm64-android/lib","-lSDL3","-landroid","-llog",
              "-ljnigraphics","-static-libstdc++","-Wl,--export-dynamic","-o","out/vr-release/vr_smoke"))
        Run "$llvm/clang++.exe" (@("--target=aarch64-linux-android35","-std=c++17","-O2",
            "-D_KRKRSDL3_ANDROID=1","-DKRKR_VR_HOST=1") + $includes +
            @("$root/tests/vr_foreground_smoke.cpp","-Lout/vr-release","-lkrkrsdl3_vr",
              "-Lout/android-vr/vcpkg_installed/arm64-android/lib","-lSDL3","-landroid","-llog",
              "-ljnigraphics","-static-libstdc++","-Wl,--export-dynamic","-o","out/vr-release/vr_foreground_smoke"))
        Run "$llvm/clang++.exe" (@("--target=aarch64-linux-android35","-std=c++17","-O2",
            "-D_KRKRSDL3_ANDROID=1","-DKRKR_VR_HOST=1") + $includes +
            @("$root/tests/vr_original_layer_smoke.cpp","-Lout/vr-release","-lkrkrsdl3_vr",
              "-Lout/android-vr/vcpkg_installed/arm64-android/lib","-lSDL3","-landroid","-llog",
              "-ljnigraphics","-static-libstdc++","-Wl,--export-dynamic","-o","out/vr-release/vr_original_layer_smoke"))
        Run "$llvm/clang++.exe" (@("--target=aarch64-linux-android35","-std=c++17","-O2",
            "-D_KRKRSDL3_ANDROID=1","-DKRKR_VR_HOST=1") + $includes +
            @("$root/tests/vr_capture_smoke.cpp","-Lout/vr-release","-lkrkrsdl3_vr",
              "-Lout/android-vr/vcpkg_installed/arm64-android/lib","-lSDL3","-landroid","-llog",
              "-ljnigraphics","-static-libstdc++","-Wl,--export-dynamic","-o","out/vr-release/vr_capture_smoke"))
    } finally { Pop-Location }
}
