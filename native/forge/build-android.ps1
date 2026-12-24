param(
    [ValidateSet("arm64-v8a", "x86_64")]
    [string]$Abi = "arm64-v8a"
)
# Builds libclavent_forge.so for the given Android ABI and copies it into jniLibs.
# The .so is git-ignored; this script is the reproducible build step (ADR-0056).
# x86_64 exists for the emulator (cp_api34 AVD); the device artifact is arm64-v8a.
$ErrorActionPreference = "Stop"

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$ndkRoot = $null
if ($env:ANDROID_HOME) {
    $candidate = Get-ChildItem (Join-Path $env:ANDROID_HOME "ndk") -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($candidate) { $ndkRoot = $candidate.FullName }
}
if (-not $ndkRoot) {
    throw "Android NDK bulunamadi (ANDROID_HOME altinda ndk surumu yok). Once SDK/NDK kurun."
}

$triple = switch ($Abi) {
    "arm64-v8a" { "aarch64-linux-android" }
    "x86_64" { "x86_64-linux-android" }
}
$clangPrefix = switch ($Abi) {
    "arm64-v8a" { "aarch64-linux-android28" }
    "x86_64" { "x86_64-linux-android28" }
}
$clang = Join-Path $ndkRoot "toolchains\llvm\prebuilt\windows-x86_64\bin\$clangPrefix-clang.cmd"
if (-not (Test-Path $clang)) {
    throw "NDK clang bulunamadi: $clang"
}

$cargoBin = Join-Path $env:USERPROFILE ".cargo\bin"
if (Test-Path $cargoBin) { $env:PATH = "$cargoBin;$env:PATH" }
# Host build scripts of newer dependencies (windows-sys via uniffi/getrandom)
# need a full MinGW set (dlltool/as) that rustup's bundled toolchain lacks.
$winLibsBin = Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages" -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -like "*WinLibs*" } |
    ForEach-Object { Join-Path $_.FullName "mingw64\bin" } |
    Where-Object { Test-Path (Join-Path $_ "dlltool.exe") } |
    Select-Object -First 1
if ($winLibsBin) { $env:PATH = "$winLibsBin;$env:PATH" }
if (-not (Get-Command cargo -ErrorAction SilentlyContinue)) {
    throw "cargo bulunamadi. Once rustup kurun: https://www.rust-lang.org/tools/install"
}

switch ($Abi) {
    "arm64-v8a" { $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $clang }
    "x86_64" { $env:CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER = $clang }
}
# cc-based build scripts (e.g. zstd-sys via printpdf/zip) need the C compiler
# and archiver from the NDK, not just the Rust linker above.
$llvmAr = Join-Path $ndkRoot "toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-ar.exe"
switch ($Abi) {
    "arm64-v8a" {
        $env:CC_aarch64_linux_android = $clang
        if (Test-Path $llvmAr) { $env:AR_aarch64_linux_android = $llvmAr }
    }
    "x86_64" {
        $env:CC_x86_64_linux_android = $clang
        if (Test-Path $llvmAr) { $env:AR_x86_64_linux_android = $llvmAr }
    }
}

# Host build scripts/proc-macros need a working host linker. The MSVC toolchain
# requires Visual Studio Build Tools; when the GNU toolchain is installed we
# run cargo through it (the Android target itself is unaffected, NDK clang links).
$cargoCmd = @("cargo")
if (Get-Command rustup -ErrorAction SilentlyContinue) {
    $toolchains = rustup toolchain list
    if ($toolchains -match "stable-x86_64-pc-windows-gnu") { $cargoCmd = @("rustup", "run", "stable-x86_64-pc-windows-gnu", "cargo") }
}
# Panic messages keep the source path of every crate. Without this the published library carries the
# Windows user name of the person who built it (found before the first public release, 2026-12-24).
$homes = @(@("$env:USERPROFILE\.cargo", "/cargo"), @("$env:USERPROFILE\.rustup", "/rustup"), @("$repoRoot", "/clavent"))
$env:CARGO_ENCODED_RUSTFLAGS = ($homes | ForEach-Object { "--remap-path-prefix=$($_[0])=$($_[1])" }) -join [char]0x1f
$cMap = ($homes | ForEach-Object { "-ffile-prefix-map=$($_[0] -replace '\\', '/')=$($_[1])" }) -join " "
$env:CFLAGS_aarch64_linux_android = $cMap
$env:CFLAGS_x86_64_linux_android = $cMap
$forgeDir = Join-Path $PSScriptRoot "."
Push-Location $forgeDir
try {
    if ($cargoCmd.Count -gt 1) {
        & $cargoCmd[0] $cargoCmd[1..($cargoCmd.Count - 1)] build --release --target $triple
    } else {
        & $cargoCmd[0] build --release --target $triple
    }
    if ($LASTEXITCODE -ne 0) { throw "cargo build basarisiz oldu (exit $LASTEXITCODE)." }
} finally {
    Pop-Location
}

$built = Join-Path $forgeDir "target\$triple\release\libclavent_forge.so"
if (-not (Test-Path $built)) { throw "Beklenen cikti yok: $built" }
$destDir = Join-Path $repoRoot "app\src\main\jniLibs\$Abi"
New-Item -ItemType Directory -Force -Path $destDir | Out-Null
$dest = Join-Path $destDir "libclavent_forge.so"
Copy-Item $built $dest -Force
$size = (Get-Item $dest).Length
Write-Host "libclavent_forge.so ($Abi) -> $dest ($size bayt)"
