param(
    [string]$SdkRoot = "$env:LOCALAPPDATA/Android/Sdk",
    [int]$Jobs = 12,
    [switch]$InstallDependencies
)
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$upstream = Join-Path $root "krkrsdl3_build"
$vcpkg = Join-Path $root "vcpkg"
$ndk = Join-Path $SdkRoot "ndk/28.0.13004108"
$cmake = Join-Path $SdkRoot "cmake/3.31.1/bin/cmake.exe"
$ninja = Join-Path $SdkRoot "cmake/3.31.1/bin/ninja.exe"
$llvm = Join-Path $ndk "toolchains/llvm/prebuilt/windows-x86_64/bin"
$app = Join-Path (Split-Path $root -Parent) "app/src/main"
$dest = Join-Path $app "jniLibs/arm64-v8a"
$buildRev = "23be2f0b20810824744dbf3ec8f2f1859b52e33f"
$engineRev = "78ed4992f43543bf19272117db7889d0bd2dc307"
$vcpkgRev = "0e54c56a29db185d784a3afeb864b8ca822c1866"
$buildPatch = Join-Path $root "patches/build-system-classic.patch"
$enginePatch = Join-Path $root "patches/engine-classic.patch"
$commonPatch = Join-Path $root "patches/engine-common-save-opus.patch"
$commonBuildPatch = Join-Path $root "patches/build-system-common-save-opus.patch"
$fontPatch = Join-Path $root "patches/engine-font.patch"

function Run([string]$program, [string[]]$arguments) {
    & $program @arguments
    if ($LASTEXITCODE -ne 0) { throw "$program failed ($LASTEXITCODE)" }
}
function CopyIfDifferent([string]$from, [string]$to) {
    if (!(Test-Path $to) -or (Get-FileHash $from).Hash -ne (Get-FileHash $to).Hash) {
        Copy-Item $from $to -Force
    }
}
if (!(Test-Path "$ndk/source.properties") -or !(Test-Path $cmake)) {
    throw "Install ndk;28.0.13004108 and cmake;3.31.1 with Android sdkmanager first."
}
if (!(Test-Path "$upstream/.git")) {
    Run git @("clone","--filter=blob:none","https://github.com/krkrsdl3/krkrsdl3_build.git",$upstream)
    Run git @("-C",$upstream,"checkout",$buildRev)
}
if (!(Test-Path "$upstream/cpp/.git")) {
    Run git @("-C",$upstream,"submodule","update","--init","--depth","1")
}
if (!(Test-Path "$vcpkg/.git")) {
    Run git @("clone","--filter=blob:none","https://github.com/microsoft/vcpkg.git",$vcpkg)
    Run git @("-C",$vcpkg,"checkout",$vcpkgRev)
}
if ((& git -C $vcpkg rev-parse HEAD) -ne $vcpkgRev) {
    throw "vcpkg checkout is not the pinned baseline $vcpkgRev."
}
if (!(Test-Path "$vcpkg/vcpkg.exe")) {
    Run "$vcpkg/bootstrap-vcpkg.bat" @("-disableMetrics")
}

# Stage exact upstream source snapshots. Never reverse, strip, or apply classic
# patches to the existing VR source worktree; it may have local VR changes.
$stamp = (Get-FileHash $buildPatch).Hash.Substring(0,8).ToLowerInvariant() + "-" +
         (Get-FileHash $enginePatch).Hash.Substring(0,8).ToLowerInvariant() + "-" +
         (Get-FileHash $commonPatch).Hash.Substring(0,8).ToLowerInvariant() + "-" +
         (Get-FileHash $commonBuildPatch).Hash.Substring(0,8).ToLowerInvariant() + "-" +
         (Get-FileHash $fontPatch).Hash.Substring(0,8).ToLowerInvariant()
$sourceRel = "out/classic-source-$stamp"
$src = Join-Path $upstream $sourceRel
$out = Join-Path $upstream "out/classic-release-$stamp"
$ready = Join-Path $src ".prepared"
if (!(Test-Path $ready)) {
    if (Test-Path $src) {
        # A failed earlier attempt is kept for diagnosis. Use a new empty
        # staging directory without modifying it or the VR worktree.
        $suffix = [Guid]::NewGuid().ToString("N").Substring(0,8)
        $sourceRel = "$sourceRel-$suffix"
        $src = Join-Path $upstream $sourceRel
        $out = Join-Path $upstream "out/classic-release-$stamp-$suffix"
        $ready = Join-Path $src ".prepared"
    }
    New-Item -ItemType Directory -Force "$src/cpp" | Out-Null
    Run git @("-C",$upstream,"archive","--format=tar","--output=$src/build.tar",$buildRev)
    Run tar @("-xf","$src/build.tar","-C",$src)
    Run git @("-C","$upstream/cpp","archive","--format=tar","--output=$src/engine.tar",$engineRev)
    Run tar @("-xf","$src/engine.tar","-C","$src/cpp")
    Run git @("-C",$upstream,"apply","--check","--directory=$sourceRel",$buildPatch)
    Run git @("-C",$upstream,"apply","--directory=$sourceRel",$buildPatch)
    Run git @("-C",$upstream,"apply","--check","--directory=$sourceRel/cpp",$enginePatch)
    Run git @("-C",$upstream,"apply","--directory=$sourceRel/cpp",$enginePatch)
    Run git @("-C",$upstream,"apply","--check","--directory=$sourceRel/cpp",$commonPatch)
    Run git @("-C",$upstream,"apply","--directory=$sourceRel/cpp",$commonPatch)
    Run git @("-C",$upstream,"apply","--check","--directory=$sourceRel",$commonBuildPatch)
    Run git @("-C",$upstream,"apply","--directory=$sourceRel",$commonBuildPatch)
    Run git @("-C",$upstream,"apply","--check","--directory=$sourceRel/cpp",$fontPatch)
    Run git @("-C",$upstream,"apply","--directory=$sourceRel/cpp",$fontPatch)
    Set-Content -LiteralPath $ready "$buildRev $engineRev $stamp"
}

$env:VCPKG_ROOT = $vcpkg.Replace('\','/')
$env:ANDROID_NDK_HOME = $ndk.Replace('\','/')
$env:PATH = "$(Split-Path $cmake);$env:PATH"
$installed = Join-Path $upstream "out/android-vr/vcpkg_installed"
$resolveDeps = $InstallDependencies -or !(Test-Path "$installed/arm64-android/lib/libSDL3.so")
$install = if ($resolveDeps) {"ON"} else {"OFF"}
New-Item -ItemType Directory -Force $installed | Out-Null
Run $cmake @("-S",$src,"-B",$out,"-G","Ninja",
    "-DCMAKE_MAKE_PROGRAM=$($ninja.Replace('\','/'))",
    "-DANDROID=ON","-DANDROID_ABI=arm64-v8a","-DANDROID_PLATFORM=android-35",
    "-DCMAKE_BUILD_TYPE=Release","-DUSE_FFMPEG=OFF","-DUSE_RENDER_GL=OFF",
    "-DUSE_RENDER_VK=OFF","-DENABLE_AUTOTEST=OFF","-DVCPKG_HOST_TRIPLET=x64-vr-host",
    "-DVCPKG_MANIFEST_INSTALL=$install","-DVCPKG_INSTALLED_DIR=$($installed.Replace('\','/'))")
Run $cmake @("--build",$out,"--parallel","$Jobs")

# Keep Java and native SDL in exact version lockstep. SDLActivity rejects even
# a different micro version; this cache is SDL 3.4.22.
$header = Get-Content "$installed/arm64-android/include/SDL3/SDL_version.h" -Raw
if ($header -notmatch "#define SDL_MAJOR_VERSION\s+3\b" -or
    $header -notmatch "#define SDL_MINOR_VERSION\s+4\b" -or
    $header -notmatch "#define SDL_MICRO_VERSION\s+22\b") {
    throw "Unexpected SDL version; the player Java sources require 3.4.22."
}
$javaRoot = "$app/java/org/libsdl/app"
$java = Get-Content "$javaRoot/SDLActivity.java" -Raw
if ($java -notmatch "SDL_MICRO_VERSION\s*=\s*22;") {
    throw "SDLActivity is not the SDL 3.4.22 source checked into this project."
}

$staging = Join-Path $out "package"
New-Item -ItemType Directory -Force $staging | Out-Null
Copy-Item "$out/libkrkrsdl3_classic.so" $staging -Force
Copy-Item "$installed/arm64-android/lib/libSDL3.so" $staging -Force
Run "$llvm/llvm-strip.exe" @("--strip-debug","$staging/libkrkrsdl3_classic.so")
Run "$llvm/llvm-strip.exe" @("--strip-debug","$staging/libSDL3.so")
$exports = & "$llvm/llvm-nm.exe" -D --defined-only "$staging/libkrkrsdl3_classic.so"
if ($LASTEXITCODE -ne 0) { throw "Cannot inspect classic library" }
foreach ($symbol in @("SDL_main","Java_com_galgame_portalvr_platform_ClassicPlayerActivity_setNativeAssetManager",
    "Java_org_tvp_krkrsdl3_KRKRCall_nativeOnMenuItemClick","Java_org_tvp_krkrsdl3_KRKRCall_nativeOnMenuDismiss")) {
    if (!(($exports | Select-String ([regex]::Escape($symbol) + "$")))) {
        throw "Classic player missing $symbol"
    }
}
if ($exports | Select-String "Java_com_galgame_portalvr_krkr_KrkrNativeBridge_") {
    throw "VR bridge unexpectedly present in classic player"
}
Run "$llvm/llvm-readelf.exe" @("-h","-d","$staging/libkrkrsdl3_classic.so")
New-Item -ItemType Directory -Force $dest | Out-Null
# VR and classic share a packaged SDL binary; do not replace a different
# VR runtime silently. Rebuild both using the same pinned cache instead.
if ((Test-Path "$dest/libSDL3.so") -and
    ((Get-FileHash "$dest/libSDL3.so").Hash -ne (Get-FileHash "$staging/libSDL3.so").Hash)) {
    throw "Existing SDL library differs from the pinned cache. Do not mix SDL builds; rebuild both kernels against a shared cache."
}
CopyIfDifferent "$staging/libkrkrsdl3_classic.so" "$dest/libkrkrsdl3_classic.so"
CopyIfDifferent "$staging/libSDL3.so" "$dest/libSDL3.so"
CopyIfDifferent "$src/Res/DroidSansFallback.ttf" "$app/assets/DroidSansFallback.ttf"
Write-Host "Classic native library built and checked:"
Get-FileHash "$dest/libkrkrsdl3_classic.so","$dest/libSDL3.so"
