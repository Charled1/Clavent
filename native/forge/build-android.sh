#!/usr/bin/env bash
# Linux twin of build-android.ps1 (GitHub builds): libclavent_forge.so for arm64-v8a into jniLibs.
set -euo pipefail
cd "$(dirname "$0")"
repo=$(cd ../.. && pwd)
ndk_version=28.2.13676358
rust_version=1.100.1
target=aarch64-linux-android
ndk="$ANDROID_HOME/ndk/$ndk_version"
if [ ! -d "$ndk" ]; then
  manager=$(ls -d "$ANDROID_HOME"/cmdline-tools/*/bin/sdkmanager | tail -1)
  # A download that breaks off leaves nothing or half of it behind: clear it and try again.
  for round in 1 2 3; do
    (yes 2> /dev/null || true) | "$manager" "ndk;$ndk_version" > /dev/null && [ -f "$ndk/source.properties" ] && break
    rm -rf "${ndk:?}"
    [ "$round" = 3 ] && exit 1
    sleep 10
  done
fi
rustup toolchain install "$rust_version" --profile minimal --target "$target"

bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/${target}28-clang"
export CC_aarch64_linux_android="$bin/${target}28-clang"
export AR_aarch64_linux_android="$bin/llvm-ar"
# Panic messages keep source paths; the builder's folders stay out of the published library.
cargo_home=${CARGO_HOME:-$HOME/.cargo}
rustup_home=${RUSTUP_HOME:-$HOME/.rustup}
separator=$(printf '\037')
export CARGO_ENCODED_RUSTFLAGS="--remap-path-prefix=$cargo_home=/cargo$separator--remap-path-prefix=$rustup_home=/rustup$separator--remap-path-prefix=$repo=/clavent"
export CFLAGS_aarch64_linux_android="-ffile-prefix-map=$cargo_home=/cargo -ffile-prefix-map=$repo=/clavent"
cargo "+$rust_version" build --release --locked --target "$target"

out="$repo/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
cp "target/$target/release/libclavent_forge.so" "$out/"
ls -l "$out/libclavent_forge.so"
