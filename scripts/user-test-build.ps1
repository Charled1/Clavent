param(
    [string]$Device = "",
    [string]$AppNamespace = "dev.clavent",
    [switch]$Install
)

$ErrorActionPreference = "Stop"

# Target device comes from -Device or $env:ANDROID_SERIAL; never hard-code a personal serial.
if (-not $Device) { $Device = $env:ANDROID_SERIAL }

$branch = git rev-parse --abbrev-ref HEAD
if ($branch -ne "master") {
    throw "User-test APKs are built only from master; current branch is '$branch'."
}

git diff --quiet
$dirty = $LASTEXITCODE -ne 0
git diff --cached --quiet
if ($dirty -or $LASTEXITCODE -ne 0) {
    throw "Working tree has tracked changes; commit or stash them before building a user-test APK."
}

$hash = (git rev-parse --short HEAD).Trim()
# ADR-0056: libclavent_forge.so is git-ignored; a fresh checkout must build it or every forge tool fails on the phone.
if (-not (Test-Path "app\src\main\jniLibs\arm64-v8a\libclavent_forge.so")) {
    & powershell -ExecutionPolicy Bypass -File native\forge\build-android.ps1 -Abi arm64-v8a
    if ($LASTEXITCODE -ne 0) { throw "native/forge/build-android.ps1 failed; no user-test APK built." }
}
$buildStart = Get-Date
& .\gradlew.bat :app:testDebugUnitTest
if ($LASTEXITCODE -ne 0) { throw "Unit tests failed; no user-test APK built." }
& .\gradlew.bat :app:assembleRelease
# A failed or interrupted build leaves the previous APK in place; never copy or install that one.
if ($LASTEXITCODE -ne 0) { throw "assembleRelease failed; the APK in app\build is stale." }

$buildConfigPath = Join-Path "app\build\generated\source\buildConfig\release" (($AppNamespace -replace '\.', '\') + "\BuildConfig.java")
$versionLine = Select-String -Path $buildConfigPath -Pattern 'VERSION_NAME = "([^"]+)"'
$version = $versionLine.Matches[0].Groups[1].Value
if (-not $version.EndsWith($hash)) { throw "Built version '$version' does not match HEAD $hash." }
$apk = "app\build\outputs\apk\release\app-release.apk"
# The version name carries the commit hash, so a fresh commit always rewrites the APK.
if ((Get-Item $apk).LastWriteTime -lt $buildStart) { throw "$apk predates this build; refusing to ship a stale APK." }
# Every native library the app loads at runtime must be inside the APK (2026-12-13: forge was missing).
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $apk))
try {
    $entries = $zip.Entries | ForEach-Object { $_.FullName }
} finally {
    $zip.Dispose()
}
foreach ($lib in @("libclavent_forge.so", "libjnidispatch.so", "libbeyin.so", "libclavent_brain.so")) {
    if ($entries -notcontains "lib/arm64-v8a/$lib") { throw "$apk lacks lib/arm64-v8a/$lib; refusing to ship it." }
}
$destDir = "dist"
New-Item -ItemType Directory -Force -Path $destDir | Out-Null
$dest = Join-Path $destDir "clavent-v$version-release.apk"
Copy-Item $apk $dest -Force

# Research 8.6: the signature must verify before the APK leaves this machine, and its SHA-256 goes next to it
# (published with a release so a downloaded copy can be checked).
$buildTools = Get-ChildItem (Join-Path $env:ANDROID_HOME "build-tools") -Directory | Sort-Object { [version]$_.Name } | Select-Object -Last 1
$apksigner = Join-Path $buildTools.FullName "apksigner.bat"
& $apksigner verify $dest
if ($LASTEXITCODE -ne 0) {
    throw "apksigner could not verify the signature of $dest."
}
$sha = (Get-FileHash -Algorithm SHA256 $dest).Hash.ToLower()
Set-Content -Encoding ascii -Path "$dest.sha256" -Value "$sha  $(Split-Path $dest -Leaf)"

if ($Install) {
    if (-not $Device) { throw "No target device: pass -Device <serial> or set ANDROID_SERIAL." }
    adb -s $Device install -r $dest
}

Write-Host "APK: $dest"
Write-Host "SHA-256: $sha"
