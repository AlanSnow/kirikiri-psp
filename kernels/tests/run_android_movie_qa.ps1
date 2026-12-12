param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$BuildOnly
)

$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$qa = Join-Path $env:TEMP ('krkr-movieqa-' + [guid]::NewGuid().ToString('N').Substring(0,10))
$package = 'com.galgame.portalvr.movieqa'
$testPackage = "$package.test"
New-Item -ItemType Directory $qa | Out-Null
Write-Host "QA work directory: $qa"

# The source copy is intentional: no production Gradle settings, manifest,
# shared output APKs, or running player's files are changed.
Copy-Item -LiteralPath (Join-Path $project 'gradle') -Destination $qa -Recurse
foreach ($name in 'build.gradle.kts','settings.gradle.kts','gradle.properties','gradlew.bat','gradlew') {
    Copy-Item -LiteralPath (Join-Path $project $name) -Destination $qa
}
if (Test-Path -LiteralPath (Join-Path $project 'local.properties')) {
    Copy-Item -LiteralPath (Join-Path $project 'local.properties') -Destination $qa
}
New-Item -ItemType Directory (Join-Path $qa 'app') | Out-Null
Copy-Item -LiteralPath (Join-Path $project 'app\src') -Destination (Join-Path $qa 'app') -Recurse
foreach ($name in 'build.gradle.kts','proguard-rules.pro') {
    Copy-Item -LiteralPath (Join-Path $project "app\$name") -Destination (Join-Path $qa 'app')
}
$gradle = Join-Path $qa 'app\build.gradle.kts'
$content = [IO.File]::ReadAllText($gradle)
$newContent = $content.Replace('applicationId = "com.galgame.portalvr"', "applicationId = `"$package`"")
if ($newContent -eq $content) { throw 'Could not isolate QA application ID.' }
[IO.File]::WriteAllText($gradle, $newContent)
$manifest = Join-Path $qa 'app\src\main\AndroidManifest.xml'
[xml]$xml = Get-Content -Raw -LiteralPath $manifest
$ns = 'http://schemas.android.com/apk/res/android'
$app = $xml.manifest.application
$app.SetAttribute('name', $ns, 'android.app.Application')
foreach ($node in @($app.SelectNodes('activity|activity-alias|meta-data'))) {
    [void]$app.RemoveChild($node)
}
# The Spatial AAR contributes its own manifest nodes during merging. Suppress
# them in the isolated QA manifest as well, so the system sees a plain process.
$toolsNs = 'http://schemas.android.com/tools'
function Remove-MergedNode([string]$Kind, [string]$Name) {
    $node = $xml.CreateElement($Kind)
    $node.SetAttribute('name', $ns, $Name)
    $node.SetAttribute('node', $toolsNs, 'remove')
    [void]$app.AppendChild($node)
}
Remove-MergedNode 'provider' 'com.pico.spatial.ui.design.SpatialUIProvider'
Remove-MergedNode 'activity' 'com.pico.spatial.ui.platform.stub.SpatialStubActivity'
Remove-MergedNode 'activity' 'androidx.compose.ui.tooling.PreviewActivity'
foreach ($key in 'isspatial','sdk_version_string','sdk_version_major','sdk_version_minor','sdk_version_patch') {
    Remove-MergedNode 'meta-data' "pico.spatial.$key"
}
# The smoke test uses only internal app cache and instrumentation assets.
foreach ($node in @($xml.manifest.SelectNodes('uses-permission'))) {
    [void]$xml.manifest.RemoveChild($node)
}
$xml.Save($manifest)
if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
Write-Host "Native SHA256: $((Get-FileHash (Join-Path $qa 'app/src/main/jniLibs/arm64-v8a/libkrkrsdl3_vr.so')).Hash)"
Push-Location $qa
try {
    # Windows PowerShell treats javac's ordinary stderr notes as errors when
    # the caller captures output. Gradle's exit code reports build failures.
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    .\gradlew.bat --offline :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle exited $LASTEXITCODE" }
} finally { $ErrorActionPreference = $previousPreference; Pop-Location }

$apk = Join-Path $qa 'app/build/outputs/apk/debug/app-debug.apk'
$testApk = Join-Path $qa 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
Write-Host "App: $apk`nTest: $testApk"
# Verify the real built IDs and no launcher before installing.
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$aapt = (Get-ChildItem (Join-Path $sdk 'build-tools') -Recurse -Filter aapt.exe | Select-Object -Last 1).FullName
if (!$aapt) { throw 'Cannot find aapt to verify package identity.' }
$appInfo = & $aapt dump badging $apk
$testInfo = & $aapt dump badging $testApk
$appManifest = & $aapt dump xmltree $apk AndroidManifest.xml
$testManifest = & $aapt dump xmltree $testApk AndroidManifest.xml
if (!($appInfo -match "^package: name='$package' ") -or
    !($testInfo -match "^package: name='$testPackage' ") -or
    ($appInfo -match '^launchable-activity:') -or
    ($appManifest -match 'pico\.spatial\.isspatial|SpatialUIProvider|SpatialApplication|E: activity \(') -or
    !($testManifest -match ('targetPackage.*"' + [regex]::Escape($package) + '"'))) {
    throw 'APK isolation check failed.'
}
Write-Host 'Verified QA-only package IDs, target instrumentation and no Spatial app startup/activities.'
if ($BuildOnly) { return }

function Invoke-Device([string[]] $Arguments) {
    & adb -s $Serial @Arguments
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed: $($Arguments -join ' ')" }
}
$existing = Invoke-Device @('shell','pm','list','packages',$package)
if ($existing -contains "package:$package" -or $existing -contains "package:$testPackage") {
    throw 'QA package already installed; refusing to replace or remove it.'
}

$appInstalled = $false
$testInstalled = $false
try {
    Invoke-Device @('install',$apk)
    $appInstalled = $true
    Invoke-Device @('install',$testApk)
    $testInstalled = $true
    $classes = @('KrkrMovieOverlayTest','OriginalLayerSessionTest','ClassicPlayerControlsTest',
        'EdgeOutpaintBlurTest','GazeTurnSettingsStoreTest','KrkrLibraryStoreTest',
        'LayerProfileStoreTest','LiveUiSnapshotTest') | ForEach-Object { "com.galgame.portalvr.$_" }
    $runner = "$testPackage/androidx.test.runner.AndroidJUnitRunner"
    $result = Invoke-Device @('shell','am','instrument','-w','-e','class',($classes -join ','),$runner)
    $result | Tee-Object -FilePath (Join-Path $qa 'instrumentation.txt')
    if (!($result -match 'OK \(\d+ tests?\)')) { throw 'Instrumentation did not pass.' }
} finally {
    # Only uninstall the temporary packages installed by this invocation.
    if ($testInstalled) { & adb -s $Serial uninstall $testPackage }
    if ($appInstalled) { & adb -s $Serial uninstall $package }
}
