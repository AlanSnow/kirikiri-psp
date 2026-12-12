param(
    [Parameter(Mandatory=$true)][string]$Device,
    [Parameter(Mandatory=$true)][string]$SourceHanFontPath,
    [string]$SdkRoot = "$env:LOCALAPPDATA/Android/Sdk"
)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$upstream = Join-Path $root "krkrsdl3_build"
$ndk = Join-Path $SdkRoot "ndk/28.0.13004108"
$llvm = Join-Path $ndk "toolchains/llvm/prebuilt/windows-x86_64/bin"
$adb = Join-Path $SdkRoot "platform-tools/adb.exe"
$lib = Join-Path $upstream "out/vr-release/libkrkrsdl3_vr.so"
$sdl = Join-Path $upstream "out/android-vr/vcpkg_installed/arm64-android/lib/libSDL3.so"
$font = (Resolve-Path -LiteralPath $SourceHanFontPath).Path
$expectedFontHash = "CD156D1EFE50E67393E31E8D3F607501BED4963A8F5BD43E2818B3986F9D68E6"
if ((Get-FileHash -LiteralPath $font -Algorithm SHA256).Hash -ne $expectedFontHash) {
    throw "The fixture requires Adobe SourceHanSansJP-Regular.otf from the 1.004R release (see tests/font-clip-fixture/README.md)."
}
foreach ($f in @($lib,$sdl,$adb,"$llvm/clang++.exe")) {
    if (!(Test-Path -LiteralPath $f -PathType Leaf)) {
        throw "Missing $f. Build the VR kernel first."
    }
}
function Run([string]$program, [string[]]$Arguments) {
    # adb uses stderr for successful push/pull progress on Windows.
    $ErrorActionPreference = "Continue"
    & $program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$program failed ($LASTEXITCODE)" }
}
Run $adb @("-s",$Device,"get-state")
$nonce = [Guid]::NewGuid().ToString("N").Substring(0,12)
$local = Join-Path $env:TEMP "krkr-font-clip-$nonce"
$remote = "/data/local/tmp/krkr-font-clip-$nonce"
New-Item -ItemType Directory -Force $local | Out-Null
$exe = Join-Path $local "vr_font_clip_smoke"
Push-Location $upstream
try {
    $includes = @("cpp/core/archive","cpp/core/main","cpp/core/media/font","cpp/core/media/image",
        "cpp/core/media/movie","cpp/core/media/sound","cpp/core/msg","cpp/core/render","cpp/core/script",
        "cpp/core/utils","cpp/core/utils/math","cpp/environ","cpp/plugins","cpp/tjs2",
        "out/vr-release/bpg/include","out/android-vr/vcpkg_installed/arm64-android/include") |
        ForEach-Object {"-I$_"}
    Run "$llvm/clang++.exe" (@("--target=aarch64-linux-android35","-std=c++17","-O2",
        "-D_KRKRSDL3_ANDROID=1","-DKRKR_VR_HOST=1") + $includes +
        @("$root/tests/vr_font_clip_smoke.cpp","-Lout/vr-release","-lkrkrsdl3_vr",
          "-Lout/android-vr/vcpkg_installed/arm64-android/lib","-lSDL3","-landroid","-llog",
          "-ljnigraphics","-static-libstdc++","-Wl,--export-dynamic","-o",$exe))
} finally { Pop-Location }

# Every push and command targets an explicitly selected serial and an isolated
# shell directory. The portal APK and its savedata are never used or changed.
Run $adb @("-s",$Device,"shell","mkdir -p $remote/droid/sourcefiles $remote/source/sourcefiles")
Run $adb @("-s",$Device,"push",$lib,"$remote/libkrkrsdl3_vr.so")
Run $adb @("-s",$Device,"push",$sdl,"$remote/libSDL3.so")
Run $adb @("-s",$Device,"push",$exe,"$remote/vr_font_clip_smoke")
foreach ($case in @("droid","source")) {
    Run $adb @("-s",$Device,"push","$root/tests/font-clip-fixture/startup.tjs","$remote/$case/startup.tjs")
    Run $adb @("-s",$Device,"push",$font,"$remote/$case/sourcefiles/SourceHanSansJP-Regular.otf")
}
Run $adb @("-s",$Device,"push","$upstream/Res/DroidSansFallback.ttf","$remote/droid/default.ttf")
Run $adb @("-s",$Device,"push",$font,"$remote/source/default.otf")
Run $adb @("-s",$Device,"shell","cd $remote && chmod 700 vr_font_clip_smoke")
Run $adb @("-s",$Device,"shell","cd $remote && LD_LIBRARY_PATH=. ./vr_font_clip_smoke $remote/droid")
Run $adb @("-s",$Device,"shell","cd $remote && LD_LIBRARY_PATH=. ./vr_font_clip_smoke $remote/source --source-default")
Run $adb @("-s",$Device,"pull","$remote/droid/ui.rgba","$local/droid.rgba")
Run $adb @("-s",$Device,"pull","$remote/source/ui.rgba","$local/source.rgba")
Write-Output "Font clip regression passed for both substitutes. Raw snapshots: $local"
Write-Output "The isolated fixture remains at $remote on $Device for inspection."

